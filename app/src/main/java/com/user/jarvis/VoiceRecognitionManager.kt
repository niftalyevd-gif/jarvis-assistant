package com.user.jarvis

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.io.File
import kotlin.concurrent.thread
import kotlin.math.log10
import kotlin.math.sqrt

class VoiceRecognitionManager(
    context: Context,
    private val onResult: (String) -> Unit,
    private val onError: () -> Unit,
    private val onRmsLevel: ((Float) -> Unit)? = null
) {
    private val appContext = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())

    // true: системный звук «дулу» включён; false: заглушён (работает только для запасного режима Google)
    var beepEnabled: Boolean = true

    private class AsrFiles(
        val encoder: String,
        val decoder: String,
        val joiner: String,
        val tokens: String
    )

    companion object {
        private const val SAMPLE_RATE = 16000

        @Volatile
        private var asrRecognizer: OnlineRecognizer? = null

        @Volatile
        private var asrAttempted = false

        @Volatile
        private var cleaned = false
    }

    // ---------- Офлайн-распознавание (sherpa-onnx) ----------

    @Volatile
    private var offlineActive = false

    @Volatile
    private var offlineToken = 0

    private fun postInfo(message: String) {
        handler.post { JarvisCore.onChatReply?.invoke(message) }
    }

    private fun pick(files: Array<File>, prefix: String): File? {
        val list = files.filter {
            it.isFile && it.name.startsWith(prefix, ignoreCase = true) &&
                it.name.endsWith(".onnx", ignoreCase = true)
        }
        return list.firstOrNull { it.name.contains("int8", ignoreCase = true) } ?: list.firstOrNull()
    }

    private fun findModelFiles(dir: File): AsrFiles? {
        val all = dir.listFiles() ?: return null
        val enc = pick(all, "encoder") ?: return null
        val dec = pick(all, "decoder") ?: return null
        val joi = pick(all, "joiner") ?: return null
        val tok = File(dir, "tokens.txt")
        if (!tok.isFile) return null
        return AsrFiles(enc.absolutePath, dec.absolutePath, joi.absolutePath, tok.absolutePath)
    }

    private fun copySafely(src: File, dst: File) {
        val tmp = File(dst.parentFile, dst.name + ".part")
        src.copyTo(tmp, overwrite = true)
        if (dst.exists()) dst.delete()
        tmp.renameTo(dst)
    }

    private fun copyModelFromDownloads(dir: File) {
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val all = downloads.listFiles() ?: return
        val enc = pick(all, "encoder") ?: return
        val dec = pick(all, "decoder") ?: return
        val joi = pick(all, "joiner") ?: return
        val tok = all.firstOrNull { it.isFile && it.name.equals("tokens.txt", ignoreCase = true) } ?: return
        dir.mkdirs()
        copySafely(enc, File(dir, enc.name))
        copySafely(dec, File(dir, dec.name))
        copySafely(joi, File(dir, joi.name))
        copySafely(tok, File(dir, "tokens.txt"))
    }

    private fun buildRecognizer(f: AsrFiles): OnlineRecognizer {
        val config = OnlineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
            modelConfig = OnlineModelConfig(
                transducer = OnlineTransducerModelConfig(
                    encoder = f.encoder,
                    decoder = f.decoder,
                    joiner = f.joiner
                ),
                tokens = f.tokens,
                numThreads = 2,
                debug = false,
                provider = "cpu"
            ),
            enableEndpoint = false,
            decodingMethod = "greedy_search"
        )
        return OnlineRecognizer(config = config)
    }

    private fun ensureAsrLoaded() {
        if (asrAttempted) return
        asrAttempted = true
        thread(name = "jarvis-asr-load") {
            try {
                val dir = File(appContext.filesDir, "asr")
                var files = findModelFiles(dir)
                if (files == null) {
                    copyModelFromDownloads(dir)
                    files = findModelFiles(dir)
                }
                if (files == null) {
                    postInfo(
                        "[голос] офлайн-распознавание не подключено: положи в «Загрузки» файлы модели " +
                            "(encoder, decoder, joiner и tokens.txt) и перезапусти приложение. " +
                            "Пока работает распознавание Google."
                    )
                } else {
                    asrRecognizer = buildRecognizer(files)
                    postInfo("[голос] офлайн-распознавание готово")
                }
            } catch (e: Throwable) {
                postInfo("[голос] ошибка офлайн-распознавания: ${e.javaClass.simpleName} — ${e.message}. Работает Google.")
            }
        }
    }

    private fun stopOffline() {
        offlineActive = false
        offlineToken++
    }

    @SuppressLint("MissingPermission")
    private fun startOffline(rec: OnlineRecognizer) {
        stopOffline()
        unmuteBeep()
        val myToken = offlineToken
        offlineActive = true

        thread(name = "jarvis-asr") {
            var record: AudioRecord? = null
            var stream: OnlineStream? = null
            var finalText = ""
            var failed = false
            var interrupted = false
            try {
                val minBuf = AudioRecord.getMinBufferSize(
                    SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
                )
                val bufSize = maxOf(minBuf, SAMPLE_RATE) * 2
                val r = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufSize
                )
                record = r
                if (r.state != AudioRecord.STATE_INITIALIZED) {
                    throw IllegalStateException("микрофон недоступен")
                }
                val s = rec.createStream()
                stream = s
                r.startRecording()

                val chunk = ShortArray(SAMPLE_RATE / 10)
                val startTime = System.currentTimeMillis()
                var lastChange = startTime
                var lastText = ""
                var speechStarted = false
                var done = false

                while (!done && offlineActive && myToken == offlineToken) {
                    val n = r.read(chunk, 0, chunk.size)
                    if (n < 0) {
                        failed = true
                        break
                    }
                    if (n == 0) continue

                    val samples = FloatArray(n)
                    var sum = 0.0
                    for (i in 0 until n) {
                        val v = chunk[i] / 32768f
                        samples[i] = v
                        sum += (v * v).toDouble()
                    }
                    val rms = sqrt(sum / n)
                    val level = (((20.0 * log10(rms + 1e-6)) + 50.0) / 35.0).coerceIn(0.0, 1.0).toFloat()
                    handler.post { onRmsLevel?.invoke(level) }

                    s.acceptWaveform(samples, SAMPLE_RATE)
                    while (rec.isReady(s)) rec.decode(s)
                    val text = rec.getResult(s).text.trim()

                    val now = System.currentTimeMillis()
                    if (text != lastText) {
                        lastText = text
                        lastChange = now
                        if (text.isNotEmpty()) speechStarted = true
                    }

                    if (speechStarted && now - lastChange > 900L) {
                        done = true
                    } else if (speechStarted && Personality.rudeModeEnabled && now - startTime > 4500L) {
                        interrupted = true
                        done = true
                    } else if (!speechStarted && now - startTime > 8000L) {
                        done = true
                    } else if (now - startTime > 25000L) {
                        done = true
                    }
                }

                if (offlineActive && myToken == offlineToken && !failed) {
                    s.acceptWaveform(FloatArray(SAMPLE_RATE / 2), SAMPLE_RATE)
                    s.inputFinished()
                    while (rec.isReady(s)) rec.decode(s)
                    finalText = rec.getResult(s).text.trim()
                }
            } catch (e: Throwable) {
                failed = true
            } finally {
                try {
                    record?.stop()
                } catch (_: Throwable) {
                }
                try {
                    record?.release()
                } catch (_: Throwable) {
                }
                try {
                    stream?.release()
                } catch (_: Throwable) {
                }
            }

            handler.post {
                if (myToken != offlineToken) return@post
                offlineActive = false
                when {
                    failed || finalText.isBlank() -> onError()
                    interrupted -> onResult("__INTERRUPTED__$finalText")
                    else -> onResult(finalText)
                }
            }
        }
    }

    // ---------- Запасной вариант: распознавание Google ----------

    private var recognizer: SpeechRecognizer? = null
    private var wasInterrupted = false

    private val audio = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val prefs = appContext.getSharedPreferences("jarvis_audio", Context.MODE_PRIVATE)
    private val beepStreams = intArrayOf(AudioManager.STREAM_NOTIFICATION, AudioManager.STREAM_SYSTEM)
    private val mutedByUs = mutableSetOf<Int>()

    init {
        cleanupStuckMute()
        ensureAsrLoaded()
    }

    // Если приложение когда-то убили с заглушёнными звуками, возвращаем их при запуске
    private fun cleanupStuckMute() {
        if (cleaned) return
        cleaned = true
        if (prefs.getBoolean("muted", false)) {
            for (s in beepStreams) {
                try {
                    audio.adjustStreamVolume(s, AudioManager.ADJUST_UNMUTE, 0)
                } catch (_: Exception) {
                }
            }
            prefs.edit().putBoolean("muted", false).apply()
        }
    }

    private fun muteBeep() {
        for (s in beepStreams) {
            if (mutedByUs.contains(s)) continue
            try {
                if (!audio.isStreamMute(s)) {
                    audio.adjustStreamVolume(s, AudioManager.ADJUST_MUTE, 0)
                    mutedByUs.add(s)
                }
            } catch (_: Exception) {
            }
        }
        if (mutedByUs.isNotEmpty()) {
            prefs.edit().putBoolean("muted", true).apply()
        }
    }

    private fun unmuteBeep() {
        if (mutedByUs.isEmpty()) return
        for (s in mutedByUs) {
            try {
                audio.adjustStreamVolume(s, AudioManager.ADJUST_UNMUTE, 0)
            } catch (_: Exception) {
            }
        }
        mutedByUs.clear()
        prefs.edit().putBoolean("muted", false).apply()
    }

    private val interruptRunnable = Runnable {
        if (Personality.rudeModeEnabled) {
            wasInterrupted = true
            try {
                recognizer?.stopListening()
            } catch (_: Exception) {
            }
        }
    }

    private val recognizerIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            wasInterrupted = false
            handler.removeCallbacks(interruptRunnable)
            if (Personality.rudeModeEnabled) {
                handler.postDelayed(interruptRunnable, 4500L)
            }
        }

        override fun onBeginningOfSpeech() {}

        override fun onRmsChanged(rmsdB: Float) {
            val normalized = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
            onRmsLevel?.invoke(normalized)
        }

        override fun onBufferReceived(buffer: ByteArray?) {}

        override fun onEndOfSpeech() {
            handler.removeCallbacks(interruptRunnable)
        }

        override fun onError(error: Int) {
            handler.removeCallbacks(interruptRunnable)
            this@VoiceRecognitionManager.onError()
        }

        override fun onResults(results: Bundle?) {
            handler.removeCallbacks(interruptRunnable)
            val text = results
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
                .orEmpty()
            if (text.isNotBlank()) {
                if (wasInterrupted) {
                    wasInterrupted = false
                    this@VoiceRecognitionManager.onResult("__INTERRUPTED__$text")
                } else {
                    this@VoiceRecognitionManager.onResult(text)
                }
            } else {
                this@VoiceRecognitionManager.onError()
            }
        }

        override fun onPartialResults(partialResults: Bundle?) {}

        override fun onEvent(eventType: Int, params: Bundle?) {}
    }

    private fun releaseRecognizer() {
        try {
            recognizer?.destroy()
        } catch (_: Exception) {
        }
        recognizer = null
    }

    private fun startGoogle() {
        if (beepEnabled) unmuteBeep() else muteBeep()
        releaseRecognizer()

        if (!SpeechRecognizer.isRecognitionAvailable(appContext)) {
            onError()
            return
        }
        try {
            val r = SpeechRecognizer.createSpeechRecognizer(appContext)
            r.setRecognitionListener(listener)
            recognizer = r
            wasInterrupted = false
            r.startListening(recognizerIntent)
        } catch (_: Exception) {
            releaseRecognizer()
            onError()
        }
    }

    // ---------- Общий интерфейс ----------

    fun startListening() {
        handler.removeCallbacks(interruptRunnable)
        val rec = asrRecognizer
        if (rec != null) {
            releaseRecognizer()
            startOffline(rec)
        } else {
            stopOffline()
            startGoogle()
        }
    }

    fun cancel() {
        handler.removeCallbacks(interruptRunnable)
        stopOffline()
        try {
            recognizer?.cancel()
        } catch (_: Exception) {
        }
    }

    fun destroy() {
        handler.removeCallbacks(interruptRunnable)
        stopOffline()
        releaseRecognizer()
        unmuteBeep()
    }
}

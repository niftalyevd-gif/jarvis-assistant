package com.user.jarvis

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.speech.tts.TextToSpeech
import android.util.Log
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

class TextToSpeechManager(context: Context) {

    companion object {
        private const val TAG = "JarvisVoice"
        private const val PREFS_NAME = "atlas_voice_prefs"
        private const val KEY_SELECTED_VOICE = "selected_voice"
        private const val RHVOICE_PACKAGE = "com.github.olga_yakovleva.rhvoice.android"
        private const val VOICE_DIR_NAME = "denis"
        private const val PREFERRED_MODEL_FILE = "ru_RU-denis-medium.onnx"
        private const val FALLBACK_MODEL_FILE = "model.onnx"
        private const val TOKENS_FILE = "tokens.txt"
        private const val DATA_DIR = "espeak-ng-data"
        private const val KEY_CACHED_VOICES = "rh_voices"
        private const val DEFAULT_VOICE = "vitaliy-ng"

        /** Скачанные русские голоса RHVoice. */
        private fun installedRussian(engine: TextToSpeech?): List<String> {
            return engine?.voices.orEmpty()
                .filter { v ->
                    v.locale.language.startsWith("ru", ignoreCase = true) &&
                        !v.isNetworkConnectionRequired &&
                        v.features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) != true
                }
                .map { it.name.lowercase() }
                .distinct()
                .sorted()
        }

        /** Заново спрашивает у RHVoice список голосов, чтобы новые появлялись сразу. */
        fun queryVoices(context: Context, onResult: (List<String>, String) -> Unit) {
            val app = context.applicationContext
            val prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            var engine: TextToSpeech? = null
            var done = false

            fun finish(found: List<String>) {
                if (done) return
                done = true
                if (found.isNotEmpty()) prefs.edit().putStringSet(KEY_CACHED_VOICES, found.toSet()).apply()
                val all = found + "denis"
                val saved = prefs.getString(KEY_SELECTED_VOICE, null)
                val current = if (saved != null && saved in all) saved
                else all.firstOrNull { it.contains(DEFAULT_VOICE) } ?: all.first()
                try {
                    engine?.shutdown()
                } catch (_: Throwable) {
                }
                onResult(all, current)
            }

            val handler = android.os.Handler(android.os.Looper.getMainLooper())
            try {
                app.packageManager.getPackageInfo(RHVOICE_PACKAGE, 0)
                engine = TextToSpeech(app, { status ->
                    handler.post {
                        val found = try {
                            if (status == TextToSpeech.SUCCESS) installedRussian(engine) else emptyList()
                        } catch (_: Throwable) {
                            emptyList()
                        }
                        finish(found)
                    }
                }, RHVOICE_PACKAGE)
                handler.postDelayed({ finish(emptyList()) }, 5000L)
            } catch (_: Throwable) {
                finish(emptyList())
            }
        }
    }

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val audioManager =
        appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val executor = Executors.newSingleThreadExecutor()
    private val generation = AtomicInteger(0)

    @Volatile
    private var ready = false

    @Volatile
    private var rhReady = false

    @Volatile
    private var rhTts: TextToSpeech? = null

    @Volatile
    private var currentTrack: AudioTrack? = null

    @Volatile
    private var tts: OfflineTts? = null

    private var focusRequest: AudioFocusRequest? = null

    init {
        reload()
    }

    private fun saveTtsLog(message: String, error: Throwable? = null) {
        CrashLogger.log("TTS: $message", error)
    }
    fun availableVoices(): List<String> {
        val live = try {
            if (rhReady) installedRussian(rhTts) else emptyList()
        } catch (_: Throwable) {
            emptyList()
        }
        if (live.isNotEmpty()) prefs.edit().putStringSet(KEY_CACHED_VOICES, live.toSet()).apply()
        val rh = live.ifEmpty { prefs.getStringSet(KEY_CACHED_VOICES, emptySet()).orEmpty().sorted() }
        return rh + "denis"
    }

    fun currentVoice(): String {
        val saved = prefs.getString(KEY_SELECTED_VOICE, null)?.trim()?.lowercase()
        val voices = availableVoices()
        if (!saved.isNullOrEmpty() && (saved in voices || voices.size == 1)) return saved
        return voices.firstOrNull { it.contains(DEFAULT_VOICE) }
            ?: if (voices.size > 1) voices.first() else DEFAULT_VOICE
    }

    fun selectVoice(voiceName: String): Boolean {
        val target = voiceName.trim().lowercase()
        if (target.isEmpty()) return false
        val all = availableVoices()
        val matched = all.firstOrNull { it == target }
            ?: all.firstOrNull { it.contains(target) }
            ?: return false
        prefs.edit().putString(KEY_SELECTED_VOICE, matched).apply()
        applyRhVoiceSelection(matched)
        saveTtsLog("Выбран голос: $matched")
        return true
    }

    fun reload() {
        initRhVoice()
        executor.execute {
            initEngineInternal()
        }
    }

    private fun isPackageInstalled(pkg: String): Boolean {
        return try {
            appContext.packageManager.getPackageInfo(pkg, 0)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun initRhVoice() {
        try {
            rhReady = false
            rhTts?.stop()
            rhTts?.shutdown()
            rhTts = null

            if (!isPackageInstalled(RHVOICE_PACKAGE)) {
                saveTtsLog("Пакет RHVoice ($RHVOICE_PACKAGE) не установлен, активен резервный sherpa-onnx")
                return
            }

            rhTts = TextToSpeech(appContext, { status ->
                if (status == TextToSpeech.SUCCESS) {
                    val engine = rhTts ?: return@TextToSpeech
                    engine.language = Locale("ru", "RU")
                    engine.setPitch(0.94f)
                    engine.setSpeechRate(0.98f)
                    applyRhVoiceSelection(currentVoice())
                    rhReady = true
                    saveTtsLog("RHVoice готов, голос=${currentVoice()}")
                } else {
                    rhReady = false
                    saveTtsLog("Ошибка инициализации RHVoice: status=$status")
                }
            }, RHVOICE_PACKAGE)
        } catch (e: Throwable) {
            rhReady = false
            rhTts = null
            saveTtsLog("Сбой запуска RHVoice: ${e.message}", e)
        }
    }

    private fun applyRhVoiceSelection(selected: String) {
        val engine = rhTts ?: return
        try {
            val voices = engine.voices ?: return
            val russian = voices.filter { it.locale.language.startsWith("ru", ignoreCase = true) }
            val target = russian.firstOrNull { it.name.equals(selected, ignoreCase = true) }
                ?: russian.firstOrNull { it.name.contains(selected, ignoreCase = true) }
                ?: russian.firstOrNull()
            if (target != null) {
                engine.voice = target
                saveTtsLog("Назначен голос RHVoice: ${target.name}")
            }
        } catch (e: Throwable) {
            saveTtsLog("Не удалось переключить голос RHVoice: ${e.message}", e)
        }
    }
    private fun resolveModelFileName(rootItems: Set<String>): String? {
        return when {
            rootItems.contains(PREFERRED_MODEL_FILE) -> PREFERRED_MODEL_FILE
            rootItems.contains(FALLBACK_MODEL_FILE) -> FALLBACK_MODEL_FILE
            else -> rootItems.firstOrNull { it.endsWith(".onnx", ignoreCase = true) }
        }
    }

    private fun copyAssetPath(assetPath: String, target: File) {
        val children = appContext.assets.list(assetPath)
        if (children.isNullOrEmpty()) {
            try {
                appContext.assets.open(assetPath).use { input ->
                    target.parentFile?.mkdirs()
                    target.outputStream().use { output -> input.copyTo(output) }
                }
            } catch (_: IOException) {
                target.mkdirs()
            }
        } else {
            target.mkdirs()
            for (child in children) {
                copyAssetPath("$assetPath/$child", File(target, child))
            }
        }
    }

    private fun prepareVoiceDir(): File {
        val voiceDir = File(appContext.filesDir, "voice_denis_v2")
        val marker = File(voiceDir, ".copied")
        if (!marker.exists()) {
            saveTtsLog("Копирую резервный голос sherpa-onnx из assets")
            voiceDir.deleteRecursively()
            copyAssetPath(VOICE_DIR_NAME, voiceDir)
            marker.writeText("ok")
        }
        return voiceDir
    }

    private fun initEngineInternal() {
        try {
            ready = false
            tts?.release()
            tts = null

            val rootItems = appContext.assets.list(VOICE_DIR_NAME)?.toSet() ?: emptySet()
            val modelName = resolveModelFileName(rootItems)
            val dataItems = appContext.assets.list("$VOICE_DIR_NAME/$DATA_DIR") ?: emptyArray()

            if (modelName == null || !rootItems.contains(TOKENS_FILE) || dataItems.isEmpty()) {
                saveTtsLog("В assets/$VOICE_DIR_NAME нет файлов резервного голоса")
                return
            }

            val voiceDir = prepareVoiceDir()
            val modelFile = File(voiceDir, modelName)
            val tokensFile = File(voiceDir, TOKENS_FILE)
            val dataDirFile = File(voiceDir, DATA_DIR)

            val config = OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    vits = OfflineTtsVitsModelConfig(
                        model = modelFile.absolutePath,
                        tokens = tokensFile.absolutePath,
                        dataDir = dataDirFile.absolutePath
                    ),
                    numThreads = 2,
                    debug = false
                )
            )

            tts = OfflineTts(config = config)
            ready = true
            saveTtsLog("Резервный голос sherpa-onnx загружен")
        } catch (e: Throwable) {
            ready = false
            tts = null
            Log.e(TAG, "Не удалось загрузить резервный голос", e)
            saveTtsLog("Не удалось загрузить резервный голос: ${e.message}", e)
        }
    }
    private fun requestAudioFocus() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val attributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()

                val request = AudioFocusRequest.Builder(
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
                )
                    .setAudioAttributes(attributes)
                    .setAcceptsDelayedFocusGain(false)
                    .build()

                focusRequest = request
                audioManager.requestAudioFocus(request)
            } else {
                @Suppress("DEPRECATION")
                audioManager.requestAudioFocus(
                    null,
                    AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "Ошибка получения аудиофокуса", e)
        }
    }

    private fun abandonAudioFocus() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                focusRequest?.let {
                    audioManager.abandonAudioFocusRequest(it)
                }
                focusRequest = null
            } else {
                @Suppress("DEPRECATION")
                audioManager.abandonAudioFocus(null)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Ошибка освобождения аудиофокуса", e)
        }
    }

    private fun prepare(text: String): String {
        var result = text
            .replace("\n", " ")
            .replace("...", " ")
            .replace("…", " ")
            .replace(Regex("[*#_~`]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()

        if (result.isNotEmpty() &&
            !result.endsWith(".") &&
            !result.endsWith("?") &&
            !result.endsWith("!")
        ) {
            result += "."
        }

        return result
    }

    private fun splitText(text: String): List<String> {
        val maxLength = 220
        if (text.length <= maxLength) return listOf(text)

        val sentences = text.split(Regex("(?<=[.?!])\\s+"))
        val result = mutableListOf<String>()
        val current = StringBuilder()

        for (sentence in sentences) {
            if (current.isNotEmpty() && current.length + sentence.length + 1 > maxLength) {
                result.add(current.toString())
                current.clear()
            }
            if (current.isNotEmpty()) current.append(' ')
            current.append(sentence)
        }

        if (current.isNotEmpty()) result.add(current.toString())
        return result
    }
    @Volatile
    private var localBusy = false

    fun isSpeaking(): Boolean =
        localBusy || try { rhTts?.isSpeaking == true } catch (_: Throwable) { false }

    fun speak(text: String, languageTag: String = "ru-RU") {
        val prepared = prepare(text)
        if (prepared.isBlank()) return

        stop()
        val currentGeneration = generation.get()
        val selected = currentVoice()

        if (selected != "denis" && rhReady) {
            val engine = rhTts
            if (engine != null) {
                applyRhVoiceSelection(selected)
                requestAudioFocus()
                val res = engine.speak(prepared, TextToSpeech.QUEUE_FLUSH, null, "atlas_$currentGeneration")
                if (res == TextToSpeech.SUCCESS) {
                    saveTtsLog("Озвучка через RHVoice ($selected): $prepared")
                    return
                }
            }
        }

        localBusy = true
        executor.execute {
            try {
                if (currentGeneration != generation.get()) return@execute
                val engine = tts
                if (!ready || engine == null) {
                    saveTtsLog("Голос ещё не готов (ready=$ready)")
                    return@execute
                }

                requestAudioFocus()

                for (chunk in splitText(prepared)) {
                    if (currentGeneration != generation.get()) break
                    val audio = engine.generate(text = chunk, sid = 0, speed = 1.0f)
                    if (currentGeneration != generation.get()) break
                    if (audio.samples.isEmpty() || audio.sampleRate <= 0) continue

                    playSamples(
                        samples = audio.samples,
                        sampleRate = audio.sampleRate,
                        token = currentGeneration
                    )
                }
            } catch (e: Throwable) {
                Log.e(TAG, "Ошибка генерации или воспроизведения речи", e)
                saveTtsLog("Ошибка речи: ${e.message}", e)
            } finally {
                if (currentGeneration == generation.get()) {
                    localBusy = false
                    abandonAudioFocus()
                }
            }
        }
    }

    private fun playSamples(samples: FloatArray, sampleRate: Int, token: Int) {
        var track: AudioTrack? = null
        try {
            if (token != generation.get()) return

            val attributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()

            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                .setSampleRate(sampleRate)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build()

            val minBuffer = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_FLOAT
            )
            val bufferSize = maxOf(minBuffer, samples.size * 4)

            track = AudioTrack.Builder()
                .setAudioAttributes(attributes)
                .setAudioFormat(format)
                .setBufferSizeInBytes(bufferSize)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()

            if (track.state == AudioTrack.STATE_UNINITIALIZED) return

            currentTrack = track
            if (token != generation.get()) return

            val written = track.write(samples, 0, samples.size, AudioTrack.WRITE_BLOCKING)
            if (written != samples.size) return

            track.play()

            val durationMs = samples.size * 1000L / sampleRate
            val timeoutMs = durationMs + 2000L
            val startTime = System.currentTimeMillis()

            while (token == generation.get()) {
                if (track.playbackHeadPosition >= samples.size) break
                if (System.currentTimeMillis() - startTime > timeoutMs) break
                Thread.sleep(20)
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Ошибка AudioTrack", e)
        } finally {
            try {
                track?.let {
                    if (it.playState == AudioTrack.PLAYSTATE_PLAYING) it.stop()
                    it.release()
                }
            } catch (_: Exception) {
            }
            if (currentTrack === track) currentTrack = null
        }
    }

    fun stop() {
        generation.incrementAndGet()
        localBusy = false
        try {
            rhTts?.stop()
        } catch (_: Exception) {
        }
        try {
            currentTrack?.let {
                it.pause()
                it.flush()
                it.stop()
                it.release()
            }
        } catch (_: Exception) {
        }
        currentTrack = null
        abandonAudioFocus()
    }

    fun shutdown() {
        stop()
        executor.shutdownNow()
        try {
            rhTts?.shutdown()
        } catch (_: Exception) {
        }
        rhTts = null
        rhReady = false
        try {
            tts?.release()
        } catch (_: Exception) {
        }
        tts = null
        ready = false
    }
}

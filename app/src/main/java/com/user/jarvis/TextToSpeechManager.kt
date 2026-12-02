package com.user.jarvis

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.util.concurrent.Executors

class TextToSpeechManager(context: Context) {

    private val maxChunkLength = 220

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()

    @Volatile
    private var ready = false
    @Volatile
    private var isStopped = false

    private var tts: OfflineTts? = null
    private var currentTrack: AudioTrack? = null
    private var focusRequest: AudioFocusRequest? = null

    init {
        executor.execute {
            try {
                val config = OfflineTtsConfig(
                    model = OfflineTtsModelConfig(
                        vits = OfflineTtsVitsModelConfig(
                            model = "denis/ru_RU-denis-medium.onnx",
                            tokens = "denis/tokens.txt",
                            dataDir = "denis/espeak-ng-data"
                        ),
                        numThreads = 2,
                        debug = false
                    )
                )
                tts = OfflineTts(assetManager = appContext.assets, config = config)
                ready = true
            } catch (e: Exception) {
                CrashLogger.log("ОШИБКА ИНИЦИАЛИЗАЦИИ ГОЛОСА ДЕНИСА", e)
            }
        }
    }

    private fun requestDuckFocus() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(attrs)
                    .setAcceptsDelayedFocusGain(false)
                    .build()
                focusRequest = req
                audioManager.requestAudioFocus(req)
            } else {
                @Suppress("DEPRECATION")
                audioManager.requestAudioFocus(
                    null,
                    AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
                )
            }
        } catch (_: Exception) {
        }
    }

    private fun abandonFocus() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
                focusRequest = null
            } else {
                @Suppress("DEPRECATION")
                audioManager.abandonAudioFocus(null)
            }
        } catch (_: Exception) {
        }
    }

    private fun prepare(text: String): String {
        var t = text.replace("\n", " ")
            .replace("...", " ")
            .replace("…", " ")
            .replace(Regex("[*#_~`]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (t.isEmpty()) return t
        if (!t.endsWith(".") && !t.endsWith("?") && !t.endsWith("!")) {
            t += "."
        }
        return t
    }

    private fun chunks(text: String): List<String> {
        if (text.length <= maxChunkLength) return listOf(text)
        val parts = text.split(Regex("(?<=[.?!])\\s+"))
        val result = mutableListOf<String>()
        var current = StringBuilder()
        for (part in parts) {
            if (current.isNotEmpty() && current.length + part.length + 1 > maxChunkLength) {
                result.add(current.toString())
                current = StringBuilder()
            }
            if (current.isNotEmpty()) current.append(' ')
            current.append(part)
        }
        if (current.isNotEmpty()) result.add(current.toString())
        return result
    }

    fun speak(text: String, languageTag: String = "ru-RU") {
        val prepared = prepare(text)
        if (prepared.isEmpty()) return

        stop()
        isStopped = false

        executor.execute {
            if (!ready || tts == null || isStopped) return@execute

            requestDuckFocus()
            val list = chunks(prepared)

            for (chunk in list) {
                if (isStopped) break
                val engine = tts ?: break

                val audio = engine.generate(text = chunk, sid = 0, speed = 1.0f)
                if (isStopped || audio.samples.isEmpty()) break

                playSamplesSync(audio.samples, audio.sampleRate)
            }

            mainHandler.postDelayed({ abandonFocus() }, 250L)
        }
    }

    private fun playSamplesSync(samples: FloatArray, sampleRate: Int) {
        try {
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(samples.size * 4)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()

            currentTrack = track
            if (isStopped) {
                track.release()
                return
            }

            track.write(samples, 0, samples.size, AudioTrack.WRITE_BLOCKING)
            track.play()

            val durationMs = (samples.size * 1000L) / sampleRate
            val startTime = System.currentTimeMillis()
            while (!isStopped && System.currentTimeMillis() - startTime < durationMs) {
                Thread.sleep(30)
            }

            track.stop()
            track.release()
            if (currentTrack == track) currentTrack = null
        } catch (_: Exception) {
        }
    }

    fun stop() {
        isStopped = true
        try {
            currentTrack?.pause()
            currentTrack?.flush()
            currentTrack?.stop()
            currentTrack?.release()
            currentTrack = null
        } catch (_: Exception) {
        }
        abandonFocus()
    }

    fun shutdown() {
        stop()
        executor.shutdownNow()
        tts?.release()
        tts = null
    }
}

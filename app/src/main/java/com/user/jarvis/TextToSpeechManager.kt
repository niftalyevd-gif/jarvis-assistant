package com.user.jarvis

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

class TextToSpeechManager(context: Context) {

    private val smoothPauses = true
    private val maxChunkLength = 220

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var ready = false
    private var tts: TextToSpeech? = null
    private var focusRequest: AudioFocusRequest? = null

    init {
        tts = TextToSpeech(appContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                ready = true
                configureVoice()
            }
        }
    }

    private fun configureVoice() {
        val engine = tts ?: return
        engine.language = Locale("ru", "RU")

        val ruVoices = engine.voices?.filter { it.locale.language == "ru" }.orEmpty()
        val maleVoice = ruVoices
            .filter { v ->
                v.name.contains("rud", ignoreCase = true) ||
                    v.name.contains("male", ignoreCase = true) ||
                    v.features?.any { it.contains("male", ignoreCase = true) } == true
            }
            .maxByOrNull { it.quality }
        val chosen = maleVoice ?: ruVoices.maxByOrNull { it.quality }
        if (chosen != null) {
            engine.voice = chosen
        }

        engine.setPitch(1.0f)
        engine.setSpeechRate(1.0f)

        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}

            override fun onDone(utteranceId: String?) {
                if (utteranceId?.endsWith("_last") == true) {
                    mainHandler.postDelayed({ abandonFocus() }, 250L)
                }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                mainHandler.post { abandonFocus() }
            }
        })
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
        if (smoothPauses) {
            t = t.replace("...", " ")
                .replace("…", " ")
                .replace(Regex("[,;:!—–]"), " ")
        }
        t = t.replace(Regex("\\s+"), " ").trim()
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
        val engine = tts ?: return
        if (!ready) return

        val prepared = prepare(text)
        if (prepared.isEmpty()) return

        requestDuckFocus()

        val list = chunks(prepared)
        list.forEachIndexed { index, chunk ->
            val queueMode = if (index == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            val suffix = if (index == list.lastIndex) "_last" else ""
            engine.speak(chunk, queueMode, Bundle(), "jarvis_${index}$suffix")
        }
    }

    fun stop() {
        tts?.stop()
        abandonFocus()
    }

    fun shutdown() {
        tts?.stop()
        abandonFocus()
        tts?.shutdown()
    }
}

package com.user.jarvis

import android.content.Context
import android.speech.tts.TextToSpeech
import java.util.Locale

class TextToSpeechManager(context: Context) {

    private var ready = false
    private var tts: TextToSpeech? = null

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                ready = true
                configureMaleVoice()
            }
        }
    }

    private fun configureMaleVoice() {
        val engine = tts ?: return
        engine.language = Locale("ru", "RU")

        val maleVoice = engine.voices?.firstOrNull { voice ->
            voice.locale.language == "ru" &&
            (voice.name.contains("ruf", ignoreCase = true) ||
             voice.name.contains("rud", ignoreCase = true) ||
             voice.name.contains("male", ignoreCase = true) ||
             voice.features?.any { it.contains("male", ignoreCase = true) } == true)
        } ?: engine.voices?.firstOrNull { it.locale.language == "ru" }

        if (maleVoice != null) {
            engine.voice = maleVoice
        }

        engine.setPitch(0.82f)
        engine.setSpeechRate(1.05f)
    }

    fun speak(text: String, languageTag: String = "ru-RU") {
        if (!ready) return
        configureMaleVoice()
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "jarvis_utterance")
    }

    fun shutdown() {
        tts?.stop()
        tts?.shutdown()
    }
}

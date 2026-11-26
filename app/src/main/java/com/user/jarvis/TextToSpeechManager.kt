package com.user.jarvis

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import java.util.Locale

class TextToSpeechManager(context: Context) {

    private var ready = false
    private var tts: TextToSpeech? = null

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                ready = true
                configureNaturalMaleVoice()
            }
        }
    }

    private fun configureNaturalMaleVoice() {
        val engine = tts ?: return
        engine.language = Locale("ru", "RU")

        val ruVoices = engine.voices?.filter { it.locale.language == "ru" }.orEmpty()

        // Ищем мужской голос наивысшего качества (нейросетевой, без робо-эффекта)
        val bestMaleVoice = ruVoices
            .filter { v ->
                v.name.contains("ruf", ignoreCase = true) ||
                v.name.contains("rud", ignoreCase = true) ||
                v.name.contains("male", ignoreCase = true) ||
                v.features?.any { it.contains("male", ignoreCase = true) } == true
            }
            .maxByOrNull { it.quality }
            ?: ruVoices.maxByOrNull { it.quality }

        if (bestMaleVoice != null) {
            engine.voice = bestMaleVoice
        }

        // Лёгкое понижение тона без искажения тембра (убирает эффект робота)
        engine.setPitch(0.94f)
        engine.setSpeechRate(1.02f)
    }

    fun speak(text: String, languageTag: String = "ru-RU") {
        if (!ready) return
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "jarvis_utterance")
    }

    fun shutdown() {
        tts?.stop()
        tts?.shutdown()
    }
}


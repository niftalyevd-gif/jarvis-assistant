package com.user.jarvis

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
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

        engine.setPitch(0.95f)
        engine.setSpeechRate(1.04f)
    }

    fun speak(text: String, languageTag: String = "ru-RU") {
        val engine = tts ?: return
        if (!ready) return

        // Разбиваем текст на фразы, чтобы менять интонацию на вопросах, восклицаниях и паузах
        val sentences = text.split(Regex("(?<=[.!?])\\s+"))
        engine.stop()

        sentences.forEachIndexed { index, sentence ->
            val clean = sentence.trim()
            if (clean.isEmpty()) return@forEachIndexed

            when {
                clean.endsWith("!") -> {
                    engine.setPitch(1.02f)
                    engine.setSpeechRate(1.10f)
                }
                clean.endsWith("?") -> {
                    engine.setPitch(1.05f)
                    engine.setSpeechRate(1.00f)
                }
                clean.contains("...") -> {
                    engine.setPitch(0.89f)
                    engine.setSpeechRate(0.94f)
                }
                else -> {
                    engine.setPitch(0.95f)
                    engine.setSpeechRate(1.04f)
                }
            }

            val queueMode = if (index == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            engine.speak(clean, queueMode, Bundle(), "jarvis_$index")

            if (clean.contains("...") || index < sentences.lastIndex) {
                engine.playSilentUtterance(180L, TextToSpeech.QUEUE_ADD, "pause_$index")
            }
        }
    }

    fun shutdown() {
        tts?.stop()
        tts?.shutdown()
    }
}

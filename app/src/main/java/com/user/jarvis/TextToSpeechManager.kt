package com.user.jarvis

import android.content.Context
import android.speech.tts.TextToSpeech
import java.util.Locale

/**
 * Android's built-in TTS works offline once the chosen language's voice
 * data is installed (Settings > Accessibility > Text-to-speech output).
 * It supports dozens of languages, which covers the "speak any language /
 * teach me languages" requirement without bundling a separate voice model.
 */
class TextToSpeechManager(context: Context) {

    private var ready = false
    private val tts = TextToSpeech(context) { status ->
        ready = status == TextToSpeech.SUCCESS
    }

    fun speak(text: String, languageTag: String = "ru-RU") {
        if (!ready) return
        tts.language = Locale.forLanguageTag(languageTag)
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, null)
    }

    fun shutdown() = tts.shutdown()
}

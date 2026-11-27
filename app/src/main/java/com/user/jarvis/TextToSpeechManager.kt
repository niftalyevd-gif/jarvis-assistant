package com.user.jarvis

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import java.util.Locale

class TextToSpeechManager(context: Context) {

    // true = плавная речь без пауз на запятых и «!» (чуть менее выразительно)
    private val smoothPauses = true

    // Длинный текст режем кусками не больше этой длины, чтобы не ждать озвучку целиком
    private val maxChunkLength = 220

    private var ready = false
    private var tts: TextToSpeech? = null

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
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

        chunks(prepared).forEachIndexed { index, chunk ->
            val queueMode = if (index == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            engine.speak(chunk, queueMode, Bundle(), "jarvis_$index")
        }
    }

    fun stop() {
        tts?.stop()
    }

    fun shutdown() {
        tts?.stop()
        tts?.shutdown()
    }
}

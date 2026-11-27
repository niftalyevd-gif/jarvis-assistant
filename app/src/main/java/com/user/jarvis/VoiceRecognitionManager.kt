package com.user.jarvis

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

class VoiceRecognitionManager(
    context: Context,
    private val onResult: (String) -> Unit,
    private val onError: () -> Unit,
    private val onRmsLevel: ((Float) -> Unit)? = null
) {
    private val appContext = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var wasInterrupted = false

    // true: системный звук «дулу» включён; false: заглушён (для фонового режима)
    var beepEnabled: Boolean = true

    private val audio = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val prefs = appContext.getSharedPreferences("jarvis_audio", Context.MODE_PRIVATE)
    private val beepStreams = intArrayOf(AudioManager.STREAM_NOTIFICATION, AudioManager.STREAM_SYSTEM)
    private val mutedByUs = mutableSetOf<Int>()

    companion object {
        @Volatile
        private var cleaned = false
    }

    init {
        cleanupStuckMute()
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

    fun startListening() {
        handler.removeCallbacks(interruptRunnable)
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

    fun cancel() {
        handler.removeCallbacks(interruptRunnable)
        try {
            recognizer?.cancel()
        } catch (_: Exception) {
        }
    }

    fun destroy() {
        handler.removeCallbacks(interruptRunnable)
        releaseRecognizer()
        unmuteBeep()
    }
}

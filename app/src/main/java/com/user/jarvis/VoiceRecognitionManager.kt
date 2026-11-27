package com.user.jarvis

import android.annotation.SuppressLint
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
    private val onError: (Boolean) -> Unit,
    private val onRmsLevel: ((Float) -> Unit)? = null
) {
    private val appContext = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())

    var beepEnabled: Boolean = true

    private var recognizer: SpeechRecognizer? = null
    private var wasInterrupted = false
    private var listening = false

    private val audio =
        appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val interruptRunnable = Runnable {
        if (Personality.rudeModeEnabled && listening) {
            wasInterrupted = true
            try {
                recognizer?.stopListening()
            } catch (_: Exception) {
            }
        }
    }

    private val recognizerIntent =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE,
                "ru-RU"
            )
            putExtra(
                RecognizerIntent.EXTRA_PARTIAL_RESULTS,
                true
            )
            putExtra(
                RecognizerIntent.EXTRA_MAX_RESULTS,
                1
            )
        }

    private val listener = object : RecognitionListener {

        override fun onReadyForSpeech(params: Bundle?) {
            listening = true
            wasInterrupted = false
            handler.removeCallbacks(interruptRunnable)

            if (Personality.rudeModeEnabled) {
                handler.postDelayed(interruptRunnable, 4500L)
            }
        }

        override fun onBeginningOfSpeech() {
            handler.removeCallbacks(interruptRunnable)
        }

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
            listening = false
            releaseRecognizer()
            onError(audio.isMusicActive)
        }

        override fun onResults(results: Bundle?) {
            handler.removeCallbacks(interruptRunnable)
            listening = false

            val text = results
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
                .orEmpty()
                .trim()

            releaseRecognizer()

            if (text.isBlank()) {
                onError(audio.isMusicActive)
                return
            }

            if (wasInterrupted) {
                wasInterrupted = false
                onResult("__INTERRUPTED__$text")
            } else {
                onResult(text)
            }
        }

        override fun onPartialResults(partialResults: Bundle?) {}

        override fun onEvent(eventType: Int, params: Bundle?) {}
    }

    fun isInPhoneCall(): Boolean {
        return when (audio.mode) {
            AudioManager.MODE_IN_CALL,
            AudioManager.MODE_IN_COMMUNICATION,
            AudioManager.MODE_RINGTONE -> true
            else -> false
        }
    }

    fun isMediaPlaying(): Boolean {
        return audio.isMusicActive
    }

    private fun releaseRecognizer() {
        try {
            recognizer?.cancel()
        } catch (_: Exception) {
        }
        try {
            recognizer?.destroy()
        } catch (_: Exception) {
        }
        recognizer = null
        listening = false
    }

    @SuppressLint("MissingPermission")
    fun startListening() {
        handler.removeCallbacks(interruptRunnable)

        if (isInPhoneCall()) {
            releaseRecognizer()
            onError(true)
            return
        }

        releaseRecognizer()

        if (!SpeechRecognizer.isRecognitionAvailable(appContext)) {
            onError(audio.isMusicActive)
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
            onError(audio.isMusicActive)
        }
    }

    fun cancel() {
        handler.removeCallbacks(interruptRunnable)
        wasInterrupted = false
        listening = false
        releaseRecognizer()
    }

    fun destroy() {
        handler.removeCallbacks(interruptRunnable)
        listening = false
        releaseRecognizer()
    }
}

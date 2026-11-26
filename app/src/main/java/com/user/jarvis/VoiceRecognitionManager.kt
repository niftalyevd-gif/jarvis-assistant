package com.user.jarvis

import android.content.Context
import android.content.Intent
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
    private var recognizer: SpeechRecognizer? = null
    private val handler = Handler(Looper.getMainLooper())
    var wasInterrupted = false
        private set

    private val interruptRunnable = Runnable {
        if (Personality.rudeModeEnabled) {
            wasInterrupted = true
            try {
                recognizer?.stopListening()
            } catch (_: Exception) {}
        }
    }

    private val recognizerIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
    }

    init {
        if (SpeechRecognizer.isRecognitionAvailable(appContext)) {
            recognizer = SpeechRecognizer.createSpeechRecognizer(appContext).apply {
                setRecognitionListener(object : RecognitionListener {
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
                        onError()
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
                                onResult("__INTERRUPTED__$text")
                            } else {
                                onResult(text)
                            }
                        } else {
                            onError()
                        }
                    }
                    override fun onPartialResults(partialResults: Bundle?) {}
                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })
            }
        }
    }

    fun startListening() {
        try {
            recognizer?.startListening(recognizerIntent)
        } catch (_: Exception) {
            onError()
        }
    }

    fun cancel() {
        handler.removeCallbacks(interruptRunnable)
        try {
            recognizer?.cancel()
        } catch (_: Exception) {}
    }

    fun destroy() {
        handler.removeCallbacks(interruptRunnable)
        try {
            recognizer?.destroy()
        } catch (_: Exception) {}
    }
}

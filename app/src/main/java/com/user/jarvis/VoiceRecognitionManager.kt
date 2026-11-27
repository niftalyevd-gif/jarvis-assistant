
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
    private val onError: () -> Unit,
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

    private val prefs =
        appContext.getSharedPreferences("jarvis_audio", Context.MODE_PRIVATE)

    private val beepStreams = intArrayOf(
        AudioManager.STREAM_NOTIFICATION,
        AudioManager.STREAM_SYSTEM
    )

    private val mutedByUs = mutableSetOf<Int>()

    private fun cleanupStuckMute() {
        if (prefs.getBoolean("muted", false)) {
            for (stream in beepStreams) {
                try {
                    audio.adjustStreamVolume(
                        stream,
                        AudioManager.ADJUST_UNMUTE,
                        0
                    )
                } catch (_: Exception) {
                }
            }

            prefs.edit()
                .putBoolean("muted", false)
                .apply()
        }
    }

    private fun muteBeep() {
        for (stream in beepStreams) {
            if (mutedByUs.contains(stream)) continue

            try {
                if (!audio.isStreamMute(stream)) {
                    audio.adjustStreamVolume(
                        stream,
                        AudioManager.ADJUST_MUTE,
                        0
                    )
                    mutedByUs.add(stream)
                }
            } catch (_: Exception) {
            }
        }

        if (mutedByUs.isNotEmpty()) {
            prefs.edit()
                .putBoolean("muted", true)
                .apply()
        }
    }

    private fun unmuteBeep() {
        if (mutedByUs.isEmpty()) return

        for (stream in mutedByUs) {
            try {
                audio.adjustStreamVolume(
                    stream,
                    AudioManager.ADJUST_UNMUTE,
                    0
                )
            } catch (_: Exception) {
            }
        }

        mutedByUs.clear()

        prefs.edit()
            .putBoolean("muted", false)
            .apply()
    }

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
                handler.postDelayed(
                    interruptRunnable,
                    4500L
                )
            }
        }

        override fun onBeginningOfSpeech() {
            handler.removeCallbacks(interruptRunnable)
        }

        override fun onRmsChanged(rmsdB: Float) {
            val normalized =
                ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)

            onRmsLevel?.invoke(normalized)
        }

        override fun onBufferReceived(buffer: ByteArray?) {
        }

        override fun onEndOfSpeech() {
            handler.removeCallbacks(interruptRunnable)
        }

        override fun onError(error: Int) {
            handler.removeCallbacks(interruptRunnable)
            listening = false

            onError()
        }

        override fun onResults(results: Bundle?) {
            handler.removeCallbacks(interruptRunnable)
            listening = false

            val text = results
                ?.getStringArrayList(
                    SpeechRecognizer.RESULTS_RECOGNITION
                )
                ?.firstOrNull()
                .orEmpty()
                .trim()

            if (text.isBlank()) {
                onError()
                return
            }

            if (wasInterrupted) {
                wasInterrupted = false
                onResult("__INTERRUPTED__$text")
            } else {
                onResult(text)
            }
        }

        override fun onPartialResults(partialResults: Bundle?) {
        }

        override fun onEvent(
            eventType: Int,
            params: Bundle?
        ) {
        }
    }

    init {
        cleanupStuckMute()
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
    private fun startGoogle() {
        if (beepEnabled) {
            unmuteBeep()
        } else {
            muteBeep()
        }

        releaseRecognizer()

        if (!SpeechRecognizer.isRecognitionAvailable(appContext)) {
            onError()
            return
        }

        try {
            val r = SpeechRecognizer.createSpeechRecognizer(
                appContext
            )

            r.setRecognitionListener(listener)

            recognizer = r
            wasInterrupted = false

            r.startListening(recognizerIntent)

        } catch (_: Exception) {
            releaseRecognizer()
            onError()
        }
    }

    fun startListening() {
        handler.removeCallbacks(interruptRunnable)

        // Sherpa временно отключён.
        // Используем системное распознавание речи.
        startGoogle()
    }

    fun cancel() {
        handler.removeCallbacks(interruptRunnable)

        wasInterrupted = false
        listening = false

        try {
            recognizer?.cancel()
        } catch (_: Exception) {
        }
    }

    fun destroy() {
        handler.removeCallbacks(interruptRunnable)

        listening = false

        releaseRecognizer()
        unmuteBeep()
    }
}

package com.user.jarvis

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlin.math.sqrt

class VoiceRecognitionManager(
    context: Context,
    private val onResult: (String) -> Unit,
    private val onError: () -> Unit,
    private val onRmsLevel: ((Float) -> Unit)? = null
) {
    private val appContext = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())

    var beepEnabled: Boolean = false

    private var recognizer: SpeechRecognizer? = null
    private var wasInterrupted = false
    private var listening = false

    @Volatile
    private var sniffing = false

    private val audio = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as PowerManager

    private val interruptRunnable = Runnable {
        if (Personality.rudeModeEnabled && listening) {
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
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 900L)
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 900L)
        putExtra("android.speech.extra.DICTATION_MODE", true)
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
            onError()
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

        override fun onPartialResults(partialResults: Bundle?) {}
        override fun onEvent(eventType: Int, params: Bundle?) {}
    }

    fun isScreenInteractive(): Boolean = powerManager.isInteractive

    fun isInPhoneCall(): Boolean {
        return when (audio.mode) {
            AudioManager.MODE_IN_CALL,
            AudioManager.MODE_IN_COMMUNICATION,
            AudioManager.MODE_RINGTONE -> true
            else -> false
        }
    }

    fun isMediaPlaying(): Boolean {
        if (audio.isMusicActive) return true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            return audio.activePlaybackConfigurations.any { cfg ->
                val usage = cfg.audioAttributes.usage
                usage == android.media.AudioAttributes.USAGE_MEDIA ||
                    usage == android.media.AudioAttributes.USAGE_GAME
            }
        }
        return false
    }

    fun canSilentlySniff(): Boolean {
        return isScreenInteractive() && !isInPhoneCall() && !isMediaPlaying() && !listening
    }

    @SuppressLint("MissingPermission")
    // СНИЗИЛИ ПОРОГ ДО 300.0, увеличили время до 1500мс
    fun sniffVoiceActivity(durationMs: Long = 1500L, rmsThreshold: Double = 300.0): Boolean {
        if (sniffing || !canSilentlySniff()) return false
        sniffing = true

        val sampleRate = 16000
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) {
            sniffing = false
            return false
        }

        var recorder: AudioRecord? = null
        return try {
            recorder = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2
            )
            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                false
            } else {
                recorder.startRecording()
                val buffer = ShortArray(minBuf / 2)
                val endTime = System.currentTimeMillis() + durationMs
                var maxRms = 0.0
                var minRms = Double.MAX_VALUE
                
                while (System.currentTimeMillis() < endTime) {
                    if (!canSilentlySniff()) break
                    val read = recorder.read(buffer, 0, buffer.size)
                    if (read > 0) {
                        var sumSq = 0.0
                        for (i in 0 until read) {
                            val s = buffer[i].toDouble()
                            sumSq += s * s
                        }
                        val rms = sqrt(sumSq / read)
                        if (rms > maxRms) maxRms = rms
                        if (rms < minRms) minRms = rms
                    }
                }
                
                // Проверяем не только громкость, но и разницу (динамику) звука
                // Если разница между максимумом и минимумом большая - это голос, а не гул
                val dynamicRange = maxRms - minRms
                maxRms >= rmsThreshold && dynamicRange > 150.0
            }
        } catch (_: Exception) {
            false
        } finally {
            try {
                recorder?.stop()
            } catch (_: Exception) {
            }
            try {
                recorder?.release()
            } catch (_: Exception) {
            }
            sniffing = false
        }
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
        restoreSystemVolume()
    }

    @SuppressLint("MissingPermission")
    fun startListening() {
        handler.removeCallbacks(interruptRunnable)
        if (isInPhoneCall()) {
            releaseRecognizer()
            onError()
            return
        }
        releaseRecognizer()
        if (!SpeechRecognizer.isRecognitionAvailable(appContext)) {
            onError()
            return
        }
        try {
            silenceSystemSounds()
            
            val r = SpeechRecognizer.createSpeechRecognizer(appContext)
            r.setRecognitionListener(listener)
            recognizer = r
            wasInterrupted = false
            r.startListening(recognizerIntent)
            
            handler.postDelayed({ restoreSystemVolume() }, 1000L)
        } catch (_: Exception) {
            restoreSystemVolume()
            releaseRecognizer()
            onError()
        }
    }

    private fun silenceSystemSounds() {
        try {
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)
            audio.adjustStreamVolume(AudioManager.STREAM_SYSTEM, AudioManager.ADJUST_MUTE, 0)
            audio.adjustStreamVolume(AudioManager.STREAM_NOTIFICATION, AudioManager.ADJUST_MUTE, 0)
        } catch (_: Exception) {}
    }

    private fun restoreSystemVolume() {
        try {
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)
            audio.adjustStreamVolume(AudioManager.STREAM_SYSTEM, AudioManager.ADJUST_UNMUTE, 0)
            audio.adjustStreamVolume(AudioManager.STREAM_NOTIFICATION, AudioManager.ADJUST_UNMUTE, 0)
        } catch (_: Exception) {}
    }

    fun cancel() {
        handler.removeCallbacks(interruptRunnable)
        wasInterrupted = false
        listening = false
        releaseRecognizer()
    }

    fun destroy() {
        handler.removeCallbacks(interruptRunnable)
        sniffing = false
        listening = false
        releaseRecognizer()
    }
}

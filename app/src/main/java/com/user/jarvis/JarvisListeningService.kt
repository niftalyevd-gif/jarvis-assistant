package com.user.jarvis

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat

class JarvisListeningService : Service() {

    private lateinit var voice: VoiceRecognitionManager

    @Volatile
    private var running = false

    private var awaitingCommandAfterWake = false
    private var awaitingSince = 0L

    private val mainHandler = Handler(Looper.getMainLooper())

    private val wakeWords = listOf(
        "джарвис",
        "джарвиса",
        "jarvis",
        "джарвез",
        "джарв"
    )

    private val restartRunnable = Runnable {
        startListeningLoop()
    }

    override fun onCreate() {
        super.onCreate()
        running = true
        JarvisCore.init(applicationContext)
        startForegroundWithNotification()

        voice = VoiceRecognitionManager(
            context = this,
            onResult = { heard ->
                onHeard(heard)
            },
            onError = { mediaActive ->
                val nextDelay = when {
                    voice.isInPhoneCall() -> 6000L
                    awaitingCommandAfterWake -> 800L
                    mediaActive -> 5000L
                    else -> 2500L
                }
                restartListening(nextDelay)
            }
        )

        voice.beepEnabled = false
        restartListening(1500L)
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int
    ): Int {
        return START_STICKY
    }

    private fun startListeningLoop() {
        if (!running) return

        if (voice.isInPhoneCall()) {
            restartListening(6000L)
            return
        }

        try {
            voice.startListening()
        } catch (_: Exception) {
            restartListening(3000L)
        }
    }

    private fun restartListening(delayMs: Long = 2500L) {
        if (!running) return

        if (
            awaitingCommandAfterWake &&
            System.currentTimeMillis() - awaitingSince > 10_000L
        ) {
            stopAwaiting()
        }

        mainHandler.removeCallbacks(restartRunnable)
        mainHandler.postDelayed(restartRunnable, delayMs)
    }

    private fun stopAwaiting() {
        awaitingCommandAfterWake = false
        voice.beepEnabled = false
    }

    private fun onHeard(rawText: String) {
        if (!running) return

        val text = rawText
            .removePrefix("__INTERRUPTED__")
            .trim()

        val nextIdleDelay = if (voice.isMediaPlaying()) 5000L else 2500L

        if (text.isBlank()) {
            restartListening(nextIdleDelay)
            return
        }

        val lower = text.lowercase().trim()
        val wake = wakeWords.firstOrNull { word -> lower.contains(word) }

        var delayMs = nextIdleDelay

        if (wake != null) {
            val command = lower
                .substringAfter(wake)
                .trim()
                .trimStart(',', '.', '!', '?')
                .trim()

            JarvisCore.stopSpeaking()

            if (command.isNotEmpty()) {
                stopAwaiting()
                JarvisCore.handleCommand(command)
                delayMs = 1200L
            } else {
                awaitingCommandAfterWake = true
                awaitingSince = System.currentTimeMillis()
                voice.beepEnabled = false
                JarvisCore.speakQuick("Да, сэр?")
                delayMs = 2200L
            }
        } else if (awaitingCommandAfterWake) {
            stopAwaiting()
            JarvisCore.handleCommand(text)
            delayMs = 1200L
        }

        restartListening(delayMs)
    }

    private fun startForegroundWithNotification() {
        val channelId = "jarvis_listening"

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "Джарвис слушает",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Тихий фоновый режим по ключевому слову «Джарвис»"
            }

            getSystemService(NotificationManager::class.java)
                .createNotificationChannel(channel)
        }

        val notification = NotificationCompat.Builder(
            this,
            channelId
        )
            .setContentTitle("Джарвис в фоне")
            .setContentText("Тихий режим: скажите «Джарвис» для вызова")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()

        ServiceCompat.startForeground(
            this,
            1,
            notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        )
    }

    override fun onDestroy() {
        running = false
        mainHandler.removeCallbacksAndMessages(null)
        if (::voice.isInitialized) {
            voice.destroy()
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? {
        return null
    }
}

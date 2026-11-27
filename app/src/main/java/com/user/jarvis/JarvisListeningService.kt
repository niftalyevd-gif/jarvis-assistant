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
    private var running = false
    private var awaitingCommandAfterWake = false
    private var awaitingSince = 0L
    private val mainHandler = Handler(Looper.getMainLooper())

    private val wakeWords = listOf(
        "джарвис", "джарвиса", "jarvis", "джарвез", "джарв", "сервис"
    )

    private val restartRunnable = Runnable { startListeningLoop() }

    override fun onCreate() {
        super.onCreate()
        JarvisCore.init(applicationContext)
        startForegroundWithNotification()

        voice = VoiceRecognitionManager(
            context = this,
            onResult = { heard -> onHeard(heard) },
            onError = { restartListening() }
        )
        // В фоне системный звук включения микрофона заглушён
        voice.beepEnabled = false

        running = true
        startListeningLoop()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_STICKY
    }

    private fun startListeningLoop() {
        if (running) {
            try {
                voice.startListening()
            } catch (_: Exception) {
                restartListening()
            }
        }
    }

    private fun restartListening(delayMs: Long = 400L) {
        if (!running) return
        if (awaitingCommandAfterWake && System.currentTimeMillis() - awaitingSince > 10_000L) {
            stopAwaiting()
        }
        mainHandler.removeCallbacks(restartRunnable)
        mainHandler.postDelayed(restartRunnable, delayMs)
    }

    private fun stopAwaiting() {
        awaitingCommandAfterWake = false
        voice.beepEnabled = false
    }

    private fun onHeard(text: String) {
        val lower = text.lowercase().trim()
        val wake = wakeWords.firstOrNull { lower.contains(it) }
        var delayMs = 400L

        if (wake != null) {
            val command = lower.substringAfter(wake).trim().trimStart(',', '.', '!', '?').trim()
            if (command.isNotEmpty()) {
                stopAwaiting()
                JarvisCore.handleCommand(command)
            } else {
                // Позвали по имени: отвечаем и включаем звук микрофона, чтобы было понятно, что слушает
                awaitingCommandAfterWake = true
                awaitingSince = System.currentTimeMillis()
                voice.beepEnabled = true
                JarvisCore.speakQuick("Да, сэр?")
                delayMs = 1600L
            }
        } else if (awaitingCommandAfterWake && lower.isNotEmpty()) {
            stopAwaiting()
            JarvisCore.handleCommand(lower)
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
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }

        val notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("Джарвис активен")
            .setContentText("Скажите «Джарвис» в любой момент")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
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
        voice.destroy()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

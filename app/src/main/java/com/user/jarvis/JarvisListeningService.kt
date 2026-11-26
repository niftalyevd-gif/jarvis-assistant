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

class JarvisListeningService : Service() {

    private lateinit var voice: VoiceRecognitionManager
    private var running = false
    private var awaitingCommandAfterWake = false
    private val mainHandler = Handler(Looper.getMainLooper())

    private val wakeWords = listOf(
        "джарвис", "джарвиса", "jarvis", "джарвез", "джарв", "сервис"
    )

    override fun onCreate() {
        super.onCreate()
        JarvisCore.init(applicationContext)
        startForegroundWithNotification()

        voice = VoiceRecognitionManager(
            context = this,
            onResult = { heard -> onHeard(heard) },
            onError = { restartListening() }
        )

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

    private fun restartListening() {
        if (!running) return
        mainHandler.postDelayed({ startListeningLoop() }, 50)
    }

    private fun onHeard(text: String) {
        val lower = text.lowercase().trim()
        val wake = wakeWords.firstOrNull { lower.contains(it) }

        if (wake != null) {
            val command = lower.substringAfter(wake).trim().trimStart(',', '.', '!', '?').trim()
            if (command.isNotEmpty()) {
                awaitingCommandAfterWake = false
                JarvisCore.handleCommand(command)
            } else {
                // Пользователь сказал просто «Джарвис» — откликаемся и ждём следующую фразу!
                awaitingCommandAfterWake = true
                JarvisCore.speakQuick("Да, сэр?")
            }
        } else if (awaitingCommandAfterWake && lower.isNotEmpty()) {
            awaitingCommandAfterWake = false
            JarvisCore.handleCommand(lower)
        }

        restartListening()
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

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_MICROPHONE)
        } else {
            startForeground(1, notification)
        }
    }

    override fun onDestroy() {
        running = false
        voice.destroy()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}


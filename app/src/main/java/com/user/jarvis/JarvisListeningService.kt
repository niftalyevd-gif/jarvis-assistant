package com.user.jarvis

import android.app.Notification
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

/**
 * Runs as a foreground service so Android allows it ongoing mic access.
 * Loops short listening sessions; whenever the recognized text contains
 * the wake word "джарвис" (or "jarvis"), whatever comes after it is sent
 * to JarvisCore as a command. This is an approximation of "always
 * listening" — real wake-word engines use specialized always-on audio
 * detection that a plain app can't do; this restarts a normal recognizer
 * session repeatedly instead.
 */
class JarvisListeningService : Service() {

    private lateinit var voice: VoiceRecognitionManager
    private var running = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private val wakeWords = listOf("джарвис", "jarvis")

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
        if (running) voice.startListening()
    }

    private fun restartListening() {
        if (!running) return
        mainHandler.postDelayed({ startListeningLoop() }, 400)
    }

    private fun onHeard(text: String) {
        val lower = text.lowercase()
        val wake = wakeWords.firstOrNull { lower.contains(it) }
        if (wake != null) {
            val command = lower.substringAfter(wake).trim()
            if (command.isNotEmpty()) {
                JarvisCore.handleCommand(command)
            }
        }
        restartListening()
    }

    private fun startForegroundWithNotification() {
        val channelId = "jarvis_listening"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId, "Jarvis слушает", NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }

        val notification: Notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("Jarvis слушает")
            .setContentText("Скажи «Джарвис», чтобы дать команду")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .build()

        ServiceCompat.startForeground(
            this, 1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        )
    }

    override fun onDestroy() {
        running = false
        voice.destroy()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

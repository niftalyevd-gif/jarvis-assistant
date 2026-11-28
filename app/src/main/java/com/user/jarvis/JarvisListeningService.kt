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
import java.util.concurrent.Executors

class JarvisListeningService : Service() {

    private lateinit var voice: VoiceRecognitionManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val sniffExecutor = Executors.newSingleThreadExecutor()

    @Volatile
    private var running = false

    private val wakeWords = listOf("джарвис", "джарвиса", "jarvis", "джарвез", "джарв")

    // Теперь это функция, а не лямбда
    private fun checkVoiceAndScheduleNext() {
        if (!running) return
        if (!voice.canSilentlySniff()) {
            mainHandler.postDelayed({ checkVoiceAndScheduleNext() }, 2000L)
            return
        }
        sniffExecutor.execute {
            if (!running) return@execute
            // Очень низкий порог, чтобы слышать даже тихий голос
            val voiceDetected = voice.sniffVoiceActivity(durationMs = 1500L, rmsThreshold = 100.0)
            mainHandler.post {
                if (!running) return@post
                if (!voiceDetected) {
                    mainHandler.postDelayed({ checkVoiceAndScheduleNext() }, 1500L)
                } else {
                    voice.startListening()
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        running = true
        JarvisCore.init(applicationContext)
        startForegroundWithNotification()

        voice = VoiceRecognitionManager(
            context = this,
            onResult = { heard -> onHeard(heard) },
            onError = {
                mainHandler.postDelayed({ checkVoiceAndScheduleNext() }, 1500L)
            }
        )
        voice.beepEnabled = false
        mainHandler.postDelayed({ checkVoiceAndScheduleNext() }, 1000L)
    }

    private fun onHeard(rawText: String) {
        if (!running) return
        val text = rawText.removePrefix("__INTERRUPTED__").trim()
        if (text.isBlank()) {
            mainHandler.postDelayed({ checkVoiceAndScheduleNext() }, 1000L)
            return
        }
        val lower = text.lowercase()
        val wake = wakeWords.firstOrNull { lower.contains(it) }
        if (wake != null) {
            val command = lower.substringAfter(wake).trim().trimStart(',', '.', '!', '?').trim()
            if (command.isNotEmpty()) {
                JarvisCore.handleCommand(command)
            } else {
                JarvisCore.speakQuick("Да, сэр?")
                mainHandler.postDelayed({ voice.startListening() }, 1800L)
            }
        } else {
            JarvisCore.handleCommand(text)
        }
        mainHandler.postDelayed({ checkVoiceAndScheduleNext() }, 2000L)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    private fun startForegroundWithNotification() {
        val channelId = "jarvis_listening"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(channelId, "Джарвис слушает", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Ждёт слово «Джарвис»"
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        val notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("Джарвис в спящем режиме")
            .setContentText("Скажите «Джарвис» для активации")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
        ServiceCompat.startForeground(this, 1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
    }

    override fun onDestroy() {
        running = false
        mainHandler.removeCallbacksAndMessages(null)
        sniffExecutor.shutdownNow()
        if (::voice.isInitialized) voice.destroy()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

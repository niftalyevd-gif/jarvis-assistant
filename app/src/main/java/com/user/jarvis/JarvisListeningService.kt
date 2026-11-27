package com.user.jarvis

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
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

    @Volatile
    private var running = false

    @Volatile
    private var screenOff = false

    private var awaitingCommandAfterWake = false
    private var awaitingSince = 0L

    private val mainHandler = Handler(Looper.getMainLooper())
    private val sniffExecutor = Executors.newSingleThreadExecutor()

    private val wakeWords = listOf(
        "джарвис",
        "джарвиса",
        "jarvis",
        "джарвез",
        "джарв"
    )

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    screenOff = true
                    awaitingCommandAfterWake = false
                    mainHandler.removeCallbacks(watchRunnable)
                    voice.cancel()
                }
                Intent.ACTION_SCREEN_ON -> {
                    screenOff = false
                    scheduleNextCheck(1200L)
                }
            }
        }
    }

    private var loudHits = 0

    private val watchRunnable = Runnable {
        if (!running || screenOff) return@Runnable

        if (!voice.canSilentlySniff()) {
            scheduleNextCheck(3500L)
            return@Runnable
        }

        sniffExecutor.execute {
            if (!running || screenOff) return@execute
            val voiceDetected = voice.sniffVoiceActivity(durationMs = 700L, rmsThreshold = 1400.0)
            mainHandler.post {
                if (!running || screenOff) return@post
                if (!voiceDetected) {
                    loudHits = 0
                    scheduleNextCheck(2200L)
                    return@post
                }
                loudHits++
                if (loudHits < 2) {
                    scheduleNextCheck(400L)
                    return@post
                }
                loudHits = 0
                voice.startListening()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        running = true
        JarvisCore.init(applicationContext)
        startForegroundWithNotification()

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(screenReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(screenReceiver, filter)
        }

        voice = VoiceRecognitionManager(
            context = this,
            onResult = { heard ->
                onHeard(heard)
            },
            onError = {
                if (awaitingCommandAfterWake && System.currentTimeMillis() - awaitingSince <= 8_000L) {
                    voice.startListening()
                } else {
                    awaitingCommandAfterWake = false
                    scheduleNextCheck(1200L)
                }
            }
        )
        voice.beepEnabled = false
        scheduleNextCheck(1200L)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_STICKY
    }

    private fun scheduleNextCheck(delayMs: Long) {
        if (!running || screenOff) return
        mainHandler.removeCallbacks(watchRunnable)
        mainHandler.postDelayed(watchRunnable, delayMs)
    }

    private fun onHeard(rawText: String) {
        if (!running) return

        val text = rawText.removePrefix("__INTERRUPTED__").trim()
        if (text.isBlank()) {
            scheduleNextCheck(1200L)
            return
        }

        val lower = text.lowercase().trim()
        val wake = wakeWords.firstOrNull { word -> lower.contains(word) }

        if (wake != null) {
            val command = lower.substringAfter(wake).trim().trimStart(',', '.', '!', '?').trim()
            JarvisCore.stopSpeaking()

            if (command.isNotEmpty()) {
                awaitingCommandAfterWake = false
                JarvisCore.handleCommand(command)
                scheduleNextCheck(1800L)
            } else {
                awaitingCommandAfterWake = true
                awaitingSince = System.currentTimeMillis()
                JarvisCore.speakQuick("Да, сэр?")
                mainHandler.postDelayed({
                    if (running && !screenOff && awaitingCommandAfterWake) {
                        voice.startListening()
                    }
                }, 1800L)
            }
            return
        }

        if (awaitingCommandAfterWake) {
            awaitingCommandAfterWake = false
            JarvisCore.handleCommand(text)
            scheduleNextCheck(1800L)
            return
        }

        scheduleNextCheck(1200L)
    }

    private fun startForegroundWithNotification() {
        val channelId = "jarvis_listening"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "Джарвис слушает",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Ждёт слово «Джарвис»"
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }

        val notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("Джарвис в спящем режиме")
            .setContentText("Ждёт слово «Джарвис»; молчит при видео и звонках")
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
        try {
            unregisterReceiver(screenReceiver)
        } catch (_: Exception) {
        }
        sniffExecutor.shutdownNow()
        if (::voice.isInitialized) {
            voice.destroy()
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

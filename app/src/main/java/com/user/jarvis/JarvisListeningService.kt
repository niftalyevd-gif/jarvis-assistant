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
import com.rementia.openwakeword.lib.WakeWordEngine
import com.rementia.openwakeword.WakeWordModel // <-- ИСПРАВЛЕННЫЙ ИМПОРТ (без .lib)
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class JarvisListeningService : Service() {

    private lateinit var voice: VoiceRecognitionManager
    private var wakeWordEngine: WakeWordEngine? = null
    private val serviceScope = CoroutineScope(Dispatchers.Default)
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var running = false

    override fun onCreate() {
        super.onCreate()
        running = true
        JarvisCore.init(applicationContext)
        startForegroundWithNotification()

        // 1. Движок Wake Word (порог 0.1f)
        // Если здесь ошибка - попробуй заменить на WakeWordEngine.WakeWordModel(...)
        val models = listOf(
            WakeWordModel("Jarvis", "jarvis.onnx", threshold = 0.1f)
        )
        wakeWordEngine = WakeWordEngine(
            context = this,
            models = models
        )

        // 2. Распознаватель команд
        voice = VoiceRecognitionManager(
            context = this,
            onResult = { heard -> onHeard(heard) },
            onError = { /* Если не расслышал - просто ждем дальше */ }
        )
        voice.beepEnabled = false

        // 3. Слушаем детекции
        serviceScope.launch {
            wakeWordEngine?.detections?.collect { detection ->
                mainHandler.post {
                    if (running && !voice.isInPhoneCall() && !voice.isMediaPlaying()) {
                        wakeWordEngine?.stop()
                        voice.startListening()
                    }
                }
            }
        }

        // 4. Запускаем движок
        wakeWordEngine?.start()
    }

    private fun onHeard(rawText: String) {
        if (!running) return
        val text = rawText.removePrefix("__INTERRUPTED__").trim()
        if (text.isBlank()) {
            wakeWordEngine?.start()
            return
        }

        JarvisCore.handleCommand(text)
        
        mainHandler.postDelayed({
            if (running) wakeWordEngine?.start()
        }, 1000L)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_STICKY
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
            .setContentText("Скажите «Джарвис» для активации")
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
        wakeWordEngine?.release()
        if (::voice.isInitialized) {
            voice.destroy()
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

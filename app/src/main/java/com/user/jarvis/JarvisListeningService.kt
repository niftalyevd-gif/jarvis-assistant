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
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import java.io.File
import java.io.FileOutputStream
import java.net.URL
import java.util.concurrent.Executors
import java.util.zip.ZipInputStream

class JarvisListeningService : Service() {

    private lateinit var voice: VoiceRecognitionManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val downloadExecutor = Executors.newSingleThreadExecutor()

    @Volatile
    private var running = false
    private var voskModel: Model? = null
    private var voskService: SpeechService? = null

    private val wakeWords = listOf("джарвис", "джарвиса", "jarvis", "джарвез", "джарв")

    override fun onCreate() {
        super.onCreate()
        running = true
        JarvisCore.init(applicationContext)
        startForegroundWithNotification()

        voice = VoiceRecognitionManager(
            context = this,
            onResult = { heard -> onHeard(heard) },
            onError = { restartVosk() }
        )
        voice.beepEnabled = false

        // Запускаем проверку/скачивание модели Vosk
        downloadExecutor.execute {
            val modelDir = File(filesDir, "vosk-model")
            if (!modelDir.exists() || modelDir.listFiles().isNullOrEmpty()) {
                downloadAndUnzipModel(modelDir)
            }
            mainHandler.post { startVosk(modelDir) }
        }
    }

    private fun downloadAndUnzipModel(targetDir: File) {
        try {
            targetDir.mkdirs()
            val zipFile = File(filesDir, "vosk.zip")
            val url = URL("https://alphacephei.com/vosk/models/vosk-model-small-ru-0.22.zip")
            url.openStream().use { input ->
                FileOutputStream(zipFile).use { output ->
                    input.copyTo(output)
                }
            }
            ZipInputStream(zipFile.inputStream()).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    val file = File(targetDir, entry.name)
                    if (entry.isDirectory) {
                        file.mkdirs()
                    } else {
                        file.parentFile?.mkdirs()
                        FileOutputStream(file).use { fos ->
                            zis.copyTo(fos)
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
            zipFile.delete()
        } catch (e: Exception) {
            CrashLogger.log("ОШИБКА СКАЧИВАНИЯ VOSK", e)
        }
    }

    private fun startVosk(modelDir: File) {
        try {
            val actualModelDir = if (File(modelDir, "vosk-model-small-ru-0.22").exists()) {
                File(modelDir, "vosk-model-small-ru-0.22")
            } else modelDir
            
            voskModel = Model(actualModelDir.absolutePath)
            val recognizer = Recognizer(voskModel, 16000.0f)
            voskService = SpeechService(recognizer, 16000.0f)
            voskService?.startListening(object : RecognitionListener {
                override fun onPartialResult(hypothesis: String?) {
                    if (hypothesis != null) {
                        val lower = hypothesis.lowercase()
                        if (wakeWords.any { lower.contains(it) }) {
                            onWakeWordDetected()
                        }
                    }
                }

                override fun onResult(hypothesis: String?) {
                    if (hypothesis != null) {
                        val lower = hypothesis.lowercase()
                        if (wakeWords.any { lower.contains(it) }) {
                            onWakeWordDetected()
                        }
                    }
                }

                override fun onFinalResult(hypothesis: String?) {}
                override fun onError(exception: Exception?) {}
                override fun onTimeout() {}
            }, 16000)
        } catch (e: Exception) {
            CrashLogger.log("ОШИБКА ЗАПУСКА VOSK", e)
        }
    }

    private fun onWakeWordDetected() {
        if (!running) return
        // Останавливаем Vosk, чтобы не было эха, и запускаем Google для команды
        voskService?.stop()
        voskService?.shutdown()
        voskService = null
        JarvisCore.speakQuick("Да, сэр?")
        mainHandler.postDelayed({
            voice.startListening()
        }, 500L)
    }

    // ПОЛНОСТЬЮ ПЕРЕСОЗДАЕМ VOSK
    private fun restartVosk() {
        if (!running) return
        mainHandler.postDelayed({
            try {
                val modelDir = File(filesDir, "vosk-model")
                val actualModelDir = if (File(modelDir, "vosk-model-small-ru-0.22").exists()) {
                    File(modelDir, "vosk-model-small-ru-0.22")
                } else modelDir
                
                voskService?.stop()
                voskService?.shutdown()
                
                val recognizer = Recognizer(voskModel, 16000.0f)
                voskService = SpeechService(recognizer, 16000.0f)
                voskService?.startListening(object : RecognitionListener {
                    override fun onPartialResult(hypothesis: String?) {
                        if (hypothesis != null) {
                            val lower = hypothesis.lowercase()
                            if (wakeWords.any { lower.contains(it) }) {
                                onWakeWordDetected()
                            }
                        }
                    }

                    override fun onResult(hypothesis: String?) {
                        if (hypothesis != null) {
                            val lower = hypothesis.lowercase()
                            if (wakeWords.any { lower.contains(it) }) {
                                onWakeWordDetected()
                            }
                        }
                    }

                    override fun onFinalResult(hypothesis: String?) {}
                    override fun onError(exception: Exception?) {}
                    override fun onTimeout() {}
                }, 16000)
            } catch (e: Exception) {
                CrashLogger.log("ОШИБКА ПЕРЕЗАПУСКА VOSK", e)
            }
        }, 1500L)
    }

    private fun onHeard(rawText: String) {
        if (!running) return
        val text = rawText.removePrefix("__INTERRUPTED__").trim()
        if (text.isNotBlank()) {
            JarvisCore.handleCommand(text)
        }
        mainHandler.postDelayed({ restartVosk() }, 1000L)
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
        voskService?.stop()
        voskService?.shutdown()
        voskModel?.close()
        downloadExecutor.shutdownNow()
        if (::voice.isInitialized) voice.destroy()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

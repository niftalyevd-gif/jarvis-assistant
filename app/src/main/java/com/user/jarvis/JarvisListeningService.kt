package com.user.jarvis

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import org.json.JSONArray
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.zip.ZipInputStream

/**
 * Тихое фоновое прослушивание.
 *
 * Режим WAKE: Vosk с ограниченным словарём (только «Джарвис» + [unk]) — тихо, без писка,
 * почти не грузит процессор, шум и чужая речь не срабатывают.
 * Режим COMMAND: после слова «Джарвис» команду слушает тот же Vosk (без Google-распознавателя,
 * поэтому нет системного писка микрофона).
 */
class JarvisListeningService : Service() {

    private enum class Mode { WAKE, COMMAND, IDLE }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()

    @Volatile
    private var running = false

    private var model: Model? = null
    private var speech: SpeechService? = null
    private var recognizer: Recognizer? = null
    private var mode = Mode.IDLE

    // Номер текущей сессии прослушивания. Старые события из остановленной сессии игнорируются.
    private var session = 0

    companion object {
        private const val MODEL_NAME = "vosk-model-small-ru-0.22"
        private const val MODEL_URL = "https://alphacephei.com/vosk/models/$MODEL_NAME.zip"
        private const val SAMPLE_RATE = 16000.0f

        // Насколько модель должна быть уверена, что услышала именно «Джарвис» (0..1).
        // Если реагирует на посторонние звуки — увеличь (0.7, 0.8). Если не слышит тебя — уменьши (0.4).
        private const val MIN_CONF = 0.6

        // Сколько секунд ждём команду после «Да, сэр?»
        private const val COMMAND_TIMEOUT_MS = 10000

        private val WAKE_WORDS = listOf(
            "джарвис", "джарвес", "джарвез", "джервис", "жарвис", "джарвиз"
        )
    }

    override fun onCreate() {
        super.onCreate()
        running = true
        CrashLogger.init(applicationContext)

        try {
            startForegroundWithNotification()
        } catch (e: Throwable) {
            CrashLogger.log("ОШИБКА ЗАПУСКА ФОНОВОГО СЕРВИСА (нет разрешения на микрофон?)", e)
            running = false
            stopSelf()
            return
        }

        JarvisCore.init(applicationContext)

        worker.execute {
            try {
                var dir = findModelDir()
                if (dir == null) {
                    // Ищем модель Vosk в «Загрузках» (папкой или zip-файлом) и копируем к себе
                    importModelFromSharedStorage()
                    dir = findModelDir()
                }
                if (dir == null) {
                    JarvisCore.speakQuick("Не нашёл модель распознавания. Скачиваю, нужен интернет.")
                    downloadModel()
                    dir = findModelDir()
                }
                if (dir == null) {
                    JarvisCore.speakQuick("Не получилось. Положи папку vosk-model-small-ru-0.22 в Загрузки и перезапусти фоновый режим.")
                    return@execute
                }
                val loaded = Model(dir.absolutePath)
                mainHandler.post {
                    if (running) {
                        model = loaded
                        startMode(Mode.WAKE)
                    } else {
                        loaded.close()
                    }
                }
            } catch (e: Throwable) {
                CrashLogger.log("ОШИБКА ЗАГРУЗКИ МОДЕЛИ VOSK", e)
            }
        }
    }

    // ---------- Модель ----------

    private fun isValidModel(dir: File): Boolean {
        return dir.isDirectory && File(dir, "am").exists() && File(dir, "conf").exists()
    }

    private fun findModelDir(): File? {
        val candidates = listOf(
            File(filesDir, "vosk_ru"),
            File(filesDir, "vosk-model/$MODEL_NAME"),
            File(filesDir, "vosk-model")
        )
        return candidates.firstOrNull { isValidModel(it) }
    }

    private fun findValidModelUnder(dir: File, depth: Int, maxDepth: Int): File? {
        if (isValidModel(dir)) return dir
        if (depth >= maxDepth) return null
        val children = dir.listFiles() ?: return null
        for (c in children) {
            if (c.isDirectory) {
                val r = findValidModelUnder(c, depth + 1, maxDepth)
                if (r != null) return r
            }
        }
        return null
    }

    // Распаковывает zip с моделью и ставит её в папку приложения
    private fun installFromZip(zipFile: File): Boolean {
        val tmp = File(filesDir, "vosk_tmp")
        return try {
            tmp.deleteRecursively()
            tmp.mkdirs()

            val tmpPath = tmp.canonicalPath
            ZipInputStream(zipFile.inputStream().buffered()).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    val out = File(tmp, entry.name)
                    if (!out.canonicalPath.startsWith(tmpPath)) {
                        throw SecurityException("Плохой путь в архиве: ${entry.name}")
                    }
                    if (entry.isDirectory) {
                        out.mkdirs()
                    } else {
                        out.parentFile?.mkdirs()
                        FileOutputStream(out).use { fos -> zis.copyTo(fos) }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }

            val extracted = findValidModelUnder(tmp, 0, 3)
            if (extracted == null) {
                false
            } else {
                val target = File(filesDir, "vosk_ru")
                target.deleteRecursively()
                extracted.renameTo(target) && isValidModel(target)
            }
        } catch (e: Throwable) {
            CrashLogger.log("ОШИБКА УСТАНОВКИ МОДЕЛИ ИЗ ZIP", e)
            false
        } finally {
            tmp.deleteRecursively()
        }
    }

    private fun downloadModel() {
        val zipFile = File(filesDir, "vosk.zip")
        try {
            val conn = URL(MODEL_URL).openConnection() as HttpURLConnection
            conn.connectTimeout = 20000
            conn.readTimeout = 30000
            conn.inputStream.use { input ->
                FileOutputStream(zipFile).use { output -> input.copyTo(output) }
            }
            installFromZip(zipFile)
        } catch (e: Throwable) {
            CrashLogger.log("ОШИБКА СКАЧИВАНИЯ VOSK", e)
        } finally {
            zipFile.delete()
        }
    }

    // ---------- Поиск модели в общих папках телефона ----------

    private fun walk(dir: File, depth: Int, maxDepth: Int, match: (File) -> Boolean): File? {
        val children = dir.listFiles() ?: return null
        for (c in children) {
            if (match(c)) return c
        }
        if (depth >= maxDepth) return null
        for (c in children) {
            if (c.isDirectory && c.name != "Android" && !c.name.startsWith(".")) {
                val r = walk(c, depth + 1, maxDepth, match)
                if (r != null) return r
            }
        }
        return null
    }

    private fun searchShared(match: (File) -> Boolean): File? {
        val root = Environment.getExternalStorageDirectory()
        return walk(File(root, "Download"), 0, 5, match)
            ?: walk(File(root, "Downloads"), 0, 5, match)
            ?: walk(File(root, "Documents"), 0, 3, match)
            ?: walk(root, 0, 2, match)
    }

    private fun importModelFromSharedStorage() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) return
        try {
            // 1) готовая папка модели (где лежат am, conf, graph...)
            val folder = searchShared { it.isDirectory && isValidModel(it) }
            if (folder != null) {
                val tmp = File(filesDir, "vosk_tmp")
                tmp.deleteRecursively()
                if (folder.copyRecursively(tmp, true)) {
                    val target = File(filesDir, "vosk_ru")
                    target.deleteRecursively()
                    tmp.renameTo(target)
                }
                tmp.deleteRecursively()
                if (findModelDir() != null) return
            }
            // 2) zip-файл модели
            val zip = searchShared {
                it.isFile && it.extension.equals("zip", true) &&
                    it.name.contains("vosk", true) && it.length() > 20L * 1024 * 1024
            }
            if (zip != null) installFromZip(zip)
        } catch (e: Throwable) {
            CrashLogger.log("ОШИБКА ПОИСКА VOSK В ЗАГРУЗКАХ", e)
        }
    }

    // ---------- Прослушивание ----------

    private fun stopSpeech() {
        session++
        try {
            speech?.stop()
        } catch (_: Throwable) {
        }
        try {
            speech?.shutdown()
        } catch (_: Throwable) {
        }
        speech = null
        try {
            recognizer?.close()
        } catch (_: Throwable) {
        }
        recognizer = null
    }

    private fun startMode(newMode: Mode) {
        if (!running) return
        val m = model ?: return
        stopSpeech()
        val id = ++session

        try {
            val rec = if (newMode == Mode.WAKE) {
                val grammar = JSONArray(WAKE_WORDS + "[unk]").toString()
                Recognizer(m, SAMPLE_RATE, grammar).also { it.setWords(true) }
            } else {
                Recognizer(m, SAMPLE_RATE)
            }
            recognizer = rec
            val svc = SpeechService(rec, SAMPLE_RATE)
            speech = svc
            mode = newMode

            val listener = object : RecognitionListener {
                override fun onPartialResult(hypothesis: String?) {}

                override fun onResult(hypothesis: String?) {
                    if (id != session || !running) return
                    if (newMode == Mode.WAKE) {
                        if (isWakeWord(hypothesis)) onWakeWord()
                    } else {
                        val text = extractText(hypothesis)
                        if (text.isNotBlank()) onCommand(text)
                    }
                }

                override fun onFinalResult(hypothesis: String?) {}

                override fun onError(exception: Exception?) {
                    if (id != session || !running) return
                    CrashLogger.log("ОШИБКА VOSK", exception)
                    mainHandler.postDelayed({ startMode(Mode.WAKE) }, 2000L)
                }

                override fun onTimeout() {
                    if (id != session || !running) return
                    mainHandler.postDelayed({ startMode(Mode.WAKE) }, 300L)
                }
            }

            if (newMode == Mode.COMMAND) {
                svc.startListening(listener, COMMAND_TIMEOUT_MS)
            } else {
                svc.startListening(listener)
            }
        } catch (e: Throwable) {
            CrashLogger.log("ОШИБКА ЗАПУСКА ПРОСЛУШИВАНИЯ ($newMode)", e)
            mainHandler.postDelayed({ startMode(Mode.WAKE) }, 3000L)
        }
    }

    private fun extractText(hypothesis: String?): String {
        if (hypothesis == null) return ""
        return try {
            JSONObject(hypothesis).optString("text").trim()
        } catch (_: Exception) {
            ""
        }
    }

    private fun isWakeWord(hypothesis: String?): Boolean {
        if (hypothesis == null) return false
        return try {
            val obj = JSONObject(hypothesis)
            val text = obj.optString("text").lowercase().trim()
            if (text.isEmpty()) return false
            val words = text.split(" ").filter { it.isNotEmpty() }
            if (words.none { it in WAKE_WORDS }) return false

            val arr = obj.optJSONArray("result") ?: return true
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                if (item.optString("word") in WAKE_WORDS && item.optDouble("conf", 1.0) >= MIN_CONF) {
                    return true
                }
            }
            false
        } catch (_: Exception) {
            false
        }
    }

    private fun onWakeWord() {
        mode = Mode.IDLE
        stopSpeech()
        JarvisCore.speakQuick("Да, сэр?")
        // Ждём, пока Джарвис договорит, чтобы микрофон не услышал его самого
        mainHandler.postDelayed({ startMode(Mode.COMMAND) }, 1300L)
    }

    private fun onCommand(text: String) {
        mode = Mode.IDLE
        stopSpeech()
        JarvisCore.handleCommand(text)
        // Пока Джарвис отвечает, не слушаем слово активации, чтобы не поймать эхо
        mainHandler.postDelayed({ startMode(Mode.WAKE) }, 3000L)
    }

    // ---------- Сервис ----------

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    private fun startForegroundWithNotification() {
        val channelId = "jarvis_listening"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(channelId, "Джарвис слушает", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Ждёт слово «Джарвис»"
                setSound(null, null)
                enableVibration(false)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        val notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("Джарвис в спящем режиме")
            .setContentText("Скажите «Джарвис» для активации")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
        ServiceCompat.startForeground(this, 1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
    }

    override fun onDestroy() {
        running = false
        mainHandler.removeCallbacksAndMessages(null)
        stopSpeech()
        try {
            model?.close()
        } catch (_: Throwable) {
        }
        model = null
        worker.shutdownNow()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

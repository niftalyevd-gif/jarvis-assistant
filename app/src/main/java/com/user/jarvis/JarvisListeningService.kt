package com.user.jarvis

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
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
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.zip.ZipInputStream

/**
 * Тихое фоновое прослушивание.
 *
 * Как это работает:
 * 1. Микрофон читается напрямую (без писка). Пока тишина, распознавание не запускается.
 * 2. Когда ты говоришь, фраза записывается целиком и после паузы обрабатывается.
 * 3. Проход 1 (узкий словарь): ищем «Джарвис» В НАЧАЛЕ фразы. Если его нет, фраза игнорируется
 *    (телевизор, разговоры, шум).
 * 4. Проход 2 (полный словарь): звук ПОСЛЕ слова «Джарвис» распознаётся как команда.
 *    Так «Джарвис, открой ватсап» срабатывает с первого раза, одной фразой.
 * 5. Если сказано только «Джарвис», он отвечает «Да, сэр?» и 8 секунд ждёт команду без повторного «Джарвис».
 */
class JarvisListeningService : Service() {

    private enum class State { WAKE, AWAIT }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val loader = Executors.newSingleThreadExecutor()
    private val decoder = Executors.newSingleThreadExecutor()

    @Volatile
    private var running = false

    @Volatile
    private var model: Model? = null

    @Volatile
    private var wakeRec: Recognizer? = null

    @Volatile
    private var fullRec: Recognizer? = null

    @Volatile
    private var audioThread: Thread? = null

    @Volatile
    private var state = State.WAKE

    @Volatile
    private var awaitDeadline = 0L

    // Фразы, начатые до этого момента, игнорируем (там эхо голоса самого Джарвиса)
    @Volatile
    private var deafUntil = 0L

    companion object {
        private const val MODEL_NAME = "vosk-model-small-ru-0.22"
        private const val MODEL_URL = "https://alphacephei.com/vosk/models/$MODEL_NAME.zip"

        private const val SAMPLE_RATE_INT = 16000
        private const val SAMPLE_RATE_F = 16000f

        // ---------- НАСТРОЙКИ (меняй, если нужно) ----------

        // Минимальная громкость голоса. Реагирует на телевизор или тихие звуки: увеличь (500, 700).
        // Не слышит тебя при обычной речи: уменьши (250).
        private const val MIN_RMS = 350.0
        private const val MAX_RMS = 1400.0
        private const val NOISE_FACTOR = 3.0

        // Насколько модель должна быть уверена в слове «Джарвис» (0..1).
        // Реагирует на лишнее: 0.75-0.8. Не слышит тебя: 0.5.
        private const val MIN_CONF = 0.65

        // Допустимая длина слова «Джарвис» в секундах (отсекает щелчки и длинные слова)
        private const val MIN_WAKE_SEC = 0.25
        private const val MAX_WAKE_SEC = 1.4

        // Если после «Джарвис» больше слов, чем тут, это чужой разговор или телевизор
        private const val MAX_COMMAND_WORDS = 14

        // Сколько ждём команду после «Да, сэр?»
        private const val AWAIT_MS = 8000L

        // Пауза в прослушивании после «Да, сэр?» (пока он говорит) и после выполнения команды
        private const val ACK_DEAF_MS = 1700L
        private const val AFTER_COMMAND_DEAF_MS = 1200L

        // ---------- Технические значения ----------
        private const val CHUNK = 1600                 // 0,1 секунды звука
        private const val CHUNK_MS = 100L
        private const val PRE_ROLL_CHUNKS = 3          // добавляем 0,3 с звука до начала фразы
        private const val END_SILENCE_CHUNKS = 7       // 0,7 с тишины = конец фразы
        private const val MAX_UTT_CHUNKS = 120         // максимум 12 секунд на фразу
        private const val MIN_VOICED_CHUNKS = 3        // минимум 0,3 с голоса

        private val WAKE_WORDS = listOf(
            "джарвис", "джарвес", "джарвез", "джервис", "жарвис", "джарвиз"
        )

        // Для очистки начала команды: «джарвис», его обрывки, слова-паразиты
        private val wakeLike = Regex("^(?:дж|ж|ч|дз|д)[аеэи]р[вб][иеы][сзц]$")
        private val wakeFragments = setOf("вис", "джар", "жар", "чар", "вес", "виз", "джер")
        private val leadFillers = setOf("эй", "слушай", "ну", "так", "короче")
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

        loader.execute {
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
                if (!running) {
                    loaded.close()
                    return@execute
                }
                model = loaded

                // Оба распознавателя создаём на потоке распознавания, он же ими и пользуется
                decoder.execute {
                    try {
                        val grammar = JSONArray(WAKE_WORDS + "[unk]").toString()
                        wakeRec = Recognizer(loaded, SAMPLE_RATE_F, grammar).also { it.setWords(true) }
                        fullRec = Recognizer(loaded, SAMPLE_RATE_F)
                    } catch (e: Throwable) {
                        CrashLogger.log("ОШИБКА СОЗДАНИЯ РАСПОЗНАВАТЕЛЕЙ", e)
                    }
                }

                startAudioLoop()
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

    // ---------- Запись звука ----------

    private fun startAudioLoop() {
        if (audioThread != null) return
        val t = Thread({ audioLoop() }, "jarvis-audio")
        audioThread = t
        t.start()
    }

    private fun rms(a: ShortArray): Double {
        if (a.isEmpty()) return 0.0
        var sum = 0.0
        for (s in a) {
            val v = s.toDouble()
            sum += v * v
        }
        return Math.sqrt(sum / a.size)
    }

    private fun audioLoop() {
        var record: AudioRecord? = null
        try {
            val minBuf = AudioRecord.getMinBufferSize(
                SAMPLE_RATE_INT,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuf <= 0) {
                CrashLogger.log("AudioRecord: неподходящий размер буфера ($minBuf)")
                return
            }

            record = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE_INT,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuf, CHUNK * 2 * 4)
            )

            if (record.state != AudioRecord.STATE_INITIALIZED) {
                CrashLogger.log("AudioRecord не запустился (нет разрешения на микрофон или микрофон занят)")
                return
            }

            record.startRecording()

            val buf = ShortArray(CHUNK)
            val preRoll = ArrayDeque<ShortArray>()
            val utt = ArrayList<ShortArray>()
            var inSpeech = false
            var voiced = 0
            var quiet = 0
            var noise = 150.0
            var sumRms = 0.0
            var uttStart = 0L

            while (running) {
                val n = record.read(buf, 0, CHUNK)
                if (n < 0) {
                    CrashLogger.log("AudioRecord.read вернул ошибку $n")
                    break
                }
                if (n == 0) continue

                val chunk = buf.copyOf(n)
                val level = rms(chunk)
                val threshold = (noise * NOISE_FACTOR).coerceIn(MIN_RMS, MAX_RMS)

                if (!inSpeech) {
                    if (level < threshold) noise = noise * 0.97 + level * 0.03
                    preRoll.addLast(chunk)
                    while (preRoll.size > PRE_ROLL_CHUNKS) preRoll.removeFirst()

                    if (level >= threshold) {
                        inSpeech = true
                        utt.clear()
                        utt.addAll(preRoll)
                        preRoll.clear()
                        voiced = 1
                        quiet = 0
                        sumRms = level
                        uttStart = System.currentTimeMillis() - (utt.size - 1) * CHUNK_MS
                    }
                } else {
                    utt.add(chunk)
                    sumRms += level
                    if (level >= threshold * 0.6) {
                        quiet = 0
                        if (level >= threshold) voiced++
                    } else {
                        quiet++
                    }

                    val tooLong = utt.size >= MAX_UTT_CHUNKS
                    if (quiet >= END_SILENCE_CHUNKS || tooLong) {
                        inSpeech = false
                        if (tooLong) {
                            // Постоянный шум (например, телевизор): подстраиваем порог под него
                            noise = (sumRms / utt.size * 0.7).coerceAtMost(600.0)
                        }
                        if (voiced >= MIN_VOICED_CHUNKS) submit(utt, uttStart)
                        utt.clear()
                    }
                }
            }
        } catch (e: Throwable) {
            CrashLogger.log("ОШИБКА ЗАПИСИ ЗВУКА", e)
        } finally {
            try {
                record?.stop()
            } catch (_: Throwable) {
            }
            try {
                record?.release()
            } catch (_: Throwable) {
            }
            audioThread = null
        }
    }

    private fun submit(chunks: List<ShortArray>, startedAt: Long) {
        var total = 0
        for (c in chunks) total += c.size
        val pcm = ShortArray(total)
        var off = 0
        for (c in chunks) {
            System.arraycopy(c, 0, pcm, off, c.size)
            off += c.size
        }
        try {
            decoder.execute { processUtterance(pcm, startedAt) }
        } catch (_: Throwable) {
        }
    }

    // ---------- Распознавание ----------

    private fun processUtterance(pcm: ShortArray, startedAt: Long) {
        if (!running) return
        try {
            // Фраза началась, пока Джарвис говорил сам: это эхо
            if (startedAt < deafUntil) return

            val now = System.currentTimeMillis()

            // Ждём команду после «Да, сэр?»: слово «Джарвис» повторять не нужно
            if (state == State.AWAIT && now <= awaitDeadline) {
                val text = cleanCommand(decodeFull(pcm, 0))
                if (text.isBlank()) return
                if (text.split(" ").size > MAX_COMMAND_WORDS) return
                state = State.WAKE
                dispatch(text)
                return
            }
            state = State.WAKE

            val hit = detectWake(pcm) ?: return

            // Команда сказана в той же фразе: «Джарвис, открой ватсап»
            val rest = cleanCommand(decodeFull(pcm, hit))
            if (rest.isBlank()) {
                enterAwait()
                return
            }
            if (rest.split(" ").size > MAX_COMMAND_WORDS) return
            dispatch(rest)
        } catch (e: Throwable) {
            CrashLogger.log("ОШИБКА РАСПОЗНАВАНИЯ ФРАЗЫ", e)
        }
    }

    private fun feed(rec: Recognizer, pcm: ShortArray, from: Int) {
        val tmp = ShortArray(4000)
        var off = from
        while (off < pcm.size) {
            val len = minOf(4000, pcm.size - off)
            System.arraycopy(pcm, off, tmp, 0, len)
            rec.acceptWaveForm(tmp, len)
            off += len
        }
    }

    /**
     * Проход 1: ищем «Джарвис» в начале фразы.
     * Возвращает номер отсчёта, с которого начинается команда, или null, если это не обращение.
     */
    private fun detectWake(pcm: ShortArray): Int? {
        val rec = wakeRec ?: return null
        rec.reset()
        feed(rec, pcm, 0)
        val json = rec.finalResult

        val arr = try {
            JSONObject(json).optJSONArray("result")
        } catch (_: Exception) {
            null
        }
        if (arr == null) return null

        // Слово активации должно стоять в самом начале (допускаем одно слово-мусор перед ним)
        for (i in 0 until minOf(arr.length(), 2)) {
            val item = arr.optJSONObject(i) ?: continue
            val word = item.optString("word").lowercase()
            if (word == "[unk]") continue
            if (word !in WAKE_WORDS) return null

            val conf = item.optDouble("conf", 0.0)
            val start = item.optDouble("start", 0.0)
            val end = item.optDouble("end", 0.0)
            val duration = end - start
            if (conf < MIN_CONF) return null
            if (duration < MIN_WAKE_SEC || duration > MAX_WAKE_SEC) return null

            return ((end + 0.05) * SAMPLE_RATE_INT).toInt()
        }
        return null
    }

    // Проход 2: полный словарь, распознаём всё, что идёт после слова «Джарвис»
    private fun decodeFull(pcm: ShortArray, from: Int): String {
        val rec = fullRec ?: return ""
        val start = from.coerceIn(0, pcm.size)
        if (pcm.size - start < CHUNK) return ""
        rec.reset()
        feed(rec, pcm, start)
        return extractText(rec.finalResult)
    }

    private fun extractText(hypothesis: String?): String {
        if (hypothesis == null) return ""
        return try {
            JSONObject(hypothesis).optString("text").trim()
        } catch (_: Exception) {
            ""
        }
    }

    // Убирает в начале команды «джарвис», его обрывки и слова-паразиты
    private fun cleanCommand(raw: String): String {
        val words = raw.lowercase()
            .split(" ")
            .filter { it.isNotEmpty() && it != "[unk]" }
            .toMutableList()

        while (words.isNotEmpty()) {
            val w = words[0]
            if (wakeLike.matches(w) || w in wakeFragments || w in WAKE_WORDS || w in leadFillers) {
                words.removeAt(0)
            } else if (words.size >= 2 && wakeLike.matches(w + words[1])) {
                words.removeAt(0)
                words.removeAt(0)
            } else {
                break
            }
        }
        return words.joinToString(" ")
    }

    private fun enterAwait() {
        val now = System.currentTimeMillis()
        deafUntil = now + ACK_DEAF_MS
        awaitDeadline = now + ACK_DEAF_MS + AWAIT_MS
        state = State.AWAIT
        mainHandler.post {
            if (running) {
                JarvisCore.speakQuick(if (Personality.rudeModeEnabled) "Ну?" else "Да, сэр?")
            }
        }
    }

    private fun dispatch(text: String) {
        deafUntil = System.currentTimeMillis() + AFTER_COMMAND_DEAF_MS
        mainHandler.post {
            if (running) JarvisCore.handleCommand(text)
        }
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

        // Закрываем распознаватели на том же потоке, на котором они работают
        try {
            decoder.execute {
                try {
                    wakeRec?.close()
                } catch (_: Throwable) {
                }
                try {
                    fullRec?.close()
                } catch (_: Throwable) {
                }
                try {
                    model?.close()
                } catch (_: Throwable) {
                }
                wakeRec = null
                fullRec = null
                model = null
            }
        } catch (_: Throwable) {
        }
        decoder.shutdown()
        loader.shutdownNow()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

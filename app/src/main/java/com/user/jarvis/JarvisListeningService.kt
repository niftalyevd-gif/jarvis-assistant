package com.user.jarvis

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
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
import android.os.PowerManager
import android.speech.SpeechRecognizer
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
import java.util.Locale
import java.util.concurrent.Executors
import java.util.zip.ZipInputStream

/**
 * Тихое фоновое прослушивание.
 *
 * Как это работает:
 * 1. Микрофон читается напрямую (без писка). Пока тишина, распознавание не запускается.
 * 2. Когда ты говоришь, фраза записывается целиком и после паузы обрабатывается.
 * 3. Vosk (узкий словарь) ищет «Атлас» В НАЧАЛЕ фразы. Если его нет, фраза игнорируется
 *    (телевизор, разговоры, шум).
 * 4. Простая команда в той же фразе («Атлас, открой ватсап») выполняется сразу (Vosk, полный словарь).
 * 5. Если сказано только «Атлас» или это команда-сообщение («напиши ...»), Атлас отвечает
 *    «Да, сэр?» и команду слушает Google (то же распознавание, что в сфере): имена, приложения
 *    и текст сообщений распознаются намного точнее. Если Google недоступен, команду слушает Vosk.
 */
class JarvisListeningService : Service() {

    private enum class State { WAKE, AWAIT }

    private class WakeHit(
        val commandFrom: Int,
        val startSec: Double,
        val conf: Double,
        val rms: Double
    )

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

    // Фразы, начатые до этого момента, игнорируем (там эхо голоса самого Атласа)
    @Volatile
    private var deafUntil = 0L

    // Пока Google слушает команду, микрофон принадлежит ему
    @Volatile
    private var micPaused = false

    @Volatile
    private var googleActive = false

    private var voice: VoiceRecognitionManager? = null

    // Режим продолжения: до этого момента команды принимаются без «Атлас»
    @Volatile
    private var followUntil = 0L

    // Когда Атлас последний раз думал или говорил
    @Volatile
    private var lastBusyAt = 0L

    // Не даёт процессору заснуть при выключенном экране (без этого HiOS/Tecno усыпляет прослушивание)
    private var wakeLock: PowerManager.WakeLock? = null
    private val googleTimeout = Runnable { finishGoogle(null) }

    companion object {
        /** true, если сервис остановил сам пользователь (кнопка, «Атлас, выключись»). Тогда не перезапускаем. */
        @Volatile
        var stoppedByUser = false

        /** true, пока открыт разговорный режим: фон отдаёт ему микрофон. */
        @Volatile
        var voiceChatActive = false

        private const val FOLLOW_MS = 10000L
        private val followStop = setOf("все", "всё", "спасибо", "отбой", "хватит", "все спасибо", "всё спасибо")

        private const val RESTART_DELAY_MS = 2500L

        /** Планирует перезапуск сервиса, если его остановила система, а не пользователь. */
        fun scheduleRestart(context: Context, reason: String) {
            if (stoppedByUser) return
            try {
                val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
                val pi = PendingIntent.getForegroundService(
                    context,
                    77,
                    Intent(context, JarvisListeningService::class.java),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
                am.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    System.currentTimeMillis() + RESTART_DELAY_MS,
                    pi
                )
                JarvisUiState.log(JarvisUiState.Kind.INFO, "Перезапуск через 2 сек ($reason)")
            } catch (e: Throwable) {
                CrashLogger.log("НЕ УДАЛОСЬ ЗАПЛАНИРОВАТЬ ПЕРЕЗАПУСК СЕРВИСА", e)
            }
        }

        private const val MODEL_NAME = "vosk-model-small-ru-0.22"
        private const val MODEL_URL = "https://alphacephei.com/vosk/models/$MODEL_NAME.zip"

        private const val SAMPLE_RATE_INT = 16000
        private const val SAMPLE_RATE_F = 16000f

        // ---------- НАСТРОЙКИ (меняй, если нужно) ----------

        // Минимальная громкость голоса. Реагирует на телевизор или тихие звуки: увеличь (500, 700).
        // Не слышит тебя при обычной речи: уменьши (250).
        private const val MIN_RMS = 250.0
        private const val MAX_RMS = 1400.0
        private const val NOISE_FACTOR = 3.0

        // Насколько модель должна быть уверена в слове «Атлас» (0..1).
        // Реагирует на лишнее: 0.75-0.8. Не слышит тебя: 0.5.
        private const val MIN_CONF = 0.55

        // Слово «Атлас» должно прозвучать в самом начале фразы (секунды от начала записи).
        // Телевизор и чужие разговоры почти никогда не начинаются именно с него.
        private const val MAX_WAKE_START_SEC = 0.9

        // Громкость самого слова «Атлас» (обычная речь рядом с телефоном).
        // Реагирует на телевизор: увеличь (800, 1000). Не слышит тебя: уменьши (400).
        private const val MIN_WAKE_RMS = 350.0

        // Если одно слово «Атлас» без команды, вся фраза должна быть короткой (секунды).
        // Иначе это чужая речь, где случайно прозвучало похожее слово.
        private const val WAKE_ONLY_MAX_SEC = 2.5

        // Второй проверяющий проход: полная модель тоже должна услышать «Атлас» в начале фразы.
        // Это главная защита от ложных срабатываний. false = отключить проверку.
        private const val VERIFY_WITH_FULL_MODEL = false 

        // Если полная модель ничего не разобрала, слово принимаем только при такой уверенности
        private const val VERIFY_BLANK_MIN_CONF = 0.70

        // Допустимая длина слова «Атлас» в секундах (отсекает щелчки и длинные слова)
        private const val MIN_WAKE_SEC = 0.25
        private const val MAX_WAKE_SEC = 1.4

        // Если после «Атлас» больше слов, чем тут, это чужой разговор или телевизор
        private const val MAX_COMMAND_WORDS = 14

        // Команду после «Да, сэр?» слушает Google (как в сфере). false = всегда Vosk.
        private const val USE_GOOGLE_FOR_COMMANDS = true

        // Сообщения («напиши ...») всегда уходят на Google, чтобы имя и текст распознались точно
        private const val MESSAGES_VIA_GOOGLE = true

        // Сколько максимум слушает Google
        private const val GOOGLE_MAX_MS = 12000L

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
            "атлас", "атлаз", "atlas", "атласа", "атласу", "атласе"
        )

        // Для очистки начала команды: «атлас», его обрывки, слова-паразиты
        private val wakeLike = Regex("^а?тл[ао][сзц](?:а|у|е|ом|ы)?$")
        private val wakeFragments = setOf("атл", "тлас", "атла", "атас")
        private val leadFillers = setOf("эй", "слушай", "ну", "так", "короче")
        private val messageVerb = Regex("^(?:напи[а-я]*|отправ[а-я]*|пошли|скинь|кинь|черкни|шли)$")
    }

    // ---------- Чувствительность (ползунок в настройках, 0..100, 50 = как раньше) ----------

    private fun sens(): Int = JarvisSettings.sensitivity(applicationContext)

    // 2.0 (строго) ... 1.0 (как раньше) ... 0.5 (очень чутко)
    private fun sensScale(): Double = Math.pow(2.0, (50 - sens()) / 50.0)

    private fun minRmsNow(): Double = MIN_RMS * sensScale()
    private fun maxRmsNow(): Double = MAX_RMS * sensScale()
    private fun minWakeRmsNow(): Double = MIN_WAKE_RMS * sensScale()
    private fun minConfNow(): Double = (MIN_CONF + (50 - sens()) / 50.0 * 0.15).coerceIn(0.5, 0.9)
    private fun maxWakeStartNow(): Double = MAX_WAKE_START_SEC + (sens() - 50) / 50.0 * 0.4

    private fun fmt(v: Double): String = String.format(Locale.US, "%.2f", v)

    private fun acquireWakeLock() {
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            val wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "jarvis:listening")
            wl.setReferenceCounted(false)
            wl.acquire()
            wakeLock = wl
        } catch (e: Throwable) {
            CrashLogger.log("ОШИБКА WAKE_LOCK", e)
        }
    }

    private fun releaseWakeLock() {
        try {
            wakeLock?.let { if (it.isHeld) it.release() }
        } catch (_: Throwable) {
        }
        wakeLock = null
    }

    override fun onCreate() {
        super.onCreate()
        running = true
        stoppedByUser = false
        CrashLogger.init(applicationContext)
        JarvisUiState.init(applicationContext)

        try {
            startForegroundWithNotification()
        } catch (e: Throwable) {
            CrashLogger.log("ОШИБКА ЗАПУСКА ФОНОВОГО СЕРВИСА (нет разрешения на микрофон?)", e)
            running = false
            stopSelf()
            return
        }

        acquireWakeLock()
        JarvisUiState.serviceRunning = true
        JarvisUiState.micOk = false
        JarvisUiState.serviceStatus = "Загружаю модель распознавания…"
        JarvisUiState.log(JarvisUiState.Kind.INFO, "Сервис голосового помощника запущен")
        JarvisWidget.refresh(applicationContext)

        JarvisCore.init(applicationContext)

        loader.execute {
            try {
                var dir = findModelDir()
                if (dir == null) {
                    installFromAssets()
                    dir = findModelDir()
                }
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
                    JarvisUiState.serviceStatus = "Нет модели Vosk (положи её в Загрузки)"
                    JarvisUiState.log(JarvisUiState.Kind.ERROR, "Ошибка: модель распознавания Vosk не найдена")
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
                GigaAm.prepare(applicationContext)
            } catch (e: Throwable) {
                CrashLogger.log("ОШИБКА ЗАГРУЗКИ МОДЕЛИ VOSK", e)
                JarvisUiState.serviceStatus = "Ошибка загрузки модели, выключи и включи фон"
                JarvisUiState.log(JarvisUiState.Kind.ERROR, "Модель не загрузилась: ${e.message}")
                // Повреждённую копию удаляем, при следующем запуске она распакуется заново
                File(filesDir, "vosk_ru").deleteRecursively()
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

    // Модель, вшитая в APK при сборке на GitHub
    private fun installFromAssets() {
        val zipFile = File(filesDir, "vosk_asset.zip")
        try {
            assets.open("vosk-model-ru.zip").use { input ->
                FileOutputStream(zipFile).use { output -> input.copyTo(output) }
            }
            installFromZip(zipFile)
        } catch (e: Throwable) {
            CrashLogger.log("ОШИБКА РАСПАКОВКИ МОДЕЛИ ИЗ APK", e)
        } finally {
            zipFile.delete()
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

    private fun fileLog(msg: String) {
        CrashLogger.log("[Фон] $msg")
    }

    private fun dbg(msg: String) {
        fileLog(msg)
        JarvisUiState.live(JarvisUiState.Kind.INFO, msg)
    }

    private fun warn(msg: String) {
        fileLog(msg)
        JarvisUiState.live(JarvisUiState.Kind.WARN, msg)
    }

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

    private fun openMic(): AudioRecord? {
        return openMicWith(MediaRecorder.AudioSource.VOICE_RECOGNITION)
            ?: openMicWith(MediaRecorder.AudioSource.MIC)
    }

    private fun openMicWith(source: Int): AudioRecord? {
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE_INT,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) {
            CrashLogger.log("AudioRecord: неподходящий размер буфера ($minBuf)")
            return null
        }
        val r = try {
            AudioRecord(
                source,
                SAMPLE_RATE_INT,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuf, CHUNK * 2 * 4)
            )
        } catch (e: Throwable) {
            CrashLogger.log("AudioRecord: ошибка создания", e)
            return null
        }
        if (r.state != AudioRecord.STATE_INITIALIZED) {
            try {
                r.release()
            } catch (_: Throwable) {
            }
            return null
        }
        return try {
            r.startRecording()
            r
        } catch (e: Throwable) {
            try {
                r.release()
            } catch (_: Throwable) {
            }
            null
        }
    }

    private fun closeMic(r: AudioRecord?) {
        try {
            r?.stop()
        } catch (_: Throwable) {
        }
        try {
            r?.release()
        } catch (_: Throwable) {
        }
    }

    private fun audioLoop() {
        var record: AudioRecord? = null
        var openFails = 0
        var silentChunks = 0
        val buf = ShortArray(CHUNK)
        val preRoll = ArrayDeque<ShortArray>()
        val utt = ArrayList<ShortArray>()
        var inSpeech = false
        var voiced = 0
        var quiet = 0
        var noise = 150.0
        var sumRms = 0.0
        var uttStart = 0L

        try {
            while (running) {
                // Пока Google слушает команду, микрофон отдаём ему
                if (micPaused || voiceChatActive) {
                    followUntil = 0L
                    if (record != null) {
                        closeMic(record)
                        record = null
                    }
                    inSpeech = false
                    utt.clear()
                    preRoll.clear()
                    Thread.sleep(60)
                    continue
                }

                if (record == null) {
                    record = openMic()
                    if (record == null) {
                        // Раньше после 30 неудач прослушивание навсегда останавливалось. Теперь пробуем снова и снова.
                        openFails++
                        JarvisUiState.micOk = false
                        JarvisUiState.serviceStatus = "Микрофон недоступен, пробую снова…"
                        if (openFails == 1 || openFails % 20 == 0) {
                            fileLog("Микрофон не открылся ($openFails раз подряд), продолжаю пробовать")
                            JarvisUiState.live(JarvisUiState.Kind.ERROR, "Микрофон не открылся ($openFails)")
                        }
                        Thread.sleep(if (openFails < 10) 500L else 3000L)
                        continue
                    }
                    if (openFails > 0) {
                        dbg("Микрофон снова открыт после $openFails неудач")
                    }
                    openFails = 0
                    silentChunks = 0
                    JarvisUiState.micOk = true
                    JarvisUiState.serviceStatus = "Слушаю: жду слово «Атлас»"
                }

                val rec = record ?: continue
                val n = rec.read(buf, 0, CHUNK)
                if (n < 0) {
                    CrashLogger.log("AudioRecord.read вернул ошибку $n")
                    closeMic(rec)
                    record = null
                    Thread.sleep(300)
                    continue
                }
                if (n == 0) continue

                val chunk = buf.copyOf(n)

                // Окно разговора начинает отсчёт только после того, как Атлас договорил
                val t = System.currentTimeMillis()
                if (JarvisCore.isBusy()) {
                    lastBusyAt = t
                    if (followUntil > 0L) followUntil = t + FOLLOW_MS
                }
                if (followUntil > 0L) {
                    if (t > followUntil) {
                        followUntil = 0L
                        JarvisUiState.serviceStatus = "Слушаю: жду слово «Атлас»"
                    } else {
                        JarvisUiState.serviceStatus = "Слушаю, можно без «Атлас»"
                    }
                }
                val level = rms(chunk)

                // Android 12 отдаёт чистые нули, если микрофон занят другим приложением или звонком.
                // Раньше это не замечалось, и Атлас становился глухим до перезапуска.
                var peak = 0
                for (smp in chunk) {
                    val a = Math.abs(smp.toInt())
                    if (a > peak) peak = a
                }
                if (peak == 0) {
                    silentChunks++
                    if (silentChunks >= 50) {
                        warn("Микрофон отдаёт тишину 5 секунд подряд, переоткрываю")
                        JarvisUiState.micOk = false
                        JarvisUiState.serviceStatus = "Микрофон молчит (занят другим приложением?)"
                        closeMic(rec)
                        record = null
                        silentChunks = 0
                        inSpeech = false
                        utt.clear()
                        preRoll.clear()
                        Thread.sleep(300)
                        continue
                    }
                } else {
                    silentChunks = 0
                }

                val threshold = (noise * NOISE_FACTOR).coerceIn(minRmsNow(), maxRmsNow())
                JarvisUiState.micLevelRaw = level.toFloat()
                JarvisUiState.micThreshold = threshold.toFloat()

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
            closeMic(record)
            audioThread = null
            JarvisUiState.micOk = false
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
        if (QuietMode.isQuiet(applicationContext)) return
        try {
            // Сейчас команду слушает Google
            if (micPaused || googleActive) return

            // Фраза началась, пока Атлас говорил сам: это эхо
            if (startedAt < deafUntil) return

            val now = System.currentTimeMillis()

            // Google был недоступен: ждём команду через Vosk, слово «Атлас» повторять не нужно
            if (state == State.AWAIT && now <= awaitDeadline) {
                val text = cleanCommand(decodeCommand(pcm, 0))
                dbg("Команда после ожидания: «$text»")
                if (text.isBlank()) return
                if (text.split(" ").size > MAX_COMMAND_WORDS) return
                state = State.WAKE
                dispatch(text)
                return
            }
            state = State.WAKE

            // Продолжение разговора: слово «Атлас» не нужно
            if (startedAt <= followUntil) {
                if (startedAt + 100 < lastBusyAt || JarvisCore.isSpeaking()) {
                    // это голос самого Атласа; «Атлас, стоп» проверяем обычным путём ниже
                } else if (rms(pcm) >= minWakeRmsNow() * 0.6) {
                    val text = cleanCommand(decodeCommand(pcm, 0))
                    if (text in followStop) {
                        followUntil = 0L
                        JarvisUiState.serviceStatus = "Слушаю: жду слово «Атлас»"
                        return
                    }
                    if (text.isNotBlank() && text.split(" ").size <= MAX_COMMAND_WORDS) {
                        dbg("Продолжение разговора: «$text»")
                        dispatch(text)
                    }
                    return
                } else {
                    return
                }
            }

            val eventsBefore = JarvisUiState.eventCounter
            val hit = detectWake(pcm)
            if (hit == null) {
                // Vosk слова не узнал: перепроверяем GigaAM
                val command = gigaWake(pcm)
                if (command != null) {
                    handleWakeCommand(command, pcm)
                    return
                }
                // Если detectWake сам не назвал причину, показываем, что это была речь без «Атлас»
                if (JarvisUiState.eventCounter == eventsBefore) {
                    if (JarvisUiState.diagnosticsOpen) {
                        val heardText = decodeFull(pcm, 0)
                        if (heardText.isBlank()) {
                            JarvisUiState.live(JarvisUiState.Kind.WAIT, "Речь без «Атлас» (слова не разобрал)")
                        } else {
                            JarvisUiState.live(JarvisUiState.Kind.WAIT, "Услышал: «$heardText» (нет «Атлас» в начале)")
                            JarvisUiState.setRecognized(heardText, false)
                        }
                    } else {
                        JarvisUiState.live(JarvisUiState.Kind.WAIT, "Речь без «Атлас», игнорирую")
                    }
                }
                return
            }

            // Проверка вторым проходом: полная модель тоже должна услышать «Атлас» в начале
            if (VERIFY_WITH_FULL_MODEL) {
                val whole = decodeFull(pcm, 0)
                if (!startsWithWake(whole, hit.conf)) {
                    warn("«Атлас» отклонён проверкой: полная модель услышала «$whole»")
                    return
                }
            }

            // Команда сказана в той же фразе: «Атлас, открой ватсап»
            handleWakeCommand(cleanCommand(decodeCommand(pcm, hit.commandFrom)), pcm)
        } catch (e: Throwable) {
            CrashLogger.log("ОШИБКА РАСПОЗНАВАНИЯ ФРАЗЫ", e)
        }
    }

    private fun isWakeLike(w: String): Boolean {
        return wakeLike.matches(w) || w in WAKE_WORDS || w in wakeFragments
    }

    // Полная модель должна услышать «Атлас» среди первых слов фразы
    private fun startsWithWake(fullText: String, wakeConf: Double): Boolean {
        val words = fullText.lowercase()
            .split(" ")
            .filter { it.isNotEmpty() && it != "[unk]" }
        if (words.isEmpty()) return wakeConf >= VERIFY_BLANK_MIN_CONF

        val first = words[0]
        if (isWakeLike(first)) return true
        if (first in leadFillers && words.size >= 2 && isWakeLike(words[1])) return true
        if (words.size >= 2 && wakeLike.matches(first + words[1])) return true
        return false
    }

    private fun segmentRms(pcm: ShortArray, fromSec: Double, toSec: Double): Double {
        val a = (fromSec * SAMPLE_RATE_INT).toInt().coerceIn(0, pcm.size)
        val b = (toSec * SAMPLE_RATE_INT).toInt().coerceIn(a, pcm.size)
        if (b - a < 100) return 0.0
        return rms(pcm.copyOfRange(a, b))
    }

    private fun looksLikeMessageCommand(text: String): Boolean {
        val first = text.split(" ").firstOrNull() ?: return false
        return messageVerb.matches(first)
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
     * Проход 1: ищем «Атлас» в начале фразы.
     * Возвращает номер отсчёта, с которого начинается команда, или null, если это не обращение.
     */
    private fun detectWake(pcm: ShortArray): WakeHit? {
        // Каждую фразу разбираем НОВЫМ распознавателем: после reset() Vosk продолжал считать время
        // с момента запуска (старт 13410 с), и «Атлас» отклонялся как «не в начале фразы».
        val m = model ?: return null
        val rec = try {
            try {
                wakeRec?.close()
            } catch (_: Throwable) {
            }
            Recognizer(m, SAMPLE_RATE_F, JSONArray(WAKE_WORDS + "[unk]").toString())
                .also {
                    it.setWords(true)
                    wakeRec = it
                }
        } catch (e: Throwable) {
            CrashLogger.log("ОШИБКА ПЕРЕСОЗДАНИЯ РАСПОЗНАВАТЕЛЯ СЛОВА АКТИВАЦИИ", e)
            return null
        }
        feed(rec, pcm, 0)
        val json = rec.finalResult

        val arr = try {
            JSONObject(json).optJSONArray("result")
        } catch (_: Exception) {
            null
        }
        if (arr == null) return null

        // Страховка: если время всё же пришло «от запуска», приводим его к началу фразы
        val firstStart = arr.optJSONObject(0)?.optDouble("start", 0.0) ?: 0.0
        val timeBase = if (firstStart > 60.0) firstStart else 0.0

        // Слово активации должно стоять в самом начале (допускаем один мусорный отрезок перед ним)
        for (i in 0 until minOf(arr.length(), 2)) {
            val item = arr.optJSONObject(i) ?: continue
            val word = item.optString("word").lowercase()
            if (word == "[unk]") continue
            if (word !in WAKE_WORDS) return null

            val conf = item.optDouble("conf", 0.0)
            val start = item.optDouble("start", 0.0) - timeBase
            val end = item.optDouble("end", 0.0) - timeBase
            val duration = end - start
            val needConf = minConfNow()
            if (conf < needConf) {
                warn("«Атлас» отклонён: низкая уверенность ${fmt(conf)} (нужно ${fmt(needConf)})")
                return null
            }
            if (duration < MIN_WAKE_SEC || duration > MAX_WAKE_SEC) {
                warn("«Атлас» отклонён: длительность слова ${fmt(duration)} с")
                return null
            }
            if (start > maxWakeStartNow()) {
                warn("«Атлас» отклонён: слово не в начале фразы (старт ${fmt(start)} с)")
                return null
            }
            val level = segmentRms(pcm, start, end)
            val needRms = minWakeRmsNow()
            if (level < needRms) {
                warn("«Атлас» отклонён: слишком тихо (громкость ${level.toInt()}, нужно ${needRms.toInt()}). Подними чувствительность")
                return null
            }
            fileLog("«Атлас» принят: уверенность ${fmt(conf)}, громкость ${level.toInt()}, старт ${fmt(start)} с")
            JarvisUiState.live(JarvisUiState.Kind.OK, "«Атлас» услышан (уверенность ${fmt(conf)})")

            return WakeHit(
                commandFrom = ((end + 0.05) * SAMPLE_RATE_INT).toInt(),
                startSec = start,
                conf = conf,
                rms = level
            )
        }
        return null
    }

    // Команда после «Атлас»; пустая строка — сказали только «Атлас»
    private fun handleWakeCommand(rest: String, pcm: ShortArray) {
        fileLog("Слово активации услышано. Понял команду: «$rest»")
        if (rest.isNotBlank()) JarvisUiState.setRecognized(rest, true)

        if (rest.isBlank()) {
            // Одно слово «Атлас»: фраза должна быть короткой
            val seconds = pcm.size / SAMPLE_RATE_F
            if (seconds > WAKE_ONLY_MAX_SEC) {
                dbg("Одно «Атлас», но фраза слишком длинная ($seconds с), игнорирую")
                return
            }
            enterAwait(null)
            return
        }
        if (rest.split(" ").size > MAX_COMMAND_WORDS) {
            dbg("Слишком длинная фраза после «Атлас», игнорирую")
            return
        }
        if (MESSAGES_VIA_GOOGLE && !GigaAm.ready && looksLikeMessageCommand(rest)) {
            enterAwait(
                if (Personality.rudeModeEnabled) "Давай ещё раз, внятно."
                else "Слушаю, сэр. Продиктуйте сообщение целиком."
            )
            return
        }
        dispatch(rest)
    }

    // null — GigaAM не услышал «Атлас» в начале; иначе команда после него
    private fun gigaWake(pcm: ShortArray): String? {
        // длинные куски разговора не проверяем, чтобы не сажать батарею
        if (pcm.size > SAMPLE_RATE_INT * 10) return null
        val words = GigaAm.recognize(pcm, 0)?.split(" ")?.filter { it.isNotBlank() } ?: return null
        val first = words.firstOrNull() ?: return null
        val heard = isWakeLike(first) || (words.size > 1 && wakeLike.matches(first + words[1]))
        return if (heard) cleanCommand(words.joinToString(" ")) else null
    }

    // Команду слушает GigaAM, а если его нет — большой словарь Vosk
    private fun decodeCommand(pcm: ShortArray, from: Int): String =
        GigaAm.recognize(pcm, from) ?: decodeFull(pcm, from)

    // Проход 2: полный словарь, распознаём всё, что идёт после слова «Атлас»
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

    // Убирает в начале команды «атлас», его обрывки и слова-паразиты
    private fun cleanCommand(raw: String): String {
        val words = raw.lowercase()
            .split(" ")
            .filter { it.isNotEmpty() && it != "[unk]" }
            .toMutableList()

        while (words.isNotEmpty()) {
            val w = words[0]
            if (isWakeLike(w) || w in leadFillers) {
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

    // ---------- Команда через Google (то же распознавание, что в сфере) ----------

    private fun googleAvailable(): Boolean {
        return try {
            SpeechRecognizer.isRecognitionAvailable(applicationContext)
        } catch (_: Throwable) {
            false
        }
    }

    private fun enterAwait(message: String?) {
        val ack = message ?: if (Personality.rudeModeEnabled) "Ну?" else "Да, сэр?"
        val now = System.currentTimeMillis()

        if (USE_GOOGLE_FOR_COMMANDS && !GigaAm.ready && googleAvailable()) {
            // Микрофон освобождаем для Google, пока Атлас говорит и пока Google слушает
            deafUntil = now + ACK_DEAF_MS
            state = State.WAKE
            googleActive = true
            micPaused = true
            JarvisUiState.commandListening = true
            JarvisUiState.serviceStatus = "Слушаю команду…"
            mainHandler.post {
                if (!running) return@post
                JarvisCore.speakQuick(ack)
                mainHandler.postDelayed({ beginGoogleListening() }, ACK_DEAF_MS)
            }
            return
        }

        // Запасной вариант: команду слушает Vosk
        deafUntil = now + ACK_DEAF_MS
        awaitDeadline = now + ACK_DEAF_MS + AWAIT_MS
        state = State.AWAIT
        JarvisUiState.serviceStatus = "Жду команду…"
        mainHandler.post {
            if (running) JarvisCore.speakQuick(ack)
        }
    }

    private fun beginGoogleListening() {
        if (!running || !googleActive) return
        try {
            val v = voice ?: VoiceRecognitionManager(
                applicationContext,
                onResult = { heard -> finishGoogle(heard) },
                onError = { finishGoogle(null) }
            ).also { voice = it }

            mainHandler.removeCallbacks(googleTimeout)
            mainHandler.postDelayed(googleTimeout, GOOGLE_MAX_MS)
            v.startListening()
        } catch (e: Throwable) {
            CrashLogger.log("ОШИБКА ЗАПУСКА GOOGLE-РАСПОЗНАВАНИЯ", e)
            finishGoogle(null)
        }
    }

    private fun finishGoogle(heard: String?) {
        mainHandler.removeCallbacks(googleTimeout)
        if (!googleActive) return
        googleActive = false

        try {
            voice?.cancel()
        } catch (_: Throwable) {
        }

        val now = System.currentTimeMillis()
        deafUntil = now + 500L
        micPaused = false
        JarvisUiState.commandListening = false
        JarvisUiState.serviceStatus = "Слушаю: жду слово «Атлас»"

        val text = heard?.removePrefix("__INTERRUPTED__")?.trim().orEmpty()
        dbg("Google понял команду: «$text»")
        if (text.isNotBlank()) JarvisUiState.setRecognized(text, true)

        if (heard.isNullOrBlank() || text.isBlank()) {
            JarvisUiState.log(JarvisUiState.Kind.ERROR, "Ошибка: команда не распознана")
            // Google ничего не услышал: даём ещё несколько секунд сказать команду через Vosk
            awaitDeadline = now + 6000L
            state = State.AWAIT
            return
        }
        state = State.WAKE
        dispatch(heard)
    }

    private fun dispatch(text: String) {
        deafUntil = System.currentTimeMillis() + AFTER_COMMAND_DEAF_MS
        followUntil = System.currentTimeMillis() + FOLLOW_MS
        JarvisUiState.log(JarvisUiState.Kind.OK, "Команда: " + text.removePrefix("__INTERRUPTED__").trim())
        mainHandler.post {
            if (running) JarvisCore.handleCommand(text)
        }
    }

    // ---------- Сервис ----------

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    /** Пользователь смахнул приложение из списка последних: сервис должен жить дальше. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        scheduleRestart(applicationContext, "приложение смахнули")
        super.onTaskRemoved(rootIntent)
    }

    private fun startForegroundWithNotification() {
        val channelId = "jarvis_listening"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(channelId, "Атлас слушает", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Ждёт слово «Атлас»"
                setSound(null, null)
                enableVibration(false)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification = NotificationCompat.Builder(this, channelId)
            .setContentIntent(openApp)
            .setContentTitle("Атлас в спящем режиме")
            .setContentText("Скажите «Атлас» для активации")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
        ServiceCompat.startForeground(this, 1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
    }

    override fun onDestroy() {
        running = false
        googleActive = false
        micPaused = false
        JarvisUiState.serviceRunning = false
        JarvisUiState.micOk = false
        JarvisUiState.commandListening = false
        JarvisUiState.micLevelRaw = 0f
        JarvisUiState.serviceStatus = "Фоновый режим выключен"
        JarvisUiState.log(
            JarvisUiState.Kind.INFO,
            if (stoppedByUser) "Сервис остановлен (пользователем)" else "Сервис остановлен (системой или сбоем)"
        )
        scheduleRestart(applicationContext, "служба остановлена не пользователем")
        JarvisWidget.refresh(applicationContext)
        releaseWakeLock()
        mainHandler.removeCallbacksAndMessages(null)
        try {
            voice?.destroy()
        } catch (_: Throwable) {
        }
        voice = null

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

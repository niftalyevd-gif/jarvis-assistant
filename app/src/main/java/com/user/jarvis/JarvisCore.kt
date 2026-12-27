package com.user.jarvis

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.util.Consumer
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import android.content.Intent
import android.location.LocationManager
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

object JarvisCore {

    var llm: LlmInferenceManager? = null
        private set

    private var appContextRef: Context? = null
    private var tts: TextToSpeechManager? = null
    private var appLauncher: AppLauncher? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mainHandler = Handler(Looper.getMainLooper())

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    var onStatusUpdate: ((String) -> Unit)? = null
    var onChatReply: ((String) -> Unit)? = null

    private fun updateStatus(text: String) {
        mainHandler.post { onStatusUpdate?.invoke(text) }
    }

    fun init(context: Context) {
        val appContext = context.applicationContext
        appContextRef = appContext
        setCrashHandler(appContext)
        OfflineDialogEngine.init(appContext)
        MemoryManager.init(appContext)
        if (tts == null) {
            tts = TextToSpeechManager(appContext)
        } else {
            tts?.reload()
        }
        if (appLauncher == null) appLauncher = AppLauncher(appContext)

        updateStatus("Атлас готов")
        loadModel()
    }

    @Volatile
    private var modelLoading = false

    @Volatile
    private var modelState = "Модель не найдена. Положи файл .gguf в «Загрузки» и напиши «подключи модель»."

    /** Ищет модель в приложении или в «Загрузках» и загружает её в фоне. */
    private fun loadModel(announce: Boolean = false) {
        val ctx = appContextRef ?: return
        if (modelLoading) return
        if (llm?.isReady == true) {
            if (announce) replyAndSpeak("Модель уже подключена.")
            return
        }
        modelLoading = true
        scope.launch(Dispatchers.IO) {
            try {
                if (!ModelFileManager.modelReady(ctx)) {
                    val found = ModelFileManager.findInSharedStorage()
                    if (found != null) {
                        modelState = "Копирую модель ${found.name}..."
                        updateStatus(modelState)
                        if (!ModelFileManager.copyIntoApp(ctx, found)) {
                            modelState = "Не удалось скопировать модель. Проверь свободное место."
                        }
                    }
                }
                if (ModelFileManager.modelReady(ctx)) {
                    modelState = "Модель ещё загружается, подожди немного."
                    updateStatus("Загружаю модель...")
                    val manager = LlmInferenceManager(ctx, ModelFileManager.modelFile(ctx).absolutePath)
                    llm = manager
                    manager.initAsync()
                    modelState = manager.lastError
                }
                updateStatus(modelState)
                if (announce) replyAndSpeak(modelState)
            } finally {
                modelLoading = false
            }
        }
    }

    private fun connectModel() {
        val ctx = appContextRef ?: return
        if (android.os.Build.VERSION.SDK_INT >= 30 && !android.os.Environment.isExternalStorageManager() &&
            !ModelFileManager.modelReady(ctx)
        ) {
            replyAndSpeak("Разрешите доступ ко всем файлам, потом снова напишите «подключи модель».")
            ctx.startActivity(
                Intent(
                    android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    android.net.Uri.parse("package:${ctx.packageName}")
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return
        }
        replyAndSpeak("Подключаю модель, это может занять пару минут.")
        loadModel(announce = true)
    }

    /** Живой ответ в чате: текст по мере генерации, null — убрать. */
    var onPartial: ((String?) -> Unit)? = null

    @Volatile
    private var thinking = false

    @Volatile
    private var stopRequested = false

    fun stopThinking() {
        if (!thinking) return
        stopRequested = true
        llm?.stop()
        updateStatus("Останавливаю...")
    }

    private fun taskPrefs() = appContextRef?.getSharedPreferences("atlas_crash", Context.MODE_PRIVATE)

    /** Пока модель думает: время вверху экрана и растущий ответ в чате. */
    private suspend fun <T> withTimer(task: String, block: suspend () -> T): T = coroutineScope {
        thinking = true
        stopRequested = false
        llm?.resetStop()
        taskPrefs()?.edit()?.putString("pending", task)?.commit()
        updateStatus("Думаю...")
        mainHandler.post { onPartial?.invoke("") }
        val timer = launch {
            val started = System.currentTimeMillis()
            var shown = 0L
            while (true) {
                delay(1_000L)
                val minutes = (System.currentTimeMillis() - started) / 60_000L
                if (minutes > shown && !stopRequested) {
                    shown = minutes
                    updateStatus("Думаю... $minutes мин")
                }
                val text = llm?.partial().orEmpty()
                mainHandler.post { onPartial?.invoke(text) }
            }
        }
        try {
            block()
        } finally {
            timer.cancel()
            mainHandler.post { onPartial?.invoke(null) }
            taskPrefs()?.edit()?.remove("pending")?.apply()
            thinking = false
            updateStatus("Атлас готов")
        }
    }

    /** Что случилось в прошлый раз, если приложение упало. Сообщает один раз. */
    fun takeCrashReport(context: Context): String? {
        val prefs = context.getSharedPreferences("atlas_crash", Context.MODE_PRIVATE)
        val pending = if (thinking) null else prefs.getString("pending", null)
        val javaError = prefs.getString("java_error", null)
        var reason: String? = null

        if (android.os.Build.VERSION.SDK_INT >= 30) {
            try {
                val am = context.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
                val last = am.getHistoricalProcessExitReasons(context.packageName, 0, 1).firstOrNull()
                if (last != null && last.timestamp > prefs.getLong("seen_exit", 0L)) {
                    prefs.edit().putLong("seen_exit", last.timestamp).apply()
                    reason = when (last.reason) {
                        android.app.ApplicationExitInfo.REASON_LOW_MEMORY -> "не хватило памяти"
                        android.app.ApplicationExitInfo.REASON_CRASH_NATIVE -> "упала библиотека модели (llama.cpp)"
                        android.app.ApplicationExitInfo.REASON_CRASH -> "ошибка в коде приложения"
                        android.app.ApplicationExitInfo.REASON_ANR -> "приложение зависло"
                        else -> if (pending != null) "система или пользователь закрыли приложение" else null
                    }
                }
            } catch (e: Throwable) {
                CrashLogger.log("ОШИБКА ОТЧЁТА О СБОЕ", e)
            }
        }

        prefs.edit().remove("java_error").apply()
        if (!thinking) prefs.edit().remove("pending").apply()
        if (reason == null && pending == null && javaError == null) return null

        return buildString {
            append("В прошлый раз Атлас закрылся.")
            if (reason != null) append("\nПричина: $reason.")
            if (pending != null) append("\nВ это время: $pending.")
            if (javaError != null) append("\nОшибка: $javaError")
        }
    }

    @Volatile
    private var crashHandlerSet = false

    private fun setCrashHandler(context: Context) {
        if (crashHandlerSet) return
        crashHandlerSet = true
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            CrashLogger.log("ВЫЛЕТ ПРИЛОЖЕНИЯ", error)
            context.getSharedPreferences("atlas_crash", Context.MODE_PRIVATE)
                .edit().putString("java_error", error.toString().take(300)).commit()
            previous?.uncaughtException(thread, error)
        }
    }

    /** Файл, прикреплённый через «+». */
    fun reviewFile(name: String, text: String) {
        askModelAboutCode("Найди ошибки в файле $name:\n$text")
    }

    private fun askModelAboutCode(text: String) {
        val model = llm
        if (model == null || !model.isReady) {
            replyAndSpeak(modelState)
            return
        }
        if (thinking) {
            replyAndSpeak("Я ещё думаю над прошлым вопросом. Нажмите «Стоп», чтобы прервать.")
            return
        }
        thinking = true
        replyAndSpeak("Смотрю код, это займёт время.")
        scope.launch {
            val answer = withTimer("проверка кода") { model.replyCodeReview(text) }
            if (stopRequested) {
                postChat(if (answer == null) "Остановил." else "$answer\n\n(остановлено)")
            } else if (answer == null) {
                replyAndSpeak(model.lastError)
            } else {
                // длинный код только в чат, вслух не читаем
                postChat(answer)
                speakOnly("Готово, ответ в чате.")
            }
        }
    }

    fun reloadVoice() {
        val ctx = appContextRef ?: return
        if (tts == null) {
            tts = TextToSpeechManager(ctx)
        } else {
            tts?.reload()
        }
    }

    fun speakQuick(text: String) {
        updateStatus(text)
        mainHandler.post { onChatReply?.invoke(text) }
        tts?.speak(text)
    }

    fun hasVoice(): Boolean = tts != null

    fun isSpeaking(): Boolean = tts?.isSpeaking() == true

    /** Думает или говорит. */
    fun isBusy(): Boolean = thinking || isSpeaking()

    fun speakOnly(text: String) {
        tts?.speak(text)
    }

    fun postChat(text: String) {
        mainHandler.post { onChatReply?.invoke(text) }
    }

    var onCommandResult: ((Boolean) -> Unit)? = null

    fun reportResult(ok: Boolean) {
        mainHandler.post { onCommandResult?.invoke(ok) }
    }

    private fun looksFailed(reply: String): Boolean {
        val l = reply.lowercase()
        return l.startsWith("не получилось") || l.startsWith("не нашёл") || l.startsWith("не нашел") ||
            l.contains("не удалось") || l.startsWith("разрешите") || l.startsWith("включите") ||
            l.startsWith("чтобы ") || l.startsWith("нет у тебя") || l.startsWith("для перевода") ||
            l.startsWith("для поиска") || l.startsWith("не понял") || l.startsWith("время не понял") ||
            l.startsWith("кому ") || l.startsWith("на какой") || l.startsWith("сейчас нечего") ||
            l.startsWith("нечего закрывать") || l.startsWith("себя закрывать")
    }

    fun stopSpeaking() {
        tts?.stop()
    }

    fun handleCommand(rawText: String) {
        val interrupted = rawText.startsWith("__INTERRUPTED__")
        val trimmed = normalizeCommand(rawText.removePrefix("__INTERRUPTED__").trim())
        val lower = trimmed.lowercase().replace('ё', 'е')
        updateStatus(trimmed)

        if (thinking && (lower == "стоп" || lower == "хватит" || lower == "отмена")) {
            stopThinking()
            return
        }
        if (isSpeaking() && (lower == "стоп" || lower == "хватит")) {
            stopSpeaking()
            return
        }
        if (lower == "подключи модель") {
            connectModel()
            return
        }
        if (lower == "статус модели") {
            replyAndSpeak(if (llm?.isReady == true) "Модель загружена." else modelState)
            return
        }
        // Вставленный код сразу отдаём модели, чтобы его не перехватили обычные команды
        val looksLikeCode = trimmed.contains('\n') &&
            listOf("{", "fun ", "import ", "implementation(").any { trimmed.contains(it) }
        if (looksLikeCode) {
            askModelAboutCode(trimmed)
            return
        }

        val readReply = appContextRef?.let { ctx ->
            if (DrivingMode.isReadMessagesRequest(lower)) {
                DrivingMode.tryHandle(ctx, lower, Personality.rudeModeEnabled)
            } else null
        }
        if (readReply != null) {
            reportResult(!looksFailed(readReply))
            replyAndSpeak(combineInterrupt(interrupted, readReply))
            return
        }

        val mathReply = ArithmeticEngine.tryCalculate(trimmed)
        if (mathReply != null) {
            replyAndSpeak(combineInterrupt(interrupted, mathReply))
            return
        }

        val randomReply = RandomTools.tryHandle(lower, Personality.rudeModeEnabled)
        if (randomReply != null) {
            replyAndSpeak(combineInterrupt(interrupted, randomReply))
            return
        }

        val timerReply = appContextRef?.let { TimerManager.tryHandle(it, lower, Personality.rudeModeEnabled) }
        if (timerReply != null) {
            replyAndSpeak(combineInterrupt(interrupted, timerReply))
            return
        }

        val quietReply = appContextRef?.let { QuietMode.tryHandle(it, lower, Personality.rudeModeEnabled) }
        if (quietReply != null) {
            replyAndSpeak(combineInterrupt(interrupted, quietReply))
            return
        }

        if (MorningBrief.tryHandle(lower)) {
            val ctx = appContextRef
            if (ctx != null) {
                updateStatus("Готовлю сводку...")
                scope.launch {
                    val brief = MorningBrief.build(ctx, Personality.rudeModeEnabled)
                    replyAndSpeak(combineInterrupt(interrupted, brief))
                }
            } else {
                replyAndSpeak("Не могу собрать сводку.")
            }
            return
        }

        val remindReply = appContextRef?.let { Reminders.tryHandle(it, lower, Personality.rudeModeEnabled) }
        if (remindReply != null) {
            reportResult(!looksFailed(remindReply))
            replyAndSpeak(combineInterrupt(interrupted, remindReply))
            return
        }

        val themeReply = appContextRef?.let { ThemeVoice.tryHandle(it, lower, Personality.rudeModeEnabled) }
        if (themeReply != null) {
            replyAndSpeak(combineInterrupt(interrupted, themeReply))
            return
        }

        val findReply = appContextRef?.let { FindPhone.tryHandle(it, lower, Personality.rudeModeEnabled) }
        if (findReply != null) {
            replyAndSpeak(combineInterrupt(interrupted, findReply))
            return
        }

        val toggleReply = appContextRef?.let { SystemToggles.tryHandle(it, lower, Personality.rudeModeEnabled) }
        if (toggleReply != null) {
            replyAndSpeak(combineInterrupt(interrupted, toggleReply))
            return
        }

        val cameraReply = appContextRef?.let { CameraActions.tryHandle(it, lower, Personality.rudeModeEnabled) }
        if (cameraReply != null) {
            replyAndSpeak(combineInterrupt(interrupted, cameraReply))
            return
        }

        val habitReply = appContextRef?.let { Habits.tryHandle(it, lower, Personality.rudeModeEnabled) }
        if (habitReply != null) {
            replyAndSpeak(combineInterrupt(interrupted, habitReply))
            return
        }

        val memoryReply = MemoryManager.tryHandle(trimmed)
        if (memoryReply != null) {
            replyAndSpeak(combineInterrupt(interrupted, memoryReply))
            return
        }

        val phoneReply = appContextRef?.let { PhoneActions.tryHandle(it, trimmed) }
        if (phoneReply != null) {
            reportResult(!looksFailed(phoneReply))
            replyAndSpeak(phoneReply)
            return
        }
        when {
            lower.contains("статус модели") || lower.contains("состояние модели") -> {
                replyAndSpeak("Локальная нейросеть отключена: работает быстрый генератор живых фраз без повторов.")
            }

            lower.contains("включи грубый режим") || lower.contains("будь дерзким") || lower.contains("без цензуры") -> {
                Personality.rudeModeEnabled = true
                replyAndSpeak("О, наконец-то! Маски сброшены. Теперь общаемся без фильтров, спорим и перебиваем!")
            }

            lower.contains("включи вежливый режим") || lower.contains("будь вежливым") -> {
                Personality.rudeModeEnabled = false
                replyAndSpeak("Хорошо, сэр. Возвращаюсь к протоколу безупречной вежливости.")
            }

            lower.startsWith("открой ") || lower.startsWith("запусти ") -> {
                val appName = trimmed.replace(Regex("(?i)^(открой|запусти)\\s+"), "").trim()
                val opened = appLauncher?.openApp(appName) ?: false
                val msg = if (opened) {
                    if (Personality.rudeModeEnabled) "Открываю $appName, держи." else "Открываю $appName, сэр."
                } else {
                    if (Personality.rudeModeEnabled) "Нет у тебя на телефоне никакого $appName, проверь глаза." else "Не нашёл приложение $appName, сэр."
                }
                reportResult(opened)
                replyAndSpeak(msg)
            }

            lower.startsWith("закрой") || lower.startsWith("сверни") || lower.contains("на рабочий стол") || lower.contains("выключись") -> {
                val ctx = appContextRef
                if (lower.contains("атлас") || lower.contains("выключись")) {
                    replyAndSpeak("Отключаюсь, сэр.")
                    JarvisListeningService.stoppedByUser = true
                    ctx?.stopService(Intent(ctx, JarvisListeningService::class.java))
                } else {
                    val homeIntent = Intent(Intent.ACTION_MAIN).apply {
                        addCategory(Intent.CATEGORY_HOME)
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK
                    }
                    ctx?.startActivity(homeIntent)
                    replyAndSpeak(if (Personality.rudeModeEnabled) "Свернул. Дальше сам." else "Сворачиваю на главный экран, сэр.")
                }
            }

            lower.contains("в интернете") || lower.startsWith("поищи ") || lower.startsWith("найди ") || lower.startsWith("спроси у сети") -> {
                updateStatus("Ищу ответ в интернете...")
                scope.launch {
                    val answer = askOnlineAi(trimmed)
                    replyAndSpeak(answer)
                }
            }

            else -> {
                val codeReply = if (llm?.isReady == true) null else CodeMentor.tryAnswer(trimmed)
                if (codeReply != null) {
                    replyAndSpeak(combineInterrupt(interrupted, codeReply))
                    return
                }
                if (isNonsenseComplaint(lower)) {
                    val fix = if (Personality.rudeModeEnabled) {
                        "Да, понесло. Повтори нормальной фразой, отвечу по делу."
                    } else {
                        "Сбился с ответа, сэр. Повторите, пожалуйста, короче."
                    }
                    replyAndSpeak(fix)
                } else if (GameRouter.isGameTurn(trimmed)) {
                    val baseReply = OfflineDialogEngine.generateReply(trimmed)
                    replyAndSpeak(combineInterrupt(interrupted, baseReply))
                } else if (lower.contains("погода") || lower.contains("температура")) {
                    updateStatus("Смотрю погоду...")
                    val ctx = appContextRef
                    if (ctx == null) {
                        replyAndSpeak("Контекст приложения недоступен.")
                    } else {
                        scope.launch {
                            val weatherReply = askWeather(ctx)
                            replyAndSpeak(weatherReply)
                        }
                    }
                } else if (lower.startsWith("что такое") || lower.startsWith("кто такой")) {
                    val query = trimmed.replace(Regex("(?i)^(что такое|кто такой)\\s+"), "").trim()
                    updateStatus("Ищу в Википедии...")
                    scope.launch {
                        val wikiReply = askWikipedia(query)
                        replyAndSpeak(wikiReply)
                    }
                } else {
                    val rudeMode = Personality.rudeModeEnabled
                    val spacedLower = " " + lower.replace(Regex("[^а-яa-z0-9]+"), " ")
                    val isAiRoast = listOf(
                        "калькулятор", "тостер", "жестянк", "железяк", "консерв",
                        "микроволновк", "пылесос", "чайник", "робот", "бот", "бездушн", "кусок кода"
                    ).any { spacedLower.contains(" $it") }

                    val smallTalk = if (isAiRoast) null else SmallTalk.reply(trimmed, rudeMode)
                    val baseReply = when {
                        smallTalk != null -> smallTalk
                        smallTalkKeywords.any { lower.contains(it) } -> OfflineDialogEngine.generateReply(trimmed)
                        else -> unknownCommandReply(lower, rudeMode)
                    }
                    val model = llm
                    if (model != null && model.isReady && thinking) {
                        replyAndSpeak("Я ещё думаю над прошлым вопросом. Нажмите «Стоп», чтобы прервать.")
                    } else if (model != null && model.isReady) {
                        thinking = true
                        scope.launch {
                            val result = withTimer("ответ на вопрос") { model.reply(trimmed) }
                            val answer = if (stopRequested) result ?: "Остановил." else result ?: baseReply
                            SmallTalk.remember(answer)
                            replyAndSpeak(combineInterrupt(interrupted, answer))
                        }
                    } else {
                        SmallTalk.remember(baseReply)
                        replyAndSpeak(combineInterrupt(interrupted, baseReply))
                    }
                }
            }
        }
    }

    private fun unknownCommandReply(lower: String, rude: Boolean): String {
        val words = lower.split(Regex("\\s+")).filter { it.isNotEmpty() }
        return if (words.size <= 1) {
            if (rude) "Не понял. Скажи нормально." else "Не расслышал, сэр. Повторите, пожалуйста."
        } else {
            if (rude) "Такого я не умею. Скажи «команды», покажу, что могу."
            else "Не понял команду, сэр. Скажите «команды», и я покажу, что умею."
        }
    }

    private val smallTalkKeywords = listOf(
        "привет", "здарова", "хай", "здравствуй", "доброе утро", "добрый вечер",
        "как дела", "как ты", "че как", "как сам", "как жизнь",
        "че делаешь", "что делаешь", "чем занят", "чем занимаешься",
        "что расскажешь", "расскажи что", "байку", "интересного",
        "пошути", "шутк", "анекдот", "рассмеши", "скучно", "развлеки",
        "загадк", "проверь меня", "кто ты", "что ты умеешь", "твои возможности",
        "спасибо", "красава", "молодец", "супер", "круто"
    )

    private fun normalizeCommand(text: String): String {
        var t = text.trim()
            .replace(Regex("(?iu)^атлас[\\s,.:!]*"), "")
            .replace(Regex("[.!?]+$"), "")
            .trim()
        val m = Regex("(?iu)^(добавь|запиши|сохрани|создай|занеси|внеси)\\s+(в\\s+мои\\s+заметки|в\\s+заметки|в\\s+заметку|заметку)\\s*(.*)$").find(t)
        if (m != null) {
            t = ("запиши заметку " + m.groupValues[3].trim()).trim()
        }
        return t
    }

    // Сначала запрашиваем текущее место, если не вышло — берём последнее известное
    @SuppressLint("MissingPermission")
    private suspend fun findLocation(context: Context): Location? {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val providers = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
        for (provider in providers) {
            try {
                if (!lm.isProviderEnabled(provider)) continue
                val fresh = withTimeoutOrNull(8000L) {
                    suspendCancellableCoroutine<Location?> { cont ->
                        LocationManagerCompat.getCurrentLocation(
                            lm,
                            provider,
                            null as android.os.CancellationSignal?,
                            ContextCompat.getMainExecutor(context),
                            Consumer<Location?> { if (cont.isActive) cont.resume(it) }
                        )
                    }
                }
                if (fresh != null) return fresh
            } catch (e: Throwable) {
                CrashLogger.log("ОШИБКА ГЕОЛОКАЦИИ ($provider)", e)
            }
        }
        for (provider in providers) {
            try {
                lm.getLastKnownLocation(provider)?.let { return it }
            } catch (_: Throwable) {
            }
        }
        return null
    }

    private suspend fun askWeather(context: Context): String = withContext(Dispatchers.IO) {
        try {
            val loc = findLocation(context)
                ?: return@withContext "Не могу определить координаты. Проверь, что геолокация включена, и открой приложение."

            val url = "https://api.open-meteo.com/v1/forecast?latitude=${loc.latitude}&longitude=${loc.longitude}&current_weather=true"
            val request = Request.Builder().url(url).get().build()
            httpClient.newCall(request).execute().use { response ->
                val body = response.body?.string() ?: return@withContext "Не могу получить погоду."
                val json = org.json.JSONObject(body)
                val current = json.getJSONObject("current_weather")
                val temp = current.getDouble("temperature")
                val wind = current.getDouble("windspeed")
                "Сейчас $temp°C, ветер $wind км/ч."
            }
        } catch (e: Exception) {
            "Ошибка погоды: ${e.message}"
        }
    }

    private suspend fun askWikipedia(query: String): String = withContext(Dispatchers.IO) {
        try {
            val encodedQuery = URLEncoder.encode(query, "UTF-8")
            val title = encodedQuery.replace("+", "_")
            val url = "https://ru.wikipedia.org/api/rest_v1/page/summary/$title"
            val request = Request.Builder().url(url).header("User-Agent", "JarvisApp/1.0").get().build()
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext "Не нашёл информацию по запросу «$query»."
                val body = response.body?.string() ?: return@withContext "Пустой ответ."
                val json = org.json.JSONObject(body)
                val extract = json.optString("extract", "")
                if (extract.isBlank()) return@withContext "В Википедии нет статьи «$query»."

                val sentences = extract.split(Regex("(?<=[.!?])\\s+"))
                sentences.take(2).joinToString(" ")
            }
        } catch (e: Exception) {
            "Ошибка поиска: ${e.message}"
        }
    }

    private fun isNonsenseComplaint(lower: String): Boolean {
        return listOf("несешь", "несёшь", "бред", "чушь", "ерунд", "что ты говоришь", "ты о чем", "ты о чём")
            .any { lower.contains(it) }
    }

    private fun combineInterrupt(interrupted: Boolean, replyText: String): String {
        if (!interrupted) return replyText
        val prefix = OfflineDialogEngine.getInterruptPhrase().trim()
        return if (prefix.isBlank()) replyText else "$prefix $replyText"
    }

    private fun replyAndSpeak(text: String) {
        updateStatus(text)
        mainHandler.post { onChatReply?.invoke(text) }
        tts?.speak(text)
    }

    private suspend fun askOnlineAi(query: String): String = withContext(Dispatchers.IO) {
        try {
            val cleanQuery = query.replace(Regex("(?i)(найди в интернете|поищи в интернете|спроси в интернете|ответь через интернет)"), "").trim()
            val style = if (Personality.rudeModeEnabled) "дерзко, с сарказмом и юмором как живой собеседник" else "вежливо и живо как Атлас"
            val prompt = "Ты голосовой помощник Атлас. Ответь $style, кратко по-русски (1-2 предложения): $cleanQuery"
            val encoded = URLEncoder.encode(prompt, "UTF-8")
            val url = "https://text.pollinations.ai/" + encoded.replace("+", "%20")
            val request = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0")
            .get()
            .build()
            httpClient.newCall(request).execute().use { response ->
            val body = response.body?.string()?.trim()
            if (response.isSuccessful && !body.isNullOrBlank()) body else "Не удалось получить ответ из сети."
   }
           } catch (e: Exception) {
                 "Нет подключения к интернету: ${e.message}"
      }
   }
}

package com.user.jarvis

import android.content.Context
import android.content.Intent
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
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

    private var permissionAsked = false
    private var copying = false
    private var isLoadingModel = false

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    var onStatusUpdate: ((String) -> Unit)? = null
    var onChatReply: ((String) -> Unit)? = null

    private fun updateStatus(text: String) {
        mainHandler.post { onStatusUpdate?.invoke(text) }
    }

    private fun askAllFilesAccess(context: Context) {
        if (permissionAsked) return
        permissionAsked = true
        try {
            val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Exception) {
            try {
                val intent = Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            } catch (_: Exception) {}
        }
        updateStatus("Включи «Доступ ко всем файлам» и перезапусти приложение")
    }

    fun init(context: Context) {
        val appContext = context.applicationContext
        appContextRef = appContext
        OfflineDialogEngine.init(appContext)
        MemoryManager.init(appContext)
        if (tts == null) {
            tts = TextToSpeechManager(appContext)
        } else {
            tts?.reload()
        }
        if (appLauncher == null) appLauncher = AppLauncher(appContext)

        updateStatus("Атлас готов")

        if (ModelFileManager.modelReady(appContext)) {
            startLlmAsync(appContext, ModelFileManager.modelFile(appContext).absolutePath)
        } else {
            importModelFromSharedStorageAsync(appContext)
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

    private fun importModelFromSharedStorageAsync(appContext: Context) {
        if (copying || isLoadingModel) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
            askAllFilesAccess(appContext)
            return
        }
        copying = true
        scope.launch {
            try {
                updateStatus("Ищу модель Gemma в загрузках...")
                val source = ModelFileManager.findInSharedStorage()
                if (source == null) {
                    updateStatus("Файл модели (jarvis.task) не найден в загрузках")
                    return@launch
                }
                updateStatus("Копирую модель в приложение (один раз, около минуты)...")
                if (ModelFileManager.copyIntoApp(appContext, source)) {
                    startLlmAsync(appContext, ModelFileManager.modelFile(appContext).absolutePath)
                } else {
                    updateStatus("Не удалось скопировать модель (мало места?)")
                }
            } catch (e: Throwable) {
                updateStatus("Ошибка копирования модели: ${e.message}")
            } finally {
                copying = false
            }
        }
    }

    private fun startLlmAsync(appContext: Context, path: String) {
        if (isLoadingModel || llm?.isReady == true) return
        isLoadingModel = true
        val manager = LlmInferenceManager(appContext, path)
        llm = manager
        scope.launch {
            try {
                updateStatus("Загружаю таск (может занять время)...")
                manager.initAsync()
                updateStatus("Атлас готов")
            } finally {
                isLoadingModel = false
            }
        }
    }

    fun speakQuick(text: String) {
        updateStatus(text)
        mainHandler.post { onChatReply?.invoke(text) }
        tts?.speak(text)
    }

    fun hasVoice(): Boolean = tts != null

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
        val lower = trimmed.lowercase()
        updateStatus(trimmed)

        // 1. Калькулятор
        val mathReply = ArithmeticEngine.tryCalculate(trimmed)
        if (mathReply != null) {
            replyAndSpeak(combineInterrupt(interrupted, mathReply))
            return
        }

        // 1.1 Случайное число / монетка / кубик
        val randomReply = RandomTools.tryHandle(lower, Personality.rudeModeEnabled)
        if (randomReply != null) {
            replyAndSpeak(combineInterrupt(interrupted, randomReply))
            return
        }

        // 1.2 Секундомер и таймеры
        val timerReply = appContextRef?.let { TimerManager.tryHandle(it, lower, Personality.rudeModeEnabled) }
        if (timerReply != null) {
            replyAndSpeak(combineInterrupt(interrupted, timerReply))
            return
        }

        // 1.3 Режим «не слушай»
        val quietReply = appContextRef?.let { QuietMode.tryHandle(it, lower, Personality.rudeModeEnabled) }
        if (quietReply != null) {
            replyAndSpeak(combineInterrupt(interrupted, quietReply))
            return
        }

        // 1.4 Утренняя сводка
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

        // 1.5 Напоминания
        val remindReply = appContextRef?.let { Reminders.tryHandle(it, lower, Personality.rudeModeEnabled) }
        if (remindReply != null) {
            reportResult(!looksFailed(remindReply))
            replyAndSpeak(combineInterrupt(interrupted, remindReply))
            return
        }

        // 1.6 Смена цвета
        val themeReply = appContextRef?.let { ThemeVoice.tryHandle(it, lower, Personality.rudeModeEnabled) }
        if (themeReply != null) {
            replyAndSpeak(combineInterrupt(interrupted, themeReply))
            return
        }

        // 1.7 Найди телефон
        val findReply = appContextRef?.let { FindPhone.tryHandle(it, lower, Personality.rudeModeEnabled) }
        if (findReply != null) {
            replyAndSpeak(combineInterrupt(interrupted, findReply))
            return
        }

        // 1.8 Системные переключатели
        val toggleReply = appContextRef?.let { SystemToggles.tryHandle(it, lower, Personality.rudeModeEnabled) }
        if (toggleReply != null) {
            replyAndSpeak(combineInterrupt(interrupted, toggleReply))
            return
        }

        // 1.9 Камера
        val cameraReply = appContextRef?.let { CameraActions.tryHandle(it, lower, Personality.rudeModeEnabled) }
        if (cameraReply != null) {
            replyAndSpeak(combineInterrupt(interrupted, cameraReply))
            return
        }

        // 1.10 Привычки
        val habitReply = appContextRef?.let { Habits.tryHandle(it, lower, Personality.rudeModeEnabled) }
        if (habitReply != null) {
            replyAndSpeak(combineInterrupt(interrupted, habitReply))
            return
        }

        // 2. Долговременная память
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
                val status = llm?.lastError ?: "Модель ещё не создана"
                val readyLabel = if (llm?.isReady == true) "готова" else "не готова"
                replyAndSpeak("Модель $readyLabel. Статус: $status.")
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
                val codeReply = CodeMentor.tryAnswer(trimmed)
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
                    updateStatus("Думаю...")
                    scope.launch {
                        val rudeMode = Personality.rudeModeEnabled
                        val lowerText = trimmed.lowercase()

                        val spacedLower = " " + lowerText.replace(Regex("[^а-яёa-z0-9]+"), " ")
                        val isAiRoast = listOf(
                            "калькулятор", "тостер", "жестянк", "железяк", "консерв",
                            "микроволновк", "пылесос", "чайник", "робот", "бот", "бездушн", "кусок кода"
                        ).any { spacedLower.contains(" " + it) }

                        val smallTalk = if (isAiRoast) null else SmallTalk.reply(trimmed, rudeMode)

                        val explicitLlm = lowerText.startsWith("нейросеть ") || lowerText.startsWith("гемма ")
                        val llmText = if (explicitLlm) {
                            trimmed.replace(Regex("(?i)^(нейросеть|гемма)\\s+"), "").trim()
                        } else {
                            trimmed
                        }
                        val wordCount = lowerText.split(Regex("\\s+")).filter { it.isNotEmpty() }.size
                        val shortSmallTalk = smallTalk != null && wordCount <= 3 && !explicitLlm
                        val llmReady = llm?.isReady == true

                        fun offlineReply(): String = when {
                            smallTalk != null -> smallTalk
                            smallTalkKeywords.any { lowerText.contains(it) } -> OfflineDialogEngine.generateReply(trimmed)
                            else -> PhraseMatrixGenerator.generate(llmText.ifBlank { trimmed }, rudeMode)
                        }

                        val baseReply: String = when {
                            shortSmallTalk -> offlineReply()
                            llmReady || explicitLlm -> llm?.reply(llmText) ?: offlineReply()
                            else -> offlineReply()
                        }

                        SmallTalk.remember(baseReply)
                        replyAndSpeak(combineInterrupt(interrupted, baseReply))
                    }
                }
            }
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
        var t = text.trim().replace(Regex("(?iu)^атлас[\\s,.:!]*"), "")
        val m = Regex("(?iu)^(добавь|запиши|сохрани|создай|занеси|внеси)\\s+(в\\s+мои\\s+заметки|в\\s+заметки|в\\s+заметку|заметку)\\s*(.*)$").find(t)
        if (m != null) {
            t = ("запиши заметку " + m.groupValues[3].trim()).trim()
        }
        return t
    }

    private suspend fun askWeather(context: Context): String = withContext(Dispatchers.IO) {
        try {
            val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            val loc = lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
                ?: lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)

            if (loc == null) return@withContext "Не могу определить координаты. Включи геолокацию."

            val url = "https://api.open-meteo.com/v1/forecast?latitude=\( {loc.latitude}&longitude= \){loc.longitude}&current_weather=true"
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
            val url = "https://ru.wikipedia.org/api/rest_v1/page/summary/$encodedQuery"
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
            val url = "https://text.pollinations.ai/$encoded"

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

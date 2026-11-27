package com.user.jarvis

import android.app.Activity
import android.content.Context
import android.content.Intent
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
import java.io.File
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
            } catch (_: Exception) {
            }
        }
        updateStatus("Включи «Доступ ко всем файлам» и перезапусти приложение")
    }

    fun init(context: Context) {
        val appContext = context.applicationContext
        appContextRef = appContext
        OfflineDialogEngine.init(appContext)
        if (tts == null) tts = TextToSpeechManager(appContext)
        if (appLauncher == null) appLauncher = AppLauncher(appContext)

        updateStatus("Джарвис готов")

        val targetFile = ModelFileManager.modelFile(appContext)
        val hasAccess = Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager()

        if (!hasAccess) {
            if (ModelFileManager.modelReady(appContext)) {
                if (llm == null) startLlmAsync(appContext, targetFile.absolutePath)
            } else if (context is Activity) {
                askAllFilesAccess(appContext)
            }
            return
        }

        val downloadsModel = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "jarvis.task"
        )
        val sourceOk = downloadsModel.exists() && downloadsModel.length() > 100_000_000L

        if (!sourceOk) {
            if (ModelFileManager.modelReady(appContext)) {
                if (llm == null) startLlmAsync(appContext, targetFile.absolutePath)
            } else {
                updateStatus("Файл jarvis.task не найден в папке Загрузки")
            }
            return
        }

        val alreadyCopied = targetFile.exists() && targetFile.length() == downloadsModel.length()
        if (alreadyCopied) {
            if (llm == null) startLlmAsync(appContext, targetFile.absolutePath)
            return
        }

        if (copying) return
        copying = true
        scope.launch(Dispatchers.IO) {
            try {
                updateStatus("Копирую jarvis.task, не закрывай приложение (пара минут)...")
                targetFile.parentFile?.mkdirs()
                if (targetFile.exists()) targetFile.delete()
                val tmp = File(targetFile.parentFile ?: appContext.filesDir, targetFile.name + ".part")
                downloadsModel.copyTo(tmp, overwrite = true)
                if (tmp.length() != downloadsModel.length()) {
                    tmp.delete()
                    throw Exception("размер копии не совпал с оригиналом")
                }
                if (!tmp.renameTo(targetFile)) {
                    tmp.copyTo(targetFile, overwrite = true)
                    tmp.delete()
                }
                startLlmAsync(appContext, targetFile.absolutePath)
            } catch (e: Exception) {
                updateStatus("Ошибка копирования модели: ${e.message}")
            } finally {
                copying = false
            }
        }
    }

    private fun startLlmAsync(appContext: Context, path: String) {
        if (isLoadingModel) return
        isLoadingModel = true
        val manager = LlmInferenceManager(appContext, path)
        llm = manager
        scope.launch {
            try {
                updateStatus("Загружаю таск...")
                manager.initAsync()
                updateStatus("Джарвис готов")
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

    fun stopSpeaking() {
        tts?.stop()
    }

    fun handleCommand(rawText: String) {
        val interrupted = rawText.startsWith("__INTERRUPTED__")
        val trimmed = rawText.removePrefix("__INTERRUPTED__").trim()
        val lower = trimmed.lowercase()
        updateStatus(trimmed)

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
                replyAndSpeak(msg)
            }

            lower.startsWith("закрой") || lower.startsWith("сверни") || lower.contains("на рабочий стол") || lower.contains("выключись") -> {
                val ctx = appContextRef
                if (lower.contains("джарвис") || lower.contains("выключись")) {
                    replyAndSpeak("Отключаюсь, сэр.")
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
                } else {
                    updateStatus("Думаю...")
                    scope.launch {
                        val llmReply = llm?.reply(trimmed)
                        val baseReply = llmReply ?: OfflineDialogEngine.generateReply(trimmed)
                        replyAndSpeak(combineInterrupt(interrupted, baseReply))
                    }
                }
            }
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
            val style = if (Personality.rudeModeEnabled) "дерзко, с сарказмом и юмором как живой собеседник" else "вежливо и живо как Джарвис"
            val prompt = "Ты голосовой помощник Джарвис. Ответь $style, кратко по-русски (1-2 предложения): $cleanQuery"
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

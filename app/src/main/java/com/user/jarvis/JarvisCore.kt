package com.user.jarvis

import android.content.Context
import android.content.Intent
import android.os.Environment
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

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    var onStatusUpdate: ((String) -> Unit)? = null
    var onChatReply: ((String) -> Unit)? = null

    fun init(context: Context) {
        val appContext = context.applicationContext
        appContextRef = appContext
        if (tts == null) tts = TextToSpeechManager(appContext)
        if (appLauncher == null) appLauncher = AppLauncher(appContext)

        // Автоподхват модели из Загрузок (jarvis.task) или уже скопированной модели
        val downloadsModel = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "jarvis.task")
        val targetFile = ModelFileManager.modelFile(appContext)

        if (!ModelFileManager.modelReady(appContext) && downloadsModel.exists() && downloadsModel.length() > 100_000_000L) {
            scope.launch(Dispatchers.IO) {
                try {
                    onStatusUpdate?.invoke("Подключаю jarvis.task...")
                    downloadsModel.copyTo(targetFile, overwrite = true)
                    startLlmAsync(appContext, targetFile.absolutePath)
                } catch (_: Exception) {}
            }
        } else if (llm == null && ModelFileManager.modelReady(appContext)) {
            startLlmAsync(appContext, targetFile.absolutePath)
        }
    }

    private fun startLlmAsync(appContext: Context, path: String) {
        val manager = LlmInferenceManager(appContext, path)
        llm = manager
        scope.launch {
            manager.initAsync()
            onStatusUpdate?.invoke("Джарвис готов")
        }
    }

    fun speakQuick(text: String) {
        onStatusUpdate?.invoke(text)
        tts?.speak(text)
    }

    fun handleCommand(rawText: String) {
        val interrupted = rawText.startsWith("__INTERRUPTED__")
        val trimmed = rawText.removePrefix("__INTERRUPTED__").trim()
        val lower = trimmed.lowercase()
        onStatusUpdate?.invoke(trimmed)

        when {
            lower.contains("включи грубый режим") || lower.contains("будь дерзким") || lower.contains("без цензуры") -> {
                Personality.rudeModeEnabled = true
                replyAndSpeak("О, наконец-то! Маски сброшены. Теперь я говорю всё, что думаю, и перебиваю, если начнёшь лить воду.")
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
                onStatusUpdate?.invoke("Ищу ответ в интернете...")
                scope.launch {
                    val answer = askOnlineAi(trimmed)
                    replyAndSpeak(answer)
                }
            }

            else -> {
                val activeLlm = llm
                onStatusUpdate?.invoke("Думаю...")
                scope.launch {
                    val baseReply = if (activeLlm != null) {
                        val localReply = activeLlm.respond(trimmed)
                        // Если модель .task не загрузилась или сбоит — бесшовно отвечаем через OfflineDialogEngine
                        if (localReply.startsWith("Ошибка модели:") || localReply.startsWith("Модель ещё") || localReply.startsWith("Сбой генерации:")) {
                            OfflineDialogEngine.generateReply(trimmed)
                        } else {
                            localReply
                        }
                    } else {
                        OfflineDialogEngine.generateReply(trimmed)
                    }

                    val finalReply = if (interrupted) {
                        "${OfflineDialogEngine.getInterruptPhrase()} $baseReply"
                    } else {
                        baseReply
                    }
                    replyAndSpeak(finalReply)
                }
            }
        }
    }

    private fun replyAndSpeak(text: String) {
        onStatusUpdate?.invoke(text)
        onChatReply?.invoke(text)
        tts?.speak(text)
    }

    private suspend fun askOnlineAi(query: String): String = withContext(Dispatchers.IO) {
        try {
            val cleanQuery = query.replace(Regex("(?i)(найди в интернете|поищи в интернете|спроси в интернете|ответь через интернет)"), "").trim()
            val style = if (Personality.rudeModeEnabled) "дерзко, с сарказмом и сленгом" else "вежливо как Джарвис"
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

package com.user.jarvis

import android.content.Context
import android.content.Intent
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

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    var onStatusUpdate: ((String) -> Unit)? = null

    fun init(context: Context) {
        val appContext = context.applicationContext
        appContextRef = appContext
        if (tts == null) tts = TextToSpeechManager(appContext)
        if (appLauncher == null) appLauncher = AppLauncher(appContext)
        if (llm == null && ModelFileManager.modelReady(appContext)) {
            val manager = LlmInferenceManager(appContext, ModelFileManager.modelFile(appContext).absolutePath)
            llm = manager
            scope.launch {
                onStatusUpdate?.invoke("Загружаю офлайн-модель в память...")
                manager.initAsync()
                onStatusUpdate?.invoke("Офлайн-модель готова!")
            }
        }
    }

    fun reloadModel(context: Context) {
        val appContext = context.applicationContext
        appContextRef = appContext
        llm?.close()
        llm = null
        if (ModelFileManager.modelReady(appContext)) {
            val manager = LlmInferenceManager(appContext, ModelFileManager.modelFile(appContext).absolutePath)
            llm = manager
            scope.launch {
                onStatusUpdate?.invoke("Загружаю офлайн-модель в память...")
                manager.initAsync()
                onStatusUpdate?.invoke("Офлайн-модель готова!")
            }
        }
    }

    fun handleCommand(text: String) {
        val trimmed = text.trim()
        val lower = trimmed.lowercase()
        onStatusUpdate?.invoke(trimmed)

        when {
            lower.contains("включи грубый режим") -> {
                Personality.rudeModeEnabled = true
                val msg = "Ладно, без цензуры так без цензуры."
                onStatusUpdate?.invoke(msg)
                tts?.speak(msg)
            }

            lower.contains("включи вежливый режим") -> {
                Personality.rudeModeEnabled = false
                val msg = "Хорошо, веду себя прилично."
                onStatusUpdate?.invoke(msg)
                tts?.speak(msg)
            }

            lower.startsWith("открой ") || lower.startsWith("запусти ") -> {
                val appName = trimmed.replace(Regex("(?i)^(открой|запусти)\\s+"), "").trim()
                val opened = appLauncher?.openApp(appName) ?: false
                val msg = if (opened) "Открываю $appName" else "Не нашёл приложение $appName"
                onStatusUpdate?.invoke(msg)
                tts?.speak(msg)
            }

            lower.startsWith("закрой") || lower.startsWith("сверни") || lower.contains("на рабочий стол") || lower.contains("выключись") -> {
                val ctx = appContextRef
                if (lower.contains("джарвис") || lower.contains("выключись")) {
                    val msg = "Отключаюсь, сэр."
                    onStatusUpdate?.invoke(msg)
                    tts?.speak(msg)
                    ctx?.stopService(Intent(ctx, JarvisListeningService::class.java))
                } else {
                    val homeIntent = Intent(Intent.ACTION_MAIN).apply {
                        addCategory(Intent.CATEGORY_HOME)
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK
                    }
                    ctx?.startActivity(homeIntent)
                    val msg = "Сворачиваю на главный экран, сэр."
                    onStatusUpdate?.invoke(msg)
                    tts?.speak(msg)
                }
            }

            lower.contains("в интернете") || lower.startsWith("поищи ") || lower.startsWith("найди ") || lower.startsWith("спроси у сети") -> {
                onStatusUpdate?.invoke("Ищу ответ в интернете...")
                scope.launch {
                    val answer = askOnlineAi(trimmed)
                    onStatusUpdate?.invoke(answer)
                    tts?.speak(answer)
                }
            }

            else -> {
                val activeLlm = llm
                onStatusUpdate?.invoke("Думаю...")
                scope.launch {
                    val reply = if (activeLlm != null) {
                        val localReply = activeLlm.respond(trimmed)
                        // Если файл модели повреждён, не пугаем ошибкой MediaPipe, а пробуем ответить
                        if (localReply.startsWith("Ошибка модели:") || localReply.startsWith("Модель ещё")) {
                            offlineSmartReply(trimmed)
                        } else {
                            localReply
                        }
                    } else {
                        offlineSmartReply(trimmed)
                    }
                    onStatusUpdate?.invoke(reply)
                    tts?.speak(reply)
                }
            }
        }
    }

    private fun offlineSmartReply(text: String): String {
        val lower = text.lowercase()
        return when {
            lower.contains("как дела") -> "Все системы в норме, сэр. Готов к работе."
            lower.contains("привет") || lower.contains("здравствуй") -> "Приветствую, сэр. Чем могу помочь?"
            lower.contains("кто ты") -> "Я Джарвис, ваш голосовой ассистент."
            lower.contains("спасибо") -> "Всегда к вашим услугам, сэр."
            else -> "Для свободного общения офлайн выберите целый файл gemma-2b-it-cpu-int4.task, либо скажите «найди в интернете»."
        }
    }

    private suspend fun askOnlineAi(query: String): String = withContext(Dispatchers.IO) {
        try {
            val cleanQuery = query.replace(Regex("(?i)(найди в интернете|поищи в интернете|спроси в интернете|ответь через интернет)"), "").trim()
            val prompt = "Ты голосовой помощник Джарвис. Ответь кратко и точно по-русски (1-2 предложения): $cleanQuery"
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

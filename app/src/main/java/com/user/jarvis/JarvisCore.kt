package com.user.jarvis

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Single shared instance of the model/voice/launcher stack, used by both
 * MainActivity (when the app is open) and JarvisListeningService (when it's
 * running in the background) — so the model is only ever loaded into memory
 * once, no matter which of the two triggered a command.
 */
object JarvisCore {

    var llm: LlmInferenceManager? = null
        private set

    private var tts: TextToSpeechManager? = null
    private var appLauncher: AppLauncher? = null

    private val webSearch = WebSearchManager(
        apiEndpoint = "https://your-search-api.example.com/search",
        apiKey = "YOUR_API_KEY"
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Optional hook for whichever screen is currently visible to reflect status. */
    var onStatusUpdate: ((String) -> Unit)? = null

    fun init(context: Context) {
        val appContext = context.applicationContext
        if (tts == null) tts = TextToSpeechManager(appContext)
        if (appLauncher == null) appLauncher = AppLauncher(appContext)
        if (llm == null && ModelFileManager.modelReady(appContext)) {
            llm = LlmInferenceManager(appContext, ModelFileManager.modelFile(appContext).absolutePath)
        }
    }

    fun handleCommand(text: String) {
        val trimmed = text.trim()
        val lower = trimmed.lowercase()
        onStatusUpdate?.invoke(trimmed)

        when {
            lower.contains("включи грубый режим") -> {
                Personality.rudeModeEnabled = true
                tts?.speak("Ладно, без цензуры так без цензуры.")
            }

            lower.contains("включи вежливый режим") -> {
                Personality.rudeModeEnabled = false
                tts?.speak("Хорошо, веду себя прилично.")
            }

            lower.startsWith("открой ") -> {
                val appName = trimmed.removePrefix("открой ").trim()
                val opened = appLauncher?.openApp(appName) ?: false
                tts?.speak(if (opened) "Открываю $appName" else "Не нашёл приложение \"$appName\"")
            }

            lower.startsWith("найди в интернете") || lower.startsWith("поищи в интернете") -> {
                val query = trimmed.substringAfter("интернете").trim()
                scope.launch {
                    val result = webSearch.search(query)
                    tts?.speak(result)
                }
            }

            else -> {
                val activeLlm = llm ?: run {
                    tts?.speak("Сначала выбери файл модели в приложении.")
                    return
                }
                scope.launch {
                    val reply = activeLlm.respond(trimmed)
                    tts?.speak(reply)
                }
            }
        }
    }
}

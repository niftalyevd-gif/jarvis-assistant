package com.user.jarvis

import android.content.Context
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import com.google.mediapipe.tasks.genai.llminference.LlmInferenceSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class LlmInferenceManager(
    private val context: Context,
    private val modelPath: String
) {
    private var llmInference: LlmInference? = null
    private val lock = Mutex()
    private val history = ArrayDeque<Pair<String, String>>()

    var lastError: String = "Модель ещё инициализируется..."
        private set

    suspend fun initAsync() = withContext(Dispatchers.IO) {
        try {
            val options = LlmInference.LlmInferenceOptions.builder()
                .setModelPath(modelPath)
                .setMaxTokens(1024)
                .setMaxTopK(64)
                .build()
            llmInference = LlmInference.createFromOptions(context, options)
            lastError = "Модель загружена"
        } catch (e: Throwable) {
            llmInference = null
            lastError = "Ошибка модели: ${e.javaClass.simpleName} — ${e.message}"
        }
    }

    private fun buildPrompt(userText: String): String {
        val system = Personality.systemPrompt() +
            "\nПравила ответа: " +
            "1) Сначала ответь на вопрос по существу и точно, простыми словами. " +
            "2) Только потом, если уместно, добавь короткую шутку. " +
            "3) Если не знаешь ответ, честно скажи, что не знаешь. Не выдумывай слова и факты. " +
            "4) Отвечай по-русски, 1–3 коротких предложения, без списков, смайликов и звёздочек."
        val sb = StringBuilder()
        var first = true
        for ((u, a) in history) {
            sb.append("<start_of_turn>user\n")
            if (first) {
                sb.append(system).append("\n\n")
                first = false
            }
            sb.append(u).append("<end_of_turn>\n<start_of_turn>model\n")
            sb.append(a).append("<end_of_turn>\n")
        }
        sb.append("<start_of_turn>user\n")
        if (first) sb.append(system).append("\n\n")
        sb.append(userText).append("<end_of_turn>\n<start_of_turn>model\n")
        return sb.toString()
    }

    private fun generate(engine: LlmInference, prompt: String): String {
        val sessionOptions = LlmInferenceSession.LlmInferenceSessionOptions.builder()
            .setTopK(30)
            .setTemperature(0.5f)
            .build()
        val session = LlmInferenceSession.createFromOptions(engine, sessionOptions)
        try {
            session.addQueryChunk(prompt)
            return session.generateResponse()
        } finally {
            session.close()
        }
    }

    // Возвращает null, если модель не готова или сбой: тогда используем запасной движок
    suspend fun reply(userText: String): String? = withContext(Dispatchers.IO) {
        lock.withLock {
            val engine = llmInference
            if (engine == null) {
                null
            } else {
                try {
                    val raw = generate(engine, buildPrompt(userText))
                    val answer = raw.replace("<end_of_turn>", "").replace("*", "").trim()
                    if (answer.isBlank()) {
                        null
                    } else {
                        history.addLast(userText.take(200) to answer.take(300))
                        while (history.size > 2) history.removeFirst()
                        answer
                    }
                } catch (e: Throwable) {
                    lastError = "Сбой вывода: ${e.message}"
                    null
                }
            }
        }
    }

    fun close() {
        try {
            llmInference?.close()
        } catch (_: Throwable) {
        }
    }
}

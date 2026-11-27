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

    val isReady: Boolean
        get() = llmInference != null

    companion object {
        private const val MAX_HISTORY = 3
        private const val MAX_USER_TEXT = 300
        private const val MAX_ANSWER_TEXT = 260
        private const val MAX_TOKENS = 1024
    }

    suspend fun initAsync() = withContext(Dispatchers.IO) {
        try {
            val options = LlmInference.LlmInferenceOptions.builder()
                .setModelPath(modelPath)
                .setMaxTokens(MAX_TOKENS)
                .setMaxTopK(64)
                .build()

            llmInference = LlmInference.createFromOptions(context, options)
            lastError = "Модель загружена"
        } catch (e: Throwable) {
            llmInference = null
            lastError = "Ошибка модели: ${e.javaClass.simpleName}: ${e.message}"
        }
    }

    private fun buildPrompt(userText: String): String {
        val system = """
            ${Personality.systemPrompt().take(650)}

            Правила:
            - Отвечай только по-русски, 1-2 короткими утвердительными предложениями.
            - Никогда не повторяй слова пользователя и не задавай вопросов (без знака вопроса).
            - Не используй один и тот же шаблон ответа.
        """.trimIndent()

        val sampleUser = "Ну что ты, консерва"
        val sampleReply = if (Personality.rudeModeEnabled) {
            "Зато эта консерва помнит всё, что ты натворил в коде, а у тебя память как у золотой рыбки."
        } else {
            "Зато эта консерва работает без перерывов на обед и сон, сэр."
        }

        val sb = StringBuilder()

        sb.append("<start_of_turn>user\n")
        sb.append(system)
        sb.append("\n\nПример:\nПользователь: $sampleUser\nАссистент: $sampleReply")
        sb.append("<end_of_turn>\n")

        sb.append("<start_of_turn>model\n")
        sb.append("Принято, отвечаю разнообразно, остроумно и без вопросов.")
        sb.append("<end_of_turn>\n")

        for ((user, assistant) in history) {
            sb.append("<start_of_turn>user\n")
            sb.append(user)
            sb.append("<end_of_turn>\n")

            sb.append("<start_of_turn>model\n")
            sb.append(assistant)
            sb.append("<end_of_turn>\n")
        }

        sb.append("<start_of_turn>user\n")
        sb.append(userText)
        sb.append("<end_of_turn>\n")

        sb.append("<start_of_turn>model\n")

        return sb.toString()
    }

    private fun generate(engine: LlmInference, prompt: String): String {
        val sessionOptions = LlmInferenceSession.LlmInferenceSessionOptions.builder()
            .setTopK(64)
            .setTemperature(0.85f)
            .build()

        val session = LlmInferenceSession.createFromOptions(engine, sessionOptions)
        try {
            session.addQueryChunk(prompt)
            return session.generateResponse()
        } finally {
            session.close()
        }
    }

    private fun normalizeForCompare(text: String): String {
        return text.lowercase()
            .replace(Regex("[\\p{Punct}«»—–…]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun isEchoOrInvalid(answer: String, userText: String): Boolean {
        val normAnswer = normalizeForCompare(answer)
        val normUser = normalizeForCompare(userText)
        if (normAnswer.isBlank()) return true
        if (normAnswer == normUser) return true
        if (normUser.length >= 4 && normAnswer.startsWith(normUser) && normAnswer.length <= normUser.length + 6) {
            return true
        }
        if (answer.trim().endsWith("?") && normAnswer.split(" ").size <= 6) {
            return true
        }
        return false
    }

    private fun trimAnswerCleanly(text: String, maxLen: Int): String {
        val collapsed = text.replace(Regex("\\s+"), " ").trim()
        if (collapsed.length <= maxLen) return collapsed

        val slice = collapsed.take(maxLen)
        val sentenceEnd = listOf('.', '!', '?')
            .map { slice.lastIndexOf(it) }
            .maxOrNull() ?: -1

        if (sentenceEnd >= maxLen / 2) {
            return slice.take(sentenceEnd + 1).trim()
        }

        val lastSpace = slice.lastIndexOf(' ')
        return if (lastSpace > 0) slice.take(lastSpace).trim() else slice.trim()
    }

    suspend fun reply(userText: String): String? =
        withContext(Dispatchers.IO) {
            lock.withLock {
                val engine = llmInference
                if (engine == null) {
                    lastError = "Модель не загружена"
                    return@withLock null
                }

                val cleanUserText = userText.trim()
                if (cleanUserText.isBlank()) return@withLock null

                val truncatedUserText = cleanUserText.take(MAX_USER_TEXT)
                val prompt = buildPrompt(truncatedUserText)

                return@withLock try {
                    val rawResponse = generate(engine, prompt)
                        .substringBefore("<end_of_turn>")
                        .trim()

                    if (isEchoOrInvalid(rawResponse, truncatedUserText)) {
                        lastError = "Модель вернула эхо или вопрос"
                        return@withLock null
                    }

                    val answer = trimAnswerCleanly(rawResponse, MAX_ANSWER_TEXT)

                    if (history.size >= MAX_HISTORY) {
                        history.removeFirst()
                    }
                    history.addLast(truncatedUserText to answer)

                    lastError = ""
                    answer
                } catch (e: Throwable) {
                    lastError = "Ошибка генерации: ${e.javaClass.simpleName}: ${e.message}"
                    null
                }
            }
        }
}

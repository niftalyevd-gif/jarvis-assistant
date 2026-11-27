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
        private const val MAX_HISTORY = 2
        private const val MAX_USER_TEXT = 240
        private const val MAX_ANSWER_TEXT = 180
        private const val MAX_TOKENS = 1024
    }

    suspend fun initAsync() = withContext(Dispatchers.IO) {
        try {
            val options = LlmInference.LlmInferenceOptions.builder()
                .setModelPath(modelPath)
                .setMaxTokens(MAX_TOKENS)
                .setMaxTopK(32)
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
            Ты — голосовой ассистент Джарвис.
            Отвечай только по-русски, грамотно, логично и по делу — 1-2 коротких предложения.
            Не выдумывай странных сравнений и не повторяй одни и те же слова.
            Не задавай вопросов в конце ответа.
        """.trimIndent()

        val sb = StringBuilder()

        sb.append("<start_of_turn>user\n")
        sb.append(system)
        sb.append("\n\nПример:\nПользователь: Привет\nАссистент: Привет, я на связи и готов к работе.")
        sb.append("<end_of_turn>\n")

        sb.append("<start_of_turn>model\n")
        sb.append("Принято, отвечаю логично, коротко и по делу.")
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
            .setTopK(32)
            .setTemperature(0.55f)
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

    private fun hasGibberishOrRepetition(answer: String): Boolean {
        val norm = normalizeForCompare(answer)
        if (norm.isBlank()) return true

        val words = norm.split(" ").filter { it.length >= 2 }
        if (words.size >= 4) {
            val counts = words.groupingBy { it }.eachCount()
            // Если любое слово повторяется 3 и более раз в коротком ответе — это сбой/галлюцинация
            if (counts.values.any { it >= 3 }) return true
        }

        // Отсекаем явный словесный мусор
        val badTokens = listOf("наждака", "выбеленная", "лесу как в лесу")
        if (badTokens.any { norm.contains(it) }) return true

        return false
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
        if (hasGibberishOrRepetition(answer)) {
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
                        lastError = "Модель вернула эхо, вопрос или мусор"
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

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
        private const val MAX_HISTORY = 4 // Немного увеличили память для контекста
        private const val MAX_USER_TEXT = 500 // Даем пользователю сказать больше
        private const val MAX_ANSWER_TEXT = 300 // Разрешаем модели отвечать чуть длиннее
        private const val MAX_TOKENS = 1024
    }

    suspend fun initAsync() = withContext(Dispatchers.IO) {
        try {
            val options = LlmInference.LlmInferenceOptions.builder()
                .setModelPath(modelPath)
                .setMaxTokens(MAX_TOKENS)
                .setMaxTopK(40) // Увеличили для разнообразия
                .build()

            llmInference = LlmInference.createFromOptions(context, options)
            lastError = "Модель загружена"
        } catch (e: Throwable) {
            llmInference = null
            lastError = "Ошибка модели: ${e.javaClass.simpleName}: ${e.message}"
        }
    }

    private fun buildPrompt(userText: String): String {
        // Убрали жесткие запреты. Разрешили модели быть живой.
        val system = Personality.systemPrompt() + """

            Ты - Джарвис, умный и живой голосовой ассистент. 
            Отвечай естественно, как человек. Можешь поддерживать беседу, шутить, задавать встречные вопросы, если это уместно.
            Не будь роботом. Твой ответ должен быть логичным, кратким и по делу.
            Не повторяй слова пользователя как попугай.
        """.trimIndent()

        val sb = StringBuilder()

        sb.append("<start_of_turn>user\n")
        sb.append(system)
        sb.append("<end_of_turn>\n")

        sb.append("<start_of_turn>model\n")
        sb.append("Понял. Я готов к полноценному диалогу.")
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
            .setTopK(40)
            .setTemperature(0.6f) // Подняли температуру, чтобы ответы были разнообразнее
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

    // Оставили только самую базовую проверку на полный бред (повтор одного слова 3 раза)
    private fun hasGibberishOrRepetition(answer: String): Boolean {
        val norm = normalizeForCompare(answer)
        if (norm.isBlank()) return true

        val words = norm.split(" ").filter { it.length >= 2 }
        if (words.size >= 4) {
            val counts = words.groupingBy { it }.eachCount()
            if (counts.values.any { it >= 3 }) return true // Если одно слово повторяется 3+ раза
        }
        return false
    }

    // Убрали проверку на вопросы и на "эхо". Теперь модель может отвечать свободно.
    private fun isEchoOrInvalid(answer: String, userText: String): Boolean {
        val normAnswer = normalizeForCompare(answer)
        if (normAnswer.isBlank()) return true
        
        // Если ответ - это точная копия вопроса, это плохо
        if (normAnswer == normalizeForCompare(userText)) return true
        
        // Если модель просто выдала мусор (одно слово 10 раз подряд)
        if (hasGibberishOrRepetition(answer)) return true
        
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

                    // Если проверка не пройдена, мы просто возвращаем null (сработает офлайн-движок),
                    // но теперь эта проверка срабатывает ГОРАЗДО РЕЖЕ.
                    if (isEchoOrInvalid(rawResponse, truncatedUserText)) {
                        lastError = "Модель вернула невалидный ответ"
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

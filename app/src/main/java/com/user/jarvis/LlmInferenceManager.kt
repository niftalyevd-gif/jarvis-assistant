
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

    companion object {
        private const val MAX_HISTORY = 3
        private const val MAX_USER_TEXT = 500
        private const val MAX_ANSWER_TEXT = 500
    }

    suspend fun initAsync() = withContext(Dispatchers.IO) {
        try {
            val options = LlmInference.LlmInferenceOptions.builder()
                .setModelPath(modelPath)
                .setMaxTokens(256)
                .setMaxTopK(64)
                .build()

            llmInference = LlmInference.createFromOptions(
                context,
                options
            )

            lastError = "Модель загружена"

        } catch (e: Throwable) {
            llmInference = null

            lastError =
                "Ошибка модели: ${e.javaClass.simpleName} — ${e.message}"
        }
    }

    private fun buildPrompt(userText: String): String {
        val system = """
            ${Personality.systemPrompt()}

            Дополнительные правила общения:

            Ты — Jarvis, личный голосовой помощник пользователя.
            Всегда отвечай на русском языке.

            Внимательно понимай смысл последнего сообщения пользователя.
            Выполняй именно его просьбу.

            Если пользователь просит рассказать шутку —
            расскажи шутку.
            Если пользователь задаёт вопрос —
            ответь на этот вопрос.
            Если пользователь просит что-то объяснить —
            объясни это простыми словами.

            Не заменяй просьбу пользователя случайным вопросом.
            Не меняй тему без причины.
            Не повторяй вопрос пользователя вместо ответа.

            Отвечай естественно, как живой собеседник.
            Можно иногда немного пошутить, если это уместно.
            Не шути, если пользователь просит серьёзный ответ.

            Обычно отвечай 1–3 короткими предложениями.
            Не используй списки, если их не попросили.
            Не добавляй ненужные вступления.
            Не задавай вопрос в конце каждого ответа.

            Если не знаешь ответ, честно скажи об этом.
            Не выдумывай факты.

            В первую очередь выполняй последнюю просьбу пользователя.
        """.trimIndent()

        val sb = StringBuilder()

        // Системная инструкция — отдельный системный ход
        sb.append("<start_of_turn>system\n")
        sb.append(system)
        sb.append("<end_of_turn>\n")

        // Предыдущие сообщения
        for ((user, assistant) in history) {
            sb.append("<start_of_turn>user\n")
            sb.append(user)
            sb.append("<end_of_turn>\n")

            sb.append("<start_of_turn>model\n")
            sb.append(assistant)
            sb.append("<end_of_turn>\n")
        }

        // Текущее сообщение
        sb.append("<start_of_turn>user\n")
        sb.append(userText)
        sb.append("<end_of_turn>\n")

        // Модель должна продолжить ответ
        sb.append("<start_of_turn>model\n")

        return sb.toString()
    }

    private fun generate(
        engine: LlmInference,
        prompt: String
    ): String {
        val sessionOptions =
            LlmInferenceSession.LlmInferenceSessionOptions.builder()
                .setTopK(40)
                .setTemperature(0.7f)
                .build()

        val session = LlmInferenceSession.createFromOptions(
            engine,
            sessionOptions
        )

        try {
            session.addQueryChunk(prompt)

            return session.generateResponse()

        } finally {
            session.close()
        }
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

                if (cleanUserText.isBlank()) {
                    return@withLock null
                }

                try {
                    val prompt = buildPrompt(
                        cleanUserText.take(MAX_USER_TEXT)
                    )

                    val raw = generate(
                        engine,
                        prompt
                    )

                    val answer = raw
                        .replace("<end_of_turn>", "")
                        .replace("<start_of_turn>", "")
                        .replace("<end_of_text>", "")
                        .replace("*", "")
                        .trim()

                    if (answer.isBlank()) {
                        lastError = "Модель вернула пустой ответ"
                        return@withLock null
                    }

                    // Сохраняем разговор
                    history.addLast(
                        cleanUserText.take(MAX_USER_TEXT) to
                            answer.take(MAX_ANSWER_TEXT)
                    )

                    while (history.size > MAX_HISTORY) {
                        history.removeFirst()
                    }

                    lastError = "Модель отвечает"

                    answer

                } catch (e: Throwable) {
                    lastError =
                        "Сбой вывода: ${e.javaClass.simpleName} — ${e.message}"

                    null
                }
            }
        }

    fun clearHistory() {
        history.clear()
    }

    fun close() {
        try {
            llmInference?.close()
        } catch (_: Throwable) {
        }

        llmInference = null
        history.clear()
    }
}

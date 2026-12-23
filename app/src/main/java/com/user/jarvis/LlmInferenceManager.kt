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
    private var ggufHandle: Long = 0L
    private val lock = Mutex()
    private val history = ArrayDeque<Pair<String, String>>()

    var lastError: String = "Модель ещё инициализируется..."
        private set

    val isReady: Boolean
        get() = llmInference != null || ggufHandle != 0L

    val isGguf: Boolean
        get() = modelPath.endsWith(".gguf", ignoreCase = true)

    companion object {
        private const val MAX_HISTORY = 4 // Немного увеличили память для контекста
        private const val MAX_USER_TEXT = 500 // Даем пользователю сказать больше
        private const val MAX_ANSWER_TEXT = 300 // Разрешаем модели отвечать чуть длиннее
        private const val MAX_TOKENS = 1024
        private const val MAX_CODE_CHARS = 12_000
        private const val GGUF_CTX_SIZE = 4096
        private const val GGUF_MAX_CODE_TOKENS = 2048
    }

    suspend fun initAsync() = withContext(Dispatchers.IO) {
        lock.withLock {
            closeLocked()
            try {
                if (isGguf) {
                    if (!LlamaCppBridge.isNativeAvailable()) {
                        lastError = "Не загружена библиотека llama_jni: ${LlamaCppBridge.loadError}"
                        return@withContext
                    }
                    val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 6)
                    val handle = LlamaCppBridge.nativeInit(
                        modelPath = modelPath,
                        nCtx = GGUF_CTX_SIZE,
                        nThreads = threads,
                        nGpuLayers = 0
                    )
                    if (handle == 0L) {
                        lastError = "Ошибка инициализации GGUF: $modelPath"
                        return@withContext
                    }
                    ggufHandle = handle
                    lastError = "GGUF модель загружена"
                    return@withContext
                }

                val options = LlmInference.LlmInferenceOptions.builder()
                    .setModelPath(modelPath)
                    .setMaxTokens(MAX_TOKENS)
                    .setMaxTopK(40) // Увеличили для разнообразия
                    .build()

                llmInference = LlmInference.createFromOptions(context, options)
                lastError = "Модель загружена"
            } catch (e: Throwable) {
                closeLocked()
                lastError = "Ошибка модели: ${e.javaClass.simpleName}: ${e.message}"
            }
        }
    }

    private fun closeLocked() {
        try {
            llmInference?.close()
        } catch (_: Throwable) {
        }
        llmInference = null

        if (ggufHandle != 0L) {
            try {
                LlamaCppBridge.nativeFree(ggufHandle)
            } catch (_: Throwable) {
            }
            ggufHandle = 0L
        }
    }

    suspend fun close() = withContext(Dispatchers.IO) {
        lock.withLock {
            closeLocked()
        }
    }

    private fun systemText(): String {
        val base = "Ты Атлас, голосовой ассистент. Говори по-русски, живым разговорным языком, " +
            "без канцелярита. Отвечай коротко, одним-двумя предложениями, прямо на то, что сказал человек. " +
            "Не повторяй его слова и не задавай лишних вопросов. Если непонятно, переспроси одним коротким вопросом. " +
            "Например, на «как дела» ты отвечаешь: «Всё отлично, системы в норме. А у тебя как?»"
        val rude = if (Personality.rudeModeEnabled) {
            " Сейчас режим без цензуры: отвечай дерзко, с сарказмом и юмором, можешь ввернуть крепкое словцо."
        } else {
            " Тон дружелюбный, с лёгким юмором."
        }
        return base + rude
    }

    private fun buildPrompt(userText: String): String {
        // Формат Gemma: инструкция вшита в первый ход пользователя, дальше обычная история диалога.
        val turns = ArrayList<Pair<String, String?>>()
        for ((u, a) in history) turns.add(u to a)
        turns.add(userText to null)

        val sb = StringBuilder()
        turns.forEachIndexed { index, (user, assistant) ->
            sb.append("<start_of_turn>user\n")
            if (index == 0) {
                sb.append(systemText())
                sb.append("\n\n")
            }
            sb.append(user)
            sb.append("<end_of_turn>\n")
            sb.append("<start_of_turn>model\n")
            if (assistant != null) {
                sb.append(assistant)
                sb.append("<end_of_turn>\n")
            }
        }
        return sb.toString()
    }

    private fun buildCodePrompt(codePrompt: String): String {
        val systemMsg =
            "Ты Senior Kotlin/Android разработчик. Найди ошибки в коде, кратко перечисли их " +
                "и верни полный исправленный код без сокращений и без git diff."
        return buildString {
            append("<|im_start|>system\n")
            append(systemMsg)
            append("<|im_end|>\n")
            append("<|im_start|>user\n")
            append(codePrompt.take(MAX_CODE_CHARS))
            append("<|im_end|>\n")
            append("<|im_start|>assistant\n")
        }
    }

    private fun generate(engine: LlmInference, prompt: String): String {
        val sessionOptions = LlmInferenceSession.LlmInferenceSessionOptions.builder()
            .setTopK(20)
            .setTemperature(0.4f) // Маленькая модель на высокой температуре начинает нести бред
            .build()

        val session = LlmInferenceSession.createFromOptions(engine, sessionOptions)
        try {
            session.addQueryChunk(prompt)
            return session.generateResponse()
        } finally {
            session.close()
        }
    }

    private fun generateText(
        prompt: String,
        maxTokens: Int = MAX_TOKENS,
        temperature: Float = 0.4f,
        topK: Int = 20
    ): String {
        val handle = ggufHandle
        if (handle != 0L) {
            return LlamaCppBridge.nativeGenerate(
                handle = handle,
                prompt = prompt,
                maxTokens = maxTokens,
                temperature = temperature,
                topK = topK
            )
        }
        val engine = llmInference ?: error("Модель не загружена")
        return generate(engine, prompt)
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

        // Ответ должен быть в основном на русском (иначе модель уехала в другой язык или в кашу)
        val letters = answer.count { it.isLetter() }
        val cyrillic = answer.count { it in 'а'..'я' || it in 'А'..'Я' || it == 'ё' || it == 'Ё' }
        if (letters >= 6 && cyrillic * 10 < letters * 6) return true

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
                if (!isReady) {
                    lastError = "Модель не загружена"
                    return@withLock null
                }

                val cleanUserText = userText.trim()
                if (cleanUserText.isBlank()) return@withLock null

                val truncatedUserText = cleanUserText.take(MAX_USER_TEXT)
                val prompt = buildPrompt(truncatedUserText)

                return@withLock try {
                    val rawResponse = generateText(
                        prompt = prompt,
                        maxTokens = MAX_TOKENS,
                        temperature = 0.4f,
                        topK = 20
                    )
                        .substringBefore("<end_of_turn>")
                        .substringBefore("<|im_end|>")
                        .trim()
                        .removePrefix("Атлас:")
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

    suspend fun replyCodeReview(codePrompt: String): String? =
        withContext(Dispatchers.IO) {
            lock.withLock {
                if (!isReady) {
                    lastError = "Модель не загружена"
                    return@withLock null
                }

                if (codePrompt.isBlank()) return@withLock null

                return@withLock try {
                    val raw = generateText(
                        prompt = buildCodePrompt(codePrompt),
                        maxTokens = GGUF_MAX_CODE_TOKENS,
                        temperature = 0.2f,
                        topK = 20
                    )
                        .substringBefore("<|im_end|>")
                        .trim()
                    if (raw.isBlank()) {
                        lastError = "Модель вернула пустой ответ по коду"
                        return@withLock null
                    }
                    lastError = ""
                    raw
                } catch (e: Throwable) {
                    lastError = "Ошибка генерации кода: ${e.javaClass.simpleName}: ${e.message}"
                    null
                }
            }
        }
}

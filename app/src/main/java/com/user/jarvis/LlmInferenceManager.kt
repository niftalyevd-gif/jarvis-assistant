package com.user.jarvis

import android.content.Context
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class LlmInferenceManager(
    private val context: Context,
    private val modelPath: String
) {
    private var llmInference: LlmInference? = null
    private var lastError: String = "Модель ещё инициализируется..."

    suspend fun initAsync() = withContext(Dispatchers.IO) {
        try {
            val options = LlmInference.LlmInferenceOptions.builder()
                .setModelPath(modelPath)
                .setMaxTokens(256)
                .setTopK(40)
                .setTemperature(0.7f)
                .build()
            llmInference = LlmInference.createFromOptions(context, options)
        } catch (e: Throwable) {
            llmInference = null
            lastError = "Ошибка модели: ${e.javaClass.simpleName} — ${e.message}"
        }
    }

    suspend fun respond(userText: String): String = withContext(Dispatchers.IO) {
        try {
            val engine = llmInference
            if (engine != null) {
                val style = if (Personality.rudeModeEnabled) {
                    "Отвечай дерзко, с сарказмом и кратко по-русски."
                } else {
                    "Ты Джарвис, вежливый и умный помощник. Отвечай кратко по-русски."
                }
                val prompt = "$style\nПользователь: $userText\nДжарвис:"
                val reply = engine.generateResponse(prompt)
                if (!reply.isNullOrBlank()) {
                    return@withContext reply.trim()
                }
            }
            lastError
        } catch (e: Throwable) {
            "Сбой генерации: ${e.message}"
        }
    }

    fun close() {
        try {
            llmInference?.close()
        } catch (_: Throwable) {}
    }
}


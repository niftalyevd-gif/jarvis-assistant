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

    init {
        try {
            val options = LlmInference.LlmInferenceOptions.builder()
                .setModelPath(modelPath)
                .setMaxTokens(256)
                .setTopK(40)
                .setTemperature(0.7f)
                .build()
            llmInference = LlmInference.createFromOptions(context, options)
        } catch (_: Throwable) {
            llmInference = null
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
            "Офлайн-модель не загружена или несовместима с процессором. Выберите файл cpu-int4.task."
        } catch (e: Throwable) {
            "Ошибка офлайн-модели: ${e.message}"
        }
    }

    fun close() {
        try {
            llmInference?.close()
        } catch (_: Throwable) {}
    }
}

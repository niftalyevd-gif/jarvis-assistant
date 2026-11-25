package com.user.jarvis

import android.content.Context
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import com.google.mediapipe.tasks.genai.llminference.LlmInference.LlmInferenceOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Wraps the offline LLM. Put a converted .task model file (see README.md for
 * where to get one — e.g. Gemma 2 2B or Qwen2 1.5B) at:
 *   /data/local/tmp/llm/model.task
 * or bundle it in assets if you prefer (bigger APK, no manual copy step).
 */
class LlmInferenceManager(context: Context, private val modelPath: String) {

    private val llmInference: LlmInference by lazy {
        val options = LlmInferenceOptions.builder()
            .setModelPath(modelPath)
            .setMaxTokens(512)
            .setTopK(40)
            .setTemperature(0.8f)
            .build()
        LlmInference.createFromOptions(context, options)
    }

    private val history = StringBuilder()

    /** Resets conversation memory (call this if you add a "забудь всё" voice command). */
    fun resetConversation() {
        history.clear()
    }

    suspend fun respond(userText: String): String = withContext(Dispatchers.Default) {
        history.append("Пользователь: ").append(userText).append("\n")

        val prompt = buildString {
            append(Personality.systemPrompt())
            append("\n\n--- Диалог ---\n")
            append(history)
            append("Джарвис:")
        }

        val result = llmInference.generateResponse(prompt)
        history.append("Джарвис: ").append(result).append("\n")
        result
    }

    fun close() {
        llmInference.close()
    }
}

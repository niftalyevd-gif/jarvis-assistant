package com.user.jarvis

import java.util.concurrent.atomic.AtomicBoolean

object LlamaCppBridge {
    private val loaded = AtomicBoolean(false)
    var loadError: String? = null
        private set

    init {
        try {
            System.loadLibrary("llama_jni")
            loaded.set(true)
        } catch (t: Throwable) {
            loaded.set(false)
            loadError = "${t.javaClass.simpleName}: ${t.message}"
        }
    }

    fun isNativeAvailable(): Boolean = loaded.get()

    external fun nativeInit(
        modelPath: String,
        nCtx: Int,
        nThreads: Int,
        nGpuLayers: Int
    ): Long

    external fun nativeGenerate(
        handle: Long,
        system: String,
        user: String,
        maxTokens: Int,
        temperature: Float,
        topK: Int
    ): ByteArray

    external fun nativeStop()

    external fun nativeReset()

    external fun nativePartial(): ByteArray

    external fun nativeFree(handle: Long)
}

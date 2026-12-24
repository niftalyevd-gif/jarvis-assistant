package com.user.jarvis

import android.content.Context
import android.os.Environment
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineNemoEncDecCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import java.io.File

/** GigaAM v3: точно распознаёт команду после слова «Атлас». Vosk по-прежнему ждёт само слово. */
object GigaAm {

    private const val MODEL = "model.int8.onnx"
    private const val TOKENS = "tokens.txt"

    // Недокачанный файл роняет приложение, поэтому маленькие не берём
    private const val MIN_MODEL_BYTES = 150L * 1024 * 1024

    @Volatile
    private var recognizer: OfflineRecognizer? = null

    @Volatile
    private var loading = false

    val ready: Boolean get() = recognizer != null

    /** Копирует модель из «Загрузок» (один раз) и загружает её в фоне. */
    fun prepare(context: Context) {
        if (recognizer != null || loading) return
        loading = true
        val app = context.applicationContext
        Thread {
            try {
                val dir = File(app.filesDir, "gigaam").apply { mkdirs() }
                val model = File(dir, MODEL)
                val tokens = File(dir, TOKENS)

                if (model.length() < MIN_MODEL_BYTES || tokens.length() == 0L) {
                    @Suppress("DEPRECATION")
                    val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                    val newModel = File(downloads, MODEL)
                    val newTokens = File(downloads, TOKENS)
                    if (!newModel.canRead() || !newTokens.canRead() || newModel.length() < MIN_MODEL_BYTES) {
                        JarvisUiState.log(
                            JarvisUiState.Kind.WARN,
                            "GigaAM не найден: нужны $MODEL и $TOKENS в «Загрузках» и доступ ко всем файлам"
                        )
                        return@Thread
                    }
                    copy(newTokens, tokens)
                    copy(newModel, model)
                }

                val config = OfflineRecognizerConfig(
                    featConfig = FeatureConfig(sampleRate = 16000, featureDim = 64),
                    modelConfig = OfflineModelConfig(
                        nemo = OfflineNemoEncDecCtcModelConfig(model = model.absolutePath),
                        tokens = tokens.absolutePath,
                        numThreads = 2,
                        modelType = "nemo_ctc"
                    )
                )
                recognizer = OfflineRecognizer(assetManager = null, config = config)
                JarvisUiState.log(JarvisUiState.Kind.OK, "GigaAM подключён")
            } catch (e: Throwable) {
                CrashLogger.log("ОШИБКА ЗАГРУЗКИ GigaAM", e)
                JarvisUiState.log(JarvisUiState.Kind.ERROR, "GigaAM не загрузился: ${e.message}")
            } finally {
                loading = false
            }
        }.start()
    }

    private fun copy(from: File, to: File) {
        val temp = File(to.parentFile, to.name + ".tmp")
        from.inputStream().use { input -> temp.outputStream().use { input.copyTo(it) } }
        if (!temp.renameTo(to)) error("не удалось скопировать ${to.name}")
    }

    /** Текст из записи, начиная с отсчёта from. null — пусть распознаёт Vosk. */
    fun recognize(pcm: ShortArray, from: Int): String? {
        val engine = recognizer ?: return null
        val start = from.coerceIn(0, pcm.size)
        if (pcm.size - start < 1600) return null
        return try {
            val samples = FloatArray(pcm.size - start) { pcm[start + it] / 32768f }
            val stream = engine.createStream()
            try {
                stream.acceptWaveform(samples, 16000)
                engine.decode(stream)
                engine.getResult(stream).text.trim().lowercase().ifBlank { null }
            } finally {
                stream.release()
            }
        } catch (e: Throwable) {
            CrashLogger.log("ОШИБКА РАСПОЗНАВАНИЯ GigaAM", e)
            null
        }
    }
}

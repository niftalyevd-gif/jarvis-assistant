package com.user.jarvis

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.util.Log
import java.io.File
import java.io.IOException
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

class TextToSpeechManager(context: Context) {

    companion object {
        private const val TAG = "JarvisVoice"
        private const val VOICE_DIR_NAME = "denis"
        private const val PREFERRED_MODEL_FILE = "ru_RU-denis-medium.onnx"
        private const val FALLBACK_MODEL_FILE = "model.onnx"
        private const val TOKENS_FILE = "tokens.txt"
        private const val DATA_DIR = "espeak-ng-data"
    }

    private val appContext = context.applicationContext
    private val audioManager =
        appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val executor = Executors.newSingleThreadExecutor()
    private val generation = AtomicInteger(0)

    @Volatile
    private var ready = false

    @Volatile
    private var currentTrack: AudioTrack? = null

    @Volatile
    private var tts: OfflineTts? = null

    private var focusRequest: AudioFocusRequest? = null

    init {
        reload()
    }

    private fun saveTtsLog(message: String, error: Throwable? = null) {
        CrashLogger.log("TTS: $message", error)
    }

    fun reload() {
        executor.execute {
            initEngineInternal()
        }
    }

    private fun resolveModelFileName(rootItems: Set<String>): String? {
        return when {
            rootItems.contains(PREFERRED_MODEL_FILE) -> PREFERRED_MODEL_FILE
            rootItems.contains(FALLBACK_MODEL_FILE) -> FALLBACK_MODEL_FILE
            else -> rootItems.firstOrNull { it.endsWith(".onnx", ignoreCase = true) }
        }
    }

    private fun hasAssetVoiceFiles(): Boolean {
        return try {
            val rootItems = appContext.assets.list(VOICE_DIR_NAME)?.toSet() ?: emptySet()
            val dataItems = appContext.assets.list("$VOICE_DIR_NAME/$DATA_DIR") ?: emptyArray()
            resolveModelFileName(rootItems) != null &&
                rootItems.contains(TOKENS_FILE) &&
                dataItems.isNotEmpty()
        } catch (e: Exception) {
            saveTtsLog("Ошибка проверки assets/$VOICE_DIR_NAME: ${e.message}", e)
            false
        }
    }

    // espeak-ng не умеет читать данные из assets, поэтому копируем папку
    // espeak-ng-data в память телефона (один раз) и отдаём движку обычный путь.
    private fun copyAssetPath(assetPath: String, target: File) {
        val children = appContext.assets.list(assetPath)
        if (children.isNullOrEmpty()) {
            try {
                appContext.assets.open(assetPath).use { input ->
                    target.parentFile?.mkdirs()
                    target.outputStream().use { output -> input.copyTo(output) }
                }
            } catch (e: IOException) {
                // пустая папка, а не файл
                target.mkdirs()
            }
        } else {
            target.mkdirs()
            for (child in children) {
                copyAssetPath("$assetPath/$child", File(target, child))
            }
        }
    }

    private fun countFiles(dir: File): Pair<Int, Long> {
        var count = 0
        var size = 0L
        dir.walkTopDown().forEach {
            if (it.isFile) {
                count++
                size += it.length()
            }
        }
        return Pair(count, size)
    }

    // Копируем ВЕСЬ голос (модель, tokens, espeak-ng-data) в память телефона один раз
    // и дальше работаем только с обычными путями, без assets.
    private fun prepareVoiceDir(): File {
        val voiceDir = File(appContext.filesDir, "voice_denis_v2")
        val marker = File(voiceDir, ".copied")

        if (!marker.exists()) {
            saveTtsLog("Копирую весь голос из assets в память телефона")
            voiceDir.deleteRecursively()
            copyAssetPath(VOICE_DIR_NAME, voiceDir)
            marker.writeText("ok")
            saveTtsLog("Копирование голоса завершено")
        }

        val (count, size) = countFiles(File(voiceDir, DATA_DIR))
        saveTtsLog("espeak-ng-data: файлов=$count, байт=$size")

        val keyFiles = listOf(
            "phondata", "phontab", "phonindex", "intonations",
            "ru_dict", "lang/zle/ru"
        )
        val keyReport = keyFiles.joinToString(", ") { name ->
            val f = File(voiceDir, "$DATA_DIR/$name")
            "$name=" + if (f.exists()) "${f.length()}" else "НЕТ"
        }
        saveTtsLog("Ключевые файлы espeak: $keyReport")

        return voiceDir
    }

    private fun initEngineInternal() {
        try {
            ready = false
            tts?.release()
            tts = null

            val rootItems = appContext.assets.list(VOICE_DIR_NAME)?.toSet() ?: emptySet()
            val modelName = resolveModelFileName(rootItems)
            val dataItems = appContext.assets.list("$VOICE_DIR_NAME/$DATA_DIR") ?: emptyArray()

            if (modelName == null || !rootItems.contains(TOKENS_FILE) || dataItems.isEmpty()) {
                saveTtsLog("В assets/$VOICE_DIR_NAME нет нужных файлов (onnx, $TOKENS_FILE, $DATA_DIR)")
                return
            }

            saveTtsLog("Загрузка голоса из assets/$VOICE_DIR_NAME ($modelName)")

            val voiceDir = prepareVoiceDir()
            val modelFile = File(voiceDir, modelName)
            val tokensFile = File(voiceDir, TOKENS_FILE)
            val dataDirFile = File(voiceDir, DATA_DIR)
            saveTtsLog(
                "Модель: ${modelFile.absolutePath} (${modelFile.length()} байт), " +
                    "tokens: ${tokensFile.length()} байт"
            )

            val config = OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    vits = OfflineTtsVitsModelConfig(
                        model = modelFile.absolutePath,
                        tokens = tokensFile.absolutePath,
                        dataDir = dataDirFile.absolutePath
                    ),
                    numThreads = 2,
                    debug = false
                )
            )

            tts = OfflineTts(config = config)
            ready = true
            Log.i(TAG, "Голос Дениса успешно загружен из assets")
            saveTtsLog("Голос Дениса успешно загружен из assets")
        } catch (e: Throwable) {
            ready = false
            tts = null
            Log.e(TAG, "Не удалось загрузить голос Дениса", e)
            saveTtsLog("Не удалось загрузить голос Дениса: ${e.message}", e)
        }
    }

    // Достаём из системного лога ТОЛЬКО свои сообщения приложения (нативные сообщения sherpa)
    private fun dumpNativeLog(title: String, maxLines: Int) {
        try {
            val pid = android.os.Process.myPid()
            val process = Runtime.getRuntime().exec(
                arrayOf("logcat", "-d", "-t", "3000", "--pid=$pid")
            )
            val lines = process.inputStream.bufferedReader().readLines()
            val filtered = lines.filter {
                it.contains("sherpa", ignoreCase = true) ||
                    it.contains("espeak", ignoreCase = true) ||
                    it.contains("piper", ignoreCase = true)
            }.map {
                // убираем длинный путь к исходникам, чтобы журнал был короче
                it.replace("/home/runner/work/sherpa-onnx/sherpa-onnx/sherpa-onnx/csrc/", "")
                    .replace(Regex("^\\S+ \\S+\\s+\\d+\\s+\\d+ "), "")
            }.takeLast(maxLines)
            saveTtsLog(
                "Нативный лог [$title] (отобрано ${filtered.size}, всего ${lines.size}):\n" +
                    filtered.joinToString("\n")
            )
        } catch (e: Throwable) {
            saveTtsLog("Не удалось прочитать нативный лог: ${e.message}", e)
        }
    }

    private fun requestAudioFocus() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val attributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()

                val request = AudioFocusRequest.Builder(
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
                )
                    .setAudioAttributes(attributes)
                    .setAcceptsDelayedFocusGain(false)
                    .build()

                focusRequest = request
                audioManager.requestAudioFocus(request)
            } else {
                @Suppress("DEPRECATION")
                audioManager.requestAudioFocus(
                    null,
                    AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "Ошибка получения аудиофокуса", e)
            saveTtsLog("Ошибка получения аудиофокуса: ${e.message}", e)
        }
    }

    private fun abandonAudioFocus() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                focusRequest?.let {
                    audioManager.abandonAudioFocusRequest(it)
                }
                focusRequest = null
            } else {
                @Suppress("DEPRECATION")
                audioManager.abandonAudioFocus(null)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Ошибка освобождения аудиофокуса", e)
        }
    }

    private fun prepare(text: String): String {
        var result = text
            .replace("\n", " ")
            .replace("...", " ")
            .replace("…", " ")
            .replace(Regex("[*#_~`]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()

        if (result.isNotEmpty() &&
            !result.endsWith(".") &&
            !result.endsWith("?") &&
            !result.endsWith("!")
        ) {
            result += "."
        }

        return result
    }

    private fun splitText(text: String): List<String> {
        val maxLength = 220

        if (text.length <= maxLength) {
            return listOf(text)
        }

        val sentences = text.split(Regex("(?<=[.?!])\\s+"))
        val result = mutableListOf<String>()
        val current = StringBuilder()

        for (sentence in sentences) {
            if (current.isNotEmpty() &&
                current.length + sentence.length + 1 > maxLength
            ) {
                result.add(current.toString())
                current.clear()
            }

            if (current.isNotEmpty()) {
                current.append(' ')
            }

            current.append(sentence)
        }

        if (current.isNotEmpty()) {
            result.add(current.toString())
        }

        return result
    }

    fun speak(text: String, languageTag: String = "ru-RU") {
        val prepared = prepare(text)

        if (prepared.isBlank()) {
            Log.w(TAG, "Пустой текст для озвучки")
            saveTtsLog("Пустой текст для озвучки")
            return
        }

        stop()
        val currentGeneration = generation.get()
        saveTtsLog("speak() вызван (gen=$currentGeneration): $prepared")

        executor.execute {
            try {
                if (currentGeneration != generation.get()) {
                    saveTtsLog("Отмена озвучки: устарел generation")
                    return@execute
                }

                val engine = tts
                if (!ready || engine == null) {
                    Log.e(TAG, "Голос ещё не готов или не загрузился")
                    saveTtsLog("Голос ещё не готов или не загрузился (ready=$ready, engineNull=${engine == null})")
                    return@execute
                }

                requestAudioFocus()

                for (chunk in splitText(prepared)) {
                    if (currentGeneration != generation.get()) {
                        saveTtsLog("Прерван цикл чанков по generation")
                        break
                    }

                    Log.i(TAG, "Генерирую речь: $chunk")
                    saveTtsLog("Генерация речи: $chunk")

                    val audio = engine.generate(
                        text = chunk,
                        sid = 0,
                        speed = 1.0f
                    )

                    if (currentGeneration != generation.get()) {
                        saveTtsLog("Прерван после generate по generation")
                        break
                    }

                    if (audio.samples.isEmpty()) {
                        Log.e(TAG, "Sherpa вернул пустой аудиомассив")
                        saveTtsLog("Sherpa вернул пустой аудиомассив")
                        dumpNativeLog("при озвучке", 8)
                        continue
                    }

                    if (audio.sampleRate <= 0) {
                        Log.e(TAG, "Некорректная частота: ${audio.sampleRate}")
                        saveTtsLog("Некорректная частота: ${audio.sampleRate}")
                        continue
                    }

                    saveTtsLog("Синтезировано сэмплов=${audio.samples.size}, rate=${audio.sampleRate}")
                    playSamples(
                        samples = audio.samples,
                        sampleRate = audio.sampleRate,
                        token = currentGeneration
                    )
                }
            } catch (e: Throwable) {
                Log.e(TAG, "Ошибка генерации или воспроизведения речи", e)
                saveTtsLog("Ошибка генерации или воспроизведения речи: ${e.message}", e)
            } finally {
                if (currentGeneration == generation.get()) {
                    abandonAudioFocus()
                }
            }
        }
    }

    private fun playSamples(
        samples: FloatArray,
        sampleRate: Int,
        token: Int
    ) {
        var track: AudioTrack? = null

        try {
            if (token != generation.get()) {
                return
            }

            val attributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()

            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                .setSampleRate(sampleRate)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build()

            val minBuffer = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_FLOAT
            )
            val bufferSize = maxOf(minBuffer, samples.size * 4)

            track = AudioTrack.Builder()
                .setAudioAttributes(attributes)
                .setAudioFormat(format)
                .setBufferSizeInBytes(bufferSize)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()

            // В режиме MODE_STATIC состояние 2 (NO_STATIC_DATA) нормально до записи данных.
            // Ошибка только если состояние 0 (UNINITIALIZED).
            if (track.state == AudioTrack.STATE_UNINITIALIZED) {
                Log.e(TAG, "AudioTrack не инициализирован")
                saveTtsLog("AudioTrack не инициализирован (state=${track.state})")
                return
            }

            currentTrack = track

            if (token != generation.get()) {
                return
            }

            val written = track.write(
                samples,
                0,
                samples.size,
                AudioTrack.WRITE_BLOCKING
            )

            if (written < 0) {
                Log.e(TAG, "Ошибка записи AudioTrack: $written")
                saveTtsLog("Ошибка записи AudioTrack: $written")
                return
            }

            if (written != samples.size) {
                Log.e(TAG, "Записано $written из ${samples.size} samples")
                saveTtsLog("Записано $written из ${samples.size} samples")
                return
            }

            track.play()
            saveTtsLog("AudioTrack запущен")

            val durationMs = samples.size * 1000L / sampleRate
            val timeoutMs = durationMs + 2000L
            val startTime = System.currentTimeMillis()

            while (token == generation.get()) {
                val playedFrames = track.playbackHeadPosition
                if (playedFrames >= samples.size) {
                    break
                }

                if (System.currentTimeMillis() - startTime > timeoutMs) {
                    Log.e(TAG, "Таймаут воспроизведения AudioTrack")
                    saveTtsLog("Таймаут воспроизведения AudioTrack")
                    break
                }

                Thread.sleep(20)
            }

            Log.i(TAG, "Воспроизведение завершено")
            saveTtsLog("Воспроизведение завершено")
        } catch (e: Throwable) {
            Log.e(TAG, "Ошибка AudioTrack", e)
            saveTtsLog("Ошибка AudioTrack: ${e.message}", e)
        } finally {
            try {
                track?.let {
                    if (it.playState == AudioTrack.PLAYSTATE_PLAYING) {
                        it.stop()
                    }
                    it.release()
                }
            } catch (e: Exception) {
                Log.e(TAG, "Ошибка освобождения AudioTrack", e)
            }

            if (currentTrack === track) {
                currentTrack = null
            }
        }
    }

    fun stop() {
        generation.incrementAndGet()

        try {
            currentTrack?.let {
                it.pause()
                it.flush()
                it.stop()
                it.release()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Ошибка остановки звука", e)
        }

        currentTrack = null
        abandonAudioFocus()
    }

    fun shutdown() {
        stop()
        executor.shutdownNow()

        try {
            tts?.release()
        } catch (e: Exception) {
            Log.e(TAG, "Ошибка освобождения Sherpa", e)
        }

        tts = null
        ready = false
    }
}

package com.user.jarvis

import android.content.Context
import android.net.Uri
import android.os.Environment
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

/**
 * Находит файл модели Gemma и управляет загрузкой/распаковкой голоса Дениса из GitHub Releases.
 */
object ModelFileManager {

    private const val MODEL_FILE_NAME = "model.task"
    private val APP_EXTENSIONS = listOf("task", "bin", "litertlm")
    private val SHARED_EXTENSIONS = listOf("task", "litertlm")
    private const val MIN_SIZE_BYTES = 50L * 1024 * 1024

    private const val DENIS_DIR_NAME = "denis"
    private const val DENIS_MODEL_FILE = "ru_RU-denis-medium.onnx"
    private const val DENIS_TOKENS_FILE = "tokens.txt"
    private const val DENIS_DATA_DIR = "espeak-ng-data"

    // Замени на прямую ссылку на .zip файл в твоём GitHub Release
    private const val https://github.com/niftalyevd-gif/jarvis-assistant/releases/download/V1.0-voice/vits-piper-ru_RU-denis-medium.tar.bz2
        "https://github.com/OWNER/REPO/releases/download/TAG/denis.zip"

    private fun searchDirs(context: Context): List<File> =
        listOfNotNull(context.filesDir, context.getExternalFilesDir(null))

    private fun rank(f: File): Int {
        val n = f.name.lowercase()
        return when {
            n == MODEL_FILE_NAME -> 0
            n.startsWith("jarvis") -> 1
            n.contains("gemma") -> 2
            n.endsWith(".task") -> 3
            else -> 4
        }
    }

    private fun pickBest(files: List<File>): File? =
        files.sortedWith(compareBy<File> { rank(it) }.thenByDescending { it.length() }).firstOrNull()

    private fun findExisting(context: Context): File? {
        val found = searchDirs(context).flatMap { dir ->
            dir.listFiles()?.filter { f ->
                f.isFile && f.length() >= MIN_SIZE_BYTES &&
                    APP_EXTENSIONS.contains(f.extension.lowercase())
            } ?: emptyList()
        }
        return pickBest(found)
    }

    fun modelFile(context: Context): File =
        findExisting(context) ?: File(context.filesDir, MODEL_FILE_NAME)

    fun modelReady(context: Context): Boolean = findExisting(context) != null

    /**
     * Ищет файл модели в общих папках телефона (Download и т.д.).
     * Нужен доступ «ко всем файлам». Вызывать НЕ из главного потока.
     */
    fun findInSharedStorage(): File? {
        val root = Environment.getExternalStorageDirectory()
        val result = LinkedHashMap<String, File>()

        fun scan(dir: File, depth: Int, maxDepth: Int) {
            val list = dir.listFiles() ?: return
            for (f in list) {
                if (f.isFile) {
                    if (f.length() >= MIN_SIZE_BYTES && SHARED_EXTENSIONS.contains(f.extension.lowercase())) {
                        result[f.absolutePath] = f
                    }
                } else if (f.isDirectory && depth < maxDepth && f.name != "Android" && !f.name.startsWith(".")) {
                    scan(f, depth + 1, maxDepth)
                }
            }
        }

        scan(File(root, "Download"), 0, 4)
        scan(File(root, "Downloads"), 0, 4)
        scan(File(root, "Documents"), 0, 2)
        scan(root, 0, 1)
        return pickBest(result.values.toList())
    }

    /** Копирует найденную модель в папку приложения (через временный файл, чтобы не остался обрубок). */
    fun copyIntoApp(context: Context, source: File): Boolean {
        return try {
            val target = File(context.filesDir, MODEL_FILE_NAME)
            val tmp = File(context.filesDir, "$MODEL_FILE_NAME.tmp")
            source.inputStream().use { input ->
                tmp.outputStream().use { output -> input.copyTo(output) }
            }
            target.delete()
            tmp.renameTo(target)
        } catch (_: Exception) {
            false
        }
    }

    /** Импортирует файл модели по Uri из системного диалога выбора файла. */
    fun importModel(context: Context, sourceUri: Uri): Boolean {
        return try {
            val target = File(context.filesDir, MODEL_FILE_NAME)
            context.contentResolver.openInputStream(sourceUri)?.use { input ->
                target.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
            modelReady(context)
        } catch (_: Exception) {
            false
        }
    }

    fun denisVoiceDir(context: Context): File =
        File(context.filesDir, DENIS_DIR_NAME)

    fun isDenisVoiceReady(context: Context): Boolean {
        val dir = denisVoiceDir(context)
        val model = File(dir, DENIS_MODEL_FILE)
        val tokens = File(dir, DENIS_TOKENS_FILE)
        val dataDir = File(dir, DENIS_DATA_DIR)
        return model.exists() && model.length() > 0 &&
            tokens.exists() && tokens.length() > 0 &&
            dataDir.exists() && dataDir.isDirectory
    }

    /**
     * Скачивает архив голоса Дениса из GitHub Releases и распаковывает в filesDir/denis.
     * Вызывать НЕ из главного потока (например, внутри Dispatchers.IO).
     */
    fun downloadAndInstallDenisVoice(context: Context): Boolean {
        val targetDir = denisVoiceDir(context)
        val zipFile = File(context.cacheDir, "denis_release.zip")
        val tempExtractDir = File(context.cacheDir, "denis_extract_tmp")

        return try {
            val client = OkHttpClient.Builder()
                .followRedirects(true)
                .followSslRedirects(true)
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(120, TimeUnit.SECONDS)
                .build()

            val request = Request.Builder()
                .url(DENIS_RELEASE_URL)
                .header("User-Agent", "JarvisApp")
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return false
                val body = response.body ?: return false
                zipFile.outputStream().use { out ->
                    body.byteStream().copyTo(out)
                }
            }

            if (!zipFile.exists() || zipFile.length() == 0L) return false

            tempExtractDir.deleteRecursively()
            tempExtractDir.mkdirs()

            ZipInputStream(BufferedInputStream(zipFile.inputStream())).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    val outFile = File(tempExtractDir, entry.name)
                    if (!outFile.canonicalPath.startsWith(tempExtractDir.canonicalPath + File.separator)) {
                        throw SecurityException("Некорректный путь в архиве: ${entry.name}")
                    }
                    if (entry.isDirectory) {
                        outFile.mkdirs()
                    } else {
                        outFile.parentFile?.mkdirs()
                        outFile.outputStream().use { fos -> zis.copyTo(fos) }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }

            val rootChildren = tempExtractDir.listFiles()?.filter { it.name != "__MACOSX" } ?: emptyList()
            val sourceRoot = if (
                rootChildren.size == 1 &&
                rootChildren[0].isDirectory &&
                !File(tempExtractDir, DENIS_MODEL_FILE).exists()
            ) {
                rootChildren[0]
            } else {
                tempExtractDir
            }

            targetDir.deleteRecursively()
            targetDir.mkdirs()
            sourceRoot.copyRecursively(targetDir, overwrite = true)

            val ok = isDenisVoiceReady(context)
            if (ok) {
                JarvisCore.reloadVoice()
            }
            ok
        } catch (_: Exception) {
            false
        } finally {
            zipFile.delete()
            tempExtractDir.deleteRecursively()
        }
    }
}

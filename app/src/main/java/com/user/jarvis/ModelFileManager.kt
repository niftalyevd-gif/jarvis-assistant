package com.user.jarvis

import android.content.Context
import android.net.Uri
import android.os.Environment
import java.io.File

object ModelFileManager {

    private const val MODEL_FILE_NAME = "model.task"
    private val APP_EXTENSIONS = listOf("task", "bin", "litertlm")
    private val SHARED_EXTENSIONS = listOf("task", "litertlm")
    private const val MIN_SIZE_BYTES = 50L * 1024 * 1024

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
}

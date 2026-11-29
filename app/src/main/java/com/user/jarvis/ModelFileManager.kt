package com.user.jarvis

import android.content.Context
import android.net.Uri
import java.io.File

/**
 * Находит файл модели Gemma в папке приложения (внутренней и в Android/data/com.user.jarvis/files),
 * а также умеет копировать модель, выбранную через системный выбор файла.
 * Подходит любое имя: model.task, jarvis.task, gemma*.task и т.п.
 */
object ModelFileManager {

    private const val MODEL_FILE_NAME = "model.task"
    private val EXTENSIONS = listOf("task", "bin", "litertlm")
    private const val MIN_SIZE_BYTES = 50L * 1024 * 1024

    private fun searchDirs(context: Context): List<File> =
        listOfNotNull(context.filesDir, context.getExternalFilesDir(null))

    private fun findExisting(context: Context): File? {
        val found = searchDirs(context).flatMap { dir ->
            dir.listFiles()?.filter { f ->
                f.isFile && f.length() >= MIN_SIZE_BYTES &&
                    EXTENSIONS.contains(f.extension.lowercase())
            } ?: emptyList()
        }
        if (found.isEmpty()) return null

        fun rank(f: File): Int {
            val n = f.name.lowercase()
            return when {
                n == MODEL_FILE_NAME -> 0
                n.startsWith("jarvis") -> 1
                n.contains("gemma") -> 2
                n.endsWith(".task") -> 3
                else -> 4
            }
        }
        return found.sortedWith(compareBy<File> { rank(it) }.thenByDescending { it.length() }).first()
    }

    fun modelFile(context: Context): File =
        findExisting(context) ?: File(context.filesDir, MODEL_FILE_NAME)

    fun modelReady(context: Context): Boolean = findExisting(context) != null

    /** Call this with the Uri returned by the system file picker (ACTION_OPEN_DOCUMENT). */
    fun importModel(context: Context, sourceUri: Uri): Boolean {
        return try {
            val target = File(context.filesDir, MODEL_FILE_NAME)
            context.contentResolver.openInputStream(sourceUri)?.use { input ->
                target.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
            modelReady(context)
        } catch (e: Exception) {
            false
        }
    }
}

package com.user.jarvis

import android.content.Context
import android.net.Uri
import java.io.File

/**
 * Copies a model file the user picked (e.g. from their Downloads folder via
 * the system file picker) into the app's own private storage, where
 * MediaPipe can read it by plain file path — no special permissions,
 * no ADB, no computer needed.
 */
object ModelFileManager {

    private const val MODEL_FILE_NAME = "model.task"

    fun modelFile(context: Context): File = File(context.filesDir, MODEL_FILE_NAME)

    fun modelReady(context: Context): Boolean = modelFile(context).exists()

    /** Call this with the Uri returned by the system file picker (ACTION_OPEN_DOCUMENT). */
    fun importModel(context: Context, sourceUri: Uri): Boolean {
        return try {
            context.contentResolver.openInputStream(sourceUri)?.use { input ->
                modelFile(context).outputStream().use { output ->
                    input.copyTo(output)
                }
            }
            modelReady(context)
        } catch (e: Exception) {
            false
        }
    }
}

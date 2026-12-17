package com.user.jarvis

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object CrashLogger {

    private lateinit var logFile: File

    // Файл не растёт бесконечно: после 200 КБ оставляем только последние 80 КБ
    private const val MAX_BYTES = 200_000L
    private const val KEEP_CHARS = 80_000

    fun init(context: Context) {
        logFile = File(
            context.filesDir,
            "jarvis_crash.txt"
        )
    }

    @Synchronized
    fun log(message: String, error: Throwable? = null) {
        try {
            if (!::logFile.isInitialized) return

            if (logFile.exists() && logFile.length() > MAX_BYTES) {
                val old = logFile.readText()
                logFile.writeText(old.takeLast(KEEP_CHARS))
            }

            val time = SimpleDateFormat(
                "dd.MM.yyyy HH:mm:ss",
                Locale.getDefault()
            ).format(Date())

            logFile.appendText(
                "\n\n[$time]\n$message\n" +
                    (error?.stackTraceToString() ?: "")
            )
        } catch (_: Exception) {
        }
    }

    fun getLog(): String {
        return try {
            if (::logFile.isInitialized && logFile.exists()) {
                logFile.readText()
            } else {
                "Журнал пока пуст"
            }
        } catch (e: Exception) {
            "Ошибка чтения: ${e.message}"
        }
    }
}

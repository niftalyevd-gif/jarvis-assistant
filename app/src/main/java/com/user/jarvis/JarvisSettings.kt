package com.user.jarvis

import android.content.Context

/**
 * Общие настройки приложения (тот же файл «jarvis_settings», что и раньше).
 */
object JarvisSettings {

    private const val FILE = "jarvis_settings"

    val THEME_COLORS = intArrayOf(
        0xFF00E5FF.toInt(), // Циан
        0xFFFF3D3D.toInt(), // Красная
        0xFF00E676.toInt(), // Зелёная
        0xFFB388FF.toInt()  // Фиолетовая
    )

    val THEME_NAMES = arrayOf("Циан", "Красная", "Зелёная", "Фиолетовая")

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    // 0..100. 50 = пороги, которые были в коде раньше. Больше = слышит тише.
    fun sensitivity(context: Context): Int =
        prefs(context).getInt("sensitivity", 60).coerceIn(0, 100)

    fun setSensitivity(context: Context, value: Int) {
        prefs(context).edit().putInt("sensitivity", value.coerceIn(0, 100)).apply()
    }

    fun theme(context: Context): Int =
        prefs(context).getInt("theme", 0).coerceIn(0, THEME_COLORS.size - 1)

    fun setTheme(context: Context, index: Int) {
        prefs(context).edit().putInt("theme", index.coerceIn(0, THEME_COLORS.size - 1)).apply()
    }

    fun accent(context: Context): Int = THEME_COLORS[theme(context)]

    fun wakeWordEnabled(context: Context): Boolean =
        prefs(context).getBoolean("wake_word_enabled", false)

    fun setWakeWordEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("wake_word_enabled", enabled).apply()
    }
}

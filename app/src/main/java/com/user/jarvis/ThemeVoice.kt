package com.user.jarvis

import android.content.Context
import android.graphics.Color

/**
 * Смена темы и акцентного цвета голосом.
 */
object ThemeVoice {

    private val colorMap = mapOf(
        "синий" to "#00E5FF",
        "голубой" to "#00E5FF",
        "циан" to "#00E5FF",
        "зелёный" to "#00E676",
        "зеленый" to "#00E676",
        "красный" to "#FF1744",
        "оранжевый" to "#FF9100",
        "жёлтый" to "#FFEA00",
        "желтый" to "#FFEA00",
        "фиолетовый" to "#D500F9",
        "розовый" to "#FF4081",
        "белый" to "#FFFFFF",
        "бирюзовый" to "#1DE9B6",
        "лайм" to "#C6FF00"
    )

    fun tryHandle(context: Context, lower: String, rude: Boolean): String? {
        val l = lower.trim()

        if (!(l.contains("цвет") || l.contains("тему") || l.contains("тема") ||
                l.contains("акцент") || l.contains("поменяй цвет") || l.contains("смени цвет"))) {
            return null
        }

        for ((name, hex) in colorMap) {
            if (l.contains(name)) {
                try {
                    val color = Color.parseColor(hex)
                    context.getSharedPreferences("jarvis_settings", Context.MODE_PRIVATE)
                        .edit()
                        .putInt("accent_color", color)
                        .apply()
                    return if (rude) "Цвет поменял на $name." else "Акцентный цвет изменён на $name."
                } catch (_: Exception) {}
            }
        }

        return if (rude) "Не понял цвет. Скажи: синий, зелёный, красный и т.д."
        else "Не понял цвет. Попробуйте: синий, зелёный, красный, фиолетовый."
    }
}

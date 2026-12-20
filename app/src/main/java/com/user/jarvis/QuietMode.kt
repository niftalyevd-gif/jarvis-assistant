package com.user.jarvis

import android.content.Context
import android.content.SharedPreferences

/**
 * Режим «не слушай N минут / часов».
 * На это время фоновый сервис не реагирует на wake-word.
 */
object QuietMode {

    private const val PREFS = "phoenix_quiet"
    private const val KEY_UNTIL = "until"

    fun tryHandle(context: Context, lower: String, rude: Boolean): String? {
        val l = lower.trim()

        if (l.contains("не слушай") || l.contains("замолчи") || l.contains("тихо") ||
            l.contains("режим тишины") || l.contains("не реагируй") || l.contains("пауза слушания")) {

            // Выключить режим
            if (l.contains("выключи") || l.contains("отмени") || l.contains("хватит") || l.contains("закончи")) {
                clear(context)
                return if (rude) "Ладно, снова слушаю." else "Режим тишины выключен. Снова слушаю."
            }

            // «не слушай 30 минут», «замолчи на час»
            val minutes = parseMinutes(l)
            if (minutes != null && minutes > 0) {
                val until = System.currentTimeMillis() + minutes * 60_000L
                setUntil(context, until)
                val text = if (minutes >= 60) {
                    val h = minutes / 60
                    val m = minutes % 60
                    if (m == 0) "$h ч" else "$h ч $m мин"
                } else "$minutes мин"
                return if (rude) "Ок, молчу $text." else "Хорошо, не буду реагировать $text."
            }

            // По умолчанию 30 минут
            val until = System.currentTimeMillis() + 30 * 60_000L
            setUntil(context, until)
            return if (rude) "Молчу полчаса." else "Не слушаю 30 минут."
        }

        // Статус
        if (l.contains("ты слушаешь") || l.contains("режим тишины")) {
            val left = remainingMinutes(context)
            return if (left <= 0) {
                if (rude) "Слушаю." else "Сейчас слушаю, сэр."
            } else {
                if (rude) "Молчу ещё $left мин." else "Режим тишины ещё $left мин."
            }
        }

        return null
    }

    fun isQuiet(context: Context): Boolean {
        val until = getUntil(context)
        return until > System.currentTimeMillis()
    }

    fun remainingMinutes(context: Context): Int {
        val left = getUntil(context) - System.currentTimeMillis()
        return if (left <= 0) 0 else ((left + 59_999) / 60_000).toInt()
    }

    private fun parseMinutes(l: String): Int? {
        val m = Regex("(\\d+)\\s*(минут|минуты|минуту|мин|час|часа|часов)").find(l) ?: return null
        val value = m.groupValues[1].toIntOrNull() ?: return null
        val unit = m.groupValues[2]
        return when {
            unit.startsWith("час") -> value * 60
            else -> value
        }
    }

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun getUntil(context: Context): Long = prefs(context).getLong(KEY_UNTIL, 0L)

    private fun setUntil(context: Context, until: Long) {
        prefs(context).edit().putLong(KEY_UNTIL, until).apply()
    }

    fun clear(context: Context) {
        prefs(context).edit().remove(KEY_UNTIL).apply()
    }
}

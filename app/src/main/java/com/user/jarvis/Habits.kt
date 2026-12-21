package com.user.jarvis

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

object Habits {

    private const val PREFS = "atlas_habits"
    private const val KEY = "items"

    data class Habit(val id: Int, val hour: Int, val minute: Int, val text: String)

    fun tryHandle(context: Context, lower: String, rude: Boolean): String? {
        val l = lower.trim()

        if (!(l.contains("привычк") || l.contains("каждый день") || l.contains("ежедневно") ||
                l.contains("каждый вечер") || l.contains("каждый утро"))) {
            return null
        }

        if (l.contains("удали") || l.contains("очисти") || l.contains("отмени все привычк")) {
            clearAll(context)
            return if (rude) "Все привычки стёр." else "Все привычки удалены."
        }

        if (l.contains("какие") || l.contains("список") || l.contains("мои привычк")) {
            return list(context, rude)
        }

        val timeMatch = Regex("в\\s+(\\d{1,2})(?::(\\d{2}))?").find(l)
            ?: Regex("в\\s+(\\d{1,2})\\s*(утра|вечера|дня)?").find(l)

        if (timeMatch == null) {
            return if (rude) "Скажи время, например: каждый день в 9 пить воду."
            else "Укажите время, например: каждый день в 9:00 пить воду."
        }

        var hour = timeMatch.groupValues[1].toIntOrNull() ?: return null
        val minute = timeMatch.groupValues.getOrNull(2)?.toIntOrNull() ?: 0

        when {
            l.contains("вечера") || l.contains("вечером") -> if (hour in 1..11) hour += 12
            l.contains("утра") || l.contains("утром") -> {}
            l.contains("дня") && hour in 1..6 -> hour += 12
        }

        if (hour !in 0..23 || minute !in 0..59) return null

        val text = l
            .replace(Regex("(?i)(каждый день|ежедневно|каждый вечер|каждое утро|привычка|напоминай|напомни|чтобы|мне)"), "")
            .replace(Regex("в\\s+\\d{1,2}(?::\\d{2})?\\s*(утра|вечера|дня)?"), "")
            .trim()
            .ifBlank { "привычка" }

        val habit = Habit(newId(), hour, minute, text.take(60))
        add(context, habit)
        scheduleNext(context, habit)

        return if (rude) "Привычка «${habit.text}» каждый день в ${fmt(hour, minute)}."
        else "Добавил привычку «${habit.text}» на ${fmt(hour, minute)} каждый день."
    }

    private fun fmt(h: Int, m: Int) = "%02d:%02d".format(h, m)

    private fun newId() = (System.nanoTime() % 1_000_000_000L).toInt().let { if (it < 0) -it else it }

    private fun load(context: Context): MutableList<Habit> {
        val sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = sp.getString(KEY, null) ?: return mutableListOf()
        val out = mutableListOf<Habit>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(Habit(o.optInt("id"), o.optInt("h"), o.optInt("m"), o.optString("t")))
            }
        } catch (_: Exception) {}
        return out
    }

    private fun save(context: Context, items: List<Habit>) {
        val arr = JSONArray()
        for (h in items) arr.put(JSONObject().put("id", h.id).put("h", h.hour).put("m", h.minute).put("t", h.text))
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, arr.toString()).apply()
    }

    private fun add(context: Context, habit: Habit) {
        val items = load(context)
        items.add(habit)
        save(context, items)
    }

    fun clearAll(context: Context) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        for (h in load(context)) {
            try {
                val pi = pending(context, h, PendingIntent.FLAG_NO_CREATE)
                if (pi != null) {
                    am.cancel(pi)
                    pi.cancel()
                }
            } catch (_: Exception) {}
        }
        save(context, emptyList())
    }

    private fun list(context: Context, rude: Boolean): String {
        val items = load(context)
        if (items.isEmpty()) return if (rude) "Привычек нет." else "Привычек пока нет."
        val text = items.take(5).joinToString("; ") { "${fmt(it.hour, it.minute)} — ${it.text}" }
        return "Привычки: $text."
    }

    private fun pending(context: Context, h: Habit, flags: Int): PendingIntent? {
        val intent = Intent(context, HabitReceiver::class.java)
            .setAction("com.user.jarvis.HABIT_FIRE")
            .putExtra("id", h.id)
            .putExtra("text", h.text)
        return PendingIntent.getBroadcast(context, h.id, intent, flags or PendingIntent.FLAG_IMMUTABLE)
    }

    fun scheduleNext(context: Context, h: Habit) {
        try {
            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val cal = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, h.hour)
                set(Calendar.MINUTE, h.minute)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
                if (timeInMillis <= System.currentTimeMillis()) add(Calendar.DAY_OF_MONTH, 1)
            }
            val pi = pending(context, h, PendingIntent.FLAG_UPDATE_CURRENT) ?: return
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cal.timeInMillis, pi)
        } catch (e: Exception) {
            CrashLogger.log("ОШИБКА ПРИВЫЧКИ", e)
        }
    }

    fun rescheduleAll(context: Context) {
        for (h in load(context)) scheduleNext(context, h)
    }
}

class HabitReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != "com.user.jarvis.HABIT_FIRE") return
        val text = intent.getStringExtra("text") ?: "привычка"

        try {
            JarvisCore.speakQuick("Привычка: $text")
        } catch (_: Exception) {}

        try {
            Habits.rescheduleAll(context)
        } catch (_: Exception) {}
    }
}

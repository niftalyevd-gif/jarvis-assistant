package com.user.jarvis

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Секундомер + несколько именованных таймеров (в т.ч. для готовки).
 * Таймеры срабатывают через AlarmManager + уведомление + голос (если Феникс запущен).
 */
object TimerManager {

    const val ACTION_TIMER_FIRE = "com.user.jarvis.TIMER_FIRE"
    private const val PREFS = "phoenix_timers"
    private const val KEY = "active"

    // Секундомер (в памяти)
    private var stopwatchStart: Long = 0L
    private var stopwatchRunning = false
    private var stopwatchAccumulated = 0L

    data class TimerItem(
        val id: Int,
        val name: String,
        val durationMs: Long,
        val fireAt: Long
    )

    fun tryHandle(context: Context, lower: String, rude: Boolean): String? {
        val l = lower.trim()

        // ----- Секундомер -----
        if (l.contains("секундомер") || l.contains("секндомер")) {
            when {
                l.contains("старт") || l.contains("запусти") || l.contains("включи") || l.contains("начать") -> {
                    startStopwatch()
                    return if (rude) "Секундомер пошёл." else "Секундомер запущен."
                }
                l.contains("стоп") || l.contains("останови") || l.contains("пауза") -> {
                    val elapsed = stopStopwatch()
                    return if (rude) "Остановил. Прошло ${formatMs(elapsed)}." else "Секундомер остановлен. Прошло ${formatMs(elapsed)}."
                }
                l.contains("сброс") || l.contains("обнул") || l.contains("заново") -> {
                    resetStopwatch()
                    return if (rude) "Обнулил." else "Секундомер сброшен."
                }
                l.contains("сколько") || l.contains("время") || l.contains("статус") -> {
                    val elapsed = currentStopwatch()
                    return if (rude) "Сейчас ${formatMs(elapsed)}." else "На секундомере ${formatMs(elapsed)}."
                }
                else -> {
                    // просто «секундомер» — показать статус
                    val elapsed = currentStopwatch()
                    val state = if (stopwatchRunning) "идёт" else "остановлен"
                    return "Секундомер $state. Время: ${formatMs(elapsed)}."
                }
            }
        }

        // ----- Таймеры -----
        if (l.contains("таймер") || l.contains("поставь таймер") || l.contains("засеки") ||
            l.contains("через") && (l.contains("минут") || l.contains("секунд") || l.contains("час"))) {

            // Отмена всех
            if (l.contains("отмени") || l.contains("удали") || l.contains("стоп все") || l.contains("очисти таймер")) {
                cancelAll(context)
                return if (rude) "Все таймеры снял." else "Все таймеры отменены."
            }

            // Список
            if (l.contains("какие") || l.contains("список") || l.contains("мои таймер")) {
                return listTimers(context, rude)
            }

            // Попытка распарсить «таймер на 10 минут» / «засеки 5 минут на пасту»
            val parsed = parseTimer(l) ?: return null
            val item = TimerItem(newId(), parsed.name, parsed.ms, System.currentTimeMillis() + parsed.ms)
            addAndSchedule(context, item)
            return if (rude) {
                "Поставил «${item.name}» на ${formatMs(item.durationMs)}."
            } else {
                "Таймер «${item.name}» на ${formatMs(item.durationMs)} запущен."
            }
        }

        return null
    }

    // ---------- Секундомер ----------

    private fun startStopwatch() {
        if (!stopwatchRunning) {
            stopwatchStart = SystemClock.elapsedRealtime()
            stopwatchRunning = true
        }
    }

    private fun stopStopwatch(): Long {
        if (stopwatchRunning) {
            stopwatchAccumulated += SystemClock.elapsedRealtime() - stopwatchStart
            stopwatchRunning = false
        }
        return stopwatchAccumulated
    }

    private fun resetStopwatch() {
        stopwatchRunning = false
        stopwatchAccumulated = 0L
        stopwatchStart = 0L
    }

    private fun currentStopwatch(): Long {
        return if (stopwatchRunning) {
            stopwatchAccumulated + (SystemClock.elapsedRealtime() - stopwatchStart)
        } else stopwatchAccumulated
    }

    // ---------- Таймеры ----------

    private data class ParsedTimer(val name: String, val ms: Long)

    private fun parseTimer(l: String): ParsedTimer? {
        // Ищем число + единицу
        val numMatch = Regex("(\\d+)\\s*(секунд|секунды|секунду|минут|минуты|минуту|час|часа|часов)").find(l)
            ?: return null

        val value = numMatch.groupValues[1].toLongOrNull() ?: return null
        val unit = numMatch.groupValues[2]
        val ms = when {
            unit.startsWith("секунд") -> value * 1000L
            unit.startsWith("минут") -> value * 60_000L
            unit.startsWith("час") -> value * 3_600_000L
            else -> return null
        }
        if (ms < 1000L || ms > 24 * 3_600_000L) return null

        // Имя: всё после "на" или просто "таймер"
        var name = "таймер"
        val onMatch = Regex("на\\s+([а-яёa-z0-9\\s]{2,30})").find(l)
        if (onMatch != null) {
            name = onMatch.groupValues[1].trim().take(24)
        } else if (l.contains("паста") || l.contains("макарон")) name = "паста"
        else if (l.contains("яйц")) name = "яйца"
        else if (l.contains("чай")) name = "чай"
        else if (l.contains("кофе")) name = "кофе"

        return ParsedTimer(name, ms)
    }

    private fun newId(): Int = (System.nanoTime() % 1_000_000_000L).toInt().let { if (it < 0) -it else it }

    private fun load(context: Context): MutableList<TimerItem> {
        val sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = sp.getString(KEY, null) ?: return mutableListOf()
        val out = mutableListOf<TimerItem>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(TimerItem(o.optInt("id"), o.optString("name"), o.optLong("dur"), o.optLong("at")))
            }
        } catch (_: Exception) {}
        return out
    }

    private fun save(context: Context, items: List<TimerItem>) {
        val arr = JSONArray()
        for (it in items) {
            arr.put(JSONObject().put("id", it.id).put("name", it.name).put("dur", it.durationMs).put("at", it.fireAt))
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, arr.toString()).apply()
    }

    private fun addAndSchedule(context: Context, item: TimerItem) {
        val items = load(context)
        items.add(item)
        save(context, items)
        schedule(context, item)
    }

    private fun schedule(context: Context, item: TimerItem) {
        try {
            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val intent = Intent(context, TimerReceiver::class.java)
                .setAction(ACTION_TIMER_FIRE)
                .putExtra("id", item.id)
                .putExtra("name", item.name)
            val pi = PendingIntent.getBroadcast(
                context, item.id, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, item.fireAt, pi)
        } catch (e: Throwable) {
            CrashLogger.log("ОШИБКА ТАЙМЕРА", e)
        }
    }

    fun cancelAll(context: Context) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        for (item in load(context)) {
            try {
                val intent = Intent(context, TimerReceiver::class.java).setAction(ACTION_TIMER_FIRE)
                val pi = PendingIntent.getBroadcast(
                    context, item.id, intent,
                    PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
                )
                if (pi != null) {
                    am.cancel(pi)
                    pi.cancel()
                }
            } catch (_: Throwable) {}
        }
        save(context, emptyList())
    }

    fun remove(context: Context, id: Int) {
        save(context, load(context).filter { it.id != id })
    }

    private fun listTimers(context: Context, rude: Boolean): String {
        val now = System.currentTimeMillis()
        val items = load(context).filter { it.fireAt > now }.sortedBy { it.fireAt }
        if (items.isEmpty()) return if (rude) "Таймеров нет." else "Активных таймеров нет."
        val text = items.take(4).joinToString("; ") {
            val left = it.fireAt - now
            "«${it.name}» через ${formatMs(left)}"
        }
        return "Таймеры: $text."
    }

    fun formatMs(ms: Long): String {
        val totalSec = (ms / 1000).toInt().coerceAtLeast(0)
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        return when {
            h > 0 -> "$h ч $m мин"
            m > 0 -> "$m мин $s сек"
            else -> "$s сек"
        }
    }
}

/**
 * Приёмник срабатывания таймера.
 */
class TimerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != TimerManager.ACTION_TIMER_FIRE) return
        val id = intent.getIntExtra("id", -1)
        val name = intent.getStringExtra("name") ?: "таймер"

        TimerManager.remove(context, id)

        // Уведомление
        try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
            val channelId = "phoenix_timers"
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(
                    android.app.NotificationChannel(channelId, "Таймеры Феникса", android.app.NotificationManager.IMPORTANCE_HIGH)
                )
            }
            val notif = androidx.core.app.NotificationCompat.Builder(context, channelId)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle("Таймер «$name»")
                .setContentText("Время вышло!")
                .setPriority(androidx.core.app.NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .build()
            nm.notify(id, notif)
        } catch (_: Exception) {}

        // Голос, если Феникс запущен
        try {
            JarvisCore.speakQuick("Таймер «$name» сработал.")
        } catch (_: Exception) {}
    }
}

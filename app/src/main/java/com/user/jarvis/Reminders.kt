package com.user.jarvis

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

object Reminders {

    const val ACTION_FIRE = "com.user.jarvis.REMINDER_FIRE"
    private const val PREFS = "jarvis_reminders"
    private const val KEY = "items"

    class Item(val id: Int, val at: Long, val text: String)

    private class Parsed(val at: Long, val text: String)

    private val fillers = setOf(
        "что", "чтобы", "о", "про", "насчёт", "насчет", "и", "надо", "нужно", "мне", "пожалуйста"
    )

    fun tryHandle(context: Context, lower: String, rude: Boolean): String? {
        val l = lower.trim().replace('ё', 'е')

        if (l.contains("напоминани")) {
            val delete = Regex("(удали|очисти|отмени|сотри)").containsMatchIn(l)
            val ask = Regex("(какие|мои|покажи|прочитай|список|есть ли)").containsMatchIn(l)
            if (delete) return clearAll(context, rude)
            if (ask) return list(context, rude)
        }

        val m = Regex("^(?:поставь напоминание|напомни|напомнить)\\s*(.*)$").find(l) ?: return null
        val rest = m.groupValues[1].trim()

        val firstWord = rest.split(Regex("\\s+")).firstOrNull { it != "мне" && it != "пожалуйста" } ?: return null
        val timeStarters = setOf("через", "в", "завтра", "послезавтра", "сегодня")
        if (firstWord !in timeStarters) return null

        val parsed = parse(rest)
            ?: return if (rude) "Время не понял. Скажи: через десять минут или через 13 дней в 7 утра."
            else "Не понял время, сэр. Скажите, например: напомни через десять минут позвонить маме или через 13 дней в 7 утра про свадьбу."

        val item = Item(newId(), parsed.at, parsed.text.ifBlank { "напоминание" })
        add(context, item)
        schedule(context, item)
        return if (rude) "Ладно, напомню ${whenText(item.at)}: ${item.text}."
        else "Хорошо, напомню ${whenText(item.at)}, сэр: ${item.text}."
    }

    private fun parseClockAt(tokens: List<String>, startIdx: Int): Triple<Int, Int, Int>? {
        var j = startIdx
        val tk = tokens.getOrNull(j) ?: return null
        val hour: Int
        var minute = 0

        val clock = Regex("^(\\d{1,2})[:.](\\d{2})$").find(tk)
        if (clock != null) {
            hour = clock.groupValues[1].toInt()
            minute = clock.groupValues[2].toInt()
            j++
        } else {
            val h = RuNumbers.read(tokens, j) ?: return null
            hour = h.first
            j = h.second
            if (tokens.getOrNull(j)?.startsWith("час") == true) j++
            val nt = tokens.getOrNull(j)
            if (nt == "ноль" || nt == "нуль") {
                val u = RuNumbers.read(tokens, j + 1)
                if (u != null && u.first in 0..9) {
                    minute = u.first
                    j = u.second
                } else {
                    j += 1
                }
            } else if (nt != null && nt !in setOf("утра", "дня", "вечера", "ночи")) {
                val mm = RuNumbers.read(tokens, j)
                if (mm != null && mm.first in 0..59) {
                    minute = mm.first
                    j = mm.second
                }
            }
            if (tokens.getOrNull(j)?.startsWith("минут") == true) j++
        }

        var adjustedHour = hour
        when (tokens.getOrNull(j)) {
            "вечера" -> {
                if (adjustedHour in 1..11) adjustedHour += 12
                j++
            }
            "дня" -> {
                if (adjustedHour in 1..6) adjustedHour += 12
                j++
            }
            "ночи" -> {
                if (adjustedHour == 12) adjustedHour = 0
                j++
            }
            "утра" -> {
                if (adjustedHour == 12) adjustedHour = 0
                j++
            }
        }
        if (adjustedHour !in 0..23 || minute !in 0..59) return null
        return Triple(adjustedHour, minute, j)
    }
    private fun parse(rest: String): Parsed? {
        val tokens = rest.replace(",", " ").split(Regex("\\s+")).filter { it.isNotEmpty() }.toMutableList()
        while (tokens.isNotEmpty() && (tokens[0] == "мне" || tokens[0] == "пожалуйста")) tokens.removeAt(0)
        if (tokens.isEmpty()) return null

        val now = System.currentTimeMillis()
        var idx: Int
        val at: Long

        if (tokens[0] == "через") {
            val t = tokens.getOrNull(1) ?: return null
            val cal = Calendar.getInstance().apply { timeInMillis = now }
            var isDayStep = false
            idx = 2

            when {
                t == "полчаса" -> cal.add(Calendar.MINUTE, 30)
                t == "полтора" -> {
                    cal.add(Calendar.MINUTE, 90)
                    idx = if (tokens.getOrNull(2)?.startsWith("час") == true) 3 else 2
                }
                t.startsWith("минут") -> cal.add(Calendar.MINUTE, 1)
                t == "час" -> cal.add(Calendar.HOUR_OF_DAY, 1)
                t.startsWith("секунд") -> cal.add(Calendar.SECOND, 1)
                t == "день" || t == "сутки" -> {
                    cal.add(Calendar.DAY_OF_MONTH, 1)
                    isDayStep = true
                }
                t.startsWith("недел") -> {
                    cal.add(Calendar.DAY_OF_MONTH, 7)
                    isDayStep = true
                }
                else -> {
                    val num = RuNumbers.read(tokens, 1) ?: return null
                    val unit = tokens.getOrNull(num.second) ?: return null
                    when {
                        unit.startsWith("секунд") -> cal.add(Calendar.SECOND, num.first)
                        unit.startsWith("минут") -> cal.add(Calendar.MINUTE, num.first)
                        unit.startsWith("час") -> cal.add(Calendar.HOUR_OF_DAY, num.first)
                        unit.startsWith("дн") || unit.startsWith("ден") || unit.startsWith("сут") -> {
                            cal.add(Calendar.DAY_OF_MONTH, num.first)
                            isDayStep = true
                        }
                        unit.startsWith("недел") -> {
                            cal.add(Calendar.DAY_OF_MONTH, num.first * 7)
                            isDayStep = true
                        }
                        else -> return null
                    }
                    idx = num.second + 1
                }
            }

            if (tokens.getOrNull(idx) == "в") {
                val parsedClock = parseClockAt(tokens, idx + 1)
                if (parsedClock != null) {
                    cal.set(Calendar.HOUR_OF_DAY, parsedClock.first)
                    cal.set(Calendar.MINUTE, parsedClock.second)
                    cal.set(Calendar.SECOND, 0)
                    cal.set(Calendar.MILLISECOND, 0)
                    idx = parsedClock.third
                }
            } else if (isDayStep) {
                cal.set(Calendar.SECOND, 0)
                cal.set(Calendar.MILLISECOND, 0)
            }

            if (cal.timeInMillis <= now) return null
            at = cal.timeInMillis
        } else {
            var dayOffset = 0
            var explicitToday = false
            var j = 0
            when (tokens[0]) {
                "завтра" -> { dayOffset = 1; j = 1 }
                "послезавтра" -> { dayOffset = 2; j = 1 }
                "сегодня" -> { explicitToday = true; j = 1 }
            }
            if (tokens.getOrNull(j) != "в") return null
            val parsedClock = parseClockAt(tokens, j + 1) ?: return null

            val c = Calendar.getInstance()
            c.set(Calendar.HOUR_OF_DAY, parsedClock.first)
            c.set(Calendar.MINUTE, parsedClock.second)
            c.set(Calendar.SECOND, 0)
            c.set(Calendar.MILLISECOND, 0)
            c.add(Calendar.DAY_OF_MONTH, dayOffset)
            if (c.timeInMillis <= now && dayOffset == 0 && !explicitToday) c.add(Calendar.DAY_OF_MONTH, 1)
            at = c.timeInMillis
            idx = parsedClock.third
        }

        val textTokens = tokens.drop(idx).toMutableList()
        while (textTokens.isNotEmpty() && textTokens[0] in fillers) textTokens.removeAt(0)
        return Parsed(at, textTokens.joinToString(" "))
    }

    private fun whenText(at: Long): String {
        val now = Calendar.getInstance()
        val c = Calendar.getInstance().apply { timeInMillis = at }
        val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(at))
        val diffMin = (at - now.timeInMillis) / 60_000L
        return when {
            diffMin < 1 -> "прямо сейчас"
            diffMin < 60 -> "через $diffMin ${plural(diffMin.toInt(), "минуту", "минуты", "минут")}"
            c.get(Calendar.DAY_OF_YEAR) == now.get(Calendar.DAY_OF_YEAR) &&
                c.get(Calendar.YEAR) == now.get(Calendar.YEAR) -> "в $time"
            else -> {
                val tomorrow = Calendar.getInstance().apply { add(Calendar.DAY_OF_MONTH, 1) }
                if (c.get(Calendar.DAY_OF_YEAR) == tomorrow.get(Calendar.DAY_OF_YEAR) &&
                    c.get(Calendar.YEAR) == tomorrow.get(Calendar.YEAR)
                ) {
                    "завтра в $time"
                } else {
                    SimpleDateFormat("d MMMM 'в' HH:mm", Locale("ru")).format(Date(at))
                }
            }
        }
    }

    private fun plural(n: Int, one: String, few: String, many: String): String {
        val a = n % 100
        val b = n % 10
        return when {
            a in 11..14 -> many
            b == 1 -> one
            b in 2..4 -> few
            else -> many
        }
    }

    private fun newId(): Int = (System.nanoTime() % 1_000_000_000L).toInt().let { if (it < 0) -it else it }

    private fun load(context: Context): MutableList<Item> {
        val sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = sp.getString(KEY, null) ?: return mutableListOf()
        val out = mutableListOf<Item>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(Item(o.optInt("id"), o.optLong("at"), o.optString("text")))
            }
        } catch (_: Exception) {
        }
        return out
    }

    private fun save(context: Context, items: List<Item>) {
        val arr = JSONArray()
        for (it in items) arr.put(JSONObject().put("id", it.id).put("at", it.at).put("text", it.text))
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, arr.toString()).apply()
    }

    private fun add(context: Context, item: Item) {
        val items = load(context)
        items.add(item)
        save(context, items)
    }

    fun remove(context: Context, id: Int) {
        save(context, load(context).filter { it.id != id })
    }

    private fun firePending(context: Context, item: Item, flags: Int): PendingIntent? {
        val intent = Intent(context, ReminderReceiver::class.java)
            .setAction(ACTION_FIRE)
            .putExtra("id", item.id)
            .putExtra("text", item.text)
        return PendingIntent.getBroadcast(context, item.id, intent, flags or PendingIntent.FLAG_IMMUTABLE)
    }

    fun schedule(context: Context, item: Item) {
        try {
            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val fire = firePending(context, item, PendingIntent.FLAG_UPDATE_CURRENT) ?: return
            val show = PendingIntent.getActivity(
                context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
            )
            am.setAlarmClock(AlarmManager.AlarmClockInfo(item.at, show), fire)
        } catch (e: Throwable) {
            CrashLogger.log("ОШИБКА ПЛАНИРОВАНИЯ НАПОМИНАНИЯ", e)
        }
    }

    fun rescheduleAll(context: Context) {
        val now = System.currentTimeMillis()
        val items = load(context)
        val alive = items.filter { it.at > now }
        if (alive.size != items.size) save(context, alive)
        for (item in alive) schedule(context, item)
    }

    private fun list(context: Context, rude: Boolean): String {
        val now = System.currentTimeMillis()
        val items = load(context).filter { it.at > now }.sortedBy { it.at }
        if (items.isEmpty()) {
            return if (rude) "Напоминаний нет, живи спокойно." else "Напоминаний нет, сэр."
        }
        val shown = items.take(4).joinToString("; ") { "${whenText(it.at)}: ${it.text}" }
        val more = if (items.size > 4) " И ещё ${items.size - 4}." else ""
        return "Напоминания, сэр. $shown.$more"
    }

    private fun clearAll(context: Context, rude: Boolean): String {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        for (item in load(context)) {
            try {
                val pi = firePending(context, item, PendingIntent.FLAG_NO_CREATE)
                if (pi != null) {
                    am.cancel(pi)
                    pi.cancel()
                }
            } catch (_: Throwable) {
            }
        }
        save(context, emptyList())
        return if (rude) "Стёр все напоминания." else "Все напоминания удалены, сэр."
    }
}

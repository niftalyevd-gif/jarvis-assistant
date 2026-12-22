package com.user.jarvis

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.provider.AlarmClock
import java.util.Calendar

/**
 * Будильники голосом: несколько времён сразу («поставь будильник на 7:01, 7:02, 7:03»),
 * дни недели («на семь утра по будням») и выключение («выключи будильник», «выключи все будильники»,
 * «выключи будильник на 7:01»).
 */
object AlarmTools {

    private val handler = Handler(Looper.getMainLooper())

    fun tryHandle(context: Context, lower: String, rude: Boolean): String? {
        val l = lower.trim().replace('ё', 'е')
        val isAlarm = l.contains("будильник")
        if (!isAlarm && !l.startsWith("разбуди")) return null

        // ---- Выключение ----
        if (isAlarm && Regex("(выключи|отключи|отмени|удали|останови|убери|сбрось|вырубай|вырубить)").containsMatchIn(l)) {
            return cancel(context, l, rude)
        }

        // «через час» оставляем старому обработчику
        if (l.contains("через")) return null

        // ---- Постановка ----
        val tokens = l.replace(",", " ").split(Regex("\\s+")).filter { it.isNotEmpty() }
        val times = ArrayList<Pair<Int, Int>>()
        val connectors = setOf("на", "в", "и", "потом", "еще", "также", "ещё")
        var prevWasTime = false
        var i = 0
        while (i < tokens.size) {
            val t = tokens[i]
            val digit = Regex("^(\\d{1,2})[:.](\\d{2})$").find(t)
            if (digit != null) {
                val h = digit.groupValues[1].toInt()
                val m = digit.groupValues[2].toInt()
                if (h in 0..23 && m in 0..59) times.add(h to m)
                prevWasTime = true
                i++
                continue
            }
            if (t in connectors || prevWasTime) {
                val start = if (t in connectors) i + 1 else i
                val c = Reminders.parseClockAt(tokens, start)
                if (c != null) {
                    times.add(c.first to c.second)
                    i = c.third
                    prevWasTime = true
                    continue
                }
            }
            prevWasTime = false
            i++
        }
        if (times.isEmpty()) return null

        val days = daysOf(l)
        for ((index, hm) in times.withIndex()) {
            handler.postDelayed({
                try {
                    val intent = Intent(AlarmClock.ACTION_SET_ALARM)
                        .putExtra(AlarmClock.EXTRA_HOUR, hm.first)
                        .putExtra(AlarmClock.EXTRA_MINUTES, hm.second)
                        .putExtra(AlarmClock.EXTRA_MESSAGE, "Атлас")
                        .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    if (days.isNotEmpty()) intent.putExtra(AlarmClock.EXTRA_DAYS, ArrayList(days))
                    context.startActivity(intent)
                } catch (e: Throwable) {
                    CrashLogger.log("ОШИБКА БУДИЛЬНИКА", e)
                }
            }, index * 700L)
        }

        val labels = times.joinToString(", ") { "%02d:%02d".format(it.first, it.second) }
        val dayNote = if (days.isEmpty()) "" else when {
            l.contains("по будням") -> " по будням"
            l.contains("по выходным") -> " по выходным"
            l.contains("каждый день") -> " каждый день"
            else -> " по выбранным дням"
        }
        return if (times.size == 1) {
            if (rude) "Будильник на $labels$dayNote. Не проспи." else "Ставлю будильник на $labels$dayNote, сэр."
        } else {
            if (rude) "Ставлю ${times.size} будильника: $labels$dayNote." else "Ставлю будильники на $labels$dayNote, сэр."
        }
    }

    private fun daysOf(l: String): List<Int> {
        val d = ArrayList<Int>()
        when {
            l.contains("по будням") -> d.addAll(listOf(Calendar.MONDAY, Calendar.TUESDAY, Calendar.WEDNESDAY, Calendar.THURSDAY, Calendar.FRIDAY))
            l.contains("по выходным") -> d.addAll(listOf(Calendar.SATURDAY, Calendar.SUNDAY))
            l.contains("каждый день") -> d.addAll(1..7)
            else -> {
                if (l.contains("по понедельникам")) d.add(Calendar.MONDAY)
                if (l.contains("по вторникам")) d.add(Calendar.TUESDAY)
                if (l.contains("по средам")) d.add(Calendar.WEDNESDAY)
                if (l.contains("по четвергам")) d.add(Calendar.THURSDAY)
                if (l.contains("по пятницам")) d.add(Calendar.FRIDAY)
                if (l.contains("по субботам")) d.add(Calendar.SATURDAY)
                if (l.contains("по воскресеньям")) d.add(Calendar.SUNDAY)
            }
        }
        return d
    }

    private fun cancel(context: Context, l: String, rude: Boolean): String {
        val all = l.contains("все ") || l.endsWith("все") || l.contains("всё") || l.contains("все будильники")
        val tokens = l.replace(",", " ").split(Regex("\\s+")).filter { it.isNotEmpty() }
        var time: String? = null
        for ((i, t) in tokens.withIndex()) {
            val d = Regex("^(\\d{1,2})[:.](\\d{2})$").find(t)
            if (d != null) { time = "%d:%02d".format(d.groupValues[1].toInt(), d.groupValues[2].toInt()); break }
            if (t == "на" || t == "в") {
                val c = Reminders.parseClockAt(tokens, i + 1)
                if (c != null) { time = "%d:%02d".format(c.first, c.second); break }
            }
        }

        if (all || time != null) {
            if (!JarvisAccessibilityService.isRunning()) {
                try {
                    val i = Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(i)
                } catch (_: Exception) {
                }
                return "Чтобы выключать будильники в приложении «Часы», включите службу «Атлас» в специальных возможностях и повторите, сэр."
            }
            try {
                val show = Intent(AlarmClock.ACTION_SHOW_ALARMS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(show)
            } catch (e: Throwable) {
                return "Не получилось открыть приложение «Часы», сэр."
            }
            handler.postDelayed({
                JarvisAccessibilityService.switchOffAlarms(time) { n ->
                    JarvisCore.reportResult(n > 0)
                    JarvisCore.speakQuick(
                        if (n > 0) "Выключил будильников: $n, сэр."
                        else "Не нашёл включённых будильников или переключатели в «Часах» не поддаются нажатию, сэр."
                    )
                }
            }, 900L)
            return if (rude) "Вырубаю." else if (time != null) "Выключаю будильник на $time, сэр." else "Выключаю все будильники, сэр."
        }

        // Без уточнения: сбрасываем звонящий или ближайший
        return try {
            val i = Intent(AlarmClock.ACTION_DISMISS_ALARM)
                .putExtra(AlarmClock.EXTRA_ALARM_SEARCH_MODE, AlarmClock.ALARM_SEARCH_MODE_NEXT)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(i)
            if (rude) "Выключил." else "Выключаю ближайший будильник, сэр. Если не сработает, скажите «выключи все будильники»."
        } catch (e: Throwable) {
            CrashLogger.log("ОШИБКА ОТМЕНЫ БУДИЛЬНИКА", e)
            "Скажите «выключи все будильники», и я выключу их в «Часах», сэр."
        }
    }
}

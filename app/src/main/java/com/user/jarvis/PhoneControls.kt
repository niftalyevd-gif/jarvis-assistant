package com.user.jarvis

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.provider.Settings
import java.util.Calendar

/**
 * Быстрые голосовые команды телефона: заряд, время, дата, громкость, яркость, «Не беспокоить».
 * tryHandle возвращает текст ответа, если команда распознана, или null, если это не наша команда.
 */
object PhoneControls {

    fun tryHandle(context: Context, lower: String, rude: Boolean): String? {
        return try {
            when {
                isBattery(lower) -> battery(context, rude)
                isTimeQuestion(lower) -> timeNow(rude)
                isDateQuestion(lower) -> dateToday(rude)
                lower.contains("не беспокоить") -> doNotDisturb(context, lower, rude)
                isBrightness(lower) -> brightness(context, lower, rude)
                isVolume(lower) -> volume(context, lower, rude)
                else -> null
            }
        } catch (e: Throwable) {
            CrashLogger.log("ОШИБКА БЫСТРОЙ КОМАНДЫ ТЕЛЕФОНА", e)
            if (rude) "Не вышло, телефон упёрся." else "Не получилось выполнить команду, сэр."
        }
    }

    private fun newTask(intent: Intent): Intent {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return intent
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

    // ---------- Числа: «пятьдесят пять» и «55» ----------

    private val numberWords: Map<String, Int> = mapOf(
        "ноль" to 0, "нуль" to 0, "один" to 1, "одну" to 1, "два" to 2, "две" to 2, "три" to 3,
        "четыре" to 4, "пять" to 5, "шесть" to 6, "семь" to 7, "восемь" to 8, "девять" to 9,
        "десять" to 10, "одиннадцать" to 11, "двенадцать" to 12, "тринадцать" to 13,
        "четырнадцать" to 14, "пятнадцать" to 15, "шестнадцать" to 16, "семнадцать" to 17,
        "восемнадцать" to 18, "девятнадцать" to 19, "двадцать" to 20, "тридцать" to 30,
        "сорок" to 40, "пятьдесят" to 50, "шестьдесят" to 60, "семьдесят" to 70,
        "восемьдесят" to 80, "девяносто" to 90, "сто" to 100
    )

    private fun parseNumber(lower: String): Int? {
        Regex("(\\d{1,3})").find(lower)?.let { return it.groupValues[1].toInt().coerceIn(0, 100) }
        if (lower.contains("половин")) return 50
        var total = 0
        var found = false
        for (t in lower.split(Regex("\\s+"))) {
            val v = numberWords[t] ?: continue
            total += v
            found = true
        }
        return if (found) total.coerceIn(0, 100) else null
    }

    // ---------- Заряд батареи ----------

    private fun isBattery(l: String): Boolean {
        if (l.contains("яркост") || l.contains("громкост")) return false
        val asks = Regex("(сколько|какой|какая|скажи|покажи|проверь|уровень|статус|узнай)").containsMatchIn(l)
        val topic = Regex("(заряд|батаре|аккумулятор|процент)").containsMatchIn(l)
        return asks && topic
    }

    private fun battery(context: Context, rude: Boolean): String {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val st = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val status = st?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        val word = plural(pct, "процент", "процента", "процентов")
        val sb = StringBuilder()
        sb.append(if (rude) "Осталось $pct $word." else "Заряд $pct $word, сэр.")
        if (charging) {
            sb.append(if (rude) " Хоть на зарядке стоит." else " Телефон заряжается.")
        } else if (pct <= 15) {
            sb.append(if (rude) " Тащи зарядку, пока не сдох." else " Пора поставить на зарядку.")
        }
        return sb.toString()
    }

    // ---------- Время и дата ----------

    private fun isTimeQuestion(l: String): Boolean {
        return Regex("(сколько (сейчас )?времени|который час|скажи время|сколько на часах|текущее время|время сейчас)")
            .containsMatchIn(l)
    }

    private fun timeNow(rude: Boolean): String {
        val c = Calendar.getInstance()
        val h = c.get(Calendar.HOUR_OF_DAY)
        val m = c.get(Calendar.MINUTE)
        val hw = plural(h, "час", "часа", "часов")
        return if (m == 0) {
            if (rude) "Ровно $h $hw." else "Сейчас ровно $h $hw, сэр."
        } else {
            val mw = plural(m, "минута", "минуты", "минут")
            if (rude) "$h $hw $m $mw." else "Сейчас $h $hw $m $mw, сэр."
        }
    }

    private fun isDateQuestion(l: String): Boolean {
        return Regex("(какое (сегодня )?число|какая (сегодня )?дата|какой (сегодня )?день|скажи дату|день недели)")
            .containsMatchIn(l)
    }

    private fun dateToday(rude: Boolean): String {
        val c = Calendar.getInstance()
        val days = arrayOf("воскресенье", "понедельник", "вторник", "среда", "четверг", "пятница", "суббота")
        val months = arrayOf(
            "января", "февраля", "марта", "апреля", "мая", "июня",
            "июля", "августа", "сентября", "октября", "ноября", "декабря"
        )
        val day = days[c.get(Calendar.DAY_OF_WEEK) - 1]
        val num = c.get(Calendar.DAY_OF_MONTH)
        val mon = months[c.get(Calendar.MONTH)]
        return if (rude) "Сегодня $day, $num $mon." else "Сегодня $day, $num $mon, сэр."
    }

    // ---------- Помощники для сценариев (возвращают false, если не хватает разрешения) ----------

    fun setVolumePercent(context: Context, pct: Int): Boolean {
        return try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            am.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(max * pct / 100f).coerceIn(0, max), 0)
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun setBrightnessPercent(context: Context, pct: Int): Boolean {
        return try {
            if (!Settings.System.canWrite(context)) return false
            val resolver = context.contentResolver
            Settings.System.putInt(
                resolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            )
            Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS, Math.round(255 * pct / 100f).coerceIn(1, 255))
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun setDnd(context: Context, on: Boolean): Boolean {
        return try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (!nm.isNotificationPolicyAccessGranted) return false
            nm.setInterruptionFilter(
                if (on) NotificationManager.INTERRUPTION_FILTER_PRIORITY else NotificationManager.INTERRUPTION_FILTER_ALL
            )
            true
        } catch (_: Throwable) {
            false
        }
    }

    // ---------- Громкость ----------

    private fun isVolume(l: String): Boolean {
        if (l.contains("микрофон")) return false
        if (l.contains("громкост")) return true
        if (l.contains("без звука")) return true
        if (Regex("(выключи|включи|верни|убери|заглуши|отключи|прибавь|убавь) звук").containsMatchIn(l)) return true
        return l.split(Regex("\\s+")).any { it in setOf("громче", "тише", "погромче", "потише") }
    }

    private fun volume(context: Context, l: String, rude: Boolean): String {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        val step = maxOf(1, Math.round(max * 0.2f))

        fun set(index: Int) {
            am.setStreamVolume(AudioManager.STREAM_MUSIC, index.coerceIn(0, max), AudioManager.FLAG_SHOW_UI)
        }

        fun pct(index: Int): Int = Math.round(index * 100f / max)

        val mute = l.contains("без звука") ||
            Regex("(выключи|убери|заглуши|отключи) звук").containsMatchIn(l)
        val unmute = Regex("(включи|верни) звук").containsMatchIn(l)
        val toMax = Regex("(максимум|максимальн|на полную|полную громкость)").containsMatchIn(l)
        val louder = Regex("(громче|погромче|прибавь|увеличь|добавь|повысь)").containsMatchIn(l)
        val quieter = Regex("(тише|потише|убавь|уменьши|понизь|снизь)").containsMatchIn(l)
        val number = parseNumber(l)

        return when {
            mute -> {
                set(0)
                if (rude) "Заткнул." else "Звук выключен, сэр."
            }
            unmute -> {
                set(max / 2)
                if (rude) "Звук вернул." else "Звук включён, сэр."
            }
            toMax -> {
                set(max)
                if (rude) "На полную, оглохнешь." else "Громкость на максимум, сэр."
            }
            number != null -> {
                set(Math.round(max * number / 100f))
                val p = pct(am.getStreamVolume(AudioManager.STREAM_MUSIC))
                if (rude) "Поставил $p." else "Громкость $p ${plural(p, "процент", "процента", "процентов")}, сэр."
            }
            louder -> {
                set(cur + step)
                if (rude) "Громче." else "Прибавил громкость, сэр."
            }
            quieter -> {
                set(cur - step)
                if (rude) "Тише." else "Убавил громкость, сэр."
            }
            else -> {
                val p = pct(cur)
                "Громкость сейчас $p ${plural(p, "процент", "процента", "процентов")}."
            }
        }
    }

    // ---------- Яркость ----------

    private fun isBrightness(l: String): Boolean {
        if (l.contains("яркост")) return true
        return l.trim() in setOf(
            "ярче", "сделай ярче", "поярче", "сделай поярче",
            "темнее", "сделай темнее", "потемнее", "сделай потемнее"
        )
    }

    private fun brightness(context: Context, l: String, rude: Boolean): String {
        if (!Settings.System.canWrite(context)) {
            try {
                context.startActivity(
                    newTask(
                        Intent(
                            Settings.ACTION_MANAGE_WRITE_SETTINGS,
                            Uri.parse("package:${context.packageName}")
                        )
                    )
                )
            } catch (e: Exception) {
                CrashLogger.log("ОШИБКА ОТКРЫТИЯ РАЗРЕШЕНИЯ ЯРКОСТИ", e)
            }
            return "Разрешите Джарвису изменять системные настройки и повторите команду, сэр."
        }

        val resolver = context.contentResolver
        val cur = Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS, 128)
        val number = parseNumber(l)
        val darker = Regex("(темнее|потемнее|убавь|уменьши|понизь|снизь|приглуши)").containsMatchIn(l)
        val brighter = Regex("(ярче|поярче|прибавь|увеличь|добавь|повысь)").containsMatchIn(l)
        val toMax = Regex("(максимум|максимальн|на полную)").containsMatchIn(l)
        val toMin = Regex("(минимум|минимальн)").containsMatchIn(l)

        val target = when {
            toMax -> 255
            toMin -> 5
            number != null -> Math.round(255 * number / 100f)
            darker -> cur - 50
            brighter -> cur + 50
            else -> {
                val p = Math.round(cur * 100f / 255f)
                return "Яркость сейчас $p ${plural(p, "процент", "процента", "процентов")}."
            }
        }.coerceIn(1, 255)

        // Ручная яркость, иначе автояркость тут же вернёт своё значение
        Settings.System.putInt(
            resolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
        )
        Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS, target)

        val p = Math.round(target * 100f / 255f)
        return if (rude) "Яркость $p." else "Яркость $p ${plural(p, "процент", "процента", "процентов")}, сэр."
    }

    // ---------- «Не беспокоить» ----------

    private fun doNotDisturb(context: Context, l: String, rude: Boolean): String {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (!nm.isNotificationPolicyAccessGranted) {
            try {
                context.startActivity(newTask(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)))
            } catch (e: Exception) {
                CrashLogger.log("ОШИБКА ОТКРЫТИЯ РАЗРЕШЕНИЯ «НЕ БЕСПОКОИТЬ»", e)
            }
            return "Разрешите Джарвису доступ к режиму «Не беспокоить» и повторите команду, сэр."
        }
        val off = Regex("(выключи|отключи|убери|выруби|сними|отмени)").containsMatchIn(l)
        return if (off) {
            nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
            if (rude) "Теперь тебя можно беспокоить." else "Режим «Не беспокоить» выключен, сэр."
        } else {
            nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
            if (rude) "Тишина включена. Отдыхай." else "Режим «Не беспокоить» включён, сэр."
        }
    }
}

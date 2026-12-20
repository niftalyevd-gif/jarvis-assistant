package com.user.jarvis

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Утренняя / текущая сводка: время, батарея, погода, ближайшие напоминания.
 */
object MorningBrief {

    private val http = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()

    fun tryHandle(lower: String): Boolean {
        val l = lower.trim()
        return l.contains("утренняя сводка") || l.contains("сводка") ||
            l.contains("что сегодня") || l.contains("доброе утро") && l.contains("сводка") ||
            l.contains("расскажи сводку") || l.contains("краткая сводка") ||
            l.contains("что по плану") || l.contains("статус дня")
    }

    suspend fun build(context: Context, rude: Boolean): String = withContext(Dispatchers.IO) {
        val parts = mutableListOf<String>()

        // Время и приветствие
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val greet = when {
            hour in 5..11 -> if (rude) "Утро." else "Доброе утро."
            hour in 12..16 -> if (rude) "День." else "Добрый день."
            hour in 17..22 -> if (rude) "Вечер." else "Добрый вечер."
            else -> if (rude) "Ночь." else "Доброй ночи."
        }
        val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
        parts.add("$greet Сейчас $time.")

        // Батарея
        try {
            val ifilter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
            val battery = context.registerReceiver(null, ifilter)
            if (battery != null) {
                val level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
                val pct = if (level >= 0 && scale > 0) level * 100 / scale else -1
                val plugged = battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
                if (pct >= 0) {
                    val charge = if (plugged) " (заряжается)" else ""
                    parts.add("Заряд $pct%$charge.")
                }
            }
        } catch (_: Exception) {}

        // Погода (через уже существующую логику координат)
        try {
            val weather = fetchWeather(context)
            if (weather != null) parts.add(weather)
        } catch (_: Exception) {}

        // Ближайшие напоминания
        try {
            val reminders = nextReminders(context)
            if (reminders != null) parts.add(reminders)
        } catch (_: Exception) {}

        parts.joinToString(" ")
    }

    private fun fetchWeather(context: Context): String? {
        try {
            val lm = context.getSystemService(Context.LOCATION_SERVICE) as android.location.LocationManager
            val loc = lm.getLastKnownLocation(android.location.LocationManager.NETWORK_PROVIDER)
                ?: lm.getLastKnownLocation(android.location.LocationManager.GPS_PROVIDER)
                ?: return null

            val url = "https://api.open-meteo.com/v1/forecast?latitude=${loc.latitude}&longitude=${loc.longitude}&current_weather=true"
            val request = Request.Builder().url(url).get().build()
            http.newCall(request).execute().use { response ->
                val body = response.body?.string() ?: return null
                val json = JSONObject(body)
                val current = json.getJSONObject("current_weather")
                val temp = current.getDouble("temperature")
                val wind = current.getDouble("windspeed")
                return "На улице ${temp.toInt()}°C, ветер ${wind.toInt()} км/ч."
            }
        } catch (_: Exception) {
            return null
        }
    }

    private fun nextReminders(context: Context): String? {
        // Используем существующее хранилище Reminders через reflection-safe способ —
        // просто возвращаем null если нет публичного API списка.
        // Для простоты: если есть активные — скажем общее.
        return null // будет улучшено при интеграции с Reminders
    }
}

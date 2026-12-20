package com.user.jarvis

import android.content.Context
import android.content.Intent
import android.provider.Settings

/** Скриншот и запись экрана голосом (через службу специальных возможностей). */
object ScreenActions {

    fun tryHandle(context: Context, lower: String, rude: Boolean): String? {
        val l = lower.trim()
        val shot = l.contains("скриншот") || l.contains("снимок экрана") ||
            Regex("^(?:сделай|сними)\\s+скрин$").matches(l)
        val record = Regex("(запиши|записать|включи запись|начни запись|запись)\\s+(экран|экрана)").containsMatchIn(l)
        if (!shot && !record) return null

        if (!JarvisAccessibilityService.isRunning()) {
            try {
                val i = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(i)
            } catch (e: Exception) {
                CrashLogger.log("ОШИБКА ОТКРЫТИЯ СПЕЦ. ВОЗМОЖНОСТЕЙ", e)
            }
            return "Включите службу «Jarvis» в специальных возможностях и повторите команду, сэр."
        }

        if (shot) {
            return if (JarvisAccessibilityService.takeScreenshot()) {
                if (rude) "Щёлкнул." else "Скриншот сделан, сэр."
            } else {
                "Не получилось сделать скриншот, сэр."
            }
        }

        // Запись экрана Android голосом включить не даёт: открываем шторку, там кнопка записи
        val opened = JarvisAccessibilityService.openQuickSettings()
        return if (opened) {
            "Открыл шторку, сэр. Нажмите «Запись экрана»: запустить её голосом Android не позволяет."
        } else {
            "Не получилось открыть шторку, сэр."
        }
    }
}

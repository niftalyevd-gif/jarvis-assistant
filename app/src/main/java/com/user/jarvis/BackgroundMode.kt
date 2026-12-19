package com.user.jarvis

import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.ContextCompat

/**
 * Включение и выключение фоновой службы. Логика та же, что была в MainActivity
 * (разрешение «поверх других окон»), плюс запрос «не ограничивать батарею».
 */
object BackgroundMode {

    fun isRunning(context: Context): Boolean {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager

        @Suppress("DEPRECATION")
        for (service in manager.getRunningServices(Int.MAX_VALUE)) {
            if (JarvisListeningService::class.java.name == service.service.className) {
                return true
            }
        }
        return false
    }

    /**
     * Включает или выключает службу. Возвращает true, если служба теперь работает.
     * Если нужно разрешение, открывает его экран и возвращает false.
     */
    fun setEnabled(activity: Activity, enable: Boolean): Boolean {
        val intent = Intent(activity, JarvisListeningService::class.java)

        if (!enable) {
            JarvisListeningService.stoppedByUser = true
            activity.stopService(intent)
            return false
        }

        if (!Settings.canDrawOverlays(activity)) {
            Toast.makeText(activity, "Разрешите показ поверх других окон", Toast.LENGTH_LONG).show()
            activity.startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:${activity.packageName}")
                )
            )
            return false
        }

        val started = startQuietly(activity)

        // Один раз просим не ограничивать батарею, иначе Tecno усыпляет службу
        if (started && !isIgnoringBatteryOptimizations(activity)) {
            val prefs = activity.getSharedPreferences("jarvis_settings", Context.MODE_PRIVATE)
            if (!prefs.getBoolean("battery_asked", false)) {
                prefs.edit().putBoolean("battery_asked", true).apply()
                Toast.makeText(
                    activity,
                    "Разрешите работу без ограничений, иначе система усыпит Джарвиса",
                    Toast.LENGTH_LONG
                ).show()
                requestIgnoreBatteryOptimizations(activity)
            }
        }
        return started
    }

    /** Запуск без запросов. Не падает, если система запретила старт из фона. */
    fun startQuietly(context: Context): Boolean {
        return try {
            JarvisListeningService.stoppedByUser = false
            ContextCompat.startForegroundService(
                context,
                Intent(context, JarvisListeningService::class.java)
            )
            true
        } catch (e: Throwable) {
            CrashLogger.log("НЕ УДАЛОСЬ ЗАПУСТИТЬ ФОНОВЫЙ РЕЖИМ", e)
            false
        }
    }

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    @SuppressLint("BatteryLife")
    fun requestIgnoreBatteryOptimizations(activity: Activity) {
        try {
            activity.startActivity(
                Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:${activity.packageName}")
                )
            )
        } catch (e: Exception) {
            try {
                activity.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (_: Exception) {
            }
        }
    }
}

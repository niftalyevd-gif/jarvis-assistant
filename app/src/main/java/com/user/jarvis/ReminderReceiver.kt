package com.user.jarvis

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Принимает сигнал будильника напоминания и сигнал «телефон загрузился». */
class ReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        try {
            when (intent.action) {
                Reminders.ACTION_FIRE -> fire(context, intent)
                Intent.ACTION_BOOT_COMPLETED -> Reminders.rescheduleAll(context)
            }
        } catch (e: Throwable) {
            CrashLogger.log("ОШИБКА НАПОМИНАНИЯ", e)
        }
    }

    private fun fire(context: Context, intent: Intent) {
        val id = intent.getIntExtra("id", 0)
        val text = intent.getStringExtra("text") ?: "напоминание"
        Reminders.remove(context, id)

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channelId = "jarvis_reminders"
        nm.createNotificationChannel(
            NotificationChannel(channelId, "Напоминания Джарвиса", NotificationManager.IMPORTANCE_HIGH)
        )

        val open = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val n = android.app.Notification.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle("Напоминание от Джарвиса")
            .setContentText(text)
            .setStyle(android.app.Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try {
            nm.notify(id, n)
        } catch (_: SecurityException) {
        }

        // Если Джарвис сейчас запущен, говорим вслух
        if (JarvisCore.hasVoice()) {
            JarvisCore.speakOnly("Напоминаю, сэр: $text")
            JarvisCore.postChat("Напоминание: $text")
        }
    }
}

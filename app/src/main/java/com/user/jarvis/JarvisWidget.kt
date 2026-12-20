package com.user.jarvis

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.widget.RemoteViews

/** Виджет на главный экран: нажатие открывает Джарвиса и сразу включает прослушивание. */
class JarvisWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        for (id in appWidgetIds) {
            appWidgetManager.updateAppWidget(id, build(context))
        }
    }

    companion object {

        fun build(context: Context): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_jarvis)
            val background = try {
                BackgroundMode.isRunning(context)
            } catch (_: Throwable) {
                false
            }
            views.setTextViewText(
                R.id.widgetStatus,
                if (background) "Фоновый режим включён" else "Нажми и говори"
            )

            val intent = Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                putExtra("jarvis_listen", true)
            }
            val pi = PendingIntent.getActivity(
                context, 1, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widgetRoot, pi)
            return views
        }

        /** Обновляет все виджеты (например, когда включился или выключился фоновый режим). */
        fun refresh(context: Context) {
            val app = context.applicationContext
            Handler(Looper.getMainLooper()).postDelayed({
                try {
                    val mgr = AppWidgetManager.getInstance(app)
                    val ids = mgr.getAppWidgetIds(ComponentName(app, JarvisWidget::class.java))
                    for (id in ids) mgr.updateAppWidget(id, build(app))
                } catch (_: Throwable) {
                }
            }, 700L)
        }
    }
}

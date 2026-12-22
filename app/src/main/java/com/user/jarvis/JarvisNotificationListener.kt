package com.user.jarvis

import android.app.Notification
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationManagerCompat

/**
 * Читает входящие сообщения вслух в режиме «за рулём» и по команде
 * («прочитай сообщение», «прочитай сообщения», «озвучь уведомления»),
 * а также позволяет ответить голосом: «Атлас, ответь буду через десять минут».
 */
class JarvisNotificationListener : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
        DrivingMode.load(applicationContext)
    }

    override fun onListenerDisconnected() {
        instance = null
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        try {
            handle(sbn)
        } catch (e: Throwable) {
            CrashLogger.log("ОШИБКА ЧТЕНИЯ УВЕДОМЛЕНИЯ", e)
        }
    }

    private fun handle(sbn: StatusBarNotification) {
        val n = sbn.notification ?: return
        val pkg = sbn.packageName ?: return
        if (pkg == packageName) return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (n.flags and Notification.FLAG_ONGOING_EVENT != 0) return

        val parsed = describe(n, pkg) ?: return

        val action = n.actions?.firstOrNull { a -> a.remoteInputs?.isNotEmpty() == true }
        if (action != null) {
            lastReply = ReplyTarget(parsed.first, action, System.currentTimeMillis())
        }

        if (!DrivingMode.enabled) return
        if (!JarvisCore.hasVoice()) return

        val key = "$pkg|${parsed.first}|${parsed.second}"
        val now = System.currentTimeMillis()
        if (key == lastKey && now - lastKeyTime < 4000L) return
        lastKey = key
        lastKeyTime = now

        val who = parsed.first.ifBlank { "неизвестного" }
        val text = parsed.second.take(220)
        JarvisCore.speakOnly("Сообщение от $who: $text")
        JarvisCore.postChat("$who: $text")
    }

    private fun describe(n: Notification, pkg: String): Pair<String, String>? {
        val extras = n.extras ?: return null
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty()
        if (text.isBlank()) return null
        val isMessage = n.category == Notification.CATEGORY_MESSAGE ||
            n.category == Notification.CATEGORY_EMAIL ||
            pkg in messengers
        if (!isMessage) return null
        return title to text
    }

    class ReplyTarget(val who: String, val action: Notification.Action, val time: Long)

    companion object {
        @Volatile
        var instance: JarvisNotificationListener? = null

        @Volatile
        var lastReply: ReplyTarget? = null

        private var lastKey = ""
        private var lastKeyTime = 0L

        private val messengers = setOf(
            "com.whatsapp", "com.whatsapp.w4b", "org.telegram.messenger", "org.telegram.plus",
            "com.vkontakte.android", "com.viber.voip", "com.google.android.apps.messaging",
            "com.samsung.android.messaging", "com.android.mms", "org.thoughtcrime.securesms",
            "com.facebook.orca", "com.instagram.android"
        )

        fun isEnabled(context: Context): Boolean {
            return try {
                NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
            } catch (_: Throwable) {
                false
            }
        }

        fun openAccessSettings(context: Context) {
            try {
                val i = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(i)
            } catch (e: Throwable) {
                CrashLogger.log("ОШИБКА ОТКРЫТИЯ ДОСТУПА К УВЕДОМЛЕНИЯМ", e)
            }
        }

        fun recentMessages(): List<String> {
            val svc = instance ?: return emptyList()
            return try {
                svc.activeNotifications
                    .filter { it.packageName != svc.packageName }
                    .sortedByDescending { it.postTime }
                    .mapNotNull { sbn ->
                        val n = sbn.notification ?: return@mapNotNull null
                        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return@mapNotNull null
                        val d = svc.describe(n, sbn.packageName) ?: return@mapNotNull null
                        "${d.first.ifBlank { "кто-то" }}: ${d.second.take(120)}"
                    }
                    .take(3)
            } catch (e: Throwable) {
                CrashLogger.log("ОШИБКА СПИСКА УВЕДОМЛЕНИЙ", e)
                emptyList()
            }
        }

        fun sendReply(context: Context, text: String): String? {
            val target = lastReply ?: return null
            if (System.currentTimeMillis() - target.time > 30 * 60_000L) return null
            val inputs = target.action.remoteInputs ?: return null
            return try {
                val intent = Intent()
                val bundle = Bundle()
                for (ri in inputs) bundle.putCharSequence(ri.resultKey, text)
                RemoteInput.addResultsToIntent(inputs, intent, bundle)
                target.action.actionIntent.send(context, 0, intent)
                target.who.ifBlank { "собеседнику" }
            } catch (e: Throwable) {
                CrashLogger.log("ОШИБКА ОТВЕТА НА СООБЩЕНИЕ", e)
                null
            }
        }
    }
}

/** Команды режима «за рулём» и чтения сообщений (устойчиво к падежам и окончаниям). */
object DrivingMode {

    private const val PREFS = "jarvis_driving"

    @Volatile
    var enabled = false

    fun load(context: Context) {
        enabled = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("on", false)
    }

    fun setEnabled(context: Context, on: Boolean): String {
        if (on && !JarvisNotificationListener.isEnabled(context)) {
            JarvisNotificationListener.openAccessSettings(context)
            return "Чтобы читать сообщения, включите доступ к уведомлениям для Атласа и повторите команду, сэр."
        }
        enabled = on
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("on", on).apply()
        return if (on) {
            "Режим за рулём включён. Буду зачитывать сообщения, сэр."
        } else {
            "Режим за рулём выключен, сэр."
        }
    }

    fun isReadMessagesRequest(lower: String): Boolean {
        val l = lower.trim().replace('ё', 'е').replace(Regex("[.,!?]+$"), "")
        if (l == "что нового" || l == "есть новые сообщения" || l == "есть новое сообщение") return true
        val hasVerb = listOf("прочита", "зачита", "озвуч", "покаж", "провер").any { it in l }
        val hasTarget = listOf("сообщен", "смс", "sms", "уведомлен", "переписк", "письм").any { it in l }
        return hasVerb && hasTarget
    }

    fun tryHandle(context: Context, lower: String, rude: Boolean): String? {
        val l = lower.trim().replace('ё', 'е')
        load(context)

        val driveWord = Regex("(за рулем|вождения|автомобильн)")
        if (driveWord.containsMatchIn(l) && Regex("^(включи|запусти|активируй|поставь)").containsMatchIn(l)) {
            return setEnabled(context, true)
        }
        if ((driveWord.containsMatchIn(l) && Regex("^(выключи|отключи|останови|убери)").containsMatchIn(l)) ||
            l == "я приехал" || l == "я приехала"
        ) {
            return setEnabled(context, false)
        }

        if (isReadMessagesRequest(l)) {
            if (!JarvisNotificationListener.isEnabled(context)) {
                JarvisNotificationListener.openAccessSettings(context)
                return "Включите доступ к уведомлениям для Атласа и повторите команду, сэр."
            }
            val items = JarvisNotificationListener.recentMessages()
            return if (items.isEmpty()) {
                if (rude) "Тебе никто не писал." else "Новых сообщений нет, сэр."
            } else {
                "Сообщения, сэр. " + items.joinToString(". ")
            }
        }

        val reply = Regex("^(?:ответь|ответить|отправь ответ|напиши в ответ)\\s+(.+)$").find(l)
        if (reply != null) {
            val body = reply.groupValues[1].trim()
            if (body.startsWith("через интернет") || body.startsWith("в интернете")) return null
            if (JarvisNotificationListener.lastReply == null && !enabled) return null
            val who = JarvisNotificationListener.sendReply(context, body)
            return if (who != null) {
                if (rude) "Отправил $who: $body." else "Отправил ответ, сэр: $body."
            } else {
                "Не получилось ответить, сэр. Ответить можно на свежее сообщение из мессенджера."
            }
        }
        return null
    }
}

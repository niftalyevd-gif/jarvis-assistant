package com.user.jarvis

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Вводит текст в поле «Сообщение» и нажимает «Отправить» в WhatsApp, Telegram и ВКонтакте.
 * Работает только в этих приложениях (см. res/xml/accessibility_config.xml)
 * и только в течение нескольких секунд после голосовой команды.
 *
 * Защита от ошибок:
 * - поля поиска никогда не заполняются;
 * - «Отправить» нажимается только после того, как текст реально появился в поле сообщения;
 * - если открыто не одно из этих приложений, служба ничего не делает.
 */
class JarvisAccessibilityService : AccessibilityService() {

    class MessageTask(
        val text: String,
        val needle: String?,
        val allowTyping: Boolean,
        val appLabel: String,
        val who: String
    ) {
        val deadline: Long = System.currentTimeMillis() + 30000L
        var picked: Boolean = false
        var textReady: Boolean = !allowTyping
        var attempts: Int = 0
    }

    companion object {
        @Volatile
        private var instance: JarvisAccessibilityService? = null

        fun isRunning(): Boolean = instance != null

        fun startTask(task: MessageTask) {
            instance?.begin(task)
        }

        private val messengerPackages = setOf(
            "com.whatsapp", "com.whatsapp.w4b",
            "org.telegram.messenger", "org.telegram.messenger.web",
            "com.vkontakte.android", "com.vk.im"
        )
    }

    private val handler = Handler(Looper.getMainLooper())
    private var task: MessageTask? = null

    private val poller = object : Runnable {
        override fun run() {
            val t = task ?: return
            if (System.currentTimeMillis() > t.deadline) {
                finish(false)
                return
            }
            try {
                step(t)
            } catch (e: Throwable) {
                CrashLogger.log("ОШИБКА СЛУЖБЫ СООБЩЕНИЙ", e)
            }
            if (task != null) {
                handler.postDelayed(this, 700L)
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        CrashLogger.init(applicationContext)
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // События не нужны: служба сама опрашивает экран, пока выполняется задача
    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        task = null
        handler.removeCallbacksAndMessages(null)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun begin(newTask: MessageTask) {
        handler.post {
            task = newTask
            handler.removeCallbacks(poller)
            // даём приложению время открыться
            handler.postDelayed(poller, 1500L)
        }
    }

    private fun finish(success: Boolean) {
        val t = task ?: return
        task = null
        handler.removeCallbacks(poller)
        val msg = when {
            success -> "Отправил, сэр."
            !t.textReady && t.appLabel == "Telegram" ->
                "Чат с ${t.who} в Telegram не открылся. Проверьте, что этот номер есть в Telegram."
            !t.textReady -> "Не смог открыть чат в ${t.appLabel}, сэр."
            else -> "Текст введён, но кнопку отправки я не нашёл. Нажмите отправить сами."
        }
        JarvisCore.speakQuick(msg)
    }

    private fun step(t: MessageTask) {
        val root = rootInActiveWindow ?: return

        // Работаем только внутри мессенджеров (не в самом Джарвисе и не в других приложениях)
        val pkg = root.packageName?.toString() ?: return
        if (pkg !in messengerPackages) return

        // Выбор получателя в списке (ВКонтакте)
        val needle = t.needle
        if (needle != null && !t.picked) {
            val node = findNode(root) { n -> nodeText(n).contains(needle) }
            if (node != null && click(node)) {
                t.picked = true
            }
            return
        }

        // Ввод текста только в поле «Сообщение»
        if (t.allowTyping && !t.textReady) {
            val input = findMessageInput(root) ?: return // чат ещё не открылся, ждём

            val current = if (input.isShowingHintText) "" else input.text?.toString().orEmpty()
            val prefix = t.text.take(8)

            if (current.contains(prefix, ignoreCase = true)) {
                // текст уже на месте (WhatsApp подставляет его сам или мы его уже ввели)
                t.textReady = true
                return
            }

            if (t.attempts >= 3) {
                finish(false)
                return
            }
            t.attempts++

            input.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            val args = Bundle()
            args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, t.text)
            input.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            return // кнопка «отправить» появляется после ввода, на следующем шаге проверим текст и найдём её
        }

        // Нажатие «Отправить»
        val send = findNode(root) { n -> isSendButton(n) }
        if (send != null && click(send)) {
            finish(true)
        }
    }

    // ---------- Поиск полей ----------

    private fun collect(node: AccessibilityNodeInfo?, out: MutableList<AccessibilityNodeInfo>, depth: Int = 0) {
        if (node == null || depth > 40 || out.size > 800) return
        out.add(node)
        for (i in 0 until node.childCount) {
            collect(node.getChild(i), out, depth + 1)
        }
    }

    private fun describe(n: AccessibilityNodeInfo): String {
        val id = n.viewIdResourceName?.lowercase() ?: ""
        val desc = n.contentDescription?.toString()?.lowercase() ?: ""
        val txt = n.text?.toString()?.lowercase() ?: ""
        val hint = n.hintText?.toString()?.lowercase() ?: ""
        val cls = n.className?.toString()?.lowercase() ?: ""
        return "$id $desc $txt $hint $cls"
    }

    private fun looksLikeSearch(n: AccessibilityNodeInfo): Boolean {
        val d = describe(n)
        return d.contains("поиск") || d.contains("search") || d.contains("найти") || d.contains("искать")
    }

    private fun looksLikeMessage(n: AccessibilityNodeInfo): Boolean {
        val d = describe(n)
        return d.contains("сообщен") || d.contains("message") ||
            d.contains("/entry") || d.contains("chat_input") || d.contains("message_input")
    }

    // Поле, в которое пишется текст сообщения. Поля поиска не подходят никогда.
    private fun findMessageInput(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val all = ArrayList<AccessibilityNodeInfo>()
        collect(root, all)

        var fallback: AccessibilityNodeInfo? = null
        for (n in all) {
            if (!n.isEditable || !n.isVisibleToUser) continue
            if (looksLikeSearch(n)) continue
            if (looksLikeMessage(n)) return n
            if (fallback == null) fallback = n
        }
        return fallback
    }

    private fun nodeText(n: AccessibilityNodeInfo): String {
        val a = n.text?.toString()?.lowercase() ?: ""
        val b = n.contentDescription?.toString()?.lowercase() ?: ""
        return "$a $b"
    }

    private fun isSendButton(n: AccessibilityNodeInfo): Boolean {
        val id = n.viewIdResourceName?.lowercase() ?: ""
        val desc = n.contentDescription?.toString()?.lowercase()?.trim() ?: ""
        val txt = n.text?.toString()?.lowercase()?.trim() ?: ""
        if (id.endsWith("/send") || id.contains("send_button") || id.contains("send_btn")) return true
        if (desc == "отправить" || desc == "send" || desc == "отправить сообщение" || desc == "send message") return true
        if (txt == "отправить" || txt == "send") return true
        return false
    }

    private fun click(node: AccessibilityNodeInfo): Boolean {
        var cur: AccessibilityNodeInfo? = node
        var depth = 0
        while (cur != null && depth < 6) {
            if (cur.isClickable && cur.isEnabled) {
                return cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            cur = cur.parent
            depth++
        }
        return false
    }

    private fun findNode(
        node: AccessibilityNodeInfo?,
        depth: Int = 0,
        pred: (AccessibilityNodeInfo) -> Boolean
    ): AccessibilityNodeInfo? {
        if (node == null || depth > 40) return null
        if (pred(node)) return node
        for (i in 0 until node.childCount) {
            val r = findNode(node.getChild(i), depth + 1, pred)
            if (r != null) return r
        }
        return null
    }
}

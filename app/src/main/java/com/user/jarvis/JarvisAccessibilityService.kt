package com.user.jarvis

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Нажимает «Отправить» в WhatsApp, Telegram и ВКонтакте.
 * Работает только в этих приложениях (см. res/xml/accessibility_config.xml)
 * и только в течение нескольких секунд после голосовой команды.
 */
class JarvisAccessibilityService : AccessibilityService() {

    class MessageTask(
        val text: String,
        val needle: String?,
        val allowTyping: Boolean,
        val appLabel: String,
        val who: String
    ) {
        val deadline: Long = System.currentTimeMillis() + 25000L
        var picked: Boolean = false
        var typed: Boolean = false
    }

    companion object {
        @Volatile
        private var instance: JarvisAccessibilityService? = null

        fun isRunning(): Boolean = instance != null

        fun startTask(task: MessageTask) {
            instance?.begin(task)
        }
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
        val msg = if (success) {
            "Отправил, сэр."
        } else {
            "Не смог отправить в ${t.appLabel}. Проверьте окно и нажмите отправить сами."
        }
        JarvisCore.speakQuick(msg)
    }

    private fun step(t: MessageTask) {
        val root = rootInActiveWindow ?: return

        // Выбор получателя в списке (ВКонтакте)
        val needle = t.needle
        if (needle != null && !t.picked) {
            val node = findNode(root) { n -> nodeText(n).contains(needle) }
            if (node != null && click(node)) {
                t.picked = true
            }
            return
        }

        // Ввод текста (если приложение не подставило его само)
        if (t.allowTyping && !t.typed) {
            val edit = findNode(root) { n -> n.isEditable }
            if (edit != null) {
                val current = edit.text?.toString().orEmpty()
                if (current.isBlank() || edit.isShowingHintText) {
                    edit.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                    val args = Bundle()
                    args.putCharSequence(
                        AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                        t.text
                    )
                    edit.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                    t.typed = true
                    return // кнопка «отправить» появляется после ввода, найдём её на следующем шаге
                }
                t.typed = true
            }
        }

        // Нажатие «Отправить»
        val send = findNode(root) { n -> isSendButton(n) }
        if (send != null && click(send)) {
            finish(true)
        }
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

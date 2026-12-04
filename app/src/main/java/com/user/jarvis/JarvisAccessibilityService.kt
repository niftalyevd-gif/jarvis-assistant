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
 * - текст сообщения никогда не вводится в поле поиска;
 * - «Отправить» нажимается только после того, как нужный чат выбран и текст реально появился;
 * - если открыто не одно из этих приложений, служба ничего не делает;
 * - если что-то пошло не так, в журнал (долгое нажатие на шестерёнку) пишется, что было на экране.
 */
class JarvisAccessibilityService : AccessibilityService() {

    class MessageTask(
        val text: String,
        val needle: String?,
        val allowTyping: Boolean,
        val appLabel: String,
        val who: String,
        val names: List<String> = emptyList()
    ) {
        val deadline: Long = System.currentTimeMillis() + 30000L
        var picked: Boolean = false
        var textReady: Boolean = !allowTyping
        var attempts: Int = 0
        var pickPolls: Int = 0
        var searchTyped: Boolean = false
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

        if (!success) dumpScreen(t)

        val msg = when {
            success -> "Отправил, сэр."
            !t.picked && !t.allowTyping ->
                "Не нашёл чат ${t.who} в ${t.appLabel}, сэр. Откройте его вручную."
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

        // ВКонтакте: сначала выбираем получателя в списке диалогов
        if (!t.allowTyping && !t.picked) {
            pickChat(root, t)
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

    // ---------- Выбор чата во ВКонтакте ----------

    private fun pickChat(root: AccessibilityNodeInfo, t: MessageTask) {
        val names = if (t.names.isNotEmpty()) t.names else listOfNotNull(t.needle)
        if (names.isEmpty()) {
            finish(false)
            return
        }

        val all = ArrayList<AccessibilityNodeInfo>()
        collect(root, all)

        // 1) Ищем строку диалога с нужным именем (поля ввода и предпросмотр текста пропускаем)
        val messagePrefix = t.text.take(8).lowercase()
        var bestNode: AccessibilityNodeInfo? = null
        var bestScore = 1.0
        for (n in all) {
            if (n.isEditable) continue
            val raw = (n.text?.toString() ?: n.contentDescription?.toString() ?: "").trim()
            if (raw.isEmpty() || raw.length > 60) continue
            if (messagePrefix.length >= 4 && raw.lowercase().contains(messagePrefix)) continue
            val s = nameScore(raw, names)
            if (s < bestScore) {
                bestScore = s
                bestNode = n
            }
        }
        if (bestNode != null && bestScore <= ContactMatcher.MAX_SCORE) {
            if (click(bestNode)) {
                t.picked = true
                return
            }
        }

        // 2) Не нашли: вводим ИМЯ (не сообщение!) в строку поиска, чтобы найти нужный диалог
        t.pickPolls++
        if (t.pickPolls >= 2 && !t.searchTyped) {
            val search = all.firstOrNull { it.isEditable && it.isVisibleToUser && looksLikeSearch(it) }
                ?: all.firstOrNull { it.isEditable && it.isVisibleToUser }
            if (search != null) {
                search.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                val args = Bundle()
                args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, names[0])
                search.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                t.searchTyped = true
            }
        }
    }

    // Лучшее совпадение имени с любым словом (или двумя словами подряд) из текста строки
    private fun nameScore(raw: String, names: List<String>): Double {
        val words = raw.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return 1.0

        val parts = ArrayList<String>()
        parts.addAll(words)
        for (i in 0 until words.size - 1) {
            parts.add(words[i] + words[i + 1])
        }

        var best = 1.0
        for (p in parts) {
            for (name in names) {
                val v = ContactMatcher.nameScore(p, name)
                if (v < best) best = v
            }
        }
        return best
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

    private fun isSendButton(n: AccessibilityNodeInfo): Boolean {
        val id = n.viewIdResourceName?.lowercase() ?: ""
        val desc = n.contentDescription?.toString()?.lowercase()?.trim() ?: ""
        val txt = n.text?.toString()?.lowercase()?.trim() ?: ""
        if (id.endsWith("/send") || id.contains("send_button") || id.contains("send_btn")) return true
        if (id.contains("send") && !id.contains("sender")) return true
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

    // При неудаче записываем в журнал, что было на экране: так проще понять, что не так
    private fun dumpScreen(t: MessageTask) {
        try {
            val root = rootInActiveWindow
            if (root == null) {
                CrashLogger.log("СООБЩЕНИЕ НЕ ОТПРАВЛЕНО (${t.appLabel}, ${t.who}). Экран недоступен.")
                return
            }
            val all = ArrayList<AccessibilityNodeInfo>()
            collect(root, all)
            val sb = StringBuilder()
            sb.append("СООБЩЕНИЕ НЕ ОТПРАВЛЕНО (${t.appLabel}, ${t.who}). ")
            sb.append("Приложение: ${root.packageName}. Выбран чат: ${t.picked}, текст введён: ${t.textReady}\n")
            var count = 0
            for (n in all) {
                val txt = n.text?.toString()?.take(40) ?: ""
                val desc = n.contentDescription?.toString()?.take(40) ?: ""
                val id = n.viewIdResourceName?.substringAfter(":id/") ?: ""
                if (txt.isEmpty() && desc.isEmpty() && !n.isEditable) continue
                sb.append("- ")
                if (n.isEditable) sb.append("[поле] ")
                if (id.isNotEmpty()) sb.append("id=$id ")
                if (txt.isNotEmpty()) sb.append("текст=«$txt» ")
                if (desc.isNotEmpty()) sb.append("описание=«$desc»")
                sb.append("\n")
                count++
                if (count >= 60) break
            }
            CrashLogger.log(sb.toString())
        } catch (e: Throwable) {
            CrashLogger.log("ОШИБКА ЗАПИСИ ЭКРАНА В ЖУРНАЛ", e)
        }
    }
}

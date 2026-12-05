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
        var text: String,
        val needle: String?,
        val allowTyping: Boolean,
        val appLabel: String,
        val who: String,
        val names: List<String> = emptyList(),
        // true: чат нужно найти в списке (ВК, либо человека нет в контактах)
        val needsPick: Boolean = !allowTyping,
        // слова команды после «напиши в ватсап»: имя и текст (для определения длины имени по списку чатов)
        val tokens: List<String> = emptyList(),
        var nameWords: Int = 1,
        // пакеты приложения, с которым работаем (нужно для Telegram-модов)
        val packages: Set<String> = emptySet(),
        val relaunch: ((String) -> Boolean)? = null
    ) {
        val deadline: Long = System.currentTimeMillis() + 40000L
        val initialNameWords: Int = nameWords
        var failMessage: String? = null
        var relaunched: Boolean = false
        var pickedAt: Long = 0L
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
            t.failMessage != null -> t.failMessage!!
            !t.picked && t.needsPick ->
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
        if (pkg !in messengerPackages && pkg !in t.packages) return

        // Сначала выбираем получателя в списке чатов (ВК, и все чаты, которых нет в контактах)
        if (t.needsPick && !t.picked) {
            pickChat(root, t)
            return
        }

        // Ввод текста только в поле «Сообщение»
        if (t.allowTyping && !t.textReady) {
            val sincePick = System.currentTimeMillis() - t.pickedAt
            if (t.pickedAt > 0L && sincePick < 1200L) return // даём чату открыться

            val input = findMessageInput(root)
            if (input == null) {
                // Некоторые приложения после выбора чата показывают окно «Отправить» без поля ввода.
                // Текст в нём уже верный, только если длина имени не поменялась.
                if (t.picked && t.pickedAt > 0L && sincePick > 3000L && t.nameWords == t.initialNameWords) {
                    t.textReady = true
                }
                return // чат ещё не открылся, ждём
            }

            val current = if (input.isShowingHintText) "" else input.text?.toString().orEmpty()

            if (current.trim().equals(t.text.trim(), ignoreCase = true)) {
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

    // ---------- Выбор чата по имени ----------

    private class RowMatch(val score: Double, val words: Int)

    // Имя из строки чата. У Telegram описание строки длинное (имя, потом текст сообщения), берём начало
    private fun rowWords(raw: String): List<String> {
        val words = raw.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
        return if (raw.length > 60) words.take(5) else words
    }

    private fun matchRow(raw: String, t: MessageTask, names: List<String>): RowMatch? {
        val words = rowWords(raw)
        if (words.isEmpty()) return null

        val parts = ArrayList<String>()
        parts.addAll(words)
        for (i in 0 until words.size - 1) {
            parts.add(words[i] + words[i + 1])
        }
        var generic = 1.0
        for (p in parts) {
            for (name in names) {
                val v = ContactMatcher.nameScore(p, name)
                if (v < generic) generic = v
            }
        }

        // Определяем, сколько слов команды составляют имя: «рус даулетов» или просто «рус»
        if (t.tokens.isNotEmpty()) {
            var bestN = 0
            var firstScore = 1.0
            for (n in 1..minOf(3, t.tokens.size, words.size)) {
                val spoken = t.tokens.take(n).joinToString("")
                val shown = words.take(n).joinToString("")
                val v = ContactMatcher.nameScore(spoken, shown)
                if (n == 1) firstScore = v
                if (v <= ContactMatcher.MAX_SCORE) {
                    bestN = n
                } else if (n == 1) {
                    break
                }
            }
            if (bestN >= 1) return RowMatch(firstScore, bestN)
        }
        return if (generic < 1.0) RowMatch(generic, t.nameWords) else null
    }

    private fun pickChat(root: AccessibilityNodeInfo, t: MessageTask) {
        val names = if (t.names.isNotEmpty()) t.names else listOfNotNull(t.needle)
        if (names.isEmpty()) {
            finish(false)
            return
        }

        val all = ArrayList<AccessibilityNodeInfo>()
        collect(root, all)

        // 1) Ищем строку чата с нужным именем (поля ввода и предпросмотр текста пропускаем)
        val messagePrefix = t.text.take(8).lowercase()
        var bestNode: AccessibilityNodeInfo? = null
        var bestScore = 1.0
        var bestWords = t.nameWords
        for (n in all) {
            if (n.isEditable) continue
            val raw = (n.text?.toString() ?: n.contentDescription?.toString() ?: "").trim()
            if (raw.isEmpty() || raw.length > 400) continue
            if (messagePrefix.length >= 4 && raw.length <= 60 && raw.lowercase().contains(messagePrefix)) continue
            val m = matchRow(raw, t, names) ?: continue
            if (m.score < bestScore || (m.score == bestScore && m.words > bestWords)) {
                bestScore = m.score
                bestNode = n
                bestWords = m.words
            }
        }
        if (bestNode != null && bestScore <= ContactMatcher.MAX_SCORE) {
            // Имя оказалось длиннее или короче, чем мы думали: исправляем текст сообщения
            if (t.tokens.isNotEmpty() && bestWords != t.nameWords) {
                val newText = MessageActions.buildMessage(t.tokens, bestWords)
                if (newText.isEmpty()) {
                    t.failMessage = "Что написать, сэр?"
                    finish(false)
                    return
                }
                if (t.allowTyping) {
                    // поле сообщения мы всё равно перезапишем
                    t.text = newText
                    t.nameWords = bestWords
                } else {
                    // текст уже лежит в окне «Поделиться»: открываем его заново с правильным текстом
                    val again = t.relaunch
                    if (again != null && !t.relaunched && again.invoke(newText)) {
                        t.text = newText
                        t.nameWords = bestWords
                        t.relaunched = true
                        t.pickPolls = 0
                        t.searchTyped = false
                        return
                    }
                    t.text = newText
                    t.nameWords = bestWords
                }
            }
            if (click(bestNode)) {
                t.picked = true
                t.pickedAt = System.currentTimeMillis()
                return
            }
        }

        // 2) Не нашли: вводим ИМЯ (не сообщение!) в строку поиска, чтобы найти нужный чат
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
            } else {
                // Поле поиска закрыто за значком лупы: нажимаем на него
                val loupe = all.firstOrNull { !it.isEditable && it.isVisibleToUser && looksLikeSearch(it) }
                if (loupe != null) click(loupe)
            }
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

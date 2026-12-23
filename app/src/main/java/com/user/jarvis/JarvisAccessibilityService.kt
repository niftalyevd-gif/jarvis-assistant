package com.user.jarvis

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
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

        /** Нажимает по очереди элементы, чья подпись содержит любое слово шага. */
        fun clickSequence(steps: List<List<String>>, onDone: (Boolean) -> Unit) {
            val svc = instance
            if (svc == null) {
                onDone(false)
                return
            }
            svc.beginSeq(steps, onDone)
        }

        /** Выключает будильники в приложении «Часы»: все или только с нужным временем. Возвращает, сколько выключено (-1: службы нет). */
        fun switchOffAlarms(timeText: String?, onDone: (Int) -> Unit) {
            val svc = instance
            if (svc == null) {
                onDone(-1)
                return
            }
            svc.beginAlarmOff(timeText, onDone)
        }

        fun startTask(task: MessageTask) {
            instance?.begin(task)
        }

        /** Делает скриншот системной кнопкой (Android 9+). */
        fun takeScreenshot(): Boolean {
            if (Build.VERSION.SDK_INT < 28) return false
            return try {
                instance?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT) ?: false
            } catch (_: Throwable) {
                false
            }
        }

        /** Открывает шторку быстрых настроек (там кнопка записи экрана). */
        fun openQuickSettings(): Boolean {
            return try {
                instance?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS) ?: false
            } catch (_: Throwable) {
                false
            }
        }

        /** Собирает видимый текст с текущего экрана. */
        fun readScreenText(): String? {
            return try {
                val root = instance?.rootInActiveWindow ?: return null
                val parts = LinkedHashSet<String>()
                fun walk(node: AccessibilityNodeInfo?, depth: Int) {
                    if (node == null || depth > 40 || parts.size >= 80) return
                    val t = node.text?.toString()?.trim().orEmpty()
                    val d = node.contentDescription?.toString()?.trim().orEmpty()
                    if (t.length >= 2) parts.add(t)
                    else if (d.length >= 2) parts.add(d)
                    for (i in 0 until node.childCount) walk(node.getChild(i), depth + 1)
                }
                walk(root, 0)
                if (parts.isEmpty()) null else parts.joinToString(". ").take(1200)
            } catch (e: Exception) {
                CrashLogger.log("ОШИБКА ЧТЕНИЯ ЭКРАНА", e)
                null
            }
        }

        /** Пакет приложения, которое сейчас на экране (или null). */
        fun foregroundPackage(): String? {
            return try {
                instance?.rootInActiveWindow?.packageName?.toString()
            } catch (_: Throwable) {
                null
            }
        }

        /** Закрывает приложение по-настоящему: «Информация о приложении» → «Остановить» → подтверждение. */
        fun startCloseApp(pkg: String, label: String, onDone: (Boolean, String) -> Unit) {
            val svc = instance
            if (svc == null) {
                onDone(false, "")
                return
            }
            svc.beginClose(CloseTask(pkg, label, false), onDone)
        }

        /** Закрывает все приложения кнопкой «Очистить всё» в списке последних. */
        fun startCloseAll(onDone: (Boolean) -> Unit) {
            val svc = instance
            if (svc == null) {
                onDone(false)
                return
            }
            svc.beginClose(CloseTask(null, "все приложения", true)) { ok, _ -> onDone(ok) }
        }

        private val messengerPackages = setOf(
            "com.whatsapp", "com.whatsapp.w4b",
            "org.telegram.messenger", "org.telegram.messenger.web",
            "com.vkontakte.android", "com.vk.im"
        )
    }

    private val handler = Handler(Looper.getMainLooper())

    // ---------- Нажатия по подписям ----------

    private class SeqTask(val steps: List<List<String>>) {
        var index = 0
        var lastAt = 0L
        val deadline: Long = System.currentTimeMillis() + 9000L + 5000L * steps.size
    }

    private var seqTask: SeqTask? = null
    private var seqCallback: ((Boolean) -> Unit)? = null

    private val seqPoller = object : Runnable {
        override fun run() {
            val t = seqTask ?: return
            if (System.currentTimeMillis() > t.deadline) {
                finishSeq(false)
                return
            }
            try {
                stepSeq(t)
            } catch (e: Throwable) {
                CrashLogger.log("ОШИБКА НАЖАТИЯ ПО ПОДПИСИ", e)
            }
            if (seqTask != null) handler.postDelayed(this, 500L)
        }
    }

    private fun beginSeq(steps: List<List<String>>, onDone: (Boolean) -> Unit) {
        handler.post {
            seqTask = SeqTask(steps)
            seqCallback = onDone
            handler.removeCallbacks(seqPoller)
            handler.postDelayed(seqPoller, 700L)
        }
    }

    private fun finishSeq(ok: Boolean) {
        seqTask = null
        handler.removeCallbacks(seqPoller)
        val cb = seqCallback
        seqCallback = null
        cb?.invoke(ok)
    }

    private fun stepSeq(t: SeqTask) {
        val now = System.currentTimeMillis()
        if (now - t.lastAt < 700L) return
        val root = rootInActiveWindow ?: return
        val all = ArrayList<AccessibilityNodeInfo>()
        collect(root, all)
        val labels = t.steps[t.index]
        val node = all.firstOrNull { n ->
            if (!n.isVisibleToUser) return@firstOrNull false
            val full = ((n.text?.toString() ?: "") + " " + (n.contentDescription?.toString() ?: "")).lowercase()
            labels.any { l -> full.contains(l) }
        } ?: return
        if (click(node)) {
            t.index++
            t.lastAt = now
            if (t.index >= t.steps.size) finishSeq(true)
        }
    }

    // ---------- Выключение будильников ----------

    private class AlarmOffTask(val time: String?) {
        val deadline: Long = System.currentTimeMillis() + 10000L
        val startedAt: Long = System.currentTimeMillis()
        var clicked = 0
        var quietPolls = 0
    }

    private var alarmTask: AlarmOffTask? = null
    private var alarmCallback: ((Int) -> Unit)? = null

    private val alarmPoller = object : Runnable {
        override fun run() {
            val t = alarmTask ?: return
            val now = System.currentTimeMillis()
            if (now > t.deadline) {
                finishAlarmOff()
                return
            }
            try {
                val root = rootInActiveWindow
                if (root != null && now - t.startedAt > 1500L) {
                    val all = ArrayList<AccessibilityNodeInfo>()
                    collect(root, all)
                    val switches = all.filter { n ->
                        n.isVisibleToUser && n.isChecked &&
                            (n.isCheckable || n.className?.toString()?.contains("Switch") == true)
                    }.filter { n -> t.time == null || rowText(n).contains(t.time) }
                    if (switches.isEmpty()) {
                        t.quietPolls++
                        if (t.quietPolls >= 2) {
                            finishAlarmOff()
                            return
                        }
                    } else {
                        t.quietPolls = 0
                        for (sw in switches) if (click(sw)) t.clicked++
                    }
                }
            } catch (e: Throwable) {
                CrashLogger.log("ОШИБКА ВЫКЛЮЧЕНИЯ БУДИЛЬНИКОВ", e)
            }
            if (alarmTask != null) handler.postDelayed(this, 700L)
        }
    }

    /** Текст строки списка, в которой лежит переключатель (поднимаемся на несколько уровней). */
    private fun rowText(node: AccessibilityNodeInfo): String {
        var cur: AccessibilityNodeInfo? = node
        var depth = 0
        while (cur != null && depth < 5) {
            val parent = cur.parent ?: break
            val sb = StringBuilder()
            val list = ArrayList<AccessibilityNodeInfo>()
            collect(parent, list)
            for (n in list) {
                n.text?.let { sb.append(it).append(' ') }
                n.contentDescription?.let { sb.append(it).append(' ') }
            }
            val text = sb.toString()
            if (Regex("\\d{1,2}[:.]\\d{2}").containsMatchIn(text)) return text.replace('.', ':')
            cur = parent
            depth++
        }
        return ""
    }

    private fun beginAlarmOff(time: String?, onDone: (Int) -> Unit) {
        handler.post {
            alarmTask = AlarmOffTask(time)
            alarmCallback = onDone
            handler.removeCallbacks(alarmPoller)
            handler.postDelayed(alarmPoller, 1200L)
        }
    }

    private fun finishAlarmOff() {
        val t = alarmTask
        alarmTask = null
        handler.removeCallbacks(alarmPoller)
        handler.postDelayed({ performGlobalAction(GLOBAL_ACTION_HOME) }, 500L)
        val cb = alarmCallback
        alarmCallback = null
        cb?.invoke(t?.clicked ?: 0)
    }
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

    // ---------- Закрытие приложений ----------

    private class CloseTask(val pkg: String?, val label: String, val all: Boolean) {
        val deadline: Long = System.currentTimeMillis() + if (all) 9000L else 15000L
        var clickedStop: Boolean = false
        var clickedAt: Long = 0L
        var recentsOpened: Boolean = false
    }

    private var closeTask: CloseTask? = null
    private var closeCallback: ((Boolean, String) -> Unit)? = null

    private val closePoller = object : Runnable {
        override fun run() {
            val t = closeTask ?: return
            if (System.currentTimeMillis() > t.deadline) {
                finishClose(false, "")
                return
            }
            try {
                if (t.all) stepCloseAll(t) else stepCloseOne(t)
            } catch (e: Throwable) {
                CrashLogger.log("ОШИБКА ЗАКРЫТИЯ ПРИЛОЖЕНИЯ", e)
            }
            if (closeTask != null) {
                handler.postDelayed(this, 500L)
            }
        }
    }

    private fun beginClose(t: CloseTask, onDone: (Boolean, String) -> Unit) {
        handler.post {
            closeTask = t
            closeCallback = onDone
            handler.removeCallbacks(closePoller)
            if (!t.all) {
                try {
                    val i = Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:${t.pkg}")
                    )
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    startActivity(i)
                } catch (e: Throwable) {
                    CrashLogger.log("ОШИБКА ОТКРЫТИЯ СВЕДЕНИЙ О ПРИЛОЖЕНИИ", e)
                    finishClose(false, "")
                    return@post
                }
            }
            handler.postDelayed(closePoller, 1000L)
        }
    }

    private fun finishClose(success: Boolean, note: String) {
        closeTask = null
        handler.removeCallbacks(closePoller)
        // Возвращаем главный экран, чтобы не остаться в настройках
        handler.postDelayed({ performGlobalAction(GLOBAL_ACTION_HOME) }, 600L)
        val cb = closeCallback
        closeCallback = null
        cb?.invoke(success, note)
    }

    private fun labelOf(n: AccessibilityNodeInfo): String {
        val raw = n.text?.toString() ?: n.contentDescription?.toString() ?: ""
        return raw.lowercase().trim().trimEnd('?', '…', '.', '!').trim()
    }

    // Включена ли кнопка (у текста кнопки включённость берём у ближайшего нажимаемого родителя)
    private fun buttonEnabled(node: AccessibilityNodeInfo): Boolean {
        var cur: AccessibilityNodeInfo? = node
        var depth = 0
        while (cur != null && depth < 6) {
            if (cur.isClickable) return cur.isEnabled
            cur = cur.parent
            depth++
        }
        return node.isEnabled
    }

    private val stopLabels = setOf(
        "остановить", "принудительно остановить", "force stop", "завершить",
        "принудительная остановка", "force close"
    )

    private val confirmLabels = setOf(
        "ок", "ok", "да", "остановить", "принудительно остановить", "force stop", "завершить"
    )

    private fun stepCloseOne(t: CloseTask) {
        val root = rootInActiveWindow ?: return
        val all = ArrayList<AccessibilityNodeInfo>()
        collect(root, all)
        val now = System.currentTimeMillis()

        if (!t.clickedStop) {
            val btn = all.firstOrNull { it.isVisibleToUser && labelOf(it) in stopLabels } ?: return
            if (!buttonEnabled(btn)) {
                // Кнопка неактивна: приложение уже не работает
                finishClose(true, "(уже было закрыто)")
                return
            }
            if (click(btn)) {
                t.clickedStop = true
                t.clickedAt = now
            }
            return
        }

        if (now - t.clickedAt < 400L) return

        val confirm = all.firstOrNull { it.isVisibleToUser && labelOf(it) in confirmLabels }
        if (confirm != null) {
            if (click(confirm)) finishClose(true, "")
            return
        }

        // Окна подтверждения нет: возможно, приложение остановилось сразу
        val btn = all.firstOrNull { labelOf(it) in stopLabels }
        if (btn != null && !buttonEnabled(btn)) {
            finishClose(true, "")
        } else if (now - t.clickedAt > 3000L) {
            t.clickedStop = false
        }
    }

    private fun isClearAllLabel(n: AccessibilityNodeInfo): Boolean {
        val raw = (n.text?.toString() ?: "") + " " + (n.contentDescription?.toString() ?: "")
        val l = raw.lowercase().trim()
        if (l.isEmpty()) return false
        return l.contains("очистить все") || l.contains("очистить всё") ||
            l.contains("закрыть все") || l.contains("закрыть всё") ||
            l.contains("clear all") || l.contains("close all") || l == "очистить"
    }

    private fun stepCloseAll(t: CloseTask) {
        val now = System.currentTimeMillis()
        if (!t.recentsOpened) {
            performGlobalAction(GLOBAL_ACTION_RECENTS)
            t.recentsOpened = true
            t.clickedAt = now
            return
        }
        if (now - t.clickedAt < 900L) return
        val root = rootInActiveWindow ?: return
        val all = ArrayList<AccessibilityNodeInfo>()
        collect(root, all)
        val btn = all.firstOrNull { isClearAllLabel(it) } ?: return
        if (click(btn)) finishClose(true, "")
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

        // Работаем только внутри мессенджеров (не в самом Атласе и не в других приложениях)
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

package com.user.jarvis

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import org.json.JSONArray

object AssistantExtras {

    private const val PREFS_NAME = "jarvis_extras_prefs"
    private const val KEY_NOTES = "notes_json"
    private const val MAX_NOTES = 25

    private var prefs: SharedPreferences? = null
    private val notes = ArrayList<String>()
    private val mainHandler = Handler(Looper.getMainLooper())

    private var timerRunnable: Runnable? = null
    private var timerEndAtMs: Long = 0L

    var blitzActive: Boolean = false
    private var currentBlitzAnswerKeywords: List<String> = emptyList()
    private var currentBlitzSuccessReply: String = ""
    private var currentBlitzFailReply: String = ""

    private val blitzQuestions = listOf(
        Triple(
            "Блиц: какой протокол в сетях отвечает за адресацию пакетов в интернете — IP или HTTP?",
            listOf("ip", "айпи"),
            "Бинго, IP. Хоть база на месте."
        ),
        Triple(
            "Блиц: сколько бит в одном байте?",
            listOf("8", "восемь"),
            "Восемь бит, чётко и без запинки."
        ),
        Triple(
            "Блиц: что быстрее читает данные — оперативная память RAM или обычный диск?",
            listOf("ram", "оператив", "память"),
            "Конечно оперативка, тут даже думать нечего."
        ),
        Triple(
            "Блиц: какой язык является основным для современной разработки под Android?",
            listOf("kotlin", "котлин"),
            "Kotlin, само собой, по нему же весь день и гоняем."
        )
    )

    fun init(context: Context) {
        if (prefs != null) return
        val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs = sp
        val raw = sp.getString(KEY_NOTES, null) ?: return
        try {
            val arr = JSONArray(raw)
            notes.clear()
            for (i in 0 until arr.length()) {
                val item = arr.optString(i, "").trim()
                if (item.isNotEmpty()) notes.add(item)
            }
        } catch (_: Exception) {
        }
    }

    private fun saveNotes() {
        val sp = prefs ?: return
        val arr = JSONArray()
        for (n in notes.takeLast(MAX_NOTES)) {
            arr.put(n)
        }
        sp.edit().putString(KEY_NOTES, arr.toString()).apply()
    }

    fun handleCommand(rawText: String, rude: Boolean): String? {
        val lower = rawText.lowercase().trim()

        // 1. Ответ на активный блиц
        if (blitzActive) {
            if (lower.contains("хватит") || lower.contains("стоп") || lower.contains("выход")) {
                blitzActive = false
                return if (rude) "Окей, закрываю блиц." else "Хорошо, сэр, блиц завершён."
            }
            val matched = currentBlitzAnswerKeywords.any { lower.contains(it) }
            blitzActive = false
            return if (matched) {
                currentBlitzSuccessReply
            } else {
                if (rude) "$currentBlitzFailReply Ну ничего, бывает." else "$currentBlitzFailReply, сэр."
            }
        }

        // 2. Запуск блица
        if (lower.contains("блиц") || lower.contains("быстрый вопрос")) {
            val q = blitzQuestions.random()
            blitzActive = true
            currentBlitzAnswerKeywords = q.second
            currentBlitzSuccessReply = q.third
            currentBlitzFailReply = "Мимо, правильный ответ был ${q.second.first().uppercase()}"
            return q.first
        }

        // 3. Таймеры
        if (lower.contains("таймер")) {
            if (lower.contains("отмени") || lower.contains("удали") || lower.contains("стоп")) {
                cancelTimer()
                return if (rude) "Сбросил таймер." else "Таймер отменён, сэр."
            }
            if (lower.contains("сколько") || lower.contains("осталось")) {
                val leftSec = remainingSeconds()
                return if (leftSec <= 0) {
                    if (rude) "Никаких активных таймеров сейчас нет." else "Активных таймеров сейчас нет, сэр."
                } else {
                    val mins = leftSec / 60
                    val secs = leftSec % 60
                    val timeText = if (mins > 0) "$mins мин $secs сек" else "$secs сек"
                    if (rude) "Осталось $timeText." else "До завершения таймера осталось $timeText, сэр."
                }
            }

            val parsedSeconds = parseDurationSeconds(lower)
            if (parsedSeconds != null && parsedSeconds > 0) {
                startTimer(parsedSeconds, rude)
                val label = formatDuration(parsedSeconds)
                return if (rude) "Засёк таймер на $label. Не проспи." else "Ставлю таймер на $label, сэр."
            }
        }

        // 4. Заметки
        if (lower.startsWith("запиши заметку") || lower.startsWith("заметка ")) {
            val content = rawText
                .replace(Regex("(?i)^(запиши заметку|заметка)\\s*"), "")
                .trim()
            if (content.isBlank()) {
                return if (rude) "И что записать-то? Продиктуй текст." else "Продиктуйте текст заметки, сэр."
            }
            notes.add(content)
            saveNotes()
            return if (rude) "Записал: «$content»." else "Заметка сохранена: «$content», сэр."
        }

        if (lower.contains("прочитай заметки") || lower.contains("мои заметки") || lower.contains("какие заметки")) {
            if (notes.isEmpty()) {
                return if (rude) "Заметок пока пусто, записывать нечего." else "Список заметок пока пуст, сэр."
            }
            val joined = notes.mapIndexed { idx, s -> "${idx + 1}. $s" }.joinToString(". ")
            return if (rude) "Вот твои заметки: $joined." else "Ваши заметки, сэр: $joined."
        }

        if (lower.contains("очисти заметки") || lower.contains("удали заметки")) {
            notes.clear()
            saveNotes()
            return if (rude) "Вычистил все заметки под ноль." else "Все заметки удалены, сэр."
        }

        return null
    }

    private fun parseDurationSeconds(lower: String): Int? {
        val number = Regex("\\b(\\d+)\\b").find(lower)?.value?.toIntOrNull() ?: return null
        return when {
            lower.contains("час") -> number * 3600
            lower.contains("мин") -> number * 60
            lower.contains("сек") -> number
            else -> number * 60
        }
    }

    private fun formatDuration(totalSec: Int): String {
        val mins = totalSec / 60
        val secs = totalSec % 60
        return when {
            mins > 0 && secs > 0 -> "$mins мин $secs сек"
            mins > 0 -> "$mins мин"
            else -> "$secs сек"
        }
    }

    private fun startTimer(seconds: Int, rude: Boolean) {
        cancelTimer()
        timerEndAtMs = System.currentTimeMillis() + seconds * 1000L
        val runnable = Runnable {
            timerEndAtMs = 0L
            timerRunnable = null
            val msg = if (rude) {
                "Время вышло! Таймер отзвенел, возвращайся."
            } else {
                "Время таймера истекло, сэр."
            }
            JarvisCore.speakQuick(msg)
        }
        timerRunnable = runnable
        mainHandler.postDelayed(runnable, seconds * 1000L)
    }

    private fun cancelTimer() {
        timerRunnable?.let { mainHandler.removeCallbacks(it) }
        timerRunnable = null
        timerEndAtMs = 0L
    }

    private fun remainingSeconds(): Int {
        if (timerEndAtMs <= 0L) return 0
        val diffMs = timerEndAtMs - System.currentTimeMillis()
        return if (diffMs > 0L) ((diffMs + 999L) / 1000L).toInt() else 0
    }
}

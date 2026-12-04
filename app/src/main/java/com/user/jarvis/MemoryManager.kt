package com.user.jarvis

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

/**
 * Долговременная память Джарвиса: факты и имя пользователя.
 * Хранится в SharedPreferences, переживает перезапуск приложения.
 */
object MemoryManager {

    private const val PREFS_NAME = "jarvis_memory_prefs"
    private const val KEY_FACTS = "facts_json"
    private const val KEY_NAME = "user_name"
    private const val MAX_FACTS = 300
    private const val DAY_MS = 24L * 60L * 60L * 1000L

    private class Fact(val text: String, val created: Long)

    private var prefs: SharedPreferences? = null
    private val facts = ArrayList<Fact>()
    private var userName: String? = null

    private val monthsGen = listOf(
        "января", "февраля", "марта", "апреля", "мая", "июня",
        "июля", "августа", "сентября", "октября", "ноября", "декабря"
    )

    private val stopWords = setOf(
        "что", "мне", "нам", "нужно", "надо", "необходимо", "предстоит", "делать", "сделать",
        "про", "обо", "это", "как", "когда", "где", "кто", "меня", "напомни", "напомнишь",
        "говорил", "говорила", "просил", "просила", "знаешь", "помнишь", "запомнить",
        "планировал", "планировала", "собирался", "собиралась", "хотел", "хотела",
        "были", "было", "мой", "моя", "мое", "мои", "джарвис", "пожалуйста", "есть", "быть",
        "дел", "дела", "еще", "уже", "потом", "мной", "тебя", "тебе"
    )

    private val clearAll = Regex(
        "(?iu)^(забудь\\s+вс[её]|очисти\\s+память|сотри\\s+память|сбрось\\s+память|стереть\\s+память|удали\\s+память)$"
    )
    private val nameSet = Regex(
        "(?iu)^(?:запомни[,\\s]+(?:что\\s+)?)?(?:меня\\s+зовут|мо[её]\\s+имя|зови\\s+меня)\\s+([\\p{L}-]{2,30})$"
    )
    private val nameAsk = Regex(
        "(?iu)^(?:ты\\s+знаешь\\s+|помнишь\\s+)?(?:как\\s+меня\\s+зовут|как\\s+мо[её]\\s+имя)$"
    )
    private val forgetSome = Regex("(?iu)^забудь\\s+(?:что\\s+|про\\s+|о\\s+|об\\s+)?(.+)$")
    private val remember = Regex(
        "(?iu)^(?:запомни|запоминай|запомните|не\\s+забудь|сохрани\\s+в\\s+памяти|занеси\\s+в\\s+память|держи\\s+в\\s+голове)[,:.\\s]*(?:что\\s+)?(.+)$"
    )
    private val listAll = Regex(
        "(?iu)^(?:что\\s+ты\\s+(?:помнишь|знаешь)\\s+(?:обо\\s+мне|про\\s+меня)|что\\s+ты\\s+(?:помнишь|запомнил|запомнила)|" +
            "что\\s+я\\s+(?:просил|просила|говорил|говорила)\\s+(?:тебя\\s+)?запомнить|что\\s+у\\s+тебя\\s+в\\s+памяти|" +
            "что\\s+в\\s+памяти|покажи\\s+память|прочитай\\s+память)$"
    )

    private val strictRecall = listOf(
        Regex("(?iu)^что\\s+(?:мне|нам)\\s+(?:нужно|надо|необходимо|предстоит|делать|сделать)(.*)$"),
        Regex("(?iu)^что\\s+у\\s+меня(.*)$"),
        Regex("(?iu)^(?:что|когда|где|о\\s+чем|о\\s+чём)\\s+я\\s+(?:говорил|говорила|просил|просила|собирался|собиралась|планировал|планировала)(.*)$"),
        Regex("(?iu)^что\\s+я\\s+(?:хотел|хотела)(.*)$")
    )
    private val softRecall = listOf(
        Regex("(?iu)^(?:напомни|напомнишь)(?:\\s+мне)?(.*)$"),
        Regex("(?iu)^что\\s+ты\\s+(?:знаешь|помнишь)\\s+(?:про|о|об)\\s+(.+)$")
    )

    private val dateTag = Regex("(?iu)(сегодня|завтра|послезавтра)\\s*\\((\\d{2})\\.(\\d{2})\\.(\\d{4})\\)")

    @Synchronized
    fun init(context: Context) {
        if (prefs != null) return
        val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs = sp
        userName = sp.getString(KEY_NAME, null)
        val raw = sp.getString(KEY_FACTS, null) ?: return
        try {
            val arr = JSONArray(raw)
            facts.clear()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val t = o.optString("t", "").trim()
                if (t.isNotEmpty()) facts.add(Fact(t, o.optLong("c", 0L)))
            }
        } catch (_: Exception) {
        }
    }

    @Synchronized
    fun userName(): String? = userName

    private fun save() {
        val sp = prefs ?: return
        val arr = JSONArray()
        for (f in facts.takeLast(MAX_FACTS)) {
            arr.put(JSONObject().put("t", f.text).put("c", f.created))
        }
        sp.edit().putString(KEY_FACTS, arr.toString()).putString(KEY_NAME, userName).apply()
    }

    /** Возвращает ответ, если это команда памяти, иначе null. */
    @Synchronized
    fun tryHandle(rawText: String): String? {
        if (prefs == null) return null
        val rude = Personality.rudeModeEnabled
        val text = rawText.trim().trimEnd('.', '!', '?', ' ')
        if (text.isEmpty()) return null

        // Забыть всё
        if (clearAll.containsMatchIn(text)) {
            facts.clear()
            userName = null
            save()
            return if (rude) "Стёр всё подчистую. Чистый лист." else "Память очищена, сэр."
        }

        // Имя: запомнить
        val nameMatch = nameSet.find(text)
        if (nameMatch != null) {
            val name = nameMatch.groupValues[1].replaceFirstChar { it.uppercase() }
            userName = name
            save()
            return if (rude) "$name, понял. Запомнил." else "Приятно познакомиться, $name. Запомнил."
        }

        // Имя: вспомнить
        if (nameAsk.containsMatchIn(text)) {
            val n = userName
            return if (n != null) {
                "Тебя зовут $n."
            } else {
                "Ты мне ещё не говорил. Скажи: меня зовут, и твоё имя."
            }
        }

        // Забыть что-то конкретное
        val forgetMatch = forgetSome.find(text)
        if (forgetMatch != null) {
            val found = findFacts(forgetMatch.groupValues[1], true)
            if (found.isEmpty()) {
                return if (rude) "Про такое я и не помнил." else "Такого у меня не записано, сэр."
            }
            facts.removeAll { f -> found.any { it === f } }
            save()
            return if (rude) "Выкинул из головы." else "Забыл, сэр."
        }

        // Запомнить
        val rememberMatch = remember.find(text)
        if (rememberMatch != null) {
            val content = annotateDates(rememberMatch.groupValues[1].trim())
            if (content.length < 2) {
                return if (rude) "Что запомнить-то?" else "Что именно запомнить, сэр?"
            }
            if (facts.any { it.text.equals(content, ignoreCase = true) }) {
                return if (rude) "Да помню я, помню." else "Это я уже помню, сэр."
            }
            facts.add(Fact(content, System.currentTimeMillis()))
            while (facts.size > MAX_FACTS) facts.removeAt(0)
            save()
            val shown = render(facts.last())
            return if (rude) "Запомнил: $shown." else "Запомнил, сэр: $shown."
        }

        // Показать всё
        if (listAll.containsMatchIn(text)) {
            val parts = ArrayList<String>()
            userName?.let { parts.add("Тебя зовут $it.") }
            if (facts.isEmpty()) {
                if (parts.isEmpty()) {
                    return if (rude) "Пока в голове пусто." else "Пока память пуста, сэр."
                }
                return parts.joinToString(" ")
            }
            parts.add(speakList(facts.takeLast(8).reversed(), "Вот что я помню:"))
            return parts.joinToString(" ")
        }

        // Вопросы к памяти
        for (r in strictRecall) {
            val m = r.find(text) ?: continue
            return answerRecall(m.groupValues[m.groupValues.size - 1], rude, true)
        }
        for (r in softRecall) {
            val m = r.find(text) ?: continue
            return answerRecall(m.groupValues[m.groupValues.size - 1], rude, false)
        }

        return null
    }

    private fun answerRecall(query: String, rude: Boolean, strict: Boolean): String? {
        val found = findFacts(query, false)

        if (found.isNotEmpty()) {
            return speakList(found.take(5), "Ты говорил:")
        }

        val hasQuery = query.isNotBlank() && keywords(query).isNotEmpty()

        if (!hasQuery && strict) {
            if (facts.isEmpty()) {
                return if (rude) "Ничего ты мне не говорил." else "Пока ничего не записано, сэр."
            }
            return speakList(facts.takeLast(5).reversed(), "Вот что записано:")
        }

        if (strict) {
            return if (rude) "По этому у меня пусто." else "По этому у меня ничего не записано, сэр."
        }
        return null
    }

    private fun speakList(items: List<Fact>, intro: String): String {
        if (items.size == 1) return "$intro ${render(items[0])}."
        val body = items.mapIndexed { i, f -> "${i + 1}. ${render(f)}" }.joinToString(". ")
        return "$intro $body."
    }

    // ---------- Поиск ----------

    private fun norm(t: String): String = t.lowercase().replace('ё', 'е')

    private fun hasWord(norm: String, word: String): Boolean =
        Regex("(?<![а-я])$word(?![а-я])").containsMatchIn(norm)

    private fun stem(w: String): String = when {
        w.length > 5 -> w.take(5)
        w.length > 3 -> w.dropLast(1)
        else -> w
    }

    private fun keywords(query: String): List<String> {
        val n = norm(query)
        val dateWords = setOf("сегодня", "завтра", "послезавтра", "вчера")
        return Regex("[а-яa-z0-9]+").findAll(n)
            .map { it.value }
            .filter { it.length >= 3 && it !in stopWords && it !in dateWords }
            .map { stem(it) }
            .distinct()
            .toList()
    }

    private fun findFacts(query: String, requireAll: Boolean): List<Fact> {
        val n = norm(query)
        val dateKeys = ArrayList<String>()
        if (hasWord(n, "послезавтра")) dateKeys.add(dateKey(2))
        if (hasWord(n, "завтра")) dateKeys.add(dateKey(1))
        if (hasWord(n, "сегодня")) dateKeys.add(dateKey(0))
        if (hasWord(n, "вчера")) dateKeys.add(dateKey(-1))
        val stems = keywords(query)

        if (dateKeys.isEmpty() && stems.isEmpty()) return emptyList()

        return facts.filter { f ->
            val t = norm(f.text)
            val dateOk = dateKeys.isEmpty() || dateKeys.any { t.contains(it) }
            val wordsOk = stems.isEmpty() ||
                (if (requireAll) stems.all { t.contains(it) } else stems.any { t.contains(it) })
            dateOk && wordsOk
        }.sortedByDescending { it.created }
    }

    // ---------- Даты ----------

    private fun dateKey(offsetDays: Int): String {
        val c = Calendar.getInstance()
        c.add(Calendar.DAY_OF_YEAR, offsetDays)
        return String.format(
            "%02d.%02d.%04d",
            c.get(Calendar.DAY_OF_MONTH),
            c.get(Calendar.MONTH) + 1,
            c.get(Calendar.YEAR)
        )
    }

    private fun startOfDay(ms: Long): Long {
        val c = Calendar.getInstance()
        c.timeInMillis = ms
        c.set(Calendar.HOUR_OF_DAY, 0)
        c.set(Calendar.MINUTE, 0)
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        return c.timeInMillis
    }

    // «завтра» -> «завтра (05.12.2026)» при сохранении
    private fun annotateDates(t: String): String {
        var r = t
        val map = listOf("послезавтра" to 2, "завтра" to 1, "сегодня" to 0)
        for ((word, off) in map) {
            val rx = Regex("(?iu)(?<!\\p{L})$word(?!\\p{L})(?!\\s*\\()")
            r = r.replace(rx) { m -> m.value + " (" + dateKey(off) + ")" }
        }
        return r
    }

    // при ответе превращаем дату обратно в «сегодня/завтра/вчера/5 декабря»
    private fun render(f: Fact): String {
        val today = startOfDay(System.currentTimeMillis())
        val out = f.text.replace(dateTag) { m ->
            val d = m.groupValues[2].toInt()
            val mo = m.groupValues[3].toInt()
            val y = m.groupValues[4].toInt()
            val cal = Calendar.getInstance()
            cal.set(y, mo - 1, d, 0, 0, 0)
            cal.set(Calendar.MILLISECOND, 0)
            val diff = Math.round((cal.timeInMillis - today).toDouble() / DAY_MS.toDouble()).toInt()
            when (diff) {
                0 -> "сегодня"
                1 -> "завтра"
                2 -> "послезавтра"
                -1 -> "вчера"
                else -> "$d " + monthsGen.getOrElse(mo - 1) { "" }
            }
        }
        return out.trim().trimEnd('.', '!', ' ')
    }
}

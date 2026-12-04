package com.user.jarvis

import android.content.Context
import android.provider.ContactsContract.CommonDataKinds.Phone

/**
 * Поиск контакта по звучанию. Русские слова из голосовой команды сравниваются
 * с именами в телефонной книге, в том числе написанными латиницей (melahet, canim...).
 */
object ContactMatcher {

    class Match(val name: String, val number: String, val wordsUsed: Int, val score: Double)

    private class Entry(val name: String, val number: String, val mobile: Boolean, val keys: List<String>)

    // Чем меньше, тем строже. 0.26 = допускаем примерно одну ошибку на 4-5 букв.
    const val MAX_SCORE = 0.26

    private val cyr: Map<Char, String> = mapOf(
        'а' to "a", 'б' to "b", 'в' to "v", 'г' to "g", 'д' to "d", 'е' to "e", 'ё' to "e",
        'ж' to "z", 'з' to "z", 'и' to "i", 'й' to "y", 'к' to "k", 'л' to "l", 'м' to "m",
        'н' to "n", 'о' to "o", 'п' to "p", 'р' to "r", 'с' to "s", 'т' to "t", 'у' to "u",
        'ф' to "f", 'х' to "h", 'ц' to "ts", 'ч' to "h", 'ш' to "h", 'щ' to "h", 'ъ' to "",
        'ь' to "", 'ы' to "i", 'э' to "e", 'ю' to "yu", 'я' to "ya"
    )

    private val diacritics: Map<Char, String> = mapOf(
        'ə' to "a", 'ı' to "i", 'ö' to "o", 'ü' to "u", 'ş' to "sh", 'ç' to "ch", 'ğ' to "g", 'é' to "e"
    )

    /**
     * tokens: слова команды после «напиши в ватсап» (имя и дальше текст сообщения).
     * Сам определяет, сколько первых слов (1-3) составляют имя контакта.
     */
    fun find(context: Context, tokens: List<String>): Match? {
        if (tokens.isEmpty()) return null
        val entries = load(context)
        if (entries.isEmpty()) return null

        var best: Match? = null
        var bestAdj = Double.MAX_VALUE

        for (n in 1..minOf(3, tokens.size)) {
            val spokenKeys = baseKeys(tokens.take(n).joinToString(""))
            if (spokenKeys.isEmpty()) continue

            for (e in entries) {
                var s = 1.0
                for (sk in spokenKeys) {
                    for (ck in e.keys) {
                        val v = score(sk, ck)
                        if (v < s) s = v
                    }
                }
                if (s > MAX_SCORE) continue

                // при равенстве предпочитаем меньше слов в имени и мобильный номер
                val adj = s + n * 0.02 - (if (e.mobile) 0.001 else 0.0)
                if (adj < bestAdj) {
                    bestAdj = adj
                    best = Match(e.name, e.number, n, s)
                }
            }
        }
        return best
    }

    /**
     * Насколько два имени похожи по звучанию (0.0 = одинаковые, 1.0 = разные).
     * Работает между русским и латинским написанием: «мелахет» и «Melahet».
     */
    fun nameScore(a: String, b: String): Double {
        val ka = baseKeys(a)
        val kb = baseKeys(b)
        var best = 1.0
        for (x in ka) {
            for (y in kb) {
                val v = score(x, y)
                if (v < best) best = v
            }
        }
        return best
    }

    // ---------- Загрузка контактов ----------

    private fun load(context: Context): List<Entry> {
        val list = ArrayList<Entry>()
        val cursor = context.contentResolver.query(
            Phone.CONTENT_URI,
            arrayOf(Phone.DISPLAY_NAME, Phone.NUMBER, Phone.TYPE),
            null, null, null
        ) ?: return list

        cursor.use { c ->
            val nameIdx = c.getColumnIndex(Phone.DISPLAY_NAME)
            val numIdx = c.getColumnIndex(Phone.NUMBER)
            val typeIdx = c.getColumnIndex(Phone.TYPE)
            if (nameIdx < 0 || numIdx < 0) return list
            while (c.moveToNext()) {
                val name = c.getString(nameIdx) ?: continue
                val number = c.getString(numIdx) ?: continue
                val type = if (typeIdx >= 0) c.getInt(typeIdx) else 0
                val keys = contactKeys(name)
                if (keys.isNotEmpty()) {
                    list.add(Entry(name, number, type == Phone.TYPE_MOBILE, keys))
                }
            }
        }
        return list
    }

    private fun contactKeys(name: String): List<String> {
        val words = name.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()

        val candidates = LinkedHashSet<String>()
        candidates.add(words.joinToString(""))
        for (w in words) {
            if (w.length >= 3) candidates.add(w)
        }
        if (words.size > 2) candidates.add(words[0] + words[1])

        return candidates.flatMap { baseKeys(it) }.distinct()
    }

    // ---------- Ключ по звучанию ----------

    private fun baseKeys(raw: String): List<String> {
        var s = raw.lowercase().replace("дж", "ж")
        for ((k, v) in diacritics) {
            s = s.replace(k.toString(), v)
        }
        s = s.replace("dj", "z").replace("sh", "h").replace("ch", "h").replace("ph", "f")
            .replace("ck", "k").replace("ee", "i").replace("w", "v").replace("q", "g")
            .replace("x", "h").replace("j", "z")

        // Латинская «c»: в английском это к/с, в азербайджанском «дж». Пробуем оба варианта.
        val variants = if (s.contains('c')) {
            listOf(s.replace('c', 'k'), s.replace('c', 'z'))
        } else {
            listOf(s)
        }
        return variants.map { finishKey(it) }.filter { it.isNotEmpty() }.distinct()
    }

    private fun finishKey(v: String): String {
        val sb = StringBuilder()
        for (ch in v) {
            val m = cyr[ch]
            if (m != null) {
                sb.append(m)
            } else if (ch in 'a'..'z') {
                sb.append(ch)
            }
        }
        // парные согласные часто путаются при распознавании: п/б, т/д, к/г, с/з, ф/в
        val merged = sb.toString()
            .replace('p', 'b').replace('t', 'd').replace('k', 'g').replace('s', 'z').replace('f', 'v')

        val collapsed = StringBuilder()
        for (ch in merged) {
            if (collapsed.isEmpty() || collapsed.last() != ch) collapsed.append(ch)
        }
        return collapsed.toString()
    }

    private fun skeleton(k: String): String = k.filter { it !in "aeiouy" }

    // 0.0 = совпадает, 1.0 = не подходит
    private fun score(a: String, b: String): Double {
        val maxLen = maxOf(a.length, b.length)
        if (maxLen == 0) return 1.0
        val full = editDist(a, b).toDouble() / maxLen

        // Короткие имена (Али, Дима) принимаем только при точном совпадении
        if (minOf(a.length, b.length) <= 4) {
            return if (full == 0.0) 0.0 else 1.0
        }

        var best = full
        val sa = skeleton(a)
        val sb = skeleton(b)
        if (sa.length >= 3 && sb.length >= 3) {
            val bySkeleton = editDist(sa, sb).toDouble() / maxOf(sa.length, sb.length) * 1.15
            if (bySkeleton < best) best = bySkeleton
        }
        return best
    }

    // Расстояние Левенштейна: сколько правок нужно, чтобы превратить одну строку в другую
    private fun editDist(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(cur[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
            }
            val t = prev
            prev = cur
            cur = t
        }
        return prev[b.length]
    }
}

package com.user.jarvis

/** Числа, записанные словами («двадцать пять»), и цифрами. Нужны для времени и громкости. */
object RuNumbers {

    private val units = mapOf(
        "ноль" to 0, "нуль" to 0, "один" to 1, "одна" to 1, "одну" to 1, "одно" to 1,
        "два" to 2, "две" to 2, "три" to 3, "четыре" to 4, "пять" to 5, "шесть" to 6,
        "семь" to 7, "восемь" to 8, "девять" to 9
    )

    private val teens = mapOf(
        "десять" to 10, "одиннадцать" to 11, "двенадцать" to 12, "тринадцать" to 13,
        "четырнадцать" to 14, "пятнадцать" to 15, "шестнадцать" to 16, "семнадцать" to 17,
        "восемнадцать" to 18, "девятнадцать" to 19
    )

    private val tens = mapOf(
        "двадцать" to 20, "тридцать" to 30, "сорок" to 40, "пятьдесят" to 50,
        "шестьдесят" to 60, "семьдесят" to 70, "восемьдесят" to 80, "девяносто" to 90
    )

    /** Читает число с позиции i. Возвращает пару (значение, индекс следующего слова) или null. */
    fun read(tokens: List<String>, i: Int): Pair<Int, Int>? {
        if (i < 0 || i >= tokens.size) return null
        val t = tokens[i]
        if (t.isNotEmpty() && t.all { it.isDigit() } && t.length <= 4) return t.toInt() to (i + 1)
        if (t == "сто") return 100 to (i + 1)

        val tv = tens[t]
        if (tv != null) {
            val u = tokens.getOrNull(i + 1)?.let { units[it] }
            return if (u != null && u in 1..9) (tv + u) to (i + 2) else tv to (i + 1)
        }
        val teen = teens[t]
        if (teen != null) return teen to (i + 1)
        val unit = units[t]
        if (unit != null) return unit to (i + 1)
        return null
    }
}

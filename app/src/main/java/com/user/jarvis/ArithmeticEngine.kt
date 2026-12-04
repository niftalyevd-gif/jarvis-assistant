package com.user.jarvis

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

object ArithmeticEngine {

    private val mc = MathContext(20, RoundingMode.HALF_UP)

    private class DivisionByZero : Exception()
    private class NegativeRoot : Exception()
    private class TooBig : Exception()

    private const val NUM = "(\\d+(?:\\.\\d+)?)"

    private val small: Map<String, Int> = mapOf(
        "ноль" to 0, "нуль" to 0,
        "один" to 1, "одна" to 1, "одно" to 1, "одну" to 1, "одного" to 1,
        "два" to 2, "две" to 2, "двух" to 2,
        "три" to 3, "трех" to 3,
        "четыре" to 4, "четырех" to 4,
        "пять" to 5, "пяти" to 5,
        "шесть" to 6, "шести" to 6,
        "семь" to 7, "семи" to 7,
        "восемь" to 8, "восьми" to 8,
        "девять" to 9, "девяти" to 9,
        "десять" to 10, "десяти" to 10,
        "одиннадцать" to 11, "двенадцать" to 12, "тринадцать" to 13,
        "четырнадцать" to 14, "пятнадцать" to 15, "шестнадцать" to 16,
        "семнадцать" to 17, "восемнадцать" to 18, "девятнадцать" to 19,
        "двадцать" to 20, "двадцати" to 20,
        "тридцать" to 30, "тридцати" to 30,
        "сорок" to 40, "сорока" to 40,
        "пятьдесят" to 50, "пятидесяти" to 50,
        "шестьдесят" to 60, "шестидесяти" to 60,
        "семьдесят" to 70, "семидесяти" to 70,
        "восемьдесят" to 80, "восьмидесяти" to 80,
        "девяносто" to 90, "девяноста" to 90,
        "сто" to 100, "ста" to 100,
        "двести" to 200, "двухсот" to 200,
        "триста" to 300, "трехсот" to 300,
        "четыреста" to 400, "четырехсот" to 400,
        "пятьсот" to 500, "пятисот" to 500,
        "шестьсот" to 600, "шестисот" to 600,
        "семьсот" to 700, "семисот" to 700,
        "восемьсот" to 800, "восьмисот" to 800,
        "девятьсот" to 900, "девятисот" to 900
    )

    private val scales: Map<String, Long> = mapOf(
        "тысяча" to 1_000L, "тысячи" to 1_000L, "тысяч" to 1_000L, "тысячу" to 1_000L,
        "миллион" to 1_000_000L, "миллиона" to 1_000_000L, "миллионов" to 1_000_000L,
        "миллиард" to 1_000_000_000L, "миллиарда" to 1_000_000_000L, "миллиардов" to 1_000_000_000L
    )

    private val fillers = Regex(
        "(?<![а-яa-z0-9])(?:сколько будет|сколько получится|сколько|посчитай|посчитать|вычисли|вычислить|" +
            "рассчитай|реши|решить|ответь|ответ|джарвис|пожалуйста|скажи|подскажи|чему равно|чему равна|" +
            "равно|получится|будет|это|мне)(?![а-яa-z0-9])"
    )

    private val minusTrigger = Regex("минус|вычти|вычесть|отними|отнять|сколько|посчитай|вычисли|реши|равно")

    fun tryCalculate(raw: String): String? {
        val original = raw.lowercase().replace('ё', 'е')

        var s = original
            .replace('−', '-')
            .replace('–', '-')
            .replace('—', '-')
            .replace('×', '*')
            .replace('÷', '/')
            .replace("²", "^2")
            .replace("³", "^3")

        s = s.replace(Regex("(\\d),(\\d)"), "\$1.\$2")
        s = s.replace(Regex("[?!;:\"«»=]"), " ").replace(',', ' ')
        s = fillers.replace(s, " ")
        s = s.replace(Regex("\\s+"), " ").trim()
        if (s.isEmpty()) return null

        s = convertNumberWords(s)
        s = applyPhrases(s)
        s = s.replace(Regex("\\s+"), " ").trim().trimEnd('.')

        if (!Regex("\\d").containsMatchIn(s)) return null
        if (!Regex("^[0-9+\\-*/%().^√\\s]+$").matches(s)) return null

        val strongOp = Regex("[+*/%^√]").containsMatchIn(s)
        val minusOp = Regex("\\d\\s*-\\s*[\\d(]").containsMatchIn(s)
        if (!strongOp && !minusOp) return null
        if (!strongOp && !minusTrigger.containsMatchIn(original) && !s.contains(" - ")) return null

        return try {
            format(Parser(s).parse())
        } catch (e: DivisionByZero) {
            "На ноль делить нельзя."
        } catch (e: NegativeRoot) {
            "Корень из отрицательного числа не извлечь."
        } catch (e: TooBig) {
            "Число получается слишком огромным."
        } catch (e: Exception) {
            null
        }
    }

    private fun format(value: BigDecimal): String {
        if (value.abs().compareTo(BigDecimal("1000000000000000000")) >= 0) throw TooBig()

        val rounded = value.setScale(8, RoundingMode.HALF_UP).stripTrailingZeros()
        var text = rounded.toPlainString().replace('.', ',')
        if (text.startsWith("-")) text = "минус " + text.substring(1)

        return if (Personality.rudeModeEnabled) {
            "$text. Элементарно."
        } else {
            listOf("Получается $text.", "Выходит $text.", "Будет $text.").random()
        }
    }

    // «двадцать пять» -> 25, «две тысячи триста» -> 2300, «5 тысяч» -> 5000
    private fun convertNumberWords(input: String): String {
        val tokens = input.split(" ").filter { it.isNotEmpty() }
        val out = ArrayList<String>()
        var i = 0

        while (i < tokens.size) {
            val t = tokens[i]
            val starts = small.containsKey(t) || scales.containsKey(t) ||
                (isPlainInt(t) && i + 1 < tokens.size && scales.containsKey(tokens[i + 1]))

            if (!starts) {
                out.add(t)
                i++
                continue
            }

            var total = 0L
            var current = 0L

            while (i < tokens.size) {
                val w = tokens[i]
                val sv = small[w]
                val sc = scales[w]
                if (sv != null) {
                    current += sv
                    i++
                } else if (sc != null) {
                    if (current == 0L) current = 1L
                    total += current * sc
                    current = 0L
                    i++
                } else if (isPlainInt(w) && i + 1 < tokens.size && scales.containsKey(tokens[i + 1])) {
                    current += w.toLong()
                    i++
                } else {
                    break
                }
            }
            out.add((total + current).toString())
        }
        return out.joinToString(" ")
    }

    private fun isPlainInt(s: String): Boolean = s.isNotEmpty() && s.length <= 12 && s.all { it.isDigit() }

    private fun applyPhrases(input: String): String {
        var s = input

        s = s.replace(Regex("(\\d)\\s*(?:запятая|точка)\\s*(\\d)"), "\$1.\$2")

        // проценты, доли, корень
        s = s.replace(Regex("$NUM\\s*(?:%|процент[а-я]*)\\s+от\\s+$NUM"), "(\$2*\$1/100)")
        s = s.replace(Regex("половин[а-я]*\\s+от\\s+$NUM"), "(\$1/2)")
        s = s.replace(Regex("трет[ьи]\\s+от\\s+$NUM"), "(\$1/3)")
        s = s.replace(Regex("четверть\\s+от\\s+$NUM"), "(\$1/4)")
        s = s.replace(Regex("(?:квадратный\\s+)?корень(?:\\s+квадратный)?\\s+из\\s+$NUM"), "√\$1")

        // степени
        s = s.replace(Regex("в\\s+квадрате"), " ^ 2 ")
        s = s.replace(Regex("в\\s+кубе"), " ^ 3 ")
        s = s.replace(Regex("в\\s+степени|в\\s+степень|степень"), " ^ ")

        // «умножь 5 на 3», «раздели 10 на 2», «вычти 3 из 10», «прибавь 3 к 10»
        s = s.replace(Regex("(?:умножь|умножить|помножь|помножить)\\s+$NUM\\s+на\\s+$NUM"), "\$1 * \$2")
        s = s.replace(Regex("(?:раздели|разделить|подели|поделить)\\s+$NUM\\s+на\\s+$NUM"), "\$1 / \$2")
        s = s.replace(Regex("(?:вычти|вычесть)\\s+$NUM\\s+из\\s+$NUM"), "\$2 - \$1")
        s = s.replace(Regex("(?:прибавь|прибавить|добавь)\\s+$NUM\\s+к\\s+$NUM"), "\$2 + \$1")
        s = s.replace(Regex("(?:сложи|сложить)\\s+$NUM\\s+и\\s+$NUM"), "\$1 + \$2")

        // «5 умножить на 3», «10 разделить на 2», «плюс», «минус»
        s = s.replace(Regex("(?:помножить|умножить|умножь|помножь|умноженное)\\s+на"), " * ")
        s = s.replace(Regex("(?:разделить|поделить|делить|деленное)\\s+на"), " / ")
        s = s.replace(Regex("(?<![а-я])(?:плюс|прибавить|сложить)(?![а-я])"), " + ")
        s = s.replace(Regex("(?<![а-я])(?:минус|отнять|вычесть)(?![а-я])"), " - ")
        s = s.replace(Regex("остаток\\s+от\\s+деления|по\\s+модулю"), " % ")

        // «2 х 3»
        s = s.replace(Regex("(?<=\\d)\\s*[хx]\\s*(?=\\d)"), " * ")

        return s
    }

    private class Parser(private val s: String) {

        private var pos = 0

        fun parse(): BigDecimal {
            val result = expression()
            skip()
            if (pos != s.length) throw IllegalArgumentException("Unexpected token")
            return result
        }

        private fun expression(): BigDecimal {
            var v = term()
            while (true) {
                skip()
                if (eat('+')) {
                    v = v.add(term(), mc)
                } else if (eat('-')) {
                    v = v.subtract(term(), mc)
                } else {
                    return v
                }
            }
        }

        private fun term(): BigDecimal {
            var v = factor()
            while (true) {
                skip()
                if (eat('*')) {
                    v = v.multiply(factor(), mc)
                } else if (eat('/')) {
                    val d = factor()
                    if (d.signum() == 0) throw DivisionByZero()
                    v = v.divide(d, mc)
                } else if (eat('%')) {
                    val d = factor()
                    if (d.signum() == 0) throw DivisionByZero()
                    v = v.remainder(d, mc)
                } else {
                    return v
                }
            }
        }

        // унарный минус слабее степени: -2^2 = -4
        private fun factor(): BigDecimal {
            skip()
            if (eat('+')) return factor()
            if (eat('-')) return factor().negate()
            return power()
        }

        private fun power(): BigDecimal {
            val base = atom()
            skip()
            if (eat('^')) {
                val e = factor()
                return pow(base, e)
            }
            return base
        }

        private fun atom(): BigDecimal {
            skip()
            if (eat('√')) {
                val v = atom()
                if (v.signum() < 0) throw NegativeRoot()
                return BigDecimal(Math.sqrt(v.toDouble()), mc)
            }
            if (eat('(')) {
                val v = expression()
                skip()
                if (!eat(')')) throw IllegalArgumentException("Missing )")
                return v
            }
            val start = pos
            while (pos < s.length && (s[pos].isDigit() || s[pos] == '.')) pos++
            if (start == pos) throw IllegalArgumentException("Number expected")
            return BigDecimal(s.substring(start, pos), mc)
        }

        private fun pow(base: BigDecimal, e: BigDecimal): BigDecimal {
            val exp: Int? = try {
                e.intValueExact()
            } catch (ex: ArithmeticException) {
                null
            }

            if (exp != null) {
                if (kotlin.math.abs(exp) > 1000) throw TooBig()
                if (exp >= 0) return base.pow(exp, mc)
                if (base.signum() == 0) throw DivisionByZero()
                return BigDecimal.ONE.divide(base.pow(-exp, mc), mc)
            }

            if (base.signum() < 0) throw IllegalArgumentException("Negative base")
            val d = Math.pow(base.toDouble(), e.toDouble())
            if (d.isNaN() || d.isInfinite()) throw TooBig()
            return BigDecimal(d, mc)
        }

        private fun skip() {
            while (pos < s.length && s[pos].isWhitespace()) pos++
        }

        private fun eat(c: Char): Boolean {
            if (pos < s.length && s[pos] == c) {
                pos++
                return true
            }
            return false
        }
    }
}

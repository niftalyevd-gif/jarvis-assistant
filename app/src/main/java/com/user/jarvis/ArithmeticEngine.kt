
package com.user.jarvis

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

object ArithmeticEngine {

    private val mc = MathContext(16, RoundingMode.HALF_UP)

    private val numberWords = mapOf(
        "ноль" to "0",
        "один" to "1", "одна" to "1", "одно" to "1",
        "два" to "2", "две" to "2",
        "три" to "3", "четыре" to "4",
        "пять" to "5", "шесть" to "6",
        "семь" to "7", "восемь" to "8",
        "девять" to "9", "десять" to "10",
        "одиннадцать" to "11", "двенадцать" to "12",
        "тринадцать" to "13", "четырнадцать" to "14",
        "пятнадцать" to "15", "шестнадцать" to "16",
        "семнадцать" to "17", "восемнадцать" to "18",
        "девятнадцать" to "19", "двадцать" to "20",
        "тридцать" to "30", "сорок" to "40",
        "пятьдесят" to "50", "шестьдесят" to "60",
        "семьдесят" to "70", "восемьдесят" to "80",
        "девяносто" to "90", "сто" to "100",
        "двести" to "200", "триста" to "300",
        "четыреста" to "400", "пятьсот" to "500",
        "тысяча" to "1000", "тысячи" to "1000",
        "тысяч" to "1000"
    )

    fun tryCalculate(raw: String): String? {
        var s = raw.lowercase().replace(',', '.')

        val words = numberWords.keys.sortedByDescending { it.length }

        for (word in words) {
            s = s.replace(
                Regex("(?<![а-я])${Regex.escape(word)}(?![а-я])"),
                numberWords[word]!!
            )
        }

        s = s.replace(
            Regex("умножить\\s+на|умножь\\s+на|помножить\\s+на"),
            " * "
        )

        s = s.replace(
            Regex("разделить\\s+на|делить\\s+на|поделить\\s+на"),
            " / "
        )

        s = s.replace(
            Regex("плюс|прибавить|прибавь|сложить|сумма"),
            " + "
        )

        s = s.replace(
            Regex("минус|вычесть|вычти"),
            " - "
        )

        s = s.replace(
            Regex("остаток\\s+от\\s+деления|по\\s+модулю"),
            " % "
        )

        s = s.replace(
            Regex("степень|в\\s+степени"),
            " ^ "
        )

        s = s.replace(
            Regex("сколько\\s+(будет|это|получится)?|посчитай|вычисли|рассчитай|реши|ответ|джарвис|пожалуйста"),
            " "
        )

        s = s.replace(Regex("\\s+"), " ").trim()

        if (!Regex("\\d").containsMatchIn(s)) return null

        if (!Regex("^[0-9+*/%().^\\-\\s]+$").matches(s)) {
            return null
        }

        return try {
            val parser = Parser(s)
            val value = parser.parse()

            if (!value.toDouble().isFinite()) {
                return "Результат не является конечным числом."
            }

            val formatted = value.stripTrailingZeros().toPlainString()

            "Получается $formatted."

        } catch (e: ArithmeticException) {
            "На ноль делить нельзя."
        } catch (e: Exception) {
            null
        }
    }

    private class Parser(private val input: String) {

        private var pos = 0

        fun parse(): BigDecimal {
            val result = expression()
            skip()

            if (pos != input.length) {
                throw IllegalArgumentException("Unexpected token")
            }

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
            var v = power()

            while (true) {
                skip()

                if (eat('*')) {
                    v = v.multiply(power(), mc)

                } else if (eat('/')) {
                    val d = power()

                    if (d.compareTo(BigDecimal.ZERO) == 0) {
                        throw ArithmeticException("division by zero")
                    }

                    v = v.divide(d, mc)

                } else if (eat('%')) {
                    val d = power()

                    if (d.compareTo(BigDecimal.ZERO) == 0) {
                        throw ArithmeticException("division by zero")
                    }

                    v = v.remainder(d, mc)

                } else {
                    return v
                }
            }
        }

        private fun power(): BigDecimal {
            val base = unary()

            skip()

            if (eat('^')) {
                val exp = unary().intValueExact()

                if (kotlin.math.abs(exp) > 1000) {
                    throw IllegalArgumentException("Exponent too large")
                }

                if (exp >= 0) {
                    return base.pow(exp, mc)
                }

                if (base.compareTo(BigDecimal.ZERO) == 0) {
                    throw ArithmeticException("division by zero")
                }

                return BigDecimal.ONE.divide(
                    base.pow(-exp, mc),
                    mc
                )
            }

            return base
        }

        private fun unary(): BigDecimal {
            skip()

            if (eat('+')) return unary()

            if (eat('-')) return unary().negate(mc)

            if (eat('(')) {
                val v = expression()

                skip()

                if (!eat(')')) {
                    throw IllegalArgumentException("Missing )")
                }

                return v
            }

            val start = pos

            while (
                pos < input.length &&
                (input[pos].isDigit() || input[pos] == '.')
            ) {
                pos++
            }

            if (start == pos) {
                throw IllegalArgumentException("Number expected")
            }

            return BigDecimal(input.substring(start, pos), mc)
        }

        private fun skip() {
            while (pos < input.length && input[pos].isWhitespace()) {
                pos++
            }
        }

        private fun eat(c: Char): Boolean {
            if (pos < input.length && input[pos] == c) {
                pos++
                return true
            }

            return false
        }
    }
}

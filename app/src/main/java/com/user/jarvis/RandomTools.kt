package com.user.jarvis

import kotlin.random.Random

/**
 * Случайные инструменты: число, монетка, кубик.
 * Вызывается из JarvisCore.
 */
object RandomTools {

    fun tryHandle(lower: String, rude: Boolean): String? {
        val l = lower.trim()

        // Монетка
        if (l.contains("монетк") || l.contains("орёл") || l.contains("орел") || l.contains("решк") ||
            l.contains("подбрось монету") || l.contains("подкинь монету") || l.contains("брось монету")) {
            val side = if (Random.nextBoolean()) "орёл" else "решка"
            return if (rude) "Выпало: $side. Удачи, если веришь в это." else "Выпало: $side."
        }

        // Кубик (1–6 или несколько)
        if (l.contains("кубик") || l.contains("кости") || l.contains("брось кубик") || l.contains("кинь кубик")) {
            val count = Regex("(\\d+)\\s*кубик").find(l)?.groupValues?.get(1)?.toIntOrNull()
                ?: if (l.contains("два") || l.contains("двое")) 2
                else if (l.contains("три")) 3
                else 1
            val safeCount = count.coerceIn(1, 6)
            val results = (1..safeCount).map { Random.nextInt(1, 7) }
            val sum = results.sum()
            val text = if (safeCount == 1) "Выпало $sum."
            else "Кубики: ${results.joinToString(", ")}. Сумма: $sum."
            return if (rude) "$text Дальше сам разбирайся." else text
        }

        // Случайное число
        if (l.contains("случайное число") || l.contains("рандом") || l.contains("рандомное") ||
            l.contains("загадай число") || l.contains("назови число") || l.contains("выбери число")) {

            // «от 1 до 100», «от десяти до пятидесяти»
            val range = Regex("от\\s+(\\d+)\\s+до\\s+(\\d+)").find(l)
            if (range != null) {
                val a = range.groupValues[1].toInt()
                val b = range.groupValues[2].toInt()
                if (a < b) {
                    val n = Random.nextInt(a, b + 1)
                    return if (rude) "Выпало $n. Удачи." else "Случайное число: $n."
                }
            }

            // По умолчанию 1–100
            val n = Random.nextInt(1, 101)
            return if (rude) "Держи: $n." else "Случайное число от 1 до 100: $n."
        }

        return null
    }
}

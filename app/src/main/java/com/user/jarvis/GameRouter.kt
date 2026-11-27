package com.user.jarvis

object GameRouter {
    private val triggers = listOf(
        "корабли", "морской бой", "сыграем в бой", "поиграем в корабли",
        "загадк", "проверь меня",
        "поспорим", "давай поспорим", "ты не прав",
        "угадай число", "игра в числа", "числа", "больше меньше",
        "кости", "в кости", "кубики", "брось кости"
    )

    // true, если идёт игра или фраза её запускает: тогда отвечает старый движок
    fun isGameTurn(text: String): Boolean {
        val lower = text.lowercase().trim()
        if (OfflineDialogEngine.mode != "chat") return true
        if (OfflineDialogEngine.lastTopic == "riddle_wait") return true
        return triggers.any { lower.contains(it) }
    }
}

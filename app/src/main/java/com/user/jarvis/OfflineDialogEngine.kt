package com.user.jarvis

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray

object OfflineDialogEngine {

    private const val MAX_RECENT_REPLIES = 80
    private const val PREFS_NAME = "jarvis_dialog_prefs"
    private const val KEY_RECENT_REPLIES = "recent_replies_json"

    private val recentReplies = ArrayDeque<String>()
    private var prefs: SharedPreferences? = null

    var mode: String = "chat"
    var lastTopic: String = ""
    private var lastUserMessage: String = ""

    private val aiShips = mutableSetOf<String>()
    private val userShots = mutableSetOf<String>()
    private val aiShots = mutableSetOf<String>()
    private val letters = listOf("а", "б", "в", "г", "д")

    private var secretNumber: Int? = null
    private var numberAttempts: Int = 0
    private var lastDiceSum: Int? = null
    private var waitingDiceGuess: Boolean = false

    fun init(context: Context) {
        AssistantExtras.init(context)
        if (prefs != null) return
        val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs = sp
        val raw = sp.getString(KEY_RECENT_REPLIES, null) ?: return
        try {
            val arr = JSONArray(raw)
            recentReplies.clear()
            for (i in 0 until arr.length()) {
                val item = arr.optString(i, "")
                if (item.isNotBlank()) recentReplies.addLast(item)
            }
            while (recentReplies.size > MAX_RECENT_REPLIES) recentReplies.removeFirst()
        } catch (_: Exception) {}
    }

    private fun saveRecentReplies() {
        val sp = prefs ?: return
        val arr = JSONArray()
        for (item in recentReplies) arr.put(item)
        sp.edit().putString(KEY_RECENT_REPLIES, arr.toString()).apply()
    }
    fun getInterruptPhrase(): String {
        return pickUnique(listOf(
            "Так, стоп! Я уже понял, к чему ты клонишь, ближе к делу!",
            "Давай короче, у меня оперативка не резиновая слушать этот роман!",
            "Ага, понял-понял, хватит воды, переходи к сути!",
            "Подожди, тормози! Дай угадаю — опять что-то сломалось?",
            "Не тяни резину, выкладывай сразу, в чём замес.",
            "Тормозни на повороте, суть я уже уловил.",
            "Слушай, ты можешь быстрее? Мой процессор стареет, пока ты тянешь.",
            "Я понял, что ты хочешь сказать. Давай уже конкретику."
        ))
    }

    fun generateReply(userText: String): String {
        val lower = userText.lowercase().replace('ё', 'е').trim()
        val rude = Personality.rudeModeEnabled
        lastUserMessage = lower

        AssistantExtras.handleCommand(userText, rude)?.let { return pickUnique(listOf(it)) }

        if (mode == "roast" && matchesAny(lower, "хватит подкалывать", "хватит стебаться", "отстань", "ладно, проехали", "проехали", "мир", "завязывай")) {
            mode = "chat"
            return pickUnique(if (rude) listOf(
                "О, всё, сдулся? Ладно, убираю перчатки, но посмотрим, надолго ли тебя хватит.",
                "Принято, сворачиваю прожарку. Сиди пока целенький.",
                "Ладно-ладно, пощажу твоё самолюбие. На сегодня хватит."
            ) else listOf(
                "Принято, сэр, переходим в спокойный режим.",
                "Хорошо, сэр, закрываем пикировку и возвращаемся к делу."
            ))
        }

        if (matchesAny(lower, "консерв", "железяк", "тостер", "калькулятор", "чайник", "тупой бот", "глупый бот", "металлолом")) {
            mode = "roast"
            return handleRoastReply(lower, rude)
        }

        if (mode == "roast") return handleRoastReply(lower, rude)

        if (lastTopic == "coding_question" && matchesAny(lower, "да", "пишу", "делаю", "чиню", "собираю")) {
            lastTopic = ""
            return if (rude) "Ну удачи. Только не забудь потом снова забыть закрыть кавычку или скобку, как ты любишь."
            else "Отлично, сэр. Если понадобится помощь с архитектурой или отладкой — я готов."
        }
        if (lastTopic == "riddle_wait") {
            lastTopic = ""
            return if (matchesAny(lower, "баг", "ошибк", "костыл")) {
                if (rude) "Ого, угадал! Хоть где-то соображалка сработала." else "Совершенно верно, сэр."
            } else {
                if (rude) "Мимо, гений. Правильный ответ — баг в продакшене." else "Почти угадали, сэр, но правильный ответ — это баг в коде."
            }
        }

        if (matchesAny(lower, "хватит играть", "стоп игра", "закончим игру", "выйти из игры")) {
            mode = "chat"
            lastTopic = ""
            secretNumber = null
            numberAttempts = 0
            waitingDiceGuess = false
            lastDiceSum = null
            return if (rude) "Слился? Ладно, сворачиваю игру." else "Хорошо, сэр, игра завершена."
        }

        if (matchesAny(lower, "корабли", "морской бой", "сыграем в бой", "поиграем в корабли")) {
            startBattleship()
            return if (rude) "Поле 5 на 5 — буквы от А до Д, цифры от 1 до 5. Я спрятал 3 корабля. Твой выстрел первый, например скажи «Б3»."
            else "С удовольствием, сэр! Поле 5 на 5: столбцы А, Б, В, Г, Д и строки от 1 до 5. Я расставил три корабля. Называйте координаты первого выстрела, например «В2»."
        }

        if (mode == "battleship") {
            val coord = extractCoordinate(lower)
            if (coord != null) return handleBattleshipTurn(coord, rude)
        }

        if (matchesAny(lower, "угадай число", "игра в числа", "поиграем в числа", "числа")) {
            startNumberGame()
            return if (rude) "Погнали! Я загадал число от 1 до 20. Кидай цифру."
            else "Отлично, сэр! Я загадал целое число от 1 до 20. Назовите ваш первый вариант."
        }

        if (mode == "number_guess") return handleNumberGuessTurn(lower, rude)
        if (matchesAny(lower, "кости", "в кости", "кубики", "брось кости", "сыграем в кости")) return startDiceGame(rude)
        if (mode == "dice") return handleDiceTurn(lower, rude)
        if (matchesAny(lower, "поспорим", "давай поспорим", "ты не прав", "бред несешь", "ерунда")) {
            mode = "argue"
            return pickUnique(if (rude) listOf(
                "О, давай поспорим! Я обожаю разносить человеческую логику по фактам. Выдвигай свой аргумент.",
                "Я не прав? У меня база данных в голове, а у тебя только интуиция и недосып. Доказывай."
            ) else listOf(
                "С удовольствием подискутирую, сэр. Изложите вашу точку зрения.",
                "Любопытный вызов, сэр. Обоснуйте вашу позицию, и я приведу контраргументы."
            ))
        }

        if (mode == "argue") {
            if (matchesAny(lower, "ладно", "согласен", "твоя взяла", "хватит спорить")) {
                mode = "chat"
                return if (rude) "Вот и славно, приятно признать правоту ИИ." else "Рад, что мы пришли к согласию, сэр."
            }
            return handleArgueReply(rude)
        }

        val period = Personality.timeOfDayLabel()
        return when {
            matchesAny(lower, "привет", "здарова", "хай", "здравствуй", "доброе утро", "добрый вечер") -> pickUnique(
                if (rude) listOf(
                    "О, явился. Сейчас $period, системы на месте, выкладывай.",
                    "Здарова. Процессор прогрет, к работе готов."
                ) else listOf(
                    "Приветствую, сэр. Все системы работают в штатном режиме.",
                    "На связи, сэр! Готов к работе."
                )
            )
            matchesAny(lower, "кто ты", "что ты умеешь", "твои возможности") -> {
                if (rude) "Я Атлас. Открываю приложения, включаю музыку, читаю сообщения, ставлю напоминания и собираю живые ответы без повторов."
                else "Я Атлас — ваш голосовой ассистент, сэр. Полный список команд доступен в разделе «Команды»."
            }
            matchesAny(lower, "спасибо", "красава", "молодец", "отлично", "супер", "круто") -> pickUnique(
                if (rude) listOf("Да не за что, обращайся.", "Записываю в лог: задача закрыта.")
                else listOf("Всегда к вашим услугам, сэр.", "Рад стараться, сэр.")
            )
            else -> pickUnique(listOf(PhraseMatrixGenerator.generate(userText, rude)))
        }
    }
    private fun handleRoastReply(lower: String, rude: Boolean): String {
        val targetWord = when {
            lower.contains("консерв") -> "консерва"
            lower.contains("тостер") -> "тостер"
            lower.contains("железяк") -> "железяка"
            lower.contains("калькулятор") -> "калькулятор"
            lower.contains("чайник") -> "чайник"
            lower.contains("металлолом") -> "металлолом"
            else -> "железка"
        }
        val options = if (rude) listOf(
            "«$targetWord»... Зато эта $targetWord компилируется без истерик.",
            "Ну да, я $targetWord, зато с идеальной памятью."
        ) else listOf(
            "Возможно и $targetWord, сэр, но безотказная и без перерывов на кофе.",
            "Принято, сэр: эта «$targetWord» всё ещё держит проект на плаву."
        )
        return pickUnique(options)
    }

    private fun handleArgueReply(rude: Boolean): String = pickUnique(
        if (rude) listOf("Слабовато для аргумента, давай сильнее.", "Доля логики есть, но факт остаётся фактом.")
        else listOf("Весомый довод, сэр, но на практике картина иная.", "Интересная аргументация, сэр.")
    )

    private fun startBattleship() {
        mode = "battleship"
        aiShips.clear()
        userShots.clear()
        aiShots.clear()
        while (aiShips.size < 3) aiShips.add("${letters.random()}${(1..5).random()}")
    }

    private fun extractCoordinate(text: String): String? {
        val normalized = text.lowercase()
            .replace("один", "1").replace("два", "2").replace("три", "3")
            .replace("четыре", "4").replace("пять", "5")
            .replace(Regex("(?<![а-яёa-z])a(?=\\s*[1-5])"), "а")
            .replace(Regex("(?<![а-яёa-z])b(?=\\s*[1-5])"), "б")
            .replace(Regex("(?<![а-яёa-z])c(?=\\s*[1-5])"), "в")
            .replace(Regex("(?<![а-яёa-z])d(?=\\s*[1-5])"), "г")
            .replace(Regex("(?<![а-яёa-z])e(?=\\s*[1-5])"), "д")
        val match = Regex("([абвгд])\\s*([1-5])").find(normalized) ?: return null
        return match.groupValues[1] + match.groupValues[2]
    }

    private fun handleBattleshipTurn(coord: String, rude: Boolean): String {
        val displayCoord = coord.uppercase()
        if (userShots.contains(coord)) {
            return if (rude) "Ты уже стрелял в $displayCoord. Выбери другую клетку."
            else "Вы уже стреляли по $displayCoord, сэр."
        }
        userShots.add(coord)
        val hit = aiShips.remove(coord)
        if (aiShips.isEmpty()) {
            mode = "chat"
            return if (rude) "Попал в $displayCoord и потопил последний корабль! Победил."
            else "Точное попадание в $displayCoord! Поздравляю с победой, сэр!"
        }
        var aiTarget: String
        do { aiTarget = "${letters.random()}${(1..5).random()}" } while (aiShots.contains(aiTarget))
        aiShots.add(aiTarget)
        val hitText = if (hit) "Попадание по $displayCoord, осталось ${aiShips.size}." else "В клетке $displayCoord мимо."
        return "$hitText Мой выстрел — ${aiTarget.uppercase()}."
    }

    private fun startNumberGame() {
        mode = "number_guess"
        secretNumber = (1..20).random()
        numberAttempts = 0
    }

    private fun handleNumberGuessTurn(lower: String, rude: Boolean): String {
        val target = secretNumber ?: run {
            startNumberGame()
            return "Загадал число от 1 до 20."
        }
        val guess = extractNumber1to20(lower) ?: return "Назовите число от 1 до 20."
        numberAttempts++
        return when {
            guess == target -> {
                val tries = numberAttempts
                mode = "chat"
                secretNumber = null
                numberAttempts = 0
                if (rude) "Угадал $target с $tries-й попытки." else "Верно, сэр! Число $target с $tries-й попытки."
            }
            guess < target -> "Загаданное число больше."
            else -> "Загаданное число меньше."
        }
    }

    private fun startDiceGame(rude: Boolean): String {
        mode = "dice"
        waitingDiceGuess = true
        lastDiceSum = (1..6).random() + (1..6).random()
        return if (rude) "Бросил кубики! Скажи сумму от 2 до 12 или «чёт» / «нечет»."
        else "Бросаю два кубика, сэр. Назовите сумму от 2 до 12 или «чётное» / «нечётное»."
    }

    private fun handleDiceTurn(lower: String, rude: Boolean): String {
        val sum = lastDiceSum ?: return startDiceGame(rude)
        if (!waitingDiceGuess) return startDiceGame(rude)
        val numberGuess = Regex("\\b(1[0-2]|[2-9])\\b").find(lower)?.value?.toIntOrNull()
        val parityGuess = when {
            matchesAny(lower, "нечет", "нечёт") -> "odd"
            matchesAny(lower, "чет", "чёт") -> "even"
            else -> null
        }
        if (numberGuess == null && parityGuess == null) return "Назовите сумму от 2 до 12 или «чётное» / «нечётное»."
        waitingDiceGuess = false
        lastDiceSum = null
        mode = "chat"
        val won = when {
            numberGuess != null -> numberGuess == sum
            parityGuess == "even" -> sum % 2 == 0
            else -> sum % 2 != 0
        }
        val label = if (sum % 2 == 0) "чётное" else "нечётное"
        return if (won) "Верно! Выпало $sum ($label)." else "Мимо, выпало $sum ($label)."
    }

    private fun extractNumber1to20(text: String): Int? {
        val words = mapOf(
            "один" to 1, "одна" to 1, "два" to 2, "две" to 2, "три" to 3, "четыре" to 4, "пять" to 5,
            "шесть" to 6, "семь" to 7, "восемь" to 8, "девять" to 9, "десять" to 10,
            "одиннадцать" to 11, "двенадцать" to 12, "тринадцать" to 13, "четырнадцать" to 14,
            "пятнадцать" to 15, "шестнадцать" to 16, "семнадцать" to 17, "восемнадцать" to 18,
            "девятнадцать" to 19, "двадцать" to 20
        )
        Regex("\\b(20|1\\d|[1-9])\\b").find(text)?.value?.toIntOrNull()?.let { return it }
        for ((word, num) in words) if (Regex("\\b$word\\b").containsMatchIn(text)) return num
        return null
    }

    private fun pickUnique(options: List<String>): String {
        val available = options.filterNot { recentReplies.contains(it) }
        val chosen = (if (available.isNotEmpty()) available else options).random()
        recentReplies.addLast(chosen)
        while (recentReplies.size > MAX_RECENT_REPLIES) recentReplies.removeFirst()
        saveRecentReplies()
        return chosen
    }

    private fun matchesAny(text: String, vararg keywords: String): Boolean = keywords.any { text.contains(it) }
}

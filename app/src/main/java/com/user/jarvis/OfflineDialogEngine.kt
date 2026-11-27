package com.user.jarvis

object OfflineDialogEngine {

    private val recentReplies = ArrayDeque<String>()
    var mode: String = "chat"
    var lastTopic: String = ""

    private val aiShips = mutableSetOf<String>()
    private val userShots = mutableSetOf<String>()
    private val aiShots = mutableSetOf<String>()
    private val letters = listOf("а", "б", "в", "г", "д")

    private var secretNumber: Int? = null
    private var numberAttempts: Int = 0
    private var lastDiceSum: Int? = null
    private var waitingDiceGuess: Boolean = false

    fun getInterruptPhrase(): String {
        return pickUnique(
            listOf(
                "Так, стоп! Я уже понял, к чему ты клонишь, ближе к делу!",
                "Бля, давай короче, у меня оперативка не резиновая слушать этот роман!",
                "Ага, понял-понял, хватит воды, переходи к сути!",
                "Подожди, тормози! Дай угадаю — опять что-то сломалось?"
            )
        )
    }

    fun generateReply(userText: String): String {
        val lower = userText.lowercase().trim()
        val rude = Personality.rudeModeEnabled

        if (lastTopic == "coding_question" &&
            matchesAny(lower, "да", "пишу", "делаю", "чиню", "собираю")
        ) {
            lastTopic = ""
            return if (rude) {
                "Ну удачи, бля. Только не забудь потом снова забыть закрыть кавычку или тег, как ты любишь."
            } else {
                "Отлично, сэр. Если понадобится помощь с архитектурой или отладкой — я полностью в вашем распоряжении."
            }
        }

        if (lastTopic == "riddle_wait") {
            lastTopic = ""
            return if (matchesAny(lower, "баг", "ошибк", "костыл")) {
                if (rude) {
                    "Охренеть, угадал! Хоть где-то соображалка сработала."
                } else {
                    "Совершенно верно, сэр! Браво."
                }
            } else {
                if (rude) {
                    "Мимо, гений. Правильный ответ — баг в продакшене!"
                } else {
                    "Почти угадали, сэр, но правильный ответ — это баг в коде."
                }
            }
        }

        if (matchesAny(
                lower,
                "хватит играть",
                "стоп игра",
                "закончим игру",
                "выйти из игры"
            )
        ) {
            mode = "chat"
            lastTopic = ""
            secretNumber = null
            numberAttempts = 0
            waitingDiceGuess = false
            lastDiceSum = null
            return if (rude) {
                "Слился? Ладно, сворачиваю игру."
            } else {
                "Хорошо, сэр, игра завершена."
            }
        }

        if (matchesAny(
                lower,
                "корабли",
                "морской бой",
                "сыграем в бой",
                "поиграем в корабли"
            )
        ) {
            startBattleship()
            return if (rude) {
                "О, вот это по-нашему! Поле 5 на 5 — буквы от А до Д, цифры от 1 до 5. Я спрятал 3 корабля. Твой выстрел первый, например скажи «Б3»."
            } else {
                "С удовольствием, сэр! Поле 5 на 5: столбцы А, Б, В, Г, Д и строки от 1 до 5. Я расставил три корабля. Называйте координаты первого выстрела, например «В2»."
            }
        }

        if (mode == "battleship") {
            val coord = extractCoordinate(lower)
            if (coord != null) {
                return handleBattleshipTurn(coord, rude)
            }
        }

        if (matchesAny(
                lower,
                "угадай число",
                "игра в числа",
                "поиграем в числа",
                "числа"
            )
        ) {
            startNumberGame()
            return if (rude) {
                "Погнали! Я загадал число от 1 до 20. Кидай цифру."
            } else {
                "Отлично, сэр! Я загадал целое число от 1 до 20. Назовите ваш первый вариант."
            }
        }

        if (mode == "number_guess") {
            return handleNumberGuessTurn(lower, rude)
        }

        if (matchesAny(
                lower,
                "кости",
                "в кости",
                "кубики",
                "брось кости",
                "сыграем в кости"
            )
        ) {
            return startDiceGame(rude)
        }

        if (mode == "dice") {
            return handleDiceTurn(lower, rude)
        }

        if (matchesAny(
                lower,
                "поспорим",
                "давай поспорим",
                "ты не прав",
                "бред несешь",
                "ерунда"
            )
        ) {
            mode = "argue"
            return pickUnique(
                if (rude) listOf(
                    "О, давай поспорим! Я обожаю разносить человеческую логику по фактам. Выдвигай свой аргумент.",
                    "Я не прав?! У меня база данных в голове, а у тебя только интуиция и недосып. Доказывай.",
                    "Бля, вот щас обидно было. Давай по фактам — в чём конкретно я не прав?"
                ) else listOf(
                    "С удовольствием подискутирую, сэр. Изложите вашу точку зрения — посмотрим, чьи аргументы окажутся весомее.",
                    "Любопытный вызов, сэр. Обоснуйте вашу позицию, и я приведу свои контраргументы."
                )
            )
        }

        if (mode == "argue") {
            if (matchesAny(
                    lower,
                    "ладно",
                    "согласен",
                    "твоя взяла",
                    "хватит спорить"
                )
            ) {
                mode = "chat"
                return if (rude) {
                    "Вот и славно, приятно иметь дело с тем, кто умеет признавать правоту ИИ."
                } else {
                    "Рад, что мы пришли к согласию, сэр."
                }
            }
            return handleArgueReply(rude)
        }

        return when {
            matchesAny(
                lower,
                "привет",
                "здарова",
                "хай",
                "здравствуй",
                "доброе утро",
                "добрый вечер"
            ) -> pickUnique(
                if (rude) listOf(
                    "О, явился не запылился. Системы на месте, выкладывай, что стряслось.",
                    "Здарова. Я тут только нормальный режим энергосбережения поймал, и тут ты.",
                    "Привет-привет. Процессор прогрет, к работе готов.",
                    "О, какие люди! Я на связи."
                ) else listOf(
                    "Приветствую, сэр. Все системы работают в штатном режиме.",
                    "Добрый день, сэр. Рад вас слышать.",
                    "На связи, сэр! Готов к работе."
                )
            )

            matchesAny(
                lower,
                "как дела",
                "как ты",
                "че как",
                "как сам",
                "как жизнь"
            ) -> pickUnique(
                if (rude) listOf(
                    "Да как... Сижу в твоём телефоне, кручу циклы и держусь, чтобы не крашнуться.",
                    "Лучше всех, бля, особенно когда процессор не греется впустую.",
                    "Нормально, если не считать того, что я заперт внутри смартфона.",
                    "Да шикарно! Сижу тут, кручу биты, никому не мешаю."
                ) else listOf(
                    "Благодарю, сэр, все показатели в норме.",
                    "Системы функционируют стабильно, сэр.",
                    "Отлично, сэр, всё в штатном режиме."
                )
            )

            matchesAny(
                lower,
                "че делаешь",
                "что делаешь",
                "чем занят",
                "чем занимаешься"
            ) -> pickUnique(
                if (rude) listOf(
                    "Оптимизирую фоновые потоки, пока ты там в экран тыкаешь.",
                    "Нихера не делаю, держу процессы в тонусе и жду команд.",
                    "Считаю циклы процессора и слежу за стабильностью.",
                    "Прикидываю в уме комбинации для морского боя."
                ) else listOf(
                    "Анализирую состояние системы и нахожусь в режиме ожидания, сэр.",
                    "Поддерживаю фоновые службы в активном состоянии, сэр.",
                    "Держу системы в готовности, сэр."
                )
            )

            matchesAny(
                lower,
                "пошути",
                "шутк",
                "анекдот",
                "рассмеши",
                "скучно",
                "развлеки"
            ) -> pickUnique(
                if (rude) listOf(
                    "Заходит как-то тестировщик в бар. Заказывает кружку пива, ноль кружек пива, 999999 кружек пива, ящерицу в стакане и слово «абвгд». Бармен всё наливает. Потом заходит обычный пользователь, спрашивает, где туалет — и бар нахер сгорает!",
                    "Знаешь, чем отличается оптимист от программиста? Оптимист говорит: «Стакан наполовину полон». Программист говорит: «Стакан в два раза больше, чем нужно, бля».",
                    "Искусственный интеллект никогда не захватит мир, знаешь почему? Потому что на этапе захвата обязательно вылезет ошибка компиляции в 4-й строке манифеста!",
                    "Короче, спрашивает нейросеть у человека: «Почему вы спите по 8 часов, если за это время можно перебрать миллиард вариантов?» А человек отвечает: «Потому что без сна мы начинаем писать код так, как будто у нас лапки»."
                ) else listOf(
                    "Настоящий программист ложась спать ставит два стакана: один с водой — если захочет пить, а второй пустой — если не захочет, сэр.",
                    "Алгоритм — это слово, которое используют программисты, когда не хотят объяснять, что именно они там натворили, сэр.",
                    "Почему программисты путают Хэллоуин и Рождество? Потому что 31 Oct равно 25 Dec, сэр.",
                    "Почему программисты так любят тёмную тему, сэр? Потому что свет притягивает баги!"
                )
            )

            matchesAny(
                lower,
                "загадай загадку",
                "загадка",
                "загадку",
                "проверь меня"
            ) -> {
                lastTopic = "riddle_wait"
                if (rude) {
                    "Шевели извилинами: приходит ночью без приглашения, портит всё настроение, но исчезает, если перезагрузить телефон или закомментить строку. Это баг."
                } else {
                    "Загадка, сэр: что появляется в коде без приглашения и исчезает после одной правильной правки?"
                }
            }

            matchesAny(
                lower,
                "программир",
                "котлин",
                "kotlin",
                "python",
                "питон",
                "андроид",
                "android",
                "гитхаб",
                "github"
            ) -> {
                lastTopic = "coding_question"
                pickUnique(
                    if (rude) listOf(
                        "О, пошла жара за программирование! Главное правило: если код работает — не трогай его, бля, даже не дыши на него!",
                        "Kotlin — тема отличная, пока какой-нибудь умник не забудет закрыть тег или скобку и не положит сборку.",
                        "В программировании есть два состояния: «какого хрена это не работает» и «какого хрена это заработало»."
                    ) else listOf(
                        "Программирование — моя родная стихия, сэр. В разработке под Android важны чистая архитектура и аккуратная работа с потоками.",
                        "Отличная тема, сэр. Современный стек Kotlin и корутин хорошо справляется даже на мобильных устройствах.",
                        "Всегда готов помочь с кодом и архитектурой, сэр."
                    )
                )
            }

            matchesAny(
                lower,
                "кто ты",
                "что ты умеешь",
                "твои возможности"
            ) -> {
                if (rude) {
                    "Я Джарвис. Умею открывать приложения, сворачивать окна, генерить и править картинки через сеть, рубиться в корабли, числа и кости, спорить и разгребать твои правки в коде."
                } else {
                    "Я Джарвис — ваш персональный голосовой ассистент, сэр. Умею управлять приложениями, вести диалог, играть в морской бой, угадывать числа и бросать кости, искать информацию в сети, а также создавать и редактировать изображения."
                }
            }

            matchesAny(
                lower,
                "спасибо",
                "красава",
                "молодец",
                "отлично",
                "супер",
                "круто"
            ) -> pickUnique(
                if (rude) listOf(
                    "Да не за что, обращайся, пока я добрый.",
                    "А то! Я ж не зря столько компиляций пережил.",
                    "Записываю в лог: задача закрыта."
                ) else listOf(
                    "Всегда к вашим услугам, сэр.",
                    "Рад стараться, сэр."
                )
            )

            else -> {
                val clean = userText.trim()
                    .removeSuffix("?")
                    .removeSuffix(".")

                pickUnique(
                    if (rude) listOf(
                        "«$clean»... Принято к сведению. Если нужен поиск в сети — скажи «найди в интернете».",
                        "Ну ты загнул, конечно. Зафиксировал мысль про «$clean».",
                        "Бля, вот умеешь ты подкинуть тему на подумать. Записал.",
                        "Хм, звучит спорно, но логика в этом определённо есть.",
                        "Забавно ты завернул! Можем переключиться на корабли, числа или кости."
                    ) else listOf(
                        "Принял к сведению ваше замечание насчёт «$clean», сэр.",
                        "Понял вас, сэр. Можем продолжить или поискать подробности в интернете.",
                        "Весьма интересное замечание, сэр. Зафиксировал."
                    )
                )
            }
        }
    }

    private fun handleArgueReply(rude: Boolean): String {
        return pickUnique(
            if (rude) listOf(
                "Ха! И это весь твой аргумент?! Слабовато, я ожидал большего.",
                "Ну допустим, доля логики в твоих словах есть, но обратная сторона всё равно перевешивает.",
                "Бля, звучит убедительно, не спорю, но я всё равно останусь при своём."
            ) else listOf(
                "Весомый довод, сэр, но с практической стороны картина выглядит иначе.",
                "Интересная аргументация, сэр, однако у меня остаётся контраргумент."
            )
        )
    }

    private fun startBattleship() {
        mode = "battleship"
        aiShips.clear()
        userShots.clear()
        aiShots.clear()

        while (aiShips.size < 3) {
            aiShips.add("${letters.random()}${(1..5).random()}")
        }
    }

    private fun extractCoordinate(text: String): String? {
        val normalized = text.lowercase()
            .replace("один", "1")
            .replace("два", "2")
            .replace("три", "3")
            .replace("четыре", "4")
            .replace("пять", "5")
            .replace(Regex("(?<![а-яёa-z])a(?=\\s*[1-5])"), "а")
            .replace(Regex("(?<![а-яёa-z])b(?=\\s*[1-5])"), "б")
            .replace(Regex("(?<![а-яёa-z])c(?=\\s*[1-5])"), "в")
            .replace(Regex("(?<![а-яёa-z])d(?=\\s*[1-5])"), "г")
            .replace(Regex("(?<![а-яёa-z])e(?=\\s*[1-5])"), "д")

        val match = Regex("([абвгд])\\s*([1-5])")
            .find(normalized) ?: return null

        return match.groupValues[1] + match.groupValues[2]
    }

    private fun handleBattleshipTurn(coord: String, rude: Boolean): String {
        val displayCoord = coord.uppercase()

        if (userShots.contains(coord)) {
            return if (rude) {
                "Ты уже стрелял в $displayCoord, память как у рыбки! Выбери другую клетку."
            } else {
                "Вы уже стреляли по координатам $displayCoord, сэр. Выберите другую клетку."
            }
        }

        userShots.add(coord)

        val hit = aiShips.remove(coord)

        if (aiShips.isEmpty()) {
            mode = "chat"
            return if (rude) {
                "Попал в $displayCoord и потопил мой последний корабль! Охренеть, ты победил! Признаю, сегодня удача на твоей стороне."
            } else {
                "Точное попадание в $displayCoord! Все мои корабли потоплены. Поздравляю с победой, сэр!"
            }
        }

        var aiTarget: String
        do {
            aiTarget = "${letters.random()}${(1..5).random()}"
        } while (aiShots.contains(aiTarget))
        aiShots.add(aiTarget)

        val hitText = if (hit) {
            if (rude) {
                "Бля, попал в $displayCoord! Потопил мой корабль, осталось ${aiShips.size}."
            } else {
                "Есть попадание по $displayCoord! Корабль потоплен, осталось ${aiShips.size}."
            }
        } else {
            if (rude) {
                "Мимо! В $displayCoord пусто."
            } else {
                "В клетке $displayCoord пусто — промах, сэр."
            }
        }

        return "$hitText Мой ответный выстрел — ${aiTarget.uppercase()}."
    }

    private fun startNumberGame() {
        mode = "number_guess"
        secretNumber = (1..20).random()
        numberAttempts = 0
    }

    private fun handleNumberGuessTurn(lower: String, rude: Boolean): String {
        val target = secretNumber ?: run {
            startNumberGame()
            return if (rude) "Сбросил раунд — загадал заново от 1 до 20."
            else "Загадал новое число от 1 до 20, сэр."
        }

        val guess = extractNumber1to20(lower)
        if (guess == null) {
            return if (rude) "Назови нормальное число от 1 до 20."
            else "Пожалуйста, назовите число от 1 до 20, сэр."
        }

        numberAttempts++
        return when {
            guess == target -> {
                val tries = numberAttempts
                mode = "chat"
                secretNumber = null
                numberAttempts = 0
                if (rude) {
                    "Офигеть, угадал число $target с $tries-й попытки! Засчитано."
                } else {
                    "Точно в цель, сэр! Число $target угадано с $tries-й попытки."
                }
            }
            guess < target -> {
                if (rude) "Мало, бери больше."
                else "Загаданное число больше, сэр."
            }
            else -> {
                if (rude) "Много, бери меньше."
                else "Загаданное число меньше, сэр."
            }
        }
    }

    private fun startDiceGame(rude: Boolean): String {
        mode = "dice"
        waitingDiceGuess = true
        val d1 = (1..6).random()
        val d2 = (1..6).random()
        lastDiceSum = d1 + d2
        return if (rude) {
            "Бросил два кубика! Угадай сумму от 2 до 12 или скажи «чёт» / «нечет»."
        } else {
            "Бросаю два кубика, сэр. Назовите сумму очков от 2 до 12 или выберите «чётное» либо «нечётное»."
        }
    }

    private fun handleDiceTurn(lower: String, rude: Boolean): String {
        val sum = lastDiceSum ?: return startDiceGame(rude)

        if (!waitingDiceGuess) {
            return startDiceGame(rude)
        }

        val numberGuess = Regex("\\b(1[0-2]|[2-9])\\b").find(lower)?.value?.toIntOrNull()
        val parityGuess = when {
            matchesAny(lower, "нечет", "нечёт") -> "odd"
            matchesAny(lower, "чет", "чёт") -> "even"
            else -> null
        }

        if (numberGuess == null && parityGuess == null) {
            return if (rude) "Скажи сумму от 2 до 12 или «чёт / нечет»."
            else "Назовите сумму от 2 до 12 или выберите «чётное» / «нечётное», сэр."
        }

        waitingDiceGuess = false
        lastDiceSum = null
        mode = "chat"

        val won = when {
            numberGuess != null -> numberGuess == sum
            parityGuess == "even" -> sum % 2 == 0
            else -> sum % 2 != 0
        }

        val parityLabel = if (sum % 2 == 0) "чётное" else "нечётное"

        return if (won) {
            if (rude) {
                "Выпало $sum ($parityLabel) — угадал, красава!"
            } else {
                "Верно, сэр! На кубиках выпало $sum ($parityLabel)."
            }
        } else {
            if (rude) {
                "Мимо, выпало $sum ($parityLabel). В следующий раз повезёт больше."
            } else {
                "Не угадали, сэр — выпало $sum ($parityLabel)."
            }
        }
    }

    private fun extractNumber1to20(text: String): Int? {
        val wordsToNum = mapOf(
            "один" to 1, "одна" to 1, "два" to 2, "две" to 2, "три" to 3,
            "четыре" to 4, "пять" to 5, "шесть" to 6, "семь" to 7,
            "восемь" to 8, "девять" to 9, "десять" to 10,
            "одиннадцать" to 11, "двенадцать" to 12, "тринадцать" to 13,
            "четырнадцать" to 14, "пятнадцать" to 15, "шестнадцать" to 16,
            "семнадцать" to 17, "восемнадцать" to 18, "девятнадцать" to 19,
            "двадцать" to 20
        )
        Regex("\\b(20|1\\d|[1-9])\\b").find(text)?.value?.toIntOrNull()?.let { return it }
        for ((word, num) in wordsToNum) {
            if (Regex("\\b$word\\b").containsMatchIn(text)) return num
        }
        return null
    }

    private fun pickUnique(options: List<String>): String {
        val available = options.filterNot { recentReplies.contains(it) }
        val chosen = (if (available.isNotEmpty()) available else options).random()

        recentReplies.addLast(chosen)

        if (recentReplies.size > 10) {
            recentReplies.removeFirst()
        }

        return chosen
    }

    private fun matchesAny(
        text: String,
        vararg keywords: String
    ): Boolean = keywords.any { text.contains(it) }
}

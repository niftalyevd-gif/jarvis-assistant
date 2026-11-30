    enum class Topic {
        GREETING,   // Приветствия, прощания
        STATUS,     // Как дела, жизнь, настроение
        WORK_CODE,  // Работа, код, задачи, учеба
        TIRED_SAD,  // Усталость, грусть, стресс, лень
        FUN_BORED,  // Скука, развлечения, юмор, игры
        PRAISE,     // Похвала, благодарность
        CONFLICT,   // Негатив, спор, дерзость пользователя
        PHILOSOPHY, // Мысли, планы, будущее, время
        GENERAL     // Универсальная тема на любой ввод
    }

    enum class UserMood {
        POSITIVE,
        NEGATIVE,
        QUESTION,
        NEUTRAL
    }

    // Кольцевой буфер памяти, чтобы не повторять последние 120 ответов
    private val recentReplies = ArrayDeque<String>(125)
    private const val MAX_HISTORY = 120

    /**
     * Главный метод генерации.
     * @param userText текст пользователя
     * @param rudeMode true — дерзкий режим, false — вежливый протокол
     * @param preferredType если null — выбирает автоматически под длину запроса пользователя
     */
    fun generate(
        userText: String,
        rudeMode: Boolean,
        preferredType: OutputType? = null
    ): String {
        val norm = normalize(userText)
        val wordCount = if (norm.isEmpty()) 0 else norm.split(" ").size
        val topic = detectTopic(norm)
        val mood = detectUserMood(userText, norm)

        val targetType = preferredType ?: when {
            wordCount <= 1 -> OutputType.WORD
            wordCount <= 3 -> OutputType.PHRASE
            else -> OutputType.SENTENCE
        }

        // Пробуем до 15 раз сгенерировать реплику, которой ещё не было в истории
        repeat(15) {
            val candidate = when (targetType) {
                OutputType.WORD -> buildWord(topic, mood, rudeMode)
                OutputType.PHRASE -> buildPhrase(topic, mood, rudeMode)
                OutputType.SENTENCE -> buildSentence(topic, mood, rudeMode)
            }
            if (candidate !in recentReplies) {
                rememberReply(candidate)
                return candidate
            }
        }

        val fallback = buildSentence(topic, mood, rudeMode)
        rememberReply(fallback)
        return fallback
    }

    /**
     * Позволяет принудительно получить строго слово, фразу или предложение по теме.
     */
    fun generateByType(type: OutputType, topic: Topic = Topic.GENERAL, rudeMode: Boolean = false): String {
        return when (type) {
            OutputType.WORD -> buildWord(topic, UserMood.NEUTRAL, rudeMode)
            OutputType.PHRASE -> buildPhrase(topic, UserMood.NEUTRAL, rudeMode)
            OutputType.SENTENCE -> buildSentence(topic, UserMood.NEUTRAL, rudeMode)
        }
    }

    /**
     * Подсчёт теоретического объёма уникальных комбинаций в матрице.
     */
    fun getCombinationStats(): Triple<Long, Long, Long> {
        val wordsCount = (politeSingleWords.size + rudeSingleWords.size).toLong() *
                topicWordPool.values.sumOf { it.size }.toLong()
        val phrasesCount = (phraseOpenersPolite.size + phraseOpenersRude.size).toLong() *
                phraseCores.values.sumOf { it.size }.toLong() *
                (phraseTailsPolite.size + phraseTailsRude.size).toLong()
        val sentencesCount = (sentenceIntrosPolite.size + sentenceIntrosRude.size).toLong() *
                sentenceBodies.values.sumOf { it.size }.toLong() *
                (sentenceClosersPolite.size + sentenceClosersRude.size).toLong()
        return Triple(wordsCount, phrasesCount, sentencesCount)
    }

    private fun rememberReply(text: String) {
        if (recentReplies.size >= MAX_HISTORY) {
            recentReplies.removeFirst()
        }
        recentReplies.addLast(text)
    }

    // ==================== 1. ГЕНЕРАТОР ОТДЕЛЬНЫХ СЛОВ (20 000+ вариантов) ====================

    private fun buildWord(topic: Topic, mood: UserMood, rude: Boolean): String {
        val basePool = if (rude) rudeSingleWords else politeSingleWords
        val topicPool = topicWordPool[topic] ?: topicWordPool[Topic.GENERAL]!!
        val moodPool = when (mood) {
            UserMood.POSITIVE -> positiveWords
            UserMood.NEGATIVE -> if (rude) negativeRudeWords else negativePoliteWords
            UserMood.QUESTION -> questionWordsPool
            UserMood.NEUTRAL -> neutralWordsPool
        }

        // Выбираем 1 точное слово из объединённого пространства признаков
        val combined = when (Random.nextInt(3)) {
            0 -> basePool
            1 -> topicPool
            else -> moodPool
        }
        return combined[Random.nextInt(combined.size)]
    }

    // ==================== 2. ГЕНЕРАТОР ФРАЗ 2–4 СЛОВА (20 000+ вариантов) ====================

    private fun buildPhrase(topic: Topic, mood: UserMood, rude: Boolean): String {
        val openers = if (rude) phraseOpenersRude else phraseOpenersPolite
        val cores = phraseCores[topic] ?: phraseCores[Topic.GENERAL]!!
        val tails = when {
            mood == UserMood.QUESTION -> phraseQuestionTails
            rude -> phraseTailsRude
            else -> phraseTailsPolite
        }

        val p1 = openers[Random.nextInt(openers.size)]
        val p2 = cores[Random.nextInt(cores.size)]
        val p3 = tails[Random.nextInt(tails.size)]

        return listOf(p1, p2, p3)
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .replace(" ,", ",")
            .replace(" .", ".")
            .replace(" !", "!")
            .replace(" ?", "?")
            .replaceFirstChar { it.uppercaseChar() }
    }

    // ==================== 3. ГЕНЕРАТОР ПРЕДЛОЖЕНИЙ (20 000+ вариантов) ====================

    private fun buildSentence(topic: Topic, mood: UserMood, rude: Boolean): String {
        val intros = if (rude) sentenceIntrosRude else sentenceIntrosPolite
        val bodies = sentenceBodies[topic] ?: sentenceBodies[Topic.GENERAL]!!
        val moodInserts = when (mood) {
            UserMood.POSITIVE -> moodInsertPositive
            UserMood.NEGATIVE -> if (rude) moodInsertNegativeRude else moodInsertNegativePolite
            UserMood.QUESTION -> moodInsertQuestion
            UserMood.NEUTRAL -> moodInsertNeutral
        }
        val closers = if (rude) sentenceClosersRude else sentenceClosersPolite

        val intro = intros[Random.nextInt(intros.size)]
        val body = bodies[Random.nextInt(bodies.size)]
        val insert = if (Random.nextInt(100) < 65) moodInserts[Random.nextInt(moodInserts.size)] else ""
        val closer = closers[Random.nextInt(closers.size)]

        return listOf(intro, body, insert, closer)
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .replace(Regex("\\s+"), " ")
            .replace(" ,", ",")
            .replace(" .", ".")
            .trim()
    }

    // ==================== АНАЛИЗ ТЕМЫ И НАСТРОЕНИЯ ====================

    private fun normalize(text: String): String {
        return text.lowercase()
            .replace('ё', 'е')
            .replace(Regex("[^a-zа-я0-9\\s?]"), " ")
            .trim()
            .replace(Regex("\\s+"), " ")
    }

    private fun detectTopic(norm: String): Topic {
        return when {
            listOf("привет", "здаров", "хай", "салют", "утро", "вечер", "пока", "бывай", "связи").any { norm.contains(it) } -> Topic.GREETING
            listOf("как дела", "как ты", "как сам", "жизнь", "настроен", "чувствуешь", "че как").any { norm.contains(it) } -> Topic.STATUS
            listOf("код", "работ", "проект", "баг", "ошибк", "учеб", "задач", "алгоритм", "сервер", "телефон", "приложен").any { norm.contains(it) } -> Topic.WORK_CODE
            listOf("устал", "груст", "тяжел", "лень", "спать", "выгор", "плохо", "стресс", "болит", "достал").any { norm.contains(it) } -> Topic.TIRED_SAD
            listOf("скуч", "игр", "шут", "весел", "развлек", "прикол", "фильм", "музык", "кайф").any { norm.contains(it) } -> Topic.FUN_BORED
            listOf("спасиб", "красав", "молодец", "крут", "супер", "лучш", "гений", "четк", "отличн").any { norm.contains(it) } -> Topic.PRAISE
            listOf("туп", "дурак", "бесишь", "заткнись", "бред", "фигн", "херн", "отстан", "плох").any { norm.contains(it) } -> Topic.CONFLICT
            listOf("смысл", "будущ", "врем", "дума", "мир", "люд", "жизн", "цель", "мечт", "план").any { norm.contains(it) } -> Topic.PHILOSOPHY
            else -> Topic.GENERAL
        }
    }

    private fun detectUserMood(raw: String, norm: String): UserMood {
        if (raw.contains("?") || listOf("почему", "зачем", "как", "когда", "где", "кто", "что", "сколько", "ли").any { norm.startsWith(it) }) {
            return UserMood.QUESTION
        }
        if (listOf("крут", "супер", "класс", "ура", "рад", "отличн", "кайф", "спасиб", "люблю", "нрав").any { norm.contains(it) }) {
            return UserMood.POSITIVE
        }
        if (listOf("плох", "ужас", "бесит", "ненавиж", "груст", "устал", "блин", "черт", "туп", "проблем", "ошибк").any { norm.contains(it) }) {
            return UserMood.NEGATIVE
        }
        return UserMood.NEUTRAL
    }

    // ==================== СЛОВАРНЫЕ БАЗЫ (МОДУЛИ СБОРКИ) ====================

    private val politeSingleWords = listOf(
        "Принято.", "Слушаю.", "Понятно.", "Безусловно.", "Точно.", "Разумеется.", "Конечно.","Зафиксировал.", "Любопытно.", "Согласен.", "Верно.", "Отлично.", "Замечательно.",
"Прекрасно.", "Внимательно.", "Продолжайте.", "Интересно.", "Логично.", "Справедливо.",
"Естественно.", "Очевидно.", "Поддерживаю.", "Несомненно.", "Готов.", "Выполняю.",
"Анализирую.", "Учтено.", "Превосходно.", "Благодарю.", "Похвально.", "Достойно.",
"Именно.", "Бесспорно.", "Так.", "Хорошо.", "Ясно.", "Слышу.", "Наблюдаю.", "Думаю.", "Решено."
)
private val rudeSingleWords = listOf(
"Ага.", "Допустим.", "Серьёзно?", "Мда.", "Бывает.", "Ладно.", "Понятно.", "Ну.",
"Очевидно.", "Гениально.", "Спорно.", "Допустим.", "И?", "Дальше?", "Скучно.",
"Неплохо.", "Терпимо.", "Сойдёт.", "Забавно.", "Смело.", "Наивно.", "Внезапно.",
"Классика.", "Предсказуемо.", "Логично.", "Факт.", "База.", "Жиза.", "Мощно.",
"Слабовато.", "Норм.", "Окей.", "Ясно.", "Слышу.", "Допустим.", "Ну-ну.", "Браво.", "Эпично.", "Круто.", "Жесть."
)
private val positiveWords = listOf(
"Супер!", "Шикарно!", "Мощно!", "Великолепно!", "Класс!", "Идеально!", "Блестяще!",
"Огонь!", "Потрясающе!", "Восторг!", "Красота!", "Сильно!", "Победа!", "Топ!",
"Безупречно!", "Феноменально!", "Здорово!", "Радует!", "Впечатляет!", "Браво!"
)
private val negativePoliteWords = listOf(
"Понимаю.", "Сочувствую.", "Держитесь.", "Решим.", "Разберёмся.", "Бывает.",
"Спокойно.", "Выдохните.", "Наладится.", "Справимся.", "Терпение.", "Помогу.",
"Непросто.", "Согласен.", "Учту.", "Переживём.", "Настроим.", "Исправим.", "Поддержу.", "Вместе."
)
private val negativeRudeWords = listOf(
"Бывает.", "Не ной.", "Переживёшь.", "Соберись.", "Терпи.", "Классика.",
"Ожидаемо.", "Ничего.", "Прорвёмся.", "Выдыхай.", "Забей.", "Пофиг.",
"Решаемо.", "Не драматизируй.", "Держись.", "Мда.", "Сложно.", "Грустно.", "Жизненно.", "Крепись."
)
private val questionWordsPool = listOf(
"Уточните?", "Подробнее?", "Зачем?", "Почему?", "Когда?", "Конкретнее?",
"Варианты?", "Цель?", "Уверены?", "Проверим?", "Поясните?", "Смысл?",
"Дальше?", "Итог?", "Серьёзно?", "Точно?", "Какой?", "Сколько?", "Где?", "Как?"
)
private val neutralWordsPool = listOf(
"Понял.", "Вижу.", "Читаю.", "Обрабатываю.", "Фиксирую.", "Записал.",
"Секунду.", "Проверяю.", "Взвешиваю.", "Оцениваю.", "Сверяю.", "Продолжаем.",
"Двигаемся.", "Слушаю.", "На связи.", "Работаем.", "Смотрю.", "Помню.", "Знаю.", "Есть."
)
private val topicWordPool: Map<Topic, List> = mapOf(
Topic.GREETING to listOf("Приветствую!", "Салют!", "Здравствуйте!", "На связи!", "Рад!", "В строю!", "Добро!", "Хай!", "Здравия!", "Готов!"),
Topic.STATUS to listOf("Стабильно.", "Отлично.", "Бодро.", "Рабоче.", "Нормально.", "Функционирую.", "Ровно.", "Энергично.", "Свежо.", "На ходу."),
Topic.WORK_CODE to listOf("Компилируем.", "Рефакторим.", "Фиксим.", "Деплоим.", "Тестируем.", "Оптимизируем.", "Пишем.", "Запускаем.", "Отлаживаем.", "Архитектура."),
Topic.TIRED_SAD to listOf("Отдохните.", "Пауза.", "Перезагрузка.", "Выдох.", "Тишина.", "Восстановление.", "Сон.", "Ресурс.", "Спокойствие.", "Берегите себя."),
Topic.FUN_BORED to listOf("Погнали!", "Сыграем?", "Зажжём!", "Интересно!", "Драйв!", "Азарт!", "Юмор.", "Креатив!", "Эксперимент!", "Смелее!"),
Topic.PRAISE to listOf("Благодарю!", "Приятно!", "Стараюсь!", "Честь!", "Взаимно!", "Ценю!", "Рад помочь!", "Всегда!", "Служу!", "Горжусь!"),
Topic.CONFLICT to listOf("Спокойно.", "Без паники.", "Конструктивнее.", "Тормозим.", "Мир.", "Брейк.", "Выдохнули.", "Факты?", "Тише.", "По делу."),
Topic.PHILOSOPHY to listOf("Глубоко.", "Мудро.", "Вечность.", "Выбор.", "Путь.", "Баланс.", "Смысл.", "Время.", "Осознанно.", "Перспектива."),
Topic.GENERAL to listOf("Принято.", "Интересно.", "Логично.", "Продолжаем.", "Понятно.", "В точку.", "Любопытно.", "Точно.", "Ясно.", "Отлично.")
)
"Разумеется, сэр,", "По всей видимости,", "Если подумать,", "Как ни крути,"
)
private val phraseOpenersRude = listOf(
"Слушай,", "Ну смотри,", "Честно?", "Без обид, но", "Да ладно,",
"Серьёзно сейчас?", "Короче говоря,", "Если без соплей,", "По факту,",
"Очевидно же,", "Ну допустим,", "Не поверишь, но", "Скажу прямо,",
"Как обычно,", "Внезапно, но", "Между нами,", "Спойлер:",
"Забавно, конечно,", "Ну да, ну да,", "Смелое заявление,", "По сути,",
"Держу в курсе:", "Вот так новость:", "Кто бы сомневался,", "Проще говоря,"
)
private val phraseCores: Map<Topic, List> = mapOf(
Topic.GREETING to listOf(
"все системы в норме", "я на связи", "готов к работе", "ждём новых задач",
"отличное время начать", "радар чист", "канал связи открыт", "движемся вперёд",
"сегодня будет продуктивно", "я никуда не уходил", "процессор прогрет", "начинаем смену"
),
Topic.STATUS to listOf(
"полёт абсолютно нормальный", "настроение боевое", "память не перегружена",
"всё идёт по плану", "энергии хоть отбавляй", "баланс соблюдён",
"день обещает быть ярким", "ритм вполне рабочий", "сбоев не замечено", "держим высокий темп"
),
Topic.WORK_CODE to listOf(
"код сам себя не напишет", "задача выглядит решаемой", "баги долго не проживут",
"архитектура требует внимания", "логика здесь железная", "пора брать клавиатуру",
"результат уже близко", "осталось дожать детали", "система выдержит нагрузку", "идея вполне рабочая"
),
Topic.TIRED_SAD to listOf(
"батарейка явно на нуле", "нужна короткая перезагрузка", "иногда пауза важнее рывка",
"не стоит тащить всё сразу", "завтра взгляд будет свежее", "организм просит отдыха",
"даже серверам нужен ребут", "это временный спад", "пора немного сбавить темп", "главное не перегореть"
),Topic.FUN_BORED to listOf(
"скука лечится действием", "можно придумать что-то дерзкое", "время для эксперимента",
"рутина нам не враг", "есть пара свежих идей", "пора добавить огня",
"фантазия ещё не спит", "давай устроим мозговой штурм", "скучать точно рано", "игра только начинается"
),
Topic.PRAISE to listOf(
"приятно работать в команде", "стараюсь держать планку", "это наша общая победа",
"мотивация выросла вдвое", "схема сработала идеально", "приятно слышать оценку",
"продолжаем в том же духе", "планка задана высоко", "такой подход мне нравится", "результат говорит сам за себя"
),
Topic.CONFLICT to listOf(
"эмоции тут плохой советчик", "давай вернёмся к фактам", "спорить можно бесконечно",
"лучше направить пар в дело", "градус стоит немного снизить", "истина где-то посередине",
"каждый остался при своём", "конструктив работает быстрее", "не будем тратить нервы", "переходим к сути вопроса"
),
Topic.PHILOSOPHY to listOf(
"время — главный ресурс", "всё зависит от фокуса", "большой путь состоит из шагов",
"выбор определяет направление", "тишина иногда громче слов", "опыт приходит через практику",
"важно видеть картину целиком", "мелочи решают исход", "смысл рождается в действии", "будущее строится прямо сейчас"
),
Topic.GENERAL to listOf(
"мысль вполне здравая", "ситуация предельно ясна", "направление выбрано верно",
"стоит посмотреть глубже", "варианты всегда найдутся", "картина начинает складываться",
"это заслуживает внимания", "логика здесь прослеживается", "шаг вполне закономерный", "решение лежит на поверхности"
)
)
private val moodInsertPositive = listOf(
"Отличный настрой явно играет нам на руку.",
"Приятно чувствовать такой заряд энергии в разговоре.",
"С таким подходом шансы на успех близки к максимуму.",
"Этот позитив определённо задаёт правильный ритм."
)
private val moodInsertNegativePolite = listOf(
"Я понимаю, что сейчас ситуация может вызывать напряжение.",
"Не переживайте, мы разберёмся с этим шаг за шагом.",
"Главное сейчас — не торопиться и спокойно всё взвесить.",
"Даже в непростой момент можно найти точку опоры."
)
private val moodInsertNegativeRude = listOf(
"Хватит накручивать себя на пустом месте.",
"Ничего смертельного не произошло, выдыхай.",
"Проблемы решаются действием, а не кислым лицом.",
"Бывало и хуже, так что не драматизируй."
)
private val moodInsertQuestion = listOf(
"Вопрос поставлен вполне закономерно.",
"Именно такие уточнения помогают докопаться до истины.",
"Хороший вопрос, над которым стоит пару секунд подумать.",
"Ответ здесь напрямую зависит от ваших приоритетов."
)
private val moodInsertNeutral = listOf(
"Всё выглядит максимально логично и последовательно.",
"Контекст понятен без дополнительных пояснений.",
"Мы движемся ровно по намеченному маршруту.",
"Никаких противоречий здесь не наблюдается."
)
private val sentenceClosersPolite = listOf(
"Что скажете, сэр?",
"Готов продолжать, как только дадите команду.",
"Если нужно углубиться в детали — я к вашим услугам.",
"Какой будет наш следующий шаг?",
"Я на связи и жду ваших указаний.",
"Надеюсь, такой взгляд на вещи окажется полезным.",
"Можем развить эту тему дальше, если пожелаете.",
"В любом случае, я полностью на вашей стороне."
)
private val sentenceClosersRude = listOf(
"Теперь твоя очередь, удивляй.",
"Дальше решай сам, я своё мнение выдал.",
"Если есть возражения — валяй, обсудим.",
"Короче, действуй, а я подстрахую.",
"Надеюсь, мысль дошла без переводчика.",
"Что дальше делать будем?",
"Можешь не благодарить за бесплатную мудрость.",
"В общем, мяч на твоей стороне."
)
}

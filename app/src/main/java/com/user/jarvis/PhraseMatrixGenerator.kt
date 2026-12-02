package com.user.jarvis

import kotlin.random.Random

object PhraseMatrixGenerator {

    enum class Topic {
        SALAM,
        GREETING,
        ROAST_AI,
        STATUS,
        FOOD_DRINK,
        SLEEP_TIRED,
        MONEY_WORK,
        TECH_CODE,
        FUN_BORED,
        PEOPLE_LIFE,
        STREET_TIME,
        SPORT_HEALTH,
        PRAISE,
        CONFLICT,
        QUESTION_GENERAL,
        GENERAL
    }

    private val recentReplies = ArrayList<String>()
    private const val MAX_HISTORY = 200

    fun generate(userText: String, rudeMode: Boolean): String {
        val raw = userText.trim()
        val norm = normalize(raw)
        if (norm.isEmpty()) {
            return if (rudeMode) "Молчишь? Ну и ладно, я тоже отдохну." else "Я слушаю вас, сэр."
        }

        val topic = detectTopic(raw, norm)
        val isQuestion = raw.contains("?") || startsWithQuestionWord(norm)
        val wordCount = norm.split(" ").size

        repeat(20) {
            val candidate = buildReply(topic, isQuestion, wordCount, rudeMode)
            if (!recentReplies.contains(candidate)) {
                remember(candidate)
                return candidate
            }
        }

        val fallback = buildReply(topic, isQuestion, wordCount, rudeMode)
        remember(fallback)
        return fallback
    }

    private fun remember(text: String) {
        if (recentReplies.size >= MAX_HISTORY) {
            recentReplies.removeAt(0)
        }
        recentReplies.add(text)
    }

    private fun buildReply(
        topic: Topic,
        isQuestion: Boolean,
        wordCount: Int,
        rude: Boolean
    ): String {
        if (topic == Topic.SALAM || topic == Topic.GREETING) {
            val direct = PhraseBankPart1.getDirectReplies(topic, rude)
            if (Random.nextInt(100) < 65) {
                return direct[Random.nextInt(direct.size)]
            }
            val start = direct[Random.nextInt(direct.size)]
            val tail = PhraseBankPart1.getGreetingTails(rude)
            return "$start ${tail[Random.nextInt(tail.size)]}"
        }

        if (topic == Topic.ROAST_AI) {
            val roasts = PhraseBankPart2.getRoastAiReplies(rude)
            return roasts[Random.nextInt(roasts.size)]
        }

        if (wordCount <= 2 && !isQuestion) {
            val shortPool = if (topic in listOf(Topic.STATUS, Topic.FOOD_DRINK, Topic.SLEEP_TIRED, Topic.MONEY_WORK, Topic.TECH_CODE)) {
                PhraseBankPart1.getDirectReplies(topic, rude)
            } else {
                PhraseBankPart2.getDirectReplies(topic, rude)
            }
            return shortPool[Random.nextInt(shortPool.size)]
        }

        val leads = if (rude) PhraseBankPart1.rudeLeads else PhraseBankPart1.politeLeads
        val cores = when (topic) {
            Topic.SALAM, Topic.GREETING, Topic.STATUS, Topic.FOOD_DRINK, Topic.SLEEP_TIRED, Topic.MONEY_WORK, Topic.TECH_CODE ->
                PhraseBankPart1.getTopicCores(topic, rude)
            else ->
                PhraseBankPart2.getTopicCores(topic, rude)
        }
        val closers = if (isQuestion) {
            if (rude) PhraseBankPart2.rudeQuestionClosers else PhraseBankPart2.politeQuestionClosers
        } else {
            if (rude) PhraseBankPart2.rudeStatementClosers else PhraseBankPart2.politeStatementClosers
        }

        val lead = if (Random.nextInt(100) < 60) leads[Random.nextInt(leads.size)] else ""
        val core = cores[Random.nextInt(cores.size)]
        val closer = if (Random.nextInt(100) < 50) closers[Random.nextInt(closers.size)] else ""

        return listOf(lead, core, closer)
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .replace(Regex("\\s+"), " ")
            .replace(" ,", ",")
            .replace(" .", ".")
            .replaceFirstChar { it.uppercaseChar() }
            .trim()
    }

    private fun normalize(text: String): String {
        return text.lowercase()
            .replace('ё', 'е')
            .replace(Regex("[^a-zа-я0-9\\s?]"), " ")
            .trim()
            .replace(Regex("\\s+"), " ")
    }

    private fun startsWithQuestionWord(norm: String): Boolean {
        val qWords = listOf(
            "почему", "зачем", "как", "когда", "где", "кто", "что", "сколько",
            "куда", "откуда", "какой", "какая", "какие", "стоит ли", "можно ли", "есть ли"
        )
        return qWords.any { norm.startsWith("$it ") || norm == it }
    }

    private fun detectTopic(raw: String, norm: String): Topic {
        val padded = " $norm "
        // слово должно НАЧИНАТЬСЯ с этого фрагмента («бот» не сработает на «работа»)
        fun has(vararg stems: String): Boolean = stems.any { padded.contains(" $it") }
        // слово целиком
        fun hasWord(vararg words: String): Boolean = words.any { padded.contains(" $it ") }

        return when {
            has("калькулятор", "тостер", "жестянк", "железяк", "консерв", "микроволновк", "пылесос", "чайник",
                "робот", "бот", "бездушн", "кусок кода", "нейронка", "тупой ии") || hasWord("ты машина") -> Topic.ROAST_AI
            has("салам", "ассалам", "саламалейкум", "салам алейкум", "ваалейкум", "мир тебе") -> Topic.SALAM
            has("привет", "здаров", "здорова", "хай", "салют", "доброе утро", "добрый день", "добрый вечер", "приветствую", "хэллоу") -> Topic.GREETING
            has("как дела", "как ты", "че как", "чё как", "как сам", "как жизнь", "как оно", "как настроение", "что нового", "че нового") -> Topic.STATUS
            has("есть хочу", "жрать", "поесть", "еда", "обед", "ужин", "завтрак", "кофе", "чай", "голод", "шаурм", "пицц", "мясо", "кухн", "готовить", "вода", "пить") -> Topic.FOOD_DRINK
            has("спать", "устал", "сон", "не выспался", "вырубает", "усну", "кровать", "отдохнуть", "лень", "сил нет", "выгорел", "задолбался", "тяжело") -> Topic.SLEEP_TIRED
            has("деньги", "бабки", "зарплат", "работ", "бизнес", "заработ", "крипт", "долг", "кредит", "купить", "цена", "дорого", "дешево", "офис", "смена", "начальник") -> Topic.MONEY_WORK
            has("код", "программ", "андроид", "телефон", "компиляц", "ошибк", "баг", "гитхаб", "сервер", "интернет", "вайфай", "батаре", "заряд", "нейросет") || hasWord("ии") -> Topic.TECH_CODE
            has("скучно", "скука", "поиграть", "игра", "фильм", "сериал", "музык", "трек", "шутк", "анекдот", "весел", "развлек", "кайф", "отдых", "выходн") -> Topic.FUN_BORED
            has("друг", "друзья", "девушк", "парень", "люди", "человек", "отношен", "семь", "брат", "мама", "отец", "ссор", "обид", "любов", "предал") -> Topic.PEOPLE_LIFE
            has("улиц", "погод", "дождь", "холод", "жара", "ветер", "машин", "пробк", "дорог", "гулять", "ночь", "утро", "вечер", "город", "дом") -> Topic.STREET_TIME
            has("спорт", "зал", "тренировк", "бег", "турник", "мышц", "болит", "голов", "здоров", "врач", "таблет", "температур", "простуд") || hasWord("вес") -> Topic.SPORT_HEALTH
            has("спасибо", "благодар", "красав", "молодец", "лучший", "круто", "четко", "чётко", "супер", "гений", "отлично", "уважаю") -> Topic.PRAISE
            has("тупой", "дурак", "бесишь", "заткнись", "бред", "фигня", "херня", "отстань", "идиот", "слабый", "бесполезн", "накажу", "урод") -> Topic.CONFLICT
            raw.contains("?") || startsWithQuestionWord(norm) -> Topic.QUESTION_GENERAL
            else -> Topic.GENERAL
        }
    }
}

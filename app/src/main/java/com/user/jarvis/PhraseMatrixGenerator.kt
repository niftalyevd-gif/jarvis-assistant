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
    private const val MAX_HISTORY = 300
    private val politeOpeners = listOf(
        "Понимаю ход мысли,",
        "Любопытная деталь,",
        "Если смотреть трезво,",
        "Хорошее наблюдение,",
        "Соглашусь в главном,",
        "Звучит вполне логично,",
        "Есть в этом зерно смысла,",
        "С практической стороны,"
    )

    private val politeMiddles = listOf(
        "такие задачи лучше решать короткими шагами без лишней суеты",
        "самое важное здесь — не терять ритм и проверять результат сразу",
        "мелочи часто влияют на итог сильнее, чем кажется в начале",
        "ясная формулировка обычно экономит половину времени",
        "лучше опираться на то, что стабильно работает в реальном сценарии",
        "спокойный темп даёт куда более предсказуемый результат"
    )

    private val politeEndings = listOf(
        "сэр. Разберём следующий шаг?",
        "сэр. Если нужно, зафиксирую это в заметке.",
        "сэр. Могу проверить подробности в сети.",
        "сэр. Двигаемся дальше в этом направлении?"
    )
    private val rudeOpeners = listOf(
        "Слушай,",
        "Если без воды,",
        "Скажу прямо:",
        "Ну смотри сам —",
        "По фактам расклад такой:",
        "Без лишней лирики,"
    )

    private val rudeMiddles = listOf(
        "лучше один раз довести до ума, чем десять раз переделывать на бегу",
        "половина проблем исчезает, когда перестаёшь усложнять на ровном месте",
        "главное не тянуть резину и сразу отсечь всё лишнее",
        "на практике выигрывает самый простой вариант, который не падает",
        "чем меньше костылей на старте, тем спокойнее жить потом"
    )

    private val rudeEndings = listOf(
        "Так что решай, куда крутим дальше.",
        "Надо будет — закину в заметку или пробью в сети.",
        "Короче, мяч на твоей стороне.",
        "Если готов — погнали к следующему пункту."
    )
    fun generate(userText: String, rudeMode: Boolean): String {
        val raw = userText.trim()
        val norm = normalize(raw)
        if (norm.isEmpty()) {
            return if (rudeMode) "Молчишь? Ну и ладно, я тоже отдохну." else "Я слушаю вас, сэр."
        }

        val topic = detectTopic(raw, norm)
        val isQuestion = raw.contains("?") || startsWithQuestionWord(norm)
        val wordCount = norm.split(" ").size

        repeat(35) { attempt ->
            val candidate = if (attempt % 2 == 0) {
                buildReply(topic, isQuestion, wordCount, rudeMode)
            } else {
                buildCombinatorialSentence(raw, rudeMode)
            }
            if (candidate.isNotBlank() && !recentReplies.contains(candidate)) {
                remember(candidate)
                return candidate
            }
        }

        val fallback = buildCombinatorialSentence(raw, rudeMode)
        remember(fallback)
        return fallback
    }

    private fun buildCombinatorialSentence(raw: String, rude: Boolean): String {
        val keyword = raw.lowercase()
            .replace(Regex("[^a-zа-яё0-9\\s]"), " ")
            .split(Regex("\\s+"))
            .filter { it.length >= 5 }
            .maxByOrNull { it.length }

        val opener = if (rude) rudeOpeners.random() else politeOpeners.random()
        val middle = if (rude) rudeMiddles.random() else politeMiddles.random()
        val ending = if (rude) rudeEndings.random() else politeEndings.random()
        val topicHint = if (keyword != null && Random.nextInt(100) < 45) {
            if (rude) "насчёт «$keyword» — " else "в теме «$keyword» "
        } else {
            ""
        }

        return "$opener $topicHint$middle, $ending"
            .replace(Regex("\\s+"), " ")
            .replace(", ,", ",")
            .replace(": ,", ":")
            .replaceFirstChar { it.uppercaseChar() }
            .trim()
    }

    private fun remember(text: String) {
        if (recentReplies.size >= MAX_HISTORY) {
            recentReplies.removeAt(0)
        }
        recentReplies.add(text)
    }
    private fun buildReply(topic: Topic, isQuestion: Boolean, wordCount: Int, rude: Boolean): String {
        if (topic == Topic.SALAM || topic == Topic.GREETING) {
            val direct = PhraseBankPart1.getDirectReplies(topic, rude)
            if (Random.nextInt(100) < 65) return direct[Random.nextInt(direct.size)]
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
            else -> PhraseBankPart2.getTopicCores(topic, rude)
        }
        val closers = if (isQuestion) {
            if (rude) PhraseBankPart2.rudeQuestionClosers else PhraseBankPart2.politeQuestionClosers
        } else {
            if (rude) PhraseBankPart2.rudeStatementClosers else PhraseBankPart2.politeStatementClosers
        }
        val lead = if (Random.nextInt(100) < 65) leads[Random.nextInt(leads.size)] else ""
        val core = cores[Random.nextInt(cores.size)]
        val closer = if (Random.nextInt(100) < 55) closers[Random.nextInt(closers.size)] else ""
        return listOf(lead, core, closer)
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .replace(Regex("\\s+"), " ")
            .replace(" ,", ",")
            .replace(" .", ".")
            .replaceFirstChar { it.uppercaseChar() }
            .trim()
    }

    private fun normalize(text: String): String = text.lowercase()
        .replace('ё', 'е')
        .replace(Regex("[^a-zа-я0-9\\s?]"), " ")
        .trim()
        .replace(Regex("\\s+"), " ")

    private fun startsWithQuestionWord(norm: String): Boolean = listOf(
        "почему", "зачем", "как", "когда", "где", "кто", "что", "сколько",
        "куда", "откуда", "какой", "какая", "какие", "стоит ли", "можно ли", "есть ли"
    ).any { norm.startsWith("$it ") || norm == it }

    private fun detectTopic(raw: String, norm: String): Topic {
        val padded = " $norm "
        fun has(vararg stems: String): Boolean = stems.any { padded.contains(" $it") }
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

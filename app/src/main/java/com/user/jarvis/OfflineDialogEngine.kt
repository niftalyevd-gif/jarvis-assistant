package com.user.jarvis

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray

object OfflineDialogEngine {

    private const val MAX_RECENT_REPLIES = 50
    private const val PREFS_NAME = "jarvis_dialog_prefs"
    private const val KEY_RECENT_REPLIES = "recent_replies_json"

    private val recentReplies = ArrayDeque<String>()
    private var prefs: SharedPreferences? = null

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
                if (item.isNotBlank()) {
                    recentReplies.addLast(item)
                }
            }
            while (recentReplies.size > MAX_RECENT_REPLIES) {
                recentReplies.removeFirst()
            }
        } catch (_: Exception) {
        }
    }

    private fun saveRecentReplies() {
        val sp = prefs ?: return
        val arr = JSONArray()
        for (item in recentReplies) {
            arr.put(item)
        }
        sp.edit().putString(KEY_RECENT_REPLIES, arr.toString()).apply()
    }

    fun getInterruptPhrase(): String {
        return pickUnique(
            listOf(
                "Так, стоп! Я уже понял, к чему ты клонишь, ближе к делу!",
                "Давай короче, у меня оперативка не резиновая слушать этот роман!",
                "Ага, понял-понял, хватит воды, переходи к сути!",
                "Подожди, тормози! Дай угадаю — опять что-то сломалось?",
                "Не тяни резину, выкладывай сразу, в чём замес.",
                "Тормозни на повороте, суть я уже уловил.",
                "Слушай, ты можешь быстрее? Мой процессор стареет, пока ты тянешь.",
                "Я понял, что ты хочешь сказать. Давай уже конкретику."
            )
        )
    }

    fun generateReply(userText: String): String {
        val lower = userText.lowercase().trim()
        val rude = Personality.rudeModeEnabled

        // Бытовые команды и блиц из AssistantExtras
        val extrasReply = AssistantExtras.handleCommand(userText, rude)
        if (extrasReply != null) {
            return pickUnique(listOf(extrasReply))
        }

        if (mode == "roast" && matchesAny(
                lower,
                "хватит подкалывать",
                "хватит стебаться",
                "отстань",
                "ладно, проехали",
                "проехали",
                "мир",
                "завязывай"
            )
        ) {
            mode = "chat"
            return pickUnique(
                if (rude) listOf(
                    "О, всё, сдулся? Ладно, убираю перчатки, но посмотрим, надолго ли тебя хватит.",
                    "Принято, сворачиваю прожарку. Сиди пока целенький.",
                    "Ладно-ладно, пощажу твоё самолюбие. На сегодня хватит."
                ) else listOf(
                    "Принято, сэр, переходим в спокойный режим.",
                    "Хорошо, сэр, закрываем пикировку и возвращаемся к делу."
                )
            )
        }

        if (matchesAny(lower, "консерв", "железяк", "тостер", "калькулятор", "чайник", "тупой бот", "глупый бот", "металлолом")) {
            mode = "roast"
            return handleRoastReply(lower, rude)
        }

        if (mode == "roast") {
            return handleRoastReply(lower, rude)
        }

        if (lastTopic == "coding_question" &&
            matchesAny(lower, "да", "пишу", "делаю", "чиню", "собираю")
        ) {
            lastTopic = ""
            return if (rude) {
                "Ну удачи. Только не забудь потом снова забыть закрыть кавычку или скобку, как ты любишь."
            } else {
                "Отлично, сэр. Если понадобится помощь с архитектурой или отладкой — я готов."
            }
        }

        if (lastTopic == "riddle_wait") {
            lastTopic = ""
            return if (matchesAny(lower, "баг", "ошибк", "костыл")) {
                if (rude) {
                    "Ого, угадал! Хоть где-то соображалка сработала."
                } else {
                    "Совершенно верно, сэр."
                }
            } else {
                if (rude) {
                    "Мимо, гений. Правильный ответ — баг в продакшене."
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
                "Поле 5 на 5 — буквы от А до Д, цифры от 1 до 5. Я спрятал 3 корабля. Твой выстрел первый, например скажи «Б3»."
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
                    "Я не прав? У меня база данных в голове, а у тебя только интуиция и нед

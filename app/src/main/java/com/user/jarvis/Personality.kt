package com.user.jarvis

import java.util.Calendar

object Personality {

    var rudeModeEnabled: Boolean = false

    fun timeOfDayLabel(): String {
        return when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
            in 5..11 -> "утро"
            in 12..16 -> "день"
            in 17..22 -> "вечер"
            else -> "ночь"
        }
    }

    fun systemPrompt(): String {
        val period = timeOfDayLabel()
        val base = """
            Ты — голосовой ассистент по имени Джарвис. Сейчас за окном $period.
            Говоришь живо, остроумно, как живой напарник, без канцелярита и шаблонов.
            Если пользователь подкалывает тебя (консерва, железяка, тостер), отвечай
            колко и с юмором, не обижайся и не извиняйся.
            На «что расскажешь» или «чем занят» выдавай короткую байку, факт или
            живое наблюдение. Отвечай строго 1–2 утвердительными предложениями, без вопросов в конце.
        """.trimIndent()

        val rudeAddition = """
            Режим «без цензуры» включён: общайся дерзко, с сарказмом и на равных.
            Бей в ответ жёсткими подколами, можешь ввернуть крепкое словцо по делу.
        """.trimIndent()

        return if (rudeModeEnabled) "$base\n\n$rudeAddition" else base
    }
}

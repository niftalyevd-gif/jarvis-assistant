package com.user.jarvis

import android.content.Context
import android.graphics.Color

object ThemeVoice {

    private val colorMap = mapOf(
        "синий" to "#00E5FF",
        "голубой" to "#00E5FF",
        "циан" to "#00E5FF",
        "зелёный" to "#00E676",
        "зеленый" to "#00E676",
        "красный" to "#FF1744",
        "оранжевый" to "#FF9100",
        "жёлтый" to "#FFEA00",
        "желтый" to "#FFEA00",
        "фиолетовый" to "#D500F9",
        "розовый" to "#FF4081",
        "белый" to "#FFFFFF",
        "бирюзовый" to "#1DE9B6",
        "лайм" to "#C6FF00"
    )

    private val voiceAliases = mapOf(
        "александр" to "aleksandr",
        "саша" to "aleksandr",
        "алекс" to "aleksandr",
        "артемий" to "artemiy",
        "артем" to "artemiy",
        "артём" to "artemiy",
        "михаил" to "mikhail",
        "миша" to "mikhail",
        "павел" to "pavel",
        "паша" to "pavel",
        "виталий" to "vitaliy",
        "виталик" to "vitaliy",
        "евгений" to "evgeniy",
        "женя" to "evgeniy",
        "анна" to "anna",
        "елена" to "elena",
        "ирина" to "irina",
        "татьяна" to "tatiana",
        "денис" to "denis"
    )

    fun tryHandle(context: Context, lower: String, rude: Boolean): String? {
        val l = lower.trim().replace('ё', 'е')

        val voiceReply = tryHandleVoice(context, l, rude)
        if (voiceReply != null) return voiceReply

        if (!(l.contains("цвет") || l.contains("тему") || l.contains("тема") ||
                l.contains("акцент") || l.contains("поменяй цвет") || l.contains("смени цвет"))
        ) {
            return null
        }

        for ((name, hex) in colorMap) {
            val normalizedName = name.replace('ё', 'е')
            if (l.contains(normalizedName)) {
                try {
                    val color = Color.parseColor(hex)
                    context.getSharedPreferences("jarvis_settings", Context.MODE_PRIVATE)
                        .edit()
                        .putInt("accent_color", color)
                        .apply()
                    return if (rude) "Цвет поменял на $name." else "Акцентный цвет изменён на $name."
                } catch (_: Exception) {
                }
            }
        }

        return if (rude) "Не понял цвет. Скажи: синий, зелёный, красный и т.д."
        else "Не понял цвет. Попробуйте: синий, зелёный, красный, фиолетовый."
    }

    private fun tryHandleVoice(context: Context, l: String, rude: Boolean): String? {
        if (!l.contains("голос")) return null

        val manager = TextToSpeechManager(context)
        val voices = manager.availableVoices()

        val asksList = Regex("(какие|список|доступн|все голос|покажи)").containsMatchIn(l)
        if (asksList) {
            val shown = voices.joinToString(", ")
            return if (rude) "Доступные голоса: $shown. Сейчас стоит ${manager.currentVoice()}."
            else "Доступные голоса, сэр: $shown. Текущий голос — ${manager.currentVoice()}."
        }

        val asksCurrent = Regex("(какой сейчас|текущий голос|чей голос)").containsMatchIn(l)
        if (asksCurrent) {
            val current = manager.currentVoice()
            return if (rude) "Сейчас говорю голосом $current."
            else "Сейчас активен голос $current, сэр."
        }

        val wantsChange = Regex("(смени|поменяй|включи|поставь|выбери|переключи|говори)").containsMatchIn(l)
        if (!wantsChange) return null

        var candidate: String? = null
        for ((ruName, id) in voiceAliases) {
            if (l.contains(ruName.replace('ё', 'е')) || l.contains(id)) {
                candidate = id
                break
            }
        }

        if (candidate == null) {
            candidate = voices.firstOrNull { v ->
                l.contains(v.lowercase())
            }
        }

        if (candidate == null) {
            val shown = voices.joinToString(", ")
            return if (rude) "Не понял какой голос. Есть: $shown."
            else "Не распознал имя голоса, сэр. Доступны: $shown."
        }

        val ok = manager.selectVoice(candidate)
        if (!ok) {
            val shown = voices.joinToString(", ")
            return if (rude) "Голос $candidate не найден. Доступны: $shown."
            else "Голос $candidate не найден в сборке, сэр. Доступны: $shown."
        }

        JarvisCore.reloadVoice()
        return if (rude) "Переключил голос на $candidate. Как звучит?"
        else "Голос переключён на $candidate, сэр."
    }
}

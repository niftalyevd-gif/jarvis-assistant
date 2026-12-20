package com.user.jarvis

import android.content.Context
import android.view.KeyEvent

/**
 * Сценарии одной фразой:
 *  «ложусь спать» — «Не беспокоить», яркость и звук вниз, музыка на паузу;
 *  «я дома» — «Не беспокоить» выключен, нормальный звук;
 *  «режим работы» — «Не беспокоить» включён, звук тихий;
 *  «я за рулём» — режим за рулём (чтение сообщений), звук погромче.
 */
object Scenes {

    fun tryHandle(context: Context, lower: String, rude: Boolean): String? {
        val l = lower.trim()
        return when {
            Regex("(ложусь спать|иду спать|режим сна|включи режим сна|я спать)").containsMatchIn(l) -> sleep(context, rude)
            Regex("^(?:я дома|я пришел домой|я пришёл домой|режим дом|домашний режим)$").matches(l) -> home(context, rude)
            Regex("(режим работы|рабочий режим|иду работать|включи режим работы)").containsMatchIn(l) -> work(context, rude)
            Regex("^(?:я за рулем|я за рулём|я еду за рулем|я еду за рулём)$").matches(l) -> driving(context, rude)
            else -> null
        }
    }

    private fun sleep(context: Context, rude: Boolean): String {
        val done = ArrayList<String>()
        val missing = ArrayList<String>()

        if (PhoneControls.setDnd(context, true)) done.add("включил «Не беспокоить»") else missing.add("«Не беспокоить»")
        if (PhoneControls.setBrightnessPercent(context, 3)) done.add("убавил яркость") else missing.add("яркость")
        if (PhoneControls.setVolumePercent(context, 15)) done.add("убавил звук")
        try {
            MusicControl.sendKey(context, KeyEvent.KEYCODE_MEDIA_PAUSE)
            done.add("поставил музыку на паузу")
        } catch (_: Throwable) {
        }
        return report(
            if (rude) "Отбой." else "Спокойной ночи, сэр.",
            done, missing, rude
        )
    }

    private fun home(context: Context, rude: Boolean): String {
        val done = ArrayList<String>()
        val missing = ArrayList<String>()
        if (PhoneControls.setDnd(context, false)) done.add("выключил «Не беспокоить»") else missing.add("«Не беспокоить»")
        if (PhoneControls.setVolumePercent(context, 50)) done.add("вернул звук")
        return report(if (rude) "Дома, ну наконец." else "С возвращением, сэр.", done, missing, rude)
    }

    private fun work(context: Context, rude: Boolean): String {
        val done = ArrayList<String>()
        val missing = ArrayList<String>()
        if (PhoneControls.setDnd(context, true)) done.add("включил «Не беспокоить»") else missing.add("«Не беспокоить»")
        if (PhoneControls.setVolumePercent(context, 20)) done.add("убавил звук")
        return report(if (rude) "За работу." else "Режим работы включён, сэр.", done, missing, rude)
    }

    private fun driving(context: Context, rude: Boolean): String {
        val first = DrivingMode.setEnabled(context, true)
        PhoneControls.setVolumePercent(context, 70)
        PhoneControls.setDnd(context, false)
        return first + if (rude) " Звук подкрутил." else " Звук сделал погромче."
    }

    private fun report(head: String, done: List<String>, missing: List<String>, rude: Boolean): String {
        val sb = StringBuilder(head)
        if (done.isNotEmpty()) sb.append(" Я ").append(done.joinToString(", ")).append(".")
        if (missing.isNotEmpty()) {
            sb.append(" Не смог: ").append(missing.joinToString(", "))
                .append(". Скажите, например, «включи не беспокоить», и я запрошу разрешение.")
        }
        return sb.toString()
    }
}

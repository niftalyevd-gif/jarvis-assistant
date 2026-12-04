package com.user.jarvis

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import java.util.Locale

/**
 * Голосовая команда «напиши в ватсап мелахет привет и отправь».
 * Поддерживает WhatsApp, Telegram и ВКонтакте.
 * Само нажатие «Отправить» делает JarvisAccessibilityService.
 */
object MessageActions {

    private enum class App(val label: String) {
        WHATSAPP("WhatsApp"),
        TELEGRAM("Telegram"),
        VK("ВКонтакте")
    }

    private val verbs = setOf(
        "напиши", "напишите", "отправь", "отправьте", "пошли", "скинь", "написать", "отправить",
        "черкни", "кинь", "шли"
    )
    private val leadingFillers = setOf("пожалуйста", "ну", "а", "так", "слушай")
    private val prepositions = setOf("в", "во", "через", "по", "на")
    private val fillers = setOf(
        "сообщение", "смс", "для", "контакту", "пользователю", "моему", "моей", "мой", "моя",
        "моего", "мою", "нашему", "нашей", "пожалуйста"
    )

    private val whatsappRe = Regex("^(?:ва|во)(?:тс|тц|ц)[ао]п{1,2}[а-я]{0,2}$")
    private val telegramRe = Regex("^(?:телег[а-я]*|тг)$")

    private fun detectApp(w: String): App? {
        return when {
            whatsappRe.matches(w) || w == "whatsapp" -> App.WHATSAPP
            telegramRe.matches(w) || w == "telegram" -> App.TELEGRAM
            w == "вк" || w == "vk" || w == "вконтакте" || w == "контакте" || w == "вкантакте" -> App.VK
            else -> null
        }
    }

    // Убирает падежные окончания: «Диме» -> «дим»
    private fun stem(w: String): String {
        var s = w.lowercase()
        var n = 0
        while (n < 2 && s.length > 3 && "аяеуиыоюёьй".contains(s.last())) {
            s = s.dropLast(1)
            n++
        }
        return s
    }

    private fun countryIso(context: Context): String {
        val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
        var iso = tm?.simCountryIso ?: ""
        if (iso.isBlank()) iso = tm?.networkCountryIso ?: ""
        if (iso.isBlank()) iso = Locale.getDefault().country
        if (iso.isBlank()) iso = "RU"
        return iso.uppercase()
    }

    // Номер в международном виде (с кодом страны), только цифры.
    // Без кода страны Telegram и WhatsApp не находят человека.
    private fun messengerNumber(context: Context, raw: String): String {
        val e164 = try {
            PhoneNumberUtils.formatNumberToE164(raw, countryIso(context))
        } catch (e: Exception) {
            null
        }
        if (!e164.isNullOrBlank()) return e164.filter { it.isDigit() }

        var d = raw.filter { it.isDigit() }
        if (d.length == 11 && d.startsWith("8")) {
            d = "7" + d.substring(1)
        } else if (d.length == 10 && d.startsWith("9")) {
            d = "7$d"
        }
        return d
    }

    private fun launch(context: Context, packages: List<String>, build: (String) -> Intent): Boolean {
        for (pkg in packages) {
            try {
                val intent = build(pkg)
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                return true
            } catch (e: Exception) {
                // пробуем следующий пакет
            }
        }
        return false
    }

    /** Возвращает ответ, если это команда отправки сообщения, иначе null. */
    fun tryHandle(context: Context, original: String): String? {
        val tokens = original.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.toMutableList()

        // слова-паразиты перед глаголом: «ну напиши ...»
        while (tokens.isNotEmpty() && tokens[0].lowercase() in leadingFillers) {
            tokens.removeAt(0)
        }
        if (tokens.size < 2) return null
        if (tokens[0].lowercase() !in verbs) return null

        // Google ставит запятые и двоеточия: «Melahet:», «ватсап,»
        for (i in 0 until minOf(5, tokens.size)) {
            tokens[i] = tokens[i].trim(',', ':', ';', '-', '—', '.')
        }
        tokens.removeAll { it.isEmpty() }
        if (tokens.size < 2) return null

        // 1) Ищем название приложения
        var appIdx = -1
        var foundApp: App? = null
        for (i in 1 until tokens.size) {
            val a = detectApp(tokens[i].lowercase())
            if (a != null) {
                appIdx = i
                foundApp = a
                break
            }
        }
        if (foundApp == null) return null
        val app: App = foundApp

        // 2) Убираем из команды глагол, приложение и предлог перед ним
        var from = appIdx
        if (appIdx - 1 >= 1 && tokens[appIdx - 1].lowercase() in prepositions) {
            from = appIdx - 1
        }
        for (k in appIdx downTo from) {
            tokens.removeAt(k)
        }
        tokens.removeAt(0)
        while (tokens.isNotEmpty() && tokens[0].lowercase() in fillers) {
            tokens.removeAt(0)
        }
        if (tokens.isEmpty()) return "Кому написать, сэр?"

        // 3) Служба специальных возможностей нужна для нажатия «Отправить»
        if (!JarvisAccessibilityService.isRunning()) {
            try {
                val i = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(i)
            } catch (e: Exception) {
                CrashLogger.log("ОШИБКА ОТКРЫТИЯ СПЕЦ. ВОЗМОЖНОСТЕЙ", e)
            }
            return "Включите службу «Jarvis» в специальных возможностях и повторите команду, сэр."
        }

        // 4) Контакт (поиск по звучанию, имена латиницей тоже находятся)
        val hasContacts = ContextCompat.checkSelfPermission(
            context, Manifest.permission.READ_CONTACTS
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasContacts && app != App.VK) {
            PhoneActions.requestPermissions(context, listOf(Manifest.permission.READ_CONTACTS))
            return "Разрешите доступ к контактам в появившемся окне и повторите команду."
        }

        var nameWords = 1
        var contact: ContactMatcher.Match? = null
        if (hasContacts) {
            try {
                contact = ContactMatcher.find(context, tokens.map { it.lowercase() })
                if (contact != null) nameWords = contact.wordsUsed
            } catch (e: Exception) {
                CrashLogger.log("ОШИБКА ПОИСКА КОНТАКТА ДЛЯ СООБЩЕНИЯ", e)
            }
        }
        val rawNumber: String? = contact?.number
        if (app != App.VK && rawNumber == null) {
            return "Не нашёл в контактах «${tokens[0]}», сэр."
        }
        val who: String = contact?.name ?: tokens[0]

        // 5) Текст сообщения
        var msg = tokens.drop(nameWords).joinToString(" ")
        msg = msg.replace(Regex("(?iu)^(что|текст|сообщение)\\s+"), "")
        repeat(2) {
            msg = msg.replace(
                Regex("(?iu)[\\s,]*(и\\s+)?(отправь|отправить|отправляй)(\\s+(его|это|сообщение))?\\s*$"),
                ""
            )
        }
        msg = msg.trim()
        if (msg.isEmpty()) return "Что написать, сэр?"
        msg = msg.replaceFirstChar { it.uppercase() }
        val finalMsg = msg

        val number = if (rawNumber != null) messengerNumber(context, rawNumber) else ""
        if (app != App.VK && number.length < 7) {
            return "У контакта $who странный номер, сэр. Не смог открыть чат."
        }

        // 6) Открываем нужное приложение
        val launched: Boolean = when (app) {
            App.WHATSAPP -> {
                val uri = Uri.parse("https://wa.me/$number?text=${Uri.encode(finalMsg)}")
                launch(context, listOf("com.whatsapp", "com.whatsapp.w4b")) { pkg ->
                    Intent(Intent.ACTION_VIEW, uri).setPackage(pkg)
                }
            }
            App.TELEGRAM -> {
                val uri = Uri.parse("tg://resolve?phone=$number")
                launch(context, listOf("org.telegram.messenger", "org.telegram.messenger.web")) { pkg ->
                    Intent(Intent.ACTION_VIEW, uri).setPackage(pkg)
                }
            }
            App.VK -> {
                launch(context, listOf("com.vkontakte.android", "com.vk.im")) { pkg ->
                    Intent(Intent.ACTION_SEND)
                        .setType("text/plain")
                        .putExtra(Intent.EXTRA_TEXT, finalMsg)
                        .setPackage(pkg)
                }
            }
        }
        if (!launched) {
            return "Не нашёл приложение ${app.label} на телефоне, сэр."
        }

        // 7) Передаём задачу службе, она введёт текст в поле «Сообщение» и нажмёт «Отправить»
        // Для ВКонтакте получателя ищем в списке диалогов по имени (русское и латинское написание)
        val names = ArrayList<String>()
        if (app == App.VK) {
            for (w in tokens.take(nameWords)) {
                if (w.length >= 2) names.add(w.lowercase())
            }
            contact?.name?.split(Regex("[^\\p{L}\\p{N}]+"))?.forEach { w ->
                if (w.length >= 3) names.add(w.lowercase())
            }
        }
        JarvisAccessibilityService.startTask(
            JarvisAccessibilityService.MessageTask(
                text = finalMsg,
                needle = if (app == App.VK) stem(tokens[0]) else null,
                allowTyping = app != App.VK,
                appLabel = app.label,
                who = who,
                names = names.distinct()
            )
        )
        return "Пишу: $who, ${app.label}. Текст: $finalMsg"
    }
}

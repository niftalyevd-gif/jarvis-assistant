package com.user.jarvis

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.core.content.ContextCompat

/**
 * Голосовая команда «напиши в ватсап Диме привет и отправь».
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
        "напиши", "напишите", "отправь", "отправьте", "пошли", "скинь", "написать", "отправить"
    )
    private val prepositions = setOf("в", "во", "через", "по", "на")
    private val fillers = setOf(
        "сообщение", "смс", "для", "контакту", "пользователю", "моему", "моей", "мой", "моя",
        "моего", "мою", "нашему", "нашей", "пожалуйста"
    )

    private fun detectApp(w: String): App? {
        return when (w) {
            "ватсап", "ватсапе", "ватсапп", "ватсапу", "вацап", "вацапе", "вотсап", "вотсапе",
            "ватцап", "whatsapp" -> App.WHATSAPP
            "телеграм", "телеграме", "телеграмм", "телеграмме", "телега", "телеге",
            "telegram" -> App.TELEGRAM
            "вк", "вконтакте", "контакте", "вкантакте" -> App.VK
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

    private fun normalizeNumber(raw: String): String {
        var d = raw.filter { it.isDigit() }
        if (d.length == 11 && d.startsWith("8")) {
            d = "7" + d.substring(1)
        } else if (d.length == 10 && d.startsWith("9")) {
            d = "7" + d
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
        if (tokens.size < 2) return null
        if (tokens[0].lowercase() !in verbs) return null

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

        // 4) Контакт
        val hasContacts = ContextCompat.checkSelfPermission(
            context, Manifest.permission.READ_CONTACTS
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasContacts && app != App.VK) {
            PhoneActions.requestPermissions(context, listOf(Manifest.permission.READ_CONTACTS))
            return "Разрешите доступ к контактам в появившемся окне и повторите команду."
        }

        var nameWords = 1
        var contact: PhoneActions.ContactMatch? = null
        if (hasContacts) {
            try {
                if (tokens.size >= 3) {
                    val two = PhoneActions.findContact(
                        context, listOf(tokens[0].lowercase(), tokens[1].lowercase())
                    )
                    if (two != null) {
                        contact = two
                        nameWords = 2
                    }
                }
                if (contact == null) {
                    contact = PhoneActions.findContact(context, listOf(tokens[0].lowercase()))
                }
            } catch (e: Exception) {
                CrashLogger.log("ОШИБКА ПОИСКА КОНТАКТА ДЛЯ СООБЩЕНИЯ", e)
            }
        }
        val number: String? = contact?.number
        if (app != App.VK && number == null) {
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

        // 6) Открываем нужное приложение
        val launched: Boolean = when (app) {
            App.WHATSAPP -> {
                val uri = Uri.parse("https://wa.me/${normalizeNumber(number ?: "")}?text=${Uri.encode(finalMsg)}")
                launch(context, listOf("com.whatsapp", "com.whatsapp.w4b")) { pkg ->
                    Intent(Intent.ACTION_VIEW, uri).setPackage(pkg)
                }
            }
            App.TELEGRAM -> {
                val uri = Uri.parse("tg://resolve?phone=${normalizeNumber(number ?: "")}")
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

        // 7) Передаём задачу службе, она нажмёт «Отправить»
        val needle: String? = if (app == App.VK) stem(tokens[0]) else null
        JarvisAccessibilityService.startTask(
            JarvisAccessibilityService.MessageTask(
                text = finalMsg,
                needle = needle,
                allowTyping = app != App.VK,
                appLabel = app.label,
                who = who
            )
        )
        return "Пишу: $who, ${app.label}. Текст: $finalMsg"
    }
}

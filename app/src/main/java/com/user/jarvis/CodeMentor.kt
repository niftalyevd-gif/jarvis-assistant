package com.user.jarvis

object CodeMentor {

    fun tryAnswer(raw: String): String? {
        val lower = raw.lowercase()
        val coding = listOf(
            "код", "kotlin", "котлин", "функци", "класс ", "gradle",
            "ошибк", "exception", "nullpointer", "краш", "вылет",
            "исправ", "баг", "корутин", "android", "андроид"
        ).any { lower.contains(it) }
        if (!coding) return null

        val rude = Personality.rudeModeEnabled
        val lead = if (rude) "Держи рабочий кусок, без поэзии." else "Готовое решение, сэр."

        val body = when {
            lower.contains("nullpointer") || lower.contains("null pointer") -> """
                $lead NullPointerException почти всегда значит, что объект ещё не создан.
                Проверь findViewById после setContentView и не вызывай методы у var, пока она null.
                Безопасный вызов: view?.text = "ок". Если это lateinit — убедись, что init уже прошёл.
            """.trimIndent()

            lower.contains("coroutine") || lower.contains("корутин") || lower.contains("main thread") -> """
                $lead Сеть и файлы не гоняй на главном потоке.
                lifecycleScope.launch { val data = withContext(Dispatchers.IO) { /* сеть */ }; /* UI тут */ }
                Не трогай View из Dispatchers.IO — вернись на Main.
            """.trimIndent()

            lower.contains("gradle") || lower.contains("сборк") || lower.contains("unresolved") -> """
                $lead Если Gradle пишет Unresolved reference: синхронизируй проект, проверь имя пакета и что зависимость есть в app/build.gradle.kts.
                Для этого проекта JDK 17, compileSdk 34, ABI только arm64-v8a.
            """.trimIndent()

            lower.contains("permission") || lower.contains("разрешен") || lower.contains("микрофон") -> """
                $lead Микрофон: в манифесте RECORD_AUDIO и запрос в рантайме до startListening.
                Фон: FOREGROUND_SERVICE и FOREGROUND_SERVICE_MICROPHONE, тип сервиса microphone.
                Без разрешения сервис будет молча падать в onError.
            """.trimIndent()

            lower.contains("напиши") || lower.contains("функци") || lower.contains("пример") -> """
                $lead Минимальная функция на Kotlin:

                fun reply(text: String): String {
                    val clean = text.trim()
                    if (clean.isEmpty()) return "Пусто."
                    return "Принял: \$clean"
                }

                Вызов: val answer = reply("привет"). Если нужно в фоне — оберни в withContext(Dispatchers.Default).
            """.trimIndent()

            else -> """
                $lead Скинь текст ошибки целиком или кусок функции. Пока общее правило: одна причина — один фикс, не переписывай файл целиком.
            """.trimIndent()
        }
        return body.replace('\n', ' ').replace(Regex("\\s+"), " ").trim()
    }
}

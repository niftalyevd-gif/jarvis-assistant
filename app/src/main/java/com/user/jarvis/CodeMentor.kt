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

        val lead = if (Personality.rudeModeEnabled) {
            "Держи рабочий кусок, без поэзии."
        } else {
            "Готовое решение, сэр."
        }

        val body = when {
            lower.contains("nullpointer") || lower.contains("null pointer") ->
                "$lead NullPointerException почти всегда значит, что объект ещё не создан. Проверь findViewById после setContentView и не вызывай методы у var, пока она null. Безопасный вызов: view?.text = ок."

            lower.contains("coroutine") || lower.contains("корутин") || lower.contains("main thread") ->
                "$lead Сеть и файлы не гоняй на главном потоке. lifecycleScope.launch, внутри withContext(Dispatchers.IO) для сети, к View возвращайся на Main."

            lower.contains("gradle") || lower.contains("сборк") || lower.contains("unresolved") ->
                "$lead Если Gradle пишет Unresolved reference: синхронизируй проект, проверь имя пакета и зависимость в app/build.gradle.kts. JDK 17, compileSdk 34, ABI только arm64-v8a."

            lower.contains("permission") || lower.contains("разрешен") || lower.contains("микрофон") ->
                "$lead Микрофон: RECORD_AUDIO в манифесте и запрос в рантайме до startListening. Фон: FOREGROUND_SERVICE и FOREGROUND_SERVICE_MICROPHONE."

            lower.contains("напиши") || lower.contains("функци") || lower.contains("пример") ->
                "$lead Минимальная функция: fun reply(text: String): String { val clean = text.trim(); if (clean.isEmpty()) return \"Пусто.\"; return \"Принял: \" + clean }"

            else ->
                "$lead Скинь текст ошибки целиком. Одна причина — один фикс, не переписывай файл целиком."
        }
        return body
    }
}

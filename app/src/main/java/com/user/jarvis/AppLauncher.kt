package com.user.jarvis

import android.content.Context
import android.content.Intent
import android.provider.Settings

class AppLauncher(private val context: Context) {

    private val packageManager = context.packageManager

    // Как ты говоришь -> какие пакеты открывать (по порядку, берётся первый установленный)
    private val aliasGroups: List<Pair<List<String>, List<String>>> = listOf(
        listOf("ватсап", "вотсап", "вацап", "ватцап", "ватсапп", "whatsapp", "вотс ап") to
            listOf("com.whatsapp", "com.whatsapp.w4b"),
        listOf("телеграм", "телеграмм", "телега", "тг", "telegram") to
            listOf("org.telegram.messenger", "org.telegram.messenger.web", "org.thunderdog.challegram"),
        listOf("ютуб", "ютюб", "youtube", "ю туб") to
            listOf("com.google.android.youtube"),
        listOf("инстаграм", "инста", "instagram") to
            listOf("com.instagram.android"),
        listOf("вк", "вконтакте", "в контакте") to
            listOf("com.vkontakte.android"),
        listOf("тикток", "тик ток", "tiktok") to
            listOf("com.zhiliaoapp.musically", "com.ss.android.ugc.trill"),
        listOf("хром", "браузер", "гугл хром", "chrome", "интернет") to
            listOf("com.android.chrome", "com.sec.android.app.sbrowser", "org.mozilla.firefox"),
        listOf("карты", "гугл карты", "навигатор") to
            listOf("com.google.android.apps.maps"),
        listOf("почта", "гмейл", "джимейл", "gmail") to
            listOf("com.google.android.gm"),
        listOf("плей маркет", "гугл плей", "маркет", "play market") to
            listOf("com.android.vending"),
        listOf("галерея", "фото", "гугл фото", "фотки") to
            listOf("com.google.android.apps.photos", "com.android.gallery3d", "com.miui.gallery", "com.sec.android.gallery3d", "com.transsion.gallery"),
        listOf("камера", "камеру", "фотоаппарат") to
            listOf("com.android.camera", "com.android.camera2", "com.google.android.GoogleCamera", "com.transsion.camera", "com.sec.android.app.camera"),
        listOf("калькулятор", "калькулятора") to
            listOf("com.google.android.calculator", "com.android.calculator2", "com.miui.calculator", "com.sec.android.app.popupcalculator", "com.transsion.calculator"),
        listOf("часы", "будильник") to
            listOf("com.google.android.deskclock", "com.android.deskclock", "com.transsion.deskclock"),
        listOf("телефон", "звонилка", "набор номера") to
            listOf("com.google.android.dialer", "com.android.dialer", "com.transsion.dialer"),
        listOf("контакты", "телефонная книга") to
            listOf("com.google.android.contacts", "com.android.contacts"),
        listOf("сообщения", "смс", "эсэмэс") to
            listOf("com.google.android.apps.messaging", "com.android.mms"),
        listOf("спотифай", "spotify") to
            listOf("com.spotify.music"),
        listOf("яндекс музыка", "яндекс музыку") to
            listOf("ru.yandex.music"),
        listOf("яндекс", "яндекс браузер") to
            listOf("com.yandex.browser", "ru.yandex.searchplugin")
    )

    private val aliasKeys: List<Pair<String, List<String>>> by lazy {
        aliasGroups.flatMap { (names, pkgs) -> names.map { key(it) to pkgs } }
    }

    private val settingsKey: String by lazy { key("настройки") }

    private val fillerWords = setOf(
        "открой", "открыть", "запусти", "запустить", "включи", "покажи", "зайди", "зайти",
        "мне", "приложение", "приложения", "программу", "программа", "пожалуйста", "ка", "в", "на"
    )

    fun openApp(spokenName: String): Boolean {
        val words = spokenName.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val cleanWords = words.filter { it !in fillerWords }
        val cleanQuery = cleanWords.joinToString(" ").trim()
        if (cleanQuery.isBlank()) return false

        // Если назвали пакет целиком (com.whatsapp)
        if (cleanQuery.contains('.') && !cleanQuery.contains(' ')) {
            if (launch(cleanQuery)) return true
        }

        val qKey = key(cleanQuery)
        if (qKey.isEmpty()) return false

        // Настройки телефона
        if (qKey == settingsKey || levenshtein(qKey, settingsKey) <= 2) {
            return try {
                val i = Intent(Settings.ACTION_SETTINGS)
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(i)
                true
            } catch (e: Exception) {
                CrashLogger.log("ОШИБКА ОТКРЫТИЯ НАСТРОЕК", e)
                false
            }
        }

        // 1) Готовые названия: точно или с небольшой опечаткой распознавания
        var bestAlias: List<String>? = null
        var bestAliasDist = Int.MAX_VALUE
        for ((aliasKey, pkgs) in aliasKeys) {
            val d = levenshtein(qKey, aliasKey)
            val allowed = if (aliasKey.length >= 5) 1 else 0
            if (d <= allowed && d < bestAliasDist) {
                bestAliasDist = d
                bestAlias = pkgs
            }
        }
        if (bestAlias != null) {
            for (pkg in bestAlias) {
                if (launch(pkg)) return true
            }
        }

        // 2) Поиск среди приложений, у которых есть значок на экране приложений
        val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val activities = try {
            packageManager.queryIntentActivities(mainIntent, 0)
        } catch (e: Exception) {
            CrashLogger.log("ОШИБКА СПИСКА ПРИЛОЖЕНИЙ", e)
            emptyList()
        }

        var bestPkg: String? = null
        var bestScore = Int.MAX_VALUE
        for (ri in activities) {
            val pkg = ri.activityInfo.packageName
            val label = ri.loadLabel(packageManager).toString()
            val lKey = key(label)
            if (lKey.isEmpty()) continue
            val s = score(qKey, lKey)
            if (s < bestScore) {
                bestScore = s
                bestPkg = pkg
            }
        }

        if (bestPkg != null && bestScore <= 6) {
            return launch(bestPkg)
        }
        return false
    }

    private fun isInstalled(pkg: String): Boolean =
        try {
            packageManager.getLaunchIntentForPackage(pkg) != null
        } catch (_: Exception) {
            false
        }

    /** Какое установленное приложение имел в виду пользователь (нужно для «закрой ватсап»). */
    fun resolvePackage(spokenName: String): String? {
        val words = spokenName.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val cleanQuery = words.filter { it !in fillerWords }.joinToString(" ").trim()
        if (cleanQuery.isBlank()) return null

        if (cleanQuery.contains('.') && !cleanQuery.contains(' ')) {
            return if (isInstalled(cleanQuery)) cleanQuery else null
        }

        val qKey = key(cleanQuery)
        if (qKey.isEmpty()) return null

        if (qKey == settingsKey || levenshtein(qKey, settingsKey) <= 2) return "com.android.settings"

        var bestAlias: List<String>? = null
        var bestAliasDist = Int.MAX_VALUE
        for ((aliasKey, pkgs) in aliasKeys) {
            val d = levenshtein(qKey, aliasKey)
            val allowed = if (aliasKey.length >= 5) 1 else 0
            if (d <= allowed && d < bestAliasDist) {
                bestAliasDist = d
                bestAlias = pkgs
            }
        }
        bestAlias?.firstOrNull { isInstalled(it) }?.let { return it }

        val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val activities = try {
            packageManager.queryIntentActivities(mainIntent, 0)
        } catch (e: Exception) {
            CrashLogger.log("ОШИБКА СПИСКА ПРИЛОЖЕНИЙ", e)
            emptyList()
        }
        var bestPkg: String? = null
        var bestScore = Int.MAX_VALUE
        for (ri in activities) {
            val lKey = key(ri.loadLabel(packageManager).toString())
            if (lKey.isEmpty()) continue
            val s = score(qKey, lKey)
            if (s < bestScore) {
                bestScore = s
                bestPkg = ri.activityInfo.packageName
            }
        }
        return if (bestPkg != null && bestScore <= 6) bestPkg else null
    }

    private fun launch(pkg: String): Boolean {
        val intent = packageManager.getLaunchIntentForPackage(pkg) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        return try {
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            CrashLogger.log("ОШИБКА ЗАПУСКА $pkg", e)
            false
        }
    }

    // Чем меньше число, тем лучше совпадение
    private fun score(q: String, l: String): Int {
        if (q == l) return 0
        if (q.length >= 3 && l.startsWith(q)) return 1
        if (q.length >= 3 && l.contains(q)) return 2
        if (l.length >= 4 && q.contains(l)) return 3
        val d = levenshtein(q, l)
        val allowed = maxOf(1, minOf(q.length, l.length) / 4)
        return if (d <= allowed) 3 + d else Int.MAX_VALUE
    }

    private fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(cur[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
            }
            val t = prev
            prev = cur
            cur = t
        }
        return prev[b.length]
    }

    // ---------- Ключ по звучанию: русские и английские названия приводятся к одному виду ----------

    private val cyr: Map<Char, String> = mapOf(
        'а' to "a", 'б' to "b", 'в' to "v", 'г' to "g", 'д' to "d", 'е' to "e",
        'ж' to "z", 'з' to "z", 'и' to "i", 'й' to "y", 'к' to "k", 'л' to "l",
        'м' to "m", 'н' to "n", 'о' to "o", 'п' to "p", 'р' to "r", 'с' to "s",
        'т' to "t", 'у' to "u", 'ф' to "f", 'х' to "h", 'ц' to "ts", 'ч' to "h",
        'ш' to "h", 'щ' to "h", 'ы' to "i", 'э' to "e", 'ю' to "yu", 'я' to "ya"
    )

    private fun key(raw: String): String {
        var s = raw.lowercase().replace('ё', 'е')
        s = s.replace("you", "yu").replace("oo", "u").replace("ou", "u").replace("ee", "i")
            .replace("ph", "f").replace("wh", "v").replace("w", "v").replace("ck", "k")
            .replace("ch", "h").replace("sh", "h").replace("x", "ks").replace("q", "k")
        s = s.replace(Regex("c(?=[eiy])"), "s").replace('c', 'k')

        val sb = StringBuilder()
        for (ch in s) {
            val mapped = cyr[ch]
            if (mapped != null) {
                sb.append(mapped)
            } else if (ch in 'a'..'z' || ch.isDigit()) {
                sb.append(ch)
            }
        }

        val collapsed = StringBuilder()
        for (ch in sb) {
            if (collapsed.isEmpty() || collapsed.last() != ch) collapsed.append(ch)
        }

        var r = collapsed.toString()
        if (r.length > 3 && r.endsWith("e")) r = r.dropLast(1)
        return r
    }

    fun stopOwnBackgroundWork() {}
}

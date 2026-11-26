package com.user.jarvis

import android.content.Context
import android.content.Intent

class AppLauncher(private val context: Context) {

    private val packageManager = context.packageManager

    private val aliases = mapOf(
        "вк" to listOf("vk", "вконтакте", "com.vkontakte.android"),
        "вконтакте" to listOf("vk", "com.vkontakte.android"),
        "тик ток" to listOf("tiktok", "тикток", "com.zhiliaoapp.musically", "com.ss.android.ugc.trill"),
        "тикток" to listOf("tiktok", "com.zhiliaoapp.musically", "com.ss.android.ugc.trill"),
        "телеграм" to listOf("telegram", "тг", "org.telegram.messenger"),
        "тг" to listOf("telegram", "org.telegram.messenger"),
        "ватсап" to listOf("whatsapp", "вотсап", "com.whatsapp"),
        "вотсап" to listOf("whatsapp", "com.whatsapp"),
        "ютуб" to listOf("youtube", "com.google.android.youtube"),
        "инстаграм" to listOf("instagram", "инста", "com.instagram.android"),
        "хром" to listOf("chrome", "браузер", "com.android.chrome"),
        "камера" to listOf("camera", "камеру"),
        "настройки" to listOf("settings", "настройку"),
        "галерея" to listOf("gallery", "фото", "гугл фото")
    )

    fun openApp(spokenName: String): Boolean {
        val cleanQuery = spokenName
            .replace(Regex("(?i)^(открой|запусти|включи)\\s+"), "")
            .trim()
            .lowercase()

        if (cleanQuery.isBlank()) return false

        val searchTerms = mutableListOf(cleanQuery)
        aliases[cleanQuery]?.let { searchTerms.addAll(it) }

        for (term in searchTerms) {
            val directIntent = packageManager.getLaunchIntentForPackage(term)
            if (directIntent != null) {
                directIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                context.startActivity(directIntent)
                return true
            }
        }

        val apps = packageManager.getInstalledApplications(0)
        val match = apps.firstOrNull { appInfo ->
            val label = packageManager.getApplicationLabel(appInfo).toString().lowercase()
            val pkg = appInfo.packageName.lowercase()
            searchTerms.any { term -> label.contains(term) || pkg.contains(term) }
        } ?: return false

        val launchIntent = packageManager.getLaunchIntentForPackage(match.packageName) ?: return false
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        context.startActivity(launchIntent)
        return true
    }

    fun stopOwnBackgroundWork() {}
}

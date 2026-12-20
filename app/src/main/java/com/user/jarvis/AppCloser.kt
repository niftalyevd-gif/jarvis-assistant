package com.user.jarvis

import android.content.Context
import android.content.Intent
import android.provider.Settings

/**
 * Настоящее закрытие приложений (не сворачивание): «закрой ватсап», «закрой это приложение»,
 * «закрой все приложения». Нажатия делает JarvisAccessibilityService.
 */
object AppCloser {

    private val verbRegex = Regex("^(закрой|закрыть|заверши|завершить|убей|выруби приложение|выключи приложение)\\s*(.*)$")

    private val fillers = setOf(
        "приложение", "приложения", "программу", "программа", "это", "его", "её", "текущее",
        "текущую", "пожалуйста", "мне", "сейчас", "окно"
    )

    private val allWords = setOf("все", "всё", "всю", "фоновые")

    fun isCloseCommand(lower: String): Boolean {
        if (lower.contains("джарвис") || lower.contains("выключись")) return false
        val m = verbRegex.find(lower) ?: return false
        val rest = m.groupValues[2]
        if (Regex("(таймер|будильник|заметк|чат|диалог|вкладк|дверь)").containsMatchIn(rest)) return false
        return true
    }

    fun handle(context: Context, lower: String, rude: Boolean): String {
        if (!JarvisAccessibilityService.isRunning()) {
            try {
                val i = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(i)
            } catch (e: Exception) {
                CrashLogger.log("ОШИБКА ОТКРЫТИЯ СПЕЦ. ВОЗМОЖНОСТЕЙ", e)
            }
            return "Чтобы закрывать приложения, включите службу «Jarvis» в специальных возможностях и повторите команду, сэр."
        }

        val rest = verbRegex.find(lower)?.groupValues?.get(2)?.trim() ?: ""
        val tokens = rest.split(Regex("\\s+")).filter { it.isNotEmpty() && it !in fillers }

        // Все приложения
        if (tokens.any { it in allWords }) {
            JarvisAccessibilityService.startCloseAll { ok ->
                JarvisCore.reportResult(ok)
                if (!ok) JarvisCore.speakQuick("Не нашёл кнопку очистки в списке приложений, сэр.")
            }
            return if (rude) "Чищу всё." else "Закрываю все приложения, сэр."
        }

        val pm = context.packageManager
        val pkg: String? = if (tokens.isEmpty()) {
            val fg = JarvisAccessibilityService.foregroundPackage()
            val home = try {
                pm.resolveActivity(
                    Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
                    android.content.pm.PackageManager.MATCH_DEFAULT_ONLY
                )?.activityInfo?.packageName
            } catch (_: Exception) {
                null
            }
            if (fg == null || fg == context.packageName || fg == home || fg == "com.android.systemui") {
                return if (rude) "Нечего закрывать, ты на рабочем столе." else "Сейчас нечего закрывать, сэр."
            }
            fg
        } else {
            val found = AppLauncher(context).resolvePackage(tokens.joinToString(" "))
            if (found == null) {
                return if (rude) "Нет у тебя такого приложения." else "Не нашёл приложение «${tokens.joinToString(" ")}», сэр."
            }
            found
        }

        if (pkg!! == context.packageName) {
            return "Себя закрывать не буду, сэр. Скажите «Джарвис, выключись», если нужно меня отключить."
        }

        val label = try {
            pm.getApplicationLabel(pm.getApplicationInfo(pkg!!, 0)).toString()
        } catch (_: Exception) {
            pkg!! 
        }

        JarvisAccessibilityService.startCloseApp(pkg!!, label) { ok, note ->
            JarvisUiState.log(
                JarvisUiState.Kind.INFO,
                if (ok) "Приложение закрыто: $label $note".trim() else "Не удалось закрыть: $label"
            )
            JarvisCore.reportResult(ok)
            if (!ok) JarvisCore.speakQuick("Не получилось закрыть $label, сэр.")
        }
        return if (rude) "Убиваю $label." else "Закрываю $label, сэр."
    }
}

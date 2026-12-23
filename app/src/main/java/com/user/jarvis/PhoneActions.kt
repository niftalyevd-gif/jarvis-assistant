package com.user.jarvis

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.os.Build
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.Settings
import androidx.core.content.ContextCompat
import java.util.Calendar

/**
 * Действия с телефоном по голосу: звонок, будильник, фонарик, Wi-Fi.
 * tryHandle возвращает текст ответа, если команда распознана, или null, если это не наша команда.
 */
object PhoneActions {

    private val unitWords = mapOf(
        "ноль" to 0, "нуль" to 0, "один" to 1, "одна" to 1, "одну" to 1, "два" to 2, "две" to 2,
        "три" to 3, "четыре" to 4, "пять" to 5, "шесть" to 6, "семь" to 7, "восемь" to 8,
        "девять" to 9, "десять" to 10, "одиннадцать" to 11, "двенадцать" to 12,
        "тринадцать" to 13, "четырнадцать" to 14, "пятнадцать" to 15, "шестнадцать" to 16,
        "семнадцать" to 17, "восемнадцать" to 18, "девятнадцать" to 19
    )
    private val tensWords = mapOf(
        "двадцать" to 20, "тридцать" to 30, "сорок" to 40, "пятьдесят" to 50
    )

    private val callFillers = setOf(
        "пожалуйста", "мне", "абоненту", "контакту", "моему", "моей", "мой", "моя", "моего", "мою",
        "нашему", "нашей"
    )

    fun tryHandle(context: Context, text: String): String? {
        val lower = text.lowercase().trim()
        val rude = Personality.rudeModeEnabled

        // Будильники: несколько времён, дни недели, выключение
        AlarmTools.tryHandle(context, lower, rude)?.let { return it }

        // Сообщения: «напиши в ватсап Диме привет и отправь»
        val messageReply = MessageActions.tryHandle(context, text)
        if (messageReply != null) return messageReply

        // Сценарии, режим за рулём, музыка, поиск по телефону, перевод, скриншот
        Scenes.tryHandle(context, lower, rude)?.let { return it }
        DrivingMode.tryHandle(context, lower, rude)?.let { return it }
        MusicControl.tryHandle(context, lower, rude)?.let { return it }
        PhoneSearch.tryHandle(context, lower, rude)?.let { return it }
        Translator.tryHandle(context, lower, rude)?.let { return it }
        ScreenActions.tryHandle(context, lower, rude)?.let { return it }

        // Заряд, время, дата, громкость, яркость, «Не беспокоить»
        PhoneControls.tryHandle(context, lower, rude)?.let { return it }

        // Настоящее закрытие приложений («закрой ватсап»)
        if (AppCloser.isCloseCommand(lower)) return AppCloser.handle(context, lower, rude)

        if (lower.contains("фонар")) return handleFlashlight(context, lower, rude)
        if (isWifiCommand(lower)) return handleWifi(context, rude)
        if (isBluetoothCommand(lower)) return handleBluetooth(context, rude)
        if (Regex("^(позвони|набери|вызови|звони)\\s+.+").containsMatchIn(lower)) {
            return handleCall(context, lower, rude)
        }
        if (lower.contains("будильник") || lower.startsWith("разбуди")) {
            return handleAlarm(context, lower, rude)
        }
        return null
    }

    private fun newTask(intent: Intent): Intent {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return intent
    }

    // ---------- Разрешения ----------

    fun requestPermissions(context: Context, perms: List<String>) {
        try {
            val i = Intent(context, PermissionsActivity::class.java)
            i.putExtra("perms", perms.toTypedArray())
            context.startActivity(newTask(i))
        } catch (e: Exception) {
            CrashLogger.log("ОШИБКА ЗАПРОСА РАЗРЕШЕНИЙ", e)
        }
    }

    fun missingPermissions(context: Context, perms: List<String>): List<String> {
        return perms.filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
    }

    // ---------- Фонарик ----------

    private fun handleFlashlight(context: Context, lower: String, rude: Boolean): String {
        val off = Regex("(выключ|отключ|погаси|выруб|убери|гаси)").containsMatchIn(lower)
        val on = !off
        try {
            val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            var torchId: String? = null
            for (cid in cm.cameraIdList) {
                val ch = cm.getCameraCharacteristics(cid)
                val hasFlash = ch.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                val facing = ch.get(CameraCharacteristics.LENS_FACING)
                if (hasFlash && facing == CameraCharacteristics.LENS_FACING_BACK) {
                    torchId = cid
                    break
                }
            }
            if (torchId == null) {
                return if (rude) "Нет у тебя вспышки, нечем светить." else "Не нашёл вспышку на этом телефоне, сэр."
            }
            cm.setTorchMode(torchId, on)
            return if (on) {
                if (rude) "Свет включён, не слепи себя." else "Фонарик включён, сэр."
            } else {
                if (rude) "Погасил." else "Фонарик выключен, сэр."
            }
        } catch (e: Exception) {
            CrashLogger.log("ОШИБКА ФОНАРИКА", e)
            return if (rude) "Фонарик не слушается." else "Не получилось управлять фонариком, сэр."
        }
    }

    // ---------- Wi-Fi ----------

    private fun isWifiCommand(lower: String): Boolean {
        val wifi = Regex("(вай\\s*-?\\s*фай|вайфай|wi-?\\s?fi|вифи)").containsMatchIn(lower)
        val verb = Regex("(включи|выключи|отключи|подключи|выруби|вруби|открой|настрой)").containsMatchIn(lower)
        return wifi && verb
    }

    private fun handleWifi(context: Context, rude: Boolean): String {
        return try {
            val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                Intent(Settings.Panel.ACTION_WIFI)
            } else {
                Intent(Settings.ACTION_WIFI_SETTINGS)
            }
            context.startActivity(newTask(intent))
            if (rude) {
                "Открыл панель Wi-Fi. Android не даёт включать его самому, нажми переключатель."
            } else {
                "Открываю панель Wi-Fi, сэр. Android не позволяет включать его программно, нажмите переключатель."
            }
        } catch (e: Exception) {
            CrashLogger.log("ОШИБКА WI-FI", e)
            "Не удалось открыть настройки Wi-Fi."
        }
    }

    // ---------- Bluetooth ----------

    private fun isBluetoothCommand(lower: String): Boolean {
        val bt = Regex("(блютуз|блютус|блютус|блю\\s*тус|блю\\s*туз|bluetooth|синий зуб)").containsMatchIn(lower)
        val verb = Regex("(включи|выключи|отключи|подключи|выруби|вруби|открой|настрой)").containsMatchIn(lower)
        return bt && verb
    }

    private fun handleBluetooth(context: Context, rude: Boolean): String {
        return try {
            context.startActivity(newTask(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)))
            if (rude) {
                "Открыл настройки Bluetooth. Включить его самому Android не даёт, нажми переключатель."
            } else {
                "Открываю настройки Bluetooth, сэр. Android не позволяет включать его программно, нажмите переключатель."
            }
        } catch (e: Exception) {
            CrashLogger.log("ОШИБКА BLUETOOTH", e)
            "Не удалось открыть настройки Bluetooth."
        }
    }

    // ---------- Звонок ----------

    private fun handleCall(context: Context, lower: String, rude: Boolean): String {
        val missing = missingPermissions(
            context,
            listOf(Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE)
        )
        if (missing.isNotEmpty()) {
            requestPermissions(context, missing)
            return "Разрешите доступ к контактам и звонкам в появившемся окне и повторите команду."
        }

        val words = lower
            .replace(Regex("^(позвони|набери|вызови|звони)\\s+"), "")
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() && !callFillers.contains(it) }
        if (words.isEmpty()) {
            return if (rude) "Кому звонить-то?" else "Кому позвонить, сэр?"
        }
        val query = words.joinToString(" ")

        // Если назвали сам номер цифрами
        if (Regex("^[+\\d\\s()-]{5,}$").matches(query)) {
            val number = query.filter { it.isDigit() || it == '+' }
            return dial(context, number, number, rude)
        }

        val contact = try {
            val match = ContactMatcher.find(context, words.map { it.lowercase() })
            if (match != null) ContactMatch(match.name, match.number, 1) else null
        } catch (e: Exception) {
            CrashLogger.log("ОШИБКА ПОИСКА КОНТАКТА", e)
            null
        }
        if (contact == null) {
            return if (rude) "Нет у тебя в контактах никакого «$query»." else "Не нашёл в контактах «$query», сэр."
        }
        return dial(context, contact.number, contact.name, rude)
    }

    private fun dial(context: Context, number: String, name: String, rude: Boolean): String {
        return try {
            val intent = Intent(Intent.ACTION_CALL, Uri.fromParts("tel", number, null))
            context.startActivity(newTask(intent))
            if (rude) "Звоню: $name." else "Звоню: $name, сэр."
        } catch (e: Exception) {
            CrashLogger.log("ОШИБКА ЗВОНКА", e)
            "Не получилось позвонить."
        }
    }

    class ContactMatch(val name: String, val number: String, val score: Int)

    fun findContact(context: Context, words: List<String>): ContactMatch? {
        var best: ContactMatch? = null
        val cursor = context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER
            ),
            null, null, null
        ) ?: return null

        cursor.use { c ->
            val nameIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            val numIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
            if (nameIdx < 0 || numIdx < 0) return null
            while (c.moveToNext()) {
                val name = c.getString(nameIdx) ?: continue
                val number = c.getString(numIdx) ?: continue
                val score = scoreName(name.lowercase(), words)
                val current = best
                if (score > 0 && (current == null || score > current.score)) {
                    best = ContactMatch(name, number, score)
                }
            }
        }
        return best
    }

    // Убирает падежные окончания: «маме» -> «мам», «Диме» -> «дим»
    private fun stem(w: String): String {
        var s = w
        var n = 0
        while (n < 2 && s.length > 3 && "аяеуиыоюёьй".contains(s.last())) {
            s = s.dropLast(1)
            n++
        }
        return s
    }

    private fun wordQuality(spoken: String, token: String): Int {
        if (spoken == token) return 3
        val a = stem(spoken)
        val b = stem(token)
        if (a == b && a.length >= 2) return 2
        if (a.length >= 3 && b.startsWith(a)) return 1
        return 0
    }

    private fun scoreName(nameLower: String, words: List<String>): Int {
        val tokens = nameLower.split(Regex("[\\s]+")).filter { it.isNotBlank() }
        if (tokens.isEmpty()) return 0
        var total = 0
        for (w in words) {
            var bestQ = 0
            for (t in tokens) {
                val q = wordQuality(w, t)
                if (q > bestQ) bestQ = q
            }
            if (bestQ == 0) return 0
            total += bestQ
        }
        if (tokens.size == words.size) total += 1
        return total
    }

    // ---------- Будильник ----------

    private fun extractNumbers(lower: String): List<Int> {
        val tokens = lower.split(Regex("[^а-яё0-9]+")).filter { it.isNotEmpty() }
        val result = ArrayList<Int>()
        var i = 0
        while (i < tokens.size) {
            val t = tokens[i]
            val digits = t.toIntOrNull()
            if (digits != null) {
                result.add(digits)
            } else if (tensWords.containsKey(t)) {
                var v = tensWords.getValue(t)
                val next = tokens.getOrNull(i + 1)
                val nv = if (next != null) unitWords[next] else null
                if (nv != null && nv in 1..9) {
                    v += nv
                    i++
                }
                result.add(v)
            } else if (unitWords.containsKey(t)) {
                result.add(unitWords.getValue(t))
            }
            i++
        }
        return result
    }

    private fun handleAlarm(context: Context, lower: String, rude: Boolean): String {
        if (Regex("(отмени|удали|выключи|отключи|убери)").containsMatchIn(lower)) {
            return "Отменить будильник я не могу, сделайте это в приложении «Часы», сэр."
        }

        val nums = extractNumbers(lower)
        var hour: Int
        var minute: Int

        if (lower.contains("через")) {
            val cal = Calendar.getInstance()
            if (lower.contains("полчаса")) {
                cal.add(Calendar.MINUTE, 30)
            } else {
                val n = nums.firstOrNull() ?: if (lower.contains("час")) 1 else null
                if (n == null) {
                    return if (rude) "Через сколько? Назови время." else "Через сколько времени, сэр?"
                }
                if (lower.contains("час") && !lower.contains("минут")) {
                    cal.add(Calendar.HOUR_OF_DAY, n)
                } else {
                    cal.add(Calendar.MINUTE, n)
                }
            }
            hour = cal.get(Calendar.HOUR_OF_DAY)
            minute = cal.get(Calendar.MINUTE)
        } else {
            if (nums.isEmpty()) {
                return if (rude) "На какое время? Назови часы и минуты." else "На какое время поставить, сэр?"
            }
            hour = nums[0]
            minute = when {
                nums.size >= 3 && nums[1] == 0 -> nums[2]
                nums.size >= 2 -> nums[1]
                else -> 0
            }
            if (lower.contains("вечера") && hour in 1..11) hour += 12
            if (lower.contains("дня") && hour in 1..6) hour += 12
            if (lower.contains("ночи") && hour == 12) hour = 0
            if (lower.contains("утра") && hour == 12) hour = 0
        }

        if (hour !in 0..23 || minute !in 0..59) {
            return if (rude) "Такого времени не бывает." else "Не понял время, сэр. Повторите, пожалуйста."
        }

        return try {
            val intent = Intent(AlarmClock.ACTION_SET_ALARM)
                .putExtra(AlarmClock.EXTRA_HOUR, hour)
                .putExtra(AlarmClock.EXTRA_MINUTES, minute)
                .putExtra(AlarmClock.EXTRA_MESSAGE, "Атлас")
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            context.startActivity(newTask(intent))
            val label = String.format("%02d:%02d", hour, minute)
            if (rude) "Будильник на $label. Не проспи." else "Ставлю будильник на $label, сэр."
        } catch (e: Exception) {
            CrashLogger.log("ОШИБКА БУДИЛЬНИКА", e)
            "Не получилось поставить будильник."
        }
    }
}

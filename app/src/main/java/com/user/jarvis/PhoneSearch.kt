package com.user.jarvis

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.provider.CalendarContract
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Поиск по телефону: события календаря, файлы по имени, количество фото за день.
 *  «какие у меня сегодня события», «что в календаре завтра»,
 *  «найди файл отчёт», «сколько у меня фото сегодня».
 */
object PhoneSearch {

    fun tryHandle(context: Context, lower: String, rude: Boolean): String? {
        val l = lower.trim()

        // Файлы
        val file = Regex("^(?:найди|найти|поищи|где)\\s+(?:мой\\s+|моя\\s+|мои\\s+)?(?:файл|файлы|документ|документы|папку|картинку|видео)\\s+(.+)$").find(l)
        if (file != null) return findFile(context, file.groupValues[1].trim(), rude)

        // Фото
        if (l.contains("сколько") && Regex("(фото|фотограф|снимк|картинок)").containsMatchIn(l)) {
            return photoCount(context, l, rude)
        }

        // Календарь
        val calendarWord = Regex("(календар|событи|встреч|мои дела|мои планы)").containsMatchIn(l)
        val askWord = Regex("(какие|что|покажи|скажи|есть ли|мои|прочитай)").containsMatchIn(l)
        val whatToday = Regex("^что у меня (сегодня|завтра|послезавтра)").containsMatchIn(l)
        if ((calendarWord && askWord) || whatToday) return calendar(context, l, rude)

        return null
    }

    private fun has(context: Context, perm: String): Boolean =
        ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED

    private fun dayOffset(l: String): Int = when {
        l.contains("послезавтра") -> 2
        l.contains("завтра") -> 1
        l.contains("вчера") -> -1
        else -> 0
    }

    private fun dayStart(offset: Int): Long {
        val c = Calendar.getInstance()
        c.set(Calendar.HOUR_OF_DAY, 0)
        c.set(Calendar.MINUTE, 0)
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        c.add(Calendar.DAY_OF_MONTH, offset)
        return c.timeInMillis
    }

    private fun dayName(offset: Int): String = when (offset) {
        -1 -> "вчера"
        1 -> "завтра"
        2 -> "послезавтра"
        else -> "сегодня"
    }

    // ---------- Календарь ----------

    private fun calendar(context: Context, l: String, rude: Boolean): String {
        if (!has(context, Manifest.permission.READ_CALENDAR)) {
            PhoneActions.requestPermissions(context, listOf(Manifest.permission.READ_CALENDAR))
            return "Разрешите доступ к календарю и повторите команду, сэр."
        }
        val off = dayOffset(l).coerceAtLeast(0)
        val from = dayStart(off)
        val to = from + 86_400_000L

        val builder = CalendarContract.Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(builder, from)
        ContentUris.appendId(builder, to)

        val events = ArrayList<String>()
        try {
            context.contentResolver.query(
                builder.build(),
                arrayOf(
                    CalendarContract.Instances.TITLE,
                    CalendarContract.Instances.BEGIN,
                    CalendarContract.Instances.ALL_DAY
                ),
                null,
                null,
                "${CalendarContract.Instances.BEGIN} ASC"
            )?.use { c ->
                val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
                while (c.moveToNext() && events.size < 20) {
                    val title = c.getString(0)?.trim().orEmpty().ifBlank { "без названия" }
                    val allDay = c.getInt(2) == 1
                    events.add(if (allDay) "весь день — $title" else "в ${fmt.format(Date(c.getLong(1)))} — $title")
                }
            }
        } catch (e: Throwable) {
            CrashLogger.log("ОШИБКА ЧТЕНИЯ КАЛЕНДАРЯ", e)
            return "Не получилось прочитать календарь, сэр."
        }

        val day = dayName(off)
        if (events.isEmpty()) {
            return if (rude) "На $day пусто, отдыхай." else "На $day событий нет, сэр."
        }
        val shown = events.take(5).joinToString("; ")
        val more = if (events.size > 5) " И ещё ${events.size - 5}." else ""
        return "События на $day, сэр: $shown.$more"
    }

    // ---------- Фото ----------

    private fun photoCount(context: Context, l: String, rude: Boolean): String {
        val perm = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES
        else Manifest.permission.READ_EXTERNAL_STORAGE
        if (!has(context, perm)) {
            PhoneActions.requestPermissions(context, listOf(perm))
            return "Разрешите доступ к фото и повторите команду, сэр."
        }
        val off = dayOffset(l).coerceAtMost(0)
        val from = dayStart(off) / 1000L
        val to = from + 86_400L
        return try {
            var count = 0
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Images.Media._ID),
                "${MediaStore.Images.Media.DATE_ADDED} >= ? AND ${MediaStore.Images.Media.DATE_ADDED} < ?",
                arrayOf(from.toString(), to.toString()),
                null
            )?.use { count = it.count }
            val day = dayName(off)
            if (count == 0) {
                if (rude) "За $day фото нет." else "За $day фото нет, сэр."
            } else {
                "Фото за $day: $count. Скажите «открой галерею», чтобы посмотреть, сэр."
            }
        } catch (e: Throwable) {
            CrashLogger.log("ОШИБКА ПОДСЧЁТА ФОТО", e)
            "Не получилось посчитать фото, сэр."
        }
    }

    // ---------- Файлы ----------

    private fun findFile(context: Context, query: String, rude: Boolean): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
            return "Для поиска файлов нужен «Доступ ко всем файлам». Включите его в настройках приложения, сэр."
        }
        val words = query.lowercase().replace('ё', 'е').split(" ")
            .filter { it.length >= 3 }
            .map { it.take(5) }
        if (words.isEmpty()) return "Назовите имя файла подлиннее, сэр."

        Thread {
            val found = try {
                searchFiles(words)
            } catch (e: Throwable) {
                CrashLogger.log("ОШИБКА ПОИСКА ФАЙЛОВ", e)
                emptyList()
            }
            if (found.isEmpty()) {
                JarvisCore.reportResult(false)
                JarvisCore.speakQuick(if (rude) "Нет такого файла." else "Не нашёл файл «$query», сэр.")
            } else {
                val first = found.first()
                val parent = first.parentFile?.name ?: ""
                JarvisCore.reportResult(true)
                JarvisCore.postChat(found.take(3).joinToString("\n") { it.absolutePath })
                JarvisCore.speakOnly(
                    "Нашёл ${found.size} ${if (found.size == 1) "файл" else "файлов"}, сэр. " +
                        "Первый: ${first.name}, в папке $parent."
                )
            }
        }.start()
        return if (rude) "Ищу, не тормози." else "Ищу файл, сэр."
    }

    private fun searchFiles(words: List<String>): List<File> {
        val root = Environment.getExternalStorageDirectory()
        val out = ArrayList<File>()
        val queue = ArrayDeque<Pair<File, Int>>()
        queue.add(root to 0)
        var scanned = 0
        while (queue.isNotEmpty() && scanned < 40_000 && out.size < 40) {
            val (dir, depth) = queue.removeFirst()
            val list = dir.listFiles() ?: continue
            for (f in list) {
                scanned++
                val name = f.name
                if (name.startsWith(".")) continue
                if (f.isDirectory) {
                    if (depth < 5 && name != "Android") queue.add(f to depth + 1)
                } else {
                    val ln = name.lowercase().replace('ё', 'е')
                    if (words.all { ln.contains(it) }) out.add(f)
                }
            }
        }
        return out.sortedByDescending { it.lastModified() }
    }
}

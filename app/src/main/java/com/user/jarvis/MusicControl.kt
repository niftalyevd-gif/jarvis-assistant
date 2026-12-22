package com.user.jarvis

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.view.KeyEvent

/**
 * Управление музыкой: сначала пробуждает активный или установленный плеер через
 * INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH / пакет плеера, затем дожимает KEYCODE_MEDIA_PLAY.
 */
object MusicControl {

    private val handler = Handler(Looper.getMainLooper())

    private val knownPlayers = listOf(
        "ru.yandex.music",
        "com.spotify.music",
        "com.vkontakte.android",
        "com.google.android.apps.youtube.music",
        "com.sec.android.app.music",
        "com.miui.player",
        "com.apple.android.music",
        "org.videolan.vlc",
        "com.aimp.player"
    )

    fun sendKey(context: Context, keyCode: Int) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val now = SystemClock.uptimeMillis()
        am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
        am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
    }

    fun tryHandle(context: Context, lower: String, rude: Boolean): String? {
        val l = lower.trim().replace('ё', 'е')

        val song = Regex("^(?:включи|поставь|запусти|найди и включи|играй)\\s+(?:песню|трек|композицию)\\s+(.+)$").find(l)
        if (song != null) return playSong(context, song.groupValues[1].trim(), rude)

        val musicWord = Regex("(музык|песн|трек|плеер|композици)").containsMatchIn(l)

        if (Regex("^(?:включи|запусти|поставь|продолжи|играй)\\s+(?:мою\\s+|какую-нибудь\\s+)?(?:музыку|песню|плеер)$").matches(l) ||
            Regex("^(?:продолжи|возобнови)(?:\\s+воспроизведение)?$").matches(l)
        ) {
            return play(context, rude)
        }

        if (Regex("^(?:пауза|поставь на паузу|поставь паузу|останови музыку|выключи музыку|стоп музыка|останови песню|выключи песню)$")
                .matches(l)
        ) {
            sendKey(context, KeyEvent.KEYCODE_MEDIA_PAUSE)
            return if (rude) "Заткнул музыку." else "Музыка на паузе, сэр."
        }

        val next = Regex("(следующ|дальше|переключи|пропусти)").containsMatchIn(l)
        if (musicWord && next && !l.contains("предыдущ")) {
            sendKey(context, KeyEvent.KEYCODE_MEDIA_NEXT)
            return if (rude) "Листаю дальше." else "Следующий трек, сэр."
        }
        if (Regex("^(?:следующая|следующий|следующую)(?:\\s+(?:песня|трек|песню|композиция))?$").matches(l)) {
            sendKey(context, KeyEvent.KEYCODE_MEDIA_NEXT)
            return if (rude) "Листаю дальше." else "Следующий трек, сэр."
        }

        if (musicWord && Regex("(предыдущ|прошлую|прошлая|вернись назад|верни прошлую)").containsMatchIn(l)) {
            sendKey(context, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            return if (rude) "Назад так назад." else "Предыдущий трек, сэр."
        }
        if (Regex("^(?:предыдущая|предыдущий|предыдущую)(?:\\s+(?:песня|трек|песню|композиция))?$").matches(l)) {
            sendKey(context, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            return if (rude) "Назад так назад." else "Предыдущий трек, сэр."
        }

        return null
    }

    private fun play(context: Context, rude: Boolean): String {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val pm = context.packageManager

        // 1. Если сессия уже жива в памяти — сразу запускаем воспроизведение
        sendKey(context, KeyEvent.KEYCODE_MEDIA_PLAY)

        handler.postDelayed({
            if (am.isMusicActive) return@postDelayed

            // 2. Будим конкретный установленный плеер напрямую
            val playerPkg = knownPlayers.firstOrNull { pm.getLaunchIntentForPackage(it) != null }
            if (playerPkg != null) {
                try {
                    val mediaStart = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
                        setPackage(playerPkg)
                        putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
                        putExtra(SearchManager.QUERY, "")
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    if (mediaStart.resolveActivity(pm) != null) {
                        context.startActivity(mediaStart)
                    } else {
                        pm.getLaunchIntentForPackage(playerPkg)?.let { launch ->
                            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            context.startActivity(launch)
                        }
                    }
                    handler.postDelayed({
                        if (!am.isMusicActive) sendKey(context, KeyEvent.KEYCODE_MEDIA_PLAY)
                    }, 900L)
                    handler.postDelayed({
                        if (!am.isMusicActive) sendKey(context, KeyEvent.KEYCODE_MEDIA_PLAY)
                    }, 2200L)
                    return@postDelayed
                } catch (e: Throwable) {
                    CrashLogger.log("ОШИБКА ПРЯМОГО ЗАПУСКА ПЛЕЕРА", e)
                }
            }

            // 3. Общий системный запрос на воспроизведение
            try {
                val searchPlay = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
                    putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
                    putExtra(SearchManager.QUERY, "")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                if (searchPlay.resolveActivity(pm) != null) {
                    context.startActivity(searchPlay)
                } else {
                    val fallback = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MUSIC)
                    fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(fallback)
                }
                handler.postDelayed({
                    if (!am.isMusicActive) sendKey(context, KeyEvent.KEYCODE_MEDIA_PLAY)
                }, 1400L)
            } catch (e: Throwable) {
                CrashLogger.log("ОШИБКА ОТКРЫТИЯ МУЗЫКАЛЬНОГО ПРИЛОЖЕНИЯ", e)
            }
        }, 450L)

        return if (rude) "Врубаю музыку." else "Включаю музыку, сэр."
    }

    private fun playSong(context: Context, query: String, rude: Boolean): String {
        return try {
            val i = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
                putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
                putExtra(SearchManager.QUERY, query)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(i)
            handler.postDelayed({ sendKey(context, KeyEvent.KEYCODE_MEDIA_PLAY) }, 1200L)
            if (rude) "Ищу «$query»." else "Ищу «$query», сэр."
        } catch (e: Throwable) {
            CrashLogger.log("ОШИБКА ПОИСКА ПЕСНИ", e)
            if (rude) "Нет у тебя плеера, который такое умеет." else "Не нашёл плеер, который умеет искать песни, сэр."
        }
    }
}

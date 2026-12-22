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
        "Музыка Visha",
        "com.spotify.music",
        "com.google.android.apps.youtube.music",
        "com.afmobi.boomplayer",
        "com.transsion.music",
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
            transport(context, KeyEvent.KEYCODE_MEDIA_PAUSE)
            return if (rude) "Заткнул музыку." else "Музыка на паузе, сэр."
        }

        val next = Regex("(следующ|дальше|переключи|пропусти)").containsMatchIn(l)
        if (musicWord && next && !l.contains("предыдущ")) {
            transport(context, KeyEvent.KEYCODE_MEDIA_NEXT)
            return if (rude) "Листаю дальше." else "Следующий трек, сэр."
        }
        if (Regex("^(?:следующая|следующий|следующую)(?:\\s+(?:песня|трек|песню|композиция))?$").matches(l)) {
            transport(context, KeyEvent.KEYCODE_MEDIA_NEXT)
            return if (rude) "Листаю дальше." else "Следующий трек, сэр."
        }

        if (musicWord && Regex("(предыдущ|прошлую|прошлая|вернись назад|верни прошлую)").containsMatchIn(l)) {
            transport(context, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            return if (rude) "Назад так назад." else "Предыдущий трек, сэр."
        }
        if (Regex("^(?:предыдущая|предыдущий|предыдущую)(?:\\s+(?:песня|трек|песню|композиция))?$").matches(l)) {
            transport(context, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            return if (rude) "Назад так назад." else "Предыдущий трек, сэр."
        }

        return null
    }

    /** Активный плеер напрямую (работает, если Атласу выдан доступ к уведомлениям). */
    private fun controller(context: Context): android.media.session.MediaController? {
        return try {
            val msm = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as android.media.session.MediaSessionManager
            msm.getActiveSessions(android.content.ComponentName(context, JarvisNotificationListener::class.java)).firstOrNull()
        } catch (_: Throwable) {
            null
        }
    }

    private fun transport(context: Context, keyCode: Int) {
        val c = controller(context)
        if (c != null) {
            try {
                when (keyCode) {
                    KeyEvent.KEYCODE_MEDIA_PLAY -> c.transportControls.play()
                    KeyEvent.KEYCODE_MEDIA_PAUSE -> c.transportControls.pause()
                    KeyEvent.KEYCODE_MEDIA_NEXT -> c.transportControls.skipToNext()
                    KeyEvent.KEYCODE_MEDIA_PREVIOUS -> c.transportControls.skipToPrevious()
                    else -> sendKey(context, keyCode)
                }
                return
            } catch (_: Throwable) {
            }
        }
        sendKey(context, keyCode)
    }

    private fun play(context: Context, rude: Boolean): String {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val pm = context.packageManager

        // 1. Плеер уже открыт (даже на паузе): запускаем напрямую
        if (controller(context) != null) {
            transport(context, KeyEvent.KEYCODE_MEDIA_PLAY)
            return if (rude) "Врубаю музыку." else "Включаю музыку, сэр."
        }
        sendKey(context, KeyEvent.KEYCODE_MEDIA_PLAY)

        handler.postDelayed({
            if (am.isMusicActive) return@postDelayed
            try {
                // 2. Открываем установленный музыкальный плеер (ВК и общий поиск не трогаем)
                val pkg = knownPlayers.firstOrNull { pm.getLaunchIntentForPackage(it) != null }
                val launch = (if (pkg != null) pm.getLaunchIntentForPackage(pkg) else null)
                    ?: Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MUSIC)
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(launch)

                // 3. Даём плееру открыться и нажимаем «Играть»
                handler.postDelayed({
                    transport(context, KeyEvent.KEYCODE_MEDIA_PLAY)
                    handler.postDelayed({
                        if (!am.isMusicActive && JarvisAccessibilityService.isRunning()) {
                            JarvisAccessibilityService.clickSequence(
                                listOf(listOf("воспроизвести", "играть", "слушать", "play", "перемешать", "shuffle"))
                            ) { _ -> }
                        }
                    }, 2200L)
                }, 3200L)
            } catch (e: Throwable) {
                CrashLogger.log("ОШИБКА ОТКРЫТИЯ МУЗЫКАЛЬНОГО ПРИЛОЖЕНИЯ", e)
            }
        }, 1200L)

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

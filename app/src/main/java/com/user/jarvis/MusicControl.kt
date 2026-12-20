package com.user.jarvis

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.KeyEvent

/**
 * Управление музыкой через медиакнопки: работает с любым плеером (Spotify, Яндекс Музыка, YouTube Music, ...).
 * «включи музыку», «пауза», «следующая песня», «предыдущая песня», «включи песню …».
 */
object MusicControl {

    private val handler = Handler(Looper.getMainLooper())

    fun sendKey(context: Context, keyCode: Int) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
    }

    fun tryHandle(context: Context, lower: String, rude: Boolean): String? {
        val l = lower.trim()

        // Конкретная песня: «включи песню кино группа крови»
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
        sendKey(context, KeyEvent.KEYCODE_MEDIA_PLAY)

        // Если через пару секунд ничего не играет, открываем музыкальное приложение и пробуем ещё раз
        handler.postDelayed({
            if (!am.isMusicActive) {
                try {
                    val i = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MUSIC)
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(i)
                    handler.postDelayed({ sendKey(context, KeyEvent.KEYCODE_MEDIA_PLAY) }, 2500L)
                } catch (e: Throwable) {
                    CrashLogger.log("ОШИБКА ОТКРЫТИЯ МУЗЫКАЛЬНОГО ПРИЛОЖЕНИЯ", e)
                }
            }
        }, 1800L)

        return if (rude) "Врубаю музыку." else "Включаю музыку, сэр."
    }

    private fun playSong(context: Context, query: String, rude: Boolean): String {
        return try {
            val i = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
            i.putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
            i.putExtra(SearchManager.QUERY, query)
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(i)
            if (rude) "Ищу «$query»." else "Ищу «$query», сэр."
        } catch (e: Throwable) {
            CrashLogger.log("ОШИБКА ПОИСКА ПЕСНИ", e)
            if (rude) "Нет у тебя плеера, который такое умеет." else "Не нашёл плеер, который умеет искать песни, сэр."
        }
    }
}

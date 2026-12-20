package com.user.jarvis

import android.content.Context
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Handler
import android.os.Looper

/**
 * «Найди мой телефон» — включает максимальную громкость и проигрывает рингтон \~25 секунд.
 */
object FindPhone {

    private var player: MediaPlayer? = null
    private val handler = Handler(Looper.getMainLooper())

    fun tryHandle(context: Context, lower: String, rude: Boolean): String? {
        val l = lower.trim()
        if (!(l.contains("найди телефон") || l.contains("найди мой телефон") ||
                l.contains("где телефон") || l.contains("позови телефон") ||
                l.contains("телефон звени") || l.contains("зазвени"))) {
            return null
        }

        try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val max = am.getStreamMaxVolume(AudioManager.STREAM_RING)
            am.setStreamVolume(AudioManager.STREAM_RING, max, 0)
            am.setStreamVolume(AudioManager.STREAM_MUSIC, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC), 0)

            stop()

            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            player = MediaPlayer().apply {
                setDataSource(context, uri)
                setAudioStreamType(AudioManager.STREAM_RING)
                isLooping = true
                prepare()
                start()
            }

            handler.postDelayed({ stop() }, 25_000L)

            return if (rude) "Звоню на полную. Ищи." else "Включаю громкий сигнал. Ищите телефон."
        } catch (e: Exception) {
            CrashLogger.log("ОШИБКА FIND PHONE", e)
            return "Не удалось включить сигнал."
        }
    }

    fun stop() {
        try {
            player?.stop()
            player?.release()
        } catch (_: Exception) {}
        player = null
    }
}

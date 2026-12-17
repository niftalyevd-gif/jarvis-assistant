package com.user.jarvis

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.io.File
import java.util.concurrent.Executors

/**
 * Общее состояние для экранов «Что он слышит» и «Журнал».
 * Сюда пишут и фоновая служба, и главный экран.
 *
 *  - live(...)  : короткие события для списка «Последние события» (не сохраняются)
 *  - log(...)   : важные события, попадают ещё и в «Журнал» (сохраняются в файл)
 */
object JarvisUiState {

    enum class Kind { INFO, OK, WARN, ERROR, WAIT }

    class Event(val time: Long, val kind: Kind, val text: String)

    // Полная шкала громкости для полоски (rms 16-бит звука)
    const val LEVEL_FULL_SCALE = 4000f

    private const val MAX_LIVE = 40
    private const val MAX_JOURNAL = 300

    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()

    private val liveEvents = ArrayList<Event>()
    private val journalEvents = ArrayList<Event>()
    private var journalFile: File? = null
    private var inited = false

    @Volatile var micLevelRaw: Float = 0f
    @Volatile var micThreshold: Float = 0f
    @Volatile var micOk: Boolean = false
    @Volatile var serviceRunning: Boolean = false
    @Volatile var serviceStatus: String = "Фоновый режим выключен"
    @Volatile var commandListening: Boolean = false
    @Volatile var diagnosticsOpen: Boolean = false

    @Volatile var lastRecognized: String = ""
    @Volatile var lastRecognizedOk: Boolean = false

    @Volatile var eventCounter: Long = 0L
        private set

    // Вызывается в главном потоке, когда появилось новое событие
    @Volatile var onEvent: (() -> Unit)? = null

    @Synchronized
    fun init(context: Context) {
        if (inited) return
        inited = true
        val f = File(context.applicationContext.filesDir, "jarvis_events.txt")
        journalFile = f
        try {
            if (f.exists()) {
                for (line in f.readLines()) {
                    val p = line.split("\t", limit = 3)
                    if (p.size < 3) continue
                    val t = p[0].toLongOrNull() ?: continue
                    val k = try {
                        Kind.valueOf(p[1])
                    } catch (_: Exception) {
                        Kind.INFO
                    }
                    journalEvents.add(Event(t, k, p[2]))
                }
                while (journalEvents.size > MAX_JOURNAL) journalEvents.removeAt(0)
            }
        } catch (_: Exception) {
        }
    }

    private fun clean(text: String): String =
        text.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ').trim()

    private fun notifyChanged() {
        val cb = onEvent ?: return
        main.post { cb() }
    }

    fun live(kind: Kind, text: String) {
        val e = Event(System.currentTimeMillis(), kind, clean(text))
        synchronized(liveEvents) {
            liveEvents.add(e)
            while (liveEvents.size > MAX_LIVE) liveEvents.removeAt(0)
            eventCounter++
        }
        notifyChanged()
    }

    fun log(kind: Kind, text: String) {
        val e = Event(System.currentTimeMillis(), kind, clean(text))

        synchronized(journalEvents) {
            // Одинаковые события подряд не дублируем
            val last = journalEvents.lastOrNull()
            if (last != null && last.text == e.text && last.kind == e.kind && e.time - last.time < 3000L) {
                return
            }
            journalEvents.add(e)
            while (journalEvents.size > MAX_JOURNAL) journalEvents.removeAt(0)
        }
        synchronized(liveEvents) {
            liveEvents.add(e)
            while (liveEvents.size > MAX_LIVE) liveEvents.removeAt(0)
            eventCounter++
        }

        val f = journalFile
        if (f != null) {
            try {
                io.execute {
                    try {
                        f.appendText("${e.time}\t${e.kind.name}\t${e.text}\n")
                        if (f.length() > 60_000L) {
                            val keep = synchronized(journalEvents) { ArrayList(journalEvents) }
                            f.writeText(keep.joinToString("") { "${it.time}\t${it.kind.name}\t${it.text}\n" })
                        }
                    } catch (_: Exception) {
                    }
                }
            } catch (_: Exception) {
            }
        }
        notifyChanged()
    }

    fun setRecognized(text: String, ok: Boolean) {
        lastRecognized = clean(text)
        lastRecognizedOk = ok
        notifyChanged()
    }

    fun liveSnapshot(): List<Event> = synchronized(liveEvents) { ArrayList(liveEvents) }

    fun journalSnapshot(): List<Event> = synchronized(journalEvents) { ArrayList(journalEvents) }

    fun clearJournal() {
        synchronized(journalEvents) { journalEvents.clear() }
        val f = journalFile
        if (f != null) {
            try {
                io.execute {
                    try {
                        f.writeText("")
                    } catch (_: Exception) {
                    }
                }
            } catch (_: Exception) {
            }
        }
        notifyChanged()
    }
}

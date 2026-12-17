package com.user.jarvis

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * «Что он слышит»: живой уровень микрофона, последнее распознанное и список событий.
 * Показывает, почему Джарвис мог не отреагировать (слишком тихо, нет слова «Джарвис» и т.д.).
 */
class HearingActivity : AppCompatActivity() {

    private lateinit var waveBars: WaveBarsView
    private lateinit var levelBar: LevelBarView
    private lateinit var levelText: TextView
    private lateinit var thresholdText: TextView
    private lateinit var hearStatus: TextView
    private lateinit var statusDot: View
    private lateinit var recognizedText: TextView
    private lateinit var recognizedIcon: android.widget.ImageView
    private lateinit var eventsContainer: LinearLayout

    private val handler = Handler(Looper.getMainLooper())
    private var accent = 0
    private var tick = 0
    private var serviceRunning = false
    private val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())

    private val poll = object : Runnable {
        override fun run() {
            updateLevel()
            handler.postDelayed(this, 120L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        JarvisUiState.init(applicationContext)
        setContentView(R.layout.activity_hearing)

        waveBars = findViewById(R.id.waveBars)
        levelBar = findViewById(R.id.levelBar)
        levelText = findViewById(R.id.levelText)
        thresholdText = findViewById(R.id.thresholdText)
        hearStatus = findViewById(R.id.hearStatus)
        statusDot = findViewById(R.id.statusDot)
        recognizedText = findViewById(R.id.recognizedText)
        recognizedIcon = findViewById(R.id.recognizedIcon)
        eventsContainer = findViewById(R.id.eventsContainer)

        findViewById<View>(R.id.backButton).setOnClickListener { finish() }

        accent = JarvisSettings.accent(this)
        ThemeUtil.apply(findViewById<ViewGroup>(android.R.id.content), accent)
        waveBars.setAccent(accent)
        levelBar.setAccent(accent)
    }

    override fun onResume() {
        super.onResume()
        JarvisUiState.diagnosticsOpen = true
        JarvisUiState.onEvent = {
            renderRecognized()
            renderEvents()
        }
        serviceRunning = BackgroundMode.isRunning(this)
        renderRecognized()
        renderEvents()
        handler.post(poll)
    }

    override fun onPause() {
        super.onPause()
        JarvisUiState.diagnosticsOpen = false
        JarvisUiState.onEvent = null
        handler.removeCallbacks(poll)
    }

    private fun setDot(color: Int) {
        val d = GradientDrawable()
        d.shape = GradientDrawable.OVAL
        d.setColor(color)
        statusDot.background = d
    }

    private fun updateLevel() {
        tick++
        // getRunningServices дорогой, проверяем раз в секунду
        if (tick % 8 == 1) serviceRunning = BackgroundMode.isRunning(this)

        val lvl = JarvisUiState.micLevelRaw
        val th = JarvisUiState.micThreshold
        val full = JarvisUiState.LEVEL_FULL_SCALE

        if (!serviceRunning) {
            setDot(Color.parseColor("#FF5252"))
            hearStatus.text = "Фоновый режим выключен"
            hearStatus.setTextColor(Color.parseColor("#FF8A80"))
            levelBar.setLevel(0f)
            waveBars.setLevel(0f)
            levelText.text = "Уровень звука: 0%"
            thresholdText.text = "Включи фоновый режим в настройках, тогда я покажу, что слышу."
            return
        }

        if (JarvisUiState.micOk) {
            setDot(Color.parseColor("#00E676"))
            hearStatus.text = if (JarvisUiState.commandListening) "Слушаю команду…" else "Микрофон активен"
            hearStatus.setTextColor(accent)
        } else {
            setDot(Color.parseColor("#FFB300"))
            hearStatus.text = JarvisUiState.serviceStatus
            hearStatus.setTextColor(Color.parseColor("#FFD54F"))
        }

        val levelFrac = (lvl / full).coerceIn(0f, 1f)
        val thFrac = (th / full).coerceIn(0f, 1f)
        levelBar.setLevel(levelFrac)
        levelBar.setThreshold(thFrac)
        waveBars.setLevel((levelFrac * 2.2f).coerceIn(0f, 1f))

        levelText.text = "Уровень звука: ${(levelFrac * 100).toInt()}%"
        thresholdText.text = if (th > 0f) {
            "Порог срабатывания: ${(thFrac * 100).toInt()}% (белая отметка). " +
                if (lvl >= th) "Сейчас громче порога, он тебя слышит." else "Сейчас тише порога."
        } else {
            "Ждёт звук с микрофона…"
        }
    }

    private fun renderRecognized() {
        val t = JarvisUiState.lastRecognized
        if (t.isBlank()) {
            recognizedText.text = "Пока ничего"
            recognizedText.setTextColor(Color.parseColor("#7FA3B5"))
            recognizedIcon.visibility = View.INVISIBLE
        } else {
            recognizedText.text = "«$t»"
            val ok = JarvisUiState.lastRecognizedOk
            recognizedText.setTextColor(if (ok) Color.parseColor("#00E676") else Color.parseColor("#FFB300"))
            recognizedIcon.visibility = View.VISIBLE
            recognizedIcon.setColorFilter(if (ok) Color.parseColor("#00E676") else Color.parseColor("#FFB300"))
        }
    }

    private fun kindColor(kind: JarvisUiState.Kind): Int = when (kind) {
        JarvisUiState.Kind.OK -> Color.parseColor("#00E676")
        JarvisUiState.Kind.INFO -> Color.parseColor("#29B6F6")
        JarvisUiState.Kind.WARN -> Color.parseColor("#FFB300")
        JarvisUiState.Kind.ERROR -> Color.parseColor("#FF5252")
        JarvisUiState.Kind.WAIT -> Color.parseColor("#90A4AE")
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun renderEvents() {
        eventsContainer.removeAllViews()
        val events = JarvisUiState.liveSnapshot().asReversed().take(14)

        if (events.isEmpty()) {
            eventsContainer.addView(TextView(this).apply {
                text = "Скажи «Джарвис…», и тут появятся события"
                setTextColor(Color.parseColor("#7FA3B5"))
                textSize = 14f
                setPadding(0, dp(6), 0, dp(6))
            })
            return
        }

        for (e in events) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(7), 0, dp(7))
            }

            val dot = View(this).apply {
                val d = GradientDrawable()
                d.shape = GradientDrawable.OVAL
                d.setColor(kindColor(e.kind))
                background = d
            }
            row.addView(dot, LinearLayout.LayoutParams(dp(14), dp(14)).apply { setMargins(0, 0, dp(12), 0) })

            row.addView(TextView(this).apply {
                text = timeFmt.format(Date(e.time))
                setTextColor(Color.parseColor("#9FB4C0"))
                textSize = 14f
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, dp(12), 0) })

            row.addView(TextView(this).apply {
                text = e.text
                setTextColor(Color.parseColor("#E8FFFF"))
                textSize = 15f
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

            eventsContainer.addView(row)
        }
    }
}

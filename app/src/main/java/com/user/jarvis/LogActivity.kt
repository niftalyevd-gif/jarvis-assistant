package com.user.jarvis

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * «Журнал»: понятный список событий (команды, ошибки, запуск и остановка службы).
 * Технический лог (для отладки) открывается ссылкой внизу.
 */
class LogActivity : AppCompatActivity() {

    private lateinit var container: LinearLayout
    private lateinit var empty: TextView
    private val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashLogger.init(applicationContext)
        JarvisUiState.init(applicationContext)
        setContentView(R.layout.activity_log)

        container = findViewById(R.id.logContainer)
        empty = findViewById(R.id.logEmpty)

        findViewById<View>(R.id.backButton).setOnClickListener { finish() }
        findViewById<View>(R.id.btnTrash).setOnClickListener { confirmClear() }
        findViewById<View>(R.id.btnClear).setOnClickListener { confirmClear() }
        findViewById<View>(R.id.btnTechLog).setOnClickListener { showTechLog() }

        ThemeUtil.apply(findViewById<ViewGroup>(android.R.id.content), JarvisSettings.accent(this))
    }

    override fun onResume() {
        super.onResume()
        JarvisUiState.onEvent = { render() }
        render()
    }

    override fun onPause() {
        super.onPause()
        JarvisUiState.onEvent = null
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun confirmClear() {
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("Очистить журнал?")
            .setPositiveButton("Очистить") { _, _ ->
                JarvisUiState.clearJournal()
                render()
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun showTechLog() {
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("Технический лог")
            .setMessage(CrashLogger.getLog())
            .setPositiveButton("Закрыть", null)
            .setNeutralButton("Копировать") { _, _ ->
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("Jarvis log", CrashLogger.getLog()))
                Toast.makeText(this, "Журнал скопирован", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun iconFor(kind: JarvisUiState.Kind): Int = when (kind) {
        JarvisUiState.Kind.OK -> R.drawable.ic_mic
        JarvisUiState.Kind.INFO -> R.drawable.ic_info
        JarvisUiState.Kind.WARN -> R.drawable.ic_warning
        JarvisUiState.Kind.ERROR -> R.drawable.ic_error
        JarvisUiState.Kind.WAIT -> R.drawable.ic_info
    }

    private fun colorFor(kind: JarvisUiState.Kind): Int = when (kind) {
        JarvisUiState.Kind.OK -> Color.parseColor("#00E676")
        JarvisUiState.Kind.INFO -> Color.parseColor("#29B6F6")
        JarvisUiState.Kind.WARN -> Color.parseColor("#FFB300")
        JarvisUiState.Kind.ERROR -> Color.parseColor("#FF5252")
        JarvisUiState.Kind.WAIT -> Color.parseColor("#90A4AE")
    }

    private fun render() {
        container.removeAllViews()
        // показываем только то, что попало в сохраняемый журнал
        val events = JarvisUiState.journalSnapshot().asReversed()

        empty.visibility = if (events.isEmpty()) View.VISIBLE else View.GONE

        for (e in events) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(12), 0, dp(12))
            }

            val icon = ImageView(this).apply {
                setImageResource(iconFor(e.kind))
                setColorFilter(colorFor(e.kind))
            }
            row.addView(icon, LinearLayout.LayoutParams(dp(26), dp(26)).apply {
                setMargins(0, 0, dp(14), 0)
            })

            row.addView(TextView(this).apply {
                text = timeFmt.format(Date(e.time))
                setTextColor(Color.parseColor("#9FB4C0"))
                textSize = 14f
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, dp(14), 0) })

            row.addView(TextView(this).apply {
                text = e.text
                setTextColor(
                    if (e.kind == JarvisUiState.Kind.ERROR) Color.parseColor("#FF8A80")
                    else Color.parseColor("#E8FFFF")
                )
                textSize = 15f
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

            container.addView(row)

            container.addView(View(this).apply {
                setBackgroundColor(Color.parseColor("#1AFFFFFF"))
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)))
        }
    }
}

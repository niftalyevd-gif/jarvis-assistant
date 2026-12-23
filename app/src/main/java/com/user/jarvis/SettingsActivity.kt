package com.user.jarvis

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

/**
 * Экран настроек. Все переключатели делают то же, что делали в нижней панели раньше.
 */
class SettingsActivity : AppCompatActivity() {

    private lateinit var switchBackground: Switch
    private lateinit var switchWakeWord: Switch
    private lateinit var switchRude: Switch
    private lateinit var seek: SeekBar
    private lateinit var sensitivityValue: TextView

    private var accent = 0
    private var updating = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashLogger.init(applicationContext)
        setContentView(R.layout.activity_settings)

        switchBackground = findViewById(R.id.switchBackground)
        switchWakeWord = findViewById(R.id.switchWakeWord)
        switchRude = findViewById(R.id.switchRude)
        seek = findViewById(R.id.seekSensitivity)
        sensitivityValue = findViewById(R.id.sensitivityValue)

        findViewById<View>(R.id.backButton).setOnClickListener { finish() }

        // ---- Фоновый режим ----
        switchBackground.setOnCheckedChangeListener { _, isChecked ->
            if (updating) return@setOnCheckedChangeListener
            val running = BackgroundMode.setEnabled(this, isChecked)
            if (isChecked && !running) {
                // разрешения не хватило или служба не запустилась: возвращаем переключатель
                setChecked(switchBackground, false)
            }
        }

        // ---- Слово «Атлас» ----
        switchWakeWord.setOnCheckedChangeListener { _, isChecked ->
            if (updating) return@setOnCheckedChangeListener
            JarvisSettings.setWakeWordEnabled(this, isChecked)

            if (isChecked) {
                if (
                    ContextCompat.checkSelfPermission(
                        this,
                        Manifest.permission.RECORD_AUDIO
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    ActivityCompat.requestPermissions(
                        this,
                        arrayOf(Manifest.permission.RECORD_AUDIO),
                        1
                    )
                } else if (!BackgroundMode.isRunning(this)) {
                    val running = BackgroundMode.setEnabled(this, true)
                    setChecked(switchBackground, running)
                }
                Toast.makeText(
                    this,
                    "Теперь я слушаю слово «Атлас» в фоне.",
                    Toast.LENGTH_SHORT
                ).show()
            } else {
                if (BackgroundMode.isRunning(this)) {
                    BackgroundMode.setEnabled(this, false)
                    setChecked(switchBackground, false)
                }
                Toast.makeText(
                    this,
                    "Постоянное прослушивание отключено.",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }

        // ---- Грубый режим ----
        switchRude.setOnCheckedChangeListener { _, isChecked ->
            if (updating) return@setOnCheckedChangeListener
            Personality.rudeModeEnabled = isChecked

            val msg = if (isChecked) {
                "Дерзкий режим включён."
            } else {
                "Вежливый режим, сэр."
            }
            JarvisCore.speakQuick(msg)
        }

        // ---- Голос и батарея ----
        findViewById<View>(R.id.rowVoice).setOnClickListener { showVoices() }

        findViewById<View>(R.id.rowBattery).setOnClickListener {
            if (BackgroundMode.isIgnoringBatteryOptimizations(this)) {
                Toast.makeText(this, "Ограничения батареи уже сняты", Toast.LENGTH_SHORT).show()
            } else {
                BackgroundMode.requestIgnoreBatteryOptimizations(this)
            }
        }

        // ---- Чувствительность ----
        seek.progress = JarvisSettings.sensitivity(this)
        sensitivityValue.text = "${seek.progress}%"
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, progress: Int, fromUser: Boolean) {
                sensitivityValue.text = "$progress%"
                if (fromUser) JarvisSettings.setSensitivity(this@SettingsActivity, progress)
            }

            override fun onStartTrackingTouch(s: SeekBar?) {}

            override fun onStopTrackingTouch(s: SeekBar?) {}
        })

        // ---- Тема ----
        val cards = intArrayOf(
            R.id.themeCard0, R.id.themeCard1, R.id.themeCard2, R.id.themeCard3
        )
        val swatches = intArrayOf(
            R.id.themeSwatch0, R.id.themeSwatch1, R.id.themeSwatch2, R.id.themeSwatch3
        )
        for (i in cards.indices) {
            findViewById<ThemeSwatchView>(swatches[i]).setColor(JarvisSettings.THEME_COLORS[i])
            findViewById<View>(cards[i]).setOnClickListener {
                JarvisSettings.setTheme(this, i)
                applyTheme()
            }
        }

        // ---- Переходы ----
        findViewById<View>(R.id.rowCommands).setOnClickListener {
            startActivity(Intent(this, CommandsActivity::class.java))
        }
        findViewById<View>(R.id.rowHearing).setOnClickListener {
            startActivity(Intent(this, HearingActivity::class.java))
        }
        findViewById<View>(R.id.rowLog).setOnClickListener {
            startActivity(Intent(this, LogActivity::class.java))
        }

        applyTheme()
    }

    override fun onResume() {
        super.onResume()
        setChecked(switchBackground, BackgroundMode.isRunning(this))
        setChecked(switchWakeWord, JarvisSettings.wakeWordEnabled(this))
        setChecked(switchRude, Personality.rudeModeEnabled)
    }

    // Список голосов читается из RHVoice при каждом открытии
    private fun showVoices() {
        TextToSpeechManager.queryVoices(this) { voices, current ->
            if (isFinishing || isDestroyed) return@queryVoices
            androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle("Голос")
                .setSingleChoiceItems(voices.toTypedArray(), voices.indexOf(current)) { dialog, which ->
                    dialog.dismiss()
                    chooseVoice(voices[which])
                }
                .setNegativeButton("Закрыть", null)
                .show()
        }
    }

    private fun chooseVoice(name: String) {
        getSharedPreferences("atlas_voice_prefs", MODE_PRIVATE)
            .edit().putString("selected_voice", name).apply()
        if (JarvisCore.hasVoice()) JarvisCore.reloadVoice() else JarvisCore.init(applicationContext)
        // даём голосу загрузиться и произносим пробную фразу
        window.decorView.postDelayed({ JarvisCore.speakOnly("Так звучит мой голос, сэр.") }, 1500L)
    }

    // Меняет переключатель, не вызывая его обработчик
    private fun setChecked(sw: Switch, value: Boolean) {
        updating = true
        sw.isChecked = value
        updating = false
    }

    private fun applyTheme() {
        accent = JarvisSettings.accent(this)
        ThemeUtil.apply(findViewById<ViewGroup>(android.R.id.content), accent)

        // рамка вокруг выбранной темы
        val current = JarvisSettings.theme(this)
        val cards = intArrayOf(
            R.id.themeCard0, R.id.themeCard1, R.id.themeCard2, R.id.themeCard3
        )
        for (i in cards.indices) {
            val card = findViewById<LinearLayout>(cards[i])
            val bg = card.background?.mutate()
            if (bg is android.graphics.drawable.GradientDrawable) {
                val color = if (i == current) JarvisSettings.THEME_COLORS[i] else 0xFF14465A.toInt()
                val width = if (i == current) 3 else 1
                bg.setStroke((width * resources.displayMetrics.density).toInt(), color)
            }
        }
    }
}

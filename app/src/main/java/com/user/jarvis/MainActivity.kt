package com.user.jarvis

import android.Manifest
import android.animation.ValueAnimator
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.system.exitProcess

class MainActivity : AppCompatActivity() {

    private var statusText: TextView? = null
    private var batteryText: TextView? = null
    private var batteryBolt: ImageView? = null
    private var hintText: TextView? = null
    private var micContainer: View? = null
    private var micButton: View? = null
    private var micGlow: View? = null
    private var micSmallButton: ImageView? = null
    private var sphere: ParticleSphereView? = null
    private var voice: VoiceRecognitionManager? = null
    private var chatContainer: LinearLayout? = null
    private var chatScrollView: ScrollView? = null
    private var chatInput: EditText? = null
    private var attachedPhotoBar: LinearLayout? = null
    private var settingsButton: ImageView? = null

    private var isListening = false
    private var backgroundModeOn = false
    private var resumeBackgroundAfterVoice = false
    private var attachedPhotoUri: Uri? = null
    private var isKeyboardVisible = false

    private lateinit var prefs: SharedPreferences

    private var accent = Color.parseColor("#00E5FF")
    private var thinkingUntil = 0L
    private var speakingUntil = 0L
    private var errorUntil = 0L
    private var micPulse: ValueAnimator? = null

    private val uiHandler = Handler(Looper.getMainLooper())

    // Живая подсказка под сферой («Слушаю…», «Распознал: …», «Готово ✓»)
    private var hintLockUntil = 0L

    private fun showLiveHint(text: String, holdMs: Long = 3500L) {
        hintText?.text = text
        hintLockUntil = System.currentTimeMillis() + holdMs
        uiHandler.postDelayed({
            if (System.currentTimeMillis() >= hintLockUntil) syncBackgroundButtonState()
        }, holdMs + 80L)
    }

    // Раз в четверть секунды обновляем состояние сферы (слушает, думает, говорит, спит)
    private val ticker = object : Runnable {
        override fun run() {
            val mode = computeMode()
            sphere?.setMode(mode)
            if (mode == ParticleSphereView.Mode.LISTENING || mode == ParticleSphereView.Mode.SPEAKING) {
                startMicPulse()
            } else {
                stopMicPulse()
            }
            uiHandler.postDelayed(this, 250L)
        }
    }

    private var batteryReceiverRegistered = false
    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            updateBattery(intent)
        }
    }

    private val pickPhotoForChat =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
            if (uri == null) return@registerForActivityResult

            attachedPhotoUri = uri
            attachedPhotoBar?.visibility = View.VISIBLE
            addImageMessageToChat(uri, isUser = true)
        }

    private val pickCodeFile =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
            if (uri != null) sendCodeFile(uri)
        }

    private fun sendCodeFile(uri: Uri) {
        lifecycleScope.launch {
            val limit = 5_000
            var name = "файл"
            val text = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                try {
                    contentResolver.query(
                        uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null
                    )?.use { if (it.moveToFirst()) name = it.getString(0) ?: name }
                    contentResolver.openInputStream(uri)?.bufferedReader()?.use { reader ->
                        val buffer = CharArray(limit + 1)
                        var total = 0
                        while (total < buffer.size) {
                            val read = reader.read(buffer, total, buffer.size - total)
                            if (read < 0) break
                            total += read
                        }
                        String(buffer, 0, total)
                    }
                } catch (e: Exception) {
                    CrashLogger.log("ОШИБКА ЧТЕНИЯ ФАЙЛА", e)
                    null
                }
            }

            addTextMessageToChat("📎 $name", isUser = true)
            if (text.isNullOrBlank() || text.contains('\u0000')) {
                addTextMessageToChat("Не смог прочитать. Нужен текстовый файл с кодом, не архив.", isUser = false)
                return@launch
            }
            if (text.length > limit) {
                addTextMessageToChat(
                    "Файл большой: проверю только первые $limit символов.", isUser = false
                )
            }
            JarvisCore.reviewFile(name, text.take(limit))
        }
    }

    private fun showAttachMenu() {
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setItems(arrayOf("Фото", "Файл с кодом")) { _, which ->
                if (which == 0) pickPhotoForChat.launch("image/*") else pickCodeFile.launch("*/*")
            }
            .show()
    }

    private var liveRow: LinearLayout? = null
    private var liveText: TextView? = null

    // Пузырь с растущим ответом и кнопкой «Стоп»
    private fun showPartial(text: String?) {
        val container = chatContainer ?: return
        if (text == null) {
            liveRow?.let { container.removeView(it) }
            liveRow = null
            liveText = null
            return
        }

        if (liveRow?.parent !== container) {
            val bubble = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(11), dp(16), dp(8))
                background = bubbleBackground(false)
            }
            val body = TextView(this).apply {
                setTextColor(Color.parseColor("#E8FFFF"))
                textSize = 16f
                maxWidth = (resources.displayMetrics.widthPixels * 0.78f).toInt() - dp(32)
            }
            val stop = TextView(this).apply {
                this.text = "■ Стоп"
                setTextColor(accent)
                textSize = 16f
                setPadding(0, dp(10), dp(24), dp(6))
                setOnClickListener { JarvisCore.stopThinking() }
            }
            bubble.addView(body)
            bubble.addView(stop)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.START
                setPadding(0, dp(6), 0, dp(6))
                addView(bubble)
            }
            container.addView(row)
            liveRow = row
            liveText = body
            chatScrollView?.post { chatScrollView?.fullScroll(View.FOCUS_DOWN) }
        }

        // прокручиваем вниз, только если пользователь сам не листает выше
        val atBottom = chatScrollView?.let { !it.canScrollVertically(1) } ?: false
        liveText?.text = if (text.isEmpty()) "Думаю..." else text
        if (atBottom) chatScrollView?.post { chatScrollView?.fullScroll(View.FOCUS_DOWN) }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        CrashLogger.init(applicationContext)
        JarvisUiState.init(applicationContext)

        prefs = getSharedPreferences(
            "jarvis_settings",
            Context.MODE_PRIVATE
        )

        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            CrashLogger.log(
                "КРИТИЧЕСКИЙ ВЫЛЕТ. Поток: ${thread.name}",
                error
            )

            android.os.Process.killProcess(
                android.os.Process.myPid()
            )

            exitProcess(10)
        }

        try {
            setContentView(R.layout.activity_main)
            addContentView(
                android.widget.Button(this).apply {
                    text = "🎙 Разговор"
                    setOnClickListener {
                        startActivity(android.content.Intent(this@MainActivity, VoiceChatActivity::class.java))
                    }
                },
                android.widget.FrameLayout.LayoutParams(-2, -2, android.view.Gravity.END or android.view.Gravity.CENTER_VERTICAL)
            )

            statusText = findViewById(R.id.statusText)
            batteryText = findViewById(R.id.batteryText)
            batteryBolt = findViewById(R.id.batteryBolt)
            hintText = findViewById(R.id.hintText)
            micContainer = findViewById(R.id.micContainer)
            micButton = findViewById(R.id.micButton)
            micGlow = findViewById(R.id.micGlow)
            micSmallButton = findViewById(R.id.micSmallButton)
            sphere = findViewById(R.id.particleSphere)
            chatContainer = findViewById(R.id.chatContainer)
            chatScrollView = findViewById(R.id.chatScrollView)
            chatInput = findViewById(R.id.chatInput)
            attachedPhotoBar = findViewById(R.id.attachedPhotoBar)
            settingsButton = findViewById(R.id.settingsButton)

            applyTheme()

            val permissionsNeeded = mutableListOf<String>()

            if (
                ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.RECORD_AUDIO
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                permissionsNeeded.add(Manifest.permission.RECORD_AUDIO)
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                if (
                    ContextCompat.checkSelfPermission(
                        this,
                        Manifest.permission.POST_NOTIFICATIONS
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    permissionsNeeded.add(Manifest.permission.POST_NOTIFICATIONS)
                }
            }

            if (permissionsNeeded.isNotEmpty()) {
                ActivityCompat.requestPermissions(
                    this,
                    permissionsNeeded.toTypedArray(),
                    1
                )
            }

            JarvisCore.init(this)

            JarvisCore.onStatusUpdate = { text ->
                runOnUiThread {
                    statusText?.text = text
                    noteStatus(text)
                }
            }

            JarvisCore.onPartial = { text ->
                runOnUiThread { showPartial(text) }
            }

            JarvisCore.onCommandResult = { ok ->
                runOnUiThread {
                    sphere?.flash(ok)
                    showLiveHint(if (ok) "Готово ✓" else "Не вышло ✕", 2500L)
                }
            }

            JarvisCore.onChatReply = { reply ->
                runOnUiThread {
                    // пока Атлас отвечает, сфера «говорит»
                    thinkingUntil = 0L
                    speakingUntil = System.currentTimeMillis() +
                        (400L + reply.length * 65L).coerceAtMost(9000L)

                    addTextMessageToChat(
                        reply,
                        isUser = false
                    )
                }
            }

            voice = VoiceRecognitionManager(
                context = this,

                onResult = { heard ->
                    runOnUiThread {
                        isListening = false
                        resumeBackgroundIfNeeded()
                        processUserMessage(heard)
                    }
                },

                onError = {
                    runOnUiThread {
                        isListening = false
                        resumeBackgroundIfNeeded()

                        statusText?.text =
                            "Не расслышал, нажмите на сферу"
                        sphere?.flash(false)
                        showLiveHint("Не расслышал ✕", 2500L)
                        JarvisUiState.log(
                            JarvisUiState.Kind.ERROR,
                            "Ошибка: команда не распознана"
                        )
                    }
                },

                onRmsLevel = { level ->
                    runOnUiThread {
                        sphere?.pulse(level)
                    }
                }
            )

            sphere?.setOnClickListener { toggleVoiceInput() }
            micButton?.setOnClickListener { toggleVoiceInput() }
            micSmallButton?.setOnClickListener { toggleVoiceInput() }

            // Обычное нажатие открывает настройки.
            settingsButton?.setOnClickListener {
                startActivity(Intent(this, SettingsActivity::class.java))
            }

            // Долгое нажатие открывает технический журнал (как раньше).
            settingsButton?.setOnLongClickListener {
                showTechLogDialog()
                true
            }

            setupKeyboardListener()
            handleWidgetIntent(intent)

            findViewById<View>(R.id.attachPhotoButton)?.setOnClickListener {
                showAttachMenu()
            }

            findViewById<View>(R.id.emojiButton)?.setOnClickListener {
                showEmojiPicker()
            }

            findViewById<TextView>(R.id.removePhotoBtn)?.setOnClickListener {
                attachedPhotoUri = null
                attachedPhotoBar?.visibility = View.GONE
            }

            findViewById<View>(R.id.sendButton)?.setOnClickListener {
                val text = chatInput
                    ?.text
                    ?.toString()
                    ?.trim()
                    .orEmpty()

                if (text.isNotEmpty()) {
                    chatInput?.setText("")
                    processUserMessage(text)
                }
            }

            syncBackgroundButtonState()

            addTextMessageToChat(
                "Системы онлайн, сэр. Можете говорить или писать сюда.",
                isUser = false
            )

            JarvisCore.takeCrashReport(this)?.let {
                addTextMessageToChat(it, isUser = false)
            }

            chatScrollView?.visibility = View.INVISIBLE

            showIronManIntro()

        } catch (e: Exception) {
            CrashLogger.log("ОШИБКА В ONCREATE", e)

            val errorView = TextView(this).apply {
                text = "Ошибка запуска:\n${e.stackTraceToString()}"
                setTextColor(Color.RED)
                setPadding(32, 64, 32, 32)
            }

            setContentView(errorView)
        }
    }

    // ---------- Тема, состояние сферы, батарея ----------

    private fun applyTheme() {
        accent = JarvisSettings.accent(this)
        try {
            ThemeUtil.apply(findViewById<ViewGroup>(android.R.id.content), accent)
        } catch (e: Exception) {
            CrashLogger.log("ОШИБКА ТЕМЫ", e)
        }
        statusText?.setTextColor(accent)
        batteryText?.setTextColor(accent)
        settingsButton?.setColorFilter(accent)
        hintText?.setTextColor(ColorUtils.setAlphaComponent(Color.WHITE, 0xE6))
        sphere?.setAccent(accent)
    }

    private fun computeMode(): ParticleSphereView.Mode {
        val now = System.currentTimeMillis()
        return when {
            now < errorUntil -> ParticleSphereView.Mode.ERROR
            isListening || JarvisUiState.commandListening -> ParticleSphereView.Mode.LISTENING
            now < thinkingUntil -> ParticleSphereView.Mode.THINKING
            now < speakingUntil -> ParticleSphereView.Mode.SPEAKING
            backgroundModeOn -> ParticleSphereView.Mode.BACKGROUND
            else -> ParticleSphereView.Mode.IDLE
        }
    }

    // По тексту статуса понимаем, что Атлас сейчас делает
    private fun noteStatus(text: String) {
        val l = text.lowercase()
        val now = System.currentTimeMillis()

        thinkingUntil = if (
            l.startsWith("думаю") || l.startsWith("ищу") || l.startsWith("смотрю") ||
            l.startsWith("генерирую") || l.startsWith("редактирую") ||
            l.startsWith("загружаю") || l.startsWith("копирую")
        ) {
            now + 20000L
        } else {
            0L
        }

        if (l.startsWith("ошибк") || l.startsWith("не удалось") || l.contains("не найден")) {
            errorUntil = now + 3000L
        }
    }

    private fun startMicPulse() {
        if (micPulse?.isRunning == true) return
        val glow = micGlow ?: return
        micPulse = ValueAnimator.ofFloat(1f, 1.16f).apply {
            duration = 650
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener {
                val v = it.animatedValue as Float
                glow.scaleX = v
                glow.scaleY = v
            }
            start()
        }
    }

    private fun stopMicPulse() {
        val anim = micPulse ?: return
        anim.cancel()
        micPulse = null
        micGlow?.scaleX = 1f
        micGlow?.scaleY = 1f
    }

    private fun updateBattery(intent: Intent?) {
        if (intent == null) return
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        if (level >= 0 && scale > 0) {
            batteryText?.text = "${level * 100 / scale}%"
        }
        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        batteryBolt?.visibility = if (plugged) View.VISIBLE else View.GONE
    }

    // ---------- Голос ----------

    private fun toggleVoiceInput() {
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
            return
        }

        if (isListening) {
            voice?.cancel()

            isListening = false
            statusText?.text = "Атлас готов"
            resumeBackgroundIfNeeded()
            return
        }

        // Микрофон нужен приложению: на время выключаем фоновую службу и потом включаем обратно
        if (backgroundModeOn) {
            resumeBackgroundAfterVoice = true
            BackgroundMode.setEnabled(this, false)
            backgroundModeOn = false
        }

        JarvisCore.stopSpeaking()

        statusText?.text = "Слушаю..."
        showLiveHint("Слушаю…", 20000L)
        isListening = true
        voice?.startListening()
    }

    private fun resumeBackgroundIfNeeded() {
        if (!resumeBackgroundAfterVoice) return
        resumeBackgroundAfterVoice = false
        if (!backgroundModeOn && BackgroundMode.startQuietly(this)) {
            backgroundModeOn = true
        }
    }

    // ---------- Клавиатура: чат и сфера ----------

    private fun setupKeyboardListener() {
        val rootView = findViewById<View>(android.R.id.content)

        rootView.viewTreeObserver.addOnGlobalLayoutListener(
            object : ViewTreeObserver.OnGlobalLayoutListener {

                override fun onGlobalLayout() {
                    val r = Rect()

                    rootView.getWindowVisibleDisplayFrame(r)

                    val screenHeight = rootView.rootView.height
                    val keypadHeight = screenHeight - r.bottom
                    val isVisibleNow = keypadHeight > screenHeight * 0.15

                    if (isVisibleNow != isKeyboardVisible) {
                        isKeyboardVisible = isVisibleNow

                        if (isKeyboardVisible) {
                            sphere?.setExploded(true)
                            chatScrollView?.visibility = View.VISIBLE
                            chatContainer?.requestLayout()
                            hintText?.visibility = View.GONE
                            micContainer?.visibility = View.GONE
                            micSmallButton?.visibility = View.VISIBLE
                        } else {
                            sphere?.setExploded(false)
                            chatScrollView?.visibility = View.INVISIBLE
                            hintText?.visibility = View.VISIBLE
                            micContainer?.visibility = View.VISIBLE
                            micSmallButton?.visibility = View.GONE
                        }
                    }
                }
            }
        )
    }

    override fun onResume() {
        super.onResume()
        applyTheme()
        syncBackgroundButtonState()

        if (!batteryReceiverRegistered) {
            try {
                val sticky = ContextCompat.registerReceiver(
                    this,
                    batteryReceiver,
                    IntentFilter(Intent.ACTION_BATTERY_CHANGED),
                    ContextCompat.RECEIVER_NOT_EXPORTED
                )
                batteryReceiverRegistered = true
                updateBattery(sticky)
            } catch (e: Exception) {
                CrashLogger.log("ОШИБКА БАТАРЕИ", e)
            }
        }

        uiHandler.removeCallbacks(ticker)
        uiHandler.post(ticker)
    }

    override fun onPause() {
        super.onPause()
        uiHandler.removeCallbacks(ticker)
        stopMicPulse()

        if (batteryReceiverRegistered) {
            try {
                unregisterReceiver(batteryReceiver)
            } catch (_: Exception) {
            }
            batteryReceiverRegistered = false
        }
    }

    private fun syncBackgroundButtonState() {
        backgroundModeOn = BackgroundMode.isRunning(this)
        if (System.currentTimeMillis() < hintLockUntil) return

        hintText?.text = if (backgroundModeOn) {
            "Скажи: Атлас, открой ватсап"
        } else {
            "Нажми на шар, чтобы говорить"
        }
    }

    // ---------- Технический журнал (как раньше) ----------

    private fun showTechLogDialog() {
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("Журнал Jarvis")
            .setMessage(CrashLogger.getLog())
            .setPositiveButton("Закрыть", null)
            .setNeutralButton("Копировать") { _, _ ->

                val clipboard =
                    getSystemService(
                        Context.CLIPBOARD_SERVICE
                    ) as android.content.ClipboardManager

                val clip =
                    android.content.ClipData.newPlainText(
                        "Jarvis log",
                        CrashLogger.getLog()
                    )

                clipboard.setPrimaryClip(clip)

                Toast.makeText(
                    this,
                    "Журнал скопирован",
                    Toast.LENGTH_SHORT
                ).show()
            }
            .show()
    }

    // ---------- Смайлики ----------

    private fun showEmojiPicker() {
        val emojis = listOf(
            "😀", "😁", "😂", "🤣", "😊", "😍",
            "😘", "😎", "🤔", "😢", "😡", "😴",
            "👍", "👎", "👌", "🙏", "👋", "💪",
            "🔥", "❤️", "✨", "🎉", "💡", "🤖",
            "🚀", "🎵", "📱", "⭐", "✅", "❌"
        )

        val grid = GridLayout(this).apply {
            columnCount = 6
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }

        var dialog: androidx.appcompat.app.AlertDialog? = null

        for (e in emojis) {
            val tv = TextView(this).apply {
                text = e
                textSize = 26f
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(8), dp(8), dp(8))
                setOnClickListener {
                    val input = chatInput
                    if (input != null) {
                        val pos = input.selectionStart.coerceAtLeast(0)
                        input.text.insert(pos, e)
                    }
                    dialog?.dismiss()
                }
            }
            grid.addView(tv)
        }

        dialog = androidx.appcompat.app.AlertDialog.Builder(this)
            .setView(grid)
            .create()
        dialog?.show()
    }

    // ---------- Сообщения ----------

    private fun processUserMessage(text: String) {
        try {
            val displayText =
                text.removePrefix("__INTERRUPTED__").trim()

            addTextMessageToChat(
                displayText,
                isUser = true
            )

            JarvisUiState.log(
                JarvisUiState.Kind.OK,
                "Команда: $displayText"
            )
            showLiveHint("Распознал: «${displayText.take(40)}»", 3000L)

            val lower = displayText.lowercase()
            val photoToEdit = attachedPhotoUri

            if (photoToEdit != null) {
                attachedPhotoUri = null
                attachedPhotoBar?.visibility = View.GONE

                statusText?.text =
                    "Редактирую фото в облаке..."
                noteStatus("Редактирую фото в облаке...")

                addTextMessageToChat(
                    "Принял, сэр. Обрабатываю изображение...",
                    isUser = false
                )

                lifecycleScope.launch {
                    try {
                        val res =
                            ImageEditorManager.editUserPhoto(
                                this@MainActivity,
                                photoToEdit,
                                displayText
                            )

                        res.onSuccess { savedUri ->
                            statusText?.text = "Фото готово!"
                            noteStatus("Фото готово!")

                            addImageMessageToChat(
                                savedUri,
                                isUser = false
                            )

                            addTextMessageToChat(
                                "Готово, сэр! Сохранил результат в Галерею.",
                                isUser = false
                            )
                        }.onFailure { err ->
                            CrashLogger.log(
                                "ОШИБКА РЕДАКТИРОВАНИЯ ФОТО",
                                err
                            )

                            statusText?.text =
                                "Ошибка редактирования"
                            noteStatus("Ошибка редактирования")

                            addTextMessageToChat(
                                "Ошибка: ${err.message}",
                                isUser = false
                            )
                        }
                    } catch (e: Exception) {
                        CrashLogger.log(
                            "СБОЙ COROUTINE РЕДАКТИРОВАНИЯ",
                            e
                        )
                    }
                }

                return
            }

            if (ImageEditorManager.isGenerateCommand(lower)) {
                statusText?.text = "Генерирую картинку..."
                noteStatus("Генерирую картинку...")

                addTextMessageToChat(
                    "Создаю изображение по вашему описанию...",
                    isUser = false
                )

                lifecycleScope.launch {
                    try {
                        val res =
                            ImageEditorManager.generateImageFromPrompt(
                                this@MainActivity,
                                displayText
                            )

                        res.onSuccess { savedUri ->
                            statusText?.text = "Картинка готова!"
                            noteStatus("Картинка готова!")

                            addImageMessageToChat(
                                savedUri,
                                isUser = false
                            )

                            addTextMessageToChat(
                                "Изображение готово и сохранено в Галерею, сэр.",
                                isUser = false
                            )
                        }.onFailure { err ->
                            CrashLogger.log(
                                "ОШИБКА ГЕНЕРАЦИИ ИЗОБРАЖЕНИЯ",
                                err
                            )

                            statusText?.text =
                                "Ошибка генерации"
                            noteStatus("Ошибка генерации")

                            addTextMessageToChat(
                                "Ошибка генерации: ${err.message}",
                                isUser = false
                            )
                        }
                    } catch (e: Exception) {
                        CrashLogger.log(
                            "СБОЙ COROUTINE ГЕНЕРАЦИИ",
                            e
                        )
                    }
                }

                return
            }

            JarvisCore.handleCommand(text)

        } catch (e: Throwable) {
            CrashLogger.log(
                "ОШИБКА PROCESS USER MESSAGE",
                e
            )

            statusText?.text =
                "Ошибка обработки сообщения"
        }
    }

    private fun bubbleBackground(isUser: Boolean): GradientDrawable {
        val big = dp(20).toFloat()
        val small = dp(5).toFloat()

        return GradientDrawable().apply {
            if (isUser) {
                setColor(Color.parseColor("#E6071826"))
                setStroke(dp(1), ColorUtils.setAlphaComponent(accent, 0xCC))
                // хвостик справа внизу
                cornerRadii = floatArrayOf(big, big, big, big, small, small, big, big)
            } else {
                setColor(Color.parseColor("#E61B2733"))
                setStroke(dp(1), Color.parseColor("#33FFFFFF"))
                // хвостик слева внизу
                cornerRadii = floatArrayOf(big, big, big, big, big, big, small, small)
            }
        }
    }

    private fun addTextMessageToChat(
        message: String,
        isUser: Boolean
    ) {
        val container = chatContainer ?: return

        // Максимальная ширина пузыря считается от экрана, а не от контейнера:
        // контейнер в момент добавления может быть ещё не измерен (ширина 0),
        // из-за этого раньше текст ломался по 2 буквы.
        val screenW = resources.displayMetrics.widthPixels
        val bubbleMaxW = (screenW * 0.78f).toInt()
        val bubbleMinW = dp(96)

        // Строка на всю ширину чата, внутри неё пузырь прижат влево или вправо
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = if (isUser) Gravity.END else Gravity.START
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(0, dp(6), 0, dp(6))
            }
        }

        val bubble = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(11), dp(16), dp(8))
            background = bubbleBackground(isUser)
            minimumWidth = bubbleMinW
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val tv = TextView(this).apply {
            text = message
            setTextColor(if (isUser) Color.WHITE else Color.parseColor("#E8FFFF"))
            textSize = 16f
            maxWidth = bubbleMaxW - dp(32)
            minWidth = bubbleMinW - dp(32)
            setSingleLine(false)
            maxLines = Int.MAX_VALUE
            ellipsize = null
            setHorizontallyScrolling(false)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val timeText = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
        val time = TextView(this).apply {
            text = if (isUser) "$timeText ✓✓" else timeText
            setTextColor(if (isUser) accent else Color.parseColor("#8FA3B0"))
            textSize = 11f
        }

        bubble.addView(tv)
        bubble.addView(
            time,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.END
                topMargin = dp(3)
            }
        )

        row.addView(bubble)
        container.addView(row)
        row.alpha = 0f
        row.translationY = dp(14).toFloat()
        row.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(260L)
            .setInterpolator(android.view.animation.DecelerateInterpolator())
            .start()
        container.requestLayout()

        chatScrollView?.post {
            chatScrollView?.fullScroll(View.FOCUS_DOWN)
        }
    }

    private fun addImageMessageToChat(
        uri: Uri,
        isUser: Boolean
    ) {
        val container = chatContainer ?: return

        val iv = ImageView(this).apply {
            setImageURI(uri)
            adjustViewBounds = true
            maxHeight = 520

            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = if (isUser) Gravity.END else Gravity.START
                setMargins(0, 8, 0, 8)
            }

            setOnClickListener {
                ImageEditorManager.openImageInGallery(
                    this@MainActivity,
                    uri
                )
            }
        }

        container.addView(iv)

        chatScrollView?.post {
            chatScrollView?.fullScroll(View.FOCUS_DOWN)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        uiHandler.removeCallbacks(ticker)
        voice?.destroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleWidgetIntent(intent)
    }

    /** Нажатие на виджет: открываем Атласа и сразу слушаем. */
    private fun handleWidgetIntent(intent: Intent?) {
        if (intent?.getBooleanExtra("jarvis_listen", false) != true) return
        intent.removeExtra("jarvis_listen")
        uiHandler.postDelayed({
            if (!isListening) toggleVoiceInput()
        }, 600L)
    }


        /**
     * Заставка при запуске: видео res/raw/intro.mp4.
     * Тап по экрану пропускает заставку.
     */
    private fun showIronManIntro() {
        val rawId = resources.getIdentifier(
            "intro",
            "raw",
            packageName
        )

        if (rawId == 0) return

        val root = findViewById<FrameLayout>(
            android.R.id.content
        )

        val overlay = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            isClickable = true
            isFocusable = true
        }

        val video = VideoView(this)

        overlay.addView(
            video,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.CENTER
            )
        )

        var finished = false
        val introHandler = Handler(Looper.getMainLooper())

        fun finishIntro() {
            if (finished) return
            finished = true
            introHandler.removeCallbacksAndMessages(null)

            overlay.animate()
                .alpha(0f)
                .setDuration(420L)
                .withEndAction {
                    try {
                        video.stopPlayback()
                    } catch (_: Exception) {
                    }
                    root.removeView(overlay)
                }
                .start()
        }

        video.setOnPreparedListener { mp ->
            mp.isLooping = false
            mp.setVideoScalingMode(
                android.media.MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING
            )
            video.start()

            val duration = mp.duration.toLong()
            val safeTimeout = if (duration in 1000L..30_000L) duration + 500L else 10_800L
            introHandler.postDelayed({ finishIntro() }, safeTimeout)
        }

        video.setOnCompletionListener {
            finishIntro()
        }

        video.setOnErrorListener { _, what, extra ->
                 CrashLogger.log("ОШИБКА ЗАСТАВКИ", RuntimeException("what=$what extra=$extra"))
                 finishIntro()
                 true
        }


        overlay.setOnClickListener {
            finishIntro()
        }

        root.addView(
            overlay,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        try {
            video.setVideoURI(
                Uri.parse(
                    "android.resource://" +
                        packageName +
                        "/" +
                        rawId
                )
            )
            introHandler.postDelayed({ finishIntro() }, 11_000L)
        } catch (e: Exception) {
            CrashLogger.log(
                "ОШИБКА ЗАСТАВКИ",
                e
            )
            finishIntro()
        }
    }
}

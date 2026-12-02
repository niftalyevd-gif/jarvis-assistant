
package com.user.jarvis

import android.Manifest
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewTreeObserver
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import android.widget.FrameLayout
import android.widget.VideoView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlinx.coroutines.launch
import kotlin.system.exitProcess

class MainActivity : AppCompatActivity() {

    private var statusText: TextView? = null
    private var sphere: ParticleSphereView? = null
    private var voice: VoiceRecognitionManager? = null
    private var chatContainer: LinearLayout? = null
    private var chatScrollView: ScrollView? = null
    private var chatInput: EditText? = null
    private var attachedPhotoBar: LinearLayout? = null
    private var settingsButton: ImageView? = null

    private var isListening = false
    private var backgroundModeOn = false
    private var attachedPhotoUri: Uri? = null
    private var isKeyboardVisible = false

    private lateinit var prefs: SharedPreferences
    private var wakeWordEnabled = false

    private val pickPhotoForChat =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
            if (uri == null) return@registerForActivityResult

            attachedPhotoUri = uri
            attachedPhotoBar?.visibility = View.VISIBLE
            addImageMessageToChat(uri, isUser = true)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        CrashLogger.init(applicationContext)

        prefs = getSharedPreferences(
            "jarvis_settings",
            Context.MODE_PRIVATE
        )

        wakeWordEnabled = prefs.getBoolean(
            "wake_word_enabled",
            false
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

            statusText = findViewById(R.id.statusText)
            sphere = findViewById(R.id.particleSphere)
            chatContainer = findViewById(R.id.chatContainer)
            chatScrollView = findViewById(R.id.chatScrollView)
            chatInput = findViewById(R.id.chatInput)
            attachedPhotoBar = findViewById(R.id.attachedPhotoBar)
            settingsButton = findViewById(R.id.settingsButton)

            val permissionsNeeded = mutableListOf<String>()

            if (
                ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.RECORD_AUDIO
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                permissionsNeeded.add(
                    Manifest.permission.RECORD_AUDIO
                )
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                if (
                    ContextCompat.checkSelfPermission(
                        this,
                        Manifest.permission.POST_NOTIFICATIONS
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    permissionsNeeded.add(
                        Manifest.permission.POST_NOTIFICATIONS
                    )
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
                }
            }

            JarvisCore.onChatReply = { reply ->
                runOnUiThread {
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
                        sphere?.setListening(false)
                        processUserMessage(heard)
                    }
                },

                onError = {
                    runOnUiThread {
                        isListening = false
                        sphere?.setListening(false)

                        statusText?.text =
                            "Не расслышал, нажмите на сферу"
                    }
                },

                onRmsLevel = { level ->
                    runOnUiThread {
                        sphere?.pulse(level)
                    }
                }
            )

            sphere?.setOnClickListener {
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

                    return@setOnClickListener
                }

                if (backgroundModeOn) {
                    toggleBackgroundMode()
                }

                if (isListening) {
                    voice?.cancel()

                    isListening = false
                    sphere?.setListening(false)

                    statusText?.text = "Джарвис готов"
                } else {
                    JarvisCore.stopSpeaking()

                    statusText?.text = "Слушаю..."
                    sphere?.setListening(true)

                    isListening = true
                    voice?.startListening()
                }
            }

            // Обычное нажатие открывает настройки.
            settingsButton?.setOnClickListener {
                showSettingsBottomSheet()
            }

            // Долгое нажатие открывает журнал.
            settingsButton?.setOnLongClickListener {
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

                true
            }

            setupKeyboardListener()

            findViewById<Button>(
                R.id.attachPhotoButton
            )?.setOnClickListener {
                pickPhotoForChat.launch("image/*")
            }

            findViewById<TextView>(
                R.id.removePhotoBtn
            )?.setOnClickListener {
                attachedPhotoUri = null
                attachedPhotoBar?.visibility = View.GONE
            }

            findViewById<Button>(
                R.id.sendButton
            )?.setOnClickListener {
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

    private fun setupKeyboardListener() {
        val rootView = findViewById<View>(
            android.R.id.content
        )

        rootView.viewTreeObserver.addOnGlobalLayoutListener(
            object : ViewTreeObserver.OnGlobalLayoutListener {

                override fun onGlobalLayout() {
                    val r = Rect()

                    rootView.getWindowVisibleDisplayFrame(r)

                    val screenHeight =
                        rootView.rootView.height

                    val keypadHeight =
                        screenHeight - r.bottom

                    val isVisibleNow =
                        keypadHeight > screenHeight * 0.15

                    if (isVisibleNow != isKeyboardVisible) {
                        isKeyboardVisible = isVisibleNow

                        if (isKeyboardVisible) {
                            sphere?.setExploded(true)
                            chatScrollView?.visibility =
                                View.VISIBLE
                        } else {
                            sphere?.setExploded(false)
                            chatScrollView?.visibility =
                                View.INVISIBLE
                        }
                    }
                }
            }
        )
    }

    override fun onResume() {
        super.onResume()
        syncBackgroundButtonState()
    }

    private fun isListeningServiceRunning(): Boolean {
        val manager =
            getSystemService(
                Context.ACTIVITY_SERVICE
            ) as ActivityManager

        @Suppress("DEPRECATION")
        for (service in manager.getRunningServices(Int.MAX_VALUE)) {
            if (
                JarvisListeningService::class.java.name ==
                service.service.className
            ) {
                return true
            }
        }

        return false
    }

    private fun syncBackgroundButtonState() {
        backgroundModeOn = isListeningServiceRunning()
    }

    private fun showSettingsBottomSheet() {
        syncBackgroundButtonState()

        val bottomSheetDialog = BottomSheetDialog(this)

        val sheetView = layoutInflater.inflate(
            R.layout.sheet_settings,
            null
        )

        bottomSheetDialog.setContentView(sheetView)

        val switchBackground =
            sheetView.findViewById<Switch>(
                R.id.switchBackground
            )

        val switchWakeWord =
            sheetView.findViewById<Switch>(
                R.id.switchWakeWord
            )

        val switchRude =
            sheetView.findViewById<Switch>(
                R.id.switchRude
            )

        val btnClose =
            sheetView.findViewById<Button>(
                R.id.btnCloseSheet
            )

        switchBackground.isChecked = backgroundModeOn
        switchWakeWord.isChecked = wakeWordEnabled
        switchRude.isChecked = Personality.rudeModeEnabled

        switchBackground.setOnCheckedChangeListener { _, isChecked ->
            if (isChecked != backgroundModeOn) {
                toggleBackgroundMode()
            }
        }

        switchWakeWord.setOnCheckedChangeListener { _, isChecked ->
            wakeWordEnabled = isChecked

            prefs.edit()
                .putBoolean("wake_word_enabled", isChecked)
                .apply()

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
                } else {
                    if (!backgroundModeOn) {
                        toggleBackgroundMode()
                    }
                }

                addTextMessageToChat(
                    "Разрешение получено. Теперь я слушаю слово «Джарвис» в фоне.",
                    isUser = false
                )
            } else {
                if (backgroundModeOn) {
                    toggleBackgroundMode()
                }

                addTextMessageToChat(
                    "Постоянное прослушивание отключено.",
                    isUser = false
                )
            }
        }

        switchRude.setOnCheckedChangeListener { _, isChecked ->
            Personality.rudeModeEnabled = isChecked

            val msg = if (isChecked) {
                "Дерзкий режим включён."
            } else {
                "Вежливый режим, сэр."
            }

            addTextMessageToChat(
                msg,
                isUser = false
            )

            JarvisCore.speakQuick(msg)
        }

        btnClose.setOnClickListener {
            bottomSheetDialog.dismiss()
        }

        bottomSheetDialog.show()
    }

    private fun processUserMessage(text: String) {
        try {
            val displayText =
                text.removePrefix("__INTERRUPTED__").trim()

            addTextMessageToChat(
                displayText,
                isUser = true
            )

            val lower = displayText.lowercase()
            val photoToEdit = attachedPhotoUri

            if (photoToEdit != null) {
                attachedPhotoUri = null
                attachedPhotoBar?.visibility = View.GONE

                statusText?.text =
                    "Редактирую фото в облаке..."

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

    private fun addTextMessageToChat(
        message: String,
        isUser: Boolean
    ) {
        val container = chatContainer ?: return

        val tv = TextView(this).apply {
            text = if (isUser) {
                "Вы: $message"
            } else {
                "Джарвис: $message"
            }

            setTextColor(
                if (isUser) {
                    Color.WHITE
                } else {
                    Color.parseColor("#00E5FF")
                }
            )

            textSize = 14f
            setPadding(24, 16, 24, 16)

            setBackgroundColor(
                if (isUser) {
                    Color.parseColor("#142238")
                } else {
                    Color.parseColor("#0B1320")
                }
            )

            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = if (isUser) {
                    Gravity.END
                } else {
                    Gravity.START
                }

                setMargins(0, 6, 0, 6)
            }
        }

        container.addView(tv)

        chatScrollView?.post {
            chatScrollView?.fullScroll(
                View.FOCUS_DOWN
            )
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
                gravity = if (isUser) {
                    Gravity.END
                } else {
                    Gravity.START
                }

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
            chatScrollView?.fullScroll(
                View.FOCUS_DOWN
            )
        }
    }

    private fun toggleBackgroundMode() {
        val serviceIntent = Intent(
            this,
            JarvisListeningService::class.java
        )

        if (!backgroundModeOn) {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(
                    this,
                    "Разрешите показ поверх других окон",
                    Toast.LENGTH_LONG
                ).show()

                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                )

                return
            }

            ContextCompat.startForegroundService(
                this,
                serviceIntent
            )

            backgroundModeOn = true

        } else {
            stopService(serviceIntent)
            backgroundModeOn = false
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        voice?.destroy()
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

        val overlay = FrameLayout(this)
        overlay.setBackgroundColor(Color.BLACK)
        overlay.isClickable = true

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

        fun finishIntro() {
            if (finished) return

            finished = true

            try {
                video.stopPlayback()
            } catch (_: Exception) {
            }

            root.removeView(overlay)
        }

        video.setOnCompletionListener {
            finishIntro()
        }

        video.setOnErrorListener { _, _, _ ->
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

            video.start()

        } catch (e: Exception) {
            CrashLogger.log(
                "ОШИБКА ЗАСТАВКИ",
                e
            )

            finishIntro()
        }
    }
}

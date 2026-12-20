package com.user.jarvis

import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

/** Экран «Команды»: примеры фраз по разделам, чтобы не держать всё в голове. */
class CommandsActivity : AppCompatActivity() {

    private val sections: List<Pair<String, List<String>>> = listOf(
        "Приложения" to listOf(
            "Джарвис, открой ватсап",
            "Джарвис, закрой ватсап (закрывает по-настоящему)",
            "Джарвис, закрой это приложение",
            "Джарвис, закрой все приложения",
            "Джарвис, сверни (на рабочий стол)"
        ),
        "Звонки и сообщения" to listOf(
            "Джарвис, позвони маме",
            "Джарвис, напиши в ватсап Диме: привет",
            "Джарвис, ответь буду через десять минут (на последнее сообщение)"
        ),
        "Телефон" to listOf(
            "Джарвис, сколько заряда",
            "Джарвис, сделай громче / тише / громкость на пятьдесят",
            "Джарвис, яркость на семьдесят / ярче / темнее",
            "Джарвис, включи не беспокоить",
            "Джарвис, включи фонарик",
            "Джарвис, сделай скриншот",
            "Джарвис, запиши экран (откроет шторку с кнопкой записи)"
        ),
        "Музыка" to listOf(
            "Джарвис, включи музыку",
            "Джарвис, пауза",
            "Джарвис, следующая песня / предыдущая песня",
            "Джарвис, включи песню <название>"
        ),
        "Время и напоминания" to listOf(
            "Джарвис, сколько времени / какое сегодня число",
            "Джарвис, поставь таймер на десять минут",
            "Джарвис, напомни через час позвонить маме",
            "Джарвис, напомни завтра в девять утра про встречу",
            "Джарвис, какие у меня напоминания",
            "Джарвис, удали напоминания"
        ),
        "Сценарии одной фразой" to listOf(
            "Джарвис, ложусь спать",
            "Джарвис, я дома",
            "Джарвис, режим работы",
            "Джарвис, я за рулём"
        ),
        "Режим за рулём" to listOf(
            "Джарвис, включи режим за рулём (читает сообщения вслух)",
            "Джарвис, прочитай сообщения",
            "Джарвис, выключи режим за рулём"
        ),
        "Поиск по телефону" to listOf(
            "Джарвис, какие у меня сегодня события",
            "Джарвис, что в календаре завтра",
            "Джарвис, найди файл отчёт",
            "Джарвис, сколько у меня фото сегодня"
        ),
        "Перевод" to listOf(
            "Джарвис, как по-английски где вокзал",
            "Джарвис, переведи на немецкий доброе утро"
        ),
        "Заметки и память" to listOf(
            "Джарвис, запиши заметку купить хлеб",
            "Джарвис, прочитай заметки",
            "Джарвис, запомни, что у меня встреча в пятницу"
        )
    )

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val accent = JarvisSettings.accent(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_main_gradient)
            fitsSystemWindows = true
        }

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(10))
        }
        val back = ImageView(this).apply {
            setImageResource(R.drawable.ic_back)
            setColorFilter(accent)
            setOnClickListener { finish() }
            layoutParams = LinearLayout.LayoutParams(dp(30), dp(30))
        }
        val title = TextView(this).apply {
            text = "Команды"
            textSize = 24f
            setTextColor(accent)
            setPadding(dp(14), 0, 0, 0)
        }
        top.addView(back)
        top.addView(title)
        root.addView(top)

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(24))
        }

        for ((name, lines) in sections) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.bg_card)
                tag = "stroke1"
                setPadding(dp(16), dp(12), dp(16), dp(14))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(12) }
            }
            card.addView(TextView(this).apply {
                text = name
                textSize = 17f
                setTextColor(accent)
                setPadding(0, 0, 0, dp(6))
            })
            for (line in lines) {
                card.addView(TextView(this).apply {
                    text = "•  $line"
                    textSize = 15f
                    setTextColor(Color.parseColor("#E8FFFF"))
                    setPadding(0, dp(3), 0, dp(3))
                })
            }
            content.addView(card)
        }

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(content)
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        root.addView(
            scroll,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        )

        setContentView(root)
        ThemeUtil.apply(root, accent)
    }
}

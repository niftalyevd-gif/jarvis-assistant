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
            "Атлас, открой ватсап",
            "Атлас, закрой ватсап (закрывает по-настоящему)",
            "Атлас, закрой это приложение",
            "Атлас, закрой все приложения",
            "Атлас, сверни (на рабочий стол)"
        ),
        "Звонки и сообщения" to listOf(
            "Атлас, позвони маме",
            "Атлас, напиши в ватсап Диме: привет",
            "Атлас, ответь буду через десять минут (на последнее сообщение)"
        ),
        "Телефон" to listOf(
            "Атлас, сколько заряда",
            "Атлас, сделай громче / тише / громкость на пятьдесят",
            "Атлас, яркость на семьдесят / ярче / темнее",
            "Атлас, включи не беспокоить",
            "Атлас, включи фонарик",
            "Атлас, сделай скриншот",
            "Атлас, запиши экран (откроет шторку с кнопкой записи)"
        ),
        "Музыка" to listOf(
            "Атлас, включи музыку",
            "Атлас, пауза",
            "Атлас, следующая песня / предыдущая песня",
            "Атлас, включи песню <название>"
        ),
        "Время и напоминания" to listOf(
            "Атлас, сколько времени / какое сегодня число",
            "Атлас, поставь таймер на десять минут",
            "Атлас, напомни через час позвонить маме",
            "Атлас, напомни завтра в девять утра про встречу",
            "Атлас, какие у меня напоминания",
            "Атлас, удали напоминания"
        ),
        "Сценарии одной фразой" to listOf(
            "Атлас, ложусь спать",
            "Атлас, я дома",
            "Атлас, режим работы",
            "Атлас, я за рулём"
        ),
        "Режим за рулём" to listOf(
            "Атлас, включи режим за рулём (читает сообщения вслух)",
            "Атлас, прочитай сообщения",
            "Атлас, выключи режим за рулём"
        ),
        "Поиск по телефону" to listOf(
            "Атлас, какие у меня сегодня события",
            "Атлас, что в календаре завтра",
            "Атлас, найди файл отчёт",
            "Атлас, сколько у меня фото сегодня"
        ),
        "Перевод" to listOf(
            "Атлас, как по-английски где вокзал",
            "Атлас, переведи на немецкий доброе утро"
        ),
        "Заметки и память" to listOf(
            "Атлас, запиши заметку купить хлеб",
            "Атлас, прочитай заметки",
            "Атлас, запомни, что у меня встреча в пятницу"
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

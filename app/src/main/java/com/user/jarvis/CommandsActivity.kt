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

class CommandsActivity : AppCompatActivity() {

    private val sections: List<Pair<String, List<String>>> = listOf(
        "Приложения и управление экраном" to listOf(
            "Атлас, открой <название> / запусти <название>",
            "Атлас, закрой <название>",
            "Атлас, закрой это приложение",
            "Атлас, закрой все приложения",
            "Атлас, сверни / на рабочий стол",
            "Атлас, выключись (останавливает фоновую службу)"
        ),
        "Звонки, сообщения и режим за рулём" to listOf(
            "Атлас, позвони <имя контакта>",
            "Атлас, напиши в ватсап <имя>: <текст>",
            "Атлас, прочитай сообщение / прочитай сообщения",
            "Атлас, озвучь уведомления / что нового / есть новые сообщения",
            "Атлас, ответь <текст> (ответ на последнее входящее)",
            "Атлас, включи режим за рулём / выключи режим за рулём / я приехал"
        ),
        "Музыка" to listOf(
            "Атлас, включи музыку / запусти плеер / продолжи воспроизведение",
            "Атлас, включи песню <название> / поставь трек <название>",
            "Атлас, пауза / останови музыку / выключи музыку",
            "Атлас, следующая песня / следующий трек / пропусти",
            "Атлас, предыдущая песня / прошлый трек"
        ),
        "Время, таймеры и напоминания" to listOf(
            "Атлас, сколько времени / какое сегодня число",
            "Атлас, поставь таймер на <время> / секундомер",
            "Атлас, напомни через десять минут позвонить маме",
            "Атлас, напомни через 13 дней в 7 утра про свадьбу",
            "Атлас, напомни завтра в девять утра про встречу",
            "Атлас, какие у меня напоминания",
            "Атлас, удали напоминания"
        ),
        "Телефон, камера и оформление" to listOf(
            "Атлас, сколько заряда",
            "Атлас, сделай громче / тише / громкость на пятьдесят",
            "Атлас, яркость на семьдесят / ярче / темнее",
            "Атлас, включи не беспокоить / включи фонарик",
            "Атлас, сделай скриншот / запиши экран",
            "Атлас, найди телефон",
            "Команды камеры, системных переключателей и смены цвета темы"
        ),
        "Сводка, привычки и режимы общения" to listOf(
            "Утренняя сводка",
            "Режим «не слушай»",
            "Команды трекера привычек",
            "Атлас, включи грубый режим / будь дерзким / без цензуры",
            "Атлас, включи вежливый режим / будь вежливым",
            "Атлас, статус модели"
        ),
        "Сценарии одной фразой" to listOf(
            "Атлас, ложусь спать",
            "Атлас, я дома",
            "Атлас, режим работы",
            "Атлас, я за рулём"
        ),
        "Заметки и долговременная память" to listOf(
            "Атлас, запиши заметку <текст> / добавь в заметки <текст>",
            "Атлас, прочитай заметки",
            "Атлас, запомни, что <факт>"
        ),
        "Поиск по телефону, погода и интернет" to listOf(
            "Атлас, какая погода / температура",
            "Атлас, что такое <термин> / кто такой <имя> (Википедия)",
            "Атлас, найди <запрос> / поищи <запрос> / спроси у сети <запрос>",
            "Атлас, какие у меня сегодня события / что в календаре завтра",
            "Атлас, найди файл <название> / сколько у меня фото сегодня"
        ),
        "Перевод, расчёты и игры" to listOf(
            "Атлас, как по-английски <фраза> / переведи на немецкий <фраза>",
            "Атлас, посчитай <выражение> (арифметика)",
            "Случайное число / подбрось монетку / брось кубик",
            "Атлас, морской бой / корабли (выстрелы вида «Б3»)",
            "Атлас, угадай число (от 1 до 20) / сыграем в кости",
            "Атлас, загадай загадку / давай поспорим / хватит играть"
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

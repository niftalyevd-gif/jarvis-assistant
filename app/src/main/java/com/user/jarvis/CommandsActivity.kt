package com.user.jarvis

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class CommandsActivity : AppCompatActivity() {

    private data class CommandGroup(
        val title: String,
        val hint: String,
        val commands: List<String>
    )

    private val groups = listOf(
        CommandGroup(
            title = "Приложения и окна",
            hint = "Управление запущенными программами",
            commands = listOf(
                "Атлас, открой ватсап / запусти <приложение>",
                "Атлас, закрой ватсап (закрывает по-настоящему)",
                "Атлас, закрой это приложение",
                "Атлас, закрой все приложения",
                "Атлас, сверни / на рабочий стол",
                "Атлас, выключись (останавливает фоновый сервис)"
            )
        ),
        CommandGroup(
            title = "Звонки и сообщения",
            hint = "Часть команд уточняется через Google для точности имён",
            commands = listOf(
                "Атлас, позвони маме",
                "Атлас, напиши в ватсап Диме: привет",
                "Атлас, ответь: буду через десять минут (на последнее сообщение)"
            )
        ),
        CommandGroup(
            title = "Телефон и система",
            hint = "Громкость, экран, переключатели и поиск",
            commands = listOf(
                "Атлас, сколько заряда",
                "Атлас, сделай громче / тише / громкость на пятьдесят",
                "Атлас, яркость на семьдесят / ярче / темнее",
                "Атлас, включи не беспокоить",
                "Атлас, включи фонарик / камеру",
                "Атлас, сделай скриншот",
                "Атлас, запиши экран (откроет шторку с кнопкой записи)",
                "Атлас, найди телефон"
            )
        ),
        CommandGroup(
            title = "Время, сводка и привычки",
            hint = "Таймеры, напоминания и ежедневный ритм",
            commands = listOf(
                "Атлас, утренняя сводка / сводка / что по плану / статус дня",
                "Атлас, поставь таймер на 5 минут / секундомер",
                "Атлас, напомни через час / в 18:00 ...",
                "Команды привычек (отметка и проверка прогресса)",
                "Атлас, не слушай (режим тишины QuietMode)"
            )
        ),
        CommandGroup(
            title = "Знания и расчёты",
            hint = "Офлайн-математика, погода и сеть",
            commands = listOf(
                "Атлас, сколько будет 145 * 28 (калькулятор)",
                "Атлас, какая погода / температура",
                "Атлас, что такое ... / кто такой ... (Википедия)",
                "Атлас, найди в интернете / поищи ... / спроси у сети"
            )
        ),
        CommandGroup(
            title = "Память, голос и тема",
            hint = "Заметки, характер и оформление",
            commands = listOf(
                "Атлас, запиши заметку / добавь в заметки ...",
                "Включи грубый режим / будь дерзким / без цензуры",
                "Включи вежливый режим / будь вежливым",
                "Голосовая смена темы оформления",
                "Атлас, статус модели / состояние модели"
            )
        ),
        CommandGroup(
            title = "Игры, код и нейросеть",
            hint = "Развлечения, разбор задач и прямые запросы",
            commands = listOf(
                "Атлас, монетка / кубик / случайное число",
                "Мини-игры и интерактивы (GameRouter)",
                "Вопросы по коду и сборке (CodeMentor)",
                "Нейросеть <запрос> / Гемма <запрос>"
            )
        )
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeUtil.applyTheme(this)
        super.onCreate(savedInstanceState)

        val accent = ThemeUtil.accentColor(this)
        val bgStart = ContextCompat.getColor(this, R.color.bg_dark_start)
        val bgEnd = ContextCompat.getColor(this, R.color.bg_dark_end)
        val textPrimary = ContextCompat.getColor(this, R.color.text_primary)
        val textSecondary = ContextCompat.getColor(this, R.color.text_secondary)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(bgStart, bgEnd)
            )
        }

        // Верхняя панель
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(14), dp(16), dp(10))
        }
        val backBtn = ImageButton(this).apply {
            setImageResource(R.drawable.ic_back)
            setColorFilter(accent)
            background = null
            contentDescription = "Назад"
            setOnClickListener { finish() }
        }
        val title = TextView(this).apply {
            text = "Команды Атласа"
            textSize = 21f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(textPrimary)
            setPadding(dp(10), 0, 0, 0)
        }
        header.addView(backBtn, LinearLayout.LayoutParams(dp(40), dp(40)))
        header.addView(title)
        root.addView(header)

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            setPadding(dp(14), dp(4), dp(14), dp(20))
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        // Короткая памятка как обращаться
        val tipCard = makeCard(accent, alphaBg = 0x44).apply {
            addView(TextView(this@CommandsActivity).apply {
                text = "Как говорить: начинай с «Атлас» в фоне или пиши/диктуй команду напрямую. Короткие заметки и расчёты работают офлайн."
                textSize = 13f
                setTextColor(textSecondary)
                setLineSpacing(dp(2).toFloat(), 1.15f)
            })
        }
        container.addView(tipCard, cardParams(bottomDp = 12))

        groups.forEachIndexed { idx, group ->
            val card = makeCard(accent, alphaBg = 0x33)

            val groupTitle = TextView(this).apply {
                text = group.title
                textSize = 17f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(accent)
            }
            val groupHint = TextView(this).apply {
                text = group.hint
                textSize = 12f
                setTextColor(textSecondary)
                setPadding(0, dp(2), 0, dp(8))
            }
            card.addView(groupTitle)
            card.addView(groupHint)

            group.commands.forEach { cmd ->
                val row = TextView(this).apply {
                    text = "•  $cmd"
                    textSize = 14f
                    setTextColor(textPrimary)
                    setPadding(0, dp(4), 0, dp(4))
                    setLineSpacing(dp(2).toFloat(), 1.1f)
                }
                card.addView(row)
            }

            val bottomMargin = if (idx == groups.lastIndex) 8 else 12
            container.addView(card, cardParams(bottomDp = bottomMargin))
        }

        scroll.addView(container)
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
    }

    private fun makeCard(accent: Int, alphaBg: Int): LinearLayout {
        val bg = GradientDrawable().apply {
            cornerRadius = dp(18).toFloat()
            setColor(Color.argb(alphaBg, 26, 20, 56))
            setStroke(dp(1.5f), Color.argb(0x99, Color.red(accent), Color.green(accent), Color.blue(accent)))
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = bg
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
    }

    private fun cardParams(bottomDp: Int): LinearLayout.LayoutParams {
        return LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            bottomMargin = dp(bottomDp)
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
    private fun dp(value: Float): Int = (value * resources.displayMetrics.density).toInt()
}

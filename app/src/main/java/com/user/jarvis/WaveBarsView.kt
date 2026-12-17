package com.user.jarvis

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import kotlin.math.abs
import kotlin.math.sin

/**
 * Полоски по бокам от микрофона. Высота зависит от громкости (setLevel 0..1).
 * В середине оставлено пустое место под большую кнопку микрофона.
 */
class WaveBarsView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val rect = RectF()

    private var accent = Color.parseColor("#00E5FF")
    private var level = 0f
    private var shown = 0f
    private var phase = 0f

    private val bars = 41
    private val gapBars = 6 // пустые полоски в центре

    fun setAccent(color: Int) {
        accent = color
    }

    fun setLevel(value: Float) {
        level = value.coerceIn(0f, 1f)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        shown += (level - shown) * 0.25f
        phase += 0.22f

        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val slot = w / bars
        val barW = slot * 0.42f
        val mid = bars / 2
        paint.color = accent

        for (i in 0 until bars) {
            val dist = abs(i - mid)
            if (dist < gapBars) continue

            // чем дальше от центра, тем ниже полоска
            val envelope = 1f - (dist - gapBars).toFloat() / (mid - gapBars + 2)
            val wobble = 0.55f + 0.45f * sin((phase + i * 0.7f).toDouble()).toFloat()
            val minH = 3f * density
            val barH = (minH + (h * 0.9f - minH) * shown * envelope * wobble).coerceAtLeast(minH)

            val x = i * slot + (slot - barW) / 2f
            rect.set(x, (h - barH) / 2f, x + barW, (h + barH) / 2f)
            paint.alpha = (110 + 145 * envelope).toInt().coerceIn(0, 255)
            canvas.drawRoundRect(rect, barW / 2f, barW / 2f, paint)
        }

        postInvalidateOnAnimation()
    }
}

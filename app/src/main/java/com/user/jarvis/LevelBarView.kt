package com.user.jarvis

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View

/**
 * Полоска уровня звука из косых сегментов. Белая отметка показывает порог срабатывания.
 */
class LevelBarView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val markPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.WHITE
    }
    private val rect = RectF()

    private var accent = Color.parseColor("#00E5FF")
    private var level = 0f
    private var threshold = 0f

    private val segments = 28

    fun setAccent(color: Int) {
        accent = color
        invalidate()
    }

    fun setLevel(value: Float) {
        level = value.coerceIn(0f, 1f)
        invalidate()
    }

    fun setThreshold(value: Float) {
        threshold = value.coerceIn(0f, 1f)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val slot = w / segments
        val segW = slot * 0.66f
        val lit = (level * segments).toInt()
        val markIndex = (threshold * segments).toInt().coerceIn(0, segments - 1)
        markPaint.strokeWidth = 1.5f * density

        for (i in 0 until segments) {
            val x = i * slot + (slot - segW) / 2f
            rect.set(x, 0f, x + segW, h)
            paint.color = accent
            paint.alpha = if (i < lit) 255 else 45
            canvas.drawRoundRect(rect, 3f * density, 3f * density, paint)

            if (i == markIndex) {
                canvas.drawRoundRect(rect, 3f * density, 3f * density, markPaint)
            }
        }
    }
}

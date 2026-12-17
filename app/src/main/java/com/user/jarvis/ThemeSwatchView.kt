package com.user.jarvis

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import androidx.core.graphics.ColorUtils
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Маленькая картинка сферы для карточки выбора темы.
 */
class ThemeSwatchView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val rect = RectF()
    private var color = Color.parseColor("#00E5FF")

    fun setColor(value: Int) {
        color = value
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val r = min(width, height) * 0.36f

        ringPaint.color = ColorUtils.setAlphaComponent(color, 200)
        ringPaint.strokeWidth = 1.5f * density
        canvas.save()
        canvas.rotate(-14f, cx, cy)
        rect.set(cx - r * 1.45f, cy - r * 0.4f, cx + r * 1.45f, cy + r * 0.4f)
        canvas.drawOval(rect, ringPaint)
        canvas.restore()

        val n = 70
        val golden = Math.PI * (1.0 + sqrt(5.0))
        for (i in 0 until n) {
            val phi = Math.acos(1.0 - 2.0 * (i + 0.5) / n)
            val theta = golden * i
            val x = sin(phi) * cos(theta)
            val y = cos(phi)
            val z = sin(phi) * sin(theta)
            val depth = ((z + 1.0) / 2.0).toFloat()
            paint.color = color
            paint.alpha = (90 + depth * 165).toInt()
            canvas.drawCircle(cx + (x * r).toFloat(), cy + (y * r).toFloat(), (0.7f + depth * 1.5f) * density, paint)
        }
    }
}

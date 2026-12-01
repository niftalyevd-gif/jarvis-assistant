
package com.user.jarvis

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.view.View
import android.view.animation.DecelerateInterpolator
import kotlin.math.min

class IronManIntroView(
    context: Context,
    private val onFinished: (() -> Unit)? = null
) : View(context) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    private var progress = 0f
    private var animator: ValueAnimator? = null

    private val cyan = Color.rgb(0, 229, 255)
    private val gold = Color.rgb(255, 190, 45)
    private val red = Color.rgb(150, 25, 30)

    init {
        setLayerType(View.LAYER_TYPE_SOFTWARE, null)
        isClickable = true
        isFocusable = true
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        startAnimation()
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }

    private fun startAnimation() {
        animator?.cancel()

        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 4800L
            interpolator = DecelerateInterpolator(1.5f)

            addUpdateListener {
                progress = it.animatedValue as Float
                invalidate()
            }

            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    onFinished?.invoke()
                }
            })

            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val w = width.toFloat()
        val h = height.toFloat()

        if (w <= 0f || h <= 0f) return

        val p = progress

        // Затемнение экрана
        canvas.drawColor(Color.rgb(3, 6, 12))

        // Свет за шлемом
        drawBackgroundGlow(canvas, w, h, p)

        // Эффекты сканирования
        drawHud(canvas, w, h, p)

        // Появление шлема
        val helmetProgress = ((p - 0.12f) / 0.42f)
            .coerceIn(0f, 1f)

        val helmetScale = 0.65f + helmetProgress * 0.35f
        val helmetAlpha = (helmetProgress * 255f).toInt()

        canvas.save()

        canvas.translate(w / 2f, h * 0.43f)
        canvas.scale(helmetScale, helmetScale)

        drawHelmet(canvas, helmetAlpha, p)

        canvas.restore()

        // Реактор на груди
        drawArcReactor(canvas, w, h, p)

        // Название и надпись
        drawTitle(canvas, w, h, p)

        // Финальная вспышка
        if (p > 0.82f) {
            val flash = ((p - 0.82f) / 0.18f)
                .coerceIn(0f, 1f)

            paint.color = Color.WHITE
            paint.alpha = ((1f - flash) * 90f).toInt()

            canvas.drawRect(0f, 0f, w, h, paint)
        }

        // Плавное исчезновение заставки
        if (p > 0.88f) {
            val fade = ((p - 0.88f) / 0.12f)
                .coerceIn(0f, 1f)

            paint.color = Color.BLACK
            paint.alpha = (fade * 255f).toInt()

            canvas.drawRect(0f, 0f, w, h, paint)
        }
    }

    private fun drawBackgroundGlow(
        canvas: Canvas,
        w: Float,
        h: Float,
        p: Float
    ) {
        val radius = min(w, h) * 0.58f

        paint.shader = RadialGradient(
            w / 2f,
            h * 0.43f,
            radius,
            intArrayOf(
                Color.argb(75, 0, 150, 255),
                Color.argb(25, 0, 70, 150),
                Color.TRANSPARENT
            ),
            null,
            Shader.TileMode.CLAMP
        )

        canvas.drawCircle(
            w / 2f,
            h * 0.43f,
            radius,
            paint
        )

        paint.shader = null

        // Световые лучи
        val rayAlpha = (p * 100f).toInt().coerceIn(0, 100)

        paint.color = Color.argb(rayAlpha, 0, 180, 255)
        paint.strokeWidth = 1.5f

        val centerX = w / 2f
        val centerY = h * 0.43f

        for (i in 0..11) {
            val angle = Math.toRadians(i * 30.0)
            val radiusStart = min(w, h) * 0.18f
            val radiusEnd = min(w, h) * 0.48f

            val x1 = centerX +
                kotlin.math.cos(angle).toFloat() * radiusStart

            val y1 = centerY +
                kotlin.math.sin(angle).toFloat() * radiusStart

            val x2 = centerX +
                kotlin.math.cos(angle).toFloat() * radiusEnd

            val y2 = centerY +
                kotlin.math.sin(angle).toFloat() * radiusEnd

            canvas.drawLine(x1, y1, x2, y2, paint)
        }
    }

    private fun drawHelmet(
        canvas: Canvas,
        alpha: Int,
        p: Float
    ) {
        // Шлем в оригинальном стилизованном дизайне
        val helmet = Path().apply {
            moveTo(-130f, -125f)
            lineTo(-85f, -165f)
            lineTo(0f, -185f)
            lineTo(85f, -165f)
            lineTo(130f, -125f)

            lineTo(115f, 20f)
            lineTo(75f, 125f)
            lineTo(0f, 165f)
            lineTo(-75f, 125f)
            lineTo(-115f, 20f)

            close()
        }

        // Красная броня
        paint.color = red
        paint.alpha = alpha
        paint.style = Paint.Style.FILL

        canvas.drawPath(helmet, paint)

        // Золотая лицевая часть
        val face = Path().apply {
            moveTo(-95f, -105f)
            lineTo(-55f, -145f)
            lineTo(0f, -155f)
            lineTo(55f, -145f)
            lineTo(95f, -105f)

            lineTo(80f, 10f)
            lineTo(50f, 100f)
            lineTo(0f, 135f)
            lineTo(-50f, 100f)
            lineTo(-80f, 10f)

            close()
        }

        paint.color = gold
        paint.alpha = alpha

        canvas.drawPath(face, paint)

        // Контуры брони
        paint.color = Color.rgb(255, 220, 100)
        paint.alpha = alpha
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 4f

        canvas.drawPath(face, paint)

        paint.style = Paint.Style.FILL

        // Нижняя часть маски
        val jaw = Path().apply {
            moveTo(-80f, 10f)
            lineTo(-50f, 100f)
            lineTo(0f, 135f)
            lineTo(50f, 100f)
            lineTo(80f, 10f)
            lineTo(35f, 45f)
            lineTo(0f, 35f)
            lineTo(-35f, 45f)
            close()
        }

        paint.color = Color.rgb(180, 110, 20)
        paint.alpha = alpha

        canvas.drawPath(jaw, paint)

        // Глаза сначала тёмные
        val eyeLeft = Path().apply {
            moveTo(-90f, -35f)
            lineTo(-25f, -20f)
            lineTo(-50f, 5f)
            lineTo(-85f, -5f)
            close()
        }

        val eyeRight = Path().apply {
            moveTo(90f, -35f)
            lineTo(25f, -20f)
            lineTo(50f, 5f)
            lineTo(85f, -5f)
            close()
        }

        paint.color = Color.rgb(5, 15, 25)
        paint.alpha = alpha

        canvas.drawPath(eyeLeft, paint)
        canvas.drawPath(eyeRight, paint)

        // Глаза загораются
        val eyeProgress = ((p - 0.42f) / 0.15f)
            .coerceIn(0f, 1f)

        if (eyeProgress > 0f) {
            val eyeAlpha = (eyeProgress * alpha)
                .toInt()
                .coerceIn(0, 255)

            paint.color = Color.argb(
                eyeAlpha,
                0,
                220,
                255
            )

            paint.setShadowLayer(
                25f,
                0f,
                0f,
                Color.CYAN
            )

            canvas.drawPath(eyeLeft, paint)
            canvas.drawPath(eyeRight, paint)

            paint.clearShadowLayer()
        }

        // Центральная линия маски
        paint.color = Color.argb(alpha, 90, 55, 10)
        paint.strokeWidth = 3f

        canvas.drawLine(0f, -150f, 0f, 35f, paint)

        // Стираем прозрачность и эффекты
        paint.alpha = 255
        paint.style = Paint.Style.FILL
    }

    private fun drawArcReactor(
        canvas: Canvas,
        w: Float,
        h: Float,
        p: Float
    ) {
        val reactorProgress = ((p - 0.48f) / 0.22f)
            .coerceIn(0f, 1f)

        if (reactorProgress <= 0f) return

        val x = w / 2f
        val y = h * 0.73f
        val radius = 42f * reactorProgress

        // Внешнее свечение
        paint.color = Color.argb(
            (reactorProgress * 70f).toInt(),
            0,
            170,
            255
        )

        paint.setShadowLayer(
            35f,
            0f,
            0f,
            Color.CYAN
        )

        canvas.drawCircle(x, y, radius * 1.7f, paint)

        paint.clearShadowLayer()

        // Внешнее кольцо
        paint.color = cyan
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 5f

        canvas.drawCircle(x, y, radius, paint)

        // Внутреннее ядро
        paint.style = Paint.Style.FILL
        paint.color = Color.WHITE

        canvas.drawCircle(
            x,
            y,
            radius * 0.48f,
            paint
        )

        paint.color = cyan

        canvas.drawCircle(
            x,
            y,
            radius * 0.25f,
            paint
        )

        // Энергетические линии
        paint.color = Color.argb(
            (reactorProgress * 200f).toInt(),
            0,
            220,
            255
        )

        paint.strokeWidth = 2f

        for (i in 0..7) {
            val angle = Math.toRadians(i * 45.0)

            val startRadius = radius * 1.1f
            val endRadius = radius * 1.8f

            canvas.drawLine(
                x + kotlin.math.cos(angle).toFloat() * startRadius,
                y + kotlin.math.sin(angle).toFloat() * startRadius,
                x + kotlin.math.cos(angle).toFloat() * endRadius,
                y + kotlin.math.sin(angle).toFloat() * endRadius,
                paint
            )
        }

        paint.style = Paint.Style.FILL
    }

    private fun drawHud(
        canvas: Canvas,
        w: Float,
        h: Float,
        p: Float
    ) {
        val alpha = (p * 180f).toInt().coerceIn(0, 180)

        paint.color = Color.argb(alpha, 0, 200, 255)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.5f

        val margin = 28f

        // Угловые элементы HUD
        canvas.drawLine(
            margin,
            margin,
            margin + 65f,
            margin,
            paint
        )

        canvas.drawLine(
            margin,
            margin,
            margin,
            margin + 65f,
            paint
        )

        canvas.drawLine(
            w - margin,
            margin,
            w - margin - 65f,
            margin,
            paint
        )

        canvas.drawLine(
            w - margin,
            margin,
            w - margin,
            margin + 65f,
            paint
        )

        canvas.drawLine(
            margin,
            h - margin,
            margin + 65f,
            h - margin,
            paint
        )

        canvas.drawLine(
            margin,
            h - margin,
            margin,
            h - margin - 65f,
            paint
        )

        canvas.drawLine(
            w - margin,
            h - margin,
            w - margin - 65f,
            h - margin,
            paint
        )

        canvas.drawLine(
            w - margin,
            h - margin,
            w - margin,
            h - margin - 65f,
            paint
        )

        // Центральное сканирующее кольцо
        val scanRadius = min(w, h) * 0.37f

        canvas.drawCircle(
            w / 2f,
            h * 0.43f,
            scanRadius,
            paint
        )

        paint.style = Paint.Style.FILL
    }

    private fun drawTitle(
        canvas: Canvas,
        w: Float,
        h: Float,
        p: Float
    ) {
        val titleProgress = ((p - 0.62f) / 0.18f)
            .coerceIn(0f, 1f)

        if (titleProgress <= 0f) return

        paint.color = Color.argb(
            (titleProgress * 255f).toInt(),
            0,
            229,
            255
        )

        paint.textAlign = Paint.Align.CENTER
        paint.textSize = 34f
        paint.typeface = android.graphics.Typeface.create(
            "sans-serif-condensed",
            android.graphics.Typeface.BOLD
        )

        paint.setShadowLayer(
            15f,
            0f,
            0f,
            Color.CYAN
        )

        canvas.drawText(
            "J.A.R.V.I.S.",
            w / 2f,
            h * 0.88f,
            paint
        )

        paint.clearShadowLayer()

        paint.textSize = 12f
        paint.typeface = android.graphics.Typeface.MONOSPACE

        paint.color = Color.argb(
            (titleProgress * 180f).toInt(),
            160,
            210,
            255
        )

        canvas.drawText(
            "SYSTEM INITIALIZED",
            w / 2f,
            h * 0.92f,
            paint
        )

        paint.textAlign = Paint.Align.LEFT
    }
}

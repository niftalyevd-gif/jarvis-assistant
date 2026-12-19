package com.user.jarvis

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.animation.LinearInterpolator
import androidx.core.graphics.ColorUtils
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Сфера из частиц с кольцами, как на макете. View занимает весь экран (лежит под остальными
 * элементами), поэтому частицы при «взрыве» летают по всему экрану. Нажатие срабатывает
 * только на самой сфере.
 *
 * Состояния меняют цвет и поведение: IDLE, BACKGROUND (тусклая), LISTENING (яркая),
 * THINKING (жёлтая, кольцо крутится), SPEAKING (пульсирует), ERROR (красная).
 */
class ParticleSphereView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    enum class Mode { IDLE, BACKGROUND, LISTENING, THINKING, SPEAKING, ERROR }

    private data class Particle(
        val theta: Double,
        val phi: Double,
        var explosionX: Float = 0f,
        var explosionY: Float = 0f,
        var explosionSpeed: Float = 0f
    )

    private val density = resources.displayMetrics.density

    // Где стоит центр сферы по высоте экрана (0.34 = на треть сверху)
    private val centerYFraction = 0.34f

    private val particleCount = 380
    private val particles = ArrayList<Particle>(particleCount)

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val ringRect = RectF()

    private var accent = Color.parseColor("#00E5FF")
    private var mode = Mode.IDLE
    private var currentColor = accent
    private var targetColor = accent

    private var rotationAngle = 0f
    private var currentScale = 1f
    private var targetScale = 1f
    private var breathPhase = 0f
    private var ringPhase = 0f

    private var explosionProgress = 0f
    private var targetExplosionProgress = 0f

    private var glowShader: RadialGradient? = null
    private var glowColorUsed = 0
    private var glowSizeUsed = 0f

    init {
        val goldenAngle = Math.PI * (1.0 + sqrt(5.0))
        for (i in 0 until particleCount) {
            val phi = Math.acos(1.0 - 2.0 * (i + 0.5) / particleCount)
            val theta = goldenAngle * i

            val angle = Random.nextFloat() * Math.PI.toFloat() * 2
            val speed = Random.nextFloat() * 3f + 1f

            particles.add(
                Particle(
                    theta = theta,
                    phi = phi,
                    explosionX = cos(angle.toDouble()).toFloat() * speed,
                    explosionY = sin(angle.toDouble()).toFloat() * speed,
                    explosionSpeed = speed
                )
            )
        }

        ValueAnimator.ofFloat(0f, (Math.PI * 2).toFloat()).apply {
            duration = 9000
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                rotationAngle = it.animatedValue as Float
                breathPhase += 0.01f
                ringPhase += if (mode == Mode.THINKING) 0.045f else 0.008f

                when (mode) {
                    Mode.SPEAKING ->
                        targetScale = 1.04f + 0.10f * (0.5f + 0.5f * sin(breathPhase * 14f))
                    Mode.BACKGROUND ->
                        targetScale = 1f + (JarvisUiState.micLevelRaw / 2500f).coerceIn(0f, 1f) * 0.10f
                    Mode.LISTENING -> Unit // управляется через pulse()
                    else -> targetScale = 1f
                }

                currentScale += (targetScale - currentScale) * 0.15f
                explosionProgress += (targetExplosionProgress - explosionProgress) * 0.1f
                currentColor = ColorUtils.blendARGB(currentColor, targetColor, 0.15f)
                invalidate()
            }
            start()
        }
    }

    private fun colorFor(m: Mode): Int = when (m) {
        Mode.IDLE -> vivid(accent, 0.12f)
        Mode.SPEAKING -> vivid(accent, 0.22f)
        Mode.LISTENING -> vivid(accent, 0.38f)
        Mode.BACKGROUND -> vivid(accent, 0.05f)
        Mode.THINKING -> Color.parseColor("#FFC107")
        Mode.ERROR -> Color.parseColor("#FF3D3D")
    }

    /** Делает цвет насыщенным и ярким: максимум насыщенности и яркости, плюс капля белого. */
    private fun vivid(color: Int, whiteMix: Float): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(color, hsv)
        hsv[1] = (hsv[1] * 1.1f).coerceIn(0.75f, 1f)
        hsv[2] = 1f
        return ColorUtils.blendARGB(Color.HSVToColor(hsv), Color.WHITE, whiteMix)
    }

    fun setAccent(color: Int) {
        accent = color
        targetColor = colorFor(mode)
    }

    fun setMode(newMode: Mode) {
        if (newMode == mode) return
        mode = newMode
        targetColor = colorFor(newMode)
    }

    fun pulse(level: Float) {
        if (mode != Mode.LISTENING) return
        val clamped = level.coerceIn(0f, 1f)
        targetScale = 1f + clamped * 0.35f
    }

    // Совместимость со старым кодом
    fun setListening(listening: Boolean) {
        setMode(if (listening) Mode.LISTENING else Mode.IDLE)
        if (!listening) targetScale = 1f
    }

    // Взрыв при открытой клавиатуре
    fun setExploded(exploded: Boolean) {
        targetExplosionProgress = if (exploded) 1.5f else 0f
    }

    private fun centerX(): Float = width / 2f

    private fun centerY(): Float = height * centerYFraction

    private fun baseRadius(): Float = min(width * 0.27f, 125f * density)

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            if (explosionProgress > 0.25f) return false
            val dx = event.x - centerX()
            val dy = event.y - centerY()
            val r = baseRadius() * 1.3f
            if (dx * dx + dy * dy > r * r) return false
        }
        return super.onTouchEvent(event)
    }

    private fun drawRing(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        rx: Float,
        ry: Float,
        tilt: Float,
        front: Boolean,
        fade: Float,
        width: Float,
        alpha: Int
    ) {
        canvas.save()
        canvas.rotate(tilt, cx, cy)
        ringRect.set(cx - rx, cy - ry, cx + rx, cy + ry)
        ringPaint.color = currentColor

        // мягкое свечение
        ringPaint.strokeWidth = width * 3.2f
        ringPaint.alpha = (alpha * 0.40f * fade).toInt().coerceIn(0, 255)
        canvas.drawArc(ringRect, if (front) 0f else 180f, 180f, false, ringPaint)

        // сама линия
        ringPaint.strokeWidth = width
        ringPaint.alpha = (alpha * fade).toInt().coerceIn(0, 255)
        canvas.drawArc(ringRect, if (front) 0f else 180f, 180f, false, ringPaint)
        canvas.restore()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width == 0 || height == 0) return

        val cx = centerX()
        val cy = centerY()
        val fade = (1f - explosionProgress).coerceIn(0f, 1f)
        val breathe = if (mode == Mode.LISTENING) 1f else 1f + 0.03f * sin(breathPhase.toDouble()).toFloat()
        val baseR = baseRadius()
        val r = baseR * currentScale * breathe * (1f - explosionProgress * 0.5f)

        // Мягкое свечение за сферой (шейдер пересоздаём только при смене цвета)
        if (fade > 0.02f) {
            val glowSize = baseR * 2.4f
            if (glowShader == null || glowColorUsed != currentColor || glowSizeUsed != glowSize) {
                glowShader = RadialGradient(
                    cx, cy, glowSize,
                    intArrayOf(
                        ColorUtils.setAlphaComponent(currentColor, 190),
                        ColorUtils.setAlphaComponent(currentColor, 70),
                        ColorUtils.setAlphaComponent(currentColor, 0)
                    ),
                    floatArrayOf(0f, 0.55f, 1f),
                    Shader.TileMode.CLAMP
                )
                glowColorUsed = currentColor
                glowSizeUsed = glowSize
            }
            glowPaint.shader = glowShader
            glowPaint.alpha = (255 * fade).toInt().coerceIn(0, 255)
            canvas.drawCircle(cx, cy, glowSize, glowPaint)
        }

        val tilt1 = -14f + 4f * sin(ringPhase.toDouble()).toFloat()
        val tilt2 = 8f + 3f * cos(ringPhase.toDouble()).toFloat()

        // Задняя половина колец (за сферой)
        if (fade > 0.02f) {
            drawRing(canvas, cx, cy, baseR * 1.95f, baseR * 0.62f, tilt2, false, fade, 1.6f * density, 170)
            drawRing(canvas, cx, cy, baseR * 1.55f, baseR * 0.42f, tilt1, false, fade, 2.8f * density, 255)
        }

        // Частицы
        paint.color = currentColor
        for (p in particles) {
            val x0 = sin(p.phi) * cos(p.theta + rotationAngle)
            val y0 = cos(p.phi)
            val z0 = sin(p.phi) * sin(p.theta + rotationAngle)
            val depth = ((z0 + 1.2) / 2.2).coerceIn(0.0, 1.0).toFloat()

            var screenX = cx + (x0 * r).toFloat()
            var screenY = cy + (y0 * r).toFloat()

            if (explosionProgress > 0f) {
                screenX += p.explosionX * explosionProgress * width * 0.45f
                screenY += p.explosionY * explosionProgress * height * 0.45f
            }

            val dotRadius = (1.6f + depth * 3.8f) * density
            val baseAlpha = (150 + depth * 105).toInt()
            val alpha = (baseAlpha * (1f - explosionProgress)).toInt().coerceIn(0, 255)

            if (alpha > 0) {
                // ближние точки светятся ореолом
                if (depth > 0.45f) {
                    paint.alpha = (alpha * 0.40f).toInt()
                    canvas.drawCircle(screenX, screenY, dotRadius * 2.6f, paint)
                }
                paint.alpha = alpha
                canvas.drawCircle(screenX, screenY, dotRadius, paint)
                // белая сердцевина у ближних точек
                if (depth > 0.7f) {
                    paint.color = Color.WHITE
                    paint.alpha = (alpha * 0.55f).toInt()
                    canvas.drawCircle(screenX, screenY, dotRadius * 0.45f, paint)
                    paint.color = currentColor
                }
            }
        }

        // Передняя половина колец (перед сферой)
        if (fade > 0.02f) {
            drawRing(canvas, cx, cy, baseR * 1.95f, baseR * 0.62f, tilt2, true, fade, 1.6f * density, 170)
            drawRing(canvas, cx, cy, baseR * 1.55f, baseR * 0.42f, tilt1, true, fade, 2.8f * density, 255)
        }
    }
}

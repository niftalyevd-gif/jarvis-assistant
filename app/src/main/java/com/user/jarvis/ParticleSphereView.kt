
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

class ParticleSphereView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    enum class Mode {
        IDLE, BACKGROUND, LISTENING, THINKING, SPEAKING, ERROR
    }

    private data class Particle(
        val theta: Double,
        val phi: Double,
        var explosionX: Float = 0f,
        var explosionY: Float = 0f,
        var explosionSpeed: Float = 0f
    )

    private data class Ring(
        val radiusX: Float,
        val radiusY: Float,
        val tilt: Float,
        val speed: Float,
        val direction: Float,
        val lineWidth: Float,
        val alpha: Int,
        val phaseOffset: Float
    )

    private val density = resources.displayMetrics.density
    private val centerYFraction = 0.34f
    private val particleCount = 380
    private val particles = ArrayList<Particle>(particleCount)

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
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
    private var glowCenterX = -1f
    private var glowCenterY = -1f

    /*
     * Четыре кольца.
     * У каждого собственная скорость, направление и наклон.
     * Некоторые вращаются в противоположную сторону.
     */
    private val rings = listOf(
        Ring(2.05f, 0.68f, -19f, 0.42f, 1f, 1.35f, 150, 0f),
        Ring(1.78f, 0.53f, 24f, 0.29f, -1f, 1.8f, 190, 1.4f),
        Ring(1.53f, 0.43f, -9f, 0.58f, -1f, 2.1f, 220, 2.7f),
        Ring(1.28f, 0.34f, 38f, 0.21f, 1f, 2.5f, 245, 4.1f)
    )

    init {
        val goldenAngle = Math.PI * (1.0 + sqrt(5.0))

        for (i in 0 until particleCount) {
            val phi = Math.acos(
                1.0 - 2.0 * (i + 0.5) / particleCount
            )
            val theta = goldenAngle * i

            val angle = Random.nextFloat() * Math.PI.toFloat() * 2f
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
            duration = 9000L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()

            addUpdateListener {
                rotationAngle = it.animatedValue as Float

                breathPhase += 0.025f
                ringPhase += if (mode == Mode.THINKING) 0.045f else 0.012f

                when (mode) {
                    Mode.SPEAKING -> {
                        targetScale =
                            1.04f + 0.10f *
                            (0.5f + 0.5f * sin(breathPhase * 14f))
                    }

                    Mode.BACKGROUND -> {
                        targetScale = 1f +
                            (JarvisUiState.micLevelRaw / 2500f)
                                .coerceIn(0f, 1f) * 0.10f
                    }

                    Mode.LISTENING -> Unit

                    else -> targetScale = 1f
                }

                currentScale += (targetScale - currentScale) * 0.15f
                explosionProgress +=
                    (targetExplosionProgress - explosionProgress) * 0.10f

                currentColor = ColorUtils.blendARGB(
                    currentColor,
                    targetColor,
                    0.08f
                )

                invalidate()
            }

            start()
        }
    }

    private fun colorFor(m: Mode): Int = when (m) {
        Mode.IDLE, Mode.SPEAKING -> accent

        Mode.LISTENING -> ColorUtils.blendARGB(
            accent,
            Color.WHITE,
            0.25f
        )

        Mode.BACKGROUND -> ColorUtils.blendARGB(
            accent,
            Color.parseColor("#05080F"),
            0.45f
        )

        Mode.THINKING -> Color.parseColor("#FFB300")
        Mode.ERROR -> Color.parseColor("#FF5252")
    }

    fun setAccent(color: Int) {
        accent = color
        targetColor = colorFor(mode)
        glowShader = null
        invalidate()
    }

    fun setMode(newMode: Mode) {
        if (newMode == mode) return

        mode = newMode
        targetColor = colorFor(newMode)
        invalidate()
    }

    fun pulse(level: Float) {
        if (mode != Mode.LISTENING) return

        val clamped = level.coerceIn(0f, 1f)
        targetScale = 1f + clamped * 0.35f
    }

    // Совместимость со старым кодом.
    fun setListening(listening: Boolean) {
        setMode(if (listening) Mode.LISTENING else Mode.IDLE)

        if (!listening) {
            targetScale = 1f
        }
    }

    // Разлёт частиц при открытии клавиатуры.
    fun setExploded(exploded: Boolean) {
        targetExplosionProgress = if (exploded) 1.5f else 0f
    }

    private fun centerX(): Float = width / 2f

    private fun centerY(): Float = height * centerYFraction

    private fun baseRadius(): Float =
        min(width * 0.27f, 125f * density)

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            if (explosionProgress > 0.25f) return false

            val dx = event.x - centerX()
            val dy = event.y - centerY()
            val radius = baseRadius() * 1.3f

            if (dx * dx + dy * dy > radius * radius) {
                return false
            }
        }

        return super.onTouchEvent(event)
    }

    private fun drawRing(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        radiusX: Float,
        radiusY: Float,
        tilt: Float,
        rotation: Float,
        front: Boolean,
        fade: Float,
        lineWidth: Float,
        alpha: Int
    ) {
        canvas.save()

        // Поворот кольца вокруг центра.
        canvas.rotate(rotation, cx, cy)

        // Наклон плоскости кольца.
        canvas.rotate(tilt, cx, cy)

        ringRect.set(
            cx - radiusX,
            cy - radiusY,
            cx + radiusX,
            cy + radiusY
        )

        ringPaint.color = currentColor

        val startAngle = if (front) 0f else 180f

        // Широкое внешнее свечение.
        ringPaint.strokeWidth = lineWidth * 5.0f
        ringPaint.alpha = (
            alpha * 0.13f * fade
        ).toInt().coerceIn(0, 255)

        canvas.drawArc(
            ringRect,
            startAngle,
            180f,
            false,
            ringPaint
        )

        // Средний светящийся слой.
        ringPaint.strokeWidth = lineWidth * 2.2f
        ringPaint.alpha = (
            alpha * 0.30f * fade
        ).toInt().coerceIn(0, 255)

        canvas.drawArc(
            ringRect,
            startAngle,
            180f,
            false,
            ringPaint
        )

        // Чёткая центральная линия.
        ringPaint.strokeWidth = lineWidth
        ringPaint.alpha = (
            alpha * fade
        ).toInt().coerceIn(0, 255)

        canvas.drawArc(
            ringRect,
            startAngle,
            180f,
            false,
            ringPaint
        )

        canvas.restore()
    }

    private fun drawAllRings(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        baseR: Float,
        fade: Float,
        front: Boolean
    ) {
        rings.forEach { ring ->
            val rotation =
                ringPhase * ring.speed * ring.direction +
                ring.phaseOffset

            val radiusX = baseR * ring.radiusX
            val radiusY = baseR * ring.radiusY

            drawRing(
                canvas = canvas,
                cx = cx,
                cy = cy,
                radiusX = radiusX,
                radiusY = radiusY,
                tilt = ring.tilt,
                rotation = rotation,
                front = front,
                fade = fade,
                lineWidth = ring.lineWidth * density,
                alpha = ring.alpha
            )
        }
    }

    private fun drawSphereGlow(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        baseR: Float,
        fade: Float
    ) {
        if (fade <= 0.02f) return

        val glowSize = baseR * 2.35f

        if (
            glowShader == null ||
            glowColorUsed != currentColor ||
            glowSizeUsed != glowSize ||
            glowCenterX != cx ||
            glowCenterY != cy
        ) {
            glowShader = RadialGradient(
                cx,
                cy,
                glowSize,
                intArrayOf(
                    ColorUtils.setAlphaComponent(currentColor, 115),
                    ColorUtils.setAlphaComponent(currentColor, 48),
                    ColorUtils.setAlphaComponent(currentColor, 0)
                ),
                floatArrayOf(0f, 0.48f, 1f),
                Shader.TileMode.CLAMP
            )

            glowColorUsed = currentColor
            glowSizeUsed = glowSize
            glowCenterX = cx
            glowCenterY = cy
        }

        glowPaint.shader = glowShader
        glowPaint.alpha = (255 * fade).toInt().coerceIn(0, 255)

        canvas.drawCircle(
            cx,
            cy,
            glowSize,
            glowPaint
        )
    }

    private fun drawParticles(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        radius: Float,
        fade: Float
    ) {
        paint.color = currentColor

        for (particle in particles) {
            val angle = particle.theta + rotationAngle

            val x0 = sin(particle.phi) * cos(angle)
            val y0 = cos(particle.phi)
            val z0 = sin(particle.phi) * sin(angle)

            val depth = (
                (z0 + 1.2) / 2.2
            ).coerceIn(0.0, 1.0).toFloat()

            var screenX = cx + (x0 * radius).toFloat()
            var screenY = cy + (y0 * radius).toFloat()

            if (explosionProgress > 0f) {
                screenX +=
                    particle.explosionX *
                    explosionProgress *
                    width * 0.45f

                screenY +=
                    particle.explosionY *
                    explosionProgress *
                    height * 0.45f
            }

            val dotRadius =
                (1.45f + depth * 3.8f) * density

            val baseAlpha = (85 + depth * 170).toInt()

            val alpha = (
                baseAlpha *
                (1f - explosionProgress.coerceIn(0f, 1f))
            ).toInt().coerceIn(0, 255)

            if (alpha <= 0) continue

            // Дополнительный ореол у ближних частиц.
            if (depth > 0.68f) {
                paint.alpha = (alpha * 0.18f).toInt()

                canvas.drawCircle(
                    screenX,
                    screenY,
                    dotRadius * 3.0f,
                    paint
                )

                paint.alpha = (alpha * 0.35f).toInt()

                canvas.drawCircle(
                    screenX,
                    screenY,
                    dotRadius * 1.7f,
                    paint
                )
            }

            paint.alpha = alpha

            canvas.drawCircle(
                screenX,
                screenY,
                dotRadius,
                paint
            )
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        if (width == 0 || height == 0) return

        val cx = centerX()
        val cy = centerY()

        val fade = (1f - explosionProgress).coerceIn(0f, 1f)

        val breathe = if (mode == Mode.LISTENING) {
            1f
        } else {
            1f + 0.03f * sin(breathPhase.toDouble()).toFloat()
        }

        val baseR = baseRadius()

        val radius =
            baseR *
            currentScale *
            breathe *
            (1f - explosionProgress * 0.5f)

        drawSphereGlow(
            canvas,
            cx,
            cy,
            baseR,
            fade
        )

        // Задние части всех четырёх колец.
        if (fade > 0.02f) {
            drawAllRings(
                canvas,
                cx,
                cy,
                baseR,
                fade,
                false
            )
        }

        drawParticles(
            canvas,
            cx,
            cy,
            radius,
            fade
        )

        // Передние части всех четырёх колец.
        if (fade > 0.02f) {
            drawAllRings(
                canvas,
                cx,
                cy,
                baseR,
                fade,
                true
            )
        }
    }
}

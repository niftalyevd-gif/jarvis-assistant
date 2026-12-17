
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

    // Четыре кольца. У каждого своя скорость и направление вращения.
    private val rings = listOf(
        Ring(
            radiusX = 1.95f,
            radiusY = 0.62f,
            tilt = -14f,
            speed = 0.75f,
            direction = 1f,
            lineWidth = 1.5f,
            alpha = 190,
            phaseOffset = 0f
        ),
        Ring(
            radiusX = 1.75f,
            radiusY = 0.55f,
            tilt = 28f,
            speed = 0.48f,
            direction = -1f,
            lineWidth = 1.8f,
            alpha = 220,
            phaseOffset = 1.2f
        ),
        Ring(
            radiusX = 1.55f,
            radiusY = 0.42f,
            tilt = 8f,
            speed = 1.05f,
            direction = -1f,
            lineWidth = 2.1f,
            alpha = 235,
            phaseOffset = 2.4f
        ),
        Ring(
            radiusX = 1.32f,
            radiusY = 0.34f,
            tilt = -35f,
            speed = 0.32f,
            direction = 1f,
            lineWidth = 2.4f,
            alpha = 255,
            phaseOffset = 3.7f
        )
    )

    init {
        val goldenAngle = Math.PI * (1.0 + sqrt(5.0))

        for (i in 0 until particleCount) {
            val phi = Math.acos(
                1.0 - 2.0 * (i + 0.5) / particleCount
            )

            val theta = goldenAngle * i

            val angle = Random.nextFloat() *
                Math.PI.toFloat() * 2f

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

        ValueAnimator.ofFloat(
            0f,
            (Math.PI * 2).toFloat()
        ).apply {
            duration = 9000L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()

            addUpdateListener {
                rotationAngle = it.animatedValue as Float

                breathPhase += 0.01f

                ringPhase += if (mode == Mode.THINKING) {
                    0.045f
                } else {
                    0.012f
                }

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

                currentScale +=
                    (targetScale - currentScale) * 0.15f

                explosionProgress +=
                    (targetExplosionProgress - explosionProgress) * 0.1f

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
        setMode(
            if (listening) Mode.LISTENING else Mode.IDLE
        )

        if (!listening) {
            targetScale = 1f
        }
    }

    // Взрыв при открытой клавиатуре.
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
            val r = baseRadius() * 1.3f

            if (dx * dx + dy * dy > r * r) {
                return false
            }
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
        rotationDegrees: Float,
        front: Boolean,
        fade: Float,
        lineWidth: Float,
        alpha: Int
    ) {
        canvas.save()

        // Вращение кольца вокруг центра сферы.
        canvas.rotate(rotationDegrees, cx, cy)

        // Наклон самого кольца.
        canvas.rotate(tilt, cx, cy)

        ringRect.set(
            cx - rx,
            cy - ry,
            cx + rx,
            cy + ry
        )

        ringPaint.color = currentColor

        val startAngle = if (front) 0f else 180f

        // Широкое внешнее свечение.
        ringPaint.strokeWidth = lineWidth * 5f
        ringPaint.alpha = (
            alpha * 0.18f * fade
        ).toInt().coerceIn(0, 255)

        canvas.drawArc(
            ringRect,
            startAngle,
            180f,
            false,
            ringPaint
        )

        // Среднее свечение.
        ringPaint.strokeWidth = lineWidth * 2.4f
        ringPaint.alpha = (
            alpha * 0.45f * fade
        ).toInt().coerceIn(0, 255)

        canvas.drawArc(
            ringRect,
            startAngle,
            180f,
            false,
            ringPaint
        )

        // Яркая основная линия.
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
        for (ring in rings) {
            val angleRadians =
                ringPhase * ring.speed * ring.direction +
                ring.phaseOffset

            // Canvas.rotate использует градусы, не радианы.
            val angleDegrees = Math.toDegrees(
                angleRadians.toDouble()
            ).toFloat()

            drawRing(
                canvas = canvas,
                cx = cx,
                cy = cy,
                rx = baseR * ring.radiusX,
                ry = baseR * ring.radiusY,
                tilt = ring.tilt,
                rotationDegrees = angleDegrees,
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

        val glowSize = baseR * 2.65f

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
                    ColorUtils.setAlphaComponent(currentColor, 190),
                    ColorUtils.setAlphaComponent(currentColor, 110),
                    ColorUtils.setAlphaComponent(currentColor, 38),
                    ColorUtils.setAlphaComponent(currentColor, 0)
                ),
                floatArrayOf(
                    0f,
                    0.38f,
                    0.72f,
                    1f
                ),
                Shader.TileMode.CLAMP
            )

            glowColorUsed = currentColor
            glowSizeUsed = glowSize
            glowCenterX = cx
            glowCenterY = cy
        }

        glowPaint.shader = glowShader
        glowPaint.alpha = (
            255 * fade
        ).toInt().coerceIn(0, 255)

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

        for (p in particles) {
            val angle = p.theta + rotationAngle

            val x0 = sin(p.phi) * cos(angle)
            val y0 = cos(p.phi)
            val z0 = sin(p.phi) * sin(angle)

            val depth = (
                (z0 + 1.2) / 2.2
            ).coerceIn(0.0, 1.0).toFloat()

            var screenX = cx + (x0 * radius).toFloat()
            var screenY = cy + (y0 * radius).toFloat()

            if (explosionProgress > 0f) {
                screenX +=
                    p.explosionX *
                    explosionProgress *
                    width * 0.45f

                screenY +=
                    p.explosionY *
                    explosionProgress *
                    height * 0.45f
            }

            val dotRadius =
                (1.8f + depth * 4.2f) * density

            val baseAlpha = (85 + depth * 170).toInt()

            val alpha = (
                baseAlpha * fade
            ).toInt().coerceIn(0, 255)

            if (alpha <= 0) continue

            // Усиленное свечение ближних частиц.
            if (depth > 0.68f) {
                paint.alpha = (alpha * 0.35f).toInt()

                canvas.drawCircle(
                    screenX,
                    screenY,
                    dotRadius * 3.5f,
                    paint
                )

                paint.alpha = (alpha * 0.65f).toInt()

                canvas.drawCircle(
                    screenX,
                    screenY,
                    dotRadius * 1.8f,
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

        val fade = (
            1f - explosionProgress
        ).coerceIn(0f, 1f)

        val breathe = if (mode == Mode.LISTENING) {
            1f
        } else {
            1f + 0.03f *
                sin(breathPhase.toDouble()).toFloat()
        }

        val baseR = baseRadius()

        val r =
            baseR *
            currentScale *
            breathe *
            (1f - explosionProgress * 0.5f)

        // Яркий ореол за сферой.
        drawSphereGlow(
            canvas,
            cx,
            cy,
            baseR,
            fade
        )

        // Задние половины всех четырёх колец.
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

        // Частицы сферы.
        drawParticles(
            canvas,
            cx,
            cy,
            r,
            fade
        )

        // Передние половины всех четырёх колец.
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

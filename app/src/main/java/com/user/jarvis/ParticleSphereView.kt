package com.user.jarvis

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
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
 * Сфера из чётких частиц и двух колец, которые медленно кружат вокруг неё.
 * View занимает весь экран (лежит под остальными элементами), поэтому частицы при «взрыве»
 * летают по всему экрану. Нажатие срабатывает только на самой сфере.
 *
 * Режимы: IDLE, BACKGROUND, LISTENING (самая яркая), THINKING (жёлтая, кольца быстрее),
 * SPEAKING (пульсирует), ERROR (красная).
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

    private class RingSpec(
        val k: Float,        // радиус кольца относительно радиуса сферы
        val tiltX: Float,    // наклон кольца
        val tiltZ: Float,
        val speed: Float,    // скорость кружения (знак = направление)
        val widthDp: Float,
        val phase: Float
    ) {
        val xs = FloatArray(RING_SEGMENTS + 1)
        val ys = FloatArray(RING_SEGMENTS + 1)
        val zs = FloatArray(RING_SEGMENTS + 1)
    }

    private val density = resources.displayMetrics.density

    // Где стоит центр сферы по высоте экрана (0.34 = на треть сверху)
    private val centerYFraction = 0.34f

    private val particleCount = 300
    private val particles = ArrayList<Particle>(particleCount)

    private val rings = arrayOf(
        RingSpec(k = 1.38f, tiltX = 0.45f, tiltZ = -0.25f, speed = 1.0f, widthDp = 2.4f, phase = 0f),
        RingSpec(k = 1.68f, tiltX = -0.35f, tiltZ = 0.30f, speed = -0.7f, widthDp = 1.5f, phase = 1.7f)
    )

    // Лёгкий наклон взгляда сверху, чтобы кольца читались как эллипсы
    private val viewTilt = 0.38f
    private val cosVT = cos(viewTilt.toDouble()).toFloat()
    private val sinVT = sin(viewTilt.toDouble()).toFloat()

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private var accent = Color.parseColor("#00E5FF")
    private var mode = Mode.IDLE
    private var currentColor = vivid(accent, 0.54f)
    private var targetColor = currentColor

    private var rotationAngle = 0f
    private var currentScale = 1f
    private var targetScale = 1f
    private var breathPhase = 0f
    private var ringAngle = 0f

    private var explosionProgress = 0f
    private var targetExplosionProgress = 0f

    // Вспышка результата команды: зелёная с галочкой или красная с крестиком
    private var flashStart = 0L
    private var flashOk = true
    private val flashDuration = 1100L
    private var drawColor = currentColor

    /** Показывает итог команды: true — галочка, false — крестик. */
    fun flash(ok: Boolean) {
        flashStart = System.currentTimeMillis()
        flashOk = ok
        currentScale += 0.16f
        invalidate()
    }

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
                // кольца кружат медленно, при «думает» быстрее
                ringAngle += if (mode == Mode.THINKING) 0.012f else 0.0027f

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

    /** Насыщенный яркий цвет: максимум яркости, насыщенность не ниже 75%, капля белого. */
    private fun vivid(color: Int, lightness: Float): Int {
        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(color, hsl)
        var h = hsl[0]
        var l = lightness      // светлота: ~0.5 = глубокий чистый цвет
        if (h in 90f..170f) {
            // зелёный в HSL кажется самым светлым, поэтому делаем его тёмным и чистым
            h = 135f
            l -= 0.24f
        } else if (h in 245f..295f) {
            // фиолетовый чуть темнее
            l -= 0.09f
        }
        hsl[0] = h
        hsl[1] = 1f            // насыщенность 100%
        hsl[2] = l.coerceIn(0.2f, 0.8f)
        return ColorUtils.HSLToColor(hsl)
    }

    private fun colorFor(m: Mode): Int = when (m) {
        Mode.IDLE -> vivid(accent, 0.54f)
        Mode.SPEAKING -> vivid(accent, 0.58f)
        Mode.LISTENING -> vivid(accent, 0.62f)
        Mode.BACKGROUND -> vivid(accent, 0.50f)
        Mode.THINKING -> Color.parseColor("#FFC107")
        Mode.ERROR -> Color.parseColor("#FF3D3D")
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

    /** Считает точки кольца в 3D: наклон, кружение вокруг вертикальной оси, взгляд сверху. */
    private fun computeRing(r: RingSpec, radius: Float) {
        val ct = cos(r.tiltX.toDouble()).toFloat()
        val st = sin(r.tiltX.toDouble()).toFloat()
        val cz = cos(r.tiltZ.toDouble()).toFloat()
        val sz = sin(r.tiltZ.toDouble()).toFloat()
        val ang = ringAngle * r.speed + r.phase
        val ca = cos(ang.toDouble()).toFloat()
        val sa = sin(ang.toDouble()).toFloat()
        val rr = r.k * radius

        for (i in 0..RING_SEGMENTS) {
            val a = i.toFloat() / RING_SEGMENTS * (Math.PI * 2).toFloat()
            var x = cos(a.toDouble()).toFloat() * rr
            var y = 0f
            var z = sin(a.toDouble()).toFloat() * rr

            // наклон вокруг X
            val y1 = y * ct - z * st
            val z1 = y * st + z * ct
            y = y1; z = z1
            // наклон вокруг Z
            val x2 = x * cz - y * sz
            val y2 = x * sz + y * cz
            x = x2; y = y2
            // кружение вокруг Y
            val x3 = x * ca + z * sa
            val z3 = -x * sa + z * ca
            x = x3; z = z3
            // взгляд сверху
            val yv = y * cosVT - z * sinVT
            val zv = y * sinVT + z * cosVT

            r.xs[i] = x
            r.ys[i] = yv
            r.zs[i] = zv
        }
    }

    private fun drawRingHalf(
        canvas: Canvas,
        r: RingSpec,
        cx: Float,
        cy: Float,
        radius: Float,
        front: Boolean,
        fade: Float
    ) {
        val w = r.widthDp * density
        for (i in 0 until RING_SEGMENTS) {
            val zMid = (r.zs[i] + r.zs[i + 1]) / 2f
            if ((zMid >= 0f) != front) continue

            val d = ((zMid / radius + 1.2f) / 2.4f).coerceIn(0f, 1f)
            val al = (0.25f + d * 0.75f) * fade

            val x1 = cx + r.xs[i]
            val y1 = cy + r.ys[i]
            val x2 = cx + r.xs[i + 1]
            val y2 = cy + r.ys[i + 1]

            // мягкое свечение
            ringPaint.color = drawColor
            ringPaint.strokeWidth = w * 3f
            ringPaint.alpha = (255 * al * 0.20f).toInt().coerceIn(0, 255)
            canvas.drawLine(x1, y1, x2, y2, ringPaint)

            // сама линия
            ringPaint.strokeWidth = w
            ringPaint.alpha = (255 * al).toInt().coerceIn(0, 255)
            canvas.drawLine(x1, y1, x2, y2, ringPaint)
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width == 0 || height == 0) return

        // Цвет с учётом вспышки результата
        val flashT = (System.currentTimeMillis() - flashStart).toFloat() / flashDuration
        val flashAlpha = if (flashT in 0f..1f) 1f - flashT else 0f
        drawColor = if (flashAlpha > 0f) {
            val fc = if (flashOk) Color.parseColor("#00E676") else Color.parseColor("#FF3D3D")
            ColorUtils.blendARGB(currentColor, fc, 0.85f * flashAlpha)
        } else {
            currentColor
        }

        val cx = centerX()
        val cy = centerY()
        val fade = (1f - explosionProgress).coerceIn(0f, 1f)
        val breathe = if (mode == Mode.LISTENING) 1f else 1f + 0.03f * sin(breathPhase.toDouble()).toFloat()
        val baseR = baseRadius()
        val r = baseR * currentScale * breathe * (1f - explosionProgress * 0.5f)

        // Лёгкая дымка за сферой (шейдер пересоздаём только при смене цвета)
        if (fade > 0.02f) {
            val glowSize = baseR * 2.3f
            if (glowShader == null || glowColorUsed != drawColor || glowSizeUsed != glowSize) {
                glowShader = RadialGradient(
                    cx, cy, glowSize,
                    intArrayOf(
                        ColorUtils.setAlphaComponent(drawColor, 70),
                        ColorUtils.setAlphaComponent(drawColor, 24),
                        ColorUtils.setAlphaComponent(drawColor, 0)
                    ),
                    floatArrayOf(0f, 0.55f, 1f),
                    Shader.TileMode.CLAMP
                )
                glowColorUsed = drawColor
                glowSizeUsed = glowSize
            }
            glowPaint.shader = glowShader
            glowPaint.alpha = (255 * fade).toInt().coerceIn(0, 255)
            canvas.drawCircle(cx, cy, glowSize, glowPaint)
        }

        if (fade > 0.02f) {
            for (ring in rings) computeRing(ring, r)
            // Задние половины колец (за сферой)
            for (ring in rings) drawRingHalf(canvas, ring, cx, cy, r, false, fade)
        }

        // Частицы
        for (p in particles) {
            val x0 = sin(p.phi) * cos(p.theta + rotationAngle)
            val y0 = cos(p.phi)
            val z0 = sin(p.phi) * sin(p.theta + rotationAngle)

            // тот же наклон взгляда, что и у колец
            val yv = y0 * cosVT - z0 * sinVT
            val zv = y0 * sinVT + z0 * cosVT
            val depth = ((zv + 1.2) / 2.4).coerceIn(0.0, 1.0).toFloat()

            var screenX = cx + (x0 * r).toFloat()
            var screenY = cy + (yv * r).toFloat()

            if (explosionProgress > 0f) {
                screenX += p.explosionX * explosionProgress * width * 0.45f
                screenY += p.explosionY * explosionProgress * height * 0.45f
            }

            val dotRadius = (0.9f + depth * 2.5f) * density
            val baseAlpha = 255f * (0.18f + depth * 0.82f)
            val alpha = (baseAlpha * (1f - explosionProgress)).toInt().coerceIn(0, 255)

            if (alpha > 0) {
                paint.color = drawColor
                // у ближних точек небольшой ореол
                if (depth > 0.78f) {
                    paint.alpha = (alpha * 0.10f).toInt()
                    canvas.drawCircle(screenX, screenY, dotRadius * 1.7f, paint)
                }
                paint.alpha = alpha
                canvas.drawCircle(screenX, screenY, dotRadius, paint)
                // светлая сердцевина у самых ближних
                if (depth > 0.88f) {
                    paint.color = Color.WHITE
                    paint.alpha = (alpha * 0.5f).toInt()
                    canvas.drawCircle(screenX, screenY, dotRadius * 0.4f, paint)
                }
            }
        }

        // Передние половины колец (перед сферой)
        if (fade > 0.02f) {
            for (ring in rings) drawRingHalf(canvas, ring, cx, cy, r, true, fade)
        }

        // Значок результата: галочка или крестик, плавно гаснет
        if (flashAlpha > 0f && fade > 0.5f) {
            ringPaint.color = Color.WHITE
            ringPaint.alpha = (255 * min(1f, flashAlpha * 1.6f)).toInt()
            ringPaint.strokeWidth = 6f * density
            val q = r * 0.42f
            if (flashOk) {
                canvas.drawLine(cx - q * 0.7f, cy + q * 0.05f, cx - q * 0.15f, cy + q * 0.6f, ringPaint)
                canvas.drawLine(cx - q * 0.15f, cy + q * 0.6f, cx + q * 0.8f, cy - q * 0.55f, ringPaint)
            } else {
                canvas.drawLine(cx - q * 0.55f, cy - q * 0.55f, cx + q * 0.55f, cy + q * 0.55f, ringPaint)
                canvas.drawLine(cx + q * 0.55f, cy - q * 0.55f, cx - q * 0.55f, cy + q * 0.55f, ringPaint)
            }
        }
    }

    companion object {
        private const val RING_SEGMENTS = 140
    }
}

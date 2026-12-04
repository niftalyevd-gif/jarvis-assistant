package com.user.jarvis

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Сфера из частиц. View занимает весь экран (лежит под остальными элементами),
 * поэтому частицы при «взрыве» и сборке летают по всему экрану, без рамки.
 * Нажатие срабатывает только на самой сфере, а не на всём экране.
 */
class ParticleSphereView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private data class Particle(
        val theta: Double,
        val phi: Double,
        // Вектор разлета
        var explosionX: Float = 0f,
        var explosionY: Float = 0f,
        var explosionSpeed: Float = 0f
    )

    companion object {
        // Размер сферы и положение её центра от верхнего края экрана (в dp).
        // Хочешь сферу ниже или выше, меняй SPHERE_CENTER_Y_DP.
        private const val SPHERE_SIZE_DP = 260f
        private const val SPHERE_CENTER_Y_DP = 186f
    }

    private val particleCount = 350
    private val particles = ArrayList<Particle>(particleCount)

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00E5FF")
        style = Paint.Style.FILL
    }

    private var rotationAngle = 0f
    private var currentScale = 1f
    private var targetScale = 1f
    private var isListening = false
    private var breathPhase = 0f

    // Управление взрывом (0.0 - шар собран, 1.0 - полностью разлетелся)
    private var explosionProgress = 0f
    private var targetExplosionProgress = 0f

    private val density = resources.displayMetrics.density

    init {
        val goldenAngle = Math.PI * (1.0 + sqrt(5.0))
        for (i in 0 until particleCount) {
            val phi = Math.acos(1.0 - 2.0 * (i + 0.5) / particleCount)
            val theta = goldenAngle * i

            // Задаем случайный вектор разлета для каждой точки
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
                currentScale += (targetScale - currentScale) * 0.15f
                explosionProgress += (targetExplosionProgress - explosionProgress) * 0.1f // Плавный взрыв/сбор
                invalidate()
            }
            start()
        }
    }

    fun pulse(level: Float) {
        val clamped = level.coerceIn(0f, 1f)
        targetScale = 1f + clamped * 0.35f
    }

    fun setListening(listening: Boolean) {
        isListening = listening
        if (!listening) targetScale = 1f
    }

    // Вызываем из MainActivity, чтобы запустить взрыв
    fun setExploded(exploded: Boolean) {
        targetExplosionProgress = if (exploded) 1.5f else 0f // 1.5f чтобы точки точно улетели за экран
    }

    private fun centerX(): Float = width / 2f

    private fun centerY(): Float = SPHERE_CENTER_Y_DP * density

    private fun baseRadius(): Float = SPHERE_SIZE_DP * density * 0.38f

    // Нажатие принимаем только на самой сфере (и не во время взрыва)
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

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = centerX()
        val cy = centerY()
        val breathe = if (isListening) 1f else 1f + 0.03f * sin(breathPhase.toDouble()).toFloat()

        // Если идет взрыв, сфера уменьшается, а точки разлетаются
        val currentSphereRadius = baseRadius() * currentScale * breathe * (1f - explosionProgress * 0.5f)

        for (p in particles) {
            // Базовая позиция на сфере
            val x0 = sin(p.phi) * cos(p.theta + rotationAngle)
            val y0 = cos(p.phi)
            val z0 = sin(p.phi) * sin(p.theta + rotationAngle)
            val depth = ((z0 + 1.2) / 2.2).coerceIn(0.0, 1.0).toFloat()

            // Позиция внутри сферы
            var screenX = cx + (x0 * currentSphereRadius).toFloat()
            var screenY = cy + (y0 * currentSphereRadius).toFloat()

            // Добавляем смещение разлета (по всему экрану)
            if (explosionProgress > 0f) {
                val ex = p.explosionX * explosionProgress * width * 0.45f
                val ey = p.explosionY * explosionProgress * height * 0.45f
                screenX += ex
                screenY += ey
            }

            val dotRadius = (1.3f + depth * 3.2f) * density

            // Альфа-канал: при взрыве точки бледнеют и исчезают
            val baseAlpha = (70 + depth * 180).toInt()
            val alpha = (baseAlpha * (1f - explosionProgress)).toInt().coerceIn(0, 255)

            if (alpha > 0) {
                paint.alpha = alpha
                canvas.drawCircle(screenX, screenY, dotRadius, paint)
            }
        }
    }
}

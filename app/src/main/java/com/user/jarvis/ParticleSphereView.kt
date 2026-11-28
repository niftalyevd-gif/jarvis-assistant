package com.user.jarvis

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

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

    init {
        val goldenAngle = Math.PI * (1.0 + sqrt(5.0))
        for (i in 0 until particleCount) {
            val phi = Math.acos(1.0 - 2.0 * (i + 0.5) / particleCount)
            val theta = goldenAngle * i
            
            // Задаем случайный вектор разлета для каждой точки
            val angle = Random.nextFloat() * Math.PI.toFloat() * 2
            val speed = Random.nextFloat() * 3f + 1f
            
            particles.add(Particle(
                theta = theta, 
                phi = phi,
                explosionX = cos(angle.toDouble()).toFloat() * speed,
                explosionY = sin(angle.toDouble()).toFloat() * speed,
                explosionSpeed = speed
            ))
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

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val breathe = if (isListening) 1f else 1f + 0.03f * sin(breathPhase.toDouble()).toFloat()
        
        // Если идет взрыв, сфера уменьшается, а точки разлетаются
        val currentSphereRadius = minOf(width, height) * 0.38f * currentScale * breathe * (1f - explosionProgress * 0.5f)

        for (p in particles) {
            // Базовая позиция на сфере
            val x0 = sin(p.phi) * cos(p.theta + rotationAngle)
            val y0 = cos(p.phi)
            val z0 = sin(p.phi) * sin(p.theta + rotationAngle)
            val depth = ((z0 + 1.2) / 2.2).coerceIn(0.0, 1.0).toFloat()
            
            // Позиция внутри сферы
            var screenX = cx + (x0 * currentSphereRadius).toFloat()
            var screenY = cy + (y0 * currentSphereRadius).toFloat()

            // Добавляем смещение разлета
            if (explosionProgress > 0f) {
                // Чем больше прогресс, тем дальше улетают точки
                val ex = p.explosionX * explosionProgress * width * 0.6f
                val ey = p.explosionY * explosionProgress * height * 0.6f
                screenX += ex
                screenY += ey
            }

            val dotRadius = (1.3f + depth * 3.2f) * resources.displayMetrics.density
            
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

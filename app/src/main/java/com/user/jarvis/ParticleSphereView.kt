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

class ParticleSphereView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private data class Particle(val theta: Double, val phi: Double)

    private val particleCount = 420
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
    private var compact = false

    init {
        val goldenAngle = Math.PI * (1.0 + sqrt(5.0))
        for (i in 0 until particleCount) {
            val phi = Math.acos(1.0 - 2.0 * (i + 0.5) / particleCount)
            val theta = goldenAngle * i
            particles.add(Particle(theta, phi))
        }

        ValueAnimator.ofFloat(0f, (Math.PI * 2).toFloat()).apply {
            duration = 9000
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                rotationAngle = it.animatedValue as Float
                breathPhase += 0.01f
                currentScale += (targetScale - currentScale) * 0.15f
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

    fun setCompact(value: Boolean) {
        compact = value
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val breathe = if (isListening) 1f else 1f + 0.03f * sin(breathPhase.toDouble()).toFloat()
        val compactFactor = if (compact) 0.48f else 1f
        val baseRadius = minOf(width, height) * 0.38f * currentScale * breathe * compactFactor

        for (p in particles) {
            val x0 = sin(p.phi) * cos(p.theta + rotationAngle)
            val y0 = cos(p.phi)
            val z0 = sin(p.phi) * sin(p.theta + rotationAngle)
            val depth = ((z0 + 1.2) / 2.2).coerceIn(0.0, 1.0).toFloat()
            val screenX = cx + (x0 * baseRadius).toFloat()
            val screenY = cy + (y0 * baseRadius).toFloat()
            val dotRadius = (1.3f + depth * 3.2f) * resources.displayMetrics.density
            val alpha = (70 + depth * 180).toInt().coerceIn(0, 255)
            paint.alpha = alpha
            canvas.drawCircle(screenX, screenY, dotRadius, paint)
        }
    }
}

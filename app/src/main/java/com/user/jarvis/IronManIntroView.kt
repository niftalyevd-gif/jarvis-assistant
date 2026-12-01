package com.user.jarvis

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.view.View
import android.view.animation.DecelerateInterpolator
import kotlin.math.*
import kotlin.random.Random
import kotlin.math.pow
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.cos
import kotlin.math.abs

/**
 * Кинематографичная 3D-интро-заставка J.A.R.V.I.S. / Iron Man.
 *
 * Шлем рисуется как настоящая 3D-модель (список граней), вращается по Y и X,
 * освещается по нормалям (ламберт + блик Блинна-Фонга), дополняется
 * rim-light, bloom, частицами, HUD и пост-эффектами (vignette, grain, хром. аберрация).
 *
 * Для ещё большего реализма в проде стоит заменить Canvas на:
 *   - OpenGL ES 2.0 + glsl-шейдеры, или
 *   - Filament / SceneView (PBR, HDR, SSAO, bloom из коробки).
 */
class IronManIntroView(
    context: Context,
    private val onFinished: (() -> Unit)? = null
) : View(context) {

    // ---------- Палитра (PBR-подобная, sRGB) ----------
    private val colRedBase     = Color.rgb(122, 16, 22)
    private val colRedLit      = Color.rgb(214, 62, 58)
    private val colRedRim      = Color.rgb(255, 120, 90)
    private val colGoldBase    = Color.rgb(120, 78, 18)
    private val colGoldLit     = Color.rgb(255, 205, 96)
    private val colGoldRim     = Color.rgb(255, 240, 180)
    private val colEyeGlow     = Color.rgb(120, 240, 255)
    private val colEyeCore     = Color.WHITE
    private val colCyan        = Color.rgb(0, 229, 255)
    private val colBgDeep      = Color.rgb(2, 4, 10)
    private val colBgMid       = Color.rgb(6, 12, 26)

    // ---------- Состояние анимации ----------
    private var progress = 0f
    private var animator: ValueAnimator? = null

    // ---------- Кисти ----------
    private val paintFill   = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val paintStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val paintText   = Paint(Paint.ANTI_ALIAS_FLAG)
    private val paintGlow   = Paint(Paint.ANTI_ALIAS_FLAG)

    // ---------- 3D-модель шлема ----------
    // Вершины в локальной системе координат (единица ≈ пиксель до масштабирования).
    // Простая низкополигональная стилизованная голова: 10 ключевых точек + грани.
    private val vertices: Array<Vec3> = arrayOf(
        Vec3(  0f, -190f,  10f), // 0 top
        Vec3(-95f, -150f,   0f), // 1 top-left
        Vec3( 95f, -150f,   0f), // 2 top-right
        Vec3(-135f,-90f,  -10f), // 3 temple L
        Vec3( 135f,-90f,  -10f), // 4 temple R
        Vec3(-115f, 20f,   15f), // 5 cheek L
        Vec3( 115f, 20f,   15f), // 6 cheek R
        Vec3(-80f,  120f,  25f), // 7 jaw L
        Vec3( 80f,  120f,  25f), // 8 jaw R
        Vec3(  0f,  175f,  45f), // 9 chin
        Vec3(  0f, -110f,  80f), // 10 face center (выпуклость)
        Vec3(-55f, -30f,   85f), // 11 eye L
        Vec3( 55f, -30f,   85f), // 12 eye R
        Vec3(  0f,   40f,   90f), // 13 nose/реактор центр
        Vec3(  0f,  100f,   70f)  // 14 mouth
    )

    // Грани: индексы вершин + цвет-категория (0 = красный, 1 = золото, 2 = тёмный металл)
    private data class Face(val a: Int, val b: Int, val c: Int, val mat: Int)
    private val faces: List<Face> = listOf(
        // Верх черепа (красный)
        Face(0, 1, 10, 0), Face(0, 10, 2, 0),
        Face(1, 3, 11, 0), Face(3, 5, 11, 0), Face(5, 13, 11, 0),
        Face(2, 12, 4, 0), Face(4, 12, 6, 0), Face(6, 12, 13, 0),
        // Лицо (золото)
        Face(10, 11, 13, 1), Face(10, 13, 12, 1),
        Face(11, 5, 13, 1), Face(12, 13, 6, 1),
        Face(13, 5, 7, 1), Face(13, 7, 14, 1),
        Face(13, 14, 8, 1), Face(13, 8, 6, 1),
        // Челюсть (тёмное золото)
        Face(14, 7, 9, 2), Face(14, 9, 8, 2),
        // Боковины (красный)
        Face(3, 7, 5, 0), Face(4, 6, 8, 0),
        // Задняя часть (красный)
        Face(1, 0, 2, 0), Face(3, 1, 2, 0), Face(3, 2, 4, 0)
    )

    // ---------- Частицы ----------
    private class Spark {
        var x = 0f; var y = 0f
        var vx = 0f; var vy = 0f
        var life = 0f; var maxLife = 1f
        var size = 2f
    }
    private val sparks = ArrayList<Spark>(120)
    private val rng = Random(System.nanoTime())

    private var lastFrameNanos = 0L
    private var shakeOffsetX = 0f
    private var shakeOffsetY = 0f

    init {
        setLayerType(View.LAYER_TYPE_HARDWARE, null) // аппаратное ускорение, shadowLayer работает и так
        isClickable = true
        isFocusable = true
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        startAnimation()
    }

    override fun onDetachedFromWindow() {
        animator?.cancel(); animator = null
        super.onDetachedFromWindow()
    }

    private fun startAnimation() {
        animator?.cancel()
        sparks.clear()
        lastFrameNanos = 0L

        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 5200L
            interpolator = DecelerateInterpolator(1.35f)
            addUpdateListener {
                progress = it.animatedValue as Float
                // screen shake в момент вспышки глаз и финала
                val shakeAmp = when {
                    progress in 0.44f..0.50f -> 3f * (1f - abs((progress - 0.47f) / 0.03f))
                    progress in 0.84f..0.90f -> 5f * (1f - abs((progress - 0.87f) / 0.03f))
                    else -> 0f
                }.coerceAtLeast(0f)
                shakeOffsetX = (rng.nextFloat() * 2f - 1f) * shakeAmp
                shakeOffsetY = (rng.nextFloat() * 2f - 1f) * shakeAmp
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

    // ============================================================
    //  MAIN DRAW
    // ============================================================
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val p = progress
        val now = System.nanoTime()
        val dt = if (lastFrameNanos == 0L) 0.016f
                 else ((now - lastFrameNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
        lastFrameNanos = now

        canvas.save()
        canvas.translate(shakeOffsetX, shakeOffsetY)

        // 1. Фон с вертикальным градиентом
        drawBackground(canvas, w, h, p)

        // 2. Bloom-ореол за шлемом
        drawBloom(canvas, w, h, p)

        // 3. Лучи
        drawRays(canvas, w, h, p)

        // 4. HUD (кольца, рамки, скан-линия)
        drawHud(canvas, w, h, p)

        // 5. 3D-шлем
        val helmetP = ((p - 0.10f) / 0.55f).coerceIn(0f, 1f)
        if (helmetP > 0f) {
            val ease = easeOutCubic(helmetP)
            val scale = 0.55f + ease * 0.45f

            // Вращение: сначала шлем повёрнут вбок и «влетает», затем разворачивается
            val rotY = (1f - ease) * 75f            // градусы вокруг Y
            val rotX = -12f * (1f - ease) + 2f * sin(p * 6f) // лёгкое дыхание
            val alpha = (ease * 255f).toInt().coerceIn(0, 255)

            canvas.save()
            canvas.translate(w / 2f, h * 0.44f)
            canvas.scale(scale, scale)
            drawHelmet3D(canvas, rotY, rotX, alpha, p)
            canvas.restore()
        }

        // 6. Реактор на груди
        drawArcReactor(canvas, w, h, p)

        // 7. Частицы
        updateAndDrawSparks(canvas, w, h, dt, p)

        // 8. Заголовок
        drawTitle(canvas, w, h, p)

        // 9. Bloom / вспышка
        if (p > 0.80f) {
            val flash = ((p - 0.80f) / 0.20f).coerceIn(0f, 1f)
            val flashAlpha = ((1f - flash) * 140f).toInt()
            paintFill.shader = RadialGradient(
                w / 2f, h * 0.44f, min(w, h) * 0.75f,
                intArrayOf(
                    Color.argb(flashAlpha, 180, 230, 255),
                    Color.argb(flashAlpha / 3, 60, 140, 220),
                    Color.TRANSPARENT
                ), null, Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, w, h, paintFill)
            paintFill.shader = null
        }

        // 10. Пост: vignette + grain + финальное затемнение
        drawVignette(canvas, w, h)
        if (p > 0.5f) drawFilmGrain(canvas, w, h, p)
        if (p > 0.90f) {
            val fade = ((p - 0.90f) / 0.10f).coerceIn(0f, 1f)
            paintFill.color = Color.argb((fade * 255f).toInt(), 0, 0, 0)
            canvas.drawRect(0f, 0f, w, h, paintFill)
        }

        canvas.restore()
    }

    // ============================================================
    //  BACKGROUND
    // ============================================================
    private fun drawBackground(c: Canvas, w: Float, h: Float, p: Float) {
        paintFill.shader = LinearGradient(
            0f, 0f, 0f, h,
            intArrayOf(colBgDeep, colBgMid, Color.rgb(1, 2, 5)),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, w, h, paintFill)
        paintFill.shader = null
    }

    private fun drawBloom(c: Canvas, w: Float, h: Float, p: Float) {
        val pulse = 1f + 0.04f * sin(p * 12f)
        val radius = min(w, h) * 0.62f * pulse
        val intensity = (60 + 120 * easeOutCubic(p.coerceIn(0f, 1f))).toInt()

        paintFill.shader = RadialGradient(
            w / 2f, h * 0.44f, radius,
            intArrayOf(
                Color.argb(intensity, 40, 170, 255),
                Color.argb(intensity / 3, 10, 80, 180),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )
        c.drawCircle(w / 2f, h * 0.44f, radius, paintFill)
        paintFill.shader = null
    }

    private fun drawRays(c: Canvas, w: Float, h: Float, p: Float) {
        val a = (easeOutCubic(p.coerceIn(0f, 1f)) * 90f).toInt()
        if (a <= 0) return
        paintStroke.color = Color.argb(a, 80, 200, 255)
        paintStroke.strokeWidth = 1f
        val cx = w / 2f; val cy = h * 0.44f
        val rIn = min(w, h) * 0.22f
        val rOut = min(w, h) * 0.55f * (0.85f + 0.15f * sin(p * 8f))
        for (i in 0 until 16) {
            val ang = Math.toRadians(i * 22.5 + p * 30.0)
            val ca = cos(ang).toFloat(); val sa = sin(ang).toFloat()
            c.drawLine(cx + ca * rIn, cy + sa * rIn, cx + ca * rOut, cy + sa * rOut, paintStroke)
        }
    }

    // ============================================================
    //  3D HELMET
    // ============================================================
    private data class Vec3(val x: Float, val y: Float, val z: Float)

    private fun rotateY(v: Vec3, deg: Float): Vec3 {
        val r = Math.toRadians(deg.toDouble())
        val cs = cos(r).toFloat(); val sn = sin(r).toFloat()
        return Vec3(v.x * cs + v.z * sn, v.y, -v.x * sn + v.z * cs)
    }
    private fun rotateX(v: Vec3, deg: Float): Vec3 {
        val r = Math.toRadians(deg.toDouble())
        val cs = cos(r).toFloat(); val sn = sin(r).toFloat()
        return Vec3(v.x, v.y * cs - v.z * sn, v.y * sn + v.z * cs)
    }

    private fun drawHelmet3D(c: Canvas, rotYDeg: Float, rotXDeg: Float, alpha: Int, p: Float) {
        // 1) Трансформируем вершины
        val world = Array(vertices.size) { i ->
            rotateX(rotateY(vertices[i], rotYDeg), rotXDeg)
        }

        // 2) Проекция (простая перспектива)
        val focal = 900f
        val camZ = 700f
        val projected = Array(world.size) { i ->
            val v = world[i]
            val z = v.z + camZ
            val k = focal / z.coerceAtLeast(1f)
            PointF(v.x * k, v.y * k)
        }

        // 3) Свет
        val lightDir = normalize(Vec3(-0.55f, -0.9f, 0.6f)) // сверху-слева-спереди
        val rimDir   = normalize(Vec3( 0.7f,  0.2f, -0.6f)) // контровой

        // 4) Сортировка граней по средней Z (painter's algorithm, рисуем дальние раньше)
        val faceList = faces.map { f ->
            val zAvg = (world[f.a].z + world[f.b].z + world[f.c].z) / 3f
            f to zAvg
        }.sortedBy { it.second }

        for ((face, _) in faceList) {
            val A = world[face.a]; val B = world[face.b]; val C = world[face.c]
            val n = normalize(cross(sub(B, A), sub(C, A)))

            // Backface culling
            if (n.z <= 0f && rotYDeg < 20f) { /* keep for now */ }

            val lambert = max(0f, dot(n, lightDir))
            val rim     = pow(max(0f, dot(n, rimDir)), 2.5f)
            val spec    = pow(max(0f, lambert), 18f)

            val baseCol = when (face.mat) {
                0 -> colRedBase
                1 -> colGoldBase
                else -> Color.rgb(60, 40, 10)
            }
            val litCol = when (face.mat) {
                0 -> colRedLit
                1 -> colGoldLit
                else -> Color.rgb(130, 90, 30)
            }
            val rimCol = when (face.mat) {
                0 -> colRedRim
                1 -> colGoldRim
                else -> Color.rgb(200, 150, 80)
            }

            // Смешиваем: base → lit по lambert, добавляем rim и спекуляр
            var r = lerp(Color.red(baseCol), Color.red(litCol), lambert * 0.85f)
            var g = lerp(Color.green(baseCol), Color.green(litCol), lambert * 0.85f)
            var b = lerp(Color.blue(baseCol), Color.blue(litCol), lambert * 0.85f)

            r = (r + Color.red(rimCol) * rim * 0.6f + 255f * spec * 0.4f).coerceAtMost(255f)
            g = (g + Color.green(rimCol) * rim * 0.6f + 255f * spec * 0.4f).coerceAtMost(255f)
            b = (b + Color.blue(rimCol) * rim * 0.6f + 255f * spec * 0.4f).coerceAtMost(255f)

            paintFill.color = Color.argb(alpha, r.toInt(), g.toInt(), b.toInt())

            val path = Path().apply {
                val pa = projected[face.a]; moveTo(pa.x, pa.y)
                val pb = projected[face.b]; lineTo(pb.x, pb.y)
                val pc = projected[face.c]; lineTo(pc.x, pc.y)
                close()
            }
            c.drawPath(path, paintFill)

            // Тонкая грань для «сканов» металла
            paintStroke.color = Color.argb((alpha * 0.35f).toInt(), 255, 255, 255)
            paintStroke.strokeWidth = 0.8f
            c.drawPath(path, paintStroke)
        }

        // 5) Глаза — загораются в фазе 0.42..0.60
        val eyeP = ((p - 0.42f) / 0.18f).coerceIn(0f, 1f)
        if (eyeP > 0f) {
            val glowAlpha = (eyeP * alpha).toInt().coerceIn(0, 255)
            drawEyeGlow(c, projected[11], world[11], glowAlpha)
            drawEyeGlow(c, projected[12], world[12], glowAlpha)
        }
    }

    private fun drawEyeGlow(c: Canvas, p2d: PointF, v3d: Vec3, alpha: Int) {
        val r = 16f + 6f * sin(progress * 40f)
        // Ядро
        paintGlow.color = Color.argb(alpha, 200, 250, 255)
        paintGlow.setShadowLayer(35f, 0f, 0f, colCyan)
        c.drawCircle(p2d.x, p2d.y, r * 0.6f, paintGlow)
        // Ореол
        paintGlow.color = Color.argb((alpha * 0.5f).toInt(), 100, 220, 255)
        c.drawCircle(p2d.x, p2d.y, r * 1.6f, paintGlow)
        paintGlow.clearShadowLayer()
    }

    // ============================================================
    //  ARC REACTOR
    // ============================================================
    private fun drawArcReactor(c: Canvas, w: Float, h: Float, p: Float) {
        val rp = ((p - 0.50f) / 0.22f).coerceIn(0f, 1f)
        if (rp <= 0f) return

        val x = w / 2f; val y = h * 0.76f
        val radius = 46f * easeOutCubic(rp)

        // Внешний ореол
        paintFill.color = Color.argb((rp * 110f).toInt(), 0, 180, 255)
        paintFill.setShadowLayer(50f, 0f, 0f, colCyan)
        c.drawCircle(x, y, radius * 2.2f, paintFill)
        paintFill.clearShadowLayer()

        // Кольцо
        paintStroke.color = colCyan
        paintStroke.strokeWidth = 5f
        c.drawCircle(x, y, radius, paintStroke)

        paintStroke.color = Color.argb(180, 255, 255, 255)
        paintStroke.strokeWidth = 1.5f
        c.drawCircle(x, y, radius * 1.1f, paintStroke)

        // Ядро
        paintFill.color = Color.WHITE
        c.drawCircle(x, y, radius * 0.48f, paintFill)
        paintFill.color = colCyan
        c.drawCircle(x, y, radius * 0.26f, paintFill)

        // Лучи
        paintStroke.color = Color.argb((rp * 220f).toInt(), 0, 220, 255)
        paintStroke.strokeWidth = 2f
        for (i in 0 until 8) {
            val a = Math.toRadians(i * 45.0 + p * 90.0)
            val ca = cos(a).toFloat(); val sa = sin(a).toFloat()
            c.drawLine(x + ca * radius * 1.15f, y + sa * radius * 1.15f,
                       x + ca * radius * 1.9f,  y + sa * radius * 1.9f, paintStroke)
        }
    }

    // ============================================================
    //  HUD
    // ============================================================
    private fun drawHud(c: Canvas, w: Float, h: Float, p: Float) {
        val a = (easeOutCubic(p) * 200f).toInt().coerceIn(0, 200)
        if (a <= 0) return

        paintStroke.color = Color.argb(a, 0, 200, 255)
        paintStroke.strokeWidth = 1.4f
        val m = 28f; val arm = 70f

        fun corner(x: Float, y: Float, dx: Float, dy: Float) {
            c.drawLine(x, y, x + dx * arm, y, paintStroke)
            c.drawLine(x, y, x, y + dy * arm, paintStroke)
        }
        corner(m, m, 1f, 1f)
        corner(w - m, m, -1f, 1f)
        corner(m, h - m, 1f, -1f)
        corner(w - m, h - m, -1f, -1f)

        // Сканирующее кольцо
        val r = min(w, h) * 0.38f
        paintStroke.color = Color.argb((a * 0.5f).toInt(), 0, 200, 255)
        c.drawCircle(w / 2f, h * 0.44f, r, paintStroke)

        // Вращающиеся сегменты
        paintStroke.color = Color.argb(a, 0, 230, 255)
        paintStroke.strokeWidth = 2.5f
        for (i in 0 until 6) {
            val start = (p * 360f + i * 60f) % 360f
            c.drawArc(
                w / 2f - r * 1.08f, h * 0.44f - r * 1.08f,
                w / 2f + r * 1.08f, h * 0.44f + r * 1.08f,
                start, 22f, false, paintStroke
            )
        }

        // Горизонтальная скан-линия
        val scanY = (h * 0.44f) + sin(p * 14f) * min(w, h) * 0.32f
        paintFill.color = Color.argb((a * 0.25f).toInt(), 0, 220, 255)
        c.drawRect(0f, scanY - 1f, w, scanY + 1f, paintFill)
    }

    // ============================================================
    //  PARTICLES
    // ============================================================
    private fun updateAndDrawSparks(c: Canvas, w: Float, h: Float, dt: Float, p: Float) {
        // Спавн в фазе «загорания глаз/реактора»
        val spawnRate = when {
            p in 0.42f..0.55f -> 60
            p in 0.55f..0.65f -> 20
            p > 0.84f -> 80
            else -> 0
        }
        repeat((spawnRate * dt).toInt().coerceAtLeast(0)) {
            if (sparks.size < 180) {
                val s = Spark()
                val ang = rng.nextFloat() * (2f * PI.toFloat())
                val spd = 40f + rng.nextFloat() * 160f
                s.x = w / 2f + cos(ang) * 20f
                s.y = h * 0.44f + sin(ang) * 20f
                s.vx = cos(ang) * spd
                s.vy = sin(ang) * spd
                s.maxLife = 0.6f + rng.nextFloat() * 0.9f
                s.life = s.maxLife
                s.size = 1.5f + rng.nextFloat() * 2.5f
                sparks.add(s)
            }
        }

        // Update + draw
        val it = sparks.iterator()
        while (it.hasNext()) {
            val s = it.next()
            s.life -= dt
            if (s.life <= 0f) { it.remove(); continue }
            s.x += s.vx * dt
            s.y += s.vy * dt
            s.vx *= 0.96f; s.vy *= 0.96f

            val t = s.life / s.maxLife
            val alpha = (t * 220f).toInt().coerceIn(0, 255)
            paintFill.color = Color.argb(alpha, 120, 230, 255)
            paintFill.setShadowLayer(s.size * 4f, 0f, 0f, colCyan)
            c.drawCircle(s.x, s.y, s.size, paintFill)
            paintFill.clearShadowLayer()
        }
    }

    // ============================================================
    //  TITLE
    // ============================================================
    private fun drawTitle(c: Canvas, w: Float, h: Float, p: Float) {
        val tp = ((p - 0.66f) / 0.20f).coerceIn(0f, 1f)
        if (tp <= 0f) return

        val alpha = (tp * 255f).toInt()
        paintText.textAlign = Paint.Align.CENTER
        paintText.typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
        paintText.textSize = 40f
        paintText.color = Color.argb(alpha, 220, 245, 255)
        paintText.setShadowLayer(20f, 0f, 0f, colCyan)
        c.drawText("J.A.R.V.I.S.", w / 2f, h * 0.905f, paintText)
        paintText.clearShadowLayer()

        paintText.typeface = Typeface.MONOSPACE
        paintText.textSize = 13f
        paintText.color = Color.argb((alpha * 0.75f).toInt(), 160, 210, 255)
        paintText.letterSpacing = 0.15f
        c.drawText("SYSTEM INITIALIZED", w / 2f, h * 0.945f, paintText)
        paintText.letterSpacing = 0f
        paintText.textAlign = Paint.Align.LEFT
    }

    // ============================================================
    //  POST FX
    // ============================================================
    private fun drawVignette(c: Canvas, w: Float, h: Float) {
        paintFill.shader = RadialGradient(
            w / 2f, h / 2f, max(w, h) * 0.75f,
            intArrayOf(Color.TRANSPARENT, Color.argb(180, 0, 0, 0)),
            floatArrayOf(0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, w, h, paintFill)
        paintFill.shader = null
    }

    private fun drawFilmGrain(c: Canvas, w: Float, h: Float, p: Float) {
        // Лёгкий шум: 60 точек
        val a = (p * 40f).toInt().coerceIn(0, 40)
        paintFill.color = Color.argb(a, 255, 255, 255)
        repeat(50) {
            val x = rng.nextFloat() * w
            val y = rng.nextFloat() * h
            c.drawCircle(x, y, 0.8f, paintFill)
        }
    }

    // ============================================================
    //  MATH / UTILS
    // ============================================================
    private fun sub(a: Vec3, b: Vec3) = Vec3(a.x - b.x, a.y - b.y, a.z - b.z)
    private fun cross(a: Vec3, b: Vec3) = Vec3(
        a.y * b.z - a.z * b.y,
        a.z * b.x - a.x * b.z,
        a.x * b.y - a.y * b.x
    )
    private fun dot(a: Vec3, b: Vec3) = a.x * b.x + a.y * b.y + a.z * b.z
    private fun normalize(v: Vec3): Vec3 {
        val l = sqrt(v.x * v.x + v.y * v.y + v.z * v.z).coerceAtLeast(1e-6f)
        return Vec3(v.x / l, v.y / l, v.z / l)
    }
    private fun lerp(a: Int, b: Int, t: Float): Float = a + (b - a) * t.coerceIn(0f, 1f)
    private fun easeOutCubic(t: Float): Float = 1f - (1f - t) * (1f - t) * (1f - t)
}

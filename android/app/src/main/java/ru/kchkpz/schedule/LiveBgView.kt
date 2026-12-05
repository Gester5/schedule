package ru.kchkpz.schedule

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

/**
 * Лёгкий процедурный живой фон (Неон, Матрица, Сияние, Дождь, Космос).
 * Без сторонних библиотек, без аллокаций в onDraw и с полной паузой в фоне.
 */
class LiveBgView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var mode: String = ""
    private var accent1: Int = Color.parseColor("#38BDF8")
    private var accent2: Int = Color.parseColor("#818CF8")
    private var isLight: Boolean = false
    private var active: Boolean = true
    private var lastFrameNs: Long = 0L
    private var elapsed: Float = 0f

    private val density = resources.displayMetrics.density
    private val rng = Random(System.currentTimeMillis())

    // Неоновые частицы
    private val pCount = 26
    private val px = FloatArray(pCount)
    private val py = FloatArray(pCount)
    private val pvx = FloatArray(pCount)
    private val pvy = FloatArray(pCount)
    private val pr = FloatArray(pCount)
    private val pCol = BooleanArray(pCount)

    // Матрица
    private val mCols = 22
    private val my = FloatArray(mCols)
    private val mSpd = FloatArray(mCols)
    private val mLen = IntArray(mCols)
    private val mSeed = IntArray(mCols)
    private val mGlyphs = "01アイウエオカキクケコ79ЧКПЗ#"

    // Дождь
    private val rCount = 52
    private val rx = FloatArray(rCount)
    private val ry = FloatArray(rCount)
    private val rSpd = FloatArray(rCount)
    private val rLen = FloatArray(rCount)

    // Космос
    private val sCount = 72
    private val sx = FloatArray(sCount)
    private val sy = FloatArray(sCount)
    private val sr = FloatArray(sCount)
    private val sPhase = FloatArray(sCount)
    private var shootTimer = 3.5f
    private var shootLife = 0f
    private var shootX = 0f
    private var shootY = 0f

    private var initializedW = 0
    private var initializedH = 0

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        textAlign = Paint.Align.CENTER
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    fun configure(modeId: String, acc1: Int, acc2: Int, light: Boolean) {
        val modeChanged = mode != modeId
        mode = modeId
        accent1 = acc1
        accent2 = acc2
        isLight = light
        visibility = if (mode.isBlank()) GONE else VISIBLE
        if (modeChanged && width > 0 && height > 0) {
            initScene(width, height)
        }
        rebuildBaseGradient(width, height)
        lastFrameNs = 0L
        if (mode.isNotBlank() && active) {
            postInvalidateOnAnimation()
        }
    }

    fun setRunning(running: Boolean) {
        active = running
        lastFrameNs = 0L
        if (active && mode.isNotBlank() && visibility == VISIBLE) {
            postInvalidateOnAnimation()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0) {
            initScene(w, h)
            rebuildBaseGradient(w, h)
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        active = false
    }

    private fun rebuildBaseGradient(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        val colors = when (mode) {
            "matrix" -> intArrayOf(Color.parseColor("#020A06"), Color.parseColor("#04160E"), Color.parseColor("#020805"))
            "stars" -> intArrayOf(Color.parseColor("#050816"), Color.parseColor("#0A1026"), Color.parseColor("#040610"))
            "rain" -> if (isLight) intArrayOf(Color.parseColor("#E2E8F0"), Color.parseColor("#CBD5E1"), Color.parseColor("#DCE7F5"))
                else intArrayOf(Color.parseColor("#091120"), Color.parseColor("#111D33"), Color.parseColor("#070D19"))
            "aurora" -> if (isLight) intArrayOf(Color.parseColor("#EFF6FF"), Color.parseColor("#E0F2FE"), Color.parseColor("#EDE9FE"))
                else intArrayOf(Color.parseColor("#060D1C"), Color.parseColor("#0B162C"), Color.parseColor("#0A0D20"))
            else -> if (isLight) intArrayOf(Color.parseColor("#F1F5F9"), Color.parseColor("#E8F0FE"), Color.parseColor("#E2E8F0"))
                else intArrayOf(Color.parseColor("#0A1122"), Color.parseColor("#0F172A"), Color.parseColor("#090E1C"))
        }
        bgPaint.shader = LinearGradient(
            0f, 0f, w * 0.4f, h.toFloat(),
            colors, floatArrayOf(0f, 0.52f, 1f), Shader.TileMode.CLAMP
        )
    }

    private fun initScene(w: Int, h: Int) {
        initializedW = w
        initializedH = h
        val wf = w.toFloat()
        val hf = h.toFloat()

        for (i in 0 until pCount) {
            px[i] = rng.nextFloat() * wf
            py[i] = rng.nextFloat() * hf
            val ang = rng.nextFloat() * 6.283f
            val spd = (14f + rng.nextFloat() * 24f) * density
            pvx[i] = cos(ang) * spd
            pvy[i] = sin(ang) * spd
            pr[i] = (2.2f + rng.nextFloat() * 3.4f) * density
            pCol[i] = i % 3 == 0
        }
        for (i in 0 until mCols) {
            my[i] = -rng.nextFloat() * hf
            mSpd[i] = (65f + rng.nextFloat() * 110f) * density
            mLen[i] = 8 + rng.nextInt(11)
            mSeed[i] = rng.nextInt(1000)
        }
        for (i in 0 until rCount) {
            rx[i] = rng.nextFloat() * wf
            ry[i] = rng.nextFloat() * hf
            rSpd[i] = (260f + rng.nextFloat() * 260f) * density
            rLen[i] = (14f + rng.nextFloat() * 18f) * density
        }
        for (i in 0 until sCount) {
            sx[i] = rng.nextFloat() * wf
            sy[i] = rng.nextFloat() * hf
            sr[i] = (0.9f + rng.nextFloat() * 1.8f) * density
            sPhase[i] = rng.nextFloat() * 6.283f
        }
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    override fun onDraw(canvas: Canvas) {
        if (mode.isBlank() || width <= 0 || height <= 0) return
        if (initializedW != width || initializedH != height) {
            initScene(width, height)
            rebuildBaseGradient(width, height)
        }

        val nowNs = System.nanoTime()
        val dt = if (lastFrameNs == 0L) 0.016f else ((nowNs - lastFrameNs) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
        lastFrameNs = nowNs
        elapsed += dt

        val wf = width.toFloat()
        val hf = height.toFloat()
        canvas.drawRect(0f, 0f, wf, hf, bgPaint)

        when (mode) {
            "particles" -> drawParticles(canvas, wf, hf, dt)
            "matrix" -> drawMatrix(canvas, wf, hf, dt)
            "aurora" -> drawAurora(canvas, wf, hf)
            "rain" -> drawRain(canvas, wf, hf, dt)
            "stars" -> drawStars(canvas, wf, hf, dt)
        }

        if (active && visibility == VISIBLE) {
            postInvalidateOnAnimation()
        }
    }

    private fun drawParticles(canvas: Canvas, wf: Float, hf: Float, dt: Float) {
        val linkDist = 112f * density
        linePaint.strokeWidth = 1.1f * density
        for (i in 0 until pCount) {
            px[i] += pvx[i] * dt
            py[i] += pvy[i] * dt
            if (px[i] < -16f) px[i] = wf + 16f else if (px[i] > wf + 16f) px[i] = -16f
            if (py[i] < -16f) py[i] = hf + 16f else if (py[i] > hf + 16f) py[i] = -16f
        }
        val lineMaxA = if (isLight) 70 else 95
        for (i in 0 until pCount) {
            for (j in i + 1 until pCount) {
                val d = hypot(px[i] - px[j], py[i] - py[j])
                if (d < linkDist) {
                    val a = ((1f - d / linkDist) * lineMaxA).toInt()
                    linePaint.color = withAlpha(if (pCol[i]) accent2 else accent1, a)
                    canvas.drawLine(px[i], py[i], px[j], py[j], linePaint)
                }
            }
        }
        for (i in 0 until pCount) {
            val baseCol = if (pCol[i]) accent2 else accent1
            dotPaint.color = withAlpha(baseCol, if (isLight) 42 else 46)
            canvas.drawCircle(px[i], py[i], pr[i] * 2.5f, dotPaint)
            dotPaint.color = withAlpha(baseCol, if (isLight) 165 else 210)
            canvas.drawCircle(px[i], py[i], pr[i], dotPaint)
        }
    }

    private fun drawMatrix(canvas: Canvas, wf: Float, hf: Float, dt: Float) {
        val colW = wf / mCols
        val stepY = 17f * density
        textPaint.textSize = 13.5f * density
        val green = Color.parseColor("#10B981")
        val headCol = Color.parseColor("#A7F3D0")
        val tick = (elapsed * 7f).toInt()

        for (i in 0 until mCols) {
            my[i] += mSpd[i] * dt
            val tailH = mLen[i] * stepY
            if (my[i] - tailH > hf + stepY) {
                my[i] = -rng.nextFloat() * hf * 0.45f
                mSpd[i] = (65f + rng.nextFloat() * 110f) * density
                mLen[i] = 8 + rng.nextInt(11)
            }
            val cx = (i + 0.5f) * colW
            val len = mLen[i]
            for (k in 0 until len) {
                val cy = my[i] - k * stepY
                if (cy < -stepY || cy > hf + stepY) continue
                val ch = mGlyphs[(mSeed[i] + k * 5 + (if (k == 0) tick else tick / 3)) % mGlyphs.length]
                if (k == 0) {
                    textPaint.color = withAlpha(headCol, 225)
                } else {
                    val ratio = 1f - k.toFloat() / len
                    textPaint.color = withAlpha(green, (ratio * ratio * 185).toInt())
                }
                canvas.drawText(ch.toString(), cx, cy, textPaint)
            }
        }
    }

    private fun drawAurora(canvas: Canvas, wf: Float, hf: Float) {
        val c1 = accent1
        val c2 = accent2
        val c3 = Color.parseColor("#10B981")
        val alphaTop = if (isLight) 88 else 115
        val blobs = arrayOf(
            floatArrayOf(wf * (0.25f + 0.22f * sin(elapsed * 0.42f)), hf * (0.20f + 0.12f * cos(elapsed * 0.35f)), wf * 0.72f),
            floatArrayOf(wf * (0.78f + 0.20f * cos(elapsed * 0.38f)), hf * (0.42f + 0.14f * sin(elapsed * 0.31f)), wf * 0.78f),
            floatArrayOf(wf * (0.45f + 0.28f * sin(elapsed * 0.27f + 1.5f)), hf * (0.76f + 0.10f * cos(elapsed * 0.40f)), wf * 0.80f),
            floatArrayOf(wf * (0.82f + 0.16f * sin(elapsed * 0.49f + 3.1f)), hf * (0.14f + 0.08f * sin(elapsed * 0.36f)), wf * 0.58f)
        )
        val cols = intArrayOf(c1, c2, c3, c1)
        for (i in blobs.indices) {
            val bx = blobs[i][0]
            val by = blobs[i][1]
            val br = blobs[i][2].coerceAtLeast(10f)
            glowPaint.shader = RadialGradient(
                bx, by, br,
                intArrayOf(withAlpha(cols[i], alphaTop), withAlpha(cols[i], alphaTop / 3), Color.TRANSPARENT),
                floatArrayOf(0f, 0.48f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(bx, by, br, glowPaint)
        }
        glowPaint.shader = null
    }

    private fun drawRain(canvas: Canvas, wf: Float, hf: Float, dt: Float) {
        linePaint.strokeWidth = 1.4f * density
        val slant = 0.22f
        val baseA = if (isLight) 95 else 135
        for (i in 0 until rCount) {
            ry[i] += rSpd[i] * dt
            rx[i] -= rSpd[i] * slant * dt
            if (ry[i] > hf + rLen[i]) {
                ry[i] = -rLen[i] - rng.nextFloat() * 40f * density
                rx[i] = rng.nextFloat() * (wf + 80f * density)
            }
            if (rx[i] < -30f * density) rx[i] = wf + 30f * density
            val col = if (i % 4 == 0) accent2 else accent1
            linePaint.color = withAlpha(col, baseA)
            canvas.drawLine(rx[i], ry[i], rx[i] + rLen[i] * slant, ry[i] - rLen[i], linePaint)
        }
    }

    private fun drawStars(canvas: Canvas, wf: Float, hf: Float, dt: Float) {
        for (i in 0 until sCount) {
            sy[i] += (4f + sr[i] * 2.5f) * dt
            if (sy[i] > hf + 6f) {
                sy[i] = -6f
                sx[i] = rng.nextFloat() * wf
            }
            val tw = 0.35f + 0.65f * (0.5f + 0.5f * sin(elapsed * (1.8f + (i % 5) * 0.5f) + sPhase[i]))
            val col = when {
                i % 9 == 0 -> accent1
                i % 13 == 0 -> accent2
                else -> Color.WHITE
            }
            dotPaint.color = withAlpha(col, (tw * 235).toInt())
            canvas.drawCircle(sx[i], sy[i], sr[i], dotPaint)
        }

        // Падающая звезда каждые ~4.5 секунды
        shootTimer -= dt
        if (shootTimer <= 0f) {
            shootTimer = 3.8f + rng.nextFloat() * 3.5f
            shootLife = 0.75f
            shootX = wf * (0.25f + rng.nextFloat() * 0.7f)
            shootY = hf * (0.06f + rng.nextFloat() * 0.35f)
        }
        if (shootLife > 0f) {
            shootLife -= dt
            val speed = 460f * density
            shootX -= speed * dt
            shootY += speed * 0.55f * dt
            val alpha = ((shootLife / 0.75f).coerceIn(0f, 1f) * 230).toInt()
            linePaint.strokeWidth = 2f * density
            linePaint.color = withAlpha(accent1, alpha)
            canvas.drawLine(shootX, shootY, shootX + 48f * density, shootY - 26f * density, linePaint)
            dotPaint.color = withAlpha(Color.WHITE, alpha)
            canvas.drawCircle(shootX, shootY, 2.2f * density, dotPaint)
        }
    }
}

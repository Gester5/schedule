package ru.kchkpz.schedule

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/**
 * Детализированный процедурный живой фон (Неон, Матрица, Сияние, Дождь, Космос).
 * Многослойная глубина, предрасчитанные гауссовы спрайты свечения (0 аллокаций в onDraw)
 * и автоматическая пауза при сворачивании приложения.
 */
class LiveBgView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    companion object {
        fun chromeBarColor(mode: String, light: Boolean): Int? = when (mode) {
            "matrix" -> Color.parseColor("#010704")
            "stars" -> Color.parseColor("#02040D")
            "aurora" -> if (light) Color.parseColor("#D8EAFF") else Color.parseColor("#020614")
            "rain" -> if (light) Color.parseColor("#CBD8E8") else Color.parseColor("#050B16")
            "particles" -> if (light) Color.parseColor("#DCEBFF") else Color.parseColor("#040816")
            else -> null
        }
    }

    private var mode: String = ""
    private var accent1: Int = Color.parseColor("#38BDF8")
    private var accent2: Int = Color.parseColor("#818CF8")
    private var isLight: Boolean = false
    private var active: Boolean = true
    private var lastFrameNs: Long = 0L
    private var elapsed: Float = 0f

    private val density = resources.displayMetrics.density
    private val rng = Random(System.currentTimeMillis())

    // ---------- Кэш гауссовых спрайтов свечения (без аллокаций в onDraw) ----------
    private var glowA1: Bitmap? = null
    private var glowA2: Bitmap? = null
    private var glowWhite: Bitmap? = null
    private var glowEmerald: Bitmap? = null
    private var glowViolet: Bitmap? = null
    private var glowCyan: Bitmap? = null
    private var glowAmber: Bitmap? = null
    private var glowPink: Bitmap? = null
    private var spriteAccent1 = 0
    private var spriteAccent2 = 0

    // ---------- 1. НЕОН (нейросеть, треугольники, импульсы, кибер-сетка) ----------
    private val pCount = 42
    private val px = FloatArray(pCount)
    private val py = FloatArray(pCount)
    private val pvx = FloatArray(pCount)
    private val pvy = FloatArray(pCount)
    private val pr = FloatArray(pCount)
    private val pPhase = FloatArray(pCount)
    private val pKind = IntArray(pCount) // 0=a1, 1=a2, 2=hero

    private val bCount = 40 // дальняя пыль-боке
    private val bx = FloatArray(bCount)
    private val by = FloatArray(bCount)
    private val bSpd = FloatArray(bCount)
    private val br = FloatArray(bCount)
    private val bPhase = FloatArray(bCount)

    private val pulseCount = 14
    private val pulseFrom = IntArray(pulseCount) { -1 }
    private val pulseTo = IntArray(pulseCount) { -1 }
    private val pulseT = FloatArray(pulseCount)
    private val pulseSpd = FloatArray(pulseCount)

    // ---------- 2. МАТРИЦА (3 слоя глубины + радар + свечение) ----------
    private val mTotal = 56 // 0..23 дальние, 24..43 средние, 44..55 передние крупные
    private val mx = FloatArray(mTotal)
    private val my = FloatArray(mTotal)
    private val mSpd = FloatArray(mTotal)
    private val mLen = IntArray(mTotal)
    private val mSeed = IntArray(mTotal)
    private val mLayer = IntArray(mTotal) // 0=far, 1=mid, 2=fore
    private val mGlyphStrs: Array<String> =
        "0123456789ABCDEFｱｲｳｴｵｶｷｸｹｺｻｼｽｾｿﾀﾁﾂﾃﾄﾅﾆﾇﾈﾉﾊﾋﾌﾍﾎﾏﾐﾑﾒﾓﾔﾕﾖﾗﾘﾙﾚﾛﾜﾝЧКПЗ#<>+*"
            .map { it.toString() }.toTypedArray()

    // ---------- 3. СИЯНИЕ (звёзды + 3 шелковые шторы + горный горизонт) ----------
    private val aStarCount = 70
    private val asx = FloatArray(aStarCount)
    private val asy = FloatArray(aStarCount)
    private val asr = FloatArray(aStarCount)
    private val asPh = FloatArray(aStarCount)
    private val mountainBack = Path()
    private val mountainFront = Path()

    // ---------- 4. ДОЖДЬ (боке города + молнии в тучах + 3 слоя ливня + капли на стекле) ----------
    private val cityBokehCount = 18
    private val cbx = FloatArray(cityBokehCount)
    private val cby = FloatArray(cityBokehCount)
    private val cbr = FloatArray(cityBokehCount)
    private val cbCol = IntArray(cityBokehCount)
    private val cbPh = FloatArray(cityBokehCount)

    private val rCount = 126 // 0..55 дальние, 56..103 средние, 104..125 крупные передние
    private val rx = FloatArray(rCount)
    private val ry = FloatArray(rCount)
    private val rSpd = FloatArray(rCount)
    private val rLen = FloatArray(rCount)
    private val rLayer = IntArray(rCount)

    private val gDropCount = 16 // капли на стекле
    private val gdx = FloatArray(gDropCount)
    private val gdy = FloatArray(gDropCount)
    private val gdr = FloatArray(gDropCount)
    private val gdSpd = FloatArray(gDropCount)
    private val gdWait = FloatArray(gDropCount)
    private val gdTrail = FloatArray(gDropCount)

    private val ripCount = 8 // круги брызг
    private val ripX = FloatArray(ripCount)
    private val ripY = FloatArray(ripCount)
    private val ripT = FloatArray(ripCount)
    private val ripMax = FloatArray(ripCount)

    private var lightningCd = 5.5f
    private var lightningLife = 0f

    // ---------- 5. КОСМОС (туманности, Млечный путь, планета с кольцом, 3 слоя звёзд, 2 метеора) ----------
    private val sFarCount = 90
    private val sfx = FloatArray(sFarCount)
    private val sfy = FloatArray(sFarCount)
    private val sfr = FloatArray(sFarCount)

    private val sMidCount = 52
    private val smx = FloatArray(sMidCount)
    private val smy = FloatArray(sMidCount)
    private val smr = FloatArray(sMidCount)
    private val smPh = FloatArray(sMidCount)
    private val smCol = IntArray(sMidCount)

    private val sHeroCount = 12
    private val shx = FloatArray(sHeroCount)
    private val shy = FloatArray(sHeroCount)
    private val shr = FloatArray(sHeroCount)
    private val shPh = FloatArray(sHeroCount)
    private val shCol = IntArray(sHeroCount)

    private val mwCount = 88 // пыль Млечного пути
    private val mwx = FloatArray(mwCount)
    private val mwy = FloatArray(mwCount)
    private val mwr = FloatArray(mwCount)
    private val mwa = IntArray(mwCount)

    private val meteorCount = 2
    private val metCd = floatArrayOf(1.8f, 5.2f)
    private val metLife = FloatArray(meteorCount)
    private val metMaxLife = FloatArray(meteorCount) { 0.85f }
    private val metX = FloatArray(meteorCount)
    private val metY = FloatArray(meteorCount)
    private val metVx = FloatArray(meteorCount)
    private val metVy = FloatArray(meteorCount)

    private var initializedW = 0
    private var initializedH = 0

    // ---------- Переиспользуемые Paint / Path / RectF ----------
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        textAlign = Paint.Align.CENTER
    }
    private val textBoldPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    private val spritePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val planetPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val tmpRect = RectF()
    private val ringRect = RectF()
    private val triPath = Path()

    fun configure(modeId: String, acc1: Int, acc2: Int, light: Boolean) {
        val modeChanged = mode != modeId
        mode = modeId
        accent1 = acc1
        accent2 = acc2
        isLight = light
        visibility = if (mode.isBlank()) GONE else VISIBLE
        if (mode.isNotBlank()) {
            ensureGlowSprites()
        }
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
        recycleGlowSprites()
    }

    private fun makeGlowBitmap(color: Int, size: Int = 112): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        val c = size / 2f
        val r = Color.red(color)
        val g = Color.green(color)
        val b = Color.blue(color)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                c, c, c,
                intArrayOf(
                    Color.argb(255, r, g, b),
                    Color.argb(195, r, g, b),
                    Color.argb(92, r, g, b),
                    Color.argb(26, r, g, b),
                    Color.argb(0, r, g, b)
                ),
                floatArrayOf(0f, 0.18f, 0.44f, 0.72f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        cv.drawCircle(c, c, c, p)
        return bmp
    }

    private fun ensureGlowSprites() {
        if (glowWhite == null || glowWhite!!.isRecycled) {
            glowWhite = makeGlowBitmap(Color.WHITE)
            glowEmerald = makeGlowBitmap(Color.parseColor("#10B981"))
            glowViolet = makeGlowBitmap(Color.parseColor("#8B5CF6"))
            glowCyan = makeGlowBitmap(Color.parseColor("#22D3EE"))
            glowAmber = makeGlowBitmap(Color.parseColor("#FBBF24"))
            glowPink = makeGlowBitmap(Color.parseColor("#EC4899"))
        }
        if (glowA1 == null || glowA1!!.isRecycled || spriteAccent1 != accent1) {
            glowA1?.recycle()
            glowA1 = makeGlowBitmap(accent1)
            spriteAccent1 = accent1
        }
        if (glowA2 == null || glowA2!!.isRecycled || spriteAccent2 != accent2) {
            glowA2?.recycle()
            glowA2 = makeGlowBitmap(accent2)
            spriteAccent2 = accent2
        }
    }

    private fun recycleGlowSprites() {
        listOf(glowA1, glowA2, glowWhite, glowEmerald, glowViolet, glowCyan, glowAmber, glowPink)
            .forEach { try { it?.recycle() } catch (_: Exception) {} }
        glowA1 = null; glowA2 = null; glowWhite = null; glowEmerald = null
        glowViolet = null; glowCyan = null; glowAmber = null; glowPink = null
    }

    private fun drawGlow(canvas: Canvas, bmp: Bitmap?, cx: Float, cy: Float, radius: Float, alpha: Int) {
        if (bmp == null || bmp.isRecycled || alpha <= 1 || radius <= 0.5f) return
        spritePaint.alpha = alpha.coerceIn(0, 255)
        tmpRect.set(cx - radius, cy - radius, cx + radius, cy + radius)
        canvas.drawBitmap(bmp, null, tmpRect, spritePaint)
    }

    private fun rebuildBaseGradient(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        val colors = when (mode) {
            "matrix" -> intArrayOf(Color.parseColor("#010704"), Color.parseColor("#03130A"), Color.parseColor("#010503"))
            "stars" -> intArrayOf(Color.parseColor("#02040D"), Color.parseColor("#060C20"), Color.parseColor("#030510"))
            "rain" -> if (isLight) intArrayOf(Color.parseColor("#C8D7E8"), Color.parseColor("#D8E4F2"), Color.parseColor("#C2D2E6"))
                else intArrayOf(Color.parseColor("#050B16"), Color.parseColor("#0D192E"), Color.parseColor("#071020"))
            "aurora" -> if (isLight) intArrayOf(Color.parseColor("#D5E8FF"), Color.parseColor("#E0F2FE"), Color.parseColor("#E6E0FF"))
                else intArrayOf(Color.parseColor("#020614"), Color.parseColor("#06162B"), Color.parseColor("#0B2036"))
            else -> if (isLight) intArrayOf(Color.parseColor("#DCEBFF"), Color.parseColor("#D0E2FF"), Color.parseColor("#E1E6FF"))
                else intArrayOf(Color.parseColor("#040816"), Color.parseColor("#0A132B"), Color.parseColor("#050918"))
        }
        bgPaint.shader = LinearGradient(
            0f, 0f, w * 0.25f, h.toFloat(),
            colors, floatArrayOf(0f, 0.52f, 1f), Shader.TileMode.CLAMP
        )
        // Градиент для планеты в режиме «Космос»
        val plX = w * 0.80f
        val plY = h * 0.19f
        val plR = min(w, h) * 0.135f
        planetPaint.shader = RadialGradient(
            plX - plR * 0.42f, plY - plR * 0.36f, plR * 1.45f,
            intArrayOf(
                Color.parseColor("#475569"),
                Color.parseColor("#1E293B"),
                Color.parseColor("#0A1022"),
                Color.parseColor("#040712")
            ),
            floatArrayOf(0f, 0.32f, 0.70f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    private fun buildMountainPaths(wf: Float, hf: Float) {
        mountainBack.reset()
        mountainBack.moveTo(0f, hf)
        val backPts = floatArrayOf(
            0.00f, 0.90f, 0.10f, 0.865f, 0.22f, 0.895f, 0.36f, 0.848f,
            0.49f, 0.885f, 0.63f, 0.842f, 0.77f, 0.880f, 0.90f, 0.855f, 1.00f, 0.892f
        )
        for (i in backPts.indices step 2) {
            mountainBack.lineTo(wf * backPts[i], hf * backPts[i + 1])
        }
        mountainBack.lineTo(wf, hf)
        mountainBack.close()

        mountainFront.reset()
        mountainFront.moveTo(0f, hf)
        val frontPts = floatArrayOf(
            0.00f, 0.935f, 0.14f, 0.905f, 0.28f, 0.942f, 0.43f, 0.892f,
            0.57f, 0.935f, 0.72f, 0.898f, 0.86f, 0.932f, 1.00f, 0.908f
        )
        for (i in frontPts.indices step 2) {
            mountainFront.lineTo(wf * frontPts[i], hf * frontPts[i + 1])
        }
        mountainFront.lineTo(wf, hf)
        mountainFront.close()
    }

    private fun initScene(w: Int, h: Int) {
        initializedW = w
        initializedH = h
        val wf = w.toFloat()
        val hf = h.toFloat()

        // 1. Неон — узлы, пыль, импульсы
        for (i in 0 until pCount) {
            px[i] = rng.nextFloat() * wf
            py[i] = rng.nextFloat() * hf
            val ang = rng.nextFloat() * (PI * 2).toFloat()
            val spd = (12f + rng.nextFloat() * 20f) * density
            pvx[i] = cos(ang) * spd
            pvy[i] = sin(ang) * spd
            pKind[i] = when {
                i % 7 == 0 -> 2
                i % 3 == 0 -> 1
                else -> 0
            }
            pr[i] = (if (pKind[i] == 2) 3.4f + rng.nextFloat() * 1.8f else 1.8f + rng.nextFloat() * 2.0f) * density
            pPhase[i] = rng.nextFloat() * 6.283f
        }
        for (i in 0 until bCount) {
            bx[i] = rng.nextFloat() * wf
            by[i] = rng.nextFloat() * hf
            bSpd[i] = (6f + rng.nextFloat() * 14f) * density
            br[i] = (1.1f + rng.nextFloat() * 2.2f) * density
            bPhase[i] = rng.nextFloat() * 6.283f
        }
        for (i in 0 until pulseCount) {
            pulseFrom[i] = -1
            pulseTo[i] = -1
            pulseT[i] = rng.nextFloat()
            pulseSpd[i] = 0.75f + rng.nextFloat() * 0.85f
        }

        // 2. Матрица — 3 слоя глубины
        for (i in 0 until mTotal) {
            val layer = when {
                i < 24 -> 0
                i < 44 -> 1
                else -> 2
            }
            mLayer[i] = layer
            val colSpan = when (layer) {
                0 -> wf / 24f
                1 -> wf / 20f
                else -> wf / 12f
            }
            val idxInLayer = when (layer) {
                0 -> i
                1 -> i - 24
                else -> i - 44
            }
            mx[i] = (idxInLayer + 0.5f) * colSpan + (rng.nextFloat() - 0.5f) * colSpan * 0.35f
            my[i] = rng.nextFloat() * (hf + 240f * density) - 120f * density
            mSpd[i] = when (layer) {
                0 -> (42f + rng.nextFloat() * 55f) * density
                1 -> (78f + rng.nextFloat() * 90f) * density
                else -> (125f + rng.nextFloat() * 115f) * density
            }
            mLen[i] = when (layer) {
                0 -> 14 + rng.nextInt(10)
                1 -> 10 + rng.nextInt(9)
                else -> 8 + rng.nextInt(7)
            }
            mSeed[i] = rng.nextInt(5000)
        }

        // 3. Сияние — звёзды и горы
        for (i in 0 until aStarCount) {
            asx[i] = rng.nextFloat() * wf
            asy[i] = rng.nextFloat() * hf * 0.74f
            asr[i] = (0.7f + rng.nextFloat() * 1.5f) * density
            asPh[i] = rng.nextFloat() * 6.283f
        }
        buildMountainPaths(wf, hf)

        // 4. Дождь — городское боке, 3 слоя ливня, капли на стекле, брызги
        for (i in 0 until cityBokehCount) {
            cbx[i] = rng.nextFloat() * wf
            cby[i] = hf * (0.14f + rng.nextFloat() * 0.78f)
            cbr[i] = (28f + rng.nextFloat() * 68f) * density
            cbCol[i] = i % 5 // 0=amber, 1=cyan, 2=a2, 3=pink, 4=a1
            cbPh[i] = rng.nextFloat() * 6.283f
        }
        for (i in 0 until rCount) {
            val layer = when {
                i < 56 -> 0
                i < 104 -> 1
                else -> 2
            }
            rLayer[i] = layer
            rx[i] = rng.nextFloat() * (wf + 120f * density)
            ry[i] = rng.nextFloat() * hf
            rSpd[i] = when (layer) {
                0 -> (210f + rng.nextFloat() * 140f) * density
                1 -> (360f + rng.nextFloat() * 210f) * density
                else -> (540f + rng.nextFloat() * 260f) * density
            }
            rLen[i] = when (layer) {
                0 -> (9f + rng.nextFloat() * 9f) * density
                1 -> (17f + rng.nextFloat() * 14f) * density
                else -> (28f + rng.nextFloat() * 20f) * density
            }
        }
        for (i in 0 until gDropCount) {
            gdx[i] = wf * (0.04f + rng.nextFloat() * 0.92f)
            gdy[i] = rng.nextFloat() * hf
            gdr[i] = (2.4f + rng.nextFloat() * 3.6f) * density
            gdSpd[i] = (14f + rng.nextFloat() * 30f) * density
            gdWait[i] = rng.nextFloat() * 2.5f
            gdTrail[i] = 0f
        }
        for (i in 0 until ripCount) {
            ripX[i] = rng.nextFloat() * wf
            ripY[i] = hf * (0.76f + rng.nextFloat() * 0.22f)
            ripT[i] = rng.nextFloat()
            ripMax[i] = (14f + rng.nextFloat() * 18f) * density
        }

        // 5. Космос — звёзды, Млечный путь
        for (i in 0 until sFarCount) {
            sfx[i] = rng.nextFloat() * wf
            sfy[i] = rng.nextFloat() * hf
            sfr[i] = (0.55f + rng.nextFloat() * 0.85f) * density
        }
        val starPalette = intArrayOf(
            Color.WHITE, Color.parseColor("#BAE6FD"), Color.parseColor("#FDE68A"),
            Color.parseColor("#E0E7FF"), Color.parseColor("#FBCFE8")
        )
        for (i in 0 until sMidCount) {
            smx[i] = rng.nextFloat() * wf
            smy[i] = rng.nextFloat() * hf
            smr[i] = (1.0f + rng.nextFloat() * 1.4f) * density
            smPh[i] = rng.nextFloat() * 6.283f
            smCol[i] = starPalette[i % starPalette.size]
        }
        for (i in 0 until sHeroCount) {
            shx[i] = wf * (0.05f + rng.nextFloat() * 0.90f)
            shy[i] = hf * (0.04f + rng.nextFloat() * 0.90f)
            shr[i] = (1.7f + rng.nextFloat() * 1.3f) * density
            shPh[i] = rng.nextFloat() * 6.283f
            shCol[i] = starPalette[i % starPalette.size]
        }
        // Диагональная полоса Млечного пути (из нижнего-левого в верхний-правый)
        for (i in 0 until mwCount) {
            val u = rng.nextFloat()
            val spread = (rng.nextFloat() + rng.nextFloat() - 1f) * wf * 0.26f
            mwx[i] = (u * wf + spread).coerceIn(0f, wf)
            mwy[i] = ((1f - u) * hf + spread * 0.45f).coerceIn(0f, hf)
            mwr[i] = (0.5f + rng.nextFloat() * 1.15f) * density
            mwa[i] = 45 + rng.nextInt(95)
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
        ensureGlowSprites()

        val nowNs = System.nanoTime()
        val dt = if (lastFrameNs == 0L) 0.016f else ((nowNs - lastFrameNs) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
        lastFrameNs = nowNs
        elapsed += dt

        val wf = width.toFloat()
        val hf = height.toFloat()
        canvas.drawRect(0f, 0f, wf, hf, bgPaint)

        when (mode) {
            "particles" -> drawNeon(canvas, wf, hf, dt)
            "matrix" -> drawMatrix(canvas, wf, hf, dt)
            "aurora" -> drawAurora(canvas, wf, hf)
            "rain" -> drawRain(canvas, wf, hf, dt)
            "stars" -> drawCosmos(canvas, wf, hf, dt)
        }

        if (active && visibility == VISIBLE) {
            postInvalidateOnAnimation()
        }
    }

    // =========================================================================
    // 1. НЕОН — Кибер-созвездия, полигоны, импульсы по связям, кибер-сетка
    // =========================================================================
    private fun drawNeon(canvas: Canvas, wf: Float, hf: Float, dt: Float) {
        // Слой 1: объёмные неоновые облака
        val orbA = if (isLight) 76 else 108
        drawGlow(canvas, glowA1, wf * (0.18f + 0.16f * sin(elapsed * 0.31f)), hf * (0.20f + 0.09f * cos(elapsed * 0.27f)), wf * 0.68f, orbA)
        drawGlow(canvas, glowA2, wf * (0.82f + 0.14f * cos(elapsed * 0.26f)), hf * (0.76f + 0.10f * sin(elapsed * 0.33f)), wf * 0.72f, orbA)
        drawGlow(canvas, glowCyan, wf * (0.55f + 0.22f * sin(elapsed * 0.19f + 2f)), hf * (0.48f + 0.12f * cos(elapsed * 0.22f)), wf * 0.56f, orbA / 2)

        // Слой 2: перспективная кибер-сетка у нижнего горизонта
        val horY = hf * 0.62f
        val gridH = hf - horY
        val gridCol = if (isLight) accent1 else accent1
        strokePaint.strokeWidth = 0.85f * density
        val vLines = 10
        for (i in -vLines..vLines) {
            val topX = wf * 0.5f + i * (wf * 0.045f)
            val botX = wf * 0.5f + i * (wf * 0.165f)
            strokePaint.color = withAlpha(gridCol, if (isLight) 24 else 22)
            canvas.drawLine(topX, horY, botX, hf, strokePaint)
        }
        val scroll = (elapsed * 0.55f) % 1f
        for (k in 0 until 8) {
            val z = ((k + scroll) / 8f).pow(2.05f)
            val y = horY + z * gridH
            val a = (z * (if (isLight) 38f else 36f)).toInt()
            strokePaint.color = withAlpha(if (k % 2 == 0) accent1 else accent2, a)
            canvas.drawLine(0f, y, wf, y, strokePaint)
        }

        // Слой 3: дальняя светящаяся пыль-боке
        for (i in 0 until bCount) {
            by[i] -= bSpd[i] * dt
            if (by[i] < -10f) {
                by[i] = hf + 10f
                bx[i] = rng.nextFloat() * wf
            }
            val tw = 0.35f + 0.65f * (0.5f + 0.5f * sin(elapsed * 1.9f + bPhase[i]))
            val sp = if (i % 2 == 0) glowA1 else glowA2
            drawGlow(canvas, sp, bx[i], by[i], br[i] * 3.8f, (tw * (if (isLight) 90 else 115)).toInt())
        }

        // Движение узлов
        for (i in 0 until pCount) {
            px[i] += pvx[i] * dt
            py[i] += pvy[i] * dt
            if (px[i] < -20f) px[i] = wf + 20f else if (px[i] > wf + 20f) px[i] = -20f
            if (py[i] < -20f) py[i] = hf + 20f else if (py[i] > hf + 20f) py[i] = -20f
        }

        val linkDist = 118f * density
        val triDist = 102f * density
        val lineMaxA = if (isLight) 115 else 140
        var triDrawn = 0

        // Слой 4: полигональная сетка треугольников + двухслойные неоновые синапсы
        for (i in 0 until pCount) {
            for (j in i + 1 until pCount) {
                val dx = px[i] - px[j]
                val dy = py[i] - py[j]
                if (abs(dx) > linkDist || abs(dy) > linkDist) continue
                val d = hypot(dx, dy)
                if (d < linkDist) {
                    val ratio = 1f - d / linkDist
                    val col = if (pKind[i] == 1) accent2 else accent1
                    // Мягкое свечение связи
                    strokePaint.strokeWidth = (3.0f * ratio + 0.8f) * density
                    strokePaint.color = withAlpha(col, (ratio * ratio * (lineMaxA * 0.32f)).toInt())
                    canvas.drawLine(px[i], py[i], px[j], py[j], strokePaint)
                    // Чёткая сердцевина связи
                    strokePaint.strokeWidth = 1.05f * density
                    strokePaint.color = withAlpha(col, (ratio * lineMaxA).toInt())
                    canvas.drawLine(px[i], py[i], px[j], py[j], strokePaint)

                    // Полупрозрачный кристаллический треугольник (ограничиваем до 18 на кадр)
                    if (d < triDist && triDrawn < 18) {
                        for (k in j + 1 until pCount) {
                            val d2 = hypot(px[i] - px[k], py[i] - py[k])
                            if (d2 >= triDist) continue
                            val d3 = hypot(px[j] - px[k], py[j] - py[k])
                            if (d3 < triDist) {
                                val tRatio = (1f - maxOf(d, d2, d3) / triDist)
                                triPath.reset()
                                triPath.moveTo(px[i], py[i])
                                triPath.lineTo(px[j], py[j])
                                triPath.lineTo(px[k], py[k])
                                triPath.close()
                                fillPaint.color = withAlpha(col, (tRatio * (if (isLight) 28f else 26f)).toInt())
                                canvas.drawPath(triPath, fillPaint)
                                triDrawn++
                                break
                            }
                        }
                    }
                }
            }
        }

        // Слой 5: бегущие световые импульсы данных вдоль связей
        for (p in 0 until pulseCount) {
            var a = pulseFrom[p]
            var b = pulseTo[p]
            var valid = a in 0 until pCount && b in 0 until pCount && hypot(px[a] - px[b], py[a] - py[b]) < linkDist * 1.15f
            if (valid) {
                pulseT[p] += pulseSpd[p] * dt
                if (pulseT[p] >= 1f) valid = false
            }
            if (!valid) {
                val start = rng.nextInt(pCount)
                var found = -1
                for (tries in 0 until 12) {
                    val cand = (start + 1 + rng.nextInt(pCount - 1)) % pCount
                    if (hypot(px[start] - px[cand], py[start] - py[cand]) < linkDist) {
                        found = cand
                        break
                    }
                }
                if (found >= 0) {
                    pulseFrom[p] = start
                    pulseTo[p] = found
                    pulseT[p] = 0f
                    pulseSpd[p] = 0.7f + rng.nextFloat() * 0.9f
                    a = start; b = found; valid = true
                } else {
                    pulseFrom[p] = -1
                }
            }
            if (valid) {
                val t = pulseT[p]
                val ix = px[a] + (px[b] - px[a]) * t
                val iy = py[a] + (py[b] - py[a]) * t
                val tailT = (t - 0.20f).coerceAtLeast(0f)
                val tx = px[a] + (px[b] - px[a]) * tailT
                val ty = py[a] + (py[b] - py[a]) * tailT
                strokePaint.strokeWidth = 2.0f * density
                strokePaint.color = withAlpha(if (p % 2 == 0) accent1 else accent2, 215)
                canvas.drawLine(tx, ty, ix, iy, strokePaint)
                drawGlow(canvas, if (p % 2 == 0) glowA1 else glowA2, ix, iy, 11f * density, 200)
                fillPaint.color = withAlpha(Color.WHITE, 235)
                canvas.drawCircle(ix, iy, 1.8f * density, fillPaint)
            }
        }

        // Слой 6: светящиеся узлы с ореолом и пульсацией
        for (i in 0 until pCount) {
            val pulse = 0.85f + 0.25f * sin(elapsed * 2.2f + pPhase[i])
            val isAlt = pKind[i] == 1
            val isHero = pKind[i] == 2
            val col = if (isAlt) accent2 else accent1
            val glow = if (isAlt) glowA2 else glowA1
            drawGlow(canvas, glow, px[i], py[i], pr[i] * (if (isHero) 5.2f else 3.6f) * pulse, if (isLight) 125 else 155)
            if (isHero) {
                strokePaint.strokeWidth = 1.0f * density
                strokePaint.color = withAlpha(col, if (isLight) 110 else 135)
                canvas.drawCircle(px[i], py[i], pr[i] * 2.05f * pulse, strokePaint)
            }
            fillPaint.color = withAlpha(col, if (isLight) 215 else 240)
            canvas.drawCircle(px[i], py[i], pr[i] * pulse, fillPaint)
            fillPaint.color = withAlpha(Color.WHITE, if (isLight) 220 else 235)
            canvas.drawCircle(px[i], py[i], pr[i] * 0.45f, fillPaint)
        }
    }

    // =========================================================================
    // 2. МАТРИЦА — 3 слоя глубины, фосфорное свечение, радар и CRT-линии
    // =========================================================================
    private fun drawMatrix(canvas: Canvas, wf: Float, hf: Float, dt: Float) {
        // Мягкое изумрудное свечение из глубины
        drawGlow(canvas, glowEmerald, wf * 0.5f, hf * 0.42f, wf * 0.85f, 52)
        drawGlow(canvas, glowCyan, wf * 0.82f, hf * 0.16f, wf * 0.48f, 26)

        // Едва заметная цифровая микросетка
        val cell = 34f * density
        strokePaint.strokeWidth = 0.7f * density
        strokePaint.color = Color.argb(12, 16, 185, 129)
        var gx = cell
        while (gx < wf) {
            canvas.drawLine(gx, 0f, gx, hf, strokePaint)
            gx += cell
        }
        var gy = cell
        while (gy < hf) {
            canvas.drawLine(0f, gy, wf, gy, strokePaint)
            gy += cell
        }

        // Медленно скользящая полоса сканера
        val scanY = ((elapsed * 46f * density) % (hf + 140f * density)) - 70f * density
        for (band in -2..2) {
            val a = (20 - abs(band) * 6).coerceAtLeast(3)
            fillPaint.color = Color.argb(a, 52, 211, 153)
            val by = scanY + band * 12f * density
            canvas.drawRect(0f, by, wf, by + 12f * density, fillPaint)
        }

        val greenFar = Color.parseColor("#047857")
        val greenMid = Color.parseColor("#10B981")
        val greenFore = Color.parseColor("#34D399")
        val headCol = Color.parseColor("#ECFDF5")
        val tickFast = (elapsed * 9f).toInt()
        val tickSlow = (elapsed * 3.5f).toInt()

        for (i in 0 until mTotal) {
            val layer = mLayer[i]
            val stepY = when (layer) {
                0 -> 11.5f * density
                1 -> 15.5f * density
                else -> 19.5f * density
            }
            val p = if (layer == 2) textBoldPaint else textPaint
            p.textSize = when (layer) {
                0 -> 9.5f * density
                1 -> 13.0f * density
                else -> 16.5f * density
            }

            my[i] += mSpd[i] * dt
            val tailH = mLen[i] * stepY
            if (my[i] - tailH > hf + stepY) {
                my[i] = -rng.nextFloat() * hf * 0.45f
                mSpd[i] = when (layer) {
                    0 -> (42f + rng.nextFloat() * 55f) * density
                    1 -> (78f + rng.nextFloat() * 90f) * density
                    else -> (125f + rng.nextFloat() * 115f) * density
                }
                mSeed[i] = rng.nextInt(5000)
            }

            val cx = mx[i]
            val len = mLen[i]
            val headY = my[i]

            // Фосфорный ореол на головном символе переднего и среднего слоёв
            if (layer >= 1 && headY > -stepY && headY < hf + stepY) {
                val rad = if (layer == 2) 22f * density else 13f * density
                drawGlow(canvas, glowEmerald, cx, headY - stepY * 0.25f, rad, if (layer == 2) 155 else 85)
                if (layer == 2) {
                    drawGlow(canvas, glowWhite, cx, headY - stepY * 0.25f, 8.5f * density, 125)
                }
            }

            for (k in 0 until len) {
                val cy = headY - k * stepY
                if (cy < -stepY || cy > hf + stepY) continue
                val gIdx = (mSeed[i] + k * 7 + (if (k == 0) tickFast else tickSlow)) % mGlyphStrs.size
                val nearScan = abs(cy - scanY) < 42f * density
                if (k == 0) {
                    p.color = withAlpha(
                        if (layer == 0) greenFore else headCol,
                        when (layer) { 0 -> 135; 1 -> 225; else -> 255 }
                    )
                } else {
                    val ratio = 1f - k.toFloat() / len
                    val boost = if (nearScan) 42 else 0
                    // Периодическая «искра» яркого символа в хвосте
                    val glitch = (layer == 2 && ((mSeed[i] + k + tickFast) % 23 == 0))
                    if (glitch) {
                        p.color = withAlpha(headCol, (ratio * 210 + 35).toInt())
                    } else {
                        val baseCol = when (layer) { 0 -> greenFar; 1 -> greenMid; else -> greenFore }
                        val maxA = when (layer) { 0 -> 98f; 1 -> 185f; else -> 225f }
                        p.color = withAlpha(baseCol, (ratio * ratio * maxA + boost).toInt())
                    }
                }
                canvas.drawText(mGlyphStrs[gIdx], cx, cy, p)
            }
        }

        // Тонкие CRT-строки развёртки
        fillPaint.color = Color.argb(24, 0, 0, 0)
        val crtStep = (3.8f * density).coerceAtLeast(3f)
        var sy = 0f
        while (sy < hf) {
            canvas.drawRect(0f, sy, wf, sy + 1.1f * density, fillPaint)
            sy += crtStep
        }
    }

    // =========================================================================
    // 3. СИЯНИЕ — Полярное сияние шелковыми шторами, лучи, звёзды и горы
    // =========================================================================
    private fun drawAurora(canvas: Canvas, wf: Float, hf: Float) {
        // Слой 1: звёздное небо Арктики (в светлой — ледяные искорки)
        for (i in 0 until aStarCount) {
            val tw = 0.30f + 0.70f * (0.5f + 0.5f * sin(elapsed * (1.4f + (i % 5) * 0.45f) + asPh[i]))
            val starCol = if (isLight) Color.WHITE else if (i % 7 == 0) Color.parseColor("#BAE6FD") else Color.WHITE
            fillPaint.color = withAlpha(starCol, (tw * (if (isLight) 165 else 210)).toInt())
            canvas.drawCircle(asx[i], asy[i], asr[i], fillPaint)
            if (!isLight && i % 11 == 0) {
                drawGlow(canvas, glowWhite, asx[i], asy[i], asr[i] * 4.5f, (tw * 95).toInt())
            }
        }

        // Слой 2: 3 многоволновые шелковые шторы сияния с вертикальными световыми лучами
        val slices = 44
        val sliceW = wf / slices
        val colViolet = Color.parseColor("#A855F7")
        val colPink = Color.parseColor("#EC4899")
        val colEmerald = Color.parseColor("#10B981")
        val colTeal = Color.parseColor("#2DD4BF")

        drawAuroraCurtain(
            canvas, wf, hf, slices, sliceW,
            baseFrac = 0.34f, heightFrac = 0.32f,
            freq1 = 4.6f, spd1 = 0.42f, freq2 = 8.8f, spd2 = -0.31f,
            edgeCol = colPink, midCol = colViolet, topCol = accent2,
            alphaScale = if (isLight) 0.56f else 0.72f
        )
        drawAuroraCurtain(
            canvas, wf, hf, slices, sliceW,
            baseFrac = 0.47f, heightFrac = 0.38f,
            freq1 = 3.9f, spd1 = 0.56f, freq2 = 7.4f, spd2 = -0.44f,
            edgeCol = colTeal, midCol = colEmerald, topCol = accent1,
            alphaScale = if (isLight) 0.64f else 0.92f
        )
        drawAuroraCurtain(
            canvas, wf, hf, slices, sliceW,
            baseFrac = 0.61f, heightFrac = 0.30f,
            freq1 = 5.2f, spd1 = -0.48f, freq2 = 9.6f, spd2 = 0.36f,
            edgeCol = accent1, midCol = accent2, topCol = colTeal,
            alphaScale = if (isLight) 0.54f else 0.78f
        )

        // Слой 3: отражённое свечение у горизонта + силуэты арктических гор
        drawGlow(canvas, glowEmerald, wf * 0.35f, hf * 0.90f, wf * 0.68f, if (isLight) 58 else 68)
        drawGlow(canvas, glowA1, wf * 0.74f, hf * 0.88f, wf * 0.60f, if (isLight) 52 else 62)

        fillPaint.color = if (isLight) Color.argb(95, 148, 178, 214) else Color.argb(185, 7, 17, 34)
        canvas.drawPath(mountainBack, fillPaint)
        fillPaint.color = if (isLight) Color.argb(125, 118, 152, 196) else Color.argb(232, 4, 10, 22)
        canvas.drawPath(mountainFront, fillPaint)
    }

    private fun drawAuroraCurtain(
        canvas: Canvas,
        wf: Float,
        hf: Float,
        slices: Int,
        sliceW: Float,
        baseFrac: Float,
        heightFrac: Float,
        freq1: Float,
        spd1: Float,
        freq2: Float,
        spd2: Float,
        edgeCol: Int,
        midCol: Int,
        topCol: Int,
        alphaScale: Float
    ) {
        val t = elapsed
        for (i in 0 until slices) {
            val u = i.toFloat() / slices
            val x = i * sliceW
            val wave = sin(u * freq1 + t * spd1) * 0.55f +
                sin(u * freq2 + t * spd2) * 0.30f +
                cos(u * (freq1 * 1.6f) - t * spd1 * 0.7f) * 0.15f
            val baseY = hf * (baseFrac + wave * 0.085f)
            val rayShimmer = 0.42f + 0.58f * (0.5f + 0.5f * sin(u * 21f + t * 1.45f) * cos(u * 8.5f - t * 0.85f))
            val h = hf * heightFrac * (0.72f + 0.42f * rayShimmer)
            val fadeSides = sin(u * PI.toFloat()).pow(0.45f)
            val intensity = rayShimmer * fadeSides * alphaScale
            val rW = sliceW + 1.8f

            // Верхняя воздушная корона шторы
            fillPaint.color = withAlpha(topCol, (intensity * 46f).toInt())
            canvas.drawRect(x, baseY - h, x + rW, baseY - h * 0.42f, fillPaint)
            // Основное светящееся тело шторы
            fillPaint.color = withAlpha(midCol, (intensity * 82f).toInt())
            canvas.drawRect(x, baseY - h * 0.62f, x + rW, baseY - h * 0.12f, fillPaint)
            // Яркая нижняя светящаяся кромка занавеси
            fillPaint.color = withAlpha(edgeCol, (intensity * 130f).toInt())
            canvas.drawRect(x, baseY - h * 0.19f, x + rW, baseY + 4f * density, fillPaint)

            // Выразительные вертикальные световые столбы на пиках волны
            if (rayShimmer > 0.74f) {
                strokePaint.strokeWidth = 1.6f * density
                strokePaint.color = withAlpha(edgeCol, ((rayShimmer - 0.74f) * 420f * fadeSides * alphaScale).toInt())
                val rx = x + sliceW * 0.5f
                canvas.drawLine(rx, baseY, rx, baseY - h * 0.88f, strokePaint)
            }
        }
    }

    // =========================================================================
    // 4. ДОЖДЬ — Огни города (боке), мягкие зарницы, 3 слоя ливня и капли на стекле
    // =========================================================================
    private fun drawRain(canvas: Canvas, wf: Float, hf: Float, dt: Float) {
        // Слой 1: размытые огни ночного города (боке)
        for (i in 0 until cityBokehCount) {
            val breath = 0.72f + 0.28f * sin(elapsed * (0.75f + (i % 4) * 0.22f) + cbPh[i])
            val bx = cbx[i] + sin(elapsed * 0.25f + cbPh[i]) * 8f * density
            val by = cby[i]
            val sp = when (cbCol[i]) {
                0 -> glowAmber
                1 -> glowCyan
                2 -> glowA2
                3 -> glowPink
                else -> glowA1
            }
            val alpha = (breath * (if (isLight) 62f else 95f)).toInt()
            drawGlow(canvas, sp, bx, by, cbr[i], alpha)
            // Мягкое оптическое кольцо боке на крупных фонарях
            if (i % 3 == 0) {
                strokePaint.strokeWidth = 1.1f * density
                val ringC = when (cbCol[i]) {
                    0 -> Color.parseColor("#FBBF24")
                    1 -> Color.parseColor("#38BDF8")
                    3 -> Color.parseColor("#FB7185")
                    else -> accent1
                }
                strokePaint.color = withAlpha(ringC, (breath * (if (isLight) 24f else 34f)).toInt())
                canvas.drawCircle(bx, by, cbr[i] * 0.44f, strokePaint)
            }
        }

        // Слой 2: редкие мягкие зарницы в верхних облаках (деликатно, без резкой вспышки)
        lightningCd -= dt
        if (lightningCd <= 0f) {
            lightningCd = 7.2f + rng.nextFloat() * 5.8f
            lightningLife = 0.55f
        }
        if (lightningLife > 0f) {
            lightningLife -= dt
            val p = (lightningLife / 0.55f).coerceIn(0f, 1f)
            val pulse = if (p > 0.62f) (1f - (p - 0.62f) / 0.38f) else if (p > 0.35f) 0.85f else p / 0.35f
            drawGlow(canvas, glowWhite, wf * 0.65f, hf * 0.08f, wf * 0.95f, (pulse * (if (isLight) 44f else 56f)).toInt())
            drawGlow(canvas, glowCyan, wf * 0.32f, hf * 0.14f, wf * 0.78f, (pulse * (if (isLight) 36f else 48f)).toInt())
        }

        // Слой 3: 3-слойный параллакс дождя с ветром
        val slant = 0.21f
        for (i in 0 until rCount) {
            val layer = rLayer[i]
            ry[i] += rSpd[i] * dt
            rx[i] -= rSpd[i] * slant * dt
            if (ry[i] > hf + rLen[i]) {
                ry[i] = -rLen[i] - rng.nextFloat() * 48f * density
                rx[i] = rng.nextFloat() * (wf + 140f * density)
            }
            if (rx[i] < -40f * density) rx[i] = wf + 40f * density

            val x1 = rx[i]
            val y1 = ry[i]
            val x2 = x1 + rLen[i] * slant
            val y2 = y1 - rLen[i]
            val col = when {
                layer == 2 && i % 5 == 0 -> Color.WHITE
                i % 4 == 0 -> accent2
                else -> accent1
            }
            strokePaint.strokeWidth = when (layer) {
                0 -> 0.8f * density
                1 -> 1.25f * density
                else -> 1.85f * density
            }
            val a = when (layer) {
                0 -> if (isLight) 56 else 64
                1 -> if (isLight) 105 else 125
                else -> if (isLight) 155 else 185
            }
            strokePaint.color = withAlpha(col, a)
            canvas.drawLine(x1, y1, x2, y2, strokePaint)
            // Яркий блик на кончике передней капли
            if (layer == 2) {
                fillPaint.color = withAlpha(Color.WHITE, if (isLight) 145 else 175)
                canvas.drawCircle(x1, y1, 1.15f * density, fillPaint)
            }
        }

        // Слой 4: стекающие капли конденсата на стекле с бликом и влажным следом
        for (i in 0 until gDropCount) {
            if (gdWait[i] > 0f) {
                gdWait[i] -= dt
            } else {
                val dy = gdSpd[i] * dt
                gdy[i] += dy
                gdx[i] += sin(elapsed * 2.5f + i) * 3.5f * density * dt
                gdTrail[i] = (gdTrail[i] + dy * 0.7f).coerceAtMost(54f * density)
                if (rng.nextFloat() < 0.012f) {
                    gdWait[i] = 0.5f + rng.nextFloat() * 1.9f
                }
            }
            if (gdy[i] > hf + 24f * density) {
                gdy[i] = -rng.nextFloat() * 60f * density
                gdx[i] = wf * (0.04f + rng.nextFloat() * 0.92f)
                gdTrail[i] = 0f
                gdWait[i] = rng.nextFloat() * 1.5f
            }

            val cx = gdx[i]
            val cy = gdy[i]
            val r = gdr[i]
            // Тонкий влажный след за каплей
            if (gdTrail[i] > 4f * density) {
                strokePaint.strokeWidth = r * 0.65f
                strokePaint.color = withAlpha(if (isLight) Color.WHITE else accent1, if (isLight) 42 else 30)
                canvas.drawLine(cx, cy - r, cx, cy - r - gdTrail[i], strokePaint)
            }
            // Тело капли (линза)
            tmpRect.set(cx - r * 0.85f, cy - r * 1.15f, cx + r * 0.85f, cy + r * 1.15f)
            fillPaint.color = if (isLight) Color.argb(65, 255, 255, 255) else Color.argb(56, 186, 230, 253)
            canvas.drawOval(tmpRect, fillPaint)
            strokePaint.strokeWidth = 0.85f * density
            strokePaint.color = if (isLight) Color.argb(95, 100, 116, 139) else Color.argb(95, 186, 230, 253)
            canvas.drawOval(tmpRect, strokePaint)
            // Верхний световой блик + нижняя каустика
            fillPaint.color = Color.argb(if (isLight) 225 else 210, 255, 255, 255)
            canvas.drawCircle(cx - r * 0.28f, cy - r * 0.36f, r * 0.28f, fillPaint)
            fillPaint.color = withAlpha(accent1, if (isLight) 115 else 155)
            canvas.drawCircle(cx + r * 0.14f, cy + r * 0.52f, r * 0.22f, fillPaint)
        }

        // Слой 5: круги от брызг в нижней части экрана
        strokePaint.strokeWidth = 1.0f * density
        for (i in 0 until ripCount) {
            ripT[i] += dt * 0.62f
            if (ripT[i] >= 1f) {
                ripT[i] = 0f
                ripX[i] = rng.nextFloat() * wf
                ripY[i] = hf * (0.76f + rng.nextFloat() * 0.22f)
            }
            val t = ripT[i]
            val rxRad = ripMax[i] * t
            val ryRad = rxRad * 0.34f
            val a = ((1f - t) * (1f - t) * (if (isLight) 92f else 108f)).toInt()
            strokePaint.color = withAlpha(accent1, a)
            tmpRect.set(ripX[i] - rxRad, ripY[i] - ryRad, ripX[i] + rxRad, ripY[i] + ryRad)
            canvas.drawOval(tmpRect, strokePaint)
        }
    }

    // =========================================================================
    // 5. КОСМОС — Туманность, Млечный путь, планета с кольцом, 3 слоя звёзд и метеоры
    // =========================================================================
    private fun drawCosmos(canvas: Canvas, wf: Float, hf: Float, dt: Float) {
        // Слой 1: объёмные космические туманности вдоль диагонали Млечного пути
        val breath1 = 0.86f + 0.14f * sin(elapsed * 0.35f)
        val breath2 = 0.86f + 0.14f * cos(elapsed * 0.28f + 1.2f)
        drawGlow(canvas, glowViolet, wf * 0.22f, hf * 0.78f, wf * 0.72f, (92 * breath1).toInt())
        drawGlow(canvas, glowCyan, wf * 0.52f, hf * 0.50f, wf * 0.66f, (72 * breath2).toInt())
        drawGlow(canvas, glowPink, wf * 0.36f, hf * 0.64f, wf * 0.48f, (58 * breath1).toInt())
        drawGlow(canvas, glowA2, wf * 0.76f, hf * 0.28f, wf * 0.62f, (76 * breath2).toInt())
        drawGlow(canvas, glowAmber, wf * 0.44f, hf * 0.56f, wf * 0.32f, (36 * breath1).toInt())

        // Слой 2: звёздная пыль Млечного пути
        for (i in 0 until mwCount) {
            fillPaint.color = Color.argb(mwa[i], 216, 232, 255)
            canvas.drawCircle(mwx[i], mwy[i], mwr[i], fillPaint)
        }

        // Слой 3: далёкая планета с кольцом в правом верхнем углу
        val plX = wf * 0.80f + sin(elapsed * 0.15f) * 3f * density
        val plY = hf * 0.19f + cos(elapsed * 0.12f) * 2.5f * density
        val plR = min(wf, hf) * 0.135f
        // Атмосферное гало планеты
        drawGlow(canvas, glowA1, plX - plR * 0.25f, plY - plR * 0.20f, plR * 2.15f, 108)
        drawGlow(canvas, glowA2, plX + plR * 0.20f, plY + plR * 0.25f, plR * 1.75f, 54)

        // Задняя дуга кольца планеты (180..360 градусов)
        canvas.save()
        canvas.rotate(-22f, plX, plY)
        ringRect.set(plX - plR * 2.15f, plY - plR * 0.44f, plX + plR * 2.15f, plY + plR * 0.44f)
        strokePaint.strokeWidth = plR * 0.18f
        strokePaint.color = withAlpha(accent1, 46)
        canvas.drawArc(ringRect, 185f, 170f, false, strokePaint)
        strokePaint.strokeWidth = plR * 0.06f
        strokePaint.color = Color.argb(82, 224, 242, 254)
        canvas.drawArc(ringRect, 185f, 170f, false, strokePaint)
        canvas.restore()

        // Сфера планеты + солнечный серп на краю
        canvas.drawCircle(plX, plY, plR, planetPaint)
        strokePaint.strokeWidth = 1.6f * density
        strokePaint.color = withAlpha(accent1, 145)
        tmpRect.set(plX - plR, plY - plR, plX + plR, plY + plR)
        canvas.drawArc(tmpRect, 165f, 118f, false, strokePaint)

        // Передняя дуга кольца планеты (0..180 градусов)
        canvas.save()
        canvas.rotate(-22f, plX, plY)
        strokePaint.strokeWidth = plR * 0.20f
        strokePaint.color = withAlpha(accent1, 74)
        canvas.drawArc(ringRect, 5f, 170f, false, strokePaint)
        strokePaint.strokeWidth = plR * 0.065f
        strokePaint.color = Color.argb(135, 240, 249, 255)
        canvas.drawArc(ringRect, 8f, 164f, false, strokePaint)
        canvas.restore()

        // Слой 4: дальние звёзды
        for (i in 0 until sFarCount) {
            sfy[i] += 2.2f * density * dt
            if (sfy[i] > hf + 4f) { sfy[i] = -4f; sfx[i] = rng.nextFloat() * wf }
            fillPaint.color = Color.argb(120 + (i % 75), 232, 242, 255)
            canvas.drawCircle(sfx[i], sfy[i], sfr[i], fillPaint)
        }

        // Слой 5: средние цветные мерцающие звёзды
        for (i in 0 until sMidCount) {
            smy[i] += (4.5f + smr[i] * 1.4f) * dt
            if (smy[i] > hf + 6f) { smy[i] = -6f; smx[i] = rng.nextFloat() * wf }
            val tw = 0.35f + 0.65f * (0.5f + 0.5f * sin(elapsed * (1.7f + (i % 5) * 0.45f) + smPh[i]))
            fillPaint.color = withAlpha(smCol[i], (tw * 235).toInt())
            canvas.drawCircle(smx[i], smy[i], smr[i], fillPaint)
        }

        // Слой 6: яркие главные звёзды с ореолом и 4-лучевыми дифракционными крестами
        strokePaint.strokeWidth = 1.0f * density
        for (i in 0 until sHeroCount) {
            shy[i] += 6.5f * density * dt
            if (shy[i] > hf + 16f) { shy[i] = -16f; shx[i] = wf * (0.05f + rng.nextFloat() * 0.90f) }
            val tw = 0.52f + 0.48f * sin(elapsed * (2.1f + (i % 4) * 0.55f) + shPh[i])
            val x = shx[i]; val y = shy[i]; val r = shr[i]
            drawGlow(canvas, if (i % 3 == 0) glowA1 else glowWhite, x, y, r * 6.0f * tw, (tw * 155).toInt())
            val spike = r * (3.6f + 2.4f * tw)
            strokePaint.color = withAlpha(shCol[i], (tw * 185).toInt())
            canvas.drawLine(x - spike, y, x + spike, y, strokePaint)
            canvas.drawLine(x, y - spike, x, y + spike, strokePaint)
            fillPaint.color = withAlpha(Color.WHITE, (tw * 250).toInt())
            canvas.drawCircle(x, y, r * 0.85f, fillPaint)
        }

        // Слой 7: 2 независимых метеора с огненным хвостом и искрами
        for (m in 0 until meteorCount) {
            metCd[m] -= dt
            if (metCd[m] <= 0f) {
                metCd[m] = 3.0f + rng.nextFloat() * 4.2f
                metMaxLife[m] = 0.72f + rng.nextFloat() * 0.35f
                metLife[m] = metMaxLife[m]
                metX[m] = wf * (0.28f + rng.nextFloat() * 0.70f)
                metY[m] = hf * (0.03f + rng.nextFloat() * 0.36f)
                val spd = (420f + rng.nextFloat() * 190f) * density
                val ang = 2.42f + rng.nextFloat() * 0.28f // диагонально вниз-влево
                metVx[m] = cos(ang) * spd
                metVy[m] = sin(ang) * spd
            }
            if (metLife[m] > 0f) {
                metLife[m] -= dt
                metX[m] += metVx[m] * dt
                metY[m] += metVy[m] * dt
                val p = (metLife[m] / metMaxLife[m]).coerceIn(0f, 1f)
                val al = (sin(p * PI.toFloat()).coerceIn(0f, 1f) * 245f).toInt()
                val tailScale = 0.16f + 0.08f * p
                val tx = metX[m] - metVx[m] * tailScale
                val ty = metY[m] - metVy[m] * tailScale
                // Широкий светящийся шлейф
                strokePaint.strokeWidth = 4.2f * density
                strokePaint.color = withAlpha(if (m == 0) accent1 else accent2, al / 3)
                canvas.drawLine(metX[m], metY[m], tx, ty, strokePaint)
                // Яркое белое ядро шлейфа
                strokePaint.strokeWidth = 1.6f * density
                strokePaint.color = withAlpha(Color.WHITE, al)
                canvas.drawLine(metX[m], metY[m], metX[m] - metVx[m] * tailScale * 0.68f, metY[m] - metVy[m] * tailScale * 0.68f, strokePaint)
                // Ореол и голова метеора
                drawGlow(canvas, if (m == 0) glowA1 else glowWhite, metX[m], metY[m], 14f * density, al)
                fillPaint.color = withAlpha(Color.WHITE, al)
                canvas.drawCircle(metX[m], metY[m], 2.2f * density, fillPaint)
                // Слетающие искры вдоль хвоста
                for (sp in 1..4) {
                    val f = sp * 0.20f
                    val jitter = sin(elapsed * 28f + sp * 3.1f + m) * 2.8f * density
                    val sx = metX[m] - metVx[m] * tailScale * f + jitter
                    val sy = metY[m] - metVy[m] * tailScale * f - jitter * 0.6f
                    fillPaint.color = withAlpha(Color.parseColor("#FDE68A"), (al * (1f - f)).toInt())
                    canvas.drawCircle(sx, sy, (1.3f - f * 0.6f) * density, fillPaint)
                }
            }
        }
    }
}

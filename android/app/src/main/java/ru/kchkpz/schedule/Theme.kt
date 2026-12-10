package ru.kchkpz.schedule

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import kotlin.math.max
import kotlin.math.min

/**
 * Карточка темы «Тёмная»: глубокий чёрный фон со скруглением и тонким сплошным контуром без точек.
 */
class DottedFrameDrawable(
    private val fillColor: Int,
    private val strokeColor: Int,
    private val radiusDp: Float,
    private val density: Float,
    private val strokeWidthDp: Float = 1.1f
) : Drawable() {
    private val safeDensity = density.coerceAtLeast(1f)
    val cornerRadiusPx: Float get() = radiusDp * safeDensity

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = fillColor
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = strokeWidthDp * safeDensity
        color = strokeColor
    }
    private val rect = RectF()

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.width() <= 2 || b.height() <= 2) return
        val maxR = min(b.width(), b.height()) / 2f
        val r = cornerRadiusPx.coerceIn(0f, maxR)
        rect.set(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat())
        canvas.drawRoundRect(rect, r, r, fillPaint)
        val o = (strokeWidthDp * 0.5f) * safeDensity
        if (strokeColor != 0 && b.width() > o * 2f && b.height() > o * 2f) {
            rect.set(b.left + o, b.top + o, b.right - o, b.bottom - o)
            val or = (r - o).coerceAtLeast(0f)
            canvas.drawRoundRect(rect, or, or, strokePaint)
        }
    }

    override fun getOutline(outline: Outline) {
        val b = bounds
        if (b.width() <= 0 || b.height() <= 0) {
            outline.setRect(0, 0, 0, 0)
            outline.alpha = 0f
            return
        }
        val r = cornerRadiusPx.coerceIn(0f, min(b.width(), b.height()) / 2f)
        outline.setRoundRect(b, r)
        outline.alpha = if (Color.alpha(fillColor) >= 250) 1f else (Color.alpha(fillColor) / 255f).coerceIn(0f, 1f)
    }

    override fun setAlpha(alpha: Int) {
        val a = alpha.coerceIn(0, 255)
        fillPaint.alpha = (Color.alpha(fillColor) * a) / 255
        strokePaint.alpha = (Color.alpha(strokeColor) * a) / 255
    }

    override fun setColorFilter(cf: ColorFilter?) {
        fillPaint.colorFilter = cf
        strokePaint.colorFilter = cf
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/**
 * Apple iOS 26 «Liquid Glass»: прозрачное кристаллическое тело с диагональным градиентом,
 * преломляющий спекулярный кант (светлый верх-лево -> холодный голубой низ-право),
 * изогнутый верхний блик, мягкая нижняя глубина и (для активной пары) призматическое свечение.
 * Всё рисуется через drawRoundRect с шейдерами — без clipPath, поэтому края сглажены и на HW-канвасе.
 */
class LiquidGlassDrawable(
    private val radiusDp: Float,
    density: Float,
    private val kind: Kind = Kind.CARD,
    private val tint: Int = 0,
    private val rimStrength: Float = 1f,
    private val light: Boolean = false
) : Drawable() {
    enum class Kind { CARD, RAISED, PILL, TAB, NOW, NEXT, PAST, MODAL, DOCK }

    private val d = density.coerceAtLeast(1f)
    val cornerRadiusPx: Float get() = radiusDp * d

    private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; isDither = true }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; isDither = true }
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; isDither = true }
    private val depthPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; isDither = true }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val innerRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val rect = RectF()
    private val sheenMatrix = Matrix()
    private var alphaMul = 255
    private var baseColor = 0
    private var hasGlow = false

    private val rimW = (if (kind == Kind.NOW) 1.4f else if (kind == Kind.TAB) 1.2f else 1.15f) * d
    private val innerW = 0.8f * d

    private fun a(f: Float, r: Int, g: Int, b: Int): Int =
        Color.argb((f.coerceIn(0f, 1f) * 255f).toInt(), r, g, b)

    private fun a(f: Float, rgb: Int): Int = a(f, Color.red(rgb), Color.green(rgb), Color.blue(rgb))

    /** Подмешивает оттенок акцента к холодному голубому стеклу (для NEXT / пилюль / акцентных кантов). */
    private fun mixRgb(c1: Int, c2: Int, t: Float): Int {
        val k = t.coerceIn(0f, 1f)
        return Color.rgb(
            (Color.red(c1) + (Color.red(c2) - Color.red(c1)) * k).toInt(),
            (Color.green(c1) + (Color.green(c2) - Color.green(c1)) * k).toInt(),
            (Color.blue(c1) + (Color.blue(c2) - Color.blue(c1)) * k).toInt()
        )
    }

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        rebuild(bounds)
    }

    private fun rebuild(b: Rect) {
        if (b.width() <= 0 || b.height() <= 0) return
        val l = b.left.toFloat(); val t = b.top.toFloat()
        val r = b.right.toFloat(); val btm = b.bottom.toFloat()
        val w = r - l; val h = btm - t
        val ice = Color.rgb(147, 210, 255)
        val tintRgb = if (tint != 0) Color.rgb(Color.red(tint), Color.green(tint), Color.blue(tint)) else ice
        val bodyK = when (kind) {
            Kind.PAST -> 0.55f
            Kind.MODAL -> 0.70f
            Kind.DOCK -> 0.75f
            Kind.RAISED, Kind.PILL -> 0.88f
            else -> 1f
        }

        // 0. Подложка: глубокий тёмный дымчатый обсидиан в тёмной теме или кристальное матовое белое стекло в светлой.
        baseColor = if (light) {
            when (kind) {
                Kind.MODAL -> a(0.92f, 244, 249, 255)
                Kind.DOCK -> a(0.84f, 238, 246, 255)
                Kind.PAST -> a(0.36f, 255, 255, 255)
                Kind.TAB -> a(0.82f, 255, 255, 255)
                Kind.NOW -> a(0.76f, 240, 249, 255)
                else -> a(0.58f, 255, 255, 255)
            }
        } else {
            when (kind) {
                Kind.MODAL -> a(0.95f, 8, 12, 22)
                Kind.DOCK -> a(0.90f, 6, 9, 16)
                Kind.PAST -> a(0.46f, 6, 9, 18)
                Kind.TAB -> a(0.76f, 18, 34, 58)
                Kind.NOW -> a(0.78f, 10, 22, 42)
                else -> a(0.68f, 8, 12, 22)
            }
        }

        // 1. Многоступенчатое диагональное прозрачное тело.
        val bodyCols = if (light) {
            when (kind) {
                Kind.NOW -> intArrayOf(a(0.68f, 255, 255, 255), a(0.45f, 224, 242, 254), a(0.52f, 199, 210, 254))
                Kind.TAB -> intArrayOf(a(0.86f, 255, 255, 255), a(0.62f, 240, 249, 255), a(0.70f, 219, 234, 254))
                else -> intArrayOf(a(0.54f * bodyK, 255, 255, 255), a(0.30f * bodyK, 235, 246, 255), a(0.40f * bodyK, 219, 234, 254))
            }
        } else when (kind) {
            Kind.NOW -> intArrayOf(a(0.38f, 20, 56, 98), a(0.28f, 14, 34, 66), a(0.40f, 24, 30, 72))
            Kind.TAB -> intArrayOf(a(0.42f, 30, 62, 102), a(0.32f, 18, 40, 72), a(0.40f, 24, 48, 86))
            Kind.NEXT, Kind.PILL -> if (tint != 0) intArrayOf(
                a(0.24f * bodyK, mixRgb(Color.rgb(24, 36, 58), tintRgb, 0.22f)),
                a(0.18f * bodyK, Color.rgb(12, 18, 32)),
                a(0.28f * bodyK, mixRgb(Color.rgb(16, 26, 46), tintRgb, 0.30f))
            ) else intArrayOf(a(0.24f * bodyK, 28, 40, 64), a(0.18f * bodyK, 12, 18, 32), a(0.26f * bodyK, 18, 28, 48))
            else -> intArrayOf(a(0.22f * bodyK, 26, 38, 60), a(0.16f * bodyK, 11, 16, 28), a(0.24f * bodyK, 16, 24, 42))
        }
        bodyPaint.shader = LinearGradient(l, t, r, btm, bodyCols, floatArrayOf(0f, 0.52f, 1f), Shader.TileMode.CLAMP)

        // 1b. Призматическое внутреннее свечение активной пары.
        hasGlow = kind == Kind.NOW || kind == Kind.TAB
        if (hasGlow) {
            val gr = (maxOf(w, h) * 0.62f).coerceAtLeast(1f)
            glowPaint.shader = RadialGradient(
                l + w * 0.14f, t + h * 0.18f, gr,
                intArrayOf(
                    a(if (light) 0.22f else if (kind == Kind.NOW) 0.14f else 0.08f, 56, 189, 248),
                    a(if (light) 0.08f else 0.05f, 99, 102, 241),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP
            )
        } else glowPaint.shader = null

        // 3. Изогнутая верхняя спекулярная полоса (эллипс от верхней кромки, ~28% высоты).
        val sheenH = (h * 0.28f).coerceIn(minOf(h * 0.45f, 9f * d), 72f * d).coerceAtLeast(1f)
        val sheenA = if (light) 0.42f else when (kind) {
            Kind.NOW, Kind.TAB -> 0.12f
            Kind.PAST -> 0.04f
            Kind.MODAL, Kind.DOCK -> 0.06f
            else -> 0.08f
        }
        val sheen = RadialGradient(
            0f, 0f, 100f,
            intArrayOf(a(sheenA, 255, 255, 255), a(sheenA * 0.45f, 255, 255, 255), Color.TRANSPARENT),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP
        )
        sheenMatrix.reset()
        sheenMatrix.setScale((w * 0.78f) / 100f, (sheenH * 1.3f) / 100f)
        sheenMatrix.postTranslate(l + w * 0.42f, t - sheenH * 0.3f)
        sheen.setLocalMatrix(sheenMatrix)
        sheenPaint.shader = sheen

        // 3b. Мягкая нижняя глубина.
        val depthH = (h * 0.24f).coerceIn(1f, 48f * d)
        depthPaint.shader = LinearGradient(
            0f, btm - depthH, 0f, btm,
            intArrayOf(Color.TRANSPARENT, if (light) a(0.08f, 30, 64, 175) else a(if (kind == Kind.PAST) 0.12f else 0.24f, 0, 4, 14)),
            null, Shader.TileMode.CLAMP
        )

        // 2. Фирменный преломляющий кант: деликатный блик верх-лево -> прозрачная середина -> сапфировый низ-право.
        val rk = rimStrength.coerceIn(0f, 1.4f) * (if (kind == Kind.PAST) 0.55f else 1f)
        val rimCols = if (light) {
            when (kind) {
                Kind.NOW -> intArrayOf(a(0.95f, 2, 132, 199), a(0.92f, 255, 255, 255), a(0.85f, 99, 102, 241))
                Kind.TAB -> intArrayOf(a(0.95f, 255, 255, 255), a(0.55f, 56, 189, 248), a(0.72f, 99, 102, 241))
                else -> intArrayOf(a(0.92f * rk, 255, 255, 255), a(0.32f * rk, 14, 165, 233), a(0.45f * rk, 59, 130, 246))
            }
        } else when (kind) {
            Kind.NOW -> intArrayOf(a(0.68f, 56, 189, 248), a(0.32f, 255, 255, 255), a(0.52f, 99, 102, 241))
            Kind.TAB -> intArrayOf(a(0.46f, 147, 210, 255), a(0.18f, 255, 255, 255), a(0.36f, 56, 189, 248))
            else -> intArrayOf(a(0.28f * rk, 255, 255, 255), a(0.08f * rk, 255, 255, 255), a((if (tint != 0) 0.42f else 0.24f) * rk, tintRgb))
        }
        rimPaint.strokeWidth = rimW
        rimPaint.shader = LinearGradient(l, t, r, btm, rimCols, floatArrayOf(0f, 0.48f, 1f), Shader.TileMode.CLAMP)

        // 2b. Внутренний тонкий отблеск (двойная кромка толщины стекла).
        innerRimPaint.strokeWidth = innerW
        innerRimPaint.shader = LinearGradient(
            l, t, r, btm,
            intArrayOf(a((if (light) 0.14f else 0.06f) * rk.coerceAtMost(1f), 255, 255, 255), Color.TRANSPARENT, a((if (light) 0.16f else 0.08f) * rk.coerceAtMost(1f), 147, 210, 255)),
            floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP
        )
        applyAlpha()
    }

    private fun applyAlpha() {
        val m = alphaMul
        basePaint.color = Color.argb((Color.alpha(baseColor) * m) / 255, Color.red(baseColor), Color.green(baseColor), Color.blue(baseColor))
        bodyPaint.alpha = m
        glowPaint.alpha = m
        sheenPaint.alpha = m
        depthPaint.alpha = m
        rimPaint.alpha = m
        innerRimPaint.alpha = m
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.width() <= 2 || b.height() <= 2) return
        if (bodyPaint.shader == null) rebuild(b)
        val maxR = min(b.width(), b.height()) / 2f
        val rad = cornerRadiusPx.coerceIn(0f, maxR)
        rect.set(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat())

        if (Color.alpha(baseColor) > 0) canvas.drawRoundRect(rect, rad, rad, basePaint)
        canvas.drawRoundRect(rect, rad, rad, bodyPaint)
        if (hasGlow) canvas.drawRoundRect(rect, rad, rad, glowPaint)
        canvas.drawRoundRect(rect, rad, rad, depthPaint)
        canvas.drawRoundRect(rect, rad, rad, sheenPaint)

        if (kind == Kind.DOCK && rad < 1f) {
            // Полноширинный док: только верхняя световая кромка.
            val y = b.top + rimW * 0.5f
            canvas.drawLine(rect.left, y, rect.right, y, rimPaint)
            return
        }
        val o = rimW * 0.5f
        if (b.width() > o * 4f && b.height() > o * 4f) {
            rect.set(b.left + o, b.top + o, b.right - o, b.bottom - o)
            val ro = (rad - o).coerceAtLeast(0f)
            canvas.drawRoundRect(rect, ro, ro, rimPaint)
            val io = rimW + innerW * 0.5f + 0.4f * d
            if (b.width() > io * 4f && b.height() > io * 4f) {
                rect.set(b.left + io, b.top + io, b.right - io, b.bottom - io)
                val ri = (rad - io).coerceAtLeast(0f)
                canvas.drawRoundRect(rect, ri, ri, innerRimPaint)
            }
        }
    }

    override fun getOutline(outline: Outline) {
        val b = bounds
        if (b.width() <= 0 || b.height() <= 0) {
            outline.setRect(0, 0, 0, 0)
            outline.alpha = 0f
            return
        }
        val r = cornerRadiusPx.coerceIn(0f, min(b.width(), b.height()) / 2f)
        outline.setRoundRect(b, r)
        outline.alpha = when (kind) {
            Kind.MODAL, Kind.DOCK -> 0.9f
            else -> 0.18f
        }
    }

    override fun setAlpha(alpha: Int) {
        alphaMul = alpha.coerceIn(0, 255)
        applyAlpha()
        invalidateSelf()
    }

    override fun getAlpha(): Int = alphaMul

    override fun setColorFilter(cf: ColorFilter?) {
        basePaint.colorFilter = cf
        bodyPaint.colorFilter = cf
        glowPaint.colorFilter = cf
        sheenPaint.colorFilter = cf
        depthPaint.colorFilter = cf
        rimPaint.colorFilter = cf
        innerRimPaint.colorFilter = cf
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

data class AccentSpec(
    val name: String,
    val primary: Int,
    val secondary: Int,
    val lightModeText: Int,
    val softTextDark: Int
)

/**
 * Дизайн-система v2.0 (матовый графит в тёмной / тёплая бумага в светлой теме).
 * Без межцветовых градиентов, без неоновых ореолов: глубина строится шагами поверхностей и тонкими 1px-линиями.
 */
data class Palette(
    val light: Boolean,
    val accentIdx: Int, // 0..4 пресеты, -1 = свой цвет
    val widgetBucket: Int, // 0..4 ближайший пресет для XML-рамок виджета
    val spec: AccentSpec,
    val hasLiveBg: Boolean = false,
    val isGlass: Boolean = false,
    val isMySchool: Boolean = false
) {
    val bg: Int = when {
        isMySchool -> Color.BLACK
        isGlass && light -> Color.parseColor("#EEF6FF")
        isGlass -> Color.parseColor("#030509")
        light -> Color.parseColor("#F5F5F4")
        else -> Color.parseColor("#0B0B0D")
    }
    val surface: Int = when {
        isMySchool -> Color.BLACK
        isGlass && light -> Color.parseColor("#BAFFFFFF")
        isGlass -> Color.parseColor("#A80C111E")
        light -> Color.parseColor("#FFFFFF")
        else -> Color.parseColor("#141417")
    }
    val modalSurface: Int = when {
        isMySchool -> Color.BLACK
        isGlass && light -> Color.parseColor("#F4F8FCFF")
        isGlass -> Color.parseColor("#F4080D18")
        else -> surface
    }
    val surfaceRaised: Int = when {
        isMySchool -> Color.parseColor("#0A0A0A")
        isGlass && light -> Color.parseColor("#99FFFFFF")
        isGlass -> Color.parseColor("#A6141C2E")
        light -> Color.parseColor("#ECECE9")
        else -> Color.parseColor("#1D1D22")
    }
    val tabActiveBg: Int = when {
        isMySchool -> Color.WHITE
        isGlass && light -> Color.parseColor("#EBFFFFFF")
        isGlass -> Color.parseColor("#BD1A2F4E")
        light -> Color.parseColor("#FFFFFF")
        else -> Color.parseColor("#26262C")
    }
    val dockBg: Int = when {
        isMySchool -> Color.BLACK
        isGlass && light -> Color.parseColor("#E6F4FAFF")
        isGlass -> Color.parseColor("#EB060912")
        hasLiveBg && light -> Color.parseColor("#E8FFFFFF")
        hasLiveBg -> Color.parseColor("#DF111114")
        light -> Color.parseColor("#F7FFFFFF")
        else -> Color.parseColor("#F5111114")
    }
    val surfaceSoft: Int = when {
        isMySchool -> Color.BLACK
        isGlass && light -> Color.parseColor("#ADFFFFFF")
        isGlass -> Color.parseColor("#9E0C111E")
        hasLiveBg && light -> Color.parseColor("#CCFFFFFF")
        hasLiveBg -> Color.parseColor("#B8141417")
        light -> Color.parseColor("#FFFFFF")
        else -> Color.parseColor("#141417")
    }
    val surfacePast: Int = when {
        isMySchool -> Color.parseColor("#8C000000")
        isGlass && light -> Color.parseColor("#78FFFFFF")
        isGlass -> Color.parseColor("#73080C16")
        hasLiveBg && light -> Color.parseColor("#88FFFFFF")
        hasLiveBg -> Color.parseColor("#70141417")
        light -> Color.parseColor("#99FFFFFF")
        else -> Color.parseColor("#8C141417")
    }
    val badgeBg: Int = when {
        isMySchool -> Color.parseColor("#101010")
        isGlass && light -> Color.parseColor("#8CFFFFFF")
        isGlass -> Color.parseColor("#B3131C2E")
        light -> Color.parseColor("#F0F0ED")
        else -> Color.parseColor("#1D1D22")
    }
    val border: Int = when {
        isMySchool -> Color.parseColor("#78FFFFFF")
        isGlass && light -> Color.parseColor("#B8FFFFFF")
        isGlass -> Color.parseColor("#2EFFFFFF")
        hasLiveBg && light -> Color.parseColor("#2018181B")
        hasLiveBg -> Color.parseColor("#22FFFFFF")
        light -> Color.parseColor("#1418181B")
        else -> Color.parseColor("#17FFFFFF")
    }
    val borderSoft: Int = when {
        isMySchool -> Color.parseColor("#52FFFFFF")
        isGlass && light -> Color.parseColor("#220F172A")
        isGlass -> Color.parseColor("#1CFFFFFF")
        light -> Color.parseColor("#0D18181B")
        else -> Color.parseColor("#0FFFFFFF")
    }
    val divider: Int = when {
        isMySchool -> Color.parseColor("#38FFFFFF")
        isGlass && light -> Color.parseColor("#180F172A")
        isGlass -> Color.parseColor("#1E94A3B8")
        light -> Color.parseColor("#1218181B")
        else -> Color.parseColor("#14FFFFFF")
    }

    val isMonoDark: Boolean = isMySchool && accentIdx == 4

    val accent: Int = when {
        isMonoDark -> Color.WHITE
        light -> spec.lightModeText
        else -> spec.primary
    }
    val accentRaw: Int = if (isMonoDark) Color.WHITE else spec.primary
    val accent2: Int = if (isMonoDark) Color.parseColor("#D4D4D8") else spec.secondary
    val accentTime: Int = when {
        isMonoDark -> Color.WHITE
        light -> spec.lightModeText
        else -> spec.softTextDark
    }
    val onAccent: Int = if (luminance(accent) > 0.56f) Color.BLACK else Color.WHITE

    val primaryFill: Int = when {
        isMySchool -> accent
        isGlass && !light -> Color.parseColor("#1E3A5F")
        light -> Color.parseColor("#0F172A")
        else -> Color.parseColor("#F4F4F5")
    }
    val primaryFg: Int = if (isMySchool) onAccent else if (light) Color.WHITE else if (isGlass) Color.parseColor("#F8FAFC") else Color.parseColor("#0B0B0D")

    val text: Int = when {
        isMySchool -> Color.WHITE
        light -> Color.parseColor("#18181B")
        isGlass -> Color.parseColor("#FFFFFF")
        else -> Color.parseColor("#F4F4F5")
    }
    val text2: Int = when {
        isMySchool -> Color.argb(195, 255, 255, 255)
        light -> Color.parseColor("#52525B")
        isGlass -> Color.parseColor("#E2EEFF")
        else -> Color.parseColor("#A1A1AA")
    }
    val muted: Int = when {
        isMySchool -> Color.argb(145, 255, 255, 255)
        light -> Color.parseColor("#71717A")
        isGlass -> Color.parseColor("#9AB6D8")
        else -> Color.parseColor("#7E7E88")
    }
    val dim: Int = when {
        isMySchool -> Color.argb(105, 255, 255, 255)
        light -> Color.parseColor("#A1A1AA")
        isGlass -> Color.parseColor("#86A2C4")
        else -> Color.parseColor("#52525B")
    }
    val faded: Int = when {
        isMySchool -> Color.argb(72, 255, 255, 255)
        light -> Color.parseColor("#D4D4D8")
        isGlass -> Color.parseColor("#66809F")
        else -> Color.parseColor("#3F3F46")
    }
    val track: Int = if (isMySchool) Color.argb(46, 255, 255, 255) else if (light) Color.parseColor("#1418181B") else if (isGlass) Color.parseColor("#26E0F2FF") else Color.parseColor("#1AFFFFFF")
    val switchOffTrack: Int = if (isMySchool) Color.argb(60, 255, 255, 255) else if (light) Color.parseColor("#D4D4D8") else if (isGlass) Color.parseColor("#33DCEBFF") else Color.parseColor("#2E2E35")

    fun accentAlpha(alphaByte: Int): Int =
        Color.argb(alphaByte.coerceIn(0, 255), Color.red(accent), Color.green(accent), Color.blue(accent))

    // --- Ресурсы для RemoteViews (виджета) ---
    val widgetBgRes: Int get() = if (light) R.drawable.widget_bg_light else R.drawable.widget_bg
    val widgetBorderRes: Int get() = when {
        isGlass && !light -> R.drawable.widget_border_glass
        light -> R.drawable.widget_border_light
        else -> R.drawable.widget_border
    }
    val cardBgRes: Int get() = when {
        isGlass && !light -> R.drawable.card_bg_glass
        light -> R.drawable.card_bg_light
        else -> R.drawable.card_bg
    }
    val cardPastRes: Int get() = when {
        isGlass && !light -> R.drawable.card_past_glass
        light -> R.drawable.card_past_light
        else -> R.drawable.card_past
    }
    val badgeBgRes: Int get() = when {
        isGlass && !light -> R.drawable.badge_bg_glass
        light -> R.drawable.badge_bg_light
        else -> R.drawable.badge_bg
    }
    val statusBgRes: Int get() = when {
        isGlass && !light -> R.drawable.status_bg_glass
        light -> R.drawable.status_bg_light
        else -> R.drawable.status_bg
    }
    val btnIconRes: Int get() = when {
        isGlass && !light -> R.drawable.btn_icon_glass
        light -> R.drawable.btn_icon_light
        else -> R.drawable.btn_icon
    }

    val cardNowRes: Int
        get() = if (isGlass && !light) R.drawable.card_now_glass else if (light) when (widgetBucket) {
            1 -> R.drawable.card_now_light_1
            2 -> R.drawable.card_now_light_2
            3 -> R.drawable.card_now_light_3
            4 -> R.drawable.card_now_light_4
            else -> R.drawable.card_now_light_0
        } else when (widgetBucket) {
            1 -> R.drawable.card_now_1
            2 -> R.drawable.card_now_2
            3 -> R.drawable.card_now_3
            4 -> R.drawable.card_now_4
            else -> R.drawable.card_now_0
        }

    val cardNextRes: Int
        get() = if (isGlass && !light) R.drawable.card_next_glass else if (light) when (widgetBucket) {
            1 -> R.drawable.card_next_light_1
            2 -> R.drawable.card_next_light_2
            3 -> R.drawable.card_next_light_3
            4 -> R.drawable.card_next_light_4
            else -> R.drawable.card_next_light_0
        } else when (widgetBucket) {
            1 -> R.drawable.card_next_1
            2 -> R.drawable.card_next_2
            3 -> R.drawable.card_next_3
            4 -> R.drawable.card_next_4
            else -> R.drawable.card_next_0
        }

    val badgeNowRes: Int
        get() = when (widgetBucket) {
            1 -> R.drawable.badge_now_1
            2 -> R.drawable.badge_now_2
            3 -> R.drawable.badge_now_3
            4 -> R.drawable.badge_now_4
            else -> R.drawable.badge_now_0
        }

    val pillAccentRes: Int
        get() = when (widgetBucket) {
            1 -> R.drawable.pill_accent_1
            2 -> R.drawable.pill_accent_2
            3 -> R.drawable.pill_accent_3
            4 -> R.drawable.pill_accent_4
            else -> R.drawable.pill_accent_0
        }

    // --- Динамические Drawable для MainActivity ---
    fun cardBg(radiusDp: Float, d: Float): Drawable =
        if (isMySchool) DottedFrameDrawable(Color.parseColor("#070709"), Color.argb(54, 255, 255, 255), max(radiusDp, 20f), d, 1.05f)
        else box(surfaceSoft, border, radiusDp, d)

    fun outlinePill(radiusDp: Float, d: Float): Drawable =
        if (isGlass) LiquidGlassDrawable(radiusDp, d, LiquidGlassDrawable.Kind.PILL, light = light)
        else GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(if (isMySchool) Color.parseColor("#09090C") else surfaceSoft)
            cornerRadius = radiusDp * d
            setStroke((1.1f * d).toInt().coerceAtLeast(1), if (isMySchool) Color.argb(95, 255, 255, 255) else border)
        }

    fun pillDot(color: Int, d: Float): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
        }

    fun box(fill: Int, stroke: Int, radiusDp: Float, d: Float): Drawable {
        if (isMySchool && (fill == surface || fill == surfaceSoft || fill == modalSurface) && radiusDp >= 12f) {
            return DottedFrameDrawable(
                fillColor = Color.parseColor("#070709"),
                strokeColor = if (stroke != 0) Color.argb(54, 255, 255, 255) else 0,
                radiusDp = max(radiusDp, 20f),
                density = d,
                strokeWidthDp = 1.05f
            )
        }
        if (isMySchool && fill == surfacePast && radiusDp >= 12f) {
            return DottedFrameDrawable(
                fillColor = Color.parseColor("#040406"),
                strokeColor = if (stroke != 0) Color.argb(32, 255, 255, 255) else 0,
                radiusDp = max(radiusDp, 20f),
                density = d,
                strokeWidthDp = 1.0f
            )
        }
        if (isMySchool && (fill == surfaceRaised || fill == badgeBg)) {
            return GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(Color.parseColor("#0C0C10"))
                cornerRadius = max(radiusDp, 16f) * d
                setStroke((1.05f * d).toInt().coerceAtLeast(1), Color.argb(72, 255, 255, 255))
            }
        }
        if (isGlass) {
            // Liquid Glass: все «стеклянные» поверхности рисуются кристаллическим стеклом со спекулярным кантом.
            val kind = when (fill) {
                modalSurface -> LiquidGlassDrawable.Kind.MODAL
                surface, surfaceSoft -> LiquidGlassDrawable.Kind.CARD
                surfaceRaised, badgeBg -> LiquidGlassDrawable.Kind.RAISED
                surfacePast -> LiquidGlassDrawable.Kind.PAST
                else -> null
            }
            if (kind != null) {
                val tint = if (stroke != 0 && stroke != border && stroke != borderSoft && stroke != divider) stroke else 0
                val rim = when (stroke) {
                    0 -> 0.55f
                    borderSoft -> 0.82f
                    else -> 1f
                }
                return LiquidGlassDrawable(radiusDp, d, kind, tint, rim, light = light)
            }
        }
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(fill)
            cornerRadius = radiusDp * d
            if (stroke != 0) setStroke((1f * d).toInt().coerceAtLeast(1), stroke)
        }
    }

    /** Чистая сплошная акцентная заливка без кислотного межцветового градиента. */
    fun grad(radiusDp: Float, d: Float, @Suppress("UNUSED_PARAMETER") diag: Boolean = false): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(accent)
            cornerRadius = radiusDp * d
        }

    /** Основная высококонтрастная кнопка (тёмное сапфировое стекло в тёмном Liquid Glass / уголь на светлом). */
    fun primaryBtnBg(radiusDp: Float, d: Float): GradientDrawable =
        if (isGlass && !light) GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(Color.parseColor("#254A75"), Color.parseColor("#1A3557"), Color.parseColor("#12253F"))
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusDp * d
            setStroke((1.1f * d).toInt().coerceAtLeast(1), Color.parseColor("#6638BDF8"))
        }
        else GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(primaryFill)
            cornerRadius = (if (isMySchool) max(radiusDp, 20f) else radiusDp) * d
        }

    /** Активный элемент в компактной сегментированной полосе (акцентная капсула в Тёмной / нейтральная / стеклянная). */
    fun tabActiveDrawable(radiusDp: Float, d: Float): Drawable =
        if (isMySchool) {
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(accent)
                cornerRadius = max(radiusDp, 18f) * d
            }
        } else if (isGlass) {
            LiquidGlassDrawable(radiusDp, d, LiquidGlassDrawable.Kind.TAB, light = light)
        } else {
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(tabActiveBg)
                cornerRadius = radiusDp * d
                setStroke((1f * d).toInt().coerceAtLeast(1), border)
            }
        }

    fun ripple(content: Drawable): RippleDrawable {
        val mask = when (content) {
            is DottedFrameDrawable -> GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(Color.WHITE)
                cornerRadius = content.cornerRadiusPx
            }
            // У полупрозрачного стекла маска нужна явная, иначе риппл будет едва заметен.
            is LiquidGlassDrawable -> GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(Color.WHITE)
                cornerRadius = content.cornerRadiusPx
            }
            else -> null
        }
        return RippleDrawable(
            ColorStateList.valueOf(
                if (light) Color.parseColor("#1818181B")
                else if (isGlass) Color.parseColor("#38E0F2FF")
                else Color.parseColor("#28FFFFFF")
            ),
            content,
            mask
        )
    }

    fun nowCardBg(d: Float): Drawable {
        if (isMySchool) {
            return DottedFrameDrawable(
                fillColor = Color.parseColor("#0B0B10"),
                strokeColor = if (isMonoDark) Color.argb(225, 255, 255, 255) else accentAlpha(225),
                radiusDp = 22f,
                density = d,
                strokeWidthDp = 1.45f
            )
        }
        if (isGlass) return LiquidGlassDrawable(14f, d, LiquidGlassDrawable.Kind.NOW, light = light)
        val base = box(if (hasLiveBg) surfaceSoft else surface, 0, 14f, d)
        val tint = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(accentAlpha(if (light) 0x10 else 0x18))
            cornerRadius = 14f * d
            setStroke((1.3f * d).toInt().coerceAtLeast(1), accentAlpha(if (light) 0x85 else 0x7A))
        }
        return LayerDrawable(arrayOf(base, tint))
    }

    fun nextCardBg(d: Float): Drawable =
        if (isMySchool) DottedFrameDrawable(
            Color.parseColor("#09090D"),
            if (isMonoDark) Color.argb(128, 255, 255, 255) else accentAlpha(138),
            22f, d, 1.2f
        )
        else if (isGlass) LiquidGlassDrawable(14f, d, LiquidGlassDrawable.Kind.NEXT, tint = accentRaw, light = light)
        else box(surfaceSoft, accentAlpha(if (light) 0x48 else 0x44), 14f, d)

    fun pillBg(d: Float): Drawable =
        if (isMySchool) outlinePill(16f, d)
        else if (isGlass) LiquidGlassDrawable(9f, d, LiquidGlassDrawable.Kind.PILL, tint = accentRaw, light = light)
        else box(accentAlpha(if (light) 0x16 else 0x1F), accentAlpha(0x38), 8f, d)

    /**
     * Фон нижнего дока. В Liquid Glass — плотное стекло со световой верхней кромкой
     * (radiusDp = 0 — полноширинная панель, > 0 — плавающая капсула), в остальных темах — сплошной dockBg.
     */
    fun dockDrawable(d: Float, radiusDp: Float = 0f): Drawable =
        if (isGlass) LiquidGlassDrawable(radiusDp, d, LiquidGlassDrawable.Kind.DOCK, light = light)
        else ColorDrawable(dockBg)

    fun progressDrawable(d: Float): LayerDrawable {
        val bg = box(track, 0, 4f, d)
        val fg = ClipDrawable(box(accent, 0, 4f, d), Gravity.START, ClipDrawable.HORIZONTAL)
        return LayerDrawable(arrayOf(bg, fg)).apply {
            setId(0, android.R.id.background)
            setId(1, android.R.id.progress)
        }
    }

    fun seekThumb(d: Float): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setSize((18 * d).toInt(), (18 * d).toInt())
        setColor(accent)
        setStroke((2.5f * d).toInt(), if (light) Color.WHITE else Color.parseColor("#F4F4F5"))
    }

    fun progressBitmap(progress0to1000: Int, wPx: Int = 360, hPx: Int = 10): Bitmap {
        val bmp = Bitmap.createBitmap(wPx, hPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val r = hPx / 2f
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = track
        canvas.drawRoundRect(RectF(0f, 0f, wPx.toFloat(), hPx.toFloat()), r, r, p)

        val ratio = progress0to1000.coerceIn(0, 1000) / 1000f
        val fw = (wPx * ratio).coerceAtLeast(if (ratio > 0f) hPx.toFloat() else 0f)
        if (fw > 0f) {
            p.shader = LinearGradient(0f, 0f, wPx.toFloat(), 0f, accent, accent2, Shader.TileMode.CLAMP)
            canvas.drawRoundRect(RectF(0f, 0f, fw, hPx.toFloat()), r, r, p)
        }
        return bmp
    }

    companion object {
        fun luminance(color: Int): Float =
            (0.299f * Color.red(color) + 0.587f * Color.green(color) + 0.114f * Color.blue(color)) / 255f
    }
}

object Theme {
    val ACCENTS = listOf(
        AccentSpec("Кобальт", Color.parseColor("#3B82F6"), Color.parseColor("#2563EB"), Color.parseColor("#1D4ED8"), Color.parseColor("#93C5FD")),
        AccentSpec("Изумруд", Color.parseColor("#22C55E"), Color.parseColor("#16A34A"), Color.parseColor("#15803D"), Color.parseColor("#86EFAC")),
        AccentSpec("Янтарь", Color.parseColor("#F59E0B"), Color.parseColor("#D97706"), Color.parseColor("#B45309"), Color.parseColor("#FCD34D")),
        AccentSpec("Коралл", Color.parseColor("#EF4444"), Color.parseColor("#DC2626"), Color.parseColor("#B91C1C"), Color.parseColor("#FCA5A5")),
        AccentSpec("Монохром", Color.parseColor("#E4E4E7"), Color.parseColor("#A1A1AA"), Color.parseColor("#18181B"), Color.parseColor("#E4E4E7"))
    )

    /** Строит спокойную тональную пару из выбранного пользовательского цвета (без ухода в другой оттенок). */
    fun fromCustomColor(color: Int): AccentSpec {
        val hsv = FloatArray(3)
        Color.colorToHSV(color, hsv)
        val secondary = Color.HSVToColor(floatArrayOf(hsv[0], (hsv[1] * 0.96f).coerceIn(0f, 1f), (hsv[2] * 0.84f).coerceIn(0.25f, 1f)))
        val lightTxt = Color.HSVToColor(floatArrayOf(hsv[0], hsv[1].coerceAtLeast(0.55f), hsv[2].coerceAtMost(0.68f)))
        val softDark = Color.HSVToColor(floatArrayOf(hsv[0], (hsv[1] * 0.42f).coerceIn(0.10f, 0.52f), 0.96f))
        return AccentSpec("Свой цвет", color, secondary, lightTxt, softDark)
    }

    /** Подбирает ближайший из 5 базовых оттенков для XML-рамок виджета. */
    fun nearestBucket(color: Int): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(color, hsv)
        val h = hsv[0]
        return when {
            h < 18f || h >= 325f -> 4
            h < 68f -> 3
            h < 172f -> 1
            h < 252f -> 0
            else -> 2
        }
    }

    fun current(c: Context): Palette {
        val light = Repo.lightTheme(c)
        val live = Repo.liveBg(c).isNotBlank()
        val rawPreset = if (live) "" else Repo.bgPreset(c)
        val presetId = if (CustomBg.presetById(rawPreset) != null) rawPreset else ""
        val hasCustomPhoto = CustomBg.hasPhoto(c) && Repo.bgApplyApp(c)
        // Liquid Glass (заменил старый пресет «Стекло» / "glass"; легаси-id сюда не доходит — presetById("glass") == null).
        val isGlass = presetId == "liquid_glass"
        // Встроенная «Тёмная» тема оформления использует стиль #000000 (myschool),
        // если поверх не выбран отдельный стиль, живой фон или собственное фото.
        val isMySchool = !light && !live && presetId.isEmpty() && !hasCustomPhoto
        val idx = Repo.accentIdx(c)
        if (idx == -1) {
            val rawCustom = Repo.customAccent(c)
            val rawLum = (0.299f * Color.red(rawCustom) + 0.587f * Color.green(rawCustom) + 0.114f * Color.blue(rawCustom)) / 255f
            val custom = if (light && rawLum > 0.88f) Color.parseColor("#0284C7") else rawCustom
            return Palette(light, -1, nearestBucket(custom), fromCustomColor(custom), live, isGlass, isMySchool)
        }
        val safe = idx.coerceIn(0, ACCENTS.lastIndex)
        return Palette(light, safe, safe, ACCENTS[safe], live, isGlass, isMySchool)
    }
}

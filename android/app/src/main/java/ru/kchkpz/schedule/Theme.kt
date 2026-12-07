package ru.kchkpz.schedule

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import kotlin.math.max
import kotlin.math.min

/**
 * Фирменная карточка стиля «Дневник 5.5» (Nothing OS):
 * чистый чёрный #000000 фон со скруглением и внутренней кругло-точечной рамкой (• • • •) с отступом 5dp.
 */
class DottedFrameDrawable(
    private val fillColor: Int,
    private val dotColor: Int,
    private val radiusDp: Float,
    private val density: Float,
    private val outerStrokeColor: Int = 0
) : Drawable() {
    private val safeDensity = density.coerceAtLeast(1f)
    val cornerRadiusPx: Float get() = radiusDp * safeDensity

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = fillColor
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.25f * safeDensity
        color = dotColor
        strokeCap = Paint.Cap.ROUND
        pathEffect = DashPathEffect(
            floatArrayOf((0.45f * safeDensity).coerceAtLeast(0.5f), (5.6f * safeDensity).coerceAtLeast(2f)),
            0f
        )
    }
    private val outerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * safeDensity
        color = outerStrokeColor
    }
    private val rect = RectF()

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.width() <= 2 || b.height() <= 2) return
        val maxR = min(b.width(), b.height()) / 2f
        val r = cornerRadiusPx.coerceIn(0f, maxR)
        rect.set(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat())
        canvas.drawRoundRect(rect, r, r, fillPaint)
        val o = 0.8f * safeDensity
        if (outerStrokeColor != 0 && b.width() > o * 2f && b.height() > o * 2f) {
            rect.set(b.left + o, b.top + o, b.right - o, b.bottom - o)
            val or = (r - o).coerceAtLeast(0f)
            canvas.drawRoundRect(rect, or, or, outerPaint)
        }
        val inset = 5f * safeDensity
        if (b.width() > inset * 2.5f && b.height() > inset * 2.5f) {
            rect.set(b.left + inset, b.top + inset, b.right - inset, b.bottom - inset)
            val maxIr = min(rect.width(), rect.height()) / 2f
            val ir = (r - inset).coerceAtLeast(4f * safeDensity).coerceIn(0f, maxIr)
            canvas.drawRoundRect(rect, ir, ir, dotPaint)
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
        dotPaint.alpha = (Color.alpha(dotColor) * a) / 255
        outerPaint.alpha = (Color.alpha(outerStrokeColor) * a) / 255
    }

    override fun setColorFilter(cf: ColorFilter?) {
        fillPaint.colorFilter = cf
        dotPaint.colorFilter = cf
        outerPaint.colorFilter = cf
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/**
 * Оригинальный рендерер 5×7 кругло-точечных цифр (Dot-Matrix) для часов, таймера пары и среднего балла.
 */
class DotMatrixView(
    context: Context,
    private var textValue: String,
    private val dotColor: Int = Color.WHITE,
    private val cellDp: Float = 4.6f
) : View(context) {
    companion object {
        private val GLYPHS: Map<Char, Array<String>> = mapOf(
            '0' to arrayOf("01110", "10001", "10011", "10101", "11001", "10001", "01110"),
            '1' to arrayOf("00100", "01100", "00100", "00100", "00100", "00100", "01110"),
            '2' to arrayOf("01110", "10001", "00001", "00010", "00100", "01000", "11111"),
            '3' to arrayOf("11110", "00001", "00001", "01110", "00001", "00001", "11110"),
            '4' to arrayOf("00010", "00110", "01010", "10010", "11111", "00010", "00010"),
            '5' to arrayOf("11111", "10000", "11110", "00001", "00001", "10001", "01110"),
            '6' to arrayOf("00110", "01000", "10000", "11110", "10001", "10001", "01110"),
            '7' to arrayOf("11111", "00001", "00010", "00100", "01000", "01000", "01000"),
            '8' to arrayOf("01110", "10001", "10001", "01110", "10001", "10001", "01110"),
            '9' to arrayOf("01110", "10001", "10001", "01111", "00001", "00010", "01100"),
            ':' to arrayOf("0", "0", "1", "0", "1", "0", "0"),
            '.' to arrayOf("0", "0", "0", "0", "0", "0", "1"),
            '-' to arrayOf("000", "000", "000", "111", "000", "000", "000")
        )
    }

    private val density = resources.displayMetrics.density.coerceAtLeast(1f)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = dotColor }
    private val dimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(26, Color.red(dotColor), Color.green(dotColor), Color.blue(dotColor))
    }

    private fun totalCols(): Int {
        var cols = 0
        for (i in textValue.indices) {
            val g = GLYPHS[textValue[i]] ?: continue
            if (cols > 0) cols += 1
            cols += g[0].length
        }
        return max(1, cols)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val cell = cellDp * density
        val w = (totalCols() * cell + 2 * density).toInt()
        val h = (7 * cell + 2 * density).toInt()
        setMeasuredDimension(resolveSize(w, widthMeasureSpec), resolveSize(h, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        if (width <= 0 || height <= 0) return
        val cols = totalCols()
        val cell = min(width / cols.toFloat(), height / 7f)
        val radius = cell * 0.38f
        if (radius <= 0f) return
        var xCol = 0
        for (ch in textValue) {
            val g = GLYPHS[ch] ?: continue
            val cw = g[0].length
            for (r in 0 until 7) {
                val row = g[r]
                for (c in 0 until cw) {
                    val cx = (xCol + c + 0.5f) * cell
                    val cy = (r + 0.5f) * cell
                    if (row[c] == '1') {
                        canvas.drawCircle(cx, cy, radius, paint)
                    } else if (cw >= 3) {
                        canvas.drawCircle(cx, cy, radius * 0.55f, dimPaint)
                    }
                }
            }
            xCol += cw + 1
        }
    }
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
        isGlass -> Color.parseColor("#08111F")
        light -> Color.parseColor("#F5F5F4")
        else -> Color.parseColor("#0B0B0D")
    }
    val surface: Int = when {
        isMySchool -> Color.BLACK
        isGlass -> Color.parseColor("#1EEAF4FF")
        light -> Color.parseColor("#FFFFFF")
        else -> Color.parseColor("#141417")
    }
    val modalSurface: Int = when {
        isMySchool -> Color.BLACK
        isGlass -> Color.parseColor("#EB0D1A2D")
        else -> surface
    }
    val surfaceRaised: Int = when {
        isMySchool -> Color.parseColor("#0A0A0A")
        isGlass -> Color.parseColor("#1AFFFFFF")
        light -> Color.parseColor("#ECECE9")
        else -> Color.parseColor("#1D1D22")
    }
    val tabActiveBg: Int = when {
        isMySchool -> Color.WHITE
        isGlass -> Color.parseColor("#34FFFFFF")
        light -> Color.parseColor("#FFFFFF")
        else -> Color.parseColor("#26262C")
    }
    val dockBg: Int = when {
        isMySchool -> Color.BLACK
        isGlass -> Color.parseColor("#CF0B172A")
        hasLiveBg && light -> Color.parseColor("#E8FFFFFF")
        hasLiveBg -> Color.parseColor("#DF111114")
        light -> Color.parseColor("#F7FFFFFF")
        else -> Color.parseColor("#F5111114")
    }
    val surfaceSoft: Int = when {
        isMySchool -> Color.BLACK
        isGlass -> Color.parseColor("#24F0F8FF")
        hasLiveBg && light -> Color.parseColor("#CCFFFFFF")
        hasLiveBg -> Color.parseColor("#B8141417")
        light -> Color.parseColor("#FFFFFF")
        else -> Color.parseColor("#141417")
    }
    val surfacePast: Int = when {
        isMySchool -> Color.parseColor("#8C000000")
        isGlass -> Color.parseColor("#12E2F0FF")
        hasLiveBg && light -> Color.parseColor("#88FFFFFF")
        hasLiveBg -> Color.parseColor("#70141417")
        light -> Color.parseColor("#99FFFFFF")
        else -> Color.parseColor("#8C141417")
    }
    val badgeBg: Int = when {
        isMySchool -> Color.parseColor("#101010")
        isGlass -> Color.parseColor("#1EFFFFFF")
        light -> Color.parseColor("#F0F0ED")
        else -> Color.parseColor("#1D1D22")
    }
    val border: Int = when {
        isMySchool -> Color.parseColor("#78FFFFFF")
        isGlass -> Color.parseColor("#42FFFFFF")
        hasLiveBg && light -> Color.parseColor("#2018181B")
        hasLiveBg -> Color.parseColor("#22FFFFFF")
        light -> Color.parseColor("#1418181B")
        else -> Color.parseColor("#17FFFFFF")
    }
    val borderSoft: Int = when {
        isMySchool -> Color.parseColor("#52FFFFFF")
        isGlass -> Color.parseColor("#28FFFFFF")
        light -> Color.parseColor("#0D18181B")
        else -> Color.parseColor("#0FFFFFFF")
    }
    val divider: Int = when {
        isMySchool -> Color.parseColor("#38FFFFFF")
        isGlass -> Color.parseColor("#2BFFFFFF")
        light -> Color.parseColor("#1218181B")
        else -> Color.parseColor("#14FFFFFF")
    }

    val accent: Int = when {
        isMySchool -> Color.WHITE
        light -> spec.lightModeText
        else -> spec.primary
    }
    val accentRaw: Int = if (isMySchool) Color.WHITE else spec.primary
    val accent2: Int = if (isMySchool) Color.parseColor("#D4D4D8") else spec.secondary
    val accentTime: Int = when {
        isMySchool -> Color.WHITE
        light -> spec.lightModeText
        else -> spec.softTextDark
    }
    val onAccent: Int = if (isMySchool || luminance(accent) > 0.56f) Color.BLACK else Color.WHITE

    val primaryFill: Int = when {
        isMySchool -> Color.WHITE
        light -> Color.parseColor("#18181B")
        else -> Color.parseColor("#F4F4F5")
    }
    val primaryFg: Int = if (isMySchool) Color.BLACK else if (light) Color.WHITE else Color.parseColor("#0B0B0D")

    val text: Int = when {
        isMySchool -> Color.WHITE
        light -> Color.parseColor("#18181B")
        isGlass -> Color.parseColor("#F8FAFC")
        else -> Color.parseColor("#F4F4F5")
    }
    val text2: Int = when {
        isMySchool -> Color.argb(195, 255, 255, 255)
        light -> Color.parseColor("#52525B")
        isGlass -> Color.parseColor("#CBD5E1")
        else -> Color.parseColor("#A1A1AA")
    }
    val muted: Int = when {
        isMySchool -> Color.argb(145, 255, 255, 255)
        light -> Color.parseColor("#71717A")
        isGlass -> Color.parseColor("#94A3B8")
        else -> Color.parseColor("#7E7E88")
    }
    val dim: Int = when {
        isMySchool -> Color.argb(105, 255, 255, 255)
        light -> Color.parseColor("#A1A1AA")
        isGlass -> Color.parseColor("#8FA8C4")
        else -> Color.parseColor("#52525B")
    }
    val faded: Int = when {
        isMySchool -> Color.argb(72, 255, 255, 255)
        light -> Color.parseColor("#D4D4D8")
        isGlass -> Color.parseColor("#6E88A6")
        else -> Color.parseColor("#3F3F46")
    }
    val track: Int = if (isMySchool) Color.argb(46, 255, 255, 255) else if (light) Color.parseColor("#1418181B") else Color.parseColor("#1AFFFFFF")
    val switchOffTrack: Int = if (isMySchool) Color.argb(60, 255, 255, 255) else if (light) Color.parseColor("#D4D4D8") else Color.parseColor("#2E2E35")

    fun accentAlpha(alphaByte: Int): Int =
        Color.argb(alphaByte.coerceIn(0, 255), Color.red(accent), Color.green(accent), Color.blue(accent))

    // --- Ресурсы для RemoteViews (виджета) ---
    val widgetBgRes: Int get() = if (light) R.drawable.widget_bg_light else R.drawable.widget_bg
    val widgetBorderRes: Int get() = when {
        isGlass -> R.drawable.widget_border_glass
        light -> R.drawable.widget_border_light
        else -> R.drawable.widget_border
    }
    val cardBgRes: Int get() = when {
        isGlass -> R.drawable.card_bg_glass
        light -> R.drawable.card_bg_light
        else -> R.drawable.card_bg
    }
    val cardPastRes: Int get() = when {
        isGlass -> R.drawable.card_past_glass
        light -> R.drawable.card_past_light
        else -> R.drawable.card_past
    }
    val badgeBgRes: Int get() = when {
        isGlass -> R.drawable.badge_bg_glass
        light -> R.drawable.badge_bg_light
        else -> R.drawable.badge_bg
    }
    val statusBgRes: Int get() = when {
        isGlass -> R.drawable.status_bg_glass
        light -> R.drawable.status_bg_light
        else -> R.drawable.status_bg
    }
    val btnIconRes: Int get() = when {
        isGlass -> R.drawable.btn_icon_glass
        light -> R.drawable.btn_icon_light
        else -> R.drawable.btn_icon
    }

    val cardNowRes: Int
        get() = if (isGlass) R.drawable.card_now_glass else if (light) when (widgetBucket) {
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
        get() = if (isGlass) R.drawable.card_next_glass else if (light) when (widgetBucket) {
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
        if (isMySchool) DottedFrameDrawable(Color.BLACK, Color.argb(120, 255, 255, 255), max(radiusDp, 20f), d, Color.argb(56, 255, 255, 255))
        else box(surfaceSoft, border, radiusDp, d)

    fun outlinePill(radiusDp: Float, d: Float): Drawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(if (isMySchool) Color.BLACK else surfaceSoft)
            cornerRadius = radiusDp * d
            setStroke((1.2f * d).toInt().coerceAtLeast(1), if (isMySchool) Color.argb(155, 255, 255, 255) else border)
        }

    fun pillDot(color: Int, d: Float): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
        }

    fun box(fill: Int, stroke: Int, radiusDp: Float, d: Float): Drawable {
        if (isMySchool && (fill == surface || fill == surfaceSoft || fill == modalSurface) && radiusDp >= 12f) {
            return DottedFrameDrawable(
                fillColor = Color.BLACK,
                dotColor = Color.argb(115, 255, 255, 255),
                radiusDp = max(radiusDp, 20f),
                density = d,
                outerStrokeColor = if (stroke != 0) Color.argb(65, 255, 255, 255) else 0
            )
        }
        if (isMySchool && (fill == surfaceRaised || fill == badgeBg)) {
            return GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(Color.BLACK)
                cornerRadius = max(radiusDp, 16f) * d
                setStroke((1.2f * d).toInt().coerceAtLeast(1), Color.argb(135, 255, 255, 255))
            }
        }
        if (isGlass && (fill == surface || fill == surfaceSoft || fill == surfaceRaised || fill == badgeBg)) {
            val base = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    Color.parseColor("#32FFFFFF"),
                    fill,
                    Color.parseColor("#1CE0F2FE")
                )
            ).apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = radiusDp * d
                if (stroke != 0) setStroke((1f * d).toInt().coerceAtLeast(1), stroke)
            }
            return base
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

    /** Основная высококонтрастная кнопка (белый графит на тёмном / уголь на светлом). */
    fun primaryBtnBg(radiusDp: Float, d: Float): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(primaryFill)
            cornerRadius = (if (isMySchool) max(radiusDp, 20f) else radiusDp) * d
        }

    /** Активный элемент в компактной сегментированной полосе (белая капсула в Дневник 5.5 / нейтральная / стеклянная). */
    fun tabActiveDrawable(radiusDp: Float, d: Float): GradientDrawable =
        if (isMySchool) {
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(Color.WHITE)
                cornerRadius = max(radiusDp, 18f) * d
            }
        } else if (isGlass) {
            GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#4CFFFFFF"), Color.parseColor("#28E0F2FE"))
            ).apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = radiusDp * d
                setStroke((1f * d).toInt().coerceAtLeast(1), Color.parseColor("#58FFFFFF"))
            }
        } else {
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(tabActiveBg)
                cornerRadius = radiusDp * d
                setStroke((1f * d).toInt().coerceAtLeast(1), border)
            }
        }

    fun ripple(content: Drawable): RippleDrawable {
        val mask = if (content is DottedFrameDrawable) {
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(Color.WHITE)
                cornerRadius = content.cornerRadiusPx
            }
        } else null
        return RippleDrawable(
            ColorStateList.valueOf(if (light) Color.parseColor("#1818181B") else Color.parseColor("#28FFFFFF")),
            content,
            mask
        )
    }

    fun nowCardBg(d: Float): Drawable {
        if (isMySchool) {
            return DottedFrameDrawable(
                fillColor = Color.BLACK,
                dotColor = Color.argb(190, 255, 255, 255),
                radiusDp = 24f,
                density = d,
                outerStrokeColor = Color.argb(220, 255, 255, 255)
            )
        }
        val base = box(if (hasLiveBg || isGlass) surfaceSoft else surface, 0, 14f, d)
        val tint = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(accentAlpha(if (light) 0x10 else if (isGlass) 0x22 else 0x18))
            cornerRadius = 14f * d
            setStroke((1.3f * d).toInt().coerceAtLeast(1), accentAlpha(if (light) 0x85 else if (isGlass) 0xA8 else 0x7A))
        }
        return LayerDrawable(arrayOf(base, tint))
    }

    fun nextCardBg(d: Float): Drawable =
        if (isMySchool) DottedFrameDrawable(Color.BLACK, Color.argb(155, 255, 255, 255), 22f, d, Color.argb(135, 255, 255, 255))
        else box(surfaceSoft, accentAlpha(if (light) 0x48 else 0x44), 14f, d)

    fun pillBg(d: Float): Drawable =
        if (isMySchool) outlinePill(16f, d)
        else box(accentAlpha(if (light) 0x16 else 0x1F), accentAlpha(0x38), 8f, d)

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
        val presetId = if (live) "" else Repo.bgPreset(c)
        val isGlass = presetId == "glass"
        val isMySchool = presetId == "myschool"
        val effectiveLight = if (isMySchool) false else light
        val idx = Repo.accentIdx(c)
        if (idx == -1) {
            val custom = Repo.customAccent(c)
            return Palette(effectiveLight, -1, nearestBucket(custom), fromCustomColor(custom), live, isGlass, isMySchool)
        }
        val safe = idx.coerceIn(0, ACCENTS.lastIndex)
        return Palette(effectiveLight, safe, safe, ACCENTS[safe], live, isGlass, isMySchool)
    }
}

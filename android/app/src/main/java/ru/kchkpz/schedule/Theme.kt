package ru.kchkpz.schedule

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity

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
        isGlass -> Color.parseColor("#08111F")
        isMySchool -> Color.parseColor("#F2F6FC")
        light -> Color.parseColor("#F5F5F4")
        else -> Color.parseColor("#0B0B0D")
    }
    val surface: Int = when {
        isGlass -> Color.parseColor("#1EEAF4FF")
        light -> Color.parseColor("#FFFFFF")
        else -> Color.parseColor("#141417")
    }
    val modalSurface: Int = when {
        isGlass -> Color.parseColor("#EB0D1A2D")
        else -> surface
    }
    val surfaceRaised: Int = when {
        isGlass -> Color.parseColor("#1AFFFFFF")
        isMySchool -> Color.parseColor("#EBF2FF")
        light -> Color.parseColor("#ECECE9")
        else -> Color.parseColor("#1D1D22")
    }
    val tabActiveBg: Int = when {
        isGlass -> Color.parseColor("#34FFFFFF")
        light -> Color.parseColor("#FFFFFF")
        else -> Color.parseColor("#26262C")
    }
    val dockBg: Int = when {
        isGlass -> Color.parseColor("#CF0B172A")
        isMySchool -> Color.parseColor("#F5FFFFFF")
        hasLiveBg && light -> Color.parseColor("#E8FFFFFF")
        hasLiveBg -> Color.parseColor("#DF111114")
        light -> Color.parseColor("#F7FFFFFF")
        else -> Color.parseColor("#F5111114")
    }
    val surfaceSoft: Int = when {
        isGlass -> Color.parseColor("#24F0F8FF")
        isMySchool -> Color.parseColor("#FFFFFF")
        hasLiveBg && light -> Color.parseColor("#CCFFFFFF")
        hasLiveBg -> Color.parseColor("#B8141417")
        light -> Color.parseColor("#FFFFFF")
        else -> Color.parseColor("#141417")
    }
    val surfacePast: Int = when {
        isGlass -> Color.parseColor("#12E2F0FF")
        hasLiveBg && light -> Color.parseColor("#88FFFFFF")
        hasLiveBg -> Color.parseColor("#70141417")
        light -> Color.parseColor("#99FFFFFF")
        else -> Color.parseColor("#8C141417")
    }
    val badgeBg: Int = when {
        isGlass -> Color.parseColor("#1EFFFFFF")
        isMySchool -> Color.parseColor("#EEF4FF")
        light -> Color.parseColor("#F0F0ED")
        else -> Color.parseColor("#1D1D22")
    }
    val border: Int = when {
        isGlass -> Color.parseColor("#42FFFFFF")
        isMySchool -> Color.parseColor("#222563EB")
        hasLiveBg && light -> Color.parseColor("#2018181B")
        hasLiveBg -> Color.parseColor("#22FFFFFF")
        light -> Color.parseColor("#1418181B")
        else -> Color.parseColor("#17FFFFFF")
    }
    val borderSoft: Int = when {
        isGlass -> Color.parseColor("#28FFFFFF")
        isMySchool -> Color.parseColor("#162563EB")
        light -> Color.parseColor("#0D18181B")
        else -> Color.parseColor("#0FFFFFFF")
    }
    val divider: Int = when {
        isGlass -> Color.parseColor("#2BFFFFFF")
        isMySchool -> Color.parseColor("#1A2563EB")
        light -> Color.parseColor("#1218181B")
        else -> Color.parseColor("#14FFFFFF")
    }

    val accent: Int = if (light) spec.lightModeText else spec.primary
    val accentRaw: Int = spec.primary
    val accent2: Int = spec.secondary
    val accentTime: Int = if (light) spec.lightModeText else spec.softTextDark
    val onAccent: Int = if (luminance(if (light) spec.lightModeText else spec.primary) > 0.56f) Color.parseColor("#0B0B0D") else Color.WHITE

    // Спокойная основная кнопка: светлый графит на тёмном / сапфир в «Моя школа» / уголь на светлом
    val primaryFill: Int = when {
        isMySchool -> Color.parseColor("#2563EB")
        light -> Color.parseColor("#18181B")
        else -> Color.parseColor("#F4F4F5")
    }
    val primaryFg: Int = if (light) Color.WHITE else Color.parseColor("#0B0B0D")

    val text: Int = if (light) Color.parseColor("#18181B") else if (isGlass) Color.parseColor("#F8FAFC") else Color.parseColor("#F4F4F5")
    val text2: Int = if (light) Color.parseColor("#52525B") else if (isGlass) Color.parseColor("#CBD5E1") else Color.parseColor("#A1A1AA")
    val muted: Int = if (light) Color.parseColor("#71717A") else if (isGlass) Color.parseColor("#94A3B8") else Color.parseColor("#7E7E88")
    val dim: Int = if (light) Color.parseColor("#A1A1AA") else if (isGlass) Color.parseColor("#8FA8C4") else Color.parseColor("#52525B")
    val faded: Int = if (light) Color.parseColor("#D4D4D8") else if (isGlass) Color.parseColor("#6E88A6") else Color.parseColor("#3F3F46")
    val track: Int = if (light) Color.parseColor("#1418181B") else Color.parseColor("#1AFFFFFF")
    val switchOffTrack: Int = if (light) Color.parseColor("#D4D4D8") else Color.parseColor("#2E2E35")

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
    fun box(fill: Int, stroke: Int, radiusDp: Float, d: Float): Drawable {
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
            cornerRadius = radiusDp * d
        }

    /** Активный элемент в компактной сегментированной полосе (нейтральный шаг поверхности или стеклянная капсула). */
    fun tabActiveDrawable(radiusDp: Float, d: Float): GradientDrawable =
        if (isGlass) {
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

    fun ripple(content: Drawable): RippleDrawable =
        RippleDrawable(ColorStateList.valueOf(if (light) Color.parseColor("#1818181B") else Color.parseColor("#24FFFFFF")), content, null)

    fun nowCardBg(d: Float): Drawable {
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
        box(surfaceSoft, accentAlpha(if (light) 0x48 else 0x44), 14f, d)

    fun pillBg(d: Float): Drawable =
        box(accentAlpha(if (light) 0x16 else 0x1F), accentAlpha(0x38), 8f, d)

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
        val idx = Repo.accentIdx(c)
        if (idx == -1) {
            val custom = Repo.customAccent(c)
            return Palette(light, -1, nearestBucket(custom), fromCustomColor(custom), live, isGlass, isMySchool)
        }
        val safe = idx.coerceIn(0, ACCENTS.lastIndex)
        return Palette(light, safe, safe, ACCENTS[safe], live, isGlass, isMySchool)
    }
}

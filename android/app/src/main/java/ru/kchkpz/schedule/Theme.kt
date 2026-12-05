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

data class Palette(
    val light: Boolean,
    val accentIdx: Int, // 0..4 пресеты, -1 = свой цвет
    val widgetBucket: Int, // 0..4 ближайший пресет для XML-рамок виджета
    val spec: AccentSpec,
    val hasLiveBg: Boolean = false
) {
    val bg: Int = if (light) Color.parseColor("#F1F5F9") else Color.parseColor("#0F172A")
    val surface: Int = if (light) Color.parseColor("#FFFFFF") else Color.parseColor("#1E293B")
    val surfaceSoft: Int = when {
        hasLiveBg && light -> Color.parseColor("#BAFFFFFF")
        hasLiveBg -> Color.parseColor("#8F0E172A")
        light -> Color.parseColor("#E6FFFFFF")
        else -> Color.parseColor("#B31E293B")
    }
    val surfacePast: Int = when {
        hasLiveBg && light -> Color.parseColor("#78FFFFFF")
        hasLiveBg -> Color.parseColor("#540E172A")
        light -> Color.parseColor("#80FFFFFF")
        else -> Color.parseColor("#661E293B")
    }
    val badgeBg: Int = if (light) Color.parseColor("#F1F5F9") else Color.parseColor("#0F172A")
    val border: Int = when {
        hasLiveBg && light -> Color.parseColor("#240F172A")
        hasLiveBg -> Color.parseColor("#2BFFFFFF")
        light -> Color.parseColor("#1A0F172A")
        else -> Color.parseColor("#1AFFFFFF")
    }
    val borderSoft: Int = if (light) Color.parseColor("#100F172A") else Color.parseColor("#12FFFFFF")
    val divider: Int = if (light) Color.parseColor("#140F172A") else Color.parseColor("#1AFFFFFF")

    val accent: Int = if (light) spec.lightModeText else spec.primary
    val accentRaw: Int = spec.primary
    val accent2: Int = spec.secondary
    val accentTime: Int = if (light) spec.lightModeText else spec.softTextDark
    val onAccent: Int = if (luminance(spec.primary) > 0.42f) Color.parseColor("#0F172A") else Color.WHITE

    val text: Int = if (light) Color.parseColor("#0F172A") else Color.parseColor("#F1F5F9")
    val text2: Int = if (light) Color.parseColor("#334155") else Color.parseColor("#CBD5E1")
    val muted: Int = if (light) Color.parseColor("#64748B") else Color.parseColor("#94A3B8")
    val dim: Int = if (light) Color.parseColor("#94A3B8") else Color.parseColor("#64748B")
    val faded: Int = if (light) Color.parseColor("#CBD5E1") else Color.parseColor("#475569")
    val track: Int = if (light) Color.parseColor("#1A0F172A") else Color.parseColor("#1FFFFFFF")
    val switchOffTrack: Int = if (light) Color.parseColor("#CBD5E1") else Color.parseColor("#334155")

    fun accentAlpha(alphaByte: Int): Int =
        Color.argb(alphaByte, Color.red(accent), Color.green(accent), Color.blue(accent))

    // --- Ресурсы для RemoteViews (виджета) ---
    val widgetBgRes: Int get() = if (light) R.drawable.widget_bg_light else R.drawable.widget_bg
    val widgetBorderRes: Int get() = if (light) R.drawable.widget_border_light else R.drawable.widget_border
    val cardBgRes: Int get() = if (light) R.drawable.card_bg_light else R.drawable.card_bg
    val cardPastRes: Int get() = if (light) R.drawable.card_past_light else R.drawable.card_past
    val badgeBgRes: Int get() = if (light) R.drawable.badge_bg_light else R.drawable.badge_bg
    val statusBgRes: Int get() = if (light) R.drawable.status_bg_light else R.drawable.status_bg
    val btnIconRes: Int get() = if (light) R.drawable.btn_icon_light else R.drawable.btn_icon

    val cardNowRes: Int
        get() = if (light) when (widgetBucket) {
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
        get() = if (light) when (widgetBucket) {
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
    fun box(fill: Int, stroke: Int, radiusDp: Float, d: Float): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(fill)
            cornerRadius = radiusDp * d
            if (stroke != 0) setStroke((1f * d).toInt().coerceAtLeast(1), stroke)
        }

    fun grad(radiusDp: Float, d: Float, diag: Boolean = false): GradientDrawable =
        GradientDrawable(
            if (diag) GradientDrawable.Orientation.TL_BR else GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(spec.primary, spec.secondary)
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusDp * d
        }

    fun ripple(content: Drawable): RippleDrawable =
        RippleDrawable(ColorStateList.valueOf(accentAlpha(0x38)), content, null)

    fun nowCardBg(d: Float): Drawable {
        val base = box(if (hasLiveBg) surfaceSoft else surface, 0, 16f, d)
        val tint = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(accentAlpha(if (light) 0x26 else 0x36), Color.argb(0x10, Color.red(accent2), Color.green(accent2), Color.blue(accent2)))
        ).apply {
            cornerRadius = 16f * d
            setStroke((1.2f * d).toInt().coerceAtLeast(1), accentAlpha(if (light) 0x99 else 0x80))
        }
        return LayerDrawable(arrayOf(base, tint))
    }

    fun nextCardBg(d: Float): Drawable =
        box(surfaceSoft, accentAlpha(if (light) 0x70 else 0x55), 16f, d)

    fun pillBg(d: Float): Drawable =
        box(accentAlpha(if (light) 0x1E else 0x24), accentAlpha(0x48), 99f, d)

    fun progressDrawable(d: Float): LayerDrawable {
        val bg = box(track, 0, 4f, d)
        val fg = ClipDrawable(grad(4f, d), Gravity.START, ClipDrawable.HORIZONTAL)
        return LayerDrawable(arrayOf(bg, fg)).apply {
            setId(0, android.R.id.background)
            setId(1, android.R.id.progress)
        }
    }

    fun seekThumb(d: Float): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setSize((20 * d).toInt(), (20 * d).toInt())
        setColor(spec.primary)
        setStroke((3 * d).toInt(), if (light) Color.WHITE else Color.parseColor("#F1F5F9"))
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
            p.shader = LinearGradient(0f, 0f, wPx.toFloat(), 0f, spec.primary, spec.secondary, Shader.TileMode.CLAMP)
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
        AccentSpec("Небесный", Color.parseColor("#38BDF8"), Color.parseColor("#818CF8"), Color.parseColor("#0284C7"), Color.parseColor("#BAE6FD")),
        AccentSpec("Изумрудный", Color.parseColor("#34D399"), Color.parseColor("#2DD4BF"), Color.parseColor("#059669"), Color.parseColor("#A7F3D0")),
        AccentSpec("Фиолетовый", Color.parseColor("#A78BFA"), Color.parseColor("#F472B6"), Color.parseColor("#7C3AED"), Color.parseColor("#DDD6FE")),
        AccentSpec("Янтарный", Color.parseColor("#FBBF24"), Color.parseColor("#FB923C"), Color.parseColor("#D97706"), Color.parseColor("#FDE68A")),
        AccentSpec("Красный", Color.parseColor("#F43F5E"), Color.parseColor("#FB7185"), Color.parseColor("#E11D48"), Color.parseColor("#FECDD3"))
    )

    /** Строит гармоничный градиент и оттенки из произвольного цвета. */
    fun fromCustomColor(color: Int): AccentSpec {
        val hsv = FloatArray(3)
        Color.colorToHSV(color, hsv)
        val h2 = (hsv[0] + 24f) % 360f
        val secondary = Color.HSVToColor(floatArrayOf(h2, (hsv[1] * 0.92f).coerceIn(0.2f, 1f), (hsv[2] * 0.96f).coerceIn(0.35f, 1f)))
        val lightTxt = Color.HSVToColor(floatArrayOf(hsv[0], hsv[1].coerceAtLeast(0.65f), hsv[2].coerceAtMost(0.72f)))
        val softDark = Color.HSVToColor(floatArrayOf(hsv[0], (hsv[1] * 0.45f).coerceIn(0.15f, 0.55f), 0.98f))
        return AccentSpec("Свой цвет", color, secondary, lightTxt, softDark)
    }

    /** Подбирает ближайший из 5 базовых оттенков для XML-рамок виджета. */
    fun nearestBucket(color: Int): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(color, hsv)
        val h = hsv[0]
        return when {
            h < 18f || h >= 325f -> 4 // Красный / малиновый
            h < 68f -> 3              // Янтарный / оранжевый / жёлтый
            h < 172f -> 1             // Изумрудный / зелёный / бирюзовый
            h < 252f -> 0             // Небесный / синий
            else -> 2                 // Фиолетовый / розовый
        }
    }

    fun current(c: Context): Palette {
        val light = Repo.lightTheme(c)
        val live = Repo.liveBg(c).isNotBlank()
        val idx = Repo.accentIdx(c)
        if (idx == -1) {
            val custom = Repo.customAccent(c)
            return Palette(light, -1, nearestBucket(custom), fromCustomColor(custom), live)
        }
        val safe = idx.coerceIn(0, ACCENTS.lastIndex)
        return Palette(light, safe, safe, ACCENTS[safe], live)
    }
}

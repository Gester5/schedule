package ru.kchkpz.schedule

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Typeface
import android.os.Build
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.text.NumberFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Р•РґРёРЅР°СЏ РґРёР·Р°Р№РЅ-СЃРёСЃС‚РµРјР° Рё UX-С…РµР»РїРµСЂС‹ РїСЂРѕРµРєС‚Р° (РїРѕ РїСЂР°РІРёР»Р°Рј flutter-frontend-design,
 * flutter-ui-essentials Рё flutter-build-responsive-layout):
 * - РЁРєР°Р»Р° РѕС‚СЃС‚СѓРїРѕРІ 4dp Рё С‚РёРїРѕРіСЂР°С„РёС‡РµСЃРєРёРµ С…РµР»РїРµСЂС‹ (РІРєР»СЋС‡Р°СЏ tabular figures `tnum`)
 * - Р‘РµР·РѕРїР°СЃРЅР°СЏ РѕР±СЂР°Р±РѕС‚РєР° РїСѓСЃС‚С‹С…/null Р·РЅР°С‡РµРЅРёР№ (`isUsable`, `orPlaceholder`) Рё Р»РѕРєР°Р»СЊРЅРѕРµ С„РѕСЂРјР°С‚РёСЂРѕРІР°РЅРёРµ С‡РёСЃРµР»/РґР°С‚
 * - РЈРїСЂР°РІР»РµРЅРёРµ РєР»Р°РІРёР°С‚СѓСЂРѕР№ (`hideKeyboard`), Р°РІС‚РѕР·Р°РїРѕР»РЅРµРЅРёРµРј С„РѕСЂРј (`AutofillHints`) Рё С‚Р°Рї-Р·РѕРЅР°РјРё >= 48dp
 * - РђРґР°РїС‚РёРІРЅС‹Рµ СЂР°СЃРєР»Р°РґРєРё РїРѕ С€РёСЂРёРЅРµ РѕРєРЅР° (`windowWidthDp`, `addResponsiveGrid`, `constrainMaxWidth`)
 */
object AppSpacing {
    const val XS = 4
    const val SM = 8
    const val MD = 12
    const val LG = 16
    const val XL = 20
    const val XXL = 24
}

fun String?.isUsable(): Boolean {
    val s = this?.trim() ?: return false
    return s.isNotEmpty() && !s.equals("null", ignoreCase = true) && !s.equals("undefined", ignoreCase = true)
}

fun String?.orPlaceholder(placeholder: String = "вЂ”"): String =
    if (isUsable()) this!!.trim() else placeholder

fun Number.humanizedCount(): String = try {
    NumberFormat.getIntegerInstance(Locale("ru", "RU")).format(this)
} catch (_: Exception) {
    toString()
}

object UiKit {
    const val WIDE_BREAKPOINT_DP = 600
    const val DESKTOP_BREAKPOINT_DP = 960
    const val MAX_CONTENT_WIDTH_DP = 860
    const val MAX_FORM_WIDTH_DP = 520
    const val MAX_CHAT_WIDTH_DP = 760

    private val shortMonths = arrayOf(
        "СЏРЅРІ", "С„РµРІ", "РјР°СЂ", "Р°РїСЂ", "РјР°СЏ", "РёСЋРЅ",
        "РёСЋР»", "Р°РІРі", "СЃРµРЅ", "РѕРєС‚", "РЅРѕСЏ", "РґРµРє"
    )

    fun dp(c: Context, v: Int): Int = (v * c.resources.displayMetrics.density).toInt()

    /** Текущая ширина контента (без rail и боковых отступов), которую сообщает MainActivity при каждом изменении окна. */
    @Volatile var contentWidthDpOverride: Int = 0

    /** Ширина, доступная для карточек (аналог constraints.maxWidth внутри LayoutBuilder). */
    fun contentWidthDp(act: Activity): Int {
        if (contentWidthDpOverride > 0) return contentWidthDpOverride
        val w = windowWidthDp(act)
        return if (w >= WIDE_BREAKPOINT_DP) (w - 85 - 32).coerceAtMost(MAX_CONTENT_WIDTH_DP) else (w - 32).coerceAtLeast(240)
    }

    /** Ширина диалога: доля окна на телефоне, но не шире maxDp на планшетах и в горизонтали. */
    fun dialogWidthPx(act: Activity, fraction: Float = 0.92f, maxDp: Int = 560): Int {
        val w = act.resources.displayMetrics.widthPixels
        return (w * fraction).toInt().coerceAtMost(dp(act, maxDp))
    }

    /** Делит вертикальный список панелей на две колонки для широких окон (Row + Expanded). */
    fun twoColumnSplit(act: Activity, source: LinearLayout, leftCount: Int, gapDp: Int = 14): LinearLayout {
        val kids = (0 until source.childCount).map { source.getChildAt(it) }
        source.removeAllViews()
        val row = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            isBaselineAligned = false
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val left = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        val right = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        kids.forEachIndexed { i, v ->
            val lp = v.layoutParams ?: LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            (if (i < leftCount) left else right).addView(v, lp)
        }
        row.addView(left, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(act, gapDp) })
        row.addView(right, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        return row
    }

    /** РЁРёСЂРёРЅР° Р°РєС‚РёРІРЅРѕРіРѕ РѕРєРЅР° РїСЂРёР»РѕР¶РµРЅРёСЏ РІ dp (РїРѕ MediaQuery.sizeOf / LayoutBuilder, Р±РµР· РїСЂРёРІСЏР·РєРё Рє РѕСЂРёРµРЅС‚Р°С†РёРё). */
    fun windowWidthDp(act: Activity, measuredView: View? = null): Int {
        val d = act.resources.displayMetrics.density.coerceAtLeast(1f)
        val px = measuredView?.width?.takeIf { it > 0 } ?: act.resources.displayMetrics.widthPixels
        return (px / d).toInt()
    }

    /** Р‘РµР·РѕРїР°СЃРЅС‹Р№ РЅРёР¶РЅРёР№ РѕС‚СЃС‚СѓРї СЃ СѓС‡С‘С‚РѕРј СЃРёСЃС‚РµРјРЅРѕР№ РїР°РЅРµР»Рё (Р±РµР· РѕР±РѕСЂР°С‡РёРІР°РЅРёСЏ СЃРїРёСЃРєР° РІ SafeArea). */
    @Suppress("DEPRECATION")
    fun bottomPaddingPx(view: View, minimumDp: Int = AppSpacing.LG): Int {
        val minPx = dp(view.context, minimumDp)
        val sysBottom = try {
            view.rootWindowInsets?.systemWindowInsetBottom ?: 0
        } catch (_: Throwable) { 0 }
        return if (sysBottom > minPx) sysBottom else minPx
    }

    /** Р—Р°РєСЂС‹РІР°РµС‚ РєР»Р°РІРёР°С‚СѓСЂСѓ Рё СЃРЅРёРјР°РµС‚ С„РѕРєСѓСЃ РїРµСЂРµРґ РѕС‚РєСЂС‹С‚РёРµРј РґРёР°Р»РѕРіРѕРІ, С€С‚РѕСЂРѕРє Рё РїРёРєРµСЂРѕРІ (Р°РЅР°Р»РѕРі FocusManager.primaryFocus.unfocus). */
    fun hideKeyboard(act: Activity) {
        try {
            val v = act.currentFocus ?: act.window?.decorView
            if (v != null) {
                val imm = act.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                imm?.hideSoftInputFromWindow(v.windowToken, 0)
                v.clearFocus()
            }
        } catch (_: Exception) {}
    }

    /** РќР°СЃС‚СЂРѕР№РєР° РїРѕР»СЏ Р»РѕРіРёРЅР°/РїР°СЂРѕР»СЏ: СЃРёСЃС‚РµРјРЅРѕРµ Р°РІС‚РѕР·Р°РїРѕР»РЅРµРЅРёРµ, Р±РµР· Р°РІС‚РѕРєРѕСЂСЂРµРєС†РёРё, Next/Done. */
    fun configureAuthField(
        edit: EditText,
        isPassword: Boolean,
        onDone: (() -> Unit)? = null
    ) {
        if (Build.VERSION.SDK_INT >= 26) {
            edit.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_YES
            edit.setAutofillHints(
                if (isPassword) View.AUTOFILL_HINT_PASSWORD else View.AUTOFILL_HINT_USERNAME
            )
        }
        edit.inputType = if (isPassword) {
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        } else {
            // Без TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, чтобы не ломать кириллическую раскладку клавиатуры (фамилии в СГО)
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        edit.imeOptions = if (isPassword) EditorInfo.IME_ACTION_DONE else EditorInfo.IME_ACTION_NEXT
        if (isPassword && onDone != null) {
            edit.setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_DONE || actionId == EditorInfo.IME_ACTION_GO) {
                    onDone()
                    true
                } else false
            }
        }
    }

    /** РџРѕР»Рµ РґР»СЏ С‚РµС…РЅРёС‡РµСЃРєРёС… Р·РЅР°С‡РµРЅРёР№ (РїРѕРёСЃРє, API-РєР»СЋС‡, URL): Р±РµР· Р°РІС‚РѕРєРѕСЂСЂРµРєС†РёРё, Р±РµР· РјР°СЃРєРёСЂРѕРІРєРё РїР°СЂРѕР»СЏ. */
    fun configureNonSentenceField(edit: EditText, imeAction: Int = EditorInfo.IME_ACTION_DONE) {
        edit.inputType = (edit.inputType and InputType.TYPE_TEXT_FLAG_AUTO_CORRECT.inv()) or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        edit.imeOptions = imeAction
    }

    /** РўР°Р±Р»РёС‡РЅС‹Рµ С†РёС„СЂС‹ РґР»СЏ СЃС‡С‘С‚С‡РёРєРѕРІ, С‚Р°Р№РјРµСЂРѕРІ, Р±Р°Р»Р»РѕРІ Рё РІРµСЃРѕРІ. */
    fun applyTabular(tv: TextView) {
        tv.fontFeatureSettings = "tnum"
    }

    /** Р’С‹СЂР°Р·РёС‚РµР»СЊРЅС‹Р№ Р·Р°РіРѕР»РѕРІРѕРє РІ СЃС‚РёР»Рµ Precision Editorial. */
    fun applyDisplayTitle(tv: TextView, sizeSp: Float = 22f) {
        tv.textSize = sizeSp
        tv.typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        tv.letterSpacing = -0.025f
        tv.includeFontPadding = false
    }

    /** Р“Р°СЂР°РЅС‚РёСЂСѓРµС‚ РєРѕРјС„РѕСЂС‚РЅСѓСЋ РјРёРЅРёРјР°Р»СЊРЅСѓСЋ РѕР±Р»Р°СЃС‚СЊ РЅР°Р¶Р°С‚РёСЏ >= 48dp. */
    fun ensureMinTapHeight(v: View, minDp: Int = 44) {
        v.minimumHeight = dp(v.context, minDp)
    }

    /** Р“РѕСЂРёР·РѕРЅС‚Р°Р»СЊРЅР°СЏ Р»РµРЅС‚Р° РѕС‚ РєСЂР°СЏ РґРѕ РєСЂР°СЏ СЌРєСЂР°РЅР° Р±РµР· РѕР±СЂРµР·РєРё РїРѕ РєСЂР°СЏРј. */
    fun edgeToEdgeHScroll(c: Context, horizontalPadDp: Int = AppSpacing.LG): HorizontalScrollView =
        HorizontalScrollView(c).apply {
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
            val hp = dp(c, horizontalPadDp)
            setPadding(hp, dp(c, 2), hp, dp(c, 4))
        }

    /** Р§РµР»РѕРІРµРєРѕС‡РёС‚Р°РµРјР°СЏ РґР°С‚Р°: РЎРµРіРѕРґРЅСЏ / Р’С‡РµСЂР° / Р—Р°РІС‚СЂР° / 12 РґРµРє. */
    fun formatDayOrDate(date: LocalDate?): String {
        if (date == null) return "вЂ”"
        val today = LocalDate.now()
        return when (date) {
            today -> "РЎРµРіРѕРґРЅСЏ"
            today.minusDays(1) -> "Р’С‡РµСЂР°"
            today.plusDays(1) -> "Р—Р°РІС‚СЂР°"
            else -> "${date.dayOfMonth} ${shortMonths[date.monthValue - 1]}"
        }
    }

    fun formatIsoDayOrDate(iso: String?): String {
        if (!iso.isUsable()) return "вЂ”"
        return try {
            formatDayOrDate(LocalDate.parse(iso!!.trim().take(10), DateTimeFormatter.ISO_LOCAL_DATE))
        } catch (_: Exception) {
            iso.orPlaceholder()
        }
    }

    /** РџР»Р°РІРЅРѕРµ РїРѕСЏРІР»РµРЅРёРµ РёР·РѕР±СЂР°Р¶РµРЅРёСЏ СЃ Р±РµР·РѕРїР°СЃРЅС‹Рј С„РѕР»Р»Р±СЌРєРѕРј (Р±РµР· СЃРєР°С‡РєР° РІРµСЂСЃС‚РєРё). */
    fun bindImageFadeIn(iv: ImageView, bmp: Bitmap?, placeholderCol: Int) {
        iv.setBackgroundColor(placeholderCol)
        if (bmp != null) {
            iv.alpha = 0f
            iv.setImageBitmap(bmp)
            iv.animate().alpha(1f).setDuration(200L).start()
        } else {
            iv.setImageDrawable(null)
            iv.alpha = 1f
        }
    }

    /**
     * РђРґР°РїС‚РёРІРЅР°СЏ СЃРµС‚РєР° РєР°СЂС‚РѕС‡РµРє (Р°РЅР°Р»РѕРі SliverGridDelegateWithMaxCrossAxisExtent):
     * РЅР° СѓР·РєРёС… СЌРєСЂР°РЅР°С… вЂ” 1 РєРѕР»РѕРЅРєР°, РЅР° РїР»Р°РЅС€РµС‚Р°С…/РіРѕСЂРёР·РѕРЅС‚Р°Р»СЊРЅРѕРј РѕРєРЅРµ >= 600dp вЂ” 2 РєРѕР»РѕРЅРєРё,
     * РЅР° РѕС‡РµРЅСЊ С€РёСЂРѕРєРёС… >= 980dp вЂ” РґРѕ 3 РєРѕР»РѕРЅРѕРє.
     */
    fun addResponsiveGrid(
        act: Activity,
        parent: LinearLayout,
        items: List<View>,
        contentWidthDp: Int,
        minCardWidthDp: Int = 300,
        maxColumns: Int = 2,
        gapDp: Int = 10
    ) {
        if (items.isEmpty()) return
        val cols = (contentWidthDp / minCardWidthDp).coerceIn(1, maxColumns)
        val gapPx = dp(act, gapDp)
        if (cols <= 1) {
            items.forEachIndexed { idx, v ->
                parent.addView(
                    v,
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        if (idx < items.lastIndex) bottomMargin = gapPx
                    }
                )
            }
            return
        }
        var i = 0
        while (i < items.size) {
            val row = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                isBaselineAligned = false
            }
            for (c in 0 until cols) {
                val itemIdx = i + c
                val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (c < cols - 1) rightMargin = gapPx
                }
                if (itemIdx < items.size) {
                    row.addView(items[itemIdx], lp)
                } else {
                    row.addView(View(act), lp)
                }
            }
            val isLastRow = (i + cols) >= items.size
            parent.addView(
                row,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    if (!isLastRow) bottomMargin = gapPx
                }
            )
            i += cols
        }
    }

    /** Р¦РµРЅС‚СЂРёСЂСѓСЋС‰РёР№ РєРѕРЅС‚РµР№РЅРµСЂ СЃ РѕРіСЂР°РЅРёС‡РµРЅРёРµРј maxWidth (Р°РЅР°Р»РѕРі Center + ConstrainedBox РґР»СЏ С„РѕСЂРј РЅР° С€РёСЂРѕРєРёС… СЌРєСЂР°РЅР°С…). */
    fun constrainCentered(act: Activity, child: View, maxWidthDp: Int = MAX_FORM_WIDTH_DP, currentWidthDp: Int): View {
        if (currentWidthDp <= maxWidthDp + 24) return child
        val wrap = FrameLayout(act).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        wrap.addView(
            child,
            FrameLayout.LayoutParams(dp(act, maxWidthDp), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL)
        )
        return wrap
    }

    /** Р’С‹СЂР°Р·РёС‚РµР»СЊРЅРѕРµ РїСѓСЃС‚РѕРµ СЃРѕСЃС‚РѕСЏРЅРёРµ СЃ РёРєРѕРЅРєРѕР№, Р·Р°РіРѕР»РѕРІРєРѕРј Рё РїРѕРґСЃРєР°Р·РєРѕР№. */
    fun buildEmptyState(
        act: Activity,
        pal: Palette,
        cardFill: Int,
        iconRes: Int,
        title: String,
        subtitle: String = ""
    ): View {
        val d = act.resources.displayMetrics.density
        val box = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = pal.box(cardFill, pal.border, 18f, d)
            setPadding(dp(act, 20), dp(act, 28), dp(act, 20), dp(act, 28))
        }
        val icRing = FrameLayout(act).apply {
            background = pal.box(pal.badgeBg, pal.borderSoft, 14f, d)
        }
        icRing.addView(ImageView(act).apply {
            setImageResource(iconRes)
            setColorFilter(pal.muted)
        }, FrameLayout.LayoutParams(dp(act, 22), dp(act, 22), Gravity.CENTER))
        box.addView(icRing, LinearLayout.LayoutParams(dp(act, 48), dp(act, 48)).apply { bottomMargin = dp(act, 12) })

        box.addView(TextView(act).apply {
            text = title
            textSize = 15f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(pal.text)
            gravity = Gravity.CENTER
        })
        if (subtitle.isUsable()) {
            box.addView(TextView(act).apply {
                text = subtitle
                textSize = 12.5f
                setTextColor(pal.muted)
                gravity = Gravity.CENTER
                setLineSpacing(dp(act, 2).toFloat(), 1f)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(act, 5)
            })
        }
        return box
    }
}

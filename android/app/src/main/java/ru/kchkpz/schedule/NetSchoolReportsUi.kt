package ru.kchkpz.schedule

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Date
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Нативный раздел «Отчёты» Сетевого города (poo.susu.ru):
 * - Каталог из 8 отчётов в 2 группах («Итоги успеваемости» и «Текущая успеваемость и посещаемость»)
 *   с выделенной карточкой «Информационное письмо для родителей»
 * - Встроенный генератор и просмотрщик всех 8 отчётов с выбором недели / периода,
 *   кнопками «Сформировать», «Копировать» и «Поделиться»
 * - Все расчёты среднего балла выполняются строго по числовым оценкам (точки «•» исключены)
 */
class NetSchoolReportsUi(
    private val act: Activity,
    private val getPal: () -> Palette,
    private val haptic: (View) -> Unit,
    private val onStateChanged: () -> Unit
) {
    private enum class ReportKind(
        val group: Int,
        val title: String,
        val subtitle: String,
        val iconRes: Int,
        val usesWeek: Boolean = false,
        val usesPeriod: Boolean = false
    ) {
        FINAL_MARKS(
            group = 1,
            title = "Итоговые отметки",
            subtitle = "Итоговые, официальные и средневзвешенные баллы",
            iconRes = R.drawable.ic_award
        ),
        AVG_SCORE(
            group = 1,
            title = "Средний балл",
            subtitle = "Рейтинг предметов по средневзвешенному баллу",
            iconRes = R.drawable.ic_chart
        ),
        AVG_DYNAMICS(
            group = 1,
            title = "Динамика среднего балла",
            subtitle = "Изменение среднего балла по неделям семестра",
            iconRes = R.drawable.ic_sliders
        ),
        STUDENT_PERF(
            group = 2,
            title = "Отчёт об успеваемости ученика",
            subtitle = "Все оценки с весами, типами работ и комментариями",
            iconRes = R.drawable.ic_file_text,
            usesPeriod = true
        ),
        STUDENT_PERF_ATTEND(
            group = 2,
            title = "Отчёт об успеваемости и посещаемости ученика",
            subtitle = "Оценки по предметам и сводка пропусков (Н, У, Б, ОП)",
            iconRes = R.drawable.ic_calendar,
            usesPeriod = true
        ),
        QUALITY_SUMMARY(
            group = 2,
            title = "Итоги успеваемости и качества знаний",
            subtitle = "% успеваемости, % качества знаний, СОУ и зона риска",
            iconRes = R.drawable.ic_graduation
        ),
        JOURNAL_ACCESS(
            group = 2,
            title = "Отчёт о доступе к классному журналу",
            subtitle = "Синхронизация, профиль, объём данных и переход в СГО",
            iconRes = R.drawable.ic_clock
        ),
        PARENT_LETTER(
            group = 2,
            title = "Информационное письмо для родителей",
            subtitle = "Сводка оценок и пропусков за последнюю неделю обучающегося",
            iconRes = R.drawable.ic_users,
            usesWeek = true
        )
    }

    private enum class PeriodFilter(val label: String, val daysBack: Long?) {
        ALL("Весь период", null),
        DAYS_30("30 дней", 30L),
        DAYS_14("14 дней", 14L),
        DAYS_7("7 дней", 7L)
    }

    private data class WeeklyPoint(
        val weekStart: LocalDate,
        val weekEnd: LocalDate,
        val markCount: Int,
        val weekAvg: Double,
        val cumulativeAvg: Double,
        val delta: Double?
    )

    private var activeReport: ReportKind? = null
    private var selectedWeekStart: LocalDate? = null
    private var periodFilter: PeriodFilter = PeriodFilter.ALL
    private var generatedAtMs: Long = 0L

    private val density: Float get() = act.resources.displayMetrics.density
    private val pal: Palette get() = getPal()

    private fun dp(v: Int): Int = (v * density).toInt()
    private fun lpMatchWrap(top: Int = 0, bottom: Int = 0) =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = top
            bottomMargin = bottom
        }

    private val monthsShort = arrayOf(
        "янв", "фев", "мар", "апр", "май", "июн",
        "июл", "авг", "сен", "окт", "ноя", "дек"
    )

    private val absenceCodes = setOf("Н", "У", "Б", "О", "ОТ", "ОП", "УП", "НП", "ОСВ")

    /** Открыт ли сейчас конкретный отчёт (можно использовать для обработки кнопки «Назад»). */
    val isViewingReport: Boolean get() = activeReport != null

    /** Закрывает открытый отчёт и возвращает к каталогу; возвращает true, если отчёт был открыт. */
    fun closeReport(): Boolean {
        if (activeReport == null) return false
        activeReport = null
        onStateChanged()
        return true
    }

    /** Сбрасывает состояние вкладки (например, при выходе из аккаунта СГО). */
    fun reset() {
        activeReport = null
        selectedWeekStart = null
        periodFilter = PeriodFilter.ALL
        generatedAtMs = 0L
    }

    // =========================================================================
    // ПУБЛИЧНАЯ ТОЧКА ВХОДА
    // =========================================================================

    fun buildView(snap: SgoSnapshot): View {
        val current = activeReport
        return if (current == null) {
            buildCatalogView(snap)
        } else {
            buildReportViewer(current, snap)
        }
    }

    // =========================================================================
    // МАТЕМАТИКА ОЦЕНОК (СТРОГО БЕЗ ТОЧЕК «•»)
    // =========================================================================

    private fun normSubj(s: String): String =
        s.trim().replace(Regex("\\s+"), " ").lowercase(Locale.getDefault())

    /** Средневзвешенный балл строго по числовым оценкам (numericMark != null); точки «•» исключены. */
    private fun numericWeightedAvg(marks: List<SgoMarkItem>): Double? {
        var wSum = 0.0
        var wTot = 0.0
        var sSum = 0
        var sCnt = 0
        for (m in marks) {
            val v = m.numericMark ?: continue
            sSum += v
            sCnt++
            if (m.weight > 0) {
                wSum += v.toDouble() * m.weight.toDouble()
                wTot += m.weight.toDouble()
            }
        }
        return when {
            wTot > 0.0 -> wSum / wTot
            sCnt > 0 -> sSum.toDouble() / sCnt
            else -> null
        }
    }

    /** Среднее арифметическое строго по числовым оценкам. */
    private fun numericSimpleAvg(marks: List<SgoMarkItem>): Double? {
        var sum = 0
        var cnt = 0
        for (m in marks) {
            val v = m.numericMark ?: continue
            sum += v
            cnt++
        }
        return if (cnt > 0) sum.toDouble() / cnt else null
    }

    /** Средний балл по предмету: официальный из СГО либо средневзвешенный по числовым оценкам (без точек). */
    private fun subjectNumericAvg(s: SgoSubjectSummary): Double? =
        s.officialAvg?.takeIf { it.isFinite() && it > 0.0 } ?: numericWeightedAvg(s.marks)

    /** Общий средний балл строго без учёта точек «•» (совпадает со строкой «Итого» СГО). */
    private fun overallNumericGpa(snap: SgoSnapshot): Double? =
        snap.overallGpa()?.takeIf { it.isFinite() && it > 0.0 } ?: numericWeightedAvg(snap.allMarks())

    private fun countMarks(marks: List<SgoMarkItem>): IntArray {
        val c = IntArray(4)
        for (m in marks) {
            when (m.numericMark) {
                5 -> c[0]++
                4 -> c[1]++
                3 -> c[2]++
                2 -> c[3]++
            }
        }
        return c
    }

    private fun parseIsoSafe(iso: String): LocalDate? = try {
        val clean = iso.trim().take(10)
        if (clean.length == 10 && clean[4] == '-' && clean[7] == '-') LocalDate.parse(clean) else null
    } catch (_: Exception) {
        null
    }

    private fun defaultWeekStart(snap: SgoSnapshot): LocalDate {
        val todayMon = LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val todayEnd = todayMon.plusDays(6)
        val allDates = ArrayList<LocalDate>()
        for (m in snap.allMarks()) {
            if (m.numericMark != null || m.markText.uppercase(Locale.getDefault()) in absenceCodes) {
                parseIsoSafe(m.dateIso)?.let { allDates.add(it) }
            }
        }
        if (allDates.any { !it.isBefore(todayMon) && !it.isAfter(todayEnd) }) {
            return todayMon
        }
        val latest = allDates.maxOrNull()
        if (latest != null) {
            return latest.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        }
        val latestDay = snap.days.mapNotNull { parseIsoSafe(it.dateIso) }.maxOrNull()
        return latestDay?.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)) ?: todayMon
    }

    private fun activeWeekStart(snap: SgoSnapshot): LocalDate =
        selectedWeekStart ?: defaultWeekStart(snap)

    private fun filterMarksByPeriod(marks: List<SgoMarkItem>): List<SgoMarkItem> {
        val back = periodFilter.daysBack ?: return marks
        val latestDate = marks.mapNotNull { parseIsoSafe(it.dateIso) }.maxOrNull() ?: LocalDate.now()
        val anchor = if (latestDate.isAfter(LocalDate.now())) latestDate else LocalDate.now()
        val cutoff = anchor.minusDays(back - 1)
        return marks.filter { m ->
            val d = parseIsoSafe(m.dateIso) ?: return@filter false
            !d.isBefore(cutoff)
        }
    }

    /** Сохраняет естественный порядок предметов из СГО (officialSubjects + дневник), без дублей. */
    private fun orderedSubjects(snap: SgoSnapshot, summaries: List<SgoSubjectSummary>): List<Pair<String, SgoSubjectSummary?>> {
        val sumMap = HashMap<String, SgoSubjectSummary>()
        for (s in summaries) sumMap[normSubj(s.subject)] = s
        val seen = LinkedHashMap<String, String>()
        for (os in snap.officialSubjects) {
            val k = normSubj(os.subject)
            if (k.startsWith("итого") || k.startsWith("всего") || k.startsWith("средний балл")) continue
            if (k.isNotEmpty() && !seen.containsKey(k)) seen[k] = os.subject.trim()
        }
        for (d in snap.days) {
            for (l in d.lessons) {
                val k = normSubj(l.subject)
                if (k.isNotEmpty() && !seen.containsKey(k)) seen[k] = l.subject.trim()
            }
        }
        for (s in summaries) {
            val k = normSubj(s.subject)
            if (k.isNotEmpty() && !seen.containsKey(k)) seen[k] = s.subject.trim()
        }
        return seen.entries.map { (k, display) -> display to sumMap[k] }
    }

    private fun computeWeeklyDynamics(snap: SgoSnapshot): List<WeeklyPoint> {
        val numeric = snap.allMarks()
            .filter { it.numericMark != null }
            .mapNotNull { m -> parseIsoSafe(m.dateIso)?.let { d -> d to m } }
            .sortedBy { it.first }
        if (numeric.isEmpty()) return emptyList()

        val byWeek = LinkedHashMap<LocalDate, MutableList<SgoMarkItem>>()
        for ((d, m) in numeric) {
            val mon = d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            byWeek.getOrPut(mon) { ArrayList() }.add(m)
        }

        val out = ArrayList<WeeklyPoint>()
        val running = ArrayList<SgoMarkItem>()
        var prevCum: Double? = null
        for ((mon, list) in byWeek) {
            val wAvg = numericWeightedAvg(list) ?: continue
            running.addAll(list)
            val cumAvg = numericWeightedAvg(running) ?: wAvg
            val delta = prevCum?.let { cumAvg - it }
            out.add(WeeklyPoint(mon, mon.plusDays(6), list.size, wAvg, cumAvg, delta))
            prevCum = cumAvg
        }
        return out
    }

    private fun estimateMarksNeeded(marks: List<SgoMarkItem>, target: Double, grade: Int): Int? {
        val cur = numericWeightedAvg(marks) ?: return null
        if (cur >= target) return 0
        if (grade.toDouble() <= target) return null
        var wSum = 0.0
        var wTot = 0.0
        for (m in marks) {
            val v = m.numericMark ?: continue
            val w = if (m.weight > 0) m.weight.toDouble() else 10.0
            wSum += v.toDouble() * w
            wTot += w
        }
        if (wTot <= 0.0) return null
        val step = 10.0
        val denom = (grade.toDouble() - target) * step
        if (denom <= 0.0) return null
        val n = ceil((target * wTot - wSum) / denom).toInt().coerceAtLeast(1)
        return n.takeIf { it <= 30 }
    }

    // =========================================================================
    // ФОРМАТИРОВАНИЕ И СЕМАНТИЧЕСКИЕ ЦВЕТА
    // =========================================================================

    private fun fmtAvgDot(v: Double?): String =
        if (v != null && v.isFinite()) String.format(Locale.US, "%.2f", v) else "—"

    private fun fmtAvgComma(v: Double?): String =
        if (v != null && v.isFinite()) String.format(Locale.US, "%.2f", v).replace('.', ',') else ""

    private fun fmtShortDate(iso: String): String {
        val d = parseIsoSafe(iso) ?: return iso
        return "${d.dayOfMonth} ${monthsShort[d.monthValue - 1]}"
    }

    private fun fmtDotShortDate(d: LocalDate): String =
        "${d.dayOfMonth}.${d.monthValue}.${(d.year % 100).toString().padStart(2, '0')}"

    private fun fmtWeekRange(mon: LocalDate): String =
        "${fmtDotShortDate(mon)} - ${fmtDotShortDate(mon.plusDays(6))}"

    private fun fmtWeekShort(mon: LocalDate): String {
        val sun = mon.plusDays(6)
        return if (mon.monthValue == sun.monthValue) {
            "${mon.dayOfMonth}–${sun.dayOfMonth} ${monthsShort[mon.monthValue - 1]}"
        } else {
            "${mon.dayOfMonth} ${monthsShort[mon.monthValue - 1]}–${sun.dayOfMonth} ${monthsShort[sun.monthValue - 1]}"
        }
    }

    private fun decodeAttendance(code: String): String = when (code.uppercase(Locale.getDefault())) {
        "Н", "НП" -> "Неуважительный пропуск"
        "У", "УП" -> "Уважительная причина"
        "Б" -> "Болезнь"
        "ОП" -> "Опоздание"
        "О", "ОТ" -> "Отсутствие"
        "ОСВ" -> "Освобождение"
        else -> "Отметка посещаемости"
    }

    private fun gradeColor(mark: Double?): Int {
        if (mark == null || !mark.isFinite()) return Color.parseColor("#818CF8")
        return when {
            mark >= 4.5 -> Color.parseColor("#22C55E")
            mark >= 3.5 -> Color.parseColor("#3B82F6")
            mark >= 2.5 -> Color.parseColor("#EAB308")
            else -> Color.parseColor("#EF4444")
        }
    }

    private fun gradeTextColor(base: Int): Int {
        if (!pal.light) {
            return when (base) {
                Color.parseColor("#22C55E") -> Color.parseColor("#4ADE80")
                Color.parseColor("#3B82F6") -> Color.parseColor("#60A5FA")
                Color.parseColor("#EAB308") -> Color.parseColor("#FACC15")
                Color.parseColor("#EF4444") -> Color.parseColor("#F87171")
                Color.parseColor("#818CF8") -> Color.parseColor("#A5B4FC")
                else -> Color.parseColor("#D4D4D8")
            }
        }
        return when (base) {
            Color.parseColor("#22C55E") -> Color.parseColor("#15803D")
            Color.parseColor("#3B82F6") -> Color.parseColor("#1D4ED8")
            Color.parseColor("#EAB308") -> Color.parseColor("#A16207")
            Color.parseColor("#EF4444") -> Color.parseColor("#B91C1C")
            Color.parseColor("#818CF8") -> Color.parseColor("#4F46E5")
            else -> Color.parseColor("#52525B")
        }
    }

    private fun alphaCol(col: Int, a: Int): Int =
        Color.argb(a.coerceIn(0, 255), Color.red(col), Color.green(col), Color.blue(col))

    private fun iconView(resId: Int, sizeDp: Int, tint: Int): ImageView =
        ImageView(act).apply {
            setImageResource(resId)
            setColorFilter(tint)
            layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
        }

    private fun attachPressScale(v: View) {
        v.setOnTouchListener { view, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> view.animate().scaleX(0.98f).scaleY(0.98f).setDuration(85).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    view.animate().scaleX(1f).scaleY(1f).setDuration(130).start()
            }
            false
        }
    }

    private fun numText(
        txt: String,
        sizeSp: Float,
        color: Int,
        bold: Boolean = false,
        gravity: Int = Gravity.START
    ): TextView = TextView(act).apply {
        text = txt
        textSize = sizeSp
        setTextColor(color)
        this.gravity = gravity
        includeFontPadding = false
        fontFeatureSettings = "tnum"
        typeface = Typeface.create("sans-serif-medium", if (bold) Typeface.BOLD else Typeface.NORMAL)
    }

    private fun markBadge(text: String, numeric: Int?, isAbsence: Boolean = false, weight: Int = 0): View {
        val base = when {
            numeric != null -> gradeColor(numeric.toDouble())
            isAbsence -> Color.parseColor("#818CF8")
            else -> Color.parseColor("#EF4444")
        }
        val fg = gradeTextColor(base)
        val fillA = if (pal.light) 0x1A else 0x22
        val bdrA = if (pal.light) 0x46 else 0x48
        val box = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = pal.box(alphaCol(base, fillA), alphaCol(base, bdrA), 8f, density)
            setPadding(dp(7), dp(4), dp(7), dp(4))
            minimumWidth = dp(28)
        }
        box.addView(numText(text, 13f, fg, bold = true, gravity = Gravity.CENTER))
        if (weight > 0 && numeric != null) {
            box.addView(numText(weight.toString(), 8.5f, alphaCol(fg, if (weight >= 20) 235 else 170), bold = weight >= 20).apply {
                setPadding(dp(2), dp(4), 0, 0)
            })
        }
        return box
    }

    private fun openPortalInBrowser() {
        try {
            act.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(NetSchoolApi.PORTAL_URL)))
        } catch (_: Exception) {
            Toast.makeText(act, "Не удалось открыть браузер", Toast.LENGTH_SHORT).show()
        }
    }

    private fun copyText(label: String, text: String) {
        try {
            val cm = act.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText(label, text))
            Toast.makeText(act, "Отчёт скопирован", Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {
            Toast.makeText(act, "Не удалось скопировать", Toast.LENGTH_SHORT).show()
        }
    }

    private fun shareText(title: String, text: String) {
        try {
            val i = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, title)
                putExtra(Intent.EXTRA_TEXT, text)
            }
            act.startActivity(Intent.createChooser(i, "Поделиться отчётом"))
        } catch (_: Exception) {
            Toast.makeText(act, "Не удалось открыть меню отправки", Toast.LENGTH_SHORT).show()
        }
    }

    // =========================================================================
    // 1. КАТАЛОГ ОТЧЁТОВ (Скриншот 3 + выделенная карточка из Скриншота 1)
    // =========================================================================

    private fun buildCatalogView(snap: SgoSnapshot): View {
        val root = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = lpMatchWrap()
        }

        val summaries = snap.subjectSummaries()
        val allMarks = snap.allMarks()
        val numericCount = allMarks.count { it.numericMark != null }
        val gpa = overallNumericGpa(snap)
        val absCount = snap.absences().size
        val weeksCount = computeWeeklyDynamics(snap).size

        // Компактная шапка раздела с ключевым средним баллом
        val headCard = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = pal.cardBg(16f, density)
            setPadding(dp(15), dp(13), dp(15), dp(13))
        }
        val headLeft = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        headLeft.addView(TextView(act).apply {
            text = "Отчёты Сетевого города"
            textSize = 15.5f
            setTextColor(pal.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            includeFontPadding = false
        })
        val subLine = listOf(
            snap.termName.ifBlank { "Текущий период" },
            snap.className,
            if (snap.isDemo) "демо" else ""
        ).filter { it.isNotBlank() }.joinToString(" · ")
        headLeft.addView(TextView(act).apply {
            text = subLine
            textSize = 12f
            setTextColor(pal.muted)
            setPadding(0, dp(3), 0, 0)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        headCard.addView(headLeft, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val gpaPill = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            setPadding(dp(10), 0, 0, 0)
        }
        gpaPill.addView(
            numText(
                fmtAvgDot(gpa),
                20f,
                if (pal.isMySchool) Color.WHITE else gradeTextColor(gradeColor(gpa)),
                bold = true,
                gravity = Gravity.END
            )
        )
        gpaPill.addView(
            numText("$numericCount оц.", 11f, pal.muted, gravity = Gravity.END).apply {
                setPadding(0, dp(2), 0, 0)
            }
        )
        headCard.addView(gpaPill)
        root.addView(headCard, lpMatchWrap(bottom = dp(14)))

        // --- ГРУППА 1: Итоги успеваемости ---
        root.addView(sectionHeader("Итоги успеваемости"), lpMatchWrap(bottom = dp(8)))
        val g1Card = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = pal.cardBg(16f, density)
        }
        val g1Items = listOf(
            ReportKind.FINAL_MARKS to "${summaries.size} предм.",
            ReportKind.AVG_SCORE to fmtAvgDot(gpa),
            ReportKind.AVG_DYNAMICS to if (weeksCount > 0) "$weeksCount нед." else "—"
        )
        g1Items.forEachIndexed { idx, (kind, badgeTxt) ->
            g1Card.addView(buildCatalogRow(kind, badgeTxt, snap), lpMatchWrap())
            if (idx < g1Items.lastIndex) {
                g1Card.addView(hairlineDivider())
            }
        }
        root.addView(g1Card, lpMatchWrap(bottom = dp(16)))

        // --- ГРУППА 2: Текущая успеваемость и посещаемость ---
        root.addView(sectionHeader("Текущая успеваемость и посещаемость"), lpMatchWrap(bottom = dp(8)))
        val g2Card = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = pal.cardBg(16f, density)
        }
        val counts = countMarks(allMarks)
        val totalNum = counts.sum()
        val qualityPct = if (totalNum > 0) ((counts[0] + counts[1]) * 100.0 / totalNum).roundToInt() else 0
        val g2Regular = listOf(
            ReportKind.STUDENT_PERF to "$numericCount оц.",
            ReportKind.STUDENT_PERF_ATTEND to if (absCount > 0) "проп. $absCount" else "0 проп.",
            ReportKind.QUALITY_SUMMARY to if (totalNum > 0) "$qualityPct%" else "—",
            ReportKind.JOURNAL_ACCESS to "${snap.days.size} дн."
        )
        g2Regular.forEachIndexed { idx, (kind, badgeTxt) ->
            g2Card.addView(buildCatalogRow(kind, badgeTxt, snap), lpMatchWrap())
            if (idx < g2Regular.lastIndex) {
                g2Card.addView(hairlineDivider())
            }
        }
        root.addView(g2Card, lpMatchWrap(bottom = dp(12)))

        // Выделенная карточка #8 — «Информационное письмо для родителей» (Скриншот 1)
        root.addView(buildParentLetterHighlightCard(snap, gpa), lpMatchWrap(bottom = dp(12)))

        return root
    }

    private fun sectionHeader(title: String): TextView = TextView(act).apply {
        text = title
        textSize = 13.5f
        setTextColor(pal.text2)
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        setPadding(dp(2), 0, dp(2), 0)
    }

    private fun hairlineDivider(): View = View(act).apply {
        setBackgroundColor(pal.divider)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1).coerceAtLeast(1)).apply {
            leftMargin = dp(14)
            rightMargin = dp(14)
        }
    }

    private fun buildCatalogRow(kind: ReportKind, trailingMetric: String, snap: SgoSnapshot): View {
        val row = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = pal.ripple(ColorDrawable(Color.TRANSPARENT))
            setPadding(dp(14), dp(12), dp(12), dp(12))
            isClickable = true
            isFocusable = true
        }

        val icBox = FrameLayout(act).apply {
            background = pal.box(pal.surfaceRaised, pal.borderSoft, 10f, density)
            addView(iconView(kind.iconRes, 17, if (pal.isMySchool) Color.WHITE else pal.accent).apply {
                layoutParams = FrameLayout.LayoutParams(dp(17), dp(17), Gravity.CENTER)
            })
        }
        row.addView(icBox, LinearLayout.LayoutParams(dp(34), dp(34)).apply { rightMargin = dp(11) })

        val txtCol = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        txtCol.addView(TextView(act).apply {
            text = kind.title
            textSize = 14f
            setTextColor(pal.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        txtCol.addView(TextView(act).apply {
            text = kind.subtitle
            textSize = 11.5f
            setTextColor(pal.muted)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(2), 0, 0)
        })
        row.addView(txtCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        if (trailingMetric.isNotBlank()) {
            row.addView(
                numText(trailingMetric, 11.5f, pal.muted, bold = true, gravity = Gravity.END).apply {
                    setPadding(dp(8), 0, dp(4), 0)
                }
            )
        }
        row.addView(iconView(R.drawable.ic_chevron_right, 16, pal.dim))

        attachPressScale(row)
        row.setOnClickListener {
            haptic(it)
            openReport(kind, snap)
        }
        return row
    }

    /** Выделенная карточка «Информационное письмо для родителей» (Скриншот 1). */
    private fun buildParentLetterHighlightCard(snap: SgoSnapshot, gpa: Double?): View {
        val oliveAccent = if (pal.light) Color.parseColor("#4D7C0F") else Color.parseColor("#84CC16")
        val titleAccent = if (pal.light) Color.parseColor("#1D4ED8") else if (pal.isMySchool) Color.parseColor("#93C5FD") else Color.parseColor("#7DD3FC")

        val outer = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = pal.ripple(pal.cardBg(18f, density))
            isClickable = true
            isFocusable = true
        }

        // Верхняя зелёная акцентная полоса (в стиле Скриншота 1, аккуратно вписана без обрезки углов)
        val body = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(13), dp(16), dp(15))
        }
        val topBar = View(act).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(oliveAccent)
                cornerRadius = dp(99).toFloat()
            }
        }
        body.addView(topBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3)).apply {
            bottomMargin = dp(11)
        })

        body.addView(TextView(act).apply {
            text = "ИНФОРМАЦИОННОЕ\nПИСЬМО ДЛЯ РОДИТЕЛЕЙ"
            textSize = 15.5f
            setTextColor(titleAccent)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setLineSpacing(dp(2).toFloat(), 1f)
            includeFontPadding = false
        }, lpMatchWrap(bottom = dp(8)))

        body.addView(TextView(act).apply {
            text = "Сводка оценок и пропусков за последнюю неделю обучающегося"
            textSize = 13.5f
            setTextColor(pal.text)
            setLineSpacing(dp(2).toFloat(), 1f)
        }, lpMatchWrap(bottom = dp(6)))

        body.addView(TextView(act).apply {
            text = "(Группа отчётов «Текущая успеваемость и посещаемость»)"
            textSize = 12f
            setTextColor(pal.muted)
            setTypeface(Typeface.SANS_SERIF, Typeface.ITALIC)
        }, lpMatchWrap(bottom = dp(12)))

        val footerRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val weekMon = activeWeekStart(snap)
        val weekBadge = numText(
            "${fmtWeekRange(weekMon)} · ср. ${fmtAvgDot(gpa)}",
            11.5f,
            pal.text2,
            bold = true
        ).apply {
            background = pal.outlinePill(12f, density)
            setPadding(dp(10), dp(6), dp(10), dp(6))
        }
        footerRow.addView(weekBadge, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        footerRow.addView(View(act), LinearLayout.LayoutParams(0, 1, 1f))

        val iconTile = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = pal.box(alphaCol(oliveAccent, if (pal.light) 0x1A else 0x24), alphaCol(oliveAccent, 0x66), 12f, density)
            setPadding(dp(10), dp(7), dp(10), dp(7))
        }
        iconTile.addView(iconView(R.drawable.ic_chart, 18, oliveAccent))
        iconTile.addView(TextView(act).apply {
            text = "Открыть"
            textSize = 12f
            setTextColor(oliveAccent)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(6), 0, 0, 0)
        })
        footerRow.addView(iconTile)

        body.addView(footerRow, lpMatchWrap())
        outer.addView(body, lpMatchWrap())

        attachPressScale(outer)
        outer.setOnClickListener {
            haptic(it)
            openReport(ReportKind.PARENT_LETTER, snap)
        }
        return outer
    }

    private fun openReport(kind: ReportKind, snap: SgoSnapshot) {
        activeReport = kind
        if (kind.usesWeek && selectedWeekStart == null) {
            selectedWeekStart = defaultWeekStart(snap)
        }
        generatedAtMs = System.currentTimeMillis()
        onStateChanged()
    }

    // =========================================================================
    // 2. ОБЩАЯ ОБОЛОЧКА ГЕНЕРАТОРА / ПРОСМОТРЩИКА ОТЧЁТА
    // =========================================================================

    private fun buildReportViewer(kind: ReportKind, snap: SgoSnapshot): View {
        val root = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = lpMatchWrap()
        }

        // Верхняя панель: «← Все отчёты» + «Копировать» + «Поделиться»
        val navRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val backBtn = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = pal.ripple(pal.outlinePill(16f, density))
            setPadding(dp(8), dp(8), dp(12), dp(8))
            isClickable = true
            isFocusable = true
        }
        backBtn.addView(iconView(R.drawable.ic_chevron_left, 16, pal.text))
        backBtn.addView(TextView(act).apply {
            text = "Все отчёты"
            textSize = 13f
            setTextColor(pal.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(4), 0, 0, 0)
            includeFontPadding = false
        })
        attachPressScale(backBtn)
        backBtn.setOnClickListener {
            haptic(it)
            activeReport = null
            onStateChanged()
        }
        navRow.addView(backBtn)
        navRow.addView(View(act), LinearLayout.LayoutParams(0, 1, 1f))

        val copyBtn = compactActionPill(R.drawable.ic_copy, "Копировать") {
            copyText(kind.title, buildExportText(kind, snap))
        }
        val shareBtn = compactActionPill(R.drawable.ic_share, "Поделиться") {
            shareText(kind.title, buildExportText(kind, snap))
        }
        navRow.addView(copyBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            rightMargin = dp(6)
        })
        navRow.addView(shareBtn)
        root.addView(navRow, lpMatchWrap(bottom = dp(10)))

        // Карточка параметров и генерации отчёта
        val ctrlCard = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = pal.cardBg(16f, density)
            setPadding(dp(15), dp(14), dp(15), dp(14))
        }
        ctrlCard.addView(TextView(act).apply {
            text = kind.title
            textSize = 16f
            setTextColor(pal.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            includeFontPadding = false
        }, lpMatchWrap(bottom = dp(4)))

        val metaTxt = listOf(
            snap.studentName.ifBlank { "Обучающийся" },
            snap.className,
            snap.termName
        ).filter { it.isNotBlank() }.joinToString(" · ")
        ctrlCard.addView(TextView(act).apply {
            text = metaTxt
            textSize = 12f
            setTextColor(pal.muted)
        }, lpMatchWrap(bottom = dp(10)))

        if (kind.usesWeek) {
            ctrlCard.addView(buildWeekSelector(snap), lpMatchWrap(bottom = dp(10)))
        }
        if (kind.usesPeriod) {
            ctrlCard.addView(buildPeriodSelector(), lpMatchWrap(bottom = dp(10)))
        }

        // Кнопка «Сформировать» + метка времени
        val genRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val genBtn = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = pal.ripple(pal.primaryBtnBg(12f, density))
            setPadding(dp(14), dp(9), dp(14), dp(9))
            isClickable = true
            isFocusable = true
        }
        genBtn.addView(iconView(R.drawable.ic_refresh, 15, pal.primaryFg))
        genBtn.addView(TextView(act).apply {
            text = "Сформировать"
            textSize = 13f
            setTextColor(pal.primaryFg)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(6), 0, 0, 0)
            includeFontPadding = false
        })
        attachPressScale(genBtn)
        genBtn.setOnClickListener {
            haptic(it)
            generatedAtMs = System.currentTimeMillis()
            Toast.makeText(act, "Отчёт сформирован", Toast.LENGTH_SHORT).show()
            onStateChanged()
        }
        genRow.addView(genBtn)

        val stampStr = if (generatedAtMs > 0L) {
            "Обновлено " + SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(generatedAtMs))
        } else {
            "Без учёта точек (•)"
        }
        genRow.addView(
            numText(stampStr, 11.5f, pal.muted, gravity = Gravity.END).apply {
                setPadding(dp(10), 0, 0, 0)
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        ctrlCard.addView(genRow, lpMatchWrap())
        root.addView(ctrlCard, lpMatchWrap(bottom = dp(12)))

        // Тело конкретного отчёта
        val bodyView: View = when (kind) {
            ReportKind.PARENT_LETTER -> buildParentLetterBody(snap)
            ReportKind.FINAL_MARKS -> buildFinalMarksBody(snap)
            ReportKind.AVG_SCORE -> buildAvgScoreBody(snap)
            ReportKind.AVG_DYNAMICS -> buildAvgDynamicsBody(snap)
            ReportKind.STUDENT_PERF -> buildStudentPerfBody(snap)
            ReportKind.STUDENT_PERF_ATTEND -> buildStudentPerfAttendBody(snap)
            ReportKind.QUALITY_SUMMARY -> buildQualitySummaryBody(snap)
            ReportKind.JOURNAL_ACCESS -> buildJournalAccessBody(snap)
        }
        root.addView(bodyView, lpMatchWrap(bottom = dp(14)))
        return root
    }

    private fun compactActionPill(iconRes: Int, label: String, onClick: () -> Unit): View {
        val btn = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = pal.ripple(pal.outlinePill(16f, density))
            setPadding(dp(10), dp(8), dp(10), dp(8))
            isClickable = true
            isFocusable = true
        }
        btn.addView(iconView(iconRes, 15, pal.text2))
        btn.addView(TextView(act).apply {
            text = label
            textSize = 12f
            setTextColor(pal.text2)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(5), 0, 0, 0)
            includeFontPadding = false
        })
        attachPressScale(btn)
        btn.setOnClickListener {
            haptic(it)
            onClick()
        }
        return btn
    }

    private fun buildWeekSelector(snap: SgoSnapshot): View {
        val weekMon = activeWeekStart(snap)
        val row = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = pal.box(pal.surfaceRaised, pal.borderSoft, 13f, density)
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }

        val prevBtn = FrameLayout(act).apply {
            background = pal.ripple(pal.box(Color.TRANSPARENT, 0, 10f, density))
            setPadding(dp(10), dp(8), dp(10), dp(8))
            isClickable = true
            isFocusable = true
            addView(iconView(R.drawable.ic_chevron_left, 17, pal.text).apply {
                layoutParams = FrameLayout.LayoutParams(dp(17), dp(17), Gravity.CENTER)
            })
            setOnClickListener {
                haptic(it)
                selectedWeekStart = weekMon.minusWeeks(1)
                generatedAtMs = System.currentTimeMillis()
                onStateChanged()
            }
        }
        val label = numText(
            "Неделя: ${fmtWeekRange(weekMon)}",
            12.5f,
            pal.text,
            bold = true,
            gravity = Gravity.CENTER
        ).apply {
            setPadding(dp(6), dp(8), dp(6), dp(8))
            isClickable = true
            isFocusable = true
            setOnClickListener {
                haptic(it)
                selectedWeekStart = defaultWeekStart(snap)
                generatedAtMs = System.currentTimeMillis()
                onStateChanged()
            }
        }
        val nextBtn = FrameLayout(act).apply {
            background = pal.ripple(pal.box(Color.TRANSPARENT, 0, 10f, density))
            setPadding(dp(10), dp(8), dp(10), dp(8))
            isClickable = true
            isFocusable = true
            addView(iconView(R.drawable.ic_chevron_right, 17, pal.text).apply {
                layoutParams = FrameLayout.LayoutParams(dp(17), dp(17), Gravity.CENTER)
            })
            setOnClickListener {
                haptic(it)
                selectedWeekStart = weekMon.plusWeeks(1)
                generatedAtMs = System.currentTimeMillis()
                onStateChanged()
            }
        }
        row.addView(prevBtn)
        row.addView(label, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(nextBtn)
        return row
    }

    private fun buildPeriodSelector(): View {
        val row = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            background = pal.box(pal.surfaceRaised, pal.borderSoft, 13f, density)
            setPadding(dp(3), dp(3), dp(3), dp(3))
        }
        PeriodFilter.values().forEach { pf ->
            val on = pf == periodFilter
            val btn = TextView(act).apply {
                text = pf.label
                textSize = 11.5f
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                includeFontPadding = false
                setPadding(dp(4), dp(8), dp(4), dp(8))
                background = if (on) pal.tabActiveDrawable(10f, density) else null
                setTextColor(if (on) (if (pal.isMySchool) Color.BLACK else pal.text) else pal.muted)
                typeface = Typeface.create("sans-serif-medium", if (on) Typeface.BOLD else Typeface.NORMAL)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    if (periodFilter != pf) {
                        haptic(it)
                        periodFilter = pf
                        generatedAtMs = System.currentTimeMillis()
                        onStateChanged()
                    }
                }
            }
            row.addView(btn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        return row
    }

    // =========================================================================
    // ОТЧЁТ 8: ИНФОРМАЦИОННОЕ ПИСЬМО ДЛЯ РОДИТЕЛЕЙ (Точная таблица из Скриншота 2)
    // =========================================================================

    private fun buildParentLetterBody(snap: SgoSnapshot): View {
        val root = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = lpMatchWrap()
        }

        val summaries = snap.subjectSummaries()
        val ordered = orderedSubjects(snap, summaries)
        val allMarks = snap.allMarks()
        val weekMon = activeWeekStart(snap)
        val weekSun = weekMon.plusDays(6)

        // Группируем оценки по нормализованному названию предмета
        val marksBySubj = HashMap<String, MutableList<SgoMarkItem>>()
        for (m in allMarks) {
            val k = normSubj(m.subject)
            if (k.isNotEmpty()) marksBySubj.getOrPut(k) { ArrayList() }.add(m)
        }

        // Проверяем, есть ли оценки/пропуски в воскресенье — по умолчанию 6 колонок Пн–Сб как на Скриншоте 2
        val sunIso = weekSun.format(DateTimeFormatter.ISO_LOCAL_DATE)
        val hasSundayItems = allMarks.any {
            it.dateIso == sunIso && (it.numericMark != null || it.markText.uppercase(Locale.getDefault()) in absenceCodes)
        }
        val dayCount = if (hasSundayItems) 7 else 6
        val weekDates = (0 until dayCount).map { weekMon.plusDays(it.toLong()) }
        val weekIsos = weekDates.map { it.format(DateTimeFormatter.ISO_LOCAL_DATE) }

        if (ordered.isEmpty()) {
            root.addView(buildEmptyCard("Нет предметов для формирования письма"), lpMatchWrap())
            return root
        }

        // Цвета сетки таблицы (адаптируются к Тёмной / Графитовой / Светлой / Стеклянной темам)
        val gridLine = when {
            pal.isMySchool -> Color.argb(66, 255, 255, 255)
            pal.light -> Color.parseColor("#D4D4D8")
            pal.isGlass -> Color.argb(68, 255, 255, 255)
            else -> Color.parseColor("#2E2E35")
        }
        val hdrBg = when {
            pal.isMySchool -> Color.parseColor("#16161B")
            pal.light -> Color.parseColor("#ECECE9")
            pal.isGlass -> Color.parseColor("#32FFFFFF")
            else -> Color.parseColor("#1F1F25")
        }
        val rowBgEven = when {
            pal.isMySchool -> Color.parseColor("#070709")
            pal.light -> Color.parseColor("#FFFFFF")
            pal.isGlass -> Color.parseColor("#18E6F4FF")
            else -> Color.parseColor("#121216")
        }
        val rowBgOdd = when {
            pal.isMySchool -> Color.parseColor("#0D0D11")
            pal.light -> Color.parseColor("#F8F8F6")
            pal.isGlass -> Color.parseColor("#24E6F4FF")
            else -> Color.parseColor("#17171C")
        }

        // Фиксированные ширины колонок для идеально ровной сетки
        val wSubj = dp(156)
        val wCnt = dp(34)
        val wAvg = dp(60)
        val wDay = dp(34)
        val wMidGroup = wCnt * 4 + wAvg
        val wRightGroup = wDay * dayCount

        val tableCard = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = pal.cardBg(16f, density)
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }

        val hintRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        hintRow.addView(TextView(act).apply {
            text = "Таблица успеваемости"
            textSize = 12.5f
            setTextColor(pal.text2)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        hintRow.addView(TextView(act).apply {
            text = "Прокрутите вправо →"
            textSize = 11f
            setTextColor(pal.muted)
        })
        tableCard.addView(hintRow, lpMatchWrap(bottom = dp(8)))

        val hsv = HorizontalScrollView(act).apply {
            isHorizontalScrollBarEnabled = true
        }
        val table = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
        }

        // --- Двухуровневая шапка таблицы (точная структура Скриншота 2) ---
        val hTop = dp(42)
        val hSub = dp(28)
        val hHeaderTotal = hTop + hSub

        val headerRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
        }

        // Колонка 1: «Предмет» (объединена на 2 строки заголовка)
        headerRow.addView(
            gridTextCell(
                txt = "Предмет",
                wPx = wSubj,
                hPx = hHeaderTotal,
                bg = hdrBg,
                border = gridLine,
                textCol = pal.text,
                bold = true,
                sizeSp = 12.5f,
                gravity = Gravity.CENTER,
                drawTop = true,
                drawLeft = true
            )
        )

        // Средняя группа: «Получено оценок с начала полугодия» + ("5" "4" "3" "2" Ср. балл)
        val midHeaderCol = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        midHeaderCol.addView(
            gridTextCell(
                txt = "Получено оценок\nс начала полугодия",
                wPx = wMidGroup,
                hPx = hTop,
                bg = hdrBg,
                border = gridLine,
                textCol = pal.text,
                bold = true,
                sizeSp = 11.5f,
                gravity = Gravity.CENTER,
                drawTop = true,
                maxLines = 2
            )
        )
        val midSubRow = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("\"5\"", "\"4\"", "\"3\"", "\"2\"").forEach { lbl ->
            midSubRow.addView(
                gridTextCell(lbl, wCnt, hSub, hdrBg, gridLine, pal.text, bold = true, sizeSp = 11.5f)
            )
        }
        midSubRow.addView(
            gridTextCell("Ср. балл", wAvg, hSub, hdrBg, gridLine, pal.text, bold = true, sizeSp = 11f)
        )
        midHeaderCol.addView(midSubRow)
        headerRow.addView(midHeaderCol)

        // Правая группа: «В том числе за период d.M.yy - d.M.yy» + числа дней (Пн..Сб)
        val rightHeaderCol = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        rightHeaderCol.addView(
            gridTextCell(
                txt = "В том числе за период\n${fmtWeekRange(weekMon)}",
                wPx = wRightGroup,
                hPx = hTop,
                bg = hdrBg,
                border = gridLine,
                textCol = pal.text,
                bold = true,
                sizeSp = 11.5f,
                gravity = Gravity.CENTER,
                drawTop = true,
                maxLines = 2
            )
        )
        val daysSubRow = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        for (d in weekDates) {
            daysSubRow.addView(
                gridTextCell(d.dayOfMonth.toString(), wDay, hSub, hdrBg, gridLine, pal.text, bold = true, sizeSp = 11.5f)
            )
        }
        rightHeaderCol.addView(daysSubRow)
        headerRow.addView(rightHeaderCol)
        table.addView(headerRow)

        // --- Строки предметов ---
        var tot5 = 0
        var tot4 = 0
        var tot3 = 0
        var tot2 = 0
        val weekNumericMarks = ArrayList<SgoMarkItem>()
        val weekAbsences = ArrayList<SgoMarkItem>()

        ordered.forEachIndexed { idx, (displaySubj, summary) ->
            val key = normSubj(displaySubj)
            val subjMarks = marksBySubj[key].orEmpty()
            val c = countMarks(subjMarks)
            tot5 += c[0]
            tot4 += c[1]
            tot3 += c[2]
            tot2 += c[3]

            val avg = if (summary != null) subjectNumericAvg(summary) else numericWeightedAvg(subjMarks)
            val rowBg = if (idx % 2 == 0) rowBgEven else rowBgOdd
            val rowH = if (displaySubj.length > 26) dp(42) else dp(34)

            val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(
                gridTextCell(
                    txt = displaySubj,
                    wPx = wSubj,
                    hPx = rowH,
                    bg = rowBg,
                    border = gridLine,
                    textCol = pal.text,
                    bold = false,
                    sizeSp = 12f,
                    gravity = Gravity.CENTER_VERTICAL or Gravity.START,
                    padH = dp(7),
                    drawLeft = true,
                    maxLines = 2
                )
            )

            // Колонки "5", "4", "3", "2" (пустые при 0, как на Скриншоте 2)
            for (ci in 0 until 4) {
                val v = c[ci]
                row.addView(
                    gridTextCell(
                        txt = if (v > 0) v.toString() else "",
                        wPx = wCnt,
                        hPx = rowH,
                        bg = rowBg,
                        border = gridLine,
                        textCol = pal.text,
                        bold = false,
                        sizeSp = 12f
                    )
                )
            }

            // Колонка Ср. балл
            val avgTxt = fmtAvgComma(avg)
            val avgCol = if (avg != null) gradeTextColor(gradeColor(avg)) else pal.dim
            row.addView(
                gridTextCell(
                    txt = avgTxt,
                    wPx = wAvg,
                    hPx = rowH,
                    bg = rowBg,
                    border = gridLine,
                    textCol = avgCol,
                    bold = avg != null,
                    sizeSp = 12f
                )
            )

            // Колонки дней выбранной недели (оценки + пропуски, без точек «•»)
            for (dayIso in weekIsos) {
                val dayItems = subjMarks.filter { m ->
                    m.dateIso == dayIso &&
                        (m.numericMark != null || m.markText.uppercase(Locale.getDefault()) in absenceCodes)
                }
                for (di in dayItems) {
                    if (di.numericMark != null) weekNumericMarks.add(di)
                    else weekAbsences.add(di)
                }
                val cellText = dayItems.joinToString(" ") { m ->
                    m.numericMark?.toString() ?: m.markText.uppercase(Locale.getDefault())
                }
                val firstNum = dayItems.firstOrNull { it.numericMark != null }?.numericMark
                val cellCol = when {
                    firstNum != null -> gradeTextColor(gradeColor(firstNum.toDouble()))
                    dayItems.isNotEmpty() -> gradeTextColor(Color.parseColor("#818CF8"))
                    else -> pal.text
                }
                row.addView(
                    gridTextCell(
                        txt = cellText,
                        wPx = wDay,
                        hPx = rowH,
                        bg = rowBg,
                        border = gridLine,
                        textCol = cellCol,
                        bold = dayItems.isNotEmpty(),
                        sizeSp = if (dayItems.size > 1) 10.5f else 12f,
                        maxLines = 2
                    )
                )
            }
            table.addView(row)
        }

        // --- Итоговая строка «Итого» (Скриншот 2, без учёта точек «•») ---
        val overallGpa = overallNumericGpa(snap)
        val totalRowH = dp(36)
        val totalRow = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        totalRow.addView(
            gridTextCell(
                txt = "Итого",
                wPx = wSubj,
                hPx = totalRowH,
                bg = hdrBg,
                border = gridLine,
                textCol = pal.text,
                bold = true,
                sizeSp = 12.5f,
                gravity = Gravity.CENTER,
                drawLeft = true
            )
        )
        listOf(tot5, tot4, tot3, tot2).forEach { v ->
            totalRow.addView(
                gridTextCell(
                    txt = if (v > 0) v.toString() else "0",
                    wPx = wCnt,
                    hPx = totalRowH,
                    bg = hdrBg,
                    border = gridLine,
                    textCol = pal.text,
                    bold = true,
                    sizeSp = 12f
                )
            )
        }
        totalRow.addView(
            gridTextCell(
                txt = fmtAvgComma(overallGpa).ifBlank { "—" },
                wPx = wAvg,
                hPx = totalRowH,
                bg = hdrBg,
                border = gridLine,
                textCol = if (overallGpa != null) gradeTextColor(gradeColor(overallGpa)) else pal.text,
                bold = true,
                sizeSp = 12.5f
            )
        )
        // Объединённая пустая ячейка под днями недели (точно как на Скриншоте 2)
        totalRow.addView(
            gridTextCell(
                txt = "",
                wPx = wRightGroup,
                hPx = totalRowH,
                bg = hdrBg,
                border = gridLine,
                textCol = pal.muted,
                bold = false,
                sizeSp = 11f
            )
        )
        table.addView(totalRow)

        hsv.addView(table)
        tableCard.addView(hsv, lpMatchWrap())
        root.addView(tableCard, lpMatchWrap(bottom = dp(10)))

        // Сводка за выбранную неделю под таблицей
        val weekAvg = numericWeightedAvg(weekNumericMarks)
        val summaryCard = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = pal.cardBg(16f, density)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        val sRow = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        sRow.addView(
            kpiTile(
                title = "За неделю",
                value = "${weekNumericMarks.size} оц.",
                sub = if (weekAvg != null) "ср. ${fmtAvgDot(weekAvg)}" else "нет оценок",
                accentCol = if (weekAvg != null) gradeColor(weekAvg) else null
            ),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) }
        )
        sRow.addView(
            kpiTile(
                title = "Пропуски за неделю",
                value = weekAbsences.size.toString(),
                sub = if (weekAbsences.isEmpty()) "без пропусков" else weekAbsences.groupBy { it.markText.uppercase(Locale.getDefault()) }
                    .entries.joinToString(" · ") { "${it.key}: ${it.value.size}" },
                accentCol = if (weekAbsences.isEmpty()) Color.parseColor("#22C55E") else Color.parseColor("#818CF8")
            ),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        summaryCard.addView(sRow, lpMatchWrap(bottom = dp(8)))
        summaryCard.addView(TextView(act).apply {
            text = "Общий средний балл рассчитан только по числовым оценкам — точки «•» (долги) в расчёт не входят."
            textSize = 11.5f
            setTextColor(pal.muted)
        })
        root.addView(summaryCard, lpMatchWrap())

        return root
    }

    private fun gridTextCell(
        txt: String,
        wPx: Int,
        hPx: Int,
        bg: Int,
        border: Int,
        textCol: Int,
        bold: Boolean,
        sizeSp: Float,
        gravity: Int = Gravity.CENTER,
        padH: Int = dp(2),
        drawTop: Boolean = false,
        drawLeft: Boolean = false,
        maxLines: Int = 1
    ): TextView = TextView(act).apply {
        text = txt
        textSize = sizeSp
        setTextColor(textCol)
        this.gravity = gravity
        includeFontPadding = false
        fontFeatureSettings = "tnum"
        this.maxLines = maxLines
        ellipsize = TextUtils.TruncateAt.END
        typeface = Typeface.create("sans-serif-medium", if (bold) Typeface.BOLD else Typeface.NORMAL)
        setPadding(padH, dp(2), padH, dp(2))
        background = GridCellDrawable(bg, border, density, drawTop = drawTop, drawLeft = drawLeft, drawRight = true, drawBottom = true)
        layoutParams = LinearLayout.LayoutParams(wPx, hPx)
    }

    // =========================================================================
    // ОТЧЁТ 1: ИТОГОВЫЕ ОТМЕТКИ
    // =========================================================================

    private fun buildFinalMarksBody(snap: SgoSnapshot): View {
        val root = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = lpMatchWrap()
        }
        val summaries = snap.subjectSummaries()
        val ordered = orderedSubjects(snap, summaries)
        if (ordered.isEmpty()) {
            root.addView(buildEmptyCard("Данных по предметам пока нет"), lpMatchWrap())
            return root
        }

        val officialCount = summaries.count { it.termMark.isNotBlank() }
        val gradedCount = summaries.count { subjectNumericAvg(it) != null }
        val gpa = overallNumericGpa(snap)

        val kpiRow = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        kpiRow.addView(
            kpiTile("Средний балл", fmtAvgDot(gpa), "без точек (•)", gradeColor(gpa)),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) }
        )
        kpiRow.addView(
            kpiTile("Выставлено", "$officialCount / ${ordered.size}", "с оценками: $gradedCount", null),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        root.addView(kpiRow, lpMatchWrap(bottom = dp(10)))

        val card = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = pal.cardBg(16f, density)
        }

        // Заголовок таблицы
        val hdr = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }
        hdr.addView(TextView(act).apply {
            text = "Предмет"
            textSize = 11.5f
            setTextColor(pal.muted)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        hdr.addView(numText("Ср. балл", 11.5f, pal.muted, bold = true, gravity = Gravity.END).apply {
            layoutParams = LinearLayout.LayoutParams(dp(58), ViewGroup.LayoutParams.WRAP_CONTENT)
        })
        hdr.addView(numText("Итог", 11.5f, pal.muted, bold = true, gravity = Gravity.CENTER).apply {
            layoutParams = LinearLayout.LayoutParams(dp(54), ViewGroup.LayoutParams.WRAP_CONTENT)
        })
        card.addView(hdr, lpMatchWrap())
        card.addView(hairlineDivider())

        ordered.forEachIndexed { idx, (name, s) ->
            val avg = s?.let { subjectNumericAvg(it) }
            val term = s?.termMark?.trim().orEmpty()
            val projected = avg?.roundToInt()?.coerceIn(2, 5)
            val row = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(11), dp(14), dp(11))
            }

            val left = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
            left.addView(TextView(act).apply {
                text = name
                textSize = 13.5f
                setTextColor(pal.text)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            })
            val numCnt = s?.numericCount ?: 0
            val statusTxt = when {
                term.isNotBlank() -> "Официальная итоговая"
                avg == null -> "Нет числовых оценок"
                avg >= 4.5 -> "Прогноз: отлично · $numCnt оц."
                avg >= 3.5 -> "Прогноз: хорошо · $numCnt оц."
                avg >= 2.5 -> "Прогноз: удовл. · $numCnt оц."
                else -> "Зона риска · $numCnt оц."
            }
            val statusCol = when {
                term.isNotBlank() -> gradeTextColor(Color.parseColor("#22C55E"))
                avg != null && avg < 2.5 -> gradeTextColor(Color.parseColor("#EF4444"))
                else -> pal.muted
            }
            left.addView(TextView(act).apply {
                text = statusTxt
                textSize = 11f
                setTextColor(statusCol)
                setPadding(0, dp(2), 0, 0)
            })
            row.addView(left, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

            row.addView(
                numText(
                    fmtAvgDot(avg),
                    13.5f,
                    if (avg != null) gradeTextColor(gradeColor(avg)) else pal.dim,
                    bold = avg != null,
                    gravity = Gravity.END
                ).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(58), ViewGroup.LayoutParams.WRAP_CONTENT)
                }
            )

            val rightSlot = FrameLayout(act).apply {
                layoutParams = LinearLayout.LayoutParams(dp(54), ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            val badgeView: View = when {
                term.isNotBlank() -> {
                    val n = term.toIntOrNull()
                    markBadge(term, n)
                }
                projected != null -> {
                    val base = gradeColor(projected.toDouble())
                    numText("~$projected", 12.5f, gradeTextColor(base), bold = true, gravity = Gravity.CENTER).apply {
                        background = pal.outlinePill(8f, density)
                        setPadding(dp(7), dp(4), dp(7), dp(4))
                    }
                }
                else -> numText("—", 13f, pal.dim, gravity = Gravity.CENTER)
            }
            rightSlot.addView(badgeView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
            row.addView(rightSlot)

            card.addView(row, lpMatchWrap())
            if (idx < ordered.lastIndex) card.addView(hairlineDivider())
        }
        root.addView(card, lpMatchWrap())
        return root
    }

    // =========================================================================
    // ОТЧЁТ 2: СРЕДНИЙ БАЛЛ (РЕЙТИНГ ПРЕДМЕТОВ)
    // =========================================================================

    private fun buildAvgScoreBody(snap: SgoSnapshot): View {
        val root = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = lpMatchWrap()
        }
        val summaries = snap.subjectSummaries()
        val ranked = summaries
            .map { it to subjectNumericAvg(it) }
            .sortedWith(
                compareByDescending<Pair<SgoSubjectSummary, Double?>> { it.second != null }
                    .thenByDescending { it.second ?: -1.0 }
                    .thenBy { it.first.subject.lowercase(Locale.getDefault()) }
            )
        val graded = ranked.filter { it.second != null }
        val gpa = overallNumericGpa(snap)
        val counts = countMarks(snap.allMarks())

        // Герой-карточка общего среднего балла
        val hero = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = pal.cardBg(16f, density)
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        val top = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val left = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        left.addView(
            numText(
                fmtAvgDot(gpa),
                32f,
                if (pal.isMySchool) Color.WHITE else gradeTextColor(gradeColor(gpa)),
                bold = true
            )
        )
        left.addView(TextView(act).apply {
            text = "Общий средневзвешенный балл (без точек)"
            textSize = 11.5f
            setTextColor(pal.muted)
            setPadding(0, dp(3), 0, 0)
        })
        top.addView(left, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        hero.addView(top, lpMatchWrap(bottom = dp(12)))

        // Плитки количества 5 / 4 / 3 / 2 (без декоративных точек)
        val chipRow = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        val gradeNums = intArrayOf(5, 4, 3, 2)
        gradeNums.forEachIndexed { idx, g ->
            val col = gradeColor(g.toDouble())
            val fg = gradeTextColor(col)
            val box = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                background = pal.box(alphaCol(col, if (pal.light) 0x16 else 0x1E), alphaCol(col, 0x45), 9f, density)
                setPadding(dp(6), dp(6), dp(6), dp(6))
            }
            box.addView(numText("\"$g\": ${counts[idx]}", 12f, fg, bold = true, gravity = Gravity.CENTER))
            chipRow.addView(box, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (idx < 3) rightMargin = dp(6)
            })
        }
        hero.addView(chipRow, lpMatchWrap())
        root.addView(hero, lpMatchWrap(bottom = dp(12)))

        if (graded.isEmpty()) {
            root.addView(buildEmptyCard("Числовых оценок пока нет"), lpMatchWrap())
            return root
        }

        // Рейтинг предметов с полосами
        val listCard = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = pal.cardBg(16f, density)
        }
        graded.forEachIndexed { idx, (s, avgVal) ->
            val avg = avgVal ?: return@forEachIndexed
            val col = gradeColor(avg)
            val c = countMarks(s.marks)
            val simple = numericSimpleAvg(s.marks)
            val item = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
            }
            val rTop = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            rTop.addView(
                numText("${idx + 1}.", 12f, pal.muted, bold = true).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(24), ViewGroup.LayoutParams.WRAP_CONTENT)
                }
            )
            rTop.addView(TextView(act).apply {
                text = s.subject
                textSize = 14f
                setTextColor(pal.text)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            rTop.addView(
                numText(fmtAvgDot(avg), 15.5f, gradeTextColor(col), bold = true, gravity = Gravity.END).apply {
                    setPadding(dp(10), 0, 0, 0)
                }
            )
            item.addView(rTop, lpMatchWrap(bottom = dp(7)))

            // Пропорциональная полоса балла (из 5.0)
            val ratio = (avg / 5.0).toFloat().coerceIn(0.04f, 1f)
            item.addView(buildRatioBar(ratio, col), lpMatchWrap(bottom = dp(6)))

            val breakdown = buildString {
                append("${s.numericCount} оц.")
                val parts = ArrayList<String>()
                if (c[0] > 0) parts.add("5×${c[0]}")
                if (c[1] > 0) parts.add("4×${c[1]}")
                if (c[2] > 0) parts.add("3×${c[2]}")
                if (c[3] > 0) parts.add("2×${c[3]}")
                if (parts.isNotEmpty()) append(" · ").append(parts.joinToString("  "))
                if (simple != null && kotlin.math.abs(simple - avg) >= 0.02) {
                    append(" · прост. ${fmtAvgDot(simple)}")
                }
            }
            item.addView(numText(breakdown, 11.5f, pal.muted))

            listCard.addView(item, lpMatchWrap())
            if (idx < graded.lastIndex) listCard.addView(hairlineDivider())
        }
        root.addView(listCard, lpMatchWrap())

        val ungraded = ranked.filter { it.second == null }
        if (ungraded.isNotEmpty()) {
            val uCard = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                background = pal.cardBg(14f, density)
                setPadding(dp(14), dp(11), dp(14), dp(11))
            }
            uCard.addView(TextView(act).apply {
                text = "Без числовых оценок (${ungraded.size}): " + ungraded.joinToString(", ") { it.first.subject }
                textSize = 12f
                setTextColor(pal.muted)
            })
            root.addView(uCard, lpMatchWrap(top = dp(10)))
        }
        return root
    }

    // =========================================================================
    // ОТЧЁТ 3: ДИНАМИКА СРЕДНЕГО БАЛЛА (ХРОНОЛОГИЧЕСКИЙ ГРАФИК + ТАБЛИЦА)
    // =========================================================================

    private fun buildAvgDynamicsBody(snap: SgoSnapshot): View {
        val root = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = lpMatchWrap()
        }
        val points = computeWeeklyDynamics(snap)
        if (points.isEmpty()) {
            root.addView(buildEmptyCard("Недостаточно числовых оценок для построения динамики"), lpMatchWrap())
            return root
        }

        val firstCum = points.first().cumulativeAvg
        val lastCum = points.last().cumulativeAvg
        val totalDelta = lastCum - firstCum
        val bestWeek = points.maxByOrNull { it.weekAvg }

        // KPI динамики
        val kpiRow = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        val deltaCol = when {
            totalDelta > 0.005 -> Color.parseColor("#22C55E")
            totalDelta < -0.005 -> Color.parseColor("#EF4444")
            else -> null
        }
        val deltaStr = when {
            totalDelta > 0.005 -> "+${fmtAvgDot(totalDelta)}"
            totalDelta < -0.005 -> fmtAvgDot(totalDelta)
            else -> "0.00"
        }
        kpiRow.addView(
            kpiTile("Итоговый тренд", deltaStr, "${fmtAvgDot(firstCum)} → ${fmtAvgDot(lastCum)}", deltaCol),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) }
        )
        kpiRow.addView(
            kpiTile(
                "Лучшая неделя",
                fmtAvgDot(bestWeek?.weekAvg),
                bestWeek?.let { fmtWeekShort(it.weekStart) } ?: "—",
                gradeColor(bestWeek?.weekAvg)
            ),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        root.addView(kpiRow, lpMatchWrap(bottom = dp(10)))

        // Нативный график (столбцы за неделю + линия накопленного среднего балла, без точек!)
        val chartCard = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = pal.cardBg(16f, density)
            setPadding(dp(14), dp(13), dp(14), dp(12))
        }
        chartCard.addView(TextView(act).apply {
            text = "Недельный и накопленный средний балл"
            textSize = 13f
            setTextColor(pal.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }, lpMatchWrap(bottom = dp(4)))
        chartCard.addView(TextView(act).apply {
            text = "Столбцы — средний балл за неделю · линия — накопленный средний балл"
            textSize = 11f
            setTextColor(pal.muted)
        }, lpMatchWrap(bottom = dp(10)))

        val chartPoints = points.takeLast(12)
        val chartView = DynamicsChartView(act, chartPoints, pal)
        chartCard.addView(chartView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(190)))
        root.addView(chartCard, lpMatchWrap(bottom = dp(10)))

        // Хронологическая таблица по неделям (свежие сверху)
        val tbl = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = pal.cardBg(16f, density)
        }
        val hdr = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }
        hdr.addView(TextView(act).apply {
            text = "Неделя"
            textSize = 11.5f
            setTextColor(pal.muted)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        hdr.addView(numText("За нед.", 11.5f, pal.muted, bold = true, gravity = Gravity.END).apply {
            layoutParams = LinearLayout.LayoutParams(dp(54), ViewGroup.LayoutParams.WRAP_CONTENT)
        })
        hdr.addView(numText("Накоп.", 11.5f, pal.muted, bold = true, gravity = Gravity.END).apply {
            layoutParams = LinearLayout.LayoutParams(dp(56), ViewGroup.LayoutParams.WRAP_CONTENT)
        })
        hdr.addView(numText("Δ", 11.5f, pal.muted, bold = true, gravity = Gravity.END).apply {
            layoutParams = LinearLayout.LayoutParams(dp(54), ViewGroup.LayoutParams.WRAP_CONTENT)
        })
        tbl.addView(hdr)
        tbl.addView(hairlineDivider())

        val rev = points.asReversed()
        rev.forEachIndexed { idx, p ->
            val row = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(10), dp(14), dp(10))
            }
            val left = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
            left.addView(numText(fmtWeekShort(p.weekStart), 13f, pal.text, bold = true))
            left.addView(numText("${p.markCount} оц.", 11f, pal.muted).apply { setPadding(0, dp(2), 0, 0) })
            row.addView(left, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

            row.addView(
                numText(fmtAvgDot(p.weekAvg), 13f, gradeTextColor(gradeColor(p.weekAvg)), bold = true, gravity = Gravity.END).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(54), ViewGroup.LayoutParams.WRAP_CONTENT)
                }
            )
            row.addView(
                numText(fmtAvgDot(p.cumulativeAvg), 13f, pal.text, bold = true, gravity = Gravity.END).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(56), ViewGroup.LayoutParams.WRAP_CONTENT)
                }
            )
            val d = p.delta
            val dTxt = when {
                d == null -> "—"
                d > 0.005 -> "+${fmtAvgDot(d)}"
                d < -0.005 -> fmtAvgDot(d)
                else -> "0.00"
            }
            val dCol = when {
                d == null -> pal.dim
                d > 0.005 -> gradeTextColor(Color.parseColor("#22C55E"))
                d < -0.005 -> gradeTextColor(Color.parseColor("#EF4444"))
                else -> pal.muted
            }
            row.addView(
                numText(dTxt, 12f, dCol, bold = d != null, gravity = Gravity.END).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(54), ViewGroup.LayoutParams.WRAP_CONTENT)
                }
            )
            tbl.addView(row)
            if (idx < rev.lastIndex) tbl.addView(hairlineDivider())
        }
        root.addView(tbl, lpMatchWrap())
        return root
    }

    // =========================================================================
    // ОТЧЁТ 4: ОТЧЁТ ОБ УСПЕВАЕМОСТИ УЧЕНИКА (ПОДРОБНО ПО ПРЕДМЕТАМ)
    // =========================================================================

    private fun buildStudentPerfBody(snap: SgoSnapshot): View {
        val root = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = lpMatchWrap()
        }
        val filteredAll = filterMarksByPeriod(snap.allMarks())
        val numeric = filteredAll.filter { it.numericMark != null }
        val duties = filteredAll.filter { it.isDuty && it.numericMark == null }
        val periodAvg = if (periodFilter == PeriodFilter.ALL) overallNumericGpa(snap) else numericWeightedAvg(numeric)
        val counts = countMarks(numeric)

        val kpiRow = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        kpiRow.addView(
            kpiTile("Средний балл", fmtAvgDot(periodAvg), periodFilter.label, gradeColor(periodAvg)),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) }
        )
        kpiRow.addView(
            kpiTile("Оценок", numeric.size.toString(), "5:${counts[0]} 4:${counts[1]} 3:${counts[2]} 2:${counts[3]}", null),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        root.addView(kpiRow, lpMatchWrap(bottom = dp(10)))

        if (numeric.isEmpty()) {
            root.addView(buildEmptyCard("За выбранный период (${periodFilter.label}) числовых оценок нет"), lpMatchWrap())
            return root
        }

        val bySubj = LinkedHashMap<String, MutableList<SgoMarkItem>>()
        for (m in numeric) {
            bySubj.getOrPut(m.subject.ifBlank { "Предмет" }) { ArrayList() }.add(m)
        }
        val sortedEntries = bySubj.entries.sortedBy { it.key.lowercase(Locale.getDefault()) }

        for ((subj, list) in sortedEntries) {
            val sAvg = numericWeightedAvg(list)
            val card = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                background = pal.cardBg(16f, density)
                setPadding(dp(14), dp(12), dp(14), dp(10))
            }
            val top = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            top.addView(TextView(act).apply {
                text = subj
                textSize = 14.5f
                setTextColor(pal.text)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            top.addView(
                numText(
                    "${fmtAvgDot(sAvg)} (${list.size})",
                    13.5f,
                    gradeTextColor(gradeColor(sAvg)),
                    bold = true,
                    gravity = Gravity.END
                ).apply { setPadding(dp(8), 0, 0, 0) }
            )
            card.addView(top, lpMatchWrap(bottom = dp(8)))

            list.forEachIndexed { idx, m ->
                val row = LinearLayout(act).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(6), 0, dp(6))
                }
                row.addView(markBadge(m.markText, m.numericMark, weight = m.weight))
                val info = LinearLayout(act).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(10), 0, 0, 0)
                }
                val titleText = m.title.ifBlank { m.typeName.ifBlank { "Работа на уроке" } }
                info.addView(TextView(act).apply {
                    text = titleText
                    textSize = 13f
                    setTextColor(pal.text)
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                })
                val sub = buildString {
                    append(fmtShortDate(m.dateIso))
                    if (m.typeName.isNotBlank() && !titleText.equals(m.typeName, ignoreCase = true)) {
                        append(" · ").append(m.typeName)
                    }
                    if (m.weight > 0) append(" · вес ${m.weight}")
                }
                info.addView(numText(sub, 11f, pal.muted).apply { setPadding(0, dp(2), 0, 0) })
                if (m.comment.isNotBlank()) {
                    info.addView(TextView(act).apply {
                        text = "Комментарий: ${m.comment}"
                        textSize = 11.5f
                        setTextColor(pal.text2)
                        background = pal.box(pal.surfaceRaised, pal.borderSoft, 8f, density)
                        setPadding(dp(8), dp(5), dp(8), dp(5))
                    }, lpMatchWrap(top = dp(4)))
                }
                row.addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                card.addView(row, lpMatchWrap())
                if (idx < list.lastIndex) {
                    card.addView(View(act).apply {
                        setBackgroundColor(pal.divider)
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1).coerceAtLeast(1))
                    })
                }
            }
            root.addView(card, lpMatchWrap(bottom = dp(10)))
        }

        if (duties.isNotEmpty()) {
            val note = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = pal.cardBg(14f, density)
                setPadding(dp(13), dp(10), dp(13), dp(10))
            }
            note.addView(iconView(R.drawable.ic_alert, 16, pal.muted))
            note.addView(TextView(act).apply {
                text = "Несданных обязательных работ («•») за период: ${duties.size} — в средний балл не включены."
                textSize = 11.5f
                setTextColor(pal.muted)
                setPadding(dp(8), 0, 0, 0)
            })
            root.addView(note, lpMatchWrap())
        }
        return root
    }

    // =========================================================================
    // ОТЧЁТ 5: ОТЧЁТ ОБ УСПЕВАЕМОСТИ И ПОСЕЩАЕМОСТИ УЧЕНИКА
    // =========================================================================

    private fun buildStudentPerfAttendBody(snap: SgoSnapshot): View {
        val root = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = lpMatchWrap()
        }
        val filteredAll = filterMarksByPeriod(snap.allMarks())
        val numeric = filteredAll.filter { it.numericMark != null }
        val absences = filteredAll.filter { it.markText.uppercase(Locale.getDefault()) in absenceCodes }
        val periodAvg = if (periodFilter == PeriodFilter.ALL) overallNumericGpa(snap) else numericWeightedAvg(numeric)

        // Двойная KPI-карточка
        val kpiRow = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        kpiRow.addView(
            kpiTile("Успеваемость", fmtAvgDot(periodAvg), "${numeric.size} оц.", gradeColor(periodAvg)),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) }
        )
        val absByCode = absences.groupBy { it.markText.uppercase(Locale.getDefault()) }
        val absSub = if (absences.isEmpty()) "пропусков нет" else absByCode.entries.joinToString(" · ") { "${it.key}: ${it.value.size}" }
        kpiRow.addView(
            kpiTile(
                "Посещаемость",
                "${absences.size} проп.",
                absSub,
                if (absences.isEmpty()) Color.parseColor("#22C55E") else Color.parseColor("#818CF8")
            ),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        root.addView(kpiRow, lpMatchWrap(bottom = dp(10)))

        // Сводная таблица по предметам (оценки + средний + пропуски)
        val subjSet = LinkedHashSet<String>()
        for (m in numeric) subjSet.add(m.subject)
        for (a in absences) subjSet.add(a.subject)
        val subjects = subjSet.sortedBy { it.lowercase(Locale.getDefault()) }

        if (subjects.isNotEmpty()) {
            root.addView(sectionHeader("Сводка по предметам"), lpMatchWrap(bottom = dp(8)))
            val tbl = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                background = pal.cardBg(16f, density)
            }
            val hdr = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(dp(14), dp(10), dp(14), dp(10))
            }
            hdr.addView(TextView(act).apply {
                text = "Предмет"
                textSize = 11.5f
                setTextColor(pal.muted)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            hdr.addView(numText("Оц.", 11.5f, pal.muted, bold = true, gravity = Gravity.END).apply {
                layoutParams = LinearLayout.LayoutParams(dp(40), ViewGroup.LayoutParams.WRAP_CONTENT)
            })
            hdr.addView(numText("Ср.", 11.5f, pal.muted, bold = true, gravity = Gravity.END).apply {
                layoutParams = LinearLayout.LayoutParams(dp(52), ViewGroup.LayoutParams.WRAP_CONTENT)
            })
            hdr.addView(numText("Проп.", 11.5f, pal.muted, bold = true, gravity = Gravity.END).apply {
                layoutParams = LinearLayout.LayoutParams(dp(48), ViewGroup.LayoutParams.WRAP_CONTENT)
            })
            tbl.addView(hdr)
            tbl.addView(hairlineDivider())

            subjects.forEachIndexed { idx, subj ->
                val sMarks = numeric.filter { it.subject == subj }
                val sAbs = absences.filter { it.subject == subj }
                val sAvg = numericWeightedAvg(sMarks)
                val row = LinearLayout(act).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(14), dp(10), dp(14), dp(10))
                }
                row.addView(TextView(act).apply {
                    text = subj
                    textSize = 13f
                    setTextColor(pal.text)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                row.addView(numText(sMarks.size.toString(), 12.5f, pal.text2, gravity = Gravity.END).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(40), ViewGroup.LayoutParams.WRAP_CONTENT)
                })
                row.addView(
                    numText(fmtAvgDot(sAvg), 13f, if (sAvg != null) gradeTextColor(gradeColor(sAvg)) else pal.dim, bold = sAvg != null, gravity = Gravity.END).apply {
                        layoutParams = LinearLayout.LayoutParams(dp(52), ViewGroup.LayoutParams.WRAP_CONTENT)
                    }
                )
                row.addView(
                    numText(
                        if (sAbs.isEmpty()) "0" else sAbs.size.toString(),
                        12.5f,
                        if (sAbs.isEmpty()) pal.dim else gradeTextColor(Color.parseColor("#818CF8")),
                        bold = sAbs.isNotEmpty(),
                        gravity = Gravity.END
                    ).apply {
                        layoutParams = LinearLayout.LayoutParams(dp(48), ViewGroup.LayoutParams.WRAP_CONTENT)
                    }
                )
                tbl.addView(row)
                if (idx < subjects.lastIndex) tbl.addView(hairlineDivider())
            }
            root.addView(tbl, lpMatchWrap(bottom = dp(12)))
        }

        // Журнал пропусков по датам
        root.addView(sectionHeader("Журнал пропусков (${absences.size})"), lpMatchWrap(bottom = dp(8)))
        if (absences.isEmpty()) {
            val okCol = Color.parseColor("#22C55E")
            val okCard = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = pal.box(alphaCol(okCol, if (pal.light) 0x16 else 0x20), alphaCol(okCol, 0x55), 15f, density)
                setPadding(dp(14), dp(13), dp(14), dp(13))
            }
            okCard.addView(iconView(R.drawable.ic_check, 18, gradeTextColor(okCol)))
            okCard.addView(TextView(act).apply {
                text = "Пропусков за период «${periodFilter.label}» не отмечено"
                textSize = 13f
                setTextColor(gradeTextColor(okCol))
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setPadding(dp(9), 0, 0, 0)
            })
            root.addView(okCard, lpMatchWrap())
        } else {
            val absCard = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                background = pal.cardBg(16f, density)
            }
            absences.forEachIndexed { idx, a ->
                val row = LinearLayout(act).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(14), dp(10), dp(14), dp(10))
                }
                row.addView(markBadge(a.markText.uppercase(Locale.getDefault()), null, isAbsence = true))
                val col = LinearLayout(act).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(10), 0, 0, 0)
                }
                col.addView(TextView(act).apply {
                    text = a.subject
                    textSize = 13.5f
                    setTextColor(pal.text)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                })
                col.addView(numText("${fmtShortDate(a.dateIso)} · ${decodeAttendance(a.markText)}", 11.5f, pal.muted).apply {
                    setPadding(0, dp(2), 0, 0)
                })
                row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                absCard.addView(row)
                if (idx < absences.lastIndex) absCard.addView(hairlineDivider())
            }
            root.addView(absCard, lpMatchWrap())
        }
        return root
    }

    // =========================================================================
    // ОТЧЁТ 6: ИТОГИ УСПЕВАЕМОСТИ И КАЧЕСТВА ЗНАНИЙ
    // =========================================================================

    private fun buildQualitySummaryBody(snap: SgoSnapshot): View {
        val root = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = lpMatchWrap()
        }
        val allMarks = snap.allMarks()
        val counts = countMarks(allMarks)
        val total = counts.sum()
        val summaries = snap.subjectSummaries()
        val gpa = overallNumericGpa(snap)

        if (total == 0) {
            root.addView(buildEmptyCard("Недостаточно числовых оценок для расчёта показателей качества"), lpMatchWrap())
            return root
        }

        val passPct = (counts[0] + counts[1] + counts[2]) * 100.0 / total
        val qualityPct = (counts[0] + counts[1]) * 100.0 / total
        val souPct = (counts[0] * 100.0 + counts[1] * 64.0 + counts[2] * 36.0 + counts[3] * 16.0) / total

        // Сетка KPI 2x2
        val row1 = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        row1.addView(
            kpiTile(
                "Успеваемость",
                "${passPct.roundToInt()}%",
                "оценки 3, 4 и 5 (${counts[0] + counts[1] + counts[2]} из $total)",
                if (passPct >= 90.0) Color.parseColor("#22C55E") else if (passPct >= 75.0) Color.parseColor("#EAB308") else Color.parseColor("#EF4444")
            ),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) }
        )
        row1.addView(
            kpiTile(
                "Качество знаний",
                "${qualityPct.roundToInt()}%",
                "доля 4 и 5 (${counts[0] + counts[1]} из $total)",
                if (qualityPct >= 75.0) Color.parseColor("#22C55E") else if (qualityPct >= 50.0) Color.parseColor("#3B82F6") else Color.parseColor("#EAB308")
            ),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        root.addView(row1, lpMatchWrap(bottom = dp(8)))

        val row2 = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        row2.addView(
            kpiTile("Средний балл", fmtAvgDot(gpa), "строго без точек (•)", gradeColor(gpa)),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) }
        )
        row2.addView(
            kpiTile("СОУ", "${souPct.roundToInt()}%", "степень обученности", Color.parseColor("#3B82F6")),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        root.addView(row2, lpMatchWrap(bottom = dp(12)))

        // Распределение оценок 5 / 4 / 3 / 2 с долями в %
        val distCard = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = pal.cardBg(16f, density)
            setPadding(dp(14), dp(13), dp(14), dp(13))
        }
        distCard.addView(TextView(act).apply {
            text = "Структура оценок ($total шт.)"
            textSize = 13.5f
            setTextColor(pal.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }, lpMatchWrap(bottom = dp(10)))

        val barCols = intArrayOf(
            Color.parseColor("#22C55E"),
            Color.parseColor("#3B82F6"),
            Color.parseColor("#EAB308"),
            Color.parseColor("#EF4444")
        )
        val stacked = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            background = pal.box(pal.track, 0, 6f, density)
        }
        for (i in 0 until 4) {
            if (counts[i] > 0) {
                stacked.addView(View(act).apply {
                    background = pal.box(barCols[i], 0, 3f, density)
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, counts[i].toFloat()).apply {
                    if (i > 0) leftMargin = dp(2)
                })
            }
        }
        distCard.addView(stacked, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8)).apply { bottomMargin = dp(12) })

        val labels = arrayOf("Отлично («5»)", "Хорошо («4»)", "Удовлетв. («3»)", "Неудовлетв. («2»)")
        for (i in 0 until 4) {
            val pct = (counts[i] * 100.0 / total)
            val r = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(4), 0, dp(4))
            }
            r.addView(View(act).apply {
                background = pal.box(barCols[i], 0, 2f, density)
            }, LinearLayout.LayoutParams(dp(4), dp(14)).apply { rightMargin = dp(8) })
            r.addView(TextView(act).apply {
                text = labels[i]
                textSize = 12.5f
                setTextColor(pal.text2)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            r.addView(numText("${counts[i]} (${String.format(Locale.US, "%.1f", pct)}%)", 12.5f, pal.text, bold = true, gravity = Gravity.END))
            distCard.addView(r, lpMatchWrap())
        }
        root.addView(distCard, lpMatchWrap(bottom = dp(12)))

        // Предметы в зоне риска (< 3.0)
        val riskList = summaries
            .mapNotNull { s -> subjectNumericAvg(s)?.let { a -> if (a < 3.0) s to a else null } }
            .sortedBy { it.second }

        root.addView(sectionHeader("Предметы в зоне риска (< 3.0)"), lpMatchWrap(bottom = dp(8)))
        if (riskList.isEmpty()) {
            val okCol = Color.parseColor("#22C55E")
            val okBox = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = pal.box(alphaCol(okCol, if (pal.light) 0x16 else 0x20), alphaCol(okCol, 0x55), 15f, density)
                setPadding(dp(14), dp(13), dp(14), dp(13))
            }
            okBox.addView(iconView(R.drawable.ic_check, 18, gradeTextColor(okCol)))
            okBox.addView(TextView(act).apply {
                text = "Предметов со средним баллом ниже 3.00 нет"
                textSize = 13f
                setTextColor(gradeTextColor(okCol))
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setPadding(dp(9), 0, 0, 0)
            })
            root.addView(okBox, lpMatchWrap(bottom = dp(10)))
        } else {
            val errCol = Color.parseColor("#EF4444")
            val riskCard = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                background = pal.cardBg(16f, density)
            }
            riskList.forEachIndexed { idx, (s, avg) ->
                val need5 = estimateMarksNeeded(s.marks, 3.0, 5)
                val need4 = estimateMarksNeeded(s.marks, 3.0, 4)
                val c = countMarks(s.marks)
                val row = LinearLayout(act).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(14), dp(11), dp(14), dp(11))
                }
                val col = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
                col.addView(TextView(act).apply {
                    text = s.subject
                    textSize = 13.5f
                    setTextColor(pal.text)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                })
                val tip = buildString {
                    append("Двоек: ${c[3]} · всего ${s.numericCount} оц.")
                    if (need5 != null && need5 > 0) append(" · до 3.0 нужно: ${need5}×«5»")
                    else if (need4 != null && need4 > 0) append(" · до 3.0 нужно: ${need4}×«4»")
                }
                col.addView(numText(tip, 11.5f, pal.muted).apply { setPadding(0, dp(2), 0, 0) })
                row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                row.addView(numText(fmtAvgDot(avg), 15f, gradeTextColor(errCol), bold = true, gravity = Gravity.END).apply {
                    setPadding(dp(8), 0, 0, 0)
                })
                riskCard.addView(row)
                if (idx < riskList.lastIndex) riskCard.addView(hairlineDivider())
            }
            root.addView(riskCard, lpMatchWrap(bottom = dp(10)))
        }

        // Пограничные предметы (3.00 – 3.49)
        val borderList = summaries
            .mapNotNull { s -> subjectNumericAvg(s)?.let { a -> if (a >= 3.0 && a < 3.5) s to a else null } }
            .sortedBy { it.second }
        if (borderList.isNotEmpty()) {
            root.addView(sectionHeader("Пограничные предметы (3.00 – 3.49)"), lpMatchWrap(top = dp(4), bottom = dp(8)))
            val bCard = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                background = pal.cardBg(16f, density)
            }
            borderList.forEachIndexed { idx, (s, avg) ->
                val need5 = estimateMarksNeeded(s.marks, 3.5, 5)
                val row = LinearLayout(act).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(14), dp(10), dp(14), dp(10))
                }
                val col = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
                col.addView(TextView(act).apply {
                    text = s.subject
                    textSize = 13.5f
                    setTextColor(pal.text)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                })
                val sub = if (need5 != null && need5 > 0) "До «4» (3.50): примерно ${need5}×«5» (вес 10)" else "${s.numericCount} оц."
                col.addView(numText(sub, 11.5f, pal.muted).apply { setPadding(0, dp(2), 0, 0) })
                row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                row.addView(numText(fmtAvgDot(avg), 14.5f, gradeTextColor(Color.parseColor("#EAB308")), bold = true, gravity = Gravity.END))
                bCard.addView(row)
                if (idx < borderList.lastIndex) bCard.addView(hairlineDivider())
            }
            root.addView(bCard, lpMatchWrap())
        }
        return root
    }

    // =========================================================================
    // ОТЧЁТ 7: ОТЧЁТ О ДОСТУПЕ К КЛАССНОМУ ЖУРНАЛУ
    // =========================================================================

    private fun buildJournalAccessBody(snap: SgoSnapshot): View {
        val root = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = lpMatchWrap()
        }
        val allMarks = snap.allMarks()
        val numericCount = allMarks.count { it.numericMark != null }
        val totalLessons = snap.days.sumOf { it.lessons.size }
        val totalAssigns = snap.days.sumOf { d -> d.lessons.sumOf { it.assignments.size } }
        val debtsCount = snap.allDebts().size
        val summariesCount = snap.subjectSummaries().size
        val dates = snap.days.mapNotNull { parseIsoSafe(it.dateIso) }.sorted()
        val rangeStr = if (dates.isNotEmpty()) {
            "${fmtDotShortDate(dates.first())} – ${fmtDotShortDate(dates.last())}"
        } else "—"
        val syncStr = if (snap.updatedAt > 0L) {
            SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Locale.getDefault()).format(Date(snap.updatedAt))
        } else "Не синхронизировано"

        // Карточка сессии и профиля
        val infoCard = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = pal.cardBg(16f, density)
        }
        val rows = listOf(
            "Портал" to "poo.susu.ru (Сетевой город)",
            "Режим подключения" to if (snap.isDemo) "Демо-режим" else "Прямое HTTPS-подключение",
            "Учебное заведение" to snap.schoolName.ifBlank { "—" },
            "Обучающийся" to snap.studentName.ifBlank { "—" },
            "Группа / класс" to snap.className.ifBlank { "—" },
            "Учебный период" to snap.termName.ifBlank { "—" },
            "Последняя синхронизация" to syncStr,
            "Диапазон дневника" to rangeStr,
            "Веса заданий" to if (snap.weightsSynced) "Синхронизированы" else "Обновляются при синхронизации",
            "Официальные итоги" to if (snap.officialSubjects.isNotEmpty()) "${snap.officialSubjects.size} предм." else "Расчёт по дневнику"
        )
        rows.forEachIndexed { idx, (k, v) ->
            val r = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(10), dp(14), dp(10))
            }
            r.addView(TextView(act).apply {
                text = k
                textSize = 12.5f
                setTextColor(pal.muted)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.95f))
            r.addView(numText(v, 12.5f, pal.text, bold = true, gravity = Gravity.END).apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.05f))
            infoCard.addView(r)
            if (idx < rows.lastIndex) infoCard.addView(hairlineDivider())
        }
        root.addView(infoCard, lpMatchWrap(bottom = dp(10)))

        // Объём загруженных данных (2x2 KPI)
        val r1 = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        r1.addView(
            kpiTile("Дней в журнале", snap.days.size.toString(), "$totalLessons уроков", null),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) }
        )
        r1.addView(
            kpiTile("Оценок", numericCount.toString(), "всего записей: ${allMarks.size}", Color.parseColor("#3B82F6")),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        root.addView(r1, lpMatchWrap(bottom = dp(8)))

        val r2 = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        r2.addView(
            kpiTile("Заданий", totalAssigns.toString(), "$summariesCount предм. · $debtsCount долг.", null),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) }
        )
        r2.addView(
            kpiTile("Лента СГО", "${snap.announcements.size} об.", "сообщений: ${snap.mails.size}", null),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        root.addView(r2, lpMatchWrap(bottom = dp(12)))

        // Кнопка перехода на веб-страницу отчётов poo.susu.ru
        val openBtn = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = pal.ripple(pal.primaryBtnBg(14f, density))
            setPadding(dp(16), dp(13), dp(16), dp(13))
            isClickable = true
            isFocusable = true
        }
        openBtn.addView(iconView(R.drawable.ic_navigation, 16, pal.primaryFg))
        openBtn.addView(TextView(act).apply {
            text = "Открыть отчёты на poo.susu.ru"
            textSize = 13.5f
            setTextColor(pal.primaryFg)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(8), 0, 0, 0)
            includeFontPadding = false
        })
        attachPressScale(openBtn)
        openBtn.setOnClickListener {
            haptic(it)
            openPortalInBrowser()
        }
        root.addView(openBtn, lpMatchWrap())
        return root
    }

    // =========================================================================
    // ПЕРЕИСПОЛЬЗУЕМЫЕ ВИДЖЕТЫ (KPI, ПРОГРЕСС-БАР, ПУСТОЕ СОСТОЯНИЕ)
    // =========================================================================

    private fun kpiTile(title: String, value: String, sub: String, accentCol: Int?): View {
        val card = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = pal.cardBg(15f, density)
            setPadding(dp(13), dp(11), dp(13), dp(11))
        }
        card.addView(TextView(act).apply {
            text = title
            textSize = 11.5f
            setTextColor(pal.muted)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        val valColor = if (accentCol != null) gradeTextColor(accentCol) else pal.text
        card.addView(numText(value, 20f, valColor, bold = true).apply {
            setPadding(0, dp(4), 0, dp(3))
        })
        card.addView(numText(sub, 11f, pal.muted).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        return card
    }

    private fun buildRatioBar(ratio: Float, fillColor: Int): View {
        val track = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            background = pal.box(pal.track, 0, 4f, density)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(6))
        }
        val clamped = ratio.coerceIn(0f, 1f)
        if (clamped > 0f) {
            track.addView(View(act).apply {
                background = pal.box(fillColor, 0, 4f, density)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, clamped))
        }
        if (clamped < 1f) {
            track.addView(View(act), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f - clamped))
        }
        return track
    }

    private fun buildEmptyCard(msg: String): View = LinearLayout(act).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        background = pal.cardBg(16f, density)
        setPadding(dp(18), dp(24), dp(18), dp(24))
        addView(iconView(R.drawable.ic_file_text, 24, pal.muted))
        addView(TextView(act).apply {
            text = msg
            textSize = 13f
            setTextColor(pal.muted)
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, 0)
        })
    }

    // =========================================================================
    // ЭКСПОРТ ОТЧЁТА В ЧИСТЫЙ ТЕКСТ («КОПИРОВАТЬ» / «ПОДЕЛИТЬСЯ»)
    // =========================================================================

    private fun buildExportText(kind: ReportKind, snap: SgoSnapshot): String {
        val sb = StringBuilder()
        sb.append(kind.title).append('\n')
        val hdr = listOf(snap.studentName, snap.className, snap.termName, snap.schoolName)
            .filter { it.isNotBlank() }
            .joinToString(" · ")
        if (hdr.isNotBlank()) sb.append(hdr).append('\n')
        if (kind.usesWeek) sb.append("Период: ").append(fmtWeekRange(activeWeekStart(snap))).append('\n')
        if (kind.usesPeriod) sb.append("Период: ").append(periodFilter.label).append('\n')
        sb.append("—".repeat(32)).append('\n')

        when (kind) {
            ReportKind.PARENT_LETTER -> {
                val summaries = snap.subjectSummaries()
                val ordered = orderedSubjects(snap, summaries)
                val allMarks = snap.allMarks()
                val marksBySubj = allMarks.groupBy { normSubj(it.subject) }
                val weekMon = activeWeekStart(snap)
                val weekIsos = (0 until 7).map { weekMon.plusDays(it.toLong()).format(DateTimeFormatter.ISO_LOCAL_DATE) }.toSet()
                var t5 = 0; var t4 = 0; var t3 = 0; var t2 = 0
                for ((name, s) in ordered) {
                    val ms = marksBySubj[normSubj(name)].orEmpty()
                    val c = countMarks(ms)
                    t5 += c[0]; t4 += c[1]; t3 += c[2]; t2 += c[3]
                    val avg = if (s != null) subjectNumericAvg(s) else numericWeightedAvg(ms)
                    val weekStr = ms.filter {
                        it.dateIso in weekIsos && (it.numericMark != null || it.markText.uppercase(Locale.getDefault()) in absenceCodes)
                    }.sortedBy { it.dateIso }.joinToString(" ") {
                        "${parseIsoSafe(it.dateIso)?.dayOfMonth ?: ""}:${it.numericMark ?: it.markText}"
                    }
                    sb.append(name).append(": ")
                    if (c.sum() == 0 && avg == null) {
                        sb.append("нет оценок")
                    } else {
                        sb.append("5×${c[0]} 4×${c[1]} 3×${c[2]} 2×${c[3]} | ср. ${fmtAvgComma(avg).ifBlank { "—" }}")
                    }
                    if (weekStr.isNotBlank()) sb.append(" | неделя: ").append(weekStr)
                    sb.append('\n')
                }
                sb.append("—".repeat(32)).append('\n')
                sb.append("Итого: 5×$t5 4×$t4 3×$t3 2×$t2 | Общий ср. балл: ${fmtAvgComma(overallNumericGpa(snap)).ifBlank { "—" }}\n")
            }

            ReportKind.FINAL_MARKS -> {
                val summaries = snap.subjectSummaries()
                for ((name, s) in orderedSubjects(snap, summaries)) {
                    val avg = s?.let { subjectNumericAvg(it) }
                    val term = s?.termMark?.takeIf { it.isNotBlank() }
                        ?: avg?.roundToInt()?.let { "~$it" } ?: "—"
                    sb.append("$name: ср. ${fmtAvgDot(avg)} | итог: $term\n")
                }
                sb.append("Общий средний балл: ${fmtAvgDot(overallNumericGpa(snap))}\n")
            }

            ReportKind.AVG_SCORE -> {
                sb.append("Общий средний балл (без точек): ${fmtAvgDot(overallNumericGpa(snap))}\n")
                val ranked = snap.subjectSummaries()
                    .map { it to subjectNumericAvg(it) }
                    .filter { it.second != null }
                    .sortedByDescending { it.second }
                ranked.forEachIndexed { idx, (s, avg) ->
                    sb.append("${idx + 1}. ${s.subject}: ${fmtAvgDot(avg)} (${s.numericCount} оц.)\n")
                }
            }

            ReportKind.AVG_DYNAMICS -> {
                val pts = computeWeeklyDynamics(snap)
                for (p in pts) {
                    val dStr = p.delta?.let { if (it >= 0) "+${fmtAvgDot(it)}" else fmtAvgDot(it) } ?: "—"
                    sb.append("${fmtWeekShort(p.weekStart)}: за нед. ${fmtAvgDot(p.weekAvg)} (${p.markCount} оц.) | накоп. ${fmtAvgDot(p.cumulativeAvg)} ($dStr)\n")
                }
            }

            ReportKind.STUDENT_PERF -> {
                val numeric = filterMarksByPeriod(snap.allMarks()).filter { it.numericMark != null }
                val avg = if (periodFilter == PeriodFilter.ALL) overallNumericGpa(snap) else numericWeightedAvg(numeric)
                sb.append("Средний балл: ${fmtAvgDot(avg)} | Оценок: ${numeric.size}\n")
                for ((subj, list) in numeric.groupBy { it.subject }.toSortedMap(String.CASE_INSENSITIVE_ORDER)) {
                    sb.append("\n").append(subj).append(" (ср. ${fmtAvgDot(numericWeightedAvg(list))}):\n")
                    for (m in list) {
                        sb.append("  ${fmtShortDate(m.dateIso)} — ${m.markText}")
                        if (m.weight > 0) sb.append(" (вес ${m.weight})")
                        if (m.title.isNotBlank()) sb.append(" · ${m.title}")
                        if (m.comment.isNotBlank()) sb.append(" [${m.comment}]")
                        sb.append('\n')
                    }
                }
            }

            ReportKind.STUDENT_PERF_ATTEND -> {
                val filtered = filterMarksByPeriod(snap.allMarks())
                val numeric = filtered.filter { it.numericMark != null }
                val absences = filtered.filter { it.markText.uppercase(Locale.getDefault()) in absenceCodes }
                val avg = if (periodFilter == PeriodFilter.ALL) overallNumericGpa(snap) else numericWeightedAvg(numeric)
                sb.append("Средний балл: ${fmtAvgDot(avg)} | Оценок: ${numeric.size} | Пропусков: ${absences.size}\n")
                if (absences.isNotEmpty()) {
                    sb.append("\nПропуски:\n")
                    for (a in absences) {
                        sb.append("  ${fmtShortDate(a.dateIso)} — ${a.subject}: ${a.markText} (${decodeAttendance(a.markText)})\n")
                    }
                }
            }

            ReportKind.QUALITY_SUMMARY -> {
                val c = countMarks(snap.allMarks())
                val tot = c.sum()
                if (tot > 0) {
                    val pass = (c[0] + c[1] + c[2]) * 100.0 / tot
                    val qual = (c[0] + c[1]) * 100.0 / tot
                    val sou = (c[0] * 100.0 + c[1] * 64.0 + c[2] * 36.0 + c[3] * 16.0) / tot
                    sb.append("Успеваемость: ${pass.roundToInt()}%\n")
                    sb.append("Качество знаний: ${qual.roundToInt()}%\n")
                    sb.append("СОУ: ${sou.roundToInt()}%\n")
                    sb.append("Средний балл: ${fmtAvgDot(overallNumericGpa(snap))}\n")
                    sb.append("Оценки: 5×${c[0]}, 4×${c[1]}, 3×${c[2]}, 2×${c[3]} (всего $tot)\n")
                    val risks = snap.subjectSummaries().mapNotNull { s ->
                        subjectNumericAvg(s)?.let { if (it < 3.0) "${s.subject} (${fmtAvgDot(it)})" else null }
                    }
                    sb.append("Зона риска (<3.0): ").append(if (risks.isEmpty()) "нет" else risks.joinToString(", ")).append('\n')
                } else {
                    sb.append("Числовых оценок пока нет.\n")
                }
            }

            ReportKind.JOURNAL_ACCESS -> {
                val syncStr = if (snap.updatedAt > 0L) {
                    SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Locale.getDefault()).format(Date(snap.updatedAt))
                } else "—"
                val assigns = snap.days.sumOf { d -> d.lessons.sumOf { it.assignments.size } }
                sb.append("Синхронизация: $syncStr\n")
                sb.append("Загружено дней: ${snap.days.size}, оценок: ${snap.allMarks().count { it.numericMark != null }}, заданий: $assigns\n")
                sb.append("Портал: ${NetSchoolApi.PORTAL_URL}\n")
            }
        }
        return sb.toString().trimEnd()
    }

    // =========================================================================
    // ВСПОМОГАТЕЛЬНЫЕ DRAWABLE И ГРАФИК (БЕЗ ДЕКОРАТИВНЫХ ТОЧЕК)
    // =========================================================================

    private class GridCellDrawable(
        private val fillColor: Int,
        private val borderColor: Int,
        density: Float,
        private val drawTop: Boolean,
        private val drawLeft: Boolean,
        private val drawRight: Boolean,
        private val drawBottom: Boolean
    ) : Drawable() {
        private val strokePx = (0.75f * density).coerceAtLeast(1f)
        private val fillPaint = Paint().apply {
            style = Paint.Style.FILL
            color = fillColor
        }
        private val linePaint = Paint().apply {
            style = Paint.Style.STROKE
            strokeWidth = strokePx
            color = borderColor
        }

        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.width() <= 0 || b.height() <= 0) return
            canvas.drawRect(b, fillPaint)
            val half = strokePx * 0.5f
            val l = b.left.toFloat()
            val t = b.top.toFloat()
            val r = b.right.toFloat()
            val bm = b.bottom.toFloat()
            if (drawTop) canvas.drawLine(l, t + half, r, t + half, linePaint)
            if (drawLeft) canvas.drawLine(l + half, t, l + half, bm, linePaint)
            if (drawRight) canvas.drawLine(r - half, t, r - half, bm, linePaint)
            if (drawBottom) canvas.drawLine(l, bm - half, r, bm - half, linePaint)
        }

        override fun setAlpha(alpha: Int) {
            fillPaint.alpha = alpha
            linePaint.alpha = alpha
        }

        override fun setColorFilter(cf: ColorFilter?) {
            fillPaint.colorFilter = cf
            linePaint.colorFilter = cf
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private inner class DynamicsChartView(
        ctx: Context,
        private val points: List<WeeklyPoint>,
        private val palette: Palette
    ) : View(ctx) {
        private val d = ctx.resources.displayMetrics.density
        private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1f * d
            color = palette.divider
        }
        private val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.muted
            textSize = 10f * d
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        private val valPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.text
            textSize = 9.5f * d
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.2f * d
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = if (palette.isMySchool) Color.WHITE else palette.accent
        }
        private val barRect = RectF()
        private val trendPath = Path()

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 4f || h <= 4f || points.isEmpty()) return

            val padLeft = 28f * d
            val padRight = 8f * d
            val padTop = 18f * d
            val padBottom = 24f * d
            val plotW = (w - padLeft - padRight).coerceAtLeast(10f)
            val plotH = (h - padTop - padBottom).coerceAtLeast(10f)

            val minVal = 2.0
            val maxVal = 5.0
            fun yFor(v: Double): Float {
                val norm = ((v.coerceIn(minVal, maxVal) - minVal) / (maxVal - minVal)).toFloat()
                return padTop + plotH * (1f - norm)
            }

            // Горизонтальная сетка 5.0 / 4.0 / 3.0 / 2.0
            for (g in 2..5) {
                val y = yFor(g.toDouble())
                canvas.drawLine(padLeft, y, w - padRight, y, gridPaint)
                axisPaint.textAlign = Paint.Align.RIGHT
                canvas.drawText(g.toString(), padLeft - 6f * d, y + 3.5f * d, axisPaint)
            }

            val n = points.size
            val slotW = plotW / n.toFloat()
            val barW = (slotW * 0.54f).coerceIn(8f * d, 26f * d)
            val radius = 4f * d
            val baseLineY = yFor(minVal)

            trendPath.reset()
            points.forEachIndexed { idx, p ->
                val cx = padLeft + slotW * (idx + 0.5f)
                val barTop = yFor(p.weekAvg)
                val baseCol = gradeColor(p.weekAvg)
                barPaint.color = alphaCol(baseCol, if (palette.light) 0x55 else 0x62)
                barRect.set(cx - barW / 2f, barTop, cx + barW / 2f, baseLineY)
                canvas.drawRoundRect(barRect, radius, radius, barPaint)

                // Подпись значения над столбцом (если помещается)
                if (n <= 8 || idx == n - 1 || idx % 2 == 0) {
                    canvas.drawText(
                        String.format(Locale.US, "%.1f", p.weekAvg),
                        cx,
                        max(11f * d, barTop - 4f * d),
                        valPaint
                    )
                }

                // Подпись даты недели на оси X
                if (n <= 6 || idx == 0 || idx == n - 1 || idx % 2 == 0) {
                    axisPaint.textAlign = Paint.Align.CENTER
                    val lbl = "${p.weekStart.dayOfMonth}.${p.weekStart.monthValue}"
                    canvas.drawText(lbl, cx, h - 6f * d, axisPaint)
                }

                // Линия накопленного среднего балла (без декоративных точек)
                val ty = yFor(p.cumulativeAvg)
                if (idx == 0) trendPath.moveTo(cx, ty) else trendPath.lineTo(cx, ty)
            }

            if (n >= 2) {
                canvas.drawPath(trendPath, linePaint)
            }
        }
    }
}

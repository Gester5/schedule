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
import android.view.ViewConfiguration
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
import java.util.TreeSet
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Нативный раздел «Отчёты» Сетевого города (poo.susu.ru) — 1-в-1 со структурой и таблицами СГО:
 * - Каталог 1-в-1 («Итоги успеваемости» + «Текущая успеваемость и посещаемость» + карточка письма родителям)
 * - Пиксельно-ровный движок таблиц UniformGridRow (единые фиксированные ширины колонок, авто-высота строк,
 *   запрет перехвата горизонтального свайпа вертикальным ScrollView)
 * - Все 8 отчётов оформлены ровными таблицами Сетевого города; средний балл строго без точек «•».
 */
class NetSchoolReportsUi(
    private val act: Activity,
    private val getPal: () -> Palette,
    private val haptic: (View) -> Unit,
    private val onStateChanged: (keepScroll: Boolean) -> Unit
) {
    private enum class ReportKind(
        val group: Int,
        val title: String,
        val usesWeek: Boolean = false,
        val usesPeriod: Boolean = false
    ) {
        FINAL_MARKS(1, "Итоговые отметки"),
        AVG_SCORE(1, "Средний балл", usesPeriod = true),
        AVG_DYNAMICS(1, "Динамика среднего балла"),
        STUDENT_PERF(2, "Отчет об успеваемости ученика", usesPeriod = true),
        STUDENT_PERF_ATTEND(2, "Отчет об успеваемости и посещаемости ученика", usesPeriod = true),
        QUALITY_SUMMARY(2, "Итоги успеваемости и качества знаний"),
        JOURNAL_ACCESS(2, "Отчет о доступе к классному журналу"),
        PARENT_LETTER(2, "Информационное письмо для родителей", usesWeek = true)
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

    private data class GridCellSpec(
        val text: String,
        val gravity: Int = Gravity.CENTER,
        val bold: Boolean = false,
        val textColor: Int? = null,
        val bgColor: Int? = null,
        val sizeSp: Float = 12f,
        val maxLines: Int = 3,
        val padHDp: Int = 5
    )

    private var activeReport: ReportKind? = null
    private var selectedWeekStart: LocalDate? = null
    private var periodFilter: PeriodFilter = PeriodFilter.ALL
    private var generatedAtMs: Long = 0L

    private val density: Float get() = act.resources.displayMetrics.density.coerceAtLeast(1f)
    private val pal: Palette get() = getPal()

    private fun dp(v: Int): Int = (v * density).roundToInt()
    private fun lpMatchWrap(top: Int = 0, bottom: Int = 0) =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = top
            bottomMargin = bottom
        }

    private val monthsShort = arrayOf(
        "янв", "фев", "мар", "апр", "май", "июн",
        "июл", "авг", "сен", "окт", "ноя", "дек"
    )
    private val monthsFull = arrayOf(
        "Январь", "Февраль", "Март", "Апрель", "Май", "Июнь",
        "Июль", "Август", "Сентябрь", "Октябрь", "Ноябрь", "Декабрь"
    )
    private val absenceCodes = setOf("Н", "У", "Б", "О", "ОТ", "ОП", "УП", "НП", "ОСВ")

    private fun attendanceColor(code: String): Int {
        val up = code.uppercase(Locale.getDefault())
        return if (pal.light) {
            when (up) {
                "НП", "Н" -> Color.parseColor("#BE123C")
                "ОП" -> Color.parseColor("#B45309")
                "УП", "У" -> Color.parseColor("#0F766E")
                "Б" -> Color.parseColor("#0369A1")
                "ОТ", "О" -> Color.parseColor("#6D28D9")
                else -> Color.parseColor("#4F46E5")
            }
        } else {
            when (up) {
                "НП", "Н" -> Color.parseColor("#FB7185")
                "ОП" -> Color.parseColor("#FBBF24")
                "УП", "У" -> Color.parseColor("#2DD4BF")
                "Б" -> Color.parseColor("#38BDF8")
                "ОТ", "О" -> Color.parseColor("#A78BFA")
                else -> Color.parseColor("#A5B4FC")
            }
        }
    }

    /**
     * Объединяет ячейки официального отчёта studenttotal и оценки/пропуски из дневника по ключу (предмет, дата).
     * Устраняет дубликаты при совпадении, сохраняя несколько разных отметок в один день (например «5 4» или «ОП 4»).
     */
    private fun buildMergedCellMap(
        snap: SgoSnapshot,
        includeAttendance: Boolean,
        cutoffDate: LocalDate? = null,
        maxDate: LocalDate? = null
    ): Pair<Map<String, List<String>>, List<String>> {
        val map = HashMap<String, MutableList<String>>()
        val dateSet = TreeSet<String>()

        fun inRange(iso: String): Boolean {
            val d = parseIsoSafe(iso) ?: return false
            if (cutoffDate != null && d.isBefore(cutoffDate)) return false
            if (maxDate != null && d.isAfter(maxDate)) return false
            return true
        }

        // 1. Сначала раскладываем официальные ячейки из studenttotal (уже содержат оценки + ОТ/ОП/УП/НП/Б)
        for (oc in snap.officialCells) {
            if (!inRange(oc.dateIso)) continue
            val sk = NetSchoolApi.normSubjectKey(oc.subject)
            if (sk.isBlank()) continue
            val rawTokens = oc.text.split(Regex("\\s+")).filter { it.isNotBlank() }.map { t ->
                if (t == "." || t == "·") "•" else t
            }
            val filtered = if (includeAttendance) {
                rawTokens
            } else {
                rawTokens.filter { it.uppercase(Locale.getDefault()) !in absenceCodes }
            }
            if (filtered.isEmpty()) continue
            val key = "$sk|${oc.dateIso}"
            map.getOrPut(key) { ArrayList() }.addAll(filtered)
            dateSet.add(oc.dateIso)
        }

        // 2. Подмешиваем данные из дневника (allMarks) с мультимножественной дедупликацией по (предмет, дата)
        val diaryBuckets = HashMap<String, MutableList<String>>()
        for (m in snap.allMarks()) {
            if (!inRange(m.dateIso)) continue
            val sk = NetSchoolApi.normSubjectKey(m.subject)
            if (sk.isBlank()) continue
            val up = m.markText.trim().uppercase(Locale.getDefault())
            val tok = when {
                m.numericMark != null -> m.numericMark.toString()
                m.isDuty || m.markText == "•" || m.markText == "." -> "•"
                includeAttendance && up in absenceCodes -> up
                else -> continue
            }
            val key = "$sk|${m.dateIso}"
            diaryBuckets.getOrPut(key) { ArrayList() }.add(tok)
        }
        for ((key, dToks) in diaryBuckets) {
            val dateIso = key.substringAfter('|')
            val existing = map.getOrPut(key) { ArrayList() }
            // Подсчитываем уже имеющиеся токены в этой ячейке, чтобы не удваивать одинаковые оценки
            val counts = HashMap<String, Int>()
            for (t in existing) counts[t] = (counts[t] ?: 0) + 1
            val added = HashMap<String, Int>()
            for (t in dToks) {
                val have = counts[t] ?: 0
                val seen = added[t] ?: 0
                if (seen < have) {
                    added[t] = seen + 1
                } else {
                    existing.add(t)
                    dateSet.add(dateIso)
                }
            }
        }
        return map to dateSet.toList()
    }

    /**
     * Строит 2-уровневую календарную таблицу 1-в-1 с Сетевым городом (Месяцы → Дни месяца),
     * показывая конкретные даты выставления каждой оценки и (при includeAttendance=true) коды ОТ/ОП/УП/НП/Б.
     */
    private fun buildDateMatrixTable(
        snap: SgoSnapshot,
        ordered: List<Pair<String, SgoSubjectSummary?>>,
        cellMap: Map<String, List<String>>,
        datesIso: List<String>,
        includeAttendance: Boolean,
        filteredMarks: List<SgoMarkItem>,
        absBySubj: Map<String, List<SgoMarkItem>> = emptyMap()
    ): View {
        val parsedDates = datesIso.mapNotNull { iso -> parseIsoSafe(iso)?.let { iso to it } }
        // Группируем колонки дат по (Год, Месяц) для двухуровневой шапки «Сентябрь | Октябрь | ...»
        val monthGroups = ArrayList<Pair<String, List<Pair<String, LocalDate>>>>()
        for ((iso, ld) in parsedDates) {
            val label = monthsFull[(ld.monthValue - 1).coerceIn(0, 11)]
            val last = monthGroups.lastOrNull()
            if (last != null && last.first == label && last.second.last().second.year == ld.year) {
                (last.second as MutableList).add(iso to ld)
            } else {
                monthGroups.add(label to mutableListOf(iso to ld))
            }
        }

        val wSubj = dp(148)
        val wDate = dp(38)
        val wAvg = dp(56)
        val wAtt = dp(34)
        val wTerm = dp(46)

        val dateColsCount = parsedDates.size
        val attLabels = if (includeAttendance) listOf("ОТ", "ОП", "УП", "НП", "Б") else emptyList()
        val colWList = ArrayList<Int>(1 + dateColsCount + 1 + attLabels.size + 1).apply {
            add(wSubj)
            repeat(dateColsCount) { add(wDate) }
            add(wAvg)
            repeat(attLabels.size) { add(wAtt) }
            add(wTerm)
        }
        val colW = colWList.toIntArray()
        val wDatesTotal = dateColsCount * wDate
        val wAttTotal = attLabels.size * wAtt
        val wRightAll = wDatesTotal + wAvg + wAttTotal + wTerm

        val table = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }

        // --- Двухуровневая шапка (1-в-1 Сетевой город table-print) ---
        val topWList = ArrayList<Int>()
        for ((_, list) in monthGroups) topWList.add(list.size * wDate)
        topWList.add(wAvg)
        if (includeAttendance) topWList.add(wAttTotal)
        topWList.add(wTerm)

        val topRow = UniformGridRow(act, topWList.toIntArray(), dp(30))
        monthGroups.forEach { (mLbl, list) ->
            topRow.addView(
                makeGridCell(
                    GridCellSpec(
                        text = if (list.size == 1) mLbl.take(3) else mLbl,
                        gravity = Gravity.CENTER,
                        bold = true,
                        bgColor = tableHeaderBg,
                        sizeSp = 11f,
                        maxLines = 1,
                        padHDp = 2
                    ),
                    drawTop = false, drawLeft = false, drawRight = true, drawBottom = true
                )
            )
        }
        topRow.addView(
            makeGridCell(
                GridCellSpec("Ср.", Gravity.CENTER, bold = true, bgColor = tableHeaderBg, sizeSp = 11f, maxLines = 1, padHDp = 2),
                drawTop = false, drawLeft = false, drawRight = true, drawBottom = false
            )
        )
        if (includeAttendance) {
            topRow.addView(
                makeGridCell(
                    GridCellSpec("Посещаемость", Gravity.CENTER, bold = true, bgColor = tableHeaderBg, sizeSp = 11f, maxLines = 1, padHDp = 2),
                    drawTop = false, drawLeft = false, drawRight = true, drawBottom = true
                )
            )
        }
        topRow.addView(
            makeGridCell(
                GridCellSpec("Итог", Gravity.CENTER, bold = true, bgColor = tableHeaderBg, sizeSp = 11f, maxLines = 1, padHDp = 2),
                drawTop = false, drawLeft = false, drawRight = false, drawBottom = false
            )
        )

        val subW = colW.copyOfRange(1, colW.size)
        val subRow = UniformGridRow(act, subW, dp(28))
        var subIdx = 0
        val subLast = subW.lastIndex
        for ((_, ld) in parsedDates) {
            subRow.addView(
                makeGridCell(
                    GridCellSpec(ld.dayOfMonth.toString(), Gravity.CENTER, bold = true, bgColor = tableHeaderBg, sizeSp = 11f, maxLines = 1, padHDp = 1),
                    drawTop = false, drawLeft = false, drawRight = subIdx < subLast, drawBottom = true
                )
            )
            subIdx++
        }
        subRow.addView(
            makeGridCell(
                GridCellSpec("балл", Gravity.CENTER, bold = true, textColor = pal.muted, bgColor = tableHeaderBg, sizeSp = 10f, maxLines = 1, padHDp = 1),
                drawTop = false, drawLeft = false, drawRight = subIdx < subLast, drawBottom = true
            )
        )
        subIdx++
        for (lbl in attLabels) {
            subRow.addView(
                makeGridCell(
                    GridCellSpec(lbl, Gravity.CENTER, bold = true, textColor = attendanceColor(lbl), bgColor = tableHeaderBg, sizeSp = 10.5f, maxLines = 1, padHDp = 1),
                    drawTop = false, drawLeft = false, drawRight = subIdx < subLast, drawBottom = true
                )
            )
            subIdx++
        }
        subRow.addView(
            makeGridCell(
                GridCellSpec("", Gravity.CENTER, bgColor = tableHeaderBg, sizeSp = 10f, maxLines = 1, padHDp = 1),
                drawTop = false, drawLeft = false, drawRight = false, drawBottom = true
            )
        )

        val rightStack = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            addView(topRow)
            addView(subRow)
        }
        val headerBlock = UniformGridRow(act, intArrayOf(wSubj, wRightAll), dp(58))
        headerBlock.addView(
            makeGridCell(
                GridCellSpec("Предмет", Gravity.CENTER, bold = true, bgColor = tableHeaderBg, sizeSp = 12f, maxLines = 1),
                drawTop = false, drawLeft = false, drawRight = true, drawBottom = true
            )
        )
        headerBlock.addView(rightStack)
        table.addView(headerBlock)

        // --- Строки предметов ---
        val numBySubj = filteredMarks.filter { it.numericMark != null }.groupBy { normSubj(it.subject) }
        var totOt = 0; var totOp = 0; var totUp = 0; var totNp = 0; var totB = 0

        for ((displaySubj, summary) in ordered) {
            val sk = NetSchoolApi.normSubjectKey(displaySubj)
            val nk = normSubj(displaySubj)
            val subjMarks = numBySubj[nk].orEmpty()
            val subjAbs = absBySubj[sk] ?: absBySubj[nk].orEmpty()
            val avg = if (periodFilter == PeriodFilter.ALL && summary != null) subjectNumericAvg(summary) else numericWeightedAvg(subjMarks)

            val row = UniformGridRow(act, colW, dp(34))
            row.addView(
                makeGridCell(
                    GridCellSpec(displaySubj, Gravity.CENTER_VERTICAL or Gravity.START, bgColor = tableBodyBg, sizeSp = 11.5f, maxLines = 3, padHDp = 7),
                    drawTop = false, drawLeft = false, drawRight = true, drawBottom = true
                )
            )
            for ((iso, _) in parsedDates) {
                val toks = cellMap["$sk|$iso"].orEmpty()
                val cellText = toks.joinToString(" ")
                val firstTok = toks.firstOrNull().orEmpty()
                val cellColor = when {
                    toks.isEmpty() -> pal.dim
                    firstTok.uppercase(Locale.getDefault()) in absenceCodes -> attendanceColor(firstTok)
                    firstTok == "•" -> gradeTextColor(Color.parseColor("#EF4444"))
                    firstTok.toIntOrNull() != null -> gradeTextColor(gradeColor(firstTok.toDouble()))
                    else -> pal.text
                }
                row.addView(
                    makeGridCell(
                        GridCellSpec(
                            text = cellText,
                            gravity = Gravity.CENTER,
                            bold = toks.isNotEmpty(),
                            textColor = cellColor,
                            bgColor = tableBodyBg,
                            sizeSp = if (cellText.length >= 4) 10f else 11.5f,
                            maxLines = 2,
                            padHDp = 1
                        ),
                        drawTop = false, drawLeft = false, drawRight = true, drawBottom = true
                    )
                )
            }
            row.addView(
                makeGridCell(
                    GridCellSpec(fmtRuAvg(avg), Gravity.CENTER, bold = avg != null, textColor = if (avg != null) gradeTextColor(gradeColor(avg)) else pal.dim, bgColor = tableBodyBg, sizeSp = 11.5f, maxLines = 1, padHDp = 2),
                    drawTop = false, drawLeft = false, drawRight = true, drawBottom = true
                )
            )
            if (includeAttendance) {
                var cOt = 0; var cOp = 0; var cUp = 0; var cNp = 0; var cB = 0
                for (a in subjAbs) {
                    when (a.markText.uppercase(Locale.getDefault())) {
                        "ОТ", "О" -> cOt++
                        "ОП" -> cOp++
                        "УП", "У" -> cUp++
                        "НП", "Н" -> cNp++
                        "Б" -> cB++
                    }
                }
                totOt += cOt; totOp += cOp; totUp += cUp; totNp += cNp; totB += cB
                val attVals = listOf("ОТ" to cOt, "ОП" to cOp, "УП" to cUp, "НП" to cNp, "Б" to cB)
                for ((code, cnt) in attVals) {
                    row.addView(
                        makeGridCell(
                            GridCellSpec(
                                text = if (cnt > 0) cnt.toString() else "",
                                gravity = Gravity.CENTER,
                                bold = cnt > 0,
                                textColor = if (cnt > 0) attendanceColor(code) else pal.dim,
                                bgColor = tableBodyBg,
                                sizeSp = 11.5f,
                                maxLines = 1,
                                padHDp = 1
                            ),
                            drawTop = false, drawLeft = false, drawRight = true, drawBottom = true
                        )
                    )
                }
            }
            row.addView(
                makeGridCell(
                    GridCellSpec(summary?.termMark?.trim().orEmpty(), Gravity.CENTER, bold = true, bgColor = tableBodyBg, sizeSp = 11.5f, maxLines = 1, padHDp = 2),
                    drawTop = false, drawLeft = false, drawRight = false, drawBottom = true
                )
            )
            table.addView(row)
        }

        // --- Строка «Итого» ---
        val overallGpa = if (periodFilter == PeriodFilter.ALL) overallNumericGpa(snap) else numericWeightedAvg(filteredMarks)
        val totCols = ArrayList<Int>().apply {
            add(wSubj)
            if (wDatesTotal > 0) add(wDatesTotal)
            add(wAvg)
            repeat(attLabels.size) { add(wAtt) }
            add(wTerm)
        }
        val totalRow = UniformGridRow(act, totCols.toIntArray(), dp(36))
        totalRow.addView(makeGridCell(GridCellSpec("Итого", Gravity.CENTER, bold = true, bgColor = tableTotalBg, sizeSp = 12f), false, false, true, false))
        if (wDatesTotal > 0) {
            totalRow.addView(makeGridCell(GridCellSpec("Дат: ${parsedDates.size}", Gravity.CENTER, textColor = pal.muted, bgColor = tableTotalBg, sizeSp = 11f), false, false, true, false))
        }
        totalRow.addView(makeGridCell(GridCellSpec(fmtRuAvg(overallGpa), Gravity.CENTER, bold = true, bgColor = tableTotalBg, sizeSp = 12f), false, false, true, false))
        if (includeAttendance) {
            for ((code, cnt) in listOf("ОТ" to totOt, "ОП" to totOp, "УП" to totUp, "НП" to totNp, "Б" to totB)) {
                totalRow.addView(
                    makeGridCell(
                        GridCellSpec(if (cnt > 0) cnt.toString() else "", Gravity.CENTER, bold = true, textColor = if (cnt > 0) attendanceColor(code) else pal.dim, bgColor = tableTotalBg, sizeSp = 11.5f),
                        false, false, true, false
                    )
                )
            }
        }
        totalRow.addView(makeGridCell(GridCellSpec("", Gravity.CENTER, bgColor = tableTotalBg), false, false, false, false))
        table.addView(totalRow)

        return wrapTableContainer(table, showScrollHint = true)
    }

    val isViewingReport: Boolean get() = activeReport != null

    fun closeReport(): Boolean {
        if (activeReport == null) return false
        activeReport = null
        onStateChanged(false)
        return true
    }

    fun reset() {
        activeReport = null
        selectedWeekStart = null
        periodFilter = PeriodFilter.ALL
        generatedAtMs = 0L
    }

    fun buildView(snap: SgoSnapshot): View {
        val current = activeReport
        return if (current == null) buildCatalogView(snap) else buildReportViewer(current, snap)
    }

    // =========================================================================
    // МАТЕМАТИКА ОЦЕНОК (СТРОГО БЕЗ ТОЧЕК «•», ФОРМАТ 1-В-1 С СЕТЕВЫМ ГОРОДОМ)
    // =========================================================================

    private fun normSubj(s: String): String =
        s.trim().replace(Regex("\\s+"), " ").lowercase(Locale.getDefault())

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

    private fun subjectNumericAvg(s: SgoSubjectSummary): Double? =
        s.officialAvg?.takeIf { it.isFinite() && it > 0.0 } ?: numericWeightedAvg(s.marks)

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

    /** Формат Ср. балл 1-в-1 как в Сетевом городе (4,8 · 4,88 · 4 · 4,01 — без лишних нулей). */
    private fun fmtRuAvg(v: Double?): String {
        if (v == null || !v.isFinite()) return ""
        val rounded = (v * 100.0).roundToInt() / 100.0
        val s = String.format(Locale.US, "%.2f", rounded)
            .replace(Regex("0+$"), "")
            .replace(Regex("\\.$"), "")
        return s.replace('.', ',')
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
        if (allDates.any { !it.isBefore(todayMon) && !it.isAfter(todayEnd) }) return todayMon
        val latest = allDates.maxOrNull()
        if (latest != null) return latest.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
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

    /** Естественный порядок всех предметов СГО (включая предметы без оценок, как на скриншоте СГО). */
    private fun orderedSubjects(snap: SgoSnapshot, summaries: List<SgoSubjectSummary>): List<Pair<String, SgoSubjectSummary?>> {
        val sumMap = HashMap<String, SgoSubjectSummary>()
        for (s in summaries) sumMap[normSubj(s.subject)] = s
        val seen = LinkedHashMap<String, String>()
        fun addSubj(raw: String) {
            val clean = raw.trim()
            val k = normSubj(clean)
            if (k.isEmpty() || k.startsWith("итого") || k.startsWith("всего") || k.startsWith("средний балл")) return
            if (!seen.containsKey(k)) seen[k] = clean
        }
        for (os in snap.officialSubjects) addSubj(os.subject)
        for (d in snap.days) for (l in d.lessons) addSubj(l.subject)
        for (s in summaries) addSubj(s.subject)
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

    private fun fmtDotShortDate(d: LocalDate): String =
        "${d.dayOfMonth}.${d.monthValue}.${(d.year % 100).toString().padStart(2, '0')}"

    private fun fmtDotShortDate(iso: String): String =
        parseIsoSafe(iso)?.let { fmtDotShortDate(it) } ?: iso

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

    // =========================================================================
    // ПАЛИТРА ТАБЛИЦ (1-В-1 С ТЁМНОЙ/СВЕТЛОЙ ТЕМОЙ СЕТЕВОГО ГОРОДА)
    // =========================================================================

    private val tableGridColor: Int
        get() = when {
            pal.light -> Color.parseColor("#CBD5E1")
            pal.isMySchool -> Color.parseColor("#2E2E36")
            pal.isGlass -> Color.argb(72, 255, 255, 255)
            else -> Color.parseColor("#2F2F38")
        }

    private val tableHeaderBg: Int
        get() = when {
            pal.light -> Color.parseColor("#ECECE9")
            pal.isMySchool -> Color.parseColor("#18181D")
            pal.isGlass -> Color.parseColor("#34FFFFFF")
            else -> Color.parseColor("#1E1E24")
        }

    private val tableBodyBg: Int
        get() = when {
            pal.light -> Color.parseColor("#FFFFFF")
            pal.isMySchool -> Color.parseColor("#0B0B0E")
            pal.isGlass -> Color.parseColor("#1AE6F4FF")
            else -> Color.parseColor("#121216")
        }

    private val tableTotalBg: Int
        get() = when {
            pal.light -> Color.parseColor("#F1F1EE")
            pal.isMySchool -> Color.parseColor("#15151A")
            pal.isGlass -> Color.parseColor("#2CFFFFFF")
            else -> Color.parseColor("#1B1B21")
        }

    private val linkBlue: Int
        get() = when {
            pal.light -> Color.parseColor("#1D4ED8")
            pal.isMySchool -> Color.parseColor("#7CB8FF")
            else -> Color.parseColor("#7DD3FC")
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
                else -> Color.parseColor("#E4E4E7")
            }
        }
        return when (base) {
            Color.parseColor("#22C55E") -> Color.parseColor("#15803D")
            Color.parseColor("#3B82F6") -> Color.parseColor("#1D4ED8")
            Color.parseColor("#EAB308") -> Color.parseColor("#A16207")
            Color.parseColor("#EF4444") -> Color.parseColor("#B91C1C")
            Color.parseColor("#818CF8") -> Color.parseColor("#4F46E5")
            else -> Color.parseColor("#3F3F46")
        }
    }

    private fun iconView(resId: Int, sizeDp: Int, tint: Int): ImageView =
        ImageView(act).apply {
            setImageResource(resId)
            setColorFilter(tint)
            layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
        }

    private fun attachPressScale(v: View) {
        v.setOnTouchListener { view, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> view.animate().scaleX(0.98f).scaleY(0.98f).setDuration(80).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    view.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
            }
            false
        }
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
    // 1. КАТАЛОГ ОТЧЁТОВ (1-В-1 КАК В СЕТЕВОМ ГОРОДЕ: СКРИНШОТЫ 3 И 1)
    // =========================================================================

    private fun buildCatalogView(snap: SgoSnapshot): View {
        val root = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = lpMatchWrap()
        }

        // Точный каталог Сетевого города в 2 группах (Скриншот 3)
        val menuCard = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = pal.cardBg(18f, density)
            setPadding(dp(16), dp(14), dp(14), dp(10))
        }

        menuCard.addView(groupHeading("Итоги успеваемости"), lpMatchWrap(bottom = dp(6)))
        listOf(
            ReportKind.FINAL_MARKS,
            ReportKind.AVG_SCORE,
            ReportKind.AVG_DYNAMICS
        ).forEach { kind ->
            menuCard.addView(buildNetSchoolLinkRow(kind, snap), lpMatchWrap())
        }

        menuCard.addView(hairlineDivider(marginV = dp(8)))
        menuCard.addView(groupHeading("Текущая успеваемость и посещаемость"), lpMatchWrap(bottom = dp(6)))
        listOf(
            ReportKind.STUDENT_PERF,
            ReportKind.STUDENT_PERF_ATTEND,
            ReportKind.QUALITY_SUMMARY,
            ReportKind.JOURNAL_ACCESS,
            ReportKind.PARENT_LETTER
        ).forEach { kind ->
            menuCard.addView(buildNetSchoolLinkRow(kind, snap), lpMatchWrap())
        }
        root.addView(menuCard, lpMatchWrap(bottom = dp(12)))

        // Быстрая карточка «Информационное письмо для родителей» (Скриншот 1)
        root.addView(buildParentLetterPromoCard(snap), lpMatchWrap(bottom = dp(12)))
        return root
    }

    private fun groupHeading(title: String): TextView = TextView(act).apply {
        text = title
        textSize = 14f
        setTextColor(pal.text)
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        includeFontPadding = false
    }

    private fun hairlineDivider(marginV: Int = 0): View = View(act).apply {
        setBackgroundColor(pal.divider)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1).coerceAtLeast(1)).apply {
            topMargin = marginV
            bottomMargin = marginV
        }
    }

    private fun buildNetSchoolLinkRow(kind: ReportKind, snap: SgoSnapshot): View {
        val row = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = pal.ripple(ColorDrawable(Color.TRANSPARENT))
            setPadding(dp(10), dp(10), dp(4), dp(10))
            isClickable = true
            isFocusable = true
        }
        row.addView(TextView(act).apply {
            text = kind.title
            textSize = 13.5f
            setTextColor(linkBlue)
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(iconView(R.drawable.ic_chevron_right, 15, pal.dim).apply {
            (layoutParams as? LinearLayout.LayoutParams)?.leftMargin = dp(8)
        })
        attachPressScale(row)
        row.setOnClickListener {
            haptic(it)
            openReport(kind, snap)
        }
        return row
    }

    private fun buildParentLetterPromoCard(snap: SgoSnapshot): View {
        val olive = if (pal.light) Color.parseColor("#5B7E10") else Color.parseColor("#76951D")
        val card = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = pal.ripple(pal.cardBg(18f, density))
            isClickable = true
            isFocusable = true
        }
        val inner = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(15))
        }
        inner.addView(View(act).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(olive)
                cornerRadius = dp(99).toFloat()
            }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3)).apply { bottomMargin = dp(12) })

        inner.addView(TextView(act).apply {
            text = "ИНФОРМАЦИОННОЕ\nПИСЬМО ДЛЯ РОДИТЕЛЕЙ"
            textSize = 15.5f
            setTextColor(linkBlue)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setLineSpacing(dp(2).toFloat(), 1f)
            includeFontPadding = false
        }, lpMatchWrap(bottom = dp(8)))

        inner.addView(TextView(act).apply {
            text = "Сводка оценок и пропусков за последнюю неделю обучающегося"
            textSize = 13f
            setTextColor(pal.text)
            setLineSpacing(dp(2).toFloat(), 1f)
        }, lpMatchWrap(bottom = dp(6)))

        inner.addView(TextView(act).apply {
            text = "(Группа отчетов «Текущая успеваемость и посещаемость»)"
            textSize = 12f
            setTextColor(pal.muted)
            setTypeface(Typeface.SANS_SERIF, Typeface.ITALIC)
        }, lpMatchWrap())

        card.addView(inner, lpMatchWrap())
        attachPressScale(card)
        card.setOnClickListener {
            haptic(it)
            openReport(ReportKind.PARENT_LETTER, snap)
        }
        return card
    }

    private fun openReport(kind: ReportKind, snap: SgoSnapshot) {
        activeReport = kind
        if (kind.usesWeek && selectedWeekStart == null) {
            selectedWeekStart = defaultWeekStart(snap)
        }
        generatedAtMs = System.currentTimeMillis()
        onStateChanged(false)
    }

    // =========================================================================
    // 2. ОБЩАЯ ОБОЛОЧКА ПРОСМОТРЩИКА (БЕЗ ПЕРЕПОЛНЕНИЯ КНОПОК НА 360dp!)
    // =========================================================================

    private fun buildReportViewer(kind: ReportKind, snap: SgoSnapshot): View {
        val root = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = lpMatchWrap()
        }

        // Компактная кнопка «← Все отчёты» на отдельной строке — никогда не сминается
        val backRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val backBtn = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = pal.ripple(pal.outlinePill(18f, density))
            setPadding(dp(9), dp(7), dp(13), dp(7))
            isClickable = true
            isFocusable = true
        }
        backBtn.addView(iconView(R.drawable.ic_chevron_left, 15, pal.text))
        backBtn.addView(TextView(act).apply {
            text = "Все отчёты"
            textSize = 12.5f
            setTextColor(pal.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(4), 0, 0, 0)
            includeFontPadding = false
        })
        attachPressScale(backBtn)
        backBtn.setOnClickListener {
            haptic(it)
            activeReport = null
            onStateChanged(false)
        }
        backRow.addView(backBtn)
        root.addView(backRow, lpMatchWrap(bottom = dp(10)))

        // Панель параметров отчёта и действий (Сформировать · Копировать · Поделиться)
        val ctrlCard = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = pal.cardBg(18f, density)
            setPadding(dp(14), dp(13), dp(14), dp(13))
        }
        ctrlCard.addView(TextView(act).apply {
            text = kind.title
            textSize = 15.5f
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
            textSize = 11.5f
            setTextColor(pal.muted)
        }, lpMatchWrap(bottom = dp(10)))

        if (kind.usesWeek) ctrlCard.addView(buildWeekSelector(snap), lpMatchWrap(bottom = dp(10)))
        if (kind.usesPeriod) ctrlCard.addView(buildPeriodSelector(), lpMatchWrap(bottom = dp(10)))

        val actionsRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val genBtn = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = pal.ripple(pal.primaryBtnBg(14f, density))
            setPadding(dp(10), dp(9), dp(10), dp(9))
            isClickable = true
            isFocusable = true
        }
        genBtn.addView(TextView(act).apply {
            text = "Сформировать"
            textSize = 12f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(pal.primaryFg)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            includeFontPadding = false
        })
        attachPressScale(genBtn)
        genBtn.setOnClickListener {
            haptic(it)
            generatedAtMs = System.currentTimeMillis()
            Toast.makeText(act, "Отчёт сформирован", Toast.LENGTH_SHORT).show()
            onStateChanged(true)
        }

        val copyBtn = compactActionBtn(R.drawable.ic_copy, "Копировать") {
            copyText(kind.title, buildExportText(kind, snap))
        }
        val shareBtn = compactActionBtn(R.drawable.ic_share, "Отправить") {
            shareText(kind.title, buildExportText(kind, snap))
        }

        actionsRow.addView(genBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.15f).apply { rightMargin = dp(6) })
        actionsRow.addView(copyBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(6) })
        actionsRow.addView(shareBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.95f))
        ctrlCard.addView(actionsRow, lpMatchWrap())

        root.addView(ctrlCard, lpMatchWrap(bottom = dp(10)))

        val bodyView = when (kind) {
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

    private fun compactActionBtn(iconRes: Int, label: String, onClick: () -> Unit): View {
        val btn = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = pal.ripple(pal.outlinePill(14f, density))
            setPadding(dp(7), dp(9), dp(7), dp(9))
            isClickable = true
            isFocusable = true
        }
        btn.addView(iconView(iconRes, 13, pal.text2))
        btn.addView(TextView(act).apply {
            text = label
            textSize = 11.5f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(pal.text2)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(4), 0, 0, 0)
            includeFontPadding = false
        })
        attachPressScale(btn)
        btn.setOnClickListener { haptic(it); onClick() }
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
            setPadding(dp(10), dp(7), dp(10), dp(7))
            isClickable = true
            isFocusable = true
            addView(iconView(R.drawable.ic_chevron_left, 16, pal.text).apply {
                layoutParams = FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER)
            })
            setOnClickListener {
                haptic(it)
                selectedWeekStart = weekMon.minusWeeks(1)
                generatedAtMs = System.currentTimeMillis()
                onStateChanged(true)
            }
        }
        val label = TextView(act).apply {
            text = fmtWeekRange(weekMon)
            textSize = 12.5f
            setTextColor(pal.text)
            gravity = Gravity.CENTER
            fontFeatureSettings = "tnum"
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(6), dp(7), dp(6), dp(7))
            isClickable = true
            setOnClickListener {
                haptic(it)
                selectedWeekStart = defaultWeekStart(snap)
                generatedAtMs = System.currentTimeMillis()
                onStateChanged(true)
            }
        }
        val nextBtn = FrameLayout(act).apply {
            background = pal.ripple(pal.box(Color.TRANSPARENT, 0, 10f, density))
            setPadding(dp(10), dp(7), dp(10), dp(7))
            isClickable = true
            isFocusable = true
            addView(iconView(R.drawable.ic_chevron_right, 16, pal.text).apply {
                layoutParams = FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER)
            })
            setOnClickListener {
                haptic(it)
                selectedWeekStart = weekMon.plusWeeks(1)
                generatedAtMs = System.currentTimeMillis()
                onStateChanged(true)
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
                setTextColor(if (on) (if (pal.isMySchool) pal.onAccent else pal.text) else pal.muted)
                typeface = Typeface.create("sans-serif-medium", if (on) Typeface.BOLD else Typeface.NORMAL)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    if (periodFilter != pf) {
                        haptic(it)
                        periodFilter = pf
                        generatedAtMs = System.currentTimeMillis()
                        onStateChanged(true)
                    }
                }
            }
            row.addView(btn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        return row
    }

    // =========================================================================
    // ЕДИНЫЙ ДВИЖОК РОВНЫХ ТАБЛИЦ СЕТЕВОГО ГОРОДА (0px ДРЕЙФА, АВТО-ВЫСОТА)
    // =========================================================================

    private fun wrapTableContainer(tableView: View, showScrollHint: Boolean = false): View {
        val outer = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
        }
        if (showScrollHint) {
            outer.addView(TextView(act).apply {
                text = "Таблица прокручивается влево-вправо →"
                textSize = 11f
                setTextColor(pal.muted)
                setPadding(dp(2), 0, dp(2), dp(6))
            })
        }
        val frame = FrameLayout(act).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(tableBodyBg)
                cornerRadius = 10f * density
                setStroke(dp(1).coerceAtLeast(1), tableGridColor)
            }
            clipToOutline = true
        }
        val hsv = LockableHorizontalScrollView(act).apply {
            isHorizontalScrollBarEnabled = true
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        }
        hsv.addView(tableView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        frame.addView(hsv, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        outer.addView(frame, lpMatchWrap())
        return outer
    }

    private fun makeGridCell(
        spec: GridCellSpec,
        drawTop: Boolean,
        drawLeft: Boolean,
        drawRight: Boolean,
        drawBottom: Boolean
    ): TextView = TextView(act).apply {
        text = spec.text
        textSize = spec.sizeSp
        setTextColor(spec.textColor ?: pal.text)
        gravity = spec.gravity
        includeFontPadding = false
        fontFeatureSettings = "tnum"
        maxLines = spec.maxLines
        ellipsize = TextUtils.TruncateAt.END
        typeface = Typeface.create("sans-serif-medium", if (spec.bold) Typeface.BOLD else Typeface.NORMAL)
        val pH = dp(spec.padHDp)
        setPadding(pH, dp(7), pH, dp(7))
        background = GridCellDrawable(
            fillColor = spec.bgColor ?: tableBodyBg,
            borderColor = tableGridColor,
            density = density,
            drawTop = drawTop,
            drawLeft = drawLeft,
            drawRight = drawRight,
            drawBottom = drawBottom
        )
    }

    private fun buildSimpleTable(
        colWidthsDp: IntArray,
        headers: List<String>,
        rows: List<List<GridCellSpec>>,
        totalRow: List<GridCellSpec>? = null,
        minRowHeightDp: Int = 34,
        showScrollHint: Boolean = false
    ): View {
        val availPx = (dp(UiKit.contentWidthDp(act)) - dp(2)).coerceAtLeast(dp(280))
        val rawPx = IntArray(colWidthsDp.size) { dp(colWidthsDp[it]) }
        val sumRaw = rawPx.sum()
        // Если таблица помещается по ширине экрана — растягиваем первую (текстовую) колонку ровно до края
        val colPx = if (sumRaw < availPx && rawPx.isNotEmpty()) {
            rawPx.copyOf().apply { this[0] += (availPx - sumRaw) }
        } else {
            rawPx
        }
        val minH = dp(minRowHeightDp)
        val totalRows = 1 + rows.size + (if (totalRow != null) 1 else 0)
        val table = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }

        // Строка заголовка
        val hRow = UniformGridRow(act, colPx, dp(36))
        headers.forEachIndexed { c, title ->
            val isLastCol = c == headers.lastIndex
            hRow.addView(
                makeGridCell(
                    GridCellSpec(
                        text = title,
                        gravity = if (c == 0) Gravity.CENTER_VERTICAL or Gravity.START else Gravity.CENTER,
                        bold = true,
                        textColor = pal.text,
                        bgColor = tableHeaderBg,
                        sizeSp = 11.5f,
                        maxLines = 2,
                        padHDp = if (c == 0) 9 else 4
                    ),
                    drawTop = false,
                    drawLeft = false,
                    drawRight = !isLastCol,
                    drawBottom = totalRows > 1
                )
            )
        }
        table.addView(hRow)

        // Строки данных
        rows.forEachIndexed { rIdx, cells ->
            val isLastRow = (rIdx == rows.lastIndex) && (totalRow == null)
            val rowView = UniformGridRow(act, colPx, minH)
            cells.forEachIndexed { c, spec ->
                val isLastCol = c == cells.lastIndex
                rowView.addView(
                    makeGridCell(
                        spec.copy(bgColor = spec.bgColor ?: tableBodyBg),
                        drawTop = false,
                        drawLeft = false,
                        drawRight = !isLastCol,
                        drawBottom = !isLastRow
                    )
                )
            }
            table.addView(rowView)
        }

        // Строка Итого
        if (totalRow != null) {
            val tRow = UniformGridRow(act, colPx, dp(36))
            totalRow.forEachIndexed { c, spec ->
                val isLastCol = c == totalRow.lastIndex
                tRow.addView(
                    makeGridCell(
                        spec.copy(bold = true, bgColor = spec.bgColor ?: tableTotalBg),
                        drawTop = false,
                        drawLeft = false,
                        drawRight = !isLastCol,
                        drawBottom = false
                    )
                )
            }
            table.addView(tRow)
        }

        return wrapTableContainer(table, showScrollHint = showScrollHint || colPx.sum() > availPx + dp(4))
    }

    // =========================================================================
    // ОТЧЁТ 8: ИНФОРМАЦИОННОЕ ПИСЬМО ДЛЯ РОДИТЕЛЕЙ (1-В-1 СКРИНШОТ 2)
    // =========================================================================

    private fun buildParentLetterBody(snap: SgoSnapshot): View {
        val root = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = lpMatchWrap()
        }
        val summaries = snap.subjectSummaries()
        val ordered = orderedSubjects(snap, summaries)
        if (ordered.isEmpty()) {
            root.addView(buildEmptyCard("Нет предметов для формирования письма"), lpMatchWrap())
            return root
        }

        val allMarks = snap.allMarks()
        val marksBySubj = HashMap<String, MutableList<SgoMarkItem>>()
        for (m in allMarks) {
            val k = normSubj(m.subject)
            if (k.isNotEmpty()) marksBySubj.getOrPut(k) { ArrayList() }.add(m)
        }

        val weekMon = activeWeekStart(snap)
        val weekDates = (0 until 6).map { weekMon.plusDays(it.toLong()) }
        val weekIsos = weekDates.map { it.format(DateTimeFormatter.ISO_LOCAL_DATE) }
        val (weekCellMap, _) = buildMergedCellMap(snap, includeAttendance = true, cutoffDate = weekMon, maxDate = weekMon.plusDays(5))

        // Единый массив точных пиксельных ширин колонок:
        // [0] Предмет, [1..4] "5" "4" "3" "2", [5] Ср. балл, [6..11] 6 дней Пн..Сб
        val wSubj = dp(164)
        val wCnt = dp(36)
        val wAvg = dp(66)
        val wDay = dp(36)
        val colW = intArrayOf(wSubj, wCnt, wCnt, wCnt, wCnt, wAvg, wDay, wDay, wDay, wDay, wDay, wDay)
        val wMidGroup = colW[1] + colW[2] + colW[3] + colW[4] + colW[5]
        val wRightGroup = colW[6] + colW[7] + colW[8] + colW[9] + colW[10] + colW[11]

        val table = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }

        // --- Двухуровневая шапка 1-в-1 со Скриншотом 2 ---
        val topGroupRow = UniformGridRow(act, intArrayOf(wMidGroup, wRightGroup), dp(42))
        topGroupRow.addView(
            makeGridCell(
                GridCellSpec(
                    text = "Получено оценок\nс начала полугодия",
                    gravity = Gravity.CENTER,
                    bold = true,
                    bgColor = tableHeaderBg,
                    sizeSp = 11.5f,
                    maxLines = 2
                ),
                drawTop = false, drawLeft = false, drawRight = true, drawBottom = true
            )
        )
        topGroupRow.addView(
            makeGridCell(
                GridCellSpec(
                    text = "В том числе за период\n${fmtWeekRange(weekMon)}",
                    gravity = Gravity.CENTER,
                    bold = true,
                    bgColor = tableHeaderBg,
                    sizeSp = 11.5f,
                    maxLines = 2
                ),
                drawTop = false, drawLeft = false, drawRight = false, drawBottom = true
            )
        )

        val subWidths = colW.copyOfRange(1, colW.size)
        val subRow = UniformGridRow(act, subWidths, dp(30))
        val subLabels = listOf("\"5\"", "\"4\"", "\"3\"", "\"2\"", "Ср. балл") + weekDates.map { it.dayOfMonth.toString() }
        subLabels.forEachIndexed { idx, lbl ->
            subRow.addView(
                makeGridCell(
                    GridCellSpec(
                        text = lbl,
                        gravity = Gravity.CENTER,
                        bold = true,
                        bgColor = tableHeaderBg,
                        sizeSp = if (lbl == "Ср. балл") 11f else 11.5f,
                        maxLines = 1,
                        padHDp = 2
                    ),
                    drawTop = false, drawLeft = false, drawRight = idx < subLabels.lastIndex, drawBottom = true
                )
            )
        }

        val rightHeaderStack = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            addView(topGroupRow)
            addView(subRow)
        }
        val headerBlock = UniformGridRow(act, intArrayOf(wSubj, wMidGroup + wRightGroup), dp(72))
        headerBlock.addView(
            makeGridCell(
                GridCellSpec("Предмет", Gravity.CENTER, bold = true, bgColor = tableHeaderBg, sizeSp = 12f, maxLines = 1),
                drawTop = false, drawLeft = false, drawRight = true, drawBottom = true
            )
        )
        headerBlock.addView(rightHeaderStack)
        table.addView(headerBlock)

        // --- Строки предметов (авто-высота без обрезки!) ---
        var tot5 = 0; var tot4 = 0; var tot3 = 0; var tot2 = 0
        val weekAbsences = ArrayList<SgoMarkItem>()

        for ((displaySubj, summary) in ordered) {
            val subjMarks = marksBySubj[normSubj(displaySubj)].orEmpty()
            val c = countMarks(subjMarks)
            tot5 += c[0]; tot4 += c[1]; tot3 += c[2]; tot2 += c[3]
            val avg = if (summary != null) subjectNumericAvg(summary) else numericWeightedAvg(subjMarks)

            val row = UniformGridRow(act, colW, dp(34))
            row.addView(
                makeGridCell(
                    GridCellSpec(displaySubj, Gravity.CENTER_VERTICAL or Gravity.START, bold = false, bgColor = tableBodyBg, sizeSp = 12f, maxLines = 3, padHDp = 8),
                    drawTop = false, drawLeft = false, drawRight = true, drawBottom = true
                )
            )
            for (ci in 0 until 4) {
                row.addView(
                    makeGridCell(
                        GridCellSpec(if (c[ci] > 0) c[ci].toString() else "", Gravity.CENTER, bgColor = tableBodyBg, sizeSp = 12f, maxLines = 1, padHDp = 2),
                        drawTop = false, drawLeft = false, drawRight = true, drawBottom = true
                    )
                )
            }
            row.addView(
                makeGridCell(
                    GridCellSpec(fmtRuAvg(avg), Gravity.CENTER, bold = false, textColor = pal.text, bgColor = tableBodyBg, sizeSp = 12f, maxLines = 1, padHDp = 3),
                    drawTop = false, drawLeft = false, drawRight = true, drawBottom = true
                )
            )
            val sk = NetSchoolApi.normSubjectKey(displaySubj)
            weekIsos.forEachIndexed { dIdx, dayIso ->
                val dayToks = weekCellMap["$sk|$dayIso"].orEmpty()
                for (tok in dayToks) {
                    val up = tok.uppercase(Locale.getDefault())
                    if (up in absenceCodes) {
                        weekAbsences.add(
                            SgoMarkItem(
                                id = 0L, subject = displaySubj, dateIso = dayIso, markText = up,
                                numericMark = null, weight = 0, typeName = "Посещаемость", typeAbbr = up,
                                title = decodeAttendance(up), comment = "", isDuty = false
                            )
                        )
                    }
                }
                val cellTxt = dayToks.joinToString(" ")
                val firstTok = dayToks.firstOrNull().orEmpty()
                val cellCol = when {
                    dayToks.isEmpty() -> pal.dim
                    firstTok.uppercase(Locale.getDefault()) in absenceCodes -> attendanceColor(firstTok)
                    firstTok == "•" -> gradeTextColor(Color.parseColor("#EF4444"))
                    else -> pal.text
                }
                row.addView(
                    makeGridCell(
                        GridCellSpec(cellTxt, Gravity.CENTER, bold = firstTok.uppercase(Locale.getDefault()) in absenceCodes, textColor = cellCol, bgColor = tableBodyBg, sizeSp = if (cellTxt.length >= 4) 10.5f else 12f, maxLines = 2, padHDp = 2),
                        drawTop = false, drawLeft = false, drawRight = dIdx < weekIsos.lastIndex, drawBottom = true
                    )
                )
            }
            table.addView(row)
        }

        // --- Нижняя строка «Итого» (1-в-1 со Скриншотом 2) ---
        val overallGpa = overallNumericGpa(snap)
        val totalColW = intArrayOf(wSubj, wCnt, wCnt, wCnt, wCnt, wAvg, wRightGroup)
        val totalRow = UniformGridRow(act, totalColW, dp(36))
        totalRow.addView(
            makeGridCell(GridCellSpec("Итого", Gravity.CENTER, bold = true, bgColor = tableTotalBg, sizeSp = 12f), false, false, true, false)
        )
        listOf(tot5, tot4, tot3, tot2).forEach { v ->
            totalRow.addView(
                makeGridCell(GridCellSpec(if (v > 0) v.toString() else "", Gravity.CENTER, bold = true, bgColor = tableTotalBg, sizeSp = 12f), false, false, true, false)
            )
        }
        totalRow.addView(
            makeGridCell(GridCellSpec(fmtRuAvg(overallGpa), Gravity.CENTER, bold = true, bgColor = tableTotalBg, sizeSp = 12f), false, false, true, false)
        )
        totalRow.addView(
            makeGridCell(GridCellSpec("", Gravity.CENTER, bgColor = tableTotalBg), false, false, false, false)
        )
        table.addView(totalRow)

        root.addView(wrapTableContainer(table, showScrollHint = true), lpMatchWrap(bottom = dp(10)))

        if (weekAbsences.isNotEmpty()) {
            root.addView(groupHeading("Пропуски за неделю (${weekAbsences.size})"), lpMatchWrap(bottom = dp(6)))
            val absRows = weekAbsences.map { a ->
                val code = a.markText.uppercase(Locale.getDefault())
                listOf(
                    GridCellSpec(fmtDotShortDate(a.dateIso), Gravity.CENTER, sizeSp = 11.5f),
                    GridCellSpec(a.subject, Gravity.CENTER_VERTICAL or Gravity.START, sizeSp = 12f, padHDp = 8),
                    GridCellSpec(code, Gravity.CENTER, bold = true, textColor = attendanceColor(code)),
                    GridCellSpec(decodeAttendance(code), Gravity.CENTER_VERTICAL or Gravity.START, sizeSp = 11f, textColor = pal.muted, padHDp = 6)
                )
            }
            root.addView(buildSimpleTable(intArrayOf(68, 128, 44, 130), listOf("Дата", "Предмет", "Код", "Причина"), absRows, showScrollHint = true), lpMatchWrap())
        }
        return root
    }

    // =========================================================================
    // ОТЧЁТ 1: ИТОГОВЫЕ ОТМЕТКИ (РОВНАЯ ТАБЛИЦА 1-В-1)
    // =========================================================================

    private fun buildFinalMarksBody(snap: SgoSnapshot): View {
        val summaries = snap.subjectSummaries()
        val ordered = orderedSubjects(snap, summaries)
        if (ordered.isEmpty()) return buildEmptyCard("Данных по предметам пока нет")

        var totalNum = 0
        val rows = ordered.map { (name, s) ->
            val avg = s?.let { subjectNumericAvg(it) }
            val cnt = s?.numericCount ?: 0
            totalNum += cnt
            val term = s?.termMark?.trim().orEmpty()
            val proj = avg?.roundToInt()?.coerceIn(2, 5)?.toString() ?: ""
            listOf(
                GridCellSpec(name, Gravity.CENTER_VERTICAL or Gravity.START, padHDp = 9),
                GridCellSpec(if (cnt > 0) cnt.toString() else "", Gravity.CENTER),
                GridCellSpec(fmtRuAvg(avg), Gravity.CENTER, bold = avg != null, textColor = if (avg != null) gradeTextColor(gradeColor(avg)) else pal.dim),
                GridCellSpec(term.ifBlank { if (proj.isNotEmpty()) "~$proj" else "" }, Gravity.CENTER, bold = term.isNotBlank())
            )
        }
        val overallGpa = overallNumericGpa(snap)
        val total = listOf(
            GridCellSpec("Итого", Gravity.CENTER),
            GridCellSpec(if (totalNum > 0) totalNum.toString() else "", Gravity.CENTER),
            GridCellSpec(fmtRuAvg(overallGpa), Gravity.CENTER),
            GridCellSpec(overallGpa?.roundToInt()?.coerceIn(2, 5)?.toString() ?: "", Gravity.CENTER)
        )
        return buildSimpleTable(
            colWidthsDp = intArrayOf(158, 44, 66, 56),
            headers = listOf("Предмет", "Оц.", "Ср. балл", "Итог"),
            rows = rows,
            totalRow = total
        )
    }

    // =========================================================================
    // ОТЧЁТ 2: СРЕДНИЙ БАЛЛ (РОВНАЯ ТАБЛИЦА 1-В-1)
    // =========================================================================

    private fun buildAvgScoreBody(snap: SgoSnapshot): View {
        val summaries = snap.subjectSummaries()
        val ordered = orderedSubjects(snap, summaries)
        if (ordered.isEmpty()) return buildEmptyCard("Оценок пока нет")

        val allFiltered = filterMarksByPeriod(snap.allMarks())
        val marksBySubj = allFiltered.groupBy { normSubj(it.subject) }
        val showClassCol = periodFilter == PeriodFilter.ALL &&
            (snap.classOverallGpa != null || snap.classSubjectGpas.isNotEmpty())
        var t5 = 0; var t4 = 0; var t3 = 0; var t2 = 0
        val rows = ordered.map { (name, s) ->
            val ms = marksBySubj[normSubj(name)].orEmpty()
            val c = countMarks(ms)
            t5 += c[0]; t4 += c[1]; t3 += c[2]; t2 += c[3]
            val avg = if (periodFilter == PeriodFilter.ALL && s != null) subjectNumericAvg(s) else numericWeightedAvg(ms)
            val base = mutableListOf(
                GridCellSpec(name, Gravity.CENTER_VERTICAL or Gravity.START, padHDp = 9),
                GridCellSpec(if (c[0] > 0) c[0].toString() else ""),
                GridCellSpec(if (c[1] > 0) c[1].toString() else ""),
                GridCellSpec(if (c[2] > 0) c[2].toString() else ""),
                GridCellSpec(if (c[3] > 0) c[3].toString() else ""),
                GridCellSpec(fmtRuAvg(avg), Gravity.CENTER, bold = avg != null, textColor = if (avg != null) gradeTextColor(gradeColor(avg)) else pal.dim)
            )
            if (showClassCol) {
                val clsAvg = snap.classAvgForSubject(name)
                base.add(GridCellSpec(fmtRuAvg(clsAvg), Gravity.CENTER, bold = false, textColor = if (clsAvg != null) pal.text2 else pal.dim))
            }
            base
        }
        val overallGpa = if (periodFilter == PeriodFilter.ALL) overallNumericGpa(snap) else numericWeightedAvg(allFiltered)
        val total = mutableListOf(
            GridCellSpec("Итого", Gravity.CENTER),
            GridCellSpec(if (t5 > 0) t5.toString() else ""),
            GridCellSpec(if (t4 > 0) t4.toString() else ""),
            GridCellSpec(if (t3 > 0) t3.toString() else ""),
            GridCellSpec(if (t2 > 0) t2.toString() else ""),
            GridCellSpec(fmtRuAvg(overallGpa))
        )
        if (showClassCol) {
            val classOverall = snap.classOverallGpa ?: snap.classSubjectGpas.values.takeIf { it.isNotEmpty() }?.average()?.let { (it * 100.0).roundToInt() / 100.0 }
            total.add(GridCellSpec(fmtRuAvg(classOverall)))
        }
        val tbl = if (showClassCol) {
            buildSimpleTable(
                colWidthsDp = intArrayOf(116, 26, 26, 26, 26, 48, 52),
                headers = listOf("Предмет", "\"5\"", "\"4\"", "\"3\"", "\"2\"", "Ты", "Группа"),
                rows = rows,
                totalRow = total
            )
        } else {
            buildSimpleTable(
                colWidthsDp = intArrayOf(148, 34, 34, 34, 34, 64),
                headers = listOf("Предмет", "\"5\"", "\"4\"", "\"3\"", "\"2\"", "Ср. балл"),
                rows = rows,
                totalRow = total
            )
        }
        if (!showClassCol) return tbl
        return LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            addView(tbl, lpMatchWrap())
            addView(TextView(act).apply {
                text = "«Группа» — официальный средний балл всех обучающихся группы по отчёту Сетевого города (poo.susu.ru)."
                textSize = 11f
                setTextColor(pal.muted)
                setPadding(dp(4), dp(6), dp(4), 0)
            }, lpMatchWrap())
        }
    }

    // =========================================================================
    // ОТЧЁТ 3: ДИНАМИКА СРЕДНЕГО БАЛЛА (ГРАФИК + РОВНАЯ ТАБЛИЦА)
    // =========================================================================

    private fun buildAvgDynamicsBody(snap: SgoSnapshot): View {
        val root = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; layoutParams = lpMatchWrap() }
        val points = computeWeeklyDynamics(snap)
        if (points.isEmpty()) {
            root.addView(buildEmptyCard("Недостаточно оценок для построения динамики"), lpMatchWrap())
            return root
        }

        val chartCard = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = pal.cardBg(16f, density)
            setPadding(dp(12), dp(12), dp(12), dp(10))
        }
        chartCard.addView(TextView(act).apply {
            text = "Динамика среднего балла по неделям"
            textSize = 12.5f
            setTextColor(pal.text2)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }, lpMatchWrap(bottom = dp(8)))
        chartCard.addView(DynamicsChartView(act, points.takeLast(12), pal), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(180)))
        root.addView(chartCard, lpMatchWrap(bottom = dp(10)))

        val rows = points.asReversed().map { p ->
            val d = p.delta
            val dTxt = when {
                d == null -> "—"
                d > 0.005 -> "+${fmtRuAvg(d)}"
                d < -0.005 -> fmtRuAvg(d)
                else -> "0"
            }
            val dCol = when {
                d == null -> pal.muted
                d > 0.005 -> gradeTextColor(Color.parseColor("#22C55E"))
                d < -0.005 -> gradeTextColor(Color.parseColor("#EF4444"))
                else -> pal.muted
            }
            listOf(
                GridCellSpec(fmtWeekShort(p.weekStart), Gravity.CENTER_VERTICAL or Gravity.START, padHDp = 8),
                GridCellSpec(p.markCount.toString()),
                GridCellSpec(fmtRuAvg(p.weekAvg), textColor = gradeTextColor(gradeColor(p.weekAvg)), bold = true),
                GridCellSpec(fmtRuAvg(p.cumulativeAvg), bold = true),
                GridCellSpec(dTxt, textColor = dCol, bold = d != null)
            )
        }
        root.addView(
            buildSimpleTable(
                colWidthsDp = intArrayOf(108, 42, 60, 62, 54),
                headers = listOf("Неделя", "Оц.", "За нед.", "Накоп.", "Δ"),
                rows = rows
            ),
            lpMatchWrap()
        )
        return root
    }

    // =========================================================================
    // ОТЧЁТ 4: ОТЧЕТ ОБ УСПЕВАЕМОСТИ УЧЕНИКА (КАЛЕНДАРНАЯ ТАБЛИЦА ПО ДАТАМ 1-В-1)
    // =========================================================================

    private fun buildStudentPerfBody(snap: SgoSnapshot): View {
        val root = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; layoutParams = lpMatchWrap() }
        val filteredAll = filterMarksByPeriod(snap.allMarks())
        val filtered = filteredAll.filter { it.numericMark != null }
        val cutoffDate = periodFilter.daysBack?.let { back ->
            val latest = snap.allMarks().mapNotNull { parseIsoSafe(it.dateIso) }.maxOrNull() ?: LocalDate.now()
            val anchor = if (latest.isAfter(LocalDate.now())) latest else LocalDate.now()
            anchor.minusDays(back - 1)
        }
        val (cellMap, datesIso) = buildMergedCellMap(snap, includeAttendance = false, cutoffDate = cutoffDate)
        val summaries = snap.subjectSummaries()
        val ordered = orderedSubjects(snap, summaries)

        if (filtered.isEmpty() && datesIso.isEmpty()) {
            root.addView(buildEmptyCard("За выбранный период оценок нет"), lpMatchWrap())
            return root
        }

        if (datesIso.isNotEmpty()) {
            root.addView(
                buildDateMatrixTable(
                    snap = snap,
                    ordered = ordered,
                    cellMap = cellMap,
                    datesIso = datesIso,
                    includeAttendance = false,
                    filteredMarks = filtered
                ),
                lpMatchWrap(bottom = dp(12))
            )
        }

        if (filtered.isNotEmpty()) {
            root.addView(groupHeading("Подробно по работам (${filtered.size})"), lpMatchWrap(bottom = dp(8)))
            val detailRows = filtered.sortedByDescending { it.dateIso }.take(80).map { m ->
                val work = m.title.ifBlank { m.typeName.ifBlank { "Работа" } }
                listOf(
                    GridCellSpec(fmtDotShortDate(m.dateIso), Gravity.CENTER, sizeSp = 11f),
                    GridCellSpec(m.subject, Gravity.CENTER_VERTICAL or Gravity.START, sizeSp = 11.5f, padHDp = 7),
                    GridCellSpec(work, Gravity.CENTER_VERTICAL or Gravity.START, sizeSp = 11f, maxLines = 3, padHDp = 7),
                    GridCellSpec(if (m.weight > 0) m.weight.toString() else "10", Gravity.CENTER, sizeSp = 11f),
                    GridCellSpec(m.markText, Gravity.CENTER, bold = true, textColor = gradeTextColor(gradeColor(m.numericMark?.toDouble())))
                )
            }
            root.addView(
                buildSimpleTable(
                    colWidthsDp = intArrayOf(68, 126, 150, 42, 42),
                    headers = listOf("Дата", "Предмет", "Задание", "Вес", "Оц."),
                    rows = detailRows,
                    showScrollHint = true
                ),
                lpMatchWrap()
            )
        }
        return root
    }

    // =========================================================================
    // ОТЧЁТ 5: ОТЧЕТ ОБ УСПЕВАЕМОСТИ И ПОСЕЩАЕМОСТИ УЧЕНИКА (1-В-1 STUDENTTOTAL + ОТ/ОП/УП/НП/Б)
    // =========================================================================

    private fun buildStudentPerfAttendBody(snap: SgoSnapshot): View {
        val root = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; layoutParams = lpMatchWrap() }
        val filteredAll = filterMarksByPeriod(snap.allMarks())
        val numeric = filteredAll.filter { it.numericMark != null }
        val absences = filteredAll.filter { it.markText.uppercase(Locale.getDefault()) in absenceCodes }
        val summaries = snap.subjectSummaries()
        val ordered = orderedSubjects(snap, summaries)
        val absBySubj = absences.groupBy { NetSchoolApi.normSubjectKey(it.subject) }

        val cutoffDate = periodFilter.daysBack?.let { back ->
            val latest = snap.allMarks().mapNotNull { parseIsoSafe(it.dateIso) }.maxOrNull() ?: LocalDate.now()
            val anchor = if (latest.isAfter(LocalDate.now())) latest else LocalDate.now()
            anchor.minusDays(back - 1)
        }
        val (cellMap, datesIso) = buildMergedCellMap(snap, includeAttendance = true, cutoffDate = cutoffDate)

        if (ordered.isEmpty()) {
            root.addView(buildEmptyCard("Нет данных для формирования отчёта"), lpMatchWrap())
            return root
        }

        // Главная таблица 1-в-1 с СГО: Предмет × Даты по месяцам (оценки + ОТ/ОП/УП/НП/Б) | Ср. балл | ОТ | ОП | УП | НП | Б | Итог
        root.addView(
            buildDateMatrixTable(
                snap = snap,
                ordered = ordered,
                cellMap = cellMap,
                datesIso = datesIso,
                includeAttendance = true,
                filteredMarks = numeric,
                absBySubj = absBySubj
            ),
            lpMatchWrap(bottom = dp(8))
        )

        // Компактная расшифровка кодов посещаемости СГО
        val legendCard = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = pal.cardBg(14f, density)
            setPadding(dp(12), dp(9), dp(12), dp(9))
        }
        val cOt = absences.count { it.markText.uppercase(Locale.getDefault()) in setOf("ОТ", "О") }
        val cOp = absences.count { it.markText.uppercase(Locale.getDefault()) == "ОП" }
        val cUp = absences.count { it.markText.uppercase(Locale.getDefault()) in setOf("УП", "У") }
        val cNp = absences.count { it.markText.uppercase(Locale.getDefault()) in setOf("НП", "Н") }
        val cB = absences.count { it.markText.uppercase(Locale.getDefault()) == "Б" }
        legendCard.addView(TextView(act).apply {
            text = "ОТ — отсутствовал ($cOt) · ОП — опоздание ($cOp) · УП — уваж. ($cUp) · НП — неуваж. ($cNp) · Б — болезнь ($cB)"
            textSize = 11.5f
            setTextColor(pal.text2)
            setLineSpacing(dp(2).toFloat(), 1f)
        })
        if (snap.officialCells.isEmpty() && !snap.isDemo) {
            legendCard.addView(TextView(act).apply {
                text = "Обновите Сетевой город, чтобы подгрузить полный табель посещаемости (ОТ/ОП/УП/НП) с poo.susu.ru."
                textSize = 11f
                setTextColor(pal.muted)
                setPadding(0, dp(4), 0, 0)
            })
        }
        root.addView(legendCard, lpMatchWrap(bottom = dp(12)))

        root.addView(groupHeading("Журнал пропусков и опозданий (${absences.size})"), lpMatchWrap(bottom = dp(8)))
        if (absences.isEmpty()) {
            root.addView(buildEmptyCard("Пропусков и опозданий за период «${periodFilter.label}» нет"), lpMatchWrap())
        } else {
            val absRows = absences.sortedByDescending { it.dateIso }.map { a ->
                val code = a.markText.uppercase(Locale.getDefault())
                listOf(
                    GridCellSpec(fmtDotShortDate(a.dateIso), Gravity.CENTER, sizeSp = 11.5f),
                    GridCellSpec(a.subject, Gravity.CENTER_VERTICAL or Gravity.START, sizeSp = 12f, padHDp = 8),
                    GridCellSpec(code, Gravity.CENTER, bold = true, textColor = attendanceColor(code)),
                    GridCellSpec(decodeAttendance(code), Gravity.CENTER_VERTICAL or Gravity.START, sizeSp = 11f, textColor = pal.muted, padHDp = 7)
                )
            }
            root.addView(
                buildSimpleTable(
                    colWidthsDp = intArrayOf(70, 130, 44, 136),
                    headers = listOf("Дата", "Предмет", "Код", "Причина"),
                    rows = absRows,
                    showScrollHint = true
                ),
                lpMatchWrap()
            )
        }
        return root
    }

    // =========================================================================
    // ОТЧЁТ 6: ИТОГИ УСПЕВАЕМОСТИ И КАЧЕСТВА ЗНАНИЙ (РОВНЫЕ ТАБЛИЦЫ 1-В-1)
    // =========================================================================

    private fun buildQualitySummaryBody(snap: SgoSnapshot): View {
        val root = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; layoutParams = lpMatchWrap() }
        val allMarks = snap.allMarks()
        val c = countMarks(allMarks)
        val total = c.sum()
        if (total == 0) {
            root.addView(buildEmptyCard("Недостаточно числовых оценок для расчёта показателей"), lpMatchWrap())
            return root
        }
        val passPct = ((c[0] + c[1] + c[2]) * 100.0 / total).roundToInt()
        val qualityPct = ((c[0] + c[1]) * 100.0 / total).roundToInt()
        val souPct = ((c[0] * 100.0 + c[1] * 64.0 + c[2] * 36.0 + c[3] * 16.0) / total).roundToInt()
        val gpa = overallNumericGpa(snap)

        val metricRows = listOf(
            listOf(GridCellSpec("Общий средний балл", Gravity.CENTER_VERTICAL or Gravity.START, padHDp = 9), GridCellSpec(fmtRuAvg(gpa), bold = true)),
            listOf(GridCellSpec("Успеваемость (оценки 3, 4, 5)", Gravity.CENTER_VERTICAL or Gravity.START, padHDp = 9), GridCellSpec("$passPct%", bold = true)),
            listOf(GridCellSpec("Качество знаний (оценки 4 и 5)", Gravity.CENTER_VERTICAL or Gravity.START, padHDp = 9), GridCellSpec("$qualityPct%", bold = true)),
            listOf(GridCellSpec("СОУ (степень обученности)", Gravity.CENTER_VERTICAL or Gravity.START, padHDp = 9), GridCellSpec("$souPct%", bold = true)),
            listOf(GridCellSpec("Всего оценок (5 / 4 / 3 / 2)", Gravity.CENTER_VERTICAL or Gravity.START, padHDp = 9), GridCellSpec("$total (${c[0]} / ${c[1]} / ${c[2]} / ${c[3]})"))
        )
        root.addView(
            buildSimpleTable(intArrayOf(210, 118), listOf("Показатель", "Значение"), metricRows),
            lpMatchWrap(bottom = dp(12))
        )

        root.addView(groupHeading("По предметам"), lpMatchWrap(bottom = dp(8)))
        root.addView(buildAvgScoreBody(snap), lpMatchWrap())
        return root
    }

    // =========================================================================
    // ОТЧЁТ 7: ОТЧЕТ О ДОСТУПЕ К КЛАССНОМУ ЖУРНАЛУ
    // =========================================================================

    private fun buildJournalAccessBody(snap: SgoSnapshot): View {
        val root = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; layoutParams = lpMatchWrap() }
        val numericCount = snap.allMarks().count { it.numericMark != null }
        val totalAssigns = snap.days.sumOf { d -> d.lessons.sumOf { it.assignments.size } }
        val dates = snap.days.mapNotNull { parseIsoSafe(it.dateIso) }.sorted()
        val rangeStr = if (dates.isNotEmpty()) "${fmtDotShortDate(dates.first())} – ${fmtDotShortDate(dates.last())}" else "—"
        val syncStr = if (snap.updatedAt > 0L) {
            SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()).format(Date(snap.updatedAt))
        } else "—"

        val pairs = listOf(
            "Портал" to "poo.susu.ru",
            "Учебное заведение" to snap.schoolName.ifBlank { "—" },
            "Обучающийся" to snap.studentName.ifBlank { "—" },
            "Группа / класс" to snap.className.ifBlank { "—" },
            "Учебный период" to snap.termName.ifBlank { "—" },
            "Последний доступ" to syncStr,
            "Диапазон журнала" to "$rangeStr (${snap.days.size} дн.)",
            "Оценок / заданий" to "$numericCount оц. / $totalAssigns зад.",
            "Официальные итоги" to if (snap.officialSubjects.isNotEmpty()) "${snap.officialSubjects.size} предм." else "Расчёт по дневнику"
        )
        val rows = pairs.map { (k, v) ->
            listOf(
                GridCellSpec(k, Gravity.CENTER_VERTICAL or Gravity.START, textColor = pal.muted, padHDp = 9),
                GridCellSpec(v, Gravity.CENTER_VERTICAL or Gravity.END, bold = true, padHDp = 9)
            )
        }
        root.addView(buildSimpleTable(intArrayOf(148, 180), listOf("Параметр", "Значение"), rows), lpMatchWrap(bottom = dp(12)))

        val openBtn = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = pal.ripple(pal.primaryBtnBg(14f, density))
            setPadding(dp(16), dp(12), dp(16), dp(12))
            isClickable = true
            isFocusable = true
        }
        openBtn.addView(TextView(act).apply {
            text = "Открыть отчёты на poo.susu.ru"
            textSize = 13f
            setTextColor(pal.primaryFg)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            includeFontPadding = false
        })
        attachPressScale(openBtn)
        openBtn.setOnClickListener { haptic(it); openPortalInBrowser() }
        root.addView(openBtn, lpMatchWrap())
        return root
    }

    private fun buildEmptyCard(msg: String): View = LinearLayout(act).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        background = pal.cardBg(16f, density)
        setPadding(dp(18), dp(22), dp(18), dp(22))
        addView(TextView(act).apply {
            text = msg
            textSize = 13f
            setTextColor(pal.muted)
            gravity = Gravity.CENTER
        })
    }

    // =========================================================================
    // ЭКСПОРТ ОТЧЁТА В ЧИСТЫЙ ТЕКСТ
    // =========================================================================

    private fun buildExportText(kind: ReportKind, snap: SgoSnapshot): String {
        val sb = StringBuilder()
        sb.append(kind.title).append('\n')
        val hdr = listOf(snap.studentName, snap.className, snap.termName, snap.schoolName)
            .filter { it.isNotBlank() }.joinToString(" · ")
        if (hdr.isNotBlank()) sb.append(hdr).append('\n')
        if (kind.usesWeek) sb.append("Период: ").append(fmtWeekRange(activeWeekStart(snap))).append('\n')
        if (kind.usesPeriod) sb.append("Период: ").append(periodFilter.label).append('\n')
        sb.append("—".repeat(30)).append('\n')

        when (kind) {
            ReportKind.PARENT_LETTER -> {
                val summaries = snap.subjectSummaries()
                val ordered = orderedSubjects(snap, summaries)
                val marksBySubj = snap.allMarks().groupBy { normSubj(it.subject) }
                val weekMon = activeWeekStart(snap)
                val weekIsos = (0 until 6).map { weekMon.plusDays(it.toLong()).format(DateTimeFormatter.ISO_LOCAL_DATE) }.toSet()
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
                    if (c.sum() == 0 && avg == null) sb.append("—")
                    else sb.append("5×${c[0]} 4×${c[1]} 3×${c[2]} 2×${c[3]} | ср. ${fmtRuAvg(avg).ifBlank { "—" }}")
                    if (weekStr.isNotBlank()) sb.append(" | неделя: ").append(weekStr)
                    sb.append('\n')
                }
                sb.append("—".repeat(30)).append('\n')
                sb.append("Итого: 5×$t5 4×$t4 3×$t3 2×$t2 | Ср. балл: ${fmtRuAvg(overallNumericGpa(snap)).ifBlank { "—" }}")
            }
            ReportKind.AVG_SCORE -> {
                val summaries = snap.subjectSummaries()
                val ordered = orderedSubjects(snap, summaries)
                val allFiltered = filterMarksByPeriod(snap.allMarks())
                val marksBySubj = allFiltered.groupBy { normSubj(it.subject) }
                val showCls = periodFilter == PeriodFilter.ALL &&
                    (snap.classOverallGpa != null || snap.classSubjectGpas.isNotEmpty())
                var t5 = 0; var t4 = 0; var t3 = 0; var t2 = 0
                for ((name, s) in ordered) {
                    val ms = marksBySubj[normSubj(name)].orEmpty()
                    val c = countMarks(ms)
                    t5 += c[0]; t4 += c[1]; t3 += c[2]; t2 += c[3]
                    val avg = if (periodFilter == PeriodFilter.ALL && s != null) subjectNumericAvg(s) else numericWeightedAvg(ms)
                    val clsAvg = if (showCls) snap.classAvgForSubject(name) else null
                    val clsPart = if (clsAvg != null) " (группа ${fmtRuAvg(clsAvg)})" else ""
                    sb.append("$name: 5×${c[0]} 4×${c[1]} 3×${c[2]} 2×${c[3]} | ср. ${fmtRuAvg(avg).ifBlank { "—" }}$clsPart\n")
                }
                val overallGpa = if (periodFilter == PeriodFilter.ALL) overallNumericGpa(snap) else numericWeightedAvg(allFiltered)
                val clsOv = if (showCls) (snap.classOverallGpa ?: snap.classSubjectGpas.values.takeIf { it.isNotEmpty() }?.average()?.let { (it * 100.0).roundToInt() / 100.0 }) else null
                val clsOvPart = if (clsOv != null) " (группа ${fmtRuAvg(clsOv)})" else ""
                sb.append("—".repeat(30)).append('\n')
                sb.append("Итого: 5×$t5 4×$t4 3×$t3 2×$t2 | Ср. балл: ${fmtRuAvg(overallGpa).ifBlank { "—" }}$clsOvPart")
            }
            ReportKind.STUDENT_PERF, ReportKind.STUDENT_PERF_ATTEND -> {
                val includeAtt = kind == ReportKind.STUDENT_PERF_ATTEND
                val filteredAll = filterMarksByPeriod(snap.allMarks())
                val numeric = filteredAll.filter { it.numericMark != null }
                val absences = filteredAll.filter { it.markText.uppercase(Locale.getDefault()) in absenceCodes }
                val cutoffDate = periodFilter.daysBack?.let { back ->
                    val latest = snap.allMarks().mapNotNull { parseIsoSafe(it.dateIso) }.maxOrNull() ?: LocalDate.now()
                    val anchor = if (latest.isAfter(LocalDate.now())) latest else LocalDate.now()
                    anchor.minusDays(back - 1)
                }
                val (cellMap, datesIso) = buildMergedCellMap(snap, includeAttendance = includeAtt, cutoffDate = cutoffDate)
                val summaries = snap.subjectSummaries()
                val numBySubj = numeric.groupBy { normSubj(it.subject) }
                for ((name, s) in orderedSubjects(snap, summaries)) {
                    val sk = NetSchoolApi.normSubjectKey(name)
                    val ms = numBySubj[normSubj(name)].orEmpty()
                    val avg = if (periodFilter == PeriodFilter.ALL && s != null) subjectNumericAvg(s) else numericWeightedAvg(ms)
                    val byDates = datesIso.mapNotNull { iso ->
                        val toks = cellMap["$sk|$iso"]
                        if (toks.isNullOrEmpty()) null else "${fmtDotShortDate(iso)}: ${toks.joinToString(" ")}"
                    }.joinToString(", ")
                    if (byDates.isNotBlank() || avg != null) {
                        sb.append("$name (ср. ${fmtRuAvg(avg).ifBlank { "—" }})")
                        if (byDates.isNotBlank()) sb.append(" — ").append(byDates)
                        sb.append('\n')
                    }
                }
                val overallGpa = if (periodFilter == PeriodFilter.ALL) overallNumericGpa(snap) else numericWeightedAvg(numeric)
                sb.append("—".repeat(30)).append('\n')
                sb.append("Итого ср. балл: ${fmtRuAvg(overallGpa).ifBlank { "—" }}")
                if (includeAtt) {
                    val cOt = absences.count { it.markText.uppercase(Locale.getDefault()) in setOf("ОТ", "О") }
                    val cOp = absences.count { it.markText.uppercase(Locale.getDefault()) == "ОП" }
                    val cUp = absences.count { it.markText.uppercase(Locale.getDefault()) in setOf("УП", "У") }
                    val cNp = absences.count { it.markText.uppercase(Locale.getDefault()) in setOf("НП", "Н") }
                    val cB = absences.count { it.markText.uppercase(Locale.getDefault()) == "Б" }
                    sb.append(" | Посещаемость: ОТ-$cOt ОП-$cOp УП-$cUp НП-$cNp Б-$cB")
                }
            }
            else -> {
                val summaries = snap.subjectSummaries()
                for ((name, s) in orderedSubjects(snap, summaries)) {
                    val avg = s?.let { subjectNumericAvg(it) }
                    val c = countMarks(s?.marks.orEmpty())
                    sb.append("$name: 5×${c[0]} 4×${c[1]} 3×${c[2]} 2×${c[3]} | ср. ${fmtRuAvg(avg).ifBlank { "—" }}\n")
                }
                sb.append("Итого ср. балл: ${fmtRuAvg(overallNumericGpa(snap)).ifBlank { "—" }}")
            }
        }
        return sb.toString().trimEnd()
    }

    // =========================================================================
    // КАСТОМНЫЕ VIEW: UniformGridRow (0px ДРЕЙФ) + LockableHorizontalScrollView
    // =========================================================================

    private class UniformGridRow(
        ctx: Context,
        private val colWidths: IntArray,
        private val minHeightPx: Int
    ) : ViewGroup(ctx) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val count = childCount.coerceAtMost(colWidths.size)
            var maxH = minHeightPx
            for (i in 0 until count) {
                val child = getChildAt(i)
                val wSpec = MeasureSpec.makeMeasureSpec(colWidths[i], MeasureSpec.EXACTLY)
                val hSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
                child.measure(wSpec, hSpec)
                if (child.measuredHeight > maxH) maxH = child.measuredHeight
            }
            val exactH = MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.EXACTLY)
            for (i in 0 until count) {
                val child = getChildAt(i)
                val wSpec = MeasureSpec.makeMeasureSpec(colWidths[i], MeasureSpec.EXACTLY)
                child.measure(wSpec, exactH)
            }
            setMeasuredDimension(colWidths.sum(), maxH)
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            val count = childCount.coerceAtMost(colWidths.size)
            val h = b - t
            var x = 0
            for (i in 0 until count) {
                val w = colWidths[i]
                getChildAt(i).layout(x, 0, x + w, h)
                x += w
            }
        }
    }

    private class LockableHorizontalScrollView(ctx: Context) : HorizontalScrollView(ctx) {
        private var startX = 0f
        private var startY = 0f
        private val slop = ViewConfiguration.get(ctx).scaledTouchSlop

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = ev.x
                    startY = ev.y
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = abs(ev.x - startX)
                    val dy = abs(ev.y - startY)
                    if (dy > slop && dy > dx * 1.15f) {
                        parent?.requestDisallowInterceptTouchEvent(false)
                    } else if (dx > slop) {
                        parent?.requestDisallowInterceptTouchEvent(true)
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    parent?.requestDisallowInterceptTouchEvent(false)
                }
            }
            return super.onInterceptTouchEvent(ev)
        }

        override fun onTouchEvent(ev: MotionEvent): Boolean {
            when (ev.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    val dx = abs(ev.x - startX)
                    val dy = abs(ev.y - startY)
                    if (dx > slop && dx >= dy) parent?.requestDisallowInterceptTouchEvent(true)
                    else if (dy > slop && dy > dx * 1.3f) parent?.requestDisallowInterceptTouchEvent(false)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    parent?.requestDisallowInterceptTouchEvent(false)
                }
            }
            return super.onTouchEvent(ev)
        }
    }

    private class GridCellDrawable(
        private val fillColor: Int,
        private val borderColor: Int,
        density: Float,
        private val drawTop: Boolean,
        private val drawLeft: Boolean,
        private val drawRight: Boolean,
        private val drawBottom: Boolean
    ) : Drawable() {
        private val strokePx = (0.9f * density).coerceAtLeast(1f)
        private val fillPaint = Paint().apply { style = Paint.Style.FILL; color = fillColor }
        private val linePaint = Paint().apply { style = Paint.Style.STROKE; strokeWidth = strokePx; color = borderColor }

        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.width() <= 0 || b.height() <= 0) return
            canvas.drawRect(b, fillPaint)
            val half = strokePx * 0.5f
            val l = b.left.toFloat(); val t = b.top.toFloat()
            val r = b.right.toFloat(); val bm = b.bottom.toFloat()
            if (drawTop) canvas.drawLine(l, t + half, r, t + half, linePaint)
            if (drawLeft) canvas.drawLine(l + half, t, l + half, bm, linePaint)
            if (drawRight) canvas.drawLine(r - half, t, r - half, bm, linePaint)
            if (drawBottom) canvas.drawLine(l, bm - half, r, bm - half, linePaint)
        }

        override fun setAlpha(alpha: Int) { fillPaint.alpha = alpha; linePaint.alpha = alpha }
        override fun setColorFilter(cf: ColorFilter?) { fillPaint.colorFilter = cf; linePaint.colorFilter = cf }
        @Deprecated("Deprecated in Java") override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private inner class DynamicsChartView(
        ctx: Context,
        private val points: List<WeeklyPoint>,
        private val palette: Palette
    ) : View(ctx) {
        private val d = ctx.resources.displayMetrics.density.coerceAtLeast(1f)
        private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1f * d; color = palette.divider }
        private val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette.muted; textSize = 10f * d; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) }
        private val valPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette.text; textSize = 9.5f * d; textAlign = Paint.Align.CENTER; typeface = Typeface.create("sans-serif-medium", Typeface.BOLD) }
        private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.2f * d; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; color = if (palette.isMySchool) Color.WHITE else palette.accent }
        private val barRect = RectF()
        private val trendPath = Path()

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat(); val h = height.toFloat()
            if (w <= 4f || h <= 4f || points.isEmpty()) return
            val padLeft = 26f * d; val padRight = 8f * d; val padTop = 18f * d; val padBottom = 22f * d
            val plotW = (w - padLeft - padRight).coerceAtLeast(10f)
            val plotH = (h - padTop - padBottom).coerceAtLeast(10f)
            fun yFor(v: Double): Float = padTop + plotH * (1f - ((v.coerceIn(2.0, 5.0) - 2.0) / 3.0).toFloat())

            for (g in 2..5) {
                val y = yFor(g.toDouble())
                canvas.drawLine(padLeft, y, w - padRight, y, gridPaint)
                axisPaint.textAlign = Paint.Align.RIGHT
                canvas.drawText(g.toString(), padLeft - 6f * d, y + 3.5f * d, axisPaint)
            }
            val n = points.size
            val slotW = plotW / n.toFloat()
            val barW = (slotW * 0.52f).coerceIn(8f * d, 24f * d)
            val baseLineY = yFor(2.0)
            trendPath.reset()
            points.forEachIndexed { idx, p ->
                val cx = padLeft + slotW * (idx + 0.5f)
                val barTop = yFor(p.weekAvg)
                val baseCol = gradeColor(p.weekAvg)
                barPaint.color = Color.argb(if (palette.light) 0x55 else 0x62, Color.red(baseCol), Color.green(baseCol), Color.blue(baseCol))
                barRect.set(cx - barW / 2f, barTop, cx + barW / 2f, baseLineY)
                canvas.drawRoundRect(barRect, 4f * d, 4f * d, barPaint)
                if (n <= 8 || idx == n - 1 || idx % 2 == 0) {
                    canvas.drawText(fmtRuAvg(p.weekAvg), cx, max(11f * d, barTop - 4f * d), valPaint)
                }
                if (n <= 6 || idx == 0 || idx == n - 1 || idx % 2 == 0) {
                    axisPaint.textAlign = Paint.Align.CENTER
                    canvas.drawText("${p.weekStart.dayOfMonth}.${p.weekStart.monthValue}", cx, h - 5f * d, axisPaint)
                }
                val ty = yFor(p.cumulativeAvg)
                if (idx == 0) trendPath.moveTo(cx, ty) else trendPath.lineTo(cx, ty)
            }
            if (n >= 2) canvas.drawPath(trendPath, linePaint)
        }
    }
}

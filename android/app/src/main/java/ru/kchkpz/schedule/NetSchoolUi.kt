package ru.kchkpz.schedule

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Date
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Современный UI Сетевого города в стиле awwe:
 * - Красивый стеклянный вход (poo.susu.ru, выбор отделения, глаз пароля, демо-режим)
 * - «Оценки»: дашборд среднего балла, распределение 5/4/3/2, последние оценки,
 *   предметы со средневзвешенным баллом и интерактивный Калькулятор оценок
 * - «Дневник»: недели, уроки, ДЗ, оценки, карточка подробностей задания
 * - «Долги»: просроченные обязательные работы («точки») и пропуски
 * - «Лента»: аккаунт, объявления колледжа и сообщения СГО
 */
class NetSchoolUi(
    private val act: Activity,
    private val getPal: () -> Palette,
    private val hasBackdrop: () -> Boolean,
    private val haptic: (View) -> Unit,
    private val onLoginSubmit: (username: String, password: String, schoolId: Int, remember: Boolean) -> Unit,
    private val onStartDemo: () -> Unit,
    private val onExitDemoOrLogout: () -> Unit,
    private val onSelectWeek: (LocalDate) -> Unit,
    private val onRefresh: () -> Unit = {}
) {
    private val density = act.resources.displayMetrics.density
    private fun dp(v: Int): Int = (v * density).toInt()
    private fun lpMatchWrap(top: Int = 0, bottom: Int = 0) =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = top; bottomMargin = bottom
        }

    private val pal: Palette get() = getPal()
    private val cardFill: Int get() = if (hasBackdrop()) pal.surfaceSoft else pal.surface

    private data class SgoGroupBench(
        val group: String,
        val sampleCount: Int,
        val groupOverallAvg: Double?,
        val bySubject: Map<String, Double>,
        val isDemo: Boolean = false,
        val isOfficialClass: Boolean = false
    )

    @Volatile private var cachedBench: SgoGroupBench? = null
    @Volatile private var lastBenchKey: String = ""
    @Volatile private var inFlightBenchKey: String = ""
    @Volatile private var lastBenchFetchMs: Long = 0L
    @Volatile private var benchEpoch: Long = 0L
    @Volatile private var latestBenchReady: ((SgoGroupBench) -> Unit)? = null

    fun clearGroupBenchCache() {
        benchEpoch++
        cachedBench = null
        lastBenchKey = ""
        inFlightBenchKey = ""
        lastBenchFetchMs = 0L
        latestBenchReady = null
        try {
            act.getSharedPreferences("chkpz_sgo_bench_v1", Context.MODE_PRIVATE).edit().clear().apply()
        } catch (_: Exception) {}
    }

    private fun normBenchSubj(s: String): String =
        s.lowercase(Locale.ROOT).replace('ё', 'е').replace(Regex("\\s+"), " ").trim().take(80)

    private fun resolveBenchGroup(snap: SgoSnapshot): String {
        val m = Regex("\\d{2,4}[а-яa-z]?", RegexOption.IGNORE_CASE).find(snap.className)
        val raw = (m?.value ?: Repo.group(act)).trim().replace(Regex("\\s+"), "")
        return raw.take(16)
    }

    private fun sha256Hex(src: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(src.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) sb.append(String.format(Locale.US, "%02x", b.toInt() and 0xFF))
        return sb.toString()
    }

    private fun demoGroupBench(snap: SgoSnapshot, summaries: List<SgoSubjectSummary>, gpa: Double?): SgoGroupBench {
        val grp = resolveBenchGroup(snap).ifBlank { "113" }
        val base = ((gpa ?: 4.15) - 0.27).coerceIn(2.6, 4.7)
        val gAvg = (base * 100.0).roundToInt() / 100.0
        val byS = LinkedHashMap<String, Double>()
        summaries.forEachIndexed { idx, s ->
            val w = s.weightedAvg ?: return@forEachIndexed
            val delta = when (idx % 4) {
                0 -> -0.32
                1 -> 0.14
                2 -> -0.18
                else -> -0.02
            }
            byS[normBenchSubj(s.subject)] = (((w + delta).coerceIn(2.4, 4.9)) * 100.0).roundToInt() / 100.0
        }
        return SgoGroupBench(grp, 19, gAvg, byS, isDemo = true)
    }

    private fun officialClassBenchFromSnap(snap: SgoSnapshot): SgoGroupBench? {
        if (snap.isDemo) return null
        val hasAvg = snap.classOverallGpa != null && snap.classOverallGpa in 1.0..5.0
        if (!hasAvg && snap.classSubjectGpas.isEmpty()) return null
        val grp = resolveBenchGroup(snap)
        if (grp.length < 2) return null
        val overall = snap.classOverallGpa ?: if (snap.classSubjectGpas.isNotEmpty()) {
            (snap.classSubjectGpas.values.average() * 100.0).roundToInt() / 100.0
        } else null
        return SgoGroupBench(
            group = grp,
            sampleCount = 0,
            groupOverallAvg = overall,
            bySubject = snap.classSubjectGpas,
            isDemo = false,
            isOfficialClass = true
        )
    }

    private fun loadSavedBench(group: String): SgoGroupBench? {
        val sp = act.getSharedPreferences("chkpz_sgo_bench_v1", Context.MODE_PRIVATE)
        val raw = sp.getString("bench_${group.lowercase(Locale.ROOT)}", null) ?: return null
        return try {
            val j = JSONObject(raw)
            val sampleCount = j.optInt("sampleCount", 0)
            val isOff = j.optBoolean("isOfficialClass", false)
            val gAvg = if (j.isNull("groupOverallAvg")) null else j.optDouble("groupOverallAvg").takeIf { it.isFinite() }
            val byS = LinkedHashMap<String, Double>()
            val obj = j.optJSONObject("bySubject")
            if (obj != null) {
                val it = obj.keys()
                while (it.hasNext()) {
                    val k = it.next()
                    val v = obj.optJSONObject(k)?.optDouble("avg", Double.NaN)
                        ?: obj.optDouble(k, Double.NaN)
                    if (v.isFinite()) byS[k] = v
                }
            }
            SgoGroupBench(group, sampleCount, gAvg, byS, isDemo = false, isOfficialClass = isOff)
        } catch (_: Exception) { null }
    }

    private fun saveBench(group: String, json: JSONObject) {
        try {
            act.getSharedPreferences("chkpz_sgo_bench_v1", Context.MODE_PRIVATE)
                .edit()
                .putString("bench_${group.lowercase(Locale.ROOT)}", json.toString())
                .apply()
        } catch (_: Exception) {}
    }

    private fun syncGroupBenchmarkAsync(
        snap: SgoSnapshot,
        summaries: List<SgoSubjectSummary>,
        gpa: Double?,
        onReady: (SgoGroupBench) -> Unit
    ) {
        if (snap.isDemo) {
            val d = demoGroupBench(snap, summaries, gpa)
            cachedBench = d
            onReady(d)
            return
        }
        val group = resolveBenchGroup(snap)
        if (group.length < 2 || gpa == null || !gpa.isFinite()) return

        // Приоритет №1: официальный средний балл ВСЕЙ группы напрямую из poo.susu.ru
        val localOfficial = officialClassBenchFromSnap(snap)
        if (localOfficial != null) {
            cachedBench = localOfficial
            onReady(localOfficial)
        } else {
            val mem = cachedBench
            if (mem != null && !mem.isDemo && mem.group.equals(group, ignoreCase = true)) {
                onReady(mem)
            } else {
                val disk = loadSavedBench(group)
                if (disk != null) {
                    cachedBench = disk
                    onReady(disk)
                }
            }
        }

        val reqKey = "$group|${String.format(Locale.US, "%.2f", gpa)}|${summaries.size}|${if (localOfficial != null) "off" else "kv"}"
        val now = System.currentTimeMillis()
        latestBenchReady = onReady
        if (inFlightBenchKey == reqKey) return
        if (reqKey == lastBenchKey && (now - lastBenchFetchMs) < 10 * 60 * 1000L && cachedBench != null) {
            return
        }
        inFlightBenchKey = reqKey

        val hashSeed = "chkpz-sgo-bench-v1|${group.lowercase(Locale.ROOT)}|${snap.studentName.ifBlank { "student" }.trim().lowercase(Locale.ROOT)}"
        val studentHash = sha256Hex(hashSeed).take(32)
        val subjObj = JSONObject()
        for (s in summaries.take(30)) {
            val v = s.weightedAvg ?: continue
            if (v in 1.0..5.0) {
                subjObj.put(NetSchoolApi.normSubjectKey(s.subject), (v * 100.0).roundToInt() / 100.0)
            }
        }
        val myEpoch = benchEpoch
        val payload = JSONObject().apply {
            put("group", group)
            put("studentHash", studentHash)
            put("overallAvg", (gpa * 100.0).roundToInt() / 100.0)
            put("subjects", subjObj)
        }.toString()

        Thread {
            val urls = listOf(
                "https://chkpz-schedule.netlify.app/sgo/group-benchmark",
                "https://chkpz-schedule-worker.gester5.workers.dev/sgo/group-benchmark"
            )
            var result: SgoGroupBench? = null
            try {
                for (u in urls) {
                    try {
                        val conn = (URL(u).openConnection() as HttpURLConnection).apply {
                            requestMethod = "POST"
                            connectTimeout = 7000
                            readTimeout = 9000
                            doOutput = true
                            setRequestProperty("Content-Type", "application/json; charset=utf-8")
                            setRequestProperty("Accept", "application/json")
                            setRequestProperty("User-Agent", "chkpz-schedule-android/3.3.1")
                        }
                        conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                        val code = conn.responseCode
                        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                        val txt = stream?.let { BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { r -> r.readText() } } ?: ""
                        conn.disconnect()
                        if (code in 200..299 && txt.isNotBlank()) {
                            val j = JSONObject(txt)
                            if (j.optBoolean("ok", false)) {
                                val sc = j.optInt("sampleCount", 0)
                                val isOff = j.optBoolean("isOfficialClass", false)
                                val gAvg = if (j.isNull("groupOverallAvg")) null else j.optDouble("groupOverallAvg").takeIf { it.isFinite() }
                                val byS = LinkedHashMap<String, Double>()
                                val obj = j.optJSONObject("bySubject")
                                if (obj != null) {
                                    val it = obj.keys()
                                    while (it.hasNext()) {
                                        val k = it.next()
                                        val v = obj.optJSONObject(k)?.optDouble("avg", Double.NaN)
                                            ?: obj.optDouble(k, Double.NaN)
                                        if (v.isFinite()) byS[k] = v
                                    }
                                }
                                if (myEpoch != benchEpoch) return@Thread
                                saveBench(group, j)
                                result = SgoGroupBench(group, sc, gAvg, byS, isDemo = false, isOfficialClass = isOff)
                                break
                            }
                        }
                    } catch (_: Exception) {}
                }
            } finally {
                if (inFlightBenchKey == reqKey) inFlightBenchKey = ""
            }
            val parsed = result ?: return@Thread
            if (myEpoch != benchEpoch) return@Thread
            lastBenchKey = reqKey
            lastBenchFetchMs = System.currentTimeMillis()
            // Если локальный официальный отчёт уже показан, не заменяем его выборкой из 2–3 человек
            if (localOfficial != null) return@Thread
            cachedBench = parsed
            if (!act.isFinishing && !act.isDestroyed) {
                act.runOnUiThread {
                    if (myEpoch == benchEpoch) latestBenchReady?.invoke(parsed)
                }
            }
        }.start()
    }

    private fun renderGroupBenchInto(host: LinearLayout, snap: SgoSnapshot, gpa: Double?, bench: SgoGroupBench?) {
        host.removeAllViews()
        if (gpa == null || !gpa.isFinite()) {
            host.visibility = View.GONE
            return
        }
        val group = bench?.group?.ifBlank { resolveBenchGroup(snap) } ?: resolveBenchGroup(snap)
        if (group.length < 2) {
            host.visibility = View.GONE
            return
        }
        host.visibility = View.VISIBLE

        host.addView(View(act).apply { setBackgroundColor(pal.divider) }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(1).coerceAtLeast(1)
        ).apply { topMargin = dp(12); bottomMargin = dp(10) })

        val head = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(TextView(act).apply {
            text = when {
                bench?.isDemo == true -> "Сравнение с группой $group (демо)"
                bench?.isOfficialClass == true -> "Сравнение со всей группой $group"
                else -> "Сравнение с группой $group"
            }
            textSize = 12f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(pal.text2)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) })

        val gAvg = bench?.groupOverallAvg
        if (bench != null && gAvg != null && (bench.isOfficialClass || bench.isDemo || bench.sampleCount >= 2)) {
            val diff = ((gpa - gAvg) * 100.0).roundToInt() / 100.0
            val deltaCol = when {
                diff > 0.02 -> Color.parseColor("#22C55E")
                diff < -0.02 -> Color.parseColor("#EF4444")
                else -> Color.parseColor("#3B82F6")
            }
            val deltaTxt = when {
                diff > 0.02 -> String.format(Locale.US, "+%.2f выше", diff)
                diff < -0.02 -> String.format(Locale.US, "%.2f ниже", diff)
                else -> "Вровень"
            }
            head.addView(TextView(act).apply {
                text = deltaTxt
                textSize = 11f
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                UiKit.applyTabular(this)
                setTextColor(gradeTextColor(deltaCol))
                background = pal.box(alphaCol(deltaCol, if (pal.light) 0x1A else 0x24), alphaCol(deltaCol, 0x55), 7f, density)
                setPadding(dp(7), dp(2), dp(7), dp(2))
            })
            host.addView(head, lpMatchWrap(bottom = dp(8)))

            // Визуальная полоса сравнения (2.0 .. 5.0): твоя шкала + вертикальная риска среднего по группе
            val trackFrame = FrameLayout(act)
            val trackBg = View(act).apply {
                background = pal.box(pal.track, 0, 99f, density)
            }
            trackFrame.addView(trackBg, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8), Gravity.CENTER_VERTICAL))

            val myFrac = (((gpa - 2.0) / 3.0).coerceIn(0.03, 1.0)).toFloat()
            val grpFrac = (((gAvg - 2.0) / 3.0).coerceIn(0.03, 0.97)).toFloat()
            val myBar = View(act).apply {
                background = pal.box(gradeColor(gpa), 0, 99f, density)
            }
            val grpMark = View(act).apply {
                background = pal.box(pal.text, 0, 2f, density)
            }
            trackFrame.addView(myBar, FrameLayout.LayoutParams(dp(12), dp(8), Gravity.CENTER_VERTICAL or Gravity.START))
            trackFrame.addView(grpMark, FrameLayout.LayoutParams(dp(3), dp(14), Gravity.CENTER_VERTICAL or Gravity.START))
            trackFrame.post {
                val w = trackFrame.width
                if (w > 0) {
                    myBar.layoutParams = (myBar.layoutParams as FrameLayout.LayoutParams).apply {
                        width = (w * myFrac).toInt().coerceAtLeast(dp(8))
                    }
                    grpMark.layoutParams = (grpMark.layoutParams as FrameLayout.LayoutParams).apply {
                        leftMargin = ((w - dp(3)) * grpFrac).toInt().coerceIn(0, (w - dp(3)).coerceAtLeast(0))
                    }
                }
            }
            host.addView(trackFrame, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(16)).apply { bottomMargin = dp(6) })

            val foot = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
            foot.addView(TextView(act).apply {
                text = String.format(Locale.US, "Ты: %.2f", gpa)
                textSize = 11.5f
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                setTextColor(pal.text)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            foot.addView(TextView(act).apply {
                text = when {
                    bench.isOfficialClass -> String.format(Locale.US, "Группа: %.2f · вся группа (СГО)", gAvg)
                    bench.isDemo -> String.format(Locale.US, "Группа: %.2f · демо", gAvg)
                    else -> String.format(Locale.US, "Группа: %.2f · %d студ. в прил.", gAvg, bench.sampleCount)
                }
                textSize = 11.5f
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
                UiKit.applyTabular(this)
                setTextColor(pal.muted)
                gravity = Gravity.END
            })
            host.addView(foot, lpMatchWrap())
        } else {
            host.addView(head, lpMatchWrap(bottom = dp(4)))
            host.addView(TextView(act).apply {
                text = if (bench == null) {
                    "Загружаем официальный средний балл всей группы из СГО…"
                } else {
                    "Потяните вниз для обновления — загрузим официальный средний балл всей группы из Сетевого города"
                }
                textSize = 11.5f
                setTextColor(pal.muted)
            }, lpMatchWrap())
        }
    }

    private val monthsGen = arrayOf(
        "января", "февраля", "марта", "апреля", "мая", "июня",
        "июля", "августа", "сентября", "октября", "ноября", "декабря"
    )
    private val monthsShort = arrayOf(
        "янв", "фев", "мар", "апр", "май", "июн",
        "июл", "авг", "сен", "окт", "ноя", "дек"
    )
    private val daysFull = arrayOf(
        "Понедельник", "Вторник", "Среда", "Четверг", "Пятница", "Суббота", "Воскресенье"
    )

    private fun iconView(resId: Int, sizeDp: Int, tint: Int): ImageView =
        ImageView(act).apply {
            setImageResource(resId)
            setColorFilter(tint)
            layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
        }

    private fun attachPressScale(v: View) {
        v.setOnTouchListener { view, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> view.animate().scaleX(0.97f).scaleY(0.97f).setDuration(90).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    view.animate().scaleX(1f).scaleY(1f).setDuration(140).start()
            }
            false
        }
    }

    // ---------- Спокойные семантические цвета оценок (без неона) ----------
    private fun gradeColor(mark: Double?): Int {
        if (mark == null) return Color.parseColor("#818CF8")
        return when {
            mark >= 4.5 -> Color.parseColor("#22C55E") // Спокойный зелёный (5)
            mark >= 3.5 -> Color.parseColor("#3B82F6") // Кобальтовый (4)
            mark >= 2.5 -> Color.parseColor("#EAB308") // Тёплый янтарный (3)
            else -> Color.parseColor("#EF4444")        // Приглушённый красный (2 / долг)
        }
    }

    private fun gradeTextColor(base: Int): Int {
        if (!pal.light) {
            return when (base) {
                Color.parseColor("#22C55E") -> Color.parseColor("#4ADE80")
                Color.parseColor("#3B82F6") -> Color.parseColor("#60A5FA")
                Color.parseColor("#EAB308") -> Color.parseColor("#FACC15")
                Color.parseColor("#EF4444") -> Color.parseColor("#F87171")
                else -> Color.parseColor("#A1A1AA")
            }
        }
        return when (base) {
            Color.parseColor("#22C55E") -> Color.parseColor("#15803D")
            Color.parseColor("#3B82F6") -> Color.parseColor("#1D4ED8")
            Color.parseColor("#EAB308") -> Color.parseColor("#A16207")
            Color.parseColor("#EF4444") -> Color.parseColor("#B91C1C")
            else -> Color.parseColor("#52525B")
        }
    }

    private fun alphaCol(col: Int, a: Int): Int =
        Color.argb(a.coerceIn(0, 255), Color.red(col), Color.green(col), Color.blue(col))

    private fun markPill(text: String, numeric: Int?, isDuty: Boolean, weight: Int = 0, big: Boolean = false): View {
        val firstTok = text.trim().split(Regex("\\s+")).firstOrNull().orEmpty().uppercase()
        val base = when {
            numeric != null -> gradeColor(numeric.toDouble())
            isDuty -> Color.parseColor("#EF4444")
            firstTok in setOf("НП", "Н") -> Color.parseColor("#EF4444")
            firstTok == "ОП" -> Color.parseColor("#EAB308")
            firstTok in setOf("УП", "У") -> Color.parseColor("#14B8A6")
            firstTok == "Б" -> Color.parseColor("#38BDF8")
            firstTok in setOf("ОТ", "О") -> Color.parseColor("#8B5CF6")
            else -> Color.parseColor("#818CF8")
        }
        val txtC = when {
            numeric == null && !isDuty && firstTok in setOf("УП", "У") ->
                if (pal.light) Color.parseColor("#0F766E") else Color.parseColor("#2DD4BF")
            numeric == null && !isDuty && firstTok == "Б" ->
                if (pal.light) Color.parseColor("#0369A1") else Color.parseColor("#38BDF8")
            numeric == null && !isDuty && firstTok in setOf("ОТ", "О") ->
                if (pal.light) Color.parseColor("#6D28D9") else Color.parseColor("#A78BFA")
            else -> gradeTextColor(base)
        }
        val fillA = if (pal.light) 0x1A else 0x20
        val bdrA = if (pal.light) 0x44 else 0x42

        val showWeight = weight > 0 && (numeric != null || isDuty)
        val box = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL or Gravity.CENTER_HORIZONTAL
            background = pal.box(alphaCol(base, fillA), alphaCol(base, bdrA), if (big) 10f else 7f, density)
            setPadding(dp(if (big) 9 else 6), dp(if (big) 5 else 4), dp(if (big) 9 else 6), dp(if (big) 5 else 4))
            minimumWidth = dp(if (big) 36 else 28)
        }
        box.addView(TextView(act).apply {
            this.text = if (isDuty && text.isBlank()) "•" else text
            textSize = if (big) 15.5f else 13f
            setTextColor(txtC)
            includeFontPadding = false
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        })
        if (showWeight) {
            val hi = weight >= 20
            box.addView(TextView(act).apply {
                this.text = weight.toString()
                textSize = if (big) 9.5f else 8.5f
                setTextColor(alphaCol(txtC, if (hi) 235 else 165))
                includeFontPadding = false
                typeface = Typeface.create(Typeface.MONOSPACE, if (hi) Typeface.BOLD else Typeface.NORMAL)
                setPadding(dp(2), dp(if (big) 6 else 5), 0, 0)
            })
        }
        return box
    }

    private fun fmtShortDate(iso: String): String = try {
        val d = LocalDate.parse(iso)
        "${d.dayOfMonth} ${monthsShort[d.monthValue - 1]}"
    } catch (_: Exception) { iso }

    private fun fmtDayTitle(iso: String): Pair<String, String> = try {
        val d = LocalDate.parse(iso)
        daysFull[d.dayOfWeek.value - 1] to "${d.dayOfMonth} ${monthsGen[d.monthValue - 1]}"
    } catch (_: Exception) { iso to "" }

    private fun openPortalInBrowser() {
        try {
            act.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(NetSchoolApi.PORTAL_URL)))
        } catch (_: Exception) {
            Toast.makeText(act, "Не удалось открыть браузер", Toast.LENGTH_SHORT).show()
        }
    }

    // =========================================================================
    // 1. ЭКРАН ВХОДА В СЕТЕВОЙ ГОРОД (poo.susu.ru)
    // =========================================================================
    fun buildLoginView(isBusy: Boolean, errorMsg: String?): View {
        val root = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = lpMatchWrap()
        }

        val card = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = pal.box(cardFill, pal.border, 16f, density)
            setPadding(dp(16), dp(18), dp(16), dp(16))
            elevation = if (pal.light) dp(1).toFloat() else 0f
        }

        // Шапка карточки входа (монохромный знак без градиентной плитки)
        val heroRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val badge = FrameLayout(act).apply {
            background = pal.box(pal.surfaceRaised, pal.border, 12f, density)
            addView(iconView(R.drawable.ic_graduation, 22, pal.text).apply {
                layoutParams = FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER)
            })
        }
        heroRow.addView(badge, LinearLayout.LayoutParams(dp(44), dp(44)))

        val heroTxt = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, 0, 0)
        }
        heroTxt.addView(TextView(act).apply {
            text = "Сетевой город · ЮУрГУ"
            textSize = 17f
            setTextColor(pal.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            includeFontPadding = false
        })
        heroTxt.addView(TextView(act).apply {
            text = "Оценки, калькулятор, дневник и отчёты"
            textSize = 12.5f
            setTextColor(pal.muted)
            setPadding(0, dp(3), 0, 0)
        })
        heroRow.addView(heroTxt, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(heroRow, lpMatchWrap(bottom = dp(16)))

        // Плашка ошибки, если есть
        if (!errorMsg.isNullOrBlank()) {
            val errCol = Color.parseColor("#F43F5E")
            val errBox = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = pal.box(alphaCol(errCol, if (pal.light) 0x1A else 0x26), alphaCol(errCol, 0x70), 13f, density)
                setPadding(dp(12), dp(10), dp(12), dp(10))
            }
            errBox.addView(iconView(R.drawable.ic_alert, 16, gradeTextColor(errCol)))
            errBox.addView(TextView(act).apply {
                text = errorMsg
                textSize = 12.5f
                setTextColor(gradeTextColor(errCol))
                setPadding(dp(8), 0, 0, 0)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            card.addView(errBox, lpMatchWrap(bottom = dp(12)))
        }

        // Выбор отделения (Политех ЧКПЗ / МпК ЮУрГУ)
        card.addView(TextView(act).apply {
            text = "Учебное заведение"
            textSize = 12f
            setTextColor(pal.muted)
        }, lpMatchWrap(bottom = dp(7)))

        var selectedSchoolId = NetSchoolStore.lastSchoolId(act)
        val schoolRow = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        val schools = listOf(3 to "Политех.отделение МпК", 2 to "МпК ЮУрГУ")
        val schoolBtns = ArrayList<Pair<Int, TextView>>()
        fun updateSchoolBtns() {
            for ((sid, tv) in schoolBtns) {
                val on = sid == selectedSchoolId
                tv.background = if (on) pal.tabActiveDrawable(9f, density) else pal.box(pal.surfaceRaised, pal.borderSoft, 9f, density)
                tv.setTextColor(if (on) (if (pal.isMySchool) pal.onAccent else pal.text) else pal.muted)
                tv.typeface = Typeface.create("sans-serif-medium", if (on) Typeface.BOLD else Typeface.NORMAL)
            }
        }
        schools.forEachIndexed { idx, (sid, label) ->
            val tv = TextView(act).apply {
                text = label
                textSize = 12f
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(dp(8), dp(10), dp(8), dp(10))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    haptic(it)
                    selectedSchoolId = sid
                    updateSchoolBtns()
                }
            }
            attachPressScale(tv)
            schoolBtns.add(sid to tv)
            schoolRow.addView(tv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (idx == 0) rightMargin = dp(8)
            })
        }
        updateSchoolBtns()
        card.addView(schoolRow, lpMatchWrap(bottom = dp(14)))

        // Поле Логин
        card.addView(TextView(act).apply {
            text = "Логин Сетевого города"
            textSize = 12f
            setTextColor(pal.muted)
        }, lpMatchWrap(bottom = dp(6)))

        val loginInput = EditText(act).apply {
            hint = "Например: ИвановИ"
            setText(NetSchoolStore.lastUsername(act))
            setTextColor(pal.text)
            setHintTextColor(pal.dim)
            textSize = 14.5f
            isSingleLine = true
            UiKit.configureAuthField(this, isPassword = false)
            background = pal.box(pal.badgeBg, pal.border, 13f, density)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            UiKit.ensureMinTapHeight(this, 48)
        }
        card.addView(loginInput, lpMatchWrap(bottom = dp(12)))

        // Поле Пароль + кнопка «показать/скрыть»
        card.addView(TextView(act).apply {
            text = "Пароль"
            textSize = 12f
            setTextColor(pal.muted)
        }, lpMatchWrap(bottom = dp(6)))

        var passVisible = false
        val passWrap = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = pal.box(pal.badgeBg, pal.border, 13f, density)
        }
        val passInput = EditText(act).apply {
            hint = "Введите пароль"
            setTextColor(pal.text)
            setHintTextColor(pal.dim)
            textSize = 14.5f
            isSingleLine = true
            UiKit.configureAuthField(this, isPassword = true)
            background = null
            setPadding(dp(14), dp(12), dp(8), dp(12))
            UiKit.ensureMinTapHeight(this, 48)
        }
        val eyeBtn = FrameLayout(act).apply {
            setPadding(dp(10), dp(10), dp(12), dp(10))
            isClickable = true
            isFocusable = true
        }
        val eyeIc = iconView(R.drawable.ic_eye, 18, pal.muted)
        eyeBtn.addView(eyeIc)
        eyeBtn.setOnClickListener {
            passVisible = !passVisible
            val pos = passInput.selectionEnd
            passInput.inputType = if (passVisible) {
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            } else {
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            }
            passInput.typeface = Typeface.DEFAULT
            if (pos >= 0) passInput.setSelection(pos)
            eyeIc.setImageResource(if (passVisible) R.drawable.ic_eye_off else R.drawable.ic_eye)
            eyeIc.setColorFilter(if (passVisible) pal.accent else pal.muted)
        }
        passWrap.addView(passInput, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        passWrap.addView(eyeBtn)
        card.addView(passWrap, lpMatchWrap(bottom = dp(12)))

        // Переключатель «Запомнить вход»
        val remRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        remRow.addView(TextView(act).apply {
            text = "Запомнить логин и пароль на телефоне"
            textSize = 12.5f
            setTextColor(pal.text2)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val remSwitch = Switch(act).apply {
            isChecked = true
        }
        remRow.addView(remSwitch)
        card.addView(remRow, lpMatchWrap(bottom = dp(16)))

        fun triggerLogin() {
            if (isBusy) return
            val un = loginInput.text.toString().trim()
            val pw = passInput.text.toString()
            if (un.isBlank() || pw.isBlank()) {
                Toast.makeText(act, "Введите логин и пароль", Toast.LENGTH_SHORT).show()
                return
            }
            onLoginSubmit(un, pw, selectedSchoolId, remSwitch.isChecked)
        }
        passInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                triggerLogin(); true
            } else false
        }

        // Кнопка «Войти» (высококонтрастная спокойная кнопка без градиента)
        val submitBtn = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = pal.ripple(pal.primaryBtnBg(11f, density))
            setPadding(dp(16), dp(13), dp(16), dp(13))
            isClickable = !isBusy
            isFocusable = !isBusy
            alpha = if (isBusy) 0.72f else 1f
        }
        submitBtn.addView(TextView(act).apply {
            text = if (isBusy) "Подключаемся к poo.susu.ru…" else "Войти в Сетевой город"
            textSize = 14.5f
            setTextColor(pal.primaryFg)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            includeFontPadding = false
        })
        attachPressScale(submitBtn)
        submitBtn.setOnClickListener {
            haptic(it)
            triggerLogin()
        }
        card.addView(submitBtn, lpMatchWrap())

        root.addView(card, lpMatchWrap(bottom = dp(12)))

        // Вспомогательные кнопки: Демо-режим + Открыть сайт
        val auxRow = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        val demoBtn = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = pal.ripple(pal.box(cardFill, pal.border, 14f, density))
            setPadding(dp(10), dp(12), dp(10), dp(12))
            isClickable = true
            isFocusable = true
        }
        demoBtn.addView(iconView(R.drawable.ic_sparkles, 15, pal.accent))
        demoBtn.addView(TextView(act).apply {
            text = "Демо-режим"
            textSize = 13f
            setTextColor(pal.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(7), 0, 0, 0)
        })
        attachPressScale(demoBtn)
        demoBtn.setOnClickListener { haptic(it); onStartDemo() }

        val webBtn = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = pal.ripple(pal.box(cardFill, pal.border, 14f, density))
            setPadding(dp(10), dp(12), dp(10), dp(12))
            isClickable = true
            isFocusable = true
        }
        webBtn.addView(iconView(R.drawable.ic_navigation, 15, pal.muted))
        webBtn.addView(TextView(act).apply {
            text = "Открыть сайт"
            textSize = 13f
            setTextColor(pal.text2)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(dp(7), 0, 0, 0)
        })
        attachPressScale(webBtn)
        webBtn.setOnClickListener { haptic(it); openPortalInBrowser() }

        auxRow.addView(demoBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) })
        auxRow.addView(webBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(auxRow, lpMatchWrap(bottom = dp(10)))

        root.addView(TextView(act).apply {
            text = "Прямое HTTPS-соединение с poo.susu.ru · данные хранятся только на вашем телефоне"
            textSize = 11.5f
            setTextColor(pal.dim)
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(2), dp(8), dp(4))
        }, lpMatchWrap())

        return UiKit.constrainCentered(act, root, UiKit.MAX_FORM_WIDTH_DP, UiKit.contentWidthDp(act))
    }

    // =========================================================================
    // 2. ВКЛАДКА «ОЦЕНКИ» (AWWE-ДАШБОРД + ПРЕДМЕТЫ + КАЛЬКУЛЯТОР)
    // =========================================================================
    fun buildGradesTab(snap: SgoSnapshot): View {
        val root = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = lpMatchWrap()
        }

        if (snap.isDemo) {
            root.addView(buildDemoBanner(), lpMatchWrap(bottom = dp(12)))
        }

        val summaries = snap.subjectSummaries()
        val allMarks = snap.allMarks()
        val numericMarks = allMarks.filter { it.numericMark != null }
        val counts = snap.markCounts()
        val gpa = snap.overallGpa()
        val debtsCount = snap.allDebts().size

        // --- HERO КАРТОЧКА СРЕДНЕГО БАЛЛА (чистая типографика + пропорциональная полоса распределения) ---
        val hero = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = pal.box(cardFill, pal.border, 16f, density)
            setPadding(dp(16), dp(16), dp(16), dp(16))
            elevation = if (pal.light) dp(1).toFloat() else 0f
        }

        val topRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val gpaCol = gradeColor(gpa)
        val gpaBox = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
        }
        gpaBox.addView(TextView(act).apply {
            text = if (gpa != null && gpa.isFinite()) String.format(Locale.US, "%.2f", gpa) else "—"
            textSize = 34f
            setTextColor(if (pal.isMySchool) Color.WHITE else gradeTextColor(gpaCol))
            typeface = Typeface.create(if (pal.isMySchool) "sans-serif-medium" else "monospace", Typeface.BOLD)
            fontFeatureSettings = "tnum"
            includeFontPadding = false
        })
        gpaBox.addView(TextView(act).apply {
            text = "Средний балл"
            textSize = 11.5f
            setTextColor(pal.muted)
            setPadding(0, dp(3), 0, 0)
        })
        topRow.addView(gpaBox, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val statsCol = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            setPadding(dp(12), 0, 0, 0)
        }
        statsCol.addView(TextView(act).apply {
            text = snap.termName.ifBlank { "Текущий семестр" }
            textSize = 14f
            setTextColor(pal.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        statsCol.addView(TextView(act).apply {
            text = "${numericMarks.size} оц. · ${summaries.size} предм."
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextColor(pal.muted)
            setPadding(0, dp(3), 0, dp(6))
        })
        val debtBadgeCol = if (debtsCount == 0) Color.parseColor("#22C55E") else Color.parseColor("#EF4444")
        val debtPill = TextView(act).apply {
            text = if (debtsCount == 0) "Без долгов" else "Долгов: $debtsCount"
            textSize = 11f
            setTextColor(gradeTextColor(debtBadgeCol))
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            background = pal.ripple(pal.box(alphaCol(debtBadgeCol, if (pal.light) 0x18 else 0x20), alphaCol(debtBadgeCol, 0x45), 7f, density))
            setPadding(dp(8), dp(3), dp(8), dp(3))
            isClickable = true
            isFocusable = true
        }
        attachPressScale(debtPill)
        debtPill.setOnClickListener {
            haptic(it)
            showDebtsDialog(snap)
        }
        statsCol.addView(debtPill, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        topRow.addView(statsCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        hero.addView(topRow, lpMatchWrap(bottom = dp(14)))

        // Единая пропорциональная полоса распределения 5 / 4 / 3 / 2 (без 4 громоздких коробок)
        val cols = intArrayOf(
            Color.parseColor("#22C55E"),
            Color.parseColor("#3B82F6"),
            Color.parseColor("#EAB308"),
            Color.parseColor("#EF4444")
        )
        val stackedBar = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            background = pal.box(pal.track, 0, 99f, density)
        }
        for (i in 0 until 4) {
            if (counts[i] > 0) {
                stackedBar.addView(View(act).apply {
                    background = pal.box(cols[i], 0, 3f, density)
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, counts[i].toFloat()).apply {
                    if (i > 0) leftMargin = dp(2)
                })
            }
        }
        hero.addView(stackedBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(6)).apply { bottomMargin = dp(10) })

        val labels = arrayOf("5", "4", "3", "2")
        val legendRow = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        for (i in 0 until 4) {
            val item = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            item.addView(View(act).apply {
                background = pal.box(cols[i], 0, 99f, density)
            }, LinearLayout.LayoutParams(dp(7), dp(7)).apply { rightMargin = dp(5) })
            item.addView(TextView(act).apply {
                text = "${labels[i]}: ${counts[i]}"
                textSize = 12f
                typeface = Typeface.MONOSPACE
                setTextColor(if (counts[i] > 0) pal.text2 else pal.dim)
            })
            legendRow.addView(item, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        hero.addView(legendRow, lpMatchWrap())

        // Блок #25: анонимное сравнение со средним баллом группы
        val benchHost = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        hero.addView(benchHost, lpMatchWrap())
        root.addView(hero, lpMatchWrap(bottom = dp(16)))

        // --- ПОСЛЕДНИЕ ОЦЕНКИ (горизонтальная лента) ---
        val recent = allMarks.filter { it.numericMark != null || it.isDuty }.take(10)
        if (recent.isNotEmpty()) {
            root.addView(TextView(act).apply {
                text = "Последние оценки"
                textSize = 13.5f
                setTextColor(pal.text2)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            }, lpMatchWrap(bottom = dp(8)))

            val hsv = HorizontalScrollView(act).apply { isHorizontalScrollBarEnabled = false }
            val rRow = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
            recent.forEachIndexed { idx, m ->
                val mini = LinearLayout(act).apply {
                    orientation = LinearLayout.VERTICAL
                    background = pal.box(cardFill, pal.border, 15f, density)
                    setPadding(dp(11), dp(10), dp(11), dp(10))
                    isClickable = true
                    isFocusable = true
                }
                val top = LinearLayout(act).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                top.addView(markPill(m.markText, m.numericMark, m.isDuty, m.weight))
                top.addView(TextView(act).apply {
                    text = fmtShortDate(m.dateIso)
                    textSize = 10.5f
                    setTextColor(pal.dim)
                    setPadding(dp(6), 0, 0, 0)
                })
                mini.addView(top, lpMatchWrap(bottom = dp(6)))
                mini.addView(TextView(act).apply {
                    text = m.subject
                    textSize = 12.5f
                    setTextColor(pal.text)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                mini.addView(TextView(act).apply {
                    text = m.typeName
                    textSize = 10.5f
                    setTextColor(pal.muted)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, dp(2), 0, 0)
                })
                attachPressScale(mini)
                mini.setOnClickListener {
                    haptic(it)
                    val s = summaries.firstOrNull { sub -> sub.subject == m.subject }
                    if (s != null) showSubjectCalculatorDialog(s)
                }
                rRow.addView(mini, LinearLayout.LayoutParams(dp(146), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    if (idx < recent.lastIndex) rightMargin = dp(8)
                })
            }
            hsv.addView(rRow)
            root.addView(hsv, lpMatchWrap(bottom = dp(14)))
        }

        // --- СПИСОК ПРЕДМЕТОВ (с открытием калькулятора оценок по тапу) ---
        val headRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        headRow.addView(TextView(act).apply {
            text = "Предметы"
            textSize = 13.5f
            setTextColor(pal.text2)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        if (!snap.isDemo) {
            headRow.addView(TextView(act).apply {
                text = "Обновить"
                textSize = 11.5f
                setTextColor(pal.accent)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                background = pal.ripple(pal.box(pal.badgeBg, pal.borderSoft, 99f, density))
                setPadding(dp(10), dp(4), dp(10), dp(4))
                setOnClickListener { haptic(it); onRefresh() }
            })
        }
        root.addView(headRow, lpMatchWrap(bottom = dp(8)))

        val subjBenchViews = HashMap<String, Pair<Double, TextView>>()
        if (summaries.isEmpty()) {
            root.addView(buildEmptyBox("Оценок за этот семестр пока нет", showRefreshBtn = !snap.isDemo), lpMatchWrap())
        } else {
            val contentW = UiKit.contentWidthDp(act)
            if (contentW >= UiKit.WIDE_BREAKPOINT_DP) {
                val cards = summaries.map { s ->
                    LinearLayout(act).apply {
                        orientation = LinearLayout.VERTICAL
                        background = pal.box(cardFill, pal.border, 16f, density)
                        elevation = if (pal.light) dp(1).toFloat() else 0f
                        addView(buildSubjectCard(s, subjBenchViews), lpMatchWrap())
                    }
                }
                UiKit.addResponsiveGrid(act, root, cards, contentW, minCardWidthDp = 290, maxColumns = 2, gapDp = 10)
            } else {
                // Сгруппированный список предметов с тонкими 1px-разделителями вместо 7 отдельных тяжёлых коробок
                val ledger = LinearLayout(act).apply {
                    orientation = LinearLayout.VERTICAL
                    background = pal.box(cardFill, pal.border, 16f, density)
                    elevation = if (pal.light) dp(1).toFloat() else 0f
                }
                summaries.forEachIndexed { idx, s ->
                    ledger.addView(buildSubjectCard(s, subjBenchViews), lpMatchWrap())
                    if (idx < summaries.lastIndex) {
                        ledger.addView(View(act).apply { setBackgroundColor(pal.divider) }, LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, dp(1).coerceAtLeast(1)
                        ).apply { leftMargin = dp(14); rightMargin = dp(14) })
                    }
                }
                root.addView(ledger, lpMatchWrap(bottom = dp(10)))
            }
        }

        // Обновляем блок сравнения с группой и мини-бейджи «гр. X.XX» по предметам
        fun applyBenchUi(b: SgoGroupBench?) {
            renderGroupBenchInto(benchHost, snap, gpa, b)
            if (b != null && (b.isOfficialClass || b.isDemo || b.sampleCount >= 2)) {
                for ((subjName, pair) in subjBenchViews) {
                    val (myAvg, badgeTv) = pair
                    val gAvg = NetSchoolApi.matchSubjectScore(b.bySubject, subjName)
                    if (gAvg != null && gAvg in 1.0..5.0) {
                        val d = ((myAvg - gAvg) * 100.0).roundToInt() / 100.0
                        val c = when {
                            d > 0.02 -> Color.parseColor("#22C55E")
                            d < -0.02 -> Color.parseColor("#EF4444")
                            else -> Color.parseColor("#3B82F6")
                        }
                        badgeTv.text = String.format(Locale.US, "гр. %.2f", gAvg)
                        badgeTv.setTextColor(gradeTextColor(c))
                        badgeTv.background = pal.box(alphaCol(c, if (pal.light) 0x16 else 0x20), alphaCol(c, 0x45), 6f, density)
                        badgeTv.visibility = View.VISIBLE
                    } else {
                        badgeTv.visibility = View.GONE
                    }
                }
            }
        }
        val initialBench = officialClassBenchFromSnap(snap)
            ?: cachedBench?.takeIf { it.isDemo == snap.isDemo && it.group.equals(resolveBenchGroup(snap), ignoreCase = true) }
        applyBenchUi(initialBench)
        syncGroupBenchmarkAsync(snap, summaries, gpa) { b -> applyBenchUi(b) }
        return root
    }

    private fun buildSubjectCard(
        s: SgoSubjectSummary,
        subjBenchViews: MutableMap<String, Pair<Double, TextView>>? = null
    ): View {
        val card = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = pal.ripple(ColorDrawable(Color.TRANSPARENT))
            setPadding(dp(14), dp(13), dp(14), dp(13))
            isClickable = true
            isFocusable = true
        }

        val top = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleCol = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        titleCol.addView(TextView(act).apply {
            text = s.subject
            textSize = 14.5f
            setTextColor(pal.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        val meta = buildString {
            when {
                s.numericCount == 0 && s.dutyCount > 0 -> append("Долгов: ${s.dutyCount} (не в ср.)")
                s.numericCount == 0 -> append("Пока нет оценок")
                else -> {
                    append("${s.numericCount} оц.")
                    if (s.dutyCount > 0) append(" · долгов: ${s.dutyCount}")
                }
            }
        }
        val metaRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2), 0, 0)
        }
        metaRow.addView(TextView(act).apply {
            text = meta
            textSize = 11.5f
            setTextColor(if (s.dutyCount > 0) gradeTextColor(Color.parseColor("#EF4444")) else pal.muted)
        })
        if (s.weightedAvg != null && subjBenchViews != null) {
            val grpPill = TextView(act).apply {
                textSize = 10f
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                setPadding(dp(5), dp(1), dp(5), dp(1))
                visibility = View.GONE
            }
            metaRow.addView(grpPill, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = dp(6) })
            subjBenchViews[s.subject] = s.weightedAvg to grpPill
        }
        titleCol.addView(metaRow)
        top.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        // Средневзвешенный балл (и итоговая оценка за период, если уже выставлена) справа
        val rightCol = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        if (s.termMark.isNotBlank()) {
            val tmNum = s.termMark.toIntOrNull()?.toDouble()
            val tmCol = gradeColor(tmNum)
            rightCol.addView(TextView(act).apply {
                text = "Итог ${s.termMark}"
                textSize = 11f
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                setTextColor(gradeTextColor(tmCol))
                background = pal.box(alphaCol(tmCol, if (pal.light) 0x1A else 0x22), alphaCol(tmCol, 0x55), 7f, density)
                setPadding(dp(7), dp(3), dp(7), dp(3))
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                rightMargin = dp(8)
            })
        }
        val avgCol = gradeColor(s.weightedAvg)
        val avgBadge = TextView(act).apply {
            text = if (s.weightedAvg != null) String.format(Locale.US, "%.2f", s.weightedAvg) else "—"
            textSize = 15f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setTextColor(gradeTextColor(avgCol))
        }
        rightCol.addView(avgBadge)
        top.addView(rightCol, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            leftMargin = dp(10)
        })
        card.addView(top, lpMatchWrap())

        // Лента оценок предмета
        if (s.marks.isNotEmpty()) {
            val hsv = HorizontalScrollView(act).apply { isHorizontalScrollBarEnabled = false }
            val mRow = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
            s.marks.forEachIndexed { idx, m ->
                mRow.addView(markPill(m.markText, m.numericMark, m.isDuty, m.weight), LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (idx < s.marks.lastIndex) rightMargin = dp(5)
                })
            }
            hsv.addView(mRow)
            card.addView(hsv, lpMatchWrap(top = dp(9)))
        }

        attachPressScale(card)
        card.setOnClickListener {
            haptic(it)
            showSubjectCalculatorDialog(s)
        }
        return card
    }

    // =========================================================================
    // ИНТЕРАКТИВНЫЙ КАЛЬКУЛЯТОР ОЦЕНОК (как в awwe!)
    // =========================================================================
    private fun showSubjectCalculatorDialog(s: SgoSubjectSummary) {
        UiKit.hideKeyboard(act)
        val dlg = Dialog(act)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dlg.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val modalBg = pal.modalSurface
        val card = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = pal.box(modalBg, pal.border, 22f, density)
            setPadding(dp(18), dp(16), dp(18), dp(16))
        }

        val head = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(TextView(act).apply {
            text = s.subject
            textSize = 17f
            setTextColor(pal.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val closeBtn = TextView(act).apply {
            text = "×"
            textSize = 20f
            setTextColor(pal.muted)
            gravity = Gravity.CENTER
            background = pal.box(pal.badgeBg, pal.border, 10f, density)
            setOnClickListener { dlg.dismiss() }
        }
        head.addView(closeBtn, LinearLayout.LayoutParams(dp(32), dp(32)).apply { leftMargin = dp(8) })
        card.addView(head, lpMatchWrap(bottom = dp(12)))

        // Состояние симулятора: виртуальные добавленные оценки (mark, weight 10..50)
        val simMarks = ArrayList<Pair<Int, Int>>()
        var simWeight = 10

        val avgDisplay = TextView(act).apply {
            textSize = 30f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            includeFontPadding = false
        }
        val goalHint = TextView(act).apply {
            textSize = 12.5f
            setTextColor(pal.text2)
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, 0)
        }
        val avgCard = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        avgCard.addView(avgDisplay)
        avgCard.addView(goalHint)
        card.addView(avgCard, lpMatchWrap(bottom = dp(12)))

        val simChipsWrap = HorizontalScrollView(act).apply { isHorizontalScrollBarEnabled = false }
        val simChipsRow = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        simChipsWrap.addView(simChipsRow)
        card.addView(simChipsWrap, lpMatchWrap(bottom = dp(10)))

        val todayIso = LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE)

        fun updateCalc() {
            var rawSum = 0.0
            var rawTot = 0.0
            var sSum = 0.0
            var sCnt = 0
            for (m in s.marks) {
                val eff = m.effectiveValueOn(todayIso) ?: continue
                sSum += eff
                sCnt++
                if (m.weight > 0) {
                    rawSum += eff * m.weight.toDouble()
                    rawTot += m.weight.toDouble()
                }
            }
            // Если есть точная официальная средняя с poo.susu.ru, калибруем базу калькулятора под неё,
            // чтобы стартовый балл совпадал на 100%, а добавление +5/+4/+3/+2 с весом 10..50 плавно двигало его
            var baseSum = rawSum
            var baseTot = rawTot
            val offAvg = s.officialAvg
            if (offAvg != null) {
                if (baseTot <= 0.0) {
                    baseTot = (sCnt.coerceAtLeast(1) * 10).toDouble()
                    baseSum = offAvg * baseTot
                } else if (kotlin.math.abs(baseSum / baseTot - offAvg) > 0.015) {
                    baseSum = offAvg * baseTot
                }
            }
            var wSum = baseSum
            var wTot = baseTot
            for ((mk, wt) in simMarks) {
                wSum += mk * wt.toDouble()
                wTot += wt.toDouble()
                sSum += mk
                sCnt++
            }
            val avg = when {
                simMarks.isEmpty() && offAvg != null -> offAvg
                wTot > 0.0 -> wSum / wTot
                sCnt > 0 -> sSum / sCnt
                else -> null
            }
            val col = gradeColor(avg)
            avgCard.background = pal.box(alphaCol(col, if (pal.light) 0x1E else 0x28), alphaCol(col, 0x70), 16f, density)
            avgDisplay.setTextColor(gradeTextColor(col))
            avgDisplay.text = if (avg != null) String.format(Locale.US, "%.2f", avg) else "—"

            fun needMarks(target: Double, addMark: Double): Int {
                val denom = simWeight.toDouble() * (addMark - target)
                if (denom <= 0.0) return 1
                val raw = ((target * wTot) - wSum) / denom
                return ceil(raw - 1e-9).toInt().coerceAtLeast(1)
            }

            // Умная подсказка цели с учётом выбранного веса 10..50
            goalHint.text = when {
                avg == null -> "Нажимайте +5 / +4 ниже, чтобы прикинуть средний балл"
                avg >= 4.5 -> "Идёт на «5» — уверенный запас"
                avg >= 3.5 -> {
                    val need5 = needMarks(4.5, 5.0)
                    "Идёт на «4» · до 4.50 с весом $simWeight нужно: $need5×«5»"
                }
                avg >= 2.5 -> {
                    val need5 = needMarks(3.5, 5.0)
                    val need4 = needMarks(3.5, 4.0)
                    "Идёт на «3» · до 3.50 (вес $simWeight): $need5×«5» или $need4×«4»"
                }
                else -> {
                    val need4 = needMarks(2.5, 4.0)
                    "Нужно исправлять · до 2.50 (вес $simWeight): $need4×«4»"
                }
            }

            simChipsRow.removeAllViews()
            if (simMarks.isNotEmpty()) {
                simChipsWrap.visibility = View.VISIBLE
                simMarks.forEachIndexed { idx, (mk, wt) ->
                    val chip = markPill("+$mk", mk, false, wt)
                    chip.setOnClickListener {
                        haptic(it)
                        simMarks.removeAt(idx)
                        updateCalc()
                    }
                    simChipsRow.addView(chip, LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { rightMargin = dp(6) })
                }
                val clearChip = TextView(act).apply {
                    text = "Сброс"
                    textSize = 11.5f
                    setTextColor(pal.muted)
                    background = pal.box(pal.badgeBg, pal.border, 9f, density)
                    setPadding(dp(10), dp(5), dp(10), dp(5))
                    setOnClickListener { haptic(it); simMarks.clear(); updateCalc() }
                }
                simChipsRow.addView(clearChip)
            } else {
                simChipsWrap.visibility = View.GONE
            }
        }

        // Выбор веса виртуальной оценки (1..50: поле ввода + интерактивная шкала + быстрые кнопки)
        var syncingWeight = false
        val wHead = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        wHead.addView(TextView(act).apply {
            text = "Вес оценки (1–50)"
            textSize = 12f
            setTextColor(pal.muted)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val weightEdit = EditText(act).apply {
            setText(simWeight.toString())
            textSize = 13.5f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setTextColor(pal.text)
            gravity = Gravity.CENTER
            inputType = InputType.TYPE_CLASS_NUMBER
            imeOptions = EditorInfo.IME_ACTION_DONE
            filters = arrayOf(InputFilter.LengthFilter(2))
            background = pal.box(pal.badgeBg, pal.border, 9f, density)
            setPadding(dp(8), dp(4), dp(8), dp(4))
            setSelectAllOnFocus(true)
        }
        wHead.addView(weightEdit, LinearLayout.LayoutParams(dp(58), dp(32)))
        card.addView(wHead, lpMatchWrap(bottom = dp(6)))

        val weightSeek = SeekBar(act).apply {
            max = 49 // 0..49 -> вес 1..50
            progress = (simWeight - 1).coerceIn(0, 49)
            progressTintList = ColorStateList.valueOf(pal.accent)
            thumbTintList = ColorStateList.valueOf(pal.accent)
            progressBackgroundTintList = ColorStateList.valueOf(pal.track)
        }
        card.addView(weightSeek, lpMatchWrap(bottom = dp(2)))

        val ticksRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(4), 0, dp(4), 0)
        }
        listOf("1", "10", "25", "50").forEachIndexed { idx, lbl ->
            ticksRow.addView(TextView(act).apply {
                text = lbl
                textSize = 10f
                typeface = Typeface.MONOSPACE
                setTextColor(pal.dim)
                gravity = when (idx) {
                    0 -> Gravity.START
                    3 -> Gravity.END
                    else -> Gravity.CENTER
                }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        card.addView(ticksRow, lpMatchWrap(bottom = dp(8)))

        val wRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val weights = listOf(10, 20, 30, 40, 50)
        val wBtns = ArrayList<Pair<Int, TextView>>()
        fun updateWBtns() {
            for ((wv, tv) in wBtns) {
                val on = wv == simWeight
                tv.background = if (on) pal.primaryBtnBg(9f, density) else pal.box(pal.badgeBg, pal.border, 9f, density)
                tv.setTextColor(if (on) pal.primaryFg else pal.text2)
                tv.typeface = Typeface.create(Typeface.MONOSPACE, if (on) Typeface.BOLD else Typeface.NORMAL)
            }
        }
        fun applySimWeight(raw: Int, fromEdit: Boolean = false, fromSeek: Boolean = false) {
            val w = raw.coerceIn(1, 50)
            simWeight = w
            syncingWeight = true
            try {
                if (!fromSeek && weightSeek.progress != w - 1) weightSeek.progress = w - 1
                if (!fromEdit && weightEdit.text.toString() != w.toString()) {
                    weightEdit.setText(w.toString())
                    weightEdit.setSelection(weightEdit.text.length)
                }
            } finally {
                syncingWeight = false
            }
            updateWBtns()
            updateCalc()
        }
        weightSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (syncingWeight) return
                applySimWeight(progress + 1, fromEdit = false, fromSeek = true)
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {
                sb?.let { haptic(it) }
            }
        })
        weightEdit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(cs: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(cs: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(ed: Editable?) {
                if (syncingWeight) return
                val raw = ed?.toString()?.trim()?.toIntOrNull() ?: return
                val clamped = raw.coerceIn(1, 50)
                if (raw > 50 || raw < 1) {
                    syncingWeight = true
                    val txt = clamped.toString()
                    weightEdit.setText(txt)
                    weightEdit.setSelection(txt.length)
                    syncingWeight = false
                }
                applySimWeight(clamped, fromEdit = true, fromSeek = false)
            }
        })
        weightEdit.setOnFocusChangeListener { _, hasFocus ->
            if (!hasFocus && weightEdit.text.toString().trim().toIntOrNull() == null) {
                applySimWeight(simWeight, fromEdit = false, fromSeek = false)
            }
        }
        weights.forEachIndexed { idx, wv ->
            val tv = TextView(act).apply {
                text = wv.toString()
                textSize = 12f
                gravity = Gravity.CENTER
                includeFontPadding = false
                setPadding(dp(4), dp(7), dp(4), dp(7))
                setOnClickListener { haptic(it); applySimWeight(wv) }
            }
            wBtns.add(wv to tv)
            wRow.addView(tv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (idx < weights.lastIndex) rightMargin = dp(5)
            })
        }
        updateWBtns()
        card.addView(wRow, lpMatchWrap(bottom = dp(10)))

        // Кнопки симулятора +5 / +4 / +3 / +2
        val addRow = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        listOf(5, 4, 3, 2).forEachIndexed { idx, mk ->
            val col = gradeColor(mk.toDouble())
            val btn = TextView(act).apply {
                text = "+$mk"
                textSize = 16f
                gravity = Gravity.CENTER
                setTextColor(gradeTextColor(col))
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                background = pal.ripple(pal.box(alphaCol(col, if (pal.light) 0x22 else 0x2C), alphaCol(col, 0x78), 13f, density))
                setPadding(0, dp(10), 0, dp(10))
                setOnClickListener {
                    haptic(it)
                    if (simMarks.size < 20) {
                        simMarks.add(mk to simWeight)
                        updateCalc()
                    }
                }
            }
            attachPressScale(btn)
            addRow.addView(btn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (idx < 3) rightMargin = dp(7)
            })
        }
        card.addView(addRow, lpMatchWrap(bottom = dp(14)))
        updateCalc()

        // История реальных оценок предмета
        card.addView(TextView(act).apply {
            text = "Все оценки (${s.marks.size})"
            textSize = 12.5f
            setTextColor(pal.muted)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }, lpMatchWrap(bottom = dp(8)))

        val scroll = ScrollView(act).apply { isVerticalScrollBarEnabled = true }
        val hist = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        if (s.marks.isEmpty()) {
            hist.addView(TextView(act).apply {
                text = "Оценок по этому предмету пока нет"
                textSize = 13f
                setTextColor(pal.muted)
                gravity = Gravity.CENTER
                setPadding(0, dp(14), 0, dp(14))
            })
        } else {
            for (m in s.marks) {
                val row = LinearLayout(act).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = pal.box(pal.badgeBg, pal.borderSoft, 13f, density)
                    setPadding(dp(11), dp(9), dp(11), dp(9))
                }
                val info = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
                info.addView(TextView(act).apply {
                    text = m.title.ifBlank { m.typeName }
                    textSize = 13f
                    setTextColor(pal.text)
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                })
                val sub = buildString {
                    append(fmtShortDate(m.dateIso))
                    append(" · ")
                    append(m.typeName)
                    if (m.weight > 0) append(" · вес ${m.weight}")
                    else if (m.numericMark != null || m.isDuty) append(" · вес 0 (не учит.)")
                    if (m.isDuty && m.numericMark == null) {
                        append(if (m.dateIso.isBlank() || m.dateIso < todayIso) " · долг" else " · срок не истёк")
                    }
                    if (m.comment.isNotBlank()) append("\n«${m.comment}»")
                }
                info.addView(TextView(act).apply {
                    text = sub
                    textSize = 11.5f
                    setTextColor(pal.muted)
                    setPadding(0, dp(2), 0, 0)
                })
                row.addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    rightMargin = dp(8)
                })
                row.addView(markPill(m.markText, m.numericMark, m.isDuty, m.weight, big = true))
                hist.addView(row, lpMatchWrap(bottom = dp(6)))
            }
        }
        scroll.addView(hist)
        card.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(250)))

        dlg.setContentView(card)
        dlg.window?.setLayout(UiKit.dialogWidthPx(act, 0.93f), ViewGroup.LayoutParams.WRAP_CONTENT)
        dlg.show()
    }

    // =========================================================================
    // 3. ВКЛАДКА «ДНЕВНИК» (НЕДЕЛИ, ДОМАШНИЕ ЗАДАНИЯ И ОЦЕНКИ ПО ДНЯМ)
    // =========================================================================
    fun buildDiaryTab(snap: SgoSnapshot, weekStart: LocalDate, weekDaysOverride: List<SgoDay>?, isWeekLoading: Boolean): View {
        val root = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = lpMatchWrap()
        }
        if (snap.isDemo) root.addView(buildDemoBanner(), lpMatchWrap(bottom = dp(12)))

        val weekEnd = weekStart.plusDays(6)
        val thisMon = LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val isThisWeek = weekStart == thisMon

        // Переключатель недель
        val nav = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = pal.box(cardFill, pal.border, 16f, density)
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        val prevBtn = FrameLayout(act).apply {
            background = pal.ripple(pal.box(pal.badgeBg, pal.border, 11f, density))
            addView(iconView(R.drawable.ic_chevron_left, 18, pal.accent).apply {
                layoutParams = FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER)
            })
            setOnClickListener { haptic(it); onSelectWeek(weekStart.minusWeeks(1)) }
        }
        val nextBtn = FrameLayout(act).apply {
            background = pal.ripple(pal.box(pal.badgeBg, pal.border, 11f, density))
            addView(iconView(R.drawable.ic_chevron_right, 18, pal.accent).apply {
                layoutParams = FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER)
            })
            setOnClickListener { haptic(it); onSelectWeek(weekStart.plusWeeks(1)) }
        }
        val mid = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setOnClickListener {
                if (!isThisWeek) { haptic(it); onSelectWeek(thisMon) }
            }
        }
        val rangeTxt = "${weekStart.dayOfMonth} ${monthsShort[weekStart.monthValue - 1]} – ${weekEnd.dayOfMonth} ${monthsShort[weekEnd.monthValue - 1]}"
        mid.addView(TextView(act).apply {
            text = rangeTxt
            textSize = 14.5f
            setTextColor(pal.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        })
        mid.addView(TextView(act).apply {
            text = when {
                isThisWeek -> "Эта неделя"
                weekStart == thisMon.minusWeeks(1) -> "Прошлая неделя · тап → сегодня"
                weekStart == thisMon.plusWeeks(1) -> "Следующая неделя · тап → сегодня"
                else -> "Нажмите, чтобы вернуться к текущей"
            }
            textSize = 11f
            setTextColor(if (isThisWeek) pal.accent else pal.muted)
            setPadding(0, dp(2), 0, 0)
        })

        nav.addView(prevBtn, LinearLayout.LayoutParams(dp(38), dp(38)))
        nav.addView(mid, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        nav.addView(nextBtn, LinearLayout.LayoutParams(dp(38), dp(38)))
        root.addView(nav, lpMatchWrap(bottom = dp(12)))

        if (isWeekLoading) {
            root.addView(buildEmptyBox("Загружаем дневник за выбранную неделю…"), lpMatchWrap())
            return root
        }

        val startIso = weekStart.format(DateTimeFormatter.ISO_LOCAL_DATE)
        val endIso = weekEnd.format(DateTimeFormatter.ISO_LOCAL_DATE)
        val daysInWeek = (weekDaysOverride ?: snap.days.filter { it.dateIso in startIso..endIso })
            .filter { it.lessons.isNotEmpty() }
            .sortedBy { it.dateIso }

        if (daysInWeek.isEmpty()) {
            root.addView(buildEmptyBox("За эту неделю в Сетевом городе занятий и заданий нет", showRefreshBtn = !snap.isDemo), lpMatchWrap())
            return root
        }

        val todayIso = LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE)
        for (d in daysInWeek) {
            val (wd, dt) = fmtDayTitle(d.dateIso)
            val dHead = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            dHead.addView(TextView(act).apply {
                text = "$wd · $dt"
                textSize = 14.5f
                setTextColor(if (d.dateIso == todayIso) pal.accent else pal.text)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            if (d.dateIso == todayIso) {
                dHead.addView(TextView(act).apply {
                    text = "сегодня"
                    textSize = 11f
                    setTextColor(pal.accent)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    background = pal.pillBg(density)
                    setPadding(dp(9), dp(3), dp(9), dp(3))
                })
            }
            root.addView(dHead, lpMatchWrap(top = dp(4), bottom = dp(7)))

            for (l in d.lessons) {
                val resolvedAtt = snap.attendanceForLesson(l.subject, d.dateIso, l.attendance)
                root.addView(buildDiaryLessonCard(l, snap.isDemo, resolvedAtt), lpMatchWrap(bottom = dp(8)))
            }
        }
        return root
    }

    private fun buildDiaryLessonCard(l: SgoLesson, isDemo: Boolean, resolvedAtt: String = l.attendance): View {
        val card = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = pal.box(cardFill, pal.border, 16f, density)
            setPadding(dp(12), dp(11), dp(12), dp(11))
            elevation = dp(2).toFloat()
        }

        val top = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        top.addView(TextView(act).apply {
            text = l.number.toString()
            textSize = 13.5f
            gravity = Gravity.CENTER
            setTextColor(pal.accent)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            background = pal.box(pal.badgeBg, pal.border, 10f, density)
        }, LinearLayout.LayoutParams(dp(30), dp(30)))

        val mid = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), 0, dp(6), 0)
        }
        mid.addView(TextView(act).apply {
            text = l.subject
            textSize = 14.5f
            setTextColor(pal.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        val sub = buildString {
            if (l.startTime.isNotBlank()) {
                append(l.startTime)
                if (l.endTime.isNotBlank()) append("–${l.endTime}")
            }
            if (l.room.isNotBlank()) {
                if (isNotEmpty()) append(" · ")
                append("каб. ${l.room}")
            }
        }
        if (sub.isNotBlank()) {
            mid.addView(TextView(act).apply {
                text = sub
                textSize = 11.5f
                setTextColor(pal.muted)
                setPadding(0, dp(2), 0, 0)
            })
        }
        top.addView(mid, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val attText = resolvedAtt.ifBlank { l.attendance }
        if (attText.isNotBlank()) {
            top.addView(markPill(attText, null, false))
        }
        card.addView(top, lpMatchWrap())

        // Домашние задания и работы по уроку
        for (a in l.assignments) {
            val aRow = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = pal.ripple(pal.box(pal.badgeBg, pal.borderSoft, 12f, density))
                setPadding(dp(10), dp(8), dp(10), dp(8))
                isClickable = true
                isFocusable = true
            }
            val typeTag = TextView(act).apply {
                text = a.typeAbbr.ifBlank { "ДЗ" }
                textSize = 10.5f
                setTextColor(pal.accent)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                background = pal.pillBg(density)
                setPadding(dp(7), dp(3), dp(7), dp(3))
            }
            aRow.addView(typeTag, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                rightMargin = dp(8)
            })

            val txtCol = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
            txtCol.addView(TextView(act).apply {
                text = a.title.ifBlank { a.typeName }
                textSize = 12.5f
                setTextColor(pal.text)
                maxLines = 3
                ellipsize = TextUtils.TruncateAt.END
            })
            if (a.comment.isNotBlank()) {
                txtCol.addView(TextView(act).apply {
                    text = "Комментарий: ${a.comment}"
                    textSize = 11f
                    setTextColor(pal.muted)
                    setPadding(0, dp(2), 0, 0)
                })
            }
            aRow.addView(txtCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

            if (a.markText != null || a.isDuty) {
                aRow.addView(
                    markPill(a.markText ?: "•", a.numericMark, a.isDuty, a.weight),
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        leftMargin = dp(8)
                    }
                )
            }
            aRow.setOnClickListener {
                haptic(it)
                showAssignmentDetailDialog(l.subject, a, isDemo)
            }
            card.addView(aRow, lpMatchWrap(top = dp(7)))
        }
        return card
    }

    private fun showAssignmentDetailDialog(subject: String, a: SgoAssignment, isDemo: Boolean) {
        val dlg = Dialog(act)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dlg.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val modalBg = pal.modalSurface
        val card = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = pal.box(modalBg, pal.border, 22f, density)
            setPadding(dp(18), dp(16), dp(18), dp(16))
        }
        card.addView(TextView(act).apply {
            text = subject
            textSize = 16.5f
            setTextColor(pal.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }, lpMatchWrap(bottom = dp(4)))
        val initWeight = if (a.weight >= 0) a.weight else 10
        val metaTv = TextView(act).apply {
            text = "${a.typeName} · срок ${fmtShortDate(a.dueDateIso)} · вес $initWeight"
            textSize = 12f
            setTextColor(pal.accent)
        }
        card.addView(metaTv, lpMatchWrap(bottom = dp(12)))

        val bodyTv = TextView(act).apply {
            text = a.title.ifBlank { "Без описания" }
            textSize = 14f
            setTextColor(pal.text)
            setLineSpacing(dp(2).toFloat(), 1f)
        }
        card.addView(bodyTv, lpMatchWrap(bottom = dp(10)))

        val extraHost = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        card.addView(extraHost, lpMatchWrap(bottom = dp(12)))

        if (!isDemo && a.id > 0) {
            val loadingTv = TextView(act).apply {
                text = "Загружаем подробности и файлы…"
                textSize = 11.5f
                setTextColor(pal.muted)
            }
            extraHost.addView(loadingTv)
            Thread {
                val det = try { NetSchoolApi.fetchAssignmentDetail(act, a.id) } catch (_: Exception) { null }
                act.runOnUiThread {
                    if (!dlg.isShowing) return@runOnUiThread
                    extraHost.removeAllViews()
                    if (det != null) {
                        metaTv.text = "${det.typeName.ifBlank { a.typeName }} · срок ${fmtShortDate(det.dueDateIso.ifBlank { a.dueDateIso })} · вес ${det.weight}"
                        if (det.description.isNotBlank() && det.description != a.title) {
                            extraHost.addView(TextView(act).apply {
                                text = det.description
                                textSize = 13f
                                setTextColor(pal.text2)
                                setPadding(0, 0, 0, dp(6))
                            })
                        }
                        if (det.teacher.isNotBlank()) {
                            extraHost.addView(TextView(act).apply {
                                text = "Преподаватель: ${det.teacher}"
                                textSize = 12f
                                setTextColor(pal.muted)
                            })
                        }
                        if (det.attachments.isNotEmpty()) {
                            extraHost.addView(TextView(act).apply {
                                text = "Вложения: " + det.attachments.joinToString(", ") { it.second }
                                textSize = 12f
                                setTextColor(pal.accent)
                                setPadding(0, dp(4), 0, 0)
                            })
                        }
                    }
                }
            }.start()
        }

        val okBtn = TextView(act).apply {
            text = "Понятно"
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(pal.onAccent)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            background = pal.grad(13f, density)
            setPadding(0, dp(11), 0, dp(11))
            setOnClickListener { dlg.dismiss() }
        }
        card.addView(okBtn, lpMatchWrap())

        dlg.setContentView(card)
        dlg.window?.setLayout(UiKit.dialogWidthPx(act, 0.90f), ViewGroup.LayoutParams.WRAP_CONTENT)
        dlg.show()
    }

    // =========================================================================
    // 4. ДОЛГИ И ПОСЕЩАЕМОСТЬ (ОТКРЫВАЕТСЯ ПО ТАПУ НА ПЛАШКУ «ДОЛГОВ» В ОЦЕНКАХ)
    // =========================================================================
    private fun showDebtsDialog(snap: SgoSnapshot) {
        UiKit.hideKeyboard(act)
        val dlg = Dialog(act)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dlg.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val card = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = pal.box(pal.modalSurface, pal.border, 22f, density)
            setPadding(dp(18), dp(16), dp(18), dp(16))
        }
        val head = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(TextView(act).apply {
            text = "Долги и посещаемость"
            textSize = 17f
            setTextColor(pal.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val closeBtn = TextView(act).apply {
            text = "×"
            textSize = 20f
            setTextColor(pal.muted)
            gravity = Gravity.CENTER
            background = pal.box(pal.badgeBg, pal.border, 10f, density)
            setOnClickListener { dlg.dismiss() }
        }
        head.addView(closeBtn, LinearLayout.LayoutParams(dp(32), dp(32)).apply { leftMargin = dp(8) })
        card.addView(head, lpMatchWrap(bottom = dp(12)))

        val scroll = ScrollView(act).apply { isVerticalScrollBarEnabled = true }
        scroll.addView(buildDebtsTab(snap))
        val maxH = (act.resources.displayMetrics.heightPixels * 0.68f).toInt()
        card.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        dlg.setContentView(card)
        val dlgW = UiKit.dialogWidthPx(act, 0.93f)
        dlg.window?.setLayout(dlgW, ViewGroup.LayoutParams.WRAP_CONTENT)
        card.post {
            if (card.height > maxH) {
                val lp = scroll.layoutParams
                lp.height = (maxH - head.height - dp(44)).coerceAtLeast(dp(200))
                scroll.layoutParams = lp
                dlg.window?.setLayout(dlgW, maxH)
            }
        }
        dlg.show()
    }

    fun buildDebtsTab(snap: SgoSnapshot): View {
        val root = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = lpMatchWrap()
        }
        if (snap.isDemo) root.addView(buildDemoBanner(), lpMatchWrap(bottom = dp(12)))

        val debts = snap.allDebts()
        if (debts.isEmpty()) {
            val okCol = Color.parseColor("#10B981")
            val okCard = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                background = pal.box(alphaCol(okCol, if (pal.light) 0x1A else 0x24), alphaCol(okCol, 0x68), 18f, density)
                setPadding(dp(20), dp(24), dp(20), dp(24))
            }
            okCard.addView(iconView(R.drawable.ic_check, 32, gradeTextColor(okCol)))
            okCard.addView(TextView(act).apply {
                text = "Долгов нет"
                textSize = 16.5f
                setTextColor(gradeTextColor(okCol))
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setPadding(0, dp(10), 0, dp(4))
            })
            okCard.addView(TextView(act).apply {
                text = "Все обязательные работы сданы вовремя"
                textSize = 13f
                setTextColor(pal.text2)
                gravity = Gravity.CENTER
            })
            root.addView(okCard, lpMatchWrap(bottom = dp(14)))
        } else {
            root.addView(TextView(act).apply {
                text = "Несданные работы и «точки» (${debts.size})"
                textSize = 13.5f
                setTextColor(gradeTextColor(Color.parseColor("#F43F5E")))
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            }, lpMatchWrap(bottom = dp(8)))

            val rose = Color.parseColor("#F43F5E")
            for (o in debts) {
                val box = LinearLayout(act).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = pal.box(cardFill, alphaCol(rose, 0x66), 16f, density)
                    setPadding(dp(13), dp(11), dp(13), dp(11))
                }
                box.addView(markPill(o.typeAbbr.ifBlank { "•" }, null, true, o.weight))
                val col = LinearLayout(act).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(11), 0, 0, 0)
                }
                col.addView(TextView(act).apply {
                    text = o.subject
                    textSize = 14.5f
                    setTextColor(pal.text)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                })
                col.addView(TextView(act).apply {
                    text = o.title
                    textSize = 12.5f
                    setTextColor(pal.text2)
                    setPadding(0, dp(2), 0, 0)
                })
                if (o.dueDateIso.isNotBlank()) {
                    col.addView(TextView(act).apply {
                        text = "${o.typeName} · срок ${fmtShortDate(o.dueDateIso)}" + if (o.weight > 0) " · вес ${o.weight}" else ""
                        textSize = 11.5f
                        setTextColor(gradeTextColor(rose))
                        setPadding(0, dp(3), 0, 0)
                    })
                }
                box.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                root.addView(box, lpMatchWrap(bottom = dp(8)))
            }
        }

        // Пропуски (если есть)
        val abs = snap.absences()
        root.addView(TextView(act).apply {
            text = "Посещаемость (${abs.size})"
            textSize = 13.5f
            setTextColor(pal.text2)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }, lpMatchWrap(top = dp(6), bottom = dp(8)))

        if (abs.isEmpty()) {
            root.addView(buildEmptyBox("Пропусков за загруженный период не отмечено"), lpMatchWrap())
        } else {
            for (a in abs.take(25)) {
                val row = LinearLayout(act).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = pal.box(cardFill, pal.border, 14f, density)
                    setPadding(dp(12), dp(9), dp(12), dp(9))
                }
                row.addView(markPill(a.markText, null, false))
                val c = LinearLayout(act).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(10), 0, 0, 0)
                }
                c.addView(TextView(act).apply {
                    text = a.subject
                    textSize = 13.5f
                    setTextColor(pal.text)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                })
                c.addView(TextView(act).apply {
                    text = fmtShortDate(a.dateIso)
                    textSize = 11.5f
                    setTextColor(pal.muted)
                })
                row.addView(c, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                root.addView(row, lpMatchWrap(bottom = dp(6)))
            }
        }
        return root
    }

    // =========================================================================
    // 5. ВКЛАДКА «ЛЕНТА» (АККАУНТ, ОБЪЯВЛЕНИЯ КОЛЛЕДЖА И ПОЧТА СГО)
    // =========================================================================
    fun buildFeedTab(snap: SgoSnapshot): View {
        val root = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = lpMatchWrap()
        }

        // Карточка профиля студента
        val prof = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = pal.box(cardFill, pal.border, 18f, density)
            setPadding(dp(15), dp(14), dp(15), dp(14))
        }
        val pTop = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val av = FrameLayout(act).apply {
            background = pal.grad(14f, density, diag = true)
            addView(iconView(R.drawable.ic_user, 22, pal.onAccent).apply {
                layoutParams = FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER)
            })
        }
        pTop.addView(av, LinearLayout.LayoutParams(dp(44), dp(44)))
        val pTxt = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, 0, 0)
        }
        pTxt.addView(TextView(act).apply {
            text = snap.studentName
            textSize = 15.5f
            setTextColor(pal.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        })
        val syncStr = if (snap.updatedAt > 0L) SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(Date(snap.updatedAt)) else "—"
        pTxt.addView(TextView(act).apply {
            text = listOf(snap.schoolName, snap.className, "обн. $syncStr").filter { it.isNotBlank() }.joinToString(" · ")
            textSize = 12f
            setTextColor(pal.muted)
            setPadding(0, dp(2), 0, 0)
        })
        pTop.addView(pTxt, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        prof.addView(pTop, lpMatchWrap(bottom = dp(12)))

        val pBtns = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        val portalBtn = TextView(act).apply {
            text = "Открыть poo.susu.ru"
            textSize = 12.5f
            gravity = Gravity.CENTER
            setTextColor(pal.accent)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            background = pal.ripple(pal.box(pal.badgeBg, pal.border, 12f, density))
            setPadding(dp(10), dp(10), dp(10), dp(10))
            setOnClickListener { haptic(it); openPortalInBrowser() }
        }
        val exitBtn = TextView(act).apply {
            text = if (snap.isDemo) "Войти в аккаунт" else "Выйти"
            textSize = 12.5f
            gravity = Gravity.CENTER
            val exitCol = if (snap.isDemo) pal.onAccent else gradeTextColor(Color.parseColor("#F43F5E"))
            setTextColor(exitCol)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            background = if (snap.isDemo) pal.ripple(pal.grad(12f, density))
            else pal.ripple(pal.box(alphaCol(Color.parseColor("#F43F5E"), 0x20), alphaCol(Color.parseColor("#F43F5E"), 0x60), 12f, density))
            setPadding(dp(10), dp(10), dp(10), dp(10))
            setOnClickListener { haptic(it); onExitDemoOrLogout() }
        }
        pBtns.addView(portalBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.15f).apply { rightMargin = dp(8) })
        pBtns.addView(exitBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.85f))
        prof.addView(pBtns, lpMatchWrap())
        root.addView(prof, lpMatchWrap(bottom = dp(14)))

        // Объявления колледжа
        root.addView(TextView(act).apply {
            text = "Объявления колледжа (${snap.announcements.size})"
            textSize = 13.5f
            setTextColor(pal.text2)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }, lpMatchWrap(bottom = dp(8)))

        if (snap.announcements.isEmpty()) {
            root.addView(buildEmptyBox("Объявлений пока нет"), lpMatchWrap(bottom = dp(12)))
        } else {
            for (a in snap.announcements) {
                val card = LinearLayout(act).apply {
                    orientation = LinearLayout.VERTICAL
                    background = pal.box(cardFill, pal.border, 16f, density)
                    setPadding(dp(14), dp(12), dp(14), dp(12))
                }
                card.addView(TextView(act).apply {
                    text = a.title
                    textSize = 14.5f
                    setTextColor(pal.text)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                })
                val meta = listOf(a.author, fmtShortDate(a.dateIso)).filter { it.isNotBlank() }.joinToString(" · ")
                if (meta.isNotBlank()) {
                    card.addView(TextView(act).apply {
                        text = meta
                        textSize = 11.5f
                        setTextColor(pal.accent)
                        setPadding(0, dp(2), 0, dp(6))
                    })
                }
                if (a.content.isNotBlank()) {
                    card.addView(TextView(act).apply {
                        text = a.content
                        textSize = 13f
                        setTextColor(pal.text2)
                        setLineSpacing(dp(2).toFloat(), 1f)
                    })
                }
                root.addView(card, lpMatchWrap(bottom = dp(9)))
            }
        }

        // Сообщения (почта СГО), если есть
        if (snap.mails.isNotEmpty()) {
            root.addView(TextView(act).apply {
                text = "Сообщения Сетевого города (${snap.mails.size})"
                textSize = 13.5f
                setTextColor(pal.text2)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            }, lpMatchWrap(top = dp(6), bottom = dp(8)))

            for (m in snap.mails) {
                val box = LinearLayout(act).apply {
                    orientation = LinearLayout.VERTICAL
                    background = pal.box(cardFill, if (m.unread) pal.accentAlpha(0x70) else pal.border, 14f, density)
                    setPadding(dp(13), dp(10), dp(13), dp(10))
                }
                box.addView(TextView(act).apply {
                    text = (if (m.unread) "● " else "") + m.subject
                    textSize = 13.5f
                    setTextColor(pal.text)
                    typeface = Typeface.create("sans-serif-medium", if (m.unread) Typeface.BOLD else Typeface.NORMAL)
                })
                box.addView(TextView(act).apply {
                    text = listOf(m.author, fmtShortDate(m.dateIso)).filter { it.isNotBlank() }.joinToString(" · ")
                    textSize = 11.5f
                    setTextColor(pal.muted)
                    setPadding(0, dp(2), 0, 0)
                })
                root.addView(box, lpMatchWrap(bottom = dp(7)))
            }
        }
        return root
    }

    private fun buildDemoBanner(): View {
        val row = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = pal.pillBg(density)
            setPadding(dp(12), dp(8), dp(10), dp(8))
        }
        row.addView(iconView(R.drawable.ic_sparkles, 15, pal.accent))
        row.addView(TextView(act).apply {
            text = "Демо-режим · пример интерфейса"
            textSize = 12f
            setTextColor(pal.text)
            setPadding(dp(7), 0, dp(6), 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val btn = TextView(act).apply {
            text = "Войти"
            textSize = 12f
            setTextColor(pal.onAccent)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            background = pal.grad(99f, density)
            setPadding(dp(11), dp(5), dp(11), dp(5))
            setOnClickListener { haptic(it); onExitDemoOrLogout() }
        }
        row.addView(btn)
        return row
    }

    private fun buildEmptyBox(msg: String, showRefreshBtn: Boolean = false): View {
        val box = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = pal.box(cardFill, pal.border, 16f, density)
            setPadding(dp(16), dp(18), dp(16), dp(16))
        }
        val sub = if (showRefreshBtn) "Нажмите «Обновить» или потяните экран вниз" else ""
        box.addView(UiKit.buildEmptyState(act, pal, Color.TRANSPARENT, R.drawable.ic_graduation, msg, sub), lpMatchWrap())
        if (showRefreshBtn) {
            val btn = TextView(act).apply {
                text = "Обновить Сетевой город"
                textSize = 13f
                gravity = Gravity.CENTER
                setTextColor(pal.onAccent)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                background = pal.ripple(pal.grad(12f, density))
                setPadding(dp(18), dp(10), dp(18), dp(10))
                setOnClickListener { haptic(it); onRefresh() }
            }
            box.addView(btn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
        }
        return box
    }
}

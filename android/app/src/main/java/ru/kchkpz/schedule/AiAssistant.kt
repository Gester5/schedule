package ru.kchkpz.schedule

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.time.LocalTime

data class AiChatMsg(val role: String, val content: String, val modelLabel: String = "")

/**
 * Нативный ИИ-помощник v2.6.0:
 * - Полный контекст приложения: расписание на 7 дней, текущая пара, ДЗ из дневника СГО, долги («точки»), оценки с весами, заметки, личные дела и объявления.
 * - Флагман 550B: NVIDIA Nemotron 3 Ultra 550B (OpenRouter :free / NVIDIA NIM, через Cloudflare Worker без VPN).
 * - Встроенная бесплатная база без ключа: Qwen 3.8 27B → Gemma 4 26B → GLM-4.7 Flash → Llama 3.3 70B.
 */
class AiAssistantUi(
    private val act: Activity,
    private val getPal: () -> Palette,
    private val getSgoSnap: () -> SgoSnapshot?,
    private val haptic: (View) -> Unit,
    private val onStateChanged: () -> Unit,
    private val onScrollBottom: () -> Unit
) {
    companion object {
        private const val AI_ENDPOINT = "https://chkpz-schedule-worker.chkpz-schedule.workers.dev/ai/chat"
        private const val PREFS = "chkpz_ai_prefs"
        private const val KEY_HISTORY = "history_v1"
        private const val KEY_API_KEY = "user_api_key"
        private const val KEY_MODEL_PREF = "model_pref"

        val MODEL_OPTIONS = listOf(
            "auto" to "Авто (550B / Qwen 3.8)",
            "nemotron550" to "Nemotron 550B",
            "qwen38" to "Qwen 3.8 27B",
            "gemma4" to "Gemma 4 26B",
            "glm47" to "GLM-4.7 Flash",
            "llama33" to "Llama 3.3 70B"
        )
    }

    val messages = ArrayList<AiChatMsg>()
    var busy: Boolean = false
        private set
    var errorMsg: String? = null
        private set
    var settingsOpen: Boolean = false
        private set

    private val density get() = act.resources.displayMetrics.density
    private fun dp(v: Int): Int = (v * density).toInt()

    init {
        loadHistory()
    }

    fun savedApiKey(): String =
        act.getSharedPreferences(PREFS, 0).getString(KEY_API_KEY, "")?.trim() ?: ""

    fun saveApiKey(key: String) {
        act.getSharedPreferences(PREFS, 0).edit().putString(KEY_API_KEY, key.trim()).apply()
    }

    fun modelPref(): String =
        act.getSharedPreferences(PREFS, 0).getString(KEY_MODEL_PREF, "auto") ?: "auto"

    fun setModelPref(pref: String) {
        act.getSharedPreferences(PREFS, 0).edit().putString(KEY_MODEL_PREF, pref).apply()
    }

    fun activeModelLabel(): String {
        val hasKey = savedApiKey().let { it.startsWith("sk-or-") || it.startsWith("nvapi-") }
        return when (modelPref()) {
            "nemotron550" -> if (hasKey) "Nemotron 3 Ultra 550B" else "Nemotron 550B (нужен ключ)"
            "qwen38" -> "Qwen 3.8 27B"
            "gemma4" -> "Gemma 4 26B"
            "glm47" -> "GLM-4.7 Flash"
            "llama33" -> "Llama 3.3 70B"
            else -> if (hasKey) "Nemotron 3 Ultra 550B" else "Qwen 3.8 27B"
        }
    }

    private fun loadHistory() {
        messages.clear()
        val raw = act.getSharedPreferences(PREFS, 0).getString(KEY_HISTORY, null) ?: return
        try {
            val arr = JSONArray(raw)
            val start = (arr.length() - 24).coerceAtLeast(0)
            for (i in start until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val role = o.optString("role", "")
                val content = o.optString("content", "").trim()
                val modelLabel = o.optString("model", "").trim()
                if ((role == "user" || role == "assistant") && content.isNotEmpty()) {
                    messages.add(AiChatMsg(role, content, modelLabel))
                }
            }
        } catch (_: Exception) {}
    }

    private fun saveHistory() {
        try {
            val arr = JSONArray()
            val tail = if (messages.size > 24) messages.subList(messages.size - 24, messages.size) else messages
            for (m in tail) {
                val obj = JSONObject().put("role", m.role).put("content", m.content)
                if (m.modelLabel.isNotBlank()) obj.put("model", m.modelLabel)
                arr.put(obj)
            }
            act.getSharedPreferences(PREFS, 0).edit().putString(KEY_HISTORY, arr.toString()).apply()
        } catch (_: Exception) {}
    }

    fun clearHistory() {
        if (busy) return
        messages.clear()
        errorMsg = null
        saveHistory()
        onStateChanged()
    }

    private fun buildContextJson(): JSONObject {
        val ctx = JSONObject()
        val grp = Repo.group(act)
        val today = LocalDate.now()
        val nowTime = LocalTime.now()
        ctx.put("group", grp)
        ctx.put("nowText", "$today (${Repo.weekdayName(today)}), ${"%02d:%02d".format(nowTime.hour, nowTime.minute)}")

        // 1) Статус текущей/следующей пары прямо сейчас
        try {
            val st = Repo.view(act).status
            if (st != null) {
                val stParts = ArrayList<String>()
                if (st.text.isNotBlank()) stParts.add(st.text)
                if (st.right.isNotBlank()) stParts.add(st.right)
                if (st.remaining.isNotBlank()) stParts.add(st.remaining)
                if (stParts.isNotEmpty()) ctx.put("currentLessonText", stParts.joinToString(" · "))
            }
        } catch (_: Exception) {}

        // 2) Полное расписание на 7 ближайших дней с временем, преподавателями, кабинетами и заметками
        try {
            val days = (Repo.loadDays(act, grp) ?: emptyList())
                .filter { !it.date.isBefore(today) && it.lessons.isNotEmpty() }
                .take(7)
            if (days.isNotEmpty()) {
                val schedStr = days.joinToString("\n") { d ->
                    val dIso = d.date.toString()
                    val wd = Repo.weekdayShort(d.date)
                    val ls = d.lessons.joinToString("; ") { l ->
                        val t = if (l.times.isNotEmpty()) " [${l.times.first()}..${l.times.last()}]" else ""
                        val rm = if (l.room.isNotBlank()) " каб.${l.room}" else ""
                        val tc = if (l.teacher.isNotBlank()) " (${l.teacher})" else ""
                        val jg = if (l.isJoint) " [${l.jointShort()}]" else ""
                        val nt = Repo.note(act, dIso, l.n, grp)
                        val ntTxt = if (nt.isNotBlank()) " {заметка: $nt}" else ""
                        "${l.n}. ${l.subject}$t$rm$tc$jg$ntTxt"
                    }
                    "$dIso ($wd): $ls"
                }
                ctx.put("scheduleText", schedStr)
            }
        } catch (_: Exception) {}

        // 3) Личные дела студента
        try {
            val todayIso = today.toString()
            val evs = Repo.allPersonalEvents(act)
                .filter { it.dateIso >= todayIso }
                .sortedWith(compareBy({ it.dateIso }, { it.minutesOfDay }))
                .take(15)
            if (evs.isNotEmpty()) {
                val evTxt = evs.joinToString("\n") { e ->
                    "${e.dateIso} ${e.timeText} — ${e.title}" + if (e.place.isNotBlank()) " (${e.place})" else ""
                }
                ctx.put("notesText", evTxt)
            }
        } catch (_: Exception) {}

        // 4) Полные данные Сетевого города: домашка, долги, оценки с весами, последние отметки и объявления
        val snap = getSgoSnap()
        if (snap != null) {
            val demoPrefix = if (snap.isDemo) "[Демо-данные СГО] " else ""
            // 4A) Домашние задания и задания из дневника
            try {
                val todayIso = today.toString()
                val hwPriority = ArrayList<String>()
                val hwOther = ArrayList<String>()
                for (d in snap.days.sortedByDescending { it.dateIso }) {
                    for (l in d.lessons) {
                        for (a in l.assignments) {
                            val title = a.title.trim()
                            if (title.isBlank() && a.comment.isBlank()) continue
                            val isHw = a.typeName.contains("Домашн", ignoreCase = true) ||
                                a.typeAbbr.equals("ДЗ", ignoreCase = true) ||
                                a.dueDateIso >= todayIso ||
                                a.markText.isNullOrBlank()
                            val due = a.dueDateIso.ifBlank { d.dateIso }
                            val mark = when {
                                !a.markText.isNullOrBlank() -> " [оценка: ${a.markText}]"
                                a.isDuty -> " [ДОЛГ •]"
                                else -> " [не сдано]"
                            }
                            val w = if (a.weight > 0) " (вес ${a.weight})" else ""
                            val cm = if (a.comment.isNotBlank()) " — комм.: ${a.comment.trim()}" else ""
                            val line = "$due · ${l.subject} (${a.typeName.ifBlank { a.typeAbbr }}): $title$w$mark$cm"
                            if (isHw) hwPriority.add(line) else hwOther.add(line)
                        }
                    }
                }
                val combinedHw = (hwPriority.take(28) + hwOther.take(10)).distinct()
                if (combinedHw.isNotEmpty()) {
                    ctx.put("homeworkText", demoPrefix + combinedHw.joinToString("\n"))
                }
            } catch (_: Exception) {}

            // 4B) Просроченные долги («точки»)
            try {
                val debts = snap.allDebts().take(25)
                if (debts.isNotEmpty()) {
                    val dt = debts.joinToString("\n") { d ->
                        val w = if (d.weight > 0) " (вес ${d.weight})" else ""
                        "${d.dueDateIso.ifBlank { "без даты" }} · ${d.subject}: ${d.title.ifBlank { d.typeName }}$w"
                    }
                    ctx.put("debtsText", demoPrefix + dt)
                }
            } catch (_: Exception) {}

            // 4C) Оценки, средний балл и последние отметки с весами
            try {
                val subs = snap.subjectSummaries().take(20)
                val gpa = snap.overallGpa()
                val debtsCnt = snap.allDebts().size
                val lines = ArrayList<String>()
                if (gpa != null) lines.add("${demoPrefix}Общий средний балл: ${"%.2f".format(gpa)}, долгов: $debtsCnt (${snap.studentName} ${snap.className})")
                for (s in subs) {
                    val avgStr = s.weightedAvg?.let { "%.2f".format(it) } ?: "—"
                    val tm = if (s.termMark.isNotBlank()) " (итог ${s.termMark})" else ""
                    val dt = if (s.dutyCount > 0) ", долгов: ${s.dutyCount}" else ""
                    val recent = s.marks.takeLast(6).joinToString(",") { m ->
                        if (m.weight > 0) "${m.markText}(в${m.weight})" else m.markText
                    }
                    lines.add("${s.subject}: ср. $avgStr$tm$dt" + if (recent.isNotBlank()) " [${recent}]" else "")
                }
                val latestMarks = snap.allMarks().filter { it.numericMark != null || it.isDuty }.take(12)
                if (latestMarks.isNotEmpty()) {
                    lines.add("Последние отметки:")
                    for (m in latestMarks) {
                        lines.add("  ${m.dateIso} · ${m.subject}: ${m.markText} (вес ${m.weight}) — ${m.title.ifBlank { m.typeName }}")
                    }
                }
                if (lines.isNotEmpty()) ctx.put("gradesText", lines.joinToString("\n"))
            } catch (_: Exception) {}

            // 4D) Объявления колледжа
            try {
                val anns = snap.announcements.take(5)
                if (anns.isNotEmpty()) {
                    val ft = anns.joinToString("\n") { a ->
                        "${a.dateIso} · ${a.title}: ${a.content.replace("\n", " ").take(160)}"
                    }
                    ctx.put("feedText", demoPrefix + ft)
                }
            } catch (_: Exception) {}
        }

        return ctx
    }

    private fun formatRichReply(raw: String): CharSequence {
        val sb = SpannableStringBuilder()
        var i = 0
        val n = raw.length
        while (i < n) {
            if (i + 1 < n && raw[i] == '*' && raw[i + 1] == '*') {
                val end = raw.indexOf("**", i + 2)
                if (end > i + 2) {
                    val start = sb.length
                    sb.append(raw, i + 2, end)
                    sb.setSpan(StyleSpan(Typeface.BOLD), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    i = end + 2
                    continue
                }
            }
            if (raw[i] == '`') {
                val end = raw.indexOf('`', i + 1)
                if (end > i + 1) {
                    val start = sb.length
                    sb.append(raw, i + 1, end)
                    sb.setSpan(TypefaceSpan("monospace"), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    i = end + 1
                    continue
                }
            }
            sb.append(raw[i])
            i++
        }
        return sb
    }

    fun sendPrompt(rawText: String) {
        val q = rawText.trim()
        if (q.isEmpty() || busy) return
        errorMsg = null
        messages.add(AiChatMsg("user", q))
        busy = true
        saveHistory()
        onStateChanged()
        onScrollBottom()

        val payload = JSONObject().apply {
            val arr = JSONArray()
            val tail = if (messages.size > 12) messages.subList(messages.size - 12, messages.size) else messages
            for (m in tail) arr.put(JSONObject().put("role", m.role).put("content", m.content))
            put("messages", arr)
            put("context", buildContextJson())
            put("modelPref", modelPref())
            val key = savedApiKey()
            if (key.isNotBlank()) put("apiKey", key)
        }.toString()

        Thread {
            var replyText: String? = null
            var replyModel = ""
            var err: String? = null
            try {
                val conn = (URL(AI_ENDPOINT).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 15_000
                    readTimeout = 60_000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                    setRequestProperty("User-Agent", "chkpz-schedule-android/2.6.0")
                    setRequestProperty("Accept", "application/json")
                }
                try {
                    val bytes = payload.toByteArray(Charsets.UTF_8)
                    conn.setFixedLengthStreamingMode(bytes.size)
                    conn.outputStream.use { it.write(bytes) }
                    val code = conn.responseCode
                    val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
                    val body = if (stream != null) BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() } else ""
                    if (code in 200..299 && body.trim().startsWith("{")) {
                        val j = JSONObject(body)
                        if (j.optBoolean("ok", false)) {
                            replyText = j.optString("reply", "").trim().ifBlank { null }
                            replyModel = j.optString("modelLabel", "").trim()
                        } else {
                            err = j.optString("error", "Ошибка ответа нейросети")
                        }
                    } else {
                        err = "Сервер ИИ вернул HTTP $code"
                    }
                } finally {
                    conn.disconnect()
                }
            } catch (e: Exception) {
                err = e.message ?: "Нет подключения к интернету"
            }

            act.runOnUiThread {
                busy = false
                if (!replyText.isNullOrBlank()) {
                    messages.add(AiChatMsg("assistant", replyText, replyModel))
                    saveHistory()
                } else {
                    errorMsg = err ?: "Не удалось получить ответ от нейросети"
                }
                if (act.isFinishing || act.isDestroyed) return@runOnUiThread
                onStateChanged()
                onScrollBottom()
            }
        }.start()
    }

    private fun buildTypingIndicator(pal: Palette): View {
        val wrap = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = pal.cardBg(if (pal.isMySchool) 20f else 15f, density)
            setPadding(dp(14), dp(11), dp(14), dp(11))
        }
        val dots = ArrayList<View>(3)
        for (i in 0 until 3) {
            val dot = View(act).apply {
                background = pal.pillDot(pal.accent, density)
                alpha = 0.35f
            }
            wrap.addView(dot, LinearLayout.LayoutParams(dp(7), dp(7)).apply {
                if (i > 0) leftMargin = dp(5)
            })
            dots.add(dot)
        }
        wrap.addView(TextView(act).apply {
            text = "Думаю над ответом…"
            textSize = 12.5f
            setTextColor(pal.muted)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(10) })

        dots.forEachIndexed { idx, v ->
            ObjectAnimator.ofFloat(v, View.ALPHA, 0.25f, 1f, 0.25f).apply {
                duration = 900L
                startDelay = idx * 170L
                repeatCount = ValueAnimator.INFINITE
                interpolator = DecelerateInterpolator()
                start()
            }
            ObjectAnimator.ofFloat(v, View.SCALE_Y, 0.75f, 1.25f, 0.75f).apply {
                duration = 900L
                startDelay = idx * 170L
                repeatCount = ValueAnimator.INFINITE
                start()
            }
        }
        return wrap
    }

    fun buildView(): View {
        val pal = getPal()
        val isNothing = pal.isMySchool
        val root = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        // Компактная строка активной модели + кнопка настройки Nemotron 550B
        val bar = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = pal.cardBg(if (isNothing) 22f else 14f, density)
            setPadding(dp(13), dp(9), dp(10), dp(9))
        }
        val dot = View(act).apply { background = pal.pillDot(if (isNothing) Color.WHITE else pal.accent, density) }
        bar.addView(dot, LinearLayout.LayoutParams(dp(7), dp(7)).apply { rightMargin = dp(8) })
        bar.addView(TextView(act).apply {
            text = if (isNothing) activeModelLabel().uppercase() else activeModelLabel()
            textSize = if (isNothing) 11f else 12.5f
            if (isNothing) letterSpacing = 0.14f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(pal.text)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val cfgBtn = TextView(act).apply {
            text = if (settingsOpen) "Скрыть" else "Модель / 550B"
            textSize = 11.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(if (settingsOpen) pal.primaryFg else pal.text)
            background = if (settingsOpen) pal.primaryBtnBg(18f, density) else pal.outlinePill(18f, density)
            setPadding(dp(11), dp(5), dp(11), dp(5))
            isClickable = true
            isFocusable = true
        }
        cfgBtn.setOnClickListener {
            haptic(cfgBtn)
            settingsOpen = !settingsOpen
            onStateChanged()
        }
        bar.addView(cfgBtn)
        root.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) })

        // Раскрываемая панель выбора модели и бесплатного ключа для Nemotron 3 Ultra 550B
        if (settingsOpen) {
            val panel = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                background = pal.cardBg(if (isNothing) 24f else 16f, density)
                setPadding(dp(14), dp(13), dp(14), dp(13))
            }
            panel.addView(TextView(act).apply {
                text = "МОДЕЛЬ ИИ"
                textSize = 10.5f
                letterSpacing = 0.16f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(pal.muted)
            })
            val hs = HorizontalScrollView(act).apply { isHorizontalScrollBarEnabled = false }
            val chipRow = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
            val curPref = modelPref()
            for ((id, label) in MODEL_OPTIONS) {
                val active = curPref == id
                val chip = TextView(act).apply {
                    text = label
                    textSize = 12.5f
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    setTextColor(if (active) pal.primaryFg else pal.text)
                    background = if (active) pal.primaryBtnBg(20f, density) else pal.outlinePill(20f, density)
                    setPadding(dp(13), dp(7), dp(13), dp(7))
                    isClickable = true
                    isFocusable = true
                }
                chip.setOnClickListener {
                    haptic(chip)
                    setModelPref(id)
                    onStateChanged()
                }
                chipRow.addView(chip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(7) })
            }
            hs.addView(chipRow)
            panel.addView(hs, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })

            panel.addView(TextView(act).apply {
                text = "NEMOTRON 3 ULTRA 550B (БЕСПЛАТНЫЙ КЛЮЧ, БЕЗ VPN)"
                textSize = 10.5f
                letterSpacing = 0.14f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(pal.muted)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(13) })

            panel.addView(TextView(act).apply {
                text = "Вставь бесплатный ключ OpenRouter (sk-or-...) или NVIDIA Build (nvapi-...) — запросы идут через твой Cloudflare Worker, работает из РФ без VPN. Без ключа сразу работает Qwen 3.8 27B."
                textSize = 11.5f
                setTextColor(pal.text2)
                setLineSpacing(dp(2).toFloat(), 1f)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4) })

            val keyRow = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val keyInp = EditText(act).apply {
                hint = "sk-or-v1-... или nvapi-..."
                setText(savedApiKey())
                setHintTextColor(pal.muted)
                setTextColor(pal.text)
                textSize = 13f
                isSingleLine = true
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                background = pal.outlinePill(14f, density)
                setPadding(dp(12), dp(9), dp(12), dp(9))
            }
            val saveBtn = TextView(act).apply {
                text = "OK"
                textSize = 13f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(pal.primaryFg)
                background = pal.primaryBtnBg(18f, density)
                setPadding(dp(16), dp(9), dp(16), dp(9))
                isClickable = true
            }
            saveBtn.setOnClickListener {
                haptic(saveBtn)
                val k = keyInp.text?.toString()?.trim() ?: ""
                saveApiKey(k)
                if (k.startsWith("sk-or-") || k.startsWith("nvapi-")) {
                    setModelPref("auto")
                    Toast.makeText(act, "Ключ сохранён · активен Nemotron 3 Ultra 550B", Toast.LENGTH_SHORT).show()
                } else if (k.isEmpty()) {
                    Toast.makeText(act, "Ключ очищен · встроенный Qwen 3.8 27B", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(act, "Ожидается ключ sk-or-... или nvapi-...", Toast.LENGTH_SHORT).show()
                }
                settingsOpen = false
                onStateChanged()
            }
            keyRow.addView(keyInp, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) })
            keyRow.addView(saveBtn)
            panel.addView(keyRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(9) })

            root.addView(panel, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) })
        }

        if (messages.isEmpty()) {
            // Приветственная карточка
            val hero = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                background = pal.cardBg(if (isNothing) 24f else 16f, density)
                setPadding(dp(16), dp(15), dp(16), dp(15))
            }
            val topRow = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val icWrap = FrameLayout(act).apply {
                background = if (isNothing) pal.primaryBtnBg(14f, density)
                else pal.box(pal.accentAlpha(if (pal.light) 0x18 else 0x24), pal.accentAlpha(0x45), 12f, density)
            }
            val ic = ImageView(act).apply {
                setImageResource(R.drawable.ic_sparkles)
                setColorFilter(if (isNothing) pal.primaryFg else pal.accent)
            }
            icWrap.addView(ic, FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
            topRow.addView(icWrap, LinearLayout.LayoutParams(dp(40), dp(40)).apply { rightMargin = dp(12) })

            val titleCol = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
            titleCol.addView(TextView(act).apply {
                text = "ИИ-помощник"
                textSize = 16f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(pal.text)
            })
            titleCol.addView(TextView(act).apply {
                text = "Видит твоё ДЗ, оценки, долги, пары и заметки"
                textSize = 12f
                setTextColor(pal.muted)
            })
            topRow.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            hero.addView(topRow)
            hero.addView(TextView(act).apply {
                text = "Решает домашку, пишет конспекты и код без нравоучений, разбирает все твои оценки и долги из Сетевого города. Выбери сценарий или напиши ниже:"
                textSize = 12.5f
                setTextColor(pal.text2)
                setLineSpacing(dp(2).toFloat(), 1f)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
            root.addView(hero, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) })

            val hasSgo = getSgoSnap() != null
            val grp = Repo.group(act)
            val prompts = listOf(
                Triple("Сделай мою домашку", if (hasSgo) "Из дневника СГО" else "Реши задания",
                    "Посмотри все мои актуальные домашние задания из дневника Сетевого города и выдай готовые решения по каждому пункту."),
                Triple("Разбери долги и оценки", if (hasSgo) "Веса и точки СГО" else "Поднять средний балл",
                    "Проанализируй мои текущие оценки с весами и просроченные долги из Сетевого города. Что нужно закрыть первым, чтобы максимально поднять средний балл?"),
                Triple("План на неделю", "Пары гр. $grp и дела",
                    "Проанализируй моё расписание на ближайшую неделю, личные дела и заметки: где самый нагруженный день и к чему готовиться заранее?"),
                Triple("Реши задачу / код", "Без лишних отказов",
                    "Помоги разобрать сложную задачу или написать лабораторную по информатике/математике. Спроси, что нужно сделать.")
            )
            for (rowIdx in 0 until 2) {
                val r = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
                for (colIdx in 0 until 2) {
                    val (h, s, q) = prompts[rowIdx * 2 + colIdx]
                    val tile = LinearLayout(act).apply {
                        orientation = LinearLayout.VERTICAL
                        background = pal.ripple(pal.cardBg(if (isNothing) 20f else 14f, density))
                        setPadding(dp(13), dp(12), dp(13), dp(12))
                        isClickable = true
                        isFocusable = true
                    }
                    tile.addView(TextView(act).apply {
                        text = h
                        textSize = 13f
                        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                        setTextColor(pal.text)
                    })
                    tile.addView(TextView(act).apply {
                        text = s
                        textSize = 11f
                        setTextColor(pal.muted)
                    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(3) })
                    tile.setOnClickListener { haptic(tile); sendPrompt(q) }
                    r.addView(tile, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (colIdx == 0) rightMargin = dp(8)
                    })
                }
                root.addView(r, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
            }
        } else {
            for (m in messages) {
                val isUser = m.role == "user"
                val row = LinearLayout(act).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = if (isUser) Gravity.END else Gravity.START
                }
                val bubble = LinearLayout(act).apply {
                    orientation = LinearLayout.VERTICAL
                    background = if (isUser) pal.primaryBtnBg(if (isNothing) 20f else 15f, density)
                    else pal.cardBg(if (isNothing) 20f else 15f, density)
                    setPadding(dp(14), dp(11), dp(14), dp(11))
                }
                bubble.addView(TextView(act).apply {
                    text = if (isUser) m.content else formatRichReply(m.content)
                    textSize = 13.5f
                    setTextColor(if (isUser) pal.primaryFg else pal.text)
                    setLineSpacing(dp(2).toFloat(), 1f)
                    setTextIsSelectable(true)
                })
                if (!isUser) {
                    val foot = LinearLayout(act).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                    }
                    foot.addView(TextView(act).apply {
                        val lbl = if (m.modelLabel.isNotBlank()) "ИИ · ${m.modelLabel}" else "ИИ-помощник"
                        text = if (isNothing) lbl.uppercase() else lbl
                        textSize = if (isNothing) 9.5f else 10.5f
                        if (isNothing) letterSpacing = 0.14f
                        setTextColor(pal.muted)
                    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    val copyBtn = TextView(act).apply {
                        text = "Копировать"
                        textSize = 11f
                        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                        setTextColor(if (isNothing) Color.WHITE else pal.accent)
                        setPadding(dp(8), dp(3), dp(2), dp(3))
                        isClickable = true
                    }
                    copyBtn.setOnClickListener {
                        val cm = act.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("AI", m.content))
                        Toast.makeText(act, "Ответ скопирован", Toast.LENGTH_SHORT).show()
                    }
                    foot.addView(copyBtn)
                    bubble.addView(foot, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
                }
                val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    if (isUser) leftMargin = dp(36) else rightMargin = dp(20)
                }
                row.addView(bubble, lp)
                root.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(9) })
            }
            if (busy) {
                root.addView(buildTypingIndicator(pal), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(9) })
            }
        }

        val err = errorMsg
        if (!err.isNullOrBlank()) {
            root.addView(TextView(act).apply {
                text = err
                textSize = 12.5f
                setTextColor(Color.parseColor(if (pal.light) "#B91C1C" else "#FCA5A5"))
                background = pal.box(Color.parseColor("#1FEF4444"), Color.parseColor("#60EF4444"), 14f, density)
                setPadding(dp(12), dp(9), dp(12), dp(9))
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(9) })
        }

        // Поле ввода и кнопка отправки
        val composer = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
            background = if (isNothing) pal.outlinePill(24f, density) else pal.box(pal.surfaceSoft, pal.border, 16f, density)
            setPadding(dp(12), dp(7), dp(7), dp(7))
        }
        val inp = EditText(act).apply {
            hint = "Спроси про ДЗ, оценки, пары или любую задачу…"
            setHintTextColor(pal.muted)
            setTextColor(pal.text)
            textSize = 14f
            background = null
            maxLines = 4
            isEnabled = !busy
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_SEND
            setPadding(dp(4), dp(7), dp(6), dp(7))
        }
        val sendBtn = FrameLayout(act).apply {
            background = pal.primaryBtnBg(if (isNothing) 19f else 12f, density)
            alpha = if (busy) 0.45f else 1f
            isClickable = !busy
            isFocusable = !busy
        }
        val sendIc = ImageView(act).apply {
            setImageResource(R.drawable.ic_navigation)
            setColorFilter(pal.primaryFg)
        }
        sendBtn.addView(sendIc, FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
        sendBtn.setOnClickListener {
            val txt = inp.text?.toString() ?: ""
            if (txt.isNotBlank() && !busy) {
                haptic(sendBtn)
                inp.setText("")
                sendPrompt(txt)
            }
        }
        inp.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                sendBtn.performClick()
                true
            } else false
        }
        composer.addView(inp, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        composer.addView(sendBtn, LinearLayout.LayoutParams(dp(38), dp(38)).apply { leftMargin = dp(6) })
        root.addView(composer, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4) })

        return root
    }
}

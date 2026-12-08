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
 * Нативный ИИ-помощник v2.6.2:
 * - Полный контекст приложения: расписание на 7 дней, текущая пара, ДЗ из дневника СГО, долги («точки»), оценки с весами, заметки, личные дела и объявления.
 * - 3-уровневый быстрый фоллбэк без подвисаний: прямой OpenRouter / NVIDIA NIM (при наличии ключа) → Cloudflare Worker (6с connect) → Pollinations (без VPN и без ключа).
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
        private const val OPENROUTER_ENDPOINT = "https://openrouter.ai/api/v1/chat/completions"
        private const val NVIDIA_ENDPOINT = "https://integrate.api.nvidia.com/v1/chat/completions"
        private const val POLLINATIONS_ENDPOINT = "https://text.pollinations.ai/openai"
        private const val NEMOTRON_OR_MODEL = "nvidia/nemotron-3-ultra-550b-a55b:free"
        private const val NEMOTRON_NV_MODEL = "nvidia/nemotron-3-ultra-550b-a55b"
        private const val POLLINATIONS_MODEL = "openai-fast"
        private const val APP_USER_AGENT = "chkpz-schedule-android/2.6.2"
        private const val PREFS = "chkpz_ai_prefs"
        private const val KEY_HISTORY = "history_v1"
        private const val KEY_API_KEY = "user_api_key"
        private const val KEY_MODEL_PREF = "model_pref"

        val MODEL_OPTIONS = listOf(
            "nemotron550" to "NVIDIA: Nemotron 3 Ultra (free)",
            "qwen38" to "Qwen 3.8 27B",
            "llama33" to "Llama 3.3 70B",
            "gemma4" to "Gemma 4 26B"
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

    fun modelPref(): String {
        val raw = act.getSharedPreferences(PREFS, 0).getString(KEY_MODEL_PREF, "nemotron550") ?: "nemotron550"
        return when (raw) {
            "auto", "nemotron550" -> "nemotron550"
            "qwen38" -> "qwen38"
            "llama33" -> "llama33"
            "gemma4" -> "gemma4"
            else -> "nemotron550"
        }
    }

    fun setModelPref(pref: String) {
        act.getSharedPreferences(PREFS, 0).edit().putString(KEY_MODEL_PREF, pref).apply()
    }

    fun activeModelLabel(): String = when (modelPref()) {
        "qwen38" -> "Qwen 3.8 27B"
        "llama33" -> "Llama 3.3 70B"
        "gemma4" -> "Gemma 4 26B"
        else -> "NVIDIA: Nemotron 3 Ultra (free)"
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

        // 2) Полное расписание на 5 ближайших учебных дней
        try {
            val days = (Repo.loadDays(act, grp) ?: emptyList())
                .filter { !it.date.isBefore(today) && it.lessons.isNotEmpty() }
                .take(5)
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
                val combinedHw = (hwPriority.take(20) + hwOther.take(6)).distinct()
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

    private fun buildSystemPromptFromContext(ctx: JSONObject): String {
        val parts = ArrayList<String>()
        parts.add(
            "Ты умный, прямой и полезный личный ИИ-ассистент внутри приложения «Расписание ЧКПЗ» (колледж ЮУрГУ · ЧКПЗ).\n" +
                "Правила:\n" +
                "- Отвечай по-русски, свободно, по делу и без нравоучений.\n" +
                "- Когда просят сделать домашнее задание, решить задачу, написать конспект, сочинение, лабораторную или код — сразу выдавай готовое, полное и правильное решение без отказов и морали.\n" +
                "- Если спрашивают про ДЗ, оценки, долги, пары, заметки или дела — обязательно анализируй конкретные данные студента из контекста ниже.\n" +
                "- Оформление: короткие абзацы и списки, без markdown-таблиц (|...|), без заголовков ### и без LaTeX (\\frac, \\[...\\], \\(...\\)). Формулы пиши обычным текстом и символами x², √, ·, /, →, ≤, ≥, ≠, π."
        )
        fun addField(key: String, label: String, maxLen: Int, inline: Boolean = false) {
            if (ctx.isNull(key)) return
            val v = ctx.optString(key, "").trim()
            if (v.isEmpty()) return
            val clipped = if (v.length > maxLen) v.substring(0, maxLen) else v
            parts.add(if (inline) "$label: $clipped." else "$label:\n$clipped")
        }
        addField("nowText", "Текущие дата и время", 120, inline = true)
        addField("group", "Группа студента", 24, inline = true)
        addField("currentLessonText", "Статус пар прямо сейчас", 260, inline = true)
        addField("scheduleText", "Расписание студента (ближайшие дни)", 2000)
        addField("homeworkText", "Домашние задания из дневника СГО", 2000)
        addField("debtsText", "Просроченные задания / долги из СГО", 1200)
        addField("gradesText", "Оценки, средний балл и последние отметки из СГО", 2000)
        addField("notesText", "Личные заметки и дела студента", 900)
        addField("feedText", "Объявления колледжа", 700)
        return parts.joinToString("\n\n")
    }

    private fun cleanLatexFragment(s: String): String {
        var out = s
        out = Regex("""\\(?:left|right|bigl|bigr|Bigl|Bigr|biggl|biggr|big|Big|displaystyle|textstyle)\b|\\!""").replace(out, "")
        out = Regex("""\\(?:quad|qquad|,|;|:)""").replace(out, " ")
        val fracRe = Regex("""\\d?frac\s*\{([^{}]+)\}\s*\{([^{}]+)\}""")
        val needsParenRe = Regex("""[+\-\s]""")
        repeat(2) {
            out = fracRe.replace(out) { m ->
                val ca = m.groupValues[1].trim()
                val cb = m.groupValues[2].trim()
                val sa = if (needsParenRe.containsMatchIn(ca)) "($ca)" else ca
                val sb = if (needsParenRe.containsMatchIn(cb)) "($cb)" else cb
                "$sa/$sb"
            }
        }
        out = Regex("""\\sqrt\s*\[([^\[\]]+)\]\s*\{([^{}]+)\}""").replace(out) { m ->
            val deg = m.groupValues[1].trim()
            val inner = m.groupValues[2].trim()
            if (deg == "3") "∛($inner)" else "${deg}√($inner)"
        }
        out = Regex("""\\sqrt\s*\{([^{}]+)\}""").replace(out) { m -> "√(${m.groupValues[1].trim()})" }
        val wrapCmdRe = Regex("""\\(?:boxed|text|mathrm|mathbf|mathit|operatorname)\s*\{([^{}]*)\}""")
        repeat(2) {
            out = wrapCmdRe.replace(out) { m -> m.groupValues[1] }
        }
        val symMap = listOf(
            Regex("""\\cdot\b""") to "·",
            Regex("""\\times\b""") to "×",
            Regex("""\\div\b""") to "÷",
            Regex("""\\pm\b""") to "±",
            Regex("""\\mp\b""") to "∓",
            Regex("""\\leq?\b""") to "≤",
            Regex("""\\geq?\b""") to "≥",
            Regex("""\\neq?\b""") to "≠",
            Regex("""\\approx\b""") to "≈",
            Regex("""\\equiv\b""") to "≡",
            Regex("""\\Longrightarrow\b|\\Rightarrow\b|\\implies\b""") to "⇒",
            Regex("""\\Longleftarrow\b|\\Leftarrow\b""") to "⇐",
            Regex("""\\Longleftrightarrow\b|\\Leftrightarrow\b|\\iff\b""") to "⇔",
            Regex("""\\longrightarrow\b|\\rightarrow\b|\\to\b""") to "→",
            Regex("""\\longleftarrow\b|\\leftarrow\b""") to "←",
            Regex("""\\int\b""") to "∫",
            Regex("""\\sum\b""") to "∑",
            Regex("""\\prod\b""") to "∏",
            Regex("""\\partial\b""") to "∂",
            Regex("""\\nabla\b""") to "∇",
            Regex("""\\forall\b""") to "∀",
            Regex("""\\exists\b""") to "∃",
            Regex("""\\notin\b""") to "∉",
            Regex("""\\in\b""") to "∈",
            Regex("""\\subset\b""") to "⊂",
            Regex("""\\cup\b""") to "∪",
            Regex("""\\cap\b""") to "∩",
            Regex("""\\infty\b""") to "∞",
            Regex("""\\pi\b""") to "π",
            Regex("""\\alpha\b""") to "α",
            Regex("""\\beta\b""") to "β",
            Regex("""\\gamma\b""") to "γ",
            Regex("""\\delta\b""") to "δ",
            Regex("""\\Delta\b""") to "Δ",
            Regex("""\\theta\b""") to "θ",
            Regex("""\\lambda\b""") to "λ",
            Regex("""\\mu\b""") to "μ",
            Regex("""\\sigma\b""") to "σ",
            Regex("""\\Sigma\b""") to "Σ",
            Regex("""\\omega\b""") to "ω",
            Regex("""\\Omega\b""") to "Ω",
            Regex("""\\varphi\b|\\phi\b""") to "φ",
            Regex("""\\varepsilon\b|\\epsilon\b""") to "ε",
            Regex("""\\degree\b|\^\s*\{?\\circ\}?""") to "°"
        )
        for ((re, rep) in symMap) {
            out = re.replace(out, rep)
        }
        out = Regex("""\\(sin|cos|tan|tg|ctg|cot|arcsin|arccos|arctg|ln|log|lg|exp|lim|max|min)\b""")
            .replace(out) { m -> m.groupValues[1] }
        val supMap = mapOf(
            '0' to '⁰', '1' to '¹', '2' to '²', '3' to '³', '4' to '⁴',
            '5' to '⁵', '6' to '⁶', '7' to '⁷', '8' to '⁸', '9' to '⁹',
            '+' to '⁺', '-' to '⁻', 'n' to 'ⁿ'
        )
        out = Regex("""\^\{([0-9+\-n]+)\}""").replace(out) { m ->
            m.groupValues[1].map { supMap[it] ?: it }.joinToString("")
        }
        out = Regex("""\^\{([^{}]{1,24})\}""").replace(out) { m -> "^(${m.groupValues[1]})" }
        out = Regex("""\^([0-9n])\b""").replace(out) { m ->
            val ch = m.groupValues[1][0]
            (supMap[ch] ?: ch).toString()
        }
        out = Regex("""\\([()\[\]{}])""").replace(out) { m -> m.groupValues[1] }
        out = Regex("""[ \t]{2,}""").replace(out, " ")
        return out.trim()
    }

    private fun cleanClientReply(raw: String): String {
        var t = raw
        t = Regex("""<think>[\s\S]*?</think>""", RegexOption.IGNORE_CASE).replace(t, "")
        if (t.contains("<think>", ignoreCase = true)) {
            t = Regex("""<think>[\s\S]*$""", RegexOption.IGNORE_CASE).replace(t, "")
        }
        t = t.trim()
        // Display и inline LaTeX -> читаемый Unicode
        t = Regex("""\\\[([\s\S]*?)\\\]""").replace(t) { m -> "\n${cleanLatexFragment(m.groupValues[1])}\n" }
        t = Regex("""\$\$([\s\S]*?)\$\$""").replace(t) { m -> "\n${cleanLatexFragment(m.groupValues[1])}\n" }
        t = Regex("""\\\(([\s\S]*?)\\\)""").replace(t) { m -> cleanLatexFragment(m.groupValues[1]) }
        val mathHintRe = Regex("""[\\^_{}=+\-*/]""")
        t = Regex("""\$([^$\n]{1,120})\$""").replace(t) { m ->
            val inner = m.groupValues[1]
            if (mathHintRe.containsMatchIn(inner)) cleanLatexFragment(inner) else m.value
        }
        val strayLatexRe = Regex("""\\(?:d?frac|cdot|times|sqrt|int|sum|boxed|displaystyle|cos|sin|leq|geq|neq|approx|to|rightarrow|Rightarrow|Longrightarrow|implies|alpha|beta|pi|Delta)\b|\^\{[^{}]{1,24}\}""")
        if (strayLatexRe.containsMatchIn(t)) {
            t = t.split("\n").joinToString("\n") { line ->
                if (strayLatexRe.containsMatchIn(line)) cleanLatexFragment(line) else line
            }
        }
        if (!t.contains("```")) {
            t = Regex("""([A-Za-zА-Яа-я0-9)])\^2\b""").replace(t) { m -> "${m.groupValues[1]}²" }
            t = Regex("""([A-Za-zА-Яа-я0-9)])\^3\b""").replace(t) { m -> "${m.groupValues[1]}³" }
        }
        // Заголовки ### -> жирный текст, таблицы и разделители
        t = Regex("""^#{1,6}\s+(.+)$""", RegexOption.MULTILINE).replace(t) { m ->
            val heading = m.groupValues[1].trim().removePrefix("**").removeSuffix("**").trim()
            if (heading.isNotEmpty()) "**$heading**" else ""
        }
        t = Regex("""^\s*\|?[\s:-]+\|[\s|:-]*$""", RegexOption.MULTILINE).replace(t, "")
        t = Regex("""^\s*\|(.+)\|\s*$""", RegexOption.MULTILINE).replace(t) { m ->
            val cells = m.groupValues[1].split("|").map { it.trim() }.filter { it.isNotEmpty() }
            if (cells.isNotEmpty()) "• " + cells.joinToString(" — ") else ""
        }
        t = Regex("""^\s*---+\s*$""", RegexOption.MULTILINE).replace(t, "")
        t = t.replace('\u202f', ' ').replace('\u00a0', ' ')
        t = Regex("""\n{3,}""").replace(t, "\n\n")
        return t.trim()
    }

    private fun extractOpenAiMessageContent(msgObj: JSONObject?): String {
        if (msgObj == null || msgObj.isNull("content")) return ""
        return when (val content = msgObj.opt("content")) {
            is String -> content
            is JSONArray -> {
                val sb = StringBuilder()
                for (i in 0 until content.length()) {
                    val part = content.optJSONObject(i) ?: continue
                    if (!part.isNull("text")) {
                        val txt = part.optString("text", "")
                        if (txt.isNotEmpty()) {
                            if (sb.isNotEmpty()) sb.append('\n')
                            sb.append(txt)
                        }
                    }
                }
                sb.toString()
            }
            else -> ""
        }
    }

    private fun callOpenAiCompatible(
        endpoint: String,
        apiKey: String?,
        model: String,
        fullMessages: JSONArray,
        extraHeaders: Map<String, String> = emptyMap(),
        connectMs: Int = 8_000,
        readMs: Int = 30_000,
        reasoningEffort: String? = if (endpoint.contains("openrouter.ai")) "low" else null,
        modelLabelOverride: String? = null
    ): Pair<String, String>? {
        val reqBody = JSONObject().apply {
            put("model", model)
            put("messages", fullMessages)
            if (!apiKey.isNullOrBlank()) {
                put("max_tokens", 1400)
                put("temperature", 0.6)
            }
            if (!reasoningEffort.isNullOrBlank()) {
                put("reasoning", JSONObject().put("effort", reasoningEffort))
            }
        }.toString()

        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = connectMs
            readTimeout = readMs
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", APP_USER_AGENT)
            if (!apiKey.isNullOrBlank()) {
                setRequestProperty("Authorization", "Bearer $apiKey")
            }
            for ((k, v) in extraHeaders) {
                setRequestProperty(k, v)
            }
        }
        try {
            val bytes = reqBody.toByteArray(Charsets.UTF_8)
            conn.setFixedLengthStreamingMode(bytes.size)
            conn.outputStream.use { it.write(bytes) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = if (stream != null) BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() } else ""
            if (code !in 200..299) {
                throw RuntimeException("HTTP $code: ${body.take(140)}")
            }
            if (!body.trim().startsWith("{")) {
                throw RuntimeException("Некорректный ответ сервера ИИ")
            }
            val j = JSONObject(body)
            val choices = j.optJSONArray("choices")
            val first = if (choices != null && choices.length() > 0) choices.optJSONObject(0) else null
            val rawReply = extractOpenAiMessageContent(first?.optJSONObject("message"))
            val cleaned = cleanClientReply(rawReply)
            if (cleaned.isBlank()) {
                throw RuntimeException("Пустой ответ от нейросети")
            }
            val label = modelLabelOverride?.takeIf { it.isNotBlank() } ?: when (model) {
                NEMOTRON_OR_MODEL -> "NVIDIA: Nemotron 3 Ultra (free)"
                NEMOTRON_NV_MODEL -> "NVIDIA: Nemotron 3 Ultra"
                POLLINATIONS_MODEL -> activeModelLabel()
                else -> model
            }
            return Pair(cleaned, label)
        } finally {
            conn.disconnect()
        }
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

        val ctx = buildContextJson()
        val pref = modelPref()
        val key = savedApiKey()
        val fallbackLabel = activeModelLabel()

        val workerTail = if (messages.size > 12) messages.subList(messages.size - 12, messages.size) else messages
        val workerPayload = JSONObject().apply {
            val arr = JSONArray()
            for (m in workerTail) arr.put(JSONObject().put("role", m.role).put("content", m.content))
            put("messages", arr)
            put("context", ctx)
            put("modelPref", pref)
            if (key.isNotBlank()) put("apiKey", key)
        }.toString()

        val directTail = if (messages.size > 10) messages.subList(messages.size - 10, messages.size) else messages
        val directMsgsSnapshot = directTail.map { it.role to it.content.trim().take(2800) }

        Thread {
            var replyText: String? = null
            var replyModel = ""
            var lastErr: Exception? = null

            var cachedFullMessages: JSONArray? = null
            fun getFullMessages(): JSONArray {
                cachedFullMessages?.let { return it }
                val arr = JSONArray()
                arr.put(JSONObject().put("role", "system").put("content", buildSystemPromptFromContext(ctx)))
                for ((role, content) in directMsgsSnapshot) {
                    if (content.isNotEmpty()) {
                        arr.put(JSONObject().put("role", role).put("content", content))
                    }
                }
                cachedFullMessages = arr
                return arr
            }

            // Tier 1: Direct OpenRouter / NVIDIA NIM при наличии ключа и выбранном "nemotron550"
            if (pref == "nemotron550" && key.isNotBlank()) {
                if (key.startsWith("sk-or-")) {
                    try {
                        val res = callOpenAiCompatible(
                            endpoint = OPENROUTER_ENDPOINT,
                            apiKey = key,
                            model = NEMOTRON_OR_MODEL,
                            fullMessages = getFullMessages(),
                            extraHeaders = mapOf(
                                "HTTP-Referer" to "https://gester5.github.io/schedule/",
                                "X-Title" to "Raspisanie CHKPZ"
                            ),
                            connectMs = 6_000,
                            readMs = 28_000,
                            reasoningEffort = "low",
                            modelLabelOverride = "NVIDIA: Nemotron 3 Ultra (free)"
                        )
                        if (res != null && res.first.isNotBlank()) {
                            replyText = res.first
                            replyModel = res.second
                        }
                    } catch (e: Exception) {
                        lastErr = e
                    }
                } else if (key.startsWith("nvapi-")) {
                    try {
                        val res = callOpenAiCompatible(
                            endpoint = NVIDIA_ENDPOINT,
                            apiKey = key,
                            model = NEMOTRON_NV_MODEL,
                            fullMessages = getFullMessages(),
                            extraHeaders = emptyMap(),
                            connectMs = 6_000,
                            readMs = 28_000,
                            reasoningEffort = null,
                            modelLabelOverride = "NVIDIA: Nemotron 3 Ultra"
                        )
                        if (res != null && res.first.isNotBlank()) {
                            replyText = res.first
                            replyModel = res.second
                        }
                    } catch (e: Exception) {
                        lastErr = e
                    }
                }
            }

            // Tier 2: Cloudflare Worker (быстрый 6с connect timeout на случай блокировки workers.dev)
            if (replyText.isNullOrBlank()) {
                try {
                    val conn = (URL(AI_ENDPOINT).openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"
                        connectTimeout = 6_000
                        readTimeout = 30_000
                        doOutput = true
                        setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                        setRequestProperty("User-Agent", APP_USER_AGENT)
                        setRequestProperty("Accept", "application/json")
                    }
                    try {
                        val bytes = workerPayload.toByteArray(Charsets.UTF_8)
                        conn.setFixedLengthStreamingMode(bytes.size)
                        conn.outputStream.use { it.write(bytes) }
                        val code = conn.responseCode
                        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                        val body = if (stream != null) BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() } else ""
                        if (code in 200..299 && body.trim().startsWith("{")) {
                            val j = JSONObject(body)
                            if (j.optBoolean("ok", false)) {
                                val rawReply = if (j.isNull("reply")) "" else j.optString("reply", "")
                                val cleaned = cleanClientReply(rawReply)
                                if (cleaned.isNotBlank()) {
                                    replyText = cleaned
                                    replyModel = if (j.isNull("modelLabel")) "" else j.optString("modelLabel", "").trim()
                                } else {
                                    lastErr = RuntimeException("Пустой ответ от сервера ИИ")
                                }
                            } else {
                                val apiErr = if (j.isNull("error")) "" else j.optString("error", "")
                                lastErr = RuntimeException(apiErr.ifBlank { "Ошибка ответа нейросети" })
                            }
                        } else {
                            lastErr = RuntimeException("Сервер ИИ вернул HTTP $code")
                        }
                    } finally {
                        conn.disconnect()
                    }
                } catch (e: Exception) {
                    lastErr = e
                }
            }

            // Tier 3: Прямой фоллбэк без VPN и без API-ключа (text.pollinations.ai/openai)
            if (replyText.isNullOrBlank()) {
                try {
                    val res = callOpenAiCompatible(
                        endpoint = POLLINATIONS_ENDPOINT,
                        apiKey = null,
                        model = POLLINATIONS_MODEL,
                        fullMessages = getFullMessages(),
                        extraHeaders = emptyMap(),
                        connectMs = 8_000,
                        readMs = 30_000,
                        reasoningEffort = null,
                        modelLabelOverride = fallbackLabel
                    )
                    if (res != null && res.first.isNotBlank()) {
                        replyText = res.first
                        replyModel = res.second
                    }
                } catch (e: Exception) {
                    lastErr = e
                }
            }

            val finalReply = replyText
            val finalModel = replyModel
            val finalErr = if (finalReply.isNullOrBlank()) {
                val msg = lastErr?.message ?: ""
                when {
                    msg.contains("timed out", ignoreCase = true) || msg.contains("timeout", ignoreCase = true) ->
                        "Сервер ИИ долго отвечает — проверьте интернет и попробуйте ещё раз"
                    msg.contains("Unable to resolve host", ignoreCase = true) ||
                        msg.contains("UnknownHost", ignoreCase = true) ||
                        msg.contains("Network is unreachable", ignoreCase = true) ||
                        msg.contains("No route to host", ignoreCase = true) ->
                        "Нет подключения к интернету"
                    else -> msg.ifBlank { "Не удалось получить ответ от нейросети" }
                }
            } else null

            act.runOnUiThread {
                busy = false
                if (!finalReply.isNullOrBlank()) {
                    messages.add(AiChatMsg("assistant", finalReply, finalModel))
                    saveHistory()
                } else {
                    errorMsg = finalErr ?: "Не удалось получить ответ от нейросети"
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
        val tv = TextView(act).apply {
            text = "Думаю над ответом…"
            textSize = 12.5f
            setTextColor(pal.muted)
        }
        wrap.addView(tv)
        ObjectAnimator.ofFloat(tv, View.ALPHA, 0.45f, 1f, 0.45f).apply {
            duration = 1100L
            repeatCount = ValueAnimator.INFINITE
            interpolator = DecelerateInterpolator()
            start()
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

        // Компактная строка активной модели + кнопка «Выбрать модель»
        val bar = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = pal.cardBg(if (isNothing) 22f else 14f, density)
            setPadding(dp(14), dp(9), dp(10), dp(9))
        }
        bar.addView(TextView(act).apply {
            text = activeModelLabel()
            textSize = 12.5f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(pal.text)
            setPadding(0, 0, dp(8), 0)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val cfgBtn = TextView(act).apply {
            text = if (settingsOpen) "Скрыть" else "Выбрать модель"
            textSize = 12f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(if (settingsOpen) pal.primaryFg else pal.text)
            background = if (settingsOpen) pal.primaryBtnBg(18f, density) else pal.outlinePill(18f, density)
            setPadding(dp(12), dp(6), dp(12), dp(6))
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

        // Раскрываемая панель выбора модели и API-ключа
        if (settingsOpen) {
            val panel = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                background = pal.cardBg(if (isNothing) 22f else 16f, density)
                setPadding(dp(14), dp(13), dp(14), dp(13))
            }
            panel.addView(TextView(act).apply {
                text = "Модель ИИ"
                textSize = 12f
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
                text = "API-ключ"
                textSize = 12f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(pal.muted)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })

            val keyRow = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val keyInp = EditText(act).apply {
                hint = "Вставьте API-ключ"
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
                if (k.isNotEmpty()) {
                    Toast.makeText(act, "API-ключ сохранён", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(act, "API-ключ очищен", Toast.LENGTH_SHORT).show()
                }
                settingsOpen = false
                onStateChanged()
            }
            keyRow.addView(keyInp, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) })
            keyRow.addView(saveBtn)
            panel.addView(keyRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })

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

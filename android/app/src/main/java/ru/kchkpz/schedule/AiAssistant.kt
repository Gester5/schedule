package ru.kchkpz.schedule

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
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

data class AiChatMsg(val role: String, val content: String, val modelLabel: String = "")

/**
 * Нативный учебный ИИ-помощник (Cloudflare Workers AI · GPT-OSS 120B / Qwen 3.8 27B / Gemma 4 26B).
 * Работает бесплатно через собственный Cloudflare Worker пользователя с учётом расписания и оценок СГО.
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
    }

    val messages = ArrayList<AiChatMsg>()
    var busy: Boolean = false
        private set
    var errorMsg: String? = null
        private set

    private val density get() = act.resources.displayMetrics.density
    private fun dp(v: Int): Int = (v * density).toInt()

    init {
        loadHistory()
    }

    private fun loadHistory() {
        messages.clear()
        val raw = act.getSharedPreferences(PREFS, 0).getString(KEY_HISTORY, null) ?: return
        try {
            val arr = JSONArray(raw)
            val start = (arr.length() - 20).coerceAtLeast(0)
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
            val tail = if (messages.size > 20) messages.subList(messages.size - 20, messages.size) else messages
            for (m in tail) {
                val obj = JSONObject().put("role", m.role).put("content", m.content)
                if (m.modelLabel.isNotBlank()) obj.put("model", m.modelLabel)
                arr.put(obj)
            }
            act.getSharedPreferences(PREFS, 0).edit().putString(KEY_HISTORY, arr.toString()).apply()
        } catch (_: Exception) {}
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
        ctx.put("group", grp)
        try {
            val today = LocalDate.now()
            val days = (Repo.loadDays(act, grp) ?: emptyList())
                .filter { !it.date.isBefore(today) && it.lessons.isNotEmpty() }
                .take(3)
            if (days.isNotEmpty()) {
                val schedStr = days.joinToString("\n") { d ->
                    val ls = d.lessons.joinToString("; ") { l ->
                        "${l.n}. ${l.subject}" + if (l.room.isNotBlank()) " (каб.${l.room})" else ""
                    }
                    "${d.date}: $ls"
                }
                ctx.put("scheduleText", schedStr)
            }
        } catch (_: Exception) {}

        val snap = getSgoSnap()
        if (snap != null && !snap.isDemo) {
            try {
                val subs = snap.subjectSummaries().take(16)
                val gpa = snap.overallGpa()
                val debts = snap.allDebts().size
                val lines = ArrayList<String>()
                if (gpa != null) lines.add("Общий средний балл: ${"%.2f".format(gpa)}, долгов: $debts")
                for (s in subs) {
                    val avgStr = s.weightedAvg?.let { "%.2f".format(it) } ?: "—"
                    val tm = if (s.termMark.isNotBlank()) " (итог ${s.termMark})" else ""
                    val dt = if (s.dutyCount > 0) ", долгов: ${s.dutyCount}" else ""
                    lines.add("${s.subject}: ср. $avgStr$tm$dt")
                }
                if (lines.isNotEmpty()) ctx.put("gradesText", lines.joinToString("\n"))
            } catch (_: Exception) {}
        }
        return ctx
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
            val tail = if (messages.size > 10) messages.subList(messages.size - 10, messages.size) else messages
            for (m in tail) arr.put(JSONObject().put("role", m.role).put("content", m.content))
            put("messages", arr)
            put("context", buildContextJson())
        }.toString()

        Thread {
            var replyText: String? = null
            var replyModel = ""
            var err: String? = null
            try {
                val conn = (URL(AI_ENDPOINT).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 15_000
                    readTimeout = 45_000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                    setRequestProperty("User-Agent", "chkpz-schedule-android/2.5.1")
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
                onStateChanged()
                onScrollBottom()
            }
        }.start()
    }

    fun buildView(): View {
        val pal = getPal()
        val root = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        if (messages.isEmpty()) {
            // Приветственная карточка
            val hero = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                background = pal.box(pal.surfaceSoft, pal.border, 16f, density)
                setPadding(dp(14), dp(14), dp(14), dp(14))
            }
            val topRow = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val icWrap = FrameLayout(act).apply {
                background = pal.box(pal.accentAlpha(if (pal.light) 0x18 else 0x24), pal.accentAlpha(0x45), 12f, density)
            }
            val ic = ImageView(act).apply {
                setImageResource(R.drawable.ic_sparkles)
                setColorFilter(pal.accent)
            }
            icWrap.addView(ic, FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
            topRow.addView(icWrap, LinearLayout.LayoutParams(dp(40), dp(40)).apply { rightMargin = dp(11) })

            val titleCol = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
            titleCol.addView(TextView(act).apply {
                text = "Учебный ИИ-помощник"
                textSize = 15.5f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(pal.text)
            })
            titleCol.addView(TextView(act).apply {
                text = "Поможет с ДЗ, темами, оценками и расписанием"
                textSize = 12f
                setTextColor(pal.muted)
            })
            topRow.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            hero.addView(topRow)
            hero.addView(TextView(act).apply {
                text = "Работает бесплатно на GPT-OSS 120B (резерв: Qwen 3.8 / Gemma 4). Задай вопрос ниже или выбери быстрый сценарий:"
                textSize = 12.5f
                setTextColor(pal.text2)
                setLineSpacing(dp(2).toFloat(), 1f)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
            root.addView(hero, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) })

            val hasRealSgo = getSgoSnap()?.let { !it.isDemo } == true
            val grp = Repo.group(act)
            val prompts = listOf(
                Triple("Разбери мои оценки", if (hasRealSgo) "На основе данных СГО" else "Как подтянуть балл",
                    if (hasRealSgo) "Проанализируй мои текущие оценки и долги из Сетевого города. Какие предметы важнее подтянуть в первую очередь и как быстрее поднять балл?"
                    else "Как лучше всего исправить средний балл 3.8 в колледже, если у работ разный вес (10–50)?"),
                Triple("План на ближайший день", "Пары группы $grp",
                    "Посмотри моё ближайшее расписание и составь короткий план, к каким парам лучше подготовиться заранее."),
                Triple("Объясни сложную тему", "Математика, физика, ИТ",
                    "Объясни простыми словами с примером, как находить производную сложной функции."),
                Triple("Подготовь к зачёту", "Шпаргалка и вопросы",
                    "Дай короткий план подготовки к контрольной по физике за 1 вечер + 3 проверочных вопроса.")
            )
            for (rowIdx in 0 until 2) {
                val r = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
                for (colIdx in 0 until 2) {
                    val (h, s, q) = prompts[rowIdx * 2 + colIdx]
                    val tile = LinearLayout(act).apply {
                        orientation = LinearLayout.VERTICAL
                        background = pal.ripple(pal.box(pal.surfaceSoft, pal.border, 13f, density))
                        setPadding(dp(12), dp(11), dp(12), dp(11))
                        isClickable = true
                        isFocusable = true
                    }
                    tile.addView(TextView(act).apply {
                        text = h
                        textSize = 13f
                        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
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
                    background = if (isUser) pal.primaryBtnBg(15f, density)
                    else pal.box(pal.surfaceSoft, pal.border, 15f, density)
                    setPadding(dp(13), dp(10), dp(13), dp(10))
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
                        text = if (m.modelLabel.isNotBlank()) "ИИ · ${m.modelLabel}" else "ИИ-помощник"
                        textSize = 10.5f
                        setTextColor(pal.muted)
                    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    val copyBtn = TextView(act).apply {
                        text = "Копировать"
                        textSize = 11f
                        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                        setTextColor(pal.accent)
                        setPadding(dp(6), dp(2), dp(2), dp(2))
                        isClickable = true
                    }
                    copyBtn.setOnClickListener {
                        val cm = act.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("AI", m.content))
                        Toast.makeText(act, "Ответ скопирован", Toast.LENGTH_SHORT).show()
                    }
                    foot.addView(copyBtn)
                    bubble.addView(foot, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(7) })
                }
                val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    if (isUser) leftMargin = dp(36) else rightMargin = dp(24)
                }
                row.addView(bubble, lp)
                root.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(9) })
            }
            if (busy) {
                val waitCard = TextView(act).apply {
                    text = "Думаю над ответом…"
                    textSize = 13f
                    setTextColor(pal.muted)
                    background = pal.box(pal.surfaceSoft, pal.border, 14f, density)
                    setPadding(dp(13), dp(10), dp(13), dp(10))
                }
                root.addView(waitCard, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(9) })
            }
        }

        val err = errorMsg
        if (!err.isNullOrBlank()) {
            root.addView(TextView(act).apply {
                text = err
                textSize = 12.5f
                setTextColor(android.graphics.Color.parseColor(if (pal.light) "#B91C1C" else "#FCA5A5"))
                background = pal.box(android.graphics.Color.parseColor("#1FEF4444"), android.graphics.Color.parseColor("#60EF4444"), 11f, density)
                setPadding(dp(11), dp(9), dp(11), dp(9))
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(9) })
        }

        // Поле ввода и кнопка отправки
        val composer = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
            background = pal.box(pal.surfaceSoft, pal.border, 15f, density)
            setPadding(dp(10), dp(7), dp(7), dp(7))
        }
        val inp = EditText(act).apply {
            hint = "Спроси по учёбе, ДЗ или оценкам…"
            setHintTextColor(pal.muted)
            setTextColor(pal.text)
            textSize = 14f
            background = null
            maxLines = 4
            isEnabled = !busy
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_SEND
            setPadding(dp(4), dp(6), dp(6), dp(6))
        }
        val sendBtn = FrameLayout(act).apply {
            background = pal.primaryBtnBg(11f, density)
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

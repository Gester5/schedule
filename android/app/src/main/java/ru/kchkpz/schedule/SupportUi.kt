package ru.kchkpz.schedule

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/** Одно сообщение локальной ленты поддержки. role: user | ai | owner. */
private data class SupportMsg(
    val role: String,
    val text: String,
    val ts: Long,
    val oid: Int = 0,          // id ответа разработчика на сервере (для role = owner)
    val toOwner: Boolean = false, // сообщение пользователя уже отправлено разработчику
    val ticket: String = "",
    val esc: Boolean = false,  // под ответом ИИ предлагается «Передать разработчику»
    val model: String = ""
)

/**
 * Блок «Поддержка» в начале экрана «Настройки»:
 * - чат с ИИ-поддержкой (/support/ask) и эскалация лично разработчику (/support/send);
 * - ответы разработчика приходят опросом /support/thread (при открытом разделе — каждые ~30 с);
 * - локальная лента и deviceId хранятся в SharedPreferences «chkpz_support».
 * Пароли и логины никогда не отправляются.
 */
class SupportUi(
    private val act: Activity,
    private val getPal: () -> Palette,
    private val haptic: (View) -> Unit,
    private val getGroup: () -> String,
    private val getName: () -> String,
    private val onUnreadChanged: (Boolean) -> Unit
) {
    companion object {
        private const val BASE_URL = "https://chkpz-schedule.netlify.app"
        private const val USER_AGENT = "chkpz-schedule-android/3.0.7"
        private const val PREFS = "chkpz_support"
        private const val K_DEVICE = "deviceId"
        private const val K_FEED = "feed_v1"
        private const val K_LAST_OWNER = "lastOwnerId"
        private const val K_HAS_TICKETS = "hasTickets"
        private const val K_UNREAD = "unread"
        private const val K_STATUS = "status"
        private const val K_LAST_TS = "lastTs"
        private const val MAX_STORED = 50
        private const val MAX_SHOWN = 12
        private const val MAX_INPUT = 1800
        private const val POLL_MS = 8_000L
        private const val EXPIRE_MS = 24L * 60L * 60L * 1000L
        private val CHIPS = listOf(
            "Не могу войти в Сетевой город",
            "Не работает виджет",
            "Как сменить группу"
        )
    }

    private val density = act.resources.displayMetrics.density
    private fun dp(v: Int): Int = (v * density).toInt()
    private val pal: Palette get() = getPal()
    private val prefs = act.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val handler = Handler(Looper.getMainLooper())
    private val writeExec = Executors.newSingleThreadExecutor()

    private val feed = ArrayList<SupportMsg>()
    private var draft = ""
    private var errorText: String? = null
    private var askBusy = false
    private var sendBusy = false
    private var open = false
    private var released = false
    private var pollInFlight = false
    private var clearGen = 0

    private var lastOwnerId: Int = prefs.getInt(K_LAST_OWNER, 0)
    private var hasTickets: Boolean = prefs.getBoolean(K_HAS_TICKETS, false)
    private var status: String = prefs.getString(K_STATUS, "none") ?: "none"
    private var lastActivityTs: Long = prefs.getLong(K_LAST_TS, 0L)
    var hasUnread: Boolean = prefs.getBoolean(K_UNREAD, false)
        private set

    // Живые ссылки на текущую (последнюю построенную) панель — обновляем «на месте», без перерисовки всей вкладки
    private var listBox: LinearLayout? = null
    private var input: EditText? = null
    private var counterView: TextView? = null
    private var errView: TextView? = null
    private var statusView: TextView? = null
    private var askBtn: TextView? = null
    private var ownerBtn: TextView? = null
    private var clearBtn: View? = null

    private val pollTick = object : Runnable {
        override fun run() {
            if (!open || released) return
            if (pruneExpired()) {
                renderFeed()
                updateControls()
                updateStatusLine()
            }
            if (hasTickets) poll()
            handler.postDelayed(this, POLL_MS)
        }
    }

    init {
        loadFeed()
        pruneExpired()
    }

    // =========================================================================
    // ХРАНЕНИЕ
    // =========================================================================

    /** Случайный идентификатор устройства: 32 символа [a-z0-9], создаётся один раз. */
    private fun deviceId(): String {
        val cur = prefs.getString(K_DEVICE, "") ?: ""
        if (cur.length == 32 && cur.all { it in 'a'..'z' || it in '0'..'9' }) return cur
        val alphabet = "abcdefghijklmnopqrstuvwxyz0123456789"
        val rnd = SecureRandom()
        val sb = StringBuilder(32)
        for (i in 0 until 32) sb.append(alphabet[rnd.nextInt(alphabet.length)])
        val id = sb.toString()
        prefs.edit().putString(K_DEVICE, id).apply()
        return id
    }

    private fun loadFeed() {
        feed.clear()
        try {
            val arr = JSONArray(prefs.getString(K_FEED, "[]") ?: "[]")
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val role = o.optString("role", "")
                val text = o.optString("text", "")
                if (role !in setOf("user", "ai", "owner") || text.isBlank()) continue
                feed.add(
                    SupportMsg(
                        role = role,
                        text = text,
                        ts = o.optLong("ts", 0L),
                        oid = o.optInt("oid", 0),
                        toOwner = o.optBoolean("toOwner", false),
                        ticket = o.optString("ticket", ""),
                        esc = o.optBoolean("esc", false),
                        model = o.optString("model", "")
                    )
                )
            }
        } catch (_: Exception) {
        }
        while (feed.size > MAX_STORED) feed.removeAt(0)
    }

    private fun saveFeed() {
        while (feed.size > MAX_STORED) feed.removeAt(0)
        val arr = JSONArray()
        for (m in feed) {
            arr.put(
                JSONObject()
                    .put("role", m.role)
                    .put("text", m.text)
                    .put("ts", m.ts)
                    .put("oid", m.oid)
                    .put("toOwner", m.toOwner)
                    .put("ticket", m.ticket)
                    .put("esc", m.esc)
                    .put("model", m.model)
            )
        }
        lastActivityTs = feed.lastOrNull()?.ts ?: 0L
        prefs.edit()
            .putString(K_FEED, arr.toString())
            .putInt(K_LAST_OWNER, lastOwnerId)
            .putBoolean(K_HAS_TICKETS, hasTickets)
            .putString(K_STATUS, status)
            .putLong(K_LAST_TS, lastActivityTs)
            .apply()
    }

    /** Автоочистка сообщений старше 24 часов. Возвращает true, если лента изменилась. */
    private fun pruneExpired(): Boolean {
        val now = System.currentTimeMillis()
        val prevSize = feed.size
        val fallbackTs = lastActivityTs
        val it = feed.iterator()
        while (it.hasNext()) {
            val m = it.next()
            val ts = if (m.ts > 0L) m.ts else fallbackTs
            if (ts <= 0L || now - ts >= EXPIRE_MS) it.remove()
        }
        val changed = feed.size != prevSize
        val threadExpired = hasTickets && (
            (fallbackTs > 0L && now - fallbackTs >= EXPIRE_MS) ||
            (prevSize > 0 && feed.isEmpty())
        )
        if (changed || threadExpired) {
            if (feed.isEmpty()) {
                hasTickets = false
                status = "none"
                setUnread(false)
            }
            saveFeed()
            return true
        }
        return false
    }

    /** Ручная очистка чата поддержки локально и на сервере. */
    private fun clearChat() {
        if (askBusy || sendBusy) return
        clearGen++
        feed.clear()
        draft = ""
        input?.setText("")
        hasTickets = false
        status = "none"
        setUnread(false)
        setError(null)
        saveFeed()
        renderFeed()
        updateControls()
        updateStatusLine()
        Toast.makeText(act, "Чат поддержки очищен", Toast.LENGTH_SHORT).show()
        val id = deviceId()
        writeExec.execute {
            post("/support/clear", JSONObject().put("deviceId", id))
        }
    }

    private fun setUnread(v: Boolean) {
        if (hasUnread == v) return
        hasUnread = v
        prefs.edit().putBoolean(K_UNREAD, v).apply()
        onUnreadChanged(v)
    }

    // =========================================================================
    // ЖИЗНЕННЫЙ ЦИКЛ / ОПРОС ОТВЕТОВ РАЗРАБОТЧИКА
    // =========================================================================

    /** Раздел «Настройки» открыт: сбрасываем бейдж, сразу опрашиваем сервер и далее каждые ~30 с. */
    fun onSectionOpened() {
        if (released || open) return
        open = true
        setUnread(false)
        if (pruneExpired()) {
            renderFeed()
            updateControls()
            updateStatusLine()
        }
        if (hasTickets) poll()
        handler.removeCallbacks(pollTick)
        handler.postDelayed(pollTick, POLL_MS)
    }

    /** Раздел закрыт или приложение ушло в фон: опрос останавливаем. */
    fun onSectionClosed() {
        open = false
        handler.removeCallbacks(pollTick)
    }

    /** Один тихий опрос при запуске приложения — только если уже есть отправленные обращения. */
    fun pollSilentlyOnStart() {
        if (hasTickets) poll()
    }

    fun release() {
        released = true
        open = false
        handler.removeCallbacksAndMessages(null)
        writeExec.shutdown()
    }

    private fun poll() {
        if (released || pollInFlight) return
        pollInFlight = true
        val gen = clearGen
        val id = deviceId()
        val since = lastOwnerId
        Thread {
            val r = post("/support/thread", JSONObject().put("deviceId", id).put("sinceId", since))
            act.runOnUiThread {
                pollInFlight = false
                if (released || act.isFinishing || act.isDestroyed || gen != clearGen) return@runOnUiThread
                handleThread(r)
            }
        }.start()
    }

    private fun collectIncomingOwner(j: JSONObject): List<SupportMsg> {
        val incoming = ArrayList<SupportMsg>()
        val arr = j.optJSONArray("owner") ?: return incoming
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val oid = o.optInt("id", 0)
            val text = o.optString("text", "").trim()
            if (oid <= 0 || text.isEmpty()) continue
            if (oid <= lastOwnerId) continue
            if (feed.any { it.role == "owner" && it.oid == oid }) continue
            incoming.add(SupportMsg("owner", text, o.optLong("ts", System.currentTimeMillis()), oid))
        }
        incoming.sortBy { it.oid }
        if (incoming.isNotEmpty()) {
            feed.addAll(incoming)
            lastOwnerId = maxOf(lastOwnerId, incoming.maxOf { it.oid })
        }
        return incoming
    }

    private fun handleThread(r: Resp) {
        val j = r.json ?: return
        if (r.code !in 200..299 || !j.optBoolean("ok", false)) return
        val st = j.optString("status", "")
        val statusChanged = st.isNotEmpty() && st != status
        if (st.isNotEmpty()) status = st
        if (status != "none") hasTickets = true

        val incoming = collectIncomingOwner(j)
        saveFeed()
        if (incoming.isNotEmpty()) {
            if (open) {
                renderFeed()
                updateControls()
            } else {
                setUnread(true)
            }
        }
        if (statusChanged || incoming.isNotEmpty()) updateStatusLine()
    }

    // =========================================================================
    // HTTP
    // =========================================================================

    private class Resp(val code: Int, val json: JSONObject?, val netError: Boolean)

    private fun post(path: String, payload: JSONObject): Resp {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(BASE_URL + path).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 6_000
                readTimeout = 25_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", USER_AGENT)
            }
            val bytes = payload.toString().toByteArray(Charsets.UTF_8)
            conn.setFixedLengthStreamingMode(bytes.size)
            conn.outputStream.use { it.write(bytes) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = if (stream != null) BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() } else ""
            val json = try {
                if (body.trim().startsWith("{")) JSONObject(body) else null
            } catch (_: Exception) {
                null
            }
            Resp(code, json, false)
        } catch (_: Exception) {
            Resp(0, null, true)
        } finally {
            try { conn?.disconnect() } catch (_: Exception) {}
        }
    }

    private fun humanError(r: Resp): String {
        if (r.netError) return "Нет связи с сервером. Проверьте интернет и повторите попытку."
        if (r.code == 429) return "Подождите несколько секунд и повторите"
        val srv = r.json?.optString("error", "")?.trim().orEmpty()
        if (srv.isNotEmpty() && srv.length <= 160 && srv.any { it in 'а'..'я' || it in 'А'..'Я' }) return srv
        return if (r.code >= 500 || r.code == 0) {
            "Сервер поддержки временно недоступен. Попробуйте чуть позже."
        } else {
            "Не удалось выполнить запрос. Попробуйте ещё раз."
        }
    }

    private fun jsonHistory(items: List<SupportMsg>): JSONArray {
        val arr = JSONArray()
        for (m in items) {
            arr.put(
                JSONObject()
                    .put("role", if (m.role == "user") "user" else "assistant")
                    .put("text", m.text.take(1800))
            )
        }
        return arr
    }

    /** Диалог с ИИ (без ответов разработчика и без уже переданных ему сообщений). */
    private fun aiDialog(): List<SupportMsg> =
        feed.filter { (it.role == "user" && !it.toOwner) || it.role == "ai" }

    // =========================================================================
    // ДЕЙСТВИЯ
    // =========================================================================

    private fun hideKeyboard() {
        try {
            val imm = act.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.hideSoftInputFromWindow(input?.windowToken, 0)
        } catch (_: Exception) {
        }
    }

    private fun setError(msg: String?) {
        errorText = msg
        val v = errView ?: return
        v.text = msg ?: ""
        v.visibility = if (msg.isNullOrEmpty()) View.GONE else View.VISIBLE
    }

    private fun askAi(preset: String?) {
        if (askBusy || sendBusy) return
        val text = (preset ?: draft).trim()
        if (text.isEmpty()) {
            setError("Напишите вопрос")
            return
        }
        val history = aiDialog().takeLast(8)
        val group = getGroup()
        val version = Updater.currentVersionName(act)
        // Предложение «Передать разработчику» относится только к последнему ответу
        for (i in feed.indices) if (feed[i].esc) feed[i] = feed[i].copy(esc = false)
        feed.add(SupportMsg("user", text.take(MAX_INPUT), System.currentTimeMillis()))
        if (preset == null) {
            draft = ""
            input?.setText("")
        }
        setError(null)
        askBusy = true
        saveFeed()
        hideKeyboard()
        renderFeed()
        updateControls()

        val payload = JSONObject()
            .put("text", text.take(MAX_INPUT))
            .put("history", jsonHistory(history))
            .put("platform", "android")
            .put("version", version)
            .put("group", group)
        Thread {
            val r = post("/support/ask", payload)
            act.runOnUiThread {
                askBusy = false
                if (released || act.isFinishing || act.isDestroyed) return@runOnUiThread
                val j = r.json
                val reply = j?.optString("reply", "")?.trim().orEmpty()
                if (r.code in 200..299 && j != null && j.optBoolean("ok", false) && reply.isNotEmpty()) {
                    feed.add(
                        SupportMsg(
                            role = "ai",
                            text = reply.take(4000),
                            ts = System.currentTimeMillis(),
                            esc = j.optBoolean("escalate", false),
                            model = j.optString("modelLabel", "").trim()
                        )
                    )
                    collectIncomingOwner(j)
                    saveFeed()
                    setError(null)
                } else {
                    setError(humanError(r))
                }
                renderFeed()
                updateControls()
            }
        }.start()
    }

    /**
     * Отправка обращения лично разработчику.
     * fromEscalate = true: берём последнее сообщение пользователя из ленты (кнопка под ответом ИИ),
     * иначе — текст из поля ввода.
     */
    private fun sendToOwner(fromEscalate: Boolean) {
        if (askBusy || sendBusy) return
        val text = if (fromEscalate) {
            feed.lastOrNull { it.role == "user" && !it.toOwner }?.text?.trim().orEmpty()
        } else {
            draft.trim()
        }
        if (text.isEmpty()) {
            setError(if (fromEscalate) "Нет сообщения для отправки" else "Напишите сообщение разработчику")
            return
        }
        val history = aiDialog().takeLast(6)
        val group = getGroup()
        val version = Updater.currentVersionName(act)
        val name = getName().trim().take(60)
        val id = deviceId()
        setError(null)
        sendBusy = true
        hideKeyboard()
        renderFeed()
        updateControls()

        val payload = JSONObject()
            .put("deviceId", id)
            .put("sinceId", lastOwnerId)
            .put("text", text.take(MAX_INPUT))
            .put("history", jsonHistory(history))
            .put("withContext", fromEscalate || history.isNotEmpty())
            .put("platform", "android")
            .put("version", version)
            .put("group", group)
            .put("name", name)
        writeExec.execute {
            val r = post("/support/send", payload)
            act.runOnUiThread {
                sendBusy = false
                if (released || act.isFinishing || act.isDestroyed) return@runOnUiThread
                val j = r.json
                if (r.code in 200..299 && j != null && j.optBoolean("ok", false)) {
                    val ticket = j.optString("ticketId", "").trim()
                    hasTickets = true
                    if (status == "none") status = "open"
                    if (fromEscalate) {
                        val idx = feed.indexOfLast { it.role == "user" && !it.toOwner }
                        if (idx >= 0) feed[idx] = feed[idx].copy(toOwner = true, ticket = ticket)
                        for (i in feed.indices) if (feed[i].esc) feed[i] = feed[i].copy(esc = false)
                    } else {
                        feed.add(SupportMsg("user", text.take(MAX_INPUT), System.currentTimeMillis(), toOwner = true, ticket = ticket))
                        draft = ""
                        input?.setText("")
                    }
                    collectIncomingOwner(j)
                    saveFeed()
                    setError(null)
                    Toast.makeText(act, "Отправлено разработчику ✓", Toast.LENGTH_SHORT).show()
                    updateStatusLine()
                } else {
                    setError(humanError(r))
                }
                renderFeed()
                updateControls()
            }
        }
    }

    // =========================================================================
    // UI
    // =========================================================================

    fun buildPanel(): View {
        val p = pal
        val panelFill = if (CustomBg.hasActiveAppBackdrop(act)) p.surfaceSoft else p.surface
        val panel = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = p.box(panelFill, p.border, 18f, density)
            setPadding(dp(16), dp(15), dp(16), dp(16))
            elevation = dp(3).toFloat()
        }

        val head = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(ImageViewCompat.icon(act, R.drawable.ic_megaphone, dp(16), p.accent))
        head.addView(TextView(act).apply {
            text = "Поддержка"
            textSize = 14.5f
            setTextColor(p.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(8), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val clr = LinearLayout(act).apply {
            gravity = Gravity.CENTER
            background = p.ripple(p.box(p.badgeBg, p.border, 10f, density))
            isClickable = true
            isFocusable = true
            contentDescription = "Очистить чат поддержки"
            setOnClickListener { haptic(this); clearChat() }
            addView(ImageViewCompat.icon(act, R.drawable.ic_trash, dp(15), p.muted))
        }
        clearBtn = clr
        head.addView(clr, LinearLayout.LayoutParams(dp(32), dp(32)))
        panel.addView(head, lpMatchWrap(bottom = dp(6)))

        panel.addView(TextView(act).apply {
            text = "ИИ ответит сразу, а сложные вопросы можно отправить разработчику · чат хранится 24 ч"
            textSize = 12f
            setTextColor(p.muted)
        }, lpMatchWrap(bottom = dp(4)))

        val st = TextView(act).apply {
            textSize = 11.5f
            setTextColor(p.accent)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        statusView = st
        panel.addView(st, lpMatchWrap(top = dp(2)))

        val box = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        listBox = box
        panel.addView(box, lpMatchWrap(top = dp(12), bottom = dp(4)))

        val et = EditText(act).apply {
            hint = "Опишите проблему или вопрос…"
            setText(draft)
            setTextColor(p.text)
            setHintTextColor(p.dim)
            textSize = 14f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            minLines = 3
            maxLines = 7
            gravity = Gravity.TOP or Gravity.START
            filters = arrayOf(InputFilter.LengthFilter(MAX_INPUT))
            background = p.box(p.badgeBg, p.border, 13f, density)
            setPadding(dp(14), dp(11), dp(14), dp(11))
        }
        input = et
        panel.addView(et, lpMatchWrap(top = dp(6)))

        val counter = TextView(act).apply {
            textSize = 11f
            setTextColor(p.dim)
            gravity = Gravity.END
        }
        counterView = counter
        panel.addView(counter, lpMatchWrap(top = dp(3)))

        val err = TextView(act).apply {
            textSize = 12.5f
            setTextColor(Color.parseColor(if (p.light) "#DC2626" else "#F87171"))
            visibility = View.GONE
        }
        errView = err
        panel.addView(err, lpMatchWrap(top = dp(4)))

        et.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                draft = s?.toString().orEmpty()
                updateCounter()
                if (!errorText.isNullOrEmpty()) setError(null)
            }
        })

        val ask = TextView(act).apply {
            text = "Спросить ИИ"
            textSize = 13.5f
            gravity = Gravity.CENTER
            setTextColor(p.primaryFg)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            background = p.ripple(p.primaryBtnBg(12f, density))
            setPadding(dp(14), dp(12), dp(14), dp(12))
            isClickable = true
            isFocusable = true
            setOnClickListener { haptic(this); askAi(null) }
        }
        askBtn = ask
        panel.addView(ask, lpMatchWrap(top = dp(10)))

        val owner = TextView(act).apply {
            text = "Написать разработчику"
            textSize = 13.5f
            gravity = Gravity.CENTER
            setTextColor(p.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            background = p.ripple(p.box(p.badgeBg, p.border, 12f, density))
            setPadding(dp(14), dp(12), dp(14), dp(12))
            isClickable = true
            isFocusable = true
            setOnClickListener { haptic(this); sendToOwner(false) }
        }
        ownerBtn = owner
        panel.addView(owner, lpMatchWrap(top = dp(8)))

        renderFeed()
        updateControls()
        updateCounter()
        updateStatusLine()
        setError(errorText)
        return panel
    }

    fun isInputFocused(): Boolean = input?.hasFocus() == true

    private fun updateCounter() {
        val c = counterView ?: return
        val n = draft.length
        if (n >= 1400) {
            c.text = "$n / $MAX_INPUT"
            c.visibility = View.VISIBLE
        } else {
            c.visibility = View.GONE
        }
    }

    private fun updateStatusLine() {
        val v = statusView ?: return
        if (status == "open") {
            v.text = "Обращение у разработчика — ответ появится здесь"
            v.visibility = View.VISIBLE
        } else {
            v.visibility = View.GONE
        }
    }

    private fun updateControls() {
        val busy = askBusy || sendBusy
        askBtn?.apply {
            text = if (askBusy) "ИИ думает…" else "Спросить ИИ"
            alpha = if (busy) 0.55f else 1f
            isEnabled = !busy
        }
        ownerBtn?.apply {
            text = if (sendBusy) "Отправляю…" else "Написать разработчику"
            alpha = if (busy) 0.55f else 1f
            isEnabled = !busy
        }
        clearBtn?.apply {
            visibility = if (feed.isNotEmpty()) View.VISIBLE else View.GONE
            isEnabled = !busy
            alpha = if (busy) 0.45f else 1f
        }
        input?.isEnabled = true
        // Кнопки «Передать разработчику» живут внутри ленты — перерисуем их состояние
        if (listBox != null && feed.lastOrNull()?.esc == true) renderFeed()
    }

    private fun renderFeed() {
        val box = listBox ?: return
        box.removeAllViews()
        val p = pal
        val shown = feed.takeLast(MAX_SHOWN)
        if (shown.isEmpty() && !askBusy) {
            box.addView(TextView(act).apply {
                text = "Частые вопросы"
                textSize = 12f
                setTextColor(p.muted)
            }, lpMatchWrap(bottom = dp(6)))
            for (q in CHIPS) {
                val chip = TextView(act).apply {
                    text = q
                    textSize = 12.5f
                    setTextColor(p.text2)
                    background = p.ripple(p.box(p.badgeBg, p.border, 12f, density))
                    setPadding(dp(12), dp(8), dp(12), dp(8))
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { haptic(this); askAi(q) }
                }
                box.addView(chip, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(6) })
            }
            return
        }
        for (m in shown) {
            box.addView(bubbleView(m), lpMatchWrap(bottom = dp(8)))
        }
        if (askBusy) {
            box.addView(bubbleView(SupportMsg("ai", "ИИ думает…", System.currentTimeMillis()), thinking = true), lpMatchWrap(bottom = dp(8)))
        }
        val last = feed.lastOrNull()
        if (last != null && last.role == "ai" && last.esc && !askBusy) {
            val btn = TextView(act).apply {
                text = if (sendBusy) "Отправляю…" else "Передать разработчику"
                textSize = 12.5f
                gravity = Gravity.CENTER
                setTextColor(p.accent)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                background = p.ripple(p.box(p.accentAlpha(if (p.light) 0x16 else 0x1E), p.accent, 12f, density))
                setPadding(dp(14), dp(9), dp(14), dp(9))
                alpha = if (sendBusy) 0.55f else 1f
                isClickable = true
                isFocusable = true
                setOnClickListener { haptic(this); sendToOwner(true) }
            }
            box.addView(btn, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) })
        }
    }

    private fun timeLabel(ts: Long): String {
        if (ts <= 0L) return ""
        val now = System.currentTimeMillis()
        val sameDay = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(ts)) == SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(now))
        return SimpleDateFormat(if (sameDay) "HH:mm" else "dd.MM HH:mm", Locale.getDefault()).format(Date(ts))
    }

    private fun bubbleView(m: SupportMsg, thinking: Boolean = false): View {
        val p = pal
        val mine = m.role == "user"
        val owner = m.role == "owner"
        val align = if (mine) Gravity.END else Gravity.START
        val maxW = (act.resources.displayMetrics.widthPixels * 0.74f).toInt()
        val col = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }

        val t = timeLabel(m.ts)
        val label = when {
            mine -> "Вы" + if (t.isNotEmpty()) " · $t" else ""
            owner -> "Разработчик" + if (t.isNotEmpty()) " · $t" else ""
            else -> "ИИ-поддержка" + if (t.isNotEmpty() && !thinking) " · $t" else ""
        }
        col.addView(TextView(act).apply {
            text = label
            textSize = 10.5f
            setTextColor(if (owner) p.accent else p.muted)
            typeface = Typeface.create("sans-serif-medium", if (owner) Typeface.BOLD else Typeface.NORMAL)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            gravity = align
            bottomMargin = dp(3)
        })

        val tv = TextView(act).apply {
            text = m.text
            textSize = 13.5f
            maxWidth = maxW
            setPadding(dp(12), dp(9), dp(12), dp(9))
            when {
                mine -> {
                    setTextColor(p.primaryFg)
                    background = p.primaryBtnBg(14f, density)
                }
                owner -> {
                    setTextColor(p.text)
                    background = p.box(p.accentAlpha(if (p.light) 0x1C else 0x26), p.accent, 14f, density)
                }
                else -> {
                    setTextColor(if (thinking) p.muted else p.text)
                    background = p.box(p.badgeBg, p.border, 14f, density)
                    if (thinking) typeface = Typeface.create("sans-serif", Typeface.ITALIC)
                }
            }
        }
        col.addView(tv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            gravity = align
        })

        if (mine && m.toOwner) {
            col.addView(TextView(act).apply {
                text = "Отправлено разработчику ✓" + if (m.ticket.isNotEmpty()) " · #${m.ticket}" else ""
                textSize = 10.5f
                setTextColor(p.accent)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.END
                topMargin = dp(3)
            })
        }
        if (!mine && !owner && !thinking && m.model.isNotEmpty()) {
            col.addView(TextView(act).apply {
                text = m.model
                textSize = 10f
                setTextColor(p.dim)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.START
                topMargin = dp(2)
            })
        }
        return col
    }

    private fun lpMatchWrap(top: Int = 0, bottom: Int = 0) =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = top
            bottomMargin = bottom
        }
}

/** Маленький помощник для иконок (одноцветные векторы из drawable). */
private object ImageViewCompat {
    fun icon(act: Activity, resId: Int, sizePx: Int, color: Int): android.widget.ImageView =
        android.widget.ImageView(act).apply {
            setImageResource(resId)
            setColorFilter(color)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            layoutParams = LinearLayout.LayoutParams(sizePx, sizePx)
        }
}

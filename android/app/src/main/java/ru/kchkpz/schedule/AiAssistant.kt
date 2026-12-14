package ru.kchkpz.schedule

import android.Manifest
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.text.Editable
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.TextWatcher
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.transition.AutoTransition
import android.transition.TransitionManager
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.Window
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.time.LocalTime
import java.util.Locale
import java.util.zip.Inflater
import java.util.zip.ZipInputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class AiChatMsg(
    val role: String,
    val content: String,
    val modelLabel: String = "",
    val attachmentSummary: String = "",
    val jumpSections: List<Int> = emptyList()
)

data class AiAttachment(
    val kind: String,
    val name: String,
    val mime: String,
    val textContent: String = "",
    val imageDataUrls: List<String> = emptyList(),
    val audioBase64: String = "",
    val sizeBytes: Long = 0L
)

data class AiModelSpec(
    val id: String,
    val title: String
)

data class AiThread(
    val id: String,
    var title: String,
    var updatedAt: Long,
    val messages: ArrayList<AiChatMsg> = ArrayList()
)

private class MicIconDrawable(
    private val strokeColor: Int,
    private val strokeWidthRatio: Float = 2f / 24f
) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = strokeColor
    }
    private val arcPath = Path()
    private val rect = RectF()

    override fun draw(canvas: Canvas) {
        val b = bounds
        val size = min(b.width(), b.height()).toFloat()
        if (size <= 2f) return
        val ox = b.left + (b.width() - size) * 0.5f
        val oy = b.top + (b.height() - size) * 0.5f
        val u = size / 24f
        paint.strokeWidth = max(1.6f, size * strokeWidthRatio)

        rect.set(ox + 9f * u, oy + 2f * u, ox + 15f * u, oy + 13f * u)
        canvas.drawRoundRect(rect, 3f * u, 3f * u, paint)

        arcPath.reset()
        arcPath.moveTo(ox + 19f * u, oy + 10f * u)
        arcPath.lineTo(ox + 19f * u, oy + 12f * u)
        rect.set(ox + 5f * u, oy + 5f * u, ox + 19f * u, oy + 19f * u)
        arcPath.arcTo(rect, 0f, 180f, false)
        arcPath.lineTo(ox + 5f * u, oy + 10f * u)
        canvas.drawPath(arcPath, paint)

        canvas.drawLine(ox + 12f * u, oy + 19f * u, ox + 12f * u, oy + 22f * u, paint)
        canvas.drawLine(ox + 8f * u, oy + 22f * u, ox + 16f * u, oy + 22f * u, paint)
    }

    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(cf: ColorFilter?) { paint.colorFilter = cf }
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

private class VideoIconDrawable(
    private val strokeColor: Int,
    private val strokeWidthRatio: Float = 2f / 24f
) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = strokeColor
    }
    private val lensPath = Path()
    private val rect = RectF()

    override fun draw(canvas: Canvas) {
        val b = bounds
        val size = min(b.width(), b.height()).toFloat()
        if (size <= 2f) return
        val ox = b.left + (b.width() - size) * 0.5f
        val oy = b.top + (b.height() - size) * 0.5f
        val u = size / 24f
        paint.strokeWidth = max(1.6f, size * strokeWidthRatio)

        rect.set(ox + 2f * u, oy + 6f * u, ox + 16f * u, oy + 18f * u)
        canvas.drawRoundRect(rect, 2.2f * u, 2.2f * u, paint)

        lensPath.reset()
        lensPath.moveTo(ox + 16f * u, oy + 10f * u)
        lensPath.lineTo(ox + 22f * u, oy + 7f * u)
        lensPath.lineTo(ox + 22f * u, oy + 17f * u)
        lensPath.lineTo(ox + 16f * u, oy + 14f * u)
        lensPath.close()
        canvas.drawPath(lensPath, paint)
    }

    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(cf: ColorFilter?) { paint.colorFilter = cf }
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

private class StopSquareDrawable(private val fillColor: Int) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = fillColor
    }
    private val rect = RectF()

    override fun draw(canvas: Canvas) {
        val b = bounds
        val size = min(b.width(), b.height()).toFloat()
        if (size <= 2f) return
        val side = size * 0.54f
        val l = b.left + (b.width() - side) * 0.5f
        val t = b.top + (b.height() - side) * 0.5f
        rect.set(l, t, l + side, t + side)
        canvas.drawRoundRect(rect, side * 0.24f, side * 0.24f, paint)
    }

    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(cf: ColorFilter?) { paint.colorFilter = cf }
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

private class TextClipIconDrawable(
    private val strokeColor: Int
) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = strokeColor
    }
    private val rect = RectF()

    override fun draw(canvas: Canvas) {
        val b = bounds
        val size = min(b.width(), b.height()).toFloat()
        if (size <= 2f) return
        val ox = b.left + (b.width() - size) * 0.5f
        val oy = b.top + (b.height() - size) * 0.5f
        val u = size / 24f
        paint.strokeWidth = (2f * u).coerceAtLeast(1.5f)
        rect.set(ox + 5f * u, oy + 4f * u, ox + 19f * u, oy + 20f * u)
        canvas.drawRoundRect(rect, 2.5f * u, 2.5f * u, paint)
        canvas.drawLine(ox + 8.5f * u, oy + 9f * u, ox + 15.5f * u, oy + 9f * u, paint)
        canvas.drawLine(ox + 8.5f * u, oy + 12.5f * u, ox + 15.5f * u, oy + 12.5f * u, paint)
        canvas.drawLine(ox + 8.5f * u, oy + 16f * u, ox + 13f * u, oy + 16f * u, paint)
    }

    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(cf: ColorFilter?) { paint.colorFilter = cf }
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/**
 * Нативный мультимодальный ИИ-помощник v2.7.0:
 * - Полный контекст приложения: расписание, текущая пара, ДЗ, долги, оценки с весами, заметки, личные дела и объявления.
 * - Gemini-style нижняя шторка выбора модели + «🔑 Добавить свой API-ключ» без прыжка скролла.
 * - Мультимодальность: фото (JPEG до 1024px), видео (до 3 ключевых кадров), файлы (текст/код/DOCX/PPTX/XLSX/PDF) и голосовой ввод / запись в .m4a.
 * - 3-уровневый быстрый фоллбэк: прямой OpenRouter / NVIDIA NIM → Cloudflare Worker (Whisper + Vision) → Pollinations (без VPN и без ключа).
 */
class AiAssistantUi(
    private val act: Activity,
    private val getPal: () -> Palette,
    private val getSgoSnap: () -> SgoSnapshot?,
    private val getEduSnap: () -> EduSusuSnapshot? = { null },
    private val haptic: (View) -> Unit,
    private val onStateChanged: () -> Unit,
    private val onScrollBottom: () -> Unit,
    private val onRequestPickAttachment: (String) -> Unit = DEFAULT_PICK,
    private val onRequestVoiceInput: () -> Unit = DEFAULT_VOICE,
    private val onNavigateSection: (Int) -> Unit = {}
) {
    companion object {
        private val DEFAULT_PICK: (String) -> Unit = {}
        private val DEFAULT_VOICE: () -> Unit = {}

        private const val AI_ENDPOINT = "https://chkpz-schedule.netlify.app/ai/chat"
        private const val OPENROUTER_ENDPOINT = "https://openrouter.ai/api/v1/chat/completions"
        private const val POLLINATIONS_ENDPOINT = "https://text.pollinations.ai/openai"
        private const val QWEN_OR_MODEL = "qwen/qwen3-32b:free"
        private const val LLAMA_OR_MODEL = "meta-llama/llama-3.3-70b-instruct:free"
        private const val GEMMA_OR_MODEL = "google/gemma-3-27b-it:free"
        private const val OPENROUTER_FREE_MODEL = "openrouter/free"
        private const val POLLINATIONS_FAST_MODEL = "openai-fast"
        private const val POLLINATIONS_STD_MODEL = "openai"
        private const val APP_USER_AGENT = "chkpz-schedule-android/3.2.2"
        private const val WORKER_COOLDOWN_MS = 45_000L
        @Volatile private var workerBlockedUntilMs: Long = 0L
        private const val PREFS = "chkpz_ai_prefs"
        private const val KEY_HISTORY = "history_v1"
        private const val KEY_THREADS = "threads_v1"
        private const val KEY_ACTIVE_THREAD = "active_thread_v1"
        private const val KEY_AI_MODE = "ai_mode"
        private const val KEY_API_KEY = "user_api_key"
        private const val KEY_MODEL_PREF = "model_pref"
        private const val MAX_THREADS = 12

        private const val MAX_ATTACHMENTS = 10
        private const val MAX_IMAGE_DIM = 1024
        private const val MAX_VIDEO_FRAME_DIM = 768
        private const val MAX_TEXT_CHARS = 16_000
        private const val MAX_AUDIO_BYTES = 6 * 1024 * 1024
        private const val MAX_RECORD_SECONDS = 120
        private const val REQ_RECORD_AUDIO_FALLBACK = 305

        private val TEXT_EXTENSIONS = setOf(
            "txt", "md", "markdown", "csv", "tsv", "json", "xml", "html", "htm",
            "css", "js", "mjs", "cjs", "ts", "tsx", "jsx", "py", "kt", "kts",
            "java", "c", "cpp", "cc", "cxx", "h", "hpp", "cs", "go", "rs", "php",
            "rb", "swift", "sql", "sh", "bash", "bat", "ps1", "yaml", "yml",
            "toml", "ini", "cfg", "conf", "log", "tex", "pas", "dpr", "gradle",
            "properties", "svg", "rtf"
        )

        val MODEL_SPECS = listOf(
            AiModelSpec("qwen38", "Qwen 3.8 27B"),
            AiModelSpec("llama33", "Llama 3.3 70B"),
            AiModelSpec("gemma4", "Gemma 4 26B")
        )

        val MODEL_OPTIONS = MODEL_SPECS.map { it.id to it.title }
    }

    val messages = ArrayList<AiChatMsg>()
    val pendingAttachments = ArrayList<AiAttachment>()
    private val threads = ArrayList<AiThread>()
    private var activeThreadId: String = "main"
    private var pendingPreset: String = "" // "" | "summary" | "cheatsheet"

    var busy: Boolean = false
        private set
    var errorMsg: String? = null
        private set
    var isRecording: Boolean = false
        private set

    private var draftText: String = ""
    private var processingAttachmentCount: Int = 0
    private var activeDialog: Dialog? = null
    var modelDropdownOpen: Boolean = false
        private set
    private var attachPopup: PopupWindow? = null
    private var composerInputRef: EditText? = null
    private var pinnedDropdownBody: LinearLayout? = null
    private var pinnedChevView: ImageView? = null
    private var pinnedAnimRoot: ViewGroup? = null

    private var mediaRecorder: MediaRecorder? = null
    private var recordFile: File? = null
    private var recordStartMs: Long = 0L
    private var recTimerView: TextView? = null
    private val uiHandler = Handler(Looper.getMainLooper())
    private val thumbCache = HashMap<String, Bitmap>()

    private val recTick = object : Runnable {
        override fun run() {
            if (!isRecording) return
            val elapsedSec = ((System.currentTimeMillis() - recordStartMs) / 1000L).coerceAtLeast(0L)
            recTimerView?.text = "Идёт запись ${formatSeconds(elapsedSec)}"
            if (elapsedSec >= MAX_RECORD_SECONDS) {
                stopVoiceRecording(attach = true)
                return
            }
            uiHandler.postDelayed(this, 500L)
        }
    }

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
        val sp = act.getSharedPreferences(PREFS, 0)
        val raw = sp.getString(KEY_MODEL_PREF, "") ?: ""
        return when (raw) {
            "qwen38", "llama33", "gemma4" -> raw
            else -> {
                sp.edit().putString(KEY_MODEL_PREF, "qwen38").apply()
                "qwen38"
            }
        }
    }

    fun setModelPref(pref: String) {
        val clean = if (pref in setOf("qwen38", "llama33", "gemma4")) pref else "qwen38"
        act.getSharedPreferences(PREFS, 0).edit()
            .putString(KEY_MODEL_PREF, clean)
            .apply()
    }

    fun activeModelLabel(): String = when (modelPref()) {
        "llama33" -> "Llama 3.3 70B"
        "gemma4" -> "Gemma 4 26B"
        else -> "Qwen 3.8 27B"
    }

    // #41: Режим ИИ («direct» — готовый ответ / «tutor» — пошаговый репетитор)
    fun aiMode(): String {
        val raw = act.getSharedPreferences(PREFS, 0).getString(KEY_AI_MODE, "direct") ?: "direct"
        return if (raw == "tutor") "tutor" else "direct"
    }

    fun setAiMode(mode: String) {
        val clean = if (mode == "tutor") "tutor" else "direct"
        act.getSharedPreferences(PREFS, 0).edit().putString(KEY_AI_MODE, clean).apply()
    }

    // #42: Несколько отдельных чатов/веток ИИ
    private fun activeThread(): AiThread {
        val existing = threads.firstOrNull { it.id == activeThreadId }
        if (existing != null) return existing
        if (threads.isEmpty()) {
            threads.add(AiThread("main", "Основной", System.currentTimeMillis()))
        }
        activeThreadId = threads.first().id
        return threads.first()
    }

    private fun syncMessagesFromActiveThread() {
        val t = activeThread()
        messages.clear()
        messages.addAll(t.messages)
    }

    private fun syncMessagesToActiveThread() {
        val t = activeThread()
        t.messages.clear()
        t.messages.addAll(messages)
        t.updatedAt = System.currentTimeMillis()
    }

    fun createNewThread() {
        if (busy || isRecording) return
        syncMessagesToActiveThread()
        val id = "t_${System.currentTimeMillis()}_${(100..999).random()}"
        val num = threads.size + 1
        val title = if (num == 1) "Основной" else "Чат $num"
        threads.add(0, AiThread(id, title, System.currentTimeMillis()))
        while (threads.size > MAX_THREADS) {
            threads.removeAt(threads.lastIndex)
        }
        activeThreadId = id
        pendingAttachments.clear()
        thumbCache.clear()
        pendingPreset = ""
        draftText = ""
        errorMsg = null
        syncMessagesFromActiveThread()
        saveHistory()
        onStateChanged()
    }

    fun switchThread(id: String) {
        if (busy || isRecording || id == activeThreadId) return
        if (threads.none { it.id == id }) return
        syncMessagesToActiveThread()
        activeThreadId = id
        pendingAttachments.clear()
        thumbCache.clear()
        pendingPreset = ""
        draftText = ""
        errorMsg = null
        syncMessagesFromActiveThread()
        saveHistory()
        onStateChanged()
        onScrollBottom()
    }

    fun deleteThread(id: String) {
        if (busy || isRecording) return
        if (threads.size <= 1) {
            clearHistory()
            return
        }
        val idx = threads.indexOfFirst { it.id == id }
        if (idx < 0) return
        val wasActive = (id == activeThreadId)
        threads.removeAt(idx)
        if (wasActive) {
            activeThreadId = threads.first().id
            pendingAttachments.clear()
            thumbCache.clear()
            pendingPreset = ""
            draftText = ""
            errorMsg = null
            syncMessagesFromActiveThread()
        }
        saveHistory()
        onStateChanged()
    }

    fun activatePresetAndPick(preset: String) {
        if (busy || isRecording) return
        pendingPreset = preset
        errorMsg = null
        if (pendingAttachments.isNotEmpty()) {
            sendPrompt(draftText, presetOverride = preset)
            return
        }
        onStateChanged()
        onRequestPickAttachment("file")
    }

    fun release() {
        if (isRecording) {
            stopVoiceRecording(attach = false)
        }
        dismissAttachPopover()
        try {
            activeDialog?.dismiss()
        } catch (_: Exception) {}
        activeDialog = null
        modelDropdownOpen = false
        pinnedDropdownBody = null
        pinnedChevView = null
        pinnedAnimRoot = null
        composerInputRef = null
        recTimerView = null
        uiHandler.removeCallbacks(recTick)
    }

    fun dismissAttachPopover(): Boolean {
        val p = attachPopup ?: return false
        attachPopup = null
        return try {
            if (p.isShowing) {
                p.dismiss()
                true
            } else false
        } catch (_: Exception) {
            false
        }
    }

    fun closeOverlays(): Boolean {
        if (dismissAttachPopover()) return true
        if (modelDropdownOpen) {
            setModelDropdownOpen(false, animate = true)
            return true
        }
        return false
    }

    private fun setModelDropdownOpen(open: Boolean, animate: Boolean = true) {
        if (modelDropdownOpen == open) return
        modelDropdownOpen = open
        val body = pinnedDropdownBody ?: return
        val chev = pinnedChevView
        val root = pinnedAnimRoot ?: (body.parent as? ViewGroup)
        if (animate && root != null) {
            try {
                val tr = AutoTransition().apply {
                    duration = 230L
                    interpolator = try {
                        PathInterpolator(0.22f, 1f, 0.36f, 1f)
                    } catch (_: Throwable) {
                        DecelerateInterpolator(1.6f)
                    }
                }
                TransitionManager.beginDelayedTransition(root, tr)
            } catch (_: Exception) {}
        }
        body.visibility = if (open) View.VISIBLE else View.GONE
        if (chev != null) {
            chev.animate().cancel()
            if (animate) {
                chev.animate()
                    .rotation(if (open) 180f else 0f)
                    .setDuration(220L)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
            } else {
                chev.rotation = if (open) 180f else 0f
            }
        }
    }

    private fun parseMsgArray(arr: JSONArray?): ArrayList<AiChatMsg> {
        val out = ArrayList<AiChatMsg>()
        if (arr == null) return out
        val start = (arr.length() - 24).coerceAtLeast(0)
        for (i in start until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val role = o.optString("role", "")
            val content = o.optString("content", "").trim()
            val modelLabel = o.optString("model", "").trim()
            val attSummary = o.optString("att", "").trim()
            val jumps = ArrayList<Int>()
            o.optJSONArray("jumps")?.let { ja ->
                for (j in 0 until ja.length()) {
                    val sec = ja.optInt(j, -1)
                    if (sec == 1 || sec == 3) jumps.add(sec)
                }
            }
            if ((role == "user" || role == "assistant") && content.isNotEmpty()) {
                out.add(AiChatMsg(role, content, modelLabel, attSummary, jumps))
            }
        }
        return out
    }

    private fun serializeMsgArray(list: List<AiChatMsg>): JSONArray {
        val arr = JSONArray()
        val tail = if (list.size > 24) list.subList(list.size - 24, list.size) else list
        for (m in tail) {
            val obj = JSONObject().put("role", m.role).put("content", m.content)
            if (m.modelLabel.isNotBlank()) obj.put("model", m.modelLabel)
            if (m.attachmentSummary.isNotBlank()) obj.put("att", m.attachmentSummary)
            if (m.jumpSections.isNotEmpty()) {
                val ja = JSONArray()
                for (sec in m.jumpSections) ja.put(sec)
                obj.put("jumps", ja)
            }
            arr.put(obj)
        }
        return arr
    }

    private fun loadHistory() {
        threads.clear()
        messages.clear()
        val sp = act.getSharedPreferences(PREFS, 0)
        val rawThreads = sp.getString(KEY_THREADS, null)
        if (!rawThreads.isNullOrBlank()) {
            try {
                val arr = JSONArray(rawThreads)
                for (i in 0 until arr.length().coerceAtMost(MAX_THREADS)) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id", "").trim().ifBlank { "t_$i" }
                    val title = o.optString("title", "").trim().ifBlank { if (i == 0) "Основной" else "Чат ${i + 1}" }
                    val upd = o.optLong("updatedAt", System.currentTimeMillis())
                    val msgs = parseMsgArray(o.optJSONArray("messages"))
                    threads.add(AiThread(id, title, upd, msgs))
                }
            } catch (_: Exception) {}
        }
        if (threads.isEmpty()) {
            val legacyRaw = sp.getString(KEY_HISTORY, null)
            val legacyMsgs = try {
                if (!legacyRaw.isNullOrBlank()) parseMsgArray(JSONArray(legacyRaw)) else ArrayList()
            } catch (_: Exception) { ArrayList() }
            threads.add(AiThread("main", "Основной", System.currentTimeMillis(), legacyMsgs))
        }
        val savedActive = sp.getString(KEY_ACTIVE_THREAD, null)
        activeThreadId = if (!savedActive.isNullOrBlank() && threads.any { it.id == savedActive }) savedActive else threads.first().id
        syncMessagesFromActiveThread()
    }

    private fun saveHistory() {
        try {
            syncMessagesToActiveThread()
            val tArr = JSONArray()
            for (t in threads.take(MAX_THREADS)) {
                tArr.put(
                    JSONObject()
                        .put("id", t.id)
                        .put("title", t.title)
                        .put("updatedAt", t.updatedAt)
                        .put("messages", serializeMsgArray(t.messages))
                )
            }
            act.getSharedPreferences(PREFS, 0).edit()
                .putString(KEY_THREADS, tArr.toString())
                .putString(KEY_ACTIVE_THREAD, activeThreadId)
                .putString(KEY_HISTORY, serializeMsgArray(messages).toString())
                .apply()
        } catch (_: Exception) {}
    }

    fun clearHistory() {
        if (busy) return
        if (isRecording) stopVoiceRecording(attach = false)
        messages.clear()
        val t = activeThread()
        t.messages.clear()
        if (threads.size == 1) t.title = "Основной"
        pendingAttachments.clear()
        thumbCache.clear()
        pendingPreset = ""
        draftText = ""
        errorMsg = null
        saveHistory()
        onStateChanged()
    }

    // =========================================================================
    // МУЛЬТИМОДАЛЬНЫЕ ВЛОЖЕНИЯ (ФОТО, ВИДЕО, ФАЙЛЫ) И ГОЛОСОВОЙ ВВОД / ЗАПИСЬ
    // =========================================================================

    fun handleSpeechResultText(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        draftText = if (draftText.isBlank()) clean else "${draftText.trimEnd()} $clean"
        errorMsg = null
        onStateChanged()
    }

    fun onRecordAudioPermissionResult(granted: Boolean) {
        if (granted) {
            startVoiceRecording()
        } else {
            Toast.makeText(act, "Разрешите доступ к микрофону для записи голоса", Toast.LENGTH_SHORT).show()
        }
    }

    fun startVoiceRecording(): Boolean {
        if (busy || isRecording) return false
        if (act.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            triggerVoicePermissionOrFallback()
            return false
        }
        if (pendingAttachments.size >= MAX_ATTACHMENTS) {
            Toast.makeText(act, "Максимум $MAX_ATTACHMENTS вложений за раз", Toast.LENGTH_SHORT).show()
            return false
        }
        val outFile = File(act.cacheDir, "ai_voice_${System.currentTimeMillis()}.m4a")
        return try {
            val mr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(act)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            mr.setAudioSource(MediaRecorder.AudioSource.MIC)
            mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            mr.setAudioChannels(1)
            mr.setAudioSamplingRate(16_000)
            mr.setAudioEncodingBitRate(32_000)
            mr.setOutputFile(outFile.absolutePath)
            mr.prepare()
            mr.start()

            mediaRecorder = mr
            recordFile = outFile
            recordStartMs = System.currentTimeMillis()
            isRecording = true
            errorMsg = null
            onStateChanged()
            uiHandler.removeCallbacks(recTick)
            uiHandler.postDelayed(recTick, 500L)
            true
        } catch (e: Exception) {
            try { mediaRecorder?.release() } catch (_: Exception) {}
            mediaRecorder = null
            try { outFile.delete() } catch (_: Exception) {}
            recordFile = null
            isRecording = false
            Toast.makeText(act, "Не удалось начать запись: ${e.message ?: "ошибка микрофона"}", Toast.LENGTH_SHORT).show()
            onStateChanged()
            false
        }
    }

    fun stopVoiceRecording(attach: Boolean = true) {
        if (!isRecording && mediaRecorder == null) return
        uiHandler.removeCallbacks(recTick)
        val elapsedSec = ((System.currentTimeMillis() - recordStartMs) / 1000L).coerceAtLeast(1L)
        val mr = mediaRecorder
        val file = recordFile
        mediaRecorder = null
        recordFile = null
        isRecording = false
        recTimerView = null

        var stopOk = true
        if (mr != null) {
            try {
                mr.stop()
            } catch (_: RuntimeException) {
                stopOk = false
            } finally {
                try { mr.reset() } catch (_: Exception) {}
                try { mr.release() } catch (_: Exception) {}
            }
        }

        if (!attach || !stopOk || file == null || !file.exists()) {
            try { file?.delete() } catch (_: Exception) {}
            if (attach && !stopOk) {
                Toast.makeText(act, "Запись слишком короткая", Toast.LENGTH_SHORT).show()
            }
            onStateChanged()
            return
        }

        processingAttachmentCount++
        onStateChanged()
        Thread {
            var added: AiAttachment? = null
            var failReason: String? = null
            try {
                val len = file.length()
                if (len < 256L) {
                    failReason = "Запись слишком короткая"
                } else if (len > MAX_AUDIO_BYTES) {
                    failReason = "Голосовое сообщение слишком большое"
                } else {
                    val bytes = file.readBytes()
                    val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                    val durLabel = formatSeconds(elapsedSec)
                    added = AiAttachment(
                        kind = "audio",
                        name = "Голосовое $durLabel",
                        mime = "audio/mp4",
                        textContent = "Голосовое сообщение ($durLabel)",
                        audioBase64 = b64,
                        sizeBytes = bytes.size.toLong()
                    )
                }
            } catch (e: Exception) {
                failReason = e.message ?: "Ошибка чтения аудио"
            } finally {
                try { file.delete() } catch (_: Exception) {}
            }
            val finalAdded = added
            val finalFail = failReason
            act.runOnUiThread {
                processingAttachmentCount = (processingAttachmentCount - 1).coerceAtLeast(0)
                if (act.isFinishing || act.isDestroyed) return@runOnUiThread
                if (finalAdded != null) {
                    if (pendingAttachments.size < MAX_ATTACHMENTS) {
                        pendingAttachments.add(finalAdded)
                    }
                } else if (!finalFail.isNullOrBlank()) {
                    Toast.makeText(act, finalFail, Toast.LENGTH_SHORT).show()
                }
                onStateChanged()
            }
        }.start()
    }

    private fun triggerVoicePermissionOrFallback() {
        if (onRequestVoiceInput !== DEFAULT_VOICE) {
            onRequestVoiceInput()
        } else {
            try {
                act.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_RECORD_AUDIO_FALLBACK)
            } catch (_: Exception) {
                Toast.makeText(act, "Разрешите доступ к микрофону", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun remainingAttachmentSlots(): Int =
        (MAX_ATTACHMENTS - pendingAttachments.size - processingAttachmentCount).coerceAtLeast(0)

    fun addAttachmentFromUri(uri: Uri, forcedKind: String? = null) {
        addAttachmentsFromUris(listOf(uri), forcedKind)
    }

    fun addAttachmentsFromUris(uris: List<Uri>, forcedKind: String? = null) {
        if (uris.isEmpty()) return
        if (busy) {
            Toast.makeText(act, "Дождитесь ответа ИИ", Toast.LENGTH_SHORT).show()
            return
        }
        val slots = remainingAttachmentSlots()
        if (slots <= 0) {
            Toast.makeText(act, "Максимум $MAX_ATTACHMENTS вложений за раз", Toast.LENGTH_SHORT).show()
            return
        }
        val batch = uris.take(slots)
        val skipped = uris.size - batch.size
        processingAttachmentCount += batch.size
        errorMsg = null
        onStateChanged()

        Thread {
            var addedCount = 0
            var singleAddedName = ""
            var firstFailMsg: String? = null

            for (uri in batch) {
                var result: AiAttachment? = null
                var failMsg: String? = null
                var tempFile: File? = null
                try {
                    val meta = queryUriMeta(uri)
                    val mime = meta.mime.lowercase(Locale.ROOT)
                    val ext = meta.name.substringAfterLast('.', "").lowercase(Locale.ROOT)
                    val kind = when {
                        forcedKind == "image" -> "image"
                        forcedKind == "video" -> "video"
                        forcedKind == "audio" -> "audio"
                        mime.startsWith("image/") || ext in setOf("jpg", "jpeg", "png", "webp", "bmp", "heic", "heif", "avif", "gif") -> "image"
                        mime.startsWith("video/") || ext in setOf("mp4", "mkv", "mov", "webm", "3gp", "avi", "m4v") -> "video"
                        mime.startsWith("audio/") || ext in setOf("m4a", "mp3", "wav", "ogg", "aac", "opus", "flac") -> "audio"
                        else -> "file"
                    }

                    // Однопроходное копирование content:// URI в локальный кэш-файл:
                    // решает ошибки повторного openInputStream на MIUI/HyperOS/Samsung/Google Photos,
                    // истечение временных прав URI и чтение HEIC/видео через MediaMetadataRetriever.
                    val maxCopyBytes = when (kind) {
                        "video" -> 40L * 1024L * 1024L
                        "image" -> 22L * 1024L * 1024L
                        else -> 12L * 1024L * 1024L
                    }
                    tempFile = copyUriToTempFile(uri, maxCopyBytes)
                    val localFile = tempFile
                    if (localFile == null || !localFile.exists() || localFile.length() <= 0L) {
                        throw RuntimeException("Нет доступа к файлу или он пуст")
                    }
                    val actualSize = if (meta.size > 0L) meta.size else localFile.length()

                    result = when (kind) {
                        "image" -> processImageFile(localFile, uri, meta.name, actualSize)
                        "video" -> processVideoFile(localFile, uri, meta.name, mime, actualSize)
                        "audio" -> processAudioFile(localFile, meta.name, mime, actualSize)
                        else -> processFileFromLocal(localFile, meta.name, mime, ext, actualSize)
                    }
                } catch (e: Exception) {
                    failMsg = e.message?.take(110) ?: "Не удалось обработать вложение"
                } finally {
                    try { tempFile?.delete() } catch (_: Exception) {}
                }

                val itemResult = result
                val itemFail = failMsg
                if (itemResult != null) {
                    addedCount++
                    if (addedCount == 1) singleAddedName = itemResult.name
                } else if (firstFailMsg == null && !itemFail.isNullOrBlank()) {
                    firstFailMsg = itemFail
                }

                act.runOnUiThread {
                    processingAttachmentCount = (processingAttachmentCount - 1).coerceAtLeast(0)
                    if (act.isFinishing || act.isDestroyed) return@runOnUiThread
                    if (itemResult != null && pendingAttachments.size < MAX_ATTACHMENTS) {
                        pendingAttachments.add(itemResult)
                    }
                    onStateChanged()
                }
            }

            val finalAdded = addedCount
            val finalSingleName = singleAddedName
            val finalFail = firstFailMsg
            act.runOnUiThread {
                if (act.isFinishing || act.isDestroyed) return@runOnUiThread
                val msg = when {
                    finalAdded == 1 && skipped == 0 -> "Прикреплено: $finalSingleName"
                    finalAdded > 1 && skipped == 0 -> "Прикреплено вложений: $finalAdded"
                    finalAdded >= 1 && skipped > 0 -> "Прикреплено: $finalAdded (лимит $MAX_ATTACHMENTS)"
                    else -> finalFail ?: "Не удалось прикрепить файлы"
                }
                Toast.makeText(act, msg, Toast.LENGTH_SHORT).show()
            }
        }.start()
    }

    fun addTextAttachment(rawText: String, title: String = "Текст.txt") {
        val clean = rawText.trim()
        if (clean.isEmpty()) return
        if (busy) {
            Toast.makeText(act, "Дождитесь ответа ИИ", Toast.LENGTH_SHORT).show()
            return
        }
        if (pendingAttachments.size >= MAX_ATTACHMENTS) {
            Toast.makeText(act, "Максимум $MAX_ATTACHMENTS вложений за раз", Toast.LENGTH_SHORT).show()
            return
        }
        val clipped = clean.take(MAX_TEXT_CHARS)
        val safeName = title.trim().ifBlank { "Текст.txt" }
        pendingAttachments.add(
            AiAttachment(
                kind = "file",
                name = safeName,
                mime = "text/plain",
                textContent = clipped,
                sizeBytes = clipped.toByteArray(Charsets.UTF_8).size.toLong()
            )
        )
        Toast.makeText(act, "Текст прикреплён", Toast.LENGTH_SHORT).show()
        onStateChanged()
    }

    private fun openUriStreamSafe(uri: Uri): InputStream? {
        try {
            val s = act.contentResolver.openInputStream(uri)
            if (s != null) return s
        } catch (_: Exception) {}
        return try {
            act.contentResolver.openAssetFileDescriptor(uri, "r")?.createInputStream()
        } catch (_: Exception) {
            null
        }
    }

    private fun copyUriToTempFile(uri: Uri, maxBytes: Long): File? {
        val input = openUriStreamSafe(uri) ?: return null
        val out = File(act.cacheDir, "ai_att_${System.currentTimeMillis()}_${(Math.random() * 10000).toInt()}.tmp")
        return try {
            input.use { src ->
                FileOutputStream(out).use { dst ->
                    val buf = ByteArray(16 * 1024)
                    var total = 0L
                    while (total < maxBytes) {
                        val toRead = min(buf.size.toLong(), maxBytes - total).toInt()
                        val n = src.read(buf, 0, toRead)
                        if (n <= 0) break
                        dst.write(buf, 0, n)
                        total += n
                    }
                    dst.flush()
                }
            }
            if (out.length() > 0L) out else {
                try { out.delete() } catch (_: Exception) {}
                null
            }
        } catch (_: Exception) {
            try { out.delete() } catch (_: Exception) {}
            null
        }
    }

    private data class UriMeta(val name: String, val size: Long, val mime: String)

    private fun queryUriMeta(uri: Uri): UriMeta {
        var name = ""
        var size = 0L
        val mime = try { act.contentResolver.getType(uri) ?: "" } catch (_: Exception) { "" }
        try {
            act.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val si = c.getColumnIndex(OpenableColumns.SIZE)
                    if (ni >= 0 && !c.isNull(ni)) name = c.getString(ni)?.trim() ?: ""
                    if (si >= 0 && !c.isNull(si)) size = c.getLong(si).coerceAtLeast(0L)
                }
            }
        } catch (_: Exception) {}
        if (name.isBlank()) {
            name = uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':')?.trim().orEmpty()
        }
        if (name.isBlank()) {
            name = when {
                mime.startsWith("image/") -> "photo.jpg"
                mime.startsWith("video/") -> "video.mp4"
                mime.startsWith("audio/") -> "audio.m4a"
                else -> "file"
            }
        }
        return UriMeta(name, size, mime)
    }

    private fun processImageFile(file: File, uri: Uri, name: String, rawSize: Long): AiAttachment {
        var bmp: Bitmap? = null
        var decodedByImageDecoder = false

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val srcW = bounds.outWidth
        val srcH = bounds.outHeight
        if (srcW > 0 && srcH > 0) {
            var sample = 1
            while ((srcW / (sample * 2)) >= MAX_IMAGE_DIM || (srcH / (sample * 2)) >= MAX_IMAGE_DIM) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            bmp = try { BitmapFactory.decodeFile(file.absolutePath, opts) } catch (_: Throwable) { null }
        }

        // Фоллбэк на ImageDecoder (API 28+): корректно декодирует HEIC / HEIF / AVIF с камер Samsung/Xiaomi/Pixel
        if (bmp == null && Build.VERSION.SDK_INT >= 28) {
            bmp = try {
                val src = ImageDecoder.createSource(file)
                ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val w = info.size.width
                    val h = info.size.height
                    val longest = max(w, h)
                    if (longest > MAX_IMAGE_DIM) {
                        val ratio = MAX_IMAGE_DIM.toFloat() / longest.toFloat()
                        decoder.setTargetSize(
                            (w * ratio).roundToInt().coerceAtLeast(1),
                            (h * ratio).roundToInt().coerceAtLeast(1)
                        )
                    }
                }
            } catch (_: Throwable) {
                try {
                    val src = ImageDecoder.createSource(act.contentResolver, uri)
                    ImageDecoder.decodeBitmap(src) { decoder, _, _ ->
                        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    }
                } catch (_: Throwable) {
                    null
                }
            }
            if (bmp != null) decodedByImageDecoder = true
        }

        var working = bmp ?: throw RuntimeException("Не удалось декодировать фото (формат не поддерживается)")

        if (!decodedByImageDecoder) {
            val rotation = readExifRotationFile(file)
            if (rotation != 0) {
                val mat = Matrix().apply { postRotate(rotation.toFloat()) }
                val rotated = Bitmap.createBitmap(working, 0, 0, working.width, working.height, mat, true)
                if (rotated !== working) working.recycle()
                working = rotated
            }
        }

        val scaled = scaleBitmapMax(working, MAX_IMAGE_DIM)
        if (scaled !== working) working.recycle()

        val jpegBytes = ByteArrayOutputStream().use { baos ->
            scaled.compress(Bitmap.CompressFormat.JPEG, 82, baos)
            baos.toByteArray()
        }
        scaled.recycle()

        val b64 = Base64.encodeToString(jpegBytes, Base64.NO_WRAP)
        val dataUrl = "data:image/jpeg;base64,$b64"
        return AiAttachment(
            kind = "image",
            name = name,
            mime = "image/jpeg",
            imageDataUrls = listOf(dataUrl),
            sizeBytes = if (rawSize > 0L) rawSize else jpegBytes.size.toLong()
        )
    }

    private fun readExifRotationFile(file: File): Int {
        return try {
            when (ExifInterface(file.absolutePath).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90
                ExifInterface.ORIENTATION_ROTATE_180 -> 180
                ExifInterface.ORIENTATION_ROTATE_270 -> 270
                else -> 0
            }
        } catch (_: Exception) {
            0
        }
    }

    private fun scaleBitmapMax(bmp: Bitmap, maxDim: Int): Bitmap {
        val w = bmp.width
        val h = bmp.height
        val longest = max(w, h)
        if (longest <= maxDim) return bmp
        val ratio = maxDim.toFloat() / longest.toFloat()
        val nw = (w * ratio).roundToInt().coerceAtLeast(1)
        val nh = (h * ratio).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bmp, nw, nh, true)
    }

    private fun processVideoFile(file: File, uri: Uri, name: String, mime: String, rawSize: Long): AiAttachment {
        val retriever = MediaMetadataRetriever()
        val frames = ArrayList<String>()
        var durationMs = 0L
        try {
            try {
                retriever.setDataSource(file.absolutePath)
            } catch (_: Exception) {
                retriever.setDataSource(act, uri)
            }
            durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val timestampsUs: List<Long> = when {
                durationMs > 1_500L -> listOf(
                    (durationMs * 0.15).toLong() * 1000L,
                    (durationMs * 0.50).toLong() * 1000L,
                    (durationMs * 0.85).toLong() * 1000L
                )
                durationMs > 400L -> listOf(0L, (durationMs * 0.50).toLong() * 1000L)
                else -> listOf(0L)
            }
            for (tsUs in timestampsUs) {
                val rawFrame = try {
                    retriever.getFrameAtTime(tsUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                        ?: retriever.getFrameAtTime(tsUs)
                } catch (_: Exception) {
                    null
                }
                if (rawFrame != null) {
                    val scaled = scaleBitmapMax(rawFrame, MAX_VIDEO_FRAME_DIM)
                    if (scaled !== rawFrame) rawFrame.recycle()
                    val jpeg = ByteArrayOutputStream().use { baos ->
                        scaled.compress(Bitmap.CompressFormat.JPEG, 78, baos)
                        baos.toByteArray()
                    }
                    scaled.recycle()
                    frames.add("data:image/jpeg;base64,${Base64.encodeToString(jpeg, Base64.NO_WRAP)}")
                }
            }
        } catch (_: Exception) {
            // Продолжаем с метаданными видео, если кодек устройства не декодирует кадры
        } finally {
            try { retriever.release() } catch (_: Exception) {}
        }

        val durStr = if (durationMs > 0L) formatSeconds(durationMs / 1000L) else "неизв."
        val metaText = if (frames.isNotEmpty()) {
            "Видео «$name» (длительность $durStr, извлечено ${frames.size} ключевых кадра(ов) по порядку)."
        } else {
            "Видео «$name» (длительность $durStr, ${formatBytes(rawSize)}). Кадры не удалось декодировать на устройстве."
        }
        return AiAttachment(
            kind = "video",
            name = name,
            mime = mime.ifBlank { "video/mp4" },
            textContent = metaText,
            imageDataUrls = frames,
            sizeBytes = rawSize
        )
    }

    private fun processAudioFile(file: File, name: String, mime: String, rawSize: Long): AiAttachment {
        val bytes = readBoundedBytesFile(file, MAX_AUDIO_BYTES)
            ?: throw RuntimeException("Не удалось прочитать аудио")
        if (bytes.isEmpty()) throw RuntimeException("Пустой аудиофайл")
        val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
        return AiAttachment(
            kind = "audio",
            name = name,
            mime = mime.ifBlank { "audio/mp4" },
            textContent = "Аудиофайл «$name» (${formatBytes(bytes.size.toLong())})",
            audioBase64 = b64,
            sizeBytes = if (rawSize > 0L) rawSize else bytes.size.toLong()
        )
    }

    private fun processFileFromLocal(file: File, name: String, mime: String, ext: String, rawSize: Long): AiAttachment {
        val isDocx = ext == "docx" || mime == "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        val isPptx = ext == "pptx" || mime == "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        val isXlsx = ext == "xlsx" || mime == "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        val isPdf = ext == "pdf" || mime == "application/pdf"
        val isText = ext in TEXT_EXTENSIONS ||
            mime.startsWith("text/") ||
            mime.contains("json") ||
            mime.contains("xml") ||
            mime.contains("javascript") ||
            mime.contains("csv")

        val extracted = when {
            isDocx -> extractOfficeZipTextFile(file, "word/document.xml")
            isPptx -> extractOfficeZipTextFile(file, "ppt/slides/slide")
            isXlsx -> extractOfficeZipTextFile(file, "xl/sharedStrings.xml")
            isPdf -> {
                val bytes = readBoundedBytesFile(file, 4 * 1024 * 1024)
                val txt = if (bytes != null) extractPdfTextBestEffort(bytes) else ""
                if (txt.length >= 20) txt
                else "PDF-документ «$name» (${formatBytes(rawSize)}). Текст внутри PDF недоступен напрямую (возможно, скан или шрифтовая кодировка)."
            }
            isText -> {
                val bytes = readBoundedBytesFile(file, 256 * 1024)
                var txt = if (bytes != null) String(bytes, Charsets.UTF_8).removePrefix("\uFEFF") else ""
                if (ext == "rtf") txt = stripRtfSimple(txt)
                txt.trim().take(MAX_TEXT_CHARS)
            }
            else -> {
                val probe = readBoundedBytesFile(file, 128 * 1024)
                if (probe != null && looksLikeText(probe)) {
                    String(probe, Charsets.UTF_8).removePrefix("\uFEFF").trim().take(MAX_TEXT_CHARS)
                } else {
                    "Файл «$name» (тип: ${mime.ifBlank { ext.ifBlank { "binary" } }}, размер: ${formatBytes(rawSize)})."
                }
            }
        }

        val cleanText = extracted.trim().take(MAX_TEXT_CHARS).ifBlank {
            "Файл «$name» (${formatBytes(rawSize)})."
        }
        return AiAttachment(
            kind = "file",
            name = name,
            mime = mime.ifBlank { "application/octet-stream" },
            textContent = cleanText,
            sizeBytes = rawSize
        )
    }

    private fun readBoundedBytesFile(file: File, maxBytes: Int): ByteArray? {
        return try {
            FileInputStream(file).use { input ->
                val baos = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0
                while (total < maxBytes) {
                    val toRead = min(buf.size, maxBytes - total)
                    val n = input.read(buf, 0, toRead)
                    if (n <= 0) break
                    baos.write(buf, 0, n)
                    total += n
                }
                baos.toByteArray()
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun extractOfficeZipTextFile(file: File, entryPrefix: String): String {
        val sb = StringBuilder()
        try {
            FileInputStream(file).use { raw ->
                ZipInputStream(raw).use { zis ->
                    val maxTotalBytes = 2 * 1024 * 1024
                    var readTotal = 0
                    val buf = ByteArray(4096)
                    while (true) {
                        val entry = zis.nextEntry ?: break
                        val ename = entry.name ?: ""
                        val match = if (entryPrefix.endsWith(".xml")) {
                            ename == entryPrefix
                        } else {
                            ename.startsWith(entryPrefix) && ename.endsWith(".xml")
                        }
                        if (match && !entry.isDirectory) {
                            val baos = ByteArrayOutputStream()
                            while (readTotal < maxTotalBytes) {
                                val n = zis.read(buf)
                                if (n <= 0) break
                                baos.write(buf, 0, n)
                                readTotal += n
                            }
                            val xml = baos.toString("UTF-8")
                            val text = stripOfficeXml(xml)
                            if (text.isNotBlank()) {
                                if (sb.isNotEmpty()) sb.append("\n\n")
                                sb.append(text)
                            }
                            if (sb.length >= MAX_TEXT_CHARS) break
                        }
                        zis.closeEntry()
                    }
                }
            }
        } catch (_: Exception) {}
        return sb.toString().trim().take(MAX_TEXT_CHARS)
    }

    private fun stripOfficeXml(xml: String): String {
        var t = xml
        t = Regex("""</w:p>|</a:p>|</si>|<w:br[^>]*/?>|<a:br[^>]*/?>|</w:tr>""").replace(t, "\n")
        t = Regex("""</w:tc>|<w:tab[^>]*/?>""").replace(t, "\t")
        t = Regex("""<[^>]+>""").replace(t, "")
        t = decodeXmlEntities(t)
        t = Regex("""[ \t]+\n""").replace(t, "\n")
        t = Regex("""\n{3,}""").replace(t, "\n\n")
        return t.trim()
    }

    private fun decodeXmlEntities(s: String): String {
        var out = s.replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&nbsp;", " ")
        out = Regex("""&#(\d+);""").replace(out) { m ->
            val code = m.groupValues[1].toIntOrNull()
            if (code != null && code in 9..65535) code.toChar().toString() else ""
        }
        out = Regex("""&#x([0-9a-fA-F]+);""").replace(out) { m ->
            val code = m.groupValues[1].toIntOrNull(16)
            if (code != null && code in 9..65535) code.toChar().toString() else ""
        }
        return out
    }

    private fun stripRtfSimple(rtf: String): String {
        var t = rtf.replace("\\par", "\n").replace("\\line", "\n")
        t = Regex("""\\[a-zA-Z]+-?\d* ?""").replace(t, "")
        t = t.replace("{", "").replace("}", "")
        return Regex("""\n{3,}""").replace(t, "\n\n").trim()
    }

    private fun looksLikeText(bytes: ByteArray): Boolean {
        if (bytes.isEmpty()) return false
        val limit = min(bytes.size, 2048)
        var printable = 0
        for (i in 0 until limit) {
            val b = bytes[i].toInt() and 0xFF
            if (b == 0) return false
            if (b == 9 || b == 10 || b == 13 || b >= 32) printable++
        }
        return printable * 100 / limit >= 85
    }

    private fun extractPdfTextBestEffort(bytes: ByteArray): String {
        val raw = String(bytes, Charsets.ISO_8859_1)
        val out = StringBuilder()
        val streamMarker = "stream"
        val endMarker = "endstream"
        var pos = 0
        var streamsChecked = 0

        fun collectPdfLiterals(chunk: String) {
            if (out.length >= MAX_TEXT_CHARS) return
            val sb = StringBuilder()
            var i = 0
            val n = chunk.length
            while (i < n && sb.length < 4000) {
                if (chunk[i] == '(') {
                    i++
                    val lit = StringBuilder()
                    var depth = 1
                    while (i < n && depth > 0 && lit.length < 500) {
                        val c = chunk[i]
                        if (c == '\\' && i + 1 < n) {
                            val next = chunk[i + 1]
                            when (next) {
                                'n' -> lit.append('\n')
                                'r' -> lit.append('\r')
                                't' -> lit.append('\t')
                                '(', ')', '\\' -> lit.append(next)
                                else -> lit.append(next)
                            }
                            i += 2
                        } else {
                            if (c == '(') depth++
                            else if (c == ')') {
                                depth--
                                if (depth == 0) { i++; break }
                            }
                            lit.append(c)
                            i++
                        }
                    }
                    val token = lit.toString().trim()
                    if (token.length >= 2 && token.count { it.isLetterOrDigit() || it in " .,;:!?-()/%+=*" } * 100 / token.length >= 75) {
                        if (sb.isNotEmpty() && !sb.endsWith("\n")) sb.append(' ')
                        sb.append(token)
                    }
                } else {
                    i++
                }
            }
            val cleaned = sb.toString().trim()
            if (cleaned.length >= 4) {
                if (out.isNotEmpty()) out.append('\n')
                out.append(cleaned)
            }
        }

        while (pos < raw.length && streamsChecked < 60 && out.length < MAX_TEXT_CHARS) {
            val sIdx = raw.indexOf(streamMarker, pos)
            if (sIdx < 0) break
            var dataStart = sIdx + streamMarker.length
            if (dataStart < raw.length && raw[dataStart] == '\r') dataStart++
            if (dataStart < raw.length && raw[dataStart] == '\n') dataStart++
            val eIdx = raw.indexOf(endMarker, dataStart)
            if (eIdx < 0) break
            pos = eIdx + endMarker.length
            streamsChecked++

            val len = eIdx - dataStart
            if (len <= 0 || len > 512 * 1024) continue
            val slice = bytes.copyOfRange(dataStart, eIdx)
            val decoded = tryInflateBytes(slice) ?: slice
            val textUtf = String(decoded, Charsets.UTF_8)
            if (textUtf.contains("Tj") || textUtf.contains("TJ") || textUtf.contains("BT")) {
                collectPdfLiterals(textUtf)
            }
        }
        return Regex("""\n{3,}""").replace(out.toString(), "\n\n").trim().take(MAX_TEXT_CHARS)
    }

    private fun tryInflateBytes(input: ByteArray): ByteArray? {
        val inflater = Inflater()
        return try {
            inflater.setInput(input)
            val baos = ByteArrayOutputStream()
            val buf = ByteArray(4096)
            var total = 0
            while (!inflater.finished() && total < 256 * 1024) {
                val n = inflater.inflate(buf)
                if (n <= 0) break
                baos.write(buf, 0, n)
                total += n
            }
            if (total > 0) baos.toByteArray() else null
        } catch (_: Exception) {
            null
        } finally {
            inflater.end()
        }
    }

    private fun formatSeconds(sec: Long): String {
        val s = sec.coerceAtLeast(0L)
        return "%02d:%02d".format(Locale.US, s / 60L, s % 60L)
    }

    private fun formatBytes(bytes: Long): String {
        return when {
            bytes <= 0L -> "—"
            bytes < 1024L -> "$bytes Б"
            bytes < 1024L * 1024L -> "${(bytes / 1024.0).roundToInt()} КБ"
            else -> "%.1f МБ".format(Locale.US, bytes / (1024.0 * 1024.0))
        }
    }

    private fun getOrDecodeThumbnail(dataUrl: String): Bitmap? {
        thumbCache[dataUrl]?.let { if (!it.isRecycled) return it }
        return try {
            val comma = dataUrl.indexOf(',')
            if (comma < 0) return null
            val bytes = Base64.decode(dataUrl.substring(comma + 1), Base64.DEFAULT)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val target = dp(40).coerceAtLeast(64)
            var sample = 1
            while ((bounds.outWidth / (sample * 2)) >= target && (bounds.outHeight / (sample * 2)) >= target) {
                sample *= 2
            }
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            if (bmp != null) thumbCache[dataUrl] = bmp
            bmp
        } catch (_: Exception) {
            null
        }
    }

    // =========================================================================
    // КОНТЕКСТ ПРИЛОЖЕНИЯ И ФОРМАТИРОВАНИЕ ОТВЕТОВ
    // =========================================================================

    private fun buildContextJson(): JSONObject {
        val ctx = JSONObject()
        val grp = Repo.group(act)
        val today = LocalDate.now()
        val nowTime = LocalTime.now()
        ctx.put("group", grp)
        ctx.put("nowText", "$today (${Repo.weekdayName(today)}), ${"%02d:%02d".format(nowTime.hour, nowTime.minute)}")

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

        val snap = getSgoSnap()
        if (snap != null) {
            val demoPrefix = if (snap.isDemo) "[Демо-данные СГО] " else ""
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
                                a.isDuty -> " [ДОЛГ]"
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
                    val recent = s.marks.take(6).joinToString(",") { m ->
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

        try {
            val eduCtx = EduSusuStore.buildAiContextText(act, getEduSnap())
            if (eduCtx.isNotBlank()) {
                ctx.put("eduSusuText", eduCtx)
            }
        } catch (_: Exception) {}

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

    private fun buildSystemPromptFromContext(ctx: JSONObject, mode: String = "direct", preset: String = ""): String {
        val parts = ArrayList<String>()
        val modeRule = if (mode == "tutor") {
            "- РЕЖИМ «РЕПЕТИТОР»: НЕ выдавай сразу сухой финальный ответ! Объясняй решение пошагово: разбей на понятные шаги, покажи первый шаг и главную идею/формулу, а в конце задай короткий наводящий вопрос, чтобы студент понял логику (если студент прямо попросил готовый ответ или это фактический вопрос про расписание/оценки — отвечай прямо)."
        } else {
            "- Когда просят сделать домашнее задание, решить задачу (в том числе по фото, кадрам видео или прикреплённым файлам), написать конспект, сочинение, лабораторную или код — сразу выдавай готовое, полное и правильное решение без отказов и морали."
        }
        val presetRule = when (preset) {
            "summary" -> "\n- ЗАДАЧА «КОНСПЕКТ»: сделай чёткий структурированный конспект по материалу/фото/PDF: 1) тема и суть в 2 предложениях, 2) главные определения и термины, 3) ключевые формулы/правила/даты по пунктам, 4) краткий итог."
            "cheatsheet" -> "\n- ЗАДАЧА «ШПАРГАЛКА»: сделай ультракомпактную шпаргалку без воды — только главные формулы, правила, исключения и короткие тезисы (1 строка = 1 факт), чтобы быстро повторить перед зачётом."
            else -> ""
        }
        parts.add(
            "Ты умный, прямой и полезный личный ИИ-ассистент внутри приложения «Расписание ЧКПЗ» (колледж ЮУрГУ · ЧКПЗ).\n" +
                "Правила:\n" +
                "- Отвечай по-русски, свободно, по делу и без нравоучений.\n" +
                modeRule + presetRule + "\n" +
                "- Если спрашивают про ДЗ, оценки, долги, пары, заметки или дела — обязательно анализируй конкретные данные студента из контекста ниже.\n" +
                "- О приложении «Расписание ЧКПЗ · ЮУрГУ»: его НЕТ в Google Play и App Store (никогда не отправляй туда!). Android APK: https://github.com/Gester5/schedule/releases/latest, сайт и iPhone PWA: https://gester5.github.io/schedule/, Telegram-бот: @chkpz_schedule_bot, виджет iPhone через Scriptable (вкладка «Виджет»). Нижняя панель: Расписание · Сетевой · Эл. ЮУрГУ · ИИ · Настройки (там же Поддержка, Безопасность и вход, темы, стили, акценты). Всё работает без VPN.\n" +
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
        addField("eduSusuText", "Электронный ЮУрГУ (edu.susu.ru — курсы, дедлайны и открытая страница)", 3600)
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
        t = Regex("""^#{1,6}\s+(.+)$""", RegexOption.MULTILINE).replace(t) { m ->
            val heading = m.groupValues[1].trim().removePrefix("**").removeSuffix("**").trim()
            if (heading.isNotEmpty()) "**$heading**" else ""
        }
        t = Regex("""^\s*\|?[\s:-]+\|[\s|:-]*$""", RegexOption.MULTILINE).replace(t, "")
        t = Regex("""^\s*\|(.+)\|\s*$""", RegexOption.MULTILINE).replace(t) { m ->
            val cells = m.groupValues[1].split("|").map { it.trim() }.filter { it.isNotEmpty() }
            if (cells.isNotEmpty()) "- " + cells.joinToString(" — ") else ""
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
        readMs: Int = 34_000,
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
                QWEN_OR_MODEL -> "Qwen 3.8 27B"
                LLAMA_OR_MODEL -> "Llama 3.3 70B"
                GEMMA_OR_MODEL -> "Gemma 4 26B"
                OPENROUTER_FREE_MODEL -> "OpenRouter Free"
                POLLINATIONS_FAST_MODEL, POLLINATIONS_STD_MODEL -> "Резерв ИИ"
                else -> model
            }
            return Pair(cleaned, label)
        } finally {
            conn.disconnect()
        }
    }

    // =========================================================================
    // ОТПРАВКА ПРОМПТА И 3-УРОВНЕВЫЙ МУЛЬТИМОДАЛЬНЫЙ ФОЛЛБЭК
    // =========================================================================

    private fun diagnoseLocalAccess(q: String): Pair<String, List<Int>>? {
        val asksSgo = Regex(
            """(?:^|[^а-яa-zё])(сетев[а-яё]*\s+город[а-яё]*|в\s+сетев[а-яё]*|из\s+сетев[а-яё]*|сго|poo\.susu|оценк[а-яё]*|отметк[а-яё]*|средн[а-яё]*\s+балл[а-яё]*|долг(?:и|ов|ах|ами|ам)?|задолжен[а-яё]*|дневник[а-яё]*|успеваем[а-яё]*|посещаем[а-яё]*|(?:мо[еёия]|моих|актуальн[а-яё]*|все)\s+(?:дз|домашк[а-яё]*|домашн[а-яё]*|пропуск[а-яё]*|балл[а-яё]*|отч[её]т[а-яё]*)|дз\s+(?:на|из|в)|что\s+задали)(?=$|[^а-яa-zё])""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(q)
        val asksEdu = Regex(
            """(?:^|[^а-яa-zё])(эл\.?\s*юургу|электронн[а-яё]*\s+юургу|moodle|мудл[а-яё]*|edu\.susu|мо[ие]\s+курс[а-яё]*|курс[а-яё]*\s+(?:в|из|на)\s+(?:эл|юургу)|дедлайн[а-яё]*|задани[а-яё]*\s+(?:в|из)\s+эл[а-яё]*)(?=$|[^а-яa-zё])""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(q) || q.contains("edu.susu.ru", ignoreCase = true)
        if (!asksSgo && !asksEdu) return null

        val issues = ArrayList<String>()
        val jumps = ArrayList<Int>()
        if (asksSgo) {
            val sgo = getSgoSnap()
            if (sgo == null) {
                issues.add(
                    "**Ошибка доступа к Сетевому городу:** вы ещё не вошли в аккаунт `poo.susu.ru`.\n" +
                        "Причина: без авторизации ИИ не видит ваши оценки, средний балл, долги и домашние задания.\n" +
                        "Что сделать: откройте вкладку **Сетевой город** и войдите под своим логином и паролем."
                )
                jumps.add(1)
            } else if (sgo.isDemo) {
                issues.add(
                    "**Включён демо-режим Сетевого города:** ваши реальные оценки и ДЗ не загружены.\n" +
                        "Причина: сейчас открыт пример дневника, а не личный аккаунт `poo.susu.ru`.\n" +
                        "Что сделать: перейдите в **Сетевой город**, выйдите из демо и войдите под своим логином."
                )
                jumps.add(1)
            }
        }
        if (asksEdu) {
            val edu = getEduSnap() ?: EduSusuStore.loadSnapshot(act)
            if (edu == null) {
                issues.add(
                    "**Ошибка доступа к Электронному ЮУрГУ:** вы ещё не вошли в `edu.susu.ru`.\n" +
                        "Причина: без входа ИИ не видит ваши курсы, задания и дедлайны Moodle.\n" +
                        "Что сделать: откройте вкладку **Эл. ЮУрГУ** и войдите в личный кабинет."
                )
                jumps.add(3)
            } else if (edu.isDemo) {
                issues.add(
                    "**Включён демо-режим Электронного ЮУрГУ:** реальные курсы и дедлайны не загружены.\n" +
                        "Причина: сейчас используется демонстрационный профиль `edu.susu.ru`.\n" +
                        "Что сделать: перейдите в **Эл. ЮУрГУ**, выйдите из демо и авторизуйтесь."
                )
                jumps.add(3)
            }
        }
        if (issues.isEmpty()) return null
        return issues.joinToString("\n\n") to jumps
    }

    fun sendPrompt(rawText: String, presetOverride: String = "") {
        if (busy || isRecording) return
        val q = rawText.trim()
        val attachmentsSnapshot = ArrayList(pendingAttachments)
        val activePreset = presetOverride.ifBlank { pendingPreset }
        if (q.isEmpty() && attachmentsSnapshot.isEmpty()) return

        val hasAudio = attachmentsSnapshot.any { it.kind == "audio" && it.audioBase64.isNotBlank() }
        val hasImages = attachmentsSnapshot.any { it.imageDataUrls.isNotEmpty() }
        val hasVideos = attachmentsSnapshot.any { it.kind == "video" }
        val hasFiles = attachmentsSnapshot.any { it.kind == "file" }

        val userPromptText = if (q.isNotEmpty()) q else when {
            activePreset == "summary" -> "Сделай структурированный конспект по прикреплённым материалам: главные определения, формулы, факты и краткий вывод."
            activePreset == "cheatsheet" -> "Сделай компактную шпаргалку по прикреплённым материалам: только ключевые формулы, правила и тезисы для быстрого повторения."
            hasAudio && !hasImages && !hasFiles -> "Расшифруй голосовое сообщение и ответь на него."
            hasVideos && !hasFiles -> "Проанализируй кадры из прикреплённого видео и ответь по сути."
            hasImages && !hasFiles -> "Проанализируй прикреплённое изображение и помоги с заданием."
            else -> "Проанализируй прикреплённые материалы."
        }

        val presetBadge = when (activePreset) {
            "summary" -> "📝 Конспект"
            "cheatsheet" -> "🔖 Шпаргалка"
            else -> ""
        }
        val attParts = ArrayList<String>()
        if (presetBadge.isNotEmpty()) attParts.add(presetBadge)
        for (a in attachmentsSnapshot) {
            attParts.add(
                when (a.kind) {
                    "image" -> "Фото: ${a.name}"
                    "video" -> "Видео: ${a.name}"
                    "audio" -> "Голос: ${a.name}"
                    else -> "Файл: ${a.name}"
                }
            )
        }
        val attSummary = attParts.joinToString(" · ")

        errorMsg = null
        draftText = ""
        pendingPreset = ""
        pendingAttachments.clear()
        thumbCache.clear()

        val wasEmpty = messages.isEmpty()
        val userMsgIndex = messages.size
        messages.add(AiChatMsg("user", userPromptText, attachmentSummary = attSummary))
        if (wasEmpty) {
            val t = activeThread()
            if (t.title == "Основной" || t.title.startsWith("Чат ")) {
                val autoName = when {
                    q.isNotEmpty() -> q.replace("\n", " ").trim().take(24)
                    activePreset == "summary" -> "Конспект"
                    activePreset == "cheatsheet" -> "Шпаргалка"
                    attachmentsSnapshot.isNotEmpty() -> attachmentsSnapshot.first().name.take(22)
                    else -> t.title
                }
                if (autoName.isNotBlank()) t.title = autoName
            }
        }

        if (attachmentsSnapshot.isEmpty()) {
            val diag = diagnoseLocalAccess(userPromptText)
            if (diag != null) {
                messages.add(AiChatMsg("assistant", diag.first, "Проверка доступа", jumpSections = diag.second))
                saveHistory()
                onStateChanged()
                onScrollBottom()
                return
            }
        }

        busy = true
        saveHistory()
        onStateChanged()
        onScrollBottom()

        val ctx = buildContextJson()
        val pref = modelPref()
        val curAiMode = aiMode()
        val key = savedApiKey()

        // Собираем текстовое обогащение из прикреплённых файлов и метаданных видео
        val fileAndVideoBlocks = ArrayList<String>()
        for (a in attachmentsSnapshot) {
            if (a.kind == "file" && a.textContent.isNotBlank()) {
                val sizeTag = if (a.sizeBytes > 0L) " (${formatBytes(a.sizeBytes)})" else ""
                fileAndVideoBlocks.add("[Файл: ${a.name}$sizeTag]\n${a.textContent.take(12_000)}")
            } else if (a.kind == "video" && a.textContent.isNotBlank()) {
                fileAndVideoBlocks.add("[${a.textContent}]")
            }
        }
        val enrichedUserText = if (fileAndVideoBlocks.isNotEmpty()) {
            "$userPromptText\n\n${fileAndVideoBlocks.joinToString("\n\n")}".take(24_000)
        } else {
            userPromptText
        }

        val allImageUrls = attachmentsSnapshot.flatMap { it.imageDataUrls }.take(10)
        val audioAtt = attachmentsSnapshot.firstOrNull { it.kind == "audio" && it.audioBase64.isNotBlank() }

        // Снимок истории сообщений (без мутации с фонового потока)
        val workerTail = if (messages.size > 12) messages.subList(messages.size - 12, messages.size) else messages
        val workerMsgsList = workerTail.mapIndexed { idx, m ->
            val content = if (idx == workerTail.lastIndex && m.role == "user") enrichedUserText else m.content
            m.role to content
        }
        val directTail = if (messages.size > 10) messages.subList(messages.size - 10, messages.size) else messages
        val directMsgsSnapshot = directTail.mapIndexed { idx, m ->
            val content = if (idx == directTail.lastIndex && m.role == "user") enrichedUserText else m.content.trim().take(2800)
            m.role to content
        }

        val workerPayload = JSONObject().apply {
            val arr = JSONArray()
            for ((role, content) in workerMsgsList) {
                arr.put(JSONObject().put("role", role).put("content", content))
            }
            put("messages", arr)
            put("context", ctx)
            put("modelPref", pref)
            put("aiMode", curAiMode)
            if (activePreset.isNotBlank()) put("taskPreset", activePreset)
            if (audioAtt != null && key.isNotBlank()) put("apiKey", key)
            if (attachmentsSnapshot.isNotEmpty()) {
                val attArr = JSONArray()
                for (a in attachmentsSnapshot) {
                    val obj = JSONObject()
                        .put("kind", a.kind)
                        .put("name", a.name)
                        .put("mime", a.mime)
                        .put("sizeBytes", a.sizeBytes)
                    if (a.textContent.isNotBlank()) obj.put("text", a.textContent.take(12_000))
                    if (a.imageDataUrls.isNotEmpty()) {
                        val imgs = JSONArray()
                        for (u in a.imageDataUrls) imgs.put(u)
                        obj.put("images", imgs)
                    }
                    if (a.audioBase64.isNotBlank()) {
                        obj.put("audioBase64", a.audioBase64)
                        obj.put("audioMime", a.mime.ifBlank { "audio/mp4" })
                    }
                    attArr.put(obj)
                }
                put("attachments", attArr)
            }
        }.toString()

        val hadCustomText = q.isNotEmpty()

        Thread {
            var replyText: String? = null
            var replyModel = ""
            var workerTranscript = ""
            var lastErr: Exception? = null

            fun buildOpenAiMessages(imagesForLast: List<String>): JSONArray {
                val arr = JSONArray()
                arr.put(JSONObject().put("role", "system").put("content", buildSystemPromptFromContext(ctx, curAiMode, activePreset)))
                for ((idx, pair) in directMsgsSnapshot.withIndex()) {
                    val (role, content) = pair
                    if (content.isEmpty()) continue
                    if (idx == directMsgsSnapshot.lastIndex && role == "user" && imagesForLast.isNotEmpty()) {
                        val parts = JSONArray()
                        parts.put(JSONObject().put("type", "text").put("text", content))
                        for (imgUrl in imagesForLast) {
                            parts.put(
                                JSONObject()
                                    .put("type", "image_url")
                                    .put("image_url", JSONObject().put("url", imgUrl))
                            )
                        }
                        arr.put(JSONObject().put("role", "user").put("content", parts))
                    } else {
                        arr.put(JSONObject().put("role", role).put("content", content))
                    }
                }
                return arr
            }

            fun tryPollinationsFast(): Boolean {
                val models = if (allImageUrls.isNotEmpty()) {
                    listOf(POLLINATIONS_STD_MODEL, POLLINATIONS_FAST_MODEL)
                } else {
                    listOf(POLLINATIONS_FAST_MODEL, POLLINATIONS_STD_MODEL)
                }
                val payloadMsgs = buildOpenAiMessages(allImageUrls)
                for (mName in models) {
                    try {
                        val res = callOpenAiCompatible(
                            endpoint = POLLINATIONS_ENDPOINT,
                            apiKey = null,
                            model = mName,
                            fullMessages = payloadMsgs,
                            extraHeaders = emptyMap(),
                            connectMs = 4_500,
                            readMs = if (allImageUrls.isNotEmpty()) 24_000 else 15_000,
                            reasoningEffort = null,
                            modelLabelOverride = "Резерв ИИ"
                        )
                        if (res != null && res.first.isNotBlank()) {
                            replyText = res.first
                            replyModel = res.second
                            return true
                        }
                    } catch (e: Exception) {
                        lastErr = e
                        if ((e.message ?: "").contains("402")) break
                    }
                }
                if (allImageUrls.isEmpty()) {
                    try {
                        val qEnc = java.net.URLEncoder.encode(enrichedUserText.take(1200), "UTF-8")
                        val sysEnc = java.net.URLEncoder.encode(buildSystemPromptFromContext(ctx, curAiMode, activePreset).take(1600), "UTF-8")
                        val u = "https://text.pollinations.ai/$qEnc?model=openai-fast&private=true&seed=${System.currentTimeMillis() % 9999}&system=$sysEnc"
                        val conn = (URL(u).openConnection() as HttpURLConnection).apply {
                            requestMethod = "GET"
                            connectTimeout = 4_500
                            readTimeout = 14_000
                            setRequestProperty("User-Agent", APP_USER_AGENT)
                        }
                        try {
                            val code = conn.responseCode
                            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                            val body = if (stream != null) BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() } else ""
                            if (code in 200..299) {
                                val cleaned = cleanClientReply(body)
                                if (cleaned.isNotBlank()) {
                                    replyText = cleaned
                                    replyModel = "Резерв ИИ"
                                    return true
                                }
                            } else {
                                lastErr = RuntimeException("HTTP $code")
                            }
                        } finally {
                            conn.disconnect()
                        }
                    } catch (e: Exception) {
                        lastErr = e
                    }
                }
                if (allImageUrls.size > 1) {
                    try {
                        val retry = callOpenAiCompatible(
                            endpoint = POLLINATIONS_ENDPOINT,
                            apiKey = null,
                            model = POLLINATIONS_STD_MODEL,
                            fullMessages = buildOpenAiMessages(listOf(allImageUrls.first())),
                            extraHeaders = emptyMap(),
                            connectMs = 5_000,
                            readMs = 24_000,
                            reasoningEffort = null,
                            modelLabelOverride = "Резерв ИИ"
                        )
                        if (retry != null && retry.first.isNotBlank()) {
                            replyText = retry.first
                            replyModel = retry.second
                            return true
                        }
                    } catch (e2: Exception) {
                        lastErr = e2
                    }
                }
                return false
            }

            fun tryWorkerAi(): Boolean {
                val nowMs = System.currentTimeMillis()
                if (audioAtt == null && nowMs < workerBlockedUntilMs) return false
                val t0 = nowMs
                try {
                    val conn = (URL(AI_ENDPOINT).openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"
                        connectTimeout = 5_000
                        readTimeout = if (allImageUrls.isNotEmpty() || audioAtt != null) 36_000 else 28_000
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
                                if (!j.isNull("transcript")) {
                                    workerTranscript = j.optString("transcript", "").trim()
                                }
                                if (cleaned.isNotBlank()) {
                                    workerBlockedUntilMs = 0L
                                    replyText = cleaned
                                    replyModel = if (j.isNull("modelLabel")) "" else j.optString("modelLabel", "").trim()
                                    return true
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
                    val elapsed = System.currentTimeMillis() - t0
                    val em = (e.message ?: "").lowercase(Locale.ROOT)
                    if (elapsed < 6_000L && (em.contains("timed out") || em.contains("timeout") || em.contains("reset") || em.contains("connect") || em.contains("refused") || em.contains("unreachable") || em.contains("resolve"))) {
                        workerBlockedUntilMs = System.currentTimeMillis() + WORKER_COOLDOWN_MS
                    }
                    lastErr = e
                }
                return false
            }

            // Tier 1: Свой API-ключ OpenRouter
            if (audioAtt == null && key.isNotBlank() && key.startsWith("sk-or-")) {
                val modelsToTry = if (allImageUrls.isNotEmpty()) {
                    listOf(
                        GEMMA_OR_MODEL to "Gemma 4 26B",
                        OPENROUTER_FREE_MODEL to "OpenRouter Free"
                    )
                } else {
                    when (pref) {
                        "llama33" -> listOf(LLAMA_OR_MODEL to "Llama 3.3 70B", OPENROUTER_FREE_MODEL to "OpenRouter Free")
                        "gemma4" -> listOf(GEMMA_OR_MODEL to "Gemma 4 26B", OPENROUTER_FREE_MODEL to "OpenRouter Free")
                        else -> listOf(QWEN_OR_MODEL to "Qwen 3.8 27B", OPENROUTER_FREE_MODEL to "OpenRouter Free")
                    }
                }
                val payloadMsgs = buildOpenAiMessages(allImageUrls)
                for ((mId, mLabel) in modelsToTry) {
                    if (!replyText.isNullOrBlank()) break
                    try {
                        val res = callOpenAiCompatible(
                            endpoint = OPENROUTER_ENDPOINT,
                            apiKey = key,
                            model = mId,
                            fullMessages = payloadMsgs,
                            extraHeaders = mapOf(
                                "HTTP-Referer" to "https://gester5.github.io/schedule/",
                                "X-Title" to "Raspisanie CHKPZ"
                            ),
                            connectMs = 5_000,
                            readMs = if (allImageUrls.isNotEmpty()) 26_000 else 19_000,
                            reasoningEffort = null,
                            modelLabelOverride = mLabel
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

            // Tier 2/3: Основной сервер ИИ через Netlify -> Cloudflare Workers AI (без VPN, без ключа и без 402),
            // резерв — Pollinations при временном сбое сети.
            if (replyText.isNullOrBlank()) {
                if (audioAtt != null) {
                    if (!tryWorkerAi()) {
                        val audioOnlyNoContent = !hadCustomText && allImageUrls.isEmpty() && !hasFiles
                        if (audioOnlyNoContent) {
                            lastErr = RuntimeException(
                                "Сервер распознавания голоса временно недоступен. Удерживайте микрофон для системного голосового ввода или напишите текст."
                            )
                        } else {
                            tryPollinationsFast()
                        }
                    }
                } else {
                    if (!tryWorkerAi()) {
                        tryPollinationsFast()
                    }
                }
            }

            val finalReply = replyText
            val finalModel = replyModel
            val finalTranscript = workerTranscript
            val finalErr = if (finalReply.isNullOrBlank()) {
                val msg = lastErr?.message ?: ""
                when {
                    msg.contains("402") || msg.contains("free limit", ignoreCase = true) ->
                        "Сервер ИИ временно перегружен — повторите запрос через несколько секунд."
                    msg.contains("413") || msg.contains("too long", ignoreCase = true) ->
                        "Запрос или фото слишком большие — попробуйте сократить текст или отправить фото поменьше."
                    msg.contains("timed out", ignoreCase = true) || msg.contains("timeout", ignoreCase = true) ->
                        "Нейросеть перегружена и долго отвечает — нажмите отправить ещё раз или выберите другую модель"
                    msg.contains("Unable to resolve host", ignoreCase = true) ||
                        msg.contains("UnknownHost", ignoreCase = true) ||
                        msg.contains("Network is unreachable", ignoreCase = true) ||
                        msg.contains("No route to host", ignoreCase = true) ->
                        "Нет подключения к интернету — проверьте Wi-Fi или мобильную сеть"
                    else -> msg.ifBlank { "Не удалось получить ответ от нейросети — попробуйте ещё раз" }
                }
            } else null

            act.runOnUiThread {
                busy = false
                if (!finalReply.isNullOrBlank()) {
                    if (finalTranscript.isNotBlank() && !hadCustomText && userMsgIndex in messages.indices) {
                        val prev = messages[userMsgIndex]
                        messages[userMsgIndex] = prev.copy(content = "«$finalTranscript»")
                    }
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

    // =========================================================================
    // ПЛАВНЫЙ ПОПОВЕР ПРИКРЕПЛЕНИЯ НАД [+] + ВСТАВКА ТЕКСТА (БЕЗ ГРОМОЗДКИХ ШТОРОК)
    // =========================================================================

    private fun hideKeyboard(v: View?) {
        try {
            val imm = act.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            if (v != null) imm?.hideSoftInputFromWindow(v.windowToken, 0)
        } catch (_: Exception) {}
    }

    private fun showAttachPopover(anchor: View, plusIcon: ImageView) {
        if (act.isFinishing || act.isDestroyed || busy || isRecording) return
        if (dismissAttachPopover()) return
        UiKit.hideKeyboard(act)
        if (modelDropdownOpen) setModelDropdownOpen(false, animate = true)

        val pal = getPal()
        val cardFill = when {
            pal.isMySchool -> Color.parseColor("#0D0D12")
            pal.isGlass -> pal.modalSurface
            pal.light -> Color.WHITE
            else -> Color.parseColor("#16161D")
        }
        val cardStroke = if (pal.isMySchool) Color.argb(90, 255, 255, 255) else pal.border

        val card = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = pal.box(cardFill, cardStroke, 18f, density)
            setPadding(dp(6), dp(6), dp(6), dp(6))
            elevation = dp(10).toFloat()
        }

        val popup = PopupWindow(
            card,
            dp(196),
            ViewGroup.LayoutParams.WRAP_CONTENT,
            true
        ).apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            isOutsideTouchable = true
            isTouchable = true
            elevation = dp(10).toFloat()
            animationStyle = 0
        }

        fun addPopoverItem(label: String, icon: Drawable?, action: () -> Unit) {
            val row = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = pal.ripple(pal.box(Color.TRANSPARENT, 0, 12f, density))
                setPadding(dp(11), dp(10), dp(12), dp(10))
                isClickable = true
                isFocusable = true
            }
            val iv = ImageView(act).apply {
                setImageDrawable(icon)
            }
            row.addView(iv, LinearLayout.LayoutParams(dp(18), dp(18)).apply { rightMargin = dp(11) })
            row.addView(TextView(act).apply {
                text = label
                textSize = 14f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(pal.text)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.setOnClickListener {
                haptic(row)
                dismissAttachPopover()
                action()
            }
            card.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        val imgIc = act.getDrawable(R.drawable.ic_image)?.mutate()?.apply { setTint(pal.text) }
        val vidIc = VideoIconDrawable(pal.text)
        val fileIc = act.getDrawable(R.drawable.ic_file_text)?.mutate()?.apply { setTint(pal.text) }
        val txtIc = TextClipIconDrawable(pal.text)

        addPopoverItem("Фото", imgIc) { onRequestPickAttachment("image") }
        addPopoverItem("Видео", vidIc) { onRequestPickAttachment("video") }
        addPopoverItem("Файл", fileIc) { onRequestPickAttachment("file") }
        addPopoverItem("Текст", txtIc) { showQuickTextAttachDialog() }
        card.addView(View(act).apply { setBackgroundColor(pal.divider) }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(1).coerceAtLeast(1)
        ).apply { leftMargin = dp(8); rightMargin = dp(8); topMargin = dp(3); bottomMargin = dp(3) })
        addPopoverItem("📝 Конспект", fileIc) { activatePresetAndPick("summary") }
        addPopoverItem("🔖 Шпаргалка", fileIc) { activatePresetAndPick("cheatsheet") }

        plusIcon.animate().cancel()
        plusIcon.animate().rotation(45f).setDuration(200L).setInterpolator(DecelerateInterpolator()).start()
        popup.setOnDismissListener {
            if (attachPopup === popup) attachPopup = null
            plusIcon.animate().cancel()
            plusIcon.animate().rotation(0f).setDuration(180L).setInterpolator(DecelerateInterpolator()).start()
        }

        card.measure(
            View.MeasureSpec.makeMeasureSpec(dp(196), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val popH = card.measuredHeight
        val loc = IntArray(2)
        anchor.getLocationInWindow(loc)
        val x = loc[0].coerceAtLeast(dp(12))
        val y = (loc[1] - popH - dp(10)).coerceAtLeast(dp(48))

        attachPopup = popup
        popup.showAtLocation(anchor, Gravity.NO_GRAVITY, x, y)

        card.pivotX = dp(20).toFloat()
        card.pivotY = popH.toFloat()
        card.alpha = 0f
        card.scaleX = 0.86f
        card.scaleY = 0.86f
        card.translationY = dp(8).toFloat()
        card.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .translationY(0f)
            .setDuration(210L)
            .setInterpolator(try { PathInterpolator(0.22f, 1.12f, 0.36f, 1f) } catch (_: Throwable) { OvershootInterpolator(0.8f) })
            .start()
    }

    private fun showQuickTextAttachDialog() {
        if (act.isFinishing || act.isDestroyed) return
        val pal = getPal()
        try { activeDialog?.dismiss() } catch (_: Exception) {}
        val dialog = Dialog(act)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setCanceledOnTouchOutside(true)

        val surfaceColor = when {
            pal.isMySchool -> Color.parseColor("#0D0D12")
            pal.isGlass -> pal.modalSurface
            pal.light -> Color.WHITE
            else -> Color.parseColor("#16161D")
        }
        val card = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = pal.box(surfaceColor, pal.border, 20f, density)
            setPadding(dp(16), dp(15), dp(16), dp(15))
        }
        card.addView(TextView(act).apply {
            text = "Прикрепить текст"
            textSize = 15.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(pal.text)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(10)
        })

        val inputFill = if (pal.light) pal.surfaceRaised else Color.parseColor("#1B1B22")
        val edit = EditText(act).apply {
            hint = "Вставьте текст задания, конспект или код…"
            setHintTextColor(pal.muted)
            setTextColor(pal.text)
            textSize = 13.5f
            minLines = 4
            maxLines = 9
            gravity = Gravity.TOP or Gravity.START
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            background = pal.box(inputFill, pal.border, 14f, density)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        // Если в буфере обмена уже есть текст — подставим его сразу для удобства
        try {
            val cm = act.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            val clipTxt = cm?.primaryClip?.getItemAt(0)?.coerceToText(act)?.toString()?.trim()
            if (!clipTxt.isNullOrBlank() && clipTxt.length <= MAX_TEXT_CHARS) {
                edit.setText(clipTxt)
                edit.setSelection(clipTxt.length)
            }
        } catch (_: Exception) {}
        card.addView(edit, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(12)
        })

        val btnRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        val cancelBtn = TextView(act).apply {
            text = "Отмена"
            textSize = 13f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(pal.muted)
            background = pal.ripple(pal.outlinePill(12f, density))
            setPadding(dp(14), dp(9), dp(14), dp(9))
            isClickable = true
            isFocusable = true
            setOnClickListener { haptic(this); dialog.dismiss() }
        }
        val addBtn = TextView(act).apply {
            text = "Прикрепить"
            textSize = 13f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(pal.primaryFg)
            background = pal.ripple(pal.primaryBtnBg(12f, density))
            setPadding(dp(16), dp(9), dp(16), dp(9))
            isClickable = true
            isFocusable = true
            setOnClickListener {
                val txt = edit.text?.toString()?.trim().orEmpty()
                if (txt.isEmpty()) {
                    Toast.makeText(act, "Введите или вставьте текст", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                haptic(this)
                dialog.dismiss()
                addTextAttachment(txt)
            }
        }
        btnRow.addView(cancelBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(8) })
        btnRow.addView(addBtn)
        card.addView(btnRow)

        dialog.setContentView(card)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(UiKit.dialogWidthPx(act, 0.90f), ViewGroup.LayoutParams.WRAP_CONTENT)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        dialog.setOnDismissListener { if (activeDialog === dialog) activeDialog = null }
        activeDialog = dialog
        dialog.show()
    }

    // =========================================================================
    // UI КОМПОНЕНТЫ ЧАТА
    // =========================================================================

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

    private fun buildPendingAttachmentsBar(pal: Palette): View {
        val hs = HorizontalScrollView(act).apply { isHorizontalScrollBarEnabled = false }
        val strip = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        for (att in pendingAttachments) {
            val chip = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = pal.box(
                    if (pal.isMySchool) Color.parseColor("#111116") else pal.surfaceRaised,
                    pal.border,
                    14f,
                    density
                )
                setPadding(dp(8), dp(6), dp(6), dp(6))
            }

            if (att.imageDataUrls.isNotEmpty()) {
                val bmp = getOrDecodeThumbnail(att.imageDataUrls.first())
                val thumb = ImageView(act).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    if (bmp != null) setImageBitmap(bmp)
                    else setImageResource(R.drawable.ic_image)
                    outlineProvider = object : ViewOutlineProvider() {
                        override fun getOutline(view: View, outline: Outline) {
                            outline.setRoundRect(0, 0, view.width, view.height, dp(8).toFloat())
                        }
                    }
                    clipToOutline = true
                }
                chip.addView(thumb, LinearLayout.LayoutParams(dp(32), dp(32)).apply { rightMargin = dp(8) })
            } else {
                val icBox = FrameLayout(act).apply {
                    background = pal.box(pal.badgeBg, pal.borderSoft, 8f, density)
                }
                val icView = ImageView(act).apply {
                    when (att.kind) {
                        "audio" -> setImageDrawable(MicIconDrawable(pal.text))
                        "video" -> setImageDrawable(VideoIconDrawable(pal.text))
                        else -> {
                            setImageResource(R.drawable.ic_file_text)
                            setColorFilter(pal.text)
                        }
                    }
                }
                icBox.addView(icView, FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER))
                chip.addView(icBox, LinearLayout.LayoutParams(dp(30), dp(30)).apply { rightMargin = dp(8) })
            }

            val infoCol = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
            infoCol.addView(TextView(act).apply {
                text = att.name
                textSize = 12f
                maxLines = 1
                maxWidth = dp(136)
                ellipsize = TextUtils.TruncateAt.MIDDLE
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(pal.text)
            })
            val subText = when (att.kind) {
                "image" -> "Фото"
                "video" -> if (att.imageDataUrls.isNotEmpty()) "Видео · ${att.imageDataUrls.size} к." else "Видео"
                "audio" -> "Голосовое"
                else -> formatBytes(att.sizeBytes)
            }
            infoCol.addView(TextView(act).apply {
                text = subText
                textSize = 10.5f
                setTextColor(pal.muted)
            })
            chip.addView(infoCol, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                rightMargin = dp(6)
            })

            val removeBtn = TextView(act).apply {
                text = "×"
                textSize = 16f
                gravity = Gravity.CENTER
                setTextColor(pal.muted)
                background = pal.ripple(pal.box(Color.TRANSPARENT, 0, 12f, density))
                isClickable = true
                isFocusable = true
            }
            removeBtn.setOnClickListener {
                haptic(removeBtn)
                if (pendingAttachments.remove(att)) {
                    for (u in att.imageDataUrls) thumbCache.remove(u)
                    onStateChanged()
                }
            }
            chip.addView(removeBtn, LinearLayout.LayoutParams(dp(26), dp(26)))

            strip.addView(chip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                rightMargin = dp(8)
            })
        }

        hs.addView(strip)
        return hs
    }

    private fun buildRecordingBar(pal: Palette): View {
        val bar = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = pal.box(
                if (pal.light) Color.parseColor("#18EF4444") else Color.parseColor("#24EF4444"),
                Color.parseColor("#66EF4444"),
                16f,
                density
            )
            setPadding(dp(12), dp(8), dp(8), dp(8))
        }
        val elapsedSec = ((System.currentTimeMillis() - recordStartMs) / 1000L).coerceAtLeast(0L)
        val timerTv = TextView(act).apply {
            text = "Идёт запись ${formatSeconds(elapsedSec)}"
            textSize = 13f
            fontFeatureSettings = "tnum"
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Color.parseColor(if (pal.light) "#B91C1C" else "#FCA5A5"))
        }
        recTimerView = timerTv
        bar.addView(timerTv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val cancelBtn = TextView(act).apply {
            text = "Отмена"
            textSize = 12f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(pal.text)
            background = pal.ripple(pal.outlinePill(14f, density))
            setPadding(dp(11), dp(6), dp(11), dp(6))
            isClickable = true
            isFocusable = true
        }
        cancelBtn.setOnClickListener {
            haptic(cancelBtn)
            stopVoiceRecording(attach = false)
        }
        bar.addView(cancelBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            rightMargin = dp(6)
        })

        val doneBtn = TextView(act).apply {
            text = "Готово"
            textSize = 12f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(pal.primaryFg)
            background = pal.ripple(pal.primaryBtnBg(14f, density))
            setPadding(dp(12), dp(6), dp(12), dp(6))
            isClickable = true
            isFocusable = true
        }
        doneBtn.setOnClickListener {
            haptic(doneBtn)
            stopVoiceRecording(attach = true)
        }
        bar.addView(doneBtn)

        return bar
    }

    /**
     * Закреплённая сверху панель выбора модели, которая плавно раскрывается
     * прямо вниз из самой плашки (без выезжающих модальных шторок).
     */
    fun buildPinnedModelBar(animRoot: ViewGroup? = null): View {
        val pal = getPal()
        val isNothing = pal.isMySchool
        pinnedAnimRoot = animRoot

        val container = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = if (isNothing) pal.outlinePill(20f, density) else pal.cardBg(20f, density)
            clipToOutline = true
        }

        val modelHeader = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = pal.ripple(pal.box(Color.TRANSPARENT, 0, 20f, density))
            setPadding(dp(13), dp(10), dp(11), dp(10))
            isClickable = true
            isFocusable = true
            contentDescription = "Выбрать модель ИИ"
        }
        val sparkIc = ImageView(act).apply {
            setImageResource(R.drawable.ic_sparkles)
            setColorFilter(pal.accent)
        }
        modelHeader.addView(sparkIc, LinearLayout.LayoutParams(dp(15), dp(15)).apply { rightMargin = dp(8) })
        val modelTitleTv = TextView(act).apply {
            text = activeModelLabel()
            textSize = 13f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(pal.text)
        }
        modelHeader.addView(modelTitleTv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(6) })
        val chevIc = ImageView(act).apply {
            setImageResource(R.drawable.ic_chevron_down)
            setColorFilter(pal.muted)
            rotation = if (modelDropdownOpen) 180f else 0f
        }
        pinnedChevView = chevIc
        modelHeader.addView(chevIc, LinearLayout.LayoutParams(dp(16), dp(16)))
        container.addView(modelHeader, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // Продолжение вниз прямо из плашки модели
        val dropdownBody = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), 0, dp(10), dp(12))
            visibility = if (modelDropdownOpen) View.VISIBLE else View.GONE
        }
        pinnedDropdownBody = dropdownBody

        dropdownBody.addView(View(act).apply {
            setBackgroundColor(pal.divider)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1).coerceAtLeast(1)).apply {
            leftMargin = dp(4)
            rightMargin = dp(4)
            bottomMargin = dp(6)
        })

        val curPref = modelPref()
        val activeFill = when {
            isNothing -> Color.parseColor("#14141A")
            pal.light -> pal.accentAlpha(0x14)
            else -> Color.parseColor("#1E1E26")
        }
        val activeStroke = pal.accentAlpha(if (pal.light) 0x55 else 0x70)

        for (spec in MODEL_SPECS) {
            val active = curPref == spec.id
            val rowBg = if (active) {
                pal.box(activeFill, activeStroke, 13f, density)
            } else {
                pal.box(Color.TRANSPARENT, 0, 13f, density)
            }
            val row = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = pal.ripple(rowBg)
                setPadding(dp(11), dp(9), dp(10), dp(9))
                isClickable = true
                isFocusable = true
            }
            row.addView(TextView(act).apply {
                text = spec.title
                textSize = 14f
                typeface = Typeface.create("sans-serif-medium", if (active) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(pal.text)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = dp(8)
            })
            if (active) {
                row.addView(TextView(act).apply {
                    text = "✓"
                    textSize = 16f
                    typeface = Typeface.DEFAULT_BOLD
                    gravity = Gravity.CENTER
                    setTextColor(pal.accent)
                }, LinearLayout.LayoutParams(dp(22), dp(22)))
            }
            row.setOnClickListener {
                haptic(row)
                setModelPref(spec.id)
                modelTitleTv.text = activeModelLabel()
                setModelDropdownOpen(false, animate = true)
                uiHandler.postDelayed({ onStateChanged() }, 180L)
            }
            dropdownBody.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(3)
            })
        }

        dropdownBody.addView(View(act).apply {
            setBackgroundColor(pal.divider)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1).coerceAtLeast(1)).apply {
            leftMargin = dp(4)
            rightMargin = dp(4)
            topMargin = dp(6)
            bottomMargin = dp(9)
        })

        dropdownBody.addView(TextView(act).apply {
            text = "🔑 Добавить свой API-ключ"
            textSize = 12.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(pal.text)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            leftMargin = dp(4)
            bottomMargin = dp(7)
        })

        val inputFill = if (pal.light) pal.surfaceRaised else Color.parseColor("#1B1B22")
        val keyRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val keyInp = EditText(act).apply {
            hint = "Вставьте API-ключ"
            setText(savedApiKey())
            setHintTextColor(pal.muted)
            setTextColor(pal.text)
            textSize = 13f
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            UiKit.configureNonSentenceField(this, EditorInfo.IME_ACTION_DONE)
            background = pal.box(inputFill, pal.border, 12f, density)
            setPadding(dp(11), dp(8), dp(11), dp(8))
        }
        val okBtn = TextView(act).apply {
            text = "OK"
            textSize = 13f
            gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(pal.primaryFg)
            background = pal.ripple(pal.primaryBtnBg(12f, density))
            setPadding(dp(16), dp(8), dp(16), dp(8))
            isClickable = true
            isFocusable = true
        }
        val doSaveKey = {
            haptic(okBtn)
            val k = keyInp.text?.toString()?.trim() ?: ""
            saveApiKey(k)
            hideKeyboard(keyInp)
            Toast.makeText(
                act,
                if (k.isNotEmpty()) "API-ключ сохранён" else "API-ключ очищен",
                Toast.LENGTH_SHORT
            ).show()
            setModelDropdownOpen(false, animate = true)
            uiHandler.postDelayed({ onStateChanged() }, 180L)
        }
        okBtn.setOnClickListener { doSaveKey() }
        keyInp.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                doSaveKey()
                true
            } else false
        }
        keyRow.addView(keyInp, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            rightMargin = dp(7)
        })
        keyRow.addView(okBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        dropdownBody.addView(keyRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        container.addView(dropdownBody, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        modelHeader.setOnClickListener {
            haptic(modelHeader)
            dismissAttachPopover()
            setModelDropdownOpen(!modelDropdownOpen, animate = true)
        }

        // Обёртка: сверху плашка модели, ниже — переключатель Ответ/Репетитор (#41) и ветки чатов (#42)
        val outer = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        outer.addView(container, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val curMode = aiMode()
        val ctrlRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val segWrap = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            background = if (isNothing) pal.outlinePill(14f, density) else pal.box(pal.surfaceSoft, pal.borderSoft, 14f, density)
            setPadding(dp(3), dp(3), dp(3), dp(3))
        }
        fun addModePill(id: String, label: String) {
            val active = curMode == id
            val locked = busy || isRecording
            val tv = TextView(act).apply {
                text = label
                textSize = 11.5f
                typeface = Typeface.create("sans-serif-medium", if (active) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(if (active) pal.primaryFg else pal.muted)
                background = if (active) pal.primaryBtnBg(11f, density) else ColorDrawable(Color.TRANSPARENT)
                setPadding(dp(10), dp(4), dp(10), dp(4))
                alpha = if (locked) 0.45f else 1f
                isClickable = !locked
                isFocusable = !locked
            }
            tv.setOnClickListener {
                if (busy || isRecording || curMode == id) return@setOnClickListener
                haptic(tv)
                setAiMode(id)
                onStateChanged()
            }
            segWrap.addView(tv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        addModePill("direct", "⚡ Ответ")
        addModePill("tutor", "🎓 Репетитор")
        ctrlRow.addView(segWrap, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        ctrlRow.addView(View(act), LinearLayout.LayoutParams(0, 1, 1f))

        val newChatBtn = TextView(act).apply {
            text = "+ Чат"
            textSize = 11.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(pal.accent)
            background = pal.ripple(pal.box(pal.accentAlpha(if (pal.light) 0x16 else 0x22), pal.accentAlpha(0x48), 12f, density))
            setPadding(dp(10), dp(6), dp(10), dp(6))
            alpha = if (busy || isRecording) 0.45f else 1f
            isClickable = !busy && !isRecording
            isFocusable = !busy && !isRecording
        }
        newChatBtn.setOnClickListener {
            if (busy || isRecording) return@setOnClickListener
            haptic(newChatBtn)
            createNewThread()
        }
        ctrlRow.addView(newChatBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        outer.addView(ctrlRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(7)
        })

        // Панель веток чатов ВСЕГДА видна сверху над сообщениями (даже когда чат один)
        val thScroll = HorizontalScrollView(act).apply {
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val thRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        var activeChipView: View? = null
        val canDelete = threads.size > 1
        val locked = busy || isRecording
        threads.forEachIndexed { idx, t ->
            val isCur = t.id == activeThreadId
            val chip = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(30)
                background = if (isCur) {
                    pal.ripple(pal.box(pal.accentAlpha(if (pal.light) 0x18 else 0x24), pal.accentAlpha(0x66), 11f, density))
                } else {
                    pal.ripple(pal.box(pal.surfaceSoft, pal.borderSoft, 11f, density))
                }
                setPadding(dp(9), dp(4), if (canDelete) dp(5) else dp(9), dp(4))
                alpha = if (locked) 0.45f else 1f
                isClickable = !locked
                isFocusable = !locked
            }
            if (isCur) {
                activeChipView = chip
                chip.addView(View(act).apply {
                    background = pal.box(pal.accent, 0, 99f, density)
                }, LinearLayout.LayoutParams(dp(5), dp(5)).apply { rightMargin = dp(6) })
            }
            chip.addView(TextView(act).apply {
                text = t.title
                textSize = 11.5f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                maxWidth = dp(148)
                typeface = Typeface.create("sans-serif-medium", if (isCur) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(if (isCur) pal.accent else pal.text2)
            })
            if (canDelete) {
                val delBtn = TextView(act).apply {
                    text = "×"
                    textSize = 13.5f
                    setTextColor(if (isCur) pal.accent else pal.muted)
                    setPadding(dp(6), 0, dp(3), 0)
                    isClickable = !locked
                }
                delBtn.setOnClickListener {
                    if (busy || isRecording) return@setOnClickListener
                    haptic(delBtn)
                    deleteThread(t.id)
                }
                chip.addView(delBtn)
            }
            chip.setOnClickListener {
                if (busy || isRecording) return@setOnClickListener
                haptic(chip)
                switchThread(t.id)
            }
            thRow.addView(chip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                if (idx < threads.lastIndex) rightMargin = dp(6)
            })
        }
        thScroll.addView(thRow)
        outer.addView(thScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(5)
        })
        activeChipView?.let { targetChip ->
            thScroll.post {
                val targetX = (targetChip.left - thScroll.width / 2 + targetChip.width / 2).coerceAtLeast(0)
                thScroll.scrollTo(targetX, 0)
            }
        }

        return outer
    }

    fun buildView(): View {
        val pal = getPal()
        val isNothing = pal.isMySchool
        recTimerView = null

        val root = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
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
                text = "Видит ДЗ, оценки, пары, фото, видео, файлы и голос"
                textSize = 12f
                setTextColor(pal.muted)
            })
            topRow.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            hero.addView(topRow)
            hero.addView(TextView(act).apply {
                text = "Решает домашку (в том числе по фото и файлам), пишет конспекты и код без нравоучений, разбирает твои оценки и долги из Сетевого города. Выбери сценарий или прикрепи задание ниже:"
                textSize = 12.5f
                setTextColor(pal.text2)
                setLineSpacing(dp(2).toFloat(), 1f)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
            root.addView(hero, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) })

            val hasSgo = getSgoSnap() != null
            val hasEdu = (getEduSnap() ?: EduSusuStore.loadSnapshot(act)) != null
            val grp = Repo.group(act)
            val prompts = listOf(
                Triple("Сделай мою домашку", if (hasSgo) "Из дневника СГО" else "Реши задания",
                    "Посмотри все мои актуальные домашние задания из дневника Сетевого города и выдай готовые решения по каждому пункту."),
                Triple("Разбери долги и оценки", if (hasSgo) "Веса и точки СГО" else "Поднять средний балл",
                    "Проанализируй мои текущие оценки с весами и просроченные долги из Сетевого города. Что нужно закрыть первым, чтобы максимально поднять средний балл?"),
                Triple("Анализ Эл. ЮУрГУ", if (hasEdu) "Курсы и задания" else "Открой edu.susu.ru",
                    "Проанализируй мои курсы, задания и дедлайны из Электронного ЮУрГУ (edu.susu.ru). Что нужно сделать в первую очередь и как выполнить текущее задание?"),
                Triple("План на неделю", "Пары гр. $grp и дела",
                    "Проанализируй моё расписание на ближайшую неделю, личные дела и заметки: где самый нагруженный день и к чему готовиться заранее?")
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

            // Быстрые карточки #44: конспект и шпаргалка по фото тетради или PDF
            val studyRow = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
            val studySpecs = listOf(
                Triple("📝 Конспект по фото", "Тетрадь или PDF", "summary"),
                Triple("🔖 Шпаргалка", "Формулы и тезисы", "cheatsheet")
            )
            studySpecs.forEachIndexed { colIdx, (h, s, pr) ->
                val tile = LinearLayout(act).apply {
                    orientation = LinearLayout.VERTICAL
                    background = pal.ripple(pal.box(pal.accentAlpha(if (pal.light) 0x10 else 0x18), pal.accentAlpha(0x40), if (isNothing) 20f else 14f, density))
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
                tile.setOnClickListener { haptic(tile); activatePresetAndPick(pr) }
                studyRow.addView(tile, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (colIdx == 0) rightMargin = dp(8)
                })
            }
            root.addView(studyRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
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

                if (isUser && m.attachmentSummary.isNotBlank()) {
                    val badgeBg = Color.argb(
                        34,
                        Color.red(pal.primaryFg),
                        Color.green(pal.primaryFg),
                        Color.blue(pal.primaryFg)
                    )
                    bubble.addView(TextView(act).apply {
                        text = m.attachmentSummary
                        textSize = 11.5f
                        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                        setTextColor(pal.primaryFg)
                        background = pal.box(badgeBg, 0, 10f, density)
                        setPadding(dp(9), dp(5), dp(9), dp(5))
                    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(7)
                    })
                }

                bubble.addView(TextView(act).apply {
                    text = if (isUser) m.content else formatRichReply(m.content)
                    textSize = 13.5f
                    setTextColor(if (isUser) pal.primaryFg else pal.text)
                    setLineSpacing(dp(2).toFloat(), 1f)
                    setTextIsSelectable(true)
                })
                if (!isUser) {
                    if (m.jumpSections.isNotEmpty()) {
                        val jumpCol = LinearLayout(act).apply {
                            orientation = LinearLayout.VERTICAL
                        }
                        for ((jIdx, sec) in m.jumpSections.distinct().withIndex()) {
                            val label = when (sec) {
                                1 -> "Войти в Сетевой город →"
                                3 -> "Войти в Эл. ЮУрГУ →"
                                else -> continue
                            }
                            val btn = TextView(act).apply {
                                text = label
                                textSize = 12f
                                gravity = Gravity.CENTER
                                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                                setTextColor(pal.primaryFg)
                                background = pal.ripple(pal.primaryBtnBg(12f, density))
                                setPadding(dp(12), dp(8), dp(12), dp(8))
                                isClickable = true
                                isFocusable = true
                                setOnClickListener {
                                    haptic(this)
                                    onNavigateSection(sec)
                                }
                            }
                            jumpCol.addView(btn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                                if (jIdx > 0) topMargin = dp(6)
                            })
                        }
                        bubble.addView(jumpCol, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            topMargin = dp(9)
                        })
                    }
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
                        setTextColor(pal.accent)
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

        return root
    }

    /**
     * Закреплённый в самом низу экрана композер ИИ-помощника (всегда внизу над доком/клавиатурой).
     */
    fun buildComposerBar(): View {
        val pal = getPal()
        val isNothing = pal.isMySchool
        recTimerView = null

        val wrap = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        // Индикатор обработки вложений (видео/фото/файлы)
        if (processingAttachmentCount > 0) {
            wrap.addView(TextView(act).apply {
                text = if (processingAttachmentCount > 1) "Обработка вложений ($processingAttachmentCount)…" else "Обработка вложения…"
                textSize = 12f
                setTextColor(pal.muted)
                background = pal.box(pal.surfaceRaised, pal.borderSoft, 12f, density)
                setPadding(dp(11), dp(6), dp(11), dp(6))
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6)
            })
        }

        // Панель живой записи голоса
        if (isRecording) {
            wrap.addView(buildRecordingBar(pal), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6)
            })
        }

        // Горизонтальная лента прикреплённых файлов/фото/видео/голосовых
        if (pendingAttachments.isNotEmpty()) {
            wrap.addView(buildPendingAttachmentsBar(pal), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6)
            })
            // #44: Быстрые кнопки в 1 тап прямо над полем ввода при наличии фото/PDF/файла
            val quickPresetRow = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            fun makeQuickBtn(label: String, preset: String): TextView {
                val active = pendingPreset == preset
                return TextView(act).apply {
                    text = label
                    textSize = 11.5f
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    setTextColor(if (active) pal.primaryFg else pal.accent)
                    background = if (active) pal.ripple(pal.primaryBtnBg(11f, density))
                    else pal.ripple(pal.box(pal.accentAlpha(if (pal.light) 0x16 else 0x22), pal.accentAlpha(0x52), 11f, density))
                    setPadding(dp(11), dp(6), dp(11), dp(6))
                    isClickable = !busy && !isRecording
                    isFocusable = !busy && !isRecording
                    setOnClickListener {
                        if (busy || isRecording) return@setOnClickListener
                        haptic(this)
                        dismissAttachPopover()
                        sendPrompt(draftText, presetOverride = preset)
                    }
                }
            }
            quickPresetRow.addView(makeQuickBtn("📝 Сделать конспект", "summary"), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                rightMargin = dp(7)
            })
            quickPresetRow.addView(makeQuickBtn("🔖 Шпаргалка", "cheatsheet"))
            wrap.addView(quickPresetRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6)
            })
        } else if (pendingPreset.isNotEmpty()) {
            val badgeRow = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = pal.box(pal.accentAlpha(if (pal.light) 0x14 else 0x20), pal.accentAlpha(0x48), 11f, density)
                setPadding(dp(10), dp(5), dp(8), dp(5))
            }
            badgeRow.addView(TextView(act).apply {
                text = if (pendingPreset == "summary") "📝 Режим: Конспект · прикрепи фото/PDF или напиши тему"
                else "🔖 Режим: Шпаргалка · прикрепи фото/PDF или напиши тему"
                textSize = 11.5f
                setTextColor(pal.accent)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            badgeRow.addView(TextView(act).apply {
                text = "×"
                textSize = 15f
                setTextColor(pal.accent)
                setPadding(dp(8), 0, dp(4), 0)
                isClickable = true
                setOnClickListener {
                    haptic(this)
                    pendingPreset = ""
                    onStateChanged()
                }
            })
            wrap.addView(badgeRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6)
            })
        }

        // Мультимодальный композер: [+] [Поле ввода] [🎙] [Отправить]
        val composer = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
            background = if (isNothing) pal.outlinePill(24f, density) else pal.box(pal.surfaceSoft, pal.border, 18f, density)
            setPadding(dp(6), dp(6), dp(6), dp(6))
        }

        val attachBtn = FrameLayout(act).apply {
            background = pal.ripple(pal.box(pal.surfaceRaised, pal.borderSoft, 18f, density))
            alpha = if (busy || isRecording) 0.42f else 1f
            isClickable = !busy && !isRecording
            isFocusable = !busy && !isRecording
            contentDescription = "Прикрепить фото, видео, файл или текст"
        }
        val plusIv = ImageView(act).apply {
            setImageResource(R.drawable.ic_plus)
            setColorFilter(pal.text)
        }
        attachBtn.addView(plusIv, FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
        attachBtn.setOnClickListener {
            if (!busy && !isRecording) {
                haptic(attachBtn)
                showAttachPopover(attachBtn, plusIv)
            }
        }

        val sendBtn = FrameLayout(act).apply {
            background = pal.ripple(pal.primaryBtnBg(18f, density))
            val canSendNow = !busy && !isRecording && (draftText.isNotBlank() || pendingAttachments.isNotEmpty())
            alpha = if (canSendNow) 1f else 0.45f
            isClickable = canSendNow
            isFocusable = canSendNow
            contentDescription = "Отправить"
        }
        sendBtn.addView(ImageView(act).apply {
            setImageResource(R.drawable.ic_navigation)
            setColorFilter(pal.primaryFg)
        }, FrameLayout.LayoutParams(dp(17), dp(17), Gravity.CENTER))

        val inp = EditText(act).apply {
            hint = "Спроси про ДЗ, фото, файл или задачу…"
            setHintTextColor(pal.muted)
            setTextColor(pal.text)
            textSize = 14f
            background = null
            maxLines = 4
            isEnabled = !busy && !isRecording
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_SEND
            setPadding(dp(8), dp(7), dp(6), dp(7))
            if (draftText.isNotEmpty()) {
                setText(draftText)
                setSelection(draftText.length)
            }
        }
        composerInputRef = inp
        inp.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                draftText = s?.toString() ?: ""
                val canSend = !busy && !isRecording && (draftText.isNotBlank() || pendingAttachments.isNotEmpty())
                sendBtn.alpha = if (canSend) 1f else 0.45f
                sendBtn.isClickable = canSend
                sendBtn.isFocusable = canSend
            }
        })

        val micBtn = FrameLayout(act).apply {
            background = if (isRecording) {
                pal.ripple(pal.box(Color.parseColor("#EF4444"), 0, 18f, density))
            } else {
                pal.ripple(pal.box(pal.surfaceRaised, pal.borderSoft, 18f, density))
            }
            alpha = if (busy) 0.42f else 1f
            isClickable = !busy
            isFocusable = !busy
            contentDescription = if (isRecording) "Остановить запись" else "Голосовое сообщение"
        }
        micBtn.addView(ImageView(act).apply {
            setImageDrawable(
                if (isRecording) StopSquareDrawable(Color.WHITE)
                else MicIconDrawable(pal.text)
            )
        }, FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
        micBtn.setOnClickListener {
            if (busy) return@setOnClickListener
            haptic(micBtn)
            dismissAttachPopover()
            if (isRecording) {
                stopVoiceRecording(attach = true)
            } else if (act.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                startVoiceRecording()
            } else {
                triggerVoicePermissionOrFallback()
            }
        }
        micBtn.setOnLongClickListener {
            if (busy || isRecording) return@setOnLongClickListener false
            haptic(micBtn)
            dismissAttachPopover()
            triggerVoicePermissionOrFallback()
            true
        }

        sendBtn.setOnClickListener {
            val txt = inp.text?.toString() ?: ""
            if ((txt.isNotBlank() || pendingAttachments.isNotEmpty()) && !busy && !isRecording) {
                haptic(sendBtn)
                dismissAttachPopover()
                if (modelDropdownOpen) setModelDropdownOpen(false, animate = false)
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

        composer.addView(attachBtn, LinearLayout.LayoutParams(dp(36), dp(36)))
        composer.addView(inp, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        composer.addView(micBtn, LinearLayout.LayoutParams(dp(36), dp(36)).apply { leftMargin = dp(4) })
        composer.addView(sendBtn, LinearLayout.LayoutParams(dp(36), dp(36)).apply { leftMargin = dp(5) })
        wrap.addView(composer, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        return wrap
    }
}

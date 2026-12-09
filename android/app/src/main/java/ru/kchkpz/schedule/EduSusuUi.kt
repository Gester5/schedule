package ru.kchkpz.schedule

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class EduSusuSnapshot(
    val updatedAt: Long = 0L,
    val pageTitle: String = "",
    val pageUrl: String = "",
    val coursesText: String = "",
    val deadlinesText: String = "",
    val pageText: String = ""
) {
    fun hasData(): Boolean =
        coursesText.isNotBlank() || deadlinesText.isNotBlank() || pageText.isNotBlank()
}

/** Локальное хранилище снимка видимых данных из «Электронного ЮУрГУ» (edu.susu.ru) для анализа ИИ. */
object EduSusuStore {
    private const val PREFS = "chkpz_edu_susu_prefs"
    private const val KEY_SNAP = "snapshot_v1"

    fun load(c: Context): EduSusuSnapshot {
        val raw = c.getSharedPreferences(PREFS, 0).getString(KEY_SNAP, null) ?: return EduSusuSnapshot()
        return try {
            val j = JSONObject(raw)
            EduSusuSnapshot(
                updatedAt = j.optLong("updatedAt", 0L),
                pageTitle = j.optString("pageTitle", ""),
                pageUrl = j.optString("pageUrl", ""),
                coursesText = j.optString("coursesText", ""),
                deadlinesText = j.optString("deadlinesText", ""),
                pageText = j.optString("pageText", "")
            )
        } catch (_: Exception) {
            EduSusuSnapshot()
        }
    }

    fun save(c: Context, snap: EduSusuSnapshot) {
        try {
            val prev = load(c)
            val merged = EduSusuSnapshot(
                updatedAt = if (snap.updatedAt > 0L) snap.updatedAt else System.currentTimeMillis(),
                pageTitle = snap.pageTitle.ifBlank { prev.pageTitle },
                pageUrl = snap.pageUrl.ifBlank { prev.pageUrl },
                coursesText = snap.coursesText.ifBlank { prev.coursesText },
                deadlinesText = snap.deadlinesText.ifBlank { prev.deadlinesText },
                pageText = snap.pageText.ifBlank { prev.pageText }
            )
            val j = JSONObject()
                .put("updatedAt", merged.updatedAt)
                .put("pageTitle", merged.pageTitle.take(200))
                .put("pageUrl", merged.pageUrl.take(300))
                .put("coursesText", merged.coursesText.take(2500))
                .put("deadlinesText", merged.deadlinesText.take(2500))
                .put("pageText", merged.pageText.take(4500))
            c.getSharedPreferences(PREFS, 0).edit().putString(KEY_SNAP, j.toString()).apply()
        } catch (_: Exception) {}
    }

    fun clear(c: Context) {
        c.getSharedPreferences(PREFS, 0).edit().remove(KEY_SNAP).apply()
    }

    fun buildAiContextText(c: Context): String {
        val s = load(c)
        if (!s.hasData()) return ""
        val sb = StringBuilder()
        if (s.updatedAt > 0L) {
            val dt = try { SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(Date(s.updatedAt)) } catch (_: Exception) { "" }
            if (dt.isNotBlank()) sb.append("Синхронизировано: $dt\n")
        }
        if (s.pageTitle.isNotBlank()) sb.append("Открытая страница: ${s.pageTitle}\n")
        if (s.pageUrl.isNotBlank()) sb.append("Адрес: ${s.pageUrl}\n")
        if (s.coursesText.isNotBlank()) sb.append("Курсы:\n${s.coursesText.take(1400)}\n")
        if (s.deadlinesText.isNotBlank()) sb.append("Предстоящие события и дедлайны:\n${s.deadlinesText.take(1400)}\n")
        if (s.pageText.isNotBlank()) sb.append("Содержимое открытой страницы:\n${s.pageText.take(2800)}")
        return sb.toString().trim()
    }
}

/**
 * Нативный раздел «Электронный ЮУрГУ» (https://edu.susu.ru/login):
 * - Встроенный WebView с сохранением cookies, загрузкой файлов и переходом по курсам/тестам/заданиям.
 * - Автоматическое (безопасное, без паролей) чтение открытых страниц Moodle в EduSusuStore для ИИ-помощника.
 * - Кнопка «В ИИ» в панели сверху отправляет текущую страницу прямо на разбор в ИИ-помощник.
 */
class EduSusuUi(
    private val act: Activity,
    private val getPal: () -> Palette,
    private val haptic: (View) -> Unit,
    private val onSendToAi: (prompt: String) -> Unit,
    private val onRequestFileChooser: (ValueCallback<Array<Uri>>, Intent) -> Unit
) {
    companion object {
        const val START_URL = "https://edu.susu.ru/login"
        const val HOME_URL = "https://edu.susu.ru/my/"

        // Безопасный JS-скрипт: читает ТОЛЬКО видимый учебный текст Moodle (никогда не читает input/password)
        private const val EXTRACT_JS = """
            (function(){
              try {
                var loc = String(location.href || '');
                if (/\/login\b/i.test(loc)) return JSON.stringify({ skip: true });
                var titleEl = document.querySelector('#page-header h1, .page-header-headings h1, h1');
                var title = (titleEl ? titleEl.innerText : document.title || '').replace(/\s+/g, ' ').trim();
                var courseLinks = Array.prototype.slice.call(document.querySelectorAll('a[href*="/course/view.php"]'));
                var cSet = {};
                var courses = [];
                courseLinks.forEach(function(a){
                  var t = (a.innerText || '').replace(/\s+/g, ' ').trim();
                  if (t && t.length > 2 && t.length < 140 && !cSet[t]) {
                    cSet[t] = 1;
                    courses.push(t);
                  }
                });
                var evEls = Array.prototype.slice.call(document.querySelectorAll('[data-region="event-list-item"], .calendar_event_course, .event, .block_calendar_upcoming .event'));
                var eSet = {};
                var events = [];
                evEls.forEach(function(el){
                  var t = (el.innerText || '').replace(/\s+/g, ' ').trim();
                  if (t && t.length > 3 && t.length < 240 && !eSet[t]) {
                    eSet[t] = 1;
                    events.push(t);
                  }
                });
                var mainEl = document.querySelector('#region-main, [role="main"], main') || document.body;
                var clone = mainEl ? mainEl.cloneNode(true) : null;
                var bodyTxt = '';
                if (clone) {
                  var bad = clone.querySelectorAll('script, style, nav, footer, input, textarea, select, button, .sr-only');
                  for (var i = 0; i < bad.length; i++) bad[i].remove();
                  bodyTxt = (clone.innerText || '').replace(/[ \t]+/g, ' ').replace(/\n{3,}/g, '\n\n').trim().slice(0, 4200);
                }
                return JSON.stringify({
                  skip: false,
                  title: title.slice(0, 180),
                  url: loc.slice(0, 260),
                  courses: courses.slice(0, 35).join('\n'),
                  deadlines: events.slice(0, 25).join('\n'),
                  pageText: bodyTxt
                });
              } catch (e) {
                return JSON.stringify({ skip: true });
              }
            })();
        """
    }

    private var rootView: LinearLayout? = null
    private var toolbarView: LinearLayout? = null
    private var urlLabel: TextView? = null
    private var progressBar: ProgressBar? = null
    private var btnBack: FrameLayout? = null
    private var icBack: ImageView? = null
    private var btnFwd: FrameLayout? = null
    private var icFwd: ImageView? = null
    private var btnReload: FrameLayout? = null
    private var icReload: ImageView? = null
    private var btnAi: LinearLayout? = null
    private var icAi: ImageView? = null
    private var txtAi: TextView? = null
    private var btnExt: FrameLayout? = null
    private var icExt: ImageView? = null
    private var webView: WebView? = null
    private var webWrap: FrameLayout? = null

    private val density get() = act.resources.displayMetrics.density
    private fun dp(v: Int): Int = (v * density).toInt()

    fun getOrCreateView(): View {
        rootView?.let {
            applyTheme()
            return it
        }
        return buildInternal()
    }

    fun canGoBack(): Boolean = webView?.canGoBack() == true
    fun goBack(): Boolean {
        val wv = webView ?: return false
        if (wv.canGoBack()) {
            wv.goBack()
            return true
        }
        return false
    }

    fun reload() {
        webView?.reload()
    }

    fun applyTheme() {
        val pal = getPal()
        val isNothing = pal.isMySchool
        toolbarView?.setBackgroundColor(Color.TRANSPARENT)
        val iconBtnBg = { pal.box(pal.surfaceSoft, pal.border, 10f, density) }
        btnBack?.background = iconBtnBg()
        btnFwd?.background = iconBtnBg()
        btnReload?.background = iconBtnBg()
        btnExt?.background = iconBtnBg()

        val canBack = webView?.canGoBack() == true
        val canFwd = webView?.canGoForward() == true
        icBack?.setColorFilter(if (canBack) pal.text else pal.dim)
        icFwd?.setColorFilter(if (canFwd) pal.text else pal.dim)
        icReload?.setColorFilter(pal.text2)
        icExt?.setColorFilter(pal.text2)

        urlLabel?.apply {
            setTextColor(pal.text2)
            background = pal.box(pal.surfaceSoft, pal.border, 10f, density)
        }
        btnAi?.background = pal.ripple(if (isNothing) pal.primaryBtnBg(10f, density) else pal.grad(10f, density))
        icAi?.setColorFilter(if (isNothing) pal.primaryFg else pal.onAccent)
        txtAi?.setTextColor(if (isNothing) pal.primaryFg else pal.onAccent)

        webWrap?.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(14).toFloat()
            setColor(if (pal.light) Color.WHITE else Color.parseColor("#0D0D11"))
            setStroke(dp(1).coerceAtLeast(1), pal.border)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun buildInternal(): View {
        val root = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setPadding(dp(12), dp(2), dp(12), dp(8))
        }

        val bar = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        fun makeIconBtn(iconRes: Int, desc: String, onClick: () -> Unit): Pair<FrameLayout, ImageView> {
            val box = FrameLayout(act).apply {
                isClickable = true
                isFocusable = true
                contentDescription = desc
            }
            val ic = ImageView(act).apply { setImageResource(iconRes) }
            box.addView(ic, FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER))
            box.setOnClickListener { haptic(box); onClick() }
            return box to ic
        }

        val (bBack, iBack) = makeIconBtn(R.drawable.ic_chevron_left, "Назад") { webView?.goBack() }
        val (bFwd, iFwd) = makeIconBtn(R.drawable.ic_chevron_right, "Вперёд") { webView?.goForward() }
        val (bRel, iRel) = makeIconBtn(R.drawable.ic_refresh, "Обновить") { webView?.reload() }
        val (bExt, iExt) = makeIconBtn(R.drawable.ic_share, "Открыть в браузере") {
            val cur = webView?.url ?: START_URL
            try { act.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(cur))) } catch (_: Exception) {}
        }

        btnBack = bBack; icBack = iBack
        btnFwd = bFwd; icFwd = iFwd
        btnReload = bRel; icReload = iRel
        btnExt = bExt; icExt = iExt

        val addr = TextView(act).apply {
            text = "edu.susu.ru"
            textSize = 11.5f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(9), dp(7), dp(9), dp(7))
            isClickable = true
            isFocusable = true
            setOnClickListener {
                haptic(this)
                webView?.loadUrl(HOME_URL)
            }
        }
        urlLabel = addr

        val aiBtn = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(9), dp(7), dp(10), dp(7))
            isClickable = true
            isFocusable = true
            contentDescription = "Отправить страницу на анализ ИИ"
        }
        val aiIc = ImageView(act).apply { setImageResource(R.drawable.ic_sparkles) }
        val aiTxt = TextView(act).apply {
            text = "В ИИ"
            textSize = 11.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(4), 0, 0, 0)
        }
        aiBtn.addView(aiIc, LinearLayout.LayoutParams(dp(13), dp(13)))
        aiBtn.addView(aiTxt)
        aiBtn.setOnClickListener {
            haptic(aiBtn)
            extractPageAndSendToAi()
        }
        btnAi = aiBtn; icAi = aiIc; txtAi = aiTxt

        val btnLp = { rMargin: Int -> LinearLayout.LayoutParams(dp(34), dp(34)).apply { rightMargin = dp(rMargin) } }
        bar.addView(bBack, btnLp(5))
        bar.addView(bFwd, btnLp(5))
        bar.addView(addr, LinearLayout.LayoutParams(0, dp(34), 1f).apply { rightMargin = dp(5) })
        bar.addView(aiBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)).apply { rightMargin = dp(5) })
        bar.addView(bRel, btnLp(5))
        bar.addView(bExt, LinearLayout.LayoutParams(dp(34), dp(34)))
        toolbarView = bar

        root.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(6)
        })

        val prog = ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            visibility = View.GONE
        }
        progressBar = prog
        root.addView(prog, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3)).apply {
            bottomMargin = dp(4)
        })

        val wrap = FrameLayout(act).apply {
            clipToOutline = true
        }
        webWrap = wrap

        val wv = WebView(act).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.loadWithOverviewMode = true
            settings.useWideViewPort = true
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
            settings.cacheMode = WebSettings.LOAD_DEFAULT
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE

            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val uri = request?.url ?: return false
                    val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: ""
                    if (scheme == "http" || scheme == "https") {
                        return false
                    }
                    try { act.startActivity(Intent(Intent.ACTION_VIEW, uri)) } catch (_: Exception) {}
                    return true
                }

                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    progressBar?.visibility = View.VISIBLE
                    updateUrlLabel(url)
                    applyTheme()
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    progressBar?.visibility = View.GONE
                    updateUrlLabel(url)
                    applyTheme()
                    CookieManager.getInstance().flush()
                    if (url != null && url.contains("edu.susu.ru", ignoreCase = true) && !url.contains("/login", ignoreCase = true)) {
                        syncPageToStoreSilent(view)
                    }
                }
            }

            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    progressBar?.progress = newProgress
                    if (newProgress >= 100) progressBar?.visibility = View.GONE
                }

                override fun onShowFileChooser(
                    webView: WebView?,
                    filePathCallback: ValueCallback<Array<Uri>>?,
                    fileChooserParams: FileChooserParams?
                ): Boolean {
                    if (filePathCallback == null) return false
                    val intent = try {
                        fileChooserParams?.createIntent() ?: Intent(Intent.ACTION_GET_CONTENT).setType("*/*")
                    } catch (_: Exception) {
                        Intent(Intent.ACTION_GET_CONTENT).setType("*/*")
                    }
                    onRequestFileChooser(filePathCallback, intent)
                    return true
                }
            }

            setDownloadListener(DownloadListener { url, _, _, _, _ ->
                if (!url.isNullOrBlank()) {
                    try {
                        act.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    } catch (_: Exception) {
                        Toast.makeText(act, "Не удалось открыть файл", Toast.LENGTH_SHORT).show()
                    }
                }
            })

            loadUrl(START_URL)
        }
        webView = wv
        wrap.addView(wv)
        root.addView(wrap, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        rootView = root
        applyTheme()
        return root
    }

    private fun updateUrlLabel(url: String?) {
        val clean = try {
            val u = Uri.parse(url ?: START_URL)
            val host = u.host ?: "edu.susu.ru"
            val p = u.path?.trim('/') ?: ""
            if (p.isBlank()) host else "$host/$p"
        } catch (_: Exception) {
            "edu.susu.ru"
        }
        urlLabel?.text = clean
    }

    private fun decodeEvalJson(raw: String?): JSONObject? {
        if (raw.isNullOrBlank() || raw == "null") return null
        return try {
            val unwrapped = JSONObject("{\"v\":$raw}").optString("v", "")
            if (unwrapped.startsWith("{")) JSONObject(unwrapped) else null
        } catch (_: Exception) {
            null
        }
    }

    private fun syncPageToStoreSilent(wv: WebView?) {
        wv ?: return
        wv.evaluateJavascript(EXTRACT_JS) { raw ->
            val obj = decodeEvalJson(raw) ?: return@evaluateJavascript
            if (obj.optBoolean("skip", true)) return@evaluateJavascript
            val snap = EduSusuSnapshot(
                updatedAt = System.currentTimeMillis(),
                pageTitle = obj.optString("title", ""),
                pageUrl = obj.optString("url", ""),
                coursesText = obj.optString("courses", ""),
                deadlinesText = obj.optString("deadlines", ""),
                pageText = obj.optString("pageText", "")
            )
            if (snap.hasData()) {
                EduSusuStore.save(act, snap)
            }
        }
    }

    private fun extractPageAndSendToAi() {
        val wv = webView
        if (wv == null) {
            Toast.makeText(act, "Сначала откройте страницу в Электронном ЮУрГУ", Toast.LENGTH_SHORT).show()
            return
        }
        wv.evaluateJavascript(EXTRACT_JS) { raw ->
            val obj = decodeEvalJson(raw)
            if (obj == null || obj.optBoolean("skip", true)) {
                Toast.makeText(act, "Войдите в Электронный ЮУрГУ и откройте курс, задание или личный кабинет", Toast.LENGTH_SHORT).show()
                return@evaluateJavascript
            }
            val title = obj.optString("title", "").ifBlank { "Электронный ЮУрГУ" }
            val snap = EduSusuSnapshot(
                updatedAt = System.currentTimeMillis(),
                pageTitle = title,
                pageUrl = obj.optString("url", ""),
                coursesText = obj.optString("courses", ""),
                deadlinesText = obj.optString("deadlines", ""),
                pageText = obj.optString("pageText", "")
            )
            if (snap.hasData()) {
                EduSusuStore.save(act, snap)
                Toast.makeText(act, "Данные из «$title» переданы ИИ", Toast.LENGTH_SHORT).show()
                onSendToAi("Проанализируй данные с моей страницы «$title» из Электронного ЮУрГУ (edu.susu.ru): выдели главное, задания, сроки и помоги с выполнением.")
            } else {
                Toast.makeText(act, "На странице не найдено текста для анализа", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun release() {
        try {
            webView?.stopLoading()
            webView?.destroy()
        } catch (_: Exception) {}
        webView = null
        rootView = null
    }
}

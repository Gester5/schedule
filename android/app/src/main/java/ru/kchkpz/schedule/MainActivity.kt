package ru.kchkpz.schedule

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.transition.AutoTransition
import android.transition.TransitionManager
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.time.DayOfWeek
import java.time.LocalDate
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {

    private var activeTab = 0 // 0 = Пары, 1 = Звонки, 2 = Виджет
    private var selectedDate: LocalDate? = null
    private var selectedBellGroup = 0 // 0 = Обычные, 1 = Вторник, 2 = Суббота
    private var expandedLessonN: Int? = null
    private var warnBanner: String? = null
    private var isFetching = false

    // Состояние проверки и установки обновлений APK
    private var availableUpdate: ReleaseInfo? = null
    private var updateStatusMsg: String? = null
    private var isCheckingUpdate = false
    private var downloadPct = -1
    private var pendingInstallAfterPerm = false
    private var updProgBar: ProgressBar? = null
    private var updStatusTxt: TextView? = null
    private var updBtnTxt: TextView? = null

    private lateinit var contentHost: FrameLayout
    private lateinit var topSubtitle: TextView
    private lateinit var btnGroup: View
    private lateinit var groupLabel: TextView
    private lateinit var btnRefresh: View
    private lateinit var icRefresh: ImageView
    private var spinAnim: ObjectAnimator? = null

    private val uiHandler = Handler(Looper.getMainLooper())
    private val liveTick = object : Runnable {
        override fun run() {
            if (activeTab == 0) renderCurrentTab(animate = false)
            uiHandler.postDelayed(this, 15_000L)
        }
    }

    private lateinit var tabViews: List<Triple<View, ImageView, TextView>>

    // Палитра
    private val cBg = Color.parseColor("#0F172A")
    private val cAccent = Color.parseColor("#38BDF8")
    private val cAccentLight = Color.parseColor("#BAE6FD")
    private val cText = Color.parseColor("#F1F5F9")
    private val cText2 = Color.parseColor("#CBD5E1")
    private val cMuted = Color.parseColor("#94A3B8")
    private val cDim = Color.parseColor("#64748B")
    private val cFaded = Color.parseColor("#475569")

    private val density get() = resources.displayMetrics.density
    private fun dp(v: Int): Int = (v * density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        FetchJobService.schedule(this)

        window.statusBarColor = cBg
        window.navigationBarColor = cBg

        setContentView(R.layout.activity_main)

        contentHost = findViewById(R.id.content_host)
        topSubtitle = findViewById(R.id.top_subtitle)
        btnGroup = findViewById(R.id.btn_group)
        groupLabel = findViewById(R.id.group_label)
        btnRefresh = findViewById(R.id.btn_refresh)
        icRefresh = findViewById(R.id.ic_refresh)

        tabViews = listOf(
            Triple(findViewById(R.id.tab_schedule), findViewById(R.id.tab_schedule_ic), findViewById(R.id.tab_schedule_txt)),
            Triple(findViewById(R.id.tab_bells), findViewById(R.id.tab_bells_ic), findViewById(R.id.tab_bells_txt)),
            Triple(findViewById(R.id.tab_widget), findViewById(R.id.tab_widget_ic), findViewById(R.id.tab_widget_txt))
        )

        selectedBellGroup = when (LocalDate.now().dayOfWeek) {
            DayOfWeek.TUESDAY -> 1
            DayOfWeek.SATURDAY -> 2
            else -> 0
        }

        readDateFromIntent(intent)

        tabViews.forEachIndexed { idx, (box, _, _) ->
            box.setOnClickListener {
                if (activeTab != idx) {
                    activeTab = idx
                    updateTabBar()
                    renderCurrentTab(animate = true)
                }
            }
        }

        attachPressScale(btnGroup)
        btnGroup.setOnClickListener { showGroupPicker() }

        attachPressScale(btnRefresh)
        btnRefresh.setOnClickListener { refreshNow() }

        updateTabBar()
        updateHeader()
        renderCurrentTab(animate = false)

        // При открытии сразу подтягиваем свежие данные и проверяем обновления
        Updater.cleanupOldApk(this)
        refreshNow()
        if (Updater.shouldAutoCheck(this)) {
            checkForUpdates(silent = true)
        }
    }

    override fun onResume() {
        super.onResume()
        uiHandler.removeCallbacks(liveTick)
        uiHandler.postDelayed(liveTick, 15_000L)
        if (pendingInstallAfterPerm) {
            pendingInstallAfterPerm = false
            if (Updater.canInstall(this) && Updater.apkFile(this).exists()) {
                try {
                    Updater.launchInstall(this)
                } catch (e: Exception) {
                    Toast.makeText(this, "Не удалось открыть установщик: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    override fun onPause() {
        super.onPause()
        uiHandler.removeCallbacks(liveTick)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (readDateFromIntent(intent)) {
            activeTab = 0
            updateTabBar()
            renderCurrentTab(animate = true)
        }
    }

    private fun readDateFromIntent(i: Intent?): Boolean {
        val raw = i?.getStringExtra("date") ?: return false
        return try {
            selectedDate = LocalDate.parse(raw)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun updateTabBar() {
        tabViews.forEachIndexed { idx, (box, ic, txt) ->
            val on = idx == activeTab
            box.background = if (on) getDrawable(R.drawable.seg_on) else null
            val col = if (on) cBg else cMuted
            ic.setColorFilter(col)
            txt.setTextColor(col)
        }
    }

    private fun updateHeader() {
        groupLabel.text = Repo.group(this)
        val ts = Repo.updatedAt(this)
        val cnt = Repo.daysCount(this)
        topSubtitle.text = if (ts == 0L) {
            "Демо-данные · нажмите обновить"
        } else {
            val t = SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(Date(ts))
            "ЮУрГУ · ЧКПЗ · $cnt дн. · $t"
        }
    }

    private fun setLoading(loading: Boolean) {
        isFetching = loading
        if (loading) {
            if (spinAnim == null) {
                spinAnim = ObjectAnimator.ofFloat(icRefresh, View.ROTATION, 0f, 360f).apply {
                    duration = 850
                    repeatCount = ValueAnimator.INFINITE
                    interpolator = LinearInterpolator()
                }
            }
            spinAnim?.start()
        } else {
            spinAnim?.cancel()
            icRefresh.animate().rotation(0f).setDuration(200).start()
        }
    }

    private fun refreshNow() {
        if (isFetching) return
        setLoading(true)
        Thread {
            val ok = try { Repo.fetch(this) } catch (_: Exception) { false }
            runOnUiThread {
                setLoading(false)
                warnBanner = if (ok) null else "Не удалось обновить · показаны сохранённые данные"
                updateHeader()
                renderCurrentTab(animate = false)
                ScheduleWidget.draw(this)
            }
        }.start()
    }

    private fun checkForUpdates(silent: Boolean) {
        if (isCheckingUpdate || downloadPct >= 0) return
        isCheckingUpdate = true
        if (!silent) {
            updateStatusMsg = "Проверка обновлений…"
            if (activeTab == 2) renderCurrentTab(animate = false)
        }
        Thread {
            val res = try {
                Updater.checkLatest(this) to null
            } catch (e: Exception) {
                null to (e.message ?: "нет сети")
            }
            runOnUiThread {
                isCheckingUpdate = false
                val (rel, err) = res
                if (rel != null && Updater.isNewer(this, rel)) {
                    availableUpdate = rel
                    updateStatusMsg = "Доступна новая версия v${rel.versionName}"
                    renderCurrentTab(animate = false)
                } else if (err != null) {
                    if (!silent) {
                        updateStatusMsg = "Не удалось проверить обновления ($err)"
                        if (activeTab == 2) renderCurrentTab(animate = false)
                    }
                } else {
                    availableUpdate = null
                    if (!silent) {
                        updateStatusMsg = "Установлена последняя версия (v${Updater.currentVersionName(this)})"
                        if (activeTab == 2) renderCurrentTab(animate = false)
                    }
                }
            }
        }.start()
    }

    private fun startUpdateDownload(rel: ReleaseInfo) {
        if (downloadPct >= 0) return
        downloadPct = 0
        updateStatusMsg = "Скачивание v${rel.versionName}… 0%"
        renderCurrentTab(animate = false)
        Thread {
            try {
                Updater.downloadApk(this, rel.apkUrl) { pct ->
                    runOnUiThread {
                        if (downloadPct != pct) {
                            downloadPct = pct
                            updateStatusMsg = "Скачивание v${rel.versionName}… $pct%"
                            updProgBar?.progress = pct
                            updStatusTxt?.text = updateStatusMsg
                            updBtnTxt?.text = "Скачивание… $pct%"
                        }
                    }
                }
                runOnUiThread {
                    downloadPct = -1
                    updateStatusMsg = "Версия v${rel.versionName} скачана"
                    renderCurrentTab(animate = false)
                    if (Updater.canInstall(this)) {
                        Updater.launchInstall(this)
                    } else {
                        pendingInstallAfterPerm = true
                        Toast.makeText(
                            this,
                            "Разрешите установку из этого источника — установка начнётся автоматически",
                            Toast.LENGTH_LONG
                        ).show()
                        Updater.openInstallPermission(this)
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    downloadPct = -1
                    updateStatusMsg = "Ошибка скачивания: ${e.message ?: "нет сети"}"
                    renderCurrentTab(animate = false)
                    Toast.makeText(this, "Не удалось скачать обновление", Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    private fun buildUpdateBanner(rel: ReleaseInfo): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.card_now)
            setPadding(dp(12), dp(11), dp(12), dp(11))
            elevation = dp(4).toFloat()
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(iconView(R.drawable.ic_download, 18, cAccent))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(TextView(this).apply {
            text = "Доступно обновление v${rel.versionName}"
            textSize = 13.5f
            setTextColor(cText)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        })
        col.addView(TextView(this).apply {
            text = when {
                downloadPct >= 0 -> "Скачивание… $downloadPct%"
                rel.notes.isNotBlank() -> rel.notes
                else -> "Нажмите «Обновить» для установки"
            }
            textSize = 11.5f
            setTextColor(cText2)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(2), 0, 0)
            if (downloadPct >= 0) updStatusTxt = this
        })
        row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            leftMargin = dp(10)
            rightMargin = dp(8)
        })
        if (downloadPct < 0) {
            val btn = TextView(this).apply {
                text = "Обновить"
                textSize = 12f
                setTextColor(cBg)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setBackgroundResource(R.drawable.chip_on)
                setPadding(dp(12), dp(7), dp(12), dp(7))
                isClickable = true
                isFocusable = true
            }
            attachPressScale(btn)
            btn.setOnClickListener { startUpdateDownload(rel) }
            row.addView(btn)
        }
        box.addView(row)
        if (downloadPct >= 0) {
            val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                progress = downloadPct
                progressDrawable = getDrawable(R.drawable.progress)
            }
            updProgBar = bar
            box.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(5)).apply {
                topMargin = dp(8)
            })
        }
        return box
    }

    private fun renderCurrentTab(animate: Boolean) {
        updProgBar = null
        updStatusTxt = null
        updBtnTxt = null
        val view = when (activeTab) {
            0 -> buildScheduleTab()
            1 -> buildBellsTab()
            else -> buildWidgetTab()
        }
        contentHost.removeAllViews()
        contentHost.addView(view)
        if (animate) {
            view.alpha = 0f
            view.translationY = dp(10).toFloat()
            view.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(220)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }
    }

    // =========================================================================
    // ВЫБОР ГРУППЫ (МОДАЛЬНОЕ ОКНО ПО КУРСАМ)
    // =========================================================================

    private fun showGroupPicker() {
        val groups = Repo.availableGroups(this)
        val current = Repo.group(this)

        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.widget_bg)
            setPadding(dp(18), dp(18), dp(18), dp(16))
        }

        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topRow.addView(TextView(this).apply {
            text = "Выберите группу"
            textSize = 18f
            setTextColor(cText)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        topRow.addView(TextView(this).apply {
            text = "${groups.size} шт."
            textSize = 12f
            setTextColor(cMuted)
        })
        card.addView(topRow, lpMatchWrap(bottom = dp(12)))

        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
        }
        val listBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        if (groups.size <= 1) {
            listBox.addView(TextView(this).apply {
                text = "Список групп загрузится после обновления расписания (нажмите ↻ в правом верхнем углу)."
                textSize = 13f
                setTextColor(cMuted)
                setPadding(0, dp(4), 0, dp(10))
            }, lpMatchWrap())
        }

        // Группируем по первой цифре (1 курс, 2 курс, 3 курс...)
        val byCourse = groups.groupBy { g ->
            val first = g.firstOrNull()
            if (first != null && first.isDigit()) "${first} курс" else "Другие"
        }

        val cols = 4
        for ((course, list) in byCourse) {
            listBox.addView(TextView(this).apply {
                text = course
                textSize = 12f
                setTextColor(cAccent)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            }, lpMatchWrap(top = dp(6), bottom = dp(6)))

            var i = 0
            while (i < list.size) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                }
                for (c in 0 until cols) {
                    val g = list.getOrNull(i + c)
                    val cell: View = if (g == null) {
                        View(this)
                    } else {
                        val active = g == current
                        TextView(this).apply {
                            text = g
                            textSize = 14f
                            gravity = Gravity.CENTER
                            includeFontPadding = false
                            typeface = Typeface.create("sans-serif-medium", if (active) Typeface.BOLD else Typeface.NORMAL)
                            setTextColor(if (active) cBg else cText)
                            setBackgroundResource(if (active) R.drawable.chip_on else R.drawable.chip_off)
                            setPadding(dp(4), dp(11), dp(4), dp(11))
                            isClickable = true
                            isFocusable = true
                            attachPressScale(this)
                            setOnClickListener {
                                if (g != Repo.group(this@MainActivity)) {
                                    Repo.setGroup(this@MainActivity, g)
                                    selectedDate = null
                                    expandedLessonN = null
                                    updateHeader()
                                    renderCurrentTab(animate = true)
                                    ScheduleWidget.draw(this@MainActivity)
                                }
                                dialog.dismiss()
                            }
                        }
                    }
                    row.addView(cell, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (c < cols - 1) rightMargin = dp(7)
                    })
                }
                listBox.addView(row, lpMatchWrap(bottom = dp(7)))
                i += cols
            }
        }

        scroll.addView(listBox)
        card.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // Ограничиваем высоту диалога
        val wrapper = FrameLayout(this).apply {
            setBackgroundResource(R.drawable.widget_border)
            addView(card)
        }
        val maxH = (resources.displayMetrics.heightPixels * 0.72f).toInt()
        val dlgW = (resources.displayMetrics.widthPixels * 0.90f).toInt()
        dialog.setContentView(wrapper)
        dialog.window?.setLayout(dlgW, ViewGroup.LayoutParams.WRAP_CONTENT)
        scroll.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        dialog.show()
        // Если групп много — ограничиваем высоту прокрутки
        wrapper.post {
            if (wrapper.height > maxH) {
                dialog.window?.setLayout(dlgW, maxH)
            }
        }
    }

    // =========================================================================
    // ВКЛАДКА 1: РАСПИСАНИЕ
    // =========================================================================

    private fun buildScheduleTab(): View {
        val v = try {
            Repo.view(this, selection = selectedDate)
        } catch (_: Exception) {
            DayView(null, "Расписание", "", null, emptyList(), emptyList(), null, "Ошибка чтения данных", null)
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = lpMatchWrap()
        }

        // Баннер новой версии приложения (если вышла на GitHub Releases)
        availableUpdate?.let { rel ->
            root.addView(buildUpdateBanner(rel), lpMatchWrap(bottom = dp(12)))
        }

        // Предупреждение о сети или демо-режиме
        val note = warnBanner ?: if (v.isSample) "Показан пример расписания · обновите при подключении к сети" else null
        if (note != null) {
            root.addView(buildBanner(note), lpMatchWrap(bottom = dp(12)))
        }

        // Горизонтальная лента дней (вкладки дат)
        if (v.navDates.isNotEmpty()) {
            val hsv = HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_NEVER
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            val today = LocalDate.now()
            var activeChip: View? = null
            for (d in v.navDates) {
                val active = d == v.date
                val chip = buildDayChip(d, today, active) {
                    if (selectedDate != d) {
                        selectedDate = d
                        expandedLessonN = null
                        renderCurrentTab(animate = true)
                    }
                }
                if (active) activeChip = chip
                row.addView(chip, LinearLayout.LayoutParams(dp(56), dp(64)).apply {
                    rightMargin = dp(8)
                })
            }
            hsv.addView(row)
            root.addView(hsv, lpMatchWrap(bottom = dp(14)))
            activeChip?.let { c ->
                hsv.post {
                    val x = (c.left - hsv.width / 2 + c.width / 2).coerceAtLeast(0)
                    hsv.smoothScrollTo(x, 0)
                }
            }
        }

        // Заголовок выбранного дня + бейдж
        val headRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        headRow.addView(TextView(this).apply {
            text = v.weekday
            textSize = 20f
            setTextColor(cText)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        headRow.addView(TextView(this).apply {
            text = "·  ${v.dateText}"
            textSize = 14f
            setTextColor(cMuted)
            setPadding(dp(8), 0, 0, 0)
        })
        if (v.relative != null) {
            headRow.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
            headRow.addView(TextView(this).apply {
                text = v.relative
                textSize = 11f
                setTextColor(cAccent)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setBackgroundResource(R.drawable.pill_accent)
                setPadding(dp(10), dp(4), dp(10), dp(4))
            })
        }
        root.addView(headRow, lpMatchWrap(bottom = dp(10)))

        // Карточка живого статуса + прогресс-бар
        v.status?.let { st ->
            root.addView(buildStatusCard(st), lpMatchWrap(bottom = dp(12)))
        }

        // Карточки пар
        if (v.lessons.isEmpty()) {
            root.addView(buildEmptyCard(v.message ?: "На этот день пар нет"), lpMatchWrap(bottom = dp(12)))
        } else {
            val cardsBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
            }
            v.lessons.forEachIndexed { i, lesson ->
                val state = v.states.getOrNull(i) ?: LessonState.LATER
                val card = buildLessonCard(lesson, state, if (state == LessonState.NOW) v.status else null, cardsBox)
                cardsBox.addView(card, lpMatchWrap(bottom = dp(10)))
            }
            root.addView(cardsBox, lpMatchWrap())
        }

        // Футер
        root.addView(TextView(this).apply {
            text = "Автообновление каждые 5 ч · тап по паре открывает подробности"
            textSize = 11.5f
            setTextColor(cDim)
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(4))
        }, lpMatchWrap())

        return root
    }

    private fun buildBanner(text: String): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundResource(R.drawable.status_bg)
        setPadding(dp(12), dp(9), dp(12), dp(9))
        addView(iconView(R.drawable.ic_sparkles, 14, cAccent))
        addView(TextView(context).apply {
            this.text = text
            textSize = 12f
            setTextColor(cText2)
            setPadding(dp(8), 0, 0, 0)
        })
    }

    private fun buildDayChip(d: LocalDate, today: LocalDate, active: Boolean, onClick: () -> Unit): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundResource(if (active) R.drawable.chip_on else R.drawable.chip_off)
            elevation = if (active) dp(6).toFloat() else 0f
            isClickable = true
            isFocusable = true
        }
        val wrap = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        )
        box.addView(TextView(this).apply {
            text = Repo.weekdayShort(d)
            textSize = 11f
            gravity = Gravity.CENTER
            includeFontPadding = false
            setTextColor(if (active) cBg else cMuted)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }, wrap)
        box.addView(TextView(this).apply {
            text = d.dayOfMonth.toString()
            textSize = 18f
            gravity = Gravity.CENTER
            includeFontPadding = false
            setTextColor(if (active) cBg else cText)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(4) })
        if (d == today) {
            box.addView(View(this).apply {
                setBackgroundColor(if (active) cBg else cAccent)
            }, LinearLayout.LayoutParams(dp(14), dp(2)).apply { topMargin = dp(4) })
        }
        attachPressScale(box)
        box.setOnClickListener { onClick() }
        return box
    }

    private fun buildStatusCard(st: Status): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.card_app)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            elevation = dp(4).toFloat()
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(iconView(ScheduleWidget.statusIcon(st.kind), 16, cAccent))
        row.addView(TextView(this).apply {
            text = st.text
            textSize = 13.5f
            setTextColor(cText)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(dp(9), 0, dp(8), 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        if (st.right.isNotEmpty()) {
            row.addView(TextView(this).apply {
                text = st.right
                textSize = 13f
                setTextColor(cAccent)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            })
        }
        box.addView(row)
        if (st.progress >= 0) {
            box.addView(
                buildProgressStrip(st.progress, st.elapsed, st.remaining),
                lpMatchWrap(top = dp(10))
            )
        }
        return box
    }

    /** Шкала заполнения: «Прошло 15 мин  ━━━━━━━━░░░░░░  Осталось 30 мин». */
    private fun buildProgressStrip(progressVal: Int, elapsed: String, remaining: String): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        if (elapsed.isNotEmpty()) {
            row.addView(TextView(this).apply {
                text = elapsed
                textSize = 11.5f
                includeFontPadding = false
                isSingleLine = true
                setTextColor(cMuted)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            })
        }
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progress = progressVal.coerceIn(0, 1000)
            progressDrawable = getDrawable(R.drawable.progress)
        }
        row.addView(bar, LinearLayout.LayoutParams(0, dp(6), 1f).apply {
            leftMargin = if (elapsed.isNotEmpty()) dp(8) else 0
            rightMargin = if (remaining.isNotEmpty()) dp(8) else 0
        })
        if (remaining.isNotEmpty()) {
            row.addView(TextView(this).apply {
                text = remaining
                textSize = 11.5f
                includeFontPadding = false
                isSingleLine = true
                setTextColor(cAccent)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            })
        }
        return row
    }

    private fun buildLessonCard(l: Lesson, state: LessonState, liveStatus: Status?, animParent: ViewGroup): View {
        val isNow = state == LessonState.NOW
        val isNext = state == LessonState.NEXT
        val isPast = state == LessonState.PAST
        val bgRes = when (state) {
            LessonState.NOW -> R.drawable.card_now
            LessonState.NEXT -> R.drawable.card_next
            LessonState.PAST -> R.drawable.card_past
            LessonState.LATER -> R.drawable.card_bg
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(bgRes)
            foreground = getDrawable(R.drawable.card_ripple)
            elevation = if (isNow) dp(8).toFloat() else dp(2).toFloat()
            setPadding(dp(12), dp(12), dp(12), dp(12))
            isClickable = true
            isFocusable = true
        }

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val badge = TextView(this).apply {
            text = l.n.toString()
            textSize = 15f
            gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setBackgroundResource(if (isNow) R.drawable.badge_now else R.drawable.badge_bg)
            setTextColor(when {
                isNow -> cBg
                isPast -> cDim
                else -> cAccent
            })
        }
        top.addView(badge, LinearLayout.LayoutParams(dp(36), dp(36)))

        val mid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(TextView(this).apply {
            text = l.subject
            textSize = 15f
            setTextColor(if (isPast) cDim else cText)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        if (l.room.isNotBlank()) {
            val roomPill = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(R.drawable.badge_bg)
                setPadding(dp(7), dp(3), dp(8), dp(3))
            }
            roomPill.addView(iconView(R.drawable.ic_map_pin, 11, if (isPast) cFaded else cAccent))
            roomPill.addView(TextView(this).apply {
                text = l.room
                textSize = 11.5f
                setTextColor(if (isPast) cDim else cText2)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setPadding(dp(4), 0, 0, 0)
            })
            titleRow.addView(roomPill, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = dp(8) })
        }
        mid.addView(titleRow)

        val metaRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        if (l.times.isNotEmpty()) {
            metaRow.addView(iconView(R.drawable.ic_clock, 12, when {
                isNow || isNext -> cAccent
                isPast -> cFaded
                else -> cMuted
            }))
            metaRow.addView(TextView(this).apply {
                text = l.times.joinToString(" · ")
                textSize = 12f
                setTextColor(when {
                    isNow -> cAccentLight
                    isPast -> cFaded
                    else -> cMuted
                })
                setPadding(dp(5), 0, dp(8), 0)
            })
        }
        val chevron = iconView(R.drawable.ic_chevron_down, 14, cDim)
        metaRow.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        metaRow.addView(chevron)
        mid.addView(metaRow, lpMatchWrap(top = dp(6)))

        if (l.teacher.isNotBlank()) {
            val tRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            tRow.addView(iconView(R.drawable.ic_user, 11, if (isPast) cFaded else cDim))
            tRow.addView(TextView(this).apply {
                text = l.teacher
                textSize = 12f
                setTextColor(if (isPast) cFaded else cMuted)
                setPadding(dp(5), 0, 0, 0)
            })
            mid.addView(tRow, lpMatchWrap(top = dp(4)))
        }

        top.addView(mid, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            leftMargin = dp(12)
        })
        card.addView(top)

        // Внизу идущей пары — живая шкала «Прошло … — Осталось …»
        if (isNow && liveStatus != null && liveStatus.progress >= 0) {
            val progWrap = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(10), 0, dp(2))
            }
            progWrap.addView(View(this).apply {
                setBackgroundColor(Color.parseColor("#1AFFFFFF"))
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                bottomMargin = dp(9)
            })
            progWrap.addView(buildProgressStrip(liveStatus.progress, liveStatus.elapsed, liveStatus.remaining))
            card.addView(progWrap)
        }

        val isOpen = expandedLessonN == l.n
        chevron.rotation = if (isOpen) 180f else 0f
        val details = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (isOpen) View.VISIBLE else View.GONE
            setPadding(dp(48), dp(10), 0, dp(2))
        }
        details.addView(View(this).apply {
            setBackgroundColor(Color.parseColor("#1AFFFFFF"))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                bottomMargin = dp(8)
            }
        })
        val stateLabel = when (state) {
            LessonState.NOW -> "Идёт прямо сейчас"
            LessonState.NEXT -> "Следующая пара"
            LessonState.PAST -> "Пара завершена"
            LessonState.LATER -> "Запланирована"
        }
        details.addView(TextView(this).apply {
            text = stateLabel
            textSize = 11.5f
            setTextColor(if (isNow || isNext) cAccent else cMuted)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        l.times.forEachIndexed { idx, slot ->
            val partName = if (l.times.size > 1) "${idx + 1}-я половина" else "Занятие целиком"
            details.addView(TextView(this).apply {
                text = "$partName:  $slot"
                textSize = 12f
                setTextColor(cText2)
                setPadding(0, dp(3), 0, 0)
            })
        }
        card.addView(details)

        attachPressScale(card)
        card.setOnClickListener {
            TransitionManager.beginDelayedTransition(animParent, AutoTransition().apply { duration = 180 })
            val nowOpen = details.visibility != View.VISIBLE
            details.visibility = if (nowOpen) View.VISIBLE else View.GONE
            expandedLessonN = if (nowOpen) l.n else null
            chevron.animate().rotation(if (nowOpen) 180f else 0f).setDuration(180).start()
        }
        return card
    }

    private fun buildEmptyCard(msg: String): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setBackgroundResource(R.drawable.card_app)
        setPadding(dp(20), dp(28), dp(20), dp(28))
        addView(iconView(R.drawable.ic_sparkles, 28, cAccent))
        addView(TextView(context).apply {
            text = msg
            textSize = 14f
            setTextColor(cMuted)
            gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, 0)
        })
    }

    // =========================================================================
    // ВКЛАДКА 2: РАСПИСАНИЕ ЗВОНКОВ
    // =========================================================================

    private fun buildBellsTab(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = lpMatchWrap()
        }

        val names = listOf("Обычные", "Вторник", "Суббота")
        val subs = listOf("Пн, Ср, Чт, Пт · по 45 мин", "Сокращённые · 60 мин", "Сокращённые · по 30 мин")
        val chipsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        names.forEachIndexed { i, title ->
            val on = i == selectedBellGroup
            val chip = TextView(this).apply {
                text = title
                textSize = 13f
                gravity = Gravity.CENTER
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(if (on) cBg else cText2)
                setBackgroundResource(if (on) R.drawable.chip_on else R.drawable.chip_off)
                setPadding(dp(12), dp(10), dp(12), dp(10))
                isClickable = true
                isFocusable = true
            }
            attachPressScale(chip)
            chip.setOnClickListener {
                if (selectedBellGroup != i) {
                    selectedBellGroup = i
                    renderCurrentTab(animate = true)
                }
            }
            chipsRow.addView(chip, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (i < names.lastIndex) rightMargin = dp(8)
            })
        }
        root.addView(chipsRow, lpMatchWrap(bottom = dp(10)))

        root.addView(TextView(this).apply {
            text = subs[selectedBellGroup]
            textSize = 12.5f
            setTextColor(cMuted)
        }, lpMatchWrap(bottom = dp(12)))

        val slots = when (selectedBellGroup) {
            1 -> Repo.BELLS_TUESDAY
            2 -> Repo.BELLS_SHORT
            else -> Repo.BELLS_REGULAR
        }

        for (s in slots) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(R.drawable.card_bg)
                setPadding(dp(12), dp(11), dp(14), dp(11))
            }
            card.addView(TextView(this).apply {
                text = s.n.toString()
                textSize = 14f
                gravity = Gravity.CENTER
                setTextColor(cAccent)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setBackgroundResource(R.drawable.badge_bg)
            }, LinearLayout.LayoutParams(dp(34), dp(34)))

            val timesRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            s.times.forEachIndexed { idx, slotTime ->
                if (idx > 0) {
                    timesRow.addView(TextView(this).apply {
                        text = "5м"
                        textSize = 11f
                        setTextColor(cDim)
                        setPadding(dp(6), 0, dp(6), 0)
                    })
                }
                timesRow.addView(TextView(this).apply {
                    text = slotTime
                    textSize = 13.5f
                    setTextColor(cText)
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    setBackgroundResource(R.drawable.badge_bg)
                    setPadding(dp(9), dp(5), dp(9), dp(5))
                })
            }
            card.addView(timesRow, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = dp(12)
            })
            root.addView(card, lpMatchWrap(bottom = dp(6)))

            if (s.breakAfter != null) {
                val brk = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                    setBackgroundResource(if (s.isBigBreak) R.drawable.pill_accent else R.drawable.status_bg)
                    setPadding(dp(12), dp(if (s.isBigBreak) 7 else 5), dp(12), dp(if (s.isBigBreak) 7 else 5))
                }
                brk.addView(iconView(
                    if (s.isBigBreak) R.drawable.ic_coffee else R.drawable.ic_clock,
                    if (s.isBigBreak) 13 else 11,
                    if (s.isBigBreak) cAccent else cMuted
                ))
                brk.addView(TextView(this).apply {
                    text = s.breakAfter
                    textSize = if (s.isBigBreak) 12f else 11.5f
                    setTextColor(if (s.isBigBreak) cAccent else cMuted)
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    setPadding(dp(6), 0, 0, 0)
                })
                root.addView(brk, lpMatchWrap(bottom = dp(8)))
            }
        }
        return root
    }

    // =========================================================================
    // ВКЛАДКА 3: НАСТРОЙКА ВИДЖЕТА И ЖИВОЕ ПРЕВЬЮ
    // =========================================================================

    private fun buildWidgetTab(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = lpMatchWrap()
        }

        // Живое превью виджета поверх градиента (как на обоях телефона)
        val backdrop = FrameLayout(this).apply {
            setBackgroundResource(R.drawable.preview_backdrop)
            setPadding(dp(14), dp(14), dp(14), dp(14))
            elevation = dp(6).toFloat()
        }
        val previewBox = FrameLayout(this)
        backdrop.addView(previewBox, lpMatchWrap())
        root.addView(backdrop, lpMatchWrap(bottom = dp(16)))

        fun rebuildPreview() {
            previewBox.removeAllViews()
            previewBox.addView(buildLiveWidgetPreview())
        }
        rebuildPreview()

        // Карточка настроек: группа + ползунки + переключатель
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.card_app)
            setPadding(dp(16), dp(16), dp(16), dp(16))
            elevation = dp(4).toFloat()
        }

        // 0. Выбор группы
        val grpRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            setPadding(0, dp(2), 0, dp(4))
        }
        grpRow.addView(TextView(this).apply {
            text = "Учебная группа"
            textSize = 14f
            setTextColor(cText)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val grpPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.pill_accent)
            setPadding(dp(10), dp(5), dp(8), dp(5))
        }
        grpPill.addView(TextView(this).apply {
            text = Repo.group(this@MainActivity)
            textSize = 13f
            setTextColor(cAccent)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        })
        grpPill.addView(iconView(R.drawable.ic_chevron_right, 13, cAccent).apply {
            setPadding(dp(3), 0, 0, 0)
        })
        grpRow.addView(grpPill)
        attachPressScale(grpRow)
        grpRow.setOnClickListener { showGroupPicker() }
        panel.addView(grpRow, lpMatchWrap(bottom = dp(14)))

        panel.addView(View(this).apply {
            setBackgroundColor(Color.parseColor("#14FFFFFF"))
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
            bottomMargin = dp(14)
        })

        // 1. Ползунок плотности фона
        val alphaVal = TextView(this).apply {
            text = "${Repo.bgAlpha(context)}%"
            textSize = 13f
            setTextColor(cAccent)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        panel.addView(settingHeader("Плотность фона", alphaVal), lpMatchWrap(bottom = dp(6)))
        panel.addView(styledSeekBar(maxVal = 65, curVal = Repo.bgAlpha(this) - 35) { p, done ->
            val pct = 35 + p
            alphaVal.text = "$pct%"
            Repo.setBgAlpha(this, pct)
            rebuildPreview()
            if (done) ScheduleWidget.draw(this)
        }, lpMatchWrap(bottom = dp(16)))

        // 2. Ползунок размера текста
        val scaleNames = arrayOf("Компактный", "Обычный", "Крупный")
        val scaleVal = TextView(this).apply {
            text = scaleNames[Repo.textScale(context)]
            textSize = 13f
            setTextColor(cAccent)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        panel.addView(settingHeader("Размер текста", scaleVal), lpMatchWrap(bottom = dp(6)))
        panel.addView(styledSeekBar(maxVal = 2, curVal = Repo.textScale(this)) { p, done ->
            scaleVal.text = scaleNames[p]
            Repo.setTextScale(this, p)
            rebuildPreview()
            if (done) ScheduleWidget.draw(this)
        }, lpMatchWrap(bottom = dp(16)))

        // 3. Переключатель преподавателя
        val swRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        swRow.addView(TextView(this).apply {
            text = "Показывать преподавателя"
            textSize = 14f
            setTextColor(cText)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val sw = Switch(this).apply {
            isChecked = Repo.showTeacher(context)
            thumbTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(cAccent, cMuted)
            )
            trackTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(Color.parseColor("#5538BDF8"), Color.parseColor("#334155"))
            )
            setOnCheckedChangeListener { _, checked ->
                Repo.setShowTeacher(this@MainActivity, checked)
                rebuildPreview()
                ScheduleWidget.draw(this@MainActivity)
            }
        }
        swRow.addView(sw)
        panel.addView(swRow, lpMatchWrap())

        root.addView(panel, lpMatchWrap(bottom = dp(16)))

        // Кнопка «Добавить виджет на экран»
        val pinBtn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.btn_primary)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            elevation = dp(6).toFloat()
            isClickable = true
            isFocusable = true
        }
        pinBtn.addView(iconView(R.drawable.ic_plus, 18, cBg))
        pinBtn.addView(TextView(this).apply {
            text = "Добавить виджет на экран"
            textSize = 15f
            setTextColor(cBg)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(8), 0, 0, 0)
        })
        attachPressScale(pinBtn)
        pinBtn.setOnClickListener { requestPinWidget() }
        root.addView(pinBtn, lpMatchWrap(bottom = dp(10)))

        root.addView(TextView(this).apply {
            text = "Или вручную: долгое нажатие на главный экран → Виджеты → Расписание ЧКПЗ"
            textSize = 12f
            setTextColor(cMuted)
            gravity = Gravity.CENTER
        }, lpMatchWrap(bottom = dp(18)))

        // Карточка обновлений приложения
        root.addView(buildUpdatesPanel(), lpMatchWrap())

        return root
    }

    private fun buildUpdatesPanel(): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.card_app)
            setPadding(dp(16), dp(15), dp(16), dp(15))
            elevation = dp(4).toFloat()
        }

        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(iconView(R.drawable.ic_download, 16, cAccent))
        head.addView(TextView(this).apply {
            text = "Обновления приложения"
            textSize = 14.5f
            setTextColor(cText)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(8), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        head.addView(TextView(this).apply {
            text = "v${Updater.currentVersionName(this@MainActivity)}"
            textSize = 11.5f
            setTextColor(cAccent)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setBackgroundResource(R.drawable.pill_accent)
            setPadding(dp(8), dp(3), dp(8), dp(3))
        })
        box.addView(head, lpMatchWrap(bottom = dp(12)))

        // Переключатель автопроверки
        val autoRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        autoRow.addView(TextView(this).apply {
            text = "Проверять автоматически"
            textSize = 13.5f
            setTextColor(cText2)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        autoRow.addView(Switch(this).apply {
            isChecked = Updater.autoCheckEnabled(context)
            thumbTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(cAccent, cMuted)
            )
            trackTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(Color.parseColor("#5538BDF8"), Color.parseColor("#334155"))
            )
            setOnCheckedChangeListener { _, checked ->
                Updater.setAutoCheckEnabled(this@MainActivity, checked)
            }
        })
        box.addView(autoRow, lpMatchWrap(bottom = dp(10)))

        // Статус последней проверки или прогресс скачивания
        val stText = updateStatusMsg ?: "Проверка новых версий через GitHub Releases"
        val stView = TextView(this).apply {
            text = stText
            textSize = 12f
            setTextColor(if (availableUpdate != null) cAccent else cMuted)
        }
        updStatusTxt = stView
        box.addView(stView, lpMatchWrap(bottom = dp(if (downloadPct >= 0) 8 else 12)))

        if (downloadPct >= 0) {
            val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                progress = downloadPct
                progressDrawable = getDrawable(R.drawable.progress)
            }
            updProgBar = bar
            box.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(5)).apply {
                bottomMargin = dp(12)
            })
        }

        // Кнопка действия: установить найденное обновление ИЛИ проверить обновления
        val rel = availableUpdate
        val actBtn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setBackgroundResource(if (rel != null) R.drawable.btn_primary else R.drawable.card_next)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            isClickable = downloadPct < 0 && !isCheckingUpdate
            isFocusable = true
            alpha = if (downloadPct >= 0 || isCheckingUpdate) 0.6f else 1f
        }
        actBtn.addView(iconView(
            if (rel != null) R.drawable.ic_download else R.drawable.ic_refresh,
            16,
            if (rel != null) cBg else cAccent
        ))
        val btnLabel = TextView(this).apply {
            text = when {
                downloadPct >= 0 -> "Скачивание… $downloadPct%"
                isCheckingUpdate -> "Проверка…"
                rel != null -> "Установить v${rel.versionName}"
                else -> "Проверить обновления"
            }
            textSize = 14f
            setTextColor(if (rel != null) cBg else cText)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(8), 0, 0, 0)
        }
        updBtnTxt = btnLabel
        actBtn.addView(btnLabel)
        attachPressScale(actBtn)
        actBtn.setOnClickListener {
            if (rel != null) startUpdateDownload(rel) else checkForUpdates(silent = false)
        }
        box.addView(actBtn, lpMatchWrap())
        return box
    }

    private fun buildLiveWidgetPreview(): View {
        val v = try { Repo.view(this) } catch (_: Exception) {
            DayView(null, "Среда", "9 декабря", "сегодня", emptyList(), emptyList(), null, null, null)
        }
        val bgAlpha = (Repo.bgAlpha(this) * 255 / 100).coerceIn(85, 255)
        val delta = when (Repo.textScale(this)) { 0 -> -1f; 2 -> 1.5f; else -> 0f }
        val showTeacher = Repo.showTeacher(this)

        val frame = FrameLayout(this)
        frame.addView(ImageView(this).apply {
            setImageResource(R.drawable.widget_bg)
            scaleType = ImageView.ScaleType.FIT_XY
            imageAlpha = bgAlpha
        }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        frame.addView(ImageView(this).apply {
            setImageResource(R.drawable.widget_border)
            scaleType = ImageView.ScaleType.FIT_XY
        }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(12), dp(12))
        }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val dayLine = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        dayLine.addView(TextView(this).apply {
            text = v.weekday
            textSize = 17f
            setTextColor(cText)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        dayLine.addView(TextView(this).apply {
            text = v.group
            textSize = 10f
            setTextColor(cMuted)
            setBackgroundResource(R.drawable.badge_bg)
            setPadding(dp(6), dp(2), dp(6), dp(2))
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { leftMargin = dp(6) })
        titleCol.addView(dayLine)
        titleCol.addView(TextView(this).apply {
            text = v.dateText + (if (v.relative != null) "  ·  ${v.relative}" else "")
            textSize = 11.5f
            setTextColor(cMuted)
        })
        head.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        listOf(R.drawable.ic_chevron_left, R.drawable.ic_chevron_right, R.drawable.ic_refresh).forEach { ic ->
            head.addView(ImageView(this).apply {
                setImageResource(ic)
                setColorFilter(cText2)
                setBackgroundResource(R.drawable.btn_icon)
                setPadding(dp(7), dp(7), dp(7), dp(7))
            }, LinearLayout.LayoutParams(dp(28), dp(28)).apply { leftMargin = dp(5) })
        }
        col.addView(head, lpMatchWrap(bottom = dp(8)))

        // Строка статуса в превью (если пары сейчас не идут — показываем наглядный пример шкалы)
        val previewSt = v.status?.takeIf { it.progress >= 0 }
            ?: Status(StatusKind.NOW, "Идёт 2-я пара · 1-я пол.", "до 11:10", 333, "Прошло 15 мин", "Осталось 30 мин")
        val stPreview = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.status_bg)
            setPadding(dp(10), dp(7), dp(10), dp(7))
        }
        val stHead = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        stHead.addView(iconView(ScheduleWidget.statusIcon(previewSt.kind), 13, cAccent))
        stHead.addView(TextView(this).apply {
            text = previewSt.text
            textSize = 11.5f
            setTextColor(cText2)
            setPadding(dp(6), 0, dp(6), 0)
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        stHead.addView(TextView(this).apply {
            text = previewSt.right
            textSize = 11.5f
            setTextColor(cAccent)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        })
        stPreview.addView(stHead)
        stPreview.addView(
            buildProgressStrip(previewSt.progress, previewSt.elapsed, previewSt.remaining),
            lpMatchWrap(top = dp(6))
        )
        col.addView(stPreview, lpMatchWrap(bottom = dp(8)))

        val shown = v.lessons.take(3)
        shown.forEachIndexed { idx, l ->
            val st = v.states.getOrNull(idx) ?: if (idx == 1) LessonState.NOW else LessonState.LATER
            val now = st == LessonState.NOW
            val past = st == LessonState.PAST
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(when (st) {
                    LessonState.NOW -> R.drawable.card_now
                    LessonState.NEXT -> R.drawable.card_next
                    LessonState.PAST -> R.drawable.card_past
                    LessonState.LATER -> R.drawable.card_bg
                })
                setPadding(dp(8), dp(7), dp(10), dp(7))
            }
            row.addView(TextView(this).apply {
                text = l.n.toString()
                textSize = 12.5f + delta
                gravity = Gravity.CENTER
                setBackgroundResource(if (now) R.drawable.badge_now else R.drawable.badge_bg)
                setTextColor(if (now) cBg else if (past) cDim else cAccent)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            }, LinearLayout.LayoutParams(dp(26), dp(26)))

            val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val line1 = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            line1.addView(TextView(this).apply {
                text = l.subject
                textSize = 12.5f + delta
                setTextColor(if (past) cDim else cText)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            if (l.room.isNotBlank()) {
                line1.addView(TextView(this).apply {
                    text = l.room
                    textSize = 10.5f + delta * 0.7f
                    setTextColor(if (past) cDim else cText2)
                    setPadding(dp(6), 0, 0, 0)
                })
            }
            info.addView(line1)

            val line2 = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            line2.addView(TextView(this).apply {
                text = l.times.joinToString(" · ")
                textSize = 10.5f + delta * 0.7f
                setTextColor(if (now) cAccentLight else if (past) cFaded else cMuted)
                isSingleLine = true
            })
            if (showTeacher && l.teacher.isNotBlank()) {
                line2.addView(TextView(this).apply {
                    text = l.teacher
                    textSize = 10.5f + delta * 0.7f
                    setTextColor(if (past) cFaded else cDim)
                    gravity = Gravity.END
                    isSingleLine = true
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(dp(6), 0, 0, 0)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
            }
            info.addView(line2, lpMatchWrap(top = dp(3)))
            row.addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = dp(9)
            })
            col.addView(row, lpMatchWrap(bottom = if (idx < shown.lastIndex) dp(6) else 0))
        }
        frame.addView(col, lpMatchWrap())
        return frame
    }

    private fun requestPinWidget() {
        val mgr = AppWidgetManager.getInstance(this)
        val provider = ComponentName(this, ScheduleWidget::class.java)
        if (mgr.isRequestPinAppWidgetSupported) {
            mgr.requestPinAppWidget(provider, null, null)
        } else {
            Toast.makeText(
                this,
                "Удерживайте пустое место на рабочем столе → Виджеты → Расписание ЧКПЗ",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    // =========================================================================
    // ВСПОМОГАТЕЛЬНЫЕ UI-КОМПОНЕНТЫ
    // =========================================================================

    private fun settingHeader(label: String, valueView: TextView): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(TextView(context).apply {
            text = label
            textSize = 14f
            setTextColor(cText)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        addView(valueView)
    }

    private fun styledSeekBar(maxVal: Int, curVal: Int, onChange: (Int, Boolean) -> Unit): SeekBar =
        SeekBar(this).apply {
            max = maxVal
            progress = curVal.coerceIn(0, maxVal)
            progressDrawable = getDrawable(R.drawable.progress)
            thumb = getDrawable(R.drawable.seek_thumb)
            splitTrack = false
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) {
                    if (fromUser) onChange(p, false)
                }
                override fun onStartTrackingTouch(sb: SeekBar) {}
                override fun onStopTrackingTouch(sb: SeekBar) {
                    onChange(sb.progress, true)
                }
            })
        }

    private fun iconView(resId: Int, sizeDp: Int, color: Int): ImageView = ImageView(this).apply {
        setImageResource(resId)
        setColorFilter(color)
        layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
    }

    private fun attachPressScale(v: View) {
        v.setOnTouchListener { view, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN ->
                    view.animate().scaleX(0.97f).scaleY(0.97f).setDuration(90).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    view.animate().scaleX(1f).scaleY(1f).setDuration(140).start()
            }
            false
        }
    }

    private fun lpMatchWrap(top: Int = 0, bottom: Int = 0) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply {
        topMargin = top
        bottomMargin = bottom
    }
}

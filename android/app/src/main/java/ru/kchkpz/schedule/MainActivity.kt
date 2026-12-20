package ru.kchkpz.schedule

import android.Manifest
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.appwidget.AppWidgetManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.speech.RecognizerIntent
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.transition.AutoTransition
import android.transition.TransitionManager
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.NumberPicker
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {

    private var mainSection = 0 // 0 = Расписание, 1 = Сетевой город, 2 = ИИ-помощник, 3 = Электронный ЮУрГУ, 4 = Настройки
    private var activeTab = 0 // 0 = Пары, 1 = Звонки, 2 = Виджет
    private var sgoTab = 0 // 0 = Оценки, 1 = Дневник, 2 = Отчёты, 3 = Лента
    private var sgoSnapshot: SgoSnapshot? = null
    private var sgoBusy = false
    private var sgoLoginError: String? = null
    private var sgoDiaryWeek: LocalDate = LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    private val sgoExtraWeeks = HashMap<LocalDate, List<SgoDay>>()
    private var sgoWeekLoading = false
    private var sgoAutoRefreshed = false
    private lateinit var sgoUi: NetSchoolUi
    private lateinit var sgoReportsUi: NetSchoolReportsUi
    private lateinit var aiUi: AiAssistantUi
    private lateinit var eduUi: EduSusuUi
    private lateinit var supportUi: SupportUi
    private var eduTab = 0 // 0 = Курсы, 1 = Задания, 2 = Оценки, 3 = Лента
    private var eduSnapshot: EduSusuSnapshot? = null
    private var eduBusy = false
    private var eduLoginError: String? = null
    private var eduSelectedCourseId: Int? = null
    private var eduCourseSubTab = 0 // 0 = Темы и материалы, 1 = Оценки по курсу
    private var eduCourseLoading = false
    private var eduCourseError: String? = null
    private var eduAutoRefreshed = false
    private var pendingAiAttachKind: String? = null
    private var selectedDate: LocalDate? = null
    private var selectedBellGroup = 0 // 0 = Обычные, 1 = Вторник, 2 = Суббота
    private var expandedLessonN: Int? = null
    private var warnBanner: String? = null
    private var isFetching = false
    private var firstLaunchGroupPrompted = false
    private var statsPeriod = -1 // -1 = авто, 0 = Эта неделя, 1 = Следующая, 2 = Все дни
    private var qrModeApk = false // false = Веб+iPhone (с группой), true = Android APK

    companion object {
        private const val REQ_PICK_BG = 402
        private const val REQ_AI_ATTACH = 2041
        private const val REQ_RECORD_AUDIO = 2042
        private const val REQ_AI_SPEECH = 2043
        private const val PWA_BASE_URL = "https://gester5.github.io/schedule/"
        private const val APK_DOWNLOAD_URL = "https://github.com/Gester5/schedule/releases/latest/download/schedule-chkpz.apk"
        private const val COLLEGE_ADDRESS = "г. Челябинск, ул. Электростальская, 47а"
        private const val COLLEGE_LAT = "55.251696"
        private const val COLLEGE_LON = "61.382638"
    }

    // Состояние проверки обновлений APK
    private var availableUpdate: ReleaseInfo? = null
    private var updateStatusMsg: String? = null
    private var isCheckingUpdate = false
    private var updStatusTxt: TextView? = null
    private var shownUpdateDialogKey: String? = null
    private var updDialog: Dialog? = null

    private lateinit var pal: Palette

    private lateinit var appContainer: FrameLayout
    private lateinit var appBgImage: ImageView
    private lateinit var liveBgView: LiveBgView
    private lateinit var confettiView: ConfettiView
    private lateinit var rootView: LinearLayout
    // Адаптивная оболочка (flutter-build-responsive-layout): Navigation Rail на окнах >= 600dp
    private lateinit var mainPane: LinearLayout
    private lateinit var navRailWrap: ScrollView
    private lateinit var navRailInner: LinearLayout
    private lateinit var navRailDivider: View
    private lateinit var navRailBrand: TextView
    private lateinit var bottomDockWrap: LinearLayout
    private lateinit var topHeader: View
    private var isWideLayout = false
    private var adaptiveApplied = false
    private var lastWindowWidthDp = 0
    private var lastGridColumns = 1
    private var lastSettingsTwoCol = false
    private var lastFormCentered = false
    private var lastReportWidthDp = 0
    private lateinit var topTitle: TextView
    private lateinit var topSubtitle: TextView
    private lateinit var btnGroup: View
    private lateinit var groupLabel: TextView
    private lateinit var icGroupChev: ImageView
    private lateinit var btnStats: View
    private lateinit var icStats: ImageView
    private lateinit var btnSearch: View
    private lateinit var icSearch: ImageView
    private lateinit var btnSgoLogout: View
    private lateinit var icSgoLogout: ImageView
    private lateinit var btnEduLogout: View
    private lateinit var icEduLogout: ImageView
    private lateinit var btnAiClear: View
    private lateinit var icAiClear: ImageView
    private lateinit var segBar: View
    private lateinit var sgoSegBar: View
    private lateinit var eduSegBar: View
    private lateinit var bottomDockDivider: View
    private lateinit var bottomDock: View
    private lateinit var navSchedule: View
    private lateinit var navScheduleIc: ImageView
    private lateinit var navScheduleTxt: TextView
    private lateinit var navSgo: View
    private lateinit var navSgoIc: ImageView
    private lateinit var navSgoTxt: TextView
    private lateinit var navEdu: View
    private lateinit var navEduIc: ImageView
    private lateinit var navEduTxt: TextView
    private lateinit var navAi: View
    private lateinit var navAiIc: ImageView
    private lateinit var navAiTxt: TextView
    private lateinit var navSettings: View
    private lateinit var navSettingsIc: ImageView
    private lateinit var navSettingsTxt: TextView
    private lateinit var navSettingsBadge: View
    private lateinit var aiPinnedBar: FrameLayout
    private lateinit var aiComposerBar: FrameLayout
    private lateinit var pullIndicator: LinearLayout
    private lateinit var pullIc: ImageView
    private lateinit var pullTxt: TextView
    private lateinit var scrollView: ScrollView
    private lateinit var contentHost: FrameLayout
    private var daysStripView: View? = null
    private var scheduleDaysHsv: HorizontalScrollView? = null
    private var scheduleDayHost: FrameLayout? = null
    private var dayChipBoxes: LinkedHashMap<LocalDate, Triple<LinearLayout, TextView, TextView>> = LinkedHashMap()
    private var dayChipDots: HashMap<LocalDate, View?> = HashMap()
    private var lastShownDayIso: String? = null
    private var currentShownDate: LocalDate? = null
    private var currentNavPrev: LocalDate? = null
    private var currentNavNext: LocalDate? = null
    private var swipeStartX = 0f
    private var swipeStartY = 0f
    private var swipeEligible = false
    private var pullStartY = 0f
    private var pullStartX = 0f
    private var pullEligible = false
    private var pullDragging = false
    private var pullReady = false
    private var pullRefreshing = false
    private var pullSpinAnim: ObjectAnimator? = null

    private val uiHandler = Handler(Looper.getMainLooper())
    private val liveTick = object : Runnable {
        override fun run() {
            if (pal.light != Theme.current(this@MainActivity).light) {
                applyChromeTheme()
                renderCurrentTab(animate = false)
                ScheduleWidget.draw(this@MainActivity)
            } else if (mainSection == 0 && activeTab == 0 && !pullDragging && !pullRefreshing &&
                lastShownDayIso == LocalDate.now().toString()
            ) {
                refreshScheduleDayInPlace()
            }
            uiHandler.postDelayed(this, 15_000L)
        }
    }

    private lateinit var tabViews: List<Triple<View, ImageView, TextView>>
    private lateinit var sgoTabViews: List<Triple<View, ImageView, TextView>>
    private lateinit var eduTabViews: List<Triple<View, ImageView, TextView>>

    private val density get() = resources.displayMetrics.density
    private fun dp(v: Int): Int = (v * density).toInt()
    private val springEase: android.view.animation.Interpolator by lazy {
        try { PathInterpolator(0.22f, 1.15f, 0.36f, 1f) } catch (_: Throwable) { OvershootInterpolator(0.9f) }
    }
    private val springBounce: android.view.animation.Interpolator by lazy { OvershootInterpolator(2.2f) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            mainSection = savedInstanceState.getInt("st_mainSection", mainSection)
            activeTab = savedInstanceState.getInt("st_activeTab", activeTab)
            if (mainSection == 0 && activeTab == 3) {
                mainSection = 4
                activeTab = 0
            } else if (activeTab !in 0..2) {
                activeTab = 0
            }
            sgoTab = savedInstanceState.getInt("st_sgoTab", sgoTab)
            eduTab = savedInstanceState.getInt("st_eduTab", eduTab)
            pendingAiAttachKind = savedInstanceState.getString("st_pendingAiAttachKind", null)
        }
        Repo.applyV26DefaultStyleOnce(this)
        FetchJobService.schedule(this)
        Repo.pruneOldNotes(this)
        Repo.pruneOldEvents(this)

        pal = Theme.current(this)
        setContentView(R.layout.activity_main)

        appContainer = findViewById(R.id.app_container)
        appBgImage = findViewById(R.id.app_bg_image)
        liveBgView = findViewById(R.id.live_bg_view)
        confettiView = findViewById(R.id.confetti_view)
        rootView = findViewById(R.id.root_view)
        topTitle = findViewById(R.id.top_title)
        topSubtitle = findViewById(R.id.top_subtitle)
        btnGroup = findViewById(R.id.btn_group)
        groupLabel = findViewById(R.id.group_label)
        icGroupChev = findViewById(R.id.ic_group_chev)
        btnStats = findViewById(R.id.btn_stats)
        icStats = findViewById(R.id.ic_stats)
        btnSearch = findViewById(R.id.btn_search)
        icSearch = findViewById(R.id.ic_search)
        btnSgoLogout = findViewById(R.id.btn_sgo_logout)
        icSgoLogout = findViewById(R.id.ic_sgo_logout)
        btnEduLogout = findViewById(R.id.btn_edu_logout)
        icEduLogout = findViewById(R.id.ic_edu_logout)
        btnAiClear = findViewById(R.id.btn_ai_clear)
        icAiClear = findViewById(R.id.ic_ai_clear)
        segBar = findViewById(R.id.seg_bar)
        sgoSegBar = findViewById(R.id.sgo_seg_bar)
        eduSegBar = findViewById(R.id.edu_seg_bar)
        bottomDockDivider = findViewById(R.id.bottom_dock_divider)
        bottomDock = findViewById(R.id.bottom_dock)
        navSchedule = findViewById(R.id.nav_schedule)
        navScheduleIc = findViewById(R.id.nav_schedule_ic)
        navScheduleTxt = findViewById(R.id.nav_schedule_txt)
        navSgo = findViewById(R.id.nav_sgo)
        navSgoIc = findViewById(R.id.nav_sgo_ic)
        navSgoTxt = findViewById(R.id.nav_sgo_txt)
        navEdu = findViewById(R.id.nav_edu)
        navEduIc = findViewById(R.id.nav_edu_ic)
        navEduTxt = findViewById(R.id.nav_edu_txt)
        navAi = findViewById(R.id.nav_ai)
        navAiIc = findViewById(R.id.nav_ai_ic)
        navAiTxt = findViewById(R.id.nav_ai_txt)
        navSettings = findViewById(R.id.nav_settings)
        navSettingsIc = findViewById(R.id.nav_settings_ic)
        navSettingsTxt = findViewById(R.id.nav_settings_txt)
        navSettingsBadge = findViewById(R.id.nav_settings_badge)
        aiPinnedBar = findViewById(R.id.ai_pinned_bar)
        aiComposerBar = findViewById(R.id.ai_composer_bar)
        pullIndicator = findViewById(R.id.pull_indicator)
        pullIc = findViewById(R.id.pull_ic)
        pullTxt = findViewById(R.id.pull_txt)
        scrollView = findViewById(R.id.scroll)
        contentHost = findViewById(R.id.content_host)
        mainPane = findViewById(R.id.main_pane)
        navRailWrap = findViewById(R.id.nav_rail_wrap)
        navRailInner = findViewById(R.id.nav_rail_inner)
        navRailDivider = findViewById(R.id.nav_rail_divider)
        navRailBrand = findViewById(R.id.nav_rail_brand)
        bottomDockWrap = findViewById(R.id.bottom_dock_wrap)
        topHeader = findViewById(R.id.top_header)
        UiKit.applyDisplayTitle(topTitle, 23f)
        // Тап по заголовку — плавно наверх (flutter-ui-essentials: tap header to scroll to top)
        (topTitle.parent?.parent as? View)?.apply {
            isClickable = true
            setOnClickListener { scrollView.smoothScrollTo(0, 0) }
        }
        // Первичная раскладка по ширине окна ещё до первого рендера (без привязки к типу устройства)
        applyAdaptiveLayout(UiKit.windowWidthDp(this), rerender = false)
        appContainer.addOnLayoutChangeListener { _, l, _, r, _, ol, _, or, _ ->
            if ((r - l) != (or - ol) && (r - l) > 0) {
                appContainer.post { onWindowWidthChanged() }
            }
        }

        tabViews = listOf(
            Triple(findViewById(R.id.tab_schedule), findViewById(R.id.tab_schedule_ic), findViewById(R.id.tab_schedule_txt)),
            Triple(findViewById(R.id.tab_bells), findViewById(R.id.tab_bells_ic), findViewById(R.id.tab_bells_txt)),
            Triple(findViewById(R.id.tab_widget), findViewById(R.id.tab_widget_ic), findViewById(R.id.tab_widget_txt))
        )
        // 4 вкладки СГО в порядке: Оценки | Дневник | Отчёты | Лента
        // (0 = Оценки, 1 = Дневник, 2 = Отчёты, 3 = Лента)
        val sgoTabReportsBox = findViewById<View>(R.id.sgo_tab_debts)
        val sgoTabReportsIc = findViewById<ImageView>(R.id.sgo_tab_debts_ic).apply {
            setImageResource(R.drawable.ic_file_text)
        }
        val sgoTabReportsTxt = findViewById<TextView>(R.id.sgo_tab_debts_txt).apply {
            text = "Отчёты"
        }
        sgoTabViews = listOf(
            Triple(findViewById(R.id.sgo_tab_grades), findViewById(R.id.sgo_tab_grades_ic), findViewById(R.id.sgo_tab_grades_txt)),
            Triple(findViewById(R.id.sgo_tab_diary), findViewById(R.id.sgo_tab_diary_ic), findViewById(R.id.sgo_tab_diary_txt)),
            Triple(sgoTabReportsBox, sgoTabReportsIc, sgoTabReportsTxt),
            Triple(findViewById(R.id.sgo_tab_feed), findViewById(R.id.sgo_tab_feed_ic), findViewById(R.id.sgo_tab_feed_txt))
        )
        // Сбалансированные веса и отступы, чтобы все 4 вкладки аккуратно помещались на 360dp
        val sgoTabWeights = floatArrayOf(1.0f, 1.08f, 1.02f, 0.90f)
        val sgoTabLabels = arrayOf("Оценки", "Дневник", "Отчёты", "Лента")
        sgoTabViews.forEachIndexed { idx, (box, ic, txt) ->
            (box.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
                lp.weight = sgoTabWeights[idx]
                box.layoutParams = lp
            }
            box.setPadding(dp(2), 0, dp(2), 0)
            (ic.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
                lp.width = dp(13)
                lp.height = dp(13)
                ic.layoutParams = lp
            }
            txt.text = sgoTabLabels[idx]
            txt.maxLines = 1
            txt.ellipsize = TextUtils.TruncateAt.END
            txt.textSize = 11f
            (txt.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
                lp.leftMargin = dp(3)
                txt.layoutParams = lp
            }
        }

        eduTabViews = listOf(
            Triple(findViewById(R.id.edu_tab_courses), findViewById(R.id.edu_tab_courses_ic), findViewById(R.id.edu_tab_courses_txt)),
            Triple(findViewById(R.id.edu_tab_tasks), findViewById(R.id.edu_tab_tasks_ic), findViewById(R.id.edu_tab_tasks_txt)),
            Triple(findViewById(R.id.edu_tab_grades), findViewById(R.id.edu_tab_grades_ic), findViewById(R.id.edu_tab_grades_txt)),
            Triple(findViewById(R.id.edu_tab_feed), findViewById(R.id.edu_tab_feed_ic), findViewById(R.id.edu_tab_feed_txt))
        )

        sgoSnapshot = NetSchoolStore.loadSnapshot(this)
        eduSnapshot = EduSusuStore.loadSnapshot(this)
        sgoUi = NetSchoolUi(
            act = this,
            getPal = { pal },
            hasBackdrop = { CustomBg.hasActiveAppBackdrop(this) },
            haptic = { v -> haptic(v) },
            onLoginSubmit = { un, pw, scid, rem -> performSgoLogin(un, pw, scid, rem) },
            onStartDemo = { startSgoDemo() },
            onExitDemoOrLogout = { handleSgoExitOrLogout() },
            onSelectWeek = { wk -> selectSgoDiaryWeek(wk) },
            onRefresh = { refreshSgoNow(fromPull = false, silent = false) }
        )
        sgoReportsUi = NetSchoolReportsUi(
            act = this,
            getPal = { pal },
            haptic = { v -> haptic(v) },
            onStateChanged = { keepScroll ->
                if (mainSection == 1 && sgoTab == 2) {
                    renderCurrentTab(animate = false, keepScroll = keepScroll)
                    if (!keepScroll) scrollView.post { scrollView.scrollTo(0, 0) }
                }
            }
        )
        aiUi = AiAssistantUi(
            act = this,
            getPal = { pal },
            getSgoSnap = { sgoSnapshot },
            getEduSnap = { eduSnapshot },
            haptic = { v -> haptic(v) },
            onStateChanged = {
                updateSectionChrome()
                updateHeader()
                // Перерисовка ИИ-вкладки (выбор модели, настройки, ключ, вложения) НЕ должна
                // прокручивать экран вниз: сохраняем текущую позицию прокрутки.
                // Вниз прокручиваем только явно через onScrollBottom (отправка/ответ).
                if (mainSection == 2) renderCurrentTab(animate = false, autoScrollAi = false, keepScroll = true)
            },
            onScrollBottom = {
                scrollAiToBottom(smooth = true)
            },
            onRequestPickAttachment = { kind ->
                launchAiAttachmentPicker(kind)
            },
            onRequestVoiceInput = {
                handleAiVoiceInputRequest()
            },
            onNavigateSection = { sec ->
                switchMainSection(sec)
            }
        )
        eduUi = EduSusuUi(
            act = this,
            getPal = { pal },
            hasBackdrop = { CustomBg.hasActiveAppBackdrop(this) },
            haptic = { v -> haptic(v) },
            onLoginSubmit = { un, pw, rem -> performEduLogin(un, pw, rem) },
            onStartDemo = { startEduDemo() },
            onExitDemoOrLogout = { handleEduExitOrLogout() },
            onRefresh = { refreshEduNow(fromPull = false, silent = false) },
            onOpenCourse = { cid, sub -> openEduCourse(cid, sub) },
            onCloseCourse = {
                eduSelectedCourseId = null
                eduCourseError = null
                renderCurrentTab(animate = true)
                scrollView.post { scrollView.scrollTo(0, 0) }
            },
            onCourseSubTabChanged = { sub ->
                if (eduCourseSubTab != sub) {
                    eduCourseSubTab = sub
                    renderCurrentTab(animate = false)
                }
            },
            onSendToAi = { prompt ->
                if (mainSection == 4 && ::supportUi.isInitialized) supportUi.onSectionClosed()
                mainSection = 2
                updateBottomDock()
                updateTabBar()
                updateSectionChrome()
                updateHeader()
                renderCurrentTab(animate = false, autoScrollAi = true)
                aiUi.sendPrompt(prompt)
            }
        )
        supportUi = SupportUi(
            act = this,
            getPal = { pal },
            haptic = { v -> haptic(v) },
            getGroup = { Repo.group(this) },
            getName = { sgoSnapshot?.studentName?.takeIf { sgoSnapshot?.isDemo != true }.orEmpty() },
            onUnreadChanged = { unread ->
                navSettingsBadge.visibility = if (unread && mainSection != 4) View.VISIBLE else View.GONE
            }
        )
        navSettingsBadge.visibility = if (supportUi.hasUnread && mainSection != 4) View.VISIBLE else View.GONE

        selectedBellGroup = when (LocalDate.now().dayOfWeek) {
            DayOfWeek.TUESDAY -> 1
            DayOfWeek.SATURDAY -> 2
            else -> 0
        }

        readDateFromIntent(intent)

        tabViews.forEachIndexed { idx, (box, _, _) ->
            box.setOnClickListener {
                if (activeTab != idx) {
                    haptic(box)
                    activeTab = idx
                    updateTabBar()
                    renderCurrentTab(animate = true)
                }
            }
        }
        sgoTabViews.forEachIndexed { idx, (box, _, _) ->
            box.setOnClickListener {
                if (sgoTab != idx) {
                    haptic(box)
                    sgoTab = idx
                    updateTabBar()
                    renderCurrentTab(animate = true)
                } else if (idx == 2 && ::sgoReportsUi.isInitialized && sgoReportsUi.isViewingReport) {
                    haptic(box)
                    sgoReportsUi.closeReport()
                }
            }
        }
        eduTabViews.forEachIndexed { idx, (box, _, _) ->
            box.setOnClickListener {
                if (eduTab != idx) {
                    haptic(box)
                    eduTab = idx
                    if (idx != 0) eduSelectedCourseId = null
                    updateTabBar()
                    renderCurrentTab(animate = true)
                    scrollView.post { scrollView.scrollTo(0, 0) }
                } else if (idx == 0 && eduSelectedCourseId != null) {
                    haptic(box)
                    eduSelectedCourseId = null
                    renderCurrentTab(animate = true)
                    scrollView.post { scrollView.scrollTo(0, 0) }
                }
            }
        }

        attachPressScale(navSchedule)
        navSchedule.setOnClickListener { switchMainSection(0) }
        attachPressScale(navSgo)
        navSgo.setOnClickListener { switchMainSection(1) }
        attachPressScale(navEdu)
        navEdu.setOnClickListener { switchMainSection(3) }
        attachPressScale(navAi)
        navAi.setOnClickListener { switchMainSection(2) }
        attachPressScale(navSettings)
        navSettings.setOnClickListener { switchMainSection(4) }

        attachPressScale(btnSgoLogout)
        btnSgoLogout.setOnClickListener { haptic(it); handleSgoExitOrLogout() }
        attachPressScale(btnEduLogout)
        btnEduLogout.setOnClickListener { haptic(it); handleEduExitOrLogout() }
        attachPressScale(btnAiClear)
        btnAiClear.setOnClickListener { haptic(it); aiUi.clearHistory() }

        attachPressScale(btnGroup)
        btnGroup.setOnClickListener { haptic(it); showGroupPicker() }

        attachPressScale(btnStats)
        btnStats.setOnClickListener { haptic(it); showStatsDialog() }

        attachPressScale(btnSearch)
        btnSearch.setOnClickListener { haptic(it); showSearchDialog() }

        applyChromeTheme()
        updateHeader()
        renderCurrentTab(animate = false)

        Notifier.scheduleNextReminder(this)
        Notifier.scheduleAllCustomReminders(this)
        rootView.post { maybeShowFirstLaunchGroupPicker() }
        refreshNow()
        supportUi.pollSilentlyOnStart()
        if (AppLock.needsSectionUnlock(this, mainSection)) {
            if (AppLock.scope(this) == "private") {
                mainSection = 0
                updateBottomDock(animate = false)
                updateTabBar()
                updateSectionChrome()
                updateHeader()
                renderCurrentTab(animate = false)
            } else {
                AppLock.ensureUnlocked(this, pal, { v -> haptic(v) }, allowCancel = false, subtitle = "Введите PIN или подтвердите биометрией") {}
            }
        }
        if (Updater.autoCheckEnabled(this)) {
            checkForUpdates(silent = true)
        }
    }

    override fun onResume() {
        super.onResume()
        AppLock.onAppResumed(this, pal) { v -> haptic(v) }
        if (AppLock.needsSectionUnlock(this, mainSection) && AppLock.scope(this) == "private") {
            mainSection = 0
            updateBottomDock(animate = false)
            updateTabBar()
            updateSectionChrome()
            updateHeader()
            renderCurrentTab(animate = false)
        }
        // Если включена авто-тема (система / время суток) и режим сменился — плавно перекрашиваем UI
        if (pal.light != Theme.current(this).light) {
            applyChromeTheme()
            renderCurrentTab(animate = false)
        } else if (mainSection == 0 && activeTab == 0) {
            refreshScheduleDayInPlace()
        }
        // На ИИ-вкладке позицию прокрутки НЕ трогаем: onResume срабатывает и после выбора файла/фото
        // во внешнем пикере — раньше это бросало пользователя в самый низ чата.
        liveBgView.setRunning(true)
        ScheduleWidget.draw(this)
        uiHandler.removeCallbacks(liveTick)
        uiHandler.postDelayed(liveTick, 15_000L)
        if (mainSection == 4 && ::supportUi.isInitialized) supportUi.onSectionOpened()
        // Автоматически подтягиваем свежее расписание при возврате в приложение, если кэшу > 10 мин
        if (!isFetching && System.currentTimeMillis() - Repo.updatedAt(this) > 10L * 60 * 1000L) {
            refreshScheduleSilent()
        }
        if (Updater.autoCheckEnabled(this) && Updater.shouldAutoCheck(this)) {
            checkForUpdates(silent = true)
        }
    }

    override fun onPause() {
        super.onPause()
        AppLock.onAppPaused()
        liveBgView.setRunning(false)
        uiHandler.removeCallbacks(liveTick)
        if (::supportUi.isInitialized) supportUi.onSectionClosed()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("st_mainSection", mainSection)
        outState.putInt("st_activeTab", activeTab)
        outState.putInt("st_sgoTab", sgoTab)
        outState.putInt("st_eduTab", eduTab)
        if (pendingAiAttachKind != null) {
            outState.putString("st_pendingAiAttachKind", pendingAiAttachKind)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        uiHandler.removeCallbacks(liveTick)
        if (::aiUi.isInitialized) aiUi.release()
        if (::supportUi.isInitialized) supportUi.release()
        AppLock.dismissActive()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (mainSection == 2 && ::aiUi.isInitialized && aiUi.closeOverlays()) {
            return
        }
        if (mainSection == 3 && eduSelectedCourseId != null) {
            eduSelectedCourseId = null
            eduCourseError = null
            renderCurrentTab(animate = true)
            return
        }
        if (mainSection == 1 && sgoTab == 2 && ::sgoReportsUi.isInitialized && sgoReportsUi.closeReport()) {
            return
        }
        super.onBackPressed()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (readDateFromIntent(intent)) {
            if (mainSection == 4 && ::supportUi.isInitialized) supportUi.onSectionClosed()
            mainSection = 0
            activeTab = 0
            updateBottomDock()
            updateTabBar()
            renderCurrentTab(animate = true)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 301) {
            val granted = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
            if (granted) {
                Notifier.scheduleNextReminder(this)
                Toast.makeText(this, "Уведомления включены", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "Разрешите уведомления в настройках телефона", Toast.LENGTH_SHORT).show()
            }
        } else if (requestCode == REQ_RECORD_AUDIO) {
            val granted = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
            if (::aiUi.isInitialized) {
                aiUi.onRecordAudioPermissionResult(granted)
            }
            if (!granted) {
                launchAiSpeechRecognizer(silentOnUnavailable = true)
            }
        }
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_AI_ATTACH) {
            val kind = pendingAiAttachKind
            pendingAiAttachKind = null
            if (resultCode != RESULT_OK) return
            val uris = ArrayList<Uri>()
            data?.data?.let { uris.add(it) }
            data?.clipData?.let { clip ->
                for (i in 0 until clip.itemCount) {
                    val u = clip.getItemAt(i)?.uri
                    if (u != null && !uris.contains(u)) uris.add(u)
                }
            }
            if (uris.isEmpty()) {
                Toast.makeText(this, "Не удалось получить выбранный файл", Toast.LENGTH_SHORT).show()
                return
            }
            if (mainSection != 2) {
                mainSection = 2
                updateBottomDock(animate = false)
                updateTabBar(animate = false)
                updateSectionChrome()
                updateHeader()
                renderCurrentTab(animate = false, autoScrollAi = false, keepScroll = true)
            }
            if (::aiUi.isInitialized) {
                val batch = uris.take(10)
                for (u in batch) {
                    try {
                        contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    } catch (_: Exception) {}
                }
                aiUi.addAttachmentsFromUris(batch, kind)
            }
            return
        }
        if (requestCode == REQ_AI_SPEECH && resultCode == RESULT_OK) {
            val spoken = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim()
            if (!spoken.isNullOrBlank() && ::aiUi.isInitialized) {
                aiUi.handleSpeechResultText(spoken)
            }
            return
        }
        if (requestCode == REQ_PICK_BG && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            Thread {
                val ok = CustomBg.saveFromUri(this, uri)
                runOnUiThread {
                    if (ok) {
                        Repo.setBgPreset(this, "")
                        Repo.setLiveBg(this, "")
                        applyCustomAppBackground()
                        renderCurrentTab(animate = false)
                        ScheduleWidget.draw(this)
                        Toast.makeText(this, "Фоновое фото установлено", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this, "Не удалось загрузить изображение", Toast.LENGTH_SHORT).show()
                    }
                }
            }.start()
        }
    }

    @Suppress("DEPRECATION")
    private fun launchAiAttachmentPicker(kind: String) {
        val slots = if (::aiUi.isInitialized) aiUi.remainingAttachmentSlots() else 10
        if (slots <= 0) {
            Toast.makeText(this, "Максимум 10 вложений за раз", Toast.LENGTH_SHORT).show()
            return
        }
        pendingAiAttachKind = kind
        val mime = when (kind) {
            "image" -> "image/*"
            "video" -> "video/*"
            else -> "*/*"
        }
        val candidates = ArrayList<Intent>()
        if ((kind == "image" || kind == "video") && Build.VERSION.SDK_INT >= 33) {
            candidates.add(Intent(MediaStore.ACTION_PICK_IMAGES).apply {
                type = mime
                if (slots >= 2) {
                    val sysMax = try { MediaStore.getPickImagesMaxLimit() } catch (_: Throwable) { 10 }
                    putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, minOf(slots, sysMax).coerceAtLeast(2))
                }
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            })
        }
        candidates.add(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = mime
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        })
        candidates.add(Intent(Intent.ACTION_GET_CONTENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = mime
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        })
        if (kind == "image") {
            candidates.add(Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI).apply {
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            })
        } else if (kind == "video") {
            candidates.add(Intent(Intent.ACTION_PICK, MediaStore.Video.Media.EXTERNAL_CONTENT_URI).apply {
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            })
        }
        for (intent in candidates) {
            try {
                AppLock.suppressRelockBriefly()
                startActivityForResult(intent, REQ_AI_ATTACH)
                return
            } catch (_: Exception) {}
        }
        pendingAiAttachKind = null
        Toast.makeText(this, "Не удалось открыть выбор файла на устройстве", Toast.LENGTH_SHORT).show()
    }

    private fun handleAiVoiceInputRequest() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_RECORD_AUDIO)
            return
        }
        // Если разрешение уже есть (например, долгое нажатие на микрофон) — открываем голосовой ввод в текст,
        // а если на устройстве нет распознавателя речи — запускаем встроенную запись .m4a.
        if (!launchAiSpeechRecognizer(silentOnUnavailable = true) && ::aiUi.isInitialized) {
            aiUi.startVoiceRecording()
        }
    }

    @Suppress("DEPRECATION")
    private fun launchAiSpeechRecognizer(silentOnUnavailable: Boolean = false): Boolean {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Говорите запрос для ИИ…")
        }
        if (intent.resolveActivity(packageManager) == null) {
            if (!silentOnUnavailable) {
                Toast.makeText(this, "Голосовой ввод не поддерживается на устройстве", Toast.LENGTH_SHORT).show()
            }
            return false
        }
        return try {
            startActivityForResult(intent, REQ_AI_SPEECH)
            true
        } catch (_: Exception) {
            if (!silentOnUnavailable) {
                Toast.makeText(this, "Не удалось запустить распознавание речи", Toast.LENGTH_SHORT).show()
            }
            false
        }
    }

    @Suppress("DEPRECATION")
    private fun pickBackgroundPhoto() {
        try {
            AppLock.suppressRelockBriefly()
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "image/*"
            }
            startActivityForResult(intent, REQ_PICK_BG)
        } catch (_: Exception) {
            try {
                AppLock.suppressRelockBriefly()
                startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType("image/*"), REQ_PICK_BG)
            } catch (_: Exception) {
                Toast.makeText(this, "Не удалось открыть галерею", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun haptic(v: View = rootView) {
        if (Repo.hapticsEnabled(this)) {
            try {
                v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            } catch (_: Exception) {}
        }
    }

    private fun fireConfetti() {
        haptic(confettiView)
        confettiView.burst(pal.accentRaw, pal.accent2)
    }

    private fun isTouchInsideView(v: View?, rawX: Float, rawY: Float): Boolean {
        if (v == null || !v.isShown) return false
        val loc = IntArray(2)
        v.getLocationOnScreen(loc)
        return rawX >= loc[0] && rawX <= loc[0] + v.width && rawY >= loc[1] && rawY <= loc[1] + v.height
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        val thresholdPx = dp(62).toFloat()
        val maxPullPx = dp(86).toFloat()
        val canPullScreen = mainSection == 0 ||
            (mainSection == 1 && sgoSnapshot != null && sgoSnapshot?.isDemo != true) ||
            (mainSection == 3 && eduSnapshot != null && eduSnapshot?.isDemo != true)

        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pullStartX = ev.rawX
                pullStartY = ev.rawY
                pullDragging = false
                pullReady = false
                // Разрешаем pull-to-refresh ТОЛЬКО если палец коснулся области scrollView,
                // когда прокрутка уже в самом верху; не блокируем СГО/Эл.ЮУрГУ флагом isFetching расписания!
                val activeBusy = when (mainSection) {
                    1 -> sgoBusy
                    3 -> eduBusy
                    else -> isFetching
                }
                pullEligible = canPullScreen && !activeBusy && !pullRefreshing &&
                    isTouchInsideView(scrollView, ev.rawX, ev.rawY) &&
                    !scrollView.canScrollVertically(-1)
                if (mainSection == 0 && activeTab == 0) {
                    swipeStartX = ev.rawX
                    swipeStartY = ev.rawY
                    swipeEligible = !isTouchInsideView(daysStripView, ev.rawX, ev.rawY) &&
                        isTouchInsideView(scrollView, ev.rawX, ev.rawY)
                } else {
                    swipeEligible = false
                }
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (!pullDragging) pullEligible = false
                swipeEligible = false
            }
            MotionEvent.ACTION_MOVE -> {
                // Скролл-драг закрывает клавиатуру на формах, но НЕ в чате ИИ, НЕ в чате поддержки и НЕ внутри самого поля ввода
                val focus = currentFocus
                val inSupportChat = mainSection == 4 && ::supportUi.isInitialized && supportUi.isInputFocused()
                if (mainSection != 2 && !inSupportChat && focus is android.widget.EditText &&
                    !isTouchInsideView(focus, pullStartX, pullStartY) &&
                    isTouchInsideView(scrollView, ev.rawX, ev.rawY)
                ) {
                    val vDy = kotlin.math.abs(ev.rawY - pullStartY)
                    val vDx = kotlin.math.abs(ev.rawX - pullStartX)
                    if (vDy > dp(18) && vDy > vDx * 1.2f) {
                        UiKit.hideKeyboard(this)
                    }
                }
                if (pullEligible && !pullDragging) {
                    val dy = ev.rawY - pullStartY
                    val dx = ev.rawX - pullStartX
                    // Если палец пошёл вверх (обычный скролл вниз), вбок или scrollView уже не наверху —
                    // немедленно отключаем pull-to-refresh на всё текущее касание
                    if (ev.pointerCount > 1 || scrollView.canScrollVertically(-1) ||
                        dy < -dp(6) || (kotlin.math.abs(dx) > dp(14) && kotlin.math.abs(dx) > kotlin.math.abs(dy))
                    ) {
                        pullEligible = false
                    } else if (dy > dp(22) && dy > kotlin.math.abs(dx) * 1.6f) {
                        pullDragging = true
                        swipeEligible = false
                        pullTxt.text = "Потяните для обновления"
                        pullTxt.setTextColor(pal.muted)
                        pullIc.setColorFilter(pal.muted)
                        // Отменяем нажатие на карточках под пальцем, чтобы не сработал клик
                        val cancelEv = MotionEvent.obtain(ev).apply { action = MotionEvent.ACTION_CANCEL }
                        super.dispatchTouchEvent(cancelEv)
                        cancelEv.recycle()
                    }
                }
                if (pullDragging) {
                    val dy = ev.rawY - pullStartY
                    val pullPx = ((dy - dp(18)) * 0.45f).coerceIn(0f, maxPullPx)
                    val h = pullPx.toInt()
                    pullIndicator.layoutParams = pullIndicator.layoutParams.apply { height = h }
                    pullIndicator.alpha = (pullPx / thresholdPx).coerceIn(0f, 1f)
                    pullIc.rotation = pullPx * 3.2f
                    val nowReady = pullPx >= thresholdPx
                    if (nowReady != pullReady) {
                        pullReady = nowReady
                        if (nowReady) haptic(pullIndicator)
                        pullTxt.text = if (nowReady) "Отпустите, чтобы обновить" else "Потяните для обновления"
                        pullTxt.setTextColor(if (nowReady) pal.accent else pal.muted)
                        pullIc.setColorFilter(if (nowReady) pal.accent else pal.muted)
                    }
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                pullEligible = false
                if (pullDragging) {
                    val shouldRefresh = pullReady && ev.actionMasked == MotionEvent.ACTION_UP
                    if (shouldRefresh) {
                        holdPullRefreshing()
                        refreshNow(fromPull = true)
                    } else {
                        collapsePullIndicator()
                    }
                    swipeEligible = false
                    return true
                }
                if (ev.actionMasked == MotionEvent.ACTION_UP && mainSection == 0 && activeTab == 0 && swipeEligible) {
                    val dx = ev.rawX - swipeStartX
                    val dy = ev.rawY - swipeStartY
                    if (kotlin.math.abs(dx) > dp(66) &&
                        kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.65f &&
                        kotlin.math.abs(dy) < dp(75)
                    ) {
                        val target = if (dx < 0) currentNavNext else currentNavPrev
                        if (target != null) {
                            haptic(scrollView)
                            switchScheduleDay(target, if (dx < 0) 1 else -1)
                            swipeEligible = false
                            return true
                        }
                    }
                }
                swipeEligible = false
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun collapsePullIndicator() {
        pullDragging = false
        pullReady = false
        pullRefreshing = false
        pullSpinAnim?.cancel()
        pullSpinAnim = null
        val curH = pullIndicator.layoutParams.height
        if (curH <= 0) {
            pullIc.rotation = 0f
            return
        }
        val thresholdPx = dp(62).toFloat()
        ValueAnimator.ofInt(curH, 0).apply {
            duration = 200
            interpolator = DecelerateInterpolator()
            addUpdateListener { a ->
                val h = a.animatedValue as Int
                pullIndicator.layoutParams = pullIndicator.layoutParams.apply { height = h }
                pullIndicator.alpha = (h / thresholdPx).coerceIn(0f, 1f)
            }
            start()
        }
        pullIc.animate().rotation(0f).setDuration(200).start()
    }

    private fun holdPullRefreshing() {
        pullDragging = false
        pullReady = false
        pullRefreshing = true
        val holdH = dp(44)
        val curH = pullIndicator.layoutParams.height.coerceAtLeast(holdH)
        pullTxt.text = "Обновление…"
        pullTxt.setTextColor(pal.accent)
        pullIc.setColorFilter(pal.accent)
        pullIndicator.alpha = 1f
        if (curH != holdH) {
            ValueAnimator.ofInt(curH, holdH).apply {
                duration = 160
                interpolator = DecelerateInterpolator()
                addUpdateListener { a ->
                    pullIndicator.layoutParams = pullIndicator.layoutParams.apply {
                        height = a.animatedValue as Int
                    }
                }
                start()
            }
        } else {
            pullIndicator.layoutParams = pullIndicator.layoutParams.apply { height = holdH }
        }
        pullSpinAnim?.cancel()
        val startRot = pullIc.rotation % 360f
        pullSpinAnim = ObjectAnimator.ofFloat(pullIc, View.ROTATION, startRot, startRot + 360f).apply {
            duration = 800
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            start()
        }
    }

    private fun applyCustomAppBackground() {
        appContainer.setBackgroundColor(pal.bg)
        val live = Repo.liveBg(this)
        if (live.isNotBlank()) {
            appBgImage.setImageDrawable(null)
            appBgImage.visibility = View.GONE
            liveBgView.configure(live, pal.accentRaw, pal.accent2, pal.light)
            liveBgView.setRunning(true)
            rootView.setBackgroundColor(Color.TRANSPARENT)
            return
        }
        liveBgView.configure("", pal.accentRaw, pal.accent2, pal.light)
        if (CustomBg.hasActiveAppBackdrop(this)) {
            val dm = resources.displayMetrics
            val bmp = CustomBg.renderAppBackground(this, dm.widthPixels, dm.heightPixels, pal.light)
            if (bmp != null) {
                appBgImage.setImageBitmap(bmp)
                appBgImage.visibility = View.VISIBLE
                rootView.setBackgroundColor(Color.TRANSPARENT)
                return
            }
        }
        appBgImage.setImageDrawable(null)
        appBgImage.visibility = View.GONE
        rootView.setBackgroundColor(pal.bg)
    }

    private fun ensureNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 && !Notifier.hasPermission(this)) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 301)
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

    @Suppress("DEPRECATION")
    private fun applyChromeTheme() {
        pal = Theme.current(this)
        val snowBar = if (pal.light && Repo.liveBg(this).isBlank() && Repo.bgPreset(this).isBlank() && !(CustomBg.hasPhoto(this) && Repo.bgApplyApp(this))) {
            Color.parseColor("#EFF6FF")
        } else if (pal.light && pal.isGlass) {
            Color.parseColor("#EEF6FF")
        } else null
        val barColor = LiveBgView.chromeBarColor(Repo.liveBg(this), pal.light) ?: snowBar ?: pal.bg
        window.statusBarColor = barColor
        window.navigationBarColor = barColor
        val decor = window.decorView
        var flags = decor.systemUiVisibility
        flags = if (pal.light) {
            flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        } else {
            flags and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv() and View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR.inv()
        }
        decor.systemUiVisibility = flags

        applyCustomAppBackground()
        topTitle.setTextColor(pal.text)
        topSubtitle.setTextColor(pal.muted)
        btnGroup.background = pal.box(pal.surfaceSoft, pal.border, 9f, density)
        groupLabel.setTextColor(pal.text)
        groupLabel.typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        icGroupChev.setColorFilter(pal.muted)

        btnStats.background = pal.ripple(pal.box(pal.surfaceSoft, pal.border, 10f, density))
        icStats.setColorFilter(pal.text2)
        btnSearch.background = pal.ripple(pal.box(pal.surfaceSoft, pal.border, 10f, density))
        icSearch.setColorFilter(pal.text2)
        btnSgoLogout.background = pal.ripple(pal.box(pal.surfaceSoft, pal.border, 10f, density))
        icSgoLogout.setColorFilter(pal.text2)
        btnEduLogout.background = pal.ripple(pal.box(pal.surfaceSoft, pal.border, 10f, density))
        icEduLogout.setColorFilter(pal.text2)
        btnAiClear.background = pal.ripple(pal.box(pal.surfaceSoft, pal.border, 10f, density))
        icAiClear.setColorFilter(pal.text2)

        val isNothing = pal.isMySchool
        segBar.background = if (isNothing) pal.outlinePill(22f, density) else pal.box(pal.surfaceRaised, pal.borderSoft, 12f, density)
        sgoSegBar.background = if (isNothing) pal.outlinePill(22f, density) else pal.box(pal.surfaceRaised, pal.borderSoft, 12f, density)
        eduSegBar.background = if (isNothing) pal.outlinePill(22f, density) else pal.box(pal.surfaceRaised, pal.borderSoft, 12f, density)
        bottomDockDivider.setBackgroundColor(pal.divider)
        bottomDock.background = if (isWideLayout) null else pal.dockDrawable(density)
        navRailWrap.setBackgroundColor(if (pal.isMySchool) pal.bg else pal.dockBg)
        navRailDivider.setBackgroundColor(pal.divider)
        navRailBrand.setTextColor(pal.accent)
        navRailBrand.background = pal.box(pal.accentAlpha(if (pal.light) 0x14 else 0x1C), pal.borderSoft, 14f, density)
        updateBottomDock(animate = false)
        updateTabBar(animate = false)
        refreshAiPinnedBar()
        refreshAiComposerBar()
    }

    private fun refreshAiPinnedBar() {
        if (!::aiPinnedBar.isInitialized || !::aiUi.isInitialized) return
        if (mainSection == 2) {
            aiPinnedBar.visibility = View.VISIBLE
            aiPinnedBar.removeAllViews()
            aiPinnedBar.addView(aiUi.buildPinnedModelBar(mainPane), FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        } else {
            aiPinnedBar.visibility = View.GONE
            if (aiPinnedBar.childCount > 0) aiPinnedBar.removeAllViews()
        }
    }

    private fun refreshAiComposerBar() {
        if (!::aiComposerBar.isInitialized || !::aiUi.isInitialized) return
        if (mainSection == 2) {
            aiComposerBar.visibility = View.VISIBLE
            aiComposerBar.removeAllViews()
            aiComposerBar.addView(aiUi.buildComposerBar(), FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        } else {
            aiComposerBar.visibility = View.GONE
            if (aiComposerBar.childCount > 0) aiComposerBar.removeAllViews()
        }
    }

    private fun springPop(v: View) {
        v.animate().cancel()
        v.scaleX = 0.88f
        v.scaleY = 0.88f
        v.animate().scaleX(1f).scaleY(1f).setDuration(270).setInterpolator(springBounce).start()
    }

    private fun animateSpringCascade(root: View, slideDir: Int = 0) {
        val decel = DecelerateInterpolator(1.8f)
        val vg = root as? ViewGroup
        if (vg == null || vg.childCount == 0) {
            root.animate().cancel()
            root.alpha = 0f
            root.translationX = if (slideDir != 0) dp(20 * slideDir).toFloat() else 0f
            root.translationY = if (slideDir == 0) dp(10).toFloat() else 0f
            root.animate()
                .alpha(1f).translationX(0f).translationY(0f)
                .setDuration(240L).setInterpolator(decel).start()
            return
        }
        val count = vg.childCount
        for (i in 0 until count) {
            val child = vg.getChildAt(i) ?: continue
            if (child.visibility != View.VISIBLE) continue
            child.animate().cancel()
            child.alpha = 0f
            child.translationX = if (slideDir != 0) dp(18 * slideDir).toFloat() else 0f
            child.translationY = if (slideDir == 0) dp(12).toFloat() else dp(4).toFloat()
            child.scaleX = 0.985f
            child.scaleY = 0.985f
            child.animate()
                .alpha(1f)
                .translationX(0f)
                .translationY(0f)
                .scaleX(1f)
                .scaleY(1f)
                .setStartDelay((i.coerceAtMost(7)) * 22L)
                .setDuration(240L)
                .setInterpolator(decel)
                .start()
        }
    }

    private fun updateBottomDock(animate: Boolean = true) {
        val isNothing = pal.isMySchool
        val pillCol = pal.accentAlpha(if (pal.light) 0x16 else 0x1E)
        val onSched = mainSection == 0
        val onSgo = mainSection == 1
        val onAi = mainSection == 2
        val onEdu = mainSection == 3
        val onSet = mainSection == 4
        val activeFg = if (isNothing) pal.onAccent else pal.accent
        val activeBg = { if (isNothing) pal.primaryBtnBg(20f, density) else pal.box(pillCol, 0, 12f, density) }

        navSchedule.background = if (onSched) activeBg() else null
        navScheduleIc.setColorFilter(if (onSched) activeFg else pal.muted)
        navScheduleTxt.setTextColor(if (onSched) activeFg else pal.muted)

        navSgo.background = if (onSgo) activeBg() else null
        navSgoIc.setColorFilter(if (onSgo) activeFg else pal.muted)
        navSgoTxt.setTextColor(if (onSgo) activeFg else pal.muted)

        navEdu.background = if (onEdu) activeBg() else null
        navEduIc.setColorFilter(if (onEdu) activeFg else pal.muted)
        navEduTxt.setTextColor(if (onEdu) activeFg else pal.muted)

        navAi.background = if (onAi) activeBg() else null
        navAiIc.setColorFilter(if (onAi) activeFg else pal.muted)
        navAiTxt.setTextColor(if (onAi) activeFg else pal.muted)

        navSettings.background = if (onSet) activeBg() else null
        navSettingsIc.setColorFilter(if (onSet) activeFg else pal.muted)
        navSettingsTxt.setTextColor(if (onSet) activeFg else pal.muted)
        navSettingsBadge.visibility = if (::supportUi.isInitialized && supportUi.hasUnread && !onSet) View.VISIBLE else View.GONE

        if (animate) {
            val activeNav = when (mainSection) { 1 -> navSgo; 2 -> navAi; 3 -> navEdu; 4 -> navSettings; else -> navSchedule }
            springPop(activeNav)
        }
    }

    private fun scrollAiToBottom(smooth: Boolean = false) {
        if (mainSection != 2 || aiUi.messages.isEmpty()) return
        val jump = Runnable {
            if (mainSection != 2) return@Runnable
            val child = scrollView.getChildAt(0) ?: return@Runnable
            val targetY = (child.bottom - scrollView.height + scrollView.paddingBottom).coerceAtLeast(0)
            if (smooth) scrollView.smoothScrollTo(0, targetY) else scrollView.scrollTo(0, targetY)
        }
        val vto = scrollView.viewTreeObserver
        if (vto.isAlive) {
            vto.addOnGlobalLayoutListener(object : android.view.ViewTreeObserver.OnGlobalLayoutListener {
                override fun onGlobalLayout() {
                    val cur = scrollView.viewTreeObserver
                    if (cur.isAlive) cur.removeOnGlobalLayoutListener(this)
                    jump.run()
                }
            })
        }
        scrollView.post(jump)
        scrollView.postDelayed(jump, 120L)
    }

    private fun switchMainSection(target: Int) {
        if (mainSection == target) {
            if (target == 2 && aiUi.messages.isNotEmpty()) scrollAiToBottom(smooth = true)
            return
        }
        if (AppLock.needsSectionUnlock(this, target)) {
            AppLock.ensureUnlocked(
                act = this,
                pal = pal,
                haptic = { v -> haptic(v) },
                allowCancel = AppLock.scope(this) == "private",
                subtitle = if (target == 1) "Доступ к Сетевому городу" else if (target == 3) "Доступ к Эл. ЮУрГУ" else "Подтвердите вход"
            ) {
                switchMainSection(target)
            }
            return
        }
        haptic(bottomDock)
        if (mainSection == 2 && ::aiUi.isInitialized) {
            aiUi.closeOverlays()
        }
        if (mainSection == 4 && ::supportUi.isInitialized) {
            supportUi.onSectionClosed()
        }
        val order = { s: Int -> when (s) { 0 -> 0; 1 -> 1; 3 -> 2; 2 -> 3; 4 -> 4; else -> 0 } }
        val dir = if (order(target) > order(mainSection)) 1 else -1
        mainSection = target
        updateBottomDock()
        updateTabBar()
        updateSectionChrome()
        updateHeader()
        val returnToAiChat = (target == 2 && aiUi.messages.isNotEmpty())
        renderCurrentTab(animate = !returnToAiChat, slideDir = dir, autoScrollAi = returnToAiChat)
        if (mainSection == 4 && ::supportUi.isInitialized) {
            supportUi.onSectionOpened()
        }
        if (returnToAiChat) {
            scrollAiToBottom(smooth = false)
        } else {
            scrollView.smoothScrollTo(0, 0)
        }
        // Тихое автообновление оценок при первом входе в Сетевой город за сессию (без бесконечного цикла по весам!)
        val needsSync = !sgoAutoRefreshed ||
            (sgoSnapshot != null && sgoSnapshot!!.syncVersion < SgoSnapshot.CURRENT_SYNC_VERSION)
        if (mainSection == 1 && needsSync &&
            NetSchoolStore.isLoggedIn(this) && sgoSnapshot?.isDemo != true
        ) {
            refreshSgoNow(silent = sgoSnapshot != null)
        }
        if (mainSection == 3 && !eduAutoRefreshed &&
            EduSusuStore.isLoggedIn(this) && eduSnapshot?.isDemo != true
        ) {
            refreshEduNow(silent = true)
        }
    }

    private fun updateSectionChrome() {
        val inSched = mainSection == 0
        val inSgo = mainSection == 1
        val inAi = mainSection == 2
        val inEdu = mainSection == 3
        val hasSgo = sgoSnapshot != null
        val hasEdu = eduSnapshot != null
        topTitle.text = when (mainSection) {
            1 -> "Сетевой город"
            2 -> "ИИ-помощник"
            3 -> "Электронный ЮУрГУ"
            4 -> "Настройки"
            else -> "Расписание"
        }
        btnGroup.visibility = if (inSched) View.VISIBLE else View.GONE
        btnStats.visibility = if (inSched) View.VISIBLE else View.GONE
        btnSearch.visibility = if (inSched) View.VISIBLE else View.GONE
        btnSgoLogout.visibility = if (inSgo && hasSgo) View.VISIBLE else View.GONE
        btnEduLogout.visibility = if (inEdu && hasEdu) View.VISIBLE else View.GONE
        btnAiClear.visibility = if (inAi && aiUi.messages.isNotEmpty()) View.VISIBLE else View.GONE
        segBar.visibility = if (inSched) View.VISIBLE else View.GONE
        sgoSegBar.visibility = if (inSgo && hasSgo) View.VISIBLE else View.GONE
        eduSegBar.visibility = if (inEdu && hasEdu) View.VISIBLE else View.GONE
        applyContentInsets()
        refreshAiPinnedBar()
        refreshAiComposerBar()
    }

    // =========================================================================
    // АДАПТИВНАЯ РАСКЛАДКА ПО ШИРИНЕ ОКНА (LayoutBuilder / MediaQuery.sizeOf)
    // =========================================================================

    /** Вызывается при любом изменении ширины окна: split-screen, раскладушка, поворот, freeform. */
    private fun onWindowWidthChanged() {
        if (isFinishing) return
        val widthDp = UiKit.windowWidthDp(this, appContainer)
        if (widthDp == lastWindowWidthDp) return
        applyAdaptiveLayout(widthDp, rerender = true)
    }

    private fun applyAdaptiveLayout(widthDp: Int, rerender: Boolean) {
        lastWindowWidthDp = widthDp
        val wide = widthDp >= UiKit.WIDE_BREAKPOINT_DP
        val railChanged = !adaptiveApplied || wide != isWideLayout
        if (railChanged) setRailMode(wide)
        adaptiveApplied = true
        applyContentInsets()
        val cw = UiKit.contentWidthDp(this)
        val cols = (cw / 290).coerceIn(1, 2)
        val settingsTwoCol = cw >= 680
        val formCentered = cw > UiKit.MAX_FORM_WIDTH_DP + 24
        val reportWidthChanged = (mainSection == 1 && sgoTab == 2 && kotlin.math.abs(cw - lastReportWidthDp) >= 24)
        val layoutTierChanged = cols != lastGridColumns ||
            settingsTwoCol != lastSettingsTwoCol ||
            formCentered != lastFormCentered ||
            reportWidthChanged
        lastGridColumns = cols
        lastSettingsTwoCol = settingsTwoCol
        lastFormCentered = formCentered
        if (lastReportWidthDp == 0 || reportWidthChanged) lastReportWidthDp = cw
        if (rerender && (railChanged || layoutTierChanged)) {
            if (railChanged) applyChromeTheme()
            if (mainSection != 2) renderCurrentTab(animate = false)
        }
    }

    /** Нижний док и Navigation Rail — один и тот же набор кнопок, который перестраивается по ширине окна. */
    private fun setRailMode(wide: Boolean) {
        isWideLayout = wide
        val dock = bottomDock as? LinearLayout ?: return
        (dock.parent as? ViewGroup)?.removeView(dock)
        if (wide) {
            dock.orientation = LinearLayout.VERTICAL
            dock.gravity = Gravity.CENTER_HORIZONTAL
            dock.setPadding(dp(8), 0, dp(8), 0)
            dock.background = null
            for (i in 0 until dock.childCount) {
                dock.getChildAt(i).layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(60)
                ).apply { bottomMargin = dp(6) }
            }
            navRailInner.addView(dock, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
            navRailWrap.visibility = View.VISIBLE
            navRailDivider.visibility = View.VISIBLE
            bottomDockWrap.visibility = View.GONE
        } else {
            dock.orientation = LinearLayout.HORIZONTAL
            dock.gravity = Gravity.NO_GRAVITY
            dock.setPadding(dp(3), dp(6), dp(3), dp(6))
            for (i in 0 until dock.childCount) {
                dock.getChildAt(i).layoutParams = LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1f
                )
            }
            bottomDockWrap.addView(dock, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(58)
            ))
            navRailWrap.visibility = View.GONE
            navRailDivider.visibility = View.GONE
            bottomDockWrap.visibility = View.VISIBLE
        }
    }

    /** Центрирует контент с ограничением maxWidth (Center + ConstrainedBox) и сообщает ширину контента виджетам. */
    private fun applyContentInsets() {
        if (!adaptiveApplied || lastWindowWidthDp <= 0) return
        val railDp = if (isWideLayout) 85 else 0
        val paneDp = (lastWindowWidthDp - railDp).coerceAtLeast(280)
        val maxDp = if (mainSection == 2) UiKit.MAX_CHAT_WIDTH_DP else UiKit.MAX_CONTENT_WIDTH_DP
        val sideDp = ((paneDp - maxDp) / 2).coerceAtLeast(AppSpacing.LG)
        val side = dp(sideDp)
        UiKit.contentWidthDpOverride = (paneDp - sideDp * 2).coerceAtLeast(240)
        if (contentHost.paddingLeft != side || contentHost.paddingRight != side) {
            contentHost.setPadding(side, contentHost.paddingTop, side, contentHost.paddingBottom)
        }
        aiPinnedBar.setPadding(side, aiPinnedBar.paddingTop, side, aiPinnedBar.paddingBottom)
        aiComposerBar.setPadding(side, aiComposerBar.paddingTop, side, aiComposerBar.paddingBottom)
        topHeader.setPadding(side, topHeader.paddingTop, side, topHeader.paddingBottom)
        listOf(segBar, sgoSegBar, eduSegBar).forEach { bar ->
            val lp = bar.layoutParams as? ViewGroup.MarginLayoutParams ?: return@forEach
            if (lp.leftMargin != side || lp.rightMargin != side) {
                lp.leftMargin = side
                lp.rightMargin = side
                bar.layoutParams = lp
            }
        }
    }

    private fun updateTabBar(animate: Boolean = true) {
        val isNothing = pal.isMySchool
        tabViews.forEachIndexed { idx, (box, ic, txt) ->
            val on = idx == activeTab
            box.background = if (on) pal.tabActiveDrawable(if (isNothing) 18f else 9f, density) else null
            val col = if (on) (if (isNothing) pal.onAccent else pal.text) else pal.muted
            val icCol = if (on) (if (isNothing) pal.onAccent else pal.accent) else pal.muted
            ic.setColorFilter(icCol)
            txt.setTextColor(col)
            if (on && animate && mainSection == 0) springPop(box)
        }
        sgoTabViews.forEachIndexed { idx, (box, ic, txt) ->
            val on = idx == sgoTab
            box.background = if (on) pal.tabActiveDrawable(if (isNothing) 18f else 9f, density) else null
            val col = if (on) (if (isNothing) pal.onAccent else pal.text) else pal.muted
            val icCol = if (on) (if (isNothing) pal.onAccent else pal.accent) else pal.muted
            ic.setColorFilter(icCol)
            txt.setTextColor(col)
            if (on && animate && mainSection == 1) springPop(box)
        }
        eduTabViews.forEachIndexed { idx, (box, ic, txt) ->
            val on = idx == eduTab
            box.background = if (on) pal.tabActiveDrawable(if (isNothing) 18f else 9f, density) else null
            val col = if (on) (if (isNothing) pal.onAccent else pal.text) else pal.muted
            val icCol = if (on) (if (isNothing) pal.onAccent else pal.accent) else pal.muted
            ic.setColorFilter(icCol)
            txt.setTextColor(col)
            if (on && animate && mainSection == 3) springPop(box)
        }
    }

    private fun updateHeader() {
        if (mainSection == 4) {
            topSubtitle.text = "Оформление · поддержка · v${Updater.currentVersionName(this)}"
            return
        }
        if (mainSection == 3) {
            val snap = eduSnapshot
            topSubtitle.text = if (snap == null) {
                "ЮУрГУ · edu.susu.ru · прямой вход (Moodle API)"
            } else if (snap.isDemo) {
                "Демо-режим · ${snap.courses.size} курсов"
            } else {
                val t = if (snap.updatedAt > 0L) SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(Date(snap.updatedAt)) else ""
                listOf(snap.fullName, "${snap.courses.size} курс.", t).filter { it.isNotBlank() }.joinToString(" · ")
            }
            return
        }
        if (mainSection == 2) {
            topSubtitle.text = "${aiUi.activeModelLabel()} · гр. ${Repo.group(this)}"
            return
        }
        if (mainSection == 1) {
            val snap = sgoSnapshot
            topSubtitle.text = if (snap == null) {
                "ЮУрГУ · poo.susu.ru · электронный дневник"
            } else if (snap.isDemo) {
                "Демо-режим · ${snap.schoolName}"
            } else {
                val t = if (snap.updatedAt > 0L) SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(Date(snap.updatedAt)) else ""
                listOf(snap.studentName, snap.className, t).filter { it.isNotBlank() }.joinToString(" · ")
            }
            return
        }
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

    private var sgoUiGen: Long = 0L

    private fun startSgoSlowHydrationBg(baseSnap: SgoSnapshot, schoolId: Int) {
        val uiGen = sgoUiGen
        Thread {
            val upgraded = try { NetSchoolApi.hydrateSlowReports(this, baseSnap, schoolId) } catch (_: Exception) { null }
            if (upgraded != null) {
                runOnUiThread {
                    if (isFinishing || isDestroyed || sgoUiGen != uiGen) return@runOnUiThread
                    if (sgoSnapshot === baseSnap) {
                        sgoSnapshot = upgraded
                        updateHeader()
                        if (mainSection == 1) renderCurrentTab(animate = false, keepScroll = true)
                    }
                }
            }
        }.start()
    }

    private fun performSgoLogin(username: String, password: String, schoolId: Int, remember: Boolean) {
        if (sgoBusy) return
        val uiGen = ++sgoUiGen
        sgoBusy = true
        sgoLoginError = null
        setLoading(true)
        renderCurrentTab(animate = false)
        Thread {
            try {
                val snap = NetSchoolApi.loginAndLoadAll(this, username, password, schoolId, remember)
                runOnUiThread {
                    sgoBusy = false
                    setLoading(false)
                    if (isFinishing || isDestroyed || sgoUiGen != uiGen) return@runOnUiThread
                    sgoSnapshot = snap
                    sgoExtraWeeks.clear()
                    sgoTab = 0
                    sgoReportsUi.reset()
                    sgoAutoRefreshed = true
                    updateSectionChrome()
                    updateTabBar()
                    updateHeader()
                    renderCurrentTab(animate = true)
                    Toast.makeText(this, "Вход выполнен", Toast.LENGTH_SHORT).show()
                    startSgoSlowHydrationBg(snap, schoolId)
                }
            } catch (e: Exception) {
                val msg = e.message?.takeIf { it.isNotBlank() } ?: "Не удалось подключиться к poo.susu.ru"
                runOnUiThread {
                    sgoBusy = false
                    setLoading(false)
                    if (isFinishing || isDestroyed || sgoUiGen != uiGen) return@runOnUiThread
                    sgoLoginError = msg
                    renderCurrentTab(animate = false)
                }
            }
        }.start()
    }

    private fun startSgoDemo() {
        sgoUiGen++
        sgoLoginError = null
        sgoSnapshot = NetSchoolApi.demoSnapshot()
        sgoExtraWeeks.clear()
        sgoTab = 0
        sgoReportsUi.reset()
        updateSectionChrome()
        updateTabBar()
        updateHeader()
        renderCurrentTab(animate = true)
    }

    private fun handleSgoExitOrLogout() {
        val snap = sgoSnapshot
        if (snap == null) return
        sgoUiGen++
        sgoReportsUi.reset()
        sgoUi.clearGroupBenchCache()
        if (snap.isDemo) {
            sgoSnapshot = NetSchoolStore.loadSnapshot(this)
            sgoLoginError = null
            sgoTab = 0
            updateSectionChrome()
            updateTabBar(animate = false)
            updateHeader()
            renderCurrentTab(animate = true)
            return
        }
        NetSchoolApi.bumpSessionGen()
        NetSchoolStore.clearAll(this)
        Thread { NetSchoolApi.logout(this) }.start()
        sgoSnapshot = null
        sgoExtraWeeks.clear()
        sgoLoginError = null
        sgoTab = 0
        sgoAutoRefreshed = false
        updateSectionChrome()
        updateTabBar(animate = false)
        updateHeader()
        renderCurrentTab(animate = true)
        Toast.makeText(this, "Вы вышли из Сетевого города", Toast.LENGTH_SHORT).show()
    }

    private fun selectSgoDiaryWeek(weekStart: LocalDate) {
        sgoDiaryWeek = weekStart
        val snap = sgoSnapshot ?: return
        if (snap.isDemo || sgoExtraWeeks.containsKey(weekStart)) {
            sgoWeekLoading = false
            renderCurrentTab(animate = false)
            return
        }
        val startIso = weekStart.toString()
        val endIso = weekStart.plusDays(6).toString()
        val alreadyInSnap = snap.days.any { it.dateIso in startIso..endIso }
        if (alreadyInSnap) {
            sgoWeekLoading = false
            renderCurrentTab(animate = false)
            return
        }
        val uiGen = sgoUiGen
        sgoWeekLoading = true
        renderCurrentTab(animate = false)
        Thread {
            var loadErr: String? = null
            val fetched = try {
                NetSchoolApi.fetchWeek(this, weekStart)
            } catch (e: Exception) {
                loadErr = e.message?.takeIf { it.isNotBlank() } ?: "Не удалось загрузить неделю СГО"
                null
            }
            runOnUiThread {
                if (isFinishing || isDestroyed || sgoUiGen != uiGen) return@runOnUiThread
                if (sgoDiaryWeek == weekStart) sgoWeekLoading = false
                if (fetched != null) {
                    sgoExtraWeeks[weekStart] = fetched
                } else if (!loadErr.isNullOrBlank() && sgoDiaryWeek == weekStart) {
                    Toast.makeText(this, loadErr, Toast.LENGTH_SHORT).show()
                }
                if (mainSection == 1 && sgoTab == 1 && sgoDiaryWeek == weekStart) renderCurrentTab(animate = false)
            }
        }.start()
    }

    private fun refreshSgoNow(fromPull: Boolean = false, silent: Boolean = false) {
        if (sgoSnapshot?.isDemo == true) {
            if (fromPull) collapsePullIndicator()
            return
        }
        if (sgoBusy) {
            if (fromPull) collapsePullIndicator()
            return
        }
        val uiGen = sgoUiGen
        val startedAt = System.currentTimeMillis()
        sgoBusy = true
        if (sgoSnapshot == null && mainSection == 1) {
            renderCurrentTab(animate = false)
        } else if (!silent && !fromPull) {
            Toast.makeText(this, "Обновляем Сетевой город…", Toast.LENGTH_SHORT).show()
        }
        val schoolId = NetSchoolStore.loadCredentials(this)?.schoolId ?: 3
        Thread {
            var errMsg: String? = null
            val fresh = try {
                NetSchoolApi.refreshWithSaved(this)
            } catch (e: NetSchoolAuthException) {
                errMsg = e.message
                null
            } catch (e: Exception) {
                errMsg = e.message ?: "Не удалось обновить данные СГО"
                null
            }
            val delay = if (fromPull) (380L - (System.currentTimeMillis() - startedAt)).coerceAtLeast(0L) else 0L
            uiHandler.postDelayed({
                sgoBusy = false
                if (fromPull || pullRefreshing) collapsePullIndicator()
                if (isFinishing || isDestroyed || sgoUiGen != uiGen || !NetSchoolStore.isLoggedIn(this)) return@postDelayed
                sgoAutoRefreshed = true
                if (fresh != null) {
                    val wasNull = sgoSnapshot == null
                    sgoSnapshot = fresh
                    sgoExtraWeeks.clear()
                    sgoLoginError = null
                    updateSectionChrome()
                    if (wasNull) updateTabBar(animate = false)
                    updateHeader()
                    if (mainSection == 1) renderCurrentTab(animate = false)
                    if (!silent) Toast.makeText(this, "Данные СГО обновлены", Toast.LENGTH_SHORT).show()
                    startSgoSlowHydrationBg(fresh, schoolId)
                } else {
                    if (sgoSnapshot == null && !errMsg.isNullOrBlank()) {
                        sgoLoginError = errMsg
                        if (mainSection == 1) renderCurrentTab(animate = false)
                    } else if (!silent && !errMsg.isNullOrBlank()) {
                        Toast.makeText(this, errMsg, Toast.LENGTH_SHORT).show()
                    }
                }
            }, delay)
        }.start()
    }

    private fun performEduLogin(username: String, password: String, remember: Boolean) {
        if (eduBusy) return
        eduBusy = true
        eduLoginError = null
        setLoading(true)
        renderCurrentTab(animate = false)
        Thread {
            try {
                val snap = EduSusuApi.loginAndLoadAll(this, username, password, remember)
                runOnUiThread {
                    eduBusy = false
                    setLoading(false)
                    eduSnapshot = snap
                    eduTab = 0
                    eduSelectedCourseId = null
                    eduCourseError = null
                    eduAutoRefreshed = true
                    updateSectionChrome()
                    updateTabBar()
                    updateHeader()
                    renderCurrentTab(animate = true)
                    Toast.makeText(this, "Вход в Эл. ЮУрГУ выполнен", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                val msg = e.message?.takeIf { it.isNotBlank() } ?: "Не удалось подключиться к edu.susu.ru"
                runOnUiThread {
                    eduBusy = false
                    setLoading(false)
                    eduLoginError = msg
                    renderCurrentTab(animate = false)
                }
            }
        }.start()
    }

    private fun startEduDemo() {
        eduLoginError = null
        eduSnapshot = EduSusuApi.demoSnapshot()
        eduTab = 0
        eduSelectedCourseId = null
        eduCourseError = null
        updateSectionChrome()
        updateTabBar()
        updateHeader()
        renderCurrentTab(animate = true)
    }

    private fun handleEduExitOrLogout() {
        val snap = eduSnapshot ?: return
        eduSelectedCourseId = null
        eduCourseError = null
        if (snap.isDemo) {
            eduSnapshot = EduSusuStore.loadSnapshot(this)
            eduLoginError = null
            eduTab = 0
            updateSectionChrome()
            updateTabBar(animate = false)
            updateHeader()
            renderCurrentTab(animate = true)
            return
        }
        EduSusuApi.logout(this)
        eduSnapshot = null
        eduLoginError = null
        eduTab = 0
        eduAutoRefreshed = false
        updateSectionChrome()
        updateTabBar(animate = false)
        updateHeader()
        renderCurrentTab(animate = true)
        Toast.makeText(this, "Вы вышли из Электронного ЮУрГУ", Toast.LENGTH_SHORT).show()
    }

    private fun refreshEduNow(fromPull: Boolean = false, silent: Boolean = false) {
        if (eduBusy) {
            if (fromPull) collapsePullIndicator()
            return
        }
        val startedAt = System.currentTimeMillis()
        eduBusy = true
        Thread {
            var errMsg: String? = null
            val fresh = try {
                EduSusuApi.refreshWithSaved(this)
            } catch (e: EduAuthException) {
                errMsg = e.message
                null
            } catch (e: Exception) {
                errMsg = e.message ?: "Не удалось обновить данные Эл. ЮУрГУ"
                null
            }
            val delay = if (fromPull) (380L - (System.currentTimeMillis() - startedAt)).coerceAtLeast(0L) else 0L
            uiHandler.postDelayed({
                eduBusy = false
                if (fromPull || pullRefreshing) collapsePullIndicator()
                if (fresh != null) {
                    val prevDetails = eduSnapshot?.courseDetails ?: emptyMap()
                    eduSnapshot = if (prevDetails.isNotEmpty()) fresh.copy(courseDetails = prevDetails) else fresh
                    eduLoginError = null
                    eduAutoRefreshed = true
                    updateSectionChrome()
                    updateHeader()
                    if (mainSection == 3) renderCurrentTab(animate = false)
                } else if (!silent && !errMsg.isNullOrBlank()) {
                    Toast.makeText(this, errMsg, Toast.LENGTH_SHORT).show()
                }
            }, delay)
        }.start()
    }

    private fun openEduCourse(courseId: Int, initialSubTab: Int) {
        val snap = eduSnapshot ?: return
        eduTab = 0
        eduSelectedCourseId = courseId
        eduCourseSubTab = initialSubTab
        eduCourseError = null
        updateTabBar(animate = false)
        val cached = snap.courseDetails[courseId]
        if (snap.isDemo || cached != null) {
            eduCourseLoading = false
            renderCurrentTab(animate = true)
            scrollView.post { scrollView.scrollTo(0, 0) }
            return
        }
        eduCourseLoading = true
        renderCurrentTab(animate = true)
        scrollView.post { scrollView.scrollTo(0, 0) }
        Thread {
            try {
                val detail = EduSusuApi.fetchCourseDetail(this, courseId, snap.userId)
                runOnUiThread {
                    val cur = eduSnapshot
                    if (cur != null && !cur.isDemo) {
                        eduSnapshot = EduSusuStore.withCourseDetail(this, cur, detail)
                    }
                    eduCourseLoading = false
                    eduCourseError = null
                    if (mainSection == 3 && eduSelectedCourseId == courseId) {
                        renderCurrentTab(animate = false)
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    eduCourseLoading = false
                    eduCourseError = e.message ?: "Не удалось загрузить материалы курса"
                    if (mainSection == 3 && eduSelectedCourseId == courseId) {
                        renderCurrentTab(animate = false)
                    }
                }
            }
        }.start()
    }

    private fun setLoading(loading: Boolean) {
        isFetching = loading
    }

    private fun refreshScheduleSilent() {
        if (isFetching) return
        setLoading(true)
        Thread {
            val ok = try { Repo.fetch(this, notifyIfChanged = true) } catch (_: Exception) { false }
            runOnUiThread {
                setLoading(false)
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (ok) {
                    warnBanner = null
                    updateHeader()
                    if (mainSection == 0) renderCurrentTab(animate = false)
                    ScheduleWidget.draw(this)
                    Notifier.scheduleNextReminder(this)
                }
            }
        }.start()
    }

    private fun refreshNow(fromPull: Boolean = false) {
        if (mainSection == 1) {
            if (sgoSnapshot != null && sgoSnapshot?.isDemo != true) {
                refreshSgoNow(fromPull = fromPull, silent = false)
            } else if (fromPull) {
                collapsePullIndicator()
            }
            return
        }
        if (mainSection == 3) {
            if (eduSnapshot != null && eduSnapshot?.isDemo != true) {
                refreshEduNow(fromPull = fromPull, silent = false)
            } else if (fromPull) {
                collapsePullIndicator()
            }
            return
        }
        if (isFetching) {
            if (fromPull) collapsePullIndicator()
            return
        }
        val startedAt = System.currentTimeMillis()
        setLoading(true)
        Thread {
            val ok = try { Repo.fetch(this, notifyIfChanged = true) } catch (_: Exception) { false }
            val delay = if (fromPull) (380L - (System.currentTimeMillis() - startedAt)).coerceAtLeast(0L) else 0L
            uiHandler.postDelayed({
                setLoading(false)
                if (fromPull || pullRefreshing) collapsePullIndicator()
                warnBanner = if (ok) null else "Не удалось обновить · показаны сохранённые данные"
                updateHeader()
                renderCurrentTab(animate = false)
                ScheduleWidget.draw(this)
                if (ok) Notifier.scheduleNextReminder(this)
                maybeShowFirstLaunchGroupPicker()
            }, delay)
        }.start()
    }

    // =========================================================================
    // АВТООБНОВЛЕНИЕ ПРИЛОЖЕНИЯ
    // =========================================================================

    private fun checkForUpdates(silent: Boolean) {
        if (isCheckingUpdate) return
        isCheckingUpdate = true
        if (!silent) {
            updateStatusMsg = "Проверка обновлений…"
            if (mainSection == 4) renderCurrentTab(animate = false)
        }
        Thread {
            val res = try {
                Updater.checkLatest(this) to null
            } catch (e: Exception) {
                null to (e.message ?: "нет сети")
            }
            runOnUiThread {
                isCheckingUpdate = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                val (rel, err) = res
                val canRedrawUpdate = mainSection == 0 || (mainSection == 4 && (!::supportUi.isInitialized || !supportUi.isInputFocused()))
                if (rel != null && Updater.isNewer(this, rel)) {
                    availableUpdate = rel
                    updateStatusMsg = "Доступна новая версия v${rel.versionName}"
                    if (canRedrawUpdate) renderCurrentTab(animate = false, keepScroll = mainSection == 4)
                    val key = "${rel.versionCode}_${rel.versionName}"
                    if (!silent || shownUpdateDialogKey != key) {
                        shownUpdateDialogKey = key
                        showUpdateDialog(rel)
                    }
                } else if (err != null) {
                    if (!silent) {
                        updateStatusMsg = "Не удалось проверить обновления ($err)"
                        if (mainSection == 4) renderCurrentTab(animate = false, keepScroll = true)
                    }
                } else {
                    availableUpdate = null
                    if (!silent) {
                        updateStatusMsg = "Установлена последняя версия (v${Updater.currentVersionName(this)})"
                        if (mainSection == 4) renderCurrentTab(animate = false, keepScroll = true)
                    }
                }
            }
        }.start()
    }

    /** Всплывающее окно при входе: иконка скачивания, описание, слева «Позже», справа «Установить». */
    private fun showUpdateDialog(rel: ReleaseInfo) {
        if (updDialog?.isShowing == true) return
        val (dialog, card) = makeModalDialog(0.75f)
        updDialog = dialog
        dialog.setOnDismissListener { updDialog = null }

        val iconCircle = FrameLayout(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(pal.accentRaw, pal.accent2)
            ).apply { shape = GradientDrawable.OVAL }
            elevation = dp(6).toFloat()
            addView(iconView(R.drawable.ic_download, 26, pal.onAccent).apply {
                layoutParams = FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER)
            })
        }
        card.addView(iconCircle, LinearLayout.LayoutParams(dp(58), dp(58)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(4)
            bottomMargin = dp(12)
        })

        card.addView(TextView(this).apply {
            text = "Доступно обновление"
            textSize = 19f
            gravity = Gravity.CENTER
            setTextColor(pal.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }, lpMatchWrap(bottom = dp(6)))

        card.addView(TextView(this).apply {
            text = "v${rel.versionName}"
            textSize = 12.5f
            setTextColor(pal.accent)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            background = pal.pillBg(density)
            setPadding(dp(12), dp(4), dp(12), dp(4))
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(18)
        })

        val btns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }

        val laterBtn = TextView(this).apply {
            text = "Позже"
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(pal.muted)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            background = pal.ripple(pal.box(pal.surface, pal.border, 14f, density))
            setPadding(dp(12), dp(12), dp(12), dp(12))
            isClickable = true
            isFocusable = true
        }
        attachPressScale(laterBtn)
        laterBtn.setOnClickListener {
            haptic(it)
            dialog.dismiss()
        }

        val installBtn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = pal.ripple(pal.grad(14f, density))
            setPadding(dp(12), dp(12), dp(12), dp(12))
            isClickable = true
            isFocusable = true
        }
        installBtn.addView(iconView(R.drawable.ic_download, 16, pal.onAccent))
        installBtn.addView(TextView(this).apply {
            text = "Установить"
            textSize = 14f
            setTextColor(pal.onAccent)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(7), 0, 0, 0)
        })
        attachPressScale(installBtn)
        installBtn.setOnClickListener {
            haptic(it)
            dialog.dismiss()
            openUpdateDownload(rel)
        }

        btns.addView(laterBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            rightMargin = dp(8)
        })
        btns.addView(installBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.3f))
        card.addView(btns, lpMatchWrap())
        dialog.show()
    }

    private fun openUpdateDownload(rel: ReleaseInfo) {
        try {
            Updater.openDownload(this, rel.apkUrl)
            Toast.makeText(this, "Открываю загрузку v${rel.versionName}…", Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {
            Toast.makeText(this, "Не удалось открыть ссылку загрузки", Toast.LENGTH_SHORT).show()
        }
    }

    private fun buildUpdateBanner(rel: ReleaseInfo): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = pal.nowCardBg(density)
            setPadding(dp(12), dp(11), dp(12), dp(11))
            elevation = dp(4).toFloat()
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(iconView(R.drawable.ic_download, 18, pal.accent))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(TextView(this).apply {
            text = "Доступно обновление v${rel.versionName}"
            textSize = 13.5f
            setTextColor(pal.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        })
        row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            leftMargin = dp(10)
            rightMargin = dp(8)
        })
        val btn = TextView(this).apply {
            text = "Обновить"
            textSize = 12f
            setTextColor(pal.onAccent)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            background = pal.grad(12f, density, diag = true)
            setPadding(dp(12), dp(7), dp(12), dp(7))
            isClickable = true
            isFocusable = true
        }
        attachPressScale(btn)
        btn.setOnClickListener { openUpdateDownload(rel) }
        row.addView(btn)
        box.addView(row)
        return box
    }

    private fun renderCurrentTab(
        animate: Boolean,
        slideDir: Int = 0,
        autoScrollAi: Boolean = false,
        keepScroll: Boolean = false
    ) {
        val preserveScroll = keepScroll || (mainSection == 2 && !autoScrollAi && slideDir == 0)
        val savedScrollY = if (preserveScroll) scrollView.scrollY else 0
        updStatusTxt = null
        updateSectionChrome()
        val view = when (mainSection) {
            4 -> buildSettingsTab()
            3 -> {
                val snap = eduSnapshot
                if (snap == null) {
                    eduUi.buildLoginView(eduBusy, eduLoginError)
                } else {
                    when (eduTab) {
                        0 -> eduUi.buildCoursesTab(snap, eduSelectedCourseId, eduCourseSubTab, eduCourseLoading, eduCourseError)
                        1 -> eduUi.buildTasksTab(snap)
                        2 -> eduUi.buildGradesTab(snap)
                        else -> eduUi.buildFeedTab(snap)
                    }
                }
            }
            2 -> aiUi.buildView()
            1 -> {
                val snap = sgoSnapshot
                if (snap == null) {
                    sgoUi.buildLoginView(sgoBusy, sgoLoginError)
                } else {
                    when (sgoTab) {
                        0 -> sgoUi.buildGradesTab(snap)
                        1 -> sgoUi.buildDiaryTab(snap, sgoDiaryWeek, sgoExtraWeeks[sgoDiaryWeek], sgoWeekLoading)
                        2 -> sgoReportsUi.buildView(snap)
                        else -> sgoUi.buildFeedTab(snap)
                    }
                }
            }
            else -> when (activeTab) {
                0 -> buildScheduleTab()
                1 -> buildBellsTab()
                else -> buildWidgetTab()
            }
        }
        contentHost.removeAllViews()
        contentHost.addView(view)
        if (preserveScroll) {
            // Сразу же возвращаем прежнюю позицию: ScrollView мог обрезать scrollY при removeAllViews,
            // а при следующем layout — прокрутить к получившему фокус полю ввода внизу (requestChildFocus).
            val restore = Runnable {
                val child = scrollView.getChildAt(0)
                val maxY = if (child != null) (child.height - scrollView.height + scrollView.paddingTop + scrollView.paddingBottom).coerceAtLeast(0) else 0
                if (scrollView.scrollY != savedScrollY.coerceIn(0, maxY)) scrollView.scrollTo(0, savedScrollY.coerceIn(0, maxY))
            }
            scrollView.scrollTo(0, savedScrollY)
            val vto = scrollView.viewTreeObserver
            if (vto.isAlive) {
                vto.addOnGlobalLayoutListener(object : android.view.ViewTreeObserver.OnGlobalLayoutListener {
                    override fun onGlobalLayout() {
                        val cur = scrollView.viewTreeObserver
                        if (cur.isAlive) cur.removeOnGlobalLayoutListener(this)
                        restore.run()
                    }
                })
            }
            scrollView.post(restore)
        } else if (autoScrollAi && mainSection == 2 && aiUi.messages.isNotEmpty()) {
            scrollAiToBottom(smooth = false)
        }
        if (animate) {
            animateSpringCascade(view, slideDir)
        }
    }

    // =========================================================================
    // ДИАЛОГИ: ВЫБОР ГРУППЫ, ПОИСК ПРЕПОДАВАТЕЛЯ/КАБИНЕТА, ЗАМЕТКА К ПАРЕ
    // =========================================================================

    private fun makeModalDialog(maxHeightRatio: Float = 0.78f): Pair<Dialog, LinearLayout> {
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = pal.box(pal.modalSurface, pal.border, 24f, density)
            setPadding(dp(18), dp(18), dp(18), dp(16))
        }
        val dlgW = UiKit.dialogWidthPx(this, 0.92f)
        val maxH = (resources.displayMetrics.heightPixels * maxHeightRatio).toInt()
        dialog.setContentView(card)
        dialog.window?.setLayout(dlgW, ViewGroup.LayoutParams.WRAP_CONTENT)
        card.post {
            if (card.height > maxH) dialog.window?.setLayout(dlgW, maxH)
        }
        return dialog to card
    }

    private fun maybeShowFirstLaunchGroupPicker() {
        if (firstLaunchGroupPrompted || isFinishing || isDestroyed) return
        if (Repo.hasChosenGroup(this)) {
            firstLaunchGroupPrompted = true
            return
        }
        if (Repo.availableGroups(this).size > 1) {
            firstLaunchGroupPrompted = true
            showGroupPicker(isOnboarding = true)
        }
    }

    private fun showGroupPicker(isOnboarding: Boolean = false) {
        UiKit.hideKeyboard(this)
        val groups = Repo.availableGroups(this)
        val current = Repo.group(this)
        val (dialog, card) = makeModalDialog(0.75f)
        if (isOnboarding) {
            dialog.setOnCancelListener { Repo.markGroupPicked(this@MainActivity) }
        }

        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topRow.addView(TextView(this).apply {
            text = if (isOnboarding) "Добро пожаловать!" else "Выберите группу"
            textSize = 18f
            setTextColor(pal.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        card.addView(topRow, lpMatchWrap(bottom = dp(if (isOnboarding) 4 else 12)))

        if (isOnboarding) {
            card.addView(TextView(this).apply {
                text = "Выберите вашу учебную группу — расписание, звонки и виджет сразу настроятся под неё"
                textSize = 12.5f
                setTextColor(pal.muted)
            }, lpMatchWrap(bottom = dp(12)))
        }

        val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false }
        val listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        if (groups.size <= 1) {
            listBox.addView(TextView(this).apply {
                text = "Список групп загрузится после обновления расписания (нажмите ↻)."
                textSize = 13f
                setTextColor(pal.muted)
                setPadding(0, dp(4), 0, dp(10))
            }, lpMatchWrap())
        }

        val byCourse = groups.groupBy { g ->
            val first = g.firstOrNull()
            if (first != null && first.isDigit()) "$first курс" else "Другие"
        }

        val cols = 4
        for ((course, list) in byCourse) {
            listBox.addView(TextView(this).apply {
                text = course
                textSize = 12f
                setTextColor(pal.accent)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            }, lpMatchWrap(top = dp(6), bottom = dp(6)))

            var i = 0
            while (i < list.size) {
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                for (c in 0 until cols) {
                    val g = list.getOrNull(i + c)
                    val cell: View = if (g == null) View(this) else {
                        val active = g == current && !isOnboarding
                        TextView(this).apply {
                            text = g
                            textSize = 14f
                            gravity = Gravity.CENTER
                            includeFontPadding = false
                            typeface = Typeface.create("sans-serif-medium", if (active) Typeface.BOLD else Typeface.NORMAL)
                            setTextColor(if (active) pal.onAccent else pal.text)
                            background = if (active) pal.grad(14f, density, diag = true)
                            else pal.ripple(pal.box(pal.surfaceSoft, pal.borderSoft, 14f, density))
                            setPadding(dp(4), dp(11), dp(4), dp(11))
                            isClickable = true
                            isFocusable = true
                            attachPressScale(this)
                            setOnClickListener {
                                val changed = g != Repo.group(this@MainActivity)
                                Repo.setGroup(this@MainActivity, g)
                                if (changed) {
                                    selectedDate = null
                                    currentShownDate = null
                                    expandedLessonN = null
                                    updateHeader()
                                    renderCurrentTab(animate = true)
                                    ScheduleWidget.draw(this@MainActivity)
                                    Notifier.scheduleNextReminder(this@MainActivity)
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
        card.addView(scroll, lpMatchWrap())
        dialog.show()
    }

    /** Поиск преподавателя, кабинета или предмета по всем группам колледжа. */
    private fun showSearchDialog() {
        UiKit.hideKeyboard(this)
        val (dialog, card) = makeModalDialog(0.84f)

        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(iconView(R.drawable.ic_search, 18, pal.accent))
        head.addView(TextView(this).apply {
            text = "Где преподаватель?"
            textSize = 18f
            setTextColor(pal.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(8), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        card.addView(head, lpMatchWrap(bottom = dp(10)))

        val input = EditText(this).apply {
            hint = "Фамилия, кабинет (206) или предмет…"
            textSize = 14f
            setTextColor(pal.text)
            setHintTextColor(pal.dim)
            isSingleLine = true
            background = pal.box(pal.surface, pal.border, 14f, density)
            setPadding(dp(13), dp(11), dp(13), dp(11))
            minHeight = dp(46)
        }
        // Поиск: без автокоррекции/подсказок, клавиша «Найти» (flutter-ui-essentials: технические поля)
        UiKit.configureNonSentenceField(input, android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH)
        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) { UiKit.hideKeyboard(this); true } else false
        }
        card.addView(input, lpMatchWrap(bottom = dp(10)))

        // Быстрые чипы ВСЕХ преподавателей колледжа (вертикальный список в 2 колонки)
        val teachers = Repo.allTeachers(this)
        if (teachers.isNotEmpty()) {
            val chipScroll = ScrollView(this).apply { isVerticalScrollBarEnabled = true }
            val chipGrid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            var ti = 0
            while (ti < teachers.size) {
                val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                for (c in 0 until 2) {
                    val t = teachers.getOrNull(ti + c)
                    val cell: View = if (t == null) View(this) else {
                        TextView(this).apply {
                            text = t
                            textSize = 12f
                            gravity = Gravity.CENTER
                            isSingleLine = true
                            ellipsize = TextUtils.TruncateAt.END
                            setTextColor(pal.accent)
                            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                            background = pal.pillBg(density)
                            setPadding(dp(8), dp(6), dp(8), dp(6))
                            isClickable = true
                            isFocusable = true
                            attachPressScale(this)
                            setOnClickListener {
                                input.setText(t)
                                input.setSelection(t.length)
                            }
                        }
                    }
                    r.addView(cell, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (c == 0) rightMargin = dp(6)
                    })
                }
                chipGrid.addView(r, lpMatchWrap(bottom = dp(6)))
                ti += 2
            }
            chipScroll.addView(chipGrid)
            card.addView(chipScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(104)).apply {
                bottomMargin = dp(10)
            })
        }

        val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false }
        val resultsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(resultsBox)
        card.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(290)))

        fun renderResults(q: String) {
            resultsBox.removeAllViews()
            if (q.trim().isEmpty()) {
                resultsBox.addView(TextView(this).apply {
                    text = "Введите фамилию преподавателя или номер кабинета — поиск идёт по всем группам колледжа."
                    textSize = 13f
                    setTextColor(pal.muted)
                    setPadding(dp(4), dp(12), dp(4), dp(12))
                })
                return
            }
            val hits = Repo.searchAcrossCollege(this, q)
            if (hits.isEmpty()) {
                resultsBox.addView(TextView(this).apply {
                    text = "Ничего не найдено по запросу «${q.trim()}»"
                    textSize = 13.5f
                    setTextColor(pal.muted)
                    gravity = Gravity.CENTER
                    setPadding(0, dp(24), 0, dp(24))
                })
                return
            }

            // Показываем, если преподаватель/кабинет занят ПРЯМО СЕЙЧАС
            val nowHit = hits.firstOrNull { it.isNow }
            if (nowHit != null) {
                val nowBox = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = pal.nowCardBg(density)
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                }
                nowBox.addView(TextView(this).apply {
                    text = "СЕЙЧАС · ${nowHit.lesson.n}-я пара · каб. ${nowHit.lesson.room.ifBlank { "—" }} · гр. ${nowHit.group}"
                    textSize = 12f
                    setTextColor(pal.accent)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                })
                nowBox.addView(TextView(this).apply {
                    text = "${nowHit.lesson.subject} · ${nowHit.lesson.teacher}"
                    textSize = 13.5f
                    setTextColor(pal.text)
                    setPadding(0, dp(3), 0, 0)
                })
                resultsBox.addView(nowBox, lpMatchWrap(bottom = dp(10)))
            }

            val today = LocalDate.now()
            val byDate = hits.take(40).groupBy { it.date }
            for ((d, list) in byDate) {
                val rel = Repo.relative(d, today)?.let { " ($it)" } ?: ""
                resultsBox.addView(TextView(this).apply {
                    text = "${Repo.weekdayName(d)}, ${Repo.dateText(d, today)}$rel"
                    textSize = 12f
                    setTextColor(pal.accent)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                }, lpMatchWrap(top = dp(6), bottom = dp(5)))

                for (h in list) {
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        background = if (h.isNow) pal.nowCardBg(density)
                        else pal.box(if (h.isPast) pal.surfacePast else pal.surface, pal.borderSoft, 13f, density)
                        setPadding(dp(10), dp(8), dp(10), dp(8))
                    }
                    val l1 = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                    }
                    l1.addView(TextView(this).apply {
                        text = "${h.lesson.n}. ${h.lesson.subject}"
                        textSize = 13.5f
                        setTextColor(if (h.isPast) pal.dim else pal.text)
                        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                        isSingleLine = true
                        ellipsize = TextUtils.TruncateAt.END
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    })
                    l1.addView(TextView(this).apply {
                        text = "гр. ${h.group}"
                        textSize = 11f
                        setTextColor(pal.accent)
                        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                        background = pal.pillBg(density)
                        setPadding(dp(7), dp(2), dp(7), dp(2))
                    }, LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { leftMargin = dp(6) })
                    row.addView(l1)

                    val meta = listOf(
                        if (h.lesson.room.isNotBlank()) "каб. ${h.lesson.room}" else "",
                        h.lesson.times.joinToString(" · "),
                        h.lesson.teacher,
                        if (h.lesson.isJoint) "совм. с гр. ${h.lesson.jointGroups.joinToString(", ")}" else ""
                    ).filter { it.isNotBlank() }.joinToString("  ·  ")
                    row.addView(TextView(this).apply {
                        text = meta
                        textSize = 11.5f
                        setTextColor(if (h.isPast) pal.faded else pal.muted)
                        setPadding(0, dp(3), 0, 0)
                    })
                    resultsBox.addView(row, lpMatchWrap(bottom = dp(6)))
                }
            }
        }

        renderResults("")
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                renderResults(s?.toString() ?: "")
            }
            override fun afterTextChanged(s: Editable?) {}
        })
        dialog.show()
    }

    /** Диалог редактирования заметки/домашки к конкретной паре. */
    private fun showNoteDialog(dateIso: String, lesson: Lesson, group: String) {
        UiKit.hideKeyboard(this)
        val (dialog, card) = makeModalDialog(0.6f)
        val existing = Repo.note(this, dateIso, lesson.n, group)

        card.addView(TextView(this).apply {
            text = "${lesson.n}. ${lesson.subject}"
            textSize = 17f
            setTextColor(pal.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }, lpMatchWrap(bottom = dp(4)))

        card.addView(TextView(this).apply {
            text = "Заметка или домашнее задание"
            textSize = 12.5f
            setTextColor(pal.muted)
        }, lpMatchWrap(bottom = dp(12)))

        val edit = EditText(this).apply {
            setText(existing)
            setSelection(existing.length)
            hint = "Например: принести лабу №3, контрольная…"
            textSize = 14.5f
            setTextColor(pal.text)
            setHintTextColor(pal.dim)
            minLines = 2
            maxLines = 5
            gravity = Gravity.TOP or Gravity.START
            background = pal.box(pal.surface, pal.border, 14f, density)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        card.addView(edit, lpMatchWrap(bottom = dp(14)))

        val btns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        if (existing.isNotEmpty()) {
            val del = TextView(this).apply {
                text = "Удалить"
                textSize = 13.5f
                gravity = Gravity.CENTER
                setTextColor(pal.muted)
                background = pal.box(pal.surface, pal.border, 13f, density)
                setPadding(dp(12), dp(11), dp(12), dp(11))
                isClickable = true
                isFocusable = true
            }
            attachPressScale(del)
            del.setOnClickListener {
                Repo.setNote(this, dateIso, lesson.n, "", group)
                dialog.dismiss()
                renderCurrentTab(animate = false)
                ScheduleWidget.draw(this)
            }
            btns.addView(del, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = dp(8)
            })
        }
        val save = TextView(this).apply {
            text = "Сохранить"
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(pal.onAccent)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            background = pal.grad(13f, density)
            setPadding(dp(14), dp(11), dp(14), dp(11))
            isClickable = true
            isFocusable = true
        }
        attachPressScale(save)
        save.setOnClickListener {
            Repo.setNote(this, dateIso, lesson.n, edit.text.toString(), group)
            dialog.dismiss()
            renderCurrentTab(animate = false)
            ScheduleWidget.draw(this)
        }
        btns.addView(save, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.4f))
        card.addView(btns, lpMatchWrap())
        dialog.show()
    }

    private fun shareDay(v: DayView) {
        val text = Repo.formatShareText(this, v)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        startActivity(Intent.createChooser(send, "Поделиться расписанием"))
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

        availableUpdate?.let { rel ->
            root.addView(buildUpdateBanner(rel), lpMatchWrap(bottom = dp(12)))
        }

        val note = warnBanner ?: if (v.isSample) "Показан пример расписания · обновите при подключении к сети" else null
        if (note != null) {
            root.addView(buildBanner(note), lpMatchWrap(bottom = dp(12)))
        }

        // Лента дат (не пересоздаётся при свайпе между днями)
        currentNavPrev = v.prevDate
        currentNavNext = v.nextDate
        daysStripView = null
        scheduleDaysHsv = null
        dayChipBoxes.clear()
        dayChipDots.clear()
        if (v.navDates.isNotEmpty()) {
            val hsv = HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                clipToPadding = false
                setPadding(dp(2), dp(2), dp(2), dp(2))
                overScrollMode = View.OVER_SCROLL_NEVER
            }
            daysStripView = hsv
            scheduleDaysHsv = hsv
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val today = LocalDate.now()
            var activeChip: View? = null
            for (d in v.navDates) {
                val active = d == v.date
                val (chip, wdTv, dnTv, dotV) = buildDayChipFull(d, today, active) {
                    val curD = currentShownDate ?: selectedDate ?: v.date
                    if (curD != d) {
                        haptic(hsv)
                        val dir = if (curD != null && d.isBefore(curD)) -1 else 1
                        switchScheduleDay(d, dir)
                    }
                }
                dayChipBoxes[d] = Triple(chip, wdTv, dnTv)
                dayChipDots[d] = dotV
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
                    hsv.scrollTo(x, 0)
                }
            }
        }

        val dayHost = FrameLayout(this)
        scheduleDayHost = dayHost
        currentShownDate = v.date
        lastShownDayIso = v.date?.toString()
        dayHost.addView(buildScheduleDayContent(v))
        root.addView(dayHost, lpMatchWrap())
        return root
    }

    /** Плавно переключает только содержимое дня (шапка, статус и пары), не дёргая верхнюю ленту дат. */
    private fun switchScheduleDay(target: LocalDate, slideDir: Int) {
        selectedDate = target
        expandedLessonN = null
        val host = scheduleDayHost
        if (activeTab != 0 || host == null) {
            renderCurrentTab(animate = false)
            return
        }
        val v = try {
            Repo.view(this, selection = selectedDate)
        } catch (_: Exception) {
            renderCurrentTab(animate = false)
            return
        }
        currentNavPrev = v.prevDate
        currentNavNext = v.nextDate
        currentShownDate = v.date
        lastShownDayIso = v.date?.toString()

        // Подсвечиваем нужный чип дня и мягко центрируем ленту
        var activeChipView: View? = null
        for ((d, triple) in dayChipBoxes) {
            val (box, wdTv, dnTv) = triple
            val active = d == v.date
            box.background = if (active) pal.primaryBtnBg(12f, density)
            else pal.ripple(pal.box(pal.surfaceSoft, pal.borderSoft, 12f, density))
            box.elevation = 0f
            wdTv.setTextColor(if (active) pal.primaryFg else pal.muted)
            dnTv.setTextColor(if (active) pal.primaryFg else pal.text)
            dayChipDots[d]?.setBackgroundColor(if (active) pal.primaryFg else pal.accent)
            if (active) activeChipView = box
        }
        activeChipView?.let { c ->
            scheduleDaysHsv?.post {
                val hsv = scheduleDaysHsv ?: return@post
                val x = (c.left - hsv.width / 2 + c.width / 2).coerceAtLeast(0)
                hsv.smoothScrollTo(x, 0)
            }
        }

        val nextView = buildScheduleDayContent(v)
        host.animate().cancel()
        host.removeAllViews()
        host.addView(nextView)
        if (scrollView.scrollY > 0) scrollView.smoothScrollTo(0, 0)
        activeChipView?.let { springPop(it) }
        animateSpringCascade(nextView, slideDir)
    }

    /** Тихо обновляет только живую шкалу/карточки текущего дня без мерцания и пересоздания ленты дат. */
    private fun refreshScheduleDayInPlace() {
        val host = scheduleDayHost ?: return
        val v = try { Repo.view(this, selection = selectedDate) } catch (_: Exception) { return }
        val sy = scrollView.scrollY
        currentShownDate = v.date
        lastShownDayIso = v.date?.toString()
        currentNavPrev = v.prevDate
        currentNavNext = v.nextDate
        host.removeAllViews()
        host.addView(buildScheduleDayContent(v))
        if (sy > 0) scrollView.post { scrollView.scrollTo(0, sy) }
    }

    private fun buildScheduleDayContent(v: DayView): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = lpMatchWrap()
        }

        // Заголовок дня в 2 строки слева + бейдж и кнопки PDF/Поделиться справа (никогда не вылезает за экран)
        val headRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val isTodayDay = v.date == LocalDate.now()
        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleCol.addView(TextView(this).apply {
            text = v.weekday
            textSize = 20f
            setTextColor(pal.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
        })
        titleCol.addView(TextView(this).apply {
            text = if (isTodayDay) {
                val base = "${v.dateText} · сегодня"
                android.text.SpannableString(base).apply {
                    val idx = base.indexOf("·")
                    if (idx >= 0) {
                        setSpan(android.text.style.ForegroundColorSpan(pal.accent), idx, base.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                }
            } else {
                v.dateText
            }
            textSize = 13f
            setTextColor(pal.muted)
            setPadding(0, dp(2), 0, 0)
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
        })
        headRow.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            rightMargin = dp(8)
        })

        if (isTodayDay) {
            val clockPill = TextView(this).apply {
                text = SimpleDateFormat("HH:mm", Locale.US).format(Date())
                textSize = 22f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                fontFeatureSettings = "tnum"
                includeFontPadding = false
                gravity = Gravity.CENTER
                setTextColor(pal.text)
                background = if (pal.isMySchool) pal.cardBg(15f, density) else pal.box(pal.surfaceSoft, pal.border, 14f, density)
                setPadding(dp(12), dp(8), dp(12), dp(8))
                isSingleLine = true
                minHeight = dp(42)
            }
            headRow.addView(clockPill, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        } else if (v.relative != null) {
            headRow.addView(TextView(this).apply {
                text = v.relative
                textSize = 11f
                setTextColor(pal.accent)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                background = pal.pillBg(density)
                setPadding(dp(9), dp(4), dp(9), dp(4))
                isSingleLine = true
            })
        }
        if (v.pdfUrl.isNotBlank()) {
            val pdfBtn = FrameLayout(this).apply {
                background = pal.ripple(pal.box(pal.surfaceSoft, pal.border, 10f, density))
                isClickable = true
                isFocusable = true
                contentDescription = "Открыть оригинальный PDF дня"
                addView(iconView(R.drawable.ic_file_text, 15, pal.text2).apply {
                    layoutParams = FrameLayout.LayoutParams(dp(15), dp(15), Gravity.CENTER)
                })
            }
            attachPressScale(pdfBtn)
            pdfBtn.setOnClickListener {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(v.pdfUrl)))
                } catch (_: Exception) {
                    Toast.makeText(this, "Не удалось открыть PDF", Toast.LENGTH_SHORT).show()
                }
            }
            headRow.addView(pdfBtn, LinearLayout.LayoutParams(dp(40), dp(40)).apply {
                leftMargin = dp(7)
            })
        }
        if (v.lessons.isNotEmpty()) {
            val shareBtn = FrameLayout(this).apply {
                background = pal.ripple(pal.box(pal.surfaceSoft, pal.border, 10f, density))
                isClickable = true
                isFocusable = true
                contentDescription = "Поделиться днём"
                addView(iconView(R.drawable.ic_share, 15, pal.text2).apply {
                    layoutParams = FrameLayout.LayoutParams(dp(15), dp(15), Gravity.CENTER)
                })
            }
            attachPressScale(shareBtn)
            shareBtn.setOnClickListener { shareDay(v) }
            headRow.addView(shareBtn, LinearLayout.LayoutParams(dp(40), dp(40)).apply {
                leftMargin = dp(7)
            })
        }
        root.addView(headRow, lpMatchWrap(bottom = dp(12)))

        v.status?.let { st ->
            root.addView(buildStatusCard(st), lpMatchWrap(bottom = dp(12)))
            // Неоновый салют один раз в день после окончания последней пары
            val todayIso = LocalDate.now().toString()
            if (st.kind == StatusKind.DONE && v.date?.toString() == todayIso &&
                Repo.confettiEnabled(this) && Repo.lastConfettiDate(this) != todayIso
            ) {
                Repo.setLastConfettiDate(this, todayIso)
                confettiView.post { fireConfetti() }
            }
        }

        val dateIso = v.date?.toString()
        val personalEvents = Repo.eventsForDate(this, dateIso)

        if (v.lessons.isEmpty() && personalEvents.isEmpty()) {
            root.addView(buildEmptyCard(v.message ?: "На этот день пар нет"), lpMatchWrap(bottom = dp(10)))
        } else {
            val cardsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val today = LocalDate.now()
            val nowT = java.time.LocalTime.now()
            val isToday = v.date == today
            val contentW = UiKit.contentWidthDp(this)
            val lessonBatch = ArrayList<View>()
            var evIdx = 0

            fun flushLessonBatch(addBottomGap: Boolean) {
                if (lessonBatch.isEmpty()) return
                val holder = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                UiKit.addResponsiveGrid(this, holder, lessonBatch.toList(), contentW, minCardWidthDp = 290, maxColumns = 2, gapDp = 10)
                cardsBox.addView(holder, lpMatchWrap(bottom = if (addBottomGap) dp(10) else 0))
                lessonBatch.clear()
            }

            fun emitEventsBefore(limitMin: Int) {
                while (evIdx < personalEvents.size && personalEvents[evIdx].minutesOfDay <= limitMin) {
                    flushLessonBatch(addBottomGap = true)
                    val ev = personalEvents[evIdx++]
                    cardsBox.addView(buildPersonalEventCard(ev), lpMatchWrap(bottom = dp(10)))
                }
            }

            if (v.lessons.isEmpty()) {
                cardsBox.addView(buildEmptyCard(v.message ?: "Пар нет · только личные дела"), lpMatchWrap(bottom = dp(10)))
            } else {
                v.lessons.forEachIndexed { i, lesson ->
                    val startMin = lesson.start?.let { it.hour * 60 + it.minute } ?: (lesson.n * 100 + 400)
                    emitEventsBefore(startMin)

                    val state = v.states.getOrNull(i) ?: LessonState.LATER
                    val card = buildLessonCard(
                        lesson, state, if (state == LessonState.NOW) v.status else null,
                        dateIso, v.group, cardsBox
                    )
                    lessonBatch.add(card)

                    // Авто-плашка «Окно между парами» при пропуске пары или перерыве >= 45 мин
                    val next = v.lessons.getOrNull(i + 1)
                    if (next != null) {
                        val curEnd = lesson.end
                        val nxtStart = next.start
                        val gapMin = if (curEnd != null && nxtStart != null && nxtStart.isAfter(curEnd)) {
                            java.time.Duration.between(curEnd, nxtStart).toMinutes().toInt()
                        } else 0
                        if ((next.n - lesson.n) > 1 || gapMin >= 45) {
                            flushLessonBatch(addBottomGap = true)
                            val nowInGap = isToday && curEnd != null && nxtStart != null &&
                                !nowT.isBefore(curEnd) && nowT.isBefore(nxtStart)
                            cardsBox.addView(
                                buildWindowGapCard(curEnd, nxtStart, gapMin, nowInGap),
                                lpMatchWrap(bottom = dp(10))
                            )
                        }
                    }
                }
            }
            emitEventsBefore(24 * 60)
            flushLessonBatch(addBottomGap = true)
            root.addView(cardsBox, lpMatchWrap())
        }

        // Кнопка добавления личного дела в расписание выбранного дня
        if (dateIso != null) {
            val addEvBtn = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                background = pal.ripple(pal.box(pal.surfaceSoft, pal.accentAlpha(0x55), 14f, density))
                setPadding(dp(12), dp(10), dp(12), dp(10))
                minimumHeight = dp(46)
                isClickable = true
                isFocusable = true
            }
            addEvBtn.addView(iconView(R.drawable.ic_plus, 15, pal.accent))
            addEvBtn.addView(TextView(this).apply {
                text = "Добавить личное дело на этот день"
                textSize = 13f
                setTextColor(pal.accent)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setPadding(dp(7), 0, 0, 0)
            })
            attachPressScale(addEvBtn)
            addEvBtn.setOnClickListener {
                haptic(it)
                showPersonalEventDialog(dateIso, null)
            }
            root.addView(addEvBtn, lpMatchWrap(top = dp(2), bottom = dp(4)))
        }

        return root
    }

    /** Автоматическая плашка «Окно между парами» при пропуске пары или длинном разрыве. */
    private fun buildWindowGapCard(
        start: java.time.LocalTime?,
        end: java.time.LocalTime?,
        gapMin: Int,
        isNow: Boolean
    ): View {
        val durStr = when {
            gapMin <= 0 -> "свободная пара"
            gapMin >= 60 -> {
                val h = gapMin / 60
                val m = gapMin % 60
                if (m == 0) "$h ч" else "$h ч $m мин"
            }
            else -> "$gapMin мин"
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = if (isNow) pal.nowCardBg(density)
            else pal.box(pal.accentAlpha(if (pal.light) 0x16 else 0x1C), pal.accentAlpha(0x55), 14f, density)
            setPadding(dp(12), dp(9), dp(12), dp(9))
        }
        box.addView(iconView(R.drawable.ic_coffee, 15, pal.accent))
        box.addView(TextView(this).apply {
            text = "Окно · $durStr"
            textSize = 12.5f
            setTextColor(pal.accent)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(8), 0, dp(6), 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        if (isNow) {
            box.addView(TextView(this).apply {
                text = "сейчас"
                textSize = 10.5f
                setTextColor(pal.onAccent)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                background = pal.grad(99f, density)
                setPadding(dp(7), dp(2), dp(7), dp(2))
            }, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { rightMargin = dp(6) })
        }
        if (start != null && end != null) {
            box.addView(TextView(this).apply {
                text = "${Repo.fmt(start)}–${Repo.fmt(end)}"
                textSize = 11.5f
                setTextColor(pal.text2)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            })
        }
        return box
    }

    /** Карточка личного дела, встроенная в ленту выбранного дня. */
    private fun buildPersonalEventCard(ev: PersonalEvent): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = pal.ripple(pal.nextCardBg(density))
            setPadding(dp(12), dp(11), dp(12), dp(11))
            elevation = dp(2).toFloat()
            isClickable = true
            isFocusable = true
        }
        card.addView(TextView(this).apply {
            text = ev.timeText
            textSize = 12.5f
            gravity = Gravity.CENTER
            setTextColor(pal.onAccent)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            background = pal.grad(10f, density, diag = true)
            setPadding(dp(6), dp(8), dp(6), dp(8))
        }, LinearLayout.LayoutParams(dp(52), ViewGroup.LayoutParams.WRAP_CONTENT))

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val r1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        r1.addView(TextView(this).apply {
            text = ev.title
            textSize = 14.5f
            setTextColor(pal.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        r1.addView(TextView(this).apply {
            text = "Личное"
            textSize = 10f
            setTextColor(pal.accent)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            background = pal.pillBg(density)
            setPadding(dp(7), dp(2), dp(7), dp(2))
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { leftMargin = dp(6) })
        col.addView(r1)

        if (ev.place.isNotBlank()) {
            val r2 = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            r2.addView(iconView(R.drawable.ic_map_pin, 11, pal.muted))
            r2.addView(TextView(this).apply {
                text = ev.place
                textSize = 12f
                setTextColor(pal.muted)
                setPadding(dp(4), 0, 0, 0)
            })
            col.addView(r2, lpMatchWrap(top = dp(4)))
        }

        card.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            leftMargin = dp(11)
        })
        attachPressScale(card)
        card.setOnClickListener {
            haptic(it)
            showPersonalEventDialog(ev.dateIso, ev)
        }
        return card
    }

    /** Диалог добавления или редактирования личного дела на день. */
    private fun showPersonalEventDialog(dateIso: String, existing: PersonalEvent?) {
        UiKit.hideKeyboard(this)
        val (dialog, card) = makeModalDialog(0.84f)
        val initH = existing?.hour ?: 16
        val initM = existing?.minute ?: 0

        card.addView(TextView(this).apply {
            text = if (existing == null) "Новое дело" else "Редактировать дело"
            textSize = 18f
            setTextColor(pal.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }, lpMatchWrap(bottom = dp(10)))

        fun makeWheel(minV: Int, maxV: Int, curV: Int): NumberPicker = NumberPicker(this).apply {
            minValue = minV
            maxValue = maxV
            value = curV.coerceIn(minV, maxV)
            wrapSelectorWheel = true
            descendantFocusability = NumberPicker.FOCUS_BLOCK_DESCENDANTS
            setFormatter { "%02d".format(it) }
            if (Build.VERSION.SDK_INT >= 29) {
                textColor = pal.text
                textSize = 19f * density
                selectionDividerHeight = dp(1)
            } else {
                for (i in 0 until childCount) (getChildAt(i) as? EditText)?.setTextColor(pal.text)
            }
        }
        val npH = makeWheel(0, 23, initH)
        val npM = makeWheel(0, 59, initM)

        val wheelsBox = FrameLayout(this).apply {
            background = pal.box(pal.surface, pal.border, 16f, density)
            setPadding(dp(24), dp(2), dp(24), dp(2))
        }
        wheelsBox.addView(View(this).apply {
            background = pal.box(pal.accentAlpha(0x1E), pal.accentAlpha(0x45), 10f, density)
        }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40), Gravity.CENTER_VERTICAL))

        val wRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        wRow.addView(npH, LinearLayout.LayoutParams(dp(76), dp(136)))
        wRow.addView(TextView(this).apply {
            text = ":"
            textSize = 22f
            gravity = Gravity.CENTER
            setTextColor(pal.accent)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }, LinearLayout.LayoutParams(dp(22), ViewGroup.LayoutParams.WRAP_CONTENT))
        wRow.addView(npM, LinearLayout.LayoutParams(dp(76), dp(136)))
        wheelsBox.addView(wRow)
        card.addView(wheelsBox, lpMatchWrap(bottom = dp(12)))

        val titleEdit = EditText(this).apply {
            setText(existing?.title ?: "")
            hint = "Название (например: Тренировка, Репетитор…)"
            textSize = 14.5f
            setTextColor(pal.text)
            setHintTextColor(pal.dim)
            isSingleLine = true
            background = pal.box(pal.surface, pal.border, 13f, density)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        card.addView(titleEdit, lpMatchWrap(bottom = dp(10)))

        val placeEdit = EditText(this).apply {
            setText(existing?.place ?: "")
            hint = "Место или заметка (необязательно)"
            textSize = 14f
            setTextColor(pal.text)
            setHintTextColor(pal.dim)
            isSingleLine = true
            background = pal.box(pal.surface, pal.border, 13f, density)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        card.addView(placeEdit, lpMatchWrap(bottom = dp(14)))

        val btns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        if (existing != null) {
            val del = TextView(this).apply {
                text = "Удалить"
                textSize = 13.5f
                gravity = Gravity.CENTER
                setTextColor(pal.muted)
                background = pal.box(pal.surface, pal.border, 13f, density)
                setPadding(dp(12), dp(11), dp(12), dp(11))
                isClickable = true
                isFocusable = true
            }
            attachPressScale(del)
            del.setOnClickListener {
                haptic(it)
                Repo.deletePersonalEvent(this, existing.id)
                dialog.dismiss()
                renderCurrentTab(animate = false)
            }
            btns.addView(del, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) })
        }
        val save = TextView(this).apply {
            text = "Сохранить"
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(pal.onAccent)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            background = pal.grad(13f, density)
            setPadding(dp(14), dp(11), dp(14), dp(11))
            isClickable = true
            isFocusable = true
        }
        attachPressScale(save)
        save.setOnClickListener {
            val t = titleEdit.text.toString().trim()
            if (t.isEmpty()) {
                Toast.makeText(this, "Введите название дела", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            haptic(it)
            Repo.savePersonalEvent(this, existing?.id, dateIso, npH.value, npM.value, t, placeEdit.text.toString())
            dialog.dismiss()
            renderCurrentTab(animate = false)
        }
        btns.addView(save, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.4f))
        card.addView(btns, lpMatchWrap())
        dialog.show()
    }

    private fun buildBanner(text: String): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = pal.box(pal.surfaceSoft, pal.border, 14f, density)
        setPadding(dp(12), dp(9), dp(12), dp(9))
        addView(iconView(R.drawable.ic_sparkles, 14, pal.accent))
        addView(TextView(context).apply {
            this.text = text
            textSize = 12f
            setTextColor(pal.text2)
            setPadding(dp(8), 0, 0, 0)
        })
    }

    private data class DayChipViews(
        val box: LinearLayout,
        val wd: TextView,
        val dn: TextView,
        val dot: View?
    )

    private fun buildDayChipFull(d: LocalDate, today: LocalDate, active: Boolean, onClick: () -> Unit): DayChipViews {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = if (active) pal.primaryBtnBg(12f, density)
            else pal.ripple(pal.box(pal.surfaceSoft, pal.borderSoft, 12f, density))
            elevation = 0f
            isClickable = true
            isFocusable = true
        }
        val wrap = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        )
        val wdTv = TextView(this).apply {
            text = Repo.weekdayShort(d)
            textSize = 11f
            gravity = Gravity.CENTER
            includeFontPadding = false
            setTextColor(if (active) pal.primaryFg else pal.muted)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        box.addView(wdTv, wrap)
        val dnTv = TextView(this).apply {
            text = d.dayOfMonth.toString()
            textSize = 17f
            gravity = Gravity.CENTER
            includeFontPadding = false
            setTextColor(if (active) pal.primaryFg else pal.text)
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        box.addView(dnTv, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(4) })
        var dotV: View? = null
        if (d == today) {
            dotV = View(this).apply {
                background = pal.box(if (active && pal.isMySchool) pal.primaryFg else pal.accent, 0, 99f, density)
            }
            box.addView(dotV, LinearLayout.LayoutParams(dp(12), dp(2)).apply { topMargin = dp(4) })
        }
        attachPressScale(box)
        box.setOnClickListener { onClick() }
        return DayChipViews(box, wdTv, dnTv, dotV)
    }

    private fun buildStatusCard(st: Status): View {
        val isNothing = pal.isMySchool
        val fill = if (CustomBg.hasActiveAppBackdrop(this)) pal.surfaceSoft else pal.surface
        if (isNothing) {
            // На другие дни: без часов и без времени начала пар — только чистая карточка количества пар
            if (st.kind == StatusKind.DAY) {
                val dayCard = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = pal.cardBg(22f, density)
                    setPadding(dp(16), dp(13), dp(16), dp(13))
                }
                dayCard.addView(iconView(ScheduleWidget.statusIcon(st.kind), 16, pal.muted))
                dayCard.addView(TextView(this).apply {
                    text = st.text
                    textSize = 14.5f
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    setTextColor(Color.WHITE)
                    setPadding(dp(10), 0, dp(8), 0)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                if (st.right.isNotEmpty()) {
                    dayCard.addView(TextView(this).apply {
                        text = st.right
                        textSize = 11f
                        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                        setTextColor(pal.accent)
                        background = pal.outlinePill(12f, density)
                        setPadding(dp(10), dp(3), dp(10), dp(3))
                    })
                }
                return dayCard
            }

            // Полноширинная карточка статуса (текущее время вынесено в шапку дня рядом с датой)
            val statusCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                background = pal.cardBg(22f, density)
                setPadding(dp(16), dp(13), dp(16), dp(13))
            }
            val mainRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            mainRow.addView(TextView(this).apply {
                text = st.text
                textSize = 15f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(Color.WHITE)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (st.right.isNotEmpty()) {
                mainRow.addView(TextView(this).apply {
                    text = st.right
                    textSize = 11f
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    setTextColor(pal.accent)
                    background = pal.outlinePill(12f, density)
                    setPadding(dp(9), dp(3), dp(9), dp(3))
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    leftMargin = dp(8)
                })
            }
            if (st.kind == StatusKind.BEFORE) {
                val routePill = TextView(this).apply {
                    text = "Маршрут"
                    textSize = 11.5f
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    setTextColor(pal.primaryFg)
                    background = pal.primaryBtnBg(18f, density)
                    setPadding(dp(11), dp(5), dp(11), dp(5))
                    isClickable = true
                    isFocusable = true
                }
                attachPressScale(routePill)
                routePill.setOnClickListener { haptic(it); showRouteDialog() }
                mainRow.addView(routePill, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(7) })
            }
            if (st.kind == StatusKind.DONE) {
                mainRow.addView(iconView(R.drawable.ic_sparkles, 15, pal.accent), LinearLayout.LayoutParams(dp(15), dp(15)).apply { leftMargin = dp(8) })
                statusCard.isClickable = true
                statusCard.isFocusable = true
                attachPressScale(statusCard)
                statusCard.setOnClickListener { fireConfetti() }
            }
            statusCard.addView(mainRow)
            if (st.progress >= 0) {
                val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                    max = 1000
                    progress = st.progress.coerceIn(0, 1000)
                    progressDrawable = pal.progressDrawable(density)
                }
                statusCard.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(5)).apply {
                    topMargin = dp(10)
                })
                if (st.elapsed.isNotEmpty() || st.remaining.isNotEmpty()) {
                    val subRow = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                    }
                    subRow.addView(TextView(this).apply {
                        text = st.elapsed
                        textSize = 11f
                        setTextColor(pal.muted)
                    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    if (st.remaining.isNotEmpty()) {
                        subRow.addView(TextView(this).apply {
                            text = st.remaining
                            textSize = 11f
                            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                            setTextColor(Color.WHITE)
                        })
                    }
                    statusCard.addView(subRow, lpMatchWrap(top = dp(5)))
                }
            }
            return statusCard
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = pal.box(fill, pal.border, 18f, density)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            elevation = dp(3).toFloat()
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(iconView(ScheduleWidget.statusIcon(st.kind), 16, pal.accent))
        row.addView(TextView(this).apply {
            text = st.text
            textSize = 13.5f
            setTextColor(pal.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(dp(9), 0, dp(8), 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        if (st.right.isNotEmpty()) {
            row.addView(TextView(this).apply {
                text = st.right
                textSize = 13f
                setTextColor(pal.accent)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            })
        }
        if (st.kind == StatusKind.BEFORE) {
            val routePill = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = pal.ripple(pal.pillBg(density))
                setPadding(dp(8), dp(4), dp(9), dp(4))
                isClickable = true
                isFocusable = true
            }
            routePill.addView(iconView(R.drawable.ic_navigation, 12, pal.accent))
            routePill.addView(TextView(this).apply {
                text = "Маршрут"
                textSize = 11.5f
                setTextColor(pal.accent)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setPadding(dp(4), 0, 0, 0)
            })
            attachPressScale(routePill)
            routePill.setOnClickListener { haptic(it); showRouteDialog() }
            row.addView(routePill, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = dp(8) })
        }
        if (st.kind == StatusKind.DONE) {
            row.addView(iconView(R.drawable.ic_sparkles, 15, pal.accent))
            box.isClickable = true
            box.isFocusable = true
            attachPressScale(box)
            box.setOnClickListener { fireConfetti() }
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
                setTextColor(pal.muted)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                UiKit.applyTabular(this)
            })
        }
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progress = progressVal.coerceIn(0, 1000)
            progressDrawable = pal.progressDrawable(density)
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
                setTextColor(pal.accent)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                UiKit.applyTabular(this)
            })
        }
        return row
    }

    private fun buildLessonCard(
        l: Lesson,
        state: LessonState,
        liveStatus: Status?,
        dateIso: String?,
        group: String,
        animParent: ViewGroup
    ): View {
        val isNow = state == LessonState.NOW
        val isNext = state == LessonState.NEXT
        val isPast = state == LessonState.PAST
        val bgDr = when (state) {
            LessonState.NOW -> pal.nowCardBg(density)
            LessonState.NEXT -> pal.nextCardBg(density)
            LessonState.PAST -> pal.box(pal.surfacePast, pal.borderSoft, 14f, density)
            LessonState.LATER -> pal.box(pal.surfaceSoft, pal.border, 14f, density)
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = pal.ripple(bgDr)
            elevation = if (pal.light && !isPast) dp(1).toFloat() else 0f
            setPadding(dp(12), dp(12), dp(12), dp(12))
            isClickable = true
            isFocusable = true
        }

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        // Швейцарская моноширинная колонка времени слева (начало и конец пары)
        val startT = l.times.firstOrNull()?.substringBefore('–')?.substringBefore('-')?.trim() ?: ""
        val endT = l.times.lastOrNull()?.substringAfter('–')?.substringAfter('-')?.trim() ?: ""
        val timeRail = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
        }
        if (startT.isNotEmpty()) {
            val startRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL or Gravity.END
            }
            if (isNow && !pal.isMySchool) {
                startRow.addView(View(this).apply {
                    background = pal.box(pal.accent, 0, 99f, density)
                }, LinearLayout.LayoutParams(dp(5), dp(5)).apply { rightMargin = dp(4) })
            }
            startRow.addView(TextView(this).apply {
                text = startT
                textSize = 13.5f
                includeFontPadding = false
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                UiKit.applyTabular(this)
                setTextColor(when {
                    isNow -> pal.accent
                    isPast -> pal.dim
                    else -> pal.text
                })
            })
            timeRail.addView(startRow)
            if (endT.isNotEmpty()) {
                timeRail.addView(TextView(this).apply {
                    text = endT
                    textSize = 11.5f
                    includeFontPadding = false
                    typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
                    UiKit.applyTabular(this)
                    setTextColor(if (isPast) pal.faded else pal.muted)
                    setPadding(0, dp(3), 0, 0)
                })
            }
        }
        top.addView(timeRail, LinearLayout.LayoutParams(dp(54), ViewGroup.LayoutParams.WRAP_CONTENT))

        // Тонкий вертикальный разделитель 1dp между временем и предметом
        top.addView(View(this).apply {
            setBackgroundColor(if (isNow) pal.accentAlpha(0x70) else pal.divider)
        }, LinearLayout.LayoutParams(dp(1).coerceAtLeast(1), dp(34)).apply {
            leftMargin = dp(10)
            rightMargin = dp(12)
        })

        val mid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(TextView(this).apply {
            text = l.subject.orPlaceholder("Без названия")
            textSize = 15f
            setTextColor(if (isPast) pal.dim else pal.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        if (l.room.isNotBlank()) {
            val roomChip = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = pal.box(pal.badgeBg, pal.border, 7f, density)
                setPadding(dp(6), dp(3), dp(7), dp(3))
            }
            roomChip.addView(iconView(R.drawable.ic_door_open, 11, if (isPast) pal.dim else pal.accent))
            roomChip.addView(TextView(this).apply {
                text = l.room
                textSize = 12f
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                setTextColor(if (isPast) pal.dim else pal.text2)
                setPadding(dp(4), 0, 0, 0)
            })
            titleRow.addView(roomChip, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = dp(8) })
        }
        mid.addView(titleRow)

        val metaRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        metaRow.addView(TextView(this).apply {
            text = l.teacher.ifBlank { l.times.joinToString(" · ") }
            textSize = 12.5f
            setTextColor(if (isPast) pal.faded else pal.muted)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val chevron = iconView(R.drawable.ic_chevron_down, 14, pal.dim)
        metaRow.addView(chevron, LinearLayout.LayoutParams(dp(14), dp(14)).apply { leftMargin = dp(6) })
        mid.addView(metaRow, lpMatchWrap(top = dp(4)))

        if (l.isJoint) {
            val jRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = pal.box(
                    pal.accentAlpha(if (isPast) 0x10 else if (pal.light) 0x16 else 0x1E),
                    pal.accentAlpha(if (isPast) 0x28 else 0x55),
                    10f,
                    density
                )
                setPadding(dp(8), dp(4), dp(9), dp(4))
            }
            jRow.addView(iconView(R.drawable.ic_users, 12, if (isPast) pal.dim else pal.accent))
            jRow.addView(TextView(this).apply {
                text = l.jointLabel()
                textSize = 11.5f
                setTextColor(if (isPast) pal.dim else pal.accent)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setPadding(dp(5), 0, 0, 0)
            })
            mid.addView(jRow, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) })
        }

        // Если к паре прикреплена заметка — показываем её аккуратной строкой
        val noteText = Repo.note(this, dateIso, l.n, group)
        if (noteText.isNotBlank()) {
            val nRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = pal.pillBg(density)
                setPadding(dp(8), dp(4), dp(9), dp(4))
            }
            nRow.addView(iconView(R.drawable.ic_edit, 11, pal.accent))
            nRow.addView(TextView(this).apply {
                text = noteText
                textSize = 11.5f
                setTextColor(pal.accent)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setPadding(dp(5), 0, 0, 0)
            })
            mid.addView(nRow, lpMatchWrap(top = dp(6)))
        }

        top.addView(mid, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(top)

        if (isNow && liveStatus != null && liveStatus.progress >= 0) {
            val progWrap = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(10), 0, dp(2))
            }
            progWrap.addView(View(this).apply {
                setBackgroundColor(pal.divider)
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
            setBackgroundColor(pal.divider)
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
            setTextColor(if (isNow || isNext) pal.accent else pal.muted)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        l.times.forEachIndexed { idx, slot ->
            val partName = if (l.times.size > 1) "${idx + 1}-я половина" else "Занятие целиком"
            details.addView(TextView(this).apply {
                text = "$partName:  $slot"
                textSize = 12f
                setTextColor(pal.text2)
                setPadding(0, dp(3), 0, 0)
            })
        }
        if (l.isJoint) {
            val allGrps = (l.jointGroups + group).distinct().sorted()
            details.addView(TextView(this).apply {
                text = "Совмещённая пара (${allGrps.size} гр.):  ${allGrps.joinToString(", ")}"
                textSize = 12f
                setTextColor(pal.accent)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setPadding(0, dp(4), 0, 0)
            })
        }
        if (dateIso != null) {
            val noteBtn = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = pal.ripple(pal.box(pal.badgeBg, pal.border, 10f, density))
                setPadding(dp(10), dp(6), dp(12), dp(6))
                isClickable = true
                isFocusable = true
            }
            noteBtn.addView(iconView(R.drawable.ic_edit, 13, pal.accent))
            noteBtn.addView(TextView(this).apply {
                text = if (noteText.isBlank()) "Добавить заметку / домашку" else "Изменить заметку"
                textSize = 12f
                setTextColor(pal.text)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setPadding(dp(6), 0, 0, 0)
            })
            attachPressScale(noteBtn)
            noteBtn.setOnClickListener { showNoteDialog(dateIso, l, group) }
            details.addView(noteBtn, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(9) })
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

    private fun buildEmptyCard(msg: String): View {
        val fill = if (CustomBg.hasActiveAppBackdrop(this)) pal.surfaceSoft else pal.surface
        // Пустое состояние: иконка + понятный заголовок + подсказка, что делать дальше (flutter-ui-essentials)
        val hint = if (mainSection == 0) "Потяните вниз, чтобы обновить, или выберите другой день" else ""
        return UiKit.buildEmptyState(this, pal, fill, R.drawable.ic_calendar, msg.orPlaceholder("Здесь пока пусто"), hint)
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
        val chipViews = ArrayList<TextView>(names.size)
        val bellsBody = FrameLayout(this)

        fun styleChips() {
            chipViews.forEachIndexed { idx, tv ->
                val on = idx == selectedBellGroup
                tv.setTextColor(if (on) pal.onAccent else pal.text2)
                tv.background = if (on) pal.grad(14f, density, diag = true)
                else pal.ripple(pal.box(pal.surfaceSoft, pal.borderSoft, 14f, density))
            }
        }

        fun buildBellsContent(groupIdx: Int): View {
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
            col.addView(TextView(this).apply {
                text = subs[groupIdx]
                textSize = 12.5f
                setTextColor(pal.muted)
            }, lpMatchWrap(bottom = dp(12)))

            val slots = when (groupIdx) {
                1 -> Repo.BELLS_TUESDAY
                2 -> Repo.BELLS_SHORT
                else -> Repo.BELLS_REGULAR
            }

            for (s in slots) {
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = pal.box(pal.surfaceSoft, pal.border, 16f, density)
                    setPadding(dp(12), dp(11), dp(14), dp(11))
                }
                card.addView(TextView(this).apply {
                    text = s.n.toString()
                    textSize = 14f
                    gravity = Gravity.CENTER
                    setTextColor(pal.accent)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    background = pal.box(pal.badgeBg, pal.border, 10f, density)
                }, LinearLayout.LayoutParams(dp(34), dp(34)))

                val timesRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                s.times.forEachIndexed { idx, slotTime ->
                    timesRow.addView(TextView(this).apply {
                        text = slotTime
                        textSize = 13.5f
                        setTextColor(pal.text)
                        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                        background = pal.box(pal.badgeBg, pal.border, 10f, density)
                        setPadding(dp(9), dp(5), dp(9), dp(5))
                    }, LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { if (idx > 0) leftMargin = dp(8) })
                }
                card.addView(timesRow, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    leftMargin = dp(12)
                })
                col.addView(card, lpMatchWrap(bottom = dp(6)))

                if (s.breakAfter != null) {
                    val brk = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER
                        background = if (s.isBigBreak) pal.pillBg(density)
                        else pal.box(pal.surfaceSoft, pal.borderSoft, 14f, density)
                        setPadding(dp(12), dp(if (s.isBigBreak) 7 else 5), dp(12), dp(if (s.isBigBreak) 7 else 5))
                    }
                    brk.addView(iconView(
                        if (s.isBigBreak) R.drawable.ic_coffee else R.drawable.ic_clock,
                        if (s.isBigBreak) 13 else 11,
                        if (s.isBigBreak) pal.accent else pal.muted
                    ))
                    brk.addView(TextView(this).apply {
                        text = s.breakAfter
                        textSize = if (s.isBigBreak) 12f else 11.5f
                        setTextColor(if (s.isBigBreak) pal.accent else pal.muted)
                        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                        setPadding(dp(6), 0, 0, 0)
                    })
                    col.addView(brk, lpMatchWrap(bottom = dp(8)))
                }
            }
            return col
        }

        names.forEachIndexed { i, title ->
            val chip = TextView(this).apply {
                text = title
                textSize = 13f
                gravity = Gravity.CENTER
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setPadding(dp(12), dp(10), dp(12), dp(10))
                minHeight = dp(46)
                isClickable = true
                isFocusable = true
            }
            attachPressScale(chip)
            chip.setOnClickListener {
                if (selectedBellGroup != i) {
                    haptic(chip)
                    val dir = if (i > selectedBellGroup) 1 else -1
                    selectedBellGroup = i
                    styleChips()
                    val nextBody = buildBellsContent(selectedBellGroup)
                    bellsBody.removeAllViews()
                    bellsBody.addView(nextBody)
                    nextBody.alpha = 0f
                    nextBody.translationX = dp(18 * dir).toFloat()
                    nextBody.animate()
                        .alpha(1f)
                        .translationX(0f)
                        .setDuration(200L)
                        .setInterpolator(DecelerateInterpolator(1.8f))
                        .start()
                }
            }
            chipViews.add(chip)
            chipsRow.addView(chip, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (i < names.lastIndex) rightMargin = dp(8)
            })
        }
        styleChips()
        root.addView(chipsRow, lpMatchWrap(bottom = dp(10)))

        bellsBody.addView(buildBellsContent(selectedBellGroup))
        root.addView(bellsBody, lpMatchWrap())
        return root
    }

    // =========================================================================
    // ВКЛАДКА 3: ВИДЖЕТ (ТОЛЬКО ПРЕВЬЮ И ПАРАМЕТРЫ ВИДЖЕТА)
    // =========================================================================

    private fun buildWidgetTab(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = lpMatchWrap()
        }

        // Живое превью виджета
        val backdrop = FrameLayout(this).apply {
            setBackgroundResource(R.drawable.preview_backdrop)
            setPadding(dp(14), dp(14), dp(14), dp(14))
            elevation = dp(5).toFloat()
        }
        val previewBox = FrameLayout(this)
        backdrop.addView(previewBox, lpMatchWrap())
        root.addView(backdrop, lpMatchWrap(bottom = dp(14)))

        fun rebuildPreview() {
            previewBox.removeAllViews()
            previewBox.addView(buildLiveWidgetPreview())
        }
        rebuildPreview()

        // Кнопка «Добавить виджет на экран»
        val pinBtn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = pal.ripple(pal.grad(16f, density))
            setPadding(dp(16), dp(13), dp(16), dp(13))
            elevation = dp(5).toFloat()
            isClickable = true
            isFocusable = true
        }
        pinBtn.addView(iconView(R.drawable.ic_plus, 18, pal.onAccent))
        pinBtn.addView(TextView(this).apply {
            text = "Добавить виджет на экран"
            textSize = 15f
            setTextColor(pal.onAccent)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(8), 0, 0, 0)
        })
        attachPressScale(pinBtn)
        pinBtn.setOnClickListener { requestPinWidget() }
        root.addView(pinBtn, lpMatchWrap(bottom = dp(10)))

        // #81: Компактный виджет «До звонка» (2×1 / 2×2)
        val bellCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = pal.ripple(pal.box(
                if (CustomBg.hasActiveAppBackdrop(this@MainActivity)) pal.surfaceSoft else pal.surface,
                pal.border,
                16f,
                density
            ))
            setPadding(dp(14), dp(12), dp(12), dp(12))
            isClickable = true
            isFocusable = true
        }
        bellCard.addView(iconView(R.drawable.ic_clock, 20, pal.accent))
        val bellInfo = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(11), 0, dp(8), 0)
        }
        bellInfo.addView(TextView(this).apply {
            text = "Виджет «До звонка» (2×1 / 2×2)"
            textSize = 13.5f
            setTextColor(pal.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        })
        bellInfo.addView(TextView(this).apply {
            text = "Крупные минуты до конца пары, шкала и кабинет"
            textSize = 11.5f
            setTextColor(pal.muted)
        })
        bellCard.addView(bellInfo, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        bellCard.addView(TextView(this).apply {
            text = "Добавить"
            textSize = 12f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(pal.accent)
            background = pal.box(pal.accentAlpha(if (pal.light) 0x16 else 0x22), pal.accentAlpha(0x52), 10f, density)
            setPadding(dp(10), dp(6), dp(10), dp(6))
        })
        attachPressScale(bellCard)
        bellCard.setOnClickListener { haptic(it); requestPinBellWidget() }
        root.addView(bellCard, lpMatchWrap(bottom = dp(14)))

        // Карточка параметров виджета
        val panelFill = if (CustomBg.hasActiveAppBackdrop(this)) pal.surfaceSoft else pal.surface
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = pal.box(panelFill, pal.border, 18f, density)
            setPadding(dp(16), dp(16), dp(16), dp(16))
            elevation = dp(3).toFloat()
        }

        // Плотность фона виджета
        val alphaVal = TextView(this).apply {
            text = "${Repo.bgAlpha(context)}%"
            textSize = 13f
            setTextColor(pal.accent)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        panel.addView(settingHeader("Плотность фона", alphaVal), lpMatchWrap(bottom = dp(6)))
        panel.addView(styledSeekBar(maxVal = 65, curVal = Repo.bgAlpha(this) - 35) { p, done ->
            val pct = 35 + p
            alphaVal.text = "$pct%"
            Repo.setBgAlpha(this, pct)
            rebuildPreview()
            if (done) ScheduleWidget.draw(this)
        }, lpMatchWrap(bottom = dp(14)))

        // Размер текста виджета
        val scaleNames = arrayOf("Компактный", "Обычный", "Крупный")
        val scaleVal = TextView(this).apply {
            text = scaleNames[Repo.textScale(context)]
            textSize = 13f
            setTextColor(pal.accent)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        panel.addView(settingHeader("Размер текста", scaleVal), lpMatchWrap(bottom = dp(6)))
        panel.addView(styledSeekBar(maxVal = 2, curVal = Repo.textScale(this)) { p, done ->
            scaleVal.text = scaleNames[p]
            Repo.setTextScale(this, p)
            rebuildPreview()
            if (done) ScheduleWidget.draw(this)
        }, lpMatchWrap(bottom = dp(14)))

        // Показывать преподавателя
        panel.addView(switchRow("Показывать преподавателя", Repo.showTeacher(this)) { checked ->
            Repo.setShowTeacher(this, checked)
            rebuildPreview()
            ScheduleWidget.draw(this)
        }, lpMatchWrap())

        root.addView(panel, lpMatchWrap(bottom = dp(10)))

        root.addView(TextView(this).apply {
            text = "На рабочем столе виджет можно уменьшить вплоть до компактной полоски 4×1"
            textSize = 12f
            setTextColor(pal.muted)
            gravity = Gravity.CENTER
        }, lpMatchWrap())

        return root
    }

    // =========================================================================
    // ВКЛАДКА 4: НАСТРОЙКИ (ОФОРМЛЕНИЕ, УВЕДОМЛЕНИЯ, ОБНОВЛЕНИЯ)
    // =========================================================================

    private fun buildSettingsTab(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = lpMatchWrap()
        }

        // 0. КАРТОЧКА: ПОДДЕРЖКА (ИИ + личные обращения разработчику)
        root.addView(supportUi.buildPanel(), lpMatchWrap(bottom = dp(12)))

        // 1. КАРТОЧКА: ОФОРМЛЕНИЕ (Готовые стили + Тема + Акцент + Свой фон + Иконка)
        val panelFill = if (CustomBg.hasActiveAppBackdrop(this)) pal.surfaceSoft else pal.surface
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = pal.box(panelFill, pal.border, 18f, density)
            setPadding(dp(16), dp(15), dp(16), dp(16))
            elevation = dp(3).toFloat()
        }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(iconView(R.drawable.ic_sparkles, 16, pal.accent))
        head.addView(TextView(this).apply {
            text = "Оформление"
            textSize = 14.5f
            setTextColor(pal.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(8), 0, 0, 0)
        })
        panel.addView(head, lpMatchWrap(bottom = dp(10)))

        // Дизайнерские пресеты в 1 тап
        panel.addView(TextView(this).apply {
            text = "Готовые стили"
            textSize = 12.5f
            setTextColor(pal.muted)
        }, lpMatchWrap(bottom = dp(8)))

        val curPreset = Repo.bgPreset(this)
        val hsvPresets = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
            setPadding(dp(2), dp(2), dp(2), dp(2))
        }
        val pRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }

        fun addPresetChip(id: String, name: String, bgDr: android.graphics.drawable.Drawable, dotCol: Int, txtCol: Int, onPick: () -> Unit) {
            val active = curPreset == id
            val chip = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = bgDr
                setPadding(dp(10), dp(8), dp(11), dp(8))
                isClickable = true
                isFocusable = true
            }
            chip.addView(View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(dotCol)
                }
            }, LinearLayout.LayoutParams(dp(10), dp(10)).apply { rightMargin = dp(6) })
            chip.addView(TextView(this).apply {
                text = name
                textSize = 12f
                setTextColor(txtCol)
                typeface = Typeface.create("sans-serif-medium", if (active) Typeface.BOLD else Typeface.NORMAL)
            })
            attachPressScale(chip)
            chip.setOnClickListener {
                haptic(it)
                onPick()
            }
            pRow.addView(chip, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { rightMargin = dp(8) })
        }

        // «Стандарт» (сброс доп. стиля и живого фона обратно к активной «Теме оформления»)
        addPresetChip(
            id = "", name = "Стандарт",
            bgDr = pal.box(pal.badgeBg, if (curPreset.isEmpty() && Repo.liveBg(this).isEmpty()) pal.accent else pal.border, 12f, density),
            dotCol = pal.accent, txtCol = pal.text
        ) {
            Repo.setBgPreset(this, "")
            Repo.setLiveBg(this, "")
            if (Repo.lightTheme(this)) {
                Repo.setCustomAccent(this, Color.parseColor("#0284C7"))
            } else {
                Repo.setAccentIdx(this, 4)
            }
            applyChromeTheme()
            renderCurrentTab(animate = false)
            ScheduleWidget.draw(this)
        }
        for (pr in CustomBg.DESIGN_PRESETS) {
            val active = curPreset == pr.id
            val chipCols = if (pal.light && !pr.light) {
                when (pr.id) {
                    "liquid_glass" -> intArrayOf(Color.parseColor("#EFF6FF"), Color.parseColor("#DBEAFE"), Color.parseColor("#EEF2FF"))
                    "cyberpunk" -> intArrayOf(Color.parseColor("#ECFEFF"), Color.parseColor("#F5F3FF"), Color.parseColor("#FDF4FF"))
                    "crimson" -> intArrayOf(Color.parseColor("#FFF1F2"), Color.parseColor("#FFE4E6"), Color.parseColor("#FFF7ED"))
                    "matrix" -> intArrayOf(Color.parseColor("#ECFDF5"), Color.parseColor("#D1FAE5"), Color.parseColor("#ECFEFF"))
                    "sakura" -> intArrayOf(Color.parseColor("#FDF2F8"), Color.parseColor("#FCE7F3"), Color.parseColor("#F5F3FF"))
                    else -> intArrayOf(Color.parseColor("#F4F8FF"), Color.parseColor("#EEF2FF"), Color.parseColor("#F8FAFC"))
                }
            } else {
                intArrayOf(pr.bgTop, pr.bgMid, pr.bgBot)
            }
            val grad = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                chipCols
            ).apply {
                cornerRadius = 12f * density
                setStroke(
                    dp(if (active) 2 else 1),
                    if (active) Color.parseColor(pr.accentHex) else pal.border
                )
            }
            addPresetChip(
                id = pr.id, name = pr.name, bgDr = grad,
                dotCol = Color.parseColor(pr.accentHex),
                txtCol = if (pal.light || pr.light) Color.parseColor("#0F172A") else Color.parseColor("#F1F5F9")
            ) {
                // Выбор готового стиля НЕ меняет выбранную пользователем «Тему оформления» (тёмная/светлая/система/время).
                Repo.setCustomAccent(this, Color.parseColor(pr.accentHex))
                Repo.setBgPreset(this, pr.id)
                Repo.setLiveBg(this, "")
                applyChromeTheme()
                renderCurrentTab(animate = false)
                ScheduleWidget.draw(this)
            }
        }
        hsvPresets.addView(pRow)
        panel.addView(hsvPresets, lpMatchWrap(bottom = dp(14)))

        // Живые анимированные фоны (сетка 3×2)
        panel.addView(TextView(this).apply {
            text = "Живой фон"
            textSize = 12.5f
            setTextColor(pal.muted)
        }, lpMatchWrap(bottom = dp(8)))

        val curLive = Repo.liveBg(this)
        val liveChoices = listOf(
            LiveBgSpec("", "Выкл", pal.badgeBg, pal.muted)
        ) + CustomBg.LIVE_BGS
        for (rowIdx in 0 until 2) {
            val lRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (colIdx in 0 until 3) {
                val item = liveChoices.getOrNull(rowIdx * 3 + colIdx) ?: continue
                val active = curLive == item.id
                val chip = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = 12f * density
                        setColor(if (item.id.isEmpty()) pal.badgeBg else item.chipColor)
                        setStroke(dp(if (active) 2 else 1), if (active) item.dotColor else pal.border)
                    }
                    setPadding(dp(6), dp(9), dp(6), dp(9))
                    isClickable = true
                    isFocusable = true
                }
                chip.addView(View(this).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(item.dotColor)
                    }
                }, LinearLayout.LayoutParams(dp(8), dp(8)).apply { rightMargin = dp(5) })
                chip.addView(TextView(this).apply {
                    text = item.name
                    textSize = 11.5f
                    isSingleLine = true
                    ellipsize = TextUtils.TruncateAt.END
                    setTextColor(if (item.id.isEmpty()) pal.text else Color.parseColor("#F1F5F9"))
                    typeface = Typeface.create("sans-serif-medium", if (active) Typeface.BOLD else Typeface.NORMAL)
                })
                attachPressScale(chip)
                chip.setOnClickListener {
                    haptic(it)
                    if (Repo.liveBg(this) != item.id) {
                        Repo.setLiveBg(this, item.id)
                        if (item.id.isNotEmpty()) {
                            Repo.setBgPreset(this, "")
                        }
                        applyChromeTheme()
                        renderCurrentTab(animate = false)
                        ScheduleWidget.draw(this)
                    }
                }
                lRow.addView(chip, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (colIdx < 2) rightMargin = dp(7)
                })
            }
            panel.addView(lRow, lpMatchWrap(bottom = if (rowIdx == 0) dp(7) else dp(14)))
        }

        // Режим темы (2×2): Тёмная, Светлая, Как в системе, По времени
        panel.addView(TextView(this).apply {
            text = "Тема оформления"
            textSize = 12.5f
            setTextColor(pal.muted)
        }, lpMatchWrap(bottom = dp(8)))

        val curThemeMode = Repo.themeMode(this)
        val themeModes = listOf(
            Triple(Repo.THEME_DARK, "Тёмная", R.drawable.ic_moon),
            Triple(Repo.THEME_LIGHT, "Светлая", R.drawable.ic_sun),
            Triple(Repo.THEME_SYSTEM, "Как в системе", R.drawable.ic_sliders),
            Triple(Repo.THEME_TIME, "По времени", R.drawable.ic_clock)
        )
        for (rIdx in 0 until 2) {
            val mRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (cIdx in 0 until 2) {
                val (mId, mTitle, mIcon) = themeModes[rIdx * 2 + cIdx]
                val on = curThemeMode == mId
                val b = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                    background = if (on) pal.grad(12f, density) else pal.box(pal.badgeBg, pal.border, 12f, density)
                    setPadding(dp(8), dp(9), dp(8), dp(9))
                    isClickable = true
                    isFocusable = true
                }
                b.addView(iconView(mIcon, 14, if (on) pal.onAccent else pal.muted))
                b.addView(TextView(this).apply {
                    text = mTitle
                    textSize = 12.5f
                    isSingleLine = true
                    setTextColor(if (on) pal.onAccent else pal.text2)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    setPadding(dp(6), 0, 0, 0)
                })
                attachPressScale(b)
                b.setOnClickListener {
                    haptic(it)
                    if (Repo.themeMode(this) != mId) {
                        Repo.setThemeMode(this, mId)
                        // Если выбран «Стандарт» без стиля/живого фона, мягко подбираем базовый акцент темы.
                        if (Repo.bgPreset(this).isEmpty() && Repo.liveBg(this).isEmpty()) {
                            if (mId == Repo.THEME_LIGHT || (mId != Repo.THEME_DARK && Repo.lightTheme(this) && Repo.accentIdx(this) == 4)) {
                                Repo.setCustomAccent(this, Color.parseColor("#0284C7"))
                            } else if (mId == Repo.THEME_DARK) {
                                Repo.setAccentIdx(this, 4)
                            }
                        }
                        applyChromeTheme()
                        renderCurrentTab(animate = false)
                        ScheduleWidget.draw(this)
                    }
                }
                mRow.addView(b, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (cIdx == 0) rightMargin = dp(8)
                })
            }
            panel.addView(mRow, lpMatchWrap(bottom = if (rIdx == 0) dp(7) else dp(6)))
        }

        val themeHint = when (curThemeMode) {
            Repo.THEME_SYSTEM -> "Подстраивается под телефон · сейчас ${if (pal.light) "светлая" else "тёмная"}"
            Repo.THEME_TIME -> "Днём (7:00–20:00) светлая, вечером тёмная · сейчас ${if (pal.light) "светлая" else "тёмная"}"
            else -> null
        }
        if (themeHint != null) {
            panel.addView(TextView(this).apply {
                text = themeHint
                textSize = 11.5f
                setTextColor(pal.muted)
            }, lpMatchWrap(bottom = dp(12)))
        } else {
            panel.addView(View(this), lpMatchWrap(bottom = dp(8)))
        }

        panel.addView(TextView(this).apply {
            text = "Акцентный цвет"
            textSize = 13.5f
            setTextColor(pal.text2)
        }, lpMatchWrap(bottom = dp(10)))

        val swatchesRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        Theme.ACCENTS.forEachIndexed { i, spec ->
            val on = i == pal.accentIdx
            val swatch = FrameLayout(this).apply {
                background = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(spec.primary, spec.secondary)
                ).apply {
                    shape = GradientDrawable.OVAL
                    if (on) setStroke(dp(3), pal.text)
                }
                isClickable = true
                isFocusable = true
                contentDescription = spec.name
            }
            attachPressScale(swatch)
            swatch.setOnClickListener {
                haptic(it)
                if (Repo.accentIdx(this) != i) {
                    Repo.setAccentIdx(this, i)
                    applyChromeTheme()
                    renderCurrentTab(animate = false)
                    ScheduleWidget.draw(this)
                }
            }
            swatchesRow.addView(swatch, LinearLayout.LayoutParams(dp(32), dp(32)).apply {
                rightMargin = dp(10)
            })
        }
        val isCustom = pal.accentIdx == -1
        val customBtn = FrameLayout(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                if (isCustom) intArrayOf(pal.accentRaw, pal.accent2)
                else intArrayOf(
                    Color.parseColor("#EF4444"),
                    Color.parseColor("#F59E0B"),
                    Color.parseColor("#10B981"),
                    Color.parseColor("#38BDF8"),
                    Color.parseColor("#A855F7")
                )
            ).apply {
                shape = GradientDrawable.OVAL
                if (isCustom) setStroke(dp(3), pal.text)
            }
            isClickable = true
            isFocusable = true
            contentDescription = "Свой цвет (палитра)"
            addView(iconView(R.drawable.ic_plus, 15, if (isCustom) pal.onAccent else Color.WHITE).apply {
                layoutParams = FrameLayout.LayoutParams(dp(15), dp(15), Gravity.CENTER)
            })
        }
        attachPressScale(customBtn)
        customBtn.setOnClickListener { showCustomColorDialog() }
        swatchesRow.addView(customBtn, LinearLayout.LayoutParams(dp(32), dp(32)))

        swatchesRow.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        val palLbl = TextView(this).apply {
            text = "Палитра"
            textSize = 12f
            setTextColor(pal.accent)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            background = pal.pillBg(density)
            setPadding(dp(10), dp(5), dp(10), dp(5))
            isClickable = true
            isFocusable = true
        }
        attachPressScale(palLbl)
        palLbl.setOnClickListener { showCustomColorDialog() }
        swatchesRow.addView(palLbl)

        panel.addView(swatchesRow, lpMatchWrap())

        // Свой фон (фото из галереи с размытием и затемнением)
        panel.addView(hairline(), lpMatchWrap(top = dp(14), bottom = dp(12)))
        val hasBg = CustomBg.hasPhoto(this)
        val bgHead = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        bgHead.addView(iconView(R.drawable.ic_image, 15, pal.accent))
        bgHead.addView(TextView(this).apply {
            text = "Фоновое фото"
            textSize = 13.5f
            setTextColor(pal.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(7), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        var thumbView: ImageView? = null
        if (hasBg) {
            val thumbBmp = CustomBg.renderThumbnail(this, pal.light)
            if (thumbBmp != null) {
                thumbView = ImageView(this).apply {
                    setImageBitmap(thumbBmp)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                }
                bgHead.addView(thumbView, LinearLayout.LayoutParams(dp(44), dp(28)))
            }
        }
        panel.addView(bgHead, lpMatchWrap(bottom = dp(10)))

        val bgBtns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val pickBtn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = pal.ripple(if (hasBg) pal.box(pal.badgeBg, pal.border, 12f, density) else pal.nextCardBg(density))
            setPadding(dp(10), dp(10), dp(10), dp(10))
            isClickable = true
            isFocusable = true
        }
        pickBtn.addView(iconView(R.drawable.ic_image, 15, pal.accent))
        pickBtn.addView(TextView(this).apply {
            text = if (hasBg) "Заменить фото" else "Выбрать фото из галереи"
            textSize = 13f
            setTextColor(pal.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(7), 0, 0, 0)
        })
        attachPressScale(pickBtn)
        pickBtn.setOnClickListener { pickBackgroundPhoto() }
        bgBtns.addView(pickBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, if (hasBg) 1.35f else 1f))

        if (hasBg) {
            val clearBtn = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                background = pal.ripple(pal.box(pal.badgeBg, pal.border, 12f, density))
                setPadding(dp(10), dp(10), dp(10), dp(10))
                isClickable = true
                isFocusable = true
            }
            clearBtn.addView(iconView(R.drawable.ic_trash, 14, pal.muted))
            clearBtn.addView(TextView(this).apply {
                text = "Сбросить"
                textSize = 12.5f
                setTextColor(pal.muted)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setPadding(dp(5), 0, 0, 0)
            })
            attachPressScale(clearBtn)
            clearBtn.setOnClickListener {
                CustomBg.clear(this)
                applyCustomAppBackground()
                renderCurrentTab(animate = false)
                ScheduleWidget.draw(this)
                Toast.makeText(this, "Фон сброшен", Toast.LENGTH_SHORT).show()
            }
            bgBtns.addView(clearBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.9f).apply {
                leftMargin = dp(8)
            })
        }
        panel.addView(bgBtns, lpMatchWrap(bottom = if (hasBg) dp(12) else 0))

        if (hasBg) {
            panel.addView(switchRow("Фон в приложении", Repo.bgApplyApp(this)) { on ->
                Repo.setBgApplyApp(this, on)
                applyCustomAppBackground()
                renderCurrentTab(animate = false)
            }, lpMatchWrap(bottom = dp(8)))

            panel.addView(switchRow("Фон в виджете", Repo.bgApplyWidget(this)) { on ->
                Repo.setBgApplyWidget(this, on)
                ScheduleWidget.draw(this)
            }, lpMatchWrap(bottom = dp(10)))

            val blurVal = TextView(this).apply {
                text = "${Repo.bgBlur(context)}"
                textSize = 13f
                setTextColor(pal.accent)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            }
            panel.addView(settingHeader("Размытие фона", blurVal), lpMatchWrap(bottom = dp(4)))
            panel.addView(styledSeekBar(maxVal = 25, curVal = Repo.bgBlur(this)) { p, done ->
                blurVal.text = "$p"
                Repo.setBgBlur(this, p)
                if (done) {
                    applyCustomAppBackground()
                    CustomBg.renderThumbnail(this, pal.light)?.let { thumbView?.setImageBitmap(it) }
                    ScheduleWidget.draw(this)
                }
            }, lpMatchWrap(bottom = dp(10)))

            val dimVal = TextView(this).apply {
                text = "${Repo.bgDim(context)}%"
                textSize = 13f
                setTextColor(pal.accent)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            }
            panel.addView(settingHeader("Затемнение", dimVal), lpMatchWrap(bottom = dp(4)))
            panel.addView(styledSeekBar(maxVal = 70, curVal = Repo.bgDim(this) - 15) { p, done ->
                val pct = 15 + p
                dimVal.text = "$pct%"
                Repo.setBgDim(this, pct)
                if (done) {
                    applyCustomAppBackground()
                    CustomBg.renderThumbnail(this, pal.light)?.let { thumbView?.setImageBitmap(it) }
                    ScheduleWidget.draw(this)
                }
            }, lpMatchWrap())
        }

        // Смена иконки приложения на рабочем столе (5 вариантов)
        panel.addView(hairline(), lpMatchWrap(top = dp(14), bottom = dp(12)))
        panel.addView(TextView(this).apply {
            text = "Иконка приложения"
            textSize = 13.5f
            setTextColor(pal.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }, lpMatchWrap(bottom = dp(10)))

        val curIcon = Repo.appIconId(this)
        val iconsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        CustomBg.APP_ICONS.forEachIndexed { idx, spec ->
            val on = curIcon == spec.id
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                isClickable = true
                isFocusable = true
            }
            val box = FrameLayout(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 15f * density
                    setColor(spec.bgColor)
                    setStroke(dp(if (on) 2 else 1), if (on) pal.accent else pal.border)
                }
                addView(ImageView(this@MainActivity).apply {
                    setImageResource(spec.fgRes)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            }
            col.addView(box, LinearLayout.LayoutParams(dp(48), dp(48)))
            col.addView(TextView(this).apply {
                text = spec.name
                textSize = 10.5f
                gravity = Gravity.CENTER
                setTextColor(if (on) pal.accent else pal.muted)
                typeface = Typeface.create("sans-serif-medium", if (on) Typeface.BOLD else Typeface.NORMAL)
                setPadding(0, dp(5), 0, 0)
            })
            attachPressScale(col)
            col.setOnClickListener {
                haptic(it)
                if (Repo.appIconId(this) != spec.id) {
                    if (CustomBg.switchAppIcon(this, spec.id)) {
                        Toast.makeText(this, "Иконка «${spec.name}» применена (обновится через пару секунд)", Toast.LENGTH_SHORT).show()
                        renderCurrentTab(animate = false)
                    } else {
                        Toast.makeText(this, "Не удалось сменить иконку", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            iconsRow.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (idx < CustomBg.APP_ICONS.lastIndex) rightMargin = dp(6)
            })
        }
        panel.addView(iconsRow, lpMatchWrap(bottom = dp(12)))

        // Тактильный отклик и салют после последней пары
        panel.addView(hairline(), lpMatchWrap(bottom = dp(10)))
        panel.addView(switchRow("Тактильный отклик (вибро)", Repo.hapticsEnabled(this)) { on ->
            Repo.setHapticsEnabled(this, on)
            if (on) haptic()
        }, lpMatchWrap(bottom = dp(8)))

        val confRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        confRow.addView(TextView(this).apply {
            text = "Салют после последней пары"
            textSize = 13.5f
            setTextColor(pal.text2)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val testConfBtn = TextView(this).apply {
            text = "Тест"
            textSize = 11.5f
            setTextColor(pal.accent)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            background = pal.ripple(pal.pillBg(density))
            setPadding(dp(9), dp(4), dp(9), dp(4))
            isClickable = true
            isFocusable = true
        }
        attachPressScale(testConfBtn)
        testConfBtn.setOnClickListener { fireConfetti() }
        confRow.addView(testConfBtn, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { rightMargin = dp(8) })
        confRow.addView(Switch(this).apply {
            isChecked = Repo.confettiEnabled(this@MainActivity)
            thumbTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(pal.accentRaw, pal.muted)
            )
            trackTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(pal.accentAlpha(0x66), pal.switchOffTrack)
            )
            setOnCheckedChangeListener { _, isChecked ->
                Repo.setConfettiEnabled(this@MainActivity, isChecked)
                if (isChecked) fireConfetti()
            }
        })
        panel.addView(confRow, lpMatchWrap())

        root.addView(panel, lpMatchWrap(bottom = dp(14)))

        // 1.5 КАРТОЧКА: БЕЗОПАСНОСТЬ И ВХОД (PIN / биометрия, по желанию)
        root.addView(
            AppLock.buildSettingsCard(this, pal, panelFill, { v -> haptic(v) }) {
                renderCurrentTab(animate = false)
            },
            lpMatchWrap(bottom = dp(14))
        )

        // 2. КАРТОЧКА: СТАТИСТИКА И QR-КОД ДЛЯ ОДНОГРУППНИКОВ
        root.addView(buildExtrasPanel(), lpMatchWrap(bottom = dp(14)))

        // 3. КАРТОЧКА: УВЕДОМЛЕНИЯ И СВОИ НАПОМИНАНИЯ
        root.addView(buildNotificationsPanel(), lpMatchWrap(bottom = dp(14)))

        // 4. КАРТОЧКА: ОБНОВЛЕНИЯ ПРИЛОЖЕНИЯ
        root.addView(buildUpdatesPanel(), lpMatchWrap())

        // На широком окне — две колонки: поддержка + оформление слева, остальное справа
        if (UiKit.contentWidthDp(this) >= 680) {
            return UiKit.twoColumnSplit(this, root, leftCount = 2, gapDp = 14)
        }
        return root
    }

    private fun buildExtrasPanel(): View {
        val fill = if (CustomBg.hasActiveAppBackdrop(this)) pal.surfaceSoft else pal.surface
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = pal.box(fill, pal.border, 18f, density)
            setPadding(dp(16), dp(15), dp(16), dp(15))
            elevation = dp(3).toFloat()
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }

        fun tile(iconRes: Int, title: String, sub: String, onClick: () -> Unit): View =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = pal.ripple(pal.box(pal.badgeBg, pal.border, 14f, density))
                setPadding(dp(12), dp(12), dp(12), dp(12))
                isClickable = true
                isFocusable = true
                addView(iconView(iconRes, 20, pal.accent))
                addView(TextView(context).apply {
                    text = title
                    textSize = 13.5f
                    setTextColor(pal.text)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    setPadding(0, dp(8), 0, dp(2))
                })
                addView(TextView(context).apply {
                    text = sub
                    textSize = 11.5f
                    setTextColor(pal.muted)
                    maxLines = 2
                })
                attachPressScale(this)
                setOnClickListener { onClick() }
            }

        row.addView(
            tile(R.drawable.ic_chart, "Статистика", "Часы, пары и топ предметов") { haptic(); showStatsDialog() },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) }
        )
        row.addView(
            tile(R.drawable.ic_qr, "QR для группы", "Поделиться с другом") { haptic(); showQrShareDialog() },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        box.addView(row, lpMatchWrap(bottom = dp(8)))

        // Кнопка «Маршрут до колледжа»
        val routeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = pal.ripple(pal.box(pal.badgeBg, pal.border, 14f, density))
            setPadding(dp(12), dp(11), dp(12), dp(11))
            isClickable = true
            isFocusable = true
        }
        routeRow.addView(iconView(R.drawable.ic_navigation, 19, pal.accent))
        val routeCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        routeCol.addView(TextView(this).apply {
            text = "Маршрут до колледжа"
            textSize = 13.5f
            setTextColor(pal.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        })
        routeCol.addView(TextView(this).apply {
            text = COLLEGE_ADDRESS
            textSize = 11.5f
            setTextColor(pal.muted)
            setPadding(0, dp(2), 0, 0)
        })
        routeRow.addView(routeCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            leftMargin = dp(10); rightMargin = dp(6)
        })
        routeRow.addView(iconView(R.drawable.ic_chevron_right, 15, pal.muted))
        attachPressScale(routeRow)
        routeRow.setOnClickListener { haptic(it); showRouteDialog() }
        box.addView(routeRow, lpMatchWrap())
        return box
    }

    /** Модальное окно маршрута до колледжа ЧКПЗ (Яндекс.Карты, 2ГИС, системные карты). */
    private fun showRouteDialog() {
        val (dialog, card) = makeModalDialog(0.75f)
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(iconView(R.drawable.ic_navigation, 19, pal.accent))
        head.addView(TextView(this).apply {
            text = "Маршрут до колледжа"
            textSize = 18f
            setTextColor(pal.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(8), 0, 0, 0)
        })
        card.addView(head, lpMatchWrap(bottom = dp(6)))

        card.addView(TextView(this).apply {
            text = "Политехническое отделение ПАО «ЧКПЗ» · ЮУрГУ\n$COLLEGE_ADDRESS"
            textSize = 13f
            setTextColor(pal.text2)
            setLineSpacing(dp(3).toFloat(), 1f)
        }, lpMatchWrap(bottom = dp(14)))

        fun openUrl(url: String, fallbackGeo: Boolean = false) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                dialog.dismiss()
            } catch (_: Exception) {
                if (fallbackGeo) {
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://yandex.ru/maps/?rtext=~$COLLEGE_LAT,$COLLEGE_LON&rtt=mt")))
                        dialog.dismiss()
                        return
                    } catch (_: Exception) {}
                }
                Toast.makeText(this, "Не удалось открыть карты", Toast.LENGTH_SHORT).show()
            }
        }

        fun mapBtn(title: String, sub: String, primary: Boolean, onClick: () -> Unit): View =
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = if (primary) pal.ripple(pal.grad(14f, density))
                else pal.ripple(pal.box(pal.surface, pal.border, 14f, density))
                setPadding(dp(14), dp(12), dp(14), dp(12))
                isClickable = true
                isFocusable = true
                addView(iconView(R.drawable.ic_map_pin, 17, if (primary) pal.onAccent else pal.accent))
                val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                col.addView(TextView(context).apply {
                    text = title
                    textSize = 14f
                    setTextColor(if (primary) pal.onAccent else pal.text)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                })
                col.addView(TextView(context).apply {
                    text = sub
                    textSize = 11.5f
                    setTextColor(if (primary) pal.onAccent else pal.muted)
                    alpha = if (primary) 0.85f else 1f
                })
                addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    leftMargin = dp(10)
                })
                attachPressScale(this)
                setOnClickListener { haptic(it); onClick() }
            }

        card.addView(
            mapBtn("Яндекс.Карты", "Транспорт, пробки и пеший маршрут", primary = true) {
                openUrl("https://yandex.ru/maps/?rtext=~$COLLEGE_LAT,$COLLEGE_LON&rtt=mt")
            },
            lpMatchWrap(bottom = dp(8))
        )
        card.addView(
            mapBtn("2ГИС", "Остановки, входы и маршруты по Челябинску", primary = false) {
                openUrl("https://2gis.ru/chelyabinsk/directions/points/%7C$COLLEGE_LON%2C$COLLEGE_LAT")
            },
            lpMatchWrap(bottom = dp(8))
        )
        card.addView(
            mapBtn("Другие карты / Навигатор", "Выбрать установленное приложение", primary = false) {
                openUrl("geo:$COLLEGE_LAT,$COLLEGE_LON?q=$COLLEGE_LAT,$COLLEGE_LON(${Uri.encode("Колледж ЧКПЗ")})", fallbackGeo = true)
            },
            lpMatchWrap(bottom = dp(10))
        )

        val copyAddr = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = pal.ripple(pal.box(pal.badgeBg, pal.border, 12f, density))
            setPadding(dp(12), dp(10), dp(12), dp(10))
            isClickable = true
            isFocusable = true
            addView(iconView(R.drawable.ic_copy, 14, pal.accent))
            addView(TextView(context).apply {
                text = "Скопировать адрес"
                textSize = 13f
                setTextColor(pal.text2)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setPadding(dp(6), 0, 0, 0)
            })
        }
        attachPressScale(copyAddr)
        copyAddr.setOnClickListener {
            haptic(it)
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("college_address", COLLEGE_ADDRESS))
            Toast.makeText(this, "Адрес скопирован", Toast.LENGTH_SHORT).show()
        }
        card.addView(copyAddr, lpMatchWrap())
        dialog.show()
    }

    /** Модальное окно офлайн QR-кода для быстрого шаринга с одногруппниками. */
    private fun showQrShareDialog() {
        val (dialog, card) = makeModalDialog(0.86f)
        val grp = Repo.group(this)
        val pwaUrl = "$PWA_BASE_URL?group=${Uri.encode(grp)}"

        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(iconView(R.drawable.ic_qr, 19, pal.accent))
        head.addView(TextView(this).apply {
            text = "Поделиться с группой"
            textSize = 18f
            setTextColor(pal.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(8), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        card.addView(head, lpMatchWrap(bottom = dp(12)))

        // Переключатель ссылки: Веб / iPhone (сразу с группой) или Android APK
        val segRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val btnWeb = TextView(this)
        val btnApk = TextView(this)
        val qrView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        val descTxt = TextView(this).apply {
            textSize = 12.5f
            setTextColor(pal.text2)
            gravity = Gravity.CENTER
        }
        val urlTxt = TextView(this).apply {
            textSize = 11f
            setTextColor(pal.muted)
            gravity = Gravity.CENTER
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.MIDDLE
            background = pal.box(pal.surface, pal.border, 10f, density)
            setPadding(dp(10), dp(7), dp(10), dp(7))
        }

        fun currentUrl() = if (qrModeApk) APK_DOWNLOAD_URL else pwaUrl

        fun updateQrUi() {
            listOf(false to btnWeb, true to btnApk).forEach { (isApk, btn) ->
                val on = qrModeApk == isApk
                btn.text = if (isApk) "Android APK" else "Веб · гр. $grp"
                btn.textSize = 13f
                btn.gravity = Gravity.CENTER
                btn.setTextColor(if (on) pal.onAccent else pal.text2)
                btn.typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                btn.background = if (on) pal.grad(12f, density) else pal.box(pal.surface, pal.border, 12f, density)
                btn.setPadding(dp(8), dp(9), dp(8), dp(9))
                btn.isClickable = true
                btn.isFocusable = true
            }
            val url = currentUrl()
            qrView.setImageBitmap(QrCode.renderBitmap(url, sizePx = dp(220).coerceIn(420, 680)))
            descTxt.text = if (qrModeApk) {
                "Камера откроет прямое скачивание последней версии приложения для Android."
            } else {
                "Откроет веб-расписание на iPhone или Android сразу с выбранной группой $grp."
            }
            urlTxt.text = url
        }

        attachPressScale(btnWeb)
        attachPressScale(btnApk)
        btnWeb.setOnClickListener { if (qrModeApk) { qrModeApk = false; updateQrUi() } }
        btnApk.setOnClickListener { if (!qrModeApk) { qrModeApk = true; updateQrUi() } }
        segRow.addView(btnWeb, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) })
        segRow.addView(btnApk, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(segRow, lpMatchWrap(bottom = dp(14)))

        val qrFrame = FrameLayout(this).apply {
            background = pal.box(Color.WHITE, pal.accentAlpha(0x66), 20f, density)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            elevation = dp(4).toFloat()
        }
        qrFrame.addView(qrView, FrameLayout.LayoutParams(dp(212), dp(212), Gravity.CENTER))
        card.addView(qrFrame, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(12)
        })

        card.addView(descTxt, lpMatchWrap(bottom = dp(10)))
        card.addView(urlTxt, lpMatchWrap(bottom = dp(12)))

        val actRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val copyBtn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = pal.ripple(pal.box(pal.surface, pal.border, 13f, density))
            setPadding(dp(10), dp(11), dp(10), dp(11))
            isClickable = true
            isFocusable = true
        }
        copyBtn.addView(iconView(R.drawable.ic_copy, 15, pal.accent))
        copyBtn.addView(TextView(this).apply {
            text = "Копировать"
            textSize = 13.5f
            setTextColor(pal.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(6), 0, 0, 0)
        })
        attachPressScale(copyBtn)
        copyBtn.setOnClickListener {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("schedule_url", currentUrl()))
            Toast.makeText(this, "Ссылка скопирована", Toast.LENGTH_SHORT).show()
        }

        val shareBtn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = pal.ripple(pal.grad(13f, density))
            setPadding(dp(10), dp(11), dp(10), dp(11))
            isClickable = true
            isFocusable = true
        }
        shareBtn.addView(iconView(R.drawable.ic_share, 15, pal.onAccent))
        shareBtn.addView(TextView(this).apply {
            text = "Отправить"
            textSize = 13.5f
            setTextColor(pal.onAccent)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(6), 0, 0, 0)
        })
        attachPressScale(shareBtn)
        shareBtn.setOnClickListener {
            val msg = if (qrModeApk) {
                "Расписание колледжа ЧКПЗ (Android APK): ${currentUrl()}"
            } else {
                "Расписание группы $grp (колледж ЧКПЗ): ${currentUrl()}"
            }
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, msg)
            }
            startActivity(Intent.createChooser(send, "Поделиться ссылкой"))
        }

        actRow.addView(copyBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) })
        actRow.addView(shareBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.15f))
        card.addView(actRow, lpMatchWrap())

        updateQrUi()
        dialog.show()
    }

    /** Модальное окно статистики учёбы: часы, пары, нагрузка по дням и топ предметов. */
    private fun showStatsDialog() {
        UiKit.hideKeyboard(this)
        val (dialog, card) = makeModalDialog(0.86f)
        val probe = Repo.computeStats(this, 0)
        if (statsPeriod < 0) {
            statsPeriod = if (probe.hasThisWeek) 0 else 2
        }

        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(iconView(R.drawable.ic_chart, 19, pal.accent))
        head.addView(TextView(this).apply {
            text = "Статистика учёбы"
            textSize = 18f
            setTextColor(pal.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(8), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        head.addView(TextView(this).apply {
            text = "гр. ${probe.group}"
            textSize = 11.5f
            setTextColor(pal.accent)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            background = pal.pillBg(density)
            setPadding(dp(8), dp(3), dp(8), dp(3))
        })
        card.addView(head, lpMatchWrap(bottom = dp(10)))

        val periodRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false }
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(body)

        fun fmtHours(mins: Int): String {
            val h = mins / 60
            val m = mins % 60
            return if (m == 0) "$h ч" else "$h ч $m м"
        }

        fun renderStatsBody() {
            periodRow.removeAllViews()
            val s = Repo.computeStats(this, statsPeriod)
            val tabs = listOf(
                Triple(0, "Эта неделя", s.hasThisWeek),
                Triple(1, "Следующая", s.hasNextWeek),
                Triple(2, "Все (${s.allDaysCount} дн.)", true)
            )
            tabs.forEachIndexed { idx, (pId, title, enabled) ->
                val on = statsPeriod == pId
                val chip = TextView(this).apply {
                    text = title
                    textSize = 12f
                    gravity = Gravity.CENTER
                    setTextColor(if (on) pal.onAccent else if (enabled) pal.text2 else pal.dim)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    background = if (on) pal.grad(11f, density) else pal.box(pal.surface, pal.border, 11f, density)
                    setPadding(dp(6), dp(8), dp(6), dp(8))
                    alpha = if (enabled || on) 1f else 0.45f
                    isClickable = enabled
                    isFocusable = enabled
                }
                if (enabled) {
                    attachPressScale(chip)
                    chip.setOnClickListener {
                        if (statsPeriod != pId) {
                            statsPeriod = pId
                            renderStatsBody()
                        }
                    }
                }
                periodRow.addView(chip, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < tabs.lastIndex) rightMargin = dp(6)
                })
            }

            body.removeAllViews()
            if (s.totalLessons == 0) {
                body.addView(TextView(this).apply {
                    text = "За выбранный период занятий не найдено."
                    textSize = 13.5f
                    setTextColor(pal.muted)
                    gravity = Gravity.CENTER
                    setPadding(0, dp(24), 0, dp(24))
                })
                return
            }

            // 1. KPI-сетка 2×2
            fun kpiCard(label: String, value: String, sub: String): View = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = pal.box(pal.surface, pal.border, 14f, density)
                setPadding(dp(11), dp(10), dp(11), dp(10))
                addView(TextView(context).apply {
                    text = label
                    textSize = 11f
                    setTextColor(pal.muted)
                })
                addView(TextView(context).apply {
                    text = value
                    textSize = 17f
                    setTextColor(pal.accent)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    setPadding(0, dp(3), 0, dp(2))
                    isSingleLine = true
                    ellipsize = TextUtils.TruncateAt.END
                })
                addView(TextView(context).apply {
                    text = sub
                    textSize = 11f
                    setTextColor(pal.text2)
                    isSingleLine = true
                    ellipsize = TextUtils.TruncateAt.END
                })
            }

            val rem = (s.totalLessons - s.completedLessons).coerceAtLeast(0)
            val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row1.addView(
                kpiCard("Всего пар", "${s.totalLessons} ${Repo.pairsWord(s.totalLessons)}", "пройдено ${s.completedLessons} · ост. $rem"),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) }
            )
            row1.addView(
                kpiCard("Учебное время", fmtHours(s.studyMinutes), "в колледже ${fmtHours(s.collegeSpanMinutes)}"),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )
            body.addView(row1, lpMatchWrap(bottom = dp(8)))

            val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val busyStr = s.busiestDay?.let { "${Repo.weekdayShort(it.date)}, ${it.date.dayOfMonth}.${"%02d".format(it.date.monthValue)}" } ?: "—"
            val busyVal = s.busiestDay?.let { "${it.lessonsCount} ${Repo.pairsWord(it.lessonsCount)}" } ?: "—"
            val lightStr = s.lightestDay?.let { "${Repo.weekdayShort(it.date)}, ${it.date.dayOfMonth}.${"%02d".format(it.date.monthValue)}" } ?: "—"
            val lightVal = s.lightestDay?.let { "${it.lessonsCount} ${Repo.pairsWord(it.lessonsCount)}" } ?: "—"
            row2.addView(
                kpiCard("Самый плотный день", busyVal, busyStr),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) }
            )
            row2.addView(
                kpiCard("Самый лёгкий день", lightVal, lightStr),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )
            body.addView(row2, lpMatchWrap(bottom = dp(10)))

            // 2. Полоса прогресса «Пройдено за период»
            val pct = (s.completedLessons * 100 / s.totalLessons.coerceAtLeast(1)).coerceIn(0, 100)
            val progCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = pal.box(pal.surface, pal.border, 14f, density)
                setPadding(dp(12), dp(10), dp(12), dp(10))
            }
            progCard.addView(
                buildProgressStrip(pct * 10, "Пройдено $pct%", "${s.completedLessons} из ${s.totalLessons}"),
                lpMatchWrap()
            )
            body.addView(progCard, lpMatchWrap(bottom = dp(12)))

            // 3. Мини-диаграмма нагрузки по дням
            if (s.dayLoads.isNotEmpty()) {
                body.addView(TextView(this).apply {
                    text = "Нагрузка по дням (${s.daysCount} дн.)"
                    textSize = 12.5f
                    setTextColor(pal.text)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                }, lpMatchWrap(bottom = dp(8)))

                val chartBox = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    background = pal.box(pal.surface, pal.border, 14f, density)
                    setPadding(dp(10), dp(10), dp(10), dp(8))
                    gravity = Gravity.BOTTOM
                }
                val maxCnt = s.dayLoads.maxOf { it.lessonsCount }.coerceAtLeast(1)
                val barMaxH = dp(64)
                for (dl in s.dayLoads) {
                    val col = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM
                    }
                    col.addView(TextView(this).apply {
                        text = dl.lessonsCount.toString()
                        textSize = 11f
                        setTextColor(if (dl.isToday) pal.accent else pal.text2)
                        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                        gravity = Gravity.CENTER
                    })
                    val barH = (barMaxH * dl.lessonsCount / maxCnt).coerceAtLeast(dp(10))
                    val bar = View(this).apply {
                        background = when {
                            dl.isToday -> pal.grad(6f, density, diag = true)
                            dl.isPast -> pal.box(pal.accentAlpha(0x55), 0, 6f, density)
                            else -> pal.box(pal.accentAlpha(0xA8), 0, 6f, density)
                        }
                    }
                    col.addView(bar, LinearLayout.LayoutParams(dp(18), barH).apply {
                        topMargin = dp(4); bottomMargin = dp(5)
                    })
                    col.addView(TextView(this).apply {
                        text = Repo.weekdayShort(dl.date)
                        textSize = 10.5f
                        setTextColor(if (dl.isToday) pal.accent else pal.muted)
                        typeface = Typeface.create("sans-serif-medium", if (dl.isToday) Typeface.BOLD else Typeface.NORMAL)
                        gravity = Gravity.CENTER
                    })
                    col.addView(TextView(this).apply {
                        text = dl.date.dayOfMonth.toString()
                        textSize = 9.5f
                        setTextColor(if (dl.isToday) pal.accent else pal.dim)
                        gravity = Gravity.CENTER
                    })
                    chartBox.addView(col, LinearLayout.LayoutParams(dp(36), ViewGroup.LayoutParams.WRAP_CONTENT))
                }
                val hsv = HorizontalScrollView(this).apply {
                    isHorizontalScrollBarEnabled = false
                    addView(chartBox)
                }
                body.addView(hsv, lpMatchWrap(bottom = dp(12)))
            }

            // 4. Топ предметов с полосками
            if (s.topSubjects.isNotEmpty()) {
                body.addView(TextView(this).apply {
                    text = "Предметы"
                    textSize = 12.5f
                    setTextColor(pal.text)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                }, lpMatchWrap(bottom = dp(8)))

                val subjBox = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = pal.box(pal.surface, pal.border, 14f, density)
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                }
                val maxSubj = s.topSubjects.first().count.coerceAtLeast(1)
                val shown = s.topSubjects.take(8)
                shown.forEachIndexed { idx, item ->
                    val r = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                    }
                    r.addView(TextView(this).apply {
                        text = item.subject
                        textSize = 12.5f
                        setTextColor(pal.text)
                        isSingleLine = true
                        ellipsize = TextUtils.TruncateAt.END
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    })
                    r.addView(TextView(this).apply {
                        text = "${item.count} ${Repo.pairsWord(item.count)} · ${fmtHours(item.minutes)}"
                        textSize = 11f
                        setTextColor(pal.accent)
                        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                        setPadding(dp(8), 0, 0, 0)
                    })
                    subjBox.addView(r, lpMatchWrap(bottom = dp(4)))

                    val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                        max = 1000
                        progress = (item.count * 1000 / maxSubj).coerceIn(80, 1000)
                        progressDrawable = pal.progressDrawable(density)
                    }
                    subjBox.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(5)).apply {
                        bottomMargin = if (idx < shown.lastIndex) dp(9) else 0
                    })
                }
                body.addView(subjBox, lpMatchWrap(bottom = dp(12)))
            }

            // 5. Самые частые кабинеты
            if (s.topRooms.isNotEmpty()) {
                body.addView(TextView(this).apply {
                    text = "Частые кабинеты"
                    textSize = 12.5f
                    setTextColor(pal.text)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                }, lpMatchWrap(bottom = dp(7)))

                val hsvRooms = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
                val rRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                for ((room, cnt) in s.topRooms) {
                    rRow.addView(TextView(this).apply {
                        text = "каб. $room  ·  $cnt"
                        textSize = 11.5f
                        setTextColor(pal.accent)
                        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                        background = pal.pillBg(density)
                        setPadding(dp(10), dp(5), dp(10), dp(5))
                    }, LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { rightMargin = dp(6) })
                }
                hsvRooms.addView(rRow)
                body.addView(hsvRooms, lpMatchWrap(bottom = dp(4)))
            }
        }

        card.addView(periodRow, lpMatchWrap(bottom = dp(12)))
        card.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(420)))
        renderStatsBody()
        dialog.show()
    }

    private fun buildNotificationsPanel(): View {
        val fill = if (CustomBg.hasActiveAppBackdrop(this)) pal.surfaceSoft else pal.surface
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = pal.box(fill, pal.border, 18f, density)
            setPadding(dp(16), dp(15), dp(16), dp(15))
            elevation = dp(3).toFloat()
        }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(iconView(R.drawable.ic_bell, 16, pal.accent))
        head.addView(TextView(this).apply {
            text = "Уведомления"
            textSize = 14.5f
            setTextColor(pal.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(8), 0, 0, 0)
        })
        box.addView(head, lpMatchWrap(bottom = dp(12)))

        box.addView(switchRow("Об изменениях расписания", Repo.notifyChanges(this)) { on ->
            Repo.setNotifyChanges(this, on)
            if (on) ensureNotificationPermission()
        }, lpMatchWrap(bottom = dp(10)))

        val remindOn = Repo.remindEnabled(this)
        box.addView(switchRow("Напоминать до начала пары", remindOn) { on ->
            Repo.setRemindEnabled(this, on)
            if (on) ensureNotificationPermission()
            Notifier.scheduleNextReminder(this)
            renderCurrentTab(animate = false)
        }, lpMatchWrap(bottom = if (remindOn) dp(10) else 0))

        if (remindOn) {
            val mins = listOf(5, 10, 15)
            val cur = Repo.remindMinutes(this)
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            mins.forEachIndexed { idx, m ->
                val on = cur == m
                val chip = TextView(this).apply {
                    text = "За $m мин"
                    textSize = 12.5f
                    gravity = Gravity.CENTER
                    setTextColor(if (on) pal.onAccent else pal.text2)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    background = if (on) pal.grad(11f, density) else pal.box(pal.badgeBg, pal.border, 11f, density)
                    setPadding(dp(8), dp(8), dp(8), dp(8))
                    isClickable = true
                    isFocusable = true
                }
                attachPressScale(chip)
                chip.setOnClickListener {
                    Repo.setRemindMinutes(this, m)
                    Notifier.scheduleNextReminder(this)
                    renderCurrentTab(animate = false)
                }
                row.addView(chip, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < mins.lastIndex) rightMargin = dp(8)
                })
            }
            box.addView(row, lpMatchWrap(bottom = dp(12)))
        }

        // Раздел своих напоминаний со скролл-выбором времени и дня
        box.addView(hairline(), lpMatchWrap(top = if (remindOn) 0 else dp(12), bottom = dp(12)))

        val customList = Repo.customReminders(this)
        val today = LocalDate.now()
        for (r in customList) {
            val rRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = pal.box(pal.badgeBg, pal.borderSoft, 12f, density)
                setPadding(dp(11), dp(8), dp(8), dp(8))
            }
            val timeBadge = TextView(this).apply {
                text = "%02d:%02d".format(r.hour, r.minute)
                textSize = 14f
                setTextColor(pal.accent)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            }
            rRow.addView(timeBadge)

            val infoCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val dayLabel = if (r.daily) "Каждый день" else {
                val d = try { LocalDate.parse(r.dateIso) } catch (_: Exception) { null }
                if (d == null) r.dateIso else Repo.relative(d, today)?.replaceFirstChar { it.uppercase() }
                    ?: "${Repo.weekdayShort(d)}, ${d.dayOfMonth}.${"%02d".format(d.monthValue)}"
            }
            infoCol.addView(TextView(this).apply {
                text = r.label.ifBlank { dayLabel }
                textSize = 13f
                setTextColor(pal.text)
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.END
            })
            if (r.label.isNotBlank()) {
                infoCol.addView(TextView(this).apply {
                    text = dayLabel
                    textSize = 11f
                    setTextColor(pal.muted)
                })
            }
            rRow.addView(infoCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = dp(10)
                rightMargin = dp(6)
            })

            val delBtn = FrameLayout(this).apply {
                background = pal.ripple(pal.box(Color.TRANSPARENT, 0, 8f, density))
                isClickable = true
                isFocusable = true
                contentDescription = "Удалить напоминание"
                addView(iconView(R.drawable.ic_trash, 15, pal.muted).apply {
                    layoutParams = FrameLayout.LayoutParams(dp(15), dp(15), Gravity.CENTER)
                })
            }
            delBtn.setOnClickListener {
                Notifier.cancelCustomReminder(this, r.id)
                Repo.deleteCustomReminder(this, r.id)
                renderCurrentTab(animate = false)
            }
            rRow.addView(delBtn, LinearLayout.LayoutParams(dp(30), dp(30)))
            box.addView(rRow, lpMatchWrap(bottom = dp(8)))
        }

        val addRemBtn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = pal.ripple(pal.nextCardBg(density))
            setPadding(dp(12), dp(11), dp(12), dp(11))
            isClickable = true
            isFocusable = true
        }
        addRemBtn.addView(iconView(R.drawable.ic_plus, 16, pal.accent))
        addRemBtn.addView(TextView(this).apply {
            text = "Своё напоминание (время и день)"
            textSize = 13.5f
            setTextColor(pal.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(7), 0, 0, 0)
        })
        attachPressScale(addRemBtn)
        addRemBtn.setOnClickListener { showReminderPickerDialog() }
        box.addView(addRemBtn, lpMatchWrap())
        return box
    }

    /** Диалог кастомной палитры цветов (2D HSV-спектр + красные и неоновые оттенки). */
    private fun showCustomColorDialog() {
        val (dialog, card) = makeModalDialog(0.84f)
        var picked = pal.accentRaw

        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topRow.addView(TextView(this).apply {
            text = "Палитра акцента"
            textSize = 18f
            setTextColor(pal.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val hexBadge = TextView(this).apply {
            text = String.format("#%06X", 0xFFFFFF and picked)
            textSize = 12f
            setTextColor(if (Palette.luminance(picked) > 0.42f) Color.parseColor("#0F172A") else Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(10), dp(5), dp(10), dp(5))
        }
        fun updatePreview(c: Int) {
            picked = c
            val spec = Theme.fromCustomColor(c)
            hexBadge.text = String.format("#%06X", 0xFFFFFF and c)
            hexBadge.setTextColor(if (Palette.luminance(c) > 0.42f) Color.parseColor("#0F172A") else Color.WHITE)
            hexBadge.background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(spec.primary, spec.secondary)
            ).apply { cornerRadius = 99f * density }
        }
        updatePreview(picked)
        topRow.addView(hexBadge)
        card.addView(topRow, lpMatchWrap(bottom = dp(10)))

        val picker = ColorPickerView(this, picked).apply {
            onColorChanged = { c -> updatePreview(c) }
        }
        card.addView(picker, lpMatchWrap(bottom = dp(10)))

        // Быстрые оттенки (красные, алые, розовые, мятные, синие)
        val quickHex = listOf("#EF4444", "#DC2626", "#F43F5E", "#FB7185", "#EC4899", "#F97316", "#10B981", "#06B6D4")
        val quickRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        for (h in quickHex) {
            val col = Color.parseColor(h)
            val dot = View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(col)
                    setStroke(dp(1), pal.border)
                }
                isClickable = true
                isFocusable = true
            }
            attachPressScale(dot)
            dot.setOnClickListener {
                picker.setColor(col)
                updatePreview(col)
            }
            quickRow.addView(dot, LinearLayout.LayoutParams(dp(26), dp(26)).apply {
                leftMargin = dp(4); rightMargin = dp(4)
            })
        }
        card.addView(quickRow, lpMatchWrap(bottom = dp(14)))

        val btns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val cancel = TextView(this).apply {
            text = "Отмена"
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(pal.muted)
            background = pal.box(pal.surface, pal.border, 13f, density)
            setPadding(dp(12), dp(11), dp(12), dp(11))
            isClickable = true
            isFocusable = true
        }
        cancel.setOnClickListener { dialog.dismiss() }
        val apply = TextView(this).apply {
            text = "Применить"
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(pal.onAccent)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            background = pal.grad(13f, density)
            setPadding(dp(14), dp(11), dp(14), dp(11))
            isClickable = true
            isFocusable = true
        }
        attachPressScale(apply)
        apply.setOnClickListener {
            Repo.setCustomAccent(this, picked)
            dialog.dismiss()
            applyChromeTheme()
            renderCurrentTab(animate = false)
            ScheduleWidget.draw(this)
        }
        btns.addView(cancel, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) })
        btns.addView(apply, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.4f))
        card.addView(btns, lpMatchWrap())
        dialog.show()
    }

    /** Диалог напоминания: слева скролл-колёсики часов и минут, справа скролл-колёсико дня. */
    private fun showReminderPickerDialog() {
        val (dialog, card) = makeModalDialog(0.84f)
        val now = java.time.LocalDateTime.now().plusMinutes(10)
        val today = LocalDate.now()

        card.addView(TextView(this).apply {
            text = "Новое напоминание"
            textSize = 18f
            setTextColor(pal.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }, lpMatchWrap(bottom = dp(10)))

        // Подписи над колёсиками
        val labelsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        labelsRow.addView(TextView(this).apply {
            text = "Часы"
            textSize = 11.5f
            gravity = Gravity.CENTER
            setTextColor(pal.muted)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.9f))
        labelsRow.addView(View(this), LinearLayout.LayoutParams(dp(14), 1))
        labelsRow.addView(TextView(this).apply {
            text = "Минуты"
            textSize = 11.5f
            gravity = Gravity.CENTER
            setTextColor(pal.muted)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.9f))
        labelsRow.addView(View(this), LinearLayout.LayoutParams(dp(12), 1))
        labelsRow.addView(TextView(this).apply {
            text = "День"
            textSize = 11.5f
            gravity = Gravity.CENTER
            setTextColor(pal.accent)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.7f))
        card.addView(labelsRow, lpMatchWrap(bottom = dp(6)))

        // Подготовка списка из 30 ближайших дней для правого колёсика
        val dates = (0 until 30).map { today.plusDays(it.toLong()) }
        val dayNames = dates.map { d ->
            when (d) {
                today -> "Сегодня"
                today.plusDays(1) -> "Завтра"
                else -> "${Repo.weekdayShort(d)}, ${d.dayOfMonth} ${Repo.dateText(d, today).substringAfter(' ').take(3)}"
            }
        }.toTypedArray()

        fun makeWheel(minV: Int, maxV: Int, initV: Int, labels: Array<String>? = null): NumberPicker =
            NumberPicker(this).apply {
                minValue = minV
                maxValue = maxV
                value = initV.coerceIn(minV, maxV)
                wrapSelectorWheel = true
                descendantFocusability = NumberPicker.FOCUS_BLOCK_DESCENDANTS
                if (labels != null) displayedValues = labels
                else setFormatter { "%02d".format(it) }
                if (Build.VERSION.SDK_INT >= 29) {
                    textColor = pal.text
                    textSize = (if (labels != null) 15.5f else 19f) * density
                    selectionDividerHeight = dp(1)
                } else {
                    for (i in 0 until childCount) {
                        (getChildAt(i) as? EditText)?.setTextColor(pal.text)
                    }
                }
            }

        val npHour = makeWheel(0, 23, now.hour)
        val npMin = makeWheel(0, 59, now.minute)
        val npDay = makeWheel(0, dayNames.lastIndex, if (now.toLocalDate() != today) 1 else 0, dayNames).apply {
            wrapSelectorWheel = false
        }

        // Рамка с подсветкой центральной строки выбора
        val wheelsBox = FrameLayout(this).apply {
            background = pal.box(pal.surface, pal.border, 16f, density)
            setPadding(dp(8), dp(4), dp(8), dp(4))
        }
        val highlightBand = View(this).apply {
            background = pal.box(pal.accentAlpha(0x1E), pal.accentAlpha(0x45), 10f, density)
        }
        wheelsBox.addView(highlightBand, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(42), Gravity.CENTER_VERTICAL
        ))

        val wheelsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        wheelsRow.addView(npHour, LinearLayout.LayoutParams(0, dp(164), 0.9f))
        wheelsRow.addView(TextView(this).apply {
            text = ":"
            textSize = 22f
            gravity = Gravity.CENTER
            setTextColor(pal.accent)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }, LinearLayout.LayoutParams(dp(14), ViewGroup.LayoutParams.WRAP_CONTENT))
        wheelsRow.addView(npMin, LinearLayout.LayoutParams(0, dp(164), 0.9f))
        wheelsRow.addView(View(this).apply {
            setBackgroundColor(pal.divider)
        }, LinearLayout.LayoutParams(dp(1), dp(110)).apply {
            leftMargin = dp(6); rightMargin = dp(6)
        })
        wheelsRow.addView(npDay, LinearLayout.LayoutParams(0, dp(164), 1.7f))
        wheelsBox.addView(wheelsRow)
        card.addView(wheelsBox, lpMatchWrap(bottom = dp(12)))

        var repeatDaily = false
        card.addView(switchRow("Повторять каждый день", false) { on ->
            repeatDaily = on
            npDay.alpha = if (on) 0.35f else 1f
            npDay.isEnabled = !on
        }, lpMatchWrap(bottom = dp(10)))

        val labelEdit = EditText(this).apply {
            hint = "Подпись (например: выйти из дома, сменка…)"
            textSize = 14f
            setTextColor(pal.text)
            setHintTextColor(pal.dim)
            isSingleLine = true
            background = pal.box(pal.surface, pal.border, 13f, density)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        card.addView(labelEdit, lpMatchWrap(bottom = dp(14)))

        val btns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val cancel = TextView(this).apply {
            text = "Отмена"
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(pal.muted)
            background = pal.box(pal.surface, pal.border, 13f, density)
            setPadding(dp(12), dp(11), dp(12), dp(11))
            isClickable = true
            isFocusable = true
        }
        cancel.setOnClickListener { dialog.dismiss() }

        val save = TextView(this).apply {
            text = "Сохранить"
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(pal.onAccent)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            background = pal.grad(13f, density)
            setPadding(dp(14), dp(11), dp(14), dp(11))
            isClickable = true
            isFocusable = true
        }
        attachPressScale(save)
        save.setOnClickListener {
            val h = npHour.value
            val m = npMin.value
            val chosenDate = dates[npDay.value]
            if (!repeatDaily && chosenDate.atTime(h, m).isBefore(java.time.LocalDateTime.now().plusSeconds(5))) {
                Toast.makeText(this, "Выберите будущее время или другой день", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            ensureNotificationPermission()
            Repo.addCustomReminder(this, h, m, if (repeatDaily) "" else chosenDate.toString(), repeatDaily, labelEdit.text.toString())
            Notifier.scheduleAllCustomReminders(this)
            val whenLbl = if (repeatDaily) "каждый день" else dayNames[npDay.value].lowercase()
            Toast.makeText(this, "Напоминание на %02d:%02d ($whenLbl)".format(h, m), Toast.LENGTH_SHORT).show()
            dialog.dismiss()
            renderCurrentTab(animate = false)
        }
        btns.addView(cancel, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) })
        btns.addView(save, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.4f))
        card.addView(btns, lpMatchWrap())
        dialog.show()
    }

    private fun buildUpdatesPanel(): View {
        val fill = if (CustomBg.hasActiveAppBackdrop(this)) pal.surfaceSoft else pal.surface
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = pal.box(fill, pal.border, 18f, density)
            setPadding(dp(16), dp(15), dp(16), dp(15))
            elevation = dp(3).toFloat()
        }

        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(iconView(R.drawable.ic_download, 16, pal.accent))
        head.addView(TextView(this).apply {
            text = "Обновления приложения"
            textSize = 14.5f
            setTextColor(pal.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(8), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        head.addView(TextView(this).apply {
            text = "v${Updater.currentVersionName(this@MainActivity)}"
            textSize = 11.5f
            setTextColor(pal.accent)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            background = pal.pillBg(density)
            setPadding(dp(8), dp(3), dp(8), dp(3))
        })
        box.addView(head, lpMatchWrap(bottom = dp(12)))

        box.addView(switchRow("Проверять автоматически", Updater.autoCheckEnabled(this)) { checked ->
            Updater.setAutoCheckEnabled(this, checked)
        }, lpMatchWrap(bottom = dp(10)))

        val stText = updateStatusMsg ?: "Проверка новых версий через GitHub Releases"
        val stView = TextView(this).apply {
            text = stText
            textSize = 12f
            setTextColor(if (availableUpdate != null) pal.accent else pal.muted)
        }
        updStatusTxt = stView
        box.addView(stView, lpMatchWrap(bottom = dp(12)))

        val rel = availableUpdate
        val actBtn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = if (rel != null) pal.ripple(pal.grad(14f, density))
            else pal.ripple(pal.nextCardBg(density))
            setPadding(dp(14), dp(12), dp(14), dp(12))
            isClickable = !isCheckingUpdate
            isFocusable = true
            alpha = if (isCheckingUpdate) 0.6f else 1f
        }
        actBtn.addView(iconView(
            if (rel != null) R.drawable.ic_download else R.drawable.ic_refresh,
            16,
            if (rel != null) pal.onAccent else pal.accent
        ))
        actBtn.addView(TextView(this).apply {
            text = when {
                isCheckingUpdate -> "Проверка…"
                rel != null -> "Установить v${rel.versionName}"
                else -> "Проверить обновления"
            }
            textSize = 14f
            setTextColor(if (rel != null) pal.onAccent else pal.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(8), 0, 0, 0)
        })
        attachPressScale(actBtn)
        actBtn.setOnClickListener {
            if (rel != null) openUpdateDownload(rel) else checkForUpdates(silent = false)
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
        val customWidgetBg = CustomBg.renderWidgetBackground(this, mini = false, light = pal.light)
        frame.addView(ImageView(this).apply {
            if (customWidgetBg != null) setImageBitmap(customWidgetBg) else setImageResource(pal.widgetBgRes)
            scaleType = ImageView.ScaleType.FIT_XY
            imageAlpha = bgAlpha
        }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        frame.addView(ImageView(this).apply {
            setImageResource(pal.widgetBorderRes)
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
            setTextColor(pal.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        dayLine.addView(TextView(this).apply {
            text = v.group
            textSize = 10f
            setTextColor(pal.muted)
            setBackgroundResource(pal.badgeBgRes)
            setPadding(dp(6), dp(2), dp(6), dp(2))
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { leftMargin = dp(6) })
        titleCol.addView(dayLine)
        titleCol.addView(TextView(this).apply {
            text = v.dateText + (if (v.relative != null) "  ·  ${v.relative}" else "")
            textSize = 11.5f
            setTextColor(pal.muted)
        })
        head.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        listOf(R.drawable.ic_chevron_left, R.drawable.ic_chevron_right, R.drawable.ic_refresh).forEach { ic ->
            head.addView(ImageView(this).apply {
                setImageResource(ic)
                setColorFilter(pal.text2)
                setBackgroundResource(pal.btnIconRes)
                setPadding(dp(7), dp(7), dp(7), dp(7))
            }, LinearLayout.LayoutParams(dp(28), dp(28)).apply { leftMargin = dp(5) })
        }
        col.addView(head, lpMatchWrap(bottom = dp(8)))

        val previewSt = v.status?.takeIf { it.progress >= 0 }
            ?: Status(StatusKind.NOW, "Идёт 2-я пара · 1-я пол.", "до 11:10", 333, "Прошло 15 мин", "Осталось 30 мин")
        val stPreview = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(pal.statusBgRes)
            setPadding(dp(10), dp(7), dp(10), dp(7))
        }
        val stHead = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        stHead.addView(iconView(ScheduleWidget.statusIcon(previewSt.kind), 13, pal.accent))
        stHead.addView(TextView(this).apply {
            text = previewSt.text
            textSize = 11.5f
            setTextColor(pal.text2)
            setPadding(dp(6), 0, dp(6), 0)
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        stHead.addView(TextView(this).apply {
            text = previewSt.right
            textSize = 11.5f
            setTextColor(pal.accent)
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
                    LessonState.NOW -> pal.cardNowRes
                    LessonState.NEXT -> pal.cardNextRes
                    LessonState.PAST -> pal.cardPastRes
                    LessonState.LATER -> pal.cardBgRes
                })
                setPadding(dp(8), dp(7), dp(10), dp(7))
            }
            row.addView(TextView(this).apply {
                text = l.n.toString()
                textSize = 12.5f + delta
                gravity = Gravity.CENTER
                setBackgroundResource(if (now) pal.badgeNowRes else pal.badgeBgRes)
                setTextColor(if (now) pal.onAccent else if (past) pal.dim else pal.accent)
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
                setTextColor(if (past) pal.dim else pal.text)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            if (l.room.isNotBlank()) {
                line1.addView(iconView(R.drawable.ic_door_open, 11, if (past) pal.dim else pal.accent).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(11), dp(11)).apply { leftMargin = dp(6) }
                })
                line1.addView(TextView(this).apply {
                    text = l.room
                    textSize = 10.5f + delta * 0.7f
                    setTextColor(if (past) pal.dim else pal.text2)
                    setPadding(dp(3), 0, 0, 0)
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
                setTextColor(if (now) pal.accentTime else if (past) pal.faded else pal.muted)
                isSingleLine = true
            })
            if (showTeacher && l.teacher.isNotBlank()) {
                line2.addView(TextView(this).apply {
                    text = l.teacher
                    textSize = 10.5f + delta * 0.7f
                    setTextColor(if (past) pal.faded else pal.dim)
                    gravity = Gravity.END
                    isSingleLine = true
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(dp(6), 0, 0, 0)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
            }
            info.addView(line2, lpMatchWrap(top = dp(3)))
            if (l.isJoint) {
                info.addView(TextView(this).apply {
                    text = l.jointShort()
                    textSize = 10f + delta * 0.6f
                    setTextColor(if (past) pal.faded else pal.accent)
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    isSingleLine = true
                    ellipsize = TextUtils.TruncateAt.END
                }, lpMatchWrap(top = dp(2)))
            }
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

    private fun requestPinBellWidget() {
        val mgr = AppWidgetManager.getInstance(this)
        val provider = ComponentName(this, BellCountdownWidget::class.java)
        if (mgr.isRequestPinAppWidgetSupported) {
            mgr.requestPinAppWidget(provider, null, null)
        } else {
            Toast.makeText(
                this,
                "Удерживайте пустое место на рабочем столе → Виджеты → До звонка · ЧКПЗ",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    // =========================================================================
    // ВСПОМОГАТЕЛЬНЫЕ UI-КОМПОНЕНТЫ
    // =========================================================================

    private fun hairline(): View = View(this).apply {
        setBackgroundColor(pal.divider)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
    }

    private fun switchRow(label: String, checked: Boolean, onToggle: (Boolean) -> Unit): View =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(context).apply {
                text = label
                textSize = 13.5f
                setTextColor(pal.text2)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            addView(Switch(context).apply {
                isChecked = checked
                thumbTintList = ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(pal.accentRaw, pal.muted)
                )
                trackTintList = ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(pal.accentAlpha(0x66), pal.switchOffTrack)
                )
                setOnCheckedChangeListener { _, isChecked -> onToggle(isChecked) }
            })
        }

    private fun settingHeader(label: String, valueView: TextView): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(TextView(context).apply {
            text = label
            textSize = 13.5f
            setTextColor(pal.text2)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        addView(valueView)
    }

    private fun styledSeekBar(maxVal: Int, curVal: Int, onChange: (Int, Boolean) -> Unit): SeekBar =
        SeekBar(this).apply {
            max = maxVal
            progress = curVal.coerceIn(0, maxVal)
            progressDrawable = pal.progressDrawable(density)
            thumb = pal.seekThumb(density)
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
                    view.animate().scaleX(0.945f).scaleY(0.945f).setDuration(80).setInterpolator(DecelerateInterpolator()).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    view.animate().scaleX(1f).scaleY(1f).setDuration(280).setInterpolator(springBounce).start()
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

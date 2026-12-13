package ru.kchkpz.schedule

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Полностью нативный UI раздела «Электронный ЮУрГУ» (Moodle Mobile REST API — без WebView и перехода на сайт):
 * - Вход по логину/паролю Универис (edu.susu.ru) + Демо-режим
 * - 4 вкладки: Курсы (+ нативный просмотр тем/файлов/оценок курса) · Задания · Оценки · Лента
 * - Прямая интеграция с ИИ-помощником в 1 нажатие на любом курсе или задании
 */
class EduSusuUi(
    private val act: Activity,
    private val getPal: () -> Palette,
    private val hasBackdrop: () -> Boolean,
    private val haptic: (View) -> Unit,
    private val onLoginSubmit: (username: String, password: String, remember: Boolean) -> Unit,
    private val onStartDemo: () -> Unit,
    private val onExitDemoOrLogout: () -> Unit,
    private val onRefresh: () -> Unit,
    private val onOpenCourse: (courseId: Int, initialSubTab: Int) -> Unit,
    private val onCloseCourse: () -> Unit,
    private val onCourseSubTabChanged: (subTab: Int) -> Unit,
    private val onSendToAi: (prompt: String) -> Unit
) {
    private val density get() = act.resources.displayMetrics.density
    private fun dp(v: Int): Int = (v * density).toInt()
    private fun lpMatchWrap(top: Int = 0, bottom: Int = 0) =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = top; bottomMargin = bottom
        }

    private val pal: Palette get() = getPal()
    private val cardFill: Int get() = if (hasBackdrop()) pal.surfaceSoft else pal.surface

    private var draftUser: String = EduSusuStore.savedUsername(act)
    private var draftPass: String = EduSusuStore.savedPassword(act)
    private var draftRemember: Boolean = EduSusuStore.rememberMe(act)
    private var passVisible: Boolean = false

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

    private fun formatEpoch(sec: Long, withTime: Boolean = true): String {
        if (sec <= 0L) return "Без срока"
        val pattern = if (withTime) "dd.MM.yyyy · HH:mm" else "dd.MM.yyyy"
        return try { SimpleDateFormat(pattern, Locale.getDefault()).format(Date(sec * 1000L)) } catch (_: Exception) { "—" }
    }

    private fun formatRelativeDue(dueSec: Long): Pair<String, Int> {
        if (dueSec <= 0L) return "Без срока" to pal.muted
        val diffSec = dueSec - (System.currentTimeMillis() / 1000L)
        return when {
            diffSec < 0L -> {
                val days = ((-diffSec) / 86400L).coerceAtLeast(1L)
                "Просрочено · $days дн." to Color.parseColor(if (pal.light) "#DC2626" else "#F87171")
            }
            diffSec < 86400L -> {
                val hrs = (diffSec / 3600L).coerceAtLeast(1L)
                "Срочно · $hrs ч." to Color.parseColor(if (pal.light) "#D97706" else "#FBBF24")
            }
            diffSec < 3 * 86400L -> {
                val days = ((diffSec + 43200L) / 86400L).coerceAtLeast(1L)
                "Через $days дн." to Color.parseColor(if (pal.light) "#2563EB" else "#60A5FA")
            }
            else -> {
                val days = (diffSec / 86400L)
                "Через $days дн." to pal.muted
            }
        }
    }

    private fun formatSize(bytes: Long): String = when {
        bytes <= 0L -> ""
        bytes < 1024L -> "$bytes Б"
        bytes < 1024L * 1024L -> "${(bytes / 1024.0).roundToInt()} КБ"
        else -> "%.1f МБ".format(Locale.US, bytes / (1024.0 * 1024.0))
    }

    private fun modTypeLabel(modName: String, fallback: String): String = when (modName.lowercase(Locale.ROOT)) {
        "assign" -> "Задание"
        "quiz" -> "Тест"
        "resource" -> "Файл"
        "folder" -> "Папка"
        "url" -> "Ссылка"
        "page" -> "Страница"
        "forum" -> "Форум"
        "lesson" -> "Лекция"
        "book" -> "Книга"
        "label" -> "Текст"
        else -> fallback.ifBlank { "Материал" }
    }

    private fun modIconRes(modName: String): Int = when (modName.lowercase(Locale.ROOT)) {
        "assign" -> R.drawable.ic_edit
        "quiz" -> R.drawable.ic_award
        "resource", "folder", "book" -> R.drawable.ic_file_text
        "forum" -> R.drawable.ic_megaphone
        "url" -> R.drawable.ic_share
        else -> R.drawable.ic_book
    }

    private fun openExternalUrl(url: String) {
        if (url.isBlank()) return
        try {
            act.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
            Toast.makeText(act, "Не удалось открыть ссылку", Toast.LENGTH_SHORT).show()
        }
    }

    // =========================================================================
    // ЭКРАН ВХОДА (В СТИЛЕ СЕТЕВОГО ГОРОДА)
    // =========================================================================

    fun buildLoginView(busy: Boolean, error: String?): View {
        val root = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = lpMatchWrap()
        }

        val card = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = pal.box(cardFill, pal.border, 22f, density)
            setPadding(dp(18), dp(18), dp(18), dp(18))
            elevation = dp(4).toFloat()
        }

        val headRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val logoBox = FrameLayout(act).apply {
            background = pal.box(pal.badgeBg, pal.border, 14f, density)
            addView(iconView(R.drawable.ic_book, 22, pal.accent).apply {
                layoutParams = FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER)
            })
        }
        headRow.addView(logoBox, LinearLayout.LayoutParams(dp(46), dp(46)))

        val titleCol = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        titleCol.addView(TextView(act).apply {
            text = "Электронный ЮУрГУ"
            textSize = 17f
            setTextColor(pal.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        })
        titleCol.addView(TextView(act).apply {
            text = "Курсы, задания, тесты, материалы и оценки"
            textSize = 12f
            setTextColor(pal.muted)
        })
        headRow.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            leftMargin = dp(12)
        })
        card.addView(headRow, lpMatchWrap(bottom = dp(14)))

        card.addView(TextView(act).apply {
            text = "Логин и пароль (Универис · edu.susu.ru)"
            textSize = 12f
            setTextColor(pal.muted)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }, lpMatchWrap(bottom = dp(6)))

        val loginInp = EditText(act).apply {
            hint = "Логин от Универиса"
            setText(draftUser)
            textSize = 14.5f
            setTextColor(pal.text)
            setHintTextColor(pal.dim)
            isSingleLine = true
            UiKit.configureAuthField(this, isPassword = false)
            background = pal.box(pal.surfaceRaised, pal.border, 13f, density)
            setPadding(dp(13), dp(11), dp(13), dp(11))
            UiKit.ensureMinTapHeight(this, 48)
        }
        card.addView(loginInp, lpMatchWrap(bottom = dp(8)))

        val passWrap = FrameLayout(act)
        val passInp = EditText(act).apply {
            hint = "Пароль"
            setText(draftPass)
            textSize = 14.5f
            setTextColor(pal.text)
            setHintTextColor(pal.dim)
            isSingleLine = true
            UiKit.configureAuthField(this, isPassword = true)
            if (passVisible) {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            }
            background = pal.box(pal.surfaceRaised, pal.border, 13f, density)
            setPadding(dp(13), dp(11), dp(46), dp(11))
            UiKit.ensureMinTapHeight(this, 48)
        }
        val eyeBtn = FrameLayout(act).apply {
            isClickable = true
            isFocusable = true
            contentDescription = "Показать пароль"
        }
        val eyeIc = iconView(if (passVisible) R.drawable.ic_eye_off else R.drawable.ic_eye, 18, pal.muted)
        eyeBtn.addView(eyeIc, FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
        eyeBtn.setOnClickListener {
            haptic(eyeBtn)
            passVisible = !passVisible
            val sel = passInp.selectionEnd
            passInp.inputType = if (passVisible) {
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            } else {
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            }
            passInp.typeface = Typeface.DEFAULT
            passInp.setSelection(sel.coerceAtLeast(0))
            eyeIc.setImageResource(if (passVisible) R.drawable.ic_eye_off else R.drawable.ic_eye)
        }
        passWrap.addView(passInp, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        passWrap.addView(eyeBtn, FrameLayout.LayoutParams(dp(42), dp(42), Gravity.END or Gravity.CENTER_VERTICAL))
        card.addView(passWrap, lpMatchWrap(bottom = dp(10)))

        val remRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val remSwitch = Switch(act).apply {
            isChecked = draftRemember
            setOnCheckedChangeListener { _, checked -> draftRemember = checked }
        }
        remRow.addView(remSwitch)
        remRow.addView(TextView(act).apply {
            text = "Запомнить на этом устройстве"
            textSize = 13f
            setTextColor(pal.text2)
            setPadding(dp(8), 0, 0, 0)
        })
        card.addView(remRow, lpMatchWrap(bottom = dp(12)))

        if (!error.isNullOrBlank()) {
            card.addView(TextView(act).apply {
                text = error
                textSize = 12.5f
                setTextColor(Color.parseColor(if (pal.light) "#B91C1C" else "#FCA5A5"))
                background = pal.box(
                    Color.parseColor(if (pal.light) "#1AEF4444" else "#26EF4444"),
                    Color.parseColor("#66EF4444"),
                    12f, density
                )
                setPadding(dp(12), dp(10), dp(12), dp(10))
            }, lpMatchWrap(bottom = dp(12)))
        }

        val submitBtn = TextView(act).apply {
            text = if (busy) "Входим в Электронный ЮУрГУ…" else "Войти в Электронный ЮУрГУ"
            textSize = 14.5f
            gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(pal.primaryFg)
            background = pal.ripple(pal.primaryBtnBg(14f, density))
            setPadding(dp(14), dp(13), dp(14), dp(13))
            isEnabled = !busy
            alpha = if (busy) 0.72f else 1f
            isClickable = !busy
            isFocusable = !busy
        }
        attachPressScale(submitBtn)
        fun doSubmit() {
            if (busy) return
            draftUser = loginInp.text.toString().trim()
            draftPass = passInp.text.toString()
            haptic(submitBtn)
            onLoginSubmit(draftUser, draftPass, draftRemember)
        }
        submitBtn.setOnClickListener { doSubmit() }
        passInp.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) { doSubmit(); true } else false
        }
        card.addView(submitBtn, lpMatchWrap(bottom = dp(10)))

        val extraRow = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        val demoBtn = TextView(act).apply {
            text = "Демо-режим"
            textSize = 13f
            gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(pal.text)
            background = pal.ripple(pal.box(pal.badgeBg, pal.border, 12f, density))
            setPadding(dp(10), dp(10), dp(10), dp(10))
            isClickable = true
            isFocusable = true
        }
        attachPressScale(demoBtn)
        demoBtn.setOnClickListener { haptic(it); onStartDemo() }

        val webBtn = TextView(act).apply {
            text = "Сайт edu.susu.ru ↗"
            textSize = 13f
            gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(pal.muted)
            background = pal.ripple(pal.box(pal.badgeBg, pal.border, 12f, density))
            setPadding(dp(10), dp(10), dp(10), dp(10))
            isClickable = true
            isFocusable = true
        }
        attachPressScale(webBtn)
        webBtn.setOnClickListener { haptic(it); openExternalUrl("${EduSusuApi.BASE_URL}/login") }

        extraRow.addView(demoBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) })
        extraRow.addView(webBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(extraRow, lpMatchWrap(bottom = dp(12)))

        card.addView(TextView(act).apply {
            text = "Прямое защищённое подключение к Moodle API edu.susu.ru без перехода на сайт и без посредников. Пароль хранится только на вашем телефоне."
            textSize = 11.5f
            setTextColor(pal.muted)
            setLineSpacing(dp(2).toFloat(), 1f)
        }, lpMatchWrap())

        root.addView(card, lpMatchWrap())
        return UiKit.constrainCentered(act, root, UiKit.MAX_FORM_WIDTH_DP, UiKit.contentWidthDp(act))
    }

    // =========================================================================
    // ВКЛАДКА 0: КУРСЫ (+ НАТИВНЫЙ ПРОСМОТР КОНКРЕТНОГО КУРСА)
    // =========================================================================

    fun buildCoursesTab(
        snap: EduSusuSnapshot,
        selectedCourseId: Int?,
        courseSubTab: Int,
        courseLoading: Boolean,
        courseError: String?
    ): View {
        if (selectedCourseId != null) {
            val course = snap.courses.firstOrNull { it.id == selectedCourseId }
            if (course != null) {
                return buildCourseDetailView(snap, course, courseSubTab, courseLoading, courseError)
            }
        }

        val root = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = lpMatchWrap()
        }

        // Обзорная карточка + кнопка анализа Эл. ЮУрГУ в ИИ
        val hero = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = pal.box(cardFill, pal.border, 18f, density)
            setPadding(dp(15), dp(14), dp(15), dp(14))
        }
        val hTop = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val infoCol = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        infoCol.addView(TextView(act).apply {
            text = snap.fullName.ifBlank { "Электронный ЮУрГУ" }
            textSize = 15.5f
            setTextColor(pal.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        val nowSec = System.currentTimeMillis() / 1000L
        val overdueCnt = snap.assignments.count { it.dueDate in 1L until nowSec }
        val statsText = buildString {
            append("${snap.courses.size} курс.")
            append(" · ${snap.assignments.size} зад.")
            append(" · ${snap.quizzes.size} тест.")
            if (overdueCnt > 0) append(" · $overdueCnt проср.")
        }
        infoCol.addView(TextView(act).apply {
            text = statsText
            textSize = 12f
            setTextColor(pal.muted)
            setPadding(0, dp(2), 0, 0)
        })
        hTop.addView(infoCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) })

        val aiBtn = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = pal.ripple(pal.primaryBtnBg(12f, density))
            setPadding(dp(10), dp(8), dp(11), dp(8))
            isClickable = true
            isFocusable = true
        }
        aiBtn.addView(iconView(R.drawable.ic_sparkles, 13, pal.primaryFg))
        aiBtn.addView(TextView(act).apply {
            text = "В ИИ"
            textSize = 12f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(pal.primaryFg)
            setPadding(dp(4), 0, 0, 0)
        })
        attachPressScale(aiBtn)
        aiBtn.setOnClickListener {
            haptic(aiBtn)
            onSendToAi("Проанализируй мои курсы, задания, дедлайны и оценки из Электронного ЮУрГУ (edu.susu.ru): что нужно сдать в первую очередь и как всё закрыть?")
        }
        hTop.addView(aiBtn)
        hero.addView(hTop, lpMatchWrap())

        if (snap.isDemo) {
            val demoRow = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            demoRow.addView(TextView(act).apply {
                text = "Демо-режим · показан пример курсов ЮУрГУ"
                textSize = 11.5f
                setTextColor(pal.accent)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            val exitTxt = TextView(act).apply {
                text = "Войти"
                textSize = 12f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(pal.accent)
                background = pal.ripple(pal.pillBg(density))
                setPadding(dp(10), dp(5), dp(10), dp(5))
                isClickable = true
                isFocusable = true
            }
            exitTxt.setOnClickListener { haptic(it); onExitDemoOrLogout() }
            demoRow.addView(exitTxt)
            hero.addView(demoRow, lpMatchWrap(top = dp(10)))
        }
        root.addView(hero, lpMatchWrap(bottom = dp(12)))

        if (snap.courses.isEmpty()) {
            root.addView(emptyCard("У вас пока нет доступных курсов в Электронном ЮУрГУ."), lpMatchWrap())
            return root
        }

        val courseCards = ArrayList<View>(snap.courses.size)
        for (cr in snap.courses) {
            val grade = snap.gradeForCourse(cr.id)?.grade?.takeIf { it.isNotBlank() && it != "-" && it != "—" }
            val aCnt = snap.assignmentsForCourse(cr.id).size
            val qCnt = snap.quizzesForCourse(cr.id).size

            val card = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                background = pal.ripple(pal.box(cardFill, pal.border, 16f, density))
                setPadding(dp(14), dp(12), dp(14), dp(12))
                isClickable = true
                isFocusable = true
            }

            val topRow = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val titleBox = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
            titleBox.addView(TextView(act).apply {
                text = cr.fullName
                textSize = 14.5f
                setTextColor(pal.text)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            })
            val metaParts = ArrayList<String>()
            if (cr.shortName.isNotBlank() && cr.shortName != cr.fullName) metaParts.add(cr.shortName)
            if (aCnt > 0) metaParts.add("$aCnt зад.")
            if (qCnt > 0) metaParts.add("$qCnt тест.")
            if (metaParts.isNotEmpty()) {
                titleBox.addView(TextView(act).apply {
                    text = metaParts.joinToString(" · ")
                    textSize = 11.5f
                    setTextColor(pal.muted)
                    setPadding(0, dp(3), 0, 0)
                })
            }
            topRow.addView(titleBox, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) })

            if (grade != null) {
                topRow.addView(TextView(act).apply {
                    text = grade
                    textSize = 12.5f
                    setTextColor(pal.accent)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    background = pal.pillBg(density)
                    setPadding(dp(8), dp(4), dp(8), dp(4))
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    rightMargin = dp(6)
                })
            }
            topRow.addView(iconView(R.drawable.ic_chevron_right, 15, pal.muted))
            card.addView(topRow)

            if (cr.progress != null) {
                val pct = cr.progress.roundToInt().coerceIn(0, 100)
                val pRow = LinearLayout(act).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val track = FrameLayout(act).apply {
                    background = pal.box(pal.track, 0, 4f, density)
                }
                val fillW = (pct / 100f).coerceIn(0f, 1f)
                val barWrap = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
                if (fillW > 0f) {
                    barWrap.addView(View(act).apply {
                        background = pal.grad(4f, density)
                    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, fillW))
                }
                if (fillW < 1f) {
                    barWrap.addView(View(act), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f - fillW))
                }
                track.addView(barWrap, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                pRow.addView(track, LinearLayout.LayoutParams(0, dp(5), 1f).apply { rightMargin = dp(8) })
                pRow.addView(TextView(act).apply {
                    text = "$pct%"
                    textSize = 11f
                    setTextColor(pal.muted)
                    fontFeatureSettings = "tnum"
                })
                card.addView(pRow, lpMatchWrap(top = dp(9)))
            }

            attachPressScale(card)
            card.setOnClickListener {
                haptic(card)
                onOpenCourse(cr.id, 0)
            }
            courseCards.add(card)
        }
        val contentW = UiKit.contentWidthDp(act)
        UiKit.addResponsiveGrid(act, root, courseCards, contentW, minCardWidthDp = 290, maxColumns = 2, gapDp = 10)
        return root
    }

    private fun buildCourseDetailView(
        snap: EduSusuSnapshot,
        course: EduCourse,
        subTab: Int,
        loading: Boolean,
        error: String?
    ): View {
        val root = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = lpMatchWrap()
        }

        // Верхняя панель: «← Курсы» и «✨ Разобрать в ИИ»
        val navRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val backBtn = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = pal.ripple(pal.box(cardFill, pal.border, 12f, density))
            setPadding(dp(10), dp(8), dp(12), dp(8))
            isClickable = true
            isFocusable = true
        }
        backBtn.addView(iconView(R.drawable.ic_chevron_left, 15, pal.text))
        backBtn.addView(TextView(act).apply {
            text = "Все курсы"
            textSize = 13f
            setTextColor(pal.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(4), 0, 0, 0)
        })
        attachPressScale(backBtn)
        backBtn.setOnClickListener { haptic(it); onCloseCourse() }
        navRow.addView(backBtn)
        navRow.addView(View(act), LinearLayout.LayoutParams(0, 1, 1f))

        val aiCourseBtn = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = pal.ripple(pal.primaryBtnBg(12f, density))
            setPadding(dp(11), dp(8), dp(12), dp(8))
            isClickable = true
            isFocusable = true
        }
        aiCourseBtn.addView(iconView(R.drawable.ic_sparkles, 13, pal.primaryFg))
        aiCourseBtn.addView(TextView(act).apply {
            text = "Разобрать в ИИ"
            textSize = 12f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(pal.primaryFg)
            setPadding(dp(5), 0, 0, 0)
        })
        attachPressScale(aiCourseBtn)
        aiCourseBtn.setOnClickListener {
            haptic(aiCourseBtn)
            onSendToAi("Разбери курс «${course.fullName}» из Электронного ЮУрГУ: какие темы, задания, тесты и оценки по нему есть и на чём сосредоточиться?")
        }
        navRow.addView(aiCourseBtn)
        root.addView(navRow, lpMatchWrap(bottom = dp(10)))

        // Карточка заголовка курса
        val headCard = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = pal.box(cardFill, pal.border, 18f, density)
            setPadding(dp(15), dp(14), dp(15), dp(14))
        }
        headCard.addView(TextView(act).apply {
            text = course.fullName
            textSize = 16f
            setTextColor(pal.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        })
        val gr = snap.gradeForCourse(course.id)?.grade?.takeIf { it.isNotBlank() && it != "-" && it != "—" }
        val metaLine = listOfNotNull(
            course.shortName.takeIf { it.isNotBlank() && it != course.fullName },
            course.progress?.let { "Прогресс ${it.roundToInt()}%" },
            gr?.let { "Итог: $it" }
        ).joinToString(" · ")
        if (metaLine.isNotBlank()) {
            headCard.addView(TextView(act).apply {
                text = metaLine
                textSize = 12f
                setTextColor(pal.accent)
                setPadding(0, dp(4), 0, 0)
            })
        }
        if (course.summary.isNotBlank()) {
            headCard.addView(TextView(act).apply {
                text = course.summary
                textSize = 12.5f
                setTextColor(pal.text2)
                setPadding(0, dp(6), 0, 0)
                setLineSpacing(dp(2).toFloat(), 1f)
            })
        }
        root.addView(headCard, lpMatchWrap(bottom = dp(10)))

        // Переключатель: Темы и материалы | Оценки по курсу
        val seg = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        listOf(0 to "Темы и материалы", 1 to "Оценки по курсу").forEachIndexed { idx, (tabId, label) ->
            val on = subTab == tabId
            val b = TextView(act).apply {
                text = label
                textSize = 13f
                gravity = Gravity.CENTER
                typeface = Typeface.create("sans-serif-medium", if (on) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(if (on) pal.primaryFg else pal.text2)
                background = if (on) pal.primaryBtnBg(12f, density) else pal.ripple(pal.box(cardFill, pal.border, 12f, density))
                setPadding(dp(10), dp(10), dp(10), dp(10))
                isClickable = true
                isFocusable = true
            }
            attachPressScale(b)
            b.setOnClickListener {
                if (subTab != tabId) {
                    haptic(b)
                    onCourseSubTabChanged(tabId)
                }
            }
            seg.addView(b, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (idx == 0) rightMargin = dp(8)
            })
        }
        root.addView(seg, lpMatchWrap(bottom = dp(10)))

        val detail = snap.courseDetails[course.id]
        if (loading && detail == null) {
            root.addView(emptyCard("Загружаем разделы и оценки курса…"), lpMatchWrap())
            return root
        }
        if (!error.isNullOrBlank() && detail == null) {
            root.addView(emptyCard(error), lpMatchWrap())
            return root
        }

        if (subTab == 1) {
            val items = detail?.gradeItems ?: emptyList()
            if (items.isEmpty()) {
                root.addView(emptyCard("По этому курсу пока нет выставленных оценок в журнале Эл. ЮУрГУ."), lpMatchWrap())
            } else {
                for (gi in items) {
                    val row = LinearLayout(act).apply {
                        orientation = LinearLayout.VERTICAL
                        background = pal.box(cardFill, pal.border, 15f, density)
                        setPadding(dp(13), dp(11), dp(13), dp(11))
                    }
                    val top = LinearLayout(act).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                    }
                    top.addView(TextView(act).apply {
                        text = gi.itemName
                        textSize = 13.5f
                        setTextColor(pal.text)
                        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) }
                    })
                    top.addView(TextView(act).apply {
                        text = gi.gradeFormatted
                        textSize = 13.5f
                        setTextColor(pal.accent)
                        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                        background = pal.pillBg(density)
                        setPadding(dp(8), dp(3), dp(8), dp(3))
                    })
                    row.addView(top)
                    val sub = listOfNotNull(
                        gi.percentageFormatted.takeIf { it.isNotBlank() },
                        gi.rangeText.takeIf { it.isNotBlank() }?.let { "шкала $it" }
                    ).joinToString(" · ")
                    if (sub.isNotBlank()) {
                        row.addView(TextView(act).apply {
                            text = sub
                            textSize = 11.5f
                            setTextColor(pal.muted)
                            setPadding(0, dp(3), 0, 0)
                        })
                    }
                    if (gi.feedback.isNotBlank()) {
                        row.addView(TextView(act).apply {
                            text = "Комментарий: ${gi.feedback}"
                            textSize = 12f
                            setTextColor(pal.text2)
                            setPadding(0, dp(4), 0, 0)
                        })
                    }
                    root.addView(row, lpMatchWrap(bottom = dp(7)))
                }
            }
            return root
        }

        // Темы и материалы курса
        val sections = detail?.sections ?: emptyList()
        if (sections.isEmpty()) {
            root.addView(emptyCard("В курсе пока нет опубликованных разделов."), lpMatchWrap())
            return root
        }
        val assignsByCm = snap.assignmentsForCourse(course.id).associateBy { it.cmId }
        val quizzesByCm = snap.quizzesForCourse(course.id).associateBy { it.cmId }

        for (sec in sections) {
            val secCard = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                background = pal.box(cardFill, pal.border, 16f, density)
                setPadding(dp(14), dp(12), dp(14), dp(12))
            }
            secCard.addView(TextView(act).apply {
                text = sec.name
                textSize = 14f
                setTextColor(pal.accent)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            }, lpMatchWrap(bottom = dp(if (sec.summary.isNotBlank() || sec.modules.isNotEmpty()) 6 else 0)))

            if (sec.summary.isNotBlank()) {
                secCard.addView(TextView(act).apply {
                    text = sec.summary
                    textSize = 12f
                    setTextColor(pal.muted)
                    setLineSpacing(dp(2).toFloat(), 1f)
                }, lpMatchWrap(bottom = dp(8)))
            }

            sec.modules.forEachIndexed { idx, mod ->
                val mRow = LinearLayout(act).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = pal.ripple(pal.box(pal.surfaceRaised, pal.borderSoft, 12f, density))
                    setPadding(dp(10), dp(9), dp(10), dp(9))
                    isClickable = true
                    isFocusable = true
                }
                mRow.addView(iconView(modIconRes(mod.modName), 16, pal.accent))
                val mCol = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
                mCol.addView(TextView(act).apply {
                    text = mod.name
                    textSize = 13f
                    setTextColor(pal.text)
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                })
                val typeStr = modTypeLabel(mod.modName, mod.modPlural)
                val extraInfo = buildString {
                    append(typeStr)
                    if (mod.files.isNotEmpty()) append(" · ${mod.files.size} файл.")
                    if (mod.completionState == 1 || mod.completionState == 2) append(" · ✓ Выполнено")
                }
                mCol.addView(TextView(act).apply {
                    text = extraInfo
                    textSize = 11f
                    setTextColor(if (mod.completionState == 1 || mod.completionState == 2) Color.parseColor(if (pal.light) "#15803D" else "#4ADE80") else pal.muted)
                    setPadding(0, dp(2), 0, 0)
                })
                mRow.addView(mCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    leftMargin = dp(9)
                    rightMargin = dp(6)
                })
                mRow.addView(iconView(R.drawable.ic_chevron_right, 14, pal.dim))

                attachPressScale(mRow)
                mRow.setOnClickListener {
                    haptic(mRow)
                    val matchedAssign = assignsByCm[mod.id] ?: snap.assignments.firstOrNull { it.id == mod.instanceId && mod.modName == "assign" }
                    val matchedQuiz = quizzesByCm[mod.id] ?: snap.quizzes.firstOrNull { it.id == mod.instanceId && mod.modName == "quiz" }
                    when {
                        matchedAssign != null -> showAssignmentDialog(snap, matchedAssign)
                        matchedQuiz != null -> showQuizDialog(matchedQuiz)
                        else -> showModuleDialog(course.fullName, mod)
                    }
                }
                secCard.addView(mRow, lpMatchWrap(bottom = if (idx < sec.modules.lastIndex) dp(6) else 0))
            }
            root.addView(secCard, lpMatchWrap(bottom = dp(9)))
        }
        return root
    }

    // =========================================================================
    // ВКЛАДКА 1: ЗАДАНИЯ И ТЕСТЫ (СРОКИ)
    // =========================================================================

    fun buildTasksTab(snap: EduSusuSnapshot): View {
        val root = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = lpMatchWrap()
        }

        val nowSec = System.currentTimeMillis() / 1000L
        val overdue = snap.assignments.filter { it.dueDate in 1L until nowSec }.sortedByDescending { it.dueDate }
        val upcoming = snap.assignments.filter { it.dueDate >= nowSec }.sortedBy { it.dueDate }
        val noDate = snap.assignments.filter { it.dueDate == 0L }

        // Сводка счётчиков
        val kpiRow = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        fun kpiTile(num: Int, lbl: String, col: Int): View = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = pal.box(cardFill, pal.border, 15f, density)
            setPadding(dp(8), dp(11), dp(8), dp(11))
            addView(TextView(act).apply {
                text = num.toString()
                textSize = 20f
                setTextColor(col)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                fontFeatureSettings = "tnum"
            })
            addView(TextView(act).apply {
                text = lbl
                textSize = 11f
                setTextColor(pal.muted)
                setPadding(0, dp(2), 0, 0)
            })
        }
        kpiRow.addView(kpiTile(overdue.size, "Просрочено", if (overdue.isNotEmpty()) Color.parseColor(if (pal.light) "#DC2626" else "#F87171") else pal.muted),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(7) })
        kpiRow.addView(kpiTile(upcoming.size, "Актуальные", pal.accent),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(7) })
        kpiRow.addView(kpiTile(snap.quizzes.size, "Тесты", pal.text),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(kpiRow, lpMatchWrap(bottom = dp(12)))

        fun addAssignGroup(title: String, list: List<EduAssignment>) {
            if (list.isEmpty()) return
            root.addView(sectionHeader(title), lpMatchWrap(top = dp(4), bottom = dp(7)))
            for (a in list) {
                val (relTxt, relCol) = formatRelativeDue(a.dueDate)
                val card = LinearLayout(act).apply {
                    orientation = LinearLayout.VERTICAL
                    background = pal.ripple(pal.box(cardFill, pal.border, 16f, density))
                    setPadding(dp(14), dp(12), dp(14), dp(12))
                    isClickable = true
                    isFocusable = true
                }
                val top = LinearLayout(act).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                top.addView(TextView(act).apply {
                    text = a.courseName
                    textSize = 11.5f
                    setTextColor(pal.accent)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) }
                })
                top.addView(TextView(act).apply {
                    text = relTxt
                    textSize = 11f
                    setTextColor(relCol)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                })
                card.addView(top)

                card.addView(TextView(act).apply {
                    text = a.name
                    textSize = 14f
                    setTextColor(pal.text)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    setPadding(0, dp(4), 0, 0)
                })
                if (a.intro.isNotBlank()) {
                    card.addView(TextView(act).apply {
                        text = a.intro.replace("\n", " ")
                        textSize = 12f
                        setTextColor(pal.muted)
                        maxLines = 2
                        ellipsize = TextUtils.TruncateAt.END
                        setPadding(0, dp(3), 0, 0)
                    })
                }
                val foot = listOfNotNull(
                    if (a.dueDate > 0L) "Срок: ${formatEpoch(a.dueDate)}" else null,
                    a.maxGrade?.let { "Макс. ${it.toInt()} б." },
                    if (a.files.isNotEmpty()) "${a.files.size} файл." else null
                ).joinToString(" · ")
                if (foot.isNotBlank()) {
                    card.addView(TextView(act).apply {
                        text = foot
                        textSize = 11f
                        setTextColor(pal.dim)
                        setPadding(0, dp(5), 0, 0)
                    })
                }
                attachPressScale(card)
                card.setOnClickListener { haptic(card); showAssignmentDialog(snap, a) }
                root.addView(card, lpMatchWrap(bottom = dp(8)))
            }
        }

        addAssignGroup("Просроченные задания", overdue)
        addAssignGroup("Предстоящие задания", upcoming)
        addAssignGroup("Задания без срока", noDate)

        if (snap.quizzes.isNotEmpty()) {
            root.addView(sectionHeader("Тесты и контрольные"), lpMatchWrap(top = dp(6), bottom = dp(7)))
            for (q in snap.quizzes.sortedBy { if (it.timeClose > 0L) it.timeClose else Long.MAX_VALUE }) {
                val card = LinearLayout(act).apply {
                    orientation = LinearLayout.VERTICAL
                    background = pal.ripple(pal.box(cardFill, pal.border, 16f, density))
                    setPadding(dp(14), dp(12), dp(14), dp(12))
                    isClickable = true
                    isFocusable = true
                }
                card.addView(TextView(act).apply {
                    text = q.courseName
                    textSize = 11.5f
                    setTextColor(pal.accent)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                card.addView(TextView(act).apply {
                    text = q.name
                    textSize = 14f
                    setTextColor(pal.text)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    setPadding(0, dp(3), 0, 0)
                })
                val meta = listOfNotNull(
                    if (q.timeClose > 0L) "До ${formatEpoch(q.timeClose)}" else "Без срока закрытия",
                    if (q.timeLimitSec > 0) "${q.timeLimitSec / 60} мин" else null,
                    if (q.attempts > 0) "попыток: ${q.attempts}" else null
                ).joinToString(" · ")
                card.addView(TextView(act).apply {
                    text = meta
                    textSize = 11.5f
                    setTextColor(pal.muted)
                    setPadding(0, dp(4), 0, 0)
                })
                attachPressScale(card)
                card.setOnClickListener { haptic(card); showQuizDialog(q) }
                root.addView(card, lpMatchWrap(bottom = dp(8)))
            }
        }

        if (snap.assignments.isEmpty() && snap.quizzes.isEmpty()) {
            root.addView(emptyCard("Актуальных заданий и тестов пока не найдено."), lpMatchWrap())
        }
        return root
    }

    // =========================================================================
    // ВКЛАДКА 2: ОЦЕНКИ ПО КУРСАМ
    // =========================================================================

    fun buildGradesTab(snap: EduSusuSnapshot): View {
        val root = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = lpMatchWrap()
        }

        if (snap.courseGrades.isEmpty()) {
            root.addView(emptyCard("В журнале Электронного ЮУрГУ пока нет итоговых оценок по курсам."), lpMatchWrap())
            return root
        }

        root.addView(TextView(act).apply {
            text = "Нажмите на любой курс, чтобы открыть подробную ведомость по всем работам."
            textSize = 12f
            setTextColor(pal.muted)
        }, lpMatchWrap(bottom = dp(10)))

        for (g in snap.courseGrades) {
            val row = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = pal.ripple(pal.box(cardFill, pal.border, 16f, density))
                setPadding(dp(14), dp(12), dp(14), dp(12))
                isClickable = true
                isFocusable = true
            }
            val leftCol = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
            leftCol.addView(TextView(act).apply {
                text = g.courseName
                textSize = 14f
                setTextColor(pal.text)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            })
            if (g.rank > 0) {
                leftCol.addView(TextView(act).apply {
                    text = "Рейтинг в курсе: #${g.rank}"
                    textSize = 11.5f
                    setTextColor(pal.muted)
                    setPadding(0, dp(2), 0, 0)
                })
            }
            row.addView(leftCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(10) })

            val hasGrade = g.grade.isNotBlank() && g.grade != "-" && g.grade != "—"
            row.addView(TextView(act).apply {
                text = g.grade.ifBlank { "—" }
                textSize = 14f
                setTextColor(if (hasGrade) pal.accent else pal.muted)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                background = if (hasGrade) pal.pillBg(density) else pal.box(pal.badgeBg, pal.borderSoft, 9f, density)
                setPadding(dp(10), dp(5), dp(10), dp(5))
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                rightMargin = dp(6)
            })
            row.addView(iconView(R.drawable.ic_chevron_right, 14, pal.muted))

            attachPressScale(row)
            row.setOnClickListener {
                haptic(row)
                onOpenCourse(g.courseId, 1)
            }
            root.addView(row, lpMatchWrap(bottom = dp(8)))
        }
        return root
    }

    // =========================================================================
    // ВКЛАДКА 3: ЛЕНТА (АККАУНТ, КАЛЕНДАРЬ И УВЕДОМЛЕНИЯ)
    // =========================================================================

    fun buildFeedTab(snap: EduSusuSnapshot): View {
        val root = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = lpMatchWrap()
        }

        // Карточка аккаунта
        val acc = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = pal.box(cardFill, pal.border, 18f, density)
            setPadding(dp(15), dp(14), dp(15), dp(14))
        }
        acc.addView(TextView(act).apply {
            text = snap.fullName.ifBlank { "Студент ЮУрГУ" }
            textSize = 15.5f
            setTextColor(pal.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        })
        acc.addView(TextView(act).apply {
            text = if (snap.isDemo) "Демо-режим · edu.susu.ru" else "${snap.siteName} · @${snap.username}"
            textSize = 12f
            setTextColor(pal.muted)
            setPadding(0, dp(3), 0, 0)
        })
        val btns = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        if (!snap.isDemo) {
            val refBtn = TextView(act).apply {
                text = "Обновить"
                textSize = 13f
                gravity = Gravity.CENTER
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(pal.primaryFg)
                background = pal.ripple(pal.primaryBtnBg(12f, density))
                setPadding(dp(12), dp(10), dp(12), dp(10))
                isClickable = true
                isFocusable = true
            }
            attachPressScale(refBtn)
            refBtn.setOnClickListener { haptic(it); onRefresh() }
            btns.addView(refBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) })
        }
        val outBtn = TextView(act).apply {
            text = if (snap.isDemo) "Войти в свой аккаунт" else "Выйти"
            textSize = 13f
            gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(if (snap.isDemo) pal.primaryFg else pal.text)
            background = pal.ripple(if (snap.isDemo) pal.primaryBtnBg(12f, density) else pal.box(pal.badgeBg, pal.border, 12f, density))
            setPadding(dp(12), dp(10), dp(12), dp(10))
            isClickable = true
            isFocusable = true
        }
        attachPressScale(outBtn)
        outBtn.setOnClickListener { haptic(it); onExitDemoOrLogout() }
        btns.addView(outBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        acc.addView(btns, lpMatchWrap(top = dp(12)))
        root.addView(acc, lpMatchWrap(bottom = dp(12)))

        if (snap.events.isNotEmpty()) {
            root.addView(sectionHeader("Ближайшие события календаря"), lpMatchWrap(bottom = dp(7)))
            for (ev in snap.events.take(12)) {
                val card = LinearLayout(act).apply {
                    orientation = LinearLayout.VERTICAL
                    background = pal.box(cardFill, pal.border, 15f, density)
                    setPadding(dp(13), dp(11), dp(13), dp(11))
                }
                if (ev.courseName.isNotBlank()) {
                    card.addView(TextView(act).apply {
                        text = ev.courseName
                        textSize = 11f
                        setTextColor(pal.accent)
                        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    })
                }
                card.addView(TextView(act).apply {
                    text = ev.name
                    textSize = 13.5f
                    setTextColor(pal.text)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    setPadding(0, dp(2), 0, 0)
                })
                card.addView(TextView(act).apply {
                    text = formatEpoch(ev.timeStart)
                    textSize = 11.5f
                    setTextColor(if (ev.overdue) Color.parseColor(if (pal.light) "#DC2626" else "#F87171") else pal.muted)
                    setPadding(0, dp(3), 0, 0)
                })
                root.addView(card, lpMatchWrap(bottom = dp(7)))
            }
        }

        if (snap.notifications.isNotEmpty()) {
            root.addView(sectionHeader("Уведомления Moodle"), lpMatchWrap(top = dp(6), bottom = dp(7)))
            for (n in snap.notifications) {
                val card = LinearLayout(act).apply {
                    orientation = LinearLayout.VERTICAL
                    background = pal.box(cardFill, pal.border, 15f, density)
                    setPadding(dp(13), dp(11), dp(13), dp(11))
                }
                card.addView(TextView(act).apply {
                    text = n.subject
                    textSize = 13.5f
                    setTextColor(pal.text)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                })
                if (n.text.isNotBlank()) {
                    card.addView(TextView(act).apply {
                        text = n.text
                        textSize = 12.5f
                        setTextColor(pal.text2)
                        setPadding(0, dp(4), 0, 0)
                        setLineSpacing(dp(2).toFloat(), 1f)
                    })
                }
                if (n.timeCreated > 0L) {
                    card.addView(TextView(act).apply {
                        text = formatEpoch(n.timeCreated)
                        textSize = 11f
                        setTextColor(pal.muted)
                        setPadding(0, dp(5), 0, 0)
                    })
                }
                root.addView(card, lpMatchWrap(bottom = dp(7)))
            }
        }

        if (snap.events.isEmpty() && snap.notifications.isEmpty()) {
            root.addView(emptyCard("Новых событий и уведомлений пока нет."), lpMatchWrap())
        }
        return root
    }

    // =========================================================================
    // НАТИВНЫЕ МОДАЛКИ: ЗАДАНИЕ, ТЕСТ, МАТЕРИАЛ КУРСА
    // =========================================================================

    private fun makeDialog(): Pair<Dialog, LinearLayout> {
        val dlg = Dialog(act)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dlg.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        val card = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = pal.box(pal.modalSurface, pal.border, 22f, density)
            setPadding(dp(18), dp(16), dp(18), dp(16))
        }
        val scroll = ScrollView(act).apply { isVerticalScrollBarEnabled = false }
        val body = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(body)
        card.addView(scroll, lpMatchWrap())
        dlg.setContentView(card)
        val w = UiKit.dialogWidthPx(act, 0.92f)
        val maxH = (act.resources.displayMetrics.heightPixels * 0.80f).toInt()
        dlg.window?.setLayout(w, ViewGroup.LayoutParams.WRAP_CONTENT)
        card.post { if (card.height > maxH) dlg.window?.setLayout(w, maxH) }
        return dlg to body
    }

    private fun showAssignmentDialog(snap: EduSusuSnapshot, a: EduAssignment) {
        val (dlg, body) = makeDialog()
        body.addView(TextView(act).apply {
            text = a.courseName
            textSize = 12f
            setTextColor(pal.accent)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }, lpMatchWrap(bottom = dp(4)))

        body.addView(TextView(act).apply {
            text = a.name
            textSize = 17f
            setTextColor(pal.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }, lpMatchWrap(bottom = dp(8)))

        val meta = listOfNotNull(
            if (a.dueDate > 0L) "Срок сдачи: ${formatEpoch(a.dueDate)}" else "Без срока сдачи",
            a.maxGrade?.let { "Макс. балл: ${it.toInt()}" }
        ).joinToString(" · ")
        body.addView(TextView(act).apply {
            text = meta
            textSize = 12.5f
            setTextColor(pal.muted)
        }, lpMatchWrap(bottom = dp(10)))

        // Статус сдачи (подгружается нативно из Moodle API!)
        val statusBox = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = pal.box(pal.surfaceRaised, pal.borderSoft, 13f, density)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        val statusTxt = TextView(act).apply {
            text = if (snap.isDemo) "Статус: Не сдано (демо-режим)" else "Проверяем статус сдачи…"
            textSize = 12.5f
            setTextColor(pal.text2)
        }
        statusBox.addView(statusTxt)
        body.addView(statusBox, lpMatchWrap(bottom = dp(10)))

        if (!snap.isDemo) {
            Thread {
                val st = EduSusuApi.fetchSubmissionStatus(act, a.id)
                act.runOnUiThread {
                    if (!dlg.isShowing) return@runOnUiThread
                    if (st == null) {
                        statusTxt.text = "Статус: не удалось загрузить"
                    } else {
                        val lines = ArrayList<String>()
                        lines.add("Сдача: ${st.status} · ${st.gradingStatus}")
                        if (st.gradeText.isNotBlank()) lines.add("Оценка: ${st.gradeText}")
                        if (st.feedback.isNotBlank()) lines.add("Комментарий: ${st.feedback}")
                        statusTxt.text = lines.joinToString("\n")
                    }
                }
            }.start()
        }

        if (a.intro.isNotBlank()) {
            body.addView(TextView(act).apply {
                text = a.intro
                textSize = 13.5f
                setTextColor(pal.text)
                setLineSpacing(dp(3).toFloat(), 1f)
            }, lpMatchWrap(bottom = dp(12)))
        }

        if (a.files.isNotEmpty()) {
            body.addView(sectionHeader("Прикреплённые файлы"), lpMatchWrap(bottom = dp(6)))
            for (f in a.files) {
                body.addView(fileRow(f), lpMatchWrap(bottom = dp(6)))
            }
        }

        val aiBtn = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = pal.ripple(pal.primaryBtnBg(13f, density))
            setPadding(dp(12), dp(12), dp(12), dp(12))
            isClickable = true
            isFocusable = true
        }
        aiBtn.addView(iconView(R.drawable.ic_sparkles, 15, pal.primaryFg))
        aiBtn.addView(TextView(act).apply {
            text = "Решить / разобрать в ИИ"
            textSize = 13.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(pal.primaryFg)
            setPadding(dp(6), 0, 0, 0)
        })
        attachPressScale(aiBtn)
        aiBtn.setOnClickListener {
            haptic(aiBtn)
            dlg.dismiss()
            val desc = a.intro.take(900)
            onSendToAi("Помоги полностью решить и оформить задание из Электронного ЮУрГУ:\nКурс: ${a.courseName}\nЗадание: ${a.name}\nСрок: ${formatEpoch(a.dueDate)}\nОписание: ${desc.ifBlank { "(без описания)" }}")
        }
        body.addView(aiBtn, lpMatchWrap(top = dp(4), bottom = dp(8)))

        val webBtn = TextView(act).apply {
            text = "Открыть задание в браузере (для загрузки файла ответа) ↗"
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(pal.muted)
            background = pal.ripple(pal.box(pal.badgeBg, pal.borderSoft, 11f, density))
            setPadding(dp(10), dp(9), dp(10), dp(9))
            isClickable = true
            isFocusable = true
        }
        webBtn.setOnClickListener {
            haptic(it)
            openExternalUrl("${EduSusuApi.BASE_URL}/mod/assign/view.php?id=${a.cmId}")
        }
        if (a.cmId > 0) body.addView(webBtn, lpMatchWrap())

        dlg.show()
    }

    private fun showQuizDialog(q: EduQuiz) {
        val (dlg, body) = makeDialog()
        body.addView(TextView(act).apply {
            text = q.courseName
            textSize = 12f
            setTextColor(pal.accent)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }, lpMatchWrap(bottom = dp(4)))

        body.addView(TextView(act).apply {
            text = q.name
            textSize = 17f
            setTextColor(pal.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }, lpMatchWrap(bottom = dp(8)))

        val details = listOfNotNull(
            if (q.timeOpen > 0L) "Открывается: ${formatEpoch(q.timeOpen)}" else null,
            if (q.timeClose > 0L) "Закрывается: ${formatEpoch(q.timeClose)}" else "Без даты закрытия",
            if (q.timeLimitSec > 0) "Ограничение времени: ${q.timeLimitSec / 60} мин" else null,
            if (q.attempts > 0) "Попыток: ${q.attempts}" else null,
            q.maxGrade?.let { "Макс. балл: ${it.toInt()}" }
        ).joinToString("\n")
        body.addView(TextView(act).apply {
            text = details
            textSize = 13f
            setTextColor(pal.text2)
            setLineSpacing(dp(3).toFloat(), 1f)
            background = pal.box(pal.surfaceRaised, pal.borderSoft, 13f, density)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }, lpMatchWrap(bottom = dp(10)))

        if (q.intro.isNotBlank()) {
            body.addView(TextView(act).apply {
                text = q.intro
                textSize = 13f
                setTextColor(pal.text)
                setLineSpacing(dp(3).toFloat(), 1f)
            }, lpMatchWrap(bottom = dp(12)))
        }

        val aiBtn = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = pal.ripple(pal.primaryBtnBg(13f, density))
            setPadding(dp(12), dp(12), dp(12), dp(12))
            isClickable = true
            isFocusable = true
        }
        aiBtn.addView(iconView(R.drawable.ic_sparkles, 15, pal.primaryFg))
        aiBtn.addView(TextView(act).apply {
            text = "Подготовиться к тесту с ИИ"
            textSize = 13.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(pal.primaryFg)
            setPadding(dp(6), 0, 0, 0)
        })
        aiBtn.setOnClickListener {
            haptic(it)
            dlg.dismiss()
            onSendToAi("Помоги быстро подготовиться к тесту «${q.name}» по курсу «${q.courseName}» из Электронного ЮУрГУ: дай краткую шпаргалку по теме, ключевые формулы и 5 тренировочных вопросов с ответами.")
        }
        body.addView(aiBtn, lpMatchWrap(bottom = dp(8)))

        if (q.cmId > 0) {
            val webBtn = TextView(act).apply {
                text = "Пройти тест в браузере ↗"
                textSize = 12.5f
                gravity = Gravity.CENTER
                setTextColor(pal.muted)
                background = pal.ripple(pal.box(pal.badgeBg, pal.borderSoft, 11f, density))
                setPadding(dp(10), dp(9), dp(10), dp(9))
                isClickable = true
                isFocusable = true
            }
            webBtn.setOnClickListener { haptic(it); openExternalUrl("${EduSusuApi.BASE_URL}/mod/quiz/view.php?id=${q.cmId}") }
            body.addView(webBtn, lpMatchWrap())
        }
        dlg.show()
    }

    private fun showModuleDialog(courseName: String, mod: EduModule) {
        val (dlg, body) = makeDialog()
        body.addView(TextView(act).apply {
            text = "$courseName · ${modTypeLabel(mod.modName, mod.modPlural)}"
            textSize = 12f
            setTextColor(pal.accent)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }, lpMatchWrap(bottom = dp(4)))

        body.addView(TextView(act).apply {
            text = mod.name
            textSize = 16.5f
            setTextColor(pal.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }, lpMatchWrap(bottom = dp(10)))

        if (mod.description.isNotBlank()) {
            body.addView(TextView(act).apply {
                text = mod.description
                textSize = 13.5f
                setTextColor(pal.text2)
                setLineSpacing(dp(3).toFloat(), 1f)
            }, lpMatchWrap(bottom = dp(12)))
        }

        if (mod.files.isNotEmpty()) {
            body.addView(sectionHeader("Файлы материала"), lpMatchWrap(bottom = dp(6)))
            for (f in mod.files) {
                body.addView(fileRow(f), lpMatchWrap(bottom = dp(6)))
            }
        }

        val aiBtn = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = pal.ripple(pal.primaryBtnBg(13f, density))
            setPadding(dp(12), dp(11), dp(12), dp(11))
            isClickable = true
            isFocusable = true
        }
        aiBtn.addView(iconView(R.drawable.ic_sparkles, 15, pal.primaryFg))
        aiBtn.addView(TextView(act).apply {
            text = "Объяснить тему в ИИ"
            textSize = 13.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(pal.primaryFg)
            setPadding(dp(6), 0, 0, 0)
        })
        aiBtn.setOnClickListener {
            haptic(it)
            dlg.dismiss()
            onSendToAi("Объясни понятно и кратко тему «${mod.name}» по курсу «$courseName» из Электронного ЮУрГУ.${if (mod.description.isNotBlank()) "\nКонтекст: ${mod.description.take(600)}" else ""}")
        }
        body.addView(aiBtn, lpMatchWrap(top = dp(4), bottom = dp(8)))

        if (mod.url.isNotBlank()) {
            val webBtn = TextView(act).apply {
                text = "Открыть в браузере ↗"
                textSize = 12.5f
                gravity = Gravity.CENTER
                setTextColor(pal.muted)
                background = pal.ripple(pal.box(pal.badgeBg, pal.borderSoft, 11f, density))
                setPadding(dp(10), dp(9), dp(10), dp(9))
                isClickable = true
                isFocusable = true
            }
            webBtn.setOnClickListener { haptic(it); openExternalUrl(mod.url) }
            body.addView(webBtn, lpMatchWrap())
        }
        dlg.show()
    }

    private fun fileRow(f: EduModuleFile): View {
        val row = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = pal.ripple(pal.box(pal.surfaceRaised, pal.borderSoft, 12f, density))
            setPadding(dp(11), dp(9), dp(11), dp(9))
            isClickable = true
            isFocusable = true
        }
        row.addView(iconView(R.drawable.ic_download, 15, pal.accent))
        val col = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        col.addView(TextView(act).apply {
            text = f.name
            textSize = 13f
            setTextColor(pal.text)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.MIDDLE
        })
        val sz = formatSize(f.sizeBytes)
        if (sz.isNotBlank()) {
            col.addView(TextView(act).apply {
                text = sz
                textSize = 11f
                setTextColor(pal.muted)
            })
        }
        row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(8) })
        attachPressScale(row)
        row.setOnClickListener { haptic(row); openExternalUrl(f.url) }
        return row
    }

    private fun sectionHeader(title: String): TextView = TextView(act).apply {
        text = title
        textSize = 12.5f
        setTextColor(pal.muted)
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    }

    private fun emptyCard(msg: String): View = TextView(act).apply {
        text = msg
        textSize = 13.5f
        gravity = Gravity.CENTER
        setTextColor(pal.muted)
        background = pal.box(cardFill, pal.border, 16f, density)
        setPadding(dp(18), dp(22), dp(18), dp(22))
    }
}

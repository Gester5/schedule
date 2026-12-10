package ru.kchkpz.schedule

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

/** Поставляет карточки пар для прокручиваемых списков в полном (4×2 / 4×3 / 4×4) и мини-виджете (4×1). */
class WidgetService : RemoteViewsService() {
    companion object {
        const val EXTRA_MINI = "extra_mini_mode"
        const val DENSITY_COMPACT = 0
        const val DENSITY_SPACIOUS = 1
        const val DENSITY_ROOMY = 2
        private val densityByWidgetId = ConcurrentHashMap<Int, Int>()

        /** Возвращает реальные размеры виджета (widthDp, heightDp) с учётом Android 12+ OPTION_APPWIDGET_SIZES и ориентации. */
        fun resolveWidgetDimsDp(context: Context, opts: Bundle?): Pair<Int, Int> {
            val isLand = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            if (Build.VERSION.SDK_INT >= 31 && opts != null) {
                try {
                    @Suppress("DEPRECATION")
                    val sizes = opts.getParcelableArrayList<SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES)
                    if (!sizes.isNullOrEmpty()) {
                        val picked = if (sizes.size == 1) {
                            sizes[0]
                        } else if (isLand) {
                            sizes.maxByOrNull { it.width } ?: sizes[0]
                        } else {
                            sizes.maxByOrNull { it.height } ?: sizes[0]
                        }
                        val sw = picked.width.roundToInt()
                        val sh = picked.height.roundToInt()
                        if (sw > 40 && sh > 30) return sw to sh
                    }
                } catch (_: Exception) {}
            }
            val minW = opts?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0) ?: 0
            val maxW = opts?.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 0) ?: 0
            val minH = opts?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0) ?: 0
            val maxH = opts?.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0) ?: 0
            val wDp = if (isLand) (if (maxW > 0) maxW else minW) else (if (minW > 0) minW else maxW)
            val hDp = if (isLand) (if (minH > 0) minH else maxH) else (if (maxH > 0) maxH else minH)
            return (if (wDp > 0) wDp else 310) to (if (hDp > 0) hDp else 180)
        }

        /** Вычисляет доступную высоту списка пар (dp) для данного виджета. */
        fun computeAvailListHeightDp(context: Context, widgetId: Int, v: DayView?, hasBanner: Boolean = false): Int {
            val opts = try {
                if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                    AppWidgetManager.getInstance(context).getAppWidgetOptions(widgetId)
                } else null
            } catch (_: Exception) { null }
            val (_, hDp) = resolveWidgetDimsDp(context, opts)
            val st = v?.status
            val hasProg = !hasBanner && st != null && st.progress >= 0
            val statusH = if (hasBanner || st != null) (if (hasProg) 46 else 28) else 0
            val chromeH = 36 + statusH + 21 // шапка 36dp + статус + отступы 16dp + зазор 5dp
            return (hDp - chromeH).coerceAtLeast(56)
        }

        fun computeDensityForWidget(context: Context, widgetId: Int, v: DayView?, hasBanner: Boolean = false): Int {
            val availListH = computeAvailListHeightDp(context, widgetId, v, hasBanner)
            val lessonCount = (v?.lessons?.size ?: 0).coerceAtLeast(1)
            val dividers = (lessonCount - 1).coerceAtLeast(0) * 4
            val slotDp = (availListH - dividers) / lessonCount
            return when {
                lessonCount <= 3 && slotDp >= 70 -> DENSITY_ROOMY
                lessonCount <= 4 && slotDp >= 50 -> DENSITY_SPACIOUS
                else -> DENSITY_COMPACT
            }
        }

        /** Точный вертикальный padding карточки (dp), чтобы 1–4 пары заполняли виджет ровно без пустоты внизу. */
        fun computeItemVerticalPadDp(context: Context, widgetId: Int, v: DayView?, densityMode: Int): Int {
            val lessonCount = v?.lessons?.size ?: 0
            if (lessonCount <= 0) return 6
            val availListH = computeAvailListHeightDp(context, widgetId, v, hasBanner = false)
            val dividers = (lessonCount - 1).coerceAtLeast(0) * 4
            val slotDp = (availListH - dividers).toFloat() / lessonCount.toFloat()
            val contentH = when (densityMode) {
                DENSITY_ROOMY -> 37f
                DENSITY_SPACIOUS -> 33f
                else -> 29f
            }
            // Если пары влезают (до 4–5 пар при достаточной высоте) — равномерно распределяем высоту в отступы карточек
            return if (slotDp >= contentH + 10f) {
                ((slotDp - contentH) * 0.5f).roundToInt().coerceIn(5, 28)
            } else {
                when (densityMode) {
                    DENSITY_ROOMY -> 10
                    DENSITY_SPACIOUS -> 7
                    else -> 5
                }
            }
        }

        fun setWidgetDensity(widgetId: Int, mode: Int) {
            densityByWidgetId[widgetId] = mode.coerceIn(DENSITY_COMPACT, DENSITY_ROOMY)
        }

        fun getWidgetDensity(widgetId: Int): Int =
            densityByWidgetId[widgetId] ?: DENSITY_COMPACT
    }

    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory {
        val isMini = intent.getBooleanExtra(EXTRA_MINI, false)
        val widgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        return if (isMini) MiniFactory(applicationContext, widgetId) else FullFactory(applicationContext, widgetId)
    }
}

private fun compactLessonTimeRange(l: Lesson): String {
    val s = l.start
    val e = l.end
    if (s != null && e != null) {
        return "${s.hour}:${"%02d".format(s.minute)}–${e.hour}:${"%02d".format(e.minute)}"
    }
    return l.times.joinToString("  ")
}

private class FullFactory(
    private val c: Context,
    private val widgetId: Int
) : RemoteViewsService.RemoteViewsFactory {

    private var view: DayView? = null
    private var showTeacher: Boolean = true
    private var scaleDelta: Float = 0f
    private var densityMode: Int = WidgetService.DENSITY_COMPACT
    private var itemPadVDp: Int = 6
    private var pal: Palette = Theme.current(c)

    override fun onCreate() {}

    override fun onDataSetChanged() {
        view = try { Repo.view(c) } catch (_: Exception) { null }
        showTeacher = Repo.showTeacher(c)
        scaleDelta = when (Repo.textScale(c)) {
            0 -> -1f
            2 -> 1.5f
            else -> 0f
        }
        densityMode = WidgetService.computeDensityForWidget(c, widgetId, view)
        itemPadVDp = WidgetService.computeItemVerticalPadDp(c, widgetId, view, densityMode)
        WidgetService.setWidgetDensity(widgetId, densityMode)
        pal = Theme.current(c)
    }

    override fun onDestroy() {}

    override fun getCount(): Int = view?.lessons?.size ?: 0

    override fun getViewAt(position: Int): RemoteViews {
        val layoutRes = when (densityMode) {
            WidgetService.DENSITY_ROOMY -> R.layout.widget_item_roomy
            WidgetService.DENSITY_SPACIOUS -> R.layout.widget_item_spacious
            else -> R.layout.widget_item
        }
        val rv = RemoteViews(c.packageName, layoutRes)
        val v = view ?: return rv
        val l = v.lessons.getOrNull(position) ?: return rv
        val state = v.states.getOrNull(position) ?: LessonState.LATER

        val note = Repo.note(c, v.date?.toString(), l.n, v.group)
        val subjText = if (note.isNotBlank()) "${l.subject} ✎" else l.subject

        rv.setTextViewText(R.id.item_n, l.n.toString())
        rv.setTextViewText(R.id.item_subject, subjText)
        rv.setTextViewText(R.id.item_room, l.room)
        val hasRoom = l.room.isNotBlank()
        rv.setViewVisibility(R.id.item_room, if (hasRoom) View.VISIBLE else View.GONE)
        rv.setViewVisibility(R.id.item_pin, if (hasRoom) View.VISIBLE else View.GONE)
        val timeTxt = compactLessonTimeRange(l)
        rv.setTextViewText(R.id.item_time, timeTxt)
        rv.setViewVisibility(R.id.item_clock, if (timeTxt.isEmpty()) View.GONE else View.VISIBLE)
        val teacherText = if (showTeacher) l.teacher else ""
        rv.setTextViewText(R.id.item_teacher, teacherText)
        rv.setViewVisibility(R.id.item_teacher, if (teacherText.isNotBlank()) View.VISIBLE else View.GONE)

        val jointText = l.jointShort()
        rv.setTextViewText(R.id.item_joint, jointText)
        rv.setViewVisibility(R.id.item_joint, if (jointText.isNotBlank()) View.VISIBLE else View.GONE)

        val baseSubj = when (densityMode) {
            WidgetService.DENSITY_ROOMY -> 14f
            WidgetService.DENSITY_SPACIOUS -> 13.5f
            else -> 12.5f
        }
        val baseMeta = when (densityMode) {
            WidgetService.DENSITY_ROOMY -> 11.5f
            WidgetService.DENSITY_SPACIOUS -> 11f
            else -> 10.5f
        }
        rv.setTextViewTextSize(R.id.item_n, TypedValue.COMPLEX_UNIT_SP, baseSubj + scaleDelta)
        rv.setTextViewTextSize(R.id.item_subject, TypedValue.COMPLEX_UNIT_SP, baseSubj + scaleDelta)
        rv.setTextViewTextSize(R.id.item_room, TypedValue.COMPLEX_UNIT_SP, baseMeta + scaleDelta * 0.7f)
        rv.setTextViewTextSize(R.id.item_time, TypedValue.COMPLEX_UNIT_SP, baseMeta + scaleDelta * 0.7f)
        rv.setTextViewTextSize(R.id.item_teacher, TypedValue.COMPLEX_UNIT_SP, baseMeta + scaleDelta * 0.7f)
        rv.setTextViewTextSize(R.id.item_joint, TypedValue.COMPLEX_UNIT_SP, (baseMeta - 0.5f) + scaleDelta * 0.6f)

        when (state) {
            LessonState.NOW -> {
                rv.setInt(R.id.item_root, "setBackgroundResource", pal.cardNowRes)
                rv.setInt(R.id.item_n, "setBackgroundResource", pal.badgeNowRes)
                rv.setTextColor(R.id.item_n, pal.onAccent)
                rv.setTextColor(R.id.item_subject, pal.text)
                rv.setTextColor(R.id.item_room, pal.text)
                rv.setTextColor(R.id.item_time, pal.accentTime)
                rv.setTextColor(R.id.item_teacher, pal.text2)
                rv.setTextColor(R.id.item_joint, pal.accent)
                rv.setInt(R.id.item_pin, "setColorFilter", pal.accent)
                rv.setInt(R.id.item_clock, "setColorFilter", pal.accent)
            }
            LessonState.NEXT -> {
                rv.setInt(R.id.item_root, "setBackgroundResource", pal.cardNextRes)
                rv.setInt(R.id.item_n, "setBackgroundResource", pal.badgeBgRes)
                rv.setTextColor(R.id.item_n, pal.accent)
                rv.setTextColor(R.id.item_subject, pal.text)
                rv.setTextColor(R.id.item_room, pal.text)
                rv.setTextColor(R.id.item_time, pal.accentTime)
                rv.setTextColor(R.id.item_teacher, pal.muted)
                rv.setTextColor(R.id.item_joint, pal.accent)
                rv.setInt(R.id.item_pin, "setColorFilter", pal.accent)
                rv.setInt(R.id.item_clock, "setColorFilter", pal.accent)
            }
            LessonState.PAST -> {
                rv.setInt(R.id.item_root, "setBackgroundResource", pal.cardPastRes)
                rv.setInt(R.id.item_n, "setBackgroundResource", pal.badgeBgRes)
                rv.setTextColor(R.id.item_n, pal.dim)
                rv.setTextColor(R.id.item_subject, pal.dim)
                rv.setTextColor(R.id.item_room, pal.dim)
                rv.setTextColor(R.id.item_time, pal.faded)
                rv.setTextColor(R.id.item_teacher, pal.faded)
                rv.setTextColor(R.id.item_joint, pal.faded)
                rv.setInt(R.id.item_pin, "setColorFilter", pal.faded)
                rv.setInt(R.id.item_clock, "setColorFilter", pal.faded)
            }
            LessonState.LATER -> {
                rv.setInt(R.id.item_root, "setBackgroundResource", pal.cardBgRes)
                rv.setInt(R.id.item_n, "setBackgroundResource", pal.badgeBgRes)
                rv.setTextColor(R.id.item_n, pal.accent)
                rv.setTextColor(R.id.item_subject, pal.text)
                rv.setTextColor(R.id.item_room, pal.text2)
                rv.setTextColor(R.id.item_time, pal.muted)
                rv.setTextColor(R.id.item_teacher, pal.dim)
                rv.setTextColor(R.id.item_joint, pal.accent)
                rv.setInt(R.id.item_pin, "setColorFilter", pal.accent)
                rv.setInt(R.id.item_clock, "setColorFilter", pal.muted)
            }
        }
        // Вызываем setViewPadding строго ПОСЛЕ setBackgroundResource (иначе drawable сбрасывает отступы)
        val dens = c.resources.displayMetrics.density
        val padH = ((when (densityMode) {
            WidgetService.DENSITY_ROOMY -> 10f
            WidgetService.DENSITY_SPACIOUS -> 9f
            else -> 8f
        }) * dens).roundToInt()
        val padV = (itemPadVDp * dens).roundToInt()
        rv.setViewPadding(R.id.item_root, padH, padV, padH, padV)

        val fill = Intent().apply {
            v.date?.let { putExtra("date", it.toString()) }
        }
        rv.setOnClickFillInIntent(R.id.item_root, fill)
        return rv
    }

    override fun getLoadingView(): RemoteViews? = null
    override fun getViewTypeCount(): Int = 3
    override fun getItemId(position: Int): Long = position.toLong()
    override fun hasStableIds(): Boolean = false
}

private class MiniFactory(
    private val c: Context,
    private val widgetId: Int
) : RemoteViewsService.RemoteViewsFactory {

    private var view: DayView? = null
    private var showTeacher: Boolean = true
    private var miniAvailHDp: Int = 60
    private var pal: Palette = Theme.current(c)

    override fun onCreate() {}

    override fun onDataSetChanged() {
        view = try { Repo.view(c, selection = null) } catch (_: Exception) { null }
        showTeacher = Repo.showTeacher(c)
        val opts = try {
            if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                AppWidgetManager.getInstance(c).getAppWidgetOptions(widgetId)
            } else null
        } catch (_: Exception) { null }
        val (_, hDp) = WidgetService.resolveWidgetDimsDp(c, opts)
        miniAvailHDp = (hDp - 12).coerceIn(44, 100)
        pal = Theme.current(c)
    }

    override fun onDestroy() {}

    override fun getCount(): Int = view?.lessons?.size ?: 0

    override fun getViewAt(position: Int): RemoteViews {
        val rv = RemoteViews(c.packageName, R.layout.widget_mini_item)
        val v = view ?: return rv
        val l = v.lessons.getOrNull(position) ?: return rv
        val state = v.states.getOrNull(position) ?: LessonState.LATER
        val isNow = state == LessonState.NOW
        val isPast = state == LessonState.PAST
        val st = v.status
        val progBmp = if (isNow && st != null && st.progress >= 0) pal.progressBitmap(st.progress, 220, 8) else null

        val note = Repo.note(c, v.date?.toString(), l.n, v.group)
        val cardRes = when (state) {
            LessonState.NOW -> pal.cardNowRes
            LessonState.NEXT -> pal.cardNextRes
            LessonState.PAST -> pal.cardPastRes
            LessonState.LATER -> pal.cardBgRes
        }
        rv.setInt(R.id.mitem_root, "setBackgroundResource", cardRes)
        rv.setTextViewText(R.id.mitem_badge, l.n.toString())
        rv.setInt(R.id.mitem_badge, "setBackgroundResource", if (isNow) pal.badgeNowRes else pal.badgeBgRes)
        rv.setTextColor(R.id.mitem_badge, if (isNow) pal.onAccent else if (isPast) pal.dim else pal.accent)

        rv.setTextViewText(R.id.mitem_title, if (note.isNotBlank()) "${l.subject} ✎" else l.subject)
        rv.setTextColor(R.id.mitem_title, if (isPast) pal.dim else pal.text)

        val hasRoom = l.room.isNotBlank()
        rv.setViewVisibility(R.id.mitem_pin, if (hasRoom) View.VISIBLE else View.GONE)
        rv.setViewVisibility(R.id.mitem_room, if (hasRoom) View.VISIBLE else View.GONE)
        rv.setInt(R.id.mitem_pin, "setColorFilter", if (isPast) pal.faded else pal.accent)
        rv.setTextViewText(R.id.mitem_room, l.room)
        rv.setTextColor(R.id.mitem_room, if (isPast) pal.dim else pal.text2)

        if (progBmp != null && st != null) {
            rv.setViewVisibility(R.id.mitem_sub, View.GONE)
            rv.setViewVisibility(R.id.mitem_prog_row, View.VISIBLE)
            rv.setImageViewBitmap(R.id.mitem_progress, progBmp)
            rv.setTextViewText(R.id.mitem_elapsed, st.elapsed.replace("Прошло ", ""))
            rv.setTextColor(R.id.mitem_elapsed, pal.muted)
            rv.setTextViewText(R.id.mitem_remaining, st.remaining.replace("Осталось ", "ост. "))
            rv.setTextColor(R.id.mitem_remaining, pal.accent)
        } else {
            rv.setViewVisibility(R.id.mitem_prog_row, View.GONE)
            rv.setViewVisibility(R.id.mitem_sub, View.VISIBLE)
            val prefix = if (position == 0) (v.relative ?: Repo.weekdayShort(v.date ?: LocalDate.now())) else ""
            val timeTxt = compactLessonTimeRange(l)
            val tail = when {
                l.isJoint -> "совм. ${l.jointGroups.joinToString(",")}"
                showTeacher && l.teacher.isNotBlank() -> l.teacher
                else -> ""
            }
            val line = listOf(prefix, timeTxt, tail).filter { it.isNotBlank() }.joinToString("  |  ")
            rv.setTextViewText(R.id.mitem_sub, line)
            rv.setTextColor(R.id.mitem_sub, if (isPast) pal.faded else pal.muted)
        }

        val dens = c.resources.displayMetrics.density
        val miniContentH = if (progBmp != null && st != null) 42f else 31f
        val miniPadV = (((miniAvailHDp - miniContentH) * 0.5f).roundToInt().coerceIn(5, 22) * dens).roundToInt()
        val miniPadH = (8f * dens).roundToInt()
        rv.setViewPadding(R.id.mitem_root, miniPadH, miniPadV, miniPadH, miniPadV)

        val fill = Intent().apply {
            v.date?.let { putExtra("date", it.toString()) }
        }
        rv.setOnClickFillInIntent(R.id.mitem_root, fill)
        return rv
    }

    override fun getLoadingView(): RemoteViews? = null
    override fun getViewTypeCount(): Int = 1
    override fun getItemId(position: Int): Long = position.toLong()
    override fun hasStableIds(): Boolean = false
}

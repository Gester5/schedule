package ru.kchkpz.schedule

import android.content.Context
import android.content.Intent
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService

/** Поставляет карточки пар для прокручиваемого списка в виджете. */
class WidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory = Factory(applicationContext)
}

private class Factory(private val c: Context) : RemoteViewsService.RemoteViewsFactory {

    private var view: DayView? = null
    private var showTeacher: Boolean = true
    private var scaleDelta: Float = 0f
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
        pal = Theme.current(c)
    }

    override fun onDestroy() {}

    override fun getCount(): Int = view?.lessons?.size ?: 0

    override fun getViewAt(position: Int): RemoteViews {
        val rv = RemoteViews(c.packageName, R.layout.widget_item)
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
        rv.setTextViewText(R.id.item_time, l.times.joinToString(" · "))
        rv.setViewVisibility(R.id.item_clock, if (l.times.isEmpty()) View.GONE else View.VISIBLE)
        val teacherText = if (showTeacher) l.teacher else ""
        rv.setTextViewText(R.id.item_teacher, teacherText)
        rv.setViewVisibility(R.id.item_teacher, if (teacherText.isNotBlank()) View.VISIBLE else View.GONE)

        val jointText = l.jointShort()
        rv.setTextViewText(R.id.item_joint, jointText)
        rv.setViewVisibility(R.id.item_joint, if (jointText.isNotBlank()) View.VISIBLE else View.GONE)

        rv.setTextViewTextSize(R.id.item_n, TypedValue.COMPLEX_UNIT_SP, 13f + scaleDelta)
        rv.setTextViewTextSize(R.id.item_subject, TypedValue.COMPLEX_UNIT_SP, 13f + scaleDelta)
        rv.setTextViewTextSize(R.id.item_room, TypedValue.COMPLEX_UNIT_SP, 11f + scaleDelta * 0.7f)
        rv.setTextViewTextSize(R.id.item_time, TypedValue.COMPLEX_UNIT_SP, 11f + scaleDelta * 0.7f)
        rv.setTextViewTextSize(R.id.item_teacher, TypedValue.COMPLEX_UNIT_SP, 11f + scaleDelta * 0.7f)
        rv.setTextViewTextSize(R.id.item_joint, TypedValue.COMPLEX_UNIT_SP, 10.5f + scaleDelta * 0.6f)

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
        val fill = Intent().apply {
            v.date?.let { putExtra("date", it.toString()) }
        }
        rv.setOnClickFillInIntent(R.id.item_root, fill)
        return rv
    }

    override fun getLoadingView(): RemoteViews? = null
    override fun getViewTypeCount(): Int = 1
    override fun getItemId(position: Int): Long = position.toLong()
    override fun hasStableIds(): Boolean = false
}

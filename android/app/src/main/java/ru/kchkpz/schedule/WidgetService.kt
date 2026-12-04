package ru.kchkpz.schedule

import android.content.Context
import android.content.Intent
import android.graphics.Color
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

    private val accent = Color.parseColor("#38BDF8")
    private val accentLight = Color.parseColor("#BAE6FD")
    private val bg = Color.parseColor("#0F172A")
    private val text = Color.parseColor("#F1F5F9")
    private val text2 = Color.parseColor("#CBD5E1")
    private val muted = Color.parseColor("#94A3B8")
    private val dim = Color.parseColor("#64748B")
    private val faded = Color.parseColor("#475569")

    override fun onCreate() {}

    override fun onDataSetChanged() {
        view = try { Repo.view(c) } catch (e: Exception) { null }
        showTeacher = Repo.showTeacher(c)
        scaleDelta = when (Repo.textScale(c)) {
            0 -> -1f
            2 -> 1.5f
            else -> 0f
        }
    }

    override fun onDestroy() {}

    override fun getCount(): Int = view?.lessons?.size ?: 0

    override fun getViewAt(position: Int): RemoteViews {
        val rv = RemoteViews(c.packageName, R.layout.widget_item)
        val v = view ?: return rv
        val l = v.lessons.getOrNull(position) ?: return rv
        val state = v.states.getOrNull(position) ?: LessonState.LATER

        rv.setTextViewText(R.id.item_n, l.n.toString())
        rv.setTextViewText(R.id.item_subject, l.subject)
        rv.setTextViewText(R.id.item_room, l.room)
        val hasRoom = l.room.isNotBlank()
        rv.setViewVisibility(R.id.item_room, if (hasRoom) View.VISIBLE else View.GONE)
        rv.setViewVisibility(R.id.item_pin, if (hasRoom) View.VISIBLE else View.GONE)
        rv.setTextViewText(R.id.item_time, l.times.joinToString(" · "))
        rv.setViewVisibility(R.id.item_clock, if (l.times.isEmpty()) View.GONE else View.VISIBLE)
        val teacherText = if (showTeacher) l.teacher else ""
        rv.setTextViewText(R.id.item_teacher, teacherText)
        rv.setViewVisibility(R.id.item_teacher, if (teacherText.isNotBlank()) View.VISIBLE else View.GONE)

        rv.setTextViewTextSize(R.id.item_n, TypedValue.COMPLEX_UNIT_SP, 13f + scaleDelta)
        rv.setTextViewTextSize(R.id.item_subject, TypedValue.COMPLEX_UNIT_SP, 13f + scaleDelta)
        rv.setTextViewTextSize(R.id.item_room, TypedValue.COMPLEX_UNIT_SP, 11f + scaleDelta * 0.7f)
        rv.setTextViewTextSize(R.id.item_time, TypedValue.COMPLEX_UNIT_SP, 11f + scaleDelta * 0.7f)
        rv.setTextViewTextSize(R.id.item_teacher, TypedValue.COMPLEX_UNIT_SP, 11f + scaleDelta * 0.7f)

        when (state) {
            LessonState.NOW -> {
                rv.setInt(R.id.item_root, "setBackgroundResource", R.drawable.card_now)
                rv.setInt(R.id.item_n, "setBackgroundResource", R.drawable.badge_now)
                rv.setTextColor(R.id.item_n, bg)
                rv.setTextColor(R.id.item_subject, text)
                rv.setTextColor(R.id.item_room, text)
                rv.setTextColor(R.id.item_time, accentLight)
                rv.setTextColor(R.id.item_teacher, text2)
                rv.setInt(R.id.item_pin, "setColorFilter", accent)
                rv.setInt(R.id.item_clock, "setColorFilter", accent)
            }
            LessonState.NEXT -> {
                rv.setInt(R.id.item_root, "setBackgroundResource", R.drawable.card_next)
                rv.setInt(R.id.item_n, "setBackgroundResource", R.drawable.badge_bg)
                rv.setTextColor(R.id.item_n, accent)
                rv.setTextColor(R.id.item_subject, text)
                rv.setTextColor(R.id.item_room, text)
                rv.setTextColor(R.id.item_time, accentLight)
                rv.setTextColor(R.id.item_teacher, muted)
                rv.setInt(R.id.item_pin, "setColorFilter", accent)
                rv.setInt(R.id.item_clock, "setColorFilter", accent)
            }
            LessonState.PAST -> {
                rv.setInt(R.id.item_root, "setBackgroundResource", R.drawable.card_past)
                rv.setInt(R.id.item_n, "setBackgroundResource", R.drawable.badge_bg)
                rv.setTextColor(R.id.item_n, dim)
                rv.setTextColor(R.id.item_subject, dim)
                rv.setTextColor(R.id.item_room, dim)
                rv.setTextColor(R.id.item_time, faded)
                rv.setTextColor(R.id.item_teacher, faded)
                rv.setInt(R.id.item_pin, "setColorFilter", faded)
                rv.setInt(R.id.item_clock, "setColorFilter", faded)
            }
            LessonState.LATER -> {
                rv.setInt(R.id.item_root, "setBackgroundResource", R.drawable.card_bg)
                rv.setInt(R.id.item_n, "setBackgroundResource", R.drawable.badge_bg)
                rv.setTextColor(R.id.item_n, accent)
                rv.setTextColor(R.id.item_subject, text)
                rv.setTextColor(R.id.item_room, text2)
                rv.setTextColor(R.id.item_time, muted)
                rv.setTextColor(R.id.item_teacher, dim)
                rv.setInt(R.id.item_pin, "setColorFilter", accent)
                rv.setInt(R.id.item_clock, "setColorFilter", muted)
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

package ru.kchkpz.schedule

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews

class ScheduleWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, mgr: AppWidgetManager, ids: IntArray) {
        doUpdate(context, goAsync())
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_DATE_CHANGED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED -> doUpdate(context, goAsync())
            else -> super.onReceive(context, intent)
        }
    }

    private fun doUpdate(context: Context, pending: BroadcastReceiver.PendingResult) {
        draw(context) // сразу показываем кэш (день мог смениться)
        Thread {
            try {
                if (Repo.fetch(context)) draw(context)
            } catch (_: Exception) {
            } finally {
                pending.finish()
            }
        }.start()
    }

    companion object {
        private val ROWS = intArrayOf(
            R.id.row0, R.id.row1, R.id.row2, R.id.row3,
            R.id.row4, R.id.row5, R.id.row6, R.id.row7
        )
        private val NUMS = intArrayOf(
            R.id.n0, R.id.n1, R.id.n2, R.id.n3, R.id.n4, R.id.n5, R.id.n6, R.id.n7
        )
        private val SUBJ = intArrayOf(
            R.id.s0, R.id.s1, R.id.s2, R.id.s3, R.id.s4, R.id.s5, R.id.s6, R.id.s7
        )
        private val INFO = intArrayOf(
            R.id.r0, R.id.r1, R.id.r2, R.id.r3, R.id.r4, R.id.r5, R.id.r6, R.id.r7
        )
        private val TIMES = intArrayOf(
            R.id.t0, R.id.t1, R.id.t2, R.id.t3, R.id.t4, R.id.t5, R.id.t6, R.id.t7
        )

        fun draw(context: Context) {
            val mgr = AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(ComponentName(context, ScheduleWidget::class.java))
            if (ids.isEmpty()) return

            val v = try {
                Repo.view(context)
            } catch (e: Exception) {
                DayView("Расписание", "", emptyList(), "Ошибка чтения данных")
            }

            val views = RemoteViews(context.packageName, R.layout.widget)
            views.setTextViewText(R.id.head_day, v.weekday)
            views.setTextViewText(R.id.head_date, v.date)

            val shown = v.lessons.take(8)
            val sp = when {
                shown.size <= 3 -> 13f
                shown.size == 4 -> 12f
                shown.size == 5 -> 11f
                shown.size == 6 -> 10f
                else -> 9f
            }
            for (i in ROWS.indices) {
                if (i < shown.size) {
                    val l = shown[i]
                    views.setViewVisibility(ROWS[i], View.VISIBLE)
                    views.setTextViewText(NUMS[i], l.n.toString())
                    views.setTextViewText(SUBJ[i], l.subject)
                    val surname = l.teacher.trim().substringBefore(' ')
                    val info = listOf(l.room, surname).filter { it.isNotBlank() }.joinToString(" · ")
                    views.setTextViewText(INFO[i], info)
                    views.setTextViewText(TIMES[i], l.times.joinToString("  ·  "))
                    views.setTextViewTextSize(INFO[i], TypedValue.COMPLEX_UNIT_SP, sp - 1f)
                    views.setTextViewTextSize(NUMS[i], TypedValue.COMPLEX_UNIT_SP, sp)
                    views.setTextViewTextSize(SUBJ[i], TypedValue.COMPLEX_UNIT_SP, sp)
                    views.setTextViewTextSize(TIMES[i], TypedValue.COMPLEX_UNIT_SP, sp - 1f)
                } else {
                    views.setViewVisibility(ROWS[i], View.GONE)
                }
            }
            if (v.message != null) {
                views.setViewVisibility(R.id.msg, View.VISIBLE)
                views.setTextViewText(R.id.msg, v.message)
            } else {
                views.setViewVisibility(R.id.msg, View.GONE)
            }

            val open = PendingIntent.getActivity(
                context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_root, open)
            mgr.updateAppWidget(ids, views)
        }
    }
}

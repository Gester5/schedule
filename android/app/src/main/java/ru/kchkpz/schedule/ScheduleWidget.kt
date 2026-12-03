package ru.kchkpz.schedule

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.text.SpannableString
import android.text.Spanned
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import java.time.LocalDateTime
import java.time.ZoneId

class ScheduleWidget : AppWidgetProvider() {

    override fun onEnabled(context: Context) {
        FetchJobService.schedule(context)
    }

    override fun onUpdate(context: Context, mgr: AppWidgetManager, ids: IntArray) {
        FetchJobService.schedule(context)
        doUpdate(context, goAsync())
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_REDRAW,
            Intent.ACTION_BOOT_COMPLETED -> draw(context)
            Intent.ACTION_DATE_CHANGED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED -> doUpdate(context, goAsync())
            else -> super.onReceive(context, intent)
        }
    }

    private fun doUpdate(context: Context, pending: BroadcastReceiver.PendingResult) {
        draw(context) // сразу показываем кэш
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
        const val ACTION_REDRAW = "ru.kchkpz.schedule.REDRAW"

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

        private fun styled(text: String, bold: Boolean): CharSequence {
            if (!bold || text.isEmpty()) return text
            val sp = SpannableString(text)
            sp.setSpan(StyleSpan(Typeface.BOLD), 0, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            return sp
        }

        fun draw(context: Context) {
            val mgr = AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(ComponentName(context, ScheduleWidget::class.java))
            if (ids.isEmpty()) return

            val v = try {
                Repo.view(context)
            } catch (e: Exception) {
                DayView("Расписание", "", null, emptyList(), "Ошибка чтения данных", null)
            }

            val views = RemoteViews(context.packageName, R.layout.widget)
            views.setTextViewText(R.id.head_day, v.weekday)
            val dateLine = (if (v.relative != null) v.relative + " · " else "") + v.date
            views.setTextViewText(R.id.head_date, dateLine)

            val shown = v.lessons.take(8)
            val (big, small) = when {
                shown.size <= 3 -> 13f to 11f
                shown.size == 4 -> 12f to 10.5f
                shown.size == 5 -> 11f to 10f
                shown.size == 6 -> 10.5f to 9.5f
                else -> 9.5f to 9f
            }
            for (i in ROWS.indices) {
                if (i < shown.size) {
                    val l = shown[i]
                    val info = listOf(l.room, l.teacher).filter { it.isNotBlank() }.joinToString(" · ")
                    views.setViewVisibility(ROWS[i], View.VISIBLE)
                    val bold = i == v.current
                    views.setTextViewText(NUMS[i], styled(l.n.toString(), bold))
                    views.setTextViewText(SUBJ[i], styled(l.subject, bold))
                    views.setTextViewText(INFO[i], styled(info, bold))
                    views.setTextViewText(TIMES[i], styled(l.times.joinToString("  ·  "), bold))
                    views.setViewVisibility(TIMES[i], if (l.times.isEmpty()) View.GONE else View.VISIBLE)
                    views.setTextViewTextSize(NUMS[i], TypedValue.COMPLEX_UNIT_SP, big)
                    views.setTextViewTextSize(SUBJ[i], TypedValue.COMPLEX_UNIT_SP, big)
                    views.setTextViewTextSize(INFO[i], TypedValue.COMPLEX_UNIT_SP, small)
                    views.setTextViewTextSize(TIMES[i], TypedValue.COMPLEX_UNIT_SP, small)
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

            scheduleRedraw(context, v.redrawAt)
        }

        /** Перерисовать виджет сразу после конца последней пары (чтобы показать завтра). */
        private fun scheduleRedraw(context: Context, at: LocalDateTime?) {
            try {
                val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
                val pi = PendingIntent.getBroadcast(
                    context, 1,
                    Intent(context, ScheduleWidget::class.java).setAction(ACTION_REDRAW),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
                am.cancel(pi)
                if (at != null) {
                    val ms = at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                    if (ms > System.currentTimeMillis()) {
                        am.setAndAllowWhileIdle(AlarmManager.RTC, ms, pi)
                    }
                }
            } catch (_: Exception) {
            }
        }
    }
}

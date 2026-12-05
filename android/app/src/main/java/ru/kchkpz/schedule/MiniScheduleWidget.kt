package ru.kchkpz.schedule

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews

/** Компактный мини-виджет 4×1: одна полоска с текущей или ближайшей парой. */
class MiniScheduleWidget : AppWidgetProvider() {

    override fun onEnabled(context: Context) {
        FetchJobService.schedule(context)
        Notifier.scheduleNextReminder(context)
        ScheduleWidget.draw(context)
    }

    override fun onUpdate(context: Context, mgr: AppWidgetManager, ids: IntArray) {
        FetchJobService.schedule(context)
        doUpdate(context, goAsync())
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_REFRESH -> refresh(context, goAsync())
            Intent.ACTION_BOOT_COMPLETED -> {
                FetchJobService.schedule(context)
                ScheduleWidget.draw(context)
            }
            Intent.ACTION_DATE_CHANGED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED -> doUpdate(context, goAsync())
            else -> super.onReceive(context, intent)
        }
    }

    private fun doUpdate(context: Context, pending: BroadcastReceiver.PendingResult) {
        ScheduleWidget.draw(context)
        Thread {
            try {
                if (Repo.fetch(context, notifyIfChanged = true)) {
                    ScheduleWidget.draw(context)
                }
            } catch (_: Exception) {
            } finally {
                pending.finish()
            }
        }.start()
    }

    private fun refresh(context: Context, pending: BroadcastReceiver.PendingResult) {
        draw(context, loading = true)
        Thread {
            try {
                Repo.fetch(context, notifyIfChanged = true)
                ScheduleWidget.draw(context)
            } catch (_: Exception) {
                draw(context, loading = false)
            } finally {
                pending.finish()
            }
        }.start()
    }

    companion object {
        const val ACTION_REFRESH = "ru.kchkpz.schedule.MINI_REFRESH"

        fun draw(context: Context, loading: Boolean = false) {
            val mgr = AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(ComponentName(context, MiniScheduleWidget::class.java))
            if (ids.isEmpty()) return

            // Мини-виджет всегда показывает актуальную «сейчас/завтра» пару (без ручного смещения 4×3)
            val v = try {
                Repo.view(context, selection = null)
            } catch (_: Exception) {
                DayView(null, "Расписание", "", null, emptyList(), emptyList(), null, "Ошибка данных", null)
            }

            val pal = Theme.current(context)
            val bgAlpha = (Repo.bgAlpha(context) * 255 / 100).coerceIn(85, 255)
            val customBgBmp = CustomBg.renderWidgetBackground(context, mini = true, light = pal.light)
            val activeIdx = v.states.indexOfFirst { it == LessonState.NOW || it == LessonState.NEXT }
                .let { if (it >= 0) it else 0 }
            val lesson = v.lessons.getOrNull(activeIdx)
            val state = v.states.getOrNull(activeIdx) ?: LessonState.LATER
            val isNow = state == LessonState.NOW
            val st = v.status

            val openIntent = Intent(context, MainActivity::class.java).apply {
                v.date?.let { putExtra("date", it.toString()) }
            }
            val openPi = PendingIntent.getActivity(
                context, 30, openIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val refreshPi = PendingIntent.getBroadcast(
                context, 31,
                Intent(context, MiniScheduleWidget::class.java).setAction(ACTION_REFRESH),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )

            val progBmp = if (st != null && st.progress >= 0) pal.progressBitmap(st.progress, 260, 10) else null

            for (id in ids) {
                val rv = RemoteViews(context.packageName, R.layout.widget_mini)
                if (customBgBmp != null) {
                    rv.setImageViewBitmap(R.id.mini_bg, customBgBmp)
                } else {
                    rv.setImageViewResource(R.id.mini_bg, pal.widgetBgRes)
                }
                rv.setInt(R.id.mini_bg, "setImageAlpha", bgAlpha)
                rv.setImageViewResource(R.id.mini_border, pal.widgetBorderRes)

                val grpBadgeText = when {
                    lesson == null || !lesson.isJoint -> v.group
                    lesson.jointGroups.size == 1 -> "${v.group}+${lesson.jointGroups[0]}"
                    else -> "${v.group}+${lesson.jointGroups.size}"
                }
                rv.setTextViewText(R.id.mini_group, grpBadgeText)
                rv.setTextColor(R.id.mini_group, if (lesson?.isJoint == true) pal.accent else pal.muted)
                rv.setInt(R.id.mini_group, "setBackgroundResource", pal.badgeBgRes)

                rv.setInt(R.id.mini_refresh, "setBackgroundResource", pal.btnIconRes)
                rv.setInt(R.id.mini_refresh, "setColorFilter", if (loading) pal.accent else pal.text2)
                rv.setOnClickPendingIntent(R.id.mini_refresh, refreshPi)
                rv.setOnClickPendingIntent(R.id.mini_root, openPi)

                if (lesson == null) {
                    rv.setTextViewText(R.id.mini_badge, "—")
                    rv.setInt(R.id.mini_badge, "setBackgroundResource", pal.badgeBgRes)
                    rv.setTextColor(R.id.mini_badge, pal.muted)
                    rv.setTextViewText(R.id.mini_title, v.message ?: "Пар нет")
                    rv.setTextColor(R.id.mini_title, pal.text)
                    rv.setViewVisibility(R.id.mini_pin, View.GONE)
                    rv.setViewVisibility(R.id.mini_room, View.GONE)
                    rv.setViewVisibility(R.id.mini_prog_row, View.GONE)
                    rv.setViewVisibility(R.id.mini_sub, View.VISIBLE)
                    rv.setTextViewText(R.id.mini_sub, "${v.weekday}, ${v.dateText}")
                    rv.setTextColor(R.id.mini_sub, pal.muted)
                } else {
                    val note = Repo.note(context, v.date?.toString(), lesson.n, v.group)
                    rv.setTextViewText(R.id.mini_badge, lesson.n.toString())
                    rv.setInt(R.id.mini_badge, "setBackgroundResource", if (isNow) pal.badgeNowRes else pal.badgeBgRes)
                    rv.setTextColor(R.id.mini_badge, if (isNow) pal.onAccent else pal.accent)

                    rv.setTextViewText(R.id.mini_title, if (note.isNotBlank()) "${lesson.subject} ✎" else lesson.subject)
                    rv.setTextColor(R.id.mini_title, pal.text)

                    val hasRoom = lesson.room.isNotBlank()
                    rv.setViewVisibility(R.id.mini_pin, if (hasRoom) View.VISIBLE else View.GONE)
                    rv.setViewVisibility(R.id.mini_room, if (hasRoom) View.VISIBLE else View.GONE)
                    rv.setInt(R.id.mini_pin, "setColorFilter", pal.accent)
                    rv.setTextViewText(R.id.mini_room, lesson.room)
                    rv.setTextColor(R.id.mini_room, pal.text2)

                    if (progBmp != null && st != null) {
                        rv.setViewVisibility(R.id.mini_sub, View.GONE)
                        rv.setViewVisibility(R.id.mini_prog_row, View.VISIBLE)
                        rv.setImageViewBitmap(R.id.mini_progress, progBmp)
                        rv.setTextViewText(R.id.mini_elapsed, st.elapsed.replace("Прошло ", ""))
                        rv.setTextColor(R.id.mini_elapsed, pal.muted)
                        rv.setTextViewText(R.id.mini_remaining, st.remaining.replace("Осталось ", "ост. "))
                        rv.setTextColor(R.id.mini_remaining, pal.accent)
                    } else {
                        rv.setViewVisibility(R.id.mini_prog_row, View.GONE)
                        rv.setViewVisibility(R.id.mini_sub, View.VISIBLE)
                        val prefix = v.relative ?: Repo.weekdayShort(v.date ?: java.time.LocalDate.now())
                        val times = lesson.times.joinToString(" · ")
                        val joint = if (lesson.isJoint) "совм. ${lesson.jointGroups.joinToString(",")}" else ""
                        val line = listOf(prefix, times, joint).filter { it.isNotBlank() }.joinToString("  ·  ")
                        rv.setTextViewText(R.id.mini_sub, line)
                        rv.setTextColor(R.id.mini_sub, pal.muted)
                    }
                }
                mgr.updateAppWidget(id, rv)
            }
        }
    }
}

package ru.kchkpz.schedule

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Единый адаптивный виджет расписания:
 * в обычном размере (4×2 / 4×3 / 4×4) показывает полный список пар,
 * а при уменьшении по высоте до 1 строки (4×1) автоматически переключается в компактный мини-режим.
 */
class ScheduleWidget : AppWidgetProvider() {

    override fun onEnabled(context: Context) {
        FetchJobService.schedule(context)
        Notifier.scheduleNextReminder(context)
        Notifier.scheduleAllCustomReminders(context)
    }

    override fun onUpdate(context: Context, mgr: AppWidgetManager, ids: IntArray) {
        FetchJobService.schedule(context)
        doUpdate(context, goAsync())
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        mgr: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        super.onAppWidgetOptionsChanged(context, mgr, appWidgetId, newOptions)
        draw(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_REDRAW -> draw(context)
            Notifier.ACTION_REMIND -> Notifier.handleRemindBroadcast(context, intent)
            Notifier.ACTION_CUSTOM_REMIND -> Notifier.handleCustomRemindBroadcast(context, intent)
            Intent.ACTION_BOOT_COMPLETED -> {
                FetchJobService.schedule(context)
                Notifier.scheduleNextReminder(context)
                Notifier.scheduleAllCustomReminders(context)
                draw(context)
            }
            ACTION_PREV -> {
                Repo.navigate(context, -1); draw(context)
            }
            ACTION_NEXT -> {
                Repo.navigate(context, +1); draw(context)
            }
            ACTION_TODAY -> {
                Repo.select(context, null); draw(context)
            }
            ACTION_REFRESH -> refresh(context, goAsync())
            Intent.ACTION_DATE_CHANGED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED -> doUpdate(context, goAsync())
            else -> super.onReceive(context, intent)
        }
    }

    private fun doUpdate(context: Context, pending: BroadcastReceiver.PendingResult) {
        draw(context)
        Thread {
            try {
                if (Repo.fetch(context, notifyIfChanged = true)) {
                    draw(context)
                    Notifier.scheduleNextReminder(context)
                }
            } catch (_: Exception) {
            } finally {
                pending.finish()
            }
        }.start()
    }

    private fun refresh(context: Context, pending: BroadcastReceiver.PendingResult) {
        draw(context, note = "Обновление…", loading = true)
        Thread {
            val ok = try { Repo.fetch(context, notifyIfChanged = true) } catch (_: Exception) { false }
            try {
                if (ok) Notifier.scheduleNextReminder(context)
                draw(context, note = if (ok) null else "Нет сети · показаны сохранённые данные")
            } finally {
                pending.finish()
            }
        }.start()
    }

    companion object {
        const val ACTION_REDRAW = "ru.kchkpz.schedule.REDRAW"
        const val ACTION_PREV = "ru.kchkpz.schedule.PREV"
        const val ACTION_NEXT = "ru.kchkpz.schedule.NEXT"
        const val ACTION_TODAY = "ru.kchkpz.schedule.TODAY"
        const val ACTION_REFRESH = "ru.kchkpz.schedule.REFRESH"

        private fun broadcast(context: Context, action: String, code: Int): PendingIntent =
            PendingIntent.getBroadcast(
                context, code,
                Intent(context, ScheduleWidget::class.java).setAction(action),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )

        private fun openApp(context: Context, dateIso: String? = null, reqCode: Int = 0): PendingIntent {
            val intent = Intent(context, MainActivity::class.java)
            if (dateIso != null) intent.putExtra("date", dateIso)
            return PendingIntent.getActivity(
                context, reqCode, intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
        }

        fun statusIcon(kind: StatusKind): Int = when (kind) {
            StatusKind.NOW -> R.drawable.ic_clock
            StatusKind.BREAK -> R.drawable.ic_coffee
            StatusKind.BEFORE -> R.drawable.ic_clock
            StatusKind.DAY -> R.drawable.ic_calendar
            StatusKind.DONE -> R.drawable.ic_check
        }

        /** Компактный режим 4×1 (при уменьшении высоты виджета < 125 dp). */
        private fun buildCompactMiniViews(
            context: Context,
            v: DayView,
            pal: Palette,
            bgAlpha: Int,
            loading: Boolean
        ): RemoteViews {
            val rv = RemoteViews(context.packageName, R.layout.widget_mini)
            val customMiniBg = CustomBg.renderWidgetBackground(context, mini = true, light = pal.light)
            if (customMiniBg != null) {
                rv.setImageViewBitmap(R.id.mini_bg, customMiniBg)
            } else {
                rv.setImageViewResource(R.id.mini_bg, pal.widgetBgRes)
            }
            rv.setInt(R.id.mini_bg, "setImageAlpha", bgAlpha)
            rv.setImageViewResource(R.id.mini_border, pal.widgetBorderRes)

            val activeIdx = v.states.indexOfFirst { it == LessonState.NOW || it == LessonState.NEXT }
                .let { if (it >= 0) it else 0 }
            val lesson = v.lessons.getOrNull(activeIdx)
            val state = v.states.getOrNull(activeIdx) ?: LessonState.LATER
            val isNow = state == LessonState.NOW
            val st = v.status
            val progBmp = if (st != null && st.progress >= 0) pal.progressBitmap(st.progress, 260, 10) else null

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
            rv.setOnClickPendingIntent(R.id.mini_refresh, broadcast(context, ACTION_REFRESH, 13))
            rv.setOnClickPendingIntent(R.id.mini_root, openApp(context, v.date?.toString(), 30))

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
                    val prefix = v.relative ?: Repo.weekdayShort(v.date ?: LocalDate.now())
                    val times = lesson.times.joinToString(" · ")
                    val joint = if (lesson.isJoint) "совм. ${lesson.jointGroups.joinToString(",")}" else ""
                    val line = listOf(prefix, times, joint).filter { it.isNotBlank() }.joinToString("  ·  ")
                    rv.setTextViewText(R.id.mini_sub, line)
                    rv.setTextColor(R.id.mini_sub, pal.muted)
                }
            }
            return rv
        }

        fun draw(context: Context, note: String? = null, loading: Boolean = false) {
            try {
            val mgr = AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(ComponentName(context, ScheduleWidget::class.java))
            if (ids.isEmpty()) return

            val v = try {
                Repo.view(context)
            } catch (_: Exception) {
                DayView(
                    null, "Расписание", "", null, emptyList(), emptyList(),
                    null, "Ошибка чтения данных", null
                )
            }
            val vAuto by lazy {
                try { Repo.view(context, selection = null) } catch (_: Exception) { v }
            }

            val pal = Theme.current(context)
            val bgAlpha = (Repo.bgAlpha(context) * 255 / 100).coerceIn(85, 255)
            val customBgBmp by lazy { CustomBg.renderWidgetBackground(context, mini = false, light = pal.light) }
            val dateIso = v.date?.toString()
            val progBmp = if (note == null && v.status != null && v.status.progress >= 0) {
                pal.progressBitmap(v.status.progress)
            } else null

            val fullIds = ArrayList<Int>(ids.size)
            for (id in ids) {
                val opts = mgr.getAppWidgetOptions(id)
                val minH = opts?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 180) ?: 180
                if (minH in 1..125) {
                    mgr.updateAppWidget(id, buildCompactMiniViews(context, vAuto, pal, bgAlpha, loading))
                    continue
                }
                fullIds.add(id)

                val views = RemoteViews(context.packageName, R.layout.widget)
                if (customBgBmp != null) {
                    views.setImageViewBitmap(R.id.bg_fill, customBgBmp)
                } else {
                    views.setImageViewResource(R.id.bg_fill, pal.widgetBgRes)
                }
                views.setInt(R.id.bg_fill, "setImageAlpha", bgAlpha)
                views.setImageViewResource(R.id.bg_border, pal.widgetBorderRes)

                // шапка
                views.setTextViewText(R.id.head_day, v.weekday)
                views.setTextColor(R.id.head_day, pal.text)
                views.setTextViewText(R.id.head_group, v.group)
                views.setTextColor(R.id.head_group, pal.muted)
                views.setInt(R.id.head_group, "setBackgroundResource", pal.badgeBgRes)
                views.setTextViewText(R.id.head_date, v.dateText)
                views.setTextColor(R.id.head_date, pal.muted)
                if (v.relative != null) {
                    views.setViewVisibility(R.id.head_rel, View.VISIBLE)
                    views.setTextViewText(R.id.head_rel, v.relative)
                    views.setTextColor(R.id.head_rel, pal.accent)
                    views.setInt(R.id.head_rel, "setBackgroundResource", pal.pillAccentRes)
                } else {
                    views.setViewVisibility(R.id.head_rel, View.GONE)
                }

                // кнопки
                views.setInt(R.id.btn_prev, "setBackgroundResource", pal.btnIconRes)
                views.setInt(R.id.btn_next, "setBackgroundResource", pal.btnIconRes)
                views.setInt(R.id.btn_refresh, "setBackgroundResource", pal.btnIconRes)
                views.setInt(R.id.btn_prev, "setColorFilter", pal.text2)
                views.setInt(R.id.btn_next, "setColorFilter", pal.text2)
                views.setInt(R.id.btn_prev, "setImageAlpha", if (v.prevDate != null) 255 else 70)
                views.setInt(R.id.btn_next, "setImageAlpha", if (v.nextDate != null) 255 else 70)
                views.setInt(R.id.btn_refresh, "setColorFilter", if (loading) pal.accent else pal.text2)
                views.setOnClickPendingIntent(R.id.btn_prev, broadcast(context, ACTION_PREV, 11))
                views.setOnClickPendingIntent(R.id.btn_next, broadcast(context, ACTION_NEXT, 12))
                views.setOnClickPendingIntent(R.id.btn_refresh, broadcast(context, ACTION_REFRESH, 13))
                views.setOnClickPendingIntent(
                    R.id.head_box,
                    if (v.isAuto) openApp(context, dateIso) else broadcast(context, ACTION_TODAY, 14)
                )

                // строка состояния
                val st = v.status
                views.setInt(R.id.status_box, "setBackgroundResource", pal.statusBgRes)
                views.setInt(R.id.status_icon, "setColorFilter", pal.accent)
                views.setTextColor(R.id.status_text, pal.text2)
                views.setTextColor(R.id.status_right, pal.accent)
                views.setTextColor(R.id.status_elapsed, pal.muted)
                views.setTextColor(R.id.status_remaining, pal.accent)

                if (note != null || st != null) {
                    views.setViewVisibility(R.id.status_box, View.VISIBLE)
                    if (note != null) {
                        views.setImageViewResource(R.id.status_icon, R.drawable.ic_refresh)
                        views.setTextViewText(R.id.status_text, note)
                        views.setTextViewText(R.id.status_right, "")
                        views.setViewVisibility(R.id.status_progress, View.GONE)
                        views.setViewVisibility(R.id.status_time_row, View.GONE)
                    } else if (st != null) {
                        views.setImageViewResource(R.id.status_icon, statusIcon(st.kind))
                        views.setTextViewText(R.id.status_text, st.text)
                        views.setTextViewText(R.id.status_right, st.right)
                        if (progBmp != null) {
                            views.setViewVisibility(R.id.status_progress, View.VISIBLE)
                            views.setImageViewBitmap(R.id.status_progress, progBmp)
                            if (st.elapsed.isNotEmpty() || st.remaining.isNotEmpty()) {
                                views.setViewVisibility(R.id.status_time_row, View.VISIBLE)
                                views.setTextViewText(R.id.status_elapsed, st.elapsed)
                                views.setTextViewText(R.id.status_remaining, st.remaining)
                            } else {
                                views.setViewVisibility(R.id.status_time_row, View.GONE)
                            }
                        } else {
                            views.setViewVisibility(R.id.status_progress, View.GONE)
                            views.setViewVisibility(R.id.status_time_row, View.GONE)
                        }
                    }
                } else {
                    views.setViewVisibility(R.id.status_box, View.GONE)
                }
                views.setOnClickPendingIntent(R.id.status_box, openApp(context, dateIso))

                // список пар
                if (v.lessons.isEmpty()) {
                    views.setViewVisibility(R.id.list, View.GONE)
                    views.setViewVisibility(R.id.empty, View.VISIBLE)
                    views.setTextViewText(R.id.empty_text, v.message ?: "Пар нет")
                    views.setTextColor(R.id.empty_text, pal.muted)
                    views.setOnClickPendingIntent(R.id.empty, openApp(context, dateIso))
                } else {
                    views.setViewVisibility(R.id.list, View.VISIBLE)
                    views.setViewVisibility(R.id.empty, View.GONE)
                }

                val svcIntent = Intent(context, WidgetService::class.java).apply {
                    putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                    data = Uri.parse(toUri(Intent.URI_INTENT_SCHEME))
                }
                @Suppress("DEPRECATION")
                views.setRemoteAdapter(R.id.list, svcIntent)
                views.setPendingIntentTemplate(
                    R.id.list,
                    PendingIntent.getActivity(
                        context, 1, Intent(context, MainActivity::class.java),
                        PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                    )
                )

                mgr.updateAppWidget(id, views)
            }
            if (fullIds.isNotEmpty()) {
                @Suppress("DEPRECATION")
                mgr.notifyAppWidgetViewDataChanged(fullIds.toIntArray(), R.id.list)
            }

            scheduleRedraw(context, v.redrawAt)
            Notifier.scheduleNextReminder(context)
            } catch (_: Exception) {
            }
        }

        fun scheduleRedraw(context: Context, at: LocalDateTime?) {
            try {
                val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
                val pi = broadcast(context, ACTION_REDRAW, 1)
                am.cancel(pi)
                if (at != null) {
                    val ms = at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                        .coerceAtLeast(System.currentTimeMillis() + 1000)
                    val canExact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
                    if (canExact) {
                        try {
                            am.setExact(AlarmManager.RTC, ms, pi)
                        } catch (_: SecurityException) {
                            am.setWindow(AlarmManager.RTC, ms, 15_000L, pi)
                        }
                    } else {
                        am.setWindow(AlarmManager.RTC, ms, 15_000L, pi)
                    }
                }
            } catch (_: Exception) {
            }
        }
    }
}

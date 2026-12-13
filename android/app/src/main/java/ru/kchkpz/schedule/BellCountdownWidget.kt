package ru.kchkpz.schedule

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * Компактный виджет «До звонка» (2×1 / 2×2):
 * крупно показывает оставшиеся минуты до конца пары или перемены, полосу прогресса,
 * предмет и кабинет (а в 2×2 ещё и следующую пару).
 */
class BellCountdownWidget : AppWidgetProvider() {

    override fun onEnabled(context: Context) {
        FetchJobService.schedule(context)
        draw(context)
    }

    override fun onDisabled(context: Context) {
        cancelTick(context)
    }

    override fun onUpdate(context: Context, mgr: AppWidgetManager, ids: IntArray) {
        draw(context)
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
            ACTION_TICK,
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_DATE_CHANGED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED -> draw(context)
            else -> super.onReceive(context, intent)
        }
    }

    companion object {
        const val ACTION_TICK = "ru.kchkpz.schedule.BELL_TICK"

        private fun tickIntent(context: Context): PendingIntent =
            PendingIntent.getBroadcast(
                context,
                41,
                Intent(context, BellCountdownWidget::class.java).setAction(ACTION_TICK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )

        private fun openAppIntent(context: Context, dateIso: String?): PendingIntent {
            val intent = Intent(context, MainActivity::class.java)
            if (dateIso != null) intent.putExtra("date", dateIso)
            return PendingIntent.getActivity(
                context,
                42,
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
        }

        private fun cancelTick(context: Context) {
            try {
                val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
                am.cancel(tickIntent(context))
            } catch (_: Exception) {}
        }

        private fun fmtMinLeft(totalMin: Long): String {
            val m = totalMin.coerceAtLeast(1L)
            return if (m >= 60L) "${m / 60}ч ${String.format("%02d", m % 60)}м" else "$m мин"
        }

        private fun fmtTime(t: LocalTime?): String =
            if (t == null) "" else String.format("%02d:%02d", t.hour, t.minute)

        private fun pairsWord(n: Int): String {
            val m100 = n % 100
            val m10 = n % 10
            return when {
                m100 in 11..14 -> "пар"
                m10 == 1 -> "пара"
                m10 in 2..4 -> "пары"
                else -> "пар"
            }
        }

        private fun scheduleTick(context: Context, at: LocalDateTime?) {
            try {
                val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
                val pi = tickIntent(context)
                am.cancel(pi)
                if (at != null) {
                    val ms = at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                        .coerceAtLeast(System.currentTimeMillis() + 1000L)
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
            } catch (_: Exception) {}
        }

        fun draw(context: Context) {
            try {
                val mgr = AppWidgetManager.getInstance(context)
                val ids = mgr.getAppWidgetIds(ComponentName(context, BellCountdownWidget::class.java))
                if (ids.isEmpty()) {
                    cancelTick(context)
                    return
                }

                val nowDt = LocalDateTime.now()
                val nowT = nowDt.toLocalTime()
                val today = nowDt.toLocalDate()
                val v = try {
                    Repo.view(context, now = nowDt, selection = null)
                } catch (_: Exception) {
                    DayView(null, "Расписание", "", null, emptyList(), emptyList(), null, "Нет данных", null)
                }

                val pal = Theme.current(context)
                val bgAlpha = (Repo.bgAlpha(context) * 255 / 100).coerceIn(85, 255)
                val st = v.status

                var badgeTxt = "До звонка"
                var roomTxt = v.group.orPlaceholder("")
                var timeTxt = "—"
                var endTxt = ""
                var subjTxt = v.message.orPlaceholder("Пар нет")
                var progress = -1
                var timeAccent = false
                var nextLesson: Lesson? = null
                var extraNextTick: LocalDateTime? = null

                if (v.lessons.isNotEmpty() && st != null) {
                    val nowIdx = v.states.indexOf(LessonState.NOW)
                    val nextIdx = v.states.indexOf(LessonState.NEXT)
                    when (st.kind) {
                        StatusKind.NOW -> {
                            val l = v.lessons.getOrNull(nowIdx) ?: v.lessons.first()
                            val hs = l.halves
                            val curHalf = hs.firstOrNull { !nowT.isBefore(it.first) && nowT.isBefore(it.second) }
                            val endT = curHalf?.second ?: l.end
                            val minLeft = if (endT != null) {
                                ((Duration.between(nowT, endT).seconds + 59) / 60).coerceAtLeast(1)
                            } else 1L
                            val part = if (hs.size > 1 && curHalf != null) " · ${hs.indexOf(curHalf) + 1}/2" else ""
                            badgeTxt = "Идёт ${l.n}-я пара$part"
                            roomTxt = if (l.room.isUsable()) "каб. ${l.room.trim()}" else v.group.orPlaceholder("")
                            timeTxt = fmtMinLeft(minLeft)
                            endTxt = if (endT != null) "до ${fmtTime(endT)}" else st.right
                            subjTxt = l.subject.orPlaceholder("Занятие")
                            progress = st.progress
                            timeAccent = true
                            nextLesson = if (nowIdx >= 0) v.lessons.getOrNull(nowIdx + 1) else null
                        }
                        StatusKind.BREAK -> {
                            val targetL = when {
                                nowIdx >= 0 -> v.lessons.getOrNull(nowIdx)
                                nextIdx >= 0 -> v.lessons.getOrNull(nextIdx)
                                else -> v.lessons.firstOrNull()
                            }
                            val nextStart = if (nowIdx >= 0 && targetL != null) {
                                targetL.halves.firstOrNull { it.first.isAfter(nowT) }?.first ?: targetL.end
                            } else {
                                targetL?.start
                            }
                            val minLeft = if (nextStart != null && nextStart.isAfter(nowT)) {
                                ((Duration.between(nowT, nextStart).seconds + 59) / 60).coerceAtLeast(1)
                            } else 1L
                            badgeTxt = if (nowIdx >= 0) "Перерыв · 5 мин" else "Перемена"
                            roomTxt = if (targetL?.room.isUsable()) "каб. ${targetL!!.room.trim()}" else v.group.orPlaceholder("")
                            timeTxt = fmtMinLeft(minLeft)
                            endTxt = if (nextStart != null) "в ${fmtTime(nextStart)}" else st.right
                            subjTxt = if (targetL != null) "${targetL.n}. ${targetL.subject.orPlaceholder("Занятие")}" else "Перемена"
                            progress = st.progress
                            timeAccent = true
                            nextLesson = when {
                                nowIdx >= 0 -> v.lessons.getOrNull(nowIdx + 1)
                                nextIdx >= 0 -> v.lessons.getOrNull(nextIdx + 1)
                                else -> null
                            }
                        }
                        StatusKind.BEFORE -> {
                            val l = v.lessons.getOrNull(nextIdx) ?: v.lessons.first()
                            val startT = l.start
                            val minUntil = if (startT != null && startT.isAfter(nowT)) {
                                ((Duration.between(nowT, startT).seconds + 59) / 60)
                            } else 0L
                            badgeTxt = "До ${l.n}-й пары"
                            roomTxt = if (l.room.isUsable()) "каб. ${l.room.trim()}" else v.group.orPlaceholder("")
                            if (minUntil in 1L..180L) {
                                timeTxt = fmtMinLeft(minUntil)
                                endTxt = "в ${fmtTime(startT)}"
                                timeAccent = minUntil <= 30L
                                extraNextTick = nowDt.truncatedTo(ChronoUnit.MINUTES).plusMinutes(1).plusSeconds(1)
                            } else {
                                timeTxt = fmtTime(startT).ifBlank { "—" }
                                endTxt = "${v.lessons.size} ${pairsWord(v.lessons.size)}"
                                if (startT != null && minUntil > 180L) {
                                    extraNextTick = startT.atDate(today).minusMinutes(180).plusSeconds(1)
                                }
                            }
                            subjTxt = l.subject.orPlaceholder("Занятие")
                            nextLesson = v.lessons.getOrNull((if (nextIdx >= 0) nextIdx else 0) + 1)
                        }
                        StatusKind.DAY -> {
                            val l = v.lessons.first()
                            val dayLbl = (v.relative ?: v.weekday).replaceFirstChar { it.uppercase() }
                            badgeTxt = "$dayLbl · ${l.n}-я пара"
                            roomTxt = if (l.room.isUsable()) "каб. ${l.room.trim()}" else v.group.orPlaceholder("")
                            timeTxt = fmtTime(l.start).ifBlank { "—" }
                            endTxt = "${v.lessons.size} ${pairsWord(v.lessons.size)}"
                            subjTxt = l.subject.orPlaceholder("Занятие")
                            nextLesson = v.lessons.getOrNull(1)
                        }
                        StatusKind.DONE -> {
                            badgeTxt = "На сегодня всё"
                            roomTxt = v.group.orPlaceholder("")
                            timeTxt = "Пары всё"
                            endTxt = v.dateText
                            subjTxt = "Можно отдыхать"
                        }
                    }
                } else {
                    badgeTxt = if (v.date == today) "Сегодня" else (v.relative ?: v.weekday).replaceFirstChar { it.uppercase() }
                    timeTxt = "Пар нет"
                    endTxt = v.dateText
                    subjTxt = v.message.orPlaceholder("Выходной")
                }

                val progBmp = if (progress >= 0) pal.progressBitmap(progress) else null
                val openPi = openAppIntent(context, v.date?.toString())

                for (id in ids) {
                    val opts = mgr.getAppWidgetOptions(id)
                    val (wDp, hDp) = WidgetService.resolveWidgetDimsDp(context, opts)
                    val compact = hDp in 1..84
                    val tall = hDp >= 104
                    val d = context.resources.displayMetrics.density
                    val padH = ((if (compact) 9 else 11) * d).toInt()
                    val padV = ((if (compact) 5 else 8) * d).toInt()

                    val rv = RemoteViews(context.packageName, R.layout.widget_bell)
                    rv.setViewPadding(R.id.bell_root, padH, padV, padH, padV)
                    rv.setTextViewTextSize(R.id.bell_time, android.util.TypedValue.COMPLEX_UNIT_SP, if (compact) 16.5f else 20f)
                    rv.setTextViewTextSize(R.id.bell_subject, android.util.TypedValue.COMPLEX_UNIT_SP, if (compact) 10.5f else 11.5f)
                    val customBg = CustomBg.renderWidgetBackground(
                        context, mini = !tall, light = pal.light, widthDp = wDp, heightDp = hDp
                    )
                    if (customBg != null) {
                        rv.setImageViewBitmap(R.id.bell_bg, customBg)
                    } else {
                        rv.setImageViewResource(R.id.bell_bg, pal.widgetBgRes)
                    }
                    rv.setInt(R.id.bell_bg, "setImageAlpha", bgAlpha)
                    rv.setInt(R.id.bell_border, "setBackgroundResource", pal.widgetBorderRes)

                    rv.setTextViewText(R.id.bell_badge, badgeTxt)
                    rv.setTextColor(R.id.bell_badge, pal.accent)

                    if (roomTxt.isNotBlank()) {
                        rv.setViewVisibility(R.id.bell_room, View.VISIBLE)
                        rv.setTextViewText(R.id.bell_room, roomTxt)
                        rv.setTextColor(R.id.bell_room, pal.text2)
                        rv.setInt(R.id.bell_room, "setBackgroundResource", pal.badgeBgRes)
                    } else {
                        rv.setViewVisibility(R.id.bell_room, View.GONE)
                    }

                    rv.setTextViewText(R.id.bell_time, timeTxt)
                    rv.setTextColor(R.id.bell_time, if (timeAccent) pal.accent else pal.text)

                    if (endTxt.isNotBlank()) {
                        rv.setViewVisibility(R.id.bell_end, View.VISIBLE)
                        rv.setTextViewText(R.id.bell_end, endTxt)
                        rv.setTextColor(R.id.bell_end, pal.muted)
                    } else {
                        rv.setViewVisibility(R.id.bell_end, View.GONE)
                    }

                    rv.setTextViewText(R.id.bell_subject, subjTxt)
                    rv.setTextColor(R.id.bell_subject, pal.text2)

                    if (progBmp != null && !compact) {
                        rv.setViewVisibility(R.id.bell_progress, View.VISIBLE)
                        rv.setImageViewBitmap(R.id.bell_progress, progBmp)
                    } else {
                        rv.setViewVisibility(R.id.bell_progress, View.GONE)
                    }

                    if (tall && nextLesson != null) {
                        rv.setViewVisibility(R.id.bell_next_box, View.VISIBLE)
                        rv.setInt(R.id.bell_next_div, "setBackgroundColor", pal.divider)
                        val meta = buildString {
                            append("Далее · ")
                            append(fmtTime(nextLesson.start).ifBlank { "${nextLesson.n}-я" })
                            if (nextLesson.room.isUsable()) append(" · каб. ${nextLesson.room.trim()}")
                        }
                        rv.setTextViewText(R.id.bell_next_meta, meta)
                        rv.setTextColor(R.id.bell_next_meta, pal.muted)
                        rv.setTextViewText(R.id.bell_next_subj, nextLesson.subject.orPlaceholder("Занятие"))
                        rv.setTextColor(R.id.bell_next_subj, pal.text)
                    } else {
                        rv.setViewVisibility(R.id.bell_next_box, View.GONE)
                    }

                    rv.setOnClickPendingIntent(R.id.bell_root, openPi)
                    mgr.updateAppWidget(id, rv)
                }

                val nextAt = listOfNotNull(v.redrawAt, extraNextTick).minOrNull()
                scheduleTick(context, nextAt)
            } catch (_: Exception) {}
        }
    }
}

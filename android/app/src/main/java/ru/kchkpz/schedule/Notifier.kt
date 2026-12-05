package ru.kchkpz.schedule

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** Уведомления об изменениях расписания и напоминания перед парами. */
object Notifier {
    private const val CH_CHANGES = "schedule_changes"
    private const val CH_REMIND = "lesson_reminders"

    const val ACTION_REMIND = "ru.kchkpz.schedule.REMIND"
    const val ACTION_CUSTOM_REMIND = "ru.kchkpz.schedule.CUSTOM_REMIND"

    fun hasPermission(c: Context): Boolean {
        if (Build.VERSION.SDK_INT < 33) return true
        return c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun ensureChannels(c: Context): NotificationManager {
        val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CH_CHANGES) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CH_CHANGES,
                    "Изменения в расписании",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply { description = "Уведомления о заменах, переносах и смене кабинетов" }
            )
        }
        if (nm.getNotificationChannel(CH_REMIND) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CH_REMIND,
                    "Напоминания о парах",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply { description = "Напоминание за несколько минут до начала пары" }
            )
        }
        return nm
    }

    /** Уведомление об изменениях в расписании группы. */
    fun showScheduleChange(c: Context, title: String, lines: List<String>, openDate: String?) {
        if (!Repo.notifyChanges(c) || !hasPermission(c) || lines.isEmpty()) return
        try {
            val nm = ensureChannels(c)
            val intent = Intent(c, MainActivity::class.java).apply {
                if (openDate != null) putExtra("date", openDate)
            }
            val pi = PendingIntent.getActivity(
                c, 101, intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val body = lines.joinToString("\n")
            val n = Notification.Builder(c, CH_CHANGES)
                .setSmallIcon(R.drawable.ic_calendar)
                .setContentTitle(title)
                .setContentText(lines.first())
                .setStyle(Notification.BigTextStyle().bigText(body))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build()
            nm.notify(1001, n)
        } catch (_: Exception) {
        }
    }

    private fun setExactWakeup(am: AlarmManager, ms: Long, pi: PendingIntent) {
        val canExact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
        if (canExact) {
            try {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, pi)
                return
            } catch (_: SecurityException) {}
        }
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, pi)
    }

    /** Планирует ближайшее напоминание за N минут до начала пары. */
    fun scheduleNextReminder(c: Context, now: LocalDateTime = LocalDateTime.now()) {
        try {
            val am = c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val baseIntent = Intent(c, ScheduleWidget::class.java).setAction(ACTION_REMIND)
            val oldPi = PendingIntent.getBroadcast(
                c, 20, baseIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE
            )
            if (oldPi != null) am.cancel(oldPi)

            if (!Repo.remindEnabled(c)) return
            val lead = Repo.remindMinutes(c).toLong()
            val days = Repo.loadDays(c) ?: return
            val today = now.toLocalDate()

            var bestTrigger: LocalDateTime? = null
            var bestDate: LocalDate? = null
            var bestLesson: Lesson? = null

            for (d in days) {
                if (d.date.isBefore(today) || d.date.isAfter(today.plusDays(3))) continue
                for (l in d.lessons) {
                    val start = l.start ?: continue
                    val trig = start.atDate(d.date).minusMinutes(lead)
                    if (trig.isAfter(now.plusSeconds(10))) {
                        if (bestTrigger == null || trig.isBefore(bestTrigger)) {
                            bestTrigger = trig
                            bestDate = d.date
                            bestLesson = l
                        }
                    }
                }
            }

            if (bestTrigger != null && bestDate != null && bestLesson != null) {
                val fireIntent = Intent(c, ScheduleWidget::class.java).apply {
                    action = ACTION_REMIND
                    putExtra("date", bestDate.toString())
                    putExtra("n", bestLesson.n)
                    putExtra("subject", bestLesson.subject)
                    putExtra("room", bestLesson.room)
                    putExtra("teacher", bestLesson.teacher)
                    putExtra("joint", bestLesson.jointGroups.joinToString(", "))
                    putExtra("start", Repo.fmt(bestLesson.start))
                    putExtra("lead", lead.toInt())
                }
                val pi = PendingIntent.getBroadcast(
                    c, 20, fireIntent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
                val ms = bestTrigger.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                setExactWakeup(am, ms, pi)
            }
        } catch (_: Exception) {
        }
    }

    /** Показывает напоминание при срабатывании будильника и планирует следующее. */
    fun handleRemindBroadcast(c: Context, intent: Intent) {
        try {
            if (!Repo.remindEnabled(c) || !hasPermission(c)) return
            val date = intent.getStringExtra("date") ?: return
            val n = intent.getIntExtra("n", -1)
            val subj = intent.getStringExtra("subject") ?: return
            val room = intent.getStringExtra("room") ?: ""
            val teacher = intent.getStringExtra("teacher") ?: ""
            val joint = intent.getStringExtra("joint") ?: ""
            val start = intent.getStringExtra("start") ?: ""
            val lead = intent.getIntExtra("lead", Repo.remindMinutes(c))

            val dedupKey = "${date}_$n"
            val p = c.getSharedPreferences("schedule", 0)
            if (p.getString("last_reminded", "") == dedupKey) return
            p.edit().putString("last_reminded", dedupKey).apply()

            val nm = ensureChannels(c)
            val open = PendingIntent.getActivity(
                c, 102,
                Intent(c, MainActivity::class.java).putExtra("date", date),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val title = "Через $lead мин · $n-я пара ($start)"
            val details = listOf(
                subj,
                if (room.isNotBlank()) "каб. $room" else "",
                teacher,
                if (joint.isNotBlank()) "совмещённая с гр. $joint" else ""
            )
                .filter { it.isNotBlank() }
                .joinToString(" · ")
            val note = Repo.note(c, date, n)
            val fullText = if (note.isNotBlank()) "$details\nЗаметка: $note" else details

            val notif = Notification.Builder(c, CH_REMIND)
                .setSmallIcon(R.drawable.ic_bell)
                .setContentTitle(title)
                .setContentText(details)
                .setStyle(Notification.BigTextStyle().bigText(fullText))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            nm.notify(2000 + n, notif)
        } catch (_: Exception) {
        } finally {
            scheduleNextReminder(c)
        }
    }

    /** Планирует все пользовательские напоминания (часы/минуты/день). */
    fun scheduleAllCustomReminders(c: Context, now: LocalDateTime = LocalDateTime.now()) {
        val am = try { c.getSystemService(Context.ALARM_SERVICE) as AlarmManager } catch (_: Exception) { return }
        val list = Repo.customReminders(c)
        for (r in list) {
            val reqCode = 500 + (r.id % 400)
            val fireAt: LocalDateTime? = if (r.daily) {
                val cand = now.toLocalDate().atTime(r.hour, r.minute)
                if (cand.isAfter(now.plusSeconds(5))) cand else cand.plusDays(1)
            } else {
                val d = try { LocalDate.parse(r.dateIso) } catch (_: Exception) { null }
                val cand = d?.atTime(r.hour, r.minute)
                if (cand != null && cand.isAfter(now.plusSeconds(5))) cand else null
            }
            val intent = Intent(c, ScheduleWidget::class.java).apply {
                action = ACTION_CUSTOM_REMIND
                putExtra("rem_id", r.id)
                putExtra("rem_label", r.label)
                putExtra("rem_time", "%02d:%02d".format(r.hour, r.minute))
                putExtra("rem_daily", r.daily)
                putExtra("rem_date", r.dateIso)
            }
            val pi = PendingIntent.getBroadcast(
                c, reqCode, intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            am.cancel(pi)
            if (fireAt != null) {
                val ms = fireAt.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                setExactWakeup(am, ms, pi)
            }
        }
    }

    fun cancelCustomReminder(c: Context, id: Int) {
        try {
            val am = c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val reqCode = 500 + (id % 400)
            val pi = PendingIntent.getBroadcast(
                c, reqCode,
                Intent(c, ScheduleWidget::class.java).setAction(ACTION_CUSTOM_REMIND),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE
            )
            if (pi != null) am.cancel(pi)
        } catch (_: Exception) {
        }
    }

    fun handleCustomRemindBroadcast(c: Context, intent: Intent) {
        val id = intent.getIntExtra("rem_id", -1)
        val label = intent.getStringExtra("rem_label") ?: ""
        val time = intent.getStringExtra("rem_time") ?: ""
        val daily = intent.getBooleanExtra("rem_daily", false)
        val dateIso = intent.getStringExtra("rem_date") ?: ""
        try {
            if (hasPermission(c)) {
                val nm = ensureChannels(c)
                val open = PendingIntent.getActivity(
                    c, 103,
                    Intent(c, MainActivity::class.java).apply { if (dateIso.isNotBlank()) putExtra("date", dateIso) },
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
                val title = if (time.isNotEmpty()) "Напоминание · $time" else "Напоминание"
                val text = label.ifBlank { "Проверьте расписание группы ${Repo.group(c)}" }
                val n = Notification.Builder(c, CH_REMIND)
                    .setSmallIcon(R.drawable.ic_bell)
                    .setContentTitle(title)
                    .setContentText(text)
                    .setStyle(Notification.BigTextStyle().bigText(text))
                    .setContentIntent(open)
                    .setAutoCancel(true)
                    .build()
                nm.notify(3000 + (id % 500), n)
            }
        } catch (_: Exception) {
        } finally {
            if (!daily && id > 0) Repo.deleteCustomReminder(c, id)
            scheduleAllCustomReminders(c)
        }
    }
}

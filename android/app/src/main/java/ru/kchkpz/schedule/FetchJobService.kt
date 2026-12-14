package ru.kchkpz.schedule

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context

/** Раз в 45 минут качает свежий schedule.json, проверяет изменения и обновляет виджет. */
class FetchJobService : JobService() {

    override fun onStartJob(params: JobParameters): Boolean {
        val app = applicationContext
        Thread {
            try {
                if (Repo.fetch(app, notifyIfChanged = true)) {
                    ScheduleWidget.draw(app)
                    Notifier.scheduleNextReminder(app)
                }
            } catch (_: Exception) {
            }
            jobFinished(params, false)
        }.start()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = true

    companion object {
        private const val JOB_ID = 44 // обновлённый интервал 45 мин (было 3 ч)

        fun schedule(context: Context) {
            try {
                val js = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
                js.cancel(42) // снимаем старую 5-часовую задачу
                js.cancel(43) // снимаем старую 3-часовую задачу
                if (js.allPendingJobs.any { it.id == JOB_ID }) return
                val info = JobInfo.Builder(JOB_ID, ComponentName(context, FetchJobService::class.java))
                    .setPeriodic(45L * 60 * 1000)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPersisted(true)
                    .build()
                js.schedule(info)
            } catch (_: Exception) {
            }
        }
    }
}

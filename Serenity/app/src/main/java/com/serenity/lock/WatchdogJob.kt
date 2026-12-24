package com.serenity.lock

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context

/**
 * The last line of defence. A persisted job is kept by the system across
 * restarts and does not depend on the boot broadcast reaching the app (some
 * phones hold it back when "auto launch" is off) or on the guard service
 * being alive. Every fifteen minutes - the shortest period the system allows -
 * it checks that the accessibility service and the guard are running.
 */
class WatchdogJob : JobService() {

    companion object {
        private const val JOB_ID = 4720

        fun schedule(c: Context) {
            try {
                val js = c.getSystemService(JobScheduler::class.java) ?: return
                if (js.getPendingJob(JOB_ID) != null) return
                js.schedule(
                    JobInfo.Builder(JOB_ID, ComponentName(c, WatchdogJob::class.java))
                        .setPeriodic(15 * 60_000L)
                        .setPersisted(true)
                        .build()
                )
            } catch (_: Exception) {
            }
        }

        fun cancel(c: Context) {
            try {
                c.getSystemService(JobScheduler::class.java)?.cancel(JOB_ID)
            } catch (_: Exception) {
            }
        }
    }

    override fun onStartJob(params: JobParameters?): Boolean {
        try {
            if (Prefs.armed(this)) {
                if (!KeepAliveService.running) KeepAliveService.start(this)
                if (!BlockerService.connected && Prefs.blockingNow(this)) AdminReceiver.lockNow(this)
            }
        } catch (_: Exception) {
        }
        return false
    }

    override fun onStopJob(params: JobParameters?): Boolean = false
}

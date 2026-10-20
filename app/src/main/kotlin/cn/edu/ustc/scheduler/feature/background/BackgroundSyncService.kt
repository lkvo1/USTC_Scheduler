package cn.edu.ustc.scheduler.feature.background

import android.app.job.JobParameters
import android.app.job.JobService
import kotlin.concurrent.thread

/** Runs [BackgroundSync.run] for JobScheduler on a thread of its own. */
class BackgroundSyncService : JobService() {
    @Volatile private var stopped = false

    override fun onStartJob(params: JobParameters): Boolean {
        stopped = false
        val app = applicationContext
        thread(name = "background-sync", isDaemon = true) {
            try {
                BackgroundSync.run(app) { stopped }
            } catch (_: RuntimeException) {
                // Each source keeps its own error; nothing here should take the process down.
            } finally {
                if (!stopped) jobFinished(params, false)
            }
        }
        return true
    }

    /** The next period runs again; a sync still under way keeps going on its repository's worker. */
    override fun onStopJob(params: JobParameters): Boolean {
        stopped = true
        return false
    }
}

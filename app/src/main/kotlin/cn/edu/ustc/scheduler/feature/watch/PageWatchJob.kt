package cn.edu.ustc.scheduler.feature.watch

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

object PageJobs {
    private const val FIRST_ID = 40_000
    internal fun watchId(params: JobParameters) = params.jobId - FIRST_ID

    @Synchronized
    internal fun schedule(context: Context, id: Int) {
        val app = context.applicationContext
        val scheduler = app.getSystemService(JobScheduler::class.java) ?: return
        val watch = PageSubscriptions.get(app, id)
        val jobId = FIRST_ID + id
        if (watch == null || !watch.enabled) {
            scheduler.cancel(jobId)
            return
        }
        val period = TimeUnit.MINUTES.toMillis(watch.minutes.toLong())
        val scheduled = runCatching {
            if (scheduler.getPendingJob(jobId)?.intervalMillis == period) return@runCatching true
            val job = JobInfo.Builder(jobId, ComponentName(app, PageWatchJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPeriodic(period, TimeUnit.MINUTES.toMillis(15))
                .setPersisted(true).build()
            scheduler.schedule(job) == JobScheduler.RESULT_SUCCESS
        }.getOrDefault(false)
        PageSubscriptions.scheduled(app, watch, scheduled)
    }

    @JvmStatic
    @Synchronized
    fun restore(context: Context) {
        val app = context.applicationContext
        val scheduler = app.getSystemService(JobScheduler::class.java) ?: return
        val service = ComponentName(app, PageWatchJob::class.java)
        val watches = PageSubscriptions.all(app).associateBy { it.id }
        runCatching {
            scheduler.allPendingJobs.filter { it.service == service && watches[it.id - FIRST_ID]?.enabled != true }
                .forEach { scheduler.cancel(it.id) }
        }
        watches.keys.forEach { schedule(app, it) }
    }
}

class PageWatchJob : JobService() {
    private data class Run(val stopped: AtomicBoolean, val work: Future<*>)
    private val runs = mutableMapOf<Int, Run>()
    private val main = Handler(Looper.getMainLooper())

    override fun onStartJob(params: JobParameters): Boolean {
        val stopped = AtomicBoolean()
        val app = applicationContext
        val work = PageChecks.workers.submit {
            try {
                PageChecks.run(app, PageJobs.watchId(params), stopped::get)
            } finally {
                main.post {
                    if (runs[params.jobId]?.stopped === stopped) {
                        runs.remove(params.jobId)
                        jobFinished(params, false)
                    }
                }
            }
        }
        runs[params.jobId] = Run(stopped, work)
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        runs.remove(params.jobId)?.let { it.stopped.set(true); it.work.cancel(true) }
        return PageSubscriptions.get(this, PageJobs.watchId(params))?.enabled == true
    }

    override fun onDestroy() {
        runs.values.forEach { it.stopped.set(true); it.work.cancel(true) }
        runs.clear()
        super.onDestroy()
    }
}

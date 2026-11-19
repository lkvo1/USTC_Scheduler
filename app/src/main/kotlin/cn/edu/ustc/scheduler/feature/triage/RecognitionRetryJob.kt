package cn.edu.ustc.scheduler.feature.triage

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicBoolean

class RecognitionRetryJob : JobService() {
    private val executor = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var active: AtomicBoolean? = null
    private var future: Future<*>? = null
    override fun onStartJob(params: JobParameters): Boolean {
        val stop = AtomicBoolean()
        active = stop
        future = executor.submit {
            try { AiRetries.drain(applicationContext, stop::get) } finally {
                main.post {
                    if (active === stop) {
                        active = null
                        jobFinished(params, false)
                        schedule(applicationContext)
                    }
                }
            }
        }
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean {
        active?.set(true); active = null
        future?.cancel(true)
        return true
    }
    override fun onDestroy() {
        active?.set(true); active = null
        executor.shutdownNow()
        super.onDestroy()
    }
    companion object {
        private const val ID = 4117
        @JvmStatic @Synchronized fun schedule(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            if (RetryStore.get(context).pending() == 0) { scheduler.cancel(ID); return }
            if (scheduler.getPendingJob(ID) == null) scheduler.schedule(JobInfo.Builder(ID, ComponentName(context, RecognitionRetryJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPeriodic(RetryStore.DELAY).setPersisted(true).build())
        }
    }
}

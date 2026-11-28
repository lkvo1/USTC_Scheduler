package cn.edu.ustc.scheduler.feature.background

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.SystemClock
import androidx.annotation.WorkerThread
import androidx.core.content.edit
import cn.edu.ustc.scheduler.MessageListener
import cn.edu.ustc.scheduler.feature.campus.CampusRepository
import cn.edu.ustc.scheduler.feature.listen.ListenerConnection
import cn.edu.ustc.scheduler.feature.mail.MailRepository

/**
 * The periodic background job: every [BackgroundPolicy.PERIOD_MILLIS], with any network, it
 * reconnects the notification listener when access is granted but the system left it unbound,
 * and runs the campus (BB included) and mailbox syncs that otherwise wait for the 今天 or 日程
 * page. Both syncs go through their repositories' own single workers and rules, never forced:
 * a refused mail password or a blocked automatic sign-in is not retried here.
 *
 * Scheduled at app start, after boot and after an update (BootReceiver); [schedule] keeps a
 * matching pending job, so these calls never push the next run back. The last run's outcome and
 * a scheduling failure are kept in SharedPreferences("background_sync") without any account
 * data, for the debug status.
 */
object BackgroundSync {
    const val JOB_ID = 4101
    private const val PREFS = "background_sync"
    private const val POLL_MS = 500L

    @JvmStatic
    fun schedule(context: Context) {
        val app = context.applicationContext
        val scheduler = app.getSystemService(JobScheduler::class.java) ?: return
        runCatching {
            if (!BackgroundPolicy.needsSchedule(scheduler.getPendingJob(JOB_ID)?.let(::spec))) return
            val spec = BackgroundPolicy.SPEC
            val result = scheduler.schedule(
                JobInfo.Builder(JOB_ID, ComponentName(app, BackgroundSyncService::class.java))
                    .setPeriodic(spec.intervalMillis, spec.flexMillis)
                    .setRequiredNetworkType(if (spec.needsNetwork) JobInfo.NETWORK_TYPE_ANY else JobInfo.NETWORK_TYPE_NONE)
                    .setPersisted(spec.persisted)
                    .build(),
            )
            check(result == JobScheduler.RESULT_SUCCESS) { "JobScheduler.schedule 返回 $result" }
        }.onSuccess {
            prefs(app).takeIf { it.contains("schedule_error") }?.edit { remove("schedule_error") }
        }.onFailure { error ->
            // The system's reason, for the debug status; nothing from the user's accounts.
            prefs(app).edit { putString("schedule_error", error.javaClass.simpleName + ": " + error.message) }
        }
    }

    fun spec(job: JobInfo): JobSpec = JobSpec(job.intervalMillis, job.flexMillis, needsNetwork(job), job.isPersisted)

    @Suppress("DEPRECATION")
    private fun needsNetwork(job: JobInfo): Boolean =
        if (Build.VERSION.SDK_INT >= 28) job.requiredNetwork != null else job.networkType != JobInfo.NETWORK_TYPE_NONE

    /**
     * One run. Blocks until both syncs are done, [stopped] turns true (JobScheduler stopped the job)
     * or [BackgroundPolicy.RUN_TIMEOUT_MILLIS] passes; a sync still running then finishes on its
     * worker if the process lives on.
     */
    @WorkerThread
    fun run(context: Context, stopped: () -> Boolean) {
        val app = context.applicationContext
        val deadline = SystemClock.elapsedRealtime() + BackgroundPolicy.RUN_TIMEOUT_MILLIS
        prefs(app).edit(commit = true) { putLong("started_at", System.currentTimeMillis()) }

        // The syncs run on their own workers while this thread sees to the listener.
        if (!stopped()) cn.edu.ustc.scheduler.feature.sync.DriveSync.automatic(app)
        val campusBefore = CampusRepository.load(app)
        val campusRan = runCatching {
            CampusRepository.refresh(app, force = false, maxAgeMillis = BackgroundPolicy.CAMPUS_MAX_AGE_MILLIS)
        }.getOrDefault(false) || campusBefore.syncing
        val mailBefore = MailRepository.load(app)
        val mailRan = runCatching { MailRepository.refresh(app, force = false) }.getOrDefault(false) || mailBefore.syncing

        val granted = runCatching { ListenerConnection.accessGranted(app) }.getOrDefault(false)
        val connectedBefore = MessageListener.connected
        val connectedAfter = runCatching { ListenerConnection.ensureAndWait(app, ListenerConnection.FULL_WAIT_MS) }
            .getOrDefault(MessageListener.connected)

        while (!stopped() && SystemClock.elapsedRealtime() < deadline && busy()) {
            try {
                Thread.sleep(POLL_MS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                break
            }
        }
        val campusAfter = CampusRepository.state.value
        val mailAfter = MailRepository.state.value
        val listener = BackgroundPolicy.listenerOutcome(granted, connectedBefore, connectedAfter)
        val campus = BackgroundPolicy.campusOutcome(campusRan, campusBefore, campusAfter, !campusAfter.syncing && !campusAfter.tamSyncing)
        val mail = BackgroundPolicy.mailOutcome(mailRan, mailBefore, mailAfter, !mailAfter.syncing)
        prefs(app).edit(commit = true) {
            putLong("finished_at", System.currentTimeMillis())
            putString("listener", listener.name)
            putString("campus", campus.name)
            putString("mail", mail.name)
        }
    }

    private fun busy(): Boolean {
        val campus = CampusRepository.state.value
        return campus.syncing || campus.tamSyncing || MailRepository.state.value.syncing
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

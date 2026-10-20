package cn.edu.ustc.scheduler

import android.app.job.JobScheduler
import android.content.Context
import cn.edu.ustc.scheduler.campus.CAMPUS_ZONE
import cn.edu.ustc.scheduler.feature.background.BackgroundPolicy
import cn.edu.ustc.scheduler.feature.background.BackgroundSync
import cn.edu.ustc.scheduler.feature.background.ListenerOutcome
import cn.edu.ustc.scheduler.feature.background.SyncOutcome
import cn.edu.ustc.scheduler.feature.campus.CredentialVault
import cn.edu.ustc.scheduler.feature.listen.ListenerConnection
import java.time.Instant

/**
 * Phases for the periodic background job (see scripts/test-background-device.py).
 *
 * - `background_status`: the pending job and its parameters, and the last run's outcome. Read only.
 * - `background_seed_campus`: on a device without any campus login, saves a synthetic CAS
 *   credential, so a forced run of the job really starts a campus sync. CAS answers it like an
 *   expired login (one request, no password involved), which the run records as NEED_LOGIN.
 * - `background_unseed_campus`: removes that credential, and only that one.
 *
 * Like every phase this runs in the app's process, which ends with the instrumentation and leaves
 * the notification listener unbound; the script uses that to see the job reconnect it.
 */
object BackgroundChecks {
    private const val SYNTHETIC_TGC = "TGT-background-check-synthetic"

    @JvmStatic
    fun status(context: Context): String {
        // Only reads: the job must have been scheduled by app start, boot or an update, not by this phase.
        val prefs = context.getSharedPreferences("background_sync", Context.MODE_PRIVATE)
        val job = context.getSystemService(JobScheduler::class.java)?.getPendingJob(BackgroundSync.JOB_ID)
        check(job != null) { "后台同步任务没有排上" + (prefs.getString("schedule_error", null)?.let { "：$it" } ?: "") }
        val spec = BackgroundSync.spec(job)
        check(!BackgroundPolicy.needsSchedule(spec)) { "后台同步任务的参数和当前版本不一致：$spec" }
        fun time(key: String) = prefs.getLong(key, 0).takeIf { it > 0 }
            ?.let { Instant.ofEpochMilli(it).atZone(CAMPUS_ZONE).toLocalDateTime().toString() } ?: "无"
        fun listener() = prefs.getString("listener", null)?.let { runCatching { ListenerOutcome.valueOf(it) }.getOrNull() }
            ?.let { "${it.name}(${it.label})" } ?: "无"
        fun sync(key: String) = prefs.getString(key, null)?.let { runCatching { SyncOutcome.valueOf(it) }.getOrNull() }
            ?.let { "${it.name}(${it.label})" } ?: "无"
        return "PASS: background_status scheduled=true interval_min=${spec.intervalMillis / 60_000}" +
            " flex_min=${spec.flexMillis / 60_000} network=${spec.needsNetwork} persisted=${spec.persisted}" +
            " listener_granted=${ListenerConnection.accessGranted(context)}" +
            " last_started=${time("started_at")} last_finished=${time("finished_at")}" +
            " listener=${listener()} campus=${sync("campus")} mail=${sync("mail")}\n"
    }

    @JvmStatic
    fun seedCampus(context: Context): String {
        val vault = CredentialVault(context)
        if (vault.hasTgc()) {
            check(vault.loadTgc() == SYNTHETIC_TGC) { "本机已有校园登录，不写合成凭据" }
            return "PASS: background_seed_campus already_seeded=true\n"
        }
        vault.saveTgc(SYNTHETIC_TGC)
        return "PASS: background_seed_campus\n"
    }

    @JvmStatic
    fun unseedCampus(context: Context): String {
        val vault = CredentialVault(context)
        if (!vault.hasTgc()) return "PASS: background_unseed_campus removed=false\n"
        check(vault.loadTgc() == SYNTHETIC_TGC) { "本机的校园凭据不是合成的，没有动它" }
        vault.clear()
        return "PASS: background_unseed_campus removed=true\n"
    }
}

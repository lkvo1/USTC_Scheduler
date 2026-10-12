package cn.edu.ustc.scheduler

import android.content.Context
import android.os.SystemClock
import cn.edu.ustc.scheduler.campus.CampusSnapshot
import cn.edu.ustc.scheduler.feature.campus.CampusRepository

/** Exercise the real signed-in repository path; output only durations and aggregate counts. */
object TamSyncChecks {
    @JvmStatic
    fun run(context: Context): String {
        val before = CampusRepository.load(context)
        check(before.loggedIn && CampusRepository.tamEnabled(context)) { "请先登录并开启助教同步" }
        val startedAt = System.currentTimeMillis()
        val started = SystemClock.elapsedRealtime()
        CampusRepository.refreshTam(context, force = true)
        while (CampusRepository.state.value.tamSyncing && SystemClock.elapsedRealtime() - started < 90_000L) {
            Thread.sleep(100)
        }
        val after = CampusRepository.state.value
        check(!after.tamSyncing) { "助教同步超过90秒" }
        check(after.tamError == null && !after.needLogin) { "助教同步失败或需要重新登录" }
        val snapshot = checkNotNull(after.snapshot)
        check(snapshot.tamSyncedAt >= startedAt) { "助教同步没有产生新结果" }
        check(snapshot.sources.single { it.id == CampusSnapshot.SOURCE_TAM }.ok) { "助教来源未成功" }
        check(snapshot.syncedAt == (before.snapshot?.syncedAt ?: 0L)) { "助教同步误改校园同步时间" }
        check(snapshot.events == before.snapshot?.events.orEmpty() && snapshot.bb == before.snapshot?.bb.orEmpty()) {
            "助教同步误改课表或BB作业"
        }
        val tam = checkNotNull(snapshot.tam)
        return "PASS: tam_sync duration_ms=${SystemClock.elapsedRealtime() - started}" +
            " courses=${tam.courses.size} pending=${tam.workItems.count { !it.done }}" +
            " total_work=${tam.workItems.size} campus_cache_preserved=true\n"
    }
}

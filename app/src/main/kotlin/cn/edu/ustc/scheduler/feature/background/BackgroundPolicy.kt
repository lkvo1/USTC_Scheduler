package cn.edu.ustc.scheduler.feature.background

import cn.edu.ustc.scheduler.feature.campus.CampusState
import cn.edu.ustc.scheduler.feature.mail.MailState

/** The periodic job's shape, as built and as JobScheduler reports a pending job back. */
data class JobSpec(val intervalMillis: Long, val flexMillis: Long, val needsNetwork: Boolean, val persisted: Boolean)

/** What one background run did with a source; [label] is for the debug status and the dev log. */
enum class SyncOutcome(val label: String) {
    NOT_SET_UP("未设置"),
    FRESH("不久前同步过"),
    BLOCKED("密码被拒，等用户处理"),
    SYNCED("已同步"),
    NEED_LOGIN("需要重新登录"),
    FAILED("同步失败"),
    UNFINISHED("没有在时限内完成"),
}

enum class ListenerOutcome(val label: String) {
    NOT_GRANTED("没有通知读取权限"),
    CONNECTED("本来就已连接"),
    RECONNECTED("已重新连接"),
    NOT_CONNECTED("请求重连后仍未连接"),
}

/** Pure rules of the periodic background job (see [BackgroundSync]). */
object BackgroundPolicy {
    private const val HOUR = 60 * 60 * 1000L
    const val PERIOD_MILLIS = 2 * HOUR
    /** The job runs somewhere in the last hour of each period, so the system can batch it with others. */
    const val FLEX_MILLIS = HOUR
    /**
     * Background campus syncs: the pages wait 12 hours, which is fine while the user looks at them,
     * but would leave a new BB assignment unseen for half a day when the app stays closed. With
     * the 2-hour period this syncs the campus sources about every third run.
     */
    const val CAMPUS_MAX_AGE_MILLIS = 6 * HOUR
    /** Below the 10 minutes JobScheduler gives one run. */
    const val RUN_TIMEOUT_MILLIS = 8 * 60 * 1000L

    val SPEC = JobSpec(PERIOD_MILLIS, FLEX_MILLIS, needsNetwork = true, persisted = true)

    /**
     * Rescheduling restarts the period, so an app opened every hour would never let the job run;
     * only a missing job or one from an older definition is scheduled again.
     */
    fun needsSchedule(pending: JobSpec?): Boolean = pending != SPEC

    /** [ran]: the run started a campus sync or found one running, and waited for it. */
    fun campusOutcome(ran: Boolean, before: CampusState, after: CampusState, finished: Boolean): SyncOutcome = when {
        !ran -> if (before.loggedIn) SyncOutcome.FRESH else SyncOutcome.NOT_SET_UP
        !finished -> SyncOutcome.UNFINISHED
        (after.snapshot?.syncedAt ?: 0L) > (before.snapshot?.syncedAt ?: 0L) -> SyncOutcome.SYNCED
        // needLogin stays set until the user signs in, so it only counts when nothing new arrived.
        after.needLogin || !after.loggedIn -> SyncOutcome.NEED_LOGIN
        else -> SyncOutcome.FAILED
    }

    fun mailOutcome(ran: Boolean, before: MailState, after: MailState, finished: Boolean): SyncOutcome = when {
        !ran -> when {
            !before.configured -> SyncOutcome.NOT_SET_UP
            before.authFailed -> SyncOutcome.BLOCKED
            else -> SyncOutcome.FRESH
        }
        !finished -> SyncOutcome.UNFINISHED
        after.syncedAt > before.syncedAt -> SyncOutcome.SYNCED
        after.authFailed -> SyncOutcome.BLOCKED
        else -> SyncOutcome.FAILED
    }

    fun listenerOutcome(granted: Boolean, connectedBefore: Boolean, connectedAfter: Boolean): ListenerOutcome = when {
        !granted -> ListenerOutcome.NOT_GRANTED
        connectedBefore -> ListenerOutcome.CONNECTED
        connectedAfter -> ListenerOutcome.RECONNECTED
        else -> ListenerOutcome.NOT_CONNECTED
    }
}

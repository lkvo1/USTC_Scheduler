package cn.edu.ustc.scheduler.feature.campus

import cn.edu.ustc.scheduler.campus.BbClient

/**
 * Which BB tasks a complete sync removes (see CampusSnapshot.bbKnown): imported under `bb:`,
 * not completed, missing from every assignment BB currently shows in the current term's courses,
 * and either undated or due inside the window the sync read. That clears other terms' assignments
 * and copied, unreleased ones imported by older versions, while completed tasks and older
 * deadlines stay as history.
 */
object BbCleanup {
    const val KEY_PREFIX = "bb:"
    private const val DAY = 86_400_000L

    fun removable(key: String, completed: Boolean, dueAt: Long, known: Set<String>, syncedAt: Long): Boolean {
        if (!key.startsWith(KEY_PREFIX) || completed) return false
        if (key.removePrefix(KEY_PREFIX) in known) return false
        val from = syncedAt - BbClient.PAST_DAYS * DAY
        val until = syncedAt + BbClient.FUTURE_DAYS * DAY
        return dueAt == 0L || dueAt in from..until
    }
}

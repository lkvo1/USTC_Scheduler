package cn.edu.ustc.scheduler.feature.groups

/** Whether notifications from every chat are imported, or only from chats the user ticked. */
enum class CollectMode { ALL, SELECTED }

/** A chat as seen in a notification: the client package plus the conversation title. */
data class GroupKey(val packageName: String, val title: String) {
    /** Stable string form for SharedPreferences sets; the separator cannot appear in titles. */
    fun encode(): String = packageName + SEPARATOR + title

    companion object {
        private const val SEPARATOR = '\u001F'

        fun decode(value: String): GroupKey? {
            val index = value.indexOf(SEPARATOR)
            if (index <= 0 || index == value.lastIndex) return null
            return GroupKey(value.substring(0, index), value.substring(index + 1))
        }
    }
}

/** A chat that recently posted a notification. Only package, title and time are kept, never text. */
data class SeenGroup(val key: GroupKey, val lastSeenAt: Long)

/** Pure decisions behind the allowlist, kept free of Android so they run as JVM unit tests. */
object GroupAllowlistPolicy {
    const val MAX_RECENT = 100

    fun accepts(mode: CollectMode, allowed: Set<GroupKey>, key: GroupKey): Boolean = when (mode) {
        CollectMode.ALL -> true
        // A notification without a title cannot be matched to a ticked chat, so it is skipped.
        CollectMode.SELECTED -> key.title.isNotBlank() && key in allowed
    }

    /** Moves [key] to the front with time [at], keeping at most [MAX_RECENT] entries. */
    fun touch(recent: List<SeenGroup>, key: GroupKey, at: Long): List<SeenGroup> {
        val updated = ArrayList<SeenGroup>(recent.size + 1)
        updated += SeenGroup(key, at)
        recent.filterTo(updated) { it.key != key }
        return updated.sortedByDescending { it.lastSeenAt }.take(MAX_RECENT)
    }

    /** One-line state for the settings row, e.g. "全部群" or "已选 3 个". */
    fun summary(mode: CollectMode, allowedCount: Int): String = when (mode) {
        CollectMode.ALL -> "全部群"
        CollectMode.SELECTED -> "已选 $allowedCount 个"
    }
}

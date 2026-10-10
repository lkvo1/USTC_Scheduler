package cn.edu.ustc.scheduler.feature.groups

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Persists the chat allowlist in its own preferences file so it never mixes with task data.
 * MessageListener (Java) uses the @JvmStatic entry points; the settings screen uses the instance API.
 */
class GroupAllowlistStore(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    var mode: CollectMode
        get() = if (prefs.getString(KEY_MODE, null) == CollectMode.SELECTED.name) CollectMode.SELECTED else CollectMode.ALL
        set(value) {
            prefs.edit { putString(KEY_MODE, value.name) }
        }

    fun allowed(): Set<GroupKey> =
        prefs.getStringSet(KEY_ALLOWED, emptySet()).orEmpty().mapNotNullTo(HashSet()) { GroupKey.decode(it) }

    fun setAllowed(key: GroupKey, allowed: Boolean) = synchronized(LOCK) {
        // getStringSet's result must not be modified in place.
        val current = HashSet(prefs.getStringSet(KEY_ALLOWED, emptySet()).orEmpty())
        if (allowed) current += key.encode() else current -= key.encode()
        // Synchronous so a listener process started right after (or a test) sees the change.
        prefs.edit(commit = true) { putStringSet(KEY_ALLOWED, current) }
    }

    fun recent(): List<SeenGroup> = decodeRecent(prefs.getString(KEY_RECENT, null))

    fun recordSeen(key: GroupKey, at: Long) = synchronized(LOCK) {
        val updated = GroupAllowlistPolicy.touch(recent(), key, at)
        prefs.edit { putString(KEY_RECENT, encodeRecent(updated)) }
    }

    /** Forgets the recent list but keeps ticked chats, so they still apply when they reappear. */
    fun clearRecent() = synchronized(LOCK) {
        prefs.edit { remove(KEY_RECENT) }
    }

    fun shouldImport(key: GroupKey): Boolean = GroupAllowlistPolicy.accepts(mode, allowed(), key)

    fun summary(): String = GroupAllowlistPolicy.summary(mode, allowed().size)

    companion object {
        private const val FILE = "group_allowlist"
        private const val KEY_MODE = "mode"
        private const val KEY_ALLOWED = "allowed"
        private const val KEY_RECENT = "recent"
        private val LOCK = Any()

        @JvmStatic
        fun shouldImport(context: Context, packageName: String, title: String): Boolean =
            GroupAllowlistStore(context).shouldImport(GroupKey(packageName, title.trim()))

        @JvmStatic
        fun recordSeen(context: Context, packageName: String, title: String, at: Long) {
            val trimmed = title.trim()
            if (trimmed.isEmpty()) return
            GroupAllowlistStore(context).recordSeen(GroupKey(packageName, trimmed), at)
        }

        @JvmStatic
        fun summary(context: Context): String = GroupAllowlistStore(context).summary()

        private fun encodeRecent(groups: List<SeenGroup>): String {
            val array = JSONArray()
            for (group in groups) {
                array.put(
                    JSONObject()
                        .put("p", group.key.packageName)
                        .put("t", group.key.title)
                        .put("at", group.lastSeenAt),
                )
            }
            return array.toString()
        }

        private fun decodeRecent(json: String?): List<SeenGroup> {
            if (json.isNullOrEmpty()) return emptyList()
            return try {
                val array = JSONArray(json)
                (0 until array.length()).mapNotNull { index ->
                    val item = array.optJSONObject(index) ?: return@mapNotNull null
                    val packageName = item.optString("p")
                    val title = item.optString("t")
                    if (packageName.isEmpty() || title.isEmpty()) null
                    else SeenGroup(GroupKey(packageName, title), item.optLong("at"))
                }
            } catch (_: JSONException) {
                emptyList()
            }
        }
    }
}

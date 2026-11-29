package cn.edu.ustc.scheduler.feature.watch

import android.content.Context
import androidx.core.content.edit
import cn.edu.ustc.scheduler.campus.CoursePage
import cn.edu.ustc.scheduler.campus.PageValidators
import cn.edu.ustc.scheduler.feature.sync.DriveSync
import org.json.JSONObject

internal data class Watch(
    val id: Int, val revision: Long, val name: String, val url: String, val hours: Int, val enabled: Boolean,
    val checkedAt: Long, val status: String, val jobFailed: Boolean, val minutes: Int = hours * 60,
)

internal data class WatchBaseline(val hashes: Set<String>?, val validators: PageValidators)

/** Only user-entered settings, HTTP validators and hashes of visible text persist between checks. */
internal object PageSubscriptions {
    val intervals = listOf(1, 6, 24)
    fun prefs(context: Context) = context.getSharedPreferences("course_pages", Context.MODE_PRIVATE)
    private fun key(id: Int) = "watch/$id"

    private fun read(json: JSONObject) = Watch(json.getInt("id"), json.getLong("rev"), json.getString("name"),
        json.getString("url"), json.getInt("hours"), json.getBoolean("enabled"), json.optLong("at"), json.optString("status"),
        json.optBoolean("job_failed"),json.optInt("minutes",json.getInt("hours")*60))

    fun get(context: Context, id: Int): Watch? = prefs(context).getString(key(id), null)?.let { read(JSONObject(it)) }

    fun all(context: Context): List<Watch> = prefs(context).all.entries.asSequence()
        .filter { it.key.startsWith("watch/") }.map { read(JSONObject(it.value as String)) }.sortedBy { it.id }.toList()

    @Synchronized
    fun save(context: Context, previous: Watch?, label: String, input: String, hours: Int, enabled: Boolean, minutes: Int = if(previous?.hours == hours) previous.minutes else hours*60): Watch {
        val url = CoursePage.address(input).toASCIIString()
        require(hours in intervals && minutes in 15..10080)
        require(all(context).none { it.id != previous?.id && it.url == url }) { "该网址已在监听列表中" }
        val prefs = prefs(context)
        val old = previous?.let { get(context, it.id) }
        require(previous == null || old?.revision == previous.revision) { "网页设置已改变，请重新打开" }
        val id = old?.id ?: (prefs.getInt("last_id", 0) + 1)
        val changedUrl = old?.url != url
        val data = JSONObject().put("id", id).put("rev", (old?.revision ?: 0L) + 1)
            .put("name", label.trim().ifBlank { CoursePage.address(url).host }.take(80))
            .put("url", url).put("hours", hours).put("minutes",minutes).put("enabled", enabled)
            .put("job_failed", enabled && old?.jobFailed == true)
            .put("at", if (changedUrl) 0L else old?.checkedAt ?: 0L)
            .put("status", if (changedUrl) "等待首次读取" else old?.status.orEmpty())
        // Retain the write result so save can report a storage failure.
        @Suppress("UseKtx")
        val edit = prefs.edit().putString(key(id), data.toString())
        if (old == null) edit.putInt("last_id", id)
        if (changedUrl) edit.remove("hashes/$id").remove("validators/$id")
        check(edit.commit()) { "网页设置保存失败" }
        DriveSync.localChange(context)
        return read(data)
    }

    @Synchronized
    fun delete(context: Context, id: Int) {
        @Suppress("UseKtx")
        val written = prefs(context).edit().remove(key(id)).remove("hashes/$id").remove("validators/$id").commit()
        check(written)
        DriveSync.localChange(context)
    }

    @Synchronized
    fun baseline(context: Context, id: Int): WatchBaseline {
        val prefs = prefs(context)
        val headers = JSONObject(prefs.getString("validators/$id", "{}") ?: "{}")
        return WatchBaseline(prefs.getStringSet("hashes/$id", null)?.toSet(),
            PageValidators(headers.optString("url"), headers.optString("etag"), headers.optString("modified")))
    }

    @Synchronized
    fun <T> whileCurrent(context: Context, watch: Watch, block: () -> T): T {
        val current = get(context, watch.id)
        if (current == null || current.revision != watch.revision || !current.enabled || Thread.currentThread().isInterrupted) throw InterruptedException()
        return block()
    }

    fun finish(context: Context, watch: Watch, status: String, baseline: WatchBaseline? = null) = whileCurrent(context, watch) {
        val prefs = prefs(context)
        val data = JSONObject(prefs.getString(key(watch.id), null)!!).put("at", System.currentTimeMillis()).put("status", status)
        @Suppress("UseKtx")
        val edit = prefs.edit().putString(key(watch.id), data.toString())
        baseline?.let {
            edit.putStringSet("hashes/${watch.id}", it.hashes)
            edit.putString("validators/${watch.id}", JSONObject().put("url", it.validators.target)
                .put("etag", it.validators.etag).put("modified", it.validators.modified).toString())
        }
        check(edit.commit()) { "读取进度保存失败" }
    }

    @Synchronized
    fun scheduled(context: Context, watch: Watch, success: Boolean) {
        val prefs = prefs(context)
        val data = prefs.getString(key(watch.id), null)?.let { JSONObject(it) } ?: return
        val failed = !success
        if (data.getLong("rev") != watch.revision || data.optBoolean("job_failed") == failed) return
        prefs.edit { putString(key(watch.id), data.put("job_failed", failed).toString()) }
    }
}

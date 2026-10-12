package cn.edu.ustc.scheduler.campus

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDateTime

/** Only course/work data is cached; the TAM login token is never part of a snapshot. */
internal object TamCacheCodec {
    fun encode(snapshot: TamSnapshot): JSONObject = JSONObject()
        .put("courses", JSONArray().apply {
            snapshot.courses.forEach { c -> put(JSONObject()
                .put("id", c.id).put("title", c.title).put("code", c.code)
                .put("lessonCode", c.lessonCode).put("teachers", c.teachers)
                .put("schedule", c.schedule).put("duty", c.duty).put("url", c.url)) }
        })
        .put("workItems", JSONArray().apply {
            snapshot.workItems.forEach { w -> put(JSONObject()
                .put("id", w.id).put("title", w.title).put("course", w.course)
                .put("detail", w.detail).put("due", w.due?.toString())
                .put("done", w.done).put("url", w.url)
                .put("resubmissionRequired", w.resubmissionRequired)) }
        })

    fun decode(json: JSONObject): TamSnapshot = TamSnapshot(
        courses = (json.optJSONArray("courses") ?: JSONArray()).objects().map { c ->
            TamCourse(c.getString("id"), c.optString("title"), c.optString("code"),
                c.optString("lessonCode"), c.optString("teachers"), c.optString("schedule"),
                c.optString("duty"), c.optString("url"))
        },
        workItems = (json.optJSONArray("workItems") ?: JSONArray()).objects().map { w ->
            TamWorkItem(w.getString("id"), w.optString("title"), w.optString("course"),
                w.optString("detail"), w.optStringOrNull("due")?.let(LocalDateTime::parse),
                w.optBoolean("done"), w.optString("url"), w.optBoolean("resubmissionRequired", false))
        },
    )

    private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }
}

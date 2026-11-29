package cn.edu.ustc.scheduler.feature.campus

import android.content.Context
import cn.edu.ustc.scheduler.campus.*
import cn.edu.ustc.scheduler.feature.sync.DriveSync
import java.time.LocalDate
import org.json.JSONArray
import org.json.JSONObject

internal class CourseCache(private val context: Context) {
    val prefs = context.getSharedPreferences("course_display_cache", Context.MODE_PRIVATE)

    fun list() =
        prefs.all
            .filterKeys { it.startsWith("course/") }
            .map { (key, v) ->
                val r = JSONObject(v as String)
                BbCourse(
                    key.substringAfter('/'),
                    r.optString("code"),
                    r.optString("name"),
                    BbTerm(
                        r.optString("term"),
                        r.optString("termStart").takeIf(String::isNotBlank)?.let(LocalDate::parse),
                        r.optString("termEnd").takeIf(String::isNotBlank)?.let(LocalDate::parse),
                    ),
                    r.optString("role"),
                )
            }

    @Synchronized
    fun roster(list: BbCourses) {
        val edit = prefs.edit()
        if (!list.incomplete)
            prefs.all.keys
                .filter {
                    it.startsWith("course/") &&
                        it.substringAfter('/') !in list.courses.map(BbCourse::id)
                }
                .forEach(edit::remove)
        for (c in list.courses) edit.putString(
            "course/" + c.id,
            JSONObject()
                .put("name", c.name)
                .put("code", c.courseId)
                .put("term", c.term?.name.orEmpty())
                .put("termStart", c.term?.start?.toString())
                .put("termEnd", c.term?.end?.toString())
                .put("role", c.courseRole)
                .put("datedRoster", true)
                .toString(),
        )
        edit.apply()
        DriveSync.localChange(context)
    }

    private fun key(course: BbCourse, tab: BbSection) =
        "section/" + course.id + "/" + if (tab == BbSection.MATERIALS) "资源" else tab.label

    fun write(course: BbCourse, tab: BbSection, rows: List<JSONObject>, partial: Boolean = false) {
        prefs
            .edit()
            .putString(
                key(course, tab),
                JSONObject().put("rows", JSONArray(rows)).put("partial", partial).toString(),
            )
            .apply()
        DriveSync.localChange(context)
    }

    fun clear() {
        prefs.edit().clear().apply()
        DriveSync.localChange(context)
    }

    fun read(course: BbCourse, tab: BbSection) =
        prefs.getString(key(course, tab), null)?.let { JSONObject(it).getJSONArray("rows") }
}

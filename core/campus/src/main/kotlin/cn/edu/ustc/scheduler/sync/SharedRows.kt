package cn.edu.ustc.scheduler.sync

import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.temporal.TemporalAdjusters
import org.json.JSONArray
import org.json.JSONObject

fun patternFields(pattern: JSONObject) =
    pattern.fieldCopy("days", "every", "anchor", "end", "cycle")

fun eventFields(row: JSONObject) =
    row.fieldCopy(
            "title",
            "source",
            "notes",
            "start",
            "minutes",
            "kind",
            "location",
            "repeat",
            "pattern",
        )
        .put(
            "pattern",
            if (row.optString("repeat") == "custom") patternFields(row.getJSONObject("pattern"))
            else JSONObject.NULL,
        )

fun courseFields(row: JSONObject) =
    row.fieldCopy("name", "code", "term", "termStart", "termEnd", "role", "datedRoster", "period")

fun sourceFields(row: JSONObject) = row.fieldCopy("name", "type", "address", "frequency", "enabled")

/**
 * A synced cache contains display text only. File IDs, download links and submission contents stay
 * local.
 */
fun sectionFields(section: JSONObject): JSONObject {
    val data = section.optJSONArray("rows") ?: JSONArray()
    val rows = JSONArray()
    val materials = section.optString("id").endsWith("/资源")
    for (i in 0 until data.length()) {
        val row = data.getJSONObject(i).fieldCopy("id", "title", "text", "meta", "due")
        if (materials) row.remove("id")
        rows.put(row)
    }
    return JSONObject().put("rows", rows).put("partial", section.optBoolean("partial"))
}

fun patternFor(e: JSONObject): JSONObject {
    val start = LocalDateTime.parse(e.getString("start"))
    val original = e.optJSONObject("pattern")
    val day = start.toLocalDate()
    return (original?.let { JSONObject(it.toString()) }
            ?: JSONObject()
                .put(
                    "days",
                    JSONArray(
                        if (e.optString("repeat") == "daily") (1..7).toList()
                        else listOf(day.dayOfWeek.value)
                    ),
                )
                .put("start", day.toString())
                .put(
                    "anchor",
                    day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).toString(),
                )
                .put("every", 1))
        .put("start", day.toString())
        .put("time", start.toLocalTime().toString())
        .put("title", e.getString("title"))
        .put("notes", e.optString("notes"))
}

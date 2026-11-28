package cn.edu.ustc.scheduler.campus

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The publication is a calendar marker, identified independently of its title or publication time. */
data class BbNoticeEntry(val course: BbCourse, val notice: BbAnnouncement) {
    fun event(): CampusEvent? {
        val whenPosted = notice.posted ?: return null
        return CampusEvent("bb-notice:${course.id}:${notice.id}", EventKind.ANNOUNCEMENT, notice.title, whenPosted,
            if (notice.dateOnly) whenPosted.toLocalDate().atTime(LocalTime.MAX) else whenPosted,
            course.name, bbNotice = this)
    }

    internal fun encode(): JSONObject = JSONObject()
        .put("course", course.id).put("code", course.courseId).put("name", course.name).put("role", course.courseRole)
        .put("id", notice.id).put("title", notice.title).put("body", notice.text)
        .put("posted", notice.posted?.toString()).put("label", notice.dateLabel).put("day", notice.dateOnly)
        .put("files", JSONArray().apply {
            notice.attachments.forEach { put(JSONObject().put("path", it.path).put("name", it.name).put("mime", it.mime)) }
        })

    companion object {
        internal fun decode(obj: JSONObject): BbNoticeEntry {
            val title = obj.getString("title")
            val files = obj.optJSONArray("files") ?: JSONArray()
            return BbNoticeEntry(BbCourse(obj.getString("course"), obj.optString("code"), obj.optString("name"), courseRole = obj.optString("role")),
                BbAnnouncement(obj.getString("id"), title, obj.optString("body"),
                    obj.optStringOrNull("posted")?.let(LocalDateTime::parse), obj.optStringOrNull("label"),
                    (0 until files.length()).map { i -> files.getJSONObject(i).let {
                        BbResource(it.getString("path"), it.optString("name"), title, it.optString("mime"))
                    } }, obj.optBoolean("day")))
        }
    }
}

internal object BbPostedDate {
    private val yearFirst = Regex("""\b(20\d{2})\s*[-/.年]\s*(\d{1,2})\s*[-/.月]\s*(\d{1,2})""")
    private val us = Regex("""\b(\d{1,2})/(\d{1,2})/(20\d{2})\b""")
    private val monthName = Regex("""\b([A-Za-z]{3,9})\s+(\d{1,2}),?\s+(20\d{2})\b""")
    private val clock = Regex("""(?:(上午|下午|凌晨|晚上)\s*)?(\d{1,2})[:：时](\d{1,2})(?:[:：分](\d{1,2}))?\s*([AP]M)?""", RegexOption.IGNORE_CASE)

    fun parse(label: String?): Pair<LocalDateTime, Boolean>? {
        if (label.isNullOrBlank()) return null
        runCatching { OffsetDateTime.parse(label).atZoneSameInstant(CAMPUS_ZONE).toLocalDateTime() }.getOrNull()?.let { return it to false }
        runCatching { LocalDateTime.parse(label) }.getOrNull()?.let { return it to false }
        val date = runCatching {
            yearFirst.find(label)?.destructured?.let { (y,m,d) -> LocalDate.of(y.toInt(),m.toInt(),d.toInt()) }
                ?: us.find(label)?.destructured?.let { (m,d,y) -> LocalDate.of(y.toInt(),m.toInt(),d.toInt()) }
                ?: monthName.find(label)?.destructured?.let { (m,d,y) ->
                    LocalDate.parse("${m.take(3)} $d $y", DateTimeFormatter.ofPattern("MMM d yyyy", Locale.ENGLISH))
                }
        }.getOrNull() ?: return null
        val time = clock.find(label) ?: return date.atStartOfDay() to true
        val (prefix,h,m,s,suffix) = time.destructured
        val period = prefix + suffix.uppercase(Locale.ROOT)
        val hour = if (period.isEmpty()) h.toInt() else h.toInt() % 12 + if (period in setOf("PM","下午","晚上")) 12 else 0
        return runCatching { date.atTime(hour, m.toInt(), s.toIntOrNull() ?: 0) to false }.getOrNull()
    }
}

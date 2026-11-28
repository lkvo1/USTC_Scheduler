package cn.edu.ustc.scheduler.campus

import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate

data class BbTerm(val name: String, val start: LocalDate?, val end: LocalDate?) {
    companion object {
        fun read(json: JSONObject): BbTerm {
            val duration = json.optJSONObject("availability")?.optJSONObject("duration")
            fun date(key: String): LocalDate? = duration?.optStringOrNull(key)?.let {
                runCatching { Instant.parse(it).atZone(CAMPUS_ZONE).toLocalDate() }
                    .recoverCatching { _ -> LocalDate.parse(it) }.getOrNull()
            }
            return BbTerm(json.optString("name"), date("start"), date("end"))
        }
    }
}

enum class CoursePeriod(val label: String) {
    CURRENT("当前学期"), HISTORY("历史学期"), UPCOMING("即将开始"), UNKNOWN("学期未标注")
}

val courseListOrder: Comparator<BbCourse> = compareByDescending<BbCourse> { it.term?.start }
    .thenByDescending { it.courseId.substringAfterLast('.') }.thenBy { it.name }.thenBy { it.id }

val BbCourse.staffLabel: String? get() = when (courseRole) {
    "TeachingAssistant" -> "我是助教"
    "Instructor" -> "我是教师"
    "Grader" -> "我是批阅者"
    else -> null
}

private val courseCodeTerm = Regex("""(?:^|[.\s_-])(\d{4})(FA|SP|SU)$""", RegexOption.IGNORE_CASE)
fun BbCourse.period(today: LocalDate): CoursePeriod {
    val start = term?.start
    val end = term?.end
    if (start != null && end != null && !end.isBefore(start)) return when {
        today < start -> CoursePeriod.UPCOMING
        today > end -> CoursePeriod.HISTORY
        else -> CoursePeriod.CURRENT
    }
    if (start == null && end != null && today > end) return CoursePeriod.HISTORY
    if (end == null && start != null && today < start) return CoursePeriod.UPCOMING
    val match = courseCodeTerm.find(courseId.trim().uppercase()) ?: return CoursePeriod.UNKNOWN
    val code = match.groupValues[1] + match.groupValues[2]
    if (code in BbClient.currentTermCodes(today)) return CoursePeriod.CURRENT
    val season = when (match.groupValues[2]) { "SP" -> 3; "SU" -> 7; else -> 9 }
    return if (LocalDate.of(match.groupValues[1].toInt(), season, 1) > today) CoursePeriod.UPCOMING else CoursePeriod.HISTORY
}

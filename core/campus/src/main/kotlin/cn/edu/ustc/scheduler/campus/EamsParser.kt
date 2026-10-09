package cn.edu.ustc.scheduler.campus

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.TemporalAdjusters

/** Parsing for jw.ustc.edu.cn responses; field names follow pyustc's eams/_course.py. */
object EamsParser {
    private val OPTION = Regex("""<option([^>]*)value="(\d+)"[^>]*>(.+?)</option>""", RegexOption.DOT_MATCHES_ALL)

    /** Semester choices on /for-std/course-table; the `selected` one is the current semester. */
    fun semesters(html: String): List<SemesterOption> = OPTION.findAll(html).mapNotNull { match ->
        val name = match.groupValues[3].replace(Regex("<[^>]+>"), "").trim()
        if (!name.contains("学期")) return@mapNotNull null
        SemesterOption(match.groupValues[2].toLong(), name, match.groupValues[1].contains("selected"))
    }.toList()

    /** /for-std/course-table redirects to a URL ending in the student's internal ID. */
    fun studentId(finalUrl: String): Long? =
        finalUrl.substringBefore('?').trimEnd('/').substringAfterLast('/').toLongOrNull()

    /** `{"weekIndex": N}`; values outside 1..30 (vacations) are treated as unknown. */
    fun teachWeek(json: String): Int? {
        val week = JSONObject(json).optInt("weekIndex", 0)
        return week.takeIf { it in 1..30 }
    }

    /** Monday of week 1, given that [today] falls in teaching week [week]. */
    fun firstMonday(today: LocalDate, week: Int): LocalDate =
        today.with(TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY)).minusWeeks((week - 1).toLong())

    /**
     * Activities from print-data. When the response carries `weekIndexes` they are used; otherwise
     * every activity is tagged with [requestedWeek] (the caller then asks week by week).
     */
    fun courseTable(json: String, requestedWeek: Int?): List<CourseActivity> {
        val vm = JSONObject(json).optJSONObject("studentTableVm") ?: throw CampusException("课表数据格式变化：缺少 studentTableVm")
        val activities = vm.optJSONArray("activities") ?: return emptyList()
        return (0 until activities.length()).mapNotNull { index ->
            val item = activities.optJSONObject(index) ?: return@mapNotNull null
            val weeks = weeksOf(item) ?: listOfNotNull(requestedWeek)
            CourseActivity(
                code = item.optString("lessonCode"),
                name = item.optString("courseName").ifBlank { "课程" },
                place = place(item),
                teachers = teachers(item.optJSONArray("teacherDeepVms")),
                weekday = item.optInt("weekday"),
                startTime = item.optString("startDate"),
                endTime = item.optString("endDate"),
                startUnit = item.optInt("startUnit"),
                endUnit = item.optInt("endUnit"),
                weeks = weeks,
            )
        }.filter { it.weekday in 1..7 && parseTime(it.startTime) != null && parseTime(it.endTime) != null }
    }

    /** True when no activity carries a week list, so the semester has to be fetched one week at a time. */
    fun needsPerWeekFetch(json: String): Boolean {
        val activities = JSONObject(json).optJSONObject("studentTableVm")?.optJSONArray("activities") ?: return false
        return activities.length() > 0 && (0 until activities.length()).none { index ->
            activities.optJSONObject(index)?.let { weeksOf(it) } != null
        }
    }

    /**
     * Teaching weeks of one activity. The live service (2026 autumn) sends `weeksArray` and
     * `weeksStr`; pyustc's era used `weekIndexes`. Null when none is present.
     */
    internal fun weeksOf(item: JSONObject): List<Int>? {
        item.optJSONArray("weekIndexes")?.ints()?.takeIf { it.isNotEmpty() }?.let { return it }
        item.optJSONArray("weeksArray")?.ints()?.takeIf { it.isNotEmpty() }?.let { return it }
        return item.optStringOrNull("weeksStr")?.let(::parseWeeks)?.takeIf { it.isNotEmpty() }
    }

    /**
     * Parses week descriptions such as "1-16", "1-8,10-16", "2-16(双)", "1~15周(单)" or "3,5,7".
     * 单/双 keep only odd/even weeks of the range they follow.
     */
    fun parseWeeks(text: String): List<Int> {
        val weeks = sortedSetOf<Int>()
        for (part in text.replace('，', ',').replace('、', ',').split(',')) {
            val odd = part.contains('单')
            val even = part.contains('双')
            val numbers = Regex("""\d+""").findAll(part).map { it.value.toInt() }.toList()
            if (numbers.isEmpty()) continue
            val range = if (numbers.size >= 2 && Regex("[-~～至]").containsMatchIn(part)) numbers[0]..numbers[1] else numbers[0]..numbers[0]
            for (week in range) {
                if ((odd && week % 2 == 0) || (even && week % 2 == 1)) continue
                if (week in 1..30) weeks += week
            }
        }
        return weeks.toList()
    }

    /** Merges per-week results so each class appears once with all of its weeks. */
    fun merge(perWeek: List<CourseActivity>): List<CourseActivity> =
        perWeek.groupBy { listOf(it.code, it.name, it.weekday, it.startTime, it.endTime, it.place) }
            .map { (_, group) -> group.first().copy(weeks = group.flatMap { it.weeks }.distinct().sorted()) }

    /** Expands recurring activities into dated class meetings. */
    fun expand(activities: List<CourseActivity>, firstMonday: LocalDate): List<CampusEvent> =
        activities.flatMap { activity ->
            val start = parseTime(activity.startTime)!!
            val end = parseTime(activity.endTime)!!
            activity.weeks.filter { it >= 1 }.map { week ->
                val date = firstMonday.plusWeeks((week - 1).toLong()).plusDays((activity.weekday - 1).toLong())
                CampusEvent(
                    id = "course:${activity.code}:${date}:${activity.startTime}",
                    kind = if (activity.name.contains("考试")) EventKind.EXAM else EventKind.COURSE,
                    title = activity.name,
                    start = date.atTime(start),
                    end = date.atTime(end),
                    location = activity.place,
                    detail = buildString {
                        append("第${activity.startUnit}")
                        if (activity.endUnit != activity.startUnit) append("-${activity.endUnit}")
                        append("节")
                        if (activity.teachers.isNotEmpty()) append(" · ").append(activity.teachers.joinToString("、"))
                        if (activity.code.isNotBlank()) append(" · ").append(activity.code)
                    },
                )
            }
        }

    // pyustc: room, else customPlace; building only as a last resort.
    private fun place(item: JSONObject): String =
        item.optStringOrNull("room") ?: item.optStringOrNull("customPlace") ?: item.optStringOrNull("building") ?: ""

    private fun teachers(array: JSONArray?): List<String> {
        if (array == null) return emptyList()
        return (0 until array.length()).mapNotNull { array.optJSONObject(it)?.optJSONObject("person")?.optStringOrNull("nameZh") }
    }

    internal fun parseTime(text: String): LocalTime? = runCatching { LocalTime.parse(text.trim().padStart(5, '0')) }.getOrNull()
}

internal fun JSONObject.optStringOrNull(name: String): String? =
    if (isNull(name)) null else optString(name).trim().takeIf { it.isNotEmpty() && it != "null" }

internal fun JSONArray.ints(): List<Int> = (0 until length()).mapNotNull { index -> optInt(index, Int.MIN_VALUE).takeIf { it != Int.MIN_VALUE } }

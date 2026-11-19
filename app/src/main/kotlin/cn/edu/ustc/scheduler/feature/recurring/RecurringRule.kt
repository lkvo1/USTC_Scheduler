package cn.edu.ustc.scheduler.feature.recurring

import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/**
 * A task that comes back on fixed weekdays until [end], such as "每周一 09:45 交电磁学C作业" for a
 * semester. Each occurrence becomes an ordinary task (see [RecurringTasks]); this is only the rule.
 *
 * With [everyWeeks] 2 only the weeks an even number of weeks away from [anchor] (a Monday) count:
 * "每两周" anchors on the first week, "单周" / "双周" on the semester's first or second week.
 */
data class RecurringRule(
    val id: String,
    val title: String,
    val days: Set<DayOfWeek>,
    val time: LocalTime,
    /** First day that may have an occurrence. */
    val start: LocalDate,
    /** Last day that may have an occurrence, inclusive. */
    val end: LocalDate?,
    val everyWeeks: Int = 1,
    val anchor: LocalDate = monday(start),
    /** How the two-week cycle is called: "每两周", or "单周" / "双周" for teaching weeks. */
    val cycleName: String = "每两周",
    val notes: String = "",
    /** The sentence it was written from, kept as each occurrence's original text. */
    val text: String = "",
    val createdAt: Long = 0,
    val origin: String = "",
) {
    /** Whether [date] has an occurrence, ignoring the time of day. */
    fun occursOn(date: LocalDate): Boolean {
        if (date.isBefore(start) || (end != null && date.isAfter(end)) || date.dayOfWeek !in days) return false
        if (everyWeeks <= 1) return true
        return Math.floorMod(ChronoUnit.WEEKS.between(monday(anchor), monday(date)), everyWeeks.toLong()) == 0L
    }

    /** Occurrences from [from] (inclusive) to [until] (exclusive), in order. */
    fun occurrences(from: LocalDateTime, until: LocalDateTime): List<LocalDateTime> {
        val result = ArrayList<LocalDateTime>()
        var day = maxOf(from.toLocalDate(), start)
        while ((end == null || !day.isAfter(end)) && day.atTime(time).isBefore(until)) {
            val at = day.atTime(time)
            if (occursOn(day) && !at.isBefore(from)) result += at
            day = day.plusDays(1)
        }
        return result
    }

    /** The first occurrence at or after [from], or null once the rule has run out. */
    fun next(from: LocalDateTime): LocalDateTime? {
        var day = maxOf(from.toLocalDate(), start)
        val limit = minOf(end ?: LocalDate.MAX, day.plusWeeks(everyWeeks.coerceAtLeast(1).toLong()))
        while (!day.isAfter(limit)) {
            val at = day.atTime(time)
            if (occursOn(day) && !at.isBefore(from)) return at
            day = day.plusDays(1)
        }
        return null
    }

    /** How many occurrences remain from [from]. */
    fun remaining(from: LocalDateTime): Int? {
        val last = end ?: return null
        val first = maxOf(start, from.toLocalDate())
        val period = everyWeeks.coerceAtLeast(1) * 7L
        return days.sumOf { weekday ->
            var day = first.with(TemporalAdjusters.nextOrSame(weekday))
            if (day.atTime(time).isBefore(from)) day = day.plusWeeks(1)
            if (everyWeeks > 1 && !occursOn(day)) day = day.plusWeeks(1)
            if (day.isAfter(last)) 0 else (ChronoUnit.DAYS.between(day, last) / period + 1).toInt()
        }
    }

    /** "每周一、三 09:45", "每两周周五 18:00", "单周周三 14:00", "每天 07:00". */
    fun pattern(): String {
        val names = DAY_ORDER.filter { it in days }.joinToString("、") { DAY_NAMES.getValue(it) }
        val dayText = when {
            everyWeeks <= 1 && days.size == 7 -> "每天"
            everyWeeks <= 1 -> "每周$names"
            else -> "${cycleName}周$names"
        }
        return dayText + " " + time.format(TIME)
    }

    /** "每周一 09:45 · 到 1月11日". */
    fun summary(): String = pattern() + (end?.let { " · 到 " + it.format(DATE) } ?: " · 长期重复")

    companion object {
        val DAY_ORDER = listOf(
            DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY,
            DayOfWeek.FRIDAY, DayOfWeek.SATURDAY, DayOfWeek.SUNDAY,
        )
        val DAY_NAMES = mapOf(
            DayOfWeek.MONDAY to "一", DayOfWeek.TUESDAY to "二", DayOfWeek.WEDNESDAY to "三", DayOfWeek.THURSDAY to "四",
            DayOfWeek.FRIDAY to "五", DayOfWeek.SATURDAY to "六", DayOfWeek.SUNDAY to "日",
        )
        private val TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.CHINA)
        private val DATE = DateTimeFormatter.ofPattern("M月d日", Locale.CHINA)

        fun monday(date: LocalDate): LocalDate = date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

        fun toJson(rules: List<RecurringRule>): String = JSONArray().apply {
            rules.forEach { r ->
                put(
                    JSONObject()
                        .put("id", r.id).put("title", r.title)
                        .put("days", JSONArray(DAY_ORDER.filter { it in r.days }.map { it.value }))
                        .put("time", r.time.toString()).put("start", r.start.toString()).put("end", r.end?.toString() ?: JSONObject.NULL)
                        .put("every", r.everyWeeks).put("anchor", r.anchor.toString()).put("cycle", r.cycleName)
                        .put("notes", r.notes).put("text", r.text).put("created", r.createdAt).put("origin", r.origin),
                )
            }
        }.toString()

        /** Rules that cannot be read (a damaged entry) are left out rather than failing the rest. */
        fun fromJson(json: String?): List<RecurringRule> {
            val array = runCatching { JSONArray(json ?: "[]") }.getOrNull() ?: return emptyList()
            return (0 until array.length()).mapNotNull { i ->
                runCatching {
                    val o = array.getJSONObject(i)
                    val dayArray = o.getJSONArray("days")
                    val start = LocalDate.parse(o.getString("start"))
                    RecurringRule(
                        id = o.getString("id"),
                        title = o.getString("title"),
                        days = (0 until dayArray.length()).map { DayOfWeek.of(dayArray.getInt(it)) }.toSet(),
                        time = LocalTime.parse(o.getString("time")),
                        start = start,
                        end = if (o.isNull("end")) null else LocalDate.parse(o.getString("end")),
                        everyWeeks = o.optInt("every", 1).coerceIn(1, 2),
                        anchor = o.optString("anchor").takeIf { it.isNotEmpty() }?.let(LocalDate::parse) ?: monday(start),
                        cycleName = o.optString("cycle").ifEmpty { "每两周" },
                        notes = o.optString("notes"),
                        text = o.optString("text"),
                        createdAt = o.optLong("created"),
                        origin = o.optString("origin"),
                    )
                }.getOrNull()?.takeIf { it.days.isNotEmpty() && it.title.isNotBlank() }
            }
        }
    }
}

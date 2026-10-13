package cn.edu.ustc.scheduler.campus

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * One row of the student exam page (jw.ustc.edu.cn/for-std/exam-arrange). [start] and [end] are
 * Beijing time and null while the exam has no date yet; [timeText] keeps the page's wording.
 */
data class Exam(
    val lessonCode: String,
    val type: String,
    val course: String,
    val timeText: String,
    val start: LocalDateTime?,
    val end: LocalDateTime?,
    val room: String,
    val building: String,
    val campus: String,
    val note: String,
) {
    /** Stable across syncs, so a moved exam updates its task instead of adding a second one. */
    val key: String get() = KEY_PREFIX + listOf(lessonCode, course, type).joinToString(":") { it.trim() }

    val title: String get() = if (type.isBlank()) course else "$course（$type）"

    val location: String get() = listOf(room, building, campus).map { it.trim() }.filter { it.isNotEmpty() }.distinct().joinToString(" · ")

    /** Calendar block for a dated exam; null when the page gives no date or time yet. */
    fun event(): CampusEvent? {
        val from = start ?: return null
        return CampusEvent(
            id = key,
            kind = EventKind.EXAM,
            title = title,
            start = from,
            end = end ?: from,
            location = location,
            detail = listOf(type, note).map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" · "),
        )
    }

    companion object {
        const val KEY_PREFIX = "exam:"
    }
}

/**
 * Reads the `#exams` table. Its eight columns, as read by Life@USTC and DailyNic, are 课堂号,
 * 考试类型, 课程名, 考试时间 ("2026-01-10 08:30~10:30"), 考场, 教学楼, 校区 and 说明.
 */
object ExamParser {
    private val table = Regex("(?is)<table\\b[^>]*\\bid\\s*=\\s*[\"']exams[\"'][^>]*>(.*?)</table\\s*>")
    private val thead = Regex("(?is)<thead\\b[^>]*>.*?</thead\\s*>")
    private val tbody = Regex("(?is)<tbody\\b[^>]*>(.*?)</tbody\\s*>")
    private val row = Regex("(?is)<tr\\b[^>]*>(.*?)</tr\\s*>")
    private val cell = Regex("(?is)<td\\b[^>]*>(.*?)</td\\s*>")
    private val date = Regex("(\\d{4})\\s*[-/.年]\\s*(\\d{1,2})\\s*[-/.月]\\s*(\\d{1,2})")
    private val clock = Regex("(\\d{1,2})\\s*[:：]\\s*(\\d{2})")

    /** The exams on the page, or null when the page has no exam table (signed out, or redesigned). */
    fun parse(html: String): List<Exam>? {
        val content = table.find(html)?.groupValues?.get(1) ?: return null
        val body = tbody.find(content)?.groupValues?.get(1) ?: content.replace(thead, "")
        return row.findAll(body).mapNotNull { match ->
            val cells = cell.findAll(match.groupValues[1]).map { HtmlText.plain(it.groupValues[1]).replace('\n', ' ').trim() }.toList()
            // Header rows use <th> and give no cells; "no exams" rows span the table in a single cell.
            if (cells.size < 4 || cells[2].isEmpty()) return@mapNotNull null
            val (start, end) = times(cells[3]) ?: (null to null)
            Exam(
                lessonCode = cells[0],
                type = cells[1],
                course = cells[2],
                timeText = cells[3],
                start = start,
                end = end,
                room = cells.getOrElse(4) { "" },
                building = cells.getOrElse(5) { "" },
                campus = cells.getOrElse(6) { "" },
                note = cells.getOrElse(7) { "" },
            )
        }.toList()
    }

    /**
     * Start and end from "2026-01-10 08:30~10:30". A single time gives a block of no length rather
     * than a guessed duration; a date without any time is treated as not yet arranged.
     */
    fun times(text: String): Pair<LocalDateTime, LocalDateTime>? {
        val day = date.find(text) ?: return null
        val on = runCatching {
            LocalDate.of(day.groupValues[1].toInt(), day.groupValues[2].toInt(), day.groupValues[3].toInt())
        }.getOrNull() ?: return null
        val clocks = clock.findAll(text.substring(day.range.last + 1)).mapNotNull { m ->
            val hour = m.groupValues[1].toInt()
            val minute = m.groupValues[2].toInt()
            if (hour in 0..23 && minute in 0..59) LocalTime.of(hour, minute) else null
        }.toList()
        val from = clocks.firstOrNull() ?: return null
        val to = clocks.getOrNull(1)?.takeIf { it.isAfter(from) } ?: from
        return on.atTime(from) to on.atTime(to)
    }
}

package cn.edu.ustc.scheduler.feature.task

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Wording and time arithmetic of the task dialogs, free of Android so it has JVM tests. */
internal object TaskText {
    private val DUE = DateTimeFormatter.ofPattern("M月d日 HH:mm", Locale.CHINA)
    private val DATE = DateTimeFormatter.ofPattern("M月d日 EEE", Locale.CHINA)
    private val TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.CHINA)

    /** A new deadline starts at tomorrow 18:00, as the old date and time pickers did. */
    val DEFAULT_TIME: LocalTime = LocalTime.of(18, 0)

    val PRIORITIES = listOf("高", "中", "低")
    private val PRIORITY_NOTES = listOf("优先处理", "按时完成", "从容安排")

    /** "10月20日 18:00"; a task without a deadline has none to show. */
    fun due(dueAt: Long, zone: ZoneId = ZoneId.systemDefault()): String = local(dueAt, zone).format(DUE)

    /** "10月20日 周二", the date field of the form. */
    fun date(dueAt: Long, zone: ZoneId = ZoneId.systemDefault()): String = local(dueAt, zone).format(DATE)

    /** "18:00", the time field of the form. */
    fun time(dueAt: Long, zone: ZoneId = ZoneId.systemDefault()): String = local(dueAt, zone).format(TIME)

    /** What priority [priority] (1 high … 3 low) asks for, under the 高 / 中 / 低 buttons. */
    fun priorityNote(priority: Int): String = PRIORITY_NOTES[priority.coerceIn(1, 3) - 1]

    /** The date the date picker opens on: the deadline's own, or tomorrow. */
    fun pickerStart(dueAt: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): LocalDate =
        if (dueAt > 0) local(dueAt, zone).toLocalDate() else local(now, zone).toLocalDate().plusDays(1)

    /** The time the time picker opens on: the deadline's own, or [DEFAULT_TIME]. */
    fun timeStart(dueAt: Long, zone: ZoneId = ZoneId.systemDefault()): LocalTime =
        if (dueAt > 0) local(dueAt, zone).toLocalTime() else DEFAULT_TIME

    /** The Material date picker counts days as UTC midnights. */
    fun pickerMillis(date: LocalDate): Long = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    fun pickerDate(millis: Long): LocalDate = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()

    /** The deadline for [date] at [time] on this phone's clock, to the minute. */
    fun millis(date: LocalDate, time: LocalTime, zone: ZoneId = ZoneId.systemDefault()): Long =
        LocalDateTime.of(date, time.withSecond(0).withNano(0)).atZone(zone).toInstant().toEpochMilli()

    private fun local(millis: Long, zone: ZoneId) = Instant.ofEpochMilli(millis).atZone(zone).toLocalDateTime()
}

internal enum class PlanLineKind { Heading, Item, Note }

internal data class PlanLine(val kind: PlanLineKind, val text: String)

/**
 * Splits the morning plan or evening review (DailyPlanner.summary, plus the evening's wellbeing
 * lines) into lines to set in type: numbered tasks, the heading above each run of them, and
 * everything else as notes. Blank lines only separate paragraphs and are dropped.
 */
internal object PlanText {
    private val ITEM = Regex("^\\d+\\. ")

    fun lines(summary: String): List<PlanLine> {
        val lines = summary.lines().map { it.trim() }.filter { it.isNotEmpty() }
        return lines.mapIndexed { index, line ->
            when {
                ITEM.containsMatchIn(line) -> PlanLine(PlanLineKind.Item, line)
                lines.getOrNull(index + 1)?.let { ITEM.containsMatchIn(it) } == true -> PlanLine(PlanLineKind.Heading, line)
                else -> PlanLine(PlanLineKind.Note, line)
            }
        }
    }
}

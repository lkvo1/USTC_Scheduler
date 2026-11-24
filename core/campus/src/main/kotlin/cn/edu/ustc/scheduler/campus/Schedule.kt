package cn.edu.ustc.scheduler.campus

import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime

/** How pressing a single block is; the UI maps these to calm, accent, warning and urgent colors. */
enum class Urgency(val label: String) {
    CALM("已结束"),
    NORMAL("常规"),
    WARNING("24 小时内"),
    URGENT("紧急"),
}

/** How full a whole day is, shown as the colored bar under each date in the month view. */
enum class DayLoad(val label: String) {
    FREE("空闲"),
    LIGHT("轻松"),
    BUSY("较忙"),
    INTENSE("紧张"),
}

/**
 * Events of 12 hours or more (multi-day second-classroom windows, all-day items) are spans, not
 * blocks of busy time: they are listed above the timeline and do not count toward a day's load.
 */
fun CampusEvent.isSpan(): Boolean = Duration.between(start, end).toHours() >= 12

object Intensity {
    /**
     * Deadlines: overdue or due within 2 hours is urgent, within 24 hours a warning (same thresholds
     * as docs/modules/ui-design.md). Exams within 3 days are urgent. Anything already over is calm.
     */
    fun of(event: CampusEvent, now: LocalDateTime): Urgency = when (event.kind) {
        EventKind.DEADLINE -> when {
            event.done -> Urgency.CALM
            Duration.between(now, event.end).toMinutes() <= 120 -> Urgency.URGENT
            Duration.between(now, event.end).toHours() < 24 -> Urgency.WARNING
            else -> Urgency.NORMAL
        }
        EventKind.EXAM -> when {
            event.end.isBefore(now) -> Urgency.CALM
            Duration.between(now, event.start).toDays() < 3 -> Urgency.URGENT
            else -> Urgency.WARNING
        }
        EventKind.ANNOUNCEMENT -> Urgency.CALM
        EventKind.COURSE, EventKind.SECOND_CLASS -> if (event.end.isBefore(now)) Urgency.CALM else Urgency.NORMAL
    }

    /**
     * A day is intense with an exam, 6+ hours of scheduled time, an urgent open deadline or three
     * open deadlines; busy with 3+ hours or any open deadline; light when anything is on it.
     */
    fun load(events: List<CampusEvent>, now: LocalDateTime): DayLoad {
        if (events.isEmpty()) return DayLoad.FREE
        val open = events.filter { it.kind == EventKind.DEADLINE && !it.done }
        val busy = busyMinutes(events.filter { it.kind != EventKind.DEADLINE && !it.isSpan() })
        return when {
            events.any { it.kind == EventKind.EXAM } || busy >= 360 || open.size >= 3 ||
                open.any { of(it, now) == Urgency.URGENT } -> DayLoad.INTENSE
            busy >= 180 || open.isNotEmpty() -> DayLoad.BUSY
            else -> DayLoad.LIGHT
        }
    }

    /** Scheduled minutes with overlaps counted once. */
    fun busyMinutes(events: List<CampusEvent>): Long {
        var total = 0L
        var cursor: LocalDateTime? = null
        for (event in events.sortedBy { it.start }) {
            val start = if (cursor != null && cursor.isAfter(event.start)) cursor else event.start
            if (event.end.isAfter(start)) total += Duration.between(start, event.end).toMinutes()
            if (cursor == null || event.end.isAfter(cursor)) cursor = event.end
        }
        return total
    }
}

/** Consecutive portions of the selected day, measured in actual clock minutes. */
sealed interface DaySegment {
    val startMinute: Int
    val endMinute: Int

    data class Free(override val startMinute: Int, override val endMinute: Int) : DaySegment

    /** Events that start together share a clock label. Their own end times stay on their cards. */
    data class Scheduled(
        override val startMinute: Int,
        override val endMinute: Int,
        val events: List<CampusEvent>,
    ) : DaySegment
}

object DayLayout {
    /** Split at each start and at the end of the last overlapping event. Points occupy no clock time. */
    fun timeline(events: List<CampusEvent>, date: LocalDate): List<DaySegment> {
        val midnight = date.atStartOfDay()
        fun minute(time: LocalDateTime) = Duration.between(midnight, time).toMinutes().coerceIn(0, 1440).toInt()

        val groups = events.filter { occursOn(it, date) && !it.isSpan() }
            .sortedWith(compareBy({ minute(it.start) }, { it.end }, { it.id }))
            .groupBy { minute(it.start) }.entries.toList()
        if (groups.isEmpty()) return emptyList()

        return buildList {
            var cursor = 0
            var busyUntil = 0
            groups.forEachIndexed { index, (start, simultaneous) ->
                if (cursor < start) add(DaySegment.Free(cursor, start))
                busyUntil = maxOf(busyUntil, simultaneous.maxOf { minute(it.end) })
                val nextStart = groups.getOrNull(index + 1)?.key ?: 1440
                cursor = busyUntil.coerceIn(start, nextStart)
                add(DaySegment.Scheduled(start, cursor, simultaneous))
            }
            if (cursor < 1440) add(DaySegment.Free(cursor, 1440))
        }
    }

    /** True when [event] covers part of [date]; one ending exactly at midnight belongs to the day before. */
    fun occursOn(event: CampusEvent, date: LocalDate): Boolean {
        val dayStart = date.atStartOfDay()
        val next = dayStart.plusDays(1)
        if (!event.start.isBefore(next)) return false
        return event.end.isAfter(dayStart) || (!event.start.isBefore(dayStart) && event.end == event.start)
    }
}

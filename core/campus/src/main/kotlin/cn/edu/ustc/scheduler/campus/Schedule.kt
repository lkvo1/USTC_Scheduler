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

/** A block positioned on a 24-hour day: minutes from midnight and its column among overlaps. */
data class PlacedEvent(
    val event: CampusEvent,
    val startMinute: Int,
    val endMinute: Int,
    val column: Int,
    val columns: Int,
)

object DayLayout {
    /** Shortest block drawn, so a deadline or a 5-minute item stays readable and tappable. */
    const val MIN_MINUTES = 30

    /**
     * Clips events to [date] and assigns side-by-side columns to overlapping blocks; spans
     * ([isSpan]) are left out for the caller to list separately. Overlap is
     * judged on the drawn extent (at least [MIN_MINUTES]) so short blocks never cover each other.
     */
    fun place(events: List<CampusEvent>, date: LocalDate): List<PlacedEvent> {
        val items = events.filter { occursOn(it, date) && !it.isSpan() }.map { event ->
            val dayStart = date.atStartOfDay()
            val start = Duration.between(dayStart, event.start).toMinutes().coerceIn(0, 1440).toInt()
            val end = Duration.between(dayStart, event.end).toMinutes().coerceIn(0, 1440).toInt()
            // A deadline is a point in time; draw it as a block that ends at the due time.
            val (drawnStart, drawnEnd) = if (event.kind == EventKind.DEADLINE && start == end) {
                val s = (end - MIN_MINUTES).coerceAtLeast(0)
                s to maxOf(end, s + MIN_MINUTES)
            } else {
                val e = maxOf(end, start + MIN_MINUTES).coerceAtMost(1440)
                minOf(start, e - MIN_MINUTES).coerceAtLeast(0) to e
            }
            Triple(event, drawnStart, drawnEnd)
        }.sortedWith(compareBy({ it.second }, { -it.third }))

        val placed = ArrayList<PlacedEvent>()
        val cluster = ArrayList<Pair<Triple<CampusEvent, Int, Int>, Int>>()
        val columnEnds = ArrayList<Int>()
        var clusterEnd = -1

        fun flush() {
            val count = columnEnds.size
            cluster.forEach { (item, column) -> placed += PlacedEvent(item.first, item.second, item.third, column, count) }
            cluster.clear()
            columnEnds.clear()
        }

        for (item in items) {
            // A block that starts after everything so far has ended begins a new overlap group.
            if (cluster.isNotEmpty() && item.second >= clusterEnd) flush()
            if (cluster.isEmpty()) clusterEnd = item.third
            var column = columnEnds.indexOfFirst { it <= item.second }
            if (column < 0) {
                column = columnEnds.size
                columnEnds += item.third
            } else {
                columnEnds[column] = item.third
            }
            cluster += item to column
            clusterEnd = maxOf(clusterEnd, item.third)
        }
        flush()
        return placed
    }

    /** True when [event] covers part of [date]; one ending exactly at midnight belongs to the day before. */
    fun occursOn(event: CampusEvent, date: LocalDate): Boolean {
        val dayStart = date.atStartOfDay()
        val next = dayStart.plusDays(1)
        if (!event.start.isBefore(next)) return false
        return event.end.isAfter(dayStart) || (!event.start.isBefore(dayStart) && event.end == event.start)
    }
}

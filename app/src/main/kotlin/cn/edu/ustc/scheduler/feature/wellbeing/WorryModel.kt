package cn.edu.ustc.scheduler.feature.wellbeing

import cn.edu.ustc.scheduler.Task
import cn.edu.ustc.scheduler.campus.CAMPUS_ZONE
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import java.util.UUID

/** OPEN: written down; ACTED: turned into a task; PARKED: nothing to do yet, look again next week; DROPPED: no longer a worry. */
enum class WorryState { OPEN, ACTED, PARKED, DROPPED }

/** One entry on the worry list. [text] is stored encrypted and never copied into a task. */
data class Worry(
    val id: String = UUID.randomUUID().toString(),
    val createdAt: Long,
    val text: String,
    val state: WorryState = WorryState.OPEN,
    val taskId: String? = null,
    val resolvedAt: Long = 0,
)

/** One choice of review time, e.g. 周日 20:00. */
data class ReviewTime(val day: DayOfWeek, val hour: Int) {
    val label: String get() = DAY.format(day) + String.format(Locale.CHINA, " %02d:00", hour)

    private companion object {
        val DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE", Locale.CHINA)
    }
}

/**
 * 担心清单: write a worry down when it comes, look at all of them once a week. Pure JVM so the
 * review time and the counts are unit tested.
 */
object WorryModel {
    const val SOURCE = "担心清单"
    const val TEXT_LIMIT = 200
    const val REVIEW_MINUTES = 15

    /** Evening times only, all before the 22:00 quiet hours. */
    val reviewTimes = listOf(
        ReviewTime(DayOfWeek.SUNDAY, 20), ReviewTime(DayOfWeek.SUNDAY, 21), ReviewTime(DayOfWeek.SATURDAY, 20),
        ReviewTime(DayOfWeek.FRIDAY, 20), ReviewTime(DayOfWeek.WEDNESDAY, 20),
    )
    val defaultReview = reviewTimes.first()

    fun reviewTime(day: Int, hour: Int): ReviewTime =
        reviewTimes.firstOrNull { it.day.value == day && it.hour == hour } ?: defaultReview

    /** Still on the list: open ones first, oldest first. */
    fun pending(worries: List<Worry>): List<Worry> = worries
        .filter { it.state == WorryState.OPEN || it.state == WorryState.PARKED }
        .sortedWith(compareBy<Worry>({ it.state != WorryState.OPEN }, { it.createdAt }))

    fun dropped(worries: List<Worry>): Int = worries.count { it.state == WorryState.DROPPED }

    fun acted(worries: List<Worry>): Int = worries.count { it.state == WorryState.ACTED }

    /** The next review strictly after [now]. */
    fun nextReview(now: LocalDateTime, time: ReviewTime): LocalDateTime {
        val sameDay = now.toLocalDate().with(TemporalAdjusters.nextOrSame(time.day)).atTime(time.hour, 0)
        return if (sameDay.isAfter(now)) sameDay else sameDay.plusWeeks(1)
    }

    /** "今晚 21:00" while it is at least half an hour away, "明天 21:00", and the next review. */
    fun actionChoices(now: LocalDateTime, review: ReviewTime, zone: ZoneId = CAMPUS_ZONE): List<RescheduleChoice> {
        fun millis(t: LocalDateTime) = t.atZone(zone).toInstant().toEpochMilli()
        val result = ArrayList<RescheduleChoice>()
        val tonight = now.toLocalDate().atTime(21, 0)
        if (now.isBefore(tonight.minusMinutes(30))) result += RescheduleChoice("今晚 21:00", millis(tonight))
        val tomorrow = tonight.plusDays(1)
        result += RescheduleChoice("明天 21:00", millis(tomorrow))
        val next = nextReview(now, review)
        if (next.toLocalDate() != tonight.toLocalDate() && next.toLocalDate() != tomorrow.toLocalDate()) {
            result += RescheduleChoice("担心时间 " + review.label, millis(next))
        }
        return result
    }

    /** The action as a task. Only the action is copied; the worry itself stays in wellbeing.db. */
    fun task(action: String, dueAt: Long, now: Long): Task = Task().apply {
        title = action.trim().take(60)
        source = SOURCE
        this.dueAt = dueAt
        createdAt = now
        notes = "来自担心清单"
    }
}

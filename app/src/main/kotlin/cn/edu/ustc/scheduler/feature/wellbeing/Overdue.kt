package cn.edu.ustc.scheduler.feature.wellbeing

import cn.edu.ustc.scheduler.campus.CAMPUS_ZONE
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One "改到…" choice for a task past its deadline. */
data class RescheduleChoice(val label: String, val dueAt: Long)

/**
 * Wording and quick actions for tasks past their deadline, used when the gentle wording is on
 * (the default). Says when it was due instead of how late it is.
 */
object Overdue {
    const val GROUP_TITLE = "过了截止"
    private val TIME = DateTimeFormatter.ofPattern("HH:mm")
    private val DATE_TIME = DateTimeFormatter.ofPattern("M月d日 HH:mm", Locale.CHINA)
    private const val TONIGHT_HOUR = 22

    /** "1 项过了截止", for the home headline. */
    fun count(n: Int): String = "$n 项过了截止"

    /** "昨天 23:59 截止", "10月11日 12:00 截止". */
    fun label(due: LocalDateTime, today: LocalDate): String = when (due.toLocalDate()) {
        today -> "今天 " + due.format(TIME) + " 截止"
        today.minusDays(1) -> "昨天 " + due.format(TIME) + " 截止"
        else -> due.format(DATE_TIME) + " 截止"
    }

    /** Tonight at 22:00 while it is still more than half an hour away, and tomorrow at the original time. */
    fun choices(original: LocalDateTime, now: LocalDateTime): List<RescheduleChoice> {
        val result = ArrayList<RescheduleChoice>()
        val tonight = now.toLocalDate().atTime(TONIGHT_HOUR, 0)
        if (now.isBefore(tonight.minusMinutes(30))) result += RescheduleChoice("今晚 " + tonight.format(TIME), millis(tonight))
        val tomorrow = now.toLocalDate().plusDays(1).atTime(original.toLocalTime())
        result += RescheduleChoice("明天 " + tomorrow.format(TIME), millis(tomorrow))
        return result
    }

    /** For MainActivity's dialog. */
    @JvmStatic
    fun choices(dueAt: Long, now: Long): List<RescheduleChoice> = choices(time(dueAt), time(now))

    @JvmStatic
    fun isOverdue(dueAt: Long, completed: Boolean, now: Long): Boolean = !completed && dueAt in 1L until now

    @JvmStatic
    fun label(dueAt: Long, now: Long): String = label(time(dueAt), time(now).toLocalDate())

    private fun time(millis: Long, zone: ZoneId = CAMPUS_ZONE) = LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), zone)
    private fun millis(t: LocalDateTime, zone: ZoneId = CAMPUS_ZONE) = t.atZone(zone).toInstant().toEpochMilli()
}

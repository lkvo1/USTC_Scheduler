package cn.edu.ustc.scheduler.feature.wellbeing

import cn.edu.ustc.scheduler.Task
import cn.edu.ustc.scheduler.campus.CAMPUS_ZONE
import cn.edu.ustc.scheduler.campus.CampusEvent
import cn.edu.ustc.scheduler.campus.EventKind
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/**
 * One of the three five-year paths (the Odyssey Plan from Designing Your Life). The four gauges
 * are 0..10. Title and questions are stored encrypted.
 */
data class PathPlan(
    val slot: Int,
    val title: String = "",
    val questions: List<String> = List(PathModel.QUESTIONS) { "" },
    val resources: Int = 5,
    val liking: Int = 5,
    val confidence: Int = 5,
    val fit: Int = 5,
    val updatedAt: Long = 0,
) {
    val empty: Boolean get() = title.isBlank() && questions.all { it.isBlank() }
}

/** A small experiment already saved as a task, shown under its path. */
data class Experiment(val taskId: String, val title: String, val dueAt: Long, val done: Boolean)

/** 去向规划: three paths, a small experiment for this month, and key dates the user fills in. */
object PathModel {
    const val SOURCE = "去向规划"
    const val SLOTS = 3
    const val QUESTIONS = 3
    const val TITLE_LIMIT = 30
    const val QUESTION_LIMIT = 60
    const val ACTION_LIMIT = 40
    private const val SEPARATOR = "\u001F"
    private val DATE_TIME = DateTimeFormatter.ofPattern("M月d日 EEE HH:mm", Locale.CHINA)

    /** What each slot asks for, in the Odyssey Plan's order. */
    val prompts = listOf(
        "现在打算走的路",
        "这条路突然走不通时，会走的另一条",
        "不考虑钱和别人怎么看时，想走的路",
    )

    val gauges = listOf("资源够不够", "喜不喜欢", "有没有信心", "和自己看重的东西合不合")

    val experimentIdeas = listOf(
        "找一位走过这条路的学长学姐聊半小时",
        "去一场相关的宣讲会或讲座",
        "试做一个小项目",
        "旁听一节相关的课",
        "查清这条路的申请时间线",
    )

    /** Dates vary every year, so the app only offers names; the user fills in the date. */
    val keyDates = listOf(
        "推免系统报名", "考研网上报名", "考研现场确认", "雅思考试", "托福考试",
        "GRE 考试", "秋招网申截止", "实习申请截止",
    )

    fun blank(slot: Int) = PathPlan(slot)

    /** Saved plans by slot, with blanks for slots never filled. */
    fun allSlots(saved: List<PathPlan>): List<PathPlan> = (1..SLOTS).map { slot -> saved.firstOrNull { it.slot == slot } ?: blank(slot) }

    fun joinQuestions(questions: List<String>): String = questions.map { it.replace(SEPARATOR, " ").trim() }.joinToString(SEPARATOR)

    /** Always [QUESTIONS] entries. */
    fun splitQuestions(stored: String): List<String> {
        val parts = if (stored.isEmpty()) emptyList() else stored.split(SEPARATOR)
        return List(QUESTIONS) { parts.getOrElse(it) { "" } }
    }

    /** "这周末" (Saturday 10:00), "下周末", and the last evening of this month (or next, when that is too close). */
    fun experimentChoices(now: LocalDateTime, zone: ZoneId = CAMPUS_ZONE): List<RescheduleChoice> {
        fun millis(t: LocalDateTime) = t.atZone(zone).toInstant().toEpochMilli()
        var weekend = now.toLocalDate().with(TemporalAdjusters.nextOrSame(DayOfWeek.SATURDAY)).atTime(10, 0)
        if (!weekend.isAfter(now)) weekend = weekend.plusWeeks(1)
        var monthEnd = now.toLocalDate().with(TemporalAdjusters.lastDayOfMonth()).atTime(20, 0)
        if (monthEnd.isBefore(now.plusDays(2))) monthEnd = now.toLocalDate().plusMonths(1).with(TemporalAdjusters.lastDayOfMonth()).atTime(20, 0)
        return listOf(
            RescheduleChoice("这周末", millis(weekend)),
            RescheduleChoice("下周末", millis(weekend.plusWeeks(1))),
            RescheduleChoice("月底前", millis(monthEnd)),
        )
    }

    /** Second-classroom activities in the next [days] days, soonest first. */
    fun upcomingActivities(campus: List<CampusEvent>, now: LocalDateTime, days: Long = 30, limit: Int = 10): List<CampusEvent> = campus
        .filter { it.kind == EventKind.SECOND_CLASS && it.start.isAfter(now) && it.start.isBefore(now.plusDays(days)) }
        .sortedBy { it.start }
        .take(limit)

    fun activityLine(event: CampusEvent): String = listOf(event.start.format(DATE_TIME), event.location).filter { it.isNotBlank() }.joinToString(" · ")

    /** Path titles stay in wellbeing.db; the task only says where it came from. */
    fun experimentTask(action: String, dueAt: Long, now: Long): Task = Task().apply {
        title = action.trim().take(ACTION_LIMIT)
        source = SOURCE
        this.dueAt = dueAt
        createdAt = now
        notes = "来自去向规划的小实验"
    }

    fun activityTask(event: CampusEvent, now: Long, zone: ZoneId = CAMPUS_ZONE): Task = Task().apply {
        title = "去参加：" + event.title
        source = SOURCE
        dueAt = event.start.atZone(zone).toInstant().toEpochMilli()
        createdAt = now
        notes = listOfNotNull("来自去向规划的小实验，第二课堂活动", event.location.takeIf { it.isNotBlank() }?.let { "地点：$it" }).joinToString("；")
    }

    fun keyDateTask(name: String, dueAt: Long, now: Long): Task = Task().apply {
        title = name.trim()
        source = SOURCE
        this.dueAt = dueAt
        createdAt = now
        notes = "关键日期。每年的日期不同，以学校或考试机构的通知为准"
    }
}

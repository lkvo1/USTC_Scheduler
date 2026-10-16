package cn.edu.ustc.scheduler.feature.wellbeing

import cn.edu.ustc.scheduler.Task
import cn.edu.ustc.scheduler.campus.CAMPUS_ZONE
import cn.edu.ustc.scheduler.campus.CampusEvent
import cn.edu.ustc.scheduler.campus.EventKind
import cn.edu.ustc.scheduler.campus.isSpan
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A suggested start time for a first step. */
data class StepSlot(val start: LocalDateTime, val label: String)

/**
 * 先做一小步: turn "要做" into one small action at a set time and place (an implementation
 * intention). The step is saved as an ordinary task due at its start, so the usual reminder
 * comes 15 minutes before.
 */
object FirstStep {
    const val SOURCE = "先做一小步"
    const val MINUTES = 25
    const val MAX_ACTION = 40

    val templates = listOf("打开文档，写下标题", "把题目抄下来", "列三个要点", "找一篇参考资料", "整理要交的材料")
    val places = listOf("图书馆", "宿舍", "自习室", "实验室")

    private val DAY_START: LocalTime = LocalTime.of(8, 0)
    private val DAY_END: LocalTime = LocalTime.of(22, 0)
    private const val LOOKAHEAD_DAYS = 3L
    /** Suggestions are at least this far apart, so they offer different parts of the day. */
    private const val SPACING_HOURS = 3L
    private val TIME = DateTimeFormatter.ofPattern("HH:mm")
    private val WEEKDAY_TIME = DateTimeFormatter.ofPattern("EEE HH:mm", Locale.CHINA)

    /** Up to [count] free half-hour starts in the next three days, skipping classes, exams and activities. */
    fun slots(now: LocalDateTime, campus: List<CampusEvent>, count: Int = 3): List<StepSlot> {
        val busy = campus.filter { it.kind != EventKind.DEADLINE && !it.isSpan() }
        var t = roundUp(now.plusMinutes(10))
        val until = now.toLocalDate().plusDays(LOOKAHEAD_DAYS).atTime(DAY_END)
        val result = ArrayList<StepSlot>()
        while (t.isBefore(until) && result.size < count) {
            val end = t.plusMinutes(MINUTES.toLong())
            val inDay = !t.toLocalTime().isBefore(DAY_START) && !end.toLocalTime().isAfter(DAY_END) && end.toLocalDate() == t.toLocalDate()
            val free = busy.none { it.start.isBefore(end) && it.end.isAfter(t) }
            val spaced = result.lastOrNull()?.let { Duration.between(it.start, t).toHours() >= SPACING_HOURS } ?: true
            if (inDay && free && spaced) result += StepSlot(t, label(t, now.toLocalDate()))
            t = t.plusMinutes(30)
        }
        return result
    }

    fun label(t: LocalDateTime, today: LocalDate): String = when (t.toLocalDate()) {
        today -> "今天 " + t.format(TIME)
        today.plusDays(1) -> "明天 " + t.format(TIME)
        else -> t.format(WEEKDAY_TIME)
    }

    /** The step as a task; [place] may be blank. The parent's title goes in the notes. */
    fun task(parentTitle: String, action: String, start: LocalDateTime, place: String, now: Long, zone: ZoneId = CAMPUS_ZONE): Task = Task().apply {
        title = "先做一小步：" + action.trim().take(MAX_ACTION)
        source = SOURCE
        dueAt = start.atZone(zone).toInstant().toEpochMilli()
        createdAt = now
        priority = 2
        notes = listOfNotNull(
            "原任务：" + parentTitle.trim(),
            place.trim().takeIf { it.isNotEmpty() }?.let { "地点：$it" },
            "做 $MINUTES 分钟就好，做完可以停下",
        ).joinToString("；")
    }

    private fun roundUp(t: LocalDateTime): LocalDateTime {
        val base = t.withSecond(0).withNano(0)
        val minute = base.minute
        return when {
            minute == 0 || minute == 30 -> base
            minute < 30 -> base.withMinute(30)
            else -> base.withMinute(0).plusHours(1)
        }
    }
}

/** One step the model suggested, with its rough length when the model gave one. */
data class AiStep(val text: String, val minutes: Int?)

/** Prompts and answer parsing for the two AI helpers; the network call is in [WellbeingAi]. */
object AiText {
    const val LABEL = "AI 生成，可以修改"
    const val MAX_STEPS = 5

    const val BREAKDOWN_SYSTEM = "你帮大学生把一项让人发怵的任务拆成很小的步骤。只输出步骤，每行一个，不要别的文字。"
    const val SORT_OUT_SYSTEM = "你帮大学生整理一件让他担心的事。语气平实，不说教，不下诊断，不用感叹号，不说“应该”。"

    fun breakdownPrompt(title: String, text: String): String = buildString {
        append("任务：").append(title.trim().take(100)).append('\n')
        if (text.isNotBlank() && text.trim() != title.trim()) append("原文：").append(text.trim().take(800)).append('\n')
        append("拆成 3 到 5 步，第一步要小到 5 分钟内就能开始。每行写一步，末尾用括号写大约几分钟，例如：打开文档写下标题（5 分钟）")
    }

    fun sortOutPrompt(worry: String): String = buildString {
        append("担心的事：").append(worry.trim().take(500)).append('\n')
        append("只回答两件事，各用一两句话：\n")
        append("1. 这里面有哪部分是现在能做点什么的。\n")
        append("2. 下一步可以是什么，具体到今天或这周能做的一个动作。")
    }

    private val NUMBERING = Regex("^\\s*(?:[-*•·]|\\d+\\s*[.、)）:：]|[（(]\\d+[)）]|第\\s*\\d+\\s*步[:：]?)\\s*")
    private val MINUTES = Regex("[（(]\\s*(?:约|大约)?\\s*(\\d{1,3})\\s*(?:分钟|min|mins|minutes)\\s*[)）]\\s*$", RegexOption.IGNORE_CASE)

    /** Reads one step per line, tolerating numbering, bullets and code fences; at most [MAX_STEPS]. */
    fun parseSteps(content: String): List<AiStep> = content.lines()
        .map { it.trim() }
        .filter { it.isNotEmpty() && !it.startsWith("```") }
        .map { line ->
            val body = line.replace(NUMBERING, "").trim()
            val match = MINUTES.find(body)
            val minutes = match?.groupValues?.get(1)?.toIntOrNull()
            val text = (if (match != null) body.substring(0, match.range.first) else body).trim().trimEnd('。', '；', ';', ',', '，')
            AiStep(text, minutes)
        }
        .filter { it.text.isNotEmpty() }
        .take(MAX_STEPS)

    /** The sort-out answer as shown: trimmed, without fences, at most 600 characters. */
    fun cleanAnswer(content: String): String = content.lines().filterNot { it.trim().startsWith("```") }.joinToString("\n").trim().take(600)
}

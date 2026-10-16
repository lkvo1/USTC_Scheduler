package cn.edu.ustc.scheduler.feature.wellbeing

import cn.edu.ustc.scheduler.Task
import cn.edu.ustc.scheduler.campus.CAMPUS_ZONE
import cn.edu.ustc.scheduler.campus.CampusEvent
import cn.edu.ustc.scheduler.campus.EventKind
import cn.edu.ustc.scheduler.feature.campus.ExamTasks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime

class WellbeingPlanningTest {
    // Monday of the week under test; "now" is Tuesday morning.
    private val monday = LocalDate.of(2026, 10, 12)
    private val now = monday.plusDays(1).atTime(10, 0)
    private fun millis(t: LocalDateTime) = t.atZone(CAMPUS_ZONE).toInstant().toEpochMilli()

    private fun task(title: String, due: LocalDateTime, source: String = "BB · 大学物理", done: Boolean = false) = Task().apply {
        this.title = title
        this.source = source
        dueAt = millis(due)
        completed = done
    }

    /** Two classes every weekday, 08:00 and 14:00, for the week starting [start]. */
    private fun classes(start: LocalDate): List<CampusEvent> = (0L until 5L).flatMap { d ->
        val day = start.plusDays(d)
        listOf(
            CampusEvent("c-$day-1", EventKind.COURSE, "线性代数", day.atTime(8, 0), day.atTime(9, 35)),
            CampusEvent("c-$day-2", EventKind.COURSE, "程序设计", day.atTime(14, 0), day.atTime(15, 35)),
        )
    }

    private val semester = (0L..4L).flatMap { classes(monday.minusWeeks(it)) }

    @Test fun ordinaryWeekListsWhatItHolds() {
        val week = LoadModel.week(emptyList(), semester, now, dataSince = monday.minusWeeks(6))
        assertEquals(7, week.days.size)
        assertEquals(DayOfWeek.MONDAY, week.days.first().date.dayOfWeek)
        assertEquals(10, week.total)
        assertEquals(10.0, week.usual!!, 0.001)
        assertFalse(week.busy)
        assertEquals("本周 10 节课，最满的是周一", week.line)
        assertNull(week.suggestion)
    }

    @Test fun busyWeekNamesTheFullestDayAndAFreeEveningBeforeIt() {
        val thursday = monday.plusDays(3)
        val tasks = listOf(
            task("实验报告", thursday.atTime(23, 59)),
            task("线代作业", thursday.atTime(18, 0)),
            task("小组展示", thursday.atTime(20, 0)),
            task("期中考试", thursday.atTime(10, 0), source = ExamTasks.SOURCE),
        )
        val week = LoadModel.week(tasks, semester, now, dataSince = monday.minusWeeks(6))
        val busiest = week.days[3]
        assertEquals(1, busiest.exams)
        assertEquals(3, busiest.deadlines)
        assertEquals(11, busiest.score)
        assertTrue(week.busy)
        assertEquals("这周比你平时忙，最满的是周四（1 场考试、3 项截止、2 节课）", week.line)
        // Tuesday evening has no class; the earliest deadline that day is the one to start.
        assertEquals("今晚没有课，可以先给“线代作业”开个头", week.suggestion)
    }

    @Test fun withoutFourWeeksOfDataThereIsNoComparison() {
        val tasks = (1..6).map { task("作业 $it", monday.plusDays(2).atTime(18, 0)) }
        val week = LoadModel.week(tasks, semester, now, dataSince = monday.minusWeeks(2))
        assertNull(week.usual)
        assertFalse(week.busy)
        assertTrue(week.line, week.line.startsWith("本周 6 项截止、10 节课"))
        assertNull(LoadModel.week(tasks, semester, now, dataSince = null).usual)
    }

    @Test fun lightWeekAndEmptyWeek() {
        val pastOnly = (1L..4L).flatMap { classes(monday.minusWeeks(it)) }
        assertEquals("这周没有课程和截止", LoadModel.week(emptyList(), pastOnly, now, monday.minusWeeks(6)).line)
        val oneClass = pastOnly + classes(monday).take(2)
        assertEquals("这周比你平时轻松一些", LoadModel.week(emptyList(), oneClass, now, monday.minusWeeks(6)).line)
    }

    @Test fun firstStepsAreNotCountedTwice() {
        val day = monday.plusDays(2)
        val load = LoadModel.day(day, listOf(task("先做一小步：列提纲", day.atTime(20, 0), source = FirstStep.SOURCE), task("报告", day.atTime(23, 0))), emptyList())
        assertEquals(1, load.deadlines)
        assertEquals("1 项截止", load.parts())
    }

    @Test fun medianOfFourWeeks() {
        assertEquals(5.0, LoadModel.median(listOf(9, 1, 4, 6)), 0.001)
        assertEquals(4.0, LoadModel.median(listOf(4)), 0.001)
        assertEquals(0.0, LoadModel.median(emptyList()), 0.001)
    }

    @Test fun firstStepSlotsSkipClassesAndSpreadOverTheDay() {
        val tuesday = monday.plusDays(1)
        val campus = listOf(
            CampusEvent("a", EventKind.COURSE, "大学物理", tuesday.atTime(9, 45), tuesday.atTime(11, 20)),
            CampusEvent("b", EventKind.COURSE, "程序设计", tuesday.atTime(14, 0), tuesday.atTime(15, 35)),
        )
        val slots = FirstStep.slots(tuesday.atTime(10, 20), campus)
        assertEquals(listOf("今天 11:30", "今天 16:00", "今天 19:00"), slots.map { it.label })
        val late = FirstStep.slots(tuesday.atTime(21, 50), emptyList())
        assertEquals("明天 08:00", late.first().label)
    }

    @Test fun firstStepBecomesAnOrdinaryTask() {
        val start = monday.plusDays(1).atTime(20, 0)
        val t = FirstStep.task("实验报告", "  列三个要点 ", start, "图书馆", now = 1L)
        assertEquals("先做一小步：列三个要点", t.title)
        assertEquals(FirstStep.SOURCE, t.source)
        assertEquals(millis(start), t.dueAt)
        assertEquals("原任务：实验报告；地点：图书馆；做 25 分钟就好，做完可以停下", t.notes)
        assertEquals("原任务：实验报告；做 25 分钟就好，做完可以停下", FirstStep.task("实验报告", "列", start, " ", 1L).notes)
    }

    @Test fun aiStepsAreReadFromLooseFormatting() {
        val reply = """
            ```text
            1. 打开文档写下标题（5 分钟）
            2、列出三个要点(10分钟)
            - 找一篇参考资料（约 15 分钟）
            第4步：写第一段
            •

            （5）检查格式（5 min）
            6. 多出来的一步
            ```
        """.trimIndent()
        val steps = AiText.parseSteps(reply)
        assertEquals(listOf("打开文档写下标题", "列出三个要点", "找一篇参考资料", "写第一段", "检查格式"), steps.map { it.text })
        assertEquals(listOf(5, 10, 15, null, 5), steps.map { it.minutes })
        assertEquals("先写一句", AiText.cleanAnswer("```\n先写一句\n```"))
        assertTrue(AiText.breakdownPrompt("实验报告", "周四前交").contains("原文：周四前交"))
        assertFalse(AiText.breakdownPrompt("实验报告", "实验报告").contains("原文"))
    }

    @Test fun worryReviewIsTheNextWeeklySlot() {
        val sunday20 = WorryModel.reviewTime(7, 20)
        assertEquals("周日 20:00", sunday20.label)
        assertEquals(LocalDateTime.of(2026, 10, 18, 20, 0), WorryModel.nextReview(now, sunday20))
        assertEquals(LocalDateTime.of(2026, 10, 18, 20, 0), WorryModel.nextReview(LocalDateTime.of(2026, 10, 18, 19, 0), sunday20))
        assertEquals(LocalDateTime.of(2026, 10, 25, 20, 0), WorryModel.nextReview(LocalDateTime.of(2026, 10, 18, 20, 30), sunday20))
        // Unknown stored values fall back to the default.
        assertEquals(WorryModel.defaultReview, WorryModel.reviewTime(3, 5))
    }

    @Test fun worryListOrderAndCounts() {
        val list = listOf(
            Worry(id = "a", createdAt = 3, text = "保研名额"),
            Worry(id = "b", createdAt = 1, text = "实验做不完", state = WorryState.PARKED),
            Worry(id = "c", createdAt = 2, text = "和室友的事"),
            Worry(id = "d", createdAt = 0, text = "绩点", state = WorryState.DROPPED),
            Worry(id = "e", createdAt = 0, text = "组会", state = WorryState.ACTED),
        )
        assertEquals(listOf("c", "a", "b"), WorryModel.pending(list).map { it.id })
        assertEquals(1, WorryModel.dropped(list))
        assertEquals(1, WorryModel.acted(list))
    }

    @Test fun worryActionsOfferTonightTomorrowAndTheReview() {
        val sunday20 = WorryModel.defaultReview
        assertEquals(listOf("今晚 21:00", "明天 21:00", "担心时间 周日 20:00"), WorryModel.actionChoices(now, sunday20).map { it.label })
        // Saturday 20:45: too late for tonight, and Sunday's review is already "tomorrow".
        assertEquals(listOf("明天 21:00"), WorryModel.actionChoices(LocalDateTime.of(2026, 10, 17, 20, 45), sunday20).map { it.label })
        val t = WorryModel.task(" 给导师发邮件问一下 ", 0, 1L)
        assertEquals("给导师发邮件问一下", t.title)
        assertEquals(WorryModel.SOURCE, t.source)
        assertEquals("来自担心清单", t.notes)
        assertEquals(0L, t.dueAt)
    }
}

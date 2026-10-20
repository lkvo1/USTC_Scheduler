package cn.edu.ustc.scheduler.feature.recurring

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek.FRIDAY
import java.time.DayOfWeek.MONDAY
import java.time.DayOfWeek.SATURDAY
import java.time.DayOfWeek.SUNDAY
import java.time.DayOfWeek.TUESDAY
import java.time.DayOfWeek.WEDNESDAY
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

class RecurrenceTest {
    /** Tuesday of teaching week 7 in a semester starting 2026-09-07 with 18 weeks (ends 2027-01-10). */
    private val today = LocalDate.of(2026, 10, 20)
    private val term = Term(LocalDate.of(2026, 9, 7), 18)

    private fun parse(text: String, t: Term? = term) = RecurrenceParser.parse(text, today, t)

    @Test fun theSemesterHomeworkSentence() {
        val d = parse("这学期每周一上午9点45提交电磁学C作业")!!
        assertEquals("提交电磁学C作业", d.title)
        assertEquals(setOf(MONDAY), d.days)
        assertEquals(LocalTime.of(9, 45), d.time)
        assertEquals(LocalDate.of(2027, 1, 10), d.end)
        assertEquals("本学期结束", d.endNote)
        assertEquals(1, d.everyWeeks)
    }

    @Test fun fillerAroundTheTaskIsDropped() {
        assertEquals("提交电磁学c作业", parse("我这个学期需要每周一上午9点45提交电磁学c作业")!!.title)
        assertEquals("交电磁学C作业", parse("每周一上午9:45前交电磁学C作业，到第16周")!!.title)
        assertEquals("电磁学作业", parse("电磁学作业每周一9:45截止")!!.title)
    }

    @Test fun severalDaysAndExplicitEnd() {
        val d = parse("每周一、三晚上8点跑步，到12月31日")!!
        assertEquals("跑步", d.title)
        assertEquals(setOf(MONDAY, WEDNESDAY), d.days)
        assertEquals(LocalTime.of(20, 0), d.time)
        assertEquals(LocalDate.of(2026, 12, 31), d.end)
        assertNull(d.endNote)
        assertEquals(setOf(MONDAY, WEDNESDAY, FRIDAY), parse("每周一三五 9:45 交作业 到第16周")!!.days)
        assertEquals(setOf(TUESDAY, SUNDAY), parse("每周二和周日下午三点半组会")!!.days)
    }

    @Test fun chineseNumeralsAndHalfHours() {
        assertEquals(LocalTime.of(9, 45), parse("每周一上午九点四十五交作业")!!.time)
        assertEquals(LocalTime.of(15, 30), parse("每周四下午三点半组会")!!.time)
        assertEquals(LocalTime.of(13, 0), parse("每周四中午1点开会")!!.time)
        assertNull(parse("每周五交周报")!!.time)
    }

    @Test fun teachingWeeks() {
        val d = parse("第3到16周每周二 14:00 实验课")!!
        assertEquals(today, d.start) // week 3 is already past
        assertEquals(term.weekEnd(16), d.end)
        assertEquals("第 16 周结束", d.endNote)
        assertEquals("实验课", d.title)
        val later = parse("从第10周起每周二 14:00 实验课")!!
        assertEquals(term.weekStart(10), later.start)
    }

    @Test fun everyOtherWeekAndParity() {
        val odd = parse("单周周三下午2点组会")!!
        assertEquals(2, odd.everyWeeks)
        assertEquals("单周", odd.cycleName)
        assertEquals(term.firstMonday, odd.anchor)
        assertEquals("组会", odd.title)
        assertEquals(term.firstMonday.plusWeeks(1), parse("双周周五 18:00 交实验报告")!!.anchor)

        val biweekly = parse("每两周的周五交周报，接下来8周")!!
        assertEquals(2, biweekly.everyWeeks)
        assertEquals("交周报", biweekly.title)
        assertEquals(today.plusWeeks(8).minusDays(1), biweekly.end)
        // The first Friday from Tuesday 10-20 is 10-23, so the cycle counts from that week.
        assertEquals(LocalDate.of(2026, 10, 19), biweekly.anchor)
    }

    @Test fun dailyWorkdaysAndWeekends() {
        assertEquals(7, parse("每天早上7点背单词")!!.days.size)
        assertEquals(setOf(MONDAY, TUESDAY, WEDNESDAY, java.time.DayOfWeek.THURSDAY, FRIDAY), parse("每个工作日早上8点打卡")!!.days)
        assertEquals(setOf(SATURDAY, SUNDAY), parse("每周末晚上9点复盘")!!.days)
    }

    @Test fun withoutASemesterTheEndIsAsked() {
        val d = parse("每天早上7点背单词", t = null)!!
        assertNull(d.end)
        assertEquals("背单词", d.title)
        assertNotNull(parse("每周一9点交作业，到1月11日", t = null)!!.end)
        assertEquals(LocalDate.of(2027, 1, 11), parse("每周一9点交作业，到1月11日", t = null)!!.end)
    }

    @Test fun oneOffSentencesAreNotRepeats() {
        assertNull(parse("明天下午3点前提交实验报告"))
        assertNull(parse("周一上午9点交作业"))
        assertFalse(RecurrenceParser.looksRecurring("下周一下午3点参加社团筹备会议"))
        assertTrue(RecurrenceParser.looksRecurring("每周一上午9点45交作业"))
    }

    @Test fun ruleOccurrencesAndTheNextOne() {
        val rule = RecurringRule(
            id = "r", title = "交电磁学C作业", days = setOf(MONDAY), time = LocalTime.of(9, 45),
            start = today, end = LocalDate.of(2027, 1, 10),
        )
        val now = today.atTime(12, 0)
        assertEquals(listOf(LocalDateTime.of(2026, 10, 26, 9, 45)), rule.occurrences(now, now.plusDays(7)))
        assertEquals(LocalDateTime.of(2026, 10, 26, 9, 45), rule.next(now))
        assertEquals(11, rule.remaining(now)) // 10-26 … 01-04
        assertNull(rule.next(LocalDateTime.of(2027, 1, 11, 0, 0)))
        assertEquals("每周一 09:45 · 到 1月10日", rule.summary())
    }

    @Test fun everyOtherWeekSkipsTheOffWeeks() {
        val rule = RecurringRule(
            id = "r", title = "组会", days = setOf(WEDNESDAY), time = LocalTime.of(14, 0),
            start = today, end = term.last, everyWeeks = 2, anchor = term.firstMonday, cycleName = "单周",
        )
        val dates = rule.occurrences(today.atStartOfDay(), today.plusWeeks(5).atStartOfDay()).map { it.toLocalDate() }
        // Weeks 7, 9 and 11 are odd teaching weeks; weeks 8 and 10 are not.
        assertEquals(listOf(LocalDate.of(2026, 10, 21), LocalDate.of(2026, 11, 4), LocalDate.of(2026, 11, 18)), dates)
        assertEquals("单周周三 14:00", rule.pattern())
    }

    @Test fun rulesSurviveStorage() {
        val rule = RecurringRule(
            id = "r1", title = "交作业", days = setOf(MONDAY, FRIDAY), time = LocalTime.of(9, 45),
            start = today, end = term.last, everyWeeks = 2, anchor = term.firstMonday, cycleName = "双周",
            notes = "带上实验数据", text = "双周周一五交作业", createdAt = 42,
        )
        assertEquals(listOf(rule), RecurringRule.fromJson(RecurringRule.toJson(listOf(rule))))
        assertEquals(emptyList<RecurringRule>(), RecurringRule.fromJson("not json"))
    }

    @Test fun numbers() {
        assertEquals(9, RecurrenceParser.number("九"))
        assertEquals(11, RecurrenceParser.number("十一"))
        assertEquals(45, RecurrenceParser.number("四十五"))
        assertEquals(20, RecurrenceParser.number("二十"))
        assertEquals(2, RecurrenceParser.number("两"))
        assertEquals(16, RecurrenceParser.number("16"))
    }
}

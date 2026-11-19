package cn.edu.ustc.scheduler.feature.home

import cn.edu.ustc.scheduler.Task
import cn.edu.ustc.scheduler.campus.CAMPUS_ZONE
import cn.edu.ustc.scheduler.campus.CampusEvent
import cn.edu.ustc.scheduler.campus.EventKind
import cn.edu.ustc.scheduler.campus.SemesterInfo
import cn.edu.ustc.scheduler.feature.campus.ExamTasks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class HomeModelTest {
    // Tuesday of teaching week 8; times follow USTC class periods (period 1 starts 07:50).
    private val day = LocalDate.of(2026, 10, 13)
    private fun at(h: Int, m: Int): LocalDateTime = day.atTime(h, m)
    private fun millis(t: LocalDateTime) = t.atZone(CAMPUS_ZONE).toInstant().toEpochMilli()

    private fun task(
        title: String,
        due: LocalDateTime?,
        done: Boolean = false,
        notes: String = "",
        text: String = "",
    ) = Task().apply {
        this.title = title
        source = "QQ · 课程群"
        dueAt = due?.let { millis(it) } ?: 0L
        completed = done
        this.notes = notes
        originalText = text
    }

    private val courses = listOf(
        CampusEvent("c1", EventKind.COURSE, "线性代数", at(7, 50), at(9, 25), "三教 3A101"),
        CampusEvent("c2", EventKind.COURSE, "大学物理", at(9, 45), at(11, 20), "五教 5104"),
        CampusEvent("c3", EventKind.COURSE, "程序设计", at(14, 0), at(15, 35), "三教 3C201"),
    )

    private fun build(tasks: List<Task>, campus: List<CampusEvent>, now: LocalDateTime, semester: SemesterInfo? = null) =
        HomeModel.build(tasks, campus, semester, loggedIn = true, now = now)

    @Test fun headlineCountsTodayAndEarlierOverdue() {
        val tasks = listOf(
            task("预习报告", at(18, 0)),
            task("线代作业", at(23, 59)),
            task("上周的作业", day.minusDays(2).atTime(12, 0)),
            task("下周的报告", day.plusDays(6).atTime(9, 0)),
        )
        val state = build(tasks, courses, at(10, 20))
        assertEquals("3 节课，2 项截止，1 项已逾期", state.headline)
        assertEquals(3, state.courseCount)
        assertEquals(2, state.dueCount)
    }

    @Test fun gentleWordingCountsPastDeadlinesWithoutBlame() {
        val tasks = listOf(task("预习报告", at(18, 0)), task("上周的作业", day.minusDays(2).atTime(12, 0)))
        val state = HomeModel.build(tasks, courses, null, loggedIn = true, now = at(10, 20), gentleOverdue = true)
        assertEquals("3 节课，1 项截止，1 项过了截止", state.headline)
        assertTrue(state.gentleOverdue)
        assertFalse(build(tasks, courses, at(10, 20)).gentleOverdue)
    }

    @Test fun emptyDaySaysSoAndOffersTheExample() {
        val state = HomeModel.build(emptyList(), emptyList(), null, loggedIn = false, now = at(9, 0))
        assertEquals("今天没有课程和截止", state.headline)
        assertNull(state.next)
        assertTrue(state.noTasks)
        assertTrue(state.timeline.isEmpty())
        assertEquals("明天没有课程和截止", state.tomorrowLine)
    }

    @Test fun timelineMarksPastOngoingAndUpcomingAndPlacesNowLine() {
        val state = build(listOf(task("预习报告", at(18, 0))), courses, at(10, 20))
        assertEquals(listOf("线性代数", "大学物理", "程序设计", "预习报告"), state.timeline.map { it.title })
        assertEquals(
            listOf(EntryStatus.PAST, EntryStatus.ONGOING, EntryStatus.UPCOMING, EntryStatus.UPCOMING),
            state.timeline.map { it.status },
        )
        // The ongoing class started before now, so the line sits between it and the next class.
        assertEquals(2, state.nowIndex)
        assertEquals("进行中：大学物理，11:20 结束", state.next)
        assertEquals(EntryKind.DEADLINE, state.timeline.last().kind)
        assertEquals(at(18, 0), state.timeline.last().start)
    }

    @Test fun nextNamesTheComingClassWithItsRoom() {
        val state = build(emptyList(), courses, at(12, 0))
        assertEquals("接下来 14:00 程序设计 · 三教 3C201", state.next)
    }

    @Test fun lateEveningShowsEverythingOverAndOverdueDeadline() {
        val state = build(listOf(task("线代作业", at(23, 59))), courses, at(23, 59).plusSeconds(30))
        assertEquals(EntryStatus.OVERDUE, state.timeline.last().status)
        assertEquals("今天的安排都结束了", state.next)
        assertEquals(state.timeline.size, state.nowIndex)
    }

    @Test fun undatedTasksAwaitConfirmationAndStayOutOfTodos() {
        val tasks = listOf(
            task("习题课改时间", null, notes = "原文里有多个日期；请确认", text = "下周三习题课\n改到晚上 7 点"),
            task("开题报告", day.plusDays(3).atTime(23, 59)),
            task("已交的报告", day.plusDays(2).atTime(12, 0), done = true),
        )
        val state = build(tasks, emptyList(), at(10, 0))
        assertEquals(1, state.confirmCount)
        val confirm = state.confirms.single()
        assertEquals("原文里有多个日期", confirm.note)
        assertEquals("下周三习题课 改到晚上 7 点", confirm.text)
        assertEquals(listOf("开题报告"), state.todos.map { it.title })
        assertEquals(1, state.todoTotal)
        assertFalse(state.todos.single().overdue)
    }

    @Test fun guessedTimeIsFlaggedOnTheTimeline() {
        val tasks = listOf(task("线代作业", at(23, 59), notes = "原文未给具体时刻，暂按当日23:59提醒，可修改"))
        val entry = build(tasks, emptyList(), at(10, 0)).timeline.single()
        assertTrue(entry.tentativeTime)
    }

    @Test fun completedDeadlineIsShownDoneButNotCounted() {
        val state = build(listOf(task("预习报告", at(18, 0), done = true)), emptyList(), at(10, 0))
        assertEquals(EntryStatus.DONE, state.timeline.single().status)
        assertEquals(0, state.dueCount)
        assertEquals("今天没有课程和截止", state.headline)
    }

    @Test fun dateLineCarriesTheTeachingWeek() {
        val semester = SemesterInfo(1L, "2026 秋", LocalDate.of(2026, 8, 24), 18)
        assertEquals("10月13日 周二 · 第8周", build(emptyList(), emptyList(), at(9, 0), semester).dateLine)
        assertEquals("10月13日 周二", build(emptyList(), emptyList(), at(9, 0)).dateLine)
    }

    @Test fun tomorrowFoldsByDayAndExpandsInTheEvening() {
        val tomorrow = day.plusDays(1)
        val campus = listOf(CampusEvent("t1", EventKind.COURSE, "数学分析", tomorrow.atTime(9, 45), tomorrow.atTime(11, 20), "二教 2201"))
        val tasks = listOf(task("英语作文", tomorrow.atTime(12, 0)))
        val morning = build(tasks, campus, at(9, 0))
        assertEquals("明天：1 节课 · 1 项截止", morning.tomorrowLine)
        assertFalse(morning.tomorrowExpanded)
        val evening = build(tasks, campus, at(19, 0))
        assertTrue(evening.tomorrowExpanded)
        assertEquals(listOf("数学分析", "英语作文"), evening.tomorrow.map { it.title })
    }

    @Test fun multiDayActivitiesAreListedApartAndNotCounted() {
        val span = CampusEvent("y1", EventKind.SECOND_CLASS, "志愿活动报名", day.minusDays(1).atTime(9, 0), day.plusDays(2).atTime(18, 0))
        val state = build(emptyList(), listOf(span), at(10, 0))
        assertEquals(listOf("志愿活动报名"), state.spans.map { it.title })
        assertTrue(state.timeline.isEmpty())
        assertEquals("今天没有课程和截止", state.headline)
    }

    @Test fun examIsListedOnceAndAPastOneIsNotOverdue() {
        val exam = CampusEvent("exam:MATH1001.02:数学分析:期中考试", EventKind.EXAM, "数学分析（期中考试）", at(14, 30), at(16, 30), "5104")
        val tomorrowExam = CampusEvent("exam:CS1001.01:算法基础:期末考试", EventKind.EXAM, "算法基础（期末考试）",
            day.plusDays(1).atTime(8, 30), day.plusDays(1).atTime(10, 30), "3C201")
        val now = millis(at(9, 0))
        val tasks = listOf(
            ExamTasks.task(exam, now),
            ExamTasks.task(tomorrowExam, now),
            // Last week's exam whose task the next sync has not completed yet.
            ExamTasks.task(exam.copy(id = "exam:old", start = day.minusDays(7).atTime(8, 30), end = day.minusDays(7).atTime(10, 30)), now)
                .apply { completed = false },
        )
        val state = build(tasks, listOf(exam, tomorrowExam), at(19, 0))
        assertEquals(listOf(EntryKind.EXAM), state.timeline.map { it.kind })
        assertEquals("1 场考试", state.headline)
        assertEquals(listOf(EntryKind.EXAM), state.tomorrow.map { it.kind })
        assertEquals(listOf("考试：算法基础（期末考试）"), state.todos.map { it.title })
        // Without the campus snapshot (signed out) the exam still shows, as its task.
        val signedOut = build(tasks, emptyList(), at(10, 0))
        assertEquals(listOf("考试：数学分析（期中考试）"), signedOut.timeline.map { it.title })
    }
}

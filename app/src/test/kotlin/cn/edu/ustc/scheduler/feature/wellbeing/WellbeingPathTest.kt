package cn.edu.ustc.scheduler.feature.wellbeing

import cn.edu.ustc.scheduler.campus.CAMPUS_ZONE
import cn.edu.ustc.scheduler.feature.campus.SecondClassTasks
import cn.edu.ustc.scheduler.campus.CampusEvent
import cn.edu.ustc.scheduler.campus.EventKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class WellbeingPathTest {
    private fun millis(t: LocalDateTime) = t.atZone(CAMPUS_ZONE).toInstant().toEpochMilli()

    @Test fun threeSlotsAlwaysExist() {
        val slots = PathModel.allSlots(listOf(PathPlan(2, title = "出国读博")))
        assertEquals(listOf(1, 2, 3), slots.map { it.slot })
        assertEquals("出国读博", slots[1].title)
        assertTrue(slots[0].empty)
        assertFalse(slots[1].empty)
        assertEquals(PathModel.SLOTS, PathModel.prompts.size)
        assertEquals(4, PathModel.gauges.size)
    }

    @Test fun questionsRoundTripAndPadToThree() {
        val stored = PathModel.joinQuestions(listOf("要几篇论文？", "", "导师\u001F怎么选？"))
        assertEquals(listOf("要几篇论文？", "", "导师 怎么选？"), PathModel.splitQuestions(stored))
        assertEquals(listOf("", "", ""), PathModel.splitQuestions(""))
        assertEquals(listOf("只有一个", "", ""), PathModel.splitQuestions("只有一个"))
    }

    @Test fun experimentChoicesLandThisMonthOrJustAfter() {
        // Tuesday 2026-10-13.
        val tuesday = LocalDateTime.of(2026, 10, 13, 10, 0)
        val choices = PathModel.experimentChoices(tuesday)
        assertEquals(listOf("这周末", "下周末", "月底前"), choices.map { it.label })
        assertEquals(millis(LocalDateTime.of(2026, 10, 17, 10, 0)), choices[0].dueAt)
        assertEquals(millis(LocalDateTime.of(2026, 10, 24, 10, 0)), choices[1].dueAt)
        assertEquals(millis(LocalDateTime.of(2026, 10, 31, 20, 0)), choices[2].dueAt)
        // Saturday after 10:00 moves to next Saturday; the end of October is too close, so November.
        val lateSaturday = PathModel.experimentChoices(LocalDateTime.of(2026, 10, 31, 12, 0))
        assertEquals(millis(LocalDateTime.of(2026, 11, 7, 10, 0)), lateSaturday[0].dueAt)
        assertEquals(millis(LocalDateTime.of(2026, 11, 30, 20, 0)), lateSaturday[2].dueAt)
    }

    @Test fun upcomingActivitiesAreSecondClassroomOnlySoonestFirst() {
        val now = LocalDateTime.of(2026, 10, 13, 10, 0)
        val events = listOf(
            CampusEvent("y2", EventKind.SECOND_CLASS, "企业参观", now.plusDays(10), now.plusDays(10).plusHours(2), "东区"),
            CampusEvent("y1", EventKind.SECOND_CLASS, "生涯讲座", now.plusDays(2), now.plusDays(2).plusHours(2)),
            CampusEvent("old", EventKind.SECOND_CLASS, "昨天的讲座", now.minusDays(1), now.minusDays(1).plusHours(2)),
            CampusEvent("far", EventKind.SECOND_CLASS, "下学期的活动", now.plusDays(60), now.plusDays(60).plusHours(2)),
            CampusEvent("c", EventKind.COURSE, "线性代数", now.plusDays(1), now.plusDays(1).plusHours(2)),
        )
        assertEquals(listOf("y1", "y2"), PathModel.upcomingActivities(events, now).map { it.id })
        assertEquals("10月23日 周五 10:00 · 东区", PathModel.activityLine(events[0]))
    }

    @Test fun tasksCarryOnlyWhatTheyNeed() {
        val experiment = PathModel.experimentTask("  找学长聊半小时 ", 5L, 1L)
        assertEquals("找学长聊半小时", experiment.title)
        assertEquals(PathModel.SOURCE, experiment.source)
        assertEquals("来自去向规划的小实验", experiment.notes)
        val start = LocalDateTime.of(2026, 10, 15, 19, 0)
        val activity = SecondClassTasks.task(CampusEvent("y", EventKind.SECOND_CLASS, "生涯讲座", start, start.plusHours(2), "东区礼堂"), 1L)
        assertEquals("去参加：生涯讲座", activity.title)
        assertEquals(millis(start), activity.dueAt)
        assertEquals("东区礼堂", activity.eventLocation)
        assertEquals(2 * 3_600_000L, activity.eventDurationMillis)
        val date = PathModel.keyDateTask("考研网上报名", 9L, 1L)
        assertEquals("考研网上报名", date.title)
        assertTrue(date.notes.contains("以学校或考试机构的通知为准"))
    }

    @Test fun chipRowsShrinkForLongLabels() {
        assertEquals(4, chipsPerRow(Reason.entries.map { it.label }))
        assertEquals(1, chipsPerRow(FirstStep.templates))
        assertTrue(chipsPerRow(PathModel.keyDates) in 1..2)
        assertEquals(4, chipsPerRow(emptyList()))
    }
}

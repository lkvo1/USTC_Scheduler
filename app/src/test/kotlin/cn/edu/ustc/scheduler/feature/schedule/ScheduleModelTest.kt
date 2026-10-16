package cn.edu.ustc.scheduler.feature.schedule

import cn.edu.ustc.scheduler.Task
import cn.edu.ustc.scheduler.campus.CAMPUS_ZONE
import cn.edu.ustc.scheduler.campus.Urgency
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class ScheduleModelTest {
    // Tuesday 10:00.
    private val day = LocalDate.of(2026, 10, 13)
    private val now = day.atTime(10, 0)
    private fun millis(t: LocalDateTime) = t.atZone(CAMPUS_ZONE).toInstant().toEpochMilli()

    private fun task(title: String, due: LocalDateTime?, done: Boolean = false, completedAt: LocalDateTime? = null) = Task().apply {
        this.title = title
        source = "QQ · 课程群"
        dueAt = due?.let { millis(it) } ?: 0L
        completed = done
        this.completedAt = completedAt?.let { millis(it) } ?: 0L
    }

    private val mixed = listOf(
        task("以后的报告", day.plusDays(10).atTime(9, 0)),
        task("没有日期", null),
        task("周五的作业", day.plusDays(3).atTime(23, 59)),
        task("昨天的作业", day.minusDays(1).atTime(12, 0)),
        task("明天的课前预习", day.plusDays(1).atTime(9, 45)),
        task("今晚的实验报告", day.atTime(18, 0)),
        task("交过的作业", day.atTime(8, 0), done = true, completedAt = day.atTime(9, 0)),
    )

    @Test fun pendingTasksAreGroupedByWhenTheyAreDue() {
        val groups = ScheduleModel.groups(mixed, TaskFilter.PENDING, now)
        assertEquals(listOf("已逾期", "今天", "明天", "7 天内", "以后", "日期待确认"), groups.map { it.title })
        assertEquals(listOf("昨天的作业"), groups[0].items.map { it.title })
        assertTrue(groups.flatMap { it.items }.none { it.done })
    }

    @Test fun labelsSayWhenInPlainWords() {
        val labels = ScheduleModel.groups(mixed, TaskFilter.PENDING, now).flatMap { it.items }.associate { it.title to it.label }
        assertEquals("已逾期 · 10月12日 12:00", labels["昨天的作业"])
        assertEquals("今天 18:00", labels["今晚的实验报告"])
        assertEquals("明天 09:45", labels["明天的课前预习"])
        assertEquals("周五 23:59", labels["周五的作业"])
        assertEquals("10月23日 09:00", labels["以后的报告"])
        assertEquals("截止时间待确认", labels["没有日期"])
    }

    @Test fun gentleWordingRenamesTheOverdueGroupAndSaysWhenItWasDue() {
        val groups = ScheduleModel.groups(mixed, TaskFilter.PENDING, now, gentleOverdue = true)
        assertEquals("过了截止", groups.first().title)
        assertEquals("昨天 12:00 截止", groups.first().items.single().label)
        // Everything else reads the same.
        assertEquals(
            ScheduleModel.groups(mixed, TaskFilter.PENDING, now).drop(1),
            groups.drop(1),
        )
    }

    @Test fun urgencyFollowsTheCalendarRules() {
        val items = ScheduleModel.groups(mixed, TaskFilter.PENDING, now).flatMap { it.items }.associateBy { it.title }
        assertEquals(Urgency.URGENT, items.getValue("昨天的作业").urgency)
        assertTrue(items.getValue("昨天的作业").overdue)
        assertEquals(Urgency.WARNING, items.getValue("今晚的实验报告").urgency)
        assertEquals(Urgency.NORMAL, items.getValue("以后的报告").urgency)
        assertEquals(Urgency.CALM, items.getValue("没有日期").urgency)
    }

    @Test fun doneFilterListsCompletedNewestFirst() {
        val tasks = mixed + task("更早交的作业", day.minusDays(2).atTime(8, 0), done = true, completedAt = day.minusDays(2).atTime(7, 0))
        val groups = ScheduleModel.groups(tasks, TaskFilter.DONE, now)
        assertEquals(listOf("已完成"), groups.map { it.title })
        assertEquals(listOf("交过的作业", "更早交的作业"), groups.single().items.map { it.title })
        assertEquals("完成于 10月13日", groups.single().items.first().label)
    }

    @Test fun allFilterPutsCompletedLast() {
        val groups = ScheduleModel.groups(mixed, TaskFilter.ALL, now)
        assertEquals("已完成", groups.last().title)
        assertEquals(7, groups.sumOf { it.items.size })
    }

    @Test fun noTasksMeansNoGroups() {
        assertTrue(ScheduleModel.groups(emptyList(), TaskFilter.ALL, now).isEmpty())
        assertTrue(ScheduleModel.groups(mixed.filter { !it.completed }, TaskFilter.DONE, now).isEmpty())
    }
}

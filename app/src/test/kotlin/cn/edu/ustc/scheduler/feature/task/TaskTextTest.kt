package cn.edu.ustc.scheduler.feature.task

import cn.edu.ustc.scheduler.DailyPlanner
import cn.edu.ustc.scheduler.Task
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

class TaskTextTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private fun at(text: String) = LocalDateTime.parse(text).atZone(zone).toInstant().toEpochMilli()

    @Test fun formatsTheDueFieldsInChinese() {
        val due = at("2026-10-20T18:05")
        assertEquals("10月20日 18:05", TaskText.due(due, zone))
        assertEquals("10月20日 周二", TaskText.date(due, zone))
        assertEquals("18:05", TaskText.time(due, zone))
    }

    @Test fun aNewDeadlineStartsTomorrowAtSix() {
        val now = at("2026-10-19T23:30")
        assertEquals(LocalDate.of(2026, 10, 20), TaskText.pickerStart(0L, now, zone))
        assertEquals(LocalTime.of(18, 0), TaskText.timeStart(0L, zone))
        // The old pickers' default, which the device UI check confirms: tomorrow 18:00 local time.
        assertEquals(at("2026-10-20T18:00"), TaskText.millis(TaskText.pickerStart(0L, now, zone), TaskText.timeStart(0L, zone), zone))
    }

    @Test fun anExistingDeadlineOpensOnItsOwnDateAndTime() {
        val due = at("2026-11-03T08:45")
        assertEquals(LocalDate.of(2026, 11, 3), TaskText.pickerStart(due, at("2026-10-19T12:00"), zone))
        assertEquals(LocalTime.of(8, 45), TaskText.timeStart(due, zone))
    }

    @Test fun pickerDaysAreUtcMidnightsWhateverTheZone() {
        val date = LocalDate.of(2026, 10, 20)
        val millis = TaskText.pickerMillis(date)
        assertEquals(0L, millis % 86_400_000L)
        assertEquals(date, TaskText.pickerDate(millis))
    }

    @Test fun deadlinesDropSecondsSoTheyMatchTheMinuteShown() {
        val millis = TaskText.millis(LocalDate.of(2026, 10, 20), LocalTime.of(9, 30, 42, 7), zone)
        assertEquals(at("2026-10-20T09:30"), millis)
    }

    @Test fun priorityNotesFollowTheSegments() {
        assertEquals(listOf("高", "中", "低"), TaskText.PRIORITIES)
        assertEquals("优先处理", TaskText.priorityNote(1))
        assertEquals("按时完成", TaskText.priorityNote(2))
        assertEquals("从容安排", TaskText.priorityNote(3))
        // Out-of-range priorities from old rows read as the nearest one.
        assertEquals("优先处理", TaskText.priorityNote(0))
        assertEquals("从容安排", TaskText.priorityNote(9))
    }

    @Test fun planTextMarksHeadingsItemsAndNotes() {
        val lines = PlanText.lines("今日任务清单 · 10月19日 周一\n本地规则整理。\n\n今日截止\n1. 交报告 [高优先级] · 18:00\n2. 读论文 [中优先级]\n\n剩余 2 项。")
        assertEquals(
            listOf(
                PlanLine(PlanLineKind.Note, "今日任务清单 · 10月19日 周一"),
                PlanLine(PlanLineKind.Note, "本地规则整理。"),
                PlanLine(PlanLineKind.Heading, "今日截止"),
                PlanLine(PlanLineKind.Item, "1. 交报告 [高优先级] · 18:00"),
                PlanLine(PlanLineKind.Item, "2. 读论文 [中优先级]"),
                PlanLine(PlanLineKind.Note, "剩余 2 项。"),
            ),
            lines,
        )
    }

    @Test fun theRealPlannerTextKeepsEveryTask() {
        val now = at("2026-10-19T08:00")
        val tasks = listOf(
            Task().apply { title = "线代作业"; dueAt = at("2026-10-19T18:00"); priority = 1 },
            Task().apply { title = "物理实验报告"; dueAt = at("2026-10-20T20:00") },
            Task().apply { title = "借书" },
        )
        val lines = PlanText.lines(DailyPlanner.summary(tasks, now, false, true))
        val items = lines.filter { it.kind == PlanLineKind.Item }.map { it.text }
        assertEquals(3, items.size)
        assertTrue(items.any { it.contains("线代作业") } && items.any { it.contains("物理实验报告") } && items.any { it.contains("借书") })
        // Every run of tasks has its heading right above it.
        lines.forEachIndexed { index, line ->
            if (line.kind == PlanLineKind.Item && index > 0) assertTrue(lines[index - 1].kind != PlanLineKind.Note)
        }
    }
}

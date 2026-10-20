package cn.edu.ustc.scheduler.feature.task

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class TaskMatchTest {
    private fun at(text: String) = LocalDateTime.parse(text).atZone(ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli()
    private val monday = at("2026-10-26T09:45")

    @Test fun sameTitleAndMinuteIsTheSameTask() {
        assertTrue(TaskMatch.same("提交电磁学C作业", monday, "提交电磁学C作业", monday))
        // Seconds from a different parser run do not make it another task.
        assertTrue(TaskMatch.same("提交电磁学C作业", monday, "提交电磁学C作业", monday + 30_000))
    }

    @Test fun spacesPunctuationAndCaseDoNotMatter() {
        assertTrue(TaskMatch.same("提交 电磁学c 作业！", monday, "提交电磁学C作业", monday))
        assertTrue(TaskMatch.same("《电磁学C》作业（第五次）", monday, "电磁学C作业第五次", monday))
        assertEquals("电磁学c作业", TaskMatch.key(" 电磁学 C · 作业。"))
    }

    @Test fun aContainedTitleThatSaysEnoughMatches() {
        assertTrue(TaskMatch.same("交电磁学C作业", monday, "提交电磁学C作业", monday))
        assertTrue(TaskMatch.same("物理实验报告", monday, "提交大学物理实验报告", monday))
    }

    @Test fun shortGenericTitlesDoNotSwallowOthers() {
        assertFalse(TaskMatch.same("作业", monday, "提交电磁学C作业", monday))
        // Four characters is the shortest title that may stand for a longer one.
        assertTrue(TaskMatch.same("实验报告", monday, "提交物理实验报告", monday))
        assertFalse(TaskMatch.same("交报告", monday, "提交物理实验报告", monday))
        assertFalse(TaskMatch.same("提交物理实验报告", monday, "提交化学实验报告", monday))
    }

    @Test fun anotherTimeIsAnotherTask() {
        assertFalse(TaskMatch.same("提交电磁学C作业", monday, "提交电磁学C作业", at("2026-11-02T09:45")))
        assertFalse(TaskMatch.same("提交电磁学C作业", monday, "提交电磁学C作业", at("2026-10-26T09:46")))
        assertFalse(TaskMatch.same("提交电磁学C作业", monday, "提交电磁学C作业", 0))
    }

    @Test fun undatedTasksMatchOnlyEachOtherAndNotAsPlaceholders() {
        assertTrue(TaskMatch.same("选课确认表", 0, "选课确认表", 0))
        assertFalse(TaskMatch.same("待确认任务", 0, "待确认任务", 0))
        assertFalse(TaskMatch.same("", monday, "", monday))
    }
}

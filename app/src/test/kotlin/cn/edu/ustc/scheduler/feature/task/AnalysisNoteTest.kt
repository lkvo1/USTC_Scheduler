package cn.edu.ustc.scheduler.feature.task

import cn.edu.ustc.scheduler.triage.TriageMode
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AnalysisNoteTest {
    @Test fun keywordRulesStayOnThePhone() {
        val note = analysisNote(TriageMode.KEYWORD)
        assertTrue(note.contains("本机") && note.contains("不联网"))
    }

    @Test fun cloudModesSayTheTextIsSent() {
        for (mode in listOf(TriageMode.LLM, TriageMode.JEV)) {
            val note = analysisNote(mode)
            assertTrue(note, note.contains(mode.label) && note.contains("发送"))
            assertFalse(note, note.contains("不联网"))
        }
    }
}

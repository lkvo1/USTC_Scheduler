package cn.edu.ustc.scheduler.feature.inbox

import cn.edu.ustc.scheduler.triage.TriageMode
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PasteNoteTest {
    @Test fun keywordRulesStayOnThePhone() {
        val note = pasteNote(TriageMode.KEYWORD)
        assertTrue(note.contains("本机") && note.contains("不联网"))
    }

    @Test fun cloudModesSayTheTextIsSent() {
        for (mode in listOf(TriageMode.LLM, TriageMode.JEV)) {
            val note = pasteNote(mode)
            assertTrue(note, note.contains(mode.label) && note.contains("发送"))
            assertFalse(note, note.contains("不联网"))
        }
    }
}

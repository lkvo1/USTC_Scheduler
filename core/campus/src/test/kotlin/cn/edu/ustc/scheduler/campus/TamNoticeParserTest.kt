package cn.edu.ustc.scheduler.campus

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime

class TamNoticeParserTest {
    @Test fun relativeDatesUsePublicationDayRatherThanSyncDay() {
        val item = TamNoticeParser.parse("notification", listOf(notification("n1", "明天18:00前提交助教周报"))).single()
        assertEquals(LocalDateTime.of(2026, 10, 13, 18, 0), item.due)
        assertTrue(item.detail.contains("发布时间：2026-10-12 09:30:00"))
        assertFalse(item.done)
    }

    @Test fun missingInvalidOrWrongKindPublicationTimeNeverBecomesADeadline() {
        val missing = JSONObject().put("id", "n1").put("content", "明天提交助教周报")
        val invalid = notification("n2", "明天提交助教周报").put("createDateTime", "2026-02-30 09:30:00")
        val wrongField = notification("n3", "明天提交助教周报").removeAndReturn("createDateTime")
            .put("sendDateTime", "2026-10-12 09:30:00")
        assertTrue(TamNoticeParser.parse("notification", listOf(missing, invalid, wrongField)).isEmpty())
        assertTrue(TamNoticeParser.parse("unknown", listOf(notification("n4", "明天提交周报"))).isEmpty())
    }

    @Test fun chatterUndatedCompletedAndUncertainRequestsAreIgnored() {
        val texts = listOf("今天校园的天气真好", "请提交助教周报", "明天的助教周报已提交", "暂定明天提交周报")
        assertTrue(TamNoticeParser.parse("notification", texts.mapIndexed { i, text -> notification("$i", text) }).isEmpty())
    }

    @Test fun htmlIsDecodedAndOriginalTextAndParserAssumptionsRemainVisible() {
        val row = notice("n1", "<p>助教安排</p>", "<div>明天提交&#x6708;报&nbsp;&amp;&nbsp;总结</div><script>后天提交密码</script>")
        val item = TamNoticeParser.parse("notice", listOf(row)).single()
        assertEquals(LocalDateTime.of(2026, 10, 13, 23, 59), item.due)
        assertTrue(item.detail.contains("明天提交月报 & 总结"))
        assertTrue(item.detail.contains("原文未给具体时刻"))
        assertFalse(item.detail.contains("<div>"))
        assertFalse(item.detail.contains("提交密码"))
    }

    @Test fun multipleTasksHaveDistinctStableIdsEvenAfterReordering() {
        val first = "明天18:00提交周报"
        val second = "后天20:00批改作业"
        val row = notification("n1", "$first；$second")
        val items = TamNoticeParser.parse("notification", listOf(row))
        assertEquals(2, items.size)
        assertEquals(2, items.map { it.id }.toSet().size)
        val reordered = TamNoticeParser.parse("notification", listOf(notification("n1", "$second；$first")))
        assertEquals(items.map { it.id }.toSet(), reordered.map { it.id }.toSet())
        assertEquals(items, TamNoticeParser.parse("notification", listOf(row)))
    }

    @Test fun repetitionIsDeduplicatedWithinTheSameSourceRecordOnly() {
        val text = "明天18:00提交周报"
        val row = notice("n1", text, "<p>$text</p><p>$text</p>")
        val duplicate = notice("n2", text, text)
        val items = TamNoticeParser.parse("notice", listOf(row, row, duplicate))
        assertEquals(2, items.size)
        assertEquals(2, items.map { it.id }.toSet().size)
        assertEquals(items, TamNoticeParser.parse("notice", listOf(duplicate, row)))
    }

    @Test fun changingAnExistingNoticesDeadlineKeepsTheTaskIdentity() {
        val old = notice("n1", "", "2026年10月13日18:00提交周报")
        val changed = notice("n1", "", "2026年10月16日20:00提交周报")
        val before = TamNoticeParser.parse("notice", listOf(old)).single()
        val after = TamNoticeParser.parse("notice", listOf(changed)).single()
        assertEquals(before.id, after.id)
        assertNotEquals(before.due, after.due)
        assertEquals(LocalDateTime.of(2026, 10, 16, 20, 0), after.due)
    }

    @Test fun removingAReadRecordDoesNotChangeAnotherRecordsIdentity() {
        val first = notice("n1", "", "明天18:00提交周报")
        val second = notice("n2", "", "明天18:00提交周报")
        val before = TamNoticeParser.parse("notice", listOf(first, second))
        val after = TamNoticeParser.parse("notice", listOf(second)).single()
        assertEquals(2, before.size)
        assertEquals(before.single { it.id.startsWith("tam:notice:n2:") }, after)
    }

    @Test fun kindsCannotCollideAndUntrustedLinksAreNotStored() {
        val n = notification("same", "明天提交周报").put("infoUrl", "https://example.invalid/?token=secret")
        val a = TamNoticeParser.parse("notification", listOf(n)).single()
        val b = TamNoticeParser.parse("notice", listOf(notice("same", "", "明天提交周报"))).single()
        assertNotEquals(a.id, b.id)
        assertEquals(TamClient.HOME_URL, a.url)
        assertFalse(a.toString().contains("secret"))
    }

    @Test fun explicitPastDeadlinesArePreservedAndDifferentDatesRemainSeparate() {
        val row = notification("n1", "2026年10月1日18:00提交报告；2026年10月20日18:00提交报告")
        val items = TamNoticeParser.parse("notification", listOf(row))
        assertEquals(listOf(LocalDateTime.of(2026, 10, 1, 18, 0), LocalDateTime.of(2026, 10, 20, 18, 0)), items.map { it.due })
        assertEquals(2, items.map { it.id }.toSet().size)
        val reordered = notification("n1", "2026年10月20日18:00提交报告；2026年10月1日18:00提交报告")
        assertEquals(items.map { it.id to it.due }, TamNoticeParser.parse("notification", listOf(reordered)).map { it.id to it.due })
    }

    @Test fun offsetPublicationDatesAreInterpretedInCampusTime() {
        val row = notification("n1", "明天18:00提交周报").put("createDateTime", "2026-10-11T18:00:00Z")
        assertEquals(LocalDateTime.of(2026, 10, 13, 18, 0), TamNoticeParser.parse("notification", listOf(row)).single().due)
    }

    private fun notification(id: String, content: String) = JSONObject().put("id", id)
        .put("content", content).put("createDateTime", "2026-10-12 09:30:00")

    private fun notice(id: String, title: String, content: String) = JSONObject().put("id", id)
        .put("title", title).put("content", content).put("sendDateTime", "2026-10-12 09:30:00")

    private fun JSONObject.removeAndReturn(key: String): JSONObject = apply { remove(key) }
}

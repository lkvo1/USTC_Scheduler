package cn.edu.ustc.scheduler.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MailTextTest {
    @Test
    fun repliesLoseTheirQuotedHistory() {
        val text = "好的，收到。\n\n-----原始邮件-----\n发件人: 助教\n发送时间: 2026-10-01 10:00\n作业 10月2日 截止"
        assertEquals("好的，收到。", MailText.body(text, html = false, subject = "Re: 作业"))
        val wrote = "周五 14:00 来实验室\n在 2026年10月14日 10:00，张三 写道：\n旧安排 10月10日"
        assertEquals("周五 14:00 来实验室", MailText.body(wrote, html = false, subject = "回复：组会"))
        assertEquals("新的时间", MailText.body("新的时间\n> 旧的时间 10月1日", html = false, subject = "答复: x"))
    }

    @Test
    fun forwardsKeepTheNoticeButNotItsHeaders() {
        val text = "请大家留意。\n\n-----原始邮件-----\n发件人: 研究生院\n发送时间: 2026年10月13日 星期二 09:00\n收件人: 全体研究生\n主题: 学位论文开题\n" +
            "请于10月30日前提交开题报告。"
        assertEquals(
            "请大家留意。\n\n主题: 学位论文开题\n请于10月30日前提交开题报告。",
            MailText.body(text, html = false, subject = "转发：学位论文开题"),
        )
        val gmail = "---------- Forwarded message ---------\nFrom: Office <o@ustc.edu.cn>\nDate: Mon\n时间：10月20日 14:00"
        assertEquals("时间：10月20日 14:00", MailText.body(gmail, html = false, subject = "Fwd: 讲座"))
    }

    @Test
    fun htmlBecomesLines() {
        val html = "<div>第一行<br>第二行</div><table><tr><td>时间</td><td>10月20日</td></tr></table><p>a&nbsp;&lt;b&gt;&#x6D4B;</p><!-- x --><script>bad()</script>"
        assertEquals("第一行\n第二行\n\n时间 10月20日\n\na <b>测", MailText.body(html, html = true, subject = "通知"))
        // Blockquotes are history only in replies; a forward may put the notice itself in one.
        val quoted = "<p>见下</p><blockquote>请于11月1日前报名</blockquote>"
        assertTrue(MailText.body(quoted, html = true, subject = "转发: 报名").contains("11月1日"))
        assertFalse(MailText.body(quoted, html = true, subject = "Re: 报名").contains("11月1日"))
    }

    @Test
    fun triageTextStartsWithTheSubject() {
        val message = MailMessage(1, "k", "教务处", "jwc@ustc.edu.cn", "Fwd: Re: 期末考试安排", 0, "1月10日 9:00 考试")
        assertEquals("期末考试安排\n1月10日 9:00 考试", MailText.forTriage(message))
        assertEquals("期末考试安排", MailText.forTriage(message.copy(body = "")))
        assertEquals(10, MailText.forTriage(message.copy(body = "长".repeat(100)), limit = 10).length)
    }

    @Test
    fun boundDoesNotSplitSurrogatePairs() {
        val text = "ab😀cd"
        assertEquals("ab…", MailText.bound(text, 4))
        assertEquals("ab😀…", MailText.bound(text, 5))
    }
}

package cn.edu.ustc.scheduler.feature.mail

import cn.edu.ustc.scheduler.mail.MailMessage
import cn.edu.ustc.scheduler.mail.MailText
import cn.edu.ustc.scheduler.triage.KeywordConfig
import cn.edu.ustc.scheduler.triage.KeywordJudge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class MailImportTest {
    private val sentAt = LocalDate.of(2026, 10, 14).atTime(9, 30).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun mail(subject: String, body: String, name: String = "研究生院") =
        MailMessage(1, "<m1@ustc.edu.cn>", name, "gradschool@ustc.edu.cn", subject, sentAt, MailText.body(body, html = false, subject = subject))

    @Test
    fun forwardedNoticeBecomesADatedTask() {
        val message = mail(
            "转发：学位论文开题",
            "请大家留意。\n-----原始邮件-----\n发件人: 研究生院\n发送时间: 2026年10月13日 09:00\n请于10月30日前提交开题报告。",
        )
        val result = KeywordJudge.judge(KeywordConfig(), MailText.forTriage(message), MailImport.source(message), message.sentAt)
        assertEquals(1, result.tasks.size)
        val task = result.tasks[0]
        assertTrue(task.title, task.title.contains("提交开题报告"))
        assertEquals(LocalDate.of(2026, 10, 30), Instant.ofEpochMilli(task.dueAt).atZone(ZoneId.systemDefault()).toLocalDate())
        assertEquals("邮箱 · 研究生院", MailImport.source(message))
    }

    @Test
    fun aReplyDoesNotRevivePastDeadlinesFromItsQuote() {
        val message = mail("Re: 作业", "收到，谢谢老师。\n\n在 2026年10月1日 10:00，助教 写道：\n请于10月8日前提交作业一。", name = "")
        val result = KeywordJudge.judge(KeywordConfig(), MailText.forTriage(message), MailImport.source(message), message.sentAt)
        assertTrue(result.tasks.isEmpty())
        assertEquals("邮箱 · gradschool@ustc.edu.cn", MailImport.source(message))
    }

    @Test
    fun notesPointBackToTheMail() {
        val message = mail("Fwd: 期中考试安排", "")
        assertEquals("来自邮件《期中考试安排》", MailImport.note("", message))
        assertEquals("截止时间已换算；来自邮件《期中考试安排》", MailImport.note("截止时间已换算", message))
        assertEquals("来自邮件《无主题》", MailImport.note(null, mail("", "")))
    }

    @Test
    fun clientPasswordGroupsLoseTheirSpaces() {
        assertEquals("abcdEFGHijklMNOP", MailImport.password(" abcd EFGH ijkl MNOP "))
        assertEquals("abcdEFGHijklMNOP", MailImport.password("abcdEFGHijklMNOP"))
        // An ordinary password with spaces is not a grouped client password.
        assertEquals("my pass word", MailImport.password("my pass word"))
    }

    @Test
    fun rememberedKeysStayBoundedAndOrdered() {
        assertEquals(listOf("b", "c", "a"), MailImport.remember(listOf("a", "b", "c"), listOf("a")))
        assertEquals(listOf("c", "d"), MailImport.remember(listOf("a", "b", "c"), listOf("d"), keep = 2))
    }
}

package cn.edu.ustc.scheduler.mail

import org.junit.Assert.*
import org.junit.Test

class BbSubmissionReceiptTest {
    @Test fun englishAndChineseReceiptsAreRecognizedEvenWithDeadlineInBody() {
        assertTrue(BbSubmissionReceipt.matches("Blackboard Learn", "", "Submission received", "Deadline tomorrow"))
        assertTrue(BbSubmissionReceipt.matches("", "noreply@bb.ustc.edu.cn", "【课程】作业提交回执", "明天截止"))
        assertTrue(BbSubmissionReceipt.matches("课程邮件", "", "已收到提交", "提交确认编号：XYZ-2026"))
        assertTrue(BbSubmissionReceipt.matches("网络教学平台", "", "收到的提交内容：实验报告", ""))
        assertTrue(BbSubmissionReceipt.matches("", "blackboard@school.edu", "Blackboard Learn - 已收到作业提交", ""))
        assertTrue(BbSubmissionReceipt.preview("Blackboard", "Submission received\nYour assignment was received"))
    }

    @Test fun upcomingWorkRepliesResubmissionAndOrdinaryMessagesAreEligible() {
        for (subject in listOf("明天提交作业", "作业提交失败", "Re: Submission received", "请重新提交作业", "作业批阅反馈", "Submission received: please resubmit", "作业提交回执：请修改后重新提交")) {
            assertFalse(subject, BbSubmissionReceipt.matches("Blackboard", "", subject, "Your submission was received. Confirmation number: ABC1234"))
        }
        assertFalse(BbSubmissionReceipt.matches("课程助教", "", "作业提交确认", "请周四前确认是否已交"))
    }
}

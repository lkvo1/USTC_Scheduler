package cn.edu.ustc.scheduler.mail

/** A receipt acknowledges work already delivered. Replies and requests for new work stay eligible. */
object BbSubmissionReceipt {
    const val EXPLANATION = "BB 作业提交回执，已跳过"
    private fun pattern(value: String) = Regex(value, RegexOption.IGNORE_CASE)
    private val senderName = pattern("""blackboard|(?:^|\W)bb(?:$|\W)|网络教学平台|网络课堂|课程教学平台""")
    private val prefixes = pattern("""^(?:(?:\[[^]]{1,100}]|【[^】]{1,100}】)\s*)*(?:(?:blackboard(?: learn)?|bb)\s*[-:：]\s*)?""")
    private val reply = pattern("""^(?:re|fw|fwd|回复|答复|转发)\s*[:：]""")
    private val newAction = pattern("""请.{0,5}(?:重新提交|重交|补交|修改)|退回|提交失败|重新开放|批阅反馈|反馈评语|(?:please|must|need to)\s+resubmit|resubmission required|submission (?:failed|rejected)""")
    private val english = pattern("""(?:(?:assignment|assessment)\s+)?submission\s+(?:received|receipt|confirmation)""")
    private val chinese = pattern("""(?:已(?:收到|接收)(?:您|你)?(?:的)?(?:作业(?:提交)?|提交(?:的作业|内容)?)|收到的提交(?:内容)?|(?:作业)?提交(?:收据|回执|确认(?:函|邮件)?|成功)|(?:作业|提交|提交内容)已(?:成功提交|提交成功|收到|接收))""")
    private val identifier = pattern("""(?:confirmation\s*(?:number|id|code)|(?:提交)?(?:确认|回执)(?:编号|号码|码|号))\s*[:：#]?\s*[a-z0-9][a-z0-9-]{3,}""")
    private val delivered = pattern("""your (?:submission|assignment).{0,65}(?:received|submitted)|successfully submitted|we (?:have )?received your (?:assignment|submission)|(?:已收到|已接收)(?:您|你)(?:提交)?的|(?:您|你)(?:的作业|的提交|已).{0,35}(?:提交成功|成功提交|已收到)""")
    private val subjectDetail = Regex("""\s*[:：–—]\s*|\s+-\s+""")

    fun matches(sender: String, address: String, subject: String, body: String): Boolean {
        val title = subject.trim().replaceFirst(prefixes, "")
        if (reply.containsMatchIn(title) || newAction.containsMatchIn(title)) return false
        val label = title.split(subjectDetail, limit = 2).first().trim().trimEnd('.', '!', '。', '！')
        val knownSender = senderName.containsMatchIn(sender) || senderName.containsMatchIn(address)
        val confirmed = identifier.containsMatchIn(body)
        if (english.matches(label) || chinese.matches(label)) {
            return knownSender || confirmed || delivered.containsMatchIn(body)
        }
        return title.isBlank() && knownSender && confirmed && delivered.containsMatchIn(body)
    }

    /** Notification previews may show the sender or the subject as the notification title. */
    @JvmStatic fun preview(title: String, preview: String): Boolean {
        val first = preview.lineSequence().firstOrNull().orEmpty()
        return matches(title, "", first, preview) || matches("", "", title, preview)
    }

    @JvmStatic fun isMailClient(pkg: String): Boolean = pkg in mailClients

    private val mailClients = setOf(
        "com.tencent.androidqqmail", "com.google.android.gm", "com.microsoft.office.outlook",
        "com.netease.mail", "com.netease.mobimail", "com.android.email", "com.huawei.email",
        "com.samsung.android.email.provider",
    )
}

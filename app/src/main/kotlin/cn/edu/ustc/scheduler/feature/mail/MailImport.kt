package cn.edu.ustc.scheduler.feature.mail

import cn.edu.ustc.scheduler.mail.MailMessage
import cn.edu.ustc.scheduler.mail.MailText

/** One processed message for the mailbox page: sender, subject and outcome only, never the body. */
data class MailLogEntry(val sentAt: Long, val sender: String, val subject: String, val count: Int, val explanation: String)

/** The Android-free rules of turning mail into tasks, kept apart from [MailRepository] for unit tests. */
object MailImport {
    const val SOURCE = "邮箱"
    private val GROUPED_CLIENT_PASSWORD = Regex("^[A-Za-z0-9]{4}(?: [A-Za-z0-9]{4}){3}$")

    /** "邮箱 · 教务处", like "QQ · 群名" for notifications. */
    fun source(message: MailMessage): String = "$SOURCE · " + message.sender.take(60).ifBlank { "未知发件人" }

    /** Appends the mail's subject to a task's notes so the task can be traced back to its mail. */
    fun note(notes: String?, message: MailMessage): String {
        val subject = MailText.subject(message.subject).take(60).ifBlank { "无主题" }
        return listOf(notes.orEmpty(), "来自邮件《$subject》").filter { it.isNotBlank() }.joinToString("；")
    }

    /**
     * The web mail shows a client password in groups of four ("abcd EFGH ijkl MNOP"); those
     * spaces are not part of it. Any other password is kept as typed apart from outer blanks.
     */
    fun password(input: String): String {
        val trimmed = input.trim()
        return if (GROUPED_CLIENT_PASSWORD.matches(trimmed)) trimmed.replace(" ", "") else trimmed
    }

    /** Keys of processed mail, newest last, capped so the list cannot grow without bound. */
    fun remember(keys: List<String>, added: List<String>, keep: Int = 500): List<String> =
        (keys.filter { it !in added } + added).takeLast(keep)

    fun entry(message: MailMessage, count: Int, explanation: String) = MailLogEntry(
        sentAt = message.sentAt,
        sender = message.sender.take(60),
        subject = MailText.subject(message.subject).take(80).ifBlank { "无主题" },
        count = count,
        explanation = explanation.take(120),
    )
}

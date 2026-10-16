package cn.edu.ustc.scheduler.mail

/**
 * Turns a mail body into the plain text the task judge reads. Quoted history is dropped from
 * replies, so a reply does not bring back an old deadline; forwarded notices are kept whole,
 * since at school the forward (a counsellor passing on a department notice) is the message.
 */
object MailText {
    /** About what an AI judge needs; also bounds what an AI or Jev request sends. */
    const val LIMIT = 5000

    private val REPLY_SUBJECT = Regex("^(?:\\[[^]]{0,30}]\\s*|【[^】]{0,30}】\\s*)*(?:re|回复|答复)\\s*[:：]", RegexOption.IGNORE_CASE)
    private val SUBJECT_PREFIX = Regex("^(?:\\s*(?:re|fw|fwd|回复|答复|转发)\\s*[:：]\\s*)+", RegexOption.IGNORE_CASE)
    private val ORIGINAL = Regex("^-{2,}\\s*(?:原始邮件|original message|original)\\s*-{2,}$", RegexOption.IGNORE_CASE)
    private val FORWARD = Regex("^-{2,}\\s*(?:forwarded message|转发邮件信息|转发的邮件|转发邮件)\\s*-*$", RegexOption.IGNORE_CASE)
    private val WROTE = Regex("^(?:在\\s?.{1,120}写道\\s*[:：]?|on\\s.{1,200}\\swrote:)$", RegexOption.IGNORE_CASE)
    private val HEADER_LINE = Regex("^(?:发件人|发送时间|收件人|抄送|from|sent|to|cc|date)\\s*[:：]", RegexOption.IGNORE_CASE)
    private val SENT_FROM = Regex("^(?:发自我的\\S{0,20}|来自\\S{0,20}(?:邮箱|邮件)\\S{0,10}|sent from my \\S.{0,30})$", RegexOption.IGNORE_CASE)

    /** The subject on the first line, where it can become a task title, then the body. */
    fun forTriage(message: MailMessage, limit: Int = LIMIT): String =
        bound(listOf(subject(message.subject), message.body).filter { it.isNotBlank() }.joinToString("\n"), limit)

    /** "Re: 转发：期中考试安排" → "期中考试安排". */
    fun subject(subject: String): String = subject.replace(SUBJECT_PREFIX, "").trim()

    fun isReply(subject: String): Boolean = REPLY_SUBJECT.containsMatchIn(subject.trim())

    /** One decoded body part as readable text, without reply history, forward headers or "sent from" lines. */
    fun body(raw: String, html: Boolean, subject: String, limit: Int = LIMIT): String {
        val reply = isReply(subject)
        val text = if (html) fromHtml(raw, dropQuotes = reply) else raw
        return bound(clean(text, reply), limit)
    }

    internal fun clean(text: String, reply: Boolean): String {
        val kept = ArrayList<String>()
        for (raw in text.replace("\r\n", "\n").replace('\r', '\n').split('\n')) {
            // The conventional signature delimiter is "-- " with its trailing space.
            if (raw == "-- ") break
            val line = raw.replace(' ', ' ').replace(Regex("[\\t ]+"), " ").trim()
            if (WROTE.matches(line)) break
            if (ORIGINAL.matches(line)) {
                if (reply) break
                continue
            }
            if (line.startsWith(">") || FORWARD.matches(line) || HEADER_LINE.containsMatchIn(line) || SENT_FROM.matches(line)) continue
            kept += line
        }
        return kept.joinToString("\n").replace(Regex("\n{3,}"), "\n\n").trim()
    }

    /** Strips markup without fetching anything; block elements become line breaks. */
    internal fun fromHtml(html: String, dropQuotes: Boolean): String {
        var text = html.replace(Regex("(?is)<!--.*?-->|<(head|script|style|title)\\b[^>]*>.*?</\\1\\s*>"), "")
        if (dropQuotes) {
            // Mail clients put the quoted original into blockquotes; remove the innermost first.
            val innermost = Regex("(?is)<blockquote\\b[^>]*>(?:(?!<blockquote\\b).)*?</blockquote\\s*>")
            var previous: String
            do {
                previous = text
                text = text.replace(innermost, "\n")
            } while (text != previous)
        }
        text = text.replace(Regex("(?i)<br\\b[^>]*>|</?(?:p|div|li|tr|h[1-6]|table|ul|ol|blockquote)\\b[^>]*>"), "\n")
            .replace(Regex("(?i)</t[dh]\\s*>"), " ")
            .replace(Regex("<[^>]*>"), "")
        return decodeEntities(text)
    }

    private fun decodeEntities(text: String): String = Regex("&(#(?:x|X)[0-9a-fA-F]+|#[0-9]+|[a-zA-Z]+);").replace(text) { match ->
        val entity = match.groupValues[1]
        val codePoint = when {
            entity.startsWith("#x", ignoreCase = true) -> entity.substring(2).toIntOrNull(16)
            entity.startsWith('#') -> entity.substring(1).toIntOrNull()
            else -> null
        }
        if (codePoint != null && Character.isValidCodePoint(codePoint) && codePoint !in 0xD800..0xDFFF) {
            String(Character.toChars(codePoint))
        } else ENTITIES[entity] ?: match.value
    }

    private val ENTITIES = mapOf(
        "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'",
        "nbsp" to " ", "ensp" to " ", "emsp" to " ", "thinsp" to " ",
        "ndash" to "–", "mdash" to "—", "hellip" to "…", "lsquo" to "‘", "rsquo" to "’",
        "ldquo" to "“", "rdquo" to "”", "bull" to "•", "middot" to "·", "times" to "×",
    )

    internal fun bound(text: String, limit: Int): String {
        if (text.length <= limit) return text
        var end = limit - 1
        if (end > 0 && Character.isHighSurrogate(text[end - 1])) end--
        return text.substring(0, end) + "…"
    }
}

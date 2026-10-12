package cn.edu.ustc.scheduler.campus

import cn.edu.ustc.scheduler.RuleParser
import org.json.JSONObject
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId

/** Extract only dated requests from TAM messages, using their publication date as context. */
object TamNoticeParser {
    fun parse(kind: String, records: List<JSONObject>): List<TamWorkItem> {
        val timestampField = when (kind) {
            "notification" -> "createDateTime"
            "notice" -> "sendDateTime"
            else -> return emptyList()
        }
        val result = LinkedHashMap<String, TamWorkItem>()
        // RuleParser works in the device's local zone. Encode the school's wall-clock date in
        // that same zone, so “明天” remains relative to the publication day even while abroad.
        val parserZone = ZoneId.systemDefault()
        // Each source record keeps its own identity, including when another identical notice
        // disappears from the unread list. Only duplicate tasks within that record are merged.
        for (record in records.sortedBy { it.optStringOrNull("id").orEmpty() }) {
            val id = record.optStringOrNull("id") ?: continue
            val publishedText = record.optStringOrNull(timestampField) ?: continue
            val published = publicationTime(publishedText) ?: continue
            val title = plain(record.optStringOrNull("title").orEmpty())
            val body = plain(record.optStringOrNull("content").orEmpty())
            val text = listOf(title, body).filter { it.isNotBlank() }.distinct().joinToString("\n")
            if (text.isBlank()) continue
            val timestamp = published.atZone(parserZone).toInstant().toEpochMilli()
            val tasks = RuleParser.extract(text, "助教管理", timestamp)
                .filter { !it.completed && it.dueAt > 0 }
                .distinctBy { canonical(it.title) to it.dueAt }
                .sortedWith(compareBy({ canonical(it.title) }, { it.dueAt }))
            val occurrences = HashMap<String, Int>()
            for (task in tasks) {
                // RuleParser removes date/time expressions from the title. A changed deadline
                // therefore updates the same task. Multiple same-title dates remain separate,
                // with an occurrence order independent of the notice's paragraph ordering.
                val semanticTitle = canonical(task.title)
                val ordinal = occurrences.getOrDefault(semanticTitle, 0) + 1
                occurrences[semanticTitle] = ordinal
                val itemId = "tam:$kind:$id:${digest(semanticTitle)}:$ordinal"
                result[itemId] = TamWorkItem(
                    id = itemId,
                    title = task.title,
                    detail = buildString {
                        append("发布时间：").append(publishedText)
                        append("\n通知原文：\n").append(text)
                        append("\n识别依据：").append(task.originalText)
                        if (task.notes.isNotBlank()) append("\n解析说明：").append(task.notes)
                    },
                    due = Instant.ofEpochMilli(task.dueAt).atZone(parserZone).toLocalDateTime(),
                    done = false,
                    // infoUrl can contain session parameters; never persist or follow it here.
                    url = TamClient.HOME_URL,
                )
            }
        }
        return result.values.toList()
    }

    private fun publicationTime(value: String): LocalDateTime? {
        val normalized = value.trim().replace(' ', 'T')
        return runCatching { LocalDateTime.parse(normalized) }.getOrNull()
            ?: runCatching {
                OffsetDateTime.parse(normalized).atZoneSameInstant(ZoneId.of("Asia/Shanghai")).toLocalDateTime()
            }.getOrNull()
    }

    private fun canonical(text: String) = text.replace(Regex("\\s+"), " ").trim()

    private fun digest(text: String): String = MessageDigest.getInstance("SHA-256")
        .digest(text.toByteArray(Charsets.UTF_8)).take(12).joinToString("") { "%02x".format(it) }

    /** Strip markup without fetching linked resources; leave the decoded notice text readable. */
    private fun plain(html: String): String {
        val stripped = html.replace(Regex("(?is)<!--.*?-->|<(script|style)\\b[^>]*>.*?</\\1\\s*>"), "")
            .replace(Regex("(?i)<br\\b[^>]*>|</(?:p|div|li|tr|h[1-6])\\s*>"), "\n")
            .replace(Regex("<[^>]*>"), "")
        return Regex("&(#(?:x|X)[0-9a-fA-F]+|#[0-9]+|[a-zA-Z]+);").replace(stripped) { match ->
            val entity = match.groupValues[1]
            val codePoint = when {
                entity.startsWith("#x", ignoreCase = true) -> entity.substring(2).toIntOrNull(16)
                entity.startsWith('#') -> entity.substring(1).toIntOrNull()
                else -> null
            }
            if (codePoint != null && Character.isValidCodePoint(codePoint) && codePoint !in 0xD800..0xDFFF) {
                String(Character.toChars(codePoint))
            } else entities[entity] ?: match.value
        }.replace('\u00a0', ' ').replace(Regex("[\\t ]+"), " ")
            .replace(Regex(" *\n *"), "\n").replace(Regex("\n{3,}"), "\n\n").trim()
    }

    private val entities = mapOf(
        "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'",
        "nbsp" to " ", "ensp" to " ", "emsp" to " ", "thinsp" to " ",
        "ndash" to "–", "mdash" to "—", "hellip" to "…", "lsquo" to "‘", "rsquo" to "’",
        "ldquo" to "“", "rdquo" to "”", "bull" to "•",
    )
}

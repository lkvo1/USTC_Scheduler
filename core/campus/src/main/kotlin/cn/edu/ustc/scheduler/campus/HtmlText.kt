package cn.edu.ustc.scheduler.campus

/** Readable text from the small HTML fragments campus systems put into notices and assignments. */
internal object HtmlText {
    /** Strip markup without fetching linked resources; keep paragraph breaks and decode entities. */
    fun plain(html: String): String {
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
        }.replace(' ', ' ').replace(Regex("[\\t ]+"), " ")
            .replace(Regex(" *\n *"), "\n").replace(Regex("\n{3,}"), "\n\n").trim()
    }

    private val entities = mapOf(
        "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'",
        "nbsp" to " ", "ensp" to " ", "emsp" to " ", "thinsp" to " ",
        "ndash" to "–", "mdash" to "—", "hellip" to "…", "lsquo" to "‘", "rsquo" to "’",
        "ldquo" to "“", "rdquo" to "”", "bull" to "•",
    )
}

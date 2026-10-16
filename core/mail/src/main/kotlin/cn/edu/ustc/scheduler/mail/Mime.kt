package cn.edu.ustc.scheduler.mail

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.Base64

/** The body part worth reading: a text/plain or text/html leaf that is not an attachment. */
internal data class TextPart(val section: String, val html: Boolean, val charset: String?, val encoding: String)

/** MIME decoding for what an IMAP server hands back: header words, transfer encodings, charsets. */
internal object Mime {
    private val GB18030: Charset = Charset.forName("GB18030")
    private val GB_ALIASES = setOf("gb2312", "gbk", "x-gbk", "cp936", "ms936", "gb_2312-80", "euc-cn", "x-euc-cn")
    private val ENCODED_WORD = Regex("=\\?([^?\\s]+)\\?([BbQq])\\?([^?\\s]*)\\?=")

    /**
     * Bytes in a declared charset. GBK and GB2312 are read as GB18030, a superset Chinese mail
     * clients often need; US-ASCII and unknown names fall back to [decodeBytes].
     */
    fun text(bytes: ByteArray, charset: String?): String = charset(charset)?.let { String(bytes, it) } ?: decodeBytes(bytes)

    /**
     * Undeclared 8-bit text: UTF-8 when it is valid UTF-8, otherwise GB18030. Short GBK text can
     * also be valid UTF-8 (GBK "通知" decodes to a combining mark and a Hebrew accent), so UTF-8
     * that only yields non-Latin characters below U+0800 is read as GB18030 when that gives Chinese.
     */
    fun decodeBytes(bytes: ByteArray): String {
        val utf8 = try {
            StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: CharacterCodingException) {
            return String(bytes, GB18030)
        }
        val nonAscii = utf8.filter { it.code >= 0x80 }
        if (nonAscii.isEmpty() || nonAscii.any { it.code >= 0x800 } || nonAscii.none { it.code >= 0x300 }) return utf8
        val gb = String(bytes, GB18030)
        return if (gb.filter { it.code >= 0x80 }.all(::isChinese)) gb else utf8
    }

    private fun isChinese(c: Char): Boolean =
        Character.UnicodeScript.of(c.code) == Character.UnicodeScript.HAN || c in '　'..'〿' || c in '＀'..'￯'

    fun charset(name: String?): Charset? {
        val key = name?.trim()?.trim('"')?.substringBefore('*')?.lowercase()
        if (key.isNullOrEmpty() || key == "us-ascii" || key == "ascii") return null
        if (key in GB_ALIASES) return GB18030
        return runCatching { Charset.forName(key) }.getOrNull()
    }

    /**
     * Decodes RFC 2047 encoded words (`=?GBK?B?...?=`). Whitespace between two encoded words is
     * dropped, and consecutive words in one charset are joined as bytes first, because mail
     * clients split multibyte characters across words.
     */
    fun decodeHeader(value: String): String {
        if (!value.contains("=?")) return value
        val out = StringBuilder()
        val pending = ByteArrayOutputStream()
        var pendingCharset: String? = null
        fun flush() {
            if (pendingCharset != null) out.append(text(pending.toByteArray(), pendingCharset))
            pending.reset()
            pendingCharset = null
        }
        var last = 0
        for (match in ENCODED_WORD.findAll(value)) {
            val gap = value.substring(last, match.range.first)
            if (pendingCharset == null || gap.isNotBlank()) {
                flush()
                out.append(gap)
            }
            val (charset, encoding, payload) = match.destructured
            val bytes = payload.toByteArray(StandardCharsets.US_ASCII)
            val decoded = if (encoding.equals("B", ignoreCase = true)) base64(bytes) else quotedPrintable(bytes, underscoreIsSpace = true)
            if (pendingCharset != null && !pendingCharset.equals(charset, ignoreCase = true)) flush()
            pendingCharset = charset
            pending.write(decoded)
            last = match.range.last + 1
        }
        flush()
        out.append(value.substring(last))
        return out.toString()
    }

    /** One body part's bytes as text, after undoing its Content-Transfer-Encoding. */
    fun decodeBody(bytes: ByteArray, encoding: String, charset: String?): String {
        val raw = when (encoding.lowercase()) {
            "base64" -> base64(bytes)
            "quoted-printable" -> quotedPrintable(bytes)
            else -> bytes
        }
        return text(raw, charset)
    }

    /** Lenient: skips line breaks and stray characters, and decodes a body cut off by a partial fetch. */
    fun base64(bytes: ByteArray): ByteArray {
        val clean = StringBuilder(bytes.size)
        for (b in bytes) {
            val c = (b.toInt() and 0xff).toChar()
            if (c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c == '+' || c == '/') clean.append(c)
        }
        if (clean.length % 4 == 1) clean.setLength(clean.length - 1)
        while (clean.length % 4 != 0) clean.append('=')
        return runCatching { Base64.getDecoder().decode(clean.toString()) }.getOrDefault(ByteArray(0))
    }

    fun quotedPrintable(bytes: ByteArray, underscoreIsSpace: Boolean = false): ByteArray {
        val out = ByteArrayOutputStream(bytes.size)
        var i = 0
        while (i < bytes.size) {
            val b = bytes[i].toInt() and 0xff
            if (b == '='.code) {
                val high = hex(bytes.getOrNull(i + 1))
                val low = hex(bytes.getOrNull(i + 2))
                if (high >= 0 && low >= 0) {
                    out.write(high * 16 + low)
                    i += 3
                    continue
                }
                // A soft line break (`=` before the line end, possibly with trailing blanks) joins lines.
                var j = i + 1
                while (j < bytes.size && (bytes[j] == ' '.code.toByte() || bytes[j] == '\t'.code.toByte())) j++
                if (j < bytes.size && bytes[j] == '\r'.code.toByte()) j++
                if (j >= bytes.size || bytes[j] == '\n'.code.toByte()) {
                    i = j + 1
                    continue
                }
                out.write(b)
                i++
            } else {
                out.write(if (underscoreIsSpace && b == '_'.code) ' '.code else b)
                i++
            }
        }
        return out.toByteArray()
    }

    private fun hex(b: Byte?): Int = when (val c = b?.toInt()?.toChar()) {
        null -> -1
        in '0'..'9' -> c - '0'
        in 'A'..'F' -> c - 'A' + 10
        in 'a'..'f' -> c - 'a' + 10
        else -> -1
    }

    /**
     * Walks a BODYSTRUCTURE and picks the part to read: the first text/plain leaf, else the first
     * text/html one. Attachments (a disposition of `attachment` or a file name) and attached
     * messages are skipped, so their bytes are never downloaded.
     */
    fun pickText(structure: Imap): TextPart? {
        val parts = ArrayList<TextPart>()
        collect(structure, "", parts, 0)
        return parts.firstOrNull { !it.html } ?: parts.firstOrNull()
    }

    private fun collect(node: Imap, section: String, out: MutableList<TextPart>, depth: Int) {
        val items = node.items() ?: return
        if (depth > 16) return
        if (items.firstOrNull() is Imap.Lst) {
            // multipart: (child)(child)... "SUBTYPE" ...; children are numbered 1, 2, … within this section.
            items.takeWhile { it is Imap.Lst }.forEachIndexed { index, child ->
                collect(child, if (section.isEmpty()) "${index + 1}" else "$section.${index + 1}", out, depth + 1)
            }
            return
        }
        val type = items.getOrNull(0).string()?.lowercase()
        val subtype = items.getOrNull(1).string()?.lowercase()
        if (type != "text" || (subtype != "plain" && subtype != "html")) return
        val params = pairs(items.getOrNull(2))
        // body-type-text: type subtype params id description encoding size lines [md5 disposition ...]
        val disposition = items.getOrNull(9).items()?.firstOrNull().string()?.lowercase()
        if (disposition == "attachment" || "name" in params) return
        out += TextPart(
            section = section.ifEmpty { "1" },
            html = subtype == "html",
            charset = params["charset"],
            encoding = items.getOrNull(5).string()?.lowercase() ?: "7bit",
        )
    }

    private fun pairs(value: Imap?): Map<String, String> {
        val items = value.items() ?: return emptyMap()
        val result = HashMap<String, String>()
        for (i in 0 until items.size - 1 step 2) {
            val key = items[i].string()?.lowercase() ?: continue
            result[key] = items[i + 1].string().orEmpty()
        }
        return result
    }
}

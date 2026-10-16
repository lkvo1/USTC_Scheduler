package cn.edu.ustc.scheduler.mail

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.net.Socket
import java.nio.charset.StandardCharsets

/** Transport failures and unexpected server replies; messages never contain the password. */
open class MailException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * The server refused the address and password. USTC has blocked client logins from an address
 * after repeated failures, so callers must not retry with the same password on their own.
 */
class MailAuthException(serverText: String) : MailException("邮箱拒绝登录（${serverText.take(80).ifBlank { "无说明" }}）")

/** One parsed IMAP value. Strings keep their raw bytes, since headers may carry unencoded 8-bit text. */
internal sealed class Imap {
    data class Atom(val value: String) : Imap()
    class Str(val bytes: ByteArray) : Imap()
    data object Nil : Imap()
    data class Lst(val items: List<Imap>) : Imap()
}

/** An atom or string as text (8-bit strings as UTF-8, else GB18030); NIL and lists as null. */
internal fun Imap?.string(): String? = when (this) {
    is Imap.Atom -> value
    is Imap.Str -> Mime.decodeBytes(bytes)
    else -> null
}

internal fun Imap?.items(): List<Imap>? = (this as? Imap.Lst)?.items

internal class ImapResponse(
    /** "*" for untagged responses, "+" for a continuation request, otherwise the command's tag. */
    val tag: String,
    /** OK, NO, BAD, BYE or PREAUTH for status responses; null for data such as `* 3 FETCH (...)`. */
    val status: String?,
    /** Free text of a status or continuation response, including a leading `[CODE ...]`. */
    val text: String,
    /** The values of a data response, starting with its first word (`SEARCH`, `3`, `CAPABILITY`). */
    val values: List<Imap>,
) {
    /** The bracketed response code, e.g. `UIDVALIDITY 1700000000`. */
    val code: String? get() = if (text.startsWith("[") && text.indexOf(']') > 0) text.substring(1, text.indexOf(']')) else null
}

/** Reads IMAP responses straight from the stream, including `{n}` literals of raw bytes. */
internal class ImapReader(input: InputStream) {
    private val input = input as? BufferedInputStream ?: BufferedInputStream(input)
    private var peeked = NONE

    fun read(): ImapResponse {
        val tag = word()
        if (tag.isEmpty()) throw MailException("邮箱服务器返回了无法解析的内容")
        if (tag == "+") return ImapResponse(tag, null, if (peek() == SP) restOfLine() else endLine(""), emptyList())
        if (next() != SP) throw MailException("邮箱服务器返回了无法解析的内容")
        val first = word()
        val upper = first.uppercase()
        if (upper in STATUS) {
            // Status text is free-form and may hold unbalanced brackets or quotes, so it is not tokenized.
            val text = if (peek() == SP) restOfLine() else endLine("")
            return ImapResponse(tag, upper, text, emptyList())
        }
        val values = arrayListOf<Imap>(Imap.Atom(first))
        while (true) {
            when (peek()) {
                SP -> next()
                CR, LF -> return ImapResponse(tag, null, endLine(""), values)
                EOF -> throw MailException("邮箱服务器断开了连接")
                else -> values += value(0)
            }
        }
    }

    private fun value(depth: Int): Imap = when (peek()) {
        '('.code -> {
            next()
            list(depth + 1)
        }
        '"'.code -> {
            next()
            quoted()
        }
        '{'.code -> literal()
        else -> atom().let { if (it.equals("NIL", ignoreCase = true)) Imap.Nil else Imap.Atom(it) }
    }

    private fun list(depth: Int): Imap.Lst {
        if (depth > MAX_DEPTH) throw MailException("邮箱服务器返回的结构嵌套过深")
        val items = ArrayList<Imap>()
        while (true) {
            when (peek()) {
                ')'.code -> {
                    next()
                    return Imap.Lst(items)
                }
                SP -> next()
                CR, LF, EOF -> throw MailException("邮箱服务器返回了不完整的列表")
                else -> items += value(depth)
            }
        }
    }

    private fun quoted(): Imap.Str {
        val out = ByteArrayOutputStream()
        while (true) {
            when (val c = next()) {
                '"'.code -> return Imap.Str(out.toByteArray())
                '\\'.code -> out.write(next().also { if (it == EOF) throw MailException("邮箱服务器断开了连接") })
                CR, LF, EOF -> throw MailException("邮箱服务器返回了不完整的字符串")
                else -> out.write(c)
            }
            if (out.size() > MAX_TOKEN) throw MailException("邮箱服务器返回的内容过长")
        }
    }

    private fun literal(): Imap.Str {
        next()
        val digits = StringBuilder()
        while (true) {
            val c = next()
            if (c == '}'.code) break
            if (c in '0'.code..'9'.code && digits.length < 10) digits.append(c.toChar())
            else if (c != '+'.code) throw MailException("邮箱服务器返回了无法解析的长度")
        }
        endLine("")
        val size = digits.toString().toLongOrNull() ?: throw MailException("邮箱服务器返回了无法解析的长度")
        if (size > MAX_LITERAL) throw MailException("邮件内容过大")
        val bytes = ByteArray(size.toInt())
        var read = 0
        // endLine consumed the line feed through next(), so no byte is held back in `peeked`.
        while (read < bytes.size) {
            val n = input.read(bytes, read, bytes.size - read)
            if (n < 0) throw MailException("邮箱服务器断开了连接")
            read += n
        }
        return Imap.Str(bytes)
    }

    /** Atoms may contain a bracketed section with spaces, as in `BODY[HEADER.FIELDS (DATE)]`. */
    private fun atom(): String {
        val out = StringBuilder()
        var brackets = 0
        while (true) {
            val c = peek()
            if (c == EOF || c == CR || c == LF) break
            if (brackets == 0 && (c == SP || c == '('.code || c == ')'.code)) break
            next()
            if (c == '['.code) brackets++ else if (c == ']'.code && brackets > 0) brackets--
            out.append(c.toChar())
            if (out.length > MAX_TOKEN) throw MailException("邮箱服务器返回的内容过长")
        }
        if (out.isEmpty()) throw MailException("邮箱服务器返回了无法解析的内容")
        return out.toString()
    }

    /** The tag or first word of a response, up to the next space or line end. */
    private fun word(): String {
        val out = StringBuilder()
        while (true) {
            val c = peek()
            if (c == SP || c == CR || c == LF) break
            if (c == EOF) {
                if (out.isEmpty()) throw MailException("邮箱服务器断开了连接")
                break
            }
            next()
            out.append(c.toChar())
            if (out.length > MAX_TOKEN) throw MailException("邮箱服务器返回的内容过长")
        }
        return out.toString()
    }

    private fun restOfLine(): String {
        next()
        val out = ByteArrayOutputStream()
        while (true) {
            when (val c = next()) {
                LF, EOF -> break
                CR -> if (peek() == LF) { next(); break } else out.write(c)
                else -> out.write(c)
            }
            if (out.size() > MAX_TOKEN) throw MailException("邮箱服务器返回的内容过长")
        }
        return String(out.toByteArray(), StandardCharsets.UTF_8).trim()
    }

    private fun endLine(result: String): String {
        if (peek() == CR) next()
        if (next() != LF) throw MailException("邮箱服务器返回了无法解析的内容")
        return result
    }

    private fun peek(): Int {
        if (peeked == NONE) peeked = input.read()
        return peeked
    }

    private fun next(): Int {
        val c = peek()
        peeked = NONE
        return c
    }

    private companion object {
        const val NONE = -2
        const val EOF = -1
        const val SP = ' '.code
        const val CR = '\r'.code
        const val LF = '\n'.code
        const val MAX_DEPTH = 64
        const val MAX_TOKEN = 1 shl 20
        const val MAX_LITERAL = 4L shl 20
        val STATUS = setOf("OK", "NO", "BAD", "BYE", "PREAUTH")
    }
}

/** A string sent as an IMAP literal, for values a quoted string cannot carry. */
internal class Literal(val bytes: ByteArray)

/** How a command ended, with the untagged responses that arrived before its tagged reply. */
internal class Completion(val status: String, val text: String, val untagged: List<ImapResponse>) {
    val ok: Boolean get() = status == "OK"

    fun require(what: String): Completion {
        if (!ok) throw MailException("$what 失败（${text.take(80).ifBlank { status }}）")
        return this
    }
}

/** One connection; commands run one at a time. Closing it logs out on a best-effort basis. */
internal class ImapSession(private val socket: Socket) : Closeable {
    private val reader = ImapReader(socket.getInputStream())
    private val out = BufferedOutputStream(socket.getOutputStream())
    private var counter = 0
    private var loggedOut = false

    var capabilities: Set<String> = emptySet()
        private set

    fun greeting() {
        val hello = reader.read()
        if (hello.tag != "*" || (hello.status != "OK" && hello.status != "PREAUTH")) {
            throw MailException("邮箱服务器拒绝连接（${hello.text.take(80)}）")
        }
        hello.code?.let(::readCapabilities)
    }

    fun capability() {
        run("CAPABILITY").require("读取服务器能力").untagged
            .firstOrNull { it.values.firstOrNull().string().equals("CAPABILITY", ignoreCase = true) }
            ?.let { response -> capabilities = response.values.drop(1).mapNotNull { it.string()?.uppercase() }.toSet() }
    }

    /** Sends one command made of raw text and [Literal]s, then reads up to its tagged reply. */
    fun run(vararg parts: Any): Completion {
        val tag = "A" + (++counter).toString().padStart(3, '0')
        val untagged = ArrayList<ImapResponse>()
        out.write("$tag ".toByteArray(StandardCharsets.US_ASCII))
        for (part in parts) {
            when (part) {
                is String -> out.write(part.toByteArray(StandardCharsets.UTF_8))
                is Literal -> {
                    out.write("{${part.bytes.size}}\r\n".toByteArray(StandardCharsets.US_ASCII))
                    out.flush()
                    while (true) {
                        val response = reader.read()
                        if (response.tag == "+") break
                        if (response.tag == tag) return Completion(response.status ?: "BAD", response.text, untagged)
                        untagged += response
                    }
                    out.write(part.bytes)
                }
                else -> throw IllegalArgumentException("unsupported command part")
            }
        }
        out.write(CRLF)
        out.flush()
        while (true) {
            val response = reader.read()
            when (response.tag) {
                tag -> return Completion(response.status ?: "BAD", response.text, untagged)
                "+" -> throw MailException("邮箱服务器意外地要求继续输入")
                else -> untagged += response
            }
        }
    }

    fun logout() {
        if (loggedOut) return
        loggedOut = true
        runCatching { run("LOGOUT") }
    }

    override fun close() {
        try {
            logout()
        } finally {
            socket.close()
        }
    }

    private fun readCapabilities(code: String) {
        val words = code.split(' ').filter { it.isNotBlank() }
        if (words.firstOrNull().equals("CAPABILITY", ignoreCase = true)) capabilities = words.drop(1).map { it.uppercase() }.toSet()
    }

    companion object {
        private val CRLF = "\r\n".toByteArray(StandardCharsets.US_ASCII)

        /** A quoted string when the value is printable ASCII, otherwise a literal of its UTF-8 bytes. */
        fun astring(value: String): Any =
            if (value.all { it in ' '..'~' }) "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
            else Literal(value.toByteArray(StandardCharsets.UTF_8))
    }
}

package cn.edu.ustc.scheduler.mail

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** One synthetic message. [envelope] and [structure] are raw IMAP syntax; [parts] maps sections to stored bytes. */
class FakeMail(
    val uid: Long,
    val arrived: LocalDate,
    val envelope: String,
    val structure: String,
    val parts: Map<String, ByteArray>,
    val internalDate: String = "15-Oct-2026 10:00:00 +0800",
)

/**
 * A plain-TCP IMAP server that answers the way mail.ustc.edu.cn (Coremail) did when probed on
 * 2026-10-15: same greeting, CAPABILITY list and LOGIN failure text. It understands only the
 * commands MailClient sends, and records every command with the password masked.
 */
class FakeImapServer(
    var user: String = "pb21000000@mail.ustc.edu.cn",
    var password: String = "abcdEFGHijklMNOP",
    var uidValidity: Long = 1_700_000_000,
) : AutoCloseable {
    private val server = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
    val port: Int get() = server.localPort
    val commands = CopyOnWriteArrayList<String>()
    val messages = CopyOnWriteArrayList<FakeMail>()
    /** Password bytes as received, to check that non-ASCII passwords arrive intact. */
    val passwords = CopyOnWriteArrayList<String>()

    init {
        thread(isDaemon = true, name = "fake-imap") {
            while (!server.isClosed) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                thread(isDaemon = true) { socket.use { runCatching { session(it) } } }
            }
        }
    }

    fun connect(host: String, port: Int): Socket = Socket(InetAddress.getLoopbackAddress(), this.port)

    override fun close() = server.close()

    private fun session(socket: Socket) {
        val input = BufferedInputStream(socket.getInputStream())
        val out = socket.getOutputStream()
        var loggedIn = false
        out.send("* OK Coremail System IMap Server Ready(test)")
        while (true) {
            val (line, literals) = readCommand(input, out) ?: return
            val tag = line.substringBefore(' ')
            val rest = line.substringAfter(' ', "")
            val name = rest.substringBefore(' ').uppercase()
            commands += if (name == "LOGIN") "$tag LOGIN ***" else line
            when {
                name == "CAPABILITY" -> {
                    out.send("* CAPABILITY IMAP4rev1 XLIST SPECIAL-USE ID LITERAL+ STARTTLS APPENDLIMIT=20971520 UIDPLUS")
                    out.send("$tag OK CAPABILITY completed")
                }
                name == "ID" -> {
                    out.send("* ID (\"name\" \"Coremail Imap\" \"vendor\" \"Mailtech\" \"TransID\" \"test\")")
                    out.send("$tag OK ID completed")
                }
                name == "LOGIN" -> {
                    val args = astrings(rest.substringAfter(' '), literals)
                    passwords += args.getOrNull(1).orEmpty()
                    if (args == listOf(user, password)) {
                        loggedIn = true
                        out.send("$tag OK LOGIN completed")
                    } else out.send("$tag NO LOGIN Login error or password error")
                }
                !loggedIn && name != "LOGOUT" -> out.send("$tag BAD Please login first")
                name == "EXAMINE" || name == "SELECT" -> {
                    out.send("* ${messages.size} EXISTS")
                    out.send("* 0 RECENT")
                    out.send("* OK [UIDVALIDITY $uidValidity] UID validity status")
                    out.send("* OK [UIDNEXT ${(messages.maxOfOrNull { it.uid } ?: 0) + 1}] Predicted next UID")
                    out.send("$tag OK [READ-ONLY] $name completed")
                }
                rest.uppercase().startsWith("UID SEARCH") -> {
                    out.send("* SEARCH " + search(rest.substringAfter("SEARCH ").trim()).joinToString(" "))
                    out.send("$tag OK SEARCH completed")
                }
                rest.uppercase().startsWith("UID FETCH") -> {
                    fetch(rest.substringAfter("FETCH ").trim(), out)
                    out.send("$tag OK FETCH completed")
                }
                name == "LOGOUT" -> {
                    out.send("* BYE IMAP4rev1 Server logging out")
                    out.send("$tag OK LOGOUT completed")
                    return
                }
                else -> out.send("$tag BAD Unknown command")
            }
        }
    }

    private fun search(criteria: String): List<Long> {
        val sorted = messages.sortedBy { it.uid }
        if (criteria.uppercase().startsWith("UID ")) {
            val from = criteria.substringAfter(' ').substringBefore(':').toLong()
            val matches = sorted.filter { it.uid >= from }.map { it.uid }
            // RFC 3501: "n:*" includes the highest UID even when it is below n.
            return matches.ifEmpty { listOfNotNull(sorted.lastOrNull()?.uid) }
        }
        if (criteria.uppercase().startsWith("SINCE ")) {
            val since = LocalDate.parse(criteria.substringAfter(' '), DateTimeFormatter.ofPattern("d-MMM-yyyy", Locale.ENGLISH))
            return sorted.filter { !it.arrived.isBefore(since) }.map { it.uid }
        }
        return emptyList()
    }

    private fun fetch(args: String, out: OutputStream) {
        val uids = args.substringBefore(' ').split(',').map { it.toLong() }.toSet()
        val items = args.substringAfter(' ')
        val sorted = messages.sortedBy { it.uid }
        sorted.forEachIndexed { index, mail ->
            if (mail.uid !in uids) return@forEachIndexed
            val seq = index + 1
            val section = Regex("BODY(?:\\.PEEK)?\\[([0-9.]*)]").find(items)
            if (section == null) {
                out.send("* $seq FETCH (UID ${mail.uid} INTERNALDATE \"${mail.internalDate}\" ENVELOPE ${mail.envelope} BODYSTRUCTURE ${mail.structure})")
            } else {
                val bytes = mail.parts[section.groupValues[1]] ?: ByteArray(0)
                val limit = Regex("<0\\.(\\d+)>").find(items)?.groupValues?.get(1)?.toInt() ?: bytes.size
                val sent = bytes.copyOf(minOf(limit, bytes.size))
                out.write("* $seq FETCH (UID ${mail.uid} BODY[${section.groupValues[1]}]<0> {${sent.size}}\r\n".toByteArray())
                out.write(sent)
                out.send(")")
            }
        }
    }

    /** Reads one command line; `{n}` literals are acknowledged with "+" and returned separately. */
    private fun readCommand(input: InputStream, out: OutputStream): Pair<String, List<ByteArray>>? {
        val line = StringBuilder()
        val literals = ArrayList<ByteArray>()
        while (true) {
            val part = readLine(input) ?: return null
            val literal = Regex("\\{(\\d+)\\+?}$").find(part)
            if (literal == null) {
                line.append(part)
                return line.toString() to literals
            }
            line.append(part.substring(0, literal.range.first)).append("\u0000")
            if (!part.endsWith("+}")) out.send("+ Ready for additional command text")
            val bytes = ByteArray(literal.groupValues[1].toInt())
            var read = 0
            while (read < bytes.size) read += input.read(bytes, read, bytes.size - read).also { if (it < 0) return null }
            literals += bytes
        }
    }

    private fun readLine(input: InputStream): String? {
        val buffer = ByteArrayOutputStream()
        while (true) {
            val c = input.read()
            if (c < 0) return null
            if (c == '\n'.code) break
            if (c != '\r'.code) buffer.write(c)
        }
        return String(buffer.toByteArray(), Charsets.UTF_8)
    }

    /** Quoted strings and literal placeholders (`\u0000`) in order. */
    private fun astrings(text: String, literals: List<ByteArray>): List<String> {
        val result = ArrayList<String>()
        var literal = 0
        var i = 0
        while (i < text.length) {
            when (text[i]) {
                '"' -> {
                    val value = StringBuilder()
                    i++
                    while (i < text.length && text[i] != '"') {
                        if (text[i] == '\\') i++
                        value.append(text[i])
                        i++
                    }
                    result += value.toString()
                }
                '\u0000' -> result += String(literals[literal++], Charsets.UTF_8)
            }
            i++
        }
        return result
    }

    private fun OutputStream.send(line: String) {
        write((line + "\r\n").toByteArray(Charsets.UTF_8))
        flush()
    }
}

package cn.edu.ustc.scheduler.mail

import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * A USTC mailbox. Students sign in as name@mail.ustc.edu.cn and staff as name@ustc.edu.cn; the
 * password is the 16-character client password from the web mail's 设置 → 安全设置 → 客户端专用密码.
 */
class MailAccount(
    val address: String,
    val password: String,
    val host: String = DEFAULT_HOST,
    val port: Int = DEFAULT_PORT,
) {
    override fun toString(): String = "MailAccount($address, $host:$port)"

    companion object {
        const val DEFAULT_HOST = "mail.ustc.edu.cn"
        const val DEFAULT_PORT = 993
        private val USTC_ADDRESS = Regex("^[a-z0-9._%+-]+@(?:[a-z0-9-]+\\.)*ustc\\.edu\\.cn$")

        /** "PB21000000" → "pb21000000@mail.ustc.edu.cn"; null for anything outside ustc.edu.cn. */
        fun normalizeAddress(input: String): String? {
            val trimmed = input.trim().lowercase(Locale.ROOT)
            if (trimmed.isEmpty()) return null
            val address = if ('@' in trimmed) trimmed else "$trimmed@mail.ustc.edu.cn"
            return address.takeIf { USTC_ADDRESS.matches(it) }
        }
    }
}

/** Where the previous sync stopped. A new sync asks only for UIDs above [lastUid] in the same [uidValidity]. */
data class MailCursor(val uidValidity: Long = 0, val lastUid: Long = 0)

data class MailMessage(
    val uid: Long,
    /** The Message-ID header, or `uid:<validity>:<uid>` when a message has none. Stable across syncs. */
    val key: String,
    val fromName: String,
    val fromAddress: String,
    val subject: String,
    /** The Date header (else the server's arrival time) in epoch milliseconds. */
    val sentAt: Long,
    /** Cleaned plain text of the body, at most [MailText.LIMIT] characters; empty when there is no text part. */
    val body: String,
) {
    val sender: String get() = fromName.ifBlank { fromAddress }
}

/** One sync's result. [found] counts all new messages; only the newest few come back in [messages]. */
data class MailFetch(val messages: List<MailMessage>, val cursor: MailCursor, val found: Int)

/**
 * Opens implicit-TLS connections (IMAPS on port 993). A plain SSLSocket does not check the host
 * name, so the endpoint identification algorithm is set, and an optional [HostnameVerifier] (on
 * Android, HttpsURLConnection's default) checks again after the handshake.
 */
object TlsConnector {
    private const val CONNECT_TIMEOUT = 15_000
    private const val READ_TIMEOUT = 30_000

    fun connect(host: String, port: Int, verifier: HostnameVerifier? = null): Socket {
        val plain = Socket()
        try {
            plain.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT)
            plain.soTimeout = READ_TIMEOUT
            val socket = (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(plain, host, port, true) as SSLSocket
            socket.sslParameters = socket.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
            socket.startHandshake()
            if (verifier != null && !verifier.verify(host, socket.session)) throw MailException("$host 的证书和地址不符")
            return socket
        } catch (e: Exception) {
            runCatching { plain.close() }
            throw e as? MailException ?: MailException("无法连接 $host（${e.javaClass.simpleName}）", e)
        }
    }
}

/**
 * Reads new mail from the inbox over IMAP without changing anything on the server: the inbox is
 * opened with EXAMINE (read-only) and bodies are fetched with BODY.PEEK, so messages stay unread.
 * Only the chosen text part of each message is downloaded, never attachments.
 */
class MailClient(
    private val connect: (host: String, port: Int) -> Socket = { host, port -> TlsConnector.connect(host, port) },
    private val clientVersion: String = "",
    private val zone: ZoneId = ZoneId.of("Asia/Shanghai"),
) {
    /**
     * New messages since [cursor], newest [limit] at most. Without a usable cursor (first sync, or
     * the server renumbered the inbox) it looks back [lookbackDays] days instead.
     *
     * @throws MailAuthException when the server refuses the password
     * @throws MailException for network failures and unexpected replies
     */
    fun fetch(account: MailAccount, cursor: MailCursor, now: Long, lookbackDays: Int = 7, limit: Int = 30): MailFetch {
        val socket = try {
            connect(account.host, account.port)
        } catch (e: MailException) {
            throw e
        } catch (e: IOException) {
            throw MailException("无法连接 ${account.host}（${e.javaClass.simpleName}）", e)
        }
        return try {
            ImapSession(socket).use { read(it, account, cursor, now, lookbackDays, limit) }
        } catch (e: MailException) {
            throw e
        } catch (e: IOException) {
            throw MailException("读取邮箱失败（${e.javaClass.simpleName}）", e)
        } finally {
            runCatching { socket.close() }
        }
    }

    private fun read(imap: ImapSession, account: MailAccount, cursor: MailCursor, now: Long, lookbackDays: Int, limit: Int): MailFetch {
        imap.greeting()
        if (imap.capabilities.isEmpty()) imap.capability()
        // Some Coremail deployments (163) refuse to open folders for clients that never sent ID.
        if ("ID" in imap.capabilities) {
            imap.run("ID (\"name\" \"USTC Scheduler\" \"version\" \"${clientVersion.filter { it.isLetterOrDigit() || it in ".-" }}\" \"vendor\" \"cn.edu.ustc.scheduler\")")
        }
        val login = imap.run("LOGIN ", ImapSession.astring(account.address), " ", ImapSession.astring(account.password))
        if (login.status == "NO") throw MailAuthException(login.text)
        login.require("登录邮箱")

        val inbox = imap.run("EXAMINE INBOX").require("打开收件箱")
        val validity = inbox.untagged.firstNotNullOfOrNull { response ->
            response.code?.split(' ')?.takeIf { it.size >= 2 && it[0].equals("UIDVALIDITY", ignoreCase = true) }?.get(1)?.toLongOrNull()
        } ?: 0L
        val floor = if (validity == cursor.uidValidity) cursor.lastUid else 0L
        val search = if (validity != 0L && floor > 0) "UID SEARCH UID ${floor + 1}:*" else "UID SEARCH SINCE " + imapDate(now - lookbackDays * DAY)
        // `n:*` always matches the highest UID even when it is below n, hence the filter.
        val uids = searchResults(imap.run(search).require("搜索邮件")).filter { it > floor }.distinct().sorted()
        val chosen = uids.takeLast(limit)
        val messages = if (chosen.isEmpty()) emptyList() else readMessages(imap, chosen, validity, now)
        imap.logout()
        return MailFetch(messages, MailCursor(validity, maxOf(floor, uids.lastOrNull() ?: 0L)), uids.size)
    }

    private fun readMessages(imap: ImapSession, uids: List<Long>, validity: Long, now: Long): List<MailMessage> {
        val meta = imap.run("UID FETCH ${uids.joinToString(",")} (UID INTERNALDATE ENVELOPE BODYSTRUCTURE)").require("读取邮件信息")
        val byUid = meta.untagged.mapNotNull(::fetchItems).mapNotNull { items -> items["UID"].string()?.toLongOrNull()?.let { it to items } }.toMap()
        return uids.mapNotNull { uid ->
            val items = byUid[uid] ?: return@mapNotNull null
            val envelope = items["ENVELOPE"].items().orEmpty()
            val subject = Mime.decodeHeader(envelope.getOrNull(1).string().orEmpty()).trim()
            val from = envelope.getOrNull(2).items()?.firstOrNull().items().orEmpty()
            val mailbox = from.getOrNull(2).string().orEmpty()
            val host = from.getOrNull(3).string().orEmpty()
            val messageId = envelope.getOrNull(9).string().orEmpty().trim()
            val part = items["BODYSTRUCTURE"]?.let(Mime::pickText)
            val raw = part?.let { readPart(imap, uid, it) }.orEmpty()
            MailMessage(
                uid = uid,
                key = messageId.ifEmpty { "uid:$validity:$uid" },
                fromName = Mime.decodeHeader(from.getOrNull(0).string().orEmpty()).trim().trim('"'),
                fromAddress = if (host.isEmpty()) mailbox else "$mailbox@$host",
                subject = subject,
                sentAt = headerDate(envelope.getOrNull(0).string()) ?: internalDate(items["INTERNALDATE"].string()) ?: now,
                body = if (raw.isEmpty()) "" else MailText.body(raw, part?.html == true, subject),
            )
        }
    }

    /** The part's decoded text, at most [MAX_PART_BYTES] of it; empty if the server will not send it. */
    private fun readPart(imap: ImapSession, uid: Long, part: TextPart): String {
        val result = imap.run("UID FETCH $uid (BODY.PEEK[${part.section}]<0.$MAX_PART_BYTES>)")
        if (!result.ok) return ""
        val items = result.untagged.mapNotNull(::fetchItems).firstOrNull { it["UID"].string()?.toLongOrNull() == uid } ?: return ""
        val bytes = (items.entries.firstOrNull { it.key.startsWith("BODY[") }?.value as? Imap.Str)?.bytes ?: return ""
        return Mime.decodeBody(bytes, part.encoding, part.charset)
    }

    /** `* 5 FETCH (UID 42 ENVELOPE (...) ...)` as a map from upper-cased item name to value. */
    private fun fetchItems(response: ImapResponse): Map<String, Imap>? {
        if (response.tag != "*" || response.values.size < 3 || !response.values[1].string().equals("FETCH", ignoreCase = true)) return null
        val list = response.values[2].items() ?: return null
        val items = HashMap<String, Imap>()
        for (i in 0 until list.size - 1 step 2) items[list[i].string()?.uppercase() ?: continue] = list[i + 1]
        return items
    }

    private fun searchResults(completion: Completion): List<Long> = completion.untagged
        .filter { it.values.firstOrNull().string().equals("SEARCH", ignoreCase = true) }
        .flatMap { response -> response.values.drop(1).mapNotNull { it.string()?.toLongOrNull() } }

    private fun imapDate(millis: Long): String =
        DateTimeFormatter.ofPattern("d-MMM-yyyy", Locale.ENGLISH).format(Instant.ofEpochMilli(millis).atZone(zone))

    /** RFC 5322 dates, with comments such as "(CST)" removed. */
    private fun headerDate(value: String?): Long? {
        val cleaned = value?.replace(Regex("\\([^)]*\\)"), " ")?.replace(Regex("\\s+"), " ")?.trim()
        if (cleaned.isNullOrEmpty()) return null
        return runCatching { ZonedDateTime.parse(cleaned, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }.getOrNull()
    }

    /** `15-Oct-2026 10:00:00 +0800`; single-digit days come space-padded. */
    private fun internalDate(value: String?): Long? {
        val cleaned = value?.trim()
        if (cleaned.isNullOrEmpty()) return null
        return runCatching {
            ZonedDateTime.parse(cleaned, DateTimeFormatter.ofPattern("d-MMM-yyyy HH:mm:ss Z", Locale.ENGLISH)).toInstant().toEpochMilli()
        }.getOrNull()
    }

    private companion object {
        const val DAY = 24 * 60 * 60 * 1000L
        const val MAX_PART_BYTES = 256 * 1024
    }
}

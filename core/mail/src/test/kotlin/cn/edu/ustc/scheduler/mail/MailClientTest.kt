package cn.edu.ustc.scheduler.mail

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.nio.charset.Charset
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Base64

class MailClientTest {
    private lateinit var server: FakeImapServer
    private lateinit var client: MailClient
    private val zone = ZoneId.of("Asia/Shanghai")
    private val now = ZonedDateTime.of(2026, 10, 15, 12, 0, 0, 0, zone).toInstant().toEpochMilli()
    private val account get() = MailAccount(server.user, server.password)

    @Before
    fun setUp() {
        server = FakeImapServer()
        client = MailClient(connect = server::connect, clientVersion = "0.8.0", zone = zone)
    }

    @After
    fun tearDown() = server.close()

    @Test
    fun readsNewMailWithoutChangingTheServer() {
        server.messages += noticeMail(uid = 7)
        server.messages += htmlMailWithAttachment(uid = 9)

        val fetch = client.fetch(account, MailCursor(), now)

        assertEquals(2, fetch.found)
        assertEquals(MailCursor(server.uidValidity, 9), fetch.cursor)
        val notice = fetch.messages[0]
        assertEquals("关于期中考试安排的通知", notice.subject)
        assertEquals("教务处", notice.fromName)
        assertEquals("jwc@ustc.edu.cn", notice.fromAddress)
        assertEquals("<notice-7@ustc.edu.cn>", notice.key)
        assertEquals(ZonedDateTime.of(2026, 10, 14, 9, 30, 0, 0, zone).toInstant().toEpochMilli(), notice.sentAt)
        assertEquals("各位同学：\n请于10月20日18:00前提交选课确认表。", notice.body)

        val html = fetch.messages[1]
        assertEquals("Re: 实验报告", html.subject)
        assertEquals("pb21000001@mail.ustc.edu.cn", html.sender)
        assertEquals("uid:${server.uidValidity}:9", html.key)
        assertEquals("请在 10月22日 23:59 前上传实验报告 & 数据", html.body)

        // Read-only: EXAMINE rather than SELECT, BODY.PEEK so nothing is marked read, no attachment bytes.
        assertTrue(server.commands.any { it.endsWith("EXAMINE INBOX") })
        assertFalse(server.commands.any { it.contains("SELECT") })
        val bodyFetches = server.commands.filter { it.contains("BODY") && !it.contains("BODYSTRUCTURE") }
        assertEquals(listOf("BODY.PEEK[1]<0.262144>", "BODY.PEEK[1.2]<0.262144>"), bodyFetches.map { it.substringAfter("(").removeSuffix(")") })
        assertTrue(server.commands.any { it.contains("ID (\"name\" \"USTC Scheduler\" \"version\" \"0.8.0\"") })
        assertTrue(server.commands.any { it.contains("UID SEARCH SINCE 8-Oct-2026") })
        assertTrue(server.commands.last().endsWith("LOGOUT"))
    }

    @Test
    fun laterSyncsAskOnlyForNewerUids() {
        server.messages += noticeMail(uid = 7)
        val first = client.fetch(account, MailCursor(), now)
        server.commands.clear()

        val unchanged = client.fetch(account, first.cursor, now)
        assertTrue(server.commands.any { it.endsWith("UID SEARCH UID 8:*") })
        // The server answers 8:* with UID 7 (the highest); it is not new.
        assertEquals(0, unchanged.found)
        assertTrue(unchanged.messages.isEmpty())
        assertEquals(first.cursor, unchanged.cursor)
        assertFalse(server.commands.any { it.contains("FETCH") })

        server.messages += noticeMail(uid = 12)
        val next = client.fetch(account, unchanged.cursor, now)
        assertEquals(listOf(12L), next.messages.map { it.uid })
        assertEquals(12L, next.cursor.lastUid)
    }

    @Test
    fun renumberedInboxFallsBackToDateSearch() {
        server.messages += noticeMail(uid = 3)
        val fetch = client.fetch(account, MailCursor(uidValidity = 42, lastUid = 900), now)
        assertTrue(server.commands.any { it.contains("UID SEARCH SINCE") })
        assertEquals(listOf(3L), fetch.messages.map { it.uid })
        assertEquals(MailCursor(server.uidValidity, 3), fetch.cursor)
    }

    @Test
    fun keepsOnlyTheNewestMessagesAndOldOnesStayOut() {
        server.messages += noticeMail(uid = 1, arrived = LocalDate.of(2026, 9, 1))
        for (uid in 2L..6L) server.messages += noticeMail(uid = uid)
        val fetch = client.fetch(account, MailCursor(), now, limit = 3)
        assertEquals(5, fetch.found)
        assertEquals(listOf(4L, 5L, 6L), fetch.messages.map { it.uid })
        assertEquals(6L, fetch.cursor.lastUid)
    }

    @Test
    fun wrongPasswordStopsBeforeTheInbox() {
        try {
            client.fetch(MailAccount(server.user, "wrong-password"), MailCursor(), now)
            fail("expected MailAuthException")
        } catch (e: MailAuthException) {
            assertTrue(e.message!!.contains("Login error or password error"))
            assertFalse(e.message!!.contains("wrong-password"))
        }
        assertFalse(server.commands.any { it.contains("EXAMINE") })
        assertTrue(server.commands.any { it.endsWith("LOGIN ***") })
    }

    @Test
    fun nonAsciiPasswordsGoAsLiterals() {
        server.password = "密码\"含引号"
        client.fetch(account, MailCursor(), now)
        assertEquals(listOf("密码\"含引号"), server.passwords)
    }

    @Test
    fun quotedPasswordsAreEscaped() {
        server.password = "a\"b\\c"
        client.fetch(account, MailCursor(), now)
        assertEquals(listOf("a\"b\\c"), server.passwords)
    }

    @Test
    fun unreachableServerIsAMailException() {
        val dead = MailClient(connect = { _, _ -> throw java.net.ConnectException("refused") })
        try {
            dead.fetch(account, MailCursor(), now)
            fail("expected MailException")
        } catch (e: MailException) {
            assertTrue(e.message!!.contains("ConnectException"))
        }
    }

    @Test
    fun addressesAreLimitedToUstc() {
        assertEquals("pb21000000@mail.ustc.edu.cn", MailAccount.normalizeAddress(" PB21000000 "))
        assertEquals("teacher@ustc.edu.cn", MailAccount.normalizeAddress("teacher@ustc.edu.cn"))
        assertNull(MailAccount.normalizeAddress("someone@qq.com"))
        assertNull(MailAccount.normalizeAddress("x@evilustc.edu.cn"))
        assertNull(MailAccount.normalizeAddress(""))
        assertFalse(MailAccount("a@mail.ustc.edu.cn", "secret").toString().contains("secret"))
    }

    /** text/plain in quoted-printable UTF-8; the subject is GBK base64 split mid-character across two words. */
    private fun noticeMail(uid: Long, arrived: LocalDate = LocalDate.of(2026, 10, 14)): FakeMail {
        val subject = "关于期中考试安排的通知".toByteArray(Charset.forName("GBK"))
        val b64 = Base64.getEncoder()
        val words = "=?GBK?B?" + b64.encodeToString(subject.copyOfRange(0, 5)) + "?= =?gbk?B?" + b64.encodeToString(subject.copyOfRange(5, subject.size)) + "?="
        val from = "=?UTF-8?B?" + b64.encodeToString("教务处".toByteArray()) + "?="
        val envelope = "(\"Wed, 14 Oct 2026 09:30:00 +0800 (CST)\" \"$words\" ((\"$from\" NIL \"jwc\" \"ustc.edu.cn\")) NIL NIL " +
            "((NIL NIL \"pb21000000\" \"mail.ustc.edu.cn\")) NIL NIL NIL \"<notice-$uid@ustc.edu.cn>\")"
        val structure = "(\"TEXT\" \"PLAIN\" (\"CHARSET\" \"UTF-8\") NIL NIL \"QUOTED-PRINTABLE\" 120 3 NIL NIL NIL NIL)"
        val body = "各位同学：\r\n请于10月20日18:00前提交选课确认表。\r\n\r\n发自我的iPhone\r\n".toByteArray()
        return FakeMail(uid, arrived, envelope, structure, mapOf("1" to qp(body)))
    }

    /** multipart/mixed(alternative(empty, html), pdf); raw UTF-8 subject in a literal-free quoted string; no Message-ID. */
    private fun htmlMailWithAttachment(uid: Long): FakeMail {
        val envelope = "(\"Wed, 14 Oct 2026 20:00:00 +0800\" \"Re: 实验报告\" ((NIL NIL \"pb21000001\" \"mail.ustc.edu.cn\")) NIL NIL NIL NIL NIL NIL NIL)"
        val structure = "(((\"TEXT\" \"CALENDAR\" (\"CHARSET\" \"UTF-8\") NIL NIL \"7BIT\" 10 1 NIL NIL NIL NIL)" +
            "(\"TEXT\" \"HTML\" (\"CHARSET\" \"GB2312\") NIL NIL \"BASE64\" 300 4 NIL NIL NIL NIL) \"ALTERNATIVE\" (\"BOUNDARY\" \"b1\") NIL NIL)" +
            "(\"APPLICATION\" \"PDF\" (\"NAME\" \"report.pdf\") NIL NIL \"BASE64\" 9000 NIL (\"ATTACHMENT\" (\"FILENAME\" \"report.pdf\")) NIL NIL)" +
            " \"MIXED\" (\"BOUNDARY\" \"b0\") NIL NIL)"
        val html = "<html><head><style>p{}</style></head><body><p>请在 10月22日 23:59 前上传实验报告 &amp; 数据</p>" +
            "<blockquote>在 2026年10月1日 写道：<br>旧作业 10月2日 截止</blockquote></body></html>"
        val encoded = Base64.getMimeEncoder().encode(html.toByteArray(Charset.forName("GB18030")))
        return FakeMail(uid, LocalDate.of(2026, 10, 14), envelope, structure, mapOf("1.2" to encoded, "2" to ByteArray(9000)))
    }

    private fun qp(bytes: ByteArray): ByteArray {
        val out = StringBuilder()
        var column = 0
        for (b in bytes) {
            val v = b.toInt() and 0xff
            val piece = if (v == '\r'.code || v == '\n'.code || (v in 33..126 && v != '='.code)) v.toChar().toString() else "=%02X".format(v)
            if (v == '\n'.code) column = 0
            else if (column + piece.length > 72) {
                out.append("=\r\n")
                column = 0
            }
            out.append(piece)
            if (v != '\n'.code) column += piece.length
        }
        return out.toString().toByteArray()
    }
}

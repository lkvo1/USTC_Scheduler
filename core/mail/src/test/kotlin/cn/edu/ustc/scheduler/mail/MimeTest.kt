package cn.edu.ustc.scheduler.mail

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.nio.charset.Charset
import java.util.Base64

class MimeTest {
    @Test
    fun encodedWordsJoinBytesAcrossSplitCharacters() {
        val gbk = "研究生院通知".toByteArray(Charset.forName("GBK"))
        val b64 = Base64.getEncoder()
        // Split after 3 bytes: the second character's bytes straddle the two words.
        val header = "=?GB2312?B?${b64.encodeToString(gbk.copyOfRange(0, 3))}?=\r\n =?gb2312?B?${b64.encodeToString(gbk.copyOfRange(3, gbk.size))}?="
        assertEquals("研究生院通知", Mime.decodeHeader(header))
    }

    @Test
    fun encodedWordsKeepSurroundingTextAndQEncoding() {
        assertEquals("[教务] 选课 提醒", Mime.decodeHeader("[教务] =?UTF-8?Q?=E9=80=89=E8=AF=BE_=E6=8F=90=E9=86=92?="))
        assertEquals("plain subject", Mime.decodeHeader("plain subject"))
        assertEquals("A B", Mime.decodeHeader("=?utf-8?q?A?= B"))
    }

    @Test
    fun undeclaredBytesFallBackToGb18030() {
        assertEquals("通知", Mime.decodeBytes("通知".toByteArray(Charsets.UTF_8)))
        assertEquals("期中考试", Mime.decodeBytes("期中考试".toByteArray(Charset.forName("GBK"))))
        // GBK "通知" happens to be valid UTF-8 as well.
        assertEquals("通知", Mime.decodeBytes("通知".toByteArray(Charset.forName("GBK"))))
        assertEquals("café", Mime.decodeBytes("café".toByteArray(Charsets.UTF_8)))
        assertEquals("通知", Mime.text("通知".toByteArray(Charset.forName("GBK")), "us-ascii"))
        assertNull(Mime.charset("x-unknown-charset"))
    }

    @Test
    fun transferEncodings() {
        assertEquals("a=b long line", String(Mime.quotedPrintable("a=3Db long =\r\nline".toByteArray())))
        assertEquals("cut", String(Mime.quotedPrintable("cut=".toByteArray())))
        // A partial fetch can cut base64 anywhere; whole bytes before the cut still decode.
        val encoded = Base64.getMimeEncoder().encode("截止日期十月二十日".toByteArray())
        val decoded = Mime.base64(encoded.copyOf(encoded.size - 3))
        assertTrue(String(decoded).startsWith("截止日期十月"))
        assertArrayEquals(ByteArray(0), Mime.base64(ByteArray(0)))
    }

    @Test
    fun picksPlainTextAndSkipsAttachments() {
        val alternative = parse("((\"TEXT\" \"PLAIN\" (\"CHARSET\" \"utf-8\") NIL NIL \"BASE64\" 10 1 NIL NIL NIL NIL)" +
            "(\"TEXT\" \"HTML\" (\"CHARSET\" \"utf-8\") NIL NIL \"BASE64\" 10 1 NIL NIL NIL NIL) \"ALTERNATIVE\" (\"BOUNDARY\" \"x\") NIL NIL)")
        assertEquals(TextPart("1", false, "utf-8", "base64"), Mime.pickText(alternative))

        val single = parse("(\"TEXT\" \"HTML\" (\"CHARSET\" \"GBK\") NIL NIL \"QUOTED-PRINTABLE\" 10 1 NIL NIL NIL NIL)")
        assertEquals(TextPart("1", true, "GBK", "quoted-printable"), Mime.pickText(single))

        val attachedText = parse("((\"TEXT\" \"PLAIN\" (\"NAME\" \"a.txt\") NIL NIL \"BASE64\" 10 1 NIL (\"ATTACHMENT\" NIL) NIL NIL)" +
            "(\"TEXT\" \"PLAIN\" NIL NIL NIL \"7BIT\" 10 1 NIL (\"INLINE\" NIL) NIL NIL) \"MIXED\" NIL NIL NIL)")
        assertEquals(TextPart("2", false, null, "7bit"), Mime.pickText(attachedText))

        val onlyAttachments = parse("((\"APPLICATION\" \"PDF\" NIL NIL NIL \"BASE64\" 10 NIL NIL NIL NIL)" +
            "(\"MESSAGE\" \"RFC822\" NIL NIL NIL \"7BIT\" 10 NIL (\"TEXT\" \"PLAIN\" NIL NIL NIL \"7BIT\" 1 1) 1) \"MIXED\" NIL NIL NIL)")
        assertNull(Mime.pickText(onlyAttachments))
    }

    @Test
    fun readerHandlesLiteralsNilAndStatusText() {
        val wire = "* 3 FETCH (UID 9 BODY[1.2]<0> {5}\r\nab\r\nc FLAGS (\\Seen) X NIL \"q\\\"uote\")\r\n" +
            "* OK [UIDVALIDITY 17] UIDs valid (\"unbalanced\r\n" +
            "A001 NO LOGIN Login error or password error\r\n" +
            "+ Ready\r\n"
        val reader = ImapReader(ByteArrayInputStream(wire.toByteArray()))
        val fetch = reader.read()
        assertEquals("*", fetch.tag)
        assertEquals("FETCH", fetch.values[1].string())
        val items = fetch.values[2].items()!!
        assertEquals("BODY[1.2]<0>", items[2].string())
        assertEquals("ab\r\nc", items[3].string())
        assertEquals(listOf("\\Seen"), items[5].items()!!.map { it.string() })
        assertEquals(Imap.Nil, items[7])
        assertEquals("q\"uote", items[8].string())

        val ok = reader.read()
        assertEquals("OK", ok.status)
        assertEquals("UIDVALIDITY 17", ok.code)

        val no = reader.read()
        assertEquals("A001", no.tag)
        assertEquals("NO", no.status)
        assertEquals("LOGIN Login error or password error", no.text)

        assertEquals("+", reader.read().tag)
    }

    private fun parse(structure: String): Imap =
        ImapReader(ByteArrayInputStream("* 1 FETCH (BODYSTRUCTURE $structure)\r\n".toByteArray())).read().values[2].items()!![1]
}

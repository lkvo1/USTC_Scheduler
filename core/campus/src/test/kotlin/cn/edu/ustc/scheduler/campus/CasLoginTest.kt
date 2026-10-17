package cn.edu.ustc.scheduler.campus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CasLoginTest {
    @Test fun passwordLoginYieldsAWorkingTgc() { FakeCampusServer(validTgc = "TGC-renewed").use { server ->
        val result = CasLogin(CampusHttp(), server.base).login(" pb21000000 ", "correct horse")
        assertEquals(CasLoginResult.Success("TGC-renewed"), result)
        assertEquals(listOf("PB21000000:ok"), server.logins)
        // The cookie came with Path=/cas/; a fresh client presenting it is signed in.
        assertTrue(CasClient(CampusHttp(), "TGC-renewed", server.base).isValid())
    } }

    @Test fun wrongPasswordIsRejectedWithThePageText() { FakeCampusServer().use { server ->
        val result = CasLogin(CampusHttp(), server.base).login("PB21000000", "wrong")
        assertEquals(CasLoginResult.Rejected("用户名或密码错误"), result)
        assertEquals(listOf("PB21000000:wrong"), server.logins)
    } }

    @Test fun smsStepNeedsAPerson() { FakeCampusServer(loginNeedsSms = true).use { server ->
        val result = CasLogin(CampusHttp(), server.base).login("PB21000000", "correct horse")
        assertTrue(result.toString(), result is CasLoginResult.NeedsInteraction)
    } }

    @Test fun unexpectedLoginPageIsAnError() { FakeCampusServer().use { server ->
        assertThrows(CampusException::class.java) { CasLogin(CampusHttp(), server.base + "/elsewhere").login("PB21000000", "x") }
        assertTrue(server.logins.isEmpty())
    } }

    @Test fun errorMessageIsReadFromTheAlertDiv() {
        val html = "<p id=\"login-error-code\"></p><div\n class=\"alert alert-danger\"\n id=\"login-error-msg\"\n>\n <span\n >用户名或密码错误</span\n >\n</div>"
        assertEquals("用户名或密码错误", CasLogin.errorMessage(html))
        assertNull(CasLogin.errorMessage("<div id=\"login-error-msg\">  </div>"))
        assertNull(CasLogin.errorMessage("<p id=\"other\">x</p>"))
    }

    @Test fun pageFieldsAreReadAcrossLinesAndBlankIsAbsent() {
        val html = "<p id=\"a\">one</p><p\n  style=\"display: none\"\n  id=\"b\"\n>\n two \n</p><p id=\"c\"></p><p id=\"ab\">x</p>"
        assertEquals("one", CasLogin.field(html, "a"))
        assertEquals("two", CasLogin.field(html, "b"))
        assertNull(CasLogin.field(html, "c"))
        assertNull(CasLogin.field(html, "missing"))
    }

    @Test fun passwordIsEncryptedUnderThePageKey() {
        // Reference value from `openssl enc -aes-128-ecb -K 30313233343536373839616263646566 -a` on "{}".
        assertEquals("y3DdwloqIEW0wTCEQYqauw==", CasLogin.encrypt(FakeCampusServer.LOGIN_KEY, "{}"))
    }
}

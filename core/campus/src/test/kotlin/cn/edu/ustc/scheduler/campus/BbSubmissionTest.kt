package cn.edu.ustc.scheduler.campus

import org.junit.Assert.*
import org.junit.Test
import java.net.URI

class BbSubmissionTest {
    @Test fun targetsTheCourseAndContentNotTheGradebookColumn() {
        val url = BbSubmission.page(URI(BbClient.DEFAULT_BASE), "_12_1", "_34_1")
        assertEquals("/webapps/calendar/launch/attempt/_blackboard.platform.gradebook2.GradableItem-_56_1",
            BbSubmission.attempt(URI(BbClient.DEFAULT_BASE), BbClient.GRADABLE_ITEM, "_56_1").path)
        assertEquals("/webapps/assignment/uploadAssignment", url.path)
        assertEquals("course_id=_12_1&content_id=_34_1&mode=view", url.rawQuery)
        assertThrows(IllegalArgumentException::class.java) { BbSubmission.page(URI(BbClient.DEFAULT_BASE), "_12_1", "") }
    }

    @Test fun onlyTheSchoolsOwnCurrentCookiesAreSeededInTheForm() {
        val jar = CookieJar { 123L }
        val base = BbClient.DEFAULT_BASE
        jar.receive("https://id.ustc.edu.cn/cas/login", "other=synthetic; Domain=ustc.edu.cn; Path=/; HttpOnly")
        jar.receive(base + "/webapps/login/", "s_session_id=synthetic; Path=/webapps; Secure; HttpOnly")
        jar.receive(base + "/", "theme=default; Path=/")
        jar.receive(base + "/", "gone=old; Path=/; Max-Age=0")
        assertEquals(setOf("s_session_id=synthetic; Path=/webapps; Secure; HttpOnly", "theme=default; Path=/; Secure"),
            jar.webFormCookies(base).toSet())
    }
}

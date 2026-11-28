package cn.edu.ustc.scheduler.desktop

import cn.edu.ustc.scheduler.campus.CampusEndpoints
import com.sun.net.httpserver.HttpServer
import java.io.StringWriter
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.zip.ZipFile
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CampusTest {
    @get:Rule val files = TemporaryFolder()

    @Test
    fun windowReceivesTheResultAfterTheServiceFinishesChecking() {
        val statuses = mutableListOf<String>()
        val reply = StringWriter()
        val input = "WOKE_LOGIN_READY\nWOKE_SIGNED_IN Zml4dHVyZQ==\n".reader().buffered()
        assertTrue(
            receiveCampusLogin(input, reply.buffered(), statuses::add) { ticket ->
                assertEquals("fixture", ticket)
                assertEquals("正在确认校园登录", statuses.last())
                assertEquals("", reply.toString())
                "已登录（本次运行有效）"
            }
        )
        assertEquals("已登录（本次运行有效）", statuses.last())
        assertEquals(statuses.last(), reply.toString().trim())
    }

    @Test
    fun componentFailureReachesBothTheWindowAndTheAccountPage() {
        val reply = StringWriter()
        val statuses = mutableListOf<String>()
        assertTrue(
            receiveCampusLogin(
                "WOKE_SIGNED_IN Zml4dHVyZQ==".reader().buffered(),
                reply.buffered(),
                statuses::add,
            ) {
                throw NoClassDefFoundError("fixture")
            }
        )
        assertTrue(statuses.last().contains("认证组件加载失败"))
        assertEquals(statuses.last(), reply.toString().trim())
    }

    @Test
    fun closingBeforeSignInSkipsValidation() {
        assertFalse(
            receiveCampusLogin(
                "WOKE_LOGIN_READY".reader().buffered(),
                StringWriter().buffered(),
                {},
            ) {
                error("Unexpected validation")
            }
        )
    }

    @Test
    fun bbGradesAndCourseFilesSurviveAnExpiredSession() {
        val dir = files.newFolder().toPath()
        val school = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val host = "http://127.0.0.1:" + school.address.port
        val root = "/learn/api/public/v1/courses/_1_1/contents"
        val grade = "/learn/api/public/v2/courses/_1_1/gradebook"
        val pdf = "%PDF-1.4\nfixture only"
        school.createContext("/") { x ->
            val content =
                when (val path = x.requestURI.path) {
                    "/webapps/login/" -> {
                        x.responseHeaders.set("Location", "/portal")
                        x.sendResponseHeaders(302, -1)
                        x.close()
                        return@createContext
                    }
                    "$grade/users/me" -> """{"results":[{"columnId":"test","score":90}]}"""
                    "$grade/columns" ->
                        """{"results":[{"id":"test","name":"合成测验","score":{"possible":100}}]}"""
                    root ->
                        """{"results":[{"id":"p","title":"课堂资料","contentHandler":{"id":"resource/x-bb-file"}}]}"""
                    "$root/p/attachments" -> """{"results":[{"id":"file","fileName":"合成讲义.pdf"}]}"""
                    "$root/p/attachments/file/download" -> {
                        x.responseHeaders.set("Content-Type", "application/pdf")
                        pdf
                    }
                    "/",
                    "/portal" -> "<p>模拟学校</p>"
                    else ->
                        if (path.startsWith("/webapps/blackboard")) "<html></html>"
                        else """{"results":[]}"""
                }.toByteArray()
            x.sendResponseHeaders(200, content.size.toLong())
            x.responseBody.use { it.write(content) }
        }
        school.start()
        val secrets = Secrets(dir) { null }
        secrets.save("campus", "synthetic-campus-session")
        Store(dir).use { db ->
            val campus = Campus(db, secrets, CampusEndpoints(cas = host, bb = host))
            db.put("courses", "_1_1", obj("name" to "合成课程", "code" to "FIXTURE.2026FA"))
            try {
                val gradeRow = campus.section("_1_1", "成绩").getJSONArray("rows").getJSONObject(0)
                assertEquals("90 / 100", gradeRow.getString("text"))
                val material = campus.section("_1_1", "资源").getJSONArray("rows").getJSONObject(0)
                val id = material.getString("id")
                assertEquals(pdf, Files.readString(campus.file(id).first))
                campus.loginStatusExpired()
                assertFalse(campus.connected())
                assertEquals(pdf, Files.readString(campus.file(id).first))
                assertTrue(db.get("sections", "_1_1/成绩")!!.getJSONArray("rows").length() == 1)
                val key = campus.bundle(listOf(id))
                val path = campus.archive(key)
                ZipFile(path.toFile()).use { zip ->
                    val entry = zip.entries().nextElement()
                    assertEquals("1-合成讲义.pdf", entry.name)
                    assertEquals(
                        pdf,
                        zip.getInputStream(entry).bufferedReader().use { it.readText() },
                    )
                }
                Files.setLastModifiedTime(path, java.nio.file.attribute.FileTime.fromMillis(0))
                assertThrows(IllegalArgumentException::class.java) { campus.archive(key) }
                assertFalse(Files.exists(path))
                val next = campus.archive(campus.bundle(listOf(id)))
                val downloaded = campus.file(id).first
                campus.clearFiles()
                assertFalse(Files.exists(next))
                assertFalse(Files.exists(downloaded))
            } finally {
                school.stop(0)
            }
        }
    }
}

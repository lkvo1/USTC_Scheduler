package cn.edu.ustc.scheduler.campus

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress

class BbLibraryTest {
    private val course = BbCourse("_1_1", "test", "合成课程")
    private val root = "/learn/api/public/v1/courses/_1_1"

    private fun HttpExchange.reply(body: String, code: Int = 200) {
        val bytes = body.toByteArray()
        sendResponseHeaders(code, bytes.size.toLong())
        responseBody.use { it.write(bytes) }
    }

    private fun withServer(handler: (HttpExchange) -> Unit, test: (BbLibrary) -> Unit) {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { x -> try { handler(x) } finally { x.close() } }
        server.start()
        val base = "http://127.0.0.1:${server.address.port}"
        try {
            val http = CampusHttp()
            http.setCookie(base, "s_session_id", "test-session")
            test(BbLibrary(http, base))
        } finally { server.stop(0) }
    }

    @Test fun noticesFollowPagingDecodeHtmlAndOmitDrafts() {
        withServer({ x ->
            if (x.requestURI.rawQuery.contains("offset")) {
                x.reply("""{"results":[{"id":"2","title":"最新","body":"<p>A &amp; B</p>","created":"2026-11-18T10:00:00Z"}]}""")
            } else x.reply("""{"results":[{"id":"1","title":"最早","body":"原文"},{"id":"3","draft":true}],"paging":{"nextPage":"?offset=2"}}""")
        }) { library ->
            val notes = library.announcements(course)
            assertEquals(listOf("2", "1"), notes.map { it.id })
            assertEquals("A & B", notes.first().text)
            assertEquals(18, notes.first().posted!!.hour)
        }
    }

    @Test fun originalCourseNoticesWorkWhenTheRestRouteIsUnavailable() {
        withServer({ x ->
            if (x.requestURI.path.startsWith("/learn/")) x.reply("{}", 404)
            else x.reply("""<ul id="announcementList"><li id="notice1"><h3>开课</h3>
                <div class="announcementInfo"><div class="vtbegenerated"><p>周一上课</p></div></div></li></ul>""")
        }) { library -> assertEquals("周一上课", library.announcements(course).single().text) }
    }

    @Test fun nestedMaterialsIncludeSlidesAndAssignmentInstructionsAndSkipHiddenItems() {
        val binary = byteArrayOf(0, -1, 42, 0)
        val dir = "$root/contents"
        withServer({ x ->
            when (x.requestURI.path) {
                dir -> x.reply("""{"results":[{"id":"f","hasChildren":true,"contentHandler":{"id":"resource/x-bb-folder"}}]}""")
                "$dir/f/children" -> x.reply("""{"results":[
                    {"id":"p","title":"课件","contentHandler":{"id":"resource/x-bb-file"}},
                    {"id":"a","title":"作业一","body":"<p>本周提交</p>","contentHandler":{"id":"resource/x-bb-assignment"}},
                    {"id":"h","availability":{"available":"No"},"hasChildren":true}]}""")
                "$dir/p/attachments" -> x.reply("""{"results":[{"id":"slide","fileName":"课件.pptx"}]}""")
                "$dir/a/attachments" -> x.reply("{}", 404)
                "/webapps/blackboard/content/listContent.jsp" -> x.reply("""<ul id="content_listContainer">
                    <li id="contentListItem:a"><a href="/bbcswebdav/worksheet.pdf">题目.pdf</a></li></ul>""")
                "$dir/p/attachments/slide/download" -> {
                    x.responseHeaders.add("Location", "/bbcswebdav/slide")
                    x.sendResponseHeaders(302, -1)
                }
                "/bbcswebdav/slide" -> {
                    if (x.requestHeaders.getFirst("Cookie")?.contains("s_session_id=test-session") != true) x.reply("{}", 401)
                    else { x.sendResponseHeaders(200, binary.size.toLong()); x.responseBody.use { it.write(binary) } }
                }
                else -> x.reply("{}", 404)
            }
        }) { library ->
            val resources = library.resources(course)
            assertFalse(resources.incomplete)
            assertEquals(setOf("课件.pptx", "作业一.txt", "题目.pdf"), resources.files.map { it.name }.toSet())
            val output = ByteArrayOutputStream()
            library.download(resources.files.single { it.name.endsWith(".pptx") }, output)
            assertArrayEquals(binary, output.toByteArray())
            output.reset()
            library.download(resources.files.single { it.name.endsWith(".txt") }, output)
            assertEquals("本周提交", output.toString("UTF-8"))
        }
    }

    @Test fun anUntrustedOrRepeatedNextPageFailsTheRead() {
        for (link in listOf("https://example.invalid/notice", "$root/announcements?limit=100")) {
            withServer({ x -> x.reply("""{"results":[],"paging":{"nextPage":${JSONObject.quote(link)}}}""") }) {
                assertThrows(CampusException::class.java) { it.announcements(course) }
            }
        }
    }
}

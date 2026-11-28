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

    @Test fun gradingArchiveFollowsPagesAndKeepsEachSubmittedAttemptAndFileSeparate() {
        val attempts = "/learn/api/public/v2/courses/_1_1/gradebook/columns/g/attempts"
        val files = "$root/gradebook/attempts/a/files"
        withServer({ x -> when (x.requestURI.path) {
            attempts -> if ("offset" in x.requestURI.query) x.reply("""{"results":[{"id":"b","status":"Completed","studentSubmission":"<p>第二份</p>"}]}""")
                else x.reply("""{"results":[{"id":"a","userId":"u","status":"NeedsGrading"},{"id":"draft","status":"InProgress"}],"paging":{"nextPage":"?offset=2"}}""")
            files -> x.reply("""{"results":[{"id":"1","name":"../答案.txt"},{"id":"2","name":"../答案.txt"}]}""")
            "$files/1/download" -> x.reply("A")
            "$files/2/download" -> x.reply("B")
            "$root/gradebook/attempts/b/files" -> x.reply("""{"results":[]}""")
            else -> x.reply("", 404)
        } }) { library ->
            val output = ByteArrayOutputStream()
            assertEquals(2, library.submissions.write(course.copy(courseRole = "TeachingAssistant"), "g", output))
            val contents = mutableMapOf<String, String>()
            java.util.zip.ZipInputStream(output.toByteArray().inputStream()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    contents[entry.name] = zip.readBytes().toString(Charsets.UTF_8)
                }
            }
            assertEquals(setOf("A", "B", "第二份"), contents.values.toSet())
            assertTrue(contents.keys.all { it.split('/').size == 2 })
            assertTrue(contents.keys.any { "匿名" in it })
        }
    }

    @Test fun studentAndRevokedGraderCannotCollect() {
        var calls = 0
        withServer({ x -> calls++; x.reply("{}", 403) }) { library ->
            for (role in listOf("Student", "TeachingAssistant")) {
                val failure = runCatching { library.submissions.write(course.copy(courseRole = role), "g", ByteArrayOutputStream()) }
                assertTrue(failure.exceptionOrNull() is CampusException)
            }
            assertEquals(1, calls)
        }
    }

    @Test fun originalGradingPageCanSupplyMultipleAttachmentsOnOlderLearn() {
        withServer({ x -> when {
            x.requestURI.path.endsWith("/columns/g/attempts") -> x.reply("""{"results":[{"id":"a","userId":"u","status":"Completed"}]}""")
            x.requestURI.path.endsWith("/attempts/a/files") -> x.reply("", 404)
            x.requestURI.path.endsWith("/users/u") -> x.reply("""{"id":"m"}""")
            x.requestURI.path.endsWith("gradeAssignmentRedirector") -> x.reply("""<div id="submissionFiles"><a onclick="inlineView(event, '1')">甲</a><a onclick="inlineView(event, '2')">乙</a></div>""")
            x.requestURI.path.endsWith("inlineView") -> {
                val id = CampusHttp.queryParam(x.requestURI.toString(), "file_id")
                x.reply("""{"fileName":"答案.txt","downloadUrl":"/submission/file/$id"}""")
            }
            x.requestURI.path.startsWith("/submission/file/") -> x.reply("file")
            else -> x.reply("", 404)
        } }) { library ->
            val output = ByteArrayOutputStream()
            assertEquals(1, library.submissions.write(course.copy(courseRole = "Grader"), "g", output))
            java.util.zip.ZipInputStream(output.toByteArray().inputStream()).use { zip ->
                assertEquals(2, generateSequence { zip.nextEntry }.count())
            }
        }
    }

    @Test fun coursePeriodsRespectPublishedDatesAndAmbiguousClassCodes() {
        val today = java.time.LocalDate.of(2026, 11, 20)
        fun code(value: String) = course.copy(courseId = "MATH.01." + value)
        assertEquals(CoursePeriod.CURRENT, code("2026FA").period(today))
        assertEquals(CoursePeriod.HISTORY, code("2025FA").period(today))
        assertEquals(CoursePeriod.UPCOMING, code("2027SP").period(today))
        assertEquals(CoursePeriod.UNKNOWN, course.period(today))
        assertEquals(CoursePeriod.CURRENT, code("2026FA").period(java.time.LocalDate.of(2027, 1, 2)))
        val term = BbTerm.read(JSONObject("""{"name":"短学期","availability":{"duration":{"start":"2026-11-19T16:00:00Z","end":"2026-11-22T15:59:59Z"}}}"""))
        val dated = code("2025FA").copy(term = term)
        assertEquals(CoursePeriod.CURRENT, dated.period(today))
        assertEquals(CoursePeriod.HISTORY, dated.period(today.plusDays(3)))
    }

    @Test fun myGradesIncludesManualColumnsZeroAndOnlyReleasedScores() {
        val path = "/learn/api/public/v2/courses/_1_1/gradebook"
        withServer({ x -> when (x.requestURI.path) {
            "$path/users/me" -> x.reply("""{"results":[{"columnId":"exam","score":0},{"columnId":"total","displayGrade":{"text":"A"}},{"columnId":"quiz","score":60,"posted":false}]}""")
            "$path/columns" -> x.reply("""{"results":[{"id":"exam","name":"期中","score":{"possible":100}},{"id":"total","name":"总评"},{"id":"quiz","name":"测验"},{"id":"hidden","name":"隐藏项目","availability":{"available":"No"}}]}""")
            else -> x.reply("{}", 400)
        } }) { library ->
            val grades = library.grades(course)
            assertEquals(listOf("期中", "总评", "测验"), grades.map { it.title })
            assertEquals(listOf("0", "A", null), grades.map { it.value })
            assertEquals("100", grades.first().possible)
            assertNotNull(grades.last().status)
        }
    }

    @Test fun studentOriginalGradesPageSupportsScoresAndPossiblePoints() {
        withServer({ x ->
            if (x.requestURI.path.startsWith("/learn/")) x.reply("{}", 403)
            else x.reply("""<div id="grades_wrapper"><div class="sortable_item_row"><div class="cell gradable"><a>平时表现</a></div>
                <div class="cell grade"><span class="grade">18</span><span class="pointsPossible">/ 20</span></div></div></div>""")
        }) { library ->
            val grade = library.grades(course).single()
            assertEquals(listOf("平时表现", "18", "20"), listOf(grade.title, grade.value, grade.possible))
        }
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

package cn.edu.ustc.scheduler.campus

import com.sun.net.httpserver.HttpServer
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URI
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList

class CoursePageTest {
    private val page = "http://staff.ustc.edu.cn/~tongxu/webinfo/"

    @Test fun acceptsTheStaffServiceAndExistingHttpsPages() {
        assertEquals(page, CoursePage.address(" $page#schedule ").toString())
        assertEquals(80, CoursePage.address("HTTP://STAFF.USTC.EDU.CN:80/~teacher/").port)
        assertEquals("https", CoursePage.address("https://example.edu:8443/course").scheme)
    }

    @Test fun otherHttpServicesAndCredentialsAreRejected() {
        for (url in listOf("http://example.edu/", "http://staff.ustc.edu.cn.example.org/",
            "http://other.staff.ustc.edu.cn/", "http://staff.ustc.edu.cn:8080/", "http://staff.ustc.edu.cn@other.edu/",
            "http://name@staff.ustc.edu.cn/", "https://name:password@example.edu/", "ftp://staff.ustc.edu.cn/")) {
            assertThrows(url, IllegalArgumentException::class.java) { CoursePage.address(url) }
        }
    }

    @Test fun readsHttpBodyAndOnlyRevalidatesAtItsFinalAddress() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val seen = CopyOnWriteArrayList<Pair<URI, String?>>()
        val open: (URI) -> HttpURLConnection = { target ->
            URL("http", "127.0.0.1", server.address.port, target.toURL().file).openConnection() as HttpURLConnection
        }
        server.createContext("/") { exchange ->
            exchange.use { x ->
                val etag = x.requestHeaders.getFirst("If-None-Match")
                seen += x.requestURI to etag
                when (x.requestURI.path) {
                    "/alias", "/elsewhere" -> {
                        val location = if (x.requestURI.path == "/alias") URI(page).rawPath else "http://elsewhere.example.edu/news"
                        x.responseHeaders.add("Location", location)
                        x.sendResponseHeaders(302, -1)
                    }
                    else -> if (etag == "v1") x.sendResponseHeaders(304, -1) else {
                        val body = "<main><p>课程通知</p><p><a href='hw.pdf'>作业一</a></p></main>".toByteArray()
                        x.responseHeaders.add("ETag", "v1")
                        x.responseHeaders.add("Content-Type", "text/html; charset=UTF-8")
                        x.sendResponseHeaders(200, body.size.toLong())
                        x.responseBody.write(body)
                    }
                }
            }
        }
        server.start()
        try {
            val alias = URI(page).resolve("/alias").toString()
            val baseline = requireNotNull(CoursePage.fetch(alias, PageValidators(), open))
            assertEquals(listOf(PageLine("课程通知"), PageLine("作业一", page + "hw.pdf")), baseline.lines)
            assertEquals(PageValidators(page, "v1"), baseline.validators)
            assertNull(CoursePage.fetch(alias, baseline.validators, open))
            assertEquals(listOf(null, null, null, "v1"), seen.map { it.second })

            val redirected = URI(page).resolve("/elsewhere").toString()
            val error = assertThrows(IOException::class.java) { CoursePage.fetch(redirected, baseline.validators, open) }
            assertEquals("网页跳转到了不支持的地址", error.message)
            assertEquals(listOf("/alias", URI(page).path, "/alias", URI(page).path, "/elsewhere"), seen.map { it.first.path })
        } finally {
            server.stop(0)
        }
    }
}

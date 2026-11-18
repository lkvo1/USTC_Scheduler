package cn.edu.ustc.scheduler.campus

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import java.net.URI
import java.net.URLConnection

/** Read the student-facing Original pages on Learn versions that predate the public APIs. */
internal class BbClassic(private val http: CampusHttp, private val origin: URI) {
    fun announcements(course: BbCourse, checkActive: () -> Unit): List<BbAnnouncement> {
        val path = "/webapps/blackboard/execute/announcement"
        val courseId = CampusHttp.encode(course.id)
        var next: URI? = origin.resolve("$path?method=search&context=course&course_id=$courseId&mode=view")
        val seen = HashSet<URI>()
        val notices = LinkedHashMap<String, BbAnnouncement>()
        while (next != null) {
            checkActive()
            val uri = next
            if (!seen.add(uri)) throw CampusException("BB 公告分页重复")
            val page = page(uri)
            val list = page.selectFirst("#announcementList, #announcementsList")
            if (list == null) {
                if (page.select(".noItems, .noItemsContainer, #noItems").isNotEmpty()) break
                throw CampusException("无法识别 BB 公告页，请检查登录状态")
            }
            for (row in list.children()) {
                val heading = row.selectFirst("h3, h2, .itemName") ?: continue
                val body = row.selectFirst(".announcementInfo .vtbegenerated, .vtbegenerated, .announcementBody")
                val title = heading.text().ifBlank { "课程公告" }
                val text = body?.html()?.let(HtmlText::plain).orEmpty()
                val date = row.selectFirst("time, .announcementDetails .details, .announcementDetails")?.text()
                val id = row.id().ifBlank { "$title\n$date\n$text" }
                notices[id] = BbAnnouncement(id, title, text, null, date)
            }
            val nextLink = page.select("a[rel=next], a.next, .paging a[href], .pagingprefs a[href]")
                .firstOrNull { it.attr("rel") == "next" || it.hasClass("next") ||
                    it.text().contains("下一页") || it.text().equals("Next", ignoreCase = true) }
            next = nextLink?.let { bbNextPage(uri, it.attr("href"), origin, path) }
        }
        return notices.values.toList()
    }

    /** Read the teacher's attachment links on the content list, scoped to this specific item. */
    fun folderItems(course: BbCourse, parentId: String): Map<String, Element> {
        val uri = origin.resolve("/webapps/blackboard/content/listContent.jsp?course_id=" +
            CampusHttp.encode(course.id) + "&content_id=" + CampusHttp.encode(parentId))
        val list = page(uri).selectFirst("#content_listContainer, #contentList") ?: throw CampusException("无法识别 BB 课程资料页")
        return list.select("li[id^=contentListItem:]").associateBy { it.id().substringAfter(':') }
    }

    /** Older Learn releases expose classic assignment files only on the assignment's read page. */
    fun assignmentFiles(course: BbCourse, id: String, title: String): List<BbResource> {
        val uri = origin.resolve("/webapps/assignment/uploadAssignment?course_id=" + CampusHttp.encode(course.id) +
            "&content_id=" + CampusHttp.encode(id) + "&mode=view")
        val page = page(uri)
        val sections = page.select("#assignmentInformation, #assignmentInfo, #assignmentFiles, #assignAttachments, " +
            "#instructions, #instructionText, .assignmentInformation, .assignmentInfo")
        if (sections.isEmpty()) throw CampusException("无法辨认作业说明和附件")
        return sections.flatMap { links(it, title) }.distinctBy { it.path }
    }

    fun links(element: Element, section: String): List<BbResource> = element.select("a[href]").mapNotNull { anchor ->
        val uri = runCatching { origin.resolve(anchor.attr("href").replace(" ", "%20")).normalize() }.getOrNull()
            ?: return@mapNotNull null
        if (uri.scheme != origin.scheme || uri.rawAuthority != origin.rawAuthority || !uri.path.orEmpty().startsWith("/bbcswebdav/"))
            return@mapNotNull null
        val name = anchor.attr("download").ifBlank { anchor.text() }.ifBlank { uri.path.substringAfterLast('/').ifBlank { section } }
        BbResource(uri.toASCIIString(), name, section, URLConnection.guessContentTypeFromName(name) ?: "application/octet-stream")
    }

    private fun page(uri: URI): org.jsoup.nodes.Document {
        val response = http.get(uri.toString())
        val actual = URI(response.url)
        if (response.code != 200 || actual.rawAuthority != origin.rawAuthority || actual.scheme != origin.scheme || actual.path != uri.path)
            throw CampusException("无法读取 BB 课程页面，请检查登录状态")
        return Jsoup.parse(response.body, uri.toString())
    }
}

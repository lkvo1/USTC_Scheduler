package cn.edu.ustc.scheduler.campus

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import java.net.URI
import java.net.URLConnection

internal data class BbReview(
    val submitted: Boolean?, val grade: String?, val feedback: String?, val instructions: String,
    val contentId: String?, val files: List<BbResource>, val hasInstructions: Boolean,
    val submittedFiles: List<BbResource>, val feedbackFiles: List<BbResource>,
)

/** Read the student-facing Original pages on Learn versions that predate the public APIs. */
internal class BbClassic(private val http: CampusHttp, private val origin: URI) {
    fun grades(course: BbCourse): List<BbGrade> {
        val target = origin.resolve("/webapps/bb-mygrades-BBLEARN/myGrades?course_id=" + CampusHttp.encode(course.id) + "&stream_name=mygrades")
        return BbGrades.fromPage(page(target))
    }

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
                val time = row.selectFirst("time")
                val labels = row.select(".announcementDetails .details, .announcementDetails, .postedOn, .announcementDate")
                    .map { it.text() }
                val date = time?.text()?.takeIf(String::isNotBlank) ?: labels.find { BbPostedDate.parse(it) != null }
                    ?: labels.firstOrNull()
                val stamp = BbPostedDate.parse(time?.attr("datetime")) ?: BbPostedDate.parse(date)
                val rawId = row.id()
                val id = Regex("""_\d+_\d+$""").find(rawId)?.value ?: rawId.ifBlank {
                    java.util.UUID.nameUUIDFromBytes("$title\n$date\n$text".toByteArray()).toString()
                }
                notices[id] = BbAnnouncement(id, title, text, stamp?.first, date, links(body ?: row, title), stamp?.second == true)
            }
            val nextLink = page.select("a[rel=next], a.next, .paging a[href], .pagingprefs a[href]")
                .firstOrNull { it.attr("rel") == "next" || it.hasClass("next") ||
                    it.text().contains("下一页") || it.text().equals("Next", ignoreCase = true) }
            next = nextLink?.let { bbNextPage(uri, it.attr("href"), origin, path) }
        }
        return notices.values.toList()
    }

    /** Learn 3300 exposes the signed-in student's released grade on the submission history page. */
    fun review(course: BbCourse, item: BbAssignment): BbReview? {
        val launch = origin.resolve("/webapps/calendar/launch/attempt/_" + CampusHttp.encode(item.sourceType) + "-" + CampusHttp.encode(item.id))
        val response = try { http.get(launch.toString()) } catch (_: java.io.IOException) { return null }
        val actual = URI(response.url)
        if (response.code != 200 || actual.scheme != origin.scheme || actual.rawAuthority != origin.rawAuthority ||
            !actual.path.startsWith("/webapps/assignment/")) return null
        val query = actual.rawQuery.orEmpty().split('&').associate { it.substringBefore('=') to
            java.net.URLDecoder.decode(it.substringAfter('=', ""), "UTF-8") }
        if (query["course_id"]?.let { it != course.id } == true) return null
        val document = Jsoup.parse(response.body)
        val submitted = BbClient.parseStatus(response.body)
        val info = document.select("#assignmentInformation, #assignmentInfo, #assignmentFiles, #assignAttachments, " +
            "#instructions, #instructionText, .assignmentInformation, .assignmentInfo")
        val instructions = document.selectFirst("#instructions .vtbegenerated, #instructionText, #instructions, " +
            "#assignmentInformation .vtbegenerated, .assignmentInstructions")?.html()?.let(HtmlText::plain).orEmpty()
        val gradeNode = document.selectFirst("#aggregateGrade, #currentGrade, #postedGrade, .aggregateGrade")
        val grade = gradeNode?.text()?.ifBlank { gradeNode.attr("value") }?.trim()?.takeIf { it.isNotEmpty() && it != "-" }
        val feedbackNode = document.selectFirst("#feedbackToStudent .vtbegenerated, #feedbackToLearner .vtbegenerated, " +
            "#feedbackToStudent, #feedbackToLearner, #feedbackToUser, #instructorFeedback, #feedbackText, #feedback .vtbegenerated, " +
            ".feedbackToLearner, .feedbackToStudent, .feedbackToUser, .gradingFeedback .vtbegenerated, " +
            ".feedbackFromInstructor .vtbegenerated, #feedbackDiv .vtbegenerated, #currentAttempt .feedback .vtbegenerated")
            ?: document.select("h3,h4,dt,label,legend").firstOrNull {
                it.text().trim().trimEnd(':','：').lowercase() in setOf("反馈", "教师反馈", "给学生的反馈", "给学习者的反馈",
                    "feedback", "instructor feedback", "feedback to learner", "feedback to student")
            }?.nextElementSibling()
        val feedback = feedbackNode?.html()?.let(HtmlText::plain)?.trim()?.takeIf(String::isNotEmpty)
        val submittedFiles = if (submitted == true) document.select("#submissionFiles, #submissionAttachments, #submittedFiles, " +
            "#currentAttempt .submissionFiles, #submissionText, .submissionAttachments, .submissionFiles")
            .flatMap { links(it, "我的提交", reviewFiles = true) }.distinctBy { it.path } else emptyList()
        val feedbackFiles = if (submitted == true) (document.select("#feedbackFiles, #feedbackAttachments, .feedbackAttachments") +
            listOfNotNull(feedbackNode)).flatMap { links(it, "批阅附件", reviewFiles = true) }.distinctBy { it.path } else emptyList()
        return BbReview(submitted, grade.takeIf { submitted == true }, feedback.takeIf { submitted == true },
            instructions, query["content_id"], info.flatMap { links(it, item.title) }.distinctBy { it.path }, info.isNotEmpty(),
            submittedFiles, feedbackFiles)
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

    fun links(element: Element, section: String, reviewFiles: Boolean = false): List<BbResource> = element.select("a[href]").mapNotNull { anchor ->
        val uri = runCatching { origin.resolve(anchor.attr("href").replace(" ", "%20")).normalize() }.getOrNull()
            ?: return@mapNotNull null
        if (uri.scheme != origin.scheme || uri.rawAuthority != origin.rawAuthority) return@mapNotNull null
        val path = uri.path.orEmpty()
        val download = reviewFiles && (path.startsWith("/webapps/assignment/") || path.startsWith("/webapps/gradebook/")) &&
            path.substringAfterLast('/').startsWith("download", ignoreCase = true)
        if (!path.startsWith("/bbcswebdav/") && !download) return@mapNotNull null
        val label = anchor.attr("download").ifBlank { anchor.text() }
        val pathName = uri.path.substringAfterLast('/')
        val namedType = URLConnection.guessContentTypeFromName(pathName)
        val name = if (namedType != null && URLConnection.guessContentTypeFromName(label) == null) pathName
            else label.ifBlank { pathName.ifBlank { section } }
        val mime = anchor.attr("type").takeIf { '/' in it } ?: URLConnection.guessContentTypeFromName(name) ?: "application/octet-stream"
        BbResource(uri.toASCIIString(), name, section, mime)
    }

    private fun page(uri: URI): org.jsoup.nodes.Document {
        val response = http.get(uri.toString())
        val actual = URI(response.url)
        if (response.code != 200 || actual.rawAuthority != origin.rawAuthority || actual.scheme != origin.scheme || actual.path != uri.path)
            throw CampusException("无法读取 BB 课程页面，请检查登录状态")
        return Jsoup.parse(response.body, uri.toString())
    }
}

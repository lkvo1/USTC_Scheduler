package cn.edu.ustc.scheduler.campus

import org.json.JSONObject
import org.jsoup.Jsoup
import java.io.OutputStream
import java.net.URI
import java.time.Instant
import java.time.LocalDateTime

data class BbAnnouncement(
    val id: String, val title: String, val text: String, val posted: LocalDateTime?, val dateLabel: String? = null,
    val attachments: List<BbResource> = emptyList(), val dateOnly: Boolean = false,
)
data class BbHomeworkInfo(
    val assignment: BbAssignment, val attachments: List<BbResource> = emptyList(),
    val grade: String? = null, val feedback: String? = null, val partial: Boolean = false,
    val submittedFiles: List<BbResource> = emptyList(), val feedbackFiles: List<BbResource> = emptyList(),
)
data class BbHomeworkList(val items: List<BbAssignment>, val incomplete: Boolean)
data class BbResource(
    val path: String,
    val name: String,
    val section: String,
    val mime: String,
    /** Assignments with inline instructions can also be saved for offline use. */
    val text: String? = null,
)
data class BbResources(val files: List<BbResource>, val incomplete: Boolean)

/** Read-only course notices and materials from Learn's course content and attachment APIs. */
class BbLibrary internal constructor(private val http: CampusHttp, base: String) {
    private val origin = URI(base)

    val submissions = BbStudentSubmissions(this, http, origin)
    private val classic = BbClassic(http, origin)

    fun announcements(course: BbCourse, checkActive: () -> Unit = {}): List<BbAnnouncement> {
        val notices = try { pages(coursePath(course) + "/announcements", checkActive) }
            catch (e: BbApiStatus) {
                if (e.status !in setOf(400, 403, 404, 405, 501)) throw e
                return classic.announcements(course, checkActive)
            }
        return notices.filterNot { it.optBoolean("draft") || it.optJSONObject("availability")?.optString("available") == "No" }.map { notice ->
            val posted = (notice.optStringOrNull("created") ?: notice.optStringOrNull("modified"))
                ?.let { runCatching { LocalDateTime.ofInstant(Instant.parse(it), CAMPUS_ZONE) }.getOrNull() }
            val title = notice.optStringOrNull("title") ?: "课程公告"
            val body = notice.optString("body")
            BbAnnouncement(notice.getString("id"), title, HtmlText.plain(body), posted,
                attachments = classic.links(Jsoup.parseBodyFragment(body), title))
        }.distinctBy { it.id }.sortedByDescending { it.posted }
    }

    /** Only the signed-in student's grade rows are requested, including manual and calculated columns. */
    fun grades(course: BbCourse, check: () -> Unit = {}): List<BbGrade> {
        val path = "/learn/api/public/v2/courses/${segment(course.id)}/gradebook"
        return try {
            val mine = pages("$path/users/me", check)
            BbGrades.fromApi(pages("$path/columns", check), mine)
        } catch (e: BbApiStatus) {
            if (e.status !in setOf(400, 403, 404, 405, 501)) throw e
            check()
            classic.grades(course)
        }
    }

    internal fun terms(check: () -> Unit): Map<String, BbTerm> =
        pages("/learn/api/public/v1/terms", check).mapNotNull { t -> t.optStringOrNull("id")?.let { it to BbTerm.read(t) } }.toMap()

    internal fun columns(course: BbCourse, check: () -> Unit = {}): List<BbClient.Column> {
        val path = "/learn/api/public/v2/courses/${segment(course.id)}/gradebook/columns"
        return BbClient.parseColumns(JSONObject().put("results", org.json.JSONArray(pages(path, check))))
    }

    private fun content(course: BbCourse, id: String): JSONObject {
        val response = http.get(origin.resolve(coursePath(course) + "/contents/" + segment(id)).toString(),
            mapOf("Accept" to "application/json"), followRedirects = false)
        if (response.code != 200) throw BbApiStatus(response.code)
        return runCatching { JSONObject(response.body) }.getOrNull() ?: throw CampusException("无法读取作业说明，请重新登录 BB")
    }

    /** Course browsing includes closed and undated assignments, outside the reminder sync window. */
    fun assignments(course: BbCourse, firstMonday: java.time.LocalDate?, check: () -> Unit): BbHomeworkList {
        var incomplete = false
        val items = columns(course, check).mapNotNull { column ->
            check()
            val item = try { content(course, column.contentId) } catch (e: BbApiStatus) {
                if (e.status != 404) incomplete = true
                return@mapNotNull null
            }
            if (!course.canCollectSubmissions && item.optJSONObject("availability")?.optString("available") == "No") return@mapNotNull null
            val body = item.optString("body")
            val set = column.due?.let { LocalDateTime.ofInstant(it, CAMPUS_ZONE) }
            val posted = item.optStringOrNull("created")?.let(BbPostedDate::parse)?.first
            val written = if (set == null && posted != null) BbClient.deadlineFromText(column.name, body, posted, firstMonday) else null
            BbAssignment(column.id, BbClient.GRADABLE_ITEM, column.name, course.name, set ?: written, null,
                when { set != null -> BbDueSource.BB; written != null -> BbDueSource.TEXT; else -> BbDueSource.NONE },
                course.id, course.courseId, column.contentId, HtmlText.plain(body))
        }
        return BbHomeworkList(items.distinctBy { it.id }.sortedWith(
            compareByDescending<BbAssignment> { it.due }.thenBy { it.title }), incomplete)
    }

    fun homework(course: BbCourse, item: BbAssignment, check: () -> Unit): BbHomeworkInfo {
        check()
        val review = classic.review(course, item)
        check()
        val id = item.contentId.ifBlank { review?.contentId.orEmpty() }.ifBlank {
            columns(course, check).firstOrNull { it.id == item.id }?.contentId
                ?: throw CampusException("这门课里找不到该作业，请刷新课程。")
        }
        val path = coursePath(course) + "/contents/" + segment(id)
        val material = try { content(course, id) } catch (e: BbApiStatus) {
            if (e.status in setOf(403, 404) && review?.submitted == null) throw CampusException("该作业已撤下或尚未开放。")
            null
        }
        if (material?.optJSONObject("availability")?.optString("available") == "No") throw CampusException("该作业尚未开放。")
        val html = material?.optString("body").orEmpty()
        val files = LinkedHashMap<String, BbResource>()
        classic.links(Jsoup.parseBodyFragment(html), item.title).associateByTo(files) { it.path }
        review?.files.orEmpty().associateByTo(files) { it.path }
        check()
        val attachments = try { pages("$path/attachments", check) } catch (_: CampusException) { null }
        attachments.orEmpty().mapNotNull { attachment(path, item.title, it) }.associateByTo(files) { it.path }
        val parent = material?.optStringOrNull("parentId")
        if (attachments.isNullOrEmpty() && parent != null) {
            check()
            try { classic.folderItems(course, parent)[id]?.let { classic.links(it, item.title).associateByTo(files) { f -> f.path } } }
            catch (_: CampusException) { /* The assignment page is another student-facing source. */ }
        }
        var classicFilesRead = review?.hasInstructions == true
        if (files.isEmpty() && attachments.isNullOrEmpty() && !classicFilesRead) {
            try {
                classic.assignmentFiles(course, id, item.title).associateByTo(files) { it.path }
                classicFilesRead = true
            } catch (_: CampusException) { /* The REST content can still be read. */ }
        }
        check()
        val instructions = HtmlText.plain(html).ifBlank { review?.instructions.orEmpty() }.ifBlank { item.instructions }
        val assignment = item.copy(contentId = id, courseKey = course.id, courseCode = course.courseId,
            instructions = instructions, submitted = review?.submitted ?: item.submitted)
        return BbHomeworkInfo(assignment, files.values.toList(), review?.grade, review?.feedback,
            partial = review?.submitted == null || (attachments == null && !classicFilesRead),
            submittedFiles = review?.submittedFiles.orEmpty(), feedbackFiles = review?.feedbackFiles.orEmpty())
    }

    private fun attachment(path: String, title: String, item: JSONObject): BbResource? {
        val id = item.optStringOrNull("id") ?: return null
        return BbResource("$path/attachments/${segment(id)}/download", item.optStringOrNull("fileName") ?: title,
            title, item.optStringOrNull("mimeType") ?: "application/octet-stream")
    }

    fun resources(course: BbCourse, checkActive: () -> Unit = {}): BbResources {
        val root = coursePath(course) + "/contents"
        val folders = ArrayDeque<Pair<String, String?>>()
        val visited = HashSet<String>()
        val files = LinkedHashMap<String, BbResource>()
        var incomplete = false
        folders.add(root to null)
        while (folders.isNotEmpty()) {
            checkActive()
            val (folder, parent) = folders.removeFirst()
            val classicItems = lazy { parent?.let { classic.folderItems(course, it) }.orEmpty() }
            val children = try { pages(folder, checkActive) } catch (e: CampusException) {
                if (folder == root) throw e
                incomplete = true
                continue
            }
            for (content in children) {
                checkActive()
                if (content.optJSONObject("availability")?.optString("available") == "No") continue
                val id = content.optStringOrNull("id")
                if (id == null) {
                    incomplete = true
                    continue
                }
                if (!visited.add(id)) continue
                val path = "$root/${segment(id)}"
                val title = content.optStringOrNull("title") ?: "课程资料"
                val handler = content.optJSONObject("contentHandler")?.optString("id").orEmpty()
                if (content.optBoolean("hasChildren") || handler == "resource/x-bb-folder") folders.add("$path/children" to id)
                if (handler == "resource/x-bb-folder") continue
                val body = content.optStringOrNull("body").orEmpty()
                val assignment = handler.contains("assignment", ignoreCase = true)
                if (assignment) {
                    val text = HtmlText.plain(body)
                    if (text.isNotBlank()) files[path] = BbResource(path, "$title.txt", title, "text/plain", text)
                }
                val bodyLinks = classic.links(Jsoup.parseBodyFragment(body), title)
                val embedded = LinkedHashMap<String, BbResource>()
                bodyLinks.associateByTo(embedded) { it.path }
                if (assignment || handler in setOf("resource/x-bb-file", "resource/x-bb-document", "resource/x-bb-blankpage")) {
                    var apiFailed = false
                    val attachments = try { pages("$path/attachments", checkActive) } catch (_: CampusException) {
                        apiFailed = true
                        emptyList()
                    }
                    if (attachments.isEmpty()) {
                        checkActive()
                        val item = try { classicItems.value[id] } catch (_: CampusException) { null }
                        if (item != null) classic.links(item, title).associateByTo(embedded) { it.path }
                        if (assignment && embedded.isEmpty() && apiFailed) {
                            try { classic.assignmentFiles(course, id, title).associateByTo(embedded) { it.path } }
                            catch (_: CampusException) { incomplete = true }
                        } else if (item == null && apiFailed && embedded.isEmpty()) incomplete = true
                    }
                    for (item in attachments) {
                        val file = attachment(path, title, item)
                        if (file == null) incomplete = true else files[file.path] = file
                    }
                }
                files.putAll(embedded)
            }
        }
        return BbResources(files.values.toList(), incomplete)
    }

    fun download(file: BbResource, output: OutputStream, checkActive: () -> Unit = {}): String? {
        checkActive()
        if (file.text != null) {
            output.write(file.text.toByteArray(Charsets.UTF_8))
            return file.mime
        }
        val uri = origin.resolve(file.path).normalize()
        if (!sameOrigin(uri)) throw CampusException("附件地址不属于当前 BB")
        return http.download(uri.toString(), output, file.mime.equals("text/html", ignoreCase = true), checkActive)
    }

    internal fun pages(path: String, checkActive: () -> Unit = {}): List<JSONObject> {
        val items = ArrayList<JSONObject>()
        val seen = HashSet<URI>()
        var next: URI? = origin.resolve("$path?limit=100")
        while (next != null) {
            checkActive()
            val uri = next
            if (!sameOrigin(uri) || uri.path != path || !seen.add(uri)) throw CampusException("BB 返回了无效的分页地址")
            val response = http.get(uri.toString(), mapOf("Accept" to "application/json"), followRedirects = false)
            if (response.code != 200) throw BbApiStatus(response.code)
            val page = runCatching { JSONObject(response.body) }.getOrNull() ?: throw CampusException("请重新登录 BB 后重试")
            val results = page.optJSONArray("results") ?: throw CampusException("课程内容格式有变化")
            for (i in 0 until results.length()) items += results.optJSONObject(i) ?: throw CampusException("课程内容格式有变化")
            next = page.optJSONObject("paging")?.optStringOrNull("nextPage")?.let {
                bbNextPage(uri, it, origin, path) ?: throw CampusException("BB 返回了无效的分页地址")
            }
        }
        return items
    }

    private fun coursePath(course: BbCourse) = "/learn/api/public/v1/courses/${segment(course.id)}"
    private fun segment(id: String) = CampusHttp.encode(id)
    private fun sameOrigin(uri: URI) = uri.rawAuthority == origin.rawAuthority && uri.scheme == origin.scheme
}

/** Learn versions return either relative paths, absolute links, or a query for the next page. */
internal fun bbNextPage(current: URI, link: String, origin: URI, path: String): URI? =
    runCatching { if (link.startsWith("?")) current.resolve(current.rawPath + link) else current.resolve(link) }
        .getOrNull()?.takeIf { it.scheme == origin.scheme && it.rawAuthority == origin.rawAuthority && it.path == path && it.fragment == null }

internal class BbApiStatus(val status: Int) : CampusException("无法读取 BB 课程内容（HTTP $status）")

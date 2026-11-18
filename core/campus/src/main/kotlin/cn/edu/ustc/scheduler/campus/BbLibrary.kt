package cn.edu.ustc.scheduler.campus

import org.json.JSONObject
import org.jsoup.Jsoup
import java.io.OutputStream
import java.net.URI
import java.time.Instant
import java.time.LocalDateTime

data class BbAnnouncement(val id: String, val title: String, val text: String, val posted: LocalDateTime?, val dateLabel: String? = null)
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

    private val classic = BbClassic(http, origin)

    fun announcements(course: BbCourse, checkActive: () -> Unit = {}): List<BbAnnouncement> {
        val notices = try { pages(coursePath(course) + "/announcements", checkActive) }
            catch (e: BbApiStatus) {
                if (e.status !in setOf(400, 403, 404, 405, 501)) throw e
                return classic.announcements(course, checkActive)
            }
        return notices.filterNot { it.optBoolean("draft") }.map { notice ->
            val posted = (notice.optStringOrNull("created") ?: notice.optStringOrNull("modified"))
                ?.let { runCatching { LocalDateTime.ofInstant(Instant.parse(it), CAMPUS_ZONE) }.getOrNull() }
            BbAnnouncement(notice.getString("id"), notice.optStringOrNull("title") ?: "课程公告",
                HtmlText.plain(notice.optString("body")), posted)
        }.distinctBy { it.id }.sortedByDescending { it.posted }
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
                    if (attachments.isEmpty() && (assignment || apiFailed)) {
                        checkActive()
                        val item = try { classicItems.value[id] } catch (_: CampusException) { null }
                        if (item != null) classic.links(item, title).associateByTo(embedded) { it.path }
                        if (assignment && embedded.isEmpty() && apiFailed) {
                            try { classic.assignmentFiles(course, id, title).associateByTo(embedded) { it.path } }
                            catch (_: CampusException) { incomplete = true }
                        } else if (item == null && apiFailed && embedded.isEmpty()) incomplete = true
                    }
                    for (item in attachments) {
                        val attachmentId = item.optStringOrNull("id")
                        if (attachmentId == null) {
                            incomplete = true
                            continue
                        }
                        val download = "$path/attachments/${segment(attachmentId)}/download"
                        val name = item.optStringOrNull("fileName") ?: title
                        files[download] = BbResource(download, name, title, item.optStringOrNull("mimeType") ?: "application/octet-stream")
                    }
                }
                files.putAll(embedded)
            }
        }
        return BbResources(files.values.toList(), incomplete)
    }

    fun download(file: BbResource, output: OutputStream, checkActive: () -> Unit = {}) {
        checkActive()
        if (file.text != null) {
            output.write(file.text.toByteArray(Charsets.UTF_8))
            return
        }
        val uri = origin.resolve(file.path).normalize()
        if (!sameOrigin(uri)) throw CampusException("附件地址不属于当前 BB")
        http.download(uri.toString(), output, file.mime.equals("text/html", ignoreCase = true), checkActive)
    }

    private fun pages(path: String, checkActive: () -> Unit = {}): List<JSONObject> {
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

private class BbApiStatus(val status: Int) : CampusException("无法读取 BB 课程内容（HTTP $status）")

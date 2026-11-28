package cn.edu.ustc.scheduler.campus

import java.io.OutputStream
import java.net.URI
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONObject
import org.jsoup.Jsoup

/** Read the selected grade column through BB's grading entitlement, keeping attempts separate. */
class BbStudentSubmissions
internal constructor(
    private val library: BbLibrary,
    private val http: CampusHttp,
    private val origin: URI,
) {
    fun write(
        course: BbCourse,
        column: String,
        output: OutputStream,
        check: () -> Unit = {},
        progress: (Int, Int) -> Unit = { _, _ -> },
    ): Int {
        if (!course.canCollectSubmissions) throw CampusException("请刷新课程并使用有批阅权限的助教或教师账号")
        val base = "/learn/api/public/v1/courses/${segment(course.id)}"
        val path =
            "/learn/api/public/v2/courses/${segment(course.id)}/gradebook/columns/${segment(column)}/attempts"
        val attempts =
            try {
                    library.pages(path, check)
                } catch (e: BbApiStatus) {
                    if (e.status == 403) throw CampusException("BB 未授予当前账号批量读取这项作业的权限")
                    if (e.status == 401 || e.status in 301..303) throw NeedLoginException()
                    throw e
                }
                .filter {
                    it.optString("status") in
                        setOf("Completed", "NeedsGrading", "NeedsGradingAgain")
                }
                .distinctBy { it.getString("id") }
        if (attempts.isEmpty()) throw CampusException("这项作业还没有已提交的作业")
        var classic = false
        ZipOutputStream(output.buffered()).use { zip ->
            for ((i, attempt) in attempts.withIndex()) {
                check()
                progress(i + 1, attempts.size)
                val id = attempt.getString("id")
                val owner = attempt.optStringOrNull("userId") ?: "匿名"
                val folder = "${i + 1}-${safe(owner, 90)}-提交${safe(id, 90)}"
                val filesPath = "$base/gradebook/attempts/${segment(id)}/files"
                val files =
                    if (classic) null
                    else
                        try {
                            library
                                .pages(filesPath, check)
                                .distinctBy { it.getString("id") }
                                .map { f ->
                                    BbResource(
                                        "$filesPath/${segment(f.getString("id"))}/download",
                                        f.getString("name"),
                                        "",
                                        "application/octet-stream",
                                    )
                                }
                        } catch (e: BbApiStatus) {
                            if (e.status !in setOf(404, 405, 501)) throw e
                            classic = true
                            null
                        }
                val attachments = files ?: originalFiles(course.id, column, attempt)
                val text =
                    listOf("studentSubmission", "studentComments")
                        .mapNotNull { key ->
                            attempt
                                .optStringOrNull(key)
                                ?.let(HtmlText::plain)
                                ?.takeIf(String::isNotBlank)
                        }
                        .joinToString("\n\n")
                if (text.isNotBlank() || attachments.isEmpty()) {
                    zip.putNextEntry(ZipEntry("$folder/提交说明.txt"))
                    zip.write(text.ifBlank { "BB 的提交记录未列出正文或附件。" }.toByteArray())
                    zip.closeEntry()
                }
                for ((index, file) in attachments.withIndex()) {
                    check()
                    zip.putNextEntry(ZipEntry("$folder/${index + 1}-${safe(file.name)}"))
                    library.download(
                        file.copy(
                            mime = if (file.name.endsWith(".html", true)) "text/html" else file.mime
                        ),
                        zip,
                        check,
                    )
                    zip.closeEntry()
                }
            }
            check()
        }
        return attempts.size
    }

    // Learn Original predates the attempt-file REST endpoint. Read the files displayed on
    // its authorized grading page for this attempt, including each inline viewer attachment.
    private fun originalFiles(
        course: String,
        column: String,
        attempt: JSONObject,
    ): List<BbResource> {
        val id = attempt.getString("id")
        val courseId = segment(course)
        val attemptId = segment(id)
        val user = attempt.optStringOrNull("userId")
        val member =
            user?.let {
                val membership = get("/learn/api/public/v1/courses/$courseId/users/${segment(it)}")
                JSONObject(membership.body).optStringOrNull("id")
            }
        val query =
            "course_id=$courseId&attempt_id=$attemptId&outcomeDefinitionId=${segment(column)}" +
                (member?.let { "&courseMembershipId=${segment(it)}" } ?: "") +
                "&mode=inline&currentAttemptIndex=0&numAttempts=1"
        val response = get("/webapps/assignment/gradeAssignmentRedirector?$query")
        val doc = Jsoup.parse(response.body, response.url)
        val links = linkedMapOf<String, BbResource>()
        val viewers =
            Regex("""inlineView\(\s*event\s*,\s*['"]([^'"]+)['"]""")
                .findAll(doc.html())
                .map { it.groupValues[1] }
                .distinct()
                .toList()
        for (fileId in viewers) {
            val data =
                JSONObject(
                    get(
                            "/webapps/assignment/inlineView?course_id=$courseId&attempt_id=$attemptId&file_id=${segment(fileId)}"
                        )
                        .body
                )
            val url = target(data.getString("downloadUrl"))
            links[url] = BbResource(url, data.getString("fileName"), "", "application/octet-stream")
        }
        for (anchor in doc.select("a[href]")) {
            val uri = runCatching { URI(anchor.absUrl("href")) }.getOrNull() ?: continue
            if (
                uri.scheme != origin.scheme ||
                    uri.rawAuthority != origin.rawAuthority ||
                    !uri.path.orEmpty().matches(Regex("/webapps/assignment/+download")) ||
                    CampusHttp.queryParam(uri.toString(), "attempt_id") != id
            )
                continue
            val url = uri.toASCIIString()
            links.putIfAbsent(
                url,
                BbResource(
                    url,
                    CampusHttp.queryParam(url, "fileName") ?: anchor.text(),
                    "",
                    "application/octet-stream",
                ),
            )
        }
        if (
            links.isEmpty() &&
                doc.selectFirst(
                    "#currentAttempt, #currentAttempt_label, #submissionText, #submissionFiles"
                ) == null
        )
            throw CampusException("无法识别 BB 批阅页，请在课程成绩中心使用「作业文件下载」")
        return links.values.toList()
    }

    private fun get(path: String): HttpResult {
        val result = http.get(origin.resolve(path).toString())
        target(result.url)
        if (result.code != 200 || URI(result.url).path.startsWith("/webapps/login"))
            throw CampusException("无法读取 BB 批阅资料，请检查课程权限和登录状态")
        return result
    }

    private fun target(raw: String): String {
        val uri = origin.resolve(raw)
        if (uri.scheme != origin.scheme || uri.rawAuthority != origin.rawAuthority)
            throw CampusException("BB 批阅文件地址无效")
        return uri.toASCIIString()
    }

    private fun segment(id: String): String {
        require(
            id.isNotBlank() &&
                id != "." &&
                id != ".." &&
                id.none { it == '/' || it == '\\' || it.isISOControl() }
        )
        return CampusHttp.encode(id)
    }

    private fun safe(value: String, limit: Int = 220): String {
        val cleaned =
            value
                .map { if (it.isISOControl() || it in "/\\:*?\"<>|") '_' else it }
                .joinToString("")
                .trim()
                .trim('.')
        var bytes = 0
        return buildString {
                val points = cleaned.codePoints().iterator()
                while (points.hasNext()) {
                    val char = String(Character.toChars(points.nextInt()))
                    bytes += char.toByteArray(Charsets.UTF_8).size
                    if (bytes > limit) break
                    append(char)
                }
            }
            .trimEnd('.', ' ')
            .ifBlank { "未命名" }
    }
}

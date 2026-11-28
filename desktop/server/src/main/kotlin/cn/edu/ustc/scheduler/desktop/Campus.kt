package cn.edu.ustc.scheduler.desktop

import cn.edu.ustc.scheduler.campus.*
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.IOException
import java.nio.file.*
import java.time.*
import java.util.Base64
import kotlin.concurrent.thread
import org.json.JSONArray
import org.json.JSONObject

internal fun receiveCampusLogin(
    input: BufferedReader,
    reply: BufferedWriter,
    update: (String) -> Unit,
    accept: (String) -> String,
): Boolean {
    for (line in input.lineSequence()) {
        when {
            line == "WOKE_LOGIN_READY" -> update("学校登录页已就绪，请在独立窗口完成认证")
            line == "WOKE_LOGIN_FAILED" -> update("学校页面未能载入，请检查校园网络，关闭窗口后重试")
            line.startsWith("WOKE_SIGNED_IN ") -> {
                update("正在确认校园登录")
                val message =
                    try {
                        accept(
                            String(
                                Base64.getDecoder().decode(line.substringAfter(' ')),
                                Charsets.UTF_8,
                            )
                        )
                    } catch (_: LinkageError) {
                        "校园认证组件加载失败，请重启蜗壳日程后重试"
                    } catch (_: Exception) {
                        "校园登录未完成，请检查校园网络后重试"
                    }
                update(message)
                try {
                    reply.write(message)
                    reply.newLine()
                    reply.flush()
                } catch (_: IOException) {
                    // The user can close the window while the service checks the session.
                }
                return true
            }
        }
    }
    return false
}

internal class Campus(
    private val db: Store,
    private val secrets: Secrets,
    private val endpoints: CampusEndpoints = CampusEndpoints(),
) {
    @Volatile
    var loginStatus = ""
        private set

    private var login: Thread? = null
    private var child: Process? = null
    private val cache = db.directory.resolve("downloads")
    private val exports = db.directory.resolve("exports")
    private val archiveLifetime = Duration.ofHours(1).toMillis()

    @Synchronized
    fun signIn() {
        if (login?.isAlive == true) return
        loginStatus = "请在科大登录窗口完成认证"
        val proc =
            javaProcess("campus-login").redirectError(ProcessBuilder.Redirect.DISCARD).start()
        child = proc
        login =
            thread(isDaemon = true) {
                try {
                    val handled =
                        proc.inputStream.bufferedReader(Charsets.UTF_8).use { input ->
                            proc.outputStream.bufferedWriter(Charsets.UTF_8).let { reply ->
                                receiveCampusLogin(input, reply, { loginStatus = it }) { token ->
                                    if (!CasClient(CampusHttp(), token, endpoints.cas).isValid()) {
                                        "学校未确认此次登录，请关闭窗口后重新登录"
                                    } else if (secrets.save("campus", token)) {
                                        "已登录"
                                    } else {
                                        "已登录（本次运行有效）"
                                    }
                                }
                            }
                        }
                    val exit = proc.waitFor()
                    if (!handled) loginStatus = if (exit == 0) "登录窗口已关闭，请重新打开" else "登录窗口意外退出，请重新打开"
                } catch (_: IOException) {
                    loginStatus = "与登录窗口的连接中断，请重新打开"
                } finally {
                    proc.destroy()
                }
            }
    }

    fun close() {
        child?.destroy()
    }

    fun loginStatusExpired() {
        secrets.save("campus", "")
        loginStatus = "校园会话已过期，请重新登录"
    }

    @Volatile
    var networkStatus = "尚未检查"
        private set

    fun checkNetwork(): JSONObject {
        networkStatus =
            try {
                val resp =
                    CampusHttp(timeoutMillis = 8000)
                        .get(EamsClient.DEFAULT_BASE, followRedirects = false)
                if (resp.code in 200..399) "教务网站可达" else "教务网站返回 HTTP ${resp.code}"
            } catch (_: Exception) {
                "无法连接教务网站，请检查校园网连接"
            }
        return obj("message" to networkStatus)
    }

    fun connected() = secrets.read("campus").isNotEmpty()

    private fun token() = secrets.read("campus").also { require(it.isNotBlank()) { "请先登录科大账号" } }

    private fun client(): BbClient {
        val http = CampusHttp()
        return BbClient(http, CasClient(http, token(), endpoints.cas), endpoints.bb).apply {
            login()
        }
    }

    @Synchronized
    fun sync(): JSONObject {
        val generation = db.generation
        val prev = db.get("campus", "snapshot")?.let { SnapshotCodec.decode(it.toString()) }
        val next =
            CampusSync(endpoints)
                .run(token(), prev, LocalDate.now(zone), System.currentTimeMillis())
        val encoded = JSONObject(SnapshotCodec.encode(next))
        db.transaction {
            require(db.generation == generation) { "备份已恢复，请重新同步" }
            val ids = mutableSetOf<String>()
            for (e in next.events) {
                val id = "campus:" + e.id
                ids.add(id)
                db.event(
                    obj(
                        "title" to e.title,
                        "kind" to
                            when (e.kind) {
                                EventKind.COURSE -> "课程"
                                EventKind.EXAM -> "考试"
                                EventKind.DEADLINE -> "截止"
                                else -> "活动"
                            },
                        "start" to e.start.toString(),
                        "minutes" to
                            Duration.between(e.start, e.end).toMinutes().coerceIn(0, 10080),
                        "source" to "校园同步",
                        "notes" to e.detail,
                        "location" to e.location,
                    ),
                    id,
                )
            }
            db.list("events")
                .map { it.getString("id") }
                .filter { it.startsWith("campus:") && it !in ids }
                .forEach { db.remove("events", it) }
            for (a in next.bb) {
                val id = "bb:" + a.id
                val start = a.due?.toString() ?: db.get("events", id)?.optString("start").orEmpty()
                db.event(
                    obj(
                        "title" to a.title,
                        "kind" to "截止",
                        "start" to start,
                        "source" to "Blackboard",
                        "notes" to a.instructions,
                    ),
                    id,
                )
                if (a.submitted != null) {
                    val date = start.take(10)
                    db.put(
                        "states",
                        id + "@" + date,
                        obj(
                            "event" to id,
                            "date" to date,
                            "state" to if (a.submitted == true) "done" else "open",
                        ),
                    )
                }
            }
            next.bbKnown?.let { known ->
                for (event in db.list("events")) {
                    val id = event.getString("id")
                    if (!id.startsWith("bb:")) continue
                    val start = event.optString("start")
                    val stamp =
                        start
                            .takeIf { it.isNotEmpty() }
                            ?.let {
                                LocalDateTime.parse(it).atZone(zone).toInstant().toEpochMilli()
                            } ?: 0
                    val complete =
                        db.get("states", id + "@" + start.take(10))?.optString("state") == "done"
                    if (
                        cn.edu.ustc.scheduler.feature.campus.BbCleanup.removable(
                            id,
                            complete,
                            stamp,
                            known,
                            next.syncedAt,
                        )
                    )
                        db.remove("events", id)
                }
            }
            db.put("campus", "snapshot", encoded)
        }
        return obj("sources" to encoded.getJSONArray("sources"))
    }

    fun roster(): JSONObject {
        val read = client().enrolledCourses()
        db.transaction {
            val previous = db.list("courses").associateBy { it.getString("id") }
            if (!read.incomplete) previous.keys.forEach { db.remove("courses", it) }
            for (c in read.courses) {
                if (previous[c.id]?.optBoolean("canCollect") != c.canCollectSubmissions)
                    db.remove("sections", c.id + "/作业")
            }
            for (c in read.courses) db.put(
                "courses",
                c.id,
                obj(
                    "name" to c.name,
                    "code" to c.courseId,
                    "role" to c.courseRole,
                    "canCollect" to c.canCollectSubmissions,
                    "term" to c.term?.name.orEmpty(),
                    "termStart" to c.term?.start?.toString(),
                    "termEnd" to c.term?.end?.toString(),
                    "datedRoster" to true,
                    "period" to c.period(LocalDate.now(zone)).label,
                ),
            )
        }
        return obj("rows" to JSONArray(courseList()), "partial" to read.incomplete)
    }

    private fun resource(r: BbResource): JSONObject {
        val id = digest(r.path + "\n" + r.name)
        db.put(
            "resources",
            id,
            obj(
                "path" to r.path,
                "name" to r.name,
                "section" to r.section,
                "mime" to r.mime,
                "text" to r.text,
            ),
        )
        return obj("id" to id, "title" to r.name, "text" to r.section)
    }

    private fun course(id: String): BbCourse {
        val row = db.get("courses", id) ?: error("课程不存在")
        return row.asCourse()
    }

    private fun JSONObject.asCourse() = BbCourse(
        getString("id"), optString("code"), optString("name"),
        BbTerm(optString("term"), optString("termStart").takeIf { it.isNotBlank() }?.let(LocalDate::parse),
            optString("termEnd").takeIf { it.isNotBlank() }?.let(LocalDate::parse)),
        optString("role"),
    )

    fun courseList(today: LocalDate = LocalDate.now(zone)): List<JSONObject> =
        db.list("courses").map { row -> row.asCourse() to row }
            .sortedWith(compareBy(courseListOrder) { it.first })
            .map { (course, row) ->
                val period = course.period(today)
                if (period != CoursePeriod.UNKNOWN || row.optBoolean("datedRoster") || row.optString("period").isBlank())
                    row.put("period", period.label)
                row.put("staffLabel", course.staffLabel)
            }

    fun section(id: String, tab: String): JSONObject {
        val c = course(id)
        val bb = client()
        var partial = false
        val cached = db.get("sections", id + "/" + tab)?.optJSONArray("rows")?.objects().orEmpty()
        val rows =
            when (tab) {
                "公告" ->
                    bb.library.announcements(c).map { a ->
                        obj(
                            "id" to a.id,
                            "title" to a.title,
                            "text" to a.text,
                            "meta" to a.posted?.toString(),
                            "files" to JSONArray(a.attachments.map(::resource)),
                        )
                    }
                "成绩" ->
                    bb.library.grades(c).map { g ->
                        obj(
                            "id" to g.id,
                            "title" to g.title,
                            "text" to listOfNotNull(g.value, g.possible).joinToString(" / "),
                            "meta" to g.status,
                        )
                    }
                "资源" ->
                    bb.library.resources(c).let {
                        partial = it.incomplete
                        it.files.map(::resource)
                    }
                "作业" -> {
                    val monday =
                        db.get("campus", "snapshot")
                            ?.optJSONObject("semester")
                            ?.optString("firstMonday")
                            ?.takeIf { it.isNotBlank() }
                            ?.let(LocalDate::parse)
                    val items = bb.library.assignments(c, monday) {}
                    partial = items.incomplete
                    items.items.map { a ->
                        if (c.canCollectSubmissions)
                            return@map obj(
                                "id" to a.id,
                                "title" to a.title,
                                "text" to a.instructions,
                                "due" to a.due?.toString(),
                            )
                        val detail =
                            try {
                                bb.library.homework(c, a) {}
                            } catch (e: NeedLoginException) {
                                throw e
                            } catch (_: java.io.IOException) {
                                partial = true
                                cached
                                    .firstOrNull { it.optString("id") == a.id }
                                    ?.let {
                                        return@map it
                                    }
                                BbHomeworkInfo(a, emptyList(), partial = true)
                            }
                        partial = partial || detail.partial
                        obj(
                            "id" to a.id,
                            "title" to a.title,
                            "text" to
                                listOfNotNull(
                                        detail.assignment.instructions,
                                        detail.grade?.let { "分数 " + it },
                                        detail.feedback,
                                    )
                                    .filter { it.isNotBlank() }
                                    .joinToString("\n"),
                            "meta" to
                                when (detail.assignment.submitted) {
                                    true -> "已交"
                                    false ->
                                        if (a.due?.isBefore(LocalDateTime.now(zone)) == true)
                                            "逾期 · 未交"
                                        else "未交"
                                    null -> "提交状态待确认"
                                },
                            "due" to a.due?.toString(),
                            "url" to
                                bb.submission(c.id, detail.assignment.contentId, a.sourceType, a.id)
                                    .url,
                            "files" to
                                JSONArray(
                                    (detail.attachments +
                                            detail.submittedFiles +
                                            detail.feedbackFiles)
                                        .map(::resource)
                                ),
                        )
                    }
                }
                else -> throw IllegalArgumentException("课程栏目无效")
            }
        return db.put(
            "sections",
            id + "/" + tab,
            obj(
                "rows" to
                    JSONArray(
                        if (partial)
                            (rows + cached).distinctBy { it.optString("id", it.optString("title")) }
                        else rows
                    ),
                "partial" to partial,
            ),
        )
    }

    fun file(id: String): Pair<Path, String> {
        require(id.matches(Regex("[0-9a-f]{64}")))
        val r = db.get("resources", id) ?: throw IllegalArgumentException("文件不存在")
        Files.createDirectories(cache)
        val target = cache.resolve(id)
        if (!Files.exists(target)) {
            val temp = Files.createTempFile(cache, "download-", null)
            try {
                val resource =
                    BbResource(
                        r.getString("path"),
                        r.getString("name"),
                        r.optString("section"),
                        r.optString("mime"),
                        r.optString("text").takeIf { it.isNotEmpty() },
                    )
                Files.newOutputStream(temp).use { client().library.download(resource, it) }
                Files.move(
                    temp,
                    target,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING,
                )
            } finally {
                Files.deleteIfExists(temp)
            }
        }
        return target to r.getString("name")
    }

    fun bundle(ids: List<String>): String {
        require(ids.isNotEmpty() && ids.size <= 5000) { "请选择 1 至 5000 个课程文件" }
        return createArchive { output ->
            java.util.zip.ZipOutputStream(output).use { zip ->
                for ((index, key) in ids.distinct().withIndex()) {
                    val (path, name) = file(key)
                    val safe =
                        name
                            .map { if (it.isISOControl() || it in "/\\:*?\"<>|") '_' else it }
                            .joinToString("")
                            .take(160)
                    zip.putNextEntry(java.util.zip.ZipEntry("${index+1}-$safe"))
                    Files.newInputStream(path).use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
        }
    }

    fun submissions(id: String, column: String): JSONObject {
        val course = course(id)
        var attempts = 0
        val key = createArchive { output ->
            attempts = client().library.submissions.write(course, column, output)
        }
        return obj("url" to "/api/archive/$key", "attempts" to attempts)
    }

    private fun createArchive(write: (java.io.OutputStream) -> Unit): String {
        Files.createDirectories(exports)
        val id = nonce()
        val archive = exports.resolve(id)
        try {
            Files.newOutputStream(archive, StandardOpenOption.CREATE_NEW).use(write)
        } catch (e: Exception) {
            Files.deleteIfExists(archive)
            throw e
        }
        return id
    }

    fun pruneArchives() {
        if (!Files.isDirectory(exports)) return
        val cutoff = System.currentTimeMillis() - archiveLifetime
        Files.list(exports).use { paths ->
            paths.filter { it.toFile().lastModified() <= cutoff }.forEach(Files::deleteIfExists)
        }
    }

    fun archive(id: String): Path {
        require(id.matches(Regex("[A-Za-z0-9_-]{43}")))
        val file = exports.resolve(id)
        if (file.toFile().lastModified() <= System.currentTimeMillis() - archiveLifetime)
            Files.deleteIfExists(file)
        require(Files.isRegularFile(file)) { "下载已过期，请重新准备" }
        return file
    }

    fun clearFiles() {
        for (dir in listOf(cache, exports)) if (Files.isDirectory(dir))
            Files.list(dir).use { paths -> paths.forEach(Files::deleteIfExists) }
    }
}

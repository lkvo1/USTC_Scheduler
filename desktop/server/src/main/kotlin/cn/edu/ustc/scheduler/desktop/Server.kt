package cn.edu.ustc.scheduler.desktop

import cn.edu.ustc.scheduler.RuleParser
import cn.edu.ustc.scheduler.campus.NeedLoginException
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.*
import java.nio.file.*
import java.security.SecureRandom
import java.time.LocalDate
import java.util.*
import java.util.concurrent.*
import org.json.JSONArray
import org.json.JSONObject

internal fun nonce() =
    Base64.getUrlEncoder()
        .withoutPadding()
        .encodeToString(ByteArray(32).also(SecureRandom()::nextBytes))

internal val VERSION: String = Service::class.java.`package`.implementationVersion ?: "dev"

internal class Service(
    val db: Store,
    port: Int,
    private val control: String,
    private val onStop: () -> Unit,
) : AutoCloseable {
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", port), 32)
    val origin = "http://127.0.0.1:${server.address.port}"
    private val cookie = "woke_${server.address.port}"
    private val tickets = ConcurrentHashMap<String, Long>()
    private val sessions = ConcurrentHashMap<String, Long>()
    private val workers = Executors.newCachedThreadPool()
    private val background = Executors.newScheduledThreadPool(2)
    private val secrets = Secrets(db.directory)
    private val drive = DeviceSync(db, secrets)
    private val imports = Imports(db, secrets)
    private val campus = Campus(db, secrets)
    private val sources = Sources(db, secrets)
    private val devPort = System.getenv("WOKE_VITE_PORT")?.toIntOrNull()

    fun start() {
        server.executor = workers
        server.createContext("/") { exchange ->
            try {
                handle(exchange)
            } catch (e: NeedLoginException) {
                campus.loginStatusExpired()
                exchange.error(409, "校园会话已过期，请重新登录")
            } catch (e: IllegalArgumentException) {
                exchange.error(
                    400,
                    e.message?.takeIf { it.any { c -> c.code in 0x4e00..0x9fff } } ?: "请检查填写的内容",
                )
            } catch (e: cn.edu.ustc.scheduler.triage.TriageApiException) {
                val message =
                    if (e.status == 401 || e.status == 403) "模型鉴权失败，请检查个人密钥和模型权限"
                    else "模型服务未完成请求，请检查服务地址、模型名称和网络"
                exchange.error(502, message)
            } catch (e: cn.edu.ustc.scheduler.campus.CampusException) {
                exchange.error(502, e.message ?: "BB 读取失败")
            } catch (_: org.json.JSONException) {
                exchange.error(400, "数据格式无效")
            } catch (e: Exception) {
                if (exchange.responseCode < 0)
                    System.err.println("请求失败 · " + e.javaClass.simpleName)
                exchange.error(503, "操作未完成，请检查本机服务或校园网络后重试")
            } finally {
                exchange.close()
            }
        }
        server.start()
        background.scheduleWithFixedDelay({ runCatching { campus.pruneArchives() } }, 0, 1, TimeUnit.HOURS)
        background.scheduleWithFixedDelay({ runCatching { drive.sync() } }, 10, 60, TimeUnit.SECONDS)
        background.scheduleWithFixedDelay(
            { runCatching { imports.process() } },
            1,
            5,
            TimeUnit.SECONDS,
        )
        background.scheduleWithFixedDelay(
            { runCatching { sources.tick() } },
            5,
            30,
            TimeUnit.SECONDS,
        )
    }

    fun ticket(): String {
        val now = System.currentTimeMillis()
        tickets.entries.removeIf { it.value < now }
        return nonce().also { tickets[it] = now + 60000 }
    }

    private fun firstMonday() =
        db.get("campus", "snapshot")
            ?.optJSONObject("semester")
            ?.optString("firstMonday")
            ?.takeIf { it.isNotBlank() }
            ?.let(LocalDate::parse)

    private fun state() =
        obj(
            "events" to JSONArray(db.list("events")),
            "states" to JSONArray(db.list("states")),
            "jobs" to JSONArray(imports.jobs()),
            "sources" to JSONArray(db.list("sources")),
            "courses" to JSONArray(campus.courseList()),
            "model" to imports.publicSettings(),
            "drive" to drive.status(),
            "campus" to
                obj(
                    "connected" to campus.connected(),
                    "network" to campus.networkStatus,
                    "message" to campus.loginStatus,
                    "sources" to db.get("campus", "snapshot")?.optJSONArray("sources"),
                ),
            "version" to VERSION,
            "online" to System.currentTimeMillis(),
            "directory" to db.directory.toString(),
        )

    private fun handle(x: HttpExchange) {
        val path = x.requestURI.path
        val method = x.requestMethod
        x.responseHeaders.apply {
            set("X-Content-Type-Options", "nosniff")
            set("Referrer-Policy", "no-referrer")
            set("Cache-Control", "no-store")
            val dev = if (devPort != null) " ws://127.0.0.1:$devPort" else ""
            set(
                "Content-Security-Policy",
                "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; connect-src 'self'$dev; object-src 'none'; frame-src 'self'; frame-ancestors 'self'; base-uri 'none'; form-action 'self'",
            )
        }
        if (x.requestHeaders.getFirst("Host") != origin.removePrefix("http://"))
            return x.error(403, "本机地址不匹配")
        if (path == "/api/health" && method == "GET")
            return x.json(obj("version" to VERSION, "ready" to true))
        if (path == "/control/identity" && method == "GET") {
            val challenge = x.requestURI.rawQuery.orEmpty()
            require(challenge.matches(Regex("[A-Za-z0-9_-]{43}")))
            return x.json(obj("proof" to proof(control, challenge)))
        }
        if (path.startsWith("/control/")) {
            if (method != "POST" || x.requestHeaders.getFirst("X-Woke-Control") != control)
                return x.error(403, "启动器身份无效")
            return when (path) {
                "/control/open" -> x.json(obj("ticket" to ticket()))
                "/control/status" -> x.json(obj("version" to VERSION, "ready" to true))
                "/control/stop" -> {
                    x.json(obj("ok" to true))
                    onStop()
                }
                else -> x.error(404, "没有此操作")
            }
        }
        if (path == "/launch" && method == "GET") {
            val token = x.requestURI.rawQuery.orEmpty().removePrefix("ticket=")
            val now = System.currentTimeMillis()
            if ((tickets.remove(token) ?: 0) < now) return x.error(403, "启动链接已过期，请重新打开蜗壳日程")
            sessions.entries.removeIf { it.value < now }
            val session = nonce()
            sessions[session] = now + 7 * 86400000L
            x.responseHeaders.add(
                "Set-Cookie",
                "$cookie=$session; HttpOnly; SameSite=Strict; Path=/",
            )
            x.responseHeaders.set("Location", "/")
            x.sendResponseHeaders(303, -1)
            return
        }
        if (!path.startsWith("/api/")) {
            if (method != "GET") return x.error(405, "请求方式无效")
            return static(x, path)
        }
        val token =
            x.requestHeaders
                .getFirst("Cookie")
                .orEmpty()
                .split(';')
                .map { it.trim() }
                .firstOrNull { it.startsWith("$cookie=") }
                ?.substringAfter('=')
        if (token == null || (sessions[token] ?: 0) < System.currentTimeMillis())
            return x.error(401, "请通过蜗壳日程启动器重新打开")
        if (method == "GET") {
            when {
                path == "/api/state" -> x.json(state())
                path == "/api/backup" -> x.json(db.backup())
                path == "/api/calendar.ics" -> {
                    x.responseHeaders.set("Content-Disposition", "attachment; filename=woke.ics")
                    x.bytes(
                        "text/calendar; charset=utf-8",
                        db.transaction { calendar(db.list("events"), db.list("states")) },
                    )
                }
                path.startsWith("/api/jobs/") ->
                    x.json(
                        imports.jobs().firstOrNull {
                            it.getString("id") == path.substringAfterLast('/')
                        } ?: return x.error(404, "找不到识别记录")
                    )
                path == "/api/updates" -> updates(x)
                path.startsWith("/api/archive/") -> {
                    val file = campus.archive(path.substringAfterLast('/'))
                    val name =
                        cn.edu.ustc.scheduler.campus.CampusHttp.queryParam(
                                x.requestURI.toString(),
                                "name",
                            )
                            ?.takeIf { it.endsWith(".zip") }
                            ?.map { if (it.isISOControl() || it in "/\\:*?\"<>|") '_' else it }
                            ?.joinToString("")
                            ?.takeLast(150) ?: "woke-course.zip"
                    x.responseHeaders.set(
                        "Content-Disposition",
                        "attachment; filename*=UTF-8''" +
                            URLEncoder.encode(name, Charsets.UTF_8).replace("+", "%20"),
                    )
                    x.responseHeaders.set("Content-Type", "application/zip")
                    x.sendResponseHeaders(200, Files.size(file))
                    try {
                        Files.newInputStream(file).use { it.copyTo(x.responseBody) }
                    } finally {
                        Files.deleteIfExists(file)
                    }
                }
                path.startsWith("/api/file/") -> {
                    val (file, name) = campus.file(path.substringAfterLast('/'))
                    val pdf =
                        name.endsWith(".pdf", true) &&
                            Files.newInputStream(file).use { String(it.readNBytes(5)) == "%PDF-" }
                    val disposition =
                        if (pdf && x.requestURI.query != "download") "inline" else "attachment"
                    x.responseHeaders.set(
                        "Content-Disposition",
                        "$disposition; filename*=UTF-8''" +
                            URLEncoder.encode(name, Charsets.UTF_8).replace("+", "%20"),
                    )
                    x.responseHeaders.set(
                        "Content-Type",
                        if (pdf) "application/pdf" else "application/octet-stream",
                    )
                    x.sendResponseHeaders(200, Files.size(file))
                    Files.newInputStream(file).use { it.copyTo(x.responseBody) }
                }
                else -> x.error(404, "没有此操作")
            }
            return
        }
        if (method != "POST" || x.requestHeaders.getFirst("Origin") != origin)
            return x.error(403, "写入请求来源无效")
        if (x.requestHeaders.getFirst("Content-Type")?.substringBefore(';') != "application/json")
            return x.error(415, "请使用 JSON")
        val bytes = x.requestBody.readNBytes(16 * 1024 * 1024 + 1)
        if (bytes.size > 16 * 1024 * 1024) return x.error(413, "导入文件过大")
        val a = JSONObject(String(bytes, Charsets.UTF_8))
        val id = a.optString("id")
        val result: Any =
            when (path) {
                "/api/event" ->
                    if (id.isEmpty()) db.event(a)
                    else
                        db.transaction {
                            require(db.get("events", id) != null) { "日程已删除" }
                            db.event(a, id)
                        }
                "/api/delete" ->
                    db.transaction {
                        db.remove("events", id)
                        db.list("states")
                            .filter { it.optString("event") == id }
                            .forEach { db.remove("states", it.getString("id")) }
                        obj()
                    }
                "/api/mark" ->
                    db.transaction {
                        require(db.get("events", id) != null)
                        val date = a.getString("date")
                        if (date.isNotEmpty()) LocalDate.parse(date)
                        val status = a.getString("state")
                        require(status in setOf("done", "skip", "open"))
                        db.put(
                            "states",
                            "$id@$date",
                            obj("event" to id, "date" to date, "state" to status),
                        )
                    }
                "/api/preview" ->
                    JSONArray(
                        RuleParser.extract(
                                a.getString("text").take(32000),
                                "粘贴文字",
                                System.currentTimeMillis(),
                                RuleParser.Options().apply { firstTeachingMonday = firstMonday() },
                            )
                            .map { it.entry() }
                    )
                "/api/import" ->
                    db.transaction {
                        val receipt = db.importRows(a.getJSONArray("rows").objects())
                        db.put("receipts", UUID.randomUUID().toString(), receipt)
                    }
                "/api/drive/setup" -> drive.configure(a)
                "/api/drive/sync" -> drive.sync()
                "/api/model" -> imports.configure(a)
                "/api/models" -> imports.models()
                "/api/image" -> imports.enqueue(a)
                "/api/job/confirm" -> imports.confirm(id, a.getJSONArray("indices"))
                "/api/job/delete" -> {
                    db.remove("jobs", id)
                    obj()
                }
                "/api/job/retry" ->
                    db.transaction {
                        db.get("jobs", id)
                            ?.takeIf { it.has("encrypted") }
                            ?.let { db.put("jobs", id, it.put("next", 0)) }
                        obj()
                    }
                "/api/source" -> sources.add(a)
                "/api/source/check" -> {
                    sources.check(id)
                    obj()
                }
                "/api/source/delete" ->
                    db.transaction {
                        db.remove("sources", id)
                        db.remove("sourceCache", id)
                        obj()
                    }
                "/api/campus/login" -> {
                    campus.signIn()
                    obj()
                }
                "/api/campus/check" -> campus.checkNetwork()
                "/api/campus/sync" -> campus.sync()
                "/api/course/submissions" -> campus.submissions(id, a.getString("column"))
                "/api/campus/roster" -> campus.roster()
                "/api/course" ->
                    if (a.optBoolean("cacheOnly"))
                        db.get("sections", id + "/" + a.getString("tab")) ?: JSONObject.NULL
                    else if (a.optBoolean("refresh")) campus.section(id, a.getString("tab"))
                    else
                        db.get("sections", id + "/" + a.getString("tab"))
                            ?: campus.section(id, a.getString("tab"))
                "/api/file/cache" -> obj("size" to Files.size(campus.file(id).first))
                "/api/files/bundle" -> {
                    val ids = a.getJSONArray("ids")
                    obj(
                        "url" to
                            "/api/archive/" +
                                campus.bundle((0 until ids.length()).map(ids::getString))
                    )
                }
                "/api/cache/clear" -> {
                    campus.clearFiles()
                    obj()
                }
                "/api/restore" -> drive.restore(a)
                else -> return x.error(404, "没有此操作")
            }
        x.json(result)
    }

    private fun updates(x: HttpExchange) {
        x.responseHeaders.set("Content-Type", "text/event-stream")
        x.sendResponseHeaders(200, 0)
        var previous = ""
        repeat(60) {
            val current =
                obj("jobs" to JSONArray(imports.jobs()), "login" to campus.loginStatus, "drive" to drive.status()).toString()
            val message = if (current != previous) "data: $current\n\n" else ": online\n\n"
            x.responseBody.write(message.toByteArray())
            x.responseBody.flush()
            previous = current
            Thread.sleep(2000)
        }
    }

    private fun static(x: HttpExchange, path: String) {
        require(!path.contains("..") && !path.contains('\\') && path.startsWith("/"))
        if (devPort != null) {
            val url = URI("http", "127.0.0.1:" + devPort, path, x.requestURI.query, null).toURL()
            val c = url.openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            try {
                if (c.responseCode != 200) return x.error(404, "页面资源不存在")
                x.bytes(
                    c.contentType ?: "application/octet-stream",
                    c.inputStream.use { it.readBytes() },
                )
            } finally {
                c.disconnect()
            }
            return
        }
        val file = if (path == "/") "/index.html" else path
        val data =
            javaClass.getResourceAsStream("/site$file")?.use { it.readBytes() }
                ?: return x.error(404, "页面资源不存在")
        val type =
            when (file.substringAfterLast('.')) {
                "html" -> "text/html; charset=utf-8"
                "js" -> "text/javascript"
                "css" -> "text/css"
                "ttf" -> "font/ttf"
                "png" -> "image/png"
                "webp" -> "image/webp"
                "svg" -> "image/svg+xml"
                else -> "application/octet-stream"
            }
        x.bytes(type, data)
    }

    override fun close() {
        server.stop(0)
        workers.shutdownNow()
        background.shutdownNow()
        campus.close()
        db.close()
    }
}

private fun HttpExchange.bytes(type: String, data: ByteArray, status: Int = 200) {
    responseHeaders.set("Content-Type", type)
    sendResponseHeaders(status, data.size.toLong())
    responseBody.write(data)
}

private fun HttpExchange.json(value: Any) =
    bytes("application/json; charset=utf-8", value.toString().toByteArray())

private fun HttpExchange.error(code: Int, message: String) {
    if (responseCode == -1)
        bytes(
            "application/json; charset=utf-8",
            obj("error" to message).toString().toByteArray(),
            code,
        )
}

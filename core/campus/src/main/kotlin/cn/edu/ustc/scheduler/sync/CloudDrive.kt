package cn.edu.ustc.scheduler.sync

import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.Credentials
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.parser.Parser

class CloudDrive
internal constructor(
    private val login: String,
    private val password: String,
    library: String,
    base: String,
    private val maxBytes: Long = 32L * 1024 * 1024,
) {
    constructor(
        login: String,
        password: String,
        library: String,
    ) : this(login, password, library, "https://pan.ustc.edu.cn/seafdav/")

    private val directory =
        base
            .toHttpUrl()
            .newBuilder()
            .addPathSegment(
                library.trim().also {
                    require(it.isNotBlank() && it !in listOf(".", "..") && '/' !in it) {
                        "请填写个人资料库名称"
                    }
                }
            )
            .addPathSegment("")
            .build()

    private fun request(method: String, file: String = "", body: String? = null): String {
        val type = if (method == "PROPFIND") "application/xml" else "application/json"
        val payload = body?.toRequestBody(type.toMediaType())
        if (method == "PUT") require(checkNotNull(payload).contentLength() <= maxBytes) {
            "单设备同步文件超过 32 MiB，本次未上传"
        }
        val req =
            Request.Builder()
                .url(if (file.isEmpty()) directory else directory.resolve(file)!!)
                .header("Authorization", Credentials.basic(login, password, Charsets.UTF_8))
                .method(method, payload)
        if (method == "PROPFIND") req.header("Depth", "1")
        client.newCall(req.build()).execute().use { response ->
            if (!response.isSuccessful)
                throw IOException(
                    when (response.code) {
                        401,
                        403 -> "云盘拒绝访问，请核对 WebDAV 账号和专用密码"
                        404 -> "找不到资料库，请先在科大云盘新建同名个人资料库"
                        else -> "科大云盘返回 HTTP ${response.code}，稍后可重试"
                    }
                )
            val source = response.body?.source() ?: return ""
            require(!source.request(maxBytes + 1)) { "单设备同步文件超过 32 MiB" }
            return source.readUtf8()
        }
    }

    fun files(): List<String> {
        val body =
            request(
                "PROPFIND",
                body =
                    """<d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/></d:prop></d:propfind>""",
            )
        val doc = Jsoup.parse(body, "", Parser.xmlParser())
        require(doc.getAllElements().any { it.tagName().substringAfter(':') == "multistatus" }) {
            "云盘未返回 WebDAV 目录"
        }
        return doc.getAllElements()
            .filter { it.tagName().substringAfter(':') == "href" }
            .mapNotNull { element ->
                directory
                    .resolve(element.text())
                    ?.takeIf {
                        it.host == directory.host &&
                            it.encodedPath.substringBeforeLast('/') + "/" == directory.encodedPath
                    }
                    ?.pathSegments
                    ?.lastOrNull()
                    ?.takeIf { fileName.matches(it) }
            }
            .distinct()
    }

    fun pull(name: String): JSONObject {
        require(fileName.matches(name))
        return JSONObject(request("GET", name))
    }

    fun push(name: String, data: String) {
        require(fileName.matches(name))
        request("PUT", name, data)
    }

    companion object {
        private val fileName = Regex("woke-v1-[a-f0-9-]{36}\\.json")
        private val client =
            OkHttpClient.Builder()
                .followRedirects(false)
                .followSslRedirects(false)
                .callTimeout(40, TimeUnit.SECONDS)
                .build()
    }
}

/**
 * Fetch before entering the local write transaction. Mark publication only after a successful PUT.
 */
fun syncDrive(
    drive: CloudDrive,
    device: String,
    lastPublished: String,
    merge: (List<JSONObject>) -> JSONObject,
): String {
    val own = "woke-v1-$device.json"
    val names = drive.files()
    val peers = names.filterNot { it == own }.map(drive::pull)
    val content = stable(merge(peers))
    val checksum = fingerprint(content)
    if (own !in names || checksum != lastPublished) drive.push(own, content)
    return checksum
}

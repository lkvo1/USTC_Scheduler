package cn.edu.ustc.scheduler.campus

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/** One HTTP exchange. [url] is the address that produced this response, after any redirects. */
class HttpResult(
    val code: Int,
    val url: String,
    val headers: Map<String, List<String>>,
    val body: String,
) {
    fun header(name: String): String? =
        headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value?.firstOrNull()

    /**
     * The redirect target. USTC's access gateway puts stray double quotes into it, both around the
     * whole value (`"https://…"`) and in the middle (`"https://…/login"&__ag_skip_recaptcha=1`).
     * A literal quote is never valid in a URL (a real one is `%22`), so every quote is dropped.
     */
    val location: String? get() = header("Location")?.replace("\"", "")?.trim()?.takeIf { it.isNotEmpty() }

    val isRedirect: Boolean get() = code in 300..399 && location != null

    /** Absolute redirect target, resolved against this response's URL. */
    fun resolvedLocation(): String? = location?.let { URL(URL(url), it).toString() }
}

/** Thrown for transport failures and unexpected responses; messages never contain credentials. */
open class CampusException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * A minimal cookie-keeping client on HttpURLConnection. Redirects are followed by hand so that
 * cookies set on every hop are kept and callers can stop at a hop to read its Location header
 * (that is where CAS puts the service ticket).
 */
class CampusHttp(
    private val userAgent: String = DEFAULT_USER_AGENT,
    private val timeoutMillis: Int = 15_000,
) {
    private val cookies = CookieJar()

    fun setCookie(url: String, name: String, value: String) = cookies.set(url, name, value)

    fun cookie(url: String, name: String): String? = cookies.value(url, name)

    internal fun webFormCookies(url: String): List<String> = cookies.webFormCookies(url)

    fun get(url: String, headers: Map<String, String> = emptyMap(), followRedirects: Boolean = true): HttpResult =
        request("GET", url, headers, null, followRedirects)

    fun postForm(url: String, form: Map<String, String>, headers: Map<String, String> = emptyMap(), followRedirects: Boolean = true): HttpResult =
        request("POST", url, headers + ("Content-Type" to "application/x-www-form-urlencoded"), formBody(form), followRedirects)

    fun postJson(url: String, json: String, headers: Map<String, String> = emptyMap()): HttpResult =
        request("POST", url, headers + ("Content-Type" to "application/json;charset=UTF-8"), json, true)

    private fun request(
        method: String,
        startUrl: String,
        headers: Map<String, String>,
        body: String?,
        followRedirects: Boolean,
    ): HttpResult {
        var url = startUrl
        var currentMethod = method
        var currentBody = body
        repeat(MAX_REDIRECTS + 1) {
            val result = once(currentMethod, url, headers, currentBody)
            if (!followRedirects || !result.isRedirect) return result
            url = upgrade(result.resolvedLocation()!!)
            // Browsers turn a redirected POST into a GET; servers here expect the same.
            if (result.code != 307 && result.code != 308) {
                currentMethod = "GET"
                currentBody = null
            }
        }
        throw CampusException("重定向次数过多")
    }

    private fun connection(url: String, sessionCookies: Boolean = true): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = timeoutMillis
            readTimeout = timeoutMillis
            setRequestProperty("User-Agent", userAgent)
            setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9")
            if (sessionCookies) cookies.header(url)?.let { setRequestProperty("Cookie", it) }
        }

    /** Stream the authenticated attachment. Redirects to a CDN never receive the campus session. */
    internal fun download(startUrl: String, output: OutputStream, htmlFile: Boolean, checkActive: () -> Unit): String? {
        val origin = URI(startUrl)
        var target = origin
        repeat(MAX_REDIRECTS + 1) {
            checkActive()
            val sameOrigin = origin.scheme == target.scheme && origin.rawAuthority == target.rawAuthority
            if (target.userInfo != null || (!sameOrigin && target.scheme != "https")) throw CampusException("附件跳转地址无效")
            val conn = connection(target.toString(), sessionCookies = sameOrigin)
            try {
                conn.setRequestProperty("Accept-Encoding", "identity")
                val code = conn.responseCode
                if (sameOrigin) conn.headerFields.entries.filter { it.key.equals("Set-Cookie", ignoreCase = true) }
                    .flatMap { it.value }.forEach { cookies.receive(target.toString(), it) }
                if (code in listOf(301, 302, 303, 307, 308)) {
                    val location = conn.getHeaderField("Location") ?: throw CampusException("附件跳转缺少地址")
                    target = URI(upgrade(target.resolve(location).toString()))
                    return@repeat
                }
                if (code != 200) throw CampusException("附件下载失败（HTTP $code）")
                val loginPage = target.path.orEmpty().let { it.startsWith("/webapps/login") || it.startsWith("/cas/login") }
                if (loginPage || (!htmlFile && conn.contentType.orEmpty().startsWith("text/html", ignoreCase = true)))
                    throw CampusException("BB 返回了网页，请刷新登录后重试")
                val expected = conn.contentLengthLong
                var total = 0L
                conn.inputStream.use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        checkActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        total += count
                    }
                }
                if (expected >= 0 && expected != total) throw CampusException("附件下载不完整")
                return conn.contentType?.substringBefore(';')?.trim()
            } finally {
                conn.disconnect()
            }
        }
        throw CampusException("附件重定向次数过多")
    }

    private fun once(method: String, url: String, headers: Map<String, String>, body: String?): HttpResult {
        val uri = URI(url)
        val connection = try {
            connection(url)
        } catch (e: Exception) {
            throw CampusException("无法连接 ${uri.host}", e)
        }
        try {
            connection.requestMethod = method
            for ((name, value) in headers) connection.setRequestProperty(name, value)
            if (body != null) {
                connection.doOutput = true
                connection.outputStream.use { it.write(body.toByteArray(StandardCharsets.UTF_8)) }
            }
            val code = connection.responseCode
            val responseHeaders = connection.headerFields.filterKeys { it != null }
            responseHeaders.entries.filter { it.key.equals("Set-Cookie", ignoreCase = true) }
                .flatMap { it.value }.forEach { cookies.receive(url, it) }
            val stream: InputStream? = if (code >= 400) connection.errorStream else connection.inputStream
            val text = stream?.use { readLimited(it) } ?: ""
            return HttpResult(code, url, responseHeaders, text)
        } catch (e: IOException) {
            if (e is CampusException) throw e
            throw CampusException("访问 ${uri.host} 失败：${e.javaClass.simpleName}", e)
        } finally {
            connection.disconnect()
        }
    }

    private fun readLimited(stream: InputStream): String {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val read = stream.read(buffer)
            if (read < 0) break
            out.write(buffer, 0, read)
            if (out.size() > MAX_BODY_BYTES) throw CampusException("响应过大")
        }
        return out.toString(StandardCharsets.UTF_8.name())
    }

    companion object {
        const val DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"
        private const val MAX_REDIRECTS = 10
        private const val MAX_BODY_BYTES = 8 * 1024 * 1024

        fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

        /**
         * Android blocks cleartext HTTP for this app, and some USTC redirects (the access gateway's
         * CAS callback, the BB gate) point at http:// even though the same path works over TLS.
         */
        fun upgrade(url: String): String =
            if (url.startsWith("http://") && URL(url).host.let { it == "ustc.edu.cn" || it.endsWith(".ustc.edu.cn") }) {
                "https://" + url.removePrefix("http://")
            } else url

        fun formBody(form: Map<String, String>): String =
            form.entries.joinToString("&") { encode(it.key) + "=" + encode(it.value) }

        /** Reads one query parameter from an absolute or relative URL. */
        fun queryParam(url: String, name: String): String? {
            val query = url.substringAfter('?', "").substringBefore('#')
            for (pair in query.split('&')) {
                val key = pair.substringBefore('=')
                if (key == name) return java.net.URLDecoder.decode(pair.substringAfter('=', ""), "UTF-8")
            }
            return null
        }
    }
}

package cn.edu.ustc.scheduler.triage

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL

/** A failed judge call. [status] is null for transport failures. Messages never contain keys. */
class TriageApiException(val route: String, val status: Int?, detail: String) :
    IOException(if (status != null) "$route HTTP $status：${detail.take(120)}" else "$route 请求失败：${detail.take(120)}")

/**
 * POST-JSON helper shared by the LLM and Jev judges, modeled on Jev Chat's HttpJson: UTF-8
 * body, exponential backoff on 429/529, no retry on other 4xx. HTTPS only (loopback is allowed
 * so unit tests can use a local server), no redirects, bounded response size.
 */
class JsonHttp(
    private val connectTimeoutMs: Int = 10_000,
    private val readTimeoutMs: Int = 30_000,
    private val maxAttempts: Int = 3,
    private val sleep: (Long) -> Unit = { Thread.sleep(it) },
) {
    fun post(url: String, headers: Map<String, String>, body: JSONObject, route: String): JSONObject = request(url, headers, body, route)

    fun get(url: String, headers: Map<String, String>, route: String): JSONObject = request(url, headers, null, route)

    private fun request(url: String, headers: Map<String, String>, body: JSONObject?, route: String): JSONObject {
        val target = checkUrl(url, route)
        var attempt = 0
        var last: TriageApiException? = null
        while (attempt < maxAttempts) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException("cancelled")
            var connection: HttpURLConnection? = null
            try {
                connection = (target.openConnection() as HttpURLConnection).apply {
                    requestMethod = if (body == null) "GET" else "POST"
                    instanceFollowRedirects = false
                    connectTimeout = connectTimeoutMs
                    readTimeout = readTimeoutMs
                    doOutput = body != null
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    setRequestProperty("Accept", "application/json")
                    headers.forEach { (k, v) -> setRequestProperty(k, v) }
                }
                if (body != null) connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                val code = connection.responseCode
                if (code == 429 || code == 529 || code == 503) {
                    last = TriageApiException(route, code, "服务繁忙")
                    attempt++
                    if (attempt < maxAttempts) sleep(500L shl attempt)
                    continue
                }
                if (code in 300..399) throw TriageApiException(route, code, "接口返回重定向，请填写最终地址")
                if (code !in 200..299) throw TriageApiException(route, code, read(connection.errorStream).ifBlank { "响应体为空" })
                val text = read(connection.inputStream)
                return runCatching { JSONObject(text) }.getOrElse { throw TriageApiException(route, code, "返回的不是 JSON") }
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw e
            } catch (e: TriageApiException) {
                if (e.status != null && e.status in 300..499) throw e
                last = e
                attempt++
                if (attempt < maxAttempts) sleep(500L shl attempt)
            } catch (e: IOException) {
                last = TriageApiException(route, null, describe(e))
                attempt++
                if (attempt < maxAttempts) sleep(500L shl attempt)
            } finally {
                connection?.disconnect()
            }
        }
        throw last ?: TriageApiException(route, null, "请求失败")
    }

    private fun checkUrl(url: String, route: String): URL {
        val parsed = runCatching { URL(url.trim()) }.getOrElse { throw TriageApiException(route, null, "地址格式不对") }
        val loopback = runCatching { InetAddress.getByName(parsed.host).isLoopbackAddress }.getOrDefault(false)
        if (parsed.protocol != "https" && !(parsed.protocol == "http" && loopback)) {
            throw TriageApiException(route, null, "只支持 HTTPS 地址")
        }
        if (parsed.userInfo != null) throw TriageApiException(route, null, "地址里不能包含用户名或密码")
        return parsed
    }

    private fun read(stream: InputStream?): String {
        stream ?: return ""
        return try {
            stream.use {
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val n = it.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    if (out.size() > MAX_BYTES) throw IOException("响应过大")
                }
                out.toString(Charsets.UTF_8.name())
            }
        } catch (_: IOException) {
            ""
        }
    }

    private fun describe(e: IOException): String {
        val m = e.message ?: e.javaClass.simpleName
        return when {
            e is java.net.SocketTimeoutException || m.contains("timed out", true) || m.contains("timeout", true) -> "网络超时"
            m.contains("Unable to resolve host") || e is java.net.UnknownHostException -> "域名解析失败，地址填错或没有网络"
            m.contains("Failed to connect") || m.contains("refused", true) -> "无法连接该地址"
            m.contains("SSL", true) || m.contains("CertPath") -> "HTTPS 证书校验失败"
            else -> e.javaClass.simpleName
        }
    }

    private companion object {
        const val MAX_BYTES = 1024 * 1024
    }
}

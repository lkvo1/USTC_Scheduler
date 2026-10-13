package cn.edu.ustc.scheduler.update

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLSocketFactory

/** A verified manifest and the exact envelope text it came from, which the app caches. */
class FetchedManifest(val envelope: String, val manifest: UpdateManifest)

/**
 * Fetches `<baseUrl>update.json` and the APK it names. HTTPS only (plain HTTP to loopback is
 * allowed for unit tests and `adb reverse`), no redirects, bounded manifest size. The manifest
 * signature, the APK size and its SHA-256 are all checked before anything reaches the installer.
 */
class UpdateClient(
    baseUrl: String,
    private val publicKey: String,
    private val packageName: String,
    private val userAgent: String = "USTCScheduler",
    private val connectTimeoutMs: Int = 10_000,
    private val readTimeoutMs: Int = 20_000,
    /** Desktop tools pass the pinned certificates here; Android uses network_security_config.xml. */
    private val sslSocketFactory: SSLSocketFactory? = null,
) {
    val base: URL = checkBase(baseUrl)

    fun fetch(): FetchedManifest {
        val connection = open(URL(base, MANIFEST))
        try {
            val code = connection.responseCode
            if (code != 200) throw UpdateException(if (code == 404) "服务器上还没有发布版本" else "检查更新失败：HTTP $code")
            val envelope = readLimited(connection)
            return FetchedManifest(envelope, SignedManifest.open(envelope, publicKey, packageName))
        } catch (e: IOException) {
            throw translate(e)
        } finally {
            connection.disconnect()
        }
    }

    fun apkUrl(manifest: UpdateManifest): URL = URL(base, manifest.apk.path)

    /**
     * Downloads the manifest's APK to [target] through a ".part" file and checks its size and
     * SHA-256. A [target] that already matches is reused without a request. [onProgress] runs on
     * the calling thread after each chunk; throwing from it aborts and removes the partial file.
     */
    fun download(manifest: UpdateManifest, target: File, onProgress: (read: Long, total: Long) -> Unit = { _, _ -> }) {
        val apk = manifest.apk
        if (target.isFile && target.length() == apk.size && sha256(target) == apk.sha256) return
        target.parentFile?.mkdirs()
        val part = File(target.path + ".part")
        var connection: HttpURLConnection? = null
        try {
            connection = open(apkUrl(manifest))
            val code = connection.responseCode
            if (code != 200) throw UpdateException("下载安装包失败：HTTP $code")
            val digest = MessageDigest.getInstance("SHA-256")
            var read = 0L
            connection.inputStream.use { input ->
                part.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        read += n
                        if (read > apk.size) throw UpdateException("安装包大小和更新信息不符")
                        digest.update(buffer, 0, n)
                        out.write(buffer, 0, n)
                        onProgress(read, apk.size)
                    }
                }
            }
            if (read != apk.size) throw UpdateException("安装包没有下载完整，请重试")
            if (hex(digest.digest()) != apk.sha256) throw UpdateException("安装包校验失败，可能被篡改或损坏")
            target.delete()
            if (!part.renameTo(target)) throw UpdateException("无法保存安装包")
        } catch (e: Throwable) {
            part.delete()
            throw if (e is IOException) translate(e) else e
        } finally {
            connection?.disconnect()
        }
    }

    private fun open(url: URL): HttpURLConnection = (url.openConnection() as HttpURLConnection).apply {
        instanceFollowRedirects = false
        connectTimeout = connectTimeoutMs
        readTimeout = readTimeoutMs
        useCaches = false
        val pinned = this@UpdateClient.sslSocketFactory
        if (this is HttpsURLConnection && pinned != null) sslSocketFactory = pinned
        setRequestProperty("Cache-Control", "no-cache")
        setRequestProperty("User-Agent", userAgent)
    }

    private fun readLimited(connection: HttpURLConnection): String = connection.inputStream.use {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val n = it.read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
            if (out.size() > MAX_MANIFEST_BYTES) throw UpdateException("更新信息过大，已忽略")
        }
        out.toString(Charsets.UTF_8.name())
    }

    private fun translate(e: IOException): UpdateException {
        if (e is UpdateException) return e
        val m = e.message ?: e.javaClass.simpleName
        val text = when {
            e is java.net.SocketTimeoutException || m.contains("timeout", true) -> "网络超时"
            e is java.net.UnknownHostException -> "无法解析更新服务器地址，请检查网络"
            e is java.net.ConnectException || m.contains("refused", true) -> "无法连接更新服务器"
            e is javax.net.ssl.SSLException || m.contains("CertPath") -> "更新服务器的 HTTPS 证书校验失败"
            else -> "网络错误（${e.javaClass.simpleName}）"
        }
        return UpdateException(text, e)
    }

    private fun checkBase(url: String): URL {
        val text = url.trim().let { if (it.endsWith("/")) it else "$it/" }
        val parsed = runCatching { URL(text) }.getOrElse { throw UpdateException("更新地址格式不对") }
        val loopback = runCatching { InetAddress.getByName(parsed.host).isLoopbackAddress }.getOrDefault(false)
        if (parsed.protocol != "https" && !(parsed.protocol == "http" && loopback)) throw UpdateException("更新地址必须是 HTTPS")
        if (parsed.userInfo != null || parsed.query != null) throw UpdateException("更新地址格式不对")
        return parsed
    }

    companion object {
        const val MANIFEST = "update.json"
        private const val MAX_MANIFEST_BYTES = 256 * 1024

        fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                }
            }
            return hex(digest.digest())
        }

        private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }
    }
}

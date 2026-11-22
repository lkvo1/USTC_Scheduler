package cn.edu.ustc.scheduler.campus

import java.net.URL
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * A small RFC 6265 cookie jar. java.net.CookieManager drops some of the cookies USTC's access
 * gateway sets (a 1.4 KB `AG_session` on analytics.ustc.edu.cn never came back), which made the
 * gateway loop; this jar keeps values byte for byte and only interprets the attributes it needs.
 */
class CookieJar(private val clock: () -> Long = System::currentTimeMillis) {
    private data class Cookie(
        val name: String,
        val value: String,
        val domain: String,
        val hostOnly: Boolean,
        val issuer: String,
        val httpOnly: Boolean,
        val path: String,
        val secure: Boolean,
        val expiresAt: Long?,
    )

    private val cookies = ArrayList<Cookie>()

    @Synchronized
    fun set(url: String, name: String, value: String) {
        val u = URL(url)
        store(Cookie(name, value, u.host.lowercase(), true, u.host.lowercase(), true, "/", u.protocol == "https", null))
    }

    /** Applies one Set-Cookie header received from [url]. Malformed headers are ignored. */
    @Synchronized
    fun receive(url: String, header: String) {
        val u = URL(url)
        val parts = header.split(';')
        val pair = parts.first()
        val eq = pair.indexOf('=')
        if (eq <= 0) return
        val name = pair.substring(0, eq).trim()
        val value = pair.substring(eq + 1).trim()
        var domain: String? = null
        var path: String? = null
        var secure = false
        var httpOnly = false
        var maxAge: Long? = null
        var expires: Long? = null
        for (attribute in parts.drop(1)) {
            val key = attribute.substringBefore('=').trim().lowercase(Locale.ROOT)
            val raw = attribute.substringAfter('=', "").trim()
            when (key) {
                "domain" -> domain = raw.removePrefix(".").lowercase(Locale.ROOT).takeIf { it.isNotEmpty() }
                "path" -> path = raw.takeIf { it.startsWith("/") }
                "secure" -> secure = true
                "httponly" -> httpOnly = true
                "max-age" -> maxAge = raw.toLongOrNull()
                "expires" -> expires = runCatching {
                    ZonedDateTime.parse(raw, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
                }.getOrNull()
            }
        }
        val host = u.host.lowercase(Locale.ROOT)
        // A server may only set cookies for its own host or a parent domain of it.
        if (domain != null && host != domain && !host.endsWith(".$domain")) return
        val expiresAt = when {
            maxAge != null -> clock() + maxAge * 1000
            else -> expires
        }
        val cookie = Cookie(name, value, domain ?: host, domain == null, host, httpOnly, path ?: defaultPath(u.path), secure, expiresAt)
        store(cookie)
    }

    /** The Cookie header value for a request to [url], or null when nothing applies. */
    @Synchronized
    fun header(url: String): String? {
        val u = URL(url)
        val host = u.host.lowercase(Locale.ROOT)
        val path = u.path.ifEmpty { "/" }
        val now = clock()
        cookies.removeAll { it.expiresAt != null && it.expiresAt <= now }
        val matching = cookies.filter { c ->
            val domainOk = if (c.hostOnly) host == c.domain else host == c.domain || host.endsWith("." + c.domain)
            domainOk && pathMatches(path, c.path) && (!c.secure || u.protocol == "https")
        }.sortedByDescending { it.path.length }
        return matching.takeIf { it.isNotEmpty() }?.joinToString("; ") { it.name + "=" + it.value }
    }

    @Synchronized
    fun value(url: String, name: String): String? =
        header(url)?.split("; ")?.firstOrNull { it.substringBefore('=') == name }?.substringAfter('=')

    /** Host-only, session-only copies of cookies issued by the form's own HTTPS site. */
    @Synchronized internal fun webFormCookies(url: String): List<String> {
        val site = URL(url)
        require(site.protocol == "https")
        val now = clock()
        return cookies.filter { it.issuer == site.host && (it.expiresAt == null || it.expiresAt > now) }
            .map { c -> "${c.name}=${c.value}; Path=${c.path}; Secure" + if (c.httpOnly) "; HttpOnly" else "" }
    }

    private fun store(cookie: Cookie) {
        cookies.removeAll { it.name == cookie.name && it.domain == cookie.domain && it.path == cookie.path }
        // Max-Age=0 (or a past Expires) is how servers delete a cookie.
        if (cookie.expiresAt == null || cookie.expiresAt > clock()) cookies += cookie
    }

    private fun defaultPath(requestPath: String): String {
        if (!requestPath.startsWith("/") || requestPath.count { it == '/' } <= 1) return "/"
        return requestPath.substring(0, requestPath.lastIndexOf('/'))
    }

    private fun pathMatches(requestPath: String, cookiePath: String): Boolean =
        requestPath == cookiePath ||
            (requestPath.startsWith(cookiePath) && (cookiePath.endsWith("/") || requestPath[cookiePath.length] == '/'))
}

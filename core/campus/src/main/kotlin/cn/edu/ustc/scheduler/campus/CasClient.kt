package cn.edu.ustc.scheduler.campus

import java.net.URL

/**
 * USTC unified identity (CAS). The app never sees the password: the user signs in inside a
 * WebView and we keep only the SOURCEID_TGC cookie, which this client presents to obtain
 * one-time service tickets. Flow follows pyustc's cas/client.py.
 */
class CasClient(
    private val http: CampusHttp,
    tgc: String,
    private val base: String = DEFAULT_BASE,
) {
    init {
        http.setCookie(base, TGC_COOKIE, tgc)
    }

    /** A valid TGC makes /cas/login redirect instead of showing the login form. */
    fun isValid(): Boolean = http.get("$base/cas/login", followRedirects = false).isRedirect

    /**
     * Returns a service ticket for [service]. Some services (jw.ustc.edu.cn since 2026) are behind
     * an access gateway: CAS first redirects to analytics.ustc.edu.cn/.isg/gateway, which signs
     * itself in through CAS and only then sends the browser back with the real ticket. The hops are
     * followed here, each on a USTC host, until a redirect to [service] carries `ticket`.
     *
     * When no ticket arrives the TGC is checked again: expired means [NeedLoginException]; still
     * valid means CAS refused this service and [TicketRefusedException] says where it stopped.
     */
    fun ticket(service: String): String {
        var result = http.get("$base/cas/login?service=" + CampusHttp.encode(service), followRedirects = false)
        var lastUrl = result.url
        for (hop in 0 until MAX_HOPS) {
            val next = result.resolvedLocation()?.let(CampusHttp::upgrade) ?: break
            if (isService(next, service)) {
                CampusHttp.queryParam(next, "ticket")?.let { return it }
            }
            if (!trustedHost(next)) break
            result = http.get(next, followRedirects = false)
            lastUrl = next
        }
        if (!isValid()) throw NeedLoginException()
        throw TicketRefusedException(service, result.code, pageTitle(result.body), lastUrl.substringBefore('?'))
    }

    /** Same address as [service] apart from the scheme, which the gateway sometimes downgrades. */
    private fun isService(url: String, service: String): Boolean =
        url.substringAfter("://").substringBefore('?') == service.substringAfter("://").substringBefore('?') &&
            CampusHttp.queryParam(url, "ticket") != null

    private fun trustedHost(url: String): Boolean {
        val host = URL(url).host
        return host == URL(base).host || host == "ustc.edu.cn" || host.endsWith(".ustc.edu.cn")
    }

    private fun pageTitle(html: String): String =
        Regex("<title[^>]*>([^<]*)</title>", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)?.trim().orEmpty()

    companion object {
        const val DEFAULT_BASE = "https://id.ustc.edu.cn"
        const val TGC_COOKIE = "SOURCEID_TGC"
        const val LOGIN_URL = "$DEFAULT_BASE/cas/login"
        private const val MAX_HOPS = 8
    }
}

/** The stored campus credential no longer works; the user has to sign in again. */
class NeedLoginException : Exception("校园账号需要重新登录")

/** CAS is logged in but would not issue a ticket for [service]. */
class TicketRefusedException(val service: String, val code: Int, val title: String, val stoppedAt: String) :
    CampusException("统一身份认证没有为 ${java.net.URI(service).host} 签发票据（HTTP $code${if (title.isNotBlank()) "，页面：$title" else ""}）")

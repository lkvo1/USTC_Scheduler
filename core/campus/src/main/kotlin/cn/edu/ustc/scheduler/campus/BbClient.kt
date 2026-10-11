package cn.edu.ustc.scheduler.campus

import org.json.JSONArray
import org.json.JSONObject
import java.net.URL
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZonedDateTime

/** One assignment from the BB calendar. [submitted] is null when the status page was not checked or unclear. */
data class BbAssignment(
    val id: String,
    val sourceType: String,
    val title: String,
    val course: String,
    val due: LocalDateTime,
    val submitted: Boolean?,
)

/**
 * www.bb.ustc.edu.cn (Blackboard Learn 3300, Original experience), following
 * docs/third party techniques/bb-assignments.md:
 * 1. off campus, pass the network center's gate with a CAS ticket for its own service URL;
 * 2. follow the CAS link on /webapps/login/ (passport → id.ustc.edu.cn → customLogin) to get a session;
 * 3. read due items from /webapps/calendar/calendarData/selectedCalendarEvents;
 * 4. read submission status from the item's launch page title.
 */
class BbClient(
    private val http: CampusHttp,
    private val cas: CasClient,
    private val base: String = DEFAULT_BASE,
) {
    fun login() {
        val home = http.get("$base/", followRedirects = false)
        if (home.location?.contains("nginx_auth") == true) passGate()
        val page = http.get("$base/webapps/login/")
        // BB hands guests an s_session_id too, so the cookie proves nothing; the page does. A signed-in
        // visit to /webapps/login/ is sent on to the portal, a guest sees the CAS link.
        val link = ssoLink(page.body)
        if (link == null) {
            if (onLoginPage(page.url)) throw CampusException("BB 登录页里没有统一身份认证入口")
            return
        }
        // CampusHttp carries the TGC for id.ustc.edu.cn, so CAS answers this chain with a ticket for BB.
        val result = http.get(URL(URL(page.url), link).toString())
        if (onLoginPage(result.url) || ssoLink(result.body) != null) {
            throw CampusException("BB 统一身份认证登录没有成功（停在 ${URL(result.url).path}）")
        }
    }

    private fun onLoginPage(url: String): Boolean = URL(url).path.startsWith("/webapps/login")

    /** The off-campus gate wants a ticket for `http://…/nginx_auth/login.php?next=<hex of the target>`. */
    private fun passGate() {
        val next = "$base/".toByteArray().joinToString("") { "%02x".format(it) }
        val gateService = "http://" + URL(base).host + "/nginx_auth/login.php?next=$next"
        val ticket = cas.ticket(gateService)
        http.get("$base/nginx_auth/login.php?next=$next&ticket=" + CampusHttp.encode(ticket))
    }

    /** Assignments due between [from] and [until], each with its submission status when [checkStatus] says so. */
    fun assignments(from: ZonedDateTime, until: ZonedDateTime, checkStatus: (BbAssignment) -> Boolean = { false }): List<BbAssignment> {
        val start = from.toInstant().toEpochMilli()
        val end = until.toInstant().toEpochMilli()
        val r = http.get("$base/webapps/calendar/calendarData/selectedCalendarEvents?start=$start&end=$end&course_id=&mode=personal")
        if (r.code != 200) throw CampusException("读取 BB 日程表失败（HTTP ${r.code}）")
        val items = parseCalendar(r.body)
        return items.map { item -> if (checkStatus(item)) item.copy(submitted = submitted(item)) else item }
    }

    /** True when submitted, false when the upload page shows, null when the page is something else. */
    fun submitted(item: BbAssignment): Boolean? {
        val r = runCatching { http.get("$base/webapps/calendar/launch/attempt/_${item.sourceType}-${item.id}") }.getOrNull() ?: return null
        if (r.code != 200) return null
        return parseStatus(r.body)
    }

    companion object {
        const val DEFAULT_BASE = "https://www.bb.ustc.edu.cn"

        /** The unified-identity link on BB's login page (passport or id.ustc.edu.cn with a service). */
        fun ssoLink(html: String): String? = Regex("""href="([^"]+)"""").findAll(html)
            .map { it.groupValues[1].replace("&amp;", "&") }
            .firstOrNull { (it.contains("passport") || it.contains("cas/login")) && it.contains("service=") }

        /**
         * Items from the calendar feed. Due time comes from `endDate` (UTC); BB puts start and end at
         * the due moment for gradable items. Items without an id or a time are skipped.
         */
        fun parseCalendar(json: String): List<BbAssignment> {
            val array = runCatching { JSONArray(json) }.getOrElse { throw CampusException("BB 日程表返回的不是 JSON 数组") }
            return (0 until array.length()).mapNotNull { array.optJSONObject(it) }.mapNotNull { item ->
                val id = item.optStringOrNull("itemSourceId") ?: item.optStringOrNull("id") ?: return@mapNotNull null
                val due = dueOf(item) ?: return@mapNotNull null
                BbAssignment(
                    id = id,
                    sourceType = item.optStringOrNull("itemSourceType") ?: "blackboard.platform.gradebook2.GradableItem",
                    title = item.optStringOrNull("title") ?: "BB 作业",
                    course = item.optStringOrNull("calendarName") ?: "",
                    due = due,
                    submitted = null,
                )
            }.distinctBy { it.id }
        }

        private fun dueOf(item: JSONObject): LocalDateTime? {
            item.optStringOrNull("endDate")?.let { raw ->
                runCatching { LocalDateTime.ofInstant(Instant.parse(raw), CAMPUS_ZONE) }.getOrNull()?.let { return it }
            }
            return item.optStringOrNull("end")?.let { runCatching { LocalDateTime.parse(it.take(19)) }.getOrNull() }
        }

        /** "上载作业…" means not submitted; "复查提交历史记录…" means submitted (same rule as USTC Helper). */
        fun parseStatus(html: String): Boolean? {
            val heading = Regex("""id="pageTitleText"[^>]*>([\s\S]{0,300}?)</h1>""").find(html)?.groupValues?.get(1)
                ?.replace(Regex("<[^>]+>"), "")?.trim()
            val title = Regex("<title[^>]*>([^<]*)</title>", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)?.trim()
            val text = heading?.takeIf { it.isNotBlank() } ?: title ?: return null
            return when {
                text.startsWith("复查提交") -> true
                text.startsWith("上载作业") -> false
                else -> null
            }
        }
    }
}

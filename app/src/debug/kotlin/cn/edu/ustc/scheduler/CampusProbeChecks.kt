package cn.edu.ustc.scheduler

import android.content.Context
import cn.edu.ustc.scheduler.campus.CampusHttp
import cn.edu.ustc.scheduler.campus.CasClient
import cn.edu.ustc.scheduler.campus.EamsClient
import cn.edu.ustc.scheduler.campus.EamsParser
import cn.edu.ustc.scheduler.campus.HttpResult
import cn.edu.ustc.scheduler.campus.YoungClient
import cn.edu.ustc.scheduler.feature.campus.CredentialVault
import org.json.JSONArray
import org.json.JSONObject
import java.net.URL
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * Debug-only probe run after a real sign-in. It reports the *shape* of real responses (key
 * names, counts, status codes, URL paths with query values removed) so parsers can be checked
 * against the live services, and explores BB for the research notes. It never prints names,
 * IDs, course titles or other values.
 */
object CampusProbeChecks {
    private const val BB = "https://www.bb.ustc.edu.cn"

    @JvmStatic
    fun run(context: Context): String {
        val out = StringBuilder()
        fun info(line: String) = out.append("INFO: ").append(line).append('\n')
        val tgc = CredentialVault(context).loadTgc() ?: return "FAIL: 本机没有校园账号凭据，请先在应用里登录\n"
        val http = CampusHttp()
        val cas = CasClient(http, tgc)
        if (!cas.isValid()) return "FAIL: 凭据已失效，请重新登录\n"
        info("CAS 凭据有效")

        runCatching { probeEams(http, cas, ::info) }.onFailure { info("EAMS 失败：${it.javaClass.simpleName} ${it.message}") }
        runCatching { probeYoung(http, cas, ::info) }.onFailure { info("第二课堂失败：${it.javaClass.simpleName} ${it.message}") }
        runCatching { probeBb(http, cas, ::info) }.onFailure { info("BB 失败：${it.javaClass.simpleName} ${it.message}") }
        out.append("PASS: campus_probe（只输出结构和计数）\n")
        return out.toString()
    }

    private fun probeEams(http: CampusHttp, cas: CasClient, info: (String) -> Unit) {
        val base = EamsClient.DEFAULT_BASE
        for (service in listOf("$base/ucas-sso/login", "https://young.ustc.edu.cn/login/sc-wisdom-group-learning/")) {
            val r = http.get("https://id.ustc.edu.cn/cas/login?service=" + CampusHttp.encode(service), followRedirects = false)
            val text = r.body.replace(Regex("""<script[\s\S]*?</script>|<style[\s\S]*?</style>"""), " ")
            val keywords = listOf("二次", "验证码", "短信", "授权", "未注册", "不允许", "mfa", "otp", "安全", "风险", "error")
                .filter { text.contains(it, ignoreCase = true) }
            info("票据 ${java.net.URI(service).host}：HTTP ${r.code}，Location ${r.location?.let(::redact) ?: "无"}，标题 ${title(r.body)}，关键词 $keywords")
            if (r.isRedirect && r.location?.contains("ticket=") != true) {
                // Walk the intermediate hops by hand so each one can be seen.
                var url = CampusHttp.upgrade(r.resolvedLocation()!!)
                for (hop in 1..6) {
                    val h = http.get(url, followRedirects = false)
                    info("  第 $hop 跳 HTTP ${h.code} ${redact(url)}，Set-Cookie 名：${h.headers.entries.filter { it.key.equals("Set-Cookie", true) }.flatMap { it.value }.map { it.substringBefore('=') }}")
                    h.headers.entries.filter { it.key.equals("Set-Cookie", true) }.flatMap { it.value }
                        .filter { it.startsWith("AG_") }
                        .forEach { info("    原始 Set-Cookie：" + it.substringBefore('=') + "=<" + it.substringAfter('=').substringBefore(';').length + " 字符>" + it.substringAfter(';', "").let { attrs -> if (attrs.isEmpty()) "" else ";$attrs" }) }
                    h.location?.let { info("    原始 Location：" + it.replace(Regex("(ticket|token|itdr_token_id)(=|%3D)[A-Za-z0-9_.-]+"), "$1$2…").take(220)) }
                    if (!h.isRedirect) {
                        info("    页面标题 ${title(h.body)}，${h.body.length} 字节，含 script ${Regex("<script", RegexOption.IGNORE_CASE).findAll(h.body).count()} 个，meta refresh ${h.body.contains("http-equiv=\"refresh\"", true)}")
                        Regex("""(?:location\.(?:href|replace)|window\.location)\s*[=(]\s*['"]([^'"]{0,200})""").findAll(h.body)
                            .forEach { info("    脚本跳转：${redact(it.groupValues[1])}") }
                        break
                    }
                    url = h.resolvedLocation()!!
                    val sending = listOf("AG_session", "AG_REDIR_COUNT", "AG_CAS_SESSION", "AG_SSO_RD", "SOURCEID_TGC").filter { http.cookie(CampusHttp.upgrade(url), it) != null }
                    info("    下一跳会带上的 Cookie：$sending")
                    if (url.startsWith("http://") && URL(url).host.endsWith(".ustc.edu.cn")) {
                        info("    （把明文地址改成 https 继续）")
                        url = "https://" + url.removePrefix("http://")
                    }
                    if (url.startsWith(service) && CampusHttp.queryParam(url, "ticket") != null) {
                        info("  到达带票据的服务地址：${redact(url)}")
                        break
                    }
                }
            }
            if (r.code == 200) {
                Regex("<form[^>]*>", RegexOption.IGNORE_CASE).findAll(r.body).forEach { info("  表单：${redact(it.value.replace(Regex("""\s+"""), " ").take(160))}") }
                Regex("id=\"([A-Za-z0-9_-]+)\"").findAll(r.body).map { it.groupValues[1] }.distinct().take(40).toList()
                    .let { info("  页面元素 id：$it") }
            }
        }
        val eams = EamsClient(http, cas)
        eams.login()
        info("EAMS 登录成功")
        val page = http.get("$base/for-std/course-table")
        info("课表页 HTTP ${page.code}，学生编号${if (EamsParser.studentId(page.url) != null) "已找到" else "未找到"}")
        val semesters = EamsParser.semesters(page.body)
        val current = semesters.firstOrNull { it.selected }
        info("学期选项 ${semesters.size} 个，当前：${current?.name ?: "无 selected"}")
        info("当前教学周：${eams.currentWeek() ?: "未知"}")
        val studentId = EamsParser.studentId(page.url) ?: return
        val semesterId = current?.id ?: return
        val print = http.get("$base/for-std/course-table/semester/$semesterId/print-data/$studentId?weekIndex=")
        info("print-data（weekIndex 为空）HTTP ${print.code}，${print.body.length} 字节")
        val root = JSONObject(print.body)
        info("顶层键：${root.keys().asSequence().sorted().joinToString()}")
        val vm = root.optJSONObject("studentTableVm") ?: return info("没有 studentTableVm")
        info("studentTableVm 键：${vm.keys().asSequence().sorted().joinToString()}")
        val activities = vm.optJSONArray("activities") ?: JSONArray()
        info("activities ${activities.length()} 条；需要按周请求：${EamsParser.needsPerWeekFetch(print.body)}")
        activities.optJSONObject(0)?.let { first ->
            info("activity 键：${first.keys().asSequence().sorted().joinToString()}")
            info("startDate 形如 ${shape(first.optString("startDate"))}，weekday=${first.opt("weekday")?.javaClass?.simpleName}")
            first.optJSONArray("weekIndexes")?.let { info("weekIndexes 长度 ${it.length()}") }
            first.opt("weeksArray")?.let { info("weeksArray 类型 ${it.javaClass.simpleName}" + ((it as? JSONArray)?.let { a -> "，长度 ${a.length()}，元素类型 ${a.opt(0)?.javaClass?.simpleName}" } ?: "")) }
            first.optString("weeksStr").takeIf { it.isNotBlank() }?.let { info("weeksStr 形如 ${shape(it)}") }
            val shapes = (0 until activities.length()).mapNotNull { activities.optJSONObject(it)?.optString("weeksStr")?.let(::shape) }.distinct()
            info("所有 weeksStr 的形状：$shapes")
            listOf("weeksStr", "weekIndexes", "weekText", "dateTimePlaceText", "dateTimeText").forEach { key ->
                if (first.has(key)) info("字段 $key 存在，类型 ${first.opt(key)?.javaClass?.simpleName}")
            }
        }
        val parsed = EamsParser.courseTable(print.body, null)
        info("解析出 ${parsed.size} 条课程活动，含周次的 ${parsed.count { it.weeks.isNotEmpty() }} 条")
    }

    private fun probeYoung(http: CampusHttp, cas: CasClient, info: (String) -> Unit) {
        val young = YoungClient(http, cas)
        young.login()
        info("第二课堂登录成功")
        val records = young.participated(max = 60)
        info("已参与记录 ${records.size} 条，含开始和结束时间的 ${records.count { it.has("st") && it.has("et") && !it.isNull("st") }} 条")
        records.firstOrNull()?.let { info("记录键：${it.keys().asSequence().sorted().joinToString()}") }
        info("可排进日历的活动 ${YoungClient.events(records).size} 项")
    }

    private fun probeBb(http: CampusHttp, cas: CasClient, info: (String) -> Unit) {
        val home = http.get("$BB/", followRedirects = false)
        info("BB 首页 HTTP ${home.code} → ${home.location?.let(::redact) ?: "无跳转"}")
        if (home.location?.contains("nginx_auth") == true) {
            // Off-campus gate: a CAS ticket for the gate's own service URL (seen when probing from a PC).
            val next = "$BB/".toByteArray().joinToString("") { "%02x".format(it) }
            val service = "http://www.bb.ustc.edu.cn/nginx_auth/login.php?next=$next"
            val ticket = cas.ticket(service)
            val gate = http.get("$BB/nginx_auth/login.php?next=$next&ticket=" + CampusHttp.encode(ticket))
            info("校外认证网关：HTTP ${gate.code}，最终路径 ${redact(gate.url)}")
        }
        val login = http.get("$BB/webapps/login/")
        info("BB 登录页 HTTP ${login.code}，路径 ${redact(login.url)}，标题 ${title(login.body)}")
        val links = Regex("""href="([^"]+)"""").findAll(login.body).map { it.groupValues[1].replace("&amp;", "&") }
            .filter { it.contains("cas", true) || it.contains("passport") || it.contains("id.ustc") || it.contains("sso", true) }.toList()
        links.forEach { link ->
            val service = CampusHttp.queryParam(link, "service")?.let { " ，service 指向 ${redact(it)}" } ?: ""
            info("登录页里的认证链接：${redact(link)}$service")
        }
        val ssoLink = links.firstOrNull()
        if (ssoLink != null) {
            val result = http.get(URL(URL(login.url), ssoLink).toString())
            info("经统一身份认证进入 BB：HTTP ${result.code}，最终路径 ${redact(result.url)}，标题 ${title(result.body)}")
        }
        val cookies = listOf("s_session_id", "session_id", "JSESSIONID", "BbRouter", "web_client_cache_guid")
            .filter { http.cookie("$BB/", it) != null }
        info("BB 会话 Cookie（只列名字）：${cookies.joinToString().ifEmpty { "无" }}")
        runCatching { JSONObject(http.get("$BB/learn/api/public/v1/system/version").body).optJSONObject("learn") }.getOrNull()
            ?.let { info("Blackboard Learn 版本 ${it.opt("major")}.${it.opt("minor")}.${it.opt("patch")}") }

        val now = ZonedDateTime.now()
        val iso = DateTimeFormatter.ISO_OFFSET_DATE_TIME
        val since = CampusHttp.encode(now.minusDays(7).format(iso))
        val until = CampusHttp.encode(now.plusDays(60).format(iso))
        val startMs = now.minusDays(7).toInstant().toEpochMilli()
        val endMs = now.plusDays(60).toInstant().toEpochMilli()
        val candidates = listOf(
            "/learn/api/public/v1/system/version",
            "/learn/api/public/v1/users/me",
            "/learn/api/public/v1/users/me/courses?limit=5",
            "/learn/api/public/v1/calendars",
            "/learn/api/public/v1/calendars/items?since=$since&until=$until",
            "/learn/api/v1/calendars/dueDateCalendarItems?since=$since&until=$until",
            "/webapps/calendar/calendarData/selectedCalendarEvents?start=$startMs&end=$endMs&course_id=&mode=personal",
            "/webapps/calendar/viewMyBb",
            "/webapps/portal/execute/tabs/tabAction?tab_tab_group_id=_1_1",
            "/webapps/bb-social-learning-BBLEARN/execute/mybb?cmd=display&toolId=MyGradesOnMyBb_____MyGradesTool",
        )
        for (path in candidates) {
            val r = runCatching { http.get(BB + path, mapOf("Accept" to "application/json, text/html")) }.getOrElse {
                info("${redact(path)} → 失败 ${it.javaClass.simpleName}"); null
            } ?: continue
            info("${redact(path)} → HTTP ${r.code}，${r.header("Content-Type") ?: "?"}，${describeBody(r)}")
        }
        probeCourseColumns(http, info)
        probeBbCalendar(http, info)
    }

    /** Shape of the Original-experience calendar feed, which is where assignment due dates appear. */
    private fun probeBbCalendar(http: CampusHttp, info: (String) -> Unit) {
        val now = ZonedDateTime.now()
        val start = now.minusDays(30).toInstant().toEpochMilli()
        val end = now.plusDays(120).toInstant().toEpochMilli()
        val r = http.get("$BB/webapps/calendar/calendarData/selectedCalendarEvents?start=$start&end=$end&course_id=&mode=personal")
        info("日程表数据（前 30 天到后 120 天）HTTP ${r.code}")
        val array = runCatching { JSONArray(r.body) }.getOrNull() ?: return info("不是 JSON 数组")
        info("共 ${array.length()} 条")
        val first = array.optJSONObject(0) ?: return
        info("条目键：${first.keys().asSequence().sorted().joinToString()}")
        fun count(key: String) = (0 until array.length()).mapNotNull { array.optJSONObject(it)?.opt(key)?.toString() }.groupingBy { it }.eachCount()
        info("eventType 分布：${count("eventType")}")
        info("itemSourceType 分布：${count("itemSourceType")}")
        info("calendarId 种类数：${count("calendarId").size}，attemptable 分布：${count("attemptable")}，allDay 分布：${count("allDay")}")
        listOf("start", "end", "startDate", "endDate").forEach { key -> first.opt(key)?.let { info("$key 形如 ${shape(it.toString())}（${it.javaClass.simpleName}）") } }
        first.optString("id").takeIf { it.isNotBlank() }?.let { info("id 形如 ${shape(it)}") }
        first.optString("itemSourceId").takeIf { it.isNotBlank() }?.let { info("itemSourceId 形如 ${shape(it)}") }
        info("itemSourceType 取值：${(0 until array.length()).mapNotNull { array.optJSONObject(it)?.optString("itemSourceType") }.distinct()}")
        info("calendarId 形如：${(0 until array.length()).mapNotNull { array.optJSONObject(it)?.optString("calendarId")?.let(::shape) }.distinct()}")
        info("start 与 end 相同的条目：${(0 until array.length()).count { array.optJSONObject(it)?.let { e -> e.optString("start") == e.optString("end") } == true }} / ${array.length()}")
        info("title 非空 ${(0 until array.length()).count { array.optJSONObject(it)?.optString("title")?.isNotBlank() == true }} 条，calendarName 非空 ${(0 until array.length()).count { array.optJSONObject(it)?.optString("calendarName")?.isNotBlank() == true }} 条")
        // Where does the calendar's "go to item" link lead? (Original experience: launch/attempt/<type>-<id>)
        val type = first.optString("itemSourceType")
        val id = first.optString("itemSourceId")
        if (type.isNotBlank() && id.isNotBlank()) {
            var launch = http.get("$BB/webapps/calendar/launch/attempt/$type-$id")
            if (launch.code == 404) launch = http.get("$BB/webapps/calendar/launch/attempt/_$type-$id")
            if (launch.code == 404) {
                // Fall back to the gradebook column's own "attempt" page.
                val course = first.optString("calendarId")
                info("launch/attempt 两种写法都 404；calendarId 不是 Learn 课程主键（形如 ${shape(course)}）")
            }
            info("跳转到条目：HTTP ${launch.code}，最终路径 ${redact(launch.url)}，标题 ${title(launch.body)}")
            val heading = Regex("""id="pageTitleText"[^>]*>([\s\S]{0,200}?)</""").find(launch.body)?.groupValues?.get(1)
                ?.replace(Regex("<[^>]+>"), "")?.trim()
            info("页面主标题前 4 个字：${heading?.take(4) ?: "无"}（\"上载作业\"=未交，\"复查提交\"=已交）")
        }
    }

    /** If the course list works, count gradebook columns that carry a due date in the first few courses. */
    private fun probeCourseColumns(http: CampusHttp, info: (String) -> Unit) {
        val courses = http.get("$BB/learn/api/public/v1/users/me/courses?limit=20")
        if (courses.code != 200) return
        val results = runCatching { JSONObject(courses.body).optJSONArray("results") }.getOrNull() ?: return
        var withDue = 0
        var columns = 0
        var checked = 0
        for (index in 0 until minOf(results.length(), 5)) {
            val courseId = results.optJSONObject(index)?.optString("courseId")?.takeIf { it.isNotBlank() } ?: continue
            val r = http.get("$BB/learn/api/public/v2/courses/$courseId/gradebook/columns")
            info("gradebook/columns（第 ${index + 1} 门课）→ HTTP ${r.code}")
            if (r.code != 200) continue
            checked++
            val array = runCatching { JSONObject(r.body).optJSONArray("results") }.getOrNull() ?: continue
            columns += array.length()
            withDue += (0 until array.length()).count { array.optJSONObject(it)?.optJSONObject("grading")?.has("due") == true }
            array.optJSONObject(0)?.let { info("column 键：${it.keys().asSequence().sorted().joinToString()}") }
        }
        info("检查了 $checked 门课的成绩列：共 $columns 列，带截止时间的 $withDue 列")
    }

    private fun describeBody(r: HttpResult): String {
        val body = r.body.trim()
        if (body.startsWith("{")) return runCatching {
            val json = JSONObject(body)
            val results = json.optJSONArray("results")
            "JSON 键 [${json.keys().asSequence().sorted().joinToString()}]" +
                (results?.let { "，results ${it.length()} 条" + (it.optJSONObject(0)?.let { first -> "，首条键 [${first.keys().asSequence().sorted().joinToString()}]" + typeCounts(it) } ?: "") } ?: "")
        }.getOrDefault("JSON 解析失败")
        if (body.startsWith("[")) return runCatching {
            val array = JSONArray(body)
            "JSON 数组 ${array.length()} 条" + (array.optJSONObject(0)?.let { "，首条键 [${it.keys().asSequence().sorted().joinToString()}]" + typeCounts(array) } ?: "")
        }.getOrDefault("JSON 解析失败")
        return "HTML/文本 ${body.length} 字节，标题 ${title(body)}，最终路径 ${redact(r.url)}"
    }

    /** Counts of the `type` / `eventType` field, which tell assignments apart from other calendar items. */
    private fun typeCounts(array: JSONArray): String {
        val counts = HashMap<String, Int>()
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val type = item.optString("type").ifBlank { item.optString("eventType") }.ifBlank { item.optJSONObject("dynamicCalendarItemProps")?.optString("eventType").orEmpty() }
            if (type.isNotBlank()) counts[type] = (counts[type] ?: 0) + 1
        }
        return if (counts.isEmpty()) "" else "，类型 $counts"
    }

    /** Page title with personal greetings removed (BB titles read "欢迎，<name>"). */
    private fun title(html: String): String =
        Regex("<title[^>]*>([^<]*)</title>", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)?.trim()?.take(40)
            ?.replace(Regex("欢迎[，,][^&<]*"), "欢迎，<姓名>") ?: "无"

    /** Keeps scheme, host, path and parameter names; drops every parameter value. */
    private fun redact(url: String): String {
        val base = url.substringBefore('?')
        val query = url.substringAfter('?', "")
        if (query.isEmpty()) return base
        return base + "?" + query.split('&').joinToString("&") { it.substringBefore('=') + "=…" }
    }

    private fun shape(value: String): String = value.map { if (it.isDigit()) 'd' else it }.joinToString("")
}

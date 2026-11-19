package cn.edu.ustc.scheduler.campus

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.URLDecoder

/**
 * One local server standing in for id.ustc.edu.cn, jw.ustc.edu.cn and young.ustc.edu.cn.
 * Responses are synthetic and shaped like the fields pyustc reads; no real student data.
 */
class FakeCampusServer(
    var validTgc: String = "TGC-good",
    var weekIndexesInResponse: Boolean = true,
    var currentWeek: Int = 6,
    var youngFails: Boolean = false,
    var gatewayForEams: Boolean = false,
    var bbGate: Boolean = false,
    var bbFails: Boolean = false,
    var bbRestFails: Boolean = false,
    var bbColumnsFail: Boolean = false,
    var examFails: Boolean = false,
    var timetableFails: Boolean = false,
    /** Account accepted by the password login; a success issues [validTgc]. */
    var casUser: String = "PB21000000",
    var casPassword: String = "correct horse",
    /** The login page asks for an SMS code instead of signing in. */
    var loginNeedsSms: Boolean = false,
) : AutoCloseable {
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    val base: String get() = "http://127.0.0.1:${server.address.port}"
    val requests = ArrayList<String>()
    private var youngToken = "TOKEN-0123456789abcdefFEDCBA9876543210"
    /** Password logins seen, with the decrypted password replaced by whether it matched. */
    val logins = ArrayList<String>()

    init {
        server.createContext("/") { exchange ->
            try {
                handle(exchange)
            } catch (e: Throwable) {
                send(exchange, 500, "error: $e")
            }
        }
        server.start()
    }

    override fun close() = server.stop(0)

    private fun handle(x: HttpExchange) {
        val path = x.requestURI.path
        val query = parse(x.requestURI.rawQuery)
        requests += x.requestMethod + " " + path + (x.requestURI.rawQuery?.let { "?$it" } ?: "")
        val cookies = x.requestHeaders["Cookie"].orEmpty().joinToString("; ")
        when {
            path == "/cas/login" && x.requestMethod == "POST" -> passwordLogin(x, cookies)
            path == "/cas/login" -> {
                if (!cookies.contains("SOURCEID_TGC=$validTgc")) {
                    x.responseHeaders.add("Set-Cookie", "SESSION=login-flow; Path=/cas/; HttpOnly")
                    return send(x, 200, loginPage(error = ""))
                }
                val service = query["service"] ?: return redirect(x, "/cas/loggedin")
                if (service.contains("refused")) return send(x, 200, "<html><title>服务未授权</title></html>")
                // Like jw.ustc.edu.cn since 2026: an access gateway must sign in through CAS first.
                if (gatewayForEams && service.endsWith("/ucas-sso/login") && !cookies.contains("AG_session=ok")) {
                    return redirect(x, "$base/.isg/gateway/sso-init?rd=" + java.net.URLEncoder.encode(service, "UTF-8"))
                }
                redirect(x, service + (if (service.contains('?')) "&" else "?") + "ticket=ST-${requests.size}-cas")
            }
            path == "/.isg/gateway/sso-init" -> {
                x.responseHeaders.add("Set-Cookie", "AG_SSO_RD=" + java.net.URLEncoder.encode(query.getValue("rd"), "UTF-8") + "; Path=/")
                redirect(x, "$base/cas/login?service=" + java.net.URLEncoder.encode("$base/.isg/gateway/cas/callback?itdr_token_id=7", "UTF-8"))
            }
            path == "/.isg/gateway/cas/callback" -> {
                if (query["ticket"]?.startsWith("ST-") != true) return send(x, 403, "no ticket")
                x.responseHeaders.add("Set-Cookie", "AG_session=ok; Path=/")
                // The real gateway quotes this header value.
                redirectRaw(x, "\"$base/.isg/gateway/sso-verify?token=one-time\"")
            }
            path == "/.isg/gateway/sso-verify" -> {
                val rd = Regex("AG_SSO_RD=([^;]+)").find(cookies)?.groupValues?.get(1)?.let { URLDecoder.decode(it, "UTF-8") }
                    ?: return send(x, 400, "no rd")
                // Mirrors the real gateway: quoted target with a parameter appended after the quote.
                redirectRaw(x, "\"$base/cas/login?service=" + java.net.URLEncoder.encode(rd, "UTF-8") + "\"&__ag_skip_recaptcha=1")
            }
            path == "/ucas-sso/login" -> {
                if (query["ticket"]?.startsWith("ST-") != true) return send(x, 403, "bad ticket")
                x.responseHeaders.add("Set-Cookie", "SESSION=jw-session; Path=/")
                redirect(x, "/home")
            }
            path == "/home" -> send(x, 200, "<html>home</html>")
            path == "/home/get-current-teach-week" -> requireSession(x, cookies) { send(x, 200, """{"weekIndex":$currentWeek}""") }
            path == "/for-std/course-table" -> requireSession(x, cookies) {
                if (timetableFails) send(x, 503, "busy") else redirect(x, "/for-std/course-table/info/424242")
            }
            path == "/for-std/exam-arrange" -> requireSession(x, cookies) {
                if (examFails) send(x, 503, "busy") else redirect(x, "/for-std/exam-arrange/info/424242")
            }
            path == "/for-std/exam-arrange/info/424242" -> requireSession(x, cookies) { send(x, 200, EXAM_PAGE) }
            path == "/for-std/course-table/info/424242" -> requireSession(x, cookies) {
                send(
                    x, 200,
                    """<select><option value="301">2026年春季学期</option>
                       <option selected="selected" value="321">2026年秋季学期</option></select>""",
                )
            }
            path == "/for-std/course-table/semester/321/print-data/424242" -> requireSession(x, cookies) {
                send(x, 200, courseTable(query["weekIndex"].orEmpty()))
            }
            path.startsWith("/login/wisdom-group-learning-bg/") -> young(x, path.removePrefix("/login/wisdom-group-learning-bg/"), query)
            path == "/" -> {
                if (bbGate && !cookies.contains("BBGATE=ok")) redirect(x, "/nginx_auth/?next=" + "$base/".toByteArray().joinToString("") { "%02x".format(it) })
                else send(x, 200, "<html>home</html>")
            }
            path == "/nginx_auth/login.php" -> {
                if (query["ticket"]?.startsWith("ST-") != true) return send(x, 403, "gate")
                x.responseHeaders.add("Set-Cookie", "BBGATE=ok; Path=/")
                redirect(x, "/")
            }
            path == "/webapps/login/" -> {
                if (bbFails) return send(x, 500, "down")
                // Like the real BB: guests get a session cookie too, so the cookie alone proves nothing.
                if (!cookies.contains("s_session_id=bb-session")) x.responseHeaders.add("Set-Cookie", "s_session_id=guest; Path=/")
                else return redirect(x, "/webapps/portal/execute/tabs/tabAction")
                val service = "$base/webapps/bb-SSOIntegrationDemo-BBLEARN/execute/authValidate/customLogin?returnUrl=%2Fwebapps%2Fportal&authProviderId=_103_1"
                send(x, 200, """<div id="login"><table><tr><td></td><td><span><a href="$base/cas/login?service=${java.net.URLEncoder.encode(service, "UTF-8")}&amp;x=1">统一身份认证</a></span></td></tr></table></div>""")
            }
            path == "/webapps/bb-SSOIntegrationDemo-BBLEARN/execute/authValidate/customLogin" -> {
                if (query["ticket"]?.startsWith("ST-") != true) return send(x, 403, "no ticket")
                x.responseHeaders.add("Set-Cookie", "s_session_id=bb-session; Path=/")
                redirect(x, "/webapps/portal/execute/tabs/tabAction")
            }
            path == "/webapps/portal/execute/tabs/tabAction" -> send(x, 200, "<html><title>欢迎，合成学生</title></html>")
            path == "/webapps/calendar/calendarData/selectedCalendarEvents" -> {
                if (!cookies.contains("s_session_id=bb-session")) return redirect(x, "/webapps/login/")
                fun item(id: String, title: String, course: String, endUtc: String, code: String) = JSONObject().put("id", "ev$id").put("itemSourceId", id)
                    .put("calendarId", code)
                    .put("itemSourceType", "blackboard.platform.gradebook2.GradableItem").put("eventType", "作业").put("title", title)
                    .put("calendarName", course).put("start", "x").put("end", "x").put("endDate", endUtc).put("startDate", endUtc)
                send(x, 200, JSONArray()
                    .put(item("_1_1", "Homework 1", "算法基础", "2026-10-10T10:00:00.000Z", "CS1001.01.2026FA"))
                    .put(item("_2_1", "Lab 2", "计算机网络", "2026-10-12T15:59:00.000Z", "CS2001.01.2026FA"))
                    // A course from another term with a date inside the window.
                    .put(item("_91_1", "上学期课程的作业", "线性代数", "2026-10-15T15:59:00.000Z", "MATH1001.01.2025FA"))
                    .put(item("_3_1", "Final project", "计算机网络", "2026-11-20T15:59:00.000Z", "CS2001.01.2026FA")).toString())
            }
            path.startsWith("/webapps/calendar/launch/attempt/_blackboard.platform.gradebook2.GradableItem-") -> {
                val id = path.substringAfterLast('-')
                redirect(x, "/webapps/assignment/uploadAssignment?course_id=c&content_id=$id&mode=view")
            }
            path.startsWith("/learn/api/public/") -> bbRest(x, path, cookies)
            path == "/webapps/assignment/uploadAssignment" -> {
                val heading = if (query["content_id"] == "_1_1") "复查提交历史记录: Homework 1" else "上载作业: Lab 2"
                send(x, 200, """<html><title>$heading</title><h1 id="pageTitleText"><span>$heading</span></h1></html>""")
            }
            else -> send(x, 404, "not found")
        }
    }

    private fun young(x: HttpExchange, path: String, query: Map<String, String>) {
        if (youngFails) return send(x, 502, "bad gateway")
        val token = x.requestHeaders.getFirst("X-Access-Token")
        val params = JSONObject(YoungClient.decrypt(query.getValue("requestParams"), token ?: YoungClient.PUBLIC_TOKEN))
        check(params.has("_t")) { "missing _t" }
        when (path) {
            "cas/client/checkSsoLogin" -> {
                if (!params.optString("ticket").startsWith("ST-")) return send(x, 200, """{"success":false,"message":"ticket"}""")
                send(x, 200, JSONObject().put("success", true).put("result", JSONObject().put("token", youngToken)).toString())
            }
            "item/scParticipateItem/list" -> {
                if (token != youngToken) return send(x, 200, """{"success":false,"message":"未登录"}""")
                val all = listOf(
                    JSONObject().put("id", "sc-1").put("itemName", "合成讲座：科研写作").put("st", "2026-10-10 19:00:00")
                        .put("et", "2026-10-10 21:00:00").put("itemStatus", 28).put("validHour", 2.0).put("placeInfo", "合成报告厅"),
                    JSONObject().put("id", "sc-2").put("itemName", "没有时间的活动").put("itemStatus", 26),
                    JSONObject().put("id", "sc-3").put("itemName", "合成志愿服务").put("st", "2026-10-12 08:00:00")
                        .put("et", "2026-10-12 11:30:00").put("itemStatus", 40).put("validHour", 1.5),
                )
                val size = params.getInt("pageSize")
                val from = (params.getInt("pageNo") - 1) * size
                val records = JSONArray(all.drop(from).take(size))
                send(x, 200, JSONObject().put("success", true).put("result", JSONObject().put("records", records).put("total", all.size)).toString())
            }
            else -> send(x, 404, "{}")
        }
    }

    private fun courseTable(weekIndex: String): String {
        val activities = JSONArray()
        fun activity(name: String, code: String, weekday: Int, start: String, end: String, units: Pair<Int, Int>, weeks: List<Int>) =
            JSONObject().put("courseName", name).put("lessonCode", code).put("room", "合成教室 ${code.takeLast(2)}")
                .put("customPlace", JSONObject.NULL).put("building", "第五教学楼").put("campus", "东区").put("weekday", weekday)
                .put("startDate", start).put("endDate", end).put("startUnit", units.first).put("endUnit", units.second)
                .put("stdCount", 80).put("teacherDeepVms", JSONArray().put(JSONObject().put("id", 1).put("person", JSONObject().put("nameZh", "合成教师"))))
                .apply { if (weekIndexesInResponse) put("weekIndexes", JSONArray(weeks)) }
        val all = listOf(
            Triple("数学分析", "MATH1001.01", listOf(1 to "07:50-09:25")) to (1..16).toList(),
            Triple("程序设计", "CS1001.02", listOf(3 to "14:00-15:35")) to (1..8).toList(),
            Triple("期中考试", "MATH1001.01", listOf(5 to "19:30-21:30")) to listOf(9),
        )
        for ((info, weeks) in all) {
            val (name, code, slots) = info
            for ((weekday, time) in slots) {
                val (start, end) = time.split('-')
                val units = if (start.startsWith("07")) 1 to 2 else 6 to 7
                if (weekIndexesInResponse || weekIndex.isEmpty()) {
                    activities.put(activity(name, code, weekday, start, end, units, weeks))
                } else if (weekIndex.toInt() in weeks) {
                    activities.put(activity(name, code, weekday, start, end, units, weeks))
                }
            }
        }
        return JSONObject().put("studentTableVm", JSONObject().put("name", "合成学生").put("activities", activities)).toString()
    }

    /**
     * BB's public REST API as a student sees it, shaped like the real answers read on 2026-10-13
     * (synthetic courses and texts): two dated terms, an enrolled course from last term, two from
     * this term and one the student cannot open. Column ids match the calendar's itemSourceIds.
     */
    private fun bbRest(x: HttpExchange, path: String, cookies: String) {
        if (!cookies.contains("s_session_id=bb-session")) return send(x, 401, """{"status":401}""")
        if (bbRestFails) return send(x, 404, "{}")
        fun results(vararg items: JSONObject) = JSONObject().put("results", JSONArray(items.toList()))
        fun term(id: String, name: String, start: String, end: String) = JSONObject().put("id", id).put("name", name)
            .put("availability", JSONObject().put("available", "Yes").put("duration", JSONObject().put("type", "DateRange").put("start", start).put("end", end)))
        fun membership(courseId: String, available: Boolean = true) =
            JSONObject().put("courseId", courseId).put("courseRoleId", "Student").put("availability", JSONObject().put("available", if (available) "Yes" else "No"))
        fun column(id: String, name: String, contentId: String?, due: String?) = JSONObject().put("id", id).put("name", name).apply {
            if (contentId != null) put("contentId", contentId)
            put("grading", JSONObject().put("type", if (contentId == null) "Calculated" else "Attempts").apply { if (due != null) put("due", due) })
        }
        fun content(id: String, title: String, body: String, created: String, available: Boolean = true) = JSONObject().put("id", id)
            .put("title", title).put("body", body).put("created", created)
            .put("availability", JSONObject().put("available", if (available) "Yes" else "No"))
        val courses = mapOf(
            "_200_1" to JSONObject().put("id", "_200_1").put("courseId", "MATH1001.01.2026SP").put("name", "线性代数").put("termId", "_37_1"),
            "_310_1" to JSONObject().put("id", "_310_1").put("courseId", "CS1001.01.2026FA").put("name", "算法基础").put("termId", "_39_1"),
            "_320_1" to JSONObject().put("id", "_320_1").put("courseId", "CS2001.01.2026FA").put("name", "计算机网络").put("termId", "_39_1"),
        )
        val columns = mapOf(
            "_200_1" to results(column("_90_1", "上学期的作业", "_c90_1", "2026-10-11T15:59:00.000Z")),
            "_310_1" to results(
                column("_9_1", "总计", null, null),
                column("_1_1", "Homework 1", "_c11_1", "2026-10-10T10:00:00.000Z"),
                column("_4_1", "HW5", "_c14_1", null),
                column("_5_1", "HW4", "_c15_1", null),
                column("_6_1", "HW6", "_c16_1", null),
                column("_7_1", "隐藏的作业", "_c17_1", null),
            ),
            "_320_1" to results(
                column("_2_1", "Lab 2", "_c21_1", "2026-10-12T15:59:00.000Z"),
                column("_3_1", "Final project", "_c23_1", "2026-11-20T15:59:00.000Z"),
                column("_8_1", "Lab 0", "_c28_1", "2026-09-01T15:59:00.000Z"),
                // Copied from last year with dates shifted, not yet released to students.
                column("_92_1", "复制来的去年作业", "_c92_1", "2026-10-15T15:59:00.000Z"),
            ),
        )
        val contents = mapOf(
            "_c14_1" to content("_c14_1", "HW5", "<p>Ch3</p> \n<p>10 11 27</p> \n<p>Ch4</p> \n<p>6&nbsp; 8&nbsp; 11</p> \n<p>本次DDL为10月19号7：49，迟交将扣除一定比例的分数</p>", "2026-10-07T06:47:42.000Z"),
            "_c15_1" to content("_c15_1", "HW4", "<p>Ch2</p> \n<p>16, 24</p>", "2026-09-20T13:56:13.000Z"),
            "_c16_1" to content("_c16_1", "HW6", "<p>Ch5</p> \n<p>1, 2, 3</p>", "2026-10-08T02:00:00.000Z"),
            "_c17_1" to content("_c17_1", "隐藏的作业", "<p>10月30日前提交</p>", "2026-10-08T02:00:00.000Z", available = false),
            "_c21_1" to content("_c21_1", "Lab 2", "<p>提交实验报告</p>", "2026-09-28T02:00:00.000Z"),
            "_c92_1" to content("_c92_1", "复制来的去年作业", "<p>第三章习题</p>", "2026-08-20T02:00:00.000Z", available = false),
        )
        val parts = path.removePrefix("/learn/api/public/").split('/')
        val body: JSONObject? = when {
            parts == listOf("v1", "terms") -> results(
                term("_37_1", "2026春季学期", "2026-02-28T16:00:00.000Z", "2026-07-03T15:59:59.000Z"),
                term("_39_1", "2026秋季学期", "2026-08-29T16:00:00.000Z", "2027-01-15T15:59:59.000Z"),
                JSONObject().put("id", "_1_1").put("name", "长期").put("availability", JSONObject().put("available", "Yes").put("duration", JSONObject().put("type", "Continuous"))),
            )
            parts == listOf("v1", "users", "me", "courses") -> results(membership("_200_1"), membership("_310_1"), membership("_320_1"), membership("_330_1", available = false))
            parts.size == 3 && parts[0] == "v1" && parts[1] == "courses" -> courses[parts[2]]
            parts.size == 4 && parts[0] == "v1" && parts[1] == "courses" && parts[3] == "announcements" && parts[2] in courses ->
                if (parts[2] == "_310_1") results(
                    JSONObject().put("id", "_notice_1").put("title", "课程安排")
                        .put("body", "<p>本周照常上课</p>").put("created", "2026-10-08T06:00:00Z"),
                ) else results()
            parts.size == 5 && parts[0] == "v2" && parts[3] == "gradebook" && parts[4] == "columns" ->
                if (bbColumnsFail && parts[2] == "_320_1") return send(x, 500, "{}") else columns[parts[2]]
            parts.size == 5 && parts[0] == "v1" && parts[3] == "contents" -> contents[parts[4]]
            else -> null
        }
        if (body == null) send(x, 404, """{"status":404}""") else send(x, 200, body.toString())
    }

    private fun requireSession(x: HttpExchange, cookies: String, block: () -> Unit) {
        if (!cookies.contains("SESSION=jw-session")) redirect(x, "/login") else block()
    }

    /** Like id.ustc.edu.cn: AES-ECB password under the page's key, TGC on the redirect, errors in `<p>` fields. */
    private fun passwordLogin(x: HttpExchange, cookies: String) {
        val form = parse(String(x.requestBody.readBytes(), Charsets.UTF_8))
        if (!cookies.contains("SESSION=login-flow") || form["execution"] != LOGIN_FLOW || form["croypto"] != LOGIN_KEY ||
            form["type"] != "UsernamePassword" || form["_eventId"] != "submit"
        ) return send(x, 400, "bad login form")
        val cipher = javax.crypto.Cipher.getInstance("AES/ECB/PKCS5Padding")
        cipher.init(javax.crypto.Cipher.DECRYPT_MODE, javax.crypto.spec.SecretKeySpec(java.util.Base64.getDecoder().decode(LOGIN_KEY), "AES"))
        val password = String(cipher.doFinal(java.util.Base64.getDecoder().decode(form["password"])), Charsets.UTF_8)
        val captcha = String(cipher.doFinal(java.util.Base64.getDecoder().decode(form["captcha_payload"])), Charsets.UTF_8)
        val ok = form["username"] == casUser && password == casPassword && captcha == "{}"
        logins += "${form["username"]}:${if (ok) "ok" else "wrong"}"
        when {
            // Like the real page: HTTP 401, the reason in a div, login-error-code left empty.
            !ok -> send(x, 401, loginPage(error = "用户名或密码错误"))
            loginNeedsSms -> send(x, 200, loginPage(error = "", type = "SmsCode"))
            else -> {
                x.responseHeaders.add("Set-Cookie", "SOURCEID_TGC=$validTgc; Path=/cas/; HttpOnly")
                redirect(x, "$base/gate/cas-success")
            }
        }
    }

    private fun loginPage(error: String, type: String = "UsernamePassword") = """<html><body>
      <p id="current-login-type">$type</p>
      <p id="login-croypto">$LOGIN_KEY</p>
      <p id="sso-second"></p>
      <p id="captchaId"></p>
      <p id="login-page-flowkey">$LOGIN_FLOW</p>
      <p id="captcha-url"></p>
      <p id="login-error-code"></p>
      <div
        class="alert alert-danger"
        id="login-error-msg"
      >
        <span
          >$error</span
        >
      </div>
    </body></html>"""

    private fun redirectRaw(x: HttpExchange, rawLocation: String) {
        x.responseHeaders.add("Location", rawLocation)
        x.sendResponseHeaders(302, -1)
        x.close()
    }

    private fun redirect(x: HttpExchange, location: String) {
        x.responseHeaders.add("Location", location)
        x.sendResponseHeaders(302, -1)
        x.close()
    }

    private fun send(x: HttpExchange, code: Int, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        x.sendResponseHeaders(code, bytes.size.toLong())
        x.responseBody.use { it.write(bytes) }
    }

    private fun parse(raw: String?): Map<String, String> = raw.orEmpty().split('&').filter { it.isNotEmpty() }.associate {
        URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('=', ""), "UTF-8")
    }

    companion object {
        const val LOGIN_KEY = "MDEyMzQ1Njc4OWFiY2RlZg=="
        const val LOGIN_FLOW = "flow-1_eyJhbGciOiJIUzUxMiJ9"
        /** Shaped like the #exams table Life@USTC and DailyNic read; the rows are made up. */
        const val EXAM_PAGE = """<html><body><div id="table-content">
            <table id="exams" class="table">
              <thead><tr><th>课堂号</th><th>考试类型</th><th>课程名</th><th>考试时间</th><th>考场</th><th>教学楼</th><th>校区</th><th>说明</th></tr></thead>
              <tbody>
                <tr><td>CS1001.01</td><td>期末考试</td><td>算法基础</td><td>2026-11-12 08:30~10:30</td><td>3C201</td><td>第三教学楼</td><td>东区</td><td></td></tr>
                <tr><td>MATH1001.02</td><td>期中考试</td><td>数学分析</td><td><span>2026-10-20</span> <span>14:30~16:30</span></td><td>5104</td><td>第五教学楼</td><td>东区</td><td>请携带学生证&amp;计算器</td></tr>
                <tr><td>PHYS1001.01</td><td>期末考试</td><td>大学物理</td><td>时间未安排</td><td></td><td></td><td></td><td></td></tr>
              </tbody>
            </table></div></body></html>"""
    }
}

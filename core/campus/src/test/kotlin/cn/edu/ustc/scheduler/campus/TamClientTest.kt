package cn.edu.ustc.scheduler.campus

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.net.InetSocketAddress

class TamClientTest {
    @Test fun successfulSyncReportsFixedStagesInOrder() { TamServer().use { server ->
        val stages = ArrayList<String>()
        server.sync(onProgress = { stages += it })
        assertEquals(listOf(
            "正在连接统一身份认证…", "正在读取账号与学期…", "正在读取已录用助教课程…",
            "正在读取周汇报…", "正在读取月汇报…", "正在读取通知与公告…",
        ), stages)
    } }

    @Test fun reusesCasAndReadsConfirmedCoursesAndBothReportLists() { TamServer().use { server ->
        val snapshot = server.sync()
        assertEquals(listOf("tam:course:7"), snapshot.courses.map { it.id })
        val course = snapshot.courses.single()
        assertEquals("数据结构", course.title)
        assertEquals("周三 3-4 节，教学楼 101", course.schedule)
        assertEquals("批改作业：每周一次", course.duty)
        assertTrue(course.url.endsWith("#/post-apply-std/result-info/7"))
        assertEquals(4, snapshot.workItems.size)
        assertTrue(snapshot.workItems.all { it.due == null })
        assertEquals(1, snapshot.workItems.count { it.done })
        assertTrue(snapshot.workItems.any { it.detail.contains("汇报日：2026-10-12,2026-10-19") })
        assertTrue(snapshot.workItems.any { it.detail.contains("汇报月份：10月") })
        assertTrue(snapshot.workItems.any { !it.done && it.detail.contains("已撤回，待重新提交") })
        assertEquals(1, snapshot.workItems.count { it.resubmissionRequired })
        assertFalse(snapshot.workItems.single { it.resubmissionRequired }.done)
        assertTrue(server.methods.all { it == "GET" })
        assertEquals(2, server.weekPages)
        assertEquals(1, server.detailRequests)
        assertEquals(1, server.casRequests)
        assertTrue(server.rawAuthorizationOnly)
        assertEquals("321", server.batchSemester)
    } }

    @Test fun semesterFallbackUsesAccountsBusinessTypeInsteadOfFixedUndergraduateType() { TamServer().use { server ->
        server.missingKnownSemester = true
        server.sync()
        assertEquals("11", server.semesterRequestBizType)
    } }

    @Test fun unavailableSavedBusinessTypeFallsBackToAnAllowedType() { TamServer().use { server ->
        server.invalidCurrentBizType = true
        server.sync()
        assertEquals("211", server.batchSemester)
    } }

    @Test fun accountWithoutStudentIdentityDoesNotQueryStudentRecords() { TamServer().use { server ->
        server.hasStudentIdentity = false
        assertThrows(CampusException::class.java) { server.sync() }
        assertEquals(1, server.apiRequests)
        assertNull(server.batchSemester)
    } }

    @Test fun expiredTgcRequiresLogin() { TamServer().use { server ->
        assertThrows(NeedLoginException::class.java) { server.sync("expired") }
        assertEquals(0, server.apiRequests)
    } }

    @Test fun deniedSourceNeverEchoesResponseSecrets() { TamServer().use { server ->
        server.denied = true
        val error = assertThrows(CampusException::class.java) { server.sync() }
        assertTrue(error.message.orEmpty().contains("权限"))
        assertFalse(error.message.orEmpty().contains(TamServer.TOKEN))
    } }

    @Test fun businessErrorsAndInvalidDataDoNotBecomeAnEmptySuccess() { TamServer().use { server ->
        server.businessError = true
        val error = assertThrows(CampusException::class.java) { server.sync() }
        assertFalse(error.message.orEmpty().contains(TamServer.TOKEN))
        server.businessError = false
        server.badData = true
        assertThrows(CampusException::class.java) { server.sync() }
    } }

    @Test fun malformedBatchDoesNotBecomeAnEmptyCourseSnapshot() {
        listOf(JSONArray(), "unexpected", JSONObject(), JSONObject().put("id", JSONObject()), JSONObject().put("id", " "))
            .forEach { malformed -> TamServer().use { server ->
                server.batchDataOverride = malformed
                assertThrows(CampusException::class.java) { server.sync() }
                assertEquals(0, server.weekPages)
            } }
    }

    @Test fun explicitNullBatchIsAValidNoBatchResponse() { TamServer().use { server ->
        server.batchDataOverride = JSONObject.NULL
        val snapshot = server.sync()
        assertTrue(snapshot.courses.isEmpty())
        assertTrue(snapshot.workItems.isNotEmpty())
        assertEquals(0, server.detailRequests)
    } }

    @Test fun malformedRowsAndMissingOrNonscalarIdsCannotProduceASuccessfulEmptyPage() {
        listOf("[null]", "[7]", "[\"unexpected\"]", "[{}]", "[{\"id\":null}]", "[{\"id\":true}]",
            "[{\"id\":[]}]", "[{\"id\":{}}]", "[{\"id\":\"\"}]").forEach { malformed ->
            TamServer().use { server ->
                server.weeklyDataOverride = JSONArray(malformed)
                assertThrows(CampusException::class.java) { server.sync() }
            }
        }
    }

    @Test fun malformedNotificationIdentityIsNotSilentlyIgnored() { TamServer().use { server ->
        server.notificationData = JSONArray("""[{"content":"合成通知"}]""")
        assertThrows(CampusException::class.java) { server.sync() }
    } }

    @Test fun confirmedAppointmentWithUnparseableDetailFailsTheSnapshot() { TamServer().use { server ->
        server.malformedCourseDetail = true
        assertThrows(CampusException::class.java) { server.sync() }
        assertEquals(0, server.weekPages)
    } }

    @Test fun repeatedPageFailsInsteadOfLoopingOrPublishingPartialData() { TamServer().use { server ->
        server.repeatPage = true
        assertThrows(CampusException::class.java) { server.sync() }
        assertEquals(2, server.weekPages)
    } }

    @Test fun earlyEmptyPageFailsWhenTheKnownTotalHasNotBeenRead() { TamServer().use { server ->
        server.earlyEmptyPage = true
        assertThrows(CampusException::class.java) { server.sync() }
        assertEquals(2, server.weekPages)
    } }

    @Test fun malformedCasLocationCannotExposeATicketInTheError() { TamServer().use { server ->
        server.malformedCasLocation = true
        val error = assertThrows(CampusException::class.java) { server.sync() }
        assertFalse(error.message.orEmpty().contains("ST-tam-synthetic"))
        assertFalse(error.message.orEmpty().contains("ticket="))
        assertNull(error.cause)
        assertEquals(0, server.apiRequests)
    } }

    @Test fun callbackToAnotherOriginIsRejectedBeforeAnyFollowup() { TamServer().use { server ->
        server.foreignCallback = true
        assertThrows(CampusException::class.java) { server.sync() }
        assertEquals(0, server.apiRequests)
        assertEquals(2, server.methods.size)
    } }

    @Test fun authorizationIsNeverForwardedOnApiRedirects() { TamServer().use { server ->
        server.apiRedirect = true
        assertThrows(CampusException::class.java) { server.sync() }
        assertEquals(1, server.apiRequests)
        assertEquals(0, server.otherRequests)
    } }

    @Test fun callbackTokenSupportsBothFrontendLayoutsAndRejectsHeaderInjection() {
        assertEquals("abc.def.sig", TamClient.tokenFromCallback("https://tam.cmet.ustc.edu.cn/ustcta-pc/?idToken=abc.def.sig#/home"))
        assertEquals("abc.def.sig", TamClient.tokenFromCallback("https://tam.cmet.ustc.edu.cn/ustcta-pc/#/cas-login?idToken=abc.def.sig"))
        assertNull(TamClient.tokenFromCallback("https://tam.cmet.ustc.edu.cn/ustcta-pc/?idToken=bad%0D%0AX-Test%3Abad"))
        assertNull(TamClient.tokenFromCallback("https://tam.cmet.ustc.edu.cn/ustcta-pc/?idToken=%broken"))
    }

    @Test fun noDeadlineIsGuessedFromApplicationPeriodSubmissionTimeOrUnverifiedFields() {
        val row = JSONObject("""{"id":1,"submitStatus":"NOT_SUBMITTED","reportRangeStr":"2026-10-01,2026-10-08", "submitTime":"2026-10-01 18:00:00", "applyEndDateTime":"2026-10-15 18:00:00", "deadline":"2026-10-08 18:00:00"}""")
        val item = TamClient.parseWorkItem(row, "321", true, "https://tam.cmet.ustc.edu.cn/ustcta-pc/")!!
        assertNull(item.due)
        row.put("submitStatus", "CANCELLED")
        val withdrawn = TamClient.parseWorkItem(row, "321", true, "")!!
        assertFalse(withdrawn.done)
        assertTrue(withdrawn.resubmissionRequired)
        assertTrue(withdrawn.detail.contains("已撤回"))
        row.put("submitStatus", "UNKNOWN")
        assertNull(TamClient.parseWorkItem(row, "321", true, ""))
    }

    @Test fun newReportingPeriodGetsANewStableIdentity() {
        val row = JSONObject("""{"id":1,"submitStatus":"NOT_SUBMITTED","reportRangeStr":"2026-10-01"}""")
        val first = TamClient.parseWorkItem(row, "321", true, "")!!
        row.put("submitStatus", "SUBMITTED")
        assertEquals(first.id, TamClient.parseWorkItem(row, "321", true, "")!!.id)
        row.put("reportRangeStr", "2026-10-08")
        assertNotEquals(first.id, TamClient.parseWorkItem(row, "321", true, "")!!.id)
    }

    @Test fun withdrawalIsDistinguishableFromOrdinaryUnsubmittedWorkAndClearsAfterResubmission() {
        val row = JSONObject("""{"id":1,"submitStatus":"NOT_SUBMITTED","reportRangeStr":"2026-10-12"}""")
        val unsubmitted = TamClient.parseWorkItem(row, "321", true, "")!!
        assertFalse(unsubmitted.done)
        assertFalse(unsubmitted.resubmissionRequired)
        row.put("submitStatus", "SUBMITTED")
        val submitted = TamClient.parseWorkItem(row, "321", true, "")!!
        assertTrue(submitted.done)
        assertFalse(submitted.resubmissionRequired)
        row.put("submitStatus", "CANCELLED")
        val withdrawn = TamClient.parseWorkItem(row, "321", true, "")!!
        assertEquals(submitted.id, withdrawn.id)
        assertFalse(withdrawn.done)
        assertTrue(withdrawn.resubmissionRequired)
        row.put("submitStatus", "SUBMITTED")
        assertEquals(submitted, TamClient.parseWorkItem(row, "321", true, ""))
    }
}

/** Synthetic public-frontend-shaped data; never contains a real campus credential. */
private class TamServer : AutoCloseable {
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    val base: String get() = "http://127.0.0.1:${server.address.port}"
    val methods = ArrayList<String>()
    var denied = false
    var businessError = false
    var badData = false
    var batchDataOverride: Any? = null
    var weeklyDataOverride: JSONArray? = null
    var notificationData = JSONArray()
    var malformedCourseDetail = false
    var repeatPage = false
    var earlyEmptyPage = false
    var malformedCasLocation = false
    var missingKnownSemester = false
    var invalidCurrentBizType = false
    var hasStudentIdentity = true
    var semesterRequestBizType: String? = null
    var batchSemester: String? = null
    var foreignCallback = false
    var apiRedirect = false
    var rawAuthorizationOnly = true
    var apiRequests = 0
    var casRequests = 0
    var detailRequests = 0
    var weekPages = 0
    var otherRequests = 0

    init {
        server.createContext("/") { x ->
            try { handle(x) } catch (_: Throwable) { send(x, 500, "synthetic handler failure") }
        }
        server.start()
    }

    fun sync(tgc: String = "TGC-good", onProgress: (String) -> Unit = {}): TamSnapshot {
        val http = CampusHttp()
        return TamClient(http, CasClient(http, tgc, base), base, onProgress).sync()
    }

    override fun close() = server.stop(0)

    private fun handle(x: HttpExchange) {
        methods += x.requestMethod
        val url = base + x.requestURI.toString()
        val path = x.requestURI.path
        if (path == "/cas/login") {
            casRequests++
            if (x.requestHeaders.getFirst("Cookie")?.contains("SOURCEID_TGC=TGC-good") != true) return send(x, 200, "<form>login</form>")
            if (malformedCasLocation) return redirect(x, "http://[broken?ticket=ST-tam-synthetic")
            val service = CampusHttp.queryParam(url, "service") ?: return redirect(x, "/cas/logged-in")
            if (service != "$base/ustcta-server/ucas-sso/login?redirect_uri=$base/ustcta-pc/") return send(x, 400, "wrong service")
            return redirect(x, "$service&ticket=ST-tam-synthetic")
        }
        if (path == "/ustcta-server/ucas-sso/login") {
            if (CampusHttp.queryParam(url, "ticket") != "ST-tam-synthetic") return send(x, 403, "bad ticket")
            return redirect(x, if (foreignCallback) "https://example.invalid/callback?idToken=$TOKEN" else "$base/ustcta-pc/?idToken=$TOKEN#/home")
        }
        if (!path.startsWith("/ustcta-server/api/")) {
            otherRequests++
            return send(x, 404, "unrecognized path")
        }
        apiRequests++
        if (x.requestHeaders.getFirst("Authorization") != TOKEN) {
            rawAuthorizationOnly = false
            return send(x, 401, "wrong token")
        }
        if (denied) return send(x, 403, "sensitive server error $TOKEN")
        if (businessError) return send(x, 200, """{"ok":false,"msg":"sensitive server error $TOKEN","data":null}""")
        if (apiRedirect) return redirect(x, "$base/unexpected-redirect")
        when {
            path.endsWith("/account/get-by-login-name") -> {
                if (CampusHttp.queryParam(url, "token") != TOKEN) return send(x, 400, "missing own token")
                val account = JSONObject().put("roleIdentities", JSONArray().put(if (hasStudentIdentity) "STUDENT" else "TEACHER"))
                    .put("currentBizTypeId", if (invalidCurrentBizType) 77 else 11)
                val first = JSONObject().put("id", 5)
                val selected = JSONObject().put("id", 11)
                if (!missingKnownSemester) {
                    first.put("currentSemesterId", 211)
                    selected.put("currentSemesterId", 321)
                    account.put("currentSemesterId", 299)
                }
                json(x, account.put("roleBizTypes", JSONArray().put(first).put(selected)))
            }
            path.endsWith("/getCurrentSemester") -> {
                semesterRequestBizType = CampusHttp.queryParam(url, "bizTypeId")
                json(x, JSONObject().put("id", 321))
            }
            path.endsWith("/post-apply/batch/search") -> {
                batchSemester = CampusHttp.queryParam(url, "semesterId")
                batchDataOverride?.let { return json(x, it) }
                json(x, JSONObject().put("id", 22).put("applyEndDateTime", "2026-10-01 20:00:00"))
            }
            path.endsWith("/post-apply/result/search") -> json(x, JSONArray("""[{"id":7,"hireResult":true},{"id":8,"hireResult":false},{"id":9,"hireResult":null}]"""), 3)
            path.endsWith("/post-apply/result/info/7") -> {
                detailRequests++
                if (malformedCourseDetail) return json(x, JSONObject())
                json(x, JSONObject("""{"forSettingVO":{"lesson":{"code":"C1","teachers":"合成教师","course":{"nameZh":"数据结构","code":"CS1"},"scheduleText":{"dateTimePlacePersonText":{"textZh":"周三 3-4 节，教学楼 101"}}},"assistRequestResult":{"resOptionVOList":[{"assistOption":{"nameZh":"批改作业"},"resUnitVOList":[{"assistUnitType":"TEXT","assistUnitValue":"每周一次"}]}]}}}"""))
            }
            path.endsWith("/stu-week-report/search") -> {
                weekPages++
                weeklyDataOverride?.let { return json(x, it, it.length()) }
                if (badData) return json(x, JSONObject())
                val page = CampusHttp.queryParam(url, "queryPage__")?.substringBefore(',')?.toInt()
                // Omits pageInfo too: the client must remember the total from page 1.
                if (page == 2 && earlyEmptyPage) return json(x, JSONArray())
                if (page == 1 || repeatPage) {
                    json(x, JSONArray("""[{"id":1,"submitStatus":"NOT_SUBMITTED","courseCodeAndName":"CS1 数据结构","reportRangeStr":"2026-10-12,2026-10-19"},{"id":2,"submitStatus":"SUBMITTED","reportRangeStr":"2026-10-05"}]"""), 4)
                } else json(x, JSONArray("""[{"id":3,"submitStatus":"CANCELLED"},{"id":4,"submitStatus":"UNKNOWN"}]"""), 4)
            }
            path.endsWith("/stu-month-report/search") -> json(x, JSONArray("""[{"id":1,"semesterId":321,"monthIndex":10,"reportStatus":"UN_REPORTED","courseCodeAndName":"CS1 数据结构"}]"""), 1)
            path.endsWith("/common/notification/search") -> json(x, JSONObject().put("notifications", notificationData), notificationData.length())
            path.endsWith("/common/notice/search") -> json(x, JSONObject().put("notices", JSONArray()), 0)
            else -> send(x, 404, "unsupported endpoint")
        }
    }

    private fun json(x: HttpExchange, data: Any, total: Int? = null) {
        val body = JSONObject().put("ok", true).put("data", data)
        total?.let { body.put("pageInfo", JSONObject().put("totalRows", it)) }
        send(x, 200, body.toString())
    }

    private fun redirect(x: HttpExchange, location: String) {
        x.responseHeaders.add("Location", location)
        send(x, 302, "")
    }

    private fun send(x: HttpExchange, code: Int, text: String) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        x.responseHeaders.set("Content-Type", "application/json;charset=UTF-8")
        x.sendResponseHeaders(code, if (bytes.isEmpty()) -1 else bytes.size.toLong())
        x.responseBody.use { if (bytes.isNotEmpty()) it.write(bytes) }
    }

    companion object { const val TOKEN = "SYNTHETIC.tam.token" }
}

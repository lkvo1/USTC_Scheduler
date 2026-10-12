package cn.edu.ustc.scheduler.campus

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.time.LocalDateTime

/** A confirmed teaching-assistant appointment; schedule is the school's original text. */
data class TamCourse(
    val id: String,
    val title: String,
    val code: String = "",
    val lessonCode: String = "",
    val teachers: String = "",
    val schedule: String = "",
    val duty: String = "",
    val url: String = "",
)

/** A reporting arrangement. A missing deadline stays undated instead of guessing a week/month end. */
data class TamWorkItem(
    val id: String,
    val title: String,
    val course: String = "",
    val detail: String = "",
    val due: LocalDateTime? = null,
    val done: Boolean = false,
    val url: String = "",
    /** Source currently says withdrawn; consumers reopen local work only on entering this state. */
    val resubmissionRequired: Boolean = false,
)

data class TamSnapshot(
    val courses: List<TamCourse> = emptyList(),
    val workItems: List<TamWorkItem> = emptyList(),
)

/**
 * USTC's TAM web client uses a CAS service ticket followed by an idToken redirect. The token is
 * sent as the raw Authorization header and exists only in this sync call's memory. All business
 * requests are GETs to the same origin; redirects never forward an Authorization header.
 *
 * Public frontend evidence (2026-10): chunk-2d0b2718.d2e6c93d.js (SSO),
 * chunk-c1cb747a.0c38db97.js (appointments), chunk-5f9cb248.0e60cc67.js (weekly reports),
 * chunk-2d0e50dc.1202532d.js (monthly reports), chunk-elementUI.1e6c8e9d.js (GET pagination).
 */
class TamClient(
    private val http: CampusHttp,
    private val cas: CasClient,
    private val base: String = DEFAULT_BASE,
    private val onProgress: (String) -> Unit = {},
) {
    private val api = base.trimEnd('/') + "/ustcta-server"
    private val frontend = base.trimEnd('/') + "/ustcta-pc/"

    fun sync(): TamSnapshot {
        onProgress("正在连接统一身份认证…")
        val token = login()
        onProgress("正在读取账号与学期…")
        // This oddly named endpoint identifies the current account by its own token, not by an
        // arbitrary login name. Selection matches the frontend's user/getInfo action.
        val account = request("/api/v1/poa/sys-auth/account/get-by-login-name", token, mapOf("token" to token))
            .optJSONObject("data") ?: throw CampusException("助教管理系统没有返回账号信息")
        val identities = account.optJSONArray("roleIdentities")
        if (identities == null || (0 until identities.length()).none { identities.optString(it) == "STUDENT" }) {
            throw CampusException("当前校园账号没有助教学生身份，暂时无法同步助教工作")
        }
        val bizTypes = account.optJSONArray("roleBizTypes")?.objects().orEmpty()
        val selected = bizTypes.firstOrNull { it.optStringOrNull("id") == account.optStringOrNull("currentBizTypeId") }
            ?: bizTypes.firstOrNull() ?: throw CampusException("助教管理系统没有返回本账号可用的业务类型")
        val bizType = selected.optStringOrNull("id") ?: throw CampusException("助教管理系统业务类型格式有变化")
        val semester = selected.optStringOrNull("currentSemesterId") ?: account.optStringOrNull("currentSemesterId") ?: run {
            val current = request("/api/v1/common/semester/getCurrentSemester", token, mapOf("bizTypeId" to bizType))
            current.optJSONObject("data")?.optStringOrNull("id")
                ?: (current.opt("data") as? Number)?.toString()
                ?: throw CampusException("助教管理系统没有返回当前学期")
        }
        onProgress("正在读取已录用助教课程…")
        val batch = request("/api/v1/for-student/post-apply/batch/search", token, mapOf("semesterId" to semester)).opt("data")
        val batchId = when {
            batch === JSONObject.NULL -> null
            batch is JSONObject -> recordId(batch) ?: throw CampusException("助教管理系统批次编号格式有变化")
            else -> throw CampusException("助教管理系统批次格式有变化")
        }
        val courses = batchId?.let { selectedBatchId ->
            pages("/api/v1/for-student/post-apply/result/search", token, mapOf("batchId" to selectedBatchId))
                .filter { it.opt("hireResult") == true }
                .map { row ->
                    val id = recordId(row) ?: throw CampusException("助教课程编号格式有变化")
                    val detail = request("/api/v1/for-student/post-apply/result/info/" + CampusHttp.encode(id), token)
                        .optJSONObject("data") ?: throw CampusException("助教课程详情格式有变化")
                    parseCourse(row, detail, frontend) ?: throw CampusException("助教课程详情缺少必要信息")
                }
        }.orEmpty()
        val params = mapOf("semesterId" to semester)
        onProgress("正在读取周汇报…")
        val weekly = pages("/api/v1/for-student/stu-week-report/search", token, params)
            .mapNotNull { parseWorkItem(it, semester, weekly = true, frontend = frontend) }
        onProgress("正在读取月汇报…")
        val monthly = pages("/api/v1/for-student/stu-month-report/search", token, params)
            .mapNotNull { parseWorkItem(it, semester, weekly = false, frontend = frontend) }
        onProgress("正在读取通知与公告…")
        val notices = listOf("notification", "notice").flatMap { kind ->
            val records = pages("/api/v1/common/$kind/search", token, mapOf("read" to "0"), "${kind}s")
            TamNoticeParser.parse(kind, records)
        }
        return TamSnapshot(courses.distinctBy { it.id }, (weekly + monthly + notices).distinctBy { it.id })
    }

    private fun login(): String = try {
        loginWithCas()
    } catch (e: NeedLoginException) {
        throw e
    } catch (_: Exception) {
        // Malformed Location/URI errors and CAS page titles can contain ticket/idToken values.
        // Do not retain the original message or cause even when the failure precedes our callback.
        throw CampusException("助教管理系统统一身份认证未完成，请检查账号权限或稍后重试")
    }

    private fun loginWithCas(): String {
        // Match the service emitted by /ucas-sso/login exactly; CAS encodes the whole value.
        val service = "$api/ucas-sso/login?redirect_uri=$frontend"
        val ticket = cas.ticket(service)
        var result = http.get(service + "&ticket=" + CampusHttp.encode(ticket), followRedirects = false)
        repeat(8) {
            val next = result.resolvedLocation()?.let(CampusHttp::upgrade)
                ?: throw CampusException("助教管理系统登录未完成，请检查校园账号是否已开通助教权限")
            if (!sameOrigin(next, base)) throw CampusException("助教管理系统登录跳转异常")
            if (URI(next).path.startsWith("/ustcta-pc/")) tokenFromCallback(next)?.let { return it }
            result = http.get(next, followRedirects = false)
        }
        throw CampusException("助教管理系统登录跳转次数过多")
    }

    private fun request(path: String, token: String, params: Map<String, String> = emptyMap()): JSONObject {
        val query = params.takeIf { it.isNotEmpty() }?.let { "?" + CampusHttp.formBody(it) }.orEmpty()
        val result = http.get(api + path + query, mapOf("Authorization" to token, "Accept" to "application/json"), false)
        if (result.code == 401 || result.code == 403) {
            throw CampusException("助教管理系统会话失效或当前账号没有访问权限")
        }
        if (result.code != 200) throw CampusException("助教管理系统请求失败（HTTP ${result.code}）")
        val json = runCatching { JSONObject(result.body) }.getOrNull()
            ?: throw CampusException("助教管理系统返回的不是数据，请稍后重试")
        // Server error text can include a request URL or token; it must not reach the UI/logs.
        if (json.has("ok") && !json.optBoolean("ok")) throw CampusException("助教管理系统未能完成读取，请检查账号权限或稍后重试")
        if (!json.has("data")) throw CampusException("助教管理系统数据格式有变化")
        return json
    }

    private fun pages(path: String, token: String, params: Map<String, String>, nested: String? = null): List<JSONObject> {
        val rows = LinkedHashMap<String, JSONObject>()
        val seenPages = HashSet<List<String>>()
        var received = 0
        var expectedTotal: Int? = null
        for (page in 1..MAX_PAGES) {
            val response = request(path, token, params + ("queryPage__" to "$page,$PAGE_SIZE"))
            val data = if (nested == null) response.optJSONArray("data") else response.optJSONObject("data")?.optJSONArray(nested)
            if (data == null) throw CampusException("助教管理系统列表格式有变化")
            val objects = (0 until data.length()).map { index ->
                data.optJSONObject(index) ?: throw CampusException("助教管理系统列表记录格式有变化")
            }
            val keys = objects.map { row ->
                val id = recordId(row) ?: throw CampusException("助教管理系统记录编号格式有变化")
                "$id:${row.optStringOrNull("reportRangeStr").orEmpty()}:${row.optStringOrNull("monthIndex").orEmpty()}"
            }
            if (keys.isNotEmpty() && !seenPages.add(keys)) throw CampusException("助教管理系统分页异常，本次没有覆盖原有数据")
            objects.forEachIndexed { index, row -> rows[keys[index]] = row }
            received += data.length()
            val pageInfo = response.optJSONObject("pageInfo")
            val total = pageInfo?.optInt("totalRows", -1) ?: -1
            if (total >= 0) expectedTotal = total
            if (data.length() == 0 && expectedTotal?.let { received < it } == true) {
                throw CampusException("助教管理系统分页数据未读取完整，本次没有覆盖原有数据")
            }
            if (data.length() == 0 || expectedTotal?.let { received >= it } == true ||
                (expectedTotal == null && data.length() < PAGE_SIZE)) return rows.values.toList()
        }
        throw CampusException("助教管理系统记录过多，本次没有覆盖原有数据")
    }

    companion object {
        const val DEFAULT_BASE = "https://tam.cmet.ustc.edu.cn"
        const val HOME_URL = "$DEFAULT_BASE/ustcta-pc/index.html#/home"
        private const val PAGE_SIZE = 100
        private const val MAX_PAGES = 20

        /** Server IDs are scalar strings or integral numbers, never serialized objects/arrays. */
        private fun recordId(row: JSONObject): String? = when (val value = row.opt("id")) {
            is String -> value.trim().takeIf { it.isNotEmpty() && it != "null" && it.length <= 512 && it.none { c -> c.isISOControl() } }
            is Number -> value.toString().takeIf { it.matches(Regex("[0-9]+")) }
            else -> null
        }

        internal fun tokenFromCallback(url: String): String? {
            val value = runCatching {
                CampusHttp.queryParam(url, "idToken") ?: CampusHttp.queryParam(url.substringAfter('#', ""), "idToken")
            }.getOrNull()
            return value?.takeIf { it.isNotBlank() && it.length <= 16_384 && it.none { c -> c.isWhitespace() || c.isISOControl() } }
        }

        private fun sameOrigin(a: String, b: String): Boolean = runCatching {
            val left = URI(a)
            val right = URI(b)
            left.scheme == right.scheme && left.host == right.host && left.port == right.port && left.userInfo == null
        }.getOrDefault(false)

        internal fun parseCourse(row: JSONObject, detail: JSONObject, frontend: String): TamCourse? {
            if (row.opt("hireResult") != true) return null
            val id = row.optStringOrNull("id") ?: return null
            val setting = detail.optJSONObject("forSettingVO") ?: row.optJSONObject("forSettingVO")
            val lesson = setting?.optJSONObject("lesson") ?: row.optJSONObject("lesson") ?: return null
            val course = lesson.optJSONObject("course")
            val name = course?.optStringOrNull("nameZh") ?: return null
            val schedule = lesson.optJSONObject("scheduleText")
            val duty = setting?.optJSONObject("assistRequestResult")?.optJSONArray("resOptionVOList")?.objects()
                ?.mapNotNull { option ->
                    val label = option.optJSONObject("assistOption")?.optStringOrNull("nameZh").orEmpty()
                    val values = option.optJSONArray("resUnitVOList")?.objects()?.mapNotNull unitValue@{ unit ->
                        val value = unit.optStringOrNull("assistUnitValue") ?: return@unitValue null
                        when (unit.optString("assistUnitType")) {
                            "BOOLEAN" -> if (value == "true" || value == "1") "是" else "否"
                            "TEXT" -> plain(value)
                            else -> value + unit.optJSONObject("assistUnit")?.optStringOrNull("nameZh").orEmpty()
                        }
                    }.orEmpty().joinToString("；")
                    listOf(label, values).filter { it.isNotBlank() }.joinToString("：").takeIf { it.isNotBlank() }
                }.orEmpty().joinToString("\n")
            return TamCourse(
                id = "tam:course:$id", title = name, code = course.optStringOrNull("code").orEmpty(),
                lessonCode = lesson.optStringOrNull("code").orEmpty(), teachers = lesson.optStringOrNull("teachers").orEmpty(),
                schedule = schedule?.optJSONObject("dateTimePlacePersonText")?.optStringOrNull("textZh")
                    ?: schedule?.optJSONObject("dateTimePlaceText")?.optStringOrNull("textZh").orEmpty(),
                duty = duty.ifBlank { plain(detail.optStringOrNull("postDuty") ?: setting?.optStringOrNull("postDuty").orEmpty()) },
                url = frontend + "index.html#/post-apply-std/result-info/" + CampusHttp.encode(id),
            )
        }

        internal fun parseWorkItem(row: JSONObject, semester: String, weekly: Boolean, frontend: String): TamWorkItem? {
            val id = row.optStringOrNull("id") ?: return null
            val status = row.optString(if (weekly) "submitStatus" else "reportStatus")
            val supportedStates = if (weekly) setOf("SUBMITTED", "NOT_SUBMITTED", "CANCELLED") else setOf("REPORTED", "UN_REPORTED")
            if (status !in supportedStates) return null
            val lesson = row.optJSONObject("lesson")
            val course = row.optStringOrNull("courseCodeAndName")
                ?: lesson?.optJSONObject("course")?.optStringOrNull("nameZh").orEmpty()
            val reportRange = row.optStringOrNull("reportRangeStr").orEmpty()
            val month = row.optInt("monthIndex").takeIf { it in 1..12 }
            val period = if (weekly) reportRange else month?.toString().orEmpty()
            val done = if (weekly) status == "SUBMITTED" else status == "REPORTED"
            val detail = listOfNotNull(
                if (weekly) reportRange.takeIf { it.isNotBlank() }?.let { "汇报日：$it" } else month?.let { "汇报月份：${it}月" },
                lesson?.optStringOrNull("teachers")?.let { "授课教师：$it" },
                lesson?.optStringOrNull("code")?.let { "课堂号：$it" },
                row.optStringOrNull("reportStatusNameZh"), row.optStringOrNull("lessonAssistWorkStatusNameZh"),
                if (weekly && status == "CANCELLED") "已撤回，待重新提交" else null,
            ).joinToString("\n")
            return TamWorkItem(
                id = "tam:${if (weekly) "weekly" else "monthly"}:$semester:$id:$period",
                title = if (weekly) "助教周汇报" else month?.let { "助教 ${it} 月汇报" } ?: "助教月汇报",
                course = course, detail = detail, due = null, done = done,
                url = frontend + "index.html#/" + if (weekly) "stu-week-report-student/index" else "stu-month-report-student/index",
                resubmissionRequired = weekly && status == "CANCELLED",
            )
        }

        private fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }
        private fun plain(html: String): String = html.replace(Regex("(?is)<(script|style)\\b[^>]*>.*?</\\1>"), "")
            .replace(Regex("(?i)<br\\s*/?>|</p>|</li>"), "\n").replace(Regex("<[^>]*>"), "")
            .replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&").trim()
    }
}

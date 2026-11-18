package cn.edu.ustc.scheduler.campus

import org.json.JSONObject
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Second classroom (young.ustc.edu.cn, 青春科大). Every request carries its parameters as
 * `requestParams`: the JSON (plus `_t`) encrypted with AES-CBC, key = last 16 chars of the access
 * token, IV = the 16 chars before those. Before login the site uses a fixed public token.
 * Follows pyustc young/service.py and second_class.py.
 */
class YoungClient(
    private val http: CampusHttp,
    private val cas: CasClient,
    private val base: String = DEFAULT_BASE,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private var token: String? = null

    fun login() {
        val service = "$base/login/sc-wisdom-group-learning/"
        val ticket = cas.ticket(service)
        val data = request("cas/client/checkSsoLogin", mapOf("ticket" to ticket, "service" to service))
        if (!data.optBoolean("success")) throw CampusException("第二课堂登录失败：" + data.optString("message"))
        token = data.optJSONObject("result")?.optStringOrNull("token") ?: throw CampusException("第二课堂没有返回令牌")
    }

    /** Activities the user signed up for or took part in, newest pages first, at most [max]. */
    fun participated(max: Int = 200, pageSize: Int = 50): List<JSONObject> {
        val records = ArrayList<JSONObject>()
        val seen = HashSet<String>()
        var reportedTotal: Int? = null
        var page = 1
        while (records.size < max) {
            val data = request("item/scParticipateItem/list", mapOf("pageNo" to page, "pageSize" to pageSize))
            if (!data.optBoolean("success")) throw CampusException("读取第二课堂失败：" + data.optString("message"))
            val result = data.getJSONObject("result")
            val array = result.getJSONArray("records")
            val total = result.optInt("total", -1)
            if (total >= 0) {
                if ((reportedTotal != null && reportedTotal != total) || records.size.toLong() + array.length() > total)
                    throw CampusException("第二课堂活动列表已变化，请刷新重试")
                reportedTotal = total
            }
            for (index in 0 until array.length()) {
                val record = array.getJSONObject(index)
                val id = record.optStringOrNull("id") ?: record.toString()
                if (!seen.add(id)) throw CampusException("第二课堂分页重复，请刷新重试")
                records += record
            }
            if (total >= 0 && records.size >= total) break
            if (array.length() < pageSize && total < 0) break
            if (array.length() == 0) throw CampusException("第二课堂活动列表不完整")
            page++
        }
        return records.take(max)
    }

    private fun request(path: String, params: Map<String, Any>): JSONObject {
        val now = clock()
        val url = "$base/login/wisdom-group-learning-bg/$path?requestParams=" +
            CampusHttp.encode(encrypt(params, now, token ?: PUBLIC_TOKEN)) + "&_t=$now"
        val headers = token?.let { mapOf("X-Access-Token" to it) } ?: emptyMap()
        val result = http.get(url, headers)
        if (result.code != 200) throw CampusException("第二课堂请求失败（HTTP ${result.code}）")
        return runCatching { JSONObject(result.body) }.getOrElse { throw CampusException("第二课堂返回的不是 JSON") }
    }

    companion object {
        const val DEFAULT_BASE = "https://young.ustc.edu.cn"
        /** Token the web front end uses before login (pyustc service.py). */
        const val PUBLIC_TOKEN = "kPBNkx0sSO3aIBaKDt9d2GJURVJfzFuP"

        fun encrypt(params: Map<String, Any>, timestamp: Long, token: String): String {
            val json = JSONObject(params).put("_t", timestamp).toString()
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(
                Cipher.ENCRYPT_MODE,
                SecretKeySpec(token.takeLast(16).toByteArray(), "AES"),
                IvParameterSpec(token.substring(token.length - 32, token.length - 16).toByteArray()),
            )
            return Base64.getEncoder().encodeToString(cipher.doFinal(json.toByteArray(Charsets.UTF_8)))
        }

        fun decrypt(payload: String, token: String): String {
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(token.takeLast(16).toByteArray(), "AES"),
                IvParameterSpec(token.substring(token.length - 32, token.length - 16).toByteArray()),
            )
            return String(cipher.doFinal(Base64.getDecoder().decode(payload)), Charsets.UTF_8)
        }

        private val TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

        /** Status codes from pyustc second_class.py. */
        private val STATUS = mapOf(
            -3 to "异常结项", 10 to "发布", 26 to "报名中", 28 to "报名已结束", 30 to "学时公示中",
            31 to "追加学时公示", 32 to "公示已结束", 33 to "学时申请中", 34 to "学时审核通过", 35 to "学时驳回", 40 to "结项",
        )

        /** Turns participated records into calendar blocks; records missing a start are skipped, and an unknown end gets a one-hour block. */
        fun events(records: List<JSONObject>): List<CampusEvent> = records.mapNotNull { record ->
            val start = record.optStringOrNull("st")?.let { runCatching { LocalDateTime.parse(it, TIME) }.getOrNull() }
                ?: return@mapNotNull null
            val end = record.optStringOrNull("et")?.let { runCatching { LocalDateTime.parse(it, TIME) }.getOrNull() }
                ?.takeIf { !it.isBefore(start) } ?: start.plusHours(1)
            val place = listOf("placeInfo", "address", "place", "location").firstNotNullOfOrNull { record.optStringOrNull(it) } ?: ""
            val status = STATUS[record.optInt("itemStatus", Int.MIN_VALUE)]
            val hours = record.optDouble("validHour", Double.NaN).takeIf { !it.isNaN() }
            CampusEvent(
                id = "young:" + (record.optStringOrNull("id") ?: "${record.optString("itemName")}@$start"),
                kind = EventKind.SECOND_CLASS,
                title = record.optStringOrNull("itemName") ?: "第二课堂活动",
                start = start,
                end = end,
                location = place,
                detail = listOfNotNull("第二课堂", status, hours?.let { "${trim(it)} 学时" }).joinToString(" · "),
            )
        }

        private fun trim(value: Double): String = if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()
    }
}

package cn.edu.ustc.scheduler.campus

import java.util.Base64
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/** What signing in with a saved password led to. */
sealed class CasLoginResult {
    /** Signed in; [tgc] is the new SOURCEID_TGC. */
    data class Success(val tgc: String) : CasLoginResult()

    /** The page reported an error (wrong password, locked account…); [message] says which, if it did. */
    data class Rejected(val message: String) : CasLoginResult()

    /** The page wants something only a person can give: a captcha, an SMS code, a second factor. */
    data class NeedsInteraction(val message: String) : CasLoginResult()
}

/**
 * Signs in to id.ustc.edu.cn with a student ID and password, without a WebView, the way pyustc's
 * cas/client.py does: the login page carries a per-visit AES key (`login-croypto`) and a flow key
 * (`login-page-flowkey`); the password and an empty captcha payload are AES-ECB encrypted with
 * that key and posted back. Success shows as a SOURCEID_TGC cookie on the redirect; a refusal is
 * HTTP 401 with the reason in `<div id="login-error-msg">` (checked against id.ustc.edu.cn on
 * 2026-10-17 with a made-up ID: "用户名或密码错误").
 *
 * Only for renewing an expired credential the user chose to keep a password for. Anything other
 * than a plain success is reported, never retried here: USTC locks accounts after repeated
 * failures, and captchas or SMS codes need the real login page.
 */
class CasLogin(
    private val http: CampusHttp,
    private val base: String = CasClient.DEFAULT_BASE,
) {
    fun login(username: String, password: String): CasLoginResult {
        val page = http.get("$base/cas/login", followRedirects = false)
        val key = field(page.body, "login-croypto")
        val flow = field(page.body, "login-page-flowkey")
        if (key == null || flow == null) {
            throw CampusException("统一身份认证的登录页和预期不同（HTTP ${page.code}），可能改版了")
        }
        val response = http.postForm(
            "$base/cas/login",
            mapOf(
                "type" to "UsernamePassword",
                "_eventId" to "submit",
                "geolocation" to "",
                "username" to normalizeUsername(username),
                "password" to encrypt(key, password),
                "captcha_payload" to encrypt(key, "{}"),
                "croypto" to key,
                "execution" to flow,
            ),
            followRedirects = false,
        )
        http.cookie("$base/cas/login", CasClient.TGC_COOKIE)?.takeIf { it.isNotBlank() }?.let { return CasLoginResult.Success(it) }
        val body = response.body
        val error = errorMessage(body) ?: field(body, "login-error-code")
        val risk = field(body, "riskMessage")
        val type = field(body, "current-login-type")
        val needsPerson = risk != null || (type != null && !type.equals("UsernamePassword", ignoreCase = true)) ||
            listOf("sso-second", "captcha-url", "captchaId", "siteKey", "netEaseCaptchaId").any { field(body, it) != null } ||
            error?.contains("验证码") == true || error?.contains("captcha", ignoreCase = true) == true
        return when {
            needsPerson -> CasLoginResult.NeedsInteraction(risk ?: error ?: "学校登录页要求验证码或二次验证")
            error != null -> CasLoginResult.Rejected(error)
            else -> CasLoginResult.NeedsInteraction("学校登录页没有登录成功，也没有说明原因（HTTP ${response.code}）")
        }
    }

    companion object {
        /** Student and staff IDs are case-insensitive; the login page itself upper-cases them. */
        fun normalizeUsername(username: String): String = username.trim().uppercase(Locale.ROOT)

        /** AES-ECB with PKCS#5/7 padding under the page's Base64 key, Base64 again, as the page's script does. */
        fun encrypt(base64Key: String, text: String): String {
            val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(Base64.getDecoder().decode(base64Key), "AES"))
            return Base64.getEncoder().encodeToString(cipher.doFinal(text.toByteArray(Charsets.UTF_8)))
        }

        /** Text inside `<div id="login-error-msg">`, where the page shows why a login failed; null when absent. */
        internal fun errorMessage(html: String): String? =
            Regex("<(\\w+)\\b[^>]*\\bid=\"login-error-msg\"[^>]*>(.*?)</\\1>", RegexOption.DOT_MATCHES_ALL).find(html)
                ?.groupValues?.get(2)?.replace(Regex("<[^>]*>"), " ")?.replace(Regex("\\s+"), " ")?.trim()?.takeIf { it.isNotEmpty() }

        /** Text of `<p id="name">…</p>`, the way the login page passes its settings; null when absent or blank. */
        internal fun field(html: String, id: String): String? =
            Regex("<p\\b[^>]*\\bid=\"${Regex.escape(id)}\"[^>]*>([^<]*)</p>").find(html)
                ?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }
    }
}

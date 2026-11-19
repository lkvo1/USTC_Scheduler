package cn.edu.ustc.scheduler.triage

import java.net.URI
import java.net.URLEncoder

/** Lists models with the same endpoint and credentials as inference, without sending a prompt. */
class ModelCatalog(private val http: JsonHttp = JsonHttp()) {
    fun list(config: LlmConfig): List<String> {
        val base = config.baseUrl.trim().trimEnd('/')
        val uri = URI(base)
        require(uri.host != null && uri.userInfo == null && uri.query == null && uri.fragment == null)
        val key = config.apiKey.trim()
        require(key.isNotEmpty())
        val headers = when (config.protocol) {
            LlmProtocol.OPENAI -> mapOf("Authorization" to "Bearer $key")
            LlmProtocol.ANTHROPIC -> mapOf("x-api-key" to key, "anthropic-version" to "2023-06-01")
            LlmProtocol.GEMINI -> mapOf("x-goog-api-key" to key)
        }
        val path = when (config.protocol) {
            LlmProtocol.OPENAI -> base.removeSuffix("/chat/completions") + "/models"
            LlmProtocol.ANTHROPIC -> (if (base.endsWith("/messages")) base.removeSuffix("/messages") else base.removeSuffix("/v1") + "/v1") + "/models?limit=100"
            LlmProtocol.GEMINI -> {
                val root = if (base.endsWith(":generateContent")) base.substringBeforeLast("/models/") else base
                (if (root.endsWith("/v1") || root.endsWith("/v1beta")) root else "$root/v1beta") + "/models?pageSize=100"
            }
        }
        val names = linkedSetOf<String>()
        val cursors = mutableSetOf<String>()
        var cursor = ""
        do {
            val suffix = if (cursor.isEmpty()) "" else {
                val field = if (config.protocol == LlmProtocol.GEMINI) "pageToken" else "after_id"
                "&$field=" + URLEncoder.encode(cursor, "UTF-8")
            }
            val page = http.get(path + suffix, headers, "模型列表")
            val gemini = config.protocol == LlmProtocol.GEMINI
            val rows = page.optJSONArray(if (gemini) "models" else "data") ?: throw TriageApiException("模型列表", null, "服务返回了无法识别的模型列表")
            for (i in 0 until rows.length()) {
                val item = rows.optJSONObject(i) ?: continue
                val methods = item.optJSONArray("supportedGenerationMethods")
                if (gemini && methods != null && (0 until methods.length()).none { methods.optString(it) == "generateContent" }) continue
                val id = if (gemini) item.optString("name").removePrefix("models/") else item.optString("id")
                if (id.isNotBlank()) names += id
            }
            cursor = when (config.protocol) {
                LlmProtocol.GEMINI -> page.optString("nextPageToken")
                LlmProtocol.ANTHROPIC -> if (page.optBoolean("has_more")) page.optString("last_id") else ""
                LlmProtocol.OPENAI -> ""
            }
            if (cursor.isNotEmpty() && (!cursors.add(cursor) || cursors.size > 100)) throw TriageApiException("模型列表", null, "模型分页异常")
        } while (cursor.isNotEmpty())
        return names.sorted()
    }
}

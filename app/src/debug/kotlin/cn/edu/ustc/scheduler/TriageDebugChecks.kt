package cn.edu.ustc.scheduler

import android.content.Context
import android.os.Bundle
import androidx.core.content.edit
import cn.edu.ustc.scheduler.feature.groups.GroupAllowlistStore
import cn.edu.ustc.scheduler.feature.groups.GroupKey
import cn.edu.ustc.scheduler.feature.triage.TriageService
import cn.edu.ustc.scheduler.triage.JevProvider
import cn.edu.ustc.scheduler.triage.KeywordConfig
import cn.edu.ustc.scheduler.triage.LlmProtocol
import cn.edu.ustc.scheduler.triage.TriageMode

/**
 * Debug-only: switches the notification triage settings from instrumentation arguments so a
 * device script can run every mode against a fake server. Prints the effective settings,
 * never the key. `-e reset true` restores the defaults (keyword mode, no keys).
 */
object TriageDebugChecks {
    @JvmStatic
    fun configure(context: Context, args: Bundle): String {
        var config = TriageService.load(context)
        if (args.getString("reset") == "true") {
            config = config.copy(
                mode = TriageMode.KEYWORD, keyword = KeywordConfig(),
                llm = config.llm.copy(protocol = LlmProtocol.OPENAI, baseUrl = "", model = "", apiKey = ""),
                jev = config.jev.copy(provider = JevProvider.OPENROUTER, baseUrl = "", model = "", apiKey = "", threshold = 0.5),
                prefilter = true, fallbackToKeywords = true,
            )
        }
        args.getString("mode")?.let { config = config.copy(mode = TriageMode.valueOf(it)) }
        args.getString("require_date")?.let { config = config.copy(keyword = config.keyword.copy(requireDate = it == "true")) }
        args.getString("prefilter")?.let { config = config.copy(prefilter = it == "true") }
        args.getString("fallback")?.let { config = config.copy(fallbackToKeywords = it == "true") }
        args.getString("llm_protocol")?.let { config = config.copy(llm = config.llm.copy(protocol = LlmProtocol.valueOf(it))) }
        args.getString("llm_base")?.let { config = config.copy(llm = config.llm.copy(baseUrl = it)) }
        args.getString("llm_model")?.let { config = config.copy(llm = config.llm.copy(model = it)) }
        args.getString("llm_key")?.let { config = config.copy(llm = config.llm.copy(apiKey = it)) }
        args.getString("jev_provider")?.let { config = config.copy(jev = config.jev.copy(provider = JevProvider.valueOf(it))) }
        args.getString("jev_base")?.let { config = config.copy(jev = config.jev.copy(baseUrl = it)) }
        args.getString("jev_model")?.let { config = config.copy(jev = config.jev.copy(model = it)) }
        args.getString("jev_key")?.let { config = config.copy(jev = config.jev.copy(apiKey = it)) }
        TriageService.save(context, config)
        TriageService.clearLog(context)
        val saved = TriageService.load(context)
        return "PASS: triage_config mode=${saved.mode} llm=${saved.llm.protocol}@${saved.llm.baseUrl.ifBlank { "-" }} model=${saved.llm.model.ifBlank { "-" }} " +
            "llmKey=${saved.llm.apiKey.isNotEmpty()} jev=${saved.jev.provider}→${saved.jev.endpoint().ifBlank { "-" }} jevKey=${saved.jev.apiKey.isNotEmpty()} " +
            "requireDate=${saved.keyword.requireDate} prefilter=${saved.prefilter} fallback=${saved.fallbackToKeywords}\n"
    }

    /**
     * Ticks the fixture's synthetic group in the allowlist so tests pass a "selected groups only"
     * setting. Reports whether it was newly added, so the script removes only what it added.
     * Real QQ/WeChat entries are never touched.
     */
    @JvmStatic
    fun allowTestGroup(context: Context, args: Bundle): String {
        val title = args.getString("title") ?: return "FAIL: 缺少 title\n"
        val store = GroupAllowlistStore(context)
        val key = GroupKey(FIXTURE, title)
        val added = key !in store.allowed()
        store.setAllowed(key, true)
        return "PASS: allowlist_allow added=$added mode=${store.mode}\n"
    }

    @JvmStatic
    fun removeTestGroup(context: Context, args: Bundle): String {
        val title = args.getString("title") ?: return "FAIL: 缺少 title\n"
        GroupAllowlistStore(context).setAllowed(GroupKey(FIXTURE, title), false)
        return "PASS: allowlist_remove\n"
    }

    /** Drops the fixture's synthetic chats from "recently seen groups"; real QQ/WeChat entries stay. */
    @JvmStatic
    fun forgetFixtureGroups(context: Context): String {
        val prefs = context.getSharedPreferences("group_allowlist", Context.MODE_PRIVATE)
        val recent = org.json.JSONArray(prefs.getString("recent", "[]"))
        val kept = org.json.JSONArray()
        var removed = 0
        for (i in 0 until recent.length()) {
            val item = recent.getJSONObject(i)
            if (item.optString("p") == FIXTURE) removed++ else kept.put(item)
        }
        // Synchronous: the instrumentation process is killed right after this phase.
        prefs.edit(commit = true) { putString("recent", kept.toString()) }
        return "PASS: allowlist_forget_fixture removed=$removed kept=${kept.length()}\n"
    }

    private const val FIXTURE = "cn.edu.ustc.scheduler.fixture"

    /** The decision log (source label, mode, result; no text) for the script to compare. */
    @JvmStatic
    fun log(context: Context): String = buildString {
        TriageService.log(context).forEach { append("LOG ").append(it.mode).append(" | task=").append(it.isTask).append(" | n=").append(it.count).append(" | ").append(it.explanation).append('\n') }
        append("PASS: triage_log\n")
    }
}

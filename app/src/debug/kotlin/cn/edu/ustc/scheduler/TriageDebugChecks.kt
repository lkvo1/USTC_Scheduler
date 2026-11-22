package cn.edu.ustc.scheduler

import android.content.Context
import android.os.Bundle
import androidx.core.content.edit
import cn.edu.ustc.scheduler.feature.groups.GroupAllowlistStore
import cn.edu.ustc.scheduler.feature.groups.GroupKey
import cn.edu.ustc.scheduler.feature.listen.ListenApps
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

    /**
     * `-e strict true|false` treats the fixture like any third-party app; `-e fixture on|off`
     * adds or removes it from "监听的应用". Prints the selection, never anything else.
     */
    @JvmStatic
    fun listenConfig(context: Context, args: Bundle): String {
        args.getString("strict")?.let { ListenApps.setStrictFixture(context, it == "true") }
        args.getString("fixture")?.let { ListenApps.setListened(context, FIXTURE, it == "on") }
        return "PASS: listen_config strict=${ListenApps.strictFixture(context)} fixtureListened=${ListenApps.isListened(context, FIXTURE)} " +
            "label=${ListenApps.label(context, FIXTURE)} count=${ListenApps.packages(context).size}\n"
    }

    /** Only the named synthetic notification can be inspected or retried by this check. */
    @JvmStatic fun retryFixture(context: Context, args: Bundle): String {
        val marker = requireNotNull(args.getString("marker"))
        require(Regex("TRG[0-9A-F]{8}").matches(marker))
        val db = cn.edu.ustc.scheduler.feature.triage.RetryStore.get(context)
        val matching = db.ids(false).filter { id -> db.read(id)?.let { d ->
            d.optString("pkg") == FIXTURE && d.optString("kind") == "notice" && marker in d.optString("text")
        } == true }
        val action = args.getString("action")
        if (action == "finished") {
            check(matching.isEmpty())
            return "PASS: retry_fixture\n"
        }
        val key = matching.single()
        db.readableDatabase.rawQuery("SELECT input,attempts,due FROM jobs WHERE id=?", arrayOf(key)).use {
            check(it.moveToFirst() && !String(it.getBlob(0), Charsets.ISO_8859_1).contains(marker))
            check(it.getInt(1) > 0 && it.getLong(2) > System.currentTimeMillis())
        }
        when (action) {
            "due" -> {
                val model = TriageService.load(context).llm
                require(java.net.URI(model.baseUrl).host == "127.0.0.1" && model.model == "fake-model" && model.apiKey == "fake-key")
                // The system job is forced by the host. Protect unrelated data on shared test devices.
                require(db.pending() == 1)
                db.writableDatabase.execSQL("UPDATE jobs SET due=0 WHERE id=?", arrayOf(key))
                cn.edu.ustc.scheduler.feature.triage.RecognitionRetryJob.schedule(context)
            }
            "discard" -> db.remove(key)
        }
        return "PASS: retry_fixture\n"
    }

    private const val FIXTURE = "cn.edu.ustc.scheduler.fixture"

    /**
     * Saves the user's current triage settings (keys stay encrypted in SecretStore under backup
     * names) so a test can restore them afterwards instead of resetting to defaults.
     */
    @JvmStatic
    fun backup(context: Context): String {
        val config = TriageService.load(context)
        val secrets = cn.edu.ustc.scheduler.feature.triage.SecretStore(context)
        secrets.put(BACKUP_LLM, config.llm.apiKey)
        secrets.put(BACKUP_JEV, config.jev.apiKey)
        val noKeys = config.copy(llm = config.llm.copy(apiKey = ""), jev = config.jev.copy(apiKey = ""))
        context.getSharedPreferences(BACKUP_FILE, Context.MODE_PRIVATE).edit(commit = true) {
            putString("mode", noKeys.mode.name)
            putString("llm", "${noKeys.llm.protocol.name}\u001F${noKeys.llm.baseUrl}\u001F${noKeys.llm.model}")
            putString("jev", "${noKeys.jev.provider.name}\u001F${noKeys.jev.baseUrl}\u001F${noKeys.jev.model}\u001F${noKeys.jev.threshold}")
            putString("keyword", listOf(noKeys.keyword.triggers.joinToString("\n"), noKeys.keyword.excludes.joinToString("\n"), noKeys.keyword.dateRegexes.joinToString("\n")).joinToString("\u001E"))
            putBoolean("require_date", noKeys.keyword.requireDate)
            putBoolean("prefilter", noKeys.prefilter)
            putBoolean("fallback", noKeys.fallbackToKeywords)
            putBoolean("present", true)
        }
        return "PASS: triage_backup mode=${config.mode} llmKey=${config.llm.apiKey.isNotEmpty()} jevKey=${config.jev.apiKey.isNotEmpty()}\n"
    }

    /**
     * For UI checks of the paste dialog, which follows 任务识别方式: default keyword rules keep the
     * expected titles and times exact and send nothing to the user's AI. A backup left by an
     * interrupted run already holds the user's settings, so it is kept rather than overwritten.
     * Undo with [restore].
     */
    @JvmStatic
    fun useKeywordRules(context: Context) {
        if (!context.getSharedPreferences(BACKUP_FILE, Context.MODE_PRIVATE).getBoolean("present", false)) backup(context)
        TriageService.save(context, TriageService.load(context).copy(mode = TriageMode.KEYWORD, keyword = KeywordConfig()))
    }

    @JvmStatic
    fun restore(context: Context): String {
        val p = context.getSharedPreferences(BACKUP_FILE, Context.MODE_PRIVATE)
        if (!p.getBoolean("present", false)) return "PASS: triage_restore nothing-to-restore\n"
        val secrets = cn.edu.ustc.scheduler.feature.triage.SecretStore(context)
        val llm = p.getString("llm", "")!!.split('\u001F')
        val jev = p.getString("jev", "")!!.split('\u001F')
        val keyword = p.getString("keyword", "")!!.split('\u001E')
        var config = TriageService.load(context)
        config = config.copy(
            mode = TriageMode.valueOf(p.getString("mode", "KEYWORD")!!),
            keyword = KeywordConfig(
                triggers = TriageService.lines(keyword.getOrElse(0) { "" }).ifEmpty { KeywordConfig().triggers },
                excludes = TriageService.lines(keyword.getOrElse(1) { "" }).ifEmpty { KeywordConfig().excludes },
                dateRegexes = TriageService.regexLines(keyword.getOrElse(2) { "" }),
                requireDate = p.getBoolean("require_date", true),
            ),
            llm = config.llm.copy(protocol = LlmProtocol.valueOf(llm[0]), baseUrl = llm.getOrElse(1) { "" }, model = llm.getOrElse(2) { "" }, apiKey = secrets.get(BACKUP_LLM)),
            jev = config.jev.copy(
                provider = JevProvider.valueOf(jev[0]), baseUrl = jev.getOrElse(1) { "" }, model = jev.getOrElse(2) { "" },
                threshold = jev.getOrElse(3) { "0.5" }.toDouble(), apiKey = secrets.get(BACKUP_JEV),
            ),
            prefilter = p.getBoolean("prefilter", true),
            fallbackToKeywords = p.getBoolean("fallback", true),
        )
        TriageService.save(context, config)
        secrets.put(BACKUP_LLM, "")
        secrets.put(BACKUP_JEV, "")
        p.edit(commit = true) { clear() }
        return "PASS: triage_restore mode=${config.mode} llmKey=${config.llm.apiKey.isNotEmpty()} jevKey=${config.jev.apiKey.isNotEmpty()}\n"
    }

    private const val BACKUP_FILE = "triage_test_backup"
    private const val BACKUP_LLM = "backup_llm_key"
    private const val BACKUP_JEV = "backup_jev_key"

    /** The decision log (source label, mode, result; no text) for the script to compare. */
    @JvmStatic
    fun log(context: Context): String = buildString {
        TriageService.log(context).forEach { append("LOG ").append(it.mode).append(" | task=").append(it.isTask).append(" | n=").append(it.count).append(" | waiting=").append(it.waiting).append(" | ").append(it.explanation).append('\n') }
        append("PASS: triage_log\n")
    }
}

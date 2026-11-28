package cn.edu.ustc.scheduler.desktop

import cn.edu.ustc.scheduler.RuleParser
import cn.edu.ustc.scheduler.campus.*
import cn.edu.ustc.scheduler.mail.*
import org.json.JSONArray
import org.json.JSONObject

internal class Sources(
    private val db: Store,
    private val secrets: Secrets,
    private val fetchPage: (String, PageValidators) -> PageCopy? = CoursePage::fetch,
    private val fetchMail: (MailAccount, MailCursor, Long) -> MailFetch = { account, cursor, now ->
        MailClient().fetch(account, cursor, now)
    },
) {
    fun add(input: JSONObject): JSONObject {
        val type = input.getString("type")
        val frequency = input.getInt("frequency")
        require(frequency in 15..10080) { "间隔应为 15 分钟至 7 天" }
        val address =
            when (type) {
                "page" -> CoursePage.address(input.getString("address")).toString()
                "mail" ->
                    MailAccount.normalizeAddress(input.getString("address"))
                        ?: throw IllegalArgumentException("请填写科大邮箱")
                else -> throw IllegalArgumentException("来源类型无效")
            }
        val id = digest(type + ":" + address)
        val row = db.get("sources", id) ?: obj("next" to 0, "status" to "等待首次检查")
        val password = input.optString("password")
        if (type == "mail" && password.isNotBlank()) secrets.save("mail-" + id, password)
        return db.put(
            "sources",
            id,
            row.put("type", type)
                .put("address", address)
                .put("frequency", frequency)
                .put("name", input.optString("name").trim().ifBlank { address }),
        )
    }

    @Synchronized
    fun check(id: String) {
        val generation = db.generation
        val row = db.get("sources", id) ?: return
        if (!row.optBoolean("enabled",true)) return
        val now = System.currentTimeMillis()
        try {
            val saved = db.get("sourceCache", id) ?: JSONObject()
            val entries = mutableListOf<JSONObject>()
            val status =
                if (row.getString("type") == "page") {
                    val page =
                        fetchPage(
                            row.getString("address"),
                            PageValidators(
                                saved.optString("target"),
                                saved.optString("etag"),
                                saved.optString("modified"),
                            ),
                        )
                    if (page == null) "网页无变化"
                    else {
                        val known =
                            saved.optJSONArray("lines")?.let { a ->
                                (0 until a.length()).mapTo(mutableSetOf()) { a.getString(it) }
                            }
                        if (known != null)
                            for (line in
                                page.lines.filter { digest(it.text + "\n" + it.links) !in known }) {
                                entries +=
                                    RuleParser.extract(line.text, row.getString("address"), now)
                                        .map { it.entry() }
                            }
                        saved
                            .put("target", page.validators.target)
                            .put("etag", page.validators.etag)
                            .put("modified", page.validators.modified)
                            .put(
                                "lines",
                                JSONArray(page.lines.map { digest(it.text + "\n" + it.links) }),
                            )
                        if (known == null) "已记录网页基线" else "检查完成"
                    }
                } else {
                    val pass = secrets.read("mail-" + id)
                    require(pass.isNotEmpty()) { "等待邮箱专用密码" }
                    val mail =
                        fetchMail(
                            MailAccount(row.getString("address"), pass),
                            MailCursor(saved.optLong("validity"), saved.optLong("uid")),
                            now,
                        )
                    var receipts = 0
                    for (msg in mail.messages) {
                        if (
                            BbSubmissionReceipt.matches(
                                msg.fromName,
                                msg.fromAddress,
                                msg.subject,
                                msg.body,
                            )
                        ) {
                            receipts++
                            continue
                        }
                        entries +=
                            RuleParser.extract(
                                    msg.subject + "\n" + msg.body,
                                    row.getString("address"),
                                    msg.sentAt,
                                )
                                .map { it.entry() }
                    }
                    saved.put("uid", mail.cursor.lastUid).put("validity", mail.cursor.uidValidity)
                    "已过滤 ${receipts} 封提交回执"
                }
            db.transaction {
                if (db.generation != generation || db.get("sources", id) == null) return@transaction
                val counts = db.importRows(entries)
                db.put("sourceCache", id, saved)
                record(row, now, status + " · 新增 " + counts.getInt("added") + " 项")
            }
        } catch (_: Exception) {
            db.transaction {
                if (db.generation == generation && db.get("sources", id) != null)
                    record(row, now, "检查失败，请核对网络和来源设置")
            }
        }
    }

    private fun record(row: JSONObject, now: Long, text: String) {
        val current = db.get("sources", row.getString("id")) ?: return
        db.put(
            "sources",
            row.getString("id"),
            current
                .put("last", now)
                .put("next", now + current.getLong("frequency") * 60000)
                .put("status", text),
        )
    }

    fun tick() {
        val now = System.currentTimeMillis()
        db.list("sources")
            .filter { it.optLong("next") <= now }
            .forEach { check(it.getString("id")) }
    }
}

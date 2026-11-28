package cn.edu.ustc.scheduler.desktop

import cn.edu.ustc.scheduler.sync.*
import java.util.UUID
import org.json.JSONObject

internal class DeviceSync(private val db: Store, private val secrets: Secrets) {
    @Volatile private var message = ""

    private fun config() = db.get("deviceSync", "config") ?: obj()

    fun status(): JSONObject {
        val c = config()
        val note = if (c.optBoolean("restored"))
            "备份已恢复。重新启用同步后，这次恢复产生的修改和删除也会同步到其他设备。"
        else message
        return c.fieldCopy("user", "library", "enabled", "last").put("message", note)
    }

    @Synchronized
    fun restore(backup: JSONObject): JSONObject = db.transaction {
        // Finish any in-flight publication before replacing local rows and pausing this device.
        val c = db.get("deviceSync", "config")
        if (c != null) db.put("deviceSync", "config", c.put("enabled", false).put("restored", true))
        db.restore(backup)
    }

    @Synchronized
    fun configure(input: JSONObject): JSONObject {
        val c = config()
        if (!input.optBoolean("enabled")) {
            c.put("enabled", false)
            db.put("deviceSync", "config", c)
            message = "已暂停同步"
            return status()
        }
        val user = input.getString("user").trim()
        val library = input.getString("library").trim()
        require(user.isNotEmpty() && library.isNotEmpty()) { "请填写云盘 WebDAV 账号和资料库" }
        val space = fingerprint("$user\n$library")
        val password =
            input.optString("password").ifBlank {
                if (space == c.optString("space")) secrets.read("drive-$space") else ""
            }
        require(password.isNotEmpty()) { "请填写云盘 WebDAV 专用密码" }
        CloudDrive(user, password, library).files()
        val persisted = secrets.save("drive-$space", password)
        c.remove("restored")
        if (space != c.optString("space")) {
            c.remove("last")
            c.remove("checksum")
        }
        db.put(
            "deviceSync",
            "config",
            c.put("space", space).put("user", user).put("library", library).put("enabled", true),
        )
        sync()
        if (!persisted) message += "；关闭桌面服务后需要重新填写专用密码"
        return status()
    }

    @Synchronized
    fun sync(): JSONObject {
        val c = config()
        if (!c.optBoolean("enabled")) return status()
        try {
            val space = c.getString("space")
            val saved = db.get("replicas", space) ?: obj("device" to UUID.randomUUID().toString())
            val device = saved.getString("device")
            val cloud =
                CloudDrive(
                    c.getString("user"),
                    secrets.read("drive-$space"),
                    c.getString("library"),
                )
            val sum =
                syncDrive(cloud, device, c.optString("checksum")) { peers ->
                    db.transaction {
                        val replica = Replica(device, saved)
                        replica.reconcile(rows(), peers, ::apply, ::rows)
                        db.put("replicas", space, saved)
                        replica.document()
                    }
                }
            db.put(
                "deviceSync",
                "config",
                c.put("checksum", sum).put("last", System.currentTimeMillis()),
            )
            message = "已与科大云盘同步"
        } catch (e: Exception) {
            message = e.message?.takeIf { it.any { c -> c in '一'..'龥' } } ?: "同步未完成，请检查网络后重试"
            throw IllegalArgumentException(message)
        }
        return status()
    }

    private fun rows(): Rows = buildMap {
        fun collect(kind: String, bucket: String, encode: (JSONObject) -> JSONObject) {
            for (row in db.list(bucket)) put("$kind/${row.getString("id")}", encode(row))
        }
        for (row in db.list("events")) if (!row.getString("id").startsWith("campus:"))
            put("event/" + row.getString("id"), eventFields(row))
        collect("state", "states") { it.fieldCopy("event", "date", "state") }
        collect("source", "sources", ::sourceFields)
        collect("course", "courses", ::courseFields)
        collect("section", "sections", ::sectionFields)
    }

    private fun apply(key: String, data: JSONObject?) {
        val id = key.substringAfter('/')
        val bucket =
            when (key.substringBefore('/')) {
                "event" -> "events"
                "state" -> "states"
                "course" -> "courses"
                "source" -> "sources"
                "section" -> "sections"
                else -> return
            }
        if (data == null) {
            db.remove(bucket, id)
            return
        }
        val merged = db.get(bucket, id) ?: obj()
        data.namesList().forEach { merged.put(it, data.get(it)) }
        when (bucket) {
            "events" -> {
                val event = db.event(merged, id)
                merged.optJSONObject("pattern")?.let {
                    db.put(bucket, id, event.put("pattern", it))
                }
            }
            "courses" ->
                db.put(
                    bucket,
                    id,
                    merged.put(
                        "canCollect",
                        merged.optString("role") in
                            setOf("TeachingAssistant", "Instructor", "Grader"),
                    ),
                )
            "sections" -> {
                val localRows = db.get(bucket, id)?.optJSONArray("rows")?.objects().orEmpty()
                val existing = localRows.associateBy { it.optString("id", it.optString("title")) }
                val materials = localRows.groupBy { it.optString("title") to it.optString("text") }
                for (row in merged.getJSONArray("rows").objects()) {
                    val local =
                        if (id.endsWith("/资源"))
                            materials[row.optString("title") to row.optString("text")]
                                ?.singleOrNull()
                        else existing[row.optString("id", row.optString("title"))]
                    local?.let {
                        if (id.endsWith("/资源") && local.has("id"))
                            row.put("id", local.getString("id"))
                        for (field in listOf("files", "url")) if (local.has(field))
                            row.put(field, local.get(field))
                    }
                }
                db.put(bucket, id, merged)
            }
            else -> db.put(bucket, id, merged)
        }
    }
}

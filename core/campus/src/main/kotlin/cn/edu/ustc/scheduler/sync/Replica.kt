package cn.edu.ustc.scheduler.sync

import java.security.MessageDigest
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

typealias Rows = Map<String, JSONObject>

fun JSONObject.namesList() = keys().asSequence().toList()

fun JSONObject.fieldCopy(vararg names: String) =
    JSONObject().also { copy -> names.forEach { if (has(it)) copy.put(it, get(it)) } }

fun stable(value: Any?): String =
    when (value) {
        is JSONObject ->
            value.namesList().sorted().joinToString(",", "{", "}") {
                JSONObject.quote(it) + ":" + stable(value.get(it))
            }
        is JSONArray ->
            (0 until value.length()).joinToString(",", "[", "]") { stable(value.get(it)) }
        is String -> JSONObject.quote(value)
        else -> value.toString()
    }

fun fingerprint(text: String) =
    MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") {
        "%02x".format(it)
    }

/**
 * One register per field, plus an explicit existence register. Offline deletes win ties. A
 * projection omits fields unsupported on its platform; these survive the round trip.
 */
class Replica(val device: String, val state: JSONObject) {
    private val records = state.optJSONObject("records") ?: JSONObject()
    private var clock = state.optLong("clock")
    private var baseline = state.optJSONObject("baseline") ?: JSONObject()
    private val allowed = setOf("event", "state", "source", "course", "section")

    fun reconcile(
        local: Rows,
        peers: List<JSONObject>,
        apply: (String, JSONObject?) -> Unit,
        read: () -> Rows,
    ) {
        val stamp = Math.addExact(clock, 1)
        fun set(key: String, field: String, value: Any) {
            val row = records.optJSONObject(key) ?: JSONObject().also { records.put(key, it) }
            row.put(field, JSONArray().put(stamp).put(device).put(value))
            clock = stamp
        }
        for ((key, row) in local) {
            val old = baseline.optJSONObject(key)
            if (old == null) set(key, "@live", true)
            row.namesList().forEach { f ->
                require(f != "@live")
                if (old == null || !old.has(f) || stable(old.opt(f)) != stable(row.get(f)))
                    set(key, f, row.get(f))
            }
        }
        val hasRoster = local.keys.any { it.startsWith("course/") }
        baseline.namesList().filterNot(local::containsKey).forEach {
            // Signing out clears the device cache without withdrawing shared records.
            if (hasRoster || (!it.startsWith("course/") && !it.startsWith("section/")))
                set(it, "@live", false)
        }
        val changedRemote = mutableSetOf<String>()
        for (peer in peers) {
            require(peer.getInt("version") == 1) { "同步格式需要更新客户端" }
            val changes = peer.getJSONObject("records")
            for (key in changes.namesList()) {
                require(
                    key.substringBefore('/') in allowed && key.substringAfter('/', "").isNotBlank()
                )
                val record =
                    records.optJSONObject(key) ?: JSONObject().also { records.put(key, it) }
                val incoming = changes.getJSONObject(key)
                for (field in incoming.namesList()) {
                    val r = incoming.getJSONArray(field)
                    val tick = r.getLong(0)
                    require(tick in 1 until Long.MAX_VALUE && r.length() == 3)
                    UUID.fromString(r.getString(1))
                    val old = record.optJSONArray(field)
                    fun winner(): Boolean {
                        if (old == null || tick != old.getLong(0))
                            return old == null || tick > old.getLong(0)
                        if (field == "@live" && r.getBoolean(2) != old.getBoolean(2))
                            return !r.getBoolean(2)
                        return r.getString(1) > old.getString(1)
                    }
                    if (winner()) {
                        record.put(field, r)
                        changedRemote.add(key)
                    }
                    clock = maxOf(clock, tick)
                }
            }
        }
        for (key in changedRemote.sortedBy { if (it.startsWith("state/")) 1 else 0 }) {
            val record = records.getJSONObject(key)
            val alive = record.getJSONArray("@live").getBoolean(2)
            val row = JSONObject()
            for (f in record.namesList()) if (f != "@live")
                row.put(f, record.getJSONArray(f).get(2))
            val before = local[key]
            if (!alive && before != null) apply(key, null)
            if (
                alive &&
                    (before == null ||
                        row.namesList().any { f -> stable(row.opt(f)) != stable(before.opt(f)) })
            )
                apply(key, row)
        }
        val projected = read()
        val checkpoint = JSONObject(local)
        for (key in changedRemote) if (projected[key] == null) checkpoint.remove(key)
        else checkpoint.put(key, projected[key])
        baseline = JSONObject(checkpoint.toString())
        state.put("records", records).put("clock", clock).put("baseline", baseline)
    }

    fun document() = JSONObject().put("version", 1).put("records", records)
}

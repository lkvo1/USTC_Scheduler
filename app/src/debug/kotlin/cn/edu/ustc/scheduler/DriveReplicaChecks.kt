package cn.edu.ustc.scheduler

import android.content.Context
import android.content.ContextWrapper
import cn.edu.ustc.scheduler.feature.sync.MobileRows
import cn.edu.ustc.scheduler.feature.sync.readReplicaState
import cn.edu.ustc.scheduler.sync.Replica
import cn.edu.ustc.scheduler.sync.patternFor
import java.util.UUID
import org.json.JSONObject

/** Exercise the shared protocol with Android's platform JSON and the native task database. */
object DriveReplicaChecks {
    @JvmStatic
    fun run(context: Context): String {
        val prefix = "drive-check-" + UUID.randomUUID()
        val app =
            object : ContextWrapper(context) {
                override fun getApplicationContext(): Context = this

                override fun getSharedPreferences(name: String, mode: Int) =
                    context.getSharedPreferences(prefix + name, mode)
            }
        val task = JSONObject("""{"title":"同步验证","start":"","repeat":"none","notes":"模拟日程"}""")
        val course = JSONObject("""{"name":"示例助教课程","role":"TeachingAssistant","code":"TEST"}""")
        val events = mutableMapOf("event/sample" to task, "course/test" to course)
        val peer = Replica(UUID.randomUUID().toString(), JSONObject())
        peer.reconcile(events, emptyList(), { _, _ -> }, { events })
        val phone = Replica(UUID.randomUUID().toString(), JSONObject())
        try {
            TaskStore(app, prefix).use { store ->
                val db = store.writableDatabase
                db.execSQL("CREATE TABLE cloud_replica(space TEXT PRIMARY KEY, body TEXT NOT NULL)")
                check(readReplicaState(db, "first-sync").length() == 0)
                val large = "课程表📚".repeat(260_000)
                db.execSQL("INSERT INTO cloud_replica VALUES (?,?)",
                    arrayOf("populated", JSONObject().put("text", large).toString()))
                check(readReplicaState(db, "populated").getString("text") == large) { "large replica read" }
                val local = MobileRows(app, store)
                phone.reconcile(
                    local.rows(),
                    listOf(JSONObject(peer.document().toString())),
                    local::apply,
                    local::rows,
                )
                val imported = checkNotNull(store.get("sample"))
                check(imported.title == "同步验证") { "native task title" }
                check(local.rows().getValue("course/test").getString("role") == "TeachingAssistant") { "cached course role" }
                imported.notes = "手机修改"
                store.save(imported)
                phone.reconcile(local.rows(), emptyList(), local::apply, local::rows)
                peer.reconcile(
                    events,
                    listOf(JSONObject(phone.document().toString())),
                    { k, v -> if (v != null) events[k] = v else events.remove(k) },
                    { events },
                )
                check(events.getValue("event/sample").getString("notes") == "手机修改") { "native note edit" }
                check(
                    patternFor(
                            JSONObject(
                                """{"start":"2026-11-28T09:00","title":"测试","repeat":"daily"}"""
                            )
                        )
                        .getJSONArray("days")
                        .length() == 7
                )
                store.delete("sample", false)
                phone.reconcile(local.rows(), emptyList(), local::apply, local::rows)
                peer.reconcile(
                    events,
                    listOf(phone.document()),
                    { k, v -> if (v == null) events.remove(k) },
                    { events },
                )
                check("event/sample" !in events) { "offline deletion" }
            }
        } finally {
            context.deleteDatabase(prefix)
            listOf("sync_attributes", "course_display_cache").forEach {
                context.deleteSharedPreferences(prefix + it)
            }
        }
        return "PASS: Android shared drive round trip\n"
    }
}

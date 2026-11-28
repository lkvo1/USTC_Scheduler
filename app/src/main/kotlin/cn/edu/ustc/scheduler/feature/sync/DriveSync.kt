package cn.edu.ustc.scheduler.feature.sync

import android.content.Context
import cn.edu.ustc.scheduler.TaskStore
import cn.edu.ustc.scheduler.feature.recurring.RecurringTasks
import cn.edu.ustc.scheduler.feature.triage.SecretStore
import cn.edu.ustc.scheduler.sync.*
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.json.JSONObject

object DriveSync {
    internal val courseChanges = kotlinx.coroutines.flow.MutableStateFlow(0L)
    private val worker = Executors.newSingleThreadScheduledExecutor()
    private var timer: java.util.concurrent.ScheduledFuture<*>? = null

    internal fun prefs(app: Context) = app.getSharedPreferences("cloud_drive", Context.MODE_PRIVATE)

    @JvmStatic
    @Synchronized
    fun foreground(context: Context) {
        val app = context.applicationContext
        if (timer == null)
            timer = worker.scheduleWithFixedDelay({ automatic(app) }, 0, 60, TimeUnit.SECONDS)
    }

    @JvmStatic
    @Synchronized
    fun background() {
        timer?.cancel(false)
        timer = null
    }

    fun automatic(context: Context) {
        if (prefs(context).getBoolean("enabled", false)) runCatching { sync(context) }
    }

    @Synchronized
    fun configure(app: Context, user: String, library: String, password: String) {
        val p = prefs(app)
        val space = fingerprint("$user\n$library")
        val vault = SecretStore(app)
        val pass =
            password.ifBlank {
                if (space == p.getString("space", "")) vault.get("drive-$space") else ""
            }
        require(pass.isNotEmpty()) { "请填写 WebDAV 专用密码" }
        CloudDrive(user, pass, library).files()
        vault.put("drive-$space", pass)
        val edit =
            p.edit()
                .putBoolean("enabled", true)
                .putString("user", user)
                .putString("library", library)
                .putString("space", space)
        if (space != p.getString("space", "")) edit.remove("checksum").remove("last")
        check(edit.commit())
        sync(app)
    }

    @Synchronized
    fun pause(app: Context) {
        prefs(app).edit().putBoolean("enabled", false).putString("message", "已暂停同步").apply()
    }

    @Synchronized
    fun sync(app: Context) {
        val p = prefs(app)
        if (!p.getBoolean("enabled", false)) return
        try {
            val space = p.getString("space", null)!!
            val device =
                p.getString("device", null)
                    ?: UUID.randomUUID().toString().also {
                        check(p.edit().putString("device", it).commit())
                    }
            val drive =
                CloudDrive(
                    p.getString("user", "")!!,
                    SecretStore(app).get("drive-$space"),
                    p.getString("library", "")!!,
                )
            val sum =
                syncDrive(drive, device, p.getString("checksum", "")!!) { peers ->
                    TaskStore(app).use { store ->
                        val adapter = MobileRows(app, store)
                        lateinit var doc: JSONObject
                        RecurringTasks.lockedForSync {
                            store.withSyncTransaction {
                                val db = store.writableDatabase
                                db.execSQL(
                                    "CREATE TABLE IF NOT EXISTS cloud_replica(space TEXT PRIMARY KEY, body TEXT NOT NULL)"
                                )
                                val state =
                                    db.rawQuery(
                                            "SELECT body FROM cloud_replica WHERE space=?",
                                            arrayOf(space),
                                        )
                                        .use { cur ->
                                            if (cur.moveToFirst()) JSONObject(cur.getString(0))
                                            else JSONObject()
                                        }
                                val replica = Replica(device, state)
                                var cacheChanged = false
                                replica.reconcile(
                                    adapter.rows(),
                                    peers,
                                    { key, row ->
                                        adapter.apply(key, row)
                                        if (key.startsWith("course/") || key.startsWith("section/"))
                                            cacheChanged = true
                                    },
                                    adapter::rows,
                                )
                                if (cacheChanged) courseChanges.value++
                                db.execSQL(
                                    "INSERT OR REPLACE INTO cloud_replica VALUES (?,?)",
                                    arrayOf(space, state.toString()),
                                )
                                doc = replica.document()
                            }
                        }
                        doc
                    }
                }
            check(
                p.edit()
                    .putString("checksum", sum)
                    .putLong("last", System.currentTimeMillis())
                    .putString("message", "已与科大云盘同步")
                    .commit()
            )
        } catch (e: Exception) {
            val msg = e.message?.takeIf { it.any { c -> c in '一'..'龥' } } ?: "同步未完成，请检查网络后重试"
            p.edit().putString("message", msg).apply()
            throw IllegalStateException(msg)
        }
    }
}

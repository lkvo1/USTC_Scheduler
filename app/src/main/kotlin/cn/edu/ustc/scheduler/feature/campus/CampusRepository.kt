package cn.edu.ustc.scheduler.feature.campus

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebSettings
import cn.edu.ustc.scheduler.Task
import cn.edu.ustc.scheduler.campus.CAMPUS_ZONE
import cn.edu.ustc.scheduler.campus.CampusEvent
import cn.edu.ustc.scheduler.campus.CampusSnapshot
import cn.edu.ustc.scheduler.campus.CampusSync
import cn.edu.ustc.scheduler.campus.EventKind
import cn.edu.ustc.scheduler.campus.NeedLoginException
import cn.edu.ustc.scheduler.campus.SnapshotCodec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.concurrent.Executors

data class CampusState(
    val loggedIn: Boolean = false,
    val snapshot: CampusSnapshot? = null,
    val syncing: Boolean = false,
    val error: String? = null,
    val needLogin: Boolean = false,
)

/**
 * Owns the campus credential, the cached snapshot and syncing. Network work runs on one
 * background thread; screens observe [state]. Requests are limited to one sync at a time and,
 * unless forced, at most one every [STALE_MILLIS].
 */
object CampusRepository {
    private const val STALE_MILLIS = 12 * 60 * 60 * 1000L
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "campus-sync").apply { isDaemon = true } }
    private val mutableState = MutableStateFlow(CampusState())
    @Volatile private var loaded = false

    val state: StateFlow<CampusState> = mutableState.asStateFlow()

    fun load(context: Context): CampusState {
        if (!loaded) synchronized(this) {
            if (!loaded) {
                val app = context.applicationContext
                val snapshot = cacheFile(app).takeIf { it.isFile }?.let { SnapshotCodec.decode(it.readText()) }
                mutableState.value = CampusState(loggedIn = CredentialVault(app).hasTgc(), snapshot = snapshot)
                loaded = true
            }
        }
        return mutableState.value
    }

    /** Called by the login screen with the cookie read from the WebView. */
    fun onLoggedIn(context: Context, tgc: String) {
        val app = context.applicationContext
        load(app)
        CredentialVault(app).saveTgc(tgc)
        mutableState.update { it.copy(loggedIn = true, needLogin = false, error = null) }
        refresh(app, force = true)
    }

    fun logout(context: Context) {
        val app = context.applicationContext
        CredentialVault(app).clear()
        cacheFile(app).delete()
        CookieManager.getInstance().removeAllCookies(null)
        mutableState.value = CampusState()
    }

    /** Syncs in the background when logged in; skips when a fresh snapshot exists unless [force]. */
    fun refresh(context: Context, force: Boolean) {
        val app = context.applicationContext
        val current = load(app)
        if (!current.loggedIn || current.syncing) return
        val age = System.currentTimeMillis() - (current.snapshot?.syncedAt ?: 0)
        if (!force && age in 0 until STALE_MILLIS) return
        mutableState.update { it.copy(syncing = true, error = null) }
        worker.execute { sync(app) }
    }

    private fun sync(app: Context) {
        val tgc = CredentialVault(app).loadTgc()
        if (tgc == null) {
            mutableState.update { it.copy(loggedIn = false, syncing = false, needLogin = true) }
            return
        }
        try {
            val userAgent = runCatching { WebSettings.getDefaultUserAgent(app) }.getOrDefault(cn.edu.ustc.scheduler.campus.CampusHttp.DEFAULT_USER_AGENT)
            val snapshot = CampusSync(userAgent = userAgent).run(
                tgc, mutableState.value.snapshot, LocalDate.now(CAMPUS_ZONE), System.currentTimeMillis(),
            )
            writeCache(app, snapshot)
            mutableState.update { it.copy(snapshot = snapshot, syncing = false, error = null, needLogin = false) }
        } catch (e: NeedLoginException) {
            mutableState.update { it.copy(syncing = false, needLogin = true, error = e.message) }
        } catch (e: Exception) {
            mutableState.update { it.copy(syncing = false, error = e.message ?: e.javaClass.simpleName) }
        }
    }

    private fun writeCache(app: Context, snapshot: CampusSnapshot) {
        val file = cacheFile(app)
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, file.name + ".tmp")
        temp.writeText(SnapshotCodec.encode(snapshot))
        if (!temp.renameTo(file)) {
            file.delete()
            temp.renameTo(file)
        }
    }

    private fun cacheFile(app: Context) = File(app.filesDir, "campus/snapshot.json")

    /** "第6周" for the given day, or "" when the semester start is unknown. Used by the Java home page. */
    @JvmStatic
    fun weekLabel(context: Context): String {
        val week = load(context).snapshot?.semester?.weekOf(LocalDate.now(CAMPUS_ZONE)) ?: return ""
        return "第${week}周"
    }

    /** Dated tasks become deadline blocks ending at their due time; undated tasks are left out. */
    fun taskEvents(tasks: List<Task>): List<CampusEvent> = tasks.filter { it.dueAt > 0 }.map { task ->
        val due = LocalDateTime.ofInstant(Instant.ofEpochMilli(task.dueAt), CAMPUS_ZONE)
        CampusEvent(
            id = "task:" + task.id,
            kind = EventKind.DEADLINE,
            title = task.title,
            start = due,
            end = due,
            location = "",
            detail = listOf("截止", task.source.takeIf { it.isNotBlank() }).filterNotNull().joinToString(" · "),
            done = task.completed,
        )
    }
}

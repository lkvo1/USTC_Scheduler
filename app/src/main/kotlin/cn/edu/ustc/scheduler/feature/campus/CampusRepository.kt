package cn.edu.ustc.scheduler.feature.campus

import android.content.Context
import android.webkit.CookieManager
import androidx.core.content.edit
import android.webkit.WebSettings
import cn.edu.ustc.scheduler.Task
import cn.edu.ustc.scheduler.TaskStore
import cn.edu.ustc.scheduler.campus.BbAssignment
import cn.edu.ustc.scheduler.campus.BbDueSource
import cn.edu.ustc.scheduler.campus.CAMPUS_ZONE
import cn.edu.ustc.scheduler.campus.CampusEvent
import cn.edu.ustc.scheduler.campus.CampusHttp
import cn.edu.ustc.scheduler.campus.CampusSnapshot
import cn.edu.ustc.scheduler.campus.CampusSnapshots
import cn.edu.ustc.scheduler.campus.CampusSync
import cn.edu.ustc.scheduler.campus.CasClient
import cn.edu.ustc.scheduler.campus.EventKind
import cn.edu.ustc.scheduler.campus.Exam
import cn.edu.ustc.scheduler.campus.NeedLoginException
import cn.edu.ustc.scheduler.campus.SnapshotCodec
import cn.edu.ustc.scheduler.campus.SourceStatus
import cn.edu.ustc.scheduler.campus.TamClient
import cn.edu.ustc.scheduler.campus.TamWorkItem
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
    val tamSyncing: Boolean = false,
    val tamError: String? = null,
    val tamProgress: String? = null,
)

/**
 * Owns the campus credential, the cached snapshot and syncing. TAM has its own network worker,
 * progress and cache age, so slow timetable/BB requests do not hold up teaching-assistant work.
 * Each worker merges only its own fields under [accountLock] before publishing a shared cache.
 */
object CampusRepository {
    private const val STALE_MILLIS = 12 * 60 * 60 * 1000L
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "campus-sync").apply { isDaemon = true } }
    private val tamWorker = Executors.newSingleThreadExecutor { Thread(it, "tam-sync").apply { isDaemon = true } }
    private val mutableState = MutableStateFlow(CampusState())
    @Volatile private var loaded = false
    private val accountLock = Any()
    private var accountGeneration = 0L
    private var tamGeneration = 0L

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
        synchronized(accountLock) {
            accountGeneration++
            tamGeneration++
            CredentialVault(app).saveTgc(tgc)
            // The WebView can log in as a different account; never reuse its predecessor's cache.
            cacheFile(app).delete()
            mutableState.value = CampusState(loggedIn = true)
        }
        refresh(app, force = true)
    }

    fun logout(context: Context) {
        val app = context.applicationContext
        synchronized(accountLock) {
            accountGeneration++
            tamGeneration++
            CredentialVault(app).clear()
            cacheFile(app).delete()
            CookieManager.getInstance().removeAllCookies(null)
            mutableState.value = CampusState()
        }
    }

    /** Both sources decide independently whether they need a refresh or already have one running. */
    fun refresh(context: Context, force: Boolean) {
        val app = context.applicationContext
        refreshTam(app, force)
        synchronized(accountLock) {
            val current = load(app)
            if (!current.loggedIn || current.syncing) return
            val age = System.currentTimeMillis() - (current.snapshot?.syncedAt ?: 0)
            if (!force && age in 0 until STALE_MILLIS) return
            mutableState.update { it.copy(syncing = true, error = null) }
            val generation = accountGeneration
            worker.execute { sync(app, generation) }
        }
    }

    /** The assistant page and its toggle never wait for another campus source. */
    fun refreshTam(context: Context, force: Boolean = true) {
        val app = context.applicationContext
        synchronized(accountLock) {
            val current = load(app)
            if (!current.loggedIn || !tamEnabled(app) || current.tamSyncing) return
            val age = System.currentTimeMillis() - (current.snapshot?.tamSyncedAt ?: 0)
            if (!force && age in 0 until STALE_MILLIS) return
            mutableState.update { it.copy(tamSyncing = true, tamError = null, tamProgress = "正在读取助教数据…") }
            val generation = accountGeneration
            val requestGeneration = tamGeneration
            tamWorker.execute { syncTam(app, generation, requestGeneration) }
        }
    }

    private fun sync(app: Context, generation: Long) {
        val tgc = synchronized(accountLock) {
            if (generation != accountGeneration) return
            CredentialVault(app).loadTgc()
        }
        if (tgc == null) {
            synchronized(accountLock) {
                if (generation == accountGeneration) mutableState.update { it.copy(loggedIn = false, syncing = false, needLogin = true) }
            }
            return
        }
        try {
            val userAgent = userAgent(app)
            val snapshot = CampusSync(userAgent = userAgent).run(
                tgc, mutableState.value.snapshot, LocalDate.now(CAMPUS_ZONE), System.currentTimeMillis(), bbEnabled(app), false,
            )
            synchronized(accountLock) {
                // Logout or a new login invalidates in-flight results before they can enter storage.
                if (generation != accountGeneration) return
                if (bbEnabled(app)) applyBb(app, snapshot)
                applyExams(app, snapshot)
                val merged = CampusSnapshots.mergeCampus(mutableState.value.snapshot, snapshot)
                writeCache(app, merged)
                // A parallel source may have discovered expired credentials; only login clears that flag.
                mutableState.update { it.copy(snapshot = merged, syncing = false, error = null) }
            }
        } catch (e: NeedLoginException) {
            synchronized(accountLock) {
                if (generation == accountGeneration) mutableState.update { it.copy(syncing = false, needLogin = true, error = e.message) }
            }
        } catch (e: Exception) {
            synchronized(accountLock) {
                if (generation == accountGeneration) mutableState.update { it.copy(syncing = false, error = e.message ?: e.javaClass.simpleName) }
            }
        }
    }

    private fun syncTam(app: Context, generation: Long, requestGeneration: Long) {
        val tgc = synchronized(accountLock) {
            if (!currentTamRequest(app, generation, requestGeneration)) return
            CredentialVault(app).loadTgc()
        }
        if (tgc == null) {
            finishTamFailure(app, generation, requestGeneration, "校园账号需要重新登录", needLogin = true, missingCredential = true)
            return
        }
        try {
            // Cookie jars are confined to their source's worker; only the encrypted CAS credential is shared.
            val http = CampusHttp(userAgent(app))
            val cas = CasClient(http, tgc)
            if (!cas.isValid()) throw NeedLoginException()
            val result = TamClient(http, cas, onProgress = { progress ->
                synchronized(accountLock) {
                    if (currentTamRequest(app, generation, requestGeneration)) {
                        mutableState.update { it.copy(tamProgress = progress) }
                    }
                }
            }).sync()
            val pending = result.workItems.count { !it.done }
            val status = SourceStatus(CampusSnapshot.SOURCE_TAM, true,
                "${result.courses.size} 门助教课程，$pending 项待办", pending)
            synchronized(accountLock) {
                if (!currentTamRequest(app, generation, requestGeneration)) return
                val merged = CampusSnapshots.mergeTam(mutableState.value.snapshot, result, status, System.currentTimeMillis())
                // applyTam compares withdrawals against the previous snapshot, before we publish the new one.
                applyTam(app, merged)
                writeCache(app, merged)
                mutableState.update { it.copy(snapshot = merged, tamSyncing = false, tamError = null, tamProgress = null) }
            }
        } catch (_: NeedLoginException) {
            finishTamFailure(app, generation, requestGeneration, "校园账号需要重新登录", needLogin = true)
        } catch (_: Exception) {
            finishTamFailure(app, generation, requestGeneration,
                "助教同步未完成，请检查网络、校园登录状态和助教账号权限。")
        }
    }

    /** Called only under accountLock, including on the failure path after logout or disabling TAM. */
    private fun currentTamRequest(app: Context, generation: Long, requestGeneration: Long): Boolean =
        generation == accountGeneration && requestGeneration == tamGeneration && tamEnabled(app)

    private fun finishTamFailure(
        app: Context,
        generation: Long,
        requestGeneration: Long,
        message: String,
        needLogin: Boolean = false,
        missingCredential: Boolean = false,
    ) {
        synchronized(accountLock) {
            if (!currentTamRequest(app, generation, requestGeneration)) return
            val status = SourceStatus(CampusSnapshot.SOURCE_TAM, false, message)
            val merged = CampusSnapshots.mergeTam(mutableState.value.snapshot, null, status, 0)
            // A cache failure must still release the page's loading state and retain the in-memory snapshot.
            runCatching { writeCache(app, merged) }
            mutableState.update { it.copy(snapshot = merged, tamSyncing = false, tamError = message, tamProgress = null,
                needLogin = it.needLogin || needLogin, loggedIn = it.loggedIn && !missingCredential) }
        }
    }

    private fun userAgent(app: Context): String =
        runCatching { WebSettings.getDefaultUserAgent(app) }.getOrDefault(CampusHttp.DEFAULT_USER_AGENT)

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

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences("campus_prefs", Context.MODE_PRIVATE)

    fun bbEnabled(context: Context): Boolean = prefs(context).getBoolean("bb_enabled", true)

    fun setBbEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean("bb_enabled", enabled) }
    }

    fun tamEnabled(context: Context): Boolean = prefs(context).getBoolean("tam_enabled", false)

    fun setTamEnabled(context: Context, enabled: Boolean) {
        val app = context.applicationContext
        synchronized(accountLock) {
            load(app)
            if (tamEnabled(app) != enabled) {
                prefs(app).edit(commit = true) { putBoolean("tam_enabled", enabled) }
                // A request started before an off/on cycle cannot publish into the new sync session.
                tamGeneration++
                mutableState.update { it.copy(tamSyncing = false, tamError = null, tamProgress = null) }
            }
        }
        if (enabled) refreshTam(app)
    }

    private fun applyTam(app: Context, snapshot: CampusSnapshot) {
        val items = snapshot.tam?.workItems.orEmpty()
        if (items.isEmpty()) return
        val previous = mutableState.value.snapshot?.tam?.workItems.orEmpty().associateBy { it.id }
        val now = System.currentTimeMillis()
        TaskStore(app).use { store ->
            // A newly withdrawn report needs submitting again. Only reopen on the transition,
            // so completing it locally afterwards remains a deliberate user choice.
            items.filter { tamShouldReopen(it, previous[it.id]) }.forEach { item ->
                store.getExternal(tamKey(item.id))?.let { store.setCompleted(it.id, false) }
            }
            // Do not fill the task list with old completed reports; do complete ones imported earlier.
            val relevant = items.filter { !it.done || store.getExternal(tamKey(it.id)) != null }
            store.upsertExternal(relevant.map { tamTask(it, now) }, relevant.map { tamKey(it.id) }, true)
        }
    }

    fun tamKey(id: String): String = if (id.startsWith("tam:")) id else "tam:$id"

    internal fun tamShouldReopen(item: TamWorkItem, previous: TamWorkItem?): Boolean =
        item.resubmissionRequired && previous?.resubmissionRequired == false

    fun tamTask(item: TamWorkItem, now: Long): Task = Task().apply {
        title = item.title
        source = if (item.course.isBlank()) "助教管理" else "助教管理 · ${item.course}"
        originalText = listOf(item.title, item.course, item.detail).filter { it.isNotBlank() }.joinToString("\n")
        notes = listOf(
            "来自中科大助教管理系统",
            item.detail,
            if (item.due == null) "系统未提供明确截止时间，可在待办中设置提醒时间；后续同步会保留你设置的时间。" else "截止时间由系统通知正文提取，请核对原文。",
        ).filter { it.isNotBlank() }.joinToString("\n")
        dueAt = item.due?.atZone(CAMPUS_ZONE)?.toInstant()?.toEpochMilli() ?: 0L
        createdAt = now
        completed = item.done
        if (item.done) completedAt = now
    }

    /**
     * BB assignments become ordinary tasks keyed `bb:<gradebook column id>`, so they get reminders,
     * the system calendar and the home page like any other task. An assignment without any
     * deadline arrives as 待确认 (dueAt 0); a time the user sets on it survives later syncs. BB wins
     * over a local deletion: the task comes back while BB lists it (completing it is how to dismiss).
     * After a complete sync, BB tasks that BB no longer shows are removed (see [BbCleanup]); they
     * are not remembered as deleted, so one that reappears is imported again. See
     * TaskStore.upsertExternal and TaskStore.removeExternal.
     */
    private fun applyBb(app: Context, snapshot: CampusSnapshot) {
        val known = snapshot.bbKnown
        if (snapshot.bb.isEmpty() && known == null) return
        val now = System.currentTimeMillis()
        TaskStore(app).use { store ->
            if (snapshot.bb.isNotEmpty()) {
                // BB is the authority: a deleted task comes back while BB lists it; completing it stops reminders.
                store.upsertExternal(snapshot.bb.map { a -> bbTask(a, now) }, snapshot.bb.map { a -> BbCleanup.KEY_PREFIX + a.id }, true, false)
            }
            if (known != null) {
                store.removeExternal(BbCleanup.KEY_PREFIX) { key, completed, dueAt ->
                    BbCleanup.removable(key, completed, dueAt, known, snapshot.syncedAt)
                }
            }
        }
    }

    @JvmStatic
    fun bbTask(a: BbAssignment, now: Long): Task = Task().apply {
        title = a.title
        source = if (a.course.isBlank()) "BB" else "BB · " + a.course
        originalText = "BB 作业 · " + listOf(a.course, a.title).filter { it.isNotBlank() }.joinToString(" · ")
        notes = listOfNotNull(
            when (a.dueSource) {
                BbDueSource.BB -> "来自 BB，截止时间是老师在 BB 上设置的"
                BbDueSource.TEXT -> "BB 上没有设置截止时间，这个时间是从作业说明里识别的，请核对原文"
                BbDueSource.NONE -> "BB 上没有写截止时间，可以自己设置提醒时间，之后同步会保留"
            },
            when (a.submitted) {
                true -> "BB 显示已提交"
                false -> "BB 显示未提交"
                null -> null
            },
        ).joinToString("；")
        dueAt = a.due?.atZone(CAMPUS_ZONE)?.toInstant()?.toEpochMilli() ?: 0L
        createdAt = now
        if (a.submitted == true) {
            completed = true
            completedAt = now
        }
    }

    /**
     * Exams from a successful read of the exam page become tasks (see [ExamTasks]). Ones already
     * over are not added; one imported earlier is completed. A deleted exam task stays deleted.
     * Open exam tasks the page no longer lists (cancelled, or replaced under a new key) are removed.
     */
    private fun applyExams(app: Context, snapshot: CampusSnapshot) {
        if (snapshot.sources.none { it.id == CampusSnapshot.SOURCE_EXAM && it.ok }) return
        val exams = snapshot.events.filter(ExamTasks::isExamEvent)
        val now = System.currentTimeMillis()
        val nowLocal = LocalDateTime.ofInstant(Instant.ofEpochMilli(now), CAMPUS_ZONE)
        TaskStore(app).use { store ->
            val relevant = exams.filter { it.end.isAfter(nowLocal) || store.getExternal(it.id) != null }
            if (relevant.isNotEmpty()) store.upsertExternal(relevant.map { ExamTasks.task(it, now) }, relevant.map { it.id })
            val current = exams.map { it.id }.toSet()
            store.removeExternal(Exam.KEY_PREFIX) { key, completed, _ -> ExamTasks.removable(key, completed, current) }
        }
    }

    /**
     * Dated tasks become deadline blocks ending at their due time; undated tasks are left out, and
     * so are exam tasks whose exam is already among [campus].
     */
    fun taskEvents(tasks: List<Task>, campus: List<CampusEvent> = emptyList()): List<CampusEvent> = tasks.filter { it.dueAt > 0 }.mapNotNull { task ->
        val due = LocalDateTime.ofInstant(Instant.ofEpochMilli(task.dueAt), CAMPUS_ZONE)
        if (ExamTasks.covered(task, due, campus)) return@mapNotNull null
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

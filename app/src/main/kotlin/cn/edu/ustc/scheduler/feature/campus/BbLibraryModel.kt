package cn.edu.ustc.scheduler.feature.campus

import android.app.Application
import android.net.Uri
import org.json.JSONObject
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import cn.edu.ustc.scheduler.campus.*
import cn.edu.ustc.scheduler.ui.components.Feedback
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal enum class BbSection(val label: String) { NOTICES("公告"), HOMEWORK("作业"), MATERIALS("课程资源"), GRADES("成绩") }

internal sealed interface BbItem {
    data class Notice(val value: BbAnnouncement) : BbItem
    data class Homework(val value: BbHomeworkInfo) : BbItem
}

internal data class BbLibraryState(
    val courses: List<BbCourse> = emptyList(), val course: BbCourse? = null,
    val section: BbSection = BbSection.NOTICES, val loaded: Set<BbSection> = emptySet(),
    val grades: List<BbGrade> = emptyList(),
    val announcements: List<BbAnnouncement> = emptyList(), val assignments: List<BbAssignment> = emptyList(),
    val verified: Set<String> = emptySet(), val files: List<BbResource> = emptyList(), val selected: Set<String> = emptySet(),
    val item: BbItem? = null, val preview: BbResource? = null, val localFile: BbLocalFile? = null,
    val busy: String? = null, val message: String? = null, val problem: Boolean = false,
    val transfer: String? = null,
    val cachedMaterialNames: List<String> = emptyList(),
)

class BbLibraryModel(private val app: Application) : AndroidViewModel(app) {
    private val cache = CourseCache(app)
    private val mutable = MutableStateFlow(BbLibraryState())
    internal val state = mutable.asStateFlow()
    private val sessionLock = Mutex()
    private var session: Pair<Long, BbClient>? = null
    private val prepared = mutableMapOf<String, BbLocalFile>()
    private val savedFiles = mutableMapOf<String, BbSavedFile>()
    private var rosterComplete = false
    private var version = -1L
    private var work: Job? = null
    private var export: Job? = null
    private var pending: ExportRequest? = null
    private var canConnect: Boolean? = null
    private data class ExportRequest(val account: Long, val course: BbCourse, val files: List<BbResource> = emptyList(), val assignment: BbAssignment? = null)
    private val snapshot get() = CampusRepository.state.value.snapshot

    internal fun resume() {
        val campus = CampusRepository.load(app)
        val account = CampusRepository.accountVersion
        val connect = campus.loggedIn || campus.autoLogin
        if (version == account && canConnect == connect) return
        if (version != account) {
            export?.cancel()
            pending = null
            prepared.clear()
            savedFiles.clear()
            mutable.update { it.copy(transfer = null) }
        }
        version = account
        canConnect = connect
        rosterComplete = false
        reset(BbLibraryState(courses = cache.list().ifEmpty { snapshot?.bbCourses.orEmpty() }))
        if (connect) courses()
    }

    internal fun updateFromCache() {
        val courses=cache.list()
        val current=mutable.value
        val course=courses.find { it.id==current.course?.id }
        mutable.update { it.copy(courses=courses, course=course) }
        if (course!=null && canConnect!=true && current.item==null && current.preview==null)
            section(current.section,force=true)
    }

    private fun reset(value: BbLibraryState) {
        work?.cancel()
        mutable.value = value.copy(transfer = mutable.value.transfer)
    }

    private suspend fun <T> read(account: Long, check: () -> Unit, block: (BbClient) -> T): T =
        sessionLock.withLock {
            runInterruptible(Dispatchers.IO) {
                check()
                val client = session?.takeIf { it.first == account }?.second
                    ?: CampusRepository.openBb(app, account).also { session = account to it }
                try { block(client).also { check() } } catch (e: Exception) {
                    if (e !is CancellationException) session = null
                    throw e
                }
            }
        }

    internal fun courses() {
        reset(BbLibraryState(courses = mutable.value.courses.ifEmpty { snapshot?.bbCourses.orEmpty() }))
        run("正在读取课程") { account, check ->
            val result = read(account, check) { it.enrolledCourses(check) }
            cache.roster(result)
            rosterComplete = !result.incomplete
            mutable.update { it.copy(courses = result.courses, message = when {
                result.incomplete -> "部分课程未能读取，可刷新重试。"
                result.courses.isEmpty() -> "当前账号没有可浏览的课程。"
                else -> null
            }) }
        }
    }

    internal fun open(course: BbCourse) {
        val notices = snapshot?.events.orEmpty().mapNotNull { it.bbNotice }.filter { it.course.id == course.id }.map { it.notice }.sortedByDescending { it.posted }
        val workItems = snapshot?.bb.orEmpty().filter { it.courseKey == course.id }
        reset(BbLibraryState(courses = mutable.value.courses, course = course, announcements = notices, assignments = workItems))
        section(BbSection.NOTICES, force = true)
    }

    internal fun section(section: BbSection, force: Boolean = false) {
        val course = mutable.value.course ?: return
        val before = mutable.value
        reset(before.copy(section = section, item = null, preview = null, localFile = null, busy = null, message = null, problem = false))
        if (!force && section in before.loaded) {
            if (!course.canCollectSubmissions && section == BbSection.HOMEWORK && before.assignments.any { it.id !in before.verified })
                run("正在核对提交状态") { account, check -> verify(before.assignments, account, check) }
            return
        }
        cache.read(course,section)?.let { arr ->
            val rows=(0 until arr.length()).map(arr::getJSONObject)
            mutable.update { s -> when(section) {
                BbSection.NOTICES -> s.copy(announcements=rows.map { BbAnnouncement(it.optString("id"),it.optString("title"),it.optString("text"),null,it.optString("meta")) })
                BbSection.GRADES -> s.copy(grades=rows.map { BbGrade(it.optString("id"),it.optString("title"),it.optString("text"),status=it.optString("meta")) })
                BbSection.HOMEWORK -> s.copy(assignments=rows.map { BbAssignment(it.optString("id"),BbClient.GRADABLE_ITEM,it.optString("title"),course.name,
                    it.optString("due").takeIf(String::isNotBlank)?.let(java.time.LocalDateTime::parse),null,courseKey=course.id,courseCode=course.courseId,instructions=it.optString("text")) })
                BbSection.MATERIALS -> s.copy(cachedMaterialNames=rows.map { it.optString("title") })
            } }
            if (canConnect != true) return
        }
        run("正在读取" + section.label) { account, check ->
            when (section) {
                BbSection.NOTICES -> {
                    val notices = read(account, check) { it.library.announcements(course, check) }
                    cache.write(course,section,notices.map { JSONObject().put("id",it.id).put("title",it.title).put("text",it.text).put("meta",it.dateLabel ?: it.posted?.toString()) })
                    mutable.update { it.copy(announcements = notices, loaded = it.loaded + section) }
                }
                BbSection.HOMEWORK -> {
                    val list = read(account, check) { it.library.assignments(course, snapshot?.semester?.firstMonday, check) }
                    cache.write(course,section,list.items.map { JSONObject().put("id",it.id).put("title",it.title).put("text",it.instructions).put("due",it.due?.toString()) },list.incomplete)
                    val cached = (snapshot?.bb.orEmpty().filter { it.courseKey == course.id } + before.assignments).associateBy { it.id }
                    val items = list.items.map { it.copy(submitted = cached[it.id]?.submitted) }
                    mutable.update { it.copy(assignments = items, loaded = if (list.incomplete) it.loaded - section else it.loaded + section,
                        verified = emptySet(), busy = "正在核对提交状态",
                        message = if (list.incomplete) "部分作业未能读取。" else null) }
                    if (!course.canCollectSubmissions) verify(items, account, check)
                }
                BbSection.GRADES -> {
                    val grades = read(account, check) { it.library.grades(course, check) }
                    cache.write(course,section,grades.map { JSONObject().put("id",it.id).put("title",it.title).put("text",listOfNotNull(it.value,it.possible).joinToString(" / ")).put("meta",it.status) })
                    mutable.update { it.copy(grades = grades, loaded = it.loaded + section) }
                }
                BbSection.MATERIALS -> {
                    val result = read(account, check) { it.library.resources(course, check) }
                    cache.write(course,section,result.files.map { JSONObject().put("title",it.name).put("text",it.section) },result.incomplete)
                    mutable.update { it.copy(cachedMaterialNames=emptyList(), files = result.files, selected = it.selected.intersect(result.files.map(BbResource::path).toSet()),
                        loaded = if (result.incomplete) it.loaded - section else it.loaded + section,
                        message = if (result.incomplete) "部分课件或附件未能读取。" else null) }
                }
            }
        }
    }

    private suspend fun verify(items: List<BbAssignment>, account: Long, check: () -> Unit) {
        for (item in items) {
            if (item.id in mutable.value.verified) continue
            val status = read(account, check) { it.submitted(item) }
            mutable.update { state -> state.copy(verified = state.verified + item.id, assignments = state.assignments.map {
                if (it.id == item.id) it.copy(submitted = status) else it
            }) }
        }
    }

    internal fun notice(notice: BbAnnouncement) {
        val state = mutable.value
        reset(state.copy(item = BbItem.Notice(notice), busy = null, message = null, problem = false))
        if (BbSection.NOTICES !in state.loaded && canConnect == true) retry()
    }

    internal fun homework(item: BbAssignment) {
        val course = mutable.value.course ?: return
        reset(mutable.value.copy(item = BbItem.Homework(BbHomeworkInfo(item)), busy = null, message = null, problem = false))
        if (course.canCollectSubmissions) return
        run("正在读取作业和批阅记录") { account, check ->
            val result = read(account, check) { it.library.homework(course, item, check) }
            mutable.update { state -> state.copy(item = BbItem.Homework(result), verified = state.verified + item.id, assignments = state.assignments.map {
                if (it.id == item.id) result.assignment else it
            }, message = if (result.partial) "部分提交记录或附件未能确认，可刷新重试。" else null) }
        }
    }

    internal fun refreshAfterSubmission() {
        if (version != CampusRepository.accountVersion) { resume(); return }
        val item = (mutable.value.item as? BbItem.Homework)?.value?.assignment ?: return
        mutable.update { it.copy(loaded = it.loaded - BbSection.GRADES) }
        homework(item.copy(submitted = null))
    }

    internal fun preview(resource: BbResource) {
        reset(mutable.value.copy(preview = resource, localFile = null, busy = null, message = null, problem = false))
        prepared[resource.path]?.takeIf { it.file.isFile }?.let { file ->
            mutable.update { it.copy(localFile = file) }
            return
        }
        val saved = savedFiles[resource.path]
        run(if (saved == null) "正在下载附件" else "正在打开已保存的文件") { account, check ->
            val fromDisk = if (saved == null) null else try {
                runInterruptible(Dispatchers.IO) { BbFiles.prepare(app, saved, resource, check) }
            } catch (e: CancellationException) { throw e } catch (_: Exception) {
                check()
                savedFiles.remove(resource.path)
                null
            }
            val local = fromDisk ?: read(account, check) { BbFiles.prepare(app, it.library, resource, check) }
            check()
            prepared[resource.path] = local
            mutable.update { it.copy(localFile = local) }
        }
    }

    internal fun select(file: BbResource) = mutable.update {
        it.copy(selected = if (file.path in it.selected) it.selected - file.path else it.selected + file.path)
    }
    internal fun selectAll() = mutable.update {
        it.copy(selected = if (it.selected.size == it.files.size) emptySet() else it.files.map(BbResource::path).toSet())
    }

    internal fun queueDownload(files: List<BbResource>): Boolean {
        val course = mutable.value.course ?: return false
        if (files.isEmpty() || export?.isActive == true || pending != null) return false
        pending = ExportRequest(version, course, files.distinctBy { it.path })
        return true
    }

    internal fun queueSubmissions(item: BbAssignment): Boolean {
        val course = mutable.value.course ?: return false
        if (!course.canCollectSubmissions || item.courseKey != course.id || export?.isActive == true || pending != null) return false
        pending = ExportRequest(version, course, assignment = item)
        return true
    }

    internal fun download(tree: Uri?) {
        val request = pending
        pending = null
        if (tree == null) return
        if (request == null || request.account != CampusRepository.accountVersion) {
            mutable.update { it.copy(message = "请重新选择要保存的附件。") }
            return
        }
        export = viewModelScope.launch {
            val job = coroutineContext.job
            val check: () -> Unit = {
                job.ensureActive()
                if (request.account != CampusRepository.accountVersion) throw NeedLoginException()
            }
            var count = 0
            try {
                check()
                val folder = runInterruptible(Dispatchers.IO) { BbDownloads(app, tree) }
                if (request.assignment != null) {
                    mutable.update { it.copy(transfer = "正在读取学生提交") }
                    val n = read(request.account, check) { bb ->
                        folder.saveSubmissions(bb.library, request.course, request.assignment, check) { i, total ->
                            mutable.update { it.copy(transfer = "正在下载学生提交 $i / $total") }
                        }
                    }
                    Feedback.show("已将 $n 次提交保存为 ZIP。")
                    return@launch
                }
                for ((index, file) in request.files.withIndex()) {
                    mutable.update { it.copy(transfer = "正在保存 ${index + 1}/${request.files.size} · ${file.name}") }
                    val local = prepared[file.path]?.takeIf { it.file.isFile }
                    try {
                        val saved = if (local != null) runInterruptible(Dispatchers.IO) { folder.save(local, check) }
                            else read(request.account, check) { folder.save(it.library, file, check) }
                        check()
                        savedFiles[file.path] = saved
                        count++
                        mutable.update { if (it.course?.id == request.course.id) it.copy(selected = it.selected - file.path) else it }
                    } catch (e: CancellationException) { throw e } catch (_: Exception) { check() }
                }
                val failures = request.files.size - count
                if (failures == 0) Feedback.show("已保存 $count 个文件。")
                else mutable.update { it.copy(message = "已保存 $count 个，$failures 个文件保存失败。") }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (request.account == CampusRepository.accountVersion) mutable.update { it.copy(message = if (e is CampusException) e.message else "保存失败，请重新选择目录或检查校园登录。") }
            } finally {
                if (request.account == CampusRepository.accountVersion) mutable.update { it.copy(transfer = null) }
            }
        }
    }

    internal fun back(): Boolean {
        val state = mutable.value
        when {
            state.preview != null -> {
                reset(state.copy(preview = null, localFile = null, busy = null, message = null, problem = false))
                if (state.item == null && state.section !in state.loaded) section(state.section)
            }
            state.item != null -> section(state.section)
            state.course == null -> return false
            else -> { reset(BbLibraryState(courses = state.courses)); if (!rosterComplete) courses() }
        }
        return true
    }

    internal fun retry() {
        val state = mutable.value
        when {
            state.preview != null -> preview(state.preview)
            state.item is BbItem.Homework -> homework(state.item.value.assignment)
            state.item is BbItem.Notice -> {
                val course = state.course ?: return
                val id = state.item.value.id
                run("正在更新公告") { account, check ->
                    val notices = read(account, check) { it.library.announcements(course, check) }
                    val notice = notices.find { it.id == id } ?: throw CampusException("该公告已撤下。")
                    mutable.update { it.copy(announcements = notices, item = BbItem.Notice(notice), loaded = it.loaded + BbSection.NOTICES) }
                }
            }
            state.course != null -> section(state.section, force = true)
            else -> courses()
        }
    }

    private fun run(label: String, block: suspend (Long, () -> Unit) -> Unit) {
        work?.cancel()
        val account = version
        mutable.update { it.copy(busy = label, message = null, problem = false) }
        work = viewModelScope.launch {
            val job = coroutineContext.job
            val check: () -> Unit = {
                job.ensureActive()
                if (account != CampusRepository.accountVersion) throw NeedLoginException()
            }
            try {
                check()
                block(account, check)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                job.ensureActive()
                val message = when (e) {
                    is NeedLoginException -> "请在校园账号中重新登录后重试。"
                    is CampusException -> e.message ?: "BB 请求失败，请重试。"
                    else -> "读取失败，请检查网络或所选目录后重试。"
                }
                if (account != CampusRepository.accountVersion) mutable.value = BbLibraryState(message = message, problem = true)
                else mutable.update { it.copy(message = message, problem = true) }
            } finally {
                if (job.isActive && account == version) mutable.update { it.copy(busy = null) }
            }
        }
    }
}

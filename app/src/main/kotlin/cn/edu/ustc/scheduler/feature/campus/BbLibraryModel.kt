package cn.edu.ustc.scheduler.feature.campus

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import cn.edu.ustc.scheduler.campus.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal enum class BbSection(val label: String) { NOTICES("公告"), HOMEWORK("作业"), MATERIALS("课程资源") }

internal sealed interface BbItem {
    data class Notice(val value: BbAnnouncement) : BbItem
    data class Homework(val value: BbHomeworkInfo) : BbItem
}

internal data class BbLibraryState(
    val courses: List<BbCourse> = emptyList(), val course: BbCourse? = null,
    val section: BbSection = BbSection.NOTICES, val loaded: Set<BbSection> = emptySet(),
    val announcements: List<BbAnnouncement> = emptyList(), val assignments: List<BbAssignment> = emptyList(),
    val verified: Set<String> = emptySet(), val files: List<BbResource> = emptyList(), val selected: Set<String> = emptySet(),
    val item: BbItem? = null, val preview: BbResource? = null, val localFile: BbLocalFile? = null,
    val busy: String? = null, val message: String? = null, val problem: Boolean = false,
)

class BbLibraryModel(private val app: Application) : AndroidViewModel(app) {
    private val mutable = MutableStateFlow(BbLibraryState())
    internal val state = mutable.asStateFlow()
    private val sessionLock = Mutex()
    private var session: Pair<Long, BbClient>? = null
    private val prepared = mutableMapOf<String, BbLocalFile>()
    private var version = -1L
    private var target: BbTarget? = null
    private var directItem = false
    private var work: Job? = null
    internal val taskId get() = target?.localTask
    internal val meeting get() = target?.meetingId?.let { key -> snapshot?.events?.find { it.id == key } }
    private val snapshot get() = CampusRepository.state.value.snapshot

    internal fun resume(request: BbTarget) {
        CampusRepository.load(app)
        val account = CampusRepository.accountVersion
        if (version == account) return
        val first = version == -1L
        reset(BbLibraryState())
        prepared.clear()
        version = account
        target = request.takeIf { first && it.direct }
        directItem = false
        val notice = target?.noticeEvent?.let { key -> snapshot?.events?.find { it.id == key }?.bbNotice }
        if (notice != null) {
            directItem = true
            mutable.value = BbLibraryState(course = notice.course, item = BbItem.Notice(notice.notice))
            return
        }
        val key = target?.courseKey.orEmpty()
        val cached = target?.matches(snapshot?.bbCourses.orEmpty())?.singleOrNull()?.takeIf { request.matchesCode(it) && request.current(it) }
        when {
            key.isNotEmpty() -> open(BbCourse(key, request.courseCode, request.courseName))
            cached != null -> open(cached)
            else -> courses()
        }
    }

    private fun reset(value: BbLibraryState) {
        work?.cancel()
        mutable.value = value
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
        reset(BbLibraryState())
        run("正在读取课程") { account, check ->
            val result = read(account, check) { it.enrolledCourses(check) }
            val matches = target?.matches(result.courses).orEmpty()
            val choices = matches.ifEmpty { result.courses }
            mutable.value = BbLibraryState(courses = choices, message = when {
                choices.isEmpty() -> "当前账号没有可浏览的课程。"
                target != null && matches.size != 1 -> "请选择对应的 BB 教学班。"
                result.incomplete -> "部分课程未能读取，可刷新重试。"
                else -> null
            })
            val link = target
            val single = matches.singleOrNull()
            if (single != null && link != null && !result.incomplete && link.current(single) &&
                (link.courseCode.isBlank() || link.matchesCode(single))) open(single)
        }
    }

    internal fun open(course: BbCourse) {
        val notices = snapshot?.events.orEmpty().mapNotNull { it.bbNotice }.filter { it.course.id == course.id }.map { it.notice }.sortedByDescending { it.posted }
        val workItems = snapshot?.bb.orEmpty().filter { it.courseKey == course.id }
        reset(BbLibraryState(courses = mutable.value.courses, course = course, announcements = notices, assignments = workItems))
        val link = target
        val id = link?.assignmentId
        if (id != null) {
            directItem = true
            val item = snapshot?.bb?.find { it.id == id && (it.courseKey.isEmpty() || it.courseKey == course.id) }
                ?: BbAssignment(id, BbClient.GRADABLE_ITEM, link?.title.orEmpty(), course.name, null, null,
                    courseKey = course.id, courseCode = course.courseId)
            mutable.update { it.copy(section = BbSection.HOMEWORK) }
            homework(item)
        } else if (link?.noticeEvent != null) {
            val noticeId = link.noticeEvent.removePrefix("bb-notice:${course.id}:")
            directItem = true
            run("正在读取公告") { account, check ->
                val notices = read(account, check) { it.library.announcements(course, check) }
                val found = notices.firstOrNull { it.id == noticeId }
                mutable.update { it.copy(announcements = notices, loaded = it.loaded + BbSection.NOTICES,
                    item = found?.let { notice -> BbItem.Notice(notice) }, message = if (found == null) "这条公告已撤下，可查看本课其他公告。" else null) }
            }
        } else section(BbSection.NOTICES, force = true)
    }

    internal fun section(section: BbSection, force: Boolean = false) {
        val course = mutable.value.course ?: return
        val before = mutable.value
        reset(before.copy(section = section, item = null, preview = null, localFile = null, busy = null, message = null, problem = false))
        if (!force && section in before.loaded) {
            if (section == BbSection.HOMEWORK && before.assignments.any { it.id !in before.verified })
                run("正在核对提交状态") { account, check -> verify(before.assignments, account, check) }
            return
        }
        run("正在读取" + section.label) { account, check ->
            when (section) {
                BbSection.NOTICES -> {
                    val notices = read(account, check) { it.library.announcements(course, check) }
                    mutable.update { it.copy(announcements = notices, loaded = it.loaded + section) }
                }
                BbSection.HOMEWORK -> {
                    val list = read(account, check) { it.library.assignments(course, snapshot?.semester?.firstMonday, check) }
                    val cached = (snapshot?.bb.orEmpty().filter { it.courseKey == course.id } + before.assignments).associateBy { it.id }
                    val items = list.items.map { it.copy(submitted = cached[it.id]?.submitted) }
                    mutable.update { it.copy(assignments = items, loaded = it.loaded + section, verified = emptySet(), busy = "正在核对提交状态",
                        message = if (list.incomplete) "部分作业未能读取。" else null) }
                    verify(items, account, check)
                }
                BbSection.MATERIALS -> {
                    val result = read(account, check) { it.library.resources(course, check) }
                    mutable.update { it.copy(files = result.files, selected = it.selected.intersect(result.files.map(BbResource::path).toSet()),
                        loaded = it.loaded + section, message = if (result.incomplete) "部分课件或附件未能读取。" else null) }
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
        directItem = false
        reset(mutable.value.copy(item = BbItem.Notice(notice), busy = null, message = null, problem = false))
    }

    internal fun homework(item: BbAssignment) {
        val course = mutable.value.course ?: return
        reset(mutable.value.copy(item = BbItem.Homework(BbHomeworkInfo(item)), busy = null, message = null, problem = false))
        run("正在读取作业和批阅记录") { account, check ->
            val result = read(account, check) { it.library.homework(course, item, check) }
            mutable.update { state -> state.copy(item = BbItem.Homework(result), verified = state.verified + item.id, assignments = state.assignments.map {
                if (it.id == item.id) result.assignment else it
            }, message = if (result.partial) "部分提交记录或附件未能确认，可刷新重试。" else null) }
        }
    }

    internal fun preview(resource: BbResource) {
        reset(mutable.value.copy(preview = resource, localFile = null, busy = null, message = null, problem = false))
        prepared[resource.path]?.takeIf { it.file.isFile }?.let { file ->
            mutable.update { it.copy(localFile = file) }
            return
        }
        run("正在下载附件") { account, check ->
            val local = read(account, check) { BbFiles.prepare(app, it.library, resource, check) }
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

    internal fun download(tree: Uri) {
        val selected = mutable.value.files.filter { it.path in mutable.value.selected }
        if (selected.isEmpty()) return
        run("正在准备下载") { account, check ->
            val folder = runInterruptible(Dispatchers.IO) { BbDownloads(app, tree) }
            var saved = 0
            for ((index, file) in selected.withIndex()) {
                mutable.update { it.copy(busy = "正在下载 ${index + 1}/${selected.size} · ${file.name}") }
                try {
                    read(account, check) { folder.save(it.library, file, check) }
                    saved++
                    mutable.update { it.copy(selected = it.selected - file.path) }
                } catch (e: CancellationException) { throw e } catch (_: Exception) { check() }
            }
            mutable.update { it.copy(message = "已保存 $saved 个文件。" + if (saved < selected.size) "其余文件仍已勾选，可重试。" else "") }
        }
    }

    internal fun back(): Boolean {
        val state = mutable.value
        when {
            state.preview != null -> {
                reset(state.copy(preview = null, localFile = null, busy = null, message = null, problem = false))
                if (state.item == null && state.section !in state.loaded) section(state.section)
            }
            state.item != null && directItem -> {
                if (state.courses.size <= 1) return false
                directItem = false
                reset(BbLibraryState(courses = state.courses, message = "请选择对应的 BB 教学班。"))
            }
            state.item != null -> section(state.section)
            state.course == null || target != null && state.courses.size <= 1 -> return false
            else -> { reset(BbLibraryState(courses = state.courses)); if (state.courses.isEmpty()) courses() }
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

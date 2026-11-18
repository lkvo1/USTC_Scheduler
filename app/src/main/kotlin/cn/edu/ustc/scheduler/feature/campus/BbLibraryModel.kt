package cn.edu.ustc.scheduler.feature.campus

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import cn.edu.ustc.scheduler.campus.BbAnnouncement
import cn.edu.ustc.scheduler.campus.BbCourse
import cn.edu.ustc.scheduler.campus.BbResource
import cn.edu.ustc.scheduler.campus.CampusException
import cn.edu.ustc.scheduler.campus.NeedLoginException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible

data class BbLibraryState(
    val courses: List<BbCourse> = emptyList(),
    val course: BbCourse? = null,
    val announcements: List<BbAnnouncement> = emptyList(),
    val files: List<BbResource> = emptyList(),
    val selected: Set<String> = emptySet(),
    val noticesLoaded: Boolean = false,
    val filesLoaded: Boolean = false,
    val incomplete: Boolean = false,
    val busy: String? = null,
    val message: String? = null,
)

/** One screen-scoped session. Rotation keeps selection and active transfers. */
class BbLibraryModel(private val app: Application) : AndroidViewModel(app) {
    private val mutable = MutableStateFlow(BbLibraryState())
    val state = mutable.asStateFlow()
    private var version = -1L
    private var work: Job? = null

    fun resume() {
        CampusRepository.load(app)
        if (version == CampusRepository.accountVersion) return
        work?.cancel()
        version = CampusRepository.accountVersion
        mutable.value = BbLibraryState()
        courses()
    }

    fun courses() {
        if (mutable.value.busy != null) return
        mutable.value = BbLibraryState()
        run("正在读取课程") { account, check ->
            val result = runInterruptible(Dispatchers.IO) { CampusRepository.openBb(app, account).enrolledCourses(check) }
            check()
            mutable.update { it.copy(courses = result.courses, message = when {
                result.incomplete -> "部分课程未能读取，可刷新重试。"
                result.courses.isEmpty() -> "没有可读取的课程。"
                else -> null
            }) }
        }
    }

    fun open(course: BbCourse) {
        if (mutable.value.busy != null) return
        mutable.value = BbLibraryState(courses = mutable.value.courses, course = course)
        notices()
    }

    fun backToCourses() {
        work?.cancel()
        mutable.value = BbLibraryState(courses = mutable.value.courses)
    }

    fun notices() {
        val course = mutable.value.course ?: return
        run("正在读取课程公告") { account, check ->
            val result = runInterruptible(Dispatchers.IO) { CampusRepository.openBb(app, account).library.announcements(course, check) }
            check()
            mutable.update { it.copy(announcements = result, noticesLoaded = true) }
        }
    }

    fun materials() {
        val course = mutable.value.course ?: return
        run("正在查找作业附件和课件") { account, check ->
            val result = runInterruptible(Dispatchers.IO) { CampusRepository.openBb(app, account).library.resources(course, check) }
            check()
            mutable.update { it.copy(files = result.files, filesLoaded = true, incomplete = result.incomplete,
                selected = it.selected.intersect(result.files.map(BbResource::path).toSet())) }
        }
    }

    fun select(file: BbResource, selected: Boolean) = mutable.update {
        if (it.busy != null) it else it.copy(selected = if (selected) it.selected + file.path else it.selected - file.path)
    }

    fun selectAll() = mutable.update {
        if (it.busy != null) it else it.copy(selected = if (it.selected.size == it.files.size) emptySet() else it.files.map(BbResource::path).toSet())
    }

    fun download(tree: Uri) {
        val state = mutable.value
        val selected = state.files.filter { it.path in state.selected }
        if (selected.isEmpty()) return
        run("正在准备下载") { account, check ->
            val (library, folder) = runInterruptible(Dispatchers.IO) {
                CampusRepository.openBb(app, account).library to BbDownloads(app, tree)
            }
            var saved = 0
            val failures = ArrayList<String>()
            for ((index, file) in selected.withIndex()) {
                check()
                mutable.update { it.copy(busy = "正在下载 ${index + 1}/${selected.size} · ${file.name}") }
                try {
                    runInterruptible(Dispatchers.IO) { folder.save(library, file, check) }
                    saved++
                    check()
                    mutable.update { it.copy(selected = it.selected - file.path) }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    check()
                    failures += file.name
                }
            }
            check()
            mutable.update { it.copy(message = "已保存 $saved 个文件。" + if (failures.isEmpty()) "" else
                "有 ${failures.size} 个未保存，已保留勾选，可重试：" + failures.take(3).joinToString("、")) }
        }
    }

    private fun run(label: String, block: suspend (Long, () -> Unit) -> Unit) {
        if (mutable.value.busy != null) return
        val account = version
        mutable.update { it.copy(busy = label, message = null) }
        work = viewModelScope.launch {
            val job = coroutineContext[Job]!!
            val check: () -> Unit = {
                job.ensureActive()
                if (account != CampusRepository.accountVersion) throw NeedLoginException()
            }
            try {
                check()
                block(account, check)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                job.ensureActive()
                val message = when (e) {
                    is NeedLoginException -> "校园登录状态已变更，请返回校园账号重新登录。"
                    is CampusException -> e.message ?: "BB 请求失败，请重试。"
                    else -> "操作未完成，请检查网络或所选目录后重试。"
                }
                if (account != CampusRepository.accountVersion) mutable.value = BbLibraryState(message = message)
                else mutable.update { it.copy(message = message) }
            } finally {
                if (job.isActive) mutable.update { it.copy(busy = null) }
            }
        }
    }
}

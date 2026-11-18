package cn.edu.ustc.scheduler.feature.campus

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import cn.edu.ustc.scheduler.feature.shell.enableShellEdgeToEdge
import cn.edu.ustc.scheduler.ui.components.ActionRow
import cn.edu.ustc.scheduler.ui.components.GroupedSection
import cn.edu.ustc.scheduler.ui.components.NavigationRow
import cn.edu.ustc.scheduler.ui.components.SubpageScaffold
import cn.edu.ustc.scheduler.ui.components.ToggleRow
import cn.edu.ustc.scheduler.ui.theme.UstcTheme
import java.time.format.DateTimeFormatter

class BbLibraryActivity : ComponentActivity() {
    private val model by lazy { ViewModelProvider(this)[BbLibraryModel::class.java] }
    private val directory = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) model.download(uri)
    }

    override fun onResume() {
        super.onResume()
        model.resume()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableShellEdgeToEdge()
        setContent {
            UstcTheme {
                val state by model.state.collectAsState()
                val course = state.course
                val idle = state.busy == null
                var expanded by rememberSaveable(course?.id) { mutableStateOf<String?>(null) }
                BackHandler(enabled = course != null) { model.backToCourses() }
                SubpageScaffold(title = course?.name ?: "BB 公告与课程资料", onBack = {
                    if (course == null) finish() else model.backToCourses()
                }) {
                    item {
                        (state.busy ?: state.message)?.let { Text(it, Modifier.padding(16.dp), style = UstcTheme.typography.bodyMedium) }
                    }
                    if (course == null) {
                        item { ActionRow("刷新课程", onClick = model::courses, enabled = idle) }
                        items(state.courses.size, key = { state.courses[it].id }) { index ->
                            val item = state.courses[index]
                            NavigationRow(item.name.ifBlank { item.courseId }, { model.open(item) }, subtitle = item.courseId)
                        }
                    } else {
                        item {
                            GroupedSection(header = "课程公告", rows = listOf(
                                { ActionRow("刷新公告", onClick = model::notices, enabled = idle) },
                            ), footer = if (state.noticesLoaded && state.announcements.isEmpty()) "这门课还没有公告。" else null)
                        }
                        items(state.announcements.size, key = { "notice-" + state.announcements[it].id }) { index ->
                            val notice = state.announcements[index]
                            NavigationRow(notice.title, { expanded = if (expanded == notice.id) null else notice.id },
                                subtitle = notice.posted?.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")) ?: notice.dateLabel)
                            if (expanded == notice.id) Text(notice.text.ifBlank { "公告没有正文。" }, Modifier.padding(16.dp), style = UstcTheme.typography.bodyMedium)
                        }
                        item {
                            GroupedSection(header = "作业与课件", footer = when {
                                state.incomplete -> "部分课程内容未能读取，可刷新重试。"
                                state.filesLoaded && state.files.isEmpty() -> "这门课没有可下载的文件。"
                                else -> null
                            }, rows = buildList {
                                add { ActionRow(if (state.filesLoaded) "刷新资料" else "查找课程资料", model::materials, enabled = idle) }
                                if (state.files.isNotEmpty()) {
                                    add { ActionRow(if (state.selected.size == state.files.size) "取消全选" else "全选", model::selectAll, enabled = idle) }
                                    add { ActionRow("下载所选文件（${state.selected.size}）", { directory.launch(null) }, enabled = idle && state.selected.isNotEmpty()) }
                                }
                            })
                        }
                        items(state.files.size, key = { "file-" + state.files[it].path }) { index ->
                            val file = state.files[index]
                            ToggleRow(file.name, file.path in state.selected, { model.select(file, it) }, subtitle = file.section, enabled = idle)
                        }
                    }
                }
            }
        }
    }
}

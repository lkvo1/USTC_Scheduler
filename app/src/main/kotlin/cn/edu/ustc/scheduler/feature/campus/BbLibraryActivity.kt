package cn.edu.ustc.scheduler.feature.campus

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import cn.edu.ustc.scheduler.MainActivity
import cn.edu.ustc.scheduler.campus.*
import cn.edu.ustc.scheduler.feature.shell.enableShellEdgeToEdge
import cn.edu.ustc.scheduler.ui.components.NavigationRow
import cn.edu.ustc.scheduler.ui.components.ShellTopBar
import cn.edu.ustc.scheduler.ui.theme.UstcTheme
import java.time.format.DateTimeFormatter

class BbLibraryActivity : ComponentActivity() {
    private val model by lazy { ViewModelProvider(this)[BbLibraryModel::class.java] }
    private val directory = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { if (it != null) model.download(it) }

    override fun onResume() {
        super.onResume()
        model.resume(BbTarget.read(intent))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableShellEdgeToEdge()
        model.resume(BbTarget.read(intent))
        setContent {
            UstcTheme {
                val account by CampusRepository.state.collectAsState()
                LaunchedEffect(account.loggedIn, CampusRepository.accountVersion) { model.resume(BbTarget.read(intent)) }
                val state by model.state.collectAsState()
                val course = state.course
                val item = state.item
                val preview = state.preview
                val colors = UstcTheme.colors
                val holder = rememberSaveableStateHolder()
                val goBack: () -> Unit = { if (!model.back()) finish() }
                BackHandler(onBack = goBack)
                Column(Modifier.fillMaxSize().background(colors.background).navigationBarsPadding()) {
                    ShellTopBar(preview?.name ?: course?.name?.ifBlank { course.courseId } ?: "BB 课程", goBack, actions = {
                        if (preview == null) TextButton(onClick = model::retry, enabled = state.busy == null) {
                            Text("刷新", color = colors.onShell)
                        }
                    })
                    if (item == null && preview == null) model.meeting?.let { event ->
                        val date = event.start.format(DateTimeFormatter.ofPattern("M月d日 HH:mm")) + "–" + event.end.format(DateTimeFormatter.ofPattern("HH:mm"))
                        Caption(listOf(date, event.location, event.detail).filter(String::isNotBlank).joinToString(" · "))
                        HorizontalDivider(color = colors.hairline)
                    }
                    if (state.busy != null) {
                        LinearProgressIndicator(Modifier.fillMaxWidth(), color = colors.primary, trackColor = colors.tonal)
                        Caption(state.busy.orEmpty())
                    }
                    state.message?.let { message -> Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { Caption(message) }
                        if (state.problem && (!account.loggedIn || account.needLogin)) TextButton(onClick = {
                            startActivity(Intent(this@BbLibraryActivity, CampusAccountActivity::class.java))
                        }) { Text("校园账号") }
                        if (state.problem) TextButton(onClick = model::retry) { Text("重试") }
                    } }
                    when {
                        preview != null -> state.localFile?.let { file ->
                            BbFilePreview(file, onShare = { external(file, true) }, onOpen = { external(file, false) })
                        }
                        item != null -> holder.SaveableStateProvider("item/" + course?.id + "/" + state.section.name + "/" + (if (item is BbItem.Notice) item.value.id else (item as BbItem.Homework).value.assignment.id)) {
                            ItemDetail(item, state.busy != null, onFile = model::preview,
                                onShare = { title, body -> BbFiles.sendText(this@BbLibraryActivity, title, body) },
                                localTask = model.taskId?.let { id -> { startActivity(Intent(this@BbLibraryActivity, MainActivity::class.java).putExtra("task_id", id)) } })
                        }
                        course != null -> holder.SaveableStateProvider("course/" + course.id) {
                            CourseFinder(state, model, onDownload = { directory.launch(null) })
                        }
                        else -> holder.SaveableStateProvider("courses") {
                            LazyColumn {
                                items(state.courses, key = { it.id }) { candidate ->
                                    NavigationRow(candidate.name.ifBlank { candidate.courseId }, { model.open(candidate) }, subtitle = candidate.courseId)
                                    HorizontalDivider(color = colors.hairline)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun external(file: BbLocalFile, share: Boolean) {
        try { BbFiles.open(this, file, share) }
        catch (_: Exception) { Toast.makeText(this, "无法打开附件，请重新下载或选择其他应用。", Toast.LENGTH_LONG).show() }
    }
}

@Composable
private fun Caption(text: String) {
    Text(text, Modifier.padding(horizontal = 16.dp, vertical = 7.dp), style = UstcTheme.typography.bodySmall, color = UstcTheme.colors.onSurfaceVariant)
}

private val minute = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
private fun BbAnnouncement.dateText() = if (dateOnly) posted?.toLocalDate()?.toString() ?: dateLabel
    else posted?.format(minute) ?: dateLabel
private fun submission(done: Boolean?) = when (done) { true -> "已提交"; false -> "未提交"; null -> "状态待确认" }
private fun BbSection.glyph() = when (this) {
    BbSection.NOTICES -> BbGlyph.NOTICE
    BbSection.HOMEWORK -> BbGlyph.HOMEWORK
    BbSection.MATERIALS -> BbGlyph.FOLDER
}

@Composable
private fun CourseFinder(state: BbLibraryState, model: BbLibraryModel, onDownload: () -> Unit) {
    val colors = UstcTheme.colors
    val holder = rememberSaveableStateHolder()
    var filter by rememberSaveable { mutableIntStateOf(0) }
    var selecting by rememberSaveable { mutableStateOf(false) }
    val options = listOf("全部", "未提交", "已提交", "待确认")
    val filtered = state.assignments.filter { item -> when (filter) {
        1 -> item.submitted == false; 2 -> item.submitted == true; 3 -> item.submitted == null; else -> true
    } }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 600.dp
        Row(Modifier.fillMaxSize()) {
            Column(Modifier.width(if (wide) 160.dp else 78.dp).fillMaxHeight().background(colors.surface).verticalScroll(rememberScrollState()).padding(top = 8.dp)) {
                BbSection.entries.forEach { section ->
                    val active = state.section == section
                    val control = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp).clip(RoundedCornerShape(8.dp))
                        .background(if (active) colors.tonal else colors.surface).selectable(active, role = Role.Tab) { model.section(section) }
                        .heightIn(min = 56.dp).padding(4.dp)
                    val label: @Composable () -> Unit = { Text(section.label, style = UstcTheme.typography.labelMedium,
                        color = if (active) colors.onTonal else colors.onSurfaceVariant, textAlign = TextAlign.Center) }
                    if (wide) Row(control, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        FileGlyph(section.glyph(), 30.dp); label()
                    } else Column(control, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        FileGlyph(section.glyph(), 27.dp); label()
                    }
                }
            }
            VerticalDivider(color = colors.hairline)
            Column(Modifier.weight(1f).fillMaxHeight()) {
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(state.section.label, Modifier.weight(1f).semantics { heading() }, style = UstcTheme.typography.titleMedium, color = colors.onSurface)
                    if (state.section == BbSection.MATERIALS && state.files.isNotEmpty()) TextButton(onClick = { selecting = !selecting }) {
                        Text(if (selecting) "完成" else "选择")
                    }
                }
                if (state.section == BbSection.HOMEWORK) {
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        options.forEachIndexed { index, label -> FilterChip(selected = filter == index, onClick = { filter = index }, label = { Text(label) }) }
                    }
                } else if (state.section == BbSection.MATERIALS && selecting) {
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        TextButton(onClick = model::selectAll) { Text(if (state.selected.size == state.files.size) "取消全选" else "全选") }
                        TextButton(onClick = onDownload, enabled = state.selected.isNotEmpty() && state.busy == null) { Text("保存所选（${state.selected.size}）") }
                    }
                }
                HorizontalDivider(color = colors.hairline)
                holder.SaveableStateProvider(state.section.name + if (state.section == BbSection.HOMEWORK) "/$filter" else "") {
                    val empty = when (state.section) {
                        BbSection.NOTICES -> state.announcements.isEmpty()
                        BbSection.HOMEWORK -> filtered.isEmpty()
                        BbSection.MATERIALS -> state.files.isEmpty()
                    }
                    if (empty && state.busy == null && !state.problem && state.section in state.loaded) {
                        Caption(when (state.section) {
                            BbSection.NOTICES -> "这门课还没有公告。"
                            BbSection.HOMEWORK -> if (filter == 0) "这门课还没有可见作业。" else "没有符合此状态的作业。"
                            BbSection.MATERIALS -> "这门课还没有可下载的文件。"
                        })
                    }
                    LazyVerticalGrid(GridCells.Adaptive(if (wide) 128.dp else 98.dp), contentPadding = PaddingValues(6.dp)) {
                        when (state.section) {
                            BbSection.NOTICES -> gridItems(state.announcements, key = { it.id }) { n ->
                                FinderTile(n.title, n.dateText(), BbGlyph.NOTICE) { model.notice(n) }
                            }
                            BbSection.HOMEWORK -> gridItems(filtered, key = { it.id }) { a ->
                                FinderTile(a.title, submission(a.submitted), if (a.submitted == true) BbGlyph.SUBMITTED else BbGlyph.HOMEWORK) { model.homework(a) }
                            }
                            BbSection.MATERIALS -> gridItems(state.files, key = { it.path }) { file ->
                                FinderTile(file.name, file.section, BbGlyph.file(file), if (selecting) file.path in state.selected else null) {
                                    if (selecting) model.select(file) else model.preview(file)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FinderTile(title: String, subtitle: String?, glyph: BbGlyph, selected: Boolean? = null, onClick: () -> Unit) {
    val colors = UstcTheme.colors
    Column(Modifier.fillMaxWidth().padding(2.dp).clip(RoundedCornerShape(8.dp))
        .background(if (selected == true) colors.tonal else colors.background)
        .clickable(role = if (selected == null) Role.Button else Role.Checkbox, onClick = onClick)
        .semantics { if (selected != null) stateDescription = if (selected) "已选中" else "未选中" }
        .heightIn(min = 104.dp).padding(horizontal = 5.dp, vertical = 9.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Box(contentAlignment = Alignment.TopEnd) {
            FileGlyph(glyph)
            if (selected != null) Checkbox(selected, null, modifier = Modifier.size(16.dp))
        }
        Spacer(Modifier.height(6.dp))
        Text(title, style = UstcTheme.typography.bodyMedium, color = colors.onSurface, textAlign = TextAlign.Center,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (!subtitle.isNullOrBlank()) Text(subtitle, style = UstcTheme.typography.bodySmall, color = colors.onSurfaceVariant,
            textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ItemDetail(item: BbItem, loading: Boolean, onFile: (BbResource) -> Unit, onShare: (String, String) -> Unit, localTask: (() -> Unit)?) {
    val notice = (item as? BbItem.Notice)?.value
    val work = (item as? BbItem.Homework)?.value
    val a = work?.assignment
    val title = notice?.title ?: a?.title.orEmpty()
    val body = notice?.text ?: a?.instructions.orEmpty()
    val files = notice?.attachments ?: work?.attachments.orEmpty()
    val colors = UstcTheme.colors
    LazyColumn(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)) {
        item {
            FileGlyph(if (notice != null) BbGlyph.NOTICE else BbGlyph.HOMEWORK, 34.dp)
            Spacer(Modifier.height(8.dp))
            SelectionContainer { Text(title, Modifier.semantics { heading() }, color = colors.onSurface, style = UstcTheme.typography.titleLarge) }
            val meta = if (notice != null) listOfNotNull("课程公告", notice.dateText()).joinToString(" · ")
                else listOfNotNull(submission(a?.submitted), a?.due?.let { "截止 " + it.format(minute) }).joinToString(" · ")
            Text(meta, Modifier.padding(vertical = 8.dp), style = UstcTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                TextButton(onClick = { onShare(title, body) }) { Text("转发正文") }
                if (localTask != null) TextButton(onClick = localTask) { Text("管理本地日程") }
            }
            HorizontalDivider(color = colors.hairline)
            SelectionContainer { Text(body.ifBlank { if (loading) "正在读取正文…" else "BB 未提供正文。" },
                Modifier.padding(vertical = 16.dp), style = UstcTheme.typography.bodyLarge, color = colors.onSurface) }
            if (a?.submitted == true && work != null) {
                HorizontalDivider(color = colors.hairline)
                Text("批阅结果", Modifier.padding(top = 12.dp).semantics { heading() }, style = UstcTheme.typography.titleMedium, color = colors.onSurface)
                SelectionContainer { Text(work.grade?.let { "成绩  $it" } ?: if (loading) "正在读取成绩…" else if (work.partial) "暂未确认成绩" else "暂无可见成绩",
                    Modifier.padding(vertical = 6.dp), color = colors.onSurface) }
                Text("教师 / 助教反馈", style = UstcTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                SelectionContainer { Text(work.feedback ?: if (loading) "正在读取反馈…" else if (work.partial) "暂未确认评语" else "暂无可见评语",
                    Modifier.padding(vertical = 6.dp), color = colors.onSurface) }
            }
        }
        val groups = listOf((if (notice == null) "作业附件" else "公告附件") to files,
            "我的提交附件" to work?.submittedFiles.orEmpty(), "批阅附件" to work?.feedbackFiles.orEmpty())
        for ((label, resources) in groups) {
            if (resources.isEmpty()) continue
            item(key = label) {
                HorizontalDivider(color = colors.hairline)
                Text("$label（${resources.size}）", Modifier.padding(vertical = 12.dp).semantics { heading() },
                    style = UstcTheme.typography.titleMedium, color = colors.onSurface)
            }
            items(resources, key = { label + it.path }) { file ->
                Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { onFile(file) }.heightIn(min = 56.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    FileGlyph(BbGlyph.file(file), 32.dp)
                    Text(file.name, color = colors.onSurface, style = UstcTheme.typography.bodyMedium)
                }
                HorizontalDivider(color = colors.hairline)
            }
        }
    }
}

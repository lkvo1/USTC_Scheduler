package cn.edu.ustc.scheduler.feature.campus

import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.FrameLayout
import androidx.core.content.edit
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import cn.edu.ustc.scheduler.R
import cn.edu.ustc.scheduler.campus.*
import cn.edu.ustc.scheduler.ui.components.Feedback
import cn.edu.ustc.scheduler.ui.components.ShellTopBar
import cn.edu.ustc.scheduler.ui.components.UstcIcons
import cn.edu.ustc.scheduler.ui.theme.UstcTheme
import java.time.format.DateTimeFormatter

/** The same course view stays attached while the user switches tabs or opens the system chooser. */
class CourseTab(private val activity: ComponentActivity) {
    private val model by lazy { ViewModelProvider(activity)[BbLibraryModel::class.java] }
    private val directory = activity.registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { model.download(it) }
    private val submissionForm = activity.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { model.refreshAfterSubmission() }
    private var active by mutableStateOf(false)
    private var page: ComposeView? = null

    fun show(container: FrameLayout, visible: Boolean) {
        active = visible
        if (visible) {
            model.resume()
            if (page == null) {
                page = ComposeView(activity).apply {
                    id = R.id.courses_tab_content
                    setContent { UstcTheme { Browser() } }
                    container.addView(this, FrameLayout.LayoutParams(-1, -1))
                }
            }
        }
        page?.visibility = if (visible) View.VISIBLE else View.GONE
    }

    private fun download(files: List<BbResource>) {
        if (!model.queueDownload(files)) return
        chooseDirectory()
    }

    private fun chooseDirectory() {
        try {
            directory.launch(null)
        } catch (_: android.content.ActivityNotFoundException) {
            model.download(null)
            Feedback.show("系统无法打开目录选择器。")
        }
    }

    @Composable
    private fun Browser() {
        val account by CampusRepository.state.collectAsState()
        val version = CampusRepository.accountVersion
        LaunchedEffect(active, version, account.loggedIn, account.autoLogin) { if (active) model.resume() }
        val cacheVersion by cn.edu.ustc.scheduler.feature.sync.DriveSync.courseChanges.collectAsState()
        LaunchedEffect(active, cacheVersion) { if (active && cacheVersion>0) model.updateFromCache() }
        val state by model.state.collectAsState()
        val colors = UstcTheme.colors
        val settings = remember { activity.getSharedPreferences("course_browser", Context.MODE_PRIVATE) }
        var sidebar by remember { mutableStateOf(settings.getBoolean("sidebar", true)) }
        val course = state.course
        val item = state.item
        val preview = state.preview
        BackHandler(enabled = active && course != null) { model.back() }

        key(version) {
            val holder = rememberSaveableStateHolder()
            Column(Modifier.fillMaxSize().background(colors.background)) {
                ShellTopBar(preview?.name ?: course?.let { listOfNotNull(it.name.ifBlank { it.courseId }, it.staffLabel).joinToString(" · ") } ?: "课程",
                    onBack = if (course == null) null else ({ model.back(); Unit }), underStatusBar = false, actions = {
                        if (course != null && item == null && preview == null) {
                            IconToggleButton(checked = sidebar, onCheckedChange = { enabled ->
                                sidebar = enabled
                                settings.edit { putBoolean("sidebar", enabled) }
                            }) {
                                Icon(painterResource(R.drawable.ic_course_sidebar), if (sidebar) "收起分类边栏" else "展开分类边栏", tint = colors.onShell)
                            }
                        }
                        if (preview == null && (account.loggedIn || account.autoLogin)) TextButton(onClick = model::retry, enabled = state.busy == null) {
                            Text("刷新", color = colors.onShell)
                        }
                    })
                val progress = state.transfer ?: state.busy
                if (progress != null) {
                    LinearProgressIndicator(Modifier.fillMaxWidth(), color = colors.primary, trackColor = colors.tonal)
                    Caption(progress)
                }
                state.message?.let { message ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { Caption(message) }
                        if (state.problem && (account.loggedIn || account.autoLogin)) TextButton(onClick = model::retry) { Text("重试") }
                    }
                }
                if (!account.loggedIn && !account.autoLogin || account.needLogin) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("登录校园账号以读取 BB 课程", Modifier.weight(1f), color = colors.onSurfaceVariant)
                        TextButton(onClick = { activity.startActivity(Intent(activity, CampusAccountActivity::class.java)) }) { Text("校园账号") }
                    }
                }
                when {
                    preview != null -> state.localFile?.let { file ->
                        BbFilePreview(file, onShare = { external(file, true) }, onOpen = { external(file, false) },
                            onDownload = { download(listOf(preview)) }, saving = state.transfer != null)
                    }
                    item != null -> holder.SaveableStateProvider("item/" + course?.id + "/" + state.section.name + "/" +
                        (if (item is BbItem.Notice) item.value.id else (item as BbItem.Homework).value.assignment.id)) {
                        ItemDetail(item, state.busy != null, onFile = model::preview, onSave = { download(listOf(it)) },
                            saving = state.transfer != null, onShare = { title, body -> BbFiles.sendText(activity, title, body) },
                            onCollect = if (course?.canCollectSubmissions == true) ({ a -> if (model.queueSubmissions(a)) chooseDirectory() }) else null,
                            onSubmit = { a -> submissionForm.launch(Intent(activity, BbSubmissionActivity::class.java)
                                .putExtra("course", course?.id).putExtra("content", a.contentId).putExtra("title", a.title)
                                .putExtra("sourceType", a.sourceType).putExtra("grade", a.id)
                                .putExtra("account", version)) })
                    }
                    course != null -> holder.SaveableStateProvider("course/" + course.id) {
                        CourseFinder(state, model, sidebar) { download(state.files.filter { it.path in state.selected }) }
                    }
                    else -> holder.SaveableStateProvider("courses") { CourseIndex(state.courses, model::open) }
                }
            }
        }
    }

    private fun external(file: BbLocalFile, share: Boolean) {
        try { BbFiles.open(activity, file, share) }
        catch (_: Exception) { Feedback.show("无法打开附件，请重新下载或选择其他应用。") }
    }
}

@Composable
private fun CourseIndex(courses: List<BbCourse>, open: (BbCourse) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val colors = UstcTheme.colors
    val today = java.time.LocalDate.now(CAMPUS_ZONE)
    val matches = remember(courses, query, today) {
        courses.filter { listOf(it.name, it.courseId, it.term?.name.orEmpty(), it.staffLabel.orEmpty()).any { name -> name.contains(query.trim(), true) } }
            .sortedWith(courseListOrder)
            .groupBy { it.period(today) }
    }
    var showHistory by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxHeight().fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (courses.isNotEmpty()) OutlinedTextField(query, { query = it }, singleLine = true, label = { Text("搜索课程、课堂号或学期") },
            modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp))
        if (matches.isEmpty() && query.isNotBlank()) Caption("没有匹配的课程。")
        LazyColumn(Modifier.widthIn(max = 720.dp).fillMaxWidth()) {
            for (period in CoursePeriod.entries) {
                val entries = matches[period].orEmpty()
                if (entries.isEmpty()) continue
                val expandable = period == CoursePeriod.HISTORY && query.isBlank()
                item(key = "group/" + period.name) {
                    Row(Modifier.fillMaxWidth().then(if (expandable) Modifier.clickable(role = Role.Button) { showHistory = !showHistory } else Modifier)
                        .heightIn(min = 52.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(period.label + "（" + entries.size + "）", Modifier.weight(1f).semantics { heading() },
                            color = colors.primary, style = UstcTheme.typography.titleSmall)
                        if (expandable) Icon(UstcIcons.ChevronRight, if (showHistory) "收起历史课程" else "展开历史课程",
                            Modifier.size(20.dp).rotate(if (showHistory) 90f else 0f))
                    }
                }
                if (expandable && !showHistory) continue
                items(entries, key = { it.id }) { course ->
                    Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { open(course) }.heightIn(min = 64.dp)
                        .padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        FileGlyph(BbGlyph.FOLDER, 36.dp)
                        Column {
                            Text(course.name.ifBlank { course.courseId }, color = colors.onSurface, style = UstcTheme.typography.titleSmall)
                            course.staffLabel?.let { Text(it, color = colors.primary, style = UstcTheme.typography.labelMedium) }
                            val subtitle = listOfNotNull(course.term?.name, course.courseId).filter(String::isNotBlank).joinToString(" · ")
                            if (subtitle.isNotBlank()) Text(subtitle, color = colors.onSurfaceVariant, style = UstcTheme.typography.numerals)
                        }
                    }
                    HorizontalDivider(color = colors.hairline)
                }
            }
        }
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
    BbSection.GRADES -> BbGlyph.GRADES
}

@Composable
private fun CourseFinder(state: BbLibraryState, model: BbLibraryModel, sidebar: Boolean, onDownload: () -> Unit) {
    val colors = UstcTheme.colors
    val holder = rememberSaveableStateHolder()
    var filter by rememberSaveable { mutableIntStateOf(0) }
    var selecting by rememberSaveable { mutableStateOf(false) }
    val options = listOf("全部", "未提交", "已提交", "待确认")
    val grading = state.course?.canCollectSubmissions == true
    val filtered = if (grading) state.assignments else state.assignments.filter { item -> when (filter) {
        1 -> item.submitted == false; 2 -> item.submitted == true; 3 -> item.submitted == null; else -> true
    } }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 600.dp
        Row(Modifier.fillMaxSize()) {
            AnimatedVisibility(
                visible = sidebar,
                enter = expandHorizontally(tween(210), expandFrom = Alignment.Start) + fadeIn(tween(150)),
                exit = shrinkHorizontally(tween(210), shrinkTowards = Alignment.Start) + fadeOut(tween(120)),
            ) {
                CategorySidebar(state.section, wide) { model.section(it) }
            }
            Column(Modifier.weight(1f).fillMaxHeight()) {
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        if (sidebar) Text(state.section.label, Modifier.semantics { heading() },
                            style = UstcTheme.typography.titleMedium, color = colors.onSurface)
                        else {
                            var menu by remember { mutableStateOf(false) }
                            TextButton(onClick = { menu = true }) {
                                Text(state.section.label, style = UstcTheme.typography.titleMedium)
                                Icon(UstcIcons.ChevronRight, "切换分类", Modifier.size(18.dp).rotate(90f))
                            }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                BbSection.entries.forEach { section ->
                                    DropdownMenuItem(text = { Text(section.label) }, leadingIcon = { FileGlyph(section.glyph(), 24.dp) },
                                        onClick = { menu = false; if (section != state.section) model.section(section) })
                                }
                            }
                        }
                    }
                    if (state.section == BbSection.MATERIALS && state.files.isNotEmpty()) TextButton(onClick = { selecting = !selecting }) {
                        Text(if (selecting) "完成" else "选择")
                    }
                }
                if (state.section == BbSection.HOMEWORK && !grading) {
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        options.forEachIndexed { index, label -> FilterChip(selected = filter == index, onClick = { filter = index }, label = { Text(label) }) }
                    }
                } else if (state.section == BbSection.MATERIALS && selecting) {
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        TextButton(onClick = model::selectAll) { Text(if (state.selected.size == state.files.size) "取消全选" else "全选") }
                        TextButton(onClick = onDownload, enabled = state.selected.isNotEmpty() && state.transfer == null) { Text("下载所选（${state.selected.size}）") }
                    }
                }
                HorizontalDivider(color = colors.hairline)
                holder.SaveableStateProvider(state.section.name + if (state.section == BbSection.HOMEWORK) "/$filter" else "") {
                    val empty = when (state.section) {
                        BbSection.NOTICES -> state.announcements.isEmpty()
                        BbSection.HOMEWORK -> filtered.isEmpty()
                        BbSection.MATERIALS -> state.files.isEmpty()
                        BbSection.GRADES -> state.grades.isEmpty()
                    }
                    if (empty && state.busy == null && !state.problem && state.section in state.loaded) {
                        Caption(when (state.section) {
                            BbSection.NOTICES -> "这门课还没有公告。"
                            BbSection.HOMEWORK -> if (filter == 0) "这门课还没有可见作业。" else "没有符合此状态的作业。"
                            BbSection.MATERIALS -> "这门课还没有可下载的文件。"
                            BbSection.GRADES -> "BB 暂无可见的成绩项目。"
                        })
                    }
                    if (state.section == BbSection.MATERIALS && state.files.isEmpty() && state.cachedMaterialNames.isNotEmpty()) LazyColumn {
                        item { Caption("已同步的资源目录 · 连接 BB 后可下载附件") }
                        items(state.cachedMaterialNames) { Caption(it) }
                    } else if (state.section == BbSection.GRADES) LazyColumn {
                        items(state.grades, key = { it.id }) { grade ->
                            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text(grade.title, Modifier.weight(1f), color = colors.onSurface, style = UstcTheme.typography.bodyLarge)
                                Column(horizontalAlignment = Alignment.End) {
                                    Text(grade.value ?: grade.status ?: "暂无已公布成绩", color = if (grade.value == null) colors.onSurfaceVariant else colors.primary,
                                        style = UstcTheme.typography.titleSmall)
                                    grade.possible?.let { Text("满分 $it", style = UstcTheme.typography.bodySmall, color = colors.onSurfaceVariant) }
                                }
                            }
                            HorizontalDivider(color = colors.hairline)
                        }
                    } else LazyVerticalGrid(GridCells.Adaptive(if (wide) 128.dp else 98.dp), contentPadding = PaddingValues(6.dp)) {
                        when (state.section) {
                            BbSection.GRADES -> Unit
                            BbSection.NOTICES -> gridItems(state.announcements, key = { it.id }) { n ->
                                FinderTile(n.title, n.dateText(), BbGlyph.NOTICE) { model.notice(n) }
                            }
                            BbSection.HOMEWORK -> gridItems(filtered, key = { it.id }) { a ->
                                FinderTile(a.title, if (grading) "学生作业" else submission(a.submitted), if (a.submitted == true) BbGlyph.SUBMITTED else BbGlyph.HOMEWORK) { model.homework(a) }
                            }
                            BbSection.MATERIALS -> gridItems(state.files, key = { it.path }) { file ->
                                val glyph = BbGlyph.file(file)
                                val subtitle = listOfNotNull(glyph.format, file.section.takeIf(String::isNotBlank)).joinToString(" · ")
                                FinderTile(file.name, subtitle, glyph, if (selecting) file.path in state.selected else null) {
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
private fun CategorySidebar(current: BbSection, wide: Boolean, choose: (BbSection) -> Unit) {
    val colors = UstcTheme.colors
    Row {
        Column(Modifier.width(if (wide) 152.dp else 78.dp).fillMaxHeight().background(colors.surface)
            .selectableGroup().verticalScroll(rememberScrollState()).padding(top = 8.dp)) {
            for (section in BbSection.entries) {
                val active = current == section
                val control = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp).clip(RoundedCornerShape(8.dp))
                    .background(if (active) colors.tonal else colors.surface)
                    .selectable(active, role = Role.Tab) { if (!active) choose(section) }
                    .heightIn(min = 56.dp).padding(4.dp)
                val label: @Composable () -> Unit = {
                    Text(section.label, style = UstcTheme.typography.labelMedium, textAlign = TextAlign.Center,
                        color = if (active) colors.onTonal else colors.onSurfaceVariant)
                }
                if (wide) Row(control, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FileGlyph(section.glyph(), 30.dp)
                    label()
                } else Column(control, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    FileGlyph(section.glyph(), 27.dp)
                    label()
                }
            }
        }
        VerticalDivider(color = colors.hairline)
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
private fun ItemDetail(item: BbItem, loading: Boolean, onFile: (BbResource) -> Unit, onSave: (BbResource) -> Unit, saving: Boolean, onShare: (String, String) -> Unit, onCollect: ((BbAssignment) -> Unit)?, onSubmit: (BbAssignment) -> Unit) {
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
                else listOfNotNull(if (onCollect == null) submission(a?.submitted) else null, a?.due?.let { "截止 " + it.format(minute) }).joinToString(" · ")
            Text(meta, Modifier.padding(vertical = 8.dp), style = UstcTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                if (a != null && onCollect != null) FilledTonalButton(onClick = { onCollect(a) }, enabled = !saving) { Text("批量下载学生作业") }
                else if (a != null) FilledTonalButton(onClick = { onSubmit(a) }, enabled = !loading) {
                    Text(if (a.submitted == true) "查看提交记录" else "提交作业")
                }
                TextButton(onClick = { onShare(title, body) }) { Text("转发正文") }
            }
            HorizontalDivider(color = colors.hairline)
            SelectionContainer { Text(body.ifBlank { if (loading) "正在读取正文…" else "BB 未提供正文。" },
                Modifier.padding(vertical = 16.dp), style = UstcTheme.typography.bodyLarge, color = colors.onSurface) }
            if (work != null && (work.assignment.submitted == true || work.grade != null || work.feedback != null || work.feedbackFiles.isNotEmpty())) {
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
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).clickable(role = Role.Button) { onFile(file) }.heightIn(min = 56.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        FileGlyph(BbGlyph.file(file), 32.dp)
                        Text(file.name, color = colors.onSurface, style = UstcTheme.typography.bodyMedium)
                    }
                    IconButton(onClick = { onSave(file) }, enabled = !saving) {
                        Icon(painterResource(R.drawable.ic_course_download), "下载 ${file.name}")
                    }
                }
                HorizontalDivider(color = colors.hairline)
            }
        }
    }
}

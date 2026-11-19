package cn.edu.ustc.scheduler.feature.campus

import android.os.Build
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import cn.edu.ustc.scheduler.R
import cn.edu.ustc.scheduler.ui.components.UstcIcons
import cn.edu.ustc.scheduler.ui.theme.UstcTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext

@Composable
internal fun BbFilePreview(local: BbLocalFile, onShare: () -> Unit, onOpen: () -> Unit, onDownload: () -> Unit, saving: Boolean) {
    key(local.resource.path) { Reader(local, onShare, onOpen, onDownload, saving) }
}

@Composable
private fun Reader(local: BbLocalFile, onShare: () -> Unit, onOpen: () -> Unit, onDownload: () -> Unit, saving: Boolean) {
    val colors = UstcTheme.colors
    val context = LocalContext.current
    val store = remember(local.resource.path) { ReaderPosition(context, local.resource.path) }
    val start = remember(store) { store.read() }
    var page by rememberSaveable { mutableIntStateOf(start.page) }
    var percent by rememberSaveable { mutableIntStateOf(start.percent) }
    var textMode by rememberSaveable { mutableStateOf(start.text) }
    var first by rememberSaveable { mutableIntStateOf(start.first) }
    var offset by rememberSaveable { mutableIntStateOf(start.offset) }
    var count by rememberSaveable { mutableIntStateOf(0) }
    var jump by rememberSaveable { mutableStateOf(false) }
    var zoomMenu by remember { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var draft by rememberSaveable { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }
    var hitIndex by rememberSaveable { mutableIntStateOf(0) }
    var seekFirst by rememberSaveable { mutableStateOf(false) }
    var seek by remember { mutableStateOf<ReadingHit?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    val scale = percent / 100f
    val kind = remember(local) { BbGlyph.file(local.resource.copy(name = local.file.name, mime = local.mime)) }
    val word = kind == BbGlyph.WORD
    val canSearch = word || kind == BbGlyph.PDF && Build.VERSION.SDK_INT >= 35
    LaunchedEffect(page, percent, textMode, first, offset) { store.save(ReaderPosition.Mark(page, percent, textMode, first, offset)) }

    fun go(target: Int) {
        if (target != page) { first = 0; offset = 0; seek = null; page = target }
    }
    fun locate(match: ReadingHit) {
        go(match.page)
        first = match.block
        offset = 0
        seek = match
    }
    val bookResult by produceState<Result<List<WordPage>>?>(null, local.file, revision) {
        value = null
        if (word) value = withContext(Dispatchers.IO) { runCatching { BbWord.read(local.file) } }
    }
    val book = bookResult?.getOrNull()
    val hitsResult by key(local.file, query, revision, book != null) {
        produceState<Result<List<ReadingHit>>?>(null) {
            if (query.isBlank() || word && book == null) return@produceState
            value = withContext(Dispatchers.IO) {
                try {
                    val matches = if (book != null) {
                        val found = mutableListOf<ReadingHit>()
                        book.forEachIndexed { pageNumber, part ->
                            ensureActive()
                            part.blocks.forEachIndexed { block, item ->
                                if (item.plain().contains(query, ignoreCase = true)) found += ReadingHit(pageNumber, block)
                            }
                        }
                        found
                    } else if (kind == BbGlyph.PDF && Build.VERSION.SDK_INT >= 35) DocumentPages.searchPdf(local.file, query)
                        else emptyList()
                    Result.success(matches)
                } catch (e: CancellationException) { throw e } catch (e: Exception) { Result.failure(e) }
            }
        }
    }
    val hits = hitsResult?.getOrNull().orEmpty()
    LaunchedEffect(hitsResult, seekFirst) {
        if (seekFirst && hitsResult != null) {
            hits.firstOrNull()?.let { locate(it) }
            seekFirst = false
        }
    }
    val keyboard = LocalSoftwareKeyboardController.current
    fun search() {
        keyboard?.hide()
        hitIndex = 0
        seekFirst = true
        query = draft.trim()
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val displayedWidth = maxWidth * scale
        val pixels = with(LocalDensity.current) { displayedWidth.roundToPx().coerceIn(320, 2048) }
        val result by key(local.file, page, pixels, query, revision) {
            produceState<Result<BbPage>?>(null) {
                if (!word) value = withContext(Dispatchers.IO) { runCatching { DocumentPages.load(local, kind, page, pixels, query) } }
            }
        }
        val shown = result?.getOrNull()
        val total = book?.size ?: shown?.count
        LaunchedEffect(total) {
            if (total != null && total > 0) { count = total; if (page >= total) go(total - 1) }
        }
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onDownload, enabled = !saving) { Icon(painterResource(R.drawable.ic_course_download), "下载原文件") }
                TextButton(onClick = onShare) { Text("转发") }
                if (canSearch) TextButton(onClick = {
                    searching = !searching
                    if (!searching) { query = ""; draft = ""; seek = null; seekFirst = false }
                }) { Text(if (searching) "关闭查找" else "查找") }
                Spacer(Modifier.weight(1f))
                Box {
                    TextButton(onClick = { more = true }) { Text("更多") }
                    DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                        if (shown?.bitmap != null && shown.text != null) DropdownMenuItem(text = { Text(if (textMode) "查看原始版面" else "阅读文字") },
                            onClick = { more = false; textMode = !textMode; first = 0; offset = 0 })
                        DropdownMenuItem(text = { Text("用其他应用打开") }, onClick = { more = false; onOpen() })
                    }
                }
            }
            if (searching) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(draft, { draft = it }, Modifier.weight(1f), label = { Text("在文档中查找") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { search() }))
                    TextButton(onClick = ::search, enabled = draft.isNotBlank()) { Text("搜索") }
                }
                if (query.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(when {
                        bookResult?.isFailure == true || hitsResult?.isFailure == true -> "此文档的文字暂时无法检索。"
                        hitsResult == null -> "正在查找…"
                        hits.isEmpty() -> "未找到匹配文字"
                        else -> "${hitIndex.coerceIn(hits.indices) + 1} / ${hits.size} ${if (word) "段" else "页"}"
                    }, Modifier.weight(1f), color = colors.onSurfaceVariant, style = UstcTheme.typography.bodySmall)
                    TextButton(onClick = { hitIndex--; locate(hits[hitIndex]) }, enabled = hitIndex in 1 until hits.size) { Text("上一处") }
                    TextButton(onClick = { hitIndex++; locate(hits[hitIndex]) }, enabled = hitIndex < hits.lastIndex) { Text("下一处") }
                }
            }
            HorizontalDivider(color = colors.hairline)
            Box(Modifier.fillMaxWidth().weight(1f)) {
                val failed = if (word) bookResult?.isFailure == true else result?.isFailure == true
                when {
                    failed -> Column(Modifier.align(Alignment.Center).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("暂时无法读取此页。", color = colors.onSurface)
                        Row {
                            TextButton(onClick = { revision++ }) { Text("重试") }
                            if (count == 0 && page > 0) TextButton(onClick = { go(0) }) { Text("回到首页") }
                            TextButton(onClick = onOpen) { Text("打开原文件") }
                        }
                    }
                    word && book != null && page in book.indices -> key(page) {
                        val part = book[page]
                        val list = rememberLazyListState(first.coerceIn(0, part.blocks.lastIndex.coerceAtLeast(0)), offset)
                        LaunchedEffect(list, seek) {
                            val match = seek
                            if (match != null && match.page == page) { list.scrollToItem(match.block); seek = null }
                        }
                        LaunchedEffect(list) {
                            snapshotFlow { if (list.isScrollInProgress) null else list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset }
                                .distinctUntilChanged().collect { pos -> if (pos != null) { first = pos.first; offset = pos.second } }
                        }
                        WordPageView(local.file, part, scale, query, list)
                    }
                    shown != null -> key(page, textMode) {
                        val scroll = rememberScrollState(offset)
                        LaunchedEffect(scroll, seek) {
                            if (seek?.page == page) { scroll.scrollTo(0); seek = null }
                        }
                        LaunchedEffect(scroll) {
                            snapshotFlow { if (scroll.isScrollInProgress) null else scroll.value }.collect { if (it != null) { first = 0; offset = it } }
                        }
                        Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
                            shown.note?.let { Text(it, Modifier.padding(12.dp), color = colors.onSurfaceVariant, style = UstcTheme.typography.bodySmall) }
                            val bitmap = shown.bitmap
                            if (bitmap != null && (!textMode || shown.text == null)) Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                contentAlignment = Alignment.TopCenter) {
                                Image(bitmap.asImageBitmap(), "${local.resource.name}，第 ${page + 1} 页",
                                    Modifier.width(displayedWidth).aspectRatio(bitmap.width.toFloat() / bitmap.height), contentScale = ContentScale.Fit)
                            } else shown.text?.let { body -> SelectionContainer {
                                val style = UstcTheme.typography.bodyLarge
                                Text(body, Modifier.fillMaxWidth().padding(16.dp), color = colors.onSurface,
                                    style = style.copy(fontSize = style.fontSize * scale, lineHeight = style.lineHeight * scale))
                            } }
                        }
                    }
                    else -> CircularProgressIndicator(Modifier.align(Alignment.Center), color = colors.primary)
                }
            }
            if (count > 0 && (word || shown?.bitmap != null || shown?.text != null || count > 1)) {
                HorizontalDivider(color = colors.hairline)
                Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { go(page - 1) }, enabled = page > 0) { Icon(UstcIcons.ChevronLeft, "上一页") }
                    TextButton(onClick = { jump = true }, enabled = count > 1) {
                        Text((if (word) "阅读页 " else "") + "${page + 1} / $count", style = UstcTheme.typography.numerals)
                    }
                    IconButton(onClick = { go(page + 1) }, enabled = page + 1 < count) { Icon(UstcIcons.ChevronRight, "下一页") }
                    Box {
                        TextButton(onClick = { zoomMenu = true }) { Text("$percent%") }
                        DropdownMenu(expanded = zoomMenu, onDismissRequest = { zoomMenu = false }) {
                            listOf(75, 100, 125, 150, 200, 250).forEach { value ->
                                val label = if (value != 100) "$value%" else if (word || textMode) "默认字号 · 100%" else "适合页宽 · 100%"
                                DropdownMenuItem(text = { Text(label) }, onClick = { percent = value; zoomMenu = false })
                            }
                        }
                    }
                }
            }
        }
    }
    if (jump) PageJump(page + 1, count, onDismiss = { jump = false }) { go(it - 1); jump = false }
}

@Composable
private fun PageJump(current: Int, count: Int, onDismiss: () -> Unit, go: (Int) -> Unit) {
    var input by rememberSaveable { mutableStateOf(current.toString()) }
    val valid = input.toIntOrNull()?.takeIf { it in 1..count }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("跳转到页") }, text = {
        OutlinedTextField(input, { input = it }, singleLine = true, label = { Text("页码（1–$count）") },
            isError = input.isNotEmpty() && valid == null, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { valid?.let(go) }))
    }, confirmButton = { TextButton(onClick = { valid?.let(go) }, enabled = valid != null) { Text("跳转") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } })
}

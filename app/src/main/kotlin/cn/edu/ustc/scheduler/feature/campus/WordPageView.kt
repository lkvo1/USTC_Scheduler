package cn.edu.ustc.scheduler.feature.campus

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import cn.edu.ustc.scheduler.ui.theme.UstcTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipFile

@Composable
internal fun WordPageView(file: File, page: WordPage, zoom: Float, query: String, position: LazyListState) {
    LazyColumn(Modifier.fillMaxSize(), state = position, contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (page.blocks.isEmpty()) item { Text("此页没有可显示的正文。", color = UstcTheme.colors.onSurfaceVariant) }
        items(page.blocks.size) { index -> WordBlockView(file, page.blocks[index], zoom, query) }
    }
}

private fun androidx.compose.ui.text.AnnotatedString.Builder.highlight(query: String, background: Color, ink: Color) {
    if (query.isBlank()) return
    val plain = toAnnotatedString().text
    var at = plain.indexOf(query, ignoreCase = true)
    while (at >= 0) {
        addStyle(SpanStyle(background = background, color = ink, textDecoration = TextDecoration.Underline), at, at + query.length)
        at = plain.indexOf(query, at + query.length, ignoreCase = true)
    }
}

@Composable
private fun WordBlockView(file: File, block: WordBlock, zoom: Float, query: String) {
    val colors = UstcTheme.colors
    when (block) {
        is WordBlock.Paragraph -> {
            val style = when (block.heading) {
                null -> UstcTheme.typography.bodyLarge
                1 -> UstcTheme.typography.headlineSmall
                else -> UstcTheme.typography.titleMedium
            }
            val content = remember(block, query, colors) {
                buildAnnotatedString {
                    append(block.prefix)
                    for (run in block.runs) withStyle(SpanStyle(fontWeight = if (run.bold) FontWeight.Bold else null,
                        fontStyle = if (run.italic) FontStyle.Italic else null, textDecoration = if (run.underline) TextDecoration.Underline else null)) {
                        append(run.text)
                    }
                    highlight(query, colors.tonal, colors.onTonal)
                }
            }
            SelectionContainer {
                Text(content, Modifier.fillMaxWidth().semantics { if (block.heading != null) heading() },
                    style = style.copy(fontSize = style.fontSize * zoom, lineHeight = style.lineHeight * zoom), color = colors.onSurface,
                    textAlign = when (block.align) {
                        "center" -> TextAlign.Center
                        "right", "end" -> TextAlign.End
                        "both" -> TextAlign.Justify
                        else -> TextAlign.Start
                    })
            }
        }
        is WordBlock.Picture -> {
            val bitmap by produceState<Bitmap?>(null, file, block.path) {
                value = withContext(Dispatchers.IO) {
                    val path = block.path ?: return@withContext null
                    runCatching {
                        ZipFile(file).use { zip ->
                            val entry = zip.getEntry(path)?.takeIf { it.size in 1..32_000_000L } ?: return@use null
                            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            zip.getInputStream(entry).use { BitmapFactory.decodeStream(it, null, options) }
                            if (options.outWidth <= 0 || options.outHeight <= 0) return@use null
                            sampleImage(options, 1440)
                            zip.getInputStream(entry).use { BitmapFactory.decodeStream(it, null, options) }
                        }
                    }.getOrNull()
                }
            }
            val image = bitmap
            if (image != null) Image(image.asImageBitmap(), block.description.ifBlank { "文档插图" },
                Modifier.fillMaxWidth().aspectRatio(image.width.toFloat() / image.height), contentScale = ContentScale.Fit)
            else Text(block.description.ifBlank { "文档插图" }, color = colors.onSurfaceVariant, style = UstcTheme.typography.bodySmall)
        }
        is WordBlock.Table -> BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns = block.rows.maxOfOrNull { row -> row.sumOf { it.span } }?.coerceAtLeast(1) ?: 1
            val cellWidth = maxOf(84.dp * zoom, maxWidth / columns)
            Column(Modifier.horizontalScroll(rememberScrollState())) {
                block.rows.forEach { row ->
                    Row {
                        row.forEach { cell ->
                            Column(Modifier.width(cellWidth * cell.span).padding(horizontal = 6.dp, vertical = 4.dp)) {
                                cell.content.forEach { WordBlockView(file, it, zoom, query) }
                            }
                        }
                    }
                    HorizontalDivider(Modifier.width(cellWidth * columns), color = colors.hairline)
                }
            }
        }
    }
}

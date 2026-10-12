package cn.edu.ustc.scheduler.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cn.edu.ustc.scheduler.ui.theme.UstcDimens
import cn.edu.ustc.scheduler.ui.theme.UstcTheme

val MaxContentWidth: Dp = 720.dp

/** One continuous paper surface: a title band and open, readable work sections. */
@Composable
fun TabPage(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    horizontalPadding: Dp = UstcDimens.pageGutter,
    bottomPadding: Dp = 24.dp,
    compactHeader: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = UstcTheme.colors
    Column(
        modifier.fillMaxSize().background(colors.background).verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.fillMaxWidth().background(colors.header), contentAlignment = Alignment.Center) {
            if (compactHeader) {
                Row(Modifier.widthIn(max = MaxContentWidth).fillMaxWidth().padding(horizontal = UstcDimens.pageGutter, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(title, style = UstcTheme.typography.largeTitle, color = colors.label)
                    if (subtitle != null) Text(subtitle, style = UstcTheme.typography.subheadline, color = colors.secondaryLabel, modifier = Modifier.weight(1f))
                }
            } else {
                Column(Modifier.widthIn(max = MaxContentWidth).fillMaxWidth().padding(horizontal = UstcDimens.pageGutter, vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(title, style = UstcTheme.typography.largeTitle, color = colors.label)
                    if (subtitle != null) Text(subtitle, style = UstcTheme.typography.subheadline, color = colors.secondaryLabel)
                }
            }
        }
        Column(
            Modifier.widthIn(max = MaxContentWidth).fillMaxWidth().padding(start = horizontalPadding, end = horizontalPadding, top = if (compactHeader) 8.dp else 24.dp, bottom = bottomPadding),
            verticalArrangement = Arrangement.spacedBy(if (compactHeader) 8.dp else 24.dp),
            content = content,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SegmentedControl(options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    SingleChoiceSegmentedButtonRow(modifier.fillMaxWidth()) {
        options.forEachIndexed { index, option ->
            SegmentedButton(
                selected = index == selected,
                onClick = { onSelect(index) },
                shape = SegmentedButtonDefaults.itemShape(index, options.size),
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text(option) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FilterChips(options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEachIndexed { index, option ->
            FilterChip(selected = index == selected, onClick = { onSelect(index) }, label = { Text(option) }, modifier = Modifier.heightIn(min = 48.dp))
        }
    }
}

@Composable
fun FloatingAddButton(onClick: () -> Unit, modifier: Modifier = Modifier, contentDescription: String = "添加任务") {
    val colors = UstcTheme.colors
    FloatingActionButton(onClick = onClick, modifier = modifier.semantics { this.contentDescription = contentDescription }, containerColor = colors.accentContainer, contentColor = colors.onAccentContainer) {
        Canvas(Modifier.size(24.dp)) {
            val stroke = 2.dp.toPx()
            drawLine(colors.onAccentContainer, Offset(size.width / 2, 3.dp.toPx()), Offset(size.width / 2, size.height - 3.dp.toPx()), stroke)
            drawLine(colors.onAccentContainer, Offset(3.dp.toPx(), size.height / 2), Offset(size.width - 3.dp.toPx(), size.height / 2), stroke)
        }
    }
}

/** A dedicated action area keeps the FAB clear of scrolling row actions at every scroll position. */
@Composable
fun TaskPage(onAdd: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(modifier.fillMaxSize().background(UstcTheme.colors.background)) {
        Box(Modifier.weight(1f).fillMaxWidth()) { content() }
        Box(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp), contentAlignment = Alignment.CenterEnd) {
            FloatingAddButton(onClick = onAdd)
        }
    }
}

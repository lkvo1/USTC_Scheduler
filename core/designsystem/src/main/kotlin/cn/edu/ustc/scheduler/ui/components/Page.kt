package cn.edu.ustc.scheduler.ui.components

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cn.edu.ustc.scheduler.ui.theme.UstcDimens
import cn.edu.ustc.scheduler.ui.theme.UstcTheme

/** Widest a single-column page gets; tablets keep a readable column instead of edge-to-edge rows. */
val MaxContentWidth: Dp = 720.dp

/**
 * A top-level tab page: a moss header (title and optional subtitle, or a whole custom [header])
 * that scrolls with the content, and the content on the ground below, capped at [maxWidth] and
 * centered. Uses a plain vertical scroll rather than a lazy list so accessibility reports it as a
 * ScrollView, which the device UI checks scroll with.
 */
@Composable
fun TabPage(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    horizontalPadding: Dp = UstcDimens.pageGutter,
    bottomPadding: Dp = 24.dp,
    maxWidth: Dp = MaxContentWidth,
    /** Pass one in to keep the position when MainActivity rebuilds the page. */
    scrollState: ScrollState = rememberScrollState(),
    header: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = UstcTheme.colors
    Column(
        modifier
            .fillMaxSize()
            .background(colors.background)
            .verticalScroll(scrollState),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.fillMaxWidth().background(colors.shell), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier
                    .widthIn(max = maxWidth)
                    .fillMaxWidth()
                    .padding(start = UstcDimens.pageGutter, end = UstcDimens.pageGutter, top = 20.dp, bottom = 20.dp),
            ) {
                if (header != null) {
                    header()
                } else {
                    Text(title, style = UstcTheme.typography.headlineMedium, color = colors.onShell, modifier = Modifier.semantics { heading() })
                    if (subtitle != null) Text(subtitle, style = UstcTheme.typography.bodyMedium, color = colors.onShellVariant)
                }
            }
        }
        Column(
            Modifier
                .widthIn(max = maxWidth)
                .fillMaxWidth()
                .padding(start = horizontalPadding, end = horizontalPadding, top = 12.dp, bottom = bottomPadding),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

/**
 * Material segmented buttons: equal-width segments in one outlined container, the selected one
 * filled with the tonal green and a check. Segments are tabs; the selected one is reported as
 * selected (and not clickable), which the device UI checks rely on.
 */
@Composable
fun SegmentedControl(
    options: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = UstcTheme.colors
    val shape = RoundedCornerShape(20.dp)
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp)
            .clip(shape)
            .border(UstcDimens.hairline, colors.outline, shape),
    ) {
        options.forEachIndexed { index, option ->
            val on = index == selected
            if (index > 0) Box(Modifier.width1().heightIn(min = 40.dp).background(colors.outline))
            Row(
                Modifier
                    .weight(1f)
                    .heightIn(min = UstcDimens.touchTarget)
                    .background(if (on) colors.tonal else Color.Transparent)
                    .semantics { this.selected = on }
                    .clickable(enabled = !on, role = Role.Tab) { onSelect(index) }
                    .padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (on) Icon(UstcIcons.Check, contentDescription = null, tint = colors.onTonal, modifier = Modifier.padding(end = 6.dp).size(18.dp))
                Text(option, style = UstcTheme.typography.labelLarge, color = if (on) colors.onTonal else colors.onSurface, textAlign = TextAlign.Center)
            }
        }
    }
}

private fun Modifier.width1() = this.then(Modifier.size(width = UstcDimens.hairline, height = 40.dp))

/** A row of Material filter chips with one choice; the selected one is tonal with a check. */
@Composable
fun FilterChips(
    options: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEachIndexed { index, option ->
            val on = index == selected
            ChipLabel(
                option,
                on,
                Modifier
                    .semantics { this.selected = on }
                    .clickable(enabled = !on, role = Role.Tab) { onSelect(index) },
            )
        }
    }
}

/** One filter chip that can be switched on and off independently of the others (multiple choice). */
@Composable
fun ToggleChip(
    text: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    ChipLabel(text, checked, modifier.toggleable(value = checked, role = Role.Checkbox, onValueChange = onCheckedChange))
}

/** The 32dp chip shared by FilterChips and ToggleChip; the touch area still reaches 48dp. */
@Composable
private fun ChipLabel(text: String, on: Boolean, interaction: Modifier) {
    val colors = UstcTheme.colors
    val shape = RoundedCornerShape(8.dp)
    Box(Modifier.minimumInteractiveComponentSize(), contentAlignment = Alignment.Center) {
        Row(
            Modifier
                .heightIn(min = 32.dp)
                .clip(shape)
                .then(if (on) Modifier.background(colors.tonal) else Modifier.border(UstcDimens.hairline, colors.outline, shape))
                .then(interaction)
                .padding(start = if (on) 8.dp else 16.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (on) Icon(UstcIcons.Check, contentDescription = null, tint = colors.onTonal, modifier = Modifier.padding(end = 8.dp).size(18.dp))
            Text(text, style = UstcTheme.typography.labelLarge, color = if (on) colors.onTonal else colors.onSurfaceVariant)
        }
    }
}

/**
 * The one floating action button: a honey rounded square with the add icon, read as
 * [contentDescription] ("添加任务" by default).
 */
@Composable
fun FloatingAddButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentDescription: String = "添加任务",
) {
    val colors = UstcTheme.colors
    Surface(
        onClick = onClick,
        // Plain semantics: clearAndSetSemantics here would also clear the Surface's click action.
        modifier = modifier.size(56.dp).semantics { this.contentDescription = contentDescription },
        shape = RoundedCornerShape(16.dp),
        color = colors.honey,
        contentColor = colors.onHoney,
        shadowElevation = 6.dp,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(UstcIcons.Add, contentDescription = null, modifier = Modifier.size(24.dp))
        }
    }
}

@Preview(name = "Page · light", showBackground = true, heightDp = 480)
@Composable
private fun PagePreview() {
    UstcTheme(darkTheme = false) { SamplePage() }
}

@Preview(name = "Page · dark", showBackground = true, backgroundColor = 0xFF0F1512, heightDp = 480)
@Composable
private fun PageDarkPreview() {
    UstcTheme(darkTheme = true) { SamplePage() }
}

@Composable
private fun SamplePage() {
    Box {
        TabPage(title = "日程", subtitle = "第 8 周", bottomPadding = 88.dp) {
            SegmentedControl(listOf("清单", "月历"), selected = 0, onSelect = {})
            FilterChips(listOf("待完成", "已完成", "全部"), selected = 0, onSelect = {})
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ToggleChip("作业", checked = true, onCheckedChange = {})
                ToggleChip("考试", checked = false, onCheckedChange = {})
            }
            Text("示例内容", style = UstcTheme.typography.bodyLarge, color = UstcTheme.colors.onSurface)
        }
        FloatingAddButton(onClick = {}, modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp))
    }
}

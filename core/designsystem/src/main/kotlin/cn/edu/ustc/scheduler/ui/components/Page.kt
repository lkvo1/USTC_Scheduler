package cn.edu.ustc.scheduler.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.edu.ustc.scheduler.ui.theme.UstcDimens
import cn.edu.ustc.scheduler.ui.theme.UstcTheme

/** Widest a page's content gets; tablets in landscape keep a readable column instead of edge-to-edge cards. */
val MaxContentWidth: Dp = 720.dp

/**
 * A top-level tab page: large title (and optional subtitle) that scrolls with the content, content
 * capped at [MaxContentWidth] and centered. Uses a plain vertical scroll rather than a lazy list so
 * accessibility reports it as a ScrollView, which the device UI checks scroll with.
 */
@Composable
fun TabPage(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    horizontalPadding: Dp = UstcDimens.pageGutter,
    bottomPadding: Dp = 24.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = UstcTheme.colors
    Column(
        modifier
            .fillMaxSize()
            .background(colors.background)
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            Modifier
                .widthIn(max = MaxContentWidth)
                .fillMaxWidth()
                .padding(PaddingValues(start = horizontalPadding, end = horizontalPadding, top = 12.dp, bottom = bottomPadding)),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.padding(horizontal = UstcDimens.pageGutter - horizontalPadding.coerceAtMost(UstcDimens.pageGutter))) {
                Text(title, style = UstcTheme.typography.largeTitle, color = colors.label)
                if (subtitle != null) {
                    Text(subtitle, style = UstcTheme.typography.subheadline, color = colors.secondaryLabel)
                }
            }
            content()
        }
    }
}

/** iOS-style segmented control: equal-width segments on a gray track, the selected one raised. */
@Composable
fun SegmentedControl(
    options: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = UstcTheme.colors
    // iOS segmented-control fills: in dark mode the selected segment is a lighter gray (#636366),
    // since an elevated surface color is nearly as dark as the track and hides the selection.
    val track = if (colors.isDark) Color(0x3D767680) else Color(0x1F767680)
    val thumb = if (colors.isDark) Color(0xFF636366) else colors.surface
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .background(track)
            .padding(2.dp),
    ) {
        options.forEachIndexed { index, option ->
            val on = index == selected
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = 34.dp)
                    .then(if (on) Modifier.shadow(1.dp, RoundedCornerShape(7.dp)) else Modifier)
                    .clip(RoundedCornerShape(7.dp))
                    .background(if (on) thumb else Color.Transparent)
                    .semantics { this.selected = on }
                    .clickable(role = Role.Tab) { onSelect(index) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    option,
                    style = UstcTheme.typography.footnote,
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                    color = colors.label,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** A row of pill filters; the selected one is filled with the accent color. */
@Composable
fun FilterChips(
    options: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = UstcTheme.colors
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEachIndexed { index, option ->
            val on = index == selected
            Box(
                Modifier
                    .heightIn(min = 34.dp)
                    .clip(RoundedCornerShape(17.dp))
                    .background(if (on) colors.accent else colors.surface)
                    .semantics { this.selected = on }
                    .clickable(role = Role.Tab) { onSelect(index) }
                    .padding(horizontal = 14.dp, vertical = 7.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    option,
                    style = UstcTheme.typography.footnote,
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (on) colors.onAccent else colors.label,
                )
            }
        }
    }
}

/** Round accent "+" button floating over the bottom-right of a page. */
@Composable
fun FloatingAddButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentDescription: String = "添加任务",
) {
    val colors = UstcTheme.colors
    Box(
        modifier
            .size(56.dp)
            .shadow(6.dp, CircleShape)
            .clip(CircleShape)
            .background(colors.accent)
            .clickable(role = Role.Button, onClick = onClick)
            // One node: the description sits on the clickable button and the "+" glyph is not read.
            .clearAndSetSemantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        Text("+", color = colors.onAccent, fontSize = 30.sp, fontWeight = FontWeight.Normal)
    }
}

@Preview(name = "Page · light", showBackground = true, heightDp = 420)
@Composable
private fun PagePreview() {
    UstcTheme(darkTheme = false) { SamplePage() }
}

@Preview(name = "Page · dark", showBackground = true, backgroundColor = 0xFF000000, heightDp = 420)
@Composable
private fun PageDarkPreview() {
    UstcTheme(darkTheme = true) { SamplePage() }
}

@Composable
private fun SamplePage() {
    Box {
        TabPage(title = "日程", bottomPadding = 88.dp) {
            SegmentedControl(listOf("清单", "月历"), selected = 0, onSelect = {})
            FilterChips(listOf("待完成", "已完成", "全部"), selected = 0, onSelect = {})
            SurfaceCard { Text("示例卡片", style = UstcTheme.typography.body, color = UstcTheme.colors.label) }
        }
        FloatingAddButton(onClick = {}, modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp))
    }
}

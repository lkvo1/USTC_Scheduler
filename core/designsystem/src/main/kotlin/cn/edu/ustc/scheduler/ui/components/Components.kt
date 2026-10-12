package cn.edu.ustc.scheduler.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import cn.edu.ustc.scheduler.ui.theme.UstcDimens
import cn.edu.ustc.scheduler.ui.theme.UstcTheme

/**
 * Page skeleton with an iOS-style large title that collapses into a centered small title
 * once it scrolls away. [content] fills a LazyColumn below the title.
 */
@Composable
fun LargeTitleScaffold(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    backLabel: String = "返回",
    content: LazyListScope.() -> Unit,
) {
    val colors = UstcTheme.colors
    val listState = rememberLazyListState()
    val collapsed by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 } }
    val smallTitleAlpha by animateFloatAsState(if (collapsed) 1f else 0f, label = "smallTitle")
    Column(
        modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding(),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(44.dp)
                .padding(horizontal = 8.dp),
        ) {
            if (onBack != null) {
                Text(
                    text = "‹ $backLabel",
                    style = UstcTheme.typography.body,
                    color = colors.accent,
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .clip(RoundedCornerShape(UstcDimens.buttonCorner))
                        .clickable(role = Role.Button, onClick = onBack)
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                )
            }
            Text(
                text = title,
                style = UstcTheme.typography.headline,
                color = colors.label,
                maxLines = 1,
                modifier = Modifier
                    .align(Alignment.Center)
                    .alpha(smallTitleAlpha),
            )
        }
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding(),
        ) {
            item(key = "large-title") {
                Text(
                    text = title,
                    style = UstcTheme.typography.largeTitle,
                    color = colors.label,
                    modifier = Modifier.padding(
                        start = UstcDimens.pageGutter,
                        end = UstcDimens.pageGutter,
                        top = 4.dp,
                        bottom = 12.dp,
                    ),
                )
            }
            content()
            item(key = "bottom-space") { Spacer(Modifier.height(32.dp)) }
        }
    }
}

/**
 * Inset grouped list section: optional small header, rounded surface holding [rows] with
 * hairline separators inset to the text start, and an optional footnote below.
 */
@Composable
fun GroupedSection(
    rows: List<@Composable () -> Unit>,
    modifier: Modifier = Modifier,
    header: String? = null,
    footer: String? = null,
) {
    val colors = UstcTheme.colors
    Column(modifier.padding(horizontal = UstcDimens.pageGutter, vertical = 8.dp)) {
        if (header != null) {
            Text(
                text = header,
                style = UstcTheme.typography.footnote,
                color = colors.secondaryLabel,
                modifier = Modifier.padding(start = 16.dp, bottom = 6.dp),
            )
        }
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(UstcDimens.groupCorner))
                .background(colors.surface),
        ) {
            rows.forEachIndexed { index, row ->
                row()
                if (index < rows.lastIndex) {
                    HorizontalDivider(
                        modifier = Modifier.padding(start = 16.dp),
                        thickness = 0.5.dp,
                        color = colors.separator,
                    )
                }
            }
        }
        if (footer != null) {
            Text(
                text = footer,
                style = UstcTheme.typography.footnote,
                color = colors.secondaryLabel,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp),
            )
        }
    }
}

/** A list row with a title, optional subtitle and a trailing switch; the whole row toggles. */
@Composable
fun ToggleRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    enabled: Boolean = true,
) {
    val colors = UstcTheme.colors
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = UstcDimens.rowMinHeight)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = UstcTheme.typography.body,
                color = if (enabled) colors.label else colors.tertiaryLabel,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Text(subtitle, style = UstcTheme.typography.footnote, color = colors.secondaryLabel)
            }
        }
        // onCheckedChange = null: the row's toggleable handles input and accessibility.
        Switch(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedTrackColor = colors.accent,
                checkedThumbColor = colors.surface,
                checkedBorderColor = colors.accent,
            ),
        )
    }
}

/**
 * A tappable row with a trailing value and chevron that opens another page or runs an action.
 * [valueColor] marks a status value, e.g. warning for "去开启".
 */
@Composable
fun NavigationRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    value: String? = null,
    subtitle: String? = null,
    valueColor: Color? = null,
) {
    val colors = UstcTheme.colors
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = UstcDimens.rowMinHeight)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = UstcTheme.typography.body, color = colors.label)
            if (subtitle != null) {
                Text(subtitle, style = UstcTheme.typography.footnote, color = colors.secondaryLabel)
            }
        }
        if (value != null) {
            Text(
                value, style = UstcTheme.typography.body, color = valueColor ?: colors.secondaryLabel,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 12.dp),
            )
        }
        Text("  ›", style = UstcTheme.typography.body, color = colors.tertiaryLabel)
    }
}

/** A read-only row: title on the left, value on the right, no chevron. */
@Composable
fun InfoRow(title: String, value: String, modifier: Modifier = Modifier) {
    val colors = UstcTheme.colors
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = UstcDimens.rowMinHeight)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = UstcTheme.typography.body, color = colors.label, modifier = Modifier.weight(1f))
        Text(value, style = UstcTheme.typography.body, color = colors.secondaryLabel)
    }
}

/** A row that performs an action, such as "清空列表"; destructive actions use the urgent color. */
@Composable
fun ActionRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    destructive: Boolean = false,
) {
    val colors = UstcTheme.colors
    Text(
        text = title,
        style = UstcTheme.typography.body,
        color = if (destructive) colors.urgent else colors.accent,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = UstcDimens.rowMinHeight)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 11.dp),
    )
}

/** Centered explanation shown when a list has nothing to display. */
@Composable
fun EmptyState(title: String, message: String, modifier: Modifier = Modifier) {
    val colors = UstcTheme.colors
    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(title, style = UstcTheme.typography.headline, color = colors.label, textAlign = TextAlign.Center)
        Text(message, style = UstcTheme.typography.subheadline, color = colors.secondaryLabel, textAlign = TextAlign.Center)
    }
}

@Preview(name = "Grouped list · light", showBackground = true)
@Composable
private fun GroupedListPreview() {
    UstcTheme(darkTheme = false) { SampleList() }
}

@Preview(name = "Grouped list · dark", showBackground = true, backgroundColor = 0xFF000000)
@Composable
private fun GroupedListDarkPreview() {
    UstcTheme(darkTheme = true) { SampleList() }
}

@Composable
private fun SampleList() {
    LargeTitleScaffold(title = "设置", onBack = {}) {
        item {
            GroupedSection(
                header = "数据来源",
                footer = "只处理 QQ、微信实际发出的通知。",
                rows = listOf(
                    { ToggleRow(title = "自动提取通知中的任务", checked = true, onCheckedChange = {}) },
                    { NavigationRow(title = "选择要收集的群", value = "已选 3 个", onClick = {}) },
                    { ActionRow(title = "清空最近出现的群", onClick = {}, destructive = true) },
                ),
            )
        }
        item { EmptyState(title = "还没有内容", message = "收到群通知后会显示在这里。") }
    }
}

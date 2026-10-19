package cn.edu.ustc.scheduler.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cn.edu.ustc.scheduler.ui.theme.UstcDimens
import cn.edu.ustc.scheduler.ui.theme.UstcTheme

/**
 * Page skeleton with an iOS-style large title that collapses into a centered small title
 * once it scrolls away. [content] fills a LazyColumn below the title; on tablets it keeps the
 * same [MaxContentWidth] column as TabPage, and it shrinks above the keyboard.
 *
 * [onBack] shows the Android back arrow; pass [backLabel] only for a text action that ends the
 * page, such as "完成".
 */
@Composable
fun LargeTitleScaffold(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    backLabel: String? = null,
    content: LazyListScope.() -> Unit,
) {
    val colors = UstcTheme.colors
    val listState = rememberLazyListState()
    val collapsed by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 } }
    val smallTitleAlpha by animateFloatAsState(if (collapsed) 1f else 0f, tween(200), label = "smallTitle")
    Column(
        modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding(),
    ) {
        PageHeader(title = title, titleAlpha = smallTitleAlpha, onBack = onBack, backLabel = backLabel)
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // Side margins belong to the list, so a drag beside the column still scrolls it.
            val side = ((maxWidth - MaxContentWidth) / 2).coerceAtLeast(0.dp)
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .navigationBarsPadding()
                    .imePadding(),
                contentPadding = PaddingValues(start = side, end = side),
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
                            bottom = 8.dp,
                        ),
                    )
                }
                content()
                item(key = "bottom-space") { Spacer(Modifier.height(32.dp)) }
            }
        }
    }
}

/**
 * The 48dp bar above a page: back arrow (or a text action such as "完成") on the left, an
 * optional centered [title] and trailing [actions].
 */
@Composable
fun PageHeader(
    title: String?,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    titleAlpha: Float = 1f,
    backLabel: String? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val colors = UstcTheme.colors
    Box(
        modifier
            .fillMaxWidth()
            .height(UstcDimens.rowMinHeight)
            .padding(horizontal = 4.dp),
    ) {
        if (onBack != null) {
            if (backLabel == null) {
                BackButton(onBack, Modifier.align(Alignment.CenterStart))
            } else {
                Text(
                    text = backLabel,
                    style = UstcTheme.typography.body,
                    color = colors.accent,
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .heightIn(min = UstcDimens.rowMinHeight)
                        .clip(RoundedCornerShape(UstcDimens.buttonCorner))
                        .clickable(role = Role.Button, onClick = onBack)
                        .padding(horizontal = 12.dp, vertical = 13.dp),
                )
            }
        }
        if (title != null) {
            Text(
                text = title,
                style = UstcTheme.typography.headline,
                color = colors.label,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 56.dp)
                    .alpha(titleAlpha),
            )
        }
        Row(
            Modifier.align(Alignment.CenterEnd),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            content = actions,
        )
    }
}

/** Android back arrow in a 48dp target, read as "返回". */
@Composable
fun BackButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(UstcDimens.rowMinHeight)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "返回" },
        contentAlignment = Alignment.Center,
    ) {
        Icon(UstcIcons.Back, contentDescription = null, tint = UstcTheme.colors.label)
    }
}

/**
 * Inset grouped list section: optional small header, rounded surface holding [rows] with
 * hairline separators inset to the text start ([dividerInset]), and an optional footnote below.
 * Draws no card when [rows] is empty.
 */
@Composable
fun GroupedSection(
    rows: List<@Composable () -> Unit>,
    modifier: Modifier = Modifier,
    header: String? = null,
    footer: String? = null,
    dividerInset: Dp = UstcDimens.rowPaddingHorizontal,
) {
    val colors = UstcTheme.colors
    Column(modifier.padding(horizontal = UstcDimens.pageGutter, vertical = 12.dp)) {
        if (header != null) {
            Text(
                text = header,
                style = UstcTheme.typography.footnote,
                color = colors.secondaryLabel,
                modifier = Modifier.padding(start = UstcDimens.rowPaddingHorizontal, end = UstcDimens.rowPaddingHorizontal, bottom = 8.dp),
            )
        }
        if (rows.isNotEmpty()) {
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
                            modifier = Modifier.padding(start = dividerInset),
                            thickness = 0.5.dp,
                            color = colors.separator,
                        )
                    }
                }
            }
        }
        if (footer != null) {
            Text(
                text = footer,
                style = UstcTheme.typography.footnote,
                color = colors.secondaryLabel,
                modifier = Modifier.padding(start = UstcDimens.rowPaddingHorizontal, end = UstcDimens.rowPaddingHorizontal, top = 8.dp),
            )
        }
    }
}

private val RowPadding = Modifier.padding(horizontal = UstcDimens.rowPaddingHorizontal, vertical = UstcDimens.rowPaddingVertical)

/**
 * A list row with a title, optional subtitle and a trailing switch; the whole row toggles. The
 * switch takes its colors from the theme, like every other Switch in the app.
 */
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
            .then(RowPadding),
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
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

/** Trailing chevron for rows that open another page; decoration, so not read aloud. */
@Composable
fun RowChevron(modifier: Modifier = Modifier) {
    Icon(UstcIcons.ChevronRight, contentDescription = null, tint = UstcTheme.colors.tertiaryLabel, modifier = modifier.size(18.dp))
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
            .then(RowPadding),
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
        RowChevron(Modifier.padding(start = 8.dp))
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
            .then(RowPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = UstcTheme.typography.body, color = colors.label, modifier = Modifier.weight(1f))
        Text(value, style = UstcTheme.typography.body, color = colors.secondaryLabel)
    }
}

/**
 * A row that performs an action, such as "清空列表"; destructive actions use the urgent color.
 * While [enabled] is false (for example "同步中…") it is gray and ignores taps.
 */
@Composable
fun ActionRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    destructive: Boolean = false,
    enabled: Boolean = true,
) {
    val colors = UstcTheme.colors
    Text(
        text = title,
        style = UstcTheme.typography.body,
        color = when {
            !enabled -> colors.secondaryLabel
            destructive -> colors.urgent
            else -> colors.accent
        },
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = UstcDimens.rowMinHeight)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .then(RowPadding),
    )
}

/**
 * Accent text with a small trailing chevron that opens something, such as "查看全天"; the
 * chevron is drawn, not typed. Compose widens the touch area of small targets to 48dp at the
 * input layer, so [verticalPadding] only sets how much room the link takes in the layout.
 */
@Composable
fun LinkText(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: TextStyle = UstcTheme.typography.footnote,
    color: Color = UstcTheme.colors.accent,
    verticalPadding: Dp = 10.dp,
) {
    Row(
        modifier
            .clip(RoundedCornerShape(6.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = verticalPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = style, color = color)
        Icon(UstcIcons.ChevronRight, contentDescription = null, tint = color, modifier = Modifier.size(14.dp))
    }
}

/** Centered explanation shown when a list has nothing to display; [message] may be blank. */
@Composable
fun EmptyState(title: String, message: String, modifier: Modifier = Modifier) {
    val colors = UstcTheme.colors
    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(title, style = UstcTheme.typography.headline, color = colors.label, textAlign = TextAlign.Center)
        if (message.isNotBlank()) {
            Text(message, style = UstcTheme.typography.subheadline, color = colors.secondaryLabel, textAlign = TextAlign.Center)
        }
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
                    { ToggleRow(title = "只收集勾选的群", checked = false, onCheckedChange = {}) },
                    { NavigationRow(title = "选择要收集的群", value = "已选 3 个", onClick = {}) },
                    { ActionRow(title = "同步中…", onClick = {}, enabled = false) },
                    { ActionRow(title = "清空最近出现的群", onClick = {}, destructive = true) },
                ),
            )
        }
        item { EmptyState(title = "还没有内容", message = "收到群通知后会显示在这里。") }
    }
}

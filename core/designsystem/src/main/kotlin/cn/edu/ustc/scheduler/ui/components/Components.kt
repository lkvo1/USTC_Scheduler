package cn.edu.ustc.scheduler.ui.components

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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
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
 * Skeleton of a page opened from settings: a moss top app bar (back arrow, title, [actions]) that
 * reaches under the status bar, and [content] as a list on the ground. On tablets the list keeps
 * the [MaxContentWidth] column and the margins beside it still scroll it; it shrinks above the
 * keyboard. Pages that end with a text action such as "完成" pass [backLabel] instead of the arrow.
 * [Feedback] messages show as snackbars at the bottom.
 */
@Composable
fun SubpageScaffold(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    backLabel: String? = null,
    actions: @Composable RowScope.() -> Unit = {},
    content: LazyListScope.() -> Unit,
) {
    Column(modifier.fillMaxSize().background(UstcTheme.colors.background)) {
        ShellTopBar(title = title, onBack = onBack, backLabel = backLabel, actions = actions, underStatusBar = true)
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val side = ((maxWidth - MaxContentWidth) / 2).coerceAtLeast(0.dp)
            LazyColumn(
                modifier = Modifier.fillMaxSize().navigationBarsPadding().imePadding(),
                contentPadding = PaddingValues(start = side, end = side, top = 8.dp, bottom = 32.dp),
                content = content,
            )
            FeedbackHost(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().imePadding())
        }
    }
}

/**
 * Material top app bar in the moss shell color: back arrow (read as "返回"), title and trailing
 * [actions]. With [underStatusBar] it paints behind the status bar of an edge-to-edge window.
 * [backLabel] replaces the arrow with a trailing text action that ends the page. A full-screen
 * dialog passes [close] for Material's close icon (read as "关闭") instead of the arrow.
 */
@Composable
fun ShellTopBar(
    title: String?,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    backLabel: String? = null,
    underStatusBar: Boolean = true,
    close: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val colors = UstcTheme.colors
    Row(
        modifier
            .fillMaxWidth()
            .background(colors.shell)
            .then(if (underStatusBar) Modifier.statusBarsPadding() else Modifier)
            .heightIn(min = 64.dp)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when {
            onBack == null || backLabel != null -> Spacer(Modifier.size(12.dp))
            close -> CloseButton(onBack)
            else -> BackButton(onBack)
        }
        Text(
            text = title.orEmpty(),
            style = UstcTheme.typography.titleLarge,
            color = colors.onShell,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(horizontal = 8.dp).semantics { heading() },
        )
        Row(verticalAlignment = Alignment.CenterVertically, content = actions)
        if (onBack != null && backLabel != null) {
            TextButton(onClick = onBack) { Text(backLabel, style = UstcTheme.typography.labelLarge, color = colors.onShell) }
        }
    }
}

/** Kept for pages that draw their own body under the bar (24 小时视图); same as [ShellTopBar]. */
@Composable
fun PageHeader(
    title: String?,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    backLabel: String? = null,
    underStatusBar: Boolean = true,
    actions: @Composable RowScope.() -> Unit = {},
) = ShellTopBar(title, onBack, modifier, backLabel, underStatusBar, actions = actions)

/** Android back arrow in a 48dp target, read as "返回"; [tint] defaults to the text on the moss bar. */
@Composable
fun BackButton(onClick: () -> Unit, modifier: Modifier = Modifier, tint: Color = UstcTheme.colors.onShell) {
    IconButton(onClick = onClick, modifier = modifier.semantics { contentDescription = "返回" }, colors = IconButtonDefaults.iconButtonColors(contentColor = tint)) {
        Icon(UstcIcons.Back, contentDescription = null)
    }
}

/** Material's close icon for full-screen dialogs, in a 48dp target read as "关闭". */
@Composable
fun CloseButton(onClick: () -> Unit, modifier: Modifier = Modifier, tint: Color = UstcTheme.colors.onShell) {
    IconButton(onClick = onClick, modifier = modifier.semantics { contentDescription = "关闭" }, colors = IconButtonDefaults.iconButtonColors(contentColor = tint)) {
        Icon(UstcIcons.Close, contentDescription = null)
    }
}

/**
 * A list section straight on the ground: a heading in the brand green, [rows] separated by the
 * one hairline weight (starting at [dividerInset]), and an optional note below. No card: the
 * heading and the type sizes carry the grouping.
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
    Column(modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        if (header != null) {
            Text(
                text = header,
                style = UstcTheme.typography.titleSmall,
                color = colors.primary,
                modifier = Modifier
                    .padding(start = UstcDimens.rowPaddingHorizontal, end = UstcDimens.rowPaddingHorizontal, top = 20.dp, bottom = 4.dp)
                    .semantics { heading() },
            )
        }
        rows.forEachIndexed { index, row ->
            row()
            if (index < rows.lastIndex) {
                HorizontalDivider(Modifier.padding(start = dividerInset), thickness = UstcDimens.hairline, color = colors.hairline)
            }
        }
        if (footer != null) {
            Text(
                text = footer,
                style = UstcTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(start = UstcDimens.rowPaddingHorizontal, end = UstcDimens.rowPaddingHorizontal, top = 4.dp, bottom = 8.dp),
            )
        }
    }
}

private val RowPadding = Modifier.padding(horizontal = UstcDimens.rowPaddingHorizontal, vertical = UstcDimens.rowPaddingVertical)

/** Headline and optional supporting text of a list item. */
@Composable
private fun RowScope.RowTexts(title: String, subtitle: String?, titleColor: Color) {
    Column(Modifier.weight(1f)) {
        Text(title, style = UstcTheme.typography.bodyLarge, color = titleColor, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (subtitle != null) Text(subtitle, style = UstcTheme.typography.bodyMedium, color = UstcTheme.colors.onSurfaceVariant)
    }
}

/** A list item with a trailing Material switch; the whole row toggles and reads as one switch. */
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
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        RowTexts(title, subtitle, if (enabled) colors.onSurface else colors.disabled)
        // onCheckedChange = null: the row's toggleable handles input and accessibility.
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

/** Trailing arrow for custom rows that open another page; decoration, so not read aloud. */
@Composable
fun RowChevron(modifier: Modifier = Modifier) {
    Icon(UstcIcons.ChevronRight, contentDescription = null, tint = UstcTheme.colors.onSurfaceVariant, modifier = modifier.size(20.dp))
}

/**
 * A list item that opens another page or runs an action, with an optional trailing value.
 * [valueColor] marks a status value. The chevron is decorative; the row is a single button.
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
        RowTexts(title, subtitle, colors.onSurface)
        if (value != null) {
            Text(
                value, style = UstcTheme.typography.bodyMedium, color = valueColor ?: colors.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End,
                modifier = Modifier.padding(start = 16.dp).widthIn(max = 200.dp),
            )
        }
        RowChevron(Modifier.padding(start = 8.dp))
    }
}

/** A read-only list item: title on the left, value on the right. */
@Composable
fun InfoRow(title: String, value: String, modifier: Modifier = Modifier) {
    val colors = UstcTheme.colors
    Row(
        modifier.fillMaxWidth().heightIn(min = UstcDimens.rowMinHeight).then(RowPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = UstcTheme.typography.bodyLarge, color = colors.onSurface, modifier = Modifier.weight(1f))
        Text(value, style = UstcTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
    }
}

/**
 * A list item that performs an action, such as "清空列表", in the brand green; destructive
 * actions use the urgent color. While [enabled] is false (for example "同步中…") it is dimmed
 * and ignores taps.
 */
@Composable
fun ActionRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    destructive: Boolean = false,
    enabled: Boolean = true,
    primary: Boolean = false,
) {
    val colors = UstcTheme.colors
    Box(modifier.fillMaxWidth().heightIn(min = UstcDimens.rowMinHeight).padding(horizontal = 16.dp, vertical = 4.dp),
        contentAlignment = Alignment.CenterStart) {
        Button(onClick = onClick, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = when { destructive -> colors.urgentContainer; primary -> colors.primary; else -> colors.tonal },
                contentColor = when { destructive -> colors.urgent; primary -> colors.onPrimary; else -> colors.onTonal },
            )) { Text(title, style = UstcTheme.typography.labelLarge) }
    }
}

/**
 * A text button in the brand green that opens something, such as "查看全天". It stays slim in
 * the layout ([verticalPadding]); the touch area is still at least 48dp.
 */
@Composable
fun LinkText(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: TextStyle = UstcTheme.typography.labelLarge,
    color: Color = UstcTheme.colors.primary,
    verticalPadding: Dp = 10.dp,
) {
    Text(
        text,
        style = style,
        color = color,
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = verticalPadding, horizontal = 4.dp),
    )
}

/** Centered explanation shown when a list has nothing to display; [message] may be blank. */
@Composable
fun EmptyState(title: String, message: String, modifier: Modifier = Modifier) {
    val colors = UstcTheme.colors
    Column(
        modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(title, style = UstcTheme.typography.titleMedium, color = colors.onSurface, textAlign = TextAlign.Center)
        if (message.isNotBlank()) {
            Text(message, style = UstcTheme.typography.bodyMedium, color = colors.onSurfaceVariant, textAlign = TextAlign.Center)
        }
    }
}

@Preview(name = "Settings list · light", showBackground = true)
@Composable
private fun GroupedListPreview() {
    UstcTheme(darkTheme = false) { SampleList() }
}

@Preview(name = "Settings list · dark", showBackground = true, backgroundColor = 0xFF0F1512)
@Composable
private fun GroupedListDarkPreview() {
    UstcTheme(darkTheme = true) { SampleList() }
}

@Composable
private fun SampleList() {
    SubpageScaffold(title = "收集的群", onBack = {}) {
        item {
            GroupedSection(
                header = "数据来源",
                footer = "只处理 QQ、微信实际发出的通知。",
                rows = listOf(
                    { ToggleRow(title = "自动提取通知中的任务", checked = true, onCheckedChange = {}) },
                    { ToggleRow(title = "只收集勾选的群", subtitle = "没勾选的群不处理也不保存", checked = false, onCheckedChange = {}) },
                    { NavigationRow(title = "选择要收集的群", value = "已选 3 个", onClick = {}) },
                    { ActionRow(title = "同步中…", onClick = {}, enabled = false) },
                    { ActionRow(title = "清空最近出现的群", onClick = {}, destructive = true) },
                ),
            )
        }
        item { Spacer(Modifier.height(8.dp)) }
        item { EmptyState(title = "还没有内容", message = "收到群通知后会显示在这里。") }
    }
}

package cn.edu.ustc.scheduler.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import cn.edu.ustc.scheduler.ui.theme.UstcDimens
import cn.edu.ustc.scheduler.ui.theme.UstcTheme

/** How much a [SurfaceCard] stands out from the ground. */
enum class CardTone {
    /** No container: a block of the page, grouped by its heading and spacing. */
    Plain,
    /** A honey card for something that asks the user to act: setup steps, items to confirm. */
    Notice,
    /** A red-tinted card for something overdue or broken. */
    Alert,
}

/**
 * A block of a page. [CardTone.Plain] (the default) draws no container, so the page is grouped
 * by headings and type size rather than stacked cards; [CardTone.Notice] and [CardTone.Alert] are
 * filled Material cards for the few things that need to stand out. Tappable when [onClick] is set.
 */
@Composable
fun SurfaceCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    tone: CardTone = CardTone.Plain,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = UstcTheme.colors
    val shape = RoundedCornerShape(UstcDimens.cardCorner)
    val container = when (tone) {
        CardTone.Plain -> Modifier
        CardTone.Notice -> Modifier.clip(shape).background(colors.honeyContainer)
        CardTone.Alert -> Modifier.clip(shape).background(colors.urgentContainer)
    }
    val padding = if (tone == CardTone.Plain) PaddingValues(vertical = 4.dp) else PaddingValues(UstcDimens.cardPadding)
    val base = modifier.fillMaxWidth().then(container)
    Column(
        (if (onClick != null) base.clickable(role = Role.Button, onClick = onClick) else base).padding(padding),
        content = content,
    )
}

/**
 * A section heading with an optional note or action on the right. The heading carries its own
 * weight; with [onAction] the [action] is a text button such as "查看全天", without it plain
 * text like "共 5 项".
 */
@Composable
fun CardHeader(
    title: String,
    modifier: Modifier = Modifier,
    action: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val colors = UstcTheme.colors
    Row(modifier.fillMaxWidth().heightIn(min = 40.dp).padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = UstcTheme.typography.titleLarge, color = colors.onSurface, modifier = Modifier.weight(1f).semantics { heading() })
        if (action != null) {
            if (onAction != null) {
                LinkText(action, onClick = onAction, modifier = Modifier.padding(start = 8.dp), verticalPadding = 4.dp)
            } else {
                Text(action, style = UstcTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            }
        }
    }
}

/**
 * Material filled button in the brand green, or a tonal one when [primary] is false. A disabled
 * button (for example while saving) is dimmed and ignores taps.
 */
@Composable
fun PillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = true,
    enabled: Boolean = true,
) {
    val label: @Composable () -> Unit = { Text(text, style = UstcTheme.typography.labelLarge, textAlign = TextAlign.Center) }
    if (primary) {
        Button(onClick = onClick, modifier = modifier.heightIn(min = 44.dp), enabled = enabled) { label() }
    } else {
        FilledTonalButton(onClick = onClick, modifier = modifier.heightIn(min = 44.dp), enabled = enabled) { label() }
    }
}

/**
 * Small tonal button with text or an [icon], for toolbars such as "今天" or the month arrows. An
 * icon-only button needs a [description] for TalkBack.
 */
@Composable
fun CompactButton(
    text: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    description: String? = null,
    enabled: Boolean = true,
) {
    val described = if (description != null) modifier.semantics { contentDescription = description } else modifier
    if (text == null && icon != null) {
        FilledTonalIconButton(onClick = onClick, modifier = described, enabled = enabled) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
        }
    } else {
        FilledTonalButton(
            onClick = onClick,
            modifier = described,
            enabled = enabled,
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            colors = ButtonDefaults.filledTonalButtonColors(),
        ) {
            if (icon != null) Icon(icon, contentDescription = null, modifier = Modifier.padding(end = 6.dp).size(18.dp))
            if (text != null) Text(text, style = UstcTheme.typography.labelLarge)
        }
    }
}

/**
 * Round check box for a task. Unchecked, the ring takes [ringColor] so urgency shows on the
 * control itself (red overdue, amber within a day); checked, it fills with the brand green.
 */
@Composable
fun CheckCircle(
    checked: Boolean,
    onToggle: () -> Unit,
    contentDescription: String,
    modifier: Modifier = Modifier,
    ringColor: Color = UstcTheme.colors.outline,
) {
    val colors = UstcTheme.colors
    Box(
        modifier
            .size(UstcDimens.touchTarget)
            .clip(CircleShape)
            .clickable(role = Role.Checkbox, onClick = onToggle)
            // The description belongs to the clickable node; the drawn ring and check are not read separately.
            .clearAndSetSemantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        val circle = Modifier.size(22.dp).clip(CircleShape)
        if (checked) {
            Box(circle.background(colors.primary), contentAlignment = Alignment.Center) {
                Icon(UstcIcons.Check, contentDescription = null, tint = colors.onPrimary, modifier = Modifier.size(16.dp))
            }
        } else {
            Box(circle.border(2.dp, ringColor, CircleShape))
        }
    }
}

@Preview(name = "Cards · light", showBackground = true, backgroundColor = 0xFFEEF2EC)
@Composable
private fun CardsPreview() {
    UstcTheme(darkTheme = false) { SampleCards() }
}

@Preview(name = "Cards · dark", showBackground = true, backgroundColor = 0xFF0F1512)
@Composable
private fun CardsDarkPreview() {
    UstcTheme(darkTheme = true) { SampleCards() }
}

@Composable
private fun SampleCards() {
    val colors = UstcTheme.colors
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SurfaceCard {
            CardHeader("待办", action = "全部 8 项", onAction = {})
            Row(verticalAlignment = Alignment.CenterVertically) {
                CheckCircle(checked = false, onToggle = {}, contentDescription = "完成任务：线代第 5 次作业", ringColor = colors.urgent)
                Text("线代第 5 次作业", style = UstcTheme.typography.bodyLarge, color = colors.onSurface)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                CheckCircle(checked = true, onToggle = {}, contentDescription = "恢复任务：借书")
                Text("借《数学分析》第二册", style = UstcTheme.typography.bodyLarge, color = colors.onSurfaceVariant)
            }
        }
        SurfaceCard(tone = CardTone.Notice) {
            Text("还差 2 步", style = UstcTheme.typography.titleMedium, color = colors.onHoneyContainer)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton("设置时间", onClick = {}, modifier = Modifier.weight(1f))
            PillButton("不需要", onClick = {}, modifier = Modifier.weight(1f), primary = false)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CompactButton("今天", onClick = {})
            CompactButton(null, onClick = {}, icon = UstcIcons.ChevronLeft, description = "上个月")
            CompactButton(null, onClick = {}, icon = UstcIcons.ChevronRight, description = "下个月")
            PillButton("正在保存…", onClick = {}, enabled = false)
        }
    }
}

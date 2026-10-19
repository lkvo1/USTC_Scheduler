package cn.edu.ustc.scheduler.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import cn.edu.ustc.scheduler.ui.theme.UstcDimens
import cn.edu.ustc.scheduler.ui.theme.UstcTheme

/** A white (dark: elevated gray) rounded card on the page background; tappable when [onClick] is set. */
@Composable
fun SurfaceCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(UstcDimens.cardCorner)
    val base = modifier
        .fillMaxWidth()
        .clip(shape)
        .background(UstcTheme.colors.surface)
    Column(
        (if (onClick != null) base.clickable(role = Role.Button, onClick = onClick) else base).padding(UstcDimens.cardPadding),
        content = content,
    )
}

/**
 * Small gray card title with an optional note or action on the right. With [onAction] the
 * [action] is an accent link such as "查看全天 ›"; without it, plain gray text like "共 5 项".
 */
@Composable
fun CardHeader(
    title: String,
    modifier: Modifier = Modifier,
    action: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val colors = UstcTheme.colors
    Row(modifier.fillMaxWidth().heightIn(min = 26.dp).padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = UstcTheme.typography.footnote, fontWeight = FontWeight.SemiBold, color = colors.secondaryLabel, modifier = Modifier.weight(1f))
        if (action != null) {
            if (onAction != null) {
                // Slim in the layout; the touch area still reaches 48dp (see LinkText).
                LinkText(action, onClick = onAction, modifier = Modifier.padding(start = 8.dp), verticalPadding = 4.dp)
            } else {
                Text(action, style = UstcTheme.typography.footnote, color = colors.secondaryLabel)
            }
        }
    }
}

/**
 * Filled accent button, or a gray one when [primary] is false; 44dp tall. A disabled button
 * (for example while saving) is grayed and ignores taps.
 */
@Composable
fun PillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = true,
    enabled: Boolean = true,
) {
    val colors = UstcTheme.colors
    val background = when {
        !enabled -> colors.fill
        primary -> colors.accent
        else -> colors.fill
    }
    Box(
        modifier
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(UstcDimens.buttonCorner))
            .background(background)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = UstcTheme.typography.subheadline,
            fontWeight = FontWeight.SemiBold,
            color = when {
                !enabled -> colors.secondaryLabel
                primary -> colors.onAccent
                else -> colors.label
            },
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * Small gray button with accent text or an [icon], for toolbars such as "今天" or the month
 * arrows. An icon-only button needs a [description] for TalkBack.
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
    val colors = UstcTheme.colors
    val content = if (enabled) colors.accent else colors.secondaryLabel
    Row(
        modifier
            .heightIn(min = 36.dp)
            .widthIn(min = 36.dp)
            .clip(RoundedCornerShape(UstcDimens.buttonCorner))
            .background(colors.fill)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .then(if (description != null) Modifier.semantics { contentDescription = description } else Modifier)
            .padding(horizontal = if (text != null) 12.dp else 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) Icon(icon, contentDescription = null, tint = content, modifier = Modifier.size(20.dp))
        if (text != null) Text(text, style = UstcTheme.typography.subheadline, color = content)
    }
}

/**
 * Round check box for a task. Unchecked, the ring takes [ringColor] so urgency shows on the
 * control itself (red overdue, orange within a day); checked, it fills with the accent color.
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
            .size(UstcDimens.rowMinHeight)
            .clip(CircleShape)
            .clickable(role = Role.Checkbox, onClick = onToggle)
            // The description belongs to the clickable node; the drawn ring and check are not read separately.
            .clearAndSetSemantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        val circle = Modifier.size(22.dp).clip(CircleShape)
        if (checked) {
            Box(circle.background(colors.accent), contentAlignment = Alignment.Center) {
                Icon(UstcIcons.Check, contentDescription = null, tint = colors.onAccent, modifier = Modifier.size(16.dp))
            }
        } else {
            Box(circle.border(2.dp, ringColor, CircleShape))
        }
    }
}

@Preview(name = "Cards · light", showBackground = true, backgroundColor = 0xFFF2F2F7)
@Composable
private fun CardsPreview() {
    UstcTheme(darkTheme = false) { SampleCards() }
}

@Preview(name = "Cards · dark", showBackground = true, backgroundColor = 0xFF000000)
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
                Text("线代第 5 次作业", style = UstcTheme.typography.subheadline, color = colors.label)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                CheckCircle(checked = false, onToggle = {}, contentDescription = "完成任务：开题报告")
                Text("开题报告初稿", style = UstcTheme.typography.subheadline, color = colors.label)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                CheckCircle(checked = true, onToggle = {}, contentDescription = "恢复任务：借书")
                Text("借《数学分析》第二册", style = UstcTheme.typography.subheadline, color = colors.secondaryLabel)
            }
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

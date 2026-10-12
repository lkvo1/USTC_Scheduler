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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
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
        (if (onClick != null) base.clickable(role = Role.Button, onClick = onClick) else base).padding(14.dp),
        content = content,
    )
}

/** Small gray card title with an optional accent action on the right, such as "查看全天 ›". */
@Composable
fun CardHeader(
    title: String,
    modifier: Modifier = Modifier,
    action: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val colors = UstcTheme.colors
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = UstcTheme.typography.title2, color = colors.label, modifier = Modifier.weight(1f))
        if (action != null) {
            if (onAction != null) TextButton(onClick = onAction, modifier = Modifier.heightIn(min = 48.dp)) { Text(action) }
            else Text(action, style = UstcTheme.typography.footnote, color = colors.secondaryLabel)
        }
    }
}

/** Material filled or tonal action with a minimum 48dp touch target. */
@Composable
fun PillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = true,
) {
    if (primary) {
        Button(onClick = onClick, modifier = modifier.heightIn(min = 48.dp)) { Text(text, textAlign = TextAlign.Center) }
    } else {
        FilledTonalButton(onClick = onClick, modifier = modifier.heightIn(min = 48.dp)) { Text(text, textAlign = TextAlign.Center) }
    }
}

/**
 * Material checkbox for a task. Unchecked, it takes [ringColor] so urgency shows on the
 * control itself (red overdue, orange within a day); checked, it fills with the accent color.
 */
@Composable
fun CheckCircle(
    checked: Boolean,
    onToggle: () -> Unit,
    contentDescription: String,
    modifier: Modifier = Modifier,
    ringColor: Color = UstcTheme.colors.tertiaryLabel,
) {
    val colors = UstcTheme.colors
    Checkbox(
        checked = checked,
        onCheckedChange = { onToggle() },
        modifier = modifier.size(48.dp).semantics { this.contentDescription = contentDescription },
        colors = CheckboxDefaults.colors(checkedColor = colors.accent, uncheckedColor = ringColor, checkmarkColor = colors.onAccent),
    )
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
                CheckCircle(checked = true, onToggle = {}, contentDescription = "恢复任务：借书")
                Text("借《数学分析》第二册", style = UstcTheme.typography.subheadline, color = colors.tertiaryLabel)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton("设置时间", onClick = {}, modifier = Modifier.weight(1f))
            PillButton("不需要", onClick = {}, modifier = Modifier.weight(1f), primary = false)
        }
    }
}

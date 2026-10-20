package cn.edu.ustc.scheduler.feature.schedule

import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import cn.edu.ustc.scheduler.ui.components.FloatingAddButton
import cn.edu.ustc.scheduler.ui.theme.UstcDimens
import cn.edu.ustc.scheduler.ui.theme.UstcTheme

/**
 * The page's one floating action: the honey add button, which opens a Material bottom sheet with
 * "记录任务", "记录重复任务" and "粘贴通知". A sheet rather than a dialog, since choosing what to add
 * needs no interruption. The device UI checks tap "添加任务" and then the texts "记录任务" and
 * "记录重复任务"; keep them.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddButton(actions: TaskActions, modifier: Modifier = Modifier) {
    var open by sheetOpen
    FloatingAddButton(onClick = { open = true }, modifier = modifier)
    if (open) {
        val colors = UstcTheme.colors
        ModalBottomSheet(onDismissRequest = { open = false }, containerColor = colors.surfaceHigh, contentColor = colors.onSurface) {
            // The sheet has its own window: let its surface show under the navigation bar, without the system scrim.
            val view = LocalView.current
            SideEffect {
                (view.parent as? DialogWindowProvider)?.window?.let { window ->
                    window.navigationBarColor = android.graphics.Color.TRANSPARENT
                    if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
                }
            }
            Text(
                "添加",
                style = UstcTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = 24.dp).padding(bottom = 8.dp).semantics { heading() },
            )
            SheetItem("记录任务") {
                open = false
                actions.record()
            }
            SheetItem("记录重复任务") {
                open = false
                actions.recordRepeating()
            }
            SheetItem("粘贴通知") {
                open = false
                actions.paste()
            }
            Spacer(Modifier.navigationBarsPadding().height(16.dp))
        }
    }
}

/**
 * Kept outside the page: MainActivity rebuilds the whole page on every task change (a reminder
 * reschedule right after launch is one), and an open sheet must survive that, as the old dialog did.
 */
private val sheetOpen = mutableStateOf(false)

/** One choice in the sheet; the text alone, so the node reads exactly as the label. */
@Composable
private fun SheetItem(text: String, onClick: () -> Unit) {
    Text(
        text,
        style = UstcTheme.typography.bodyLarge,
        color = UstcTheme.colors.onSurface,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = UstcDimens.rowMinHeight)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 16.dp),
    )
}

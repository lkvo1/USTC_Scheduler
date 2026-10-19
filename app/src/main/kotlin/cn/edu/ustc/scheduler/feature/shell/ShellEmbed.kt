package cn.edu.ustc.scheduler.feature.shell

import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cn.edu.ustc.scheduler.R
import cn.edu.ustc.scheduler.ui.components.FeedbackHost
import cn.edu.ustc.scheduler.ui.components.UstcIcons
import cn.edu.ustc.scheduler.ui.theme.UstcTheme
import java.util.function.IntConsumer

/**
 * MainActivity's navigation: a Material navigation bar under the page on phones, a moss
 * navigation rail beside it from 600dp. The device UI checks find the tabs by their
 * descriptions ("今天", "日程", …); keep them.
 */
object ShellEmbed {
    /** Width from which the rail replaces the bottom bar (Material's medium window class). */
    const val RAIL_WIDTH_DP = 600

    private val TITLES = listOf("今天", "日程", "收件箱", "设置")
    private val ICONS = listOf(R.drawable.ic_tab_today, R.drawable.ic_tab_schedule, R.drawable.ic_tab_inbox, R.drawable.ic_tab_settings)

    @JvmStatic
    fun navigation(activity: ComponentActivity, selected: Int, wide: Boolean, onSelect: IntConsumer): View = ComposeView(activity).apply {
        setContent { UstcTheme { if (wide) Rail(selected, onSelect::accept) else Bar(selected, onSelect::accept) } }
    }

    /** Snackbars for MainActivity, lifted above the bar and the add button by [bottomDp]. */
    @JvmStatic
    fun feedback(activity: ComponentActivity, bottomDp: Int): View = ComposeView(activity).apply {
        setContent { UstcTheme { Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.BottomCenter) { FeedbackHost(Modifier.padding(bottom = bottomDp.dp)) } } }
    }

    @Composable
    private fun Bar(selected: Int, onSelect: (Int) -> Unit) {
        val colors = UstcTheme.colors
        // The window does not draw behind the system bars, so the bar adds no inset padding itself.
        NavigationBar(containerColor = colors.surface, contentColor = colors.onSurfaceVariant, windowInsets = WindowInsets(0)) {
            TITLES.forEachIndexed { index, title ->
                NavigationBarItem(
                    selected = index == selected,
                    onClick = { if (index != selected) onSelect(index) },
                    icon = { Icon(painterResource(ICONS[index]), contentDescription = null, modifier = Modifier.size(24.dp)) },
                    label = { Text(title, style = UstcTheme.typography.labelMedium) },
                    modifier = Modifier.semantics { contentDescription = title },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = colors.onTonal,
                        selectedTextColor = colors.onSurface,
                        indicatorColor = colors.tonal,
                        unselectedIconColor = colors.onSurfaceVariant,
                        unselectedTextColor = colors.onSurfaceVariant,
                    ),
                )
            }
        }
    }

    @Composable
    private fun Rail(selected: Int, onSelect: (Int) -> Unit) {
        val colors = UstcTheme.colors
        NavigationRail(
            containerColor = colors.shell,
            contentColor = colors.onShellVariant,
            windowInsets = WindowInsets(0),
            header = {
                Icon(UstcIcons.Shell, contentDescription = null, tint = colors.onShellAccent, modifier = Modifier.padding(top = 20.dp, bottom = 12.dp).size(RailMark))
            },
        ) {
            TITLES.forEachIndexed { index, title ->
                NavigationRailItem(
                    selected = index == selected,
                    onClick = { if (index != selected) onSelect(index) },
                    icon = { Icon(painterResource(ICONS[index]), contentDescription = null, modifier = Modifier.size(24.dp)) },
                    label = { Text(title, style = UstcTheme.typography.labelMedium) },
                    modifier = Modifier.padding(vertical = 4.dp).semantics { contentDescription = title },
                    colors = NavigationRailItemDefaults.colors(
                        selectedIconColor = colors.onShell,
                        selectedTextColor = colors.onShell,
                        indicatorColor = colors.shellIndicator,
                        unselectedIconColor = colors.onShellVariant,
                        unselectedTextColor = colors.onShellVariant,
                    ),
                )
            }
        }
    }

    private val RailMark: Dp = 32.dp
}

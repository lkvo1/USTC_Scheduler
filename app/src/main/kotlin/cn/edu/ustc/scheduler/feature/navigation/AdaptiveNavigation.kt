package cn.edu.ustc.scheduler.feature.navigation

import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import cn.edu.ustc.scheduler.R
import cn.edu.ustc.scheduler.ui.theme.UstcTheme

fun interface NavigationSelection {
    fun select(index: Int)
}

/** MainActivity owns selection and window insets; this bridge only draws Material navigation. */
object AdaptiveNavigation {
    @JvmStatic
    fun create(activity: ComponentActivity, selected: Int, rail: Boolean, onSelect: NavigationSelection): View =
        ComposeView(activity).apply {
            setContent { UstcTheme { AdaptiveNavigationContent(selected, rail, onSelect) } }
        }
}

private val titles = listOf("今天", "日程", "收件箱", "设置")
private val icons = listOf(R.drawable.ic_tab_today, R.drawable.ic_tab_schedule, R.drawable.ic_tab_inbox, R.drawable.ic_tab_settings)

@Composable
private fun DestinationIcon(index: Int) {
    Icon(painterResource(icons[index]), contentDescription = null, modifier = Modifier.size(24.dp))
}

@Composable
fun AdaptiveNavigationContent(selected: Int, rail: Boolean, onSelect: NavigationSelection) {
    val colors = UstcTheme.colors
    // The View parent applies and consumes system/IME insets, so Material must not add them again.
    val insets = WindowInsets(0, 0, 0, 0)
    if (rail) {
        NavigationRail(
            modifier = Modifier.width(96.dp).fillMaxHeight(),
            containerColor = colors.header,
            windowInsets = insets,
        ) {
            Spacer(Modifier.height(24.dp))
            titles.forEachIndexed { index, title ->
                NavigationRailItem(
                    selected = selected == index,
                    onClick = { onSelect.select(index) },
                    icon = { DestinationIcon(index) },
                    label = { Text(title, maxLines = 1) },
                    modifier = Modifier.semantics { contentDescription = title },
                    colors = NavigationRailItemDefaults.colors(
                        selectedIconColor = colors.onAccentContainer,
                        selectedTextColor = colors.label,
                        indicatorColor = colors.accentContainer,
                        unselectedIconColor = colors.secondaryLabel,
                        unselectedTextColor = colors.secondaryLabel,
                    ),
                )
            }
        }
    } else {
        NavigationBar(
            modifier = Modifier.fillMaxWidth(),
            containerColor = colors.header,
            tonalElevation = 0.dp,
            windowInsets = insets,
        ) {
            titles.forEachIndexed { index, title ->
                NavigationBarItem(
                    selected = selected == index,
                    onClick = { onSelect.select(index) },
                    icon = { DestinationIcon(index) },
                    label = { Text(title, maxLines = 1) },
                    modifier = Modifier.semantics { contentDescription = title },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = colors.onAccentContainer,
                        selectedTextColor = colors.label,
                        indicatorColor = colors.accentContainer,
                        unselectedIconColor = colors.secondaryLabel,
                        unselectedTextColor = colors.secondaryLabel,
                    ),
                )
            }
        }
    }
}

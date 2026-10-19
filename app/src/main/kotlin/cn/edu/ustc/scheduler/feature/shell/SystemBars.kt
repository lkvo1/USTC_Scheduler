package cn.edu.ustc.scheduler.feature.shell

import android.content.res.Configuration
import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge

/**
 * Edge to edge for the pages under a moss top bar: light status bar icons in both themes, and a
 * transparent navigation bar whose icons follow the theme. Naming the theme (rather than "auto")
 * also turns off the system's contrast scrim, so the page's own ground shows under the bar.
 */
fun ComponentActivity.enableShellEdgeToEdge() {
    val dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    enableEdgeToEdge(
        statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        navigationBarStyle = if (dark) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
    )
}

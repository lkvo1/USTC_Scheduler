package cn.edu.ustc.scheduler.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import cn.edu.ustc.scheduler.designsystem.R

/**
 * The few drawn icons the pages need, in one stroke weight, instead of text glyphs.
 * The drawables (res/drawable/ustc_ic_*) are shared with View code, so both draw the same shapes.
 */
object UstcIcons {
    val Back: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.ustc_ic_back)
    val ChevronRight: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.ustc_ic_chevron_right)
    val ChevronLeft: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.ustc_ic_chevron_left)
    val Check: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.ustc_ic_check)
    val Add: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.ustc_ic_add)
    /** Closes a full-screen dialog without saving. */
    val Close: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.ustc_ic_close)
    /** The time picker's switch between typing the time ([Keyboard]) and the dial ([Clock]). */
    val Keyboard: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.ustc_ic_keyboard)
    val Clock: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.ustc_ic_clock)
    /** The spiral of the app icon, drawn as a line for the moss header. */
    val Shell: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.ustc_ic_shell_mark)
}

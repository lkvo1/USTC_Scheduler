package cn.edu.ustc.scheduler.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import cn.edu.ustc.scheduler.designsystem.R

/**
 * The few drawn icons the pages need, in place of text glyphs such as "‹", "›", "✓" and "+".
 * The drawables (res/drawable/ustc_ic_*) are shared with View code, so both draw the same shapes.
 */
object UstcIcons {
    val Back: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.ustc_ic_back)
    val ChevronRight: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.ustc_ic_chevron_right)
    val ChevronLeft: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.ustc_ic_chevron_left)
    val Check: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.ustc_ic_check)
    val Add: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.ustc_ic_add)
}

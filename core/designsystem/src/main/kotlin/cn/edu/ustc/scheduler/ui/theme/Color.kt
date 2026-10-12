package cn.edu.ustc.scheduler.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/** Semantic colors for the blue timeline identity, with paired light and dark roles. */
@Immutable
data class UstcColors(
    val background: Color,
    val surface: Color,
    val surfaceElevated: Color,
    val label: Color,
    val secondaryLabel: Color,
    val tertiaryLabel: Color,
    val separator: Color,
    val accent: Color,
    val onAccent: Color,
    val urgent: Color,
    val warning: Color,
    val header: Color,
    val accentContainer: Color,
    val onAccentContainer: Color,
    val isDark: Boolean,
)

val LightUstcColors = UstcColors(
    background = Color(0xFFEDF2FA),
    surface = Color(0xFFF8FAFF),
    surfaceElevated = Color(0xFFE4EAFA),
    label = Color(0xFF253348),
    secondaryLabel = Color(0xFF59677D),
    tertiaryLabel = Color(0xFF63718A),
    separator = Color(0xFFC6D1E3),
    accent = Color(0xFF4460BF),
    onAccent = Color(0xFFFFFFFF),
    urgent = Color(0xFFA23724),
    warning = Color(0xFF835313),
    header = Color(0xFFE1E9FA),
    accentContainer = Color(0xFFD3E0FF),
    onAccentContainer = Color(0xFF263C70),
    isDark = false,
)

val DarkUstcColors = UstcColors(
    background = Color(0xFF111824),
    surface = Color(0xFF192338),
    surfaceElevated = Color(0xFF25324A),
    label = Color(0xFFE4EAF6),
    secondaryLabel = Color(0xFFB3BFD4),
    tertiaryLabel = Color(0xFF9DAEC9),
    separator = Color(0xFF42516A),
    accent = Color(0xFFAFC2FF),
    onAccent = Color(0xFF122D75),
    urgent = Color(0xFFFFB4A6),
    warning = Color(0xFFF2C078),
    header = Color(0xFF1D2A46),
    accentContainer = Color(0xFF304779),
    onAccentContainer = Color(0xFFDBE5FF),
    isDark = true,
)

internal val LocalUstcColors = staticCompositionLocalOf { LightUstcColors }

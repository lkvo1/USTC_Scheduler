package cn.edu.ustc.scheduler.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Material 3 type roles in sp, so text follows the system font scale. Sizes sit a step above
 * Material's Latin defaults where Chinese needs it (body 17 / 15 / 13): Han characters are dense
 * and read small at 14sp. The face is the system sans (Roboto with Noto Sans CJK or the vendor
 * CJK face). [numerals] is for times and dates in columns, with tabular figures.
 */
@Immutable
data class UstcTypography(
    /** The Today header's date. */
    val displaySmall: TextStyle = TextStyle(fontSize = 34.sp, lineHeight = 42.sp, fontWeight = FontWeight.Bold),
    val headlineLarge: TextStyle = TextStyle(fontSize = 30.sp, lineHeight = 38.sp, fontWeight = FontWeight.Bold),
    val headlineMedium: TextStyle = TextStyle(fontSize = 26.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold),
    /** Dialog titles. */
    val headlineSmall: TextStyle = TextStyle(fontSize = 22.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold),
    /** Section headings and top app bar titles. */
    val titleLarge: TextStyle = TextStyle(fontSize = 21.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold),
    /** Emphasized list text. */
    val titleMedium: TextStyle = TextStyle(fontSize = 17.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold),
    val titleSmall: TextStyle = TextStyle(fontSize = 15.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
    val bodyLarge: TextStyle = TextStyle(fontSize = 17.sp, lineHeight = 24.sp),
    val bodyMedium: TextStyle = TextStyle(fontSize = 15.sp, lineHeight = 22.sp),
    val bodySmall: TextStyle = TextStyle(fontSize = 13.sp, lineHeight = 18.sp),
    /** Buttons. */
    val labelLarge: TextStyle = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
    val labelMedium: TextStyle = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium),
    val labelSmall: TextStyle = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
    /** Times in a column ("09:45"): tabular figures so the digits line up. */
    val numerals: TextStyle = TextStyle(fontSize = 15.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
)

internal val LocalUstcTypography = staticCompositionLocalOf { UstcTypography() }

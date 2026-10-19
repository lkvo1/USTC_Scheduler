package cn.edu.ustc.scheduler.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** Spacing (multiples of 4), sizes and radii shared by every screen. */
object UstcDimens {
    /** Side margin on phones; [pageGutterWide] from 600dp up. */
    val pageGutter = 16.dp
    val pageGutterWide = 24.dp
    /** Android's minimum touch target. */
    val touchTarget = 48.dp
    /** Material's one-line list item; rows are never shorter. */
    val rowMinHeight = 56.dp
    val rowPaddingHorizontal = 16.dp
    val rowPaddingVertical = 12.dp
    val cardPadding = 16.dp
    /** Space above a section heading; the space below it is 8dp. */
    val sectionGap = 28.dp
    val cardCorner = 16.dp
    val fieldCorner = 8.dp
    /** The single line weight used for separators, ticks and strike-through. */
    val hairline = 1.dp
}

@Composable
fun UstcTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colors = if (darkTheme) DarkUstcColors else LightUstcColors
    val typography = UstcTypography()
    CompositionLocalProvider(
        LocalUstcColors provides colors,
        LocalUstcTypography provides typography,
    ) {
        MaterialTheme(
            colorScheme = colors.materialScheme(),
            typography = typography.material(),
            shapes = Shapes(
                extraSmall = RoundedCornerShape(UstcDimens.fieldCorner),
                small = RoundedCornerShape(8.dp),
                medium = RoundedCornerShape(12.dp),
                large = RoundedCornerShape(UstcDimens.cardCorner),
                extraLarge = RoundedCornerShape(28.dp),
            ),
            content = content,
        )
    }
}

/**
 * Every Material color role from the shell palette, so no component falls back to the baseline
 * purple scheme. Elevation is tonal (surfaceContainer levels), never a tint overlay.
 */
private fun UstcColors.materialScheme(): ColorScheme {
    val base = if (isDark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = primary, onPrimary = onPrimary,
        primaryContainer = tonal, onPrimaryContainer = onTonal,
        inversePrimary = if (isDark) LightUstcColors.primary else DarkUstcColors.primary,
        secondary = primary, onSecondary = onPrimary,
        secondaryContainer = tonal, onSecondaryContainer = onTonal,
        tertiary = honey, onTertiary = onHoney,
        tertiaryContainer = honeyContainer, onTertiaryContainer = onHoneyContainer,
        background = background, onBackground = onSurface,
        surface = surface, onSurface = onSurface,
        surfaceVariant = tonal, onSurfaceVariant = onSurfaceVariant,
        surfaceTint = Color.Transparent,
        inverseSurface = if (isDark) LightUstcColors.onSurface else DarkUstcColors.surfaceHigh,
        inverseOnSurface = if (isDark) LightUstcColors.background else DarkUstcColors.onSurface,
        error = urgent, onError = if (isDark) Color(0xFF690005) else Color.White,
        errorContainer = urgentContainer, onErrorContainer = onSurface,
        outline = outline, outlineVariant = hairline,
        scrim = Color.Black,
        surfaceBright = surfaceHigh, surfaceDim = background,
        surfaceContainerLowest = surface, surfaceContainerLow = surface, surfaceContainer = surface,
        surfaceContainerHigh = surfaceHigh, surfaceContainerHighest = tonal,
    )
}

private fun UstcTypography.material() = Typography(
    displaySmall = displaySmall,
    headlineLarge = headlineLarge,
    headlineMedium = headlineMedium,
    headlineSmall = headlineSmall,
    titleLarge = titleLarge,
    titleMedium = titleMedium,
    titleSmall = titleSmall,
    bodyLarge = bodyLarge,
    bodyMedium = bodyMedium,
    bodySmall = bodySmall,
    labelLarge = labelLarge,
    labelMedium = labelMedium,
    labelSmall = labelSmall,
)

/** Access point mirroring MaterialTheme: `UstcTheme.colors.primary`. */
object UstcTheme {
    val colors: UstcColors
        @Composable @ReadOnlyComposable get() = LocalUstcColors.current
    val typography: UstcTypography
        @Composable @ReadOnlyComposable get() = LocalUstcTypography.current
}

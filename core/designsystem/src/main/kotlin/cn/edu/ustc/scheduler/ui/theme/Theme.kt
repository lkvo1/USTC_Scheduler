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
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** Spacing (multiples of 4) and corner radii shared by every screen. */
object UstcDimens {
    val pageGutter = 16.dp
    /** Android's minimum touch target; list rows are never shorter. */
    val rowMinHeight = 48.dp
    val rowPaddingHorizontal = 16.dp
    val rowPaddingVertical = 12.dp
    val cardPadding = 16.dp
    val groupCorner = 12.dp
    val cardCorner = 16.dp
    val buttonCorner = 10.dp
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
                extraSmall = RoundedCornerShape(8.dp),
                small = RoundedCornerShape(UstcDimens.buttonCorner),
                medium = RoundedCornerShape(UstcDimens.groupCorner),
                large = RoundedCornerShape(UstcDimens.cardCorner),
                // Dialogs: the same radius as the View dialogs and the large cards.
                extraLarge = RoundedCornerShape(UstcDimens.cardCorner),
            ),
            content = content,
        )
    }
}

/**
 * Every Material color role, so no component falls back to the baseline purple scheme: dialogs
 * use surfaceContainerHigh, switch tracks surfaceContainerHighest, sliders secondaryContainer.
 */
private fun UstcColors.materialScheme(): ColorScheme {
    val base = if (isDark) darkColorScheme() else lightColorScheme()
    val accentTint = accent.copy(alpha = 0.16f).compositeOver(surface)
    val neutral = fillStrong.compositeOver(surface)
    return base.copy(
        primary = accent, onPrimary = onAccent,
        primaryContainer = accentTint, onPrimaryContainer = label,
        inversePrimary = if (isDark) LightUstcColors.accent else DarkUstcColors.accent,
        secondary = accent, onSecondary = onAccent,
        secondaryContainer = neutral, onSecondaryContainer = label,
        tertiary = accent, onTertiary = onAccent,
        tertiaryContainer = accentTint, onTertiaryContainer = label,
        background = background, onBackground = label,
        surface = surface, onSurface = label,
        surfaceVariant = fill.compositeOver(surface), onSurfaceVariant = secondaryLabel,
        // No tonal tint: elevation shows through surfaceElevated, as in the rest of the app.
        surfaceTint = Color.Transparent,
        inverseSurface = if (isDark) LightUstcColors.background else DarkUstcColors.surfaceElevated,
        inverseOnSurface = if (isDark) LightUstcColors.label else DarkUstcColors.label,
        error = urgent, onError = onAccent,
        errorContainer = urgent.copy(alpha = 0.12f).compositeOver(surface), onErrorContainer = label,
        outline = outline, outlineVariant = separator,
        scrim = Color.Black,
        surfaceBright = surfaceElevated, surfaceDim = background,
        surfaceContainerLowest = surface, surfaceContainerLow = surface, surfaceContainer = surface,
        surfaceContainerHigh = surfaceElevated, surfaceContainerHighest = neutral,
    )
}

/** Material's text roles on the iOS ramp; dialog titles use headlineSmall, buttons labelLarge. */
private fun UstcTypography.material() = Typography(
    headlineLarge = largeTitle,
    headlineMedium = title2,
    headlineSmall = title3,
    titleLarge = title2,
    titleMedium = headline,
    titleSmall = subheadline.copy(fontWeight = FontWeight.SemiBold),
    bodyLarge = body,
    bodyMedium = subheadline,
    bodySmall = footnote,
    labelLarge = subheadline.copy(fontWeight = FontWeight.SemiBold),
    labelMedium = footnote,
    labelSmall = caption,
)

/** Access point mirroring MaterialTheme: `UstcTheme.colors.accent`. */
object UstcTheme {
    val colors: UstcColors
        @Composable @ReadOnlyComposable get() = LocalUstcColors.current
    val typography: UstcTypography
        @Composable @ReadOnlyComposable get() = LocalUstcTypography.current
}

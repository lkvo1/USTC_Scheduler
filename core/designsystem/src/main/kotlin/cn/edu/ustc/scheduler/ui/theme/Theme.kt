package cn.edu.ustc.scheduler.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.unit.dp

/** Spacing (multiples of 4) and corner radii shared by every screen. */
object UstcDimens {
    val pageGutter = 24.dp
    val rowMinHeight = 48.dp
    val groupCorner = 12.dp
    val cardCorner = 16.dp
    val buttonCorner = 24.dp
}

@Composable
fun UstcTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colors = if (darkTheme) DarkUstcColors else LightUstcColors
    val typography = UstcTypography()
    // Material components (Switch, ripple, dialogs) pick up the same palette.
    val scheme = if (darkTheme) {
        darkColorScheme(
            primary = colors.accent, onPrimary = colors.onAccent,
            primaryContainer = colors.accentContainer, onPrimaryContainer = colors.onAccentContainer,
            secondary = colors.accent, onSecondary = colors.onAccent,
            secondaryContainer = colors.accentContainer, onSecondaryContainer = colors.onAccentContainer,
            surfaceContainer = colors.surfaceElevated, surfaceContainerHigh = colors.header,
            outlineVariant = colors.separator,
            background = colors.background, onBackground = colors.label,
            surface = colors.surface, onSurface = colors.label,
            surfaceVariant = colors.surfaceElevated, onSurfaceVariant = colors.secondaryLabel,
            outline = colors.tertiaryLabel, error = colors.urgent,
        )
    } else {
        lightColorScheme(
            primary = colors.accent, onPrimary = colors.onAccent,
            primaryContainer = colors.accentContainer, onPrimaryContainer = colors.onAccentContainer,
            secondary = colors.accent, onSecondary = colors.onAccent,
            secondaryContainer = colors.accentContainer, onSecondaryContainer = colors.onAccentContainer,
            surfaceContainer = colors.surfaceElevated, surfaceContainerHigh = colors.header,
            outlineVariant = colors.separator,
            background = colors.background, onBackground = colors.label,
            surface = colors.surface, onSurface = colors.label,
            surfaceVariant = colors.surfaceElevated, onSurfaceVariant = colors.secondaryLabel,
            outline = colors.tertiaryLabel, error = colors.urgent,
        )
    }
    CompositionLocalProvider(
        LocalUstcColors provides colors,
        LocalUstcTypography provides typography,
    ) {
        MaterialTheme(
            colorScheme = scheme,
            typography = Typography(
                headlineLarge = typography.largeTitle,
                headlineMedium = typography.largeTitle,
                headlineSmall = typography.title2,
                titleLarge = typography.title2,
                titleMedium = typography.headline,
                bodyLarge = typography.body,
                bodyMedium = typography.subheadline,
                bodySmall = typography.footnote,
                titleSmall = typography.subheadline,
                labelLarge = typography.subheadline,
                labelMedium = typography.footnote,
                labelSmall = typography.caption,
            ),
            content = content,
        )
    }
}

/** Access point mirroring MaterialTheme: `UstcTheme.colors.accent`. */
object UstcTheme {
    val colors: UstcColors
        @Composable @ReadOnlyComposable get() = LocalUstcColors.current
    val typography: UstcTypography
        @Composable @ReadOnlyComposable get() = LocalUstcTypography.current
}

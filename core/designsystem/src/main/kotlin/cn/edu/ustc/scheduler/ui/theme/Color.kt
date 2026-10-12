package cn.edu.ustc.scheduler.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * Semantic colors modeled on the iOS system palette; see docs/modules/ui-design.md. There is no
 * separate "done" green: completed items use the accent check and faded text, so the brand green
 * keeps a single meaning.
 */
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
    val isDark: Boolean,
)

val LightUstcColors = UstcColors(
    background = Color(0xFFF2F2F7),
    surface = Color(0xFFFFFFFF),
    surfaceElevated = Color(0xFFFFFFFF),
    label = Color(0xFF000000),
    secondaryLabel = Color(0x993C3C43),
    tertiaryLabel = Color(0x4D3C3C43),
    separator = Color(0x4A3C3C43),
    accent = Color(0xFF176B57),
    onAccent = Color(0xFFFFFFFF),
    urgent = Color(0xFFFF3B30),
    warning = Color(0xFFFF9500),
    isDark = false,
)

val DarkUstcColors = UstcColors(
    background = Color(0xFF000000),
    surface = Color(0xFF1C1C1E),
    surfaceElevated = Color(0xFF2C2C2E),
    label = Color(0xFFFFFFFF),
    secondaryLabel = Color(0x99EBEBF5),
    tertiaryLabel = Color(0x4DEBEBF5),
    separator = Color(0x99545458),
    accent = Color(0xFF3FB896),
    onAccent = Color(0xFF000000),
    urgent = Color(0xFFFF453A),
    warning = Color(0xFFFF9F0A),
    isDark = true,
)

internal val LocalUstcColors = staticCompositionLocalOf { LightUstcColors }

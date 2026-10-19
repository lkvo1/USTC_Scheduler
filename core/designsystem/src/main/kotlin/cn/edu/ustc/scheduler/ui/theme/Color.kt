package cn.edu.ustc.scheduler.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * Semantic colors modeled on the iOS system palette; see docs/modules/ui-design.md. There is no
 * separate "done" green: completed items use the accent check and faded text, so the brand green
 * keeps a single meaning.
 *
 * Text colors meet WCAG AA on both page and card backgrounds: label and secondaryLabel at 4.5:1,
 * outline (control edges, unchecked rings) at 3:1. tertiaryLabel is below that and is only for
 * disabled controls and decoration such as row chevrons, never for text someone needs to read.
 * urgent and warning use the iOS increased-contrast colors where the standard ones fall short:
 * in light mode red and orange (#FF3B30, #FF9500 are 3.6:1 and 2.2:1 as text on white), in dark
 * mode red (#FF453A is 4.1:1 on the dialog surface #2C2C2E).
 *
 * res/values(-night)/colors.xml in :app mirrors some of these for the View theme; a unit test
 * there keeps the two in step.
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
    /** Edges of controls that must stay visible: text field borders, unchecked rings and switches. */
    val outline: Color,
    /** Gray fill behind secondary buttons, chips and the segmented-control track. */
    val fill: Color,
    /** Off track of a switch: a step darker than [fill]. */
    val fillStrong: Color,
    /** The selected segment of a segmented control. */
    val controlThumb: Color,
    val accent: Color,
    /** Text and icons on any colored fill: accent, urgent, warning. */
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
    secondaryLabel = Color(0xBF3C3C43),
    tertiaryLabel = Color(0x4D3C3C43),
    separator = Color(0x4A3C3C43),
    outline = Color(0x993C3C43),
    fill = Color(0x1F767680),
    fillStrong = Color(0x29787880),
    controlThumb = Color(0xFFFFFFFF),
    accent = Color(0xFF176B57),
    onAccent = Color(0xFFFFFFFF),
    urgent = Color(0xFFD70015),
    warning = Color(0xFFC93400),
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
    outline = Color(0x73EBEBF5),
    fill = Color(0x3D767680),
    fillStrong = Color(0x52787880),
    controlThumb = Color(0xFF636366),
    accent = Color(0xFF3FB896),
    onAccent = Color(0xFF000000),
    urgent = Color(0xFFFF6961),
    warning = Color(0xFFFF9F0A),
    isDark = true,
)

internal val LocalUstcColors = staticCompositionLocalOf { LightUstcColors }

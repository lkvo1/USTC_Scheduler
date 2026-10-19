package cn.edu.ustc.scheduler.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * The snail-shell palette; see DESIGN.md and docs/modules/ui-design.md.
 *
 * - Moss [shell] owns the top region of every page and the tablet navigation rail.
 * - The ground is a pale lichen green (moss black in the dark), and lists sit straight on it.
 * - Honey marks only "now" (the shell lip on the timeline) and the one primary action, the add button.
 * - [primary] (the brand green) is for controls: switches, selection, buttons and links.
 *
 * Every text color reaches 4.5:1 on [background], [surface] and [surfaceHigh]; [outline] and
 * [honey] reach 3:1 as control edges and graphics. [disabled] and [growth] are below that and
 * never carry text someone needs to read. ThemeColorsTest in :app checks these ratios, and
 * res/values(-night)/colors.xml there mirrors the colors the View theme needs.
 */
@Immutable
data class UstcColors(
    val background: Color,
    /** Text fields, sheets and the bottom navigation bar. */
    val surface: Color,
    /** Dialogs and menus. */
    val surfaceHigh: Color,
    val onSurface: Color,
    val onSurfaceVariant: Color,
    /** Disabled controls and decoration only; never readable text. */
    val disabled: Color,
    /** The one 1dp line weight: separators, ticks, strike-through. */
    val hairline: Color,
    /** Edges of controls that must stay visible: text field borders, unchecked rings, chip outlines. */
    val outline: Color,
    /** Tonal fill behind secondary buttons and selected chips. */
    val tonal: Color,
    val onTonal: Color,
    val primary: Color,
    val onPrimary: Color,
    /** Moss: page headers, top app bars and the navigation rail. */
    val shell: Color,
    val onShell: Color,
    val onShellVariant: Color,
    /** Honey text on the moss header (the next item's time). */
    val onShellAccent: Color,
    /** Selected item indicator on the moss rail. */
    val shellIndicator: Color,
    /** Honey: the shell lip that marks "now", and the add button. */
    val honey: Color,
    val onHoney: Color,
    /** Honey-toned text on the ground, for "now" labels. */
    val honeyText: Color,
    /** Fill of notice cards (setup steps, things to confirm). */
    val honeyContainer: Color,
    val onHoneyContainer: Color,
    /** The fine growth lines drawn over time that has passed. */
    val growth: Color,
    val urgent: Color,
    val urgentContainer: Color,
    val warning: Color,
    val warningContainer: Color,
    val isDark: Boolean,
)

val LightUstcColors = UstcColors(
    background = Color(0xFFEEF2EC),
    surface = Color(0xFFF8FAF6),
    surfaceHigh = Color(0xFFFBFCF9),
    onSurface = Color(0xFF18201C),
    onSurfaceVariant = Color(0xFF45524A),
    disabled = Color(0x6118201C),
    hairline = Color(0xFFC5D0C8),
    outline = Color(0xFF6F7D75),
    tonal = Color(0xFFD5E5DB),
    onTonal = Color(0xFF0B2A20),
    primary = Color(0xFF176B57),
    onPrimary = Color(0xFFFFFFFF),
    shell = Color(0xFF1E4A3B),
    onShell = Color(0xFFEEF4EF),
    onShellVariant = Color(0xFFB9CEC2),
    onShellAccent = Color(0xFFF3C66B),
    shellIndicator = Color(0xFF2F6352),
    honey = Color(0xFFB8780F),
    onHoney = Color(0xFF1F1400),
    honeyText = Color(0xFF8A5A00),
    honeyContainer = Color(0xFFF6E3BC),
    onHoneyContainer = Color(0xFF2E1F00),
    growth = Color(0xFF9DB0A4),
    urgent = Color(0xFFB3261E),
    urgentContainer = Color(0xFFF9DEDC),
    warning = Color(0xFF9A4A00),
    warningContainer = Color(0xFFFBE3C7),
    isDark = false,
)

val DarkUstcColors = UstcColors(
    background = Color(0xFF0F1512),
    surface = Color(0xFF151C18),
    surfaceHigh = Color(0xFF1D2621),
    onSurface = Color(0xFFDCE5DF),
    onSurfaceVariant = Color(0xFFAFBDB4),
    disabled = Color(0x61DCE5DF),
    hairline = Color(0xFF2E3A33),
    outline = Color(0xFF84948A),
    tonal = Color(0xFF26372F),
    onTonal = Color(0xFFCDE8DB),
    primary = Color(0xFF86D4B6),
    onPrimary = Color(0xFF00382A),
    shell = Color(0xFF163329),
    onShell = Color(0xFFDCEAE2),
    onShellVariant = Color(0xFFA9C2B5),
    onShellAccent = Color(0xFFF0BE62),
    shellIndicator = Color(0xFF2A4A3E),
    honey = Color(0xFFE5A93F),
    onHoney = Color(0xFF2A1A00),
    honeyText = Color(0xFFF0BE62),
    honeyContainer = Color(0xFF3D2E12),
    onHoneyContainer = Color(0xFFFFDDA6),
    growth = Color(0xFF3E4D45),
    urgent = Color(0xFFFFB4AB),
    urgentContainer = Color(0xFF5C1A16),
    warning = Color(0xFFFFB86C),
    warningContainer = Color(0xFF4F2E00),
    isDark = true,
)

internal val LocalUstcColors = staticCompositionLocalOf { LightUstcColors }

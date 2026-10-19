package cn.edu.ustc.scheduler.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import cn.edu.ustc.scheduler.ui.theme.DarkUstcColors
import cn.edu.ustc.scheduler.ui.theme.LightUstcColors
import cn.edu.ustc.scheduler.ui.theme.UstcColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The design tokens: the View theme's colors.xml must match them, and every text color must stay
 * readable (WCAG AA, 4.5:1) where it is used, in light and dark mode: on the ground, on sheets and
 * dialogs, on the moss header and rail, and on the filled chips, buttons and notice cards.
 * Control edges and the honey "now" marker need 3:1 as graphics.
 */
class ThemeColorsTest {
    private val both = listOf(LightUstcColors, DarkUstcColors)

    @Test fun viewThemeColorsMirrorTheTokens() {
        check(File("src/main/res/values/colors.xml"), LightUstcColors)
        check(File("src/main/res/values-night/colors.xml"), DarkUstcColors)
    }

    @Test fun textMeetsAaContrastOnTheGroundSheetsAndDialogs() {
        for (colors in both) {
            for (ground in listOf(colors.background, colors.surface, colors.surfaceHigh)) {
                for ((name, text) in listOf(
                    "onSurface" to colors.onSurface, "onSurfaceVariant" to colors.onSurfaceVariant, "primary" to colors.primary,
                    "urgent" to colors.urgent, "warning" to colors.warning, "honeyText" to colors.honeyText,
                )) {
                    assertAtLeast(4.5, name, text, ground, colors)
                }
                assertAtLeast(3.0, "outline", colors.outline, ground, colors)
            }
            assertAtLeast(3.0, "honey (now marker)", colors.honey, colors.background, colors)
        }
    }

    @Test fun textOnTheMossHeaderAndRailIsReadable() {
        for (colors in both) {
            for ((name, text) in listOf("onShell" to colors.onShell, "onShellVariant" to colors.onShellVariant, "onShellAccent" to colors.onShellAccent)) {
                assertAtLeast(4.5, name, text, colors.shell, colors)
            }
            assertAtLeast(4.5, "onShell on the selected rail item", colors.onShell, colors.shellIndicator, colors)
        }
    }

    @Test fun textOnFilledControlsAndCardsIsReadable() {
        for (colors in both) {
            for (fill in listOf(colors.primary, colors.urgent, colors.warning)) assertAtLeast(4.5, "onPrimary", colors.onPrimary, fill, colors)
            assertAtLeast(4.5, "onTonal", colors.onTonal, colors.tonal, colors)
            assertAtLeast(4.5, "onHoney", colors.onHoney, colors.honey, colors)
            assertAtLeast(4.5, "onHoneyContainer", colors.onHoneyContainer, colors.honeyContainer, colors)
            // Secondary lines on a notice card use onHoneyContainer at 80% alpha.
            assertAtLeast(4.5, "onHoneyContainer 80%", colors.onHoneyContainer.copy(alpha = 0.8f), colors.honeyContainer, colors)
            assertAtLeast(4.5, "primary (an action) on a notice card", colors.primary, colors.honeyContainer, colors)
            assertAtLeast(4.5, "onSurface on an alert card", colors.onSurface, colors.urgentContainer, colors)
        }
    }

    private fun assertAtLeast(minimum: Double, name: String, text: Color, ground: Color, colors: UstcColors) {
        val ratio = contrast(text, ground)
        assertTrue("$name on ${hex(ground)} is ${"%.2f".format(ratio)}:1 (dark=${colors.isDark})", ratio >= minimum)
    }

    private fun check(file: File, colors: UstcColors) {
        val values = Regex("""<color name="(\w+)">#([0-9A-Fa-f]{8})</color>""").findAll(file.readText())
            .associate { it.groupValues[1] to it.groupValues[2].toLong(16).toInt() }
        val expected = mapOf(
            "ustc_background" to colors.background,
            "ustc_surface" to colors.surface,
            "ustc_surface_elevated" to colors.surfaceHigh,
            "ustc_accent" to colors.primary,
            "ustc_shell" to colors.shell,
            // Dark pickers keep the platform's dark header text, so their header is the light mint.
            "ustc_picker_header" to if (colors.isDark) colors.primary else colors.shell,
            "ustc_on_surface" to colors.onSurface,
            "ustc_on_surface_variant" to colors.onSurfaceVariant,
        )
        assertEquals(expected.keys, values.keys)
        expected.forEach { (name, color) -> assertEquals("$name in ${file.path}", hex(color), hex(Color(values.getValue(name)))) }
    }

    private fun contrast(text: Color, ground: Color): Double {
        val a = text.compositeOver(ground).luminance() + 0.05
        val b = ground.luminance() + 0.05
        return (maxOf(a, b) / minOf(a, b)).toDouble()
    }

    private fun hex(color: Color) = "#%08X".format(color.toArgb())
}

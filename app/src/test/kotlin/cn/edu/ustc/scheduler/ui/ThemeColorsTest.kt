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
 * The design tokens: the View theme's colors.xml must match them, and text colors must stay
 * readable (WCAG AA) on both the page background and cards, in light and dark mode.
 */
class ThemeColorsTest {
    @Test fun viewThemeColorsMirrorTheTokens() {
        check(File("src/main/res/values/colors.xml"), LightUstcColors)
        check(File("src/main/res/values-night/colors.xml"), DarkUstcColors)
    }

    @Test fun textMeetsAaContrastOnPagesAndCards() {
        for (colors in listOf(LightUstcColors, DarkUstcColors)) {
            for (ground in listOf(colors.background, colors.surface, colors.surfaceElevated)) {
                for ((name, text) in listOf(
                    "label" to colors.label, "secondaryLabel" to colors.secondaryLabel, "accent" to colors.accent,
                    "urgent" to colors.urgent, "warning" to colors.warning,
                )) {
                    val ratio = contrast(text, ground)
                    assertTrue("$name on ${hex(ground)} is ${"%.2f".format(ratio)}:1 (dark=${colors.isDark})", ratio >= 4.5)
                }
                val edge = contrast(colors.outline, ground)
                assertTrue("outline on ${hex(ground)} is ${"%.2f".format(edge)}:1 (dark=${colors.isDark})", edge >= 3.0)
            }
        }
    }

    @Test fun textOnColoredFillsIsReadable() {
        for (colors in listOf(LightUstcColors, DarkUstcColors)) {
            for (fill in listOf(colors.accent, colors.urgent, colors.warning)) {
                val ratio = contrast(colors.onAccent, fill)
                assertTrue("onAccent on ${hex(fill)} is ${"%.2f".format(ratio)}:1", ratio >= 4.5)
            }
        }
    }

    private fun check(file: File, colors: UstcColors) {
        val values = Regex("""<color name="(\w+)">#([0-9A-Fa-f]{8})</color>""").findAll(file.readText())
            .associate { it.groupValues[1] to it.groupValues[2].toLong(16).toInt() }
        val expected = mapOf(
            "ustc_background" to colors.background,
            "ustc_surface" to colors.surface,
            "ustc_surface_elevated" to colors.surfaceElevated,
            "ustc_accent" to colors.accent,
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

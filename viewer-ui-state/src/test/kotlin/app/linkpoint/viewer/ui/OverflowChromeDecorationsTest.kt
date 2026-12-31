package app.linkpoint.viewer.ui

import androidx.compose.ui.graphics.Color
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.math.abs

/**
 * Pure-JVM unit tests verifying centralized flat wireframe overflow divider color resolution in
 * [resolveFlatWireframeOverflowDividerColor] across all supported palettes in standard (`3.0:1`)
 * and High Contrast (`4.5:1`) modes.
 */
class OverflowChromeDecorationsTest {

    @get:Rule
    val timeoutRule: Timeout = Timeout.seconds(30)

    @Test
    fun terminalOverflowDividerMeetsChromeFloorAcrossAllPalettesAndSurfaces() {
        assertEquals(64, Palettes.ALL.size)
        val failures = mutableListOf<String>()
        val customBarBackgrounds = listOf(
            "dark_bar" to Color(0xFF0A0D0A),
            "mid_dark_bar" to Color(0xFF1F2421),
            "light_bar" to Color(0xFFF2F4F2),
        )

        for (highContrast in listOf(false, true)) {
            val mode = if (highContrast) "hc" else "standard"
            val expectedFloor = if (highContrast) {
                LookResolver.HIGH_CONTRAST_CHROME_FLOOR
            } else {
                ColorContrast.WCAG_AA_CHROME
            }
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.TERMINAL, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, LayoutPacks.TERMINAL, highContrast = highContrast)
                val look = LookResolver.resolve(LayoutPacks.TERMINAL, cs, extra, highContrast = highContrast)
                assertEquals("${palette.key}($mode) chromeFloor", expectedFloor, look.chromeFloor, 0.001)

                val containers = listOf(
                    "surface" to cs.surface,
                    "background" to cs.background,
                    "surfaceContainer" to cs.surfaceContainer,
                ) + customBarBackgrounds

                for ((name, container) in containers) {
                    val divider = resolveFlatWireframeOverflowDividerColor(
                        look = look,
                        colorScheme = cs,
                        containerColor = container,
                    )
                    val ratio = ColorContrast.compositedContrastRatio(divider, container)
                    if (ratio < expectedFloor) {
                        failures += "${palette.key}($mode/$name) ratio=${"%.2f".format(ratio)}:1 < $expectedFloor:1"
                    }
                }
            }
        }

        assertTrue(
            "Terminal overflow divider contrast failures (${failures.size}):\n${failures.take(12).joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun terminalOverflowDividerCarriesPrimaryWireframeTint() {
        val palette = Palettes.ALL.first { it.key == "pipboy_green" }
        for (highContrast in listOf(false, true)) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.TERMINAL, highContrast = highContrast)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.TERMINAL, highContrast = highContrast)
            val look = LookResolver.resolve(LayoutPacks.TERMINAL, cs, extra, highContrast = highContrast)

            val divider = resolveFlatWireframeOverflowDividerColor(
                look = look,
                colorScheme = cs,
                containerColor = cs.surface,
            )

            assertNotEquals(
                "Terminal divider must not fall back to raw cs.outline (hc=$highContrast)",
                cs.outline,
                divider,
            )
            val greenDominance = divider.green - maxOf(divider.red, divider.blue)
            assertTrue(
                "Pip-Boy Green terminal divider should retain primary green tint (hc=$highContrast, divider=$divider)",
                greenDominance > 0.1f,
            )
        }
    }

    @Test
    fun brutalistOverflowDividerMeetsContrastFloorAcrossAllPalettes() {
        assertEquals(64, Palettes.ALL.size)
        val failures = mutableListOf<String>()

        for (highContrast in listOf(false, true)) {
            val mode = if (highContrast) "hc" else "standard"
            val expectedFloor = if (highContrast) {
                LookResolver.HIGH_CONTRAST_CHROME_FLOOR
            } else {
                ColorContrast.WCAG_AA_CHROME
            }
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.BRUTALIST, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, LayoutPacks.BRUTALIST, highContrast = highContrast)
                val look = LookResolver.resolve(LayoutPacks.BRUTALIST, cs, extra, highContrast = highContrast)

                for ((name, container) in listOf("surface" to cs.surface, "background" to cs.background)) {
                    val divider = resolveFlatWireframeOverflowDividerColor(
                        look = look,
                        colorScheme = cs,
                        containerColor = container,
                    )
                    val ratio = ColorContrast.compositedContrastRatio(divider, container)
                    if (ratio < expectedFloor) {
                        failures += "${palette.key}($mode/$name) ratio=${"%.2f".format(ratio)}:1 < $expectedFloor:1"
                    }
                    val expected = look.resolveInteractiveBorderColor(
                        color = cs.outline,
                        containerColor = container.copy(alpha = 1f),
                    )
                    assertEquals("${palette.key}($mode/$name) must delegate to resolveInteractiveBorderColor", expected, divider)
                }
            }
        }

        assertTrue(
            "Brutalist overflow divider contrast failures (${failures.size}):\n${failures.take(12).joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun translucentAndUnspecifiedContainersFallbackSafelyToOpaqueSurface() {
        val palette = Palettes.ALL.first()
        for (layout in listOf(LayoutPacks.TERMINAL, LayoutPacks.BRUTALIST)) {
            val cs = buildLinkpointColorScheme(palette, layout, highContrast = true)
            val extra = buildLinkpointExtraColors(palette, layout, highContrast = true)
            val look = LookResolver.resolve(layout, cs, extra, highContrast = true)

            val transparentDivider = resolveFlatWireframeOverflowDividerColor(look, cs, Color.Transparent)
            val unspecifiedDivider = resolveFlatWireframeOverflowDividerColor(look, cs, Color.Unspecified)
            val surfaceDivider = resolveFlatWireframeOverflowDividerColor(look, cs, cs.surface)
            val translucentContainer = cs.surfaceContainer.copy(alpha = 0.72f)
            val compositedBg = ColorContrast.compositeOver(translucentContainer, cs.surface)
            val translucentDivider = resolveFlatWireframeOverflowDividerColor(look, cs, translucentContainer)

            assertEquals(surfaceDivider, transparentDivider)
            assertEquals(surfaceDivider, unspecifiedDivider)
            assertTrue(
                "${layout.key} translucent container divider must meet 4.5:1 against composited surface",
                ColorContrast.compositedContrastRatio(translucentDivider, compositedBg) >= LookResolver.HIGH_CONTRAST_CHROME_FLOOR,
            )
            assertTrue(
                "Divider must be opaque",
                abs(translucentDivider.alpha - 1f) < 0.001f,
            )
        }
    }

    @Test
    fun usesFlatWireframeOverflowChromeEnabledOnlyForWireframePacks() {
        val palette = Palettes.ALL.first()
        for (layout in listOf(LayoutPacks.TERMINAL, LayoutPacks.BRUTALIST)) {
            val cs = buildLinkpointColorScheme(palette, layout)
            val extra = buildLinkpointExtraColors(palette, layout)
            val look = LookResolver.resolve(layout, cs, extra)
            assertTrue("${layout.key} should use flat wireframe overflow chrome", look.usesFlatWireframeOverflowChrome())
        }
        val modernCs = buildLinkpointColorScheme(palette, LayoutPacks.DEFAULT)
        val modernExtra = buildLinkpointExtraColors(palette, LayoutPacks.DEFAULT)
        val modernLook = LookResolver.resolve(LayoutPacks.DEFAULT, modernCs, modernExtra)
        assertFalse("DEFAULT layout should preserve gradient overflow chrome", modernLook.usesFlatWireframeOverflowChrome())

        for (retroLayout in listOf(LayoutPacks.WINAMP, LayoutPacks.WIN95)) {
            val retroCs = buildLinkpointColorScheme(palette, retroLayout)
            val retroExtra = buildLinkpointExtraColors(palette, retroLayout)
            val retroLook = LookResolver.resolve(retroLayout, retroCs, retroExtra)
            assertFalse(
                "${retroLayout.key} retro-bevel pack must not enable flat wireframe divider overflow chrome",
                retroLook.usesFlatWireframeOverflowChrome(),
            )
        }
    }
}

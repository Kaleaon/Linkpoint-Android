package app.linkpoint.viewer.ui.components

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SegmentedBlocksSliderColorsTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun terminalAndPipBoySegmentedSliderColorsMeetChromeFloorAndPreserveWireframeHue() {
        val terminalPacks = listOf(LayoutPacks.TERMINAL, LayoutPacks.PIP_BOY)
        for (pack in terminalPacks) {
            for (highContrast in listOf(false, true)) {
                val expectedFloor = ColorContrast.chromeFloor(highContrast)
                for (palette in Palettes.ALL) {
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                    val resolved = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)
                    assertEquals(ChromeProfile.TERMINAL_CRT, resolved.chromeProfile)

                    val colors = resolveSegmentedBlocksSliderColors(
                        look = resolved,
                        colorScheme = cs,
                        trackFill = extra.trackFill,
                        trackOutline = extra.trackOutline,
                        highContrast = highContrast,
                    )
                    val ctx = "${pack.key}/${palette.key} highContrast=$highContrast"
                    val surface = cs.surface.copy(alpha = 1f)
                    val trackFill = extra.trackFill.copy(alpha = 1f)
                    val floor = maxOf(resolved.chromeFloor, expectedFloor)

                    assertEquals("Filled block outline must match filled block fill for $ctx", colors.filledBlockFill, colors.filledBlockOutline)
                    assertEquals("Unfilled block fill must match opaque trackFill for $ctx", trackFill, colors.unfilledBlockFill)
                    assertEquals("Filled block fill must be opaque for $ctx", 1f, colors.filledBlockFill.alpha, 0.0001f)
                    assertEquals("Unfilled block outline must be opaque for $ctx", 1f, colors.unfilledBlockOutline.alpha, 0.0001f)

                    val activeVsTrack = ColorContrast.contrastRatio(colors.filledBlockFill, colors.unfilledBlockFill)
                    val activeVsSurface = ColorContrast.contrastRatio(colors.filledBlockFill, surface)
                    val outlineVsTrack = ColorContrast.contrastRatio(colors.unfilledBlockOutline, colors.unfilledBlockFill)
                    val outlineVsSurface = ColorContrast.contrastRatio(colors.unfilledBlockOutline, surface)

                    assertTrue(
                        "Active fill vs track contrast ${"%.2f".format(activeVsTrack)} < $floor for $ctx",
                        activeVsTrack >= floor - 0.05,
                    )
                    assertTrue(
                        "Active fill vs surface contrast ${"%.2f".format(activeVsSurface)} < $floor for $ctx",
                        activeVsSurface >= floor - 0.05,
                    )
                    assertTrue(
                        "Unfilled outline vs track contrast ${"%.2f".format(outlineVsTrack)} < $floor for $ctx",
                        outlineVsTrack >= floor - 0.05,
                    )
                    assertTrue(
                        "Unfilled outline vs surface contrast ${"%.2f".format(outlineVsSurface)} < $floor for $ctx",
                        outlineVsSurface >= floor - 0.05,
                    )

                    val expectedWireframeOutline = ColorContrast.ensureMinContrastAgainstBoth(
                        fg = resolved.wireframeInactiveBorderColor(cs).copy(alpha = 1f),
                        bg1 = trackFill,
                        bg2 = surface,
                        minRatio = floor,
                    )
                    assertEquals(
                        "Terminal segmented slider unfilled outline must preserve primary wireframe hue for $ctx",
                        expectedWireframeOutline,
                        colors.unfilledBlockOutline,
                    )
                }
            }
        }
    }

    @Test
    fun nonTerminalProfileFallsBackToTrackOutlineAndRespectsExplicitHighContrastFlag() {
        val palette = Palettes.ALL.first { !it.light }
        val pack = LayoutPacks.POLISHED
        val cs = buildLinkpointColorScheme(palette, pack, highContrast = false)
        val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = false)
        val standardLook = LookResolver.resolve(pack, cs, extra, highContrast = false)

        val colors = resolveSegmentedBlocksSliderColors(
            look = standardLook,
            colorScheme = cs,
            trackFill = extra.trackFill,
            trackOutline = extra.trackOutline,
            highContrast = true,
        )
        val expectedFloor = ColorContrast.chromeFloor(highContrast = true)
        val expectedOutline = ColorContrast.ensureMinContrastAgainstBoth(
            fg = extra.trackOutline.copy(alpha = 1f),
            bg1 = extra.trackFill.copy(alpha = 1f),
            bg2 = cs.surface.copy(alpha = 1f),
            minRatio = expectedFloor,
        )
        assertEquals(expectedOutline, colors.unfilledBlockOutline)
        assertTrue(
            ColorContrast.contrastRatio(colors.filledBlockFill, colors.unfilledBlockFill) >= expectedFloor - 0.05,
        )
        assertTrue(
            ColorContrast.contrastRatio(colors.unfilledBlockOutline, cs.surface.copy(alpha = 1f)) >= expectedFloor - 0.05,
        )
    }
}

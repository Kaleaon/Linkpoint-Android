package app.linkpoint.viewer.theme

import androidx.compose.ui.graphics.Color
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class TerminalBorderTokenResolutionTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun terminalInkPaletteResolvesControlBorderAndOutlinedButtonBorderToPrimary() {
        val ink = Palettes.byKey("ink")
        val cs = buildLinkpointColorScheme(ink, LayoutPacks.TERMINAL, highContrast = false)
        val extra = buildLinkpointExtraColors(ink, LayoutPacks.TERMINAL, highContrast = false)
        val look = LookResolver.resolve(LayoutPacks.TERMINAL, cs, extra, highContrast = false)

        val expectedPrimary = Color(0xFF6CFF9A)

        assertEquals(ChromeProfile.TERMINAL_CRT, look.chromeProfile)
        assertEquals(expectedPrimary, cs.primary)
        assertNotEquals(expectedPrimary, cs.outlineVariant)
        assertEquals(expectedPrimary, look.controlBorder)
        assertEquals(expectedPrimary, look.outlinedButtonBorder)
        assertNotEquals(cs.outlineVariant, look.controlBorder)
        assertNotEquals(cs.outlineVariant, look.outlinedButtonBorder)
        assertTrue(
            "Terminal controlBorder must meet WCAG 2.2 AA 3.0:1 non-text contrast",
            ColorContrast.contrastRatio(look.controlBorder, cs.surfaceContainer) >= 3.0,
        )
        assertTrue(
            "Terminal outlinedButtonBorder must meet WCAG 2.2 AA 3.0:1 non-text contrast",
            ColorContrast.contrastRatio(look.outlinedButtonBorder, cs.surfaceContainer) >= 3.0,
        )
    }

    @Test
    fun terminalHighContrastPreservesPrimaryHueAndHighContrastFloor() {
        val ink = Palettes.byKey("ink")
        val cs = buildLinkpointColorScheme(ink, LayoutPacks.TERMINAL, highContrast = true)
        val extra = buildLinkpointExtraColors(ink, LayoutPacks.TERMINAL, highContrast = true)
        val look = LookResolver.resolve(LayoutPacks.TERMINAL, cs, extra, highContrast = true)

        assertEquals(ChromeProfile.TERMINAL_CRT, look.chromeProfile)
        assertNotEquals(cs.outlineVariant, look.controlBorder)
        assertNotEquals(cs.outlineVariant, look.outlinedButtonBorder)
        assertTrue(
            "Terminal HC controlBorder must meet >= 4.5:1 contrast",
            ColorContrast.contrastRatio(look.controlBorder, cs.surfaceContainer) >= 4.5,
        )
        assertTrue(
            "Terminal HC outlinedButtonBorder must meet >= 4.5:1 contrast",
            ColorContrast.contrastRatio(look.outlinedButtonBorder, cs.surfaceContainer) >= 4.5,
        )
    }

    @Test
    fun nonTerminalPacksKeepOutlineForControlAndOutlinedButtonBorders() {
        val ink = Palettes.byKey("ink")
        for (pack in listOf(LayoutPacks.DEFAULT, LayoutPacks.M3_EXPRESSIVE, LayoutPacks.POLISHED)) {
            val cs = buildLinkpointColorScheme(ink, pack, highContrast = false)
            val extra = buildLinkpointExtraColors(ink, pack, highContrast = false)
            val look = LookResolver.resolve(pack, cs, extra, highContrast = false)

            assertNotEquals(
                "${pack.key} should not resolve controlBorder to primary",
                cs.primary,
                look.controlBorder,
            )
            assertNotEquals(
                "${pack.key} should not resolve outlinedButtonBorder to primary",
                cs.primary,
                look.outlinedButtonBorder,
            )
        }
    }

    @Test
    fun terminalHudOverlayAndRecessedBordersUpgradeNeutralInputsToPrimaryAndPreserveSemantics() {
        val ink = Palettes.byKey("ink")
        val cs = buildLinkpointColorScheme(ink, LayoutPacks.TERMINAL, highContrast = false)
        val extra = buildLinkpointExtraColors(ink, LayoutPacks.TERMINAL, cs, highContrast = false)
        val look = LookResolver.resolve(LayoutPacks.TERMINAL, cs, extra, highContrast = false)
        val hudSurface = cs.hudOverlaySurface(look)
        val recessedSurface = cs.hudRecessedOverlaySurface(look)

        val expectedHudPrimary = cs.hudOverlayBorderColor(
            look = look,
            baseColor = cs.primary,
            surfaceBackground = hudSurface,
        )
        assertEquals(expectedHudPrimary, cs.hudOverlayBorderColor(look = look, surfaceBackground = hudSurface))
        assertEquals(expectedHudPrimary, cs.hudOverlayBorderColor(look = look, baseColor = Color.Unspecified, surfaceBackground = hudSurface))
        assertEquals(expectedHudPrimary, cs.hudOverlayBorderColor(look = look, baseColor = cs.outlineVariant, surfaceBackground = hudSurface))
        assertEquals(expectedHudPrimary, cs.hudOverlayBorderColor(look = look, baseColor = cs.outline, surfaceBackground = hudSurface))

        val expectedRecessedPrimary = cs.hudRecessedOverlayBorderColor(
            look = look,
            baseColor = cs.primary,
            surfaceBackground = recessedSurface,
        )
        assertEquals(expectedRecessedPrimary, cs.hudRecessedOverlayBorderColor(look = look, surfaceBackground = recessedSurface))
        assertEquals(expectedRecessedPrimary, cs.hudRecessedOverlayBorderColor(look = look, baseColor = Color.Unspecified, surfaceBackground = recessedSurface))
        assertEquals(expectedRecessedPrimary, cs.hudRecessedOverlayBorderColor(look = look, baseColor = cs.outlineVariant, surfaceBackground = recessedSurface))
        assertEquals(expectedRecessedPrimary, cs.hudRecessedOverlayBorderColor(look = look, baseColor = cs.outline, surfaceBackground = recessedSurface))
        assertEquals(expectedRecessedPrimary, cs.hudRecessedOverlayColors(look = look).border)

        for (semanticColor in listOf(cs.secondary, cs.tertiary, cs.error, extra.warn)) {
            if (semanticColor == cs.primary) continue
            val hudSemantic = cs.hudOverlayBorderColor(
                look = look,
                baseColor = semanticColor,
                surfaceBackground = hudSurface,
            )
            assertNotEquals(
                "Terminal hudOverlayBorderColor must preserve explicit semantic hue $semanticColor",
                expectedHudPrimary,
                hudSemantic,
            )
            val recessedSemantic = cs.hudRecessedOverlayBorderColor(
                look = look,
                baseColor = semanticColor,
                surfaceBackground = recessedSurface,
            )
            assertNotEquals(
                "Terminal hudRecessedOverlayBorderColor must preserve explicit semantic hue $semanticColor",
                expectedRecessedPrimary,
                recessedSemantic,
            )
        }
    }

    @Test
    fun nonTerminalPacksKeepNeutralHudOverlayAndRecessedBordersUnchanged() {
        val ink = Palettes.byKey("ink")
        for (pack in listOf(LayoutPacks.DEFAULT, LayoutPacks.BRUTALIST, LayoutPacks.POLISHED)) {
            val cs = buildLinkpointColorScheme(ink, pack, highContrast = false)
            val extra = buildLinkpointExtraColors(ink, pack, cs, highContrast = false)
            val look = LookResolver.resolve(pack, cs, extra, highContrast = false)
            val hudSurface = cs.hudOverlaySurface(look)
            val recessedSurface = cs.hudRecessedOverlaySurface(look)

            val primaryHud = cs.hudOverlayBorderColor(look = look, baseColor = cs.primary, surfaceBackground = hudSurface)
            val defaultHud = cs.hudOverlayBorderColor(look = look, surfaceBackground = hudSurface)
            val outlineHud = cs.hudOverlayBorderColor(look = look, baseColor = cs.outline, surfaceBackground = hudSurface)

            assertNotEquals("${pack.key} default HUD border must not upgrade to primary", primaryHud, defaultHud)
            assertNotEquals("${pack.key} outline HUD border must not upgrade to primary", primaryHud, outlineHud)

            val primaryRecessed = cs.hudRecessedOverlayBorderColor(look = look, baseColor = cs.primary, surfaceBackground = recessedSurface)
            val defaultRecessed = cs.hudRecessedOverlayColors(look = look).border
            assertNotEquals("${pack.key} recessed HUD border must not upgrade to primary", primaryRecessed, defaultRecessed)
        }
    }

    @Test
    fun terminalHudOverlayBordersMeetWcagContrastFloorsAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val epsilon = 0.01
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.TERMINAL, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, LayoutPacks.TERMINAL, cs, highContrast = highContrast)
                val look = LookResolver.resolve(LayoutPacks.TERMINAL, cs, extra, highContrast = highContrast)
                val floor = if (highContrast) ColorContrast.WCAG_HIGH_CONTRAST_CHROME else ColorContrast.WCAG_AA_CHROME
                val tag = "${palette.key}/hc=$highContrast"

                val hudSurface = cs.hudOverlaySurface(look)
                val hudBorder = cs.hudOverlayBorderColor(look = look, surfaceBackground = hudSurface)
                val hudOverBlack = ColorContrast.compositeOver(hudSurface, Color.Black)
                val hudOverWhite = ColorContrast.compositeOver(hudSurface, Color.White)
                val hudBlackRatio = ColorContrast.compositedContrastRatio(hudBorder, hudOverBlack)
                val hudWhiteRatio = ColorContrast.compositedContrastRatio(hudBorder, hudOverWhite)
                if (hudBlackRatio < floor - epsilon) {
                    failures += "$tag hudOverlayBorderColor vs black ${"%.2f".format(hudBlackRatio)}:1 < $floor"
                }
                if (hudWhiteRatio < floor - epsilon) {
                    failures += "$tag hudOverlayBorderColor vs white ${"%.2f".format(hudWhiteRatio)}:1 < $floor"
                }

                val recessed = cs.hudRecessedOverlayColors(look = look)
                val recOverBlack = ColorContrast.compositeOver(recessed.surface, Color.Black)
                val recOverWhite = ColorContrast.compositeOver(recessed.surface, Color.White)
                val recBlackRatio = ColorContrast.compositedContrastRatio(recessed.border, recOverBlack)
                val recWhiteRatio = ColorContrast.compositedContrastRatio(recessed.border, recOverWhite)
                if (recBlackRatio < floor - epsilon) {
                    failures += "$tag hudRecessedOverlayColors.border vs black ${"%.2f".format(recBlackRatio)}:1 < $floor"
                }
                if (recWhiteRatio < floor - epsilon) {
                    failures += "$tag hudRecessedOverlayColors.border vs white ${"%.2f".format(recWhiteRatio)}:1 < $floor"
                }
            }
        }

        assertTrue(
            "Terminal HUD overlay border contrast failures (${failures.size}):\n${failures.take(30).joinToString("\n")}",
            failures.isEmpty(),
        )
    }
}

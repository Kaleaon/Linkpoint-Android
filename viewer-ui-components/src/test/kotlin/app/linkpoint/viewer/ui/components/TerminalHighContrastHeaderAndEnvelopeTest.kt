package app.linkpoint.viewer.ui.components

import androidx.compose.material3.Typography
import androidx.compose.ui.graphics.Color
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class TerminalHighContrastHeaderAndEnvelopeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val typography = Typography()

    private fun terminalCrtPacks() = LayoutPacks.ALL.filter {
        LookResolver.chromeProfileFor(it) == ChromeProfile.TERMINAL_CRT
    }

    private fun assertMinContrast(label: String, fg: Color, bg: Color, minRatio: Double) {
        val ratio = ColorContrast.contrastRatio(fg, bg)
        assertTrue(
            "$label contrast ${"%.2f".format(ratio)}:1 < ${"%.1f".format(minRatio)}:1",
            ratio >= minRatio - 0.01,
        )
    }

    @Test
    fun highContrastTerminalAndCrtPanelsUseTransparentHeaderAndMeetHighContrastFloors() {
        val packs = terminalCrtPacks()
        assertTrue("Expected Terminal and CRT packs", packs.size >= 2)
        assertTrue(packs.any { it.look.card == CardStyle.BOX })
        assertTrue(packs.any { it.look.card == CardStyle.CRT })

        for (pack in packs) {
            for (palette in Palettes.ALL) {
                val tag = "${palette.key}x${pack.key}[hc]"
                val cs = buildLinkpointColorScheme(palette, pack, highContrast = true)
                val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = true)
                val resolved = LookResolver.resolve(pack, cs, extra, palette.effects, highContrast = true)

                val (_, resolverHeaderBg) = LookResolver.headerColorsFor(
                    layout = pack,
                    accentColor = cs.primary,
                    colorScheme = cs,
                    extra = extra,
                    highContrast = true,
                )
                assertEquals(
                    "$tag LookResolver.headerColorsFor must keep opaque background in High Contrast",
                    cs.background,
                    resolverHeaderBg,
                )

                val style = panelChromeStyle(
                    pack = pack,
                    accentColor = cs.primary,
                    colorScheme = cs,
                    typography = typography,
                    extra = extra,
                    resolvedLook = resolved,
                )

                assertEquals(
                    "$tag panel headerBackground must be Transparent in High Contrast",
                    Color.Transparent,
                    style.headerBackground,
                )
                assertEquals(
                    "$tag panel containerColor must be opaque in High Contrast",
                    1f,
                    style.containerColor.alpha,
                    0.001f,
                )

                val effectiveSurface = style.containerColor
                assertMinContrast("$tag titleColor", style.titleColor, effectiveSurface, ColorContrast.WCAG_HIGH_CONTRAST_TEXT)
                assertMinContrast("$tag subtitleColor", style.subtitleColor, effectiveSurface, ColorContrast.WCAG_HIGH_CONTRAST_TEXT)
                assertMinContrast("$tag headerSubtitleColor", style.headerSubtitleColor, effectiveSurface, ColorContrast.WCAG_HIGH_CONTRAST_TEXT)
                assertMinContrast("$tag closeIconTint", style.closeIconTint, effectiveSurface, ColorContrast.WCAG_HIGH_CONTRAST_TEXT)
                assertMinContrast("$tag leadingBadgeColor", style.leadingBadgeColor, effectiveSurface, ColorContrast.WCAG_HIGH_CONTRAST_CHROME)
            }
        }
    }

    @Test
    fun standardModeTerminalAndCrtPanelsKeepTintAndPassTranslucentHeaderEnvelope() {
        val packs = terminalCrtPacks()
        assertTrue("Expected Terminal and CRT packs", packs.size >= 2)

        for (pack in packs) {
            for (palette in Palettes.ALL) {
                val tag = "${palette.key}x${pack.key}[std]"
                val cs = buildLinkpointColorScheme(palette, pack, highContrast = false)
                val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = false)
                val resolved = LookResolver.resolve(pack, cs, extra, palette.effects, highContrast = false)

                val style = panelChromeStyle(
                    pack = pack,
                    accentColor = cs.primary,
                    colorScheme = cs,
                    typography = typography,
                    extra = extra,
                    resolvedLook = resolved,
                )

                assertEquals(
                    "$tag standard mode must keep 0.14f accent wash",
                    cs.primary.copy(alpha = 0.14f),
                    style.headerBackground,
                )
                assertTrue(
                    "$tag standard mode containerColor must be translucent",
                    style.containerColor.alpha < 1f,
                )

                val effectivePanelSurface = ColorContrast.compositeOver(style.containerColor, resolved.panelSurface)
                val effectiveHeaderBg = ColorContrast.compositeOver(style.headerBackground, effectivePanelSurface)
                val panelOverBlack = ColorContrast.compositeOver(style.containerColor, ColorContrast.BLACK)
                val panelOverWhite = ColorContrast.compositeOver(style.containerColor, ColorContrast.WHITE)
                val envelope = listOf(
                    "opaque" to effectiveHeaderBg,
                    "black" to ColorContrast.compositeOver(style.headerBackground, panelOverBlack),
                    "white" to ColorContrast.compositeOver(style.headerBackground, panelOverWhite),
                )

                for ((backdropName, bg) in envelope) {
                    assertMinContrast("$tag titleColor vs $backdropName", style.titleColor, bg, ColorContrast.WCAG_AA_TEXT)
                    assertMinContrast("$tag headerSubtitleColor vs $backdropName", style.headerSubtitleColor, bg, ColorContrast.WCAG_AA_TEXT)
                    assertMinContrast("$tag closeIconTint vs $backdropName", style.closeIconTint, bg, ColorContrast.WCAG_AA_TEXT)
                    assertMinContrast("$tag leadingBadgeColor vs $backdropName", style.leadingBadgeColor, bg, ColorContrast.WCAG_AA_CHROME)
                }
            }
        }
    }

    @Test
    fun modalChromeTokensGuardHighContrastAndCompositeTranslucentHeaderForTerminalAndCrtPacks() {
        val packs = terminalCrtPacks()
        assertTrue("Expected Terminal and CRT packs", packs.size >= 2)

        for (pack in packs) {
            for (palette in Palettes.ALL) {
                // High Contrast modal
                val hcTag = "${palette.key}x${pack.key}[modal-hc]"
                val hcCs = buildLinkpointColorScheme(palette, pack, highContrast = true)
                val hcExtra = buildLinkpointExtraColors(palette, pack, hcCs, highContrast = true)
                val hcResolved = LookResolver.resolve(pack, hcCs, hcExtra, palette.effects, highContrast = true)
                val hcTokens = modalChromeTokens(
                    pack = pack,
                    accentColor = hcCs.primary,
                    colorScheme = hcCs,
                    typography = typography,
                    extra = hcExtra,
                    resolvedLook = hcResolved,
                )

                assertEquals(
                    "$hcTag modal headerBackground must be Transparent in High Contrast",
                    Color.Transparent,
                    hcTokens.panelStyle.headerBackground,
                )
                assertEquals(
                    "$hcTag modal headerBackgroundRef must be opaque background",
                    hcCs.background,
                    hcTokens.headerBackgroundRef,
                )
                assertMinContrast("$hcTag headerForeground", hcTokens.headerForeground, hcTokens.headerBackgroundRef, ColorContrast.WCAG_HIGH_CONTRAST_TEXT)
                assertMinContrast("$hcTag subtitleColor", hcTokens.subtitleColor, hcTokens.subtitleBackgroundRef, ColorContrast.WCAG_HIGH_CONTRAST_TEXT)
                assertMinContrast("$hcTag headerSubtitleColor", hcTokens.panelStyle.headerSubtitleColor, hcTokens.opaqueSurfaceRef, ColorContrast.WCAG_HIGH_CONTRAST_TEXT)
                assertMinContrast("$hcTag closeIconTint", hcTokens.panelStyle.closeIconTint, hcTokens.opaqueSurfaceRef, ColorContrast.WCAG_HIGH_CONTRAST_TEXT)

                // Standard modal
                val stdTag = "${palette.key}x${pack.key}[modal-std]"
                val stdCs = buildLinkpointColorScheme(palette, pack, highContrast = false)
                val stdExtra = buildLinkpointExtraColors(palette, pack, stdCs, highContrast = false)
                val stdResolved = LookResolver.resolve(pack, stdCs, stdExtra, palette.effects, highContrast = false)
                val stdTokens = modalChromeTokens(
                    pack = pack,
                    accentColor = stdCs.primary,
                    colorScheme = stdCs,
                    typography = typography,
                    extra = stdExtra,
                    resolvedLook = stdResolved,
                )

                val expectedHeaderBg = stdCs.primary.copy(alpha = 0.14f)
                assertEquals("$stdTag modal headerBackground", expectedHeaderBg, stdTokens.panelStyle.headerBackground)
                val expectedEffectiveBg = ColorContrast.compositeOver(expectedHeaderBg, stdTokens.opaqueSurfaceRef)
                assertEquals(
                    "$stdTag modal headerBackgroundRef must composite translucent header over opaqueSurfaceRef",
                    expectedEffectiveBg,
                    stdTokens.headerBackgroundRef,
                )
                assertMinContrast("$stdTag headerForeground", stdTokens.headerForeground, expectedEffectiveBg, ColorContrast.WCAG_AA_TEXT)
                assertMinContrast("$stdTag subtitleColor", stdTokens.subtitleColor, stdTokens.subtitleBackgroundRef, ColorContrast.WCAG_AA_TEXT)
                assertMinContrast("$stdTag headerSubtitleColor", stdTokens.panelStyle.headerSubtitleColor, expectedEffectiveBg, ColorContrast.WCAG_AA_TEXT)
                assertMinContrast("$stdTag closeIconTint", stdTokens.panelStyle.closeIconTint, expectedEffectiveBg, ColorContrast.WCAG_AA_TEXT)
            }
        }
    }

    @Test
    fun nonTerminalChamferAndOrbitalModalHeaderCompositingRemainsUnchanged() {
        val palette = Palettes.ALL.first()
        for (pack in listOf(LayoutPacks.CYBERPUNK, LayoutPacks.STARGATE, LayoutPacks.ORBITAL)) {
            val cs = buildLinkpointColorScheme(palette, pack, highContrast = false)
            val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = false)
            val resolved = LookResolver.resolve(pack, cs, extra, palette.effects, highContrast = false)
            val tokens = modalChromeTokens(
                pack = pack,
                accentColor = cs.primary,
                colorScheme = cs,
                typography = typography,
                extra = extra,
                resolvedLook = resolved,
                glassEnabled = false,
            )
            if (pack.navChrome == NavChrome.ORBITAL_HUD || pack.look.card == CardStyle.CHAMFER) {
                val expectedBg = ColorContrast.compositeOver(tokens.panelStyle.headerBackground, tokens.opaqueSurfaceRef)
                assertEquals("${pack.key} non-frosted effectiveHeaderBgRef", expectedBg, tokens.headerBackgroundRef)
                assertMinContrast("${pack.key} headerForeground", tokens.headerForeground, expectedBg, ColorContrast.WCAG_AA_TEXT)
            }
        }
    }
}

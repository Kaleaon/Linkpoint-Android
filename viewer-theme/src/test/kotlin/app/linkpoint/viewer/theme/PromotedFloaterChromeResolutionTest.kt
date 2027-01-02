package app.linkpoint.viewer.theme

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Verifies dedicated [resolveFloaterChromeInternal] branches and [CanonicalLayoutPacks]
 * token parity for `COMPACT_DOCK`, `PSP_XMB`, and `WINAMP_CLASSIC`, WCAG 2.2 AA contrast floors
 * across all 64 palettes (standard + high-contrast), and Win95 bevel non-regression.
 */
class PromotedFloaterChromeResolutionTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun desktopAdaptationTokensMatchCanonicalSpecForCompactWinampAndPspXmb() {
        val compact = LayoutPacks.COMPACT.desktopAdaptation
        assertEquals(4.dp, compact.windowChrome.panelRadius)
        assertEquals(4.dp, compact.sweep.titleCapRadius)

        val winamp = LayoutPacks.WINAMP.desktopAdaptation
        assertEquals(2.dp, winamp.windowChrome.panelRadius)
        assertEquals(2.dp, winamp.windowChrome.controlRadius)
        assertEquals(1.5.dp, winamp.windowChrome.borderWidth)

        val pspXmb = LayoutPacks.PSP_XMB.desktopAdaptation
        assertEquals(999.dp, pspXmb.windowChrome.controlRadius)
        assertEquals(1.dp, pspXmb.windowChrome.borderWidth)
        assertEquals(
            CanonicalLayoutPacks.PSP_XMB.desktopAdaptation.windowChrome.borderWidth,
            LayoutPacks.PSP_XMB.desktopAdaptation.windowChrome.borderWidth,
        )
    }

    @Test
    fun compactDockResolvesCompactTitlebarMetricsAndFourDpRadius() {
        val palette = Palettes.byKey("ink")
        val scheme = buildLinkpointColorScheme(palette, LayoutPacks.COMPACT)
        val extra = buildLinkpointExtraColors(palette, LayoutPacks.COMPACT, scheme)
        val look = LookResolver.resolve(LayoutPacks.COMPACT, scheme, extra)

        for (isActive in listOf(true, false)) {
            for (isShaded in listOf(true, false)) {
                val chrome = look.resolveFloaterChrome(isActive = isActive, isShaded = isShaded)
                assertTrue(chrome.isCompactDockChrome)
                assertFalse(chrome.isWinampClassicChrome)
                assertFalse(chrome.isPspXmbChrome)
                assertFalse(chrome.isBevelFrame)
                assertEquals(4.dp, chrome.panelRadius)
                assertEquals(RoundedCornerShape(4.dp), chrome.shape)
                assertEquals(1.dp, chrome.borderWidth)
                assertNotNull(chrome.border)
                assertEquals(4.dp, chrome.titleBarGap)
                assertEquals(
                    PaddingValues(start = 6.dp, top = 0.dp, end = 4.dp, bottom = 0.dp),
                    chrome.titleBarPadding,
                )
                assertEquals(0.04f, chrome.titleLetterSpacingEm, 0.0001f)
            }
        }
    }

    @Test
    fun pspXmbResolvesFrostedOneDpFrameAndPillCaptionButtons() {
        val palette = Palettes.byKey("ink")
        val stdScheme = buildLinkpointColorScheme(palette, LayoutPacks.PSP_XMB, highContrast = false)
        val stdExtra = buildLinkpointExtraColors(palette, LayoutPacks.PSP_XMB, stdScheme, highContrast = false)
        val stdLook = LookResolver.resolve(LayoutPacks.PSP_XMB, stdScheme, stdExtra, highContrast = false)

        for (isActive in listOf(true, false)) {
            for (isShaded in listOf(true, false)) {
                val chrome = stdLook.resolveFloaterChrome(isActive = isActive, isShaded = isShaded)
                assertTrue(chrome.isPspXmbChrome)
                assertFalse(chrome.isWinampClassicChrome)
                assertFalse(chrome.isCompactDockChrome)
                assertTrue("PSP_XMB standard floater must enable frosted glass chrome", chrome.isGlassChrome)
                assertFalse(chrome.isBevelFrame)
                assertEquals(1.dp, chrome.borderWidth)
                assertNotNull(chrome.border)
                assertEquals(FloaterActionButtonStyle.PILL, chrome.actionButtonStyle)
                assertEquals(24.dp, chrome.actionButtonSize)
                assertEquals(RoundedCornerShape(999.dp), chrome.actionButtonShape)
                assertEquals(1.dp, chrome.actionButtonBorderWidth)
                assertFalse(chrome.actionButtonUseBevel)
            }
        }

        val hcScheme = buildLinkpointColorScheme(palette, LayoutPacks.PSP_XMB, highContrast = true)
        val hcExtra = buildLinkpointExtraColors(palette, LayoutPacks.PSP_XMB, hcScheme, highContrast = true)
        val hcLook = LookResolver.resolve(LayoutPacks.PSP_XMB, hcScheme, hcExtra, highContrast = true)
        val hcChrome = hcLook.resolveFloaterChrome(isActive = true, isShaded = false)
        assertTrue(hcChrome.isPspXmbChrome)
        assertFalse("PSP_XMB high-contrast floater must degrade frosted glass chrome", hcChrome.isGlassChrome)
        assertEquals(2.dp, hcChrome.borderWidth)
        assertEquals(FloaterActionButtonStyle.PILL, hcChrome.actionButtonStyle)
        assertEquals(RoundedCornerShape(999.dp), hcChrome.actionButtonShape)
    }

    @Test
    fun winampClassicResolvesCrispSingleBevelFrameAndTokenDrivenCaptionRadii() {
        assertTrue(
            "Non-floater LookResolver.isSharpBevel must remain true for WINAMP",
            LookResolver.isSharpBevel(LayoutPacks.WINAMP),
        )

        val palette = Palettes.byKey("ink")
        val scheme = buildLinkpointColorScheme(palette, LayoutPacks.WINAMP)
        val extra = buildLinkpointExtraColors(palette, LayoutPacks.WINAMP, scheme)
        val look = LookResolver.resolve(LayoutPacks.WINAMP, scheme, extra)

        for (isActive in listOf(true, false)) {
            for (isShaded in listOf(true, false)) {
                val chrome = look.resolveFloaterChrome(isActive = isActive, isShaded = isShaded)
                assertTrue(chrome.isWinampClassicChrome)
                assertFalse(chrome.isPspXmbChrome)
                assertFalse(chrome.isCompactDockChrome)
                assertTrue("WINAMP floater must enable crisp single-bevel framing", chrome.isBevelFrame)
                assertFalse("WINAMP floater must keep Win95 titlebar double-bevel isolated", chrome.isTitlebarChrome)
                assertEquals(2.dp, chrome.panelRadius)
                assertEquals(2.dp, chrome.controlRadius)
                assertEquals(RoundedCornerShape(2.dp), chrome.shape)
                assertEquals(1.5.dp, chrome.borderWidth)
                assertNotNull("WINAMP floater must render explicit 1.5dp frame border", chrome.border)
                assertEquals(0.dp, chrome.elevation)
                assertEquals(DesktopShadowSpec.NONE, chrome.shadow)
                assertEquals(FloaterActionButtonStyle.OUTLINED, chrome.actionButtonStyle)
                assertEquals(24.dp, chrome.actionButtonSize)
                assertEquals(RoundedCornerShape(2.dp), chrome.actionButtonShape)
                assertEquals(1.dp, chrome.actionButtonBorderWidth)
                assertFalse(chrome.actionButtonUseBevel)
                assertTrue(
                    "WINAMP caption button alpha must be at least 0.92f (actual=${chrome.actionButtonAlpha})",
                    chrome.actionButtonAlpha >= 0.92f,
                )
            }
        }

        // Caption button shape reads effectiveControlRadius directly from tokens without a 2.dp floor.
        val zeroRadiusAdaptation = LayoutPacks.WINAMP.desktopAdaptation.copy(
            windowChrome = LayoutPacks.WINAMP.desktopAdaptation.windowChrome.copy(controlRadius = 0.dp),
        )
        val zeroRadiusChrome = resolveFloaterChromeInternal(
            layout = LayoutPacks.WINAMP,
            colorScheme = scheme,
            isActive = true,
            isShaded = false,
            desktopAdaptation = zeroRadiusAdaptation,
        )
        assertEquals(0.dp, zeroRadiusChrome.controlRadius)
        assertEquals(RectangleShape, zeroRadiusChrome.actionButtonShape)

        val oneDpRadiusAdaptation = LayoutPacks.WINAMP.desktopAdaptation.copy(
            windowChrome = LayoutPacks.WINAMP.desktopAdaptation.windowChrome.copy(controlRadius = 1.dp),
        )
        val oneDpRadiusChrome = resolveFloaterChromeInternal(
            layout = LayoutPacks.WINAMP,
            colorScheme = scheme,
            isActive = true,
            isShaded = false,
            desktopAdaptation = oneDpRadiusAdaptation,
        )
        assertEquals(1.dp, oneDpRadiusChrome.controlRadius)
        assertEquals(RoundedCornerShape(1.dp), oneDpRadiusChrome.actionButtonShape)

        val hcScheme = buildLinkpointColorScheme(palette, LayoutPacks.WINAMP, highContrast = true)
        val hcExtra = buildLinkpointExtraColors(palette, LayoutPacks.WINAMP, hcScheme, highContrast = true)
        val hcLook = LookResolver.resolve(LayoutPacks.WINAMP, hcScheme, hcExtra, highContrast = true)
        val hcChrome = hcLook.resolveFloaterChrome(isActive = true, isShaded = false)
        assertTrue(hcChrome.isWinampClassicChrome)
        assertTrue(hcChrome.isBevelFrame)
        assertEquals(2.dp, hcChrome.borderWidth)
        assertNotNull(hcChrome.border)
        assertEquals(0.dp, hcChrome.elevation)
        assertEquals(DesktopShadowSpec.NONE, hcChrome.shadow)
        assertEquals(RoundedCornerShape(2.dp), hcChrome.actionButtonShape)
    }

    @Test
    fun win95PreservesSharpBevelFloaterChrome() {
        val palette = Palettes.byKey("win95_classic")
        val scheme = buildLinkpointColorScheme(palette, LayoutPacks.WIN95)
        val extra = buildLinkpointExtraColors(palette, LayoutPacks.WIN95, scheme)
        val look = LookResolver.resolve(LayoutPacks.WIN95, scheme, extra)
        val chrome = look.resolveFloaterChrome(isActive = true, isShaded = false)

        assertTrue(chrome.isBevelFrame)
        assertTrue(chrome.isTitlebarChrome)
        assertFalse(chrome.isWinampClassicChrome)
        assertEquals(RectangleShape, chrome.shape)
        assertNull(chrome.border)
        assertEquals(FloaterActionButtonStyle.BEVEL, chrome.actionButtonStyle)
        assertEquals(28.dp, chrome.actionButtonSize)
        assertEquals(RectangleShape, chrome.actionButtonShape)
        assertTrue(chrome.actionButtonUseBevel)
    }

    @Test
    fun ruleRailResolvesGeometricSteppedChromeAnd018EmTitleTracking() {
        val palette = Palettes.byKey("deco")
        val stdScheme = buildLinkpointColorScheme(palette, LayoutPacks.RULE_RAIL, highContrast = false)
        val stdExtra = buildLinkpointExtraColors(palette, LayoutPacks.RULE_RAIL, stdScheme, highContrast = false)
        val stdLook = LookResolver.resolve(LayoutPacks.RULE_RAIL, stdScheme, stdExtra, highContrast = false)

        for (isActive in listOf(true, false)) {
            for (isShaded in listOf(true, false)) {
                val chrome = stdLook.resolveFloaterChrome(isActive = isActive, isShaded = isShaded)
                assertEquals(DesktopHeaderStyle.GEOMETRIC_STEPPED, chrome.headerStyle)
                assertTrue(chrome.isGeometricStepped)
                assertFalse(chrome.isGlassChrome)
                assertFalse(chrome.isBevelFrame)
                assertEquals(0.dp, chrome.panelRadius)
                assertEquals(0.dp, chrome.controlRadius)
                assertEquals(RectangleShape, chrome.shape)
                assertEquals(RectangleShape, chrome.actionButtonShape)
                assertEquals(0.18f, chrome.titleLetterSpacingEm, 0.0001f)
            }
        }

        val hcScheme = buildLinkpointColorScheme(palette, LayoutPacks.RULE_RAIL, highContrast = true)
        val hcExtra = buildLinkpointExtraColors(palette, LayoutPacks.RULE_RAIL, hcScheme, highContrast = true)
        val hcLook = LookResolver.resolve(LayoutPacks.RULE_RAIL, hcScheme, hcExtra, highContrast = true)
        val hcChrome = hcLook.resolveFloaterChrome(isActive = true, isShaded = false)
        assertEquals(DesktopHeaderStyle.GEOMETRIC_STEPPED, hcChrome.headerStyle)
        assertTrue(hcChrome.isGeometricStepped)
        assertEquals(RectangleShape, hcChrome.shape)
        assertEquals(2.dp, hcChrome.borderWidth)
        assertEquals(0.18f, hcChrome.titleLetterSpacingEm, 0.0001f)
    }

    @Test
    fun promotedPacksMeetWcagContrastFloorsAcrossAllPalettesInStandardAndHighContrastModes() {
        val packs = listOf(LayoutPacks.COMPACT, LayoutPacks.PSP_XMB, LayoutPacks.WINAMP, LayoutPacks.RULE_RAIL)
        for (pack in packs) {
            for (palette in Palettes.ALL) {
                for (highContrast in listOf(false, true)) {
                    val textFloor = ColorContrast.textFloor(highContrast)
                    val chromeFloor = ColorContrast.chromeFloor(highContrast)
                    val scheme = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, scheme, highContrast = highContrast)
                    val look = LookResolver.resolve(pack, scheme, extra, highContrast = highContrast)

                    for (isActive in listOf(true, false)) {
                        val chrome = look.resolveFloaterChrome(isActive = isActive, isShaded = false)
                        val tag = "${pack.key} x ${palette.key} (hc=$highContrast, active=$isActive)"
                        val opaqueTitleBg = ColorContrast.compositeOver(chrome.titleBarBackground, chrome.windowSurface)

                        if (pack == LayoutPacks.RULE_RAIL) {
                            assertEquals(
                                "$tag RULE_RAIL titleLetterSpacingEm",
                                0.18f,
                                chrome.titleLetterSpacingEm,
                                0.0001f,
                            )
                            val accentContrast = ColorContrast.contrastRatio(chrome.headerAccentRuleColor, opaqueTitleBg)
                            assertTrue(
                                "$tag RULE_RAIL diamond/accent contrast $accentContrast < $chromeFloor",
                                accentContrast >= chromeFloor,
                            )
                        }

                        val titleContrast = ColorContrast.contrastRatio(chrome.titleBarForeground, opaqueTitleBg)
                        assertTrue(
                            "$tag titlebar text contrast $titleContrast < $textFloor",
                            titleContrast >= textFloor,
                        )

                        if (chrome.isPspXmbChrome && !highContrast) {
                            val sheenPeakStop = ColorContrast.WHITE.copy(alpha = 0.18f)
                            val sheenOklab = ColorContrast.compositeOver(sheenPeakStop, opaqueTitleBg)
                            val sheenSrgb = androidx.compose.ui.graphics.Color(
                                red = opaqueTitleBg.red + (ColorContrast.WHITE.red - opaqueTitleBg.red) * 0.18f,
                                green = opaqueTitleBg.green + (ColorContrast.WHITE.green - opaqueTitleBg.green) * 0.18f,
                                blue = opaqueTitleBg.blue + (ColorContrast.WHITE.blue - opaqueTitleBg.blue) * 0.18f,
                                alpha = 1f,
                            )
                            val titleSheenOklabContrast = ColorContrast.contrastRatio(chrome.titleBarForeground, sheenOklab)
                            assertTrue(
                                "$tag PSP XMB sheen (Oklab) titlebar text contrast $titleSheenOklabContrast < $textFloor",
                                titleSheenOklabContrast >= textFloor,
                            )
                            val titleSheenSrgbContrast = ColorContrast.contrastRatio(chrome.titleBarForeground, sheenSrgb)
                            assertTrue(
                                "$tag PSP XMB sheen (sRGB) titlebar text contrast $titleSheenSrgbContrast < $textFloor",
                                titleSheenSrgbContrast >= textFloor,
                            )
                            val translucentBtnFg = chrome.actionButtonForeground.copy(alpha = chrome.actionButtonAlpha)
                            for ((label, sheenBg) in listOf("Oklab" to sheenOklab, "sRGB" to sheenSrgb)) {
                                val btnOklabContrast = ColorContrast.contrastRatio(
                                    ColorContrast.compositeOver(translucentBtnFg, sheenBg),
                                    sheenBg,
                                )
                                assertTrue(
                                    "$tag PSP XMB sheen ($label) caption button Oklab contrast $btnOklabContrast < $textFloor",
                                    btnOklabContrast >= textFloor,
                                )
                                val btnSrgbContrast = ColorContrast.compositedContrastRatio(translucentBtnFg, sheenBg)
                                assertTrue(
                                    "$tag PSP XMB sheen ($label) caption button sRGB SrcOver contrast $btnSrgbContrast < $textFloor",
                                    btnSrgbContrast >= textFloor,
                                )
                            }
                        }

                        if (chrome.isWinampClassicChrome) {
                            assertTrue("$tag Winamp must enable single-bevel framing", chrome.isBevelFrame)
                            assertEquals("$tag Winamp elevation must be 0.dp", 0.dp, chrome.elevation)
                            assertEquals("$tag Winamp shadow must be NONE", DesktopShadowSpec.NONE, chrome.shadow)
                            assertEquals(
                                "$tag Winamp borderWidth",
                                if (highContrast) 2.dp else 1.5.dp,
                                chrome.borderWidth,
                            )
                            assertEquals(
                                "$tag Winamp caption button shape",
                                RoundedCornerShape(2.dp),
                                chrome.actionButtonShape,
                            )
                        }

                        if (chrome.isWinampClassicChrome && !highContrast) {
                            val topGrad = ColorContrast.compositeOver(
                                ColorContrast.WHITE.copy(alpha = 0.10f),
                                opaqueTitleBg,
                            )
                            val bottomGrad = ColorContrast.compositeOver(
                                ColorContrast.BLACK.copy(alpha = 0.28f),
                                opaqueTitleBg,
                            )
                            val midGrad = ColorContrast.blend(topGrad, bottomGrad, 0.5f)
                            assertTrue(
                                "$tag Winamp mid-gradient text contrast < $textFloor",
                                ColorContrast.contrastRatio(chrome.titleBarForeground, midGrad) >= textFloor,
                            )
                            val dividerContrast = ColorContrast.contrastRatio(
                                chrome.headerSecondaryRuleColor,
                                opaqueTitleBg,
                            )
                            assertTrue(
                                "$tag Winamp titlebar bottom divider contrast $dividerContrast < $chromeFloor",
                                dividerContrast >= chromeFloor,
                            )
                        }

                        val borderColor = requireNotNull(chrome.border?.brush as? SolidColor).value
                        val borderContrast = ColorContrast.contrastRatio(borderColor, chrome.windowSurface)
                        assertTrue(
                            "$tag border contrast $borderContrast < $chromeFloor",
                            borderContrast >= chromeFloor,
                        )

                        val compositedBtnFg = ColorContrast.compositeOver(
                            chrome.actionButtonForeground.copy(alpha = chrome.actionButtonAlpha),
                            opaqueTitleBg,
                        )
                        val btnContrast = ColorContrast.contrastRatio(compositedBtnFg, opaqueTitleBg)
                        assertTrue(
                            "$tag caption button contrast $btnContrast < $textFloor",
                            btnContrast >= textFloor,
                        )
                    }
                }
            }
        }
    }

    @Test
    fun pipBoyResolvesBracketsFrameAcrossStandardAndStylizedPalettesAndIsolatesOtherPacks() {
        assertTrue(isPipBoyLayout(LayoutPacks.PIP_BOY))
        val palettesToTest = listOf(
            "pipboy_green",
            "pipboy_amber",
            "pipboy_blue",
            "pipboy_white",
            "pipboy_manual",
            "vaporwave",
            "deco",
            "bauhaus",
            "paper",
            "aero",
            "lcars",
        )
        for (paletteKey in palettesToTest) {
            val palette = Palettes.byKey(paletteKey)
            for (highContrast in listOf(false, true)) {
                val scheme = buildLinkpointColorScheme(palette, LayoutPacks.PIP_BOY, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, LayoutPacks.PIP_BOY, scheme, highContrast = highContrast)
                val look = LookResolver.resolve(LayoutPacks.PIP_BOY, scheme, extra, highContrast = highContrast)
                for (isActive in listOf(true, false)) {
                    for (isShaded in listOf(true, false)) {
                        val tag = "pipboy × $paletteKey (hc=$highContrast active=$isActive shaded=$isShaded)"
                        val chrome = look.resolveFloaterChrome(isActive = isActive, isShaded = isShaded)
                        assertTrue("$tag must enable isPipBoyBracketsFrame", chrome.isPipBoyBracketsFrame)
                        assertFalse("$tag must not enable geometric stepped chrome", chrome.isGeometricStepped)
                        assertFalse("$tag must not enable glass chrome", chrome.isGlassChrome)
                        assertFalse("$tag must not enable orbital HUD chrome", chrome.isOrbitalHudChrome)
                        assertFalse("$tag must not enable cyberpunk ticks frame", chrome.isCyberpunkCornerTicksFrame)
                        assertFalse("$tag must not enable stargate tactical frame", chrome.isStargateTacticalFrame)
                        assertEquals("$tag must keep TERMINAL_BAR header", DesktopHeaderStyle.TERMINAL_BAR, chrome.headerStyle)
                        assertEquals("$tag must keep SHARP corners", DesktopCornerStyle.SHARP, chrome.cornerStyle)
                        assertEquals("$tag must keep 2dp panelRadius", 2.dp, chrome.panelRadius)
                        assertEquals(
                            "$tag must keep expected borderWidth",
                            if (highContrast) 2.dp else 1.5.dp,
                            chrome.borderWidth,
                        )
                        assertNotNull("$tag must preserve outer border", chrome.border)
                    }
                }
            }
        }

        val defaultPalette = Palettes.byKey("pipboy_green")
        for (pack in CanonicalLayoutPacks.ALL) {
            if (pack.key == LayoutPacks.PIP_BOY.key) continue
            assertFalse("${pack.key} must not match isPipBoyLayout", isPipBoyLayout(pack))
            val scheme = buildLinkpointColorScheme(defaultPalette, pack)
            val extra = buildLinkpointExtraColors(defaultPalette, pack, scheme)
            val look = LookResolver.resolve(pack, scheme, extra)
            val chrome = look.resolveFloaterChrome(isActive = true, isShaded = false)
            assertFalse("${pack.key} must not enable isPipBoyBracketsFrame", chrome.isPipBoyBracketsFrame)
        }
    }
}

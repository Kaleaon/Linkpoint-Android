package app.linkpoint.viewer.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp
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

    @Test
    fun terminalAndPipBoyNormalizeNeutralOutlinesAcrossAll64PalettesAndContrastModes() {
        val terminalPacks = listOf(LayoutPacks.TERMINAL, LayoutPacks.PIP_BOY)

        for (pack in terminalPacks) {
            for (highContrast in listOf(false, true)) {
                val chromeFloor = ColorContrast.chromeFloor(highContrast)
                for (palette in Palettes.ALL) {
                    val tag = "${pack.key}/${palette.key}[hc=$highContrast]"
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                    val look = LookResolver.resolve(pack, cs, extra, palette.effects, highContrast = highContrast)

                    assertEquals("$tag neutralOutlineColor", cs.outline, look.neutralOutlineColor)
                    assertEquals("$tag neutralOutlineVariantColor", cs.outlineVariant, look.neutralOutlineVariantColor)

                    val expectedControlBorder = look.resolveInteractiveBorderColor(look.controlBorder)

                    for ((label, neutralInput) in listOf(
                        "outline" to cs.outline,
                        "outlineVariant" to cs.outlineVariant,
                        "translucentOutlineVariant" to cs.outlineVariant.copy(alpha = 0.5f),
                    )) {
                        val resolved = look.resolveInteractiveBorderColor(neutralInput)
                        assertEquals("$tag $label must normalize to contrast-checked controlBorder", expectedControlBorder, resolved)
                        assertTrue(
                            "$tag $label must meet chrome contrast floor $chromeFloor against cardContrastSurface",
                            ColorContrast.compositedContrastRatio(resolved, look.cardContrastSurface) >= chromeFloor - 0.01,
                        )
                        assertTrue(
                            "$tag $label must meet chrome contrast floor $chromeFloor against panelSurface",
                            ColorContrast.compositedContrastRatio(resolved, look.panelSurface) >= chromeFloor - 0.01,
                        )

                        val stroke = look.borderStroke(color = neutralInput, width = 0.5.dp)
                        assertEquals("$tag $label borderStroke width clamped to controlBorderWidth", look.controlBorderWidth, stroke.width)
                        assertEquals("$tag $label borderStroke color", expectedControlBorder, (stroke.brush as SolidColor).value)
                    }

                    // Opt-out preserves neutral outline (still contrast-clamped when enforceContrast = true)
                    val optOutOutline = look.resolveInteractiveBorderColor(
                        color = cs.outlineVariant,
                        normalizeNeutralOutline = false,
                    )
                    val optOutStroke = look.borderStroke(
                        color = cs.outlineVariant,
                        normalizeNeutralOutline = false,
                    )
                    assertEquals("$tag opt-out borderStroke matches resolveInteractiveBorderColor", optOutOutline, (optOutStroke.brush as SolidColor).value)
                    assertTrue(
                        "$tag opt-out border still meets chrome contrast floor",
                        ColorContrast.compositedContrastRatio(optOutOutline, look.cardContrastSurface) >= chromeFloor - 0.01,
                    )

                    // Transparent, Unspecified, and contrast-exempt borders must not be remapped
                    assertEquals("$tag transparent preserved", Color.Transparent, look.resolveInteractiveBorderColor(Color.Transparent))
                    assertEquals("$tag unspecified preserved", Color.Unspecified, look.resolveInteractiveBorderColor(Color.Unspecified))
                    assertEquals(
                        "$tag enforceContrast=false outlineVariant preserved",
                        cs.outlineVariant.copy(alpha = 1f),
                        look.resolveInteractiveBorderColor(cs.outlineVariant, enforceContrast = false),
                    )
                    assertEquals(
                        "$tag enforceContrast=false outline preserved",
                        cs.outline.copy(alpha = 1f),
                        look.resolveInteractiveBorderColor(cs.outline, enforceContrast = false),
                    )

                    // Semantic accent borders must never be remapped (except when a palette
                    // aliases a semantic role to the exact same Color value as outline/outlineVariant,
                    // e.g. lcars_tng where outv == sec == 0xFFCC99CC)
                    val semanticColors = listOf(
                        "error" to cs.error,
                        "tertiary" to cs.tertiary,
                        "secondary" to cs.secondary,
                        "primaryContainer" to cs.primaryContainer,
                        "warn" to extra.warn,
                        "ok" to extra.ok,
                    )
                    for ((semanticLabel, semanticColor) in semanticColors) {
                        val aliasesOutline = semanticColor == cs.outline ||
                            semanticColor == cs.outlineVariant ||
                            semanticColor.copy(alpha = 1f) == cs.outline.copy(alpha = 1f) ||
                            semanticColor.copy(alpha = 1f) == cs.outlineVariant.copy(alpha = 1f)
                        if (!aliasesOutline) {
                            val withNorm = look.resolveInteractiveBorderColor(semanticColor, normalizeNeutralOutline = true)
                            val withoutNorm = look.resolveInteractiveBorderColor(semanticColor, normalizeNeutralOutline = false)
                            assertEquals("$tag semantic $semanticLabel must not be remapped", withoutNorm, withNorm)
                        }
                    }
                }
            }
        }
    }

    @Test
    fun terminalOptOutDiffersFromNormalizedPrimaryOnInkPalette() {
        val ink = Palettes.byKey("ink")
        val cs = buildLinkpointColorScheme(ink, LayoutPacks.TERMINAL, highContrast = false)
        val extra = buildLinkpointExtraColors(ink, LayoutPacks.TERMINAL, cs, highContrast = false)
        val look = LookResolver.resolve(LayoutPacks.TERMINAL, cs, extra, ink.effects, highContrast = false)

        val normalized = look.resolveInteractiveBorderColor(cs.outlineVariant, normalizeNeutralOutline = true)
        val optOut = look.resolveInteractiveBorderColor(cs.outlineVariant, normalizeNeutralOutline = false)

        assertEquals(look.controlBorder, normalized)
        assertNotEquals(look.controlBorder, optOut)
    }

    @Test
    fun nonTerminalPacksDoNotRemapNeutralOutlineBorders() {
        val nonTerminalPacks = LayoutPacks.ALL.filter { LookResolver.chromeProfileFor(it) != ChromeProfile.TERMINAL_CRT }
        assertTrue("Expected non-Terminal layout packs", nonTerminalPacks.isNotEmpty())
        val samplePalettes = listOf(Palettes.byKey("ink"), Palettes.ALL.first(), Palettes.ALL.last()).distinct()

        for (pack in nonTerminalPacks) {
            for (highContrast in listOf(false, true)) {
                for (palette in samplePalettes) {
                    val tag = "${pack.key}/${palette.key}[hc=$highContrast]"
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                    val look = LookResolver.resolve(pack, cs, extra, palette.effects, highContrast = highContrast)

                    for ((label, neutralInput) in listOf("outline" to cs.outline, "outlineVariant" to cs.outlineVariant)) {
                        val defaultResolved = look.resolveInteractiveBorderColor(neutralInput, normalizeNeutralOutline = true)
                        val optOutResolved = look.resolveInteractiveBorderColor(neutralInput, normalizeNeutralOutline = false)
                        assertEquals("$tag non-Terminal $label must remain unchanged", optOutResolved, defaultResolved)
                    }
                }
            }
        }
    }
}

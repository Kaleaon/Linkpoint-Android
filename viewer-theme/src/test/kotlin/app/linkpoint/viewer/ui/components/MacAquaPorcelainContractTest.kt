package app.linkpoint.viewer.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Pure-JVM 64-palette contract tests verifying:
 * - [app.linkpoint.viewer.theme.ResolvedLook.aquaPorcelainCardEnvelope] is populated for
 *   [SurfaceTreatment.AQUA_PORCELAIN] and included in `cardContrastBackdrops`.
 * - [resolveThemedSurfaceStyle] calibrates foregrounds against
 *   [ColorContrast.aquaPorcelainCompositeEnvelope] across all 64 palettes in standard and
 *   high-contrast modes.
 */
class MacAquaPorcelainContractTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun resolvedLookCardContrastBackdropsIncludeAquaPorcelainEnvelopeAcrossAll64Palettes() {
        assertTrue("Expected at least 64 canonical palettes", Palettes.ALL.size >= 64)
        val aquaPack = LayoutPacks.MAC_AQUA

        for (palette in Palettes.ALL) {
            val stdCs = buildLinkpointColorScheme(palette, aquaPack, highContrast = false)
            val stdExtra = buildLinkpointExtraColors(palette, aquaPack, stdCs, highContrast = false)
            val stdLook = LookResolver.resolve(aquaPack, stdCs, stdExtra, highContrast = false)

            assertEquals(SurfaceTreatment.AQUA_PORCELAIN, stdLook.surfaceTreatment)
            assertEquals(
                "${palette.key} aquaPorcelainCardEnvelope should contain 3 stops (base, highlight, shadow)",
                3,
                stdLook.aquaPorcelainCardEnvelope.size,
            )
            for (stop in stdLook.aquaPorcelainCardEnvelope) {
                assertTrue(
                    "${palette.key} cardContrastBackdrops must include aquaPorcelainCardEnvelope stop $stop",
                    stdLook.cardContrastBackdrops.contains(stop),
                )
            }

            val hcCs = buildLinkpointColorScheme(palette, aquaPack, highContrast = true)
            val hcExtra = buildLinkpointExtraColors(palette, aquaPack, hcCs, highContrast = true)
            val hcLook = LookResolver.resolve(aquaPack, hcCs, hcExtra, highContrast = true)
            assertEquals(SurfaceTreatment.STANDARD, hcLook.surfaceTreatment)
            assertTrue(
                "${palette.key} high-contrast mode should not include porcelain sheen envelope",
                hcLook.aquaPorcelainCardEnvelope.isEmpty(),
            )
        }
    }

    @Test
    fun resolveThemedSurfaceStyleCalibratesAgainstAquaPorcelainEnvelopeAcrossAll64Palettes() {
        assertTrue("Expected at least 64 canonical palettes", Palettes.ALL.size >= 64)
        val aquaPack = LayoutPacks.MAC_AQUA
        val roles = listOf(
            ThemedSurfaceRole.CARD,
            ThemedSurfaceRole.PANEL,
            ThemedSurfaceRole.VIEWPORT_OVERLAY,
            ThemedSurfaceRole.TILE,
            ThemedSurfaceRole.BADGE,
        )
        val epsilon = 0.01
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, aquaPack, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, aquaPack, cs, highContrast = highContrast)
                val look = LookResolver.resolve(aquaPack, cs, extra, highContrast = highContrast)
                val expectedFloor = look.textFloor
                val tag = "${palette.key}(hc=$highContrast)"

                for (role in roles) {
                    val style = resolveThemedSurfaceStyle(look = look, colorScheme = cs, role = role)
                    val base = if (style.containerColor.alpha < 1f) {
                        ColorContrast.compositeOver(style.containerColor, cs.surface)
                    } else {
                        style.containerColor
                    }
                    val backdrops = if (!highContrast) {
                        val isLightBackdrop = ColorContrast.isLightSurface(base)
                        ColorContrast.aquaPorcelainCompositeEnvelope(
                            base = base,
                            highlight = ColorContrast.aquaPorcelainHighlightFor(
                                colorScheme = cs,
                                isLightBackdrop = isLightBackdrop,
                                specularHighlight = look.specularHighlight,
                            ),
                            shadow = cs.scrim,
                            isLightBackdrop = isLightBackdrop,
                        )
                    } else {
                        listOf(base)
                    }
                    for ((idx, bg) in backdrops.withIndex()) {
                        val ratio = ColorContrast.contrastRatio(style.contentColor, bg)
                        if (ratio + epsilon < expectedFloor) {
                            failures += "$tag role=$role stop=$idx ratio=${"%.2f".format(ratio)}:1 < $expectedFloor:1"
                        }
                    }
                }

                // Custom containers including dark inverseSurface on light palettes
                for ((label, container) in listOf(
                    "inverseSurface" to cs.inverseSurface,
                    "primaryContainer" to cs.primaryContainer,
                    "surfaceContainerHigh" to cs.surfaceContainerHigh,
                )) {
                    val style = resolveThemedSurfaceStyle(
                        look = look,
                        colorScheme = cs,
                        role = ThemedSurfaceRole.CARD,
                        containerColor = container,
                        allowNeutralCardFillNormalization = false,
                    )
                    val base = style.containerColor.copy(alpha = 1f)
                    val backdrops = if (!highContrast) {
                        val isLightBackdrop = ColorContrast.isLightSurface(base)
                        ColorContrast.aquaPorcelainCompositeEnvelope(
                            base = base,
                            highlight = ColorContrast.aquaPorcelainHighlightFor(
                                colorScheme = cs,
                                isLightBackdrop = isLightBackdrop,
                                specularHighlight = look.specularHighlight,
                            ),
                            shadow = cs.scrim,
                            isLightBackdrop = isLightBackdrop,
                        )
                    } else {
                        listOf(base)
                    }
                    val maxAchievable = maxOf(
                        backdrops.minOf { ColorContrast.contrastRatio(Color.White, it) },
                        backdrops.minOf { ColorContrast.contrastRatio(Color.Black, it) },
                    )
                    val effectiveFloor = if (label == "primaryContainer") {
                        minOf(expectedFloor, maxAchievable)
                    } else {
                        expectedFloor
                    }
                    for ((idx, bg) in backdrops.withIndex()) {
                        val ratio = ColorContrast.contrastRatio(style.contentColor, bg)
                        if (ratio + epsilon < effectiveFloor) {
                            failures += "$tag custom=$label stop=$idx ratio=${"%.2f".format(ratio)}:1 < ${"%.2f".format(effectiveFloor)}:1"
                        }
                    }
                }
            }
        }

        assertTrue(
            "Aqua porcelain resolveThemedSurfaceStyle contrast failures (${failures.size}):\n" +
                failures.take(30).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun porcelainModifierDistinguishesPaintBaseFillFlag() {
        val baseModifier = androidx.compose.ui.Modifier.macAquaPorcelainSurface(
            cornerRadius = 12.dp,
            containerColor = Color.White,
            paintBaseFill = false,
        )
        val fillModifier = androidx.compose.ui.Modifier.macAquaPorcelainSurface(
            cornerRadius = 12.dp,
            containerColor = Color.White,
            paintBaseFill = true,
        )
        val fillModifierCopy = androidx.compose.ui.Modifier.macAquaPorcelainSurface(
            cornerRadius = 12.dp,
            containerColor = Color.White,
            paintBaseFill = true,
        )
        assertNotEquals(baseModifier, fillModifier)
        assertEquals(fillModifier, fillModifierCopy)
        assertFalse(baseModifier == fillModifier)
    }

    @Test
    fun surfaceContrastBackdropsHandlesEverySurfaceTreatmentAndHighContrastMode() {
        val palette = Palettes.byKey("aqua_pinstripe")
        val cs = buildLinkpointColorScheme(palette, LayoutPacks.MAC_AQUA, highContrast = false)
        val extra = buildLinkpointExtraColors(palette, LayoutPacks.MAC_AQUA, cs, highContrast = false)
        val base = cs.surfaceContainerHigh
        val frostedSample = listOf(cs.surfaceContainerLow, cs.surfaceContainerHighest)

        for (treatment in SurfaceTreatment.entries) {
            val stdStops = ColorContrast.surfaceContrastBackdrops(
                baseSurface = base,
                surfaceTreatment = treatment,
                colorScheme = cs,
                highContrast = false,
                specularHighlight = extra.specularHighlight,
                frostedBackdrops = frostedSample,
            )
            assertTrue("$treatment standard stops must contain opaque base", stdStops.contains(base.copy(alpha = 1f)))
            when (treatment) {
                SurfaceTreatment.STANDARD,
                SurfaceTreatment.BEVEL,
                -> assertEquals("$treatment should only return opaque base", listOf(base.copy(alpha = 1f)), stdStops)

                SurfaceTreatment.GLOSS -> {
                    val expectedGloss = ColorContrast.aeroGlossCompositedSurface(base, extra.specularHighlight)
                    assertTrue("GLOSS must include aeroGlossCompositedSurface", stdStops.contains(expectedGloss))
                }

                SurfaceTreatment.FROSTED -> {
                    assertTrue("FROSTED must include frostedBackdrops", stdStops.containsAll(frostedSample))
                }

                SurfaceTreatment.AQUA_PORCELAIN -> {
                    val isLightBackdrop = ColorContrast.isLightSurface(base)
                    val expectedEnvelope = ColorContrast.aquaPorcelainCompositeEnvelope(
                        base = base,
                        highlight = ColorContrast.aquaPorcelainHighlightFor(
                            colorScheme = cs,
                            isLightBackdrop = isLightBackdrop,
                            specularHighlight = extra.specularHighlight,
                        ),
                        shadow = cs.scrim,
                        isLightBackdrop = isLightBackdrop,
                    )
                    assertTrue("AQUA_PORCELAIN must include porcelain envelope", stdStops.containsAll(expectedEnvelope))
                }
            }

            val hcStops = ColorContrast.surfaceContrastBackdrops(
                baseSurface = base,
                surfaceTreatment = treatment,
                colorScheme = cs,
                highContrast = true,
                specularHighlight = extra.specularHighlight,
                frostedBackdrops = frostedSample,
            )
            assertEquals(
                "$treatment in high-contrast mode must return only opaque base",
                listOf(base.copy(alpha = 1f)),
                hcStops,
            )
        }
    }

    @Test
    fun macAquaChipAndDisabledButtonTokensPassContrastAcrossAll64Palettes() {
        assertEquals("Expected 64 canonical palettes", 64, Palettes.ALL.size)
        val aquaPack = LayoutPacks.MAC_AQUA
        val epsilon = 0.01
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, aquaPack, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, aquaPack, cs, highContrast = highContrast)
                val look = LookResolver.resolve(aquaPack, cs, extra, palette.effects, highContrast = highContrast)
                val stateTokens = ThemedControlStateTokens.resolve(
                    look = look,
                    colorScheme = cs,
                    highContrast = highContrast,
                )
                val tag = "${palette.key}(hc=$highContrast)"
                val textFloor = ColorContrast.textFloor(highContrast)
                val chromeFloor = ColorContrast.chromeFloor(highContrast)
                val disabledBorderFloor = if (highContrast) {
                    ColorContrast.WCAG_HIGH_CONTRAST_CHROME
                } else {
                    ThemedControlStateTokens.DISABLED_BORDER_MIN_CONTRAST
                }

                // Chip inactive foreground and border vs porcelain envelope of chipInactiveContainer
                val chipBackdrops = look.contrastBackdropsFor(
                    baseSurface = look.chipInactiveContainer,
                    colorScheme = cs,
                    highContrast = highContrast,
                )
                for ((idx, bg) in chipBackdrops.withIndex()) {
                    val fgRatio = ColorContrast.contrastRatio(look.chipInactiveContent, bg)
                    if (fgRatio + epsilon < textFloor) {
                        failures += "$tag chipInactiveContent stop=$idx ${"%.2f".format(fgRatio)}:1 < $textFloor:1"
                    }
                    val borderRatio = ColorContrast.contrastRatio(look.chipBorderColor, bg)
                    if (borderRatio + epsilon < chromeFloor) {
                        failures += "$tag chipBorderColor stop=$idx ${"%.2f".format(borderRatio)}:1 < $chromeFloor:1"
                    }
                }

                // Disabled outlined/text buttons vs card porcelain envelope + surface
                val cardBackdrops = (
                    look.contrastBackdropsFor(
                        baseSurface = look.cardContrastSurface,
                        colorScheme = cs,
                        highContrast = highContrast,
                        extraAquaPorcelainBackdrops = look.aquaPorcelainCardEnvelope,
                    ) + cs.surface.copy(alpha = 1f)
                    ).distinct()
                for ((idx, bg) in cardBackdrops.withIndex()) {
                    val outlinedContentRatio = ColorContrast.contrastRatio(stateTokens.buttonOutlinedDisabledContentColor, bg)
                    if (outlinedContentRatio + epsilon < chromeFloor) {
                        failures += "$tag buttonOutlinedDisabledContent stop=$idx ${"%.2f".format(outlinedContentRatio)}:1 < $chromeFloor:1"
                    }
                    val outlinedBorderRatio = ColorContrast.contrastRatio(stateTokens.buttonOutlinedDisabledBorderColor, bg)
                    if (outlinedBorderRatio + epsilon < disabledBorderFloor) {
                        failures += "$tag buttonOutlinedDisabledBorder stop=$idx ${"%.2f".format(outlinedBorderRatio)}:1 < $disabledBorderFloor:1"
                    }
                    val textBtnContentRatio = ColorContrast.contrastRatio(stateTokens.buttonTextDisabledContentColor, bg)
                    if (textBtnContentRatio + epsilon < chromeFloor) {
                        failures += "$tag buttonTextDisabledContent stop=$idx ${"%.2f".format(textBtnContentRatio)}:1 < $chromeFloor:1"
                    }
                }

                // Disabled icon button vs card, surface, surfaceContainer, and surfaceContainerHigh porcelain envelopes
                val iconBackdrops = (
                    cardBackdrops +
                        look.contrastBackdropsFor(cs.surfaceContainer, cs, highContrast = highContrast) +
                        look.contrastBackdropsFor(cs.surfaceContainerHigh, cs, highContrast = highContrast)
                    ).distinct()
                for ((idx, bg) in iconBackdrops.withIndex()) {
                    val iconRatio = ColorContrast.contrastRatio(stateTokens.iconButtonDisabledContentColor, bg)
                    if (iconRatio + epsilon < chromeFloor) {
                        failures += "$tag iconButtonDisabledContent stop=$idx ${"%.2f".format(iconRatio)}:1 < $chromeFloor:1"
                    }
                }
            }
        }

        assertTrue(
            "Mac Aqua chip & disabled button contrast failures (${failures.size}):\n" +
                failures.take(30).joinToString("\n"),
            failures.isEmpty(),
        )
    }
}

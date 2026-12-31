package app.linkpoint.viewer.theme

import androidx.compose.ui.graphics.Color
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Pure-JVM 64-palette contract test verifying [ResolvedLook.aquaPorcelainCardEnvelope],
 * [ResolvedLook.cardContrastBackdrops], [LookResolver] Aqua porcelain button/chip tokens,
 * and [resolveThemedSurfaceStyle] under [SurfaceTreatment.AQUA_PORCELAIN] in standard (4.5:1)
 * and high-contrast (7.0:1) modes.
 */
class MacAquaPorcelainContrastEnvelopeTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val contrastTolerance = 0.01

    @Test
    fun all64PalettesWireAquaPorcelainEnvelopeAndMeetContrastFloors() {
        assertEquals(64, Palettes.ALL.size)
        val pack = LayoutPacks.MAC_AQUA
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (highContrast in listOf(false, true)) {
                val tag = "${palette.key}(hc=$highContrast)"
                val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                val look = LookResolver.resolve(
                    layout = pack,
                    colorScheme = cs,
                    extra = extra,
                    paletteEffects = palette.effects,
                    paletteDesktopAdaptation = palette.desktopAdaptation,
                    highContrast = highContrast,
                )
                val textFloor = ColorContrast.textFloor(highContrast)
                val chromeFloor = ColorContrast.chromeFloor(highContrast)
                val isAquaPorcelain = look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN

                val expectedCardEnvelope = if (isAquaPorcelain) {
                    val isLightCard = ColorContrast.isLightSurface(look.cardContrastSurface)
                    ColorContrast.aquaPorcelainCompositeEnvelope(
                        base = look.cardContrastSurface,
                        highlight = ColorContrast.aquaPorcelainHighlightFor(
                            colorScheme = cs,
                            isLightBackdrop = isLightCard,
                            specularHighlight = extra.specularHighlight,
                        ),
                        shadow = cs.scrim,
                        isLightBackdrop = isLightCard,
                    )
                } else {
                    listOf(look.cardContrastSurface)
                }

                if (isAquaPorcelain) {
                    if (look.aquaPorcelainCardEnvelope != expectedCardEnvelope) {
                        failures += "$tag aquaPorcelainCardEnvelope mismatch"
                    }
                    if (!look.cardContrastBackdrops.containsAll(expectedCardEnvelope)) {
                        failures += "$tag cardContrastBackdrops missing aquaPorcelainCardEnvelope entries"
                    }
                } else if (look.aquaPorcelainCardEnvelope.isNotEmpty()) {
                    failures += "$tag high-contrast look must have empty aquaPorcelainCardEnvelope"
                }

                for (bg in expectedCardEnvelope) {
                    val cardFgRatio = ColorContrast.contrastRatio(look.cardContentColor, bg)
                    if (cardFgRatio < textFloor - contrastTolerance) {
                        failures += "$tag cardContentColor ${"%.2f".format(cardFgRatio)}:1 < $textFloor"
                    }
                    val textBtnRatio = ColorContrast.contrastRatio(look.textButtonContent, bg)
                    if (textBtnRatio < textFloor - contrastTolerance) {
                        failures += "$tag textButtonContent ${"%.2f".format(textBtnRatio)}:1 < $textFloor"
                    }
                    val outlinedFgRatio = ColorContrast.contrastRatio(look.outlinedButtonContent, bg)
                    if (outlinedFgRatio < textFloor - contrastTolerance) {
                        failures += "$tag outlinedButtonContent ${"%.2f".format(outlinedFgRatio)}:1 < $textFloor"
                    }
                    val outlinedBorderRatio = ColorContrast.contrastRatio(look.outlinedButtonBorder, bg)
                    if (outlinedBorderRatio < chromeFloor - contrastTolerance) {
                        failures += "$tag outlinedButtonBorder ${"%.2f".format(outlinedBorderRatio)}:1 < $chromeFloor"
                    }
                }

                // Unselected chip porcelain envelope
                val chipEnvelope = if (isAquaPorcelain) {
                    val isLightChip = ColorContrast.isLightSurface(look.chipInactiveContainer)
                    ColorContrast.aquaPorcelainCompositeEnvelope(
                        base = look.chipInactiveContainer,
                        highlight = ColorContrast.aquaPorcelainHighlightFor(
                            colorScheme = cs,
                            isLightBackdrop = isLightChip,
                            specularHighlight = extra.specularHighlight,
                        ),
                        shadow = cs.scrim,
                        isLightBackdrop = isLightChip,
                    )
                } else {
                    listOf(look.chipInactiveContainer)
                }
                for (bg in chipEnvelope) {
                    val chipFgRatio = ColorContrast.contrastRatio(look.chipInactiveContent, bg)
                    if (chipFgRatio < textFloor - contrastTolerance) {
                        failures += "$tag chipInactiveContent ${"%.2f".format(chipFgRatio)}:1 < $textFloor"
                    }
                    val chipBorderRatio = ColorContrast.contrastRatio(look.chipBorderColor, bg)
                    if (chipBorderRatio < chromeFloor - contrastTolerance) {
                        failures += "$tag chipBorderColor ${"%.2f".format(chipBorderRatio)}:1 < $chromeFloor"
                    }
                }

                // resolveThemedSurfaceStyle for default and non-default container surfaces
                val surfaces = listOf(
                    "defaultCard" to null,
                    "surface" to cs.surface,
                    "surfaceContainerHigh" to cs.surfaceContainerHigh,
                    "surfaceContainerLow" to cs.surfaceContainerLow,
                    "secondaryContainer" to cs.secondaryContainer,
                    "errorContainer" to cs.errorContainer,
                )
                for ((surfaceName, containerColor) in surfaces) {
                    val style = resolveThemedSurfaceStyle(
                        look = look,
                        colorScheme = cs,
                        role = ThemedSurfaceRole.CARD,
                        containerColor = containerColor,
                    )
                    val base = style.containerColor.copy(alpha = 1f)
                    val envelope = if (isAquaPorcelain) {
                        val isLight = ColorContrast.isLightSurface(base)
                        ColorContrast.aquaPorcelainCompositeEnvelope(
                            base = base,
                            highlight = ColorContrast.aquaPorcelainHighlightFor(
                                colorScheme = cs,
                                isLightBackdrop = isLight,
                                specularHighlight = look.specularHighlight,
                            ),
                            shadow = cs.scrim,
                            isLightBackdrop = isLight,
                        )
                    } else {
                        listOf(base)
                    }
                    val maxAchievable = maxOf(
                        envelope.minOf { ColorContrast.contrastRatio(Color.White, it) },
                        envelope.minOf { ColorContrast.contrastRatio(Color.Black, it) },
                    )
                    val requiredFloor = if (surfaceName == "secondaryContainer" || surfaceName == "errorContainer") {
                        minOf(textFloor, maxAchievable)
                    } else {
                        textFloor
                    }
                    for (bg in envelope) {
                        val ratio = ColorContrast.contrastRatio(style.contentColor, bg)
                        if (ratio < requiredFloor - contrastTolerance) {
                            failures += "$tag resolveThemedSurfaceStyle[$surfaceName] ${"%.2f".format(ratio)}:1 < ${"%.2f".format(requiredFloor)}"
                        }
                    }
                }
            }
        }

        assertTrue(
            "MacAquaPorcelainContrastEnvelope 64-palette failures (${failures.size}):\n" +
                failures.take(40).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun aquaPinstripeCanonicalPairsPassWcagAaOverPorcelainEnvelopes() {
        val pack = LayoutPacks.MAC_AQUA
        val palette = Palettes.byKey("aqua_pinstripe")
        val cs = buildLinkpointColorScheme(palette, pack, highContrast = false)
        val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = false)
        val look = LookResolver.resolve(
            layout = pack,
            colorScheme = cs,
            extra = extra,
            paletteEffects = palette.effects,
            paletteDesktopAdaptation = palette.desktopAdaptation,
            highContrast = false,
        )

        val pairs = listOf(
            Triple("pri on surf", cs.primary, cs.surface),
            Triple("pri on surf2", cs.primary, cs.surfaceContainerHigh),
            Triple("err on surf2", cs.error, cs.surfaceContainerHigh),
        )
        for ((label, fg, bgSurface) in pairs) {
            val isLight = ColorContrast.isLightSurface(bgSurface)
            val envelope = ColorContrast.aquaPorcelainCompositeEnvelope(
                base = bgSurface,
                highlight = ColorContrast.aquaPorcelainHighlightFor(
                    colorScheme = cs,
                    isLightBackdrop = isLight,
                    specularHighlight = look.specularHighlight,
                ),
                shadow = cs.scrim,
                isLightBackdrop = isLight,
            )
            val calibrated = ColorContrast.ensureMinContrastAgainstAll(
                fg = fg,
                backgrounds = envelope,
                minRatio = look.textFloor,
            )
            for (bg in envelope) {
                val ratio = ColorContrast.contrastRatio(calibrated, bg)
                assertTrue(
                    "aqua_pinstripe $label calibrated contrast ${"%.2f".format(ratio)}:1 must be >= 4.5:1",
                    ratio >= ColorContrast.WCAG_AA_TEXT - contrastTolerance,
                )
            }
        }
    }
}

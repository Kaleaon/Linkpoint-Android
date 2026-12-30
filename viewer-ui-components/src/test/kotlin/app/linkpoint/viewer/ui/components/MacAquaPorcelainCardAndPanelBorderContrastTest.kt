package app.linkpoint.viewer.ui.components

import androidx.compose.material3.Typography
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Pure-JVM 64-palette + unclamped custom [androidx.compose.material3.ColorScheme] contract test
 * verifying Mac Aqua porcelain and pinstripe envelope calibration in [LookResolver]
 * (`cardContentColor`, `cardBorder`, `panelBorder`) and [resolvePanelChromeBorder].
 */
class MacAquaPorcelainCardAndPanelBorderContrastTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val contrastTolerance = 0.01

    private fun aquaPacks() = LayoutPacks.ALL.filter {
        LookResolver.surfaceTreatmentFor(it) == SurfaceTreatment.AQUA_PORCELAIN
    }.also { packs ->
        assertTrue("Expected at least one AQUA_PORCELAIN layout pack", packs.isNotEmpty())
    }

    @Test
    fun all64CanonicalPalettesPassMacAquaCardAndPanelBorderContrastInStandardAndHighContrastModes() {
        assertEquals(64, Palettes.ALL.size)
        val typography = Typography()
        val failures = mutableListOf<String>()

        for (pack in aquaPacks()) {
            for (palette in Palettes.ALL) {
                for (highContrast in listOf(false, true)) {
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, highContrast = highContrast)
                    val look = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)
                    val textFloor = ColorContrast.textFloor(highContrast)
                    val chromeFloor = ColorContrast.chromeFloor(highContrast)
                    val tag = "${pack.key}/${palette.key}(hc=$highContrast)"

                    if (highContrast) {
                        if (look.surfaceTreatment != SurfaceTreatment.STANDARD) {
                            failures += "$tag/surfaceTreatment expected STANDARD, got ${look.surfaceTreatment}"
                        }
                        if (look.panelSurface.alpha != 1f) {
                            failures += "$tag/panelSurface.alpha expected 1f, got ${look.panelSurface.alpha}"
                        }
                    } else if (look.surfaceTreatment != SurfaceTreatment.AQUA_PORCELAIN) {
                        failures += "$tag/surfaceTreatment expected AQUA_PORCELAIN, got ${look.surfaceTreatment}"
                    }

                    val cardBase = look.cardContrastSurface.copy(alpha = 1f)
                    val elevatedBase = cs.surfaceContainerHigh.copy(alpha = 1f)
                    val cardContentEnvelope = if (highContrast) {
                        listOf(cardBase)
                    } else {
                        val isLight = ColorContrast.isLightSurface(cardBase)
                        ColorContrast.aquaPorcelainCompositeEnvelope(
                            base = cardBase,
                            highlight = ColorContrast.aquaPorcelainHighlightFor(cs, isLight, look.specularHighlight),
                            shadow = cs.scrim,
                            isLightBackdrop = isLight,
                        )
                    }
                    for (bg in cardContentEnvelope) {
                        val ratio = ColorContrast.contrastRatio(look.cardContentColor, bg)
                        if (ratio < textFloor - contrastTolerance) {
                            failures += "$tag/cardContentColor: ${"%.2f".format(ratio)}:1 < $textFloor"
                        }
                    }

                    val cardBorderColor = (look.cardBorder?.brush as? SolidColor)?.value
                    val panelBorderColor = (look.panelBorder?.brush as? SolidColor)?.value
                    if (cardBorderColor == null) failures += "$tag/cardBorder was null"
                    if (panelBorderColor == null) failures += "$tag/panelBorder was null"

                    val cardAndPanelBorderEnvelope = if (highContrast) {
                        listOf(cardBase, look.panelSurface.copy(alpha = 1f)).distinct()
                    } else {
                        val bases = buildList {
                            add(cardBase)
                            add(elevatedBase)
                            if (look.panelSurface.alpha < 1f) {
                                add(ColorContrast.compositeOver(look.panelSurface, ColorContrast.BLACK))
                                add(ColorContrast.compositeOver(look.panelSurface, ColorContrast.WHITE))
                            } else {
                                add(look.panelSurface.copy(alpha = 1f))
                            }
                        }.distinct()
                        bases.flatMap { base ->
                            val isLight = ColorContrast.isLightSurface(base)
                            ColorContrast.aquaPorcelainCompositeEnvelope(
                                base = base,
                                highlight = ColorContrast.aquaPorcelainHighlightFor(cs, isLight, look.specularHighlight),
                                shadow = cs.scrim,
                                isLightBackdrop = isLight,
                            )
                        }.distinct()
                    }
                    for (bg in cardAndPanelBorderEnvelope) {
                        if (cardBorderColor != null) {
                            val ratio = ColorContrast.contrastRatio(cardBorderColor, bg)
                            if (ratio < chromeFloor - contrastTolerance) {
                                failures += "$tag/cardBorder: ${"%.2f".format(ratio)}:1 < $chromeFloor"
                            }
                        }
                        if (panelBorderColor != null) {
                            val ratio = ColorContrast.contrastRatio(panelBorderColor, bg)
                            if (ratio < chromeFloor - contrastTolerance) {
                                failures += "$tag/panelBorder: ${"%.2f".format(ratio)}:1 < $chromeFloor"
                            }
                        }
                    }

                    val panelStyle = panelChromeStyle(
                        pack = pack,
                        accentColor = cs.primary,
                        colorScheme = cs,
                        typography = typography,
                        extra = extra,
                        resolvedLook = look,
                        glassEnabled = true,
                    )
                    val resolvedPanelBorder = resolvePanelChromeBorder(
                        pack = pack,
                        resolved = look,
                        colorScheme = cs,
                        accentColor = cs.primary,
                        containerColor = panelStyle.containerColor,
                        glassEnabled = true,
                    )
                    val panelChromeBorderColor = (resolvedPanelBorder?.brush as? SolidColor)?.value
                    if (panelChromeBorderColor == null) {
                        failures += "$tag/resolvePanelChromeBorder was null"
                    } else {
                        val effectivePanelSurface = if (panelStyle.containerColor.alpha == 0f) {
                            look.panelSurface
                        } else {
                            panelStyle.containerColor
                        }
                        val panelChromeEnvelope = if (highContrast) {
                            listOf(effectivePanelSurface.copy(alpha = 1f), elevatedBase).distinct()
                        } else {
                            val bases = buildList {
                                add(effectivePanelSurface.copy(alpha = 1f))
                                if (effectivePanelSurface.alpha < 1f) {
                                    add(ColorContrast.compositeOver(effectivePanelSurface, ColorContrast.BLACK))
                                    add(ColorContrast.compositeOver(effectivePanelSurface, ColorContrast.WHITE))
                                }
                                add(elevatedBase)
                            }.distinct()
                            val porcelainStops = bases.flatMap { base ->
                                val isLight = ColorContrast.isLightSurface(base)
                                ColorContrast.aquaPorcelainCompositeEnvelope(
                                    base = base,
                                    highlight = ColorContrast.aquaPorcelainHighlightFor(cs, isLight, look.specularHighlight),
                                    shadow = cs.scrim,
                                    isLightBackdrop = isLight,
                                )
                            }
                            val pinstripeStops = ColorContrast.macAquaPinstripeCompositeEnvelope(
                                base = elevatedBase,
                                stripeColor = cs.onSurface,
                            )
                            (porcelainStops + pinstripeStops).distinct()
                        }
                        for (bg in panelChromeEnvelope) {
                            val ratio = ColorContrast.contrastRatio(panelChromeBorderColor, bg)
                            if (ratio < chromeFloor - contrastTolerance) {
                                failures += "$tag/resolvePanelChromeBorder: ${"%.2f".format(ratio)}:1 < $chromeFloor"
                            }
                        }
                    }
                }
            }
        }

        assertTrue(
            "Mac Aqua card/panel contrast failures (${failures.size}):\n" +
                failures.take(30).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun unclampedCustomColorSchemesPassMacAquaCardAndPanelBorderContrast() {
        val pack = aquaPacks().first()
        val typography = Typography()
        val darkBase = Palettes.byKey("stargate_sg1")
        val lightBase = Palettes.byKey("liquid_glass")

        val fixtures = listOf(
            "custom_dark_unclamped" to buildLinkpointColorScheme(darkBase, pack).copy(
                surface = Color(0xFF141820),
                surfaceContainerLow = Color(0xFF1A202B),
                surfaceContainerHigh = Color(0xFF232B3A),
                onSurface = Color(0xFF566074),
                onBackground = Color(0xFF566074),
                outlineVariant = Color(0xFF2D3648),
            ) to buildLinkpointExtraColors(darkBase, pack),
            "custom_light_unclamped" to buildLinkpointColorScheme(lightBase, pack).copy(
                surface = Color(0xFFECEFF4),
                surfaceContainerLow = Color(0xFFE5EAF0),
                surfaceContainerHigh = Color(0xFFD8DFE8),
                onSurface = Color(0xFF8C96A6),
                onBackground = Color(0xFF8C96A6),
                outlineVariant = Color(0xFFC5CDD8),
            ) to buildLinkpointExtraColors(lightBase, pack),
        )

        for ((nameAndScheme, extra) in fixtures) {
            val (name, customCs) = nameAndScheme
            for (highContrast in listOf(false, true)) {
                val look = LookResolver.resolve(pack, customCs, extra, highContrast = highContrast)
                val textFloor = ColorContrast.textFloor(highContrast)
                val chromeFloor = ColorContrast.chromeFloor(highContrast)
                val cardBase = look.cardContrastSurface.copy(alpha = 1f)
                val elevatedBase = customCs.surfaceContainerHigh.copy(alpha = 1f)

                val cardEnvelope = if (highContrast) {
                    listOf(cardBase)
                } else {
                    val isLight = ColorContrast.isLightSurface(cardBase)
                    ColorContrast.aquaPorcelainCompositeEnvelope(
                        base = cardBase,
                        highlight = ColorContrast.aquaPorcelainHighlightFor(customCs, isLight, look.specularHighlight),
                        shadow = customCs.scrim,
                        isLightBackdrop = isLight,
                    )
                }
                for (bg in cardEnvelope) {
                    assertTrue(
                        "$name(hc=$highContrast) cardContentColor < $textFloor",
                        ColorContrast.contrastRatio(look.cardContentColor, bg) >= textFloor - contrastTolerance,
                    )
                }

                val cardBorderColor = (look.cardBorder?.brush as? SolidColor)?.value
                val panelBorderColor = (look.panelBorder?.brush as? SolidColor)?.value
                assertNotNull(cardBorderColor)
                assertNotNull(panelBorderColor)
                for (bg in cardEnvelope) {
                    assertTrue(
                        "$name(hc=$highContrast) cardBorder < $chromeFloor",
                        ColorContrast.contrastRatio(cardBorderColor!!, bg) >= chromeFloor - contrastTolerance,
                    )
                    assertTrue(
                        "$name(hc=$highContrast) panelBorder < $chromeFloor",
                        ColorContrast.contrastRatio(panelBorderColor!!, bg) >= chromeFloor - contrastTolerance,
                    )
                }

                val panelStyle = panelChromeStyle(
                    pack = pack,
                    accentColor = customCs.primary,
                    colorScheme = customCs,
                    typography = typography,
                    extra = extra,
                    resolvedLook = look,
                    glassEnabled = true,
                )
                val panelChromeBorder = resolvePanelChromeBorder(
                    pack = pack,
                    resolved = look,
                    colorScheme = customCs,
                    accentColor = customCs.primary,
                    containerColor = panelStyle.containerColor,
                    glassEnabled = true,
                )
                val borderColor = (panelChromeBorder?.brush as? SolidColor)?.value
                assertNotNull(borderColor)

                val effectivePanelSurface = if (panelStyle.containerColor.alpha == 0f) {
                    look.panelSurface
                } else {
                    panelStyle.containerColor
                }
                val panelEnvelope = if (highContrast) {
                    listOf(effectivePanelSurface.copy(alpha = 1f), elevatedBase).distinct()
                } else {
                    val bases = listOf(
                        effectivePanelSurface.copy(alpha = 1f),
                        ColorContrast.compositeOver(effectivePanelSurface, ColorContrast.BLACK),
                        ColorContrast.compositeOver(effectivePanelSurface, ColorContrast.WHITE),
                        elevatedBase,
                    ).distinct()
                    val porcelainStops = bases.flatMap { base ->
                        val isLight = ColorContrast.isLightSurface(base)
                        ColorContrast.aquaPorcelainCompositeEnvelope(
                            base = base,
                            highlight = ColorContrast.aquaPorcelainHighlightFor(customCs, isLight, look.specularHighlight),
                            shadow = customCs.scrim,
                            isLightBackdrop = isLight,
                        )
                    }
                    val pinstripeStops = ColorContrast.macAquaPinstripeCompositeEnvelope(
                        base = elevatedBase,
                        stripeColor = customCs.onSurface,
                    )
                    (porcelainStops + pinstripeStops).distinct()
                }
                for (bg in panelEnvelope) {
                    assertTrue(
                        "$name(hc=$highContrast) resolvePanelChromeBorder < $chromeFloor",
                        ColorContrast.contrastRatio(borderColor!!, bg) >= chromeFloor - contrastTolerance,
                    )
                }
            }
        }
    }
}

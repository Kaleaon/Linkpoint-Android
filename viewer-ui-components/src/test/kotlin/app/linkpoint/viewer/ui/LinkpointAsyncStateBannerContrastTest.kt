package app.linkpoint.viewer.ui

import androidx.compose.ui.graphics.Color
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.resolveAsyncEmptyTextColor
import app.linkpoint.viewer.ui.components.resolveEffectiveHostBackdropColor
import app.linkpoint.viewer.ui.components.resolveThemedInlineStatusBannerForegroundColors
import app.linkpoint.viewer.ui.components.resolveThemedInlineStatusBannerSurfaceStyle
import app.linkpoint.viewer.ui.components.resolveThemedSurfacePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Pure-JVM contrast and surface-chrome coverage for the async banner states delegated to
 * [app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner] (`Error`/`TimedOut` via
 * [StatusBadgeTone.ERROR], `Success` via [StatusBadgeTone.PRIMARY]) and calibrated
 * [app.linkpoint.viewer.ui.components.AsyncLoadState.Empty] text across all 21 layout packs
 * and 64 palettes.
 */
class LinkpointAsyncStateBannerContrastTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun asyncEmptyTextColorMeetsTextFloorAcrossAll21PacksAnd64PalettesAndVariedBackdrops() {
        assertEquals(21, LayoutPacks.ALL.size)
        assertEquals(64, Palettes.ALL.size)

        val failures = mutableListOf<String>()
        for (highContrast in listOf(false, true)) {
            val expectedFloor = if (highContrast) {
                ColorContrast.WCAG_HIGH_CONTRAST_TEXT
            } else {
                ColorContrast.WCAG_AA_TEXT
            }
            for (palette in Palettes.ALL) {
                for (pack in LayoutPacks.ALL) {
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, highContrast = highContrast)
                    val look = LookResolver.resolve(pack, cs, extra, palette.effects, highContrast = highContrast)
                    val backdrops = listOf<Color?>(
                        null,
                        cs.surface,
                        cs.surfaceContainerLow,
                        cs.surfaceContainerHigh,
                        cs.surfaceContainerHighest,
                    )
                    for (backdrop in backdrops) {
                        val calibrated = resolveAsyncEmptyTextColor(
                            rawColor = cs.onSurfaceVariant,
                            hostBackdropColor = backdrop,
                            fallbackSurface = cs.surface,
                            minContrastRatio = look.textFloor,
                        )
                        val effectiveBg = resolveEffectiveHostBackdropColor(
                            containerColor = null,
                            parentBackdropColor = backdrop,
                            fallbackSurface = cs.surface,
                        )
                        val ratio = ColorContrast.contrastRatio(calibrated, effectiveBg)
                        if (ratio < expectedFloor) {
                            failures += "${palette.key}/${pack.key}/hc=$highContrast ratio=${"%.2f".format(ratio)} < $expectedFloor"
                        }
                    }
                }
            }
        }
        assertTrue(
            "AsyncLoadState.Empty text contrast failures (${failures.size}):\n${failures.take(20).joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun asyncBannerTonesKeepFlatBordersSuppressTonalBordersAndRestoreBordersInHighContrast() {
        val asyncTones = listOf(StatusBadgeTone.ERROR, StatusBadgeTone.PRIMARY)
        val flatPacks = LayoutPacks.ALL.filter { it.look.card == CardStyle.FLAT }
        val tonalPacks = LayoutPacks.ALL.filter { it.look.card == CardStyle.TONAL }
        assertTrue("Expected at least one CardStyle.FLAT pack (e.g. Metro)", flatPacks.isNotEmpty())
        assertTrue("Expected at least one CardStyle.TONAL pack", tonalPacks.isNotEmpty())

        for (palette in Palettes.ALL) {
            for (pack in flatPacks) {
                for (highContrast in listOf(false, true)) {
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, highContrast = highContrast)
                    val look = LookResolver.resolve(pack, cs, extra, palette.effects, highContrast = highContrast)
                    for (tone in asyncTones) {
                        val surfaceStyle = resolveThemedInlineStatusBannerSurfaceStyle(
                            tone = tone,
                            look = look,
                            colorScheme = cs,
                            linkpointColors = extra,
                        )
                        assertNotNull(
                            "${palette.key}/${pack.key}/$tone/hc=$highContrast CardStyle.FLAT banner must keep a visible border",
                            surfaceStyle.borderColor,
                        )
                    }
                }
            }

            for (pack in tonalPacks) {
                val standardCs = buildLinkpointColorScheme(palette, pack, highContrast = false)
                val standardExtra = buildLinkpointExtraColors(palette, pack, highContrast = false)
                val standardLook = LookResolver.resolve(pack, standardCs, standardExtra, palette.effects, highContrast = false)

                val hcCs = buildLinkpointColorScheme(palette, pack, highContrast = true)
                val hcExtra = buildLinkpointExtraColors(palette, pack, highContrast = true)
                val hcLook = LookResolver.resolve(pack, hcCs, hcExtra, palette.effects, highContrast = true)

                for (tone in asyncTones) {
                    val standardSurface = resolveThemedInlineStatusBannerSurfaceStyle(
                        tone = tone,
                        look = standardLook,
                        colorScheme = standardCs,
                        linkpointColors = standardExtra,
                    )
                    assertNull(
                        "${palette.key}/${pack.key}/$tone CardStyle.TONAL standard mode must suppress border",
                        standardSurface.borderColor,
                    )
                    val hcSurface = resolveThemedInlineStatusBannerSurfaceStyle(
                        tone = tone,
                        look = hcLook,
                        colorScheme = hcCs,
                        linkpointColors = hcExtra,
                    )
                    assertNotNull(
                        "${palette.key}/${pack.key}/$tone CardStyle.TONAL High Contrast mode must restore border",
                        hcSurface.borderColor,
                    )
                }
            }
        }
    }

    @Test
    fun asyncBannerTonesMeetContrastFloorsOnFrostedGlossAndAquaPorcelainEnvelopes() {
        val asyncTones = listOf(StatusBadgeTone.ERROR, StatusBadgeTone.PRIMARY)
        val specialPacks = LayoutPacks.ALL.filter { pack ->
            val treatment = LookResolver.surfaceTreatmentFor(pack)
            treatment == SurfaceTreatment.FROSTED ||
                treatment == SurfaceTreatment.GLOSS ||
                treatment == SurfaceTreatment.AQUA_PORCELAIN
        }
        assertTrue("Expected FROSTED, GLOSS, and AQUA_PORCELAIN packs", specialPacks.size >= 3)

        val failures = mutableListOf<String>()
        for (palette in Palettes.ALL) {
            for (pack in specialPacks) {
                val cs = buildLinkpointColorScheme(palette, pack, highContrast = false)
                val extra = buildLinkpointExtraColors(palette, pack, highContrast = false)
                val look = LookResolver.resolve(pack, cs, extra, palette.effects, highContrast = false)
                val isFrosted = look.surfaceTreatment == SurfaceTreatment.FROSTED
                val isGloss = look.surfaceTreatment == SurfaceTreatment.GLOSS
                val isPorcelain = look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN

                for (tone in asyncTones) {
                    val surfaceStyle = resolveThemedInlineStatusBannerSurfaceStyle(
                        tone = tone,
                        look = look,
                        colorScheme = cs,
                        linkpointColors = extra,
                    )
                    val (resolvedStyle, _) = resolveThemedSurfacePolicy(
                        look = look,
                        colorScheme = cs,
                        glassEnabled = true,
                        role = surfaceStyle.role,
                        shape = surfaceStyle.shape,
                        containerColor = surfaceStyle.containerColor,
                        borderColor = surfaceStyle.borderColor,
                        inFrostedHost = isFrosted,
                        inAeroGlossHost = isGloss,
                    )
                    val foreground = resolveThemedInlineStatusBannerForegroundColors(
                        tone = tone,
                        look = look,
                        colorScheme = cs,
                        linkpointColors = extra,
                        inFrostedHost = isFrosted,
                        containerColor = surfaceStyle.containerColor,
                        inAeroGlossHost = isGloss,
                    )
                    val baseBackdrops = if (
                        resolvedStyle.containerColor != Color.Unspecified &&
                        resolvedStyle.containerColor.alpha > 0f &&
                        resolvedStyle.containerColor.alpha < 1f
                    ) {
                        listOf(cs.surface, cs.surfaceContainerHigh, cs.surfaceContainerHighest)
                            .map { bg -> ColorContrast.compositeOver(resolvedStyle.containerColor, bg) }
                            .distinct()
                    } else {
                        listOf(
                            resolveEffectiveHostBackdropColor(
                                containerColor = resolvedStyle.containerColor,
                                parentBackdropColor = null,
                                fallbackSurface = cs.surface,
                            ),
                        )
                    }
                    val backgrounds = when {
                        isFrosted && look.frostedCardEnvelope.isNotEmpty() -> {
                            (
                                look.frostedCardEnvelope + look.frostedCardEnvelope.map { bg ->
                                    ColorContrast.compositeOver(surfaceStyle.containerColor, bg)
                                }
                                ).distinct()
                        }

                        isGloss -> {
                            val highlight = ColorContrast.specularHighlightFor(cs, extra)
                            (baseBackdrops + baseBackdrops.map { bg -> ColorContrast.aeroGlossCompositedSurface(bg, highlight) }).distinct()
                        }

                        isPorcelain -> {
                            baseBackdrops.flatMap { bg ->
                                val opaque = bg.copy(alpha = 1f)
                                val isLight = ColorContrast.isLightSurface(opaque)
                                val highlight = ColorContrast.aquaPorcelainHighlightFor(cs, isLight, look.specularHighlight)
                                ColorContrast.aquaPorcelainCompositeEnvelope(opaque, highlight, cs.scrim, isLight)
                            }.distinct()
                        }

                        else -> baseBackdrops
                    }
                    val minText = backgrounds.minOf { bg -> ColorContrast.contrastRatio(foreground.contentColor, bg) }
                    val minIcon = backgrounds.minOf { bg -> ColorContrast.contrastRatio(foreground.iconTint, bg) }
                    if (minText < look.textFloor) {
                        failures += "${palette.key}/${pack.key}/$tone text=${"%.2f".format(minText)} < ${look.textFloor}"
                    }
                    if (minIcon < look.chromeFloor) {
                        failures += "${palette.key}/${pack.key}/$tone icon=${"%.2f".format(minIcon)} < ${look.chromeFloor}"
                    }
                }
            }
        }
        assertTrue(
            "Frosted/Gloss/Porcelain async banner contrast failures (${failures.size}):\n${failures.take(20).joinToString("\n")}",
            failures.isEmpty(),
        )
    }
}

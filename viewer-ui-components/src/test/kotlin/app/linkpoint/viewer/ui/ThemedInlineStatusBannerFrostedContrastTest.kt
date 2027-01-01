package app.linkpoint.viewer.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.GeneratedCanonicalDensityAndBevelTokens
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.resolveFrostedInsetContainerColor
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.calibrateFrostedControlLook
import app.linkpoint.viewer.ui.components.resolveEffectiveHostBackdropColor
import app.linkpoint.viewer.ui.components.resolveFrostedSurfaceTreatment
import app.linkpoint.viewer.ui.components.resolveThemedInlineStatusBannerForegroundColors
import app.linkpoint.viewer.ui.components.resolveThemedInlineStatusBannerSurfaceStyle
import app.linkpoint.viewer.ui.components.resolveThemedInlineStatusBannerVerticalPadding
import app.linkpoint.viewer.ui.components.resolveThemedSurfacePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM 21-pack x 64-palette x 5-tone contrast and density matrix sweep for
 * [app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner] across standalone, nested host,
 * and High-Contrast modes, including `FROSTED`, `GLOSS` (`aeroGlossCompositedSurface`), and
 * `AQUA_PORCELAIN` (`aquaPorcelainCompositeEnvelope`) surface envelopes, plus `COMPACT`,
 * `STANDARD`, and `COMFORTABLE` vertical padding resolution.
 */
class ThemedInlineStatusBannerFrostedContrastTest {

    private fun expandNonFrostedEnvelope(
        baseBackgrounds: List<Color>,
        look: ResolvedLook,
        colorScheme: ColorScheme,
        linkpointColors: LinkpointColors,
        inAeroGlossHost: Boolean,
    ): List<Color> = when {
        !look.highContrast && (inAeroGlossHost || look.surfaceTreatment == SurfaceTreatment.GLOSS) -> {
            val glossHighlight = ColorContrast.specularHighlightFor(colorScheme, linkpointColors)
            (
                baseBackgrounds + baseBackgrounds.map { bg ->
                    ColorContrast.aeroGlossCompositedSurface(
                        base = bg,
                        highlight = glossHighlight,
                    )
                }
                ).distinct()
        }

        !look.highContrast && look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN -> {
            baseBackgrounds.flatMap { bg ->
                val opaqueBg = bg.copy(alpha = 1f)
                val isLightBackdrop = ColorContrast.isLightSurface(opaqueBg)
                val porcelainHighlight = ColorContrast.aquaPorcelainHighlightFor(
                    colorScheme = colorScheme,
                    isLightBackdrop = isLightBackdrop,
                    specularHighlight = look.specularHighlight,
                )
                ColorContrast.aquaPorcelainCompositeEnvelope(
                    base = opaqueBg,
                    highlight = porcelainHighlight,
                    shadow = colorScheme.scrim,
                    isLightBackdrop = isLightBackdrop,
                )
            }.distinct()
        }

        else -> baseBackgrounds
    }

    @Test
    fun all21PacksAcrossAll64PalettesPassWcagAaForStandaloneInlineStatusBanners() {
        assertEquals(21, LayoutPacks.ALL.size)
        assertEquals(64, Palettes.ALL.size)

        val failures = mutableListOf<String>()
        for (palette in Palettes.ALL) {
            for (pack in LayoutPacks.ALL) {
                val outerCs = buildLinkpointColorScheme(palette, pack, highContrast = false)
                val extra = buildLinkpointExtraColors(palette, pack, highContrast = false)
                val outerLook = LookResolver.resolve(pack, outerCs, extra, palette.effects, highContrast = false)
                val isFrostedPack = outerLook.surfaceTreatment == SurfaceTreatment.FROSTED
                val isGlossPack = outerLook.surfaceTreatment == SurfaceTreatment.GLOSS

                for (tone in StatusBadgeTone.entries) {
                    val surfaceStyle = resolveThemedInlineStatusBannerSurfaceStyle(
                        tone = tone,
                        look = outerLook,
                        colorScheme = outerCs,
                        linkpointColors = extra,
                    )
                    val (resolvedStyle, surfacePolicy) = resolveThemedSurfacePolicy(
                        look = outerLook,
                        colorScheme = outerCs,
                        glassEnabled = true,
                        role = surfaceStyle.role,
                        shape = surfaceStyle.shape,
                        containerColor = surfaceStyle.containerColor,
                        borderColor = surfaceStyle.borderColor,
                        inFrostedHost = false,
                    )
                    val becomesFrostedHost = isFrostedPack && surfacePolicy.useShaderBackdrop
                    if (isFrostedPack) {
                        if (tone == StatusBadgeTone.ERROR || tone == StatusBadgeTone.PRIMARY) {
                            assertTrue(
                                "${palette.key}/${pack.key}/$tone must stay translucent (alpha <= 0.22f)",
                                surfaceStyle.containerColor.alpha <= 0.22f,
                            )
                            assertEquals(
                                "${palette.key}/${pack.key}/$tone must skip frosted host promotion",
                                false,
                                becomesFrostedHost,
                            )
                        } else {
                            assertEquals(
                                "${palette.key}/${pack.key}/$tone must retain opaque container alpha",
                                1.0f,
                                surfaceStyle.containerColor.alpha,
                                0.001f,
                            )
                            assertEquals(
                                "${palette.key}/${pack.key}/$tone must promote standalone banner to frosted host",
                                true,
                                becomesFrostedHost,
                            )
                        }
                    }

                    val (innerCs, innerLook, backgrounds) = if (becomesFrostedHost) {
                        val frostedSpec = resolveFrostedSurfaceTreatment(
                            resolvedContainer = resolvedStyle.containerColor,
                            isLight = extra.isLight,
                            colorScheme = outerCs,
                            frostedRimBorderColor = surfacePolicy.frostedRimBorderColor,
                            rawContentColor = outerLook.liquidGlassForeground,
                            overlayColor = if (outerLook.paletteOverlayEnabled) outerLook.paletteOverlayColor else Color.Unspecified,
                            overlayOpacity = if (outerLook.paletteOverlayEnabled) outerLook.paletteOverlayOpacity else 0f,
                            overlayBlendMode = outerLook.paletteOverlayBlendMode,
                            minTextContrast = outerLook.textFloor,
                            minChromeContrast = outerLook.chromeFloor,
                        )
                        val calibratedCs = outerCs.copy(
                            primary = frostedSpec.primary,
                            secondary = frostedSpec.secondary,
                            tertiary = frostedSpec.tertiary,
                            error = frostedSpec.error,
                            onSurface = frostedSpec.onSurface,
                            onSurfaceVariant = frostedSpec.onSurfaceVariant,
                        )
                        val calibratedLook = calibrateFrostedControlLook(
                            look = outerLook,
                            frostedSpec = frostedSpec,
                            colorScheme = outerCs,
                        )
                        Triple(calibratedCs, calibratedLook, frostedSpec.compositeEnvelope)
                    } else {
                        val baseBackdrops = if (
                            resolvedStyle.containerColor != Color.Unspecified &&
                            resolvedStyle.containerColor.alpha > 0f &&
                            resolvedStyle.containerColor.alpha < 1f
                        ) {
                            listOf(
                                outerCs.surface,
                                outerCs.surfaceContainerHigh,
                                outerCs.surfaceContainerHighest,
                            ).map { bg ->
                                ColorContrast.compositeOver(resolvedStyle.containerColor, bg)
                            }.distinct()
                        } else {
                            listOf(
                                resolveEffectiveHostBackdropColor(
                                    containerColor = resolvedStyle.containerColor,
                                    parentBackdropColor = null,
                                    fallbackSurface = outerCs.surface,
                                ),
                            )
                        }
                        val envelope = expandNonFrostedEnvelope(
                            baseBackgrounds = baseBackdrops,
                            look = outerLook,
                            colorScheme = outerCs,
                            linkpointColors = extra,
                            inAeroGlossHost = isGlossPack,
                        )
                        Triple(outerCs, outerLook, envelope)
                    }

                    val foreground = resolveThemedInlineStatusBannerForegroundColors(
                        tone = tone,
                        look = innerLook,
                        colorScheme = innerCs,
                        linkpointColors = extra,
                        inFrostedHost = becomesFrostedHost,
                        containerColor = surfaceStyle.containerColor,
                        inAeroGlossHost = isGlossPack,
                    )

                    val minTextRatio = backgrounds.minOf { bg ->
                        ColorContrast.contrastRatio(foreground.contentColor, bg)
                    }
                    val minIconRatio = backgrounds.minOf { bg ->
                        ColorContrast.contrastRatio(foreground.iconTint, bg)
                    }
                    if (minTextRatio < ColorContrast.WCAG_AA_TEXT) {
                        failures += "${palette.key}/${pack.key}/$tone standalone text=${"%.2f".format(minTextRatio)} < 4.50"
                    }
                    if (minIconRatio < ColorContrast.WCAG_AA_CHROME) {
                        failures += "${palette.key}/${pack.key}/$tone standalone icon=${"%.2f".format(minIconRatio)} < 3.00"
                    }
                }
            }
        }
        assertTrue(
            "Standalone inline banner contrast failures (${failures.size}):\n${failures.take(20).joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun all21PacksAcrossAll64PalettesPassWcagAaForNestedInlineStatusBanners() {
        assertEquals(21, LayoutPacks.ALL.size)
        assertEquals(64, Palettes.ALL.size)

        val failures = mutableListOf<String>()
        for (palette in Palettes.ALL) {
            for (pack in LayoutPacks.ALL) {
                val rawCs = buildLinkpointColorScheme(palette, pack, highContrast = false)
                val extra = buildLinkpointExtraColors(palette, pack, highContrast = false)
                val rawLook = LookResolver.resolve(pack, rawCs, extra, palette.effects, highContrast = false)

                if (rawLook.surfaceTreatment == SurfaceTreatment.FROSTED) {
                    // Simulate an outer frosted host (e.g., ThemedCard) calibrating theme tokens for descendants
                    val hostSpec = resolveFrostedSurfaceTreatment(
                        resolvedContainer = rawLook.cardSurface,
                        isLight = extra.isLight,
                        colorScheme = rawCs,
                        rawContentColor = rawLook.liquidGlassForeground,
                        overlayColor = if (rawLook.paletteOverlayEnabled) rawLook.paletteOverlayColor else Color.Unspecified,
                        overlayOpacity = if (rawLook.paletteOverlayEnabled) rawLook.paletteOverlayOpacity else 0f,
                        overlayBlendMode = rawLook.paletteOverlayBlendMode,
                        minTextContrast = rawLook.textFloor,
                        minChromeContrast = rawLook.chromeFloor,
                    )
                    val hostCs = rawCs.copy(
                        primary = hostSpec.primary,
                        secondary = hostSpec.secondary,
                        tertiary = hostSpec.tertiary,
                        error = hostSpec.error,
                        onSurface = hostSpec.onSurface,
                        onSurfaceVariant = hostSpec.onSurfaceVariant,
                    )
                    val hostLook = calibrateFrostedControlLook(
                        look = rawLook,
                        frostedSpec = hostSpec,
                        colorScheme = rawCs,
                    )

                    for (tone in StatusBadgeTone.entries) {
                        val surfaceStyle = resolveThemedInlineStatusBannerSurfaceStyle(
                            tone = tone,
                            look = hostLook,
                            colorScheme = hostCs,
                            linkpointColors = extra,
                        )
                        val (_, surfacePolicy) = resolveThemedSurfacePolicy(
                            look = hostLook,
                            colorScheme = hostCs,
                            glassEnabled = true,
                            role = surfaceStyle.role,
                            shape = surfaceStyle.shape,
                            containerColor = surfaceStyle.containerColor,
                            borderColor = surfaceStyle.borderColor,
                            inFrostedHost = true,
                        )
                        val foreground = resolveThemedInlineStatusBannerForegroundColors(
                            tone = tone,
                            look = hostLook,
                            colorScheme = hostCs,
                            linkpointColors = extra,
                            inFrostedHost = true,
                            containerColor = surfaceStyle.containerColor,
                        )

                        val nestedOverlay = if (surfacePolicy.surfaceColor == Color.Transparent) {
                            resolveFrostedInsetContainerColor(colorScheme = hostCs, isLight = extra.isLight)
                        } else {
                            surfacePolicy.surfaceColor
                        }
                        val nestedEnvelope = hostSpec.compositeEnvelope.map { bg ->
                            if (nestedOverlay.alpha < 1f) {
                                ColorContrast.compositeOver(nestedOverlay, bg)
                            } else {
                                nestedOverlay.copy(alpha = 1f)
                            }
                        }
                        val backgrounds = hostSpec.compositeEnvelope + nestedEnvelope

                        val minTextRatio = backgrounds.minOf { bg ->
                            ColorContrast.contrastRatio(foreground.contentColor, bg)
                        }
                        val minIconRatio = backgrounds.minOf { bg ->
                            ColorContrast.contrastRatio(foreground.iconTint, bg)
                        }
                        if (minTextRatio < ColorContrast.WCAG_AA_TEXT) {
                            failures += "${palette.key}/${pack.key}/$tone nested text=${"%.2f".format(minTextRatio)} < 4.50"
                        }
                        if (minIconRatio < ColorContrast.WCAG_AA_CHROME) {
                            failures += "${palette.key}/${pack.key}/$tone nested icon=${"%.2f".format(minIconRatio)} < 3.00"
                        }
                    }
                } else {
                    val isGlossPack = rawLook.surfaceTreatment == SurfaceTreatment.GLOSS
                    val hostBackdrops = listOf(
                        rawCs.surfaceContainerHigh,
                        rawCs.surfaceContainerLow,
                    ).distinct()

                    for (hostBackdrop in hostBackdrops) {
                        for (tone in StatusBadgeTone.entries) {
                            val surfaceStyle = resolveThemedInlineStatusBannerSurfaceStyle(
                                tone = tone,
                                look = rawLook,
                                colorScheme = rawCs,
                                linkpointColors = extra,
                            )
                            val (resolvedStyle, _) = resolveThemedSurfacePolicy(
                                look = rawLook,
                                colorScheme = rawCs,
                                glassEnabled = true,
                                role = surfaceStyle.role,
                                shape = surfaceStyle.shape,
                                containerColor = surfaceStyle.containerColor,
                                borderColor = surfaceStyle.borderColor,
                                inFrostedHost = false,
                                inAeroGlossHost = isGlossPack,
                            )
                            val foreground = resolveThemedInlineStatusBannerForegroundColors(
                                tone = tone,
                                look = rawLook,
                                colorScheme = rawCs,
                                linkpointColors = extra,
                                inFrostedHost = false,
                                containerColor = surfaceStyle.containerColor,
                                hostBackdropColor = hostBackdrop,
                                inAeroGlossHost = isGlossPack,
                            )
                            val effectiveBg = resolveEffectiveHostBackdropColor(
                                containerColor = resolvedStyle.containerColor,
                                parentBackdropColor = hostBackdrop,
                                fallbackSurface = rawCs.surface,
                            )
                            val backgrounds = expandNonFrostedEnvelope(
                                baseBackgrounds = listOf(effectiveBg),
                                look = rawLook,
                                colorScheme = rawCs,
                                linkpointColors = extra,
                                inAeroGlossHost = isGlossPack,
                            )
                            val minTextRatio = backgrounds.minOf { bg ->
                                ColorContrast.contrastRatio(foreground.contentColor, bg)
                            }
                            val minIconRatio = backgrounds.minOf { bg ->
                                ColorContrast.contrastRatio(foreground.iconTint, bg)
                            }
                            if (minTextRatio < ColorContrast.WCAG_AA_TEXT) {
                                failures += "${palette.key}/${pack.key}/$tone nested text=${"%.2f".format(minTextRatio)} < 4.50"
                            }
                            if (minIconRatio < ColorContrast.WCAG_AA_CHROME) {
                                failures += "${palette.key}/${pack.key}/$tone nested icon=${"%.2f".format(minIconRatio)} < 3.00"
                            }
                        }
                    }
                }
            }
        }
        assertTrue(
            "Nested inline banner contrast failures (${failures.size}):\n${failures.take(20).joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun all21PacksAcrossAll64PalettesPassHighContrastFloorsWhenDowngradedToOpaqueStandard() {
        assertEquals(21, LayoutPacks.ALL.size)
        assertEquals(64, Palettes.ALL.size)

        val failures = mutableListOf<String>()
        for (palette in Palettes.ALL) {
            for (pack in LayoutPacks.ALL) {
                val cs = buildLinkpointColorScheme(palette, pack, highContrast = true)
                val extra = buildLinkpointExtraColors(palette, pack, highContrast = true)
                val look = LookResolver.resolve(pack, cs, extra, palette.effects, highContrast = true)

                val requestedTreatment = LookResolver.surfaceTreatmentFor(pack)
                if (
                    requestedTreatment == SurfaceTreatment.FROSTED ||
                    requestedTreatment == SurfaceTreatment.GLOSS ||
                    requestedTreatment == SurfaceTreatment.AQUA_PORCELAIN
                ) {
                    assertEquals(
                        "High-Contrast mode must downgrade ${pack.key} ($requestedTreatment) to STANDARD",
                        SurfaceTreatment.STANDARD,
                        look.surfaceTreatment,
                    )
                } else {
                    assertEquals(
                        "High-Contrast mode must preserve opaque treatment for ${pack.key}",
                        LookResolver.effectiveSurfaceTreatment(pack, highContrast = true),
                        look.surfaceTreatment,
                    )
                }

                for (tone in StatusBadgeTone.entries) {
                    val surfaceStyle = resolveThemedInlineStatusBannerSurfaceStyle(
                        tone = tone,
                        look = look,
                        colorScheme = cs,
                        linkpointColors = extra,
                    )
                    val (resolvedStyle, surfacePolicy) = resolveThemedSurfacePolicy(
                        look = look,
                        colorScheme = cs,
                        glassEnabled = true,
                        role = surfaceStyle.role,
                        shape = surfaceStyle.shape,
                        containerColor = surfaceStyle.containerColor,
                        borderColor = surfaceStyle.borderColor,
                        inFrostedHost = false,
                    )
                    assertEquals(
                        "High-Contrast ${palette.key}/${pack.key}/$tone must not use frosted shader backdrop",
                        false,
                        surfacePolicy.useShaderBackdrop,
                    )

                    val standaloneForeground = resolveThemedInlineStatusBannerForegroundColors(
                        tone = tone,
                        look = look,
                        colorScheme = cs,
                        linkpointColors = extra,
                        inFrostedHost = false,
                        containerColor = surfaceStyle.containerColor,
                    )
                    val standaloneBackgrounds = if (
                        resolvedStyle.containerColor != Color.Unspecified &&
                        resolvedStyle.containerColor.alpha > 0f &&
                        resolvedStyle.containerColor.alpha < 1f
                    ) {
                        listOf(
                            cs.surface,
                            cs.surfaceContainerHigh,
                            cs.surfaceContainerHighest,
                        ).map { bg ->
                            ColorContrast.compositeOver(resolvedStyle.containerColor, bg)
                        }.distinct()
                    } else {
                        listOf(
                            resolveEffectiveHostBackdropColor(
                                containerColor = resolvedStyle.containerColor,
                                parentBackdropColor = null,
                                fallbackSurface = cs.surface,
                            ),
                        )
                    }

                    val minTextRatio = standaloneBackgrounds.minOf { bg ->
                        ColorContrast.contrastRatio(standaloneForeground.contentColor, bg)
                    }
                    val minIconRatio = standaloneBackgrounds.minOf { bg ->
                        ColorContrast.contrastRatio(standaloneForeground.iconTint, bg)
                    }
                    if (minTextRatio < ColorContrast.WCAG_HIGH_CONTRAST_TEXT) {
                        failures += "${palette.key}/${pack.key}/$tone hc standalone text=${"%.2f".format(minTextRatio)} < 7.00"
                    }
                    if (minIconRatio < ColorContrast.WCAG_HIGH_CONTRAST_CHROME) {
                        failures += "${palette.key}/${pack.key}/$tone hc standalone icon=${"%.2f".format(minIconRatio)} < 4.50"
                    }

                    val nestedHostBackdrop = cs.surfaceContainerHigh
                    val nestedForeground = resolveThemedInlineStatusBannerForegroundColors(
                        tone = tone,
                        look = look,
                        colorScheme = cs,
                        linkpointColors = extra,
                        inFrostedHost = false,
                        containerColor = surfaceStyle.containerColor,
                        hostBackdropColor = nestedHostBackdrop,
                    )
                    val nestedBg = resolveEffectiveHostBackdropColor(
                        containerColor = resolvedStyle.containerColor,
                        parentBackdropColor = nestedHostBackdrop,
                        fallbackSurface = cs.surface,
                    )
                    val nestedTextRatio = ColorContrast.contrastRatio(nestedForeground.contentColor, nestedBg)
                    val nestedIconRatio = ColorContrast.contrastRatio(nestedForeground.iconTint, nestedBg)
                    if (nestedTextRatio < ColorContrast.WCAG_HIGH_CONTRAST_TEXT) {
                        failures += "${palette.key}/${pack.key}/$tone hc nested text=${"%.2f".format(nestedTextRatio)} < 7.00"
                    }
                    if (nestedIconRatio < ColorContrast.WCAG_HIGH_CONTRAST_CHROME) {
                        failures += "${palette.key}/${pack.key}/$tone hc nested icon=${"%.2f".format(nestedIconRatio)} < 4.50"
                    }
                }
            }
        }
        assertTrue(
            "High-Contrast inline banner contrast failures (${failures.size}):\n${failures.take(20).joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun verticalPaddingResolvesDistinctDensityProfilesFromDensityTokens() {
        val compactTokens = GeneratedCanonicalDensityAndBevelTokens.densityTokensFor(DensityProfile.COMPACT)
        val standardTokens = GeneratedCanonicalDensityAndBevelTokens.densityTokensFor(DensityProfile.STANDARD)
        val comfortableTokens = GeneratedCanonicalDensityAndBevelTokens.densityTokensFor(DensityProfile.COMFORTABLE)

        val compactTrailing = resolveThemedInlineStatusBannerVerticalPadding(
            densityTokens = compactTokens,
            hasTrailingAction = true,
            hasBottomAction = false,
        )
        val standardTrailing = resolveThemedInlineStatusBannerVerticalPadding(
            densityTokens = standardTokens,
            hasTrailingAction = true,
            hasBottomAction = false,
        )
        val comfortableTrailing = resolveThemedInlineStatusBannerVerticalPadding(
            densityTokens = comfortableTokens,
            hasTrailingAction = true,
            hasBottomAction = false,
        )
        assertEquals(4.dp, compactTrailing)
        assertEquals(6.dp, standardTrailing)
        assertEquals(8.dp, comfortableTrailing)
        assertTrue(compactTrailing < standardTrailing && standardTrailing < comfortableTrailing)

        val compactDefault = resolveThemedInlineStatusBannerVerticalPadding(
            densityTokens = compactTokens,
            hasTrailingAction = false,
            hasBottomAction = false,
        )
        val standardDefault = resolveThemedInlineStatusBannerVerticalPadding(
            densityTokens = standardTokens,
            hasTrailingAction = false,
            hasBottomAction = false,
        )
        val comfortableDefault = resolveThemedInlineStatusBannerVerticalPadding(
            densityTokens = comfortableTokens,
            hasTrailingAction = false,
            hasBottomAction = false,
        )
        assertEquals(6.dp, compactDefault)
        assertEquals(10.dp, standardDefault)
        assertEquals(14.dp, comfortableDefault)
        assertTrue(compactDefault < standardDefault && standardDefault < comfortableDefault)

        // When both trailingAction and bottomAction are present, vertical padding uses the default control padding
        assertEquals(
            standardDefault,
            resolveThemedInlineStatusBannerVerticalPadding(
                densityTokens = standardTokens,
                hasTrailingAction = true,
                hasBottomAction = true,
            ),
        )

        // Verify representative canonical packs resolve distinct COMPACT < STANDARD < COMFORTABLE vertical paddings
        val palette = Palettes.ALL.first()
        val packPaddings = listOf(
            LayoutPacks.BRUTALIST,
            LayoutPacks.COMPACT,
            LayoutPacks.MAC_AQUA,
            LayoutPacks.SWISS,
            LayoutPacks.M3_EXPRESSIVE,
        ).associateWith { pack ->
            val cs = buildLinkpointColorScheme(palette, pack, highContrast = false)
            val extra = buildLinkpointExtraColors(palette, pack, highContrast = false)
            val look = LookResolver.resolve(pack, cs, extra, palette.effects, highContrast = false)
            resolveThemedInlineStatusBannerVerticalPadding(
                densityTokens = look.densityTokens,
                hasTrailingAction = false,
                hasBottomAction = false,
            )
        }
        assertTrue(
            "COMPACT pack (BRUTALIST) must be tighter than STANDARD pack (MAC_AQUA)",
            packPaddings.getValue(LayoutPacks.BRUTALIST) < packPaddings.getValue(LayoutPacks.MAC_AQUA),
        )
        assertTrue(
            "COMPACT pack (COMPACT) must be tighter than STANDARD pack (MAC_AQUA)",
            packPaddings.getValue(LayoutPacks.COMPACT) < packPaddings.getValue(LayoutPacks.MAC_AQUA),
        )
        assertTrue(
            "COMFORTABLE pack (SWISS) must be roomier than STANDARD pack (MAC_AQUA)",
            packPaddings.getValue(LayoutPacks.SWISS) > packPaddings.getValue(LayoutPacks.MAC_AQUA),
        )
        assertTrue(
            "COMFORTABLE pack (M3_EXPRESSIVE) must be roomier than STANDARD pack (MAC_AQUA)",
            packPaddings.getValue(LayoutPacks.M3_EXPRESSIVE) > packPaddings.getValue(LayoutPacks.MAC_AQUA),
        )
    }
}

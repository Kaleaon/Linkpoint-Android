package app.linkpoint.viewer.ui

import androidx.compose.ui.graphics.Color
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.resolveFrostedInsetContainerColor
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.calibrateFrostedControlLook
import app.linkpoint.viewer.ui.components.resolveFrostedSurfaceTreatment
import app.linkpoint.viewer.ui.components.resolveThemedInlineStatusBannerForegroundColors
import app.linkpoint.viewer.ui.components.resolveThemedInlineStatusBannerSurfaceStyle
import app.linkpoint.viewer.ui.components.resolveThemedSurfacePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM 64-palette contrast sweep for [app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner]
 * across all four frosted layout packs (`LIQUID_GLASS`, `BOTTOM_DOCK`, `ORBITAL_HUD`, `PSP_XMB`)
 * and all five [StatusBadgeTone] values in standalone frosted, nested frosted, and High-Contrast
 * modes.
 */
class ThemedInlineStatusBannerFrostedContrastTest {

    private val frostedPacks = listOf(
        LayoutPacks.LIQUID_GLASS,
        LayoutPacks.POLISHED,
        LayoutPacks.ORBITAL,
        LayoutPacks.PSP_XMB,
    )

    @Test
    fun all64PalettesAcrossAllFourFrostedPacksPassWcagAaForStandaloneInlineStatusBanners() {
        assertEquals(64, Palettes.ALL.size)
        for (pack in frostedPacks) {
            assertEquals(SurfaceTreatment.FROSTED, LookResolver.surfaceTreatmentFor(pack))
        }

        val failures = mutableListOf<String>()
        for (palette in Palettes.ALL) {
            for (pack in frostedPacks) {
                val outerCs = buildLinkpointColorScheme(palette, pack, highContrast = false)
                val extra = buildLinkpointExtraColors(palette, pack, highContrast = false)
                val outerLook = LookResolver.resolve(pack, outerCs, extra, palette.effects, highContrast = false)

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
                    val becomesFrostedHost = outerLook.surfaceTreatment == SurfaceTreatment.FROSTED &&
                        surfacePolicy.useShaderBackdrop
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
                        val backdrops = listOf(
                            outerCs.surface,
                            outerCs.surfaceContainerHigh,
                            outerCs.surfaceContainerHighest,
                        ).map { bg ->
                            if (resolvedStyle.containerColor.alpha < 1f) {
                                ColorContrast.compositeOver(resolvedStyle.containerColor, bg)
                            } else {
                                resolvedStyle.containerColor.copy(alpha = 1f)
                            }
                        }
                        Triple(outerCs, outerLook, backdrops)
                    }

                    val foreground = resolveThemedInlineStatusBannerForegroundColors(
                        tone = tone,
                        look = innerLook,
                        colorScheme = innerCs,
                        linkpointColors = extra,
                        inFrostedHost = becomesFrostedHost,
                        containerColor = surfaceStyle.containerColor,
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
            "Standalone frosted inline banner contrast failures (${failures.size}):\n${failures.take(20).joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun all64PalettesAcrossAllFourFrostedPacksPassWcagAaForNestedInlineStatusBanners() {
        assertEquals(64, Palettes.ALL.size)

        val failures = mutableListOf<String>()
        for (palette in Palettes.ALL) {
            for (pack in frostedPacks) {
                val rawCs = buildLinkpointColorScheme(palette, pack, highContrast = false)
                val extra = buildLinkpointExtraColors(palette, pack, highContrast = false)
                val rawLook = LookResolver.resolve(pack, rawCs, extra, palette.effects, highContrast = false)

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
            }
        }
        assertTrue(
            "Nested frosted inline banner contrast failures (${failures.size}):\n${failures.take(20).joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun all64PalettesAcrossAllFourFrostedPacksPassHighContrastFloorsWhenDowngradedToOpaqueStandard() {
        assertEquals(64, Palettes.ALL.size)

        val failures = mutableListOf<String>()
        for (palette in Palettes.ALL) {
            for (pack in frostedPacks) {
                val cs = buildLinkpointColorScheme(palette, pack, highContrast = true)
                val extra = buildLinkpointExtraColors(palette, pack, highContrast = true)
                val look = LookResolver.resolve(pack, cs, extra, palette.effects, highContrast = true)

                assertEquals(
                    "High-Contrast mode must downgrade ${pack.key} to STANDARD",
                    SurfaceTreatment.STANDARD,
                    look.surfaceTreatment,
                )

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

                    val foreground = resolveThemedInlineStatusBannerForegroundColors(
                        tone = tone,
                        look = look,
                        colorScheme = cs,
                        linkpointColors = extra,
                        inFrostedHost = false,
                        containerColor = surfaceStyle.containerColor,
                    )

                    val backgrounds = listOf(
                        cs.surface,
                        cs.surfaceContainerHigh,
                        cs.surfaceContainerHighest,
                    ).map { bg ->
                        if (resolvedStyle.containerColor.alpha < 1f) {
                            ColorContrast.compositeOver(resolvedStyle.containerColor, bg)
                        } else {
                            resolvedStyle.containerColor.copy(alpha = 1f)
                        }
                    }

                    val minTextRatio = backgrounds.minOf { bg ->
                        ColorContrast.contrastRatio(foreground.contentColor, bg)
                    }
                    val minIconRatio = backgrounds.minOf { bg ->
                        ColorContrast.contrastRatio(foreground.iconTint, bg)
                    }
                    if (minTextRatio < ColorContrast.WCAG_HIGH_CONTRAST_TEXT) {
                        failures += "${palette.key}/${pack.key}/$tone hc text=${"%.2f".format(minTextRatio)} < 7.00"
                    }
                    if (minIconRatio < ColorContrast.WCAG_HIGH_CONTRAST_CHROME) {
                        failures += "${palette.key}/${pack.key}/$tone hc icon=${"%.2f".format(minIconRatio)} < 4.50"
                    }
                }
            }
        }
        assertTrue(
            "High-Contrast inline banner contrast failures (${failures.size}):\n${failures.take(20).joinToString("\n")}",
            failures.isEmpty(),
        )
    }
}

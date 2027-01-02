package app.linkpoint.viewer.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.ui.RADIAL_PIE_FROSTED_BACKDROP_ALPHA
import app.linkpoint.viewer.ui.RADIAL_PIE_FROSTED_BACKDROP_REFRACTION
import app.linkpoint.viewer.ui.components.LiquidGlassDrawCache
import app.linkpoint.viewer.ui.components.ThemedControlStateTokens
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.pipBoyTelemetryColors
import app.linkpoint.viewer.ui.components.resolveEtchedDividerColors
import app.linkpoint.viewer.ui.components.resolveFrostedSurfaceTreatment
import app.linkpoint.viewer.ui.components.resolveHairlineChipTabTokens
import app.linkpoint.viewer.ui.components.resolveLiquidGlassCanvasTokens
import app.linkpoint.viewer.ui.components.resolvePipBoyRuntimeContrastTokens
import app.linkpoint.viewer.ui.components.resolvePipBoyTacticalAccentColor
import app.linkpoint.viewer.ui.components.resolveThemedDividerStyle
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceStyle
import app.linkpoint.viewer.ui.components.resolveThemedTabRowStyle
import app.linkpoint.viewer.ui.resolveLcarsChromeColors
import app.linkpoint.viewer.ui.resolveRadialPieSliceColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Exhaustive JVM verification of Android system high-contrast propagation across all
 * 64 canonical palettes × 21 canonical layout packs (1,344 combinations).
 */
class SystemHighContrastPropagationTest {

    private companion object {
        const val HIGH_CONTRAST_TEXT_FLOOR = 7.0
        const val HIGH_CONTRAST_CHROME_FLOOR = 4.5
        const val CONTRAST_EPSILON = 0.05
    }

    private fun assertContrast(
        label: String,
        fg: Color,
        bg: Color,
        minRatio: Double,
    ) {
        val ratio = ColorContrast.contrastRatio(fg.copy(alpha = 1f), bg.copy(alpha = 1f))
        assertTrue(
            "$label contrast ${"%.2f".format(ratio)}:1 is below ${"%.2f".format(minRatio)}:1",
            ratio + CONTRAST_EPSILON >= minRatio,
        )
    }

    @Test
    fun colorSchemePaletteOverloadMeetsHighContrastFloorsAcrossAllPalettesAndLayouts() {
        assertEquals(64, Palettes.ALL.size)
        assertEquals(21, LayoutPacks.ALL.size)

        for (palette in Palettes.ALL) {
            for (layout in LayoutPacks.ALL) {
                val id = "${palette.key}×${layout.key}"
                val defaultScheme = buildLinkpointColorScheme(palette, layout)
                val explicitFalseScheme = buildLinkpointColorScheme(palette, layout, highContrast = false)
                assertEquals("$id highContrast=false must match default", defaultScheme.toString(), explicitFalseScheme.toString())

                val hc = buildLinkpointColorScheme(palette, layout, highContrast = true)
                val textSurfaces = listOf(
                    "background" to hc.background,
                    "surface" to hc.surface,
                    "surfaceContainerLow" to hc.surfaceContainerLow,
                    "surfaceContainer" to hc.surfaceContainer,
                    "surfaceContainerHigh" to hc.surfaceContainerHigh,
                )
                for ((surfName, surf) in textSurfaces) {
                    assertContrast("$id onSurface/$surfName", hc.onSurface, surf, HIGH_CONTRAST_TEXT_FLOOR)
                    assertContrast("$id onSurfaceVariant/$surfName", hc.onSurfaceVariant, surf, HIGH_CONTRAST_TEXT_FLOOR)
                    assertContrast("$id primary/$surfName", hc.primary, surf, HIGH_CONTRAST_TEXT_FLOOR)
                    assertContrast("$id secondary/$surfName", hc.secondary, surf, HIGH_CONTRAST_TEXT_FLOOR)
                    assertContrast("$id tertiary/$surfName", hc.tertiary, surf, HIGH_CONTRAST_TEXT_FLOOR)
                    assertContrast("$id error/$surfName", hc.error, surf, HIGH_CONTRAST_TEXT_FLOOR)
                    assertContrast("$id outline/$surfName", hc.outline, surf, HIGH_CONTRAST_CHROME_FLOOR)
                    assertContrast("$id outlineVariant/$surfName", hc.outlineVariant, surf, HIGH_CONTRAST_CHROME_FLOOR)
                }
                assertContrast("$id onPrimary/primary", hc.onPrimary, hc.primary, HIGH_CONTRAST_TEXT_FLOOR)
                assertContrast("$id onSecondary/secondary", hc.onSecondary, hc.secondary, HIGH_CONTRAST_TEXT_FLOOR)
                assertContrast("$id onTertiary/tertiary", hc.onTertiary, hc.tertiary, HIGH_CONTRAST_TEXT_FLOOR)
                assertContrast("$id onError/error", hc.onError, hc.error, HIGH_CONTRAST_TEXT_FLOOR)
                assertContrast("$id onPrimaryContainer/primaryContainer", hc.onPrimaryContainer, hc.primaryContainer, HIGH_CONTRAST_TEXT_FLOOR)
                assertContrast("$id onSecondaryContainer/secondaryContainer", hc.onSecondaryContainer, hc.secondaryContainer, HIGH_CONTRAST_TEXT_FLOOR)
                assertContrast("$id onTertiaryContainer/tertiaryContainer", hc.onTertiaryContainer, hc.tertiaryContainer, HIGH_CONTRAST_TEXT_FLOOR)
                assertContrast("$id onErrorContainer/errorContainer", hc.onErrorContainer, hc.errorContainer, HIGH_CONTRAST_TEXT_FLOOR)
            }
        }
    }

    @Test
    fun colorSchemeDynamicOverloadMeetsHighContrastFloorsAcrossAllLayouts() {
        val midLuminance = Color(0xFF777777)
        val dynamicSamples = listOf(
            "dynamicDark" to (darkColorScheme() to false),
            "dynamicLight" to (lightColorScheme() to true),
            "dynamicDarkDeadZoneContainers" to (
                darkColorScheme(
                    primaryContainer = midLuminance,
                    secondaryContainer = midLuminance,
                    tertiaryContainer = midLuminance,
                    errorContainer = midLuminance,
                ) to false
                ),
            "dynamicLightDeadZoneContainers" to (
                lightColorScheme(
                    primaryContainer = midLuminance,
                    secondaryContainer = midLuminance,
                    tertiaryContainer = midLuminance,
                    errorContainer = midLuminance,
                ) to true
                ),
        )
        for ((sampleName, sample) in dynamicSamples) {
            val (rawScheme, isLight) = sample
            for (layout in LayoutPacks.ALL) {
                val id = "$sampleName×${layout.key}"
                val defaultScheme = buildLinkpointColorScheme(rawScheme, isLight = isLight, layout = layout)
                val explicitFalse = buildLinkpointColorScheme(rawScheme, isLight = isLight, layout = layout, highContrast = false)
                assertEquals("$id highContrast=false must match default", defaultScheme.toString(), explicitFalse.toString())

                val hc = buildLinkpointColorScheme(rawScheme, isLight = isLight, layout = layout, highContrast = true)
                val textSurfaces = listOf(
                    "background" to hc.background,
                    "surface" to hc.surface,
                    "surfaceContainerLow" to hc.surfaceContainerLow,
                    "surfaceContainer" to hc.surfaceContainer,
                    "surfaceContainerHigh" to hc.surfaceContainerHigh,
                )
                for ((surfName, surf) in textSurfaces) {
                    assertContrast("$id onSurface/$surfName", hc.onSurface, surf, HIGH_CONTRAST_TEXT_FLOOR)
                    assertContrast("$id onSurfaceVariant/$surfName", hc.onSurfaceVariant, surf, HIGH_CONTRAST_TEXT_FLOOR)
                    assertContrast("$id primary/$surfName", hc.primary, surf, HIGH_CONTRAST_TEXT_FLOOR)
                    assertContrast("$id error/$surfName", hc.error, surf, HIGH_CONTRAST_TEXT_FLOOR)
                    assertContrast("$id outlineVariant/$surfName", hc.outlineVariant, surf, HIGH_CONTRAST_CHROME_FLOOR)
                }
                assertContrast("$id onPrimaryContainer/primaryContainer", hc.onPrimaryContainer, hc.primaryContainer, HIGH_CONTRAST_TEXT_FLOOR)
                assertContrast("$id onSecondaryContainer/secondaryContainer", hc.onSecondaryContainer, hc.secondaryContainer, HIGH_CONTRAST_TEXT_FLOOR)
                assertContrast("$id onTertiaryContainer/tertiaryContainer", hc.onTertiaryContainer, hc.tertiaryContainer, HIGH_CONTRAST_TEXT_FLOOR)
                assertContrast("$id onErrorContainer/errorContainer", hc.onErrorContainer, hc.errorContainer, HIGH_CONTRAST_TEXT_FLOOR)
            }
        }
    }

    @Test
    fun lookResolverForcesOpaqueSurfaces2DpBordersAndHighContrastFocusRingsAcrossMatrix() {
        for (palette in Palettes.ALL) {
            for (layout in LayoutPacks.ALL) {
                val id = "${palette.key}×${layout.key}"
                val baseScheme = buildLinkpointColorScheme(palette, layout, highContrast = false)
                val baseExtra = buildLinkpointExtraColors(palette, layout, baseScheme)
                val defaultLook = LookResolver.resolve(
                    layout = layout,
                    colorScheme = baseScheme,
                    extra = baseExtra,
                    paletteEffects = palette.effects,
                    paletteDesktopAdaptation = palette.desktopAdaptation,
                )
                val explicitFalseLook = LookResolver.resolve(
                    layout = layout,
                    colorScheme = baseScheme,
                    extra = baseExtra,
                    paletteEffects = palette.effects,
                    paletteDesktopAdaptation = palette.desktopAdaptation,
                    highContrast = false,
                )
                assertEquals("$id highContrast=false must match default", defaultLook, explicitFalseLook)

                val hcScheme = buildLinkpointColorScheme(palette, layout, highContrast = true)
                val hcExtra = buildLinkpointExtraColors(palette, layout, hcScheme, highContrast = true)
                val hcLook = LookResolver.resolve(
                    layout = layout,
                    colorScheme = hcScheme,
                    extra = hcExtra,
                    paletteEffects = palette.effects,
                    paletteDesktopAdaptation = palette.desktopAdaptation,
                    highContrast = true,
                )

                val expectedTreatment = when (defaultLook.surfaceTreatment) {
                    SurfaceTreatment.FROSTED, SurfaceTreatment.GLOSS, SurfaceTreatment.AQUA_PORCELAIN -> SurfaceTreatment.STANDARD
                    else -> defaultLook.surfaceTreatment
                }
                assertEquals("$id rendered treatment must match high-contrast tokens", expectedTreatment, hcLook.surfaceTreatment)
                assertEquals("$id cardSurface must be opaque", 1.0f, hcLook.cardSurface.alpha, 0.0001f)
                assertEquals("$id panelSurface must be opaque", 1.0f, hcLook.panelSurface.alpha, 0.0001f)
                assertEquals("$id viewportOverlaySurface must be opaque", 1.0f, hcLook.viewportOverlaySurface.alpha, 0.0001f)
                assertEquals("$id hudOverlaySurfaceAlpha must be 1.0", 1.0f, hcLook.hudOverlaySurfaceAlpha, 0.0001f)
                assertEquals("$id hudBannerSurfaceAlpha must be 1.0", 1.0f, hcLook.hudBannerSurfaceAlpha, 0.0001f)
                assertEquals("$id hudMacroStripSurfaceAlpha must be 1.0", 1.0f, hcLook.hudMacroStripSurfaceAlpha, 0.0001f)
                assertEquals("$id hudChipInactiveAlpha must be 1.0", 1.0f, hcLook.hudChipInactiveAlpha, 0.0001f)
                assertFalse("$id paletteBlurEnabled must be false in high contrast", hcLook.paletteBlurEnabled)
                assertEquals("$id paletteBlurRadius must be 0 in high contrast", 0f, hcLook.paletteBlurRadius, 0.0001f)
                assertTrue(
                    "$id controlBorderWidth ${hcLook.controlBorderWidth} must be >= 2.dp",
                    hcLook.controlBorderWidth >= 2.dp,
                )
                if (layout.look.card == CardStyle.RULE) {
                    assertEquals(
                        "$id standard cardTopRuleWidth must stay 1.dp",
                        1.dp,
                        defaultLook.cardTopRuleWidth,
                    )
                    assertTrue(
                        "$id high-contrast cardTopRuleWidth ${hcLook.cardTopRuleWidth} must be >= 2.dp",
                        hcLook.cardTopRuleWidth >= 2.dp,
                    )
                } else {
                    assertEquals(
                        "$id non-RULE cardTopRuleWidth must stay 0.dp",
                        0.dp,
                        hcLook.cardTopRuleWidth,
                    )
                }
                if (layout.look.card == CardStyle.QUIET) {
                    assertEquals(
                        "$id standard CardStyle.QUIET cardBottomRuleWidth must stay 1.dp",
                        1.dp,
                        defaultLook.cardBottomRuleWidth,
                    )
                    assertTrue(
                        "$id high-contrast CardStyle.QUIET cardBottomRuleWidth ${hcLook.cardBottomRuleWidth} must be >= 2.dp",
                        hcLook.cardBottomRuleWidth >= 2.dp,
                    )
                }

                assertContrast(
                    "$id tonalButtonContent/tonalButtonContainer",
                    hcLook.tonalButtonContent,
                    hcLook.tonalButtonContainer,
                    HIGH_CONTRAST_TEXT_FLOOR,
                )
                assertContrast(
                    "$id controlBorder/cardContrastSurface",
                    hcLook.controlBorder,
                    hcLook.cardContrastSurface,
                    HIGH_CONTRAST_CHROME_FLOOR,
                )
                assertContrast(
                    "$id focusRing/focusHalo",
                    hcLook.focusRingColor,
                    hcLook.focusRingHaloColor,
                    HIGH_CONTRAST_CHROME_FLOOR,
                )
                val focusSurfaces = listOf(
                    "cardContrastSurface" to hcLook.cardContrastSurface,
                    "panelSurface" to hcLook.panelSurface,
                    "headerBackground" to hcLook.headerBackground,
                )
                for ((surfName, surf) in focusSurfaces) {
                    val ringRatio = ColorContrast.contrastRatio(hcLook.focusRingColor, surf.copy(alpha = 1f))
                    val haloRatio = ColorContrast.contrastRatio(hcLook.focusRingHaloColor, surf.copy(alpha = 1f))
                    assertTrue(
                        "$id focus pair max contrast on $surfName (${"%.2f".format(maxOf(ringRatio, haloRatio))}:1) < 4.5:1",
                        maxOf(ringRatio, haloRatio) + CONTRAST_EPSILON >= HIGH_CONTRAST_CHROME_FLOOR,
                    )
                }
            }
        }
    }

    @Test
    fun controlStateTokensMeetHighContrastFloorsAndElevateDisabledAlphaAcrossMatrix() {
        for (palette in Palettes.ALL) {
            for (layout in LayoutPacks.ALL) {
                val id = "${palette.key}×${layout.key}"
                val baseScheme = buildLinkpointColorScheme(palette, layout, highContrast = false)
                val baseExtra = buildLinkpointExtraColors(palette, layout, baseScheme)
                val baseLook = LookResolver.resolve(
                    layout = layout,
                    colorScheme = baseScheme,
                    extra = baseExtra,
                    paletteEffects = palette.effects,
                    paletteDesktopAdaptation = palette.desktopAdaptation,
                    highContrast = false,
                )
                val defaultTokens = ThemedControlStateTokens.resolve(baseLook, baseScheme, baseExtra.trackFill)
                val explicitFalseTokens = ThemedControlStateTokens.resolve(
                    look = baseLook,
                    colorScheme = baseScheme,
                    trackFill = baseExtra.trackFill,
                    highContrast = false,
                )
                assertEquals("$id highContrast=false must match default", defaultTokens, explicitFalseTokens)
                assertEquals(ThemedControlStateTokens.DISABLED_ALPHA, defaultTokens.disabledAlpha, 0.0001f)

                val hcScheme = buildLinkpointColorScheme(palette, layout, highContrast = true)
                val hcExtra = buildLinkpointExtraColors(palette, layout, hcScheme, highContrast = true)
                val hcLook = LookResolver.resolve(
                    layout = layout,
                    colorScheme = hcScheme,
                    extra = hcExtra,
                    paletteEffects = palette.effects,
                    paletteDesktopAdaptation = palette.desktopAdaptation,
                    highContrast = true,
                )
                val hcTokens = ThemedControlStateTokens.resolve(
                    look = hcLook,
                    colorScheme = hcScheme,
                    trackFill = hcExtra.trackFill,
                    highContrast = true,
                )

                assertTrue(
                    "$id disabledAlpha ${hcTokens.disabledAlpha} must be > 0.45f",
                    hcTokens.disabledAlpha > ThemedControlStateTokens.DISABLED_ALPHA,
                )
                assertTrue(
                    "$id disabledAlpha ${hcTokens.disabledAlpha} must stay < 1.0f to distinguish disabled controls",
                    hcTokens.disabledAlpha < 1.0f,
                )

                assertContrast("$id errorLabel/errorContainer", hcTokens.errorLabelColor, hcTokens.errorContainerColor, HIGH_CONTRAST_TEXT_FLOOR)
                assertContrast("$id errorText/errorContainer", hcTokens.errorTextColor, hcTokens.errorContainerColor, HIGH_CONTRAST_TEXT_FLOOR)
                assertContrast("$id errorPlaceholder/errorContainer", hcTokens.errorPlaceholderColor, hcTokens.errorContainerColor, HIGH_CONTRAST_TEXT_FLOOR)
                assertContrast("$id errorSupporting/surface", hcTokens.errorSupportingTextColor, hcScheme.surface, HIGH_CONTRAST_TEXT_FLOOR)
                assertContrast("$id errorSupporting/cardSurface", hcTokens.errorSupportingTextColor, hcLook.cardSurface, HIGH_CONTRAST_TEXT_FLOOR)
                assertContrast("$id errorBorder/errorContainer", hcTokens.errorBorderColor, hcTokens.errorContainerColor, HIGH_CONTRAST_CHROME_FLOOR)

                assertContrast(
                    "$id dropdownUnselected/panelSurface",
                    hcTokens.dropdownUnselectedContentColor,
                    hcLook.panelSurface,
                    HIGH_CONTRAST_TEXT_FLOOR,
                )
                assertContrast(
                    "$id dropdownSelected/dropdownSelectedContainer",
                    hcTokens.dropdownSelectedContentColor,
                    hcTokens.dropdownSelectedContainerColor,
                    HIGH_CONTRAST_TEXT_FLOOR,
                )

                assertContrast(
                    "$id disabledBorder/disabledContainer",
                    hcTokens.disabledBorderColor,
                    hcTokens.disabledContainerColor,
                    HIGH_CONTRAST_CHROME_FLOOR,
                )
                assertContrast(
                    "$id buttonOutlinedDisabledBorder/cardSurface",
                    hcTokens.buttonOutlinedDisabledBorderColor,
                    hcLook.cardSurface,
                    HIGH_CONTRAST_CHROME_FLOOR,
                )
                assertContrast(
                    "$id chipDisabledBorder/chipDisabledContainer",
                    hcTokens.chipDisabledBorderColor,
                    hcTokens.chipDisabledContainerColor,
                    HIGH_CONTRAST_CHROME_FLOOR,
                )
                assertContrast(
                    "$id chipDisabledSelectedBorder/chipDisabledSelectedContainer",
                    hcTokens.chipDisabledSelectedBorderColor,
                    hcTokens.chipDisabledSelectedContainerColor,
                    HIGH_CONTRAST_CHROME_FLOOR,
                )
                assertContrast(
                    "$id hudDisabledBorder/hudDisabledContainer",
                    hcTokens.hudDisabledBorderColor,
                    hcTokens.hudDisabledContainerColor,
                    HIGH_CONTRAST_CHROME_FLOOR,
                )
                assertContrast(
                    "$id destructiveDisabledBorder/cardSurface",
                    hcTokens.destructiveDisabledBorderColor,
                    hcLook.cardSurface,
                    HIGH_CONTRAST_CHROME_FLOOR,
                )
                assertContrast(
                    "$id switchUncheckedOutline/surface",
                    hcTokens.switchUncheckedOutlineColor,
                    hcScheme.surface,
                    HIGH_CONTRAST_CHROME_FLOOR,
                )
                assertContrast(
                    "$id switchUncheckedTrack/surface",
                    hcTokens.switchUncheckedTrackColor,
                    hcScheme.surface,
                    HIGH_CONTRAST_CHROME_FLOOR,
                )
                assertContrast(
                    "$id radioUnselectedAccentBorder/surface",
                    hcTokens.radioUnselectedAccentBorderColor,
                    hcScheme.surface,
                    HIGH_CONTRAST_CHROME_FLOOR,
                )
                assertContrast(
                    "$id sliderUnfilledSegmentBorder/surface",
                    hcTokens.sliderUnfilledSegmentBorderColor,
                    hcScheme.surface,
                    HIGH_CONTRAST_CHROME_FLOOR,
                )
            }
        }
    }

    @Test
    fun radialAndHairlineDefaultTokensHonourHighContrast() {
        for (palette in Palettes.ALL) {
            for (layout in LayoutPacks.ALL) {
                val id = "${palette.key}\u00d7${layout.key}"
                val hcScheme = buildLinkpointColorScheme(palette, layout, highContrast = true)
                val hcExtra = buildLinkpointExtraColors(palette, layout, hcScheme, highContrast = true)
                val hcLook = LookResolver.resolve(
                    layout = layout,
                    colorScheme = hcScheme,
                    extra = hcExtra,
                    paletteEffects = palette.effects,
                    paletteDesktopAdaptation = palette.desktopAdaptation,
                    highContrast = true,
                )
                val hcTokens = ThemedControlStateTokens.resolve(
                    look = hcLook,
                    colorScheme = hcScheme,
                    trackFill = hcExtra.trackFill,
                    highContrast = true,
                )
                assertEquals(
                    "$id radial highContrast default tokens must match explicit HC tokens",
                    resolveRadialPieSliceColors(
                        colorScheme = hcScheme,
                        extra = hcExtra,
                        look = hcLook,
                        glassEnabled = false,
                        stateTokens = hcTokens,
                    ),
                    resolveRadialPieSliceColors(
                        colorScheme = hcScheme,
                        extra = hcExtra,
                        look = hcLook,
                        glassEnabled = false,
                        highContrast = true,
                    ),
                )
                assertEquals(
                    "$id hairline highContrast default tokens must match explicit HC tokens",
                    resolveHairlineChipTabTokens(
                        selected = true,
                        enabled = false,
                        look = hcLook,
                        colorScheme = hcScheme,
                        stateTokens = ThemedControlStateTokens.resolve(
                            look = hcLook,
                            colorScheme = hcScheme,
                            highContrast = true,
                        ),
                    ),
                    resolveHairlineChipTabTokens(
                        selected = true,
                        enabled = false,
                        look = hcLook,
                        colorScheme = hcScheme,
                        highContrast = true,
                    ),
                )
            }
        }
    }

    @Test
    fun radialPieColorsHonorHighContrastOverrideOnStandardLookAcrossAllPalettesAndLayouts() {
        assertEquals(64, Palettes.ALL.size)
        assertEquals(21, LayoutPacks.ALL.size)

        val failures = mutableListOf<String>()
        for (palette in Palettes.ALL) {
            for (layout in LayoutPacks.ALL) {
                val cs = buildLinkpointColorScheme(palette, layout, highContrast = false)
                val extra = buildLinkpointExtraColors(palette, layout, cs, highContrast = false)
                val standardLook = LookResolver.resolve(
                    layout = layout,
                    colorScheme = cs,
                    extra = extra,
                    paletteEffects = palette.effects,
                    paletteDesktopAdaptation = palette.desktopAdaptation,
                    highContrast = false,
                )
                assertFalse("Expected standard ResolvedLook for ${palette.key}×${layout.key}", standardLook.highContrast)

                val hcTokens = ThemedControlStateTokens.resolve(
                    look = standardLook,
                    colorScheme = cs,
                    trackFill = extra.trackFill,
                    highContrast = true,
                )
                for (glassEnabled in listOf(true, false)) {
                    val modes = listOf(
                        "flag" to resolveRadialPieSliceColors(
                            colorScheme = cs,
                            extra = extra,
                            look = standardLook,
                            glassEnabled = glassEnabled,
                            highContrast = true,
                        ),
                        "tokens" to resolveRadialPieSliceColors(
                            colorScheme = cs,
                            extra = extra,
                            look = standardLook,
                            glassEnabled = glassEnabled,
                            stateTokens = hcTokens,
                        ),
                    )
                    val isFrostedGlass = standardLook.surfaceTreatment == SurfaceTreatment.FROSTED && glassEnabled
                    val frostedBackdrops = if (isFrostedGlass) {
                        val baseTint = if (standardLook.paletteOverlayEnabled) {
                            ColorContrast.applyLiquidGlassOverlayTint(
                                tint = cs.surfaceContainerHigh,
                                overlayColor = standardLook.paletteOverlayColor,
                                overlayOpacity = standardLook.paletteOverlayOpacity,
                                overlayBlendMode = standardLook.paletteOverlayBlendMode,
                            )
                        } else {
                            cs.surfaceContainerHigh
                        }
                        val backdropTint = ColorContrast.resolveLiquidGlassTint(
                            baseTint = baseTint,
                            alpha = RADIAL_PIE_FROSTED_BACKDROP_ALPHA,
                            highlight = extra.specularHighlight,
                            isLight = extra.isLight,
                            refractionStrength = RADIAL_PIE_FROSTED_BACKDROP_REFRACTION,
                            minTextContrast = HIGH_CONTRAST_TEXT_FLOOR,
                        )
                        ColorContrast.liquidGlassCompositeEnvelope(
                            tint = backdropTint,
                            highlight = extra.specularHighlight,
                            isLight = extra.isLight,
                            refractionStrength = RADIAL_PIE_FROSTED_BACKDROP_REFRACTION,
                        ).mapIndexed { idx, bg -> "frosted[$idx]" to bg }
                    } else {
                        emptyList()
                    }

                    for ((modeName, colors) in modes) {
                        val tag = "${palette.key}×${layout.key}/glass=$glassEnabled/$modeName"
                        if (colors.activeStroke.alpha < 1f - 0.0001f) {
                            failures += "$tag activeStroke alpha=${colors.activeStroke.alpha} != 1.0f"
                        }
                        if (colors.inactiveStroke.alpha < 1f - 0.0001f) {
                            failures += "$tag inactiveStroke alpha=${colors.inactiveStroke.alpha} != 1.0f"
                        }

                        val activeBackdrops = if (colors.activeFill.alpha >= 1f) {
                            listOf("opaque" to colors.activeFill.copy(alpha = 1f))
                        } else {
                            listOf(
                                "black" to ColorContrast.compositeOver(colors.activeFill, ColorContrast.BLACK),
                                "white" to ColorContrast.compositeOver(colors.activeFill, ColorContrast.WHITE),
                            )
                        }
                        for ((scene, bg) in activeBackdrops) {
                            val ratio = ColorContrast.compositedContrastRatio(colors.activeStroke, bg)
                            if (ratio + CONTRAST_EPSILON < HIGH_CONTRAST_CHROME_FLOOR) {
                                failures += "$tag activeStroke($scene)=${"%.2f".format(ratio)}:1 < 4.5:1"
                            }
                        }

                        val inactiveBackdrops = if (isFrostedGlass) {
                            frostedBackdrops
                        } else if (colors.inactiveFill.alpha >= 1f) {
                            listOf("opaque" to colors.inactiveFill.copy(alpha = 1f))
                        } else {
                            listOf(
                                "black" to ColorContrast.compositeOver(colors.inactiveFill, ColorContrast.BLACK),
                                "white" to ColorContrast.compositeOver(colors.inactiveFill, ColorContrast.WHITE),
                            )
                        }
                        for ((scene, bg) in inactiveBackdrops) {
                            val ratio = ColorContrast.compositedContrastRatio(colors.inactiveStroke, bg)
                            if (ratio + CONTRAST_EPSILON < HIGH_CONTRAST_CHROME_FLOOR) {
                                failures += "$tag inactiveStroke($scene)=${"%.2f".format(ratio)}:1 < 4.5:1"
                            }
                        }
                    }
                }
            }
        }

        assertTrue(
            "Radial pie standard-look HC override failures (${failures.size}):\n${failures.take(20).joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun floaterChromeStatesMeetHighContrastFloorsAcrossAllPalettesAndLayouts() {
        assertEquals(64, Palettes.ALL.size)
        assertEquals(21, LayoutPacks.ALL.size)

        for (palette in Palettes.ALL) {
            for (layout in LayoutPacks.ALL) {
                val id = "${palette.key}\u00d7${layout.key}"
                val baseScheme = buildLinkpointColorScheme(palette, layout, highContrast = false)
                val defaultChrome = LookResolver.resolveFloaterChrome(
                    layout = layout,
                    colorScheme = baseScheme,
                    isActive = true,
                    isShaded = false,
                )
                val explicitFalseChrome = LookResolver.resolveFloaterChrome(
                    layout = layout,
                    colorScheme = baseScheme,
                    isActive = true,
                    isShaded = false,
                    highContrast = false,
                )
                assertEquals("$id highContrast=false must match default resolveFloaterChrome", defaultChrome, explicitFalseChrome)
                if (layout == LayoutPacks.COMPACT) {
                    assertEquals("$id COMPACT standard-contrast floater borderWidth must be 1.dp", 1.dp, defaultChrome.borderWidth)
                    assertEquals("$id COMPACT standard-contrast floater border.width must be 1.dp", 1.dp, defaultChrome.border?.width)
                }

                val hcScheme = buildLinkpointColorScheme(palette, layout, highContrast = true)
                val hcExtra = buildLinkpointExtraColors(palette, layout, hcScheme, highContrast = true)
                val hcLook = LookResolver.resolve(
                    layout = layout,
                    colorScheme = hcScheme,
                    extra = hcExtra,
                    paletteEffects = palette.effects,
                    paletteDesktopAdaptation = palette.desktopAdaptation,
                    highContrast = true,
                )

                val states = listOf(
                    "activeExpanded" to hcLook.resolveFloaterChrome(isActive = true, isShaded = false),
                    "activeShaded" to hcLook.resolveFloaterChrome(isActive = true, isShaded = true),
                    "inactiveExpanded" to hcLook.resolveFloaterChrome(isActive = false, isShaded = false),
                    "inactiveShaded" to hcLook.resolveFloaterChrome(isActive = false, isShaded = true),
                )
                for ((stateName, chrome) in states) {
                    val ctx = "$id[$stateName]"
                    if (layout == LayoutPacks.COMPACT) {
                        assertEquals("$ctx COMPACT high-contrast floater borderWidth must be 2.dp", 2.dp, chrome.borderWidth)
                        assertEquals("$ctx COMPACT high-contrast floater border.width must be 2.dp", 2.dp, chrome.border?.width)
                    }
                    val opaqueTitleBarBg = ColorContrast.compositeOver(chrome.titleBarBackground, chrome.windowSurface)

                    val borderColor = (chrome.border?.brush as? SolidColor)?.value
                    if (borderColor != null) {
                        assertContrast("$ctx border/windowSurface", borderColor, chrome.windowSurface, HIGH_CONTRAST_CHROME_FLOOR)
                    }
                    assertContrast(
                        "$ctx headerAccentRuleColor/titleBarBg",
                        chrome.headerAccentRuleColor,
                        opaqueTitleBarBg,
                        HIGH_CONTRAST_CHROME_FLOOR,
                    )
                    assertContrast(
                        "$ctx headerSecondaryRuleColor/titleBarBg",
                        chrome.headerSecondaryRuleColor,
                        opaqueTitleBarBg,
                        HIGH_CONTRAST_CHROME_FLOOR,
                    )
                    assertContrast(
                        "$ctx titleBarForeground/titleBarBg",
                        chrome.titleBarForeground,
                        opaqueTitleBarBg,
                        HIGH_CONTRAST_TEXT_FLOOR,
                    )
                    assertContrast(
                        "$ctx elbowBadgeForeground/elbowBadgeBackground",
                        chrome.elbowBadge.foreground,
                        chrome.elbowBadge.background,
                        HIGH_CONTRAST_TEXT_FLOOR,
                    )
                    if (chrome.elbowBadge.visible) {
                        assertContrast(
                            "$ctx elbowBadgeBackground/windowSurface",
                            chrome.elbowBadge.background,
                            chrome.windowSurface,
                            HIGH_CONTRAST_CHROME_FLOOR,
                        )
                        assertContrast(
                            "$ctx elbowBadgeSeparator/titleBarBg",
                            chrome.elbowBadge.separatorColor,
                            opaqueTitleBarBg,
                            HIGH_CONTRAST_CHROME_FLOOR,
                        )
                        assertContrast(
                            "$ctx elbowBadgeSeparator/elbowBadgeBackground",
                            chrome.elbowBadge.separatorColor,
                            chrome.elbowBadge.background,
                            HIGH_CONTRAST_CHROME_FLOOR,
                        )
                    }
                    val actionBg = ColorContrast.compositeOver(chrome.actionButtonBackground, opaqueTitleBarBg)
                    assertContrast(
                        "$ctx actionButtonForeground/actionBg",
                        chrome.actionButtonForeground,
                        actionBg,
                        HIGH_CONTRAST_TEXT_FLOOR,
                    )
                    val compositedActionFg = ColorContrast.compositeOver(
                        chrome.actionButtonForeground.copy(alpha = chrome.actionButtonAlpha),
                        actionBg,
                    )
                    assertContrast(
                        "$ctx compositedActionButton/actionBg",
                        compositedActionFg,
                        actionBg,
                        HIGH_CONTRAST_TEXT_FLOOR,
                    )
                }
            }
        }
    }

    @Test
    fun resolveThemedDividerStyleMeetsHighContrastFloorAcrossAllPalettes() {
        assertEquals(64, Palettes.ALL.size)
        val layout = LayoutPacks.PRESS

        for (palette in Palettes.ALL) {
            val baseScheme = buildLinkpointColorScheme(palette, layout, highContrast = false)
            val baseExtra = buildLinkpointExtraColors(palette, layout, baseScheme)
            val baseLook = LookResolver.resolve(
                layout = layout,
                colorScheme = baseScheme,
                extra = baseExtra,
                paletteEffects = palette.effects,
                paletteDesktopAdaptation = palette.desktopAdaptation,
                highContrast = false,
            )

            val hcScheme = buildLinkpointColorScheme(palette, layout, highContrast = true)
            val hcExtra = buildLinkpointExtraColors(palette, layout, hcScheme, highContrast = true)
            val hcLook = LookResolver.resolve(
                layout = layout,
                colorScheme = hcScheme,
                extra = hcExtra,
                paletteEffects = palette.effects,
                paletteDesktopAdaptation = palette.desktopAdaptation,
                highContrast = true,
            )

            for (style in ThemedDividerStyle.entries) {
                val ctx = "${palette.key}[${style.name}]"
                val defaultStyle = resolveThemedDividerStyle(baseLook, style = style)
                val explicitFalseStyle = resolveThemedDividerStyle(baseLook, style = style, highContrast = false)
                assertEquals("$ctx highContrast=false must match default", defaultStyle, explicitFalseStyle)
                assertContrast("$ctx standard color/cardContrastSurface", defaultStyle.color, baseLook.cardContrastSurface, ColorContrast.WCAG_AA_CHROME)
                assertContrast(
                    "$ctx standard secondaryColor/cardContrastSurface",
                    defaultStyle.secondaryColor,
                    baseLook.cardContrastSurface,
                    ColorContrast.WCAG_AA_CHROME,
                )

                val hcStyle = resolveThemedDividerStyle(hcLook, style = style, highContrast = true)
                assertContrast("$ctx hc color/cardContrastSurface", hcStyle.color, hcLook.cardContrastSurface, HIGH_CONTRAST_CHROME_FLOOR)
                assertContrast(
                    "$ctx hc secondaryColor/cardContrastSurface",
                    hcStyle.secondaryColor,
                    hcLook.cardContrastSurface,
                    HIGH_CONTRAST_CHROME_FLOOR,
                )
            }
        }
    }

    @Test
    fun retroBevelDividersDisableEtchedBevelInHighContrastAndMeet3To1StandardAcrossAllPalettes() {
        assertEquals(64, Palettes.ALL.size)
        for (layout in listOf(LayoutPacks.WINAMP, LayoutPacks.WIN95)) {
            for (palette in Palettes.ALL) {
                val baseScheme = buildLinkpointColorScheme(palette, layout, highContrast = false)
                val baseExtra = buildLinkpointExtraColors(palette, layout, baseScheme, highContrast = false)
                val baseLook = LookResolver.resolve(
                    layout = layout,
                    colorScheme = baseScheme,
                    extra = baseExtra,
                    paletteEffects = palette.effects,
                    paletteDesktopAdaptation = palette.desktopAdaptation,
                    highContrast = false,
                )
                val stdSingle = resolveThemedDividerStyle(baseLook, style = ThemedDividerStyle.SINGLE)
                assertTrue("${layout.key}/${palette.key} standard SINGLE must enable isEtchedBevel", stdSingle.isEtchedBevel)

                val etched = resolveEtchedDividerColors(
                    isLight = baseExtra.isLight,
                    colorScheme = baseScheme,
                    specularHighlight = baseExtra.specularHighlight,
                )
                val primaryEdge = if (baseExtra.isLight) etched.outerDark else etched.outerLight
                val surfaces = listOf(
                    "surface" to baseScheme.surface,
                    "surfaceContainer" to baseScheme.surfaceContainer,
                    "surfaceContainerHigh" to baseScheme.surfaceContainerHigh,
                    "surfaceContainerHighest" to baseScheme.surfaceContainerHighest,
                )
                for ((surfName, surf) in surfaces) {
                    assertContrast(
                        "${layout.key}/${palette.key} etched/$surfName",
                        primaryEdge.compositeOver(surf),
                        surf,
                        ColorContrast.WCAG_AA_CHROME,
                    )
                }

                val explicitHc = resolveThemedDividerStyle(baseLook, style = ThemedDividerStyle.SINGLE, highContrast = true)
                assertFalse("${layout.key}/${palette.key} explicit HC must disable isEtchedBevel", explicitHc.isEtchedBevel)
                assertTrue("${layout.key}/${palette.key} explicit HC thickness must be >= 2.dp", explicitHc.thickness >= 2.dp)
                assertContrast(
                    "${layout.key}/${palette.key} explicit HC color/cardContrastSurface",
                    explicitHc.color,
                    baseLook.cardContrastSurface,
                    HIGH_CONTRAST_CHROME_FLOOR,
                )

                val hcScheme = buildLinkpointColorScheme(palette, layout, highContrast = true)
                val hcExtra = buildLinkpointExtraColors(palette, layout, hcScheme, highContrast = true)
                val hcLook = LookResolver.resolve(
                    layout = layout,
                    colorScheme = hcScheme,
                    extra = hcExtra,
                    paletteEffects = palette.effects,
                    paletteDesktopAdaptation = palette.desktopAdaptation,
                    highContrast = true,
                )
                val hcSingle = resolveThemedDividerStyle(hcLook, style = ThemedDividerStyle.SINGLE)
                assertFalse("${layout.key}/${palette.key} look HC must disable isEtchedBevel", hcSingle.isEtchedBevel)
                assertTrue("${layout.key}/${palette.key} look HC thickness must be >= 2.dp", hcSingle.thickness >= 2.dp)
                assertContrast(
                    "${layout.key}/${palette.key} look HC color/cardContrastSurface",
                    hcSingle.color,
                    hcLook.cardContrastSurface,
                    HIGH_CONTRAST_CHROME_FLOOR,
                )
            }
        }
    }

    private fun assertExtraColorsMeetHighContrastFloors(
        id: String,
        hcScheme: ColorScheme,
        hcExtra: LinkpointColors,
    ) {
        val textSurfaces = listOf(
            "background" to hcScheme.background,
            "surface" to hcScheme.surface,
            "surfaceContainer" to hcScheme.surfaceContainer,
            "surfaceContainerHigh" to hcScheme.surfaceContainerHigh,
            "surfaceContainerHighest" to hcScheme.surfaceContainerHighest,
            "surfaceBright" to hcScheme.surfaceBright,
            "surfaceDim" to hcScheme.surfaceDim,
        )
        for ((surfName, surf) in textSurfaces) {
            assertContrast("$id ok/$surfName", hcExtra.ok, surf, HIGH_CONTRAST_TEXT_FLOOR)
            assertContrast("$id warn/$surfName", hcExtra.warn, surf, HIGH_CONTRAST_TEXT_FLOOR)
            assertContrast("$id info/$surfName", hcExtra.info, surf, HIGH_CONTRAST_TEXT_FLOOR)
        }

        val panelSurfaces = listOf(
            "background" to hcScheme.background,
            "surface" to hcScheme.surface,
            "surfaceContainerHigh" to hcScheme.surfaceContainerHigh,
        )
        for ((surfName, surf) in panelSurfaces) {
            assertContrast("$id badge/$surfName", hcExtra.badge, surf, HIGH_CONTRAST_CHROME_FLOOR)
        }

        assertContrast("$id onBadge/badge", hcExtra.onBadge, hcExtra.badge, HIGH_CONTRAST_TEXT_FLOOR)
        assertContrast("$id onOk/ok", hcExtra.onOk, hcExtra.ok, HIGH_CONTRAST_TEXT_FLOOR)
        assertContrast("$id onWarn/warn", hcExtra.onWarn, hcExtra.warn, HIGH_CONTRAST_TEXT_FLOOR)
        assertContrast("$id onInfo/info", hcExtra.onInfo, hcExtra.info, HIGH_CONTRAST_TEXT_FLOOR)
        assertContrast("$id onOverlayScrim/overlayScrim", hcExtra.onOverlayScrim, hcExtra.overlayScrim, HIGH_CONTRAST_TEXT_FLOOR)
        assertContrast("$id reticleHalo/primary", hcExtra.reticleHalo, hcScheme.primary, HIGH_CONTRAST_TEXT_FLOOR)

        val trackSurfaces = listOf(
            "background" to hcScheme.background,
            "surface" to hcScheme.surface,
            "surfaceContainerHigh" to hcScheme.surfaceContainerHigh,
            "surfaceContainerHighest" to hcScheme.surfaceContainerHighest,
            "trackFill" to hcExtra.trackFill,
            "hudScrim" to hcExtra.hudScrim,
        )
        for ((surfName, surf) in trackSurfaces) {
            assertContrast("$id trackOutline/$surfName", hcExtra.trackOutline, surf, HIGH_CONTRAST_CHROME_FLOOR)
        }

        assertContrast(
            "$id mutedTabOnBackground/background",
            hcExtra.mutedTabOnBackground,
            hcScheme.background,
            HIGH_CONTRAST_TEXT_FLOOR,
        )
        assertContrast(
            "$id mutedTabOnBackground/surfaceContainerLow",
            hcExtra.mutedTabOnBackground,
            hcScheme.surfaceContainerLow,
            HIGH_CONTRAST_TEXT_FLOOR,
        )

        val mutedSurfaces = listOf(
            "background" to hcScheme.background,
            "surface" to hcScheme.surface,
            "surfaceContainerLowest" to hcScheme.surfaceContainerLowest,
            "surfaceContainerLow" to hcScheme.surfaceContainerLow,
            "surfaceContainer" to hcScheme.surfaceContainer,
            "surfaceContainerHigh" to hcScheme.surfaceContainerHigh,
            "surfaceContainerHighest" to hcScheme.surfaceContainerHighest,
            "surfaceBright" to hcScheme.surfaceBright,
            "surfaceDim" to hcScheme.surfaceDim,
        )
        for ((surfName, surf) in mutedSurfaces) {
            assertContrast("$id mutedOnSurface/$surfName", hcExtra.mutedOnSurface, surf, HIGH_CONTRAST_TEXT_FLOOR)
        }
        for (tone in ContainerTone.entries) {
            val tint = hcScheme.subtleContainerTint(tone, highContrast = true)
            val onSurf = ColorContrast.compositeOver(tint, hcScheme.surface)
            val onHigh = ColorContrast.compositeOver(tint, hcScheme.surfaceContainerHigh)
            val onSurfFloor = minOf(
                HIGH_CONTRAST_TEXT_FLOOR,
                maxOf(ColorContrast.contrastRatio(Color.White, onSurf), ColorContrast.contrastRatio(Color.Black, onSurf)),
            )
            val onHighFloor = minOf(
                HIGH_CONTRAST_TEXT_FLOOR,
                maxOf(ColorContrast.contrastRatio(Color.White, onHigh), ColorContrast.contrastRatio(Color.Black, onHigh)),
            )
            assertContrast("$id mutedOnSurface/subtle(${tone.name},surface)", hcExtra.mutedOnSurface, onSurf, onSurfFloor)
            assertContrast("$id mutedOnSurface/subtle(${tone.name},surfaceContainerHigh)", hcExtra.mutedOnSurface, onHigh, onHighFloor)
        }
    }

    private fun assertLinkpointColorsEquals(
        label: String,
        expected: LinkpointColors,
        actual: LinkpointColors,
    ) {
        assertEquals("$label ok", expected.ok, actual.ok)
        assertEquals("$label warn", expected.warn, actual.warn)
        assertEquals("$label info", expected.info, actual.info)
        assertEquals("$label sky1", expected.sky1, actual.sky1)
        assertEquals("$label sky2", expected.sky2, actual.sky2)
        assertEquals("$label ground", expected.ground, actual.ground)
        assertEquals("$label ground2", expected.ground2, actual.ground2)
        assertEquals("$label badge", expected.badge, actual.badge)
        assertEquals("$label onBadge", expected.onBadge, actual.onBadge)
        assertEquals("$label onOk", expected.onOk, actual.onOk)
        assertEquals("$label onWarn", expected.onWarn, actual.onWarn)
        assertEquals("$label onInfo", expected.onInfo, actual.onInfo)
        assertEquals("$label isLight", expected.isLight, actual.isLight)
        assertEquals("$label overlayScrim", expected.overlayScrim, actual.overlayScrim)
        assertEquals("$label onOverlayScrim", expected.onOverlayScrim, actual.onOverlayScrim)
        assertEquals("$label specularHighlight", expected.specularHighlight, actual.specularHighlight)
        assertEquals("$label trackFill", expected.trackFill, actual.trackFill)
        assertEquals("$label trackOutline", expected.trackOutline, actual.trackOutline)
        assertEquals("$label hudScrim", expected.hudScrim, actual.hudScrim)
        assertEquals("$label reticleHalo", expected.reticleHalo, actual.reticleHalo)
        assertEquals("$label mutedTabOnBackground", expected.mutedTabOnBackground, actual.mutedTabOnBackground)
        assertEquals("$label mutedOnSurface", expected.mutedOnSurface, actual.mutedOnSurface)
        assertEquals("$label metallic", expected.metallic, actual.metallic)
    }

    @Test
    fun extraColorsPaletteOverloadMeetsHighContrastFloorsAcrossAllPalettesAndLayouts() {
        assertEquals(64, Palettes.ALL.size)
        assertEquals(21, LayoutPacks.ALL.size)

        for (palette in Palettes.ALL) {
            for (layout in LayoutPacks.ALL) {
                val id = "${palette.key}\u00d7${layout.key}"
                val defaultExtra = buildLinkpointExtraColors(palette, layout)
                val explicitFalseExtra = buildLinkpointExtraColors(palette, layout, highContrast = false)
                assertLinkpointColorsEquals("$id highContrast=false must match default", defaultExtra, explicitFalseExtra)

                val hcScheme = buildLinkpointColorScheme(palette, layout, highContrast = true)
                val hcExtra = buildLinkpointExtraColors(palette, layout, hcScheme, highContrast = true)
                val hcExtraDefaultScheme = buildLinkpointExtraColors(palette, layout, highContrast = true)
                assertLinkpointColorsEquals("$id omitted scheme with highContrast=true must match explicit hcScheme", hcExtra, hcExtraDefaultScheme)

                assertExtraColorsMeetHighContrastFloors(id, hcScheme, hcExtra)
            }
        }
    }

    @Test
    fun extraColorsDynamicOverloadMeetsHighContrastFloorsAcrossAllLayouts() {
        val dynamicSamples = listOf(
            "dynamicDark" to (darkColorScheme() to false),
            "dynamicLight" to (lightColorScheme() to true),
        )
        for ((sampleName, sample) in dynamicSamples) {
            val (rawScheme, isLight) = sample
            for (layout in LayoutPacks.ALL) {
                val id = "$sampleName\u00d7${layout.key}"
                val defaultExtra = buildLinkpointExtraColors(rawScheme, isLight = isLight, layout = layout)
                val explicitFalseExtra = buildLinkpointExtraColors(
                    rawScheme,
                    isLight = isLight,
                    layout = layout,
                    highContrast = false,
                )
                assertLinkpointColorsEquals("$id highContrast=false must match default", defaultExtra, explicitFalseExtra)

                val hcScheme = buildLinkpointColorScheme(rawScheme, isLight = isLight, layout = layout, highContrast = true)
                val hcExtra = buildLinkpointExtraColors(
                    rawScheme,
                    isLight = isLight,
                    layout = layout,
                    scheme = hcScheme,
                    highContrast = true,
                )
                val hcExtraDefaultScheme = buildLinkpointExtraColors(
                    rawScheme,
                    isLight = isLight,
                    layout = layout,
                    highContrast = true,
                )
                assertLinkpointColorsEquals("$id omitted scheme with highContrast=true must match explicit hcScheme", hcExtra, hcExtraDefaultScheme)

                assertExtraColorsMeetHighContrastFloors(id, hcScheme, hcExtra)
            }
        }
    }

    @Test
    fun borderStrokeEnforcesHighContrastTwoDpFloorAcrossMatrixWhilePreservingTransparentAndOptOut() {
        for (palette in Palettes.ALL) {
            for (layout in LayoutPacks.ALL) {
                val id = "${palette.key}×${layout.key}"
                val hcScheme = buildLinkpointColorScheme(palette, layout, highContrast = true)
                val hcExtra = buildLinkpointExtraColors(palette, layout, hcScheme, highContrast = true)
                val hcLook = LookResolver.resolve(
                    layout = layout,
                    colorScheme = hcScheme,
                    extra = hcExtra,
                    paletteEffects = palette.effects,
                    paletteDesktopAdaptation = palette.desktopAdaptation,
                    highContrast = true,
                )

                val zeroWidthStroke = hcLook.borderStroke(color = hcScheme.outlineVariant, width = 0.dp)
                assertTrue(
                    "$id hc borderStroke(width = 0.dp) width ${zeroWidthStroke.width} must be >= 2.dp",
                    zeroWidthStroke.width >= 2.dp,
                )
                assertEquals(
                    "$id hc borderStroke(width = 0.dp) must clamp to controlBorderWidth",
                    hcLook.controlBorderWidth,
                    zeroWidthStroke.width,
                )

                val oneDpStroke = hcLook.borderStroke(color = hcScheme.outlineVariant, width = 1.dp)
                assertEquals(
                    "$id hc borderStroke(width = 1.dp) must clamp to controlBorderWidth",
                    hcLook.controlBorderWidth,
                    oneDpStroke.width,
                )

                val transparentStroke = hcLook.borderStroke(color = Color.Transparent, width = 0.5.dp)
                assertEquals(
                    "$id hc borderStroke(Color.Transparent, width = 0.5.dp) must preserve requested width",
                    0.5.dp,
                    transparentStroke.width,
                )

                val optOutStroke = hcLook.borderStroke(
                    color = hcScheme.outlineVariant,
                    width = 0.75.dp,
                    enforceMinWidth = false,
                )
                assertEquals(
                    "$id hc borderStroke(enforceMinWidth = false, width = 0.75.dp) must preserve requested width",
                    0.75.dp,
                    optOutStroke.width,
                )
            }
        }
    }

    @Test
    fun liquidGlassAndSegmentedTokensMeetHighContrastFloorsAcrossAllPalettesAndLayouts() {
        assertEquals(64, Palettes.ALL.size)
        assertEquals(21, LayoutPacks.ALL.size)

        for (palette in Palettes.ALL) {
            for (layout in LayoutPacks.ALL) {
                val id = "${palette.key}\u00d7${layout.key}"
                val hcScheme = buildLinkpointColorScheme(palette, layout, highContrast = true)
                val hcExtra = buildLinkpointExtraColors(palette, layout, hcScheme, highContrast = true)
                val hcLook = LookResolver.resolve(
                    layout = layout,
                    colorScheme = hcScheme,
                    extra = hcExtra,
                    paletteEffects = palette.effects,
                    paletteDesktopAdaptation = palette.desktopAdaptation,
                    highContrast = true,
                )

                val chromeSurface = hcScheme.surfaceContainerHigh.copy(alpha = 1f)
                assertContrast("$id liquidGlassForeground/surfaceContainerHigh", hcLook.liquidGlassForeground, chromeSurface, HIGH_CONTRAST_TEXT_FLOOR)
                assertContrast(
                    "$id liquidGlassSecondaryForeground/surfaceContainerHigh",
                    hcLook.liquidGlassSecondaryForeground,
                    chromeSurface,
                    HIGH_CONTRAST_TEXT_FLOOR,
                )
                assertContrast(
                    "$id liquidGlassAccentForeground/surfaceContainerHigh",
                    hcLook.liquidGlassAccentForeground,
                    chromeSurface,
                    HIGH_CONTRAST_TEXT_FLOOR,
                )
                assertContrast("$id liquidGlassRimBorder/surfaceContainerHigh", hcLook.liquidGlassRimBorder, chromeSurface, HIGH_CONTRAST_CHROME_FLOOR)
                assertContrast(
                    "$id liquidGlassActivePillBorder/primaryContainer",
                    hcLook.liquidGlassActivePillBorder,
                    hcScheme.primaryContainer.copy(alpha = 1f),
                    HIGH_CONTRAST_CHROME_FLOOR,
                )

                val segActiveRefBg = if (hcLook.segActiveContainer == Color.Transparent) hcScheme.surface else hcLook.segActiveContainer
                val segInactiveRefBg = if (hcLook.segInactiveContainer == Color.Transparent) hcScheme.surface else hcLook.segInactiveContainer
                assertContrast("$id segActiveContent/segActiveRefBg", hcLook.segActiveContent, segActiveRefBg, HIGH_CONTRAST_TEXT_FLOOR)
                assertContrast("$id segInactiveContent/segInactiveRefBg", hcLook.segInactiveContent, segInactiveRefBg, HIGH_CONTRAST_TEXT_FLOOR)
            }
        }
    }

    @Test
    fun themedTabRowStyleMeetsHighContrastFloorsAcrossAllPalettesAndLayouts() {
        assertEquals(64, Palettes.ALL.size)
        assertEquals(21, LayoutPacks.ALL.size)

        for (palette in Palettes.ALL) {
            for (layout in LayoutPacks.ALL) {
                val id = "${palette.key}\u00d7${layout.key}"
                val hcScheme = buildLinkpointColorScheme(palette, layout, highContrast = true)
                val hcExtra = buildLinkpointExtraColors(palette, layout, hcScheme, highContrast = true)
                val hcLook = LookResolver.resolve(
                    layout = layout,
                    colorScheme = hcScheme,
                    extra = hcExtra,
                    paletteEffects = palette.effects,
                    paletteDesktopAdaptation = palette.desktopAdaptation,
                    highContrast = true,
                )

                val tabStyle = resolveThemedTabRowStyle(
                    look = hcLook,
                    inFrostedHost = false,
                    glassEnabled = false,
                    colorScheme = hcScheme,
                )
                val tabBg = if (tabStyle.containerColor == Color.Transparent) hcScheme.surface else tabStyle.containerColor
                assertContrast("$id tabRow contentColor", tabStyle.contentColor, tabBg, HIGH_CONTRAST_TEXT_FLOOR)
                assertContrast("$id tabRow unselectedContentColor", tabStyle.unselectedContentColor, tabBg, HIGH_CONTRAST_TEXT_FLOOR)
                if (tabStyle.showDivider && tabStyle.dividerColor != Color.Transparent) {
                    val dividerRefBg = if (hcLook.look.seg == SegStyle.TEXT) hcLook.cardContrastSurface else tabBg
                    assertContrast("$id tabRow dividerColor", tabStyle.dividerColor, dividerRefBg, HIGH_CONTRAST_CHROME_FLOOR)
                }

                // Also verify frosted (standalone + nested) and gloss branches directly when high-contrast floors are active.
                if (hcLook.look.seg == SegStyle.FILL) {
                    val frostedHcLook = hcLook.copy(surfaceTreatment = SurfaceTreatment.FROSTED)
                    val standaloneFrosted = resolveThemedTabRowStyle(
                        look = frostedHcLook,
                        inFrostedHost = false,
                        glassEnabled = true,
                        colorScheme = hcScheme,
                    )
                    val standaloneEnvelope = ColorContrast.frostedControlCompositeEnvelopeForContrast(
                        baseSurface = hcLook.sectionSurface,
                        alpha = ColorContrast.LIQUID_GLASS_TAB_ROW_ALPHA,
                        highlight = hcLook.specularHighlight,
                        isLight = hcLook.isLight,
                        highContrast = true,
                        refractionStrength = ColorContrast.LIQUID_GLASS_TAB_ROW_REFRACTION,
                        overlayColor = if (hcLook.paletteOverlayEnabled) hcLook.paletteOverlayColor else Color.Unspecified,
                        overlayOpacity = if (hcLook.paletteOverlayEnabled) hcLook.paletteOverlayOpacity else 0f,
                        overlayBlendMode = if (hcLook.paletteOverlayEnabled) hcLook.paletteOverlayBlendMode else null,
                    )
                    for (bg in standaloneEnvelope) {
                        assertContrast("$id frostedTabRow contentColor", standaloneFrosted.contentColor, bg, HIGH_CONTRAST_TEXT_FLOOR)
                        assertContrast("$id frostedTabRow unselectedContentColor", standaloneFrosted.unselectedContentColor, bg, HIGH_CONTRAST_TEXT_FLOOR)
                        assertContrast("$id frostedTabRow dividerColor", standaloneFrosted.dividerColor, bg, HIGH_CONTRAST_CHROME_FLOOR)
                    }

                    val nestedFrosted = resolveThemedTabRowStyle(
                        look = frostedHcLook,
                        inFrostedHost = true,
                        glassEnabled = true,
                        colorScheme = hcScheme,
                    )
                    val hostEnvelope = ColorContrast.frostedControlCompositeEnvelopeForContrast(
                        baseSurface = hcScheme.surfaceContainerHigh,
                        alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
                        highlight = hcLook.specularHighlight,
                        isLight = hcLook.isLight,
                        highContrast = true,
                        refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                        overlayColor = if (hcLook.paletteOverlayEnabled) hcLook.paletteOverlayColor else Color.Unspecified,
                        overlayOpacity = if (hcLook.paletteOverlayEnabled) hcLook.paletteOverlayOpacity else 0f,
                        overlayBlendMode = if (hcLook.paletteOverlayEnabled) hcLook.paletteOverlayBlendMode else null,
                    )
                    val nestedEnvelope = hostEnvelope + hostEnvelope.map { ColorContrast.compositeOver(nestedFrosted.containerColor, it) }
                    for (bg in nestedEnvelope) {
                        assertContrast("$id nestedFrostedTabRow contentColor", nestedFrosted.contentColor, bg, HIGH_CONTRAST_TEXT_FLOOR)
                        assertContrast("$id nestedFrostedTabRow unselectedContentColor", nestedFrosted.unselectedContentColor, bg, HIGH_CONTRAST_TEXT_FLOOR)
                        assertContrast("$id nestedFrostedTabRow dividerColor", nestedFrosted.dividerColor, bg, HIGH_CONTRAST_CHROME_FLOOR)
                    }

                    val glossHcLook = hcLook.copy(surfaceTreatment = SurfaceTreatment.GLOSS)
                    val glossStyle = resolveThemedTabRowStyle(
                        look = glossHcLook,
                        inFrostedHost = false,
                        glassEnabled = true,
                        colorScheme = hcScheme,
                    )
                    val glossedBg = ColorContrast.aeroGlossCompositedSurface(hcLook.sectionSurface, hcLook.specularHighlight)
                    val glossMaxFloor = minOf(
                        HIGH_CONTRAST_TEXT_FLOOR,
                        maxOf(
                            ColorContrast.contrastRatio(ColorContrast.WHITE, glossedBg),
                            ColorContrast.contrastRatio(ColorContrast.BLACK, glossedBg),
                        ),
                    )
                    assertContrast("$id glossTabRow contentColor/base", glossStyle.contentColor, hcLook.sectionSurface, HIGH_CONTRAST_TEXT_FLOOR)
                    assertContrast("$id glossTabRow contentColor/gloss", glossStyle.contentColor, glossedBg, glossMaxFloor)
                    assertContrast("$id glossTabRow unselected/base", glossStyle.unselectedContentColor, hcLook.sectionSurface, HIGH_CONTRAST_TEXT_FLOOR)
                    assertContrast("$id glossTabRow unselected/gloss", glossStyle.unselectedContentColor, glossedBg, glossMaxFloor)
                    assertContrast("$id glossTabRow divider/base", glossStyle.dividerColor, hcLook.sectionSurface, HIGH_CONTRAST_CHROME_FLOOR)
                    assertContrast("$id glossTabRow divider/gloss", glossStyle.dividerColor, glossedBg, HIGH_CONTRAST_CHROME_FLOOR)
                }
            }
        }
    }

    @Test
    fun frostedCanvasSurfaceAndAccentInkHelpersMeetHighContrastFloorsAcrossAllPalettesAndLayouts() {
        assertEquals(64, Palettes.ALL.size)
        assertEquals(21, LayoutPacks.ALL.size)

        for (palette in Palettes.ALL) {
            for (layout in LayoutPacks.ALL) {
                val id = "${palette.key}\u00d7${layout.key}"
                val hcScheme = buildLinkpointColorScheme(palette, layout, highContrast = true)
                val hcExtra = buildLinkpointExtraColors(palette, layout, hcScheme, highContrast = true)
                val hcLook = LookResolver.resolve(
                    layout = layout,
                    colorScheme = hcScheme,
                    extra = hcExtra,
                    paletteEffects = palette.effects,
                    paletteDesktopAdaptation = palette.desktopAdaptation,
                    highContrast = true,
                )

                val opaqueCanvasTokens = resolveLiquidGlassCanvasTokens(
                    baseTint = hcScheme.surfaceContainerHigh,
                    look = hcLook,
                    colorScheme = hcScheme,
                    extraColors = hcExtra,
                    glassEnabled = false,
                )
                for (bg in opaqueCanvasTokens.compositeEnvelope) {
                    assertContrast("$id opaqueCanvas rimBorderColor", opaqueCanvasTokens.rimBorderColor, bg, HIGH_CONTRAST_CHROME_FLOOR)
                }

                val frostedCanvasTokens = resolveLiquidGlassCanvasTokens(
                    baseTint = hcScheme.surfaceContainerHigh,
                    look = hcLook,
                    colorScheme = hcScheme,
                    extraColors = hcExtra,
                    glassEnabled = true,
                )
                val anchorInk = if (frostedCanvasTokens.isLight) ColorContrast.BLACK else ColorContrast.WHITE
                for (bg in frostedCanvasTokens.compositeEnvelope) {
                    assertContrast("$id frostedCanvas anchorInk", anchorInk, bg, HIGH_CONTRAST_TEXT_FLOOR)
                    assertContrast("$id frostedCanvas rimBorderColor", frostedCanvasTokens.rimBorderColor, bg, HIGH_CONTRAST_CHROME_FLOOR)
                }

                val frostedSpec = resolveFrostedSurfaceTreatment(
                    resolvedContainer = hcScheme.surfaceContainerHigh,
                    isLight = hcExtra.isLight,
                    colorScheme = hcScheme,
                    frostedRimBorderColor = hcScheme.outlineVariant,
                    rawContentColor = hcScheme.onSurface,
                    minTextContrast = hcLook.textFloor,
                    minChromeContrast = hcLook.chromeFloor,
                )
                for (bg in frostedSpec.compositeEnvelope) {
                    assertContrast("$id frostedSpec rimBorderColor", frostedSpec.rimBorderColor, bg, HIGH_CONTRAST_CHROME_FLOOR)
                    assertContrast("$id frostedSpec contentColor", frostedSpec.contentColor, bg, HIGH_CONTRAST_TEXT_FLOOR)
                    assertContrast("$id frostedSpec onSurface", frostedSpec.onSurface, bg, HIGH_CONTRAST_TEXT_FLOOR)
                    assertContrast("$id frostedSpec onSurfaceVariant", frostedSpec.onSurfaceVariant, bg, HIGH_CONTRAST_TEXT_FLOOR)
                    assertContrast("$id frostedSpec primary", frostedSpec.primary, bg, HIGH_CONTRAST_TEXT_FLOOR)
                    assertContrast("$id frostedSpec secondary", frostedSpec.secondary, bg, HIGH_CONTRAST_TEXT_FLOOR)
                    assertContrast("$id frostedSpec tertiary", frostedSpec.tertiary, bg, HIGH_CONTRAST_TEXT_FLOOR)
                    assertContrast("$id frostedSpec error", frostedSpec.error, bg, HIGH_CONTRAST_TEXT_FLOOR)
                }

                val customAccent = resolveFrostedAccentInk(
                    isFrosted = true,
                    look = hcLook,
                    fallback = hcScheme.secondary,
                    preferred = hcScheme.secondary,
                    colorScheme = hcScheme,
                    isLight = hcExtra.isLight,
                )
                val accentEnvelope = ColorContrast.frostedControlCompositeEnvelopeForContrast(
                    baseSurface = hcScheme.surfaceContainerHigh.copy(alpha = 1f),
                    alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
                    highlight = ColorContrast.defaultLiquidGlassHighlight(hcScheme.onSurface, hcExtra.isLight),
                    isLight = hcExtra.isLight,
                    highContrast = true,
                    refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                )
                for (bg in accentEnvelope) {
                    assertContrast("$id resolveFrostedAccentInk custom", customAccent, bg, HIGH_CONTRAST_TEXT_FLOOR)
                }
            }
        }
    }

    @Test
    fun liquidGlassDrawCacheInvalidatesWhenContrastFloorChanges() {
        val cache = LiquidGlassDrawCache()
        val baseTint = Color(0xFF2E3440)
        val highlight = Color.White
        val outline = Color(0xFF5A6270)

        var tintComputeCount = 0
        val aaTint1 = cache.resolvedLiquidGlassTint(
            baseTint = baseTint,
            paletteOverlayEnabled = false,
            overlayColor = Color.Unspecified,
            overlayOpacity = 0f,
            overlayBlendMode = null,
            alpha = 0.72f,
            highlight = highlight,
            isLight = false,
            refractionStrength = 1.0f,
            minTextContrast = ColorContrast.WCAG_AA_TEXT,
            computeTint = {
                tintComputeCount++
                ColorContrast.resolveLiquidGlassTint(
                    baseTint = baseTint,
                    alpha = 0.72f,
                    highlight = highlight,
                    isLight = false,
                    refractionStrength = 1.0f,
                    minTextContrast = ColorContrast.WCAG_AA_TEXT,
                )
            },
        )
        val aaTint2 = cache.resolvedLiquidGlassTint(
            baseTint = baseTint,
            paletteOverlayEnabled = false,
            overlayColor = Color.Unspecified,
            overlayOpacity = 0f,
            overlayBlendMode = null,
            alpha = 0.72f,
            highlight = highlight,
            isLight = false,
            refractionStrength = 1.0f,
            minTextContrast = ColorContrast.WCAG_AA_TEXT,
            computeTint = {
                tintComputeCount++
                Color.Red
            },
        )
        assertEquals("Same AA floor must hit tint cache", 1, tintComputeCount)
        assertEquals(aaTint1, aaTint2)

        val hcTint = cache.resolvedLiquidGlassTint(
            baseTint = baseTint,
            paletteOverlayEnabled = false,
            overlayColor = Color.Unspecified,
            overlayOpacity = 0f,
            overlayBlendMode = null,
            alpha = 0.72f,
            highlight = highlight,
            isLight = false,
            refractionStrength = 1.0f,
            minTextContrast = ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
            computeTint = {
                tintComputeCount++
                ColorContrast.resolveLiquidGlassTintForContrast(
                    baseTint = baseTint,
                    alpha = 0.72f,
                    highlight = highlight,
                    isLight = false,
                    highContrast = true,
                    refractionStrength = 1.0f,
                )
            },
        )
        assertEquals("Switching to 7.0:1 floor must invalidate tint cache", 2, tintComputeCount)
        for (bg in ColorContrast.liquidGlassCompositeEnvelope(hcTint, highlight, isLight = false, refractionStrength = 1.0f)) {
            assertContrast("hcTint envelope", ColorContrast.WHITE, bg, HIGH_CONTRAST_TEXT_FLOOR)
        }

        val aaBorder = cache.resolvedLiquidGlassBorderColor(
            explicitBorderColor = null,
            outlineVariant = outline,
            opaqueSurfaceColor = baseTint,
            tint = hcTint,
            highlight = highlight,
            isLight = false,
            refractionStrength = 1.0f,
            minChromeContrast = ColorContrast.WCAG_AA_CHROME,
        )
        val hcBorder = cache.resolvedLiquidGlassBorderColor(
            explicitBorderColor = null,
            outlineVariant = outline,
            opaqueSurfaceColor = baseTint,
            tint = hcTint,
            highlight = highlight,
            isLight = false,
            refractionStrength = 1.0f,
            minChromeContrast = ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
        )
        val borderEnvelope = listOf(baseTint, hcTint.copy(alpha = 1f)) +
            ColorContrast.liquidGlassCompositeEnvelope(hcTint, highlight, isLight = false, refractionStrength = 1.0f)
        for (bg in borderEnvelope) {
            assertContrast("hcBorder/envelope", hcBorder, bg, HIGH_CONTRAST_CHROME_FLOOR)
        }
        assertTrue(
            "HC border luminance should be >= AA border luminance on dark surface",
            ColorContrast.relativeLuminance(hcBorder) >= ColorContrast.relativeLuminance(aaBorder),
        )
    }

    @Test
    fun subtleContainerTintMeetsHighContrastFloorAcrossAllPalettesLayoutsAndDynamicSchemes() {
        assertEquals(64, Palettes.ALL.size)
        assertEquals(21, LayoutPacks.ALL.size)

        fun verifyScheme(id: String, scheme: ColorScheme) {
            for (tone in ContainerTone.entries) {
                val defaultTint = scheme.subtleContainerTint(tone)
                val explicitFalseTint = scheme.subtleContainerTint(tone, highContrast = false)
                assertEquals("$id/$tone highContrast=false must match default", defaultTint, explicitFalseTint)

                val hcTint = scheme.subtleContainerTint(tone, highContrast = true)
                assertTrue(
                    "$id/$tone hcTint alpha ${hcTint.alpha} must not exceed $MAX_SUBTLE_CONTAINER_TINT_ALPHA",
                    hcTint.alpha <= MAX_SUBTLE_CONTAINER_TINT_ALPHA + 0.0001f,
                )

                val foregrounds = when (tone) {
                    ContainerTone.PRIMARY -> listOf("onSurface" to scheme.onSurface, "onSurfaceVariant" to scheme.onSurfaceVariant, "primary" to scheme.primary)
                    ContainerTone.SECONDARY -> listOf("onSurface" to scheme.onSurface, "onSurfaceVariant" to scheme.onSurfaceVariant, "primary" to scheme.primary, "secondary" to scheme.secondary)
                    ContainerTone.TERTIARY -> listOf("onSurface" to scheme.onSurface, "onSurfaceVariant" to scheme.onSurfaceVariant, "primary" to scheme.primary, "tertiary" to scheme.tertiary)
                    ContainerTone.ERROR -> listOf("onSurface" to scheme.onSurface, "onSurfaceVariant" to scheme.onSurfaceVariant, "primary" to scheme.primary, "error" to scheme.error)
                }
                val backdrops = listOf(
                    "surface" to scheme.surface,
                    "surfaceContainerHigh" to scheme.surfaceContainerHigh,
                    "surfaceContainerHighest" to scheme.surfaceContainerHighest,
                )
                for ((bgName, bg) in backdrops) {
                    val composited = ColorContrast.compositeOver(hcTint, bg)
                    for ((fgName, fg) in foregrounds) {
                        assertContrast(
                            "$id/$tone $fgName on subtleContainerTint($bgName)",
                            fg,
                            composited,
                            HIGH_CONTRAST_TEXT_FLOOR,
                        )
                    }
                }
            }
        }

        for (palette in Palettes.ALL) {
            for (layout in LayoutPacks.ALL) {
                val hcScheme = buildLinkpointColorScheme(palette, layout, highContrast = true)
                verifyScheme("${palette.key}×${layout.key}", hcScheme)
            }
        }

        val dynamicSamples = listOf(
            "dynamicDark" to (darkColorScheme() to false),
            "dynamicLight" to (lightColorScheme() to true),
        )
        for ((sampleName, sample) in dynamicSamples) {
            val (rawScheme, isLight) = sample
            for (layout in LayoutPacks.ALL) {
                val hcScheme = buildLinkpointColorScheme(rawScheme, isLight = isLight, layout = layout, highContrast = true)
                verifyScheme("$sampleName×${layout.key}", hcScheme)
            }
        }

        // Explicit regression check for paper PRIMARY tone in high-contrast mode.
        val paperHc = buildLinkpointColorScheme(Palettes.byKey("paper"), LayoutPacks.M3_EXPRESSIVE, highContrast = true)
        val paperPrimaryTint = paperHc.subtleContainerTint(ContainerTone.PRIMARY, highContrast = true)
        for (bg in listOf(paperHc.surface, paperHc.surfaceContainerHigh, paperHc.surfaceContainerHighest)) {
            val composited = ColorContrast.compositeOver(paperPrimaryTint, bg)
            assertContrast("paper/PRIMARY onSurface", paperHc.onSurface, composited, HIGH_CONTRAST_TEXT_FLOOR)
            assertContrast("paper/PRIMARY onSurfaceVariant", paperHc.onSurfaceVariant, composited, HIGH_CONTRAST_TEXT_FLOOR)
            assertContrast("paper/PRIMARY primary", paperHc.primary, composited, HIGH_CONTRAST_TEXT_FLOOR)
        }
    }

    @Test
    fun lcarsChromeResolverMeetsHighContrastFloorsAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)

        for (palette in Palettes.ALL) {
            val id = "${palette.key}×lcars"
            val baseScheme = buildLinkpointColorScheme(palette, LayoutPacks.LCARS, highContrast = false)
            assertEquals(
                "$id highContrast=false must match default",
                resolveLcarsChromeColors(baseScheme),
                resolveLcarsChromeColors(baseScheme, highContrast = false),
            )

            val hcScheme = buildLinkpointColorScheme(palette, LayoutPacks.LCARS, highContrast = true)
            val lcars = resolveLcarsChromeColors(hcScheme, highContrast = true)

            assertContrast("$id activePrimary fg", lcars.activePrimaryBlock.foreground, lcars.activePrimaryBlock.background, HIGH_CONTRAST_TEXT_FLOOR)
            assertContrast("$id activePrimary code", lcars.activePrimaryBlock.codeColor, lcars.activePrimaryBlock.background, HIGH_CONTRAST_TEXT_FLOOR)
            assertContrast("$id activePrimary badgeBg/bg", lcars.activePrimaryBlock.badgeBackground, lcars.activePrimaryBlock.background, HIGH_CONTRAST_CHROME_FLOOR)
            assertContrast("$id activePrimary badgeFg", lcars.activePrimaryBlock.badgeForeground, lcars.activePrimaryBlock.badgeBackground, HIGH_CONTRAST_TEXT_FLOOR)

            lcars.inactivePrimaryBlocks.forEachIndexed { idx, block ->
                assertContrast("$id inactivePrimary[$idx] bg/background", block.background, hcScheme.background, HIGH_CONTRAST_CHROME_FLOOR)
                assertContrast("$id inactivePrimary[$idx] bg/surface", block.background, hcScheme.surface, HIGH_CONTRAST_CHROME_FLOOR)
                assertContrast("$id inactivePrimary[$idx] fg", block.foreground, block.background, HIGH_CONTRAST_TEXT_FLOOR)
                assertContrast("$id inactivePrimary[$idx] code", block.codeColor, block.background, HIGH_CONTRAST_TEXT_FLOOR)
                assertContrast("$id inactivePrimary[$idx] badgeBg/bg", block.badgeBackground, block.background, HIGH_CONTRAST_CHROME_FLOOR)
                assertContrast("$id inactivePrimary[$idx] badgeFg", block.badgeForeground, block.badgeBackground, HIGH_CONTRAST_TEXT_FLOOR)
            }

            assertContrast("$id activeSub bg/background", lcars.activeSubViewBlock.background, hcScheme.background, HIGH_CONTRAST_CHROME_FLOOR)
            assertContrast("$id activeSub bg/inactiveSub", lcars.activeSubViewBlock.background, lcars.inactiveSubViewBlock.background, HIGH_CONTRAST_CHROME_FLOOR)
            assertContrast("$id activeSub fg", lcars.activeSubViewBlock.foreground, lcars.activeSubViewBlock.background, HIGH_CONTRAST_TEXT_FLOOR)
            assertContrast("$id activeSub code", lcars.activeSubViewBlock.codeColor, lcars.activeSubViewBlock.background, HIGH_CONTRAST_TEXT_FLOOR)
            assertContrast("$id activeSub badgeFg", lcars.activeSubViewBlock.badgeForeground, lcars.activeSubViewBlock.badgeBackground, HIGH_CONTRAST_TEXT_FLOOR)

            assertContrast("$id inactiveSub border/background", lcars.inactiveSubViewBlock.borderColor, hcScheme.background, HIGH_CONTRAST_CHROME_FLOOR)
            assertContrast("$id inactiveSub fg", lcars.inactiveSubViewBlock.foreground, lcars.inactiveSubViewBlock.background, HIGH_CONTRAST_TEXT_FLOOR)
            assertContrast("$id inactiveSub code", lcars.inactiveSubViewBlock.codeColor, lcars.inactiveSubViewBlock.background, HIGH_CONTRAST_TEXT_FLOOR)
            assertContrast("$id inactiveSub badgeBg/bg", lcars.inactiveSubViewBlock.badgeBackground, lcars.inactiveSubViewBlock.background, HIGH_CONTRAST_CHROME_FLOOR)
            assertContrast("$id inactiveSub badgeFg", lcars.inactiveSubViewBlock.badgeForeground, lcars.inactiveSubViewBlock.badgeBackground, HIGH_CONTRAST_TEXT_FLOOR)

            assertContrast("$id lowerSpine bg/background", lcars.lowerSpineBackground, hcScheme.background, HIGH_CONTRAST_CHROME_FLOOR)
            assertContrast("$id lowerSpine fg", lcars.lowerSpineForeground, lcars.lowerSpineBackground, HIGH_CONTRAST_TEXT_FLOOR)
        }
    }

    @Test
    fun pipBoyContrastTokensAndTacticalAccentMeetHighContrastFloorsAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)

        for (palette in Palettes.ALL) {
            val id = "${palette.key}×pip_boy"
            val defaultScheme = buildLinkpointColorScheme(palette, LayoutPacks.PIP_BOY)
            val baseScheme = buildLinkpointColorScheme(palette, LayoutPacks.PIP_BOY, highContrast = false)
            val defaultExtra = buildLinkpointExtraColors(palette, LayoutPacks.PIP_BOY)
            val baseExtra = buildLinkpointExtraColors(palette, LayoutPacks.PIP_BOY, highContrast = false)
            assertEquals(
                "$id highContrast=false runtime tokens must match default",
                resolvePipBoyRuntimeContrastTokens(
                    colorScheme = defaultScheme,
                    isLight = defaultExtra.isLight,
                    trackOutline = defaultExtra.trackOutline,
                    highContrast = false,
                ),
                resolvePipBoyRuntimeContrastTokens(
                    colorScheme = baseScheme,
                    isLight = baseExtra.isLight,
                    trackOutline = baseExtra.trackOutline,
                    highContrast = false,
                ),
            )
            assertEquals(
                "$id highContrast=false tactical accent must match default",
                resolvePipBoyTacticalAccentColor(
                    accentColor = defaultScheme.primary,
                    surfaceBackground = defaultScheme.background,
                    highContrast = false,
                ),
                resolvePipBoyTacticalAccentColor(
                    accentColor = baseScheme.primary,
                    surfaceBackground = baseScheme.background,
                    highContrast = false,
                ),
            )

            val hcScheme = buildLinkpointColorScheme(palette, LayoutPacks.PIP_BOY, highContrast = true)
            val hcExtra = buildLinkpointExtraColors(palette, LayoutPacks.PIP_BOY, highContrast = true)
            val hcLook = LookResolver.resolve(LayoutPacks.PIP_BOY, hcScheme, hcExtra, highContrast = true)
            val tokens = resolvePipBoyRuntimeContrastTokens(
                colorScheme = hcScheme,
                isLight = hcExtra.isLight,
                trackOutline = hcExtra.trackOutline,
                highContrast = true,
            )

            val bg = hcScheme.background.copy(alpha = 1f)
            val surface = hcScheme.surface.copy(alpha = 1f)
            val surfaceLow = hcScheme.surfaceContainerLow.copy(alpha = 1f)
            val chromeSurfaces = listOf(
                "background" to bg,
                "surface" to surface,
                "surfaceContainerLow" to surfaceLow,
            )

            // Row and composer borders >= 4.5:1 against background
            for ((label, border) in listOf(
                "incomingRowBorder" to tokens.incomingRowBorder,
                "outgoingHistoricalRowBorder" to tokens.outgoingHistoricalRowBorder,
                "outgoingLiveRowBorder" to tokens.outgoingLiveRowBorder,
                "composerBorder" to tokens.composerBorder,
            )) {
                assertContrast(
                    "$id $label/background",
                    ColorContrast.compositeOver(border, bg),
                    bg,
                    HIGH_CONTRAST_CHROME_FLOOR,
                )
            }

            // Shared chrome tokens >= 4.5:1 against background, surface, surfaceContainerLow
            for ((label, chromeColor) in listOf(
                "inactiveBorder" to tokens.inactiveBorder,
                "sectionDivider" to tokens.sectionDivider,
                "telemetryIdleBar" to tokens.telemetryIdleBar,
                "badgeBorder" to tokens.badgeBorder,
            )) {
                for ((surfaceLabel, surfaceColor) in chromeSurfaces) {
                    assertContrast(
                        "$id $label/$surfaceLabel",
                        ColorContrast.compositeOver(chromeColor, surfaceColor),
                        surfaceColor,
                        HIGH_CONTRAST_CHROME_FLOOR,
                    )
                }
            }

            // Outgoing row fills preserve >= 7.0:1 onSurface text contrast
            for ((label, fill) in listOf(
                "outgoingHistoricalRowFill" to tokens.outgoingHistoricalRowFill,
                "outgoingLiveRowFill" to tokens.outgoingLiveRowFill,
            )) {
                val compositedFill = ColorContrast.compositeOver(fill, bg)
                assertContrast("$id onSurface/$label", hcScheme.onSurface, compositedFill, HIGH_CONTRAST_TEXT_FLOOR)
            }

            // Timestamps >= 7.0:1 across all row surfaces
            val rowSurfaces = listOf(
                "background" to bg,
                "incomingHistoricalRowFill" to tokens.incomingHistoricalRowFill,
                "outgoingHistoricalRowFill" to tokens.outgoingHistoricalRowFill,
                "outgoingLiveRowFill" to tokens.outgoingLiveRowFill,
            )
            for ((surfaceLabel, rowSurface) in rowSurfaces) {
                assertContrast("$id timestampLiveColor/$surfaceLabel", tokens.timestampLiveColor, rowSurface, HIGH_CONTRAST_TEXT_FLOOR)
                assertContrast("$id timestampHistoricalColor/$surfaceLabel", tokens.timestampHistoricalColor, rowSurface, HIGH_CONTRAST_TEXT_FLOOR)
            }

            // Link gauge empty bar >= 4.5:1 over high-contrast subtleContainerTint(PRIMARY)
            val gaugeTint = hcScheme.subtleContainerTint(ContainerTone.PRIMARY, highContrast = true)
            for ((surfaceLabel, backdrop) in chromeSurfaces) {
                val cellBg = ColorContrast.compositeOver(gaugeTint, backdrop)
                assertContrast("$id linkGaugeEmptyBar/$surfaceLabel", tokens.linkGaugeEmptyBar, cellBg, HIGH_CONTRAST_CHROME_FLOOR)
            }

            // Radar scope ticks and crosshair >= 4.5:1 over scopeHalo
            val scopeHalo = tokens.scopeHalo.copy(alpha = 1f)
            assertContrast("$id scopeCardinalTick/scopeHalo", tokens.scopeCardinalTick, scopeHalo, HIGH_CONTRAST_CHROME_FLOOR)
            assertContrast("$id scopeMinorTick/scopeHalo", tokens.scopeMinorTick, scopeHalo, HIGH_CONTRAST_CHROME_FLOOR)
            assertContrast("$id scopeCrosshair/scopeHalo", tokens.scopeCrosshair, scopeHalo, HIGH_CONTRAST_CHROME_FLOOR)

            // Tactical accent color >= 4.5:1 across shell and overlay surfaces
            val tacticalSurfaces = listOf(
                "background" to bg,
                "surface" to surface,
                "surfaceContainerLow" to surfaceLow,
                "panelSurface" to hcLook.panelSurface.copy(alpha = 1f),
                "viewportOverlaySurface" to hcLook.viewportOverlaySurface.copy(alpha = 1f),
            )
            for ((surfaceLabel, tacticalBg) in tacticalSurfaces) {
                val accent = resolvePipBoyTacticalAccentColor(
                    accentColor = hcScheme.primary,
                    surfaceBackground = tacticalBg,
                    highContrast = true,
                )
                assertContrast("$id tacticalAccent/$surfaceLabel", accent, tacticalBg, HIGH_CONTRAST_CHROME_FLOOR)
            }
        }
    }

    @Test
    fun searchHighlightColorsMeetHighContrastFloorAcrossAll64PalettesInStandardAndOledVoid() {
        assertEquals(64, Palettes.ALL.size)
        val modes = listOf(
            "standard" to LayoutPacks.M3_EXPRESSIVE,
            "oledVoid" to LayoutPacks.LCARS,
        )

        for (palette in Palettes.ALL) {
            for ((modeName, layout) in modes) {
                val id = "${palette.key}×$modeName"
                val baseScheme = buildLinkpointColorScheme(palette, layout, highContrast = false)
                assertEquals(
                    "$id highContrast=false must match default",
                    baseScheme.searchHighlightColors(),
                    baseScheme.searchHighlightColors(highContrast = false),
                )

                val hcScheme = buildLinkpointColorScheme(palette, layout, highContrast = true)
                val hcHighlight = hcScheme.searchHighlightColors(highContrast = true)
                assertContrast(
                    "$id active search highlight",
                    hcHighlight.activeForeground,
                    hcHighlight.activeBackground,
                    HIGH_CONTRAST_TEXT_FLOOR,
                )

                val chatSurfaces = listOf(
                    "surface" to hcScheme.surface,
                    "surfaceContainerLow" to hcScheme.surfaceContainerLow,
                    "surfaceContainer" to hcScheme.surfaceContainer,
                    "surfaceContainerHigh" to hcScheme.surfaceContainerHigh,
                )
                for ((surfName, bg) in chatSurfaces) {
                    val composited = ColorContrast.compositeOver(hcHighlight.inactiveBackground, bg)
                    if (hcHighlight.inactiveForeground == Color.Unspecified) {
                        assertContrast("$id onSurface on inactive/$surfName", hcScheme.onSurface, composited, HIGH_CONTRAST_TEXT_FLOOR)
                        assertContrast("$id onSurfaceVariant on inactive/$surfName", hcScheme.onSurfaceVariant, composited, HIGH_CONTRAST_TEXT_FLOOR)
                    } else {
                        assertContrast("$id fallback inactive/$surfName", hcHighlight.inactiveForeground, composited, HIGH_CONTRAST_TEXT_FLOOR)
                    }
                }
            }
        }
    }

    @Test
    fun mapCartographicPaletteMeetsHighContrastFloorAcrossAll64PalettesInStandardAndOledVoid() {
        assertEquals(64, Palettes.ALL.size)
        val modes = listOf(
            "standard" to LayoutPacks.M3_EXPRESSIVE,
            "oledVoid" to LayoutPacks.LCARS,
        )

        for (palette in Palettes.ALL) {
            for ((modeName, layout) in modes) {
                val id = "${palette.key}×$modeName"
                val baseScheme = buildLinkpointColorScheme(palette, layout, highContrast = false)
                val baseExtra = buildLinkpointExtraColors(palette, layout, baseScheme, highContrast = false)
                assertEquals(
                    "$id highContrast=false must match default",
                    baseExtra.mapCartographicPalette(),
                    baseExtra.mapCartographicPalette(highContrast = false),
                )

                val hcScheme = buildLinkpointColorScheme(palette, layout, highContrast = true)
                val hcExtra = buildLinkpointExtraColors(palette, layout, hcScheme, highContrast = true)
                val hcMap = hcExtra.mapCartographicPalette(highContrast = true)

                assertContrast("$id waterChromeAccent/water", hcMap.waterChromeAccent, hcMap.water, HIGH_CONTRAST_TEXT_FLOOR)
                assertContrast("$id overlayInk/overlayScrim", hcMap.overlayInk, hcMap.overlayScrim, HIGH_CONTRAST_TEXT_FLOOR)
                for (tile in listOf(Color.Black, Color.White)) {
                    val composite = ColorContrast.blend(tile, hcMap.overlayScrim, MAP_LABEL_SCRIM_ALPHA)
                    assertContrast("$id overlayInk/scrim over $tile", hcMap.overlayInk, composite, HIGH_CONTRAST_TEXT_FLOOR)
                }
                assertContrast("$id badgeForeground/badgeBackground", hcMap.badgeForeground, hcMap.badgeBackground, HIGH_CONTRAST_TEXT_FLOOR)
            }
        }
    }

    @Test
    fun resolveThemedSurfaceStyleHonorsLookTextFloorAcrossAll64PalettesInStandardAndOledVoid() {
        assertEquals(64, Palettes.ALL.size)
        val modes = listOf(
            "standard" to LayoutPacks.M3_EXPRESSIVE,
            "oledVoid" to LayoutPacks.LCARS,
        )

        for (palette in Palettes.ALL) {
            for ((modeName, layout) in modes) {
                for (highContrast in listOf(false, true)) {
                    val id = "${palette.key}×$modeName(hc=$highContrast)"
                    val expectedFloor = ColorContrast.textFloor(highContrast)
                    val scheme = buildLinkpointColorScheme(palette, layout, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, layout, scheme, highContrast = highContrast)
                    val look = LookResolver.resolve(
                        layout = layout,
                        colorScheme = scheme,
                        extra = extra,
                        paletteEffects = palette.effects,
                        paletteDesktopAdaptation = palette.desktopAdaptation,
                        highContrast = highContrast,
                    )
                    assertEquals("$id look.textFloor", expectedFloor, look.textFloor, 0.0001)

                    val customContainers = listOf(
                        "primary" to scheme.primary,
                        "secondary" to scheme.secondary,
                        "tertiary" to scheme.tertiary,
                        "primaryContainer" to scheme.primaryContainer,
                        "surfaceContainerHigh" to scheme.surfaceContainerHigh,
                    )
                    for ((containerName, containerColor) in customContainers) {
                        val panelStyle = resolveThemedSurfaceStyle(
                            look = look,
                            colorScheme = scheme,
                            role = ThemedSurfaceRole.PANEL,
                            containerColor = containerColor,
                            contentColor = null,
                        )
                        assertContrast(
                            "$id panel($containerName) content/container",
                            panelStyle.contentColor,
                            panelStyle.containerColor,
                            expectedFloor,
                        )

                        val glossLook = look.copy(surfaceTreatment = SurfaceTreatment.GLOSS)
                        val glossStyle = resolveThemedSurfaceStyle(
                            look = glossLook,
                            colorScheme = scheme,
                            role = ThemedSurfaceRole.TILE,
                            containerColor = containerColor,
                            contentColor = null,
                        )
                        assertContrast(
                            "$id glossTile($containerName) content/container",
                            glossStyle.contentColor,
                            glossStyle.containerColor,
                            expectedFloor,
                        )
                    }
                }
            }
        }
    }

    @Test
    fun inactiveHighContrastLcarsElbowPreservesDistinctBandsAndWindowContrast() {
        val layout = LayoutPacks.LCARS
        val palette = Palettes.byKey("lcars_tng")
        val stdScheme = buildLinkpointColorScheme(palette, layout, highContrast = false)
        val stdInactive = LookResolver.resolveFloaterChrome(
            layout = layout,
            colorScheme = stdScheme,
            isActive = false,
            isShaded = false,
            highContrast = false,
        )
        assertEquals(
            "Standard-contrast inactive LCARS title bar must remain surfaceContainerHigh",
            stdScheme.surfaceContainerHigh,
            stdInactive.titleBarBackground,
        )

        val hcScheme = buildLinkpointColorScheme(palette, layout, highContrast = true)
        for (band in DesktopAccentBand.entries) {
            val adaptation = layout.desktopAdaptation.copy(
                sweep = layout.desktopAdaptation.sweep.copy(accentBand = band),
            )
            val hcInactive = LookResolver.resolveFloaterChrome(
                layout = layout,
                colorScheme = hcScheme,
                isActive = false,
                isShaded = false,
                desktopAdaptation = adaptation,
                highContrast = true,
            )
            assertTrue("$band must show elbow badge", hcInactive.elbowBadge.visible)
            val expectedTitleBar = when (band) {
                DesktopAccentBand.PRIMARY -> hcScheme.secondary
                DesktopAccentBand.SECONDARY -> hcScheme.tertiary
            }
            assertEquals("$band inactive HC title bar must use accent band", expectedTitleBar, hcInactive.titleBarBackground)
            assertNotEquals(
                "$band inactive HC title bar and elbow badge must remain distinct",
                hcInactive.titleBarBackground,
                hcInactive.elbowBadge.background,
            )
            assertEquals(
                "$band inactive HC separator must preserve canonical dark channel",
                hcScheme.background.copy(alpha = 1f),
                hcInactive.elbowBadge.separatorColor,
            )
            val opaqueTitleBarBg = ColorContrast.compositeOver(hcInactive.titleBarBackground, hcInactive.windowSurface)
            assertContrast("$band elbowBadgeBackground/windowSurface", hcInactive.elbowBadge.background, hcInactive.windowSurface, HIGH_CONTRAST_CHROME_FLOOR)
            assertContrast("$band elbowBadgeSeparator/titleBarBg", hcInactive.elbowBadge.separatorColor, opaqueTitleBarBg, HIGH_CONTRAST_CHROME_FLOOR)
            assertContrast("$band elbowBadgeSeparator/elbowBadgeBackground", hcInactive.elbowBadge.separatorColor, hcInactive.elbowBadge.background, HIGH_CONTRAST_CHROME_FLOOR)
            assertContrast("$band elbowBadgeForeground/elbowBadgeBackground", hcInactive.elbowBadge.foreground, hcInactive.elbowBadge.background, HIGH_CONTRAST_TEXT_FLOOR)
            assertContrast("$band titleBarForeground/titleBarBg", hcInactive.titleBarForeground, opaqueTitleBarBg, HIGH_CONTRAST_TEXT_FLOOR)
        }

        // Custom palette where raw elbow badge color fails windowSurface contrast must blend toward a passing color.
        val lowContrastBadgeScheme = darkColorScheme(
            primary = Color(0xFFFFB84D),
            onPrimary = Color(0xFF000000),
            secondary = Color(0xFF99CCFF),
            onSecondary = Color(0xFF000000),
            tertiary = Color(0xFF1A1A24),
            onTertiary = Color(0xFFFFFFFF),
            background = Color(0xFF000000),
            surface = Color(0xFF0E0E14),
            onSurface = Color(0xFFFFFFFF),
            surfaceContainerHigh = Color(0xFF1A1A24),
        )
        val customInactive = LookResolver.resolveFloaterChrome(
            layout = layout,
            colorScheme = lowContrastBadgeScheme,
            isActive = false,
            isShaded = false,
            highContrast = true,
        )
        assertTrue("Custom LCARS floater must show elbow badge", customInactive.elbowBadge.visible)
        assertContrast("custom elbowBadgeBackground/windowSurface", customInactive.elbowBadge.background, customInactive.windowSurface, HIGH_CONTRAST_CHROME_FLOOR)
        assertContrast("custom elbowBadgeSeparator/titleBarBg", customInactive.elbowBadge.separatorColor, customInactive.titleBarBackground, HIGH_CONTRAST_CHROME_FLOOR)
        assertContrast("custom elbowBadgeSeparator/elbowBadgeBackground", customInactive.elbowBadge.separatorColor, customInactive.elbowBadge.background, HIGH_CONTRAST_CHROME_FLOOR)
        assertContrast("custom elbowBadgeForeground/elbowBadgeBackground", customInactive.elbowBadge.foreground, customInactive.elbowBadge.background, HIGH_CONTRAST_TEXT_FLOOR)
    }

    @Test
    fun pipBoyHighContrastTokensAndBracketStrokeWidthHonorEffectiveHighContrastOnStandardLook() {
        val pipBoyPalettes = listOf("pipboy_green", "pipboy_amber", "pipboy_blue", "pipboy_white", "pipboy_manual")
        for (paletteKey in pipBoyPalettes) {
            val palette = Palettes.byKey(paletteKey)
            val stdScheme = buildLinkpointColorScheme(palette, LayoutPacks.PIP_BOY, highContrast = false)
            val stdExtra = buildLinkpointExtraColors(palette, LayoutPacks.PIP_BOY, stdScheme, highContrast = false)
            val stdLook = LookResolver.resolve(
                layout = LayoutPacks.PIP_BOY,
                colorScheme = stdScheme,
                extra = stdExtra,
                paletteEffects = palette.effects,
                paletteDesktopAdaptation = palette.desktopAdaptation,
                highContrast = false,
            )
            assertFalse("$paletteKey stdLook must have highContrast=false", stdLook.highContrast)
            assertEquals(
                "$paletteKey standard bracket stroke width must remain 1.5.dp",
                1.5.dp,
                stdLook.cornerTickStrokeWidth(baseWidth = 1.5.dp, highContrast = false),
            )
            assertTrue(
                "$paletteKey effective high-contrast bracket stroke width on standard look must be >= 2.dp",
                stdLook.cornerTickStrokeWidth(baseWidth = 1.5.dp, highContrast = true) >= 2.dp,
            )

            for ((bgName, bg) in listOf(
                "background" to stdScheme.background,
                "surfaceContainerLow" to stdScheme.surfaceContainerLow,
                "viewportOverlaySurface" to stdLook.viewportOverlaySurface,
            )) {
                val accent = resolvePipBoyTacticalAccentColor(
                    accentColor = stdScheme.primary,
                    surfaceBackground = bg,
                    highContrast = true,
                )
                assertContrast("$paletteKey tacticalAccent/$bgName", accent, bg, HIGH_CONTRAST_CHROME_FLOOR)
            }

            val telemetry = pipBoyTelemetryColors(
                colorScheme = stdScheme,
                accentColor = stdScheme.primary,
                surfaceBackground = stdLook.viewportOverlaySurface,
                highContrast = true,
            )
            val telemetryBg = ColorContrast.compositeOver(stdLook.viewportOverlaySurface, stdScheme.surface.copy(alpha = 1f))
            assertContrast("$paletteKey telemetry.border", telemetry.border, telemetryBg, HIGH_CONTRAST_CHROME_FLOOR)
            assertContrast("$paletteKey telemetry.segmentFilled", telemetry.segmentFilled, telemetryBg, HIGH_CONTRAST_CHROME_FLOOR)
            assertContrast("$paletteKey telemetry.segmentEmpty", telemetry.segmentEmpty, telemetryBg, HIGH_CONTRAST_CHROME_FLOOR)

            val runtimeTokens = resolvePipBoyRuntimeContrastTokens(
                colorScheme = stdScheme,
                isLight = stdExtra.isLight,
                trackOutline = stdExtra.trackOutline,
                highContrast = true,
            )
            assertContrast("$paletteKey composerBorder/background", runtimeTokens.composerBorder, stdScheme.background, HIGH_CONTRAST_CHROME_FLOOR)
            assertContrast("$paletteKey sectionDivider/surface", runtimeTokens.sectionDivider, stdScheme.surface, HIGH_CONTRAST_CHROME_FLOOR)
            assertContrast("$paletteKey incomingRowBorder/background", runtimeTokens.incomingRowBorder, stdScheme.background, HIGH_CONTRAST_CHROME_FLOOR)
            assertContrast("$paletteKey outgoingLiveRowBorder/background", runtimeTokens.outgoingLiveRowBorder, stdScheme.background, HIGH_CONTRAST_CHROME_FLOOR)
            assertContrast("$paletteKey telemetryIdleBar/surfaceContainerLow", runtimeTokens.telemetryIdleBar, stdScheme.surfaceContainerLow, HIGH_CONTRAST_CHROME_FLOOR)
        }
    }
}

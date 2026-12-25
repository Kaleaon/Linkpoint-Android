package app.linkpoint.viewer.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.ui.components.ThemedControlStateTokens
import app.linkpoint.viewer.ui.components.resolveHairlineChipTabTokens
import app.linkpoint.viewer.ui.resolveRadialPieSliceColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
            }
        }
    }

    @Test
    fun colorSchemeDynamicOverloadMeetsHighContrastFloorsAcrossAllLayouts() {
        val dynamicSamples = listOf(
            "dynamicDark" to (darkColorScheme() to false),
            "dynamicLight" to (lightColorScheme() to true),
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
                val hcExtra = buildLinkpointExtraColors(palette, layout, hcScheme)
                val hcLook = LookResolver.resolve(
                    layout = layout,
                    colorScheme = hcScheme,
                    extra = hcExtra,
                    paletteEffects = palette.effects,
                    paletteDesktopAdaptation = palette.desktopAdaptation,
                    highContrast = true,
                )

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
                val hcExtra = buildLinkpointExtraColors(palette, layout, hcScheme)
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
                val hcExtra = buildLinkpointExtraColors(palette, layout, hcScheme)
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
}

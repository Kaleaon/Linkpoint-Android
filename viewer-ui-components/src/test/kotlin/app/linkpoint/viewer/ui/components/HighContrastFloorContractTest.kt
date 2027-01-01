package app.linkpoint.viewer.ui.components

import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.resolveSoftKeyBarColors
import app.linkpoint.viewer.ui.resolveStargateChevronStripColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Pure-JVM contract tests across all 21 [LayoutPacks.ALL] verifying that shared UI contrast
 * resolvers honor [app.linkpoint.viewer.theme.ResolvedLook.textFloor] (7.0:1 in High Contrast,
 * 4.5:1 standard) and [app.linkpoint.viewer.theme.ResolvedLook.chromeFloor] (4.5:1 in High
 * Contrast, 3.0:1 standard), and that [resolveSoftKeyBarColors] derives its disabled label alpha
 * from [ThemedControlStateTokens].
 */
class HighContrastFloorContractTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun all21LayoutPacksMeetHighContrastTextAndChromeFloorsAcrossSharedResolvers() {
        assertEquals("Expected all 21 LayoutPacks", 21, LayoutPacks.ALL.size)
        val epsilon = 0.01
        val palettes = listOf(
            Palettes.ALL.first { !it.light },
            Palettes.ALL.first { it.light },
        )

        for (palette in palettes) {
            for (pack in LayoutPacks.ALL) {
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack, cs)
                val hcLook = LookResolver.resolve(pack, cs, extra, highContrast = true)
                val stdLook = LookResolver.resolve(pack, cs, extra, highContrast = false)

                // 1. Teleport milestone colors
                for (reached in listOf(false, true)) {
                    for (isFailed in listOf(false, true)) {
                        val hcMilestone = AccessibleControlsDefaults.resolveTeleportMilestoneColors(
                            reached = reached,
                            isFailed = isFailed,
                            surface = cs.surface,
                            surfaceVariant = cs.surfaceVariant,
                            onSurface = cs.onSurface,
                            onSurfaceVariant = cs.onSurfaceVariant,
                            primary = cs.primary,
                            error = cs.error,
                            outlineVariant = cs.outlineVariant,
                            highContrast = hcLook.highContrast,
                        )
                        assertTrue(
                            "${pack.key}/${palette.key}: HC milestone text must meet >= 7.0:1",
                            ColorContrast.contrastRatio(hcMilestone.textTint, hcMilestone.effectiveBackground) >= 7.0 - epsilon,
                        )
                        assertTrue(
                            "${pack.key}/${palette.key}: HC milestone icon must meet >= 4.5:1",
                            ColorContrast.contrastRatio(hcMilestone.iconTint, hcMilestone.effectiveBackground) >= 4.5 - epsilon,
                        )
                        assertTrue(
                            "${pack.key}/${palette.key}: HC milestone border must meet >= 4.5:1",
                            ColorContrast.contrastRatio(hcMilestone.borderColor, hcMilestone.effectiveBackground) >= 4.5 - epsilon,
                        )

                        val stdMilestone = AccessibleControlsDefaults.resolveTeleportMilestoneColors(
                            reached = reached,
                            isFailed = isFailed,
                            surface = cs.surface,
                            surfaceVariant = cs.surfaceVariant,
                            onSurface = cs.onSurface,
                            onSurfaceVariant = cs.onSurfaceVariant,
                            primary = cs.primary,
                            error = cs.error,
                            outlineVariant = cs.outlineVariant,
                            highContrast = stdLook.highContrast,
                        )
                        assertTrue(
                            "${pack.key}/${palette.key}: standard milestone text must meet >= 4.5:1",
                            ColorContrast.contrastRatio(stdMilestone.textTint, stdMilestone.effectiveBackground) >= 4.5 - epsilon,
                        )
                        assertTrue(
                            "${pack.key}/${palette.key}: standard milestone border must meet >= 3.0:1",
                            ColorContrast.contrastRatio(stdMilestone.borderColor, stdMilestone.effectiveBackground) >= 3.0 - epsilon,
                        )
                    }
                }

                // 2. Master audio mute colors
                for (muted in listOf(false, true)) {
                    val hcMute = AccessibleControlsDefaults.resolveMasterAudioMuteColors(
                        muted = muted,
                        surface = cs.surface,
                        surfaceContainer = cs.surfaceContainer,
                        primary = cs.primary,
                        primaryContainer = cs.primaryContainer,
                        onPrimaryContainer = cs.onPrimaryContainer,
                        onSurfaceVariant = cs.onSurfaceVariant,
                        error = cs.error,
                        outlineVariant = cs.outlineVariant,
                        highContrast = hcLook.highContrast,
                    )
                    assertTrue(
                        "${pack.key}/${palette.key}: HC mute icon (muted=$muted) must meet >= 7.0:1",
                        ColorContrast.contrastRatio(hcMute.iconTint, hcMute.effectiveBackground) >= 7.0 - epsilon,
                    )
                    assertTrue(
                        "${pack.key}/${palette.key}: HC mute border (muted=$muted) must meet >= 4.5:1",
                        ColorContrast.contrastRatio(hcMute.borderColor, hcMute.effectiveBackground) >= 4.5 - epsilon,
                    )
                }

                // 3. Winamp LED switch label color and indicator chrome floors
                val hcLedLabel = resolveWinampLedSwitchLabelColor(
                    colorScheme = cs,
                    checked = true,
                    textFloor = hcLook.textFloor,
                )
                assertTrue(
                    "${pack.key}/${palette.key}: HC Winamp LED label must meet >= 7.0:1",
                    ColorContrast.contrastRatio(hcLedLabel, cs.surfaceContainerHighest) >= 7.0 - epsilon,
                )
                val hcFaderGrip = resolveWinampFaderGripColor(
                    colorScheme = cs,
                    chromeFloor = hcLook.chromeFloor,
                )
                assertTrue(
                    "${pack.key}/${palette.key}: HC Winamp fader grip must meet >= 4.5:1",
                    ColorContrast.contrastRatio(hcFaderGrip, cs.surfaceContainerHighest) >= 4.5 - epsilon,
                )
                val stdFaderGrip = resolveWinampFaderGripColor(
                    colorScheme = cs,
                    chromeFloor = stdLook.chromeFloor,
                )
                assertTrue(
                    "${pack.key}/${palette.key}: standard Winamp fader grip must meet >= 3.0:1",
                    ColorContrast.contrastRatio(stdFaderGrip, cs.surfaceContainerHighest) >= 3.0 - epsilon,
                )
                val hcSharpActiveFill = resolveSharpSliderActiveFillColor(
                    colorScheme = cs,
                    trackFill = extra.trackFill,
                    chromeFloor = hcLook.chromeFloor,
                )
                assertTrue(
                    "${pack.key}/${palette.key}: HC SHARP slider active fill must meet >= 4.5:1",
                    ColorContrast.contrastRatio(hcSharpActiveFill, extra.trackFill) >= 4.5 - epsilon,
                )
                val stdSharpActiveFill = resolveSharpSliderActiveFillColor(
                    colorScheme = cs,
                    trackFill = extra.trackFill,
                    chromeFloor = stdLook.chromeFloor,
                )
                assertTrue(
                    "${pack.key}/${palette.key}: standard SHARP slider active fill must meet >= 3.0:1",
                    ColorContrast.contrastRatio(stdSharpActiveFill, extra.trackFill) >= 3.0 - epsilon,
                )
                val hcCheckedLedPip = resolveWinampLedSwitchCheckedIndicatorColor(
                    colorScheme = cs,
                    chromeFloor = hcLook.chromeFloor,
                )
                assertTrue(
                    "${pack.key}/${palette.key}: HC Winamp checked LED pip must meet >= 4.5:1",
                    ColorContrast.contrastRatio(hcCheckedLedPip, cs.surfaceContainerHighest) >= 4.5 - epsilon,
                )
                val stdCheckedLedPip = resolveWinampLedSwitchCheckedIndicatorColor(
                    colorScheme = cs,
                    chromeFloor = stdLook.chromeFloor,
                )
                assertTrue(
                    "${pack.key}/${palette.key}: standard Winamp checked LED pip must meet >= 3.0:1",
                    ColorContrast.contrastRatio(stdCheckedLedPip, cs.surfaceContainerHighest) >= 3.0 - epsilon,
                )

                // 4. Stargate chevron strip highlights
                val hcChevrons = resolveStargateChevronStripColors(
                    colorScheme = cs,
                    surfaceBackground = cs.surfaceContainerLow,
                    highContrast = hcLook.highContrast,
                )
                assertTrue(
                    "${pack.key}/${palette.key}: HC Stargate active chevron highlight must meet >= 4.5:1",
                    ColorContrast.contrastRatio(hcChevrons.activeHighlight, hcChevrons.active) >= 4.5 - epsilon,
                )
                assertTrue(
                    "${pack.key}/${palette.key}: HC Stargate engaged chevron highlight must meet >= 4.5:1",
                    ColorContrast.contrastRatio(hcChevrons.engagedHighlight, hcChevrons.engaged) >= 4.5 - epsilon,
                )

                // 5. Frosted segmented bar borders (for packs with a non-transparent inactive container)
                if (hcLook.segInactiveContainer.alpha > 0f) {
                    val hcBorders = resolveFrostedSegmentedBarBorders(
                        look = hcLook,
                        primary = cs.primary,
                        outlineVariant = cs.outlineVariant,
                    )
                    val overlayColor = if (hcLook.paletteOverlayEnabled) hcLook.paletteOverlayColor else Color.Unspecified
                    val overlayOpacity = if (hcLook.paletteOverlayEnabled) hcLook.paletteOverlayOpacity else 0f
                    val overlayBlendMode = if (hcLook.paletteOverlayEnabled) hcLook.paletteOverlayBlendMode else null
                    val inactiveEnvelope = ColorContrast.frostedControlCompositeEnvelope(
                        baseSurface = hcLook.segInactiveContainer,
                        alpha = ColorContrast.LIQUID_GLASS_SEGMENTED_INACTIVE_ALPHA,
                        highlight = hcLook.specularHighlight,
                        isLight = hcLook.isLight,
                        refractionStrength = ColorContrast.LIQUID_GLASS_SEGMENTED_REFRACTION,
                        overlayColor = overlayColor,
                        overlayOpacity = overlayOpacity,
                        overlayBlendMode = overlayBlendMode,
                    )
                    for (bg in inactiveEnvelope) {
                        assertTrue(
                            "${pack.key}/${palette.key}: HC frosted segmented outerBorder must meet >= 4.5:1",
                            ColorContrast.contrastRatio(hcBorders.outerBorder, bg) >= 4.5 - epsilon,
                        )
                    }
                }

                // 6. SoftKeyBar active foreground contrast
                val hcStateTokens = ThemedControlStateTokens.resolve(
                    look = hcLook,
                    colorScheme = cs,
                    highContrast = true,
                )
                val hcSoftKeyColors = resolveSoftKeyBarColors(
                    colorScheme = cs,
                    stateTokens = hcStateTokens,
                    highContrast = hcLook.highContrast,
                )
                assertTrue(
                    "${pack.key}/${palette.key}: HC SoftKeyBar foreground must meet >= 7.0:1",
                    ColorContrast.contrastRatio(hcSoftKeyColors.foregroundColor, hcSoftKeyColors.containerColor) >= 7.0 - epsilon,
                )
            }
        }
    }

    @Test
    fun softKeyBarDisabledLabelDerivesFromThemedControlStateTokensNotFixedHalfAlpha() {
        val palette = Palettes.ALL.first { !it.light }
        val pack = LayoutPacks.ALL.first()
        val cs = buildLinkpointColorScheme(palette, pack)
        val extra = buildLinkpointExtraColors(palette, pack, cs)

        val stdLook = LookResolver.resolve(pack, cs, extra, highContrast = false)
        val hcLook = LookResolver.resolve(pack, cs, extra, highContrast = true)

        val stdTokens = ThemedControlStateTokens.resolve(
            look = stdLook,
            colorScheme = cs,
            highContrast = false,
        )
        val hcTokens = ThemedControlStateTokens.resolve(
            look = hcLook,
            colorScheme = cs,
            highContrast = true,
        )

        val stdColors = resolveSoftKeyBarColors(
            colorScheme = cs,
            stateTokens = stdTokens,
            highContrast = stdLook.highContrast,
        )
        val hcColors = resolveSoftKeyBarColors(
            colorScheme = cs,
            stateTokens = hcTokens,
            highContrast = hcLook.highContrast,
        )

        assertEquals(
            "Standard SoftKeyBar disabled color must match ThemedControlStateTokens.listRowDisabledTitleColor",
            stdTokens.listRowDisabledTitleColor,
            stdColors.disabledColor,
        )
        assertEquals(
            "High Contrast SoftKeyBar disabled color must match ThemedControlStateTokens.listRowDisabledTitleColor",
            hcTokens.listRowDisabledTitleColor,
            hcColors.disabledColor,
        )
        assertNotEquals(
            "Disabled color must not be hardcoded foreground.copy(alpha = 0.5f) in standard mode",
            stdColors.foregroundColor.copy(alpha = 0.5f),
            stdColors.disabledColor,
        )
        assertNotEquals(
            "Disabled color must not be hardcoded foreground.copy(alpha = 0.5f) in high-contrast mode",
            hcColors.foregroundColor.copy(alpha = 0.5f),
            hcColors.disabledColor,
        )
        assertTrue(
            "High Contrast disabled color must meet >= 4.5:1 against container",
            ColorContrast.contrastRatio(hcColors.disabledColor, hcColors.containerColor) >= 4.5 - 0.01,
        )
    }

    @Test
    fun winampIndicatorResolversCalibrateUnnormalizedCustomColorSchemesIncludingRawMetroMagenta() {
        val epsilon = 0.01
        val rawMetroMagentaPrimary = Color(0xFFFF2E93)
        val rawMetroMagentaSurfaceHighest = Color(0xFF333333)
        val rawMetroMagentaRatio = ColorContrast.contrastRatio(
            rawMetroMagentaPrimary,
            rawMetroMagentaSurfaceHighest,
        )
        assertTrue(
            "Raw metro_magenta primary on surfaceContainerHighest should start below 4.5:1 (was $rawMetroMagentaRatio)",
            rawMetroMagentaRatio < ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
        )

        val unnormalizedMetroMagenta = darkColorScheme(
            primary = rawMetroMagentaPrimary,
            surfaceContainerHighest = rawMetroMagentaSurfaceHighest,
        )
        val hcFaderGrip = resolveWinampFaderGripColor(
            colorScheme = unnormalizedMetroMagenta,
            chromeFloor = ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
        )
        val hcSharpFill = resolveSharpSliderActiveFillColor(
            colorScheme = unnormalizedMetroMagenta,
            trackFill = rawMetroMagentaSurfaceHighest,
            chromeFloor = ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
        )
        val hcLedPip = resolveWinampLedSwitchCheckedIndicatorColor(
            colorScheme = unnormalizedMetroMagenta,
            chromeFloor = ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
        )

        assertNotEquals("Raw metro_magenta fader grip must be lifted for HC chrome floor", rawMetroMagentaPrimary, hcFaderGrip)
        assertNotEquals("Raw metro_magenta SHARP fill must be lifted for HC chrome floor", rawMetroMagentaPrimary, hcSharpFill)
        assertNotEquals("Raw metro_magenta checked LED pip must be lifted for HC chrome floor", rawMetroMagentaPrimary, hcLedPip)
        assertTrue(
            "Calibrated metro_magenta fader grip must meet >= 4.5:1",
            ColorContrast.contrastRatio(hcFaderGrip, rawMetroMagentaSurfaceHighest) >= 4.5 - epsilon,
        )
        assertTrue(
            "Calibrated metro_magenta SHARP fill must meet >= 4.5:1",
            ColorContrast.contrastRatio(hcSharpFill, rawMetroMagentaSurfaceHighest) >= 4.5 - epsilon,
        )
        assertTrue(
            "Calibrated metro_magenta checked LED pip must meet >= 4.5:1",
            ColorContrast.contrastRatio(hcLedPip, rawMetroMagentaSurfaceHighest) >= 4.5 - epsilon,
        )

        // Unnormalized low-contrast custom scheme below standard 3.0:1 chrome floor
        val lowContrastPrimary = Color(0xFF5A5A5A)
        val lowContrastBg = Color(0xFF333333)
        assertTrue(
            "Fixture primary must start below 3.0:1 standard chrome floor",
            ColorContrast.contrastRatio(lowContrastPrimary, lowContrastBg) < ColorContrast.WCAG_AA_CHROME,
        )
        val lowContrastScheme = darkColorScheme(
            primary = lowContrastPrimary,
            surfaceContainerHighest = lowContrastBg,
        )
        assertTrue(
            "Standard fader grip must meet >= 3.0:1 on unnormalized custom scheme",
            ColorContrast.contrastRatio(
                resolveWinampFaderGripColor(lowContrastScheme, ColorContrast.WCAG_AA_CHROME),
                lowContrastBg,
            ) >= 3.0 - epsilon,
        )
        assertTrue(
            "Standard SHARP fill must meet >= 3.0:1 on unnormalized custom scheme",
            ColorContrast.contrastRatio(
                resolveSharpSliderActiveFillColor(lowContrastScheme, lowContrastBg, ColorContrast.WCAG_AA_CHROME),
                lowContrastBg,
            ) >= 3.0 - epsilon,
        )
        assertTrue(
            "Standard checked LED pip must meet >= 3.0:1 on unnormalized custom scheme",
            ColorContrast.contrastRatio(
                resolveWinampLedSwitchCheckedIndicatorColor(lowContrastScheme, ColorContrast.WCAG_AA_CHROME),
                lowContrastBg,
            ) >= 3.0 - epsilon,
        )
    }
}

package app.linkpoint.viewer.ui.components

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
                            textFloor = hcLook.textFloor,
                            chromeFloor = hcLook.chromeFloor,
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
                            textFloor = stdLook.textFloor,
                            chromeFloor = stdLook.chromeFloor,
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
                        textFloor = hcLook.textFloor,
                        chromeFloor = hcLook.chromeFloor,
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

                // 3. Winamp LED switch label color
                val hcLedLabel = resolveWinampLedSwitchLabelColor(
                    colorScheme = cs,
                    checked = true,
                    textFloor = hcLook.textFloor,
                )
                assertTrue(
                    "${pack.key}/${palette.key}: HC Winamp LED label must meet >= 7.0:1",
                    ColorContrast.contrastRatio(hcLedLabel, cs.surfaceContainerHighest) >= 7.0 - epsilon,
                )

                // 4. Stargate chevron strip highlights
                val hcChevrons = resolveStargateChevronStripColors(
                    colorScheme = cs,
                    surfaceBackground = cs.surfaceContainerLow,
                    chromeFloor = hcLook.chromeFloor,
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
                )
                val hcSoftKeyColors = resolveSoftKeyBarColors(
                    containerColor = cs.surfaceContainerHigh,
                    onSurface = cs.onSurface,
                    onBackground = cs.onBackground,
                    textFloor = hcLook.textFloor,
                    stateTokens = hcStateTokens,
                )
                assertTrue(
                    "${pack.key}/${palette.key}: HC SoftKeyBar foreground must meet >= 7.0:1",
                    ColorContrast.contrastRatio(hcSoftKeyColors.foreground, cs.surfaceContainerHigh) >= 7.0 - epsilon,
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
        )
        val hcTokens = ThemedControlStateTokens.resolve(
            look = hcLook,
            colorScheme = cs,
        )

        val stdColors = resolveSoftKeyBarColors(
            containerColor = cs.surfaceContainerHigh,
            onSurface = cs.onSurface,
            onBackground = cs.onBackground,
            textFloor = stdLook.textFloor,
            stateTokens = stdTokens,
        )
        val hcColors = resolveSoftKeyBarColors(
            containerColor = cs.surfaceContainerHigh,
            onSurface = cs.onSurface,
            onBackground = cs.onBackground,
            textFloor = hcLook.textFloor,
            stateTokens = hcTokens,
        )

        assertEquals(
            "Standard SoftKeyBar disabled alpha must match ThemedControlStateTokens.disabledAlpha",
            stdTokens.disabledAlpha,
            stdColors.disabled.alpha,
            0.001f,
        )
        assertEquals(
            "High Contrast SoftKeyBar disabled alpha must match ThemedControlStateTokens.disabledAlpha",
            hcTokens.disabledAlpha,
            hcColors.disabled.alpha,
            0.001f,
        )
        assertNotEquals("Disabled alpha must not be hardcoded 0.5f in standard mode", 0.5f, stdColors.disabled.alpha, 0.001f)
        assertNotEquals("Disabled alpha must not be hardcoded 0.5f in high-contrast mode", 0.5f, hcColors.disabled.alpha, 0.001f)
        assertTrue(
            "High Contrast disabled alpha (${hcColors.disabled.alpha}) must be strictly higher than standard (${stdColors.disabled.alpha})",
            hcColors.disabled.alpha > stdColors.disabled.alpha,
        )
    }
}

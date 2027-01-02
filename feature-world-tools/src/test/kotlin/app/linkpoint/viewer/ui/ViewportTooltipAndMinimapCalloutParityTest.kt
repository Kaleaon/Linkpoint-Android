package app.linkpoint.viewer.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import app.linkpoint.core.TimedUnitTest
import app.linkpoint.viewer.theme.CanonicalLayoutPacks
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SurfaceCornerFrame
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.resolveFrutigerAeroGlossBase
import app.linkpoint.viewer.ui.components.resolveFrutigerAeroGlossColors
import app.linkpoint.viewer.ui.components.resolveFrutigerAeroOuterRimColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Behavioral 21-pack contract tests for [resolveViewportHoverTooltipFrameStyle],
 * [resolveViewportHoverTooltipSpacing], and [resolveMinimapResidentCalloutChrome]
 * covering Standard and High Contrast modes, reduced-effects (`glassEnabled = false`),
 * 3D bevel flags, [SurfaceCornerFrame] propagation, and [DensityProfile] monotonicity.
 */
class ViewportTooltipAndMinimapCalloutParityTest : TimedUnitTest() {

    private val representativePalettes = listOf(
        Palettes.ALL.first(),
        Palettes.byKey("vaporwave"),
        Palettes.byKey("daylight"),
        Palettes.byKey("midnight"),
    ).distinctBy { it.key }

    @Test
    fun all21CanonicalPacksEnforceHighContrastFloorsAndOpaqueFillsForHoverTooltip() {
        assertEquals(21, CanonicalLayoutPacks.ALL.size)
        val failures = mutableListOf<String>()

        for (pack in CanonicalLayoutPacks.ALL) {
            for (palette in representativePalettes) {
                val cs = buildLinkpointColorScheme(palette, pack, highContrast = true)
                val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = true)
                val look = LookResolver.resolve(pack, cs, extra, highContrast = true)

                for (glassEnabled in listOf(true, false)) {
                    val tag = "${pack.key}/${palette.key}(glass=$glassEnabled)"
                    val style = resolveViewportHoverTooltipFrameStyle(
                        layout = pack,
                        look = look,
                        colorScheme = cs,
                        extraColors = extra,
                        glassEnabled = glassEnabled,
                    )

                    if (style.useAeroGloss) {
                        failures += "$tag: useAeroGloss must be false in High Contrast"
                    }
                    if (style.useFrostedGlass) {
                        failures += "$tag: useFrostedGlass must be false in High Contrast"
                    }
                    if (style.useAquaPorcelain) {
                        failures += "$tag: useAquaPorcelain must be false in High Contrast"
                    }
                    if (style.fillColor.alpha != 1f) {
                        failures += "$tag: fillColor alpha ${style.fillColor.alpha} != 1f"
                    }
                    if (style.borderWidthDp != look.controlBorderWidth) {
                        failures += "$tag: borderWidthDp ${style.borderWidthDp} != ${look.controlBorderWidth}"
                    }
                    val textRatio = ColorContrast.contrastRatio(style.textColor, style.fillColor)
                    if (textRatio < look.textFloor - 0.01) {
                        failures += "$tag: text contrast ${"%.2f".format(textRatio)}:1 < ${look.textFloor}:1"
                    }
                    val borderRatio = ColorContrast.contrastRatio(style.borderColor, style.fillColor)
                    if (borderRatio < look.chromeFloor - 0.01) {
                        failures += "$tag: border contrast ${"%.2f".format(borderRatio)}:1 < ${look.chromeFloor}:1"
                    }
                }
            }
        }

        assertTrue(
            "21-pack High Contrast hover tooltip failures:\n" + failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun glossFrostedAndAquaBranchesEnforceHighContrastEvenWhenSurfaceTreatmentIsNotDowngraded() {
        val treatmentPacks = listOf(
            LayoutPacks.FRUTIGER_AERO to SurfaceTreatment.GLOSS,
            LayoutPacks.LIQUID_GLASS to SurfaceTreatment.FROSTED,
            LayoutPacks.ORBITAL to SurfaceTreatment.FROSTED,
            LayoutPacks.POLISHED to SurfaceTreatment.FROSTED,
            LayoutPacks.PSP_XMB to SurfaceTreatment.FROSTED,
            LayoutPacks.MAC_AQUA to SurfaceTreatment.AQUA_PORCELAIN,
        )

        for ((pack, forcedTreatment) in treatmentPacks) {
            for (palette in representativePalettes) {
                val cs = buildLinkpointColorScheme(palette, pack, highContrast = true)
                val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = true)
                val hcLook = LookResolver.resolve(pack, cs, extra, highContrast = true)
                    .copy(surfaceTreatment = forcedTreatment)

                for (glassEnabled in listOf(true, false)) {
                    val tag = "${pack.key}($forcedTreatment)/${palette.key}(glass=$glassEnabled)"
                    val style = resolveViewportHoverTooltipFrameStyle(
                        layout = pack,
                        look = hcLook,
                        colorScheme = cs,
                        extraColors = extra,
                        glassEnabled = glassEnabled,
                    )
                    assertFalse("$tag: useAeroGloss must be false", style.useAeroGloss)
                    assertFalse("$tag: useFrostedGlass must be false", style.useFrostedGlass)
                    assertFalse("$tag: useAquaPorcelain must be false", style.useAquaPorcelain)
                    assertEquals("$tag: fillColor must be opaque", 1f, style.fillColor.alpha, 1e-5f)
                    assertEquals("$tag: borderWidthDp must match controlBorderWidth", hcLook.controlBorderWidth, style.borderWidthDp)
                    val textRatio = ColorContrast.contrastRatio(style.textColor, style.fillColor)
                    assertTrue(
                        "$tag: text contrast $textRatio < ${hcLook.textFloor}",
                        textRatio >= hcLook.textFloor - 0.01,
                    )
                    val borderRatio = ColorContrast.contrastRatio(style.borderColor, style.fillColor)
                    assertTrue(
                        "$tag: border contrast $borderRatio < ${hcLook.chromeFloor}",
                        borderRatio >= hcLook.chromeFloor - 0.01,
                    )
                }
            }
        }
    }

    @Test
    fun bevelPacksResolveDedicated3DBevelFlagsAndNonBevelPacksDoNot() {
        val palette = Palettes.byKey("vaporwave")
        val sharpBevelKeys = setOf(LayoutPacks.WIN95.key, LayoutPacks.WINAMP.key)
        val roundedBevelKeys = setOf(LayoutPacks.SKEUOMORPH.key)

        for (pack in CanonicalLayoutPacks.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack, cs)
            val look = LookResolver.resolve(pack, cs, extra)
            val style = resolveViewportHoverTooltipFrameStyle(pack, look, cs, extra, glassEnabled = true)

            when (pack.key) {
                in sharpBevelKeys -> {
                    assertTrue("${pack.key} must enable sharp 3D bevel", style.useSharpBevel3D)
                    assertFalse("${pack.key} must not enable rounded bevel", style.useRoundedTactileBevel)
                    assertEquals("${pack.key} must use SHARP corners", HudOverlayCornerStyle.SHARP, style.cornerStyle)
                    assertEquals("${pack.key} must be opaque", 1f, style.fillColor.alpha, 1e-5f)
                    assertNotEquals(Color.Unspecified, style.bevelHighlight)
                    assertNotEquals(Color.Unspecified, style.bevelSurfaceBright)
                    assertNotEquals(Color.Unspecified, style.bevelShadow)
                }

                in roundedBevelKeys -> {
                    assertFalse("${pack.key} must not enable sharp bevel", style.useSharpBevel3D)
                    assertTrue("${pack.key} must enable rounded tactile bevel", style.useRoundedTactileBevel)
                    assertEquals("${pack.key} must use ROUNDED corners", HudOverlayCornerStyle.ROUNDED, style.cornerStyle)
                    assertEquals("${pack.key} must be opaque", 1f, style.fillColor.alpha, 1e-5f)
                    assertNotEquals(Color.Unspecified, style.bevelHighlight)
                    assertNotEquals(Color.Unspecified, style.bevelShadow)
                }

                else -> {
                    assertFalse("${pack.key} must not enable sharp bevel", style.useSharpBevel3D)
                    assertFalse("${pack.key} must not enable rounded bevel", style.useRoundedTactileBevel)
                }
            }
        }
    }

    @Test
    fun surfaceCornerFramePropagatesForAll4OrnamentalAndTacticalPacks() {
        val expectedFrames = mapOf(
            LayoutPacks.PIP_BOY.key to SurfaceCornerFrame.PIP_BOY_BRACKETS,
            LayoutPacks.RULE_RAIL.key to SurfaceCornerFrame.ART_DECO_STEPPED_FRAME,
            LayoutPacks.CYBERPUNK.key to SurfaceCornerFrame.CYBERPUNK_CORNER_TICKS,
            LayoutPacks.STARGATE.key to SurfaceCornerFrame.STARGATE_TACTICAL_FRAME,
        )
        val palette = Palettes.byKey("vaporwave")

        for (pack in CanonicalLayoutPacks.ALL) {
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                val look = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)
                val style = resolveViewportHoverTooltipFrameStyle(pack, look, cs, extra)

                val expected = expectedFrames[pack.key] ?: SurfaceCornerFrame.NONE
                assertEquals(
                    "${pack.key}(hc=$highContrast): unexpected surfaceCornerFrame",
                    expected,
                    style.surfaceCornerFrame,
                )
                if (expected != SurfaceCornerFrame.NONE) {
                    assertNotEquals(
                        "${pack.key}(hc=$highContrast): cornerFrameAccentColor must be resolved",
                        Color.Unspecified,
                        style.cornerFrameAccentColor,
                    )
                    val accentRatio = ColorContrast.contrastRatio(
                        style.cornerFrameAccentColor,
                        style.fillColor.copy(alpha = 1f),
                    )
                    assertTrue(
                        "${pack.key}(hc=$highContrast): corner frame accent contrast $accentRatio < ${look.chromeFloor}",
                        accentRatio >= look.chromeFloor - 0.01,
                    )
                } else {
                    assertEquals(Color.Unspecified, style.cornerFrameAccentColor)
                }
            }
        }

        // Verify outer-border ownership flags to prevent double-border collisions.
        assertTrue(SurfaceCornerFrame.STARGATE_TACTICAL_FRAME.ownsOuterBorder)
        assertTrue(SurfaceCornerFrame.ART_DECO_STEPPED_FRAME.ownsOuterBorder)
        assertFalse(SurfaceCornerFrame.PIP_BOY_BRACKETS.ownsOuterBorder)
        assertFalse(SurfaceCornerFrame.CYBERPUNK_CORNER_TICKS.ownsOuterBorder)
    }

    @Test
    fun hoverTooltipSpacingScalesMonotonicallyAcrossDensityProfiles() {
        val compact = resolveViewportHoverTooltipSpacing(LookResolver.densityTokensFor(DensityProfile.COMPACT))
        val standard = resolveViewportHoverTooltipSpacing(LookResolver.densityTokensFor(DensityProfile.STANDARD))
        val comfortable = resolveViewportHoverTooltipSpacing(LookResolver.densityTokensFor(DensityProfile.COMFORTABLE))

        assertTrue(
            "horizontalPaddingDp must increase strictly: $compact < $standard < $comfortable",
            compact.horizontalPaddingDp < standard.horizontalPaddingDp &&
                standard.horizontalPaddingDp < comfortable.horizontalPaddingDp,
        )
        assertTrue(
            "verticalPaddingDp must increase strictly: $compact < $standard < $comfortable",
            compact.verticalPaddingDp < standard.verticalPaddingDp &&
                standard.verticalPaddingDp < comfortable.verticalPaddingDp,
        )
        assertTrue(
            "edgeInsetDp must increase strictly: $compact < $standard < $comfortable",
            compact.edgeInsetDp < standard.edgeInsetDp &&
                standard.edgeInsetDp < comfortable.edgeInsetDp,
        )
    }

    @Test
    fun minimapResidentCalloutChromeExecutesDedicatedGlossAndBevelBranches() {
        val palette = Palettes.byKey("vaporwave")

        // 1. GLOSS branch (frutiger_aero)
        run {
            val pack = LayoutPacks.FRUTIGER_AERO
            val cs = buildLinkpointColorScheme(palette, pack, highContrast = false)
            val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = false)
            val look = LookResolver.resolve(pack, cs, extra, highContrast = false)
            assertEquals(SurfaceTreatment.GLOSS, look.surfaceTreatment)

            val aeroColors = resolveFrutigerAeroGlossColors(cs, extra)
            val glassChrome = resolveMinimapResidentCalloutChrome(pack, look, cs, extra, glassEnabled = true)
            val expectedGlassBase = resolveFrutigerAeroGlossBase(
                base = cs.surfaceContainer.copy(alpha = look.hudOverlaySurfaceAlpha.coerceAtLeast(0.95f)),
                glassEnabled = true,
            )
            assertEquals(expectedGlassBase, glassChrome.containerColor)
            val glassBorder = chromeBorderOrFail("GLOSS minimap callout must have Aero rim border", glassChrome.border)
            val expectedRim = resolveFrutigerAeroOuterRimColor(glassChrome.containerColor, aeroColors.accent, look.chromeFloor)
            assertEquals(expectedRim, (glassBorder.brush as? SolidColor)?.value)

            val opaqueChrome = resolveMinimapResidentCalloutChrome(pack, look, cs, extra, glassEnabled = false)
            assertEquals("GLOSS reduced-effects callout must be opaque", 1f, opaqueChrome.containerColor.alpha, 1e-5f)
            assertNotNull("GLOSS reduced-effects callout must keep rim border", opaqueChrome.border)
        }

        // 2. BEVEL branch (win95, winamp, skeuomorph)
        for (pack in listOf(LayoutPacks.WIN95, LayoutPacks.WINAMP, LayoutPacks.SKEUOMORPH)) {
            assertEquals(CardStyle.BEVEL, pack.look.card)
            val cs = buildLinkpointColorScheme(palette, pack, highContrast = false)
            val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = false)
            val look = LookResolver.resolve(pack, cs, extra, highContrast = false)

            val chrome = resolveMinimapResidentCalloutChrome(pack, look, cs, extra, glassEnabled = true)
            assertEquals("${pack.key} minimap callout must use opaque cardSurface", look.cardSurface.copy(alpha = 1f), chrome.containerColor)
            assertEquals("${pack.key} minimap callout must be opaque", 1f, chrome.containerColor.alpha, 1e-5f)
            val bevelBorder = chromeBorderOrFail("${pack.key} minimap callout must have border", chrome.border)
            assertEquals("${pack.key} minimap callout border width must match controlBorderWidth", look.controlBorderWidth, bevelBorder.width)
            assertEquals("${pack.key} minimap callout border color must match controlBorder", look.controlBorder, (bevelBorder.brush as? SolidColor)?.value)
        }
    }

    private fun chromeBorderOrFail(
        message: String,
        border: androidx.compose.foundation.BorderStroke?,
    ): androidx.compose.foundation.BorderStroke {
        assertNotNull(message, border)
        return checkNotNull(border)
    }

    @Test
    fun minimapResidentCalloutChromeEnforcesHighContrastAcrossAll21Packs() {
        assertEquals(21, CanonicalLayoutPacks.ALL.size)
        val failures = mutableListOf<String>()

        for (pack in CanonicalLayoutPacks.ALL) {
            for (palette in representativePalettes) {
                val cs = buildLinkpointColorScheme(palette, pack, highContrast = true)
                val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = true)
                val look = LookResolver.resolve(pack, cs, extra, highContrast = true)

                for (glassEnabled in listOf(true, false)) {
                    val tag = "${pack.key}/${palette.key}(glass=$glassEnabled)"
                    val chrome = resolveMinimapResidentCalloutChrome(
                        layout = pack,
                        look = look,
                        colorScheme = cs,
                        extraColors = extra,
                        glassEnabled = glassEnabled,
                    )
                    if (chrome.containerColor.alpha != 1f) {
                        failures += "$tag: containerColor alpha ${chrome.containerColor.alpha} != 1f"
                    }
                    val border = chrome.border
                    if (border == null) {
                        failures += "$tag: border must not be null in High Contrast"
                        continue
                    }
                    if (border.width != look.controlBorderWidth) {
                        failures += "$tag: border width ${border.width} != ${look.controlBorderWidth}"
                    }
                    val borderColor = (border.brush as? SolidColor)?.value
                    if (borderColor == null) {
                        failures += "$tag: border brush must be SolidColor"
                    } else {
                        val ratio = ColorContrast.contrastRatio(borderColor, chrome.containerColor)
                        if (ratio < look.chromeFloor - 0.01) {
                            failures += "$tag: border contrast ${"%.2f".format(ratio)}:1 < ${look.chromeFloor}:1"
                        }
                    }
                }
            }
        }

        assertTrue(
            "21-pack High Contrast minimap callout failures:\n" + failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun sharpBevelHoverTooltipCalibratesOuterBevelAgainstFillInNormalAndHighContrast() {
        val sharpBevelPacks = listOf(LayoutPacks.WIN95, LayoutPacks.WINAMP)
        val failures = mutableListOf<String>()

        for (pack in sharpBevelPacks) {
            for (highContrast in listOf(false, true)) {
                for (palette in representativePalettes) {
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                    val look = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)
                    val style = resolveViewportHoverTooltipFrameStyle(pack, look, cs, extra)

                    assertEquals(
                        "${pack.key}/${palette.key}(hc=$highContrast): bevelHighContrast mismatch",
                        highContrast,
                        style.bevelHighContrast,
                    )

                    val bevelColors = resolveTooltipSharpBevelColors(style)
                    val opaqueFill = style.fillColor.copy(alpha = 1f)
                    val calibratedEdge = if (style.bevelIsLight) bevelColors.outerDark else bevelColors.outerLight
                    val ratio = ColorContrast.contrastRatio(calibratedEdge, opaqueFill)
                    if (ratio < look.chromeFloor - 0.01) {
                        failures += "${pack.key}/${palette.key}(hc=$highContrast, light=${style.bevelIsLight}): " +
                            "calibrated bevel edge contrast ${"%.2f".format(ratio)}:1 < ${look.chromeFloor}:1"
                    }
                }
            }
        }

        assertTrue(
            "Sharp bevel tooltip contrast calibration failures:\n" + failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }
}

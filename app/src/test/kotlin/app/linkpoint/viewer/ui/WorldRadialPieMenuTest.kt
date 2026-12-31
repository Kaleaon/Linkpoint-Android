package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.window.layout.FoldingFeature
import app.linkpoint.core.model.MuteEntry
import app.linkpoint.core.model.MuteFlags
import app.linkpoint.core.model.MuteListCodec
import app.linkpoint.core.model.MuteType
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.ParticleParams
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.ui.components.ThemedControlStateTokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class WorldRadialPieMenuTest {

    @Test
    fun computeRadialMenuAnchorClampsTo115MarginOnAllEdges() {
        val margin = RADIAL_PIE_VIEWPORT_MARGIN_DP
        val width = 400f
        val height = 800f

        // Top-left corner clamps to (115, 115)
        assertEquals(margin to margin, computeRadialMenuAnchor(10f, 12f, width, height, margin))
        // Bottom-right corner clamps to (width - 115, height - 115)
        assertEquals(
            (width - margin) to (height - margin),
            computeRadialMenuAnchor(395f, 790f, width, height, margin),
        )
        // Interior tap stays exact
        assertEquals(210f to 420f, computeRadialMenuAnchor(210f, 420f, width, height, margin))
    }

    @Test
    fun computeRadialMenuAnchorDefaultsToViewportCenterWhenTapIsNullOrNonFinite() {
        val margin = RADIAL_PIE_VIEWPORT_MARGIN_DP
        assertEquals(200f to 400f, computeRadialMenuAnchor(null, null, 400f, 800f, margin))
        assertEquals(200f to 400f, computeRadialMenuAnchor(Float.NaN, Float.POSITIVE_INFINITY, 400f, 800f, margin))
    }

    @Test
    fun computeRadialMenuAnchorCentersSafelyOnCompactViewportSmallerThanDoubleMargin() {
        val margin = RADIAL_PIE_VIEWPORT_MARGIN_DP
        assertEquals(100f to 110f, computeRadialMenuAnchor(5f, 215f, 200f, 220f, margin))
    }

    @Test
    fun hitTestRadialPieMapsAllEightCanonicalSlicesAtCenterAngles() {
        val inner = 46f
        val outer = 108f
        val mid = 77f
        val expectedOrder = listOf(
            RadialPieAction.TOUCH,
            RadialPieAction.PAY,
            RadialPieAction.PROFILE,
            RadialPieAction.MUTE,
            RadialPieAction.INSPECT,
            RadialPieAction.TRACK,
            RadialPieAction.TAKE,
            RadialPieAction.SIT,
        )

        expectedOrder.forEachIndexed { index, expectedAction ->
            val centerAngleDeg = RADIAL_PIE_START_OFFSET_DEG + (index + 0.5f) * RADIAL_PIE_SLICE_SWEEP_DEG
            val rad = centerAngleDeg * PI / 180.0
            val dx = (mid * cos(rad)).toFloat()
            val dy = (mid * sin(rad)).toFloat()
            val result = hitTestRadialPie(dx, dy, inner, outer)
            assertEquals(
                "Expected $expectedAction at index $index ($centerAngleDeg deg)",
                RadialPieHitResult.Slice(index, expectedAction),
                result,
            )
        }
    }

    @Test
    fun hitTestRadialPieDistinguishesCenterCancelAndOutsideScrim() {
        val inner = 46f
        val outer = 108f
        assertEquals(RadialPieHitResult.CenterCancel, hitTestRadialPie(0f, 0f, inner, outer))
        assertEquals(RadialPieHitResult.CenterCancel, hitTestRadialPie(30f, 30f, inner, outer))
        assertEquals(RadialPieHitResult.Outside, hitTestRadialPie(0f, -120f, inner, outer))
        assertEquals(RadialPieHitResult.Outside, hitTestRadialPie(Float.NaN, 0f, inner, outer))
    }

    @Test
    fun resolveRadialPieSlicesPreservesAllEightWedgesAndGatesRlvaOnObjects() {
        val slices = resolveRadialPieSlices(
            isAvatar = false,
            hasTargetId = true,
            isSelfAvatar = false,
            hasOwnerProfileId = true,
            canPerformWorldInventoryActions = true,
            isMuted = false,
            touchBlockedByRlva = true,
            sitBlockedByRlva = true,
        )

        assertEquals(8, slices.size)
        assertEquals(RadialPieAction.entries, slices.map { it.action })

        val byAction = slices.associateBy { it.action }
        assertFalse(byAction.getValue(RadialPieAction.TOUCH).enabled)
        assertEquals("Blocked by RLVa", byAction.getValue(RadialPieAction.TOUCH).stateDescription)
        assertFalse(byAction.getValue(RadialPieAction.SIT).enabled)
        assertEquals("Blocked by RLVa", byAction.getValue(RadialPieAction.SIT).stateDescription)

        assertTrue(byAction.getValue(RadialPieAction.PAY).enabled)
        assertTrue(byAction.getValue(RadialPieAction.PROFILE).enabled)
        assertTrue(byAction.getValue(RadialPieAction.MUTE).enabled)
        assertTrue(byAction.getValue(RadialPieAction.INSPECT).enabled)
        assertTrue(byAction.getValue(RadialPieAction.TRACK).enabled)
        assertTrue(byAction.getValue(RadialPieAction.TAKE).enabled)
    }

    @Test
    fun resolveRadialPieSlicesKeepsTouchAndSitBlockedStatesDistinct() {
        val byAction = resolveRadialPieSlices(
            isAvatar = false,
            hasTargetId = true,
            isSelfAvatar = false,
            hasOwnerProfileId = true,
            canPerformWorldInventoryActions = true,
            isMuted = false,
            touchBlockedByRlva = true,
            sitBlockedByRlva = true,
            touchRlvaBlockedState = "Touch blocked by RLVa (max 1.5 m)",
            sitRlvaBlockedState = "Sit blocked by RLVa (max 2.5 m)",
        ).associateBy { it.action }

        assertEquals(
            "Touch blocked by RLVa (max 1.5 m)",
            byAction.getValue(RadialPieAction.TOUCH).stateDescription,
        )
        assertEquals(
            "Sit blocked by RLVa (max 2.5 m)",
            byAction.getValue(RadialPieAction.SIT).stateDescription,
        )
    }

    @Test
    fun resolveRadialPieSlicesDisablesObjectOnlySlicesOnAvatarsWithoutRemovingWedges() {
        val otherAvatarSlices = resolveRadialPieSlices(
            isAvatar = true,
            hasTargetId = true,
            isSelfAvatar = false,
            hasOwnerProfileId = false,
            canPerformWorldInventoryActions = false,
            isMuted = true,
            touchBlockedByRlva = false,
            sitBlockedByRlva = false,
        ).associateBy { it.action }

        assertEquals(8, otherAvatarSlices.size)
        assertFalse(otherAvatarSlices.getValue(RadialPieAction.TOUCH).enabled)
        assertFalse(otherAvatarSlices.getValue(RadialPieAction.TAKE).enabled)
        assertFalse(otherAvatarSlices.getValue(RadialPieAction.SIT).enabled)
        assertTrue(otherAvatarSlices.getValue(RadialPieAction.PAY).enabled)
        assertTrue(otherAvatarSlices.getValue(RadialPieAction.PROFILE).enabled)
        assertTrue(otherAvatarSlices.getValue(RadialPieAction.MUTE).enabled)
        assertEquals("UNMUTE", otherAvatarSlices.getValue(RadialPieAction.MUTE).label)
        assertTrue(otherAvatarSlices.getValue(RadialPieAction.INSPECT).enabled)
        assertTrue(otherAvatarSlices.getValue(RadialPieAction.TRACK).enabled)
        assertNull(otherAvatarSlices.getValue(RadialPieAction.INSPECT).stateDescription)

        // Self-avatar also disables PAY and MUTE
        val selfAvatarSlices = resolveRadialPieSlices(
            isAvatar = true,
            hasTargetId = true,
            isSelfAvatar = true,
            hasOwnerProfileId = false,
            canPerformWorldInventoryActions = false,
            isMuted = false,
            touchBlockedByRlva = false,
            sitBlockedByRlva = false,
        ).associateBy { it.action }
        assertFalse(selfAvatarSlices.getValue(RadialPieAction.PAY).enabled)
        assertFalse(selfAvatarSlices.getValue(RadialPieAction.MUTE).enabled)
        assertTrue(selfAvatarSlices.getValue(RadialPieAction.PROFILE).enabled)
    }

    @Test
    fun nextRadialSliceIndexSkipsDisabledSlicesAndWrapsCleanly() {
        val avatarSlices = resolveRadialPieSlices(
            isAvatar = true,
            hasTargetId = true,
            isSelfAvatar = false,
            hasOwnerProfileId = false,
            canPerformWorldInventoryActions = false,
            isMuted = false,
            touchBlockedByRlva = false,
            sitBlockedByRlva = false,
        )
        // Starting at TRACK (index 5), TAKE (6), SIT (7), TOUCH (0) are disabled -> wraps to PAY (1)
        assertEquals(1, nextRadialSliceIndex(currentIndex = 5, delta = +1, slices = avatarSlices))
        // Stepping backwards from PAY (index 1) skips TOUCH (0), SIT (7), TAKE (6) -> TRACK (5)
        assertEquals(5, nextRadialSliceIndex(currentIndex = 1, delta = -1, slices = avatarSlices))
    }

    @Test
    fun resolveWorldPickPresentationRespectsRadialPiePreference() {
        assertEquals(WorldPickPresentation.RADIAL_PIE, resolveWorldPickPresentation(radialPieMenuEnabled = true))
        assertEquals(WorldPickPresentation.ACTION_SHEET, resolveWorldPickPresentation(radialPieMenuEnabled = false))
    }

    @Test
    fun computeRadialPieGeometryScalesWithFontScaleAndClampsToViewport() {
        val g10 = computeRadialPieGeometry(viewportWidthDp = 400f, viewportHeightDp = 800f, fontScale = 1.0f)
        val g15 = computeRadialPieGeometry(viewportWidthDp = 400f, viewportHeightDp = 800f, fontScale = 1.5f)
        val g20 = computeRadialPieGeometry(viewportWidthDp = 400f, viewportHeightDp = 800f, fontScale = 2.0f)

        assertEquals(1.0f, g10.scaleFactor, 0.001f)
        assertEquals(216f, g10.ringDiameterDp.value, 0.01f)
        assertEquals(90f, g10.hubDiameterDp.value, 0.01f)
        assertEquals(52f, g10.sliceTargetDp.value, 0.01f)

        assertTrue("1.5x geometry must scale above 1.0x", g15.ringDiameterDp > g10.ringDiameterDp)
        assertTrue("1.5x slice targets must scale above 1.0x", g15.sliceTargetDp > g10.sliceTargetDp)
        assertTrue("1.5x hub must scale above 1.0x", g15.hubDiameterDp > g10.hubDiameterDp)
        assertTrue("2.0x ring must clamp inside 400dp viewport with 8dp edge pads", g20.ringDiameterDp.value <= 384f)

        val compact20 = computeRadialPieGeometry(viewportWidthDp = 320f, viewportHeightDp = 640f, fontScale = 2.0f)
        assertTrue("2.0x ring must clamp inside 320dp viewport with 8dp edge pads", compact20.ringDiameterDp.value <= 304f)
        assertTrue("Compact 2.0x slice target must still scale above base 52dp", compact20.sliceTargetDp.value > 52f)
    }

    @Test
    fun computeClampedPillLeftPxCentersMeasuredPillAndClampsToEdges() {
        // Centered around x = 200 with 220px wide pill -> left = 90px
        assertEquals(90f, computeClampedPillLeftPx(centerXPx = 200f, pillWidthPx = 220f, viewportWidthPx = 400f, edgePadPx = 8f), 0.01f)
        // Near left edge clamps to edgePadPx = 8
        assertEquals(8f, computeClampedPillLeftPx(centerXPx = 50f, pillWidthPx = 220f, viewportWidthPx = 400f, edgePadPx = 8f), 0.01f)
        // Near right edge clamps to 400 - 220 - 8 = 172
        assertEquals(172f, computeClampedPillLeftPx(centerXPx = 380f, pillWidthPx = 220f, viewportWidthPx = 400f, edgePadPx = 8f), 0.01f)
    }

    @Test
    fun resolveRadialPieButtonBorderSuppressesFlatBorderUnderRetroBevelPacksOnly() {
        val palette = Palettes.ALL.first()
        val fallbackColor = Color(0xFF445566)
        val expectedFallback = BorderStroke(1.dp, fallbackColor)

        for (retroPack in listOf(LayoutPacks.WIN95, LayoutPacks.WINAMP)) {
            val cs = buildLinkpointColorScheme(palette, retroPack)
            val extra = buildLinkpointExtraColors(palette, retroPack)
            val look = LookResolver.resolve(retroPack, cs, extra)
            assertNull(
                "${retroPack.key} must suppress explicit flat border so 3D bevel rim renders",
                resolveRadialPieButtonBorder(look = look, fallbackColor = fallbackColor),
            )
        }

        val m3Cs = buildLinkpointColorScheme(palette, LayoutPacks.M3_EXPRESSIVE)
        val m3Extra = buildLinkpointExtraColors(palette, LayoutPacks.M3_EXPRESSIVE)
        val m3Look = LookResolver.resolve(LayoutPacks.M3_EXPRESSIVE, m3Cs, m3Extra)
        assertNull(
            "${LayoutPacks.M3_EXPRESSIVE.key} must suppress explicit border under CardStyle.TONAL",
            resolveRadialPieButtonBorder(look = m3Look, fallbackColor = fallbackColor),
        )

        for (nonRetroPack in listOf(LayoutPacks.POLISHED, LayoutPacks.METRO, LayoutPacks.CYBERPUNK, LayoutPacks.SKEUOMORPH)) {
            val cs = buildLinkpointColorScheme(palette, nonRetroPack)
            val extra = buildLinkpointExtraColors(palette, nonRetroPack)
            val look = LookResolver.resolve(nonRetroPack, cs, extra)
            assertEquals(
                "${nonRetroPack.key} must preserve explicit 1.dp fallback border",
                expectedFallback,
                resolveRadialPieButtonBorder(look = look, fallbackColor = fallbackColor),
            )
        }
    }

    @Test
    fun resolveRadialPieSliceColorsMeetsWcagContrastAcrossAllPalettesAndFrostedPacks() {
        val frostedPacks = LayoutPacks.ALL.filter {
            LookResolver.surfaceTreatmentFor(it) == SurfaceTreatment.FROSTED
        }
        assertTrue("Expected all 4 frosted layout packs", frostedPacks.size >= 4)
        val failures = mutableListOf<String>()

        for (pack in frostedPacks) {
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, cs, extra)
                assertEquals(SurfaceTreatment.FROSTED, look.surfaceTreatment)

                val frostedColors = resolveRadialPieSliceColors(
                    colorScheme = cs,
                    extra = extra,
                    look = look,
                    glassEnabled = true,
                )
                assertEquals(
                    "${pack.key}/${palette.key} frosted activeStroke must be opaque calibrated token",
                    1f,
                    frostedColors.activeStroke.alpha,
                    0.0001f,
                )
                assertEquals(
                    "${pack.key}/${palette.key} frosted inactiveStroke must be opaque calibrated token",
                    1f,
                    frostedColors.inactiveStroke.alpha,
                    0.0001f,
                )
                assertEquals(
                    "${pack.key}/${palette.key} frosted inactiveText must be opaque calibrated token",
                    1f,
                    frostedColors.inactiveText.alpha,
                    0.0001f,
                )
                val activeStrokeRatio = ColorContrast.contrastRatio(
                    frostedColors.activeStroke,
                    frostedColors.activeFill.copy(alpha = 1f),
                )
                if (activeStrokeRatio < ColorContrast.WCAG_AA_CHROME - 0.01) {
                    failures += "${pack.key}/${palette.key} frosted activeStroke=${"%.2f".format(activeStrokeRatio)}:1 < 3.0:1"
                }

                val baseTint = if (look.paletteOverlayEnabled) {
                    ColorContrast.applyLiquidGlassOverlayTint(
                        tint = cs.surfaceContainerHigh,
                        overlayColor = look.paletteOverlayColor,
                        overlayOpacity = look.paletteOverlayOpacity,
                        overlayBlendMode = look.paletteOverlayBlendMode,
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
                )
                val envelope = ColorContrast.liquidGlassCompositeEnvelope(
                    tint = backdropTint,
                    highlight = extra.specularHighlight,
                    isLight = extra.isLight,
                    refractionStrength = RADIAL_PIE_FROSTED_BACKDROP_REFRACTION,
                )
                for ((idx, bg) in envelope.withIndex()) {
                    val rimRatio = ColorContrast.contrastRatio(frostedColors.inactiveStroke, bg)
                    if (rimRatio < ColorContrast.WCAG_AA_CHROME - 0.01) {
                        failures += "${pack.key}/${palette.key} env[$idx] rim=${"%.2f".format(rimRatio)}:1 < 3.0:1"
                    }
                    val textRatio = ColorContrast.contrastRatio(frostedColors.inactiveText, bg)
                    if (textRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                        failures += "${pack.key}/${palette.key} env[$idx] text=${"%.2f".format(textRatio)}:1 < 4.5:1"
                    }
                }

                // Glass disabled on frosted packs falls back to opaque fills and calibrated opaque chrome strokes
                val fallbackColors = resolveRadialPieSliceColors(
                    colorScheme = cs,
                    extra = extra,
                    look = look,
                    glassEnabled = false,
                )
                assertEquals(1f, fallbackColors.inactiveFill.alpha, 0.0001f)
                assertEquals(
                    "${pack.key}/${palette.key} fallback inactiveStroke must be opaque calibrated token",
                    1f,
                    fallbackColors.inactiveStroke.alpha,
                    0.0001f,
                )
                assertEquals(
                    "${pack.key}/${palette.key} fallback activeStroke must be opaque calibrated token",
                    1f,
                    fallbackColors.activeStroke.alpha,
                    0.0001f,
                )
                val fallbackInactiveStrokeRatio = ColorContrast.contrastRatio(
                    fallbackColors.inactiveStroke,
                    fallbackColors.inactiveFill.copy(alpha = 1f),
                )
                if (fallbackInactiveStrokeRatio < ColorContrast.WCAG_AA_CHROME - 0.01) {
                    failures += "${pack.key}/${palette.key} fallback inactiveStroke=${"%.2f".format(fallbackInactiveStrokeRatio)}:1 < 3.0:1"
                }
                val fallbackActiveStrokeRatio = ColorContrast.contrastRatio(
                    fallbackColors.activeStroke,
                    fallbackColors.activeFill.copy(alpha = 1f),
                )
                if (fallbackActiveStrokeRatio < ColorContrast.WCAG_AA_CHROME - 0.01) {
                    failures += "${pack.key}/${palette.key} fallback activeStroke=${"%.2f".format(fallbackActiveStrokeRatio)}:1 < 3.0:1"
                }
                assertEquals(cs.onSurface, fallbackColors.inactiveText)
            }
        }

        assertTrue(
            "Frosted radial pie contrast failures (${failures.size}):\n${failures.take(20).joinToString("\n")}",
            failures.isEmpty(),
        )

        // All 21 layout packs x 64 canonical palettes must meet >= 3.0:1 composited stroke contrast
        // over black and white 3D scenes in standard mode, with opaque strokes when glass is disabled.
        assertEquals(21, LayoutPacks.ALL.size)
        assertEquals(64, Palettes.ALL.size)
        val matrixFailures = mutableListOf<String>()

        for (pack in LayoutPacks.ALL) {
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(
                    layout = pack,
                    colorScheme = cs,
                    extra = extra,
                    paletteEffects = palette.effects,
                    paletteDesktopAdaptation = palette.desktopAdaptation,
                )
                for (glassEnabled in listOf(true, false)) {
                    val colors = resolveRadialPieSliceColors(
                        colorScheme = cs,
                        extra = extra,
                        look = look,
                        glassEnabled = glassEnabled,
                    )
                    val tag = "${pack.key}/${palette.key}/glass=$glassEnabled"
                    if (!glassEnabled) {
                        if (colors.activeStroke.alpha < 1f - 0.0001f) {
                            matrixFailures += "$tag activeStroke alpha=${colors.activeStroke.alpha} < 1.0f"
                        }
                        if (colors.inactiveStroke.alpha < 1f - 0.0001f) {
                            matrixFailures += "$tag inactiveStroke alpha=${colors.inactiveStroke.alpha} < 1.0f"
                        }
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
                        if (ratio < ColorContrast.WCAG_AA_CHROME - 0.01) {
                            matrixFailures += "$tag activeStroke($scene)=${"%.2f".format(ratio)}:1 < 3.0:1"
                        }
                    }

                    val isFrostedGlass = look.surfaceTreatment == SurfaceTreatment.FROSTED && glassEnabled
                    val inactiveBackdrops = if (isFrostedGlass) {
                        val baseTint = if (look.paletteOverlayEnabled) {
                            ColorContrast.applyLiquidGlassOverlayTint(
                                tint = cs.surfaceContainerHigh,
                                overlayColor = look.paletteOverlayColor,
                                overlayOpacity = look.paletteOverlayOpacity,
                                overlayBlendMode = look.paletteOverlayBlendMode,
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
                            minTextContrast = ColorContrast.WCAG_AA_TEXT,
                        )
                        ColorContrast.liquidGlassCompositeEnvelope(
                            tint = backdropTint,
                            highlight = extra.specularHighlight,
                            isLight = extra.isLight,
                            refractionStrength = RADIAL_PIE_FROSTED_BACKDROP_REFRACTION,
                        ).mapIndexed { idx, bg -> "frosted[$idx]" to bg }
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
                        if (ratio < ColorContrast.WCAG_AA_CHROME - 0.01) {
                            matrixFailures += "$tag inactiveStroke($scene)=${"%.2f".format(ratio)}:1 < 3.0:1"
                        }
                    }
                }
            }
        }

        assertTrue(
            "Radial pie stroke contrast failures across 21 packs x 64 palettes (${matrixFailures.size}):\n" +
                matrixFailures.take(20).joinToString("\n"),
            matrixFailures.isEmpty(),
        )
    }

    @Test
    fun resolveRadialPieSliceColorsRaisesFrostedFloorsInHighContrast() {
        val frostedPacks = LayoutPacks.ALL.filter {
            LookResolver.surfaceTreatmentFor(it) == SurfaceTreatment.FROSTED
        }
        assertTrue("Expected all 4 frosted layout packs", frostedPacks.size >= 4)
        val failures = mutableListOf<String>()

        for (pack in frostedPacks) {
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, cs, extra, highContrast = true)
                assertEquals(SurfaceTreatment.FROSTED, look.surfaceTreatment)

                val colors = resolveRadialPieSliceColors(
                    colorScheme = cs,
                    extra = extra,
                    look = look,
                    glassEnabled = true,
                    highContrast = true,
                )
                assertEquals(
                    "${pack.key}/${palette.key} HC frosted activeStroke must be opaque calibrated token",
                    1f,
                    colors.activeStroke.alpha,
                    0.0001f,
                )
                val activeStrokeRatio = ColorContrast.contrastRatio(
                    colors.activeStroke,
                    colors.activeFill.copy(alpha = 1f),
                )
                if (activeStrokeRatio < 4.5 - 0.01) {
                    failures += "${pack.key}/${palette.key} HC frosted activeStroke=${"%.2f".format(activeStrokeRatio)}:1 < 4.5:1"
                }

                val baseTint = if (look.paletteOverlayEnabled) {
                    ColorContrast.applyLiquidGlassOverlayTint(
                        tint = cs.surfaceContainerHigh,
                        overlayColor = look.paletteOverlayColor,
                        overlayOpacity = look.paletteOverlayOpacity,
                        overlayBlendMode = look.paletteOverlayBlendMode,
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
                    minTextContrast = 7.0,
                )
                val envelope = ColorContrast.liquidGlassCompositeEnvelope(
                    tint = backdropTint,
                    highlight = extra.specularHighlight,
                    isLight = extra.isLight,
                    refractionStrength = RADIAL_PIE_FROSTED_BACKDROP_REFRACTION,
                )
                for ((idx, bg) in envelope.withIndex()) {
                    val rimRatio = ColorContrast.contrastRatio(colors.inactiveStroke, bg)
                    if (rimRatio < 4.5 - 0.01) {
                        failures += "${pack.key}/${palette.key} env[$idx] rim=${"%.2f".format(rimRatio)}:1 < 4.5:1"
                    }
                    val textRatio = ColorContrast.contrastRatio(colors.inactiveText, bg)
                    if (textRatio < 7.0 - 0.01) {
                        failures += "${pack.key}/${palette.key} env[$idx] text=${"%.2f".format(textRatio)}:1 < 7.0:1"
                    }
                }

                val fallbackColors = resolveRadialPieSliceColors(
                    colorScheme = cs,
                    extra = extra,
                    look = look,
                    glassEnabled = false,
                    highContrast = true,
                )
                assertEquals(
                    "${pack.key}/${palette.key} HC fallback inactiveStroke must be opaque calibrated token",
                    1f,
                    fallbackColors.inactiveStroke.alpha,
                    0.0001f,
                )
                assertEquals(
                    "${pack.key}/${palette.key} HC fallback activeStroke must be opaque calibrated token",
                    1f,
                    fallbackColors.activeStroke.alpha,
                    0.0001f,
                )
                val fallbackInactiveRatio = ColorContrast.contrastRatio(
                    fallbackColors.inactiveStroke,
                    fallbackColors.inactiveFill.copy(alpha = 1f),
                )
                if (fallbackInactiveRatio < 4.5 - 0.01) {
                    failures += "${pack.key}/${palette.key} HC fallback inactiveStroke=${"%.2f".format(fallbackInactiveRatio)}:1 < 4.5:1"
                }
                val fallbackActiveRatio = ColorContrast.contrastRatio(
                    fallbackColors.activeStroke,
                    fallbackColors.activeFill.copy(alpha = 1f),
                )
                if (fallbackActiveRatio < 4.5 - 0.01) {
                    failures += "${pack.key}/${palette.key} HC fallback activeStroke=${"%.2f".format(fallbackActiveRatio)}:1 < 4.5:1"
                }
            }
        }

        assertTrue(
            "High-contrast frosted radial pie contrast failures (${failures.size}):\n" +
                failures.take(20).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun resolveRadialPieSliceColorsRaisesGlossAndPipBoyFloorsInHighContrast() {
        val failures = mutableListOf<String>()
        val glossPacks = LayoutPacks.ALL.filter {
            LookResolver.surfaceTreatmentFor(it) == SurfaceTreatment.GLOSS
        }
        assertTrue("Expected at least one gloss layout pack", glossPacks.isNotEmpty())
        for (pack in glossPacks) {
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, cs, extra, highContrast = true)
                val colors = resolveRadialPieSliceColors(cs, extra, look, true, highContrast = true)
                val activeRatio = ColorContrast.contrastRatio(
                    colors.activeText,
                    colors.activeFill.copy(alpha = 1f),
                )
                if (activeRatio < 7.0 - 0.01) {
                    failures += "${pack.key}/${palette.key} gloss activeText=${"%.2f".format(activeRatio)}:1 < 7.0:1"
                }
                val inactiveRatio = ColorContrast.contrastRatio(
                    colors.inactiveText,
                    colors.inactiveFill.copy(alpha = 1f),
                )
                if (inactiveRatio < 7.0 - 0.01) {
                    failures += "${pack.key}/${palette.key} gloss inactiveText=${"%.2f".format(inactiveRatio)}:1 < 7.0:1"
                }
                val disabledRatio = ColorContrast.contrastRatio(
                    colors.disabledText,
                    colors.disabledFill.copy(alpha = 1f),
                )
                if (disabledRatio < 7.0 - 0.01) {
                    failures += "${pack.key}/${palette.key} gloss disabledText=${"%.2f".format(disabledRatio)}:1 < 7.0:1"
                }
            }
        }
        for (paletteKey in listOf(
            "pipboy_green",
            "pipboy_amber",
            "pipboy_blue",
            "pipboy_white",
            "pipboy_manual",
        )) {
            val palette = Palettes.byKey(paletteKey)
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.PIP_BOY)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.PIP_BOY)
            val look = LookResolver.resolve(LayoutPacks.PIP_BOY, cs, extra, highContrast = true)
            val colors = resolveRadialPieSliceColors(cs, extra, look, true, highContrast = true)
            val overlay = cs.hudOverlaySurface(look)
            val inactiveBackdrops = listOf(
                overlay.copy(alpha = 1f),
                ColorContrast.compositeOver(overlay, Color.Black),
                ColorContrast.compositeOver(overlay, Color.White),
            )
            val activeBackdrops = listOf(
                cs.primaryContainer.copy(alpha = 1f),
                ColorContrast.compositeOver(cs.primaryContainer, Color.Black),
                ColorContrast.compositeOver(cs.primaryContainer, Color.White),
            )
            for (bg in inactiveBackdrops + activeBackdrops) {
                val a = ColorContrast.contrastRatio(colors.activeStroke, bg)
                if (a < 4.5 - 0.01) failures += "$paletteKey pipboy activeStroke=${"%.2f".format(a)}:1 < 4.5:1"
                val i = ColorContrast.contrastRatio(colors.inactiveStroke, bg)
                if (i < 4.5 - 0.01) failures += "$paletteKey pipboy inactiveStroke=${"%.2f".format(i)}:1 < 4.5:1"
            }
            for (bg in activeBackdrops) {
                val r = ColorContrast.contrastRatio(colors.activeText, bg)
                if (r < 7.0 - 0.01) failures += "$paletteKey pipboy activeText=${"%.2f".format(r)}:1 < 7.0:1"
            }
            for (bg in inactiveBackdrops) {
                val r = ColorContrast.contrastRatio(colors.inactiveText, bg)
                if (r < 7.0 - 0.01) failures += "$paletteKey pipboy inactiveText=${"%.2f".format(r)}:1 < 7.0:1"
            }
        }
        assertTrue(
            "High-contrast gloss/Pip-Boy radial pie failures (${failures.size}):\n" +
                failures.take(20).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun resolveRadialPieSliceColorsMeetsWcagContrastAcrossAllFivePipBoyPalettes() {
        val pipBoyPaletteKeys = listOf(
            "pipboy_green",
            "pipboy_amber",
            "pipboy_blue",
            "pipboy_white",
            "pipboy_manual",
        )
        val failures = mutableListOf<String>()

        for (paletteKey in pipBoyPaletteKeys) {
            val palette = Palettes.byKey(paletteKey)
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.PIP_BOY)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.PIP_BOY)
            val look = LookResolver.resolve(LayoutPacks.PIP_BOY, cs, extra)
            assertTrue("Expected Pip-Boy look for $paletteKey", isPipBoyRadialPieLook(look))

            val glassOnColors = resolveRadialPieSliceColors(
                colorScheme = cs,
                extra = extra,
                look = look,
                glassEnabled = true,
            )
            val glassOffColors = resolveRadialPieSliceColors(
                colorScheme = cs,
                extra = extra,
                look = look,
                glassEnabled = false,
            )
            assertEquals(
                "$paletteKey Pip-Boy radial pie colors must be invariant to glassEnabled",
                glassOnColors,
                glassOffColors,
            )
            assertEquals(
                "$paletteKey activeStroke must be opaque",
                1f,
                glassOnColors.activeStroke.alpha,
                0.0001f,
            )
            assertEquals(
                "$paletteKey inactiveStroke must be opaque",
                1f,
                glassOnColors.inactiveStroke.alpha,
                0.0001f,
            )

            val overlay = cs.hudOverlaySurface(look)
            val primaryContainer = cs.primaryContainer
            val backdrops = listOf(
                "hudOverlaySurface" to overlay.copy(alpha = 1f),
                "hudOverlaySurfaceOverBlack" to ColorContrast.compositeOver(overlay, Color.Black),
                "hudOverlaySurfaceOverWhite" to ColorContrast.compositeOver(overlay, Color.White),
                "primaryContainer" to primaryContainer.copy(alpha = 1f),
                "primaryContainerOverBlack" to ColorContrast.compositeOver(primaryContainer, Color.Black),
                "primaryContainerOverWhite" to ColorContrast.compositeOver(primaryContainer, Color.White),
            )
            for ((label, bg) in backdrops) {
                val activeRatio = ColorContrast.contrastRatio(glassOnColors.activeStroke, bg)
                if (activeRatio < ColorContrast.WCAG_AA_CHROME - 0.01) {
                    failures += "$paletteKey activeStroke vs $label = ${"%.2f".format(activeRatio)}:1 < 3.0:1"
                }
                val inactiveRatio = ColorContrast.contrastRatio(glassOnColors.inactiveStroke, bg)
                if (inactiveRatio < ColorContrast.WCAG_AA_CHROME - 0.01) {
                    failures += "$paletteKey inactiveStroke vs $label = ${"%.2f".format(inactiveRatio)}:1 < 3.0:1"
                }
            }
        }

        assertTrue(
            "Pip-Boy radial pie stroke contrast failures (${failures.size}):\n${failures.joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun resolveRadialPieSlicesDisablesSitWithUnavailableStateForWornAttachments() {
        val slices = resolveRadialPieSlices(
            isAvatar = false,
            hasTargetId = true,
            isSelfAvatar = false,
            hasOwnerProfileId = true,
            canPerformWorldInventoryActions = false,
            isMuted = false,
            touchBlockedByRlva = false,
            sitBlockedByRlva = true,
            isAttachment = true,
        )

        assertEquals(8, slices.size)
        assertEquals(RadialPieAction.entries, slices.map { it.action })
        val byAction = slices.associateBy { it.action }
        assertTrue("TOUCH must remain enabled on worn attachments", byAction.getValue(RadialPieAction.TOUCH).enabled)
        assertFalse("SIT must be disabled on worn attachments", byAction.getValue(RadialPieAction.SIT).enabled)
        assertEquals(
            "Unavailable",
            byAction.getValue(RadialPieAction.SIT).stateDescription,
        )
    }

    @Test
    fun computeRadialMenuAnchorAvoidsVerticalHingeInBookLtrAndRtl() {
        val margin = RADIAL_PIE_VIEWPORT_MARGIN_DP
        val cases = listOf(
            Triple(600f, HingeBoundsPx(left = 288, top = 0, right = 312, bottom = 900), FoldingFeature.OcclusionType.FULL),
            Triple(720f, HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900), FoldingFeature.OcclusionType.FULL),
            Triple(840f, HingeBoundsPx(left = 420, top = 0, right = 420, bottom = 900), FoldingFeature.OcclusionType.NONE),
        )

        for ((width, hinge, occlusion) in cases) {
            val posture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = hinge,
                isSeparating = true,
                occlusionType = occlusion,
            )
            val minGap = resolveMinHingeGapDp(posture)
            val rawGap = (hinge.right - hinge.left).toFloat()
            val effectiveGap = maxOf(rawGap, minGap)
            val mid = (hinge.left + hinge.right) * 0.5f
            val gapStart = if (rawGap < effectiveGap) mid - effectiveGap * 0.5f else hinge.left.toFloat()
            val gapEnd = gapStart + effectiveGap

            // Null tap (Mouselook reticle pick) defaults to trailing pane center: right in LTR, left in RTL
            val (ltrNullX, _) = computeRadialMenuAnchor(
                tapXPx = null,
                tapYPx = null,
                viewportWidthPx = width,
                viewportHeightPx = 900f,
                marginPx = margin,
                posture = posture,
                layoutDirection = LayoutDirection.Ltr,
                density = 1f,
            )
            assertTrue(
                "BOOK LTR null tap ($width) ring must stay right of hinge gap (x=$ltrNullX, gapEnd=$gapEnd)",
                ltrNullX - 108f >= gapEnd - 0.5f,
            )

            val (rtlNullX, _) = computeRadialMenuAnchor(
                tapXPx = null,
                tapYPx = null,
                viewportWidthPx = width,
                viewportHeightPx = 900f,
                marginPx = margin,
                posture = posture,
                layoutDirection = LayoutDirection.Rtl,
                density = 1f,
            )
            assertTrue(
                "BOOK RTL null tap ($width) ring must stay left of hinge gap (x=$rtlNullX, gapStart=$gapStart)",
                rtlNullX + 108f <= gapStart + 0.5f,
            )

            // Near-crease tap just left of midpoint snaps inside left half-pane
            val (leftTapX, _) = computeRadialMenuAnchor(
                tapXPx = mid - 5f,
                tapYPx = 450f,
                viewportWidthPx = width,
                viewportHeightPx = 900f,
                marginPx = margin,
                posture = posture,
                layoutDirection = LayoutDirection.Ltr,
                density = 1f,
            )
            assertTrue(
                "Near-crease left tap ($width) ring must stay left of hinge gap (x=$leftTapX, gapStart=$gapStart)",
                leftTapX + 108f <= gapStart + 0.5f,
            )

            // Near-crease tap just right of midpoint snaps inside right half-pane
            val (rightTapX, _) = computeRadialMenuAnchor(
                tapXPx = mid + 5f,
                tapYPx = 450f,
                viewportWidthPx = width,
                viewportHeightPx = 900f,
                marginPx = margin,
                posture = posture,
                layoutDirection = LayoutDirection.Ltr,
                density = 1f,
            )
            assertTrue(
                "Near-crease right tap ($width) ring must stay right of hinge gap (x=$rightTapX, gapEnd=$gapEnd)",
                rightTapX - 108f >= gapEnd - 0.5f,
            )
        }
    }

    @Test
    fun computeRadialMenuAnchorAvoidsHorizontalHingeInTabletopAndRespectsOrigin() {
        val margin = RADIAL_PIE_VIEWPORT_MARGIN_DP
        val posture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 430, right = 600, bottom = 450),
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )

        // Container starts at window Y = 40 (e.g. status bar), so local hinge is [390, 410]
        val (_, nullY) = computeRadialMenuAnchor(
            tapXPx = null,
            tapYPx = null,
            viewportWidthPx = 600f,
            viewportHeightPx = 800f,
            marginPx = margin,
            posture = posture,
            density = 1f,
            containerOriginYPx = 40f,
        )
        assertTrue(
            "TABLETOP null tap ring must stay in lower pane below local hinge (y=$nullY)",
            nullY - 108f >= 410f - 0.5f,
        )

        val (_, upperTapY) = computeRadialMenuAnchor(
            tapXPx = 300f,
            tapYPx = 385f,
            viewportWidthPx = 600f,
            viewportHeightPx = 800f,
            marginPx = margin,
            posture = posture,
            density = 1f,
            containerOriginYPx = 40f,
        )
        assertTrue(
            "TABLETOP near-crease upper tap ring must stay above local hinge (y=$upperTapY)",
            upperTapY + 108f <= 390f + 0.5f,
        )

        val (_, lowerTapY) = computeRadialMenuAnchor(
            tapXPx = 300f,
            tapYPx = 415f,
            viewportWidthPx = 600f,
            viewportHeightPx = 800f,
            marginPx = margin,
            posture = posture,
            density = 1f,
            containerOriginYPx = 40f,
        )
        assertTrue(
            "TABLETOP near-crease lower tap ring must stay below local hinge (y=$lowerTapY)",
            lowerTapY - 108f >= 410f - 0.5f,
        )
    }

    @Test
    fun resolveRadialPieSliceColorsEnforcesCyberpunkContrastFloorsAcrossAllPalettes() {
        val failures = mutableListOf<String>()

        for (highContrast in listOf(false, true)) {
            val expectedChrome = if (highContrast) 4.5 else ColorContrast.WCAG_AA_CHROME
            val expectedText = if (highContrast) 7.0 else ColorContrast.WCAG_AA_TEXT
            val mode = if (highContrast) "HC" else "STD"

            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.CYBERPUNK)
                val extra = buildLinkpointExtraColors(palette, LayoutPacks.CYBERPUNK)
                val look = LookResolver.resolve(LayoutPacks.CYBERPUNK, cs, extra, highContrast = highContrast)
                val colors = resolveRadialPieSliceColors(
                    colorScheme = cs,
                    extra = extra,
                    look = look,
                    glassEnabled = true,
                    highContrast = highContrast,
                )

                assertEquals(
                    "$mode/${palette.key} Cyberpunk activeStroke must be opaque contrast-clamped color",
                    1f,
                    colors.activeStroke.alpha,
                    0.0001f,
                )
                assertEquals(
                    "$mode/${palette.key} Cyberpunk inactiveStroke must be opaque contrast-clamped color",
                    1f,
                    colors.inactiveStroke.alpha,
                    0.0001f,
                )

                val inactiveBackdrops = listOf(
                    colors.inactiveFill.copy(alpha = 1f),
                    ColorContrast.compositeOver(colors.inactiveFill, ColorContrast.BLACK),
                    ColorContrast.compositeOver(colors.inactiveFill, ColorContrast.WHITE),
                )
                val activeBackdrops = listOf(
                    colors.activeFill.copy(alpha = 1f),
                    ColorContrast.compositeOver(colors.activeFill, ColorContrast.BLACK),
                    ColorContrast.compositeOver(colors.activeFill, ColorContrast.WHITE),
                )

                for ((idx, bg) in activeBackdrops.withIndex()) {
                    val strokeRatio = ColorContrast.contrastRatio(colors.activeStroke, bg)
                    if (strokeRatio < expectedChrome - 0.01) {
                        failures += "$mode/${palette.key} activeStroke[$idx]=${"%.2f".format(strokeRatio)} < $expectedChrome"
                    }
                    val textRatio = ColorContrast.contrastRatio(colors.activeText, bg)
                    if (textRatio < expectedText - 0.01) {
                        failures += "$mode/${palette.key} activeText[$idx]=${"%.2f".format(textRatio)} < $expectedText"
                    }
                }
                for ((idx, bg) in inactiveBackdrops.withIndex()) {
                    val strokeRatio = ColorContrast.contrastRatio(colors.inactiveStroke, bg)
                    if (strokeRatio < expectedChrome - 0.01) {
                        failures += "$mode/${palette.key} inactiveStroke[$idx]=${"%.2f".format(strokeRatio)} < $expectedChrome"
                    }
                    val textRatio = ColorContrast.contrastRatio(colors.inactiveText, bg)
                    if (textRatio < expectedText - 0.01) {
                        failures += "$mode/${palette.key} inactiveText[$idx]=${"%.2f".format(textRatio)} < $expectedText"
                    }
                }
            }
        }

        assertTrue(
            "Cyberpunk radial pie contrast failures (${failures.size}):\n${failures.take(20).joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun resolveRadialPieSliceFocusRingShapeMatchesButtonShapeInCyberpunkAndCircleInStargate() {
        val palette = Palettes.ALL.first()

        val cyberpunkLook = LookResolver.resolve(
            LayoutPacks.CYBERPUNK,
            buildLinkpointColorScheme(palette, LayoutPacks.CYBERPUNK),
            buildLinkpointExtraColors(palette, LayoutPacks.CYBERPUNK),
        )
        assertEquals(cyberpunkLook.buttonShape, resolveRadialPieSliceFocusRingShape(cyberpunkLook))

        val pipBoyLook = LookResolver.resolve(
            LayoutPacks.PIP_BOY,
            buildLinkpointColorScheme(palette, LayoutPacks.PIP_BOY),
            buildLinkpointExtraColors(palette, LayoutPacks.PIP_BOY),
        )
        assertEquals(pipBoyLook.buttonShape, resolveRadialPieSliceFocusRingShape(pipBoyLook))

        val terminalLook = LookResolver.resolve(
            LayoutPacks.TERMINAL,
            buildLinkpointColorScheme(palette, LayoutPacks.TERMINAL),
            buildLinkpointExtraColors(palette, LayoutPacks.TERMINAL),
        )
        assertEquals(terminalLook.buttonShape, resolveRadialPieSliceFocusRingShape(terminalLook))
        assertFalse(
            "Terminal radial pie slice focus ring must use angular buttonShape rather than CircleShape",
            resolveRadialPieSliceFocusRingShape(terminalLook) == CircleShape,
        )

        val artDecoLook = LookResolver.resolve(
            LayoutPacks.RULE_RAIL,
            buildLinkpointColorScheme(Palettes.byKey("deco"), LayoutPacks.RULE_RAIL),
            buildLinkpointExtraColors(Palettes.byKey("deco"), LayoutPacks.RULE_RAIL),
        )
        assertEquals(artDecoLook.buttonShape, resolveRadialPieSliceFocusRingShape(artDecoLook))
        assertFalse(
            "Art Deco radial pie slice focus ring must use sharp buttonShape rather than CircleShape",
            resolveRadialPieSliceFocusRingShape(artDecoLook) == CircleShape,
        )

        for (
        circularPack in listOf(
            LayoutPacks.STARGATE,
            LayoutPacks.POLISHED,
            LayoutPacks.FRUTIGER_AERO,
            LayoutPacks.LIQUID_GLASS,
            LayoutPacks.MAC_AQUA,
        )
        ) {
            val look = LookResolver.resolve(
                circularPack,
                buildLinkpointColorScheme(palette, circularPack),
                buildLinkpointExtraColors(palette, circularPack),
            )
            assertEquals(
                "${circularPack.key} must preserve CircleShape slice focus ring",
                CircleShape,
                resolveRadialPieSliceFocusRingShape(look),
            )
        }
    }

    @Test
    fun resolveRadialPieSliceStrokeWidthUsesControlBorderWidthInTerminalStandardAndHighContrast() {
        val palette = Palettes.ALL.first()
        val cs = buildLinkpointColorScheme(palette, LayoutPacks.TERMINAL)
        val extra = buildLinkpointExtraColors(palette, LayoutPacks.TERMINAL)

        val standardLook = LookResolver.resolve(LayoutPacks.TERMINAL, cs, extra, highContrast = false)
        val highContrastLook = LookResolver.resolve(LayoutPacks.TERMINAL, cs, extra, highContrast = true)

        assertEquals(1.dp, resolveRadialPieSliceStrokeWidth(standardLook))
        assertEquals(standardLook.controlBorderWidth, resolveRadialPieSliceStrokeWidth(standardLook))
        assertEquals(2.dp, resolveRadialPieSliceStrokeWidth(highContrastLook))
        assertEquals(highContrastLook.controlBorderWidth, resolveRadialPieSliceStrokeWidth(highContrastLook))
    }

    @Test
    fun resolveRadialPieSliceColorsEnforcesTerminalTextContrastAcrossAllPalettes() {
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.TERMINAL)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.TERMINAL)

            for (highContrast in listOf(false, true)) {
                val look = LookResolver.resolve(LayoutPacks.TERMINAL, cs, extra, highContrast = highContrast)
                val textFloor = if (highContrast) 7.0 else ColorContrast.WCAG_AA_TEXT
                val mode = if (highContrast) "HC" else "STD"

                val colors = resolveRadialPieSliceColors(
                    colorScheme = cs,
                    extra = extra,
                    look = look,
                    glassEnabled = true,
                    highContrast = highContrast,
                )

                val activeBackdrops = if (colors.activeFill.alpha >= 1f) {
                    listOf(colors.activeFill.copy(alpha = 1f))
                } else {
                    listOf(
                        colors.activeFill.copy(alpha = 1f),
                        ColorContrast.compositeOver(colors.activeFill, ColorContrast.BLACK),
                        ColorContrast.compositeOver(colors.activeFill, ColorContrast.WHITE),
                    )
                }
                for ((idx, bg) in activeBackdrops.withIndex()) {
                    val activeTextRatio = ColorContrast.contrastRatio(colors.activeText, bg)
                    if (activeTextRatio < textFloor - 0.01) {
                        failures += "$mode/${palette.key} activeText[$idx]=${"%.2f".format(activeTextRatio)}:1 < $textFloor:1"
                    }
                }

                val inactiveBackdrops = if (colors.inactiveFill.alpha >= 1f) {
                    listOf(colors.inactiveFill.copy(alpha = 1f))
                } else {
                    listOf(
                        colors.inactiveFill.copy(alpha = 1f),
                        ColorContrast.compositeOver(colors.inactiveFill, ColorContrast.BLACK),
                        ColorContrast.compositeOver(colors.inactiveFill, ColorContrast.WHITE),
                    )
                }
                for ((idx, bg) in inactiveBackdrops.withIndex()) {
                    val inactiveTextRatio = ColorContrast.contrastRatio(colors.inactiveText, bg)
                    if (inactiveTextRatio < textFloor - 0.01) {
                        failures += "$mode/${palette.key} inactiveText[$idx]=${"%.2f".format(inactiveTextRatio)}:1 < $textFloor:1"
                    }
                }

                if (highContrast) {
                    val disabledBackdrops = if (colors.disabledFill.alpha >= 1f) {
                        listOf(colors.disabledFill.copy(alpha = 1f))
                    } else {
                        listOf(
                            colors.disabledFill.copy(alpha = 1f),
                            ColorContrast.compositeOver(colors.disabledFill, ColorContrast.BLACK),
                            ColorContrast.compositeOver(colors.disabledFill, ColorContrast.WHITE),
                        )
                    }
                    for ((idx, bg) in disabledBackdrops.withIndex()) {
                        val disabledTextRatio = ColorContrast.contrastRatio(colors.disabledText, bg)
                        if (disabledTextRatio < textFloor - 0.01) {
                            failures += "$mode/${palette.key} disabledText[$idx]=${"%.2f".format(disabledTextRatio)}:1 < $textFloor:1"
                        }
                    }

                    // Verify stateTokens.highContrast = true produces the same 7.0:1 clamped colors even when
                    // the caller omits the explicit highContrast parameter.
                    val hcTokens = ThemedControlStateTokens.resolve(
                        look = look,
                        colorScheme = cs,
                        trackFill = extra.trackFill,
                        highContrast = true,
                    )
                    val tokenOnlyColors = resolveRadialPieSliceColors(
                        colorScheme = cs,
                        extra = extra,
                        look = look,
                        glassEnabled = true,
                        stateTokens = hcTokens,
                    )
                    if (tokenOnlyColors != colors) {
                        failures += "$mode/${palette.key} stateTokens.highContrast=true colors diverged from highContrast=true"
                    }
                }
            }
        }

        assertTrue(
            "Terminal radial pie contrast failures (${failures.size}):\n${failures.take(20).joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun resolveParticleOwnerIdRequiresParticlesAndExcludesSelfAndNullUuid() {
        val scene = SceneStore()
        val selfId = UUID(0x10L, 0x01L)
        val otherOwnerId = UUID(0x10L, 0x02L)
        val wearerId = UUID(0x10L, 0x03L)
        val particles = ParticleParams(
            partFlags = 0L,
            pattern = ParticleParams.PATTERN_DROP,
            maxAge = 0f,
            startAge = 0f,
            innerAngle = 0f,
            outerAngle = 0f,
            burstRate = 0.25f,
            burstRadius = 0f,
            burstSpeedMin = 0f,
            burstSpeedMax = 0f,
            burstPartCount = 2,
            angularVelocity = app.linkpoint.core.scene.Vec3.ZERO,
            partAcceleration = app.linkpoint.core.scene.Vec3.ZERO,
            textureId = UUID(0x1111L, 0x2222L),
            targetId = UUID(0L, 0L),
            dataFlags = 0L,
            partMaxAge = 5f,
            startColor = floatArrayOf(1f, 1f, 1f, 1f),
            endColor = floatArrayOf(1f, 1f, 1f, 0f),
            startScaleX = 0.5f,
            startScaleY = 0.5f,
            endScaleX = 0.5f,
            endScaleY = 0.5f,
        )

        val nonEmitter = SimObject(localId = 1L, fullId = UUID(0x20L, 1L), ownerId = otherOwnerId, particles = null)
        assertNull(
            resolveParticleOwnerId(nonEmitter, nonEmitter, null, null, scene, selfId),
        )

        val selfEmitter = SimObject(localId = 2L, fullId = UUID(0x20L, 2L), ownerId = selfId, particles = particles)
        assertNull(
            resolveParticleOwnerId(selfEmitter, selfEmitter, null, null, scene, selfId),
        )

        val nullOwnerEmitter = SimObject(
            localId = 3L,
            fullId = UUID(0x20L, 3L),
            ownerId = MuteListCodec.NULL_UUID,
            particles = particles,
        )
        assertNull(
            resolveParticleOwnerId(nullOwnerEmitter, nullOwnerEmitter, null, null, scene, selfId),
        )

        val validEmitter = SimObject(localId = 4L, fullId = UUID(0x20L, 4L), ownerId = null, particles = particles)
        val props = ObjectPropertiesInfo(objectId = validEmitter.fullId!!, ownerId = otherOwnerId)
        assertEquals(
            otherOwnerId,
            resolveParticleOwnerId(validEmitter, validEmitter, null, props, scene, selfId),
        )

        // Attached emitter resolves wearing avatar UUID even when prim ownerId is uncached
        val wearer = SimObject(localId = 10L, fullId = wearerId, pcode = PCode.AVATAR)
        val attachedEmitter = SimObject(
            localId = 11L,
            fullId = UUID(0x20L, 11L),
            parentId = 10L,
            attachmentPoint = 2,
            ownerId = null,
            particles = particles,
        )
        scene.putForTest(wearer)
        scene.putForTest(attachedEmitter)
        assertEquals(
            wearerId,
            resolveParticleOwnerId(attachedEmitter, attachedEmitter, attachedEmitter, null, scene, selfId),
        )
    }

    @Test
    fun isParticleOwnerMutedChecksMuteFlagsParticlesBit() {
        val ownerId = UUID(0x30L, 0x01L)
        assertFalse(isParticleOwnerMuted(emptyList(), ownerId))
        assertTrue(
            isParticleOwnerMuted(
                listOf(MuteEntry(id = ownerId, name = "Emitter Owner", type = MuteType.AGENT, flags = MuteFlags.DEFAULT)),
                ownerId,
            ),
        )
        assertTrue(
            isParticleOwnerMuted(
                listOf(MuteEntry(id = ownerId, name = "Emitter Owner", type = MuteType.AGENT, flags = PARTICLES_ONLY_MUTE_FLAGS)),
                ownerId,
            ),
        )
        assertFalse(
            isParticleOwnerMuted(
                listOf(MuteEntry(id = ownerId, name = "Emitter Owner", type = MuteType.AGENT, flags = MuteFlags.PARTICLES)),
                ownerId,
            ),
        )
        assertFalse(
            isParticleOwnerMuted(
                listOf(MuteEntry(id = ownerId, name = "Emitter Owner", type = MuteType.BY_NAME, flags = MuteFlags.DEFAULT)),
                ownerId,
            ),
        )
    }

    @Test
    fun resolveRadialPieSliceColorsSupportsMacAquaAcrossAllPalettesAndGlassModes() {
        val aquaPacks = LayoutPacks.ALL.filter {
            LookResolver.surfaceTreatmentFor(it) == SurfaceTreatment.AQUA_PORCELAIN
        }
        assertTrue("Expected at least one AQUA_PORCELAIN layout pack", aquaPacks.isNotEmpty())
        val failures = mutableListOf<String>()

        for (pack in aquaPacks) {
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)

                for (highContrast in listOf(false, true)) {
                    val look = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)
                    val textFloor = if (highContrast) 7.0 else ColorContrast.WCAG_AA_TEXT
                    val chromeFloor = if (highContrast) 4.5 else ColorContrast.WCAG_AA_CHROME

                    for (glassEnabled in listOf(true, false)) {
                        val tag = "${pack.key}/${palette.key}(glass=$glassEnabled,hc=$highContrast)"
                        val colors = resolveRadialPieSliceColors(
                            colorScheme = cs,
                            extra = extra,
                            look = look,
                            glassEnabled = glassEnabled,
                            highContrast = highContrast,
                        )

                        if (colors.activeHighlight == Color.Unspecified) {
                            failures += "$tag: activeHighlight must be resolved for AQUA_PORCELAIN"
                        }
                        if (!glassEnabled) {
                            if (colors.inactiveFill.alpha != 1f) {
                                failures += "$tag: inactiveFill must be opaque when glassEnabled=false (alpha=${colors.inactiveFill.alpha})"
                            }
                            if (colors.disabledFill.alpha != 1f) {
                                failures += "$tag: disabledFill must be opaque when glassEnabled=false (alpha=${colors.disabledFill.alpha})"
                            }
                        }

                        val activeTextRatio = ColorContrast.contrastRatio(colors.activeText, colors.activeFill.copy(alpha = 1f))
                        if (activeTextRatio < textFloor - 0.01) {
                            failures += "$tag: activeText=${"%.2f".format(activeTextRatio)}:1 < $textFloor:1"
                        }
                        val activeStrokeRatio = ColorContrast.contrastRatio(colors.activeStroke, colors.activeFill.copy(alpha = 1f))
                        if (activeStrokeRatio < chromeFloor - 0.01) {
                            failures += "$tag: activeStroke=${"%.2f".format(activeStrokeRatio)}:1 < $chromeFloor:1"
                        }

                        val inactiveBackdrops = if (colors.inactiveFill.alpha >= 1f) {
                            listOf(colors.inactiveFill.copy(alpha = 1f))
                        } else {
                            listOf(
                                colors.inactiveFill.copy(alpha = 1f),
                                ColorContrast.compositeOver(colors.inactiveFill, Color.Black),
                                ColorContrast.compositeOver(colors.inactiveFill, Color.White),
                            )
                        }
                        for (bg in inactiveBackdrops) {
                            val inactiveTextRatio = ColorContrast.contrastRatio(colors.inactiveText, bg)
                            if (inactiveTextRatio < textFloor - 0.01) {
                                failures += "$tag: inactiveText=${"%.2f".format(inactiveTextRatio)}:1 < $textFloor:1"
                            }
                            val inactiveStrokeRatio = ColorContrast.contrastRatio(colors.inactiveStroke, bg)
                            if (inactiveStrokeRatio < chromeFloor - 0.01) {
                                failures += "$tag: inactiveStroke=${"%.2f".format(inactiveStrokeRatio)}:1 < $chromeFloor:1"
                            }
                        }

                        if (highContrast) {
                            val disabledTextRatio = ColorContrast.contrastRatio(
                                colors.disabledText,
                                colors.disabledFill.copy(alpha = 1f),
                            )
                            if (disabledTextRatio < textFloor - 0.01) {
                                failures += "$tag: disabledText=${"%.2f".format(disabledTextRatio)}:1 < $textFloor:1"
                            }
                        }
                    }
                }
            }
        }

        assertTrue(
            "Mac Aqua radial pie contrast failures (${failures.size}):\n" +
                failures.take(20).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun shouldShowWorldRadialPieMenuRespectsEveryViewportModeAndCaptureGuard() {
        assertTrue(
            shouldShowWorldRadialPieMenu(
                hasSelectedPick = true,
                presentation = WorldPickPresentation.RADIAL_PIE,
                isInPip = false,
                zenMode = false,
                hud2dEditLayoutMode = false,
                cameraPassthroughActive = false,
                isHidingCaptureOverlaysForSnapshot = false,
                showSnapshotPreview = false,
                capturing360 = false,
            ),
        )
        assertFalse(
            shouldShowWorldRadialPieMenu(
                hasSelectedPick = false,
                presentation = WorldPickPresentation.RADIAL_PIE,
                isInPip = false,
                zenMode = false,
                hud2dEditLayoutMode = false,
                cameraPassthroughActive = false,
                isHidingCaptureOverlaysForSnapshot = false,
                showSnapshotPreview = false,
                capturing360 = false,
            ),
        )
        assertFalse(
            shouldShowWorldRadialPieMenu(
                hasSelectedPick = true,
                presentation = WorldPickPresentation.ACTION_SHEET,
                isInPip = false,
                zenMode = false,
                hud2dEditLayoutMode = false,
                cameraPassthroughActive = false,
                isHidingCaptureOverlaysForSnapshot = false,
                showSnapshotPreview = false,
                capturing360 = false,
            ),
        )
        assertFalse(
            shouldShowWorldRadialPieMenu(
                hasSelectedPick = true,
                presentation = WorldPickPresentation.RADIAL_PIE,
                isInPip = true,
                zenMode = false,
                hud2dEditLayoutMode = false,
                cameraPassthroughActive = false,
                isHidingCaptureOverlaysForSnapshot = false,
                showSnapshotPreview = false,
                capturing360 = false,
            ),
        )
        assertFalse(
            shouldShowWorldRadialPieMenu(
                hasSelectedPick = true,
                presentation = WorldPickPresentation.RADIAL_PIE,
                isInPip = false,
                zenMode = true,
                hud2dEditLayoutMode = false,
                cameraPassthroughActive = false,
                isHidingCaptureOverlaysForSnapshot = false,
                showSnapshotPreview = false,
                capturing360 = false,
            ),
        )
        assertFalse(
            shouldShowWorldRadialPieMenu(
                hasSelectedPick = true,
                presentation = WorldPickPresentation.RADIAL_PIE,
                isInPip = false,
                zenMode = false,
                hud2dEditLayoutMode = true,
                cameraPassthroughActive = false,
                isHidingCaptureOverlaysForSnapshot = false,
                showSnapshotPreview = false,
                capturing360 = false,
            ),
        )
        assertFalse(
            shouldShowWorldRadialPieMenu(
                hasSelectedPick = true,
                presentation = WorldPickPresentation.RADIAL_PIE,
                isInPip = false,
                zenMode = false,
                hud2dEditLayoutMode = false,
                cameraPassthroughActive = true,
                isHidingCaptureOverlaysForSnapshot = false,
                showSnapshotPreview = false,
                capturing360 = false,
            ),
        )
        assertFalse(
            shouldShowWorldRadialPieMenu(
                hasSelectedPick = true,
                presentation = WorldPickPresentation.RADIAL_PIE,
                isInPip = false,
                zenMode = false,
                hud2dEditLayoutMode = false,
                cameraPassthroughActive = false,
                isHidingCaptureOverlaysForSnapshot = true,
                showSnapshotPreview = false,
                capturing360 = false,
            ),
        )
        assertFalse(
            shouldShowWorldRadialPieMenu(
                hasSelectedPick = true,
                presentation = WorldPickPresentation.RADIAL_PIE,
                isInPip = false,
                zenMode = false,
                hud2dEditLayoutMode = false,
                cameraPassthroughActive = false,
                isHidingCaptureOverlaysForSnapshot = false,
                showSnapshotPreview = true,
                capturing360 = false,
            ),
        )
        assertFalse(
            shouldShowWorldRadialPieMenu(
                hasSelectedPick = true,
                presentation = WorldPickPresentation.RADIAL_PIE,
                isInPip = false,
                zenMode = false,
                hud2dEditLayoutMode = false,
                cameraPassthroughActive = false,
                isHidingCaptureOverlaysForSnapshot = false,
                showSnapshotPreview = false,
                capturing360 = true,
            ),
        )
    }

    @Test
    fun shouldAllowWorldPickOpenRespectsEveryBlockedMode() {
        assertTrue(
            shouldAllowWorldPickOpen(
                zenMode = false,
                cameraPassthroughActive = false,
                hud2dEditLayoutMode = false,
                isHidingCaptureOverlaysForSnapshot = false,
                showSnapshotPreview = false,
                capturing360 = false,
            ),
        )
        assertFalse(
            shouldAllowWorldPickOpen(
                zenMode = true,
                cameraPassthroughActive = false,
                hud2dEditLayoutMode = false,
                isHidingCaptureOverlaysForSnapshot = false,
                showSnapshotPreview = false,
                capturing360 = false,
            ),
        )
        assertFalse(
            shouldAllowWorldPickOpen(
                zenMode = false,
                cameraPassthroughActive = true,
                hud2dEditLayoutMode = false,
                isHidingCaptureOverlaysForSnapshot = false,
                showSnapshotPreview = false,
                capturing360 = false,
            ),
        )
        assertFalse(
            shouldAllowWorldPickOpen(
                zenMode = false,
                cameraPassthroughActive = false,
                hud2dEditLayoutMode = true,
                isHidingCaptureOverlaysForSnapshot = false,
                showSnapshotPreview = false,
                capturing360 = false,
            ),
        )
        assertFalse(
            shouldAllowWorldPickOpen(
                zenMode = false,
                cameraPassthroughActive = false,
                hud2dEditLayoutMode = false,
                isHidingCaptureOverlaysForSnapshot = true,
                showSnapshotPreview = false,
                capturing360 = false,
            ),
        )
        assertFalse(
            shouldAllowWorldPickOpen(
                zenMode = false,
                cameraPassthroughActive = false,
                hud2dEditLayoutMode = false,
                isHidingCaptureOverlaysForSnapshot = false,
                showSnapshotPreview = true,
                capturing360 = false,
            ),
        )
        assertFalse(
            shouldAllowWorldPickOpen(
                zenMode = false,
                cameraPassthroughActive = false,
                hud2dEditLayoutMode = false,
                isHidingCaptureOverlaysForSnapshot = false,
                showSnapshotPreview = false,
                capturing360 = true,
            ),
        )
    }
}

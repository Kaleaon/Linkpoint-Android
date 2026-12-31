package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.OneHandedHudMode
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.LookResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM unit tests verifying scale-aware and multi-row pre-measurement fallback clearance in
 * [computeMinimapAndBannerClearance].
 */
class WorldHudMinimapClearanceFallbackTest {

    @Test
    fun defaultParametersPreserve1xSingleRow48dpFallbackBehavior() {
        val hudTopClearance = computeHudTopClearance(0.dp)
        val hudBottomClearance = 78.dp
        val (_, fallbackPadHeight) = computeMovementPadFallbackSizeDp(
            isNarrowToolbar = true,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = HUD_COMPACT_JOYSTICK_DIAMETER,
            isTabletViewport = false,
        )

        val preMeasureRightThumb = computeMinimapAndBannerClearance(
            viewportWidthDp = 360.dp,
            viewportMaxHeightDp = 800.dp,
            hudTopClearance = hudTopClearance,
            hudBottomClearance = hudBottomClearance,
            measuredBannerHeight = 0.dp,
            isCompactPhone = true,
            bannerActive = false,
            camFlyOnTrailingEdge = true,
            measuredActionClusterHeight = 0.dp,
            measuredMovementPadHeight = 0.dp,
            isNarrowActionStack = true,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = HUD_COMPACT_JOYSTICK_DIAMETER,
            zenMode = false,
            imeVisible = false,
            minimapScale = 1.0f,
            extraHorizontalInsetDp = 0.dp,
            minimapVisible = true,
            minimapPanned = false,
            anyBottomSheetExpanded = false,
            trailingDrawerClearance = 0.dp,
            effectiveOneHandedMode = OneHandedHudMode.RIGHT_THUMB,
        )

        assertEquals(
            hudBottomClearance + fallbackPadHeight + 48.dp + HUD_SLOT_VERTICAL_GUTTER + HUD_SLOT_VERTICAL_GUTTER,
            preMeasureRightThumb.bottomReservedForMinimap,
        )
    }

    @Test
    fun scaledMovementPadAndAutoHideRevealFallbackReserveScaledClearance() {
        val hudTopClearance = computeHudTopClearance(0.dp)
        val hudBottomClearance = 78.dp
        val scale140 = 1.4f

        val (_, expectedDpadFallback140) = computeMovementPadFallbackSizeDp(
            isNarrowToolbar = true,
            useDpad = true,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = HUD_COMPACT_JOYSTICK_DIAMETER,
            isTabletViewport = false,
            movementPadScale = scale140,
        )
        val dpadClearance = computeMinimapAndBannerClearance(
            viewportWidthDp = 412.dp,
            viewportMaxHeightDp = 915.dp,
            hudTopClearance = hudTopClearance,
            hudBottomClearance = hudBottomClearance,
            measuredBannerHeight = 0.dp,
            isCompactPhone = true,
            bannerActive = false,
            camFlyOnTrailingEdge = false,
            measuredActionClusterHeight = 0.dp,
            measuredMovementPadHeight = 0.dp,
            isNarrowActionStack = true,
            useDpad = true,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = HUD_COMPACT_JOYSTICK_DIAMETER,
            zenMode = false,
            imeVisible = false,
            minimapScale = 1.0f,
            extraHorizontalInsetDp = 0.dp,
            minimapVisible = true,
            minimapPanned = false,
            anyBottomSheetExpanded = false,
            trailingDrawerClearance = 0.dp,
            movementPadScale = scale140,
        )
        assertEquals(
            hudBottomClearance + expectedDpadFallback140 + HUD_SLOT_VERTICAL_GUTTER,
            dpadClearance.bottomReservedForMinimap,
        )

        val (_, expectedRevealFallback140) = computeMovementPadFallbackSizeDp(
            isNarrowToolbar = true,
            useDpad = false,
            autoHideWhenIdle = true,
            movementPadRevealed = false,
            joystickDiameterDp = HUD_COMPACT_JOYSTICK_DIAMETER,
            isTabletViewport = false,
            movementPadScale = scale140,
        )
        val autoHiddenClearance = computeMinimapAndBannerClearance(
            viewportWidthDp = 412.dp,
            viewportMaxHeightDp = 915.dp,
            hudTopClearance = hudTopClearance,
            hudBottomClearance = hudBottomClearance,
            measuredBannerHeight = 0.dp,
            isCompactPhone = true,
            bannerActive = false,
            camFlyOnTrailingEdge = false,
            measuredActionClusterHeight = 0.dp,
            measuredMovementPadHeight = 0.dp,
            isNarrowActionStack = true,
            useDpad = false,
            autoHideWhenIdle = true,
            movementPadRevealed = false,
            joystickDiameterDp = HUD_COMPACT_JOYSTICK_DIAMETER,
            zenMode = false,
            imeVisible = false,
            minimapScale = 1.0f,
            extraHorizontalInsetDp = 0.dp,
            minimapVisible = true,
            minimapPanned = false,
            anyBottomSheetExpanded = false,
            trailingDrawerClearance = 0.dp,
            movementPadScale = scale140,
        )
        assertEquals(
            hudBottomClearance + expectedRevealFallback140 + HUD_SLOT_VERTICAL_GUTTER,
            autoHiddenClearance.bottomReservedForMinimap,
        )
    }

    @Test
    fun scaledMultiRowActionStatesAndLandscapePillCollapseReserveAccurateClearance() {
        val hudTopClearance = computeHudTopClearance(0.dp)
        val hudBottomClearance = 78.dp
        val scale140 = 1.4f

        val expectedFlyingWornHeight = computeActionClusterFallbackHeightDp(
            compactActionRows = true,
            isSeated = false,
            isGroundSitting = false,
            isFlying = true,
            hasWornHud = true,
            actionClusterScale = scale140,
        )
        val flyingWornClearance = computeMinimapAndBannerClearance(
            viewportWidthDp = 412.dp,
            viewportMaxHeightDp = 915.dp,
            hudTopClearance = hudTopClearance,
            hudBottomClearance = hudBottomClearance,
            measuredBannerHeight = 0.dp,
            isCompactPhone = true,
            bannerActive = false,
            camFlyOnTrailingEdge = true,
            measuredActionClusterHeight = 0.dp,
            measuredMovementPadHeight = 0.dp,
            isNarrowActionStack = true,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = HUD_COMPACT_JOYSTICK_DIAMETER,
            zenMode = false,
            imeVisible = false,
            minimapScale = 1.0f,
            extraHorizontalInsetDp = 0.dp,
            minimapVisible = true,
            minimapPanned = false,
            anyBottomSheetExpanded = false,
            trailingDrawerClearance = 0.dp,
            actionClusterScale = scale140,
            isFlying = true,
            hasWornHud = true,
        )
        assertEquals(
            hudBottomClearance + expectedFlyingWornHeight + HUD_SLOT_VERTICAL_GUTTER,
            flyingWornClearance.bottomReservedForMinimap,
        )

        val expectedHudAdjustHeight = computeActionClusterFallbackHeightDp(
            compactActionRows = true,
            isSeated = false,
            isGroundSitting = false,
            isFlying = false,
            hasWornHud = true,
            hudAdjustActive = true,
            actionClusterScale = scale140,
        )
        val hudAdjustClearance = computeMinimapAndBannerClearance(
            viewportWidthDp = 412.dp,
            viewportMaxHeightDp = 915.dp,
            hudTopClearance = hudTopClearance,
            hudBottomClearance = hudBottomClearance,
            measuredBannerHeight = 0.dp,
            isCompactPhone = true,
            bannerActive = false,
            camFlyOnTrailingEdge = true,
            measuredActionClusterHeight = 0.dp,
            measuredMovementPadHeight = 0.dp,
            isNarrowActionStack = true,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = HUD_COMPACT_JOYSTICK_DIAMETER,
            zenMode = false,
            imeVisible = false,
            minimapScale = 1.0f,
            extraHorizontalInsetDp = 0.dp,
            minimapVisible = true,
            minimapPanned = false,
            anyBottomSheetExpanded = false,
            trailingDrawerClearance = 0.dp,
            actionClusterScale = scale140,
            hasWornHud = true,
            hudAdjustActive = true,
        )
        assertEquals(
            hudBottomClearance + expectedHudAdjustHeight + HUD_SLOT_VERTICAL_GUTTER,
            hudAdjustClearance.bottomReservedForMinimap,
        )

        val expectedPostureHeight = computeActionClusterFallbackHeightDp(
            compactActionRows = true,
            isSeated = false,
            isGroundSitting = false,
            isFlying = false,
            hasWornHud = false,
            postureExpanded = true,
            actionClusterScale = scale140,
        )
        val postureClearance = computeMinimapAndBannerClearance(
            viewportWidthDp = 412.dp,
            viewportMaxHeightDp = 915.dp,
            hudTopClearance = hudTopClearance,
            hudBottomClearance = hudBottomClearance,
            measuredBannerHeight = 0.dp,
            isCompactPhone = true,
            bannerActive = false,
            camFlyOnTrailingEdge = true,
            measuredActionClusterHeight = 0.dp,
            measuredMovementPadHeight = 0.dp,
            isNarrowActionStack = true,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = HUD_COMPACT_JOYSTICK_DIAMETER,
            zenMode = false,
            imeVisible = false,
            minimapScale = 1.0f,
            extraHorizontalInsetDp = 0.dp,
            minimapVisible = true,
            minimapPanned = false,
            anyBottomSheetExpanded = false,
            trailingDrawerClearance = 0.dp,
            actionClusterScale = scale140,
            postureExpanded = true,
        )
        assertEquals(
            hudBottomClearance + expectedPostureHeight + HUD_SLOT_VERTICAL_GUTTER,
            postureClearance.bottomReservedForMinimap,
        )

        val landscapeClearance = computeMinimapAndBannerClearance(
            viewportWidthDp = 844.dp,
            viewportMaxHeightDp = 390.dp,
            hudTopClearance = hudTopClearance,
            hudBottomClearance = hudBottomClearance,
            measuredBannerHeight = 0.dp,
            isCompactPhone = true,
            bannerActive = false,
            camFlyOnTrailingEdge = true,
            measuredActionClusterHeight = 0.dp,
            measuredMovementPadHeight = 0.dp,
            isNarrowActionStack = false,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = HUD_COMPACT_JOYSTICK_DIAMETER,
            zenMode = false,
            imeVisible = false,
            minimapScale = 1.0f,
            extraHorizontalInsetDp = 0.dp,
            minimapVisible = true,
            minimapPanned = false,
            anyBottomSheetExpanded = false,
            trailingDrawerClearance = 0.dp,
            actionClusterScale = scale140,
            isFlying = true,
            hasWornHud = true,
        )
        assertTrue(
            "Tight landscape viewport with 1.4x flying+worn-HUD action cluster must collapse minimap to a pill",
            landscapeClearance.minimapBudget.collapsedToPill,
        )
    }

    @Test
    fun rightThumbPreMeasurementUsesScaledFallbacksAndMeasuredHeightsStillWin() {
        val hudTopClearance = computeHudTopClearance(0.dp)
        val hudBottomClearance = 78.dp
        val scale140 = 1.4f

        val scaledJoystickDiameter = computeJoystickDiameter(
            viewportWidthDp = 390.dp,
            viewportHeightDp = 844.dp,
            scale = scale140,
        )
        val (_, expectedPad140) = computeMovementPadFallbackSizeDp(
            isNarrowToolbar = true,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = scaledJoystickDiameter,
            isTabletViewport = false,
            movementPadScale = scale140,
        )
        val expectedAction140 = computeActionClusterFallbackHeightDp(
            compactActionRows = true,
            isSeated = false,
            isGroundSitting = false,
            isFlying = true,
            hasWornHud = true,
            hudAdjustActive = true,
            actionClusterScale = scale140,
        )

        val rightThumbScaled = computeMinimapAndBannerClearance(
            viewportWidthDp = 390.dp,
            viewportMaxHeightDp = 844.dp,
            hudTopClearance = hudTopClearance,
            hudBottomClearance = hudBottomClearance,
            measuredBannerHeight = 0.dp,
            isCompactPhone = true,
            bannerActive = false,
            camFlyOnTrailingEdge = true,
            measuredActionClusterHeight = 0.dp,
            measuredMovementPadHeight = 0.dp,
            isNarrowActionStack = true,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = scaledJoystickDiameter,
            zenMode = false,
            imeVisible = false,
            minimapScale = 1.0f,
            extraHorizontalInsetDp = 0.dp,
            minimapVisible = true,
            minimapPanned = false,
            anyBottomSheetExpanded = false,
            trailingDrawerClearance = 0.dp,
            effectiveOneHandedMode = OneHandedHudMode.RIGHT_THUMB,
            movementPadScale = scale140,
            actionClusterScale = scale140,
            isFlying = true,
            hasWornHud = true,
            hudAdjustActive = true,
        )
        val expectedRightThumbBottom = hudBottomClearance +
            (expectedPad140 + expectedAction140 + HUD_SLOT_VERTICAL_GUTTER) +
            HUD_SLOT_VERTICAL_GUTTER
        assertEquals(
            expectedRightThumbBottom.value,
            rightThumbScaled.bottomReservedForMinimap.value,
            0.01f,
        )

        val largerMeasuredActionHeight = expectedAction140 + 40.dp
        val measuredWins = computeMinimapAndBannerClearance(
            viewportWidthDp = 412.dp,
            viewportMaxHeightDp = 915.dp,
            hudTopClearance = hudTopClearance,
            hudBottomClearance = hudBottomClearance,
            measuredBannerHeight = 0.dp,
            isCompactPhone = true,
            bannerActive = false,
            camFlyOnTrailingEdge = true,
            measuredActionClusterHeight = largerMeasuredActionHeight,
            measuredMovementPadHeight = 0.dp,
            isNarrowActionStack = true,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = HUD_COMPACT_JOYSTICK_DIAMETER,
            zenMode = false,
            imeVisible = false,
            minimapScale = 1.0f,
            extraHorizontalInsetDp = 0.dp,
            minimapVisible = true,
            minimapPanned = false,
            anyBottomSheetExpanded = false,
            trailingDrawerClearance = 0.dp,
            actionClusterScale = scale140,
            isFlying = true,
            hasWornHud = true,
            hudAdjustActive = true,
        )
        assertEquals(
            hudBottomClearance + largerMeasuredActionHeight + HUD_SLOT_VERTICAL_GUTTER,
            measuredWins.bottomReservedForMinimap,
        )
    }

    @Test
    fun bannerMinimapClearanceIncludesHorizontalInsetAndDensitySpacingAcrossViewports() {
        val hudTopClearance = computeHudTopClearance(0.dp)
        val hudBottomClearance = 78.dp
        val viewports = listOf(
            640.dp to 360.dp,
            844.dp to 390.dp,
        )
        val paddingFractions = listOf(0f, 0.04f, 0.08f, 0.14f, 0.20f, 0.30f)
        val densities = listOf(DensityProfile.STANDARD, DensityProfile.COMFORTABLE)
        val rightToolbars = listOf(0.dp, 20.dp, 56.dp)

        for ((viewportWidth, viewportHeight) in viewports) {
            for (densityProfile in densities) {
                val densityTokens = LookResolver.densityTokensFor(densityProfile)
                for (paddingFraction in paddingFractions) {
                    val extraHorizontalInset = HudOverlayLayoutSettings.DEFAULT
                        .copy(horizontalPadding = paddingFraction)
                        .overlayExtraHorizontalInsetDp
                        .dp
                    for (rightToolbarClearance in rightToolbars) {
                        val clearance = computeMinimapAndBannerClearance(
                            viewportWidthDp = viewportWidth,
                            viewportMaxHeightDp = viewportHeight,
                            hudTopClearance = hudTopClearance,
                            hudBottomClearance = hudBottomClearance,
                            measuredBannerHeight = 0.dp,
                            isCompactPhone = false,
                            bannerActive = true,
                            camFlyOnTrailingEdge = true,
                            measuredActionClusterHeight = 0.dp,
                            measuredMovementPadHeight = 0.dp,
                            isNarrowActionStack = false,
                            useDpad = false,
                            autoHideWhenIdle = false,
                            movementPadRevealed = true,
                            joystickDiameterDp = HUD_COMPACT_JOYSTICK_DIAMETER,
                            zenMode = false,
                            imeVisible = false,
                            minimapScale = 1.0f,
                            extraHorizontalInsetDp = extraHorizontalInset,
                            minimapVisible = true,
                            minimapPanned = false,
                            anyBottomSheetExpanded = false,
                            trailingDrawerClearance = 0.dp,
                            densityTokens = densityTokens,
                            sideToolbarEndClearanceDp = rightToolbarClearance,
                        )
                        val expectedMinimapEndPad = maxOf(
                            densityTokens.listSpacing + extraHorizontalInset,
                            rightToolbarClearance,
                        )
                        val expectedTrailingEndPadding = maxOf(
                            12.dp,
                            expectedMinimapEndPad + clearance.minimapBudget.widthDp + HUD_SLOT_HORIZONTAL_GUTTER,
                            rightToolbarClearance,
                        )
                        val label = "${viewportWidth}x$viewportHeight density=$densityProfile " +
                            "pad=${(paddingFraction * 100).toInt()}% rightToolbar=$rightToolbarClearance"
                        assertEquals(
                            "Top banner endPaddingDp must account for minimap inset ($label)",
                            expectedTrailingEndPadding.value,
                            clearance.topBannerLayout.endPaddingDp.value,
                            0.01f,
                        )
                        val bannerBounds = computeTopBannerBounds(
                            viewportWidthDp = viewportWidth,
                            hudTopClearance = hudTopClearance,
                            topBannerLayout = clearance.topBannerLayout,
                        )
                        val minimapBounds = computeDefaultMinimapBounds(
                            viewportWidthDp = viewportWidth,
                            viewportHeightDp = viewportHeight,
                            minimapTopClearance = clearance.minimapTopClearance,
                            minimapBudget = clearance.minimapBudget,
                            extraHorizontalInsetDp = extraHorizontalInset,
                            minimapEndPadding = densityTokens.listSpacing,
                            sideToolbarEndClearanceDp = rightToolbarClearance,
                        )
                        val horizontalGap = minimapBounds.left - bannerBounds.right
                        assertTrue(
                            "Banner must maintain >= ${HUD_SLOT_HORIZONTAL_GUTTER.value}dp gutter from minimap " +
                                "($label): gap=$horizontalGap banner=$bannerBounds minimap=$minimapBounds",
                            horizontalGap >= HUD_SLOT_HORIZONTAL_GUTTER.value - 0.01f,
                        )
                        assertFalse(
                            "Banner must not overlap minimap ($label): banner=$bannerBounds minimap=$minimapBounds",
                            bannerBounds.overlaps(minimapBounds),
                        )
                    }
                }
            }
        }
    }

    @Test
    fun bannerMinimapClearanceClampsNegativeHorizontalInsetsToDensitySpacing() {
        val hudTopClearance = computeHudTopClearance(0.dp)
        val comfortableTokens = LookResolver.densityTokensFor(DensityProfile.COMFORTABLE)

        val clearance = computeMinimapAndBannerClearance(
            viewportWidthDp = 844.dp,
            viewportMaxHeightDp = 390.dp,
            hudTopClearance = hudTopClearance,
            hudBottomClearance = 78.dp,
            measuredBannerHeight = 0.dp,
            isCompactPhone = false,
            bannerActive = true,
            camFlyOnTrailingEdge = true,
            measuredActionClusterHeight = 0.dp,
            measuredMovementPadHeight = 0.dp,
            isNarrowActionStack = false,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = HUD_COMPACT_JOYSTICK_DIAMETER,
            zenMode = false,
            imeVisible = false,
            minimapScale = 1.0f,
            extraHorizontalInsetDp = (-12).dp,
            minimapVisible = true,
            minimapPanned = false,
            anyBottomSheetExpanded = false,
            trailingDrawerClearance = 0.dp,
            densityTokens = comfortableTokens,
            sideToolbarEndClearanceDp = (-8).dp,
        )

        val expectedEndPadding = comfortableTokens.listSpacing +
            clearance.minimapBudget.widthDp +
            HUD_SLOT_HORIZONTAL_GUTTER
        assertEquals(
            expectedEndPadding.value,
            clearance.topBannerLayout.endPaddingDp.value,
            0.01f,
        )
    }

    @Test
    fun topBannerMinimapPaddingIncludesHorizontalInsetAndDensityAcrossLandscapeViewports() {
        val viewports = listOf(640.dp to 360.dp, 844.dp to 390.dp)
        val horizontalPaddingFractions = listOf(0f, 0.10f, 0.20f, 0.30f)
        val densities = listOf(DensityProfile.STANDARD, DensityProfile.COMFORTABLE)
        val rightToolbars = listOf(0.dp, 48.dp, 64.dp)
        val hudTopClearance = computeHudTopClearance(0.dp)
        val hudBottomClearance = 78.dp

        for ((viewportWidth, viewportHeight) in viewports) {
            for (paddingFraction in horizontalPaddingFractions) {
                val extraH = HudOverlayLayoutSettings(horizontalPadding = paddingFraction)
                    .overlayExtraHorizontalInsetDp.dp
                for (densityProfile in densities) {
                    val densityTokens = LookResolver.densityTokensFor(densityProfile)
                    for (sideToolbarEndClearance in rightToolbars) {
                        val clearance = computeMinimapAndBannerClearance(
                            viewportWidthDp = viewportWidth,
                            viewportMaxHeightDp = viewportHeight,
                            hudTopClearance = hudTopClearance,
                            hudBottomClearance = hudBottomClearance,
                            measuredBannerHeight = 48.dp,
                            isCompactPhone = false,
                            bannerActive = true,
                            camFlyOnTrailingEdge = true,
                            measuredActionClusterHeight = 48.dp,
                            measuredMovementPadHeight = 140.dp,
                            isNarrowActionStack = false,
                            useDpad = false,
                            autoHideWhenIdle = false,
                            movementPadRevealed = true,
                            joystickDiameterDp = HUD_COMPACT_JOYSTICK_DIAMETER,
                            zenMode = false,
                            imeVisible = false,
                            minimapScale = 1.0f,
                            extraHorizontalInsetDp = extraH,
                            minimapVisible = true,
                            minimapPanned = false,
                            anyBottomSheetExpanded = false,
                            trailingDrawerClearance = 0.dp,
                            densityTokens = densityTokens,
                            sideToolbarEndClearanceDp = sideToolbarEndClearance,
                        )
                        val expectedMinimapEndPad = maxOf(
                            densityTokens.listSpacing + extraH,
                            sideToolbarEndClearance,
                        )
                        val expectedMinimapOcclusion =
                            expectedMinimapEndPad + clearance.minimapBudget.widthDp + HUD_SLOT_HORIZONTAL_GUTTER
                        val expectedEndPadding = maxOf(12.dp, maxOf(expectedMinimapOcclusion, sideToolbarEndClearance))
                        val label =
                            "${viewportWidth.value.toInt()}x${viewportHeight.value.toInt()} " +
                                "pad=${(paddingFraction * 100).toInt()}% $densityProfile rightBar=$sideToolbarEndClearance"

                        assertEquals(
                            "topBannerLayout.endPaddingDp mismatch ($label)",
                            expectedEndPadding.value,
                            clearance.topBannerLayout.endPaddingDp.value,
                            0.01f,
                        )

                        val minimapBounds = computeDefaultMinimapBounds(
                            viewportWidthDp = viewportWidth,
                            viewportHeightDp = viewportHeight,
                            minimapTopClearance = clearance.minimapTopClearance,
                            minimapBudget = clearance.minimapBudget,
                            extraHorizontalInsetDp = extraH,
                            minimapEndPadding = densityTokens.listSpacing,
                            sideToolbarEndClearanceDp = sideToolbarEndClearance,
                        )
                        val bannerBounds = computeTopBannerBounds(
                            viewportWidthDp = viewportWidth,
                            hudTopClearance = hudTopClearance,
                            topBannerLayout = clearance.topBannerLayout,
                            measuredBannerHeight = 48.dp,
                        )

                        assertFalse(
                            "Top banner must not overlap minimap ($label): banner=$bannerBounds minimap=$minimapBounds",
                            bannerBounds.overlaps(minimapBounds),
                        )
                        val horizontalGap = minimapBounds.left - bannerBounds.right
                        assertTrue(
                            "Top banner must keep >= 8dp horizontal gutter from minimap ($label): gap=$horizontalGap",
                            horizontalGap >= HUD_SLOT_HORIZONTAL_GUTTER.value - 0.01f,
                        )
                    }
                }
            }
        }
    }

    @Test
    fun topBannerMinimapPaddingClampsNegativeHorizontalAndToolbarInsets() {
        val hudTopClearance = computeHudTopClearance(0.dp)
        val densityTokens = LookResolver.densityTokensFor(DensityProfile.COMFORTABLE)

        val clearance = computeMinimapAndBannerClearance(
            viewportWidthDp = 844.dp,
            viewportMaxHeightDp = 390.dp,
            hudTopClearance = hudTopClearance,
            hudBottomClearance = 78.dp,
            measuredBannerHeight = 48.dp,
            isCompactPhone = false,
            bannerActive = true,
            camFlyOnTrailingEdge = true,
            measuredActionClusterHeight = 48.dp,
            measuredMovementPadHeight = 140.dp,
            isNarrowActionStack = false,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = HUD_COMPACT_JOYSTICK_DIAMETER,
            zenMode = false,
            imeVisible = false,
            minimapScale = 1.0f,
            extraHorizontalInsetDp = (-12).dp,
            minimapVisible = true,
            minimapPanned = false,
            anyBottomSheetExpanded = false,
            trailingDrawerClearance = 0.dp,
            densityTokens = densityTokens,
            sideToolbarEndClearanceDp = (-20).dp,
        )
        val expectedEndPadding = densityTokens.listSpacing + clearance.minimapBudget.widthDp + HUD_SLOT_HORIZONTAL_GUTTER
        assertEquals(
            "Negative insets must not shrink minimapEndPaddingForBanner below densityTokens.listSpacing",
            expectedEndPadding.value,
            clearance.topBannerLayout.endPaddingDp.value,
            0.01f,
        )
    }
}

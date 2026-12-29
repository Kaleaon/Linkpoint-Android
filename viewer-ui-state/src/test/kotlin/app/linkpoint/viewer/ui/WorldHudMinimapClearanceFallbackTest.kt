package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.data.OneHandedHudMode
import org.junit.Assert.assertEquals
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
}

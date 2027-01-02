package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.window.layout.FoldingFeature
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dClusterPosition
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.OneHandedHudMode
import app.linkpoint.viewer.data.ThumbstickPlacement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class WorldHudCoordinatorPart3Test {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun computeHudMacroStripBoundsScalesFallbackDimensionsAndEnforcesMinimumTouchTarget() {
        // At 1.40x on a wide viewport: 380 * 1.40 = 532dp wide, 48 * 1.40 + 8 * 1.40 = 78.4dp tall.
        val wideScaledBounds = computeHudMacroStripBounds(
            viewportWidthDp = 1024.dp,
            viewportHeightDp = 768.dp,
            bottomPaddingDp = 142.dp,
            macroStripScale = 1.40f,
        )
        assertEquals(532f, wideScaledBounds.width, 0.01f)
        assertEquals(78.4f, wideScaledBounds.height, 0.01f)
        assertEquals(768f - 142f, wideScaledBounds.bottom, 0.01f)

        // At 1.40x on a narrow phone viewport: width clamps to available width (412 - 24 = 388dp).
        val narrowScaledBounds = computeHudMacroStripBounds(
            viewportWidthDp = 412.dp,
            viewportHeightDp = 892.dp,
            bottomPaddingDp = 142.dp,
            macroStripScale = 1.40f,
        )
        assertEquals(388f, narrowScaledBounds.width, 0.01f)
        assertEquals(78.4f, narrowScaledBounds.height, 0.01f)

        // At 0.75x: width scales to 285dp, height enforces 48dp button minimum + 6dp row padding = 54dp.
        val compactScaledBounds = computeHudMacroStripBounds(
            viewportWidthDp = 1024.dp,
            viewportHeightDp = 768.dp,
            bottomPaddingDp = 142.dp,
            macroStripScale = 0.75f,
        )
        assertEquals(285f, compactScaledBounds.width, 0.01f)
        assertEquals(54f, compactScaledBounds.height, 0.01f)

        // Out-of-range scales clamp to [0.75f, 1.40f].
        val clampedHigh = computeHudMacroStripBounds(
            viewportWidthDp = 1024.dp,
            viewportHeightDp = 768.dp,
            bottomPaddingDp = 142.dp,
            macroStripScale = 2.0f,
        )
        assertEquals(532f, clampedHigh.width, 0.01f)
        assertEquals(78.4f, clampedHigh.height, 0.01f)

        val clampedLow = computeHudMacroStripBounds(
            viewportWidthDp = 1024.dp,
            viewportHeightDp = 768.dp,
            bottomPaddingDp = 142.dp,
            macroStripScale = 0.25f,
        )
        assertEquals(285f, clampedLow.width, 0.01f)
        assertEquals(54f, clampedLow.height, 0.01f)
    }

    @Test
    fun oneHandedMinimapClearanceReservesStackedThumbDockAndOmitsTopBannerOffset() {
        val viewports = listOf(360.dp to 800.dp, 390.dp to 844.dp, 412.dp to 915.dp)
        val scales = listOf(0.75f, 1.0f, 1.40f)
        val hudTopClearance = computeHudTopClearance(0.dp)
        val hudBottomClearance = 78.dp

        for ((widthDp, heightDp) in viewports) {
            for (scale in scales) {
                val joystickDiameter = computeJoystickDiameter(
                    viewportWidthDp = widthDp,
                    viewportHeightDp = heightDp,
                    scale = scale,
                )
                val measuredMovementPadHeight = (152f * scale).dp
                val measuredActionClusterHeight = (102f * scale).dp
                val stackedRightDockHeight = measuredMovementPadHeight + measuredActionClusterHeight + HUD_SLOT_VERTICAL_GUTTER
                val rightThumbClearance = computeMinimapAndBannerClearance(
                    viewportWidthDp = widthDp,
                    viewportMaxHeightDp = heightDp,
                    hudTopClearance = hudTopClearance,
                    hudBottomClearance = hudBottomClearance,
                    measuredBannerHeight = 64.dp,
                    isCompactPhone = true,
                    bannerActive = false,
                    camFlyOnTrailingEdge = true,
                    measuredActionClusterHeight = measuredActionClusterHeight,
                    measuredMovementPadHeight = measuredMovementPadHeight,
                    isNarrowActionStack = true,
                    useDpad = false,
                    autoHideWhenIdle = false,
                    movementPadRevealed = true,
                    joystickDiameterDp = joystickDiameter,
                    zenMode = false,
                    imeVisible = false,
                    minimapScale = scale,
                    extraHorizontalInsetDp = 0.dp,
                    minimapVisible = true,
                    minimapPanned = false,
                    anyBottomSheetExpanded = false,
                    trailingDrawerClearance = 0.dp,
                    effectiveOneHandedMode = OneHandedHudMode.RIGHT_THUMB,
                )

                val label = "${widthDp.value.toInt()}x${heightDp.value.toInt()} scale=$scale"
                assertEquals(
                    "One-handed mode must not add top-banner offset to minimapTopClearance ($label)",
                    hudTopClearance,
                    rightThumbClearance.minimapTopClearance,
                )
                assertTrue(
                    "RIGHT_THUMB bottomReservedForMinimap (${rightThumbClearance.bottomReservedForMinimap}) must clear stacked dock ($stackedRightDockHeight) + gutter ($label)",
                    rightThumbClearance.bottomReservedForMinimap >= hudBottomClearance + stackedRightDockHeight + HUD_SLOT_VERTICAL_GUTTER,
                )
                val minimapBottomDp = rightThumbClearance.minimapTopClearance + rightThumbClearance.minimapBudget.totalHeightDp
                val thumbStackTopDp = heightDp - hudBottomClearance - stackedRightDockHeight
                assertTrue(
                    "Minimap bottom ($minimapBottomDp) must not overlap RIGHT_THUMB stack top ($thumbStackTopDp) ($label)",
                    minimapBottomDp <= thumbStackTopDp - HUD_SLOT_VERTICAL_GUTTER,
                )
            }
        }

        // Pre-measurement fallback (0dp measured) in RIGHT_THUMB mode still reserves fallback movement pad + 48dp action + gutter.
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
    fun computeMinimapAndBannerClearanceUsesScaleAwareAndMultiRowFallbacksPreMeasurement() {
        val hudTopClearance = computeHudTopClearance(0.dp)
        val hudBottomClearance = 78.dp
        val scale140 = 1.4f

        // 1. 1.4x scaled movement pad on trailing edge (D-pad, joystick, and auto-hidden reveal button).
        val (_, expectedDpadFallback140) = computeMovementPadFallbackSizeDp(
            isNarrowToolbar = true,
            useDpad = true,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = HUD_COMPACT_JOYSTICK_DIAMETER,
            isTabletViewport = false,
            movementPadScale = scale140,
        )
        val dpadScaledClearance = computeMinimapAndBannerClearance(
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
            dpadScaledClearance.bottomReservedForMinimap,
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
        val autoHiddenScaledClearance = computeMinimapAndBannerClearance(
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
            autoHiddenScaledClearance.bottomReservedForMinimap,
        )

        // 2. 1.4x scaled action cluster on trailing edge with multi-row flying + worn HUD state.
        val expectedFlyingWornActionHeight = computeActionClusterFallbackHeightDp(
            compactActionRows = true,
            isSeated = false,
            isGroundSitting = false,
            isFlying = true,
            hasWornHud = true,
            hudAdjustActive = false,
            postureExpanded = false,
            actionClusterScale = scale140,
        )
        assertTrue(
            "Multi-row scaled action fallback ($expectedFlyingWornActionHeight) must exceed legacy 48.dp",
            expectedFlyingWornActionHeight > 48.dp,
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
            hudBottomClearance + expectedFlyingWornActionHeight + HUD_SLOT_VERTICAL_GUTTER,
            flyingWornClearance.bottomReservedForMinimap,
        )

        // 3. hudAdjustActive + worn HUD on narrow stack adds extra pan/adjust rows.
        val expectedHudAdjustActionHeight = computeActionClusterFallbackHeightDp(
            compactActionRows = true,
            isSeated = false,
            isGroundSitting = false,
            isFlying = false,
            hasWornHud = true,
            hudAdjustActive = true,
            postureExpanded = false,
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
            hudBottomClearance + expectedHudAdjustActionHeight + HUD_SLOT_VERTICAL_GUTTER,
            hudAdjustClearance.bottomReservedForMinimap,
        )

        // 4. postureExpanded adds vertical/sit rows when provided.
        val expectedPostureHeight = computeActionClusterFallbackHeightDp(
            compactActionRows = true,
            isSeated = false,
            isGroundSitting = false,
            isFlying = false,
            hasWornHud = false,
            hudAdjustActive = false,
            postureExpanded = true,
            actionClusterScale = scale140,
        )
        val postureExpandedClearance = computeMinimapAndBannerClearance(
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
            postureExpandedClearance.bottomReservedForMinimap,
        )

        // 5. Landscape phone collapses minimap to a pill when scaled multi-row action cluster leaves tight vertical room.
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
        val expectedLandscapeActionHeight = computeActionClusterFallbackHeightDp(
            compactActionRows = false,
            isSeated = false,
            isGroundSitting = false,
            isFlying = true,
            hasWornHud = true,
            actionClusterScale = scale140,
        )
        assertEquals(
            hudBottomClearance + expectedLandscapeActionHeight + HUD_SLOT_VERTICAL_GUTTER,
            landscapeClearance.bottomReservedForMinimap,
        )
        assertTrue(
            "Tight landscape viewport with 1.4x flying+worn-HUD action cluster must collapse minimap to a pill",
            landscapeClearance.minimapBudget.collapsedToPill,
        )

        // 6. OneHandedHudMode.RIGHT_THUMB at 0dp measured heights reserves both scaled pad + scaled multi-row action cluster.
        val scaledJoystickDiameter = computeJoystickDiameter(
            viewportWidthDp = 390.dp,
            viewportHeightDp = 844.dp,
            scale = scale140,
        )
        val (_, expectedRightThumbPad140) = computeMovementPadFallbackSizeDp(
            isNarrowToolbar = true,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = scaledJoystickDiameter,
            isTabletViewport = false,
            movementPadScale = scale140,
        )
        val expectedRightThumbAction140 = computeActionClusterFallbackHeightDp(
            compactActionRows = true,
            isSeated = false,
            isGroundSitting = false,
            isFlying = true,
            hasWornHud = true,
            hudAdjustActive = true,
            actionClusterScale = scale140,
        )
        val rightThumbScaledPreMeasure = computeMinimapAndBannerClearance(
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
            (expectedRightThumbPad140 + expectedRightThumbAction140 + HUD_SLOT_VERTICAL_GUTTER) +
            HUD_SLOT_VERTICAL_GUTTER
        assertEquals(
            expectedRightThumbBottom.value,
            rightThumbScaledPreMeasure.bottomReservedForMinimap.value,
            0.01f,
        )
        val rightThumbMinimapBottom =
            rightThumbScaledPreMeasure.minimapTopClearance + rightThumbScaledPreMeasure.minimapBudget.totalHeightDp
        val rightThumbStackTop =
            844.dp - hudBottomClearance - expectedRightThumbPad140 - expectedRightThumbAction140 - HUD_SLOT_VERTICAL_GUTTER
        assertTrue(
            "Pre-measurement RIGHT_THUMB minimap ($rightThumbMinimapBottom) must clear scaled thumb stack top ($rightThumbStackTop)",
            rightThumbMinimapBottom <= rightThumbStackTop - HUD_SLOT_VERTICAL_GUTTER ||
                rightThumbScaledPreMeasure.minimapBudget.collapsedToPill,
        )

        // 7. Measured post-layout height still wins via maxOf when larger than scaled fallback.
        val largerMeasuredActionHeight = expectedFlyingWornActionHeight + 40.dp
        val measuredWinsClearance = computeMinimapAndBannerClearance(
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
        )
        assertEquals(
            hudBottomClearance + largerMeasuredActionHeight + HUD_SLOT_VERTICAL_GUTTER,
            measuredWinsClearance.bottomReservedForMinimap,
        )
    }

    @Test
    fun oneHandedDockedBottomCenterBandClearsStackedThumbDockAndUtilityRailAcrossPhones() {
        val viewports = listOf(360.dp to 800.dp, 390.dp to 844.dp, 412.dp to 915.dp)
        val hudBottomClearance = 78.dp
        val customTopPositions = HudOverlayLayoutSettings.DEFAULT.copy(
            clusterPositions = mapOf(
                Hud2dClusterId.MOVEMENT_PAD to Hud2dClusterPosition(0.1f, 0.1f),
                Hud2dClusterId.ACTION_CLUSTER to Hud2dClusterPosition(0.9f, 0.1f),
            ),
        )

        for ((widthDp, heightDp) in viewports) {
            for (mode in listOf(OneHandedHudMode.LEFT_THUMB, OneHandedHudMode.RIGHT_THUMB)) {
                val label = "${widthDp.value.toInt()}x${heightDp.value.toInt()} $mode"
                val layout = customTopPositions.withOneHandedMode(mode)

                // Utility rail taller than stacked thumb dock (272dp vs 152 + 102 + 8 = 262dp) -> clears utility rail.
                val utilityRailTall = resolveDockedBottomCenterBandBottomPadding(
                    showMovementPad = true,
                    showActionCluster = true,
                    hudOverlayLayout = layout,
                    isNarrowActionStack = true,
                    useDpad = false,
                    autoHideWhenIdle = false,
                    movementPadRevealed = true,
                    joystickDiameter = HUD_COMPACT_JOYSTICK_DIAMETER,
                    viewportWidthDp = widthDp,
                    viewportHeightDp = heightDp,
                    isCompactPhone = true,
                    imeVisible = false,
                    isSeated = true,
                    isGroundSitting = false,
                    isFlying = false,
                    hasWornHud = false,
                    hudAdjustActive = false,
                    actionChipMinHeight = 48.dp,
                    hudBottomClearance = hudBottomClearance,
                    measuredMovementPadWidth = 96.dp,
                    measuredMovementPadHeight = 152.dp,
                    measuredActionClusterWidth = 104.dp,
                    measuredActionClusterHeight = 102.dp,
                    extraHudPadH = 0.dp,
                    trailingDrawerClearance = 0.dp,
                    isOneHandedActive = true,
                    measuredUtilityRailHeight = 272.dp,
                )
                assertEquals(
                    "Bottom-center band must clear utility rail ($label)",
                    hudBottomClearance + 272.dp + HUD_SLOT_VERTICAL_GUTTER,
                    utilityRailTall,
                )

                // Stacked thumb dock taller than utility rail (210 + 140 + 8 = 358dp vs 272dp) -> clears stacked thumb dock.
                val stackTall = resolveDockedBottomCenterBandBottomPadding(
                    showMovementPad = true,
                    showActionCluster = true,
                    hudOverlayLayout = layout,
                    isNarrowActionStack = true,
                    useDpad = false,
                    autoHideWhenIdle = false,
                    movementPadRevealed = true,
                    joystickDiameter = HUD_COMPACT_JOYSTICK_DIAMETER,
                    viewportWidthDp = widthDp,
                    viewportHeightDp = heightDp,
                    isCompactPhone = true,
                    imeVisible = false,
                    isSeated = true,
                    isGroundSitting = false,
                    isFlying = false,
                    hasWornHud = false,
                    hudAdjustActive = false,
                    actionChipMinHeight = 48.dp,
                    hudBottomClearance = hudBottomClearance,
                    measuredMovementPadWidth = 120.dp,
                    measuredMovementPadHeight = 210.dp,
                    measuredActionClusterWidth = 128.dp,
                    measuredActionClusterHeight = 140.dp,
                    extraHudPadH = 0.dp,
                    trailingDrawerClearance = 0.dp,
                    isOneHandedActive = true,
                    measuredUtilityRailHeight = 272.dp,
                )
                assertEquals(
                    "Bottom-center band must clear stacked movement pad + action cluster ($label)",
                    hudBottomClearance + 210.dp + 140.dp + HUD_SLOT_VERTICAL_GUTTER + HUD_SLOT_VERTICAL_GUTTER,
                    stackTall,
                )

                // IME open collapses bottom-center band to hudBottomClearance (thumb stack & utility rail hidden).
                val imeOpen = resolveDockedBottomCenterBandBottomPadding(
                    showMovementPad = true,
                    showActionCluster = true,
                    hudOverlayLayout = layout,
                    isNarrowActionStack = true,
                    useDpad = false,
                    autoHideWhenIdle = false,
                    movementPadRevealed = true,
                    joystickDiameter = HUD_COMPACT_JOYSTICK_DIAMETER,
                    viewportWidthDp = widthDp,
                    viewportHeightDp = heightDp,
                    isCompactPhone = true,
                    imeVisible = true,
                    isSeated = true,
                    isGroundSitting = false,
                    isFlying = false,
                    hasWornHud = false,
                    hudAdjustActive = false,
                    actionChipMinHeight = 48.dp,
                    hudBottomClearance = hudBottomClearance,
                    measuredMovementPadWidth = 96.dp,
                    measuredMovementPadHeight = 152.dp,
                    measuredActionClusterWidth = 104.dp,
                    measuredActionClusterHeight = 102.dp,
                    extraHudPadH = 0.dp,
                    trailingDrawerClearance = 0.dp,
                    isOneHandedActive = true,
                    measuredUtilityRailHeight = 272.dp,
                )
                assertEquals(
                    "IME visible must collapse bottom-center band to hudBottomClearance ($label)",
                    hudBottomClearance,
                    imeOpen,
                )
            }
        }
    }

    @Test
    fun computeTopBannerBoundsUsesMinHeightFloorAndSolverClearsEditBannerObstacle() {
        val viewportW = 360f
        val viewportH = 740f
        val hudTopClearance = 64f
        val bannerLayout = computeTopBannerSlotLayout(
            viewportWidthDp = viewportW.dp,
            minimapVisible = true,
            minimapWidthDp = 120.dp,
        )

        // Before first measurement (0dp), height must floor at HUD_MIN_TOP_BANNER_HEIGHT.
        val unmeasuredBounds = WorldHudSlotLayout.computeTopBannerBounds(
            viewportWidthDp = viewportW,
            viewportHeightDp = viewportH,
            hudTopClearanceDp = hudTopClearance,
            topBannerLayout = bannerLayout,
            measuredBannerHeightDp = 0f,
        )
        assertEquals(hudTopClearance, unmeasuredBounds.top, 1e-3f)
        assertEquals(hudTopClearance + HUD_MIN_TOP_BANNER_HEIGHT.value, unmeasuredBounds.bottom, 1e-3f)

        // Measured banner height larger than floor is preserved.
        val measuredBounds = WorldHudSlotLayout.computeTopBannerBounds(
            viewportWidthDp = viewportW,
            viewportHeightDp = viewportH,
            hudTopClearanceDp = hudTopClearance,
            topBannerLayout = bannerLayout,
            measuredBannerHeightDp = 72f,
        )
        assertEquals(hudTopClearance + 72f, measuredBounds.bottom, 1e-3f)

        // During Edit Mode, a cluster targeting top-center must not overlap the banner obstacle.
        val resolved = WorldHudSlotLayout.solve2dClusterLayout(
            viewportWidthDp = viewportW,
            viewportHeightDp = viewportH,
            clusters = listOf(
                WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                    clusterId = Hud2dClusterId.MINIMAP,
                    widthDp = 120f,
                    heightDp = 100f,
                    customPosition = Hud2dClusterPosition(0.5f, 1f / HudOverlayLayoutSettings.DEFAULT_GRID_ROWS),
                ),
            ),
            fixedObstacles = listOf(measuredBounds),
        )
        val minimapRect = resolved.getValue(Hud2dClusterId.MINIMAP).bounds
        assertFalse(
            "Solved cluster ($minimapRect) must clear active top-center banner obstacle ($measuredBounds)",
            minimapRect.overlaps(measuredBounds),
        )
    }

    @Test
    fun oneHandedBannerPaddingClampsInsideViewportAndUtilityRailHidesOnIme() {
        assertTrue(shouldShowOneHandedUtilityRail(isOneHandedActive = true, imeVisible = false))
        assertFalse(shouldShowOneHandedUtilityRail(isOneHandedActive = true, imeVisible = true))
        assertFalse(shouldShowOneHandedUtilityRail(isOneHandedActive = false, imeVisible = false))
        assertFalse(shouldShowOneHandedUtilityRail(isOneHandedActive = false, imeVisible = true))

        val viewports = listOf(360.dp to 800.dp, 390.dp to 844.dp, 412.dp to 915.dp)
        val hudTopClearance = computeHudTopClearance(0.dp)
        val hudBottomClearance = 82.dp

        for ((widthDp, heightDp) in viewports) {
            val label = "${widthDp.value.toInt()}x${heightDp.value.toInt()}"
            val maxAllowed = (heightDp - hudTopClearance - HUD_MIN_TOP_BANNER_HEIGHT - HUD_SLOT_VERTICAL_GUTTER)
                .coerceAtLeast(hudBottomClearance)

            // Normal 1.0x one-handed stack sits cleanly above utility rail/thumb dock without clamping.
            val normalPadding = computeOneHandedThumbDockBannerBottomPadding(
                maxHeightDp = heightDp,
                hudTopClearance = hudTopClearance,
                hudBottomClearance = hudBottomClearance,
                measuredMovementPadHeight = 152.dp,
                measuredActionClusterHeight = 102.dp,
                measuredUtilityRailHeight = 272.dp,
                zenMode = false,
                imeVisible = false,
            )
            assertEquals(
                "Normal 1.0x banner padding must clear utility rail ($label)",
                hudBottomClearance + 272.dp + HUD_SLOT_VERTICAL_GUTTER,
                normalPadding,
            )
            assertTrue("Normal banner padding must remain inside viewport ($label)", normalPadding <= maxAllowed)

            // Extreme 1.40x scale (tall D-pad + multi-row action cluster) clamps inside viewport so banner never clips.
            val scaledPadding = computeOneHandedThumbDockBannerBottomPadding(
                maxHeightDp = heightDp,
                hudTopClearance = hudTopClearance,
                hudBottomClearance = hudBottomClearance,
                measuredMovementPadHeight = 420.dp,
                measuredActionClusterHeight = 420.dp,
                measuredUtilityRailHeight = 380.dp,
                zenMode = false,
                imeVisible = false,
            )
            assertEquals(
                "1.40x scaled banner padding must clamp to maxAllowed ($label)",
                maxAllowed,
                scaledPadding,
            )
            val bannerTopDp = heightDp - scaledPadding - HUD_MIN_TOP_BANNER_HEIGHT
            assertTrue(
                "Clamped banner top ($bannerTopDp) must stay below hudTopClearance ($hudTopClearance) ($label)",
                bannerTopDp >= hudTopClearance + HUD_SLOT_VERTICAL_GUTTER,
            )

            // IME visible collapses banner padding directly to hudBottomClearance.
            val imePadding = computeOneHandedThumbDockBannerBottomPadding(
                maxHeightDp = 420.dp,
                hudTopClearance = hudTopClearance,
                hudBottomClearance = hudBottomClearance,
                measuredMovementPadHeight = 210.dp,
                measuredActionClusterHeight = 140.dp,
                measuredUtilityRailHeight = 272.dp,
                zenMode = false,
                imeVisible = true,
            )
            assertEquals(
                "IME visible must collapse one-handed banner padding to hudBottomClearance ($label)",
                hudBottomClearance,
                imePadding,
            )
        }
    }

    @Test
    fun desktopCameraHudMinimapClearancePreventsOverlapAcrossDesktopViewportsAndScales() {
        val viewports = listOf(840.dp to 480.dp, 1024.dp to 600.dp, 1280.dp to 720.dp)
        val minimapConfigs = listOf(
            Triple("standard", 1.0f, false),
            Triple("panned", 1.0f, true),
            Triple("scaled_1_4x", 1.40f, false),
            Triple("panned_scaled_1_4x", 1.40f, true),
        )
        val hudTopClearance = computeHudTopClearance(0.dp)
        val hudBottomClearance = computeHudBottomClearance(0.dp, bottomColumnVisible = true)

        for ((width, height) in viewports) {
            for ((configName, scale, panned) in minimapConfigs) {
                val clearance = computeMinimapAndBannerClearance(
                    viewportWidthDp = width,
                    viewportMaxHeightDp = height,
                    hudTopClearance = hudTopClearance,
                    hudBottomClearance = hudBottomClearance,
                    measuredBannerHeight = 0.dp,
                    isCompactPhone = false,
                    bannerActive = false,
                    camFlyOnTrailingEdge = true,
                    measuredActionClusterHeight = 48.dp,
                    measuredMovementPadHeight = 192.dp,
                    isNarrowActionStack = false,
                    useDpad = false,
                    autoHideWhenIdle = false,
                    movementPadRevealed = true,
                    joystickDiameterDp = 136.dp,
                    zenMode = false,
                    imeVisible = false,
                    minimapScale = scale,
                    extraHorizontalInsetDp = 0.dp,
                    minimapVisible = true,
                    minimapPanned = panned,
                    anyBottomSheetExpanded = false,
                    trailingDrawerClearance = 0.dp,
                    desktopCameraHudVisible = true,
                    measuredDesktopCameraHudHeight = DESKTOP_CAMERA_HUD_DEFAULT_HEIGHT,
                )
                val minimapRect = computeDefaultMinimapBounds(
                    viewportWidthDp = width,
                    viewportHeightDp = height,
                    minimapTopClearance = clearance.minimapTopClearance,
                    minimapBudget = clearance.minimapBudget,
                )
                val placement = computeDesktopCameraHudPlacement(
                    viewportWidthDp = width,
                    viewportHeightDp = height,
                    hudTopClearance = hudTopClearance,
                    hudBottomClearance = hudBottomClearance,
                    measuredBottomEndClusterHeight = 48.dp,
                    fallbackBottomEndClusterHeight = 48.dp,
                    measuredBottomEndClusterWidth = 174.dp,
                    fallbackBottomEndClusterWidth = 174.dp,
                    minimapBounds = minimapRect,
                )
                val panelRect = placement.panelBounds(viewportWidthDp = width, viewportHeightDp = height)
                val label = "${width.value.toInt()}x${height.value.toInt()} $configName"

                assertFalse(
                    "DesktopCameraHud must not overlap WorldMinimapHud ($label): panel=$panelRect minimap=$minimapRect",
                    panelRect.overlaps(minimapRect),
                )
                val verticalGap = minimapRect.verticalGapTo(panelRect)
                assertTrue(
                    "WorldMinimapHud bottom must stay >= 8dp above DesktopCameraHud top ($label): gap=$verticalGap collapsed=${clearance.minimapBudget.collapsedToPill}",
                    verticalGap >= HUD_SLOT_VERTICAL_GUTTER.value - 0.01f,
                )
                if (clearance.minimapBudget.collapsedToPill) {
                    assertEquals(HUD_MINIMAP_COLLAPSED_PILL_HEIGHT, clearance.minimapBudget.totalHeightDp)
                }
            }
        }
    }

    @Test
    fun desktopCameraHudRightHandedStartwardShiftClearsMinimapBannerAndMovementPadOn840x480() {
        val width = 840.dp
        val height = 480.dp
        val hudTopClearance = computeHudTopClearance(0.dp)
        val hudBottomClearance = computeHudBottomClearance(0.dp, bottomColumnVisible = true)
        val bottom = WorldHudSlotLayout.solveBottomSlots(
            viewportWidthDp = width.value,
            viewportHeightDp = height.value,
            placement = ThumbstickPlacement.RIGHT,
        )
        val movementPadBounds = bottom.movementPadBounds
        val chatBarBounds = requireNotNull(bottom.chatBarBounds)
        val bannerHeight = 56.dp

        val clearance = computeMinimapAndBannerClearance(
            viewportWidthDp = width,
            viewportMaxHeightDp = height,
            hudTopClearance = hudTopClearance,
            hudBottomClearance = hudBottomClearance,
            measuredBannerHeight = bannerHeight,
            isCompactPhone = false,
            bannerActive = true,
            camFlyOnTrailingEdge = false,
            measuredActionClusterHeight = bottom.actionClusterBounds.height.dp,
            measuredMovementPadHeight = movementPadBounds.height.dp,
            isNarrowActionStack = false,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = bottom.joystickDiameterDp.dp,
            zenMode = false,
            imeVisible = false,
            minimapScale = 1.0f,
            extraHorizontalInsetDp = 0.dp,
            minimapVisible = true,
            minimapPanned = false,
            anyBottomSheetExpanded = false,
            trailingDrawerClearance = 0.dp,
            desktopCameraHudVisible = true,
            measuredDesktopCameraHudHeight = DESKTOP_CAMERA_HUD_DEFAULT_HEIGHT,
        )
        val minimapRect = computeDefaultMinimapBounds(
            viewportWidthDp = width,
            viewportHeightDp = height,
            minimapTopClearance = clearance.minimapTopClearance,
            minimapBudget = clearance.minimapBudget,
        )
        val bannerRect = computeTopBannerBounds(
            viewportWidthDp = width,
            hudTopClearance = hudTopClearance,
            topBannerLayout = clearance.topBannerLayout,
            measuredBannerHeight = bannerHeight,
        )
        val placement = computeDesktopCameraHudPlacement(
            viewportWidthDp = width,
            viewportHeightDp = height,
            hudTopClearance = hudTopClearance,
            hudBottomClearance = hudBottomClearance,
            measuredBottomEndClusterHeight = movementPadBounds.height.dp,
            fallbackBottomEndClusterHeight = movementPadBounds.height.dp,
            measuredBottomEndClusterWidth = movementPadBounds.width.dp,
            fallbackBottomEndClusterWidth = movementPadBounds.width.dp,
            minimapBounds = minimapRect,
            topBannerBounds = bannerRect,
        )
        val panelRect = placement.panelBounds(viewportWidthDp = width, viewportHeightDp = height)

        assertFalse("Panel must not overlap minimap: panel=$panelRect minimap=$minimapRect", panelRect.overlaps(minimapRect))
        assertFalse("Panel must not overlap top banner: panel=$panelRect banner=$bannerRect", panelRect.overlaps(bannerRect))
        assertFalse("Panel must not overlap movement pad: panel=$panelRect pad=$movementPadBounds", panelRect.overlaps(movementPadBounds))
        assertFalse("Panel must not overlap chat bar: panel=$panelRect chat=$chatBarBounds", panelRect.overlaps(chatBarBounds))
        assertTrue("Panel must remain below hudTopClearance: top=${panelRect.top}", panelRect.top >= hudTopClearance.value - 0.01f)
    }

    @Test
    fun desktopCameraHudAdaptsToMovedBottomEndClusterAndMeasuredFontScaleDimensions() {
        val hudTopClearance = computeHudTopClearance(0.dp)
        val hudBottomClearance = computeHudBottomClearance(0.dp, bottomColumnVisible = true)

        // Moving ACTION_CLUSTER or MOVEMENT_PAD away from the bottom-end cell drops DesktopCameraHud
        // cleanly above DesktopCameraHudTaskbarToggle with no floating gap.
        assertTrue(isBottomClusterInBottomEndCorner(null))
        assertTrue(isBottomClusterInBottomEndCorner(Hud2dClusterPosition(1f, 1f)))
        assertFalse(isBottomClusterInBottomEndCorner(Hud2dClusterPosition(0f, 1f)))
        assertFalse(isBottomClusterInBottomEndCorner(Hud2dClusterPosition(1f, 0.5f)))

        val movedAway = isBottomClusterInBottomEndCorner(Hud2dClusterPosition(0.5f, 0.25f))
        val droppedPlacement = computeDesktopCameraHudPlacement(
            viewportWidthDp = 1024.dp,
            viewportHeightDp = 600.dp,
            hudTopClearance = hudTopClearance,
            hudBottomClearance = hudBottomClearance,
            bottomEndClusterVisible = movedAway,
            measuredBottomEndClusterHeight = 192.dp,
            fallbackBottomEndClusterHeight = 192.dp,
        )
        val expectedAboveTaskbar = 6.dp + DESKTOP_TASKBAR_HEIGHT + HUD_SLOT_VERTICAL_GUTTER
        assertEquals(expectedAboveTaskbar, droppedPlacement.panelBottomPaddingDp)

        // Larger fontScale measured height (216dp) reserves extra minimap clearance vs default 172dp.
        val defaultClearance = computeMinimapAndBannerClearance(
            viewportWidthDp = 1024.dp,
            viewportMaxHeightDp = 600.dp,
            hudTopClearance = hudTopClearance,
            hudBottomClearance = hudBottomClearance,
            measuredBannerHeight = 0.dp,
            isCompactPhone = false,
            bannerActive = false,
            camFlyOnTrailingEdge = true,
            measuredActionClusterHeight = 48.dp,
            measuredMovementPadHeight = 192.dp,
            isNarrowActionStack = false,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = 136.dp,
            zenMode = false,
            imeVisible = false,
            minimapScale = 1.0f,
            extraHorizontalInsetDp = 0.dp,
            minimapVisible = true,
            minimapPanned = false,
            anyBottomSheetExpanded = false,
            trailingDrawerClearance = 0.dp,
            desktopCameraHudVisible = true,
            measuredDesktopCameraHudHeight = 0.dp,
        )
        val largeFontClearance = computeMinimapAndBannerClearance(
            viewportWidthDp = 1024.dp,
            viewportMaxHeightDp = 600.dp,
            hudTopClearance = hudTopClearance,
            hudBottomClearance = hudBottomClearance,
            measuredBannerHeight = 0.dp,
            isCompactPhone = false,
            bannerActive = false,
            camFlyOnTrailingEdge = true,
            measuredActionClusterHeight = 48.dp,
            measuredMovementPadHeight = 192.dp,
            isNarrowActionStack = false,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = 136.dp,
            zenMode = false,
            imeVisible = false,
            minimapScale = 1.0f,
            extraHorizontalInsetDp = 0.dp,
            minimapVisible = true,
            minimapPanned = false,
            anyBottomSheetExpanded = false,
            trailingDrawerClearance = 0.dp,
            desktopCameraHudVisible = true,
            measuredDesktopCameraHudHeight = 216.dp,
        )
        assertEquals(
            44.dp,
            largeFontClearance.bottomReservedForMinimap - defaultClearance.bottomReservedForMinimap,
        )
        assertTrue(
            "Larger measured DesktopCameraHud height must collapse minimap to pill on 1024x600dp",
            largeFontClearance.minimapBudget.collapsedToPill,
        )
    }

    @Test
    fun solve2dClusterLayoutDoesNotShiftUpperLeftCustomClusterWhenPerfLagIsOmitted() {
        val viewportW = 360f
        val viewportH = 740f
        val topEssentialsObstacle = WorldHudSlotLayout.computeDefaultClusterBounds(
            clusterId = Hud2dClusterId.TOP_ESSENTIALS,
            viewportWidthDp = viewportW,
            viewportHeightDp = viewportH,
            clusterWidthDp = 210f,
            clusterHeightDp = 48f,
            topStartEndPaddingDp = 72f,
        )
        val targetPos = Hud2dClusterPosition(0f, 1f / HudOverlayLayoutSettings.DEFAULT_GRID_ROWS)
        val safeArea = WorldHudSlotLayout.compute2dSafeArea(viewportW, viewportH)
        val idealRect = WorldHudSlotLayout.resolveClusterBounds(
            position = targetPos,
            clusterWidthDp = 132f,
            clusterHeightDp = 96f,
            safeArea = safeArea,
        )

        // Without a phantom PERF_LAG obstacle, MINIMAP stays right at its requested upper-left slot below TOP_ESSENTIALS.
        val resolved = WorldHudSlotLayout.solve2dClusterLayout(
            viewportWidthDp = viewportW,
            viewportHeightDp = viewportH,
            clusters = listOf(
                WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                    clusterId = Hud2dClusterId.MINIMAP,
                    widthDp = 132f,
                    heightDp = 96f,
                    customPosition = targetPos,
                ),
            ),
            fixedObstacles = listOf(topEssentialsObstacle),
        )
        val minimapRect = resolved.getValue(Hud2dClusterId.MINIMAP).bounds
        assertEquals("MINIMAP left should remain at target when PERF_LAG is disabled", idealRect.left, minimapRect.left, 0.5f)
        assertEquals("MINIMAP top should remain at target when PERF_LAG is disabled", idealRect.top, minimapRect.top, 0.5f)
        assertFalse("MINIMAP must remain clear of TOP_ESSENTIALS", minimapRect.overlaps(topEssentialsObstacle))
    }

    @Test
    fun solve2dClusterLayoutPreventsDraggedClustersFromOverlappingDesktopCameraHudObstacles() {
        val width = 1024.dp
        val height = 600.dp
        val hudTopClearance = computeHudTopClearance(0.dp)
        val hudBottomClearance = computeHudBottomClearance(0.dp, bottomColumnVisible = true)
        val placement = computeDesktopCameraHudPlacement(
            viewportWidthDp = width,
            viewportHeightDp = height,
            hudTopClearance = hudTopClearance,
            hudBottomClearance = hudBottomClearance,
            measuredBottomEndClusterHeight = 48.dp,
            fallbackBottomEndClusterHeight = 48.dp,
            measuredBottomEndClusterWidth = 174.dp,
            fallbackBottomEndClusterWidth = 174.dp,
        )
        val obstacles = computeDesktopCameraHudObstacleRects(
            viewportWidthDp = width,
            viewportHeightDp = height,
            placement = placement,
            desktopCameraHudVisible = true,
        )
        assertEquals(2, obstacles.size)

        // Drag MINIMAP, PERF_LAG, ACTION_CLUSTER, and MOVEMENT_PAD directly onto the DesktopCameraHud
        // and taskbar region at bottom-end; solver must keep all clusters clear of both obstacles.
        val specs = listOf(
            WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                clusterId = Hud2dClusterId.MINIMAP,
                widthDp = 196f,
                heightDp = 160f,
                customPosition = Hud2dClusterPosition(1f, 0.75f),
            ),
            WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                clusterId = Hud2dClusterId.PERF_LAG,
                widthDp = 160f,
                heightDp = 72f,
                customPosition = Hud2dClusterPosition(1f, 0.85f),
            ),
            WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                clusterId = Hud2dClusterId.ACTION_CLUSTER,
                widthDp = 174f,
                heightDp = 48f,
                customPosition = Hud2dClusterPosition(1f, 1f),
            ),
            WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                clusterId = Hud2dClusterId.MOVEMENT_PAD,
                widthDp = 156f,
                heightDp = 160f,
                customPosition = Hud2dClusterPosition(0.95f, 0.8f),
            ),
        )
        val resolved = WorldHudSlotLayout.solve2dClusterLayout(
            viewportWidthDp = width.value,
            viewportHeightDp = height.value,
            clusters = specs,
            fixedObstacles = obstacles,
        )
        for ((clusterId, clusterPlacement) in resolved) {
            for ((idx, obstacle) in obstacles.withIndex()) {
                assertFalse(
                    "Cluster $clusterId (${clusterPlacement.bounds}) must not overlap desktop camera obstacle[$idx] ($obstacle)",
                    clusterPlacement.bounds.overlaps(obstacle),
                )
            }
        }
    }

    @Test
    fun oneHandedSlotResolutionProvidesPhysicalEdgeAlignmentsForRtlSafety() {
        for (placement in ThumbstickPlacement.entries) {
            val rightSlots = WorldHudSlotLayout.resolve(placement, OneHandedHudMode.RIGHT_THUMB)
            assertEquals(androidx.compose.ui.AbsoluteAlignment.BottomRight, rightSlots.physicalMovementPadAlignment)
            assertEquals(androidx.compose.ui.AbsoluteAlignment.Right, rightSlots.physicalMovementPadHorizontalAlignment)
            assertEquals(androidx.compose.ui.AbsoluteAlignment.BottomRight, rightSlots.physicalCamFlyAlignment)
            assertEquals(androidx.compose.ui.AbsoluteAlignment.Right, rightSlots.physicalCamFlyHorizontalAlignment)

            val leftSlots = WorldHudSlotLayout.resolve(placement, OneHandedHudMode.LEFT_THUMB)
            assertEquals(androidx.compose.ui.AbsoluteAlignment.BottomLeft, leftSlots.physicalMovementPadAlignment)
            assertEquals(androidx.compose.ui.AbsoluteAlignment.Left, leftSlots.physicalMovementPadHorizontalAlignment)
            assertEquals(androidx.compose.ui.AbsoluteAlignment.BottomLeft, leftSlots.physicalCamFlyAlignment)
            assertEquals(androidx.compose.ui.AbsoluteAlignment.Left, leftSlots.physicalCamFlyHorizontalAlignment)
        }
    }

    @Test
    fun solveOneHandedSlotsAt140PercentWithBannersAndWornHudEditModePreservesRailWidthAndBannerClearance() {
        val viewports = listOf(360f to 640f, 440f to 800f)
        val modes = listOf(OneHandedHudMode.RIGHT_THUMB, OneHandedHudMode.LEFT_THUMB)
        val hudTopClearance = computeHudTopClearance(0.dp)

        for ((width, height) in viewports) {
            for (mode in modes) {
                val label = "${width.toInt()}x${height.toInt()} $mode"
                val settings = HudOverlayLayoutSettings.DEFAULT
                    .withOneHandedMode(mode)
                    .copy(
                        actionClusterScale = 1.40f,
                        topEssentialsScale = 1.40f,
                    )

                val geom = requireNotNull(
                    WorldHudSlotLayout.solveOneHandedSlots(
                        viewportWidthDp = width,
                        viewportHeightDp = height,
                        layoutSettings = settings,
                        isFlying = true,
                        hasWornHud = true,
                        hudAdjustActive = true,
                        chatBarVisible = true,
                        bannerActive = true,
                        bannerHeightDp = 56f,
                        mcpKillSwitchVisible = true,
                        systemTopInsetDp = hudTopClearance.value,
                    ),
                )

                val pad = geom.movementPadBounds
                val action = geom.actionClusterBounds
                val rail = geom.utilityRailBounds
                val banner = requireNotNull(geom.bannerBounds)
                val chat = requireNotNull(geom.chatBarBounds)

                assertTrue("Utility rail width (${rail.width}) must be >= 48dp ($label)", rail.width >= HUD_ONE_HANDED_UTILITY_RAIL_MIN_WIDTH.value)
                assertTrue("Utility rail must stay inside horizontal viewport ($label)", rail.left >= 0f && rail.right <= width)
                assertTrue("Movement pad height (${pad.height}) must remain >= 48dp ($label)", pad.height >= HUD_MIN_TOUCH_TARGET.value)
                assertTrue("Action cluster height (${action.height}) must remain >= 48dp ($label)", action.height >= HUD_MIN_TOUCH_TARGET.value)
                assertFalse("Action cluster must not overlap movement pad ($label)", action.overlaps(pad))
                assertFalse("Utility rail must not overlap movement pad ($label)", rail.overlaps(pad))
                assertFalse("Utility rail must not overlap action cluster ($label)", rail.overlaps(action))
                assertFalse("Banner must not overlap utility rail ($label)", banner.overlaps(rail))
                assertFalse("Banner must not overlap action cluster ($label)", banner.overlaps(action))
                assertFalse("Banner must not overlap movement pad ($label)", banner.overlaps(pad))
                assertFalse("Movement pad must not overlap chat bar ($label)", pad.overlaps(chat))
                assertTrue("Banner must sit >= 8dp above utility rail ($label)", banner.verticalGapTo(rail) >= HUD_SLOT_VERTICAL_GUTTER.value - 0.01f)
                assertTrue("Banner must sit >= 8dp above action cluster ($label)", banner.verticalGapTo(action) >= HUD_SLOT_VERTICAL_GUTTER.value - 0.01f)
                assertTrue("Banner top (${banner.top}) must stay below hudTopClearance ($label)", banner.top >= hudTopClearance.value)

                val bannerBottomPadding = computeOneHandedThumbDockBannerBottomPadding(
                    maxHeightDp = height.dp,
                    hudTopClearance = hudTopClearance,
                    hudBottomClearance = (height - pad.bottom).dp,
                    measuredMovementPadHeight = pad.height.dp,
                    measuredActionClusterHeight = action.height.dp,
                    measuredUtilityRailHeight = rail.height.dp,
                    zenMode = false,
                    imeVisible = false,
                    oneHandedLayout = geom,
                    measuredBannerHeight = 56.dp,
                )
                val liveBannerBottomY = height - bannerBottomPadding.value
                assertTrue(
                    "Live banner bottom ($liveBannerBottomY) must clear thumbDockTopY (${geom.thumbDockTopY}) ($label)",
                    liveBannerBottomY <= geom.thumbDockTopY - HUD_SLOT_VERTICAL_GUTTER.value + 0.01f,
                )
            }
        }
    }

    @Test
    fun oneHandedUtilityRailSpecAndSolveOneHandedSlotsMatchExactItemCounts() {
        val defaultSpec = resolveOneHandedUtilityRailSpec(zenMode = false)
        assertEquals(5, defaultSpec.itemCount)
        assertEquals(5, computeOneHandedUtilityRailItemCount(zenMode = false))
        assertTrue(defaultSpec.showCoreEssentials)
        assertFalse(defaultSpec.showReleaseKeys)
        assertFalse(defaultSpec.showMcpKillSwitch)
        assertFalse(defaultSpec.showZenControls)
        assertFalse(defaultSpec.showRestoreControls)

        val mcpSpec = resolveOneHandedUtilityRailSpec(zenMode = false, mcpKillSwitchVisible = true)
        assertEquals(6, mcpSpec.itemCount)
        assertEquals(6, computeOneHandedUtilityRailItemCount(zenMode = false, mcpKillSwitchVisible = true))

        val releaseKeysSpec = resolveOneHandedUtilityRailSpec(zenMode = false, releaseKeysVisible = true)
        assertEquals(6, releaseKeysSpec.itemCount)
        assertTrue(releaseKeysSpec.showReleaseKeys)

        val zenSpec = resolveOneHandedUtilityRailSpec(zenMode = true)
        assertEquals(4, zenSpec.itemCount)
        assertEquals(4, computeOneHandedUtilityRailItemCount(zenMode = true))

        val zenMcpSpec = resolveOneHandedUtilityRailSpec(zenMode = true, mcpKillSwitchVisible = true)
        assertEquals(5, zenMcpSpec.itemCount)

        val restoreSpec = resolveOneHandedUtilityRailSpec(zenMode = false, showTopEssentialsBar = false)
        assertEquals(4, restoreSpec.itemCount)
        assertTrue(restoreSpec.showRestoreControls)
        assertFalse(restoreSpec.showCoreEssentials)

        val settings = HudOverlayLayoutSettings.DEFAULT.withOneHandedMode(OneHandedHudMode.RIGHT_THUMB)
        val defaultGeom = requireNotNull(
            WorldHudSlotLayout.solveOneHandedSlots(
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                layoutSettings = settings,
                zenMode = false,
                mcpKillSwitchVisible = false,
            ),
        )
        assertEquals(5f * 48f + 4f * 6f, defaultGeom.utilityRailBounds.height, 1e-2f)

        val zenGeom = requireNotNull(
            WorldHudSlotLayout.solveOneHandedSlots(
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                layoutSettings = settings,
                zenMode = true,
                mcpKillSwitchVisible = false,
            ),
        )
        assertEquals(4f * 48f + 3f * 6f, zenGeom.utilityRailBounds.height, 1e-2f)

        val mcpGeom = requireNotNull(
            WorldHudSlotLayout.solveOneHandedSlots(
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                layoutSettings = settings,
                zenMode = false,
                mcpKillSwitchVisible = true,
            ),
        )
        assertEquals(6f * 48f + 5f * 6f, mcpGeom.utilityRailBounds.height, 1e-2f)
    }

    @Test
    fun oneHandedMinimapClearancePreventsOverlapWithUtilityRailAcrossScalesAndModes() {
        val viewports = listOf(360.dp to 800.dp, 390.dp to 844.dp)
        val scales = listOf(1.0f, 1.20f, 1.40f)
        val modes = listOf(OneHandedHudMode.LEFT_THUMB, OneHandedHudMode.RIGHT_THUMB)
        val hudTopClearance = computeHudTopClearance(0.dp)
        val hudBottomClearance = 70.dp

        for ((widthDp, heightDp) in viewports) {
            for (mode in modes) {
                for (scale in scales) {
                    for (mcpActive in listOf(false, true)) {
                        val itemCount = computeOneHandedUtilityRailItemCount(
                            zenMode = false,
                            mcpKillSwitchVisible = mcpActive,
                        )
                        val itemHeight = computeScaledTouchTargetDp(scale = scale)
                        val spacing = computeScaledHudSpacingDp(baseSpacing = 6.dp, scale = scale)
                        val measuredRailHeight = itemHeight * itemCount + spacing * (itemCount - 1)
                        val joystickDiameter = computeJoystickDiameter(
                            viewportWidthDp = widthDp,
                            viewportHeightDp = heightDp,
                            scale = scale,
                        )
                        val clearance = computeMinimapAndBannerClearance(
                            viewportWidthDp = widthDp,
                            viewportMaxHeightDp = heightDp,
                            hudTopClearance = hudTopClearance,
                            hudBottomClearance = hudBottomClearance,
                            measuredBannerHeight = 56.dp,
                            isCompactPhone = true,
                            bannerActive = false,
                            camFlyOnTrailingEdge = mode == OneHandedHudMode.RIGHT_THUMB,
                            measuredActionClusterHeight = (48f * scale).dp,
                            measuredMovementPadHeight = (152f * scale).dp,
                            isNarrowActionStack = true,
                            useDpad = false,
                            autoHideWhenIdle = false,
                            movementPadRevealed = true,
                            joystickDiameterDp = joystickDiameter,
                            zenMode = false,
                            imeVisible = false,
                            minimapScale = scale,
                            extraHorizontalInsetDp = 0.dp,
                            minimapVisible = true,
                            minimapPanned = false,
                            anyBottomSheetExpanded = false,
                            trailingDrawerClearance = 0.dp,
                            effectiveOneHandedMode = mode,
                            measuredUtilityRailHeight = measuredRailHeight,
                            oneHandedUtilityRailVisible = true,
                        )

                        val label = "${widthDp.value.toInt()}x${heightDp.value.toInt()} $mode scale=$scale mcp=$mcpActive"
                        val minimapBottomDp = clearance.minimapTopClearance + clearance.minimapBudget.totalHeightDp
                        val railTopDp = heightDp - hudBottomClearance - measuredRailHeight
                        assertTrue(
                            "bottomReservedForMinimap (${clearance.bottomReservedForMinimap}) must clear measured rail ($measuredRailHeight) + gutter ($label)",
                            clearance.bottomReservedForMinimap >= hudBottomClearance + measuredRailHeight + HUD_SLOT_VERTICAL_GUTTER,
                        )
                        assertTrue(
                            "Minimap bottom ($minimapBottomDp) must stay >= $HUD_SLOT_VERTICAL_GUTTER above utility rail top ($railTopDp) ($label)",
                            minimapBottomDp.value <= (railTopDp - HUD_SLOT_VERTICAL_GUTTER).value + 1e-3f,
                        )
                    }
                }
            }
        }
    }

    @Test
    fun oneHanded360x800Default1xKeepsMinimapExpandedAndThumbDockBannerBelow380dp() {
        val hudTopClearance = computeHudTopClearance(0.dp)
        val hudBottomClearance = 70.dp
        val defaultRailHeight = 5 * 48 + 4 * 8 // 272dp in standard density (264dp in compact)
        val measuredRailDp = defaultRailHeight.dp

        for (mode in listOf(OneHandedHudMode.LEFT_THUMB, OneHandedHudMode.RIGHT_THUMB)) {
            val clearance = computeMinimapAndBannerClearance(
                viewportWidthDp = 360.dp,
                viewportMaxHeightDp = 800.dp,
                hudTopClearance = hudTopClearance,
                hudBottomClearance = hudBottomClearance,
                measuredBannerHeight = 0.dp,
                isCompactPhone = true,
                bannerActive = false,
                camFlyOnTrailingEdge = mode == OneHandedHudMode.RIGHT_THUMB,
                measuredActionClusterHeight = 48.dp,
                measuredMovementPadHeight = 152.dp,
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
                effectiveOneHandedMode = mode,
                measuredUtilityRailHeight = measuredRailDp,
                oneHandedUtilityRailVisible = true,
            )
            assertFalse(
                "Compact minimap must stay expanded on 360x800dp at 1.0x scale in $mode",
                clearance.minimapBudget.collapsedToPill,
            )
            val bannerBottomPadding = computeOneHandedThumbDockBannerBottomPadding(
                maxHeightDp = 800.dp,
                hudTopClearance = hudTopClearance,
                hudBottomClearance = hudBottomClearance,
                measuredMovementPadHeight = 152.dp,
                measuredActionClusterHeight = 48.dp,
                measuredUtilityRailHeight = measuredRailDp,
                zenMode = false,
                imeVisible = false,
            )
            assertTrue(
                "Thumb-dock banner bottom padding ($bannerBottomPadding) must stay below 380dp on 360x800dp ($mode)",
                bannerBottomPadding < 380.dp,
            )
        }
    }

    @Test
    fun hasActiveOneHandedDemotedToolReflectsDemotedAndConditionalTools() {
        assertFalse(
            hasActiveOneHandedDemotedTool(
                activeTool = ActiveWorldTool.NONE,
                complexityXRayEnabled = false,
                scriptDebugHasEntries = false,
                scriptDebugUnreadCount = 0,
            ),
        )
        assertTrue(
            hasActiveOneHandedDemotedTool(
                activeTool = ActiveWorldTool.COMMAND_PALETTE,
                complexityXRayEnabled = false,
                scriptDebugHasEntries = false,
                scriptDebugUnreadCount = 0,
            ),
        )
        assertTrue(
            hasActiveOneHandedDemotedTool(
                activeTool = ActiveWorldTool.TARGET_PICKER,
                complexityXRayEnabled = false,
                scriptDebugHasEntries = false,
                scriptDebugUnreadCount = 0,
            ),
        )
        assertTrue(
            hasActiveOneHandedDemotedTool(
                activeTool = ActiveWorldTool.NONE,
                complexityXRayEnabled = true,
                scriptDebugHasEntries = false,
                scriptDebugUnreadCount = 0,
            ),
        )
        assertTrue(
            hasActiveOneHandedDemotedTool(
                activeTool = ActiveWorldTool.NONE,
                complexityXRayEnabled = false,
                scriptDebugHasEntries = true,
                scriptDebugUnreadCount = 0,
            ),
        )
    }

    @Test
    fun resolveWorldHudFoldableSafePaneMetricsHandlesFlatBookLtrRtlAndTabletop() {
        val flat = resolveWorldHudFoldableSafePaneMetrics(
            posture = WindowPostureState.FLAT,
            viewportWidthDp = 720.dp,
            viewportHeightDp = 900.dp,
        )
        assertFalse("FLAT posture must remain unconstrained", flat.isConstrained)
        assertEquals(DevicePostureKind.FLAT, flat.postureKind)
        assertEquals(720.dp, flat.topPaneWidthDp)
        assertEquals(900.dp, flat.topPaneHeightDp)
        assertEquals(720.dp, flat.bottomPaneWidthDp)
        assertEquals(900.dp, flat.bottomPaneHeightDp)

        val widthsAndHinges = listOf(
            Triple(600.dp, HingeBoundsPx(left = 288, top = 0, right = 312, bottom = 900), FoldingFeature.OcclusionType.FULL),
            Triple(720.dp, HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900), FoldingFeature.OcclusionType.FULL),
            Triple(840.dp, HingeBoundsPx(left = 420, top = 0, right = 420, bottom = 900), FoldingFeature.OcclusionType.NONE),
        )
        for ((widthDp, hinge, occlusion) in widthsAndHinges) {
            val posture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = hinge,
                isSeparating = true,
                occlusionType = occlusion,
            )
            val minGap = resolveMinHingeGapDp(posture)
            val rawGap = (hinge.right - hinge.left).toFloat()
            val effectiveGap = maxOf(rawGap, minGap)
            val expectedHalfWidth = (widthDp.value - effectiveGap) * 0.5f

            val ltr = resolveWorldHudFoldableSafePaneMetrics(
                posture = posture,
                viewportWidthDp = widthDp,
                viewportHeightDp = 900.dp,
                layoutDirection = LayoutDirection.Ltr,
                density = 1f,
            )
            assertTrue("BOOK LTR ($widthDp) must be constrained", ltr.isBookConstrained)
            assertEquals(expectedHalfWidth, ltr.topPaneWidthDp.value, 0.5f)
            assertEquals(expectedHalfWidth, ltr.bottomPaneWidthDp.value, 0.5f)
            assertTrue("BOOK LTR pane must sit right of hinge", ltr.bottomSafePanePx.leftPx >= hinge.right.toFloat() - 0.5f)

            val rtl = resolveWorldHudFoldableSafePaneMetrics(
                posture = posture,
                viewportWidthDp = widthDp,
                viewportHeightDp = 900.dp,
                layoutDirection = LayoutDirection.Rtl,
                density = 1f,
            )
            assertTrue("BOOK RTL ($widthDp) must be constrained", rtl.isBookConstrained)
            assertEquals(expectedHalfWidth, rtl.topPaneWidthDp.value, 0.5f)
            assertEquals(0f, rtl.bottomSafePanePx.leftPx, 0.01f)
            assertTrue("BOOK RTL pane must stay left of hinge", rtl.bottomSafePanePx.rightPx <= hinge.left.toFloat() + 0.5f)
        }

        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 390, right = 600, bottom = 410),
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )
        val tabletop = resolveWorldHudFoldableSafePaneMetrics(
            posture = tabletopPosture,
            viewportWidthDp = 600.dp,
            viewportHeightDp = 800.dp,
            density = 1f,
        )
        assertTrue("TABLETOP posture must be constrained", tabletop.isTabletopConstrained)
        assertEquals(600.dp, tabletop.topPaneWidthDp)
        assertEquals(390.dp, tabletop.topPaneHeightDp)
        assertEquals(600.dp, tabletop.bottomPaneWidthDp)
        assertEquals(390.dp, tabletop.bottomPaneHeightDp)
        assertEquals(410.dp, tabletop.bottomPaneTopDp)
    }

    @Test
    fun computeDockedToolHostLayoutRespectsBookWidthAndTabletopHeightAndPreservesFlat() {
        // FLAT posture remains verbatim
        val flatLayout = computeDockedToolHostLayout(
            viewportWidthDp = 720.dp,
            viewportHeightDp = 900.dp,
            hudTopClearance = 66.dp,
        )
        val flatWithMetrics = computeDockedToolHostLayout(
            viewportWidthDp = 720.dp,
            viewportHeightDp = 900.dp,
            hudTopClearance = 66.dp,
            foldableSafePanes = resolveWorldHudFoldableSafePaneMetrics(
                posture = WindowPostureState.FLAT,
                viewportWidthDp = 720.dp,
                viewportHeightDp = 900.dp,
            ),
        )
        assertEquals(flatLayout, flatWithMetrics)

        // BOOK posture across 600dp, 720dp, and 840dp in both LTR and RTL (including expandedFullWidth for Places)
        val bookCases = listOf(
            600.dp to HingeBoundsPx(left = 288, top = 0, right = 312, bottom = 900),
            720.dp to HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900),
            840.dp to HingeBoundsPx(left = 408, top = 0, right = 432, bottom = 900),
        )
        for ((widthDp, hinge) in bookCases) {
            val posture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = hinge,
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.FULL,
            )
            for (direction in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
                val panes = resolveWorldHudFoldableSafePaneMetrics(
                    posture = posture,
                    viewportWidthDp = widthDp,
                    viewportHeightDp = 900.dp,
                    layoutDirection = direction,
                    density = 1f,
                )
                val standard = computeDockedToolHostLayout(
                    viewportWidthDp = widthDp,
                    viewportHeightDp = 900.dp,
                    hudTopClearance = 66.dp,
                    expandedFullWidth = false,
                    foldableSafePanes = panes,
                )
                val expandedPlaces = computeDockedToolHostLayout(
                    viewportWidthDp = widthDp,
                    viewportHeightDp = 900.dp,
                    hudTopClearance = 66.dp,
                    expandedFullWidth = true,
                    foldableSafePanes = panes,
                )
                val creativeStudio = computeDockedToolHostLayout(
                    viewportWidthDp = widthDp,
                    viewportHeightDp = 900.dp,
                    hudTopClearance = 66.dp,
                    widthTier = DockedToolHostWidthTier.CREATIVE_STUDIO,
                    foldableSafePanes = panes,
                )
                val maxAllowedInPane = panes.bottomPaneWidthDp - HUD_DOCKED_SIDE_DRAWER_MARGIN * 2
                assertEquals(DockedToolHostPlacement.TRAILING_SIDE_DRAWER, standard.placement)
                assertTrue(
                    "Standard drawer ($widthDp $direction) width=${standard.widthDp} must fit inside trailing pane ($maxAllowedInPane)",
                    standard.widthDp <= maxAllowedInPane,
                )
                assertTrue(
                    "Expanded Places drawer ($widthDp $direction) width=${expandedPlaces.widthDp} must fit inside trailing pane ($maxAllowedInPane)",
                    expandedPlaces.widthDp <= maxAllowedInPane,
                )
                assertEquals(
                    "Creative studio ($widthDp $direction) must clamp cleanly to bottomPaneWidthDp - horizontalEdge * 2 in BOOK posture",
                    maxAllowedInPane,
                    creativeStudio.widthDp,
                )
                assertTrue(
                    "trailingReservedWidthDp (${standard.trailingReservedWidthDp}) must stay <= pane width (${panes.bottomPaneWidthDp}) so endEdgePadding never lands on the hinge",
                    standard.trailingReservedWidthDp <= panes.bottomPaneWidthDp,
                )
                assertTrue(
                    "Expanded Places trailingReservedWidthDp (${expandedPlaces.trailingReservedWidthDp}) must stay <= pane width (${panes.bottomPaneWidthDp})",
                    expandedPlaces.trailingReservedWidthDp <= panes.bottomPaneWidthDp,
                )
                assertTrue(
                    "Creative studio trailingReservedWidthDp (${creativeStudio.trailingReservedWidthDp}) must stay <= pane width (${panes.bottomPaneWidthDp})",
                    creativeStudio.trailingReservedWidthDp <= panes.bottomPaneWidthDp,
                )
            }
        }

        // TABLETOP posture constrains drawer height to the lower pane below the horizontal hinge
        val tabletopPanes = resolveWorldHudFoldableSafePaneMetrics(
            posture = WindowPostureState(
                kind = DevicePostureKind.TABLETOP,
                hingeBoundsPx = HingeBoundsPx(left = 0, top = 390, right = 600, bottom = 410),
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.FULL,
            ),
            viewportWidthDp = 600.dp,
            viewportHeightDp = 800.dp,
            density = 1f,
        )
        val tabletopDrawer = computeDockedToolHostLayout(
            viewportWidthDp = 600.dp,
            viewportHeightDp = 800.dp,
            hudTopClearance = 66.dp,
            foldableSafePanes = tabletopPanes,
        )
        assertEquals(DockedToolHostPlacement.TRAILING_SIDE_DRAWER, tabletopDrawer.placement)
        assertEquals(HUD_DOCKED_SIDE_DRAWER_MARGIN, tabletopDrawer.topClearanceDp)
        assertTrue(
            "TABLETOP drawer height (${tabletopDrawer.maxHeightDp}) + vertical margins must stay within lower pane (${tabletopPanes.bottomPaneHeightDp})",
            tabletopDrawer.topClearanceDp + tabletopDrawer.maxHeightDp + HUD_DOCKED_SIDE_DRAWER_MARGIN <= tabletopPanes.bottomPaneHeightDp,
        )
    }

    @Test
    fun computeTopBannerSlotLayoutAndChatBarMaxWidthCapToBookSafePaneAndPreserveFlat() {
        val flatBanner = computeTopBannerSlotLayout(
            viewportWidthDp = 720.dp,
            minimapVisible = false,
            minimapWidthDp = 0.dp,
        )
        assertEquals(460.dp, flatBanner.maxWidthDp)

        val flatChat = computeChatBarMaxWidthDp(
            viewportWidthDp = 720.dp,
            viewportHeightDp = 900.dp,
        )
        assertEquals(680.dp, flatChat)

        val bookCases = listOf(
            600.dp to HingeBoundsPx(left = 288, top = 0, right = 312, bottom = 900),
            720.dp to HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900),
            840.dp to HingeBoundsPx(left = 408, top = 0, right = 432, bottom = 900),
        )
        for ((widthDp, hinge) in bookCases) {
            val posture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = hinge,
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.FULL,
            )
            for (direction in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
                val panes = resolveWorldHudFoldableSafePaneMetrics(
                    posture = posture,
                    viewportWidthDp = widthDp,
                    viewportHeightDp = 900.dp,
                    layoutDirection = direction,
                    density = 1f,
                )
                val bannerLayout = computeTopBannerSlotLayout(
                    viewportWidthDp = widthDp,
                    minimapVisible = false,
                    minimapWidthDp = 0.dp,
                    safePaneWidthDp = panes.topPaneWidthDp,
                )
                assertEquals(
                    "Top banner maxWidth in BOOK ($widthDp $direction) must cap to safe pane minus 24dp margins",
                    panes.topPaneWidthDp - 24.dp,
                    bannerLayout.maxWidthDp,
                )
                val chatWidth = computeChatBarMaxWidthDp(
                    viewportWidthDp = widthDp,
                    viewportHeightDp = 900.dp,
                    safePaneWidthDp = panes.bottomPaneWidthDp,
                )
                assertTrue(
                    "Chat bar width ($chatWidth) in BOOK ($widthDp $direction) must fit inside safe pane (${panes.bottomPaneWidthDp - 16.dp})",
                    chatWidth <= panes.bottomPaneWidthDp - 16.dp,
                )
            }
        }
    }
}

package app.linkpoint.viewer.ui

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import app.linkpoint.core.RegionBorderDirection
import app.linkpoint.core.RegionBorderGuardState
import app.linkpoint.core.RegionBorderRiskLevel
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.HUD_CHIP_ICON_TEST_TAG
import app.linkpoint.viewer.ui.components.HUD_CHIP_VISUAL_SURFACE_TEST_TAG
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VehicleCockpitOverlayComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun vehicleCockpitOverlayDisplaysTelemetryAndDispatchesControlCallbacks() {
        var controlState by mutableStateOf(VehicleCockpitControlState())
        var telemetry by mutableStateOf(
            VehicleTelemetrySnapshot(
                horizontalSpeedMps = 12.4f,
                headingDegrees = 90,
                altitudeMeters = 45.2f,
            ),
        )
        val latchEvents = mutableListOf<Int>()
        val gearEvents = mutableListOf<Int>()
        var stopCount = 0
        val trimEvents = mutableListOf<Int>()
        var centerTrimCount = 0
        var modeToggleCount = 0
        var autoSlowToggleCount = 0
        var standardPadCount = 0
        var releaseKeysCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Box(modifier = Modifier.width(340.dp)) {
                    VehicleCockpitOverlay(
                        controlState = controlState,
                        telemetry = telemetry,
                        borderGuard = RegionBorderGuardState.SAFE,
                        inputEnabled = true,
                        recessed = false,
                        onToggleThrottleLatch = { direction ->
                            latchEvents += direction
                            controlState = applyVehicleThrottleLatchToggle(controlState, direction)
                        },
                        onPulseGearStep = { direction -> gearEvents += direction },
                        onStopThrottle = {
                            stopCount++
                            controlState = controlState.copy(latchedThrottle = 0)
                        },
                        onToggleThrottleMode = {
                            modeToggleCount++
                            val nextMode = if (controlState.throttleMode == VehicleThrottleMode.CONTINUOUS_LATCH) {
                                VehicleThrottleMode.GEAR_STEP
                            } else {
                                VehicleThrottleMode.CONTINUOUS_LATCH
                            }
                            controlState = applyVehicleThrottleModeChange(controlState, nextMode)
                        },
                        onNudgeSteeringTrim = { direction ->
                            trimEvents += direction
                            controlState = applyVehicleSteeringTrimNudge(controlState, direction)
                        },
                        onCenterSteeringTrim = {
                            centerTrimCount++
                            controlState = controlState.copy(steeringTrim = 0)
                        },
                        onToggleAutoSlow = {
                            autoSlowToggleCount++
                            controlState = controlState.copy(autoSlowEnabled = !controlState.autoSlowEnabled)
                        },
                        onSwitchToStandardPad = { standardPadCount++ },
                        onReleaseScriptControls = { releaseKeysCount++ },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("world_vehicle_cockpit_overlay").assertIsDisplayed()
        composeRule.onNodeWithTag("vehicle_cockpit_telemetry_strip").assertIsDisplayed()
        composeRule.onNodeWithText("12.4 m/s", substring = true, useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("90° E", substring = true, useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("45m", substring = true, useUnmergedTree = true).assertIsDisplayed()

        // Continuous latch controls
        composeRule.onNodeWithTag("vehicle_cockpit_throttle_forward").performClick()
        composeRule.onNodeWithTag("vehicle_cockpit_throttle_stop").performClick()
        composeRule.onNodeWithTag("vehicle_cockpit_throttle_reverse").performClick()

        // Steering trim controls
        composeRule.onNodeWithTag("vehicle_cockpit_trim_left").performClick()
        composeRule.onNodeWithTag("vehicle_cockpit_trim_right").performClick()
        composeRule.onNodeWithTag("vehicle_cockpit_trim_center").performClick()

        // Mode toggle to gear step and pulse gears
        composeRule.onNodeWithTag("vehicle_cockpit_throttle_mode_toggle").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("vehicle_cockpit_gear_up").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("vehicle_cockpit_gear_down").assertIsDisplayed().performClick()

        // Utility toggles & release keys
        composeRule.onNodeWithTag("vehicle_cockpit_auto_slow_toggle").performClick()
        composeRule.onNodeWithTag("vehicle_cockpit_standard_pad_toggle").performClick()
        composeRule.onNodeWithTag("vehicle_cockpit_release_keys_button").performClick()

        // Unknown telemetry falls back to em-dash placeholders (FAKE_DATA_POLICY)
        composeRule.runOnIdle {
            telemetry = VehicleTelemetrySnapshot(
                horizontalSpeedMps = null,
                headingDegrees = null,
                altitudeMeters = null,
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("vehicle_cockpit_telemetry_speed").assertIsDisplayed()

        assertEquals(listOf(1, -1), latchEvents)
        assertEquals(1, stopCount)
        assertEquals(listOf(1, -1), trimEvents)
        assertEquals(1, centerTrimCount)
        assertEquals(1, modeToggleCount)
        assertEquals(listOf(1, -1), gearEvents)
        assertEquals(1, autoSlowToggleCount)
        assertEquals(1, standardPadCount)
        assertEquals(1, releaseKeysCount)
    }

    @Test
    fun regionBorderGuardBannerRendersWarningDetailsAndTogglesAutoSlow() {
        var borderState by mutableStateOf(
            RegionBorderGuardState(
                riskLevel = RegionBorderRiskLevel.WARNING,
                nearestEdgeDistanceMeters = 14.5f,
                horizontalSpeedMps = 18.0f,
                approachingDirection = RegionBorderDirection.NORTH_EAST,
                isDoubleEdgeCorner = true,
                isVoidBoundary = false,
            ),
        )
        var autoSlowEnabled by mutableStateOf(true)
        var autoSlowTriggered by mutableStateOf(false)
        var toggleCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Box(modifier = Modifier.width(340.dp)) {
                    RegionBorderGuardBanner(
                        borderGuard = borderState,
                        autoSlowEnabled = autoSlowEnabled,
                        autoSlowTriggered = autoSlowTriggered,
                        onToggleAutoSlow = {
                            toggleCount++
                            autoSlowEnabled = !autoSlowEnabled
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("world_region_border_guard_banner").assertIsDisplayed()
        composeRule.onNodeWithText("NE", substring = true, useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("15", substring = true, useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("world_region_border_guard_auto_slow_toggle").performClick()

        // Switch to void boundary critical state with auto-slow triggered
        composeRule.runOnIdle {
            borderState = borderState.copy(
                riskLevel = RegionBorderRiskLevel.CRITICAL,
                approachingDirection = RegionBorderDirection.WEST,
                nearestEdgeDistanceMeters = 6.0f,
                isDoubleEdgeCorner = false,
                isVoidBoundary = true,
            )
            autoSlowTriggered = true
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Void", substring = true, useUnmergedTree = true).assertIsDisplayed()
        assertEquals(1, toggleCount)
        assertTrue(!autoSlowEnabled)
    }

    @Test
    fun vehicleCockpitOverlaySupportsHoldToSteerTapPulseAndTrimWithinCompactWidth() {
        var controlState by mutableStateOf(VehicleCockpitControlState())
        val leftInteraction = MutableInteractionSource()
        val rightInteraction = MutableInteractionSource()
        var leftPressedState = false
        var rightPressedState = false
        val steerPulseEvents = mutableListOf<Int>()
        val trimEvents = mutableListOf<Int>()
        var centerTrimCount = 0

        composeRule.setContent {
            val leftPressed by leftInteraction.collectIsPressedAsState()
            val rightPressed by rightInteraction.collectIsPressedAsState()
            leftPressedState = leftPressed
            rightPressedState = rightPressed
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Box(modifier = Modifier.width(216.dp)) {
                    VehicleCockpitOverlay(
                        controlState = controlState,
                        telemetry = VehicleTelemetrySnapshot(),
                        borderGuard = RegionBorderGuardState.SAFE,
                        inputEnabled = true,
                        recessed = false,
                        onToggleThrottleLatch = {},
                        onPulseGearStep = {},
                        onStopThrottle = {},
                        onToggleThrottleMode = {},
                        onNudgeSteeringTrim = { direction ->
                            trimEvents += direction
                            controlState = applyVehicleSteeringTrimNudge(controlState, direction)
                        },
                        onCenterSteeringTrim = {
                            centerTrimCount++
                            controlState = controlState.copy(steeringTrim = 0)
                        },
                        onToggleAutoSlow = {},
                        onSwitchToStandardPad = {},
                        onReleaseScriptControls = {},
                        leftSteerInteraction = leftInteraction,
                        rightSteerInteraction = rightInteraction,
                        onPulseSteerStep = { direction -> steerPulseEvents += direction },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Verify >= 48dp touch targets within compact 216dp overlay width.
        listOf(
            "vehicle_cockpit_steer_left",
            "vehicle_cockpit_steer_right",
            "vehicle_cockpit_trim_left",
            "vehicle_cockpit_trim_center",
            "vehicle_cockpit_trim_right",
        ).forEach { tag ->
            composeRule.onNodeWithTag(tag)
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
        }

        // Press and hold Steer L sustains pressed interaction state until pointer release.
        assertFalse(leftPressedState)
        composeRule.onNodeWithTag("vehicle_cockpit_steer_left").performTouchInput {
            down(center)
        }
        composeRule.mainClock.advanceTimeBy(150L)
        composeRule.waitForIdle()
        assertTrue(leftPressedState)
        composeRule.onNodeWithTag("vehicle_cockpit_steer_left").performTouchInput {
            up()
        }
        composeRule.waitForIdle()
        assertFalse(leftPressedState)

        // Press and hold Steer R sustains pressed interaction state until pointer release.
        assertFalse(rightPressedState)
        composeRule.onNodeWithTag("vehicle_cockpit_steer_right").performTouchInput {
            down(center)
        }
        composeRule.mainClock.advanceTimeBy(150L)
        composeRule.waitForIdle()
        assertTrue(rightPressedState)
        composeRule.onNodeWithTag("vehicle_cockpit_steer_right").performTouchInput {
            up()
        }
        composeRule.waitForIdle()
        assertFalse(rightPressedState)

        // Short taps on Steer L / Steer R dispatch turn step pulses.
        steerPulseEvents.clear()
        composeRule.onNodeWithTag("vehicle_cockpit_steer_left").performClick()
        composeRule.onNodeWithTag("vehicle_cockpit_steer_right").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(1, -1), steerPulseEvents)

        // Trim chips continue to dispatch nudge and center callbacks.
        composeRule.onNodeWithTag("vehicle_cockpit_trim_left").performClick()
        composeRule.onNodeWithTag("vehicle_cockpit_trim_right").performClick()
        composeRule.onNodeWithTag("vehicle_cockpit_trim_center").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(1, -1), trimEvents)
        assertEquals(1, centerTrimCount)
    }

    @Test
    fun vehicleCockpitThrottleAndTrimRowsWrapCleanlyAtCompactWidthAndLargeFontScale() {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.5f),
            ) {
                LinkpointTheme(palette = Palettes.byKey("ink")) {
                    Box(modifier = Modifier.width(216.dp)) {
                        VehicleCockpitOverlay(
                            controlState = VehicleCockpitControlState(),
                            telemetry = VehicleTelemetrySnapshot(),
                            borderGuard = RegionBorderGuardState.SAFE,
                            inputEnabled = true,
                            recessed = false,
                            onToggleThrottleLatch = {},
                            onPulseGearStep = {},
                            onStopThrottle = {},
                            onToggleThrottleMode = {},
                            onNudgeSteeringTrim = {},
                            onCenterSteeringTrim = {},
                            onToggleAutoSlow = {},
                            onSwitchToStandardPad = {},
                            onReleaseScriptControls = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val overlayBounds = composeRule.onNodeWithTag("world_vehicle_cockpit_overlay").getUnclippedBoundsInRoot()
        val throttleRowBounds = composeRule.onNodeWithTag("vehicle_cockpit_throttle_row").getUnclippedBoundsInRoot()
        val trimRowBounds = composeRule.onNodeWithTag("vehicle_cockpit_trim_row").getUnclippedBoundsInRoot()
        assertTrue(
            "Throttle row must wrap vertically when 3 chips at 1.5x font scale exceed 216dp width",
            (throttleRowBounds.bottom - throttleRowBounds.top) > 60.dp,
        )
        assertTrue(
            "Trim row must wrap vertically when 3 chips at 1.5x font scale exceed 216dp width",
            (trimRowBounds.bottom - trimRowBounds.top) > 60.dp,
        )

        listOf(
            "vehicle_cockpit_throttle_forward",
            "vehicle_cockpit_throttle_stop",
            "vehicle_cockpit_throttle_reverse",
            "vehicle_cockpit_trim_left",
            "vehicle_cockpit_trim_center",
            "vehicle_cockpit_trim_right",
        ).forEach { tag ->
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.assertWidthIsAtLeast(48.dp)
            val _ = node.assertHeightIsAtLeast(48.dp)
            val bounds = node.getUnclippedBoundsInRoot()
            assertTrue(
                "$tag right edge (${bounds.right}) must stay within overlay right edge (${overlayBounds.right})",
                bounds.right <= overlayBounds.right + 1.dp,
            )
        }
    }

    @Test
    fun resolveVehicleCockpitMaxWidthDp_clampsToBookPaneWidthAndPreservesDefaultCap() {
        assertEquals(304.dp, resolveVehicleCockpitMaxWidthDp(null))
        assertEquals(304.dp, resolveVehicleCockpitMaxWidthDp(0.dp))
        assertEquals(304.dp, resolveVehicleCockpitMaxWidthDp(360.dp))
        assertEquals(296.dp, resolveVehicleCockpitMaxWidthDp(296.dp))
        assertEquals(288.dp, resolveVehicleCockpitMaxWidthDp(288.dp))
    }

    @Test
    fun vehicleCockpitOverlayEnforcesContractWidthBoundsAndWrapsAtTwoHundredPercentFontScale() {
        var containerWidth by mutableStateOf(420.dp)
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.byKey("ink")) {
                    Box(modifier = Modifier.width(containerWidth)) {
                        VehicleCockpitOverlay(
                            controlState = VehicleCockpitControlState(),
                            telemetry = VehicleTelemetrySnapshot(),
                            borderGuard = RegionBorderGuardState.SAFE,
                            inputEnabled = true,
                            recessed = false,
                            onToggleThrottleLatch = {},
                            onPulseGearStep = {},
                            onStopThrottle = {},
                            onToggleThrottleMode = {},
                            onNudgeSteeringTrim = {},
                            onCenterSteeringTrim = {},
                            onToggleAutoSlow = {},
                            onSwitchToStandardPad = {},
                            onReleaseScriptControls = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val wideBounds = composeRule.onNodeWithTag("world_vehicle_cockpit_overlay").getUnclippedBoundsInRoot()
        val wideWidth = wideBounds.right - wideBounds.left
        assertTrue(
            "Overlay width ($wideWidth) must be at least ${VEHICLE_HUD_COMPACT_MIN_WIDTH_DP.dp}",
            wideWidth >= VEHICLE_HUD_COMPACT_MIN_WIDTH_DP.dp - 1.dp,
        )
        assertTrue(
            "Overlay width ($wideWidth) must not exceed ${VEHICLE_HUD_COMPACT_MAX_WIDTH_DP.dp}",
            wideWidth <= VEHICLE_HUD_COMPACT_MAX_WIDTH_DP.dp + 1.dp,
        )

        composeRule.runOnIdle { containerWidth = VEHICLE_HUD_COMPACT_MIN_WIDTH_DP.dp }
        composeRule.waitForIdle()

        val compactBounds = composeRule.onNodeWithTag("world_vehicle_cockpit_overlay").getUnclippedBoundsInRoot()
        val compactWidth = compactBounds.right - compactBounds.left
        assertTrue(
            "Compact overlay width ($compactWidth) must be at least ${VEHICLE_HUD_COMPACT_MIN_WIDTH_DP.dp}",
            compactWidth >= VEHICLE_HUD_COMPACT_MIN_WIDTH_DP.dp - 1.dp,
        )

        listOf(
            "vehicle_cockpit_throttle_forward",
            "vehicle_cockpit_throttle_stop",
            "vehicle_cockpit_throttle_reverse",
            "vehicle_cockpit_trim_left",
            "vehicle_cockpit_trim_center",
            "vehicle_cockpit_trim_right",
        ).forEach { tag ->
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.assertWidthIsAtLeast(VEHICLE_HUD_MIN_TOUCH_TARGET)
            val _ = node.assertHeightIsAtLeast(VEHICLE_HUD_MIN_TOUCH_TARGET)
            val bounds = node.getUnclippedBoundsInRoot()
            assertTrue(
                "$tag right edge (${bounds.right}) must stay within compact overlay right edge (${compactBounds.right})",
                bounds.right <= compactBounds.right + 1.dp,
            )
        }
    }

    @Test
    fun vehicleCockpitAndBorderBannerChipsScaleAcrossRangePreservingTouchTargetFloor() {
        var chipScale by mutableFloatStateOf(HudOverlayLayoutSettings.MIN_CLUSTER_SCALE)
        var throttleMode by mutableStateOf(VehicleThrottleMode.CONTINUOUS_LATCH)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Column(modifier = Modifier.size(width = 480.dp, height = 960.dp)) {
                    RegionBorderGuardBanner(
                        borderGuard = RegionBorderGuardState(
                            riskLevel = RegionBorderRiskLevel.WARNING,
                            nearestEdgeDistanceMeters = 12.0f,
                            horizontalSpeedMps = 14.0f,
                            approachingDirection = RegionBorderDirection.NORTH,
                        ),
                        autoSlowEnabled = true,
                        autoSlowTriggered = false,
                        onToggleAutoSlow = {},
                        scale = chipScale,
                    )
                    VehicleCockpitOverlay(
                        controlState = VehicleCockpitControlState(throttleMode = throttleMode),
                        telemetry = VehicleTelemetrySnapshot(),
                        borderGuard = RegionBorderGuardState.SAFE,
                        inputEnabled = true,
                        recessed = false,
                        onToggleThrottleLatch = {},
                        onPulseGearStep = {},
                        onStopThrottle = {},
                        onToggleThrottleMode = {},
                        onNudgeSteeringTrim = {},
                        onCenterSteeringTrim = {},
                        onToggleAutoSlow = {},
                        onSwitchToStandardPad = {},
                        onReleaseScriptControls = {},
                        scale = chipScale,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        data class ChipMetrics(
            val touchHeight: Dp,
            val visualPillHeight: Dp,
            val iconHeight: Dp?,
        )

        fun measureChip(tag: String, hasIcon: Boolean): ChipMetrics {
            val touchBounds = composeRule.onNodeWithTag(tag, useUnmergedTree = true).getUnclippedBoundsInRoot()
            val pillBounds = composeRule.onNode(
                hasTestTag(HUD_CHIP_VISUAL_SURFACE_TEST_TAG) and hasAnyAncestor(hasTestTag(tag)),
                useUnmergedTree = true,
            ).getUnclippedBoundsInRoot()
            val iconHeight = if (hasIcon) {
                composeRule.onNode(
                    hasTestTag(HUD_CHIP_ICON_TEST_TAG) and hasAnyAncestor(hasTestTag(tag)),
                    useUnmergedTree = true,
                ).getUnclippedBoundsInRoot().height
            } else {
                null
            }
            return ChipMetrics(
                touchHeight = touchBounds.height,
                visualPillHeight = pillBounds.height,
                iconHeight = iconHeight,
            )
        }

        val latchChips = listOf(
            "vehicle_cockpit_throttle_forward" to true,
            "vehicle_cockpit_throttle_stop" to false,
            "vehicle_cockpit_throttle_reverse" to true,
            "vehicle_cockpit_steer_left" to true,
            "vehicle_cockpit_steer_right" to true,
            "vehicle_cockpit_trim_left" to true,
            "vehicle_cockpit_trim_center" to false,
            "vehicle_cockpit_trim_right" to true,
            "vehicle_cockpit_throttle_mode_toggle" to false,
            "vehicle_cockpit_auto_slow_toggle" to false,
            "vehicle_cockpit_standard_pad_toggle" to true,
            "vehicle_cockpit_release_keys_button" to true,
            "world_region_border_guard_auto_slow_toggle" to false,
        )
        val gearChips = listOf(
            "vehicle_cockpit_gear_up" to true,
            "vehicle_cockpit_throttle_stop" to false,
            "vehicle_cockpit_gear_down" to true,
        )

        fun assertGroupScales(
            mode: VehicleThrottleMode,
            chips: List<Pair<String, Boolean>>,
        ) {
            val byScale = mutableMapOf<Float, Map<String, ChipMetrics>>()
            for (scale in listOf(
                HudOverlayLayoutSettings.MIN_CLUSTER_SCALE,
                HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
                HudOverlayLayoutSettings.MAX_CLUSTER_SCALE,
            )) {
                composeRule.runOnIdle {
                    throttleMode = mode
                    chipScale = scale
                }
                composeRule.waitForIdle()
                byScale[scale] = chips.associate { (tag, hasIcon) ->
                    tag to measureChip(tag, hasIcon)
                }
            }
            val minMap = byScale.getValue(HudOverlayLayoutSettings.MIN_CLUSTER_SCALE)
            val defMap = byScale.getValue(HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE)
            val maxMap = byScale.getValue(HudOverlayLayoutSettings.MAX_CLUSTER_SCALE)
            for ((tag, hasIcon) in chips) {
                val m075 = minMap.getValue(tag)
                val m100 = defMap.getValue(tag)
                val m140 = maxMap.getValue(tag)
                assertTrue(
                    "$tag ($mode) touch height at 0.75x (${m075.touchHeight}) must be >= 48.dp",
                    m075.touchHeight >= HUD_MIN_TOUCH_TARGET - 0.5.dp,
                )
                assertTrue(
                    "$tag ($mode) touch height at 1.0x (${m100.touchHeight}) must be >= 48.dp",
                    m100.touchHeight >= HUD_MIN_TOUCH_TARGET - 0.5.dp,
                )
                assertTrue(
                    "$tag ($mode) touch height must grow at 1.40x (${m140.touchHeight} > ${m100.touchHeight})",
                    m140.touchHeight > m100.touchHeight + 4.dp,
                )
                assertTrue(
                    "$tag ($mode) visual pill height must grow from 0.75x to 1.0x (${m100.visualPillHeight} > ${m075.visualPillHeight})",
                    m100.visualPillHeight > m075.visualPillHeight + 4.dp,
                )
                assertTrue(
                    "$tag ($mode) visual pill height must grow from 1.0x to 1.40x (${m140.visualPillHeight} > ${m100.visualPillHeight})",
                    m140.visualPillHeight > m100.visualPillHeight + 4.dp,
                )
                if (hasIcon) {
                    val i075 = requireNotNull(m075.iconHeight)
                    val i100 = requireNotNull(m100.iconHeight)
                    val i140 = requireNotNull(m140.iconHeight)
                    assertTrue(
                        "$tag ($mode) icon height must grow from 0.75x to 1.0x ($i100 > $i075)",
                        i100 > i075 + 2.dp,
                    )
                    assertTrue(
                        "$tag ($mode) icon height must grow from 1.0x to 1.40x ($i140 > $i100)",
                        i140 > i100 + 2.dp,
                    )
                }
            }
        }

        assertGroupScales(VehicleThrottleMode.CONTINUOUS_LATCH, latchChips)
        assertGroupScales(VehicleThrottleMode.GEAR_STEP, gearChips)
    }

    @Test
    fun vehicleCockpitOverlayClampsWidthAndHeightToBudget() {
        var activeBudget by mutableStateOf(
            computeVehicleCockpitBudget(
                viewportWidthDp = 360.dp,
                viewportHeightDp = 800.dp,
                actionClusterWidthDp = 156.dp,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Box(modifier = Modifier.size(width = 844.dp, height = 844.dp)) {
                    VehicleCockpitOverlay(
                        controlState = VehicleCockpitControlState(),
                        telemetry = VehicleTelemetrySnapshot(),
                        borderGuard = RegionBorderGuardState.SAFE,
                        inputEnabled = true,
                        recessed = false,
                        onToggleThrottleLatch = {},
                        onPulseGearStep = {},
                        onStopThrottle = {},
                        onToggleThrottleMode = {},
                        onNudgeSteeringTrim = {},
                        onCenterSteeringTrim = {},
                        onToggleAutoSlow = {},
                        onSwitchToStandardPad = {},
                        onReleaseScriptControls = {},
                        sizeBudget = activeBudget,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val portraitBounds = composeRule.onNodeWithTag("world_vehicle_cockpit_overlay").getUnclippedBoundsInRoot()
        assertTrue(
            "360x800 portrait width (${portraitBounds.right - portraitBounds.left}) must be <= ${activeBudget.maxWidthDp}",
            (portraitBounds.right - portraitBounds.left) <= activeBudget.maxWidthDp + 1.dp,
        )

        composeRule.runOnIdle {
            activeBudget = computeVehicleCockpitBudget(
                viewportWidthDp = 640.dp,
                viewportHeightDp = 360.dp,
                activeTopBanner = true,
                activeTopBannerHeightDp = 48.dp,
                actionClusterWidthDp = 160.dp,
            )
        }
        composeRule.waitForIdle()

        val landscapeBounds = composeRule.onNodeWithTag("world_vehicle_cockpit_overlay").getUnclippedBoundsInRoot()
        assertTrue(
            "640x360 landscape with banner height (${landscapeBounds.bottom - landscapeBounds.top}) must be <= ${activeBudget.maxHeightDp}",
            (landscapeBounds.bottom - landscapeBounds.top) <= activeBudget.maxHeightDp + 1.dp,
        )
    }

    @Test
    fun telemetryMetricPillsUseTileShapeAndFitTextAtCompactWidthAndScaledFontsUnderM3Expressive() {
        var fontScale by mutableStateOf(1.3f)
        var tileShape: Shape? = null
        var chipShape: Shape? = null
        var compactSpacing: Dp? = null

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey("ink"),
                    layout = LayoutPacks.M3_EXPRESSIVE,
                    compactDensityEnabled = true,
                    highContrastOverride = true,
                ) {
                    val look = LocalLinkpointLook.current
                    tileShape = look.tileShape
                    chipShape = look.chipShape
                    compactSpacing = LocalLinkpointDensity.current.compactSpacing
                    Box(modifier = Modifier.width(216.dp)) {
                        VehicleCockpitOverlay(
                            controlState = VehicleCockpitControlState(),
                            telemetry = VehicleTelemetrySnapshot(
                                horizontalSpeedMps = 12.4f,
                                headingDegrees = 90,
                                altitudeMeters = 45.2f,
                            ),
                            borderGuard = RegionBorderGuardState.SAFE,
                            inputEnabled = true,
                            recessed = false,
                            onToggleThrottleLatch = {},
                            onPulseGearStep = {},
                            onStopThrottle = {},
                            onToggleThrottleMode = {},
                            onNudgeSteeringTrim = {},
                            onCenterSteeringTrim = {},
                            onToggleAutoSlow = {},
                            onSwitchToStandardPad = {},
                            onReleaseScriptControls = {},
                        )
                    }
                }
            }
        }

        val expectedTile = requireNotNull(tileShape)
        val pillChip = requireNotNull(chipShape)
        val horizontalPad = requireNotNull(compactSpacing)
        assertEquals(RoundedCornerShape(999.dp), pillChip)
        assertNotEquals(pillChip, expectedTile)

        listOf(1.3f, 1.5f).forEach { scale ->
            composeRule.runOnIdle { fontScale = scale }
            composeRule.waitForIdle()

            listOf(
                "vehicle_cockpit_telemetry_speed" to "12.4 m/s",
                "vehicle_cockpit_telemetry_heading" to "90° E",
                "vehicle_cockpit_telemetry_altitude" to "45m",
            ).forEach { (tag, valueText) ->
                val tileInteraction = composeRule.onNodeWithTag(tag, useUnmergedTree = true)
                    .assertIsDisplayed()
                val tileNode = tileInteraction.fetchSemanticsNode()
                val appliedShapes = collectNodeShapes(tileNode.layoutInfo)
                assertTrue(
                    "$tag must use tileShape ($expectedTile) at ${scale}x fontScale, found $appliedShapes",
                    appliedShapes.contains(expectedTile),
                )
                assertFalse(
                    "$tag must not use pill chipShape ($pillChip) at ${scale}x fontScale, found $appliedShapes",
                    appliedShapes.contains(pillChip),
                )
                val borderShapes = observedBorderShapes(tileNode)
                assertTrue("$tag must render an aligned border under high contrast", borderShapes.isNotEmpty())
                borderShapes.forEach { borderShape ->
                    assertEquals("$tag border must align with tileShape at ${scale}x fontScale", expectedTile, borderShape)
                }

                val tileBounds = tileInteraction.getUnclippedBoundsInRoot()
                val valueBounds = composeRule.onNodeWithText(valueText, substring = true, useUnmergedTree = true)
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()
                assertTrue(
                    "$tag text left (${valueBounds.left}) must fit inside horizontal padding (${tileBounds.left + horizontalPad}) at ${scale}x",
                    valueBounds.left >= tileBounds.left + horizontalPad - 1.dp,
                )
                assertTrue(
                    "$tag text right (${valueBounds.right}) must fit inside horizontal padding (${tileBounds.right - horizontalPad}) at ${scale}x",
                    valueBounds.right <= tileBounds.right - horizontalPad + 1.dp,
                )
            }
        }
    }

    @Test
    fun regionBorderGuardBannerUsesCardShapeAndPreservesAutoSlowChipAtCompactWidthAndScaledFonts() {
        var fontScale by mutableStateOf(1.3f)
        var cardShape: Shape? = null
        var chipShape: Shape? = null
        var cardPadding: Dp? = null

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey("ink"),
                    layout = LayoutPacks.M3_EXPRESSIVE,
                    compactDensityEnabled = true,
                    highContrastOverride = true,
                ) {
                    val look = LocalLinkpointLook.current
                    cardShape = look.cardShape
                    chipShape = look.chipShape
                    cardPadding = LocalLinkpointDensity.current.cardPadding
                    Box(modifier = Modifier.width(216.dp)) {
                        RegionBorderGuardBanner(
                            borderGuard = RegionBorderGuardState(
                                riskLevel = RegionBorderRiskLevel.WARNING,
                                nearestEdgeDistanceMeters = 14.5f,
                                horizontalSpeedMps = 18.0f,
                                approachingDirection = RegionBorderDirection.NORTH_EAST,
                                isDoubleEdgeCorner = true,
                                isVoidBoundary = false,
                            ),
                            autoSlowEnabled = true,
                            autoSlowTriggered = false,
                            onToggleAutoSlow = {},
                        )
                    }
                }
            }
        }

        val expectedCard = requireNotNull(cardShape)
        val pillChip = requireNotNull(chipShape)
        val horizontalPad = requireNotNull(cardPadding)
        assertEquals(RoundedCornerShape(999.dp), pillChip)
        assertNotEquals(pillChip, expectedCard)

        listOf(1.3f, 1.5f).forEach { scale ->
            composeRule.runOnIdle { fontScale = scale }
            composeRule.waitForIdle()

            val bannerInteraction = composeRule.onNodeWithTag("world_region_border_guard_banner", useUnmergedTree = true)
                .assertIsDisplayed()
            val bannerNode = bannerInteraction.fetchSemanticsNode()
            val bannerShapes = collectNodeShapes(bannerNode.layoutInfo)
            assertTrue(
                "RegionBorderGuardBanner must use cardShape ($expectedCard) at ${scale}x, found $bannerShapes",
                bannerShapes.contains(expectedCard),
            )
            assertFalse(
                "RegionBorderGuardBanner must not use pill chipShape ($pillChip) at ${scale}x, found $bannerShapes",
                bannerShapes.contains(pillChip),
            )
            val borderShapes = observedBorderShapes(bannerNode)
            assertTrue("RegionBorderGuardBanner must render a border under high contrast", borderShapes.isNotEmpty())
            borderShapes.forEach { borderShape ->
                assertEquals("RegionBorderGuardBanner border must align with cardShape at ${scale}x", expectedCard, borderShape)
            }

            val bannerBounds = bannerInteraction.getUnclippedBoundsInRoot()
            listOf("NE", "18.0").forEach { textSnippet ->
                val textBounds = composeRule.onNodeWithText(textSnippet, substring = true, useUnmergedTree = true)
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()
                assertTrue(
                    "Banner text '$textSnippet' left (${textBounds.left}) must fit inside padding (${bannerBounds.left + horizontalPad}) at ${scale}x",
                    textBounds.left >= bannerBounds.left + horizontalPad - 1.dp,
                )
                assertTrue(
                    "Banner text '$textSnippet' right (${textBounds.right}) must fit inside padding (${bannerBounds.right - horizontalPad}) at ${scale}x",
                    textBounds.right <= bannerBounds.right - horizontalPad + 1.dp,
                )
            }

            val toggleInteraction = composeRule.onNodeWithTag("world_region_border_guard_auto_slow_toggle", useUnmergedTree = true)
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
            val toggleNode = toggleInteraction.fetchSemanticsNode()
            val toggleShapes = buildList {
                addAll(collectNodeShapes(toggleNode.layoutInfo))
                toggleNode.children.forEach { child ->
                    addAll(collectAncestorShapesUntil(child.layoutInfo, stopAt = toggleNode.layoutInfo))
                }
            }
            assertTrue(
                "Auto-slow toggle chip must keep chipShape ($pillChip) at ${scale}x, found $toggleShapes",
                toggleShapes.contains(pillChip),
            )
        }
    }

    @Test
    fun vehicleCockpitTelemetryWrapsWithoutEllipsizingAt2xFontScaleInside304dp() {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.byKey("ink")) {
                    Box(modifier = Modifier.width(360.dp)) {
                        VehicleCockpitOverlay(
                            controlState = VehicleCockpitControlState(),
                            telemetry = VehicleTelemetrySnapshot(
                                horizontalSpeedMps = 12.4f,
                                headingDegrees = 90,
                                altitudeMeters = 45.2f,
                            ),
                            borderGuard = RegionBorderGuardState.SAFE,
                            inputEnabled = true,
                            recessed = false,
                            onToggleThrottleLatch = {},
                            onPulseGearStep = {},
                            onStopThrottle = {},
                            onToggleThrottleMode = {},
                            onNudgeSteeringTrim = {},
                            onCenterSteeringTrim = {},
                            onToggleAutoSlow = {},
                            onSwitchToStandardPad = {},
                            onReleaseScriptControls = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val overlayBounds = composeRule.onNodeWithTag("world_vehicle_cockpit_overlay")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Cockpit overlay width (${overlayBounds.right - overlayBounds.left}) must remain capped at 304.dp",
            overlayBounds.right - overlayBounds.left <= VEHICLE_HUD_COMPACT_MAX_WIDTH_DP.dp + 0.5.dp,
        )

        val speedBounds = composeRule.onNodeWithTag("vehicle_cockpit_telemetry_speed")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val headingBounds = composeRule.onNodeWithTag("vehicle_cockpit_telemetry_heading")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val altitudeBounds = composeRule.onNodeWithTag("vehicle_cockpit_telemetry_altitude")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Telemetry strip should wrap onto multiple lines at 2.0x font scale inside 304.dp " +
                "(speed=$speedBounds, heading=$headingBounds, altitude=$altitudeBounds)",
            altitudeBounds.top >= speedBounds.bottom - 1.dp || headingBounds.top >= speedBounds.bottom - 1.dp,
        )

        for (valueText in listOf("12.4 m/s", "90° E", "45m")) {
            val node = composeRule.onNodeWithText(valueText, useUnmergedTree = true)
                .assertIsDisplayed()
                .fetchSemanticsNode()
            val results = mutableListOf<TextLayoutResult>()
            val getTextLayoutResult = node.config[SemanticsActions.GetTextLayoutResult]
            assertTrue("Expected text layout result for '$valueText'", getTextLayoutResult.action?.invoke(results) == true)
            assertTrue("Expected non-empty layout result for '$valueText'", results.isNotEmpty())
            val layoutResult = results.first()
            assertFalse(
                "Telemetry value '$valueText' must not overflow vertically at 2.0x font scale",
                layoutResult.didOverflowHeight,
            )
            val maxLineRightPx = (0 until layoutResult.lineCount)
                .maxOfOrNull { line -> layoutResult.getLineRight(line) } ?: 0f
            assertTrue(
                "Telemetry value '$valueText' rendered width ($maxLineRightPx) must fit within measured width (${layoutResult.size.width}) at 2.0x font scale",
                maxLineRightPx <= layoutResult.size.width + 1f,
            )
            for (line in 0 until layoutResult.lineCount) {
                assertFalse(
                    "Telemetry value '$valueText' line $line must not be ellipsized at 2.0x font scale",
                    layoutResult.isLineEllipsized(line),
                )
            }
        }
    }

    private fun collectAncestorShapesUntil(start: LayoutInfo, stopAt: LayoutInfo): List<Shape> = buildList {
        var current: LayoutInfo? = start
        while (current != null && current != stopAt) {
            addAll(collectNodeShapes(current))
            current = current.parentInfo
        }
    }

    private fun collectNodeShapes(layoutInfo: LayoutInfo): List<Shape> = buildList {
        layoutInfo.getModifierInfo().forEach { info ->
            val mod = info.modifier
            var clazz: Class<*>? = mod.javaClass
            while (clazz != null && clazz != Any::class.java) {
                clazz.declaredFields
                    .filter { field -> field.name == "shape" && Shape::class.java.isAssignableFrom(field.type) }
                    .forEach { field ->
                        field.isAccessible = true
                        (field.get(mod) as? Shape)?.let(::add)
                    }
                clazz = clazz.superclass
            }
        }
    }

    private fun observedBorderShapes(node: SemanticsNode): List<Shape> = node.layoutInfo.getModifierInfo().mapNotNull { info ->
        val mod = info.modifier
        if (mod.javaClass.simpleName != "BorderModifierNodeElement") return@mapNotNull null
        val shapeField = mod.javaClass.declaredFields.firstOrNull { it.name == "shape" } ?: return@mapNotNull null
        shapeField.isAccessible = true
        shapeField.get(mod) as? Shape
    }
}

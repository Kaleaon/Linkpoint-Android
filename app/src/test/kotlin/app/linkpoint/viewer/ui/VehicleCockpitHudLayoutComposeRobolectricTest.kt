package app.linkpoint.viewer.ui

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.RegionBorderDirection
import app.linkpoint.core.RegionBorderGuardState
import app.linkpoint.core.RegionBorderRiskLevel
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.AutoPilotState
import app.linkpoint.core.model.ScriptControlState
import app.linkpoint.core.net.AgentControl
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.GriefGuardState
import app.linkpoint.core.scene.MiniMapState
import app.linkpoint.viewer.GriefPanicShieldState
import app.linkpoint.viewer.McpRuntimeStatus
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.JoystickHorizontalMode
import app.linkpoint.viewer.data.MovementControlStyle
import app.linkpoint.viewer.data.ThumbstickPlacement
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.HUD_CHIP_ICON_TEST_TAG
import app.linkpoint.viewer.ui.components.HUD_CHIP_VISUAL_SURFACE_TEST_TAG
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import app.linkpoint.viewer.world.RenderBackendStatus
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VehicleCockpitHudLayoutComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val capturedVehicleControls = ScriptControlState(
        capturedMask = AgentControl.AT_POS or AgentControl.AT_NEG or AgentControl.TURN_LEFT or AgentControl.TURN_RIGHT,
        passOnMask = 0L,
    )

    private val borderWarning = RegionBorderGuardState(
        riskLevel = RegionBorderRiskLevel.WARNING,
        nearestEdgeDistanceMeters = 12.0f,
        horizontalSpeedMps = 16.0f,
        approachingDirection = RegionBorderDirection.NORTH,
    )

    private fun DpRect.isDisjointFrom(other: DpRect, tolerance: Dp = 0.5.dp): Boolean {
        val separatedHorizontally = right <= other.left + tolerance || other.right <= left + tolerance
        val separatedVertically = bottom <= other.top + tolerance || other.bottom <= top + tolerance
        return separatedHorizontally || separatedVertically
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun vehicleCockpitStaysDisjointFromActionClusterTopBarAndBannerInPortraitAndLandscape() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val renderer = FakeWorldRenderEngine()
        var viewportWidth by mutableStateOf(360.dp)
        var viewportHeight by mutableStateOf(800.dp)
        var showBanner by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                val density = LocalDensity.current
                var topBannerHeightPx by remember { mutableIntStateOf(0) }
                val isNarrow = viewportWidth < HUD_NARROW_ACTION_STACK_MAX_WIDTH
                val bottomSlots = WorldHudSlotLayout.resolve(ThumbstickPlacement.LEFT)
                val hudTopClearance = HUD_MIN_TOP_BAR_HEIGHT
                val hudBottomClearance = HUD_MIN_BOTTOM_BAR_HEIGHT
                val actionWidth = computeActionClusterFallbackWidthDp(
                    compactActionRows = isNarrow,
                    isSeated = true,
                    isGroundSitting = false,
                    isFlying = false,
                    hasWornHud = false,
                )
                val measuredBannerHeightDp = if (showBanner) {
                    maxOf(with(density) { topBannerHeightPx.toDp() }, HUD_MIN_TOP_BANNER_HEIGHT)
                } else {
                    0.dp
                }
                val budget = computeVehicleCockpitBudget(
                    viewportWidthDp = viewportWidth,
                    viewportHeightDp = viewportHeight,
                    hudTopClearanceDp = hudTopClearance,
                    hudBottomClearanceDp = hudBottomClearance,
                    activeTopBanner = showBanner,
                    activeTopBannerHeightDp = measuredBannerHeightDp,
                    actionClusterWidthDp = actionWidth,
                )
                val fwd = remember { MutableInteractionSource() }
                val left = remember { MutableInteractionSource() }
                val right = remember { MutableInteractionSource() }
                val back = remember { MutableInteractionSource() }
                val up = remember { MutableInteractionSource() }
                val down = remember { MutableInteractionSource() }
                val mcpFocusRequester = remember { FocusRequester() }

                Box(modifier = Modifier.size(width = viewportWidth, height = viewportHeight)) {
                    // Top HUD bar band representing WorldHudTopOverlay
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .fillMaxWidth()
                            .height(hudTopClearance)
                            .testTag("test_world_hud_top_bar"),
                    )

                    if (showBanner) {
                        WorldTopCenterBannerSlot(
                            activeTopBanner = TopCenterBannerKind.REGION_BORDER_GUARD,
                            zenMode = false,
                            hudTopClearance = hudTopClearance,
                            topBannerMaxWidth = (viewportWidth - 24.dp).coerceAtLeast(200.dp),
                            onHeightChanged = { topBannerHeightPx = it },
                            host = app.host,
                            renderer = renderer,
                            wornHuds = emptyList(),
                            displayedHud = null,
                            hudScalePercent = 100,
                            onHudScalePercentChange = {},
                            onExitHudEditLayoutMode = {},
                            hasCustom2dHudPositions = false,
                            onReset2dHudLayout = {},
                            onExitHud2dEditLayoutMode = {},
                            onCancelDiagnosticPick = {},
                            mcpStatus = McpRuntimeStatus.Stopped,
                            mcpKillSwitchEngaged = false,
                            mcpPendingApprovals = emptyList(),
                            mcpKillChipFocusRequester = mcpFocusRequester,
                            renderBackendStatus = RenderBackendStatus(),
                            onOpenGraphicsSettings = {},
                            miniMapState = MiniMapState(),
                            autoPilotState = AutoPilotState.Idle,
                            captureStatus = null,
                            captureInProgress = false,
                            onDismissCaptureStatus = {},
                            onResumeFreezeFrame = {},
                            camMode = CameraMode.ORBIT,
                            camFocusTarget = null,
                            regionBorderGuard = borderWarning,
                            vehicleAutoSlowEnabled = true,
                            vehicleAutoSlowTriggered = false,
                            onToggleVehicleAutoSlow = {},
                            griefPanicShield = GriefPanicShieldState(),
                            griefGuardState = GriefGuardState(),
                            onOpenGriefGuardTray = {},
                        )
                    }

                    WorldMovementPadOverlay(
                        host = app.host,
                        isConnected = true,
                        bottomSlots = bottomSlots,
                        extraHudPadH = 0.dp,
                        trailingDrawerClearance = 0.dp,
                        hudBottomClearance = hudBottomClearance,
                        hudEditLayoutMode = false,
                        useExternalPlacement = false,
                        hardwareInputEnabled = false,
                        chatMiniFeedExpanded = false,
                        movementPadRevealed = true,
                        onMovementPadRevealedChange = {},
                        movementControlStyle = MovementControlStyle.JOYSTICK,
                        camMode = CameraMode.ORBIT,
                        alwaysRun = false,
                        rlvaCanAlwaysRun = true,
                        hapticsEnabled = false,
                        joystickHorizontalMode = JoystickHorizontalMode.TURN,
                        isNarrowActionStack = isNarrow,
                        joystickDiameter = computeJoystickDiameter(viewportWidth, viewportHeight),
                        dpadButtonSize = computeDpadButtonSizeDp(viewportWidth, viewportHeight),
                        movementButtonSize = HUD_MIN_TOUCH_TARGET,
                        movementSpacing = 6.dp,
                        onTouchJoystickStateChange = {},
                        onPulseForwardStep = {},
                        onPulseTurnStep = {},
                        onPulseStrafeStep = {},
                        fwdInteraction = fwd,
                        leftInteraction = left,
                        rightInteraction = right,
                        backInteraction = back,
                        onSizeChanged = { _, _ -> },
                        isSeated = true,
                        scriptControls = capturedVehicleControls,
                        vehicleCockpitState = VehicleCockpitControlState(),
                        vehicleTelemetry = VehicleTelemetrySnapshot(horizontalSpeedMps = 11.2f, headingDegrees = 90, altitudeMeters = 25f),
                        regionBorderGuard = borderWarning,
                        vehicleCockpitBudget = budget,
                    )

                    Box(
                        modifier = Modifier
                            .align(bottomSlots.camFlyAlignment)
                            .padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = hudBottomClearance)
                            .testTag("test_action_cluster_slot"),
                    ) {
                        WorldCamFlyActionCluster(
                            host = app.host,
                            renderer = renderer,
                            bottomSlots = bottomSlots,
                            extraHudPadH = 0.dp,
                            trailingDrawerClearance = 0.dp,
                            hudBottomClearance = hudBottomClearance,
                            useExternalPlacement = true,
                            inputEnabled = true,
                            chatMiniFeedExpanded = false,
                            displayedHud = null,
                            rlvaCanShowHud = true,
                            hudPanExpanded = false,
                            onHudPanExpandedChange = {},
                            hudEditLayoutMode = false,
                            onHudEditLayoutModeChange = {},
                            onHudScalePercentChange = {},
                            isNarrowActionStack = isNarrow,
                            actionChipMinHeight = HUD_MIN_TOUCH_TARGET,
                            actionSpacing = 6.dp,
                            actionClusterScale = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
                            isSeated = true,
                            isFlying = false,
                            isConnected = true,
                            isGroundSitting = false,
                            parcelAllowsFly = true,
                            rlvaCanFly = true,
                            rlvaCanSitGround = true,
                            rlvaCanUnsit = true,
                            hapticsEnabled = false,
                            scriptControls = capturedVehicleControls,
                            upInteraction = up,
                            downInteraction = down,
                            onPulseVerticalStep = {},
                            onCancelVerticalStep = {},
                            camMode = CameraMode.ORBIT,
                            touchFirePressed = false,
                            onTouchFirePressedChange = {},
                            camControlsExpanded = false,
                            onToggleCameraControls = {},
                            isCameraDecoupled = false,
                            localHoverHeight = 0f,
                            visibleHudIds = emptyList(),
                            wornHuds = emptyList(),
                            detachedSessionHuds = emptyList(),
                            onOpenHudMenu = {},
                            onSizeChanged = { _, _ -> },
                        )
                    }
                }
            }
        }

        val viewports = listOf(
            360.dp to 800.dp,
            390.dp to 844.dp,
            640.dp to 360.dp,
            844.dp to 390.dp,
        )
        for ((w, h) in viewports) {
            composeRule.runOnIdle {
                viewportWidth = w
                viewportHeight = h
                showBanner = true
            }
            composeRule.waitForIdle()

            val cockpitBounds = composeRule.onNodeWithTag("world_vehicle_cockpit_overlay").getUnclippedBoundsInRoot()
            val actionBounds = composeRule.onNodeWithTag("test_action_cluster_slot").getUnclippedBoundsInRoot()
            val topBarBounds = composeRule.onNodeWithTag("test_world_hud_top_bar").getUnclippedBoundsInRoot()
            val bannerBounds = composeRule.onNodeWithTag("world_region_border_guard_banner").getUnclippedBoundsInRoot()

            assertTrue(
                "${w}x$h: VehicleCockpitOverlay ($cockpitBounds) must be disjoint from ACTION_CLUSTER ($actionBounds)",
                cockpitBounds.isDisjointFrom(actionBounds),
            )
            assertTrue(
                "${w}x$h: VehicleCockpitOverlay top (${cockpitBounds.top}) must clear WorldHudTopOverlay bottom (${topBarBounds.bottom})",
                cockpitBounds.top >= topBarBounds.bottom - 0.5.dp,
            )
            assertTrue(
                "${w}x$h: VehicleCockpitOverlay top (${cockpitBounds.top}) must clear RegionBorderGuardBanner bottom (${bannerBounds.bottom})",
                cockpitBounds.top >= bannerBounds.bottom - 0.5.dp,
            )
        }
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun returnToCockpitChipAndTopBannerAutoSlowChipScaleAcrossMovementPadScaleRange() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val renderer = FakeWorldRenderEngine()
        var movementScale by mutableFloatStateOf(HudOverlayLayoutSettings.MIN_CLUSTER_SCALE)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                val fwd = remember { MutableInteractionSource() }
                val left = remember { MutableInteractionSource() }
                val right = remember { MutableInteractionSource() }
                val back = remember { MutableInteractionSource() }
                val mcpFocusRequester = remember { FocusRequester() }
                Box(modifier = Modifier.size(width = 640.dp, height = 480.dp)) {
                    WorldTopCenterBannerSlot(
                        activeTopBanner = TopCenterBannerKind.REGION_BORDER_GUARD,
                        zenMode = false,
                        hudTopClearance = HUD_MIN_TOP_BAR_HEIGHT,
                        topBannerMaxWidth = 600.dp,
                        movementPadScale = movementScale,
                        onHeightChanged = {},
                        host = app.host,
                        renderer = renderer,
                        wornHuds = emptyList(),
                        displayedHud = null,
                        hudScalePercent = 100,
                        onHudScalePercentChange = {},
                        onExitHudEditLayoutMode = {},
                        hasCustom2dHudPositions = false,
                        onReset2dHudLayout = {},
                        onExitHud2dEditLayoutMode = {},
                        onCancelDiagnosticPick = {},
                        mcpStatus = McpRuntimeStatus.Stopped,
                        mcpKillSwitchEngaged = false,
                        mcpPendingApprovals = emptyList(),
                        mcpKillChipFocusRequester = mcpFocusRequester,
                        renderBackendStatus = RenderBackendStatus(),
                        onOpenGraphicsSettings = {},
                        miniMapState = MiniMapState(),
                        autoPilotState = AutoPilotState.Idle,
                        captureStatus = null,
                        captureInProgress = false,
                        onDismissCaptureStatus = {},
                        onResumeFreezeFrame = {},
                        camMode = CameraMode.ORBIT,
                        camFocusTarget = null,
                        regionBorderGuard = borderWarning,
                        vehicleAutoSlowEnabled = true,
                        vehicleAutoSlowTriggered = false,
                        onToggleVehicleAutoSlow = {},
                        griefPanicShield = GriefPanicShieldState(),
                        griefGuardState = GriefGuardState(),
                        onOpenGriefGuardTray = {},
                    )

                    WorldMovementPadOverlay(
                        host = app.host,
                        isConnected = true,
                        bottomSlots = WorldHudSlotLayout.resolve(ThumbstickPlacement.LEFT),
                        extraHudPadH = 0.dp,
                        trailingDrawerClearance = 0.dp,
                        hudBottomClearance = 0.dp,
                        hudEditLayoutMode = false,
                        hardwareInputEnabled = false,
                        chatMiniFeedExpanded = false,
                        movementPadRevealed = true,
                        onMovementPadRevealedChange = {},
                        movementControlStyle = MovementControlStyle.JOYSTICK,
                        camMode = CameraMode.ORBIT,
                        alwaysRun = false,
                        rlvaCanAlwaysRun = true,
                        hapticsEnabled = false,
                        joystickHorizontalMode = JoystickHorizontalMode.TURN,
                        isNarrowActionStack = false,
                        joystickDiameter = computeJoystickDiameter(640.dp, 480.dp, movementScale),
                        dpadButtonSize = computeDpadButtonSizeDp(640.dp, 480.dp, movementScale),
                        movementButtonSize = computeScaledTouchTargetDp(movementScale),
                        movementSpacing = computeScaledHudSpacingDp(6.dp, movementScale),
                        onTouchJoystickStateChange = {},
                        onPulseForwardStep = {},
                        onPulseTurnStep = {},
                        onPulseStrafeStep = {},
                        fwdInteraction = fwd,
                        leftInteraction = left,
                        rightInteraction = right,
                        backInteraction = back,
                        onSizeChanged = { _, _ -> },
                        isSeated = true,
                        scriptControls = capturedVehicleControls,
                        vehicleCockpitState = VehicleCockpitControlState(preferStandardPad = true),
                        movementPadScale = movementScale,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        fun measure(tag: String, hasIcon: Boolean): Triple<Dp, Dp, Dp?> {
            val touchH = composeRule.onNodeWithTag(tag, useUnmergedTree = true).assertIsDisplayed().getUnclippedBoundsInRoot().height
            val pillH = composeRule.onNode(
                hasTestTag(HUD_CHIP_VISUAL_SURFACE_TEST_TAG) and hasAnyAncestor(hasTestTag(tag)),
                useUnmergedTree = true,
            ).getUnclippedBoundsInRoot().height
            val iconH = if (hasIcon) {
                composeRule.onNode(
                    hasTestTag(HUD_CHIP_ICON_TEST_TAG) and hasAnyAncestor(hasTestTag(tag)),
                    useUnmergedTree = true,
                ).getUnclippedBoundsInRoot().height
            } else {
                null
            }
            return Triple(touchH, pillH, iconH)
        }

        val return075 = measure("world_vehicle_cockpit_return_button", hasIcon = true)
        val banner075 = measure("world_region_border_guard_auto_slow_toggle", hasIcon = false)

        composeRule.runOnIdle { movementScale = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE }
        composeRule.waitForIdle()
        val return100 = measure("world_vehicle_cockpit_return_button", hasIcon = true)
        val banner100 = measure("world_region_border_guard_auto_slow_toggle", hasIcon = false)

        composeRule.runOnIdle { movementScale = HudOverlayLayoutSettings.MAX_CLUSTER_SCALE }
        composeRule.waitForIdle()
        val return140 = measure("world_vehicle_cockpit_return_button", hasIcon = true)
        val banner140 = measure("world_region_border_guard_auto_slow_toggle", hasIcon = false)

        // Return-to-cockpit chip (#16)
        assertTrue("Return chip touch target at 0.75x must be >= 48.dp", return075.first >= HUD_MIN_TOUCH_TARGET - 0.5.dp)
        assertTrue("Return chip touch target must grow at 1.40x", return140.first > return100.first + 4.dp)
        assertTrue("Return chip visual pill must grow 0.75x -> 1.0x", return100.second > return075.second + 4.dp)
        assertTrue("Return chip visual pill must grow 1.0x -> 1.40x", return140.second > return100.second + 4.dp)
        assertTrue("Return chip icon must grow 0.75x -> 1.0x", requireNotNull(return100.third) > requireNotNull(return075.third) + 2.dp)
        assertTrue("Return chip icon must grow 1.0x -> 1.40x", requireNotNull(return140.third) > requireNotNull(return100.third) + 2.dp)

        // RegionBorderGuardBanner chip via WorldTopCenterBannerSlot
        assertTrue("Banner chip touch target at 0.75x must be >= 48.dp", banner075.first >= HUD_MIN_TOUCH_TARGET - 0.5.dp)
        assertTrue("Banner chip touch target must grow at 1.40x", banner140.first > banner100.first + 4.dp)
        assertTrue("Banner chip visual pill must grow 0.75x -> 1.0x", banner100.second > banner075.second + 4.dp)
        assertTrue("Banner chip visual pill must grow 1.0x -> 1.40x", banner140.second > banner100.second + 4.dp)
    }
}

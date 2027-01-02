package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import app.linkpoint.core.RegionBorderGuardState
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ScriptControlState
import app.linkpoint.core.net.AgentControl
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.viewer.data.ThumbstickPlacement
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.ExternalPresentationState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorldTouchCockpitFoldableComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun shouldUseRowForCameraTrackpadPane_evaluatesPerPaneWidthWhenFoldableSplitActive() {
        // Without foldable pane width, 600dp window uses row for both standard and vehicle modes.
        assertTrue(
            shouldUseRowForCameraTrackpadPane(
                maxWidth = 600.dp,
                vehicleCockpitActive = false,
                effectiveFontScale = 1.0f,
            ),
        )
        assertTrue(
            shouldUseRowForCameraTrackpadPane(
                maxWidth = 600.dp,
                vehicleCockpitActive = true,
                effectiveFontScale = 1.0f,
            ),
        )

        // With 600dp BOOK half-pane width (288dp), per-pane width is below both thresholds.
        assertFalse(
            shouldUseRowForCameraTrackpadPane(
                maxWidth = 600.dp,
                vehicleCockpitActive = false,
                effectiveFontScale = 1.0f,
                foldablePaneWidthDp = 288.dp,
            ),
        )
        assertFalse(
            shouldUseRowForCameraTrackpadPane(
                maxWidth = 600.dp,
                vehicleCockpitActive = true,
                effectiveFontScale = 1.0f,
                foldablePaneWidthDp = 288.dp,
            ),
        )

        // On a wide foldable whose per-pane width reaches 440dp, row mode is permitted.
        assertTrue(
            shouldUseRowForCameraTrackpadPane(
                maxWidth = 900.dp,
                vehicleCockpitActive = true,
                effectiveFontScale = 1.0f,
                foldablePaneWidthDp = 440.dp,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h900dp-port")
    fun cameraTrackpadPane_inBookPosture_splitsDriveDeckAndTrackpadAcrossHingeAndHonorsPlacement() {
        val densityPx = composeRule.density.density
        val hingeLeftPx = (292f * densityPx).toInt()
        val hingeRightPx = (308f * densityPx).toInt()
        val screenHeightPx = (900f * densityPx).toInt()
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(hingeLeftPx, 0, hingeRightPx, screenHeightPx),
            isSeparating = true,
        )
        var placement by mutableStateOf(ThumbstickPlacement.LEFT)
        val cameraRig = CameraRig()

        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides bookPosture) {
                LinkpointTheme(palette = Palettes.byKey("ink")) {
                    val interactions = remember { TouchCockpitDriveInteractions() }
                    CameraTrackpadPane(
                        cameraRig = cameraRig,
                        bodyYawRadiansProvider = { 0f },
                        showWornHuds = false,
                        worldKeyboardFocusActive = false,
                        driveState = TouchCockpitDriveState(
                            isSeated = true,
                            thumbstickPlacement = placement,
                            scriptControls = ScriptControlState(
                                capturedMask = AgentControl.AT_POS or AgentControl.TURN_LEFT or AgentControl.TURN_RIGHT,
                                passOnMask = 0L,
                            ),
                        ),
                        driveCallbacks = TouchCockpitDriveCallbacks(),
                        driveInteractions = interactions,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val hingeBounds = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        val leftDriveBounds = composeRule.onNodeWithTag("world_touch_cockpit_drive_deck").getUnclippedBoundsInRoot()
        val leftTrackpadBounds = composeRule.onNodeWithTag("world_touch_cockpit_trackpad_surface").getUnclippedBoundsInRoot()

        assertTrue(
            "LEFT placement: drive deck right (${leftDriveBounds.right}) must stay left of hinge (${hingeBounds.left})",
            leftDriveBounds.right <= hingeBounds.left + 1.dp,
        )
        assertTrue(
            "LEFT placement: trackpad left (${leftTrackpadBounds.left}) must stay right of hinge (${hingeBounds.right})",
            leftTrackpadBounds.left >= hingeBounds.right - 1.dp,
        )

        // Flip to RIGHT placement and verify panes swap cleanly across the hinge.
        composeRule.runOnIdle {
            placement = ThumbstickPlacement.RIGHT
        }
        composeRule.waitForIdle()

        val rightDriveBounds = composeRule.onNodeWithTag("world_touch_cockpit_drive_deck").getUnclippedBoundsInRoot()
        val rightTrackpadBounds = composeRule.onNodeWithTag("world_touch_cockpit_trackpad_surface").getUnclippedBoundsInRoot()
        assertTrue(
            "RIGHT placement: trackpad right (${rightTrackpadBounds.right}) must stay left of hinge (${hingeBounds.left})",
            rightTrackpadBounds.right <= hingeBounds.left + 1.dp,
        )
        assertTrue(
            "RIGHT placement: drive deck left (${rightDriveBounds.left}) must stay right of hinge (${hingeBounds.right})",
            rightDriveBounds.left >= hingeBounds.right - 1.dp,
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun worldTouchCockpit_inTabletopPosture_keepsHeaderAndControlsClearOfHorizontalHinge() {
        val densityPx = composeRule.density.density
        val screenWidthPx = (600f * densityPx).toInt()
        val hingeTopPx = (392f * densityPx).toInt()
        val hingeBottomPx = (408f * densityPx).toInt()
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(0, hingeTopPx, screenWidthPx, hingeBottomPx),
            isSeparating = true,
        )
        val cameraRig = CameraRig()

        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides tabletopPosture) {
                LinkpointTheme(palette = Palettes.byKey("ink")) {
                    WorldTouchCockpit(
                        presentationState = ExternalPresentationState(
                            activeDisplayName = "External Display",
                        ),
                        cameraRig = cameraRig,
                        bodyYawRadiansProvider = { 0f },
                        onToggleShowWornHuds = {},
                        onExitTheaterMode = {},
                        chatContent = { Text("Chat", modifier = Modifier.testTag("test_chat_content")) },
                        radarContent = { Text("Radar", modifier = Modifier.testTag("test_radar_content")) },
                        inventoryContent = { Text("Inventory", modifier = Modifier.testTag("test_inventory_content")) },
                        phototoolsContent = { Text("Phototools", modifier = Modifier.testTag("test_phototools_content")) },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val hingeBounds = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        val headerBounds = composeRule.onNodeWithTag("world_touch_cockpit_header").getUnclippedBoundsInRoot()
        val trackpadTabBounds = composeRule.onNodeWithTag("world_touch_cockpit_tab_trackpad").getUnclippedBoundsInRoot()
        val trackpadBounds = composeRule.onNodeWithTag("world_touch_cockpit_trackpad_surface").getUnclippedBoundsInRoot()
        val driveDeckBounds = composeRule.onNodeWithTag("world_touch_cockpit_drive_deck").getUnclippedBoundsInRoot()
        val compactControlsBounds =
            composeRule.onNodeWithTag("world_touch_cockpit_compact_bottom_controls").getUnclippedBoundsInRoot()

        assertTrue(
            "TABLETOP TRACKPAD header bottom (${headerBounds.bottom}) must stay above hinge top (${hingeBounds.top})",
            headerBounds.bottom <= hingeBounds.top + 1.dp,
        )
        assertTrue(
            "TABLETOP TRACKPAD tab strip bottom (${trackpadTabBounds.bottom}) must stay above hinge top (${hingeBounds.top})",
            trackpadTabBounds.bottom <= hingeBounds.top + 1.dp,
        )
        assertTrue(
            "TABLETOP TRACKPAD surface bottom (${trackpadBounds.bottom}) must stay above hinge top (${hingeBounds.top})",
            trackpadBounds.bottom <= hingeBounds.top + 1.dp,
        )
        assertTrue(
            "TABLETOP TRACKPAD drive deck top (${driveDeckBounds.top}) must stay below hinge bottom (${hingeBounds.bottom})",
            driveDeckBounds.top >= hingeBounds.bottom - 1.dp,
        )
        assertTrue(
            "TABLETOP TRACKPAD compact controls top (${compactControlsBounds.top}) must stay below hinge bottom (${hingeBounds.bottom})",
            compactControlsBounds.top >= hingeBounds.bottom - 1.dp,
        )

        // Switching to a non-trackpad tab in TABLETOP posture routes through the root two-pane scaffold.
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_tab_chat").performClick()
        composeRule.waitForIdle()

        val chatHingeBounds = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        val chatHeaderBounds = composeRule.onNodeWithTag("world_touch_cockpit_header").getUnclippedBoundsInRoot()
        val chatTabBounds = composeRule.onNodeWithTag("world_touch_cockpit_tab_chat").getUnclippedBoundsInRoot()
        val chatContentBounds = composeRule.onNodeWithTag("world_touch_cockpit_content").getUnclippedBoundsInRoot()
        val _ = composeRule.onNodeWithTag("test_chat_content").assertIsDisplayed()

        assertTrue(
            "TABLETOP CHAT header bottom (${chatHeaderBounds.bottom}) must stay above hinge top (${chatHingeBounds.top})",
            chatHeaderBounds.bottom <= chatHingeBounds.top + 1.dp,
        )
        assertTrue(
            "TABLETOP CHAT tab strip bottom (${chatTabBounds.bottom}) must stay above hinge top (${chatHingeBounds.top})",
            chatTabBounds.bottom <= chatHingeBounds.top + 1.dp,
        )
        assertTrue(
            "TABLETOP CHAT content top (${chatContentBounds.top}) must stay below hinge bottom (${chatHingeBounds.bottom})",
            chatContentBounds.top >= chatHingeBounds.bottom - 1.dp,
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h900dp-port")
    fun worldTouchCockpit_preservesFlatLayoutAndSelectedTabAcrossLivePostureTransitions() {
        val densityPx = composeRule.density.density
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx((292f * densityPx).toInt(), 0, (308f * densityPx).toInt(), (900f * densityPx).toInt()),
            isSeparating = true,
        )
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(0, (442f * densityPx).toInt(), (600f * densityPx).toInt(), (458f * densityPx).toInt()),
            isSeparating = true,
        )
        var activePosture by mutableStateOf(WindowPostureState.FLAT)
        val cameraRig = CameraRig()

        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides activePosture) {
                LinkpointTheme(palette = Palettes.byKey("ink")) {
                    WorldTouchCockpit(
                        presentationState = ExternalPresentationState(
                            activeDisplayName = "External Display",
                        ),
                        cameraRig = cameraRig,
                        bodyYawRadiansProvider = { 0f },
                        onToggleShowWornHuds = {},
                        onExitTheaterMode = {},
                        chatContent = {
                            var draft by remember { mutableStateOf("") }
                            Column {
                                Text("Chat", modifier = Modifier.testTag("test_chat_content"))
                                TextField(
                                    value = draft,
                                    onValueChange = { draft = it },
                                    modifier = Modifier.testTag("test_chat_input"),
                                )
                            }
                        },
                        radarContent = { Text("Radar", modifier = Modifier.testTag("test_radar_content")) },
                        inventoryContent = { Text("Inventory", modifier = Modifier.testTag("test_inventory_content")) },
                        phototoolsContent = { Text("Phototools", modifier = Modifier.testTag("test_phototools_content")) },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // FLAT posture has no hinge spacer.
        assertEquals(0, composeRule.onAllNodesWithTag("posture_hinge_spacer").fetchSemanticsNodes().size)
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_trackpad_surface").assertIsDisplayed()

        // Switch to CHAT tab in FLAT posture and focus the live TextField.
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_tab_chat").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("test_chat_content").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("test_chat_input").requestFocus()
        composeRule.onNodeWithTag("test_chat_input").performTextInput("Hello foldable")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("test_chat_input").assertIsFocused().assertTextContains("Hello foldable")

        // Transition FLAT -> BOOK: CHAT tab stays selected, hinge spacer appears, and focus/text survive.
        composeRule.runOnIdle { activePosture = bookPosture }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("posture_hinge_spacer").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("test_chat_content").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("test_chat_input").assertIsFocused().assertTextContains("Hello foldable")

        // Transition BOOK -> TABLETOP: CHAT tab stays selected, hinge spacer remains, and focus/text survive.
        composeRule.runOnIdle { activePosture = tabletopPosture }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("posture_hinge_spacer").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("test_chat_content").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("test_chat_input").assertIsFocused().assertTextContains("Hello foldable")

        // Transition TABLETOP -> FLAT: CHAT tab stays selected, hinge spacer disappears, and focus/text survive.
        composeRule.runOnIdle { activePosture = WindowPostureState.FLAT }
        composeRule.waitForIdle()
        assertEquals(0, composeRule.onAllNodesWithTag("posture_hinge_spacer").fetchSemanticsNodes().size)
        val _ = composeRule.onNodeWithTag("test_chat_content").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("test_chat_input").assertIsFocused().assertTextContains("Hello foldable")
    }

    @Test
    @Config(qualifiers = "w600dp-h900dp-port")
    fun vehicleCockpitOverlay_clampsWidthToBookHalfPaneAndPreservesTouchTargets() {
        val densityPx = composeRule.density.density
        val hingeLeftPx = (288f * densityPx).toInt()
        val hingeRightPx = (312f * densityPx).toInt()
        val screenHeightPx = (900f * densityPx).toInt()
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(hingeLeftPx, 0, hingeRightPx, screenHeightPx),
            isSeparating = true,
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides bookPosture) {
                LinkpointTheme(palette = Palettes.byKey("ink")) {
                    Box(modifier = Modifier.fillMaxSize()) {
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

        val overlayBounds = composeRule.onNodeWithTag("world_vehicle_cockpit_overlay").getUnclippedBoundsInRoot()
        val overlayWidth = overlayBounds.right - overlayBounds.left
        assertTrue(
            "VehicleCockpitOverlay width ($overlayWidth) must clamp to <= 288.dp BOOK leading pane width",
            overlayWidth <= 288.dp + 1.dp,
        )
        assertTrue(
            "VehicleCockpitOverlay right edge (${overlayBounds.right}) must not cross BOOK hinge start (288.dp)",
            overlayBounds.right <= 288.dp + 1.dp,
        )

        listOf(
            "vehicle_cockpit_throttle_forward",
            "vehicle_cockpit_throttle_stop",
            "vehicle_cockpit_throttle_reverse",
            "vehicle_cockpit_steer_left",
            "vehicle_cockpit_steer_right",
            "vehicle_cockpit_trim_left",
            "vehicle_cockpit_trim_center",
            "vehicle_cockpit_trim_right",
        ).forEach { tag ->
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.assertWidthIsAtLeast(HUD_MIN_TOUCH_TARGET)
            val _ = node.assertHeightIsAtLeast(HUD_MIN_TOUCH_TARGET)
            val bounds = node.getUnclippedBoundsInRoot()
            assertTrue(
                "$tag right edge (${bounds.right}) must stay within clamped overlay right edge (${overlayBounds.right})",
                bounds.right <= overlayBounds.right + 1.dp,
            )
        }
    }
}

package app.linkpoint.viewer.ui

import android.app.Activity
import android.os.Build
import android.view.KeyEvent
import android.view.WindowManager
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ScriptControlState
import app.linkpoint.core.scene.CameraLookPreferences
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.JoystickHorizontalMode
import app.linkpoint.viewer.data.MovementControlStyle
import app.linkpoint.viewer.data.ThumbstickPlacement
import app.linkpoint.viewer.input.InputConfig
import app.linkpoint.viewer.input.WorldInputController
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.themedBorderTint
import app.linkpoint.viewer.ui.components.DpadCaptureActiveKey
import app.linkpoint.viewer.ui.components.resolveThemedDividerStyle
import app.linkpoint.viewer.ui.components.shouldDrawHudIconButtonExplicitBorder
import app.linkpoint.viewer.world.ExternalPresentationDisplay
import app.linkpoint.viewer.world.ExternalPresentationPolicy
import app.linkpoint.viewer.world.ExternalPresentationState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import kotlin.math.PI
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@RunWith(RobolectricTestRunner::class)
class WorldPresentationAndCockpitTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `ExternalPresentationPolicy handles connect, theater toggle, surface ready, and hot-unplug auto-restore`() {
        val display = ExternalPresentationDisplay(
            displayId = 2,
            name = "USB-C Monitor",
            widthPx = 1920,
            heightPx = 1080,
            refreshRateHz = 60f,
        )
        var state = ExternalPresentationState()
        assertFalse(state.hasExternalDisplay)
        assertFalse(state.isPresentingExternally)

        // Enabling theater mode without any external display stays disabled.
        state = ExternalPresentationPolicy.setTheaterModeEnabled(state, enabled = true)
        assertFalse(state.isPresentingExternally)

        // Connecting external display exposes it in state.
        state = ExternalPresentationPolicy.onAvailableDisplaysChanged(state, listOf(display))
        assertTrue(state.hasExternalDisplay)
        assertFalse(state.isPresentingExternally)

        // Enabling Theater Mode activates the connected display.
        state = ExternalPresentationPolicy.setTheaterModeEnabled(state, enabled = true)
        assertTrue(state.isPresentingExternally)
        assertEquals(2, state.activeDisplayId)
        assertEquals("USB-C Monitor", state.activeDisplayName)
        assertEquals("1920×1080", state.activeResolutionLabel)
        assertFalse(state.externalSurfaceReady)

        // Surface ready updates dimensions.
        state = ExternalPresentationPolicy.onSurfaceReadyChanged(state, ready = true, widthPx = 2560, heightPx = 1440)
        assertTrue(state.externalSurfaceReady)
        assertEquals("2560×1440", state.activeResolutionLabel)

        // Hot-unplugging the active display disables Theater Mode cleanly.
        state = ExternalPresentationPolicy.onAvailableDisplaysChanged(state, emptyList())
        assertFalse(state.hasExternalDisplay)
        assertFalse(state.isPresentingExternally)
        assertNull(state.activeDisplayId)
        assertFalse(state.externalSurfaceReady)
    }

    @Test
    @Suppress("DEPRECATION")
    fun `ExternalPresentationPolicy configures edge-to-edge, immersive bars, contrast scrims, and API 29 vs 30+ cutout modes`() {
        assertEquals(
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES,
            ExternalPresentationPolicy.resolveDisplayCutoutMode(Build.VERSION_CODES.Q),
        )
        assertEquals(
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS,
            ExternalPresentationPolicy.resolveDisplayCutoutMode(Build.VERSION_CODES.R),
        )
        assertEquals(
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS,
            ExternalPresentationPolicy.resolveDisplayCutoutMode(Build.VERSION_CODES.VANILLA_ICE_CREAM),
        )

        val activity = Robolectric.buildActivity(Activity::class.java).create().get()
        val window = activity.window

        // API 29: short-edges cutout mode, contrast scrims disabled, transient immersive bars.
        window.isStatusBarContrastEnforced = true
        window.isNavigationBarContrastEnforced = true
        window.attributes = WindowManager.LayoutParams().apply {
            val _ = copyFrom(window.attributes)
            flags = flags or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
        }
        val expectedFlags = window.attributes.flags

        ExternalPresentationPolicy.configurePresentationWindow(
            window = window,
            view = window.decorView,
            sdkInt = Build.VERSION_CODES.Q,
        )
        assertEquals(
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES,
            window.attributes.layoutInDisplayCutoutMode,
        )
        assertEquals(expectedFlags, window.attributes.flags)
        assertFalse(window.isStatusBarContrastEnforced)
        assertFalse(window.isNavigationBarContrastEnforced)
        assertEquals(
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE,
            WindowCompat.getInsetsController(window, window.decorView).systemBarsBehavior,
        )

        // API 30-34: always cutout mode, contrast scrims disabled.
        window.isStatusBarContrastEnforced = true
        window.isNavigationBarContrastEnforced = true
        window.attributes = WindowManager.LayoutParams().apply {
            val _ = copyFrom(window.attributes)
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
        }
        ExternalPresentationPolicy.configurePresentationWindow(
            window = window,
            view = window.decorView,
            sdkInt = Build.VERSION_CODES.R,
        )
        assertEquals(
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS,
            window.attributes.layoutInDisplayCutoutMode,
        )
        assertEquals(expectedFlags, window.attributes.flags)
        assertFalse(window.isStatusBarContrastEnforced)
        assertFalse(window.isNavigationBarContrastEnforced)

        // API 35+: always cutout mode, deprecated contrast scrim setters skipped.
        window.isStatusBarContrastEnforced = true
        window.isNavigationBarContrastEnforced = true
        window.attributes = WindowManager.LayoutParams().apply {
            val _ = copyFrom(window.attributes)
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
        }
        ExternalPresentationPolicy.configurePresentationWindow(
            window = window,
            view = window.decorView,
            sdkInt = Build.VERSION_CODES.VANILLA_ICE_CREAM,
        )
        assertEquals(
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS,
            window.attributes.layoutInDisplayCutoutMode,
        )
        assertTrue(window.isStatusBarContrastEnforced)
        assertTrue(window.isNavigationBarContrastEnforced)
    }

    @Test
    fun `WorldTouchCockpit renders controls, toggles HUD projection, switches tabs, and drives CameraRig`() {
        val cameraRig = CameraRig()
        val initialYaw = cameraRig.yaw
        val initialDistance = cameraRig.distance
        var state by mutableStateOf(
            ExternalPresentationState(
                availableDisplays = listOf(
                    ExternalPresentationDisplay(
                        displayId = 3,
                        name = "AR Glasses",
                        widthPx = 1920,
                        heightPx = 1080,
                        refreshRateHz = 60f,
                    ),
                ),
                theaterModeEnabled = true,
                activeDisplayId = 3,
                activeDisplayName = "AR Glasses",
                activeDisplayWidthPx = 1920,
                activeDisplayHeightPx = 1080,
                showWornHudsOnExternalDisplay = false,
                externalSurfaceReady = true,
            ),
        )
        var exitClicked = false
        var radarSelectedCount = 0

        composeRule.setContent {
            MaterialTheme {
                WorldTouchCockpit(
                    presentationState = state,
                    cameraRig = cameraRig,
                    bodyYawRadiansProvider = { 0f },
                    onToggleShowWornHuds = { show ->
                        state = state.copy(showWornHudsOnExternalDisplay = show)
                    },
                    onExitTheaterMode = { exitClicked = true },
                    chatContent = { Text("Mock Chat Pane") },
                    radarContent = { Text("Mock Radar Pane") },
                    inventoryContent = { Text("Mock Inventory Pane") },
                    phototoolsContent = { Text("Mock Phototools Pane") },
                    onSelectRadarTab = { radarSelectedCount++ },
                )
            }
        }

        composeRule.onNodeWithTag("world_touch_cockpit").assertIsDisplayed()
        composeRule.onNodeWithText("AR Glasses • 1920×1080").assertIsDisplayed()

        // Toggle HUD projection on external display.
        assertFalse(state.showWornHudsOnExternalDisplay)
        composeRule.onNodeWithTag("world_touch_cockpit_hud_toggle").performClick()
        composeRule.waitForIdle()
        assertTrue(state.showWornHudsOnExternalDisplay)

        // Dragging on the trackpad orbits the camera rig.
        composeRule.onNodeWithTag("world_touch_cockpit_trackpad_surface").performTouchInput {
            swipe(
                start = Offset(centerX - 60f, centerY),
                end = Offset(centerX + 60f, centerY - 30f),
                durationMillis = 120L,
            )
        }
        composeRule.waitForIdle()
        assertNotEquals("Trackpad drag should orbit camera yaw", initialYaw, cameraRig.yaw, 0.0001f)

        // Zoom in button decreases camera distance.
        composeRule.onNodeWithTag("world_touch_cockpit_zoom_in").performClick()
        composeRule.waitForIdle()
        assertTrue("Zoom in should decrease camera distance", cameraRig.distance < initialDistance)

        // Switch across Chat, Radar, Inventory, and Phototools tabs.
        composeRule.onNodeWithTag("world_touch_cockpit_tab_chat").performClick()
        composeRule.onNodeWithText("Mock Chat Pane").assertIsDisplayed()

        composeRule.onNodeWithTag("world_touch_cockpit_tab_radar").performClick()
        composeRule.onNodeWithText("Mock Radar Pane").assertIsDisplayed()
        assertEquals(1, radarSelectedCount)

        composeRule.onNodeWithTag("world_touch_cockpit_tab_inventory").performClick()
        composeRule.onNodeWithText("Mock Inventory Pane").assertIsDisplayed()

        composeRule.onNodeWithTag("world_touch_cockpit_tab_phototools").performClick()
        composeRule.onNodeWithText("Mock Phototools Pane").assertIsDisplayed()

        // Exit Theater Mode callback fires.
        composeRule.onNodeWithTag("world_touch_cockpit_exit_button").performClick()
        composeRule.waitForIdle()
        assertTrue(exitClicked)
    }

    @Test
    fun `WorldTouchCockpit trackpad exposes TalkBack customActions that orbit, zoom, and reset CameraRig`() {
        val cameraRig = CameraRig()
        val state = ExternalPresentationState(
            availableDisplays = listOf(
                ExternalPresentationDisplay(
                    displayId = 3,
                    name = "AR Glasses",
                    widthPx = 1920,
                    heightPx = 1080,
                    refreshRateHz = 60f,
                ),
            ),
            theaterModeEnabled = true,
            activeDisplayId = 3,
            activeDisplayName = "AR Glasses",
            activeDisplayWidthPx = 1920,
            activeDisplayHeightPx = 1080,
            showWornHudsOnExternalDisplay = false,
            externalSurfaceReady = true,
        )

        composeRule.setContent {
            MaterialTheme {
                WorldTouchCockpit(
                    presentationState = state,
                    cameraRig = cameraRig,
                    bodyYawRadiansProvider = { 0f },
                    onToggleShowWornHuds = {},
                    onExitTheaterMode = {},
                    chatContent = { Text("Mock Chat Pane") },
                    radarContent = { Text("Mock Radar Pane") },
                    inventoryContent = { Text("Mock Inventory Pane") },
                    phototoolsContent = { Text("Mock Phototools Pane") },
                )
            }
        }

        val trackpadConfig = composeRule
            .onNodeWithTag("world_touch_cockpit_trackpad_surface")
            .fetchSemanticsNode()
            .config
        assertTrue(
            "Trackpad should preserve contentDescription",
            trackpadConfig[SemanticsProperties.ContentDescription].firstOrNull().orEmpty().isNotBlank(),
        )
        val actions = trackpadConfig[SemanticsActions.CustomActions]
        assertEquals(
            listOf("Orbit Left", "Orbit Right", "Orbit Up", "Orbit Down", "Zoom In", "Zoom Out", "Reset"),
            actions.map { it.label },
        )
        val byLabel = actions.associateBy { it.label }

        val yawBeforeLeft = cameraRig.yaw
        assertTrue(byLabel.getValue("Orbit Left").action())
        assertTrue("Orbit Left should increase camera yaw", cameraRig.yaw > yawBeforeLeft)

        val yawBeforeRight = cameraRig.yaw
        assertTrue(byLabel.getValue("Orbit Right").action())
        assertTrue("Orbit Right should decrease camera yaw", cameraRig.yaw < yawBeforeRight)

        val pitchBeforeUp = cameraRig.pitch
        assertTrue(byLabel.getValue("Orbit Up").action())
        assertTrue("Orbit Up should decrease camera pitch in orbit mode", cameraRig.pitch < pitchBeforeUp)

        val pitchBeforeDown = cameraRig.pitch
        assertTrue(byLabel.getValue("Orbit Down").action())
        assertTrue("Orbit Down should increase camera pitch in orbit mode", cameraRig.pitch > pitchBeforeDown)

        val distanceBeforeZoomIn = cameraRig.distance
        assertTrue(byLabel.getValue("Zoom In").action())
        assertTrue("Zoom In should decrease camera distance", cameraRig.distance < distanceBeforeZoomIn)

        val distanceBeforeZoomOut = cameraRig.distance
        assertTrue(byLabel.getValue("Zoom Out").action())
        assertTrue("Zoom Out should increase camera distance", cameraRig.distance > distanceBeforeZoomOut)

        // Move camera away from default, then verify Reset custom action restores default state.
        assertTrue(byLabel.getValue("Orbit Left").action())
        assertTrue(byLabel.getValue("Zoom In").action())
        assertTrue(byLabel.getValue("Reset").action())
        assertEquals(0f, cameraRig.yaw, 0.0001f)
        assertEquals(CameraRig.DEFAULT_PITCH, cameraRig.pitch, 0.0001f)
        assertEquals(CameraRig.DEFAULT_DISTANCE, cameraRig.distance, 0.0001f)
    }

    @Test
    fun `WorldTouchCockpit orbit buttons meet 48dp target size and respect lookPreferences`() {
        val cameraRig = CameraRig()
        val state = ExternalPresentationState(
            availableDisplays = listOf(
                ExternalPresentationDisplay(
                    displayId = 3,
                    name = "AR Glasses",
                    widthPx = 1920,
                    heightPx = 1080,
                    refreshRateHz = 60f,
                ),
            ),
            theaterModeEnabled = true,
            activeDisplayId = 3,
            activeDisplayName = "AR Glasses",
            activeDisplayWidthPx = 1920,
            activeDisplayHeightPx = 1080,
            showWornHudsOnExternalDisplay = false,
            externalSurfaceReady = true,
        )

        composeRule.setContent {
            MaterialTheme {
                WorldTouchCockpit(
                    presentationState = state,
                    cameraRig = cameraRig,
                    bodyYawRadiansProvider = { 0f },
                    onToggleShowWornHuds = {},
                    onExitTheaterMode = {},
                    chatContent = { Text("Mock Chat Pane") },
                    radarContent = { Text("Mock Radar Pane") },
                    inventoryContent = { Text("Mock Inventory Pane") },
                    phototoolsContent = { Text("Mock Phototools Pane") },
                )
            }
        }

        val orbitButtonTags = listOf(
            "world_touch_cockpit_orbit_left",
            "world_touch_cockpit_orbit_right",
            "world_touch_cockpit_orbit_up",
            "world_touch_cockpit_orbit_down",
        )
        for (tag in orbitButtonTags) {
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.assertIsDisplayed()
            val _ = node.assertWidthIsAtLeast(48.dp)
            val _ = node.assertHeightIsAtLeast(48.dp)
        }

        val yawBeforeNormalLeft = cameraRig.yaw
        composeRule.onNodeWithTag("world_touch_cockpit_orbit_left").performClick()
        composeRule.waitForIdle()
        val normalLeftDelta = cameraRig.yaw - yawBeforeNormalLeft
        assertTrue("Orbit Left button should increase yaw when invertX=false", normalLeftDelta > 0f)

        val yawBeforeNormalRight = cameraRig.yaw
        composeRule.onNodeWithTag("world_touch_cockpit_orbit_right").performClick()
        composeRule.waitForIdle()
        val normalRightDelta = cameraRig.yaw - yawBeforeNormalRight
        assertTrue("Orbit Right button should decrease yaw when invertX=false", normalRightDelta < 0f)

        val pitchBeforeNormalUp = cameraRig.pitch
        composeRule.onNodeWithTag("world_touch_cockpit_orbit_up").performClick()
        composeRule.waitForIdle()
        val normalUpDelta = cameraRig.pitch - pitchBeforeNormalUp
        assertTrue("Orbit Up button should decrease pitch when invertY=false", normalUpDelta < 0f)

        val pitchBeforeNormalDown = cameraRig.pitch
        composeRule.onNodeWithTag("world_touch_cockpit_orbit_down").performClick()
        composeRule.waitForIdle()
        val normalDownDelta = cameraRig.pitch - pitchBeforeNormalDown
        assertTrue("Orbit Down button should increase pitch when invertY=false", normalDownDelta > 0f)

        // Flip invertX, invertY, and sensitivity on CameraRig and verify buttons and customActions honor all three.
        cameraRig.lookPreferences = CameraLookPreferences(sensitivity = 2.0f, invertX = true, invertY = true)

        val yawBeforeInvertedLeft = cameraRig.yaw
        composeRule.onNodeWithTag("world_touch_cockpit_orbit_left").performClick()
        composeRule.waitForIdle()
        val invertedLeftDelta = cameraRig.yaw - yawBeforeInvertedLeft
        assertEquals("Orbit Left should invert and scale yaw by 2x", -normalLeftDelta * 2.0f, invertedLeftDelta, 1e-4f)

        val yawBeforeInvertedRight = cameraRig.yaw
        composeRule.onNodeWithTag("world_touch_cockpit_orbit_right").performClick()
        composeRule.waitForIdle()
        val invertedRightDelta = cameraRig.yaw - yawBeforeInvertedRight
        assertEquals("Orbit Right should invert and scale yaw by 2x", -normalRightDelta * 2.0f, invertedRightDelta, 1e-4f)

        val pitchBeforeInvertedUp = cameraRig.pitch
        composeRule.onNodeWithTag("world_touch_cockpit_orbit_up").performClick()
        composeRule.waitForIdle()
        val invertedUpDelta = cameraRig.pitch - pitchBeforeInvertedUp
        assertEquals("Orbit Up should invert and scale pitch by 2x", -normalUpDelta * 2.0f, invertedUpDelta, 1e-4f)

        val pitchBeforeInvertedDown = cameraRig.pitch
        composeRule.onNodeWithTag("world_touch_cockpit_orbit_down").performClick()
        composeRule.waitForIdle()
        val invertedDownDelta = cameraRig.pitch - pitchBeforeInvertedDown
        assertEquals("Orbit Down should invert and scale pitch by 2x", -normalDownDelta * 2.0f, invertedDownDelta, 1e-4f)

        val invertedActions = composeRule
            .onNodeWithTag("world_touch_cockpit_trackpad_surface")
            .fetchSemanticsNode()
            .config[SemanticsActions.CustomActions]
            .associateBy { it.label }
        val yawBeforeActionLeft = cameraRig.yaw
        assertTrue(invertedActions.getValue("Orbit Left").action())
        assertTrue("Orbit Left customAction should decrease yaw when invertX=true", cameraRig.yaw < yawBeforeActionLeft)
        val pitchBeforeActionUp = cameraRig.pitch
        assertTrue(invertedActions.getValue("Orbit Up").action())
        assertTrue("Orbit Up customAction should increase pitch when invertY=true", cameraRig.pitch > pitchBeforeActionUp)
    }

    @Test
    fun `WorldTouchCockpit drive deck supports D-pad, vertical flight controls, Fly, Always Run, and Ground Sit`() {
        val cameraRig = CameraRig()
        var driveState by mutableStateOf(
            TouchCockpitDriveState(
                movementControlStyle = MovementControlStyle.DPAD,
                joystickHorizontalMode = JoystickHorizontalMode.TURN,
            ),
        )
        val forwardPulses = mutableListOf<Int>()
        val turnPulses = mutableListOf<Int>()
        val strafePulses = mutableListOf<Int>()
        val verticalPulses = mutableListOf<Int>()
        var flyToggles = 0
        var runToggles = 0
        var groundSits = 0

        val presentationState = ExternalPresentationState(
            availableDisplays = listOf(
                ExternalPresentationDisplay(
                    displayId = 3,
                    name = "AR Glasses",
                    widthPx = 1920,
                    heightPx = 1080,
                    refreshRateHz = 60f,
                ),
            ),
            theaterModeEnabled = true,
            activeDisplayId = 3,
            activeDisplayName = "AR Glasses",
            activeDisplayWidthPx = 1920,
            activeDisplayHeightPx = 1080,
            showWornHudsOnExternalDisplay = false,
            externalSurfaceReady = true,
        )

        val driveInteractions = TouchCockpitDriveInteractions()
        var leftPressed = false
        var rightPressed = false

        composeRule.setContent {
            val leftPressedState by driveInteractions.left.collectIsPressedAsState()
            val rightPressedState by driveInteractions.right.collectIsPressedAsState()
            leftPressed = leftPressedState
            rightPressed = rightPressedState
            MaterialTheme {
                WorldTouchCockpit(
                    presentationState = presentationState,
                    cameraRig = cameraRig,
                    bodyYawRadiansProvider = { 0f },
                    onToggleShowWornHuds = {},
                    onExitTheaterMode = {},
                    chatContent = { Text("Mock Chat Pane") },
                    radarContent = { Text("Mock Radar Pane") },
                    inventoryContent = { Text("Mock Inventory Pane") },
                    phototoolsContent = { Text("Mock Phototools Pane") },
                    driveState = driveState,
                    driveInteractions = driveInteractions,
                    driveCallbacks = TouchCockpitDriveCallbacks(
                        onPulseForwardStep = { forwardPulses += it },
                        onPulseTurnStep = { turnPulses += it },
                        onPulseStrafeStep = { strafePulses += it },
                        onPulseVerticalStep = { verticalPulses += it },
                        onToggleFly = {
                            flyToggles++
                            driveState = driveState.copy(isFlying = !driveState.isFlying)
                        },
                        onToggleAlwaysRun = {
                            runToggles++
                            driveState = driveState.copy(alwaysRun = !driveState.alwaysRun)
                        },
                        onSitOnGround = { groundSits++ },
                        onToggleMovementStyle = {
                            val nextStyle = if (driveState.movementControlStyle == MovementControlStyle.JOYSTICK) {
                                MovementControlStyle.DPAD
                            } else {
                                MovementControlStyle.JOYSTICK
                            }
                            driveState = driveState.copy(movementControlStyle = nextStyle)
                        },
                        onToggleHorizontalMode = {
                            val nextMode = if (driveState.joystickHorizontalMode == JoystickHorizontalMode.TURN) {
                                JoystickHorizontalMode.STRAFE
                            } else {
                                JoystickHorizontalMode.TURN
                            }
                            driveState = driveState.copy(joystickHorizontalMode = nextMode)
                        },
                    ),
                )
            }
        }

        // Verify 48dp minimum touch targets on drive and posture controls.
        val requiredTargets = listOf(
            "world_touch_cockpit_movement_style_toggle",
            "world_touch_cockpit_horizontal_mode_toggle",
            "world_touch_cockpit_move_forward",
            "world_touch_cockpit_move_back",
            "world_touch_cockpit_move_left",
            "world_touch_cockpit_move_right",
            "world_touch_cockpit_move_up",
            "world_touch_cockpit_move_down",
            "world_touch_cockpit_fly_toggle",
            "world_touch_cockpit_always_run_toggle",
            "world_touch_cockpit_sit_ground",
        )
        for (tag in requiredTargets) {
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.assertIsDisplayed()
            val _ = node.assertWidthIsAtLeast(48.dp)
            val _ = node.assertHeightIsAtLeast(48.dp)
        }

        // Directional walk and turn steps.
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_move_forward").performClick()
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_move_back").performClick()
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_move_left").performClick()
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_move_right").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(1, -1), forwardPulses)
        assertEquals(listOf(1, -1), turnPulses)

        // Toggle horizontal mode to Strafe and verify left/right taps and sustained holds strafe.
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_horizontal_mode_toggle").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_move_left").performClick()
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_move_right").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(1, -1), strafePulses)

        val dpadStrafeActive = resolveDpadStrafeActive(
            theaterCockpitActive = true,
            mode = driveState.camMode,
            preferredHorizontalMode = driveState.joystickHorizontalMode,
        )
        assertTrue(dpadStrafeActive)

        val _ = composeRule.onNodeWithTag("world_touch_cockpit_move_left").performTouchInput {
            down(center)
        }
        composeRule.waitForIdle()
        assertTrue(leftPressed)
        assertFalse(rightPressed)
        val heldLeft = resolveTouchHorizontalMovementForCameraMode(
            mode = driveState.camMode,
            stick = TouchJoystickState.NEUTRAL,
            uiTurn = if (leftPressed && !rightPressed) 1 else 0,
            stepStrafe = 0,
            stepTurn = 0,
            dpadStrafeActive = dpadStrafeActive,
        )
        assertEquals(1, heldLeft.strafe)
        assertEquals(0, heldLeft.turn)
        assertEquals(0f, heldLeft.activeTurnRate, 1e-5f)
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_move_left").performTouchInput {
            up()
        }
        composeRule.waitForIdle()
        assertFalse(leftPressed)

        val _ = composeRule.onNodeWithTag("world_touch_cockpit_move_right").performTouchInput {
            down(center)
        }
        composeRule.waitForIdle()
        assertTrue(rightPressed)
        assertFalse(leftPressed)
        val heldRight = resolveTouchHorizontalMovementForCameraMode(
            mode = driveState.camMode,
            stick = TouchJoystickState.NEUTRAL,
            uiTurn = if (rightPressed && !leftPressed) -1 else 0,
            stepStrafe = 0,
            stepTurn = 0,
            dpadStrafeActive = dpadStrafeActive,
        )
        assertEquals(-1, heldRight.strafe)
        assertEquals(0, heldRight.turn)
        assertEquals(0f, heldRight.activeTurnRate, 1e-5f)
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_move_right").performTouchInput {
            up()
        }
        composeRule.waitForIdle()
        assertFalse(rightPressed)

        // Jump on ground, toggle Always Run, Ground Sit, and toggle Fly -> Up/Down while flying.
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_move_up").performClick()
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_always_run_toggle").performClick()
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_sit_ground").performClick()
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_fly_toggle").performClick()
        composeRule.waitForIdle()
        assertEquals(1, runToggles)
        assertEquals(1, groundSits)
        assertEquals(1, flyToggles)
        assertTrue(driveState.isFlying)

        // While flying, Up and Down controls are displayed and pulse vertical movement.
        val _ = composeRule.onNodeWithText("Up").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Down").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_move_down").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(1, -1), verticalPulses)

        // Switching to Joystick renders the virtual joystick while keeping trackpad visible.
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_movement_style_toggle").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_drive_deck").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_trackpad_surface").assertIsDisplayed()
    }

    @Test
    fun `WorldTouchCockpit enforces RLVa and parcel permissions on Fly, Always Run, Ground Sit, and Stand`() {
        val cameraRig = CameraRig()
        var driveState by mutableStateOf(
            TouchCockpitDriveState(
                isConnected = true,
                isSeated = false,
                isFlying = false,
                parcelAllowsFly = false,
                rlvaCanFly = true,
                rlvaCanAlwaysRun = false,
                rlvaCanSitGround = false,
                rlvaCanUnsit = false,
            ),
        )
        val presentationState = ExternalPresentationState(
            theaterModeEnabled = true,
            activeDisplayId = 3,
            activeDisplayName = "AR Glasses",
            externalSurfaceReady = true,
        )

        var groundSitClicks = 0
        composeRule.setContent {
            MaterialTheme {
                WorldTouchCockpit(
                    presentationState = presentationState,
                    cameraRig = cameraRig,
                    bodyYawRadiansProvider = { 0f },
                    onToggleShowWornHuds = {},
                    onExitTheaterMode = {},
                    chatContent = { Text("Mock Chat Pane") },
                    radarContent = { Text("Mock Radar Pane") },
                    inventoryContent = { Text("Mock Inventory Pane") },
                    phototoolsContent = { Text("Mock Phototools Pane") },
                    driveState = driveState,
                    driveCallbacks = TouchCockpitDriveCallbacks(
                        onSitOnGround = { groundSitClicks++ },
                    ),
                )
            }
        }

        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val rlvaLockedState = app.getString(FeatureWorldToolsR.string.world_rlva_locked_state)

        // Parcel disallows fly -> Fly stays enabled with parcel-restricted accessibility cue so
        // ViewerSession.setFlying and the simulator remain authoritative; RLVa-blocked actions stay disabled.
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_fly_toggle")
            .assertIsEnabled()
            .assertContentDescriptionEquals(app.getString(FeatureWorldToolsR.string.world_fly_parcel_restricted_cd))
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_always_run_toggle").assertIsNotEnabled()
        val lockedSitNode = composeRule.onNodeWithTag("world_touch_cockpit_sit_ground").assertIsNotEnabled()
        assertEquals(
            rlvaLockedState,
            lockedSitNode.fetchSemanticsNode().config[SemanticsProperties.StateDescription],
        )

        // If parcel allows fly but RLVa blocks fly while grounded, Fly is disabled.
        driveState = driveState.copy(parcelAllowsFly = true, rlvaCanFly = false)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_fly_toggle").assertIsNotEnabled()

        // If avatar is already flying, Fly remains enabled so the user can land, and Sit is hidden.
        driveState = driveState.copy(isFlying = true, parcelAllowsFly = false, rlvaCanFly = false)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_fly_toggle").assertIsEnabled()
        composeRule.onNodeWithTag("world_touch_cockpit_sit_ground").assertDoesNotExist()

        // When disconnected, Fly is disabled regardless of flight or RLVa state.
        driveState = driveState.copy(isConnected = false, isFlying = true, parcelAllowsFly = true, rlvaCanFly = true)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_fly_toggle").assertIsNotEnabled()

        // When seated on an object and RLVa blocks unsit, Stand and Sit are displayed but disabled with RLVa locked state.
        driveState = driveState.copy(
            isConnected = true,
            isSeated = true,
            isGroundSitting = false,
            isFlying = false,
            rlvaCanSitGround = true,
            rlvaCanUnsit = false,
        )
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_stand_button").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_stand_button").assertIsNotEnabled()
        val unsitLockedSitNode = composeRule.onNodeWithTag("world_touch_cockpit_sit_ground")
            .assertIsDisplayed()
            .assertIsNotEnabled()
        assertEquals(
            rlvaLockedState,
            unsitLockedSitNode.fetchSemanticsNode().config[SemanticsProperties.StateDescription],
        )

        // Allowing unsit while seated on an object enables both Stand and direct Sit-on-ground.
        driveState = driveState.copy(rlvaCanUnsit = true)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_stand_button").assertIsEnabled()
        val objectSeatedSitNode = composeRule.onNodeWithTag("world_touch_cockpit_sit_ground")
            .assertIsDisplayed()
            .assertIsEnabled()
        assertFalse(SemanticsProperties.StateDescription in objectSeatedSitNode.fetchSemanticsNode().config)
        val _ = objectSeatedSitNode.performClick()
        composeRule.waitForIdle()
        assertEquals(1, groundSitClicks)

        // When already ground sitting, the Sit chip is hidden.
        driveState = driveState.copy(isGroundSitting = true)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_touch_cockpit_sit_ground").assertDoesNotExist()

        // Airborne locomotion flags disable Sit without reporting an RLVa lock.
        val groundedBase = driveState.copy(
            isConnected = true,
            isSeated = false,
            isGroundSitting = false,
            isFlying = false,
            isLocomotionFlying = false,
            isFlyingSlow = false,
            isFalling = false,
            isJumping = false,
            rlvaCanSitGround = true,
            rlvaCanUnsit = true,
        )
        val airborneCases = listOf(
            groundedBase.copy(isLocomotionFlying = true),
            groundedBase.copy(isFlyingSlow = true),
            groundedBase.copy(isFalling = true),
            groundedBase.copy(isJumping = true),
        )
        for (airborneState in airborneCases) {
            driveState = airborneState
            composeRule.waitForIdle()
            val airborneSitNode = composeRule.onNodeWithTag("world_touch_cockpit_sit_ground")
                .assertIsDisplayed()
                .assertIsNotEnabled()
            assertFalse(SemanticsProperties.StateDescription in airborneSitNode.fetchSemanticsNode().config)
        }

        // Clearing airborne flags re-enables Sit.
        driveState = groundedBase
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_sit_ground").assertIsEnabled()
    }

    @Test
    fun `WorldTouchCockpit keeps Stand button visible and functional across all tabs while seated`() {
        val cameraRig = CameraRig()
        var standClicks = 0
        var driveState by mutableStateOf(TouchCockpitDriveState(isSeated = true))
        val presentationState = ExternalPresentationState(
            theaterModeEnabled = true,
            activeDisplayId = 3,
            activeDisplayName = "AR Glasses",
            externalSurfaceReady = true,
        )

        composeRule.setContent {
            MaterialTheme {
                WorldTouchCockpit(
                    presentationState = presentationState,
                    cameraRig = cameraRig,
                    bodyYawRadiansProvider = { 0f },
                    onToggleShowWornHuds = {},
                    onExitTheaterMode = {},
                    chatContent = { Text("Mock Chat Pane") },
                    radarContent = { Text("Mock Radar Pane") },
                    inventoryContent = { Text("Mock Inventory Pane") },
                    phototoolsContent = { Text("Mock Phototools Pane") },
                    driveState = driveState,
                    driveCallbacks = TouchCockpitDriveCallbacks(
                        onStandUp = { standClicks++ },
                    ),
                )
            }
        }

        val tabs = listOf(
            "world_touch_cockpit_tab_trackpad",
            "world_touch_cockpit_tab_chat",
            "world_touch_cockpit_tab_radar",
            "world_touch_cockpit_tab_inventory",
            "world_touch_cockpit_tab_phototools",
        )
        for (tabTag in tabs) {
            val _ = composeRule.onNodeWithTag(tabTag).performClick()
            composeRule.waitForIdle()
            val standNode = composeRule.onNodeWithTag("world_touch_cockpit_stand_button")
            val _ = standNode.assertIsDisplayed()
            val _ = standNode.assertHeightIsAtLeast(48.dp)
            val _ = standNode.performClick()
            composeRule.waitForIdle()
        }
        assertEquals("Stand button should fire across all 5 cockpit tabs", tabs.size, standClicks)

        // When avatar stands up, Stand button disappears.
        driveState = driveState.copy(isSeated = false)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_touch_cockpit_stand_button").assertDoesNotExist()
    }

    @Test
    fun `resolveViewportHoldsFocus decouples Theater Mode focus by tab and suppresses gamepad on non-trackpad tabs`() {
        val input = WorldInputController(InputConfig.DEFAULT)
        input.worldActive = true

        // In Theater Mode on TRACKPAD, viewportFocused stays true when composeHudFocused=false even when WorldSurfaceView is View.GONE (surfaceHasViewFocus=false).
        val trackpadFocus = resolveViewportHoldsFocus(
            theaterCockpitActive = true,
            theaterCockpitTab = TouchCockpitTab.TRACKPAD,
            composeHudFocused = false,
            surfaceHasViewFocus = false,
            anyOverlayOpen = false,
            textInputFocused = false,
            imeVisible = false,
        )
        assertTrue("TRACKPAD tab in Theater Mode must hold viewport focus without WorldSurfaceView focus", trackpadFocus)
        input.viewportFocused = trackpadFocus
        input.overlayOpen = resolveWorldInputOverlaySuppressed(
            anyOverlayOpen = false,
            theaterCockpitActive = true,
            theaterCockpitTab = TouchCockpitTab.TRACKPAD,
        )
        assertFalse("TRACKPAD tab without modal overlay must not suppress WorldInput", input.overlayOpen)

        // Hardware keyboard locomotion bindings work while TRACKPAD is active and unfocused.
        assertTrue(input.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
        assertTrue("W key must drive forward axis in Theater Mode", input.axes.value.moveForward > 0.5f)

        // Shift+Tab must remain unconsumed for keyboard focus escape.
        assertFalse(
            "Shift+Tab must not be consumed by WorldInput in Theater Mode",
            input.dispatchKeyDirect(KeyEvent.KEYCODE_TAB, down = true, shift = true),
        )

        // Focusing a cockpit control on TRACKPAD drops viewport focus, clears held axes, and lets Space/Enter pass to Compose.
        val focusedCockpitTrackpadFocus = resolveViewportHoldsFocus(
            theaterCockpitActive = true,
            theaterCockpitTab = TouchCockpitTab.TRACKPAD,
            composeHudFocused = true,
            surfaceHasViewFocus = false,
            anyOverlayOpen = false,
            textInputFocused = false,
            imeVisible = false,
        )
        assertFalse("composeHudFocused=true must drop viewport focus on TRACKPAD", focusedCockpitTrackpadFocus)
        input.viewportFocused = focusedCockpitTrackpadFocus
        assertEquals("Losing viewport focus to cockpit must clear held forward axis", 0f, input.axes.value.moveForward, 0.0001f)
        assertFalse(
            "Space must pass through to focused cockpit button when composeHudFocused=true",
            input.onKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SPACE)),
        )
        assertFalse(
            "Enter must pass through to focused cockpit button when composeHudFocused=true",
            input.onKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER)),
        )

        // Switching to CHAT, RADAR, INVENTORY, or PHOTOTOOLS drops viewportFocused, sets overlayOpen=true, and suppresses keyboard + gamepad.
        for (nonTrackpadTab in listOf(
            TouchCockpitTab.CHAT,
            TouchCockpitTab.RADAR,
            TouchCockpitTab.INVENTORY,
            TouchCockpitTab.PHOTOTOOLS,
        )) {
            input.overlayOpen = false
            input.viewportFocused = true
            assertTrue(input.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
            assertTrue(input.dispatchMotionDirect(rawLeftY = -1f))
            assertTrue(input.axes.value.moveForward > 0.5f)

            val focusOnTab = resolveViewportHoldsFocus(
                theaterCockpitActive = true,
                theaterCockpitTab = nonTrackpadTab,
                composeHudFocused = false,
                surfaceHasViewFocus = true,
                anyOverlayOpen = false,
                textInputFocused = false,
                imeVisible = false,
            )
            assertFalse("$nonTrackpadTab must not hold viewport focus", focusOnTab)
            val overlaySuppressed = resolveWorldInputOverlaySuppressed(
                anyOverlayOpen = false,
                theaterCockpitActive = true,
                theaterCockpitTab = nonTrackpadTab,
            )
            assertTrue("$nonTrackpadTab must suppress WorldInput via overlayOpen", overlaySuppressed)

            input.viewportFocused = focusOnTab
            input.overlayOpen = overlaySuppressed
            assertEquals("Switching to $nonTrackpadTab must clear held forward axis", 0f, input.axes.value.moveForward, 0.0001f)
            assertFalse("Hardware W key must be ignored on $nonTrackpadTab", input.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
            assertFalse(
                "Gamepad buttons must be ignored on $nonTrackpadTab",
                input.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_A, down = true, isGamepad = true),
            )
            assertFalse(
                "Gamepad sticks, triggers, and HAT axes must be ignored on $nonTrackpadTab",
                input.dispatchMotionDirect(
                    rawLeftX = 0.8f,
                    rawLeftY = -1f,
                    rawRightX = 0.6f,
                    rawRightTrigger = 1f,
                    hatX = 1f,
                ),
            )
            assertEquals("Gamepad motion on $nonTrackpadTab must not move avatar", 0f, input.axes.value.moveForward, 0.0001f)
        }

        // Switching back to TRACKPAD restores overlayOpen=anyOverlayOpen and viewportFocused=true so gamepad locomotion resumes immediately.
        val restoredFocus = resolveViewportHoldsFocus(
            theaterCockpitActive = true,
            theaterCockpitTab = TouchCockpitTab.TRACKPAD,
            composeHudFocused = false,
            surfaceHasViewFocus = false,
            anyOverlayOpen = false,
            textInputFocused = false,
            imeVisible = false,
        )
        assertTrue("Returning to TRACKPAD without focused cockpit controls must restore viewport focus", restoredFocus)
        val restoredOverlay = resolveWorldInputOverlaySuppressed(
            anyOverlayOpen = false,
            theaterCockpitActive = true,
            theaterCockpitTab = TouchCockpitTab.TRACKPAD,
        )
        assertFalse("Returning to TRACKPAD without modal overlay must clear overlay suppression", restoredOverlay)
        input.overlayOpen = restoredOverlay
        input.viewportFocused = restoredFocus
        assertTrue(
            "Gamepad buttons must resume immediately on TRACKPAD",
            input.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_A, down = true, isGamepad = true),
        )
        assertTrue(
            "Gamepad stick locomotion must resume immediately on TRACKPAD",
            input.dispatchMotionDirect(rawLeftY = -1f),
        )
        assertTrue("Gamepad left stick must drive forward axis on TRACKPAD", input.axes.value.moveForward > 0.5f)
        assertTrue(
            "Modal overlay on TRACKPAD must still suppress WorldInput",
            resolveWorldInputOverlaySuppressed(
                anyOverlayOpen = true,
                theaterCockpitActive = true,
                theaterCockpitTab = TouchCockpitTab.TRACKPAD,
            ),
        )
        assertFalse(
            "Single-screen mode must keep overlay suppression scoped to anyOverlayOpen",
            resolveWorldInputOverlaySuppressed(
                anyOverlayOpen = false,
                theaterCockpitActive = false,
                theaterCockpitTab = TouchCockpitTab.CHAT,
            ),
        )

        // Text input focus or modal overlay on TRACKPAD also drops viewport focus.
        assertFalse(
            resolveViewportHoldsFocus(
                theaterCockpitActive = true,
                theaterCockpitTab = TouchCockpitTab.TRACKPAD,
                composeHudFocused = false,
                surfaceHasViewFocus = false,
                anyOverlayOpen = false,
                textInputFocused = true,
                imeVisible = false,
            ),
        )
        assertFalse(
            resolveViewportHoldsFocus(
                theaterCockpitActive = true,
                theaterCockpitTab = TouchCockpitTab.TRACKPAD,
                composeHudFocused = false,
                surfaceHasViewFocus = false,
                anyOverlayOpen = true,
                textInputFocused = false,
                imeVisible = false,
            ),
        )

        // Single-screen mode (theaterCockpitActive=false) preserves exact !composeHudFocused && surfaceHasViewFocus semantics.
        assertTrue(
            resolveViewportHoldsFocus(
                theaterCockpitActive = false,
                theaterCockpitTab = TouchCockpitTab.CHAT,
                composeHudFocused = false,
                surfaceHasViewFocus = true,
                anyOverlayOpen = false,
                textInputFocused = false,
                imeVisible = false,
            ),
        )
        assertFalse(
            resolveViewportHoldsFocus(
                theaterCockpitActive = false,
                theaterCockpitTab = TouchCockpitTab.TRACKPAD,
                composeHudFocused = false,
                surfaceHasViewFocus = false,
                anyOverlayOpen = false,
                textInputFocused = false,
                imeVisible = false,
            ),
        )
        assertFalse(
            resolveViewportHoldsFocus(
                theaterCockpitActive = false,
                theaterCockpitTab = TouchCockpitTab.TRACKPAD,
                composeHudFocused = true,
                surfaceHasViewFocus = true,
                anyOverlayOpen = false,
                textInputFocused = false,
                imeVisible = false,
            ),
        )
    }

    @Test
    fun `Theater Mode Escape focus clear and touch focus restoration gate on TRACKPAD and overlay state`() {
        assertTrue(
            shouldClearTheaterCockpitFocusOnEscape(
                theaterCockpitActive = true,
                theaterCockpitTab = TouchCockpitTab.TRACKPAD,
                composeHudFocused = true,
                anyOverlayOpen = false,
                textInputFocused = false,
                imeVisible = false,
            ),
        )
        assertFalse(
            shouldClearTheaterCockpitFocusOnEscape(
                theaterCockpitActive = true,
                theaterCockpitTab = TouchCockpitTab.TRACKPAD,
                composeHudFocused = false,
                anyOverlayOpen = false,
                textInputFocused = false,
                imeVisible = false,
            ),
        )
        assertFalse(
            shouldClearTheaterCockpitFocusOnEscape(
                theaterCockpitActive = true,
                theaterCockpitTab = TouchCockpitTab.TRACKPAD,
                composeHudFocused = true,
                anyOverlayOpen = true,
                textInputFocused = false,
                imeVisible = false,
            ),
        )
        assertFalse(
            shouldClearTheaterCockpitFocusOnEscape(
                theaterCockpitActive = true,
                theaterCockpitTab = TouchCockpitTab.CHAT,
                composeHudFocused = true,
                anyOverlayOpen = false,
                textInputFocused = false,
                imeVisible = false,
            ),
        )

        assertTrue(
            shouldRestoreViewportFocusAfterTheaterCockpitTouch(
                isTouchMode = true,
                theaterCockpitTab = TouchCockpitTab.TRACKPAD,
                anyOverlayOpen = false,
                textInputFocused = false,
            ),
        )
        assertFalse(
            shouldRestoreViewportFocusAfterTheaterCockpitTouch(
                isTouchMode = false,
                theaterCockpitTab = TouchCockpitTab.TRACKPAD,
                anyOverlayOpen = false,
                textInputFocused = false,
            ),
        )
        assertFalse(
            shouldRestoreViewportFocusAfterTheaterCockpitTouch(
                isTouchMode = true,
                theaterCockpitTab = TouchCockpitTab.CHAT,
                anyOverlayOpen = false,
                textInputFocused = false,
            ),
        )
        assertFalse(
            shouldRestoreViewportFocusAfterTheaterCockpitTouch(
                isTouchMode = true,
                theaterCockpitTab = TouchCockpitTab.TRACKPAD,
                anyOverlayOpen = true,
                textInputFocused = false,
            ),
        )
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun `WorldTouchCockpit focus tracking unlocks button Space-Enter, trackpad orbit-zoom, and Escape restore`() {
        val cameraRig = CameraRig()
        val input = WorldInputController(InputConfig.DEFAULT)
        input.worldActive = true
        var selectedTab by mutableStateOf(TouchCockpitTab.TRACKPAD)
        var composeHudFocused by mutableStateOf(false)
        val presentationState = ExternalPresentationState(
            theaterModeEnabled = true,
            activeDisplayId = 3,
            activeDisplayName = "AR Glasses",
            externalSurfaceReady = true,
        )

        composeRule.setContent {
            val focusManager = LocalFocusManager.current
            val viewportHoldsFocus = resolveViewportHoldsFocus(
                theaterCockpitActive = true,
                theaterCockpitTab = selectedTab,
                composeHudFocused = composeHudFocused,
                surfaceHasViewFocus = false,
                anyOverlayOpen = false,
                textInputFocused = false,
                imeVisible = false,
            )
            LaunchedEffect(viewportHoldsFocus) {
                input.viewportFocused = viewportHoldsFocus
            }
            MaterialTheme {
                WorldTouchCockpit(
                    presentationState = presentationState,
                    cameraRig = cameraRig,
                    bodyYawRadiansProvider = { 0f },
                    onToggleShowWornHuds = {},
                    onExitTheaterMode = {},
                    chatContent = { Text("Mock Chat Pane") },
                    radarContent = { Text("Mock Radar Pane") },
                    inventoryContent = { Text("Mock Inventory Pane") },
                    phototoolsContent = { Text("Mock Phototools Pane") },
                    selectedTab = selectedTab,
                    onSelectTab = { selectedTab = it },
                    worldKeyboardFocusActive = viewportHoldsFocus,
                    modifier = Modifier.worldHudFocusAndEscape(
                        onFocusChanged = { composeHudFocused = it },
                        canClearFocusOnEscape = {
                            shouldClearTheaterCockpitFocusOnEscape(
                                theaterCockpitActive = true,
                                theaterCockpitTab = selectedTab,
                                composeHudFocused = composeHudFocused,
                                anyOverlayOpen = false,
                                textInputFocused = false,
                                imeVisible = false,
                            )
                        },
                        onClearFocusOnEscape = {
                            focusManager.clearFocus()
                            composeHudFocused = false
                        },
                    ),
                )
            }
        }

        composeRule.waitForIdle()
        assertFalse("Cockpit should start unfocused", composeHudFocused)
        assertTrue("Viewport should start focused for hardware WASD", input.viewportFocused)

        // Focusing a cockpit button drops viewportFocused so Space/Enter pass through WorldInput and activate the button.
        val orbitLeftButton = composeRule.onNodeWithTag("world_touch_cockpit_orbit_left")
        val _ = orbitLeftButton.requestFocus()
        composeRule.waitForIdle()
        assertTrue("Focusing cockpit button must set composeHudFocused=true", composeHudFocused)
        assertFalse("Focusing cockpit button must drop WorldInput.viewportFocused", input.viewportFocused)
        assertFalse(
            "WorldInput.onKeyEvent must pass Space to Compose on focused cockpit button",
            input.onKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SPACE)),
        )
        assertFalse(
            "WorldInput.onKeyEvent must pass Enter to Compose on focused cockpit button",
            input.onKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER)),
        )

        val yawBeforeButtonSpace = cameraRig.yaw
        val _ = orbitLeftButton.performKeyInput { pressKey(Key.Spacebar) }
        composeRule.waitForIdle()
        assertTrue("Pressing Space on focused Orbit Left button must activate it", cameraRig.yaw > yawBeforeButtonSpace)

        val yawBeforeButtonEnter = cameraRig.yaw
        val _ = orbitLeftButton.performKeyInput { pressKey(Key.Enter) }
        composeRule.waitForIdle()
        assertTrue("Pressing Enter on focused Orbit Left button must activate it", cameraRig.yaw > yawBeforeButtonEnter)

        // Focusing CameraTrackpadPane sets worldKeyboardFocusActive=false so arrow keys and controller D-pad orbit and +/- zoom.
        val trackpad = composeRule.onNodeWithTag("world_touch_cockpit_trackpad_surface")
        val _ = trackpad.requestFocus()
        composeRule.waitForIdle()
        assertTrue("Focusing CameraTrackpadPane must keep composeHudFocused=true", composeHudFocused)
        assertFalse("Focusing CameraTrackpadPane must drop WorldInput.viewportFocused", input.viewportFocused)
        assertFalse(
            "WorldInput must pass controller D-pad through when CameraTrackpadPane holds focus",
            input.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_RIGHT, down = true, isGamepad = true),
        )
        assertEquals(0f, input.axes.value.turnYaw, 1e-4f)

        val yawBeforeTrackpadOrbit = cameraRig.yaw
        val _ = trackpad.performKeyInput {
            pressKey(Key.ButtonA)
            pressKey(Key.DirectionRight)
        }
        composeRule.waitForIdle()
        assertTrue("Arrow/controller D-pad key on focused CameraTrackpadPane must orbit camera", cameraRig.yaw < yawBeforeTrackpadOrbit)

        val distanceBeforeZoom = cameraRig.distance
        val _ = trackpad.performKeyInput { pressKey(Key.Equals) }
        composeRule.waitForIdle()
        assertTrue("Plus/Equals key on focused CameraTrackpadPane must zoom camera in", cameraRig.distance < distanceBeforeZoom)

        val distanceBeforeZoomOut = cameraRig.distance
        val _ = trackpad.performKeyInput { pressKey(Key.Minus) }
        composeRule.waitForIdle()
        assertTrue("Minus key on focused CameraTrackpadPane must zoom camera out", cameraRig.distance > distanceBeforeZoomOut)

        // First ButtonB exits D-pad capture mode; second ButtonB clears Compose focus and restores hardware movement.
        val _ = trackpad.performKeyInput {
            pressKey(Key.ButtonB)
            pressKey(Key.ButtonB)
        }
        composeRule.waitForIdle()
        assertFalse("ButtonB must clear composeHudFocused on TRACKPAD", composeHudFocused)
        assertTrue("ButtonB must restore WorldInput.viewportFocused on TRACKPAD", input.viewportFocused)
        assertTrue("Hardware W key must resume after ButtonB", input.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
        assertTrue("Hardware W key must drive forward axis after ButtonB", input.axes.value.moveForward > 0.5f)
        assertTrue("Gamepad left stick must resume after ButtonB", input.dispatchMotionDirect(rawLeftY = -1f))
        assertTrue("Gamepad left stick must drive forward axis after ButtonB", input.axes.value.moveForward > 0.5f)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun `CameraTrackpadPane yields arrow keys when worldKeyboardFocusActive is true while keeping buttons and TalkBack actions`() {
        val cameraRig = CameraRig()
        var worldKeyboardFocusActive by mutableStateOf(true)
        val presentationState = ExternalPresentationState(
            theaterModeEnabled = true,
            activeDisplayId = 3,
            activeDisplayName = "AR Glasses",
            externalSurfaceReady = true,
        )

        composeRule.setContent {
            MaterialTheme {
                WorldTouchCockpit(
                    presentationState = presentationState,
                    cameraRig = cameraRig,
                    bodyYawRadiansProvider = { 0f },
                    onToggleShowWornHuds = {},
                    onExitTheaterMode = {},
                    chatContent = { Text("Mock Chat Pane") },
                    radarContent = { Text("Mock Radar Pane") },
                    inventoryContent = { Text("Mock Inventory Pane") },
                    phototoolsContent = { Text("Mock Phototools Pane") },
                    worldKeyboardFocusActive = worldKeyboardFocusActive,
                )
            }
        }

        val trackpad = composeRule.onNodeWithTag("world_touch_cockpit_trackpad_surface")
        val _ = trackpad.requestFocus()
        composeRule.waitForIdle()

        // When worldKeyboardFocusActive=true, arrow keys are yielded to WorldInput instead of orbiting camera.
        val yawBeforeYieldedKey = cameraRig.yaw
        val _ = trackpad.performKeyInput { pressKey(Key.DirectionLeft) }
        composeRule.waitForIdle()
        assertEquals(
            "Arrow key should yield to WorldInput when worldKeyboardFocusActive=true",
            yawBeforeYieldedKey,
            cameraRig.yaw,
            0.0001f,
        )

        // On-screen orbit button and TalkBack custom actions still orbit the camera.
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_orbit_left").performClick()
        composeRule.waitForIdle()
        assertTrue("On-screen Orbit Left button must still orbit camera", cameraRig.yaw > yawBeforeYieldedKey)

        // When worldKeyboardFocusActive=false, entering D-pad capture mode allows trackpad arrow keys to orbit the camera.
        worldKeyboardFocusActive = false
        composeRule.waitForIdle()
        val _ = trackpad.requestFocus()
        composeRule.waitForIdle()
        val yawBeforeTrackpadKey = cameraRig.yaw
        val _ = trackpad.performKeyInput {
            pressKey(Key.DirectionCenter)
            pressKey(Key.DirectionRight)
        }
        composeRule.waitForIdle()
        assertTrue(
            "Trackpad arrow key should orbit camera when worldKeyboardFocusActive=false",
            cameraRig.yaw < yawBeforeTrackpadKey,
        )
    }

    @Test
    fun `WorldTouchCockpit camera presets and reset read live body yaw lazily without recomposition`() {
        val cameraRig = CameraRig()
        var liveBodyYaw = 0f
        val state = ExternalPresentationState(
            theaterModeEnabled = true,
            activeDisplayId = 3,
            activeDisplayName = "AR Glasses",
            externalSurfaceReady = true,
        )

        composeRule.setContent {
            MaterialTheme {
                WorldTouchCockpit(
                    presentationState = state,
                    cameraRig = cameraRig,
                    bodyYawRadiansProvider = { liveBodyYaw },
                    onToggleShowWornHuds = {},
                    onExitTheaterMode = {},
                    chatContent = { Text("Mock Chat Pane") },
                    radarContent = { Text("Mock Radar Pane") },
                    inventoryContent = { Text("Mock Inventory Pane") },
                    phototoolsContent = { Text("Mock Phototools Pane") },
                )
            }
        }
        composeRule.waitForIdle()

        // Mutate plain non-state yaw after initial composition without triggering recomposition.
        liveBodyYaw = 0.85f
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_preset_behind").performClick()
        composeRule.waitForIdle()
        assertEquals(CameraMode.ORBIT, cameraRig.mode)
        assertEquals("Behind preset must read updated live yaw", 0.85f, cameraRig.yaw, 0.0001f)
        assertEquals(CameraRig.DEFAULT_PITCH, cameraRig.pitch, 0.0001f)
        assertEquals(CameraRig.DEFAULT_DISTANCE, cameraRig.distance, 0.0001f)

        liveBodyYaw = -0.60f
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_preset_front").performClick()
        composeRule.waitForIdle()
        assertEquals(CameraMode.FOCUS, cameraRig.mode)
        assertEquals(
            "Front preset must read updated live yaw",
            -0.60f + PI.toFloat(),
            cameraRig.yaw,
            0.0001f,
        )

        liveBodyYaw = 1.25f
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_preset_overhead").performClick()
        composeRule.waitForIdle()
        assertEquals(CameraMode.ORBIT, cameraRig.mode)
        assertEquals("Overhead preset must read updated live yaw", 1.25f, cameraRig.yaw, 0.0001f)
        assertEquals(1.15f, cameraRig.pitch, 0.0001f)
        assertEquals(12.0f, cameraRig.distance, 0.0001f)

        liveBodyYaw = -1.10f
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_preset_reset").performClick()
        composeRule.waitForIdle()
        assertEquals(CameraMode.ORBIT, cameraRig.mode)
        assertEquals("Reset button must read updated live yaw", -1.10f, cameraRig.yaw, 0.0001f)
        assertEquals(CameraRig.DEFAULT_PITCH, cameraRig.pitch, 0.0001f)
        assertEquals(CameraRig.DEFAULT_DISTANCE, cameraRig.distance, 0.0001f)

        liveBodyYaw = 0.45f
        val resetAction = composeRule
            .onNodeWithTag("world_touch_cockpit_trackpad_surface")
            .fetchSemanticsNode()
            .config[SemanticsActions.CustomActions]
            .first { it.label == "Reset" }
        assertTrue(resetAction.action())
        assertEquals(CameraMode.ORBIT, cameraRig.mode)
        assertEquals("TalkBack Reset action must read updated live yaw", 0.45f, cameraRig.yaw, 0.0001f)
        assertEquals(CameraRig.DEFAULT_PITCH, cameraRig.pitch, 0.0001f)
        assertEquals(CameraRig.DEFAULT_DISTANCE, cameraRig.distance, 0.0001f)
    }

    @Test
    fun `Theater Mode non-TRACKPAD tabs and modal overlays on TRACKPAD suppress touch and hardware movement through unified gate`() {
        val input = WorldInputController(InputConfig.DEFAULT).apply {
            worldActive = true
            viewportFocused = true
        }

        // TRACKPAD with no modal overlay allows both hardware and touch movement dispatch.
        val trackpadSuppressed = resolveWorldInputOverlaySuppressed(
            anyOverlayOpen = false,
            theaterCockpitActive = true,
            theaterCockpitTab = TouchCockpitTab.TRACKPAD,
        )
        assertFalse(trackpadSuppressed)
        assertTrue(
            shouldDispatchWorldInput(
                isWorldResumed = true,
                isWindowFocused = true,
                overlaySuppressed = trackpadSuppressed,
            ),
        )
        input.overlayOpen = trackpadSuppressed
        assertTrue(input.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
        assertTrue(input.axes.value.moveForward > 0.5f)

        // Switching to any non-TRACKPAD tab suppresses both hardware input and the touch movement loop through the same gate.
        for (tab in listOf(
            TouchCockpitTab.CHAT,
            TouchCockpitTab.RADAR,
            TouchCockpitTab.INVENTORY,
            TouchCockpitTab.PHOTOTOOLS,
        )) {
            input.overlayOpen = false
            assertTrue(input.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
            val suppressed = resolveWorldInputOverlaySuppressed(
                anyOverlayOpen = false,
                theaterCockpitActive = true,
                theaterCockpitTab = tab,
            )
            assertTrue("$tab must set worldInputOverlaySuppressed=true", suppressed)
            assertFalse(
                "$tab must disable isWorldInputActive via shouldDispatchWorldInput",
                shouldDispatchWorldInput(
                    isWorldResumed = true,
                    isWindowFocused = true,
                    overlaySuppressed = suppressed,
                ),
            )
            input.overlayOpen = suppressed
            assertEquals("Hardware axes must clear on $tab", 0f, input.axes.value.moveForward, 0.0001f)
            assertFalse("Hardware movement must be ignored on $tab", input.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
        }

        // Opening a modal overlay while on TRACKPAD suppresses both hardware and touch movement through the same gate.
        input.overlayOpen = false
        assertTrue(input.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
        val modalOnTrackpadSuppressed = resolveWorldInputOverlaySuppressed(
            anyOverlayOpen = true,
            theaterCockpitActive = true,
            theaterCockpitTab = TouchCockpitTab.TRACKPAD,
        )
        assertTrue("Modal overlay on TRACKPAD must set worldInputOverlaySuppressed=true", modalOnTrackpadSuppressed)
        assertFalse(
            "Modal overlay on TRACKPAD must disable isWorldInputActive via shouldDispatchWorldInput",
            shouldDispatchWorldInput(
                isWorldResumed = true,
                isWindowFocused = true,
                overlaySuppressed = modalOnTrackpadSuppressed,
            ),
        )
        input.overlayOpen = modalOnTrackpadSuppressed
        assertEquals("Hardware axes must clear when modal overlay opens on TRACKPAD", 0f, input.axes.value.moveForward, 0.0001f)
        assertFalse(
            "Hardware movement must be ignored when modal overlay opens on TRACKPAD",
            input.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true),
        )
    }

    @Test
    fun `WorldTouchCockpit shows ContextualFireButton in Mouselook or script button capture and resets fire on release and tab switch`() {
        val cameraRig = CameraRig()
        var driveState by mutableStateOf(TouchCockpitDriveState())
        val fireTransitions = mutableListOf<Boolean>()
        val presentationState = ExternalPresentationState(
            theaterModeEnabled = true,
            activeDisplayId = 3,
            activeDisplayName = "AR Glasses",
            externalSurfaceReady = true,
        )

        composeRule.setContent {
            MaterialTheme {
                WorldTouchCockpit(
                    presentationState = presentationState,
                    cameraRig = cameraRig,
                    bodyYawRadiansProvider = { 0f },
                    onToggleShowWornHuds = {},
                    onExitTheaterMode = {},
                    chatContent = { Text("Mock Chat Pane") },
                    radarContent = { Text("Mock Radar Pane") },
                    inventoryContent = { Text("Mock Inventory Pane") },
                    phototoolsContent = { Text("Mock Phototools Pane") },
                    driveState = driveState,
                    driveCallbacks = TouchCockpitDriveCallbacks(
                        onTouchFirePressedChange = { pressed ->
                            fireTransitions += pressed
                            driveState = driveState.copy(touchFirePressed = pressed)
                        },
                    ),
                )
            }
        }

        // Hidden in ORBIT without script button capture.
        composeRule.onNodeWithTag("world_fire_button").assertDoesNotExist()

        // Appears in CameraMode.MOUSELOOK with >= 64.dp target size and press/hold semantics.
        driveState = driveState.copy(camMode = CameraMode.MOUSELOOK)
        composeRule.waitForIdle()
        val fireNode = composeRule.onNodeWithTag("world_fire_button")
        val _ = fireNode.assertIsDisplayed()
        val _ = fireNode.assertWidthIsAtLeast(64.dp)
        val _ = fireNode.assertHeightIsAtLeast(64.dp)

        // Press-and-hold drives touchFirePressed=true; release resets to false.
        val _ = fireNode.performTouchInput { down(center) }
        composeRule.waitForIdle()
        assertTrue("Holding Fire must set touchFirePressed=true", driveState.touchFirePressed)

        val _ = fireNode.performTouchInput { up() }
        composeRule.waitForIdle()
        assertFalse("Releasing Fire must reset touchFirePressed=false", driveState.touchFirePressed)

        // Switching away from TRACKPAD while fire is active resets touchFirePressed=false on dispose.
        val _ = fireNode.performTouchInput { down(pointerId = 1, position = center) }
        composeRule.waitForIdle()
        assertTrue("Fire should be active before tab switch", driveState.touchFirePressed)

        val _ = composeRule.onNodeWithTag("world_touch_cockpit_tab_chat").performClick()
        composeRule.waitForIdle()
        assertFalse("Switching away from Trackpad tab must reset touchFirePressed=false", driveState.touchFirePressed)
        composeRule.onNodeWithTag("world_fire_button").assertDoesNotExist()

        // Returning to TRACKPAD in ORBIT with script button capture displays Fire button.
        driveState = driveState.copy(
            camMode = CameraMode.ORBIT,
            scriptControls = ScriptControlState(capturedMask = ScriptControlState.BUTTON_CAPTURE_MASK),
        )
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_tab_trackpad").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_fire_button").assertIsDisplayed()
        assertTrue("Fire transitions should record true and false states", fireTransitions.contains(true) && fireTransitions.contains(false))
    }

    @Test
    fun `WorldTouchCockpit keeps Release Keys chip visible across all tabs when script controls are captured and respects connection state`() {
        val cameraRig = CameraRig()
        var releaseClicks = 0
        var driveState by mutableStateOf(
            TouchCockpitDriveState(
                isConnected = true,
                scriptControls = ScriptControlState(capturedMask = 0x1L),
            ),
        )
        val presentationState = ExternalPresentationState(
            theaterModeEnabled = true,
            activeDisplayId = 3,
            activeDisplayName = "AR Glasses",
            externalSurfaceReady = true,
        )

        composeRule.setContent {
            MaterialTheme {
                WorldTouchCockpit(
                    presentationState = presentationState,
                    cameraRig = cameraRig,
                    bodyYawRadiansProvider = { 0f },
                    onToggleShowWornHuds = {},
                    onExitTheaterMode = {},
                    chatContent = { Text("Mock Chat Pane") },
                    radarContent = { Text("Mock Radar Pane") },
                    inventoryContent = { Text("Mock Inventory Pane") },
                    phototoolsContent = { Text("Mock Phototools Pane") },
                    driveState = driveState,
                    driveCallbacks = TouchCockpitDriveCallbacks(
                        onReleaseScriptControls = { releaseClicks++ },
                    ),
                )
            }
        }

        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val tabs = listOf(
            "world_touch_cockpit_tab_trackpad",
            "world_touch_cockpit_tab_chat",
            "world_touch_cockpit_tab_radar",
            "world_touch_cockpit_tab_inventory",
            "world_touch_cockpit_tab_phototools",
        )
        for (tabTag in tabs) {
            val _ = composeRule.onNodeWithTag(tabTag).performClick()
            composeRule.waitForIdle()
            val chipNode = composeRule.onNodeWithTag("world_touch_cockpit_release_keys_chip")
            val _ = chipNode.assertIsDisplayed()
            val _ = chipNode.assertIsEnabled()
            val _ = chipNode.assertWidthIsAtLeast(48.dp)
            val _ = chipNode.assertHeightIsAtLeast(48.dp)
            val _ = chipNode.assertContentDescriptionEquals(app.getString(FeatureWorldToolsR.string.world_release_keys_cd))
            val _ = chipNode.performClick()
            composeRule.waitForIdle()
        }
        assertEquals("Release Keys chip should invoke callback across all 5 cockpit tabs", tabs.size, releaseClicks)

        // When disconnected, Release Keys chip stays visible while captured but is disabled.
        driveState = driveState.copy(isConnected = false)
        composeRule.waitForIdle()
        val disabledChip = composeRule.onNodeWithTag("world_touch_cockpit_release_keys_chip")
        val _ = disabledChip.assertIsDisplayed()
        val _ = disabledChip.assertIsNotEnabled()
        val disconnectedStateDesc = disabledChip.fetchSemanticsNode().config[SemanticsProperties.StateDescription]
        assertEquals(app.getString(FeatureWorldToolsR.string.world_touch_cockpit_disconnected_state), disconnectedStateDesc)

        // Clearing captured script controls hides the chip.
        driveState = driveState.copy(scriptControls = ScriptControlState.NONE)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_touch_cockpit_release_keys_chip").assertDoesNotExist()
    }

    @Test
    fun `WorldTouchCockpit keeps Exit Mouselook visible across all tabs, toggles back to ORBIT when unlocked, and disables with RLVa locked semantics when forced`() {
        val cameraRig = CameraRig()
        cameraRig.selectMode(CameraMode.MOUSELOOK, avatarYaw = 0f)
        var driveState by mutableStateOf(
            TouchCockpitDriveState(
                camMode = cameraRig.mode,
                isMouselookForced = false,
            ),
        )
        val presentationState = ExternalPresentationState(
            theaterModeEnabled = true,
            activeDisplayId = 3,
            activeDisplayName = "AR Glasses",
            externalSurfaceReady = true,
        )

        composeRule.setContent {
            MaterialTheme {
                WorldTouchCockpit(
                    presentationState = presentationState,
                    cameraRig = cameraRig,
                    bodyYawRadiansProvider = { 0f },
                    onToggleShowWornHuds = {},
                    onExitTheaterMode = {},
                    chatContent = { Text("Mock Chat Pane") },
                    radarContent = { Text("Mock Radar Pane") },
                    inventoryContent = { Text("Mock Inventory Pane") },
                    phototoolsContent = { Text("Mock Phototools Pane") },
                    driveState = driveState,
                    driveCallbacks = TouchCockpitDriveCallbacks(
                        onToggleMouselook = {
                            cameraRig.toggleMouselook(avatarYaw = 0f)
                            driveState = driveState.copy(camMode = cameraRig.mode)
                        },
                    ),
                )
            }
        }

        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val tabs = listOf(
            "world_touch_cockpit_tab_trackpad",
            "world_touch_cockpit_tab_chat",
            "world_touch_cockpit_tab_radar",
            "world_touch_cockpit_tab_inventory",
            "world_touch_cockpit_tab_phototools",
        )

        // When RLVa forces Mouselook, Exit Mouselook remains visible across all tabs, is disabled,
        // exposes world_rlva_locked_state, and does not exit Mouselook.
        driveState = driveState.copy(isMouselookForced = true)
        composeRule.waitForIdle()
        for (tabTag in tabs) {
            val _ = composeRule.onNodeWithTag(tabTag).performClick()
            composeRule.waitForIdle()
            val exitNode = composeRule.onNodeWithTag("world_touch_cockpit_exit_mouselook_button")
            val _ = exitNode.assertIsDisplayed()
            val _ = exitNode.assertIsNotEnabled()
            val _ = exitNode.assertWidthIsAtLeast(48.dp)
            val _ = exitNode.assertHeightIsAtLeast(48.dp)
            val _ = exitNode.assertContentDescriptionEquals(app.getString(FeatureWorldToolsR.string.world_touch_cockpit_exit_mouselook_cd))
            val stateDesc = exitNode.fetchSemanticsNode().config[SemanticsProperties.StateDescription]
            assertEquals(app.getString(FeatureWorldToolsR.string.world_rlva_locked_state), stateDesc)
        }
        assertEquals(CameraMode.MOUSELOOK, cameraRig.mode)

        // Unlocking RLVa enables Exit Mouselook, and tapping it returns CameraRig to ORBIT and hides the button.
        driveState = driveState.copy(isMouselookForced = false)
        composeRule.waitForIdle()
        val unlockedExitNode = composeRule.onNodeWithTag("world_touch_cockpit_exit_mouselook_button")
        val _ = unlockedExitNode.assertIsDisplayed()
        val _ = unlockedExitNode.assertIsEnabled()
        val _ = unlockedExitNode.performClick()
        composeRule.waitForIdle()

        assertEquals("Tapping Exit Mouselook should return CameraRig to ORBIT", CameraMode.ORBIT, cameraRig.mode)
        composeRule.onNodeWithTag("world_touch_cockpit_exit_mouselook_button").assertDoesNotExist()
    }

    @Test
    fun `CameraTrackpadPane preserves active touch input when driveCallbacks changes on recomposition and disposes with latest callbacks on tab switch`() {
        val cameraRig = CameraRig()
        var callbackGeneration by mutableIntStateOf(0)
        val staleJoystickUpdates = mutableListOf<TouchJoystickState>()
        var staleCancelVerticalCalls = 0
        val staleFireUpdates = mutableListOf<Boolean>()

        val latestJoystickUpdates = mutableListOf<TouchJoystickState>()
        var latestCancelVerticalCalls = 0
        val latestFireUpdates = mutableListOf<Boolean>()

        val presentationState = ExternalPresentationState(
            theaterModeEnabled = true,
            activeDisplayId = 3,
            activeDisplayName = "AR Glasses",
            externalSurfaceReady = true,
        )

        composeRule.setContent {
            val callbacks = if (callbackGeneration == 0) {
                TouchCockpitDriveCallbacks(
                    onTouchJoystickStateChange = { staleJoystickUpdates += it },
                    onCancelVerticalStep = { staleCancelVerticalCalls++ },
                    onTouchFirePressedChange = { staleFireUpdates += it },
                )
            } else {
                TouchCockpitDriveCallbacks(
                    onTouchJoystickStateChange = { latestJoystickUpdates += it },
                    onCancelVerticalStep = { latestCancelVerticalCalls++ },
                    onTouchFirePressedChange = { latestFireUpdates += it },
                )
            }
            MaterialTheme {
                WorldTouchCockpit(
                    presentationState = presentationState,
                    cameraRig = cameraRig,
                    bodyYawRadiansProvider = { 0f },
                    onToggleShowWornHuds = {},
                    onExitTheaterMode = {},
                    chatContent = { Text("Mock Chat Pane") },
                    radarContent = { Text("Mock Radar Pane") },
                    inventoryContent = { Text("Mock Inventory Pane") },
                    phototoolsContent = { Text("Mock Phototools Pane") },
                    driveState = TouchCockpitDriveState(
                        camMode = CameraMode.MOUSELOOK,
                        touchFirePressed = true,
                    ),
                    driveCallbacks = callbacks,
                )
            }
        }

        composeRule.waitForIdle()
        assertTrue("Initial render must not reset joystick", staleJoystickUpdates.isEmpty())
        assertEquals("Initial render must not cancel vertical steps", 0, staleCancelVerticalCalls)
        assertTrue("Initial render must not reset fire input", staleFireUpdates.isEmpty())

        // Recompose with a new TouchCockpitDriveCallbacks instance while staying on TRACKPAD.
        callbackGeneration = 1
        composeRule.waitForIdle()

        assertTrue(
            "Recomposition with a new driveCallbacks instance must not reset joystick",
            staleJoystickUpdates.isEmpty() && latestJoystickUpdates.isEmpty(),
        )
        assertEquals(
            "Recomposition with a new driveCallbacks instance must not cancel vertical steps",
            0,
            staleCancelVerticalCalls + latestCancelVerticalCalls,
        )
        assertTrue(
            "Recomposition with a new driveCallbacks instance must not clear fire input",
            staleFireUpdates.isEmpty() && latestFireUpdates.isEmpty(),
        )

        // Switching away from TRACKPAD must invoke the latest disposal callbacks, not stale ones.
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_tab_chat").performClick()
        composeRule.waitForIdle()

        assertTrue("Stale joystick callback must not be invoked on dispose", staleJoystickUpdates.isEmpty())
        assertEquals("Stale cancel vertical callback must not be invoked on dispose", 0, staleCancelVerticalCalls)
        assertTrue("Stale fire callback must not be invoked on dispose", staleFireUpdates.isEmpty())

        assertTrue(
            "Switching away from TRACKPAD must reset joystick via latest callbacks",
            latestJoystickUpdates.isNotEmpty() && latestJoystickUpdates.all { it == TouchJoystickState.NEUTRAL },
        )
        assertEquals(
            "Switching away from TRACKPAD must cancel vertical steps via latest callbacks",
            1,
            latestCancelVerticalCalls,
        )
        assertTrue(
            "Switching away from TRACKPAD must clear fire input via latest callbacks",
            latestFireUpdates.contains(false) && latestFireUpdates.none { it },
        )
    }

    @Test
    fun `WorldTouchCockpit invokes latest disposal callbacks when removed from composition after driveCallbacks update`() {
        val cameraRig = CameraRig()
        var showCockpit by mutableStateOf(true)
        var callbackGeneration by mutableIntStateOf(0)

        val staleJoystickUpdates = mutableListOf<TouchJoystickState>()
        var staleCancelVerticalCalls = 0
        val staleFireUpdates = mutableListOf<Boolean>()

        val latestJoystickUpdates = mutableListOf<TouchJoystickState>()
        var latestCancelVerticalCalls = 0
        val latestFireUpdates = mutableListOf<Boolean>()

        val presentationState = ExternalPresentationState(
            theaterModeEnabled = true,
            activeDisplayId = 3,
            activeDisplayName = "AR Glasses",
            externalSurfaceReady = true,
        )

        composeRule.setContent {
            MaterialTheme {
                if (showCockpit) {
                    val callbacks = if (callbackGeneration == 0) {
                        TouchCockpitDriveCallbacks(
                            onTouchJoystickStateChange = { staleJoystickUpdates += it },
                            onCancelVerticalStep = { staleCancelVerticalCalls++ },
                            onTouchFirePressedChange = { staleFireUpdates += it },
                        )
                    } else {
                        TouchCockpitDriveCallbacks(
                            onTouchJoystickStateChange = { latestJoystickUpdates += it },
                            onCancelVerticalStep = { latestCancelVerticalCalls++ },
                            onTouchFirePressedChange = { latestFireUpdates += it },
                        )
                    }
                    WorldTouchCockpit(
                        presentationState = presentationState,
                        cameraRig = cameraRig,
                        bodyYawRadiansProvider = { 0f },
                        onToggleShowWornHuds = {},
                        onExitTheaterMode = {},
                        chatContent = { Text("Mock Chat Pane") },
                        radarContent = { Text("Mock Radar Pane") },
                        inventoryContent = { Text("Mock Inventory Pane") },
                        phototoolsContent = { Text("Mock Phototools Pane") },
                        driveState = TouchCockpitDriveState(
                            camMode = CameraMode.MOUSELOOK,
                            touchFirePressed = true,
                        ),
                        driveCallbacks = callbacks,
                    )
                }
            }
        }

        composeRule.waitForIdle()
        callbackGeneration = 1
        composeRule.waitForIdle()

        assertTrue("Recomposition must not reset joystick", staleJoystickUpdates.isEmpty() && latestJoystickUpdates.isEmpty())
        assertEquals("Recomposition must not cancel vertical steps", 0, staleCancelVerticalCalls + latestCancelVerticalCalls)
        assertTrue("Recomposition must not clear fire input", staleFireUpdates.isEmpty() && latestFireUpdates.isEmpty())

        // Removing WorldTouchCockpit (exiting Theater Mode) must invoke the latest disposal callbacks.
        showCockpit = false
        composeRule.waitForIdle()

        assertTrue("Stale joystick callback must not run on unmount", staleJoystickUpdates.isEmpty())
        assertEquals("Stale cancel vertical callback must not run on unmount", 0, staleCancelVerticalCalls)
        assertTrue("Stale fire callback must not run on unmount", staleFireUpdates.isEmpty())

        assertTrue(
            "Removing WorldTouchCockpit must reset joystick via latest callbacks",
            latestJoystickUpdates.isNotEmpty() && latestJoystickUpdates.all { it == TouchJoystickState.NEUTRAL },
        )
        assertEquals(
            "Removing WorldTouchCockpit must cancel vertical steps via latest callbacks",
            1,
            latestCancelVerticalCalls,
        )
        assertTrue(
            "Removing WorldTouchCockpit must clear fire input via latest callbacks",
            latestFireUpdates.contains(false) && latestFireUpdates.none { it },
        )
    }

    @Test
    fun `WorldTouchCockpit disables drive deck and posture buttons and blocks callbacks when inputEnabled is false`() {
        val cameraRig = CameraRig()
        var driveState by mutableStateOf(
            TouchCockpitDriveState(
                isConnected = true,
                isSeated = false,
                isGroundSitting = false,
                isFlying = false,
                movementControlStyle = MovementControlStyle.DPAD,
                joystickHorizontalMode = JoystickHorizontalMode.TURN,
                parcelAllowsFly = true,
                rlvaCanFly = true,
                rlvaCanAlwaysRun = true,
                rlvaCanSitGround = true,
                inputEnabled = false,
            ),
        )
        var styleToggles = 0
        var horizontalModeToggles = 0
        val forwardPulses = mutableListOf<Int>()
        val turnPulses = mutableListOf<Int>()
        val strafePulses = mutableListOf<Int>()
        val verticalPulses = mutableListOf<Int>()
        var flyToggles = 0
        var runToggles = 0
        var groundSits = 0

        val presentationState = ExternalPresentationState(
            theaterModeEnabled = true,
            activeDisplayId = 3,
            activeDisplayName = "AR Glasses",
            externalSurfaceReady = true,
        )

        composeRule.setContent {
            MaterialTheme {
                WorldTouchCockpit(
                    presentationState = presentationState,
                    cameraRig = cameraRig,
                    bodyYawRadiansProvider = { 0f },
                    onToggleShowWornHuds = {},
                    onExitTheaterMode = {},
                    chatContent = { Text("Mock Chat Pane") },
                    radarContent = { Text("Mock Radar Pane") },
                    inventoryContent = { Text("Mock Inventory Pane") },
                    phototoolsContent = { Text("Mock Phototools Pane") },
                    driveState = driveState,
                    driveCallbacks = TouchCockpitDriveCallbacks(
                        onPulseForwardStep = { forwardPulses += it },
                        onPulseTurnStep = { turnPulses += it },
                        onPulseStrafeStep = { strafePulses += it },
                        onPulseVerticalStep = { verticalPulses += it },
                        onToggleFly = { flyToggles++ },
                        onToggleAlwaysRun = { runToggles++ },
                        onSitOnGround = { groundSits++ },
                        onToggleMovementStyle = { styleToggles++ },
                        onToggleHorizontalMode = { horizontalModeToggles++ },
                    ),
                )
            }
        }

        val gatedTags = listOf(
            "world_touch_cockpit_movement_style_toggle",
            "world_touch_cockpit_horizontal_mode_toggle",
            "world_touch_cockpit_move_forward",
            "world_touch_cockpit_move_back",
            "world_touch_cockpit_move_left",
            "world_touch_cockpit_move_right",
            "world_touch_cockpit_move_up",
            "world_touch_cockpit_move_down",
            "world_touch_cockpit_fly_toggle",
            "world_touch_cockpit_always_run_toggle",
            "world_touch_cockpit_sit_ground",
        )

        for (tag in gatedTags) {
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.assertIsDisplayed()
            val _ = node.assertIsNotEnabled()
            val _ = node.performClick()
        }
        composeRule.waitForIdle()

        assertEquals(0, styleToggles)
        assertEquals(0, horizontalModeToggles)
        assertTrue(forwardPulses.isEmpty())
        assertTrue(turnPulses.isEmpty())
        assertTrue(strafePulses.isEmpty())
        assertTrue(verticalPulses.isEmpty())
        assertEquals(0, flyToggles)
        assertEquals(0, runToggles)
        assertEquals(0, groundSits)

        // Re-enabling input re-enables all drive deck and posture row controls.
        driveState = driveState.copy(inputEnabled = true)
        composeRule.waitForIdle()
        for (tag in gatedTags) {
            val _ = composeRule.onNodeWithTag(tag).assertIsEnabled()
        }
    }

    @Test
    fun `WorldTouchCockpit cancels active holds and resets directional and vertical press timing when inputEnabled becomes false`() {
        val cameraRig = CameraRig()
        var driveState by mutableStateOf(
            TouchCockpitDriveState(
                isConnected = true,
                isSeated = false,
                isFlying = true,
                movementControlStyle = MovementControlStyle.DPAD,
                inputEnabled = true,
                touchFirePressed = true,
            ),
        )
        val driveInteractions = TouchCockpitDriveInteractions()
        val joystickStates = mutableListOf<TouchJoystickState>()
        var verticalCancels = 0
        val fireStates = mutableListOf<Boolean>()
        val forwardPulses = mutableListOf<Int>()
        val verticalPulses = mutableListOf<Int>()

        val presentationState = ExternalPresentationState(
            theaterModeEnabled = true,
            activeDisplayId = 3,
            activeDisplayName = "AR Glasses",
            externalSurfaceReady = true,
        )

        composeRule.setContent {
            MaterialTheme {
                WorldTouchCockpit(
                    presentationState = presentationState,
                    cameraRig = cameraRig,
                    bodyYawRadiansProvider = { 0f },
                    onToggleShowWornHuds = {},
                    onExitTheaterMode = {},
                    chatContent = { Text("Mock Chat Pane") },
                    radarContent = { Text("Mock Radar Pane") },
                    inventoryContent = { Text("Mock Inventory Pane") },
                    phototoolsContent = { Text("Mock Phototools Pane") },
                    driveState = driveState,
                    driveInteractions = driveInteractions,
                    driveCallbacks = TouchCockpitDriveCallbacks(
                        onTouchJoystickStateChange = { joystickStates += it },
                        onPulseForwardStep = { forwardPulses += it },
                        onPulseVerticalStep = { verticalPulses += it },
                        onCancelVerticalStep = { verticalCancels++ },
                        onTouchFirePressedChange = { fireStates += it },
                    ),
                )
            }
        }

        // Hold directional button past the sustained-hold threshold, then disable input as a modal opens.
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_move_forward").performTouchInput {
            down(center)
        }
        composeRule.waitForIdle()

        ShadowSystemClock.advanceBy(Duration.ofMillis(300))

        // Opening a modal overlay disables input, cancels active holds, and clears stored press timestamps.
        driveState = driveState.copy(inputEnabled = false)
        composeRule.waitForIdle()

        assertEquals(TouchJoystickState.NEUTRAL, joystickStates.lastOrNull())
        assertTrue("Disabling input must cancel active vertical steps", verticalCancels >= 1)
        assertEquals(false, fireStates.lastOrNull())

        val _ = composeRule.onNodeWithTag("world_touch_cockpit_move_forward").performTouchInput {
            up()
        }
        composeRule.waitForIdle()

        // After closing the overlay, a direct click must trigger a forward step pulse rather than being
        // suppressed by a stale pre-overlay pressStartedAtMs timestamp.
        driveState = driveState.copy(inputEnabled = true)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_touch_cockpit_move_forward").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(1), forwardPulses)

        // Repeat for the vertical button: hold past threshold, disable input, release, re-enable, then click.
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_move_up").performTouchInput {
            down(center)
        }
        composeRule.waitForIdle()

        ShadowSystemClock.advanceBy(Duration.ofMillis(300))

        val cancelsBeforeSecondDisable = verticalCancels
        driveState = driveState.copy(inputEnabled = false)
        composeRule.waitForIdle()
        assertTrue("Disabling input again must cancel active vertical steps", verticalCancels > cancelsBeforeSecondDisable)

        val _ = composeRule.onNodeWithTag("world_touch_cockpit_move_up").performTouchInput {
            up()
        }
        composeRule.waitForIdle()

        driveState = driveState.copy(inputEnabled = true)
        composeRule.waitForIdle()

        val cancelsBeforeClick = verticalCancels
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_move_up").performClick()
        composeRule.waitForIdle()

        assertEquals(listOf(1), verticalPulses)
        assertEquals(
            "Cleared pressStartedAtMs should trigger step click rather than sustained-hold release",
            cancelsBeforeClick,
            verticalCancels,
        )
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun `CameraTrackpadPane gates buttons gestures TalkBack actions and D-pad capture on inputEnabled`() {
        val cameraRig = CameraRig()
        var driveState by mutableStateOf(TouchCockpitDriveState(inputEnabled = true))
        val presentationState = ExternalPresentationState(
            theaterModeEnabled = true,
            activeDisplayId = 3,
            activeDisplayName = "AR Glasses",
            externalSurfaceReady = true,
        )

        composeRule.setContent {
            MaterialTheme {
                WorldTouchCockpit(
                    presentationState = presentationState,
                    cameraRig = cameraRig,
                    bodyYawRadiansProvider = { 0f },
                    onToggleShowWornHuds = {},
                    onExitTheaterMode = {},
                    chatContent = { Text("Mock Chat Pane") },
                    radarContent = { Text("Mock Radar Pane") },
                    inventoryContent = { Text("Mock Inventory Pane") },
                    phototoolsContent = { Text("Mock Phototools Pane") },
                    worldKeyboardFocusActive = false,
                    driveState = driveState,
                )
            }
        }

        val trackpad = composeRule.onNodeWithTag("world_touch_cockpit_trackpad_surface")
        val cameraButtonTags = listOf(
            "world_touch_cockpit_orbit_left",
            "world_touch_cockpit_orbit_right",
            "world_touch_cockpit_orbit_up",
            "world_touch_cockpit_orbit_down",
            "world_touch_cockpit_zoom_in",
            "world_touch_cockpit_zoom_out",
            "world_touch_cockpit_preset_behind",
            "world_touch_cockpit_preset_front",
            "world_touch_cockpit_preset_overhead",
            "world_touch_cockpit_preset_reset",
        )

        // While inputEnabled = true, TalkBack actions are present and D-pad capture orbits the camera.
        val enabledCustomActions = trackpad.fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertTrue("Trackpad should expose TalkBack custom actions when enabled", enabledCustomActions.isNotEmpty())
        val _ = trackpad.requestFocus()
        composeRule.waitForIdle()
        val yawBeforeCaptureOrbit = cameraRig.yaw
        val _ = trackpad.performKeyInput {
            pressKey(Key.DirectionCenter)
            pressKey(Key.DirectionRight)
        }
        composeRule.waitForIdle()
        assertTrue("D-pad capture should orbit camera while inputEnabled=true", cameraRig.yaw < yawBeforeCaptureOrbit)
        assertTrue(
            "Trackpad should be in active D-pad capture mode before overlay opens",
            trackpad.fetchSemanticsNode().config[DpadCaptureActiveKey],
        )

        // Opening an overlay sets driveState.inputEnabled = false (even with worldKeyboardFocusActive = false).
        driveState = driveState.copy(inputEnabled = false)
        composeRule.waitForIdle()

        // Active D-pad capture must exit cleanly, trackpad semantics must be disabled with no TalkBack actions.
        val disabledTrackpadNode = trackpad.assertIsNotEnabled().fetchSemanticsNode()
        assertFalse(
            "Opening an overlay must exit active D-pad capture",
            disabledTrackpadNode.config[DpadCaptureActiveKey],
        )
        assertFalse(
            "Trackpad TalkBack custom actions must be omitted when inputEnabled=false",
            SemanticsActions.CustomActions in disabledTrackpadNode.config,
        )

        // All 10 Theater trackpad camera buttons must be disabled and ignore clicks.
        val yawWhileDisabled = cameraRig.yaw
        val pitchWhileDisabled = cameraRig.pitch
        val distanceWhileDisabled = cameraRig.distance
        for (tag in cameraButtonTags) {
            val _ = composeRule.onNodeWithTag(tag).assertIsNotEnabled().performClick()
        }
        composeRule.waitForIdle()
        assertEquals(yawWhileDisabled, cameraRig.yaw, 0.0001f)
        assertEquals(pitchWhileDisabled, cameraRig.pitch, 0.0001f)
        assertEquals(distanceWhileDisabled, cameraRig.distance, 0.0001f)

        // Drag and pinch gestures on the trackpad surface must be blocked when inputEnabled = false.
        val _ = trackpad.performTouchInput {
            swipe(
                start = center,
                end = Offset(center.x + 120f, center.y + 80f),
            )
            pinch(
                start0 = Offset(center.x - 40f, center.y),
                end0 = Offset(center.x - 10f, center.y),
                start1 = Offset(center.x + 40f, center.y),
                end1 = Offset(center.x + 10f, center.y),
            )
        }
        composeRule.waitForIdle()
        assertEquals(yawWhileDisabled, cameraRig.yaw, 0.0001f)
        assertEquals(pitchWhileDisabled, cameraRig.pitch, 0.0001f)
        assertEquals(distanceWhileDisabled, cameraRig.distance, 0.0001f)

        // D-pad capture cannot be re-entered and arrow/+/- keys do not move the camera while inputEnabled = false.
        val _ = trackpad.performKeyInput {
            pressKey(Key.DirectionCenter)
            pressKey(Key.DirectionLeft)
            pressKey(Key.Equals)
            pressKey(Key.Minus)
        }
        composeRule.waitForIdle()
        assertFalse(
            "D-pad capture must remain inactive while inputEnabled=false",
            trackpad.fetchSemanticsNode().config[DpadCaptureActiveKey],
        )
        assertEquals(yawWhileDisabled, cameraRig.yaw, 0.0001f)
        assertEquals(distanceWhileDisabled, cameraRig.distance, 0.0001f)

        // Closing the overlay re-enables all 10 camera buttons and TalkBack actions.
        driveState = driveState.copy(inputEnabled = true)
        composeRule.waitForIdle()
        for (tag in cameraButtonTags) {
            val _ = composeRule.onNodeWithTag(tag).assertIsEnabled()
        }
        val restoredCustomActions = trackpad.fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertTrue("Trackpad TalkBack actions must be restored when inputEnabled=true", restoredCustomActions.isNotEmpty())
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_orbit_left").performClick()
        composeRule.waitForIdle()
        assertTrue("Orbit Left button must orbit camera again after inputEnabled=true", cameraRig.yaw > yawWhileDisabled)
    }

    @Test
    fun `CameraTrackpadPane separates single-finger orbit from two-finger pinch zoom and staggered lift`() {
        val cameraRig = CameraRig()
        val presentationState = ExternalPresentationState(
            theaterModeEnabled = true,
            activeDisplayId = 3,
            activeDisplayName = "AR Glasses",
            externalSurfaceReady = true,
        )

        composeRule.setContent {
            MaterialTheme {
                WorldTouchCockpit(
                    presentationState = presentationState,
                    cameraRig = cameraRig,
                    bodyYawRadiansProvider = { 0f },
                    onToggleShowWornHuds = {},
                    onExitTheaterMode = {},
                    chatContent = { Text("Mock Chat Pane") },
                    radarContent = { Text("Mock Radar Pane") },
                    inventoryContent = { Text("Mock Inventory Pane") },
                    phototoolsContent = { Text("Mock Phototools Pane") },
                )
            }
        }

        val trackpad = composeRule.onNodeWithTag("world_touch_cockpit_trackpad_surface")

        // 1. Single-finger drag orbits both yaw and pitch.
        val yawBeforeDrag = cameraRig.yaw
        val pitchBeforeDrag = cameraRig.pitch
        val distanceBeforeDrag = cameraRig.distance
        val _ = trackpad.performTouchInput {
            swipe(
                start = Offset(centerX - 40f, centerY + 30f),
                end = Offset(centerX + 50f, centerY - 30f),
                durationMillis = 120L,
            )
        }
        composeRule.waitForIdle()
        assertNotEquals("Single-finger drag should orbit yaw", yawBeforeDrag, cameraRig.yaw, 0.0001f)
        assertNotEquals("Single-finger drag should orbit pitch", pitchBeforeDrag, cameraRig.pitch, 0.0001f)

        assertEquals("Single-finger orbit must not zoom", distanceBeforeDrag, cameraRig.distance, 0.0001f)

        // 2. A pinch with large centroid drift must zoom without entering FREE_PAN.
        val yawBeforePinch = cameraRig.yaw
        val pitchBeforePinch = cameraRig.pitch
        val distanceBeforePinch = cameraRig.distance
        val _ = trackpad.performTouchInput {
            down(pointerId = 0, position = Offset(centerX - 30f, centerY))
            down(pointerId = 1, position = Offset(centerX + 30f, centerY))
            advanceEventTime(16L)
            // Spread while drifting centroid by (+20, -15) px, beyond the 12px pan deadzone.
            updatePointerTo(pointerId = 0, position = Offset(centerX - 40f, centerY - 15f))
            updatePointerTo(pointerId = 1, position = Offset(centerX + 80f, centerY - 15f))
            move()
            advanceEventTime(16L)
            // Hold separation fixed while the centroid drifts again; pinch classification must stay latched.
            updatePointerTo(pointerId = 0, position = Offset(centerX - 25f, centerY + 10f))
            updatePointerTo(pointerId = 1, position = Offset(centerX + 95f, centerY + 10f))
            move()
            advanceEventTime(16L)
            up(pointerId = 0)
            up(pointerId = 1)
        }
        composeRule.waitForIdle()
        assertTrue(
            "Two-finger pinch-out should decrease camera distance",
            cameraRig.distance < distanceBeforePinch,
        )
        assertEquals("Two-finger pinch with centroid drift must not change yaw", yawBeforePinch, cameraRig.yaw, 0.0001f)
        assertEquals(
            "Two-finger pinch with centroid drift must not change pitch",
            pitchBeforePinch,
            cameraRig.pitch,
            0.0001f,
        )
        assertEquals(
            "Large centroid drift during pinch should remain in ORBIT mode",
            CameraMode.ORBIT,
            cameraRig.mode,
        )

        // 3. Staggered finger lift after a two-finger pinch must not trigger a stray single-finger orbit jump.
        val yawBeforeStaggered = cameraRig.yaw
        val pitchBeforeStaggered = cameraRig.pitch
        val distanceBeforeStaggered = cameraRig.distance
        val _ = trackpad.performTouchInput {
            down(pointerId = 0, position = Offset(centerX - 60f, centerY))
            down(pointerId = 1, position = Offset(centerX + 60f, centerY))
            advanceEventTime(16L)
            // Pinch fingers together (zoom out) simultaneously with slight centroid drift.
            updatePointerTo(pointerId = 0, position = Offset(centerX - 25f, centerY + 3f))
            updatePointerTo(pointerId = 1, position = Offset(centerX + 35f, centerY + 3f))
            move()
            advanceEventTime(16L)
            // Lift finger 1 first, then move remaining finger 0 significantly before releasing.
            up(pointerId = 1)
            advanceEventTime(16L)
            moveTo(pointerId = 0, position = Offset(centerX + 55f, centerY - 45f))
            advanceEventTime(16L)
            up(pointerId = 0)
        }
        composeRule.waitForIdle()
        assertTrue(
            "Two-finger pinch-in should increase camera distance",
            cameraRig.distance > distanceBeforeStaggered,
        )
        assertEquals(
            "Staggered finger lift must not orbit yaw",
            yawBeforeStaggered,
            cameraRig.yaw,
            0.0001f,
        )
        assertEquals(
            "Staggered finger lift must not orbit pitch",
            pitchBeforeStaggered,
            cameraRig.pitch,
            0.0001f,
        )

        // 4. Once all pointers release, a subsequent single-finger drag orbits normally again.
        val _ = trackpad.performTouchInput {
            swipe(
                start = Offset(centerX, centerY),
                end = Offset(centerX - 60f, centerY + 40f),
                durationMillis = 100L,
            )
        }
        composeRule.waitForIdle()
        assertNotEquals(
            "Single-finger drag after all pointers lift should orbit yaw again",
            yawBeforeStaggered,
            cameraRig.yaw,
            0.0001f,
        )
        assertNotEquals(
            "Single-finger drag after all pointers lift should orbit pitch again",
            pitchBeforeStaggered,
            cameraRig.pitch,
            0.0001f,
        )

        // 5. A new parallel two-finger drag is still an intentional pan, not a pinch.
        val distanceBeforePan = cameraRig.distance
        val _ = trackpad.performTouchInput {
            down(pointerId = 0, position = Offset(centerX - 30f, centerY))
            down(pointerId = 1, position = Offset(centerX + 30f, centerY))
            advanceEventTime(16L)
            updatePointerTo(pointerId = 0, position = Offset(centerX, centerY + 20f))
            updatePointerTo(pointerId = 1, position = Offset(centerX + 60f, centerY + 20f))
            move()
            up(pointerId = 0)
            up(pointerId = 1)
        }
        composeRule.waitForIdle()
        assertEquals("Parallel two-finger drag must enter FREE_PAN", CameraMode.FREE_PAN, cameraRig.mode)
        assertEquals("Parallel two-finger drag must not zoom", distanceBeforePan, cameraRig.distance, 0.0001f)
    }

    @Test
    fun `CameraTrackpadPane allows two-finger pan during small spread jitter without zooming`() {
        val cameraRig = CameraRig()
        val presentationState = ExternalPresentationState(
            theaterModeEnabled = true,
            activeDisplayId = 3,
            activeDisplayName = "AR Glasses",
            externalSurfaceReady = true,
        )

        composeRule.setContent {
            MaterialTheme {
                WorldTouchCockpit(
                    presentationState = presentationState,
                    cameraRig = cameraRig,
                    bodyYawRadiansProvider = { 0f },
                    onToggleShowWornHuds = {},
                    onExitTheaterMode = {},
                    chatContent = { Text("Mock Chat Pane") },
                    radarContent = { Text("Mock Radar Pane") },
                    inventoryContent = { Text("Mock Inventory Pane") },
                    phototoolsContent = { Text("Mock Phototools Pane") },
                )
            }
        }

        val trackpad = composeRule.onNodeWithTag("world_touch_cockpit_trackpad_surface")
        val distanceBeforePan = cameraRig.distance
        val _ = trackpad.performTouchInput {
            // Initial separation = 100px (centroidSize = 50px).
            down(pointerId = 0, position = Offset(centerX - 50f, centerY))
            down(pointerId = 1, position = Offset(centerX + 50f, centerY))
            advanceEventTime(16L)
            // Pan by (+16, +12) px while introducing ~2% spread jitter (separation 100 -> 102px).
            updatePointerTo(pointerId = 0, position = Offset(centerX - 35f, centerY + 12f))
            updatePointerTo(pointerId = 1, position = Offset(centerX + 67f, centerY + 12f))
            move()
            advanceEventTime(16L)
            // Continue panning by (+14, +10) px with ~3% opposite spread jitter (separation 102 -> 99px).
            updatePointerTo(pointerId = 0, position = Offset(centerX - 19.5f, centerY + 22f))
            updatePointerTo(pointerId = 1, position = Offset(centerX + 79.5f, centerY + 22f))
            move()
            advanceEventTime(16L)
            up(pointerId = 0)
            up(pointerId = 1)
        }
        composeRule.waitForIdle()
        assertEquals("Two-finger pan with 1-3% spread jitter must enter FREE_PAN", CameraMode.FREE_PAN, cameraRig.mode)
        assertEquals("Two-finger pan with 1-3% spread jitter must not zoom", distanceBeforePan, cameraRig.distance, 0.0001f)
    }

    @Test
    fun `CameraTrackpadPane applies per-gesture mouselook exit hysteresis and keeps pan disabled`() {
        val cameraRig = CameraRig().apply {
            selectMode(CameraMode.MOUSELOOK)
            distance = CameraRig.MIN_DISTANCE
        }
        val presentationState = ExternalPresentationState(
            theaterModeEnabled = true,
            activeDisplayId = 3,
            activeDisplayName = "AR Glasses",
            externalSurfaceReady = true,
        )

        composeRule.setContent {
            MaterialTheme {
                WorldTouchCockpit(
                    presentationState = presentationState,
                    cameraRig = cameraRig,
                    bodyYawRadiansProvider = { 0f },
                    onToggleShowWornHuds = {},
                    onExitTheaterMode = {},
                    chatContent = { Text("Mock Chat Pane") },
                    radarContent = { Text("Mock Radar Pane") },
                    inventoryContent = { Text("Mock Inventory Pane") },
                    phototoolsContent = { Text("Mock Phototools Pane") },
                )
            }
        }

        val trackpad = composeRule.onNodeWithTag("world_touch_cockpit_trackpad_surface")

        // Repeated sub-threshold pinch-out gestures across separate touches must not leak accumulator state.
        // Each gesture crosses the 6px centroid-size pinch deadzone (70 -> 63px, zoom = 0.9f)
        // producing ~0.133m (< 0.2m threshold), so repeating 3 times must stay in MOUSELOOK.
        repeat(3) {
            val _ = trackpad.performTouchInput {
                down(pointerId = 0, position = Offset(centerX - 70f, centerY))
                down(pointerId = 1, position = Offset(centerX + 70f, centerY))
                advanceEventTime(16L)
                updatePointerTo(pointerId = 0, position = Offset(centerX - 63f, centerY))
                updatePointerTo(pointerId = 1, position = Offset(centerX + 63f, centerY))
                move()
                advanceEventTime(16L)
                up(pointerId = 0)
                up(pointerId = 1)
            }
            composeRule.waitForIdle()
            assertEquals(
                "Sub-threshold mouselook pinch #$it must stay in MOUSELOOK",
                CameraMode.MOUSELOOK,
                cameraRig.mode,
            )
        }

        // An intentional single-gesture pinch-out (> 0.2m) exits MOUSELOOK to ORBIT,
        // and subsequent two-finger drag in the same gesture must not enter FREE_PAN.
        val _ = trackpad.performTouchInput {
            down(pointerId = 0, position = Offset(centerX - 70f, centerY))
            down(pointerId = 1, position = Offset(centerX + 70f, centerY))
            advanceEventTime(16L)
            // Separation 140 -> 100px (zoom = 0.714f -> deltaMeters = 0.48m > 0.2m).
            updatePointerTo(pointerId = 0, position = Offset(centerX - 50f, centerY))
            updatePointerTo(pointerId = 1, position = Offset(centerX + 50f, centerY))
            move()
            advanceEventTime(16L)
            // Drag both fingers in parallel by (+30, +20) px in the same gesture.
            updatePointerTo(pointerId = 0, position = Offset(centerX - 20f, centerY + 20f))
            updatePointerTo(pointerId = 1, position = Offset(centerX + 80f, centerY + 20f))
            move()
            advanceEventTime(16L)
            up(pointerId = 0)
            up(pointerId = 1)
        }
        composeRule.waitForIdle()
        assertEquals(
            "Intentional single-gesture pinch-out must exit MOUSELOOK to ORBIT without entering FREE_PAN",
            CameraMode.ORBIT,
            cameraRig.mode,
        )
    }

    @Test
    fun `WorldTouchCockpit gates HUD toggle borders under frosted glass while preserving touch targets and states`() {
        assertFalse(shouldDrawHudIconButtonExplicitBorder(SurfaceTreatment.FROSTED, glassEnabled = true))
        assertTrue(shouldDrawHudIconButtonExplicitBorder(SurfaceTreatment.FROSTED, glassEnabled = false))
        assertTrue(shouldDrawHudIconButtonExplicitBorder(SurfaceTreatment.GLOSS, glassEnabled = true))
        assertTrue(shouldDrawHudIconButtonExplicitBorder(SurfaceTreatment.BEVEL, glassEnabled = true))
        assertTrue(shouldDrawHudIconButtonExplicitBorder(SurfaceTreatment.AQUA_PORCELAIN, glassEnabled = true))
        assertTrue(shouldDrawHudIconButtonExplicitBorder(SurfaceTreatment.STANDARD, glassEnabled = true))

        val cameraRig = CameraRig()
        val presentationState = ExternalPresentationState(
            availableDisplays = listOf(
                ExternalPresentationDisplay(
                    displayId = 7,
                    name = "AR Glasses",
                    widthPx = 1920,
                    heightPx = 1080,
                    refreshRateHz = 60f,
                ),
            ),
            theaterModeEnabled = true,
            activeDisplayId = 7,
            activeDisplayName = "AR Glasses",
            activeDisplayWidthPx = 1920,
            activeDisplayHeightPx = 1080,
            externalSurfaceReady = true,
        )
        var activePack by mutableStateOf(LayoutPacks.LIQUID_GLASS)
        var glassEnabled by mutableStateOf(true)
        var driveState by mutableStateOf(
            TouchCockpitDriveState(
                isConnected = true,
                inputEnabled = true,
                movementControlStyle = MovementControlStyle.DPAD,
                joystickHorizontalMode = JoystickHorizontalMode.TURN,
                alwaysRun = false,
                rlvaCanAlwaysRun = true,
            ),
        )
        var styleToggles = 0
        var horizontalToggles = 0
        var runToggles = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
            ) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    WorldTouchCockpit(
                        presentationState = presentationState,
                        cameraRig = cameraRig,
                        bodyYawRadiansProvider = { 0f },
                        onToggleShowWornHuds = {},
                        onExitTheaterMode = {},
                        chatContent = { Text("Mock Chat Pane") },
                        radarContent = { Text("Mock Radar Pane") },
                        inventoryContent = { Text("Mock Inventory Pane") },
                        phototoolsContent = { Text("Mock Phototools Pane") },
                        driveState = driveState,
                        driveCallbacks = TouchCockpitDriveCallbacks(
                            onToggleMovementStyle = {
                                styleToggles++
                                val nextStyle = if (driveState.movementControlStyle == MovementControlStyle.JOYSTICK) {
                                    MovementControlStyle.DPAD
                                } else {
                                    MovementControlStyle.JOYSTICK
                                }
                                driveState = driveState.copy(movementControlStyle = nextStyle)
                            },
                            onToggleHorizontalMode = {
                                horizontalToggles++
                                val nextMode = if (driveState.joystickHorizontalMode == JoystickHorizontalMode.TURN) {
                                    JoystickHorizontalMode.STRAFE
                                } else {
                                    JoystickHorizontalMode.TURN
                                }
                                driveState = driveState.copy(joystickHorizontalMode = nextMode)
                            },
                            onToggleAlwaysRun = {
                                runToggles++
                                driveState = driveState.copy(alwaysRun = !driveState.alwaysRun)
                            },
                        ),
                    )
                }
            }
        }

        val toggleTags = listOf(
            "world_touch_cockpit_movement_style_toggle",
            "world_touch_cockpit_horizontal_mode_toggle",
            "world_touch_cockpit_always_run_toggle",
        )
        val configurations = listOf(
            LayoutPacks.LIQUID_GLASS to true,
            LayoutPacks.LIQUID_GLASS to false,
            LayoutPacks.FRUTIGER_AERO to true,
            LayoutPacks.WIN95 to true,
            LayoutPacks.M3_EXPRESSIVE to true,
        )
        configurations.forEachIndexed { index, (pack, glass) ->
            composeRule.runOnUiThread {
                activePack = pack
                glassEnabled = glass
                driveState = driveState.copy(
                    camMode = CameraMode.ORBIT,
                    rlvaCanAlwaysRun = true,
                )
            }
            composeRule.waitForIdle()
            for (tag in toggleTags) {
                val _ = composeRule.onNodeWithTag(tag)
                    .assertIsDisplayed()
                    .assertIsEnabled()
                    .assertWidthIsAtLeast(48.dp)
                    .assertHeightIsAtLeast(48.dp)
                    .performClick()
            }
            composeRule.waitForIdle()
            val expected = index + 1
            assertEquals("styleToggles mismatch for ${pack.key} glass=$glass", expected, styleToggles)
            assertEquals("horizontalToggles mismatch for ${pack.key} glass=$glass", expected, horizontalToggles)
            assertEquals("runToggles mismatch for ${pack.key} glass=$glass", expected, runToggles)
        }

        // Disabled states under frosted glass remain non-interactive and preserve tags.
        composeRule.runOnUiThread {
            activePack = LayoutPacks.LIQUID_GLASS
            glassEnabled = true
            driveState = driveState.copy(
                camMode = CameraMode.MOUSELOOK,
                rlvaCanAlwaysRun = false,
            )
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_horizontal_mode_toggle").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_always_run_toggle").assertIsNotEnabled()
    }

    @Test
    fun `WorldTouchCockpit mirrors drive pad right of trackpad under ThumbstickPlacement RIGHT without losing trackpad state`() {
        val cameraRig = CameraRig()
        val presentationState = ExternalPresentationState(
            availableDisplays = listOf(
                ExternalPresentationDisplay(
                    displayId = 9,
                    name = "AR Glasses",
                    widthPx = 1920,
                    heightPx = 1080,
                    refreshRateHz = 60f,
                ),
            ),
            theaterModeEnabled = true,
            activeDisplayId = 9,
            activeDisplayName = "AR Glasses",
            activeDisplayWidthPx = 1920,
            activeDisplayHeightPx = 1080,
            externalSurfaceReady = true,
        )
        var driveState by mutableStateOf(
            TouchCockpitDriveState(
                isConnected = true,
                inputEnabled = true,
                thumbstickPlacement = ThumbstickPlacement.LEFT,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldTouchCockpit(
                    presentationState = presentationState,
                    cameraRig = cameraRig,
                    bodyYawRadiansProvider = { 0f },
                    onToggleShowWornHuds = {},
                    onExitTheaterMode = {},
                    chatContent = { Text("Mock Chat Pane") },
                    radarContent = { Text("Mock Radar Pane") },
                    inventoryContent = { Text("Mock Inventory Pane") },
                    phototoolsContent = { Text("Mock Phototools Pane") },
                    driveState = driveState,
                )
            }
        }
        composeRule.waitForIdle()

        val leftDriveBounds = composeRule.onNodeWithTag("world_touch_cockpit_drive_deck")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val leftTrackpadBounds = composeRule.onNodeWithTag("world_touch_cockpit_trackpad_surface")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected drive pad (${leftDriveBounds.right}) to be left of trackpad (${leftTrackpadBounds.left}) under ThumbstickPlacement.LEFT",
            leftDriveBounds.right <= leftTrackpadBounds.left,
        )

        composeRule.runOnUiThread {
            driveState = driveState.copy(thumbstickPlacement = ThumbstickPlacement.RIGHT)
        }
        composeRule.waitForIdle()

        val rightDriveBounds = composeRule.onNodeWithTag("world_touch_cockpit_drive_deck")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val rightTrackpadBounds = composeRule.onNodeWithTag("world_touch_cockpit_trackpad_surface")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected drive pad (${rightDriveBounds.left}) to be right of trackpad (${rightTrackpadBounds.right}) under ThumbstickPlacement.RIGHT",
            rightDriveBounds.left >= rightTrackpadBounds.right,
        )

        val yawBeforeDrag = cameraRig.yaw
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_trackpad_surface").performTouchInput {
            swipe(
                start = center,
                end = Offset(centerX + 80f, centerY),
                durationMillis = 120L,
            )
        }
        composeRule.waitForIdle()
        assertNotEquals(
            "Camera trackpad must stay interactive after mirroring thumbstickPlacement to RIGHT",
            yawBeforeDrag,
            cameraRig.yaw,
        )
    }

    @Test
    fun `WorldTouchCockpit disables seated stand button when driveState inputEnabled is false`() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val cameraRig = CameraRig()
        val presentationState = ExternalPresentationState(
            availableDisplays = listOf(
                ExternalPresentationDisplay(
                    displayId = 10,
                    name = "AR Glasses",
                    widthPx = 1920,
                    heightPx = 1080,
                    refreshRateHz = 60f,
                ),
            ),
            theaterModeEnabled = true,
            activeDisplayId = 10,
            activeDisplayName = "AR Glasses",
            activeDisplayWidthPx = 1920,
            activeDisplayHeightPx = 1080,
            externalSurfaceReady = true,
        )
        var driveState by mutableStateOf(
            TouchCockpitDriveState(
                isConnected = true,
                isSeated = true,
                rlvaCanUnsit = true,
                inputEnabled = true,
            ),
        )
        var standUpClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldTouchCockpit(
                    presentationState = presentationState,
                    cameraRig = cameraRig,
                    bodyYawRadiansProvider = { 0f },
                    onToggleShowWornHuds = {},
                    onExitTheaterMode = {},
                    chatContent = { Text("Mock Chat Pane") },
                    radarContent = { Text("Mock Radar Pane") },
                    inventoryContent = { Text("Mock Inventory Pane") },
                    phototoolsContent = { Text("Mock Phototools Pane") },
                    driveState = driveState,
                    driveCallbacks = TouchCockpitDriveCallbacks(
                        onStandUp = { standUpClicks++ },
                    ),
                )
            }
        }
        composeRule.waitForIdle()

        val standNode = composeRule.onNodeWithTag("world_touch_cockpit_stand_button")
        val _ = standNode.assertIsDisplayed().assertIsEnabled().performClick()
        composeRule.waitForIdle()
        assertEquals(1, standUpClicks)
        assertNull(standNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription))

        composeRule.runOnUiThread {
            driveState = driveState.copy(inputEnabled = false)
        }
        composeRule.waitForIdle()
        val _ = standNode.assertIsDisplayed().assertIsNotEnabled()
        assertNull(standNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription))

        composeRule.runOnUiThread {
            driveState = driveState.copy(inputEnabled = true, rlvaCanUnsit = false)
        }
        composeRule.waitForIdle()
        val _ = standNode.assertIsDisplayed().assertIsNotEnabled()
        assertEquals(
            app.getString(FeatureWorldToolsR.string.world_rlva_locked_state),
            standNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )
    }

    @Test
    fun `WorldTouchCockpit Terminal toggles use look controlBorder and High Contrast 2dp width`() {
        val cameraRig = CameraRig()
        val presentationState = ExternalPresentationState(
            availableDisplays = listOf(
                ExternalPresentationDisplay(
                    displayId = 11,
                    name = "AR Glasses",
                    widthPx = 1920,
                    heightPx = 1080,
                    refreshRateHz = 60f,
                ),
            ),
            theaterModeEnabled = true,
            activeDisplayId = 11,
            activeDisplayName = "AR Glasses",
            activeDisplayWidthPx = 1920,
            activeDisplayHeightPx = 1080,
            externalSurfaceReady = true,
        )
        var highContrast by mutableStateOf(false)
        var driveState by mutableStateOf(
            TouchCockpitDriveState(
                isConnected = true,
                isSeated = false,
                alwaysRun = false,
                rlvaCanAlwaysRun = true,
                inputEnabled = true,
                joystickHorizontalMode = JoystickHorizontalMode.TURN,
            ),
        )
        var observedLook: ResolvedLook? = null
        var observedColorScheme: androidx.compose.material3.ColorScheme? = null
        var observedDisabledBorderColor: androidx.compose.ui.graphics.Color? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.TERMINAL,
                highContrastOverride = highContrast,
            ) {
                val look = LocalLinkpointLook.current
                val cs = MaterialTheme.colorScheme
                observedLook = look
                observedColorScheme = cs
                observedDisabledBorderColor = cs.themedBorderTint(look.controlBorder, alpha = 0.5f)
                WorldTouchCockpit(
                    presentationState = presentationState,
                    cameraRig = cameraRig,
                    bodyYawRadiansProvider = { 0f },
                    onToggleShowWornHuds = {},
                    onExitTheaterMode = {},
                    chatContent = { Text("Mock Chat Pane") },
                    radarContent = { Text("Mock Radar Pane") },
                    inventoryContent = { Text("Mock Inventory Pane") },
                    phototoolsContent = { Text("Mock Phototools Pane") },
                    driveState = driveState,
                )
            }
        }
        composeRule.waitForIdle()

        val stdLook = requireNotNull(observedLook)
        val stdDisabledTint = requireNotNull(observedDisabledBorderColor)
        val stdDividerStyle = resolveThemedDividerStyle(look = stdLook, highContrast = false)
        assertEquals(stdLook.headerDividerColor, stdDividerStyle.color)

        val moveStyleBorder = composeRule.onNodeWithTag("world_touch_cockpit_movement_style_toggle")
            .fetchSemanticsNode()
            .observedBorders()
            .single()
        assertEquals(stdLook.controlBorder, moveStyleBorder.color)
        assertEquals(stdLook.controlBorderWidth, moveStyleBorder.width)
        assertEquals(stdLook.buttonShape, moveStyleBorder.shape)

        val horizInactiveBorder = composeRule.onNodeWithTag("world_touch_cockpit_horizontal_mode_toggle")
            .fetchSemanticsNode()
            .observedBorders()
            .single()
        assertEquals(stdLook.controlBorder, horizInactiveBorder.color)
        assertEquals(stdLook.controlBorderWidth, horizInactiveBorder.width)

        val runInactiveBorder = composeRule.onNodeWithTag("world_touch_cockpit_always_run_toggle")
            .fetchSemanticsNode()
            .observedBorders()
            .single()
        assertEquals(stdLook.controlBorder, runInactiveBorder.color)
        assertEquals(stdLook.controlBorderWidth, runInactiveBorder.width)

        // High Contrast raises border width to 2.dp and preserves look.controlBorder; active strafe/run preserve cs.primary.
        composeRule.runOnUiThread {
            highContrast = true
            driveState = driveState.copy(
                joystickHorizontalMode = JoystickHorizontalMode.STRAFE,
                alwaysRun = true,
            )
        }
        composeRule.waitForIdle()

        val hcLook = requireNotNull(observedLook)
        val hcScheme = requireNotNull(observedColorScheme)
        assertEquals(2.dp, hcLook.controlBorderWidth)

        val hcMoveStyleBorder = composeRule.onNodeWithTag("world_touch_cockpit_movement_style_toggle")
            .fetchSemanticsNode()
            .observedBorders()
            .single()
        assertEquals(hcLook.controlBorder, hcMoveStyleBorder.color)
        assertEquals(2.dp, hcMoveStyleBorder.width)

        val hcHorizActiveBorder = composeRule.onNodeWithTag("world_touch_cockpit_horizontal_mode_toggle")
            .fetchSemanticsNode()
            .observedBorders()
            .single()
        assertEquals(hcLook.resolveInteractiveBorderColor(hcScheme.primary), hcHorizActiveBorder.color)
        assertEquals(2.dp, hcHorizActiveBorder.width)

        val hcRunActiveBorder = composeRule.onNodeWithTag("world_touch_cockpit_always_run_toggle")
            .fetchSemanticsNode()
            .observedBorders()
            .single()
        assertEquals(hcLook.resolveInteractiveBorderColor(hcScheme.primary), hcRunActiveBorder.color)
        assertEquals(2.dp, hcRunActiveBorder.width)

        // Disabled Always Run keeps dimmed controlBorder tint with enforceContrast = false.
        composeRule.runOnUiThread {
            highContrast = false
            driveState = driveState.copy(alwaysRun = false, rlvaCanAlwaysRun = false)
        }
        composeRule.waitForIdle()
        val disabledRunBorder = composeRule.onNodeWithTag("world_touch_cockpit_always_run_toggle")
            .assertIsNotEnabled()
            .fetchSemanticsNode()
            .observedBorders()
            .single()
        assertEquals(stdDisabledTint, disabledRunBorder.color)
    }

    @Test
    @org.robolectric.annotation.Config(qualifiers = "w640dp-h360dp-land")
    fun `WorldTouchCockpit preserves at least 140dp trackpad and drive pad height at 640x360dp with seated and mouselook banners`() {
        val rig = CameraRig()
        var standClicks = 0
        var mouselookToggles = 0
        val driveState = TouchCockpitDriveState(
            isConnected = true,
            isSeated = true,
            camMode = CameraMode.MOUSELOOK,
            inputEnabled = true,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                WorldTouchCockpit(
                    presentationState = ExternalPresentationState(
                        availableDisplays = listOf(
                            ExternalPresentationDisplay(
                                displayId = 2,
                                name = "USB-C Display",
                                widthPx = 1920,
                                heightPx = 1080,
                                refreshRateHz = 60f,
                            ),
                        ),
                        theaterModeEnabled = true,
                        showWornHudsOnExternalDisplay = false,
                    ),
                    cameraRig = rig,
                    bodyYawRadiansProvider = { 0f },
                    onToggleShowWornHuds = {},
                    onExitTheaterMode = {},
                    chatContent = { Text("Chat") },
                    radarContent = { Text("Radar") },
                    inventoryContent = { Text("Inventory") },
                    phototoolsContent = { Text("Phototools") },
                    driveState = driveState,
                    driveCallbacks = TouchCockpitDriveCallbacks(
                        onStandUp = { standClicks++ },
                        onToggleMouselook = { mouselookToggles++ },
                    ),
                )
            }
        }
        composeRule.waitForIdle()

        val standButton = composeRule.onNodeWithTag("world_touch_cockpit_stand_button")
        standButton.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val exitMouselook = composeRule.onNodeWithTag("world_touch_cockpit_exit_mouselook_button")
        exitMouselook.assertIsDisplayed().assertHeightIsAtLeast(48.dp)

        val trackpadBounds = composeRule.onNodeWithTag("world_touch_cockpit_trackpad_surface")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val trackpadHeight = trackpadBounds.bottom - trackpadBounds.top
        assertTrue(
            "Expected CameraTrackpadPane trackpad height ($trackpadHeight) >= 140.dp at 640x360dp",
            trackpadHeight >= 140.dp,
        )

        val driveDeckBounds = composeRule.onNodeWithTag("world_touch_cockpit_drive_deck")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val driveDeckHeight = driveDeckBounds.bottom - driveDeckBounds.top
        assertTrue(
            "Expected CameraTrackpadPane drive deck height ($driveDeckHeight) >= 140.dp at 640x360dp",
            driveDeckHeight >= 140.dp,
        )

        standButton.performClick()
        exitMouselook.performClick()
        composeRule.waitForIdle()
        assertEquals(1, standClicks)
        assertEquals(1, mouselookToggles)
    }
}

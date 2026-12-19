package app.linkpoint.viewer.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.CameraLookPreferences
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.viewer.TestLinkpointApp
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
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp", application = TestLinkpointApp::class)
class WorldPresentationAndCockpitTest {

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
                    bodyYawRadians = 0f,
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
                    bodyYawRadians = 0f,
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
                    bodyYawRadians = 0f,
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
}

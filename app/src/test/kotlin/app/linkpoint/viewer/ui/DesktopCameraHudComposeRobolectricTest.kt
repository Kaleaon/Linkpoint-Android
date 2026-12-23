package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
class DesktopCameraHudComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    @Config(qualifiers = "w1024dp-h768dp")
    fun desktopCameraHudControlsUpdateCameraRigAndToggleViaTaskbar() {
        val rig = CameraRig()
        rig.resetToDefault(0f)
        val initialYaw = rig.yaw
        val initialPitch = rig.pitch
        var camMode by mutableStateOf(rig.mode)
        var hudVisible by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.POLISHED) {
                Box(Modifier.fillMaxSize()) {
                    if (hudVisible) {
                        DesktopCameraHud(
                            camMode = camMode,
                            onAction = { action ->
                                applyDesktopCameraHudAction(rig, action, avatarYawRadians = 0f)
                                camMode = rig.mode
                            },
                            onClose = { hudVisible = false },
                            modifier = Modifier.align(Alignment.BottomEnd),
                        )
                    }
                    DesktopCameraHudTaskbarToggle(
                        visible = hudVisible,
                        onToggle = { hudVisible = !hudVisible },
                        modifier = Modifier.align(Alignment.BottomStart),
                    )
                }
            }
        }

        val controlTags = listOf(
            "desktop_camera_hud_close",
            "desktop_camera_hud_orbit_up",
            "desktop_camera_hud_mode_toggle",
            "desktop_camera_hud_orbit_down",
            "desktop_camera_hud_orbit_left",
            "desktop_camera_hud_reset",
            "desktop_camera_hud_orbit_right",
            "desktop_taskbar_cam_hud_toggle",
        )
        for (tag in controlTags) {
            composeRule.onNodeWithTag(tag)
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
        }

        composeRule.onNodeWithTag("desktop_camera_hud_mode_toggle").assertTextEquals("ORB")
        composeRule.onNodeWithTag("desktop_camera_hud_orbit_up").performClick()
        assertTrue(abs(rig.pitch - initialPitch) > 0.01f)

        composeRule.onNodeWithTag("desktop_camera_hud_orbit_left").performClick()
        assertTrue(abs(rig.yaw - initialYaw) > 0.01f)

        composeRule.onNodeWithTag("desktop_camera_hud_mode_toggle").performClick()
        composeRule.waitForIdle()
        assertEquals(CameraMode.MOUSELOOK, rig.mode)
        composeRule.onNodeWithTag("desktop_camera_hud_mode_toggle").assertTextEquals("LOOK")

        composeRule.onNodeWithTag("desktop_camera_hud_reset").performClick()
        composeRule.waitForIdle()
        assertEquals(CameraMode.ORBIT, rig.mode)
        assertEquals(initialYaw, rig.yaw, 0.001f)
        assertEquals(initialPitch, rig.pitch, 0.001f)

        // Close via HUD close button, reopen via taskbar CAM HUD toggle
        composeRule.onNodeWithTag("desktop_camera_hud_close").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("desktop_camera_hud").assertDoesNotExist()

        composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("desktop_camera_hud").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp")
    fun desktopCameraHudRendersAcrossShadowPoliciesAndLayoutPacks() {
        val packs = listOf(
            LayoutPacks.WIN95,
            LayoutPacks.SWISS,
            LayoutPacks.CYBERPUNK,
            LayoutPacks.POLISHED,
        )
        var currentPack by mutableStateOf(packs.first())

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = currentPack) {
                DesktopCameraHud(
                    camMode = CameraMode.ORBIT,
                    onAction = {},
                    onClose = {},
                )
            }
        }

        for (pack in packs) {
            composeRule.runOnIdle { currentPack = pack }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("desktop_camera_hud").assertIsDisplayed()
            composeRule.onNodeWithTag("desktop_camera_hud_mode_toggle").assertIsDisplayed()
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    @Config(qualifiers = "w1024dp-h768dp")
    fun desktopFloaterFrameRaisesZOrderRestoresFocusAndHandlesKeyboardMoveAndResize() {
        val controller = FloaterKeyboardController(
            DesktopWorkspaceBounds(widthDp = 1024f, heightDp = 768f, taskbarHeightDp = 48f),
        )
        var isPreview by mutableStateOf(true)
        var textFocused by mutableStateOf(false)
        var modalOpen by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.POLISHED) {
                Box(Modifier.fillMaxSize()) {
                    DesktopFloaterFrame(
                        id = "first",
                        title = "Inventory",
                        controller = controller,
                        initialXDp = 40f,
                        initialYDp = 40f,
                        initialWidthDp = 240f,
                        initialHeightDp = 120f,
                        isPreviewBody = isPreview,
                        textInputFocused = textFocused,
                        hasOpenModal = modalOpen,
                    ) {
                        Text(if (isPreview) "Preview List" else "Active Body")
                    }
                    DesktopFloaterFrame(
                        id = "second",
                        title = "Chat",
                        controller = controller,
                        initialXDp = 120f,
                        initialYDp = 80f,
                        initialWidthDp = 240f,
                        initialHeightDp = 120f,
                    ) {
                        Text("Chat Body")
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val secondZBefore = controller.frameFor("second")!!.zIndex

        // Focus background floater -> raises z-order
        composeRule.onNodeWithTag("desktop_floater_frame_first").requestFocus()
        composeRule.waitForIdle()
        assertTrue(controller.frameFor("first")!!.zIndex > secondZBefore)

        // ArrowRight moves by 10dp; Shift+ArrowDown moves by 1dp
        composeRule.onNodeWithTag("desktop_floater_frame_first").performKeyInput {
            pressKey(Key.DirectionRight)
            withKeyDown(Key.ShiftLeft) {
                pressKey(Key.DirectionDown)
            }
        }
        composeRule.waitForIdle()
        assertEquals(50f, controller.frameFor("first")!!.xDp, 0.001f)
        assertEquals(41f, controller.frameFor("first")!!.yDp, 0.001f)

        // Swapping preview body -> active body keeps focus on frame
        composeRule.runOnIdle { isPreview = false }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("desktop_floater_frame_first").assertIsFocused()

        // Focus resize handle -> ArrowRight grows width by 10dp, Shift+ArrowDown grows height by 1dp
        composeRule.onNodeWithTag("desktop_floater_resize_handle_first").requestFocus()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("desktop_floater_resize_handle_first").performKeyInput {
            pressKey(Key.DirectionRight)
            withKeyDown(Key.ShiftLeft) {
                pressKey(Key.DirectionDown)
            }
        }
        composeRule.waitForIdle()
        assertEquals(250f, controller.frameFor("first")!!.widthDp, 0.001f)
        assertEquals(121f, controller.frameFor("first")!!.heightDp, 0.001f)

        // Guard: text input focused or modal open ignores Arrow keys
        composeRule.runOnIdle { textFocused = true }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("desktop_floater_resize_handle_first").performKeyInput {
            pressKey(Key.DirectionRight)
        }
        composeRule.waitForIdle()
        assertEquals(250f, controller.frameFor("first")!!.widthDp, 0.001f)

        composeRule.runOnIdle {
            textFocused = false
            modalOpen = true
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("desktop_floater_resize_handle_first").performKeyInput {
            pressKey(Key.DirectionRight)
        }
        composeRule.waitForIdle()
        assertEquals(250f, controller.frameFor("first")!!.widthDp, 0.001f)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun desktopCameraHudPlacementHasZeroOverlapWithBottomClusterAndChatBarOn840And940Widths() {
        var viewportWidth by mutableStateOf(840.dp)
        var viewportHeight by mutableStateOf(480.dp)
        var imeVisible by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.POLISHED) {
                val hudTopClearance = computeHudTopClearance(0.dp)
                val hudBottomClearance = computeHudBottomClearance(0.dp, bottomColumnVisible = true)
                val chatBarMaxWidth = computeChatBarMaxWidthDp(
                    viewportWidthDp = viewportWidth,
                    viewportHeightDp = viewportHeight,
                )
                val placement = computeDesktopCameraHudPlacement(
                    viewportWidthDp = viewportWidth,
                    viewportHeightDp = viewportHeight,
                    hudTopClearance = hudTopClearance,
                    hudBottomClearance = hudBottomClearance,
                    measuredBottomEndClusterHeight = 48.dp,
                    fallbackBottomEndClusterHeight = 48.dp,
                    measuredBottomEndClusterWidth = 174.dp,
                    fallbackBottomEndClusterWidth = 174.dp,
                )
                Box(Modifier.size(viewportWidth, viewportHeight)) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 6.dp)
                            .width(chatBarMaxWidth)
                            .height(48.dp)
                            .testTag("test_world_chat_bar"),
                    )
                    if (!imeVisible) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(end = 12.dp, bottom = hudBottomClearance)
                                .size(174.dp, 48.dp)
                                .testTag("test_bottom_end_cluster"),
                        )
                        DesktopCameraHud(
                            camMode = CameraMode.ORBIT,
                            onAction = {},
                            onClose = {},
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(
                                    end = placement.panelEndPaddingDp,
                                    bottom = placement.panelBottomPaddingDp,
                                ),
                        )
                        DesktopCameraHudTaskbarToggle(
                            visible = true,
                            onToggle = {},
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(
                                    end = placement.taskbarEndPaddingDp,
                                    bottom = placement.taskbarBottomPaddingDp,
                                ),
                        )
                    }
                }
            }
        }

        for ((w, h) in listOf(840.dp to 480.dp, 940.dp to 600.dp)) {
            composeRule.runOnIdle {
                viewportWidth = w
                viewportHeight = h
            }
            composeRule.waitForIdle()

            val panelBounds = composeRule.onNodeWithTag("desktop_camera_hud").getUnclippedBoundsInRoot()
            val toggleBounds = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").getUnclippedBoundsInRoot()
            val clusterBounds = composeRule.onNodeWithTag("test_bottom_end_cluster").getUnclippedBoundsInRoot()
            val chatBounds = composeRule.onNodeWithTag("test_world_chat_bar").getUnclippedBoundsInRoot()

            assertTrue(
                "DesktopCameraHud must sit above bottom-end cluster with >= 8dp gutter on ${w}x$h",
                clusterBounds.top - panelBounds.bottom >= 7.5.dp,
            )
            assertTrue(
                "Taskbar toggle must fit within reserved width on ${w}x$h (was ${toggleBounds.width})",
                toggleBounds.width <= DESKTOP_TASKBAR_TOGGLE_RESERVED_WIDTH,
            )
            assertTrue(
                "WorldChatBar and taskbar toggle must keep >= 8dp horizontal separation on ${w}x$h " +
                    "(chatRight=${chatBounds.right}, toggleLeft=${toggleBounds.left})",
                toggleBounds.left - chatBounds.right >= 7.5.dp,
            )
            assertTrue(
                "DesktopCameraHud height should remain >= 172dp (was ${panelBounds.height})",
                panelBounds.height >= DESKTOP_CAMERA_HUD_DEFAULT_HEIGHT - 1.dp,
            )
        }

        // Opening IME removes both DesktopCameraHud and DesktopCameraHudTaskbarToggle from composition
        composeRule.runOnIdle { imeVisible = true }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("desktop_camera_hud").assertDoesNotExist()
        composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").assertDoesNotExist()
    }
}

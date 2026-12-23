package app.linkpoint.viewer.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.viewer.theme.CornerProfile
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.ShadowPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class DesktopCameraHudAndFloaterKeyboardTest {

    @Test
    fun desktopCameraHudTokensPopulatedForAllLayoutPacks() {
        assertEquals(21, LayoutPacks.ALL.size)
        for (pack in LayoutPacks.ALL) {
            val tokens = pack.cameraHud
            assertNotNull("cameraHud tokens must exist for ${pack.key}", tokens)
            assertEquals("cameraHud.shadow must match pack.shadowPolicy for ${pack.key}", pack.shadowPolicy, tokens.shadow)
            assertTrue("panelRadius must be >= 0dp for ${pack.key}", tokens.panelRadius >= 0.dp)
            assertTrue("buttonRadius must be >= 0dp for ${pack.key}", tokens.buttonRadius >= 0.dp)
            val collapsesToZero = pack.cornerProfile == CornerProfile.SHARP &&
                (pack.cornerSmall == 0.dp || pack.cornerMedium == 0.dp)
            if (collapsesToZero) {
                assertEquals("Zero-radius sharp pack ${pack.key} panelRadius must be 0dp", 0.dp, tokens.panelRadius)
                assertEquals("Zero-radius sharp pack ${pack.key} buttonRadius must be 0dp", 0.dp, tokens.buttonRadius)
            } else {
                assertTrue("Pack ${pack.key} with non-zero corners must have panelRadius > 0dp", tokens.panelRadius > 0.dp)
                assertTrue("Pack ${pack.key} with non-zero corners must have buttonRadius > 0dp", tokens.buttonRadius > 0.dp)
            }
        }
        assertEquals(3.dp, LayoutPacks.PRESS.cameraHud.panelRadius)
        assertEquals(2.dp, LayoutPacks.PRESS.cameraHud.buttonRadius)
        assertEquals(0.dp, LayoutPacks.METRO.cameraHud.panelRadius)
        assertEquals(0.dp, LayoutPacks.METRO.cameraHud.buttonRadius)
        assertEquals(0.dp, LayoutPacks.WIN95.cameraHud.panelRadius)
        assertEquals(0.dp, LayoutPacks.WIN95.cameraHud.buttonRadius)
        assertEquals(0.dp, LayoutPacks.WINAMP.cameraHud.panelRadius)
        assertEquals(0.dp, LayoutPacks.WINAMP.cameraHud.buttonRadius)
        assertEquals(ShadowPolicy.BEVEL, LayoutPacks.WIN95.cameraHud.shadow)
        assertEquals(ShadowPolicy.ELEVATED, LayoutPacks.POLISHED.cameraHud.shadow)
    }

    @Test
    fun allSixCameraHudActionsUpdateCameraRigState() {
        val rig = CameraRig()
        val avatarYaw = 0.5f
        rig.resetToDefault(avatarYaw)
        val defaultYaw = rig.yaw
        val defaultPitch = rig.pitch
        assertEquals(CameraMode.ORBIT, rig.mode)

        // Orbit up & down
        applyDesktopCameraHudAction(rig, DesktopCameraHudAction.ORBIT_UP, avatarYaw)
        val pitchAfterUp = rig.pitch
        assertTrue("Orbit up must change pitch", abs(pitchAfterUp - defaultPitch) > 0.01f)

        applyDesktopCameraHudAction(rig, DesktopCameraHudAction.ORBIT_DOWN, avatarYaw)
        assertEquals("Orbit down must reverse orbit up", defaultPitch, rig.pitch, 0.001f)

        // Orbit left & right
        applyDesktopCameraHudAction(rig, DesktopCameraHudAction.ORBIT_LEFT, avatarYaw)
        val yawAfterLeft = rig.yaw
        assertTrue("Orbit left must change yaw", abs(yawAfterLeft - defaultYaw) > 0.01f)

        applyDesktopCameraHudAction(rig, DesktopCameraHudAction.ORBIT_RIGHT, avatarYaw)
        assertEquals("Orbit right must reverse orbit left", defaultYaw, rig.yaw, 0.001f)

        // Mode toggle ORB -> LOOK -> ORB
        applyDesktopCameraHudAction(rig, DesktopCameraHudAction.TOGGLE_MODE, avatarYaw)
        assertEquals(CameraMode.MOUSELOOK, rig.mode)

        applyDesktopCameraHudAction(rig, DesktopCameraHudAction.TOGGLE_MODE, avatarYaw)
        assertEquals(CameraMode.ORBIT, rig.mode)

        // Mutate again then reset to default
        applyDesktopCameraHudAction(rig, DesktopCameraHudAction.ORBIT_LEFT, avatarYaw)
        applyDesktopCameraHudAction(rig, DesktopCameraHudAction.ORBIT_UP, avatarYaw)
        applyDesktopCameraHudAction(rig, DesktopCameraHudAction.TOGGLE_MODE, avatarYaw)
        assertEquals(CameraMode.MOUSELOOK, rig.mode)

        applyDesktopCameraHudAction(rig, DesktopCameraHudAction.RESET, avatarYaw)
        assertEquals(CameraMode.ORBIT, rig.mode)
        assertEquals(defaultYaw, rig.yaw, 0.001f)
        assertEquals(defaultPitch, rig.pitch, 0.001f)
    }

    @Test
    fun desktopViewportBreakpointAndOverlayStateDecoupling() {
        assertFalse(isDesktopHudViewport(viewportWidthDp = 411.dp, viewportHeightDp = 891.dp))
        assertFalse(isDesktopHudViewport(viewportWidthDp = 800.dp, viewportHeightDp = 600.dp))
        assertFalse(isDesktopHudViewport(viewportWidthDp = 1024.dp, viewportHeightDp = 400.dp))
        assertTrue(isDesktopHudViewport(viewportWidthDp = 840.dp, viewportHeightDp = 480.dp))
        assertTrue(isDesktopHudViewport(viewportWidthDp = 1280.dp, viewportHeightDp = 800.dp))

        // Desktop camera HUD state lives outside WorldHudOverlayState so opening a tool does not
        // interfere with desktopCameraHudVisible, and camControlsExpanded stays false.
        val withTool = WorldHudOverlayState().openTool(ActiveWorldTool.QUICK_PREFS)
        assertEquals(ActiveWorldTool.QUICK_PREFS, withTool.activeTool)
        assertFalse(withTool.camControlsExpanded)
    }

    @Test
    fun floaterKeyboardFocusRaisesZOrderAndRestoresFocusAfterBodySwap() {
        val controller = FloaterKeyboardController(
            DesktopWorkspaceBounds(widthDp = 1280f, heightDp = 800f, taskbarHeightDp = 48f),
        )
        controller.registerFloater(id = "inv", initialXDp = 40f, initialYDp = 40f, isPreviewBody = true)
        controller.registerFloater(id = "chat", initialXDp = 100f, initialYDp = 100f, isPreviewBody = false)

        val invInitialZ = controller.frameFor("inv")!!.zIndex
        val chatInitialZ = controller.frameFor("chat")!!.zIndex
        assertTrue("Later registered floater starts on top", chatInitialZ > invInitialZ)

        // Focusing background floater raises its z-index strictly above foreground floater.
        controller.focusFloater("inv", FloaterKeyboardFocusTarget.FRAME)
        val invRaisedZ = controller.frameFor("inv")!!.zIndex
        assertTrue("Focused floater must rise to top z-index", invRaisedZ > chatInitialZ)
        assertEquals("inv", controller.focusedFloaterId)

        // Swapping preview list to active body schedules frame focus restoration once.
        controller.notifyBodySwapped("inv", isPreviewBody = false)
        assertEquals(FloaterKeyboardFocusTarget.FRAME, controller.focusTarget)
        assertTrue(controller.consumeFrameFocusRestore("inv"))
        assertFalse("Consume must clear pending focus restore", controller.consumeFrameFocusRestore("inv"))
    }

    @Test
    fun floaterKeyboardArrowAndShiftArrowMoveAndResizeWithinClampedBounds() {
        val controller = FloaterKeyboardController(
            DesktopWorkspaceBounds(widthDp = 800f, heightDp = 600f, taskbarHeightDp = 48f),
        )
        controller.registerFloater(
            id = "tools",
            initialXDp = 100f,
            initialYDp = 100f,
            initialWidthDp = 240f,
            initialHeightDp = 120f,
        )
        controller.focusFloater("tools", FloaterKeyboardFocusTarget.FRAME)

        // Without active capture, directional keys pass through for D-pad focus traversal.
        assertFalse(
            controller.handleKeyEvent(
                key = Key.DirectionRight,
                type = KeyEventType.KeyDown,
                isShiftPressed = false,
                textInputFocused = false,
                hasOpenModal = false,
            ),
        )
        assertEquals(100f, controller.frameFor("tools")!!.xDp, 0.001f)

        // Enter capture mode on frame: Arrow moves by 10dp
        controller.setCaptureActive("tools", FloaterKeyboardFocusTarget.FRAME, active = true)
        assertTrue(
            controller.handleKeyEvent(
                key = Key.DirectionRight,
                type = KeyEventType.KeyDown,
                isShiftPressed = false,
                textInputFocused = false,
                hasOpenModal = false,
            ),
        )
        assertEquals(110f, controller.frameFor("tools")!!.xDp, 0.001f)

        // Shift+Arrow moves by 1dp
        assertTrue(
            controller.handleKeyEvent(
                key = Key.DirectionDown,
                type = KeyEventType.KeyDown,
                isShiftPressed = true,
                textInputFocused = false,
                hasOpenModal = false,
            ),
        )
        assertEquals(101f, controller.frameFor("tools")!!.yDp, 0.001f)

        // Move clamping to workspace above taskbar (availableHeight = 600 - 48 = 552; maxY = 552 - 120 = 432)
        controller.moveFloater("tools", deltaXDp = 1000f, deltaYDp = 1000f)
        assertEquals(800f - 240f, controller.frameFor("tools")!!.xDp, 0.001f)
        assertEquals(552f - 120f, controller.frameFor("tools")!!.yDp, 0.001f)

        controller.moveFloater("tools", deltaXDp = -2000f, deltaYDp = -2000f)
        assertEquals(0f, controller.frameFor("tools")!!.xDp, 0.001f)
        assertEquals(0f, controller.frameFor("tools")!!.yDp, 0.001f)

        // Switch focus & capture to resize handle
        controller.setCaptureActive("tools", FloaterKeyboardFocusTarget.RESIZE_HANDLE, active = true)
        assertTrue(
            controller.handleKeyEvent(
                key = Key.DirectionRight,
                type = KeyEventType.KeyDown,
                isShiftPressed = false,
                textInputFocused = false,
                hasOpenModal = false,
            ),
        )
        assertEquals(250f, controller.frameFor("tools")!!.widthDp, 0.001f)

        assertTrue(
            controller.handleKeyEvent(
                key = Key.DirectionDown,
                type = KeyEventType.KeyDown,
                isShiftPressed = true,
                textInputFocused = false,
                hasOpenModal = false,
            ),
        )
        assertEquals(121f, controller.frameFor("tools")!!.heightDp, 0.001f)

        // Minimum size clamping: 216dp x 96dp
        controller.resizeFloater("tools", deltaWidthDp = -500f, deltaHeightDp = -500f)
        assertEquals(FLOATER_MIN_WIDTH_DP, controller.frameFor("tools")!!.widthDp, 0.001f)
        assertEquals(FLOATER_MIN_HEIGHT_DP, controller.frameFor("tools")!!.heightDp, 0.001f)

        // Maximum size clamping to workspace above taskbar
        controller.resizeFloater("tools", deltaWidthDp = 2000f, deltaHeightDp = 2000f)
        assertEquals(800f, controller.frameFor("tools")!!.widthDp, 0.001f)
        assertEquals(552f, controller.frameFor("tools")!!.heightDp, 0.001f)
    }

    @Test
    fun floaterKeyboardGuardsIgnoreKeysDuringTextInputOrModalAndPreserveCtrlK() {
        val controller = FloaterKeyboardController()
        controller.registerFloater(id = "notes", initialXDp = 50f, initialYDp = 50f)
        controller.setCaptureActive("notes", FloaterKeyboardFocusTarget.FRAME, active = true)

        // Ignored when text input is focused
        assertFalse(
            controller.handleKeyEvent(
                key = Key.DirectionRight,
                type = KeyEventType.KeyDown,
                isShiftPressed = false,
                textInputFocused = true,
                hasOpenModal = false,
            ),
        )
        assertEquals(50f, controller.frameFor("notes")!!.xDp, 0.001f)

        // Ignored when any modal dialog/sheet is open
        assertFalse(
            controller.handleKeyEvent(
                key = Key.DirectionRight,
                type = KeyEventType.KeyDown,
                isShiftPressed = false,
                textInputFocused = false,
                hasOpenModal = true,
            ),
        )
        assertEquals(50f, controller.frameFor("notes")!!.xDp, 0.001f)

        // Ignored on KeyUp
        assertFalse(
            controller.handleKeyEvent(
                key = Key.DirectionRight,
                type = KeyEventType.KeyUp,
                isShiftPressed = false,
                textInputFocused = false,
                hasOpenModal = false,
            ),
        )
        assertEquals(50f, controller.frameFor("notes")!!.xDp, 0.001f)

        // Ctrl+K non-world split cycling guard remains intact
        assertTrue(
            shouldCyclePersistentPaneOnKeyEvent(
                key = Key.K,
                type = KeyEventType.KeyDown,
                isCtrlPressed = true,
                textInputFocused = false,
                hasOpenModal = false,
                isPersistentRadarMapVisible = true,
            ),
        )
    }
}

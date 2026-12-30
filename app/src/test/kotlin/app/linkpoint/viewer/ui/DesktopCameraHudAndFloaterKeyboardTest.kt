package app.linkpoint.viewer.ui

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
    fun desktopCameraHudToggleIntoMouselookRequestsViewportFocusWhenActiveWithoutOverlays() {
        val rig = CameraRig()
        var viewportFocusRequests = 0

        // Non-toggle actions must preserve floater focus.
        for (action in listOf(
            DesktopCameraHudAction.ORBIT_UP,
            DesktopCameraHudAction.ORBIT_DOWN,
            DesktopCameraHudAction.ORBIT_LEFT,
            DesktopCameraHudAction.ORBIT_RIGHT,
            DesktopCameraHudAction.RESET,
        )) {
            handleDesktopCameraHudAction(
                cameraRig = rig,
                action = action,
                avatarYawRadians = 0.25f,
                isWorldActive = true,
                anyOverlayOpen = false,
                onRequestViewportFocus = { viewportFocusRequests++ },
            )
        }
        assertEquals(CameraMode.ORBIT, rig.mode)
        assertEquals("Non-Mouselook actions must not clear floater focus", 0, viewportFocusRequests)

        // Toggling ORBIT -> MOUSELOOK clears non-modal floater focus.
        handleDesktopCameraHudAction(
            cameraRig = rig,
            action = DesktopCameraHudAction.TOGGLE_MODE,
            avatarYawRadians = 0.25f,
            isWorldActive = true,
            anyOverlayOpen = false,
            onRequestViewportFocus = { viewportFocusRequests++ },
        )
        assertEquals(CameraMode.MOUSELOOK, rig.mode)
        assertEquals("Entering Mouselook must request viewport focus once", 1, viewportFocusRequests)

        // Toggling MOUSELOOK -> ORBIT must not request viewport focus again.
        handleDesktopCameraHudAction(
            cameraRig = rig,
            action = DesktopCameraHudAction.TOGGLE_MODE,
            avatarYawRadians = 0.25f,
            isWorldActive = true,
            anyOverlayOpen = false,
            onRequestViewportFocus = { viewportFocusRequests++ },
        )
        assertEquals(CameraMode.ORBIT, rig.mode)
        assertEquals("Exiting Mouselook to ORBIT must not request viewport focus", 1, viewportFocusRequests)
    }

    @Test
    fun desktopCameraHudToggleRespectsOverlaysInactiveWorldAndRlvaForcedMouselook() {
        val rig = CameraRig()
        var viewportFocusRequests = 0

        // Open modal overlay blocks focus clearing even when entering Mouselook.
        handleDesktopCameraHudAction(
            cameraRig = rig,
            action = DesktopCameraHudAction.TOGGLE_MODE,
            avatarYawRadians = 0f,
            isWorldActive = true,
            anyOverlayOpen = true,
            onRequestViewportFocus = { viewportFocusRequests++ },
        )
        assertEquals(CameraMode.MOUSELOOK, rig.mode)
        assertEquals("Open overlay must prevent clearing modal focus", 0, viewportFocusRequests)

        // Inactive world also blocks focus clearing.
        rig.selectMode(CameraMode.ORBIT, 0f)
        handleDesktopCameraHudAction(
            cameraRig = rig,
            action = DesktopCameraHudAction.TOGGLE_MODE,
            avatarYawRadians = 0f,
            isWorldActive = false,
            anyOverlayOpen = false,
            onRequestViewportFocus = { viewportFocusRequests++ },
        )
        assertEquals(CameraMode.MOUSELOOK, rig.mode)
        assertEquals("Inactive world must not request viewport focus", 0, viewportFocusRequests)

        // Under RLVa forced Mouselook, TOGGLE_MODE stays in MOUSELOOK and restores viewport focus safely.
        rig.applyDistanceLimits(minMeters = 0f, maxMeters = 0f, allowCameraUnlock = false)
        assertTrue(rig.isMouselookForced())
        handleDesktopCameraHudAction(
            cameraRig = rig,
            action = DesktopCameraHudAction.TOGGLE_MODE,
            avatarYawRadians = 0f,
            isWorldActive = true,
            anyOverlayOpen = false,
            onRequestViewportFocus = { viewportFocusRequests++ },
        )
        assertEquals(CameraMode.MOUSELOOK, rig.mode)
        assertEquals("RLVa forced Mouselook toggle must restore viewport focus", 1, viewportFocusRequests)
    }
}

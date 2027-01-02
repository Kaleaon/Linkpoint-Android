package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class DesktopCameraHudModeToggleSemanticsRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun desktopCameraHudModeToggleExposesOrbitAndMouselookSemanticsAcrossToggleAndReset() {
        val rig = CameraRig()
        rig.resetToDefault(0f)
        var camMode by mutableStateOf(rig.mode)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.POLISHED) {
                Box(Modifier.fillMaxSize()) {
                    DesktopCameraHud(
                        camMode = camMode,
                        onAction = { action ->
                            applyDesktopCameraHudAction(rig, action, avatarYawRadians = 0f)
                            camMode = rig.mode
                        },
                        onClose = {},
                        modifier = Modifier.align(Alignment.BottomEnd),
                    )
                }
            }
        }

        val modeToggle = composeRule.onNodeWithTag("desktop_camera_hud_mode_toggle")
        val _ = modeToggle.assertTextEquals("ORB")
        val initialModeConfig = modeToggle.fetchSemanticsNode().config
        assertEquals("Orbit mode", initialModeConfig.getOrNull(SemanticsProperties.StateDescription))
        assertEquals(ToggleableState.Off, initialModeConfig.getOrNull(SemanticsProperties.ToggleableState))
        assertEquals(
            listOf("Toggle orbit and mouselook camera mode"),
            initialModeConfig.getOrNull(SemanticsProperties.ContentDescription),
        )

        val _ = modeToggle.performClick()
        composeRule.waitForIdle()
        assertEquals(CameraMode.MOUSELOOK, rig.mode)
        val _ = modeToggle.assertTextEquals("LOOK")
        val mouselookModeConfig = modeToggle.fetchSemanticsNode().config
        assertEquals("Mouselook mode", mouselookModeConfig.getOrNull(SemanticsProperties.StateDescription))
        assertEquals(ToggleableState.On, mouselookModeConfig.getOrNull(SemanticsProperties.ToggleableState))
        assertEquals(
            listOf("Toggle orbit and mouselook camera mode"),
            mouselookModeConfig.getOrNull(SemanticsProperties.ContentDescription),
        )

        val _ = composeRule.onNodeWithTag("desktop_camera_hud_reset").performClick()
        composeRule.waitForIdle()
        assertEquals(CameraMode.ORBIT, rig.mode)
        val _ = modeToggle.assertTextEquals("ORB")
        val resetModeConfig = modeToggle.fetchSemanticsNode().config
        assertEquals("Orbit mode", resetModeConfig.getOrNull(SemanticsProperties.StateDescription))
        assertEquals(ToggleableState.Off, resetModeConfig.getOrNull(SemanticsProperties.ToggleableState))
        assertEquals(
            listOf("Toggle orbit and mouselook camera mode"),
            resetModeConfig.getOrNull(SemanticsProperties.ContentDescription),
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun desktopCameraHudModeToggleSemanticsMapAllCameraModesConsistently() {
        var camMode by mutableStateOf(CameraMode.ORBIT)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.POLISHED) {
                DesktopCameraHud(
                    camMode = camMode,
                    onAction = {},
                    onClose = {},
                )
            }
        }

        for (mode in CameraMode.entries) {
            composeRule.runOnIdle { camMode = mode }
            composeRule.waitForIdle()
            val expectedMouselook = mode == CameraMode.MOUSELOOK
            val modeToggle = composeRule.onNodeWithTag("desktop_camera_hud_mode_toggle")
            val _ = modeToggle.assertTextEquals(if (expectedMouselook) "LOOK" else "ORB")
            val config = modeToggle.fetchSemanticsNode().config
            assertEquals(
                "Unexpected stateDescription for $mode",
                if (expectedMouselook) "Mouselook mode" else "Orbit mode",
                config.getOrNull(SemanticsProperties.StateDescription),
            )
            assertEquals(
                "Unexpected toggleableState for $mode",
                if (expectedMouselook) ToggleableState.On else ToggleableState.Off,
                config.getOrNull(SemanticsProperties.ToggleableState),
            )
            assertEquals(
                "Unexpected contentDescription for $mode",
                listOf("Toggle orbit and mouselook camera mode"),
                config.getOrNull(SemanticsProperties.ContentDescription),
            )
        }
    }
}

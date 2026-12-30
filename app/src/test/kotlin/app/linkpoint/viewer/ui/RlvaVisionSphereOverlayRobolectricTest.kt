package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.RlvaVisionSphereState
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RlvaVisionSphereOverlayRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun distanceChangeRecomposesOverlayAndZeroAlphaSuppressesCanvas() {
        val rig = CameraRig()
        rig.distance = 1.0f
        val sphere = RlvaVisionSphereState(
            active = true,
            distMinMeters = 2.0f,
            distMaxMeters = 8.0f,
            valueMin = 0f,
            valueMax = 0.85f,
            tintRed = 0.1f,
            tintGreen = 0.2f,
            tintBlue = 0.3f,
            mode = 0,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.fillMaxSize()) {
                    RlvaVisionSphereOverlay(
                        enabled = true,
                        state = sphere,
                        cameraDistanceFlow = rig.distanceFlow,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // At distance 1.0m <= distMinMeters 2.0m with valueMin 0f, sphereAlpha is 0f so the overlay is omitted.
        composeRule.onNodeWithTag("rlva_vision_sphere_overlay").assertDoesNotExist()

        // Increasing CameraRig.distance emits via distanceFlow and recomposes the overlay into view.
        rig.distance = 5.0f
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("rlva_vision_sphere_overlay").assertIsDisplayed()

        // Returning within distMinMeters hides the overlay again.
        rig.distance = 1.5f
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("rlva_vision_sphere_overlay").assertDoesNotExist()
    }

    @Test
    fun visionSphereModesZeroOneAndTwoRenderWithoutError() {
        val rig = CameraRig()
        rig.distance = 6.0f
        var sphereState by mutableStateOf(
            RlvaVisionSphereState(
                active = true,
                distMinMeters = 1.0f,
                distMaxMeters = 8.0f,
                valueMin = 0.1f,
                valueMax = 0.9f,
                tintRed = 0.4f,
                tintGreen = 0.1f,
                tintBlue = 0.2f,
                mode = 0,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.fillMaxSize()) {
                    RlvaVisionSphereOverlay(
                        enabled = true,
                        state = sphereState,
                        cameraDistanceFlow = rig.distanceFlow,
                    )
                }
            }
        }

        for (mode in listOf(0, 1, 2)) {
            sphereState = sphereState.copy(mode = mode)
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("rlva_vision_sphere_overlay").assertIsDisplayed()
        }
    }

    @Test
    fun resolvedEyeDistanceFlowDrivesVisionSphereAcrossFreePanFocusAndMouselook() {
        val rig = CameraRig()
        val avatarPos = Vec3(128f, 128f, 25f)
        val eyeHeight = 1.62f
        val head = Vec3(avatarPos.x, avatarPos.y, avatarPos.z + eyeHeight)
        rig.distance = 1.0f
        val _ = rig.resolveMono(avatarPos, eyeHeight)

        val sphere = RlvaVisionSphereState(
            active = true,
            distMinMeters = 2.0f,
            distMaxMeters = 8.0f,
            valueMin = 0f,
            valueMax = 0.85f,
            tintRed = 0.1f,
            tintGreen = 0.2f,
            tintBlue = 0.3f,
            mode = 0,
        )

        var isMouselook by mutableStateOf(false)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.fillMaxSize()) {
                    RlvaVisionSphereOverlay(
                        enabled = true,
                        state = sphere,
                        cameraDistanceFlow = rig.resolvedEyeDistanceFlow,
                        use3dDepthActive = false,
                        isMouselook = isMouselook,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Close ORBIT (1.0m <= 2.0m): overlay omitted.
        composeRule.onNodeWithTag("rlva_vision_sphere_overlay").assertDoesNotExist()

        // FREE_PAN 20m away with orbit distance still 1.0m: overlay appears.
        rig.selectMode(CameraMode.FREE_PAN)
        rig.freeOffset = Vec3(20f, 0f, 0f)
        val _ = rig.resolveMono(avatarPos, eyeHeight)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("rlva_vision_sphere_overlay").assertIsDisplayed()

        // FOCUS 25m away with focusDistance 1.0m: overlay remains displayed.
        rig.focusOn(Vec3(head.x + 25f, head.y, head.z), focusDistance = 1.0f)
        val _ = rig.resolveMono(avatarPos, eyeHeight)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("rlva_vision_sphere_overlay").assertIsDisplayed()

        // Transitioning to MOUSELOOK must NOT bypass the active vision sphere in 2D fallback mode.
        rig.distance = 10.0f
        rig.selectMode(CameraMode.MOUSELOOK)
        isMouselook = true
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("rlva_vision_sphere_overlay").assertIsDisplayed()
    }

    @Test
    fun fallbackOverlaySuppressedWhen3dDepthVisionSphereIsActive() {
        val rig = CameraRig()
        rig.distance = 6.0f
        val sphere = RlvaVisionSphereState(
            active = true,
            distMinMeters = 1.0f,
            distMaxMeters = 8.0f,
            valueMin = 0.0f,
            valueMax = 1.0f,
        )
        var use3dDepthActive by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.fillMaxSize()) {
                    RlvaVisionSphereOverlay(
                        enabled = true,
                        state = sphere,
                        cameraDistanceFlow = rig.distanceFlow,
                        use3dDepthActive = use3dDepthActive,
                        isMouselook = true,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // When the 3D depth-buffer pass is active, the 2D Compose fallback stays suppressed.
        composeRule.onNodeWithTag("rlva_vision_sphere_overlay").assertDoesNotExist()

        // When 3D depth becomes unavailable (e.g. ES 2.0 or broken FBO), the 2D fallback activates.
        use3dDepthActive = false
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("rlva_vision_sphere_overlay").assertIsDisplayed()
    }
}

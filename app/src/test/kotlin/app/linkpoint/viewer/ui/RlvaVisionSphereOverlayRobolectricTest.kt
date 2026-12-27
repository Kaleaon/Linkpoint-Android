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
import app.linkpoint.core.scene.CameraRig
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
}

package app.linkpoint.viewer.ui

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.feature.worldtools.TestFeatureWorldToolsApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
class WorldCameraControlsSheetTapAndHoldComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private class RecordingCameraRenderer : FakeWorldRenderEngine() {
        val pitchNudges = mutableListOf<Float>()

        override fun nudgeCameraPitch(deltaRadians: Float) {
            pitchNudges += deltaRadians
        }
    }

    private fun renderSheet(renderer: RecordingCameraRenderer) {
        val host = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>().host
        val pitchUpInteraction = MutableInteractionSource()
        val pitchDownInteraction = MutableInteractionSource()
        val zoomOutInteraction = MutableInteractionSource()
        val zoomInInteraction = MutableInteractionSource()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                ) {
                    WorldCameraControlsSheetContent(
                        host = host,
                        renderer = renderer,
                        camMode = CameraMode.ORBIT,
                        savedCameraBookmarks = emptyList(),
                        savedCustomSnap = null,
                        onSavedCustomSnapChange = {},
                        pitchUpInteraction = pitchUpInteraction,
                        pitchDownInteraction = pitchDownInteraction,
                        zoomOutInteraction = zoomOutInteraction,
                        zoomInInteraction = zoomInInteraction,
                        localHoverHeight = 0f,
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun pressAndRelease(tag: String, holdDurationMs: Long) {
        val node = composeRule.onNodeWithTag(tag)
        val _ = node.performScrollTo()
        val _ = node.performTouchInput { down(center) }
        composeRule.waitForIdle()
        // Inside a vertically scrollable container, Compose clickable delays emitting
        // PressInteraction.Press by TapIndicationDelay (100 ms). Advance both the Compose
        // virtual clock and ShadowSystemClock in two steps when the hold exceeds that delay
        // so collectIsPressedAsState() observes the press before release.
        val initialDelayMs = minOf(holdDurationMs, 120L)
        if (initialDelayMs > 0L) {
            composeRule.mainClock.advanceTimeBy(initialDelayMs)
            ShadowSystemClock.advanceBy(Duration.ofMillis(initialDelayMs))
            composeRule.waitForIdle()
        }
        val remainingMs = holdDurationMs - initialDelayMs
        if (remainingMs > 0L) {
            composeRule.mainClock.advanceTimeBy(remainingMs)
            ShadowSystemClock.advanceBy(Duration.ofMillis(remainingMs))
            composeRule.waitForIdle()
        }
        val _ = node.performTouchInput {
            advanceEventTime(holdDurationMs)
            up()
        }
        composeRule.waitForIdle()
    }

    @Test
    fun shortTapTriggersOneStepForPitchAndZoomButtons() {
        val renderer = RecordingCameraRenderer()
        renderSheet(renderer)

        for (tag in listOf("world_pitch_up", "world_pitch_down", "world_zoom_out", "world_zoom_in")) {
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.performScrollTo()
            val _ = node.assertWidthIsAtLeast(48.dp)
            val _ = node.assertHeightIsAtLeast(48.dp)
        }

        pressAndRelease("world_pitch_up", holdDurationMs = 60L)
        assertEquals(listOf(0.14f), renderer.pitchNudges)

        renderer.pitchNudges.clear()
        pressAndRelease("world_pitch_down", holdDurationMs = 60L)
        assertEquals(listOf(-0.14f), renderer.pitchNudges)

        val distanceBeforeZoomOut = renderer.cameraRig.distance
        pressAndRelease("world_zoom_out", holdDurationMs = 60L)
        assertEquals(distanceBeforeZoomOut + 1.4f, renderer.cameraRig.distance, 0.001f)

        val distanceBeforeZoomIn = renderer.cameraRig.distance
        pressAndRelease("world_zoom_in", holdDurationMs = 60L)
        assertEquals(distanceBeforeZoomIn - 1.4f, renderer.cameraRig.distance, 0.001f)
    }

    @Test
    fun sustainedHoldSkipsTrailingReleaseStepForPitchAndZoomButtons() {
        val renderer = RecordingCameraRenderer()
        renderSheet(renderer)

        pressAndRelease("world_pitch_up", holdDurationMs = 400L)
        assertEquals("Sustained hold on world_pitch_up must skip trailing click step", emptyList<Float>(), renderer.pitchNudges)

        pressAndRelease("world_pitch_down", holdDurationMs = 400L)
        assertEquals("Sustained hold on world_pitch_down must skip trailing click step", emptyList<Float>(), renderer.pitchNudges)

        val distanceBeforeZoomOut = renderer.cameraRig.distance
        pressAndRelease("world_zoom_out", holdDurationMs = 400L)
        assertEquals(
            "Sustained hold on world_zoom_out must skip trailing click step",
            distanceBeforeZoomOut,
            renderer.cameraRig.distance,
            0.001f,
        )

        val distanceBeforeZoomIn = renderer.cameraRig.distance
        pressAndRelease("world_zoom_in", holdDurationMs = 400L)
        assertEquals(
            "Sustained hold on world_zoom_in must skip trailing click step",
            distanceBeforeZoomIn,
            renderer.cameraRig.distance,
            0.001f,
        )
    }

    @Test
    fun accessibilityClickWithoutPriorPressStillTriggersStepForPitchAndZoomButtons() {
        val renderer = RecordingCameraRenderer()
        renderSheet(renderer)

        val _ = composeRule.onNodeWithTag("world_pitch_up")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(listOf(0.14f), renderer.pitchNudges)

        renderer.pitchNudges.clear()
        val _ = composeRule.onNodeWithTag("world_pitch_down")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(listOf(-0.14f), renderer.pitchNudges)

        val distanceBeforeZoomOut = renderer.cameraRig.distance
        val _ = composeRule.onNodeWithTag("world_zoom_out")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(distanceBeforeZoomOut + 1.4f, renderer.cameraRig.distance, 0.001f)

        val distanceBeforeZoomIn = renderer.cameraRig.distance
        val _ = composeRule.onNodeWithTag("world_zoom_in")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(distanceBeforeZoomIn - 1.4f, renderer.cameraRig.distance, 0.001f)
    }
}

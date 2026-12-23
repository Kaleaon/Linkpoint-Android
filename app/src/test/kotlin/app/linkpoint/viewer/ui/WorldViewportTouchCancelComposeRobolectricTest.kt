package app.linkpoint.viewer.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import app.linkpoint.viewer.world.RenderBackendStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorldViewportTouchCancelComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private class CancelRecordingRenderEngine : FakeWorldRenderEngine() {
        var cancelTouchCount = 0
        override var onWorldPick: ((PickHit) -> Unit)? = null
        override var onHudLoupeStart: ((xPx: Float, yPx: Float) -> Boolean)? = null
        override var onHudLoupeMove: ((xPx: Float, yPx: Float) -> Unit)? = null
        override var onHudLoupeCommit: ((xPx: Float, yPx: Float) -> Unit)? = null
        override var onHudLoupeCancel: (() -> Unit)? = null

        override fun cancelActiveTouchGestures() {
            cancelTouchCount++
        }
    }

    private fun samplePickHit(): PickHit = PickHit(
        obj = SimObject(
            localId = 42L,
            fullId = UUID.randomUUID(),
            position = Vec3(128f, 128f, 25f),
        ),
        distance = 3.0f,
        worldPoint = Vec3(128f, 128f, 25f),
        localPoint = Vec3.ZERO,
        faceIndex = 0,
        uv = Vec3.ZERO,
        isAvatar = false,
        fullId = null,
    )

    @Test
    fun overlayOpenPipAndInactiveCancelActiveTouchGestures() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setPictureInPictureMode(false)
        val fakeRenderer = CancelRecordingRenderEngine()
        var isActive by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val selection = remember { fakeRenderer to RenderBackendStatus() }
                WorldScreenHudTestHost(
                    host = host,
                    selection = selection,
                    isActive = isActive,
                )
            }
        }
        composeRule.waitForIdle()
        val baselineCancels = fakeRenderer.cancelTouchCount

        // 1. Opening a modal overlay (world pick inspector) cancels active viewport touch gestures.
        composeRule.runOnUiThread {
            fakeRenderer.onWorldPick?.invoke(samplePickHit())
        }
        composeRule.waitForIdle()
        assertTrue(
            "Opening an overlay must invoke cancelActiveTouchGestures()",
            fakeRenderer.cancelTouchCount > baselineCancels,
        )
        val afterOverlayCancels = fakeRenderer.cancelTouchCount

        // 2. Entering picture-in-picture cancels active viewport touch gestures.
        composeRule.runOnUiThread {
            host.setPictureInPictureMode(true)
        }
        composeRule.waitForIdle()
        assertTrue(
            "Entering PiP must invoke cancelActiveTouchGestures()",
            fakeRenderer.cancelTouchCount > afterOverlayCancels,
        )
        val afterPipCancels = fakeRenderer.cancelTouchCount

        // Reset PiP and transition isActive to false (triggers both LaunchedEffect and haltWorldInputs).
        composeRule.runOnUiThread {
            host.setPictureInPictureMode(false)
        }
        composeRule.waitForIdle()
        composeRule.runOnUiThread {
            isActive = false
        }
        composeRule.waitForIdle()
        assertTrue(
            "Deactivating world screen must invoke cancelActiveTouchGestures()",
            fakeRenderer.cancelTouchCount > afterPipCancels,
        )
    }

    @Test
    fun activeHudLoupeHoldDoesNotSelfCancelTouchGestures() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setPictureInPictureMode(false)
        val fakeRenderer = CancelRecordingRenderEngine()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val selection = remember { fakeRenderer to RenderBackendStatus() }
                WorldScreenHudTestHost(
                    host = host,
                    selection = selection,
                    isActive = true,
                )
            }
        }
        composeRule.waitForIdle()
        val baselineCancels = fakeRenderer.cancelTouchCount

        // Starting a HUD precision loupe hold must NOT cancel active touch gestures.
        composeRule.runOnUiThread {
            val started = fakeRenderer.onHudLoupeStart?.invoke(200f, 300f)
            assertEquals(true, started)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_hud_loupe_overlay").assertIsDisplayed()
        assertEquals(
            "HUD precision loupe hold must not self-cancel touch gestures",
            baselineCancels,
            fakeRenderer.cancelTouchCount,
        )

        // Moving the loupe pointer and committing on finger lift must complete without cancelling.
        composeRule.runOnUiThread {
            fakeRenderer.onHudLoupeMove?.invoke(215f, 310f)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_hud_loupe_overlay").assertIsDisplayed()
        assertEquals(
            "Moving active HUD precision loupe must not cancel touch gestures",
            baselineCancels,
            fakeRenderer.cancelTouchCount,
        )

        composeRule.runOnUiThread {
            fakeRenderer.onHudLoupeCommit?.invoke(215f, 310f)
        }
        composeRule.waitForIdle()
        assertEquals(
            "Committing HUD precision loupe must not invoke cancelActiveTouchGestures()",
            baselineCancels,
            fakeRenderer.cancelTouchCount,
        )
    }
}

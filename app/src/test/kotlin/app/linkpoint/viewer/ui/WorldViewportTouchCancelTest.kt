package app.linkpoint.viewer.ui

import app.linkpoint.viewer.world.FakeWorldRenderEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorldViewportTouchCancelTest {
    @Test
    fun shouldCancelActiveTouchGesturesCancelsOnOverlayPipOrInactiveUnlessHudLoupeActive() {
        assertFalse(
            "Active viewport with no overlay or PiP must not cancel gestures",
            shouldCancelActiveTouchGestures(
                isActive = true,
                isInPip = false,
                anyOverlayOpen = false,
                hudLoupeActive = false,
            ),
        )
        assertTrue(
            "Opening a modal overlay must cancel active viewport touch gestures",
            shouldCancelActiveTouchGestures(
                isActive = true,
                isInPip = false,
                anyOverlayOpen = true,
                hudLoupeActive = false,
            ),
        )
        assertTrue(
            "Entering picture-in-picture must cancel active viewport touch gestures",
            shouldCancelActiveTouchGestures(
                isActive = true,
                isInPip = true,
                anyOverlayOpen = false,
                hudLoupeActive = false,
            ),
        )
        assertTrue(
            "Leaving the active world screen must cancel active viewport touch gestures",
            shouldCancelActiveTouchGestures(
                isActive = false,
                isInPip = false,
                anyOverlayOpen = false,
                hudLoupeActive = false,
            ),
        )
        assertFalse(
            "Active HUD precision loupe hold must not self-cancel viewport touch gestures",
            shouldCancelActiveTouchGestures(
                isActive = true,
                isInPip = false,
                anyOverlayOpen = false,
                hudLoupeActive = true,
            ),
        )
        assertFalse(
            "Active HUD precision loupe hold must be preserved when hudLoupeActive is true",
            shouldCancelActiveTouchGestures(
                isActive = true,
                isInPip = false,
                anyOverlayOpen = true,
                hudLoupeActive = true,
            ),
        )
        assertTrue(
            "Entering picture-in-picture must cancel even when hudLoupeActive is true",
            shouldCancelActiveTouchGestures(
                isActive = true,
                isInPip = true,
                anyOverlayOpen = true,
                hudLoupeActive = true,
            ),
        )
        assertTrue(
            "Leaving the active world screen must cancel even when hudLoupeActive is true",
            shouldCancelActiveTouchGestures(
                isActive = false,
                isInPip = false,
                anyOverlayOpen = true,
                hudLoupeActive = true,
            ),
        )
    }

    @Test
    fun worldRenderEngineDefaultCancelActiveTouchGesturesIsNoOpAndOverridable() {
        val defaultFake = FakeWorldRenderEngine()
        defaultFake.cancelActiveTouchGestures()

        var cancelCount = 0
        val recordingFake = object : FakeWorldRenderEngine() {
            override fun cancelActiveTouchGestures() {
                cancelCount++
            }
        }
        recordingFake.cancelActiveTouchGestures()
        assertEquals(1, cancelCount)
    }
}

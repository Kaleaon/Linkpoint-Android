package app.linkpoint.viewer.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class BuildStudioKeypadZoomTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun offlineBuildStudioViewportKeyEventSupportsFlipPhoneAndDesktopZoom() {
        val events = mutableListOf<String>()
        fun dispatch(key: Key, type: KeyEventType = KeyEventType.KeyDown): Boolean = handleOfflineBuildStudioViewportKeyEvent(
            key = key,
            type = type,
            onOrbit = { dx, dy -> events += "orbit:$dx,$dy" },
            onZoomIn = { events += "zoom_in" },
            onZoomOut = { events += "zoom_out" },
        )

        assertTrue(dispatch(Key.Two))
        assertTrue(dispatch(Key.VolumeUp))
        assertTrue(dispatch(Key.Pound))
        assertTrue(dispatch(Key.Plus))
        assertTrue(dispatch(Key.Equals))
        assertTrue(dispatch(Key.NumPadAdd))
        assertTrue(dispatch(Key.ZoomIn))
        assertTrue(dispatch(Key.Eight))
        assertTrue(dispatch(Key.VolumeDown))
        assertTrue(dispatch(Key.Multiply))
        assertTrue(dispatch(Key.Minus))
        assertTrue(dispatch(Key.NumPadSubtract))
        assertTrue(dispatch(Key.ZoomOut))
        assertTrue(dispatch(Key.DirectionLeft))
        assertTrue(dispatch(Key.DirectionRight))

        assertFalse(dispatch(Key.Two, KeyEventType.KeyUp))
        assertFalse(dispatch(Key.Eight, KeyEventType.KeyUp))
        assertFalse(dispatch(Key.Back, KeyEventType.KeyDown))
        assertFalse(dispatch(Key.Escape, KeyEventType.KeyDown))

        assertEquals(
            listOf(
                "zoom_in",
                "zoom_in",
                "zoom_in",
                "zoom_in",
                "zoom_in",
                "zoom_in",
                "zoom_in",
                "zoom_out",
                "zoom_out",
                "zoom_out",
                "zoom_out",
                "zoom_out",
                "zoom_out",
                "orbit:-24.0,0.0",
                "orbit:24.0,0.0",
            ),
            events,
        )
    }

    @Test
    fun uvCanvasKeyEventSupportsFlipPhoneZoomWhilePreservingRotationAndReset() {
        val events = mutableListOf<String>()
        fun dispatch(
            key: Key,
            type: KeyEventType = KeyEventType.KeyDown,
            enabled: Boolean = true,
            isCaptured: Boolean = true,
        ): Boolean = BuildStudioUvCanvasAccessibility.handleUvCanvasKeyEvent(
            key = key,
            type = type,
            enabled = enabled,
            isCaptured = isCaptured,
            onStepOffset = { du, dv -> events += "offset:$du,$dv" },
            onStepRepeat = { delta -> events += if (delta > 0f) "repeat_in" else "repeat_out" },
            onStepRotation = { deg -> events += if (deg < 0f) "rot_ccw" else "rot_cw" },
            onReset = { events += "reset" },
        )

        assertTrue(dispatch(Key.Two))
        assertTrue(dispatch(Key.VolumeUp))
        assertTrue(dispatch(Key.Pound))
        assertTrue(dispatch(Key.Eight))
        assertTrue(dispatch(Key.VolumeDown))
        assertTrue(dispatch(Key.Multiply))
        assertTrue(dispatch(Key.LeftBracket))
        assertTrue(dispatch(Key.Q))
        assertTrue(dispatch(Key.RightBracket))
        assertTrue(dispatch(Key.E))
        assertTrue(dispatch(Key.Zero))
        assertTrue(dispatch(Key.R))
        assertTrue(dispatch(Key.DirectionRight))

        assertFalse(dispatch(Key.Two, KeyEventType.KeyUp))
        assertFalse(dispatch(Key.Two, enabled = false))
        assertFalse(dispatch(Key.DirectionRight, isCaptured = false))

        assertEquals(
            listOf(
                "repeat_in",
                "repeat_in",
                "repeat_in",
                "repeat_out",
                "repeat_out",
                "repeat_out",
                "rot_ccw",
                "rot_ccw",
                "rot_cw",
                "rot_cw",
                "reset",
                "reset",
                "offset:${BuildStudioTextureLogic.UV_OFFSET_STEP},0.0",
            ),
            events,
        )
    }
}

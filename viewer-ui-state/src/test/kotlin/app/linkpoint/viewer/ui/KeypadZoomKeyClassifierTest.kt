package app.linkpoint.viewer.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class KeypadZoomKeyClassifierTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun classifyKeypadZoomKeyMapsDesktopAndFlipPhoneZoomKeysOnKeyDown() {
        val zoomInKeys = listOf(
            Key.Plus,
            Key.Equals,
            Key.NumPadAdd,
            Key.ZoomIn,
            Key.Two,
            Key.VolumeUp,
            Key.Pound,
        )
        val zoomOutKeys = listOf(
            Key.Minus,
            Key.NumPadSubtract,
            Key.ZoomOut,
            Key.Eight,
            Key.VolumeDown,
            Key.Multiply,
        )

        for (key in zoomInKeys) {
            assertEquals("Expected ZOOM_IN for $key", KeypadZoomAction.ZOOM_IN, classifyKeypadZoomKey(key, KeyEventType.KeyDown))
            assertNull("Expected KeyUp ignored for $key", classifyKeypadZoomKey(key, KeyEventType.KeyUp))
        }
        for (key in zoomOutKeys) {
            assertEquals("Expected ZOOM_OUT for $key", KeypadZoomAction.ZOOM_OUT, classifyKeypadZoomKey(key, KeyEventType.KeyDown))
            assertNull("Expected KeyUp ignored for $key", classifyKeypadZoomKey(key, KeyEventType.KeyUp))
        }
    }

    @Test
    fun classifyKeypadZoomKeyRespectsOptInPageKeysAndIgnoresNonZoomKeys() {
        assertNull(classifyKeypadZoomKey(Key.PageUp, KeyEventType.KeyDown))
        assertNull(classifyKeypadZoomKey(Key.PageDown, KeyEventType.KeyDown))
        assertEquals(
            KeypadZoomAction.ZOOM_IN,
            classifyKeypadZoomKey(Key.PageUp, KeyEventType.KeyDown, includePageKeys = true),
        )
        assertEquals(
            KeypadZoomAction.ZOOM_OUT,
            classifyKeypadZoomKey(Key.PageDown, KeyEventType.KeyDown, includePageKeys = true),
        )
        assertNull(classifyKeypadZoomKey(Key.PageUp, KeyEventType.KeyUp, includePageKeys = true))
        assertNull(classifyKeypadZoomKey(Key.PageDown, KeyEventType.KeyUp, includePageKeys = true))

        val nonZoomKeys = listOf(
            Key.Five,
            Key.Zero,
            Key.R,
            Key.Q,
            Key.E,
            Key.LeftBracket,
            Key.RightBracket,
            Key.DirectionUp,
            Key.DirectionDown,
            Key.DirectionLeft,
            Key.DirectionRight,
            Key.DirectionCenter,
            Key.Back,
            Key.Escape,
        )
        for (key in nonZoomKeys) {
            assertNull("Expected null for non-zoom key $key", classifyKeypadZoomKey(key, KeyEventType.KeyDown, includePageKeys = true))
        }
    }

    @Test
    fun parcelGridKeyEventSupportsFlipPhoneAndDesktopZoomWithoutBreakingShortcuts() {
        val events = mutableListOf<String>()
        fun dispatch(key: Key, type: KeyEventType = KeyEventType.KeyDown): Boolean = ParcelGridAccessibility.handleParcelGridKeyEvent(
            key = key,
            type = type,
            onMoveNorth = { events += "north" },
            onMoveSouth = { events += "south" },
            onMoveEast = { events += "east" },
            onMoveWest = { events += "west" },
            onZoomIn = { events += "zoom_in" },
            onZoomOut = { events += "zoom_out" },
            onConfirm = { events += "confirm" },
            onReset = { events += "reset" },
        )

        assertTrue(dispatch(Key.Two))
        assertTrue(dispatch(Key.VolumeUp))
        assertTrue(dispatch(Key.Pound))
        assertTrue(dispatch(Key.Plus))
        assertTrue(dispatch(Key.Eight))
        assertTrue(dispatch(Key.VolumeDown))
        assertTrue(dispatch(Key.Multiply))
        assertTrue(dispatch(Key.Minus))
        assertTrue(dispatch(Key.DirectionUp))
        assertTrue(dispatch(Key.Zero))
        assertTrue(dispatch(Key.R))

        assertFalse(dispatch(Key.Two, KeyEventType.KeyUp))
        assertFalse(dispatch(Key.Eight, KeyEventType.KeyUp))
        assertFalse(dispatch(Key.PageUp, KeyEventType.KeyDown))
        assertFalse(dispatch(Key.PageDown, KeyEventType.KeyDown))

        assertEquals(
            listOf(
                "zoom_in",
                "zoom_in",
                "zoom_in",
                "zoom_in",
                "zoom_out",
                "zoom_out",
                "zoom_out",
                "zoom_out",
                "north",
                "reset",
                "reset",
            ),
            events,
        )
    }
}

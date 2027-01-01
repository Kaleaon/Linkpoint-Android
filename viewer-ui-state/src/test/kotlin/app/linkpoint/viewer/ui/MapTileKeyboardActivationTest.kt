package app.linkpoint.viewer.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapTileKeyboardActivationTest {
    @Test
    fun activationKeysEmitExactlyOnceOnMatchingReleaseAndIgnoreRepeatAndOrphanUp() {
        for (key in listOf(Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.Spacebar)) {
            val activation = MapTileKeyboardActivation()
            var calls = 0
            fun dispatch(type: KeyEventType, repeated: Boolean = false): Boolean = activation.handleKey(key, type, enabled = true, isRepeat = repeated) { calls++ }
            assertTrue(dispatch(KeyEventType.KeyUp))
            assertTrue(dispatch(KeyEventType.KeyDown))
            assertTrue(dispatch(KeyEventType.KeyDown, repeated = true))
            assertEquals(0, calls)
            assertTrue(dispatch(KeyEventType.KeyUp))
            assertTrue(dispatch(KeyEventType.KeyUp))
            assertEquals(1, calls)
        }
    }

    @Test
    fun focusLossDisableAndCancellationDiscardArmedPressWhileNavigationPassesThrough() {
        val activation = MapTileKeyboardActivation()
        var calls = 0
        fun dispatch(
            key: Key,
            type: KeyEventType,
            enabled: Boolean = true,
            repeated: Boolean = false,
            cancelled: Boolean = false,
        ): Boolean = activation.handleKey(key, type, enabled, repeated, cancelled) { calls++ }

        assertFalse(dispatch(Key.DirectionLeft, KeyEventType.KeyDown))
        assertFalse(dispatch(Key.Tab, KeyEventType.KeyDown))
        assertTrue(dispatch(Key.Enter, KeyEventType.KeyDown))
        activation.reset()
        assertTrue(dispatch(Key.Enter, KeyEventType.KeyDown, repeated = true))
        assertTrue(dispatch(Key.Enter, KeyEventType.KeyUp))
        assertTrue(dispatch(Key.Enter, KeyEventType.KeyDown))
        assertFalse(dispatch(Key.Enter, KeyEventType.KeyUp, enabled = false))
        assertTrue(dispatch(Key.Enter, KeyEventType.KeyDown))
        assertTrue(dispatch(Key.Enter, KeyEventType.KeyUp, cancelled = true))
        assertTrue(dispatch(Key.Enter, KeyEventType.KeyUp))
        assertEquals(0, calls)
        assertTrue(dispatch(Key.Enter, KeyEventType.KeyDown))
        assertTrue(dispatch(Key.DirectionCenter, KeyEventType.KeyUp))
        assertEquals(0, calls)
        assertTrue(dispatch(Key.Enter, KeyEventType.KeyUp))
        assertEquals(1, calls)
    }
}

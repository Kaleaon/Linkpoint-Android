package app.linkpoint.viewer.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.ui.components.UiInteractionSound
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import android.view.KeyEvent as AndroidKeyEvent

@RunWith(RobolectricTestRunner::class)
class DesktopMenuActivationRepeatTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun f10AutoRepeatIsConsumedWithoutTogglingMenuOrPlayingAnotherCue() {
        val actions = mutableListOf<DesktopMenuAction>()
        val sounds = mutableListOf<UiInteractionSound>()
        fun dispatch(
            repeat: Int,
            key: Key = Key.F10,
            type: KeyEventType = KeyEventType.KeyDown,
            ctrl: Boolean = false,
            textInput: Boolean = false,
            modal: Boolean = false,
            desktop: Boolean = true,
        ): Boolean = dispatchRootPreviewKeyEvent(
            key = key,
            type = type,
            isCtrlPressed = ctrl,
            isShiftPressed = false,
            isAltPressed = false,
            textInputFocused = textInput,
            hasOpenModal = modal,
            isPersistentRadarMapVisible = false,
            floaters = emptyList(),
            isDesktopFloatersMode = true,
            isDesktopModeEnabled = desktop,
            repeatCount = repeat,
            performUiAudio = { sounds += it },
            onCyclePersistentPane = {},
            onDispatchDesktopMenuAction = { actions += it },
        )

        assertTrue(dispatch(0))
        assertTrue(dispatch(1))
        assertTrue(dispatch(2))
        assertEquals(listOf(DesktopMenuAction.FocusMenuBar), actions)
        assertEquals(listOf(UiInteractionSound.SELECTION_TICK), sounds)
        assertFalse(dispatch(0, type = KeyEventType.KeyUp))
        assertTrue(dispatch(0))
        assertEquals(List(2) { DesktopMenuAction.FocusMenuBar }, actions)
        assertEquals(List(2) { UiInteractionSound.SELECTION_TICK }, sounds)
        assertFalse(dispatch(1, textInput = true))
        assertFalse(dispatch(1, modal = true))
        assertFalse(dispatch(1, desktop = false))
        assertFalse(dispatch(1, ctrl = true))
        assertEquals(2, actions.size)
        assertEquals(2, sounds.size)

        // Other existing shortcut semantics are not changed by the menu-activation fence.
        assertTrue(dispatch(1, key = Key.Tab, ctrl = true))
        assertEquals(DesktopMenuAction.CycleWindowOrPaneForward, actions.last())
    }

    @Test
    fun bubbleMenuAutoRepeatIsConsumedWithoutSecondActivationOrCue() {
        var activations = 0
        val sounds = mutableListOf<UiInteractionSound>()
        fun dispatch(
            repeat: Int,
            action: Int = AndroidKeyEvent.ACTION_DOWN,
            keyCode: Int = AndroidKeyEvent.KEYCODE_MENU,
            meta: Int = 0,
            textInput: Boolean = false,
            modal: Boolean = false,
            worldOverlay: Boolean = false,
            desktop: Boolean = true,
        ): Boolean = dispatchRootBubbleKeyEvent(
            keyEvent = event(keyCode, repeat, action, meta),
            textInputFocused = textInput,
            hasOpenShellModal = modal,
            hasOpenWorldOverlay = worldOverlay,
            isDesktopModeEnabled = desktop,
            performUiAudio = { sounds += it },
            onActivateMenuBar = { activations++ },
        )

        assertTrue(dispatch(0))
        assertTrue(dispatch(1))
        assertTrue(dispatch(2))
        assertEquals(1, activations)
        assertEquals(listOf(UiInteractionSound.SELECTION_TICK), sounds)
        assertFalse(dispatch(0, action = AndroidKeyEvent.ACTION_UP))
        assertTrue(dispatch(0))
        assertEquals(2, activations)
        assertEquals(List(2) { UiInteractionSound.SELECTION_TICK }, sounds)
        assertFalse(dispatch(1, keyCode = AndroidKeyEvent.KEYCODE_F10))
        assertFalse(dispatch(1, meta = AndroidKeyEvent.META_SHIFT_ON))
        assertFalse(dispatch(1, textInput = true))
        assertFalse(dispatch(1, modal = true))
        assertFalse(dispatch(1, worldOverlay = true))
        assertFalse(dispatch(1, desktop = false))
        assertEquals(2, activations)
        assertEquals(2, sounds.size)
    }

    @Test
    fun bubbleEscapeAutoRepeatIsConsumedWithoutSecondDismissalOrCue() {
        var dismissals = 0
        val sounds = mutableListOf<UiInteractionSound>()
        fun dispatch(
            repeat: Int,
            action: Int = AndroidKeyEvent.ACTION_DOWN,
            meta: Int = 0,
            modal: Boolean = false,
            worldOverlay: Boolean = false,
            hasTopOverlay: Boolean = true,
        ): Boolean = dispatchRootBubbleKeyEvent(
            keyEvent = event(AndroidKeyEvent.KEYCODE_ESCAPE, repeat, action, meta),
            textInputFocused = false,
            hasOpenShellModal = modal,
            hasOpenWorldOverlay = worldOverlay,
            isDesktopModeEnabled = false,
            performUiAudio = { sounds += it },
            onActivateMenuBar = {},
            hasActiveTopOverlay = hasTopOverlay,
            onDismissTopOverlay = {
                dismissals++
                true
            },
        )

        assertTrue(dispatch(0))
        assertTrue(dispatch(1))
        assertTrue(dispatch(2))
        assertEquals(1, dismissals)
        assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), sounds)
        assertFalse(dispatch(0, action = AndroidKeyEvent.ACTION_UP))
        assertFalse(dispatch(0, meta = AndroidKeyEvent.META_CTRL_ON))
        assertFalse(dispatch(0, meta = AndroidKeyEvent.META_META_ON))
        assertFalse(dispatch(0, modal = true))
        assertFalse(dispatch(0, worldOverlay = true))
        assertFalse(dispatch(0, hasTopOverlay = false))
        assertEquals(1, dismissals)
        assertEquals(1, sounds.size)
    }

    @Test
    fun dropdownF10AutoRepeatDoesNotReleaseFocusOrCloseAgain() {
        var releases = 0
        fun dispatch(repeat: Int, action: Int = AndroidKeyEvent.ACTION_DOWN, meta: Int = 0): Boolean = event(AndroidKeyEvent.KEYCODE_F10, repeat, action, meta)
            .consumeUnmodifiedF10KeyDown { releases++ }

        assertTrue(dispatch(0))
        assertTrue(dispatch(1))
        assertTrue(dispatch(2))
        assertEquals(1, releases)
        assertFalse(dispatch(0, action = AndroidKeyEvent.ACTION_UP))
        assertTrue(dispatch(0))
        assertEquals(2, releases)
        assertFalse(dispatch(1, meta = AndroidKeyEvent.META_CTRL_ON))
        assertEquals(2, releases)
    }

    private fun event(keyCode: Int, repeat: Int, action: Int, meta: Int): KeyEvent = KeyEvent(AndroidKeyEvent(0L, 0L, action, keyCode, repeat, meta))
}

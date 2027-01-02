package app.linkpoint.viewer.ui

import androidx.compose.ui.input.key.Key
import app.linkpoint.viewer.ui.components.UiInteractionSound
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopMenuNavigationReducerModifierChordTest {

    @Test(timeout = 10_000L)
    fun onKeyDown_ignoresModifiedKeyChordsAndAllowsShiftTabDismissalInOpenDropdown() {
        val floaters = defaultDesktopFloaters()
        val openState = DesktopMenuNavigationReducer.openMenu(DesktopMenuId.FILE.ordinal, floaters)
        val headerState = DesktopMenuNavigationState(focusedMenuIndex = DesktopMenuId.FILE.ordinal)

        // Ctrl+Tab and Ctrl+Shift+Tab must not be consumed so global pane cycling shortcuts can run.
        val ctrlTab = DesktopMenuNavigationReducer.onKeyDown(
            state = openState,
            key = Key.Tab,
            floaters = floaters,
            isCtrlPressed = true,
        )
        assertFalse(ctrlTab.consumed)
        assertEquals(openState, ctrlTab.state)
        assertNull(ctrlTab.invokedAction)
        assertNull(ctrlTab.sound)
        assertFalse(ctrlTab.releaseFocus)

        val ctrlShiftTab = DesktopMenuNavigationReducer.onKeyDown(
            state = openState,
            key = Key.Tab,
            floaters = floaters,
            isCtrlPressed = true,
            isShiftPressed = true,
        )
        assertFalse(ctrlShiftTab.consumed)
        assertEquals(openState, ctrlShiftTab.state)
        assertNull(ctrlShiftTab.invokedAction)
        assertNull(ctrlShiftTab.sound)
        assertFalse(ctrlShiftTab.releaseFocus)

        // Modified Enter and Spacebar chords must not invoke menu items or open menus.
        val modifiedActivationCases = listOf(
            Triple(Key.Enter, "Ctrl+Enter", Triple(true, false, false) to false),
            Triple(Key.Enter, "Alt+Enter", Triple(false, true, false) to false),
            Triple(Key.NumPadEnter, "Ctrl+NumPadEnter", Triple(true, false, false) to false),
            Triple(Key.Spacebar, "Meta+Spacebar", Triple(false, false, true) to false),
            Triple(Key.Enter, "Shift+Enter", Triple(false, false, false) to true),
            Triple(Key.Spacebar, "Shift+Spacebar", Triple(false, false, false) to true),
        )
        for ((key, label, modifiers) in modifiedActivationCases) {
            val (ctrlAltMeta, shift) = modifiers
            val (ctrl, alt, meta) = ctrlAltMeta
            val dropdownResult = DesktopMenuNavigationReducer.onKeyDown(
                state = openState,
                key = key,
                floaters = floaters,
                isCtrlPressed = ctrl,
                isAltPressed = alt,
                isMetaPressed = meta,
                isShiftPressed = shift,
            )
            assertFalse("Expected $label to be unconsumed in open dropdown", dropdownResult.consumed)
            assertEquals("Expected $label to preserve open dropdown state", openState, dropdownResult.state)
            assertNull("Expected $label not to invoke an action", dropdownResult.invokedAction)

            val headerResult = DesktopMenuNavigationReducer.onKeyDown(
                state = headerState,
                key = key,
                floaters = floaters,
                isCtrlPressed = ctrl,
                isAltPressed = alt,
                isMetaPressed = meta,
                isShiftPressed = shift,
            )
            assertFalse("Expected $label to be unconsumed on menu header", headerResult.consumed)
            assertEquals("Expected $label to preserve header state", headerState, headerResult.state)
        }

        // Modified arrow keys must not move focus or switch menus in either open dropdown or header.
        val arrowKeys = listOf(
            Key.DirectionDown,
            Key.DirectionUp,
            Key.DirectionLeft,
            Key.DirectionRight,
        )
        val modifierCombos = listOf(
            listOf(true, false, false, false),
            listOf(false, true, false, false),
            listOf(false, false, true, false),
            listOf(false, false, false, true),
        )
        for (arrowKey in arrowKeys) {
            for ((ctrl, alt, meta, shift) in modifierCombos) {
                val dropdownResult = DesktopMenuNavigationReducer.onKeyDown(
                    state = openState,
                    key = arrowKey,
                    floaters = floaters,
                    isCtrlPressed = ctrl,
                    isAltPressed = alt,
                    isMetaPressed = meta,
                    isShiftPressed = shift,
                )
                assertFalse(dropdownResult.consumed)
                assertEquals(openState, dropdownResult.state)

                val headerResult = DesktopMenuNavigationReducer.onKeyDown(
                    state = headerState,
                    key = arrowKey,
                    floaters = floaters,
                    isCtrlPressed = ctrl,
                    isAltPressed = alt,
                    isMetaPressed = meta,
                    isShiftPressed = shift,
                )
                assertFalse(headerResult.consumed)
                assertEquals(headerState, headerResult.state)
            }
        }

        // Unmodified Shift+Tab (no Ctrl/Alt/Meta) dismisses an open dropdown for reverse focus traversal,
        // while leaving closed header state unconsumed.
        val shiftTabDropdown = DesktopMenuNavigationReducer.onKeyDown(
            state = openState,
            key = Key.Tab,
            floaters = floaters,
            isShiftPressed = true,
        )
        assertTrue(shiftTabDropdown.consumed)
        assertNull(shiftTabDropdown.state.openMenu)
        assertNull(shiftTabDropdown.state.restoreFocusToMenuIndex)
        assertTrue(shiftTabDropdown.releaseFocus)
        assertEquals(UiInteractionSound.DRAWER_CLOSE, shiftTabDropdown.sound)

        val shiftTabHeader = DesktopMenuNavigationReducer.onKeyDown(
            state = headerState,
            key = Key.Tab,
            floaters = floaters,
            isShiftPressed = true,
        )
        assertFalse(shiftTabHeader.consumed)
        assertEquals(headerState, shiftTabHeader.state)
    }
}

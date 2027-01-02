package app.linkpoint.viewer.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class DesktopRootEscapeBubbleDispatchTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun dispatchRootBubbleKeyEventHandlesEscapeTopOverlayDismissalAndPreviewYieldsToChildren() {
        val floaters = defaultDesktopFloaters()
        val events = mutableListOf<String>()

        // 1. Preview dispatcher must NOT consume Escape so focused descendants handle it first
        assertFalse(
            dispatchRootPreviewKeyEvent(
                key = Key.Escape,
                type = KeyEventType.KeyDown,
                isCtrlPressed = false,
                isShiftPressed = false,
                isAltPressed = false,
                textInputFocused = false,
                hasOpenModal = false,
                hasOpenWorldOverlay = false,
                isPersistentRadarMapVisible = false,
                floaters = floaters,
                isDesktopFloatersMode = false,
                performUiAudio = { events += "sound:$it" },
                onCyclePersistentPane = { events += "cycle" },
                onDispatchDesktopMenuAction = { events += "action:$it" },
            ),
        )
        assertTrue(events.isEmpty())

        // 2. Bubble dispatcher dismisses active top overlay on unmodified Escape KeyDown and emits DRAWER_CLOSE
        val dismissed = dispatchRootBubbleKeyEvent(
            key = Key.Escape,
            type = KeyEventType.KeyDown,
            isCtrlPressed = false,
            isShiftPressed = false,
            isAltPressed = false,
            textInputFocused = true,
            hasOpenShellModal = false,
            hasOpenWorldOverlay = false,
            isDesktopModeEnabled = false,
            performUiAudio = { events += "sound:$it" },
            onActivateMenuBar = { events += "menu" },
            hasActiveTopOverlay = true,
            onDismissTopOverlay = {
                events += "dismiss_top_overlay"
                true
            },
        )
        assertTrue(dismissed)
        assertEquals(listOf("dismiss_top_overlay", "sound:DRAWER_CLOSE"), events)

        // 3. Auto-repeat Escape is consumed without re-dismissing or re-emitting audio
        events.clear()
        assertTrue(
            dispatchRootBubbleKeyEvent(
                key = Key.Escape,
                type = KeyEventType.KeyDown,
                isCtrlPressed = false,
                isShiftPressed = false,
                isAltPressed = false,
                textInputFocused = false,
                hasOpenShellModal = false,
                hasOpenWorldOverlay = false,
                isDesktopModeEnabled = false,
                performUiAudio = { events += "sound:$it" },
                onActivateMenuBar = { events += "menu" },
                repeatCount = 1,
                hasActiveTopOverlay = true,
                onDismissTopOverlay = {
                    events += "dismiss_top_overlay"
                    true
                },
            ),
        )
        assertTrue(events.isEmpty())

        // 4. Escape yields to blocking modals, world overlays, inactive top overlays, KeyUp, or modifiers
        val suppressedCases = listOf(
            Triple(true, false, true),
            Triple(false, true, true),
            Triple(true, true, true),
            Triple(false, false, false),
        )
        for ((modalOpen, worldOverlayOpen, hasTopOverlay) in suppressedCases) {
            assertFalse(
                dispatchRootBubbleKeyEvent(
                    key = Key.Escape,
                    type = KeyEventType.KeyDown,
                    isCtrlPressed = false,
                    isShiftPressed = false,
                    isAltPressed = false,
                    textInputFocused = false,
                    hasOpenShellModal = modalOpen,
                    hasOpenWorldOverlay = worldOverlayOpen,
                    isDesktopModeEnabled = false,
                    performUiAudio = { events += "sound:$it" },
                    onActivateMenuBar = { events += "menu" },
                    hasActiveTopOverlay = hasTopOverlay,
                    onDismissTopOverlay = {
                        events += "dismiss_top_overlay"
                        true
                    },
                ),
            )
        }
        assertFalse(
            dispatchRootBubbleKeyEvent(
                key = Key.Escape,
                type = KeyEventType.KeyUp,
                isCtrlPressed = false,
                isShiftPressed = false,
                isAltPressed = false,
                textInputFocused = false,
                hasOpenShellModal = false,
                hasOpenWorldOverlay = false,
                isDesktopModeEnabled = false,
                performUiAudio = { events += "sound:$it" },
                onActivateMenuBar = { events += "menu" },
                hasActiveTopOverlay = true,
                onDismissTopOverlay = {
                    events += "dismiss_top_overlay"
                    true
                },
            ),
        )
        for ((ctrl, shift, alt) in listOf(
            Triple(true, false, false),
            Triple(false, true, false),
            Triple(false, false, true),
        )) {
            assertFalse(
                dispatchRootBubbleKeyEvent(
                    key = Key.Escape,
                    type = KeyEventType.KeyDown,
                    isCtrlPressed = ctrl,
                    isShiftPressed = shift,
                    isAltPressed = alt,
                    textInputFocused = false,
                    hasOpenShellModal = false,
                    hasOpenWorldOverlay = false,
                    isDesktopModeEnabled = false,
                    performUiAudio = { events += "sound:$it" },
                    onActivateMenuBar = { events += "menu" },
                    hasActiveTopOverlay = true,
                    onDismissTopOverlay = {
                        events += "dismiss_top_overlay"
                        true
                    },
                ),
            )
        }
        assertTrue(events.isEmpty())
    }
}

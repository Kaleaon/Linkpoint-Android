package app.linkpoint.viewer.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import app.linkpoint.viewer.input.WorldAction
import app.linkpoint.viewer.toggleMasterMuteWithUiAudio
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.dispatchBlockKeypadHardwareKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HardwareInputUiAudioTest {

    @Test
    fun resolveDiscreteWorldActionSoundMapsToggleActionsWhenExecuted() {
        val toggleActions = listOf(
            WorldAction.TOGGLE_FLY,
            WorldAction.TOGGLE_RUN,
            WorldAction.TOGGLE_MOUSELOOK,
            WorldAction.SIT_OR_STAND,
            WorldAction.TOGGLE_VOICE_MUTE,
            WorldAction.TOGGLE_ZEN_HUD,
        )

        toggleActions.forEach { action ->
            assertEquals(
                "Expected TOGGLE_ON for $action",
                UiInteractionSound.TOGGLE_ON,
                resolveDiscreteWorldActionSound(
                    action = action,
                    executed = true,
                    nextToggleState = true,
                ),
            )
            assertEquals(
                "Expected TOGGLE_OFF for $action",
                UiInteractionSound.TOGGLE_OFF,
                resolveDiscreteWorldActionSound(
                    action = action,
                    executed = true,
                    nextToggleState = false,
                ),
            )
            assertNull(
                "Expected null when $action is blocked / not executed",
                resolveDiscreteWorldActionSound(
                    action = action,
                    executed = false,
                    nextToggleState = true,
                ),
            )
            assertNull(
                "Expected null when $action has unknown nextToggleState",
                resolveDiscreteWorldActionSound(
                    action = action,
                    executed = true,
                    nextToggleState = null,
                ),
            )
        }
    }

    @Test
    fun resolveDiscreteWorldActionSoundMapsOneShotTapActionsAndRespectsExecutedGate() {
        val tapActions = listOf(
            WorldAction.RESET_CAMERA,
            WorldAction.RELEASE_CONTROLS,
            WorldAction.SIT_ON_GROUND,
            WorldAction.INTERACT_RETICLE,
            WorldAction.FOCUS_CHAT,
        )

        tapActions.forEach { action ->
            assertEquals(
                "Expected BUTTON_TAP for $action",
                UiInteractionSound.BUTTON_TAP,
                resolveDiscreteWorldActionSound(action = action, executed = true),
            )
            assertNull(
                "Expected null when $action is blocked / not executed",
                resolveDiscreteWorldActionSound(action = action, executed = false),
            )
            assertNull(
                "Expected null when $action delegates to a drawer or shell transition",
                resolveDiscreteWorldActionSound(
                    action = action,
                    executed = true,
                    opensDrawer = true,
                ),
            )
        }
    }

    @Test
    fun resolveDiscreteWorldActionSoundEmitsToggleOnOnlyWhenMasterAudioUnmutes() {
        assertEquals(
            UiInteractionSound.TOGGLE_ON,
            resolveDiscreteWorldActionSound(
                action = WorldAction.TOGGLE_MASTER_MUTE,
                executed = true,
                nextToggleState = true,
            ),
        )
        assertNull(
            resolveDiscreteWorldActionSound(
                action = WorldAction.TOGGLE_MASTER_MUTE,
                executed = true,
                nextToggleState = false,
            ),
        )
        assertNull(
            resolveDiscreteWorldActionSound(
                action = WorldAction.TOGGLE_MASTER_MUTE,
                executed = false,
                nextToggleState = true,
            ),
        )
    }

    @Test
    fun resolveDiscreteWorldActionSoundDeduplicatesDrawerOpeningAndContinuousActions() {
        // TOGGLE_VOICE_MUTE without mic permission opens VOICE_MIXER drawer; activeTool owns DRAWER_OPEN.
        assertNull(
            resolveDiscreteWorldActionSound(
                action = WorldAction.TOGGLE_VOICE_MUTE,
                executed = true,
                nextToggleState = true,
                opensDrawer = true,
            ),
        )
        // FOCUS_CHAT delegating to onFocusChat() lets selectShellDestinationWithAudio own TAB_SWITCH.
        assertNull(
            resolveDiscreteWorldActionSound(
                action = WorldAction.FOCUS_CHAT,
                executed = true,
                opensDrawer = true,
            ),
        )
        // OPEN_QUICK_MENU toggles TOOLS_MENU drawer or docked pane; activeTool / onOpenDockedPane own audio.
        assertNull(
            resolveDiscreteWorldActionSound(
                action = WorldAction.OPEN_QUICK_MENU,
                executed = true,
                nextToggleState = true,
            ),
        )
        // Continuous movement actions remain silent.
        listOf(
            WorldAction.MOVE_FORWARD,
            WorldAction.MOVE_BACKWARD,
            WorldAction.STRAFE_LEFT,
            WorldAction.STRAFE_RIGHT,
            WorldAction.TURN_LEFT,
            WorldAction.TURN_RIGHT,
            WorldAction.JUMP_FLY_UP,
            WorldAction.CROUCH_FLY_DOWN,
        ).forEach { action ->
            assertNull(
                "Expected null for $action",
                resolveDiscreteWorldActionSound(action = action, executed = true, nextToggleState = true),
            )
        }
    }

    @Test
    fun inlineWorldChatFocusOnlyConfirmsAcceptedFocusAndDelegatesRejectedRequests() {
        val requests: List<Pair<Boolean, () -> Boolean>> = listOf(
            true to { true },
            false to { false },
            false to { error("Focus target unavailable") },
        )
        for ((expectedFocusedInline, requestFocus) in requests) {
            var fallbackCalls = 0
            val focusedInline = focusInlineWorldChatOrFallback(
                requestFocus = requestFocus,
                openChatDestination = { fallbackCalls++ },
            )
            assertEquals(expectedFocusedInline, focusedInline)
            assertEquals(if (expectedFocusedInline) 0 else 1, fallbackCalls)
            assertEquals(
                if (expectedFocusedInline) UiInteractionSound.BUTTON_TAP else null,
                resolveDiscreteWorldActionSound(
                    action = WorldAction.FOCUS_CHAT,
                    executed = true,
                    opensDrawer = !focusedInline,
                ),
            )
        }
    }

    @Test
    fun focusChatFallbackHaltsInputsClearsViewportFocusBeforeDelegatingWithoutDuplicateAudio() {
        val events = mutableListOf<String>()
        val focusedInline = focusInlineWorldChatOrFallback(
            requestFocus = { false },
            openChatDestination = {
                dispatchWorldFocusChatFallback(
                    haltWorldInputs = { events += "halt_inputs" },
                    clearViewportFocus = { events += "clear_viewport_focus" },
                    onFocusChat = { events += "on_focus_chat" },
                )
            },
        )

        assertFalse(focusedInline)
        assertEquals(
            listOf("halt_inputs", "clear_viewport_focus", "on_focus_chat"),
            events,
        )
        assertNull(
            "FOCUS_CHAT fallback must remain silent so onOpenDockedPane / shell navigation owns UI audio",
            resolveDiscreteWorldActionSound(
                action = WorldAction.FOCUS_CHAT,
                executed = true,
                opensDrawer = !focusedInline,
            ),
        )
    }

    @Test
    fun toggleMasterMuteWithUiAudioTogglesFirstAndPlaysToggleOnOnlyWhenUnmuting() {
        var muted = true
        val events = mutableListOf<String>()

        // Unmuting: toggleMasterMute runs first, then TOGGLE_ON plays after unmute.
        toggleMasterMuteWithUiAudio(
            isMasterMuted = { muted },
            toggleMasterMute = {
                muted = !muted
                events += "toggle:$muted"
            },
            performUiAudio = { sound ->
                events += "audio:${sound.name}:muted=$muted"
            },
        )
        assertEquals(listOf("toggle:false", "audio:TOGGLE_ON:muted=false"), events)

        // Muting: toggleMasterMute runs and emits no UI audio cue.
        events.clear()
        toggleMasterMuteWithUiAudio(
            isMasterMuted = { muted },
            toggleMasterMute = {
                muted = !muted
                events += "toggle:$muted"
            },
            performUiAudio = { sound ->
                events += "audio:${sound.name}:muted=$muted"
            },
        )
        assertEquals(listOf("toggle:true"), events)
    }

    @Test
    fun dispatchBlockKeypadHardwareKeyEmitsButtonTapOnlyForAcceptedKeys() {
        val sounds = mutableListOf<UiInteractionSound>()
        val digits = mutableListOf<Int>()
        var backspaces = 0
        var decimals = 0
        var confirms = 0

        assertTrue(
            dispatchBlockKeypadHardwareKey(
                key = Key.Five,
                type = KeyEventType.KeyDown,
                allowDecimal = false,
                canConfirm = { false },
                onDigit = { digits += it },
                onBackspace = { backspaces++ },
                onDecimal = { decimals++ },
                onConfirm = { confirms++ },
                performUiAudio = { sounds += it },
            ),
        )
        assertTrue(
            dispatchBlockKeypadHardwareKey(
                key = Key.NumPad9,
                type = KeyEventType.KeyDown,
                allowDecimal = false,
                canConfirm = { false },
                onDigit = { digits += it },
                onBackspace = { backspaces++ },
                onDecimal = { decimals++ },
                onConfirm = { confirms++ },
                performUiAudio = { sounds += it },
            ),
        )
        assertTrue(
            dispatchBlockKeypadHardwareKey(
                key = Key.Backspace,
                type = KeyEventType.KeyDown,
                allowDecimal = false,
                canConfirm = { false },
                onDigit = { digits += it },
                onBackspace = { backspaces++ },
                onDecimal = { decimals++ },
                onConfirm = { confirms++ },
                performUiAudio = { sounds += it },
            ),
        )
        assertTrue(
            dispatchBlockKeypadHardwareKey(
                key = Key.Period,
                type = KeyEventType.KeyDown,
                allowDecimal = true,
                canConfirm = { false },
                onDigit = { digits += it },
                onBackspace = { backspaces++ },
                onDecimal = { decimals++ },
                onConfirm = { confirms++ },
                performUiAudio = { sounds += it },
            ),
        )
        assertTrue(
            dispatchBlockKeypadHardwareKey(
                key = Key.NumPadEnter,
                type = KeyEventType.KeyDown,
                allowDecimal = true,
                canConfirm = { true },
                onDigit = { digits += it },
                onBackspace = { backspaces++ },
                onDecimal = { decimals++ },
                onConfirm = { confirms++ },
                performUiAudio = { sounds += it },
            ),
        )

        assertEquals(listOf(5, 9), digits)
        assertEquals(1, backspaces)
        assertEquals(1, decimals)
        assertEquals(1, confirms)
        assertEquals(List(5) { UiInteractionSound.BUTTON_TAP }, sounds)

        // Ignored keys stay silent: KeyUp, blocked decimal, invalid confirm, unmapped key.
        sounds.clear()
        assertFalse(
            dispatchBlockKeypadHardwareKey(
                key = Key.Five,
                type = KeyEventType.KeyUp,
                allowDecimal = true,
                canConfirm = { true },
                onDigit = { digits += it },
                onBackspace = { backspaces++ },
                onDecimal = { decimals++ },
                onConfirm = { confirms++ },
                performUiAudio = { sounds += it },
            ),
        )
        assertFalse(
            dispatchBlockKeypadHardwareKey(
                key = Key.Period,
                type = KeyEventType.KeyDown,
                allowDecimal = false,
                canConfirm = { true },
                onDigit = { digits += it },
                onBackspace = { backspaces++ },
                onDecimal = { decimals++ },
                onConfirm = { confirms++ },
                performUiAudio = { sounds += it },
            ),
        )
        assertFalse(
            dispatchBlockKeypadHardwareKey(
                key = Key.Enter,
                type = KeyEventType.KeyDown,
                allowDecimal = true,
                canConfirm = { false },
                onDigit = { digits += it },
                onBackspace = { backspaces++ },
                onDecimal = { decimals++ },
                onConfirm = { confirms++ },
                performUiAudio = { sounds += it },
            ),
        )
        assertFalse(
            dispatchBlockKeypadHardwareKey(
                key = Key.A,
                type = KeyEventType.KeyDown,
                allowDecimal = true,
                canConfirm = { true },
                onDigit = { digits += it },
                onBackspace = { backspaces++ },
                onDecimal = { decimals++ },
                onConfirm = { confirms++ },
                performUiAudio = { sounds += it },
            ),
        )
        assertEquals(emptyList<UiInteractionSound>(), sounds)
    }
}

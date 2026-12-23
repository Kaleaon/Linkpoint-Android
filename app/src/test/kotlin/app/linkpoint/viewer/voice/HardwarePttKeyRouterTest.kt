package app.linkpoint.viewer.voice

import app.linkpoint.viewer.handleActivityPaused
import app.linkpoint.viewer.handleWindowFocusChanged
import app.linkpoint.viewer.input.WorldInputController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HardwarePttKeyRouterTest {

    @Test
    fun bindingFromKeyDefaultsToOffAndMapsAllSingleKeyBindings() {
        assertEquals(HardwarePttBinding.OFF, HardwarePttBinding.fromKey(null))
        assertEquals(HardwarePttBinding.OFF, HardwarePttBinding.fromKey(""))
        assertEquals(HardwarePttBinding.OFF, HardwarePttBinding.fromKey("invalid"))
        assertEquals(HardwarePttBinding.OFF, HardwarePttBinding.fromKey("off"))
        assertEquals(HardwarePttBinding.VOLUME_DOWN, HardwarePttBinding.fromKey("volume_down"))
        assertEquals(HardwarePttBinding.VOLUME_UP, HardwarePttBinding.fromKey("VOLUME_UP"))
        assertEquals(HardwarePttBinding.HEADSET_HOOK, HardwarePttBinding.fromKey(" headset_hook "))
    }

    @Test
    fun holdModeDownOpensMicUpClosesMicWithDistinctHaptics() {
        val router = HardwarePttKeyRouter()
        var pttActive = false
        val setCalls = mutableListOf<Boolean>()
        var toggleCalls = 0
        val context = HardwarePttRoutingContext(
            binding = HardwarePttBinding.VOLUME_DOWN,
            spatialVoiceConnected = true,
            pttEnabled = true,
            pttToggleMode = false,
            suppressForUi = false,
        )

        val downResult = router.onKeyEvent(
            keyCode = HardwarePttBinding.KEYCODE_VOLUME_DOWN,
            action = HardwareKeyAction.DOWN,
            repeatCount = 0,
            context = context,
            isPttActive = { pttActive },
            onSetUserPttState = { active ->
                setCalls += active
                pttActive = active
            },
            onToggleUserPttState = { toggleCalls++ },
        )

        assertTrue(downResult.consumed)
        assertEquals(HardwarePttHapticCue.MIC_OPEN, downResult.hapticCue)
        assertTrue(router.isHoldingKey)
        assertTrue(pttActive)
        assertEquals(listOf(true), setCalls)
        assertEquals(0, toggleCalls)

        val upResult = router.onKeyEvent(
            keyCode = HardwarePttBinding.KEYCODE_VOLUME_DOWN,
            action = HardwareKeyAction.UP,
            repeatCount = 0,
            context = context,
            isPttActive = { pttActive },
            onSetUserPttState = { active ->
                setCalls += active
                pttActive = active
            },
            onToggleUserPttState = { toggleCalls++ },
        )

        assertTrue(upResult.consumed)
        assertEquals(HardwarePttHapticCue.MIC_CLOSE, upResult.hapticCue)
        assertFalse(router.isHoldingKey)
        assertFalse(pttActive)
        assertEquals(listOf(true, false), setCalls)
        assertEquals(0, toggleCalls)
    }

    @Test
    fun keyRepeatEventsAreConsumedWithoutRetriggeringStateOrHaptics() {
        val router = HardwarePttKeyRouter()
        var pttActive = false
        val setCalls = mutableListOf<Boolean>()
        var toggleCalls = 0

        // Hold mode repeats
        val holdContext = HardwarePttRoutingContext(
            binding = HardwarePttBinding.VOLUME_UP,
            spatialVoiceConnected = true,
            pttEnabled = true,
            pttToggleMode = false,
        )
        val initialDown = router.onKeyEvent(
            keyCode = HardwarePttBinding.KEYCODE_VOLUME_UP,
            action = HardwareKeyAction.DOWN,
            repeatCount = 0,
            context = holdContext,
            isPttActive = { pttActive },
            onSetUserPttState = { active ->
                setCalls += active
                pttActive = active
            },
            onToggleUserPttState = { toggleCalls++ },
        )
        assertTrue(initialDown.consumed)
        assertEquals(HardwarePttHapticCue.MIC_OPEN, initialDown.hapticCue)

        val repeat1 = router.onKeyEvent(
            keyCode = HardwarePttBinding.KEYCODE_VOLUME_UP,
            action = HardwareKeyAction.DOWN,
            repeatCount = 1,
            context = holdContext,
            isPttActive = { pttActive },
            onSetUserPttState = { active ->
                setCalls += active
                pttActive = active
            },
            onToggleUserPttState = { toggleCalls++ },
        )
        val repeat2 = router.onKeyEvent(
            keyCode = HardwarePttBinding.KEYCODE_VOLUME_UP,
            action = HardwareKeyAction.DOWN,
            repeatCount = 5,
            context = holdContext,
            isPttActive = { pttActive },
            onSetUserPttState = { active ->
                setCalls += active
                pttActive = active
            },
            onToggleUserPttState = { toggleCalls++ },
        )
        assertTrue(repeat1.consumed)
        assertEquals(HardwarePttHapticCue.NONE, repeat1.hapticCue)
        assertTrue(repeat2.consumed)
        assertEquals(HardwarePttHapticCue.NONE, repeat2.hapticCue)
        assertEquals(listOf(true), setCalls)

        // Toggle mode repeats
        val toggleContext = holdContext.copy(pttToggleMode = true)
        val toggleRepeat = router.onKeyEvent(
            keyCode = HardwarePttBinding.KEYCODE_VOLUME_UP,
            action = HardwareKeyAction.DOWN,
            repeatCount = 2,
            context = toggleContext,
            isPttActive = { pttActive },
            onSetUserPttState = { setCalls += it },
            onToggleUserPttState = {
                toggleCalls++
                pttActive = !pttActive
            },
        )
        assertTrue(toggleRepeat.consumed)
        assertEquals(HardwarePttHapticCue.NONE, toggleRepeat.hapticCue)
        assertEquals(0, toggleCalls)
    }

    @Test
    fun toggleModeTogglesOnDownAndConsumesUpWithoutStateChange() {
        val router = HardwarePttKeyRouter()
        var pttActive = false
        var toggleCalls = 0
        val context = HardwarePttRoutingContext(
            binding = HardwarePttBinding.HEADSET_HOOK,
            spatialVoiceConnected = true,
            pttEnabled = true,
            pttToggleMode = true,
        )

        val firstDown = router.onKeyEvent(
            keyCode = HardwarePttBinding.KEYCODE_HEADSETHOOK,
            action = HardwareKeyAction.DOWN,
            repeatCount = 0,
            context = context,
            isPttActive = { pttActive },
            onSetUserPttState = { pttActive = it },
            onToggleUserPttState = {
                toggleCalls++
                pttActive = !pttActive
            },
        )
        assertTrue(firstDown.consumed)
        assertEquals(HardwarePttHapticCue.MIC_OPEN, firstDown.hapticCue)
        assertTrue(pttActive)
        assertFalse(router.isHoldingKey)
        assertEquals(1, toggleCalls)

        val firstUp = router.onKeyEvent(
            keyCode = HardwarePttBinding.KEYCODE_HEADSETHOOK,
            action = HardwareKeyAction.UP,
            repeatCount = 0,
            context = context,
            isPttActive = { pttActive },
            onSetUserPttState = { pttActive = it },
            onToggleUserPttState = {
                toggleCalls++
                pttActive = !pttActive
            },
        )
        assertTrue(firstUp.consumed)
        assertEquals(HardwarePttHapticCue.NONE, firstUp.hapticCue)
        assertTrue(pttActive)
        assertEquals(1, toggleCalls)

        val secondDown = router.onKeyEvent(
            keyCode = HardwarePttBinding.KEYCODE_HEADSETHOOK,
            action = HardwareKeyAction.DOWN,
            repeatCount = 0,
            context = context,
            isPttActive = { pttActive },
            onSetUserPttState = { pttActive = it },
            onToggleUserPttState = {
                toggleCalls++
                pttActive = !pttActive
            },
        )
        assertTrue(secondDown.consumed)
        assertEquals(HardwarePttHapticCue.MIC_CLOSE, secondDown.hapticCue)
        assertFalse(pttActive)
        assertEquals(2, toggleCalls)
    }

    @Test
    fun disconnectedUnboundDisabledOrModalUiPassesThroughToAndroid() {
        val router = HardwarePttKeyRouter()
        var setCalled = false
        var toggleCalled = false

        val scenarios = listOf(
            // Disconnected from spatial voice
            HardwarePttRoutingContext(
                binding = HardwarePttBinding.VOLUME_DOWN,
                spatialVoiceConnected = false,
                pttEnabled = true,
            ) to HardwarePttBinding.KEYCODE_VOLUME_DOWN,
            // Binding is OFF
            HardwarePttRoutingContext(
                binding = HardwarePttBinding.OFF,
                spatialVoiceConnected = true,
                pttEnabled = true,
            ) to HardwarePttBinding.KEYCODE_VOLUME_DOWN,
            // Unbound other volume key stays free for system volume
            HardwarePttRoutingContext(
                binding = HardwarePttBinding.VOLUME_DOWN,
                spatialVoiceConnected = true,
                pttEnabled = true,
            ) to HardwarePttBinding.KEYCODE_VOLUME_UP,
            // PTT disabled (open-mic mode)
            HardwarePttRoutingContext(
                binding = HardwarePttBinding.VOLUME_DOWN,
                spatialVoiceConnected = true,
                pttEnabled = false,
            ) to HardwarePttBinding.KEYCODE_VOLUME_DOWN,
            // Modal dialog or text field active
            HardwarePttRoutingContext(
                binding = HardwarePttBinding.VOLUME_DOWN,
                spatialVoiceConnected = true,
                pttEnabled = true,
                suppressForUi = true,
            ) to HardwarePttBinding.KEYCODE_VOLUME_DOWN,
        )

        for ((ctx, keyCode) in scenarios) {
            val down = router.onKeyEvent(
                keyCode = keyCode,
                action = HardwareKeyAction.DOWN,
                repeatCount = 0,
                context = ctx,
                isPttActive = { false },
                onSetUserPttState = { setCalled = true },
                onToggleUserPttState = { toggleCalled = true },
            )
            val up = router.onKeyEvent(
                keyCode = keyCode,
                action = HardwareKeyAction.UP,
                repeatCount = 0,
                context = ctx,
                isPttActive = { false },
                onSetUserPttState = { setCalled = true },
                onToggleUserPttState = { toggleCalled = true },
            )
            assertFalse("Expected DOWN pass-through for $ctx", down.consumed)
            assertFalse("Expected UP pass-through for $ctx", up.consumed)
        }
        assertFalse(setCalled)
        assertFalse(toggleCalled)
    }

    @Test
    fun focusLossPauseAndDisconnectForceReleaseHeldPtt() {
        val router = HardwarePttKeyRouter()
        val worldInput = WorldInputController()
        var pttActive = false
        val setCalls = mutableListOf<Boolean>()
        val context = HardwarePttRoutingContext(
            binding = HardwarePttBinding.VOLUME_DOWN,
            spatialVoiceConnected = true,
            pttEnabled = true,
            pttToggleMode = false,
        )

        // Start hold via Volume Down
        val down = router.onKeyEvent(
            keyCode = HardwarePttBinding.KEYCODE_VOLUME_DOWN,
            action = HardwareKeyAction.DOWN,
            repeatCount = 0,
            context = context,
            isPttActive = { pttActive },
            onSetUserPttState = { active ->
                setCalls += active
                pttActive = active
            },
            onToggleUserPttState = {},
        )
        assertTrue(down.consumed)
        assertTrue(pttActive)
        assertTrue(router.isHoldingKey)

        // Losing window focus immediately calls setUserPttState(false)
        handleWindowFocusChanged(
            hasFocus = false,
            worldInput = worldInput,
            releaseHardwarePttHold = {
                val _ = router.releaseHold(
                    isHoldModePttActive = pttActive,
                    onSetUserPttState = { active ->
                        setCalls += active
                        pttActive = active
                    },
                )
            },
        )
        assertFalse(pttActive)
        assertFalse(router.isHoldingKey)
        assertEquals(listOf(true, false), setCalls)

        // Start another hold and verify onPause releases it too
        val downAgain = router.onKeyEvent(
            keyCode = HardwarePttBinding.KEYCODE_VOLUME_DOWN,
            action = HardwareKeyAction.DOWN,
            repeatCount = 0,
            context = context,
            isPttActive = { pttActive },
            onSetUserPttState = { active ->
                setCalls += active
                pttActive = active
            },
            onToggleUserPttState = {},
        )
        assertTrue(downAgain.consumed)
        assertTrue(pttActive)

        handleActivityPaused(
            worldInput = worldInput,
            releaseHardwarePttHold = {
                val _ = router.releaseHold(
                    isHoldModePttActive = pttActive,
                    onSetUserPttState = { active ->
                        setCalls += active
                        pttActive = active
                    },
                )
            },
        )
        assertFalse(pttActive)
        assertFalse(router.isHoldingKey)
        assertEquals(listOf(true, false, true, false), setCalls)

        // Releasing again when idle is a no-op
        val releasedWhenIdle = router.releaseHold(
            isHoldModePttActive = pttActive,
            onSetUserPttState = { setCalls += it },
        )
        assertFalse(releasedWhenIdle)
        assertEquals(listOf(true, false, true, false), setCalls)
    }

    @Test
    fun headsetHookHoldAndToggleWorkHeadlessAndHandleBluetoothActionUpOnly() {
        val router = HardwarePttKeyRouter()
        var pttActive = false
        val setCalls = mutableListOf<Boolean>()
        var toggleCalls = 0

        // Hold mode with HEADSET_HOOK
        val holdContext = HardwarePttRoutingContext(
            binding = HardwarePttBinding.HEADSET_HOOK,
            spatialVoiceConnected = true,
            pttEnabled = true,
            pttToggleMode = false,
            suppressForUi = false,
        )
        val down = router.onKeyEvent(
            keyCode = HardwarePttBinding.KEYCODE_HEADSETHOOK,
            action = HardwareKeyAction.DOWN,
            repeatCount = 0,
            context = holdContext,
            isPttActive = { pttActive },
            onSetUserPttState = { active ->
                setCalls += active
                pttActive = active
            },
            onToggleUserPttState = { toggleCalls++ },
        )
        assertTrue(down.consumed)
        assertTrue(pttActive)
        assertTrue(router.isHoldingKey)

        // Switching binding mid-hold still releases cleanly on matching UP
        val unboundContext = holdContext.copy(binding = HardwarePttBinding.OFF)
        val upAfterUnbind = router.onKeyEvent(
            keyCode = HardwarePttBinding.KEYCODE_HEADSETHOOK,
            action = HardwareKeyAction.UP,
            repeatCount = 0,
            context = unboundContext,
            isPttActive = { pttActive },
            onSetUserPttState = { active ->
                setCalls += active
                pttActive = active
            },
            onToggleUserPttState = { toggleCalls++ },
        )
        assertTrue(upAfterUnbind.consumed)
        assertFalse(pttActive)
        assertFalse(router.isHoldingKey)
        assertEquals(listOf(true, false), setCalls)

        // Toggle mode with Bluetooth ACTION_UP-only events (no preceding DOWN)
        val toggleContext = holdContext.copy(pttToggleMode = true)
        val btUpOpen = router.onKeyEvent(
            keyCode = HardwarePttBinding.KEYCODE_HEADSETHOOK,
            action = HardwareKeyAction.UP,
            repeatCount = 0,
            context = toggleContext,
            isPttActive = { pttActive },
            onSetUserPttState = { pttActive = it },
            onToggleUserPttState = {
                toggleCalls++
                pttActive = !pttActive
            },
        )
        assertTrue(btUpOpen.consumed)
        assertEquals(HardwarePttHapticCue.MIC_OPEN, btUpOpen.hapticCue)
        assertTrue(pttActive)
        assertEquals(1, toggleCalls)

        val btUpClose = router.onKeyEvent(
            keyCode = HardwarePttBinding.KEYCODE_HEADSETHOOK,
            action = HardwareKeyAction.UP,
            repeatCount = 0,
            context = toggleContext,
            isPttActive = { pttActive },
            onSetUserPttState = { pttActive = it },
            onToggleUserPttState = {
                toggleCalls++
                pttActive = !pttActive
            },
        )
        assertTrue(btUpClose.consumed)
        assertEquals(HardwarePttHapticCue.MIC_CLOSE, btUpClose.hapticCue)
        assertFalse(pttActive)
        assertEquals(2, toggleCalls)

        // Non-headset media keys (e.g. KEYCODE_MEDIA_PLAY_PAUSE = 85) pass through untouched
        val playPauseResult = router.onKeyEvent(
            keyCode = 85,
            action = HardwareKeyAction.DOWN,
            repeatCount = 0,
            context = toggleContext,
            isPttActive = { pttActive },
            onSetUserPttState = { pttActive = it },
            onToggleUserPttState = {
                toggleCalls++
                pttActive = !pttActive
            },
        )
        assertFalse(playPauseResult.consumed)
        assertEquals(2, toggleCalls)
    }

    @Test
    fun toggleModePreservesToggleDownTrackingAcrossPauseAndFocusLossUntilDisconnectOrBindingChange() {
        val router = HardwarePttKeyRouter()
        val worldInput = WorldInputController()
        var pttActive = true
        var toggleCalls = 0
        val context = HardwarePttRoutingContext(
            binding = HardwarePttBinding.HEADSET_HOOK,
            spatialVoiceConnected = true,
            pttEnabled = true,
            pttToggleMode = true,
        )

        // User taps HEADSET_HOOK DOWN in toggle mode to close the microphone.
        val closeDown = router.onKeyEvent(
            keyCode = HardwarePttBinding.KEYCODE_HEADSETHOOK,
            action = HardwareKeyAction.DOWN,
            repeatCount = 0,
            context = context,
            isPttActive = { pttActive },
            onSetUserPttState = { pttActive = it },
            onToggleUserPttState = {
                toggleCalls++
                pttActive = !pttActive
            },
        )
        assertTrue(closeDown.consumed)
        assertEquals(HardwarePttHapticCue.MIC_CLOSE, closeDown.hapticCue)
        assertFalse(pttActive)
        assertEquals(1, toggleCalls)

        // Screen locks / Activity pauses and loses window focus before ACTION_UP arrives.
        handleActivityPaused(
            worldInput = worldInput,
            releaseHardwarePttHold = {
                val _ = router.releaseHold(
                    isHoldModePttActive = false,
                    onSetUserPttState = { pttActive = it },
                )
            },
        )
        handleWindowFocusChanged(
            hasFocus = false,
            worldInput = worldInput,
            releaseHardwarePttHold = {
                val _ = router.releaseHold(
                    isHoldModePttActive = false,
                    onSetUserPttState = { pttActive = it },
                )
            },
        )

        // Matching ACTION_UP is consumed without toggling the microphone back open.
        val matchingUp = router.onKeyEvent(
            keyCode = HardwarePttBinding.KEYCODE_HEADSETHOOK,
            action = HardwareKeyAction.UP,
            repeatCount = 0,
            context = context,
            isPttActive = { pttActive },
            onSetUserPttState = { pttActive = it },
            onToggleUserPttState = {
                toggleCalls++
                pttActive = !pttActive
            },
        )
        assertTrue(matchingUp.consumed)
        assertEquals(HardwarePttHapticCue.NONE, matchingUp.hapticCue)
        assertFalse(pttActive)
        assertEquals(1, toggleCalls)

        // On voice disconnect or binding change, clearToggleDownTracking = true resets tracking
        // so a subsequent UP-only Bluetooth tap toggles normally.
        val reopenDown = router.onKeyEvent(
            keyCode = HardwarePttBinding.KEYCODE_HEADSETHOOK,
            action = HardwareKeyAction.DOWN,
            repeatCount = 0,
            context = context,
            isPttActive = { pttActive },
            onSetUserPttState = { pttActive = it },
            onToggleUserPttState = {
                toggleCalls++
                pttActive = !pttActive
            },
        )
        assertTrue(reopenDown.consumed)
        assertTrue(pttActive)
        assertEquals(2, toggleCalls)

        val _ = router.releaseHold(
            isHoldModePttActive = false,
            clearToggleDownTracking = true,
            onSetUserPttState = { pttActive = it },
        )
        val btUpOnlyAfterReset = router.onKeyEvent(
            keyCode = HardwarePttBinding.KEYCODE_HEADSETHOOK,
            action = HardwareKeyAction.UP,
            repeatCount = 0,
            context = context,
            isPttActive = { pttActive },
            onSetUserPttState = { pttActive = it },
            onToggleUserPttState = {
                toggleCalls++
                pttActive = !pttActive
            },
        )
        assertTrue(btUpOnlyAfterReset.consumed)
        assertEquals(HardwarePttHapticCue.MIC_CLOSE, btUpOnlyAfterReset.hapticCue)
        assertFalse(pttActive)
        assertEquals(3, toggleCalls)
    }
}

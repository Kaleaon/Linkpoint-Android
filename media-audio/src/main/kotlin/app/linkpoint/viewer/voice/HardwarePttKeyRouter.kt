package app.linkpoint.viewer.voice

import android.content.Context
import android.content.Intent
import android.view.KeyEvent
import android.view.View
import androidx.core.content.IntentCompat
import app.linkpoint.core.voice.VoiceController
import app.linkpoint.core.voice.VoiceSessionState
import app.linkpoint.viewer.mediaaudio.MediaAudioHostBridge
import app.linkpoint.viewer.ui.components.UiInteractionSound

/*
 * User-configurable hardware key binding for spatial voice Push-to-Talk.
 *
 * Only a single key can be bound at a time (defaulting to [OFF]) so the resident always
 * retains at least one unbound hardware volume button for system media/voice volume.
 */
/** Platform-independent hardware key action for [HardwarePttKeyRouter]. */
enum class HardwareKeyAction {
    DOWN,
    UP,
}

/** Distinct short haptic cue to emit when hardware PTT opens or closes the microphone. */
enum class HardwarePttHapticCue {
    NONE,
    MIC_OPEN,
    MIC_CLOSE,
}

/** Outcome of routing a single hardware key event through [HardwarePttKeyRouter]. */
data class HardwarePttKeyResult(
    val consumed: Boolean,
    val hapticCue: HardwarePttHapticCue = HardwarePttHapticCue.NONE,
)

/**
 * Snapshot of voice and UI state evaluated by [HardwarePttKeyRouter] when deciding whether
 * to intercept a hardware key event or let it pass through to Android.
 */
data class HardwarePttRoutingContext(
    val binding: HardwarePttBinding,
    val spatialVoiceConnected: Boolean,
    val pttEnabled: Boolean = true,
    val pttToggleMode: Boolean = false,
    val suppressForUi: Boolean = false,
)

/**
 * Pure-logic state machine mapping bound hardware key-down / key-up events to
 * [VoiceController.setUserPttState] (hold mode) or [VoiceController.toggleUserPttState]
 * (toggle mode).
 *
 * Guardrails:
 * - Never consumes both volume keys simultaneously (enforced by single-value [HardwarePttBinding]).
 * - Ignores key-down repeats (`repeatCount > 0`) while still consuming them so the system volume
 *   slider does not appear during a long hold.
 * - Passes through all events when unbound, disconnected from spatial voice, PTT is disabled, or
 *   a modal dialog / text input requires volume/media input.
 * - Tracks any active hardware hold so key-up, pause, focus loss, or voice disconnect always
 *   releases the mic cleanly.
 */
class HardwarePttKeyRouter {
    private val lock = Any()
    private var heldKeyCode: Int? = null
    private var sawToggleDownKeyCode: Int? = null

    /** Whether a bound hardware key is currently holding Push-to-Talk open. */
    val isHoldingKey: Boolean
        get() = synchronized(lock) { heldKeyCode != null }

    /**
     * Routes a single hardware key event.
     *
     * @param keyCode Android `KeyEvent.keyCode` value.
     * @param action [HardwareKeyAction.DOWN] or [HardwareKeyAction.UP].
     * @param repeatCount Android `KeyEvent.repeatCount` (`> 0` for auto-repeated holds).
     * @param context Current binding, voice connection, PTT mode, and UI suppression state.
     * @param isPttActive Reads whether `VoiceController.pttActive` is currently transmitting.
     * @param onSetUserPttState Invokes `VoiceController.setUserPttState`.
     * @param onToggleUserPttState Invokes `VoiceController.toggleUserPttState`.
     */
    fun onKeyEvent(
        keyCode: Int,
        action: HardwareKeyAction,
        repeatCount: Int = 0,
        context: HardwarePttRoutingContext,
        isPttActive: () -> Boolean,
        onSetUserPttState: (Boolean) -> Unit,
        onToggleUserPttState: () -> Unit,
    ): HardwarePttKeyResult {
        // Always complete an in-flight hold release on matching key-up even if focus/modal/voice
        // changed mid-hold, preventing a stuck mic or leaked key-up event.
        if (action == HardwareKeyAction.UP) {
            val releasedHeldKey = synchronized(lock) {
                if (heldKeyCode == keyCode) {
                    heldKeyCode = null
                    true
                } else {
                    false
                }
            }
            if (releasedHeldKey) {
                val wasActive = isPttActive()
                onSetUserPttState(false)
                val cue = if (wasActive && !isPttActive()) {
                    HardwarePttHapticCue.MIC_CLOSE
                } else {
                    HardwarePttHapticCue.NONE
                }
                return HardwarePttKeyResult(consumed = true, hapticCue = cue)
            }
        }

        val boundKeyCode = context.binding.androidKeyCode
        if (context.binding == HardwarePttBinding.OFF || keyCode != boundKeyCode) {
            return HardwarePttKeyResult(consumed = false)
        }
        if (!context.spatialVoiceConnected || !context.pttEnabled || context.suppressForUi) {
            return HardwarePttKeyResult(consumed = false)
        }

        return when (action) {
            HardwareKeyAction.DOWN -> {
                if (repeatCount > 0) {
                    // Consume auto-repeats to keep the system volume slider hidden without
                    // re-triggering PTT transitions or spamming haptic feedback.
                    HardwarePttKeyResult(consumed = true, hapticCue = HardwarePttHapticCue.NONE)
                } else if (context.pttToggleMode) {
                    synchronized(lock) {
                        sawToggleDownKeyCode = keyCode
                    }
                    val wasActive = isPttActive()
                    onToggleUserPttState()
                    val nowActive = isPttActive()
                    val cue = when {
                        !wasActive && nowActive -> HardwarePttHapticCue.MIC_OPEN
                        wasActive && !nowActive -> HardwarePttHapticCue.MIC_CLOSE
                        else -> HardwarePttHapticCue.NONE
                    }
                    HardwarePttKeyResult(consumed = true, hapticCue = cue)
                } else {
                    synchronized(lock) {
                        heldKeyCode = keyCode
                        sawToggleDownKeyCode = null
                    }
                    val wasActive = isPttActive()
                    onSetUserPttState(true)
                    val nowActive = isPttActive()
                    val cue = if (!wasActive && nowActive) {
                        HardwarePttHapticCue.MIC_OPEN
                    } else {
                        HardwarePttHapticCue.NONE
                    }
                    HardwarePttKeyResult(consumed = true, hapticCue = cue)
                }
            }

            HardwareKeyAction.UP -> {
                if (context.pttToggleMode) {
                    val hadMatchingDown = synchronized(lock) {
                        if (sawToggleDownKeyCode == keyCode) {
                            sawToggleDownKeyCode = null
                            true
                        } else {
                            false
                        }
                    }
                    if (!hadMatchingDown && keyCode == HardwarePttBinding.KEYCODE_HEADSETHOOK) {
                        // Some Bluetooth headsets deliver only ACTION_UP for KEYCODE_HEADSETHOOK.
                        val wasActive = isPttActive()
                        onToggleUserPttState()
                        val nowActive = isPttActive()
                        val cue = when {
                            !wasActive && nowActive -> HardwarePttHapticCue.MIC_OPEN
                            wasActive && !nowActive -> HardwarePttHapticCue.MIC_CLOSE
                            else -> HardwarePttHapticCue.NONE
                        }
                        HardwarePttKeyResult(consumed = true, hapticCue = cue)
                    } else {
                        HardwarePttKeyResult(consumed = true, hapticCue = HardwarePttHapticCue.NONE)
                    }
                } else {
                    // Consume the matching bound key-up after a focus-loss release
                    // so Android does not trigger volume UI on release.
                    HardwarePttKeyResult(consumed = true, hapticCue = HardwarePttHapticCue.NONE)
                }
            }
        }
    }

    /**
     * Force-releases an active hold-to-talk transmission on Activity pause, window focus loss,
     * voice disconnect, or binding change. Returns `true` if `onSetUserPttState(false)` was called.
     *
     * By default, [sawToggleDownKeyCode] is preserved across Activity pause and window focus loss
     * so a matching `ACTION_UP` arriving after pause/focus loss in toggle mode is consumed without
     * looking like an UP-only Bluetooth tap that reopens the microphone. Pass
     * [clearToggleDownTracking] = `true` on voice disconnect or binding changes.
     */
    fun releaseHold(
        isHoldModePttActive: Boolean = false,
        clearToggleDownTracking: Boolean = false,
        onSetUserPttState: (Boolean) -> Unit,
    ): Boolean {
        val wasHeld = synchronized(lock) {
            val hadHeld = heldKeyCode != null
            heldKeyCode = null
            if (clearToggleDownTracking) {
                sawToggleDownKeyCode = null
            }
            hadHeld
        }
        if (wasHeld || isHoldModePttActive) {
            onSetUserPttState(false)
            return true
        }
        return false
    }
}

/**
 * Activity-level helper bridging an Android [KeyEvent] to [HardwarePttKeyRouter],
 * [VoiceController], distinct short haptic feedback via [MediaAudioHostBridge],
 * and semantic UI interaction audio via [performUiAudio].
 */
fun dispatchHardwarePttKeyEvent(
    event: KeyEvent,
    router: HardwarePttKeyRouter,
    binding: HardwarePttBinding,
    voice: VoiceController,
    suppressForUi: Boolean,
    hapticView: View?,
    hapticsEnabled: Boolean,
    performUiAudio: (UiInteractionSound) -> Unit = {},
): Boolean {
    val action = when (event.action) {
        KeyEvent.ACTION_DOWN -> HardwareKeyAction.DOWN
        KeyEvent.ACTION_UP -> HardwareKeyAction.UP
        else -> return false
    }
    val context = HardwarePttRoutingContext(
        binding = binding,
        spatialVoiceConnected = voice.state.value == VoiceSessionState.CONNECTED &&
            voice.isSpatialChannel.value,
        pttEnabled = voice.pttEnabled.value,
        pttToggleMode = voice.pttToggleMode.value,
        suppressForUi = suppressForUi,
    )
    val result = router.onKeyEvent(
        keyCode = event.keyCode,
        action = action,
        repeatCount = event.repeatCount,
        context = context,
        isPttActive = { voice.pttActive.value },
        onSetUserPttState = voice::setUserPttState,
        onToggleUserPttState = voice::toggleUserPttState,
    )
    when (result.hapticCue) {
        HardwarePttHapticCue.MIC_OPEN -> {
            MediaAudioHostBridge.performPttHaptic(
                view = hapticView,
                isMicOpen = true,
                enabled = hapticsEnabled,
            )
            performUiAudio(UiInteractionSound.TOGGLE_ON)
        }

        HardwarePttHapticCue.MIC_CLOSE -> {
            MediaAudioHostBridge.performPttHaptic(
                view = hapticView,
                isMicOpen = false,
                enabled = hapticsEnabled,
            )
            performUiAudio(UiInteractionSound.TOGGLE_OFF)
        }

        HardwarePttHapticCue.NONE -> Unit
    }
    return result.consumed
}

/**
 * Headless helper bridging an Android [Intent.ACTION_MEDIA_BUTTON] intent (e.g. from a background
 * Media3 [androidx.media3.session.MediaSession.Callback.onMediaButtonEvent]) to
 * [HardwarePttKeyRouter] and [VoiceController] without requiring a foreground [View].
 *
 * Only routes [KeyEvent.KEYCODE_HEADSETHOOK]; all other media button key codes pass through
 * unchanged so parcel audio transport controls keep working.
 */
fun dispatchHardwarePttMediaButtonEvent(
    mediaButtonIntent: Intent?,
    router: HardwarePttKeyRouter,
    binding: HardwarePttBinding,
    voice: VoiceController,
    context: Context? = null,
    hapticsEnabled: Boolean = false,
    performUiAudio: (UiInteractionSound) -> Unit = {},
): Boolean {
    if (mediaButtonIntent == null || mediaButtonIntent.action != Intent.ACTION_MEDIA_BUTTON) {
        return false
    }
    val event = IntentCompat.getParcelableExtra(
        mediaButtonIntent,
        Intent.EXTRA_KEY_EVENT,
        KeyEvent::class.java,
    ) ?: return false
    if (event.keyCode != KeyEvent.KEYCODE_HEADSETHOOK) {
        return false
    }
    val action = when (event.action) {
        KeyEvent.ACTION_DOWN -> HardwareKeyAction.DOWN
        KeyEvent.ACTION_UP -> HardwareKeyAction.UP
        else -> return false
    }
    val routingContext = HardwarePttRoutingContext(
        binding = binding,
        spatialVoiceConnected = voice.state.value == VoiceSessionState.CONNECTED &&
            voice.isSpatialChannel.value,
        pttEnabled = voice.pttEnabled.value,
        pttToggleMode = voice.pttToggleMode.value,
        suppressForUi = false,
    )
    val result = router.onKeyEvent(
        keyCode = event.keyCode,
        action = action,
        repeatCount = event.repeatCount,
        context = routingContext,
        isPttActive = { voice.pttActive.value },
        onSetUserPttState = voice::setUserPttState,
        onToggleUserPttState = voice::toggleUserPttState,
    )
    when (result.hapticCue) {
        HardwarePttHapticCue.MIC_OPEN -> {
            if (context != null) {
                MediaAudioHostBridge.performBackgroundPttHaptic(
                    context = context,
                    isMicOpen = true,
                    enabled = hapticsEnabled,
                )
            }
            performUiAudio(UiInteractionSound.TOGGLE_ON)
        }

        HardwarePttHapticCue.MIC_CLOSE -> {
            if (context != null) {
                MediaAudioHostBridge.performBackgroundPttHaptic(
                    context = context,
                    isMicOpen = false,
                    enabled = hapticsEnabled,
                )
            }
            performUiAudio(UiInteractionSound.TOGGLE_OFF)
        }

        HardwarePttHapticCue.NONE -> Unit
    }
    return result.consumed
}

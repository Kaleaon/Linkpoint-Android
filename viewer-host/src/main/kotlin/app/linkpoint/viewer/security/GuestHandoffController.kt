package app.linkpoint.viewer.security

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Session-scoped UI and policy state for biometric-locked Guest Handoff Mode.
 *
 * [active] is strictly in-memory for the active session so it survives configuration changes,
 * screen rotations, and background/foreground resumes, and resets cleanly on full logout.
 */
data class GuestHandoffState(
    val active: Boolean = false,
    val screenPinningEnabled: Boolean = false,
    val lockTaskActive: Boolean = false,
)

/** Outcome of attempting to enter Guest Handoff Mode. */
sealed interface GuestHandoffEntryResult {
    data object Entered : GuestHandoffEntryResult
    data class BlockedUnavailable(val capability: BiometricCapability) : GuestHandoffEntryResult
}

/**
 * Pure, JVM-testable controller coordinating Guest Handoff Mode activation, verified biometric
 * exit, optional Android screen-pinning (`startLockTask`) preference, and full-logout reset.
 */
class GuestHandoffController(
    initialScreenPinningEnabled: Boolean = false,
    private val persistScreenPinningEnabled: (Boolean) -> Unit = {},
    private val onActiveChanged: (Boolean) -> Unit = {},
) {
    private val _state = MutableStateFlow(
        GuestHandoffState(
            active = false,
            screenPinningEnabled = initialScreenPinningEnabled,
            lockTaskActive = false,
        ),
    )
    val state: StateFlow<GuestHandoffState> = _state.asStateFlow()

    val isActive: Boolean
        get() = _state.value.active

    /**
     * Enters Guest Handoff Mode when the device has an enrolled biometric or device credential.
     * Fails closed with [GuestHandoffEntryResult.BlockedUnavailable] otherwise.
     */
    fun enter(capability: BiometricCapability): GuestHandoffEntryResult {
        when (val decision = BiometricGatePolicy.evaluateGuestHandoffEntry(capability)) {
            GateDecision.AllowDirectly -> {
                val wasActive = _state.value.active
                _state.update { it.copy(active = true) }
                if (!wasActive) {
                    onActiveChanged(true)
                }
                return GuestHandoffEntryResult.Entered
            }

            is GateDecision.FallbackUnavailable -> {
                return GuestHandoffEntryResult.BlockedUnavailable(decision.capability)
            }

            GateDecision.RequirePrompt,
            GateDecision.BlockedByGuestHandoff,
            -> {
                return GuestHandoffEntryResult.BlockedUnavailable(capability)
            }
        }
    }

    /**
     * Exits Guest Handoff Mode after biometric/device-credential verification has succeeded.
     * Callers must only invoke this inside the verified callback of
     * [BiometricGatePolicy.dispatchGuestHandoffExit].
     */
    fun exitVerified() {
        val wasActive = _state.value.active
        _state.update { it.copy(active = false, lockTaskActive = false) }
        if (wasActive) {
            onActiveChanged(false)
        }
    }

    /** Resets session-scoped Guest Handoff state on full logout. */
    fun resetOnLogout() {
        val wasActive = _state.value.active
        _state.update { it.copy(active = false, lockTaskActive = false) }
        if (wasActive) {
            onActiveChanged(false)
        }
    }

    /** Updates the optional Android screen-pinning (`startLockTask`) toggle. */
    fun setScreenPinningEnabled(enabled: Boolean) {
        if (_state.value.active) return
        persistScreenPinningEnabled(enabled)
        _state.update { it.copy(screenPinningEnabled = enabled) }
    }

    /** Records whether Android Lock Task mode is currently engaged on the host activity. */
    fun setLockTaskActive(active: Boolean) {
        _state.update { it.copy(lockTaskActive = active && it.active) }
    }
}

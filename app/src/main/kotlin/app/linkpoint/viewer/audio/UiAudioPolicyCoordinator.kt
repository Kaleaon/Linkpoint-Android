package app.linkpoint.viewer.audio

import android.content.Context

/**
 * Coordinates system audio policy checks ([SystemAudioPolicyGate]) and reference-counted
 * foreground UI chime focus leases ([AppAudioFocusCoordinator]) for [LocalUiSounds].
 *
 * Keeps interface chimes decoupled from 3D spatial audio and prevents self-ducking parcel music:
 * - Suppresses chimes when volume is muted/near-zero, the app is backgrounded, in-app voice or
 *   incoming call ringing is active, Android is in call/communication/ringtone mode, ringer mode
 *   is silent/vibrate, OS Do Not Disturb blocks alerts, or system sound effects are disabled
 *   (except explicit user-initiated UI sound previews, which bypass `SOUND_EFFECTS_ENABLED` only).
 * - Routes focus leases through [AppAudioFocusCoordinator], which co-mixes with parcel media when
 *   `isMediaFocusHeld` is true (keeping parcel music at 100% volume) and requests external
 *   `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` only when parcel media is idle.
 */
class UiAudioPolicyCoordinator internal constructor(
    private val policyGate: SystemAudioPolicyGate,
    private val audioFocusCoordinator: AppAudioFocusCoordinator,
    private val isAppInForeground: () -> Boolean,
    private val isVoiceActive: () -> Boolean,
) {
    constructor(
        context: Context,
        isAppInForeground: () -> Boolean,
        isVoiceActive: () -> Boolean,
        policyGate: SystemAudioPolicyGate = SystemAudioPolicyGate(context),
        audioFocusCoordinator: AppAudioFocusCoordinator = AppAudioFocusCoordinator(context),
    ) : this(
        policyGate = policyGate,
        audioFocusCoordinator = audioFocusCoordinator,
        isAppInForeground = isAppInForeground,
        isVoiceActive = isVoiceActive,
    )

    val isFocusHeld: Boolean
        get() = audioFocusCoordinator.isUiChimeFocusHeld

    val activeLeases: Int
        get() = audioFocusCoordinator.activeUiChimeLeases

    /**
     * Evaluates all in-app and Android OS policy gates for [effect] without acquiring audio focus.
     */
    fun canPlay(
        effect: UiSoundEffect,
        volume: Float,
        userInitiated: Boolean = false,
    ): Boolean {
        val _ = effect
        if (volume <= MIN_VOLUME) return false
        if (!isAppInForeground()) return false
        if (isVoiceActive()) return false
        if (
            audioFocusCoordinator.isVoiceFocusActive ||
            audioFocusCoordinator.isRingtoneFocusActive ||
            audioFocusCoordinator.isTonePreviewFocusActive
        ) {
            return false
        }
        return policyGate.allowsUiChime(respectSoundEffectsSetting = !userInitiated)
    }

    /**
     * Re-validates all policy gates and acquires a reference-counted UI chime focus lease through
     * [AppAudioFocusCoordinator].
     *
     * Returns `null` if any policy gate fails or focus is denied/preempted.
     * Callers must always release a non-null [FocusLease] via [releaseFocusLease] in a `finally` block.
     */
    fun acquireFocusLease(
        effect: UiSoundEffect,
        volume: Float,
        userInitiated: Boolean = false,
    ): FocusLease? {
        if (!canPlay(effect, volume, userInitiated)) return null
        val lease = audioFocusCoordinator.acquireUiChimeLease() ?: return null
        return FocusLease(lease)
    }

    /**
     * Releases a previously acquired [FocusLease]. Idempotent; abandons Android transient focus
     * only when the last active external lease for the current focus generation completes.
     */
    fun releaseFocusLease(lease: FocusLease) {
        audioFocusCoordinator.releaseUiChimeLease(lease.delegate)
    }

    /**
     * Immediately abandons any held UI chime transient focus when the app leaves the foreground
     * and invalidates outstanding leases so late `finally` releases do not double-abandon.
     */
    fun abandonFocusOnBackground() {
        audioFocusCoordinator.abandonUiChimeFocus()
    }

    /** Single-use reference-counted lease token returned by [acquireFocusLease]. */
    class FocusLease internal constructor(
        internal val delegate: AppAudioFocusCoordinator.UiChimeFocusLease,
    )

    companion object {
        const val MIN_VOLUME: Float = 0.001f
    }
}

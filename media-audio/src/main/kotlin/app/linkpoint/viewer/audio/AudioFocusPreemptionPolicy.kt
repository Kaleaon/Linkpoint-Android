package app.linkpoint.viewer.audio

import android.media.AudioManager

internal enum class TransientFocusLane(
    val notifyDisplacedSameLaneOwner: Boolean,
    val mediaFocusStateWhenActive: MediaFocusState,
) {
    RINGTONE(
        notifyDisplacedSameLaneOwner = false,
        mediaFocusStateWhenActive = MediaFocusState.DUCKED,
    ),
    MIC_CAPTURE(
        notifyDisplacedSameLaneOwner = true,
        mediaFocusStateWhenActive = MediaFocusState.PAUSED,
    ),
    DICTATION(
        notifyDisplacedSameLaneOwner = true,
        mediaFocusStateWhenActive = MediaFocusState.PAUSED,
    ),
    TONE_PREVIEW(
        notifyDisplacedSameLaneOwner = true,
        mediaFocusStateWhenActive = MediaFocusState.DUCKED,
    ),
    SPOKEN_READOUT(
        notifyDisplacedSameLaneOwner = true,
        mediaFocusStateWhenActive = MediaFocusState.DUCKED,
    ),
}

internal class TransientLaneState {
    var owner: Any? = null
    var listener: ((Int) -> Unit)? = null
    var onAudioBecomingNoisy: (() -> Unit)? = null
    var active: Boolean = false
    var transientlyLost: Boolean = false
    var generation: Long = 0L
    var requestToken: Long? = null
}

internal data class PreemptedTransientLane(
    val lane: TransientFocusLane,
    val token: Long? = null,
    val listener: ((Int) -> Unit)? = null,
)

internal data class PreemptedUiChime(
    val token: Long? = null,
    val stopCallback: (() -> Unit)? = null,
)

internal data class PreemptionEffects(
    val transientLanes: List<PreemptedTransientLane> = emptyList(),
    val uiChimeToken: Long? = null,
    val uiChimeStopCallback: (() -> Unit)? = null,
    val mediaToken: Long? = null,
)

internal fun AppAudioFocusCoordinator.requestBridgeTransientFocus(
    lane: TransientFocusLane,
    token: Long,
    onFocusChange: (Int) -> Unit,
): Int = when (lane) {
    TransientFocusLane.RINGTONE -> bridge.requestRingtoneFocus(token, onFocusChange)
    TransientFocusLane.MIC_CAPTURE -> bridge.requestMicCaptureFocus(token, onFocusChange)
    TransientFocusLane.DICTATION -> bridge.requestDictationFocus(token, onFocusChange)
    TransientFocusLane.TONE_PREVIEW -> bridge.requestTonePreviewFocus(token, onFocusChange)
    TransientFocusLane.SPOKEN_READOUT -> bridge.requestSpokenReadoutFocus(token, onFocusChange)
}

internal fun AppAudioFocusCoordinator.abandonBridgeTransientFocus(
    lane: TransientFocusLane,
    token: Long,
) {
    when (lane) {
        TransientFocusLane.RINGTONE -> bridge.abandonRingtoneFocus(token)
        TransientFocusLane.MIC_CAPTURE -> bridge.abandonMicCaptureFocus(token)
        TransientFocusLane.DICTATION -> bridge.abandonDictationFocus(token)
        TransientFocusLane.TONE_PREVIEW -> bridge.abandonTonePreviewFocus(token)
        TransientFocusLane.SPOKEN_READOUT -> bridge.abandonSpokenReadoutFocus(token)
    }
}

internal fun AppAudioFocusCoordinator.hasHigherThanMediaFocusLocked(): Boolean = voiceFocusActive ||
    telecomVoiceActive ||
    TransientFocusLane.entries.any { lane ->
        val state = laneStateLocked(lane)
        state.active || state.transientlyLost
    }

internal fun AppAudioFocusCoordinator.isExternalMediaFocusPausedLocked(): Boolean = mediaFocusHeld && externalMediaFocusState == MediaFocusState.PAUSED

internal fun AppAudioFocusCoordinator.higherThanMediaFocusStateLocked(): MediaFocusState = if (
    voiceFocusTransientlyLost ||
    telecomVoiceHeld ||
    TransientFocusLane.entries.any { lane ->
        val state = laneStateLocked(lane)
        state.transientlyLost || (state.active && lane.mediaFocusStateWhenActive == MediaFocusState.PAUSED)
    }
) {
    MediaFocusState.PAUSED
} else {
    MediaFocusState.DUCKED
}

internal fun AppAudioFocusCoordinator.hasActiveUnheldVoiceFocusLocked(): Boolean = (voiceFocusActive && !voiceFocusTransientlyLost) || (telecomVoiceActive && !telecomVoiceHeld)

internal fun AppAudioFocusCoordinator.isCoHostedDictationActiveLocked(): Boolean {
    val state = laneStateLocked(TransientFocusLane.DICTATION)
    return state.active && state.requestToken == null
}

internal fun AppAudioFocusCoordinator.hasHigherPriorityActiveTransientLaneLocked(lane: TransientFocusLane): Boolean {
    for (candidate in TransientFocusLane.entries) {
        if (candidate.ordinal >= lane.ordinal) break
        if (laneStateLocked(candidate).active) return true
    }
    return false
}

internal fun AppAudioFocusCoordinator.hasHigherPriorityActiveLaneLocked(lane: TransientFocusLane): Boolean = voiceFocusActive || telecomVoiceActive || hasHigherPriorityActiveTransientLaneLocked(lane)

internal fun AppAudioFocusCoordinator.anyMediaLaneWantedLocked(): Boolean = (!remoteCastingActive && (mediaWanted || overlayMediaLeaseCount > 0)) || worldAudioWanted

internal fun AppAudioFocusCoordinator.anyMediaLaneRecoverableLocked(): Boolean = (
    !remoteCastingActive && (
        (mediaWanted && !mediaLostPermanently) ||
            (overlayMediaLeaseCount > 0 && !overlayMediaLostPermanently)
        )
    ) || (worldAudioWanted && !worldAudioLostPermanently)

internal fun AppAudioFocusCoordinator.effectiveParcelMediaStateLocked(targetState: MediaFocusState): MediaFocusState = if (overlayMediaLeaseCount > 0) MediaFocusState.PAUSED else targetState

internal fun AppAudioFocusCoordinator.setActiveMediaLanesStateLocked(
    targetState: MediaFocusState,
    markPermanentLoss: Boolean = false,
) {
    if (!remoteCastingActive) {
        if (overlayMediaLeaseCount > 0) {
            if (markPermanentLoss) {
                overlayMediaLostPermanently = true
                _overlayMediaFocusState.value = MediaFocusState.PAUSED
            } else if (!overlayMediaLostPermanently) {
                _overlayMediaFocusState.value = targetState
            }
        }
        if (mediaWanted) {
            if (markPermanentLoss) {
                mediaLostPermanently = true
                _mediaFocusState.value = MediaFocusState.PAUSED
            } else if (!mediaLostPermanently) {
                _mediaFocusState.value = effectiveParcelMediaStateLocked(targetState)
            }
        }
    }
    if (worldAudioWanted) {
        if (markPermanentLoss) {
            worldAudioLostPermanently = true
            _worldAudioFocusState.value = MediaFocusState.PAUSED
        } else if (!worldAudioLostPermanently) {
            _worldAudioFocusState.value = targetState
        }
    }
}

internal fun AppAudioFocusCoordinator.preemptMediaLocked(targetState: MediaFocusState): Long? {
    val token = if (mediaFocusHeld) mediaFocusRequestToken else null
    if (mediaFocusHeld) {
        mediaFocusHeld = false
        mediaFocusRequestToken = null
        externalMediaFocusState = MediaFocusState.GAINED
        mediaFocusGeneration++
    }
    setActiveMediaLanesStateLocked(targetState)
    return token
}

internal fun AppAudioFocusCoordinator.preemptTransientLaneLocked(
    lane: TransientFocusLane,
    onlyIfTransientlyLost: Boolean = false,
): PreemptedTransientLane? {
    val state = laneStateLocked(lane)
    val shouldAbandon = if (onlyIfTransientlyLost) {
        state.transientlyLost
    } else {
        state.active || state.transientlyLost || state.owner != null
    }
    if (!shouldAbandon) return null
    val token = state.requestToken
    val listener = if (state.active) state.listener else null
    state.active = false
    state.transientlyLost = false
    state.owner = null
    state.listener = null
    state.onAudioBecomingNoisy = null
    state.requestToken = null
    state.generation++
    return PreemptedTransientLane(lane = lane, token = token, listener = listener)
}

internal fun AppAudioFocusCoordinator.collectParkedTransientTokensLocked(): List<Pair<TransientFocusLane, Long>> = buildList {
    for (lane in TransientFocusLane.entries) {
        val state = laneStateLocked(lane)
        if (state.transientlyLost && !state.active && state.owner == null) {
            val token = state.requestToken
            state.transientlyLost = false
            state.requestToken = null
            state.generation++
            if (token != null) {
                add(lane to token)
            }
        }
    }
}

internal fun AppAudioFocusCoordinator.abandonTransientTokens(tokens: List<Pair<TransientFocusLane, Long>>) {
    for ((lane, token) in tokens) {
        val _ = runCatching { abandonBridgeTransientFocus(lane, token) }
    }
}

internal fun AppAudioFocusCoordinator.preemptUiChimeLocked(stopLeaseFreeInteractions: Boolean = true): PreemptedUiChime {
    val hadActiveLease = uiChimeExternalFocusHeld || activeUiChimeLeaseCount > 0
    val token = if (uiChimeExternalFocusHeld) uiChimeFocusRequestToken else null
    if (hadActiveLease) {
        uiChimeExternalFocusHeld = false
        activeUiChimeLeaseCount = 0
        uiChimeFocusRequestToken = null
    }
    uiChimeFocusGeneration++
    return PreemptedUiChime(
        token = token,
        // Short interaction cues intentionally do not acquire chime focus leases.
        // Higher-priority preemption and external media loss must also stop them
        // and invalidate their queued work unless a caller opts out.
        stopCallback = if (hadActiveLease || stopLeaseFreeInteractions) uiChimeStopCallback else null,
    )
}

internal fun AppAudioFocusCoordinator.preemptLowerLanesForVoiceLocked(): PreemptionEffects {
    val mediaToken = preemptMediaLocked(MediaFocusState.DUCKED)
    val preemptedTransientLanes = TransientFocusLane.entries.mapNotNull { lane ->
        preemptTransientLaneLocked(lane)
    }
    val preemptedUiChime = preemptUiChimeLocked()
    return PreemptionEffects(
        transientLanes = preemptedTransientLanes,
        uiChimeToken = preemptedUiChime.token,
        uiChimeStopCallback = preemptedUiChime.stopCallback,
        mediaToken = mediaToken,
    )
}

internal fun AppAudioFocusCoordinator.dispatchPreemptionEffects(effects: PreemptionEffects) {
    for (preempted in effects.transientLanes) {
        preempted.listener?.invoke(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
    }
    effects.uiChimeStopCallback?.invoke()
    for (preempted in effects.transientLanes) {
        val token = preempted.token
        if (token != null) {
            val _ = runCatching { abandonBridgeTransientFocus(preempted.lane, token) }
        }
    }
    if (effects.uiChimeToken != null) {
        val _ = runCatching { bridge.abandonUiChimeFocus(effects.uiChimeToken) }
    }
    if (effects.mediaToken != null) {
        val _ = runCatching { bridge.abandonMediaFocus(effects.mediaToken) }
    }
    syncNoisyReceiver()
}

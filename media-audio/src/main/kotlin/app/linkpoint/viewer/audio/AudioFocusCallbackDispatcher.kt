package app.linkpoint.viewer.audio

import android.media.AudioManager

internal fun AppAudioFocusCoordinator.wantsNoisyReceiverLocked(): Boolean = (!remoteCastingActive && overlayMediaLeaseCount > 0) ||
    worldAudioWanted ||
    laneStateLocked(TransientFocusLane.TONE_PREVIEW).active ||
    uiChimeExternalFocusHeld ||
    activeUiChimeLeaseCount > 0

internal fun AppAudioFocusCoordinator.syncNoisyReceiver() {
    synchronized(noisyReceiverSyncLock) {
        val shouldBeRegistered = synchronized(lock) { wantsNoisyReceiverLocked() }
        if (shouldBeRegistered == noisyReceiverRegistered) return
        if (shouldBeRegistered) {
            noisyReceiverRegistered = true
            val registered = runCatching {
                bridge.registerAudioBecomingNoisyReceiver { onAudioBecomingNoisy() }
            }.isSuccess
            if (!registered) {
                noisyReceiverRegistered = false
            }
        } else {
            noisyReceiverRegistered = false
            val _ = runCatching { bridge.unregisterAudioBecomingNoisyReceiver() }
        }
    }
}

internal fun AppAudioFocusCoordinator.onAudioBecomingNoisy() {
    val tonePreviewNoisyCallback: (() -> Unit)?
    val uiChimeNoisyStopCallback: (() -> Unit)?
    val uiChimeTokenToAbandon: Long?
    val shouldPauseMediaOrOverlay: Boolean
    synchronized(lock) {
        val toneState = laneStateLocked(TransientFocusLane.TONE_PREVIEW)
        tonePreviewNoisyCallback = if (toneState.active) toneState.onAudioBecomingNoisy else null
        val hadActiveUiChime = uiChimeExternalFocusHeld || activeUiChimeLeaseCount > 0
        if (hadActiveUiChime) {
            uiChimeTokenToAbandon = if (uiChimeExternalFocusHeld) uiChimeFocusRequestToken else null
            uiChimeExternalFocusHeld = false
            activeUiChimeLeaseCount = 0
            uiChimeFocusRequestToken = null
            uiChimeFocusGeneration++
        } else {
            uiChimeTokenToAbandon = null
        }
        // Short interaction cues intentionally do not acquire chime focus leases;
        // still stop active or queued cues on headphone disconnect.
        uiChimeNoisyStopCallback = uiChimeStopCallback
        shouldPauseMediaOrOverlay = anyMediaLaneWantedLocked()
    }
    if (shouldPauseMediaOrOverlay) {
        onOverlayMediaAudioBecomingNoisy()
    }
    tonePreviewNoisyCallback?.invoke()
    if (uiChimeTokenToAbandon != null) {
        val _ = runCatching { bridge.abandonUiChimeFocus(uiChimeTokenToAbandon) }
    }
    uiChimeNoisyStopCallback?.invoke()
    syncNoisyReceiver()
}

internal fun AppAudioFocusCoordinator.requestMediaFocusIfIdle(): MediaFocusState {
    val gen: Long
    var uiChimeTokenToAbandon: Long? = null
    var migratedUiChimeGeneration: Long? = null
    synchronized(lock) {
        if (!anyMediaLaneRecoverableLocked()) return _mediaFocusState.value
        if (hasHigherThanMediaFocusLocked()) {
            setActiveMediaLanesStateLocked(higherThanMediaFocusStateLocked())
            return _mediaFocusState.value
        }
        if (mediaFocusHeld) return _mediaFocusState.value
        if (uiChimeExternalFocusHeld) {
            uiChimeTokenToAbandon = uiChimeFocusRequestToken
            migratedUiChimeGeneration = uiChimeFocusGeneration
            uiChimeExternalFocusHeld = false
            uiChimeFocusRequestToken = null
        }
        gen = ++mediaFocusGeneration
    }

    if (uiChimeTokenToAbandon != null) {
        val _ = runCatching { bridge.abandonUiChimeFocus(uiChimeTokenToAbandon) }
        syncNoisyReceiver()
    }

    val result = runCatching {
        bridge.requestMediaFocus(gen) { change -> onMediaFocusChange(gen, change) }
    }.getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)

    var abandonBecauseSuperseded = false
    var lateUiChimeTokenToAbandon: Long? = null
    var preemptedUiChime: PreemptedUiChime? = null
    val state = synchronized(lock) {
        if (gen != mediaFocusGeneration || !anyMediaLaneRecoverableLocked()) {
            abandonBecauseSuperseded = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            val migratedHere = migratedUiChimeGeneration != null && uiChimeFocusGeneration == migratedUiChimeGeneration
            if (!mediaFocusHeld && !uiChimeExternalFocusHeld && activeUiChimeLeaseCount > 0 && (migratedHere || !anyMediaLaneRecoverableLocked())) {
                preemptedUiChime = preemptUiChimeLocked(stopLeaseFreeInteractions = false)
            }
            _mediaFocusState.value
        } else if (hasHigherThanMediaFocusLocked()) {
            abandonBecauseSuperseded = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            mediaFocusHeld = false
            mediaFocusRequestToken = null
            externalMediaFocusState = MediaFocusState.GAINED
            setActiveMediaLanesStateLocked(higherThanMediaFocusStateLocked())
            if (activeUiChimeLeaseCount > 0 || uiChimeExternalFocusHeld) {
                preemptedUiChime = preemptUiChimeLocked(stopLeaseFreeInteractions = false)
            }
            _mediaFocusState.value
        } else if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            mediaFocusHeld = true
            mediaFocusRequestToken = gen
            externalMediaFocusState = MediaFocusState.GAINED
            if (uiChimeExternalFocusHeld) {
                lateUiChimeTokenToAbandon = uiChimeFocusRequestToken
                uiChimeExternalFocusHeld = false
                uiChimeFocusRequestToken = null
            }
            setActiveMediaLanesStateLocked(MediaFocusState.GAINED)
            _mediaFocusState.value
        } else {
            mediaFocusHeld = false
            mediaFocusRequestToken = null
            externalMediaFocusState = MediaFocusState.GAINED
            setActiveMediaLanesStateLocked(MediaFocusState.PAUSED)
            if (activeUiChimeLeaseCount > 0 && !uiChimeExternalFocusHeld) {
                preemptedUiChime = preemptUiChimeLocked(stopLeaseFreeInteractions = false)
            }
            _mediaFocusState.value
        }
    }

    if (abandonBecauseSuperseded) {
        val _ = runCatching { bridge.abandonMediaFocus(gen) }
    }
    if (lateUiChimeTokenToAbandon != null) {
        val _ = runCatching { bridge.abandonUiChimeFocus(lateUiChimeTokenToAbandon) }
    }
    preemptedUiChime?.let { preempted ->
        preempted.token?.let { token -> val _ = runCatching { bridge.abandonUiChimeFocus(token) } }
        syncNoisyReceiver()
        preempted.stopCallback?.invoke()
    }
    return state
}

internal fun AppAudioFocusCoordinator.onVoiceFocusChange(
    gen: Long,
    focusChange: Int,
) {
    val preemptedDictation: PreemptedTransientLane?
    val listener = synchronized(lock) {
        if (gen != voiceFocusGeneration || !voiceFocusActive) return
        preemptedDictation = when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                voiceFocusActive = false
                voiceFocusTransientlyLost = false
                val preempted = if (isCoHostedDictationActiveLocked()) {
                    preemptTransientLaneLocked(TransientFocusLane.DICTATION)
                } else {
                    null
                }
                setActiveMediaLanesStateLocked(MediaFocusState.PAUSED, markPermanentLoss = true)
                preempted
            }

            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                voiceFocusTransientlyLost = true
                val preempted = if (isCoHostedDictationActiveLocked()) {
                    preemptTransientLaneLocked(TransientFocusLane.DICTATION)
                } else {
                    null
                }
                setActiveMediaLanesStateLocked(MediaFocusState.PAUSED)
                preempted
            }

            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK,
            AudioManager.AUDIOFOCUS_GAIN,
            -> {
                voiceFocusTransientlyLost = false
                setActiveMediaLanesStateLocked(higherThanMediaFocusStateLocked())
                null
            }

            else -> null
        }
        voiceFocusListener
    }
    preemptedDictation?.listener?.invoke(focusChange)
    listener?.invoke(focusChange)
}

internal fun AppAudioFocusCoordinator.onTransientLaneFocusChange(
    lane: TransientFocusLane,
    gen: Long,
    focusChange: Int,
) {
    var tokenToAbandon: Long? = null
    var shouldRestoreMedia = false
    val listener = synchronized(lock) {
        val state = laneStateLocked(lane)
        if (gen != state.generation || (!state.active && !state.transientlyLost)) return
        val isParked = !state.active && state.transientlyLost && state.owner == null
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                state.active = false
                state.transientlyLost = false
                setActiveMediaLanesStateLocked(MediaFocusState.PAUSED, markPermanentLoss = true)
                if (isParked) {
                    tokenToAbandon = state.requestToken
                    state.listener = null
                    state.onAudioBecomingNoisy = null
                    state.requestToken = null
                    state.generation++
                }
            }

            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                state.active = false
                state.transientlyLost = true
                setActiveMediaLanesStateLocked(MediaFocusState.PAUSED)
            }

            AudioManager.AUDIOFOCUS_GAIN -> {
                if (state.transientlyLost) {
                    state.transientlyLost = false
                    if (isParked) {
                        tokenToAbandon = state.requestToken
                        state.listener = null
                        state.onAudioBecomingNoisy = null
                        state.requestToken = null
                        state.generation++
                        shouldRestoreMedia = anyMediaLaneRecoverableLocked() && !hasHigherThanMediaFocusLocked()
                    }
                }
            }
        }
        state.listener
    }
    if (tokenToAbandon != null) {
        val _ = runCatching { abandonBridgeTransientFocus(lane, tokenToAbandon) }
    }
    if (shouldRestoreMedia) {
        val _ = requestMediaFocusIfIdle()
    }
    syncNoisyReceiver()
    listener?.invoke(focusChange)
}

internal fun AppAudioFocusCoordinator.onUiChimeFocusChange(
    gen: Long,
    token: Long,
    focusChange: Int,
) {
    if (focusChange != AudioManager.AUDIOFOCUS_LOSS &&
        focusChange != AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
    ) {
        return
    }
    val tokenToAbandon: Long?
    val stopCallback: (() -> Unit)?
    synchronized(lock) {
        if (gen != uiChimeFocusGeneration ||
            !uiChimeExternalFocusHeld ||
            uiChimeFocusRequestToken != token
        ) {
            return
        }
        tokenToAbandon = uiChimeFocusRequestToken
        uiChimeExternalFocusHeld = false
        activeUiChimeLeaseCount = 0
        uiChimeFocusRequestToken = null
        uiChimeFocusGeneration++
        stopCallback = uiChimeStopCallback
    }
    if (tokenToAbandon != null) {
        val _ = runCatching { bridge.abandonUiChimeFocus(tokenToAbandon) }
    }
    syncNoisyReceiver()
    stopCallback?.invoke()
}

internal fun AppAudioFocusCoordinator.onMediaFocusChange(
    gen: Long,
    focusChange: Int,
) {
    var mediaTokenToAbandon: Long? = null
    var preemptedUiChime: PreemptedUiChime? = null
    synchronized(lock) {
        if (gen != mediaFocusGeneration || hasHigherThanMediaFocusLocked()) return
        when (focusChange) {
            AudioManager.AUDIOFOCUS_GAIN -> {
                mediaFocusHeld = true
                externalMediaFocusState = MediaFocusState.GAINED
                setActiveMediaLanesStateLocked(MediaFocusState.GAINED)
            }

            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                externalMediaFocusState = MediaFocusState.DUCKED
                setActiveMediaLanesStateLocked(MediaFocusState.DUCKED)
            }

            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                externalMediaFocusState = MediaFocusState.PAUSED
                _voiceOrRingtoneFocusRevision.value += 1L
                setActiveMediaLanesStateLocked(MediaFocusState.PAUSED)
                preemptedUiChime = preemptUiChimeLocked(stopLeaseFreeInteractions = true)
            }

            AudioManager.AUDIOFOCUS_LOSS -> {
                mediaTokenToAbandon = mediaFocusRequestToken ?: gen
                mediaFocusHeld = false
                mediaFocusRequestToken = null
                externalMediaFocusState = MediaFocusState.GAINED
                mediaFocusGeneration++
                _voiceOrRingtoneFocusRevision.value += 1L
                setActiveMediaLanesStateLocked(MediaFocusState.PAUSED, markPermanentLoss = true)
                preemptedUiChime = preemptUiChimeLocked(stopLeaseFreeInteractions = true)
            }
        }
    }
    if (mediaTokenToAbandon != null) {
        val _ = runCatching { bridge.abandonMediaFocus(mediaTokenToAbandon) }
    }
    val preempted = preemptedUiChime
    if (preempted != null) {
        if (preempted.token != null) {
            val _ = runCatching { bridge.abandonUiChimeFocus(preempted.token) }
        }
        syncNoisyReceiver()
        preempted.stopCallback?.invoke()
    }
}

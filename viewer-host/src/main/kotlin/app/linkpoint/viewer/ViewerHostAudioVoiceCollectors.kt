package app.linkpoint.viewer

import app.linkpoint.core.voice.IncomingVoiceCall
import app.linkpoint.core.voice.VoiceSessionState
import app.linkpoint.viewer.audio.ParcelMediaNotificationState
import app.linkpoint.viewer.audio.SleepTimerState
import app.linkpoint.viewer.voice.HardwarePttBinding
import app.linkpoint.viewer.voice.VoiceCallNotifications
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun ViewerHost.wireAudioAndVoiceCollectors() {
    // Synchronize incoming/outgoing calls, spatial voice sessions, and region teleports with
    // Jetpack Core-Telecom while keeping incoming call notifications aligned with Telecom state.
    scope.launch {
        val voiceCoreFlow = kotlinx.coroutines.flow.combine(
            session.voice.state,
            session.voice.voiceContinuityActive,
            session.voice.isSpatialChannel,
            session.voice.activeCallLabel,
        ) { vs, continuityActive, isSpatial, callLabel ->
            TelecomVoiceCoreSnapshot(
                voiceState = vs,
                voiceContinuityActive = continuityActive,
                isSpatialChannel = isSpatial,
                activeCallLabel = callLabel,
            )
        }
        val telecomIncomingFlow = kotlinx.coroutines.flow.combine(
            session.voice.incomingCall,
            session.doNotDisturb,
            notifyIncomingVoiceCalls,
            silencedIncomingCallId,
            vipFriendIds,
        ) { incoming, dnd, notifyCalls, silencedId, vips ->
            resolveTelecomIncomingCall(
                incoming = incoming,
                doNotDisturb = dnd,
                notifyIncomingVoiceCalls = notifyCalls,
                silencedCallId = silencedId,
                isVipCaller = isVipIncomingVoiceCall(incoming, vips),
            )
        }
        val headsetHookPttFlow = kotlinx.coroutines.flow.combine(
            session.voice.pttEnabled,
            voiceHardwarePttBinding,
        ) { pttEnabled, binding ->
            pttEnabled && binding == HardwarePttBinding.HEADSET_HOOK
        }
        kotlinx.coroutines.flow.combine(
            voiceCoreFlow,
            session.region,
            telecomIncomingFlow,
            headsetHookPttFlow,
        ) { core, region, telecomIncoming, headsetHookPtt ->
            TelecomSyncSnapshot(
                core = core,
                regionName = region?.name,
                incomingCall = telecomIncoming,
                headsetHookPttActive = headsetHookPtt,
            )
        }.collect { snap ->
            voiceTelecomCoordinator.syncVoiceSession(
                voiceState = snap.core.voiceState,
                voiceContinuityActive = snap.core.voiceContinuityActive,
                isSpatialChannel = snap.core.isSpatialChannel,
                activeCallLabel = snap.core.activeCallLabel,
                regionName = snap.regionName,
                incomingCall = snap.incomingCall,
                headsetHookPttActive = snap.headsetHookPttActive,
                privacyPolicy = currentNotificationPrivacyPolicy(),
            )
            if (snap.incomingCall == null && voiceTelecomCoordinator.hasActiveTelecomCall.value) {
                withContext(Dispatchers.Main) {
                    VoiceCallNotifications.syncWithTelecomState(
                        context = app,
                        telecomCallActive = true,
                        incomingCallPending = false,
                    )
                }
            }
        }
    }
    // Keep background headset-hook Media3 standby session synced with ViewerService's
    // microphone foreground service and release any held hardware PTT on voice disconnect,
    // PTT disable, or binding change even when MainActivity is backgrounded.
    scope.launch {
        kotlinx.coroutines.flow.combine(
            ViewerService.microphoneForegroundServiceActive,
            session.voice.state,
            session.voice.isSpatialChannel,
            session.voice.pttEnabled,
            voiceHardwarePttBinding,
        ) { micFgsActive, voiceState, isSpatial, pttEnabled, binding ->
            val spatialPttActive = voiceState == VoiceSessionState.CONNECTED &&
                isSpatial &&
                pttEnabled
            val hardwarePttActive = spatialPttActive && binding != HardwarePttBinding.OFF
            val standbyNeeded = micFgsActive &&
                spatialPttActive &&
                binding == HardwarePttBinding.HEADSET_HOOK
            hardwarePttActive to standbyNeeded
        }.collect { (hardwarePttActive, standbyNeeded) ->
            if (!hardwarePttActive) {
                releaseHardwarePttHold(clearToggleDownTracking = true)
            }
            backgroundHeadsetPttStandbyActive.value = standbyNeeded
        }
    }
    // Keep ViewerService notification, foreground type, active-call controls, and master mute
    // synchronized with live WebRTC voice (state, mute, call label), parcel media, and audio settings.
    scope.launch {
        val voiceSyncFlow = kotlinx.coroutines.flow.combine(
            session.voice.state,
            session.voice.voiceContinuityActive,
            session.voice.microphoneMuted,
            session.voice.activeCallLabel,
            voiceEngine.audioRoutingState,
        ) { vs, continuityActive, muted, callLabel, routing ->
            VoiceStateSync(
                voiceState = vs,
                voiceContinuityActive = continuityActive,
                microphoneMuted = muted,
                voiceSpeakerOn = routing.isSpeakerActive,
                activeCallLabel = callLabel,
            )
        }
        kotlinx.coroutines.flow.combine(
            voiceSyncFlow,
            parcelAudio.state,
            audioSettings,
        ) { voice, pa, audio ->
            VoiceServiceSyncSnapshot(
                voiceState = voice.voiceState,
                voiceContinuityActive = voice.voiceContinuityActive,
                microphoneMuted = voice.microphoneMuted,
                voiceSpeakerOn = voice.voiceSpeakerOn,
                activeCallLabel = voice.activeCallLabel,
                musicName = pa.music.name,
                mediaActive = pa.isAnyStreamActive,
                mediaContinuityActive = pa.mediaContinuityActive,
                nowPlayingBanner = pa.nowPlayingBanner,
                masterMuted = audio.masterMuted,
            )
        }.collect { snap ->
            bugReporter.recordBreadcrumb(
                "voice",
                "Voice=${snap.voiceState.name} Continuity=${snap.voiceContinuityActive} Muted=${snap.microphoneMuted} Speaker=${snap.voiceSpeakerOn} Music=${snap.musicName} MasterMuted=${snap.masterMuted}",
            )
            if (snap.voiceState == VoiceSessionState.CONNECTING || snap.voiceState == VoiceSessionState.CONNECTED) {
                soundController.cancelStereoPanTest()
                uiSounds.stop()
                notificationTonePreview.stop()
                inventorySoundPreview.stop()
                spokenReadout.onVoiceOrRingtoneBecameActive()
                documentAudioReader.onVoiceOrRingtoneBecameActive()
            }
            val telecomPromotionPending = backgroundTelecomPromotionPending
            val isVoiceLive = isLiveVoiceSession(
                voiceState = snap.voiceState,
                voiceContinuityActive = snap.voiceContinuityActive,
            )
            val voiceEndedAfterTelecomAccept = telecomPromotionPending &&
                backgroundTelecomPromotionAcceptCompleted &&
                !isVoiceLive
            if (voiceEndedAfterTelecomAccept) {
                clearBackgroundTelecomPromotion()
            }
            val effectiveSnap =
                if (
                    telecomPromotionPending &&
                    !voiceEndedAfterTelecomAccept &&
                    !isVoiceLive
                ) {
                    snap.copy(
                        voiceState = VoiceSessionState.CONNECTING,
                        activeCallLabel = snap.activeCallLabel ?: backgroundTelecomPromotionLabel,
                    )
                } else {
                    snap
                }
            val mediaActive = resolveForegroundServiceMediaActive(
                mediaActive = effectiveSnap.mediaActive,
                mediaContinuityActive = effectiveSnap.mediaContinuityActive,
            )
            val mediaPromotionPending = isBackgroundMediaPromotionActive()
            val mediaStoppedAfterPromotion = mediaPromotionPending &&
                backgroundMediaPromotionState().observedActive &&
                !mediaActive
            if (mediaStoppedAfterPromotion) {
                clearBackgroundMediaPromotion()
            }
            val allowMediaPromotion = mediaPromotionPending &&
                !mediaStoppedAfterPromotion &&
                mediaActive &&
                !appInForeground.value
            val sessionActive = isEffectiveSessionActive(
                connectionState = session.state.value,
                loginInProgress = loginUi.value is LoginUi.Working,
                autoReconnectActive = isAutoReconnectActive(),
                companionState = companionSessionManager.effectiveConnectionState(),
            )
            val syncJob = syncVoiceAndMediaForegroundService(
                snapshot = effectiveSnap,
                foregroundEligible = appInForeground.value,
                allowBackgroundMicrophonePromotion = telecomPromotionPending &&
                    !voiceEndedAfterTelecomAccept &&
                    !appInForeground.value,
                allowBackgroundMediaPromotion = allowMediaPromotion,
                startIfNotRunning = !sessionActive && mediaActive,
                clearIncomingCallRinging = telecomPromotionPending && !voiceEndedAfterTelecomAccept,
            )
            if (snap.voiceState == VoiceSessionState.CONNECTED) {
                syncJob?.join()
                clearBackgroundTelecomPromotion()
            }
            if (mediaPromotionPending && !mediaStoppedAfterPromotion && mediaActive) {
                backgroundMediaPromotionState().observedActive = true
                syncJob?.join()
                val instance = ViewerService.activeInstance
                val mediaPromoted = instance != null &&
                    (instance.currentFgsType and ViewerService.FGS_TYPE_MEDIA_PLAYBACK) != 0
                if (mediaPromoted || appInForeground.value) {
                    clearBackgroundMediaPromotion()
                }
            }
        }
    }
    // Keep parcel audio metadata location hiding synced with Privacy Shield and RLVa @showloc.
    val _ = scope.launch {
        kotlinx.coroutines.flow.combine(
            privacyShieldState,
            rlvaEnabled,
            session.rlvaRestrictions,
        ) { shield, rlvaOn, _ ->
            shield.effectiveHideLocation(
                rlvaHidesLocation = rlvaOn && !session.rlva.canShowLocation(),
            )
        }.collect { hideLoc ->
            parcelAudioHideLocation.value = hideLoc
        }
    }
    // Silently re-redact active background notification cards and summary when Privacy Shield activates.
    val _ = scope.launch {
        privacyShieldState
            .map { it.isActive }
            .distinctUntilChanged()
            .drop(1)
            .collect { active ->
                if (active) {
                    backgroundNotifications.onPrivacyShieldStateChanged(true)
                }
            }
    }
    // Silently refresh active voice, foreground service, and Telecom metadata when Privacy Shield
    // or RLVa @shownames / @showloc restrictions change.
    val _ = scope.launch {
        kotlinx.coroutines.flow.combine(
            privacyShieldState.map { it.isActive }.distinctUntilChanged(),
            rlvaEnabled,
            session.rlvaRestrictions,
        ) { shieldActive, rlvaOn, _ ->
            PrivacyShieldPolicy.resolveNotificationPrivacy(
                privacyShieldActive = shieldActive,
                canShowNames = !rlvaOn || session.rlva.canShowNames(),
                canShowLocation = !rlvaOn || session.rlva.canShowLocation(),
            )
        }.distinctUntilChanged()
            .drop(1)
            .collect { policy ->
                withContext(notificationIoDispatcher) {
                    VoiceCallNotifications.refreshActiveNotifications(
                        context = app,
                        hideNames = policy.hideNames,
                    )
                }
                syncForegroundService()
                voiceTelecomCoordinator.refreshPrivacyPolicy(policy)
            }
    }
    // Keep the lock-screen / Quick Settings MediaStyle notification synced with ParcelAudioPlayer
    // and any active bedtime wind-down countdown (quantized to whole-minute labels to avoid per-second notifies).
    scope.launch {
        val sleepTimerNotificationTextFlow = sleepTimer.state
            .map(::formatSleepTimerNotificationText)
            .distinctUntilChanged()
        val backgroundMutedFlow = parcelAudio.state
            .map { it.backgroundMuted }
            .distinctUntilChanged()
        kotlinx.coroutines.flow.combine(
            parcelAudio.mediaNotificationState,
            audioSettings,
            parcelAudioLocaleRefresh,
            sleepTimerNotificationTextFlow,
            backgroundMutedFlow,
        ) { mediaState, audio, _, sleepTimerRemainingText, backgroundMuted ->
            MediaNotificationSyncSnapshot(
                mediaState = mediaState,
                masterMuted = audio.masterMuted,
                backgroundMuted = backgroundMuted,
                sleepTimerRemainingText = sleepTimerRemainingText,
            )
        }.collect { snap ->
            withContext(Dispatchers.Main) {
                ViewerService.syncMediaNotification(
                    context = app,
                    mediaSession = if (snap.mediaState.active) snap.mediaState.mediaSession else null,
                    metadata = snap.mediaState.metadata,
                    isPlaying = snap.mediaState.isPlaying,
                    masterMuted = snap.masterMuted,
                    backgroundMuted = snap.backgroundMuted,
                    sleepTimerRemainingText = snap.sleepTimerRemainingText,
                )
            }
        }
    }
    // Route incoming WebRTC voice call alerts respecting Do Not Disturb, the Incoming Voice Calls
    // toggle, foreground/background state, OS audio policy readiness/updates, and foreground
    // Silence actions.
    scope.launch {
        incomingCallAlertSnapshots(
            incomingCall = session.voice.incomingCall,
            doNotDisturb = session.doNotDisturb,
            notifyIncomingVoiceCalls = notifyIncomingVoiceCalls,
            appInForeground = appInForeground,
            silencedIncomingCallId = silencedIncomingCallId,
            audioPolicyState = systemAudioPolicyGate.policyState,
            vipFriendIds = vipFriendIds,
            systemDndActive = systemAudioPolicyGate.isDoNotDisturbActive,
        ).collect { snap ->
            val incoming = snap.incoming
            if (incoming == null || (snap.silencedCallId != null && snap.silencedCallId != incoming.callId)) {
                if (silencedIncomingCallId.value != null) {
                    silencedIncomingCallId.value = null
                }
            }
            val vipChannelCanBypassDnd = if (snap.appInForeground && snap.isVipCaller && snap.systemDndActive) {
                val revision = incomingVoiceCallChannelRevision.value
                withContext(Dispatchers.IO) {
                    VoiceCallNotifications.canVipIncomingCallChannelAlertUnderDnd(
                        context = app,
                        revision = revision,
                    )
                }
            } else {
                false
            }
            val mode = resolveIncomingCallAlertMode(
                incoming = incoming,
                doNotDisturb = snap.doNotDisturb,
                notifyIncomingVoiceCalls = snap.notifyIncomingVoiceCalls,
                appInForeground = snap.appInForeground,
                silencedCallId = snap.silencedCallId,
                audioPolicyWarm = snap.audioPolicyState.isCacheWarm,
                isVipCaller = snap.isVipCaller,
                systemDndActive = snap.systemDndActive,
                vipChannelCanBypassDnd = vipChannelCanBypassDnd,
            )
            when (mode) {
                IncomingCallAlertMode.FOREGROUND_RINGTONE -> {
                    withContext(notificationIoDispatcher) {
                        VoiceCallNotifications.dismissIncomingCall(app)
                        if (incoming != null) {
                            inventorySoundPreview.stop()
                        }
                    }
                    if (incoming != null) {
                        uiSounds.stop()
                        notificationTonePreview.stop()
                        withContext(Dispatchers.Main) {
                            soundController.cancelStereoPanTest()
                            spokenReadout.onVoiceOrRingtoneBecameActive()
                            documentAudioReader.onVoiceOrRingtoneBecameActive()
                            incomingCallRingtone.start(incoming.callId, bypassDnd = false)
                        }
                    }
                }

                IncomingCallAlertMode.FOREGROUND_VIP_DND_NOTIFICATION -> {
                    uiSounds.stop()
                    notificationTonePreview.stop()
                    withContext(Dispatchers.IO) {
                        inventorySoundPreview.stop()
                    }
                    withContext(Dispatchers.Main) {
                        incomingCallRingtone.stop()
                        soundController.cancelStereoPanTest()
                        spokenReadout.onVoiceOrRingtoneBecameActive()
                        documentAudioReader.onVoiceOrRingtoneBecameActive()
                    }
                    if (incoming != null) {
                        val active = VoiceCallNotifications.activeIncomingCall
                        if (active?.call?.callId != incoming.callId || !active.isVipCaller) {
                            val revision = incomingVoiceCallChannelRevision.value
                            val toneUri = incomingVoiceCallRingtoneUri.value
                            val hideNames = currentNotificationPrivacyPolicy().hideNames
                            val posted = withContext(Dispatchers.IO) {
                                VoiceCallNotifications.showIncomingCall(
                                    context = app,
                                    call = incoming,
                                    channelRevision = revision,
                                    toneUri = toneUri,
                                    isVipCaller = true,
                                    hideNames = hideNames,
                                )
                            }
                            if (!posted) {
                                bugReporter.recordBreadcrumb(
                                    "voice",
                                    "Failed to post foreground VIP incoming call notification for callId=${incoming.callId}",
                                )
                                val _ = runCatching {
                                    android.util.Log.w(
                                        "ViewerHost",
                                        "Failed to post foreground VIP incoming call notification for callId=${incoming.callId}",
                                    )
                                }
                            }
                        }
                    }
                }

                IncomingCallAlertMode.PENDING_POLICY_WARMUP -> {
                    withContext(Dispatchers.Main) {
                        incomingCallRingtone.stop()
                    }
                }

                IncomingCallAlertMode.BACKGROUND_NOTIFICATION -> {
                    withContext(Dispatchers.Main) {
                        incomingCallRingtone.stop()
                    }
                    if (incoming != null) {
                        val revision = incomingVoiceCallChannelRevision.value
                        val toneUri = incomingVoiceCallRingtoneUri.value
                        val hideNames = currentNotificationPrivacyPolicy().hideNames
                        val posted = withContext(Dispatchers.IO) {
                            VoiceCallNotifications.showIncomingCall(
                                context = app,
                                call = incoming,
                                channelRevision = revision,
                                toneUri = toneUri,
                                isVipCaller = snap.isVipCaller,
                                hideNames = hideNames,
                            )
                        }
                        if (!posted) {
                            bugReporter.recordBreadcrumb(
                                "voice",
                                "Failed to post incoming call notification for callId=${incoming.callId}",
                            )
                            val _ = runCatching {
                                android.util.Log.w(
                                    "ViewerHost",
                                    "Failed to post incoming call notification for callId=${incoming.callId}",
                                )
                            }
                        }
                    }
                }

                IncomingCallAlertMode.NONE -> {
                    withContext(Dispatchers.Main) {
                        incomingCallRingtone.stop()
                    }
                    withContext(notificationIoDispatcher) {
                        VoiceCallNotifications.dismissIncomingCall(app)
                    }
                }
            }
        }
    }
    // Collect voice lifecycle events even when VoiceUi is closed so timed-out incoming calls
    // are always persisted in Notification Center and surface a missed-call notification.
    scope.launch {
        session.voice.events.collect { event ->
            if (event is app.linkpoint.core.voice.VoiceEvent.IncomingCallTimedOut) {
                handleIncomingVoiceCallTimedOut(event.call)
            }
        }
    }
}

internal data class TelecomVoiceCoreSnapshot(
    val voiceState: VoiceSessionState,
    val voiceContinuityActive: Boolean,
    val isSpatialChannel: Boolean,
    val activeCallLabel: String?,
)

internal data class TelecomSyncSnapshot(
    val core: TelecomVoiceCoreSnapshot,
    val regionName: String?,
    val incomingCall: IncomingVoiceCall?,
    val headsetHookPttActive: Boolean,
)

internal data class VoiceStateSync(
    val voiceState: VoiceSessionState,
    val voiceContinuityActive: Boolean,
    val microphoneMuted: Boolean,
    val voiceSpeakerOn: Boolean,
    val activeCallLabel: String?,
)

internal data class VoiceServiceSyncSnapshot(
    val voiceState: VoiceSessionState,
    val voiceContinuityActive: Boolean,
    val microphoneMuted: Boolean,
    val voiceSpeakerOn: Boolean,
    val activeCallLabel: String?,
    val musicName: String,
    val mediaActive: Boolean,
    val mediaContinuityActive: Boolean,
    val nowPlayingBanner: String?,
    val masterMuted: Boolean,
)

private data class MediaNotificationSyncSnapshot(
    val mediaState: ParcelMediaNotificationState,
    val masterMuted: Boolean,
    val backgroundMuted: Boolean,
    val sleepTimerRemainingText: String?,
)

internal fun formatSleepTimerNotificationText(state: SleepTimerState): String? {
    if (!state.isActive || state.remainingMs <= 0L) return null
    return if (state.remainingMs <= 60_000L) {
        "<1m"
    } else {
        "${(state.remainingMs + 59_999L) / 60_000L}m"
    }
}

package app.linkpoint.viewer

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import app.linkpoint.core.audio.MediaDomainDecision
import app.linkpoint.core.audio.MediaDomainEvaluation
import app.linkpoint.core.audio.MediaFilterSnapshot
import app.linkpoint.core.audio.MediaFilterSource
import app.linkpoint.core.audio.SoundFetcher
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.voice.IncomingVoiceCall
import app.linkpoint.core.voice.VoiceProcessingSettings
import app.linkpoint.core.voice.VoiceSessionState
import app.linkpoint.viewer.ViewerHost.StreamingCacheResetAudioMode
import app.linkpoint.viewer.audio.AndroidHeadsetRouteDetector
import app.linkpoint.viewer.audio.AudioSettings
import app.linkpoint.viewer.audio.InventorySoundPreviewContract
import app.linkpoint.viewer.audio.InventorySoundPreviewController
import app.linkpoint.viewer.audio.LocalUiSounds
import app.linkpoint.viewer.audio.ParcelAudioPlayer
import app.linkpoint.viewer.audio.SleepTimerController
import app.linkpoint.viewer.audio.SleepTimerPostFadeAction
import app.linkpoint.viewer.audio.SoundController
import app.linkpoint.viewer.audio.UiSoundCooldownBucket
import app.linkpoint.viewer.audio.UiSoundEffect
import app.linkpoint.viewer.audio.UiSoundPolicy
import app.linkpoint.viewer.audio.UiSoundRowEffectiveState
import app.linkpoint.viewer.data.*
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.locale.AppLocaleController
import app.linkpoint.viewer.media.ParcelVideoBridgeStore
import app.linkpoint.viewer.ui.VoiceActionCoordinator
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.WorldHapticEngine
import app.linkpoint.viewer.voice.AndroidWebRtcVoiceEngine
import app.linkpoint.viewer.voice.HardwarePttBinding
import app.linkpoint.viewer.voice.VoiceAudioRoutingState
import app.linkpoint.viewer.voice.VoiceCallNotifications
import app.linkpoint.viewer.voice.VoiceLiveCaptionController
import app.linkpoint.viewer.voice.VoiceTelecomCoordinator
import app.linkpoint.viewer.voice.createVoiceLiveCaptionController
import app.linkpoint.viewer.wear.WearPresencePublisher
import app.linkpoint.viewer.world.VideoAudioPcmTapProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

interface ViewerHostAudioVoiceDomain {
    val bluetoothAudioMonitor: BluetoothAudioMonitor
    val sounds: SoundFetcher
    fun updateVoiceProcessingSettings(settings: VoiceProcessingSettings)
    val voiceEngine: AndroidWebRtcVoiceEngine
    val voiceTelecomCoordinator: VoiceTelecomCoordinator
    val voiceLiveCaptions: VoiceLiveCaptionController
    val voiceActionCoordinator: VoiceActionCoordinator
    val voiceAudioRoutingState: StateFlow<VoiceAudioRoutingState>
    val audioSettings: MutableStateFlow<AudioSettings>
    val soundController: SoundController
    val worldAudioPcmTapProvider: VideoAudioPcmTapProvider
    val trackJournalStore: app.linkpoint.viewer.data.TrackJournalStore
    val mediaDomainFilter: StateFlow<MediaFilterSnapshot>
    val sleepTimer: SleepTimerController
    val parcelAudio: ParcelAudioPlayer
    val parcelVideo: ParcelVideoBridgeStore
    fun startSleepTimer(
        durationMinutes: Int = audioSettings.value.effectiveSleepTimerDefaultMinutes,
        fadeSeconds: Int = audioSettings.value.effectiveSleepTimerFadeSeconds,
        postFadeAction: SleepTimerPostFadeAction = audioSettings.value.sleepTimerPostFadeAction,
    )
    fun extendSleepTimer(additionalMinutes: Int = SleepTimerController.DEFAULT_EXTEND_MINUTES): Boolean
    fun cancelSleepTimer()
    fun updateSleepTimerFadeSeconds(fadeSeconds: Int)
    fun updateSleepTimerPostFadeAction(action: SleepTimerPostFadeAction)
    val uiSounds: LocalUiSounds
    val uiSoundPolicy: UiSoundPolicy
    fun playUiSound(
        effect: UiSoundEffect,
        senderId: UUID? = null,
        respectDoNotDisturb: Boolean = true,
        bypassSystemDnd: Boolean = false,
        channel: BackgroundNotificationChannel? = null,
        cooldownBucket: UiSoundCooldownBucket = UiSoundCooldownBucket.defaultFor(effect),
        allowWhenBubbleOnly: Boolean = false,
        accountScope: String? = null,
    )
    fun playUiInteractionSound(
        sound: UiInteractionSound,
        userInitiated: Boolean = false,
    )
    fun dispatchUiSound(
        effect: UiSoundEffect,
        senderId: UUID? = null,
        respectDoNotDisturb: Boolean = true,
        bypassSystemDnd: Boolean = false,
        channel: BackgroundNotificationChannel? = null,
        cooldownBucket: UiSoundCooldownBucket = UiSoundCooldownBucket.defaultFor(effect),
        allowWhenBubbleOnly: Boolean = false,
        accountScope: String? = null,
        play: (UiSoundEffect, BackgroundNotificationChannel?, UiSoundCooldownBucket, Boolean) -> Boolean,
    )
    val performanceDeckStore: app.linkpoint.viewer.data.PerformanceDeckStore
    val performanceDeckState: StateFlow<PerformanceDeckUiState>
    val gestureSoundboardStore: app.linkpoint.viewer.data.GestureSoundboardStore
    val dynamicSkyIbl: MutableStateFlow<Boolean>
    val dynamicResolutionEnabled: MutableStateFlow<Boolean>
    val radarAlertSound: MutableStateFlow<Boolean>
    val friendPresenceSound: MutableStateFlow<Boolean>
    val notifyIncomingVoiceCalls: MutableStateFlow<Boolean>
    val notifyMissedVoiceCalls: MutableStateFlow<Boolean>
    val incomingVoiceCallRingtoneUri: MutableStateFlow<String?>
    val incomingVoiceCallChannelRevision: MutableStateFlow<Int>
    val missedVoiceCallToneUri: MutableStateFlow<String?>
    val missedVoiceCallChannelRevision: MutableStateFlow<Int>
    fun syncIncomingVoiceCallChannelRevision(revision: Int)
    fun syncMissedVoiceCallChannelRevision(revision: Int)
    fun isVoiceOrRingingActive(): Boolean
    fun previewIncomingVoiceCallRingtone(): Boolean
    fun previewMissedVoiceCallTone(): Boolean
    val inventorySoundPreview: InventorySoundPreviewController
    val inventorySoundPreviewContract: InventorySoundPreviewContract
        get() = inventorySoundPreview
    fun hasRequestedMicrophonePermission(): Boolean
    fun markMicrophonePermissionRequested()
    val openSoundTargetKey: MutableStateFlow<String?>
    val voiceHardwarePttBinding: MutableStateFlow<HardwarePttBinding>
    val hapticFeedbackEnabled: MutableStateFlow<Boolean>
    val worldHapticsEnabled: MutableStateFlow<Boolean>
    val worldHapticsIntensity: MutableStateFlow<Float>
    val worldHapticsQuietMode: MutableStateFlow<Boolean>
    val musicBeatHapticsEnabled: MutableStateFlow<Boolean>
    val musicBeatHapticsIntensity: MutableStateFlow<Float>
    val wayfindingHapticsEnabled: MutableStateFlow<Boolean>
    val wayfindingHapticsIntensity: MutableStateFlow<Float>
    val wayfindingGuidanceState: StateFlow<WayfindingGuidanceState>
    val worldHaptics: WorldHapticEngine
    val danceDeckState: StateFlow<app.linkpoint.core.tools.DanceDeckState>
    val syncedGroupDanceState: StateFlow<app.linkpoint.core.tools.SyncedGroupDanceState>
    fun silenceIncomingCallRingtone()
    fun acceptIncomingVoiceCall(
        callId: String?,
        fromTelecomAnswer: Boolean = false,
    )
    fun rejectIncomingVoiceCall(callId: String? = null)
    fun toggleVoiceMute()
    fun selectVoiceAudioRoute(
        deviceType: Int,
        endpointId: String? = null,
    ): Boolean
    fun toggleVoiceSpeakerphone(): Boolean
    fun refreshVoiceAudioRoutes()
    fun hangUpVoiceCall()
    fun openVoiceCallUi()
    suspend fun handleIncomingVoiceCallTimedOut(call: app.linkpoint.core.voice.IncomingVoiceCall)
    fun dismissIncomingVoiceCallNotificationAsync(expectedCallId: String? = null)
    fun callBackMissedVoiceCall(
        sessionId: UUID,
        label: String,
        isGroupCall: Boolean,
        targetAgentId: UUID? = null,
        notificationId: String? = null,
    )
    fun setVoicePttEnabled(enabled: Boolean)
    fun setVoicePttToggleMode(toggle: Boolean)
    fun onDictationStateChanged(listening: Boolean)
    fun isSpatialHeadsetHookPttActive(): Boolean
    fun dispatchBackgroundHeadsetPttMediaButton(mediaButtonIntent: Intent?): Boolean
    fun setVoiceHardwarePttBinding(binding: HardwarePttBinding)
    fun setAudio(change: (AudioSettings) -> AudioSettings)
    fun setSpokenReadoutEnabled(enabled: Boolean)
    fun setDynamicSkyIbl(on: Boolean)
    fun respondToMediaFilterPrompt(domain: String, decision: MediaDomainDecision)
    fun addAllowedMediaDomain(rawDomain: String): Boolean
    fun addBlockedMediaDomain(rawDomain: String): Boolean
    fun removeAllowedMediaDomain(domain: String): Boolean
    fun removeBlockedMediaDomain(domain: String): Boolean
    fun clearMediaFilterSessionDecisions()
    fun evaluateMediaDomain(
        url: String,
        source: MediaFilterSource,
        promptIfUnknown: Boolean = true,
    ): MediaDomainEvaluation
    fun setDynamicResolutionEnabled(on: Boolean)
    fun setRadarAlertSound(on: Boolean)
    fun setFriendPresenceSound(on: Boolean)
    fun setChatTypingSound(on: Boolean)
    fun setNotifyIncomingVoiceCalls(on: Boolean)
    fun setNotifyMissedVoiceCalls(on: Boolean)
    fun activeIncomingVoiceCallChannelCanBypassDnd(): Boolean
    fun activeVipIncomingVoiceCallChannelCanBypassDnd(): Boolean
    fun activeMissedVoiceCallChannelCanBypassDnd(): Boolean
    fun activeVipMissedVoiceCallChannelCanBypassDnd(): Boolean
    fun setIncomingVoiceCallRingtone(toneUri: String?)
    fun setMissedVoiceCallTone(toneUri: String?)
    fun setAuroraProgressiveAvatarStreaming(enabled: Boolean)
    fun setHudVoiceCaptionsScale(scale: Float)
    fun setHudSoundRadarScale(scale: Float)

    fun setHudSideToolbarScale(scale: Float)
    fun setSoundRadarVisible(visible: Boolean)
    fun syncVoiceLiveCaptionsVisibility(enabled: Boolean)
    fun performanceDeckNotificationState(): LiveSetNotificationState?
    fun onPerformanceDeckPanelOpened()
    fun onPerformanceDeckPanelClosed()
}

internal class ViewerHostAudioVoiceDomainImpl(
    private val runtime: ViewerHostRuntime,
) : ViewerHostAudioVoiceDomain {
    private val host: ViewerHost get() = runtime.host
    private val _streamingCacheGeneration get() = runtime._streamingCacheGeneration
    private val activeExoPlayerRegistry get() = runtime.activeExoPlayerRegistry
    private val app get() = runtime.app
    private val appInForeground get() = runtime.appInForeground
    private var assetBlacklistStoreRef get() = runtime.assetBlacklistStoreRef
        set(value) {
            runtime.assetBlacklistStoreRef = value
        }
    private val assetHttp get() = runtime.assetHttp
    private val assetStreamingTier get() = runtime.assetStreamingTier
    private val audioFocusCoordinator get() = runtime.audioFocusCoordinator
    private val bugReporter get() = runtime.bugReporter
    private val caches get() = runtime.caches
    private val castCoordinator get() = runtime.castCoordinator
    private val cellularDataSaverActive get() = runtime.cellularDataSaverActive
    private val companionAlertFilterPolicy get() = runtime.companionAlertFilterPolicy
    private val danceDeckController get() = runtime.danceDeckController
    private var gestureSoundboardStoreRef get() = runtime.gestureSoundboardStoreRef
        set(value) {
            runtime.gestureSoundboardStoreRef = value
        }
    private var griefPanicShieldControllerRef get() = runtime.griefPanicShieldControllerRef
        set(value) {
            runtime.griefPanicShieldControllerRef = value
        }
    private val hapticsController get() = runtime.hapticsController
    private val headTrackingHub get() = runtime.headTrackingHub
    private val incomingCallRingtone get() = runtime.incomingCallRingtone
    private val mediaDomainFilterStore get() = runtime.mediaDomainFilterStore
    private val mediaPlayerFactory get() = runtime.mediaPlayerFactory
    private var memoryBudgetProfile get() = runtime.memoryBudgetProfile
        set(value) {
            runtime.memoryBudgetProfile = value
        }
    private var parcelAudioRef get() = runtime.parcelAudioRef
        set(value) {
            runtime.parcelAudioRef = value
        }
    private var performanceDeckStoreRef get() = runtime.performanceDeckStoreRef
        set(value) {
            runtime.performanceDeckStoreRef = value
        }
    private val prefs get() = runtime.prefs
    private val resourcesReleased get() = runtime.resourcesReleased
    private val scope get() = runtime.scope
    private val session get() = runtime.session
    private var soundControllerRef get() = runtime.soundControllerRef
        set(value) {
            runtime.soundControllerRef = value
        }
    private val spokenReadout get() = runtime.spokenReadout
    private val streamingCache get() = runtime.streamingCache
    private val systemAudioPolicyGate get() = runtime.systemAudioPolicyGate
    private var trackJournalStoreRef get() = runtime.trackJournalStoreRef
        set(value) {
            runtime.trackJournalStoreRef = value
        }
    private val uiAudioSurfaceActive get() = runtime.uiAudioSurfaceActive
    private var uiSoundsRef get() = runtime.uiSoundsRef
        set(value) {
            runtime.uiSoundsRef = value
        }
    private val weatherSettings get() = runtime.weatherSettings
    override val bluetoothAudioMonitor: BluetoothAudioMonitor = BluetoothAudioMonitor(app)

    /** Sound assets come from the region's ViewerAsset capability, backed by persistent disk cache. */
    override val sounds = SoundFetcher.forStreamingTier(
        tier = assetStreamingTier,
        http = assetHttp,
        scope = scope,
        capability = { with(host) { session.capabilities.value["ViewerAsset"] } },
        maxCacheBytes = memoryBudgetProfile.soundRawCacheBytes,
        diskCache = caches.sounds,
    )

    /** Persist and apply WebRTC voice audio processing settings (AEC, AGC, 5-level NS). */
    override fun updateVoiceProcessingSettings(settings: VoiceProcessingSettings) {
        with(host) {
            prefs.saveVoiceProcessingSettings(settings)
            session.updateVoiceProcessingSettings(settings)
        }
    }

    /** Native Android WebRTC voice engine wired into `session.voice.engine`. */
    override val voiceEngine = AndroidWebRtcVoiceEngine(
        context = app,
        audioFocusCoordinator = audioFocusCoordinator,
        onAudioModeChanged = { with(host) { systemAudioPolicyGate.warmUpAsync() } },
        defaultHandheldSpeaker = prefs.voiceHandheldSpeakerDefault,
        deviceTierProvider = { with(host) { deviceTier } },
    )

    internal val backgroundHeadsetPttStandbyActive = MutableStateFlow(false)

    /** Jetpack Core-Telecom coordinator for incoming/outgoing calls, spatial voice, hold/resume, and endpoints. */
    override val voiceTelecomCoordinator = VoiceTelecomCoordinator(
        context = app,
        scope = scope,
        onTelecomAnswerIncoming = { callId ->
            with(host) {
                acceptIncomingVoiceCall(callId, fromTelecomAnswer = true)
            }
        },
        onTelecomRejectIncoming = { callId ->
            with(host) {
                rejectIncomingVoiceCall(callId)
            }
        },
        onTelecomHangUp = {
            with(host) {
                hangUpVoiceCall()
            }
        },
        onTelecomMuteChanged = { muted ->
            with(host) {
                if (session.voice.microphoneMuted.value != muted) {
                    session.voice.setMicrophoneMuted(muted)
                }
            }
        },
        onTelecomHoldChanged = { held ->
            with(host) {
                voiceEngine.onTelecomHoldChanged(held)
            }
        },
        onTelecomOwnershipChanged = { owned ->
            with(host) {
                voiceEngine.setTelecomManaged(owned)
            }
        },
        onTelecomRoutingChanged = { availableRoutes, activeRoute ->
            with(host) {
                voiceEngine.updateTelecomRoutingState(availableRoutes, activeRoute)
            }
        },
        shouldSuppressSpatialTelecomForHeadsetPtt = ::isSpatialHeadsetHookPttActive,
        privacyPolicyProvider = { host.currentNotificationPrivacyPolicy() },
    )

    /** Opt-in API 33+ on-device live captions and transcript controller for incoming WebRTC voice. */
    override val voiceLiveCaptions: VoiceLiveCaptionController by lazy { host.createVoiceLiveCaptionController() }

    /** Shared coordinator tracking busy state and inline failure feedback for all voice UI controls. */
    override val voiceActionCoordinator = VoiceActionCoordinator()

    /** Live available and active voice communication audio routes. */
    override val voiceAudioRoutingState: StateFlow<VoiceAudioRoutingState>
        get() = with(host) { voiceEngine.audioRoutingState }

    override val audioSettings = MutableStateFlow(AudioSettings.load(prefs))

    /** Places object sounds in 3D around the camera or avatar. */
    override val soundController = createViewerHostSoundController(runtime, this)

    /** Non-blocking in-process 44.1 kHz stereo PCM tap provider for Phototools video recording. */
    override val worldAudioPcmTapProvider: VideoAudioPcmTapProvider = VideoAudioPcmTapProvider {
        soundController.openWorldAudioPcmTap()
    }

    internal val parcelAudioHideLocation = MutableStateFlow(prefs.privacyShieldManualEnabled)

    internal val parcelAudioAutoReconnectActive = MutableStateFlow(false)

    /** Per-account partitioned store for heard parcel/radio track history. */
    override val trackJournalStore = TrackJournalStore(
        TrackJournalStore.defaultRootDir(app),
    ).also { trackJournalStoreRef = it }

    /** Bounded disk store for resident stream bookmarks shared with [ParcelAudioPlayer] and cache governance. */
    private val streamLibraryStore = StreamLibraryStore(
        StreamLibraryStore.defaultFile(app),
    ).also { runtime.streamLibraryStoreRef = it }

    /** Reactive media domain filter snapshot observed by SoundScreen, SharedMediaSheet, and Root. */
    override val mediaDomainFilter: StateFlow<MediaFilterSnapshot> = mediaDomainFilterStore.state

    /** Coordinates bedtime wind-down countdowns, smooth fade-out, and post-fade session actions. */
    override val sleepTimer: SleepTimerController = SleepTimerController(
        scope = scope,
        onExpired = { action ->
            with(host) {
                handleSleepTimerExpired(action)
            }
        },
        clockMs = SystemClock::elapsedRealtime,
    )

    /** The parcel's music stream and audio-only media (Jetpack Media3). */
    override val parcelAudio = ParcelAudioPlayer(
        context = app,
        session = session,
        prefs = prefs,
        scope = scope,
        settings = audioSettings,
        cacheController = streamingCache,
        audioFocusCoordinator = audioFocusCoordinator,
        dataSaverActive = cellularDataSaverActive,
        mediaPlayerFactory = mediaPlayerFactory,
        hideLocation = parcelAudioHideLocation,
        streamLibraryStore = streamLibraryStore,
        trackJournalStore = trackJournalStore,
        autoReconnectActive = parcelAudioAutoReconnectActive,
        musicBeatProcessor = danceDeckController.parcelAudioBeatProcessor,
        onMusicPlaybackInactive = danceDeckController::onMusicPlaybackInactive,
        headsetPttStandbyActive = backgroundHeadsetPttStandbyActive,
        onMediaButtonEvent = ::dispatchBackgroundHeadsetPttMediaButton,
        mediaDomainFilter = mediaDomainFilterStore,
        castCoordinator = castCoordinator,
        sleepTimerVolumeMultiplier = sleepTimer.volumeMultiplier,
        sleepTimerActive = sleepTimer.isActive,
        onManualPlaybackStopped = sleepTimer::onPlaybackManuallyStopped,
        appInForeground = appInForeground,
    ).also { parcelAudioRef = it }

    /** Host-scoped state and control bridge for in-world Media3 parcel video. */
    override val parcelVideo: ParcelVideoBridgeStore = ParcelVideoBridgeStore()

    override fun startSleepTimer(
        durationMinutes: Int,
        fadeSeconds: Int,
        postFadeAction: SleepTimerPostFadeAction,
    ) {
        val clampedMinutes = durationMinutes.coerceIn(
            AudioSettings.MIN_SLEEP_TIMER_MINUTES,
            AudioSettings.MAX_SLEEP_TIMER_MINUTES,
        )
        val clampedFadeSeconds = fadeSeconds.coerceIn(
            AudioSettings.MIN_SLEEP_TIMER_FADE_SECONDS,
            AudioSettings.MAX_SLEEP_TIMER_FADE_SECONDS,
        )
        setAudio {
            it.copy(
                sleepTimerDefaultMinutes = clampedMinutes,
                sleepTimerFadeSeconds = clampedFadeSeconds,
                sleepTimerPostFadeAction = postFadeAction,
            )
        }
        sleepTimer.start(
            durationMinutes = clampedMinutes,
            fadeSeconds = clampedFadeSeconds,
            postFadeAction = postFadeAction,
        )
    }

    override fun extendSleepTimer(additionalMinutes: Int): Boolean = sleepTimer.extend(additionalMinutes)

    override fun cancelSleepTimer() {
        sleepTimer.cancel()
    }

    override fun updateSleepTimerFadeSeconds(fadeSeconds: Int) {
        val clampedFadeSeconds = fadeSeconds.coerceIn(
            AudioSettings.MIN_SLEEP_TIMER_FADE_SECONDS,
            AudioSettings.MAX_SLEEP_TIMER_FADE_SECONDS,
        )
        setAudio { it.copy(sleepTimerFadeSeconds = clampedFadeSeconds) }
        sleepTimer.updateFadeSeconds(clampedFadeSeconds)
    }

    override fun updateSleepTimerPostFadeAction(action: SleepTimerPostFadeAction) {
        setAudio { it.copy(sleepTimerPostFadeAction = action) }
        sleepTimer.updatePostFadeAction(action)
    }

    internal fun handleSleepTimerExpired(action: SleepTimerPostFadeAction) {
        with(host) {
            val _ = scope.launch(Dispatchers.Main) {
                parcelAudio.stopForSleepTimer()
            }
            when (action) {
                SleepTimerPostFadeAction.PAUSE_STREAM -> Unit

                SleepTimerPostFadeAction.PAUSE_AND_AWAY -> {
                    if (session.state.value == ConnectionState.CONNECTED) {
                        setPresenceStatus(PresenceStatus.AWAY)
                    }
                }

                SleepTimerPostFadeAction.PAUSE_AND_DISCONNECT -> {
                    if (shouldDisconnectOnSleepTimerExpired(
                            state = session.state.value,
                            autoReconnectActive = isAutoReconnectActive() || autoReconnectController.isActive,
                            userWantsConnected = userWantsConnected,
                        )
                    ) {
                        userWantsConnected = false
                        autoReconnectController.cancel()
                        logout()
                    }
                }
            }
        }
    }

    internal fun resolveEffectiveNotificationToneUri(
        channel: BackgroundNotificationChannel,
        accountScope: String? = null,
    ): String? = with(host) {
        val globalTone = notificationToneUris.value[channel]
        if (!channel.isAccountScopedHighSignal) return@with globalTone
        val targetScope = accountScope?.trim()?.takeIf { it.isNotEmpty() }
            ?: activeAccountKey().trim().takeIf { it.isNotEmpty() }
        val profile = targetScope?.let { activeAccountNotificationProfile(it) }
        profile?.notificationToneUri ?: globalTone
    }

    /** Local procedural UI & viewer feedback sounds (IM, chat, teleport, shutter). */
    override val uiSounds = LocalUiSounds(
        context = app,
        scope = scope,
        settings = audioSettings,
        cacheDir = File(app.cacheDir, "ui_sounds"),
        isAppInForeground = { with(host) { uiAudioSurfaceActive.value } },
        isVoiceActive = ::isVoiceOrRingingActive,
        policyGate = systemAudioPolicyGate,
        audioFocusCoordinator = audioFocusCoordinator,
        notificationToneProvider = { channel -> resolveEffectiveNotificationToneUri(channel, accountScope = null) },
        scopedNotificationToneProvider = { channel, scope -> resolveEffectiveNotificationToneUri(channel, accountScope = scope) },
        soundFetcher = sounds,
        stagedSoundDirProvider = { with(host) { soundController.currentCacheDirectory() } },
    ).also { uiSoundsRef = it }

    /** Category-routed sound policy enforcing category mutes, DND, muted senders, and cooldowns. */
    override val uiSoundPolicy = UiSoundPolicy()

    /** Plays [effect] if allowed by [uiSoundPolicy] for the current audio settings and session state. */
    override fun playUiSound(
        effect: UiSoundEffect,
        senderId: UUID?,
        respectDoNotDisturb: Boolean,
        bypassSystemDnd: Boolean,
        channel: BackgroundNotificationChannel?,
        cooldownBucket: UiSoundCooldownBucket,
        allowWhenBubbleOnly: Boolean,
        accountScope: String?,
    ) {
        with(host) {
            dispatchUiSound(
                effect = effect,
                senderId = senderId,
                respectDoNotDisturb = respectDoNotDisturb,
                bypassSystemDnd = bypassSystemDnd,
                channel = channel,
                cooldownBucket = cooldownBucket,
                allowWhenBubbleOnly = allowWhenBubbleOnly,
                accountScope = accountScope,
                play = { resolvedEffect, resolvedChannel, resolvedBucket, bypassDnd ->
                    uiSounds.play(
                        effect = resolvedEffect,
                        channel = resolvedChannel,
                        cooldownBucket = resolvedBucket,
                        bypassDnd = bypassDnd,
                        accountScope = accountScope,
                    )
                },
            )
        }
    }

    /**
     * Dispatches a pack-aware UI interaction audio cue using the active layout pack's
     * [app.linkpoint.viewer.theme.NavChrome], respecting [AudioSettings.effectiveUiInteractionVolume],
     * [LocalUiSounds] rate limits, and [UiAudioPolicyCoordinator] gates.
     */
    override fun playUiInteractionSound(
        sound: UiInteractionSound,
        userInitiated: Boolean,
    ) {
        with(host) {
            uiSounds.playInteraction(
                sound = sound,
                navChrome = ViewerHostBridge.resolveLayoutPackNavChrome(layout.value),
                userInitiated = userInitiated,
            )
        }
    }

    override fun dispatchUiSound(
        effect: UiSoundEffect,
        senderId: UUID?,
        respectDoNotDisturb: Boolean,
        bypassSystemDnd: Boolean,
        channel: BackgroundNotificationChannel?,
        cooldownBucket: UiSoundCooldownBucket,
        allowWhenBubbleOnly: Boolean,
        accountScope: String?,
        play: (UiSoundEffect, BackgroundNotificationChannel?, UiSoundCooldownBucket, Boolean) -> Boolean,
    ) {
        with(host) {
            if (!allowWhenBubbleOnly && !appInForeground.value) {
                return
            }
            val effectiveState = UiSoundRowEffectiveState.resolve(
                effect = effect,
                settings = audioSettings.value,
                channelOverride = channel,
                notificationToneProvider = { ch ->
                    resolveEffectiveNotificationToneUri(ch, accountScope = accountScope)
                },
            )
            if (effectiveState.isSuppressedBySilentChannelTone) {
                return
            }
            val effectiveDoNotDisturb = if (accountScope != null) {
                companionAlertFilterPolicy.isDoNotDisturb(accountScope)
            } else {
                session.doNotDisturb.value
            }
            val effectiveMutedIds = if (accountScope != null) {
                companionAlertFilterPolicy.mutedIds(accountScope)
            } else {
                session.mutedIds.value
            }
            if (uiSoundPolicy.canPlay(
                    effect = effect,
                    settings = audioSettings.value,
                    doNotDisturb = effectiveDoNotDisturb,
                    respectDoNotDisturb = respectDoNotDisturb,
                    senderId = senderId,
                    mutedIds = effectiveMutedIds,
                    cooldownBucket = cooldownBucket,
                )
            ) {
                val played = play(effect, channel, cooldownBucket, bypassSystemDnd)
                if (played) {
                    uiSoundPolicy.recordPlayed(cooldownBucket)
                }
            }
        }
    }

    override val performanceDeckStore = PerformanceDeckStore(
        rootDir = PerformanceDeckStore.defaultRootDir(app),
    ).also { performanceDeckStoreRef = it }

    internal val performanceDeckController = ViewerHostPerformanceDeckController(
        store = performanceDeckStore,
        scope = scope,
        sessionProvider = { with(host) { session } },
        playBookmarkLocallyAction = { bookmark ->
            with(host) {
                parcelAudio.playBookmark(bookmark.id)
            }
        },
        hideLocationProvider = {
            with(host) {
                privacyShieldState.value.effectiveHideLocation(rlvaEnabled.value && !session.rlva.canShowLocation())
            }
        },
        onLiveSetNotificationChanged = { _ -> with(host) { if (ViewerService.isRunning && !ViewerService.stopPending) syncForegroundService() } },
        stringResolver = PerformanceDeckStringResolver.forContext(app),
    )

    override val performanceDeckState: StateFlow<PerformanceDeckUiState> = performanceDeckController.state

    override val gestureSoundboardStore = GestureSoundboardStore(
        rootDir = File(app.filesDir, "gesture_soundboard"),
    ).also { gestureSoundboardStoreRef = it }

    /** Dynamic-sky IBL flag (design §6): on by default; Settings → Graphics toggles it. */
    override val dynamicSkyIbl = MutableStateFlow(prefs.dynamicSkyIbl)

    /** Filament GPU-timed dynamic resolution scaling toggle. */
    override val dynamicResolutionEnabled = MutableStateFlow(prefs.dynamicResolutionEnabled)

    override val radarAlertSound = MutableStateFlow(audioSettings.value.radarAlertSoundOn)

    override val friendPresenceSound = MutableStateFlow(audioSettings.value.friendPresenceSoundOn)

    override val notifyIncomingVoiceCalls = MutableStateFlow(prefs.notifyIncomingVoiceCalls)

    override val notifyMissedVoiceCalls = MutableStateFlow(prefs.notifyMissedVoiceCalls)

    override val incomingVoiceCallRingtoneUri = MutableStateFlow(
        normalizeNotificationToneUri(
            toneUri = prefs.incomingVoiceCallRingtoneUri,
            systemDefaultUri = runCatching {
                android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_RINGTONE)?.toString()
            }.getOrNull(),
        ),
    )

    override val incomingVoiceCallChannelRevision = MutableStateFlow(prefs.incomingVoiceCallChannelRevision)

    override val missedVoiceCallToneUri = MutableStateFlow(
        normalizeNotificationToneUri(prefs.missedVoiceCallToneUri),
    )

    override val missedVoiceCallChannelRevision = MutableStateFlow(prefs.missedVoiceCallChannelRevision)

    override fun syncIncomingVoiceCallChannelRevision(revision: Int) {
        with(host) {
            incomingVoiceCallChannelRevision.value = revision.coerceAtLeast(
                VoiceCallNotifications.DEFAULT_INCOMING_CALL_CHANNEL_REVISION,
            )
        }
    }

    override fun syncMissedVoiceCallChannelRevision(revision: Int) {
        with(host) {
            missedVoiceCallChannelRevision.value = revision.coerceAtLeast(
                VoiceCallNotifications.DEFAULT_MISSED_CALL_CHANNEL_REVISION,
            )
        }
    }

    /** True when WebRTC voice is connecting/connected, Telecom voice is active, or an incoming call ringtone/focus is active. */
    override fun isVoiceOrRingingActive(): Boolean {
        with(host) {
            val vs = session.voice.state.value
            return vs == VoiceSessionState.CONNECTING ||
                vs == VoiceSessionState.CONNECTED ||
                voiceTelecomCoordinator.hasActiveTelecomCall.value ||
                incomingCallRingtone.isRinging.value ||
                audioFocusCoordinator.isRingtoneFocusActive
        }
    }

    /** Previews the configured incoming voice call ringtone under OS policy and focus arbitration. */
    override fun previewIncomingVoiceCallRingtone(): Boolean = with(host) {
        notificationTonePreview.preview(
            uriString = incomingVoiceCallRingtoneUri.value,
            ringtoneType = android.media.RingtoneManager.TYPE_RINGTONE,
        )
    }

    /** Previews the configured missed voice call notification tone under OS policy and focus arbitration. */
    override fun previewMissedVoiceCallTone(): Boolean = with(host) {
        notificationTonePreview.preview(missedVoiceCallToneUri.value)
    }

    /** Host-owned local inventory sound preview controller enforcing OS policy, voice/ringing suppression, and audio focus. */
    override val inventorySoundPreview = InventorySoundPreviewController(
        sounds = sounds,
        stagedDirProvider = { with(host) { soundController.currentCacheDirectory() } },
        scope = scope,
        settings = audioSettings,
        policyGate = systemAudioPolicyGate,
        audioFocusCoordinator = audioFocusCoordinator,
        isAppInForeground = { appInForeground.value },
        isVoiceOrRingingActive = ::isVoiceOrRingingActive,
    )

    internal fun isLiveVoiceSession(
        voiceState: VoiceSessionState,
        voiceContinuityActive: Boolean,
    ): Boolean = with(host) {
        voiceState == VoiceSessionState.CONNECTING ||
            voiceState == VoiceSessionState.CONNECTED ||
            voiceContinuityActive
    }

    internal val parcelAudioLocaleRefresh = MutableStateFlow(0)

    override fun hasRequestedMicrophonePermission(): Boolean = with(host) {
        prefs.microphonePermissionRequested
    }

    override fun markMicrophonePermissionRequested() {
        with(host) {
            prefs.microphonePermissionRequested = true
        }
    }

    internal fun currentVoiceServiceSyncSnapshot(): VoiceServiceSyncSnapshot {
        with(host) {
            val pa = parcelAudio.state.value
            return VoiceServiceSyncSnapshot(
                voiceState = session.voice.state.value,
                voiceContinuityActive = session.voice.voiceContinuityActive.value,
                microphoneMuted = session.voice.microphoneMuted.value,
                voiceSpeakerOn = voiceEngine.audioRoutingState.value.isSpeakerActive,
                activeCallLabel = session.voice.activeCallLabel.value,
                musicName = pa.music.name,
                mediaActive = pa.isAnyStreamActive,
                mediaContinuityActive = pa.mediaContinuityActive,
                nowPlayingBanner = pa.nowPlayingBanner,
                masterMuted = audioSettings.value.masterMuted,
            )
        }
    }

    override val openSoundTargetKey = MutableStateFlow<String?>(null)

    /** Hardware key bound to foreground spatial voice Push-to-Talk (defaults to OFF). */
    override val voiceHardwarePttBinding = MutableStateFlow(prefs.voiceHardwarePttBinding)

    override val hapticFeedbackEnabled get() = with(host) { hapticsController.hapticFeedbackEnabled }

    override val worldHapticsEnabled get() = with(host) { hapticsController.worldHapticsEnabled }

    override val worldHapticsIntensity get() = with(host) { hapticsController.worldHapticsIntensity }

    override val worldHapticsQuietMode get() = with(host) { hapticsController.worldHapticsQuietMode }

    override val musicBeatHapticsEnabled get() = with(host) { hapticsController.musicBeatHapticsEnabled }

    override val musicBeatHapticsIntensity get() = with(host) { hapticsController.musicBeatHapticsIntensity }

    override val wayfindingHapticsEnabled get() = with(host) { hapticsController.wayfindingHapticsEnabled }

    override val wayfindingHapticsIntensity get() = with(host) { hapticsController.wayfindingHapticsIntensity }

    override val wayfindingGuidanceState get() = with(host) { hapticsController.wayfindingGuidanceState }

    override val worldHaptics: WorldHapticEngine get() = with(host) { hapticsController.worldHaptics }

    override val danceDeckState get() = with(host) { danceDeckController.danceDeckState }

    override val syncedGroupDanceState get() = with(host) { danceDeckController.syncedGroupDanceState }

    private val spokenReadoutOutputListenerLock = Any()

    private var spokenReadoutNoisyReceiver: BroadcastReceiver? = null

    private var spokenReadoutAudioDeviceCallback: AudioDeviceCallback? = null

    private val _spokenReadoutOutputListenersRegistered = MutableStateFlow(false)

    internal val spokenReadoutOutputListenersRegistered: StateFlow<Boolean> =
        _spokenReadoutOutputListenersRegistered.asStateFlow()

    internal fun syncSystemAudioPolicyObservation(
        uiAudioSurfaceActive: Boolean,
        spokenReadoutEnabled: Boolean,
        dndPresenceSyncEnabled: Boolean,
        commuteBriefingActive: Boolean,
        documentAudioReaderPlaying: Boolean,
    ) {
        with(host) {
            if (resourcesReleased.get()) return
            if (uiAudioSurfaceActive || spokenReadoutEnabled || dndPresenceSyncEnabled || commuteBriefingActive || documentAudioReaderPlaying) {
                systemAudioPolicyGate.startObserving()
                systemAudioPolicyGate.warmUpAsync()
            } else {
                systemAudioPolicyGate.stopObserving()
            }
        }
    }

    internal fun registerSpokenReadoutOutputListeners() {
        with(host) {
            synchronized(spokenReadoutOutputListenerLock) {
                if (resourcesReleased.get()) return
                if (spokenReadoutNoisyReceiver == null) {
                    val receiver = object : BroadcastReceiver() {
                        override fun onReceive(context: Context?, intent: Intent?) {
                            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                                spokenReadout.onAudioBecomingNoisy()
                                documentAudioReader.onAudioBecomingNoisy()
                            }
                        }
                    }
                    val registered = runCatching {
                        val _ = ContextCompat.registerReceiver(
                            app,
                            receiver,
                            IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
                            ContextCompat.RECEIVER_NOT_EXPORTED,
                        )
                    }.isSuccess
                    if (registered) {
                        spokenReadoutNoisyReceiver = receiver
                    }
                }
                if (spokenReadoutAudioDeviceCallback == null) {
                    val am = runCatching { app.getSystemService(AudioManager::class.java) }.getOrNull()
                    if (am != null) {
                        val callback = object : AudioDeviceCallback() {
                            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                                if (!AndroidHeadsetRouteDetector.isHeadsetOutputConnected(app, voiceEngine.audioRoutingState)) {
                                    spokenReadout.onAudioBecomingNoisy()
                                    documentAudioReader.onAudioBecomingNoisy()
                                }
                            }
                        }
                        val registered = runCatching {
                            am.registerAudioDeviceCallback(callback, null)
                        }.isSuccess
                        if (registered) {
                            spokenReadoutAudioDeviceCallback = callback
                        }
                    }
                }
                _spokenReadoutOutputListenersRegistered.value =
                    spokenReadoutNoisyReceiver != null || spokenReadoutAudioDeviceCallback != null
            }
        }
    }

    internal fun unregisterSpokenReadoutOutputListeners() {
        with(host) {
            val receiver: BroadcastReceiver?
            val callback: AudioDeviceCallback?
            synchronized(spokenReadoutOutputListenerLock) {
                receiver = spokenReadoutNoisyReceiver
                spokenReadoutNoisyReceiver = null
                callback = spokenReadoutAudioDeviceCallback
                spokenReadoutAudioDeviceCallback = null
            }
            if (receiver != null) {
                val _ = runCatching { app.unregisterReceiver(receiver) }
            }
            if (callback != null) {
                val am = runCatching { app.getSystemService(AudioManager::class.java) }.getOrNull()
                if (am != null) {
                    val _ = runCatching { am.unregisterAudioDeviceCallback(callback) }
                }
            }
            synchronized(spokenReadoutOutputListenerLock) {
                _spokenReadoutOutputListenersRegistered.value =
                    spokenReadoutNoisyReceiver != null || spokenReadoutAudioDeviceCallback != null
            }
        }
    }

    override fun silenceIncomingCallRingtone() = with(host) {
        silenceIncomingCallRingtoneImpl()
    }

    override fun acceptIncomingVoiceCall(
        callId: String?,
        fromTelecomAnswer: Boolean,
    ) = with(host) {
        acceptIncomingVoiceCallImpl(callId, fromTelecomAnswer)
    }

    override fun rejectIncomingVoiceCall(callId: String?) = with(host) {
        rejectIncomingVoiceCallImpl(callId)
    }

    override fun toggleVoiceMute() = with(host) {
        toggleVoiceMuteImpl()
    }

    /** Routes WebRTC voice output to [deviceType] (optionally targeting [endpointId]) and remembers Speaker vs Earpiece handheld preference. */
    override fun selectVoiceAudioRoute(
        deviceType: Int,
        endpointId: String?,
    ): Boolean = with(host) {
        selectVoiceAudioRouteImpl(deviceType, endpointId)
    }

    /** Toggles WebRTC voice output between built-in Speakerphone and Earpiece. */
    override fun toggleVoiceSpeakerphone(): Boolean = with(host) {
        toggleVoiceSpeakerphoneImpl()
    }

    /** Refreshes the list of available voice audio routes for the route picker UI. */
    override fun refreshVoiceAudioRoutes() = with(host) {
        refreshVoiceAudioRoutesImpl()
    }

    override fun hangUpVoiceCall() = with(host) {
        hangUpVoiceCallImpl()
    }

    override fun openVoiceCallUi() = with(host) {
        openVoiceCallUiImpl()
    }

    override suspend fun handleIncomingVoiceCallTimedOut(call: app.linkpoint.core.voice.IncomingVoiceCall) = with(host) {
        handleIncomingVoiceCallTimedOutImpl(call)
    }

    /** Dismisses any active incoming voice call notification off the main thread. */
    override fun dismissIncomingVoiceCallNotificationAsync(expectedCallId: String?) = with(host) {
        dismissIncomingVoiceCallNotificationAsyncImpl(expectedCallId)
    }

    /** Initiates a return P2P or group voice call from a missed-call card or notification. */
    override fun callBackMissedVoiceCall(
        sessionId: UUID,
        label: String,
        isGroupCall: Boolean,
        targetAgentId: UUID?,
        notificationId: String?,
    ) = with(host) {
        callBackMissedVoiceCallImpl(sessionId, label, isGroupCall, targetAgentId, notificationId)
    }

    override fun setVoicePttEnabled(enabled: Boolean) = with(host) {
        setVoicePttEnabledImpl(enabled)
    }

    override fun setVoicePttToggleMode(toggle: Boolean) = with(host) {
        setVoicePttToggleModeImpl(toggle)
    }

    override fun isSpatialHeadsetHookPttActive(): Boolean = with(host) {
        isSpatialHeadsetHookPttActiveImpl()
    }

    override fun dispatchBackgroundHeadsetPttMediaButton(mediaButtonIntent: Intent?): Boolean = with(host) {
        dispatchBackgroundHeadsetPttMediaButtonImpl(mediaButtonIntent)
    }

    override fun setVoiceHardwarePttBinding(binding: HardwarePttBinding) = with(host) {
        setVoiceHardwarePttBindingImpl(binding)
    }

    /**
     * Coordinates main-thread teardown of active parcel audio and `VIDEO_OVERLAY` ExoPlayers
     * before a streaming [androidx.media3.datasource.cache.SimpleCache] reset under [gridCacheMutex],
     * then increments [streamingCacheGeneration] and (when applicable) reconnects parcel audio in `finally`.
     */
    internal suspend fun <T> withStreamingCacheResetLocked(
        resetStreamingCache: Boolean,
        audioMode: StreamingCacheResetAudioMode,
        afterMainTeardown: () -> Unit,
        block: suspend () -> T,
    ): T {
        with(host) {
            if (!resetStreamingCache) {
                return block()
            }
            streamingCache.beginStreamingReset()
            return try {
                withContext(Dispatchers.Main) {
                    when (audioMode) {
                        StreamingCacheResetAudioMode.RELEASE_AND_RECONNECT -> parcelAudio.releaseActivePlayersForCacheReset()

                        StreamingCacheResetAudioMode.FULL_RELEASE -> {
                            parcelAudio.resetMeteredAudioOverride()
                            parcelAudio.release()
                        }
                    }
                    activeExoPlayerRegistry.releaseVideoOverlaysForCacheReset()
                    afterMainTeardown()
                }
                try {
                    block()
                } finally {
                    _streamingCacheGeneration.update { it + 1L }
                    if (audioMode == StreamingCacheResetAudioMode.RELEASE_AND_RECONNECT) {
                        withContext(Dispatchers.Main + NonCancellable) {
                            parcelAudio.reconnectActiveStreams()
                        }
                    }
                }
            } finally {
                streamingCache.endStreamingReset()
            }
        }
    }

    override fun setAudio(change: (AudioSettings) -> AudioSettings) {
        with(host) {
            val prev = audioSettings.value
            val n = change(prev)
            persistAudioSettingsToPrefs(prefs, n)
            if (_hudClusterVisibility.value.soundRadarMode != n.soundRadarMode) {
                _hudClusterVisibility.update { it.copy(soundRadarMode = n.soundRadarMode) }
            }
            audioSettings.value = n
            if (radarAlertSound.value != n.radarAlertSoundOn) {
                radarAlertSound.value = n.radarAlertSoundOn
            }
            if (friendPresenceSound.value != n.friendPresenceSoundOn) {
                friendPresenceSound.value = n.friendPresenceSoundOn
            }
            if (lindenSalesMinThreshold.value != n.moneyChangeSoundThreshold) {
                lindenSalesMinThreshold.value = n.moneyChangeSoundThreshold
            }
            uiSounds.onSettingsChanged(n)
            if (prev.customUiSoundUuids != n.customUiSoundUuids) {
                uiSounds.preloadConfiguredSounds(n)
            }
            spokenReadout.onSettingsChanged(n)
            if (prev.effectiveUiInteractionOn != n.effectiveUiInteractionOn) {
                val _ = WearPresencePublisher.publishAudioPreferencesUpdate(app)
            }
        }
    }

    override fun setSpokenReadoutEnabled(enabled: Boolean) {
        with(host) {
            setAudio { it.copy(spokenReadoutEnabled = enabled) }
        }
    }

    override fun onDictationStateChanged(listening: Boolean) {
        with(host) {
            spokenReadout.onDictationStateChanged(listening)
            documentAudioReader.onDictationStateChanged(listening)
        }
    }

    internal fun refreshParcelAudioLocale(refreshContext: Context) {
        with(host) {
            parcelAudio.refreshLocale(refreshContext)
            parcelAudioLocaleRefresh.value += 1
        }
    }

    internal fun refreshVoiceLiveCaptionsLocale(refreshContext: Context) {
        with(host) {
            voiceLiveCaptions.refreshLocale(refreshContext)
        }
    }

    internal fun refreshSpokenReadoutLocale(refreshContext: Context) {
        with(host) {
            val effectiveLocale = AppLocaleController.resolveEffectiveLocale(refreshContext)
            spokenReadout.refreshLocale(effectiveLocale)
            documentAudioReader.refreshLocale(effectiveLocale)
        }
    }

    internal fun refreshVoiceTelecomLocale(refreshContext: Context) {
        with(host) {
            voiceTelecomCoordinator.refreshLocale(refreshContext)
        }
    }

    override fun setDynamicSkyIbl(on: Boolean) {
        with(host) {
            prefs.dynamicSkyIbl = on
            dynamicSkyIbl.value = on
        }
    }

    /** Record the resident's decision for a pending media domain prompt, persisting permanent choices. */
    override fun respondToMediaFilterPrompt(domain: String, decision: MediaDomainDecision) {
        with(host) {
            val updatedRules = mediaDomainFilterStore.resolvePrompt(domain, decision)
            if (updatedRules != null) {
                prefs.saveMediaFilterRules(activeAccountKey(), updatedRules, legacyActiveAccountKey())
            }
        }
    }

    /** Add a domain to the active account's persistent media allowlist. */
    override fun addAllowedMediaDomain(rawDomain: String): Boolean {
        with(host) {
            val updatedRules = mediaDomainFilterStore.addAllowedDomain(rawDomain) ?: return false
            prefs.saveMediaFilterRules(activeAccountKey(), updatedRules, legacyActiveAccountKey())
            return true
        }
    }

    /** Add a domain to the active account's persistent media blocklist. */
    override fun addBlockedMediaDomain(rawDomain: String): Boolean {
        with(host) {
            val updatedRules = mediaDomainFilterStore.addBlockedDomain(rawDomain) ?: return false
            prefs.saveMediaFilterRules(activeAccountKey(), updatedRules, legacyActiveAccountKey())
            return true
        }
    }

    /** Remove a domain from the active account's persistent media allowlist. */
    override fun removeAllowedMediaDomain(domain: String): Boolean {
        with(host) {
            val updatedRules = mediaDomainFilterStore.removeAllowedDomain(domain) ?: return false
            prefs.saveMediaFilterRules(activeAccountKey(), updatedRules, legacyActiveAccountKey())
            return true
        }
    }

    /** Remove a domain from the active account's persistent media blocklist. */
    override fun removeBlockedMediaDomain(domain: String): Boolean {
        with(host) {
            val updatedRules = mediaDomainFilterStore.removeBlockedDomain(domain) ?: return false
            prefs.saveMediaFilterRules(activeAccountKey(), updatedRules, legacyActiveAccountKey())
            return true
        }
    }

    /** Clear all session-only Allow Once / Deny Once media filter decisions. */
    override fun clearMediaFilterSessionDecisions() {
        with(host) {
            mediaDomainFilterStore.clearSessionDecisions()
        }
    }

    /** Evaluate [url] against the active account's media domain filter, optionally queueing a prompt. */
    override fun evaluateMediaDomain(
        url: String,
        source: MediaFilterSource,
        promptIfUnknown: Boolean,
    ): MediaDomainEvaluation {
        with(host) {
            val evaluation = mediaDomainFilterStore.evaluateUrl(url, filterEnabled = audioSettings.value.mediaFilterEnabled)
            if (evaluation == MediaDomainEvaluation.PROMPT_REQUIRED && promptIfUnknown) {
                val _ = mediaDomainFilterStore.requestPrompt(url, source, parcelKey = null)
            }
            return evaluation
        }
    }

    override fun setDynamicResolutionEnabled(on: Boolean) {
        with(host) {
            prefs.dynamicResolutionEnabled = on
            dynamicResolutionEnabled.value = on
        }
    }

    override fun setRadarAlertSound(on: Boolean) {
        with(host) {
            setAudio { it.withEffectMuted(UiSoundEffect.RADAR_ALERT, !on) }
        }
    }

    override fun setFriendPresenceSound(on: Boolean) {
        with(host) {
            setAudio {
                it.withEffectMuted(UiSoundEffect.FRIEND_ONLINE, !on)
                    .withEffectMuted(UiSoundEffect.FRIEND_OFFLINE, !on)
            }
        }
    }

    override fun setChatTypingSound(on: Boolean) {
        with(host) {
            setAudio { it.withEffectMuted(UiSoundEffect.CHAT_TYPING, !on) }
        }
    }

    override fun setNotifyIncomingVoiceCalls(on: Boolean) {
        with(host) {
            prefs.notifyIncomingVoiceCalls = on
            notifyIncomingVoiceCalls.value = on
        }
    }

    override fun setNotifyMissedVoiceCalls(on: Boolean) {
        with(host) {
            prefs.notifyMissedVoiceCalls = on
            notifyMissedVoiceCalls.value = on
        }
    }

    /** Returns whether the active incoming voice call OS channel (standard or VIP) currently bypasses Do Not Disturb. */
    override fun activeIncomingVoiceCallChannelCanBypassDnd(): Boolean = with(host) {
        activeIncomingVoiceCallChannelCanBypassDndImpl()
    }

    /** Returns whether the active VIP incoming voice call OS channel currently bypasses Do Not Disturb. */
    override fun activeVipIncomingVoiceCallChannelCanBypassDnd(): Boolean = with(host) {
        activeVipIncomingVoiceCallChannelCanBypassDndImpl()
    }

    /** Returns whether the active missed voice call OS channel (standard or VIP) currently bypasses Do Not Disturb. */
    override fun activeMissedVoiceCallChannelCanBypassDnd(): Boolean = with(host) {
        activeMissedVoiceCallChannelCanBypassDndImpl()
    }

    /** Returns whether the active VIP missed voice call OS channel currently bypasses Do Not Disturb. */
    override fun activeVipMissedVoiceCallChannelCanBypassDnd(): Boolean = with(host) {
        activeVipMissedVoiceCallChannelCanBypassDndImpl()
    }

    /**
     * Updates incoming voice call ringtone UI state immediately and asynchronously persists
     * [toneUri], increments the device-local incoming call channel revision counter, creates the
     * new `voice_incoming_call_v<revision>` channel with `USAGE_NOTIFICATION_RINGTONE`, and
     * deletes the superseded channel ID on [toneRotationDispatcher] in strict revision order with
     * latest-wins coalescing.
     */
    override fun setIncomingVoiceCallRingtone(toneUri: String?) = with(host) {
        toneRequestCoordinator.setIncomingVoiceCallRingtone(toneUri)
    }

    /**
     * Updates missed voice call tone UI state immediately and asynchronously persists [toneUri],
     * increments the device-local missed call channel revision counter, creates the new
     * `voice_missed_call_v<revision>` channel with `USAGE_NOTIFICATION`, and deletes the
     * superseded channel ID on [toneRotationDispatcher] in strict revision order with latest-wins
     * coalescing.
     */
    override fun setMissedVoiceCallTone(toneUri: String?) = with(host) {
        toneRequestCoordinator.setMissedVoiceCallTone(toneUri)
    }

    override fun setAuroraProgressiveAvatarStreaming(enabled: Boolean) {
        with(host) {
            prefs.auroraProgressiveAvatarStreaming = enabled
            auroraSettings.update { it.copy(progressiveAvatarStreaming = enabled).normalized() }
        }
    }

    override fun setHudVoiceCaptionsScale(scale: Float) = with(host) {
        updateHudOverlayLayoutSettings { it.copy(voiceCaptionsScale = scale) }
    }

    override fun setHudSoundRadarScale(scale: Float) = with(host) {
        updateHudOverlayLayoutSettings { it.copy(soundRadarScale = scale) }
    }

    override fun setHudSideToolbarScale(scale: Float) = with(host) {
        updateHudOverlayLayoutSettings { it.copy(sideToolbarScale = scale) }
    }

    override fun setSoundRadarVisible(visible: Boolean) = with(host) {
        setSoundRadarVisibleImpl(visible)
    }

    override fun syncVoiceLiveCaptionsVisibility(enabled: Boolean) = with(host) {
        syncVoiceLiveCaptionsVisibilityImpl(enabled)
    }

    override fun performanceDeckNotificationState(): LiveSetNotificationState? = with(host) {
        performanceDeckController.currentNotificationState()
    }

    override fun onPerformanceDeckPanelOpened() = with(host) {
        performanceDeckController.onPanelOpened()
    }

    override fun onPerformanceDeckPanelClosed() = with(host) {
        performanceDeckController.onPanelClosed()
    }
}

internal fun shouldDisconnectOnSleepTimerExpired(
    state: ConnectionState,
    autoReconnectActive: Boolean,
    userWantsConnected: Boolean,
): Boolean = state != ConnectionState.LOGGING_OUT &&
    (state != ConnectionState.DISCONNECTED || autoReconnectActive || userWantsConnected)

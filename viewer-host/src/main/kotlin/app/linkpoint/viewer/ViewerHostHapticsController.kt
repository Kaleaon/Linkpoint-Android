package app.linkpoint.viewer

import android.app.Application
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.scene.WorldBeacon
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.gamepadRumbleEnabled
import app.linkpoint.viewer.data.hapticFeedbackEnabled
import app.linkpoint.viewer.data.musicBeatHapticsEnabled
import app.linkpoint.viewer.data.musicBeatHapticsIntensity
import app.linkpoint.viewer.data.wayfindingHapticsEnabled
import app.linkpoint.viewer.data.wayfindingHapticsIntensity
import app.linkpoint.viewer.data.worldHapticsEnabled
import app.linkpoint.viewer.data.worldHapticsIntensity
import app.linkpoint.viewer.data.worldHapticsQuietMode
import app.linkpoint.viewer.input.WorldInputController
import app.linkpoint.viewer.ui.components.AndroidWorldHapticBackend
import app.linkpoint.viewer.ui.components.WayfindingHapticSessionObserver
import app.linkpoint.viewer.ui.components.WorldHapticEngine
import app.linkpoint.viewer.ui.components.WorldHapticEvent
import app.linkpoint.viewer.ui.components.WorldHapticSessionBridge
import app.linkpoint.viewer.ui.components.WorldHapticSettings
import app.linkpoint.viewer.wear.WearPresencePublisher
import app.linkpoint.viewer.world.DevicePowerDisplayMonitor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Cohesive delegate owning world-event and beat-reactive haptic state, [WorldHapticEngine],
 * and power/thermal cancellation observers for [ViewerHost].
 */
class ViewerHostHapticsController(
    private val app: Application,
    private val prefs: Prefs,
    private val sessionProvider: () -> ViewerSession,
    private val worldInputProvider: () -> WorldInputController,
    private val displayPowerMonitorProvider: () -> DevicePowerDisplayMonitor,
    private val batterySaverEnabledProvider: () -> Boolean,
    private val appInForegroundProvider: () -> Boolean,
) : HapticsFacade {
    override val hapticFeedbackEnabled = MutableStateFlow(prefs.hapticFeedbackEnabled)
    override val worldHapticsEnabled = MutableStateFlow(prefs.worldHapticsEnabled)
    override val gamepadRumbleEnabled = MutableStateFlow(prefs.gamepadRumbleEnabled)
    override val worldHapticsIntensity = MutableStateFlow(prefs.worldHapticsIntensity)
    override val worldHapticsQuietMode = MutableStateFlow(prefs.worldHapticsQuietMode)
    override val musicBeatHapticsEnabled = MutableStateFlow(prefs.musicBeatHapticsEnabled)
    override val musicBeatHapticsIntensity = MutableStateFlow(prefs.musicBeatHapticsIntensity)
    override val wayfindingHapticsEnabled = MutableStateFlow(prefs.wayfindingHapticsEnabled)
    override val wayfindingHapticsIntensity = MutableStateFlow(prefs.wayfindingHapticsIntensity)
    private val _wayfindingGuidanceState = MutableStateFlow(WayfindingGuidanceState())
    override val wayfindingGuidanceState: StateFlow<WayfindingGuidanceState> = _wayfindingGuidanceState.asStateFlow()

    @Volatile
    private var worldHapticsRef: WorldHapticEngine? = null

    /** Lock-free demand check queried by the shared [app.linkpoint.viewer.audio.ParcelBeatHub]. */
    fun isMusicBeatDispatchAllowed(): Boolean = worldHapticsRef?.isMusicBeatDispatchAllowed() == true

    /** Dispatches a bass onset from the shared parcel beat hub as a haptic pulse. */
    fun dispatchMusicBeatPulse(strength: Float) {
        val _ = worldHapticsRef?.dispatch(WorldHapticEvent.MusicBeatPulse(strength = strength))
    }

    val worldHaptics: WorldHapticEngine by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        WorldHapticEngine(
            backend = AndroidWorldHapticBackend(app),
            settingsProvider = {
                WorldHapticSettings(
                    masterHapticsEnabled = hapticFeedbackEnabled.value,
                    worldHapticsEnabled = worldHapticsEnabled.value,
                    gamepadRumbleEnabled = gamepadRumbleEnabled.value,
                    intensityScale = worldHapticsIntensity.value,
                    quietMode = worldHapticsQuietMode.value,
                    musicBeatHapticsEnabled = musicBeatHapticsEnabled.value,
                    musicBeatHapticsIntensity = musicBeatHapticsIntensity.value,
                    wayfindingHapticsEnabled = wayfindingHapticsEnabled.value,
                    wayfindingHapticsIntensity = wayfindingHapticsIntensity.value,
                )
            },
            doNotDisturbProvider = { sessionProvider().doNotDisturb.value },
            activeGamepadIdProvider = { worldInputProvider().activeGamepadIdForHaptics() },
            isAppInForeground = { appInForegroundProvider() },
            batterySaverProvider = {
                batterySaverEnabledProvider() ||
                    displayPowerMonitorProvider().telemetry.value.powerState.osPowerSaveMode
            },
            thermalThrottlingProvider = {
                val ps = displayPowerMonitorProvider().telemetry.value.powerState
                ps.isThermalProtectionActive || ps.isSevereThermal
            },
        ).also { worldHapticsRef = it }
    }

    private var sessionBridge: WorldHapticSessionBridge? = null
    private var wayfindingObserver: WayfindingHapticSessionObserver? = null

    fun attachObservers(
        scope: CoroutineScope,
        session: ViewerSession,
        displayPowerMonitor: DevicePowerDisplayMonitor,
        activeBeacon: StateFlow<WorldBeacon?> = MutableStateFlow(null),
        trackedMiniMapAvatarIdProvider: () -> UUID? = { null },
        hopItineraryState: StateFlow<HopItineraryUiState> = MutableStateFlow(HopItineraryUiState()),
        hideLocationProvider: () -> Boolean = { false },
        locationGuardFlows: List<StateFlow<*>> = emptyList(),
    ) {
        val engine = worldHaptics
        sessionBridge = WorldHapticSessionBridge(
            scope = scope,
            engine = engine,
            connectionState = session.state,
            meanCollisions = session.meanCollisions,
            teleportSession = session.teleportSession,
            paymentNotices = session.paymentNotices,
            isSeated = session.isSeated,
            isFlying = session.isFlying,
            doNotDisturb = session.doNotDisturb,
        ).also { it.start() }
        val observer = WayfindingHapticSessionObserver(
            scope = scope,
            engine = engine,
            agentPosition = session.agentPosition,
            headingDegrees = session.headingDegrees,
            bodyYawRadiansProvider = { session.bodyYawRadians },
            region = session.region,
            activeBeacon = activeBeacon,
            trackedMiniMapAvatarIdProvider = trackedMiniMapAvatarIdProvider,
            hopItineraryState = hopItineraryState,
            hideLocationProvider = hideLocationProvider,
            wayfindingEnabled = wayfindingHapticsEnabled,
        ).also { it.start() }
        wayfindingObserver = observer
        scope.launch {
            observer.guidanceState.collect { state ->
                _wayfindingGuidanceState.value = state
            }
        }
        for (guardFlow in locationGuardFlows) {
            scope.launch {
                guardFlow.collect {
                    observer.evaluateNow()
                }
            }
        }
        scope.launch {
            var wasPowerOrThermalConstrained = false
            displayPowerMonitor.telemetry.collect { telemetry ->
                val ps = telemetry.powerState
                val constrained = ps.osPowerSaveMode || ps.appBatterySaver ||
                    ps.isThermalProtectionActive || ps.isSevereThermal
                if (constrained && !wasPowerOrThermalConstrained &&
                    (musicBeatHapticsEnabled.value || wayfindingHapticsEnabled.value)
                ) {
                    engine.cancelAll()
                }
                if (constrained != wasPowerOrThermalConstrained) {
                    observer.evaluateNow()
                }
                wasPowerOrThermalConstrained = constrained
            }
        }
    }

    fun onMusicPlaybackInactive() {
        if (prefs.musicBeatHapticsEnabled) {
            worldHapticsRef?.cancelAll()
        }
    }

    fun onBatterySaverChanged(enabled: Boolean) {
        if (enabled && (musicBeatHapticsEnabled.value || wayfindingHapticsEnabled.value)) {
            worldHaptics.cancelAll()
        }
        wayfindingObserver?.evaluateNow()
    }

    override fun setHapticFeedbackEnabled(enabled: Boolean) {
        val changed = hapticFeedbackEnabled.value != enabled
        prefs.hapticFeedbackEnabled = enabled
        hapticFeedbackEnabled.value = enabled
        if (!enabled) worldHaptics.cancelAll()
        if (changed) {
            val _ = WearPresencePublisher.publishAudioPreferencesUpdate(app)
        }
    }

    override fun setWorldHapticsEnabled(enabled: Boolean) {
        prefs.worldHapticsEnabled = enabled
        worldHapticsEnabled.value = enabled
        if (!enabled) worldHaptics.cancelAll()
    }

    override fun setGamepadRumbleEnabled(enabled: Boolean) {
        prefs.gamepadRumbleEnabled = enabled
        gamepadRumbleEnabled.value = enabled
        if (!enabled) worldHaptics.cancelAll()
    }

    override fun setWorldHapticsIntensity(intensity: Float) {
        val clamped = intensity.coerceIn(0f, 1f)
        prefs.worldHapticsIntensity = clamped
        worldHapticsIntensity.value = clamped
        if (clamped <= 0f) worldHaptics.cancelAll()
    }

    override fun setWorldHapticsQuietMode(enabled: Boolean) {
        prefs.worldHapticsQuietMode = enabled
        worldHapticsQuietMode.value = enabled
        if (enabled) worldHaptics.cancelAll()
    }

    override fun setMusicBeatHapticsEnabled(enabled: Boolean) {
        prefs.musicBeatHapticsEnabled = enabled
        musicBeatHapticsEnabled.value = enabled
        if (!enabled) worldHaptics.cancelAll()
    }

    override fun setMusicBeatHapticsIntensity(intensity: Float) {
        val clamped = intensity.coerceIn(0f, 1f)
        prefs.musicBeatHapticsIntensity = clamped
        musicBeatHapticsIntensity.value = clamped
        if (clamped <= 0f) worldHaptics.cancelAll()
    }

    override fun setWayfindingHapticsEnabled(enabled: Boolean) {
        prefs.wayfindingHapticsEnabled = enabled
        wayfindingHapticsEnabled.value = enabled
        if (!enabled) worldHaptics.cancelAll()
        wayfindingObserver?.evaluateNow()
    }

    override fun setWayfindingHapticsIntensity(intensity: Float) {
        val clamped = intensity.coerceIn(0f, 1f)
        prefs.wayfindingHapticsIntensity = clamped
        wayfindingHapticsIntensity.value = clamped
        if (clamped <= 0f) worldHaptics.cancelAll()
        wayfindingObserver?.evaluateNow()
    }
}

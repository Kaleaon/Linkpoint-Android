package app.linkpoint.viewer.voice

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import app.linkpoint.viewer.audio.AppAudioFocusCoordinator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean

/** High-level category for a selectable Android voice communication audio route. */
enum class VoiceAudioRouteKind {
    SPEAKER,
    EARPIECE,
    BLUETOOTH,
    HEARING_AID,
    WIRED_HEADSET,
    USB_HEADSET,
}

/** Represents a single selectable audio output endpoint for active WebRTC voice calls. */
data class VoiceAudioRoute(
    val deviceType: Int,
    val kind: VoiceAudioRouteKind,
    val productName: String? = null,
    val endpointId: String? = null,
) {
    /** True when audio is routed to an external headset/earbuds/hearing aid where head-tracked spatial voice is safe. */
    @get:SuppressLint("InlinedApi")
    val isHeadset: Boolean
        get() = deviceType != AudioDeviceInfo.TYPE_BLE_SPEAKER && (
            kind == VoiceAudioRouteKind.BLUETOOTH ||
                kind == VoiceAudioRouteKind.HEARING_AID ||
                kind == VoiceAudioRouteKind.WIRED_HEADSET ||
                kind == VoiceAudioRouteKind.USB_HEADSET
            )
}

/** Live snapshot of available and active voice communication audio routes. */
data class VoiceAudioRoutingState(
    val availableRoutes: List<VoiceAudioRoute> = emptyList(),
    val activeRoute: VoiceAudioRoute? = null,
    val userPreferredDeviceType: Int? = null,
    val defaultHandheldSpeaker: Boolean = false,
) {
    val isSpeakerActive: Boolean
        get() = activeRoute?.deviceType == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER

    val isHeadsetActive: Boolean
        get() = activeRoute?.isHeadset == true
}

/**
 * Manages Android voice-communication audio focus, headset/Bluetooth/speakerphone routing,
 * and `ACTION_AUDIO_BECOMING_NOISY` handling for active WebRTC voice peer connections.
 *
 * - Requests `AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE` with `USAGE_VOICE_COMMUNICATION`
 *   and `CONTENT_TYPE_SPEECH` on [acquire], and abandons focus cleanly on [release].
 * - On API 31+, routes communication audio using `AudioManager.setCommunicationDevice`
 *   and observes changes with `OnCommunicationDeviceChangedListener` + `AudioDeviceCallback`.
 * - On API 26–30, manages speakerphone and Bluetooth SCO with `setSpeakerphoneOn`,
 *   `startBluetoothSco`, `setBluetoothScoOn`, and `ACTION_SCO_AUDIO_STATE_UPDATED`.
 * - Registers dynamic receivers with `ContextCompat.RECEIVER_NOT_EXPORTED` and unregisters
 *   all listeners/receivers idempotently on [release].
 */
class VoiceAudioFocusController constructor(
    private val bridge: AudioBridge,
    private val sdkInt: Int,
    private val onFocusSuspended: () -> Unit,
    private val onFocusRestored: () -> Unit,
    private val onFocusLostPermanently: () -> Unit = onFocusSuspended,
    private val onAudioModeChanged: () -> Unit = {},
    defaultHandheldSpeaker: Boolean = false,
) {
    constructor(
        context: Context,
        onFocusSuspended: () -> Unit,
        onFocusRestored: () -> Unit,
        onFocusLostPermanently: () -> Unit = onFocusSuspended,
        coordinator: AppAudioFocusCoordinator? = null,
        onAudioModeChanged: () -> Unit = {},
        defaultHandheldSpeaker: Boolean = false,
    ) : this(
        bridge = AndroidAudioBridge(context.applicationContext, coordinator),
        sdkInt = Build.VERSION.SDK_INT,
        onFocusSuspended = onFocusSuspended,
        onFocusRestored = onFocusRestored,
        onFocusLostPermanently = onFocusLostPermanently,
        onAudioModeChanged = onAudioModeChanged,
        defaultHandheldSpeaker = defaultHandheldSpeaker,
    )

    private enum class RawFocusAcquireOutcome {
        GRANTED,
        DENIED,
        SUPERSEDED,
    }

    private val stateLock = Any()
    private var stateGeneration: Long = 0L

    private val acquired = AtomicBoolean(false)

    @Volatile
    private var previousAudioMode: Int = AudioManager.MODE_NORMAL

    @Volatile
    private var previousSpeakerphoneOn: Boolean = false

    @Volatile
    private var scoRequested: Boolean = false

    @Volatile
    private var routingSuspended: Boolean = false

    @Volatile
    private var defaultHandheldSpeaker: Boolean = defaultHandheldSpeaker

    @Volatile
    private var userPreferredDeviceType: Int? = null

    @Volatile
    private var userPreferredEndpointId: String? = null

    @Volatile
    private var observedHeadsetDeviceTypes: Set<Int>? = null

    @Volatile
    private var telecomManaged: Boolean = false

    @Volatile
    private var telecomRouteSelector: ((Int, String?) -> Boolean)? = null

    @Volatile
    private var telecomResumeRequester: (() -> Boolean)? = null

    @Volatile
    private var rawFocusActive: Boolean = false

    @Volatile
    var isFocusMuted: Boolean = false
        private set

    val isTelecomManaged: Boolean
        get() = telecomManaged

    @Volatile
    var isFocusDucked: Boolean = false
        private set

    @Volatile
    var activeCommunicationDeviceType: Int? = null
        private set

    @Volatile
    private var activeCommunicationEndpointId: String? = null

    private val _routingState = MutableStateFlow(
        VoiceAudioRoutingState(defaultHandheldSpeaker = defaultHandheldSpeaker),
    )

    /** Live stream of available output routes and the currently active route. */
    val routingState: StateFlow<VoiceAudioRoutingState> = _routingState.asStateFlow()

    val isAcquired: Boolean
        get() = acquired.get()

    /**
     * Marks whether Android Telecom currently owns communication audio mode, focus, and endpoint
     * routing for the active voice call.
     *
     * When transitioning into Telecom ownership while raw AudioManager focus is held, raw focus
     * and listeners are released cleanly without disrupting the active lease.
     */
    fun setTelecomManaged(managed: Boolean) {
        if (managed) {
            val shouldReleaseRaw: Boolean
            synchronized(stateLock) {
                if (telecomManaged) return
                telecomManaged = true
                stateGeneration++
                shouldReleaseRaw = rawFocusActive
                if (shouldReleaseRaw) {
                    rawFocusActive = false
                }
            }
            if (shouldReleaseRaw) {
                releaseRawAudioManagerResources(externalLoss = false)
            }
            val shouldNotifyTelecomActive = synchronized(stateLock) {
                telecomManaged && acquired.get()
            }
            if (shouldNotifyTelecomActive) {
                val _ = runCatching { bridge.setTelecomVoiceActive(true) }
            }
        } else {
            val shouldFallback: Boolean
            val fallbackGeneration: Long
            val wasFocusMuted: Boolean
            synchronized(stateLock) {
                if (!telecomManaged) return
                telecomManaged = false
                fallbackGeneration = ++stateGeneration
                shouldFallback = acquired.get() && !rawFocusActive
                wasFocusMuted = isFocusMuted
            }
            val _ = runCatching { bridge.setTelecomVoiceActive(false) }
            if (!shouldFallback) return
            val stillNeedsFallback = synchronized(stateLock) {
                stateGeneration == fallbackGeneration && acquired.get() && !telecomManaged && !rawFocusActive
            }
            if (!stillNeedsFallback) return
            when (acquireRawAudioManagerResources(expectedGeneration = fallbackGeneration)) {
                RawFocusAcquireOutcome.GRANTED -> {
                    if (wasFocusMuted) {
                        onFocusRestored()
                    }
                }

                RawFocusAcquireOutcome.DENIED -> {
                    synchronized(stateLock) {
                        activeCommunicationDeviceType = null
                        activeCommunicationEndpointId = null
                    }
                    publishRoutingState(devices = emptyList(), activeType = null)
                    if (!wasFocusMuted) {
                        onFocusSuspended()
                    }
                    if (onFocusLostPermanently !== onFocusSuspended) {
                        onFocusLostPermanently()
                    }
                }

                RawFocusAcquireOutcome.SUPERSEDED -> Unit
            }
        }
    }

    /** Registers the Telecom endpoint-selection delegate used while [isTelecomManaged] is true. */
    fun setTelecomRouteSelector(selector: ((Int, String?) -> Boolean)?) {
        telecomRouteSelector = selector
    }

    /** Registers the Telecom call-resume delegate used while [isTelecomManaged] is true. */
    fun setTelecomResumeRequester(requester: (() -> Boolean)?) {
        telecomResumeRequester = requester
    }

    /**
     * Projects Telecom `CallControlScope` endpoints into [routingState] while Telecom owns routing.
     */
    fun updateTelecomRoutingState(
        availableRoutes: List<VoiceAudioRoute>,
        activeRoute: VoiceAudioRoute?,
    ) {
        if (!telecomManaged) return
        activeCommunicationDeviceType = activeRoute?.deviceType
        activeCommunicationEndpointId = activeRoute?.endpointId
        _routingState.value = VoiceAudioRoutingState(
            availableRoutes = availableRoutes,
            activeRoute = activeRoute,
            userPreferredDeviceType = userPreferredDeviceType,
            defaultHandheldSpeaker = defaultHandheldSpeaker,
        )
    }

    /**
     * Applies Telecom call hold (`onSetInactive`) and resume (`onSetActive`) transitions without
     * abandoning voice audio focus permanently.
     */
    fun onTelecomHoldChanged(held: Boolean) {
        synchronized(stateLock) {
            isFocusDucked = false
            isFocusMuted = held
        }
        val _ = runCatching { bridge.setTelecomVoiceHeld(held) }
        if (held) {
            onFocusSuspended()
        } else {
            onFocusRestored()
        }
    }

    /**
     * Acquire voice communication audio focus, set audio mode, and configure headset/speaker routing.
     * When Android Telecom owns the active call, delegates OS focus/mode/routing to Telecom while
     * coordinating app-local audio lanes via [AppAudioFocusCoordinator].
     * Idempotent when already acquired. Returns `true` when focus is held.
     */
    fun acquire(): Boolean {
        val isTelecom: Boolean
        val expectedGeneration: Long
        synchronized(stateLock) {
            if (!acquired.compareAndSet(false, true)) return !isFocusMuted
            expectedGeneration = ++stateGeneration
            isTelecom = telecomManaged
            if (isTelecom) {
                isFocusMuted = false
                isFocusDucked = false
                routingSuspended = false
            }
        }
        if (isTelecom) {
            val _ = runCatching { bridge.setTelecomVoiceActive(true) }
            return true
        }
        return when (acquireRawAudioManagerResources(expectedGeneration = expectedGeneration)) {
            RawFocusAcquireOutcome.GRANTED -> true

            RawFocusAcquireOutcome.DENIED -> false

            RawFocusAcquireOutcome.SUPERSEDED -> synchronized(stateLock) {
                acquired.get() && telecomManaged && !isFocusMuted
            }
        }
    }

    private fun acquireRawAudioManagerResources(expectedGeneration: Long): RawFocusAcquireOutcome {
        val restoredMode = sanitizeRestorableAudioMode(bridge.getMode())
        val restoredSpeakerphone = if (sdkInt < Build.VERSION_CODES.S) {
            bridge.isSpeakerphoneOn()
        } else {
            false
        }
        val result = runCatching {
            bridge.requestAudioFocus { focusChange -> onAudioFocusChange(focusChange) }
        }.getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)

        var shouldAbandonSuperseded = false
        val outcome = synchronized(stateLock) {
            if (stateGeneration != expectedGeneration || !acquired.get() || telecomManaged) {
                shouldAbandonSuperseded = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
                RawFocusAcquireOutcome.SUPERSEDED
            } else if (result != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                isFocusMuted = true
                isFocusDucked = false
                routingSuspended = false
                rawFocusActive = false
                acquired.set(false)
                stateGeneration++
                RawFocusAcquireOutcome.DENIED
            } else {
                previousAudioMode = restoredMode
                if (sdkInt < Build.VERSION_CODES.S) {
                    previousSpeakerphoneOn = restoredSpeakerphone
                }
                rawFocusActive = true
                isFocusMuted = false
                isFocusDucked = false
                routingSuspended = false
                RawFocusAcquireOutcome.GRANTED
            }
        }
        if (outcome != RawFocusAcquireOutcome.GRANTED) {
            if (shouldAbandonSuperseded) {
                val _ = runCatching { bridge.abandonAudioFocus(externalLoss = false) }
            }
            return outcome
        }

        setAudioMode(AudioManager.MODE_IN_COMMUNICATION)
        val _ = runCatching { bridge.registerAudioBecomingNoisyReceiver { onAudioBecomingNoisy() } }

        if (sdkInt >= Build.VERSION_CODES.S) {
            val _ = runCatching {
                bridge.registerCommunicationDeviceDescriptorListener { descriptor ->
                    if (acquired.get() && rawFocusActive && !isFocusMuted) {
                        activeCommunicationDeviceType = descriptor?.type
                        activeCommunicationEndpointId = descriptor?.endpointId
                        publishRoutingState(
                            devices = queryCommunicationDescriptors(),
                            activeType = descriptor?.type,
                            activeEndpointId = descriptor?.endpointId,
                        )
                    }
                }
            }
            val _ = runCatching { bridge.registerAudioDeviceCallback { refreshCommunicationRouting() } }
            refreshCommunicationRouting()
        } else {
            val _ = runCatching {
                bridge.registerScoStateReceiver { state, isInitialSticky ->
                    onScoAudioStateUpdated(state, isInitialSticky)
                }
            }
            val _ = runCatching { bridge.registerAudioDeviceCallback { refreshLegacyRouting() } }
            refreshLegacyRouting()
        }
        return RawFocusAcquireOutcome.GRANTED
    }

    /**
     * Re-acquire voice communication focus after `AUDIOFOCUS_LOSS` (when released) or while
     * suspended by a transient loss. Restores `MODE_IN_COMMUNICATION` and routing when focus is granted.
     */
    fun reacquire(): Boolean {
        val shouldCallAcquire: Boolean
        val isTelecom: Boolean
        val shouldRequestTelecomResume: Boolean
        val expectedGeneration: Long
        synchronized(stateLock) {
            isTelecom = telecomManaged
            if (!acquired.get()) {
                shouldCallAcquire = true
                shouldRequestTelecomResume = false
                expectedGeneration = stateGeneration
            } else if (isTelecom) {
                shouldCallAcquire = false
                shouldRequestTelecomResume = isFocusMuted
                expectedGeneration = stateGeneration
            } else if (!isFocusMuted && !routingSuspended) {
                return true
            } else {
                shouldCallAcquire = false
                shouldRequestTelecomResume = false
                expectedGeneration = stateGeneration
            }
        }
        if (shouldCallAcquire) {
            return acquire()
        }
        if (isTelecom) {
            if (shouldRequestTelecomResume) {
                val _ = runCatching { telecomResumeRequester?.invoke() }
            }
            return synchronized(stateLock) { acquired.get() && !isFocusMuted }
        }
        val result = runCatching {
            bridge.requestAudioFocus { focusChange -> onAudioFocusChange(focusChange) }
        }.getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)

        var shouldAbandonSuperseded = false
        val outcome = synchronized(stateLock) {
            if (stateGeneration != expectedGeneration || !acquired.get() || telecomManaged) {
                shouldAbandonSuperseded = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
                RawFocusAcquireOutcome.SUPERSEDED
            } else if (result != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                RawFocusAcquireOutcome.DENIED
            } else {
                rawFocusActive = true
                isFocusMuted = false
                isFocusDucked = false
                routingSuspended = false
                RawFocusAcquireOutcome.GRANTED
            }
        }
        if (outcome != RawFocusAcquireOutcome.GRANTED) {
            if (shouldAbandonSuperseded) {
                val _ = runCatching { bridge.abandonAudioFocus(externalLoss = false) }
            }
            return if (outcome == RawFocusAcquireOutcome.SUPERSEDED) {
                synchronized(stateLock) { acquired.get() && telecomManaged && !isFocusMuted }
            } else {
                false
            }
        }
        setAudioMode(AudioManager.MODE_IN_COMMUNICATION)
        if (sdkInt >= Build.VERSION_CODES.S) {
            refreshCommunicationRouting()
        } else {
            refreshLegacyRouting()
        }
        return true
    }

    /** Refreshes the list of available routes in [routingState] without altering active audio focus. */
    fun refreshAvailableRoutes() {
        if (telecomManaged) return
        val devices = if (sdkInt >= Build.VERSION_CODES.S) {
            queryCommunicationDescriptors()
        } else {
            queryOutputDescriptors()
        }
        publishRoutingState(
            devices = devices,
            activeType = activeCommunicationDeviceType,
            activeEndpointId = activeCommunicationEndpointId,
        )
    }

    /** Updates the default handheld route preference (`true` = Speaker, `false` = Earpiece). */
    fun setDefaultHandheldSpeaker(speakerDefault: Boolean) {
        defaultHandheldSpeaker = speakerDefault
        val current = _routingState.value
        _routingState.value = current.copy(defaultHandheldSpeaker = speakerDefault)
        if (telecomManaged) return
        if (acquired.get() && userPreferredDeviceType == null) {
            val active = activeCommunicationDeviceType
            if (active == null ||
                active == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER ||
                active == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
            ) {
                if (sdkInt >= Build.VERSION_CODES.S) {
                    refreshCommunicationRouting()
                } else {
                    refreshLegacyRouting()
                }
            }
        }
    }

    /**
     * Explicitly routes voice output to [deviceType] (Speaker, Earpiece, Bluetooth, USB, or Wired),
     * optionally targeting a specific [endpointId] when multiple devices share the same type.
     * Returns `true` when the route was accepted/applied.
     */
    @SuppressLint("InlinedApi")
    fun selectRoute(
        deviceType: Int,
        endpointId: String? = null,
    ): Boolean {
        if (routeKindForDeviceType(deviceType) == null) return false
        val normalizedEndpointId = endpointId?.trim()?.takeIf { it.isNotEmpty() }
        if (telecomManaged) {
            val applied = runCatching {
                telecomRouteSelector?.invoke(deviceType, normalizedEndpointId) ?: false
            }.getOrDefault(false)
            if (applied) {
                userPreferredDeviceType = deviceType
                userPreferredEndpointId = normalizedEndpointId
            }
            return applied
        }
        if (!acquired.get()) {
            val devices = if (sdkInt >= Build.VERSION_CODES.S) {
                queryCommunicationDescriptors()
            } else {
                queryOutputDescriptors()
            }
            val isHandheld = deviceType == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER ||
                deviceType == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
            val matched = if (normalizedEndpointId != null && !isHandheld) {
                devices.any { it.type == deviceType && it.endpointId == normalizedEndpointId }
            } else {
                isHandheld || devices.any { it.type == deviceType }
            }
            if (!matched) return false
            userPreferredDeviceType = deviceType
            userPreferredEndpointId = normalizedEndpointId
            publishRoutingState(
                devices = devices,
                activeType = activeCommunicationDeviceType,
                activeEndpointId = activeCommunicationEndpointId,
            )
            return true
        }
        return if (sdkInt >= Build.VERSION_CODES.S) {
            selectRouteApi31(deviceType, normalizedEndpointId)
        } else {
            selectRouteLegacy(deviceType)
        }
    }

    /**
     * Toggles between built-in Speakerphone and Earpiece (or available non-speaker fallback).
     * Returns `true` when the route change was applied.
     */
    fun toggleSpeakerphone(): Boolean {
        val isSpeaker = activeCommunicationDeviceType == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER ||
            _routingState.value.isSpeakerActive
        return if (isSpeaker) {
            if (selectRoute(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE)) {
                true
            } else {
                val fallback = _routingState.value.availableRoutes
                    .firstOrNull { it.deviceType != AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                fallback != null && selectRoute(fallback.deviceType, fallback.endpointId)
            }
        } else {
            selectRoute(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        }
    }

    private fun selectRouteApi31(
        deviceType: Int,
        endpointId: String? = null,
    ): Boolean {
        val devices = queryCommunicationDescriptors()
        val normalizedEndpointId = endpointId?.trim()?.takeIf { it.isNotEmpty() }
        val targetDevice = if (normalizedEndpointId != null) {
            devices.firstOrNull { it.type == deviceType && it.endpointId == normalizedEndpointId }
                ?: return false
        } else {
            devices.firstOrNull { it.type == deviceType } ?: return false
        }
        val resolvedEndpointId = normalizedEndpointId ?: targetDevice.endpointId
        val applied = runCatching {
            applyCommunicationDevice(deviceType, resolvedEndpointId)
        }.getOrDefault(false)
        if (!applied) return false
        userPreferredDeviceType = deviceType
        userPreferredEndpointId = resolvedEndpointId
        activeCommunicationDeviceType = deviceType
        activeCommunicationEndpointId = resolvedEndpointId
        observedHeadsetDeviceTypes = devices.asSequence()
            .map { it.type }
            .filter { isHeadsetDeviceType(it) }
            .toSet()
        publishRoutingState(
            devices = devices,
            activeType = deviceType,
            activeEndpointId = resolvedEndpointId,
        )
        return true
    }

    private fun selectRouteLegacy(deviceType: Int): Boolean {
        val devices = runCatching { bridge.getAvailableOutputDeviceDescriptors() }.getOrDefault(emptyList())
        val outputs = devices.map { it.type }
        when (deviceType) {
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> {
                stopBluetoothScoIfActive()
                val _ = runCatching { bridge.setSpeakerphoneOn(true) }
            }

            AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> {
                stopBluetoothScoIfActive()
                val _ = runCatching { bridge.setSpeakerphoneOn(false) }
            }

            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> {
                if (AudioDeviceInfo.TYPE_BLUETOOTH_SCO !in outputs || !bridge.isBluetoothScoAvailableOffCall()) {
                    return false
                }
                val wasSpeakerActive = activeCommunicationDeviceType == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                val _ = runCatching { bridge.setSpeakerphoneOn(false) }
                if (!tryStartBluetoothSco()) {
                    if (wasSpeakerActive) {
                        val _ = runCatching { bridge.setSpeakerphoneOn(true) }
                    }
                    return false
                }
            }

            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            -> {
                if (deviceType !in outputs) return false
                stopBluetoothScoIfActive()
                val _ = runCatching { bridge.setSpeakerphoneOn(false) }
            }

            else -> return false
        }
        userPreferredDeviceType = deviceType
        userPreferredEndpointId = null
        activeCommunicationDeviceType = deviceType
        activeCommunicationEndpointId = null
        val hasBtSco = AudioDeviceInfo.TYPE_BLUETOOTH_SCO in outputs && bridge.isBluetoothScoAvailableOffCall()
        observedHeadsetDeviceTypes = legacyHeadsetDeviceTypes(outputs, hasBtSco)
        publishRoutingState(devices = devices, activeType = deviceType)
        return true
    }

    private fun tryStartBluetoothSco(): Boolean {
        if (!scoRequested) {
            if (runCatching { bridge.startBluetoothSco() }.isFailure) {
                scoRequested = false
                return false
            }
            scoRequested = true
        }
        if (runCatching { bridge.setBluetoothScoOn(true) }.isFailure) {
            scoRequested = false
            val _ = runCatching { bridge.setBluetoothScoOn(false) }
            val _ = runCatching { bridge.stopBluetoothSco() }
            return false
        }
        return true
    }

    private fun stopBluetoothScoIfActive() {
        if (scoRequested) {
            scoRequested = false
            val _ = runCatching { bridge.setBluetoothScoOn(false) }
            val _ = runCatching { bridge.stopBluetoothSco() }
        } else {
            val _ = runCatching { bridge.setBluetoothScoOn(false) }
        }
    }

    /** Abandon audio focus, unregister all receivers/listeners, and restore prior audio mode and routing. Idempotent. */
    fun release() {
        releaseInternal(externalLoss = false)
    }

    private fun suspendRoutingAndMode() {
        val modeToRestore: Int
        val speakerphoneToRestore: Boolean
        val shouldStopSco: Boolean
        synchronized(stateLock) {
            if (routingSuspended) return
            routingSuspended = true
            activeCommunicationDeviceType = null
            activeCommunicationEndpointId = null
            modeToRestore = previousAudioMode
            speakerphoneToRestore = previousSpeakerphoneOn
            shouldStopSco = scoRequested
            if (sdkInt < Build.VERSION_CODES.S && shouldStopSco) {
                scoRequested = false
            }
        }
        if (sdkInt >= Build.VERSION_CODES.S) {
            val _ = runCatching { bridge.clearCommunicationDevice() }
        } else {
            if (shouldStopSco) {
                val _ = runCatching { bridge.setBluetoothScoOn(false) }
                val _ = runCatching { bridge.stopBluetoothSco() }
            }
            val _ = runCatching { bridge.setSpeakerphoneOn(speakerphoneToRestore) }
        }
        setAudioMode(modeToRestore)
        publishRoutingState(devices = emptyList(), activeType = null)
    }

    private fun releaseRawAudioManagerResources(externalLoss: Boolean) {
        val wasSuspended = synchronized(stateLock) {
            rawFocusActive = false
            routingSuspended
        }
        val _ = runCatching { bridge.unregisterAudioBecomingNoisyReceiver() }
        val _ = runCatching { bridge.unregisterAudioDeviceCallback() }
        if (sdkInt >= Build.VERSION_CODES.S) {
            val _ = runCatching { bridge.unregisterCommunicationDeviceListener() }
        } else {
            val _ = runCatching { bridge.unregisterScoStateReceiver() }
        }
        suspendRoutingAndMode()
        if (wasSuspended) {
            publishRoutingState(devices = emptyList(), activeType = null)
        }
        synchronized(stateLock) {
            routingSuspended = false
        }
        val _ = runCatching { bridge.abandonAudioFocus(externalLoss = externalLoss) }
    }

    private fun releaseInternal(externalLoss: Boolean) {
        val shouldReleaseRaw: Boolean
        val shouldNotifyTelecomInactive: Boolean
        synchronized(stateLock) {
            if (!acquired.compareAndSet(true, false)) return
            stateGeneration++
            isFocusDucked = false
            userPreferredDeviceType = null
            userPreferredEndpointId = null
            observedHeadsetDeviceTypes = null
            shouldReleaseRaw = rawFocusActive
            if (shouldReleaseRaw) {
                rawFocusActive = false
            } else {
                routingSuspended = false
                activeCommunicationDeviceType = null
                activeCommunicationEndpointId = null
            }
            shouldNotifyTelecomInactive = telecomManaged
        }
        if (shouldReleaseRaw) {
            releaseRawAudioManagerResources(externalLoss = externalLoss)
        } else {
            publishRoutingState(devices = emptyList(), activeType = null)
        }
        if (shouldNotifyTelecomInactive) {
            val _ = runCatching { bridge.setTelecomVoiceActive(false) }
        }
    }

    private fun setAudioMode(mode: Int) {
        val _ = runCatching { bridge.setMode(mode) }
        val _ = runCatching { onAudioModeChanged() }
    }

    internal fun onAudioFocusChange(focusChange: Int) {
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                synchronized(stateLock) {
                    if (!acquired.get() || telecomManaged) return
                    isFocusDucked = false
                    isFocusMuted = true
                }
                onFocusSuspended()
                suspendRoutingAndMode()
            }

            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                synchronized(stateLock) {
                    if (!acquired.get() || telecomManaged) return
                    isFocusDucked = true
                }
            }

            AudioManager.AUDIOFOCUS_GAIN -> {
                val shouldRestore = synchronized(stateLock) {
                    if (!acquired.get() || telecomManaged) return
                    val restore = isFocusMuted || routingSuspended
                    isFocusDucked = false
                    if (restore) {
                        isFocusMuted = false
                        routingSuspended = false
                    }
                    restore
                }
                if (shouldRestore) {
                    setAudioMode(AudioManager.MODE_IN_COMMUNICATION)
                    if (sdkInt >= Build.VERSION_CODES.S) {
                        refreshCommunicationRouting()
                    } else {
                        refreshLegacyRouting()
                    }
                    onFocusRestored()
                }
            }

            AudioManager.AUDIOFOCUS_LOSS -> {
                synchronized(stateLock) {
                    if (!acquired.get() || telecomManaged) return
                    isFocusDucked = false
                    isFocusMuted = true
                }
                onFocusSuspended()
                releaseInternal(externalLoss = true)
                if (onFocusLostPermanently !== onFocusSuspended) {
                    onFocusLostPermanently()
                }
            }
        }
    }

    internal fun onAudioBecomingNoisy() {
        if (!acquired.get() || isFocusMuted) return
        if (isHeadsetDeviceType(userPreferredDeviceType)) {
            userPreferredDeviceType = null
            userPreferredEndpointId = null
        }
        if (sdkInt >= Build.VERSION_CODES.S) {
            refreshCommunicationRouting()
        } else {
            if (scoRequested) {
                scoRequested = false
                val _ = runCatching { bridge.setBluetoothScoOn(false) }
                val _ = runCatching { bridge.stopBluetoothSco() }
            }
            val devices = runCatching { bridge.getAvailableOutputDeviceDescriptors() }.getOrDefault(emptyList())
            val outputs = devices.map { it.type }
            val hasBtSco = AudioDeviceInfo.TYPE_BLUETOOTH_SCO in outputs && bridge.isBluetoothScoAvailableOffCall()
            observedHeadsetDeviceTypes = legacyHeadsetDeviceTypes(outputs, hasBtSco)
            val fallback = if (userPreferredDeviceType == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) {
                AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
            } else if (userPreferredDeviceType == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE) {
                AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
            } else {
                selectLegacyFallbackDeviceType(outputs, defaultHandheldSpeaker)
            }
            val _ = runCatching { bridge.setSpeakerphoneOn(fallback == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) }
            activeCommunicationDeviceType = fallback
            publishRoutingState(devices = devices, activeType = fallback)
        }
    }

    internal fun onScoAudioStateUpdated(
        state: Int,
        isInitialSticky: Boolean = false,
    ) {
        if (isInitialSticky || !acquired.get() || isFocusMuted || sdkInt >= Build.VERSION_CODES.S) return
        val devices = runCatching { bridge.getAvailableOutputDeviceDescriptors() }.getOrDefault(emptyList())
        when (state) {
            LegacyAudioApi26To30.SCO_AUDIO_STATE_CONNECTED -> {
                val userPref = userPreferredDeviceType
                if (userPref == null || userPref == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) {
                    val _ = runCatching { bridge.setSpeakerphoneOn(false) }
                    val _ = runCatching { bridge.setBluetoothScoOn(true) }
                    activeCommunicationDeviceType = AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                    publishRoutingState(devices = devices, activeType = AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
                }
            }

            LegacyAudioApi26To30.SCO_AUDIO_STATE_DISCONNECTED -> {
                if (scoRequested) {
                    scoRequested = false
                    val _ = runCatching { bridge.setBluetoothScoOn(false) }
                    val _ = runCatching { bridge.stopBluetoothSco() }
                } else {
                    val _ = runCatching { bridge.setBluetoothScoOn(false) }
                }
                if (userPreferredDeviceType == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) {
                    userPreferredDeviceType = null
                    userPreferredEndpointId = null
                }
                val outputs = devices.map { it.type }
                val fallback = if (userPreferredDeviceType == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) {
                    AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                } else if (userPreferredDeviceType == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE) {
                    AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
                } else {
                    selectLegacyFallbackDeviceType(outputs, defaultHandheldSpeaker)
                }
                val _ = runCatching { bridge.setSpeakerphoneOn(fallback == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) }
                activeCommunicationDeviceType = fallback
                publishRoutingState(devices = devices, activeType = fallback)
            }
        }
    }

    private fun queryCommunicationDescriptors(): List<AudioDeviceDescriptor> {
        val descriptors = runCatching { bridge.getAvailableCommunicationDeviceDescriptors() }.getOrDefault(emptyList())
        if (descriptors.isNotEmpty()) return descriptors
        return runCatching { bridge.getAvailableCommunicationDeviceTypes() }
            .getOrDefault(emptyList())
            .map { AudioDeviceDescriptor(it) }
    }

    private fun queryOutputDescriptors(): List<AudioDeviceDescriptor> {
        val descriptors = runCatching { bridge.getAvailableOutputDeviceDescriptors() }.getOrDefault(emptyList())
        if (descriptors.isNotEmpty()) return descriptors
        return runCatching { bridge.getAvailableOutputDeviceTypes() }
            .getOrDefault(emptyList())
            .map { AudioDeviceDescriptor(it) }
    }

    private fun reconcileHeadsetObservation(currentHeadsets: Set<Int>) {
        val previousHeadsets = observedHeadsetDeviceTypes
        if (previousHeadsets != null &&
            currentHeadsets.any { it !in previousHeadsets } &&
            isHandheldDeviceType(userPreferredDeviceType)
        ) {
            userPreferredDeviceType = null
            userPreferredEndpointId = null
        }
        observedHeadsetDeviceTypes = currentHeadsets
    }

    private fun legacyHeadsetDeviceTypes(
        outputs: List<Int>,
        hasBtSco: Boolean,
    ): Set<Int> = outputs.asSequence()
        .filter { type ->
            isHeadsetDeviceType(type) && (type != AudioDeviceInfo.TYPE_BLUETOOTH_SCO || hasBtSco)
        }
        .toSet()

    private fun buildCommunicationCandidateOrder(
        availableTypes: Set<Int>,
        preferredType: Int?,
        defaultHandheldSpeaker: Boolean,
    ): List<Int> {
        val priority = if (defaultHandheldSpeaker) {
            COMMUNICATION_DEVICE_PRIORITY_SPEAKER_DEFAULT
        } else {
            COMMUNICATION_DEVICE_PRIORITY
        }
        return buildList {
            if (preferredType != null && preferredType in availableTypes) {
                add(preferredType)
            }
            for (type in priority) {
                if (type in availableTypes && type != preferredType) {
                    add(type)
                }
            }
        }
    }

    fun refreshCommunicationRouting() {
        if (telecomManaged || !acquired.get() || isFocusMuted || sdkInt < Build.VERSION_CODES.S) return
        val devices = queryCommunicationDescriptors()
        val types = devices.map { it.type }
        val availableTypeSet = types.toSet()
        reconcileHeadsetObservation(availableTypeSet.filterTo(LinkedHashSet()) { isHeadsetDeviceType(it) })

        val userPref = userPreferredDeviceType
        val userPrefEndpointId = userPreferredEndpointId
        if (userPref != null && userPref !in availableTypeSet) {
            userPreferredDeviceType = null
            userPreferredEndpointId = null
        } else if (userPref != null && userPrefEndpointId != null &&
            devices.none { it.type == userPref && it.endpointId == userPrefEndpointId }
        ) {
            userPreferredEndpointId = null
        }
        val candidates = buildCommunicationCandidateOrder(
            availableTypes = availableTypeSet,
            preferredType = userPreferredDeviceType,
            defaultHandheldSpeaker = defaultHandheldSpeaker,
        )

        var selected: Int? = null
        var selectedEndpointId: String? = null
        for (candidate in candidates) {
            val candidateEndpointId = if (candidate == userPreferredDeviceType) {
                userPreferredEndpointId
            } else {
                null
            }
            val applied = runCatching {
                applyCommunicationDevice(candidate, candidateEndpointId)
            }.getOrDefault(false)
            if (applied) {
                selected = candidate
                selectedEndpointId = candidateEndpointId ?: devices.firstOrNull { it.type == candidate }?.endpointId
                break
            }
            if (userPreferredDeviceType == candidate) {
                userPreferredDeviceType = null
                userPreferredEndpointId = null
            }
        }

        if (selected != null) {
            activeCommunicationDeviceType = selected
            activeCommunicationEndpointId = selectedEndpointId
        } else {
            val _ = runCatching { bridge.clearCommunicationDevice() }
            activeCommunicationDeviceType = null
            activeCommunicationEndpointId = null
        }
        publishRoutingState(
            devices = devices,
            activeType = activeCommunicationDeviceType,
            activeEndpointId = activeCommunicationEndpointId,
        )
    }

    fun refreshLegacyRouting() {
        if (telecomManaged || !acquired.get() || isFocusMuted || sdkInt >= Build.VERSION_CODES.S) return
        val devices = queryOutputDescriptors()
        val outputs = devices.map { it.type }
        val hasBtSco = AudioDeviceInfo.TYPE_BLUETOOTH_SCO in outputs && bridge.isBluetoothScoAvailableOffCall()
        reconcileHeadsetObservation(legacyHeadsetDeviceTypes(outputs, hasBtSco))
        val userPref = userPreferredDeviceType
        val resolvedUserPref = when (userPref) {
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
            AudioDeviceInfo.TYPE_BUILTIN_EARPIECE,
            -> userPref

            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> if (hasBtSco) userPref else null

            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            -> if (userPref in outputs) userPref else null

            else -> null
        }
        if (userPref != null && resolvedUserPref == null) {
            userPreferredDeviceType = null
        }
        var target = resolvedUserPref ?: if (hasBtSco) {
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO
        } else {
            selectLegacyFallbackDeviceType(outputs, defaultHandheldSpeaker)
        }
        if (target == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) {
            val _ = runCatching { bridge.setSpeakerphoneOn(false) }
            if (!tryStartBluetoothSco()) {
                if (userPreferredDeviceType == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) {
                    userPreferredDeviceType = null
                }
                target = selectLegacyFallbackDeviceType(outputs, defaultHandheldSpeaker)
            }
        }
        when (target) {
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> Unit

            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> {
                if (scoRequested) {
                    scoRequested = false
                    val _ = runCatching { bridge.setBluetoothScoOn(false) }
                    val _ = runCatching { bridge.stopBluetoothSco() }
                }
                val _ = runCatching { bridge.setSpeakerphoneOn(true) }
            }

            else -> {
                if (scoRequested) {
                    scoRequested = false
                    val _ = runCatching { bridge.setBluetoothScoOn(false) }
                    val _ = runCatching { bridge.stopBluetoothSco() }
                }
                val _ = runCatching { bridge.setSpeakerphoneOn(false) }
            }
        }
        activeCommunicationDeviceType = target
        publishRoutingState(devices = devices, activeType = target)
    }

    private fun applyCommunicationDevice(
        type: Int,
        endpointId: String?,
    ): Boolean {
        val normalizedEndpointId = endpointId?.trim()?.takeIf { it.isNotEmpty() }
        return if (normalizedEndpointId != null) {
            bridge.setCommunicationDevice(type, normalizedEndpointId)
        } else {
            bridge.setCommunicationDeviceByType(type)
        }
    }

    private fun publishRoutingState(
        devices: List<AudioDeviceDescriptor>,
        activeType: Int?,
        activeEndpointId: String? = null,
    ) {
        val routes = buildAvailableRoutes(devices)
        val normalizedEndpointId = activeEndpointId?.trim()?.takeIf { it.isNotEmpty() }
        val activeRoute = activeType?.let { type ->
            (
                if (normalizedEndpointId != null) {
                    routes.firstOrNull { it.endpointId == normalizedEndpointId && it.deviceType == type }
                } else {
                    null
                }
                )
                ?: routes.firstOrNull { it.deviceType == type }
                ?: routeKindForDeviceType(type)?.let { kind ->
                    VoiceAudioRoute(
                        deviceType = type,
                        kind = kind,
                        endpointId = normalizedEndpointId,
                    )
                }
        }
        _routingState.value = VoiceAudioRoutingState(
            availableRoutes = routes,
            activeRoute = activeRoute,
            userPreferredDeviceType = userPreferredDeviceType,
            defaultHandheldSpeaker = defaultHandheldSpeaker,
        )
    }

    data class AudioDeviceDescriptor(
        val type: Int,
        val productName: String? = null,
        val endpointId: String? = null,
    )

    interface AudioBridge {
        fun getMode(): Int
        fun setMode(mode: Int)
        fun isSpeakerphoneOn(): Boolean
        fun setSpeakerphoneOn(on: Boolean)
        fun requestAudioFocus(onFocusChange: (Int) -> Unit): Int
        fun abandonAudioFocus()
        fun abandonAudioFocus(externalLoss: Boolean) = abandonAudioFocus()
        fun setTelecomVoiceActive(active: Boolean) = Unit
        fun setTelecomVoiceHeld(held: Boolean) = Unit
        fun getAvailableCommunicationDeviceTypes(): List<Int>
        fun getAvailableCommunicationDeviceDescriptors(): List<AudioDeviceDescriptor> = getAvailableCommunicationDeviceTypes().map { AudioDeviceDescriptor(it) }
        fun setCommunicationDeviceByType(type: Int): Boolean
        fun setCommunicationDevice(type: Int, endpointId: String? = null): Boolean = setCommunicationDeviceByType(type)
        fun clearCommunicationDevice()
        fun registerCommunicationDeviceListener(onChanged: (Int?) -> Unit)
        fun registerCommunicationDeviceDescriptorListener(onChanged: (AudioDeviceDescriptor?) -> Unit) {
            registerCommunicationDeviceListener { type ->
                onChanged(type?.let { AudioDeviceDescriptor(type = it) })
            }
        }
        fun unregisterCommunicationDeviceListener()
        fun getAvailableOutputDeviceTypes(): List<Int>
        fun getAvailableOutputDeviceDescriptors(): List<AudioDeviceDescriptor> = getAvailableOutputDeviceTypes().map { AudioDeviceDescriptor(it) }
        fun isBluetoothScoAvailableOffCall(): Boolean
        fun startBluetoothSco()
        fun stopBluetoothSco()
        fun setBluetoothScoOn(on: Boolean)
        fun registerAudioDeviceCallback(onDevicesChanged: () -> Unit)
        fun unregisterAudioDeviceCallback()
        fun registerAudioBecomingNoisyReceiver(onNoisy: () -> Unit)
        fun unregisterAudioBecomingNoisyReceiver()
        fun registerScoStateReceiver(onScoState: (Int, Boolean) -> Unit)
        fun unregisterScoStateReceiver()
    }

    private class AndroidAudioBridge(
        private val appContext: Context,
        private val coordinator: AppAudioFocusCoordinator? = null,
    ) : AudioBridge {
        private val audioManager: AudioManager? =
            appContext.getSystemService(AudioManager::class.java)

        private val focusLock = Any()
        private var focusRequest: AudioFocusRequest? = null
        private var noisyReceiver: BroadcastReceiver? = null
        private var scoReceiver: BroadcastReceiver? = null
        private var deviceCallback: AudioDeviceCallback? = null
        private var commDeviceListener: Any? = null

        override fun getMode(): Int = audioManager?.mode ?: AudioManager.MODE_NORMAL

        override fun setMode(mode: Int) {
            audioManager?.mode = mode
        }

        override fun isSpeakerphoneOn(): Boolean = LegacyAudioApi26To30.isSpeakerphoneOn(audioManager)

        override fun setSpeakerphoneOn(on: Boolean) {
            LegacyAudioApi26To30.setSpeakerphoneOn(audioManager, on)
        }

        override fun requestAudioFocus(onFocusChange: (Int) -> Unit): Int {
            if (coordinator != null) {
                return coordinator.requestVoiceFocus(this, onFocusChange)
            }
            val am = audioManager ?: return AudioManager.AUDIOFOCUS_REQUEST_FAILED
            val previous = synchronized(focusLock) {
                val existing = focusRequest
                focusRequest = null
                existing
            }
            if (previous != null) {
                val _ = am.abandonAudioFocusRequest(previous)
            }
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                .setAudioAttributes(attrs)
                .setAcceptsDelayedFocusGain(false)
                .setOnAudioFocusChangeListener { change -> onFocusChange(change) }
                .build()
            synchronized(focusLock) {
                focusRequest = req
            }
            val result = try {
                am.requestAudioFocus(req)
            } catch (t: Throwable) {
                synchronized(focusLock) {
                    if (focusRequest === req) {
                        focusRequest = null
                    }
                }
                throw t
            }
            if (result != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                synchronized(focusLock) {
                    if (focusRequest === req) {
                        focusRequest = null
                    }
                }
            }
            return result
        }

        override fun abandonAudioFocus() {
            abandonAudioFocus(externalLoss = false)
        }

        override fun abandonAudioFocus(externalLoss: Boolean) {
            if (coordinator != null) {
                coordinator.abandonVoiceFocus(this, externalLoss = externalLoss)
                return
            }
            val req = synchronized(focusLock) {
                val existing = focusRequest
                focusRequest = null
                existing
            } ?: return
            val _ = audioManager?.abandonAudioFocusRequest(req)
        }

        override fun setTelecomVoiceActive(active: Boolean) {
            coordinator?.setTelecomVoiceActive(active)
        }

        override fun setTelecomVoiceHeld(held: Boolean) {
            coordinator?.setTelecomVoiceHeld(held)
        }

        override fun getAvailableCommunicationDeviceTypes(): List<Int> = getAvailableCommunicationDeviceDescriptors().map { it.type }

        override fun getAvailableCommunicationDeviceDescriptors(): List<AudioDeviceDescriptor> {
            val am = audioManager ?: return emptyList()
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                getAvailableCommunicationDevicesApi31(am)
            } else {
                emptyList()
            }
        }

        @RequiresApi(Build.VERSION_CODES.S)
        private fun getAvailableCommunicationDevicesApi31(am: AudioManager): List<AudioDeviceDescriptor> = am.availableCommunicationDevices.map { device ->
            AudioDeviceDescriptor(
                type = device.type,
                productName = device.productName?.toString()?.trim()?.takeIf { it.isNotEmpty() },
                endpointId = device.id.toString(),
            )
        }

        override fun setCommunicationDeviceByType(type: Int): Boolean = setCommunicationDevice(type, endpointId = null)

        override fun setCommunicationDevice(type: Int, endpointId: String?): Boolean {
            val am = audioManager ?: return false
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setCommunicationDeviceApi31(am, type, endpointId)
            } else {
                false
            }
        }

        @RequiresApi(Build.VERSION_CODES.S)
        private fun setCommunicationDeviceApi31(
            am: AudioManager,
            type: Int,
            endpointId: String?,
        ): Boolean {
            val normalizedEndpointId = endpointId?.trim()?.takeIf { it.isNotEmpty() }
            val device = if (normalizedEndpointId != null) {
                am.availableCommunicationDevices.firstOrNull {
                    it.id.toString() == normalizedEndpointId && it.type == type
                } ?: return false
            } else {
                am.availableCommunicationDevices.firstOrNull { it.type == type } ?: return false
            }
            return am.setCommunicationDevice(device)
        }

        override fun clearCommunicationDevice() {
            val am = audioManager ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                clearCommunicationDeviceApi31(am)
            }
        }

        @RequiresApi(Build.VERSION_CODES.S)
        private fun clearCommunicationDeviceApi31(am: AudioManager) {
            am.clearCommunicationDevice()
        }

        override fun registerCommunicationDeviceListener(onChanged: (Int?) -> Unit) {
            registerCommunicationDeviceDescriptorListener { descriptor ->
                onChanged(descriptor?.type)
            }
        }

        override fun registerCommunicationDeviceDescriptorListener(onChanged: (AudioDeviceDescriptor?) -> Unit) {
            val am = audioManager ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                registerCommunicationDeviceListenerApi31(am, onChanged)
            }
        }

        @RequiresApi(Build.VERSION_CODES.S)
        private fun registerCommunicationDeviceListenerApi31(
            am: AudioManager,
            onChanged: (AudioDeviceDescriptor?) -> Unit,
        ) {
            unregisterCommunicationDeviceListenerApi31(am)
            val listener = AudioManager.OnCommunicationDeviceChangedListener { device ->
                onChanged(
                    device?.let {
                        AudioDeviceDescriptor(
                            type = it.type,
                            productName = it.productName?.toString()?.trim()?.takeIf { n -> n.isNotEmpty() },
                            endpointId = it.id.toString(),
                        )
                    },
                )
            }
            commDeviceListener = listener
            am.addOnCommunicationDeviceChangedListener(appContext.mainExecutor, listener)
        }

        override fun unregisterCommunicationDeviceListener() {
            val am = audioManager ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                unregisterCommunicationDeviceListenerApi31(am)
            }
        }

        @RequiresApi(Build.VERSION_CODES.S)
        private fun unregisterCommunicationDeviceListenerApi31(am: AudioManager) {
            val listener = commDeviceListener as? AudioManager.OnCommunicationDeviceChangedListener ?: return
            commDeviceListener = null
            am.removeOnCommunicationDeviceChangedListener(listener)
        }

        override fun getAvailableOutputDeviceTypes(): List<Int> = getAvailableOutputDeviceDescriptors().map { it.type }

        override fun getAvailableOutputDeviceDescriptors(): List<AudioDeviceDescriptor> {
            val am = audioManager ?: return emptyList()
            return am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { device ->
                AudioDeviceDescriptor(
                    type = device.type,
                    productName = device.productName?.toString()?.trim()?.takeIf { it.isNotEmpty() },
                )
            }
        }

        override fun isBluetoothScoAvailableOffCall(): Boolean = LegacyAudioApi26To30.isBluetoothScoAvailableOffCall(audioManager)

        override fun startBluetoothSco() {
            LegacyAudioApi26To30.startBluetoothSco(audioManager)
        }

        override fun stopBluetoothSco() {
            LegacyAudioApi26To30.stopBluetoothSco(audioManager)
        }

        override fun setBluetoothScoOn(on: Boolean) {
            LegacyAudioApi26To30.setBluetoothScoOn(audioManager, on)
        }

        override fun registerAudioDeviceCallback(onDevicesChanged: () -> Unit) {
            val am = audioManager ?: return
            unregisterAudioDeviceCallback()
            val cb = object : AudioDeviceCallback() {
                override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                    onDevicesChanged()
                }

                override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                    onDevicesChanged()
                }
            }
            deviceCallback = cb
            am.registerAudioDeviceCallback(cb, null)
        }

        override fun unregisterAudioDeviceCallback() {
            val cb = deviceCallback ?: return
            deviceCallback = null
            audioManager?.unregisterAudioDeviceCallback(cb)
        }

        override fun registerAudioBecomingNoisyReceiver(onNoisy: () -> Unit) {
            unregisterAudioBecomingNoisyReceiver()
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                        onNoisy()
                    }
                }
            }
            noisyReceiver = receiver
            ContextCompat.registerReceiver(
                appContext,
                receiver,
                IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        }

        override fun unregisterAudioBecomingNoisyReceiver() {
            val receiver = noisyReceiver ?: return
            noisyReceiver = null
            appContext.unregisterReceiver(receiver)
        }

        override fun registerScoStateReceiver(onScoState: (Int, Boolean) -> Unit) {
            unregisterScoStateReceiver()
            scoReceiver = LegacyAudioApi26To30.registerScoStateReceiver(appContext, onScoState)
        }

        override fun unregisterScoStateReceiver() {
            val receiver = scoReceiver ?: return
            scoReceiver = null
            appContext.unregisterReceiver(receiver)
        }
    }

    companion object {
        @SuppressLint("InlinedApi")
        val COMMUNICATION_DEVICE_PRIORITY: List<Int> = listOf(
            AudioDeviceInfo.TYPE_HEARING_AID,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_BLE_SPEAKER,
            AudioDeviceInfo.TYPE_BUILTIN_EARPIECE,
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
        )

        @SuppressLint("InlinedApi")
        private val COMMUNICATION_DEVICE_PRIORITY_SPEAKER_DEFAULT: List<Int> = listOf(
            AudioDeviceInfo.TYPE_HEARING_AID,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_BLE_SPEAKER,
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
            AudioDeviceInfo.TYPE_BUILTIN_EARPIECE,
        )

        @SuppressLint("InlinedApi")
        private val ROUTE_DISPLAY_ORDER: List<Int> = listOf(
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
            AudioDeviceInfo.TYPE_BUILTIN_EARPIECE,
            AudioDeviceInfo.TYPE_HEARING_AID,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLE_SPEAKER,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        )

        @SuppressLint("InlinedApi")
        fun routeKindForDeviceType(deviceType: Int): VoiceAudioRouteKind? = when (deviceType) {
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> VoiceAudioRouteKind.SPEAKER

            AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> VoiceAudioRouteKind.EARPIECE

            AudioDeviceInfo.TYPE_HEARING_AID -> VoiceAudioRouteKind.HEARING_AID

            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLE_SPEAKER,
            -> VoiceAudioRouteKind.BLUETOOTH

            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_USB_DEVICE,
            -> VoiceAudioRouteKind.USB_HEADSET

            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            -> VoiceAudioRouteKind.WIRED_HEADSET

            else -> null
        }

        @SuppressLint("InlinedApi")
        fun isHeadsetDeviceType(deviceType: Int?): Boolean {
            if (deviceType == null || deviceType == AudioDeviceInfo.TYPE_BLE_SPEAKER) return false
            val kind = routeKindForDeviceType(deviceType) ?: return false
            return kind == VoiceAudioRouteKind.BLUETOOTH ||
                kind == VoiceAudioRouteKind.HEARING_AID ||
                kind == VoiceAudioRouteKind.WIRED_HEADSET ||
                kind == VoiceAudioRouteKind.USB_HEADSET
        }

        private fun isHandheldDeviceType(deviceType: Int?): Boolean = deviceType == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER ||
            deviceType == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE

        internal fun buildAvailableRoutes(devices: List<AudioDeviceDescriptor>): List<VoiceAudioRoute> {
            val byKey = LinkedHashMap<Pair<Int, String?>, VoiceAudioRoute>()
            for (device in devices) {
                val kind = routeKindForDeviceType(device.type) ?: continue
                val isHandheld = kind == VoiceAudioRouteKind.SPEAKER || kind == VoiceAudioRouteKind.EARPIECE
                val cleanEndpointId = device.endpointId?.trim()?.takeIf { it.isNotEmpty() }
                val key = device.type to if (isHandheld) null else cleanEndpointId
                val existing = byKey[key]
                val cleanName = if (isHandheld) {
                    null
                } else {
                    device.productName?.trim()?.takeIf { it.isNotEmpty() }
                }
                if (existing == null || (existing.productName == null && cleanName != null)) {
                    byKey[key] = VoiceAudioRoute(
                        deviceType = device.type,
                        kind = kind,
                        productName = cleanName,
                        endpointId = cleanEndpointId ?: existing?.endpointId,
                    )
                }
            }
            val routesByType = byKey.values.groupBy { it.deviceType }
            return ROUTE_DISPLAY_ORDER.flatMap { routesByType[it].orEmpty() }
        }

        @SuppressLint("InlinedApi")
        fun sanitizeRestorableAudioMode(mode: Int): Int = when (mode) {
            AudioManager.MODE_IN_COMMUNICATION,
            AudioManager.MODE_IN_CALL,
            AudioManager.MODE_RINGTONE,
            AudioManager.MODE_CALL_SCREENING,
            -> AudioManager.MODE_NORMAL

            else -> mode
        }

        fun selectPreferredDeviceType(
            availableTypes: Collection<Int>,
            defaultHandheldSpeaker: Boolean = false,
        ): Int? {
            val priority = if (defaultHandheldSpeaker) {
                COMMUNICATION_DEVICE_PRIORITY_SPEAKER_DEFAULT
            } else {
                COMMUNICATION_DEVICE_PRIORITY
            }
            return priority.firstOrNull { it in availableTypes }
        }

        fun selectLegacyFallbackDeviceType(
            availableTypes: Collection<Int>,
            defaultHandheldSpeaker: Boolean = false,
        ): Int = when {
            AudioDeviceInfo.TYPE_WIRED_HEADSET in availableTypes -> AudioDeviceInfo.TYPE_WIRED_HEADSET
            AudioDeviceInfo.TYPE_USB_HEADSET in availableTypes -> AudioDeviceInfo.TYPE_USB_HEADSET
            AudioDeviceInfo.TYPE_USB_DEVICE in availableTypes -> AudioDeviceInfo.TYPE_USB_DEVICE
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES in availableTypes -> AudioDeviceInfo.TYPE_WIRED_HEADPHONES
            defaultHandheldSpeaker -> AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
            else -> AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
        }
    }
}

/**
 * Isolates deprecated API 26–30 speakerphone and Bluetooth SCO APIs into a single suppressed helper.
 *
 * API 31+ voice routing uses `AudioManager.setCommunicationDevice`, `OnCommunicationDeviceChangedListener`,
 * and `AudioDeviceCallback` exclusively and never invokes these helpers.
 */
@Suppress("DEPRECATION")
object LegacyAudioApi26To30 {
    const val SCO_AUDIO_STATE_CONNECTED: Int = AudioManager.SCO_AUDIO_STATE_CONNECTED
    const val SCO_AUDIO_STATE_DISCONNECTED: Int = AudioManager.SCO_AUDIO_STATE_DISCONNECTED

    fun isSpeakerphoneOn(audioManager: AudioManager?): Boolean = audioManager?.isSpeakerphoneOn ?: false

    fun setSpeakerphoneOn(audioManager: AudioManager?, on: Boolean) {
        audioManager?.isSpeakerphoneOn = on
    }

    fun isBluetoothScoAvailableOffCall(audioManager: AudioManager?): Boolean = audioManager?.isBluetoothScoAvailableOffCall ?: false

    fun startBluetoothSco(audioManager: AudioManager?) {
        audioManager?.startBluetoothSco()
    }

    fun stopBluetoothSco(audioManager: AudioManager?) {
        audioManager?.stopBluetoothSco()
    }

    fun setBluetoothScoOn(audioManager: AudioManager?, on: Boolean) {
        audioManager?.isBluetoothScoOn = on
    }

    fun registerScoStateReceiver(
        appContext: Context,
        onScoState: (Int, Boolean) -> Unit,
    ): BroadcastReceiver {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (isInitialStickyBroadcast) return
                if (intent?.action == AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED) {
                    val state = intent.getIntExtra(
                        AudioManager.EXTRA_SCO_AUDIO_STATE,
                        AudioManager.SCO_AUDIO_STATE_DISCONNECTED,
                    )
                    onScoState(state, false)
                }
            }
        }
        ContextCompat.registerReceiver(
            appContext,
            receiver,
            IntentFilter(AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        return receiver
    }
}

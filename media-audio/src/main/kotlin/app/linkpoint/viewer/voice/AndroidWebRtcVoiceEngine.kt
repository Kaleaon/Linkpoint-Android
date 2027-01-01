package app.linkpoint.viewer.voice

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.voice.IceServerConfig
import app.linkpoint.core.voice.LocalMicMeterState
import app.linkpoint.core.voice.VoiceCandidate
import app.linkpoint.core.voice.VoiceDataChannel
import app.linkpoint.core.voice.VoiceDataChannelListener
import app.linkpoint.core.voice.VoiceEngine
import app.linkpoint.core.voice.VoiceException
import app.linkpoint.core.voice.VoicePeerConnection
import app.linkpoint.core.voice.VoicePeerListener
import app.linkpoint.core.voice.VoiceProcessingSettings
import app.linkpoint.core.voice.VoiceTransportStats
import app.linkpoint.viewer.audio.AppAudioFocusCoordinator
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.AudioTrackSink
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.RtpSender
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.audio.JavaAudioDeviceModule
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Callback receiving decoded remote WebRTC audio PCM frames when live captions are opted in.
 * Invoked directly on WebRTC's audio decode thread; implementations must be strictly non-blocking.
 */
fun interface VoiceRemoteAudioSink {
    fun onRemoteAudioData(
        audioData: ByteBuffer,
        bitsPerSample: Int,
        sampleRate: Int,
        numberOfChannels: Int,
        numberOfFrames: Int,
        absoluteCaptureTimestampMs: Long,
    )
}

/**
 * Pure-Kotlin Android WebRTC implementation of `:core`'s [VoiceEngine] contract backed by
 * `io.getstream:stream-webrtc-android`.
 *
 * Honours every contract requirement in [VoiceEngine]:
 * - Unified Plan SDP, `MAXBUNDLE`, `REQUIRE` RTCP mux
 * - Ordered `"SLData"` data channel created before `createOffer`
 * - Software WebRTC APM media constraints (AEC/AGC/NS) hot-swappable mid-call via `RtpSender.setTrack`
 * - Safe listen-only operation when `RECORD_AUDIO` has not yet been granted
 * - Idempotent native resource disposal
 */
class AndroidWebRtcVoiceEngine internal constructor(
    private val context: Context,
    private val audioFocusCoordinator: AppAudioFocusCoordinator? = null,
    private val onAudioModeChanged: () -> Unit = {},
    defaultHandheldSpeaker: Boolean = false,
    private val deviceTierProvider: () -> DeviceTier = { DeviceTier.STANDARD },
    private val standardIdleGraceMs: Long = DEFAULT_IDLE_GRACE_MS,
    private val constrainedIdleGraceMs: Long = CONSTRAINED_IDLE_GRACE_MS,
    private val idleScheduler: VoiceIdleScheduler? = null,
    private val nativeStackProvider: NativeVoiceStackProvider = RealNativeVoiceStackProvider,
    private val standaloneMicCaptureFactory: (
        onPcm16Le: (ByteArray, Int) -> Unit,
    ) -> StandaloneMicCheckCapture = { onPcm ->
        AndroidAudioRecordMicCheckCapture(onPcm)
    },
    private val micMeterProcessor: LocalMicGainAndMeterProcessor = LocalMicGainAndMeterProcessor(),
) : VoiceEngine {

    constructor(
        context: Context,
        audioFocusCoordinator: AppAudioFocusCoordinator? = null,
        onAudioModeChanged: () -> Unit = {},
        defaultHandheldSpeaker: Boolean = false,
        deviceTierProvider: () -> DeviceTier = { DeviceTier.STANDARD },
    ) : this(
        context = context,
        audioFocusCoordinator = audioFocusCoordinator,
        onAudioModeChanged = onAudioModeChanged,
        defaultHandheldSpeaker = defaultHandheldSpeaker,
        deviceTierProvider = deviceTierProvider,
        standardIdleGraceMs = DEFAULT_IDLE_GRACE_MS,
        constrainedIdleGraceMs = CONSTRAINED_IDLE_GRACE_MS,
        idleScheduler = null,
        nativeStackProvider = RealNativeVoiceStackProvider,
        standaloneMicCaptureFactory = { onPcm -> AndroidAudioRecordMicCheckCapture(onPcm) },
        micMeterProcessor = LocalMicGainAndMeterProcessor(),
    )

    private val appContext = context.applicationContext

    @Volatile private var initialized = false

    @Volatile private var processing = VoiceProcessingSettings.DEFAULT
    private val admLock = Any()

    @Volatile private var nativeStack: NativeVoiceStackHandle? = null

    @Volatile private var speakerMuted: Boolean = false

    @Volatile private var remoteAudioTapEnabled: Boolean = false

    @Volatile private var remoteAudioSink: VoiceRemoteAudioSink? = null
    private val activePeers = CopyOnWriteArrayList<NativeVoicePeerHandle>()
    private val micCheckLock = Any()

    @Volatile private var micCheckActive: Boolean = false
    private var standaloneMicCapture: StandaloneMicCheckCapture? = null
    private var standaloneMicLease: VoiceAudioLease? = null

    @Volatile private var deferredTrimPending: Boolean = false

    @Volatile private var released: Boolean = false
    private val appliedTrimCounter = AtomicLong(0L)
    private val completedPeerBytesReceived = AtomicLong(0L)
    private val completedPeerBytesSent = AtomicLong(0L)

    @Volatile private var maxAudioBitrateBps: Int? = null
    private var idleTimerGeneration: Long = 0L
    private var idleDisposalTask: VoiceIdleTaskHandle? = null
    private var ownedIdleExecutor: ScheduledExecutorService? = null

    private val audioLeaseManager = VoiceAudioLeaseManager(
        appContext = appContext,
        coordinator = audioFocusCoordinator,
        setSpeakerMute = ::setSpeakerMute,
        onAudioModeChanged = onAudioModeChanged,
        defaultHandheldSpeaker = defaultHandheldSpeaker,
    )

    /** True once [release] has been invoked on this engine. */
    val isReleased: Boolean
        get() = released

    /** True while the native WebRTC factory, ADM, and optional APM stack are allocated. */
    val hasAllocatedNativeStack: Boolean
        get() = nativeStack != null

    /** True when a [MemoryTrimTier.NORMAL]/[MemoryTrimTier.AGGRESSIVE] trim was deferred while a call was active. */
    val isDeferredTrimPending: Boolean
        get() = deferredTrimPending

    /** Number of non-ignored [trimMemory] calls (`NORMAL` / `AGGRESSIVE`) processed by this engine. */
    val appliedTrimCount: Long
        get() = appliedTrimCounter.get()

    /** Effective idle grace window in milliseconds for the current [DeviceTier]. */
    val idleGraceMs: Long
        get() = resolveIdleGraceMs()

    internal val hasPendingIdleDisposal: Boolean
        get() = synchronized(this) { idleDisposalTask != null }

    internal fun resolveIdleGraceMs(): Long = when (deviceTierProvider()) {
        DeviceTier.CONSTRAINED -> constrainedIdleGraceMs

        DeviceTier.STANDARD,
        DeviceTier.HIGH_END,
        -> standardIdleGraceMs
    }.coerceAtLeast(0L)

    override val localMicMeter: StateFlow<LocalMicMeterState>
        get() = micMeterProcessor.state

    /** Live stream of available voice output devices and the active communication route. */
    val audioRoutingState: StateFlow<VoiceAudioRoutingState>
        get() = audioLeaseManager.controller.routingState

    /** Routes voice output to [deviceType] (Speaker, Earpiece, Bluetooth, USB, or Wired), optionally targeting [endpointId]. */
    fun selectAudioRoute(
        deviceType: Int,
        endpointId: String? = null,
    ): Boolean = audioLeaseManager.controller.selectRoute(deviceType, endpointId)

    /** Toggles between built-in Speakerphone and Earpiece (or available non-speaker fallback). */
    fun toggleSpeakerphone(): Boolean = audioLeaseManager.controller.toggleSpeakerphone()

    /** Updates the default handheld route preference (`true` = Speaker, `false` = Earpiece). */
    fun setDefaultHandheldSpeaker(speakerDefault: Boolean) {
        audioLeaseManager.controller.setDefaultHandheldSpeaker(speakerDefault)
    }

    /** Refreshes the list of available audio output routes for UI display. */
    fun refreshAudioRoutes() {
        audioLeaseManager.controller.refreshAvailableRoutes()
    }

    /** Marks whether Android Telecom currently owns communication audio focus and device routing. */
    fun setTelecomManaged(managed: Boolean) {
        audioLeaseManager.setTelecomManaged(managed)
    }

    /** Registers the Telecom endpoint-selection delegate used while Telecom owns call routing. */
    fun setTelecomRouteSelector(selector: ((Int, String?) -> Boolean)?) {
        audioLeaseManager.controller.setTelecomRouteSelector(selector)
    }

    /** Registers the Telecom call-resume delegate used while Telecom owns call audio. */
    fun setTelecomResumeRequester(requester: (() -> Boolean)?) {
        audioLeaseManager.controller.setTelecomResumeRequester(requester)
    }

    /** Projects Telecom endpoint state into [audioRoutingState] while Telecom owns call routing. */
    fun updateTelecomRoutingState(
        availableRoutes: List<VoiceAudioRoute>,
        activeRoute: VoiceAudioRoute?,
    ) {
        audioLeaseManager.controller.updateTelecomRoutingState(
            availableRoutes = availableRoutes,
            activeRoute = activeRoute,
        )
    }

    /**
     * Applies Telecom hold (`onSetInactive`) and resume (`onSetActive`) transitions so active
     * peers cleanly detach/reattach microphone capture and mute/unmute speaker output.
     */
    fun onTelecomHoldChanged(held: Boolean) {
        audioLeaseManager.onTelecomHoldChanged(held)
    }

    internal fun setSpeakerMute(muted: Boolean) {
        synchronized(admLock) {
            speakerMuted = muted
            val stack = nativeStack ?: return
            val _ = runCatching { stack.setSpeakerMute(muted) }
        }
    }

    /**
     * Enables or disables non-blocking tapping of decoded remote WebRTC audio frames for
     * opt-in live captioning. Safe to toggle mid-call; works even when speaker output is muted.
     */
    fun setRemoteAudioTap(enabled: Boolean, sink: VoiceRemoteAudioSink?) {
        remoteAudioSink = if (enabled) sink else null
        remoteAudioTapEnabled = enabled && sink != null
    }

    private fun ensureNativeStackLocked(): NativeVoiceStackHandle {
        nativeStack?.let { return it }
        if (!initialized) {
            nativeStackProvider.initializeProcessOnce(appContext)
            initialized = true
        }
        val initialSpeakerMuted = synchronized(admLock) { speakerMuted }
        val created = nativeStackProvider.createStack(
            appContext = appContext,
            initialProcessing = processing,
            initialSpeakerMuted = initialSpeakerMuted,
            onMicrophonePcm16Le = { data, nativeApm ->
                val tuning = micCheckActive
                val anyUnmutedPeer = hasAnyUnmutedPeer()
                micMeterProcessor.processPcm16Le(
                    pcmBytes = data,
                    byteLength = data.size,
                    micGain = processing.clampedMicGain(),
                    applyGainInPlace = !nativeApm,
                    muted = !anyUnmutedPeer,
                    tuningActive = tuning,
                )
            },
        )
        synchronized(admLock) {
            nativeStack = created
            val _ = runCatching { created.setSpeakerMute(speakerMuted) }
        }
        return created
    }

    private fun cancelIdleDisposalTimerLocked() {
        idleTimerGeneration += 1L
        val task = idleDisposalTask
        idleDisposalTask = null
        val _ = runCatching { task?.cancel() }
    }

    private fun scheduleIdleDisposalTimerLocked() {
        cancelIdleDisposalTimerLocked()
        if (released || activePeers.isNotEmpty() || nativeStack == null) return
        val delayMs = resolveIdleGraceMs()
        if (delayMs <= 0L) {
            val _ = disposeIdleNativeStackLocked()
            return
        }
        val generation = idleTimerGeneration
        val scheduler = resolveIdleSchedulerLocked()
        idleDisposalTask = scheduler.schedule(
            delayMs = delayMs,
            task = Runnable {
                synchronized(this) {
                    if (generation != idleTimerGeneration) return@synchronized
                    idleDisposalTask = null
                    if (activePeers.isEmpty()) {
                        val _ = disposeIdleNativeStackLocked()
                    }
                }
            },
        )
    }

    private fun resolveIdleSchedulerLocked(): VoiceIdleScheduler {
        idleScheduler?.let { return it }
        val executor = ownedIdleExecutor ?: Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "linkpoint-voice-idle-trim").apply {
                isDaemon = true
            }
        }.also { ownedIdleExecutor = it }
        return VoiceIdleScheduler { delayMs, task ->
            val future = executor.schedule(task, delayMs, TimeUnit.MILLISECONDS)
            VoiceIdleTaskHandle {
                val _ = future.cancel(false)
            }
        }
    }

    /**
     * Releases the native WebRTC stack (`apmFactory`, `factory`, `audioDeviceModule`) when no peers
     * are active or closing. Preserves process-global [initialized], [processing], [speakerMuted],
     * and remote audio tap state so the next [createPeerConnection] can rebuild cleanly.
     */
    internal fun disposeIdleNativeStack(): Boolean = synchronized(this) {
        disposeIdleNativeStackLocked()
    }

    private fun disposeIdleNativeStackLocked(): Boolean {
        if (activePeers.isNotEmpty()) return false
        cancelIdleDisposalTimerLocked()
        deferredTrimPending = false
        val stack = synchronized(admLock) {
            val current = nativeStack
            nativeStack = null
            current
        } ?: return false
        stack.dispose()
        return true
    }

    /**
     * Reclaims the idle native WebRTC voice stack under Android memory pressure.
     *
     * - [MemoryTrimTier.MODERATE] is ignored to keep quick parcel voice reconnects warm.
     * - [MemoryTrimTier.NORMAL] and [MemoryTrimTier.AGGRESSIVE] cancel any pending idle grace timer
     *   and dispose the native stack immediately when idle.
     * - If any peer is active or closing, marks a deferred trim so the native stack is disposed
     *   immediately once the last peer finishes closing, without interrupting the active call or
     *   dropping audio focus.
     */
    fun trimMemory(tier: MemoryTrimTier) {
        if (tier == MemoryTrimTier.MODERATE) return
        val _ = appliedTrimCounter.incrementAndGet()
        synchronized(this) {
            cancelIdleDisposalTimerLocked()
            if (activePeers.isEmpty()) {
                deferredTrimPending = false
                val _ = disposeIdleNativeStackLocked()
            } else {
                deferredTrimPending = true
            }
        }
    }

    override fun applyVoiceProcessing(settings: VoiceProcessingSettings) {
        processing = settings
        val appliedNatively = synchronized(this) {
            nativeStack?.applyVoiceProcessing(settings) == true
        }
        if (!appliedNatively) {
            for (peer in activePeers) {
                peer.updateVoiceProcessing(settings)
            }
        }
    }

    override fun startMicCheck(): Boolean {
        if (appContext.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            return false
        }
        synchronized(micCheckLock) {
            if (activePeers.isNotEmpty()) {
                // Non-disruptive in-call Mic Check: tap existing WebRTC capture without
                // renegotiating or dropping the peer connection or altering mute state.
                micCheckActive = true
                micMeterProcessor.setMode(tuningActive = true, capturing = true)
                return true
            }
            if (standaloneMicCapture != null) {
                micCheckActive = true
                micMeterProcessor.setMode(tuningActive = true, capturing = true)
                return true
            }
            val lease = audioLeaseManager.acquireLease(
                onFocusSuspended = { stopMicCheck() },
                onFocusRestored = {},
                onFocusLostPermanently = { stopMicCheck() },
            )
            if (!lease.isAcquired || lease.isFocusMuted) {
                val _ = runCatching { lease.release() }
                micCheckActive = false
                micMeterProcessor.reset()
                return false
            }
            val capture = standaloneMicCaptureFactory { pcmBytes, byteLength ->
                micMeterProcessor.processPcm16Le(
                    pcmBytes = pcmBytes,
                    byteLength = byteLength,
                    micGain = processing.clampedMicGain(),
                    applyGainInPlace = true,
                    muted = false,
                    tuningActive = true,
                )
            }
            if (!capture.start()) {
                val _ = runCatching { capture.stop() }
                val _ = runCatching { lease.release() }
                micCheckActive = false
                micMeterProcessor.reset()
                return false
            }
            standaloneMicLease = lease
            standaloneMicCapture = capture
            micCheckActive = true
            micMeterProcessor.setMode(tuningActive = true, capturing = true)
            return true
        }
    }

    override fun stopMicCheck() {
        val captureToStop: StandaloneMicCheckCapture?
        val leaseToRelease: VoiceAudioLease?
        synchronized(micCheckLock) {
            micCheckActive = false
            captureToStop = standaloneMicCapture
            standaloneMicCapture = null
            leaseToRelease = standaloneMicLease
            standaloneMicLease = null
        }
        val _ = runCatching { captureToStop?.stop() }
        val _ = runCatching { leaseToRelease?.release() }
        if (activePeers.isNotEmpty() && hasAnyUnmutedPeer()) {
            micMeterProcessor.setMode(tuningActive = false, capturing = true)
        } else {
            micMeterProcessor.reset()
        }
    }

    private fun stopStandaloneMicCheckBeforeCall() {
        val captureToStop: StandaloneMicCheckCapture?
        val leaseToRelease: VoiceAudioLease?
        synchronized(micCheckLock) {
            captureToStop = standaloneMicCapture
            standaloneMicCapture = null
            leaseToRelease = standaloneMicLease
            standaloneMicLease = null
        }
        val _ = runCatching { captureToStop?.stop() }
        val _ = runCatching { leaseToRelease?.release() }
    }

    private fun hasAnyUnmutedPeer(): Boolean {
        for (peer in activePeers) {
            if (peer.isEffectivelyUnmuted) return true
        }
        return false
    }

    private fun onPeerClosed(peer: NativeVoicePeerHandle) {
        synchronized(this) {
            if (activePeers.remove(peer)) {
                val finalStats = peer.transportStatsSnapshot()
                if (finalStats.bytesReceived > 0L) {
                    val _ = completedPeerBytesReceived.addAndGet(finalStats.bytesReceived)
                }
                if (finalStats.bytesSent > 0L) {
                    val _ = completedPeerBytesSent.addAndGet(finalStats.bytesSent)
                }
            }
            if (activePeers.isEmpty()) {
                if (standaloneMicCapture == null) {
                    micCheckActive = false
                    micMeterProcessor.reset()
                }
                if (deferredTrimPending) {
                    deferredTrimPending = false
                    val _ = disposeIdleNativeStackLocked()
                } else if (nativeStack != null && !released) {
                    scheduleIdleDisposalTimerLocked()
                }
            }
        }
    }

    override fun createPeerConnection(iceServers: List<IceServerConfig>): VoicePeerConnection {
        stopStandaloneMicCheckBeforeCall()
        return synchronized(this) {
            cancelIdleDisposalTimerLocked()
            val stack = ensureNativeStackLocked()
            lateinit var peer: NativeVoicePeerHandle
            peer = try {
                stack.createPeerConnection(
                    iceServers = iceServers,
                    processingProvider = { processing },
                    audioLeaseManager = audioLeaseManager,
                    remoteAudioTapEnabledProvider = { remoteAudioTapEnabled },
                    remoteAudioSinkProvider = { remoteAudioSink },
                    onClosed = { onPeerClosed(peer) },
                )
            } catch (e: Throwable) {
                if (activePeers.isEmpty()) {
                    if (deferredTrimPending) {
                        deferredTrimPending = false
                        val _ = disposeIdleNativeStackLocked()
                    } else if (!released) {
                        scheduleIdleDisposalTimerLocked()
                    }
                }
                throw e
            }
            activePeers.add(peer)
            val activeCap = maxAudioBitrateBps
            if (activeCap != null) {
                peer.setMaxAudioBitrateBps(activeCap)
            }
            peer
        }
    }

    override fun transportStatsSnapshot(): VoiceTransportStats {
        var rx = completedPeerBytesReceived.get()
        var tx = completedPeerBytesSent.get()
        for (peer in activePeers) {
            val stats = peer.transportStatsSnapshot()
            rx += stats.bytesReceived.coerceAtLeast(0L)
            tx += stats.bytesSent.coerceAtLeast(0L)
        }
        return VoiceTransportStats(
            bytesReceived = rx.coerceAtLeast(0L),
            bytesSent = tx.coerceAtLeast(0L),
        )
    }

    override fun refreshTransportStats() {
        for (peer in activePeers) {
            val _ = runCatching { peer.refreshTransportStats() }
        }
    }

    override fun setMaxAudioBitrateBps(maxBitrateBps: Int?) {
        val normalized = maxBitrateBps?.coerceAtLeast(6_000)
        maxAudioBitrateBps = normalized
        for (peer in activePeers) {
            val _ = runCatching { peer.setMaxAudioBitrateBps(normalized) }
        }
    }

    fun release() {
        setRemoteAudioTap(false, null)
        stopMicCheck()
        val executorToShutdown: ScheduledExecutorService?
        synchronized(this) {
            released = true
            cancelIdleDisposalTimerLocked()
            deferredTrimPending = false
            val peersToClose = activePeers.toList()
            for (peer in peersToClose) {
                try {
                    peer.close()
                } catch (_: Exception) {}
            }
            activePeers.clear()
            val stack = synchronized(admLock) {
                val current = nativeStack
                nativeStack = null
                speakerMuted = false
                current
            }
            try {
                stack?.dispose()
            } catch (_: Exception) {}
            executorToShutdown = ownedIdleExecutor
            ownedIdleExecutor = null
        }
        val _ = runCatching { audioLeaseManager.releaseAll() }
        val _ = runCatching { executorToShutdown?.shutdownNow() }
    }

    companion object {
        const val DEFAULT_IDLE_GRACE_MS: Long = 60_000L
        const val CONSTRAINED_IDLE_GRACE_MS: Long = 15_000L
    }
}

/** Cancellable handle returned by [VoiceIdleScheduler.schedule]. */
internal fun interface VoiceIdleTaskHandle {
    fun cancel()
}

/** Abstraction over idle grace timer scheduling so unit tests can run deterministically. */
internal fun interface VoiceIdleScheduler {
    fun schedule(delayMs: Long, task: Runnable): VoiceIdleTaskHandle
}

/** Internal peer handle extending [VoicePeerConnection] with engine-level controls. */
internal interface NativeVoicePeerHandle : VoicePeerConnection {
    val isEffectivelyUnmuted: Boolean
    fun updateVoiceProcessing(settings: VoiceProcessingSettings)
    fun transportStatsSnapshot(): VoiceTransportStats = VoiceTransportStats()
    fun refreshTransportStats() {}
    fun setMaxAudioBitrateBps(maxBitrateBps: Int?) {}
}

/** Internal handle owning the native WebRTC factory, ADM, and optional APM resources. */
internal interface NativeVoiceStackHandle {
    fun applyVoiceProcessing(settings: VoiceProcessingSettings): Boolean
    fun setSpeakerMute(muted: Boolean)
    fun createPeerConnection(
        iceServers: List<IceServerConfig>,
        processingProvider: () -> VoiceProcessingSettings,
        audioLeaseManager: VoiceAudioLeaseManager,
        remoteAudioTapEnabledProvider: () -> Boolean,
        remoteAudioSinkProvider: () -> VoiceRemoteAudioSink?,
        onClosed: () -> Unit,
    ): NativeVoicePeerHandle
    fun dispose()
}

/** Factory seam creating the native WebRTC stack and guarding once-per-process initialization. */
internal interface NativeVoiceStackProvider {
    fun initializeProcessOnce(appContext: Context)
    fun createStack(
        appContext: Context,
        initialProcessing: VoiceProcessingSettings,
        initialSpeakerMuted: Boolean,
        onMicrophonePcm16Le: (ByteArray, Boolean) -> Unit,
    ): NativeVoiceStackHandle
}

private object RealNativeVoiceStackProvider : NativeVoiceStackProvider {
    private val processInitialized = AtomicBoolean(false)

    override fun initializeProcessOnce(appContext: Context) {
        if (!processInitialized.compareAndSet(false, true)) return
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(appContext)
                .setEnableInternalTracer(false)
                .createInitializationOptions(),
        )
    }

    override fun createStack(
        appContext: Context,
        initialProcessing: VoiceProcessingSettings,
        initialSpeakerMuted: Boolean,
        onMicrophonePcm16Le: (ByteArray, Boolean) -> Unit,
    ): NativeVoiceStackHandle {
        val nativeApmAvailable = NativeVoiceApmBridge.isAvailable()
        val customApm = if (nativeApmAvailable) LinkpointAudioProcessingFactory(initialProcessing) else null
        // Disable hardware AEC/NS in JavaAudioDeviceModule so either the native
        // WebRTC AudioProcessing::Config or the software MediaConstraints hot-swap
        // fallback has full live mid-call control over AEC/NS toggling.
        var apmRef: LinkpointAudioProcessingFactory? = customApm
        val adm = JavaAudioDeviceModule.builder(appContext)
            .setUseHardwareAcousticEchoCanceler(false)
            .setUseHardwareNoiseSuppressor(false)
            .setSamplesReadyCallback { audioSamples ->
                val data = audioSamples.data ?: return@setSamplesReadyCallback
                val nativeApm = apmRef?.isNativeActive == true
                onMicrophonePcm16Le(data, nativeApm)
            }
            .createAudioDeviceModule()
        val _ = runCatching { adm.setSpeakerMute(initialSpeakerMuted) }
        val builder = PeerConnectionFactory.builder()
            .setAudioDeviceModule(adm)
        if (customApm != null) {
            builder.setAudioProcessingFactory(customApm)
        }
        val factory = builder.createPeerConnectionFactory()
        return RealNativeVoiceStackHandle(
            appContext = appContext,
            initialApmFactory = customApm,
            initialFactory = factory,
            initialAudioDeviceModule = adm,
            clearApmRef = { apmRef = null },
        )
    }
}

private class RealNativeVoiceStackHandle(
    private val appContext: Context,
    initialApmFactory: LinkpointAudioProcessingFactory?,
    initialFactory: PeerConnectionFactory,
    initialAudioDeviceModule: JavaAudioDeviceModule,
    private val clearApmRef: () -> Unit,
) : NativeVoiceStackHandle {
    private var apmFactory: LinkpointAudioProcessingFactory? = initialApmFactory
    private var factory: PeerConnectionFactory? = initialFactory
    private var audioDeviceModule: JavaAudioDeviceModule? = initialAudioDeviceModule

    override fun applyVoiceProcessing(settings: VoiceProcessingSettings): Boolean = apmFactory?.applySettings(settings) == true

    override fun setSpeakerMute(muted: Boolean) {
        audioDeviceModule?.setSpeakerMute(muted)
    }

    override fun createPeerConnection(
        iceServers: List<IceServerConfig>,
        processingProvider: () -> VoiceProcessingSettings,
        audioLeaseManager: VoiceAudioLeaseManager,
        remoteAudioTapEnabledProvider: () -> Boolean,
        remoteAudioSinkProvider: () -> VoiceRemoteAudioSink?,
        onClosed: () -> Unit,
    ): NativeVoicePeerHandle {
        val currentFactory = factory
            ?: throw VoiceException("WebRTC PeerConnectionFactory has been disposed")
        return AndroidPeerConnection(
            appContext = appContext,
            factory = currentFactory,
            rtcConfig = buildRtcConfig(iceServers),
            processingProvider = processingProvider,
            audioLeaseManager = audioLeaseManager,
            remoteAudioTapEnabledProvider = remoteAudioTapEnabledProvider,
            remoteAudioSinkProvider = remoteAudioSinkProvider,
            onClosed = onClosed,
        )
    }

    override fun dispose() {
        try {
            apmFactory?.release()
        } catch (_: Exception) {}
        apmFactory = null
        clearApmRef()
        try {
            factory?.dispose()
        } catch (_: Exception) {}
        factory = null
        val adm = audioDeviceModule
        audioDeviceModule = null
        try {
            adm?.release()
        } catch (_: Exception) {}
    }
}

/** Capture-only standalone Mic Check handle used when no WebRTC voice call is active. */
internal interface StandaloneMicCheckCapture {
    fun start(): Boolean
    fun stop()
}

/**
 * Capture-only `AudioRecord` loop for standalone Mic Check tuning mode.
 * Pre-allocates a single PCM16 buffer before starting so the capture loop is allocation-free,
 * and never plays audio back to the device speaker (no acoustic feedback loop).
 */
private class AndroidAudioRecordMicCheckCapture(
    private val onPcm16Le: (ByteArray, Int) -> Unit,
) : StandaloneMicCheckCapture {
    private val running = AtomicBoolean(false)
    private val lock = Any()
    private var audioRecord: AudioRecord? = null
    private var workerThread: Thread? = null

    @SuppressLint("MissingPermission")
    override fun start(): Boolean {
        synchronized(lock) {
            if (running.get()) return true
            val minBuffer = AudioRecord.getMinBufferSize(
                SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
            if (minBuffer <= 0) return false
            val bufferSizeBytes = maxOf(minBuffer, FRAME_BUFFER_BYTES)
            val record = try {
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    SAMPLE_RATE_HZ,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferSizeBytes,
                )
            } catch (_: Exception) {
                return false
            }
            if (record.state != AudioRecord.STATE_INITIALIZED) {
                val _ = runCatching { record.release() }
                return false
            }
            try {
                record.startRecording()
            } catch (_: Exception) {
                val _ = runCatching { record.release() }
                return false
            }
            if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                val _ = runCatching { record.stop() }
                val _ = runCatching { record.release() }
                return false
            }
            running.set(true)
            audioRecord = record
            val reusableBuffer = ByteArray(FRAME_BUFFER_BYTES)
            val thread = Thread(
                {
                    while (running.get()) {
                        val read = try {
                            record.read(reusableBuffer, 0, reusableBuffer.size)
                        } catch (_: Exception) {
                            -1
                        }
                        if (read > 0) {
                            val _ = runCatching { onPcm16Le(reusableBuffer, read) }
                        } else if (read < 0) {
                            break
                        }
                    }
                },
                "linkpoint-mic-check",
            ).apply {
                isDaemon = true
            }
            workerThread = thread
            thread.start()
            return true
        }
    }

    override fun stop() {
        val recordToRelease: AudioRecord?
        val threadToJoin: Thread?
        synchronized(lock) {
            running.set(false)
            recordToRelease = audioRecord
            audioRecord = null
            threadToJoin = workerThread
            workerThread = null
        }
        val _ = runCatching { recordToRelease?.stop() }
        val _ = runCatching { threadToJoin?.join(250L) }
        val _ = runCatching { recordToRelease?.release() }
    }

    private companion object {
        const val SAMPLE_RATE_HZ: Int = 16_000

        // 50 ms mono PCM16 = 800 samples = 1600 bytes.
        const val FRAME_BUFFER_BYTES: Int = 1600
    }
}

/** Per-peer audio focus lease backed by [AndroidWebRtcVoiceEngine]'s shared [VoiceAudioFocusController]. */
internal interface VoiceAudioLease {
    val isAcquired: Boolean
    val isFocusMuted: Boolean
    fun reacquire(): Boolean
    fun release()
}

/**
 * Owns a single shared [VoiceAudioFocusController] for [AndroidWebRtcVoiceEngine] and issues
 * per-connection [VoiceAudioLease] tokens so overlapping peer lifecycles capture `previousAudioMode`
 * and `previousSpeakerphoneOn` once on the 0 -> 1 transition and restore them once on the 1 -> 0
 * transition.
 */
internal class VoiceAudioLeaseManager internal constructor(
    private val setSpeakerMute: (Boolean) -> Unit = {},
    controllerFactory: (
        onFocusSuspended: () -> Unit,
        onFocusRestored: () -> Unit,
        onFocusLostPermanently: () -> Unit,
    ) -> VoiceAudioFocusController,
) {
    constructor(
        appContext: Context,
        coordinator: AppAudioFocusCoordinator? = null,
        setSpeakerMute: (Boolean) -> Unit = {},
        onAudioModeChanged: () -> Unit = {},
        defaultHandheldSpeaker: Boolean = false,
    ) : this(
        setSpeakerMute = setSpeakerMute,
        controllerFactory = { onSuspended, onRestored, onLostPermanently ->
            VoiceAudioFocusController(
                context = appContext,
                onFocusSuspended = onSuspended,
                onFocusRestored = onRestored,
                onFocusLostPermanently = onLostPermanently,
                coordinator = coordinator,
                onAudioModeChanged = onAudioModeChanged,
                defaultHandheldSpeaker = defaultHandheldSpeaker,
            )
        },
    )

    private val controllerLock = Any()
    private val listenersLock = Any()
    private val speakerMuteLock = Any()
    private val activeLeases = LinkedHashSet<LeaseToken>()

    @Volatile
    private var speakerMuted: Boolean = false

    val isSpeakerMuted: Boolean
        get() = speakerMuted

    internal val controller: VoiceAudioFocusController = controllerFactory(
        { handleFocusSuspended() },
        { handleFocusRestored() },
        { handleFocusLostPermanently() },
    )

    val activeLeaseCount: Int
        get() = synchronized(listenersLock) { activeLeases.size }

    fun acquireLease(
        onFocusSuspended: () -> Unit,
        onFocusRestored: () -> Unit,
        onFocusLostPermanently: () -> Unit = onFocusSuspended,
    ): VoiceAudioLease {
        val token = LeaseToken(
            onFocusSuspended = onFocusSuspended,
            onFocusRestored = onFocusRestored,
            onFocusLostPermanently = onFocusLostPermanently,
        )
        synchronized(controllerLock) {
            val shouldAcquire = synchronized(listenersLock) {
                val wasEmpty = activeLeases.isEmpty()
                val _ = activeLeases.add(token)
                wasEmpty || !controller.isAcquired
            }
            if (shouldAcquire) {
                val _ = controller.acquire()
            }
            updateSpeakerMute(!controller.isAcquired || controller.isFocusMuted)
        }
        return token
    }

    fun setTelecomManaged(managed: Boolean) {
        synchronized(controllerLock) {
            controller.setTelecomManaged(managed)
        }
    }

    fun onTelecomHoldChanged(held: Boolean) {
        synchronized(controllerLock) {
            controller.onTelecomHoldChanged(held)
        }
    }

    fun releaseAll() {
        synchronized(controllerLock) {
            synchronized(listenersLock) {
                activeLeases.clear()
            }
            controller.release()
            updateSpeakerMute(false)
        }
    }

    private fun releaseLease(token: LeaseToken) {
        synchronized(controllerLock) {
            val shouldRelease = synchronized(listenersLock) {
                if (!activeLeases.remove(token)) return
                activeLeases.isEmpty()
            }
            if (shouldRelease) {
                controller.release()
                updateSpeakerMute(false)
            }
        }
    }

    private fun reacquireLease(token: LeaseToken): Boolean {
        val granted = synchronized(controllerLock) {
            val isActive = synchronized(listenersLock) { token in activeLeases }
            if (!isActive) return false
            val reacquired = controller.reacquire()
            updateSpeakerMute(!reacquired || !controller.isAcquired || controller.isFocusMuted)
            reacquired
        }
        if (granted) {
            notifyActiveLeases { it.onFocusRestored() }
        }
        return granted
    }

    private fun handleFocusSuspended() {
        updateSpeakerMute(true)
        notifyActiveLeases { it.onFocusSuspended() }
    }

    private fun handleFocusRestored() {
        val hasActiveLeases = synchronized(listenersLock) { activeLeases.isNotEmpty() }
        if (hasActiveLeases) {
            updateSpeakerMute(false)
        }
        notifyActiveLeases { it.onFocusRestored() }
    }

    private fun handleFocusLostPermanently() {
        updateSpeakerMute(true)
        notifyActiveLeases { it.onFocusLostPermanently() }
    }

    private fun updateSpeakerMute(muted: Boolean) {
        synchronized(speakerMuteLock) {
            if (speakerMuted == muted) return
            speakerMuted = muted
            val _ = runCatching { setSpeakerMute(muted) }
        }
    }

    private fun notifyActiveLeases(action: (LeaseToken) -> Unit) {
        val snapshot = synchronized(listenersLock) { activeLeases.toList() }
        for (lease in snapshot) {
            action(lease)
        }
    }

    private inner class LeaseToken(
        val onFocusSuspended: () -> Unit,
        val onFocusRestored: () -> Unit,
        val onFocusLostPermanently: () -> Unit,
    ) : VoiceAudioLease {
        private val released = AtomicBoolean(false)

        override val isAcquired: Boolean
            get() = !released.get() && controller.isAcquired

        override val isFocusMuted: Boolean
            get() = controller.isFocusMuted

        override fun reacquire(): Boolean {
            if (released.get()) return false
            return reacquireLease(this)
        }

        override fun release() {
            if (!released.compareAndSet(false, true)) return
            releaseLease(this)
        }
    }
}

private fun buildRtcConfig(iceServers: List<IceServerConfig>): PeerConnection.RTCConfiguration {
    val rtcServers = iceServers.map { cfg ->
        val b = PeerConnection.IceServer.builder(cfg.urls)
        if (!cfg.username.isNullOrEmpty()) b.setUsername(cfg.username)
        if (!cfg.credential.isNullOrEmpty()) b.setPassword(cfg.credential)
        b.createIceServer()
    }
    return PeerConnection.RTCConfiguration(rtcServers).apply {
        sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
        bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
        rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE
        continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
    }
}

private fun buildAudioConstraints(proc: VoiceProcessingSettings): MediaConstraints = MediaConstraints().apply {
    mandatory.add(MediaConstraints.KeyValuePair("googEchoCancellation", proc.echoCancellation.toString()))
    mandatory.add(MediaConstraints.KeyValuePair("googAutoGainControl", proc.automaticGainControl.toString()))
    mandatory.add(
        MediaConstraints.KeyValuePair(
            "googNoiseSuppression",
            (proc.noiseSuppressionLevel > VoiceProcessingSettings.NS_NONE).toString(),
        ),
    )
    mandatory.add(MediaConstraints.KeyValuePair("googHighpassFilter", "true"))
}

private class AndroidPeerConnection(
    private val appContext: Context,
    private val factory: PeerConnectionFactory,
    rtcConfig: PeerConnection.RTCConfiguration,
    private val processingProvider: () -> VoiceProcessingSettings,
    private val audioLeaseManager: VoiceAudioLeaseManager,
    private val remoteAudioTapEnabledProvider: () -> Boolean,
    private val remoteAudioSinkProvider: () -> VoiceRemoteAudioSink?,
    private val onClosed: () -> Unit,
) : NativeVoicePeerHandle {

    @Volatile
    override var listener: VoicePeerListener? = null
        set(value) {
            field = value
            if (value != null && focusSuspended) {
                value.onAudioFocusSuspendedChanged(true)
            }
        }
    private val closed = AtomicBoolean(false)
    private val peerLock = Any()

    @Volatile private var userMicrophoneEnabled: Boolean = true

    @Volatile private var focusSuspended: Boolean = false

    @Volatile private var iceConnectionState: PeerConnection.IceConnectionState? = null
    private var hasMicrophoneTrack: Boolean = false
    private var audioSource: AudioSource? = null
    private var audioTrack: AudioTrack? = null
    private var audioSender: RtpSender? = null
    private var dataChannel: AndroidDataChannel? = null
    private val lastBytesReceived = AtomicLong(0L)
    private val lastBytesSent = AtomicLong(0L)

    @Volatile private var maxAudioBitrateBps: Int? = null
    private val remoteAudioTracks = LinkedHashSet<AudioTrack>()
    private val remoteAudioTrackSink = AudioTrackSink {
            audioData,
            bitsPerSample,
            sampleRate,
            numberOfChannels,
            numberOfFrames,
            absoluteCaptureTimestampMs,
        ->
        if (closed.get() || !remoteAudioTapEnabledProvider()) return@AudioTrackSink
        val sink = remoteAudioSinkProvider() ?: return@AudioTrackSink
        val _ = runCatching {
            sink.onRemoteAudioData(
                audioData = audioData,
                bitsPerSample = bitsPerSample,
                sampleRate = sampleRate,
                numberOfChannels = numberOfChannels,
                numberOfFrames = numberOfFrames,
                absoluteCaptureTimestampMs = absoluteCaptureTimestampMs,
            )
        }
    }
    private val audioLease: VoiceAudioLease

    private fun effectiveMicrophoneEnabled(): Boolean = userMicrophoneEnabled && !focusSuspended

    override val isEffectivelyUnmuted: Boolean
        get() = !closed.get() && effectiveMicrophoneEnabled()

    private fun hasRecordAudioPermission(): Boolean = appContext.checkSelfPermission(
        Manifest.permission.RECORD_AUDIO,
    ) == PackageManager.PERMISSION_GRANTED

    private fun disposeAudioCaptureLocked(
        track: AudioTrack?,
        source: AudioSource?,
    ) {
        try {
            track?.setEnabled(false)
            track?.dispose()
        } catch (_: Exception) {}
        try {
            source?.dispose()
        } catch (_: Exception) {}
    }

    private fun detachMicrophoneCaptureLocked() {
        val track = audioTrack
        val source = audioSource
        if (track == null && source == null) return
        val sender = audioSender
        val detached = if (sender != null) {
            try {
                sender.setTrack(null, false)
            } catch (_: Exception) {
                false
            }
        } else {
            true
        }
        if (detached) {
            audioTrack = null
            audioSource = null
            disposeAudioCaptureLocked(track, source)
        } else {
            try {
                track?.setEnabled(false)
            } catch (_: Exception) {}
        }
    }

    private fun reattachMicrophoneCaptureLocked(settings: VoiceProcessingSettings) {
        val sender = audioSender ?: return
        if (!hasMicrophoneTrack) return
        if (audioTrack != null && audioSource != null) {
            try {
                audioTrack?.setEnabled(effectiveMicrophoneEnabled())
            } catch (_: Exception) {}
            return
        }
        if (!hasRecordAudioPermission()) {
            // Permission was revoked during transient interruption: stay safely in listen-only mode.
            return
        }
        val newSource = factory.createAudioSource(buildAudioConstraints(settings))
        val newTrack = factory.createAudioTrack("ARDAMSa0", newSource)
        newTrack.setEnabled(effectiveMicrophoneEnabled())
        val attached = try {
            sender.setTrack(newTrack, false)
        } catch (_: Exception) {
            false
        }
        if (attached) {
            audioSource = newSource
            audioTrack = newTrack
        } else {
            disposeAudioCaptureLocked(newTrack, newSource)
        }
    }

    private fun setFocusSuspended(suspended: Boolean) {
        val changed: Boolean
        synchronized(peerLock) {
            changed = focusSuspended != suspended
            focusSuspended = suspended
            if (!closed.get()) {
                if (suspended) {
                    detachMicrophoneCaptureLocked()
                } else {
                    reattachMicrophoneCaptureLocked(processingProvider())
                }
            }
        }
        if (changed && !closed.get()) {
            listener?.onAudioFocusSuspendedChanged(suspended)
        }
    }

    private val pcObserver = object : PeerConnection.Observer {
        override fun onSignalingChange(newState: PeerConnection.SignalingState?) = Unit
        override fun onIceConnectionChange(newState: PeerConnection.IceConnectionState?) {
            iceConnectionState = newState
            when (newState) {
                PeerConnection.IceConnectionState.DISCONNECTED -> listener?.onIceConnectionDisconnected()

                PeerConnection.IceConnectionState.CONNECTED,
                PeerConnection.IceConnectionState.COMPLETED,
                -> listener?.onIceConnectionConnected()

                PeerConnection.IceConnectionState.FAILED -> listener?.onIceConnectionFailed()

                else -> Unit
            }
        }
        override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
        override fun onIceGatheringChange(newState: PeerConnection.IceGatheringState?) {
            if (newState == PeerConnection.IceGatheringState.COMPLETE) {
                listener?.onIceGatheringComplete()
            }
        }
        override fun onIceCandidate(candidate: IceCandidate?) {
            if (candidate == null) return
            listener?.onIceCandidate(
                VoiceCandidate(
                    candidate = candidate.sdp,
                    sdpMid = candidate.sdpMid,
                    sdpMLineIndex = candidate.sdpMLineIndex,
                ),
            )
        }
        override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) = Unit
        override fun onAddStream(stream: MediaStream?) = Unit
        override fun onRemoveStream(stream: MediaStream?) = Unit
        override fun onDataChannel(dc: DataChannel?) = Unit
        override fun onRenegotiationNeeded() = Unit
        override fun onAddTrack(receiver: RtpReceiver?, mediaStreams: Array<out MediaStream>?) {
            val remoteTrack = receiver?.track() as? AudioTrack ?: return
            synchronized(peerLock) {
                if (closed.get()) return
                if (remoteAudioTracks.add(remoteTrack)) {
                    val _ = runCatching { remoteTrack.addSink(remoteAudioTrackSink) }
                }
            }
        }
    }

    private val pc: PeerConnection = factory.createPeerConnection(rtcConfig, pcObserver)
        ?: throw VoiceException("WebRTC failed to create PeerConnection")

    init {
        audioLease = audioLeaseManager.acquireLease(
            onFocusSuspended = { setFocusSuspended(true) },
            onFocusRestored = { setFocusSuspended(false) },
            onFocusLostPermanently = { setFocusSuspended(true) },
        )
        if (!audioLease.isAcquired || audioLease.isFocusMuted) {
            setFocusSuspended(true)
        }
    }

    override fun createDataChannel(label: String): VoiceDataChannel = synchronized(peerLock) {
        if (closed.get()) {
            throw VoiceException("PeerConnection is closed")
        }
        val init = DataChannel.Init().apply {
            ordered = true
            negotiated = false
        }
        val nativeDc = pc.createDataChannel(label, init)
            ?: throw VoiceException("WebRTC failed to create $label data channel")
        AndroidDataChannel(nativeDc).also { dataChannel = it }
    }

    override fun addMicrophoneTrack(): Boolean {
        if (!hasRecordAudioPermission()) {
            // Listen-only: still negotiate audio receive without capturing mic.
            return false
        }
        synchronized(peerLock) {
            if (closed.get()) return false
            val src = factory.createAudioSource(buildAudioConstraints(processingProvider()))
            val track = factory.createAudioTrack("ARDAMSa0", src)
            track.setEnabled(effectiveMicrophoneEnabled())
            val sender = pc.addTrack(track, listOf("ARDAMS"))
            if (sender == null) {
                disposeAudioCaptureLocked(track, src)
                return false
            }
            hasMicrophoneTrack = true
            audioSender = sender
            audioSource = src
            audioTrack = track
            applyMaxAudioBitrateLocked(sender, maxAudioBitrateBps)
            if (focusSuspended) {
                detachMicrophoneCaptureLocked()
            }
            return true
        }
    }

    override fun transportStatsSnapshot(): VoiceTransportStats = VoiceTransportStats(
        bytesReceived = lastBytesReceived.get(),
        bytesSent = lastBytesSent.get(),
    )

    override fun refreshTransportStats() {
        if (closed.get()) return
        synchronized(peerLock) {
            if (closed.get()) return
            val _ = runCatching {
                pc.getStats { report ->
                    if (report == null) return@getStats
                    val records = report.statsMap.values.map { stat ->
                        stat.type to stat.members
                    }
                    val extracted = extractWebRtcTransportBytes(records)
                    updateMonotonicCounter(lastBytesReceived, extracted.bytesReceived)
                    updateMonotonicCounter(lastBytesSent, extracted.bytesSent)
                }
            }
        }
    }

    override fun setMaxAudioBitrateBps(maxBitrateBps: Int?) {
        maxAudioBitrateBps = maxBitrateBps
        if (closed.get()) return
        synchronized(peerLock) {
            if (closed.get()) return
            val sender = audioSender ?: return
            applyMaxAudioBitrateLocked(sender, maxBitrateBps)
        }
    }

    private fun applyMaxAudioBitrateLocked(sender: RtpSender, maxBitrateBps: Int?) {
        val _ = runCatching {
            val params = sender.parameters ?: return
            val encodings = params.encodings ?: return
            if (encodings.isEmpty()) return
            for (encoding in encodings) {
                encoding.maxBitrateBps = maxBitrateBps
            }
            val _ = sender.setParameters(params)
        }
    }

    override fun updateVoiceProcessing(settings: VoiceProcessingSettings) {
        if (closed.get()) return
        synchronized(peerLock) {
            if (closed.get() || focusSuspended) return
            val sender = audioSender ?: return // Listen-only or track not yet attached
            if (audioTrack == null && audioSource == null) return
            if (!hasRecordAudioPermission()) return
            val oldTrack = audioTrack
            val oldSource = audioSource
            val newSource = factory.createAudioSource(buildAudioConstraints(settings))
            val newTrack = factory.createAudioTrack("ARDAMSa0", newSource)
            newTrack.setEnabled(effectiveMicrophoneEnabled())
            val swapped = try {
                // takeOwnership = false
                sender.setTrack(newTrack, false)
            } catch (_: Exception) {
                false
            }
            if (swapped) {
                audioSource = newSource
                audioTrack = newTrack
                disposeAudioCaptureLocked(oldTrack, oldSource)
            } else {
                disposeAudioCaptureLocked(newTrack, newSource)
            }
        }
    }

    override fun updateIceServers(iceServers: List<IceServerConfig>) {
        if (closed.get() || iceServers.isEmpty()) return
        val config = buildRtcConfig(iceServers)
        synchronized(peerLock) {
            if (closed.get()) return
            try {
                pc.setConfiguration(config)
            } catch (_: Exception) {
                // PeerConnection may already be closing.
            }
        }
    }

    override suspend fun createOffer(iceRestart: Boolean): String = suspendCancellableCoroutine { cont ->
        val constraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "false"))
            if (iceRestart) {
                mandatory.add(MediaConstraints.KeyValuePair("IceRestart", "true"))
            }
        }
        val observer = object : SdpObserver {
            override fun onCreateSuccess(desc: SessionDescription?) {
                if (!cont.isActive) return
                val sdp = desc?.description
                if (sdp != null) {
                    cont.resume(sdp)
                } else {
                    cont.resumeWithException(VoiceException("Empty SDP offer"))
                }
            }
            override fun onSetSuccess() = Unit
            override fun onCreateFailure(error: String?) {
                if (!cont.isActive) return
                cont.resumeWithException(VoiceException("createOffer failed: ${error ?: "unknown"}"))
            }
            override fun onSetFailure(error: String?) = Unit
        }
        val failure: VoiceException? = synchronized(peerLock) {
            if (closed.get()) {
                VoiceException("PeerConnection is closed")
            } else {
                try {
                    pc.createOffer(observer, constraints)
                    null
                } catch (e: Exception) {
                    VoiceException("createOffer failed: ${e.message ?: e::class.simpleName}")
                }
            }
        }
        if (failure != null && cont.isActive) {
            cont.resumeWithException(failure)
        }
    }

    override suspend fun setLocalDescription(sdp: String): Unit = suspendCancellableCoroutine { cont ->
        val observer = object : SdpObserver {
            override fun onCreateSuccess(desc: SessionDescription?) = Unit
            override fun onSetSuccess() {
                if (cont.isActive) cont.resume(Unit)
            }
            override fun onCreateFailure(error: String?) = Unit
            override fun onSetFailure(error: String?) {
                if (!cont.isActive) return
                cont.resumeWithException(VoiceException("setLocalDescription failed: ${error ?: "unknown"}"))
            }
        }
        val failure: VoiceException? = synchronized(peerLock) {
            if (closed.get()) {
                VoiceException("PeerConnection is closed")
            } else {
                try {
                    pc.setLocalDescription(observer, SessionDescription(SessionDescription.Type.OFFER, sdp))
                    null
                } catch (e: Exception) {
                    VoiceException("setLocalDescription failed: ${e.message ?: e::class.simpleName}")
                }
            }
        }
        if (failure != null && cont.isActive) {
            cont.resumeWithException(failure)
        }
    }

    override suspend fun setRemoteDescription(sdp: String): Unit = suspendCancellableCoroutine { cont ->
        val observer = object : SdpObserver {
            override fun onCreateSuccess(desc: SessionDescription?) = Unit
            override fun onSetSuccess() {
                if (cont.isActive) cont.resume(Unit)
            }
            override fun onCreateFailure(error: String?) = Unit
            override fun onSetFailure(error: String?) {
                if (!cont.isActive) return
                cont.resumeWithException(VoiceException("setRemoteDescription failed: ${error ?: "unknown"}"))
            }
        }
        val failure: VoiceException? = synchronized(peerLock) {
            if (closed.get()) {
                VoiceException("PeerConnection is closed")
            } else {
                try {
                    pc.setRemoteDescription(observer, SessionDescription(SessionDescription.Type.ANSWER, sdp))
                    null
                } catch (e: Exception) {
                    VoiceException("setRemoteDescription failed: ${e.message ?: e::class.simpleName}")
                }
            }
        }
        if (failure != null && cont.isActive) {
            cont.resumeWithException(failure)
        }
    }

    override fun setMicrophoneEnabled(enabled: Boolean) {
        if (closed.get()) return
        userMicrophoneEnabled = enabled
        if (enabled && (focusSuspended || !audioLease.isAcquired)) {
            val granted = audioLease.reacquire()
            if (granted) {
                setFocusSuspended(false)
                return
            } else {
                setFocusSuspended(true)
                if (!closed.get()) {
                    listener?.onAudioFocusSuspendedChanged(true)
                }
                return
            }
        }
        synchronized(peerLock) {
            if (!closed.get() && !focusSuspended) {
                audioTrack?.setEnabled(effectiveMicrophoneEnabled())
            }
        }
    }

    override fun resumeAudioFocus(): Boolean {
        if (closed.get()) return false
        if (!focusSuspended && audioLease.isAcquired && !audioLease.isFocusMuted) {
            return true
        }
        val granted = audioLease.reacquire()
        if (granted) {
            setFocusSuspended(false)
            return true
        }
        setFocusSuspended(true)
        if (!closed.get()) {
            listener?.onAudioFocusSuspendedChanged(true)
        }
        return false
    }

    override fun restartIce() {
        if (closed.get()) return
        synchronized(peerLock) {
            if (closed.get()) return
            try {
                pc.restartIce()
            } catch (_: Exception) {
                // PeerConnection may already be closing.
            }
        }
    }

    override fun isIceConnected(): Boolean {
        if (closed.get()) return false
        val state = iceConnectionState
        return state == PeerConnection.IceConnectionState.CONNECTED ||
            state == PeerConnection.IceConnectionState.COMPLETED
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) {
            // Wait for any in-flight native disposal on another thread to complete
            // before returning so callers (such as engine.release()) never race pc.dispose().
            synchronized(peerLock) {}
            return
        }
        iceConnectionState = null
        listener = null
        try {
            synchronized(peerLock) {
                for (remoteTrack in remoteAudioTracks) {
                    val _ = runCatching { remoteTrack.removeSink(remoteAudioTrackSink) }
                }
                remoteAudioTracks.clear()
                try {
                    dataChannel?.close()
                } catch (_: Exception) {}
                dataChannel = null
                audioSender = null
                try {
                    audioTrack?.setEnabled(false)
                    audioTrack?.dispose()
                } catch (_: Exception) {}
                audioTrack = null
                try {
                    audioSource?.dispose()
                } catch (_: Exception) {}
                audioSource = null
                try {
                    pc.close()
                } catch (_: Exception) {}
                try {
                    pc.dispose()
                } catch (_: Exception) {}
            }
            try {
                audioLease.release()
            } catch (_: Exception) {}
        } finally {
            onClosed()
        }
    }
}

private class AndroidDataChannel(
    private val nativeDc: DataChannel,
) : VoiceDataChannel {

    @Volatile override var listener: VoiceDataChannelListener? = null
    private val closed = AtomicBoolean(false)
    private val lock = Any()

    init {
        nativeDc.registerObserver(
            object : DataChannel.Observer {
                override fun onBufferedAmountChange(previousAmount: Long) = Unit
                override fun onStateChange() {
                    val opened = synchronized(lock) {
                        if (closed.get()) {
                            false
                        } else {
                            try {
                                nativeDc.state() == DataChannel.State.OPEN
                            } catch (_: Exception) {
                                false
                            }
                        }
                    }
                    if (opened) {
                        listener?.onOpen()
                    }
                }
                override fun onMessage(buffer: DataChannel.Buffer?) {
                    if (closed.get() || buffer == null || buffer.binary) return
                    val bytes = ByteArray(buffer.data.remaining())
                    buffer.data.get(bytes)
                    listener?.onMessage(String(bytes, Charsets.UTF_8))
                }
            },
        )
    }

    override val isOpen: Boolean
        get() = synchronized(lock) {
            if (closed.get()) return@synchronized false
            try {
                nativeDc.state() == DataChannel.State.OPEN
            } catch (_: Exception) {
                false
            }
        }

    override fun send(text: String): Boolean {
        val bytes = text.toByteArray(Charsets.UTF_8)
        return synchronized(lock) {
            if (closed.get()) return@synchronized false
            try {
                if (nativeDc.state() != DataChannel.State.OPEN) return@synchronized false
                nativeDc.send(DataChannel.Buffer(ByteBuffer.wrap(bytes), false))
            } catch (_: Exception) {
                false
            }
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        listener = null
        synchronized(lock) {
            try {
                nativeDc.unregisterObserver()
            } catch (_: Exception) {}
            try {
                nativeDc.close()
            } catch (_: Exception) {}
            try {
                nativeDc.dispose()
            } catch (_: Exception) {}
        }
    }
}

/**
 * Extracts cumulative RX/TX bytes from WebRTC `RTCStatsReport` records.
 * Prefers `"transport"` records when present, falling back to summing `"inbound-rtp"` and
 * `"outbound-rtp"` byte counters.
 */
internal fun extractWebRtcTransportBytes(
    records: List<Pair<String?, Map<String, Any?>>>,
): VoiceTransportStats {
    var transportRx = 0L
    var transportTx = 0L
    var hasTransport = false
    var rtpRx = 0L
    var rtpTx = 0L
    for ((type, members) in records) {
        when (type) {
            "transport" -> {
                hasTransport = true
                transportRx += memberLong(members["bytesReceived"])
                transportTx += memberLong(members["bytesSent"])
            }

            "inbound-rtp" -> {
                rtpRx += memberLong(members["bytesReceived"])
            }

            "outbound-rtp" -> {
                rtpTx += memberLong(members["bytesSent"])
            }
        }
    }
    return if (hasTransport) {
        VoiceTransportStats(bytesReceived = transportRx, bytesSent = transportTx)
    } else {
        VoiceTransportStats(bytesReceived = rtpRx, bytesSent = rtpTx)
    }
}

private fun memberLong(value: Any?): Long = when (value) {
    is Number -> value.toLong().coerceAtLeast(0L)
    is String -> value.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
    else -> 0L
}

private fun updateMonotonicCounter(target: AtomicLong, observed: Long) {
    val safe = observed.coerceAtLeast(0L)
    while (true) {
        val current = target.get()
        if (safe <= current) return
        if (target.compareAndSet(current, safe)) return
    }
}

package app.linkpoint.viewer.wear

import android.content.Context
import android.os.PowerManager
import android.util.Log
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.wear.WearDataLayerPaths
import app.linkpoint.viewer.LinkpointApp
import app.linkpoint.viewer.SessionPresenceSnapshot
import app.linkpoint.viewer.SessionPresenceStore
import app.linkpoint.viewer.SessionPresenceThrottler
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.wearable.DataMap
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Abstraction over Google Play Services Wearable availability so AOSP / F-Droid builds
 * without GMS degrade cleanly without crashes or noisy retries.
 */
internal fun interface WearableAvailabilityChecker {
    fun isWearableAvailable(context: Context): Boolean
}

/**
 * Default [WearableAvailabilityChecker] that verifies Google Play Services availability
 * and catches [Throwable] (including [LinkageError] / [NoClassDefFoundError]) when GMS
 * is absent.
 */
internal object DefaultWearableAvailabilityChecker : WearableAvailabilityChecker {
    override fun isWearableAvailable(context: Context): Boolean = try {
        val appContext = context.applicationContext ?: context
        GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(appContext) ==
            ConnectionResult.SUCCESS
    } catch (_: Throwable) {
        false
    }
}

/**
 * Asynchronous probe that checks whether at least one Wear OS peer node is currently connected.
 */
internal fun interface WearablePeerNodeProbe {
    fun probeConnectedWatch(context: Context, onResult: (Boolean) -> Unit)
}

internal object PlayServicesWearablePeerNodeProbe : WearablePeerNodeProbe {
    private const val TAG = "LinkpointWearBridge"

    override fun probeConnectedWatch(context: Context, onResult: (Boolean) -> Unit) {
        val appContext = context.applicationContext ?: context
        try {
            val _ = Wearable.getNodeClient(appContext)
                .connectedNodes
                .addOnSuccessListener { nodes ->
                    onResult(nodes.isNotEmpty())
                }
                .addOnFailureListener { error ->
                    val _ = runCatching {
                        Log.d(TAG, "Wearable NodeClient connectedNodes skipped/failed: ${error.message}")
                    }
                    onResult(false)
                }
        } catch (t: Throwable) {
            val _ = runCatching {
                Log.d(TAG, "Wearable NodeClient unavailable: ${t.message}")
            }
            onResult(false)
        }
    }
}

/**
 * Delivery policy controlling wearable throttling interval and `setUrgent()` behavior
 * based on device hardware tier and OS Battery Saver mode.
 */
internal data class WearableDeliveryPolicy(
    val minIntervalMs: Long = WearPresencePublisher.WEAR_MIN_INTERVAL_MS,
    val suppressUrgentForNonForced: Boolean = false,
)

internal fun interface WearableDeliveryPolicyProvider {
    fun resolve(context: Context): WearableDeliveryPolicy
}

internal object DefaultWearableDeliveryPolicyProvider : WearableDeliveryPolicyProvider {
    override fun resolve(context: Context): WearableDeliveryPolicy {
        val appContext = context.applicationContext ?: context
        val isConstrainedTier = (appContext as? LinkpointApp)?.deviceTier == DeviceTier.CONSTRAINED
        val isPowerSaveMode = runCatching {
            appContext.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
        }.getOrDefault(false)
        return if (isConstrainedTier || isPowerSaveMode) {
            WearableDeliveryPolicy(
                minIntervalMs = WearPresencePublisher.WEAR_CONSTRAINED_MIN_INTERVAL_MS,
                suppressUrgentForNonForced = true,
            )
        } else {
            WearableDeliveryPolicy(
                minIntervalMs = WearPresencePublisher.WEAR_MIN_INTERVAL_MS,
                suppressUrgentForNonForced = false,
            )
        }
    }
}

/**
 * Minimal gateway around Wearable `DataClient` so unit tests can verify Data Layer payload
 * publishing without a live Play Services runtime.
 */
internal fun interface WearableDataGateway {
    fun putPresenceData(context: Context, path: String, dataMap: DataMap, urgent: Boolean)
}

internal object PlayServicesWearableDataGateway : WearableDataGateway {
    private const val TAG = "LinkpointWearBridge"

    override fun putPresenceData(
        context: Context,
        path: String,
        dataMap: DataMap,
        urgent: Boolean,
    ) {
        val appContext = context.applicationContext ?: context
        try {
            val request = PutDataMapRequest.create(path).apply {
                this.dataMap.putAll(dataMap)
                if (urgent) {
                    val _ = setUrgent()
                }
            }.asPutDataRequest()
            val _ = Wearable.getDataClient(appContext)
                .putDataItem(request)
                .addOnFailureListener { error ->
                    val _ = runCatching {
                        Log.d(TAG, "Wearable DataClient putDataItem skipped/failed: ${error.message}")
                    }
                }
        } catch (t: Throwable) {
            val _ = runCatching {
                Log.d(TAG, "Wearable DataClient unavailable: ${t.message}")
            }
        }
    }
}

private class DynamicPresenceThrottler {
    private var lastPublished: SessionPresenceSnapshot? = null
    private var lastPublishedAtMs: Long = Long.MIN_VALUE
    private var pendingSnapshot: SessionPresenceSnapshot? = null

    fun currentPublished(): SessionPresenceSnapshot? = lastPublished

    fun hasPending(): Boolean = pendingSnapshot != null

    fun remainingDelayMs(nowMs: Long, minIntervalMs: Long): Long? {
        if (pendingSnapshot == null) return null
        if (lastPublishedAtMs == Long.MIN_VALUE) return 0L
        return (minIntervalMs - (nowMs - lastPublishedAtMs)).coerceIn(0L, minIntervalMs)
    }

    fun submit(
        candidate: SessionPresenceSnapshot,
        nowMs: Long,
        minIntervalMs: Long,
        forceImmediate: Boolean = false,
    ): SessionPresenceSnapshot? {
        val normalized = candidate.normalized()
        val previous = lastPublished
        if (previous == normalized) {
            pendingSnapshot = null
            return null
        }

        val immediate = forceImmediate ||
            previous == null ||
            SessionPresenceThrottler.isImmediatePriorityChange(previous, normalized) ||
            (nowMs - lastPublishedAtMs) >= minIntervalMs

        if (immediate) {
            lastPublished = normalized
            lastPublishedAtMs = nowMs
            pendingSnapshot = null
            return normalized
        }

        pendingSnapshot = normalized
        return null
    }

    fun flushIfDue(
        nowMs: Long,
        minIntervalMs: Long,
        force: Boolean = false,
    ): SessionPresenceSnapshot? {
        val pending = pendingSnapshot ?: return null
        if (!force && (nowMs - lastPublishedAtMs) < minIntervalMs) {
            return null
        }
        pendingSnapshot = null
        if (pending == lastPublished) return null
        lastPublished = pending
        lastPublishedAtMs = nowMs
        return pending
    }

    fun reset() {
        lastPublished = null
        lastPublishedAtMs = Long.MIN_VALUE
        pendingSnapshot = null
    }
}

/**
 * Battery-conscious phone-side publisher that forwards [SessionPresenceSnapshot] updates to
 * paired Wear OS watches over the Wearable Data Layer.
 *
 * - Degrades cleanly to a no-op when Google Play Services Wearable is unavailable or when no
 *   Wear OS watch node is connected (caching negative node probes to avoid repeated GMS IPCs
 *   and trailing flush coroutines).
 * - Uses a dynamic throttle window (1.5 s normally, 5 s on [DeviceTier.CONSTRAINED] devices or
 *   in OS Battery Saver mode) so rapid friend-count or audio-level fluctuations do not wake the
 *   watch radio continuously, while high-priority transitions and explicit watch command replies
 *   stay responsive.
 */
object WearPresencePublisher {
    internal const val WEAR_MIN_INTERVAL_MS: Long = 1_500L
    internal const val WEAR_CONSTRAINED_MIN_INTERVAL_MS: Long = 5_000L
    internal const val NEGATIVE_PROBE_CACHE_TTL_MS: Long = 5L * 60L * 1_000L

    private val lock = Any()
    private val throttler = DynamicPresenceThrottler()
    private val flushScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private var hasConnectedWatch: Boolean = false
    private var negativeProbeValidUntilMs: Long = Long.MIN_VALUE
    private var probeInFlight: Boolean = false
    private var probeGeneration: Long = 0L

    private var scheduledFlushCancel: (() -> Unit)? = null
    private var flushGeneration: Long = 0L

    internal var clockMs: () -> Long = { System.currentTimeMillis() }
    internal var trailingFlushScheduler: (delayMs: Long, task: () -> Unit) -> () -> Unit =
        ::defaultTrailingFlushScheduler
    internal var availabilityChecker: WearableAvailabilityChecker = DefaultWearableAvailabilityChecker
    internal var peerNodeProbe: WearablePeerNodeProbe = PlayServicesWearablePeerNodeProbe
    internal var deliveryPolicyProvider: WearableDeliveryPolicyProvider = DefaultWearableDeliveryPolicyProvider
    internal var effectiveSnapshotReader: (Context) -> SessionPresenceSnapshot = { context ->
        SessionPresenceStore.readEffective(context)
    }
    internal var dataGateway: WearableDataGateway = PlayServicesWearableDataGateway

    /**
     * Marks a Wear OS watch as connected without triggering an immediate sync (used when an
     * incoming watch command arrives and is about to publish its own response).
     */
    fun markWatchConnected() {
        synchronized(lock) {
            hasConnectedWatch = true
            negativeProbeValidUntilMs = Long.MIN_VALUE
            probeInFlight = false
            probeGeneration++
        }
    }

    /**
     * Clears the connected-watch flag, cancels any pending trailing flush, and resets the
     * throttler so no further Data Layer IPCs are dispatched while disconnected.
     */
    fun markWatchDisconnected() {
        val nowMs = clockMs()
        val cancelPrevious = synchronized(lock) {
            hasConnectedWatch = false
            negativeProbeValidUntilMs = nowMs + NEGATIVE_PROBE_CACHE_TTL_MS
            probeInFlight = false
            probeGeneration++
            flushGeneration++
            val prev = scheduledFlushCancel
            scheduledFlushCancel = null
            throttler.reset()
            prev
        }
        cancelPrevious?.invoke()
    }

    /**
     * Updates cached watch connectivity state (for example from `onCapabilityChanged`).
     * When [connected] is `true`, triggers an immediate forced sync of the latest effective
     * presence snapshot; when `false`, tears down pending flushes and resets the throttler.
     */
    fun onWatchConnectivityChanged(context: Context, connected: Boolean) {
        if (connected) {
            markWatchConnected()
            val appContext = context.applicationContext ?: context
            if (availabilityChecker.isWearableAvailable(appContext)) {
                val latest = effectiveSnapshotReader(appContext)
                val _ = publish(appContext, latest, forceImmediate = true)
            }
        } else {
            markWatchDisconnected()
        }
    }

    /**
     * Publishes [snapshot] to `/linkpoint/presence/snapshot` when Play Services Wearable is
     * available, a watch node is connected, and the update passes deduplication/throttling.
     * Returns `true` if dispatched.
     *
     * When no watch is known to be connected, skips `DataClient` IPCs and trailing flush
     * scheduling and probes `NodeClient.connectedNodes` at most once per
     * [NEGATIVE_PROBE_CACHE_TTL_MS].
     * When [forceImmediate] is `true`, deduplication is bypassed and the payload stays urgent so
     * explicit resync requests (`WearCommand.RequestSync`) always push the latest snapshot.
     */
    fun publish(
        context: Context,
        snapshot: SessionPresenceSnapshot,
        forceImmediate: Boolean = false,
    ): Boolean {
        if (!availabilityChecker.isWearableAvailable(context)) {
            return false
        }
        val nowMs = clockMs()
        val appContext = context.applicationContext ?: context
        var launchProbeGeneration: Long? = null

        val watchConnected = synchronized(lock) {
            if (!hasConnectedWatch) {
                val cacheExpired = negativeProbeValidUntilMs == Long.MIN_VALUE ||
                    nowMs >= negativeProbeValidUntilMs
                if (!probeInFlight && cacheExpired) {
                    probeInFlight = true
                    probeGeneration++
                    launchProbeGeneration = probeGeneration
                }
                false
            } else {
                true
            }
        }

        if (!watchConnected) {
            val generation = launchProbeGeneration
            if (generation != null) {
                peerNodeProbe.probeConnectedWatch(appContext) { connected ->
                    onPeerNodeProbeResult(appContext, generation, connected)
                }
            }
            return false
        }

        val policy = deliveryPolicyProvider.resolve(appContext)
        var cancelPrevious: (() -> Unit)? = null
        var scheduleDelayMs: Long? = null
        var scheduleGeneration = 0L
        var urgent = false

        val accepted = synchronized(lock) {
            if (!hasConnectedWatch) {
                return false
            }
            val previous = throttler.currentPublished()
            if (forceImmediate) {
                throttler.reset()
            }
            val emitted = throttler.submit(
                candidate = snapshot,
                nowMs = nowMs,
                minIntervalMs = policy.minIntervalMs,
                forceImmediate = forceImmediate,
            )
            if (emitted != null) {
                flushGeneration++
                cancelPrevious = scheduledFlushCancel
                scheduledFlushCancel = null
                urgent = if (forceImmediate) {
                    true
                } else if (policy.suppressUrgentForNonForced) {
                    false
                } else {
                    previous == null ||
                        SessionPresenceThrottler.isImmediatePriorityChange(previous, emitted)
                }
            } else if (!throttler.hasPending()) {
                flushGeneration++
                cancelPrevious = scheduledFlushCancel
                scheduledFlushCancel = null
            } else if (scheduledFlushCancel == null) {
                flushGeneration++
                scheduleGeneration = flushGeneration
                scheduleDelayMs = throttler.remainingDelayMs(nowMs, policy.minIntervalMs)
            }
            emitted
        }

        cancelPrevious?.invoke()

        if (accepted == null) {
            val delayMs = scheduleDelayMs
            if (delayMs != null) {
                scheduleTrailingFlush(appContext, delayMs, scheduleGeneration)
            }
            return false
        }

        val dataMap = SessionPresenceDataMapCodec.toDataMap(accepted, updatedAtMs = nowMs)
        dataGateway.putPresenceData(
            context = appContext,
            path = WearDataLayerPaths.PRESENCE_DATA_PATH,
            dataMap = dataMap,
            urgent = urgent,
        )
        return true
    }

    /**
     * Flushes any deferred snapshot if its throttle window has elapsed and a watch is connected.
     */
    fun flushPending(context: Context, force: Boolean = false): Boolean {
        if (!availabilityChecker.isWearableAvailable(context)) {
            return false
        }
        val appContext = context.applicationContext ?: context
        val nowMs = clockMs()
        val policy = deliveryPolicyProvider.resolve(appContext)
        var cancelPrevious: (() -> Unit)? = null
        var rescheduleDelayMs: Long? = null
        var scheduleGeneration = 0L

        val accepted = synchronized(lock) {
            flushGeneration++
            cancelPrevious = scheduledFlushCancel
            scheduledFlushCancel = null
            if (!hasConnectedWatch) {
                throttler.reset()
                null
            } else {
                val flushed = throttler.flushIfDue(
                    nowMs = nowMs,
                    minIntervalMs = policy.minIntervalMs,
                    force = force,
                )
                if (flushed == null && throttler.hasPending()) {
                    scheduleGeneration = flushGeneration
                    rescheduleDelayMs = throttler.remainingDelayMs(nowMs, policy.minIntervalMs)
                }
                flushed
            }
        }

        cancelPrevious?.invoke()

        if (accepted == null) {
            val delayMs = rescheduleDelayMs
            if (delayMs != null) {
                scheduleTrailingFlush(appContext, delayMs, scheduleGeneration)
            }
            return false
        }

        val dataMap = SessionPresenceDataMapCodec.toDataMap(accepted, updatedAtMs = nowMs)
        dataGateway.putPresenceData(
            context = appContext,
            path = WearDataLayerPaths.PRESENCE_DATA_PATH,
            dataMap = dataMap,
            urgent = false,
        )
        return true
    }

    internal fun resetForTesting() {
        val cancelPrevious = synchronized(lock) {
            hasConnectedWatch = false
            negativeProbeValidUntilMs = Long.MIN_VALUE
            probeInFlight = false
            probeGeneration++
            flushGeneration++
            val prev = scheduledFlushCancel
            scheduledFlushCancel = null
            throttler.reset()
            prev
        }
        cancelPrevious?.invoke()
        clockMs = { System.currentTimeMillis() }
        trailingFlushScheduler = ::defaultTrailingFlushScheduler
        availabilityChecker = DefaultWearableAvailabilityChecker
        peerNodeProbe = PlayServicesWearablePeerNodeProbe
        deliveryPolicyProvider = DefaultWearableDeliveryPolicyProvider
        effectiveSnapshotReader = { context -> SessionPresenceStore.readEffective(context) }
        dataGateway = PlayServicesWearableDataGateway
    }

    private fun onPeerNodeProbeResult(
        appContext: Context,
        generation: Long,
        connected: Boolean,
    ) {
        val nowMs = clockMs()
        val shouldPublishLatest = synchronized(lock) {
            if (generation != probeGeneration) {
                return
            }
            probeInFlight = false
            if (connected) {
                hasConnectedWatch = true
                negativeProbeValidUntilMs = Long.MIN_VALUE
                true
            } else {
                hasConnectedWatch = false
                negativeProbeValidUntilMs = nowMs + NEGATIVE_PROBE_CACHE_TTL_MS
                false
            }
        }
        if (shouldPublishLatest && availabilityChecker.isWearableAvailable(appContext)) {
            val latest = effectiveSnapshotReader(appContext)
            val _ = publish(appContext, latest, forceImmediate = true)
        }
    }

    private fun defaultTrailingFlushScheduler(delayMs: Long, task: () -> Unit): () -> Unit {
        val job = flushScope.launch {
            if (delayMs > 0L) {
                delay(delayMs)
            }
            task()
        }
        return { job.cancel() }
    }

    private fun scheduleTrailingFlush(context: Context, delayMs: Long, generation: Long) {
        val appContext = context.applicationContext ?: context
        var executed = false
        val handle = trailingFlushScheduler(delayMs) {
            executed = true
            val _ = flushPending(appContext, force = false)
        }
        val shouldCancel = synchronized(lock) {
            if (
                hasConnectedWatch &&
                flushGeneration == generation &&
                throttler.hasPending() &&
                scheduledFlushCancel == null
            ) {
                scheduledFlushCancel = handle
                false
            } else {
                !executed
            }
        }
        if (shouldCancel) {
            handle()
        }
    }
}

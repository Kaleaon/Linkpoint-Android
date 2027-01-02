package app.linkpoint.viewer.wear

import android.app.UiModeManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.util.Log
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.wear.WearCameraStatusSnapshot
import app.linkpoint.core.wear.WearColorVisionMode
import app.linkpoint.core.wear.WearDataLayerPaths
import app.linkpoint.core.wear.WearGesturesSnapshot
import app.linkpoint.core.wear.WearImUnreadSnapshot
import app.linkpoint.core.wear.WearLocalChatSnapshot
import app.linkpoint.core.wear.WearOffersSnapshot
import app.linkpoint.core.wear.WearOutfitSwitchState
import app.linkpoint.core.wear.WearOutfitsSnapshot
import app.linkpoint.core.wear.WearRadarSnapshot
import app.linkpoint.core.wear.WearRoutineRunState
import app.linkpoint.core.wear.WearRoutinesSnapshot
import app.linkpoint.viewer.SessionPresenceSnapshot
import app.linkpoint.viewer.SessionPresenceStore
import app.linkpoint.viewer.SessionPresenceThrottler
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.locale.AppLocaleController
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.wearable.DataMap
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Abstraction over Google Play Services Wearable availability so AOSP / F-Droid builds
 * without GMS degrade cleanly without crashes or noisy retries.
 */
fun interface WearableAvailabilityChecker {
    fun isWearableAvailable(context: Context): Boolean
}

/**
 * Default [WearableAvailabilityChecker] that verifies Google Play Services availability
 * and catches [Throwable] (including [LinkageError] / [NoClassDefFoundError]) when GMS
 * is absent.
 */
object DefaultWearableAvailabilityChecker : WearableAvailabilityChecker {
    override fun isWearableAvailable(context: Context): Boolean = try {
        val appContext = context.applicationContext ?: context
        GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(appContext) ==
            ConnectionResult.SUCCESS
    } catch (_: Throwable) {
        false
    }
}

/**
 * Asynchronous probe for connected Wear OS peer nodes so [WearPresencePublisher] skips
 * Data Layer IPCs when no watch is paired or connected.
 */
fun interface WearableNodeProbe {
    fun probeConnectedNodes(context: Context, onResult: (hasConnectedNodes: Boolean) -> Unit)
}

object PlayServicesWearableNodeProbe : WearableNodeProbe {
    private const val TAG = "LinkpointWearBridge"

    override fun probeConnectedNodes(context: Context, onResult: (hasConnectedNodes: Boolean) -> Unit) {
        val appContext = context.applicationContext ?: context
        try {
            val _ = Wearable.getNodeClient(appContext)
                .connectedNodes
                .addOnSuccessListener { nodes ->
                    onResult(nodes.isNotEmpty())
                }
                .addOnFailureListener { error ->
                    val _ = runCatching {
                        Log.d(TAG, "Wearable NodeClient connectedNodes probe failed: ${error.message}")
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
 * Policy hook determining whether the host device should relax Wearable Data Layer urgency
 * and widen throttle intervals (e.g., [DeviceTier.CONSTRAINED] hardware or OS Battery Saver).
 */
fun interface WearablePowerPolicy {
    fun isConstrainedOrPowerSave(context: Context): Boolean
}

object DefaultWearablePowerPolicy : WearablePowerPolicy {
    override fun isConstrainedOrPowerSave(context: Context): Boolean {
        val appContext = context.applicationContext ?: context
        if (ViewerHostBridge.deviceTier(appContext) == DeviceTier.CONSTRAINED) {
            return true
        }
        val powerManager = runCatching {
            appContext.getSystemService(PowerManager::class.java)
        }.getOrNull()
        return runCatching { powerManager?.isPowerSaveMode == true }.getOrDefault(false)
    }
}

/**
 * Minimal gateway around Wearable `DataClient` so unit tests can verify Data Layer payload
 * publishing without a live Play Services runtime.
 */
fun interface WearableDataGateway {
    fun putPresenceData(context: Context, path: String, dataMap: DataMap, urgent: Boolean)
}

object PlayServicesWearableDataGateway : WearableDataGateway {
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

private class DynamicWearPresenceThrottler {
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

    fun flushIfDue(nowMs: Long, minIntervalMs: Long, force: Boolean = false): SessionPresenceSnapshot? {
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
 *   Wear OS watch node is connected (caching negative node probes for 5 minutes).
 * - Uses a dynamic-interval throttler (1.5 s normally, 5 s on [DeviceTier.CONSTRAINED] devices
 *   or when OS Battery Saver is enabled) so rapid friend-count or audio-level fluctuations do
 *   not wake the watch radio continuously, while high-priority transitions are delivered promptly
 *   and explicit [forceImmediate] resyncs remain urgent.
 */
object WearPresencePublisher {
    const val WEAR_MIN_INTERVAL_MS: Long = 1_500L
    const val CONSTRAINED_WEAR_MIN_INTERVAL_MS: Long = 5_000L
    const val NEGATIVE_NODE_PROBE_TTL_MS: Long = 5L * 60L * 1_000L
    const val WEAR_COMPANION_CAPABILITY: String = "linkpoint_wear_companion"

    private val lock = Any()
    private val throttler = DynamicWearPresenceThrottler()
    private val flushScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private var hasConnectedWatch: Boolean = false
    private val _watchConnected = MutableStateFlow(false)
    val watchConnected: StateFlow<Boolean> = _watchConnected.asStateFlow()
    private var nodeProbeInFlight: Boolean = false
    private var lastNegativeProbeAtMs: Long = Long.MIN_VALUE
    private var watchStateGeneration: Long = 0L

    private var scheduledFlushCancel: (() -> Unit)? = null
    private var flushGeneration: Long = 0L

    var clockMs: () -> Long = { System.currentTimeMillis() }
    var trailingFlushScheduler: (delayMs: Long, task: () -> Unit) -> () -> Unit =
        ::defaultTrailingFlushScheduler
    var availabilityChecker: WearableAvailabilityChecker = DefaultWearableAvailabilityChecker
    var nodeProbe: WearableNodeProbe = PlayServicesWearableNodeProbe
    var powerPolicy: WearablePowerPolicy = DefaultWearablePowerPolicy
    var latestSnapshotProvider: (Context) -> SessionPresenceSnapshot = { ctx ->
        SessionPresenceStore.readEffective(ctx)
    }
    var languageTagProvider: (Context) -> String = { ctx ->
        runCatching { AppLocaleController.readActiveTag(ctx) }.getOrDefault("")
    }
    var uiSoundsEnabledProvider: (Context) -> Boolean = ::readStoredUiSoundsEnabled
    var hapticFeedbackEnabledProvider: (Context) -> Boolean = ::readStoredHapticFeedbackEnabled
    var paletteKeyProvider: (Context) -> String = ::readStoredPaletteKey
    var layoutPackKeyProvider: (Context) -> String = ::readStoredLayoutPackKey
    var highContrastProvider: (Context) -> Boolean = ::readSystemHighContrastEnabled
    var colorVisionModeProvider: (Context) -> WearColorVisionMode = ::readStoredColorVisionMode
    var dataGateway: WearableDataGateway = PlayServicesWearableDataGateway

    /**
     * Immediately pushes the latest presence snapshot together with the current per-app language
     * tag to any connected Wear OS watch.
     */
    fun publishLocaleUpdate(context: Context): Boolean {
        val appContext = context.applicationContext ?: context
        val latest = latestSnapshotProvider(appContext)
        return publish(appContext, latest, forceImmediate = true)
    }

    /**
     * Immediately pushes the latest presence snapshot together with the current phone UI sound
     * and haptic feedback preferences to any connected Wear OS watch.
     */
    fun publishAudioPreferencesUpdate(context: Context): Boolean {
        val appContext = context.applicationContext ?: context
        val latest = latestSnapshotProvider(appContext)
        return publish(appContext, latest, forceImmediate = true)
    }

    /**
     * Immediately pushes the latest presence snapshot together with the current phone theme
     * palette key to any connected Wear OS watch.
     */
    fun publishPaletteUpdate(context: Context): Boolean {
        val appContext = context.applicationContext ?: context
        val latest = latestSnapshotProvider(appContext)
        return publish(appContext, latest, forceImmediate = true)
    }

    /**
     * Immediately pushes the latest presence snapshot together with the current phone layout
     * pack key to any connected Wear OS watch.
     */
    fun publishLayoutPackUpdate(context: Context): Boolean {
        val appContext = context.applicationContext ?: context
        val latest = latestSnapshotProvider(appContext)
        return publish(appContext, latest, forceImmediate = true)
    }

    /**
     * Marks a Wear OS watch as connected, clearing any negative probe cache. When [forceSync]
     * is `true` and [context] is provided, immediately publishes the latest effective snapshot
     * with `forceImmediate = true`.
     */
    fun markWatchConnected(context: Context? = null, forceSync: Boolean = false) {
        synchronized(lock) {
            hasConnectedWatch = true
            _watchConnected.value = true
            nodeProbeInFlight = false
            lastNegativeProbeAtMs = Long.MIN_VALUE
            watchStateGeneration++
        }
        if (forceSync && context != null) {
            val appContext = context.applicationContext ?: context
            val latest = latestSnapshotProvider(appContext)
            val _ = publish(appContext, latest, forceImmediate = true)
            WearCompanionPublisher.publishAllLatest(appContext, forceImmediate = true)
        }
    }

    /**
     * Marks the Wear OS watch as disconnected, cancels any scheduled trailing flush, resets
     * the throttler, and starts the negative-probe cooldown window.
     */
    fun markWatchDisconnected() {
        val nowMs = clockMs()
        val cancelPrevious = synchronized(lock) {
            hasConnectedWatch = false
            _watchConnected.value = false
            nodeProbeInFlight = false
            lastNegativeProbeAtMs = nowMs
            watchStateGeneration++
            flushGeneration++
            val prev = scheduledFlushCancel
            scheduledFlushCancel = null
            throttler.reset()
            prev
        }
        cancelPrevious?.invoke()
        WearCompanionPublisher.onWatchDisconnected()
    }

    /**
     * Publishes [snapshot] to `/linkpoint/presence/snapshot` when Play Services Wearable is
     * available, a watch node is connected, and the update passes deduplication/throttling.
     * Returns `true` if dispatched.
     *
     * When [forceImmediate] is `true`, deduplication is bypassed so explicit resync requests
     * (`WearCommand.RequestSync`) always push the latest snapshot to the watch as urgent.
     * When a non-priority update is deferred by the throttle window, a cancellable trailing
     * [flushPending] is scheduled so the deferred snapshot is eventually delivered.
     */
    fun publish(
        context: Context,
        snapshot: SessionPresenceSnapshot,
        forceImmediate: Boolean = false,
    ): Boolean {
        if (!availabilityChecker.isWearableAvailable(context)) {
            return false
        }
        val appContext = context.applicationContext ?: context
        val nowMs = clockMs()
        var shouldProbe = false
        var probeGeneration = 0L

        val watchConnected = synchronized(lock) {
            if (hasConnectedWatch) {
                true
            } else {
                val elapsedSinceNegative = nowMs - lastNegativeProbeAtMs
                val negativeCacheValid = lastNegativeProbeAtMs != Long.MIN_VALUE &&
                    elapsedSinceNegative >= 0L &&
                    elapsedSinceNegative < NEGATIVE_NODE_PROBE_TTL_MS
                if (!nodeProbeInFlight && !negativeCacheValid) {
                    nodeProbeInFlight = true
                    probeGeneration = watchStateGeneration
                    shouldProbe = true
                }
                false
            }
        }

        if (!watchConnected) {
            if (shouldProbe) {
                triggerConnectedNodeProbe(appContext, probeGeneration)
            }
            return false
        }

        val constrainedOrPowerSave = powerPolicy.isConstrainedOrPowerSave(appContext)
        val minIntervalMs = if (constrainedOrPowerSave) {
            CONSTRAINED_WEAR_MIN_INTERVAL_MS
        } else {
            WEAR_MIN_INTERVAL_MS
        }

        var cancelPrevious: (() -> Unit)? = null
        var scheduleDelayMs: Long? = null
        var scheduleGeneration = 0L
        var urgent = false

        val accepted = synchronized(lock) {
            if (!hasConnectedWatch) {
                return@synchronized null
            }
            val previous = throttler.currentPublished()
            if (forceImmediate) {
                throttler.reset()
            }
            val emitted = throttler.submit(
                candidate = snapshot,
                nowMs = nowMs,
                minIntervalMs = minIntervalMs,
                forceImmediate = forceImmediate,
            )
            if (emitted != null) {
                flushGeneration++
                cancelPrevious = scheduledFlushCancel
                scheduledFlushCancel = null
                urgent = if (constrainedOrPowerSave) {
                    forceImmediate
                } else {
                    forceImmediate ||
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
                scheduleDelayMs = throttler.remainingDelayMs(nowMs, minIntervalMs)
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

        val appLanguageTag = languageTagProvider(appContext)
        val uiSoundsEnabled = uiSoundsEnabledProvider(appContext)
        val hapticFeedbackEnabled = hapticFeedbackEnabledProvider(appContext)
        val paletteKey = paletteKeyProvider(appContext)
        val layoutPackKey = layoutPackKeyProvider(appContext)
        val highContrast = highContrastProvider(appContext)
        val colorVisionMode = colorVisionModeProvider(appContext)
        val dataMap = SessionPresenceDataMapCodec.toDataMap(
            snapshot = accepted,
            updatedAtMs = nowMs,
            appLanguageTag = appLanguageTag,
            uiSoundsEnabled = uiSoundsEnabled,
            hapticFeedbackEnabled = hapticFeedbackEnabled,
            paletteKey = paletteKey,
            layoutPackKey = layoutPackKey,
            highContrast = highContrast,
            colorVisionMode = colorVisionMode,
        )
        dataGateway.putPresenceData(
            context = appContext,
            path = WearDataLayerPaths.PRESENCE_DATA_PATH,
            dataMap = dataMap,
            urgent = urgent,
        )
        return true
    }

    /**
     * Flushes any deferred snapshot if its throttle window has elapsed.
     */
    fun flushPending(context: Context, force: Boolean = false): Boolean {
        if (!availabilityChecker.isWearableAvailable(context)) {
            return false
        }
        val appContext = context.applicationContext ?: context
        val watchConnected = synchronized(lock) { hasConnectedWatch }
        if (!watchConnected) {
            return false
        }

        val nowMs = clockMs()
        val constrainedOrPowerSave = powerPolicy.isConstrainedOrPowerSave(appContext)
        val minIntervalMs = if (constrainedOrPowerSave) {
            CONSTRAINED_WEAR_MIN_INTERVAL_MS
        } else {
            WEAR_MIN_INTERVAL_MS
        }

        var cancelPrevious: (() -> Unit)? = null
        var rescheduleDelayMs: Long? = null
        var scheduleGeneration = 0L

        val accepted = synchronized(lock) {
            if (!hasConnectedWatch) {
                return@synchronized null
            }
            flushGeneration++
            cancelPrevious = scheduledFlushCancel
            scheduledFlushCancel = null
            val flushed = throttler.flushIfDue(
                nowMs = nowMs,
                minIntervalMs = minIntervalMs,
                force = force,
            )
            if (flushed == null && throttler.hasPending()) {
                scheduleGeneration = flushGeneration
                rescheduleDelayMs = throttler.remainingDelayMs(nowMs, minIntervalMs)
            }
            flushed
        }

        cancelPrevious?.invoke()

        if (accepted == null) {
            val delayMs = rescheduleDelayMs
            if (delayMs != null) {
                scheduleTrailingFlush(appContext, delayMs, scheduleGeneration)
            }
            return false
        }

        val appLanguageTag = languageTagProvider(appContext)
        val uiSoundsEnabled = uiSoundsEnabledProvider(appContext)
        val hapticFeedbackEnabled = hapticFeedbackEnabledProvider(appContext)
        val paletteKey = paletteKeyProvider(appContext)
        val layoutPackKey = layoutPackKeyProvider(appContext)
        val highContrast = highContrastProvider(appContext)
        val colorVisionMode = colorVisionModeProvider(appContext)
        val dataMap = SessionPresenceDataMapCodec.toDataMap(
            snapshot = accepted,
            updatedAtMs = nowMs,
            appLanguageTag = appLanguageTag,
            uiSoundsEnabled = uiSoundsEnabled,
            hapticFeedbackEnabled = hapticFeedbackEnabled,
            paletteKey = paletteKey,
            layoutPackKey = layoutPackKey,
            highContrast = highContrast,
            colorVisionMode = colorVisionMode,
        )
        dataGateway.putPresenceData(
            context = appContext,
            path = WearDataLayerPaths.PRESENCE_DATA_PATH,
            dataMap = dataMap,
            urgent = false,
        )
        return true
    }

    fun resetForTesting() {
        val cancelPrevious = synchronized(lock) {
            hasConnectedWatch = false
            _watchConnected.value = false
            nodeProbeInFlight = false
            lastNegativeProbeAtMs = Long.MIN_VALUE
            watchStateGeneration++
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
        nodeProbe = PlayServicesWearableNodeProbe
        powerPolicy = DefaultWearablePowerPolicy
        latestSnapshotProvider = { ctx -> SessionPresenceStore.readEffective(ctx) }
        languageTagProvider = { ctx ->
            runCatching { AppLocaleController.readActiveTag(ctx) }.getOrDefault("")
        }
        uiSoundsEnabledProvider = ::readStoredUiSoundsEnabled
        hapticFeedbackEnabledProvider = ::readStoredHapticFeedbackEnabled
        paletteKeyProvider = ::readStoredPaletteKey
        layoutPackKeyProvider = ::readStoredLayoutPackKey
        highContrastProvider = ::readSystemHighContrastEnabled
        colorVisionModeProvider = ::readStoredColorVisionMode
        dataGateway = PlayServicesWearableDataGateway
        WearCompanionPublisher.resetForTesting()
    }

    private fun readStoredUiSoundsEnabled(context: Context): Boolean = runCatching {
        val prefs = (context.applicationContext ?: context)
            .getSharedPreferences(Prefs.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.getBoolean("ui_sounds_on", true) && prefs.getBoolean("ui_interaction_sounds_on", true)
    }.getOrDefault(true)

    private fun readStoredHapticFeedbackEnabled(context: Context): Boolean = runCatching {
        val prefs = (context.applicationContext ?: context)
            .getSharedPreferences(Prefs.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.getBoolean("haptic_feedback_enabled", true)
    }.getOrDefault(true)

    private fun readStoredPaletteKey(context: Context): String = runCatching {
        val prefs = (context.applicationContext ?: context)
            .getSharedPreferences(Prefs.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.getString("palette", "").orEmpty().trim()
    }.getOrDefault("")

    private fun readStoredLayoutPackKey(context: Context): String = runCatching {
        val prefs = (context.applicationContext ?: context)
            .getSharedPreferences(Prefs.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.getString("layout", "").orEmpty().trim()
    }.getOrDefault("")

    private fun readSystemHighContrastEnabled(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return false
        return runCatching {
            val uiModeManager = (context.applicationContext ?: context)
                .getSystemService(UiModeManager::class.java)
            (uiModeManager?.contrast ?: 0f) >= 0.5f
        }.getOrDefault(false)
    }

    private fun readStoredColorVisionMode(context: Context): WearColorVisionMode = runCatching {
        val prefs = (context.applicationContext ?: context)
            .getSharedPreferences(Prefs.PREFS_NAME, Context.MODE_PRIVATE)
        WearColorVisionMode.fromKey(prefs.getString("color_vision_mode", WearColorVisionMode.OFF.storageKey))
    }.getOrDefault(WearColorVisionMode.OFF)

    fun ensureWatchConnectedOrProbe(context: Context): Boolean {
        if (!availabilityChecker.isWearableAvailable(context)) {
            return false
        }
        val appContext = context.applicationContext ?: context
        val nowMs = clockMs()
        var shouldProbe = false
        var probeGeneration = 0L

        val watchConnected = synchronized(lock) {
            if (hasConnectedWatch) {
                true
            } else {
                val elapsedSinceNegative = nowMs - lastNegativeProbeAtMs
                val negativeCacheValid = lastNegativeProbeAtMs != Long.MIN_VALUE &&
                    elapsedSinceNegative >= 0L &&
                    elapsedSinceNegative < NEGATIVE_NODE_PROBE_TTL_MS
                if (!nodeProbeInFlight && !negativeCacheValid) {
                    nodeProbeInFlight = true
                    probeGeneration = watchStateGeneration
                    shouldProbe = true
                }
                false
            }
        }

        if (!watchConnected && shouldProbe) {
            triggerConnectedNodeProbe(appContext, probeGeneration)
        }
        return watchConnected
    }

    private fun triggerConnectedNodeProbe(appContext: Context, probeGeneration: Long) {
        val handleResult: (Boolean) -> Unit = { connected ->
            val shouldPublishLatest = synchronized(lock) {
                nodeProbeInFlight = false
                if (watchStateGeneration != probeGeneration) {
                    false
                } else if (connected) {
                    hasConnectedWatch = true
                    _watchConnected.value = true
                    lastNegativeProbeAtMs = Long.MIN_VALUE
                    true
                } else {
                    hasConnectedWatch = false
                    _watchConnected.value = false
                    lastNegativeProbeAtMs = clockMs()
                    false
                }
            }
            if (shouldPublishLatest) {
                val latest = latestSnapshotProvider(appContext)
                val _ = publish(appContext, latest, forceImmediate = false)
                WearCompanionPublisher.publishAllLatest(appContext, forceImmediate = false)
            }
        }
        try {
            nodeProbe.probeConnectedNodes(appContext, handleResult)
        } catch (_: Throwable) {
            handleResult(false)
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
            if (hasConnectedWatch && flushGeneration == generation && throttler.hasPending() && scheduledFlushCancel == null) {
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

private class PathPayloadThrottler<T>(
    private val contentEquals: (T, T) -> Boolean,
) {
    private var lastPublished: T? = null
    private var lastPublishedAtMs: Long = Long.MIN_VALUE
    private var pendingSnapshot: T? = null

    fun currentPublished(): T? = lastPublished

    fun currentPending(): T? = pendingSnapshot

    fun hasPending(): Boolean = pendingSnapshot != null

    fun clearPending() {
        pendingSnapshot = null
    }

    fun remainingDelayMs(nowMs: Long, minIntervalMs: Long): Long? {
        if (pendingSnapshot == null) return null
        if (lastPublishedAtMs == Long.MIN_VALUE) return 0L
        return (minIntervalMs - (nowMs - lastPublishedAtMs)).coerceIn(0L, minIntervalMs)
    }

    fun tryAccept(
        candidate: T,
        nowMs: Long,
        minIntervalMs: Long,
        forceImmediate: Boolean,
        priorityBypass: Boolean = false,
    ): Boolean {
        val previous = lastPublished
        if (!forceImmediate && previous != null && contentEquals(previous, candidate)) {
            pendingSnapshot = null
            return false
        }
        val elapsed = if (lastPublishedAtMs == Long.MIN_VALUE) Long.MAX_VALUE else nowMs - lastPublishedAtMs
        if (!forceImmediate && !priorityBypass && previous != null && elapsed < minIntervalMs) {
            pendingSnapshot = candidate
            return false
        }
        lastPublished = candidate
        lastPublishedAtMs = nowMs
        pendingSnapshot = null
        return true
    }

    fun flushIfDue(nowMs: Long, minIntervalMs: Long, force: Boolean = false): T? {
        val pending = pendingSnapshot ?: return null
        val elapsed = if (lastPublishedAtMs == Long.MIN_VALUE) Long.MAX_VALUE else nowMs - lastPublishedAtMs
        if (!force && elapsed < minIntervalMs) {
            return null
        }
        pendingSnapshot = null
        val previous = lastPublished
        if (previous != null && contentEquals(previous, pending)) {
            return null
        }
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

private class CompanionChannelState<T>(
    val path: String,
    val normalIntervalMs: Long,
    val constrainedIntervalMs: Long,
    contentEquals: (T, T) -> Boolean,
    val toDataMap: (T, Long) -> DataMap,
) {
    val throttler = PathPayloadThrottler(contentEquals)
    var latest: T? = null
    var scheduledFlushCancel: (() -> Unit)? = null
    var flushGeneration: Long = 0L

    fun cancelAndResetLocked(clearLatest: Boolean): (() -> Unit)? {
        flushGeneration++
        val prev = scheduledFlushCancel
        scheduledFlushCancel = null
        throttler.reset()
        if (clearLatest) {
            latest = null
        }
        return prev
    }
}

/**
 * Battery-conscious phone-side publisher for interactive Wear OS companion DataItems:
 * - `/linkpoint/im/unread` (capped at 5 threads, 120-char previews)
 * - `/linkpoint/radar/nearby` (capped at 12 closest avatars)
 * - `/linkpoint/routines/state` (capped at 8 Quick Routines + live status)
 * - `/linkpoint/camera/status` (remote shutter feedback)
 *
 * Reuses [WearPresencePublisher]'s Play Services availability, connected-node probe, power policy,
 * clock, trailing-flush scheduler, and Wearable DataClient gateway so disconnected or non-GMS
 * devices remain zero-cost no-ops while throttled updates coalesce and flush once cooldown ends.
 */
object WearCompanionPublisher {
    const val IM_MIN_INTERVAL_MS: Long = 2_000L
    const val CONSTRAINED_IM_MIN_INTERVAL_MS: Long = 8_000L
    const val RADAR_MIN_INTERVAL_MS: Long = 4_000L
    const val CONSTRAINED_RADAR_MIN_INTERVAL_MS: Long = 12_000L
    const val ROUTINES_MIN_INTERVAL_MS: Long = 1_500L
    const val CONSTRAINED_ROUTINES_MIN_INTERVAL_MS: Long = 5_000L
    const val OFFERS_MIN_INTERVAL_MS: Long = 1_500L
    const val CONSTRAINED_OFFERS_MIN_INTERVAL_MS: Long = 5_000L
    const val OUTFITS_MIN_INTERVAL_MS: Long = 4_000L
    const val CONSTRAINED_OUTFITS_MIN_INTERVAL_MS: Long = 12_000L
    const val LOCAL_CHAT_MIN_INTERVAL_MS: Long = 2_000L
    const val CONSTRAINED_LOCAL_CHAT_MIN_INTERVAL_MS: Long = 8_000L
    const val GESTURES_MIN_INTERVAL_MS: Long = 4_000L
    const val CONSTRAINED_GESTURES_MIN_INTERVAL_MS: Long = 12_000L

    private val lock = Any()
    private val imChannel = CompanionChannelState<WearImUnreadSnapshot>(
        path = WearDataLayerPaths.IM_UNREAD_DATA_PATH,
        normalIntervalMs = IM_MIN_INTERVAL_MS,
        constrainedIntervalMs = CONSTRAINED_IM_MIN_INTERVAL_MS,
        contentEquals = { a, b -> a.contentEquals(b) },
        toDataMap = { snapshot, updatedAtMs -> WearCompanionDataMapCodec.toDataMap(snapshot, updatedAtMs = updatedAtMs) },
    )
    private val radarChannel = CompanionChannelState<WearRadarSnapshot>(
        path = WearDataLayerPaths.RADAR_NEARBY_DATA_PATH,
        normalIntervalMs = RADAR_MIN_INTERVAL_MS,
        constrainedIntervalMs = CONSTRAINED_RADAR_MIN_INTERVAL_MS,
        contentEquals = { a, b -> a.contentEquals(b) },
        toDataMap = { snapshot, updatedAtMs -> WearCompanionDataMapCodec.toDataMap(snapshot, updatedAtMs = updatedAtMs) },
    )
    private val routinesChannel = CompanionChannelState<WearRoutinesSnapshot>(
        path = WearDataLayerPaths.ROUTINES_STATE_DATA_PATH,
        normalIntervalMs = ROUTINES_MIN_INTERVAL_MS,
        constrainedIntervalMs = CONSTRAINED_ROUTINES_MIN_INTERVAL_MS,
        contentEquals = { a, b -> a.contentEquals(b) },
        toDataMap = { snapshot, updatedAtMs -> WearCompanionDataMapCodec.toDataMap(snapshot, updatedAtMs = updatedAtMs) },
    )
    private val offersChannel = CompanionChannelState<WearOffersSnapshot>(
        path = WearDataLayerPaths.OFFERS_PENDING_DATA_PATH,
        normalIntervalMs = OFFERS_MIN_INTERVAL_MS,
        constrainedIntervalMs = CONSTRAINED_OFFERS_MIN_INTERVAL_MS,
        contentEquals = { a, b -> a.contentEquals(b) },
        toDataMap = { snapshot, updatedAtMs -> WearCompanionDataMapCodec.toDataMap(snapshot, updatedAtMs = updatedAtMs) },
    )
    private val outfitsChannel = CompanionChannelState<WearOutfitsSnapshot>(
        path = WearDataLayerPaths.OUTFITS_SAVED_DATA_PATH,
        normalIntervalMs = OUTFITS_MIN_INTERVAL_MS,
        constrainedIntervalMs = CONSTRAINED_OUTFITS_MIN_INTERVAL_MS,
        contentEquals = { a, b -> a.contentEquals(b) },
        toDataMap = { snapshot, updatedAtMs -> WearCompanionDataMapCodec.toDataMap(snapshot, updatedAtMs = updatedAtMs) },
    )
    private val localChatChannel = CompanionChannelState<WearLocalChatSnapshot>(
        path = WearDataLayerPaths.LOCAL_CHAT_DATA_PATH,
        normalIntervalMs = LOCAL_CHAT_MIN_INTERVAL_MS,
        constrainedIntervalMs = CONSTRAINED_LOCAL_CHAT_MIN_INTERVAL_MS,
        contentEquals = { a, b -> a.contentEquals(b) },
        toDataMap = { snapshot, updatedAtMs -> WearCompanionDataMapCodec.toDataMap(snapshot, updatedAtMs = updatedAtMs) },
    )
    private val gesturesChannel = CompanionChannelState<WearGesturesSnapshot>(
        path = WearDataLayerPaths.GESTURES_ACTIVE_DATA_PATH,
        normalIntervalMs = GESTURES_MIN_INTERVAL_MS,
        constrainedIntervalMs = CONSTRAINED_GESTURES_MIN_INTERVAL_MS,
        contentEquals = { a, b -> a.contentEquals(b) },
        toDataMap = { snapshot, updatedAtMs -> WearCompanionDataMapCodec.toDataMap(snapshot, updatedAtMs = updatedAtMs) },
    )
    private val throttledChannels: List<CompanionChannelState<*>> = listOf(
        imChannel,
        radarChannel,
        routinesChannel,
        offersChannel,
        outfitsChannel,
        localChatChannel,
        gesturesChannel,
    )
    private val cameraThrottler = PathPayloadThrottler<WearCameraStatusSnapshot> { a, b -> a.contentEquals(b) }
    private var latestCameraStatus: WearCameraStatusSnapshot? = null

    var unreadImsProvider: ((Context) -> WearImUnreadSnapshot)? = null
    var nearbyRadarProvider: ((Context) -> WearRadarSnapshot)? = null
    var routinesProvider: ((Context) -> WearRoutinesSnapshot)? = null
    var pendingOffersProvider: ((Context) -> WearOffersSnapshot)? = null
    var savedOutfitsProvider: ((Context) -> WearOutfitsSnapshot)? = null
    var localChatProvider: ((Context) -> WearLocalChatSnapshot)? = null
    var activeGesturesProvider: ((Context) -> WearGesturesSnapshot)? = null

    fun publishUnreadIms(
        context: Context,
        snapshot: WearImUnreadSnapshot,
        forceImmediate: Boolean = false,
        alreadyNormalized: Boolean = false,
    ): Boolean {
        val normalized = if (alreadyNormalized) snapshot else snapshot.normalized()
        return publishChannel(
            channel = imChannel,
            context = context,
            normalized = normalized,
            forceImmediate = forceImmediate,
        )
    }

    fun publishNearbyRadar(
        context: Context,
        snapshot: WearRadarSnapshot,
        forceImmediate: Boolean = false,
        alreadyNormalized: Boolean = false,
    ): Boolean {
        val normalized = if (alreadyNormalized) snapshot else snapshot.normalized()
        return publishChannel(
            channel = radarChannel,
            context = context,
            normalized = normalized,
            forceImmediate = forceImmediate,
        )
    }

    fun publishRoutinesState(
        context: Context,
        snapshot: WearRoutinesSnapshot,
        forceImmediate: Boolean = false,
        alreadyNormalized: Boolean = false,
    ): Boolean {
        val normalized = if (alreadyNormalized) snapshot else snapshot.normalized()
        return publishChannel(
            channel = routinesChannel,
            context = context,
            normalized = normalized,
            forceImmediate = forceImmediate,
            priorityBypass = { previous, candidate ->
                val prevState = previous?.runState
                prevState != null &&
                    prevState != candidate.runState &&
                    (candidate.runState != WearRoutineRunState.IDLE || prevState == WearRoutineRunState.RUNNING)
            },
        )
    }

    fun currentCameraStatus(): WearCameraStatusSnapshot = synchronized(lock) {
        latestCameraStatus ?: WearCameraStatusSnapshot.IDLE
    }

    fun publishCameraStatus(
        context: Context,
        snapshot: WearCameraStatusSnapshot,
        forceImmediate: Boolean = false,
        alreadyNormalized: Boolean = false,
    ): Boolean {
        val normalized = if (alreadyNormalized) snapshot else snapshot.normalized()
        synchronized(lock) {
            latestCameraStatus = normalized
        }
        if (!WearPresencePublisher.ensureWatchConnectedOrProbe(context)) {
            return false
        }
        val appContext = context.applicationContext ?: context
        val nowMs = WearPresencePublisher.clockMs()
        val constrained = WearPresencePublisher.powerPolicy.isConstrainedOrPowerSave(appContext)

        val accepted = synchronized(lock) {
            cameraThrottler.tryAccept(
                candidate = normalized,
                nowMs = nowMs,
                minIntervalMs = 0L,
                forceImmediate = forceImmediate,
                priorityBypass = true,
            )
        }
        if (!accepted) return false

        val dataMap = WearCompanionDataMapCodec.toDataMap(normalized, updatedAtMs = nowMs)
        WearPresencePublisher.dataGateway.putPresenceData(
            context = appContext,
            path = WearDataLayerPaths.CAMERA_STATUS_DATA_PATH,
            dataMap = dataMap,
            urgent = !constrained || forceImmediate,
        )
        return true
    }

    fun publishPendingOffers(
        context: Context,
        snapshot: WearOffersSnapshot,
        forceImmediate: Boolean = false,
        alreadyNormalized: Boolean = false,
    ): Boolean {
        val normalized = if (alreadyNormalized) snapshot else snapshot.normalized()
        return publishChannel(
            channel = offersChannel,
            context = context,
            normalized = normalized,
            forceImmediate = forceImmediate,
            priorityBypass = { previous, candidate ->
                val prevIds = previous?.offers?.mapTo(HashSet()) { it.id }.orEmpty()
                candidate.offers.any { it.id !in prevIds }
            },
        )
    }

    fun publishSavedOutfits(
        context: Context,
        snapshot: WearOutfitsSnapshot,
        forceImmediate: Boolean = false,
        alreadyNormalized: Boolean = false,
    ): Boolean {
        val normalized = if (alreadyNormalized) snapshot else snapshot.normalized()
        return publishChannel(
            channel = outfitsChannel,
            context = context,
            normalized = normalized,
            forceImmediate = forceImmediate,
            priorityBypass = { previous, candidate ->
                val prevState = previous?.switchState
                prevState != null &&
                    prevState != candidate.switchState &&
                    (candidate.switchState != WearOutfitSwitchState.IDLE || prevState == WearOutfitSwitchState.SWITCHING)
            },
        )
    }

    fun publishLocalChat(
        context: Context,
        snapshot: WearLocalChatSnapshot,
        forceImmediate: Boolean = false,
        alreadyNormalized: Boolean = false,
    ): Boolean {
        val normalized = if (alreadyNormalized) snapshot else snapshot.normalized()
        return publishChannel(
            channel = localChatChannel,
            context = context,
            normalized = normalized,
            forceImmediate = forceImmediate,
        )
    }

    fun publishActiveGestures(
        context: Context,
        snapshot: WearGesturesSnapshot,
        forceImmediate: Boolean = false,
        alreadyNormalized: Boolean = false,
    ): Boolean {
        val normalized = if (alreadyNormalized) snapshot else snapshot.normalized()
        return publishChannel(
            channel = gesturesChannel,
            context = context,
            normalized = normalized,
            forceImmediate = forceImmediate,
        )
    }

    fun publishAllLatest(context: Context, forceImmediate: Boolean = false) {
        val appContext = context.applicationContext ?: context
        val latestCamera = synchronized(lock) { latestCameraStatus }
        // Read sensitive caches/providers at each replay under the same lock as publication. A
        // redaction interleaved with an earlier channel must never be overwritten by an old copy.
        synchronized(lock) {
            val imsSnapshot = unreadImsProvider?.invoke(appContext) ?: imChannel.latest
            imsSnapshot?.let {
                val _ = publishUnreadIms(appContext, it, forceImmediate = forceImmediate, alreadyNormalized = true)
            }
        }
        synchronized(lock) {
            val radarSnapshot = nearbyRadarProvider?.invoke(appContext) ?: radarChannel.latest
            radarSnapshot?.let {
                val _ = publishNearbyRadar(appContext, it, forceImmediate = forceImmediate, alreadyNormalized = true)
            }
        }
        synchronized(lock) {
            val routinesSnapshot = routinesProvider?.invoke(appContext) ?: routinesChannel.latest
            routinesSnapshot?.let {
                val _ = publishRoutinesState(appContext, it, forceImmediate = forceImmediate, alreadyNormalized = true)
            }
        }
        latestCamera?.let {
            val _ = publishCameraStatus(appContext, it, forceImmediate = forceImmediate, alreadyNormalized = true)
        }
        synchronized(lock) {
            val offersSnapshot = pendingOffersProvider?.invoke(appContext) ?: offersChannel.latest
            offersSnapshot?.let {
                val _ = publishPendingOffers(appContext, it, forceImmediate = forceImmediate, alreadyNormalized = true)
            }
        }
        synchronized(lock) {
            val outfitsSnapshot = savedOutfitsProvider?.invoke(appContext) ?: outfitsChannel.latest
            outfitsSnapshot?.let {
                val _ = publishSavedOutfits(appContext, it, forceImmediate = forceImmediate, alreadyNormalized = true)
            }
        }
        synchronized(lock) {
            val localChatSnapshot = localChatProvider?.invoke(appContext) ?: localChatChannel.latest
            localChatSnapshot?.let {
                val _ = publishLocalChat(appContext, it, forceImmediate = forceImmediate, alreadyNormalized = true)
            }
        }
        synchronized(lock) {
            val gesturesSnapshot = activeGesturesProvider?.invoke(appContext) ?: gesturesChannel.latest
            gesturesSnapshot?.let {
                val _ = publishActiveGestures(appContext, it, forceImmediate = forceImmediate, alreadyNormalized = true)
            }
        }
    }

    fun onWatchDisconnected() {
        val cancels = synchronized(lock) {
            val handles = throttledChannels.mapNotNull { it.cancelAndResetLocked(clearLatest = false) }
            cameraThrottler.reset()
            handles
        }
        cancels.forEach { it.invoke() }
    }

    fun resetForTesting() {
        val cancels = synchronized(lock) {
            val handles = throttledChannels.mapNotNull { it.cancelAndResetLocked(clearLatest = true) }
            cameraThrottler.reset()
            latestCameraStatus = null
            handles
        }
        cancels.forEach { it.invoke() }
        unreadImsProvider = null
        nearbyRadarProvider = null
        routinesProvider = null
        pendingOffersProvider = null
        savedOutfitsProvider = null
        localChatProvider = null
        activeGesturesProvider = null
        WearOpaqueImTokenStore.resetForTesting()
        WearOutfitSwitchStatusStore.resetForTesting()
    }

    private fun <T> publishChannel(
        channel: CompanionChannelState<T>,
        context: Context,
        normalized: T,
        forceImmediate: Boolean,
        priorityBypass: (previous: T?, candidate: T) -> Boolean = { _, _ -> false },
    ): Boolean {
        synchronized(lock) {
            channel.latest = normalized
        }
        if (!WearPresencePublisher.ensureWatchConnectedOrProbe(context)) {
            return false
        }
        val appContext = context.applicationContext ?: context
        val nowMs = WearPresencePublisher.clockMs()
        val constrained = WearPresencePublisher.powerPolicy.isConstrainedOrPowerSave(appContext)
        val minIntervalMs = if (constrained) channel.constrainedIntervalMs else channel.normalIntervalMs

        var cancelPrevious: (() -> Unit)? = null
        var scheduleDelayMs: Long? = null
        var scheduleGeneration = 0L

        val published = synchronized(lock) {
            // Another publication may have installed a redacted or disconnected snapshot
            // while the watch probe was running. Never submit the superseded plaintext.
            if (channel.latest !== normalized) return@synchronized false
            val bypass = priorityBypass(channel.throttler.currentPublished(), normalized)
            val accepted = channel.throttler.tryAccept(
                candidate = normalized,
                nowMs = nowMs,
                minIntervalMs = minIntervalMs,
                forceImmediate = forceImmediate,
                priorityBypass = bypass,
            )
            if (accepted) {
                channel.flushGeneration++
                cancelPrevious = channel.scheduledFlushCancel
                channel.scheduledFlushCancel = null
                val dataMap = channel.toDataMap(normalized, nowMs)
                WearPresencePublisher.dataGateway.putPresenceData(
                    context = appContext,
                    path = channel.path,
                    dataMap = dataMap,
                    urgent = !constrained && (forceImmediate || bypass),
                )
                true
            } else {
                if (!channel.throttler.hasPending()) {
                    channel.flushGeneration++
                    cancelPrevious = channel.scheduledFlushCancel
                    channel.scheduledFlushCancel = null
                } else if (channel.scheduledFlushCancel == null) {
                    channel.flushGeneration++
                    scheduleGeneration = channel.flushGeneration
                    scheduleDelayMs = channel.throttler.remainingDelayMs(nowMs, minIntervalMs)
                }
                false
            }
        }

        cancelPrevious?.invoke()

        if (!published) {
            val delayMs = scheduleDelayMs
            if (delayMs != null) {
                scheduleChannelTrailingFlush(channel, appContext, delayMs, scheduleGeneration)
            }
        }
        return published
    }

    private fun <T> flushChannel(
        channel: CompanionChannelState<T>,
        context: Context,
        force: Boolean = false,
    ): Boolean {
        if (!WearPresencePublisher.availabilityChecker.isWearableAvailable(context)) {
            return false
        }
        if (!WearPresencePublisher.watchConnected.value) {
            return false
        }
        val appContext = context.applicationContext ?: context
        val nowMs = WearPresencePublisher.clockMs()
        val constrained = WearPresencePublisher.powerPolicy.isConstrainedOrPowerSave(appContext)
        val minIntervalMs = if (constrained) channel.constrainedIntervalMs else channel.normalIntervalMs

        var cancelPrevious: (() -> Unit)? = null
        var rescheduleDelayMs: Long? = null
        var scheduleGeneration = 0L

        val published = synchronized(lock) {
            if (!WearPresencePublisher.watchConnected.value) {
                return@synchronized false
            }
            channel.flushGeneration++
            cancelPrevious = channel.scheduledFlushCancel
            channel.scheduledFlushCancel = null

            val pending = channel.throttler.currentPending() ?: return@synchronized false
            // Another publication may have installed a redacted or disconnected snapshot.
            // Never flush a superseded plaintext payload.
            if (channel.latest !== pending) {
                channel.throttler.clearPending()
                return@synchronized false
            }

            val flushed = channel.throttler.flushIfDue(
                nowMs = nowMs,
                minIntervalMs = minIntervalMs,
                force = force,
            )
            if (flushed == null) {
                if (channel.throttler.hasPending()) {
                    scheduleGeneration = channel.flushGeneration
                    rescheduleDelayMs = channel.throttler.remainingDelayMs(nowMs, minIntervalMs)
                }
                return@synchronized false
            }

            val dataMap = channel.toDataMap(flushed, nowMs)
            WearPresencePublisher.dataGateway.putPresenceData(
                context = appContext,
                path = channel.path,
                dataMap = dataMap,
                urgent = false,
            )
            true
        }

        cancelPrevious?.invoke()

        if (!published) {
            val delayMs = rescheduleDelayMs
            if (delayMs != null) {
                scheduleChannelTrailingFlush(channel, appContext, delayMs, scheduleGeneration)
            }
        }
        return published
    }

    private fun <T> scheduleChannelTrailingFlush(
        channel: CompanionChannelState<T>,
        context: Context,
        delayMs: Long,
        generation: Long,
    ) {
        val appContext = context.applicationContext ?: context
        var executed = false
        val handle = WearPresencePublisher.trailingFlushScheduler(delayMs) {
            executed = true
            val _ = flushChannel(channel, appContext, force = false)
        }
        val shouldCancel = synchronized(lock) {
            if (WearPresencePublisher.watchConnected.value &&
                channel.flushGeneration == generation &&
                channel.throttler.hasPending() &&
                channel.scheduledFlushCancel == null
            ) {
                channel.scheduledFlushCancel = handle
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

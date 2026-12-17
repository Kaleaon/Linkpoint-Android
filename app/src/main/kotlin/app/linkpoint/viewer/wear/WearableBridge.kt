package app.linkpoint.viewer.wear

import android.content.Context
import android.util.Log
import app.linkpoint.core.wear.WearDataLayerPaths
import app.linkpoint.viewer.SessionPresenceSnapshot
import app.linkpoint.viewer.SessionPresenceThrottler
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.wearable.DataMap
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable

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

/**
 * Battery-conscious phone-side publisher that forwards [SessionPresenceSnapshot] updates to
 * paired Wear OS watches over the Wearable Data Layer.
 *
 * - Degrades cleanly to a no-op when Google Play Services Wearable is unavailable.
 * - Uses a dedicated [SessionPresenceThrottler] (1.5 s minimum interval for non-urgent churn)
 *   so rapid friend-count or audio-level fluctuations do not wake the watch radio continuously,
 *   while high-priority transitions (connect/disconnect, region change, voice active/mute,
 *   away/busy toggle, and unread IM arrivals) are marked urgent and delivered immediately.
 */
object WearPresencePublisher {
    internal const val WEAR_MIN_INTERVAL_MS: Long = 1_500L

    private val lock = Any()
    private val throttler = SessionPresenceThrottler(minIntervalMs = WEAR_MIN_INTERVAL_MS)

    internal var clockMs: () -> Long = { System.currentTimeMillis() }
    internal var availabilityChecker: WearableAvailabilityChecker = DefaultWearableAvailabilityChecker
    internal var dataGateway: WearableDataGateway = PlayServicesWearableDataGateway

    /**
     * Publishes [snapshot] to `/linkpoint/presence/snapshot` when Play Services Wearable is
     * available and the update passes deduplication/throttling. Returns `true` if dispatched.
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
        val accepted = synchronized(lock) {
            throttler.submit(
                candidate = snapshot,
                nowMs = nowMs,
                forceImmediate = forceImmediate,
            )
        } ?: return false

        val dataMap = SessionPresenceDataMapCodec.toDataMap(accepted, updatedAtMs = nowMs)
        dataGateway.putPresenceData(
            context = context,
            path = WearDataLayerPaths.PRESENCE_DATA_PATH,
            dataMap = dataMap,
            urgent = true,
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
        val nowMs = clockMs()
        val accepted = synchronized(lock) {
            throttler.flushIfDue(nowMs = nowMs, force = force)
        } ?: return false

        val dataMap = SessionPresenceDataMapCodec.toDataMap(accepted, updatedAtMs = nowMs)
        dataGateway.putPresenceData(
            context = context,
            path = WearDataLayerPaths.PRESENCE_DATA_PATH,
            dataMap = dataMap,
            urgent = false,
        )
        return true
    }

    internal fun resetForTesting() {
        synchronized(lock) {
            throttler.reset()
        }
        clockMs = { System.currentTimeMillis() }
        availabilityChecker = DefaultWearableAvailabilityChecker
        dataGateway = PlayServicesWearableDataGateway
    }
}

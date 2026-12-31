package app.linkpoint.viewer.net

import android.net.TrafficStats
import android.os.Process
import android.os.SystemClock
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.NetworkMonitor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlin.math.ceil

/**
 * Debounces rapid [NetworkMonitor.networkGeneration] bursts and runs transport probe/rebind,
 * voice handover, and parcel audio reconnect as a single-flight coroutine job.
 *
 * When a newer network generation arrives while a previous handover is still debouncing or
 * in-flight, `collectLatest` cancels the superseded coroutine and awaits its `finally` cleanup
 * (including wake-lock release) before starting the next handover.
 */
class NetworkHandoverCoordinator(
    private val scope: CoroutineScope,
    private val networkMonitor: NetworkMonitor,
    private val debounceMs: Long = DEFAULT_DEBOUNCE_MS,
    private val connectionStateProvider: () -> ConnectionState,
    private val isOfflineAudioActiveProvider: () -> Boolean = { false },
    private val onHandoverBreadcrumb: (gen: Long, state: ConnectionState) -> Unit = { _, _ -> },
    private val withWakeLock: suspend (reason: String, block: suspend () -> Unit) -> Unit,
    private val onEvictHttpConnections: () -> Unit = {},
    private val probeOrReconnect: suspend () -> Unit,
    private val rebindTransport: suspend () -> Unit,
    private val onVoiceHandover: () -> Unit,
    private val onParcelAudioReconnect: suspend () -> Unit,
) {
    private val lock = Any()
    private var collectorJob: Job? = null

    fun start() {
        synchronized(lock) {
            if (collectorJob?.isActive == true) return
            val initialGeneration = networkMonitor.networkGeneration.value
            collectorJob =
                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    networkMonitor.networkGeneration
                        .filter { gen -> gen > initialGeneration }
                        .collectLatest { gen ->
                            if (debounceMs > 0L) {
                                delay(debounceMs)
                            }
                            if (!networkMonitor.isOnline.value) return@collectLatest
                            executeHandover(gen)
                        }
                }
        }
    }

    fun stop() {
        synchronized(lock) {
            collectorJob?.cancel()
            collectorJob = null
        }
    }

    private suspend fun executeHandover(gen: Long) {
        val st = connectionStateProvider()
        when (st) {
            ConnectionState.CONNECTED -> {
                onHandoverBreadcrumb(gen, st)
                withWakeLock("network_handover") {
                    onEvictHttpConnections()
                    probeOrReconnect()
                    onVoiceHandover()
                    onParcelAudioReconnect()
                }
            }

            ConnectionState.RECONNECTING -> {
                onHandoverBreadcrumb(gen, st)
                withWakeLock("network_rebind") {
                    onEvictHttpConnections()
                    rebindTransport()
                    onVoiceHandover()
                    onParcelAudioReconnect()
                }
            }

            ConnectionState.DISCONNECTED, ConnectionState.LOGGING_OUT -> {
                if (isOfflineAudioActiveProvider()) {
                    onHandoverBreadcrumb(gen, st)
                    withWakeLock("network_handover_audio") {
                        onEvictHttpConnections()
                        onParcelAudioReconnect()
                    }
                }
            }

            else -> Unit
        }
    }

    companion object {
        const val DEFAULT_DEBOUNCE_MS = 300L
    }
}

/**
 * Cumulative monotonic subsystem byte counters sampled alongside Android UID [TrafficStats].
 */
data class MeteredSubsystemCounters(
    val texturesBytes: Long = 0L,
    val meshesBytes: Long = 0L,
    val materialsBytes: Long = 0L,
    val sculptsBytes: Long = 0L,
    val udpBytes: Long = 0L,
    val parcelAudioBytes: Long = 0L,
    val voiceBytes: Long = 0L,
)

/**
 * Tracks cumulative bytes transferred by this app UID while on a metered network during the
 * current session using Android's standard [TrafficStats] UID counters (no extra permissions),
 * attributes deltas across textures, meshes, materials, sculpts, UDP, parcel audio, voice, and
 * residual other overhead, and computes a rolling hourly burn-rate forecast.
 */
class MeteredSessionTrafficTracker(
    private val uidBytesProvider: () -> Long? = ::readCurrentUidTotalBytes,
    private val subsystemCountersProvider: () -> MeteredSubsystemCounters = { MeteredSubsystemCounters() },
    private val clockMs: () -> Long = SystemClock::elapsedRealtime,
    private val forecastWindowMs: Long = DEFAULT_FORECAST_WINDOW_MS,
    private val minForecastWindowMs: Long = DEFAULT_MIN_FORECAST_WINDOW_MS,
) {
    private data class MeteredIntervalSample(
        val endMs: Long,
        val meteredDurationMs: Long,
        val bytes: Long,
    )

    private val lock = Any()
    private var lastTotalBytes: Long? = null
    private var lastSubsystemCounters: MeteredSubsystemCounters? = null
    private var lastSampledMetered: Boolean = false
    private var lastSampledAtMs: Long? = null

    private var meteredUidBytes: Long = 0L
    private var meteredTexturesBytes: Long = 0L
    private var meteredMeshesBytes: Long = 0L
    private var meteredMaterialsBytes: Long = 0L
    private var meteredSculptsBytes: Long = 0L
    private var meteredUdpBytes: Long = 0L
    private var meteredParcelAudioBytes: Long = 0L
    private var meteredVoiceBytes: Long = 0L
    private var lastSessionBudgetMb: Int = 0
    private var lastHourlyBudgetMb: Int = 0
    private val rollingIntervals = ArrayDeque<MeteredIntervalSample>()

    private val _meteredSessionBytes = MutableStateFlow(0L)

    /** Total bytes transferred (RX + TX) while on a metered network in the current session. */
    val meteredSessionBytes: StateFlow<Long> = _meteredSessionBytes.asStateFlow()

    private val _meteredTrafficSnapshot = MutableStateFlow(MeteredSessionTrafficSnapshot.EMPTY)

    /** Live per-subsystem attribution breakdown and rolling hourly burn-rate forecast. */
    val meteredTrafficSnapshot: StateFlow<MeteredSessionTrafficSnapshot> = _meteredTrafficSnapshot.asStateFlow()

    /**
     * Samples current UID traffic counters and subsystem counters, attributing any positive delta
     * since the previous sample to [meteredSessionBytes] and [meteredTrafficSnapshot] when the
     * previous interval was metered.
     *
     * Also updates whether subsequent traffic should be attributed to metered usage.
     */
    fun sample(
        isMeteredNow: Boolean,
        sessionBudgetMb: Int = lastSessionBudgetMb,
        hourlyBudgetMb: Int = lastHourlyBudgetMb,
    ): Long = synchronized(lock) {
        val nowMs = clockMs()
        lastSessionBudgetMb = sessionBudgetMb
        lastHourlyBudgetMb = hourlyBudgetMb

        val currentTotal = runCatching { uidBytesProvider() }.getOrNull()?.takeIf { it >= 0L }
        val currentSub = runCatching { subsystemCountersProvider() }.getOrNull() ?: MeteredSubsystemCounters()
        val prevTotal = lastTotalBytes
        val prevSub = lastSubsystemCounters

        val deltaUid = if (currentTotal != null && prevTotal != null && currentTotal > prevTotal) {
            currentTotal - prevTotal
        } else {
            0L
        }

        val dTextures = computeCounterDelta(prevSub?.texturesBytes, currentSub.texturesBytes)
        val dMeshes = computeCounterDelta(prevSub?.meshesBytes, currentSub.meshesBytes)
        val dMaterials = computeCounterDelta(prevSub?.materialsBytes, currentSub.materialsBytes)
        val dSculpts = computeCounterDelta(prevSub?.sculptsBytes, currentSub.sculptsBytes)
        val dUdp = computeCounterDelta(prevSub?.udpBytes, currentSub.udpBytes)
        val dParcelAudio = computeCounterDelta(prevSub?.parcelAudioBytes, currentSub.parcelAudioBytes)
        val dVoice = computeCounterDelta(prevSub?.voiceBytes, currentSub.voiceBytes)
        val deltaSubSum = dTextures + dMeshes + dMaterials + dSculpts + dUdp + dParcelAudio + dVoice

        if (lastSampledMetered) {
            meteredUidBytes += deltaUid
            meteredTexturesBytes += dTextures
            meteredMeshesBytes += dMeshes
            meteredMaterialsBytes += dMaterials
            meteredSculptsBytes += dSculpts
            meteredUdpBytes += dUdp
            meteredParcelAudioBytes += dParcelAudio
            meteredVoiceBytes += dVoice

            val elapsedMs = lastSampledAtMs?.let { (nowMs - it).coerceAtLeast(0L) } ?: 0L
            val intervalBytes = if (currentTotal != null && prevTotal != null) {
                maxOf(deltaUid, deltaSubSum)
            } else {
                deltaSubSum
            }
            if (elapsedMs > 0L) {
                rollingIntervals.addLast(
                    MeteredIntervalSample(
                        endMs = nowMs,
                        meteredDurationMs = elapsedMs,
                        bytes = intervalBytes,
                    ),
                )
            }
        }

        if (currentTotal != null) {
            lastTotalBytes = currentTotal
        }
        lastSubsystemCounters = currentSub
        lastSampledMetered = isMeteredNow
        lastSampledAtMs = nowMs

        publishSnapshotLocked(
            nowMs = nowMs,
            sessionBudgetMb = sessionBudgetMb,
            hourlyBudgetMb = hourlyBudgetMb,
        )
    }

    /** Recomputes budget projections immediately when user changes session or hourly budget targets. */
    fun recomputeForecast(
        sessionBudgetMb: Int,
        hourlyBudgetMb: Int,
    ): MeteredSessionTrafficSnapshot = synchronized(lock) {
        lastSessionBudgetMb = sessionBudgetMb
        lastHourlyBudgetMb = hourlyBudgetMb
        val _ = publishSnapshotLocked(
            nowMs = clockMs(),
            sessionBudgetMb = sessionBudgetMb,
            hourlyBudgetMb = hourlyBudgetMb,
        )
        _meteredTrafficSnapshot.value
    }

    /** Resets the session metered byte counter, all subsystem breakdown buckets, and rolling forecast. */
    fun resetSession(isMeteredNow: Boolean) {
        synchronized(lock) {
            lastTotalBytes = runCatching { uidBytesProvider() }.getOrNull()?.takeIf { it >= 0L }
            lastSubsystemCounters = runCatching { subsystemCountersProvider() }.getOrNull() ?: MeteredSubsystemCounters()
            lastSampledMetered = isMeteredNow
            lastSampledAtMs = clockMs()
            meteredUidBytes = 0L
            meteredTexturesBytes = 0L
            meteredMeshesBytes = 0L
            meteredMaterialsBytes = 0L
            meteredSculptsBytes = 0L
            meteredUdpBytes = 0L
            meteredParcelAudioBytes = 0L
            meteredVoiceBytes = 0L
            rollingIntervals.clear()
            _meteredSessionBytes.value = 0L
            _meteredTrafficSnapshot.value = MeteredSessionTrafficSnapshot.EMPTY
        }
    }

    fun recordMeteredBytesForTest(bytes: Long) {
        synchronized(lock) {
            meteredUidBytes = (meteredUidBytes + bytes).coerceAtLeast(0L)
            val _ = publishSnapshotLocked(
                nowMs = clockMs(),
                sessionBudgetMb = lastSessionBudgetMb,
                hourlyBudgetMb = lastHourlyBudgetMb,
            )
        }
    }

    private fun publishSnapshotLocked(
        nowMs: Long,
        sessionBudgetMb: Int,
        hourlyBudgetMb: Int,
    ): Long {
        val attributedSum = meteredTexturesBytes +
            meteredMeshesBytes +
            meteredMaterialsBytes +
            meteredSculptsBytes +
            meteredUdpBytes +
            meteredParcelAudioBytes +
            meteredVoiceBytes
        val otherBytes = (meteredUidBytes - attributedSum).coerceAtLeast(0L)
        val effectiveSessionBytes = maxOf(meteredUidBytes, attributedSum)
        val breakdown = MeteredTrafficBreakdown(
            texturesBytes = meteredTexturesBytes,
            meshesBytes = meteredMeshesBytes,
            materialsBytes = meteredMaterialsBytes,
            sculptsBytes = meteredSculptsBytes,
            udpBytes = meteredUdpBytes,
            parcelAudioBytes = meteredParcelAudioBytes,
            voiceBytes = meteredVoiceBytes,
            otherBytes = otherBytes,
        )
        val forecast = computeForecastLocked(
            nowMs = nowMs,
            sessionBytes = effectiveSessionBytes,
            sessionBudgetMb = sessionBudgetMb,
            hourlyBudgetMb = hourlyBudgetMb,
        )
        _meteredSessionBytes.value = effectiveSessionBytes
        _meteredTrafficSnapshot.value = MeteredSessionTrafficSnapshot(
            sessionBytes = effectiveSessionBytes,
            breakdown = breakdown,
            forecast = forecast,
        )
        return effectiveSessionBytes
    }

    private fun computeForecastLocked(
        nowMs: Long,
        sessionBytes: Long,
        sessionBudgetMb: Int,
        hourlyBudgetMb: Int,
    ): MeteredBurnRateForecast {
        val cutoffMs = nowMs - forecastWindowMs
        while (rollingIntervals.isNotEmpty() && rollingIntervals.first().endMs < cutoffMs) {
            val _ = rollingIntervals.removeFirst()
        }
        var windowBytes = 0L
        var windowDurationMs = 0L
        for (sample in rollingIntervals) {
            windowBytes += sample.bytes
            windowDurationMs += sample.meteredDurationMs
        }
        val activeWindowSeconds = windowDurationMs / 1_000L
        if (windowDurationMs < minForecastWindowMs) {
            return MeteredBurnRateForecast(
                mbPerHour = null,
                estimatedMinutesToSessionBudget = null,
                estimatedMinutesToHourlyBudget = null,
                projectedHourlyExceedsTarget = false,
                activeWindowSeconds = activeWindowSeconds,
            )
        }
        val mbInWindow = CellularDataSaverPolicy.bytesToMegabytes(windowBytes)
        val mbPerHour = mbInWindow * (MS_PER_HOUR.toDouble() / windowDurationMs.toDouble())
        val sessionMb = CellularDataSaverPolicy.bytesToMegabytes(sessionBytes)
        val estimatedMinutesToSession = if (sessionBudgetMb > 0) {
            val remainingMb = (sessionBudgetMb.toDouble() - sessionMb).coerceAtLeast(0.0)
            when {
                remainingMb <= 0.0 -> 0
                mbPerHour > MIN_RATE_MB_PER_HOUR -> ceil((remainingMb / mbPerHour) * 60.0).toInt()
                else -> null
            }
        } else {
            null
        }
        val estimatedMinutesToHourly = if (hourlyBudgetMb > 0) {
            when {
                mbPerHour <= MIN_RATE_MB_PER_HOUR -> null

                mbInWindow >= hourlyBudgetMb.toDouble() -> 0

                else -> {
                    val remainingHourlyMb = (hourlyBudgetMb.toDouble() - mbInWindow).coerceAtLeast(0.0)
                    ceil((remainingHourlyMb / mbPerHour) * 60.0).toInt()
                }
            }
        } else {
            null
        }
        val projectedHourlyExceedsTarget = hourlyBudgetMb > 0 && mbPerHour >= hourlyBudgetMb.toDouble()
        return MeteredBurnRateForecast(
            mbPerHour = mbPerHour,
            estimatedMinutesToSessionBudget = estimatedMinutesToSession,
            estimatedMinutesToHourlyBudget = estimatedMinutesToHourly,
            projectedHourlyExceedsTarget = projectedHourlyExceedsTarget,
            activeWindowSeconds = activeWindowSeconds,
        )
    }

    private fun computeCounterDelta(prev: Long?, current: Long): Long {
        val safeCurr = current.coerceAtLeast(0L)
        if (prev == null) return 0L
        return if (safeCurr >= prev) {
            safeCurr - prev
        } else {
            // Underlying counter reset (e.g. circuit reconnect or new session); count new bytes.
            safeCurr
        }
    }

    companion object {
        const val DEFAULT_FORECAST_WINDOW_MS: Long = 300_000L // 5-minute rolling window
        const val DEFAULT_MIN_FORECAST_WINDOW_MS: Long = 10_000L // 10 seconds before forecasting
        private const val MS_PER_HOUR: Long = 3_600_000L
        private const val MIN_RATE_MB_PER_HOUR: Double = 0.01

        fun readCurrentUidTotalBytes(): Long? {
            val uid = Process.myUid()
            val rx = TrafficStats.getUidRxBytes(uid)
            val tx = TrafficStats.getUidTxBytes(uid)
            if (rx == TrafficStats.UNSUPPORTED.toLong() || tx == TrafficStats.UNSUPPORTED.toLong()) {
                return null
            }
            if (rx < 0L || tx < 0L) return null
            return rx + tx
        }
    }
}

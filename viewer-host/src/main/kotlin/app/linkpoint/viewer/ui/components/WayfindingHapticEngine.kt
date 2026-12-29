package app.linkpoint.viewer.ui.components

import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WorldBeacon
import app.linkpoint.viewer.HopItineraryUiState
import app.linkpoint.viewer.SpatialTargetSource
import app.linkpoint.viewer.SpatialWayfindingTarget
import app.linkpoint.viewer.WayfindingGuidanceState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sqrt

/** Constants governing spatial bearing-lock hysteresis, proximity pulse cadence, and arrival confirmation. */
object WayfindingHapticConstants {
    const val BEARING_LOCK_ENTRY_DEGREES: Float = 12f
    const val BEARING_LOCK_EXIT_DEGREES: Float = 18f
    const val PROXIMITY_ALIGNMENT_DEGREES: Float = 30f
    const val ARRIVAL_ENTER_METERS: Float = 4f
    const val ARRIVAL_REARM_METERS: Float = 8f
    const val PROXIMITY_MIN_DISTANCE_METERS: Float = 8f
    const val PROXIMITY_MAX_DISTANCE_METERS: Float = 30f
    const val MIN_PROXIMITY_INTERVAL_MS: Long = 350L
    const val MAX_PROXIMITY_INTERVAL_MS: Long = 1_800L
    const val PROXIMITY_TICK_MS: Long = 350L
}

/**
 * Resolves the highest-priority spatial wayfinding target:
 * 1. Active [WorldBeacon] (tagged as [SpatialTargetSource.TRACKED_FRIEND] when [trackedMiniMapAvatarId] is set).
 * 2. Active in-region [HopItineraryUiState.nextActionableStop] when the itinerary is not paused and matches
 *    [currentRegionName] (case-insensitive).
 *
 * Returns `null` whenever [hideLocation] is true (Privacy Shield or RLVa location restriction).
 */
fun resolveSpatialWayfindingTarget(
    activeBeacon: WorldBeacon?,
    trackedMiniMapAvatarId: UUID?,
    hopItineraryState: HopItineraryUiState?,
    currentRegionName: String?,
    hideLocation: Boolean = false,
): SpatialWayfindingTarget? {
    if (hideLocation) return null

    if (activeBeacon != null && isFiniteVec3(activeBeacon.position)) {
        val isTrackedFriend = trackedMiniMapAvatarId != null
        val targetId = if (isTrackedFriend) {
            "friend:$trackedMiniMapAvatarId"
        } else {
            val localKey = activeBeacon.localId?.toString()
                ?: "${activeBeacon.label}:${activeBeacon.position.x.roundToInt()},${activeBeacon.position.y.roundToInt()},${activeBeacon.position.z.roundToInt()}"
            "beacon:$localKey"
        }
        return SpatialWayfindingTarget(
            id = targetId,
            label = activeBeacon.label.trim().ifEmpty { "Beacon" },
            position = activeBeacon.position,
            source = if (isTrackedFriend) SpatialTargetSource.TRACKED_FRIEND else SpatialTargetSource.BEACON,
        )
    }

    val itineraryState = hopItineraryState ?: return null
    if (itineraryState.activePaused) return null
    val stop = itineraryState.nextActionableStop ?: return null
    val normalizedCurrentRegion = currentRegionName?.trim().orEmpty()
    val normalizedStopRegion = stop.regionName.trim()
    if (normalizedCurrentRegion.isEmpty() || !normalizedStopRegion.equals(normalizedCurrentRegion, ignoreCase = true)) {
        return null
    }
    val stopPosition = Vec3(stop.x.toFloat(), stop.y.toFloat(), stop.z.toFloat())
    if (!isFiniteVec3(stopPosition)) return null
    return SpatialWayfindingTarget(
        id = "stop:${stop.id}",
        label = stop.title.trim().ifEmpty { normalizedStopRegion },
        position = stopPosition,
        source = SpatialTargetSource.TOUR_STOP,
    )
}

/**
 * Computes signed horizontal bearing error in degrees in `(-180, 180]` between the avatar's
 * forward heading (`cos(bodyYawRadians)`, `sin(bodyYawRadians)`) and the horizontal vector to
 * [targetPosition]. Returns `0f` when horizontally co-located, or `null` on non-finite inputs.
 */
fun computeHorizontalBearingErrorDegrees(
    agentPosition: Vec3,
    bodyYawRadians: Float,
    targetPosition: Vec3,
): Float? {
    if (!bodyYawRadians.isFinite() ||
        !agentPosition.x.isFinite() ||
        !agentPosition.y.isFinite() ||
        !targetPosition.x.isFinite() ||
        !targetPosition.y.isFinite()
    ) {
        return null
    }
    val dx = (targetPosition.x - agentPosition.x).toDouble()
    val dy = (targetPosition.y - agentPosition.y).toDouble()
    if (dx == 0.0 && dy == 0.0) return 0f
    val targetYaw = atan2(dy, dx)
    val diff = targetYaw - bodyYawRadians.toDouble()
    var wrapped = (diff + PI) % (2.0 * PI)
    if (wrapped < 0.0) wrapped += 2.0 * PI
    wrapped -= PI
    return Math.toDegrees(wrapped).toFloat()
}

/** Computes 3D Euclidean distance in meters between [agentPosition] and [targetPosition]. */
fun computeWayfindingDistanceMeters(
    agentPosition: Vec3,
    targetPosition: Vec3,
): Float? {
    if (!isFiniteVec3(agentPosition) || !isFiniteVec3(targetPosition)) return null
    val dx = (targetPosition.x - agentPosition.x).toDouble()
    val dy = (targetPosition.y - agentPosition.y).toDouble()
    val dz = (targetPosition.z - agentPosition.z).toDouble()
    val distance = sqrt(dx * dx + dy * dy + dz * dz)
    if (!distance.isFinite()) return null
    return distance.toFloat()
}

/**
 * Computes distance-scaled proximity pulse interval in milliseconds:
 * - `>= 30m`: 1800 ms
 * - `8m..30m`: smoothly interpolated between 350 ms and 1800 ms
 * - `<= 8m` (down to arrival at 4m): 350 ms
 */
fun computeProximityIntervalMs(distanceMeters: Float): Long {
    if (!distanceMeters.isFinite() || distanceMeters >= WayfindingHapticConstants.PROXIMITY_MAX_DISTANCE_METERS) {
        return WayfindingHapticConstants.MAX_PROXIMITY_INTERVAL_MS
    }
    if (distanceMeters <= WayfindingHapticConstants.PROXIMITY_MIN_DISTANCE_METERS) {
        return WayfindingHapticConstants.MIN_PROXIMITY_INTERVAL_MS
    }
    val span = WayfindingHapticConstants.PROXIMITY_MAX_DISTANCE_METERS -
        WayfindingHapticConstants.PROXIMITY_MIN_DISTANCE_METERS
    val fraction = ((distanceMeters - WayfindingHapticConstants.PROXIMITY_MIN_DISTANCE_METERS) / span).coerceIn(0f, 1f)
    val intervalSpan = WayfindingHapticConstants.MAX_PROXIMITY_INTERVAL_MS -
        WayfindingHapticConstants.MIN_PROXIMITY_INTERVAL_MS
    return (WayfindingHapticConstants.MIN_PROXIMITY_INTERVAL_MS + (intervalSpan * fraction).roundToLong())
        .coerceIn(
            WayfindingHapticConstants.MIN_PROXIMITY_INTERVAL_MS,
            WayfindingHapticConstants.MAX_PROXIMITY_INTERVAL_MS,
        )
}

/** Normalizes distance into `[0.25f, 1.0f]` closeness factor for subtle proximity pulse amplitude scaling. */
fun computeProximityCloseness(distanceMeters: Float): Float {
    if (!distanceMeters.isFinite()) return 0.25f
    val span = WayfindingHapticConstants.PROXIMITY_MAX_DISTANCE_METERS - WayfindingHapticConstants.ARRIVAL_ENTER_METERS
    val normalized = 1f - ((distanceMeters - WayfindingHapticConstants.ARRIVAL_ENTER_METERS) / span).coerceIn(0f, 1f)
    return (0.25f + normalized * 0.75f).coerceIn(0.25f, 1f)
}

private fun isFiniteVec3(v: Vec3): Boolean = v.x.isFinite() && v.y.isFinite() && v.z.isFinite()

/** Output of a single pure [WayfindingHapticTracker.evaluate] step. */
data class WayfindingStepResult(
    val state: WayfindingGuidanceState,
    val events: List<WorldHapticEvent>,
)

/**
 * Pure-JVM stateful tracker implementing:
 * - Bearing-lock detent hysteresis (enter <= 12°, re-arm > 18°).
 * - Distance-scaled proximity pulse cadence (1800 ms >= 30m down to 350 ms between 4m and 8m while within ±30°).
 * - Arrival double-tap confirmation (<= 4m, stops proximity pulses immediately, re-arms only when > 8m or target changes).
 */
class WayfindingHapticTracker {
    private var currentTargetId: String? = null
    private var bearingLocked: Boolean = false
    private var arrivalFired: Boolean = false
    private var lastProximityPulseMs: Long? = null
    private var wasDispatchEnabled: Boolean = false

    fun reset() {
        currentTargetId = null
        bearingLocked = false
        arrivalFired = false
        lastProximityPulseMs = null
        wasDispatchEnabled = false
    }

    fun evaluate(
        agentPosition: Vec3?,
        bodyYawRadians: Float,
        target: SpatialWayfindingTarget?,
        nowMs: Long,
        dispatchEnabled: Boolean,
    ): WayfindingStepResult {
        if (target == null || agentPosition == null || !bodyYawRadians.isFinite()) {
            reset()
            return WayfindingStepResult(
                state = WayfindingGuidanceState(),
                events = emptyList(),
            )
        }

        if (target.id != currentTargetId) {
            currentTargetId = target.id
            bearingLocked = false
            arrivalFired = false
            lastProximityPulseMs = null
        }

        if (dispatchEnabled && !wasDispatchEnabled) {
            lastProximityPulseMs = null
        }
        wasDispatchEnabled = dispatchEnabled

        val distanceMeters = computeWayfindingDistanceMeters(agentPosition, target.position)
        val bearingErrorDegrees = computeHorizontalBearingErrorDegrees(agentPosition, bodyYawRadians, target.position)
        if (distanceMeters == null || bearingErrorDegrees == null) {
            return WayfindingStepResult(
                state = WayfindingGuidanceState(activeTarget = target),
                events = emptyList(),
            )
        }

        val absBearing = abs(bearingErrorDegrees)
        val events = ArrayList<WorldHapticEvent>(2)

        // 1. Arrival confirmation hysteresis (enter <= 4m, re-arm > 8m).
        val withinArrivalRadius = distanceMeters <= WayfindingHapticConstants.ARRIVAL_ENTER_METERS
        if (withinArrivalRadius) {
            if (!arrivalFired) {
                arrivalFired = true
                if (dispatchEnabled) {
                    val _ = events.add(WorldHapticEvent.ArrivalConfirm)
                }
            }
        } else if (distanceMeters > WayfindingHapticConstants.ARRIVAL_REARM_METERS) {
            arrivalFired = false
        }

        // 2. Bearing-lock detent hysteresis (enter <= 12°, re-arm > 18°).
        if (!bearingLocked && absBearing <= WayfindingHapticConstants.BEARING_LOCK_ENTRY_DEGREES) {
            bearingLocked = true
            if (dispatchEnabled && !withinArrivalRadius && !arrivalFired) {
                val _ = events.add(WorldHapticEvent.BearingLockDetent)
            }
        } else if (bearingLocked && absBearing > WayfindingHapticConstants.BEARING_LOCK_EXIT_DEGREES) {
            bearingLocked = false
        }

        // 3. Distance-scaled proximity pulse while aligned within ±30° and not arrived.
        if (dispatchEnabled &&
            !withinArrivalRadius &&
            !arrivalFired &&
            absBearing <= WayfindingHapticConstants.PROXIMITY_ALIGNMENT_DEGREES
        ) {
            val intervalMs = computeProximityIntervalMs(distanceMeters)
            val lastPulse = lastProximityPulseMs
            if (lastPulse == null || (nowMs - lastPulse) >= intervalMs) {
                lastProximityPulseMs = nowMs
                val _ = events.add(
                    WorldHapticEvent.ProximityPulse(
                        closeness = computeProximityCloseness(distanceMeters),
                    ),
                )
            }
        }

        return WayfindingStepResult(
            state = WayfindingGuidanceState(
                activeTarget = target,
                distanceMeters = distanceMeters,
                bearingErrorDegrees = bearingErrorDegrees,
                isBearingLocked = bearingLocked,
                isArrived = withinArrivalRadius || arrivalFired,
            ),
            events = events,
        )
    }
}

/**
 * Session observer bridging avatar position/heading, active beacons, tracked mini-map avatars,
 * same-region hop itinerary stops, and privacy/RLVa location guards into [WorldHapticEngine].
 */
class WayfindingHapticSessionObserver(
    private val scope: CoroutineScope,
    private val engine: WorldHapticEngine,
    private val agentPosition: StateFlow<Vec3?>,
    private val headingDegrees: StateFlow<Int?>,
    private val bodyYawRadiansProvider: () -> Float,
    private val region: StateFlow<RegionInfo?>,
    private val activeBeacon: StateFlow<WorldBeacon?>,
    private val trackedMiniMapAvatarIdProvider: () -> UUID?,
    private val hopItineraryState: StateFlow<HopItineraryUiState>,
    private val hideLocationProvider: () -> Boolean,
    private val wayfindingEnabled: StateFlow<Boolean>,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val tickIntervalMs: Long = WayfindingHapticConstants.PROXIMITY_TICK_MS,
) {
    private val tracker = WayfindingHapticTracker()
    private val _guidanceState = MutableStateFlow(WayfindingGuidanceState())
    val guidanceState: StateFlow<WayfindingGuidanceState> = _guidanceState.asStateFlow()

    private val lock = Any()
    private var collectorJob: Job? = null
    private var tickerJob: Job? = null

    fun start() {
        synchronized(lock) {
            if (collectorJob != null) return
            collectorJob = scope.launch {
                evaluateNow()
                merge(
                    agentPosition,
                    headingDegrees,
                    region,
                    activeBeacon,
                    hopItineraryState,
                    wayfindingEnabled,
                ).collect {
                    evaluateNow()
                }
            }
        }
    }

    fun stop() {
        synchronized(lock) {
            collectorJob?.cancel()
            collectorJob = null
            tickerJob?.cancel()
            tickerJob = null
            tracker.reset()
            _guidanceState.value = WayfindingGuidanceState()
        }
    }

    /** Forces an immediate evaluation (useful when privacy shield or RLVa state changes). */
    fun evaluateNow() {
        val result = synchronized(lock) {
            val target = resolveSpatialWayfindingTarget(
                activeBeacon = activeBeacon.value,
                trackedMiniMapAvatarId = trackedMiniMapAvatarIdProvider(),
                hopItineraryState = hopItineraryState.value,
                currentRegionName = region.value?.name,
                hideLocation = hideLocationProvider(),
            )
            val dispatchEnabled = wayfindingEnabled.value && engine.isWayfindingDispatchAllowed()
            val step = tracker.evaluate(
                agentPosition = agentPosition.value,
                bodyYawRadians = bodyYawRadiansProvider(),
                target = target,
                nowMs = clockMs(),
                dispatchEnabled = dispatchEnabled,
            )
            _guidanceState.value = step.state
            updateTickerLocked(
                shouldTick = dispatchEnabled &&
                    step.state.activeTarget != null &&
                    !step.state.isArrived &&
                    (step.state.bearingErrorDegrees?.let { abs(it) <= WayfindingHapticConstants.PROXIMITY_ALIGNMENT_DEGREES } == true),
            )
            step
        }
        for (event in result.events) {
            val _ = engine.dispatch(event)
        }
    }

    private fun updateTickerLocked(shouldTick: Boolean) {
        if (shouldTick) {
            if (tickerJob?.isActive != true) {
                tickerJob = scope.launch {
                    while (true) {
                        delay(tickIntervalMs)
                        evaluateNow()
                    }
                }
            }
        } else {
            tickerJob?.cancel()
            tickerJob = null
        }
    }
}

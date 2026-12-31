package app.linkpoint.core

import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Cardinal or diagonal border direction approached by an avatar or vehicle. */
enum class RegionBorderDirection {
    NORTH,
    SOUTH,
    EAST,
    WEST,
    NORTH_EAST,
    NORTH_WEST,
    SOUTH_EAST,
    SOUTH_WEST,
}

/** Severity classification for proactive region-border proximity warnings. */
enum class RegionBorderRiskLevel {
    SAFE,
    CAUTION,
    WARNING,
    CRITICAL,
}

/**
 * Proactive region-border guard snapshot derived from [Vec3] position samples, horizontal velocity
 * deltas, active [RegionInfo] dimensions (`regionSizeX`, `regionSizeY`), and adjacent neighbor
 * slots in [RegionWorldStore].
 */
data class RegionBorderGuardState(
    val riskLevel: RegionBorderRiskLevel = RegionBorderRiskLevel.SAFE,
    val nearestEdgeDistanceMeters: Float = Float.POSITIVE_INFINITY,
    val horizontalSpeedMps: Float = 0f,
    val approachingDirection: RegionBorderDirection? = null,
    val isDoubleEdgeCorner: Boolean = false,
    val isVoidBoundary: Boolean = false,
    val estimatedSecondsToBorder: Float? = null,
) {
    /** True whenever a region edge, double-edge corner, or void boundary warning is active. */
    val isWarningActive: Boolean
        get() = riskLevel != RegionBorderRiskLevel.SAFE

    /**
     * Returns `true` when proactive auto-slow should release latched forward throttle because
     * crossing risk exceeds [speedThresholdMps] (or the avatar is critically close to a void edge).
     */
    fun shouldTriggerAutoSlow(
        speedThresholdMps: Float = DEFAULT_AUTO_SLOW_SPEED_MPS,
    ): Boolean {
        if (!isWarningActive) return false
        val threshold = speedThresholdMps.coerceAtLeast(0.5f)
        return horizontalSpeedMps >= threshold || (isVoidBoundary && riskLevel == RegionBorderRiskLevel.CRITICAL)
    }

    companion object {
        val SAFE = RegionBorderGuardState()

        /** Default safe crossing speed ceiling (m/s) above which auto-slow releases latched throttle. */
        const val DEFAULT_AUTO_SLOW_SPEED_MPS: Float = 8.0f
    }
}

/**
 * Thread-safe proactive region-border proximity monitor.
 *
 * Evaluates each incoming `agentPosition` update against the active region's `[regionSizeX] x
 * [regionSizeY]` bounds and connected neighbor regions before any `CrossedRegion` handoff packet
 * arrives, detecting:
 * - Single-edge proximity (`NORTH`, `SOUTH`, `EAST`, `WEST`).
 * - High-risk double-edge corners (`NORTH_EAST`, `NORTH_WEST`, `SOUTH_EAST`, `SOUTH_WEST`).
 * - Void region edges where no adjacent simulator exists in [RegionWorldStore].
 * - Horizontal speed (m/s) and estimated time-to-border for auto-slow protection.
 */
class RegionBorderMonitor(
    private val warningDistanceMeters: Float = DEFAULT_WARNING_DISTANCE_METERS,
    private val criticalDistanceMeters: Float = DEFAULT_CRITICAL_DISTANCE_METERS,
    private val lookaheadSeconds: Float = DEFAULT_LOOKAHEAD_SECONDS,
    private val maxLookaheadMeters: Float = DEFAULT_MAX_LOOKAHEAD_METERS,
    private val monotonicClock: () -> Long = System::currentTimeMillis,
) {
    private val lock = Any()
    private val _state = MutableStateFlow(RegionBorderGuardState.SAFE)

    /** Latest proactive border guard snapshot. */
    val state: StateFlow<RegionBorderGuardState> = _state.asStateFlow()

    private var lastPosition: Vec3? = null
    private var lastTimestampMs: Long = Long.MIN_VALUE
    private var lastRegionHandle: Long = 0L
    private var smoothedSpeedMps: Float = 0f

    /**
     * Records a new [position] sample inside [region] and recomputes [state].
     *
     * Pass [knownNeighborSlots] from [RegionWorldStore] when neighbor topology is known so edges
     * without an adjacent simulator are flagged as void boundaries (`null` skips void flagging).
     */
    fun update(
        position: Vec3?,
        region: RegionInfo?,
        knownNeighborSlots: Set<NeighborSlot>? = null,
    ): RegionBorderGuardState {
        if (position == null || region == null || !position.x.isFinite() || !position.y.isFinite()) {
            return reset()
        }
        val sizeX = RegionInfo.sanitizeSizeMeters(region.regionSizeX) ?: RegionInfo.DEFAULT_REGION_SIZE_METERS
        val sizeY = RegionInfo.sanitizeSizeMeters(region.regionSizeY) ?: RegionInfo.DEFAULT_REGION_SIZE_METERS
        val nowMs = monotonicClock()

        val next = synchronized(lock) {
            val prevPos = lastPosition
            val prevTime = lastTimestampMs
            val sameRegion = region.handle != 0L && region.handle == lastRegionHandle

            var vx = 0f
            var vy = 0f
            var instantSpeed = 0f
            if (prevPos != null && prevTime != Long.MIN_VALUE && (sameRegion || (region.handle == 0L && lastRegionHandle == 0L))) {
                val dtMs = nowMs - prevTime
                if (dtMs in MIN_SAMPLE_DT_MS..MAX_SAMPLE_DT_MS) {
                    val dtSec = dtMs / 1000f
                    val dx = position.x - prevPos.x
                    val dy = position.y - prevPos.y
                    val dist = hypot(dx, dy)
                    // Ignore discontinuous teleports (> 80m single jump).
                    if (dist <= MAX_CONTINUOUS_STEP_METERS) {
                        vx = dx / dtSec
                        vy = dy / dtSec
                        instantSpeed = dist / dtSec
                    }
                } else if (dtMs > MAX_SAMPLE_DT_MS) {
                    smoothedSpeedMps = 0f
                }
            } else {
                smoothedSpeedMps = 0f
            }

            smoothedSpeedMps = if (instantSpeed < 0.05f && smoothedSpeedMps < 0.05f) {
                0f
            } else {
                smoothedSpeedMps * 0.35f + instantSpeed * 0.65f
            }

            lastPosition = position
            lastTimestampMs = nowMs
            lastRegionHandle = region.handle

            evaluateBorderState(
                position = position,
                regionSizeX = sizeX,
                regionSizeY = sizeY,
                vx = vx,
                vy = vy,
                horizontalSpeedMps = smoothedSpeedMps,
                knownNeighborSlots = knownNeighborSlots,
            )
        }
        _state.value = next
        return next
    }

    /** Clears tracked velocity history and resets [state] to [RegionBorderGuardState.SAFE]. */
    fun reset(): RegionBorderGuardState {
        synchronized(lock) {
            lastPosition = null
            lastTimestampMs = Long.MIN_VALUE
            lastRegionHandle = 0L
            smoothedSpeedMps = 0f
        }
        _state.value = RegionBorderGuardState.SAFE
        return RegionBorderGuardState.SAFE
    }

    private fun evaluateBorderState(
        position: Vec3,
        regionSizeX: Float,
        regionSizeY: Float,
        vx: Float,
        vy: Float,
        horizontalSpeedMps: Float,
        knownNeighborSlots: Set<NeighborSlot>?,
    ): RegionBorderGuardState {
        val distWest = position.x.coerceAtLeast(0f)
        val distEast = (regionSizeX - position.x).coerceAtLeast(0f)
        val distSouth = position.y.coerceAtLeast(0f)
        val distNorth = (regionSizeY - position.y).coerceAtLeast(0f)

        val minXDist = min(distWest, distEast)
        val minYDist = min(distSouth, distNorth)
        val nearestDist = min(minXDist, minYDist)

        val dynamicThreshold = min(
            maxLookaheadMeters,
            max(warningDistanceMeters, horizontalSpeedMps * lookaheadSeconds),
        )

        val nearWest = distWest <= dynamicThreshold
        val nearEast = distEast <= dynamicThreshold
        val nearSouth = distSouth <= dynamicThreshold
        val nearNorth = distNorth <= dynamicThreshold

        val nearX = nearWest || nearEast
        val nearY = nearSouth || nearNorth

        if (!nearX && !nearY) {
            return RegionBorderGuardState(
                riskLevel = RegionBorderRiskLevel.SAFE,
                nearestEdgeDistanceMeters = nearestDist,
                horizontalSpeedMps = horizontalSpeedMps,
            )
        }

        val isDoubleEdgeCorner = nearX && nearY &&
            minXDist <= warningDistanceMeters &&
            minYDist <= warningDistanceMeters

        val direction = when {
            isDoubleEdgeCorner && distNorth <= distSouth && distEast <= distWest -> RegionBorderDirection.NORTH_EAST
            isDoubleEdgeCorner && distNorth <= distSouth -> RegionBorderDirection.NORTH_WEST
            isDoubleEdgeCorner && distEast <= distWest -> RegionBorderDirection.SOUTH_EAST
            isDoubleEdgeCorner -> RegionBorderDirection.SOUTH_WEST
            minXDist <= minYDist && distEast <= distWest -> RegionBorderDirection.EAST
            minXDist <= minYDist -> RegionBorderDirection.WEST
            distNorth <= distSouth -> RegionBorderDirection.NORTH
            else -> RegionBorderDirection.SOUTH
        }

        // Compute closing speed toward the nearest border edge(s).
        val closingSpeed = closingSpeedToward(direction, vx, vy)
        val withinStaticWarning = nearestDist <= warningDistanceMeters
        val approachingAtSpeed = closingSpeed >= MIN_CLOSING_SPEED_MPS

        // Outside the static warning band, only alert when actively closing on the border.
        if (!withinStaticWarning && !approachingAtSpeed) {
            return RegionBorderGuardState(
                riskLevel = RegionBorderRiskLevel.SAFE,
                nearestEdgeDistanceMeters = nearestDist,
                horizontalSpeedMps = horizontalSpeedMps,
            )
        }

        val isVoidBoundary = if (knownNeighborSlots == null) {
            false
        } else {
            !hasNeighborForDirection(direction, knownNeighborSlots)
        }

        val effectiveClosingSpeed = if (closingSpeed > 0.1f) closingSpeed else horizontalSpeedMps
        val etaSeconds = if (effectiveClosingSpeed > 0.1f) {
            (nearestDist / effectiveClosingSpeed).coerceAtLeast(0f)
        } else {
            null
        }

        val riskLevel = when {
            nearestDist <= criticalDistanceMeters -> RegionBorderRiskLevel.CRITICAL
            isDoubleEdgeCorner -> RegionBorderRiskLevel.CRITICAL
            isVoidBoundary && withinStaticWarning -> RegionBorderRiskLevel.CRITICAL
            withinStaticWarning -> RegionBorderRiskLevel.WARNING
            else -> RegionBorderRiskLevel.CAUTION
        }

        return RegionBorderGuardState(
            riskLevel = riskLevel,
            nearestEdgeDistanceMeters = nearestDist,
            horizontalSpeedMps = horizontalSpeedMps,
            approachingDirection = direction,
            isDoubleEdgeCorner = isDoubleEdgeCorner,
            isVoidBoundary = isVoidBoundary,
            estimatedSecondsToBorder = etaSeconds,
        )
    }

    private fun closingSpeedToward(direction: RegionBorderDirection, vx: Float, vy: Float): Float = when (direction) {
        RegionBorderDirection.EAST -> max(0f, vx)
        RegionBorderDirection.WEST -> max(0f, -vx)
        RegionBorderDirection.NORTH -> max(0f, vy)
        RegionBorderDirection.SOUTH -> max(0f, -vy)
        RegionBorderDirection.NORTH_EAST -> max(0f, (vx + vy) * DIAGONAL_UNIT)
        RegionBorderDirection.NORTH_WEST -> max(0f, (-vx + vy) * DIAGONAL_UNIT)
        RegionBorderDirection.SOUTH_EAST -> max(0f, (vx - vy) * DIAGONAL_UNIT)
        RegionBorderDirection.SOUTH_WEST -> max(0f, (-vx - vy) * DIAGONAL_UNIT)
    }

    private fun hasNeighborForDirection(
        direction: RegionBorderDirection,
        knownNeighborSlots: Set<NeighborSlot>,
    ): Boolean = when (direction) {
        RegionBorderDirection.NORTH -> NeighborSlot.NORTH in knownNeighborSlots
        RegionBorderDirection.SOUTH -> NeighborSlot.SOUTH in knownNeighborSlots
        RegionBorderDirection.EAST -> NeighborSlot.EAST in knownNeighborSlots
        RegionBorderDirection.WEST -> NeighborSlot.WEST in knownNeighborSlots
        RegionBorderDirection.NORTH_EAST -> NeighborSlot.NORTH_EAST in knownNeighborSlots
        RegionBorderDirection.NORTH_WEST -> NeighborSlot.NORTH_WEST in knownNeighborSlots
        RegionBorderDirection.SOUTH_EAST -> NeighborSlot.SOUTH_EAST in knownNeighborSlots
        RegionBorderDirection.SOUTH_WEST -> NeighborSlot.SOUTH_WEST in knownNeighborSlots
    }

    companion object {
        const val DEFAULT_WARNING_DISTANCE_METERS: Float = 24f
        const val DEFAULT_CRITICAL_DISTANCE_METERS: Float = 10f
        const val DEFAULT_LOOKAHEAD_SECONDS: Float = 3.0f
        const val DEFAULT_MAX_LOOKAHEAD_METERS: Float = 48f
        private const val MIN_SAMPLE_DT_MS: Long = 10L
        private const val MAX_SAMPLE_DT_MS: Long = 3_000L
        private const val MAX_CONTINUOUS_STEP_METERS: Float = 80f
        private const val MIN_CLOSING_SPEED_MPS: Float = 1.5f
        private const val DIAGONAL_UNIT: Float = 0.70710677f

        /**
         * Resolves the set of occupied [NeighborSlot]s around [region] from [worldRegions].
         */
        fun resolveKnownNeighborSlots(
            region: RegionInfo,
            worldRegions: RegionWorldStore,
        ): Set<NeighborSlot> {
            val neighbors = worldRegions.neighborEntries(excludeHandle = region.handle)
            if (neighbors.isEmpty()) return emptySet()
            val slots = LinkedHashSet<NeighborSlot>(neighbors.size)
            for (entry in neighbors) {
                val slot = RegionWorldStore.classifyNeighborSlot(
                    originHandle = region.handle,
                    originSizeX = region.regionSizeX,
                    originSizeY = region.regionSizeY,
                    neighborHandle = entry.handle,
                    neighborSizeX = entry.regionSizeX,
                    neighborSizeY = entry.regionSizeY,
                )
                if (slot != null) {
                    val _ = slots.add(slot)
                }
            }
            return slots
        }
    }
}

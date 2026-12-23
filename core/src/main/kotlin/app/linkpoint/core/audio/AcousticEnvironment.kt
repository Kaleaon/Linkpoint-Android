package app.linkpoint.core.audio

import app.linkpoint.core.env.PrecipitationKind
import app.linkpoint.core.env.WeatherSettings
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Immutable snapshot of environmental acoustic conditions at the listener's position.
 *
 * - [underwaterDepthFactor]: `0f` at or above the water surface, smoothly scaling to `1f` when
 *   submerged several metres beneath region water.
 * - [indoorEnclosureFactor]: `0f` in open outdoor spaces, `1f` in fully enclosed indoor rooms.
 * - [roomSizeMeters]: Coarse room span estimate in metres (clamped to
 *   `[MIN_ROOM_SIZE_METERS, MAX_ROOM_SIZE_METERS]`) controlling reverb tail decay length.
 * - [weatherPrecipitationIntensity]: Active storm/precipitation intensity (`0f..1f`) driving
 *   outdoor high-frequency air absorption.
 */
data class AcousticEnvironmentState(
    val underwaterDepthFactor: Float = 0f,
    val indoorEnclosureFactor: Float = 0f,
    val roomSizeMeters: Float = DEFAULT_ROOM_SIZE_METERS,
    val weatherPrecipitationIntensity: Float = 0f,
) {
    /** Returns a copy with all fields guaranteed finite and clamped to valid DSP bounds. */
    fun sanitized(): AcousticEnvironmentState = AcousticEnvironmentState(
        underwaterDepthFactor = sanitizeUnit(underwaterDepthFactor),
        indoorEnclosureFactor = sanitizeUnit(indoorEnclosureFactor),
        roomSizeMeters = if (roomSizeMeters.isFinite()) {
            roomSizeMeters.coerceIn(MIN_ROOM_SIZE_METERS, MAX_ROOM_SIZE_METERS)
        } else {
            DEFAULT_ROOM_SIZE_METERS
        },
        weatherPrecipitationIntensity = sanitizeUnit(weatherPrecipitationIntensity),
    )

    val isDry: Boolean
        get() = underwaterDepthFactor <= DRY_EPSILON &&
            indoorEnclosureFactor <= DRY_EPSILON &&
            weatherPrecipitationIntensity <= DRY_EPSILON

    companion object {
        const val MIN_ROOM_SIZE_METERS = 4f
        const val MAX_ROOM_SIZE_METERS = 32f
        const val DEFAULT_ROOM_SIZE_METERS = 12f
        private const val DRY_EPSILON = 1e-4f

        val DRY = AcousticEnvironmentState()

        private fun sanitizeUnit(value: Float): Float = if (value.isFinite()) value.coerceIn(0f, 1f) else 0f
    }
}

/** Coarse indoor enclosure and room-size estimate produced by [AcousticEnvironmentResolver.estimateEnclosure]. */
data class EnclosureEstimate(
    val enclosureFactor: Float = 0f,
    val roomSizeMeters: Float = AcousticEnvironmentState.DEFAULT_ROOM_SIZE_METERS,
) {
    companion object {
        val OPEN_AIR = EnclosureEstimate()
    }
}

/**
 * Lightweight deterministic solver that derives [AcousticEnvironmentState] from listener position,
 * region water height, coarse nearby solid prim geometry, and active [WeatherSettings].
 *
 * Designed to run on a throttled background tick (4–5 Hz) with zero raytracing and zero render-thread stalls.
 */
object AcousticEnvironmentResolver {
    private const val FLAG_PHANTOM = 0x00000400L
    private const val UNDERWATER_FULL_DEPTH_METERS = 2.5f
    private const val MIN_ROOF_SPAN_METERS = 2.0f
    private const val MIN_CEILING_CLEARANCE_METERS = 0.35f
    private const val MAX_CEILING_HEIGHT_METERS = 28.0f
    private const val MIN_WALL_HEIGHT_METERS = 1.8f
    private const val MAX_WALL_DISTANCE_METERS = 24.0f
    private const val ROOF_ENCLOSURE_WEIGHT = 0.55f
    private const val WALL_ENCLOSURE_WEIGHT_WITH_ROOF = 0.1125f
    private const val WALL_ENCLOSURE_WEIGHT_OPEN_SKY = 0.08f

    /**
     * Maps listener Z relative to [waterHeight] into a continuous `[0, 1]` submersion factor.
     * Uses a smooth square-root curve so shallow dives immediately begin attenuating highs while
     * remaining continuous at the water surface (`0` at `listenerZ >= waterHeight`).
     */
    fun computeUnderwaterDepthFactor(listenerZ: Float, waterHeight: Float): Float {
        if (!listenerZ.isFinite() || !waterHeight.isFinite()) return 0f
        val depth = waterHeight - listenerZ
        if (depth <= 0f) return 0f
        val normalized = (depth / UNDERWATER_FULL_DEPTH_METERS).coerceIn(0f, 1f)
        return sqrt(normalized)
    }

    /**
     * Fast coarse AABB scan over nearby non-phantom solid root prims to estimate whether the
     * listener is indoors (overhead roof/ceiling plus surrounding walls) and the approximate room size.
     */
    fun estimateEnclosure(
        listenerPosition: Vec3,
        objects: List<SimObject>,
        waterHeight: Float,
    ): EnclosureEstimate = estimateEnclosure(
        listenerPosition = listenerPosition,
        waterHeight = waterHeight,
    ) { visit ->
        for (i in 0 until objects.size) {
            visit(objects[i])
        }
    }

    /**
     * Allocation-free coarse AABB scan over nearby non-phantom solid root prims visited via
     * [forEachObject] (e.g. `SceneStore.forEachObject`), avoiding intermediate snapshot list copies.
     */
    fun estimateEnclosure(
        listenerPosition: Vec3,
        waterHeight: Float,
        forEachObject: ((SimObject) -> Unit) -> Unit,
    ): EnclosureEstimate {
        if (!listenerPosition.x.isFinite() || !listenerPosition.y.isFinite() || !listenerPosition.z.isFinite()) {
            return EnclosureEstimate.OPEN_AIR
        }
        if (waterHeight.isFinite() && listenerPosition.z < waterHeight - 0.15f) {
            return EnclosureEstimate.OPEN_AIR
        }

        var hasRoof = false
        var nearestCeilingDist = MAX_CEILING_HEIGHT_METERS
        var roofSpanEstimate = AcousticEnvironmentState.DEFAULT_ROOM_SIZE_METERS

        var distPosX = Float.POSITIVE_INFINITY
        var distNegX = Float.POSITIVE_INFINITY
        var distPosY = Float.POSITIVE_INFINITY
        var distNegY = Float.POSITIVE_INFINITY

        forEachObject { obj ->
            if (obj.isAvatar || obj.parentId != 0L) return@forEachObject
            if ((obj.updateFlags and FLAG_PHANTOM) != 0L) return@forEachObject

            val sx = obj.scale.x
            val sy = obj.scale.y
            val sz = obj.scale.z
            if (!sx.isFinite() || !sy.isFinite() || !sz.isFinite()) return@forEachObject

            val dx = obj.position.x - listenerPosition.x
            val dy = obj.position.y - listenerPosition.y
            val dz = obj.position.z - listenerPosition.z
            val halfX = max(sx * 0.52f, 0.1f)
            val halfY = max(sy * 0.52f, 0.1f)
            val halfZ = max(sz * 0.5f, 0.1f)

            // 1. Overhead roof/ceiling check.
            if (sx >= MIN_ROOF_SPAN_METERS && sy >= MIN_ROOF_SPAN_METERS) {
                val ceilingBottom = dz - halfZ
                val ceilingTop = dz + halfZ
                if (
                    ceilingTop >= MIN_CEILING_CLEARANCE_METERS &&
                    ceilingBottom <= MAX_CEILING_HEIGHT_METERS &&
                    abs(dx) <= halfX &&
                    abs(dy) <= halfY
                ) {
                    hasRoof = true
                    val clearance = max(ceilingBottom, MIN_CEILING_CLEARANCE_METERS)
                    if (clearance < nearestCeilingDist) {
                        nearestCeilingDist = clearance
                        roofSpanEstimate = max(sx, sy)
                    }
                }
            }

            // 2. Surrounding cardinal wall check.
            if (sz >= MIN_WALL_HEIGHT_METERS && abs(dz) <= halfZ + 1.5f) {
                val edgeX = abs(dx) - halfX
                val edgeY = abs(dy) - halfY
                if (edgeX > 0f && edgeX <= MAX_WALL_DISTANCE_METERS && abs(dy) <= halfY + 1.5f) {
                    if (dx > 0f) {
                        distPosX = min(distPosX, edgeX)
                    } else {
                        distNegX = min(distNegX, edgeX)
                    }
                }
                if (edgeY > 0f && edgeY <= MAX_WALL_DISTANCE_METERS && abs(dx) <= halfX + 1.5f) {
                    if (dy > 0f) {
                        distPosY = min(distPosY, edgeY)
                    } else {
                        distNegY = min(distNegY, edgeY)
                    }
                }
            }
        }

        var wallCount = 0
        var spanAccum = 0f
        var spanSamples = 0

        if (distPosX.isFinite()) wallCount++
        if (distNegX.isFinite()) wallCount++
        if (distPosY.isFinite()) wallCount++
        if (distNegY.isFinite()) wallCount++

        if (distPosX.isFinite() && distNegX.isFinite()) {
            spanAccum += distPosX + distNegX
            spanSamples++
        } else if (distPosX.isFinite()) {
            spanAccum += distPosX * 2f
            spanSamples++
        } else if (distNegX.isFinite()) {
            spanAccum += distNegX * 2f
            spanSamples++
        }

        if (distPosY.isFinite() && distNegY.isFinite()) {
            spanAccum += distPosY + distNegY
            spanSamples++
        } else if (distPosY.isFinite()) {
            spanAccum += distPosY * 2f
            spanSamples++
        } else if (distNegY.isFinite()) {
            spanAccum += distNegY * 2f
            spanSamples++
        }

        if (!hasRoof && wallCount == 0) {
            return EnclosureEstimate.OPEN_AIR
        }

        val enclosure = if (hasRoof) {
            (ROOF_ENCLOSURE_WEIGHT + wallCount * WALL_ENCLOSURE_WEIGHT_WITH_ROOF).coerceIn(0f, 1f)
        } else {
            (wallCount * WALL_ENCLOSURE_WEIGHT_OPEN_SKY).coerceIn(0f, 0.35f)
        }

        val rawRoomSize = when {
            spanSamples > 0 && hasRoof -> (spanAccum / spanSamples) * 0.7f + min(roofSpanEstimate, nearestCeilingDist * 2.5f) * 0.3f
            spanSamples > 0 -> spanAccum / spanSamples
            hasRoof -> (roofSpanEstimate * 0.6f + nearestCeilingDist * 0.8f)
            else -> AcousticEnvironmentState.DEFAULT_ROOM_SIZE_METERS
        }

        return EnclosureEstimate(
            enclosureFactor = enclosure,
            roomSizeMeters = rawRoomSize.coerceIn(
                AcousticEnvironmentState.MIN_ROOM_SIZE_METERS,
                AcousticEnvironmentState.MAX_ROOM_SIZE_METERS,
            ),
        )
    }

    /** Combines listener height, region water height, weather state, and cached [enclosureEstimate]. */
    fun resolve(
        listenerPosition: Vec3,
        waterHeight: Float,
        weatherSettings: WeatherSettings,
        enclosureEstimate: EnclosureEstimate,
    ): AcousticEnvironmentState {
        val underwater = computeUnderwaterDepthFactor(listenerPosition.z, waterHeight)
        val weatherIntensity = if (weatherSettings.precipitationKind == PrecipitationKind.NONE) {
            0f
        } else {
            weatherSettings.intensity.coerceIn(0f, 1f)
        }
        val indoor = if (underwater > 0.1f) 0f else enclosureEstimate.enclosureFactor
        return AcousticEnvironmentState(
            underwaterDepthFactor = underwater,
            indoorEnclosureFactor = indoor,
            roomSizeMeters = enclosureEstimate.roomSizeMeters,
            weatherPrecipitationIntensity = weatherIntensity,
        ).sanitized()
    }
}

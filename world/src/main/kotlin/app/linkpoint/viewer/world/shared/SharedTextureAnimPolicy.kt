package app.linkpoint.viewer.world.shared

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.ThermalPressure
import kotlin.math.sqrt

/**
 * Shared pure-Kotlin distance culling and governor/power/thermal-scaled cadence staggering policy
 * for `llSetTextureAnim` UV updates across both Filament ([app.linkpoint.viewer.world.WorldRenderer],
 * [app.linkpoint.viewer.world.HudRenderer]) and OpenGL ES
 * ([app.linkpoint.viewer.world.gles.GlesWorldRenderer], [app.linkpoint.viewer.world.gles.GlesHudPass]).
 */
object SharedTextureAnimPolicy {
    const val FULL_STEP_DIVISOR = 1
    const val BALANCED_STEP_DIVISOR = 2
    const val CONSERVE_STEP_DIVISOR = 3
    const val BATTERY_SAVER_STEP_DIVISOR = 4
    const val CONSTRAINED_FULL_STEP_DIVISOR = 2
    const val CONSTRAINED_BALANCED_STEP_DIVISOR = 3
    const val CONSTRAINED_CONSERVE_STEP_DIVISOR = 4

    const val HUD_FULL_STEP_DIVISOR = 1
    const val HUD_BALANCED_STEP_DIVISOR = 2
    const val HUD_CONSERVE_STEP_DIVISOR = 3
    const val HUD_BATTERY_SAVER_STEP_DIVISOR = 4
    const val HUD_CONSTRAINED_FULL_STEP_DIVISOR = 2
    const val HUD_CONSTRAINED_BALANCED_STEP_DIVISOR = 2
    const val HUD_CONSTRAINED_CONSERVE_STEP_DIVISOR = 3

    const val MIN_TEXTURE_ANIM_DISTANCE_METERS = 16f
    const val BALANCED_MAX_DISTANCE_METERS = 96f
    const val CONSERVE_MAX_DISTANCE_METERS = 48f
    const val CONSTRAINED_FULL_MAX_DISTANCE_METERS = 64f
    const val CONSTRAINED_BALANCED_MAX_DISTANCE_METERS = 48f
    const val CONSTRAINED_CONSERVE_MAX_DISTANCE_METERS = 32f

    private const val BALANCED_DISTANCE_SCALE = 0.65f
    private const val CONSERVE_DISTANCE_SCALE = 0.40f
    private const val CONSTRAINED_FULL_DISTANCE_SCALE = 0.50f
    private const val CONSTRAINED_BALANCED_DISTANCE_SCALE = 0.375f
    private const val CONSTRAINED_CONSERVE_DISTANCE_SCALE = 0.25f

    /**
     * Resolve the world texture animation cadence divisor from [tier], [deviceTier],
     * [batterySaverEnabled], and [thermalPressure].
     *
     * Unconstrained `STANDARD` and `HIGH_END` devices on `FULL` keep divisor `1` (every frame).
     */
    fun resolveWorldStepDivisor(
        tier: AdaptiveFrameGovernor.BudgetTier,
        batterySaverEnabled: Boolean = false,
        thermalPressure: ThermalPressure = ThermalPressure.NONE,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
    ): Int {
        val isConstrained = deviceTier == DeviceTier.CONSTRAINED
        val tierDivisor = if (isConstrained) {
            when (tier) {
                AdaptiveFrameGovernor.BudgetTier.FULL -> CONSTRAINED_FULL_STEP_DIVISOR
                AdaptiveFrameGovernor.BudgetTier.BALANCED -> CONSTRAINED_BALANCED_STEP_DIVISOR
                AdaptiveFrameGovernor.BudgetTier.CONSERVE -> CONSTRAINED_CONSERVE_STEP_DIVISOR
            }
        } else {
            when (tier) {
                AdaptiveFrameGovernor.BudgetTier.FULL -> FULL_STEP_DIVISOR
                AdaptiveFrameGovernor.BudgetTier.BALANCED -> BALANCED_STEP_DIVISOR
                AdaptiveFrameGovernor.BudgetTier.CONSERVE -> CONSERVE_STEP_DIVISOR
            }
        }
        return when {
            batterySaverEnabled -> maxOf(tierDivisor, BATTERY_SAVER_STEP_DIVISOR)

            thermalPressure == ThermalPressure.THROTTLING -> maxOf(
                tierDivisor,
                if (isConstrained) CONSTRAINED_CONSERVE_STEP_DIVISOR else CONSERVE_STEP_DIVISOR,
            )

            else -> tierDivisor
        }
    }

    /**
     * Resolve the HUD texture animation cadence divisor from [tier], [deviceTier],
     * [batterySaverEnabled], and [thermalPressure].
     *
     * Unconstrained `STANDARD` and `HIGH_END` devices on `FULL` keep divisor `1` (every frame).
     */
    fun resolveHudStepDivisor(
        tier: AdaptiveFrameGovernor.BudgetTier,
        batterySaverEnabled: Boolean = false,
        thermalPressure: ThermalPressure = ThermalPressure.NONE,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
    ): Int {
        val isConstrained = deviceTier == DeviceTier.CONSTRAINED
        val tierDivisor = if (isConstrained) {
            when (tier) {
                AdaptiveFrameGovernor.BudgetTier.FULL -> HUD_CONSTRAINED_FULL_STEP_DIVISOR
                AdaptiveFrameGovernor.BudgetTier.BALANCED -> HUD_CONSTRAINED_BALANCED_STEP_DIVISOR
                AdaptiveFrameGovernor.BudgetTier.CONSERVE -> HUD_CONSTRAINED_CONSERVE_STEP_DIVISOR
            }
        } else {
            when (tier) {
                AdaptiveFrameGovernor.BudgetTier.FULL -> HUD_FULL_STEP_DIVISOR
                AdaptiveFrameGovernor.BudgetTier.BALANCED -> HUD_BALANCED_STEP_DIVISOR
                AdaptiveFrameGovernor.BudgetTier.CONSERVE -> HUD_CONSERVE_STEP_DIVISOR
            }
        }
        return when {
            batterySaverEnabled -> maxOf(tierDivisor, HUD_BATTERY_SAVER_STEP_DIVISOR)

            thermalPressure == ThermalPressure.THROTTLING -> maxOf(
                tierDivisor,
                if (isConstrained) HUD_CONSTRAINED_CONSERVE_STEP_DIVISOR else HUD_CONSERVE_STEP_DIVISOR,
            )

            else -> tierDivisor
        }
    }

    /**
     * Resolve the maximum world camera distance (in meters) at which animated textures continue
     * stepping.
     *
     * Unconstrained `STANDARD` and `HIGH_END` devices on `FULL` with Battery Saver off and
     * `ThermalPressure.NONE` return [effectiveDrawDistanceMeters] unchanged.
     */
    fun resolveMaxDistanceMeters(
        effectiveDrawDistanceMeters: Float,
        tier: AdaptiveFrameGovernor.BudgetTier,
        batterySaverEnabled: Boolean = false,
        thermalPressure: ThermalPressure = ThermalPressure.NONE,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
    ): Float {
        if (!effectiveDrawDistanceMeters.isFinite() || effectiveDrawDistanceMeters <= 0f) {
            return 0f
        }
        val isConstrained = deviceTier == DeviceTier.CONSTRAINED
        val hardThrottle = batterySaverEnabled || thermalPressure == ThermalPressure.THROTTLING
        if (!isConstrained && !hardThrottle && tier == AdaptiveFrameGovernor.BudgetTier.FULL) {
            return effectiveDrawDistanceMeters
        }
        val scale: Float
        val capMeters: Float
        if (isConstrained) {
            when {
                hardThrottle || tier == AdaptiveFrameGovernor.BudgetTier.CONSERVE -> {
                    scale = CONSTRAINED_CONSERVE_DISTANCE_SCALE
                    capMeters = CONSTRAINED_CONSERVE_MAX_DISTANCE_METERS
                }

                tier == AdaptiveFrameGovernor.BudgetTier.BALANCED -> {
                    scale = CONSTRAINED_BALANCED_DISTANCE_SCALE
                    capMeters = CONSTRAINED_BALANCED_MAX_DISTANCE_METERS
                }

                else -> {
                    scale = CONSTRAINED_FULL_DISTANCE_SCALE
                    capMeters = CONSTRAINED_FULL_MAX_DISTANCE_METERS
                }
            }
        } else {
            when {
                hardThrottle || tier == AdaptiveFrameGovernor.BudgetTier.CONSERVE -> {
                    scale = CONSERVE_DISTANCE_SCALE
                    capMeters = CONSERVE_MAX_DISTANCE_METERS
                }

                else -> {
                    scale = BALANCED_DISTANCE_SCALE
                    capMeters = BALANCED_MAX_DISTANCE_METERS
                }
            }
        }
        val minFloor = minOf(MIN_TEXTURE_ANIM_DISTANCE_METERS, effectiveDrawDistanceMeters)
        return minOf(effectiveDrawDistanceMeters * scale, capMeters)
            .coerceIn(minFloor, effectiveDrawDistanceMeters)
    }

    /**
     * Deterministic per-object slot staggering so throttled texture animation updates spread
     * evenly across [stepDivisor] consecutive frames without per-object state maps.
     */
    fun shouldStepOnFrame(
        localId: Long,
        frameIndex: Long,
        stepDivisor: Int,
    ): Boolean {
        val divisor = stepDivisor.coerceAtLeast(1)
        if (divisor == 1) return true
        val slot = Math.floorMod(localId, divisor.toLong())
        val phase = Math.floorMod(frameIndex, divisor.toLong())
        return slot == phase
    }

    /**
     * Allocation-free distance check accounting for a finite [boundingRadius] so large animated
     * water or billboard prims remain active when their surface is within [maxDistanceMeters].
     *
     * Non-finite or non-positive [boundingRadius] values contribute `0f` padding.
     */
    fun isWithinDistanceSq(
        distSq: Float,
        boundingRadius: Float,
        maxDistanceMeters: Float,
    ): Boolean {
        if (!maxDistanceMeters.isFinite()) return true
        if (maxDistanceMeters <= 0f) return false
        if (!distSq.isFinite()) return false
        val safeRadius = if (boundingRadius.isFinite() && boundingRadius > 0f) boundingRadius else 0f
        val effectiveMax = maxDistanceMeters + safeRadius
        val maxDistSq = effectiveMax * effectiveMax
        return !maxDistSq.isFinite() || distSq <= maxDistSq
    }

    /**
     * Allocation-free distance check for Filament world prims using `(center, halfExtents)`.
     */
    fun isWithinDistance(
        center: Vec3,
        halfExtents: Vec3,
        camX: Float,
        camY: Float,
        camZ: Float,
        maxDistanceMeters: Float,
    ): Boolean {
        if (!maxDistanceMeters.isFinite()) return true
        val dx = center.x - camX
        val dy = center.y - camY
        val dz = center.z - camZ
        val distSq = dx * dx + dy * dy + dz * dz
        val hx = halfExtents.x
        val hy = halfExtents.y
        val hz = halfExtents.z
        val radius = sqrt(hx * hx + hy * hy + hz * hz)
        return isWithinDistanceSq(
            distSq = distSq,
            boundingRadius = radius,
            maxDistanceMeters = maxDistanceMeters,
        )
    }
}

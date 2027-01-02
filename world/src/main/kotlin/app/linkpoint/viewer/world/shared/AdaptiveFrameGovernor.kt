package app.linkpoint.viewer.world.shared

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.FilamentPowerLoadPolicy
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.GovernorDegradationPriority
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.viewer.world.AdaptiveVSyncController
import app.linkpoint.viewer.world.ThermalPressure
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Closed-loop adaptive frame-time governor targeting 60 FPS (or 30 FPS when Battery Saver is active)
 * across both OpenGL ES and Filament rendering backends.
 *
 * Uses rolling frame duration EMA with asymmetric hysteresis, proactive thermal pressure, and
 * GPU backpressure so dense clubs/regions gracefully tighten per-frame upload milliseconds,
 * object build bursts, dynamic resolution scale, draw distance, shadows, water refraction,
 * distant particle budgets, LOD factor, and distant J2K wavelet discard bias before dropping
 * frames—and cleanly restore full quality when GPU/CPU and thermal headroom return.
 */
class AdaptiveFrameGovernor(
    private val stepDownThresholdFrames: Int = DEFAULT_STEP_DOWN_FRAMES,
    private val stepUpThresholdFrames: Int = DEFAULT_STEP_UP_FRAMES,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    degradationPriority: GovernorDegradationPriority = GovernorDegradationPriority.DEFAULT,
) {
    typealias BudgetTier = app.linkpoint.viewer.world.shared.BudgetTier

    data class BudgetSnapshot(
        val tier: BudgetTier,
        val emaFrameTimeMs: Float,
        val targetFrameTimeMs: Float,
        val uploadTimeBudgetNs: Long,
        val maxUploadsPerFrame: Int,
        val maxPreloadUploadsPerFrame: Int,
        val maxUploadBytesPerFrame: Long,
        val maxCreatePerSync: Int,
        val lodScaleMultiplier: Float,
        val maxParticles: Int,
        val particleStepDivisor: Int,
        val distantDiscardBoost: Int,
        val preferCompactOpaqueRgb565: Boolean,
        val predictivePreloadsAllowed: Boolean,
        val dynamicResMaxScale: Float,
        val dynamicResMinScale: Float,
        val drawDistanceScale: Float,
        val sunCascadeReduction: Int,
        val allowSpotShadows: Boolean,
        val allowWaterRefraction: Boolean,
        val allowLocalProbeCapture: Boolean = tier == BudgetTier.FULL,
        val allowPlanarMirrors: Boolean = tier == BudgetTier.FULL,
        val localLightScale: Float = 1.0f,
        val allowProjectorPrefetch: Boolean = true,
        val weatherDropScale: Float = 1.0f,
        val weatherShelterCheckIntervalScale: Float = 1.0f,
        val allowOptionalPostFx: Boolean = tier != BudgetTier.CONSERVE,
        val allowDynamicIblRebuilds: Boolean = tier != BudgetTier.CONSERVE,
        val flexiStepDivisor: Int = when (tier) {
            BudgetTier.FULL -> SharedFlexiblePrimPolicy.FULL_STEP_DIVISOR
            BudgetTier.BALANCED -> SharedFlexiblePrimPolicy.BALANCED_STEP_DIVISOR
            BudgetTier.CONSERVE -> SharedFlexiblePrimPolicy.CONSERVE_STEP_DIVISOR
        },
        val allowSecondaryMaterialMaps: Boolean = tier != BudgetTier.CONSERVE,
        val secondaryMapDimensionDivisor: Int = if (tier == BudgetTier.CONSERVE) {
            RenderTierPolicy.CONSTRAINED_SECONDARY_MAP_DIMENSION_DIVISOR
        } else {
            RenderTierPolicy.STANDARD_SECONDARY_MAP_DIMENSION_DIVISOR
        },
        val secondaryMapMaxDimension: Int = if (tier == BudgetTier.CONSERVE) {
            RenderTierPolicy.CONSTRAINED_SECONDARY_MAP_MAX_DIMENSION
        } else {
            RenderTierPolicy.UNRESTRICTED_SECONDARY_MAP_MAX_DIMENSION
        },
        val drawnObjectsScale: Float = 1.0f,
        val avatarComplexityScale: Float = 1.0f,
        val crowdCapScale: Float = when (tier) {
            BudgetTier.FULL -> 1.0f
            BudgetTier.BALANCED -> 0.75f
            BudgetTier.CONSERVE -> 0.50f
        },
        val maxNonImpostorAvatarsCeiling: Int = if (tier == BudgetTier.CONSERVE) {
            RenderTierPolicy.CONSERVE_MAX_NON_IMPOSTOR_AVATARS
        } else {
            RenderTierPolicy.UNRESTRICTED_MAX_NON_IMPOSTOR_AVATARS
        },
        val maxActiveWorldAnimeshCeiling: Int = if (tier == BudgetTier.CONSERVE) {
            RenderTierPolicy.CONSERVE_MAX_ACTIVE_WORLD_ANIMESH
        } else {
            RenderTierPolicy.UNRESTRICTED_MAX_ACTIVE_WORLD_ANIMESH
        },
        val minWorldGeometryShareFloor: Float = if (tier == BudgetTier.CONSERVE) {
            RenderTierPolicy.CONSERVE_MIN_WORLD_GEOMETRY_SHARE
        } else {
            RenderTierPolicy.UNRESTRICTED_MIN_WORLD_GEOMETRY_SHARE
        },
        val exemptMaxAvatarComplexityCeiling: Int = if (tier == BudgetTier.CONSERVE) {
            RenderTierPolicy.CONSERVE_EXEMPT_MAX_AVATAR_COMPLEXITY
        } else {
            RenderTierPolicy.UNRESTRICTED_EXEMPT_MAX_AVATAR_COMPLEXITY
        },
        val maxMorphedRemoteAvatarsCeiling: Int = if (tier == BudgetTier.CONSERVE) {
            RenderTierPolicy.CONSERVE_MAX_MORPHED_REMOTE_AVATARS
        } else {
            RenderTierPolicy.UNRESTRICTED_MAX_MORPHED_REMOTE_AVATARS
        },
        val avatarMorphMaxDistanceCeilingMeters: Float = if (tier == BudgetTier.CONSERVE) {
            RenderTierPolicy.CONSERVE_AVATAR_MORPH_MAX_DISTANCE_METERS
        } else {
            RenderTierPolicy.UNRESTRICTED_AVATAR_MORPH_DISTANCE_METERS
        },
        val maxAvatarLodFactorCeiling: Float = if (tier == BudgetTier.CONSERVE) {
            RenderTierPolicy.CONSERVE_MAX_AVATAR_LOD_FACTOR
        } else {
            RenderTierPolicy.UNRESTRICTED_MAX_AVATAR_LOD_FACTOR
        },
        val maxAttachmentsPerAvatarCeiling: Int = if (tier == BudgetTier.CONSERVE) {
            RenderTierPolicy.CONSERVE_MAX_ATTACHMENTS_PER_AVATAR
        } else {
            RenderTierPolicy.UNRESTRICTED_MAX_ATTACHMENTS_PER_AVATAR
        },
        val degradationPriority: GovernorDegradationPriority = GovernorDegradationPriority.DEFAULT,
        val avatarLodScaleMultiplier: Float = lodScaleMultiplier,
        val avatarDrawDistanceScale: Float = drawDistanceScale,
        val safetyConserveActive: Boolean = false,
        val allowAvatarSecondaryMaterialMaps: Boolean = allowSecondaryMaterialMaps,
        val worldAnimeshCapScale: Float = when (tier) {
            BudgetTier.FULL -> 1.0f
            BudgetTier.BALANCED -> 0.75f
            BudgetTier.CONSERVE -> 0.50f
        },
    ) {
        /**
         * Combine this governor snapshot's budget tier with live Battery Saver, thermal throttling,
         * and GPU load step-down signals into the shared [FilamentPowerLoadPolicy].
         */
        fun toFilamentPowerLoadPolicy(
            batterySaverEnabled: Boolean = false,
            thermalThrottling: Boolean = false,
            gpuOverloaded: Boolean = false,
            thermalPreThrottle: Boolean = false,
        ): FilamentPowerLoadPolicy = FilamentRenderPolicy.resolvePowerLoadPolicy(
            batterySaverEnabled = batterySaverEnabled,
            gpuOverloaded = gpuOverloaded,
            thermalThrottling = thermalThrottling,
            conserveMode = tier == BudgetTier.CONSERVE,
            thermalPreThrottle = thermalPreThrottle,
        )
    }

    @Volatile
    private var activeDeviceTier: DeviceTier = deviceTier

    @Volatile
    private var activeDegradationPriority: GovernorDegradationPriority = degradationPriority

    @Volatile
    private var latestThermalPressure: ThermalPressure = ThermalPressure.NONE

    @Volatile
    private var latestBatterySaverEnabled: Boolean = false

    private val initialTier: BudgetTier
        get() = if (activeDeviceTier == DeviceTier.CONSTRAINED) {
            BudgetTier.BALANCED
        } else {
            BudgetTier.FULL
        }

    private var currentTier: BudgetTier = initialTier
    private var emaFrameMs: Float = 16.0f
    private var overloadedFrames: Int = 0
    private var healthyFrames: Int = 0

    @Volatile var currentSnapshot: BudgetSnapshot = snapshotFor(initialTier, 16.0f, 16.67f)
        private set

    fun reset() {
        val startTier = initialTier
        latestThermalPressure = ThermalPressure.NONE
        latestBatterySaverEnabled = false
        currentTier = startTier
        emaFrameMs = 16.0f
        overloadedFrames = 0
        healthyFrames = 0
        currentSnapshot = snapshotFor(startTier, 16.0f, 16.67f)
    }

    /**
     * Updates the active [DeviceTier] at runtime (e.g., after async weak/software GPU detection).
     * Clamps [currentTier] down to [BudgetTier.BALANCED] when transitioning to
     * [DeviceTier.CONSTRAINED] without relaxing [BudgetTier.CONSERVE]. Unchanged tiers are no-ops.
     */
    fun updateDeviceTier(tier: DeviceTier): BudgetSnapshot {
        if (tier == activeDeviceTier) return currentSnapshot
        activeDeviceTier = tier
        if (tier == DeviceTier.CONSTRAINED && currentTier.level < BudgetTier.BALANCED.level) {
            currentTier = BudgetTier.BALANCED
            healthyFrames = 0
        }
        val snap = snapshotFor(currentTier, emaFrameMs, currentSnapshot.targetFrameTimeMs)
        currentSnapshot = snap
        return snap
    }

    /**
     * Updates the active [GovernorDegradationPriority] at runtime and recomputes [currentSnapshot]
     * without changing [currentTier] or resetting EMA hysteresis state. Unchanged priorities are no-ops.
     */
    fun updateDegradationPriority(priority: GovernorDegradationPriority): BudgetSnapshot {
        if (priority == activeDegradationPriority) return currentSnapshot
        activeDegradationPriority = priority
        val snap = snapshotFor(currentTier, emaFrameMs, currentSnapshot.targetFrameTimeMs)
        currentSnapshot = snap
        return snap
    }

    /**
     * Record the latest measured frame interval (nanoseconds) against [targetFps] and return the
     * resolved [BudgetSnapshot] for the upcoming frame.
     */
    fun recordFrameTimeNanos(
        frameDurationNanos: Long,
        targetFps: Float,
        batterySaverEnabled: Boolean,
        thermalPressure: ThermalPressure = ThermalPressure.NONE,
        gpuOverloaded: Boolean = false,
        frameSkipped: Boolean = false,
    ): BudgetSnapshot {
        latestThermalPressure = thermalPressure
        latestBatterySaverEnabled = batterySaverEnabled
        val safeTargetFps = targetFps.coerceIn(24f, 144f)
        val targetMs = 1000f / safeTargetFps
        val severeStall = !frameSkipped && frameDurationNanos > MAX_FRAME_SAMPLE_NANOS
        if (!frameSkipped && frameDurationNanos > 0L) {
            val clampedDurationNanos = frameDurationNanos.coerceAtMost(MAX_FRAME_SAMPLE_NANOS)
            val sampleMs = clampedDurationNanos / 1_000_000f
            emaFrameMs = (emaFrameMs * (1f - EMA_ALPHA) + sampleMs * EMA_ALPHA)
                .coerceAtMost(MAX_FRAME_SAMPLE_MS)
        }

        if (batterySaverEnabled || thermalPressure == ThermalPressure.THROTTLING) {
            // In Battery Saver or active thermal throttling, force CONSERVE immediately.
            currentTier = BudgetTier.CONSERVE
            overloadedFrames = 0
            healthyFrames = 0
            val snap = snapshotFor(currentTier, emaFrameMs, targetMs)
            currentSnapshot = snap
            return snap
        }

        val maxAllowedTier = if (
            activeDeviceTier == DeviceTier.CONSTRAINED || thermalPressure == ThermalPressure.ELEVATED
        ) {
            BudgetTier.BALANCED
        } else {
            BudgetTier.FULL
        }

        if (currentTier.level < maxAllowedTier.level) {
            currentTier = maxAllowedTier
            healthyFrames = 0
        }

        // Non-skipped calls with non-positive duration (e.g., thermal-tier syncs) refresh tier
        // ceilings without counting as either a healthy or overloaded frame sample.
        if (!frameSkipped && frameDurationNanos <= 0L) {
            val snap = snapshotFor(currentTier, emaFrameMs, targetMs)
            currentSnapshot = snap
            return snap
        }

        val pressureThresholdMs = targetMs * PRESSURE_RATIO
        val relaxThresholdMs = targetMs * RELAX_RATIO
        val isOverloaded = frameSkipped || severeStall || emaFrameMs > pressureThresholdMs || gpuOverloaded
        val isHealthy = !frameSkipped && !severeStall && emaFrameMs < relaxThresholdMs && !gpuOverloaded

        if (isOverloaded) {
            overloadedFrames++
            healthyFrames = 0
            if (overloadedFrames >= stepDownThresholdFrames && currentTier != BudgetTier.CONSERVE) {
                currentTier = if (currentTier == BudgetTier.FULL) BudgetTier.BALANCED else BudgetTier.CONSERVE
                overloadedFrames = 0
            }
        } else if (isHealthy) {
            healthyFrames++
            overloadedFrames = 0
            if (healthyFrames >= stepUpThresholdFrames && currentTier.level > maxAllowedTier.level) {
                currentTier = if (currentTier == BudgetTier.CONSERVE) BudgetTier.BALANCED else BudgetTier.FULL
                healthyFrames = 0
            }
        } else {
            overloadedFrames = (overloadedFrames - 1).coerceAtLeast(0)
            healthyFrames = (healthyFrames - 1).coerceAtLeast(0)
        }

        val snap = snapshotFor(currentTier, emaFrameMs, targetMs)
        currentSnapshot = snap
        return snap
    }

    private fun snapshotFor(tier: BudgetTier, emaMs: Float, targetMs: Float): BudgetSnapshot = buildSnapshot(
        tier = tier,
        emaMs = emaMs,
        targetMs = targetMs,
        deviceTier = activeDeviceTier,
        thermalPressure = latestThermalPressure,
        batterySaverEnabled = latestBatterySaverEnabled,
        degradationPriority = activeDegradationPriority,
    )

    companion object {
        fun previewBudgetSnapshot(
            tier: BudgetTier,
            deviceTier: DeviceTier = DeviceTier.STANDARD,
            degradationPriority: GovernorDegradationPriority = GovernorDegradationPriority.DEFAULT,
            thermalPressure: ThermalPressure = ThermalPressure.NONE,
            emaMs: Float = 16.0f,
            targetMs: Float = 16.67f,
            batterySaverEnabled: Boolean = false,
        ): BudgetSnapshot = buildSnapshot(
            tier = tier,
            emaMs = emaMs,
            targetMs = targetMs,
            deviceTier = deviceTier,
            thermalPressure = thermalPressure,
            batterySaverEnabled = batterySaverEnabled,
            degradationPriority = degradationPriority,
        )

        private fun buildSnapshot(
            tier: BudgetTier,
            emaMs: Float,
            targetMs: Float,
            deviceTier: DeviceTier,
            thermalPressure: ThermalPressure,
            batterySaverEnabled: Boolean,
            degradationPriority: GovernorDegradationPriority,
        ): BudgetSnapshot = when (tier) {
            BudgetTier.FULL -> BudgetSnapshot(
                tier = tier,
                emaFrameTimeMs = emaMs,
                targetFrameTimeMs = targetMs,
                uploadTimeBudgetNs = 4_000_000L,
                maxUploadsPerFrame = 8,
                maxPreloadUploadsPerFrame = 4,
                maxUploadBytesPerFrame = 4L * 1024L * 1024L,
                maxCreatePerSync = 28,
                lodScaleMultiplier = 1.0f,
                avatarLodScaleMultiplier = 1.0f,
                maxParticles = 1536,
                particleStepDivisor = 1,
                distantDiscardBoost = 0,
                preferCompactOpaqueRgb565 = false,
                predictivePreloadsAllowed = true,
                dynamicResMaxScale = 1.0f,
                dynamicResMinScale = 0.70f,
                drawDistanceScale = 1.0f,
                avatarDrawDistanceScale = 1.0f,
                sunCascadeReduction = 0,
                allowSpotShadows = true,
                allowWaterRefraction = true,
                allowLocalProbeCapture = true,
                allowPlanarMirrors = true,
                localLightScale = 1.0f,
                allowProjectorPrefetch = true,
                weatherDropScale = 1.0f,
                weatherShelterCheckIntervalScale = 1.0f,
                allowOptionalPostFx = true,
                allowDynamicIblRebuilds = true,
                flexiStepDivisor = SharedFlexiblePrimPolicy.FULL_STEP_DIVISOR,
                allowSecondaryMaterialMaps = true,
                allowAvatarSecondaryMaterialMaps = true,
                safetyConserveActive = false,
                secondaryMapDimensionDivisor = RenderTierPolicy.STANDARD_SECONDARY_MAP_DIMENSION_DIVISOR,
                secondaryMapMaxDimension = RenderTierPolicy.UNRESTRICTED_SECONDARY_MAP_MAX_DIMENSION,
                drawnObjectsScale = 1.0f,
                avatarComplexityScale = 1.0f,
                crowdCapScale = 1.0f,
                worldAnimeshCapScale = 1.0f,
                maxNonImpostorAvatarsCeiling = RenderTierPolicy.UNRESTRICTED_MAX_NON_IMPOSTOR_AVATARS,
                maxActiveWorldAnimeshCeiling = RenderTierPolicy.UNRESTRICTED_MAX_ACTIVE_WORLD_ANIMESH,
                minWorldGeometryShareFloor = RenderTierPolicy.UNRESTRICTED_MIN_WORLD_GEOMETRY_SHARE,
                degradationPriority = degradationPriority,
            )

            BudgetTier.BALANCED -> {
                val allowPredictivePreloads =
                    deviceTier != DeviceTier.CONSTRAINED && thermalPressure == ThermalPressure.NONE
                val useProtectWorldBalancedCeilings =
                    degradationPriority == GovernorDegradationPriority.PROTECT_WORLD &&
                        deviceTier != DeviceTier.CONSTRAINED &&
                        thermalPressure == ThermalPressure.NONE
                val drawDistanceScale = when (degradationPriority) {
                    GovernorDegradationPriority.BALANCED -> 0.80f
                    GovernorDegradationPriority.PROTECT_AVATARS -> 0.65f
                    GovernorDegradationPriority.PROTECT_WORLD -> 0.90f
                }
                val avatarDrawDistanceScale = when (degradationPriority) {
                    GovernorDegradationPriority.BALANCED -> 0.80f
                    GovernorDegradationPriority.PROTECT_AVATARS -> 1.0f
                    GovernorDegradationPriority.PROTECT_WORLD -> 0.65f
                }
                val drawnObjectsScale = when (degradationPriority) {
                    GovernorDegradationPriority.BALANCED -> 0.75f
                    GovernorDegradationPriority.PROTECT_AVATARS -> 0.60f
                    GovernorDegradationPriority.PROTECT_WORLD -> 0.85f
                }
                val lodScaleMultiplier = when (degradationPriority) {
                    GovernorDegradationPriority.BALANCED -> 0.84f
                    GovernorDegradationPriority.PROTECT_AVATARS -> 0.72f
                    GovernorDegradationPriority.PROTECT_WORLD -> 0.92f
                }
                val avatarLodScaleMultiplier = when (degradationPriority) {
                    GovernorDegradationPriority.BALANCED -> 0.84f
                    GovernorDegradationPriority.PROTECT_AVATARS -> 1.0f
                    GovernorDegradationPriority.PROTECT_WORLD -> 0.72f
                }
                val avatarComplexityScale = when (degradationPriority) {
                    GovernorDegradationPriority.BALANCED -> 0.75f
                    GovernorDegradationPriority.PROTECT_AVATARS -> 1.0f
                    GovernorDegradationPriority.PROTECT_WORLD -> 0.60f
                }
                val crowdCapScale = when (degradationPriority) {
                    GovernorDegradationPriority.BALANCED -> 0.75f
                    GovernorDegradationPriority.PROTECT_AVATARS -> 1.0f
                    GovernorDegradationPriority.PROTECT_WORLD -> 0.60f
                }
                val worldAnimeshCapScale = when (degradationPriority) {
                    GovernorDegradationPriority.BALANCED -> 0.75f
                    GovernorDegradationPriority.PROTECT_AVATARS -> 0.60f
                    GovernorDegradationPriority.PROTECT_WORLD -> 1.0f
                }
                BudgetSnapshot(
                    tier = tier,
                    emaFrameTimeMs = emaMs,
                    targetFrameTimeMs = targetMs,
                    uploadTimeBudgetNs = 1_800_000L,
                    maxUploadsPerFrame = 4,
                    maxPreloadUploadsPerFrame = if (allowPredictivePreloads) 2 else 0,
                    maxUploadBytesPerFrame = 2L * 1024L * 1024L,
                    maxCreatePerSync = 14,
                    lodScaleMultiplier = lodScaleMultiplier,
                    avatarLodScaleMultiplier = avatarLodScaleMultiplier,
                    maxParticles = if (useProtectWorldBalancedCeilings) 1152 else 768,
                    particleStepDivisor = 2,
                    distantDiscardBoost = 1,
                    preferCompactOpaqueRgb565 = deviceTier == DeviceTier.CONSTRAINED,
                    predictivePreloadsAllowed = allowPredictivePreloads,
                    dynamicResMaxScale = 0.90f,
                    dynamicResMinScale = 0.60f,
                    drawDistanceScale = drawDistanceScale,
                    avatarDrawDistanceScale = avatarDrawDistanceScale,
                    sunCascadeReduction = if (useProtectWorldBalancedCeilings) 0 else 1,
                    allowSpotShadows = false,
                    allowWaterRefraction = useProtectWorldBalancedCeilings,
                    allowLocalProbeCapture = false,
                    allowPlanarMirrors = false,
                    localLightScale = if (useProtectWorldBalancedCeilings) 0.75f else 0.5f,
                    allowProjectorPrefetch = true,
                    weatherDropScale = 0.5f,
                    weatherShelterCheckIntervalScale = 2.0f,
                    allowOptionalPostFx = true,
                    allowDynamicIblRebuilds = true,
                    flexiStepDivisor = SharedFlexiblePrimPolicy.BALANCED_STEP_DIVISOR,
                    allowSecondaryMaterialMaps = true,
                    allowAvatarSecondaryMaterialMaps = true,
                    safetyConserveActive = false,
                    secondaryMapDimensionDivisor = RenderTierPolicy.STANDARD_SECONDARY_MAP_DIMENSION_DIVISOR,
                    secondaryMapMaxDimension = RenderTierPolicy.UNRESTRICTED_SECONDARY_MAP_MAX_DIMENSION,
                    drawnObjectsScale = drawnObjectsScale,
                    avatarComplexityScale = avatarComplexityScale,
                    crowdCapScale = crowdCapScale,
                    worldAnimeshCapScale = worldAnimeshCapScale,
                    maxNonImpostorAvatarsCeiling = RenderTierPolicy.UNRESTRICTED_MAX_NON_IMPOSTOR_AVATARS,
                    maxActiveWorldAnimeshCeiling = RenderTierPolicy.UNRESTRICTED_MAX_ACTIVE_WORLD_ANIMESH,
                    minWorldGeometryShareFloor = RenderTierPolicy.UNRESTRICTED_MIN_WORLD_GEOMETRY_SHARE,
                    degradationPriority = degradationPriority,
                )
            }

            BudgetTier.CONSERVE -> {
                val safetyConserveActive =
                    batterySaverEnabled || thermalPressure == ThermalPressure.THROTTLING
                val useProtectAvatarsConserveCeilings =
                    degradationPriority == GovernorDegradationPriority.PROTECT_AVATARS &&
                        !safetyConserveActive &&
                        deviceTier != DeviceTier.CONSTRAINED
                val useProtectWorldConserveCeilings =
                    degradationPriority == GovernorDegradationPriority.PROTECT_WORLD &&
                        !safetyConserveActive &&
                        deviceTier != DeviceTier.CONSTRAINED
                val drawDistanceScale = when (degradationPriority) {
                    GovernorDegradationPriority.BALANCED -> 0.60f
                    GovernorDegradationPriority.PROTECT_AVATARS -> 0.48f
                    GovernorDegradationPriority.PROTECT_WORLD -> 0.70f
                }
                val avatarDrawDistanceScale = when (degradationPriority) {
                    GovernorDegradationPriority.BALANCED -> 0.60f
                    GovernorDegradationPriority.PROTECT_AVATARS -> 0.85f
                    GovernorDegradationPriority.PROTECT_WORLD -> 0.48f
                }
                val drawnObjectsScale = when (degradationPriority) {
                    GovernorDegradationPriority.BALANCED -> 0.50f
                    GovernorDegradationPriority.PROTECT_AVATARS -> 0.42f
                    GovernorDegradationPriority.PROTECT_WORLD -> 0.60f
                }
                val lodScaleMultiplier = when (degradationPriority) {
                    GovernorDegradationPriority.BALANCED -> 0.68f
                    GovernorDegradationPriority.PROTECT_AVATARS -> 0.58f
                    GovernorDegradationPriority.PROTECT_WORLD -> 0.76f
                }
                val avatarLodScaleMultiplier = when (degradationPriority) {
                    GovernorDegradationPriority.BALANCED -> 0.68f
                    GovernorDegradationPriority.PROTECT_AVATARS -> 0.85f
                    GovernorDegradationPriority.PROTECT_WORLD -> 0.58f
                }
                val avatarComplexityScale = when (degradationPriority) {
                    GovernorDegradationPriority.BALANCED -> 0.50f
                    GovernorDegradationPriority.PROTECT_AVATARS -> 0.70f
                    GovernorDegradationPriority.PROTECT_WORLD -> 0.40f
                }
                val crowdCapScale = when (degradationPriority) {
                    GovernorDegradationPriority.BALANCED -> 0.50f
                    GovernorDegradationPriority.PROTECT_AVATARS -> 0.75f
                    GovernorDegradationPriority.PROTECT_WORLD -> 0.40f
                }
                val worldAnimeshCapScale = when (degradationPriority) {
                    GovernorDegradationPriority.BALANCED -> 0.50f
                    GovernorDegradationPriority.PROTECT_AVATARS -> 0.40f
                    GovernorDegradationPriority.PROTECT_WORLD -> 0.75f
                }
                val minWorldGeometryShareFloor = when {
                    degradationPriority == GovernorDegradationPriority.PROTECT_AVATARS ->
                        RenderTierPolicy.PROTECT_AVATARS_MIN_WORLD_GEOMETRY_SHARE

                    useProtectWorldConserveCeilings ->
                        RenderTierPolicy.PROTECT_WORLD_MIN_WORLD_GEOMETRY_SHARE

                    else -> RenderTierPolicy.CONSERVE_MIN_WORLD_GEOMETRY_SHARE
                }
                val maxNonImpostorAvatarsCeiling = if (useProtectAvatarsConserveCeilings) {
                    RenderTierPolicy.PROTECT_AVATARS_CONSERVE_MAX_NON_IMPOSTOR_AVATARS
                } else {
                    RenderTierPolicy.CONSERVE_MAX_NON_IMPOSTOR_AVATARS
                }
                val maxActiveWorldAnimeshCeiling = if (useProtectWorldConserveCeilings) {
                    RenderTierPolicy.PROTECT_WORLD_CONSERVE_MAX_ACTIVE_WORLD_ANIMESH
                } else {
                    RenderTierPolicy.CONSERVE_MAX_ACTIVE_WORLD_ANIMESH
                }
                val exemptMaxAvatarComplexityCeiling = if (useProtectAvatarsConserveCeilings) {
                    RenderTierPolicy.PROTECT_AVATARS_CONSERVE_EXEMPT_MAX_AVATAR_COMPLEXITY
                } else {
                    RenderTierPolicy.CONSERVE_EXEMPT_MAX_AVATAR_COMPLEXITY
                }
                val maxMorphedRemoteAvatarsCeiling = if (useProtectAvatarsConserveCeilings) {
                    RenderTierPolicy.PROTECT_AVATARS_CONSERVE_MAX_MORPHED_REMOTE_AVATARS
                } else {
                    RenderTierPolicy.CONSERVE_MAX_MORPHED_REMOTE_AVATARS
                }
                val avatarMorphMaxDistanceCeilingMeters = if (useProtectAvatarsConserveCeilings) {
                    RenderTierPolicy.PROTECT_AVATARS_CONSERVE_AVATAR_MORPH_MAX_DISTANCE_METERS
                } else {
                    RenderTierPolicy.CONSERVE_AVATAR_MORPH_MAX_DISTANCE_METERS
                }
                val maxAvatarLodFactorCeiling = if (useProtectAvatarsConserveCeilings) {
                    RenderTierPolicy.PROTECT_AVATARS_CONSERVE_MAX_AVATAR_LOD_FACTOR
                } else {
                    RenderTierPolicy.CONSERVE_MAX_AVATAR_LOD_FACTOR
                }
                val maxAttachmentsPerAvatarCeiling = if (useProtectAvatarsConserveCeilings) {
                    RenderTierPolicy.PROTECT_AVATARS_CONSERVE_MAX_ATTACHMENTS_PER_AVATAR
                } else {
                    RenderTierPolicy.CONSERVE_MAX_ATTACHMENTS_PER_AVATAR
                }
                BudgetSnapshot(
                    tier = tier,
                    emaFrameTimeMs = emaMs,
                    targetFrameTimeMs = targetMs,
                    uploadTimeBudgetNs = 900_000L,
                    maxUploadsPerFrame = 2,
                    maxPreloadUploadsPerFrame = 0,
                    maxUploadBytesPerFrame = 1L * 1024L * 1024L,
                    maxCreatePerSync = 8,
                    lodScaleMultiplier = lodScaleMultiplier,
                    avatarLodScaleMultiplier = avatarLodScaleMultiplier,
                    maxParticles = if (useProtectWorldConserveCeilings) 768 else 384,
                    particleStepDivisor = if (useProtectWorldConserveCeilings) 2 else 3,
                    distantDiscardBoost = 2,
                    preferCompactOpaqueRgb565 = true,
                    predictivePreloadsAllowed = false,
                    dynamicResMaxScale = 0.72f,
                    dynamicResMinScale = 0.50f,
                    drawDistanceScale = drawDistanceScale,
                    avatarDrawDistanceScale = avatarDrawDistanceScale,
                    sunCascadeReduction = if (useProtectWorldConserveCeilings) 1 else 2,
                    allowSpotShadows = false,
                    allowWaterRefraction = false,
                    allowLocalProbeCapture = false,
                    allowPlanarMirrors = false,
                    localLightScale = if (useProtectWorldConserveCeilings) 0.50f else 0.25f,
                    allowProjectorPrefetch = false,
                    weatherDropScale = 0.0f,
                    weatherShelterCheckIntervalScale = 4.0f,
                    allowOptionalPostFx = false,
                    allowDynamicIblRebuilds = false,
                    flexiStepDivisor = SharedFlexiblePrimPolicy.CONSERVE_STEP_DIVISOR,
                    allowSecondaryMaterialMaps = useProtectWorldConserveCeilings,
                    allowAvatarSecondaryMaterialMaps = useProtectAvatarsConserveCeilings,
                    safetyConserveActive = safetyConserveActive,
                    secondaryMapDimensionDivisor = RenderTierPolicy.CONSTRAINED_SECONDARY_MAP_DIMENSION_DIVISOR,
                    secondaryMapMaxDimension = RenderTierPolicy.CONSTRAINED_SECONDARY_MAP_MAX_DIMENSION,
                    drawnObjectsScale = drawnObjectsScale,
                    avatarComplexityScale = avatarComplexityScale,
                    crowdCapScale = crowdCapScale,
                    worldAnimeshCapScale = worldAnimeshCapScale,
                    maxNonImpostorAvatarsCeiling = maxNonImpostorAvatarsCeiling,
                    maxActiveWorldAnimeshCeiling = maxActiveWorldAnimeshCeiling,
                    minWorldGeometryShareFloor = minWorldGeometryShareFloor,
                    exemptMaxAvatarComplexityCeiling = exemptMaxAvatarComplexityCeiling,
                    maxMorphedRemoteAvatarsCeiling = maxMorphedRemoteAvatarsCeiling,
                    avatarMorphMaxDistanceCeilingMeters = avatarMorphMaxDistanceCeilingMeters,
                    maxAvatarLodFactorCeiling = maxAvatarLodFactorCeiling,
                    maxAttachmentsPerAvatarCeiling = maxAttachmentsPerAvatarCeiling,
                    degradationPriority = degradationPriority,
                )
            }
        }
        const val EMA_ALPHA = 0.14f
        const val PRESSURE_RATIO = 1.08f
        const val RELAX_RATIO = 0.78f
        const val DEFAULT_STEP_DOWN_FRAMES = 10
        const val DEFAULT_STEP_UP_FRAMES = 45
        const val MAX_FRAME_SAMPLE_NANOS = 250_000_000L
        const val MAX_FRAME_SAMPLE_MS = 250f
        private const val INTEGER_DIVISOR_EPSILON = 0.05f

        /**
         * Returns the maximum healthy presented-frame interval (nanoseconds) before flagging a
         * missed V-Sync deadline.
         *
         * When [targetFps] is an integer divisor of [displayRefreshHz] (or [displayRefreshHz] is
         * unspecified / at or below [targetFps]), returns `targetIntervalNanos +
         * FRAME_PACING_TOLERANCE_NS`. For non-divisor caps (such as 24 FPS or 45 FPS on a 60 Hz
         * panel), expands the threshold to `ceil(displayRefreshHz / targetFps)` display refresh
         * periods plus [AdaptiveVSyncController.FRAME_PACING_TOLERANCE_NS] so healthy Choreographer
         * pulldown beats (e.g., 33.3 ms / 50.0 ms at 24 FPS on 60 Hz) do not trigger false misses.
         */
        fun presentedDeadlineThresholdNanos(
            targetFps: Float,
            displayRefreshHz: Float = 0f,
        ): Long {
            val safeTargetFps = targetFps.coerceIn(24f, 144f)
            val targetIntervalNanos = (1_000_000_000.0 / safeTargetFps).toLong()
            val toleranceNanos = AdaptiveVSyncController.FRAME_PACING_TOLERANCE_NS
            if (!displayRefreshHz.isFinite() || displayRefreshHz <= 0f) {
                return targetIntervalNanos + toleranceNanos
            }
            val safeRefreshHz = AdaptiveVSyncController.sanitizeRefreshHz(displayRefreshHz)
            if (safeRefreshHz <= safeTargetFps + 0.5f) {
                return targetIntervalNanos + toleranceNanos
            }
            val ratio = safeRefreshHz / safeTargetFps
            val nearestDivisor = ratio.roundToInt()
            if (abs(ratio - nearestDivisor) <= INTEGER_DIVISOR_EPSILON) {
                return targetIntervalNanos + toleranceNanos
            }
            val maxPulldownVsyncs = ceil(ratio.toDouble()).toLong().coerceAtLeast(1L)
            val maxPulldownIntervalNanos = (maxPulldownVsyncs * 1_000_000_000.0 / safeRefreshHz).toLong()
            return maxOf(targetIntervalNanos, maxPulldownIntervalNanos) + toleranceNanos
        }

        /** Sentinel indicating hardware GPU execution time was not measured for this frame. */
        const val UNMEASURED_GPU_EXECUTION_NANOS: Long = -1L

        /**
         * Healthy-frame ceiling multiplier applied to V-Sync-compensated Filament completion
         * timing. Sits just above [PRESSURE_RATIO] (1.08x) so sustained GPU-bound scenes can step
         * down [AdaptiveFrameGovernor] before presented intervals miss deadlines while bounding
         * single-frame V-Sync presentation jitter on healthy frames.
         */
        const val COMPENSATED_GPU_HEALTHY_CEILING_RATIO = 1.12f

        /**
         * Subtracts known V-Sync presentation sleep (`(swapInterval - 1) * displayPeriodNanos`)
         * from a hardware Filament swapchain completion duration without allocating, and
         * optionally clamps healthy-frame estimates to
         * `targetIntervalNanos * COMPENSATED_GPU_HEALTHY_CEILING_RATIO`.
         */
        internal fun compensatedHardwareGpuDurationNanos(
            gpuExecutionNanos: Long,
            targetFps: Float,
            displayRefreshHz: Float,
            swapInterval: Int,
            clampForHealthyFrame: Boolean,
        ): Long {
            if (gpuExecutionNanos <= 0L) return 0L
            val safeTargetFps = targetFps.coerceIn(24f, 144f)
            val safeRefreshHz = if (displayRefreshHz.isFinite() && displayRefreshHz > 0f) {
                AdaptiveVSyncController.sanitizeRefreshHz(displayRefreshHz)
            } else {
                safeTargetFps
            }
            val displayPeriodNanos = (1_000_000_000.0 / safeRefreshHz).toLong()
            val vsyncSleepNanos = if (swapInterval > 1) (swapInterval - 1L) * displayPeriodNanos else 0L
            val compensatedNanos = (gpuExecutionNanos - vsyncSleepNanos).coerceAtLeast(0L)
            if (!clampForHealthyFrame) return compensatedNanos
            val targetIntervalNanos = (1_000_000_000.0 / safeTargetFps).toLong()
            val healthyCeilingNanos = (targetIntervalNanos.toDouble() * COMPENSATED_GPU_HEALTHY_CEILING_RATIO).toLong()
            return compensatedNanos.coerceAtMost(healthyCeilingNanos)
        }

        /**
         * Combines main-thread CPU [workNanos], blocking swap-buffer wait [swapWaitNanos] (gated by
         * [swapInterval] `<= 1`), asynchronous pipelined GPU execution [gpuExecutionNanos], and the
         * wall-clock [presentedIntervalNanos] between consecutive accepted frames.
         *
         * When [gpuTimingMode] is [GpuTimingMode.ACTIVE_GPU_EXECUTION] (e.g. GLES
         * `GL_EXT_disjoint_timer_query`), asynchronous [gpuExecutionNanos] is combined via
         * `maxOf(safeWork + countedSwapWait, safeGpuExecution)` rather than summed serially with
         * CPU work. When [gpuTimingMode] is [GpuTimingMode.COMPENSATED_SWAP_COMPLETION] (hardware
         * Filament swapchain completion callbacks) and [isSoftwareGlRenderer] is `false`, V-Sync
         * sleep (`(swapInterval - 1) * displayPeriodNanos`) is subtracted and healthy-frame
         * estimates are clamped via [compensatedHardwareGpuDurationNanos] before combining into
         * `measuredWorkNanos` so GPU-bound scenes can step down smoothly without V-Sync jitter
         * blocking recovery. When [gpuTimingMode] is [GpuTimingMode.SWAP_COMPLETION_WALL_TIME]
         * (e.g. software-GLES swap-phase wall fallback or disabled native callbacks),
         * [gpuExecutionNanos] is excluded from `measuredWorkNanos`; real missed V-Sync deadlines
         * still drive governor step-down via [presentedIntervalNanos] >
         * [presentedDeadlineThresholdNanos].
         *
         * When [isSoftwareGlRenderer] is `true`, blocking software swap wait ([excludedSwapWaitNanos],
         * defaulting to [swapWaitNanos]) is subtracted from [presentedIntervalNanos] (clamped at `0L`)
         * before comparing against [presentedDeadlineThresholdNanos] so synchronous software
         * `eglSwapBuffers` latency does not pin the governor in a reduced tier while genuine CPU or
         * scheduling stalls remain detectable.
         */
        fun effectiveFrameDurationNanos(
            workNanos: Long,
            presentedIntervalNanos: Long,
            targetFps: Float,
            gpuWaitNanos: Long = 0L,
            displayRefreshHz: Float = 0f,
            swapInterval: Int = 1,
            gpuExecutionNanos: Long = UNMEASURED_GPU_EXECUTION_NANOS,
            swapWaitNanos: Long = gpuWaitNanos,
            isSoftwareGlRenderer: Boolean = false,
            excludedSwapWaitNanos: Long = swapWaitNanos,
            gpuTimingMode: GpuTimingMode = GpuTimingMode.ACTIVE_GPU_EXECUTION,
        ): Long {
            val safeWork = workNanos.coerceAtLeast(0L)
            val countedSwapWait = if (!isSoftwareGlRenderer && swapInterval <= 1) swapWaitNanos.coerceAtLeast(0L) else 0L
            val safeGpuExecution = when {
                gpuExecutionNanos <= 0L -> 0L

                gpuTimingMode == GpuTimingMode.ACTIVE_GPU_EXECUTION -> gpuExecutionNanos

                gpuTimingMode == GpuTimingMode.COMPENSATED_SWAP_COMPLETION && !isSoftwareGlRenderer ->
                    compensatedHardwareGpuDurationNanos(
                        gpuExecutionNanos = gpuExecutionNanos,
                        targetFps = targetFps,
                        displayRefreshHz = displayRefreshHz,
                        swapInterval = swapInterval,
                        clampForHealthyFrame = true,
                    )

                else -> 0L
            }
            val measuredWorkNanos = maxOf(safeWork + countedSwapWait, safeGpuExecution)
            if (presentedIntervalNanos <= 0L) return measuredWorkNanos
            val effectivePresentedIntervalNanos = if (isSoftwareGlRenderer) {
                (presentedIntervalNanos - excludedSwapWaitNanos.coerceAtLeast(0L)).coerceAtLeast(0L)
            } else {
                presentedIntervalNanos
            }
            val deadlineThresholdNanos = presentedDeadlineThresholdNanos(
                targetFps = targetFps,
                displayRefreshHz = displayRefreshHz,
            )
            return if (effectivePresentedIntervalNanos > deadlineThresholdNanos) {
                maxOf(measuredWorkNanos, effectivePresentedIntervalNanos)
            } else {
                measuredWorkNanos
            }
        }
    }
}

/**
 * Semantic classification for GPU duration samples passed to [AdaptiveFrameGovernor] and
 * [SharedFramePacingCoordinator].
 *
 * - [ACTIVE_GPU_EXECUTION]: Active GPU execution time measured by hardware timer queries (e.g.
 *   OpenGL ES `GL_EXT_disjoint_timer_query` `GL_TIME_ELAPSED_EXT`), excluding command-queue and
 *   V-Sync presentation wait.
 * - [COMPENSATED_SWAP_COMPLETION]: Hardware Filament swapchain completion latency paired with
 *   backend scheduling/submission timestamps; V-Sync sleep (`(swapInterval - 1) * displayPeriod`)
 *   is subtracted and healthy-frame estimates are clamped before feeding ADPF and the governor
 *   without triggering false `deadlineMissed` events.
 * - [SWAP_COMPLETION_WALL_TIME]: Uncompensated end-to-end wall-clock latency from CPU frame
 *   submission to swapchain completion (e.g. software-GLES swap-phase wall fallback or when native
 *   completion callbacks are disabled), which is preserved for telemetry only.
 */
enum class GpuTimingMode {
    ACTIVE_GPU_EXECUTION,
    COMPENSATED_SWAP_COMPLETION,
    SWAP_COMPLETION_WALL_TIME,
}

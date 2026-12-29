package app.linkpoint.core.scene

import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.ParcelInfo
import java.util.UUID
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Parametric generation mode supported by [ProceduralArraySolver]. */
enum class ProceduralArrayMode {
    LINEAR,
    GRID,
    RADIAL,
    SPIRAL_STAIRCASE,
    ARCH,
}

/** Source prim mode for procedural array generation. */
enum class ProceduralArraySourceMode {
    SELECTED_PRIM,
    PRESET,
}

/**
 * Deterministic parameter set for [ProceduralArraySolver.solve].
 *
 * All angular values are in degrees and distances in meters.
 */
data class ProceduralArrayConfig(
    val mode: ProceduralArrayMode = ProceduralArrayMode.RADIAL,
    val count: Int = 12,
    val linearStep: Vec3 = Vec3(1.5f, 0f, 0f),
    val linearRotationStepDeg: Vec3 = Vec3.ZERO,
    val gridColumns: Int = 4,
    val gridRows: Int = 4,
    val gridSpacingX: Float = 1.5f,
    val gridSpacingY: Float = 1.5f,
    val radius: Float = 6f,
    val arcAngleDeg: Float = 360f,
    val faceCenter: Boolean = true,
    val spiralStepRise: Float = 0.25f,
    val spiralStepAngleDeg: Float = 22.5f,
    val autoLink: Boolean = true,
)

/** Computed world-space transform for a single generated array instance. */
data class ProceduralArrayInstance(
    val index: Int,
    val position: Vec3,
    val rotation: Quat,
    val scale: Vec3,
)

/** Complete output of [ProceduralArraySolver.solve]. */
data class ProceduralArraySolution(
    val mode: ProceduralArrayMode,
    val instances: List<ProceduralArrayInstance>,
    val maxSpanMeters: Float,
    val guideCenter: Vec3? = null,
) {
    val primCount: Int
        get() = instances.size
}

/**
 * Render-only transient ghost preview payload pushed to Filament and GLES viewports.
 * Emits zero network packets and mutates zero [SceneStore] objects.
 */
data class ProceduralArrayGhostPreview(
    val params: PrimParams,
    val instances: List<ProceduralArrayInstance>,
    val guideCenter: Vec3? = null,
)

/** Hard blockers that prevent executing a procedural array generation batch. */
sealed interface ProceduralArrayPreflightBlocker {
    data object NotConnected : ProceduralArrayPreflightBlocker
    data object RlvaRezRestricted : ProceduralArrayPreflightBlocker
    data object SourceObjectLockedOrNoModify : ProceduralArrayPreflightBlocker
    data object EmptyArray : ProceduralArrayPreflightBlocker
    data object ParcelCreateDenied : ProceduralArrayPreflightBlocker
    data class InsufficientParcelCapacity(
        val required: Int,
        val available: Int,
    ) : ProceduralArrayPreflightBlocker
    data class LinksetPrimLimitExceeded(
        val primCount: Int,
        val maxPrims: Int = LinksetRules.MAX_LINKSET_PRIMS,
    ) : ProceduralArrayPreflightBlocker
}

/** Non-blocking warnings surfaced in the Build Studio preflight badge. */
sealed interface ProceduralArrayPreflightWarning {
    data class LinkDistanceExceeded(
        val maxSpanMeters: Float,
        val maxAllowedMeters: Float = LinksetRules.MAX_LINK_DISTANCE_METERS,
    ) : ProceduralArrayPreflightWarning
}

/** Preflight evaluation outcome for a [ProceduralArraySolution]. */
data class ProceduralArrayPreflightResult(
    val primCount: Int,
    val maxSpanMeters: Float,
    val remainingParcelPrims: Int?,
    val autoLinkRequested: Boolean,
    val effectiveAutoLink: Boolean,
    val blockers: List<ProceduralArrayPreflightBlocker>,
    val warnings: List<ProceduralArrayPreflightWarning>,
) {
    val canGenerate: Boolean
        get() = blockers.isEmpty()

    val exceedsLinkDistance: Boolean
        get() = warnings.any { it is ProceduralArrayPreflightWarning.LinkDistanceExceeded }
}

/**
 * Pure-Kotlin procedural array and arch transform solver shared across live and offline
 * Build Studio tabs, ghost preview renderers, and unit tests.
 */
object ProceduralArraySolver {
    const val MAX_ARRAY_PRIMS: Int = 512
    const val MAX_GRID_DIMENSION: Int = 32
    private const val FULL_RING_EPSILON_DEG: Float = 1e-3f
    private const val DEG_TO_RAD: Double = PI / 180.0

    /**
     * Computes deterministic world-space positions, rotations, and scales for [config] anchored
     * at [origin], [baseRotation], and [baseScale], clamped to Second Life region bounds.
     */
    fun solve(
        origin: Vec3,
        baseRotation: Quat = Quat.IDENTITY,
        baseScale: Vec3 = Vec3(0.5f, 0.5f, 0.5f),
        config: ProceduralArrayConfig,
        regionSizeX: Float = PrimAlignSolver.DEFAULT_REGION_SIZE_X,
        regionSizeY: Float = PrimAlignSolver.DEFAULT_REGION_SIZE_Y,
        maxRegionZ: Float = PrimAlignSolver.DEFAULT_MAX_REGION_Z,
    ): ProceduralArraySolution {
        val safeOrigin = sanitizeVec3(origin)
        val safeRot = baseRotation.normalized()
        val safeScale = sanitizeScale(baseScale)

        val instances = when (config.mode) {
            ProceduralArrayMode.LINEAR -> solveLinear(
                origin = safeOrigin,
                baseRotation = safeRot,
                baseScale = safeScale,
                config = config,
                regionSizeX = regionSizeX,
                regionSizeY = regionSizeY,
                maxRegionZ = maxRegionZ,
            )

            ProceduralArrayMode.GRID -> solveGrid(
                origin = safeOrigin,
                baseRotation = safeRot,
                baseScale = safeScale,
                config = config,
                regionSizeX = regionSizeX,
                regionSizeY = regionSizeY,
                maxRegionZ = maxRegionZ,
            )

            ProceduralArrayMode.RADIAL -> solveRadial(
                origin = safeOrigin,
                baseRotation = safeRot,
                baseScale = safeScale,
                config = config,
                regionSizeX = regionSizeX,
                regionSizeY = regionSizeY,
                maxRegionZ = maxRegionZ,
            )

            ProceduralArrayMode.SPIRAL_STAIRCASE -> solveSpiralStaircase(
                origin = safeOrigin,
                baseRotation = safeRot,
                baseScale = safeScale,
                config = config,
                regionSizeX = regionSizeX,
                regionSizeY = regionSizeY,
                maxRegionZ = maxRegionZ,
            )

            ProceduralArrayMode.ARCH -> solveArch(
                origin = safeOrigin,
                baseRotation = safeRot,
                baseScale = safeScale,
                config = config,
                regionSizeX = regionSizeX,
                regionSizeY = regionSizeY,
                maxRegionZ = maxRegionZ,
            )
        }

        val maxSpan = LinksetRules.maxLinkDistanceMeters(instances.map { it.position })
        val guideCenter = when (config.mode) {
            ProceduralArrayMode.RADIAL,
            ProceduralArrayMode.SPIRAL_STAIRCASE,
            ProceduralArrayMode.ARCH,
            -> clampRegionPosition(safeOrigin, regionSizeX, regionSizeY, maxRegionZ)

            ProceduralArrayMode.LINEAR,
            ProceduralArrayMode.GRID,
            -> null
        }
        return ProceduralArraySolution(
            mode = config.mode,
            instances = instances,
            maxSpanMeters = maxSpan,
            guideCenter = guideCenter,
        )
    }

    /**
     * Evaluates preflight validity for [solution] against connection state, RLVa rez permissions,
     * source object permissions, live parcel capacity, and [LinksetRules].
     */
    fun evaluatePreflight(
        solution: ProceduralArraySolution,
        autoLink: Boolean,
        isLiveSession: Boolean,
        isConnected: Boolean,
        rlvaAllowsRez: Boolean = true,
        sourceObjectModifiable: Boolean = true,
        parcel: ParcelInfo? = null,
        selfId: UUID? = null,
        activeGroupId: UUID? = null,
        groups: List<GroupInfo> = emptyList(),
        isGodlike: Boolean = false,
    ): ProceduralArrayPreflightResult {
        val blockers = ArrayList<ProceduralArrayPreflightBlocker>()
        val warnings = ArrayList<ProceduralArrayPreflightWarning>()
        val primCount = solution.primCount
        val maxSpan = solution.maxSpanMeters

        if (primCount <= 0) {
            blockers += ProceduralArrayPreflightBlocker.EmptyArray
        }
        if (isLiveSession) {
            if (!isConnected) {
                blockers += ProceduralArrayPreflightBlocker.NotConnected
            }
            if (!rlvaAllowsRez) {
                blockers += ProceduralArrayPreflightBlocker.RlvaRezRestricted
            }
            if (!sourceObjectModifiable) {
                blockers += ProceduralArrayPreflightBlocker.SourceObjectLockedOrNoModify
            }
        }
        if (autoLink && primCount > LinksetRules.MAX_LINKSET_PRIMS) {
            blockers += ProceduralArrayPreflightBlocker.LinksetPrimLimitExceeded(
                primCount = primCount,
                maxPrims = LinksetRules.MAX_LINKSET_PRIMS,
            )
        }

        val exceedsLinkDistance = autoLink &&
            primCount >= 2 &&
            (!maxSpan.isFinite() || maxSpan > LinksetRules.MAX_LINK_DISTANCE_METERS)
        if (exceedsLinkDistance) {
            warnings += ProceduralArrayPreflightWarning.LinkDistanceExceeded(
                maxSpanMeters = maxSpan,
                maxAllowedMeters = LinksetRules.MAX_LINK_DISTANCE_METERS,
            )
        }

        var remainingParcelPrims: Int? = null
        if (isLiveSession && isConnected && parcel != null && parcel.localId >= 0) {
            val canCreate = canCreateObjectsOnParcel(
                parcel = parcel,
                selfId = selfId,
                activeGroupId = activeGroupId,
                groups = groups,
                isGodlike = isGodlike,
            )
            if (!canCreate && primCount > 0) {
                blockers += ProceduralArrayPreflightBlocker.ParcelCreateDenied
            }
            if (parcel.maxPrims != null && parcel.totalPrims != null) {
                val remaining = (parcel.maxPrims - parcel.totalPrims).coerceAtLeast(0)
                remainingParcelPrims = remaining
                if (primCount > remaining) {
                    blockers += ProceduralArrayPreflightBlocker.InsufficientParcelCapacity(
                        required = primCount,
                        available = remaining,
                    )
                }
            }
        }

        val effectiveAutoLink = autoLink &&
            primCount in 2..LinksetRules.MAX_LINKSET_PRIMS &&
            !exceedsLinkDistance

        return ProceduralArrayPreflightResult(
            primCount = primCount,
            maxSpanMeters = maxSpan,
            remainingParcelPrims = remainingParcelPrims,
            autoLinkRequested = autoLink,
            effectiveAutoLink = effectiveAutoLink,
            blockers = blockers,
            warnings = warnings,
        )
    }

    private fun solveLinear(
        origin: Vec3,
        baseRotation: Quat,
        baseScale: Vec3,
        config: ProceduralArrayConfig,
        regionSizeX: Float,
        regionSizeY: Float,
        maxRegionZ: Float,
    ): List<ProceduralArrayInstance> {
        val count = config.count.coerceIn(1, MAX_ARRAY_PRIMS)
        val step = sanitizeVec3(config.linearStep)
        val rotStep = sanitizeVec3(config.linearRotationStepDeg)
        val result = ArrayList<ProceduralArrayInstance>(count)
        for (i in 0 until count) {
            val localOffset = Vec3(step.x * i, step.y * i, step.z * i)
            val worldPos = clampRegionPosition(
                origin + baseRotation.rotate(localOffset),
                regionSizeX,
                regionSizeY,
                maxRegionZ,
            )
            val deltaRot = Quat.fromEulerDegrees(
                xDeg = rotStep.x * i,
                yDeg = rotStep.y * i,
                zDeg = rotStep.z * i,
            )
            result += ProceduralArrayInstance(
                index = i,
                position = worldPos,
                rotation = (baseRotation * deltaRot).normalized(),
                scale = baseScale,
            )
        }
        return result
    }

    private fun solveGrid(
        origin: Vec3,
        baseRotation: Quat,
        baseScale: Vec3,
        config: ProceduralArrayConfig,
        regionSizeX: Float,
        regionSizeY: Float,
        maxRegionZ: Float,
    ): List<ProceduralArrayInstance> {
        val cols = config.gridColumns.coerceIn(1, MAX_GRID_DIMENSION)
        val rows = config.gridRows.coerceIn(1, MAX_GRID_DIMENSION)
        val spacingX = sanitizeFloat(config.gridSpacingX)
        val spacingY = sanitizeFloat(config.gridSpacingY)
        val total = (cols * rows).coerceAtMost(MAX_ARRAY_PRIMS)
        val result = ArrayList<ProceduralArrayInstance>(total)
        var index = 0
        for (row in 0 until rows) {
            for (col in 0 until cols) {
                if (index >= MAX_ARRAY_PRIMS) return result
                val localOffset = Vec3(col * spacingX, row * spacingY, 0f)
                val worldPos = clampRegionPosition(
                    origin + baseRotation.rotate(localOffset),
                    regionSizeX,
                    regionSizeY,
                    maxRegionZ,
                )
                result += ProceduralArrayInstance(
                    index = index,
                    position = worldPos,
                    rotation = baseRotation,
                    scale = baseScale,
                )
                index++
            }
        }
        return result
    }

    private fun solveRadial(
        origin: Vec3,
        baseRotation: Quat,
        baseScale: Vec3,
        config: ProceduralArrayConfig,
        regionSizeX: Float,
        regionSizeY: Float,
        maxRegionZ: Float,
    ): List<ProceduralArrayInstance> {
        val count = config.count.coerceIn(1, MAX_ARRAY_PRIMS)
        val radius = sanitizeFloat(config.radius).coerceAtLeast(0f)
        val arcDeg = sanitizeFloat(config.arcAngleDeg).coerceIn(0f, 360f)
        val isFullRing = arcDeg >= 360f - FULL_RING_EPSILON_DEG
        val result = ArrayList<ProceduralArrayInstance>(count)
        for (i in 0 until count) {
            val angleDeg = when {
                count == 1 -> 0.0
                isFullRing -> i.toDouble() * (360.0 / count.toDouble())
                else -> i.toDouble() * (arcDeg.toDouble() / (count - 1).toDouble())
            }
            val theta = angleDeg * DEG_TO_RAD
            val localPos = Vec3(
                x = (radius * cos(theta)).toFloat(),
                y = (radius * sin(theta)).toFloat(),
                z = 0f,
            )
            val worldPos = clampRegionPosition(
                origin + baseRotation.rotate(localPos),
                regionSizeX,
                regionSizeY,
                maxRegionZ,
            )
            val worldRot = if (config.faceCenter) {
                val zRot = Quat.fromAxisAngle(Vec3(0f, 0f, 1f), theta.toFloat())
                (baseRotation * zRot).normalized()
            } else {
                baseRotation
            }
            result += ProceduralArrayInstance(
                index = i,
                position = worldPos,
                rotation = worldRot,
                scale = baseScale,
            )
        }
        return result
    }

    private fun solveSpiralStaircase(
        origin: Vec3,
        baseRotation: Quat,
        baseScale: Vec3,
        config: ProceduralArrayConfig,
        regionSizeX: Float,
        regionSizeY: Float,
        maxRegionZ: Float,
    ): List<ProceduralArrayInstance> {
        val count = config.count.coerceIn(1, MAX_ARRAY_PRIMS)
        val radius = sanitizeFloat(config.radius).coerceAtLeast(0f)
        val stepRise = sanitizeFloat(config.spiralStepRise)
        val stepAngleDeg = sanitizeFloat(config.spiralStepAngleDeg)
        val result = ArrayList<ProceduralArrayInstance>(count)
        for (i in 0 until count) {
            val theta = (i.toDouble() * stepAngleDeg.toDouble()) * DEG_TO_RAD
            val localPos = Vec3(
                x = (radius * cos(theta)).toFloat(),
                y = (radius * sin(theta)).toFloat(),
                z = i * stepRise,
            )
            val worldPos = clampRegionPosition(
                origin + baseRotation.rotate(localPos),
                regionSizeX,
                regionSizeY,
                maxRegionZ,
            )
            val treadRot = Quat.fromAxisAngle(Vec3(0f, 0f, 1f), theta.toFloat())
            result += ProceduralArrayInstance(
                index = i,
                position = worldPos,
                rotation = (baseRotation * treadRot).normalized(),
                scale = baseScale,
            )
        }
        return result
    }

    private fun solveArch(
        origin: Vec3,
        baseRotation: Quat,
        baseScale: Vec3,
        config: ProceduralArrayConfig,
        regionSizeX: Float,
        regionSizeY: Float,
        maxRegionZ: Float,
    ): List<ProceduralArrayInstance> {
        val count = config.count.coerceIn(1, MAX_ARRAY_PRIMS)
        val radius = sanitizeFloat(config.radius).coerceAtLeast(0f)
        val arcDeg = sanitizeFloat(config.arcAngleDeg).coerceIn(0f, 360f)
        val result = ArrayList<ProceduralArrayInstance>(count)
        for (i in 0 until count) {
            val t = if (count == 1) 0.5 else i.toDouble() / (count - 1).toDouble()
            val phiFromApexRad = ((t - 0.5) * arcDeg.toDouble()) * DEG_TO_RAD
            val localPos = Vec3(
                x = (radius * sin(phiFromApexRad)).toFloat(),
                y = 0f,
                z = (radius * cos(phiFromApexRad)).toFloat(),
            )
            val worldPos = clampRegionPosition(
                origin + baseRotation.rotate(localPos),
                regionSizeX,
                regionSizeY,
                maxRegionZ,
            )
            val tiltRot = Quat.fromAxisAngle(Vec3(0f, 1f, 0f), phiFromApexRad.toFloat())
            result += ProceduralArrayInstance(
                index = i,
                position = worldPos,
                rotation = (baseRotation * tiltRot).normalized(),
                scale = baseScale,
            )
        }
        return result
    }

    private fun sanitizeFloat(v: Float, fallback: Float = 0f): Float = if (v.isFinite()) v else fallback

    private fun sanitizeVec3(v: Vec3): Vec3 = Vec3(
        x = sanitizeFloat(v.x),
        y = sanitizeFloat(v.y),
        z = sanitizeFloat(v.z),
    )

    private fun sanitizeScale(s: Vec3): Vec3 = Vec3(
        x = sanitizeFloat(s.x, 0.5f).coerceIn(0.01f, 64f),
        y = sanitizeFloat(s.y, 0.5f).coerceIn(0.01f, 64f),
        z = sanitizeFloat(s.z, 0.5f).coerceIn(0.01f, 64f),
    )

    private fun clampRegionPosition(
        pos: Vec3,
        regionSizeX: Float,
        regionSizeY: Float,
        maxRegionZ: Float,
    ): Vec3 = Vec3(
        x = sanitizeFloat(pos.x).coerceIn(0f, regionSizeX),
        y = sanitizeFloat(pos.y).coerceIn(0f, regionSizeY),
        z = sanitizeFloat(pos.z).coerceIn(0f, maxRegionZ),
    )
}

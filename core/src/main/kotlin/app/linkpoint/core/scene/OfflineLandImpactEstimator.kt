package app.linkpoint.core.scene

import app.linkpoint.core.sim.LocalScenePrim
import app.linkpoint.core.sim.PfsAssetKind
import app.linkpoint.core.sim.PrimforgeProject
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Advisory offline Land Impact weight breakdown for a single prim or linkset.
 *
 * All values are parametric client-side heuristics and MUST be presented to users as
 * advisory estimates rather than authoritative simulator `GetObjectCost` responses.
 */
data class AdvisoryLandImpactEstimate(
    /** Number of prims included in this estimate. */
    val primCount: Int,
    /** Estimated download / streaming weight. */
    val downloadWeight: Double,
    /** Estimated physics weight. */
    val physicsWeight: Double,
    /** Estimated server / simulation weight. */
    val serverWeight: Double,
    /**
     * True when mesh-style Land Impact accounting (`maxOf(download, physics, server)`) applies;
     * false when pure legacy prim accounting (`1 LI` per prim) applies.
     */
    val usesMeshAccounting: Boolean = true,
    /**
     * Optional pre-aggregated Land Impact total when combining multiple independent linksets
     * (each linkset evaluated with its own accounting mode and rounding before summing).
     */
    val aggregatedLandImpact: Int? = null,
    /**
     * True when one or more mesh prims lacked local geometry data (`.llmesh` header or
     * [LocalMeshEntry]) and fell back to a conservative scale-bounded estimate.
     */
    val hasUncertainMeshEstimate: Boolean = false,
) {
    /** Effective floating-point weight used to derive advisory Land Impact. */
    val effectiveWeight: Double
        get() {
            if (primCount <= 0) return 0.0
            if (!usesMeshAccounting) return primCount.toDouble()
            val download = downloadWeight.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
            val physics = physicsWeight.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
            val server = serverWeight.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
            return maxOf(download, physics, server)
        }

    /** Rounded integer advisory Land Impact (minimum 1 when any prim is present, 0 when empty). */
    val landImpact: Int
        get() {
            if (primCount <= 0) return 0
            if (aggregatedLandImpact != null) return aggregatedLandImpact.coerceAtLeast(0)
            if (!usesMeshAccounting) return primCount
            val weight = effectiveWeight
            if (!weight.isFinite() || weight <= 0.0) return 0
            return max(1, weight.roundToInt())
        }

    /** Always true: distinguishes offline parametric estimates from authoritative simulator `GetObjectCost`. */
    val isAdvisory: Boolean get() = true

    companion object {
        val EMPTY = AdvisoryLandImpactEstimate(
            primCount = 0,
            downloadWeight = 0.0,
            physicsWeight = 0.0,
            serverWeight = 0.0,
        )
    }
}

/** Standard Second Life parcel area tiers and their typical Land Impact allowances. */
enum class ParcelBudgetPreset(
    val areaSqm: Int,
    val landImpactAllowance: Int,
) {
    PARCEL_512(areaSqm = 512, landImpactAllowance = 117),
    PARCEL_1024(areaSqm = 1024, landImpactAllowance = 234),
    PARCEL_2048(areaSqm = 2048, landImpactAllowance = 468),
    PARCEL_4096(areaSqm = 4096, landImpactAllowance = 937),
    PARCEL_8192(areaSqm = 8192, landImpactAllowance = 1875),
    PARCEL_16384(areaSqm = 16384, landImpactAllowance = 3750),
    PARCEL_FULL_REGION(areaSqm = 65536, landImpactAllowance = 15000),
}

/** Advisory comparison between an [AdvisoryLandImpactEstimate] and a user-configured target parcel budget. */
data class ParcelBudgetEvaluation(
    val targetBudget: Int,
    val estimatedLandImpact: Int,
) {
    /** Positive when within budget, negative when over budget. */
    val remainingBudget: Int get() = targetBudget - estimatedLandImpact

    /** Number of Land Impact units exceeding [targetBudget], or 0 when within budget. */
    val overBudgetBy: Int get() = (estimatedLandImpact - targetBudget).coerceAtLeast(0)

    /** True when [estimatedLandImpact] strictly exceeds [targetBudget]. */
    val isOverBudget: Boolean get() = estimatedLandImpact > targetBudget
}

/**
 * Local geometry metrics extracted from an [LlMesh.Header] or [LocalMeshEntry] for offline
 * mesh Land Impact estimation without network requests.
 */
data class MeshGeometryMetrics(
    val highLodBytes: Int? = null,
    val mediumLodBytes: Int? = null,
    val lowLodBytes: Int? = null,
    val lowestLodBytes: Int? = null,
    val highLodTriangles: Int? = null,
    val mediumLodTriangles: Int? = null,
    val lowLodTriangles: Int? = null,
    val lowestLodTriangles: Int? = null,
    val physicsConvexBytes: Int? = null,
    val physicsMeshBytes: Int? = null,
    val physicsTriangles: Int? = null,
    val hasPhysicsConvex: Boolean = (physicsConvexBytes ?: 0) > 0,
    val hasPhysicsMesh: Boolean = (physicsMeshBytes ?: 0) > 0 || (physicsTriangles ?: 0) > 0,
) {
    /** True when at least one LOD byte range or triangle count is present. */
    val hasLodData: Boolean
        get() = (highLodBytes ?: 0) > 0 ||
            (mediumLodBytes ?: 0) > 0 ||
            (lowLodBytes ?: 0) > 0 ||
            (lowestLodBytes ?: 0) > 0 ||
            (highLodTriangles ?: 0) > 0 ||
            (mediumLodTriangles ?: 0) > 0 ||
            (lowLodTriangles ?: 0) > 0 ||
            (lowestLodTriangles ?: 0) > 0

    companion object {
        fun fromLlMeshHeader(header: LlMesh.Header): MeshGeometryMetrics = MeshGeometryMetrics(
            highLodBytes = header.lodRanges["high_lod"]?.size,
            mediumLodBytes = header.lodRanges["medium_lod"]?.size,
            lowLodBytes = header.lodRanges["low_lod"]?.size,
            lowestLodBytes = header.lodRanges["lowest_lod"]?.size,
            physicsConvexBytes = header.physicsConvexRange?.size,
            physicsMeshBytes = header.physicsMeshRange?.size,
            hasPhysicsConvex = header.hasPhysicsConvex,
            hasPhysicsMesh = header.hasPhysicsMesh,
        )

        fun fromLlMeshBytes(bytes: ByteArray): MeshGeometryMetrics? {
            if (bytes.isEmpty()) return null
            return try {
                when (val parsed = LlMesh.tryParseHeader(bytes)) {
                    is LlMesh.HeaderParseResult.Complete -> fromLlMeshHeader(parsed.header)
                    LlMesh.HeaderParseResult.Truncated -> null
                }
            } catch (_: IllegalArgumentException) {
                null
            }
        }

        fun fromLocalMeshEntry(entry: LocalMeshEntry): MeshGeometryMetrics {
            val headerMetrics = fromLlMeshBytes(entry.sourceBytes)
            val options = entry.uploadOptions
            val customPhysicsTris = options.customPhysicsModel?.submeshes?.sumOf { it.indices.size / 3 }
            val physicsSourceTris = when (options.physicsSource) {
                MeshPhysicsSource.HIGH -> entry.lodTriangleCounts[MeshLodTier.HIGH]
                MeshPhysicsSource.MEDIUM -> entry.lodTriangleCounts[MeshLodTier.MEDIUM]
                MeshPhysicsSource.LOW -> entry.lodTriangleCounts[MeshLodTier.LOW]
                MeshPhysicsSource.LOWEST -> entry.lodTriangleCounts[MeshLodTier.LOWEST]
                MeshPhysicsSource.CUSTOM_FILE -> customPhysicsTris
            }
            val isTrianglePhysics = options.physicsShapeMode == MeshPhysicsShapeMode.TRIANGLE_MESH
            return MeshGeometryMetrics(
                highLodBytes = headerMetrics?.highLodBytes,
                mediumLodBytes = headerMetrics?.mediumLodBytes,
                lowLodBytes = headerMetrics?.lowLodBytes,
                lowestLodBytes = headerMetrics?.lowestLodBytes,
                highLodTriangles = entry.lodTriangleCounts[MeshLodTier.HIGH],
                mediumLodTriangles = entry.lodTriangleCounts[MeshLodTier.MEDIUM],
                lowLodTriangles = entry.lodTriangleCounts[MeshLodTier.LOW],
                lowestLodTriangles = entry.lodTriangleCounts[MeshLodTier.LOWEST],
                physicsConvexBytes = headerMetrics?.physicsConvexBytes,
                physicsMeshBytes = headerMetrics?.physicsMeshBytes,
                physicsTriangles = physicsSourceTris,
                hasPhysicsConvex = headerMetrics?.hasPhysicsConvex == true ||
                    options.physicsShapeMode == MeshPhysicsShapeMode.CONVEX_HULL,
                hasPhysicsMesh = headerMetrics?.hasPhysicsMesh == true ||
                    (isTrianglePhysics && (physicsSourceTris ?: 0) > 0),
            )
        }
    }
}

/**
 * Pure-Kotlin parametric Land Impact heuristic estimator for offline authoring and preflight review.
 *
 * Uses local shape parameters (`PrimParams`), scale, and object flags without mesh tessellation or
 * network access. Results are strictly advisory; simulator `GetObjectCost` remains authoritative
 * whenever connected.
 */
object OfflineLandImpactEstimator {
    private const val FLAGS_USE_PHYSICS: Long = 0x00000001L
    private const val FLAGS_PHANTOM: Long = 0x00000400L

    private const val PATH_CURVE_CIRCLE: Int = 0x20
    private const val PATH_CURVE_CIRCLE2: Int = 0x30

    private const val PROFILE_CIRCLE: Int = 0
    private const val PROFILE_HALF_CIRCLE: Int = 5

    private const val MIN_SCALE: Double = 0.01
    private const val MAX_SCALE: Double = 64.0

    /** Bounding radius of a default 0.5m x 0.5m x 0.5m cube (`0.5 * sqrt(3 * 0.5^2)`). */
    private val REFERENCE_RADIUS: Double = 0.5 * sqrt(3.0 * 0.5 * 0.5)

    private const val EPSILON: Double = 1e-4

    private val ZERO_UUID: UUID = UUID(0L, 0L)

    /** Maximum streaming distance (meters) used for SL screen-area LOD weighting. */
    private const val MAX_STREAMING_DISTANCE: Double = 181.0

    /** Maximum screen-area disc (`pi * 181^2`) used for SL streaming cost weighting. */
    private val MAX_STREAMING_AREA: Double = PI * MAX_STREAMING_DISTANCE * MAX_STREAMING_DISTANCE

    /** Average compressed `.llmesh` bytes per triangle when estimating from triangle counts alone. */
    private const val ESTIMATED_BYTES_PER_TRIANGLE: Double = 16.0

    /** Build a [MeshGeometryMetrics] lookup backed by an optional [LocalMeshRegistry]. */
    fun meshGeometryProvider(localMeshRegistry: LocalMeshRegistry?): (UUID) -> MeshGeometryMetrics? {
        if (localMeshRegistry == null) return { null }
        return { assetId ->
            localMeshRegistry.get(assetId)?.let { MeshGeometryMetrics.fromLocalMeshEntry(it) }
        }
    }

    /** Estimate advisory Land Impact weights for a single prim from raw parametric properties. */
    fun estimatePrim(
        params: PrimParams,
        scale: Vec3,
        usePhysics: Boolean = false,
        isPhantom: Boolean = false,
        isFlexible: Boolean = false,
        isSculptOrMesh: Boolean = false,
        physicsShapeType: Int = ObjectPhysicsData.PHYSICS_SHAPE_PRIM,
        scriptCount: Int = 0,
        hasPbrMaterial: Boolean = false,
        isMesh: Boolean = false,
        hasLegacyMaterial: Boolean = false,
        meshGeometry: MeshGeometryMetrics? = null,
    ): AdvisoryLandImpactEstimate {
        val normalizedPhysicsShape = normalizePhysicsShapeType(physicsShapeType)
        val hasUncertainMesh = isMesh && (meshGeometry == null || !meshGeometry.hasLodData)
        val download = computeDownloadWeight(
            params = params,
            scale = scale,
            isFlexible = isFlexible,
            isSculptOrMesh = isSculptOrMesh,
            isMesh = isMesh,
            meshGeometry = meshGeometry,
        )
        val physics = computePhysicsWeight(
            params = params,
            scale = scale,
            usePhysics = usePhysics,
            isPhantom = isPhantom,
            isFlexible = isFlexible,
            isSculptOrMesh = isSculptOrMesh,
            physicsShapeType = normalizedPhysicsShape,
            isMesh = isMesh,
            isRootOrStandalone = true,
            meshGeometry = meshGeometry,
        )
        val server = computeLinksetServerWeight(
            primCount = 1,
            totalScripts = scriptCount,
            isPhysical = usePhysics,
        )
        val usesMeshAccounting = primUsesMeshAccounting(
            isMesh = isMesh,
            hasPbrMaterial = hasPbrMaterial,
            hasLegacyMaterial = hasLegacyMaterial,
            normalizedPhysicsShapeType = normalizedPhysicsShape,
        )
        return AdvisoryLandImpactEstimate(
            primCount = 1,
            downloadWeight = download,
            physicsWeight = physics,
            serverWeight = server,
            usesMeshAccounting = usesMeshAccounting,
            hasUncertainMeshEstimate = hasUncertainMesh,
        )
    }

    /** Estimate advisory Land Impact weights for a single [SimObject]. */
    fun estimatePrim(
        prim: SimObject,
        scriptCount: Int = 0,
        hasPbrOverride: Boolean = false,
        hasLegacyMaterialOverride: Boolean = false,
        meshGeometryProvider: (UUID) -> MeshGeometryMetrics? = { null },
    ): AdvisoryLandImpactEstimate {
        val sculpt = prim.sculpt
        val isMesh = sculpt?.kind == SculptKind.MESH
        val meshGeometry = if (sculpt != null && sculpt.kind == SculptKind.MESH) {
            meshGeometryProvider(sculpt.assetId)
        } else {
            null
        }
        return estimatePrim(
            params = prim.params,
            scale = prim.scale,
            usePhysics = (prim.updateFlags and FLAGS_USE_PHYSICS) != 0L,
            isPhantom = (prim.updateFlags and FLAGS_PHANTOM) != 0L,
            isFlexible = prim.hasFlexible || prim.flexible != null,
            isSculptOrMesh = prim.sculpt != null && prim.sculpt.kind != SculptKind.NONE,
            physicsShapeType = normalizePhysicsShapeType(prim.physicsData?.physicsShapeType),
            scriptCount = scriptCount,
            hasPbrMaterial = hasPbrOverride || hasNonZeroMaterial(prim.materialIds),
            isMesh = isMesh,
            hasLegacyMaterial = hasLegacyMaterialOverride || hasLegacyMaterial(prim.textures),
            meshGeometry = meshGeometry,
        )
    }

    /** Estimate advisory Land Impact weights for a single [StudioPlanPrim]. */
    fun estimatePrim(
        prim: StudioPlanPrim,
        meshGeometryProvider: (UUID) -> MeshGeometryMetrics? = { null },
    ): AdvisoryLandImpactEstimate {
        val sculpt = prim.sculpt
        val isMesh = sculpt?.kind == SculptKind.MESH
        val meshGeometry = if (sculpt != null && sculpt.kind == SculptKind.MESH) {
            meshGeometryProvider(sculpt.assetId)
        } else {
            null
        }
        return estimatePrim(
            params = prim.params,
            scale = prim.scale,
            usePhysics = prim.flags.usePhysics,
            isPhantom = prim.flags.isPhantom,
            isFlexible = prim.flexible != null,
            isSculptOrMesh = prim.sculpt != null && prim.sculpt.kind != SculptKind.NONE,
            physicsShapeType = normalizePhysicsShapeType(prim.physicsData?.physicsShapeType),
            hasPbrMaterial = hasNonZeroMaterial(prim.materialIds),
            isMesh = isMesh,
            hasLegacyMaterial = hasLegacyMaterial(prim.textures),
            meshGeometry = meshGeometry,
        )
    }

    /** Estimate combined advisory Land Impact weights for a single linkset of [SimObject] prims. */
    fun estimateLinkset(
        objects: Collection<SimObject>,
        scriptCountsByLocalId: Map<Long, Int> = emptyMap(),
        hasPbrOverride: (SimObject) -> Boolean = { false },
        hasLegacyMaterialOverride: (SimObject) -> Boolean = { false },
        meshGeometryProvider: (UUID) -> MeshGeometryMetrics? = { null },
    ): AdvisoryLandImpactEstimate {
        if (objects.isEmpty()) return AdvisoryLandImpactEstimate.EMPTY
        val rootLocalId = if (objects.size == 1) {
            objects.first().localId
        } else {
            val byLocalId = HashMap<Long, SimObject>(objects.size)
            for (prim in objects) {
                byLocalId[prim.localId] = prim
            }
            resolveRootLocalId(objects.first(), byLocalId)
        }
        return estimateLinksetWithRoot(
            objects = objects,
            rootLocalId = rootLocalId,
            scriptCountsByLocalId = scriptCountsByLocalId,
            hasPbrOverride = hasPbrOverride,
            hasLegacyMaterialOverride = hasLegacyMaterialOverride,
            meshGeometryProvider = meshGeometryProvider,
        )
    }

    private fun estimateLinksetWithRoot(
        objects: Collection<SimObject>,
        rootLocalId: Long,
        scriptCountsByLocalId: Map<Long, Int>,
        hasPbrOverride: (SimObject) -> Boolean,
        hasLegacyMaterialOverride: (SimObject) -> Boolean,
        meshGeometryProvider: (UUID) -> MeshGeometryMetrics?,
    ): AdvisoryLandImpactEstimate {
        var totalDownload = 0.0
        var totalPhysics = 0.0
        var totalScripts = 0
        var isPhysical = false
        var usesMeshAccounting = false
        var hasUncertainMesh = false
        var rootSeen = false
        for (prim in objects) {
            val isRoot = !rootSeen && (objects.size == 1 || prim.localId == rootLocalId)
            if (isRoot) {
                rootSeen = true
            }
            val usePhysics = (prim.updateFlags and FLAGS_USE_PHYSICS) != 0L
            val isPhantom = (prim.updateFlags and FLAGS_PHANTOM) != 0L
            val isFlexible = prim.hasFlexible || prim.flexible != null
            val sculpt = prim.sculpt
            val isSculptOrMesh = sculpt != null && sculpt.kind != SculptKind.NONE
            val isMesh = sculpt?.kind == SculptKind.MESH
            val meshGeometry = if (sculpt != null && sculpt.kind == SculptKind.MESH) {
                meshGeometryProvider(sculpt.assetId)
            } else {
                null
            }
            if (isMesh && (meshGeometry == null || !meshGeometry.hasLodData)) {
                hasUncertainMesh = true
            }
            val physicsShapeType = normalizePhysicsShapeType(prim.physicsData?.physicsShapeType)
            val hasPbrMaterial = hasPbrOverride(prim) || hasNonZeroMaterial(prim.materialIds)
            val hasLegacyMaterial = hasLegacyMaterialOverride(prim) || hasLegacyMaterial(prim.textures)
            val scriptCount = (scriptCountsByLocalId[prim.localId] ?: 0).coerceAtLeast(0)
            if (usePhysics) {
                isPhysical = true
            }
            totalScripts += scriptCount
            if (primUsesMeshAccounting(isMesh, hasPbrMaterial, hasLegacyMaterial, physicsShapeType)) {
                usesMeshAccounting = true
            }
            totalDownload += computeDownloadWeight(
                params = prim.params,
                scale = prim.scale,
                isFlexible = isFlexible,
                isSculptOrMesh = isSculptOrMesh,
                isMesh = isMesh,
                meshGeometry = meshGeometry,
            )
            totalPhysics += computePhysicsWeight(
                params = prim.params,
                scale = prim.scale,
                usePhysics = usePhysics,
                isPhantom = isPhantom,
                isFlexible = isFlexible,
                isSculptOrMesh = isSculptOrMesh,
                physicsShapeType = physicsShapeType,
                isMesh = isMesh,
                isRootOrStandalone = isRoot,
                meshGeometry = meshGeometry,
            )
        }
        val totalServer = computeLinksetServerWeight(
            primCount = objects.size,
            totalScripts = totalScripts,
            isPhysical = isPhysical,
        )
        return AdvisoryLandImpactEstimate(
            primCount = objects.size,
            downloadWeight = totalDownload,
            physicsWeight = totalPhysics,
            serverWeight = totalServer,
            usesMeshAccounting = usesMeshAccounting,
            hasUncertainMeshEstimate = hasUncertainMesh,
        )
    }

    /**
     * Estimate combined advisory Land Impact weights across a scene containing one or more linksets.
     *
     * Prims are grouped by linkset root via [SimObject.parentId] (guarding against missing parents
     * and cycles), each linkset is evaluated independently with [estimateLinkset], and per-linkset
     * Land Impact and component weights are summed.
     */
    fun estimateScene(
        objects: Collection<SimObject>,
        scriptCountsByLocalId: Map<Long, Int> = emptyMap(),
        hasPbrOverride: (SimObject) -> Boolean = { false },
        hasLegacyMaterialOverride: (SimObject) -> Boolean = { false },
        meshGeometryProvider: (UUID) -> MeshGeometryMetrics? = { null },
    ): AdvisoryLandImpactEstimate {
        if (objects.isEmpty()) return AdvisoryLandImpactEstimate.EMPTY
        val byLocalId = LinkedHashMap<Long, SimObject>(objects.size)
        for (prim in objects) {
            byLocalId[prim.localId] = prim
        }
        val groups = LinkedHashMap<Long, MutableList<SimObject>>()
        for (prim in objects) {
            val rootId = resolveRootLocalId(prim, byLocalId)
            val group = groups.getOrPut(rootId) { ArrayList(2) }
            val _ = group.add(prim)
        }
        if (groups.size == 1) {
            val entry = groups.entries.first()
            return estimateLinksetWithRoot(
                objects = entry.value,
                rootLocalId = entry.key,
                scriptCountsByLocalId = scriptCountsByLocalId,
                hasPbrOverride = hasPbrOverride,
                hasLegacyMaterialOverride = hasLegacyMaterialOverride,
                meshGeometryProvider = meshGeometryProvider,
            )
        }
        var totalDownload = 0.0
        var totalPhysics = 0.0
        var totalServer = 0.0
        var totalLandImpact = 0
        var anyUsesMeshAccounting = false
        var anyUncertainMeshEstimate = false
        for ((rootId, linksetPrims) in groups) {
            val linksetEstimate = estimateLinksetWithRoot(
                objects = linksetPrims,
                rootLocalId = rootId,
                scriptCountsByLocalId = scriptCountsByLocalId,
                hasPbrOverride = hasPbrOverride,
                hasLegacyMaterialOverride = hasLegacyMaterialOverride,
                meshGeometryProvider = meshGeometryProvider,
            )
            totalDownload += linksetEstimate.downloadWeight
            totalPhysics += linksetEstimate.physicsWeight
            totalServer += linksetEstimate.serverWeight
            totalLandImpact += linksetEstimate.landImpact
            if (linksetEstimate.usesMeshAccounting) {
                anyUsesMeshAccounting = true
            }
            if (linksetEstimate.hasUncertainMeshEstimate) {
                anyUncertainMeshEstimate = true
            }
        }
        return AdvisoryLandImpactEstimate(
            primCount = objects.size,
            downloadWeight = totalDownload,
            physicsWeight = totalPhysics,
            serverWeight = totalServer,
            usesMeshAccounting = anyUsesMeshAccounting,
            aggregatedLandImpact = totalLandImpact,
            hasUncertainMeshEstimate = anyUncertainMeshEstimate,
        )
    }

    /** Estimate combined advisory Land Impact weights for a [StudioPlan]. */
    fun estimateStudioPlan(
        plan: StudioPlan,
        meshGeometryProvider: (UUID) -> MeshGeometryMetrics? = { null },
    ): AdvisoryLandImpactEstimate {
        if (plan.prims.isEmpty()) return AdvisoryLandImpactEstimate.EMPTY
        var totalDownload = 0.0
        var totalPhysics = 0.0
        var isPhysical = false
        var usesMeshAccounting = false
        var hasUncertainMesh = false
        for ((index, prim) in plan.prims.withIndex()) {
            val isRoot = index == 0
            val usePhysics = prim.flags.usePhysics
            val isPhantom = prim.flags.isPhantom
            val isFlexible = prim.flexible != null
            val sculpt = prim.sculpt
            val isSculptOrMesh = sculpt != null && sculpt.kind != SculptKind.NONE
            val isMesh = sculpt?.kind == SculptKind.MESH
            val meshGeometry = if (sculpt != null && sculpt.kind == SculptKind.MESH) {
                meshGeometryProvider(sculpt.assetId)
            } else {
                null
            }
            if (isMesh && (meshGeometry == null || !meshGeometry.hasLodData)) {
                hasUncertainMesh = true
            }
            val physicsShapeType = normalizePhysicsShapeType(prim.physicsData?.physicsShapeType)
            val hasPbrMaterial = hasNonZeroMaterial(prim.materialIds)
            val hasLegacyMaterial = hasLegacyMaterial(prim.textures)
            if (usePhysics) {
                isPhysical = true
            }
            if (primUsesMeshAccounting(isMesh, hasPbrMaterial, hasLegacyMaterial, physicsShapeType)) {
                usesMeshAccounting = true
            }
            totalDownload += computeDownloadWeight(
                params = prim.params,
                scale = prim.scale,
                isFlexible = isFlexible,
                isSculptOrMesh = isSculptOrMesh,
                isMesh = isMesh,
                meshGeometry = meshGeometry,
            )
            totalPhysics += computePhysicsWeight(
                params = prim.params,
                scale = prim.scale,
                usePhysics = usePhysics,
                isPhantom = isPhantom,
                isFlexible = isFlexible,
                isSculptOrMesh = isSculptOrMesh,
                physicsShapeType = physicsShapeType,
                isMesh = isMesh,
                isRootOrStandalone = isRoot,
                meshGeometry = meshGeometry,
            )
        }
        val totalServer = computeLinksetServerWeight(
            primCount = plan.prims.size,
            isPhysical = isPhysical,
        )
        return AdvisoryLandImpactEstimate(
            primCount = plan.prims.size,
            downloadWeight = totalDownload,
            physicsWeight = totalPhysics,
            serverWeight = totalServer,
            usesMeshAccounting = usesMeshAccounting,
            hasUncertainMeshEstimate = hasUncertainMesh,
        )
    }

    /**
     * Estimate combined advisory Land Impact weights for a [PrimforgeProject].
     *
     * Prims are grouped by linkset root via [LocalScenePrim.parentId] (guarding against missing
     * parents and cycles), each linkset is evaluated independently with its own accounting mode,
     * task-inventory script counts, PBR face material overrides, and local mesh geometry (from
     * [meshGeometryProvider], [localMeshRegistry], or bundled `.llmesh` assets in
     * [PrimforgeProject.assets]), and per-linkset Land Impact and component weights are summed.
     */
    fun estimatePrimforgeProject(
        project: PrimforgeProject,
        localMeshRegistry: LocalMeshRegistry? = null,
        meshGeometryProvider: (UUID) -> MeshGeometryMetrics? = { null },
    ): AdvisoryLandImpactEstimate {
        if (project.prims.isEmpty()) return AdvisoryLandImpactEstimate.EMPTY
        val parsedAssetCache = HashMap<UUID, MeshGeometryMetrics?>()
        val resolvedGeometryProvider: (UUID) -> MeshGeometryMetrics? = { assetId ->
            meshGeometryProvider(assetId)
                ?: localMeshRegistry?.get(assetId)?.let { MeshGeometryMetrics.fromLocalMeshEntry(it) }
                ?: if (parsedAssetCache.containsKey(assetId)) {
                    parsedAssetCache[assetId]
                } else {
                    val asset = project.assets[assetId]
                    val parsed = if (asset != null &&
                        (asset.kind == PfsAssetKind.MESH || asset.extension.equals("llmesh", ignoreCase = true))
                    ) {
                        MeshGeometryMetrics.fromLlMeshBytes(asset.bytes)
                    } else {
                        null
                    }
                    parsedAssetCache[assetId] = parsed
                    parsed
                }
        }
        val byLocalId = LinkedHashMap<Long, LocalScenePrim>(project.prims.size)
        for (prim in project.prims) {
            byLocalId[prim.localId] = prim
        }
        val groups = LinkedHashMap<Long, MutableList<LocalScenePrim>>()
        for (prim in project.prims) {
            val rootId = resolveRootLocalId(prim, byLocalId)
            val group = groups.getOrPut(rootId) { ArrayList(2) }
            val _ = group.add(prim)
        }
        if (groups.size == 1) {
            val entry = groups.entries.first()
            return estimatePrimforgeLinkset(
                prims = entry.value,
                rootLocalId = entry.key,
                meshGeometryProvider = resolvedGeometryProvider,
            )
        }
        var totalDownload = 0.0
        var totalPhysics = 0.0
        var totalServer = 0.0
        var totalLandImpact = 0
        var anyUsesMeshAccounting = false
        var anyUncertainMeshEstimate = false
        for ((rootId, linksetPrims) in groups) {
            val linksetEstimate = estimatePrimforgeLinkset(
                prims = linksetPrims,
                rootLocalId = rootId,
                meshGeometryProvider = resolvedGeometryProvider,
            )
            totalDownload += linksetEstimate.downloadWeight
            totalPhysics += linksetEstimate.physicsWeight
            totalServer += linksetEstimate.serverWeight
            totalLandImpact += linksetEstimate.landImpact
            if (linksetEstimate.usesMeshAccounting) {
                anyUsesMeshAccounting = true
            }
            if (linksetEstimate.hasUncertainMeshEstimate) {
                anyUncertainMeshEstimate = true
            }
        }
        return AdvisoryLandImpactEstimate(
            primCount = project.prims.size,
            downloadWeight = totalDownload,
            physicsWeight = totalPhysics,
            serverWeight = totalServer,
            usesMeshAccounting = anyUsesMeshAccounting,
            aggregatedLandImpact = totalLandImpact,
            hasUncertainMeshEstimate = anyUncertainMeshEstimate,
        )
    }

    private fun estimatePrimforgeLinkset(
        prims: Collection<LocalScenePrim>,
        rootLocalId: Long,
        meshGeometryProvider: (UUID) -> MeshGeometryMetrics?,
    ): AdvisoryLandImpactEstimate {
        if (prims.isEmpty()) return AdvisoryLandImpactEstimate.EMPTY
        var totalDownload = 0.0
        var totalPhysics = 0.0
        var totalScripts = 0
        var isPhysical = false
        var usesMeshAccounting = false
        var hasUncertainMesh = false
        var rootSeen = false
        for (prim in prims) {
            val isRoot = !rootSeen && (prims.size == 1 || prim.localId == rootLocalId)
            if (isRoot) {
                rootSeen = true
            }
            val scale = Vec3(prim.sx, prim.sy, prim.sz)
            val usePhysics = (prim.updateFlags and FLAGS_USE_PHYSICS) != 0L
            val isPhantom = (prim.updateFlags and FLAGS_PHANTOM) != 0L
            val isFlexible = prim.flexible != null
            val sculpt = prim.sculpt
            val isSculptOrMesh = sculpt != null && sculpt.kind != SculptKind.NONE
            val isMesh = sculpt?.kind == SculptKind.MESH
            val meshGeometry = if (sculpt != null && sculpt.kind == SculptKind.MESH) {
                meshGeometryProvider(sculpt.assetId)
            } else {
                null
            }
            if (isMesh && (meshGeometry == null || !meshGeometry.hasLodData)) {
                hasUncertainMesh = true
            }
            val physicsShapeType = normalizePhysicsShapeType(prim.physicsData?.physicsShapeType)
            val hasPbrMaterial = prim.faceMaterialOverrides.isNotEmpty() || hasNonZeroMaterial(prim.materialIds)
            val hasLegacyMaterial = prim.faceLegacyMaterials.isNotEmpty() || hasLegacyMaterial(prim.textures)
            val scriptCount = prim.taskInventory.count { it.isScript }
            if (usePhysics) {
                isPhysical = true
            }
            totalScripts += scriptCount
            if (primUsesMeshAccounting(isMesh, hasPbrMaterial, hasLegacyMaterial, physicsShapeType)) {
                usesMeshAccounting = true
            }
            totalDownload += computeDownloadWeight(
                params = prim.params,
                scale = scale,
                isFlexible = isFlexible,
                isSculptOrMesh = isSculptOrMesh,
                isMesh = isMesh,
                meshGeometry = meshGeometry,
            )
            totalPhysics += computePhysicsWeight(
                params = prim.params,
                scale = scale,
                usePhysics = usePhysics,
                isPhantom = isPhantom,
                isFlexible = isFlexible,
                isSculptOrMesh = isSculptOrMesh,
                physicsShapeType = physicsShapeType,
                isMesh = isMesh,
                isRootOrStandalone = isRoot,
                meshGeometry = meshGeometry,
            )
        }
        val totalServer = computeLinksetServerWeight(
            primCount = prims.size,
            totalScripts = totalScripts,
            isPhysical = isPhysical,
        )
        return AdvisoryLandImpactEstimate(
            primCount = prims.size,
            downloadWeight = totalDownload,
            physicsWeight = totalPhysics,
            serverWeight = totalServer,
            usesMeshAccounting = usesMeshAccounting,
            hasUncertainMeshEstimate = hasUncertainMesh,
        )
    }

    /**
     * Evaluate [estimate] against an optional positive [targetBudget].
     * Returns `null` when [targetBudget] is `null` or non-positive.
     */
    fun evaluateBudget(
        estimate: AdvisoryLandImpactEstimate,
        targetBudget: Int?,
    ): ParcelBudgetEvaluation? {
        val positiveBudget = targetBudget?.takeIf { it > 0 } ?: return null
        return ParcelBudgetEvaluation(
            targetBudget = positiveBudget,
            estimatedLandImpact = estimate.landImpact,
        )
    }

    private fun computeDownloadWeight(
        params: PrimParams,
        scale: Vec3,
        isFlexible: Boolean,
        isSculptOrMesh: Boolean,
        isMesh: Boolean = false,
        meshGeometry: MeshGeometryMetrics? = null,
    ): Double {
        if (isMesh) {
            return computeMeshDownloadWeight(scale = scale, meshGeometry = meshGeometry)
        }

        val baseProfile = params.profileCurve and 0x0F
        val hasCurvedPath = params.pathCurve == PATH_CURVE_CIRCLE || params.pathCurve == PATH_CURVE_CIRCLE2
        val isSphere = hasCurvedPath && baseProfile == PROFILE_HALF_CIRCLE
        val isTorusFamily = hasCurvedPath && !isSphere

        val shapeBase = when {
            isTorusFamily && baseProfile == PROFILE_CIRCLE -> 1.65
            isTorusFamily -> 1.35
            isSphere -> 0.90
            baseProfile == PROFILE_CIRCLE -> 0.70
            else -> 0.50
        }

        val hollow = sanitize(params.profileHollow, 0.0, 0.95)
        val twist = sanitizeTwist(params)
        val taper = abs(sanitize(params.taperX, -1.0, 1.0)) + abs(sanitize(params.taperY, -1.0, 1.0))
        val shear = abs(sanitize(params.shearX, -0.5, 0.5)) + abs(sanitize(params.shearY, -0.5, 0.5))
        val pathCut = sanitizeCut(params.pathBegin, params.pathEnd)
        val profileCut = sanitizeCut(params.profileBegin, params.profileEnd)
        val extraRevs = (sanitize(params.revolutions, 1.0, 4.0) - 1.0).coerceAtLeast(0.0)
        val skew = abs(sanitize(params.skew, -0.95, 0.95))
        val radiusOffset = abs(sanitize(params.radiusOffset, -1.0, 1.0))

        var paramMultiplier = 1.0 +
            hollow * 0.65 +
            twist * 0.75 +
            taper * 0.25 +
            shear * 0.20 +
            pathCut * 0.30 +
            profileCut * 0.25 +
            extraRevs * 0.60 +
            skew * 0.35 +
            radiusOffset * 0.25

        if (isFlexible) {
            paramMultiplier += 0.35
        }

        val radius = boundingRadius(scale)
        val scaleFactor = (radius / REFERENCE_RADIUS).pow(0.45).coerceIn(0.75, 12.0)
        val sculptMultiplier = if (isSculptOrMesh) 1.5 else 1.0

        return shapeBase * paramMultiplier * scaleFactor * sculptMultiplier
    }

    private fun computeMeshDownloadWeight(
        scale: Vec3,
        meshGeometry: MeshGeometryMetrics?,
    ): Double {
        val radius = boundingRadius(scale)
        if (meshGeometry == null || !meshGeometry.hasLodData) {
            return (2.5 * (radius / REFERENCE_RADIUS).pow(0.85)).coerceIn(1.5, 32.0)
        }

        fun lodBytes(bytes: Int?, triangles: Int?): Double? {
            if (bytes != null && bytes > 0) return bytes.toDouble()
            if (triangles != null && triangles > 0) return max(16.0, triangles.toDouble() * ESTIMATED_BYTES_PER_TRIANGLE)
            return null
        }

        val rawHigh = lodBytes(meshGeometry.highLodBytes, meshGeometry.highLodTriangles)
        val rawMed = lodBytes(meshGeometry.mediumLodBytes, meshGeometry.mediumLodTriangles)
        val rawLow = lodBytes(meshGeometry.lowLodBytes, meshGeometry.lowLodTriangles)
        val rawLowest = lodBytes(meshGeometry.lowestLodBytes, meshGeometry.lowestLodTriangles)

        val high = rawHigh ?: rawMed ?: rawLow ?: rawLowest ?: 16.0
        val med = rawMed ?: high
        val low = rawLow ?: med
        val lowest = rawLowest ?: low

        val dMid = min(radius / 0.24, MAX_STREAMING_DISTANCE)
        val dLow = min(radius / 0.06, MAX_STREAMING_DISTANCE)
        val dLowest = min(radius / 0.03, MAX_STREAMING_DISTANCE)

        val highArea = min(PI * dMid * dMid, MAX_STREAMING_AREA)
        val midArea = (min(PI * dLow * dLow, MAX_STREAMING_AREA) - highArea).coerceAtLeast(0.0)
        val lowArea = (min(PI * dLowest * dLowest, MAX_STREAMING_AREA) - highArea - midArea).coerceAtLeast(0.0)
        val lowestArea = (MAX_STREAMING_AREA - highArea - midArea - lowArea).coerceAtLeast(0.0)

        val weightedBytes = (high * highArea + med * midArea + low * lowArea + lowest * lowestArea) / MAX_STREAMING_AREA
        return max(0.5, weightedBytes * 0.00375)
    }

    private fun computePhysicsWeight(
        params: PrimParams,
        scale: Vec3,
        usePhysics: Boolean,
        isPhantom: Boolean,
        isFlexible: Boolean,
        isSculptOrMesh: Boolean,
        physicsShapeType: Int = ObjectPhysicsData.PHYSICS_SHAPE_PRIM,
        isMesh: Boolean = false,
        isRootOrStandalone: Boolean = true,
        meshGeometry: MeshGeometryMetrics? = null,
    ): Double {
        val normalizedShapeType = normalizePhysicsShapeType(physicsShapeType)
        val effectiveShapeType = if (isRootOrStandalone && normalizedShapeType == ObjectPhysicsData.PHYSICS_SHAPE_NONE) {
            ObjectPhysicsData.PHYSICS_SHAPE_CONVEX_HULL
        } else {
            normalizedShapeType
        }
        if (isPhantom || isFlexible || effectiveShapeType == ObjectPhysicsData.PHYSICS_SHAPE_NONE) return 0.0

        if (isMesh) {
            return computeMeshPhysicsWeight(
                scale = scale,
                usePhysics = usePhysics,
                effectiveShapeType = effectiveShapeType,
                meshGeometry = meshGeometry,
            )
        }

        val baseProfile = params.profileCurve and 0x0F
        val hasCurvedPath = params.pathCurve == PATH_CURVE_CIRCLE || params.pathCurve == PATH_CURVE_CIRCLE2
        val isSphere = hasCurvedPath && baseProfile == PROFILE_HALF_CIRCLE
        val isTorusFamily = hasCurvedPath && !isSphere

        if (effectiveShapeType == ObjectPhysicsData.PHYSICS_SHAPE_CONVEX_HULL) {
            var convexPhysics = when {
                isTorusFamily -> 0.36
                isSphere || baseProfile == PROFILE_CIRCLE -> 0.20
                else -> 0.10
            }
            if (isSculptOrMesh) {
                convexPhysics += 0.36
            }
            return if (usePhysics) {
                convexPhysics * 2.0 + 0.80
            } else {
                convexPhysics
            }
        }

        val shapeBase = when {
            isTorusFamily -> 1.80
            isSphere || baseProfile == PROFILE_CIRCLE -> 0.20
            else -> 0.10
        }

        val hollow = sanitize(params.profileHollow, 0.0, 0.95)
        val twist = sanitizeTwist(params)
        val taper = abs(sanitize(params.taperX, -1.0, 1.0)) + abs(sanitize(params.taperY, -1.0, 1.0))
        val shear = abs(sanitize(params.shearX, -0.5, 0.5)) + abs(sanitize(params.shearY, -0.5, 0.5))
        val pathCut = sanitizeCut(params.pathBegin, params.pathEnd)
        val profileCut = sanitizeCut(params.profileBegin, params.profileEnd)
        val extraRevs = (sanitize(params.revolutions, 1.0, 4.0) - 1.0).coerceAtLeast(0.0)
        val skew = abs(sanitize(params.skew, -0.95, 0.95))
        val radiusOffset = abs(sanitize(params.radiusOffset, -1.0, 1.0))
        val isCut = pathCut > EPSILON || profileCut > EPSILON

        var rawPhysics = shapeBase
        if (hollow > EPSILON) {
            rawPhysics += 0.60 + hollow * 1.40
        }
        if (twist > EPSILON) {
            rawPhysics += 0.50 + twist * (if (isTorusFamily) 2.50 else 1.20)
        }
        rawPhysics += taper * 0.45 +
            shear * 0.25 +
            extraRevs * 1.80 +
            skew * 0.70 +
            radiusOffset * 0.40
        if (isCut) {
            rawPhysics += 0.35 + (pathCut + profileCut) * 0.50
        }
        if (isSculptOrMesh) {
            rawPhysics += 0.80
        }

        val isSimpleConvex = !isTorusFamily &&
            !isSculptOrMesh &&
            hollow <= EPSILON &&
            twist <= EPSILON &&
            !isCut &&
            taper <= EPSILON &&
            shear <= EPSILON

        val radius = boundingRadius(scale)
        val scaleMultiplier = if (isSimpleConvex) {
            1.0
        } else {
            (1.0 + 0.15 * ln(1.0 + radius)).coerceIn(1.0, 2.5)
        }

        val staticPhysics = rawPhysics * scaleMultiplier
        return if (usePhysics) {
            staticPhysics * 2.0 + 0.80
        } else {
            staticPhysics
        }
    }

    private fun computeMeshPhysicsWeight(
        scale: Vec3,
        usePhysics: Boolean,
        effectiveShapeType: Int,
        meshGeometry: MeshGeometryMetrics?,
    ): Double {
        val radius = boundingRadius(scale)
        val staticPhysics = if (effectiveShapeType == ObjectPhysicsData.PHYSICS_SHAPE_CONVEX_HULL) {
            when {
                meshGeometry != null && (meshGeometry.physicsConvexBytes ?: 0) > 0 -> {
                    0.36 + ((meshGeometry.physicsConvexBytes ?: 0).toDouble() / 2048.0).coerceAtMost(32.0)
                }

                meshGeometry != null && meshGeometry.hasLodData -> {
                    val tris = meshGeometry.physicsTriangles?.takeIf { it > 0 }
                        ?: meshGeometry.highLodTriangles?.takeIf { it > 0 }
                        ?: meshGeometry.highLodBytes?.takeIf { it > 0 }?.let { max(1, (it / ESTIMATED_BYTES_PER_TRIANGLE).roundToInt()) }
                        ?: 12
                    0.36 + (sqrt(tris.toDouble()) * 0.025).coerceAtMost(16.0)
                }

                else -> {
                    (0.36 + 0.20 * ln(1.0 + radius)).coerceIn(0.36, 4.0)
                }
            }
        } else {
            val hasTrianglePhysics = meshGeometry != null && (
                (meshGeometry.physicsTriangles ?: 0) > 0 ||
                    (meshGeometry.physicsMeshBytes ?: 0) > 0
                )
            val hasOnlyConvexBlock = meshGeometry != null &&
                !hasTrianglePhysics &&
                (meshGeometry.physicsConvexBytes ?: 0) > 0
            when {
                hasOnlyConvexBlock -> {
                    0.36 + ((meshGeometry.physicsConvexBytes ?: 0).toDouble() / 2048.0).coerceAtMost(32.0)
                }

                meshGeometry != null && (hasTrianglePhysics || meshGeometry.hasLodData) -> {
                    val tris = meshGeometry.physicsTriangles?.takeIf { it > 0 }
                        ?: meshGeometry.physicsMeshBytes?.takeIf { it > 0 }?.let { max(1, (it / ESTIMATED_BYTES_PER_TRIANGLE).roundToInt()) }
                        ?: meshGeometry.highLodTriangles?.takeIf { it > 0 }
                        ?: meshGeometry.highLodBytes?.takeIf { it > 0 }?.let { max(1, (it / ESTIMATED_BYTES_PER_TRIANGLE).roundToInt()) }
                        ?: 12
                    val sizePenalty = (REFERENCE_RADIUS / radius).coerceIn(0.5, 4.0)
                    (0.50 + tris.toDouble() * 0.015 * sizePenalty).coerceAtMost(500.0)
                }

                else -> {
                    (0.90 + 0.45 * ln(1.0 + radius)).coerceIn(0.90, 8.0)
                }
            }
        }
        return if (usePhysics) {
            staticPhysics * 2.0 + 0.80
        } else {
            staticPhysics
        }
    }

    private fun computeLinksetServerWeight(
        primCount: Int,
        totalScripts: Int = 0,
        isPhysical: Boolean = false,
    ): Double {
        if (primCount <= 0) return 0.0
        val clampedScripts = totalScripts.coerceAtLeast(0)
        val raw = primCount * 0.5 + clampedScripts * 0.25
        return if (isPhysical || clampedScripts > 0) max(1.0, raw) else raw
    }

    private fun normalizePhysicsShapeType(physicsShapeType: Int?): Int = when (physicsShapeType) {
        ObjectPhysicsData.PHYSICS_SHAPE_PRIM,
        ObjectPhysicsData.PHYSICS_SHAPE_NONE,
        ObjectPhysicsData.PHYSICS_SHAPE_CONVEX_HULL,
        -> physicsShapeType

        else -> ObjectPhysicsData.PHYSICS_SHAPE_PRIM
    }

    private fun resolveRootLocalId(
        prim: SimObject,
        byLocalId: Map<Long, SimObject>,
    ): Long {
        if (prim.parentId == 0L) return prim.localId
        val firstParent = byLocalId[prim.parentId] ?: return prim.localId
        if (firstParent.parentId == 0L) return firstParent.localId
        var current = firstParent
        val seen = HashSet<Long>(4)
        val _ = seen.add(prim.localId)
        if (!seen.add(current.localId)) {
            return current.localId
        }
        while (current.parentId != 0L) {
            val parent = byLocalId[current.parentId] ?: return current.localId
            if (!seen.add(parent.localId)) {
                var cycleMin = parent.localId
                var node = byLocalId[parent.parentId]
                while (node != null && node.localId != parent.localId) {
                    if (node.localId < cycleMin) {
                        cycleMin = node.localId
                    }
                    node = byLocalId[node.parentId]
                }
                return cycleMin
            }
            current = parent
        }
        return current.localId
    }

    private fun resolveRootLocalId(
        prim: LocalScenePrim,
        byLocalId: Map<Long, LocalScenePrim>,
    ): Long {
        if (prim.parentId == 0L) return prim.localId
        val firstParent = byLocalId[prim.parentId] ?: return prim.localId
        if (firstParent.parentId == 0L) return firstParent.localId
        var current = firstParent
        val seen = HashSet<Long>(4)
        val _ = seen.add(prim.localId)
        if (!seen.add(current.localId)) {
            return current.localId
        }
        while (current.parentId != 0L) {
            val parent = byLocalId[current.parentId] ?: return current.localId
            if (!seen.add(parent.localId)) {
                var cycleMin = parent.localId
                val cycleSeen = HashSet<Long>(4)
                val _ = cycleSeen.add(parent.localId)
                var node = byLocalId[parent.parentId]
                while (node != null && cycleSeen.add(node.localId)) {
                    if (node.localId < cycleMin) {
                        cycleMin = node.localId
                    }
                    node = byLocalId[node.parentId]
                }
                return cycleMin
            }
            current = parent
        }
        return current.localId
    }

    private fun hasNonZeroMaterial(materialIds: List<UUID>): Boolean = materialIds.any { it != ZERO_UUID }

    private fun hasLegacyMaterial(textures: TextureEntry?): Boolean {
        if (textures == null) return false
        if (textures.default.materialId != FaceAppearance.NULL_ID) return true
        return textures.explicitFaces.any { faceIndex ->
            textures.face(faceIndex).materialId != FaceAppearance.NULL_ID
        }
    }

    private fun primUsesMeshAccounting(
        isMesh: Boolean,
        hasPbrMaterial: Boolean,
        hasLegacyMaterial: Boolean,
        normalizedPhysicsShapeType: Int,
    ): Boolean = isMesh ||
        hasPbrMaterial ||
        hasLegacyMaterial ||
        normalizedPhysicsShapeType != ObjectPhysicsData.PHYSICS_SHAPE_PRIM

    private fun boundingRadius(scale: Vec3): Double {
        val sx = sanitize(scale.x, MIN_SCALE, MAX_SCALE, fallback = 0.5)
        val sy = sanitize(scale.y, MIN_SCALE, MAX_SCALE, fallback = 0.5)
        val sz = sanitize(scale.z, MIN_SCALE, MAX_SCALE, fallback = 0.5)
        return 0.5 * sqrt(sx * sx + sy * sy + sz * sz)
    }

    private fun sanitizeTwist(params: PrimParams): Double {
        val t = abs(sanitize(params.twist, -1.0, 1.0))
        val tb = abs(sanitize(params.twistBegin, -1.0, 1.0))
        val delta = abs(sanitize(params.twist, -1.0, 1.0) - sanitize(params.twistBegin, -1.0, 1.0))
        return (t + tb * 0.5 + delta * 0.5).coerceIn(0.0, 2.0)
    }

    private fun sanitizeCut(begin: Float, end: Float): Double {
        val b = sanitize(begin, 0.0, 0.95)
        val e = sanitize(end, (b + 0.05).coerceAtMost(1.0), 1.0, fallback = 1.0)
        return (1.0 - (e - b).coerceIn(0.05, 1.0)).coerceIn(0.0, 0.95)
    }

    private fun sanitize(value: Float, minVal: Double, maxVal: Double, fallback: Double = 0.0): Double {
        val d = value.toDouble()
        return if (d.isFinite()) d.coerceIn(minVal, maxVal) else fallback.coerceIn(minVal, maxVal)
    }
}

package app.linkpoint.viewer.world

import app.linkpoint.core.diagnostics.*
import app.linkpoint.core.image.J2kHeader
import app.linkpoint.core.scene.*
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.ClearcoatChannelMask
import app.linkpoint.viewer.world.shared.FramePacingTelemetry
import app.linkpoint.viewer.world.shared.GpuTimingMode
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import app.linkpoint.viewer.world.shared.SharedGeometryKey
import app.linkpoint.viewer.world.shared.SharedSecondaryMaterialMapPolicy
import app.linkpoint.viewer.world.shared.SheenChannelMask
import app.linkpoint.viewer.world.shared.canPackSplitClearcoatTransforms
import app.linkpoint.viewer.world.shared.canPackSplitSheenTransforms
import com.google.android.filament.*
import java.util.UUID
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Issue #51 ("weird shader overlay on screen itself"): an all-alpha-blend
 * object (e.g. a glass sheet) whose bounds contain the camera renders as a
 * uniform tinted layer over the whole viewport. Hide such objects while the
 * camera is inside their oriented bounds; opaque objects (rooms you are
 * legitimately inside) and avatars/attachments are never hidden.
 */
internal object CameraInsideAlphaPolicy {
    private val BLEND_SHADER_PATHS = setOf(
        WorldRenderOptimization.SHADER_PATH_PRIM_BLEND,
        WorldRenderOptimization.SHADER_PATH_PRIM_LIT_BLEND,
        WorldRenderOptimization.SHADER_PATH_PRIM_BLEND_2PASS,
        WorldRenderOptimization.SHADER_PATH_PRIM_LIT_BLEND_2PASS,
        WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_BLEND,
        WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_BLEND_2PASS,
        WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROBE_BLEND,
        WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROBE_BLEND_2PASS,
        WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROJ_BLEND,
        WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROJ_BLEND_2PASS,
        WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_BLEND,
        WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_BLEND_2PASS,
        WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL3_BLEND,
        WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL3_BLEND_2PASS,
    )

    fun shouldHide(
        shaderPaths: Array<String>,
        isAvatarOrAttachment: Boolean,
        eye: Vec3,
        center: Vec3,
        halfExtents: Vec3,
        worldRot: Quat,
        nearMargin: Float = 0.05f,
    ): Boolean {
        if (isAvatarOrAttachment) return false
        if (shaderPaths.isEmpty()) return false
        if (!shaderPaths.all { it in BLEND_SHADER_PATHS || it == "hidden" }) return false
        if (shaderPaths.none { it in BLEND_SHADER_PATHS }) return false
        val local = Quat(-worldRot.x, -worldRot.y, -worldRot.z, worldRot.w).rotate(eye - center)
        return abs(local.x) <= halfExtents.x + nearMargin &&
            abs(local.y) <= halfExtents.y + nearMargin &&
            abs(local.z) <= halfExtents.z + nearMargin
    }
}

/**
 * Grouping key for Filament hardware-instanced static world objects.
 * Objects sharing geometry, resolved material instances, shadow casting, render priority, and
 * quantized 3D spatial cell can be rendered in a single
 * `RenderableManager.Builder.instances(count, instanceBuffer)` draw call while keeping union
 * culling bounds tight.
 */
data class StaticInstanceBatchKey(
    val geometryKey: SharedGeometryKey,
    val materialSignature: Int,
    val castShadows: Boolean,
    val renderPriority: Int = FilamentRenderPolicy.PRIORITY_OPAQUE_WORLD,
    val nonCasterLayer: Boolean = false,
    val hasMixedBlendCompanion: Boolean = false,
    val spatialCellX: Int = 0,
    val spatialCellY: Int = 0,
    val spatialCellZ: Int = 0,
)

/**
 * Pure-Kotlin eligibility and batch-partitioning policy for static hardware instancing.
 */
object StaticInstancingPolicy {
    const val MIN_INSTANCES_PER_BATCH = 2
    const val MAX_INSTANCES_PER_BATCH = 64
    const val VACANT_SLOT_MEMBER_ID = -1L
    const val DEFAULT_SPATIAL_CELL_METERS = 32f
    const val COARSE_SPATIAL_CELL_COORD = Int.MIN_VALUE
    const val COMPACTION_OCCUPANCY_DENOMINATOR = 2
    const val DEFAULT_COMPACTION_HYSTERESIS_PASSES = 2
    private val CAPACITY_TIERS = intArrayOf(4, 8, 12, 16, 24, 32, 48, MAX_INSTANCES_PER_BATCH)

    fun isOversizedForSpatialCell(
        boundRadius: Float,
        cellSizeMeters: Float = DEFAULT_SPATIAL_CELL_METERS,
    ): Boolean = !boundRadius.isFinite() || boundRadius > cellSizeMeters

    fun quantizeSpatialCellCoord(
        worldCoord: Float,
        cellSizeMeters: Float = DEFAULT_SPATIAL_CELL_METERS,
    ): Int {
        if (!worldCoord.isFinite() || !cellSizeMeters.isFinite() || cellSizeMeters <= 0f) return 0
        return floor(worldCoord / cellSizeMeters).toInt()
    }

    fun withSpatialCell(
        key: StaticInstanceBatchKey,
        posX: Float,
        posY: Float,
        posZ: Float,
        boundRadius: Float = 0f,
        cellSizeMeters: Float = DEFAULT_SPATIAL_CELL_METERS,
    ): StaticInstanceBatchKey {
        val cx: Int
        val cy: Int
        val cz: Int
        if (isOversizedForSpatialCell(boundRadius, cellSizeMeters)) {
            cx = COARSE_SPATIAL_CELL_COORD
            cy = COARSE_SPATIAL_CELL_COORD
            cz = COARSE_SPATIAL_CELL_COORD
        } else {
            cx = quantizeSpatialCellCoord(posX, cellSizeMeters)
            cy = quantizeSpatialCellCoord(posY, cellSizeMeters)
            cz = quantizeSpatialCellCoord(posZ, cellSizeMeters)
        }
        if (key.spatialCellX == cx && key.spatialCellY == cy && key.spatialCellZ == cz) {
            return key
        }
        return key.copy(
            spatialCellX = cx,
            spatialCellY = cy,
            spatialCellZ = cz,
        )
    }

    fun withSpatialCell(
        key: StaticInstanceBatchKey,
        pos: Vec3,
        scale: Vec3,
        localHalfExtents: Vec3,
        cellSizeMeters: Float = DEFAULT_SPATIAL_CELL_METERS,
    ): StaticInstanceBatchKey = withSpatialCell(
        key = key,
        posX = pos.x,
        posY = pos.y,
        posZ = pos.z,
        boundRadius = computeBoundRadius(abs(scale.x), abs(scale.y), abs(scale.z), localHalfExtents),
        cellSizeMeters = cellSizeMeters,
    )

    fun selectCapacityTier(
        requiredCount: Int,
        maxInstancesPerBatch: Int = MAX_INSTANCES_PER_BATCH,
    ): Int {
        val limit = maxInstancesPerBatch.coerceAtLeast(MIN_INSTANCES_PER_BATCH)
        val needed = requiredCount.coerceIn(MIN_INSTANCES_PER_BATCH, limit)
        for (tier in CAPACITY_TIERS) {
            if (tier >= needed && tier <= limit) return tier
        }
        return limit
    }

    fun writeVacantTransform(out: FloatArray, slotIndex: Int) {
        val base = slotIndex * 16
        for (k in 0 until 15) {
            out[base + k] = 0f
        }
        out[base + 15] = 1f
    }

    fun isLowOccupancyBatch(
        activeCount: Int,
        capacity: Int,
        otherVacantSlotsInKey: Int = 0,
    ): Boolean {
        if (activeCount <= 0 || capacity <= 0 || activeCount >= capacity) return false
        if (activeCount * COMPACTION_OCCUPANCY_DENOMINATOR >= capacity) return false
        return selectCapacityTier(activeCount) < capacity || otherVacantSlotsInKey >= activeCount
    }

    fun isEligibleForStaticInstancing(
        o: SimObject,
        hasOwnerAvatar: Boolean,
        hasAttachRoot: Boolean,
        isWaterHidden: Boolean,
        isAnimesh: Boolean = o.isAnimesh,
        staticInstancingSupported: Boolean = true,
        isJellyDolledAvatar: Boolean = false,
        isSelfAvatar: Boolean = false,
    ): Boolean {
        if (!staticInstancingSupported) return false
        if (o.isAvatar) {
            return isJellyDolledAvatar && !isSelfAvatar && !isWaterHidden
        }
        if (o.pcode != PCode.PRIM && !PCode.isFoliage(o.pcode)) return false
        if (hasOwnerAvatar || hasAttachRoot) return false
        if (o.flexible != null || isAnimesh) return false
        if (o.hasNonZeroKinematics()) return false
        if (isWaterHidden) return false
        if (o.reflectionProbe?.isMirror == true) return false
        if (o.textureAnim?.isEnabled == true) return false
        for (i in o.mediaTextureIds.indices) {
            if (o.mediaTextureIds[i] != FaceAppearance.NULL_ID) return false
        }
        return true
    }

    /**
     * Resolves the uniform height scale factor for a JellyDoll silhouette mesh from [avatarScaleZ],
     * matching [AvatarRig.computePoseInto]'s height clamping against [AvatarRig.REST_HEIGHT].
     */
    fun resolveJellyDollSilhouetteHeightScale(avatarScaleZ: Float): Float {
        val baseH = if (avatarScaleZ.isFinite() && avatarScaleZ > 0.2f) {
            avatarScaleZ.coerceIn(0.6f, 4.0f)
        } else {
            AvatarRig.REST_HEIGHT
        }
        return baseH / AvatarRig.REST_HEIGHT
    }

    /**
     * Extracts a pure Z-axis yaw quaternion from [rot] so standing JellyDoll silhouettes remain
     * upright while matching avatar heading.
     */
    fun resolveJellyDollSilhouetteYaw(rot: Quat): Quat {
        val sinyCosp = 2f * (rot.w * rot.z + rot.x * rot.y)
        val cosyCosp = 1f - 2f * (rot.y * rot.y + rot.z * rot.z)
        val yaw = atan2(sinyCosp, cosyCosp)
        if (!yaw.isFinite()) return Quat.IDENTITY
        val halfYaw = yaw * 0.5f
        return Quat(0f, 0f, sin(halfYaw), cos(halfYaw))
    }

    /**
     * Returns `true` only when a renderable should allocate a `SkinningBuffer` and bind avatar
     * `MorphTargetBuffer` targets. JellyDolled avatars always return `false`.
     */
    fun shouldAllocateAvatarSkinningAndMorphs(
        isAvatar: Boolean,
        isGpuSkinned: Boolean,
        boneCount: Int,
        isJellyDolled: Boolean,
    ): Boolean {
        if (isAvatar && isJellyDolled) return false
        return isGpuSkinned && boneCount > 0
    }

    /**
     * Static instancing shares a single renderable distance/bounds and a stable member slot order.
     * Any blended face (even on an otherwise opaque object) therefore needs the per-object
     * split-renderable path for back-to-front ordering against other transparent objects.
     * Opaque, alpha-masked, and hidden faces remain batchable, including per-instance tint.
     */
    fun areShaderPathsEligibleForStaticInstancing(shaderPaths: Array<String>): Boolean {
        if (shaderPaths.isEmpty()) return false
        for (path in shaderPaths) {
            if (WorldRenderOptimization.isBlendShaderPath(path)) return false
        }
        return true
    }

    /**
     * Returns `false` when [shader] resolves to a blended draw path (`BLEND_LIT` or `UNLIT_BLEND`),
     * allowing static-instance preparation to reject blended candidates before material resolution.
     */
    fun isFaceShaderEligibleForStaticInstancing(shader: WorldRenderOptimization.FilamentFaceShader): Boolean = shader != WorldRenderOptimization.FilamentFaceShader.BLEND_LIT &&
        shader != WorldRenderOptimization.FilamentFaceShader.UNLIT_BLEND

    /**
     * Returns true when [shaderPath] corresponds to a Filament prim material declaring
     * `instanced : true` and `float4 uInstanceColors[64]` so differently tinted static copies
     * can share one canonical untinted material template and upload per-instance RGBA tints.
     */
    fun supportsPerInstanceTint(shaderPath: String): Boolean = shaderPath == "prim_lit" ||
        shaderPath == "prim_lit_mask" ||
        shaderPath == WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT ||
        shaderPath == WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_MASK ||
        shaderPath == WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROBE ||
        shaderPath == WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROBE_MASK ||
        shaderPath == WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROJ ||
        shaderPath == WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROJ_MASK ||
        shaderPath == WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2 ||
        shaderPath == WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_MASK ||
        shaderPath == WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL3 ||
        shaderPath == WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL3_MASK ||
        shaderPath == "prim" ||
        shaderPath == "prim_mask"

    fun <T> partitionBatches(
        candidates: List<Pair<StaticInstanceBatchKey, T>>,
        maxInstancesPerBatch: Int = MAX_INSTANCES_PER_BATCH,
        localIdOf: ((T) -> Long)? = null,
    ): Pair<List<Pair<StaticInstanceBatchKey, List<T>>>, List<T>> {
        if (candidates.size < MIN_INSTANCES_PER_BATCH) {
            return emptyList<Pair<StaticInstanceBatchKey, List<T>>>() to candidates.map { it.second }
        }
        val grouped = LinkedHashMap<StaticInstanceBatchKey, ArrayList<T>>()
        for ((key, item) in candidates) {
            grouped.getOrPut(key) { ArrayList() }.add(item)
        }
        val entries: Iterable<Map.Entry<StaticInstanceBatchKey, ArrayList<T>>> =
            if (localIdOf != null) {
                for (items in grouped.values) {
                    items.sortBy(localIdOf)
                }
                grouped.entries.sortedWith(
                    compareBy<Map.Entry<StaticInstanceBatchKey, ArrayList<T>>> { localIdOf(it.value[0]) }
                        .thenBy { it.key.materialSignature }
                        .thenBy { it.key.renderPriority }
                        .thenBy { it.key.castShadows }
                        .thenBy { it.key.spatialCellX }
                        .thenBy { it.key.spatialCellY }
                        .thenBy { it.key.spatialCellZ },
                )
            } else {
                grouped.entries
            }
        val batches = ArrayList<Pair<StaticInstanceBatchKey, List<T>>>()
        val singletons = ArrayList<T>()
        val chunkLimit = maxInstancesPerBatch.coerceAtLeast(MIN_INSTANCES_PER_BATCH)
        for ((key, items) in entries) {
            if (items.size < MIN_INSTANCES_PER_BATCH) {
                singletons.addAll(items)
            } else {
                var offset = 0
                while (offset < items.size) {
                    val remaining = items.size - offset
                    if (remaining == 1) {
                        singletons.add(items[offset])
                        break
                    }
                    val end = minOf(offset + chunkLimit, items.size)
                    val chunkEnd = if (items.size - end == 1 && end - offset > MIN_INSTANCES_PER_BATCH) end - 1 else end
                    batches.add(key to items.subList(offset, chunkEnd))
                    offset = chunkEnd
                }
            }
        }
        if (localIdOf != null && singletons.size > 1) {
            singletons.sortBy(localIdOf)
        }
        return batches to singletons
    }

    fun <T, F, M> canReuseBatch(
        existingMemberIds: LongArray,
        existingFaces: List<F>,
        existingMaterials: List<M>,
        candidateItems: List<T>,
        candidateFaces: List<F>,
        candidateMaterials: List<M>,
        localIdOf: (T) -> Long,
    ): Boolean {
        if (existingMemberIds.size != candidateItems.size) return false
        if (existingFaces != candidateFaces) return false
        if (existingMaterials != candidateMaterials) return false
        for (idx in candidateItems.indices) {
            if (existingMemberIds[idx] != localIdOf(candidateItems[idx])) return false
        }
        return true
    }

    fun transformsDiffer(
        existingTransforms: FloatArray,
        candidateTransforms: FloatArray,
        floatCount: Int,
    ): Boolean {
        if (existingTransforms.size < floatCount || candidateTransforms.size < floatCount) return true
        for (i in 0 until floatCount) {
            if (existingTransforms[i] != candidateTransforms[i]) return true
        }
        return false
    }

    fun hasAnyReferencedTexture(
        referencedTextures: Set<UUID>,
        uploaded: Set<UUID>,
    ): Boolean {
        if (uploaded.isEmpty() || referencedTextures.isEmpty()) return false
        return if (uploaded.size <= referencedTextures.size) {
            uploaded.any { it in referencedTextures }
        } else {
            referencedTextures.any { it in uploaded }
        }
    }

    fun computeBoundRadius(
        sx: Float,
        sy: Float,
        sz: Float,
        localHalfExtents: Vec3,
    ): Float {
        val hx = sx * localHalfExtents.x
        val hy = sy * localHalfExtents.y
        val hz = sz * localHalfExtents.z
        return sqrt(hx * hx + hy * hy + hz * hz).coerceAtLeast(0.05f)
    }

    fun computeUnionBounds(
        transforms: FloatArray,
        memberBoundRadii: FloatArray,
        count: Int,
        outCenterHalfExtents: FloatArray = FloatArray(6),
        memberIds: LongArray? = null,
    ): FloatArray {
        require(count > 0) { "count must be positive" }
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var minZ = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        var maxZ = -Float.MAX_VALUE
        var activeCount = 0
        for (idx in 0 until count) {
            if (memberIds != null && memberIds[idx] == VACANT_SLOT_MEMBER_ID) continue
            val base = idx * 16
            val px = transforms[base + 12]
            val py = transforms[base + 13]
            val pz = transforms[base + 14]
            val boundRadius = memberBoundRadii[idx]
            minX = minOf(minX, px - boundRadius)
            minY = minOf(minY, py - boundRadius)
            minZ = minOf(minZ, pz - boundRadius)
            maxX = maxOf(maxX, px + boundRadius)
            maxY = maxOf(maxY, py + boundRadius)
            maxZ = maxOf(maxZ, pz + boundRadius)
            activeCount++
        }
        if (activeCount == 0) {
            outCenterHalfExtents[0] = 0f
            outCenterHalfExtents[1] = 0f
            outCenterHalfExtents[2] = 0f
            outCenterHalfExtents[3] = 0.05f
            outCenterHalfExtents[4] = 0.05f
            outCenterHalfExtents[5] = 0.05f
            return outCenterHalfExtents
        }
        outCenterHalfExtents[0] = (minX + maxX) * 0.5f
        outCenterHalfExtents[1] = (minY + maxY) * 0.5f
        outCenterHalfExtents[2] = (minZ + maxZ) * 0.5f
        outCenterHalfExtents[3] = ((maxX - minX) * 0.5f).coerceAtLeast(0.05f)
        outCenterHalfExtents[4] = ((maxY - minY) * 0.5f).coerceAtLeast(0.05f)
        outCenterHalfExtents[5] = ((maxZ - minZ) * 0.5f).coerceAtLeast(0.05f)
        return outCenterHalfExtents
    }

    const val TRANSFORM_INPUT_STRIDE = 10

    fun writeTransformInputs(
        out: FloatArray,
        index: Int,
        px: Float,
        py: Float,
        pz: Float,
        rx: Float,
        ry: Float,
        rz: Float,
        rw: Float,
        sx: Float,
        sy: Float,
        sz: Float,
    ) {
        val base = index * TRANSFORM_INPUT_STRIDE
        out[base] = px
        out[base + 1] = py
        out[base + 2] = pz
        out[base + 3] = rx
        out[base + 4] = ry
        out[base + 5] = rz
        out[base + 6] = rw
        out[base + 7] = sx
        out[base + 8] = sy
        out[base + 9] = sz
    }

    fun memberTransformInputMatches(
        stored: FloatArray,
        index: Int,
        px: Float,
        py: Float,
        pz: Float,
        rx: Float,
        ry: Float,
        rz: Float,
        rw: Float,
        sx: Float,
        sy: Float,
        sz: Float,
    ): Boolean {
        val base = index * TRANSFORM_INPUT_STRIDE
        if (base + TRANSFORM_INPUT_STRIDE > stored.size) return false
        return stored[base] == px &&
            stored[base + 1] == py &&
            stored[base + 2] == pz &&
            stored[base + 3] == rx &&
            stored[base + 4] == ry &&
            stored[base + 5] == rz &&
            stored[base + 6] == rw &&
            stored[base + 7] == sx &&
            stored[base + 8] == sy &&
            stored[base + 9] == sz
    }

    fun shouldRecomputeReusedBatchTransforms(
        anyMemberTransformChanged: Boolean,
        boundsDirty: Boolean,
    ): Boolean = anyMemberTransformChanged || boundsDirty

    fun shouldRefreshStaticSingletonTextures(
        reusedExistingDrawn: Boolean,
        reusedPreparedCandidate: Boolean,
        singletonSyncedOnce: Boolean,
        hasPendingPreviewMip: Boolean,
        highlightTransparentChanged: Boolean,
    ): Boolean {
        if (!reusedExistingDrawn) return true
        if (!reusedPreparedCandidate) return true
        if (!singletonSyncedOnce) return true
        if (hasPendingPreviewMip) return true
        if (highlightTransparentChanged) return true
        return false
    }

    private const val BATCH_BUDGET_RESERVE_DIVISOR = 4
    private const val MIN_RESERVED_BATCH_CREATIONS = 1

    fun resolveStaticSingletonCreateLimit(
        maxCreatePerSync: Int,
        instancedBatchCount: Int,
    ): Int {
        val budget = maxCreatePerSync.coerceAtLeast(0)
        if (budget == 0 || instancedBatchCount <= 0) return budget
        val reservedForBatches = minOf(
            (budget / BATCH_BUDGET_RESERVE_DIVISOR).coerceAtLeast(MIN_RESERVED_BATCH_CREATIONS),
            instancedBatchCount,
            budget,
        )
        return (budget - reservedForBatches).coerceAtLeast(0)
    }

    fun resolveMaxBatchCreations(
        maxCreatePerSync: Int,
        created: Int,
        instancedBatchCount: Int,
    ): Int {
        val budget = maxCreatePerSync.coerceAtLeast(0)
        if (budget == 0 || instancedBatchCount <= 0) return 0
        val remaining = (budget - created.coerceAtLeast(0)).coerceAtLeast(0)
        return remaining.coerceAtLeast(MIN_RESERVED_BATCH_CREATIONS)
    }

    fun resolveStaticCandidatePrepDecision(
        hasValidCachedCandidate: Boolean,
        created: Int,
        maxCreatePerSync: Int,
    ): StaticCandidatePrepDecision {
        if (hasValidCachedCandidate) return StaticCandidatePrepDecision.REUSE_CACHED
        if (created >= maxCreatePerSync) return StaticCandidatePrepDecision.DEFER_OVER_BUDGET
        return StaticCandidatePrepDecision.PREPARE_UNCACHED
    }

    fun resolveStaticBatchSyncDecision(
        canReuseExisting: Boolean,
        createdOrRebuilt: Int,
        maxBatchCreations: Int,
    ): StaticBatchSyncDecision {
        if (canReuseExisting) return StaticBatchSyncDecision.REUSE_UNCHANGED
        if (createdOrRebuilt >= maxBatchCreations) return StaticBatchSyncDecision.DEFER_OVER_BUDGET
        return StaticBatchSyncDecision.BUILD_OR_REBUILD
    }

    fun shouldRetainInactiveBatchForDeferredMembers(
        batchMemberIds: LongArray,
        deferredMemberIds: Set<Long>?,
        activeMemberIds: Set<Long>,
    ): Boolean {
        if (deferredMemberIds.isNullOrEmpty()) return false
        var hasDeferredMember = false
        for (id in batchMemberIds) {
            if (id == VACANT_SLOT_MEMBER_ID) continue
            if (id in activeMemberIds) return false
            if (id in deferredMemberIds) hasDeferredMember = true
        }
        return hasDeferredMember
    }
}

enum class StaticCandidatePrepDecision {
    REUSE_CACHED,
    PREPARE_UNCACHED,
    DEFER_OVER_BUDGET,
}

enum class StaticBatchSyncDecision {
    REUSE_UNCHANGED,
    BUILD_OR_REBUILD,
    DEFER_OVER_BUDGET,
}

internal data class StaticInstanceBatchSyncResult(
    val createdOrRebuilt: Int,
    val deferred: Boolean,
)

/**
 * Input fingerprint for a cached static-instance candidate.
 * Covers all per-object and render-policy inputs that determine material, texture, and batch resolution.
 */
data class StaticCandidateInputFingerprint(
    val sig: Int,
    val meshLod: String?,
    val castShadows: Boolean,
    val targetDim: Int,
    val allowSecondaryMaps: Boolean,
    val secondaryTargetMaxDimension: Int,
    val allowLitBlend: Boolean,
    val allowTwoPassBlend: Boolean,
    val pbrMaterialVersion: Long,
    val legacyMaterialVersion: Long,
    val localProbeId: Long = 0L,
    val allowExtendedPbr: Boolean = true,
    val allowScreenSpaceRefraction: Boolean = true,
)

data class StaticCandidateFingerprintPlan(
    val targetDim: Int,
    val fingerprint: StaticCandidateInputFingerprint,
)

fun computeStaticCandidateFingerprintPlan(
    scale: Vec3,
    localHalfExtents: Vec3,
    distMeters: Float,
    maxTextureDimension: Int,
    sig: Int,
    meshLod: String?,
    castShadows: Boolean,
    tierPolicy: RenderTierPolicy,
    budget: AdaptiveFrameGovernor.BudgetSnapshot,
    allowLitBlend: Boolean,
    allowTwoPassBlend: Boolean,
    pbrMaterialVersion: Long,
    legacyMaterialVersion: Long,
    localProbeId: Long = 0L,
    allowLitRefraction: Boolean = tierPolicy.allowScreenSpaceRefraction,
): StaticCandidateFingerprintPlan {
    val worldHalfExtents = Vec3(
        maxOf(0.04f, abs(scale.x) * localHalfExtents.x),
        maxOf(0.04f, abs(scale.y) * localHalfExtents.y),
        maxOf(0.04f, abs(scale.z) * localHalfExtents.z),
    )
    val targetDim = J2kHeader.recommendedTargetDimension(
        distanceMeters = distMeters,
        boundingRadiusMeters = worldHalfExtents.length().coerceAtLeast(0.5f),
        maxDimension = maxTextureDimension,
        discardBoost = budget.distantDiscardBoost,
        isAvatarOrAttachment = false,
    )
    val secondaryPolicy = SharedSecondaryMaterialMapPolicy.resolve(
        tierPolicy = tierPolicy,
        budget = budget,
        baseTargetDimension = targetDim,
        distanceMeters = distMeters,
        currentlyBound = false,
    )
    return StaticCandidateFingerprintPlan(
        targetDim = targetDim,
        fingerprint = StaticCandidateInputFingerprint(
            sig = sig,
            meshLod = meshLod,
            castShadows = castShadows,
            targetDim = targetDim,
            allowSecondaryMaps = secondaryPolicy.allowSecondaryMaps,
            secondaryTargetMaxDimension = secondaryPolicy.targetMaxDimension,
            allowLitBlend = allowLitBlend,
            allowTwoPassBlend = allowTwoPassBlend,
            pbrMaterialVersion = pbrMaterialVersion,
            legacyMaterialVersion = legacyMaterialVersion,
            localProbeId = localProbeId,
            allowExtendedPbr = tierPolicy.allowExtendedPbr,
            allowScreenSpaceRefraction = tierPolicy.allowScreenSpaceRefraction && allowLitRefraction,
        ),
    )
}

/**
 * Pure-Kotlin order-insensitive tracker for the active set of non-mirror local reflection probe IDs
 * (both box and spherical/ellipsoidal probes).
 *
 * Uses reusable sorted [LongArray] buffers (bounded by [LocalProbeCaptureScheduler.MAX_CACHED_STATIC_PROBES])
 * so secondary probe reordering during camera rotation and changes to mirror probes
 * do not trigger unnecessary scene syncs or static candidate cache clears.
 */
class ActiveBoxProbeSetTracker(
    maxProbes: Int = LocalProbeCaptureScheduler.MAX_CACHED_STATIC_PROBES,
) {
    private var currentIds = LongArray(maxProbes.coerceAtLeast(1))
    private var currentCount = 0
    private var scratchIds = LongArray(maxProbes.coerceAtLeast(1))

    /** Number of active non-mirror local reflection probes currently tracked. */
    val activeBoxProbeCount: Int get() = currentCount

    /**
     * Updates the tracked unordered set of active non-mirror local probe IDs from [activeProbes].
     * Returns `true` only when membership changes (addition or removal of a non-mirror box or spherical probe).
     */
    fun updateFromActiveProbes(activeProbes: List<SimObject>): Boolean {
        var nextCount = 0
        for (i in activeProbes.indices) {
            val obj = activeProbes[i]
            val probe = obj.reflectionProbe ?: continue
            if (probe.isMirror) continue
            val id = obj.localId
            var duplicate = false
            for (j in 0 until nextCount) {
                if (scratchIds[j] == id) {
                    duplicate = true
                    break
                }
            }
            if (duplicate) continue
            if (nextCount >= scratchIds.size) {
                val newCap = scratchIds.size * 2
                scratchIds = scratchIds.copyOf(newCap)
                currentIds = currentIds.copyOf(newCap)
            }
            // Insertion sort into scratchIds[0..nextCount] in ascending order.
            var insertAt = nextCount
            while (insertAt > 0 && scratchIds[insertAt - 1] > id) {
                scratchIds[insertAt] = scratchIds[insertAt - 1]
                insertAt--
            }
            scratchIds[insertAt] = id
            nextCount++
        }

        if (nextCount == currentCount) {
            var same = true
            for (i in 0 until nextCount) {
                if (currentIds[i] != scratchIds[i]) {
                    same = false
                    break
                }
            }
            if (same) return false
        }

        for (i in 0 until nextCount) {
            currentIds[i] = scratchIds[i]
        }
        currentCount = nextCount
        return true
    }

    fun reset() {
        currentCount = 0
    }
}

/**
 * Pure-Kotlin per-object prepared static-candidate cache with a reverse texture UUID index
 * and targeted texture/material invalidation.
 */
class PreparedStaticCandidateCache<V> {
    private class Entry<V>(
        val value: V,
        val fingerprint: StaticCandidateInputFingerprint,
        val referencedTextures: Set<UUID>,
        val hasPreviewMip: Boolean,
        val hasUnresolvedPbrMaterial: Boolean,
        val hasUnresolvedLegacyMaterial: Boolean,
        val usesSecondaryMaterialMaps: Boolean = true,
        var dirty: Boolean = false,
    )

    private val entries = HashMap<Long, Entry<V>>()
    private val textureToLocalIds = HashMap<UUID, HashSet<Long>>()

    val size: Int
        get() = entries.size

    val indexedTextureCount: Int
        get() = textureToLocalIds.size

    fun peek(localId: Long): V? = entries[localId]?.value

    fun forEachValue(action: (V) -> Unit) {
        for (entry in entries.values) {
            action(entry.value)
        }
    }

    fun isDirty(localId: Long): Boolean = entries[localId]?.dirty == true

    fun getIfValid(
        localId: Long,
        fingerprint: StaticCandidateInputFingerprint,
        validateValue: (V) -> Boolean = { true },
    ): V? {
        val entry = entries[localId] ?: return null
        if (entry.dirty || entry.hasPreviewMip) return null
        val cachedFp = entry.fingerprint
        if (cachedFp.sig != fingerprint.sig) return null
        if (cachedFp.meshLod != fingerprint.meshLod) return null
        if (cachedFp.castShadows != fingerprint.castShadows) return null
        if (cachedFp.targetDim != fingerprint.targetDim) return null
        if (entry.usesSecondaryMaterialMaps) {
            if (cachedFp.allowSecondaryMaps != fingerprint.allowSecondaryMaps) return null
            if (cachedFp.secondaryTargetMaxDimension != fingerprint.secondaryTargetMaxDimension) return null
        }
        if (cachedFp.allowLitBlend != fingerprint.allowLitBlend) return null
        if (cachedFp.allowTwoPassBlend != fingerprint.allowTwoPassBlend) return null
        if (cachedFp.localProbeId != fingerprint.localProbeId) return null
        if (entry.hasUnresolvedPbrMaterial && cachedFp.pbrMaterialVersion != fingerprint.pbrMaterialVersion) return null
        if (entry.hasUnresolvedLegacyMaterial && cachedFp.legacyMaterialVersion != fingerprint.legacyMaterialVersion) return null
        if (!validateValue(entry.value)) return null
        return entry.value
    }

    fun put(
        localId: Long,
        value: V,
        fingerprint: StaticCandidateInputFingerprint,
        referencedTextures: Set<UUID>,
        hasPreviewMip: Boolean,
        hasUnresolvedPbrMaterial: Boolean,
        hasUnresolvedLegacyMaterial: Boolean,
        usesSecondaryMaterialMaps: Boolean = true,
    ) {
        val prev = entries[localId]
        if (prev != null) {
            unlinkTextures(localId, prev.referencedTextures)
        }
        val entry = Entry(
            value = value,
            fingerprint = fingerprint,
            referencedTextures = referencedTextures,
            hasPreviewMip = hasPreviewMip,
            hasUnresolvedPbrMaterial = hasUnresolvedPbrMaterial,
            hasUnresolvedLegacyMaterial = hasUnresolvedLegacyMaterial,
            usesSecondaryMaterialMaps = usesSecondaryMaterialMaps,
            dirty = false,
        )
        entries[localId] = entry
        for (texId in referencedTextures) {
            textureToLocalIds.getOrPut(texId) { HashSet() } += localId
        }
    }

    fun markDirtyForTexture(textureId: UUID): Int {
        val ids = textureToLocalIds[textureId] ?: return 0
        var marked = 0
        for (id in ids) {
            val entry = entries[id] ?: continue
            if (!entry.dirty) {
                entry.dirty = true
                marked++
            }
        }
        return marked
    }

    fun markDirtyForTextures(textureIds: Set<UUID>): Int {
        if (textureIds.isEmpty() || textureToLocalIds.isEmpty()) return 0
        var marked = 0
        for (texId in textureIds) {
            marked += markDirtyForTexture(texId)
        }
        return marked
    }

    fun pruneNotIn(visibleLocalIds: Set<Long>): Int {
        if (entries.isEmpty()) return 0
        var removed = 0
        val it = entries.entries.iterator()
        while (it.hasNext()) {
            val e = it.next()
            if (e.key !in visibleLocalIds) {
                unlinkTextures(e.key, e.value.referencedTextures)
                it.remove()
                removed++
            }
        }
        return removed
    }

    fun remove(localId: Long): Boolean {
        val prev = entries.remove(localId) ?: return false
        unlinkTextures(localId, prev.referencedTextures)
        return true
    }

    fun removeWhere(predicate: (V) -> Boolean): Int {
        if (entries.isEmpty()) return 0
        var removed = 0
        val it = entries.entries.iterator()
        while (it.hasNext()) {
            val e = it.next()
            if (predicate(e.value.value)) {
                unlinkTextures(e.key, e.value.referencedTextures)
                it.remove()
                removed++
            }
        }
        return removed
    }

    fun clear() {
        entries.clear()
        textureToLocalIds.clear()
    }

    private fun unlinkTextures(localId: Long, textures: Set<UUID>) {
        for (texId in textures) {
            val ids = textureToLocalIds[texId] ?: continue
            ids -= localId
            if (ids.isEmpty()) {
                val _ = textureToLocalIds.remove(texId)
            }
        }
    }
}

/**
 * Pure-Kotlin batch state needed to stage per-member static-instance transforms and flush
 * dirty batches once per frame.
 */
interface StaticInstanceDirtyBatch {
    val memberCount: Int
    val memberIds: LongArray?
        get() = null
    val transforms: FloatArray
    val memberBoundRadii: FloatArray
    val localHalfExtents: Vec3
    var transformsDirty: Boolean
    var boundsDirty: Boolean
}

/**
 * Stages per-member static-instance transform updates in CPU memory and coalesces GPU
 * transform uploads and union-bounds recomputations to at most one flush per dirty batch
 * per frame (O(K + N) instead of O(K * N)).
 */
class StaticInstanceDirtyBatchCoordinator<B : StaticInstanceDirtyBatch> {
    @PublishedApi internal val dirtyBatches = ArrayList<B>()
    private val scratchTx = FloatArray(16)

    @PublishedApi internal val scratchUnionBounds = FloatArray(6)

    val dirtyBatchCount: Int
        get() = dirtyBatches.size

    fun markDirty(batch: B) {
        if (!batch.transformsDirty && !batch.boundsDirty) {
            val _ = dirtyBatches.add(batch)
        }
        batch.transformsDirty = true
        batch.boundsDirty = true
    }

    fun removeDirtyBatchesWhere(predicate: (B) -> Boolean) {
        if (dirtyBatches.isEmpty()) return
        var writeIdx = 0
        for (i in dirtyBatches.indices) {
            val batch = dirtyBatches[i]
            if (predicate(batch)) {
                batch.transformsDirty = false
                batch.boundsDirty = false
            } else {
                dirtyBatches[writeIdx++] = batch
            }
        }
        while (dirtyBatches.size > writeIdx) {
            val _ = dirtyBatches.removeAt(dirtyBatches.size - 1)
        }
    }

    fun stageMemberTransform(
        batch: B,
        memberIndex: Int,
        posX: Float,
        posY: Float,
        posZ: Float,
        rotX: Float,
        rotY: Float,
        rotZ: Float,
        rotW: Float,
        scaleX: Float,
        scaleY: Float,
        scaleZ: Float,
    ): Boolean {
        val ids = batch.memberIds
        if (ids != null && (memberIndex !in ids.indices || ids[memberIndex] == StaticInstancingPolicy.VACANT_SLOT_MEMBER_ID)) {
            return false
        }
        val _ = Geometry.transform(posX, posY, posZ, rotX, rotY, rotZ, rotW, scaleX, scaleY, scaleZ, out = scratchTx)
        val base = memberIndex * 16
        var changed = false
        for (k in 0 until 16) {
            if (batch.transforms[base + k] != scratchTx[k]) {
                changed = true
                break
            }
        }
        if (!changed) return false
        val newR = StaticInstancingPolicy.computeBoundRadius(scaleX, scaleY, scaleZ, batch.localHalfExtents)
        scratchTx.copyInto(batch.transforms, destinationOffset = base, startIndex = 0, endIndex = 16)
        batch.memberBoundRadii[memberIndex] = newR
        markDirty(batch)
        return true
    }

    inline fun flushDirtyBatches(
        onUploadTransforms: (batch: B) -> Unit,
        onUpdateBounds: (batch: B, bounds: FloatArray) -> Unit,
    ): Int {
        val count = dirtyBatches.size
        if (count == 0) return 0
        var flushed = 0
        for (i in 0 until count) {
            val batch = dirtyBatches[i]
            val hadDirty = batch.transformsDirty || batch.boundsDirty
            if (batch.transformsDirty) {
                onUploadTransforms(batch)
                batch.transformsDirty = false
            }
            if (batch.boundsDirty) {
                val bounds = StaticInstancingPolicy.computeUnionBounds(
                    transforms = batch.transforms,
                    memberBoundRadii = batch.memberBoundRadii,
                    count = batch.memberCount,
                    outCenterHalfExtents = scratchUnionBounds,
                    memberIds = batch.memberIds,
                )
                onUpdateBounds(batch, bounds)
                batch.boundsDirty = false
            }
            if (hadDirty) flushed++
        }
        dirtyBatches.clear()
        return flushed
    }

    fun clearDirtyBatches() {
        for (i in dirtyBatches.indices) {
            val batch = dirtyBatches[i]
            batch.transformsDirty = false
            batch.boundsDirty = false
        }
        dirtyBatches.clear()
    }
}

/**
 * Pure-Kotlin non-destructive replacement and static-instancing LOD fallback policy shared by
 * Filament ([WorldRenderer]) and OpenGL ES ([app.linkpoint.viewer.world.gles.GlesWorldRenderer]).
 */
internal object DrawnRetentionPolicy {
    /**
     * Resolves the active drawn object for a sync pass without tearing down [existing] until
     * [created] is below [maxCreatePerSync] and [buildReplacement] returns a non-null replacement.
     */
    inline fun <T : Any> resolveDrawn(
        existing: T?,
        signatureMatches: Boolean,
        created: Int,
        maxCreatePerSync: Int,
        onCapDeferred: () -> Unit,
        buildReplacement: () -> T?,
        onReplace: (old: T?, replacement: T) -> Unit,
    ): T? {
        if (existing != null && signatureMatches) {
            return existing
        }
        if (created >= maxCreatePerSync) {
            onCapDeferred()
            return existing
        }
        val replacement = buildReplacement()
        if (replacement != null) {
            onReplace(existing, replacement)
            return replacement
        }
        return existing
    }

    /**
     * Resolves static-instancing faces for [requestedMeshLod], falling back to [currentMeshLod]
     * while the newly requested LOD decodes asynchronously, or retaining an existing drawn entity
     * when cached faces for [currentMeshLod] are unavailable.
     */
    inline fun <F : Any> resolveStaticInstancingFaces(
        requestedFaces: F?,
        requestedMeshLod: String?,
        currentMeshLod: String?,
        hasExistingDrawn: Boolean,
        onRequestedMissing: () -> Unit,
        facesForFallbackLod: (fallbackLod: String) -> F?,
        onFallbackResolved: (fallbackLod: String) -> Unit,
        onKeepExistingDrawn: () -> Unit,
    ): F? {
        if (requestedFaces != null) return requestedFaces
        onRequestedMissing()
        if (currentMeshLod != null && currentMeshLod != requestedMeshLod) {
            val fallbackFaces = facesForFallbackLod(currentMeshLod)
            if (fallbackFaces != null) {
                onFallbackResolved(currentMeshLod)
                return fallbackFaces
            }
        }
        if (hasExistingDrawn) {
            onKeepExistingDrawn()
        }
        return null
    }
}

/**
 * Pure-Kotlin post-frame governor and telemetry reconciliation shared between primary [WorldRenderer.doFrame]
 * and Theater Mode [WorldRenderer.renderExternalOnlyFrame].
 */
internal object PostFrameGovernorReconciliation {
    inline fun apply(
        frameResult: SharedFramePacingCoordinator.FrameCompletionResult,
        lastBudgetAllowSecondaryMaps: Boolean,
        onVsyncDirty: () -> Unit,
        onDynamicResDirty: () -> Unit,
        onSunShadowsDirty: () -> Unit,
        onQualityPostDirty: () -> Unit,
        onSecondaryMaterialMapsChanged: (allowSecondaryMaterialMaps: Boolean) -> Unit,
        onBudgetTierChanged: () -> Unit = {},
        lastBudgetAllowAvatarSecondaryMaps: Boolean = lastBudgetAllowSecondaryMaps,
        onAvatarSecondaryMaterialMapsChanged: (allowAvatarSecondaryMaterialMaps: Boolean) -> Unit = {},
    ) {
        if (frameResult.vsyncDirty) {
            onVsyncDirty()
        }
        if (frameResult.renderScaleDirty) {
            onDynamicResDirty()
        }
        if (frameResult.shadowsDirty) {
            onSunShadowsDirty()
        }
        if (frameResult.postProcessingDirty) {
            onQualityPostDirty()
        }
        if (frameResult.budgetTierChanged) {
            onBudgetTierChanged()
        }
        val allowSecondaryMaps = frameResult.budget.allowSecondaryMaterialMaps
        if (allowSecondaryMaps != lastBudgetAllowSecondaryMaps) {
            onSecondaryMaterialMapsChanged(allowSecondaryMaps)
        }
        val allowAvatarSecondaryMaps = frameResult.budget.allowAvatarSecondaryMaterialMaps
        if (allowAvatarSecondaryMaps != lastBudgetAllowAvatarSecondaryMaps) {
            onAvatarSecondaryMaterialMapsChanged(allowAvatarSecondaryMaps)
        }
    }

    fun targetFrameIntervalNanos(targetFps: Float): Long {
        val safeFps = if (targetFps.isFinite()) targetFps.coerceIn(24f, 144f) else 60f
        return (1_000_000_000.0 / safeFps).toLong()
    }

    fun recordRenderedTelemetry(
        frameTelemetry: FramePacingTelemetry,
        frameResult: SharedFramePacingCoordinator.FrameCompletionResult,
        syncNanos: Long,
        avatarSkinNanos: Long,
        uiNanos: Long,
        swapNanos: Long,
        drawCalls: Int,
        triangleCount: Int,
        textureBytes: Long,
        geometryBytes: Long,
        shadowBufferBytes: Long,
        gpuWaitNanos: Long = frameResult.measuredGpuDurationNanos,
        drainedGpuDurationsNanos: LongArray? = null,
        drainedGpuDurationCount: Int = 0,
        offscreenDrawCalls: Int = 0,
        offscreenTriangleCount: Int = 0,
    ) {
        frameTelemetry.recordRenderLoopFrame(
            frameDurationNanos = frameResult.effectiveFrameDurationNanos,
            deadlineMissed = frameResult.deadlineMissed,
            syncNanos = syncNanos,
            avatarSkinNanos = avatarSkinNanos,
            uiNanos = uiNanos,
            swapNanos = swapNanos,
            drawCalls = drawCalls,
            triangleCount = triangleCount,
            textureBytes = textureBytes,
            geometryBytes = geometryBytes,
            shadowBufferBytes = shadowBufferBytes,
            cpuWorkNanos = frameResult.adpfCpuDurationNanos,
            gpuWaitNanos = if (drainedGpuDurationsNanos != null && drainedGpuDurationCount > 0) {
                FramePacingTelemetry.UNMEASURED_DURATION_NS
            } else if (gpuWaitNanos > 0L) {
                gpuWaitNanos
            } else {
                FramePacingTelemetry.UNMEASURED_DURATION_NS
            },
            gpuSamplesNanos = drainedGpuDurationsNanos,
            gpuSampleCount = drainedGpuDurationCount,
            offscreenDrawCalls = offscreenDrawCalls,
            offscreenTriangleCount = offscreenTriangleCount,
        )
    }

    fun recordSkippedTelemetry(
        frameTelemetry: FramePacingTelemetry,
        targetFps: Float,
        workNanos: Long,
    ) {
        frameTelemetry.recordSkippedFrame(
            targetFrameIntervalNanos = targetFrameIntervalNanos(targetFps),
            workNanos = workNanos,
        )
    }
}

internal data class ExtendedPbrPlan(
    val clearcoatId: UUID? = null,
    val clearcoatKhr: TextureTransform? = null,
    val clearcoatRoughnessId: UUID? = null,
    val clearcoatRoughnessKhr: TextureTransform? = null,
    val clearcoatNeedsPacked: Boolean = false,
    val clearcoatChannelMask: Float = 0f,
    val clearcoatNormalId: UUID? = null,
    val clearcoatNormalKhr: TextureTransform? = null,
    val sheenId: UUID? = null,
    val sheenKhr: TextureTransform? = null,
    val sheenRoughnessId: UUID? = null,
    val sheenRoughnessKhr: TextureTransform? = null,
    val sheenNeedsPacked: Boolean = false,
    val sheenChannelMask: Float = 0f,
    val sheenUsesSrgb: Boolean = false,
    val anisotropyId: UUID? = null,
    val anisotropyKhr: TextureTransform? = null,
    val iridescenceId: UUID? = null,
    val iridescenceKhr: TextureTransform? = null,
    val iridescenceThicknessId: UUID? = null,
    val iridescenceThicknessKhr: TextureTransform? = null,
    val diffuseTransmissionId: UUID? = null,
    val diffuseTransmissionKhr: TextureTransform? = null,
    val diffuseTransmissionColorId: UUID? = null,
    val diffuseTransmissionColorKhr: TextureTransform? = null,
) {
    val hasAnyId: Boolean
        get() = clearcoatId != null ||
            clearcoatRoughnessId != null ||
            clearcoatNormalId != null ||
            sheenId != null ||
            sheenRoughnessId != null ||
            anisotropyId != null ||
            iridescenceId != null ||
            iridescenceThicknessId != null ||
            diffuseTransmissionId != null ||
            diffuseTransmissionColorId != null
}

/**
 * Resolves the packed extended PBR texture plan (clearcoat, sheen, anisotropy, iridescence, and
 * diffuse transmission) for a face using [resolveSlotId] to map each [TextureSlot] to a resolved
 * texture [UUID].
 *
 * Short-circuits before invoking [resolveSlotId] when [pbr] is `null`, [allowExtendedPbr] is
 * `false`, [ResolvedPbr.hasExtendedPbrTextures] is `false`, or [ResolvedPbr.legacySpecular] is
 * non-null.
 */
internal inline fun resolveExtendedPbrPlan(
    pbr: ResolvedPbr?,
    allowExtendedPbr: Boolean,
    resolveSlotId: (ResolvedPbr, TextureSlot) -> UUID?,
): ExtendedPbrPlan {
    if (pbr == null || !allowExtendedPbr || !pbr.hasExtendedPbrTextures || pbr.legacySpecular != null) {
        return ExtendedPbrPlan()
    }
    val iridId = resolveSlotId(pbr, TextureSlot.IRIDESCENCE)
    val iridKhr = if (iridId != null) pbr.transforms[TextureSlot.IRIDESCENCE] else null
    val iridThickId = resolveSlotId(pbr, TextureSlot.IRIDESCENCE_THICKNESS)
    val iridThickKhr = if (iridThickId != null) pbr.transforms[TextureSlot.IRIDESCENCE_THICKNESS] else null
    val hasIridescenceMap = iridId != null || iridThickId != null
    val ccId = resolveSlotId(pbr, TextureSlot.CLEARCOAT)
    val ccRoughId = resolveSlotId(pbr, TextureSlot.CLEARCOAT_ROUGHNESS)
    val ccKhr = pbr.transforms[TextureSlot.CLEARCOAT] ?: TextureTransform()
    val ccRoughKhr = pbr.transforms[TextureSlot.CLEARCOAT_ROUGHNESS] ?: TextureTransform()
    val clearcoatId: UUID?
    val clearcoatKhr: TextureTransform?
    val clearcoatRoughnessId: UUID?
    val clearcoatRoughnessKhr: TextureTransform?
    val clearcoatNeedsPacked: Boolean
    val clearcoatChannelMask: Float
    when {
        ccId != null && ccId == ccRoughId && ccKhr == ccRoughKhr -> {
            clearcoatId = ccId
            clearcoatKhr = ccKhr
            clearcoatRoughnessId = null
            clearcoatRoughnessKhr = null
            clearcoatNeedsPacked = false
            clearcoatChannelMask = ClearcoatChannelMask.CLEARCOAT_AND_ROUGHNESS
        }

        !hasIridescenceMap && ccId != null && ccRoughId != null && canPackSplitClearcoatTransforms(ccKhr, ccRoughKhr) -> {
            clearcoatId = ccId
            clearcoatKhr = ccKhr
            clearcoatRoughnessId = ccRoughId
            clearcoatRoughnessKhr = ccRoughKhr
            clearcoatNeedsPacked = true
            clearcoatChannelMask = ClearcoatChannelMask.CLEARCOAT_AND_ROUGHNESS
        }

        ccId != null -> {
            clearcoatId = ccId
            clearcoatKhr = ccKhr
            clearcoatRoughnessId = null
            clearcoatRoughnessKhr = null
            clearcoatNeedsPacked = false
            clearcoatChannelMask = ClearcoatChannelMask.CLEARCOAT
        }

        ccRoughId != null -> {
            clearcoatId = ccRoughId
            clearcoatKhr = ccRoughKhr
            clearcoatRoughnessId = null
            clearcoatRoughnessKhr = null
            clearcoatNeedsPacked = false
            clearcoatChannelMask = ClearcoatChannelMask.CLEARCOAT_ROUGHNESS
        }

        else -> {
            clearcoatId = null
            clearcoatKhr = null
            clearcoatRoughnessId = null
            clearcoatRoughnessKhr = null
            clearcoatNeedsPacked = false
            clearcoatChannelMask = ClearcoatChannelMask.NONE
        }
    }
    val ccNormalId = resolveSlotId(pbr, TextureSlot.CLEARCOAT_NORMAL)
    val ccNormalKhr = if (ccNormalId != null) pbr.transforms[TextureSlot.CLEARCOAT_NORMAL] else null
    val shColorId = resolveSlotId(pbr, TextureSlot.SHEEN_COLOR)
    val shRoughId = resolveSlotId(pbr, TextureSlot.SHEEN_ROUGHNESS)
    val shColorKhr = pbr.transforms[TextureSlot.SHEEN_COLOR] ?: TextureTransform()
    val shRoughKhr = pbr.transforms[TextureSlot.SHEEN_ROUGHNESS] ?: TextureTransform()
    val sheenId: UUID?
    val sheenKhr: TextureTransform?
    val sheenRoughnessId: UUID?
    val sheenRoughnessKhr: TextureTransform?
    val sheenNeedsPacked: Boolean
    val sheenChannelMask: Float
    val sheenUsesSrgb: Boolean
    when {
        shColorId != null && shColorId == shRoughId && shColorKhr == shRoughKhr -> {
            sheenId = shColorId
            sheenKhr = shColorKhr
            sheenRoughnessId = null
            sheenRoughnessKhr = null
            sheenNeedsPacked = false
            sheenChannelMask = SheenChannelMask.SHEEN_COLOR_AND_ROUGHNESS
            sheenUsesSrgb = true
        }

        shColorId != null && shRoughId != null && canPackSplitSheenTransforms(shColorKhr, shRoughKhr) -> {
            sheenId = shColorId
            sheenKhr = shColorKhr
            sheenRoughnessId = shRoughId
            sheenRoughnessKhr = shRoughKhr
            sheenNeedsPacked = true
            sheenChannelMask = SheenChannelMask.SHEEN_COLOR_AND_ROUGHNESS
            sheenUsesSrgb = true
        }

        shColorId != null -> {
            sheenId = shColorId
            sheenKhr = shColorKhr
            sheenRoughnessId = null
            sheenRoughnessKhr = null
            sheenNeedsPacked = false
            sheenChannelMask = SheenChannelMask.SHEEN_COLOR
            sheenUsesSrgb = true
        }

        shRoughId != null -> {
            sheenId = shRoughId
            sheenKhr = shRoughKhr
            sheenRoughnessId = null
            sheenRoughnessKhr = null
            sheenNeedsPacked = false
            sheenChannelMask = SheenChannelMask.SHEEN_ROUGHNESS
            sheenUsesSrgb = false
        }

        else -> {
            sheenId = null
            sheenKhr = null
            sheenRoughnessId = null
            sheenRoughnessKhr = null
            sheenNeedsPacked = false
            sheenChannelMask = SheenChannelMask.NONE
            sheenUsesSrgb = false
        }
    }
    val anisoId = resolveSlotId(pbr, TextureSlot.ANISOTROPY)
    val anisoKhr = if (anisoId != null) pbr.transforms[TextureSlot.ANISOTROPY] else null
    val dtId = resolveSlotId(pbr, TextureSlot.DIFFUSE_TRANSMISSION)
    val dtKhr = if (dtId != null) pbr.transforms[TextureSlot.DIFFUSE_TRANSMISSION] else null
    val dtColorId = resolveSlotId(pbr, TextureSlot.DIFFUSE_TRANSMISSION_COLOR)
    val dtColorKhr = if (dtColorId != null) pbr.transforms[TextureSlot.DIFFUSE_TRANSMISSION_COLOR] else null
    return ExtendedPbrPlan(
        clearcoatId = clearcoatId,
        clearcoatKhr = clearcoatKhr,
        clearcoatRoughnessId = clearcoatRoughnessId,
        clearcoatRoughnessKhr = clearcoatRoughnessKhr,
        clearcoatNeedsPacked = clearcoatNeedsPacked,
        clearcoatChannelMask = clearcoatChannelMask,
        clearcoatNormalId = ccNormalId,
        clearcoatNormalKhr = ccNormalKhr,
        sheenId = sheenId,
        sheenKhr = sheenKhr,
        sheenRoughnessId = sheenRoughnessId,
        sheenRoughnessKhr = sheenRoughnessKhr,
        sheenNeedsPacked = sheenNeedsPacked,
        sheenChannelMask = sheenChannelMask,
        sheenUsesSrgb = sheenUsesSrgb,
        anisotropyId = anisoId,
        anisotropyKhr = anisoKhr,
        iridescenceId = iridId,
        iridescenceKhr = iridKhr,
        iridescenceThicknessId = iridThickId,
        iridescenceThicknessKhr = iridThickKhr,
        diffuseTransmissionId = dtId,
        diffuseTransmissionKhr = dtKhr,
        diffuseTransmissionColorId = dtColorId,
        diffuseTransmissionColorKhr = dtColorKhr,
    )
}

internal data class ResolvedExtendedPbrTextures(
    val clearcoatTex: GpuTexture? = null,
    val clearcoatTextureOverride: Texture? = null,
    val clearcoatKhr: TextureTransform? = null,
    val clearcoatChannelMask: Float = 0f,
    val clearcoatUsingPackedRg: Boolean = false,
    val clearcoatRoughnessResident: Boolean = false,
    val clearcoatNormalTex: GpuTexture? = null,
    val clearcoatNormalKhr: TextureTransform? = null,
    val sheenTex: GpuTexture? = null,
    val sheenTextureOverride: Texture? = null,
    val sheenRequiresShaderSrgbDecodeOverride: Boolean? = null,
    val sheenKhr: TextureTransform? = null,
    val sheenChannelMask: Float = 0f,
    val sheenUsesSrgb: Boolean = false,
    val sheenUsingPackedRgba: Boolean = false,
    val sheenRoughnessResident: Boolean = false,
    val anisotropyTex: GpuTexture? = null,
    val anisotropyKhr: TextureTransform? = null,
    val iridescenceKhr: TextureTransform? = null,
    val iridescenceChannelMask: Float = 0f,
    val clearcoatIridescencePacked: Boolean = false,
    val iridescenceRawTex: GpuTexture? = null,
    val iridescenceThicknessRawTex: GpuTexture? = null,
    val diffuseTransmissionKhr: TextureTransform? = null,
    val diffuseTransmissionChannelMask: Float = 0f,
    val diffuseTransmissionPacked: Boolean = false,
    val diffuseTransmissionRawTex: GpuTexture? = null,
    val diffuseTransmissionColorRawTex: GpuTexture? = null,
) {
    val hasAnyTexture: Boolean
        get() = clearcoatTex != null ||
            clearcoatTextureOverride != null ||
            clearcoatNormalTex != null ||
            sheenTex != null ||
            sheenTextureOverride != null ||
            anisotropyTex != null

    val hasPreviewMip: Boolean
        get() = clearcoatTex?.isPreviewMip == true ||
            clearcoatNormalTex?.isPreviewMip == true ||
            sheenTex?.isPreviewMip == true ||
            anisotropyTex?.isPreviewMip == true ||
            iridescenceRawTex?.isPreviewMip == true ||
            iridescenceThicknessRawTex?.isPreviewMip == true ||
            diffuseTransmissionRawTex?.isPreviewMip == true ||
            diffuseTransmissionColorRawTex?.isPreviewMip == true
}

/**
 * Resolves the [GpuTimingMode] for Filament render loops: hardware GPUs with native completion
 * callbacks enabled use [GpuTimingMode.COMPENSATED_SWAP_COMPLETION] so V-Sync-compensated GPU
 * completion durations feed ADPF and [AdaptiveFrameGovernor], while software OpenGL ES renderers
 * or disabled native callbacks keep [GpuTimingMode.SWAP_COMPLETION_WALL_TIME].
 */
internal fun resolveFilamentGpuTimingMode(
    useNativeCompletionCallback: Boolean,
    isSoftwareGlRenderer: Boolean,
): GpuTimingMode = if (useNativeCompletionCallback && !isSoftwareGlRenderer) {
    GpuTimingMode.COMPENSATED_SWAP_COMPLETION
} else {
    GpuTimingMode.SWAP_COMPLETION_WALL_TIME
}

/**
 * Resolves the [FramePerformanceTelemetry.gpuDurationSource] label for Filament: hardware GPU and
 * Vulkan paths use [FramePerformanceTelemetry.GPU_SOURCE_FILAMENT_SWAPCHAIN_COMPLETION_WALL_TIME]
 * from `SwapChain.setFrameCompletedCallback`, while software OpenGL ES renderers (where
 * [useNativeCompletionCallback] is `false`) report a labeled swap-phase wall fallback via
 * [FramePerformanceTelemetry.GPU_SOURCE_FILAMENT_SWAP_PHASE_WALL_FALLBACK].
 */
internal fun resolveFilamentGpuDurationSource(
    useNativeCompletionCallback: Boolean,
): String = if (useNativeCompletionCallback) {
    FramePerformanceTelemetry.GPU_SOURCE_FILAMENT_SWAPCHAIN_COMPLETION_WALL_TIME
} else {
    FramePerformanceTelemetry.GPU_SOURCE_FILAMENT_SWAP_PHASE_WALL_FALLBACK
}

/**
 * Resolves the measured GPU duration sample for a completed Filament frame without allocating.
 *
 * Native mode returns only the latest drained swapchain completion sample (or
 * [SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS] before a callback).
 * Secondary endFrame submission wall time cannot be added to, or impersonate, a completion.
 * Software GLES fallback uses [swapPhaseNanos], the total labeled submission wall time.
 */
internal fun resolveFilamentMeasuredGpuDurationNanos(
    useNativeCompletionCallback: Boolean,
    drainedGpuCount: Int,
    drainedGpuDurationsScratch: LongArray,
    swapPhaseNanos: Long,
): Long = if (useNativeCompletionCallback) {
    if (drainedGpuCount > 0) {
        drainedGpuDurationsScratch[drainedGpuCount - 1]
    } else {
        SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS
    }
} else if (swapPhaseNanos > 0L) {
    swapPhaseNanos
} else {
    SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS
}

/** Reuse a recent native completion for pacing only, without creating a new telemetry sample. */
internal inline fun resolveFilamentPacingGpuDurationNanos(
    useNativeCompletionCallback: Boolean,
    drainedGpuCount: Int,
    freshGpuDurationNanos: Long,
    latestNativeGpuDurationNanos: () -> Long,
): Long = if (useNativeCompletionCallback && drainedGpuCount == 0) {
    latestNativeGpuDurationNanos()
} else {
    freshGpuDurationNanos
}

/**
 * Unified Filament tracked GPU texture memory accounting in bytes, including diffuse/PBR textures,
 * media textures, split-specular cache, split-transmission-thickness cache, and terrain textures.
 */
internal fun computeTrackedGpuTextureBytes(
    textureBytesUsed: Long,
    mediaTextureBytesUsed: Long,
    splitSpecularBytes: Long,
    splitTransmissionThicknessBytes: Long,
    terrainTextureBytes: Long,
    ormRepackBytes: Long = 0L,
    splitClearcoatBytes: Long = 0L,
    splitSheenBytes: Long = 0L,
): Long = textureBytesUsed.coerceAtLeast(0L) +
    mediaTextureBytesUsed.coerceAtLeast(0L) +
    splitSpecularBytes.coerceAtLeast(0L) +
    splitTransmissionThicknessBytes.coerceAtLeast(0L) +
    ormRepackBytes.coerceAtLeast(0L) +
    splitClearcoatBytes.coerceAtLeast(0L) +
    splitSheenBytes.coerceAtLeast(0L) +
    terrainTextureBytes.coerceAtLeast(0L)

/**
 * Pure-Kotlin coordination helpers for propagating per-frame GPU texture upload drains across
 * frame updates, scene-sync entry, static batch invalidation, and drawn material refreshes.
 */
internal object TextureUploadPropagationPolicy {
    /**
     * Merges up to three per-frame upload drain sets without allocating a new [HashSet] when zero
     * or only one drain set is non-empty.
     */
    fun mergeUploadedTextureSets(
        first: Set<UUID>,
        second: Set<UUID>,
        third: Set<UUID>,
    ): Set<UUID> {
        val firstNonEmpty = first.isNotEmpty()
        val secondNonEmpty = second.isNotEmpty()
        val thirdNonEmpty = third.isNotEmpty()
        val nonEmptyCount = (if (firstNonEmpty) 1 else 0) +
            (if (secondNonEmpty) 1 else 0) +
            (if (thirdNonEmpty) 1 else 0)
        if (nonEmptyCount == 0) return emptySet()
        if (nonEmptyCount == 1) {
            return when {
                firstNonEmpty -> first
                secondNonEmpty -> second
                else -> third
            }
        }
        val merged = HashSet<UUID>(first.size + second.size + third.size)
        if (firstNonEmpty) {
            val _ = merged.addAll(first)
        }
        if (secondNonEmpty) {
            val _ = merged.addAll(second)
        }
        if (thirdNonEmpty) {
            val _ = merged.addAll(third)
        }
        return merged
    }

    /**
     * Returns `true` when textures uploaded during `updateImpl` invalidate cached static candidates
     * or match textures referenced by active static instance batches, requiring a full scene sync.
     */
    inline fun shouldForceSyncAfterFrameUpdateUpload(
        invalidatedStaticCandidates: Int,
        hasStaticBatchTexture: () -> Boolean,
    ): Boolean = invalidatedStaticCandidates > 0 || hasStaticBatchTexture()

    /**
     * Returns `true` when textures uploaded *after* `syncBatches` (`newlyUploaded` only) invalidate
     * cached static candidates or match active static instance batches. Earlier drains in the same
     * sync (`preUploadedTextures`, `uploadedAtSyncEntry`) must not be passed here because rebuilt
     * batches still reference those UUIDs and would otherwise cause an extra `forceSync` loop.
     */
    inline fun shouldForceSyncAfterPostSyncUpload(
        newlyUploaded: Set<UUID>,
        markStaticCandidatesDirty: (Set<UUID>) -> Int,
        hasStaticBatchTexture: (Set<UUID>) -> Boolean,
    ): Boolean {
        if (newlyUploaded.isEmpty()) return false
        val invalidatedStatic = markStaticCandidatesDirty(newlyUploaded)
        return invalidatedStatic > 0 || hasStaticBatchTexture(newlyUploaded)
    }
}

package app.linkpoint.viewer.world

import app.linkpoint.core.diagnostics.*
import app.linkpoint.core.image.J2kHeader
import app.linkpoint.core.scene.*
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.FramePacingTelemetry
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import app.linkpoint.viewer.world.shared.SharedGeometryKey
import app.linkpoint.viewer.world.shared.SharedSecondaryMaterialMapPolicy
import com.google.android.filament.*
import java.util.UUID
import kotlin.math.abs
import kotlin.math.sqrt

/** What the 3D view reports about itself, for the overlay and diagnostics. */
data class WorldStats(
    val objectsInRegion: Int = 0,
    val drawn: Int = 0,
    val meshesPending: Int = 0,
    val meshesFailed: Int = 0,
    val sculptsSkipped: Int = 0,
    val texturesPending: Int = 0,
    val avatars: Int = 0,
    val attachments: Int = 0,
    val particles: Int = 0,
    val fps: Int = 0,
    /** IndirectLight rebuilds since the renderer started (IndirectLightManager). */
    val iblRebuilds: Int = 0,
    /** Reflections cubemap rebuilds since the renderer started (ReflectionsManager). */
    val reflectionsRebuilds: Int = 0,
    /** The dynamic-sky IBL flag as the renderer last applied it (design §6). */
    val dynamicSkyIbl: Boolean = true,
    /** Punctual light entities currently synced (design §6, E-3). */
    val lights: Int = 0,
    /** Objects frustum-culled during the latest sync. */
    val culled: Int = 0,
    /** Objects hidden by CPU software Hi-Z occlusion culling during the latest sync. */
    val occluded: Int = 0,
    /** Avatars currently simplified to JellyDoll silhouettes. */
    val jellyDolls: Int = 0,
    /** Current GPU texture memory in MB. */
    val vramUsedMb: Int = 0,
    /** Rigged meshes currently accelerated with GPU hardware bone skinning. */
    val gpuSkinned: Int = 0,
    /** Marked water prims currently drawn (studio-plan water prims, Phase 5 track). */
    val waterPrims: Int = 0,
    /** True when directional Sun/Moon cascaded shadow maps are active. */
    val sunShadowsActive: Boolean = false,
    /** True when Battery Saver mode (reduced resolution + 30 FPS cap) is active. */
    val batterySaverActive: Boolean = false,
    /** Effective upper bound on 3D render scale percentage (e.g., 72% in Battery Saver, 100% normal). */
    val maxRenderScalePercent: Int = 100,
    /** Active V-Sync pacing status (e.g., `Adapt 60Hz`, `Strict 120Hz`, `Eco 30Hz`). */
    val vsyncStatus: String = "",
    /** Effective presentation frame rate target in FPS. */
    val targetFps: Int = 60,
    /** Predictive low-res mipmaps decoded ahead of viewport entry. */
    val predictivePreloadedMips: Int = 0,
    /** Predictive preview mipmaps seamlessly upgraded to full resolution on GPU. */
    val predictiveUpgradedMips: Int = 0,
    /** Average measured frame interval in milliseconds across the latest FPS window. */
    val frameTimeMs: Float = 0f,
    /** Human-readable active 3D backend badge (e.g., `Filament (Vulkan)`, `Filament (OpenGL ES)`, `GLES 3.0`, `GLES 2.0`). */
    val engineLabel: String = FilamentBackendApi.OPENGL_ES.engineLabel,
    /** Background Filament shader variant warmups completed via `Material.compile`. */
    val shaderVariantsWarmed: Int = 0,
    /** Background Filament shader variant warmups scheduled via `Material.compile`. */
    val shaderVariantsScheduled: Int = 0,
    /** Rolling median (p50) 3D render-loop frame duration in milliseconds (`0f` when unmeasured). */
    val p50FrameMs: Float = 0f,
    /** Rolling 95th-percentile (p95) 3D render-loop frame duration in milliseconds (`0f` when unmeasured). */
    val p95FrameMs: Float = 0f,
    /** Rolling 99th-percentile (p99) 3D render-loop frame duration in milliseconds (`0f` when unmeasured). */
    val p99FrameMs: Float = 0f,
    /** Rolling mean 3D render-loop CPU frame duration in milliseconds (`0f` when unmeasured). */
    val cpuFrameMs: Float = 0f,
    /** Rolling mean 3D render-loop GPU wait duration in milliseconds (`0f` when unmeasured). */
    val gpuFrameMs: Float = 0f,
    /** Dropped/jank 3D render-loop frame count in the rolling telemetry window. */
    val jankFrames: Int = 0,
    /** Number of 3D render-loop frames in the active rolling telemetry window. */
    val frameSampleCount: Int = 0,
    /** Percentage of jank 3D render-loop frames in the rolling telemetry window (`0f` when no samples). */
    val jankPercent: Float = 0f,
    /** Rolling mean Compose/Activity HWUI HUD UI-to-swap latency in milliseconds from Android `FrameMetrics` (`0f` when unavailable). */
    val uiToSwapMs: Float = 0f,
    /** True when optional Compose/Activity HWUI `FrameMetrics` HUD samples have been recorded. */
    val frameMetricsActive: Boolean = false,
    /** Rolling mean scene-sync phase time in milliseconds. */
    val syncPhaseMs: Float = 0f,
    /** Rolling mean avatar pose & skinning phase time in milliseconds. */
    val avatarSkinPhaseMs: Float = 0f,
    /** Rolling mean UI/HUD & projected-label phase time in milliseconds. */
    val uiPhaseMs: Float = 0f,
    /** Rolling mean GPU submit/swap phase time in milliseconds. */
    val swapPhaseMs: Float = 0f,
    /** Estimated per-frame draw calls submitted by the active renderer. */
    val drawCalls: Int = 0,
    /** Estimated per-frame triangle count submitted by the active renderer. */
    val triangleCount: Int = 0,
    /** Tracked GPU texture + media texture memory in MB. */
    val textureMemoryMb: Int = 0,
    /** Tracked GPU geometry vertex/index buffer memory in MB. */
    val geometryMemoryMb: Int = 0,
    /** Estimated GPU shadow map and offscreen pass buffer memory in MB. */
    val shadowBufferMemoryMb: Int = 0,
    /** Unified tracked GPU memory in MB (textures + geometry + shadow/offscreen buffers). */
    val trackedGpuMemoryMb: Int = 0,
    /** Throttled off-thread `Debug.MemoryInfo` native PSS in MB (`-1` when unmeasured). */
    val nativePssMb: Int = FramePerformanceTelemetry.UNMEASURED_PSS_MB,
    /** Throttled off-thread `Debug.MemoryInfo` graphics PSS in MB (`-1` when unmeasured). */
    val graphicsPssMb: Int = FramePerformanceTelemetry.UNMEASURED_PSS_MB,
    /** Throttled off-thread `Debug.MemoryInfo` total process PSS in MB (`-1` when unmeasured). */
    val totalPssMb: Int = FramePerformanceTelemetry.UNMEASURED_PSS_MB,
    /** Rolling mean GPU duration in milliseconds (`null` when unmeasured). */
    val gpuDurationMeanMs: Float? = null,
    /** Rolling median (p50) GPU duration in milliseconds (`null` when unmeasured). */
    val gpuDurationP50Ms: Float? = null,
    /** Rolling 95th-percentile (p95) GPU duration in milliseconds (`null` when unmeasured). */
    val gpuDurationP95Ms: Float? = null,
    /** Number of GPU duration samples in the active rolling telemetry window. */
    val gpuDurationSampleCount: Int = 0,
    /** Explicit GPU duration measurement source (`null` when unmeasured). */
    val gpuDurationSource: String? = null,
    /** Separated Compose/Activity HWUI `FrameMetrics` telemetry snapshot (`null` when unmeasured). */
    val uiFrameTelemetry: UiFramePerformanceTelemetry? = null,
    /** Live simulator FPS (`null` when unmeasured). */
    val simFps: Float? = null,
    /** Live simulator time dilation in `[0f, 1f]` (`null` when unmeasured). */
    val timeDilation: Float? = null,
    /** Live UDP ping RTT in milliseconds (`null` when unmeasured). */
    val pingRttMs: Long? = null,
    /** Live UDP packet loss ratio in `[0f, 1f]` (`null` when unmeasured). */
    val packetLossRatio: Float? = null,
    /** Latest EventQueueGet poll latency in milliseconds (`null` when unmeasured). */
    val eventQueueLatencyMs: Long? = null,
    /** Rolling mean JPEG 2000 decode latency in milliseconds (`null` when unmeasured). */
    val j2kMeanDecodeMs: Float? = null,
    /** Rolling JPEG 2000 decode throughput in megapixels per second (`null` when unmeasured). */
    val j2kDecodeMegapixelsPerSec: Float? = null,
    /** Rolling JPEG 2000 decode throughput in megabytes per second (`null` when unmeasured). */
    val j2kDecodeMegabytesPerSec: Float? = null,
    /** Texture cache hit rate in `[0f, 1f]` (`null` when unmeasured). */
    val textureCacheHitRate: Float? = null,
    /** Cumulative GPU textures evicted across LRU, trim, explicit eviction, and flush paths. */
    val gpuTextureEvictions: Long = 0L,
    /** Cumulative estimated GPU texture bytes evicted across eviction, trim, and flush paths. */
    val gpuTextureEvictedBytes: Long = 0L,
    /** Latest thermal / adaptive frame governor telemetry snapshot (`null` when unmeasured). */
    val thermalGovernor: ThermalGovernorTelemetry? = null,
    /** Active thermal/frame governor budget tier (`FULL`, `BALANCED`, `CONSERVE`, or `null` when unmeasured). */
    val budgetTier: String? = null,
    /** Current device thermal pressure (`NONE`, `ELEVATED`, `THROTTLING`, or `null` when unmeasured). */
    val thermalPressure: String? = null,
    /** Android PowerManager thermal headroom forecast (`null` when unavailable). */
    val thermalHeadroom: Float? = null,
    /** Thermal headroom tier (`NORMAL`, `PRE_THROTTLE`, `THROTTLED`, or `null` when unmeasured). */
    val thermalHeadroomTier: String? = null,
    /** Android GameManager game mode (`STANDARD`, `PERFORMANCE`, `BATTERY`, etc., or `null` when unmeasured). */
    val androidGameMode: String? = null,
    /** True when the GPU frame budget is overloaded (`null` when unmeasured). */
    val gpuOverloaded: Boolean? = null,
    /** True when the governor prefers power efficiency over peak throughput. */
    val preferPowerEfficiency: Boolean = false,
    /** Exponential moving average frame time in milliseconds used by the adaptive governor. */
    val emaFrameTimeMs: Float = 0f,
    /** Cumulative Filament `skipFrame` invocations with `Renderer.SkipFrameHint.IDLE`. */
    val skipFrameIdleCount: Long = 0L,
    /** Cumulative Filament `skipFrame` invocations with `Renderer.SkipFrameHint.SPURIOUS`. */
    val skipFrameSpuriousCount: Long = 0L,
    /** Cumulative Filament `skipFrame` invocations with `Renderer.SkipFrameHint.DISPLAY_STUFFED`. */
    val skipFrameDisplayStuffedCount: Long = 0L,
    /** Cumulative Filament `skipFrame` invocations with `Renderer.SkipFrameHint.RECLAIM_MEMORY`. */
    val skipFrameReclaimMemoryCount: Long = 0L,
)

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
 * Objects sharing geometry, resolved material instances, shadow casting, and render priority
 * can be rendered in a single `RenderableManager.Builder.instances(count, instanceBuffer)` draw call.
 */
data class StaticInstanceBatchKey(
    val geometryKey: SharedGeometryKey,
    val materialSignature: Int,
    val castShadows: Boolean,
    val renderPriority: Int = FilamentRenderPolicy.PRIORITY_OPAQUE_WORLD,
    val nonCasterLayer: Boolean = false,
    val hasMixedBlendCompanion: Boolean = false,
)

/**
 * Pure-Kotlin eligibility and batch-partitioning policy for static hardware instancing.
 */
object StaticInstancingPolicy {
    const val MIN_INSTANCES_PER_BATCH = 2
    const val MAX_INSTANCES_PER_BATCH = 64
    const val VACANT_SLOT_MEMBER_ID = -1L
    const val COMPACTION_OCCUPANCY_DENOMINATOR = 4
    const val DEFAULT_COMPACTION_HYSTERESIS_PASSES = 4
    private val CAPACITY_TIERS = intArrayOf(4, 8, 16, 32, MAX_INSTANCES_PER_BATCH)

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
    ): Boolean {
        if (!staticInstancingSupported) return false
        if (o.isAvatar || (o.pcode != PCode.PRIM && !PCode.isFoliage(o.pcode))) return false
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
     * Returns true when at least one resolved face shader path is non-blended (opaque, alpha-masked,
     * or hidden). Empty arrays and all-alpha-blend arrays return false so pure-transparent objects
     * stay on the per-object renderable path for accurate back-to-front sorting and Issue #51
     * camera-interior hiding, while mixed-blend objects use the companion `blendEntity` batch path.
     */
    fun areShaderPathsEligibleForStaticInstancing(shaderPaths: Array<String>): Boolean {
        if (shaderPaths.isEmpty()) return false
        for (path in shaderPaths) {
            if (!WorldRenderOptimization.isBlendShaderPath(path)) return true
        }
        return false
    }

    /**
     * Returns true when [shaderPath] corresponds to a Filament prim material declaring
     * `instanced : true` and `float4 uInstanceColors[64]` so differently tinted static copies
     * can share one canonical untinted material template and upload per-instance RGBA tints.
     */
    fun supportsPerInstanceTint(shaderPath: String): Boolean = shaderPath == "prim_lit" ||
        shaderPath == "prim_lit_mask" ||
        shaderPath == WorldRenderOptimization.SHADER_PATH_PRIM_LIT_BLEND ||
        shaderPath == WorldRenderOptimization.SHADER_PATH_PRIM_LIT_BLEND_2PASS ||
        shaderPath == "prim" ||
        shaderPath == "prim_mask" ||
        shaderPath == WorldRenderOptimization.SHADER_PATH_PRIM_BLEND ||
        shaderPath == WorldRenderOptimization.SHADER_PATH_PRIM_BLEND_2PASS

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
                        .thenBy { it.key.castShadows },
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
        ),
    )
}

/**
 * Pure-Kotlin order-insensitive tracker for the active set of non-mirror box reflection probe IDs.
 *
 * Uses reusable sorted [LongArray] buffers (bounded by [LocalProbeCaptureScheduler.MAX_CACHED_STATIC_PROBES])
 * so secondary probe reordering during camera rotation and changes to non-box or mirror probes
 * do not trigger unnecessary scene syncs or static candidate cache clears.
 */
class ActiveBoxProbeSetTracker(
    maxProbes: Int = LocalProbeCaptureScheduler.MAX_CACHED_STATIC_PROBES,
) {
    private var currentIds = LongArray(maxProbes.coerceAtLeast(1))
    private var currentCount = 0
    private var scratchIds = LongArray(maxProbes.coerceAtLeast(1))

    /** Number of active non-mirror box probes currently tracked. */
    val activeBoxProbeCount: Int get() = currentCount

    /**
     * Updates the tracked unordered set of active non-mirror box probe IDs from [activeProbes].
     * Returns `true` only when membership changes (addition or removal of a non-mirror box probe).
     */
    fun updateFromActiveProbes(activeProbes: List<SimObject>): Boolean {
        var nextCount = 0
        for (i in activeProbes.indices) {
            val obj = activeProbes[i]
            val probe = obj.reflectionProbe ?: continue
            if (probe.isMirror || !probe.isBox) continue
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
        if (cachedFp.allowSecondaryMaps != fingerprint.allowSecondaryMaps) return null
        if (cachedFp.secondaryTargetMaxDimension != fingerprint.secondaryTargetMaxDimension) return null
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

/**
 * Bounded, zero-allocation callback-driven GPU completion timing ring for Filament.
 *
 * Pairs `renderer.endFrame()` submission timestamps (recorded on the render thread) with
 * `SwapChain.setFrameCompletedCallback` completion timestamps (recorded directly on Filament's
 * backend thread via an inline [java.util.concurrent.Executor]). Pending submissions are capped at
 * [maxSlots] (default 4) so dropped or uncompleted callbacks cannot leak or desynchronize timing,
 * and stale samples older than [maxSampleAgeNanos] are evicted so frame pacing never reuses
 * outdated GPU durations.
 */
internal class FilamentGpuCompletionTracker(
    maxSlots: Int = DEFAULT_MAX_SLOTS,
    private val maxSampleAgeNanos: Long = DEFAULT_MAX_SAMPLE_AGE_NANOS,
) {
    private val slotCount: Int = maxSlots.coerceIn(1, MAX_SLOTS)
    private val lock = Any()
    private val pendingSubmittedNanos = LongArray(slotCount)
    private var head: Int = 0
    private var pendingCount: Int = 0
    private val completedDurationsNanos = LongArray(slotCount)
    private val completedAtTimestampsNanos = LongArray(slotCount)
    private var completedHead: Int = 0
    private var completedCount: Int = 0
    private var lastCompletedAtNanos: Long = 0L
    private var lastCompletedGpuDurationNanosField: Long = SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS

    val lastCompletedGpuDurationNanos: Long
        get() = synchronized(lock) { lastCompletedGpuDurationNanosField }

    val activeSubmissionCount: Int
        get() = synchronized(lock) { pendingCount }

    /**
     * Records a frame submission timestamp at [submittedAtNanos] immediately before
     * `renderer.endFrame()`. When all [slotCount] slots are occupied, evicts the oldest pending
     * submission first. Performs zero heap allocations.
     */
    fun recordSubmission(submittedAtNanos: Long): Boolean {
        if (submittedAtNanos <= 0L) return false
        synchronized(lock) {
            if (pendingCount >= slotCount) {
                pendingSubmittedNanos[head] = 0L
                head = (head + 1) % slotCount
                pendingCount--
            }
            val tail = (head + pendingCount) % slotCount
            pendingSubmittedNanos[tail] = submittedAtNanos
            pendingCount++
        }
        return true
    }

    /**
     * Rolls back the most recently queued submission matching [submittedAtNanos] if
     * `renderer.endFrame()` throws before the backend consumes it. Performs zero heap allocations.
     */
    fun rollbackLastSubmission(submittedAtNanos: Long): Boolean {
        if (submittedAtNanos <= 0L) return false
        synchronized(lock) {
            if (pendingCount <= 0) return false
            val lastIdx = (head + pendingCount - 1) % slotCount
            if (pendingSubmittedNanos[lastIdx] != submittedAtNanos) return false
            pendingSubmittedNanos[lastIdx] = 0L
            pendingCount--
            return true
        }
    }

    /**
     * Discards the most recently recorded pending submission when `renderer.endFrame()` throws
     * before submitting the frame to Filament's backend, preventing an orphaned FIFO slot from
     * shifting subsequent frame pairings. Performs zero heap allocations.
     */
    fun discardLatestSubmission(): Boolean = synchronized(lock) {
        if (pendingCount <= 0) return false
        pendingCount--
        val tail = (head + pendingCount) % slotCount
        pendingSubmittedNanos[tail] = 0L
        true
    }

    /**
     * Records a backend frame completion timestamp at [completedAtNanos] from
     * `SwapChain.setFrameCompletedCallback`. Matches the oldest pending submission in FIFO order
     * and returns the measured GPU duration in nanoseconds, or
     * [SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS] if no matching submission
     * existed or the elapsed duration was invalid/stale. Performs zero heap allocations.
     */
    fun onFrameCompleted(completedAtNanos: Long): Long {
        if (completedAtNanos <= 0L) return SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS
        synchronized(lock) {
            if (pendingCount <= 0) return SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS
            val submittedNs = pendingSubmittedNanos[head]
            pendingSubmittedNanos[head] = 0L
            head = (head + 1) % slotCount
            pendingCount--
            if (submittedNs <= 0L || completedAtNanos <= submittedNs) {
                return SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS
            }
            val durationNs = completedAtNanos - submittedNs
            if (maxSampleAgeNanos > 0L && durationNs > maxSampleAgeNanos) {
                return SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS
            }
            lastCompletedGpuDurationNanosField = durationNs
            lastCompletedAtNanos = completedAtNanos
            if (completedCount >= slotCount) {
                completedDurationsNanos[completedHead] = 0L
                completedAtTimestampsNanos[completedHead] = 0L
                completedHead = (completedHead + 1) % slotCount
                completedCount--
            }
            val completedTail = (completedHead + completedCount) % slotCount
            completedDurationsNanos[completedTail] = durationNs
            completedAtTimestampsNanos[completedTail] = completedAtNanos
            completedCount++
            return durationNs
        }
    }

    /**
     * Drains all unconsumed fresh callback-measured GPU execution durations into
     * [outDurationsNanos] in FIFO completion order without heap allocations, returning the number
     * of valid samples written (up to `outDurationsNanos.size`).
     *
     * Stale completions older than [maxSampleAgeNanos] are discarded; if every drained completion
     * was stale, [lastCompletedGpuDurationNanos] is also cleared.
     */
    fun drainCompletedGpuExecutionsNanos(
        nowNanos: Long,
        outDurationsNanos: LongArray,
    ): Int = synchronized(lock) {
        if (completedCount <= 0) return 0
        val maxOut = outDurationsNanos.size
        var written = 0
        var sawStale = false
        while (completedCount > 0) {
            val durationNs = completedDurationsNanos[completedHead]
            val completedAt = completedAtTimestampsNanos[completedHead]
            completedDurationsNanos[completedHead] = 0L
            completedAtTimestampsNanos[completedHead] = 0L
            completedHead = (completedHead + 1) % slotCount
            completedCount--
            if (durationNs <= 0L || completedAt <= 0L) {
                continue
            }
            if (maxSampleAgeNanos > 0L && nowNanos > completedAt && (nowNanos - completedAt) > maxSampleAgeNanos) {
                sawStale = true
                continue
            }
            if (written < maxOut) {
                outDurationsNanos[written] = durationNs
                written++
            }
        }
        completedHead = 0
        if (written == 0 && sawStale) {
            lastCompletedGpuDurationNanosField = SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS
            lastCompletedAtNanos = 0L
        }
        written
    }

    /**
     * Returns the latest bounded-age callback-measured GPU execution duration in nanoseconds for
     * ADPF and frame pacing, or [SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS] when
     * no completion has been observed yet or the last completion is older than [maxSampleAgeNanos].
     * Performs zero heap allocations.
     */
    fun latestGpuExecutionNanos(nowNanos: Long): Long = synchronized(lock) {
        val measured = lastCompletedGpuDurationNanosField
        if (measured <= 0L || lastCompletedAtNanos <= 0L) {
            return SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS
        }
        if (maxSampleAgeNanos > 0L && nowNanos > lastCompletedAtNanos && (nowNanos - lastCompletedAtNanos) > maxSampleAgeNanos) {
            lastCompletedGpuDurationNanosField = SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS
            lastCompletedAtNanos = 0L
            for (i in 0 until slotCount) {
                completedDurationsNanos[i] = 0L
                completedAtTimestampsNanos[i] = 0L
            }
            completedHead = 0
            completedCount = 0
            return SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS
        }
        measured
    }

    /**
     * Consumes and returns the latest unconsumed callback-measured GPU execution duration for
     * telemetry so each completion is recorded at most once. Returns
     * [SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS] when no fresh completion has
     * arrived since the previous consume or when the completion is older than [maxSampleAgeNanos].
     * Performs zero heap allocations.
     */
    fun consumeFreshGpuExecutionNanos(nowNanos: Long): Long = synchronized(lock) {
        if (completedCount <= 0) {
            return SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS
        }
        var newestFresh = SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS
        var sawStale = false
        while (completedCount > 0) {
            val durationNs = completedDurationsNanos[completedHead]
            val completedAt = completedAtTimestampsNanos[completedHead]
            completedDurationsNanos[completedHead] = 0L
            completedAtTimestampsNanos[completedHead] = 0L
            completedHead = (completedHead + 1) % slotCount
            completedCount--
            if (durationNs <= 0L || completedAt <= 0L) {
                continue
            }
            if (maxSampleAgeNanos > 0L && nowNanos > completedAt && (nowNanos - completedAt) > maxSampleAgeNanos) {
                sawStale = true
                continue
            }
            newestFresh = durationNs
        }
        completedHead = 0
        if (newestFresh <= 0L && sawStale) {
            lastCompletedGpuDurationNanosField = SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS
            lastCompletedAtNanos = 0L
        }
        newestFresh
    }

    /**
     * Backward-compatible alias for [consumeFreshGpuExecutionNanos].
     */
    fun consumeLatestGpuExecutionNanos(nowNanos: Long): Long = consumeFreshGpuExecutionNanos(nowNanos)

    /** Clears all pending submissions and cached GPU duration on swapchain detach, pause, or teardown. */
    fun reset() {
        synchronized(lock) {
            for (i in 0 until slotCount) {
                pendingSubmittedNanos[i] = 0L
                completedDurationsNanos[i] = 0L
                completedAtTimestampsNanos[i] = 0L
            }
            head = 0
            pendingCount = 0
            completedHead = 0
            completedCount = 0
            lastCompletedAtNanos = 0L
            lastCompletedGpuDurationNanosField = SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS
        }
    }

    companion object {
        const val DEFAULT_MAX_SLOTS: Int = 4
        const val DEFAULT_MAX_SAMPLE_AGE_NANOS: Long = 500_000_000L
        private const val MAX_SLOTS: Int = 8
    }
}

internal data class ExtendedPbrPlan(
    val clearcoatId: UUID? = null,
    val clearcoatKhr: TextureTransform? = null,
    val clearcoatChannelMask: Float = 0f,
    val clearcoatNormalId: UUID? = null,
    val clearcoatNormalKhr: TextureTransform? = null,
    val sheenId: UUID? = null,
    val sheenKhr: TextureTransform? = null,
    val sheenChannelMask: Float = 0f,
    val sheenUsesSrgb: Boolean = false,
    val anisotropyId: UUID? = null,
    val anisotropyKhr: TextureTransform? = null,
) {
    val hasAnyId: Boolean
        get() = clearcoatId != null || clearcoatNormalId != null || sheenId != null || anisotropyId != null
}

internal data class ResolvedExtendedPbrTextures(
    val clearcoatTex: GpuTexture? = null,
    val clearcoatKhr: TextureTransform? = null,
    val clearcoatChannelMask: Float = 0f,
    val clearcoatNormalTex: GpuTexture? = null,
    val clearcoatNormalKhr: TextureTransform? = null,
    val sheenTex: GpuTexture? = null,
    val sheenKhr: TextureTransform? = null,
    val sheenChannelMask: Float = 0f,
    val sheenUsesSrgb: Boolean = false,
    val anisotropyTex: GpuTexture? = null,
    val anisotropyKhr: TextureTransform? = null,
) {
    val hasAnyTexture: Boolean
        get() = clearcoatTex != null || clearcoatNormalTex != null || sheenTex != null || anisotropyTex != null

    val hasPreviewMip: Boolean
        get() = clearcoatTex?.isPreviewMip == true ||
            clearcoatNormalTex?.isPreviewMip == true ||
            sheenTex?.isPreviewMip == true ||
            anisotropyTex?.isPreviewMip == true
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
 * When [useNativeCompletionCallback] is `true`, returns the latest drained swapchain completion
 * wall-clock sample plus any [secondarySwapPhaseNanos] from a secondary external-display mirror
 * pass (falling back to [secondarySwapPhaseNanos] alone if positive, or
 * [SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS] if no callback completed yet).
 * When `false` (software OpenGL ES), falls back to [swapPhaseNanos] (which already includes
 * [secondarySwapPhaseNanos] when a mirror pass ran) so GPU telemetry remains populated with a
 * labeled swap-phase wall fallback instead of permanently reporting unmeasured GPU time.
 */
internal fun resolveFilamentMeasuredGpuDurationNanos(
    useNativeCompletionCallback: Boolean,
    drainedGpuCount: Int,
    drainedGpuDurationsScratch: LongArray,
    swapPhaseNanos: Long,
    secondarySwapPhaseNanos: Long = 0L,
): Long {
    val secondaryNs = secondarySwapPhaseNanos.coerceAtLeast(0L)
    return if (useNativeCompletionCallback) {
        if (drainedGpuCount > 0) {
            drainedGpuDurationsScratch[drainedGpuCount - 1] + secondaryNs
        } else if (secondaryNs > 0L) {
            secondaryNs
        } else {
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS
        }
    } else if (swapPhaseNanos > 0L) {
        swapPhaseNanos
    } else if (secondaryNs > 0L) {
        secondaryNs
    } else {
        SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS
    }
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
): Long = textureBytesUsed.coerceAtLeast(0L) +
    mediaTextureBytesUsed.coerceAtLeast(0L) +
    splitSpecularBytes.coerceAtLeast(0L) +
    splitTransmissionThicknessBytes.coerceAtLeast(0L) +
    terrainTextureBytes.coerceAtLeast(0L)

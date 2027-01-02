package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.CacheBucket
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.image.J2kImage
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.BLANK_MATERIAL_ASSET_ID
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.MaterialFetcher
import app.linkpoint.core.scene.MeshFetcher
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SculptFetcher
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.MemoryBudgetProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/** Summary of offline Build Studio assets resolved in a background batch. */
data class BuildStudioResolvedAssetsSummary(
    val materialsResolved: Int = 0,
    val meshesResolved: Int = 0,
    val sculptsResolved: Int = 0,
) {
    val anyResolved: Boolean
        get() = materialsResolved > 0 || meshesResolved > 0 || sculptsResolved > 0
}

/**
 * Tier- and device-memory-bounded entry and heap-byte ceilings for [BuildStudioAsyncAssetResolver].
 *
 * Aligns `STANDARD`/`HIGH_END` ceilings with live-world [MeshFetcher], [MaterialFetcher], and
 * [SculptFetcher] defaults while clamping to [MemoryBudgetProfile] physical-RAM limits and tighter
 * [DeviceTier.CONSTRAINED] caps.
 */
data class BuildStudioAssetCacheBudget(
    val maxMaterialEntries: Int,
    val maxMaterialBytes: Long,
    val maxMeshEntries: Int,
    val maxMeshBytes: Long,
    val maxSculptEntries: Int,
    val maxSculptBytes: Long,
) {
    companion object {
        const val DEFAULT_MAX_MATERIAL_ENTRIES: Int = 512
        const val DEFAULT_MAX_SCULPT_ENTRIES: Int = 256
        const val CONSTRAINED_MAX_MATERIAL_ENTRIES: Int = 256
        const val CONSTRAINED_MAX_MATERIAL_BYTES: Long = 2L * 1024L * 1024L
        const val CONSTRAINED_MAX_MESH_ENTRIES: Int = 144
        const val CONSTRAINED_MAX_MESH_BYTES: Long = 16L * 1024L * 1024L
        const val CONSTRAINED_MAX_SCULPT_ENTRIES: Int = 128
        const val CONSTRAINED_MAX_SCULPT_BYTES: Long = 2L * 1024L * 1024L
        private const val MIN_MATERIAL_ENTRIES: Int = 32
        private const val MIN_SCULPT_ENTRIES: Int = 16

        fun forDeviceTier(
            deviceTier: DeviceTier,
            memoryBudgetProfile: MemoryBudgetProfile? = null,
        ): BuildStudioAssetCacheBudget {
            val tierBudget = if (deviceTier == DeviceTier.CONSTRAINED) {
                BuildStudioAssetCacheBudget(
                    maxMaterialEntries = CONSTRAINED_MAX_MATERIAL_ENTRIES,
                    maxMaterialBytes = CONSTRAINED_MAX_MATERIAL_BYTES,
                    maxMeshEntries = CONSTRAINED_MAX_MESH_ENTRIES,
                    maxMeshBytes = CONSTRAINED_MAX_MESH_BYTES,
                    maxSculptEntries = CONSTRAINED_MAX_SCULPT_ENTRIES,
                    maxSculptBytes = CONSTRAINED_MAX_SCULPT_BYTES,
                )
            } else {
                BuildStudioAssetCacheBudget(
                    maxMaterialEntries = DEFAULT_MAX_MATERIAL_ENTRIES,
                    maxMaterialBytes = MaterialFetcher.DEFAULT_MAX_MATERIAL_CACHE_BYTES,
                    maxMeshEntries = MeshFetcher.DEFAULT_MAX_DECODED_MESH_ENTRIES,
                    maxMeshBytes = MeshFetcher.DEFAULT_MAX_DECODED_MESH_CACHE_BYTES,
                    maxSculptEntries = DEFAULT_MAX_SCULPT_ENTRIES,
                    maxSculptBytes = SculptFetcher.DEFAULT_MAX_SCULPT_CACHE_BYTES,
                )
            }
            if (memoryBudgetProfile == null) return tierBudget

            val effectiveProfile = if (memoryBudgetProfile.deviceTier == deviceTier) {
                memoryBudgetProfile
            } else {
                MemoryBudgetProfile.forDevice(
                    maxHeapBytes = memoryBudgetProfile.maxHeapBytes,
                    totalDeviceRamBytes = memoryBudgetProfile.totalDeviceRamBytes,
                    vramBudgetMb = memoryBudgetProfile.vramBudgetMb,
                    isLowRamDevice = memoryBudgetProfile.isLowRamDevice,
                    deviceTier = deviceTier,
                )
            }
            val materialScale = (
                effectiveProfile.materialCacheBytes.toDouble() /
                    MaterialFetcher.DEFAULT_MAX_MATERIAL_CACHE_BYTES.toDouble()
                ).coerceIn(0.25, 1.0)
            val sculptScale = (
                effectiveProfile.sculptCacheBytes.toDouble() /
                    SculptFetcher.DEFAULT_MAX_SCULPT_CACHE_BYTES.toDouble()
                ).coerceIn(0.25, 1.0)
            val profileMaterialEntries = (DEFAULT_MAX_MATERIAL_ENTRIES * materialScale)
                .toInt()
                .coerceIn(MIN_MATERIAL_ENTRIES, DEFAULT_MAX_MATERIAL_ENTRIES)
            val profileSculptEntries = (DEFAULT_MAX_SCULPT_ENTRIES * sculptScale)
                .toInt()
                .coerceIn(MIN_SCULPT_ENTRIES, DEFAULT_MAX_SCULPT_ENTRIES)

            return BuildStudioAssetCacheBudget(
                maxMaterialEntries = minOf(tierBudget.maxMaterialEntries, profileMaterialEntries).coerceAtLeast(1),
                maxMaterialBytes = minOf(tierBudget.maxMaterialBytes, effectiveProfile.materialCacheBytes).coerceAtLeast(1L),
                maxMeshEntries = minOf(tierBudget.maxMeshEntries, effectiveProfile.meshDecodedCacheEntries).coerceAtLeast(1),
                maxMeshBytes = minOf(tierBudget.maxMeshBytes, effectiveProfile.meshDecodedCacheBytes).coerceAtLeast(1L),
                maxSculptEntries = minOf(tierBudget.maxSculptEntries, profileSculptEntries).coerceAtLeast(1),
                maxSculptBytes = minOf(tierBudget.maxSculptBytes, effectiveProfile.sculptCacheBytes).coerceAtLeast(1L),
            )
        }
    }
}

/** Pending offline Build Studio asset IDs that need off-main-thread resolution. */
internal data class PendingBuildStudioAssets(
    val materialIds: List<UUID>,
    val meshIds: List<UUID>,
    val sculptIds: List<UUID>,
) {
    val isEmpty: Boolean
        get() = materialIds.isEmpty() && meshIds.isEmpty() && sculptIds.isEmpty()
}

/**
 * Strictly offline, async asset resolver and in-memory cache for [OfflineBuildStudioRenderer] and
 * [OfflineBuildStudioSession].
 *
 * All disk reads (`CacheBucket.GLTF_ASSETS`, `CacheBucket.MESHES_ASSETS`, `CacheBucket.TEXTURES`)
 * and [OfflineAssetDecoder] mesh/sculpt decodes execute exclusively on [ioDispatcher]. Main-thread
 * callers (`rebuildPrimScene`, `scheduleCachedTextureLoads`, and `OfflineBuildStudioSession`
 * picking) only invoke [peekBaseMaterial], [peekMesh], and [peekSculpt], which perform pure
 * in-memory lookups without touching disk or decoders.
 *
 * Project-bundled `.pfs` assets ([projectBaseMaterialProvider], [projectMeshBytesProvider],
 * [projectSculptBytesProvider]) always take precedence over [assetCacheManager] grid caches.
 */
class BuildStudioAsyncAssetResolver(
    private val projectBaseMaterialProvider: (UUID) -> GltfMaterial? = { null },
    private val projectMeshBytesProvider: (UUID) -> ByteArray? = { null },
    private val projectSculptBytesProvider: (UUID) -> ByteArray? = { null },
    private val assetCacheManager: AssetCacheManager? = null,
    private val effectiveGridKeyProvider: () -> String = { GridCacheKey.DEFAULT },
    private val deviceTierProvider: () -> DeviceTier = { DeviceTier.STANDARD },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val mainDispatcher: CoroutineDispatcher? = null,
    private val materialParser: (ByteArray) -> GltfMaterial? = { bytes ->
        try {
            GltfMaterial.parseAsset(bytes)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    },
    private val meshDecoder: (ByteArray, String?, Int) -> LlMesh.Decoded? = { bytes, lod, maxInflatedBytes ->
        OfflineAssetDecoder.decodeMesh(
            bytes = bytes,
            preferredLod = lod,
            maxInflatedBytes = maxInflatedBytes,
        )
    },
    private val sculptDecoder: (ByteArray, Long) -> J2kImage? = { bytes, maxSourcePixels ->
        OfflineAssetDecoder.decodeSculpt(
            bytes = bytes,
            maxSourcePixels = maxSourcePixels,
        )
    },
    private val memoryBudgetProfile: MemoryBudgetProfile? = null,
    private val cacheBudgetProvider: (DeviceTier) -> BuildStudioAssetCacheBudget = { tier ->
        BuildStudioAssetCacheBudget.forDeviceTier(
            deviceTier = tier,
            memoryBudgetProfile = memoryBudgetProfile,
        )
    },
) {
    private class TrackedAsset<T>(
        val value: T,
        val estimatedBytes: Long,
    )

    private class ReferencedAssetIds(
        val materialIds: LinkedHashSet<UUID>,
        val meshIds: LinkedHashSet<UUID>,
        val sculptIds: LinkedHashSet<UUID>,
    )

    private val lock = Any()
    private val generation = AtomicLong(0L)
    private val resolvedBaseMaterials = LinkedHashMap<UUID, TrackedAsset<GltfMaterial>>(16, 0.75f, true)
    private val resolvedMeshes = LinkedHashMap<UUID, TrackedAsset<LlMesh.Decoded>>(16, 0.75f, true)
    private val resolvedSculpts = LinkedHashMap<UUID, TrackedAsset<J2kImage>>(16, 0.75f, true)
    private var resolvedBaseMaterialBytes: Long = 0L
    private var resolvedMeshBytes: Long = 0L
    private var resolvedSculptBytes: Long = 0L
    private val attemptedBaseMaterials = HashSet<UUID>()
    private val attemptedMeshes = HashSet<UUID>()
    private val attemptedSculpts = HashSet<UUID>()

    internal val residentMaterialCount: Int
        get() = synchronized(lock) { resolvedBaseMaterials.size }

    internal val residentMeshCount: Int
        get() = synchronized(lock) { resolvedMeshes.size }

    internal val residentSculptCount: Int
        get() = synchronized(lock) { resolvedSculpts.size }

    internal val residentMaterialBytes: Long
        get() = synchronized(lock) { resolvedBaseMaterialBytes }

    internal val residentMeshBytes: Long
        get() = synchronized(lock) { resolvedMeshBytes }

    internal val residentSculptBytes: Long
        get() = synchronized(lock) { resolvedSculptBytes }

    internal fun currentBudget(deviceTier: DeviceTier = deviceTierProvider()): BuildStudioAssetCacheBudget = cacheBudgetProvider(deviceTier)

    private fun isCurrentLocked(capturedGeneration: Long, effectiveGrid: String): Boolean = generation.get() == capturedGeneration && effectiveGridKeyProvider() == effectiveGrid

    private fun isCurrent(capturedGeneration: Long, effectiveGrid: String): Boolean = synchronized(lock) { isCurrentLocked(capturedGeneration, effectiveGrid) }

    private fun releaseUnfinishedAttemptsLocked(
        capturedGeneration: Long,
        remainingMaterialIds: Set<UUID>,
        remainingMeshIds: Set<UUID>,
        remainingSculptIds: Set<UUID>,
    ) {
        if (generation.get() != capturedGeneration) return
        val _ = attemptedBaseMaterials.removeAll(remainingMaterialIds)
        val _ = attemptedMeshes.removeAll(remainingMeshIds)
        val _ = attemptedSculpts.removeAll(remainingSculptIds)
    }

    /** BoM/invisible/default-avatar sentinels (and NULL) name no material, mesh, or sculpt map. */
    private fun isSentinelAssetId(assetId: UUID): Boolean = assetId == FaceAppearance.NULL_ID ||
        AvatarTextureSlots.isInvisibleTexture(assetId) ||
        assetId == AvatarTextureSlots.IMG_DEFAULT_AVATAR ||
        AvatarTextureSlots.isBomSentinel(assetId)

    /**
     * Pure in-memory lookup for a glTF PBR base material.
     *
     * Checks `.pfs` project materials first so bundled project materials always take precedence
     * over grid disk cache entries, then checks previously resolved in-memory materials.
     * Never performs disk I/O.
     */
    fun peekBaseMaterial(materialId: UUID): GltfMaterial? {
        if (isSentinelAssetId(materialId) || materialId == BLANK_MATERIAL_ASSET_ID) {
            return null
        }
        projectBaseMaterialProvider(materialId)?.let { return it }
        return synchronized(lock) { resolvedBaseMaterials[materialId]?.value }
    }

    /** Pure in-memory lookup for a decoded [LlMesh.Decoded]. Never performs disk I/O or decoding. */
    fun peekMesh(assetId: UUID, preferredLod: String? = null): LlMesh.Decoded? {
        if (isSentinelAssetId(assetId)) return null
        return synchronized(lock) { resolvedMeshes[assetId]?.value }
    }

    /** Pure in-memory lookup for a decoded sculpt [J2kImage]. Never performs disk I/O or decoding. */
    fun peekSculpt(assetId: UUID): J2kImage? {
        if (isSentinelAssetId(assetId)) return null
        return synchronized(lock) { resolvedSculpts[assetId]?.value }
    }

    private fun collectReferencedAssetIds(objects: Iterable<SimObject>): ReferencedAssetIds {
        val materialIds = LinkedHashSet<UUID>()
        val meshIds = LinkedHashSet<UUID>()
        val sculptIds = LinkedHashSet<UUID>()
        for (obj in objects) {
            if (obj.isAvatar || obj.pcode != PCode.PRIM) continue
            for (matId in obj.materialIds) {
                if (isSentinelAssetId(matId) || matId == BLANK_MATERIAL_ASSET_ID) continue
                val _ = materialIds.add(matId)
            }
            val sculpt = obj.sculpt ?: continue
            val assetId = sculpt.assetId
            if (isSentinelAssetId(assetId)) continue
            when (sculpt.kind) {
                SculptKind.MESH -> {
                    val _ = meshIds.add(assetId)
                }

                SculptKind.SCULPT -> {
                    val _ = sculptIds.add(assetId)
                }

                SculptKind.NONE -> Unit
            }
        }
        return ReferencedAssetIds(
            materialIds = materialIds,
            meshIds = meshIds,
            sculptIds = sculptIds,
        )
    }

    private fun <T> putTrackedLocked(
        cache: LinkedHashMap<UUID, TrackedAsset<T>>,
        attempts: HashSet<UUID>,
        id: UUID,
        value: T,
        estimatedBytes: Long,
        currentBytes: Long,
        maxEntries: Int,
        maxBytes: Long,
    ): Long {
        val safeBytes = estimatedBytes.coerceAtLeast(0L)
        var totalBytes = currentBytes
        cache.remove(id)?.let { previous ->
            totalBytes = (totalBytes - previous.estimatedBytes).coerceAtLeast(0L)
        }
        cache[id] = TrackedAsset(value = value, estimatedBytes = safeBytes)
        totalBytes += safeBytes
        return evictLruToBudgetLocked(
            cache = cache,
            attempts = attempts,
            currentBytes = totalBytes,
            maxEntries = maxEntries,
            maxBytes = maxBytes,
            protectedKey = id,
        )
    }

    private fun <T> evictLruToBudgetLocked(
        cache: LinkedHashMap<UUID, TrackedAsset<T>>,
        attempts: HashSet<UUID>,
        currentBytes: Long,
        maxEntries: Int,
        maxBytes: Long,
        protectedKey: UUID? = null,
    ): Long {
        val safeMaxEntries = maxEntries.coerceAtLeast(1)
        val safeMaxBytes = maxBytes.coerceAtLeast(1L)
        var totalBytes = currentBytes
        val iterator = cache.entries.iterator()
        while (
            iterator.hasNext() &&
            (cache.size > safeMaxEntries || (cache.size > 1 && totalBytes > safeMaxBytes))
        ) {
            val entry = iterator.next()
            if (entry.key == protectedKey) continue
            totalBytes = (totalBytes - entry.value.estimatedBytes).coerceAtLeast(0L)
            val _ = attempts.remove(entry.key)
            iterator.remove()
        }
        return totalBytes
    }

    private fun <T> enforceBudgetOnCacheLocked(
        cache: LinkedHashMap<UUID, TrackedAsset<T>>,
        attempts: HashSet<UUID>,
        currentBytes: Long,
        maxEntries: Int,
        maxBytes: Long,
        prioritizedIds: LinkedHashSet<UUID>,
    ): Long {
        if (cache.isEmpty()) return 0L
        val safeMaxEntries = maxEntries.coerceAtLeast(1)
        val safeMaxBytes = maxBytes.coerceAtLeast(1L)
        if (cache.size <= safeMaxEntries && currentBytes <= safeMaxBytes) {
            return currentBytes
        }

        val candidates: List<UUID> = if (prioritizedIds.isEmpty()) {
            cache.keys.toList()
        } else {
            val priorityRankById = HashMap<UUID, Int>(prioritizedIds.size)
            var rank = 0
            for (id in prioritizedIds) {
                priorityRankById[id] = rank++
            }
            cache.keys
                .mapIndexed { lruIdx, id -> id to lruIdx }
                .sortedWith(
                    compareByDescending<Pair<UUID, Int>> { priorityRankById[it.first] ?: Int.MAX_VALUE }
                        .thenBy { it.second },
                )
                .map { it.first }
        }

        var totalBytes = currentBytes
        for (id in candidates) {
            val overEntries = cache.size > safeMaxEntries
            val overBytes = totalBytes > safeMaxBytes
            if (!overEntries && !overBytes) break
            val isUnreferenced = prioritizedIds.isNotEmpty() && id !in prioritizedIds
            if (!overEntries && cache.size <= 1 && !isUnreferenced) {
                // Keep a single active entry that exceeds maxBytes to avoid reload thrashing.
                break
            }
            val removed = cache.remove(id) ?: continue
            totalBytes = (totalBytes - removed.estimatedBytes).coerceAtLeast(0L)
            val _ = attempts.remove(id)
        }
        return totalBytes
    }

    private fun <T> pruneUnreferencedCacheLocked(
        cache: LinkedHashMap<UUID, TrackedAsset<T>>,
        attempts: HashSet<UUID>,
        currentBytes: Long,
        referencedIds: Set<UUID>,
    ): Long {
        var totalBytes = currentBytes
        val iterator = cache.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.key !in referencedIds) {
                totalBytes = (totalBytes - entry.value.estimatedBytes).coerceAtLeast(0L)
                val _ = attempts.remove(entry.key)
                iterator.remove()
            }
        }
        val attemptIter = attempts.iterator()
        while (attemptIter.hasNext()) {
            if (attemptIter.next() !in referencedIds) {
                attemptIter.remove()
            }
        }
        return totalBytes
    }

    internal fun collectPendingAssets(objects: Iterable<SimObject>): PendingBuildStudioAssets {
        val missingMaterials = LinkedHashSet<UUID>()
        val missingMeshes = LinkedHashSet<UUID>()
        val missingSculpts = LinkedHashSet<UUID>()

        synchronized(lock) {
            for (obj in objects) {
                if (obj.isAvatar || obj.pcode != PCode.PRIM) continue
                for (matId in obj.materialIds) {
                    if (isSentinelAssetId(matId) || matId == BLANK_MATERIAL_ASSET_ID) continue
                    if (projectBaseMaterialProvider(matId) != null) continue
                    if (matId !in resolvedBaseMaterials && matId !in attemptedBaseMaterials) {
                        val _ = missingMaterials.add(matId)
                    }
                }
                val sculpt = obj.sculpt ?: continue
                val assetId = sculpt.assetId
                if (isSentinelAssetId(assetId)) continue
                when (sculpt.kind) {
                    SculptKind.MESH -> {
                        if (assetId !in resolvedMeshes && assetId !in attemptedMeshes) {
                            val _ = missingMeshes.add(assetId)
                        }
                    }

                    SculptKind.SCULPT -> {
                        if (assetId !in resolvedSculpts && assetId !in attemptedSculpts) {
                            val _ = missingSculpts.add(assetId)
                        }
                    }

                    SculptKind.NONE -> Unit
                }
            }
        }
        return PendingBuildStudioAssets(
            materialIds = missingMaterials.toList(),
            meshIds = missingMeshes.toList(),
            sculptIds = missingSculpts.toList(),
        )
    }

    /**
     * Schedules background resolution on [scope] using [ioDispatcher] for any materials, meshes,
     * or sculpt maps referenced by [objects] that are not yet resident in memory.
     *
     * Invokes [onResolved] on [mainDispatcher] (defaulting to [Dispatchers.Main.immediate]) when
     * at least one asset finishes resolving.
     */
    fun scheduleResolution(
        scope: CoroutineScope,
        objects: Iterable<SimObject>,
        onResolved: (BuildStudioResolvedAssetsSummary) -> Unit,
    ): Job? {
        val pending = collectPendingAssets(objects)
        if (pending.isEmpty) return null

        val capturedGeneration = synchronized(lock) {
            for (id in pending.materialIds) {
                val _ = attemptedBaseMaterials.add(id)
            }
            for (id in pending.meshIds) {
                val _ = attemptedMeshes.add(id)
            }
            for (id in pending.sculptIds) {
                val _ = attemptedSculpts.add(id)
            }
            generation.get()
        }

        val effectiveGrid = effectiveGridKeyProvider()
        val decodePolicy = OfflineAssetDecodePolicy.forDeviceTier(deviceTierProvider())
        val remainingMaterialIds = LinkedHashSet(pending.materialIds)
        val remainingMeshIds = LinkedHashSet(pending.meshIds)
        val remainingSculptIds = LinkedHashSet(pending.sculptIds)

        val job = scope.launch(ioDispatcher) {
            try {
                var materialsResolved = 0
                var meshesResolved = 0
                var sculptsResolved = 0

                for (matId in pending.materialIds) {
                    ensureActive()
                    val parsed = projectBaseMaterialProvider(matId)
                        ?: assetCacheManager
                            ?.readCachedBytesForGrid(effectiveGrid, CacheBucket.GLTF_ASSETS, "mat_$matId")
                            ?.let(materialParser)
                    ensureActive()
                    val stillCurrent = synchronized(lock) {
                        if (!isCurrentLocked(capturedGeneration, effectiveGrid)) {
                            releaseUnfinishedAttemptsLocked(
                                capturedGeneration = capturedGeneration,
                                remainingMaterialIds = remainingMaterialIds,
                                remainingMeshIds = remainingMeshIds,
                                remainingSculptIds = remainingSculptIds,
                            )
                            false
                        } else {
                            if (parsed != null) {
                                val budget = cacheBudgetProvider(deviceTierProvider())
                                resolvedBaseMaterialBytes = putTrackedLocked(
                                    cache = resolvedBaseMaterials,
                                    attempts = attemptedBaseMaterials,
                                    id = matId,
                                    value = parsed,
                                    estimatedBytes = estimateMaterialBytes(parsed),
                                    currentBytes = resolvedBaseMaterialBytes,
                                    maxEntries = budget.maxMaterialEntries,
                                    maxBytes = budget.maxMaterialBytes,
                                )
                                materialsResolved++
                            }
                            val _ = remainingMaterialIds.remove(matId)
                            true
                        }
                    }
                    if (!stillCurrent) return@launch
                }

                for (meshId in pending.meshIds) {
                    ensureActive()
                    val bytes = projectMeshBytesProvider(meshId)
                        ?: assetCacheManager
                            ?.readCachedBytesForGrid(effectiveGrid, CacheBucket.MESHES_ASSETS, "mesh_$meshId")
                    val decoded = bytes?.let {
                        meshDecoder(it, decodePolicy.preferredMeshLod, decodePolicy.meshMaxInflatedBytes)
                    }
                    ensureActive()
                    val stillCurrent = synchronized(lock) {
                        if (!isCurrentLocked(capturedGeneration, effectiveGrid)) {
                            releaseUnfinishedAttemptsLocked(
                                capturedGeneration = capturedGeneration,
                                remainingMaterialIds = remainingMaterialIds,
                                remainingMeshIds = remainingMeshIds,
                                remainingSculptIds = remainingSculptIds,
                            )
                            false
                        } else {
                            if (decoded != null && decoded.faces.isNotEmpty()) {
                                val budget = cacheBudgetProvider(deviceTierProvider())
                                resolvedMeshBytes = putTrackedLocked(
                                    cache = resolvedMeshes,
                                    attempts = attemptedMeshes,
                                    id = meshId,
                                    value = decoded,
                                    estimatedBytes = MeshFetcher.estimateDecodedMeshBytes(decoded),
                                    currentBytes = resolvedMeshBytes,
                                    maxEntries = budget.maxMeshEntries,
                                    maxBytes = budget.maxMeshBytes,
                                )
                                meshesResolved++
                            }
                            val _ = remainingMeshIds.remove(meshId)
                            true
                        }
                    }
                    if (!stillCurrent) return@launch
                }

                for (sculptId in pending.sculptIds) {
                    ensureActive()
                    val bytes = projectSculptBytesProvider(sculptId)
                        ?: assetCacheManager
                            ?.readCachedBytesForGrid(effectiveGrid, CacheBucket.TEXTURES, "tex_$sculptId")
                    val decoded = bytes?.let { sculptDecoder(it, decodePolicy.sculptMaxSourcePixels) }
                    ensureActive()
                    val stillCurrent = synchronized(lock) {
                        if (!isCurrentLocked(capturedGeneration, effectiveGrid)) {
                            releaseUnfinishedAttemptsLocked(
                                capturedGeneration = capturedGeneration,
                                remainingMaterialIds = remainingMaterialIds,
                                remainingMeshIds = remainingMeshIds,
                                remainingSculptIds = remainingSculptIds,
                            )
                            false
                        } else {
                            if (decoded != null) {
                                val budget = cacheBudgetProvider(deviceTierProvider())
                                resolvedSculptBytes = putTrackedLocked(
                                    cache = resolvedSculpts,
                                    attempts = attemptedSculpts,
                                    id = sculptId,
                                    value = decoded,
                                    estimatedBytes = decoded.data.size.toLong(),
                                    currentBytes = resolvedSculptBytes,
                                    maxEntries = budget.maxSculptEntries,
                                    maxBytes = budget.maxSculptBytes,
                                )
                                sculptsResolved++
                            }
                            val _ = remainingSculptIds.remove(sculptId)
                            true
                        }
                    }
                    if (!stillCurrent) return@launch
                }

                val summary = BuildStudioResolvedAssetsSummary(
                    materialsResolved = materialsResolved,
                    meshesResolved = meshesResolved,
                    sculptsResolved = sculptsResolved,
                )
                if (summary.anyResolved && isCurrent(capturedGeneration, effectiveGrid)) {
                    withContext(mainDispatcher ?: Dispatchers.Main.immediate) {
                        if (isCurrent(capturedGeneration, effectiveGrid)) {
                            onResolved(summary)
                        }
                    }
                }
            } catch (e: CancellationException) {
                synchronized(lock) {
                    releaseUnfinishedAttemptsLocked(
                        capturedGeneration = capturedGeneration,
                        remainingMaterialIds = remainingMaterialIds,
                        remainingMeshIds = remainingMeshIds,
                        remainingSculptIds = remainingSculptIds,
                    )
                }
                throw e
            }
        }
        val _ = job.invokeOnCompletion { cause ->
            if (cause is CancellationException) {
                synchronized(lock) {
                    releaseUnfinishedAttemptsLocked(
                        capturedGeneration = capturedGeneration,
                        remainingMaterialIds = remainingMaterialIds,
                        remainingMeshIds = remainingMeshIds,
                        remainingSculptIds = remainingSculptIds,
                    )
                }
            }
        }
        return job
    }

    /**
     * Releases decoded materials, meshes, sculpt maps, and attempt entries that are no longer
     * referenced by any prim in [objects] (e.g. after deletions or asset swaps).
     *
     * Removed UUIDs are also cleared from attempt tracking so undo actions or re-added prims can
     * re-resolve them from `.pfs` bytes or disk cache.
     */
    fun pruneUnreferenced(objects: Iterable<SimObject>) {
        val referenced = collectReferencedAssetIds(objects)
        synchronized(lock) {
            resolvedBaseMaterialBytes = pruneUnreferencedCacheLocked(
                cache = resolvedBaseMaterials,
                attempts = attemptedBaseMaterials,
                currentBytes = resolvedBaseMaterialBytes,
                referencedIds = referenced.materialIds,
            )
            resolvedMeshBytes = pruneUnreferencedCacheLocked(
                cache = resolvedMeshes,
                attempts = attemptedMeshes,
                currentBytes = resolvedMeshBytes,
                referencedIds = referenced.meshIds,
            )
            resolvedSculptBytes = pruneUnreferencedCacheLocked(
                cache = resolvedSculpts,
                attempts = attemptedSculpts,
                currentBytes = resolvedSculptBytes,
                referencedIds = referenced.sculptIds,
            )
        }
    }

    /**
     * Enforces [deviceTier] entry and heap-byte budgets against currently resident caches (e.g.
     * after a runtime [DeviceTier] downgrade).
     *
     * Evicts unreferenced entries first, then lowest-priority entries according to
     * [prioritizedObjects] order (breaking ties by LRU recency), and clears evicted UUIDs from
     * attempt tracking so they remain reloadable.
     */
    fun enforceBudget(
        deviceTier: DeviceTier,
        prioritizedObjects: Iterable<SimObject> = emptyList(),
    ) {
        val budget = cacheBudgetProvider(deviceTier)
        val prioritized = collectReferencedAssetIds(prioritizedObjects)
        synchronized(lock) {
            resolvedBaseMaterialBytes = enforceBudgetOnCacheLocked(
                cache = resolvedBaseMaterials,
                attempts = attemptedBaseMaterials,
                currentBytes = resolvedBaseMaterialBytes,
                maxEntries = budget.maxMaterialEntries,
                maxBytes = budget.maxMaterialBytes,
                prioritizedIds = prioritized.materialIds,
            )
            resolvedMeshBytes = enforceBudgetOnCacheLocked(
                cache = resolvedMeshes,
                attempts = attemptedMeshes,
                currentBytes = resolvedMeshBytes,
                maxEntries = budget.maxMeshEntries,
                maxBytes = budget.maxMeshBytes,
                prioritizedIds = prioritized.meshIds,
            )
            resolvedSculptBytes = enforceBudgetOnCacheLocked(
                cache = resolvedSculpts,
                attempts = attemptedSculpts,
                currentBytes = resolvedSculptBytes,
                maxEntries = budget.maxSculptEntries,
                maxBytes = budget.maxSculptBytes,
                prioritizedIds = prioritized.sculptIds,
            )
        }
    }

    /**
     * Clears attempted-miss tracking so assets that previously failed or were absent can be
     * retried when the scene or project changes (no persistent negative caching).
     *
     * Increments [generation] so any superseded in-flight resolution job cannot remove a
     * replacement job's active attempt tracking or publish stale results.
     */
    fun clearMisses() {
        synchronized(lock) {
            val _ = generation.incrementAndGet()
            attemptedBaseMaterials.clear()
            attemptedMeshes.clear()
            attemptedSculpts.clear()
        }
    }

    /** Clears all cached decoded materials, meshes, sculpts, and attempt tracking. */
    fun clearAll() {
        synchronized(lock) {
            val _ = generation.incrementAndGet()
            resolvedBaseMaterials.clear()
            resolvedMeshes.clear()
            resolvedSculpts.clear()
            resolvedBaseMaterialBytes = 0L
            resolvedMeshBytes = 0L
            resolvedSculptBytes = 0L
            attemptedBaseMaterials.clear()
            attemptedMeshes.clear()
            attemptedSculpts.clear()
        }
    }

    companion object {
        /** Matches [MaterialFetcher.estimateMaterialBytes] heap accounting for a parsed glTF material. */
        internal fun estimateMaterialBytes(material: GltfMaterial): Long {
            val baseOverhead = 192L
            val textureEntries = material.textures.size * 64L
            val transformEntries = material.transforms.size * 80L
            return baseOverhead + textureEntries + transformEntries
        }
    }
}

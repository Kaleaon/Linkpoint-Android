package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.CacheBucket
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.image.J2kDecoder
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * Tier-aware entry and byte budgets for [BuildStudioAsyncAssetResolver]'s decoded asset caches.
 */
data class BuildStudioAssetCacheBudget(
    val maxMeshBytes: Long,
    val maxMeshEntries: Int,
    val maxSculptBytes: Long,
    val maxSculptEntries: Int,
    val maxMaterialBytes: Long,
    val maxMaterialEntries: Int,
) {
    init {
        require(maxMeshBytes >= 0L) { "maxMeshBytes must be >= 0" }
        require(maxMeshEntries >= 0) { "maxMeshEntries must be >= 0" }
        require(maxSculptBytes >= 0L) { "maxSculptBytes must be >= 0" }
        require(maxSculptEntries >= 0) { "maxSculptEntries must be >= 0" }
        require(maxMaterialBytes >= 0L) { "maxMaterialBytes must be >= 0" }
        require(maxMaterialEntries >= 0) { "maxMaterialEntries must be >= 0" }
    }

    companion object {
        private const val MIB: Long = 1024L * 1024L

        const val CONSTRAINED_DEFAULT_MAX_MESH_BYTES: Long = 12L * MIB
        const val CONSTRAINED_DEFAULT_MAX_MESH_ENTRIES: Int = 64
        const val CONSTRAINED_DEFAULT_MAX_SCULPT_BYTES: Long = 2L * MIB
        const val CONSTRAINED_DEFAULT_MAX_SCULPT_ENTRIES: Int = 32
        const val CONSTRAINED_DEFAULT_MAX_MATERIAL_BYTES: Long = 1L * MIB
        const val CONSTRAINED_DEFAULT_MAX_MATERIAL_ENTRIES: Int = 128

        const val STANDARD_DEFAULT_MAX_MESH_BYTES: Long = MeshFetcher.DEFAULT_MAX_DECODED_MESH_CACHE_BYTES
        const val STANDARD_DEFAULT_MAX_MESH_ENTRIES: Int = MeshFetcher.DEFAULT_MAX_DECODED_MESH_ENTRIES
        const val STANDARD_DEFAULT_MAX_SCULPT_BYTES: Long = SculptFetcher.DEFAULT_MAX_SCULPT_CACHE_BYTES
        const val STANDARD_DEFAULT_MAX_SCULPT_ENTRIES: Int = 96
        const val STANDARD_DEFAULT_MAX_MATERIAL_BYTES: Long = MaterialFetcher.DEFAULT_MAX_MATERIAL_CACHE_BYTES
        const val STANDARD_DEFAULT_MAX_MATERIAL_ENTRIES: Int = 384

        private const val MIN_SCULPT_ENTRIES: Int = 16
        private const val MIN_MATERIAL_ENTRIES: Int = 32

        /**
         * Derives entry and byte limits from [deviceTier] and an optional [memoryBudgetProfile].
         *
         * When [memoryBudgetProfile] is provided, uses its `meshDecodedCacheBytes`,
         * `meshDecodedCacheEntries`, `sculptCacheBytes`, and `materialCacheBytes` fields and
         * scales sculpt/material entry caps proportionally for the active tier. When null, falls
         * back to conservative [DeviceTier] defaults.
         */
        fun forDeviceTier(
            deviceTier: DeviceTier,
            memoryBudgetProfile: MemoryBudgetProfile? = null,
        ): BuildStudioAssetCacheBudget {
            val defaultSculptEntries = if (deviceTier == DeviceTier.CONSTRAINED) {
                CONSTRAINED_DEFAULT_MAX_SCULPT_ENTRIES
            } else {
                STANDARD_DEFAULT_MAX_SCULPT_ENTRIES
            }
            val defaultMaterialEntries = if (deviceTier == DeviceTier.CONSTRAINED) {
                CONSTRAINED_DEFAULT_MAX_MATERIAL_ENTRIES
            } else {
                STANDARD_DEFAULT_MAX_MATERIAL_ENTRIES
            }
            if (memoryBudgetProfile != null) {
                val maxMeshBytes = memoryBudgetProfile.meshDecodedCacheBytes.coerceAtLeast(1L)
                val maxMeshEntries = memoryBudgetProfile.meshDecodedCacheEntries.coerceAtLeast(1)
                val maxSculptBytes = memoryBudgetProfile.sculptCacheBytes.coerceAtLeast(1L)
                val maxMaterialBytes = memoryBudgetProfile.materialCacheBytes.coerceAtLeast(1L)
                val sculptRatio = (maxSculptBytes.toDouble() / STANDARD_DEFAULT_MAX_SCULPT_BYTES.toDouble())
                    .coerceIn(0.25, 1.0)
                val materialRatio = (maxMaterialBytes.toDouble() / STANDARD_DEFAULT_MAX_MATERIAL_BYTES.toDouble())
                    .coerceIn(0.25, 1.0)
                val maxSculptEntries = (defaultSculptEntries * sculptRatio)
                    .toInt()
                    .coerceIn(MIN_SCULPT_ENTRIES, defaultSculptEntries)
                val maxMaterialEntries = (defaultMaterialEntries * materialRatio)
                    .toInt()
                    .coerceIn(MIN_MATERIAL_ENTRIES, defaultMaterialEntries)
                return BuildStudioAssetCacheBudget(
                    maxMeshBytes = maxMeshBytes,
                    maxMeshEntries = maxMeshEntries,
                    maxSculptBytes = maxSculptBytes,
                    maxSculptEntries = maxSculptEntries,
                    maxMaterialBytes = maxMaterialBytes,
                    maxMaterialEntries = maxMaterialEntries,
                )
            }
            return when (deviceTier) {
                DeviceTier.CONSTRAINED -> BuildStudioAssetCacheBudget(
                    maxMeshBytes = CONSTRAINED_DEFAULT_MAX_MESH_BYTES,
                    maxMeshEntries = CONSTRAINED_DEFAULT_MAX_MESH_ENTRIES,
                    maxSculptBytes = CONSTRAINED_DEFAULT_MAX_SCULPT_BYTES,
                    maxSculptEntries = CONSTRAINED_DEFAULT_MAX_SCULPT_ENTRIES,
                    maxMaterialBytes = CONSTRAINED_DEFAULT_MAX_MATERIAL_BYTES,
                    maxMaterialEntries = CONSTRAINED_DEFAULT_MAX_MATERIAL_ENTRIES,
                )

                DeviceTier.STANDARD,
                DeviceTier.HIGH_END,
                -> BuildStudioAssetCacheBudget(
                    maxMeshBytes = STANDARD_DEFAULT_MAX_MESH_BYTES,
                    maxMeshEntries = STANDARD_DEFAULT_MAX_MESH_ENTRIES,
                    maxSculptBytes = STANDARD_DEFAULT_MAX_SCULPT_BYTES,
                    maxSculptEntries = STANDARD_DEFAULT_MAX_SCULPT_ENTRIES,
                    maxMaterialBytes = STANDARD_DEFAULT_MAX_MATERIAL_BYTES,
                    maxMaterialEntries = STANDARD_DEFAULT_MAX_MATERIAL_ENTRIES,
                )
            }
        }
    }
}

/** Summary of offline Build Studio assets resolved in a background batch. */
data class BuildStudioResolvedAssetsSummary(
    val materialsResolved: Int = 0,
    val meshesResolved: Int = 0,
    val sculptsResolved: Int = 0,
) {
    val anyResolved: Boolean
        get() = materialsResolved > 0 || meshesResolved > 0 || sculptsResolved > 0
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
 * Strictly offline, async asset resolver and bounded LRU in-memory cache for
 * [OfflineBuildStudioRenderer] and [OfflineBuildStudioSession].
 *
 * All disk reads (`CacheBucket.GLTF_ASSETS`, `CacheBucket.MESHES_ASSETS`, `CacheBucket.TEXTURES`),
 * [LlMesh.decode], and [J2kDecoder.decode] execute exclusively on [ioDispatcher]. Main-thread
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
    memoryBudgetProfile: MemoryBudgetProfile? = null,
    initialBudget: BuildStudioAssetCacheBudget? = null,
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
        try {
            LlMesh.decode(
                asset = bytes,
                preferred = lod,
                maxInflatedBytes = maxInflatedBytes,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    },
    private val sculptDecoder: (ByteArray, Long) -> J2kImage? = { bytes, maxSourcePixels ->
        try {
            J2kDecoder.decode(
                bytes = bytes,
                discardLevels = 0,
                maxSourcePixels = maxSourcePixels.coerceAtLeast(1L),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    },
) {
    private class CacheEntry<T>(
        val value: T,
        val bytes: Long,
    )

    /** Access-order LRU cache guarded externally by [lock]. */
    private class BoundedLruCache<T>(
        var maxEntries: Int,
        var maxBytes: Long,
    ) {
        val entries = LinkedHashMap<UUID, CacheEntry<T>>(16, 0.75f, true)
        var residentBytes: Long = 0L
            private set

        fun get(id: UUID): T? = entries[id]?.value

        fun containsKey(id: UUID): Boolean = id in entries

        /**
         * Inserts [value] with estimated [bytes] if it fits within [maxEntries] and [maxBytes].
         * Returns `true` when cached, or `false` when skipped because [bytes] exceeds [maxBytes]
         * or [maxEntries] is zero. Evicts eldest entries as needed and invokes [onEvict] for each.
         */
        fun put(
            id: UUID,
            value: T,
            bytes: Long,
            onEvict: (UUID) -> Unit,
        ): Boolean {
            val clampedBytes = bytes.coerceAtLeast(1L)
            if (maxEntries <= 0 || clampedBytes > maxBytes) {
                return false
            }
            val previous = entries.remove(id)
            if (previous != null) {
                residentBytes = (residentBytes - previous.bytes).coerceAtLeast(0L)
            }
            entries[id] = CacheEntry(value = value, bytes = clampedBytes)
            residentBytes += clampedBytes
            evictToLimits(targetMaxEntries = maxEntries, targetMaxBytes = maxBytes, onEvict = onEvict)
            return true
        }

        fun evictToLimits(
            targetMaxEntries: Int,
            targetMaxBytes: Long,
            onEvict: (UUID) -> Unit,
        ) {
            val safeMaxEntries = targetMaxEntries.coerceAtLeast(0)
            val safeMaxBytes = targetMaxBytes.coerceAtLeast(0L)
            val iterator = entries.entries.iterator()
            while ((entries.size > safeMaxEntries || residentBytes > safeMaxBytes) && iterator.hasNext()) {
                val eldest = iterator.next()
                iterator.remove()
                residentBytes = (residentBytes - eldest.value.bytes).coerceAtLeast(0L)
                onEvict(eldest.key)
            }
        }

        fun clear() {
            entries.clear()
            residentBytes = 0L
        }
    }

    private val lock = Any()
    private var budget: BuildStudioAssetCacheBudget = initialBudget
        ?: BuildStudioAssetCacheBudget.forDeviceTier(deviceTierProvider(), memoryBudgetProfile)
    private val resolvedBaseMaterials = BoundedLruCache<GltfMaterial>(
        maxEntries = budget.maxMaterialEntries,
        maxBytes = budget.maxMaterialBytes,
    )
    private val resolvedMeshes = BoundedLruCache<LlMesh.Decoded>(
        maxEntries = budget.maxMeshEntries,
        maxBytes = budget.maxMeshBytes,
    )
    private val resolvedSculpts = BoundedLruCache<J2kImage>(
        maxEntries = budget.maxSculptEntries,
        maxBytes = budget.maxSculptBytes,
    )
    private val attemptedBaseMaterials = HashSet<UUID>()
    private val attemptedMeshes = HashSet<UUID>()
    private val attemptedSculpts = HashSet<UUID>()
    private var generation: Long = 0L

    internal val activeBudget: BuildStudioAssetCacheBudget
        get() = synchronized(lock) { budget }

    internal val residentMaterialBytes: Long
        get() = synchronized(lock) { resolvedBaseMaterials.residentBytes }

    internal val residentMeshBytes: Long
        get() = synchronized(lock) { resolvedMeshes.residentBytes }

    internal val residentSculptBytes: Long
        get() = synchronized(lock) { resolvedSculpts.residentBytes }

    internal val residentMaterialCount: Int
        get() = synchronized(lock) { resolvedBaseMaterials.entries.size }

    internal val residentMeshCount: Int
        get() = synchronized(lock) { resolvedMeshes.entries.size }

    internal val residentSculptCount: Int
        get() = synchronized(lock) { resolvedSculpts.entries.size }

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
        return synchronized(lock) { resolvedBaseMaterials.get(materialId) }
    }

    /** Pure in-memory lookup for a decoded [LlMesh.Decoded]. Never performs disk I/O or decoding. */
    fun peekMesh(assetId: UUID, preferredLod: String? = null): LlMesh.Decoded? {
        if (isSentinelAssetId(assetId)) return null
        return synchronized(lock) { resolvedMeshes.get(assetId) }
    }

    /** Pure in-memory lookup for a decoded sculpt [J2kImage]. Never performs disk I/O or decoding. */
    fun peekSculpt(assetId: UUID): J2kImage? {
        if (isSentinelAssetId(assetId)) return null
        return synchronized(lock) { resolvedSculpts.get(assetId) }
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
                    if (!resolvedBaseMaterials.containsKey(matId) && matId !in attemptedBaseMaterials) {
                        val _ = missingMaterials.add(matId)
                    }
                }
                val sculpt = obj.sculpt ?: continue
                val assetId = sculpt.assetId
                if (isSentinelAssetId(assetId)) continue
                when (sculpt.kind) {
                    SculptKind.MESH -> {
                        if (!resolvedMeshes.containsKey(assetId) && assetId !in attemptedMeshes) {
                            val _ = missingMeshes.add(assetId)
                        }
                    }

                    SculptKind.SCULPT -> {
                        if (!resolvedSculpts.containsKey(assetId) && assetId !in attemptedSculpts) {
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

        val resolutionGeneration = synchronized(lock) {
            for (id in pending.materialIds) {
                val _ = attemptedBaseMaterials.add(id)
            }
            for (id in pending.meshIds) {
                val _ = attemptedMeshes.add(id)
            }
            for (id in pending.sculptIds) {
                val _ = attemptedSculpts.add(id)
            }
            generation
        }

        val effectiveGrid = effectiveGridKeyProvider()
        val deviceTier = deviceTierProvider()
        val maxInflatedMeshBytes = if (deviceTier == DeviceTier.CONSTRAINED) {
            LlMesh.CONSTRAINED_MAX_INFLATED_BYTES
        } else {
            LlMesh.DEFAULT_MAX_INFLATED_BYTES
        }
        val maxSculptSourcePixels = DressingRoomTextureBudget.forDeviceTier(deviceTier)
            .maxSourcePixels
            .coerceAtLeast(1L)

        return scope.launch(ioDispatcher) {
            var materialsResolved = 0
            var meshesResolved = 0
            var sculptsResolved = 0

            for (matId in pending.materialIds) {
                val parsed = projectBaseMaterialProvider(matId)
                    ?: assetCacheManager
                        ?.readCachedBytesForGrid(effectiveGrid, CacheBucket.GLTF_ASSETS, "mat_$matId")
                        ?.let(materialParser)
                if (parsed != null) {
                    val estimatedBytes = estimateMaterialBytes(parsed)
                    val cached = synchronized(lock) {
                        if (generation != resolutionGeneration) return@launch
                        resolvedBaseMaterials.put(matId, parsed, estimatedBytes) { evictedId ->
                            val _ = attemptedBaseMaterials.remove(evictedId)
                        }
                    }
                    if (cached) {
                        materialsResolved++
                    }
                }
            }

            for (meshId in pending.meshIds) {
                val bytes = projectMeshBytesProvider(meshId)
                    ?: assetCacheManager
                        ?.readCachedBytesForGrid(effectiveGrid, CacheBucket.MESHES_ASSETS, "mesh_$meshId")
                val decoded = bytes?.let { meshDecoder(it, DEFAULT_PREFERRED_MESH_LOD, maxInflatedMeshBytes) }
                if (decoded != null && decoded.faces.isNotEmpty()) {
                    val estimatedBytes = MeshFetcher.estimateDecodedMeshBytes(decoded)
                    val cached = synchronized(lock) {
                        if (generation != resolutionGeneration) return@launch
                        resolvedMeshes.put(meshId, decoded, estimatedBytes) { evictedId ->
                            val _ = attemptedMeshes.remove(evictedId)
                        }
                    }
                    if (cached) {
                        meshesResolved++
                    }
                }
            }

            for (sculptId in pending.sculptIds) {
                val bytes = projectSculptBytesProvider(sculptId)
                    ?: assetCacheManager
                        ?.readCachedBytesForGrid(effectiveGrid, CacheBucket.TEXTURES, "tex_$sculptId")
                val decoded = bytes?.let { sculptDecoder(it, maxSculptSourcePixels) }
                if (decoded != null) {
                    val estimatedBytes = decoded.data.size.toLong()
                    val cached = synchronized(lock) {
                        if (generation != resolutionGeneration) return@launch
                        resolvedSculpts.put(sculptId, decoded, estimatedBytes) { evictedId ->
                            val _ = attemptedSculpts.remove(evictedId)
                        }
                    }
                    if (cached) {
                        sculptsResolved++
                    }
                }
            }

            val summary = BuildStudioResolvedAssetsSummary(
                materialsResolved = materialsResolved,
                meshesResolved = meshesResolved,
                sculptsResolved = sculptsResolved,
            )
            val isStale = synchronized(lock) { generation != resolutionGeneration }
            if (!isStale && summary.anyResolved) {
                withContext(mainDispatcher ?: Dispatchers.Main.immediate) {
                    onResolved(summary)
                }
            }
        }
    }

    /**
     * Evicts oldest cached assets according to OS memory pressure [tier].
     *
     * On [MemoryTrimTier.MODERATE] and [MemoryTrimTier.NORMAL], evicts least-recently-used entries
     * down to partial entry and byte caps and removes evicted UUIDs from the matching `attempted*`
     * sets so active scene assets can re-resolve on demand. On [MemoryTrimTier.AGGRESSIVE], clears
     * all caches and invalidates in-flight resolution batches via [clearAll].
     */
    fun onTrimMemory(tier: MemoryTrimTier) {
        if (tier.isAggressive) {
            clearAll()
            return
        }
        val fraction = tier.gpuTextureBudgetFraction.coerceIn(0.0, 1.0)
        synchronized(lock) {
            resolvedBaseMaterials.evictToLimits(
                targetMaxEntries = (resolvedBaseMaterials.maxEntries * fraction).toInt(),
                targetMaxBytes = (resolvedBaseMaterials.maxBytes * fraction).toLong(),
            ) { evictedId ->
                val _ = attemptedBaseMaterials.remove(evictedId)
            }
            resolvedMeshes.evictToLimits(
                targetMaxEntries = (resolvedMeshes.maxEntries * fraction).toInt(),
                targetMaxBytes = (resolvedMeshes.maxBytes * fraction).toLong(),
            ) { evictedId ->
                val _ = attemptedMeshes.remove(evictedId)
            }
            resolvedSculpts.evictToLimits(
                targetMaxEntries = (resolvedSculpts.maxEntries * fraction).toInt(),
                targetMaxBytes = (resolvedSculpts.maxBytes * fraction).toLong(),
            ) { evictedId ->
                val _ = attemptedSculpts.remove(evictedId)
            }
        }
    }

    /**
     * Recalculates cache caps at runtime for [deviceTier] and optional [memoryBudgetProfile].
     *
     * Immediately evicts oldest entries on downgrade (clearing evicted UUIDs from attempt sets),
     * and drops non-resident attempt entries on upgrade so previously skipped assets can retry.
     */
    fun updateBudget(
        deviceTier: DeviceTier,
        memoryBudgetProfile: MemoryBudgetProfile? = null,
    ) {
        updateBudget(BuildStudioAssetCacheBudget.forDeviceTier(deviceTier, memoryBudgetProfile))
    }

    internal fun updateBudget(newBudget: BuildStudioAssetCacheBudget) {
        synchronized(lock) {
            val previous = budget
            budget = newBudget

            resolvedBaseMaterials.maxEntries = newBudget.maxMaterialEntries
            resolvedBaseMaterials.maxBytes = newBudget.maxMaterialBytes
            resolvedBaseMaterials.evictToLimits(
                targetMaxEntries = newBudget.maxMaterialEntries,
                targetMaxBytes = newBudget.maxMaterialBytes,
            ) { evictedId ->
                val _ = attemptedBaseMaterials.remove(evictedId)
            }
            if (newBudget.maxMaterialEntries > previous.maxMaterialEntries ||
                newBudget.maxMaterialBytes > previous.maxMaterialBytes
            ) {
                val _ = attemptedBaseMaterials.retainAll(resolvedBaseMaterials.entries.keys)
            }

            resolvedMeshes.maxEntries = newBudget.maxMeshEntries
            resolvedMeshes.maxBytes = newBudget.maxMeshBytes
            resolvedMeshes.evictToLimits(
                targetMaxEntries = newBudget.maxMeshEntries,
                targetMaxBytes = newBudget.maxMeshBytes,
            ) { evictedId ->
                val _ = attemptedMeshes.remove(evictedId)
            }
            if (newBudget.maxMeshEntries > previous.maxMeshEntries ||
                newBudget.maxMeshBytes > previous.maxMeshBytes
            ) {
                val _ = attemptedMeshes.retainAll(resolvedMeshes.entries.keys)
            }

            resolvedSculpts.maxEntries = newBudget.maxSculptEntries
            resolvedSculpts.maxBytes = newBudget.maxSculptBytes
            resolvedSculpts.evictToLimits(
                targetMaxEntries = newBudget.maxSculptEntries,
                targetMaxBytes = newBudget.maxSculptBytes,
            ) { evictedId ->
                val _ = attemptedSculpts.remove(evictedId)
            }
            if (newBudget.maxSculptEntries > previous.maxSculptEntries ||
                newBudget.maxSculptBytes > previous.maxSculptBytes
            ) {
                val _ = attemptedSculpts.retainAll(resolvedSculpts.entries.keys)
            }
        }
    }

    /**
     * Clears attempted-miss tracking so assets that previously failed or were absent can be
     * retried when the scene or project changes (no persistent negative caching).
     */
    fun clearMisses() {
        synchronized(lock) {
            attemptedBaseMaterials.clear()
            attemptedMeshes.clear()
            attemptedSculpts.clear()
        }
    }

    /** Clears all cached decoded materials, meshes, sculpts, and attempt tracking. */
    fun clearAll() {
        synchronized(lock) {
            generation++
            resolvedBaseMaterials.clear()
            resolvedMeshes.clear()
            resolvedSculpts.clear()
            attemptedBaseMaterials.clear()
            attemptedMeshes.clear()
            attemptedSculpts.clear()
        }
    }

    companion object {
        private const val DEFAULT_PREFERRED_MESH_LOD = "high_lod"

        /** Estimates JVM heap footprint of a parsed [GltfMaterial], matching `MaterialFetcher.estimateMaterialBytes`. */
        internal fun estimateMaterialBytes(material: GltfMaterial): Long {
            val baseOverhead = 192L
            val textureEntries = material.textures.size * 64L
            val transformEntries = material.transforms.size * 80L
            return baseOverhead + textureEntries + transformEntries
        }
    }
}

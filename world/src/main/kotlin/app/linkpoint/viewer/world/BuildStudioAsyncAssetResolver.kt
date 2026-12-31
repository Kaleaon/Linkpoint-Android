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
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.SimObject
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
) {
    private val lock = Any()
    private val generation = AtomicLong(0L)
    private val resolvedBaseMaterials = LinkedHashMap<UUID, GltfMaterial>()
    private val resolvedMeshes = LinkedHashMap<UUID, LlMesh.Decoded>()
    private val resolvedSculpts = LinkedHashMap<UUID, J2kImage>()
    private val attemptedBaseMaterials = HashSet<UUID>()
    private val attemptedMeshes = HashSet<UUID>()
    private val attemptedSculpts = HashSet<UUID>()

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
        return synchronized(lock) { resolvedBaseMaterials[materialId] }
    }

    /** Pure in-memory lookup for a decoded [LlMesh.Decoded]. Never performs disk I/O or decoding. */
    fun peekMesh(assetId: UUID, preferredLod: String? = null): LlMesh.Decoded? {
        if (isSentinelAssetId(assetId)) return null
        return synchronized(lock) { resolvedMeshes[assetId] }
    }

    /** Pure in-memory lookup for a decoded sculpt [J2kImage]. Never performs disk I/O or decoding. */
    fun peekSculpt(assetId: UUID): J2kImage? {
        if (isSentinelAssetId(assetId)) return null
        return synchronized(lock) { resolvedSculpts[assetId] }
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
                                resolvedBaseMaterials[matId] = parsed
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
                                resolvedMeshes[meshId] = decoded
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
                                resolvedSculpts[sculptId] = decoded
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
            attemptedBaseMaterials.clear()
            attemptedMeshes.clear()
            attemptedSculpts.clear()
        }
    }
}

package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.CacheBucket
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.image.J2kDecoder
import app.linkpoint.core.image.J2kHeader
import app.linkpoint.core.image.J2kImage
import app.linkpoint.core.image.TextureBlockCompressor
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureEviction
import app.linkpoint.core.image.TextureMemoryTier
import app.linkpoint.core.image.TextureOps
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.AvatarAppearanceResolver
import app.linkpoint.core.scene.AvatarAppearanceState
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.BundledAnims
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.PlanarUvProjector
import app.linkpoint.core.scene.PrimVolume
import app.linkpoint.core.scene.Sculpt
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.wireOverrideSlot
import app.linkpoint.viewer.data.OutfitAppearanceSnapshot
import kotlinx.coroutines.CancellationException
import java.util.UUID

/**
 * Audit summary of cached vs. missing/evicted disk assets for an [OutfitAppearanceSnapshot].
 */
data class DressingRoomAssetAudit(
    val totalMeshes: Int = 0,
    val cachedMeshes: Int = 0,
    val totalTextures: Int = 0,
    val cachedTextures: Int = 0,
    val totalMaterials: Int = 0,
    val cachedMaterials: Int = 0,
    val totalSculpts: Int = 0,
    val cachedSculpts: Int = 0,
) {
    val missingMeshes: Int get() = (totalMeshes - cachedMeshes).coerceAtLeast(0)
    val missingTextures: Int get() = (totalTextures - cachedTextures).coerceAtLeast(0)
    val missingMaterials: Int get() = (totalMaterials - cachedMaterials).coerceAtLeast(0)
    val missingSculpts: Int get() = (totalSculpts - cachedSculpts).coerceAtLeast(0)
    val totalReferenced: Int get() = totalMeshes + totalTextures + totalMaterials + totalSculpts
    val totalCached: Int get() = cachedMeshes + cachedTextures + cachedMaterials + cachedSculpts
    val totalMissing: Int get() = missingMeshes + missingTextures + missingMaterials + missingSculpts
    val hasMissingAssets: Boolean get() = totalMissing > 0
}

/**
 * Pure-Kotlin texture decode budget resolved from [DeviceTier], [DeviceTierDefaults], and
 * [TextureMemoryTier] for offline dressing room asset loading.
 */
data class DressingRoomTextureBudget(
    val maxTextureDim: Int,
    val maxSourcePixels: Long,
    val maxDecodedBytes: Long,
) {
    companion object {
        fun forDeviceTier(deviceTier: DeviceTier): DressingRoomTextureBudget {
            val textureTier = TextureMemoryTier.fromDeviceTier(deviceTier)
            val tierDefaults = DeviceTierDefaults.forTier(deviceTier)
            val maxDim = minOf(
                OfflineDressingRoomAssetLoader.MAX_OFFLINE_TEXTURE_DIM,
                tierDefaults.maxTextureDimension,
                textureTier.maxDimension,
            )
            return DressingRoomTextureBudget(
                maxTextureDim = maxDim,
                maxSourcePixels = textureTier.maxSourcePixels,
                maxDecodedBytes = textureTier.maxDecodedCacheBytes,
            )
        }
    }
}

/**
 * Decoded offline assets resolved purely from [AssetCacheManager] buckets for one outfit snapshot.
 */
data class OfflineDecodedOutfitAssets(
    val audit: DressingRoomAssetAudit,
    val meshes: Map<UUID, LlMesh.Decoded>,
    val materials: Map<UUID, GltfMaterial>,
    val textures: Map<UUID, TextureData>,
    val nonEssentialPbrTextureIds: Set<UUID> = emptySet(),
    val sculpts: Map<UUID, J2kImage> = emptyMap(),
    val preparedTextures: Map<DressingRoomTextureKey, TextureData> = emptyMap(),
) {
    /**
     * Returns a copy with all decoded CPU-side [TextureData] buffers cleared once they have
     * been uploaded to Filament GPU textures, keeping meshes, sculpt maps, materials, audit, and
     * PBR metadata intact.
     */
    fun withoutTextureBuffers(): OfflineDecodedOutfitAssets = if (textures.isEmpty() && preparedTextures.isEmpty()) {
        this
    } else {
        copy(textures = emptyMap(), preparedTextures = emptyMap())
    }
}

/** Tier-scaled cap on resident GPU textures uploaded by [OfflineDressingRoomRenderer]. */
fun maxOfflineGpuTexturesForTier(deviceTier: DeviceTier): Int = when (deviceTier) {
    DeviceTier.CONSTRAINED -> 16
    DeviceTier.STANDARD -> 32
    DeviceTier.HIGH_END -> 48
}

/**
 * Resolves static (non-rigged) attachment geometry for [OfflineDressingRoomRenderer].
 *
 * Dispatches cached `SculptKind.MESH` faces, cached `SculptKind.SCULPT` maps via [Sculpt.build],
 * and falls back to [PrimVolume.build] for regular prims or missing/invalid sculpt maps.
 * Bakes negative-scale mirroring via [Geometry.mirrorFace] and planar UV projection via
 * [PlanarUvProjector.applyIfNeeded] so uploaded unit-space faces match live Filament and GLES
 * rendering when paired with positive-only attachment scales.
 */
fun resolveOfflineStaticAttachmentFaces(
    obj: SimObject,
    loaded: OfflineDecodedOutfitAssets?,
    sculptGridSize: Int = Sculpt.DEFAULT_MAX_GRID,
): List<MeshFace> {
    val rawFaces = when (val sculpt = obj.sculpt) {
        null -> PrimVolume.build(obj.params).faces

        else -> when (sculpt.kind) {
            SculptKind.MESH -> loaded?.meshes?.get(sculpt.assetId)?.faces.orEmpty()

            SculptKind.SCULPT -> {
                val sculptImage = loaded?.sculpts?.get(sculpt.assetId)
                if (sculptImage != null && sculptImage.width > 0 && sculptImage.height > 0 && sculptImage.components > 0) {
                    try {
                        listOf(Sculpt.build(sculptImage, sculpt.type, maxGrid = sculptGridSize))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        PrimVolume.build(obj.params).faces
                    }
                } else {
                    PrimVolume.build(obj.params).faces
                }
            }

            SculptKind.NONE -> PrimVolume.build(obj.params).faces
        }
    }
    if (rawFaces.isEmpty()) return rawFaces
    val mirrorMask = Geometry.mirrorMask(obj.scale.x, obj.scale.y, obj.scale.z)
    val mirroredFaces = if (mirrorMask == 0) {
        rawFaces
    } else {
        rawFaces.map { Geometry.mirrorFace(it, mirrorMask) }
    }
    return PlanarUvProjector.applyIfNeeded(mirroredFaces, obj.scale, obj.textures)
}

/**
 * Upload all non-degenerate static attachment faces for one attachment object through a single
 * consolidated buffer upload call ([uploadConsolidated]) so multi-face attachments stay within
 * `CONSTRAINED_DRESSING_ROOM` handle-arena budgets.
 */
internal fun <F> uploadOfflineStaticAttachmentFaces(
    faces: List<MeshFace>,
    uploadConsolidated: (List<MeshFace>) -> List<F>,
): List<F> {
    val validFaces = faces.filter { it.vertexCount > 0 && it.indices.isNotEmpty() }
    if (validFaces.isEmpty()) return emptyList()
    return uploadConsolidated(validFaces)
}

/**
 * Snapshot-aware texture UUID resolver for the offline dressing room.
 *
 * Maps Bakes on Mesh (`IMG_USE_BAKED_*`) sentinels to concrete baked texture UUIDs using
 * [OutfitAppearanceSnapshot.bakedSlotTextures] and [AvatarAppearanceResolver.bakedTextureFor],
 * and filters out null, unset, blank, invisible, and unresolved sentinel UUIDs so invalid IDs
 * never enter disk cache lookups, audit counts, or GPU upload keys.
 */
internal class OfflineSnapshotTextureResolver(
    private val snapshot: OutfitAppearanceSnapshot,
) {
    private val parsedAvatarTe: TextureEntry? by lazy(LazyThreadSafetyMode.NONE) {
        if (snapshot.textureEntryBytes.isNotEmpty()) {
            runCatching { TextureEntry.parse(snapshot.textureEntryBytes) }.getOrNull()
        } else {
            null
        }
    }

    private val synthAppearance: AvatarAppearanceState by lazy(LazyThreadSafetyMode.NONE) {
        AvatarAppearanceState(
            avatarId = snapshot.avatarId,
            textures = parsedAvatarTe,
            textureEntryBytes = snapshot.textureEntryBytes,
            visualParams = snapshot.visualParams,
            appearanceVersion = snapshot.appearanceVersion,
            cofVersion = snapshot.cofVersion,
            hoverHeight = snapshot.hoverHeight.toVec3(),
            authoritativeTexturesReceived = parsedAvatarTe != null,
            authoritativeAppearanceReceived = true,
            persistedVisualParams = snapshot.persistedVisualParams,
        )
    }

    fun resolve(rawId: UUID?): UUID? {
        if (rawId == null) return null
        val bomSlot = AvatarTextureSlots.BOM_UUID_TO_SLOT[rawId]
        val candidate = if (bomSlot != null) {
            snapshot.bakedSlotTextures[bomSlot]?.takeUnless { AvatarTextureSlots.isUnsetTexture(it) }
                ?: AvatarAppearanceResolver.bakedTextureFor(bomSlot, synthAppearance, parsedAvatarTe)
        } else {
            rawId
        }
        return candidate?.takeIf(::isConcreteOfflineTextureId)
    }

    private fun isConcreteOfflineTextureId(id: UUID): Boolean = id != FaceAppearance.NULL_ID &&
        id != FaceAppearance.BLANK_ID &&
        !AvatarTextureSlots.isUnsetTexture(id) &&
        !AvatarTextureSlots.isInvisibleTexture(id) &&
        !AvatarTextureSlots.isBomSentinel(id)
}

/**
 * Strictly offline, read-only asset resolver that reads meshes, sculpt maps, `.anim` keyframes,
 * textures, and glTF PBR materials from [AssetCacheManager] per-grid buckets without touching any
 * network socket.
 */
object OfflineDressingRoomAssetLoader {
    const val MAX_OFFLINE_TEXTURE_DIM: Int = 512

    internal fun resolveGridCacheKey(
        snapshotGridKey: String,
        fallbackGridKey: String,
        gridCacheKeyResolver: (String) -> String = GridCacheKey::sanitize,
    ): String {
        val candidate = snapshotGridKey.trim().ifEmpty { fallbackGridKey.trim() }
        if (candidate.isEmpty()) return GridCacheKey.DEFAULT
        val resolved = gridCacheKeyResolver(candidate).trim()
        if (resolved.isNotEmpty()) return GridCacheKey.sanitize(resolved)
        val fallback = fallbackGridKey.trim()
        if (fallback.isNotEmpty()) {
            val resolvedFallback = gridCacheKeyResolver(fallback).trim()
            if (resolvedFallback.isNotEmpty()) return GridCacheKey.sanitize(resolvedFallback)
            return GridCacheKey.sanitize(fallback)
        }
        return GridCacheKey.sanitize(candidate)
    }

    fun auditSnapshot(
        snapshot: OutfitAppearanceSnapshot,
        gridKey: String,
        assetCacheManager: AssetCacheManager,
        gridCacheKeyResolver: (String) -> String = GridCacheKey::sanitize,
    ): DressingRoomAssetAudit {
        val effectiveGrid = resolveGridCacheKey(
            snapshotGridKey = snapshot.gridKey,
            fallbackGridKey = gridKey,
            gridCacheKeyResolver = gridCacheKeyResolver,
        )
        val refs = snapshot.referencedAssets()
        var cachedMeshes = 0
        for (id in refs.meshIds) {
            if (assetCacheManager.hasCachedEntryForGrid(effectiveGrid, CacheBucket.MESHES_ASSETS, "mesh_$id")) {
                cachedMeshes++
            }
        }
        var cachedSculpts = 0
        for (id in refs.sculptIds) {
            if (assetCacheManager.hasCachedEntryForGrid(effectiveGrid, CacheBucket.TEXTURES, "tex_$id")) {
                cachedSculpts++
            }
        }
        val textureResolver = OfflineSnapshotTextureResolver(snapshot)
        var cachedMaterials = 0
        val extraPbrTextureIds = LinkedHashSet<UUID>()
        for (id in refs.materialIds) {
            val bytes = assetCacheManager.readCachedBytesForGrid(effectiveGrid, CacheBucket.GLTF_ASSETS, "mat_$id")
            if (bytes != null) {
                cachedMaterials++
                runCatching { GltfMaterial.parseAsset(bytes) }.getOrNull()?.let { mat ->
                    for (texId in mat.textures.values) {
                        textureResolver.resolve(texId)?.let { resolved ->
                            val _ = extraPbrTextureIds.add(resolved)
                        }
                    }
                }
            }
        }
        for (att in snapshot.attachments) {
            for (override in att.materialOverrides.values) {
                override.textures.forEachIndexed { wireIdx, rawTexId ->
                    if (wireOverrideSlot(wireIdx) == null) return@forEachIndexed
                    textureResolver.resolve(rawTexId)?.let { resolved ->
                        val _ = extraPbrTextureIds.add(resolved)
                    }
                }
            }
        }
        val allTextureIds = LinkedHashSet<UUID>(refs.textureIds.size + extraPbrTextureIds.size).apply {
            addAll(refs.textureIds)
            addAll(extraPbrTextureIds)
        }
        var cachedTextures = 0
        for (id in allTextureIds) {
            if (assetCacheManager.hasCachedEntryForGrid(effectiveGrid, CacheBucket.TEXTURES, "tex_$id")) {
                cachedTextures++
            }
        }
        return DressingRoomAssetAudit(
            totalMeshes = refs.meshIds.size,
            cachedMeshes = cachedMeshes,
            totalTextures = allTextureIds.size,
            cachedTextures = cachedTextures,
            totalMaterials = refs.materialIds.size,
            cachedMaterials = cachedMaterials,
            totalSculpts = refs.sculptIds.size,
            cachedSculpts = cachedSculpts,
        )
    }

    fun loadDecodedAssets(
        snapshot: OutfitAppearanceSnapshot,
        gridKey: String,
        assetCacheManager: AssetCacheManager,
        maxTextureDim: Int = MAX_OFFLINE_TEXTURE_DIM,
        maxSourcePixels: Long = J2kDecoder.DEFAULT_MAX_SOURCE_PIXELS,
        maxDecodedBytes: Long = TextureMemoryTier.STANDARD.maxDecodedCacheBytes,
        gridCacheKeyResolver: (String) -> String = GridCacheKey::sanitize,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        uploadCapabilities: StudioTextureUploadCapabilities? = null,
        blockCompressor: TextureBlockCompressor? = NativeTextureCompressor,
    ): OfflineDecodedOutfitAssets {
        val effectiveGrid = resolveGridCacheKey(
            snapshotGridKey = snapshot.gridKey,
            fallbackGridKey = gridKey,
            gridCacheKeyResolver = gridCacheKeyResolver,
        )
        val decodePolicy = OfflineAssetDecodePolicy.forDeviceTier(deviceTier)
        val refs = snapshot.referencedAssets()
        val meshes = LinkedHashMap<UUID, LlMesh.Decoded>()
        for (id in refs.meshIds) {
            val bytes = assetCacheManager.readCachedBytesForGrid(effectiveGrid, CacheBucket.MESHES_ASSETS, "mesh_$id")
                ?: continue
            OfflineAssetDecoder.decodeMesh(bytes, decodePolicy)?.let { decoded ->
                meshes[id] = decoded
            }
        }

        val safeMaxSourcePixels = maxSourcePixels.coerceAtLeast(1L)
        val sculpts = LinkedHashMap<UUID, J2kImage>()
        for (id in refs.sculptIds) {
            val bytes = assetCacheManager.readCachedBytesForGrid(effectiveGrid, CacheBucket.TEXTURES, "tex_$id")
                ?: continue
            val decoded = OfflineAssetDecoder.decodeSculpt(bytes, decodePolicy) ?: continue
            sculpts[id] = decoded
        }

        val textureResolver = OfflineSnapshotTextureResolver(snapshot)
        val materials = LinkedHashMap<UUID, GltfMaterial>()
        val pbrBaseColorTextureIds = LinkedHashSet<UUID>()
        val pbrAuxTextureIds = LinkedHashSet<UUID>()
        for (id in refs.materialIds) {
            val bytes = assetCacheManager.readCachedBytesForGrid(effectiveGrid, CacheBucket.GLTF_ASSETS, "mat_$id")
                ?: continue
            runCatching { GltfMaterial.parseAsset(bytes) }.getOrNull()?.let { mat ->
                materials[id] = mat
                for ((slot, texId) in mat.textures) {
                    val resolved = textureResolver.resolve(texId) ?: continue
                    if (slot == TextureSlot.BASE_COLOR) {
                        val _ = pbrBaseColorTextureIds.add(resolved)
                    } else {
                        val _ = pbrAuxTextureIds.add(resolved)
                    }
                }
            }
        }
        for (att in snapshot.attachments) {
            for (override in att.materialOverrides.values) {
                override.textures.forEachIndexed { wireIdx, rawTexId ->
                    val slot = wireOverrideSlot(wireIdx) ?: return@forEachIndexed
                    val resolved = textureResolver.resolve(rawTexId) ?: continue
                    if (slot == TextureSlot.BASE_COLOR) {
                        val _ = pbrBaseColorTextureIds.add(resolved)
                    } else {
                        val _ = pbrAuxTextureIds.add(resolved)
                    }
                }
            }
        }
        for (legacyMat in snapshot.legacyMaterials.values) {
            textureResolver.resolve(legacyMat.normMap)?.let { resolved ->
                val _ = pbrAuxTextureIds.add(resolved)
            }
            textureResolver.resolve(legacyMat.specMap)?.let { resolved ->
                val _ = pbrAuxTextureIds.add(resolved)
            }
        }

        // Priority order:
        // 1. BoM baked textures (already ordered first inside refs.textureIds by OutfitAppearanceSnapshot.referencedAssets)
        // 2. Attachment diffuse textures (remaining non-auxiliary refs.textureIds) and glTF/override BASE_COLOR textures
        // 3. Non-essential glTF/override PBR auxiliary maps (NORMAL, METALLIC_ROUGHNESS, EMISSIVE, OCCLUSION, SPECULAR)
        val primaryTextureIds = LinkedHashSet<UUID>(refs.textureIds.size + pbrBaseColorTextureIds.size).apply {
            for (texId in refs.textureIds) {
                if (texId !in refs.auxiliaryPbrTextureIds) {
                    val _ = add(texId)
                }
            }
            addAll(pbrBaseColorTextureIds)
        }
        val nonEssentialPbrTextureIds = LinkedHashSet<UUID>(pbrAuxTextureIds.size).apply {
            for (texId in pbrAuxTextureIds) {
                if (texId !in primaryTextureIds) {
                    val _ = add(texId)
                }
            }
        }
        val allTextureIds = LinkedHashSet<UUID>(primaryTextureIds.size + nonEssentialPbrTextureIds.size).apply {
            addAll(primaryTextureIds)
            addAll(nonEssentialPbrTextureIds)
        }

        val textures = LinkedHashMap<UUID, TextureData>()
        val preparedTextures = LinkedHashMap<DressingRoomTextureKey, TextureData>()
        val usagesById = if (uploadCapabilities != null) {
            LinkedHashMap<UUID, LinkedHashSet<TextureUsage>>().apply {
                for (key in collectDressingRoomTextureKeys(snapshot, materials)) {
                    val usages = getOrPut(key.id) { LinkedHashSet() }
                    val _ = usages.add(key.usage)
                }
            }
        } else {
            emptyMap()
        }
        val targetMax = maxTextureDim.coerceAtLeast(64)
        val safeMaxDecodedBytes = maxDecodedBytes.coerceAtLeast(0L)
        var decodedBytes = 0L
        for (id in allTextureIds) {
            if (decodedBytes >= safeMaxDecodedBytes) break
            val bytes = assetCacheManager.readCachedBytesForGrid(effectiveGrid, CacheBucket.TEXTURES, "tex_$id")
                ?: continue
            if (uploadCapabilities != null) {
                val img = runCatching {
                    val discardLevels = J2kHeader.discardLevelsFor(bytes, targetMax)
                    J2kDecoder.decode(
                        bytes = bytes,
                        discardLevels = discardLevels,
                        maxSourcePixels = safeMaxSourcePixels,
                    )
                }.getOrNull() ?: continue
                val usages = usagesById[id]?.takeIf { it.isNotEmpty() } ?: setOf(TextureUsage.SRGB_COLOR)
                val preparedEntries = ArrayList<Pair<DressingRoomTextureKey, TextureData>>(usages.size)
                var idBytes = 0L
                var metadataSource: TextureData? = null
                for (usage in usages) {
                    val sized = TextureOps.downsampleToMaxDimension(img, targetMax, usage)
                    val topDown = TextureOps.toTopDownRgba(sized)
                    val base = TextureData(
                        width = sized.width,
                        height = sized.height,
                        hasAlpha = topDown.hasAlpha,
                        levels = listOf(topDown.rgba),
                        isFullyTransparent = topDown.isFullyTransparent,
                        isTopDown = true,
                    )
                    val prepared = prepareStudioTextureMipChain(
                        base = base,
                        usage = usage,
                        capabilities = uploadCapabilities,
                        blockCompressor = blockCompressor,
                    )
                    val entryBytes = TextureEviction.gpuBytes(prepared).coerceAtLeast(
                        prepared.levels.sumOf { it.size.toLong() },
                    )
                    idBytes += entryBytes
                    val _ = preparedEntries.add(DressingRoomTextureKey.forUsage(id, usage) to prepared)
                    if (usage == TextureUsage.SRGB_COLOR || metadataSource == null) {
                        metadataSource = base
                    }
                }
                if (idBytes <= 0L || decodedBytes + idBytes > safeMaxDecodedBytes) {
                    break
                }
                for ((key, prepared) in preparedEntries) {
                    preparedTextures[key] = prepared
                }
                metadataSource?.let { meta ->
                    textures[id] = TextureData(
                        width = meta.width,
                        height = meta.height,
                        hasAlpha = meta.hasAlpha,
                        levels = emptyList(),
                        isFullyTransparent = meta.isFullyTransparent,
                        isTopDown = meta.isTopDown,
                    )
                }
                decodedBytes += idBytes
            } else {
                val decoded = runCatching {
                    val discardLevels = J2kHeader.discardLevelsFor(bytes, targetMax)
                    val img = J2kDecoder.decode(
                        bytes = bytes,
                        discardLevels = discardLevels,
                        maxSourcePixels = safeMaxSourcePixels,
                    )
                    val sized = TextureOps.downsampleToMaxDimension(img, targetMax)
                    val topDown = TextureOps.toTopDownRgba(sized)
                    TextureData(
                        width = sized.width,
                        height = sized.height,
                        hasAlpha = topDown.hasAlpha,
                        levels = listOf(topDown.rgba),
                        isFullyTransparent = topDown.isFullyTransparent,
                        isTopDown = true,
                    )
                }.getOrNull() ?: continue
                val texBytes = decoded.levels.sumOf { it.size.toLong() }
                if (decodedBytes + texBytes > safeMaxDecodedBytes) {
                    break
                }
                textures[id] = decoded
                decodedBytes += texBytes
            }
        }

        val audit = DressingRoomAssetAudit(
            totalMeshes = refs.meshIds.size,
            cachedMeshes = meshes.size,
            totalTextures = allTextureIds.size,
            cachedTextures = textures.size,
            totalMaterials = refs.materialIds.size,
            cachedMaterials = materials.size,
            totalSculpts = refs.sculptIds.size,
            cachedSculpts = sculpts.size,
        )
        return OfflineDecodedOutfitAssets(
            audit = audit,
            meshes = meshes,
            materials = materials,
            textures = textures,
            nonEssentialPbrTextureIds = nonEssentialPbrTextureIds,
            sculpts = sculpts,
            preparedTextures = preparedTextures,
        )
    }

    /** Resolves an `.anim` asset from [BundledAnims] or local `MESHES_ASSETS` disk cache only. */
    fun hasCachedAnimation(
        animId: UUID,
        gridKey: String,
        assetCacheManager: AssetCacheManager,
        gridCacheKeyResolver: (String) -> String = GridCacheKey::sanitize,
    ): Boolean {
        if (BundledAnims.contains(animId)) return true
        val effectiveGrid = resolveGridCacheKey(
            snapshotGridKey = "",
            fallbackGridKey = gridKey,
            gridCacheKeyResolver = gridCacheKeyResolver,
        )
        return assetCacheManager.hasCachedEntryForGrid(effectiveGrid, CacheBucket.MESHES_ASSETS, "anim_$animId")
    }
}

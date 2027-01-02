package app.linkpoint.core.scene

import app.linkpoint.core.image.J2kDecoder
import app.linkpoint.core.image.J2kHeader
import app.linkpoint.core.image.J2kImage
import app.linkpoint.core.image.TextureOps
import app.linkpoint.core.image.TextureUsage
import java.util.UUID

/**
 * Shared geometry and PBR material resolver builders for [PrimToColladaExporter].
 *
 * Used by both offline Build Studio exports (`OfflineColladaExportHelper`) and live in-world
 * exports (`InWorldColladaExportCoordinator`) so uploaded meshes (`SculptKind.MESH`), sculpted
 * prims (`SculptKind.SCULPT`), foliage (`PCode.isFoliage`), and glTF PBR materials +
 * [MaterialOverride]s resolve identically with bounded LRU decode caches.
 */
object ColladaAssetResolvers {
    const val DEFAULT_SCULPT_MAX_DIMENSION: Int = 64
    const val DEFAULT_SCULPT_CACHE_MAX_BYTES: Long = 512L * 1024L
    const val DEFAULT_SCULPT_CACHE_MAX_ENTRIES: Int = 32
    const val DEFAULT_MESH_CACHE_MAX_BYTES: Long = 8L * 1024L * 1024L
    const val DEFAULT_MESH_CACHE_MAX_ENTRIES: Int = 32

    private const val SCULPT_CACHE_ENTRY_OVERHEAD_BYTES: Long = 64L
    private const val MESH_CACHE_ENTRY_OVERHEAD_BYTES: Long = 128L
    private const val MESH_FACE_OVERHEAD_BYTES: Long = 64L

    /** Default fallback display name for a prim when no audited name is available. */
    fun defaultPrimDisplayName(obj: SimObject, idx: Int = 0): String = "Prim_${obj.localId.takeIf { it != 0L } ?: idx}"

    /** Returns true if any prim in [prims] uses foliage, sculpt, or uploaded mesh geometry. */
    fun hasCustomGeometry(prims: List<SimObject>): Boolean = prims.any { obj ->
        if (PCode.isFoliage(obj.pcode)) return@any true
        val sculpt = obj.sculpt
        sculpt != null && sculpt.kind != SculptKind.NONE
    }

    /** Resolves parametric prim or foliage geometry without custom mesh/sculpt decoding. */
    fun resolveDefaultGeometry(obj: SimObject, detail: Int): PrimMesh = if (PCode.isFoliage(obj.pcode)) {
        val tier = MeshLod.detailTierForPrimDetail(detail)
        PrimMesh(FoliageMeshGenerator.build(obj, detailTier = tier, heightmap = null))
    } else {
        PrimVolume.build(obj.params, detail)
    }

    /**
     * Builds a bounded-LRU geometry resolver for [PrimToColladaExporter.exportLinksetToWriter] and
     * [PrimToColladaExporter.exportLinksetLodPackageToDirectory].
     */
    fun buildGeometryResolver(
        meshBytesProvider: ((UUID) -> ByteArray?)? = null,
        sculptBytesProvider: ((UUID) -> ByteArray?)? = null,
        decodedMeshProvider: ((UUID, String?) -> LlMesh.Decoded?)? = null,
        decodedSculptProvider: ((UUID) -> J2kImage?)? = null,
        editableMeshProvider: ((Long) -> EditableStudioMesh?)? = null,
        primNameProvider: ((SimObject) -> String)? = null,
        restrictedAssetIds: Set<UUID> = emptySet(),
        maxMeshInflatedBytes: Int = AssetStreamingTier.STANDARD.meshMaxInflatedBytes,
        maxSculptSourcePixels: Long = AssetStreamingTier.STANDARD.sculptMaxSourcePixels,
        maxSculptCacheBytes: Long = DEFAULT_SCULPT_CACHE_MAX_BYTES,
        maxMeshCacheBytes: Long = DEFAULT_MESH_CACHE_MAX_BYTES,
        warnings: MutableList<String>,
    ): (SimObject, Int) -> PrimMesh {
        val safeMaxMeshInflatedBytes = maxMeshInflatedBytes.coerceAtLeast(1)
        val safeMaxSculptSourcePixels = maxSculptSourcePixels.coerceAtLeast(1L)
        val safeMaxSculptCacheBytes = maxSculptCacheBytes.coerceAtLeast(0L)
        val safeMaxMeshCacheBytes = maxMeshCacheBytes.coerceAtLeast(0L)
        val decodedSculptCache = LinkedHashMap<UUID, SculptCacheEntry>(16, 0.75f, true)
        var cachedSculptBytes = 0L
        val decodedMeshCache = LinkedHashMap<Pair<UUID, String>, MeshCacheEntry>(16, 0.75f, true)
        var cachedMeshBytes = 0L
        val warnedAssets = HashSet<Pair<Long, UUID>>()

        fun putSculptCache(assetId: UUID, image: J2kImage?, hadRawBytes: Boolean) {
            if (safeMaxSculptCacheBytes <= 0L) return
            val entryBytes = (image?.data?.size?.toLong() ?: 0L) + SCULPT_CACHE_ENTRY_OVERHEAD_BYTES
            if (entryBytes > safeMaxSculptCacheBytes) return
            val previous = decodedSculptCache.remove(assetId)
            if (previous != null) {
                cachedSculptBytes -= previous.byteSize
            }
            decodedSculptCache[assetId] = SculptCacheEntry(
                image = image,
                hadRawBytes = hadRawBytes,
                byteSize = entryBytes,
            )
            cachedSculptBytes += entryBytes
            val iter = decodedSculptCache.entries.iterator()
            while (iter.hasNext() && (cachedSculptBytes > safeMaxSculptCacheBytes || decodedSculptCache.size > DEFAULT_SCULPT_CACHE_MAX_ENTRIES)) {
                val eldest = iter.next()
                cachedSculptBytes -= eldest.value.byteSize
                iter.remove()
            }
        }

        fun putMeshCache(key: Pair<UUID, String>, decoded: LlMesh.Decoded?, hadRawBytes: Boolean) {
            if (safeMaxMeshCacheBytes <= 0L) return
            val entryBytes = estimateDecodedMeshBytes(decoded)
            if (entryBytes > safeMaxMeshCacheBytes) return
            val previous = decodedMeshCache.remove(key)
            if (previous != null) {
                cachedMeshBytes -= previous.byteSize
            }
            decodedMeshCache[key] = MeshCacheEntry(
                decoded = decoded,
                hadRawBytes = hadRawBytes,
                byteSize = entryBytes,
            )
            cachedMeshBytes += entryBytes
            val iter = decodedMeshCache.entries.iterator()
            while (iter.hasNext() && (cachedMeshBytes > safeMaxMeshCacheBytes || decodedMeshCache.size > DEFAULT_MESH_CACHE_MAX_ENTRIES)) {
                val eldest = iter.next()
                cachedMeshBytes -= eldest.value.byteSize
                iter.remove()
            }
        }

        return { obj, detail ->
            val editableMesh = editableMeshProvider?.invoke(obj.localId)
            if (editableMesh != null) {
                editableMesh.toPrimMesh()
            } else if (PCode.isFoliage(obj.pcode)) {
                resolveDefaultGeometry(obj, detail)
            } else {
                val sculpt = obj.sculpt
                if (sculpt == null || sculpt.kind == SculptKind.NONE) {
                    PrimVolume.build(obj.params, detail)
                } else {
                    val primName = primNameProvider?.invoke(obj)?.takeIf { it.isNotBlank() }
                        ?: defaultPrimDisplayName(obj)
                    val assetId = sculpt.assetId
                    when (sculpt.kind) {
                        SculptKind.MESH -> {
                            val lodName = lodNameForDetail(detail)
                            val cacheKey = assetId to lodName
                            val cachedEntry = decodedMeshCache[cacheKey]
                            val hadRawBytes: Boolean
                            val decoded: LlMesh.Decoded? = if (cachedEntry != null) {
                                hadRawBytes = cachedEntry.hadRawBytes
                                cachedEntry.decoded
                            } else {
                                val rawBytes = meshBytesProvider?.invoke(assetId)?.takeIf { it.isNotEmpty() }
                                hadRawBytes = rawBytes != null
                                val resolved = if (rawBytes != null) {
                                    runCatching {
                                        LlMesh.decode(
                                            asset = rawBytes,
                                            preferred = lodName,
                                            maxInflatedBytes = safeMaxMeshInflatedBytes,
                                        )
                                    }.getOrNull()
                                } else {
                                    decodedMeshProvider?.invoke(assetId, lodName)
                                }
                                putMeshCache(cacheKey, resolved, hadRawBytes)
                                resolved
                            }
                            if (decoded != null && decoded.faces.isNotEmpty()) {
                                PrimMesh(decoded.faces)
                            } else {
                                if (warnedAssets.add(obj.localId to assetId)) {
                                    val reason = when {
                                        assetId in restrictedAssetIds -> "is not permitted for export"
                                        hadRawBytes -> "could not be decoded"
                                        else -> "is missing"
                                    }
                                    warnings += "Prim '$primName' mesh asset $assetId $reason; falling back to parametric prim geometry."
                                }
                                PrimVolume.build(obj.params, detail)
                            }
                        }

                        SculptKind.SCULPT -> {
                            val cachedEntry = decodedSculptCache[assetId]
                            val hadRawBytes: Boolean
                            val image: J2kImage? = if (cachedEntry != null) {
                                hadRawBytes = cachedEntry.hadRawBytes
                                cachedEntry.image
                            } else {
                                val rawBytes = sculptBytesProvider?.invoke(assetId)?.takeIf { it.isNotEmpty() }
                                hadRawBytes = rawBytes != null
                                val resolved = if (rawBytes != null) {
                                    runCatching {
                                        val decoded = J2kDecoder.decode(
                                            bytes = rawBytes,
                                            discardLevels = J2kHeader.discardLevelsFor(rawBytes, DEFAULT_SCULPT_MAX_DIMENSION),
                                            maxSourcePixels = safeMaxSculptSourcePixels,
                                        )
                                        TextureOps.downsampleToMaxDimension(
                                            img = decoded,
                                            targetMaxDimension = DEFAULT_SCULPT_MAX_DIMENSION,
                                            usage = TextureUsage.LINEAR_DATA,
                                        )
                                    }.getOrNull()
                                } else {
                                    decodedSculptProvider?.invoke(assetId)?.let { decoded ->
                                        TextureOps.downsampleToMaxDimension(
                                            img = decoded,
                                            targetMaxDimension = DEFAULT_SCULPT_MAX_DIMENSION,
                                            usage = TextureUsage.LINEAR_DATA,
                                        )
                                    }
                                }
                                putSculptCache(assetId, resolved, hadRawBytes)
                                resolved
                            }
                            if (image != null) {
                                PrimMesh(listOf(Sculpt.build(image, sculpt.type, maxGrid = sculptGridForDetail(detail))))
                            } else {
                                if (warnedAssets.add(obj.localId to assetId)) {
                                    val reason = when {
                                        assetId in restrictedAssetIds -> "is not permitted for export"
                                        hadRawBytes -> "could not be decoded"
                                        else -> "is missing"
                                    }
                                    warnings += "Prim '$primName' sculpt map $assetId $reason; falling back to parametric prim geometry."
                                }
                                PrimVolume.build(obj.params, detail)
                            }
                        }

                        SculptKind.NONE -> PrimVolume.build(obj.params, detail)
                    }
                }
            }
        }
    }

    /**
     * Builds a PBR face material resolver for [PrimToColladaExporter.exportLinksetToWriter] and
     * [PrimToColladaExporter.exportLinksetLodPackageToDirectory], combining base [GltfMaterial]
     * assets with per-face [MaterialOverride]s and recording fallback warnings.
     */
    fun buildPbrResolver(
        baseMaterialProvider: ((UUID) -> GltfMaterial?)? = null,
        materialOverridesProvider: ((Long) -> Map<Int, MaterialOverride>?)? = null,
        primNameProvider: ((SimObject) -> String)? = null,
        undecodableMaterialIds: Set<UUID> = emptySet(),
        restrictedMaterialIds: Set<UUID> = emptySet(),
        warnings: MutableList<String>,
    ): (SimObject) -> Map<Int, ResolvedPbr> {
        val warnedMissingMaterials = HashSet<Pair<Long, UUID>>()

        return { obj ->
            val overrides = materialOverridesProvider?.invoke(obj.localId).orEmpty()
            val faceIndices = LinkedHashSet<Int>()
            for (idx in obj.materialIds.indices) {
                val matId = obj.materialIds[idx]
                if (matId != FaceAppearance.NULL_ID && matId != BLANK_MATERIAL_ASSET_ID) {
                    val _ = faceIndices.add(idx)
                }
            }
            for (idx in overrides.keys) {
                val _ = faceIndices.add(idx)
            }
            if (faceIndices.isEmpty()) {
                emptyMap()
            } else {
                val primName = primNameProvider?.invoke(obj)?.takeIf { it.isNotBlank() }
                    ?: defaultPrimDisplayName(obj)
                val resolved = LinkedHashMap<Int, ResolvedPbr>(faceIndices.size)
                for (faceIdx in faceIndices.sorted()) {
                    val baseId = obj.materialIds.getOrNull(faceIdx)
                        ?.takeUnless { it == FaceAppearance.NULL_ID || it == BLANK_MATERIAL_ASSET_ID }
                    val override = overrides[faceIdx]
                    val baseMat = baseId?.let { id -> baseMaterialProvider?.invoke(id) }
                    if (baseId != null && baseMat == null && warnedMissingMaterials.add(obj.localId to baseId)) {
                        val reason = when {
                            baseId in restrictedMaterialIds -> "is not permitted for export"
                            baseId in undecodableMaterialIds -> "could not be decoded"
                            else -> "is missing"
                        }
                        warnings += "Prim '$primName' PBR material asset $baseId $reason; using fallback material values."
                    }
                    if (baseMat != null || override != null) {
                        resolved[faceIdx] = ResolvedPbr.resolve(baseMat, override)
                    }
                }
                resolved
            }
        }
    }

    private fun lodNameForDetail(detail: Int): String {
        val idx = MeshLod.PRIM_DETAIL_STEPS.indexOf(detail)
        return if (idx in MeshLod.LOD_NAMES.indices) MeshLod.LOD_NAMES[idx] else "high_lod"
    }

    private fun sculptGridForDetail(detail: Int): Int {
        val idx = MeshLod.PRIM_DETAIL_STEPS.indexOf(detail)
        return if (idx in MeshLod.SCULPT_GRID_STEPS.indices) {
            MeshLod.SCULPT_GRID_STEPS[idx]
        } else {
            Sculpt.DEFAULT_MAX_GRID
        }
    }

    private class SculptCacheEntry(
        val image: J2kImage?,
        val hadRawBytes: Boolean,
        val byteSize: Long,
    )

    private class MeshCacheEntry(
        val decoded: LlMesh.Decoded?,
        val hadRawBytes: Boolean,
        val byteSize: Long,
    )

    private fun estimateDecodedMeshBytes(decoded: LlMesh.Decoded?): Long {
        if (decoded == null) return MESH_CACHE_ENTRY_OVERHEAD_BYTES
        var total = MESH_CACHE_ENTRY_OVERHEAD_BYTES
        for (face in decoded.faces) {
            total += MESH_FACE_OVERHEAD_BYTES
            total += face.positions.size.toLong() * Float.SIZE_BYTES
            total += face.normals.size.toLong() * Float.SIZE_BYTES
            total += face.uvs.size.toLong() * Float.SIZE_BYTES
            total += face.indices.size.toLong() * Int.SIZE_BYTES
            face.skinJoints?.let { total += it.size.toLong() * Int.SIZE_BYTES }
            face.skinWeights?.let { total += it.size.toLong() * Float.SIZE_BYTES }
        }
        decoded.skin?.let { skin ->
            total += skin.bindShape.size.toLong() * Float.SIZE_BYTES
            for (matrix in skin.inverseBind) {
                total += matrix.size.toLong() * Float.SIZE_BYTES
            }
            skin.altInverseBind?.forEach { matrix ->
                total += matrix.size.toLong() * Float.SIZE_BYTES
            }
        }
        return total
    }
}

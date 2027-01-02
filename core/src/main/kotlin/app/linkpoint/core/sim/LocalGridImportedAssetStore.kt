package app.linkpoint.core.sim

import app.linkpoint.core.scene.GltfMaterial
import java.util.Locale
import java.util.UUID

/**
 * Live project PBR materials and bundled assets collected from [LocalGridServer]'s unified asset
 * store for a snapshot of scene prims.
 */
data class LocalGridProjectAssets(
    val pbrMaterials: Map<UUID, GltfMaterial>,
    val assets: Map<UUID, PfsBundledAsset>,
)

internal data class ImportedAssetRecord(
    val bytes: ByteArray,
    val pfsKind: PfsAssetKind? = null,
    val pfsExtension: String? = null,
    val oarAssetType: Int? = null,
    val oarExtension: String? = null,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ImportedAssetRecord) return false
        return bytes.contentEquals(other.bytes) &&
            pfsKind == other.pfsKind &&
            pfsExtension == other.pfsExtension &&
            oarAssetType == other.oarAssetType &&
            oarExtension == other.oarExtension
    }

    override fun hashCode(): Int {
        var result = bytes.contentHashCode()
        result = 31 * result + (pfsKind?.hashCode() ?: 0)
        result = 31 * result + (pfsExtension?.hashCode() ?: 0)
        result = 31 * result + (oarAssetType ?: 0)
        result = 31 * result + (oarExtension?.hashCode() ?: 0)
        return result
    }
}

/**
 * Authoritative session-lifetime bytes and metadata for locally imported `.oar`, `.iar`, and
 * `.pfs` assets, not a disposable cache. Rejects an entire `.iar` batch before mutating inventory
 * if the retained store cannot admit it, and enforces [maxBytes]/[maxCount] budgets for `.oar`
 * and `.pfs` admissions.
 */
internal class LocalGridImportedAssetStore(
    private val maxBytes: Long,
    private val maxCount: Int,
) {
    private val lock = Any()
    private val entries = HashMap<UUID, ImportedAssetRecord>()
    private var totalBytes: Long = 0L

    fun putBatchCopy(assets: Map<UUID, IarArchiveAsset>) = synchronized(lock) {
        var resultingCount = entries.size.toLong()
        var resultingBytes = totalBytes
        for ((id, asset) in assets) {
            val prior = entries[id]
            if (prior == null) {
                resultingCount++
            } else {
                resultingBytes -= prior.bytes.size
            }
            val size = asset.data.size.toLong()
            if (size > maxBytes || resultingBytes > Long.MAX_VALUE - size) {
                throw IarLimitExceededException(
                    IarLimitType.MAX_IMPORTED_ASSET_BYTES,
                    maxBytes,
                    "Local imported asset byte capacity exceeded",
                )
            }
            resultingBytes += size
        }
        if (resultingCount > maxCount) {
            throw IarLimitExceededException(
                IarLimitType.MAX_IMPORTED_ASSET_COUNT,
                maxCount.toLong(),
                "Local imported asset count capacity exceeded",
            )
        }
        if (resultingBytes > maxBytes) {
            throw IarLimitExceededException(
                IarLimitType.MAX_IMPORTED_ASSET_BYTES,
                maxBytes,
                "Local imported asset byte capacity exceeded",
            )
        }
        val copies = assets.mapValues { (_, asset) ->
            ImportedAssetRecord(
                bytes = asset.data.copyOf(),
                pfsKind = pfsKindFromOarAssetType(asset.assetType),
                pfsExtension = pfsKindFromOarAssetType(asset.assetType).defaultExtension,
                oarAssetType = asset.assetType,
                oarExtension = LocalGridOarCodec.assetFileSuffixForType(asset.assetType),
            )
        }
        entries.putAll(copies)
        totalBytes = resultingBytes
    }

    /**
     * Stores as many raw entries from [assets] as fit within [maxBytes] and [maxCount], making
     * defensive byte copies under [lock] and returning the set of committed asset UUIDs.
     */
    fun putWithinBudget(assets: Map<UUID, ByteArray>): Set<UUID> {
        if (assets.isEmpty()) return emptySet()
        return putRecordsWithinBudget(assets.mapValues { (_, raw) -> ImportedAssetRecord(bytes = raw) })
    }

    /**
     * Stores as many metadata-annotated entries from [assets] as fit within [maxBytes] and
     * [maxCount], making defensive byte copies under [lock] and returning the set of committed
     * asset UUIDs without disturbing existing entries such as active `.iar` inventory assets.
     */
    fun putRecordsWithinBudget(assets: Map<UUID, ImportedAssetRecord>): Set<UUID> = synchronized(lock) {
        if (assets.isEmpty()) return@synchronized emptySet()
        val committed = LinkedHashSet<UUID>(assets.size)
        for ((id, record) in assets) {
            val raw = record.bytes
            if (raw.isEmpty()) continue
            val prior = entries[id]
            val nextCount = if (prior == null) entries.size + 1 else entries.size
            if (nextCount > maxCount) continue
            val priorSize = prior?.bytes?.size?.toLong() ?: 0L
            val size = raw.size.toLong()
            if (size > maxBytes || (totalBytes - priorSize) > maxBytes - size) continue
            entries[id] = record.copy(bytes = raw.copyOf())
            totalBytes = totalBytes - priorSize + size
            committed += id
        }
        committed
    }

    fun contains(assetId: UUID): Boolean = synchronized(lock) {
        assetId in entries
    }

    fun get(assetId: UUID): ByteArray? = synchronized(lock) {
        entries[assetId]?.bytes
    }

    fun getRecord(assetId: UUID): ImportedAssetRecord? = synchronized(lock) {
        entries[assetId]?.let { it.copy(bytes = it.bytes.copyOf()) }
    }

    fun retainedBytes(): Long = synchronized(lock) { totalBytes }

    fun size(): Int = synchronized(lock) { entries.size }

    companion object {
        fun fromOarAsset(asset: OarArchiveAsset): ImportedAssetRecord {
            val normalizedOarExt = asset.extension.trim().ifEmpty {
                LocalGridOarCodec.assetFileSuffixForType(asset.assetType)
            }
            val pfsKind = pfsKindFromOarAssetType(asset.assetType)
            val pfsExt = pfsExtensionFromOar(asset.assetType, normalizedOarExt, pfsKind)
            return ImportedAssetRecord(
                bytes = asset.data,
                pfsKind = pfsKind,
                pfsExtension = pfsExt,
                oarAssetType = asset.assetType,
                oarExtension = normalizedOarExt,
            )
        }

        fun fromGltfMaterial(material: GltfMaterial): ImportedAssetRecord = ImportedAssetRecord(
            bytes = material.encodeAsset(),
            pfsKind = PfsAssetKind.GLTF_MATERIAL,
            pfsExtension = PfsAssetKind.GLTF_MATERIAL.defaultExtension,
            oarAssetType = LocalGridOarCodec.ASSET_TYPE_MATERIAL,
            oarExtension = LocalGridOarCodec.assetFileSuffixForType(LocalGridOarCodec.ASSET_TYPE_MATERIAL),
        )

        fun fromPfsAsset(asset: PfsBundledAsset): ImportedAssetRecord {
            val bytes = if (asset.kind == PfsAssetKind.GLTF_MATERIAL) {
                normalizeMaterialAssetBytes(asset.bytes)
            } else {
                asset.bytes
            }
            val oarType = oarAssetTypeFromPfsKind(asset.kind)
            val oarExt = oarExtensionFromPfs(asset.extension, oarType)
            return ImportedAssetRecord(
                bytes = bytes,
                pfsKind = asset.kind,
                pfsExtension = asset.extension.ifBlank { asset.kind.defaultExtension },
                oarAssetType = oarType,
                oarExtension = oarExt,
            )
        }

        fun pfsKindFromOarAssetType(assetType: Int): PfsAssetKind = when (assetType) {
            LocalGridOarCodec.ASSET_TYPE_TEXTURE -> PfsAssetKind.TEXTURE
            LocalGridOarCodec.ASSET_TYPE_MESH -> PfsAssetKind.MESH
            LocalGridOarCodec.ASSET_TYPE_MATERIAL -> PfsAssetKind.GLTF_MATERIAL
            LocalGridOarCodec.ASSET_TYPE_LSL -> PfsAssetKind.SCRIPT
            LocalGridOarCodec.ASSET_TYPE_NOTECARD -> PfsAssetKind.NOTECARD
            else -> PfsAssetKind.BINARY
        }

        fun oarAssetTypeFromPfsKind(kind: PfsAssetKind): Int? = when (kind) {
            PfsAssetKind.TEXTURE, PfsAssetKind.SCULPT -> LocalGridOarCodec.ASSET_TYPE_TEXTURE
            PfsAssetKind.MESH -> LocalGridOarCodec.ASSET_TYPE_MESH
            PfsAssetKind.GLTF_MATERIAL -> LocalGridOarCodec.ASSET_TYPE_MATERIAL
            PfsAssetKind.SCRIPT -> LocalGridOarCodec.ASSET_TYPE_LSL
            PfsAssetKind.NOTECARD -> LocalGridOarCodec.ASSET_TYPE_NOTECARD
            PfsAssetKind.BINARY -> null
        }

        fun oarExtensionFromPfs(extension: String, oarAssetType: Int?): String? = when {
            extension.equals("jp2", ignoreCase = true) || extension.equals("j2k", ignoreCase = true) -> "texture.jp2"
            extension.equals("png", ignoreCase = true) -> "texture.png"
            extension.equals("llmesh", ignoreCase = true) -> "mesh.llmesh"
            extension.equals("gltf", ignoreCase = true) -> "prmat.dat"
            extension.equals("lsl", ignoreCase = true) || extension.equals("slua", ignoreCase = true) -> "lsltext.lsl"
            extension.equals("txt", ignoreCase = true) || extension.equals("notecard", ignoreCase = true) -> "notecard.txt"
            extension.isNotBlank() -> extension
            oarAssetType != null -> LocalGridOarCodec.assetFileSuffixForType(oarAssetType)
            else -> null
        }

        fun tryParseStoredMaterial(record: ImportedAssetRecord): GltfMaterial? {
            val fromLlsd = runCatching { GltfMaterial.parseAsset(record.bytes) }.getOrNull()
            if (fromLlsd != null) return fromLlsd
            if (record.pfsKind == PfsAssetKind.GLTF_MATERIAL) {
                return runCatching { GltfMaterial.parseGltf(String(record.bytes, Charsets.UTF_8)) }.getOrNull()
            }
            return null
        }

        private fun pfsExtensionFromOar(assetType: Int, oarExtension: String, pfsKind: PfsAssetKind): String {
            if (assetType == LocalGridOarCodec.ASSET_TYPE_MATERIAL) {
                return PfsAssetKind.GLTF_MATERIAL.defaultExtension
            }
            val dotIdx = oarExtension.lastIndexOf('.')
            val ext = if (dotIdx >= 0 && dotIdx + 1 < oarExtension.length) {
                oarExtension.substring(dotIdx + 1).trim().lowercase(Locale.ROOT)
            } else {
                ""
            }
            return ext.ifEmpty { pfsKind.defaultExtension }
        }

        private fun normalizeMaterialAssetBytes(raw: ByteArray): ByteArray {
            if (runCatching { GltfMaterial.parseAsset(raw) }.isSuccess) return raw
            val parsed = runCatching { GltfMaterial.parseGltf(String(raw, Charsets.UTF_8)) }.getOrNull()
            return parsed?.encodeAsset() ?: raw
        }
    }
}

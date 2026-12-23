package app.linkpoint.core.scene

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.LlsdDate
import app.linkpoint.core.llsd.asLlsdList
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.model.ObjectPermissionsLogic
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Permissions snapshot preserved inside a Firestorm `.oxp` v2 prim or inventory entry. */
data class OxpPermissionsMetadata(
    val creatorId: UUID = Llsd.NIL_UUID,
    val ownerId: UUID = Llsd.NIL_UUID,
    val groupId: UUID = Llsd.NIL_UUID,
    val baseMask: Long = ObjectPermissionsLogic.PERM_ALL,
    val ownerMask: Long = ObjectPermissionsLogic.PERM_ALL,
    val groupMask: Long = 0L,
    val everyoneMask: Long = 0L,
    val nextOwnerMask: Long = ObjectPermissionsLogic.PERM_ALL,
)

/** One task-inventory item stored inside an exported `.oxp` prim. */
data class OxpInventoryItem(
    val itemId: UUID,
    val assetId: UUID?,
    val name: String,
    val description: String = "",
    val assetType: Int,
    val invType: Int,
    val flags: Long = 0L,
    val permissions: OxpPermissionsMetadata = OxpPermissionsMetadata(),
)

/** Raw bundled asset payload stored inside a `.oxp` v2 ZIP archive. */
data class OxpBundledAsset(
    val assetId: UUID,
    val assetType: Int,
    val name: String = "",
    val extension: String = OxpArchiveCodec.defaultExtensionForAssetType(assetType),
    val bytes: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is OxpBundledAsset) return false
        return assetId == other.assetId &&
            assetType == other.assetType &&
            name == other.name &&
            extension == other.extension &&
            bytes.contentEquals(other.bytes)
    }

    override fun hashCode(): Int {
        var result = assetId.hashCode()
        result = 31 * result + assetType
        result = 31 * result + name.hashCode()
        result = 31 * result + extension.hashCode()
        result = 31 * result + bytes.contentHashCode()
        return result
    }
}

/** Single prim definition inside a Firestorm `.oxp` v2 linkset archive. */
data class OxpPrim(
    val linkNumber: Int = 1,
    val isRoot: Boolean = linkNumber == 1,
    val name: String = "Object",
    val description: String = "",
    val pcode: Int = PCode.PRIM,
    val clickAction: Int = ClickAction.TOUCH,
    val position: Vec3 = Vec3.ZERO,
    val rotation: Quat = Quat.IDENTITY,
    val scale: Vec3 = Vec3(0.5f, 0.5f, 0.5f),
    val params: PrimParams = PrimParams(),
    val flags: StudioPlanFlags = StudioPlanFlags(),
    val sculpt: SculptInfo? = null,
    val flexible: FlexibleParams? = null,
    val light: LightParams? = null,
    val lightImage: LightImageParams? = null,
    val particles: ParticleParams? = null,
    val physics: ObjectPhysicsData? = null,
    val textures: TextureEntry? = null,
    val pbrMaterialIds: List<UUID> = emptyList(),
    val permissions: OxpPermissionsMetadata = OxpPermissionsMetadata(),
    val contents: List<OxpInventoryItem> = emptyList(),
    val hoverText: String? = null,
    val hoverTextColor: Int? = null,
)

/** Aggregated counts of prims and bundled/referenced assets in an [OxpArchive]. */
data class OxpAssetSummary(
    val primCount: Int,
    val textureCount: Int,
    val pbrMaterialCount: Int,
    val scriptCount: Int,
    val notecardCount: Int,
    val soundCount: Int,
    val animationCount: Int,
    val otherAssetCount: Int,
) {
    val totalUploadableAssets: Int
        get() = textureCount + pbrMaterialCount + scriptCount + notecardCount + soundCount + animationCount
}

/** Complete in-memory representation of a Firestorm `.oxp` v2 backup archive. */
data class OxpArchive(
    val formatVersion: Int = OxpArchiveCodec.OXP_FORMAT_VERSION,
    val name: String,
    val description: String = "",
    val author: String = "",
    val gridName: String = "",
    val client: String = OxpArchiveCodec.DEFAULT_CLIENT_NAME,
    val creationDateIso: String = Instant.now().toString(),
    val linkset: List<OxpPrim>,
    val assets: Map<UUID, OxpBundledAsset> = emptyMap(),
    val legacyMaterials: Map<UUID, LegacyMaterial> = emptyMap(),
    val coordinateSpace: String? = null,
) {
    /** Index of the root prim within [linkset], defaulting to 0. */
    val rootIndex: Int
        get() = linkset.indexOfFirst { it.isRoot }.takeIf { it >= 0 } ?: 0

    /** True when the archive explicitly declares region-space prim coordinates in `manifest.xml`. */
    val hasRegionCoordinateSpace: Boolean
        get() = coordinateSpace.equals(OxpArchiveCodec.COORDINATE_SPACE_REGION, ignoreCase = true)

    /** Compute asset-type counts across the archive's prims, contents, and bundled payloads. */
    fun summarize(): OxpAssetSummary {
        val textureIds = LinkedHashSet<UUID>()
        val materialIds = LinkedHashSet<UUID>()
        var scriptCount = 0
        var notecardCount = 0
        var soundCount = 0
        var animationCount = 0
        var otherCount = 0

        for ((id, asset) in assets) {
            when (asset.assetType) {
                OxpArchiveCodec.ASSET_TYPE_TEXTURE,
                OxpArchiveCodec.ASSET_TYPE_TEXTURE_TGA,
                OxpArchiveCodec.ASSET_TYPE_SNAPSHOT,
                OxpArchiveCodec.ASSET_TYPE_IMAGE_TGA,
                OxpArchiveCodec.ASSET_TYPE_IMAGE_JPEG,
                -> textureIds += id

                OxpArchiveCodec.ASSET_TYPE_MATERIAL -> materialIds += id

                OxpArchiveCodec.ASSET_TYPE_LSL_TEXT -> scriptCount++

                OxpArchiveCodec.ASSET_TYPE_NOTECARD -> notecardCount++

                OxpArchiveCodec.ASSET_TYPE_SOUND,
                OxpArchiveCodec.ASSET_TYPE_SOUND_WAV,
                -> soundCount++

                OxpArchiveCodec.ASSET_TYPE_ANIMATION -> animationCount++

                else -> otherCount++
            }
        }

        // Also count task inventory scripts/notecards/sounds/animations even if their payload was not bundled separately.
        var contentScripts = 0
        var contentNotecards = 0
        var contentSounds = 0
        var contentAnimations = 0
        for (prim in linkset) {
            for (item in prim.contents) {
                when (item.assetType) {
                    OxpArchiveCodec.ASSET_TYPE_LSL_TEXT -> contentScripts++

                    OxpArchiveCodec.ASSET_TYPE_NOTECARD -> contentNotecards++

                    OxpArchiveCodec.ASSET_TYPE_SOUND,
                    OxpArchiveCodec.ASSET_TYPE_SOUND_WAV,
                    -> contentSounds++

                    OxpArchiveCodec.ASSET_TYPE_ANIMATION -> contentAnimations++
                }
            }
        }

        return OxpAssetSummary(
            primCount = linkset.size,
            textureCount = textureIds.size,
            pbrMaterialCount = materialIds.size,
            scriptCount = maxOf(scriptCount, contentScripts),
            notecardCount = maxOf(notecardCount, contentNotecards),
            soundCount = maxOf(soundCount, contentSounds),
            animationCount = maxOf(animationCount, contentAnimations),
            otherAssetCount = otherCount,
        )
    }
}

/** Decompression safety bounds enforced when reading untrusted `.oxp` ZIP archives. */
data class OxpReadLimits(
    val maxEntries: Int = OxpArchiveCodec.MAX_ZIP_ENTRIES,
    val maxEntryBytes: Long = OxpArchiveCodec.MAX_ENTRY_BYTES,
    val maxTotalUncompressedBytes: Long = OxpArchiveCodec.MAX_TOTAL_UNCOMPRESSED_BYTES,
    val maxPrims: Int = OxpArchiveCodec.MAX_PRIMS,
)

/** Summary returned by [OxpArchiveCodec.write]. */
data class OxpWriteResult(
    val primCount: Int,
    val assetCount: Int,
    val contentItemCount: Int,
    val bytesWritten: Long,
)

/** Typed failure reasons emitted by [OxpArchiveCodec]. */
sealed interface OxpParseFailure {
    data object EmptyArchive : OxpParseFailure
    data object InvalidZip : OxpParseFailure
    data class UnsafeEntryPath(val path: String) : OxpParseFailure
    data class ZipEntryLimitExceeded(val maxEntries: Int) : OxpParseFailure
    data class EntrySizeLimitExceeded(val entryName: String, val maxEntryBytes: Long) : OxpParseFailure
    data class TotalSizeLimitExceeded(val maxTotalBytes: Long) : OxpParseFailure
    data object MissingManifest : OxpParseFailure
    data object InvalidManifest : OxpParseFailure
    data class UnsupportedFormatVersion(val version: Int, val maxSupportedVersion: Int) : OxpParseFailure
    data class PrimLimitExceeded(val primCount: Int, val maxPrims: Int) : OxpParseFailure
}

/** [IllegalArgumentException] carrying a typed [OxpParseFailure] for localized UI diagnostics. */
class OxpCodecException(
    val failure: OxpParseFailure,
    cause: Throwable? = null,
) : IllegalArgumentException(failure.toString(), cause)

/**
 * Pure-JVM Firestorm `.oxp` v2 LLSD ZIP archive codec (`OXP_FORMAT_VERSION = 2`).
 *
 * Writes and reads compressed ZIP archives containing an LLSD XML manifest (`manifest.xml`) and
 * bundled asset payloads under `assets/<uuid>.<ext>`, while also accepting Firestorm's alternate
 * manifest and flat asset path layouts on import.
 */
object OxpArchiveCodec {
    const val OXP_FORMAT_VERSION: Int = 2
    const val DEFAULT_CLIENT_NAME: String = "Linkpoint-Android"
    const val MANIFEST_ENTRY: String = "manifest.xml"
    const val ASSETS_PREFIX: String = "assets/"
    const val COORDINATE_SPACE_KEY: String = "coordinate_space"
    const val COORDINATE_SPACE_REGION: String = "region"

    // Decompression safety limits matching PrimforgeProjectCodec.kt:L118-L150
    const val MAX_ZIP_ENTRIES: Int = 10_000
    const val MAX_ENTRY_BYTES: Long = 16L * 1024L * 1024L
    const val MAX_TOTAL_UNCOMPRESSED_BYTES: Long = 64L * 1024L * 1024L
    const val MAX_PRIMS: Int = 16_384

    const val ASSET_TYPE_TEXTURE: Int = 0
    const val ASSET_TYPE_SOUND: Int = 1
    const val ASSET_TYPE_NOTECARD: Int = 7
    const val ASSET_TYPE_LSL_TEXT: Int = 10
    const val ASSET_TYPE_TEXTURE_TGA: Int = 12
    const val ASSET_TYPE_SNAPSHOT: Int = 15
    const val ASSET_TYPE_SOUND_WAV: Int = 17
    const val ASSET_TYPE_IMAGE_TGA: Int = 18
    const val ASSET_TYPE_IMAGE_JPEG: Int = 19
    const val ASSET_TYPE_ANIMATION: Int = 20
    const val ASSET_TYPE_MATERIAL: Int = 57

    private val DRIVE_PREFIX_REGEX = Regex("^[A-Za-z]:")
    private val SAFE_EXT_REGEX = Regex("[^A-Za-z0-9_-]")
    private val UUID_REGEX = Regex("([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})")

    /** Quick check for ZIP magic header (`PK\x03\x04` or `PK\x05\x06`). */
    fun looksLikeZipArchive(bytes: ByteArray): Boolean = bytes.size >= 4 &&
        bytes[0] == 0x50.toByte() &&
        bytes[1] == 0x4B.toByte() &&
        (
            (bytes[2] == 0x03.toByte() && bytes[3] == 0x04.toByte()) ||
                (bytes[2] == 0x05.toByte() && bytes[3] == 0x06.toByte())
            )

    fun defaultExtensionForAssetType(assetType: Int): String = when (assetType) {
        ASSET_TYPE_TEXTURE, ASSET_TYPE_SNAPSHOT -> "j2c"
        ASSET_TYPE_TEXTURE_TGA, ASSET_TYPE_IMAGE_TGA -> "tga"
        ASSET_TYPE_IMAGE_JPEG -> "jpg"
        ASSET_TYPE_SOUND -> "ogg"
        ASSET_TYPE_SOUND_WAV -> "wav"
        ASSET_TYPE_ANIMATION -> "anim"
        ASSET_TYPE_NOTECARD -> "notecard"
        ASSET_TYPE_LSL_TEXT -> "lsl"
        ASSET_TYPE_MATERIAL -> "gltf"
        else -> "bin"
    }

    fun inferAssetTypeFromExtension(ext: String): Int = when (ext.lowercase(Locale.US)) {
        "j2c", "j2k", "jp2" -> ASSET_TYPE_TEXTURE
        "tga" -> ASSET_TYPE_TEXTURE_TGA
        "jpg", "jpeg" -> ASSET_TYPE_IMAGE_JPEG
        "ogg" -> ASSET_TYPE_SOUND
        "wav" -> ASSET_TYPE_SOUND_WAV
        "anim", "bvh" -> ASSET_TYPE_ANIMATION
        "notecard", "txt" -> ASSET_TYPE_NOTECARD
        "lsl", "lsltext" -> ASSET_TYPE_LSL_TEXT
        "gltf", "material" -> ASSET_TYPE_MATERIAL
        else -> -1
    }

    /** Encode [archive] into a compressed Firestorm `.oxp` v2 LLSD ZIP archive, enforcing [limits]. */
    fun write(
        archive: OxpArchive,
        output: OutputStream,
        limits: OxpReadLimits = OxpReadLimits(),
    ): OxpWriteResult {
        if (archive.linkset.size > limits.maxPrims) {
            throw OxpCodecException(
                OxpParseFailure.PrimLimitExceeded(
                    primCount = archive.linkset.size,
                    maxPrims = limits.maxPrims,
                ),
            )
        }

        val assetMetaMap = LinkedHashMap<String, Any?>()
        val sortedAssetIds = archive.assets.keys.sortedBy { it.toString() }
        val resolvedAssets = ArrayList<Pair<String, OxpBundledAsset>>(sortedAssetIds.size)

        for (assetId in sortedAssetIds) {
            val asset = archive.assets.getValue(assetId)
            val cleanExt = sanitizeExtension(asset.extension, defaultExtensionForAssetType(asset.assetType))
            val path = "$ASSETS_PREFIX$assetId.$cleanExt"
            resolvedAssets += path to asset.copy(extension = cleanExt)
            assetMetaMap[assetId.toString()] = linkedMapOf(
                "asset_id" to assetId,
                "asset_type" to asset.assetType,
                "name" to asset.name,
                "extension" to cleanExt,
                "path" to path,
                "size_bytes" to asset.bytes.size,
            )
        }

        val totalEntries = 1 + resolvedAssets.size
        if (totalEntries > limits.maxEntries) {
            throw OxpCodecException(OxpParseFailure.ZipEntryLimitExceeded(limits.maxEntries))
        }

        val manifestMap = linkedMapOf<String, Any?>(
            "format_version" to OXP_FORMAT_VERSION,
            "client" to archive.client.ifBlank { DEFAULT_CLIENT_NAME },
            "name" to archive.name,
            "description" to archive.description,
            "author" to archive.author,
            "grid" to archive.gridName,
            "creation_date" to LlsdDate(archive.creationDateIso.ifBlank { Instant.now().toString() }),
            "linkset" to archive.linkset.map(::encodePrim),
            "assets" to assetMetaMap,
        )
        if (archive.legacyMaterials.isNotEmpty()) {
            val legacyMaterialsMap = LinkedHashMap<String, Any?>(archive.legacyMaterials.size)
            for (matId in archive.legacyMaterials.keys.sortedBy { it.toString() }) {
                legacyMaterialsMap[matId.toString()] = LegacyMaterialCodec.encodeMaterialMap(
                    archive.legacyMaterials.getValue(matId),
                )
            }
            manifestMap["legacy_materials"] = legacyMaterialsMap
        }
        archive.coordinateSpace?.trim()?.takeIf { it.isNotBlank() }?.let { space ->
            manifestMap[COORDINATE_SPACE_KEY] = space
        }

        val manifestBytes = Llsd.toXml(manifestMap).toByteArray(Charsets.UTF_8)
        if (manifestBytes.size.toLong() > limits.maxEntryBytes) {
            throw OxpCodecException(
                OxpParseFailure.EntrySizeLimitExceeded(
                    entryName = MANIFEST_ENTRY,
                    maxEntryBytes = limits.maxEntryBytes,
                ),
            )
        }
        var totalUncompressedBytes = manifestBytes.size.toLong()
        if (totalUncompressedBytes > limits.maxTotalUncompressedBytes) {
            throw OxpCodecException(
                OxpParseFailure.TotalSizeLimitExceeded(limits.maxTotalUncompressedBytes),
            )
        }
        for ((path, asset) in resolvedAssets) {
            val entryBytes = asset.bytes.size.toLong()
            if (entryBytes > limits.maxEntryBytes) {
                throw OxpCodecException(
                    OxpParseFailure.EntrySizeLimitExceeded(
                        entryName = path,
                        maxEntryBytes = limits.maxEntryBytes,
                    ),
                )
            }
            totalUncompressedBytes += entryBytes
            if (totalUncompressedBytes > limits.maxTotalUncompressedBytes) {
                throw OxpCodecException(
                    OxpParseFailure.TotalSizeLimitExceeded(limits.maxTotalUncompressedBytes),
                )
            }
        }

        val countingOut = CountingOutputStream(output)
        ZipOutputStream(countingOut).use { zos ->
            writeZipEntry(zos, MANIFEST_ENTRY, manifestBytes)
            for ((path, asset) in resolvedAssets) {
                writeZipEntry(zos, path, asset.bytes)
            }
        }

        return OxpWriteResult(
            primCount = archive.linkset.size,
            assetCount = resolvedAssets.size,
            contentItemCount = archive.linkset.sumOf { it.contents.size },
            bytesWritten = countingOut.bytesWritten,
        )
    }

    /** Convenience overload writing to an in-memory [ByteArray]. */
    fun writeToBytes(
        archive: OxpArchive,
        limits: OxpReadLimits = OxpReadLimits(),
    ): ByteArray {
        val out = ByteArrayOutputStream()
        val _ = write(archive, out, limits)
        return out.toByteArray()
    }

    /** Parse a Firestorm `.oxp` v2 ZIP archive with strict decompression safety bounds. */
    fun read(
        input: InputStream,
        limits: OxpReadLimits = OxpReadLimits(),
    ): OxpArchive {
        val entries = LinkedHashMap<String, ByteArray>()
        var entryCount = 0
        var totalBytes = 0L

        try {
            ZipInputStream(input).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    entryCount++
                    if (entryCount > limits.maxEntries) {
                        throw OxpCodecException(OxpParseFailure.ZipEntryLimitExceeded(limits.maxEntries))
                    }
                    val normalizedPath = sanitizeZipPath(entry.name)
                    val entryBytes = readBoundedEntry(
                        zis = zis,
                        entryName = normalizedPath,
                        maxEntryBytes = limits.maxEntryBytes,
                        remainingTotalBytes = limits.maxTotalUncompressedBytes - totalBytes,
                        maxTotalBytes = limits.maxTotalUncompressedBytes,
                    )
                    totalBytes += entryBytes.size.toLong()
                    if (!entry.isDirectory) {
                        entries[normalizedPath] = entryBytes
                    }
                    zis.closeEntry()
                }
            }
        } catch (e: OxpCodecException) {
            throw e
        } catch (e: Exception) {
            throw OxpCodecException(OxpParseFailure.InvalidZip, e)
        }

        if (entries.isEmpty()) {
            throw OxpCodecException(OxpParseFailure.EmptyArchive)
        }

        val manifestBytes = entries[MANIFEST_ENTRY]
            ?: entries["object.xml"]
            ?: entries.entries.firstOrNull { (path, _) ->
                !path.contains('/') && path.endsWith(".xml", ignoreCase = true)
            }?.value
            ?: throw OxpCodecException(OxpParseFailure.MissingManifest)

        val root = try {
            Llsd.parseXml(manifestBytes).asLlsdMap()
        } catch (e: Exception) {
            throw OxpCodecException(OxpParseFailure.InvalidManifest, e)
        } ?: throw OxpCodecException(OxpParseFailure.InvalidManifest)

        val formatVersion = root["format_version"].asIntOrNull()
            ?: root["version"].asIntOrNull()
            ?: OXP_FORMAT_VERSION
        if (formatVersion < 1 || formatVersion > OXP_FORMAT_VERSION) {
            throw OxpCodecException(
                OxpParseFailure.UnsupportedFormatVersion(
                    version = formatVersion,
                    maxSupportedVersion = OXP_FORMAT_VERSION,
                ),
            )
        }

        val rawLinkset = root["linkset"].asLlsdList()
            ?: root["objects"].asLlsdList()
            ?: emptyList()
        if (rawLinkset.size > limits.maxPrims) {
            throw OxpCodecException(
                OxpParseFailure.PrimLimitExceeded(
                    primCount = rawLinkset.size,
                    maxPrims = limits.maxPrims,
                ),
            )
        }

        val prims = rawLinkset.mapIndexedNotNull { idx, raw ->
            raw.asLlsdMap()?.let { decodePrim(it, idx) }
        }
        val archiveName = (root["name"] as? String)?.trim().orEmpty()
            .ifBlank { prims.firstOrNull()?.name?.takeIf { it.isNotBlank() } ?: "Linkset Backup" }
        val description = (root["description"] as? String).orEmpty()
        val author = (root["author"] as? String).orEmpty()
        val gridName = (root["grid"] as? String).orEmpty()
        val client = (root["client"] as? String)?.trim().orEmpty()
        val coordinateSpace = (root[COORDINATE_SPACE_KEY] as? String)?.trim()?.takeIf { it.isNotBlank() }
        val creationDateIso = when (val rawDate = root["creation_date"]) {
            is LlsdDate -> rawDate.iso
            is String -> rawDate
            else -> ""
        }

        // Resolve bundled assets from manifest metadata + ZIP entries.
        val assets = LinkedHashMap<UUID, OxpBundledAsset>()
        val rawAssetsMeta = root["assets"].asLlsdMap().orEmpty()
        val consumedPaths = HashSet<String>()
        consumedPaths += MANIFEST_ENTRY

        for ((key, rawMeta) in rawAssetsMeta) {
            val meta = rawMeta.asLlsdMap() ?: continue
            val assetId = meta["asset_id"].asUuidOrNull() ?: parseUuidOrNull(key) ?: continue
            val assetType = meta["asset_type"].asIntOrNull() ?: -1
            val name = (meta["name"] as? String).orEmpty()
            val ext = (meta["extension"] as? String)?.takeIf { it.isNotBlank() }
                ?: defaultExtensionForAssetType(assetType)
            val explicitPath = (meta["path"] as? String)?.let { path ->
                runCatching { sanitizeZipPath(path) }.getOrNull()
            }
            val payloadPath = explicitPath?.takeIf { it in entries }
                ?: "$ASSETS_PREFIX$assetId.$ext".takeIf { it in entries }
                ?: "$assetId.$ext".takeIf { it in entries }
                ?: entries.keys.firstOrNull { it.contains(assetId.toString(), ignoreCase = true) }
                ?: continue
            val bytes = entries[payloadPath] ?: continue
            consumedPaths += payloadPath
            assets[assetId] = OxpBundledAsset(
                assetId = assetId,
                assetType = if (assetType >= 0) assetType else inferAssetTypeFromExtension(ext),
                name = name,
                extension = ext,
                bytes = bytes,
            )
        }

        // Also ingest any remaining asset files matching `<uuid>.<ext>` (Firestorm flat/folder layouts).
        for ((path, bytes) in entries) {
            if (path in consumedPaths || path.endsWith(".xml", ignoreCase = true)) continue
            val fileName = path.substringAfterLast('/')
            val uuidMatch = UUID_REGEX.find(fileName) ?: continue
            val assetId = parseUuidOrNull(uuidMatch.groupValues[1]) ?: continue
            if (assetId in assets) continue
            val ext = fileName.substringAfterLast('.', missingDelimiterValue = "bin")
            val inferredType = inferAssetTypeFromExtension(ext)
            assets[assetId] = OxpBundledAsset(
                assetId = assetId,
                assetType = inferredType,
                name = fileName.substringBeforeLast('.'),
                extension = ext,
                bytes = bytes,
            )
        }

        val legacyMaterials = LinkedHashMap<UUID, LegacyMaterial>()
        val rawLegacyMaterials = root["legacy_materials"].asLlsdMap().orEmpty()
        for ((key, rawMat) in rawLegacyMaterials) {
            val matId = parseUuidOrNull(key) ?: continue
            val matMap = rawMat.asLlsdMap() ?: continue
            legacyMaterials[matId] = LegacyMaterialCodec.decodeMaterialMap(matMap)
        }

        return OxpArchive(
            formatVersion = formatVersion,
            name = archiveName,
            description = description,
            author = author,
            gridName = gridName,
            client = client,
            creationDateIso = creationDateIso,
            linkset = prims,
            assets = assets,
            legacyMaterials = legacyMaterials,
            coordinateSpace = coordinateSpace,
        )
    }

    /** Convenience overload reading from an in-memory [ByteArray]. */
    fun readBytes(
        bytes: ByteArray,
        limits: OxpReadLimits = OxpReadLimits(),
    ): OxpArchive = read(ByteArrayInputStream(bytes), limits)

    private fun encodePrim(prim: OxpPrim): Map<String, Any?> {
        val map = LinkedHashMap<String, Any?>()
        map["link_number"] = prim.linkNumber
        map["is_root"] = prim.isRoot
        map["name"] = prim.name
        map["description"] = prim.description
        map["pcode"] = prim.pcode
        map["click_action"] = prim.clickAction
        map["position"] = encodeVec3(prim.position)
        map["rotation"] = encodeQuat(prim.rotation)
        map["scale"] = encodeVec3(prim.scale)
        map["volume"] = encodePrimParams(prim.params)
        map["flags"] = linkedMapOf(
            "physics" to prim.flags.usePhysics,
            "temporary" to prim.flags.isTemporary,
            "phantom" to prim.flags.isPhantom,
            "cast_shadows" to prim.flags.castShadows,
        )
        prim.sculpt?.let { s ->
            map["sculpt"] = linkedMapOf(
                "texture" to s.assetId,
                "type" to s.type,
            )
        }
        prim.flexible?.let { f ->
            map["flexible"] = linkedMapOf(
                "softness" to f.softness,
                "gravity" to f.gravity.toDouble(),
                "drag" to f.drag.toDouble(),
                "wind" to f.wind.toDouble(),
                "tension" to f.tension.toDouble(),
                "force" to encodeVec3(f.force),
            )
        }
        prim.light?.let { l ->
            map["light"] = linkedMapOf(
                "color" to listOf(l.colorR.toDouble(), l.colorG.toDouble(), l.colorB.toDouble()),
                "intensity" to l.intensity.toDouble(),
                "radius" to l.radius.toDouble(),
                "falloff" to l.falloff.toDouble(),
                "cutoff" to l.cutoff.toDouble(),
            )
        }
        prim.lightImage?.let { li ->
            map["light_image"] = linkedMapOf(
                "texture" to li.texture,
                "fov" to li.fov.toDouble(),
                "focus" to li.focus.toDouble(),
                "ambiance" to li.ambiance.toDouble(),
            )
        }
        prim.particles?.let { p ->
            map["particles"] = encodeParticles(p)
        }
        prim.physics?.let { ph ->
            map["physics_shape"] = linkedMapOf(
                "shape_type" to ph.physicsShapeType,
                "density" to ph.density.toDouble(),
                "friction" to ph.friction.toDouble(),
                "restitution" to ph.restitution.toDouble(),
                "gravity_multiplier" to ph.gravityMultiplier.toDouble(),
            )
        }
        prim.textures?.let { te ->
            map["textures"] = encodeTextureEntry(te)
        }
        if (prim.pbrMaterialIds.isNotEmpty()) {
            map["pbr_materials"] = prim.pbrMaterialIds
        }
        map["permissions"] = encodePermissions(prim.permissions)
        if (prim.contents.isNotEmpty()) {
            map["contents"] = prim.contents.map(::encodeInventoryItem)
        }
        if (!prim.hoverText.isNullOrEmpty()) {
            map["hover_text"] = prim.hoverText
        }
        prim.hoverTextColor?.let { color ->
            map["hover_text_color"] = color
        }
        return map
    }

    private fun decodePrim(map: Map<String, Any?>, index: Int): OxpPrim {
        val linkNumber = map["link_number"].asIntOrNull() ?: (index + 1)
        val isRoot = map["is_root"].asBooleanOrNull() ?: (index == 0)
        val name = (map["name"] as? String)?.take(63)?.ifBlank { "Prim ${index + 1}" } ?: "Prim ${index + 1}"
        val description = (map["description"] as? String)?.take(127).orEmpty()
        val pcode = map["pcode"].asIntOrNull() ?: PCode.PRIM
        val clickAction = map["click_action"].asIntOrNull() ?: ClickAction.TOUCH
        val position = decodeVec3(map["position"].asLlsdList()) ?: Vec3.ZERO
        val rotation = decodeQuat(map["rotation"].asLlsdList()) ?: Quat.IDENTITY
        val scale = decodeVec3(map["scale"].asLlsdList()) ?: Vec3(0.5f, 0.5f, 0.5f)
        val params = map["volume"].asLlsdMap()?.let(::decodePrimParams) ?: PrimParams()
        val flags = map["flags"].asLlsdMap()?.let { f ->
            StudioPlanFlags(
                usePhysics = f["physics"].asBooleanOrNull() ?: false,
                isTemporary = f["temporary"].asBooleanOrNull() ?: false,
                isPhantom = f["phantom"].asBooleanOrNull() ?: false,
                castShadows = f["cast_shadows"].asBooleanOrNull() ?: false,
            )
        } ?: StudioPlanFlags()
        val sculpt = map["sculpt"].asLlsdMap()?.let { s ->
            val assetId = s["texture"].asUuidOrNull() ?: Llsd.NIL_UUID
            val type = s["type"].asIntOrNull() ?: 1
            if (assetId != Llsd.NIL_UUID) SculptInfo(assetId = assetId, type = type) else null
        }
        val flexible = map["flexible"].asLlsdMap()?.let { f ->
            FlexibleParams(
                softness = f["softness"].asIntOrNull() ?: 2,
                gravity = f["gravity"].asFloatOrNull() ?: 0.3f,
                drag = f["drag"].asFloatOrNull() ?: 2.0f,
                wind = f["wind"].asFloatOrNull() ?: 0.0f,
                tension = f["tension"].asFloatOrNull() ?: 1.0f,
                force = decodeVec3(f["force"].asLlsdList()) ?: Vec3.ZERO,
            )
        }
        val light = map["light"].asLlsdMap()?.let { l ->
            val color = l["color"].asLlsdList()
            LightParams(
                colorR = color?.getOrNull(0).asFloatOrNull() ?: 1f,
                colorG = color?.getOrNull(1).asFloatOrNull() ?: 1f,
                colorB = color?.getOrNull(2).asFloatOrNull() ?: 1f,
                intensity = l["intensity"].asFloatOrNull() ?: 1f,
                radius = l["radius"].asFloatOrNull() ?: 10f,
                falloff = l["falloff"].asFloatOrNull() ?: 0.75f,
                cutoff = l["cutoff"].asFloatOrNull() ?: 0f,
            )
        }
        val lightImage = map["light_image"].asLlsdMap()?.let { li ->
            val texture = li["texture"].asUuidOrNull() ?: Llsd.NIL_UUID
            LightImageParams(
                texture = texture,
                fov = li["fov"].asFloatOrNull() ?: LightImageParams.DEFAULT.fov,
                focus = li["focus"].asFloatOrNull() ?: 0f,
                ambiance = li["ambiance"].asFloatOrNull() ?: 0f,
            )
        }
        val particles = map["particles"].asLlsdMap()?.let(::decodeParticles)
        val physics = map["physics_shape"].asLlsdMap()?.let { ph ->
            ObjectPhysicsData(
                physicsShapeType = ph["shape_type"].asIntOrNull() ?: ObjectPhysicsData.PHYSICS_SHAPE_PRIM,
                density = ph["density"].asFloatOrNull() ?: ObjectPhysicsData.DEFAULT_DENSITY,
                friction = ph["friction"].asFloatOrNull() ?: ObjectPhysicsData.DEFAULT_FRICTION,
                restitution = ph["restitution"].asFloatOrNull() ?: ObjectPhysicsData.DEFAULT_RESTITUTION,
                gravityMultiplier = ph["gravity_multiplier"].asFloatOrNull() ?: ObjectPhysicsData.DEFAULT_GRAVITY_MULTIPLIER,
            ).clamped()
        }
        val textures = map["textures"].asLlsdMap()?.let(::decodeTextureEntry)
        val pbrMaterialIds = map["pbr_materials"].asLlsdList()?.map { it.asUuidOrNull() ?: Llsd.NIL_UUID }.orEmpty()
        val permissions = map["permissions"].asLlsdMap()?.let(::decodePermissions) ?: OxpPermissionsMetadata()
        val contents = map["contents"].asLlsdList()?.mapNotNull { it.asLlsdMap()?.let(::decodeInventoryItem) }.orEmpty()
        val hoverText = (map["hover_text"] as? String)?.takeIf { it.isNotEmpty() }
        val hoverTextColor = map["hover_text_color"].asIntOrNull()

        return OxpPrim(
            linkNumber = linkNumber,
            isRoot = isRoot,
            name = name,
            description = description,
            pcode = pcode,
            clickAction = clickAction,
            position = position,
            rotation = rotation,
            scale = scale,
            params = params,
            flags = flags,
            sculpt = sculpt,
            flexible = flexible,
            light = light,
            lightImage = lightImage,
            particles = particles,
            physics = physics,
            textures = textures,
            pbrMaterialIds = pbrMaterialIds,
            permissions = permissions,
            contents = contents,
            hoverText = hoverText,
            hoverTextColor = hoverTextColor,
        )
    }

    private fun encodePrimParams(p: PrimParams): Map<String, Any?> = linkedMapOf(
        "path_curve" to p.pathCurve,
        "profile_curve" to p.profileCurve,
        "path_begin" to p.pathBegin.toDouble(),
        "path_end" to p.pathEnd.toDouble(),
        "path_scale_x" to p.pathScaleX.toDouble(),
        "path_scale_y" to p.pathScaleY.toDouble(),
        "shear_x" to p.shearX.toDouble(),
        "shear_y" to p.shearY.toDouble(),
        "twist" to p.twist.toDouble(),
        "twist_begin" to p.twistBegin.toDouble(),
        "radius_offset" to p.radiusOffset.toDouble(),
        "taper_x" to p.taperX.toDouble(),
        "taper_y" to p.taperY.toDouble(),
        "revolutions" to p.revolutions.toDouble(),
        "skew" to p.skew.toDouble(),
        "profile_begin" to p.profileBegin.toDouble(),
        "profile_end" to p.profileEnd.toDouble(),
        "profile_hollow" to p.profileHollow.toDouble(),
    )

    private fun decodePrimParams(m: Map<String, Any?>): PrimParams = PrimParams(
        pathCurve = m["path_curve"].asIntOrNull() ?: 0x10,
        profileCurve = m["profile_curve"].asIntOrNull() ?: 1,
        pathBegin = m["path_begin"].asFloatOrNull() ?: 0f,
        pathEnd = m["path_end"].asFloatOrNull() ?: 1f,
        pathScaleX = m["path_scale_x"].asFloatOrNull() ?: 1f,
        pathScaleY = m["path_scale_y"].asFloatOrNull() ?: 1f,
        shearX = m["shear_x"].asFloatOrNull() ?: 0f,
        shearY = m["shear_y"].asFloatOrNull() ?: 0f,
        twist = m["twist"].asFloatOrNull() ?: 0f,
        twistBegin = m["twist_begin"].asFloatOrNull() ?: 0f,
        radiusOffset = m["radius_offset"].asFloatOrNull() ?: 0f,
        taperX = m["taper_x"].asFloatOrNull() ?: 0f,
        taperY = m["taper_y"].asFloatOrNull() ?: 0f,
        revolutions = m["revolutions"].asFloatOrNull() ?: 1f,
        skew = m["skew"].asFloatOrNull() ?: 0f,
        profileBegin = m["profile_begin"].asFloatOrNull() ?: 0f,
        profileEnd = m["profile_end"].asFloatOrNull() ?: 1f,
        profileHollow = m["profile_hollow"].asFloatOrNull() ?: 0f,
    )

    private fun encodeTextureEntry(te: TextureEntry): Map<String, Any?> {
        val facesMap = LinkedHashMap<String, Any?>()
        for (faceIdx in te.explicitFaces.sorted()) {
            facesMap[faceIdx.toString()] = encodeFaceAppearance(te.face(faceIdx))
        }
        return linkedMapOf(
            "default" to encodeFaceAppearance(te.default),
            "faces" to facesMap,
        )
    }

    private fun decodeTextureEntry(m: Map<String, Any?>): TextureEntry {
        val defaultFace = m["default"].asLlsdMap()?.let(::decodeFaceAppearance) ?: defaultFaceAppearance()
        val faces = HashMap<Int, FaceAppearance>()
        val rawFaces = m["faces"].asLlsdMap().orEmpty()
        for ((k, v) in rawFaces) {
            val faceIdx = k.toIntOrNull() ?: continue
            val face = v.asLlsdMap()?.let(::decodeFaceAppearance) ?: continue
            faces[faceIdx] = face
        }
        return TextureEntry(default = defaultFace, faces = faces)
    }

    private fun encodeFaceAppearance(f: FaceAppearance): Map<String, Any?> = linkedMapOf(
        "texture_id" to f.textureId,
        "color" to f.color.map { it.toDouble() },
        "repeat_u" to f.repeatU.toDouble(),
        "repeat_v" to f.repeatV.toDouble(),
        "offset_u" to f.offsetU.toDouble(),
        "offset_v" to f.offsetV.toDouble(),
        "rotation" to f.rotation.toDouble(),
        "glow" to f.glow.toDouble(),
        "fullbright" to f.fullbright,
        "material_id" to f.materialId,
        "bumpiness" to f.bumpiness,
        "shininess" to f.shininess,
        "tex_gen" to f.texGen,
        "has_media" to f.hasMedia,
        "media_reserved_flags" to f.mediaReservedFlags,
    )

    private fun decodeFaceAppearance(m: Map<String, Any?>): FaceAppearance {
        val rawColor = m["color"].asLlsdList()
        val color = floatArrayOf(
            rawColor?.getOrNull(0).asFloatOrNull() ?: 1f,
            rawColor?.getOrNull(1).asFloatOrNull() ?: 1f,
            rawColor?.getOrNull(2).asFloatOrNull() ?: 1f,
            rawColor?.getOrNull(3).asFloatOrNull() ?: 1f,
        )
        return FaceAppearance(
            textureId = m["texture_id"].asUuidOrNull() ?: FaceAppearance.BLANK_ID,
            color = color,
            repeatU = m["repeat_u"].asFloatOrNull() ?: 1f,
            repeatV = m["repeat_v"].asFloatOrNull() ?: 1f,
            glow = m["glow"].asFloatOrNull() ?: 0f,
            offsetU = m["offset_u"].asFloatOrNull() ?: 0f,
            offsetV = m["offset_v"].asFloatOrNull() ?: 0f,
            rotation = m["rotation"].asFloatOrNull() ?: 0f,
            fullbright = m["fullbright"].asBooleanOrNull() ?: false,
            materialId = m["material_id"].asUuidOrNull() ?: FaceAppearance.NULL_ID,
            bumpiness = m["bumpiness"].asIntOrNull() ?: 0,
            shininess = m["shininess"].asIntOrNull() ?: 0,
            texGen = m["tex_gen"].asIntOrNull() ?: FaceAppearance.TEX_GEN_DEFAULT,
            hasMedia = m["has_media"].asBooleanOrNull() ?: false,
            mediaReservedFlags = m["media_reserved_flags"].asIntOrNull() ?: 0,
        )
    }

    private fun defaultFaceAppearance(): FaceAppearance = FaceAppearance(
        textureId = FaceAppearance.BLANK_ID,
        color = floatArrayOf(1f, 1f, 1f, 1f),
        repeatU = 1f,
        repeatV = 1f,
        glow = 0f,
    )

    private fun encodeParticles(p: ParticleParams): Map<String, Any?> = linkedMapOf(
        "part_flags" to p.partFlags.toInt(),
        "pattern" to p.pattern,
        "max_age" to p.maxAge.toDouble(),
        "start_age" to p.startAge.toDouble(),
        "inner_angle" to p.innerAngle.toDouble(),
        "outer_angle" to p.outerAngle.toDouble(),
        "burst_rate" to p.burstRate.toDouble(),
        "burst_radius" to p.burstRadius.toDouble(),
        "burst_speed_min" to p.burstSpeedMin.toDouble(),
        "burst_speed_max" to p.burstSpeedMax.toDouble(),
        "burst_part_count" to p.burstPartCount,
        "angular_velocity" to encodeVec3(p.angularVelocity),
        "part_acceleration" to encodeVec3(p.partAcceleration),
        "texture_id" to p.textureId,
        "target_id" to p.targetId,
        "data_flags" to p.dataFlags.toInt(),
        "part_max_age" to p.partMaxAge.toDouble(),
        "start_color" to p.startColor.map { it.toDouble() },
        "end_color" to p.endColor.map { it.toDouble() },
        "start_scale_x" to p.startScaleX.toDouble(),
        "start_scale_y" to p.startScaleY.toDouble(),
        "end_scale_x" to p.endScaleX.toDouble(),
        "end_scale_y" to p.endScaleY.toDouble(),
        "start_glow" to p.startGlow.toDouble(),
        "end_glow" to p.endGlow.toDouble(),
        "blend_func_source" to p.blendFuncSource,
        "blend_func_dest" to p.blendFuncDest,
    )

    private fun decodeParticles(m: Map<String, Any?>): ParticleParams {
        val sc = m["start_color"].asLlsdList()
        val ec = m["end_color"].asLlsdList()
        return ParticleParams(
            partFlags = (m["part_flags"].asIntOrNull() ?: 0).toLong() and 0xFFFFFFFFL,
            pattern = m["pattern"].asIntOrNull() ?: 0,
            maxAge = m["max_age"].asFloatOrNull() ?: 0f,
            startAge = m["start_age"].asFloatOrNull() ?: 0f,
            innerAngle = m["inner_angle"].asFloatOrNull() ?: 0f,
            outerAngle = m["outer_angle"].asFloatOrNull() ?: 0f,
            burstRate = m["burst_rate"].asFloatOrNull() ?: 0.1f,
            burstRadius = m["burst_radius"].asFloatOrNull() ?: 0f,
            burstSpeedMin = m["burst_speed_min"].asFloatOrNull() ?: 1f,
            burstSpeedMax = m["burst_speed_max"].asFloatOrNull() ?: 1f,
            burstPartCount = m["burst_part_count"].asIntOrNull() ?: 1,
            angularVelocity = decodeVec3(m["angular_velocity"].asLlsdList()) ?: Vec3.ZERO,
            partAcceleration = decodeVec3(m["part_acceleration"].asLlsdList()) ?: Vec3.ZERO,
            textureId = m["texture_id"].asUuidOrNull() ?: Llsd.NIL_UUID,
            targetId = m["target_id"].asUuidOrNull() ?: Llsd.NIL_UUID,
            dataFlags = (m["data_flags"].asIntOrNull() ?: 0).toLong() and 0xFFFFFFFFL,
            partMaxAge = m["part_max_age"].asFloatOrNull() ?: 10f,
            startColor = floatArrayOf(
                sc?.getOrNull(0).asFloatOrNull() ?: 1f,
                sc?.getOrNull(1).asFloatOrNull() ?: 1f,
                sc?.getOrNull(2).asFloatOrNull() ?: 1f,
                sc?.getOrNull(3).asFloatOrNull() ?: 1f,
            ),
            endColor = floatArrayOf(
                ec?.getOrNull(0).asFloatOrNull() ?: 1f,
                ec?.getOrNull(1).asFloatOrNull() ?: 1f,
                ec?.getOrNull(2).asFloatOrNull() ?: 1f,
                ec?.getOrNull(3).asFloatOrNull() ?: 1f,
            ),
            startScaleX = m["start_scale_x"].asFloatOrNull() ?: 1f,
            startScaleY = m["start_scale_y"].asFloatOrNull() ?: 1f,
            endScaleX = m["end_scale_x"].asFloatOrNull() ?: 1f,
            endScaleY = m["end_scale_y"].asFloatOrNull() ?: 1f,
            startGlow = m["start_glow"].asFloatOrNull() ?: 0f,
            endGlow = m["end_glow"].asFloatOrNull() ?: 0f,
            blendFuncSource = m["blend_func_source"].asIntOrNull() ?: ParticleParams.BF_SOURCE_ALPHA,
            blendFuncDest = m["blend_func_dest"].asIntOrNull() ?: ParticleParams.BF_ONE_MINUS_SOURCE_ALPHA,
        )
    }

    private fun encodePermissions(p: OxpPermissionsMetadata): Map<String, Any?> = linkedMapOf(
        "creator_id" to p.creatorId,
        "owner_id" to p.ownerId,
        "group_id" to p.groupId,
        "base_mask" to p.baseMask.toInt(),
        "owner_mask" to p.ownerMask.toInt(),
        "group_mask" to p.groupMask.toInt(),
        "everyone_mask" to p.everyoneMask.toInt(),
        "next_owner_mask" to p.nextOwnerMask.toInt(),
    )

    private fun decodePermissions(m: Map<String, Any?>): OxpPermissionsMetadata = OxpPermissionsMetadata(
        creatorId = m["creator_id"].asUuidOrNull() ?: Llsd.NIL_UUID,
        ownerId = m["owner_id"].asUuidOrNull() ?: Llsd.NIL_UUID,
        groupId = m["group_id"].asUuidOrNull() ?: Llsd.NIL_UUID,
        baseMask = (m["base_mask"].asIntOrNull() ?: ObjectPermissionsLogic.PERM_ALL.toInt()).toLong() and 0xFFFFFFFFL,
        ownerMask = (m["owner_mask"].asIntOrNull() ?: ObjectPermissionsLogic.PERM_ALL.toInt()).toLong() and 0xFFFFFFFFL,
        groupMask = (m["group_mask"].asIntOrNull() ?: 0).toLong() and 0xFFFFFFFFL,
        everyoneMask = (m["everyone_mask"].asIntOrNull() ?: 0).toLong() and 0xFFFFFFFFL,
        nextOwnerMask = (m["next_owner_mask"].asIntOrNull() ?: ObjectPermissionsLogic.PERM_ALL.toInt()).toLong() and 0xFFFFFFFFL,
    )

    private fun encodeInventoryItem(item: OxpInventoryItem): Map<String, Any?> = linkedMapOf(
        "item_id" to item.itemId,
        "asset_id" to (item.assetId ?: Llsd.NIL_UUID),
        "name" to item.name,
        "description" to item.description,
        "asset_type" to item.assetType,
        "inv_type" to item.invType,
        "flags" to item.flags.toInt(),
        "permissions" to encodePermissions(item.permissions),
    )

    private fun decodeInventoryItem(m: Map<String, Any?>): OxpInventoryItem {
        val rawAssetId = m["asset_id"].asUuidOrNull()
        return OxpInventoryItem(
            itemId = m["item_id"].asUuidOrNull() ?: UUID.randomUUID(),
            assetId = rawAssetId?.takeIf { it != Llsd.NIL_UUID },
            name = (m["name"] as? String).orEmpty().ifBlank { "Item" },
            description = (m["description"] as? String).orEmpty(),
            assetType = m["asset_type"].asIntOrNull() ?: ASSET_TYPE_NOTECARD,
            invType = m["inv_type"].asIntOrNull() ?: 0,
            flags = (m["flags"].asIntOrNull() ?: 0).toLong() and 0xFFFFFFFFL,
            permissions = m["permissions"].asLlsdMap()?.let(::decodePermissions) ?: OxpPermissionsMetadata(),
        )
    }

    private fun encodeVec3(v: Vec3): List<Double> = listOf(v.x.toDouble(), v.y.toDouble(), v.z.toDouble())

    private fun decodeVec3(list: List<Any?>?): Vec3? {
        if (list == null || list.size < 3) return null
        val x = list[0].asFloatOrNull() ?: return null
        val y = list[1].asFloatOrNull() ?: return null
        val z = list[2].asFloatOrNull() ?: return null
        return Vec3(x, y, z)
    }

    private fun encodeQuat(q: Quat): List<Double> = listOf(q.x.toDouble(), q.y.toDouble(), q.z.toDouble(), q.w.toDouble())

    private fun decodeQuat(list: List<Any?>?): Quat? {
        if (list == null || list.size < 4) return null
        val x = list[0].asFloatOrNull() ?: return null
        val y = list[1].asFloatOrNull() ?: return null
        val z = list[2].asFloatOrNull() ?: return null
        val w = list[3].asFloatOrNull() ?: return null
        return Quat(x, y, z, w)
    }

    private fun writeZipEntry(zos: ZipOutputStream, path: String, bytes: ByteArray) {
        val entry = ZipEntry(path)
        zos.putNextEntry(entry)
        zos.write(bytes)
        zos.closeEntry()
    }

    private fun sanitizeExtension(ext: String, fallback: String): String {
        val cleaned = ext.trim().trimStart('.').replace(SAFE_EXT_REGEX, "").lowercase(Locale.US)
        return cleaned.ifBlank { fallback }
    }

    private fun sanitizeZipPath(rawPath: String): String {
        val normalized = rawPath.replace('\\', '/').trim()
        if (normalized.isEmpty() ||
            normalized.startsWith("/") ||
            DRIVE_PREFIX_REGEX.containsMatchIn(normalized) ||
            '\u0000' in normalized
        ) {
            throw OxpCodecException(OxpParseFailure.UnsafeEntryPath(rawPath))
        }
        val segments = normalized.split('/')
        for (segment in segments) {
            if (segment == ".." || segment == ".") {
                throw OxpCodecException(OxpParseFailure.UnsafeEntryPath(rawPath))
            }
        }
        return normalized
    }

    private fun readBoundedEntry(
        zis: ZipInputStream,
        entryName: String,
        maxEntryBytes: Long,
        remainingTotalBytes: Long,
        maxTotalBytes: Long,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var entryBytes = 0L
        while (true) {
            val read = zis.read(buf)
            if (read < 0) break
            entryBytes += read
            if (entryBytes > maxEntryBytes) {
                throw OxpCodecException(OxpParseFailure.EntrySizeLimitExceeded(entryName, maxEntryBytes))
            }
            if (entryBytes > remainingTotalBytes) {
                throw OxpCodecException(OxpParseFailure.TotalSizeLimitExceeded(maxTotalBytes))
            }
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }

    private fun Any?.asIntOrNull(): Int? = when (this) {
        is Int -> this
        is Long -> this.toInt()
        is Double -> this.toInt()
        is Float -> this.toInt()
        is String -> this.trim().toIntOrNull()
        else -> null
    }

    private fun Any?.asFloatOrNull(): Float? = when (this) {
        is Float -> this
        is Double -> this.toFloat()
        is Int -> this.toFloat()
        is Long -> this.toFloat()
        is String -> this.trim().toFloatOrNull()
        else -> null
    }

    private fun Any?.asBooleanOrNull(): Boolean? = when (this) {
        is Boolean -> this
        is Int -> this != 0
        is String -> this.trim().let { it == "1" || it.equals("true", ignoreCase = true) }
        else -> null
    }

    private fun Any?.asUuidOrNull(): UUID? = when (this) {
        is UUID -> this
        is String -> parseUuidOrNull(this)
        else -> null
    }

    private fun parseUuidOrNull(raw: String?): UUID? {
        val s = raw?.trim().orEmpty()
        if (s.isEmpty()) return null
        return try {
            UUID.fromString(s)
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private class CountingOutputStream(
        private val delegate: OutputStream,
    ) : OutputStream() {
        var bytesWritten: Long = 0L
            private set

        override fun write(b: Int) {
            delegate.write(b)
            bytesWritten++
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            delegate.write(b, off, len)
            bytesWritten += len.toLong()
        }

        override fun flush() {
            delegate.flush()
        }

        override fun close() {
            delegate.close()
        }
    }
}

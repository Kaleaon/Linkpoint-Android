package app.linkpoint.core.sim

import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryPermissions
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.util.Locale
import java.util.UUID
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** Folder entry parsed from an OpenSim `.iar` inventory archive. */
data class IarArchiveFolder(
    val id: UUID,
    val parentId: UUID?,
    val name: String,
    val path: String,
    val typeDefault: Int = -1,
)

/** Item entry parsed from an OpenSim `.iar` inventory archive. */
data class IarArchiveItem(
    val id: UUID,
    val parentFolderId: UUID,
    val name: String,
    val description: String = "",
    val assetType: Int = 0,
    val invType: Int = assetType,
    val assetId: UUID? = null,
    val creatorId: UUID = UUID(0L, 0L),
    val ownerId: UUID = UUID(0L, 0L),
    val baseMask: Long = InventoryPermissions.PERM_ALL,
    val ownerMask: Long = InventoryPermissions.PERM_ALL,
    val groupMask: Long = 0L,
    val everyoneMask: Long = 0L,
    val nextOwnerMask: Long = InventoryPermissions.PERM_ALL,
    val path: String = "",
)

/** Raw asset payload stored under `assets/` inside an OpenSim `.iar` inventory archive. */
data class IarArchiveAsset(
    val assetId: UUID,
    val assetType: Int,
    val path: String,
    val data: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is IarArchiveAsset) return false
        return assetId == other.assetId &&
            assetType == other.assetType &&
            path == other.path &&
            data.contentEquals(other.data)
    }

    override fun hashCode(): Int {
        var result = assetId.hashCode()
        result = 31 * result + assetType
        result = 31 * result + path.hashCode()
        result = 31 * result + data.contentHashCode()
        return result
    }
}

/** Parsed result returned by [LocalGridIarCodec.inspectIar]. */
data class IarInspectResult(
    val majorVersion: Int,
    val minorVersion: Int,
    val creatorName: String?,
    val createdAtEpochSec: Long?,
    val rootFolderId: UUID,
    val folders: List<IarArchiveFolder>,
    val items: List<IarArchiveItem>,
    val assets: Map<UUID, IarArchiveAsset>,
    val assetEntryCount: Int,
) {
    /** Top-level folders directly beneath [rootFolderId], sorted alphabetically. */
    fun topLevelFolders(): List<IarArchiveFolder> = folders
        .filter { it.parentId == rootFolderId }
        .sortedBy { it.name.lowercase(Locale.ROOT) }

    /** Items directly inside [folderId], sorted alphabetically. */
    fun itemsInFolder(folderId: UUID): List<IarArchiveItem> = items
        .filter { it.parentFolderId == folderId }
        .sortedBy { it.name.lowercase(Locale.ROOT) }

    /** Child folders directly inside [folderId], sorted alphabetically. */
    fun childFolders(folderId: UUID): List<IarArchiveFolder> = folders
        .filter { it.parentId == folderId }
        .sortedBy { it.name.lowercase(Locale.ROOT) }
}

/** Summary returned when importing an `.iar` archive into [LocalGridServer]. */
data class IarImportSummary(
    val importedFolderCount: Int,
    val importedItemCount: Int,
    val importedAssetCount: Int,
    val targetRootFolderId: UUID,
)

/** Limit category exceeded while inspecting or importing an `.iar` archive. */
enum class IarLimitType {
    MAX_ENTRIES,
    MAX_ENTRY_BYTES,
    MAX_TOTAL_DECOMPRESSED_BYTES,
    MAX_FOLDERS,
    MAX_ITEMS,
    MAX_IMPORTED_ASSET_BYTES,
    MAX_IMPORTED_ASSET_COUNT,
}

/**
 * Thrown by [LocalGridIarCodec.inspectIar] when an `.iar` archive exceeds a configured
 * [IarReadLimits] bound. Extends [IllegalArgumentException] for caller compatibility.
 */
class IarLimitExceededException(
    val limitType: IarLimitType,
    val limitValue: Long,
    message: String,
) : IllegalArgumentException(message)

/**
 * Thrown by [LocalGridIarCodec.inspectIar] when a tar entry path attempts directory traversal
 * or uses an illegal path format. Extends [IllegalArgumentException].
 */
class IarMalformedPathException(
    val entryPath: String,
    message: String,
) : IllegalArgumentException(message)

/** Decompression and cardinality safety bounds enforced when reading `.iar` archives. */
data class IarReadLimits(
    val maxEntries: Int = LocalGridIarCodec.MAX_TAR_ENTRIES,
    val maxEntryBytes: Long = LocalGridIarCodec.MAX_ENTRY_BYTES,
    val maxTotalDecompressedBytes: Long = LocalGridIarCodec.MAX_TOTAL_DECOMPRESSED_BYTES,
    val maxFolders: Int = LocalGridIarCodec.MAX_IMPORT_FOLDERS,
    val maxItems: Int = LocalGridIarCodec.MAX_IMPORT_ITEMS,
) {
    init {
        require(maxEntries > 0) { "maxEntries must be positive" }
        require(maxEntryBytes > 0L) { "maxEntryBytes must be positive" }
        require(maxTotalDecompressedBytes > 0L) { "maxTotalDecompressedBytes must be positive" }
        require(maxFolders > 0) { "maxFolders must be positive" }
        require(maxItems > 0) { "maxItems must be positive" }
    }
}

/**
 * Pure-JVM bounded OpenSim Inventory Archive (`.iar`, gzip-compressed POSIX ustar tar)
 * inspector, reader, and writer for offline wardrobe browsing and [LocalGridServer] import.
 *
 * Enforces strict tar-gzip decompression limits (entry count, per-entry byte size, total
 * decompressed bytes, folder count, item count) and path-traversal validation mirroring
 * [LocalGridOarCodec].
 */
object LocalGridIarCodec {
    const val MAX_ENTRY_BYTES: Long = 16L * 1024L * 1024L
    const val MAX_TOTAL_DECOMPRESSED_BYTES: Long = 64L * 1024L * 1024L
    const val MAX_TAR_ENTRIES: Int = 10_000
    const val MAX_IMPORT_FOLDERS: Int = 2_048
    const val MAX_IMPORT_ITEMS: Int = 8_192

    private val ARCHIVE_VERSION_REGEX =
        Regex("""<archive\b[^>]*major_version="(\d+)"[^>]*minor_version="(\d+)"""")
    private val DATETIME_REGEX = Regex("""<datetime>(\d+)</datetime>""")
    private val CREATOR_REGEX = Regex("""<creator>([^<]+)</creator>""")
    private val UUID_SUFFIX_REGEX =
        Regex("""^(.+?)__([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})$""")
    private val ASSET_PREFIX_UUID_REGEX =
        Regex("""^([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})(?:_(.+))?$""")
    private val DRIVE_PREFIX_REGEX = Regex("""^[A-Za-z]:""")

    /**
     * Parses an OpenSim `.iar` gzip-compressed tar stream into folders, items, and assets while
     * enforcing [limits] and strict path traversal validation.
     */
    fun inspectIar(
        input: InputStream,
        limits: IarReadLimits = IarReadLimits(),
    ): IarInspectResult {
        val rootFolderId = UUID.nameUUIDFromBytes("linkpoint-iar-root".toByteArray(Charsets.UTF_8))
        val foldersByPath = LinkedHashMap<String, IarArchiveFolder>()
        val items = ArrayList<IarArchiveItem>()
        val assets = LinkedHashMap<UUID, IarArchiveAsset>()
        var assetEntryCount = 0
        var majorVersion = 0
        var minorVersion = 3
        var creatorName: String? = null
        var createdAtEpochSec: Long? = null
        var entryCount = 0
        val skipScratch = ByteArray(4096)

        fun ensureFolderPath(relativeSegments: List<String>): UUID {
            var parentId = rootFolderId
            val built = StringBuilder()
            for (rawSegment in relativeSegments) {
                val segment = rawSegment.trim()
                if (segment.isEmpty()) continue
                if (built.isNotEmpty()) built.append('/')
                built.append(segment)
                val key = built.toString()
                val existing = foldersByPath[key]
                if (existing != null) {
                    parentId = existing.id
                } else {
                    if (foldersByPath.size >= limits.maxFolders) {
                        throw IarLimitExceededException(
                            limitType = IarLimitType.MAX_FOLDERS,
                            limitValue = limits.maxFolders.toLong(),
                            message = "IAR archive exceeds maximum folder count (${limits.maxFolders})",
                        )
                    }
                    val (displayName, parsedId) = parseNamedUuid(segment)
                    val folderId = parsedId ?: UUID.nameUUIDFromBytes("iar-folder:$key".toByteArray(Charsets.UTF_8))
                    val folder = IarArchiveFolder(
                        id = folderId,
                        parentId = parentId,
                        name = displayName.ifBlank { segment },
                        path = "inventory/$key",
                    )
                    foldersByPath[key] = folder
                    parentId = folderId
                }
            }
            return parentId
        }

        BoundedInputStream(GZIPInputStream(input), limits.maxTotalDecompressedBytes).use { bounded ->
            val header = ByteArray(512)
            while (true) {
                val read = readFully(bounded, header)
                if (read == 0) break
                if (read != header.size) throw EOFException("Truncated IAR tar header")
                if (header.all { it.toInt() == 0 }) break

                entryCount++
                if (entryCount > limits.maxEntries) {
                    throw IarLimitExceededException(
                        limitType = IarLimitType.MAX_ENTRIES,
                        limitValue = limits.maxEntries.toLong(),
                        message = "IAR archive exceeds maximum tar entry count (${limits.maxEntries})",
                    )
                }

                val namePart = extractString(header, 0, 100)
                val prefixPart = extractString(header, 345, 155)
                val rawEntryName = if (prefixPart.isNotEmpty()) "$prefixPart/$namePart" else namePart
                val typeFlag = header[156].toInt().toChar()
                val sizeOctal = extractString(header, 124, 12).trim()
                val size = parseTarSize(sizeOctal, rawEntryName)
                val pad = (512L - (size % 512L)) % 512L
                val remainingBudget = limits.maxTotalDecompressedBytes - bounded.totalBytesRead
                if (size > remainingBudget || pad > remainingBudget - size) {
                    throw IarLimitExceededException(
                        limitType = IarLimitType.MAX_TOTAL_DECOMPRESSED_BYTES,
                        limitValue = limits.maxTotalDecompressedBytes,
                        message = "IAR archive exceeds maximum decompressed size (${limits.maxTotalDecompressedBytes} bytes)",
                    )
                }

                val entryName = validateAndNormalizeEntryPath(rawEntryName)
                if (typeFlag == '1' || typeFlag == '2') {
                    throw IarMalformedPathException(rawEntryName, "IAR archive entry '$rawEntryName' must not be a tar link")
                }
                if (size > limits.maxEntryBytes) {
                    throw IarLimitExceededException(
                        limitType = IarLimitType.MAX_ENTRY_BYTES,
                        limitValue = limits.maxEntryBytes,
                        message = "IAR archive entry '$entryName' exceeds maximum entry size (${limits.maxEntryBytes} bytes)",
                    )
                }
                val lower = entryName.lowercase(Locale.ROOT)
                val isDirectory = typeFlag == '5' || entryName.endsWith("/")
                val isArchiveXml = lower == "archive.xml"
                val isInventoryEntry = lower == "inventory" || lower.startsWith("inventory/")
                val isAssetEntry = lower.startsWith("assets/") && !isDirectory

                if (!isArchiveXml && !isInventoryEntry && !isAssetEntry) {
                    if (size > 0L) skipFully(bounded, size, skipScratch)
                    if (pad > 0L) skipFully(bounded, pad, skipScratch)
                    continue
                }

                if (isDirectory) {
                    if (size > 0L) skipFully(bounded, size, skipScratch)
                    if (pad > 0L) skipFully(bounded, pad, skipScratch)
                    if (isInventoryEntry) {
                        val rel = entryName.substringAfter('/', missingDelimiterValue = "").trim('/')
                        if (rel.isNotEmpty()) {
                            val _ = ensureFolderPath(rel.split('/'))
                        }
                    }
                    continue
                }

                val data = if (size > 0L) {
                    val buf = ByteArray(size.toInt())
                    if (readFully(bounded, buf) != buf.size) {
                        throw EOFException("Truncated IAR archive entry '$entryName'")
                    }
                    buf
                } else {
                    ByteArray(0)
                }
                if (pad > 0L) skipFully(bounded, pad, skipScratch)

                when {
                    isArchiveXml && data.isNotEmpty() -> {
                        val xml = decodeXmlBytes(data)
                        ARCHIVE_VERSION_REGEX.find(xml)?.let { match ->
                            majorVersion = match.groupValues[1].toIntOrNull() ?: majorVersion
                            minorVersion = match.groupValues[2].toIntOrNull() ?: minorVersion
                        }
                        DATETIME_REGEX.find(xml)?.groupValues?.get(1)?.toLongOrNull()?.let {
                            createdAtEpochSec = it
                        }
                        CREATOR_REGEX.find(xml)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }?.let {
                            creatorName = it
                        }
                    }

                    isInventoryEntry && lower.endsWith(".xml") -> {
                        if (items.size >= limits.maxItems) {
                            throw IarLimitExceededException(
                                limitType = IarLimitType.MAX_ITEMS,
                                limitValue = limits.maxItems.toLong(),
                                message = "IAR archive exceeds maximum item count (${limits.maxItems})",
                            )
                        }
                        val relPath = entryName.substringAfter('/', missingDelimiterValue = "").trim('/')
                        val parts = relPath.split('/').filter { it.isNotEmpty() }
                        val parentFolderId = if (parts.size > 1) {
                            ensureFolderPath(parts.dropLast(1))
                        } else {
                            rootFolderId
                        }
                        val fileBase = parts.lastOrNull()?.removeSuffix(".xml") ?: "item"
                        val xml = if (data.isNotEmpty()) decodeXmlBytes(data) else ""
                        items += parseInventoryItemXml(
                            xml = xml,
                            fallbackFileBase = fileBase,
                            parentFolderId = parentFolderId,
                            entryPath = entryName,
                        )
                    }

                    isAssetEntry -> {
                        assetEntryCount++
                        val fileName = entryName.substringAfterLast('/')
                        val match = ASSET_PREFIX_UUID_REGEX.matchEntire(fileName)
                        val assetId = match?.groupValues?.get(1)?.let(::parseUuidOrNull)
                            ?: UUID.nameUUIDFromBytes("iar-asset:$entryName".toByteArray(Charsets.UTF_8))
                        val suffix = match?.groupValues?.get(2).orEmpty().lowercase(Locale.ROOT)
                        val assetType = inferAssetTypeFromFileSuffix(suffix)
                        assets[assetId] = IarArchiveAsset(
                            assetId = assetId,
                            assetType = assetType,
                            path = entryName,
                            data = data,
                        )
                    }
                }
            }
        }

        return IarInspectResult(
            majorVersion = majorVersion,
            minorVersion = minorVersion,
            creatorName = creatorName,
            createdAtEpochSec = createdAtEpochSec,
            rootFolderId = rootFolderId,
            folders = foldersByPath.values.toList(),
            items = items,
            assets = assets,
            assetEntryCount = assetEntryCount,
        )
    }

    /**
     * Writes an OpenSim `.iar` gzip-compressed tar archive containing `archive.xml`,
     * `inventory/` folders and XML items, and `assets/` payloads.
     */
    fun writeIar(
        folders: List<IarArchiveFolder>,
        items: List<IarArchiveItem>,
        assets: List<IarArchiveAsset> = emptyList(),
        creatorName: String = "Linkpoint Resident",
        output: OutputStream,
    ): Long {
        val tar = TarWriter()
        val archiveXml = buildString {
            append("""<?xml version="1.0" encoding="utf-8"?>""")
            append("""<archive major_version="0" minor_version="3">""")
            append("""<assets_included>${assets.isNotEmpty()}</assets_included>""")
            append("""<creation_info><datetime>${System.currentTimeMillis() / 1000L}</datetime>""")
            append("""<id>${UUID.randomUUID()}</id>""")
            append("""<creator>${escapeXml(creatorName)}</creator></creation_info></archive>""")
        }
        tar.add("archive.xml", archiveXml.toByteArray(Charsets.UTF_8))

        val folderById = folders.associateBy { it.id }
        fun folderPathFor(folderId: UUID?): String {
            if (folderId == null) return "inventory"
            val chain = ArrayList<String>()
            var cur: UUID? = folderId
            val visited = HashSet<UUID>()
            while (cur != null && visited.add(cur)) {
                val folder = folderById[cur] ?: break
                chain += "${sanitizeFileName(folder.name)}__${folder.id}"
                cur = folder.parentId
            }
            if (chain.isEmpty()) return "inventory"
            chain.reverse()
            return "inventory/${chain.joinToString("/")}"
        }

        for (folder in folders) {
            val dirPath = "${folderPathFor(folder.id)}/"
            tar.addDirectory(dirPath)
        }

        for (item in items) {
            val parentPath = folderPathFor(item.parentFolderId)
            val filePath = "$parentPath/${sanitizeFileName(item.name)}__${item.id}.xml"
            val itemXml = buildString {
                append("""<?xml version="1.0" encoding="utf-8"?>""")
                append("<InventoryItem>")
                append("<ID><Guid>${item.id}</Guid></ID>")
                append("<Name>${escapeXml(item.name)}</Name>")
                append("<Description>${escapeXml(item.description)}</Description>")
                append("<AssetID><Guid>${item.assetId ?: UUID(0L, 0L)}</Guid></AssetID>")
                append("<AssetType>${item.assetType}</AssetType>")
                append("<InvType>${item.invType}</InvType>")
                append("<CreatorID>${item.creatorId}</CreatorID>")
                append("<Owner><Guid>${item.ownerId}</Guid></Owner>")
                append("<BasePermissions>${item.baseMask}</BasePermissions>")
                append("<CurrentPermissions>${item.ownerMask}</CurrentPermissions>")
                append("<GroupPermissions>${item.groupMask}</GroupPermissions>")
                append("<EveryOnePermissions>${item.everyoneMask}</EveryOnePermissions>")
                append("<NextPermissions>${item.nextOwnerMask}</NextPermissions>")
                append("</InventoryItem>")
            }
            tar.add(filePath, itemXml.toByteArray(Charsets.UTF_8))
        }

        for (asset in assets) {
            val ext = assetFileSuffixForType(asset.assetType)
            val assetPath = "assets/${asset.assetId}_$ext"
            tar.add(assetPath, asset.data)
        }

        val tarBytes = tar.finish()
        val gzipBytes = ByteArrayOutputStream()
        GZIPOutputStream(gzipBytes).use { gz -> gz.write(tarBytes) }
        val payload = gzipBytes.toByteArray()
        output.write(payload)
        output.flush()
        return payload.size.toLong()
    }

    /**
     * Converts a parsed [IarArchiveFolder] into an [InventoryFolder] suitable for [LocalGridServer].
     */
    fun toInventoryFolder(folder: IarArchiveFolder, parentOverride: UUID): InventoryFolder = InventoryFolder(
        id = folder.id,
        parentId = parentOverride,
        name = folder.name,
        typeDefault = folder.typeDefault,
        version = 1,
    )

    /**
     * Converts a parsed [IarArchiveItem] into an [InventoryItem] owned by [ownerId].
     */
    fun toInventoryItem(item: IarArchiveItem, ownerId: UUID): InventoryItem = InventoryItem(
        id = item.id,
        parentId = item.parentFolderId,
        name = item.name,
        assetType = item.assetType,
        invType = item.invType,
        description = item.description,
        assetId = item.assetId,
        creatorId = item.creatorId.takeIf { it != UUID(0L, 0L) } ?: ownerId,
        ownerId = ownerId,
        baseMask = item.baseMask,
        ownerMask = item.ownerMask,
        groupMask = item.groupMask,
        everyoneMask = item.everyoneMask,
        nextOwnerMask = item.nextOwnerMask,
    )

    internal fun validateAndNormalizeEntryPath(rawPath: String): String {
        if (rawPath.indexOf('\u0000') >= 0) {
            throw IarMalformedPathException(rawPath, "IAR archive entry path contains NUL byte")
        }
        val trimmed = rawPath.trim()
        if (trimmed.isEmpty()) {
            throw IarMalformedPathException(rawPath, "IAR archive entry path is empty")
        }
        if (trimmed.startsWith("/") || trimmed.startsWith("\\") || trimmed.contains('\\') || DRIVE_PREFIX_REGEX.containsMatchIn(trimmed)) {
            throw IarMalformedPathException(rawPath, "IAR archive entry path '$rawPath' must be relative and use POSIX separators")
        }
        val normalized = trimmed.removePrefix("./")
        val segments = normalized.split('/')
        for (segment in segments) {
            if (segment == "..") {
                throw IarMalformedPathException(rawPath, "IAR archive entry path '$rawPath' contains parent directory traversal")
            }
        }
        return normalized
    }

    private fun parseInventoryItemXml(
        xml: String,
        fallbackFileBase: String,
        parentFolderId: UUID,
        entryPath: String,
    ): IarArchiveItem {
        val (fallbackName, fallbackId) = parseNamedUuid(fallbackFileBase)
        val itemId = extractXmlUuid(xml, "ID")
            ?: extractXmlUuid(xml, "ItemID")
            ?: fallbackId
            ?: UUID.nameUUIDFromBytes("iar-item:$entryPath".toByteArray(Charsets.UTF_8))
        val name = extractXmlTag(xml, "Name")?.takeIf { it.isNotBlank() } ?: fallbackName.ifBlank { fallbackFileBase }
        val description = extractXmlTag(xml, "Description").orEmpty()
        val assetId = extractXmlUuid(xml, "AssetID")
        val assetType = extractXmlTag(xml, "AssetType")?.toIntOrNull() ?: 0
        val invType = extractXmlTag(xml, "InvType")?.toIntOrNull() ?: assetType
        val creatorId = extractXmlUuid(xml, "CreatorID") ?: UUID(0L, 0L)
        val ownerId = extractXmlUuid(xml, "Owner") ?: UUID(0L, 0L)
        val baseMask = extractXmlTag(xml, "BasePermissions")?.toLongOrNull() ?: InventoryPermissions.PERM_ALL
        val ownerMask = extractXmlTag(xml, "CurrentPermissions")?.toLongOrNull() ?: InventoryPermissions.PERM_ALL
        val groupMask = extractXmlTag(xml, "GroupPermissions")?.toLongOrNull() ?: 0L
        val everyoneMask = extractXmlTag(xml, "EveryOnePermissions")?.toLongOrNull() ?: 0L
        val nextOwnerMask = extractXmlTag(xml, "NextPermissions")?.toLongOrNull() ?: InventoryPermissions.PERM_ALL

        return IarArchiveItem(
            id = itemId,
            parentFolderId = parentFolderId,
            name = name,
            description = description,
            assetType = assetType,
            invType = invType,
            assetId = assetId,
            creatorId = creatorId,
            ownerId = ownerId,
            baseMask = baseMask,
            ownerMask = ownerMask,
            groupMask = groupMask,
            everyoneMask = everyoneMask,
            nextOwnerMask = nextOwnerMask,
            path = entryPath,
        )
    }

    private fun parseNamedUuid(segment: String): Pair<String, UUID?> {
        val match = UUID_SUFFIX_REGEX.matchEntire(segment)
        if (match != null) {
            return match.groupValues[1] to parseUuidOrNull(match.groupValues[2])
        }
        return segment to null
    }

    private fun extractXmlTag(xml: String, tag: String): String? {
        val regex = Regex("""<$tag>([^<]*)</$tag>""")
        return regex.find(xml)?.groupValues?.get(1)?.let(::unescapeXml)?.trim()
    }

    private fun extractXmlUuid(xml: String, tag: String): UUID? {
        val nested = Regex("""<$tag>\s*<Guid>([^<]+)</Guid>\s*</$tag>""", RegexOption.DOT_MATCHES_ALL)
            .find(xml)?.groupValues?.get(1)?.trim()
        if (nested != null) return parseUuidOrNull(nested)
        val direct = extractXmlTag(xml, tag) ?: return null
        return parseUuidOrNull(direct)
    }

    private fun parseUuidOrNull(raw: String): UUID? = try {
        UUID.fromString(raw.trim())
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun decodeXmlBytes(data: ByteArray): String {
        if (data.size >= 2) {
            val b0 = data[0].toInt() and 0xFF
            val b1 = data[1].toInt() and 0xFF
            if (b0 == 0xFF && b1 == 0xFE) return String(data, 2, data.size - 2, Charsets.UTF_16LE)
            if (b0 == 0xFE && b1 == 0xFF) return String(data, 2, data.size - 2, Charsets.UTF_16BE)
        }
        if (data.size >= 3 &&
            (data[0].toInt() and 0xFF) == 0xEF &&
            (data[1].toInt() and 0xFF) == 0xBB &&
            (data[2].toInt() and 0xFF) == 0xBF
        ) {
            return String(data, 3, data.size - 3, Charsets.UTF_8)
        }
        return String(data, Charsets.UTF_8)
    }

    private fun inferAssetTypeFromFileSuffix(suffix: String): Int = when {
        suffix.contains("texture") || suffix.endsWith(".jp2") -> 0
        suffix.contains("sound") || suffix.endsWith(".ogg") -> 1
        suffix.contains("landmark") -> 3
        suffix.contains("clothing") -> 5
        suffix.contains("object") -> 6
        suffix.contains("notecard") -> 7
        suffix.contains("lsl") || suffix.contains("script") -> 10
        suffix.contains("bodypart") -> 13
        suffix.contains("animation") || suffix.endsWith(".bvh") -> 20
        suffix.contains("gesture") -> 21
        suffix.contains("mesh") || suffix.endsWith(".llmesh") -> 49
        else -> 0
    }

    private fun assetFileSuffixForType(assetType: Int): String = when (assetType) {
        0 -> "texture.jp2"
        1 -> "sound.ogg"
        3 -> "landmark.txt"
        5 -> "clothing.txt"
        6 -> "object.xml"
        7 -> "notecard.txt"
        10 -> "lsltext.lsl"
        13 -> "bodypart.txt"
        20 -> "animation.bvh"
        21 -> "gesture.txt"
        49 -> "mesh.llmesh"
        else -> "asset.bin"
    }

    private fun parseTarSize(sizeOctal: String, entryName: String): Long {
        if (sizeOctal.isEmpty()) return 0L
        if (sizeOctal.startsWith('-')) {
            throw IllegalArgumentException("Negative tar entry size '$sizeOctal' for '$entryName'")
        }
        if (!sizeOctal.all { it in '0'..'7' }) {
            throw IllegalArgumentException("Invalid tar entry size '$sizeOctal' for '$entryName'")
        }
        return sizeOctal.toLongOrNull(8)
            ?: throw IllegalArgumentException("Tar entry size overflow '$sizeOctal' for '$entryName'")
    }

    private class BoundedInputStream(
        private val delegate: InputStream,
        private val maxBytes: Long,
    ) : InputStream() {
        var totalBytesRead: Long = 0L
            private set

        override fun read(): Int {
            val value = delegate.read()
            if (value >= 0) {
                totalBytesRead += 1L
                if (totalBytesRead > maxBytes) {
                    throw IarLimitExceededException(
                        limitType = IarLimitType.MAX_TOTAL_DECOMPRESSED_BYTES,
                        limitValue = maxBytes,
                        message = "IAR archive exceeds maximum decompressed size ($maxBytes bytes)",
                    )
                }
            }
            return value
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            val remaining = maxBytes - totalBytesRead
            val maxToRead = if (remaining <= 0L) 1 else minOf(len.toLong(), remaining + 1L).toInt()
            val n = delegate.read(b, off, maxToRead)
            if (n > 0) {
                totalBytesRead += n.toLong()
                if (totalBytesRead > maxBytes) {
                    throw IarLimitExceededException(
                        limitType = IarLimitType.MAX_TOTAL_DECOMPRESSED_BYTES,
                        limitValue = maxBytes,
                        message = "IAR archive exceeds maximum decompressed size ($maxBytes bytes)",
                    )
                }
            }
            return n
        }

        override fun close() {
            delegate.close()
        }
    }

    private fun escapeXml(value: String): String = value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")

    private fun unescapeXml(value: String): String = value
        .replace("&quot;", "\"")
        .replace("&gt;", ">")
        .replace("&lt;", "<")
        .replace("&amp;", "&")

    private fun sanitizeFileName(value: String): String = value
        .trim()
        .replace(Regex("[^A-Za-z0-9._ -]"), "_")
        .ifEmpty { "entry" }

    private fun extractString(buf: ByteArray, offset: Int, maxLen: Int): String {
        var end = offset
        val limit = (offset + maxLen).coerceAtMost(buf.size)
        while (end < limit && buf[end].toInt() != 0) end++
        return String(buf, offset, end - offset, Charsets.UTF_8)
    }

    private fun readFully(input: InputStream, dest: ByteArray): Int {
        var total = 0
        while (total < dest.size) {
            val n = input.read(dest, total, dest.size - total)
            if (n < 0) break
            total += n
        }
        return total
    }

    private fun skipFully(input: InputStream, count: Long, scratch: ByteArray) {
        var remaining = count
        while (remaining > 0L) {
            val n = input.read(scratch, 0, minOf(remaining, scratch.size.toLong()).toInt())
            if (n < 0) throw EOFException("Truncated IAR archive while skipping $remaining bytes")
            remaining -= n
        }
    }

    private class TarWriter {
        private val out = ByteArrayOutputStream()

        fun addDirectory(name: String) {
            writeEntry(name = name, data = ByteArray(0), typeFlag = "5")
        }

        fun add(name: String, data: ByteArray) {
            writeEntry(name = name, data = data, typeFlag = "0")
        }

        private fun writeEntry(name: String, data: ByteArray, typeFlag: String) {
            val h = ByteArray(512)
            fun put(off: Int, s: String) = s.toByteArray(Charsets.UTF_8).copyInto(h, off)
            val nameBytes = name.toByteArray(Charsets.UTF_8)
            if (nameBytes.size <= 99) {
                put(0, name)
            } else {
                val split = name.lastIndexOf('/')
                if (split in 1..154 && name.length - split - 1 <= 99) {
                    put(0, name.substring(split + 1))
                    put(345, name.substring(0, split))
                } else {
                    put(0, name.take(99))
                }
            }
            put(100, if (typeFlag == "5") "0000755\u0000" else "0000644\u0000")
            put(108, "0000000\u0000")
            put(116, "0000000\u0000")
            put(124, String.format(Locale.ROOT, "%011o\u0000", data.size))
            put(136, String.format(Locale.ROOT, "%011o\u0000", System.currentTimeMillis() / 1000L))
            put(156, typeFlag)
            put(257, "ustar\u000000")
            for (i in 148 until 156) h[i] = ' '.code.toByte()
            put(148, String.format(Locale.ROOT, "%06o\u0000 ", h.sumOf { it.toInt() and 0xFF }))
            out.write(h)
            if (data.isNotEmpty()) {
                out.write(data)
                val rem = (512 - data.size % 512) % 512
                if (rem > 0) out.write(ByteArray(rem))
            }
        }

        fun finish(): ByteArray {
            out.write(ByteArray(1024))
            return out.toByteArray()
        }
    }
}

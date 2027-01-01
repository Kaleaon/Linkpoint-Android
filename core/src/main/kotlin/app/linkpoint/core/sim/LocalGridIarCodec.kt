package app.linkpoint.core.sim

import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.util.XmlSupport
import org.w3c.dom.Document
import org.w3c.dom.Element
import java.io.InputStream
import java.io.OutputStream
import java.util.Locale
import java.util.UUID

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
    val flags: Int = 0,
    val creationDate: Int = 0,
    val saleType: Int = 0,
    val salePrice: Int = 0,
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

    /**
     * Returns the recursive item count (direct items plus items in all descendant folders)
     * for every folder in [folders], matching [LocalGridServer.importParsedIar] inclusion
     * semantics while guarding against cyclic [IarArchiveFolder.parentId] references.
     */
    fun subtreeItemCounts(): Map<UUID, Int> {
        if (folders.isEmpty()) return emptyMap()
        val childrenByParent = HashMap<UUID, MutableList<UUID>>()
        for (folder in folders) {
            val parentId = folder.parentId ?: continue
            childrenByParent.getOrPut(parentId) { ArrayList() }.add(folder.id)
        }
        val directCounts = items.groupingBy { it.parentFolderId }.eachCount()
        val counts = LinkedHashMap<UUID, Int>(folders.size)
        val visited = HashSet<UUID>()
        val queue = ArrayDeque<UUID>()
        for (folder in folders) {
            if (folder.id in counts) continue
            visited.clear()
            queue.clear()
            queue.add(folder.id)
            var total = 0
            while (queue.isNotEmpty()) {
                val current = queue.removeFirst()
                if (visited.add(current)) {
                    total += directCounts[current] ?: 0
                    childrenByParent[current]?.forEach { childId -> queue.add(childId) }
                }
            }
            counts[folder.id] = total
        }
        return counts
    }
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
    const val MAX_EXTENDED_HEADER_BYTES: Long = OpenSimTarArchive.DEFAULT_MAX_EXTENDED_HEADER_BYTES
    const val MAX_TAR_ENTRIES: Int = 10_000
    const val MAX_IMPORT_FOLDERS: Int = 2_048
    const val MAX_IMPORT_ITEMS: Int = 8_192

    private val ZERO_UUID = UUID(0L, 0L)
    private val UUID_SUFFIX_REGEX =
        Regex("""^(.+?)__([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})$""")
    private val ASSET_PREFIX_UUID_REGEX =
        Regex("""^([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})(?:_(.+))?$""")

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
        val usedFolderIds = hashSetOf(rootFolderId, ZERO_UUID)
        val items = ArrayList<IarArchiveItem>()
        val assets = LinkedHashMap<UUID, IarArchiveAsset>()
        var assetEntryCount = 0
        var majorVersion = 0
        var minorVersion = 3
        var creatorName: String? = null
        var createdAtEpochSec: Long? = null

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
                    val folderId = resolveUniqueFolderId(parsedId, key, usedFolderIds)
                    val folder = IarArchiveFolder(
                        id = folderId,
                        parentId = parentId,
                        name = displayName.ifBlank { segment },
                        path = "inventory/$key",
                    )
                    foldersByPath[key] = folder
                    usedFolderIds += folderId
                    parentId = folderId
                }
            }
            return parentId
        }

        val effectiveMaxExtendedHeaderBytes = minOf(MAX_EXTENDED_HEADER_BYTES, limits.maxEntryBytes)
        OpenSimTarArchive.forEachGzipEntry(
            input = input,
            maxEntries = limits.maxEntries,
            maxTotalDecompressedBytes = limits.maxTotalDecompressedBytes,
            strictEof = true,
            archiveLabel = "IAR",
            onMaxEntriesExceeded = { maxEntries ->
                IarLimitExceededException(
                    limitType = IarLimitType.MAX_ENTRIES,
                    limitValue = maxEntries.toLong(),
                    message = "IAR archive exceeds maximum tar entry count ($maxEntries)",
                )
            },
            onMaxDecompressedBytesExceeded = { maxBytes ->
                IarLimitExceededException(
                    limitType = IarLimitType.MAX_TOTAL_DECOMPRESSED_BYTES,
                    limitValue = maxBytes,
                    message = "IAR archive exceeds maximum decompressed size ($maxBytes bytes)",
                )
            },
            onMalformedPath = ::IarMalformedPathException,
            maxExtendedHeaderBytes = effectiveMaxExtendedHeaderBytes,
            onMaxExtendedHeaderBytesExceeded = { maxBytes ->
                IarLimitExceededException(
                    limitType = IarLimitType.MAX_ENTRY_BYTES,
                    limitValue = maxBytes,
                    message = "IAR archive extended header exceeds maximum size ($maxBytes bytes)",
                )
            },
        ) { entry ->
            val entryName = entry.name
            if (entry.size > limits.maxEntryBytes) {
                throw IarLimitExceededException(
                    limitType = IarLimitType.MAX_ENTRY_BYTES,
                    limitValue = limits.maxEntryBytes,
                    message = "IAR archive entry '$entryName' exceeds maximum entry size (${limits.maxEntryBytes} bytes)",
                )
            }
            val lower = entryName.lowercase(Locale.ROOT)
            val isDirectory = entry.isDirectory
            val isArchiveXml = lower == "archive.xml"
            val isInventoryEntry = lower == "inventory" || lower.startsWith("inventory/")
            val isAssetEntry = lower.startsWith("assets/") && !isDirectory

            if (!isArchiveXml && !isInventoryEntry && !isAssetEntry) {
                entry.skip()
                return@forEachGzipEntry
            }

            if (isDirectory) {
                entry.skip()
                if (isInventoryEntry) {
                    val rel = entryName.substringAfter('/', missingDelimiterValue = "").trim('/')
                    if (rel.isNotEmpty()) {
                        val _ = ensureFolderPath(rel.split('/'))
                    }
                }
                return@forEachGzipEntry
            }

            val data = entry.readBytes()

            when {
                isArchiveXml && data.isNotEmpty() -> {
                    val doc = parseSafeXml(data, entryName)
                    val root = doc.documentElement
                    if (root != null) {
                        root.getAttribute("major_version").trim().toIntOrNull()?.let { majorVersion = it }
                        root.getAttribute("minor_version").trim().toIntOrNull()?.let { minorVersion = it }
                        val creationInfo = XmlSupport.firstChildByTag(root, "creation_info")
                        (XmlSupport.firstChildByTag(creationInfo, "datetime") ?: XmlSupport.firstChildByTag(root, "datetime"))
                            ?.textContent?.trim()?.toLongOrNull()?.let { createdAtEpochSec = it }
                        (XmlSupport.firstChildByTag(creationInfo, "creator") ?: XmlSupport.firstChildByTag(root, "creator"))
                            ?.textContent?.trim()?.takeIf { it.isNotEmpty() }?.let { creatorName = it }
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
                    items += parseInventoryItemXml(
                        data = data,
                        fallbackFileBase = fileBase,
                        parentFolderId = parentFolderId,
                        entryPath = entryName,
                    )
                }

                isAssetEntry -> {
                    assetEntryCount++
                    val fileName = entryName.substringAfterLast('/')
                    val match = ASSET_PREFIX_UUID_REGEX.matchEntire(fileName)
                    val assetId = match?.groupValues?.get(1)?.let(OpenSimTarArchive::parseUuidOrNull)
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
    ): Long = OpenSimTarArchive.writeGzip(output) { tar ->
        writeIarTar(tar, folders, items, assets, creatorName)
    }

    private fun writeIarTar(
        tar: OpenSimTarArchive.TarWriter,
        folders: List<IarArchiveFolder>,
        items: List<IarArchiveItem>,
        assets: List<IarArchiveAsset>,
        creatorName: String,
    ) {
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
                append("<Flags>${item.flags.toLong() and 0xFFFFFFFFL}</Flags>")
                append("<CreationDate>${item.creationDate}</CreationDate>")
                append("<SaleType>${item.saleType}</SaleType>")
                append("<SalePrice>${item.salePrice}</SalePrice>")
                append("</InventoryItem>")
            }
            tar.add(filePath, itemXml.toByteArray(Charsets.UTF_8))
        }

        for (asset in assets) {
            val ext = assetFileSuffixForType(asset.assetType)
            val assetPath = "assets/${asset.assetId}_$ext"
            tar.add(assetPath, asset.data)
        }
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
        flags = item.flags,
        creatorId = item.creatorId.takeIf { it != UUID(0L, 0L) } ?: ownerId,
        ownerId = ownerId,
        baseMask = item.baseMask,
        ownerMask = item.ownerMask,
        groupMask = item.groupMask,
        everyoneMask = item.everyoneMask,
        nextOwnerMask = item.nextOwnerMask,
        saleType = item.saleType,
        salePrice = item.salePrice,
        creationDate = item.creationDate,
    )

    internal fun validateAndNormalizeEntryPath(rawPath: String): String = OpenSimTarArchive.validateAndNormalizeEntryPath(
        rawPath = rawPath,
        archiveLabel = "IAR",
        onMalformedPath = ::IarMalformedPathException,
    )

    private fun parseInventoryItemXml(
        data: ByteArray,
        fallbackFileBase: String,
        parentFolderId: UUID,
        entryPath: String,
    ): IarArchiveItem {
        val (fallbackName, fallbackId) = parseNamedUuid(fallbackFileBase)
        val root = if (data.isNotEmpty()) parseSafeXml(data, entryPath).documentElement else null
        val itemEl = root?.let { el ->
            if (el.tagName == "InventoryItem") el else XmlSupport.firstChildByTag(el, "InventoryItem") ?: el
        }
        val itemId = extractXmlUuid(itemEl, "ID")
            ?: extractXmlUuid(itemEl, "ItemID")
            ?: fallbackId
            ?: UUID.nameUUIDFromBytes("iar-item:$entryPath".toByteArray(Charsets.UTF_8))
        val name = extractXmlTag(itemEl, "Name")?.takeIf { it.isNotBlank() } ?: fallbackName.ifBlank { fallbackFileBase }
        val description = extractXmlTag(itemEl, "Description").orEmpty()
        val assetId = extractXmlUuid(itemEl, "AssetID")
        val assetType = extractXmlTag(itemEl, "AssetType")?.toIntOrNull() ?: 0
        val invType = extractXmlTag(itemEl, "InvType")?.toIntOrNull() ?: assetType
        val creatorId = extractXmlUuid(itemEl, "CreatorID")?.takeIf { it != ZERO_UUID }
            ?: extractXmlUuid(itemEl, "CreatorUUID")?.takeIf { it != ZERO_UUID }
            ?: extractXmlUuid(itemEl, "CreatorId")?.takeIf { it != ZERO_UUID }
            ?: ZERO_UUID
        val ownerId = extractXmlUuid(itemEl, "Owner") ?: ZERO_UUID
        val baseMask = extractXmlTag(itemEl, "BasePermissions")?.toLongOrNull() ?: InventoryPermissions.PERM_ALL
        val ownerMask = extractXmlTag(itemEl, "CurrentPermissions")?.toLongOrNull() ?: InventoryPermissions.PERM_ALL
        val groupMask = extractXmlTag(itemEl, "GroupPermissions")?.toLongOrNull() ?: 0L
        val everyoneMask = extractXmlTag(itemEl, "EveryOnePermissions")?.toLongOrNull() ?: 0L
        val nextOwnerMask = extractXmlTag(itemEl, "NextPermissions")?.toLongOrNull() ?: InventoryPermissions.PERM_ALL
        val flags = extractXmlTag(itemEl, "Flags")?.toLongOrNull()?.toInt() ?: 0
        val creationDate = extractXmlTag(itemEl, "CreationDate")?.toIntOrNull() ?: 0
        val saleType = extractXmlTag(itemEl, "SaleType")?.toIntOrNull() ?: 0
        val salePrice = extractXmlTag(itemEl, "SalePrice")?.toIntOrNull() ?: 0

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
            flags = flags,
            creationDate = creationDate,
            saleType = saleType,
            salePrice = salePrice,
        )
    }

    private fun parseSafeXml(data: ByteArray, entryName: String): Document = try {
        XmlSupport.parseDocument(data)
    } catch (e: Exception) {
        throw IllegalArgumentException("Invalid or unsafe XML in IAR entry '$entryName': ${e.message}", e)
    }

    private fun resolveUniqueFolderId(
        parsedId: UUID?,
        relativePathKey: String,
        usedFolderIds: Set<UUID>,
    ): UUID {
        if (parsedId != null && parsedId !in usedFolderIds) {
            return parsedId
        }
        var attempt = 0
        while (true) {
            val seed = if (attempt == 0) {
                "iar-folder:$relativePathKey"
            } else {
                "iar-folder:$relativePathKey#$attempt"
            }
            val candidate = UUID.nameUUIDFromBytes(seed.toByteArray(Charsets.UTF_8))
            if (candidate !in usedFolderIds) {
                return candidate
            }
            attempt++
        }
    }

    private fun parseNamedUuid(segment: String): Pair<String, UUID?> {
        val match = UUID_SUFFIX_REGEX.matchEntire(segment)
        if (match != null) {
            return match.groupValues[1] to OpenSimTarArchive.parseUuidOrNull(match.groupValues[2])
        }
        return segment to null
    }

    private fun extractXmlTag(parent: Element?, tag: String): String? = XmlSupport.firstChildByTag(parent, tag)?.textContent?.trim()

    private fun extractXmlUuid(parent: Element?, tag: String): UUID? {
        val wrapper = XmlSupport.firstChildByTag(parent, tag) ?: return null
        XmlSupport.firstChildByTag(wrapper, "Guid")?.textContent?.let(OpenSimTarArchive::parseUuidOrNull)?.let { return it }
        XmlSupport.firstChildByTag(wrapper, "UUID")?.textContent?.let(OpenSimTarArchive::parseUuidOrNull)?.let { return it }
        return OpenSimTarArchive.parseUuidOrNull(wrapper.textContent.orEmpty())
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

    private fun escapeXml(value: String): String = XmlSupport.escapeXml(value, escapeQuotes = true)

    private fun sanitizeFileName(value: String): String = value
        .trim()
        .replace(Regex("[^A-Za-z0-9._ -]"), "_")
        .ifEmpty { "entry" }
}

package app.linkpoint.core.model

import java.util.UUID

/** Pure-JVM inventory creation target kind for library/trash/COF restrictions. */
enum class InventoryCreationKind {
    FOLDER,
    NOTECARD,
    SCRIPT,
    WEARABLE,
    GESTURE,
    MATERIAL,
    UPLOAD,
    LANDMARK,
}

/** Pure-JVM action blocked on read-only Library items. */
enum class LibraryItemAction {
    MODIFY,
    RENAME,
    SHARE,
    MOVE,
    MOVE_TO_TRASH,
    DELETE,
    ADD_TO_OBJECT,
    CREATE_LINK,
}

/** Pure-JVM action blocked on items inside Current Outfit Folder. */
enum class CurrentOutfitItemAction {
    RENAME,
    MOVE,
    MOVE_TO_TRASH,
    COPY,
    CREATE_LINK,
    DELETE,
    ADD_TO_OBJECT,
}

/** Pure-JVM editable inventory item kind for notecard/script/gesture/material edit checks. */
enum class EditableInventoryItemKind {
    NOTECARD,
    SCRIPT,
    GESTURE,
    MATERIAL,
}

/** Pure-JVM issue preventing editing an inventory item. */
enum class EditableInventoryItemIssue {
    LINK_TARGET_NOT_LOADED,
    LIBRARY_READ_ONLY,
    IN_TRASH,
    NO_MODIFY,
}

/** Pure-JVM action blocked while an inventory item is in Trash. */
enum class TrashBlockedAction {
    COPY,
    CREATE_LINK,
    WEAR,
    ATTACH,
    REZ,
    ACTIVATE_GESTURE,
    PLAY_GESTURE,
}

/** Pure-JVM inventory mutation operation for failure notices. */
enum class InventoryMutationOp {
    PIN_FAVORITE,
    UNPIN_FAVORITE,
    CREATE_FOLDER,
    RENAME_FOLDER,
    MOVE_FOLDER,
    DELETE_FOLDER,
    RENAME_ITEM,
    MOVE_ITEM,
    COPY_ITEM,
    DELETE_ITEM,
    EMPTY_FOLDER,
    REMOVE_OUTFIT_ITEM,
    UPDATE_ITEM_PERMISSIONS,
}

/** Pure-JVM outfit folder action for COF/Trash validation notices. */
enum class OutfitFolderAction {
    WEAR,
    REMOVE,
    UPDATE,
}

/** Pure-JVM action blocked by an actively worn item or worn descendant guard. */
enum class WornItemBlockedAction {
    TRASH,
    DELETE,
    EMPTY,
    SHARE,
    ADD_TO_OBJECT,
    REZ,
}

/**
 * Typed [IllegalArgumentException] thrown by inventory mutation guards after emitting a
 * corresponding [SessionNoticeReason] error notice.
 */
class InventoryGuardException(
    val noticeReason: SessionNoticeReason,
    message: String,
) : IllegalArgumentException(message)

/** Pure-JVM failure kind for Current Outfit Folder server sync. */
enum class CofSyncFailureKind {
    SAVE_LINK,
    REFRESH_AFTER_CREATE,
    SAVE_LAYER_ORDER,
    LOAD_BEFORE_UPDATE,
    DELETE_LINK,
}

data class InventoryFolder(
    val id: UUID,
    val parentId: UUID?,
    val name: String,
    val typeDefault: Int,
    val version: Int,
    val descendents: Int = -1,
    val thumbnailId: UUID? = null,
) {
    /**
     * System root and default-typed folders (`typeDefault != -1`), including OpenSim `My Suitcase`
     * (`FT_SUITCASE = 100`), except user outfits (`FT_OUTFIT = 47`) and mutable Marketplace listing
     * child folders (`FT_MARKETPLACE_STOCK = 54`, `FT_MARKETPLACE_VERSION = 55`) cannot be renamed,
     * moved, or deleted. The root `FT_MARKETPLACE_LISTINGS` (53) folder remains protected.
     */
    val isProtectedDefault: Boolean
        get() = typeDefault == 100 || (typeDefault != -1 && typeDefault != 47 && typeDefault != 54 && typeDefault != 55)

    /** True when this folder is OpenSim's Hypergrid `My Suitcase` system folder (`FT_SUITCASE = 100`). */
    val isSuitcase: Boolean
        get() = typeDefault == 100
}

/** Standard Second Life / OpenSim inventory permission bitmasks (`llpermissionsflags.h`). */
object InventoryPermissions {
    const val PERM_EXPORT = 0x00000800L
    const val PERM_TRANSFER = 0x00002000L
    const val PERM_MODIFY = 0x00004000L
    const val PERM_COPY = 0x00008000L
    const val PERM_MOVE = 0x00080000L
    const val PERM_ALL = 0x7FFFFFFFL
    const val PERM_CMT = PERM_COPY or PERM_MODIFY or PERM_TRANSFER
}

/** Standard Second Life `LLSaleInfo::EForSale` values. */
object InventorySaleType {
    const val NOT_FOR_SALE = 0
    const val ORIGINAL = 1
    const val COPY = 2
    const val CONTENTS = 3
}

/** Mutable fields sent when updating an inventory item's properties via AISv3 `PATCH /item/{itemId}` or UDP `UpdateInventoryItem`. */
data class InventoryItemPropertiesUpdate(
    val name: String? = null,
    val description: String? = null,
    val nextOwnerMask: Long? = null,
    val groupMask: Long? = null,
    val everyoneMask: Long? = null,
    val saleType: Int? = null,
    val salePrice: Int? = null,
    val groupId: UUID? = null,
    val groupOwned: Boolean? = null,
    val thumbnailId: UUID? = null,
    val clearThumbnail: Boolean = false,
)

/** Progress snapshot for the throttled background inventory folder crawler. */
data class InventoryCrawlProgress(
    val isCrawling: Boolean = false,
    val loadedFolders: Int = 0,
    val totalFolders: Int = 0,
    val indexedItems: Int = 0,
)

data class InventoryItem(
    val id: UUID,
    val parentId: UUID,
    val name: String,
    /** Asset type: 0 texture, 1 sound, 3 landmark, 5 clothing, 6 object, 7 notecard, 10 script, 13 body part, 20 animation, 21 gesture, 24 link, 25 link_folder, 49 mesh. */
    val assetType: Int,
    val invType: Int,
    val description: String,
    val assetId: UUID?,
    val flags: Int = 0,
    val creatorId: UUID = UUID(0L, 0L),
    val ownerId: UUID = UUID(0L, 0L),
    val lastOwnerId: UUID = UUID(0L, 0L),
    val groupId: UUID = UUID(0L, 0L),
    val groupOwned: Boolean = false,
    val baseMask: Long = 0x7FFFFFFFL,
    val ownerMask: Long = 0x7FFFFFFFL,
    val groupMask: Long = 0L,
    val everyoneMask: Long = 0L,
    val nextOwnerMask: Long = 0x7FFFFFFFL,
    val saleType: Int = 0,
    val salePrice: Int = 0,
    val creationDate: Int = 0,
    val crc32: Long = 0L,
    val thumbnailId: UUID? = null,
) {
    /** True when this entry is an inventory link (`AT_LINK = 24` or `AT_LINK_FOLDER = 25`). */
    val isLink: Boolean get() = assetType == 24 || assetType == 25

    /** True when the owner permission mask grants transfer (`PERM_TRANSFER = 0x2000L`). */
    val canTransfer: Boolean get() = (ownerMask and PERM_TRANSFER) != 0L

    val canOwnerCopy: Boolean get() = (ownerMask and InventoryPermissions.PERM_COPY) != 0L
    val canOwnerModify: Boolean get() = (ownerMask and InventoryPermissions.PERM_MODIFY) != 0L
    val canOwnerTransfer: Boolean get() = (ownerMask and InventoryPermissions.PERM_TRANSFER) != 0L

    /** True when the current owner has modify permission (`PERM_MODIFY = 0x4000`) on this item. */
    val canModify: Boolean get() = (ownerMask and PERM_MODIFY) != 0L

    /** True when the owner permission mask grants copy (`PERM_COPY = 0x8000L`). */
    val canCopy: Boolean get() = (ownerMask and PERM_COPY) != 0L

    /**
     * True when OpenSim `PERM_EXPORT` (`0x00000800L`) is granted on the owner, base, or everyone
     * permission mask so the item may cross Hypergrid boundaries.
     */
    val hasExportPermission: Boolean
        get() = ((ownerMask or baseMask or everyoneMask) and InventoryPermissions.PERM_EXPORT) != 0L

    val canBaseCopy: Boolean get() = (baseMask and InventoryPermissions.PERM_COPY) != 0L
    val canBaseModify: Boolean get() = (baseMask and InventoryPermissions.PERM_MODIFY) != 0L
    val canBaseTransfer: Boolean get() = (baseMask and InventoryPermissions.PERM_TRANSFER) != 0L

    val canNextOwnerCopy: Boolean get() = (nextOwnerMask and InventoryPermissions.PERM_COPY) != 0L
    val canNextOwnerModify: Boolean get() = (nextOwnerMask and InventoryPermissions.PERM_MODIFY) != 0L
    val canNextOwnerTransfer: Boolean get() = (nextOwnerMask and InventoryPermissions.PERM_TRANSFER) != 0L

    val canGroupCopy: Boolean get() = (groupMask and InventoryPermissions.PERM_COPY) != 0L
    val canGroupModify: Boolean get() = (groupMask and InventoryPermissions.PERM_MODIFY) != 0L
    val canGroupTransfer: Boolean get() = (groupMask and InventoryPermissions.PERM_TRANSFER) != 0L

    val canEveryoneCopy: Boolean get() = (everyoneMask and InventoryPermissions.PERM_COPY) != 0L
    val canEveryoneModify: Boolean get() = (everyoneMask and InventoryPermissions.PERM_MODIFY) != 0L
    val canEveryoneTransfer: Boolean get() = (everyoneMask and InventoryPermissions.PERM_TRANSFER) != 0L

    /** Intersection of [ownerMask] and [baseMask]: bits the current owner is permitted to grant. */
    fun effectiveAllowedMask(): Long = ownerMask and baseMask

    /** Concise owner permission summary matching viewer conventions (e.g. `Copy · Mod · No Trans`). */
    fun permissionSummary(): String = buildString {
        append(if (canOwnerCopy) "Copy" else "No Copy")
        append(" · ")
        append(if (canOwnerModify) "Mod" else "No Mod")
        append(" · ")
        append(if (canOwnerTransfer) "Trans" else "No Trans")
    }

    /** Classic/BoM wearable slot index (`flags and 0xFF`) when [assetType] is Clothing (5) or Bodypart (13). */
    val wearableType: WearableType?
        get() = if (assetType == 5 || assetType == 13) WearableType.fromCode(flags and 0xFF) else null

    /** Authentic CRC32 for UDP messages (`RezObject` / `UpdateCreateInventoryItem`), computed per `LLInventoryItem::getCRC32()` when [crc32] is 0. */
    val effectiveCrc32: Long
        get() = if (crc32 != 0L) crc32 else computeCrc32()

    /** Compute the Second Life `LLInventoryItem::getCRC32()` unsigned 32-bit checksum. */
    fun computeCrc32(): Long = computeCrc32(
        itemId = id,
        parentId = parentId,
        creatorId = creatorId,
        ownerId = ownerId,
        lastOwnerId = lastOwnerId,
        groupId = groupId,
        baseMask = baseMask,
        ownerMask = ownerMask,
        everyoneMask = everyoneMask,
        groupMask = groupMask,
        nextOwnerMask = nextOwnerMask,
        assetId = assetId ?: UUID(0L, 0L),
        assetType = assetType,
        invType = invType,
        flags = flags,
        salePrice = salePrice,
        saleType = saleType,
        creationDate = creationDate,
    )

    /** Return a copy of this item with [crc32] refreshed from its current fields. */
    fun withRecomputedCrc32(): InventoryItem = copy(crc32 = computeCrc32())

    companion object {
        /** Official Second Life inventory permission bits (`llpermissionsflags.h`). */
        const val PERM_TRANSFER = 0x00002000L
        const val PERM_MODIFY = 0x00004000L
        const val PERM_COPY = 0x00008000L
        const val PERM_MOVE = 0x00080000L
        const val PERM_ALL = 0x7FFFFFFFL

        /**
         * True when [assetType] is a Second Life asset type that can be placed into an in-world
         * prim's task inventory (`UpdateTaskInventory`). Excludes calling cards (`2`), folders/
         * categories (`8`, `9`, `14`, `15`, `16`), simstate (`22`), inventory links (`24`, `25`),
         * and unknown/negative types.
         */
        fun isTaskDroppableAssetType(assetType: Int): Boolean = when (assetType) {
            0, // AT_TEXTURE
            1, // AT_SOUND
            3, // AT_LANDMARK
            4, // AT_SCRIPT (legacy)
            5, // AT_CLOTHING
            6, // AT_OBJECT
            7, // AT_NOTECARD
            10, // AT_LSL_TEXT
            11, // AT_LSL_BYTECODE
            12, // AT_TEXTURE_TGA
            13, // AT_BODYPART
            17, // AT_SOUND_WAV
            18, // AT_IMAGE_TGA
            19, // AT_IMAGE_JPEG
            20, // AT_ANIMATION
            21, // AT_GESTURE
            49, // AT_MESH
            56, // AT_SETTINGS (EEP)
            57, // AT_MATERIAL (PBR glTF)
            -> true

            else -> false
        }

        private const val SALE_TYPE_CRC_MULTIPLIER = 0x07073096L

        private fun uuidCrc32(id: UUID): Long {
            val msb = id.mostSignificantBits
            val lsb = id.leastSignificantBits
            // LLUUID::getCRC32() sums the four little-endian U32 words of the 16-byte big-endian UUID array.
            val w0 = Integer.reverseBytes((msb ushr 32).toInt()).toLong() and 0xFFFFFFFFL
            val w1 = Integer.reverseBytes(msb.toInt()).toLong() and 0xFFFFFFFFL
            val w2 = Integer.reverseBytes((lsb ushr 32).toInt()).toLong() and 0xFFFFFFFFL
            val w3 = Integer.reverseBytes(lsb.toInt()).toLong() and 0xFFFFFFFFL
            return (w0 + w1 + w2 + w3) and 0xFFFFFFFFL
        }

        /** Pure-JVM implementation of `LLInventoryItem::getCRC32()` (`llinventory.cpp`). */
        fun computeCrc32(
            itemId: UUID,
            parentId: UUID,
            creatorId: UUID,
            ownerId: UUID,
            lastOwnerId: UUID,
            groupId: UUID,
            baseMask: Long,
            ownerMask: Long,
            everyoneMask: Long,
            groupMask: Long,
            nextOwnerMask: Long,
            assetId: UUID,
            assetType: Int,
            invType: Int,
            flags: Int,
            salePrice: Int,
            saleType: Int,
            creationDate: Int,
        ): Long {
            var crc = 0L
            crc = (crc + uuidCrc32(itemId)) and 0xFFFFFFFFL
            crc = (crc + uuidCrc32(parentId)) and 0xFFFFFFFFL
            crc = (crc + uuidCrc32(creatorId)) and 0xFFFFFFFFL
            crc = (crc + uuidCrc32(ownerId)) and 0xFFFFFFFFL
            crc = (crc + uuidCrc32(lastOwnerId)) and 0xFFFFFFFFL
            crc = (crc + uuidCrc32(groupId)) and 0xFFFFFFFFL
            crc = (crc + (baseMask and 0xFFFFFFFFL)) and 0xFFFFFFFFL
            crc = (crc + (ownerMask and 0xFFFFFFFFL)) and 0xFFFFFFFFL
            crc = (crc + (everyoneMask and 0xFFFFFFFFL)) and 0xFFFFFFFFL
            crc = (crc + (groupMask and 0xFFFFFFFFL)) and 0xFFFFFFFFL
            crc = (crc + (nextOwnerMask and 0xFFFFFFFFL)) and 0xFFFFFFFFL
            crc = (crc + uuidCrc32(assetId)) and 0xFFFFFFFFL
            crc = (crc + (assetType.toLong() and 0xFFFFFFFFL)) and 0xFFFFFFFFL
            crc = (crc + (invType.toLong() and 0xFFFFFFFFL)) and 0xFFFFFFFFL
            crc = (crc + (flags.toLong() and 0xFFFFFFFFL)) and 0xFFFFFFFFL
            crc = (crc + (salePrice.toLong() and 0xFFFFFFFFL)) and 0xFFFFFFFFL
            crc = (crc + (((saleType and 0xFF).toLong() * SALE_TYPE_CRC_MULTIPLIER) and 0xFFFFFFFFL)) and 0xFFFFFFFFL
            crc = (crc + (creationDate.toLong() and 0xFFFFFFFFL)) and 0xFFFFFFFFL
            return crc
        }
    }
}

/** Live inventory delivery notification emitted when `UpdateCreateInventoryItem` or `BulkUpdateInventory` arrives. */
data class InventoryDeliveryEvent(
    val folderIds: Set<UUID>,
    val folders: List<InventoryFolder> = emptyList(),
    val items: List<InventoryItem> = emptyList(),
)

/** Typed reason why an in-world object cannot be purchased as listed. */
enum class InvalidObjectSaleReason {
    /** The object's sale type or sale price is not a valid Second Life sale configuration. */
    NOT_VALIDLY_LISTED_FOR_SALE,
}

/** Outcome of `ViewerSession.buyObjectAsync`. */
sealed class BuyObjectResult {
    data class Sent(
        val destinationFolderId: UUID,
        val notice: PaymentNotice?,
    ) : BuyObjectResult()

    data class InsufficientBalance(
        val balance: Int,
        val price: Int,
    ) : BuyObjectResult()

    data class InvalidSale(
        val saleReason: InvalidObjectSaleReason = InvalidObjectSaleReason.NOT_VALIDLY_LISTED_FOR_SALE,
    ) : BuyObjectResult()

    data class BlockedByRlva(
        val typedReason: SessionNoticeReason,
    ) : BuyObjectResult()

    data object Disconnected : BuyObjectResult()
}

/**
 * Immutable incremental index of landmark (`assetType == 3`) and link (`assetType == 24`) items
 * per folder, plus an ID lookup table of tracked items for `AT_LINK` resolution without building
 * [InventoryState.itemById] over all loaded inventory items.
 */
internal class InventoryLandmarkIndex private constructor(
    val candidatesByFolder: Map<UUID, List<InventoryItem>>,
    val targetById: Map<UUID, InventoryItem>,
) {
    /**
     * Resolve `AT_LINK` (`assetType == 24`) chains against [targetById] without triggering a full
     * [InventoryState.itemById] map build.
     */
    fun resolveItem(item: InventoryItem): InventoryItem {
        if (item.assetType != 24) return item
        val firstTargetId = item.assetId ?: return item
        if (firstTargetId == item.id) return item
        val firstTarget = targetById[firstTargetId] ?: return item
        if (firstTarget.assetType != 24) return firstTarget
        var cur = firstTarget
        val visited = HashSet<UUID>(4)
        visited += item.id
        while (cur.assetType == 24 && visited.add(cur.id)) {
            val targetId = cur.assetId ?: break
            cur = targetById[targetId] ?: break
        }
        return cur
    }

    /**
     * Incrementally update this index in `O(k)` where `k` is the item count in [updatedFolders].
     * Returns `this` without allocating when neither removed nor updated folders affect tracked
     * landmark or link items.
     */
    fun applyFolderDelta(
        removedFolderIds: Collection<UUID> = emptyList(),
        updatedFolders: Map<UUID, List<InventoryItem>> = emptyMap(),
    ): InventoryLandmarkIndex {
        if (removedFolderIds.isEmpty() && updatedFolders.isEmpty()) return this

        var anyOldAffected = false
        for (fid in removedFolderIds) {
            if (fid in candidatesByFolder) {
                anyOldAffected = true
                break
            }
        }
        if (!anyOldAffected) {
            for (fid in updatedFolders.keys) {
                if (fid in candidatesByFolder) {
                    anyOldAffected = true
                    break
                }
            }
        }

        var newCandidatesByFolder: LinkedHashMap<UUID, List<InventoryItem>>? = null
        for ((fid, folderItems) in updatedFolders) {
            var filtered: ArrayList<InventoryItem>? = null
            for (item in folderItems) {
                if (isTracked(item)) {
                    if (filtered == null) filtered = ArrayList()
                    filtered += item
                }
            }
            if (filtered != null) {
                if (newCandidatesByFolder == null) newCandidatesByFolder = LinkedHashMap()
                newCandidatesByFolder[fid] = filtered
            }
        }

        if (!anyOldAffected && newCandidatesByFolder == null) {
            return this
        }

        val nextCandidates = LinkedHashMap<UUID, List<InventoryItem>>(candidatesByFolder)
        val nextTargets = HashMap<UUID, InventoryItem>(targetById)
        val removedIds = HashSet<UUID>()

        for (fid in removedFolderIds) {
            val oldList = nextCandidates.remove(fid) ?: continue
            for (oldItem in oldList) {
                val _ = nextTargets.remove(oldItem.id)
                removedIds += oldItem.id
            }
        }
        for (fid in updatedFolders.keys) {
            val oldList = nextCandidates.remove(fid) ?: continue
            for (oldItem in oldList) {
                val _ = nextTargets.remove(oldItem.id)
                removedIds += oldItem.id
            }
        }
        if (newCandidatesByFolder != null) {
            for ((fid, newList) in newCandidatesByFolder) {
                nextCandidates[fid] = newList
                for (item in newList) {
                    nextTargets[item.id] = item
                    removedIds -= item.id
                }
            }
        }
        if (removedIds.isNotEmpty() && nextCandidates.isNotEmpty()) {
            for (list in nextCandidates.values) {
                for (item in list) {
                    if (item.id in removedIds) {
                        val _ = nextTargets.putIfAbsent(item.id, item)
                        removedIds -= item.id
                        if (removedIds.isEmpty()) break
                    }
                }
                if (removedIds.isEmpty()) break
            }
        }

        if (nextCandidates.isEmpty()) return EMPTY
        return InventoryLandmarkIndex(
            candidatesByFolder = nextCandidates,
            targetById = nextTargets,
        )
    }

    fun applySingleFolderDelta(
        folderId: UUID,
        folderItems: List<InventoryItem>,
    ): InventoryLandmarkIndex = applyFolderDelta(updatedFolders = mapOf(folderId to folderItems))

    companion object {
        val EMPTY: InventoryLandmarkIndex = InventoryLandmarkIndex(
            candidatesByFolder = emptyMap(),
            targetById = emptyMap(),
        )

        fun isTracked(item: InventoryItem): Boolean = item.assetType == 3 || item.assetType == 24

        fun fromItems(items: Map<UUID, List<InventoryItem>>): InventoryLandmarkIndex {
            if (items.isEmpty()) return EMPTY
            var candidatesByFolder: LinkedHashMap<UUID, List<InventoryItem>>? = null
            var targetById: HashMap<UUID, InventoryItem>? = null
            for ((folderId, folderItems) in items) {
                var folderCandidates: ArrayList<InventoryItem>? = null
                for (item in folderItems) {
                    if (isTracked(item)) {
                        if (folderCandidates == null) folderCandidates = ArrayList()
                        folderCandidates += item
                        if (targetById == null) targetById = HashMap()
                        val _ = targetById.putIfAbsent(item.id, item)
                    }
                }
                if (folderCandidates != null) {
                    if (candidatesByFolder == null) candidatesByFolder = LinkedHashMap()
                    candidatesByFolder[folderId] = folderCandidates
                }
            }
            if (candidatesByFolder == null) return EMPTY
            return InventoryLandmarkIndex(
                candidatesByFolder = candidatesByFolder,
                targetById = targetById ?: emptyMap(),
            )
        }
    }
}

/**
 * Immutable item lookup index carried across [InventoryState] snapshots once initialized.
 *
 * Uses a [base] map plus a bounded [overlay] of added/updated/removed item IDs so crawl waves
 * updating a handful of folders avoid copying an O(I) map on every emission while preserving
 * snapshot immutability and O(1) [find] lookups.
 */
internal class InventoryItemIndex private constructor(
    private val base: Map<UUID, InventoryItem>,
    private val overlay: Map<UUID, InventoryItem?>,
) {
    fun find(itemId: UUID): InventoryItem? {
        if (overlay.isNotEmpty() && itemId in overlay) {
            return overlay[itemId]
        }
        return base[itemId]
    }

    fun applyFolderDelta(
        prevItems: Map<UUID, List<InventoryItem>>,
        removedFolderIds: Collection<UUID> = emptyList(),
        updatedFolders: Map<UUID, List<InventoryItem>> = emptyMap(),
    ): InventoryItemIndex {
        if (removedFolderIds.isEmpty() && updatedFolders.isEmpty()) return this

        var deltaEstimate = 0
        var anyChange = false
        for (fid in removedFolderIds) {
            val oldList = prevItems[fid]
            if (!oldList.isNullOrEmpty()) {
                deltaEstimate += oldList.size
                anyChange = true
            }
        }
        for ((fid, newList) in updatedFolders) {
            val oldList = prevItems[fid]
            if (!oldList.isNullOrEmpty()) {
                deltaEstimate += oldList.size
                anyChange = true
            }
            if (newList.isNotEmpty()) {
                deltaEstimate += newList.size
                anyChange = true
            }
        }
        if (!anyChange) return this

        val nextOverlay = HashMap<UUID, InventoryItem?>(overlay.size + deltaEstimate + 4)
        nextOverlay.putAll(overlay)

        for (fid in removedFolderIds) {
            val oldList = prevItems[fid] ?: continue
            for (oldItem in oldList) {
                if (oldItem.id in base) {
                    nextOverlay[oldItem.id] = null
                } else {
                    val _ = nextOverlay.remove(oldItem.id)
                }
            }
        }
        for (fid in updatedFolders.keys) {
            val oldList = prevItems[fid] ?: continue
            for (oldItem in oldList) {
                if (oldItem.id in base) {
                    nextOverlay[oldItem.id] = null
                } else {
                    val _ = nextOverlay.remove(oldItem.id)
                }
            }
        }
        for (newList in updatedFolders.values) {
            for (item in newList) {
                nextOverlay[item.id] = item
            }
        }

        if (nextOverlay.size >= COMPACT_THRESHOLD) {
            val compacted = HashMap<UUID, InventoryItem>(base.size + nextOverlay.size)
            compacted.putAll(base)
            for ((id, item) in nextOverlay) {
                if (item == null) {
                    val _ = compacted.remove(id)
                } else {
                    compacted[id] = item
                }
            }
            return if (compacted.isEmpty()) EMPTY else InventoryItemIndex(base = compacted, overlay = emptyMap())
        }
        if (base.isEmpty() && nextOverlay.isEmpty()) return EMPTY
        return InventoryItemIndex(base = base, overlay = nextOverlay)
    }

    fun applySingleFolderDelta(
        prevItems: Map<UUID, List<InventoryItem>>,
        folderId: UUID,
        folderItems: List<InventoryItem>,
    ): InventoryItemIndex = applyFolderDelta(
        prevItems = prevItems,
        updatedFolders = mapOf(folderId to folderItems),
    )

    companion object {
        private const val COMPACT_THRESHOLD = 2_048

        val EMPTY: InventoryItemIndex = InventoryItemIndex(
            base = emptyMap(),
            overlay = emptyMap(),
        )

        fun fromItems(items: Map<UUID, List<InventoryItem>>): InventoryItemIndex {
            if (items.isEmpty()) return EMPTY
            var total = 0
            for (list in items.values) {
                total += list.size
            }
            if (total == 0) return EMPTY
            val index = HashMap<UUID, InventoryItem>((total * 4) / 3 + 1)
            for (list in items.values) {
                for (item in list) {
                    val _ = index.putIfAbsent(item.id, item)
                }
            }
            return InventoryItemIndex(base = index, overlay = emptyMap())
        }
    }
}

/**
 * Immutable asset-ID lookup index carried across [InventoryState] snapshots once initialized.
 *
 * Uses a [base] map plus a bounded [overlay] of added/updated/removed asset buckets so crawl waves
 * updating a handful of folders avoid copying an O(I) map on every emission while preserving
 * snapshot immutability, multi-item asset-ID collisions, and O(1) asset-ID lookups.
 */
internal class InventoryAssetIndex private constructor(
    private val base: Map<UUID, Any>,
    private val overlay: Map<UUID, Any?>,
) {
    private class ItemBucket(val items: List<InventoryItem>)

    fun findItem(
        assetId: UUID,
        assetType: Int? = null,
        requireNonBlankName: Boolean = false,
    ): InventoryItem? {
        val entry = if (overlay.isNotEmpty() && assetId in overlay) {
            overlay[assetId]
        } else {
            base[assetId]
        } ?: return null

        return when (entry) {
            is InventoryItem -> if (matches(entry, assetType, requireNonBlankName)) entry else null

            is ItemBucket -> {
                val items = entry.items
                for (i in items.indices) {
                    val item = items[i]
                    if (matches(item, assetType, requireNonBlankName)) return item
                }
                null
            }

            else -> null
        }
    }

    fun findItemName(
        assetId: UUID,
        assetType: Int? = null,
        requireNonBlankName: Boolean = true,
    ): String? = findItem(
        assetId = assetId,
        assetType = assetType,
        requireNonBlankName = requireNonBlankName,
    )?.name

    fun applyFolderDelta(
        prevItems: Map<UUID, List<InventoryItem>>,
        removedFolderIds: Collection<UUID> = emptyList(),
        updatedFolders: Map<UUID, List<InventoryItem>> = emptyMap(),
    ): InventoryAssetIndex {
        if (removedFolderIds.isEmpty() && updatedFolders.isEmpty()) return this

        var deltaEstimate = 0
        var anyChange = false
        for (fid in removedFolderIds) {
            val oldList = prevItems[fid]
            if (!oldList.isNullOrEmpty()) {
                deltaEstimate += oldList.size
                anyChange = true
            }
        }
        for ((fid, newList) in updatedFolders) {
            val oldList = prevItems[fid]
            if (!oldList.isNullOrEmpty()) {
                deltaEstimate += oldList.size
                anyChange = true
            }
            if (newList.isNotEmpty()) {
                deltaEstimate += newList.size
                anyChange = true
            }
        }
        if (!anyChange) return this

        val nextOverlay = HashMap<UUID, Any?>(overlay.size + deltaEstimate + 4)
        nextOverlay.putAll(overlay)

        fun currentEntry(assetId: UUID): Any? = if (assetId in nextOverlay) {
            nextOverlay[assetId]
        } else {
            base[assetId]
        }

        fun removeItem(oldItem: InventoryItem) {
            val assetId = oldItem.assetId ?: return
            val cur = currentEntry(assetId) ?: return
            val next: Any? = when (cur) {
                is InventoryItem -> if (cur.id == oldItem.id) null else cur

                is ItemBucket -> {
                    val list = cur.items
                    var idx = -1
                    for (i in list.indices) {
                        if (list[i].id == oldItem.id) {
                            idx = i
                            break
                        }
                    }
                    when {
                        idx < 0 -> cur

                        list.size == 2 -> list[1 - idx]

                        else -> {
                            val remaining = ArrayList<InventoryItem>(list.size - 1)
                            for (i in list.indices) {
                                if (i != idx) {
                                    val _ = remaining.add(list[i])
                                }
                            }
                            ItemBucket(remaining)
                        }
                    }
                }

                else -> null
            }
            if (next === cur) return
            if (next == null) {
                if (assetId in base) {
                    nextOverlay[assetId] = null
                } else {
                    val _ = nextOverlay.remove(assetId)
                }
            } else {
                nextOverlay[assetId] = next
            }
        }

        fun addItem(item: InventoryItem) {
            val assetId = item.assetId ?: return
            val cur = currentEntry(assetId)
            val next: Any = when (cur) {
                null -> item

                is InventoryItem -> {
                    if (cur.id == item.id) {
                        item
                    } else {
                        ItemBucket(listOf(cur, item))
                    }
                }

                is ItemBucket -> {
                    val list = cur.items
                    val updated = ArrayList<InventoryItem>(list.size + 1)
                    var replaced = false
                    for (i in list.indices) {
                        val existing = list[i]
                        if (existing.id == item.id) {
                            val _ = updated.add(item)
                            replaced = true
                        } else {
                            val _ = updated.add(existing)
                        }
                    }
                    if (!replaced) {
                        val _ = updated.add(item)
                    }
                    ItemBucket(updated)
                }

                else -> item
            }
            nextOverlay[assetId] = next
        }

        for (fid in removedFolderIds) {
            val oldList = prevItems[fid] ?: continue
            for (oldItem in oldList) {
                removeItem(oldItem)
            }
        }
        for (fid in updatedFolders.keys) {
            val oldList = prevItems[fid] ?: continue
            for (oldItem in oldList) {
                removeItem(oldItem)
            }
        }
        for (newList in updatedFolders.values) {
            for (item in newList) {
                addItem(item)
            }
        }

        if (nextOverlay.size >= COMPACT_THRESHOLD) {
            val compacted = HashMap<UUID, Any>(base.size + nextOverlay.size)
            compacted.putAll(base)
            for ((assetId, entry) in nextOverlay) {
                if (entry == null) {
                    val _ = compacted.remove(assetId)
                } else {
                    compacted[assetId] = entry
                }
            }
            return if (compacted.isEmpty()) EMPTY else InventoryAssetIndex(base = compacted, overlay = emptyMap())
        }
        if (base.isEmpty() && nextOverlay.isEmpty()) return EMPTY
        return InventoryAssetIndex(base = base, overlay = nextOverlay)
    }

    fun applySingleFolderDelta(
        prevItems: Map<UUID, List<InventoryItem>>,
        folderId: UUID,
        folderItems: List<InventoryItem>,
    ): InventoryAssetIndex = applyFolderDelta(
        prevItems = prevItems,
        updatedFolders = mapOf(folderId to folderItems),
    )

    private fun matches(
        item: InventoryItem,
        assetType: Int?,
        requireNonBlankName: Boolean,
    ): Boolean {
        if (assetType != null && item.assetType != assetType) return false
        if (requireNonBlankName && item.name.isBlank()) return false
        return true
    }

    companion object {
        private const val COMPACT_THRESHOLD = 2_048

        val EMPTY: InventoryAssetIndex = InventoryAssetIndex(
            base = emptyMap(),
            overlay = emptyMap(),
        )

        fun fromItems(items: Map<UUID, List<InventoryItem>>): InventoryAssetIndex {
            if (items.isEmpty()) return EMPTY
            var total = 0
            for (list in items.values) {
                total += list.size
            }
            if (total == 0) return EMPTY
            val index = HashMap<UUID, Any>((total * 4) / 3 + 1)
            val mutableBuckets = HashMap<UUID, ArrayList<InventoryItem>>()
            for (list in items.values) {
                for (item in list) {
                    val assetId = item.assetId ?: continue
                    val existing = index[assetId]
                    when (existing) {
                        null -> index[assetId] = item

                        is InventoryItem -> {
                            if (existing.id != item.id) {
                                val bucket = ArrayList<InventoryItem>(2)
                                val _ = bucket.add(existing)
                                val _ = bucket.add(item)
                                mutableBuckets[assetId] = bucket
                                index[assetId] = ItemBucket(bucket)
                            }
                        }

                        is ItemBucket -> {
                            val bucket = mutableBuckets[assetId]
                            if (bucket != null && bucket.none { it.id == item.id }) {
                                val _ = bucket.add(item)
                            }
                        }
                    }
                }
            }
            return if (index.isEmpty()) EMPTY else InventoryAssetIndex(base = index, overlay = emptyMap())
        }
    }
}

/**
 * Immutable folder-tree index carried across [InventoryState] snapshots and updated incrementally
 * on crawl wave commits so UI folder projections, Library/Trash classification, system folder
 * lookups, and unloaded folder metadata avoid O(F) rescans.
 */
internal class InventoryFolderIndex private constructor(
    val childIdsByParent: Map<UUID, List<UUID>>,
    val librarySubtreeIds: Set<UUID>,
    val personalFolderIdsByTypeDefault: Map<Int, List<UUID>>,
    val trashFolderId: UUID?,
    val lostAndFoundFolderId: UUID?,
    val favoritesFolderId: UUID?,
    val trashSubtreeIds: Set<UUID>,
    val personalFolderCount: Int,
    val unloadedPersonalCount: Int,
    val unloadedLibraryCount: Int,
    val firstUnloadedPersonalFolderId: UUID?,
    val firstUnloadedLibraryFolderId: UUID?,
) {
    fun applyLoadedDelta(
        folders: Map<UUID, InventoryFolder>,
        prevLoaded: Set<UUID>,
        nextLoaded: Set<UUID>,
        addedLoadedIds: Collection<UUID>? = null,
        removedLoadedIds: Collection<UUID>? = null,
    ): InventoryFolderIndex {
        if (prevLoaded === nextLoaded) return this
        val added: Collection<UUID>
        val removed: Collection<UUID>
        if (addedLoadedIds != null && removedLoadedIds != null) {
            added = addedLoadedIds
            removed = removedLoadedIds
        } else {
            val computedAdded = ArrayList<UUID>()
            for (fid in nextLoaded) {
                if (fid !in prevLoaded) {
                    val _ = computedAdded.add(fid)
                }
            }
            val computedRemoved = ArrayList<UUID>()
            for (fid in prevLoaded) {
                if (fid !in nextLoaded) {
                    val _ = computedRemoved.add(fid)
                }
            }
            added = computedAdded
            removed = computedRemoved
        }
        if (added.isEmpty() && removed.isEmpty()) return this

        var nextUnloadedPersonal = unloadedPersonalCount
        var nextUnloadedLibrary = unloadedLibraryCount
        for (fid in added) {
            if (fid in folders && fid !in prevLoaded && fid in nextLoaded) {
                if (fid in librarySubtreeIds) {
                    nextUnloadedLibrary--
                } else {
                    nextUnloadedPersonal--
                }
            }
        }
        var anyPersonalUnloaded = false
        var anyLibraryUnloaded = false
        for (fid in removed) {
            if (fid in folders && fid in prevLoaded && fid !in nextLoaded) {
                if (fid in librarySubtreeIds) {
                    nextUnloadedLibrary++
                    anyLibraryUnloaded = true
                } else {
                    nextUnloadedPersonal++
                    anyPersonalUnloaded = true
                }
            }
        }
        if (nextUnloadedPersonal < 0) nextUnloadedPersonal = 0
        if (nextUnloadedLibrary < 0) nextUnloadedLibrary = 0

        val nextFirstPersonal = resolveFirstUnloadedPersonal(
            folders = folders,
            nextLoaded = nextLoaded,
            nextLibrarySubtreeIds = librarySubtreeIds,
            nextUnloadedPersonalCount = nextUnloadedPersonal,
            prevFirst = firstUnloadedPersonalFolderId,
            mayHaveEarlierUnloaded = anyPersonalUnloaded,
        )
        val nextFirstLibrary = resolveFirstUnloadedLibrary(
            folders = folders,
            nextLoaded = nextLoaded,
            nextLibrarySubtreeIds = librarySubtreeIds,
            nextUnloadedLibraryCount = nextUnloadedLibrary,
            prevFirst = firstUnloadedLibraryFolderId,
            mayHaveEarlierUnloaded = anyLibraryUnloaded,
        )

        if (
            nextUnloadedPersonal == unloadedPersonalCount &&
            nextUnloadedLibrary == unloadedLibraryCount &&
            nextFirstPersonal == firstUnloadedPersonalFolderId &&
            nextFirstLibrary == firstUnloadedLibraryFolderId
        ) {
            return this
        }

        return InventoryFolderIndex(
            childIdsByParent = childIdsByParent,
            librarySubtreeIds = librarySubtreeIds,
            personalFolderIdsByTypeDefault = personalFolderIdsByTypeDefault,
            trashFolderId = trashFolderId,
            lostAndFoundFolderId = lostAndFoundFolderId,
            favoritesFolderId = favoritesFolderId,
            trashSubtreeIds = trashSubtreeIds,
            personalFolderCount = personalFolderCount,
            unloadedPersonalCount = nextUnloadedPersonal,
            unloadedLibraryCount = nextUnloadedLibrary,
            firstUnloadedPersonalFolderId = nextFirstPersonal,
            firstUnloadedLibraryFolderId = nextFirstLibrary,
        )
    }

    fun applyFolderDelta(
        prevFolders: Map<UUID, InventoryFolder>,
        nextFolders: Map<UUID, InventoryFolder>,
        prevLoaded: Set<UUID>,
        nextLoaded: Set<UUID>,
        libraryRootId: UUID?,
        removedFolderIds: Set<UUID> = emptySet(),
        updatedFolderIds: Collection<UUID> = emptyList(),
        addedLoadedIds: Collection<UUID> = emptyList(),
    ): InventoryFolderIndex {
        if (nextFolders.isEmpty() && libraryRootId == null) return EMPTY

        // Fast path: folder map reference unchanged -> only loaded delta may apply.
        if (prevFolders === nextFolders) {
            return applyLoadedDelta(
                folders = nextFolders,
                prevLoaded = prevLoaded,
                nextLoaded = nextLoaded,
                addedLoadedIds = addedLoadedIds,
                removedLoadedIds = emptyList(),
            )
        }

        // Classify structural changes among removedFolderIds and updatedFolderIds.
        var affectedParents: HashSet<UUID>? = null
        var anyAdded = false
        var anyRemoved = false
        var anyReparented = false
        var anySystemAffected = false
        val addedFolders = ArrayList<InventoryFolder>()
        val actualRemoved = ArrayList<InventoryFolder>()

        for (fid in removedFolderIds) {
            val old = prevFolders[fid] ?: continue
            if (fid in nextFolders) continue
            anyRemoved = true
            val _ = actualRemoved.add(old)
            old.parentId?.let { parentId ->
                val parents = affectedParents ?: HashSet<UUID>().also { affectedParents = it }
                val _ = parents.add(parentId)
            }
            if (old.typeDefault >= 0) anySystemAffected = true
        }

        for (fid in updatedFolderIds) {
            val old = prevFolders[fid]
            val new = nextFolders[fid] ?: continue
            if (old == null) {
                anyAdded = true
                val _ = addedFolders.add(new)
                new.parentId?.let { parentId ->
                    val parents = affectedParents ?: HashSet<UUID>().also { affectedParents = it }
                    val _ = parents.add(parentId)
                }
                if (new.typeDefault >= 0) anySystemAffected = true
            } else {
                val parentChanged = old.parentId != new.parentId
                val nameChanged = old.name != new.name
                val typeChanged = old.typeDefault != new.typeDefault
                if (parentChanged) {
                    anyReparented = true
                    old.parentId?.let { oldParent ->
                        val parents = affectedParents ?: HashSet<UUID>().also { affectedParents = it }
                        val _ = parents.add(oldParent)
                    }
                    new.parentId?.let { newParent ->
                        val parents = affectedParents ?: HashSet<UUID>().also { affectedParents = it }
                        val _ = parents.add(newParent)
                    }
                } else if (nameChanged) {
                    new.parentId?.let { parentId ->
                        val parents = affectedParents ?: HashSet<UUID>().also { affectedParents = it }
                        val _ = parents.add(parentId)
                    }
                }
                if (typeChanged) {
                    anySystemAffected = true
                }
            }
        }

        // Pure metadata update (only version/descendents/thumbnailId changed): all structural
        // sub-indexes remain identical by reference; only loaded delta applies.
        val parentsToUpdate = affectedParents
        if (!anyAdded && !anyRemoved && !anyReparented && parentsToUpdate == null && !anySystemAffected) {
            return applyLoadedDelta(
                folders = nextFolders,
                prevLoaded = prevLoaded,
                nextLoaded = nextLoaded,
                addedLoadedIds = addedLoadedIds,
                removedLoadedIds = emptyList(),
            )
        }

        // 1. Update childIdsByParent only for affected parents (plus prune removed parent keys).
        val nextChildIdsByParent: Map<UUID, List<UUID>> = if (parentsToUpdate == null && actualRemoved.isEmpty()) {
            childIdsByParent
        } else {
            val nextMap = HashMap<UUID, List<UUID>>(childIdsByParent.size + (parentsToUpdate?.size ?: 0))
            nextMap.putAll(childIdsByParent)
            val removedSet = if (actualRemoved.isEmpty()) emptySet() else actualRemoved.mapTo(HashSet(actualRemoved.size)) { it.id }
            for (removedId in removedSet) {
                val _ = nextMap.remove(removedId)
            }
            if (parentsToUpdate != null) {
                val addedOrMovedByParent = HashMap<UUID, ArrayList<UUID>>()
                for (added in addedFolders) {
                    val p = added.parentId ?: continue
                    val _ = addedOrMovedByParent.getOrPut(p) { ArrayList() }.add(added.id)
                }
                for (fid in updatedFolderIds) {
                    val old = prevFolders[fid] ?: continue
                    val new = nextFolders[fid] ?: continue
                    if (old.parentId != new.parentId) {
                        new.parentId?.let { newP ->
                            val _ = addedOrMovedByParent.getOrPut(newP) { ArrayList() }.add(fid)
                        }
                    }
                }
                for (parentId in parentsToUpdate) {
                    if (parentId in removedSet) continue
                    val existing = childIdsByParent[parentId]
                    val rebuilt = ArrayList<UUID>((existing?.size ?: 0) + (addedOrMovedByParent[parentId]?.size ?: 0))
                    val seen = HashSet<UUID>()
                    if (existing != null) {
                        for (childId in existing) {
                            val child = nextFolders[childId]
                            if (child != null && child.parentId == parentId && seen.add(childId)) {
                                val _ = rebuilt.add(childId)
                            }
                        }
                    }
                    addedOrMovedByParent[parentId]?.forEach { childId ->
                        val child = nextFolders[childId]
                        if (child != null && child.parentId == parentId && seen.add(childId)) {
                            val _ = rebuilt.add(childId)
                        }
                    }
                    if (rebuilt.isEmpty()) {
                        val _ = nextMap.remove(parentId)
                    } else {
                        if (rebuilt.size > 1) {
                            rebuilt.sortWith { a, b ->
                                val fa = nextFolders[a]
                                val fb = nextFolders[b]
                                when {
                                    fa == null && fb == null -> a.compareTo(b)
                                    fa == null -> 1
                                    fb == null -> -1
                                    else -> String.CASE_INSENSITIVE_ORDER.compare(fa.name, fb.name)
                                }
                            }
                        }
                        nextMap[parentId] = rebuilt
                    }
                }
            }
            nextMap
        }

        // 2. Update librarySubtreeIds incrementally when possible; otherwise BFS from libraryRootId.
        var librarySubtreeChanged = false
        val nextLibrarySubtreeIds: Set<UUID> = if (libraryRootId == null) {
            if (librarySubtreeIds.isNotEmpty()) {
                librarySubtreeChanged = true
            }
            emptySet()
        } else {
            val anyRemovedInLibrary = actualRemoved.any { it.id in librarySubtreeIds }
            val anyAddedUnderLibrary = addedFolders.any { it.parentId in librarySubtreeIds || it.id == libraryRootId }
            if (!anyReparented && !anyRemovedInLibrary && !anyAddedUnderLibrary) {
                librarySubtreeIds
            } else if (!anyReparented && !anyRemovedInLibrary && addedFolders.all { it.id !in nextChildIdsByParent }) {
                val updatedLib = HashSet<UUID>(librarySubtreeIds.size + addedFolders.size)
                updatedLib.addAll(librarySubtreeIds)
                var addedAny = false
                for (added in addedFolders) {
                    if (added.parentId in updatedLib || added.id == libraryRootId) {
                        if (updatedLib.add(added.id)) addedAny = true
                    }
                }
                if (addedAny) {
                    librarySubtreeChanged = true
                    updatedLib
                } else {
                    librarySubtreeIds
                }
            } else {
                val recomputed = collectSubtreeIdsBfs(libraryRootId, nextChildIdsByParent)
                librarySubtreeChanged = recomputed != librarySubtreeIds
                if (librarySubtreeChanged) recomputed else librarySubtreeIds
            }
        }

        // 3. Update personalFolderIdsByTypeDefault and system folder IDs.
        val nextPersonalByType: Map<Int, List<UUID>> = if (!anySystemAffected && !librarySubtreeChanged) {
            personalFolderIdsByTypeDefault
        } else if (!librarySubtreeChanged && !anyReparented && updatedFolderIds.all { fid ->
                val old = prevFolders[fid]
                val new = nextFolders[fid]
                old == null || new == null || old.typeDefault == new.typeDefault
            }
        ) {
            val nextMap = HashMap<Int, List<UUID>>(personalFolderIdsByTypeDefault.size + 2)
            nextMap.putAll(personalFolderIdsByTypeDefault)
            for (removed in actualRemoved) {
                if (removed.typeDefault >= 0 && removed.id !in librarySubtreeIds) {
                    val bucket = nextMap[removed.typeDefault] ?: continue
                    val filtered = bucket.filter { it != removed.id }
                    if (filtered.isEmpty()) {
                        val _ = nextMap.remove(removed.typeDefault)
                    } else {
                        nextMap[removed.typeDefault] = filtered
                    }
                }
            }
            for (added in addedFolders) {
                if (added.typeDefault >= 0 && added.id !in nextLibrarySubtreeIds) {
                    val existing = nextMap[added.typeDefault]
                    nextMap[added.typeDefault] = if (existing == null) listOf(added.id) else existing + added.id
                }
            }
            nextMap
        } else {
            buildPersonalFoldersByTypeDefault(nextFolders, nextLibrarySubtreeIds)
        }

        val nextTrashId = nextPersonalByType[14]?.firstOrNull()
        val nextLostAndFoundId = nextPersonalByType[16]?.firstOrNull()
        val nextFavoritesId = nextPersonalByType[23]?.firstOrNull()

        // 4. Update trashSubtreeIds incrementally when possible; otherwise BFS from nextTrashId.
        val nextTrashSubtreeIds: Set<UUID> = if (nextTrashId == null) {
            emptySet()
        } else if (
            nextTrashId == trashFolderId &&
            !anyReparented &&
            actualRemoved.none { it.id in trashSubtreeIds } &&
            addedFolders.none { it.parentId in trashSubtreeIds || it.id == nextTrashId }
        ) {
            trashSubtreeIds
        } else {
            collectSubtreeIdsBfs(nextTrashId, nextChildIdsByParent)
        }

        // 5. Update personalFolderCount and unloaded folder metadata.
        val nextPersonalFolderCount: Int
        val nextUnloadedPersonal: Int
        val nextUnloadedLibrary: Int
        val nextFirstPersonal: UUID?
        val nextFirstLibrary: UUID?

        if (librarySubtreeChanged) {
            var personalCount = 0
            var unloadedPersonal = 0
            var unloadedLibrary = 0
            var firstPersonal: UUID? = null
            var firstLibrary: UUID? = null
            for (fid in nextFolders.keys) {
                val isLib = fid in nextLibrarySubtreeIds
                if (!isLib) personalCount++
                if (fid !in nextLoaded) {
                    if (isLib) {
                        unloadedLibrary++
                        if (firstLibrary == null) firstLibrary = fid
                    } else {
                        unloadedPersonal++
                        if (firstPersonal == null) firstPersonal = fid
                    }
                }
            }
            nextPersonalFolderCount = personalCount
            nextUnloadedPersonal = unloadedPersonal
            nextUnloadedLibrary = unloadedLibrary
            nextFirstPersonal = firstPersonal
            nextFirstLibrary = firstLibrary
        } else {
            var personalCount = personalFolderCount
            for (removed in actualRemoved) {
                if (removed.id !in librarySubtreeIds) personalCount--
            }
            for (added in addedFolders) {
                if (added.id !in nextLibrarySubtreeIds) personalCount++
            }
            nextPersonalFolderCount = personalCount.coerceAtLeast(0)

            var unloadedPersonal = unloadedPersonalCount
            var unloadedLibrary = unloadedLibraryCount
            val touched = HashSet<UUID>(actualRemoved.size + addedFolders.size + addedLoadedIds.size)
            for (removed in actualRemoved) {
                val _ = touched.add(removed.id)
            }
            for (added in addedFolders) {
                val _ = touched.add(added.id)
            }
            for (fid in addedLoadedIds) {
                val _ = touched.add(fid)
            }
            for (fid in touched) {
                val wasLib = fid in librarySubtreeIds
                val isLib = fid in nextLibrarySubtreeIds
                val wasUnloadedPersonal = fid in prevFolders && fid !in prevLoaded && !wasLib
                val isUnloadedPersonal = fid in nextFolders && fid !in nextLoaded && !isLib
                if (wasUnloadedPersonal != isUnloadedPersonal) {
                    unloadedPersonal += if (isUnloadedPersonal) 1 else -1
                }
                val wasUnloadedLibrary = fid in prevFolders && fid !in prevLoaded && wasLib
                val isUnloadedLibrary = fid in nextFolders && fid !in nextLoaded && isLib
                if (wasUnloadedLibrary != isUnloadedLibrary) {
                    unloadedLibrary += if (isUnloadedLibrary) 1 else -1
                }
            }
            nextUnloadedPersonal = unloadedPersonal.coerceAtLeast(0)
            nextUnloadedLibrary = unloadedLibrary.coerceAtLeast(0)
            nextFirstPersonal = resolveFirstUnloadedPersonal(
                folders = nextFolders,
                nextLoaded = nextLoaded,
                nextLibrarySubtreeIds = nextLibrarySubtreeIds,
                nextUnloadedPersonalCount = nextUnloadedPersonal,
                prevFirst = firstUnloadedPersonalFolderId,
                mayHaveEarlierUnloaded = false,
            )
            nextFirstLibrary = resolveFirstUnloadedLibrary(
                folders = nextFolders,
                nextLoaded = nextLoaded,
                nextLibrarySubtreeIds = nextLibrarySubtreeIds,
                nextUnloadedLibraryCount = nextUnloadedLibrary,
                prevFirst = firstUnloadedLibraryFolderId,
                mayHaveEarlierUnloaded = false,
            )
        }

        return InventoryFolderIndex(
            childIdsByParent = nextChildIdsByParent,
            librarySubtreeIds = nextLibrarySubtreeIds,
            personalFolderIdsByTypeDefault = nextPersonalByType,
            trashFolderId = nextTrashId,
            lostAndFoundFolderId = nextLostAndFoundId,
            favoritesFolderId = nextFavoritesId,
            trashSubtreeIds = nextTrashSubtreeIds,
            personalFolderCount = nextPersonalFolderCount,
            unloadedPersonalCount = nextUnloadedPersonal,
            unloadedLibraryCount = nextUnloadedLibrary,
            firstUnloadedPersonalFolderId = nextFirstPersonal,
            firstUnloadedLibraryFolderId = nextFirstLibrary,
        )
    }

    companion object {
        val EMPTY: InventoryFolderIndex = InventoryFolderIndex(
            childIdsByParent = emptyMap(),
            librarySubtreeIds = emptySet(),
            personalFolderIdsByTypeDefault = emptyMap(),
            trashFolderId = null,
            lostAndFoundFolderId = null,
            favoritesFolderId = null,
            trashSubtreeIds = emptySet(),
            personalFolderCount = 0,
            unloadedPersonalCount = 0,
            unloadedLibraryCount = 0,
            firstUnloadedPersonalFolderId = null,
            firstUnloadedLibraryFolderId = null,
        )

        fun fromState(
            folders: Map<UUID, InventoryFolder>,
            loaded: Set<UUID>,
            libraryRootId: UUID?,
        ): InventoryFolderIndex {
            if (folders.isEmpty()) {
                if (libraryRootId == null) return EMPTY
                return InventoryFolderIndex(
                    childIdsByParent = emptyMap(),
                    librarySubtreeIds = setOf(libraryRootId),
                    personalFolderIdsByTypeDefault = emptyMap(),
                    trashFolderId = null,
                    lostAndFoundFolderId = null,
                    favoritesFolderId = null,
                    trashSubtreeIds = emptySet(),
                    personalFolderCount = 0,
                    unloadedPersonalCount = 0,
                    unloadedLibraryCount = 0,
                    firstUnloadedPersonalFolderId = null,
                    firstUnloadedLibraryFolderId = null,
                )
            }

            val groupedChildren = HashMap<UUID, ArrayList<UUID>>()
            for (folder in folders.values) {
                val parentId = folder.parentId ?: continue
                val _ = groupedChildren.getOrPut(parentId) { ArrayList() }.add(folder.id)
            }
            for (list in groupedChildren.values) {
                if (list.size > 1) {
                    list.sortWith { a, b ->
                        val fa = folders[a]
                        val fb = folders[b]
                        when {
                            fa == null && fb == null -> a.compareTo(b)
                            fa == null -> 1
                            fb == null -> -1
                            else -> String.CASE_INSENSITIVE_ORDER.compare(fa.name, fb.name)
                        }
                    }
                }
            }

            val libraryIds = if (libraryRootId == null) {
                emptySet()
            } else {
                collectSubtreeIdsBfs(libraryRootId, groupedChildren)
            }

            val personalByType = HashMap<Int, ArrayList<UUID>>()
            var personalCount = 0
            var unloadedPersonal = 0
            var unloadedLibrary = 0
            var firstUnloadedPersonal: UUID? = null
            var firstUnloadedLibrary: UUID? = null

            for ((fid, folder) in folders) {
                val isLib = fid in libraryIds
                if (!isLib) {
                    personalCount++
                    if (folder.typeDefault >= 0) {
                        val _ = personalByType.getOrPut(folder.typeDefault) { ArrayList(1) }.add(fid)
                    }
                    if (fid !in loaded) {
                        unloadedPersonal++
                        if (firstUnloadedPersonal == null) firstUnloadedPersonal = fid
                    }
                } else if (fid !in loaded) {
                    unloadedLibrary++
                    if (firstUnloadedLibrary == null) firstUnloadedLibrary = fid
                }
            }

            val trashId = personalByType[14]?.firstOrNull()
            val lostAndFoundId = personalByType[16]?.firstOrNull()
            val favoritesId = personalByType[23]?.firstOrNull()
            val trashIds = if (trashId == null) emptySet() else collectSubtreeIdsBfs(trashId, groupedChildren)

            return InventoryFolderIndex(
                childIdsByParent = groupedChildren,
                librarySubtreeIds = libraryIds,
                personalFolderIdsByTypeDefault = personalByType,
                trashFolderId = trashId,
                lostAndFoundFolderId = lostAndFoundId,
                favoritesFolderId = favoritesId,
                trashSubtreeIds = trashIds,
                personalFolderCount = personalCount,
                unloadedPersonalCount = unloadedPersonal,
                unloadedLibraryCount = unloadedLibrary,
                firstUnloadedPersonalFolderId = firstUnloadedPersonal,
                firstUnloadedLibraryFolderId = firstUnloadedLibrary,
            )
        }

        private fun collectSubtreeIdsBfs(
            rootId: UUID,
            childIdsByParent: Map<UUID, List<UUID>>,
        ): Set<UUID> {
            val result = HashSet<UUID>()
            val queue = ArrayDeque<UUID>()
            val _ = result.add(rootId)
            queue.addLast(rootId)
            while (queue.isNotEmpty()) {
                val current = queue.removeFirst()
                val children = childIdsByParent[current] ?: continue
                for (childId in children) {
                    if (result.add(childId)) {
                        queue.addLast(childId)
                    }
                }
            }
            return result
        }

        private fun buildPersonalFoldersByTypeDefault(
            folders: Map<UUID, InventoryFolder>,
            librarySubtreeIds: Set<UUID>,
        ): Map<Int, List<UUID>> {
            if (folders.isEmpty()) return emptyMap()
            val grouped = HashMap<Int, ArrayList<UUID>>()
            for (folder in folders.values) {
                if (folder.typeDefault < 0) continue
                if (folder.id in librarySubtreeIds) continue
                val _ = grouped.getOrPut(folder.typeDefault) { ArrayList(1) }.add(folder.id)
            }
            return grouped
        }

        private fun resolveFirstUnloadedPersonal(
            folders: Map<UUID, InventoryFolder>,
            nextLoaded: Set<UUID>,
            nextLibrarySubtreeIds: Set<UUID>,
            nextUnloadedPersonalCount: Int,
            prevFirst: UUID?,
            mayHaveEarlierUnloaded: Boolean,
        ): UUID? {
            if (nextUnloadedPersonalCount <= 0) return null
            if (
                !mayHaveEarlierUnloaded &&
                prevFirst != null &&
                prevFirst in folders &&
                prevFirst !in nextLoaded &&
                prevFirst !in nextLibrarySubtreeIds
            ) {
                return prevFirst
            }
            for (fid in folders.keys) {
                if (fid !in nextLoaded && fid !in nextLibrarySubtreeIds) {
                    return fid
                }
            }
            return null
        }

        private fun resolveFirstUnloadedLibrary(
            folders: Map<UUID, InventoryFolder>,
            nextLoaded: Set<UUID>,
            nextLibrarySubtreeIds: Set<UUID>,
            nextUnloadedLibraryCount: Int,
            prevFirst: UUID?,
            mayHaveEarlierUnloaded: Boolean,
        ): UUID? {
            if (nextUnloadedLibraryCount <= 0) return null
            if (
                !mayHaveEarlierUnloaded &&
                prevFirst != null &&
                prevFirst in folders &&
                prevFirst !in nextLoaded &&
                prevFirst in nextLibrarySubtreeIds
            ) {
                return prevFirst
            }
            for (fid in folders.keys) {
                if (fid !in nextLoaded && fid in nextLibrarySubtreeIds) {
                    return fid
                }
            }
            return null
        }
    }
}

/** A writable personal landmark folder destination eligible for saving or moving landmarks. */
data class LandmarkDestinationFolder(
    val folderId: UUID,
    val name: String,
    val path: String,
    val depth: Int,
)

/** Hierarchical node representing a landmark folder (or the virtual `Other Folders` group). */
data class LandmarkFolderNode(
    val folderId: UUID?,
    val name: String,
    val path: String,
    val depth: Int,
    val isVirtualOther: Boolean = false,
    val isLoaded: Boolean = true,
    val directLandmarks: List<InventoryItem> = emptyList(),
    val subfolders: List<LandmarkFolderNode> = emptyList(),
) {
    val totalLandmarkCount: Int
        get() = directLandmarks.size + subfolders.sumOf { it.totalLandmarkCount }
}

/** Hierarchical landmark folder tree extracted from [InventoryState]. */
data class LandmarkFolderTree(
    val rootFolderId: UUID?,
    val rootLandmarks: List<InventoryItem> = emptyList(),
    val subfolders: List<LandmarkFolderNode> = emptyList(),
    val otherFoldersNode: LandmarkFolderNode? = null,
    val folderPathByItemId: Map<UUID, String> = emptyMap(),
    val destinationFolders: List<LandmarkDestinationFolder> = emptyList(),
) {
    val isEmpty: Boolean
        get() = rootLandmarks.isEmpty() && subfolders.isEmpty() && otherFoldersNode == null
}

/**
 * Scoped immutable inventory projection for Places and Teleport UI surfaces, updated only when
 * landmark items/links, landmark folders, favorite/trash system folders, favorite ordering,
 * or landmark folder loaded states change.
 */
data class PlacesInventorySnapshot(
    val landmarkTree: LandmarkFolderTree = LandmarkFolderTree(rootFolderId = null),
    val hasTrashFolder: Boolean = false,
    val favoriteTargetIds: Set<UUID> = emptySet(),
    val resolvedTargetByItemId: Map<UUID, InventoryItem> = emptyMap(),
    val canMutateByItemId: Map<UUID, Boolean> = emptyMap(),
    val toggleableFavoriteItemIds: Set<UUID> = emptySet(),
) {
    /** Return the resolved landmark target for [item], or [item] itself when direct/unresolved. */
    fun resolvedTarget(item: InventoryItem): InventoryItem = resolvedTargetByItemId[item.id] ?: item

    /** Return whether [item] (and its resolved target) resides in writable personal inventory. */
    fun canMutate(item: InventoryItem): Boolean = canMutateByItemId[item.id] ?: false

    /** Return whether [item] belongs to loaded inventory and can be pinned/unpinned in Favorites. */
    fun canToggleFavorite(item: InventoryItem): Boolean = item.parentId != ZERO_UUID && item.id in toggleableFavoriteItemIds

    companion object {
        private val ZERO_UUID = UUID(0L, 0L)
    }
}

/** Sort order for displaying inventory items. */
enum class InventorySortOrder {
    NAME_ASC,
    NEWEST_FIRST,
}

/**
 * Pre-parsed inventory search query reused across all candidate items in a single search pass.
 *
 * Precomputes whether [trimmed] can possibly match a canonical 36-character UUID substring
 * (`8-4-4-4-12` ASCII hex digits with hyphens at positions 8, 13, 18, and 23) and matches UUID
 * bits directly against [UUID.mostSignificantBits] and [UUID.leastSignificantBits] with zero
 * string allocations.
 */
class PreparedInventoryQuery private constructor(
    val trimmed: String,
    private val validUuidStartMask: Long,
) {
    val isEmpty: Boolean
        get() = trimmed.isEmpty()

    val isNotEmpty: Boolean
        get() = trimmed.isNotEmpty()

    val canMatchUuid: Boolean
        get() = validUuidStartMask != 0L

    /**
     * Returns true when the canonical lowercase string form of [uuid] would contain [trimmed]
     * case-insensitively, comparing directly against [UUID.mostSignificantBits] and
     * [UUID.leastSignificantBits] without allocating a string.
     */
    fun matchesUuid(uuid: UUID): Boolean {
        var mask = validUuidStartMask
        if (mask == 0L) return false
        val msb = uuid.mostSignificantBits
        val lsb = uuid.leastSignificantBits
        val len = trimmed.length
        while (mask != 0L) {
            val start = mask.countTrailingZeroBits()
            mask = mask and (mask - 1L)
            var matched = true
            for (i in 0 until len) {
                val shift = UUID_POS_SHIFTS[start + i]
                if (shift < 0) continue
                val expectedNibble = hexNibble(trimmed[i])
                val actualNibble =
                    if (shift < 64) {
                        ((msb ushr shift) and 0xFL).toInt()
                    } else {
                        ((lsb ushr (shift - 64)) and 0xFL).toInt()
                    }
                if (actualNibble != expectedNibble) {
                    matched = false
                    break
                }
            }
            if (matched) return true
        }
        return false
    }

    override fun equals(other: Any?): Boolean = this === other || (other is PreparedInventoryQuery && trimmed == other.trimmed)

    override fun hashCode(): Int = trimmed.hashCode()

    override fun toString(): String = "PreparedInventoryQuery(trimmed=$trimmed, canMatchUuid=$canMatchUuid)"

    companion object {
        private const val CANONICAL_UUID_LENGTH = 36

        /**
         * Maps each canonical UUID character position `0..35` to:
         * - `-1` for canonical hyphen positions (`8, 13, 18, 23`)
         * - `0..60` for the right-shift into `UUID.mostSignificantBits`
         * - `64..124` for `64 + right-shift` into `UUID.leastSignificantBits`
         */
        private val UUID_POS_SHIFTS = IntArray(CANONICAL_UUID_LENGTH) { pos ->
            when (pos) {
                in 0..7 -> (15 - pos) * 4
                8 -> -1
                in 9..12 -> (16 - pos) * 4
                13 -> -1
                in 14..17 -> (17 - pos) * 4
                18 -> -1
                in 19..22 -> 64 + (34 - pos) * 4
                23 -> -1
                else -> 64 + (35 - pos) * 4
            }
        }

        private fun hexNibble(c: Char): Int = when (c) {
            in '0'..'9' -> c.code - '0'.code
            in 'a'..'f' -> c.code - 'a'.code + 10
            in 'A'..'F' -> c.code - 'A'.code + 10
            else -> -1
        }

        /** Pre-parses [rawQuery] by trimming whitespace and computing valid canonical UUID alignments. */
        fun from(rawQuery: String): PreparedInventoryQuery {
            val trimmed = rawQuery.trim()
            val len = trimmed.length
            if (len == 0 || len > CANONICAL_UUID_LENGTH) {
                return PreparedInventoryQuery(trimmed, 0L)
            }
            for (i in 0 until len) {
                val c = trimmed[i]
                if (c != '-' && hexNibble(c) < 0) {
                    return PreparedInventoryQuery(trimmed, 0L)
                }
            }
            var mask = 0L
            val maxStart = CANONICAL_UUID_LENGTH - len
            for (start in 0..maxStart) {
                var aligns = true
                for (i in 0 until len) {
                    val isQueryHyphen = trimmed[i] == '-'
                    val isUuidHyphen = UUID_POS_SHIFTS[start + i] < 0
                    if (isQueryHyphen != isUuidHyphen) {
                        aligns = false
                        break
                    }
                }
                if (aligns) {
                    mask = mask or (1L shl start)
                }
            }
            return PreparedInventoryQuery(trimmed, mask)
        }
    }
}

/** Aggregated result of a bulk inventory mutation (move, trash, wear/add, detach, share). */
data class BulkInventoryResult(
    val succeeded: Int,
    val failed: Int,
    val failedIds: Set<UUID> = emptySet(),
    val errors: List<String> = emptyList(),
    val outfitFailures: List<OutfitActionResult> = emptyList(),
) {
    val total: Int get() = succeeded + failed
    val allSucceeded: Boolean get() = failed == 0 && succeeded > 0
    val hasFailures: Boolean get() = failed > 0
}

/** Input item for a batched inventory copy into a single target folder. */
data class InventoryCopyBatchRequest(
    val itemId: UUID,
    val newName: String = "",
)

/** Per-item outcome of a batched inventory copy operation. */
data class InventoryCopyBatchOutcome(
    val sourceItemId: UUID,
    val copiedItemId: UUID? = null,
    val error: Exception? = null,
) {
    val succeeded: Boolean get() = copiedItemId != null && error == null
}

/** Aggregated result of a batched inventory copy operation. */
data class InventoryCopyBatchResult(
    val outcomes: List<InventoryCopyBatchOutcome>,
) {
    val succeededCount: Int get() = outcomes.count { it.succeeded }
    val failedCount: Int get() = outcomes.count { !it.succeeded }
}

/** Input item for a batched inventory link creation into a single target folder. */
data class InventoryLinkBatchRequest(
    val targetId: UUID,
    val invType: Int,
    val name: String,
    val description: String = "",
    val assetType: Int = 24,
)

/** Per-item outcome of a batched inventory link creation operation. */
data class InventoryLinkBatchOutcome(
    val request: InventoryLinkBatchRequest,
    val linkId: UUID? = null,
    val error: Exception? = null,
) {
    val succeeded: Boolean get() = linkId != null && error == null
}

/** Aggregated result of a batched inventory link creation operation. */
data class InventoryLinkBatchResult(
    val outcomes: List<InventoryLinkBatchOutcome>,
) {
    val succeededCount: Int get() = outcomes.count { it.succeeded }
    val failedCount: Int get() = outcomes.count { !it.succeeded }
}

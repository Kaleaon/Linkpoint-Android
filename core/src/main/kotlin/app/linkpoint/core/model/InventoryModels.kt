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
    val succeededIds: Set<UUID> = emptySet(),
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

/** Recipient target for a gift bundle delivery. */
data class GiftBundleRecipient(
    val agentId: UUID,
    val displayName: String = "",
)

/** Request to assemble and deliver a named gift bundle folder to one or more recipients. */
data class GiftBundleDeliveryRequest(
    val folderName: String,
    val folderIds: List<UUID> = emptyList(),
    val itemIds: List<UUID> = emptyList(),
    val recipients: List<GiftBundleRecipient>,
    val notecardTitle: String? = null,
    val notecardBody: String? = null,
    val keepLocalCopy: Boolean = false,
    val stagingParentFolderId: UUID? = null,
)

/** Execution phase of a gift bundle assembly and batch delivery operation. */
enum class GiftBundleDeliveryPhase {
    ASSEMBLING,
    DELIVERING,
    CLEANING_UP,
}

/** Live progress snapshot for gift bundle assembly and batch delivery. */
data class GiftBundleDeliveryProgress(
    val phase: GiftBundleDeliveryPhase,
    val completedRecipients: Int,
    val totalRecipients: Int,
    val currentRecipientName: String = "",
)

/** Per-recipient outcome of a gift bundle delivery. */
data class GiftBundleRecipientOutcome(
    val recipientId: UUID,
    val recipientName: String,
    val succeeded: Boolean,
    val offerSessionId: UUID? = null,
    val error: String? = null,
)

/** Final disposition of the temporary staging folder created during gift bundle delivery. */
enum class GiftBundleStagingFolderDisposition {
    /** Staging folder was moved to Trash over the simulator UDP circuit after delivery. */
    MOVED_TO_TRASH,

    /** Staging folder was kept in inventory because the user enabled `keepLocalCopy`. */
    RETAINED_LOCAL_COPY,

    /** Staging folder was kept in inventory to protect no-copy items during simulator delivery. */
    RETAINED_NO_COPY_PROTECTION,

    /** Staging folder was kept in inventory because the grid has no Trash folder. */
    RETAINED_NO_TRASH,

    /** Staging folder was kept in inventory because assembly, delivery, or cleanup failed. */
    RETAINED_ON_FAILURE,
}

/** Aggregated result of a gift bundle assembly and multi-recipient delivery. */
data class GiftBundleDeliveryResult(
    val stagingFolderId: UUID? = null,
    val stagingFolderCleanedUp: Boolean = false,
    val stagingFolderDisposition: GiftBundleStagingFolderDisposition =
        if (stagingFolderCleanedUp) {
            GiftBundleStagingFolderDisposition.MOVED_TO_TRASH
        } else {
            GiftBundleStagingFolderDisposition.RETAINED_ON_FAILURE
        },
    val outcomes: List<GiftBundleRecipientOutcome> = emptyList(),
    val assemblyError: String? = null,
    val cleanupError: String? = null,
) {
    val succeededCount: Int get() = outcomes.count { it.succeeded }
    val failedCount: Int get() = outcomes.count { !it.succeeded }
    val totalRecipients: Int get() = outcomes.size
    val allSucceeded: Boolean get() = assemblyError == null && outcomes.isNotEmpty() && failedCount == 0
    val hasFailures: Boolean get() = assemblyError != null || failedCount > 0
    val succeededRecipientIds: Set<UUID>
        get() = outcomes.asSequence().filter { it.succeeded }.map { it.recipientId }.toSet()
    val failedRecipientIds: Set<UUID>
        get() = outcomes.asSequence().filterNot { it.succeeded }.map { it.recipientId }.toSet()
    val errors: List<String>
        get() = buildList {
            assemblyError?.let { add(it) }
            outcomes.forEach { outcome ->
                if (!outcome.succeeded && !outcome.error.isNullOrBlank()) {
                    val label = outcome.recipientName.ifBlank { outcome.recipientId.toString().take(8) }
                    add("$label: ${outcome.error}")
                }
            }
            cleanupError?.let { add(it) }
        }

    fun toBulkInventoryResult(): BulkInventoryResult = BulkInventoryResult(
        succeeded = succeededCount,
        failed = if (assemblyError != null && outcomes.isEmpty()) 1 else failedCount,
        failedIds = failedRecipientIds,
        succeededIds = succeededRecipientIds,
        errors = errors,
    )
}

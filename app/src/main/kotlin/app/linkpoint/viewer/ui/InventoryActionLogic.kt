package app.linkpoint.viewer.ui

import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventorySortOrder
import app.linkpoint.core.model.InventoryState
import java.util.UUID

sealed interface InventoryTarget {
    val id: UUID
    val name: String

    data class Folder(val folder: InventoryFolder) : InventoryTarget {
        override val id: UUID get() = folder.id
        override val name: String get() = folder.name
    }

    data class Item(val item: InventoryItem) : InventoryTarget {
        override val id: UUID get() = item.id
        override val name: String get() = item.name
    }
}

enum class InventoryPrimaryTapDecision {
    OPEN_LANDMARK_TELEPORT_CONFIRM,
    OPEN_NOTECARD_READER,
    OPEN_TEXTURE_PREVIEW,
    OPEN_LINKED_FOLDER,
    OPEN_SCRIPT_EDITOR,
    OPEN_ACTION_SHEET,
}

enum class InventoryViewMode(val label: String) {
    ALL("All"),
    RECENT("Recent"),
}

enum class RecentTimeWindow(
    val label: String,
    val durationSeconds: Long?,
) {
    SINCE_LOGIN("Since login", null),
    LAST_24H("24h", 86_400L),
    LAST_7D("7d", 7L * 86_400L),
    LAST_30D("30d", 30L * 86_400L),
    ;

    fun cutoffEpochSec(nowEpochSec: Long, loginEpochSec: Long?): Int {
        val raw = when (val dur = durationSeconds) {
            null -> loginEpochSec ?: 0L
            else -> (nowEpochSec - dur).coerceAtLeast(0L)
        }
        return raw.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
    }
}

data class AssetTypeFilterChip(
    val label: String,
    val assetType: Int,
)

enum class InventoryAssetFilter(
    val label: String,
    val assetTypes: Set<Int>,
) {
    CLOTHING("Clothing", setOf(InventoryActionLogic.ASSET_CLOTHING, InventoryActionLogic.ASSET_BODY_PART)),
    OBJECTS("Objects", setOf(InventoryActionLogic.ASSET_OBJECT, InventoryActionLogic.ASSET_MESH)),
    LANDMARKS("Landmarks", setOf(InventoryActionLogic.ASSET_LANDMARK)),
    NOTECARDS("Notecards", setOf(InventoryActionLogic.ASSET_NOTECARD)),
    TEXTURES("Textures", setOf(InventoryActionLogic.ASSET_TEXTURE)),
}
data class InventoryActionCapabilities(
    val isProtectedSystemFolder: Boolean,
    val isTrashRootFolder: Boolean,
    val canCreateSubfolder: Boolean,
    val canRename: Boolean,
    val canMove: Boolean,
    val canCopy: Boolean,
    val canGive: Boolean,
    val isNoCopy: Boolean,
    val canCreateLink: Boolean,
    val canRestoreFromTrash: Boolean,
    val canMoveToTrash: Boolean,
    val canDeletePermanentlyWithConfirm: Boolean,
    val canEmptyTrashWithConfirm: Boolean,
)

data class InventoryVisibleEntries(
    val isGlobalSearch: Boolean,
    val folders: List<InventoryFolder>,
    val items: List<InventoryItem>,
    val isRecentView: Boolean = false,
    val unloadedFolderCount: Int = 0,
)

/**
 * Pure, testable UI rules for `InventoryScreen` search, recent/type filters, primary item taps,
 * and long-press organization actions.
 */
object InventoryActionLogic {

    const val ASSET_TEXTURE = 0
    const val ASSET_SOUND = 1
    const val ASSET_LANDMARK = 3
    const val ASSET_CLOTHING = 5
    const val ASSET_OBJECT = 6
    const val ASSET_NOTECARD = 7
    const val ASSET_SCRIPT = 10
    const val ASSET_BODY_PART = 13
    const val ASSET_ANIMATION = 20
    const val ASSET_GESTURE = 21
    const val ASSET_LINK = 24
    const val ASSET_LINK_FOLDER = 25
    const val ASSET_MESH = 49
    const val ASSET_SETTINGS = 56
    const val ASSET_MATERIAL = 57

    val ASSET_TYPE_FILTER_CHIPS: List<AssetTypeFilterChip> = listOf(
        AssetTypeFilterChip("Clothing", ASSET_CLOTHING),
        AssetTypeFilterChip("Object", ASSET_OBJECT),
        AssetTypeFilterChip("Landmark", ASSET_LANDMARK),
        AssetTypeFilterChip("Notecard", ASSET_NOTECARD),
        AssetTypeFilterChip("Texture", ASSET_TEXTURE),
        AssetTypeFilterChip("Animation", ASSET_ANIMATION),
        AssetTypeFilterChip("Gesture", ASSET_GESTURE),
        AssetTypeFilterChip("Script", ASSET_SCRIPT),
        AssetTypeFilterChip("Sound", ASSET_SOUND),
    )

    fun assetTypeLabel(type: Int): String = when (type) {
        ASSET_TEXTURE -> "Texture"
        ASSET_SOUND -> "Sound"
        2 -> "Calling card"
        ASSET_LANDMARK -> "Landmark"
        ASSET_CLOTHING -> "Clothing"
        ASSET_OBJECT -> "Object"
        ASSET_NOTECARD -> "Notecard"
        ASSET_SCRIPT -> "Script"
        ASSET_BODY_PART -> "Body part"
        ASSET_ANIMATION -> "Animation"
        ASSET_GESTURE -> "Gesture"
        ASSET_LINK -> "Link"
        ASSET_LINK_FOLDER -> "Folder link"
        ASSET_MESH -> "Mesh"
        ASSET_SETTINGS -> "Settings"
        ASSET_MATERIAL -> "Material"
        else -> "Item ($type)"
    }

    /** Human-readable asset type label that unwraps `AT_LINK` items when possible. */
    fun assetTypeLabel(state: InventoryState, item: InventoryItem): String {
        val resolved = state.resolveItem(item)
        return if (item.assetType == ASSET_LINK) {
            val eff = state.effectiveAssetType(item)
            if (eff == ASSET_LINK) "Link" else "${assetTypeLabel(eff)} link"
        } else {
            assetTypeLabel(resolved.assetType)
        }
    }

    /** Returns true when [item] (or its resolved `AT_LINK` target) can be worn or attached. */
    fun isWearableOrAttachable(state: InventoryState, item: InventoryItem): Boolean {
        val eff = state.effectiveAssetType(item)
        return eff == ASSET_CLOTHING || eff == ASSET_BODY_PART || eff == ASSET_OBJECT || eff == ASSET_MESH
    }

    /**
     * Compact relative age label for a positive Unix-epoch [creationDateSec] (e.g. `"2h ago"`),
     * or `null` when unknown (`<= 0`).
     */
    fun formatRelativeAge(creationDateSec: Int, nowEpochSec: Long): String? {
        if (creationDateSec <= 0) return null
        val diff = (nowEpochSec - creationDateSec.toLong()).coerceAtLeast(0L)
        return when {
            diff < 60L -> "Just now"
            diff < 3_600L -> "${diff / 60L}m ago"
            diff < 86_400L -> "${diff / 3_600L}h ago"
            diff < 30L * 86_400L -> "${diff / 86_400L}d ago"
            else -> "${diff / (30L * 86_400L)}mo ago"
        }
    }

    /**
     * Validates full parent ancestry for [path] starting from [InventoryState.rootId].
     * - Returns [path] unchanged when every segment exists and its `parentId` matches the prior segment.
     * - If an ancestor or leaf folder was moved, follows the deepest existing folder reachable from `rootId`.
     * - If folders were deleted or orphaned, truncates safely to the deepest valid ancestor (or empty list).
     */
    fun reconcileNavigationPath(state: InventoryState, path: List<UUID>): List<UUID> {
        val rootId = state.rootId ?: return emptyList()
        if (path.isEmpty()) return emptyList()

        fun isValidChain(chain: List<UUID>): Boolean {
            var expectedParent = rootId
            val visited = HashSet<UUID>(chain.size)
            for (folderId in chain) {
                if (!visited.add(folderId)) return false
                val folder = state.folders[folderId] ?: return false
                if (folder.parentId != expectedParent) return false
                expectedParent = folderId
            }
            return true
        }

        if (isValidChain(path)) return path

        for (i in path.lastIndex downTo 0) {
            val folderId = path[i]
            if (folderId !in state.folders) continue
            val candidate = state.navigationPathTo(folderId)
            if (candidate.isNotEmpty() && isValidChain(candidate)) {
                return candidate
            }
        }
        return emptyList()
    }

    /**
     * Resolves visible folders and items:
     * - When [viewMode] is [InventoryViewMode.RECENT], shows loaded non-trashed items matching
     *   [minCreationDateSec], [selectedAssetTypes] (or [assetFilter]), and optional [query], sorted by [sortOrder].
     * - When [viewMode] is [InventoryViewMode.ALL] and [query] is blank, shows the direct children
     *   (unless type filters are active) and filtered/sorted items of [currentFolderId].
     * - When [viewMode] is [InventoryViewMode.ALL] and [query] is non-blank, searches across ALL
     *   loaded folders (unless type filters are active) and items in [state], excluding Trash by
     *   default unless [includeTrash] is true.
     */
    fun resolveVisibleEntries(
        state: InventoryState,
        currentFolderId: UUID,
        query: String,
        viewMode: InventoryViewMode = InventoryViewMode.ALL,
        selectedAssetTypes: Set<Int> = emptySet(),
        minCreationDateSec: Int = 0,
        sortOrder: InventorySortOrder = InventorySortOrder.NAME_ASC,
        assetFilter: InventoryAssetFilter? = null,
        includeTrash: Boolean = false,
    ): InventoryVisibleEntries {
        val trimmed = query.trim()
        val unloadedCount = state.unloadedFolderCount
        val effectiveAssetTypes = if (selectedAssetTypes.isNotEmpty()) {
            selectedAssetTypes
        } else {
            assetFilter?.assetTypes.orEmpty()
        }
        if (viewMode == InventoryViewMode.RECENT) {
            return InventoryVisibleEntries(
                isGlobalSearch = false,
                folders = emptyList(),
                items = state.recentItems(
                    minCreationDateSec = minCreationDateSec,
                    assetTypes = effectiveAssetTypes,
                    query = trimmed,
                    sortOrder = sortOrder,
                ),
                isRecentView = true,
                unloadedFolderCount = unloadedCount,
            )
        }
        return if (trimmed.isEmpty()) {
            InventoryVisibleEntries(
                isGlobalSearch = false,
                folders = if (effectiveAssetTypes.isEmpty()) state.children(currentFolderId) else emptyList(),
                items = state.filterAndSortItems(
                    source = state.items[currentFolderId].orEmpty(),
                    assetTypes = effectiveAssetTypes,
                    sortOrder = sortOrder,
                ),
                isRecentView = false,
                unloadedFolderCount = unloadedCount,
            )
        } else {
            InventoryVisibleEntries(
                isGlobalSearch = true,
                folders = if (effectiveAssetTypes.isEmpty()) {
                    state.searchFolders(trimmed, includeTrash = includeTrash)
                } else {
                    emptyList()
                },
                items = state.searchItems(
                    query = trimmed,
                    assetTypes = effectiveAssetTypes.ifEmpty { null },
                    includeTrash = includeTrash,
                    sortOrder = sortOrder,
                ),
                isRecentView = false,
                unloadedFolderCount = unloadedCount,
            )
        }
    }

    /** Primary single-tap behavior on an [InventoryItem]. */
    fun primaryTapDecision(item: InventoryItem): InventoryPrimaryTapDecision =
        primaryTapDecisionForType(item.assetType)

    /** Primary single-tap behavior on an [InventoryItem], following loaded `AT_LINK` and `AT_LINK_FOLDER` targets. */
    fun primaryTapDecision(state: InventoryState, item: InventoryItem): InventoryPrimaryTapDecision {
        if (state.resolveLinkedFolderId(item) != null) {
            return InventoryPrimaryTapDecision.OPEN_LINKED_FOLDER
        }
        return primaryTapDecisionForType(state.resolveItem(item).assetType)
    }

    private fun primaryTapDecisionForType(assetType: Int): InventoryPrimaryTapDecision = when (assetType) {
        ASSET_LANDMARK -> InventoryPrimaryTapDecision.OPEN_LANDMARK_TELEPORT_CONFIRM
        ASSET_NOTECARD -> InventoryPrimaryTapDecision.OPEN_NOTECARD_READER
        ASSET_TEXTURE -> InventoryPrimaryTapDecision.OPEN_TEXTURE_PREVIEW
        ASSET_SCRIPT -> InventoryPrimaryTapDecision.OPEN_SCRIPT_EDITOR
        else -> InventoryPrimaryTapDecision.OPEN_ACTION_SHEET
    }

    /**
     * Computes which organization actions are permitted for [target]:
     * - Protected system folders (`typeDefault != -1 && typeDefault != 47`, or `rootId`) can NEVER be renamed, moved, or deleted.
     * - Deleting user folders or items moves them to Trash first when Trash exists and they are not
     *   already in Trash; permanent deletion is only offered (with confirmation) once in Trash or
     *   when the grid has no Trash folder.
     * - Giving an item to another resident requires transfer permission (`PERM_TRANSFER = 0x2000L`),
     *   excludes links, and excludes items in Trash.
     */
    fun capabilitiesFor(state: InventoryState, target: InventoryTarget): InventoryActionCapabilities {
        val trashId = state.trashFolderId()
        return when (target) {
            is InventoryTarget.Folder -> {
                val folder = target.folder
                val protected = state.isProtectedFolder(folder.id)
                val isTrashRoot = folder.typeDefault == 14 || (trashId != null && folder.id == trashId)
                val inTrash = state.isFolderInTrash(folder.id)
                val inTrashSubtree = isTrashRoot || inTrash
                InventoryActionCapabilities(
                    isProtectedSystemFolder = protected,
                    isTrashRootFolder = isTrashRoot,
                    canCreateSubfolder = !inTrashSubtree,
                    canRename = !protected,
                    canMove = !protected,
                    canCopy = false,
                    canGive = false,
                    isNoCopy = false,
                    canCreateLink = false,
                    canRestoreFromTrash = !protected && inTrash,
                    canMoveToTrash = !protected && trashId != null && !inTrash && !isTrashRoot,
                    canDeletePermanentlyWithConfirm = !protected && (inTrash || trashId == null),
                    canEmptyTrashWithConfirm = isTrashRoot,
                )
            }
            is InventoryTarget.Item -> {
                val item = target.item
                val inTrash = state.isItemInTrash(item)
                InventoryActionCapabilities(
                    isProtectedSystemFolder = false,
                    isTrashRootFolder = false,
                    canCreateSubfolder = trashId == null || !state.isInSubtree(item.parentId, trashId),
                    canRename = true,
                    canMove = true,
                    canCopy = !inTrash && !item.isLink,
                    canGive = !inTrash && !item.isLink && item.canTransfer,
                    isNoCopy = !item.canCopy,
                    canCreateLink = !inTrash && !item.isLink,
                    canRestoreFromTrash = inTrash,
                    canMoveToTrash = trashId != null && !inTrash,
                    canDeletePermanentlyWithConfirm = inTrash || trashId == null,
                    canEmptyTrashWithConfirm = false,
                )
            }
        }
    }
}

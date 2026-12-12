package app.linkpoint.viewer.ui

import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventorySortOrder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import java.util.UUID

sealed interface InventoryTarget {
    val id: UUID
    val name: String

    data class Folder(
        val folder: InventoryFolder,
    ) : InventoryTarget {
        override val id: UUID get() = folder.id
        override val name: String get() = folder.name
    }

    data class Item(
        val item: InventoryItem,
    ) : InventoryTarget {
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

enum class InventoryTab {
    ALL,
    RECENT,
    WORN,
    INBOX,
}
enum class InventoryAssetFilter(
    val label: String,
    val assetTypes: Set<Int>,
) {
    ALL("All", emptySet()),
    CLOTHING("Clothing", setOf(InventoryActionLogic.ASSET_CLOTHING, InventoryActionLogic.ASSET_BODY_PART)),
    OBJECTS("Objects", setOf(InventoryActionLogic.ASSET_OBJECT, InventoryActionLogic.ASSET_MESH)),
    LANDMARKS("Landmarks", setOf(InventoryActionLogic.ASSET_LANDMARK)),
    NOTECARDS("Notecards", setOf(InventoryActionLogic.ASSET_NOTECARD)),
    TEXTURES("Textures", setOf(InventoryActionLogic.ASSET_TEXTURE)),
    ANIMATIONS("Animations", setOf(InventoryActionLogic.ASSET_ANIMATION, InventoryActionLogic.ASSET_GESTURE)),
}

enum class InventoryPermissionFilter {
    TRANSFERABLE,
    COPYABLE,
    MODIFIABLE,
}

data class InventoryFilterState(
    val tab: InventoryTab = InventoryTab.ALL,
    val assetFilter: InventoryAssetFilter = InventoryAssetFilter.ALL,
    val permissionFilters: Set<InventoryPermissionFilter> = emptySet(),
    val includeTrash: Boolean = false,
) {
    val hasActiveItemFilter: Boolean
        get() = assetFilter != InventoryAssetFilter.ALL || permissionFilters.isNotEmpty()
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
    val canShare: Boolean = false,
    val requiresNoCopyTransferConfirm: Boolean = false,
    val canViewProperties: Boolean = false,
)

data class InventoryVisibleEntries(
    val isGlobalSearch: Boolean,
    val folders: List<InventoryFolder>,
    val items: List<InventoryItem>,
    val isRecentView: Boolean = false,
    val unloadedFolderCount: Int = 0,
)

/**
 * Pure, testable UI rules for `InventoryScreen` search, tabs, recent/type/permission filter chips,
 * primary item taps, sharing/giving guards, and long-press organization actions.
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
    const val ATTACHMENT_ADD_FLAG = 0x80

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
    fun assetTypeLabel(
        state: InventoryState,
        item: InventoryItem,
    ): String {
        val resolved = state.resolveItem(item)
        return if (item.assetType == ASSET_LINK) {
            val eff = state.effectiveAssetType(item)
            if (eff == ASSET_LINK) "Link" else "${assetTypeLabel(eff)} link"
        } else {
            assetTypeLabel(resolved.assetType)
        }
    }

    /** Returns true when [item] (or its resolved `AT_LINK` target) is a clothing or body-part wearable. */
    fun isWearable(state: InventoryState, item: InventoryItem): Boolean {
        val eff = state.effectiveAssetType(item)
        return eff == ASSET_CLOTHING || eff == ASSET_BODY_PART
    }

    /** Returns true when [item] (or its resolved `AT_LINK` target) is an attachable object or mesh. */
    fun isAttachableObject(state: InventoryState, item: InventoryItem): Boolean {
        val eff = state.effectiveAssetType(item)
        return eff == ASSET_OBJECT || eff == ASSET_MESH
    }

    /** Returns true when [item] (or its resolved `AT_LINK` target) can be worn or attached. */
    fun isWearableOrAttachable(state: InventoryState, item: InventoryItem): Boolean =
        isWearable(state, item) || isAttachableObject(state, item)

    /** Resolves an active [WornWearable] matching [item] or its `AT_LINK` target UUID. */
    fun findWornWearable(
        state: InventoryState,
        item: InventoryItem,
        wornWearables: Map<WearableType, List<WornWearable>>,
    ): WornWearable? {
        val targetId = state.linkTargetId(item)
        return wornWearables.values.asSequence().flatten().firstOrNull { it.itemId == targetId || it.itemId == item.id }
    }

    /** Encodes an SL attachment point ID with the `0x80` Add flag when [add] is true. */
    fun encodeAttachmentPoint(attachmentPt: Int, add: Boolean): Int {
        val basePoint = attachmentPt and 0x7F
        return if (add) basePoint or ATTACHMENT_ADD_FLAG else basePoint
    }

    /** Formats a typed [OutfitActionResult] into a clear user-facing status message. */
    fun formatOutfitActionResult(
        result: OutfitActionResult,
        successMessage: (OutfitActionResult.Success) -> String,
    ): String = when (result) {
        is OutfitActionResult.Success -> successMessage(result)
        OutfitActionResult.NotConnected -> "Not connected to Second Life. Connect first to make outfit changes."
        is OutfitActionResult.BlockedByRlva -> result.reason?.takeIf { it.isNotBlank() }
            ?: "Action is restricted by RLVa."
        is OutfitActionResult.MandatoryBodyPart -> {
            val label = result.wearableType?.label ?: "body part"
            "Cannot remove required $label without a replacement."
        }
        is OutfitActionResult.UnsupportedItem -> result.detail?.takeIf { it.isNotBlank() }
            ?: "This item type cannot be worn, attached, or rezzed."
        is OutfitActionResult.NotWorn -> result.detail?.takeIf { it.isNotBlank() }
            ?: "Item is not currently worn."
        is OutfitActionResult.Failed -> result.reason.ifBlank { "Outfit action failed." }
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
     * Gate notecard saving:
     * - New notecards require a non-blank title.
     * - Existing notecards require actual edits (`body != initialBody`).
     * - Disabled while a save is already in progress.
     */
    fun canSaveNotecard(
        isCreate: Boolean,
        title: String,
        body: String,
        initialBody: String,
        saving: Boolean,
    ): Boolean = !saving && if (isCreate) title.isNotBlank() else body != initialBody

    /** Formats a Second Life permission bitmask as `Copy · Modify · Transfer` / `No ...`. */
    fun permissionMaskSummary(mask: Long): String {
        val copy = if ((mask and InventoryItem.PERM_COPY) != 0L) "Copy" else "No Copy"
        val modify = if ((mask and InventoryItem.PERM_MODIFY) != 0L) "Modify" else "No Modify"
        val transfer = if ((mask and InventoryItem.PERM_TRANSFER) != 0L) "Transfer" else "No Transfer"
        return "$copy · $modify · $transfer"
    }

    /** Human-readable current-owner permission summary for an [InventoryItem]. */
    fun permissionSummary(item: InventoryItem): String = permissionMaskSummary(item.ownerMask)

    /** True when [item] can be offered to another resident via `Give to Resident`. */
    fun canGiveItem(item: InventoryItem): Boolean = !item.isLink && item.canTransfer

    /** True when [item] (or its link target) is tracked as currently attached or linked in Current Outfit. */
    fun isItemAttached(
        item: InventoryItem,
        state: InventoryState,
        wornAttachmentIds: Set<UUID>,
    ): Boolean {
        val targetId = state.linkTargetId(item)
        if (item.id in wornAttachmentIds || targetId in wornAttachmentIds) return true
        val cofId = state.folders.values.firstOrNull { it.typeDefault == 46 }?.id ?: return false
        return state.items[cofId].orEmpty().any { cofItem ->
            cofItem.id == item.id ||
                cofItem.id == targetId ||
                (cofItem.assetType == ASSET_LINK && (cofItem.assetId == item.id || cofItem.assetId == targetId))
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

    /** Returns true when [item] matches [query], [filter.assetFilter], and [filter.permissionFilters]. */
    fun matchesFilters(
        state: InventoryState,
        item: InventoryItem,
        query: String,
        filter: InventoryFilterState,
    ): Boolean {
        val resolved = state.resolveItem(item)
        val trimmed = query.trim()
        if (trimmed.isNotEmpty()) {
            val hitName =
                item.name.contains(trimmed, ignoreCase = true) ||
                    resolved.name.contains(trimmed, ignoreCase = true)
            val hitDesc =
                item.description.contains(trimmed, ignoreCase = true) ||
                    resolved.description.contains(trimmed, ignoreCase = true)
            if (!hitName && !hitDesc) return false
        }
        val effType = state.effectiveAssetType(item)
        val typeMatches =
            when (filter.assetFilter) {
                InventoryAssetFilter.ALL -> true
                InventoryAssetFilter.CLOTHING -> effType == ASSET_CLOTHING || effType == ASSET_BODY_PART
                InventoryAssetFilter.OBJECTS -> effType == ASSET_OBJECT || effType == ASSET_MESH
                InventoryAssetFilter.LANDMARKS -> effType == ASSET_LANDMARK
                InventoryAssetFilter.NOTECARDS -> effType == ASSET_NOTECARD
                InventoryAssetFilter.TEXTURES -> effType == ASSET_TEXTURE
                InventoryAssetFilter.ANIMATIONS -> effType == ASSET_ANIMATION || effType == ASSET_GESTURE
            }
        if (!typeMatches) return false
        for (perm in filter.permissionFilters) {
            val ok =
                when (perm) {
                    InventoryPermissionFilter.TRANSFERABLE -> resolved.canOwnerTransfer
                    InventoryPermissionFilter.COPYABLE -> resolved.canOwnerCopy
                    InventoryPermissionFilter.MODIFIABLE -> resolved.canOwnerModify
                }
            if (!ok) return false
        }
        return true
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

    /**
     * Resolves visible folders and items for the active [InventoryTab], search [query], and
     * asset-type / permission [filter] chips, aligned with Official Viewer `llinventoryfilter.cpp`.
     */
    fun resolveVisibleEntries(
        state: InventoryState,
        currentFolderId: UUID,
        query: String,
        filter: InventoryFilterState,
        wornWearables: Map<WearableType, List<WornWearable>> = emptyMap(),
        selectedAssetTypes: Set<Int> = emptySet(),
        minCreationDateSec: Int = 0,
        sortOrder: InventorySortOrder? = null,
    ): InventoryVisibleEntries {
        val trimmed = query.trim()
        val unloadedCount = state.unloadedFolderCount
        val hasExtraTypeFilter = selectedAssetTypes.isNotEmpty()
        val hasAnyItemFilter = filter.hasActiveItemFilter || hasExtraTypeFilter

        fun matchesExtraTypes(item: InventoryItem): Boolean =
            selectedAssetTypes.isEmpty() || state.effectiveAssetType(item) in selectedAssetTypes

        fun List<InventoryItem>.sortedByOrder(defaultOrder: InventorySortOrder): List<InventoryItem> =
            when (sortOrder ?: defaultOrder) {
                InventorySortOrder.NAME_ASC -> sortedBy { it.name.lowercase() }
                InventorySortOrder.NEWEST_FIRST -> sortedWith(
                    compareByDescending<InventoryItem> { it.creationDate }
                        .thenBy { it.name.lowercase() },
                )
            }

        return when (filter.tab) {
            InventoryTab.ALL -> {
                if (trimmed.isEmpty() && !hasAnyItemFilter) {
                    InventoryVisibleEntries(
                        isGlobalSearch = false,
                        folders = state.children(currentFolderId),
                        items = state.items[currentFolderId].orEmpty().sortedByOrder(InventorySortOrder.NAME_ASC),
                        isRecentView = false,
                        unloadedFolderCount = unloadedCount,
                    )
                } else {
                    val matchedFolders =
                        if (trimmed.isNotEmpty() && !hasAnyItemFilter) {
                            state.searchFolders(trimmed, includeTrash = filter.includeTrash)
                        } else {
                            emptyList()
                        }
                    val sourceItems =
                        if (trimmed.isNotEmpty()) {
                            state.searchItems(
                                query = trimmed,
                                assetTypes = filter.assetFilter.assetTypes.ifEmpty { null },
                                includeTrash = filter.includeTrash,
                            )
                        } else {
                            state.allLoadedItems(excludeTrash = !filter.includeTrash)
                        }
                    val matchedItems =
                        sourceItems
                            .filter { matchesFilters(state, it, trimmed, filter) && matchesExtraTypes(it) }
                            .sortedByOrder(InventorySortOrder.NAME_ASC)
                    InventoryVisibleEntries(
                        isGlobalSearch = true,
                        folders = matchedFolders,
                        items = matchedItems,
                        isRecentView = false,
                        unloadedFolderCount = unloadedCount,
                    )
                }
            }

            InventoryTab.RECENT -> {
                val recentItems =
                    state
                        .allLoadedItems(excludeTrash = !filter.includeTrash)
                        .filter {
                            !it.isLink &&
                                (minCreationDateSec <= 0 || it.creationDate >= minCreationDateSec) &&
                                matchesFilters(state, it, trimmed, filter) &&
                                matchesExtraTypes(it)
                        }
                        .sortedByOrder(InventorySortOrder.NEWEST_FIRST)
                InventoryVisibleEntries(
                    isGlobalSearch = true,
                    folders = emptyList(),
                    items = recentItems,
                    isRecentView = true,
                    unloadedFolderCount = unloadedCount,
                )
            }

            InventoryTab.WORN -> {
                val seen = LinkedHashSet<UUID>()
                val wornList = ArrayList<InventoryItem>()
                // 1. Active wearables from ViewerSession.wornWearables
                for (entries in wornWearables.values) {
                    for (entry in entries) {
                        val found = state.findItem(entry.itemId)?.let { state.resolveItem(it) }
                        if (found != null && seen.add(found.id)) {
                            wornList.add(found)
                        }
                    }
                }
                // 2. Current Outfit Folder (FT_CURRENT_OUTFIT = 46) items & resolved links
                val cofId = state.currentOutfitFolderId()
                if (cofId != null) {
                    for (raw in state.items[cofId].orEmpty()) {
                        val resolved = state.resolveItem(raw)
                        if (seen.add(resolved.id)) {
                            wornList.add(resolved)
                        }
                    }
                }
                val filteredWorn =
                    wornList
                        .filter { matchesFilters(state, it, trimmed, filter) && matchesExtraTypes(it) }
                        .sortedByOrder(InventorySortOrder.NAME_ASC)
                InventoryVisibleEntries(
                    isGlobalSearch = true,
                    folders = emptyList(),
                    items = filteredWorn,
                    isRecentView = false,
                    unloadedFolderCount = unloadedCount,
                )
            }

            InventoryTab.INBOX -> {
                val inboxId = state.receivedItemsFolderId()
                if (inboxId == null) {
                    InventoryVisibleEntries(
                        isGlobalSearch = false,
                        folders = emptyList(),
                        items = emptyList(),
                        isRecentView = false,
                        unloadedFolderCount = unloadedCount,
                    )
                } else {
                    val inboxFolders =
                        if (!hasAnyItemFilter) {
                            state.children(inboxId).filter { f ->
                                trimmed.isEmpty() || f.name.contains(trimmed, ignoreCase = true)
                            }
                        } else {
                            emptyList()
                        }
                    val inboxItems =
                        state.items[inboxId]
                            .orEmpty()
                            .filter { matchesFilters(state, it, trimmed, filter) && matchesExtraTypes(it) }
                            .sortedByOrder(InventorySortOrder.NEWEST_FIRST)
                    InventoryVisibleEntries(
                        isGlobalSearch = false,
                        folders = inboxFolders,
                        items = inboxItems,
                        isRecentView = false,
                        unloadedFolderCount = unloadedCount,
                    )
                }
            }
        }
    }

    /** Primary single-tap behavior on an [InventoryItem]. */
    fun primaryTapDecision(item: InventoryItem): InventoryPrimaryTapDecision = primaryTapDecisionForType(item.assetType)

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
     * Computes which organization, sharing, and properties actions are permitted for [target]:
     * - Protected system folders (`typeDefault != -1 && typeDefault != 47`, or `rootId`) can NEVER
     *   be renamed, moved, deleted, or shared.
     * - Items require `PERM_TRANSFER` (`0x00002000L`) and must not be links or in Trash to share;
     *   no-copy transferable items flag [InventoryActionCapabilities.requiresNoCopyTransferConfirm].
     * - Deleting user folders or items moves them to Trash first when Trash exists and they are not
     *   already in Trash; permanent deletion is only offered (with confirmation) once in Trash or
     *   when the grid has no Trash folder.
     * - Giving an item to another resident requires transfer permission (`PERM_TRANSFER = 0x2000L`),
     *   excludes links, and excludes items in Trash.
     */
    fun capabilitiesFor(
        state: InventoryState,
        target: InventoryTarget,
    ): InventoryActionCapabilities {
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
                    canShare = !protected && !inTrash && !isTrashRoot,
                    requiresNoCopyTransferConfirm = false,
                    canViewProperties = false,
                )
            }

            is InventoryTarget.Item -> {
                val item = target.item
                val inTrash = state.isItemInTrash(item)
                val transferable = !inTrash && !item.isLink && item.canOwnerTransfer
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
                    canShare = transferable,
                    requiresNoCopyTransferConfirm = transferable && !item.canOwnerCopy,
                    canViewProperties = true,
                )
            }
        }
    }
}

package app.linkpoint.viewer.ui

import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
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
)

/**
 * Pure, testable UI rules for `InventoryScreen` search, tabs, filter chips, primary item taps,
 * sharing guards, and long-press organization actions.
 */
object InventoryActionLogic {
    const val ASSET_TEXTURE = 0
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

    fun assetTypeLabel(type: Int): String = when (type) {
        ASSET_TEXTURE -> "Texture"
        1 -> "Sound"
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
     * - When [query] is blank, shows the direct children and items of [currentFolderId].
     * - When [query] is non-blank, searches across ALL loaded folders and items in [state],
     *   excluding Trash by default unless [includeTrash] is true and optionally filtering by [assetFilter].
     */
    fun resolveVisibleEntries(
        state: InventoryState,
        currentFolderId: UUID,
        query: String,
        assetFilter: InventoryAssetFilter? = null,
        includeTrash: Boolean = false,
    ): InventoryVisibleEntries =
        resolveVisibleEntries(
            state = state,
            currentFolderId = currentFolderId,
            query = query,
            filter = InventoryFilterState(
                tab = InventoryTab.ALL,
                assetFilter = assetFilter ?: InventoryAssetFilter.ALL,
                includeTrash = includeTrash,
            ),
        )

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
    ): InventoryVisibleEntries {
        val trimmed = query.trim()
        return when (filter.tab) {
            InventoryTab.ALL -> {
                if (trimmed.isEmpty() && !filter.hasActiveItemFilter) {
                    InventoryVisibleEntries(
                        isGlobalSearch = false,
                        folders = state.children(currentFolderId),
                        items = state.items[currentFolderId].orEmpty(),
                    )
                } else {
                    val matchedFolders =
                        if (trimmed.isNotEmpty() && !filter.hasActiveItemFilter) {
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
                            .filter { matchesFilters(state, it, trimmed, filter) }
                            .sortedBy { it.name.lowercase() }
                    InventoryVisibleEntries(
                        isGlobalSearch = true,
                        folders = matchedFolders,
                        items = matchedItems,
                    )
                }
            }

            InventoryTab.RECENT -> {
                val recentItems =
                    state
                        .allLoadedItems(excludeTrash = !filter.includeTrash)
                        .filter { !it.isLink && matchesFilters(state, it, trimmed, filter) }
                        .sortedWith(
                            compareByDescending<InventoryItem> { it.creationDate }
                                .thenBy { it.name.lowercase() },
                        )
                InventoryVisibleEntries(
                    isGlobalSearch = true,
                    folders = emptyList(),
                    items = recentItems,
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
                        .filter { matchesFilters(state, it, trimmed, filter) }
                        .sortedBy { it.name.lowercase() }
                InventoryVisibleEntries(
                    isGlobalSearch = true,
                    folders = emptyList(),
                    items = filteredWorn,
                )
            }

            InventoryTab.INBOX -> {
                val inboxId = state.receivedItemsFolderId()
                if (inboxId == null) {
                    InventoryVisibleEntries(
                        isGlobalSearch = false,
                        folders = emptyList(),
                        items = emptyList(),
                    )
                } else {
                    val inboxFolders =
                        if (!filter.hasActiveItemFilter) {
                            state.children(inboxId).filter { f ->
                                trimmed.isEmpty() || f.name.contains(trimmed, ignoreCase = true)
                            }
                        } else {
                            emptyList()
                        }
                    val inboxItems =
                        state.items[inboxId]
                            .orEmpty()
                            .filter { matchesFilters(state, it, trimmed, filter) }
                            .sortedWith(
                                compareByDescending<InventoryItem> { it.creationDate }
                                    .thenBy { it.name.lowercase() },
                            )
                    InventoryVisibleEntries(
                        isGlobalSearch = false,
                        folders = inboxFolders,
                        items = inboxItems,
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

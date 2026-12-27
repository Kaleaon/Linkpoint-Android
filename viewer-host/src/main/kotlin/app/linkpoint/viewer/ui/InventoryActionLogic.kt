package app.linkpoint.viewer.ui

import android.content.Context
import androidx.annotation.StringRes
import app.linkpoint.core.env.EnvironmentSettingsKind
import app.linkpoint.core.env.ParsedEnvironmentSettings
import app.linkpoint.core.inventory.NotecardParser
import app.linkpoint.core.model.BulkInventoryResult
import app.linkpoint.core.model.InventoryCopyBatchResult
import app.linkpoint.core.model.InventoryCrawlProgress
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryLinkBatchRequest
import app.linkpoint.core.model.InventoryLinkBatchResult
import app.linkpoint.core.model.InventorySortOrder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.OutfitLinkDiff
import app.linkpoint.core.model.PreparedInventoryQuery
import app.linkpoint.core.model.SaveOutfitResult
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.viewer.data.OutfitTag
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostPluralKey
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.ui.components.LocaleFormatters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.PriorityQueue
import java.util.UUID
import app.linkpoint.core.model.computeOutfitLinkDiff as coreComputeOutfitLinkDiff

/** Typed, `@StringRes`-backed reasons why an inventory folder or item cannot be shared. */
enum class InventoryShareBlockedReason(
    @param:StringRes val messageResId: Int,
) {
    LIBRARY_FOLDER(ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_SHARE_BLOCKED_LIBRARY_FOLDER)),
    SYSTEM_FOLDER(ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_SHARE_BLOCKED_SYSTEM_FOLDER)),
    USER_PROTECTED_FOLDER(ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_SHARE_BLOCKED_USER_PROTECTED_FOLDER)),
    TRASH_FOLDER(ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_SHARE_BLOCKED_TRASH_FOLDER)),
    CURRENT_OUTFIT_FOLDER(ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_SHARE_BLOCKED_CURRENT_OUTFIT_FOLDER)),
    FOLDER_CONTAINS_LINKS(ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_SHARE_BLOCKED_FOLDER_CONTAINS_LINKS)),
    FOLDER_CONTAINS_NON_TRANSFERABLE(ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_SHARE_BLOCKED_FOLDER_CONTAINS_NON_TRANSFERABLE)),
    FOLDER_CONTAINS_WORN_NO_COPY(ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_SHARE_BLOCKED_FOLDER_CONTAINS_WORN_NO_COPY)),
    FOLDER_CANNOT_BE_SHARED(ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_SHARE_BLOCKED_FOLDER_GENERIC)),
    LIBRARY_ITEM(ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_SHARE_BLOCKED_LIBRARY_ITEM)),
    CURRENT_OUTFIT_ITEM(ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_SHARE_BLOCKED_CURRENT_OUTFIT_ITEM)),
    TRASH_ITEM(ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_SHARE_BLOCKED_TRASH_ITEM)),
    LINK_ITEM(ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_SHARE_BLOCKED_LINK_ITEM)),
    NON_TRANSFERABLE_ITEM(ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_SHARE_BLOCKED_NON_TRANSFERABLE_ITEM)),
    WORN_NO_COPY_ITEM(ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_SHARE_BLOCKED_WORN_NO_COPY_ITEM)),
    ITEM_CANNOT_BE_SHARED(ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_SHARE_BLOCKED_ITEM_GENERIC)),
    RLVA_RESTRICTED(ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_SHARE_BLOCKED_RLVA)),
}

/** Typed user-facing outfit action feedback that can be tested on JVM or resolved via Android [Context]. */
sealed interface OutfitActionFeedback {
    data class Text(val message: String) : OutfitActionFeedback

    data class Resource(
        @param:StringRes val resId: Int,
        val formatArgs: List<Any> = emptyList(),
    ) : OutfitActionFeedback

    fun resolve(context: Context): String = when (this) {
        is Text -> message

        is Resource -> if (formatArgs.isEmpty()) {
            context.getString(resId)
        } else {
            context.getString(resId, *formatArgs.toTypedArray())
        }
    }
}

/**
 * Pure routed outcome for an [OutfitActionResult], pairing the resolved [feedback]
 * with [isError] (`!result.isSuccess`) so callers can dispatch to notice vs. error banners.
 */
data class OutfitActionOutcome(
    val feedback: OutfitActionFeedback,
    val isError: Boolean,
)

/**
 * Resolved user-facing message paired with [isError] (`!result.isSuccess`) for UI dispatch.
 */
data class FormattedOutfitActionOutcome(
    val message: String,
    val isError: Boolean,
)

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
    OPEN_MATERIAL_EDITOR,
    OPEN_SOUND_PREVIEW,
    OPEN_ANIMATION_PREVIEW,
    OPEN_ACTION_SHEET,
}

enum class InventoryViewMode(val label: String, @param:StringRes val labelRes: Int) {
    ALL("All", labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_INVENTORY_VIEW_MODE_ALL)),
    RECENT("Recent", labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_INVENTORY_VIEW_MODE_RECENT)),
}

enum class RecentTimeWindow(
    val label: String,
    val durationSeconds: Long?,
    @param:StringRes val labelRes: Int,
) {
    SINCE_LOGIN("Since login", null, labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_RECENT_TIME_WINDOW_SINCE_LOGIN)),
    LAST_24H("24h", 86_400L, labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_RECENT_TIME_WINDOW_LAST_24H)),
    LAST_7D("7d", 7L * 86_400L, labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_RECENT_TIME_WINDOW_LAST_7D)),
    LAST_30D("30d", 30L * 86_400L, labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_RECENT_TIME_WINDOW_LAST_30D)),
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
    @param:StringRes val labelRes: Int,
)

enum class InventoryTab {
    ALL,
    RECENT,
    WORN,
    INBOX,
    MARKETPLACE,
    LIBRARY,
}

enum class InventoryAssetFilter(
    val label: String,
    val assetTypes: Set<Int>,
    @param:StringRes val labelRes: Int,
) {
    ALL("All", emptySet(), labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_INVENTORY_ASSET_FILTER_ALL)),
    CLOTHING("Clothing", setOf(InventoryActionLogic.ASSET_CLOTHING, InventoryActionLogic.ASSET_BODY_PART), labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_INVENTORY_ASSET_FILTER_CLOTHING)),
    OBJECTS("Objects", setOf(InventoryActionLogic.ASSET_OBJECT, InventoryActionLogic.ASSET_MESH), labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_INVENTORY_ASSET_FILTER_OBJECTS)),
    LANDMARKS("Landmarks", setOf(InventoryActionLogic.ASSET_LANDMARK), labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_INVENTORY_ASSET_FILTER_LANDMARKS)),
    NOTECARDS("Notecards", setOf(InventoryActionLogic.ASSET_NOTECARD), labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_INVENTORY_ASSET_FILTER_NOTECARDS)),
    TEXTURES("Textures", setOf(InventoryActionLogic.ASSET_TEXTURE), labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_INVENTORY_ASSET_FILTER_TEXTURES)),
    ANIMATIONS("Animations", setOf(InventoryActionLogic.ASSET_ANIMATION, InventoryActionLogic.ASSET_GESTURE), labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_INVENTORY_ASSET_FILTER_ANIMATIONS)),
    SETTINGS("Settings", setOf(InventoryActionLogic.ASSET_SETTINGS), labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_INVENTORY_ASSET_FILTER_SETTINGS)),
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
    val demosOnly: Boolean = false,
    val dateFilter: InventoryDateFilter = InventoryDateFilter(),
    val linkFilter: InventoryLinkFilter? = null,
) {
    val effectiveLinkFilter: InventoryLinkFilter
        get() = linkFilter ?: InventoryLinkFilter.defaultFor(tab)

    val hasActiveLinkFilter: Boolean
        get() = effectiveLinkFilter != InventoryLinkFilter.defaultFor(tab)

    val hasActiveItemFilter: Boolean
        get() = assetFilter != InventoryAssetFilter.ALL ||
            permissionFilters.isNotEmpty() ||
            demosOnly ||
            dateFilter.isActive ||
            hasActiveLinkFilter
}

/**
 * Pure immutable transition state for the competing category (`assetFilter`) and extra asset-type
 * (`selectedAssetTypes`) filter chip groups in `InventoryScreen`.
 */
data class InventoryChipFilterSelection(
    val filterState: InventoryFilterState = InventoryFilterState(),
    val selectedAssetTypes: Set<Int> = emptySet(),
) {
    /**
     * Counts all active filter rules across category (`assetFilter` excluding [InventoryAssetFilter.ALL]),
     * additive extra asset types (`selectedAssetTypes`), permission toggles (`permissionFilters`),
     * Trash inclusion (`includeTrash`), Demo-only filtering (`demosOnly`), creation-date filtering (`dateFilter`),
     * and non-default link visibility filtering (`linkFilter`).
     */
    val activeFilterCount: Int
        get() = (if (filterState.assetFilter != InventoryAssetFilter.ALL) 1 else 0) +
            selectedAssetTypes.size +
            filterState.permissionFilters.size +
            (if (filterState.includeTrash) 1 else 0) +
            (if (filterState.demosOnly) 1 else 0) +
            (if (filterState.dateFilter.isActive) 1 else 0) +
            (if (filterState.hasActiveLinkFilter) 1 else 0)

    /** True when at least one inventory filter rule is active. */
    val hasActiveFilters: Boolean
        get() = activeFilterCount > 0

    /** Selects a category chip and clears any active extra asset-type chips. */
    fun selectAssetFilter(assetFilter: InventoryAssetFilter): InventoryChipFilterSelection = copy(
        filterState = filterState.copy(assetFilter = assetFilter),
        selectedAssetTypes = emptySet(),
    )

    /** Toggles the deterministic Demo-only filter rule. */
    fun toggleDemosOnly(): InventoryChipFilterSelection = copy(
        filterState = filterState.copy(demosOnly = !filterState.demosOnly),
    )

    /** Selects a link visibility filter, normalizing the active tab's default to `null`. */
    fun selectLinkFilter(linkFilter: InventoryLinkFilter): InventoryChipFilterSelection = copy(
        filterState = filterState.copy(
            linkFilter = linkFilter.takeUnless { it == InventoryLinkFilter.defaultFor(filterState.tab) },
        ),
    )

    /**
     * Toggles an extra asset-type chip (e.g. Gesture, Script, Sound) and resets `assetFilter`
     * to [InventoryAssetFilter.ALL] when activating it.
     */
    fun toggleExtraAssetType(assetType: Int): InventoryChipFilterSelection {
        val activating = assetType !in selectedAssetTypes
        val nextAssetTypes = if (activating) {
            selectedAssetTypes + assetType
        } else {
            selectedAssetTypes - assetType
        }
        val nextFilterState = if (activating) {
            filterState.copy(assetFilter = InventoryAssetFilter.ALL)
        } else {
            filterState
        }
        return copy(
            filterState = nextFilterState,
            selectedAssetTypes = nextAssetTypes,
        )
    }
}
data class InventoryActionCapabilities(
    val isProtectedSystemFolder: Boolean,
    val isUserProtectedFolder: Boolean = false,
    val hasProtectedDescendant: Boolean = false,
    val canToggleProtection: Boolean = false,
    val isTrashRootFolder: Boolean,
    val isLostAndFoundRootFolder: Boolean = false,
    val canCreateSubfolder: Boolean,
    val canRename: Boolean,
    val canMove: Boolean,
    val canCopy: Boolean,
    val canCreateLink: Boolean,
    val canRestoreFromTrash: Boolean,
    val canMoveToTrash: Boolean,
    val canDeletePermanentlyWithConfirm: Boolean,
    val canEmptyTrashWithConfirm: Boolean,
    val canEmptyLostAndFoundWithConfirm: Boolean = false,
    val canShare: Boolean = false,
    val requiresNoCopyTransferConfirm: Boolean = false,
    val hasUnloadedShareSubtree: Boolean = false,
    val canViewProperties: Boolean = false,
    val canUseItemActions: Boolean = false,
    val canRez: Boolean = false,
    val canRestoreToLastPosition: Boolean = false,
    val requiresNoCopyRestoreGuard: Boolean = false,
    val canFindOriginal: Boolean = false,
    val canFindAllLinks: Boolean = false,
    val canReplaceLinks: Boolean = false,
    val canCleanupBrokenLinks: Boolean = false,
    val canUngroup: Boolean = false,
)

/**
 * Pure resolution outcome for the "Find Original" action on an inventory link or outfit entry.
 */
sealed interface FindOriginalResolution {
    /** Link resolved to an existing item or folder in [InventoryState]. */
    data class Resolved(
        val targetId: UUID,
        val isFolder: Boolean,
        val isLibrary: Boolean,
        val navigationPath: List<UUID>,
    ) : FindOriginalResolution

    /** Target is not loaded yet while background folder sync/crawl is still incomplete. */
    data class NotYetLoaded(
        val targetId: UUID?,
        val isFolder: Boolean,
    ) : FindOriginalResolution

    /** Target is missing, purged, cyclic, or has no valid UUID. */
    data class Broken(
        val targetId: UUID?,
        val isFolder: Boolean,
    ) : FindOriginalResolution
}

data class InventoryVisibleEntries(
    val isGlobalSearch: Boolean,
    val folders: List<InventoryFolder>,
    val items: List<InventoryItem>,
    val isRecentView: Boolean = false,
    val unloadedFolderCount: Int = 0,
)

/**
 * Pure tab-scoped folder context for `InventoryScreen` toolbar actions, upload destination,
 * unloaded-folder refresh, and folder outfit chips.
 */
data class InventoryTabFolderContext(
    val actionFolderId: UUID?,
    val actionFolder: InventoryFolder?,
    val isTrashRoot: Boolean,
    val isLostAndFoundRoot: Boolean = false,
    val isInTrashSubtree: Boolean,
    val isInCurrentOutfitSubtree: Boolean,
    val canEmptyTrash: Boolean,
    val trashDescendantCount: Int = 0,
    val canEmptyLostAndFound: Boolean = false,
    val canCreateInFolder: Boolean,
    val canWearFolderOutfit: Boolean,
    val manualRefreshFolderId: UUID?,
    val unloadedRefreshFolderId: UUID?,
    val unloadedRefreshFolderIds: List<UUID> = emptyList(),
)

/**
 * Pure immutable multi-select state for `InventoryScreen`.
 */
data class InventorySelectionState(
    val isMultiSelectMode: Boolean = false,
    val selectedIds: Set<UUID> = emptySet(),
) {
    val selectedCount: Int get() = selectedIds.size
    val hasSelection: Boolean get() = selectedIds.isNotEmpty()

    fun enterMultiSelect(initialId: UUID? = null): InventorySelectionState = copy(
        isMultiSelectMode = true,
        selectedIds = if (isMultiSelectMode) {
            if (initialId != null) selectedIds + initialId else selectedIds
        } else {
            setOfNotNull(initialId)
        },
    )

    fun exitMultiSelect(): InventorySelectionState = InventorySelectionState(
        isMultiSelectMode = false,
        selectedIds = emptySet(),
    )

    fun toggle(id: UUID): InventorySelectionState = copy(
        isMultiSelectMode = true,
        selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id,
    )

    fun selectAll(visibleIds: Collection<UUID>): InventorySelectionState = copy(
        isMultiSelectMode = true,
        selectedIds = visibleIds.toSet(),
    )

    fun clearSelection(): InventorySelectionState = copy(
        selectedIds = emptySet(),
    )

    fun retainValid(validIds: Set<UUID>): InventorySelectionState {
        val pruned = selectedIds.intersect(validIds)
        return if (pruned.size == selectedIds.size) this else copy(selectedIds = pruned)
    }

    fun retainValid(isValid: (UUID) -> Boolean): InventorySelectionState {
        if (selectedIds.isEmpty()) return this
        val pruned = selectedIds.filterTo(LinkedHashSet(selectedIds.size), isValid)
        return if (pruned.size == selectedIds.size) this else copy(selectedIds = pruned)
    }
}

/**
 * Intersection of allowed bulk actions for a set of selected inventory targets.
 */
data class InventoryBulkCapabilities(
    val selectedCount: Int = 0,
    val canMove: Boolean = false,
    val canCreateFolderFromSelection: Boolean = false,
    val canMoveToTrash: Boolean = false,
    val canRestoreFromTrash: Boolean = false,
    val canRestoreToLastPosition: Boolean = false,
    val requiresNoCopyRestoreGuard: Boolean = false,
    val canDeletePermanently: Boolean = false,
    val canWearOrAdd: Boolean = false,
    val canDetach: Boolean = false,
    val canShare: Boolean = false,
    val canEditPermissions: Boolean = false,
    val requiresNoCopyTransferConfirm: Boolean = false,
    val hasUnloadedShareSubtree: Boolean = false,
    val hasUnloadedPermissionsSubtree: Boolean = false,
    val hasProtectedSelection: Boolean = false,
) {
    val hasAnyAction: Boolean
        get() = canMove ||
            canCreateFolderFromSelection ||
            canMoveToTrash ||
            canRestoreFromTrash ||
            canRestoreToLastPosition ||
            canDeletePermanently ||
            canWearOrAdd ||
            canDetach ||
            canShare ||
            canEditPermissions
}

/**
 * Partition of selected restore-to-world items into safe copyable items and Second Life
 * no-copy items requiring the safety guard dialog.
 */
data class RestoreToWorldPartition(
    val copyableItems: List<InventoryItem>,
    val guardedNoCopyItems: List<InventoryItem>,
) {
    val hasGuardedNoCopy: Boolean get() = guardedNoCopyItems.isNotEmpty()
    val hasCopyable: Boolean get() = copyableItems.isNotEmpty()
}

/**
 * Asset-type filter categories for bulk permissions editing, matching Firestorm's
 * `LLFloaterBulkPermission` (11 categories + "All" when none are selected).
 */
enum class BulkPermissionAssetCategory(
    @param:StringRes val labelResId: Int,
    val assetTypes: Set<Int>,
) {
    ANIMATIONS(ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_BULK_PERMISSIONS_ASSET_ANIMATIONS), setOf(InventoryActionLogic.ASSET_ANIMATION)),
    BODY_PARTS(ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_BULK_PERMISSIONS_ASSET_BODY_PARTS), setOf(InventoryActionLogic.ASSET_BODY_PART)),
    CLOTHING(ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_BULK_PERMISSIONS_ASSET_CLOTHING), setOf(InventoryActionLogic.ASSET_CLOTHING)),
    GESTURES(ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_BULK_PERMISSIONS_ASSET_GESTURES), setOf(InventoryActionLogic.ASSET_GESTURE)),
    NOTECARDS(ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_BULK_PERMISSIONS_ASSET_NOTECARDS), setOf(InventoryActionLogic.ASSET_NOTECARD)),
    OBJECTS(
        ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_BULK_PERMISSIONS_ASSET_OBJECTS),
        setOf(InventoryActionLogic.ASSET_OBJECT, InventoryActionLogic.ASSET_MESH),
    ),
    SCRIPTS(ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_BULK_PERMISSIONS_ASSET_SCRIPTS), setOf(InventoryActionLogic.ASSET_SCRIPT)),
    SOUNDS(ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_BULK_PERMISSIONS_ASSET_SOUNDS), setOf(InventoryActionLogic.ASSET_SOUND)),
    TEXTURES(ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_BULK_PERMISSIONS_ASSET_TEXTURES), setOf(InventoryActionLogic.ASSET_TEXTURE)),
    SETTINGS(ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_BULK_PERMISSIONS_ASSET_SETTINGS), setOf(InventoryActionLogic.ASSET_SETTINGS)),
    MATERIALS(ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_BULK_PERMISSIONS_ASSET_MATERIALS), setOf(InventoryActionLogic.ASSET_MATERIAL)),
}

/**
 * Resolved editable items and read-only skip counts for a bulk permissions selection,
 * recursively traversing eligible selected folders.
 */
data class BulkPermissionsResolution(
    val selectedFolderCount: Int = 0,
    val eligibleFolderIds: List<UUID> = emptyList(),
    val editableItems: List<InventoryItem> = emptyList(),
    val skippedReadOnlyCount: Int = 0,
    val hasUnloadedSubtree: Boolean = false,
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
        AssetTypeFilterChip("Clothing", ASSET_CLOTHING, ViewerHostBridge.stringRes(ViewerHostStringKey.NOTECARD_ASSET_TYPE_CLOTHING)),
        AssetTypeFilterChip("Object", ASSET_OBJECT, ViewerHostBridge.stringRes(ViewerHostStringKey.NOTECARD_ASSET_TYPE_OBJECT)),
        AssetTypeFilterChip("Landmark", ASSET_LANDMARK, ViewerHostBridge.stringRes(ViewerHostStringKey.NOTECARD_ASSET_TYPE_LANDMARK)),
        AssetTypeFilterChip("Notecard", ASSET_NOTECARD, ViewerHostBridge.stringRes(ViewerHostStringKey.NOTECARD_ASSET_TYPE_NOTECARD)),
        AssetTypeFilterChip("Texture", ASSET_TEXTURE, ViewerHostBridge.stringRes(ViewerHostStringKey.NOTECARD_ASSET_TYPE_TEXTURE)),
        AssetTypeFilterChip("Animation", ASSET_ANIMATION, ViewerHostBridge.stringRes(ViewerHostStringKey.NOTECARD_ASSET_TYPE_ANIMATION)),
        AssetTypeFilterChip("Gesture", ASSET_GESTURE, ViewerHostBridge.stringRes(ViewerHostStringKey.NOTECARD_ASSET_TYPE_GESTURE)),
        AssetTypeFilterChip("Script", ASSET_SCRIPT, ViewerHostBridge.stringRes(ViewerHostStringKey.NOTECARD_ASSET_TYPE_SCRIPT)),
        AssetTypeFilterChip("Sound", ASSET_SOUND, ViewerHostBridge.stringRes(ViewerHostStringKey.NOTECARD_ASSET_TYPE_SOUND)),
        AssetTypeFilterChip("Settings", ASSET_SETTINGS, ViewerHostBridge.stringRes(ViewerHostStringKey.NOTECARD_ASSET_TYPE_SETTINGS)),
    )

    /**
     * Localized human-readable asset type label resolved through `notecard_asset_type_*` and
     * `inventory_asset_type_*` string resources.
     */
    fun assetTypeLabel(
        type: Int,
        context: Context? = null,
    ): String {
        if (context == null) {
            return when (type) {
                ASSET_TEXTURE -> "Texture"
                ASSET_SOUND -> "Sound"
                2 -> "Calling card"
                ASSET_LANDMARK -> "Landmark"
                ASSET_CLOTHING -> "Clothing"
                ASSET_OBJECT -> "Object"
                ASSET_NOTECARD -> "Notecard"
                8 -> "Folder"
                ASSET_SCRIPT, 11 -> "Script"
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
        }
        return when (type) {
            ASSET_TEXTURE -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTECARD_ASSET_TYPE_TEXTURE))
            ASSET_SOUND -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTECARD_ASSET_TYPE_SOUND))
            2 -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTECARD_ASSET_TYPE_CALLING_CARD))
            ASSET_LANDMARK -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTECARD_ASSET_TYPE_LANDMARK))
            ASSET_CLOTHING -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTECARD_ASSET_TYPE_CLOTHING))
            ASSET_OBJECT -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTECARD_ASSET_TYPE_OBJECT))
            ASSET_NOTECARD -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTECARD_ASSET_TYPE_NOTECARD))
            8 -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTECARD_ASSET_TYPE_FOLDER))
            ASSET_SCRIPT, 11 -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTECARD_ASSET_TYPE_SCRIPT))
            ASSET_BODY_PART -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTECARD_ASSET_TYPE_BODY_PART))
            ASSET_ANIMATION -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTECARD_ASSET_TYPE_ANIMATION))
            ASSET_GESTURE -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTECARD_ASSET_TYPE_GESTURE))
            ASSET_LINK -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_ASSET_TYPE_LINK))
            ASSET_LINK_FOLDER -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_ASSET_TYPE_FOLDER_LINK))
            ASSET_MESH -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTECARD_ASSET_TYPE_MESH))
            ASSET_SETTINGS -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTECARD_ASSET_TYPE_SETTINGS))
            ASSET_MATERIAL -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTECARD_ASSET_TYPE_MATERIAL))
            else -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_ASSET_TYPE_ITEM_WITH_CODE), type)
        }
    }

    /** Localized human-readable asset type label that unwraps `AT_LINK` items when possible. */
    fun assetTypeLabel(
        state: InventoryState,
        item: InventoryItem,
        context: Context,
    ): String {
        val resolved = state.resolveItem(item)
        return if (item.assetType == ASSET_LINK) {
            val eff = state.effectiveAssetType(item)
            if (eff == ASSET_LINK) {
                assetTypeLabel(eff, context)
            } else {
                context.getString(
                    ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_ASSET_TYPE_LINK_SUFFIX),
                    assetTypeLabel(eff, context),
                )
            }
        } else {
            assetTypeLabel(resolved.assetType, context)
        }
    }

    /**
     * Non-localized English asset type label for pure-JVM search matching and unit tests.
     * UI surfaces must call [assetTypeLabel] with a non-null [Context] instead.
     */
    fun assetTypeLabelEnglish(type: Int): String = when (type) {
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

    /**
     * Non-localized English asset type label unwrapping `AT_LINK` items for pure-JVM tests.
     * UI surfaces must call [assetTypeLabel] with a non-null [Context] instead.
     */
    fun assetTypeLabelEnglish(
        state: InventoryState,
        item: InventoryItem,
    ): String {
        val resolved = state.resolveItem(item)
        return if (item.assetType == ASSET_LINK) {
            val eff = state.effectiveAssetType(item)
            if (eff == ASSET_LINK) {
                assetTypeLabelEnglish(eff)
            } else {
                "${assetTypeLabelEnglish(eff)} link"
            }
        } else {
            assetTypeLabelEnglish(resolved.assetType)
        }
    }

    /** Returns true when [item] (or its resolved `AT_LINK` target) is a clothing or body-part wearable. */
    fun isWearable(state: InventoryState, item: InventoryItem): Boolean {
        val eff = state.effectiveAssetType(item)
        return eff == ASSET_CLOTHING || eff == ASSET_BODY_PART
    }

    /** Returns true when [item] (or its resolved `AT_LINK` target) is an attachable object or mesh. */
    fun isAttachableObject(state: InventoryState, item: InventoryItem): Boolean = state.isAttachableItem(item)

    /**
     * Filter Current Outfit Folder entries to worn attachable objects and meshes (`6` / `49`),
     * excluding wearables, gestures (`21`), folder links (`25`), and unresolved non-attachable links.
     */
    fun filterCofWornAttachments(
        state: InventoryState,
        cofItems: List<InventoryItem>,
        wornWearableItemIds: Set<UUID>,
        isSessionWearable: (InventoryItem) -> Boolean = { false },
    ): List<InventoryItem> = cofItems.filter { item ->
        val targetId = state.linkTargetId(item)
        state.isAttachableItem(item) &&
            item.id !in wornWearableItemIds &&
            targetId !in wornWearableItemIds &&
            (item.assetId == null || item.assetId !in wornWearableItemIds) &&
            !isWearable(state, item) &&
            !isSessionWearable(item)
    }

    /** Returns true when [item] (or its resolved `AT_LINK` target) can be worn or attached. */
    fun isWearableOrAttachable(state: InventoryState, item: InventoryItem): Boolean = isWearable(state, item) || isAttachableObject(state, item)

    /** Resolves an active [WornWearable] matching [item] or its `AT_LINK` target UUID. */
    fun findWornWearable(
        state: InventoryState,
        item: InventoryItem,
        wornWearables: Map<WearableType, List<WornWearable>>,
    ): WornWearable? {
        val targetId = state.linkTargetId(item)
        return wornWearables.values.asSequence().flatten().firstOrNull { it.itemId == targetId || it.itemId == item.id }
    }

    /** Returns true when either a session-level outfit mutation or a folder outfit swap is in progress. */
    fun isOutfitMutationBusy(
        isSessionOutfitMutationBusy: Boolean,
        activeOutfitOperationFolderId: UUID?,
    ): Boolean = isSessionOutfitMutationBusy || activeOutfitOperationFolderId != null

    /**
     * Shared UI guard for outfit and attachment mutation controls.
     * Returns true only when the session is connected, no outfit mutation is in flight,
     * and the target is not a mandatory body part.
     */
    fun canMutateOutfit(
        isConnected: Boolean,
        isOutfitMutationBusy: Boolean,
        isMandatory: Boolean = false,
    ): Boolean = isConnected && !isOutfitMutationBusy && !isMandatory

    /** Shared UI guard for taking off a worn wearable, blocking mandatory body parts even when connected and idle. */
    fun canTakeOffWearable(
        isConnected: Boolean,
        isOutfitMutationBusy: Boolean,
        isMandatory: Boolean,
    ): Boolean = canMutateOutfit(
        isConnected = isConnected,
        isOutfitMutationBusy = isOutfitMutationBusy,
        isMandatory = isMandatory,
    )

    /** Standard alpha for enabled (`1f`) vs. disabled (`0.45f`, matching `ThemedControlStateTokens.DISABLED_ALPHA`) outfit action rows. */
    fun outfitActionAlpha(enabled: Boolean): Float = if (enabled) 1f else DISABLED_ACTION_ALPHA

    private const val DISABLED_ACTION_ALPHA: Float = 0.45f

    /** Encodes an SL attachment point ID with the `0x80` Add flag when [add] is true. */
    fun encodeAttachmentPoint(attachmentPt: Int, add: Boolean): Int {
        val basePoint = attachmentPt and 0x7F
        return if (add) basePoint or ATTACHMENT_ADD_FLAG else basePoint
    }

    /** Resolves a typed [OutfitActionResult] into a localized-resource or verbatim [OutfitActionFeedback]. */
    fun resolveOutfitActionResult(
        result: OutfitActionResult,
        successFeedback: (OutfitActionResult.Success) -> OutfitActionFeedback,
    ): OutfitActionFeedback = when (result) {
        is OutfitActionResult.Success -> successFeedback(result)

        OutfitActionResult.NotConnected -> OutfitActionFeedback.Resource(ViewerHostBridge.stringRes(ViewerHostStringKey.OUTFITS_ACTION_NOT_CONNECTED))

        is OutfitActionResult.BlockedByRlva -> result.reason?.takeIf { it.isNotBlank() }
            ?.let(OutfitActionFeedback::Text)
            ?: OutfitActionFeedback.Resource(ViewerHostBridge.stringRes(ViewerHostStringKey.OUTFITS_ACTION_BLOCKED_BY_RLVA))

        is OutfitActionResult.MandatoryBodyPart -> result.wearableType?.let { wt ->
            OutfitActionFeedback.Resource(
                ViewerHostBridge.stringRes(ViewerHostStringKey.OUTFITS_ACTION_MANDATORY_BODY_PART),
                listOf(wt.label),
            )
        } ?: OutfitActionFeedback.Resource(ViewerHostBridge.stringRes(ViewerHostStringKey.OUTFITS_ACTION_MANDATORY_BODY_PART_GENERIC))

        is OutfitActionResult.UnsupportedItem -> result.detail?.takeIf { it.isNotBlank() }
            ?.let(OutfitActionFeedback::Text)
            ?: OutfitActionFeedback.Resource(ViewerHostBridge.stringRes(ViewerHostStringKey.OUTFITS_ACTION_UNSUPPORTED_ITEM))

        is OutfitActionResult.NotWorn -> result.detail?.takeIf { it.isNotBlank() }
            ?.let(OutfitActionFeedback::Text)
            ?: OutfitActionFeedback.Resource(ViewerHostBridge.stringRes(ViewerHostStringKey.OUTFITS_ACTION_NOT_WORN))

        is OutfitActionResult.Failed -> result.reason.takeIf { it.isNotBlank() }
            ?.let(OutfitActionFeedback::Text)
            ?: OutfitActionFeedback.Resource(ViewerHostBridge.stringRes(ViewerHostStringKey.OUTFITS_ACTION_FAILED))
    }

    /**
     * Pure outcome-routing helper pairing [resolveOutfitActionResult] with `isError = !result.isSuccess`,
     * substituting [fallbackErrorFeedback] if a failure resolves to blank text.
     */
    fun routeOutfitActionResult(
        result: OutfitActionResult,
        fallbackErrorFeedback: OutfitActionFeedback? = null,
        successFeedback: (OutfitActionResult.Success) -> OutfitActionFeedback,
    ): OutfitActionOutcome {
        val isError = !result.isSuccess
        val resolved = resolveOutfitActionResult(result, successFeedback)
        val effectiveFeedback = if (
            isError &&
            fallbackErrorFeedback != null &&
            resolved is OutfitActionFeedback.Text &&
            resolved.message.isBlank()
        ) {
            fallbackErrorFeedback
        } else {
            resolved
        }
        return OutfitActionOutcome(
            feedback = effectiveFeedback,
            isError = isError,
        )
    }

    /**
     * Applies [fallbackErrorMessage] when [isError] is true and [rawMessage] is blank.
     */
    fun resolveOutfitActionMessage(
        rawMessage: String,
        isError: Boolean,
        fallbackErrorMessage: String? = null,
    ): String = if (isError && rawMessage.isBlank() && !fallbackErrorMessage.isNullOrBlank()) {
        fallbackErrorMessage
    } else {
        rawMessage
    }

    /** Formats a typed [OutfitActionResult] into a localized user-facing status message. */
    fun formatOutfitActionResult(
        context: Context,
        result: OutfitActionResult,
        successMessage: (OutfitActionResult.Success) -> String,
    ): String = resolveOutfitActionResult(result) { ok ->
        OutfitActionFeedback.Text(successMessage(ok))
    }.resolve(context)

    /**
     * Formats a typed [OutfitActionResult] into a [FormattedOutfitActionOutcome] with
     * `isError = !result.isSuccess`, falling back to [fallbackErrorMessage] when a failure
     * formats to a blank string.
     */
    fun formatOutfitActionOutcome(
        context: Context,
        result: OutfitActionResult,
        fallbackErrorMessage: String? = null,
        successMessage: (OutfitActionResult.Success) -> String,
    ): FormattedOutfitActionOutcome {
        val outcome = routeOutfitActionResult(
            result = result,
            fallbackErrorFeedback = fallbackErrorMessage?.takeIf { it.isNotBlank() }?.let(OutfitActionFeedback::Text),
            successFeedback = { ok -> OutfitActionFeedback.Text(successMessage(ok)) },
        )
        val message = resolveOutfitActionMessage(
            rawMessage = outcome.feedback.resolve(context),
            isError = outcome.isError,
            fallbackErrorMessage = fallbackErrorMessage,
        )
        return FormattedOutfitActionOutcome(
            message = message,
            isError = outcome.isError,
        )
    }

    /** Dispatches [outcome] to [onError] when [FormattedOutfitActionOutcome.isError] is true, or [onNotice] otherwise. */
    fun dispatchOutfitActionOutcome(
        outcome: FormattedOutfitActionOutcome,
        onNotice: (String) -> Unit,
        onError: (String) -> Unit,
    ) {
        if (outcome.isError) {
            onError(outcome.message)
        } else {
            onNotice(outcome.message)
        }
    }

    /**
     * Resolves user-facing failure details for a [BulkInventoryResult] into deduplicated [OutfitActionFeedback] items.
     *
     * Maps typed [BulkInventoryResult.outfitFailures] through [resolveOutfitActionResult] so localized resources are
     * used when available, and falls back to non-blank [BulkInventoryResult.errors] when no outfit failures are present.
     */
    fun resolveBulkFailureDetails(result: BulkInventoryResult): List<OutfitActionFeedback> {
        val outfitFailures = result.outfitFailures.filterNot { it.isSuccess }
        if (outfitFailures.isNotEmpty()) {
            return outfitFailures
                .map { failure ->
                    resolveOutfitActionResult(failure) { ok ->
                        OutfitActionFeedback.Text(ok.toUserMessage())
                    }
                }
                .distinct()
        }
        return result.errors
            .filter { it.isNotBlank() }
            .distinct()
            .map(OutfitActionFeedback::Text)
    }

    /**
     * Formats user-facing failure details for a [BulkInventoryResult] using localized string resources when typed
     * [BulkInventoryResult.outfitFailures] are present, falling back to [BulkInventoryResult.errors] otherwise.
     */
    fun formatBulkFailureDetails(
        context: Context,
        result: BulkInventoryResult,
    ): List<String> {
        val outfitFailures = result.outfitFailures.filterNot { it.isSuccess }
        if (outfitFailures.isNotEmpty()) {
            return outfitFailures
                .map { failure ->
                    formatOutfitActionResult(context, failure) { ok -> ok.toUserMessage() }
                }
                .filter { it.isNotBlank() }
                .distinct()
        }
        return result.errors
            .filter { it.isNotBlank() }
            .distinct()
    }

    /** Formats a typed [SaveOutfitResult] into a clear user-facing status message. */
    fun formatSaveOutfitResult(result: SaveOutfitResult): UiText = ViewerHostBridge.formatSaveOutfitResult(result)

    /**
     * Format a non-negative elapsed duration in seconds using localized `relative_age_*`
     * string templates and [LocaleFormatters.formatRelativeAgeSeconds].
     */
    fun formatRelativeAgeSecondsLocalized(
        elapsedSeconds: Long,
        context: Context,
        includeMonths: Boolean = true,
        locale: Locale = LocaleFormatters.defaultLocale(),
    ): String = LocaleFormatters.formatRelativeAgeSeconds(
        elapsedSeconds = elapsedSeconds,
        justNowLabel = context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.RELATIVE_AGE_JUST_NOW)),
        minutesTemplate = context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.RELATIVE_AGE_MINUTES_AGO)),
        hoursTemplate = context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.RELATIVE_AGE_HOURS_AGO)),
        daysTemplate = context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.RELATIVE_AGE_DAYS_AGO)),
        monthsTemplate = if (includeMonths) context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.RELATIVE_AGE_MONTHS_AGO)) else null,
        locale = locale,
    )

    /**
     * Compact localized relative age label for a positive Unix-epoch [creationDateSec]
     * (e.g. `"2h ago"`), or `null` when unknown (`<= 0`).
     */
    fun formatRelativeAge(
        creationDateSec: Int,
        nowEpochSec: Long,
        context: Context,
        locale: Locale = LocaleFormatters.defaultLocale(),
    ): String? {
        if (creationDateSec <= 0) return null
        val diff = (nowEpochSec - creationDateSec.toLong()).coerceAtLeast(0L)
        return formatRelativeAgeSecondsLocalized(
            elapsedSeconds = diff,
            context = context,
            includeMonths = true,
            locale = locale,
        )
    }

    /**
     * Gate notecard saving:
     * - Requires an active simulator connection ([isConnected]).
     * - Requires the UTF-8 body byte count ([byteCount]) to stay within [maxBytes] (Second Life's 65,536-byte limit).
     * - New notecards require a non-blank title.
     * - Existing notecards require actual edits (`body != initialBody` or `attachmentsChanged`).
     * - Disabled while a save is already in progress.
     */
    fun canSaveNotecard(
        isCreate: Boolean,
        title: String,
        body: String,
        initialBody: String,
        saving: Boolean,
        attachmentsChanged: Boolean = false,
        byteCount: Int = 0,
        maxBytes: Int = NotecardParser.MAX_NOTECARD_BODY_BYTES,
        isConnected: Boolean = true,
    ): Boolean = !saving &&
        isConnected &&
        byteCount <= maxBytes &&
        if (isCreate) title.isNotBlank() else (body != initialBody || attachmentsChanged)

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

    /**
     * True when [item] (resolving `AT_LINK` targets when loaded) can be edited in place:
     * - link must resolve to a concrete non-link item
     * - neither [item] nor its resolved target may live in the read-only Library
     * - neither [item] nor its resolved target may live in Trash
     * - the resolved target must grant owner modify permission (`PERM_MODIFY`)
     */
    fun canEditInventoryItem(
        state: InventoryState,
        item: InventoryItem,
    ): Boolean {
        val resolved = state.resolveItem(item)
        return !resolved.isLink &&
            !state.isLibraryItem(item) &&
            !state.isLibraryItem(resolved) &&
            !state.isItemInTrash(item) &&
            !state.isItemInTrash(resolved) &&
            resolved.canOwnerModify
    }

    /** True when an attachable [item] (or its link target) is tracked as currently attached or linked in Current Outfit. */
    fun isItemAttached(
        item: InventoryItem,
        state: InventoryState,
        wornAttachmentIds: Set<UUID>,
    ): Boolean {
        if (!isAttachableObject(state, item)) return false
        val targetId = state.linkTargetId(item)
        if (item.id in wornAttachmentIds || targetId in wornAttachmentIds) return true
        val cofId = state.currentOutfitFolderId() ?: return false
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
    fun reconcileNavigationPath(
        state: InventoryState,
        path: List<UUID>,
        rootId: UUID? = state.rootId,
    ): List<UUID> {
        val effectiveRoot = rootId ?: return emptyList()
        if (path.isEmpty()) return emptyList()

        fun isValidChain(chain: List<UUID>): Boolean {
            var expectedParent = effectiveRoot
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
     * Allocates a single-sort-pass locale-collated [Comparator] for [InventoryFolder] names
     * (`Collator.SECONDARY`, tie-broken deterministically by folder UUID).
     */
    fun folderNameComparator(
        locale: Locale = Locale.getDefault(),
    ): Comparator<InventoryFolder> {
        val nameComparator = LocaleFormatters.stringComparator(locale = locale)
        return Comparator { a, b ->
            val cmp = nameComparator.compare(a.name, b.name)
            if (cmp != 0) cmp else a.id.compareTo(b.id)
        }
    }

    /**
     * Allocates a single-sort-pass [Comparator] for [InventoryFolder] entries supporting:
     * - [systemFoldersToTop]: places protected default system folders ([InventoryFolder.isProtectedDefault])
     *   before custom folders.
     * - [alwaysSortFoldersByName]: when `false` and [sortOrder] is [InventorySortOrder.NEWEST_FIRST],
     *   sorts folders within each partition by the newest loaded item `creationDate` in the folder
     *   subtree descending (defaulting empty/unloaded folders to `0`), tie-broken by locale-collated
     *   name ascending and folder UUID ascending.
     */
    fun folderComparator(
        state: InventoryState? = null,
        sortOrder: InventorySortOrder = InventorySortOrder.NAME_ASC,
        systemFoldersToTop: Boolean = false,
        alwaysSortFoldersByName: Boolean = true,
        locale: Locale = Locale.getDefault(),
    ): Comparator<InventoryFolder> {
        val nameComparator = LocaleFormatters.stringComparator(locale = locale)
        val sortByNewestDate = !alwaysSortFoldersByName &&
            sortOrder == InventorySortOrder.NEWEST_FIRST &&
            state != null
        val newestDateMemo = if (sortByNewestDate) HashMap<UUID, Int>() else null
        val visiting = if (sortByNewestDate) HashSet<UUID>() else null

        fun newestCreationDate(folderId: UUID): Int {
            val inv = state ?: return 0
            val memo = newestDateMemo ?: return 0
            val active = visiting ?: return 0
            memo[folderId]?.let { return it }
            if (!active.add(folderId)) return 0
            var maxDate = 0
            val directItems = inv.items[folderId]
            if (directItems != null) {
                for (item in directItems) {
                    if (item.creationDate > maxDate) {
                        maxDate = item.creationDate
                    }
                }
            }
            for (child in inv.children(folderId)) {
                val childMax = newestCreationDate(child.id)
                if (childMax > maxDate) {
                    maxDate = childMax
                }
            }
            active.remove(folderId)
            memo[folderId] = maxDate
            return maxDate
        }

        return Comparator { a, b ->
            if (systemFoldersToTop && a.isProtectedDefault != b.isProtectedDefault) {
                return@Comparator if (a.isProtectedDefault) -1 else 1
            }
            if (sortByNewestDate) {
                val byDate = newestCreationDate(b.id).compareTo(newestCreationDate(a.id))
                if (byDate != 0) return@Comparator byDate
            }
            val byName = nameComparator.compare(a.name, b.name)
            if (byName != 0) byName else a.id.compareTo(b.id)
        }
    }

    /**
     * Allocates a single-sort-pass locale-collated [Comparator] for [InventoryItem] names
     * (`Collator.SECONDARY`, tie-broken deterministically by item UUID).
     */
    fun itemNameComparator(
        locale: Locale = Locale.getDefault(),
        descending: Boolean = false,
    ): Comparator<InventoryItem> {
        val nameComparator = LocaleFormatters.stringComparator(locale = locale, descending = descending)
        return Comparator { a, b ->
            val cmp = nameComparator.compare(a.name, b.name)
            if (cmp != 0) {
                cmp
            } else if (descending) {
                b.id.compareTo(a.id)
            } else {
                a.id.compareTo(b.id)
            }
        }
    }

    private fun newestFirstItemComparator(
        locale: Locale = Locale.getDefault(),
    ): Comparator<InventoryItem> {
        val nameComparator = LocaleFormatters.stringComparator(locale = locale)
        return Comparator { a, b ->
            val byDate = b.creationDate.compareTo(a.creationDate)
            if (byDate != 0) {
                byDate
            } else {
                val byName = nameComparator.compare(a.name, b.name)
                if (byName != 0) byName else a.id.compareTo(b.id)
            }
        }
    }

    /** True when the UI is in direct-folder browse mode (ALL or LIBRARY tab, blank query, and no active filters). */
    fun isBrowseMode(
        query: String,
        filter: InventoryFilterState,
        selectedAssetTypes: Set<Int> = emptySet(),
    ): Boolean = (filter.tab == InventoryTab.ALL || filter.tab == InventoryTab.LIBRARY) &&
        query.isBlank() &&
        !filter.hasActiveItemFilter &&
        selectedAssetTypes.isEmpty()

    /**
     * Returns direct child folders of [folderId] sorted according to [sortOrder], [systemFoldersToTop],
     * [alwaysSortFoldersByName], and [locale] using [state]'s incremental parent-to-children index
     * (O(K log K) for K direct children instead of O(F)).
     */
    fun directChildren(
        state: InventoryState,
        folderId: UUID,
        locale: Locale = Locale.getDefault(),
        sortOrder: InventorySortOrder = InventorySortOrder.NAME_ASC,
        systemFoldersToTop: Boolean = false,
        alwaysSortFoldersByName: Boolean = true,
    ): List<InventoryFolder> {
        val indexed = state.children(folderId)
        if (indexed.size <= 1) return indexed
        return ArrayList(indexed).apply {
            sortWith(
                folderComparator(
                    state = state,
                    sortOrder = sortOrder,
                    systemFoldersToTop = systemFoldersToTop,
                    alwaysSortFoldersByName = alwaysSortFoldersByName,
                    locale = locale,
                ),
            )
        }
    }

    /** Sorts [items] using per-pass locale collation (`Collator.SECONDARY`). */
    fun sortItemsByOrder(
        items: List<InventoryItem>,
        sortOrder: InventorySortOrder,
        locale: Locale = Locale.getDefault(),
    ): List<InventoryItem> = when (sortOrder) {
        InventorySortOrder.NAME_ASC -> items.sortedWith(itemNameComparator(locale = locale))
        InventorySortOrder.NEWEST_FIRST -> items.sortedWith(newestFirstItemComparator(locale = locale))
    }

    /** Coalescing delay for off-main-thread inventory queries during typing or background crawling. */
    fun queryCoalescingDelayMs(
        queryChanged: Boolean,
        isCrawling: Boolean,
        hasPreviousResult: Boolean,
    ): Long = when {
        queryChanged && hasPreviousResult -> 75L
        isCrawling && hasPreviousResult -> 100L
        else -> 0L
    }

    /** Default maximum item count for the quick-recents strip. */
    const val DEFAULT_QUICK_RECENTS_LIMIT: Int = 12

    /**
     * Resolves the bounded quick-recents strip off the main thread on [dispatcher]
     * (defaults to [Dispatchers.Default]) with optional crawl coalescing delay.
     */
    suspend fun resolveQuickRecentItemsOffMainThread(
        state: InventoryState,
        minCreationDateSec: Int,
        limit: Int = DEFAULT_QUICK_RECENTS_LIMIT,
        isCrawling: Boolean = false,
        hasPreviousResult: Boolean = false,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ): List<InventoryItem> {
        val debounceMs = queryCoalescingDelayMs(
            queryChanged = false,
            isCrawling = isCrawling,
            hasPreviousResult = hasPreviousResult,
        )
        if (debounceMs > 0L) {
            delay(debounceMs)
        }
        return withContext(dispatcher) {
            state.recentItems(
                minCreationDateSec = minCreationDateSec,
                sortOrder = InventorySortOrder.NEWEST_FIRST,
                limit = limit,
            )
        }
    }

    /** Runs [resolveVisibleEntries] off the main thread on [dispatcher] (defaults to [Dispatchers.Default]). */
    suspend fun resolveVisibleEntriesOffMainThread(
        state: InventoryState,
        currentFolderId: UUID,
        query: String,
        filter: InventoryFilterState,
        wornWearables: Map<WearableType, List<WornWearable>> = emptyMap(),
        wornAttachmentIds: Set<UUID> = emptySet(),
        selectedAssetTypes: Set<Int> = emptySet(),
        minCreationDateSec: Int = 0,
        sortOrder: InventorySortOrder? = null,
        knownNames: Map<UUID, String> = emptyMap(),
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
        locale: Locale = Locale.getDefault(),
        nowEpochSec: Long = System.currentTimeMillis() / 1000L,
        lastLogoffEpochSec: Long? = null,
        loginEpochSec: Long? = null,
        systemFoldersToTop: Boolean = false,
        alwaysSortFoldersByName: Boolean = true,
    ): InventoryVisibleEntries = withContext(dispatcher) {
        resolveVisibleEntries(
            state = state,
            currentFolderId = currentFolderId,
            query = query,
            filter = filter,
            wornWearables = wornWearables,
            wornAttachmentIds = wornAttachmentIds,
            selectedAssetTypes = selectedAssetTypes,
            minCreationDateSec = minCreationDateSec,
            sortOrder = sortOrder,
            knownNames = knownNames,
            locale = locale,
            nowEpochSec = nowEpochSec,
            lastLogoffEpochSec = lastLogoffEpochSec,
            loginEpochSec = loginEpochSec,
            systemFoldersToTop = systemFoldersToTop,
            alwaysSortFoldersByName = alwaysSortFoldersByName,
        )
    }

    /**
     * Counts known Library folders (the Library root and its descendants present in [InventoryState.folders])
     * whose contents have not yet been loaded. Returns `0` when the grid provides no Library tree.
     */
    fun unloadedLibraryFolderCount(state: InventoryState): Int = state.unloadedLibraryFolderCount

    /**
     * Returns `true` when no background inventory folder crawl is actively running and every known
     * personal and Library folder in [state] has been loaded.
     */
    fun isFullCrawlComplete(
        state: InventoryState,
        crawlProgress: InventoryCrawlProgress = InventoryCrawlProgress(),
    ): Boolean = !crawlProgress.isCrawling &&
        state.unloadedFolderCount == 0 &&
        unloadedLibraryFolderCount(state) == 0

    /**
     * Projects loaded inventory items matching [assetType], deduplicated by [InventoryItem.id]
     * and sorted by locale collation without flattening [items].
     */
    fun projectItemsByAssetType(
        items: Map<UUID, List<InventoryItem>>,
        assetType: Int,
        locale: Locale = Locale.getDefault(),
    ): List<InventoryItem> {
        if (items.isEmpty()) return emptyList()
        val seen = HashSet<UUID>()
        val matches = ArrayList<InventoryItem>()
        for (folderItems in items.values) {
            for (item in folderItems) {
                if (item.assetType == assetType && seen.add(item.id)) {
                    val _ = matches.add(item)
                }
            }
        }
        if (matches.size > 1) {
            matches.sortWith(itemNameComparator(locale = locale))
        }
        return matches
    }

    /** Runs [projectItemsByAssetType] off the main thread on [dispatcher] (defaults to [Dispatchers.Default]). */
    suspend fun projectItemsByAssetTypeOffMainThread(
        items: Map<UUID, List<InventoryItem>>,
        assetType: Int,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
        locale: Locale = Locale.getDefault(),
    ): List<InventoryItem> = withContext(dispatcher) {
        projectItemsByAssetType(items = items, assetType = assetType, locale = locale)
    }

    /**
     * Selects up to [limit] inventory items ordered first by [itemNameComparator]
     * using a bounded max-heap of size [limit], avoiding full-inventory flattening and sorting.
     */
    fun selectTopAttachableItems(
        items: Map<UUID, List<InventoryItem>>,
        limit: Int = 100,
        locale: Locale = Locale.getDefault(),
    ): List<InventoryItem> {
        if (limit <= 0 || items.isEmpty()) return emptyList()
        val itemComparator = itemNameComparator(locale = locale)
        val heap = PriorityQueue(limit, itemComparator.reversed())
        var heapSize = 0
        var worst: InventoryItem? = null
        for (folderItems in items.values) {
            val folderSize = folderItems.size
            for (i in 0 until folderSize) {
                val item = folderItems[i]
                if (heapSize < limit) {
                    val _ = heap.add(item)
                    heapSize++
                    if (heapSize == limit) {
                        worst = heap.peek()
                    }
                } else {
                    val currentWorst = worst ?: continue
                    if (itemComparator.compare(item, currentWorst) < 0) {
                        val _ = heap.poll()
                        val _ = heap.add(item)
                        worst = heap.peek()
                    }
                }
            }
        }
        if (heapSize == 0) return emptyList()
        val result = ArrayList<InventoryItem>(heapSize)
        val _ = result.addAll(heap)
        if (result.size > 1) {
            result.sortWith(itemComparator)
        }
        return result
    }

    /** Runs [selectTopAttachableItems] off the main thread on [dispatcher] (defaults to [Dispatchers.Default]). */
    suspend fun selectTopAttachableItemsOffMainThread(
        items: Map<UUID, List<InventoryItem>>,
        limit: Int = 100,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
        locale: Locale = Locale.getDefault(),
    ): List<InventoryItem> = withContext(dispatcher) {
        selectTopAttachableItems(items = items, limit = limit, locale = locale)
    }

    /**
     * Resolves the target system folder UUID to eagerly fetch for [tab] (`INBOX` -> Received Items,
     * `WORN` -> Current Outfit, `MARKETPLACE` -> Marketplace Listings), or `null` for tabs without
     * a dedicated eager-load folder.
     */
    fun eagerLoadTargetFolderId(
        state: InventoryState,
        tab: InventoryTab,
    ): UUID? = when (tab) {
        InventoryTab.INBOX -> state.receivedItemsFolderId()
        InventoryTab.WORN -> state.currentOutfitFolderId()
        InventoryTab.MARKETPLACE -> state.marketplaceListingsFolderId()
        else -> null
    }

    /**
     * Resolves the active folder target, safety guards, toolbar/outfit capabilities, and refresh
     * targets for [tab] without relying on the `ALL` tab navigation stack when another tab is active.
     */
    fun resolveTabFolderContext(
        state: InventoryState,
        tab: InventoryTab,
        allTabFolderId: UUID?,
        visible: InventoryVisibleEntries,
    ): InventoryTabFolderContext {
        val actionFolderId: UUID? = when (tab) {
            InventoryTab.ALL -> allTabFolderId
            InventoryTab.INBOX -> state.receivedItemsFolderId()
            InventoryTab.WORN -> state.currentOutfitFolderId()
            InventoryTab.MARKETPLACE -> state.marketplaceListingsFolderId()
            InventoryTab.RECENT -> null
            InventoryTab.LIBRARY -> allTabFolderId?.takeIf { state.libraryRootId != null && state.isLibraryFolder(it) }
        }
        val actionFolder = actionFolderId?.let { state.folders[it] }
        val isLibraryContext = tab == InventoryTab.LIBRARY || (actionFolderId != null && state.isLibraryFolder(actionFolderId))
        val trashId = state.trashFolderId()
        val lostAndFoundId = state.lostAndFoundFolderId()
        val isTrashRoot =
            !isLibraryContext &&
                actionFolderId != null &&
                (actionFolder?.typeDefault == 14 || (trashId != null && actionFolderId == trashId))
        val isLostAndFoundRoot =
            !isLibraryContext &&
                actionFolderId != null &&
                (actionFolder?.typeDefault == FOLDER_TYPE_LOST_AND_FOUND || (lostAndFoundId != null && actionFolderId == lostAndFoundId))
        val isInTrashSubtree =
            !isLibraryContext &&
                actionFolderId != null &&
                (isTrashRoot || (trashId != null && state.isInSubtree(actionFolderId, trashId)))
        val isInCurrentOutfitSubtree =
            !isLibraryContext &&
                actionFolderId != null &&
                state.isCurrentOutfitFolder(actionFolderId)
        val isDirectFolderView = actionFolderId != null && !visible.isGlobalSearch && !visible.isRecentView
        val canEmptyTrash = !isLibraryContext && isDirectFolderView && isTrashRoot
        val trashDescendantCount = if (canEmptyTrash) state.trashDescendantCount() else 0
        val canEmptyLostAndFound = !isLibraryContext && isDirectFolderView && isLostAndFoundRoot
        val canCreateInFolder = !isLibraryContext && isDirectFolderView && !isInTrashSubtree && !isInCurrentOutfitSubtree
        val canWearFolderOutfit = isDirectFolderView && !isInTrashSubtree && !isInCurrentOutfitSubtree
        val firstUnloadedPersonalFolderId = state.firstUnloadedPersonalFolderId()
        val firstUnloadedLibraryFolderId = state.firstUnloadedLibraryFolderId()
        val manualRefreshFolderId: UUID? = when (tab) {
            InventoryTab.ALL,
            InventoryTab.INBOX,
            InventoryTab.WORN,
            InventoryTab.MARKETPLACE,
            InventoryTab.LIBRARY,
            -> actionFolderId

            InventoryTab.RECENT -> firstUnloadedPersonalFolderId ?: state.rootId
        }
        val unloadedRefreshFolderId: UUID? = when {
            tab == InventoryTab.LIBRARY -> when {
                actionFolderId != null && actionFolderId !in state.loaded -> actionFolderId
                else -> firstUnloadedLibraryFolderId ?: actionFolderId ?: state.libraryRootId
            }

            tab != InventoryTab.RECENT && actionFolderId != null && actionFolderId !in state.loaded -> actionFolderId

            else -> firstUnloadedPersonalFolderId ?: actionFolderId ?: state.rootId
        }
        val isLibraryTab = tab == InventoryTab.LIBRARY
        val unloadedRefreshCount = if (isLibraryTab) {
            state.unloadedLibraryFolderCount
        } else {
            state.unloadedFolderCount
        }
        val prioritizedActionFolderId = actionFolderId?.takeIf { id ->
            id !in state.loaded &&
                id in state.folders &&
                (if (isLibraryTab) state.isLibraryFolder(id) else !state.isLibraryFolder(id))
        }
        val unloadedRefreshFolderIds: List<UUID> = if (unloadedRefreshCount <= 0) {
            emptyList()
        } else {
            LazyUnloadedFolderIdList(unloadedRefreshCount) {
                buildList(unloadedRefreshCount) {
                    if (prioritizedActionFolderId != null) {
                        add(prioritizedActionFolderId)
                    }
                    for (id in state.folders.keys) {
                        if (id == prioritizedActionFolderId || id in state.loaded) continue
                        val inPartition = if (isLibraryTab) state.isLibraryFolder(id) else !state.isLibraryFolder(id)
                        if (inPartition) {
                            add(id)
                        }
                    }
                }
            }
        }
        return InventoryTabFolderContext(
            actionFolderId = actionFolderId,
            actionFolder = actionFolder,
            isTrashRoot = isTrashRoot,
            isLostAndFoundRoot = isLostAndFoundRoot,
            isInTrashSubtree = isInTrashSubtree,
            isInCurrentOutfitSubtree = isInCurrentOutfitSubtree,
            canEmptyTrash = canEmptyTrash,
            trashDescendantCount = trashDescendantCount,
            canEmptyLostAndFound = canEmptyLostAndFound,
            canCreateInFolder = canCreateInFolder,
            canWearFolderOutfit = canWearFolderOutfit,
            manualRefreshFolderId = manualRefreshFolderId,
            unloadedRefreshFolderId = unloadedRefreshFolderId,
            unloadedRefreshFolderIds = unloadedRefreshFolderIds,
        )
    }

    private class LazyUnloadedFolderIdList(
        override val size: Int,
        private val provider: () -> List<UUID>,
    ) : AbstractList<UUID>() {
        private val delegate: List<UUID> by lazy(LazyThreadSafetyMode.PUBLICATION, provider)

        override fun get(index: Int): UUID = delegate[index]
    }

    /** Returns true when [item] matches [query], [filter.assetFilter], [filter.permissionFilters], and [filter.dateFilter]. */
    fun matchesFilters(
        state: InventoryState,
        item: InventoryItem,
        query: String,
        filter: InventoryFilterState,
        knownNames: Map<UUID, String> = emptyMap(),
        nowEpochSec: Long = System.currentTimeMillis() / 1000L,
        lastLogoffEpochSec: Long? = null,
        loginEpochSec: Long? = null,
    ): Boolean = matchesFilters(
        state = state,
        item = item,
        preparedQuery = PreparedInventoryQuery.from(query),
        filter = filter,
        selectedAssetTypes = emptySet(),
        knownNames = knownNames,
        nowEpochSec = nowEpochSec,
        lastLogoffEpochSec = lastLogoffEpochSec,
        loginEpochSec = loginEpochSec,
    )

    /**
     * Returns true when [item] matches [query], [filter], and optional [selectedAssetTypes],
     * resolving `AT_LINK` targets at most once per item.
     */
    fun matchesFilters(
        state: InventoryState,
        item: InventoryItem,
        query: String,
        filter: InventoryFilterState,
        selectedAssetTypes: Set<Int>,
        knownNames: Map<UUID, String> = emptyMap(),
        nowEpochSec: Long = System.currentTimeMillis() / 1000L,
        lastLogoffEpochSec: Long? = null,
        loginEpochSec: Long? = null,
    ): Boolean = matchesFilters(
        state = state,
        item = item,
        preparedQuery = PreparedInventoryQuery.from(query),
        filter = filter,
        selectedAssetTypes = selectedAssetTypes,
        knownNames = knownNames,
        nowEpochSec = nowEpochSec,
        lastLogoffEpochSec = lastLogoffEpochSec,
        loginEpochSec = loginEpochSec,
    )

    /**
     * Partitioned plan for bulk-moving demo items and folders to Trash, strictly excluding
     * actively worn items, folders containing worn items, Current Outfit, Library,
     * protected system folders, and already-trashed entries.
     */
    data class DemoTrashPlan(
        val folderIds: List<UUID>,
        val itemIds: List<UUID>,
        val skippedCount: Int = 0,
        val skippedWornCount: Int = 0,
    ) {
        val totalTrashableCount: Int get() = folderIds.size + itemIds.size
        val isEmpty: Boolean get() = totalTrashableCount == 0
    }

    /**
     * Returns true when the bulk "Trash demos" action chip should be shown for [filterState].
     * Always hidden on [InventoryTab.LIBRARY] (read-only) and [InventoryTab.WORN] (every entry is actively worn).
     */
    fun shouldShowBulkDemoTrashAction(
        filterState: InventoryFilterState,
        isConnected: Boolean,
    ): Boolean = filterState.demosOnly &&
        filterState.tab != InventoryTab.LIBRARY &&
        filterState.tab != InventoryTab.WORN &&
        isConnected

    private val DEMO_MARKER_REGEX = Regex("""(?i)(?:^|[^a-z])(?:demo|try[\s_-]+me)(?:[^a-z]|$)""")

    /**
     * Pure deterministic matcher checking [text] for standard Second Life demo markers
     * (whole-word `demo`, `[demo]`, `(demo)`, `try me`, `try-me`, `try_me`) while avoiding
     * false positives like `"Demon"`, `"Demolition"`, or `"Pandemonium"`.
     */
    fun isDemoText(text: String?): Boolean {
        if (text.isNullOrBlank()) return false
        return DEMO_MARKER_REGEX.containsMatchIn(text)
    }

    /** Returns true when [folder]'s name matches a standard demo marker. */
    fun isDemoFolder(folder: InventoryFolder): Boolean = isDemoText(folder.name)

    /**
     * Returns true when [item] (or its resolved link target, description, or a non-protected
     * ancestor user folder) matches a standard demo marker.
     */
    fun isDemoItem(
        state: InventoryState,
        item: InventoryItem,
        resolved: InventoryItem = state.resolveItem(item),
    ): Boolean {
        if (isDemoText(item.name) || isDemoText(item.description)) return true
        if (resolved !== item && (isDemoText(resolved.name) || isDemoText(resolved.description))) return true
        if (hasDemoUserAncestorFolder(state, item.parentId)) return true
        if (resolved !== item && resolved.parentId != item.parentId && hasDemoUserAncestorFolder(state, resolved.parentId)) {
            return true
        }
        return false
    }

    private fun hasDemoUserAncestorFolder(state: InventoryState, startFolderId: UUID?): Boolean {
        var cursor = startFolderId
        val visited = HashSet<UUID>()
        while (cursor != null && visited.add(cursor)) {
            val folder = state.folders[cursor] ?: break
            if (
                folder.isProtectedDefault ||
                state.isProtectedFolder(folder.id) ||
                state.isLibraryFolder(folder.id) ||
                state.isCurrentOutfitFolder(folder.id) ||
                folder.id == state.rootId ||
                folder.id == state.libraryRootId
            ) {
                break
            }
            if (isDemoFolder(folder)) return true
            cursor = folder.parentId
        }
        return false
    }

    private fun matchesDemoFilter(
        state: InventoryState,
        item: InventoryItem,
        resolved: InventoryItem,
    ): Boolean {
        if (state.isLibraryItem(item) || state.isItemInCurrentOutfit(item)) return false
        return isDemoItem(state, item, resolved)
    }

    private fun collectDemoFolders(
        state: InventoryState,
        trimmedQuery: String,
        includeTrash: Boolean,
        locale: Locale,
        sortOrder: InventorySortOrder = InventorySortOrder.NAME_ASC,
        systemFoldersToTop: Boolean = false,
        alwaysSortFoldersByName: Boolean = true,
    ): List<InventoryFolder> {
        val trashId = state.trashFolderId()
        return state.folders.values
            .asSequence()
            .filter { folder ->
                !folder.isProtectedDefault &&
                    !state.isProtectedFolder(folder.id) &&
                    !state.isLibraryFolder(folder.id) &&
                    !state.isCurrentOutfitFolder(folder.id) &&
                    folder.id != state.rootId &&
                    folder.id != state.libraryRootId &&
                    (includeTrash || (folder.id != trashId && !state.isFolderInTrash(folder.id))) &&
                    isDemoFolder(folder) &&
                    (trimmedQuery.isEmpty() || folder.name.contains(trimmedQuery, ignoreCase = true))
            }
            .sortedWith(
                folderComparator(
                    state = state,
                    sortOrder = sortOrder,
                    systemFoldersToTop = systemFoldersToTop,
                    alwaysSortFoldersByName = alwaysSortFoldersByName,
                    locale = locale,
                ),
            )
            .toList()
    }

    /**
     * Builds a safe bulk Move to Trash plan from [targets], strictly skipping actively worn items,
     * folders containing actively worn descendants, items and folders in Current Outfit, Library,
     * protected system folders, or already inside Trash, and omitting items/subfolders already
     * covered by a trashable ancestor folder in the same batch.
     */
    fun planBulkDemoTrash(
        state: InventoryState,
        targets: List<InventoryTarget>,
        activeWornItemIds: Set<UUID> = state.activeWornItemIds(),
    ): DemoTrashPlan {
        if (targets.isEmpty() || state.trashFolderId() == null) {
            return DemoTrashPlan(folderIds = emptyList(), itemIds = emptyList(), skippedCount = targets.size)
        }
        val trashableFolderIds = LinkedHashSet<UUID>()
        val candidateItems = ArrayList<InventoryItem>()
        var skipped = 0
        var skippedWorn = 0

        for (target in targets) {
            when (target) {
                is InventoryTarget.Folder -> {
                    val folder = target.folder
                    val baseTrashable = !folder.isProtectedDefault &&
                        !state.isProtectedFolder(folder.id) &&
                        !state.isLibraryFolder(folder.id) &&
                        !state.isCurrentOutfitFolder(folder.id) &&
                        !isProtectedForBulkDelete(state, folder) &&
                        capabilitiesFor(state, target).canMoveToTrash
                    if (!baseTrashable) {
                        skipped++
                    } else if (state.hasWornDescendant(folder.id, activeWornItemIds)) {
                        skipped++
                        skippedWorn++
                    } else {
                        val _ = trashableFolderIds.add(folder.id)
                    }
                }

                is InventoryTarget.Item -> {
                    val item = target.item
                    val baseTrashable = !state.isLibraryItem(item) &&
                        !state.isItemInCurrentOutfit(item) &&
                        !state.isItemInTrash(item) &&
                        capabilitiesFor(state, target).canMoveToTrash
                    if (!baseTrashable) {
                        skipped++
                    } else if (item.id in activeWornItemIds) {
                        skipped++
                        skippedWorn++
                    } else {
                        val _ = candidateItems.add(item)
                    }
                }
            }
        }

        fun hasTrashableAncestor(startParentId: UUID?): Boolean {
            var cursor = startParentId
            val visited = HashSet<UUID>()
            while (cursor != null && visited.add(cursor)) {
                if (cursor in trashableFolderIds) return true
                cursor = state.folders[cursor]?.parentId
            }
            return false
        }

        val finalFolderIds = trashableFolderIds.filterNot { fid ->
            hasTrashableAncestor(state.folders[fid]?.parentId)
        }
        val finalItemIds = LinkedHashSet<UUID>()
        for (item in candidateItems) {
            if (!hasTrashableAncestor(item.parentId)) {
                val _ = finalItemIds.add(item.id)
            }
        }
        return DemoTrashPlan(
            folderIds = finalFolderIds,
            itemIds = finalItemIds.toList(),
            skippedCount = skipped,
            skippedWornCount = skippedWorn,
        )
    }

    /**
     * Returns true when [item] matches [preparedQuery], [filter], and optional [selectedAssetTypes],
     * resolving `AT_LINK` targets at most once per item and reusing the pre-validated query.
     */
    fun matchesFilters(
        state: InventoryState,
        item: InventoryItem,
        preparedQuery: PreparedInventoryQuery,
        filter: InventoryFilterState,
        selectedAssetTypes: Set<Int> = emptySet(),
        knownNames: Map<UUID, String> = emptyMap(),
        nowEpochSec: Long = System.currentTimeMillis() / 1000L,
        lastLogoffEpochSec: Long? = null,
        loginEpochSec: Long? = null,
    ): Boolean {
        if (!filter.effectiveLinkFilter.matches(item.isLink)) {
            return false
        }
        val resolved = state.resolveItem(item)
        if (filter.demosOnly && !matchesDemoFilter(state, item, resolved)) {
            return false
        }
        if (filter.dateFilter.isActive &&
            !filter.dateFilter.matches(
                creationDateSec = resolved.creationDate,
                nowEpochSec = nowEpochSec,
                lastLogoffEpochSec = lastLogoffEpochSec,
                loginEpochSec = loginEpochSec,
            )
        ) {
            return false
        }
        if (preparedQuery.isNotEmpty && !state.matchesSearchQuery(item, preparedQuery, knownNames, resolved)) {
            return false
        }
        val needsAssetType = filter.assetFilter != InventoryAssetFilter.ALL || selectedAssetTypes.isNotEmpty()
        if (needsAssetType) {
            val effType = state.effectiveAssetTypeForResolved(resolved)
            val typeMatches =
                when (filter.assetFilter) {
                    InventoryAssetFilter.ALL -> true
                    InventoryAssetFilter.CLOTHING -> effType == ASSET_CLOTHING || effType == ASSET_BODY_PART
                    InventoryAssetFilter.OBJECTS -> effType == ASSET_OBJECT || effType == ASSET_MESH
                    InventoryAssetFilter.LANDMARKS -> effType == ASSET_LANDMARK
                    InventoryAssetFilter.NOTECARDS -> effType == ASSET_NOTECARD
                    InventoryAssetFilter.TEXTURES -> effType == ASSET_TEXTURE
                    InventoryAssetFilter.ANIMATIONS -> effType == ASSET_ANIMATION || effType == ASSET_GESTURE
                    InventoryAssetFilter.SETTINGS -> effType == ASSET_SETTINGS
                }
            if (!typeMatches) return false
            if (selectedAssetTypes.isNotEmpty() && effType !in selectedAssetTypes) return false
        }
        return matchesPermissionFilters(resolved, filter.permissionFilters)
    }

    private fun matchesPermissionFilters(
        resolved: InventoryItem,
        permissionFilters: Set<InventoryPermissionFilter>,
    ): Boolean {
        for (perm in permissionFilters) {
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

    private fun combinedAssetTypes(
        assetFilter: InventoryAssetFilter,
        selectedAssetTypes: Set<Int>,
    ): Set<Int>? = when {
        assetFilter == InventoryAssetFilter.ALL && selectedAssetTypes.isEmpty() -> null
        assetFilter == InventoryAssetFilter.ALL -> selectedAssetTypes
        selectedAssetTypes.isEmpty() -> assetFilter.assetTypes
        else -> assetFilter.assetTypes intersect selectedAssetTypes
    }

    /**
     * Collects all loaded inventory items whose effective asset type (unwrapping `AT_LINK`) is
     * [ASSET_SETTINGS], filtered by optional [query] on name or description and sorted by name.
     */
    fun collectSettingsItems(
        state: InventoryState,
        query: String = "",
        excludeTrash: Boolean = true,
        locale: Locale = Locale.getDefault(),
    ): List<InventoryItem> {
        val trimmed = query.trim()
        return state
            .allLoadedItems(excludeTrash = excludeTrash)
            .filter { item ->
                if (state.effectiveAssetType(item) != ASSET_SETTINGS) return@filter false
                if (trimmed.isEmpty()) return@filter true
                val resolved = state.resolveItem(item)
                item.name.contains(trimmed, ignoreCase = true) ||
                    resolved.name.contains(trimmed, ignoreCase = true) ||
                    item.description.contains(trimmed, ignoreCase = true) ||
                    resolved.description.contains(trimmed, ignoreCase = true)
            }
            .sortedWith(itemNameComparator(locale = locale))
    }

    /** Runs [collectSettingsItems] off the main thread on [dispatcher] (defaults to [Dispatchers.Default]). */
    suspend fun collectSettingsItemsOffMainThread(
        state: InventoryState,
        query: String = "",
        excludeTrash: Boolean = true,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
        locale: Locale = Locale.getDefault(),
    ): List<InventoryItem> = withContext(dispatcher) {
        collectSettingsItems(
            state = state,
            query = query,
            excludeTrash = excludeTrash,
            locale = locale,
        )
    }

    /**
     * Resolves the [EnvironmentSettingsKind] for an EEP Settings [InventoryItem] using a cached
     * parsed asset when available, falling back to Second Life's `II_FLAGS_SUBTYPE_MASK` (`0xFF`:
     * `0 = Sky`, `1 = Water`, `2 = Day Cycle`).
     */
    fun inferSettingsKind(
        item: InventoryItem,
        cached: ParsedEnvironmentSettings? = null,
    ): EnvironmentSettingsKind {
        if (cached != null) return cached.kind
        return when (item.flags and 0xFF) {
            1 -> EnvironmentSettingsKind.WATER
            2 -> EnvironmentSettingsKind.DAY_CYCLE
            else -> EnvironmentSettingsKind.SKY
        }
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
        knownNames: Map<UUID, String> = emptyMap(),
        locale: Locale = Locale.getDefault(),
        systemFoldersToTop: Boolean = false,
        alwaysSortFoldersByName: Boolean = true,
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
                items = sortItemsByOrder(
                    state.recentItems(
                        minCreationDateSec = minCreationDateSec,
                        assetTypes = effectiveAssetTypes,
                        query = trimmed,
                        sortOrder = sortOrder,
                        knownNames = knownNames,
                    ),
                    sortOrder = sortOrder,
                    locale = locale,
                ),
                isRecentView = true,
                unloadedFolderCount = unloadedCount,
            )
        }
        return if (trimmed.isEmpty()) {
            InventoryVisibleEntries(
                isGlobalSearch = false,
                folders = if (effectiveAssetTypes.isEmpty()) {
                    directChildren(
                        state = state,
                        folderId = currentFolderId,
                        locale = locale,
                        sortOrder = sortOrder,
                        systemFoldersToTop = systemFoldersToTop,
                        alwaysSortFoldersByName = alwaysSortFoldersByName,
                    )
                } else {
                    emptyList()
                },
                items = sortItemsByOrder(
                    state.filterAndSortItems(
                        source = state.items[currentFolderId].orEmpty(),
                        assetTypes = effectiveAssetTypes,
                        sortOrder = sortOrder,
                    ),
                    sortOrder = sortOrder,
                    locale = locale,
                ),
                isRecentView = false,
                unloadedFolderCount = unloadedCount,
            )
        } else {
            InventoryVisibleEntries(
                isGlobalSearch = true,
                folders = if (effectiveAssetTypes.isEmpty()) {
                    state.searchFolders(trimmed, includeTrash = includeTrash)
                        .sortedWith(
                            folderComparator(
                                state = state,
                                sortOrder = sortOrder,
                                systemFoldersToTop = systemFoldersToTop,
                                alwaysSortFoldersByName = alwaysSortFoldersByName,
                                locale = locale,
                            ),
                        )
                } else {
                    emptyList()
                },
                items = sortItemsByOrder(
                    state.searchItems(
                        query = trimmed,
                        assetTypes = effectiveAssetTypes.ifEmpty { null },
                        includeTrash = includeTrash,
                        sortOrder = sortOrder,
                        knownNames = knownNames,
                    ),
                    sortOrder = sortOrder,
                    locale = locale,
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
        wornAttachmentIds: Set<UUID> = emptySet(),
        selectedAssetTypes: Set<Int> = emptySet(),
        minCreationDateSec: Int = 0,
        sortOrder: InventorySortOrder? = null,
        knownNames: Map<UUID, String> = emptyMap(),
        locale: Locale = Locale.getDefault(),
        nowEpochSec: Long = System.currentTimeMillis() / 1000L,
        lastLogoffEpochSec: Long? = null,
        loginEpochSec: Long? = null,
        systemFoldersToTop: Boolean = false,
        alwaysSortFoldersByName: Boolean = true,
    ): InventoryVisibleEntries = resolveVisibleEntriesInternal(
        state = state,
        currentFolderId = currentFolderId,
        query = query,
        filter = filter,
        wornWearables = wornWearables,
        wornAttachmentIds = wornAttachmentIds,
        selectedAssetTypes = selectedAssetTypes,
        minCreationDateSec = minCreationDateSec,
        sortOrder = sortOrder,
        knownNames = knownNames,
        onSort = null,
        locale = locale,
        nowEpochSec = nowEpochSec,
        lastLogoffEpochSec = lastLogoffEpochSec,
        loginEpochSec = loginEpochSec,
        systemFoldersToTop = systemFoldersToTop,
        alwaysSortFoldersByName = alwaysSortFoldersByName,
    )

    fun resolveVisibleEntriesInternal(
        state: InventoryState,
        currentFolderId: UUID,
        query: String,
        filter: InventoryFilterState,
        wornWearables: Map<WearableType, List<WornWearable>> = emptyMap(),
        wornAttachmentIds: Set<UUID> = emptySet(),
        selectedAssetTypes: Set<Int> = emptySet(),
        minCreationDateSec: Int = 0,
        sortOrder: InventorySortOrder? = null,
        knownNames: Map<UUID, String> = emptyMap(),
        onSort: ((Int) -> Unit)? = null,
        locale: Locale = Locale.getDefault(),
        nowEpochSec: Long = System.currentTimeMillis() / 1000L,
        lastLogoffEpochSec: Long? = null,
        loginEpochSec: Long? = null,
        systemFoldersToTop: Boolean = false,
        alwaysSortFoldersByName: Boolean = true,
    ): InventoryVisibleEntries {
        val preparedQuery = PreparedInventoryQuery.from(query)
        val trimmed = preparedQuery.trimmed
        val unloadedCount = state.unloadedFolderCount
        val hasExtraTypeFilter = selectedAssetTypes.isNotEmpty()
        val hasAnyItemFilter = filter.hasActiveItemFilter || hasExtraTypeFilter
        val activeFolderSortOrder = sortOrder ?: InventorySortOrder.NAME_ASC

        fun List<InventoryItem>.sortedByOrder(defaultOrder: InventorySortOrder): List<InventoryItem> {
            onSort?.invoke(size)
            return sortItemsByOrder(this, sortOrder ?: defaultOrder, locale = locale)
        }

        return when (filter.tab) {
            InventoryTab.ALL -> {
                if (preparedQuery.isEmpty && !hasAnyItemFilter) {
                    InventoryVisibleEntries(
                        isGlobalSearch = false,
                        folders = directChildren(
                            state = state,
                            folderId = currentFolderId,
                            locale = locale,
                            sortOrder = activeFolderSortOrder,
                            systemFoldersToTop = systemFoldersToTop,
                            alwaysSortFoldersByName = alwaysSortFoldersByName,
                        ),
                        items = state.items[currentFolderId].orEmpty().sortedByOrder(InventorySortOrder.NAME_ASC),
                        isRecentView = false,
                        unloadedFolderCount = unloadedCount,
                    )
                } else {
                    val hasNonDemoItemFilter =
                        filter.assetFilter != InventoryAssetFilter.ALL ||
                            selectedAssetTypes.isNotEmpty() ||
                            filter.permissionFilters.isNotEmpty() ||
                            filter.dateFilter.isActive ||
                            filter.hasActiveLinkFilter
                    val matchedFolders =
                        if (filter.demosOnly && !hasNonDemoItemFilter) {
                            collectDemoFolders(
                                state = state,
                                trimmedQuery = trimmed,
                                includeTrash = filter.includeTrash,
                                locale = locale,
                                sortOrder = activeFolderSortOrder,
                                systemFoldersToTop = systemFoldersToTop,
                                alwaysSortFoldersByName = alwaysSortFoldersByName,
                            )
                        } else if (preparedQuery.isNotEmpty && !hasAnyItemFilter) {
                            state.searchFolders(trimmed, includeTrash = filter.includeTrash)
                                .sortedWith(
                                    folderComparator(
                                        state = state,
                                        sortOrder = activeFolderSortOrder,
                                        systemFoldersToTop = systemFoldersToTop,
                                        alwaysSortFoldersByName = alwaysSortFoldersByName,
                                        locale = locale,
                                    ),
                                )
                        } else {
                            emptyList()
                        }
                    val activeSortOrder = sortOrder ?: InventorySortOrder.NAME_ASC
                    val matchedItems =
                        if (preparedQuery.isNotEmpty) {
                            val effectiveTypes = combinedAssetTypes(filter.assetFilter, selectedAssetTypes)
                            if (effectiveTypes != null && effectiveTypes.isEmpty()) {
                                emptyList()
                            } else {
                                val searched = state.searchItems(
                                    preparedQuery = preparedQuery,
                                    assetTypes = effectiveTypes,
                                    includeTrash = filter.includeTrash,
                                    sortOrder = activeSortOrder,
                                    knownNames = knownNames,
                                )
                                val filteredSearched = if (
                                    filter.permissionFilters.isEmpty() &&
                                    !filter.demosOnly &&
                                    !filter.dateFilter.isActive &&
                                    filter.effectiveLinkFilter == InventoryLinkFilter.SHOW_LINKS
                                ) {
                                    searched
                                } else {
                                    searched.filter { item ->
                                        if (!filter.effectiveLinkFilter.matches(item.isLink)) {
                                            return@filter false
                                        }
                                        val resolved = state.resolveItem(item)
                                        matchesPermissionFilters(resolved, filter.permissionFilters) &&
                                            (!filter.demosOnly || matchesDemoFilter(state, item, resolved)) &&
                                            (
                                                !filter.dateFilter.isActive ||
                                                    filter.dateFilter.matches(
                                                        creationDateSec = resolved.creationDate,
                                                        nowEpochSec = nowEpochSec,
                                                        lastLogoffEpochSec = lastLogoffEpochSec,
                                                        loginEpochSec = loginEpochSec,
                                                    )
                                                )
                                    }
                                }
                                sortItemsByOrder(filteredSearched, activeSortOrder, locale = locale)
                            }
                        } else {
                            state
                                .allLoadedItems(excludeTrash = !filter.includeTrash)
                                .filter {
                                    matchesFilters(
                                        state = state,
                                        item = it,
                                        preparedQuery = preparedQuery,
                                        filter = filter,
                                        selectedAssetTypes = selectedAssetTypes,
                                        knownNames = knownNames,
                                        nowEpochSec = nowEpochSec,
                                        lastLogoffEpochSec = lastLogoffEpochSec,
                                        loginEpochSec = loginEpochSec,
                                    )
                                }
                                .sortedByOrder(InventorySortOrder.NAME_ASC)
                        }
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
                            (minCreationDateSec <= 0 || it.creationDate >= minCreationDateSec) &&
                                matchesFilters(
                                    state = state,
                                    item = it,
                                    preparedQuery = preparedQuery,
                                    filter = filter,
                                    selectedAssetTypes = selectedAssetTypes,
                                    knownNames = knownNames,
                                    nowEpochSec = nowEpochSec,
                                    lastLogoffEpochSec = lastLogoffEpochSec,
                                    loginEpochSec = loginEpochSec,
                                )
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
                // 2. Live attached items from ViewerSession.wornAttachmentIds
                for (attachmentId in wornAttachmentIds) {
                    val found = state.findItem(attachmentId)?.let { state.resolveItem(it) }
                    if (found != null && seen.add(found.id)) {
                        wornList.add(found)
                    }
                }
                // 3. Current Outfit Folder (FT_CURRENT_OUTFIT = 46) items & resolved links
                val cofId = state.currentOutfitFolderId()
                if (cofId != null) {
                    for (raw in state.items[cofId].orEmpty()) {
                        if (state.effectiveAssetType(raw) == ASSET_LINK_FOLDER) continue
                        val resolved = state.resolveItem(raw)
                        if (seen.add(resolved.id)) {
                            wornList.add(resolved)
                        }
                    }
                }
                val filteredWorn =
                    wornList
                        .filter {
                            matchesFilters(
                                state = state,
                                item = it,
                                preparedQuery = preparedQuery,
                                filter = filter,
                                selectedAssetTypes = selectedAssetTypes,
                                knownNames = knownNames,
                                nowEpochSec = nowEpochSec,
                                lastLogoffEpochSec = lastLogoffEpochSec,
                                loginEpochSec = loginEpochSec,
                            )
                        }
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
                    val hasNonDemoItemFilter =
                        filter.assetFilter != InventoryAssetFilter.ALL ||
                            selectedAssetTypes.isNotEmpty() ||
                            filter.permissionFilters.isNotEmpty() ||
                            filter.dateFilter.isActive ||
                            filter.hasActiveLinkFilter
                    val inboxFolders =
                        if (!hasNonDemoItemFilter) {
                            directChildren(
                                state = state,
                                folderId = inboxId,
                                locale = locale,
                                sortOrder = activeFolderSortOrder,
                                systemFoldersToTop = systemFoldersToTop,
                                alwaysSortFoldersByName = alwaysSortFoldersByName,
                            ).filter { f ->
                                (trimmed.isEmpty() || f.name.contains(trimmed, ignoreCase = true)) &&
                                    (!filter.demosOnly || isDemoFolder(f))
                            }
                        } else {
                            emptyList()
                        }
                    val inboxItems =
                        state.items[inboxId]
                            .orEmpty()
                            .filter {
                                matchesFilters(
                                    state = state,
                                    item = it,
                                    preparedQuery = preparedQuery,
                                    filter = filter,
                                    selectedAssetTypes = selectedAssetTypes,
                                    knownNames = knownNames,
                                    nowEpochSec = nowEpochSec,
                                    lastLogoffEpochSec = lastLogoffEpochSec,
                                    loginEpochSec = loginEpochSec,
                                )
                            }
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

            InventoryTab.MARKETPLACE -> MarketplaceListingsLogic.visibleMarketplaceEntries(state, trimmed, unloadedCount, locale) {
                matchesFilters(
                    state = state,
                    item = it,
                    preparedQuery = preparedQuery,
                    filter = filter,
                    selectedAssetTypes = selectedAssetTypes,
                    knownNames = knownNames,
                    nowEpochSec = nowEpochSec,
                    lastLogoffEpochSec = lastLogoffEpochSec,
                    loginEpochSec = loginEpochSec,
                )
            }

            InventoryTab.LIBRARY -> {
                if (state.libraryRootId == null) {
                    InventoryVisibleEntries(
                        isGlobalSearch = false,
                        folders = emptyList(),
                        items = emptyList(),
                        isRecentView = false,
                        unloadedFolderCount = 0,
                    )
                } else {
                    val libraryUnloadedCount = unloadedLibraryFolderCount(state)
                    if (preparedQuery.isEmpty && !hasAnyItemFilter) {
                        InventoryVisibleEntries(
                            isGlobalSearch = false,
                            folders = directChildren(
                                state = state,
                                folderId = currentFolderId,
                                locale = locale,
                                sortOrder = activeFolderSortOrder,
                                systemFoldersToTop = systemFoldersToTop,
                                alwaysSortFoldersByName = alwaysSortFoldersByName,
                            ),
                            items = state.items[currentFolderId].orEmpty().sortedByOrder(InventorySortOrder.NAME_ASC),
                            isRecentView = false,
                            unloadedFolderCount = libraryUnloadedCount,
                        )
                    } else {
                        val matchedFolders =
                            if (preparedQuery.isNotEmpty && !hasAnyItemFilter) {
                                state.searchLibraryFolders(trimmed)
                                    .sortedWith(
                                        folderComparator(
                                            state = state,
                                            sortOrder = activeFolderSortOrder,
                                            systemFoldersToTop = systemFoldersToTop,
                                            alwaysSortFoldersByName = alwaysSortFoldersByName,
                                            locale = locale,
                                        ),
                                    )
                            } else {
                                emptyList()
                            }
                        val matchedItems =
                            state
                                .allLoadedLibraryItems()
                                .filter {
                                    matchesFilters(
                                        state = state,
                                        item = it,
                                        preparedQuery = preparedQuery,
                                        filter = filter,
                                        selectedAssetTypes = selectedAssetTypes,
                                        knownNames = knownNames,
                                        nowEpochSec = nowEpochSec,
                                        lastLogoffEpochSec = lastLogoffEpochSec,
                                        loginEpochSec = loginEpochSec,
                                    )
                                }
                                .sortedByOrder(InventorySortOrder.NAME_ASC)
                        InventoryVisibleEntries(
                            isGlobalSearch = true,
                            folders = matchedFolders,
                            items = matchedItems,
                            isRecentView = false,
                            unloadedFolderCount = libraryUnloadedCount,
                        )
                    }
                }
            }
        }
    }

    /** Primary single-tap behavior on an [InventoryItem]. */
    fun primaryTapDecision(item: InventoryItem): InventoryPrimaryTapDecision = primaryTapDecisionForType(item.assetType)

    /** Primary single-tap behavior on an [InventoryItem], following loaded `AT_LINK` and `AT_LINK_FOLDER` targets. */
    fun primaryTapDecision(state: InventoryState, item: InventoryItem): InventoryPrimaryTapDecision {
        if (state.isItemInTrash(item)) {
            return InventoryPrimaryTapDecision.OPEN_ACTION_SHEET
        }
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
        ASSET_MATERIAL -> InventoryPrimaryTapDecision.OPEN_MATERIAL_EDITOR
        ASSET_SOUND -> InventoryPrimaryTapDecision.OPEN_SOUND_PREVIEW
        ASSET_ANIMATION -> InventoryPrimaryTapDecision.OPEN_ANIMATION_PREVIEW
        else -> InventoryPrimaryTapDecision.OPEN_ACTION_SHEET
    }

    /** True when the current region advertises `UpdateMaterialAgentInventory` for standalone PBR material authoring. */
    fun hasUpdateMaterialCapability(capabilities: Map<String, String>): Boolean = !capabilities["UpdateMaterialAgentInventory"].isNullOrBlank()

    /** Formats an audio duration in milliseconds as `m:ss`, or `"—"` if unknown or non-positive. */
    fun formatAudioDuration(durationMs: Long): String {
        if (durationMs <= 0L) return "—"
        val totalSeconds = ((durationMs + 500L) / 1000L).coerceAtLeast(1L)
        val minutes = totalSeconds / 60L
        val seconds = totalSeconds % 60L
        return "$minutes:${seconds.toString().padStart(2, '0')}"
    }

    /**
     * Returns `true` when [folder] can be worn, added to, or removed from the avatar's outfit.
     *
     * Excludes the Trash root folder, any folder inside Trash, and Current Outfit (or any
     * descendant of Current Outfit), while allowing both personal folders and read-only Library
     * folders.
     */
    fun canWearFolder(
        state: InventoryState,
        folder: InventoryFolder,
    ): Boolean {
        val trashId = state.trashFolderId()
        val isTrashRoot = folder.typeDefault == FOLDER_TYPE_TRASH || (trashId != null && folder.id == trashId)
        val isCurrentOutfit = folder.typeDefault == 46 || state.isCurrentOutfitFolder(folder.id)
        return !isTrashRoot &&
            !state.isFolderInTrash(folder.id) &&
            !isCurrentOutfit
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
        rlvaAllowsRez: Boolean = true,
        rlvaAllowsShare: Boolean = true,
        activeWornItemIds: Set<UUID> = state.activeWornItemIds(),
        isSecondLifeGrid: Boolean = true,
        allowNoCopyRestoreToWorld: Boolean = false,
    ): InventoryActionCapabilities {
        val trashId = state.trashFolderId()
        val lostAndFoundId = state.lostAndFoundFolderId()
        return when (target) {
            is InventoryTarget.Folder -> {
                val folder = target.folder
                if (state.isLibraryFolder(folder.id)) {
                    return InventoryActionCapabilities(
                        isProtectedSystemFolder = true,
                        isTrashRootFolder = false,
                        isLostAndFoundRootFolder = false,
                        canCreateSubfolder = false,
                        canRename = false,
                        canMove = false,
                        canCopy = false,
                        canCreateLink = false,
                        canRestoreFromTrash = false,
                        canMoveToTrash = false,
                        canDeletePermanentlyWithConfirm = false,
                        canEmptyTrashWithConfirm = false,
                        canEmptyLostAndFoundWithConfirm = false,
                        canShare = false,
                        requiresNoCopyTransferConfirm = false,
                        canViewProperties = false,
                        canUseItemActions = false,
                    )
                }
                val isSystemProtected = state.isSystemProtectedFolder(folder.id)
                val isUserProtected = state.isUserProtectedFolder(folder.id)
                val hasProtectedDescendant = state.hasProtectedDescendant(folder.id)
                val mutationBlocked = isSystemProtected || isUserProtected || hasProtectedDescendant
                val canToggleProtection = isUserProtected || state.canToggleUserProtection(folder.id)
                val isTrashRoot = folder.typeDefault == 14 || (trashId != null && folder.id == trashId)
                val isLostAndFoundRoot =
                    folder.typeDefault == FOLDER_TYPE_LOST_AND_FOUND || (lostAndFoundId != null && folder.id == lostAndFoundId)
                val inTrash = state.isFolderInTrash(folder.id)
                val inTrashSubtree = isTrashRoot || inTrash
                val inCurrentOutfit = state.isCurrentOutfitFolder(folder.id)
                val hasWornDescendant = activeWornItemIds.isNotEmpty() && state.hasWornDescendant(folder.id, activeWornItemIds)
                val hasWornNoCopyDescendant =
                    activeWornItemIds.isNotEmpty() && state.hasWornNoCopyDescendant(folder.id, activeWornItemIds)
                var hasUnshareableDescendant = false
                var hasNoCopyDescendant = false
                var hasUnloadedDescendant = false
                if (!mutationBlocked && !inTrash && !isTrashRoot && !inCurrentOutfit) {
                    val subtreeIds = state.subtreeFolderIds(folder.id)
                    for (fid in subtreeIds) {
                        if (fid !in state.loaded) {
                            hasUnloadedDescendant = true
                        }
                        val folderItems = state.items[fid] ?: continue
                        for (item in folderItems) {
                            if (item.isLink || !item.canOwnerTransfer) {
                                hasUnshareableDescendant = true
                                break
                            }
                            if (!item.canOwnerCopy) {
                                hasNoCopyDescendant = true
                            }
                        }
                        if (hasUnshareableDescendant) break
                    }
                }
                val canShareFolder =
                    rlvaAllowsShare && !mutationBlocked && !inTrash && !isTrashRoot && !inCurrentOutfit && !hasUnshareableDescendant && !hasWornNoCopyDescendant
                val myOutfitsId = state.personalSystemFolderId(FOLDER_TYPE_MY_OUTFITS)
                val inMyOutfits = myOutfitsId != null && state.isInSubtree(folder.id, myOutfitsId)
                val isOutfitFolder = folder.typeDefault == FOLDER_TYPE_OUTFIT
                val parentId = folder.parentId
                val hasValidUngroupParent = parentId != null &&
                    folder.id != state.rootId &&
                    state.isValidDestinationFolder(destinationFolderId = parentId, allowTrash = false)
                val canUngroupFolder =
                    !mutationBlocked &&
                        !inTrashSubtree &&
                        !inCurrentOutfit &&
                        !isOutfitFolder &&
                        !inMyOutfits &&
                        trashId != null &&
                        hasValidUngroupParent
                InventoryActionCapabilities(
                    isProtectedSystemFolder = isSystemProtected,
                    isUserProtectedFolder = isUserProtected,
                    hasProtectedDescendant = hasProtectedDescendant,
                    canToggleProtection = canToggleProtection,
                    isTrashRootFolder = isTrashRoot,
                    isLostAndFoundRootFolder = isLostAndFoundRoot,
                    canCreateSubfolder = !inTrashSubtree && !inCurrentOutfit,
                    canRename = !mutationBlocked && !inCurrentOutfit,
                    canMove = !mutationBlocked && !inCurrentOutfit,
                    canCopy = false,
                    canCreateLink = false,
                    canRestoreFromTrash = !mutationBlocked && !inCurrentOutfit && inTrash,
                    canMoveToTrash = !mutationBlocked && !inCurrentOutfit && trashId != null && !inTrash && !isTrashRoot,
                    canDeletePermanentlyWithConfirm = !mutationBlocked && !inCurrentOutfit && !hasWornDescendant && (inTrash || trashId == null),
                    canEmptyTrashWithConfirm = isTrashRoot && !hasWornDescendant,
                    canEmptyLostAndFoundWithConfirm = isLostAndFoundRoot && !hasWornDescendant,
                    canShare = canShareFolder,
                    requiresNoCopyTransferConfirm = canShareFolder && hasNoCopyDescendant,
                    hasUnloadedShareSubtree = canShareFolder && hasUnloadedDescendant,
                    canViewProperties = false,
                    canUseItemActions = false,
                    canFindAllLinks = !isTrashRoot && !isLostAndFoundRoot && !inTrash && !inCurrentOutfit && folder.id != state.rootId,
                    canReplaceLinks = false,
                    canCleanupBrokenLinks = !isTrashRoot && !isLostAndFoundRoot && !inTrash && !inCurrentOutfit,
                    canUngroup = canUngroupFolder,
                )
            }

            is InventoryTarget.Item -> {
                val item = target.item
                val isFolderLink = item.assetType == ASSET_LINK_FOLDER
                val effType = state.effectiveAssetType(item)
                val isRezzableType = effType == ASSET_OBJECT || effType == ASSET_MESH
                if (state.isLibraryItem(item)) {
                    return InventoryActionCapabilities(
                        isProtectedSystemFolder = false,
                        isTrashRootFolder = false,
                        canCreateSubfolder = false,
                        canRename = false,
                        canMove = false,
                        canCopy = !item.isLink,
                        canCreateLink = state.canCreateLinkTo(item),
                        canRestoreFromTrash = false,
                        canMoveToTrash = false,
                        canDeletePermanentlyWithConfirm = false,
                        canEmptyTrashWithConfirm = false,
                        canShare = false,
                        requiresNoCopyTransferConfirm = false,
                        canViewProperties = true,
                        canUseItemActions = true,
                        canRez = isRezzableType && rlvaAllowsRez,
                        canFindOriginal = item.isLink,
                        canFindAllLinks = true,
                        canReplaceLinks = !isFolderLink,
                        canCleanupBrokenLinks = false,
                    )
                }
                val inTrash = state.isItemInTrash(item)
                val inTrashOrTargetInTrash = state.isItemOrTargetInTrash(item)
                val inCurrentOutfit = state.isItemInCurrentOutfit(item)
                val isActivelyWorn = item.id in activeWornItemIds
                val isActivelyWornNoCopy = isActivelyWorn && !item.canOwnerCopy
                val transferable =
                    rlvaAllowsShare && !inCurrentOutfit && !inTrash && !item.isLink && item.canOwnerTransfer && !isActivelyWornNoCopy
                val resolvedItem = state.resolveItem(item)
                val canRestoreLastPos = !inTrashOrTargetInTrash && isRezzableType && rlvaAllowsRez
                val needsNoCopyRestoreGuard = canRestoreLastPos &&
                    isSecondLifeGrid &&
                    !allowNoCopyRestoreToWorld &&
                    !resolvedItem.canOwnerCopy
                InventoryActionCapabilities(
                    isProtectedSystemFolder = false,
                    isTrashRootFolder = false,
                    canCreateSubfolder = !inCurrentOutfit && (trashId == null || !state.isInSubtree(item.parentId, trashId)),
                    canRename = !inCurrentOutfit,
                    canMove = !inCurrentOutfit,
                    canCopy = !inCurrentOutfit && !inTrash && !item.isLink && item.canOwnerCopy,
                    canCreateLink = state.canCreateLinkTo(item),
                    canRestoreFromTrash = !inCurrentOutfit && inTrash,
                    canMoveToTrash = !inCurrentOutfit && trashId != null && !inTrash,
                    canDeletePermanentlyWithConfirm = !inCurrentOutfit && !isActivelyWorn && (inTrash || trashId == null),
                    canEmptyTrashWithConfirm = false,
                    canShare = transferable,
                    requiresNoCopyTransferConfirm = transferable && !item.canOwnerCopy,
                    canViewProperties = true,
                    canUseItemActions = !inTrashOrTargetInTrash,
                    canRez = !inTrashOrTargetInTrash && isRezzableType && rlvaAllowsRez,
                    canRestoreToLastPosition = canRestoreLastPos,
                    requiresNoCopyRestoreGuard = needsNoCopyRestoreGuard,
                    canFindOriginal = item.isLink,
                    canFindAllLinks = true,
                    canReplaceLinks = !isFolderLink,
                    canCleanupBrokenLinks = false,
                )
            }
        }
    }

    private val ZERO_UUID = UUID(0L, 0L)

    /**
     * Resolves an `ASSET_LINK` (`assetType == 24`) or `ASSET_LINK_FOLDER` (`assetType == 25`) item
     * to its original target in [state], distinguishing resolved targets, targets not yet loaded
     * while background folder sync is incomplete, and broken/purged links.
     */
    fun resolveFindOriginal(
        state: InventoryState,
        item: InventoryItem,
        isCrawlComplete: Boolean = isFullCrawlComplete(state),
    ): FindOriginalResolution = when (item.assetType) {
        ASSET_LINK_FOLDER -> {
            val targetFolderId = state.resolveLinkedFolderId(item)
            if (targetFolderId != null) {
                val folder = state.folders[targetFolderId]
                val parentId = folder?.parentId
                val navPath = if (parentId == null) emptyList() else state.navigationPathTo(parentId)
                FindOriginalResolution.Resolved(
                    targetId = targetFolderId,
                    isFolder = true,
                    isLibrary = state.isLibraryFolder(targetFolderId),
                    navigationPath = navPath,
                )
            } else {
                val missingFolderId = item.assetId
                if (missingFolderId != null && missingFolderId != ZERO_UUID && !isCrawlComplete) {
                    FindOriginalResolution.NotYetLoaded(targetId = missingFolderId, isFolder = true)
                } else {
                    FindOriginalResolution.Broken(targetId = missingFolderId, isFolder = true)
                }
            }
        }

        ASSET_LINK -> {
            val resolved = state.resolveItem(item)
            if (resolved.id != item.id && resolved.assetType == ASSET_LINK_FOLDER) {
                resolveFindOriginal(state, resolved, isCrawlComplete)
            } else if (resolved.id != item.id && !resolved.isLink) {
                val isLibrary = state.isLibraryItem(resolved) || state.isLibraryFolder(resolved.parentId)
                FindOriginalResolution.Resolved(
                    targetId = resolved.id,
                    isFolder = false,
                    isLibrary = isLibrary,
                    navigationPath = state.navigationPathTo(resolved.parentId),
                )
            } else {
                val missingTargetId = resolved.assetId
                val isInvalidOrCycle = missingTargetId == null ||
                    missingTargetId == ZERO_UUID ||
                    missingTargetId == resolved.id ||
                    state.findItem(missingTargetId) != null
                if (isInvalidOrCycle || isCrawlComplete) {
                    FindOriginalResolution.Broken(targetId = missingTargetId, isFolder = false)
                } else {
                    FindOriginalResolution.NotYetLoaded(targetId = missingTargetId, isFolder = false)
                }
            }
        }

        else -> {
            val targetId = state.linkTargetId(item)
            val isLibrary = state.isLibraryItem(item) || state.isLibraryFolder(item.parentId)
            FindOriginalResolution.Resolved(
                targetId = targetId,
                isFolder = false,
                isLibrary = isLibrary,
                navigationPath = state.navigationPathTo(item.parentId),
            )
        }
    }

    /**
     * Resolves an inventory item UUID (such as a worn wearable, worn attachment, or saved outfit
     * link from `OutfitsAndWornTab`) to its reveal target in [InventoryScreen].
     */
    fun resolveRevealTargetById(
        state: InventoryState,
        itemId: UUID,
        isCrawlComplete: Boolean = isFullCrawlComplete(state),
    ): FindOriginalResolution {
        if (itemId == ZERO_UUID) {
            return FindOriginalResolution.Broken(targetId = itemId, isFolder = false)
        }
        val found = state.findItem(itemId)
        if (found != null) {
            return resolveFindOriginal(state, found, isCrawlComplete)
        }
        return if (isCrawlComplete) {
            FindOriginalResolution.Broken(targetId = itemId, isFolder = false)
        } else {
            FindOriginalResolution.NotYetLoaded(targetId = itemId, isFolder = false)
        }
    }

    /** Folder type constants for Trash, Lost and Found, Outfits, Received Items, and Marketplace Listings. */
    const val FOLDER_TYPE_TRASH = 14
    const val FOLDER_TYPE_LOST_AND_FOUND = 16
    const val FOLDER_TYPE_OUTFIT = 47
    const val FOLDER_TYPE_MY_OUTFITS = 48
    const val FOLDER_TYPE_RECEIVED_ITEMS = 50
    const val FOLDER_TYPE_MARKETPLACE_LISTINGS = 53

    /**
     * Returns the single shared parent folder ID for [targets] when all selected entries reside in
     * the same personal folder outside Trash, Current Outfit, Received Items, Marketplace Listings,
     * and Library; returns `null` otherwise.
     */
    fun commonParentFolderIdForSelection(
        state: InventoryState,
        targets: List<InventoryTarget>,
    ): UUID? {
        if (targets.isEmpty()) return null
        var sharedParentId: UUID? = null
        for (target in targets) {
            val parentId = when (target) {
                is InventoryTarget.Folder -> target.folder.parentId
                is InventoryTarget.Item -> target.item.parentId
            } ?: return null
            if (sharedParentId == null) {
                sharedParentId = parentId
            } else if (sharedParentId != parentId) {
                return null
            }
        }
        val parentId = sharedParentId ?: return null
        val parentFolder = state.folders[parentId] ?: return null
        if (state.isLibraryFolder(parentId)) return null
        val trashId = state.trashFolderId()
        if (parentId == trashId || parentFolder.typeDefault == FOLDER_TYPE_TRASH || state.isFolderInTrash(parentId)) {
            return null
        }
        if (state.isCurrentOutfitFolder(parentId)) return null
        val receivedItemsId = state.receivedItemsFolderId()
        if (
            parentFolder.typeDefault == FOLDER_TYPE_RECEIVED_ITEMS ||
            (receivedItemsId != null && state.isInSubtree(parentId, receivedItemsId))
        ) {
            return null
        }
        val marketplaceId = state.marketplaceListingsFolderId()
        if (
            parentFolder.typeDefault == FOLDER_TYPE_MARKETPLACE_LISTINGS ||
            (marketplaceId != null && state.isInSubtree(parentId, marketplaceId))
        ) {
            return null
        }
        return parentId
    }

    /** Result of creating a new folder from a bulk selection and moving the selected entries into it. */
    data class CreateFolderFromSelectionResult(
        val createdFolderId: UUID,
        val moveResult: BulkInventoryResult,
        val cleanedUpEmptyFolder: Boolean,
        val undoCommand: InventoryUndoCommand.Move?,
    )

    /**
     * Creates a new subfolder named [folderName] inside [parentId], moves [targets] into it,
     * trashes the newly created empty folder if every move fails, and builds an
     * [InventoryUndoCommand.Move] for the entries that moved successfully.
     */
    suspend fun executeCreateFolderFromSelection(
        parentId: UUID,
        folderName: String,
        targets: List<InventoryTarget>,
        createFolder: suspend (parentId: UUID, name: String) -> UUID,
        moveTargetsBulk: suspend (
            folderIds: List<UUID>,
            itemIds: List<UUID>,
            destinationFolderId: UUID,
            onProgress: (Int, Int) -> Unit,
        ) -> BulkInventoryResult,
        trashFolder: suspend (folderId: UUID) -> Unit,
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): CreateFolderFromSelectionResult {
        val trimmedName = folderName.trim()
        val newFolderId = createFolder(parentId, trimmedName)
        val folderIds = targets.mapNotNull { (it as? InventoryTarget.Folder)?.folder?.id }
        val itemIds = targets.mapNotNull { (it as? InventoryTarget.Item)?.item?.id }
        val snapshotEntries = targets.mapNotNull { target ->
            when (target) {
                is InventoryTarget.Folder -> target.folder.parentId?.let { prevParent ->
                    InventoryUndoCommand.MovedEntry(
                        id = target.folder.id,
                        isFolder = true,
                        name = target.folder.name,
                        previousParentId = prevParent,
                    )
                }

                is InventoryTarget.Item -> InventoryUndoCommand.MovedEntry(
                    id = target.item.id,
                    isFolder = false,
                    name = target.item.name,
                    previousParentId = target.item.parentId,
                )
            }
        }
        val moveResult = try {
            moveTargetsBulk(folderIds, itemIds, newFolderId, onProgress)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            try {
                trashFolder(newFolderId)
            } catch (cleanupCancelled: CancellationException) {
                throw cleanupCancelled
            } catch (_: Exception) {
                // Best-effort cleanup of empty wrapper folder before rethrowing original error.
            }
            throw e
        }
        if (moveResult.succeeded == 0 && moveResult.failed > 0) {
            var cleanedUp = false
            try {
                trashFolder(newFolderId)
                cleanedUp = true
            } catch (cleanupCancelled: CancellationException) {
                throw cleanupCancelled
            } catch (_: Exception) {
                // Preserve move failure summary even if cleanup fails.
            }
            return CreateFolderFromSelectionResult(
                createdFolderId = newFolderId,
                moveResult = moveResult,
                cleanedUpEmptyFolder = cleanedUp,
                undoCommand = null,
            )
        }
        val succeededEntries = snapshotEntries.filter { it.id !in moveResult.failedIds }
        val undoCommand = if (succeededEntries.isNotEmpty()) {
            InventoryUndoCommand.Move(
                entries = succeededEntries,
                destinationFolderId = newFolderId,
                destinationName = trimmedName,
            )
        } else {
            null
        }
        return CreateFolderFromSelectionResult(
            createdFolderId = newFolderId,
            moveResult = moveResult,
            cleanedUpEmptyFolder = false,
            undoCommand = undoCommand,
        )
    }

    /** Outcome of ungrouping a folder's direct children into its parent folder. */
    sealed interface UngroupFolderOutcome {
        /** The folder had no direct child folders or items after ensuring it was loaded. */
        data object Empty : UngroupFolderOutcome

        /** Direct children were processed; [wrapperTrashed] is true only when moves and wrapper trash succeed. */
        data class Completed(
            val moveResult: BulkInventoryResult,
            val wrapperTrashed: Boolean,
            val undoCommand: InventoryUndoCommand?,
        ) : UngroupFolderOutcome
    }

    /**
     * Fetches [folder] if not yet loaded, aborts with [UngroupFolderOutcome.Empty] when it has no
     * direct children, moves direct child folders and items into `folder.parentId`, trashes
     * [folder] only when zero child moves fail, and builds a reversible [InventoryUndoCommand]
     * (`Batch(Move, Trash)` on full success, or `Move` on partial success or wrapper trash failure).
     */
    suspend fun executeUngroupFolder(
        folder: InventoryFolder,
        currentState: () -> InventoryState,
        fetchFolder: suspend (UUID) -> Unit,
        moveTargetsBulk: suspend (
            folderIds: List<UUID>,
            itemIds: List<UUID>,
            destinationFolderId: UUID,
            onProgress: (Int, Int) -> Unit,
        ) -> BulkInventoryResult,
        trashFolder: suspend (UUID) -> Unit,
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): UngroupFolderOutcome {
        val parentId = folder.parentId ?: return UngroupFolderOutcome.Empty
        if (folder.id !in currentState().loaded) {
            fetchFolder(folder.id)
        }
        val refreshed = currentState()
        val childFolders = refreshed.folders.values.filter { it.parentId == folder.id }
        val childItems = refreshed.items[folder.id].orEmpty()
        if (childFolders.isEmpty() && childItems.isEmpty()) {
            return UngroupFolderOutcome.Empty
        }
        val snapshotEntries = buildList(childFolders.size + childItems.size) {
            for (childFolder in childFolders) {
                add(
                    InventoryUndoCommand.MovedEntry(
                        id = childFolder.id,
                        isFolder = true,
                        name = childFolder.name,
                        previousParentId = folder.id,
                    ),
                )
            }
            for (childItem in childItems) {
                add(
                    InventoryUndoCommand.MovedEntry(
                        id = childItem.id,
                        isFolder = false,
                        name = childItem.name,
                        previousParentId = folder.id,
                    ),
                )
            }
        }
        val moveResult = moveTargetsBulk(
            childFolders.map { it.id },
            childItems.map { it.id },
            parentId,
            onProgress,
        )
        val succeededEntries = snapshotEntries.filter { it.id !in moveResult.failedIds }
        val parentName = refreshed.folders[parentId]?.name.orEmpty()
        val moveUndo = if (succeededEntries.isNotEmpty()) {
            InventoryUndoCommand.Move(
                entries = succeededEntries,
                destinationFolderId = parentId,
                destinationName = parentName,
            )
        } else {
            null
        }
        if (moveResult.hasFailures) {
            return UngroupFolderOutcome.Completed(
                moveResult = moveResult,
                wrapperTrashed = false,
                undoCommand = moveUndo,
            )
        }
        try {
            trashFolder(folder.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val detail = e.message?.takeIf { it.isNotBlank() } ?: "Failed to trash folder"
            return UngroupFolderOutcome.Completed(
                moveResult = moveResult.copy(
                    failed = moveResult.failed + 1,
                    failedIds = moveResult.failedIds + folder.id,
                    errors = moveResult.errors + detail,
                ),
                wrapperTrashed = false,
                undoCommand = moveUndo,
            )
        }
        val trashUndo = InventoryUndoCommand.Trash(
            entries = listOf(
                InventoryUndoCommand.TrashedEntry(
                    id = folder.id,
                    isFolder = true,
                    name = folder.name,
                    previousParentId = parentId,
                ),
            ),
        )
        val batchUndo = if (moveUndo != null) {
            InventoryUndoCommand.Batch(listOf(moveUndo, trashUndo))
        } else {
            trashUndo
        }
        return UngroupFolderOutcome.Completed(
            moveResult = moveResult,
            wrapperTrashed = true,
            undoCommand = batchUndo,
        )
    }

    /**
     * Returns true when [folder] is a protected system folder, user-protected folder, ancestor of a
     * user-protected folder, root folder, Trash root, Lost and Found root, or inside Current Outfit
     * and must never be bulk-deleted or moved.
     */
    fun isProtectedForBulkDelete(state: InventoryState, folder: InventoryFolder): Boolean {
        val trashId = state.trashFolderId()
        return state.isProtectedFolder(folder.id) ||
            state.hasProtectedDescendant(folder.id) ||
            state.isLibraryFolder(folder.id) ||
            state.isCurrentOutfitFolder(folder.id) ||
            folder.id == state.rootId ||
            folder.id == state.libraryRootId ||
            folder.id == trashId ||
            folder.typeDefault == FOLDER_TYPE_TRASH ||
            folder.typeDefault == FOLDER_TYPE_LOST_AND_FOUND
    }

    /** Projection entry for the Protected Folders manager sheet. */
    data class ProtectedFolderEntry(
        val folder: InventoryFolder,
        val parentPath: String,
    )

    /**
     * Resolves and filters all existing user-protected personal folders in [state] by [query]
     * (case-insensitive match on folder name or breadcrumb path). Stale UUIDs missing from
     * [InventoryState.folders] or pointing to system/Library folders are ignored safely.
     */
    fun filterProtectedFolders(
        state: InventoryState,
        query: String = "",
        locale: Locale = Locale.getDefault(),
        folderFallback: String = "Folder",
    ): List<ProtectedFolderEntry> {
        if (state.userProtectedFolderIds.isEmpty()) return emptyList()
        val trimmed = query.trim()
        val entries = ArrayList<ProtectedFolderEntry>()
        for (folderId in state.userProtectedFolderIds) {
            if (!state.isUserProtectedFolder(folderId)) continue
            val folder = state.folders[folderId] ?: continue
            val parentPath = folder.parentId
                ?.let { parentId ->
                    state.folderBreadcrumbFolders(parentId)
                        .joinToString(" > ") { it.name.ifBlank { folderFallback } }
                }
                .orEmpty()
                .ifBlank { state.folders[state.rootId]?.name.orEmpty() }
            if (
                trimmed.isEmpty() ||
                folder.name.contains(trimmed, ignoreCase = true) ||
                parentPath.contains(trimmed, ignoreCase = true)
            ) {
                entries.add(ProtectedFolderEntry(folder = folder, parentPath = parentPath))
            }
        }
        val textComparator = LocaleFormatters.stringComparator(locale = locale)
        entries.sortWith { a, b ->
            val nameCmp = textComparator.compare(a.folder.name, b.folder.name)
            if (nameCmp != 0) {
                nameCmp
            } else {
                val pathCmp = textComparator.compare(a.parentPath, b.parentPath)
                if (pathCmp != 0) pathCmp else a.folder.id.compareTo(b.folder.id)
            }
        }
        return entries
    }

    /**
     * Computes the next [InventorySelectionState] after a bulk inventory operation completes.
     *
     * Non-selection bulk operations (such as bulk demo trash, where [syncSelection] is `false`)
     * and operations invoked outside multi-select mode leave [selectionState] unchanged so
     * failed IDs never leak into hidden selection state.
     */
    fun resolveSelectionAfterBulkOperation(
        selectionState: InventorySelectionState,
        result: BulkInventoryResult,
        syncSelection: Boolean = true,
    ): InventorySelectionState {
        if (!syncSelection || !selectionState.isMultiSelectMode) return selectionState
        return if (result.hasFailures) {
            selectionState.copy(selectedIds = result.failedIds)
        } else {
            selectionState.exitMultiSelect()
        }
    }

    /**
     * Maps failed item IDs from a bulk permissions update back to the visible targets that were
     * selected before the operation ran.
     *
     * Directly selected failed items are retained while still present in [state], and failed
     * descendant items are mapped to their nearest selected ancestor folder by walking `parentId`
     * with cycle protection. Exits multi-select mode when no selected targets remain.
     */
    fun resolveSelectionAfterBulkPermissionsFailure(
        selectionState: InventorySelectionState,
        state: InventoryState,
        failedIds: Set<UUID>,
    ): InventorySelectionState {
        if (!selectionState.isMultiSelectMode) return selectionState
        val selectedIds = selectionState.selectedIds
        if (selectedIds.isEmpty() || failedIds.isEmpty()) {
            return selectionState.exitMultiSelect()
        }

        val mappedIds = LinkedHashSet<UUID>()
        for (failedId in failedIds) {
            if (failedId in selectedIds) {
                if (state.findItem(failedId) != null || failedId in state.folders) {
                    val _ = mappedIds.add(failedId)
                }
                continue
            }
            val item = state.findItem(failedId) ?: continue
            var folderId: UUID? = item.parentId
            val visited = HashSet<UUID>()
            while (folderId != null && visited.add(folderId)) {
                val folder = state.folders[folderId] ?: break
                if (folder.id in selectedIds) {
                    val _ = mappedIds.add(folder.id)
                    break
                }
                folderId = folder.parentId
            }
        }

        return if (mappedIds.isEmpty()) {
            selectionState.exitMultiSelect()
        } else {
            selectionState.copy(selectedIds = mappedIds)
        }
    }

    /**
     * Resolves [selectedIds] to concrete [InventoryTarget]s present in [state], preserving order.
     */
    fun pruneSelection(
        selectionState: InventorySelectionState,
        state: InventoryState,
    ): InventorySelectionState {
        if (selectionState.selectedIds.isEmpty()) return selectionState
        return selectionState.retainValid { id ->
            id in state.folders || state.findItem(id) != null
        }
    }

    fun resolveSelectedTargets(
        state: InventoryState,
        selectedIds: Set<UUID>,
    ): List<InventoryTarget> {
        if (selectedIds.isEmpty()) return emptyList()
        val targets = ArrayList<InventoryTarget>(selectedIds.size)
        for (id in selectedIds) {
            val folder = state.folders[id]
            if (folder != null) {
                targets.add(InventoryTarget.Folder(folder))
                continue
            }
            val item = state.findItem(id)
            if (item != null) {
                targets.add(InventoryTarget.Item(item))
            }
        }
        return targets
    }

    /**
     * Computes the intersection of allowed bulk actions for [targets]:
     * - [InventoryBulkCapabilities.canMove]: every selected target can be moved (excludes protected system folders).
     * - [InventoryBulkCapabilities.canMoveToTrash]: every selected target can move to Trash (excludes protected
     *   system folders, Trash/Lost and Found roots, and entries already in Trash).
     * - [InventoryBulkCapabilities.canWearOrAdd]: every selected target is a non-trashed wearable or attachable item.
     * - [InventoryBulkCapabilities.canDetach]: every selected target is a currently worn (non-mandatory body part)
     *   or attached item.
     * - [InventoryBulkCapabilities.canShare]: every selected target can be shared (transferable non-link items
     *   or non-protected folders outside Trash).
     */
    fun bulkCapabilitiesFor(
        state: InventoryState,
        targets: List<InventoryTarget>,
        wornWearables: Map<WearableType, List<WornWearable>> = emptyMap(),
        wornAttachmentIds: Set<UUID> = emptySet(),
        rlvaAllowsShare: Boolean = true,
        rlvaAllowsRez: Boolean = true,
        isSecondLifeGrid: Boolean = true,
        allowNoCopyRestoreToWorld: Boolean = false,
    ): InventoryBulkCapabilities {
        if (targets.isEmpty()) return InventoryBulkCapabilities()

        var canMove = true
        var canMoveToTrash = true
        var canRestoreFromTrash = true
        var canRestoreToLastPosition = true
        var requiresNoCopyRestoreGuard = false
        var canDeletePermanently = true
        var canWearOrAdd = true
        var canDetach = true
        var canShare = rlvaAllowsShare
        var canEditPermissions = false
        var requiresNoCopy = false
        var hasUnloadedShareSubtree = false
        var hasUnloadedPermissionsSubtree = false
        var hasProtected = false
        val activeWornItemIds = state.activeWornItemIds(
            wornWearables = wornWearables,
            wornAttachmentIds = wornAttachmentIds,
        )

        for (target in targets) {
            val caps = capabilitiesFor(
                state = state,
                target = target,
                rlvaAllowsRez = rlvaAllowsRez,
                rlvaAllowsShare = rlvaAllowsShare,
                activeWornItemIds = activeWornItemIds,
                isSecondLifeGrid = isSecondLifeGrid,
                allowNoCopyRestoreToWorld = allowNoCopyRestoreToWorld,
            )
            if (caps.isProtectedSystemFolder || caps.isUserProtectedFolder || caps.hasProtectedDescendant || caps.isTrashRootFolder) {
                hasProtected = true
            }
            if (target is InventoryTarget.Item && state.isLibraryItem(target.item)) {
                hasProtected = true
            }
            if (target is InventoryTarget.Folder && isProtectedForBulkDelete(state, target.folder)) {
                hasProtected = true
                canMove = false
                canMoveToTrash = false
                canRestoreFromTrash = false
                canDeletePermanently = false
                canShare = false
            }
            if (!caps.canMove) canMove = false
            if (!caps.canMoveToTrash) canMoveToTrash = false
            if (!caps.canRestoreFromTrash) canRestoreFromTrash = false
            if (!caps.canRestoreToLastPosition) canRestoreToLastPosition = false
            if (caps.requiresNoCopyRestoreGuard) requiresNoCopyRestoreGuard = true
            if (!caps.canDeletePermanentlyWithConfirm) canDeletePermanently = false
            if (!caps.canShare) canShare = false
            if (caps.requiresNoCopyTransferConfirm) requiresNoCopy = true
            if (caps.hasUnloadedShareSubtree) hasUnloadedShareSubtree = true

            when (target) {
                is InventoryTarget.Folder -> {
                    canWearOrAdd = false
                    canDetach = false
                    if (isFolderEligibleForBulkPermissions(state, target.folder)) {
                        canEditPermissions = true
                        if (state.subtreeFolderIds(target.folder.id).any { it !in state.loaded }) {
                            hasUnloadedPermissionsSubtree = true
                        }
                    }
                }

                is InventoryTarget.Item -> {
                    val item = target.item
                    if (isItemEditableForBulkPermissions(state, item)) {
                        canEditPermissions = true
                    }
                    if (state.isItemOrTargetInTrash(item) || !isWearableOrAttachable(state, item)) {
                        canWearOrAdd = false
                    }
                    val worn = findWornWearable(state, item, wornWearables)
                    val attached = isItemAttached(item, state, wornAttachmentIds)
                    val detachableWearable = worn != null && !worn.wearableType.isBodyPart
                    if (!detachableWearable && !attached) {
                        canDetach = false
                    }
                }
            }
        }

        val canCreateFolderFromSelection =
            canMove && !hasProtected && commonParentFolderIdForSelection(state, targets) != null

        return InventoryBulkCapabilities(
            selectedCount = targets.size,
            canMove = canMove,
            canCreateFolderFromSelection = canCreateFolderFromSelection,
            canMoveToTrash = canMoveToTrash,
            canRestoreFromTrash = canRestoreFromTrash,
            canRestoreToLastPosition = canRestoreToLastPosition,
            requiresNoCopyRestoreGuard = canRestoreToLastPosition && requiresNoCopyRestoreGuard,
            canDeletePermanently = canDeletePermanently,
            canWearOrAdd = canWearOrAdd,
            canDetach = canDetach,
            canShare = canShare,
            canEditPermissions = canEditPermissions,
            requiresNoCopyTransferConfirm = canShare && requiresNoCopy,
            hasUnloadedShareSubtree = canShare && hasUnloadedShareSubtree,
            hasUnloadedPermissionsSubtree = canEditPermissions && hasUnloadedPermissionsSubtree,
            hasProtectedSelection = hasProtected,
        )
    }

    /**
     * Partitions [items] into copyable items and Second Life guarded no-copy items for the
     * Restore to Last Position safety guard dialog.
     */
    fun partitionRestoreToWorldItems(
        state: InventoryState,
        items: List<InventoryItem>,
        isSecondLifeGrid: Boolean,
        allowNoCopyRestoreToWorld: Boolean = false,
    ): RestoreToWorldPartition {
        if (!isSecondLifeGrid || allowNoCopyRestoreToWorld) {
            return RestoreToWorldPartition(copyableItems = items, guardedNoCopyItems = emptyList())
        }
        val copyable = ArrayList<InventoryItem>(items.size)
        val noCopy = ArrayList<InventoryItem>()
        for (item in items) {
            val resolved = state.resolveItem(item)
            if (resolved.canOwnerCopy) {
                val _ = copyable.add(item)
            } else {
                val _ = noCopy.add(item)
            }
        }
        return RestoreToWorldPartition(copyableItems = copyable, guardedNoCopyItems = noCopy)
    }

    /**
     * Returns true when [item] is eligible for bulk permission updates (excludes Library,
     * inventory links, Trash, and Current Outfit entries).
     */
    fun isItemEditableForBulkPermissions(
        state: InventoryState,
        item: InventoryItem,
    ): Boolean = !state.isLibraryItem(item) &&
        !item.isLink &&
        !state.isItemInTrash(item) &&
        !state.isItemInCurrentOutfit(item)

    /**
     * Returns true when [folder] is a non-protected folder outside Library, Trash, and
     * Current Outfit whose subtree can be traversed for bulk permission updates.
     */
    fun isFolderEligibleForBulkPermissions(
        state: InventoryState,
        folder: InventoryFolder,
    ): Boolean = !isProtectedForBulkDelete(state, folder) && !state.isFolderInTrash(folder.id)

    /**
     * Recursively resolves [selectedTargets] into deduplicated editable items and read-only
     * skip counts for `InventoryBulkPermissionsSheet`.
     */
    fun resolveBulkPermissionTargets(
        state: InventoryState,
        selectedTargets: List<InventoryTarget>,
    ): BulkPermissionsResolution {
        if (selectedTargets.isEmpty()) return BulkPermissionsResolution()
        val seenItemIds = LinkedHashSet<UUID>()
        val editableItems = ArrayList<InventoryItem>()
        val eligibleFolderIds = ArrayList<UUID>()
        var skippedReadOnlyCount = 0
        var hasUnloadedSubtree = false

        fun visitItem(item: InventoryItem) {
            if (!seenItemIds.add(item.id)) return
            if (isItemEditableForBulkPermissions(state, item)) {
                val _ = editableItems.add(item)
            } else {
                skippedReadOnlyCount++
            }
        }

        for (target in selectedTargets) {
            when (target) {
                is InventoryTarget.Item -> visitItem(target.item)

                is InventoryTarget.Folder -> {
                    val folder = target.folder
                    if (!isFolderEligibleForBulkPermissions(state, folder)) continue
                    val _ = eligibleFolderIds.add(folder.id)
                    val subtreeIds = state.subtreeFolderIds(folder.id)
                    for (fid in subtreeIds) {
                        if (fid !in state.loaded) {
                            hasUnloadedSubtree = true
                        }
                        val folderItems = state.items[fid] ?: continue
                        for (item in folderItems) {
                            visitItem(item)
                        }
                    }
                }
            }
        }

        return BulkPermissionsResolution(
            selectedFolderCount = eligibleFolderIds.size,
            eligibleFolderIds = eligibleFolderIds,
            editableItems = editableItems,
            skippedReadOnlyCount = skippedReadOnlyCount,
            hasUnloadedSubtree = hasUnloadedSubtree,
        )
    }

    /**
     * Filters [items] by [selectedCategories]; an empty [selectedCategories] set represents "All".
     */
    fun filterBulkPermissionItems(
        items: List<InventoryItem>,
        selectedCategories: Set<BulkPermissionAssetCategory>,
    ): List<InventoryItem> {
        if (selectedCategories.isEmpty()) return items
        val allowedTypes = HashSet<Int>(selectedCategories.size * 2)
        for (category in selectedCategories) {
            val _ = allowedTypes.addAll(category.assetTypes)
        }
        return items.filter { it.assetType in allowedTypes }
    }

    /**
     * Returns a typed, `@StringRes`-backed explanation when [target] cannot be shared from [state],
     * or `null` when sharing is currently permitted.
     */
    fun shareValidationError(
        state: InventoryState,
        target: InventoryTarget,
        rlvaAllowsShare: Boolean = true,
        activeWornItemIds: Set<UUID> = emptySet(),
    ): InventoryShareBlockedReason? {
        if (!rlvaAllowsShare) return InventoryShareBlockedReason.RLVA_RESTRICTED
        val trashId = state.trashFolderId()
        return when (target) {
            is InventoryTarget.Folder -> {
                val folder = target.folder
                val isTrashRoot = folder.typeDefault == FOLDER_TYPE_TRASH || (trashId != null && folder.id == trashId)
                when {
                    state.isLibraryFolder(folder.id) ->
                        InventoryShareBlockedReason.LIBRARY_FOLDER

                    state.isUserProtectedFolder(folder.id) || state.hasProtectedDescendant(folder.id) ->
                        InventoryShareBlockedReason.USER_PROTECTED_FOLDER

                    state.isSystemProtectedFolder(folder.id) || isProtectedForBulkDelete(state, folder) ->
                        InventoryShareBlockedReason.SYSTEM_FOLDER

                    isTrashRoot || state.isFolderInTrash(folder.id) ->
                        InventoryShareBlockedReason.TRASH_FOLDER

                    state.isCurrentOutfitFolder(folder.id) ->
                        InventoryShareBlockedReason.CURRENT_OUTFIT_FOLDER

                    else -> {
                        for (fid in state.subtreeFolderIds(folder.id)) {
                            for (item in state.items[fid].orEmpty()) {
                                if (item.isLink) {
                                    return InventoryShareBlockedReason.FOLDER_CONTAINS_LINKS
                                }
                                if (!item.canOwnerTransfer) {
                                    return InventoryShareBlockedReason.FOLDER_CONTAINS_NON_TRANSFERABLE
                                }
                            }
                        }
                        if (activeWornItemIds.isNotEmpty() && state.hasWornNoCopyDescendant(folder.id, activeWornItemIds)) {
                            InventoryShareBlockedReason.FOLDER_CONTAINS_WORN_NO_COPY
                        } else {
                            null
                        }
                    }
                }
            }

            is InventoryTarget.Item -> {
                val item = target.item
                when {
                    state.isLibraryItem(item) -> InventoryShareBlockedReason.LIBRARY_ITEM
                    state.isItemInCurrentOutfit(item) -> InventoryShareBlockedReason.CURRENT_OUTFIT_ITEM
                    state.isItemInTrash(item) -> InventoryShareBlockedReason.TRASH_ITEM
                    item.isLink -> InventoryShareBlockedReason.LINK_ITEM
                    !item.canOwnerTransfer -> InventoryShareBlockedReason.NON_TRANSFERABLE_ITEM
                    !item.canOwnerCopy && item.id in activeWornItemIds -> InventoryShareBlockedReason.WORN_NO_COPY_ITEM
                    else -> null
                }
            }
        }
    }

    /**
     * Returns a user-facing explanation when [item] cannot be attached to a group notice from
     * [state], or `null` when attaching is permitted.
     *
     * Second Life group notices require both owner Copy and owner Transfer permissions and do not
     * support inventory links, Library items, Trash items, or Current Outfit items.
     */
    fun groupNoticeAttachmentValidationError(
        state: InventoryState,
        item: InventoryItem,
        rlvaAllowsShare: Boolean = true,
    ): String? = when {
        !rlvaAllowsShare ->
            "Sharing inventory is blocked by RLVa restrictions."

        state.isLibraryItem(item) ->
            "Library items cannot be attached to group notices. Copy the item to your inventory first."

        state.isItemInCurrentOutfit(item) ->
            "Items in Current Outfit cannot be attached to group notices."

        state.isItemInTrash(item) ->
            "Move this item out of Trash before attaching it to a group notice."

        item.isLink ->
            "Inventory links cannot be attached to group notices."

        !item.canOwnerCopy || !item.canOwnerTransfer ->
            "Group notice attachments require Copy and Transfer permissions."

        else -> null
    }

    /**
     * Returns the first typed blocking reason when [targets] cannot be bulk-shared from
     * [state], or `null` when all selected targets are shareable.
     */
    fun bulkShareValidationError(
        state: InventoryState,
        targets: List<InventoryTarget>,
        rlvaAllowsShare: Boolean = true,
        activeWornItemIds: Set<UUID> = emptySet(),
    ): InventoryShareBlockedReason? {
        if (!rlvaAllowsShare) return InventoryShareBlockedReason.RLVA_RESTRICTED
        for (target in targets) {
            val reason = shareValidationError(
                state = state,
                target = target,
                rlvaAllowsShare = rlvaAllowsShare,
                activeWornItemIds = activeWornItemIds,
            )
            if (reason != null) return reason
        }
        return null
    }

    /**
     * Eligible destination folders when bulk-moving [targets]: excludes Trash and its descendants,
     * and excludes every selected folder and its descendants to prevent cycles.
     */
    fun eligibleBulkMoveTargets(
        state: InventoryState,
        targets: List<InventoryTarget>,
    ): List<InventoryFolder> {
        val movingFolderIds = targets.mapNotNull { (it as? InventoryTarget.Folder)?.folder?.id }
        val base = state.eligibleMoveTargets(movingFolderId = null)
        if (movingFolderIds.isEmpty()) return base
        return base.filter { candidate ->
            movingFolderIds.none { movingId -> state.isInSubtree(candidate.id, movingId) }
        }
    }

    /**
     * Formats a concise completion summary for bulk operations, reporting both succeeded and failed
     * counts when partial failures occur.
     */
    fun formatBulkActionSummary(
        actionPastTense: String,
        succeeded: Int,
        failed: Int,
    ): UiText = when {
        failed == 0 && succeeded > 0 -> UiText.PluralResource(
            ViewerHostBridge.pluralRes(ViewerHostPluralKey.SOCIAL_INVENTORY_BULK_SUCCEEDED),
            succeeded,
            actionPastTense,
            succeeded,
        )

        succeeded > 0 && failed > 0 -> UiText.PluralResource(
            ViewerHostBridge.pluralRes(ViewerHostPluralKey.SOCIAL_INVENTORY_BULK_PARTIAL),
            succeeded,
            actionPastTense,
            succeeded,
            failed,
        )

        failed > 0 -> UiText.PluralResource(
            ViewerHostBridge.pluralRes(ViewerHostPluralKey.SOCIAL_INVENTORY_BULK_FAILED),
            failed,
            failed,
        )

        else -> UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_INVENTORY_BULK_NONE_CHANGED))
    }

    /**
     * Resolve the active base outfit folder UUID from Current Outfit Folder `AT_LINK_FOLDER`
     * entries via [InventoryState.activeBaseOutfitFolderId], excluding folders inside Trash.
     */
    fun resolveActiveBaseOutfitFolderId(
        state: InventoryState,
        cofId: UUID?,
    ): UUID? = state.activeBaseOutfitFolderId(cofId)

    /**
     * Filter saved outfit [folders] by optional [selectedTag], optional [targetColorArgb] (ranked
     * by ascending perceptual CIE-Lab distance against [dominantColorsByFolderId]), and
     * case-insensitive substring [query] against the folder name, saved semantic [tagsByFolderId],
     * or any already-loaded child item name (without crawling unloaded folders).
     */
    fun filterSavedOutfits(
        folders: List<InventoryFolder>,
        state: InventoryState,
        query: String,
        tagsByFolderId: Map<UUID, List<OutfitTag>> = emptyMap(),
        selectedTag: OutfitTag? = null,
        dominantColorsByFolderId: Map<UUID, List<Int>> = emptyMap(),
        targetColorArgb: Int? = null,
        maxColorDeltaE: Double = app.linkpoint.viewer.data.OutfitColorPalette.DEFAULT_MAX_DELTA_E,
    ): List<InventoryFolder> {
        val needle = query.trim()
        if (needle.isEmpty() && selectedTag == null && targetColorArgb == null) return folders
        val filtered = folders.filter { folder ->
            val tags = tagsByFolderId[folder.id].orEmpty()
            if (selectedTag != null && tags.none { it.matchesTag(selectedTag) }) {
                return@filter false
            }
            if (needle.isEmpty()) {
                true
            } else if (folder.name.contains(needle, ignoreCase = true) || tags.any { it.matchesQuery(needle) }) {
                true
            } else {
                val children = state.items[folder.id].orEmpty()
                children.any { child ->
                    if (child.assetType == ASSET_LINK_FOLDER) {
                        false
                    } else {
                        child.name.contains(needle, ignoreCase = true) ||
                            state.resolveItem(child).name.contains(needle, ignoreCase = true)
                    }
                }
            }
        }
        if (targetColorArgb == null) return filtered
        return filtered
            .mapIndexedNotNull { index, folder ->
                val palette = dominantColorsByFolderId[folder.id].orEmpty()
                val distance = app.linkpoint.viewer.data.OutfitColorPalette.minCieLabDistance(targetColorArgb, palette)
                    ?: return@mapIndexedNotNull null
                if (distance <= maxColorDeltaE) Triple(folder, distance, index) else null
            }
            .sortedWith(compareBy<Triple<InventoryFolder, Double, Int>> { it.second }.thenBy { it.third })
            .map { it.first }
    }

    /**
     * Filter currently worn [wearables] by case-insensitive substring [query] against item name
     * or wearable slot label.
     */
    fun filterWornWearables(
        wearables: List<WornWearable>,
        query: String,
    ): List<WornWearable> {
        val needle = query.trim()
        if (needle.isEmpty()) return wearables
        return wearables.filter { worn ->
            worn.name.contains(needle, ignoreCase = true) ||
                worn.wearableType.label.contains(needle, ignoreCase = true)
        }
    }

    /**
     * Filter currently worn [attachments] by case-insensitive substring [query] against item name
     * or resolved attachment slot label.
     */
    fun filterWornAttachments(
        attachments: List<InventoryItem>,
        query: String,
        slotLabelFor: (InventoryItem) -> String,
    ): List<InventoryItem> {
        val needle = query.trim()
        if (needle.isEmpty()) return attachments
        return attachments.filter { item ->
            item.name.contains(needle, ignoreCase = true) ||
                slotLabelFor(item).contains(needle, ignoreCase = true)
        }
    }

    /**
     * Resolve a concise human-readable type or wearable slot label for an item inside a saved
     * outfit folder (e.g., `"Shirt"`, `"Shape"`, `"Object link"`).
     */
    fun resolveOutfitContentLabel(
        state: InventoryState,
        item: InventoryItem,
        context: Context? = null,
    ): String {
        val wearableType = state.resolveWearableType(item)
        if (wearableType != null) {
            val resId = ViewerHostBridge.wearableTypeLabelRes(wearableType)
            return if (context != null && resId != 0) context.getString(resId) else wearableType.label
        }
        return if (context != null) {
            assetTypeLabel(state, item, context)
        } else {
            assetTypeLabelEnglish(state, item)
        }
    }

    /** Compute the minimal link diff to reconcile an existing outfit folder with [desiredTargetIds]. */
    fun computeOutfitLinkDiff(
        existingItems: List<InventoryItem>,
        desiredTargetIds: Collection<UUID>,
    ): OutfitLinkDiff = coreComputeOutfitLinkDiff(existingItems, desiredTargetIds)

    /**
     * Compute live worn status and available inline/overflow actions for an individual item entry
     * inside an expanded saved outfit folder, resolving `AT_LINK` targets via [findWornWearable]
     * and [isItemAttached].
     */
    fun resolveSavedOutfitItemActions(
        state: InventoryState,
        item: InventoryItem,
        wornWearables: Map<WearableType, List<WornWearable>>,
        wornAttachmentIds: Set<UUID>,
        context: Context? = null,
    ): SavedOutfitItemActionState {
        val resolved = state.resolveItem(item)
        val isTargetInTrash = state.isItemOrTargetInTrash(item, resolved)
        val resolvedName = resolved.name.ifBlank { item.name }
        val typeLabel = resolveOutfitContentLabel(state, item, context)
        val wornWearable = findWornWearable(state, item, wornWearables)
        val wearableType = wornWearable?.wearableType ?: state.resolveWearableType(item)
        val effectiveType = state.effectiveAssetType(item)
        val isWearableItem = isWearable(state, item) || wornWearable != null
        val isAttachmentItem = !isWearableItem && isAttachableObject(state, item)
        val isWorn = when {
            isWearableItem -> wornWearable != null
            isAttachmentItem -> isItemAttached(item, state, wornAttachmentIds)
            else -> false
        }
        val isMandatoryBodyPart =
            wearableType?.isMandatoryBodyPart == true ||
                (isWearableItem && wearableType == null && effectiveType == ASSET_BODY_PART)
        val supportsLayering = when {
            isAttachmentItem -> true
            isWearableItem -> wearableType?.allowsMultipleLayers ?: (effectiveType != ASSET_BODY_PART)
            else -> false
        }
        val canTakeOffOrDetach = isWorn && !isMandatoryBodyPart && (isWearableItem || isAttachmentItem)
        val canAdd = !isTargetInTrash && (isWearableItem || isAttachmentItem) && supportsLayering
        val canWearReplace = !isTargetInTrash && (isWearableItem || isAttachmentItem) && (!isWorn || supportsLayering)
        val primaryAction = when {
            !isWearableItem && !isAttachmentItem -> SavedOutfitItemPrimaryAction.NONE
            isWorn && isAttachmentItem -> SavedOutfitItemPrimaryAction.DETACH
            isWorn -> SavedOutfitItemPrimaryAction.TAKE_OFF
            isTargetInTrash -> SavedOutfitItemPrimaryAction.NONE
            supportsLayering -> SavedOutfitItemPrimaryAction.ADD
            else -> SavedOutfitItemPrimaryAction.WEAR
        }
        val canEditWearable = isWearableItem && wornWearable != null
        return SavedOutfitItemActionState(
            resolvedName = resolvedName,
            typeLabel = typeLabel,
            isWorn = isWorn,
            isTargetInTrash = isTargetInTrash,
            isAttachment = isAttachmentItem,
            isWearable = isWearableItem,
            isMandatoryBodyPart = isMandatoryBodyPart,
            supportsLayering = supportsLayering,
            primaryAction = primaryAction,
            canAdd = canAdd,
            canWearReplace = canWearReplace,
            canTakeOffOrDetach = canTakeOffOrDetach,
            canRemoveFromOutfit = item.assetType == ASSET_LINK,
            canEditWearable = canEditWearable,
            wornWearable = wornWearable,
        )
    }

    /** Cross-pane transfer eligibility for a single inventory target against a destination folder. */
    data class CrossPaneTransferEligibility(
        val canMove: Boolean = false,
        val canCopy: Boolean = false,
        val canLink: Boolean = false,
    )

    /** Filtered bulk cross-pane transfer plan derived from [crossPaneEligibilityFor]. */
    data class CrossPaneBulkTransferPlan(
        val movableFolders: List<InventoryFolder> = emptyList(),
        val movableItems: List<InventoryItem> = emptyList(),
        val copyableItems: List<InventoryItem> = emptyList(),
        val linkableItems: List<InventoryItem> = emptyList(),
    ) {
        val canMove: Boolean get() = movableFolders.isNotEmpty() || movableItems.isNotEmpty()
        val canCopy: Boolean get() = copyableItems.isNotEmpty()
        val canLink: Boolean get() = linkableItems.isNotEmpty()
        val totalMovableCount: Int get() = movableFolders.size + movableItems.size
    }

    /** Adapted bulk transfer outcome combining [BulkInventoryResult] with ordered succeeded names. */
    data class CrossPaneBulkBatchOutcome(
        val bulkResult: BulkInventoryResult,
        val succeededNames: List<String>,
    )

    /**
     * Evaluates single-target cross-pane move, copy, and link eligibility against [destFolderId].
     *
     * Folder moves allow moving upward to any non-root ancestor while blocking self, immediate
     * parent, protected folders, and descendant cycles (`folder.id !in state.navigationPathTo(destFolderId)`).
     * Copy and link eligibility delegate to [capabilitiesFor] and [InventoryState.canCreateLinkTo]
     * so Trash, Current Outfit, and Library rules stay consistent across single-item and bulk flows.
     */
    fun crossPaneEligibilityFor(
        state: InventoryState,
        target: InventoryTarget,
        destFolderId: UUID,
        capabilities: InventoryActionCapabilities = capabilitiesFor(state, target),
    ): CrossPaneTransferEligibility = when (target) {
        is InventoryTarget.Folder -> CrossPaneTransferEligibility(
            canMove = capabilities.canMove &&
                !isProtectedForBulkDelete(state, target.folder) &&
                target.folder.id != destFolderId &&
                target.folder.parentId != destFolderId &&
                target.folder.id !in state.navigationPathTo(destFolderId),
            canCopy = false,
            canLink = false,
        )

        is InventoryTarget.Item -> CrossPaneTransferEligibility(
            canMove = capabilities.canMove && target.item.parentId != destFolderId,
            canCopy = capabilities.canCopy,
            canLink = capabilities.canCreateLink && state.canCreateLinkTo(target.item),
        )
    }

    /**
     * Evaluates bulk cross-pane move, copy, and link eligibility for [targets] against [destFolderId]
     * using [crossPaneEligibilityFor].
     */
    fun planCrossPaneBulkTransfer(
        state: InventoryState,
        targets: List<InventoryTarget>,
        destFolderId: UUID,
    ): CrossPaneBulkTransferPlan {
        if (targets.isEmpty()) return CrossPaneBulkTransferPlan()
        val movableFolders = ArrayList<InventoryFolder>()
        val movableItems = ArrayList<InventoryItem>()
        val copyableItems = ArrayList<InventoryItem>()
        val linkableItems = ArrayList<InventoryItem>()
        for (target in targets) {
            val eligibility = crossPaneEligibilityFor(state, target, destFolderId)
            when (target) {
                is InventoryTarget.Folder -> {
                    if (eligibility.canMove) movableFolders += target.folder
                }

                is InventoryTarget.Item -> {
                    if (eligibility.canMove) movableItems += target.item
                    if (eligibility.canCopy) copyableItems += target.item
                    if (eligibility.canLink) linkableItems += target.item
                }
            }
        }
        return CrossPaneBulkTransferPlan(
            movableFolders = movableFolders,
            movableItems = movableItems,
            copyableItems = copyableItems,
            linkableItems = linkableItems,
        )
    }

    /** Adapts [InventoryCopyBatchResult] into [CrossPaneBulkBatchOutcome] for shared bulk result handling. */
    fun adaptCopyBatchResult(
        items: List<InventoryItem>,
        batch: InventoryCopyBatchResult,
        formatError: (InventoryItem, Exception?) -> String,
    ): CrossPaneBulkBatchOutcome {
        val itemsById = items.associateBy { it.id }
        val succeededNames = ArrayList<String>()
        val failedIds = LinkedHashSet<UUID>()
        val errors = ArrayList<String>()
        var succeededCount = 0
        var failedCount = 0
        for (outcome in batch.outcomes) {
            val item = itemsById[outcome.sourceItemId]
            if (outcome.succeeded) {
                succeededCount++
                if (item != null) {
                    succeededNames += item.name
                }
            } else {
                failedCount++
                val _ = failedIds.add(outcome.sourceItemId)
                val formatted = if (item != null) {
                    formatError(item, outcome.error)
                } else {
                    outcome.error?.message.orEmpty()
                }
                if (formatted.isNotBlank()) {
                    errors += formatted
                }
            }
        }
        return CrossPaneBulkBatchOutcome(
            bulkResult = BulkInventoryResult(
                succeeded = succeededCount,
                failed = failedCount,
                failedIds = failedIds,
                errors = errors.distinct(),
            ),
            succeededNames = succeededNames,
        )
    }

    /** Builds [InventoryLinkBatchRequest] entries for [items] using [ASSET_LINK] (`AT_LINK`). */
    fun buildLinkBatchRequests(items: List<InventoryItem>): List<InventoryLinkBatchRequest> = items.map { item ->
        InventoryLinkBatchRequest(
            targetId = item.id,
            invType = item.invType,
            name = item.name,
            description = item.description,
            assetType = ASSET_LINK,
        )
    }

    /** Adapts [InventoryLinkBatchResult] into [CrossPaneBulkBatchOutcome] for shared bulk result handling. */
    fun adaptLinkBatchResult(
        batch: InventoryLinkBatchResult,
        formatError: (InventoryLinkBatchRequest, Exception?) -> String,
    ): CrossPaneBulkBatchOutcome {
        val succeededNames = ArrayList<String>()
        val failedIds = LinkedHashSet<UUID>()
        val errors = ArrayList<String>()
        var succeededCount = 0
        var failedCount = 0
        for (outcome in batch.outcomes) {
            if (outcome.succeeded) {
                succeededCount++
                succeededNames += outcome.request.name
            } else {
                failedCount++
                val _ = failedIds.add(outcome.request.targetId)
                val formatted = formatError(outcome.request, outcome.error)
                if (formatted.isNotBlank()) {
                    errors += formatted
                }
            }
        }
        return CrossPaneBulkBatchOutcome(
            bulkResult = BulkInventoryResult(
                succeeded = succeededCount,
                failed = failedCount,
                failedIds = failedIds,
                errors = errors.distinct(),
            ),
            succeededNames = succeededNames,
        )
    }

    /**
     * Formats the completion notice for a bulk cross-pane copy into [folderName], or returns `null`
     * when no items succeeded. Uses [succeededNames] rather than the first input item.
     */
    fun formatCrossPaneCopyNotice(
        succeededNames: List<String>,
        failedCount: Int,
        folderName: String,
        pastTenseLabel: String,
    ): UiText? {
        val succeededCount = succeededNames.size
        if (succeededCount == 0) return null
        val folderLabel: Any = if (folderName.isBlank()) {
            UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_INFO_MY_INVENTORY))
        } else {
            folderName
        }
        return when {
            failedCount == 0 && succeededCount == 1 -> UiText.StringResource(
                ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_INFO_NOTICE_COPIED_ITEM),
                succeededNames.single(),
                folderLabel,
            )

            failedCount == 0 -> UiText.PluralResource(
                ViewerHostBridge.pluralRes(ViewerHostPluralKey.INVENTORY_CLIPBOARD_PASTED_MANY),
                succeededCount,
                succeededCount,
                folderLabel,
            )

            else -> UiText.PluralResource(
                ViewerHostBridge.pluralRes(ViewerHostPluralKey.SOCIAL_INVENTORY_BULK_PARTIAL),
                succeededCount,
                pastTenseLabel,
                succeededCount,
                failedCount,
            )
        }
    }

    /**
     * Formats the completion notice for a bulk cross-pane link batch into [folderName], or returns
     * `null` when no items succeeded. Follows [InventoryClipboardPolicy.formatPasteLinkNotice]
     * patterns and formats singular notices from [succeededNames] rather than the input list.
     */
    fun formatCrossPaneLinkNotice(
        succeededNames: List<String>,
        failedCount: Int,
        folderName: String,
    ): UiText? {
        val succeededCount = succeededNames.size
        if (succeededCount == 0) return null
        val folderLabel: Any = if (folderName.isBlank()) {
            UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_INFO_MY_INVENTORY))
        } else {
            folderName
        }
        return when {
            failedCount == 0 && succeededCount == 1 -> UiText.StringResource(
                ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_INFO_NOTICE_CREATED_LINK),
                succeededNames.single(),
                folderLabel,
            )

            failedCount == 0 -> UiText.PluralResource(
                ViewerHostBridge.pluralRes(ViewerHostPluralKey.INVENTORY_CLIPBOARD_PASTED_LINK_MANY),
                succeededCount,
                succeededCount,
                folderLabel,
            )

            else -> UiText.PluralResource(
                ViewerHostBridge.pluralRes(ViewerHostPluralKey.INVENTORY_CLIPBOARD_PASTED_LINK_PARTIAL),
                succeededCount,
                succeededCount,
                failedCount,
                folderLabel,
            )
        }
    }
}

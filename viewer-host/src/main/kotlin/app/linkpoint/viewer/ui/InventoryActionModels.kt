package app.linkpoint.viewer.ui

import android.content.Context
import androidx.annotation.StringRes
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventorySearchScope
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.viewer.data.InventoryColorLabel
import app.linkpoint.viewer.data.InventoryItemTagEntry
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey
import java.util.UUID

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

/** Typed, `@StringRes`-backed reasons why an inventory item cannot be attached to a group notice. */
enum class GroupNoticeAttachmentBlockedReason(
    @param:StringRes val messageResId: Int,
) {
    RLVA_RESTRICTED(ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_SHARE_BLOCKED_RLVA)),
    LIBRARY_ITEM(ViewerHostBridge.stringRes(ViewerHostStringKey.GROUP_NOTICE_ATTACHMENT_BLOCKED_LIBRARY_ITEM)),
    CURRENT_OUTFIT_ITEM(ViewerHostBridge.stringRes(ViewerHostStringKey.GROUP_NOTICE_ATTACHMENT_BLOCKED_CURRENT_OUTFIT_ITEM)),
    TRASH_ITEM(ViewerHostBridge.stringRes(ViewerHostStringKey.GROUP_NOTICE_ATTACHMENT_BLOCKED_TRASH_ITEM)),
    LINK_ITEM(ViewerHostBridge.stringRes(ViewerHostStringKey.GROUP_NOTICE_ATTACHMENT_BLOCKED_LINK_ITEM)),
    MISSING_COPY_OR_TRANSFER(ViewerHostBridge.stringRes(ViewerHostStringKey.GROUP_NOTICE_ATTACHMENT_BLOCKED_COPY_TRANSFER_REQUIRED)),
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
    OPEN_CALLING_CARD_PROFILE,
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
    val emptyFolderVisibility: EmptyFolderVisibility = EmptyFolderVisibility.DEFAULT,
    val tagFilter: String? = null,
    val colorLabelFilter: InventoryColorLabel? = null,
    val searchScope: InventorySearchScope = InventorySearchScope.ALL,
) {
    val effectiveLinkFilter: InventoryLinkFilter
        get() = linkFilter ?: InventoryLinkFilter.defaultFor(tab)

    val hasActiveLinkFilter: Boolean
        get() = effectiveLinkFilter != InventoryLinkFilter.defaultFor(tab)

    val hasActiveEmptyFolderFilter: Boolean
        get() = emptyFolderVisibility != EmptyFolderVisibility.ALWAYS_SHOW

    val normalizedTagFilter: String?
        get() = tagFilter?.let(InventoryItemTagEntry::normalizeTag)

    val hasActiveTagOrColorFilter: Boolean
        get() = normalizedTagFilter != null || colorLabelFilter != null

    val hasActiveItemFilter: Boolean
        get() = assetFilter != InventoryAssetFilter.ALL ||
            permissionFilters.isNotEmpty() ||
            demosOnly ||
            dateFilter.isActive ||
            hasActiveLinkFilter ||
            hasActiveTagOrColorFilter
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
     * non-default link visibility filtering (`linkFilter`), non-default empty-folder hiding (`emptyFolderVisibility`),
     * custom tag filtering (`tagFilter`), and color label filtering (`colorLabelFilter`).
     */
    val activeFilterCount: Int
        get() = (if (filterState.assetFilter != InventoryAssetFilter.ALL) 1 else 0) +
            selectedAssetTypes.size +
            filterState.permissionFilters.size +
            (if (filterState.includeTrash) 1 else 0) +
            (if (filterState.demosOnly) 1 else 0) +
            (if (filterState.dateFilter.isActive) 1 else 0) +
            (if (filterState.hasActiveLinkFilter) 1 else 0) +
            (if (filterState.hasActiveEmptyFolderFilter) 1 else 0) +
            (if (filterState.normalizedTagFilter != null) 1 else 0) +
            (if (filterState.colorLabelFilter != null) 1 else 0)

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

    /** Toggles or selects a normalized custom tag filter. */
    fun selectTagFilter(tag: String?): InventoryChipFilterSelection {
        val normalized = tag?.let(InventoryItemTagEntry::normalizeTag)
        val next = if (normalized != null && normalized.equals(filterState.normalizedTagFilter, ignoreCase = true)) null else normalized
        return copy(filterState = filterState.copy(tagFilter = next))
    }

    /** Toggles or selects an optional color label filter. */
    fun selectColorLabelFilter(label: InventoryColorLabel?): InventoryChipFilterSelection {
        val next = if (label != null && label == filterState.colorLabelFilter) null else label
        return copy(filterState = filterState.copy(colorLabelFilter = next))
    }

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
    val hasProtectedAncestor: Boolean = false,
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
    val canCopyAssetUuid: Boolean = false,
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
    val canShareAny: Boolean = canShare,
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
            canShareAny ||
            canEditPermissions
}

/** Per-target preflight classification for the Gift Bundle Composer. */
enum class GiftBundlePreflightStatus {
    COPYABLE_TRANSFERABLE,
    NO_COPY_TRANSFERABLE,
    BLOCKED,
}

/** Preflight classification result for a single selected inventory target. */
data class GiftBundlePreflightEntry(
    val target: InventoryTarget,
    val status: GiftBundlePreflightStatus,
    val blockedReason: InventoryShareBlockedReason? = null,
    val hasUnloadedSubtree: Boolean = false,
) {
    val isShareable: Boolean get() = status != GiftBundlePreflightStatus.BLOCKED
    val isNoCopy: Boolean get() = status == GiftBundlePreflightStatus.NO_COPY_TRANSFERABLE
    val isBlocked: Boolean get() = status == GiftBundlePreflightStatus.BLOCKED
}

/** Full preflight partition of selected inventory targets for gift bundle composition. */
data class GiftBundlePreflightResult(
    val entries: List<GiftBundlePreflightEntry>,
    val rlvaRestricted: Boolean = false,
) {
    val shareableEntries: List<GiftBundlePreflightEntry>
        get() = entries.filter { it.isShareable }
    val copyableEntries: List<GiftBundlePreflightEntry>
        get() = entries.filter { it.status == GiftBundlePreflightStatus.COPYABLE_TRANSFERABLE }
    val noCopyEntries: List<GiftBundlePreflightEntry>
        get() = entries.filter { it.isNoCopy }
    val blockedEntries: List<GiftBundlePreflightEntry>
        get() = entries.filter { it.isBlocked }
    val hasUnloadedSubtree: Boolean
        get() = entries.any { it.hasUnloadedSubtree }
    val unloadedFolderIds: List<UUID>
        get() = entries.mapNotNull { entry ->
            val folder = (entry.target as? InventoryTarget.Folder)?.folder
            if (folder != null && entry.hasUnloadedSubtree) folder.id else null
        }
}

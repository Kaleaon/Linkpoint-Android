package app.linkpoint.viewer.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.linkpoint.core.inventory.NotecardEmbeddedItem
import app.linkpoint.core.model.AttachConflictPreview
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventorySortOrder
import app.linkpoint.viewer.data.InventoryItemTagEntry
import app.linkpoint.viewer.data.InventorySmartCollection
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import java.util.UUID

internal class InventoryUiState(
    initialLayoutMode: InventoryLayoutMode,
    private val onPersistLayoutMode: (InventoryLayoutMode) -> Unit,
    initialRecentsStripCollapsed: Boolean,
    private val onPersistRecentsStripCollapsed: (Boolean) -> Unit,
    private val getLastFailedRefreshFolderId: () -> UUID?,
    private val setLastFailedRefreshFolderId: (UUID?) -> Unit,
    private val getNotecardEditorMode: () -> NotecardEditMode?,
    private val setNotecardEditorMode: (NotecardEditMode?) -> Unit,
    private val getLinkManagerRequest: () -> LinkManagerLaunchRequest?,
    private val setLinkManagerRequest: (LinkManagerLaunchRequest?) -> Unit,
    modalSaveableStates: InventoryModalSaveableStates = InventoryModalSaveableStates(),
    initialSortSystemFoldersToTop: Boolean = true,
    private val onPersistSortSystemFoldersToTop: (Boolean) -> Unit = {},
    initialAlwaysSortFoldersByName: Boolean = true,
    private val onPersistAlwaysSortFoldersByName: (Boolean) -> Unit = {},
    initialEmptyFolderVisibility: EmptyFolderVisibility = EmptyFolderVisibility.DEFAULT,
    private val onPersistEmptyFolderVisibility: (EmptyFolderVisibility) -> Unit = {},
) {
    private var layoutModeState by mutableStateOf(initialLayoutMode)
    var layoutMode: InventoryLayoutMode
        get() = layoutModeState
        set(value) {
            if (layoutModeState != value) {
                layoutModeState = value
                onPersistLayoutMode(value)
            }
        }

    fun applyPackDefaultLayoutMode(defaultMode: InventoryLayoutMode) {
        layoutModeState = defaultMode
    }

    private var recentsStripCollapsedState by mutableStateOf(initialRecentsStripCollapsed)
    var recentsStripCollapsed: Boolean
        get() = recentsStripCollapsedState
        set(value) {
            if (recentsStripCollapsedState != value) {
                recentsStripCollapsedState = value
                onPersistRecentsStripCollapsed(value)
            }
        }

    private var sortSystemFoldersToTopState by mutableStateOf(initialSortSystemFoldersToTop)
    var sortSystemFoldersToTop: Boolean
        get() = sortSystemFoldersToTopState
        set(value) {
            if (sortSystemFoldersToTopState != value) {
                sortSystemFoldersToTopState = value
                onPersistSortSystemFoldersToTop(value)
            }
        }

    private var alwaysSortFoldersByNameState by mutableStateOf(initialAlwaysSortFoldersByName)
    var alwaysSortFoldersByName: Boolean
        get() = alwaysSortFoldersByNameState
        set(value) {
            if (alwaysSortFoldersByNameState != value) {
                alwaysSortFoldersByNameState = value
                onPersistAlwaysSortFoldersByName(value)
            }
        }

    private var emptyFolderVisibilityState by mutableStateOf(initialEmptyFolderVisibility)
    var emptyFolderVisibility: EmptyFolderVisibility
        get() = emptyFolderVisibilityState
        set(value) {
            if (emptyFolderVisibilityState != value) {
                emptyFolderVisibilityState = value
                onPersistEmptyFolderVisibility(value)
            }
        }

    var highlightedEntryId by mutableStateOf<UUID?>(null)
    var pendingScrollTarget by mutableStateOf<FindOriginalResolution.Resolved?>(null)
    var baseFilterState by mutableStateOf(InventoryFilterState())
    var recentWindow by mutableStateOf(RecentTimeWindow.LAST_7D)
    var sortOrder by mutableStateOf(InventorySortOrder.NAME_ASC)
    var selectedAssetTypes by mutableStateOf<Set<Int>>(emptySet())
    var error by mutableStateOf<String?>(null)
    var loading by mutableStateOf(false)
    var inventoryLoadAttempt by mutableIntStateOf(0)
    var forceRefreshNonce by mutableIntStateOf(0)
    var lastHandledRefreshNonce by mutableIntStateOf(0)
    var canRetryInventoryLoad by mutableStateOf(false)
    var lastFailedRefreshFolderId: UUID?
        get() = getLastFailedRefreshFolderId()
        set(value) = setLastFailedRefreshFolderId(value)
    var mutationBusy by mutableStateOf(false)

    // Organization & item action dialogs / sheets
    var activeSheetTarget by mutableStateOf<InventoryTarget?>(null)
    var changeThumbnailTarget by modalSaveableStates.changeThumbnailTargetState
    var sharingTarget by mutableStateOf<InventoryTarget?>(null)
    var propertiesItem by mutableStateOf<InventoryItem?>(null)
    var propertiesFeedback by mutableStateOf<AsyncActionFeedback>(AsyncActionFeedback.Idle)
    var createFolderParentId by mutableStateOf<UUID?>(null)
    var newFolderName by mutableStateOf("")
    var showBulkCreateFolderDialog by mutableStateOf(false)
    var bulkCreateFolderName by mutableStateOf("")
    var confirmUngroupFolder by mutableStateOf<InventoryFolder?>(null)
    var renamingTarget by mutableStateOf<InventoryTarget?>(null)
    var renameText by mutableStateOf("")
    var movingTarget by mutableStateOf<InventoryTarget?>(null)
    var copyingTarget by mutableStateOf<InventoryItem?>(null)
    var linkingTarget by mutableStateOf<InventoryItem?>(null)
    var confirmPermanentDelete by mutableStateOf<InventoryTarget?>(null)
    var confirmEmptyTrash by mutableStateOf(false)
    var confirmEmptyLostAndFound by mutableStateOf(false)
    var pendingNoCopyRestoreItems by mutableStateOf<List<InventoryItem>?>(null)

    // Primary tap modals: Landmark teleport confirmation & Notecard UTF-8 reader
    var confirmLandmarkTeleport by mutableStateOf<InventoryItem?>(null)
    var readingNotecard by mutableStateOf<InventoryItem?>(null)
    var notecardBody by mutableStateOf<String?>(null)
    var notecardEmbeddedItemsBlock by mutableStateOf<ByteArray?>(null)
    var notecardEmbeddedItemCount by mutableIntStateOf(0)
    var notecardEmbeddedItems by mutableStateOf<List<NotecardEmbeddedItem>>(emptyList())
    var notecardLoading by mutableStateOf(false)
    var notecardError by mutableStateOf<String?>(null)
    var notecardReloadNonce by mutableIntStateOf(0)
    var editingNotecardItem by mutableStateOf<InventoryItem?>(null)
    var editingNotecardLoading by mutableStateOf(false)
    var editingNotecardError by mutableStateOf<String?>(null)
    var editingNotecardReloadNonce by mutableIntStateOf(0)
    var previewingTexture by modalSaveableStates.previewingTextureState
    var previewingMedia by mutableStateOf<InventoryItem?>(null)
    var editingScript by modalSaveableStates.editingScriptState
    val editingScriptIsNewState = modalSaveableStates.editingScriptIsNewState
    var editingGestureItem by mutableStateOf<InventoryItem?>(null)
    var creatingGestureFolderId by mutableStateOf<UUID?>(null)
    var editingMaterialItem by mutableStateOf<InventoryItem?>(null)
    var creatingMaterialFolderId by mutableStateOf<UUID?>(null)
    var notecardEditorMode: NotecardEditMode?
        get() = getNotecardEditorMode()
        set(value) = setNotecardEditorMode(value)
    val createMenuStateHolder = mutableStateOf<InventoryCreateMenuState?>(null)
    var addToAoItem by mutableStateOf<InventoryItem?>(null)
    var attachPickerItem by mutableStateOf<InventoryItem?>(null)
    var attachPickerInitialFilter by mutableStateOf(AttachmentPointFilter.ALL)
    var pendingAttachConflict by mutableStateOf<AttachConflictPreview?>(null)
    var outfitNotice by mutableStateOf<String?>(null)
    var showAssetUpload by modalSaveableStates.showAssetUploadState
    var launchBulkPickerOnOpen by modalSaveableStates.launchBulkPickerOnOpenState

    fun showOutfitNotice(message: String) {
        outfitNotice = message
        error = null
    }

    fun showOutfitError(message: String) {
        error = message
        outfitNotice = null
    }
    var uploadTargetFolderId by modalSaveableStates.uploadTargetFolderIdState
    var folderActionsMenuExpanded by mutableStateOf(false)
    var showFilterSheet by mutableStateOf(false)
    var showProtectedFoldersSheet by mutableStateOf(false)
    var showInventoryHygieneSheet by mutableStateOf(false)
    var smartCollections by mutableStateOf<List<InventorySmartCollection>>(emptyList())
    var activeSmartCollectionId by mutableStateOf<String?>(null)
    var activeSmartCollectionBaselineRecentWindow by mutableStateOf<RecentTimeWindow?>(null)
    var pendingSmartCollectionTabSwitchTarget by mutableStateOf<InventoryTab?>(null)

    fun clearActiveSmartCollection() {
        activeSmartCollectionId = null
        activeSmartCollectionBaselineRecentWindow = null
        pendingSmartCollectionTabSwitchTarget = null
    }
    var itemTags by mutableStateOf<Map<UUID, InventoryItemTagEntry>>(emptyMap())
    var showSaveSmartCollectionDialog by mutableStateOf(false)
    var managingSmartCollection by mutableStateOf<InventorySmartCollection?>(null)
    var taggingTarget by modalSaveableStates.taggingTargetState
    var linkManagerRequest: LinkManagerLaunchRequest?
        get() = getLinkManagerRequest()
        set(value) = setLinkManagerRequest(value)
    var confirmApplySettingsParcel by mutableStateOf<InventoryItem?>(null)

    // Multi-select & bulk action state
    var selectionState by mutableStateOf(InventorySelectionState())
    var focusedTarget by mutableStateOf<InventoryTarget?>(null)
    var pipBoySearchExpanded by mutableStateOf(false)
    var pipBoyFiltersExpanded by mutableStateOf(false)
    var pipBoyInspectorExpanded by mutableStateOf(true)
    var bulkProgress by mutableStateOf<Pair<Int, Int>?>(null)
    var bulkActionVerb by mutableStateOf<String?>(null)
    var confirmBulkDelete by mutableStateOf(false)
    var pendingDemoTrashPlan by mutableStateOf<InventoryActionLogic.DemoTrashPlan?>(null)
    var showBulkMovePicker by mutableStateOf(false)
    var showBulkSharePicker by mutableStateOf(false)
    var showBulkPermissionsSheet by mutableStateOf(false)
    var confirmBulkPermanentDelete by mutableStateOf(false)
    var bulkFailureDetails by mutableStateOf<List<String>>(emptyList())
    var asyncVisible by mutableStateOf<InventoryVisibleEntries?>(null)
    var lastAsyncQuery by mutableStateOf("")
    var resolvedSearchKnownNames by mutableStateOf<Map<UUID, String>>(emptyMap())
}

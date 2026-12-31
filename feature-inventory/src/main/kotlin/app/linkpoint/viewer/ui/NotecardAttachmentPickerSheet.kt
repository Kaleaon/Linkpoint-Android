package app.linkpoint.viewer.ui

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.inventory.NotecardParser
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

/** Eligibility evaluation for attaching an inventory item to a notecard. */
data class NotecardAttachCandidateEvaluation(
    val canAttach: Boolean,
    val blockedReason: String?,
)

/**
 * Pure, JVM-testable validation logic for [NotecardAttachmentPickerSheet].
 */
object NotecardAttachmentPickerLogic {
    /** Resolves direct child folders and direct items inside [currentFolderId] without scanning other folders. */
    fun browseFolderEntries(
        state: InventoryState,
        currentFolderId: UUID,
        locale: Locale = Locale.getDefault(),
    ): InventoryVisibleEntries = InventorySharePickerLogic.browseFolderEntries(
        state = state,
        currentFolderId = currentFolderId,
        locale = locale,
    )

    /** Resolves personal inventory folders and items for [NotecardAttachmentPickerSheet] via [InventorySharePickerLogic]. */
    fun filterEntries(
        state: InventoryState,
        currentFolderId: UUID,
        query: String,
        locale: Locale = Locale.getDefault(),
    ): InventoryVisibleEntries = InventorySharePickerLogic.filterEntries(
        state = state,
        currentFolderId = currentFolderId,
        query = query,
        locale = locale,
    )

    /** Runs [filterEntries] off the main thread on [dispatcher] (defaults to [Dispatchers.Default]). */
    suspend fun filterEntriesOffMainThread(
        state: InventoryState,
        currentFolderId: UUID,
        query: String,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
        locale: Locale = Locale.getDefault(),
    ): InventoryVisibleEntries = InventorySharePickerLogic.filterEntriesOffMainThread(
        state = state,
        currentFolderId = currentFolderId,
        query = query,
        dispatcher = dispatcher,
        locale = locale,
    )

    fun evaluateItem(
        state: InventoryState,
        item: InventoryItem,
    ): NotecardAttachCandidateEvaluation {
        val blockedReason = NotecardParser.embedEligibilityError(state, item)
        return NotecardAttachCandidateEvaluation(
            canAttach = blockedReason == null,
            blockedReason = blockedReason,
        )
    }
}

/**
 * Searchable modal bottom sheet backed by `session.inventory` for selecting copyable and
 * transferable inventory items to embed into a notecard.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotecardAttachmentPickerSheet(
    host: ViewerHost,
    onSelectItem: (InventoryItem) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val session = host.session
    val inv by session.inventory.collectAsStateWithLifecycle()
    val crawlProgress by session.inventoryCrawlProgress.collectAsStateWithLifecycle()
    val sessionState by session.state.collectAsStateWithLifecycle()
    val isConnected = sessionState == ConnectionState.CONNECTED
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by session.rlvaRestrictions.collectAsStateWithLifecycle()
    val rlvaInventoryLocked = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !session.rlva.canOpenInventory()
    }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val title = stringResource(ViewerResourceBridge.stringResByName("notecard_attach_picker_title", "Attach Inventory Item"))
    val closeCd = stringResource(ViewerResourceBridge.stringResByName("notecard_close_cd", "Close notecard"))

    ThemedBottomSheet(
        title = title,
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        onClose = onDismiss,
        closeTestTag = "notecard_attach_picker_close",
        closeContentDescription = closeCd,
        compactBodyHeaderReserve = 180.dp,
        scrollableBody = false,
        modifier = modifier.testTag("notecard_attach_picker_sheet"),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
    ) {
        NotecardAttachmentPickerSheetContent(
            inv = inv,
            onFetchFolder = { folderId -> session.fetchInventoryFolder(folderId) },
            onSelectItem = onSelectItem,
            searchFieldModifier = Modifier.worldTextInputFocus(host.worldInput),
            isConnected = isConnected,
            isCrawling = crawlProgress.isCrawling,
            onDismiss = onDismiss,
            rlvaInventoryLocked = rlvaInventoryLocked,
            onRlvaEmergencyClear = { session.clearRlvaRestrictions() },
            onRlvaDisable = { host.setRlvaEnabled(false) },
            showHeader = false,
        )
    }
}

@Composable
fun NotecardAttachmentPickerSheetContent(
    inv: InventoryState,
    onFetchFolder: suspend (UUID) -> Unit,
    onSelectItem: (InventoryItem) -> Unit,
    modifier: Modifier = Modifier,
    searchFieldModifier: Modifier = Modifier,
    isConnected: Boolean = true,
    isCrawling: Boolean = false,
    onDismiss: () -> Unit = {},
    rlvaInventoryLocked: Boolean = false,
    onRlvaEmergencyClear: () -> Unit = {},
    onRlvaDisable: () -> Unit = {},
    showHeader: Boolean = true,
) {
    var inlineFeedback by remember { mutableStateOf<AsyncActionFeedback>(AsyncActionFeedback.Idle) }
    val title = stringResource(ViewerResourceBridge.stringResByName("notecard_attach_picker_title", "Attach Inventory Item"))
    val closeCd = stringResource(ViewerResourceBridge.stringResByName("notecard_close_cd", "Close notecard"))
    val searchLabel = stringResource(FeatureInventoryR.string.notecard_attach_picker_search_label)
    val upCd = stringResource(FeatureInventoryR.string.notecard_attach_picker_back_cd)
    val emptyFolderMsg = stringResource(FeatureInventoryR.string.notecard_attach_picker_empty)
    val noMatchesMsg = stringResource(FeatureInventoryR.string.notecard_attach_picker_no_matches)
    val copyTransferRequiredMsg = stringResource(FeatureInventoryR.string.notecard_attach_copy_transfer_required)

    InventoryPickerBrowserContent(
        inv = inv,
        isConnected = isConnected,
        isCrawling = isCrawling,
        title = title,
        closeContentDescription = closeCd,
        testTagPrefix = "notecard_attach_picker",
        showHeader = showHeader,
        guardMessage = null,
        inlineFeedback = inlineFeedback,
        onDismissInlineFeedback = { inlineFeedback = AsyncActionFeedback.Idle },
        onFetchFolder = onFetchFolder,
        onDismiss = onDismiss,
        itemActionEnabled = true,
        evaluateItem = { item ->
            val eval = NotecardAttachmentPickerLogic.evaluateItem(inv, item)
            InventoryPickerItemPresentation(
                isEligible = eval.canAttach,
                blockedReason = eval.blockedReason,
            )
        },
        onItemClick = { item ->
            val eval = NotecardAttachmentPickerLogic.evaluateItem(inv, item)
            if (eval.canAttach) {
                inlineFeedback = AsyncActionFeedback.Idle
                onSelectItem(item)
                onDismiss()
            } else {
                inlineFeedback = AsyncActionFeedback.Error(
                    eval.blockedReason ?: copyTransferRequiredMsg,
                )
            }
        },
        folderActionFor = null,
        modifier = modifier,
        searchFieldModifier = searchFieldModifier,
        iconForAssetType = NotecardReaderLogic::iconForAssetType,
        emptyFolderMessage = emptyFolderMsg,
        noSearchMatchesMessage = noMatchesMsg,
        searchLabel = searchLabel,
        upContentDescription = upCd,
        rlvaInventoryLocked = rlvaInventoryLocked,
        onRlvaEmergencyClear = onRlvaEmergencyClear,
        onRlvaDisable = onRlvaDisable,
    )
}

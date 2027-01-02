package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.BulkInventoryResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.InventoryCrawlProgress
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.net.GridCapabilityProfile
import app.linkpoint.core.net.GridPlatform
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class InventoryMutationGateRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val objectsFolderId = UUID.fromString("00000000-0000-4000-8000-000000000006")
    private val subFolderId = UUID.fromString("00000000-0000-4000-8000-000000000009")
    private val trashFolderId = UUID.fromString("00000000-0000-4000-8000-000000000014")
    private val lostAndFoundFolderId = UUID.fromString("00000000-0000-4000-8000-000000000016")
    private val friendId = UUID.fromString("11111111-1111-4111-8111-111111111111")

    private val sampleItem = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000001"),
        parentId = objectsFolderId,
        name = "Vintage Lamp",
        assetType = InventoryActionLogic.ASSET_OBJECT,
        invType = 6,
        description = "Warm desk lamp",
        assetId = UUID.fromString("90000000-0000-4000-8000-000000000001"),
        baseMask = InventoryItem.PERM_ALL,
        ownerMask = InventoryItem.PERM_ALL,
    )

    private val settingsItem = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000002"),
        parentId = objectsFolderId,
        name = "Sunset Sky",
        assetType = InventoryActionLogic.ASSET_SETTINGS,
        invType = 25,
        description = "",
        assetId = UUID.fromString("90000000-0000-4000-8000-000000000002"),
        baseMask = InventoryItem.PERM_ALL,
        ownerMask = InventoryItem.PERM_ALL,
    )

    private val objectsFolder = InventoryFolder(objectsFolderId, rootId, "Objects", 6, 1)
    private val subFolder = InventoryFolder(subFolderId, objectsFolderId, "Archive", -1, 1)
    private val trashFolder = InventoryFolder(trashFolderId, rootId, "Trash", 14, 1)
    private val lostAndFoundFolder = InventoryFolder(lostAndFoundFolderId, rootId, "Lost And Found", 16, 1)

    private fun sampleInventory(): InventoryState = InventoryState(
        rootId = rootId,
        folders = linkedMapOf(
            rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
            objectsFolderId to objectsFolder,
            subFolderId to subFolder,
            trashFolderId to trashFolder,
            lostAndFoundFolderId to lostAndFoundFolder,
        ),
        items = linkedMapOf(
            objectsFolderId to listOf(sampleItem, settingsItem),
        ),
        loaded = setOf(rootId, objectsFolderId, subFolderId, trashFolderId, lostAndFoundFolderId),
    )

    private fun createUiState(): InventoryUiState {
        var lastFailed: UUID? = null
        var notecardMode: NotecardEditMode? = null
        var linkManagerReq: LinkManagerLaunchRequest? = null
        return InventoryUiState(
            initialLayoutMode = InventoryLayoutMode.LIST,
            onPersistLayoutMode = {},
            initialRecentsStripCollapsed = false,
            onPersistRecentsStripCollapsed = {},
            getLastFailedRefreshFolderId = { lastFailed },
            setLastFailedRefreshFolderId = { lastFailed = it },
            getNotecardEditorMode = { notecardMode },
            setNotecardEditorMode = { notecardMode = it },
            getLinkManagerRequest = { linkManagerReq },
            setLinkManagerRequest = { linkManagerReq = it },
        )
    }

    private fun createHost(prefsName: String, state: ConnectionState = ConnectionState.CONNECTED): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app, Prefs(sp)).also { host ->
            setSessionFlow(host.session, "_state", state)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    @Test
    fun mutationGateStateDerivesCanMutate() {
        assertTrue(InventoryMutationGateState(isConnected = true, isBusy = false).canMutate)
        assertFalse(InventoryMutationGateState(isConnected = false, isBusy = false).canMutate)
        assertFalse(InventoryMutationGateState(isConnected = true, isBusy = true).canMutate)
        assertFalse(InventoryMutationGateState(isConnected = false, isBusy = true).canMutate)
    }

    @Test
    fun renameDialogDisablesConfirmOnDisconnectPreservesInputAndReEnablesOnReconnect() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("inventory_gate_rename_test", ConnectionState.CONNECTED)
        val inv = sampleInventory()
        val uiState = createUiState().apply {
            renamingTarget = InventoryTarget.Item(sampleItem)
        }
        val offlineNotice = app.getString(R.string.inventory_mutation_offline_notice)
        val saveLabel = app.getString(FeatureInventoryR.string.social_info_save)
        val cancelLabel = app.getString(UiComponentsR.string.action_cancel)
        val newNameLabel = app.getString(FeatureInventoryR.string.social_info_new_name)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                InventoryScreenModalsHost(
                    host = host,
                    ctx = app,
                    uiState = uiState,
                    inv = inv,
                    isOutfitSwapBusy = false,
                    crawlProgress = InventoryCrawlProgress(),
                    uiScope = rememberCoroutineScope(),
                    snack = remember { SnackbarHostState() },
                    filterState = InventoryFilterState(),
                    hasPersistedLastLogoff = false,
                    trashId = trashFolderId,
                    lostAndFoundId = lostAndFoundFolderId,
                    selectedTargets = emptyList(),
                    bulkCaps = InventoryBulkCapabilities(),
                    clearActiveSelection = {},
                    clearSearchAndFilters = {},
                    applyFindOriginalResolution = {},
                    runMutation = { _, _ -> null },
                    onPasteClipboard = {},
                    onPasteClipboardAsLink = {},
                    runBulkOperation = { _, _, _, _, _ -> },
                    folders = inv.folders.values.toList(),
                    items = listOf(sampleItem),
                )
            }
        }

        // Initial name matches original so Save is disabled until edited.
        composeRule.onNodeWithText(saveLabel).assertIsNotEnabled()
        composeRule.onNodeWithTag("inventory_mutation_gate_notice").assertDoesNotExist()

        // Type additional text into the rename field -> Save becomes enabled.
        composeRule.onNodeWithText(newNameLabel).performTextInput("Vintage Lamp v2")
        composeRule.waitForIdle()
        composeRule.onNodeWithText(saveLabel).assertIsEnabled()

        // Drop connection mid-flow: dialog stays open, Save disabled, offline notice shown, Cancel still enabled.
        setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
        composeRule.waitForIdle()

        composeRule.onNodeWithText(saveLabel).assertIsNotEnabled()
        composeRule.onNodeWithText(cancelLabel).assertIsEnabled()
        composeRule.onNodeWithTag("inventory_mutation_gate_notice")
            .assertIsDisplayed()
            .assertTextContains(offlineNotice, substring = true)

        // Reconnect: Save re-enables and typed text is preserved.
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        composeRule.waitForIdle()

        composeRule.onNodeWithText(saveLabel).assertIsEnabled()
        composeRule.onNodeWithTag("inventory_mutation_gate_notice").assertDoesNotExist()
        composeRule.onNodeWithText("v2", substring = true).assertIsDisplayed()
    }

    @Test
    fun createFolderAndDestructiveDialogsRespectOfflineAndBusyNotices() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("inventory_gate_organize_test", ConnectionState.DISCONNECTED)
        val inv = sampleInventory()
        val uiState = createUiState().apply {
            createFolderParentId = objectsFolderId
        }
        val offlineNotice = app.getString(R.string.inventory_mutation_offline_notice)
        val busyNotice = app.getString(R.string.inventory_mutation_busy_notice)
        val createLabel = app.getString(FeatureInventoryR.string.social_info_create)
        val folderNameLabel = app.getString(FeatureInventoryR.string.social_info_folder_name)
        val deleteLabel = app.getString(FeatureInventoryR.string.social_info_delete_permanently_2)
        val emptyTrashLabel = app.getString(FeatureInventoryR.string.social_info_empty_trash_2)
        val emptyLostLabel = app.getString(FeatureInventoryR.string.social_info_empty_lost_and_found_2)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                InventoryScreenModalsHost(
                    host = host,
                    ctx = app,
                    uiState = uiState,
                    inv = inv,
                    isOutfitSwapBusy = false,
                    crawlProgress = InventoryCrawlProgress(),
                    uiScope = rememberCoroutineScope(),
                    snack = remember { SnackbarHostState() },
                    filterState = InventoryFilterState(),
                    hasPersistedLastLogoff = false,
                    trashId = trashFolderId,
                    lostAndFoundId = lostAndFoundFolderId,
                    selectedTargets = emptyList(),
                    bulkCaps = InventoryBulkCapabilities(),
                    clearActiveSelection = {},
                    clearSearchAndFilters = {},
                    applyFindOriginalResolution = {},
                    runMutation = { _, _ -> null },
                    onPasteClipboard = {},
                    onPasteClipboardAsLink = {},
                    runBulkOperation = { _, _, _, _, _ -> },
                    folders = inv.folders.values.toList(),
                    items = listOf(sampleItem),
                )
            }
        }

        // Create folder: enter a name while offline -> Create disabled, offline notice visible.
        composeRule.onNodeWithText(folderNameLabel).performTextInput("Outfits")
        composeRule.waitForIdle()
        composeRule.onNodeWithText(createLabel).assertIsNotEnabled()
        composeRule.onNodeWithTag("inventory_mutation_gate_notice").assertTextContains(offlineNotice, substring = true)

        // Connected + busy -> Create still disabled, busy notice visible.
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        uiState.mutationBusy = true
        composeRule.waitForIdle()
        composeRule.onNodeWithText(createLabel).assertIsNotEnabled()
        composeRule.onNodeWithTag("inventory_mutation_gate_notice").assertTextContains(busyNotice, substring = true)

        // Switch to permanent delete while disconnected.
        uiState.createFolderParentId = null
        uiState.mutationBusy = false
        setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
        uiState.confirmPermanentDelete = InventoryTarget.Item(sampleItem)
        composeRule.waitForIdle()
        composeRule.onNodeWithText(deleteLabel).assertIsNotEnabled()
        composeRule.onNodeWithTag("inventory_mutation_gate_notice").assertTextContains(offlineNotice, substring = true)

        // Switch to empty trash while disconnected.
        uiState.confirmPermanentDelete = null
        uiState.confirmEmptyTrash = true
        composeRule.waitForIdle()
        composeRule.onNodeWithText(emptyTrashLabel).assertIsNotEnabled()
        composeRule.onNodeWithTag("inventory_mutation_gate_notice").assertTextContains(offlineNotice, substring = true)

        // Switch to empty lost & found while disconnected.
        uiState.confirmEmptyTrash = false
        uiState.confirmEmptyLostAndFound = true
        composeRule.waitForIdle()
        composeRule.onNodeWithText(emptyLostLabel).assertIsNotEnabled()
        composeRule.onNodeWithTag("inventory_mutation_gate_notice").assertTextContains(offlineNotice, substring = true)
    }

    @Test
    fun parcelSettingsApplyAndSingleShareRouteThroughRunMutationAndGateOnDisconnect() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("inventory_gate_route_test", ConnectionState.CONNECTED)
        setSessionFlow(
            host.session,
            "_friends",
            listOf(Friend(id = friendId, name = "Alex Resident", online = true, rightsGiven = 0, rightsHas = 0)),
        )
        setSessionFlow(
            host.session,
            "_parcel",
            ParcelInfo(
                localId = 42,
                name = "Test Parcel",
                description = "",
                areaSqm = 512,
                ownerId = null,
                maxPrims = 100,
                totalPrims = 10,
                musicUrl = "",
                mediaUrl = "",
            ),
        )
        val inv = sampleInventory()
        val uiState = createUiState().apply {
            confirmApplySettingsParcel = settingsItem
        }
        val recordedLabels = mutableListOf<String>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                InventoryScreenModalsHost(
                    host = host,
                    ctx = app,
                    uiState = uiState,
                    inv = inv,
                    isOutfitSwapBusy = false,
                    crawlProgress = InventoryCrawlProgress(),
                    uiScope = rememberCoroutineScope(),
                    snack = remember { SnackbarHostState() },
                    filterState = InventoryFilterState(),
                    hasPersistedLastLogoff = false,
                    trashId = trashFolderId,
                    lostAndFoundId = lostAndFoundFolderId,
                    selectedTargets = emptyList(),
                    bulkCaps = InventoryBulkCapabilities(),
                    clearActiveSelection = {},
                    clearSearchAndFilters = {},
                    applyFindOriginalResolution = {},
                    runMutation = { label, _ ->
                        recordedLabels += label
                        null
                    },
                    onPasteClipboard = {},
                    onPasteClipboardAsLink = {},
                    runBulkOperation = { _, _, _, _, _ -> },
                    folders = inv.folders.values.toList(),
                    items = listOf(sampleItem, settingsItem),
                )
            }
        }

        // Parcel apply disabled when disconnected.
        setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_settings_parcel_confirm").assertIsNotEnabled()
        composeRule.onNodeWithTag("inventory_mutation_gate_notice").assertIsDisplayed()

        // Reconnect and confirm parcel apply -> routes through runMutation.
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        composeRule.waitForIdle()
        setSessionFlow(
            host.session,
            "_parcel",
            ParcelInfo(
                localId = 42,
                name = "Test Parcel",
                description = "",
                areaSqm = 512,
                ownerId = null,
                maxPrims = 100,
                totalPrims = 10,
                musicUrl = "",
                mediaUrl = "",
            ),
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_settings_parcel_confirm").assertIsEnabled().performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("apply parcel settings"), recordedLabels)

        // Open single-item share picker while connected+busy -> recipient disabled with busy notice.
        setSessionFlow(
            host.session,
            "_friends",
            listOf(Friend(id = friendId, name = "Alex Resident", online = true, rightsGiven = 0, rightsHas = 0)),
        )
        composeRule.runOnIdle {
            uiState.mutationBusy = true
            uiState.sharingTarget = InventoryTarget.Item(sampleItem)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("gift_bundle_recipient_search").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("gift_bundle_recipient_row_$friendId").performScrollTo().assertIsNotEnabled()
        composeRule.onNodeWithTag("inventory_mutation_gate_notice")
            .assertIsDisplayed()
            .assertTextContains(app.getString(R.string.inventory_mutation_busy_notice), substring = true)

        // Clear busy -> recipient re-enables and sending routes through runMutation.
        composeRule.runOnIdle {
            uiState.mutationBusy = false
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("gift_bundle_recipient_row_$friendId").performScrollTo().assertIsEnabled().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("gift_bundle_send").assertIsEnabled().performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("apply parcel settings", "share item"), recordedLabels)
    }

    @Test
    fun destinationFolderPickerDisablesRowsWhenGatedWhileKeepingFilterAndCancelEnabled() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("inventory_gate_dest_picker_test", ConnectionState.CONNECTED)
        val inv = sampleInventory()
        val offlineNotice = app.getString(R.string.inventory_mutation_offline_notice)
        val cancelLabel = app.getString(UiComponentsR.string.action_cancel)
        var gateEnabled by mutableStateOf(false)
        var pickedFolderId: UUID? = null
        var dismissed = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                InventoryDestinationFolderPickerDialog(
                    title = "Move item",
                    inv = inv,
                    worldInput = host.worldInput,
                    candidateFolders = listOf(objectsFolder, subFolder),
                    currentParentId = null,
                    filterTestTag = "inventory_test_dest_filter",
                    enabled = gateEnabled,
                    statusNotice = if (gateEnabled) null else offlineNotice,
                    onSelectFolder = { pickedFolderId = it.id },
                    onDismiss = { dismissed = true },
                )
            }
        }

        // Disabled state: notice shown, folder row disabled, filter & Cancel remain interactive.
        composeRule.onNodeWithTag("inventory_mutation_gate_notice")
            .assertIsDisplayed()
            .assertTextContains(offlineNotice, substring = true)
        composeRule.onNodeWithText("Archive").assertIsNotEnabled()
        composeRule.onNodeWithTag("inventory_test_dest_filter").performTextInput("Arc")
        composeRule.waitForIdle()
        composeRule.onNodeWithText(cancelLabel).assertIsEnabled()
        assertNull(pickedFolderId)

        // Re-enable: notice disappears, Archive row becomes clickable.
        gateEnabled = true
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_mutation_gate_notice").assertDoesNotExist()
        composeRule.onNodeWithText("Archive").assertIsEnabled().performClick()
        composeRule.waitForIdle()
        assertEquals(subFolderId, pickedFolderId)
        assertFalse(dismissed)
    }

    @Test
    fun destinationFolderPickerDisablesCurrentParentRowWhenRequestedAndRespectsGate() {
        val host = createHost("inventory_dest_picker_current_parent_disabled_test", ConnectionState.CONNECTED)
        val inv = sampleInventory()
        var gateEnabled by mutableStateOf(true)
        val pickedFolderIds = mutableListOf<UUID>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                InventoryDestinationFolderPickerDialog(
                    title = "Move item",
                    inv = inv,
                    worldInput = host.worldInput,
                    candidateFolders = listOf(objectsFolder, subFolder),
                    currentParentId = objectsFolderId,
                    disableCurrentParent = true,
                    filterTestTag = "inventory_test_dest_current_parent_filter",
                    enabled = gateEnabled,
                    onSelectFolder = { pickedFolderIds += it.id },
                    onDismiss = {},
                )
            }
        }

        // Enabled gate: current parent row is disabled and non-clickable, other rows stay enabled.
        composeRule.onNodeWithText("Objects").assertIsNotEnabled().performClick()
        composeRule.waitForIdle()
        assertTrue(pickedFolderIds.isEmpty())

        composeRule.onNodeWithText("Archive").assertIsEnabled().performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(subFolderId), pickedFolderIds)

        // Disabled gate: all rows (including current parent) stay disabled and non-clickable.
        gateEnabled = false
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Objects").assertIsNotEnabled().performClick()
        composeRule.onNodeWithText("Archive").assertIsNotEnabled().performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(subFolderId), pickedFolderIds)
    }

    @Test
    fun destinationFolderPickerAllowsCurrentParentRowWhenDisableCurrentParentIsFalse() {
        val host = createHost("inventory_dest_picker_current_parent_enabled_test", ConnectionState.CONNECTED)
        val inv = sampleInventory()
        var pickedFolderId: UUID? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                InventoryDestinationFolderPickerDialog(
                    title = "Copy item",
                    inv = inv,
                    worldInput = host.worldInput,
                    candidateFolders = listOf(objectsFolder, subFolder),
                    currentParentId = objectsFolderId,
                    disableCurrentParent = false,
                    filterTestTag = "inventory_test_dest_current_parent_enabled_filter",
                    enabled = true,
                    onSelectFolder = { pickedFolderId = it.id },
                    onDismiss = {},
                )
            }
        }

        composeRule.onNodeWithText("Objects").assertIsEnabled().performClick()
        composeRule.waitForIdle()
        assertEquals(objectsFolderId, pickedFolderId)
    }

    @Test
    fun createMenuSheetDisablesLeafActionsWhenGatedButAllowsSubpageNavigation() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val offlineNotice = app.getString(R.string.inventory_mutation_offline_notice)
        val newNotecardLabel = app.getString(FeatureInventoryR.string.inventory_create_new_notecard)
        val newClothesLabel = app.getString(FeatureInventoryR.string.inventory_create_new_clothes)
        var gateState by mutableStateOf(InventoryMutationGateState(isConnected = false, isBusy = false))
        var notecardClicked = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                InventoryCreateMenuBottomSheet(
                    folderId = objectsFolderId,
                    folderName = "Objects",
                    initialPage = InventoryCreateMenuPage.ROOT,
                    onDismiss = {},
                    onNewFolder = {},
                    onNewNotecard = { notecardClicked = true },
                    onNewScript = {},
                    onCreateWearable = { _, _ -> },
                    onUploadLocalAsset = {},
                    mutationGate = gateState,
                )
            }
        }

        composeRule.onNodeWithTag("inventory_mutation_gate_notice")
            .assertIsDisplayed()
            .assertTextContains(offlineNotice, substring = true)
        composeRule.onNodeWithText(newNotecardLabel).assertIsNotEnabled()
        // Sub-page navigation remains enabled even when offline.
        composeRule.onNodeWithText(newClothesLabel).assertIsEnabled().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_create_menu_back").assertIsEnabled()
        composeRule.onNodeWithTag("inventory_create_wearable_shirt").assertIsNotEnabled()

        // Reconnect: leaf actions re-enable.
        gateState = InventoryMutationGateState(isConnected = true, isBusy = false)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_mutation_gate_notice").assertDoesNotExist()
        composeRule.onNodeWithTag("inventory_create_wearable_shirt").assertIsEnabled()
        assertFalse(notecardClicked)
    }

    @Test
    fun propertiesSheetDisablesSaveOnDisconnectWhileKeepingCopyUuidAndCancelEnabled() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("inventory_gate_props_test", ConnectionState.CONNECTED)
        val inv = sampleInventory()
        val offlineNotice = app.getString(R.string.inventory_mutation_offline_notice)
        val cancelLabel = app.getString(UiComponentsR.string.action_cancel)
        var gateState by mutableStateOf(InventoryMutationGateState(isConnected = false, isBusy = false))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                InventoryPropertiesSheet(
                    item = sampleItem,
                    inv = inv,
                    host = host,
                    saving = false,
                    onDismiss = {},
                    onSave = {},
                    readOnly = false,
                    mutationGate = gateState,
                )
            }
        }

        composeRule.onNodeWithTag("inventory_mutation_gate_notice")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains(offlineNotice, substring = true)
        composeRule.onNodeWithTag("inventory_properties_save").assertIsNotEnabled()
        composeRule.onNodeWithText(cancelLabel).assertIsEnabled()
        composeRule.onNodeWithTag("inventory_properties_copy_item_uuid").performScrollTo().assertIsEnabled()

        // Reconnect: Save re-enables.
        gateState = InventoryMutationGateState(isConnected = true, isBusy = false)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_properties_save").assertIsEnabled()
    }

    @Test
    fun bulkDialogsDisableConfirmControlsWhenOfflineOrBusy() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("inventory_gate_bulk_test", ConnectionState.DISCONNECTED)
        val inv = sampleInventory()
        val uiState = createUiState().apply {
            confirmBulkDelete = true
        }
        val selectedTargets = listOf(InventoryTarget.Item(sampleItem))
        val bulkCaps = InventoryBulkCapabilities(
            selectedCount = 1,
            canMove = true,
            canCreateFolderFromSelection = true,
            canMoveToTrash = true,
            canDeletePermanently = true,
            canShare = true,
            canEditPermissions = true,
        )
        val offlineNotice = app.getString(R.string.inventory_mutation_offline_notice)
        val busyNotice = app.getString(R.string.inventory_mutation_busy_notice)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                InventoryScreenModalsHost(
                    host = host,
                    ctx = app,
                    uiState = uiState,
                    inv = inv,
                    isOutfitSwapBusy = false,
                    crawlProgress = InventoryCrawlProgress(),
                    uiScope = rememberCoroutineScope(),
                    snack = remember { SnackbarHostState() },
                    filterState = InventoryFilterState(),
                    hasPersistedLastLogoff = false,
                    trashId = trashFolderId,
                    lostAndFoundId = lostAndFoundFolderId,
                    selectedTargets = selectedTargets,
                    bulkCaps = bulkCaps,
                    clearActiveSelection = {},
                    clearSearchAndFilters = {},
                    applyFindOriginalResolution = {},
                    runMutation = { _, _ -> null },
                    onPasteClipboard = {},
                    onPasteClipboardAsLink = {},
                    runBulkOperation = { _, _, _, _, _ -> },
                    folders = inv.folders.values.toList(),
                    items = listOf(sampleItem),
                )
            }
        }

        // 1. Bulk delete to trash
        composeRule.onNodeWithTag("inventory_bulk_delete_confirm").assertIsNotEnabled()
        composeRule.onNodeWithTag("inventory_mutation_gate_notice").assertTextContains(offlineNotice, substring = true)

        // 2. Bulk permanent delete (connected + busy)
        uiState.confirmBulkDelete = false
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        uiState.mutationBusy = true
        uiState.confirmBulkPermanentDelete = true
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_bulk_permanent_delete_confirm").assertIsNotEnabled()
        composeRule.onNodeWithTag("inventory_mutation_gate_notice").assertTextContains(busyNotice, substring = true)

        // 3. Ungroup folder (disconnected)
        uiState.confirmBulkPermanentDelete = false
        uiState.mutationBusy = false
        setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
        uiState.confirmUngroupFolder = subFolder
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_ungroup_folder_confirm").assertIsNotEnabled()
        composeRule.onNodeWithTag("inventory_mutation_gate_notice").assertTextContains(offlineNotice, substring = true)

        // 4. No-copy restore guard
        uiState.confirmUngroupFolder = null
        uiState.pendingNoCopyRestoreItems = listOf(sampleItem)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_no_copy_restore_rez_instead").assertIsNotEnabled()
        composeRule.onNodeWithTag("inventory_mutation_gate_notice").assertTextContains(offlineNotice, substring = true)

        // 5. Bulk move demos
        uiState.pendingNoCopyRestoreItems = null
        uiState.pendingDemoTrashPlan = InventoryActionLogic.DemoTrashPlan(
            folderIds = emptyList(),
            itemIds = listOf(sampleItem.id),
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_demo_trash_confirm").assertIsNotEnabled()
        composeRule.onNodeWithTag("inventory_mutation_gate_notice").assertTextContains(offlineNotice, substring = true)

        // 6. Create folder from selection
        uiState.pendingDemoTrashPlan = null
        uiState.showBulkCreateFolderDialog = true
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_bulk_new_folder_confirm").assertIsNotEnabled()
        composeRule.onNodeWithTag("inventory_mutation_gate_notice").assertTextContains(offlineNotice, substring = true)

        // 7. Bulk move picker
        uiState.showBulkCreateFolderDialog = false
        uiState.showBulkMovePicker = true
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_bulk_move_filter").performTextInput("Arc")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Archive").assertIsNotEnabled()
        composeRule.onNodeWithTag("inventory_mutation_gate_notice").assertTextContains(offlineNotice, substring = true)

        // 8. Bulk share picker
        uiState.showBulkMovePicker = false
        uiState.showBulkSharePicker = true
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_mutation_gate_notice").assertTextContains(offlineNotice, substring = true)

        // 9. Bulk permissions sheet
        uiState.showBulkSharePicker = false
        uiState.showBulkPermissionsSheet = true
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_bulk_permissions_apply").assertIsNotEnabled()
        composeRule.onNodeWithTag("inventory_mutation_gate_notice").assertTextContains(offlineNotice, substring = true)
    }

    @Test
    fun launchInventoryMutationEnforcesConnectionAndSingleFlightGuardSynchronously() = runTest {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val uiState = createUiState()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val gate = CompletableDeferred<Unit>()
        var firstRuns = 0
        var secondRuns = 0

        // Disconnected call is rejected synchronously.
        launchInventoryMutation(
            ctx = app,
            uiScope = scope,
            uiState = uiState,
            actionLabel = "rename",
            isConnected = { false },
        ) {
            firstRuns++
        }
        assertFalse(uiState.mutationBusy)
        scope.advanceUntilIdle()
        assertEquals(0, firstRuns)

        // First connected call sets mutationBusy synchronously before coroutine starts.
        launchInventoryMutation(
            ctx = app,
            uiScope = scope,
            uiState = uiState,
            actionLabel = "rename",
            isConnected = { true },
        ) {
            firstRuns++
            gate.await()
        }
        assertTrue(uiState.mutationBusy)

        // Back-to-back second call is rejected synchronously and does not clear mutationBusy.
        launchInventoryMutation(
            ctx = app,
            uiScope = scope,
            uiState = uiState,
            actionLabel = "delete",
            isConnected = { true },
        ) {
            secondRuns++
        }
        assertTrue(uiState.mutationBusy)

        gate.complete(Unit)
        scope.advanceUntilIdle()
        assertEquals(1, firstRuns)
        assertEquals(0, secondRuns)
        assertFalse(uiState.mutationBusy)
    }

    @Test
    fun launchBulkInventoryOperationEnforcesConnectionAndSingleFlightGuardSynchronously() = runTest {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val uiState = createUiState()
        val snack = SnackbarHostState()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val gate = CompletableDeferred<Unit>()
        var firstRuns = 0
        var secondRuns = 0

        // Disconnected call is rejected synchronously.
        launchBulkInventoryOperation(
            ctx = app,
            uiScope = scope,
            uiState = uiState,
            snack = snack,
            totalCount = 2,
            verb = "Moving",
            pastTense = "Moved",
            isConnected = { false },
        ) {
            firstRuns++
            BulkInventoryResult(succeeded = 2, failed = 0)
        }
        assertFalse(uiState.mutationBusy)
        assertNull(uiState.bulkProgress)

        // First connected call sets mutationBusy and bulkProgress synchronously.
        launchBulkInventoryOperation(
            ctx = app,
            uiScope = scope,
            uiState = uiState,
            snack = snack,
            totalCount = 2,
            verb = "Moving",
            pastTense = "Moved",
            isConnected = { true },
        ) {
            firstRuns++
            gate.await()
            BulkInventoryResult(succeeded = 2, failed = 0)
        }
        assertTrue(uiState.mutationBusy)
        assertEquals(0 to 2, uiState.bulkProgress)
        assertEquals("Moving", uiState.bulkActionVerb)

        // Second call while busy is ignored and preserves active progress/verb.
        launchBulkInventoryOperation(
            ctx = app,
            uiScope = scope,
            uiState = uiState,
            snack = snack,
            totalCount = 5,
            verb = "Deleting",
            pastTense = "Deleted",
            isConnected = { true },
        ) {
            secondRuns++
            BulkInventoryResult(succeeded = 5, failed = 0)
        }
        assertTrue(uiState.mutationBusy)
        assertEquals(0 to 2, uiState.bulkProgress)
        assertEquals("Moving", uiState.bulkActionVerb)

        gate.complete(Unit)
        scope.advanceUntilIdle()
        assertEquals(1, firstRuns)
        assertEquals(0, secondRuns)
        assertFalse(uiState.mutationBusy)
        assertNull(uiState.bulkProgress)
        assertNull(uiState.bulkActionVerb)
    }

    @Test
    fun launchBulkPermissionsApplyRejectsDisconnectedAndBusyCallsSynchronously() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("inventory_gate_bulk_perms_launcher_test", ConnectionState.DISCONNECTED)
        val uiState = createUiState()
        val snack = SnackbarHostState()
        val scope = CoroutineScope(Job())
        try {
            val dialogs = InventoryBulkDialogsContext(
                host = host,
                ctx = app,
                uiState = uiState,
                inv = sampleInventory(),
                uiScope = scope,
                snack = snack,
                selectedTargets = listOf(InventoryTarget.Item(sampleItem)),
                bulkCaps = InventoryBulkCapabilities(),
                mutationGate = InventoryMutationGateState(isConnected = false, isBusy = false),
                bulkVerbMoving = "Moving",
                bulkVerbDeleting = "Trashing",
                bulkVerbPurging = "Deleting",
                bulkVerbSharing = "Sharing",
                bulkVerbRestoring = "Restoring",
                bulkPastMoved = "Moved",
                bulkPastTrashed = "Trashed",
                bulkPastDeleted = "Deleted",
                bulkPastShared = "Shared",
                bulkPastRestored = "Restored",
                runBulkOperation = { _, _, _, _, _ -> },
                runReversibleBulkOperation = { _, _, _, _, _, _ -> },
            )
            val request = BulkPermissionsApplyRequest(
                itemIds = listOf(sampleItem.id),
                nextOwnerMask = InventoryPermissions.PERM_COPY,
                groupMask = 0L,
                everyoneMask = 0L,
                groupEditableBits = 0L,
                everyoneEditableBits = 0L,
            )
            var assignedJob: Job? = null

            // Disconnected -> rejected synchronously.
            launchBulkPermissionsApply(
                dialogs = dialogs,
                request = request,
                isApplyingPermissions = false,
                bulkVerbPermissions = "Updating",
                bulkPastPermissions = "Updated",
                permUpdateFailedMsg = "Failed",
                onSetCancelled = {},
                isCancelled = { false },
                onSetActiveJob = { assignedJob = it },
            )
            assertFalse(uiState.mutationBusy)
            assertNull(assignedJob)

            // Connected but already busy -> rejected synchronously without clearing busy flag.
            setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
            uiState.mutationBusy = true
            uiState.bulkProgress = 1 to 3
            launchBulkPermissionsApply(
                dialogs = dialogs,
                request = request,
                isApplyingPermissions = false,
                bulkVerbPermissions = "Updating",
                bulkPastPermissions = "Updated",
                permUpdateFailedMsg = "Failed",
                onSetCancelled = {},
                isCancelled = { false },
                onSetActiveJob = { assignedJob = it },
            )
            assertTrue(uiState.mutationBusy)
            assertEquals(1 to 3, uiState.bulkProgress)
            assertNull(assignedJob)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun attachmentPointPickerRemainsGatedOnOutfitSwapBusyAndConnection() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("inventory_gate_attachment_test", ConnectionState.CONNECTED)
        val inv = sampleInventory()
        val uiState = createUiState().apply {
            attachPickerItem = sampleItem
            mutationBusy = true
        }
        var outfitSwapBusy by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                InventoryScreenModalsHost(
                    host = host,
                    ctx = app,
                    uiState = uiState,
                    inv = inv,
                    isOutfitSwapBusy = outfitSwapBusy,
                    crawlProgress = InventoryCrawlProgress(),
                    uiScope = rememberCoroutineScope(),
                    snack = remember { SnackbarHostState() },
                    filterState = InventoryFilterState(),
                    hasPersistedLastLogoff = false,
                    trashId = trashFolderId,
                    lostAndFoundId = lostAndFoundFolderId,
                    selectedTargets = emptyList(),
                    bulkCaps = InventoryBulkCapabilities(),
                    clearActiveSelection = {},
                    clearSearchAndFilters = {},
                    applyFindOriginalResolution = {},
                    runMutation = { _, _ -> null },
                    onPasteClipboard = {},
                    onPasteClipboardAsLink = {},
                    runBulkOperation = { _, _, _, _, _ -> },
                    folders = inv.folders.values.toList(),
                    items = listOf(sampleItem),
                )
            }
        }

        // Connected & outfitSwapBusy=false: enabled even though mutationBusy=true.
        composeRule.onNodeWithTag("attach_picker_point_1").assertIsEnabled()

        // outfitSwapBusy=true: disabled.
        outfitSwapBusy = true
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("attach_picker_point_1").assertIsNotEnabled()

        // outfitSwapBusy=false but disconnected: disabled.
        outfitSwapBusy = false
        setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("attach_picker_point_1").assertIsNotEnabled()
    }

    @Test
    fun postUnpackTriageSheetRespectsOfflineAndBusyMutationGate() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("inventory_gate_triage_test", ConnectionState.CONNECTED)
        val unpackedFolderId = UUID.fromString("10000000-0000-4000-8000-000000000199")
        val clothingFolderId = UUID.fromString("10000000-0000-4000-8000-000000000105")
        val landmarkItem = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000299"),
            parentId = unpackedFolderId,
            name = "Store Landmark",
            assetType = 3,
            invType = 3,
            description = "",
            assetId = UUID.fromString("90000000-0000-4000-8000-000000000299"),
            baseMask = InventoryItem.PERM_ALL,
            ownerMask = InventoryItem.PERM_ALL,
        )
        val triageInventory = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                clothingFolderId to InventoryFolder(clothingFolderId, rootId, "Clothing", 5, 1),
                trashFolderId to trashFolder,
                unpackedFolderId to InventoryFolder(unpackedFolderId, rootId, "Cyber Box", -1, 1),
            ),
            items = linkedMapOf(unpackedFolderId to listOf(landmarkItem)),
            loaded = setOf(rootId, clothingFolderId, trashFolderId, unpackedFolderId),
        )
        setSessionFlow(host.session, "_inventory", triageInventory)

        val offlineNotice = app.getString(R.string.inventory_mutation_offline_notice)
        val busyNotice = app.getString(R.string.inventory_mutation_busy_notice)
        var gateState by mutableStateOf(InventoryMutationGateState(isConnected = false, isBusy = false))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                PostUnpackTriageSheet(
                    host = host,
                    folderId = unpackedFolderId,
                    sourceBoxItemId = null,
                    onDismiss = {},
                    onCompleted = {},
                    mutationGate = gateState,
                )
            }
        }
        composeRule.waitForIdle()

        // Disconnected -> offline notice displayed, confirm disabled.
        val _ = composeRule.onNodeWithTag("inventory_mutation_gate_notice")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains(offlineNotice, substring = true)
        val _ = composeRule.onNodeWithTag("post_unpack_triage_confirm")
            .performScrollTo()
            .assertIsNotEnabled()

        // Connected + external mutation busy -> busy notice displayed, confirm disabled.
        gateState = InventoryMutationGateState(isConnected = true, isBusy = true)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_mutation_gate_notice")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains(busyNotice, substring = true)
        val _ = composeRule.onNodeWithTag("post_unpack_triage_confirm")
            .performScrollTo()
            .assertIsNotEnabled()

        // Connected + idle -> notice clears, confirm enables.
        gateState = InventoryMutationGateState(isConnected = true, isBusy = false)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_mutation_gate_notice").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("post_unpack_triage_confirm")
            .performScrollTo()
            .assertIsEnabled()
    }

    @Test
    fun actionSheetCommonManagementRowsDisableWhenOfflineOrBusyWhileReadOnlyRowsStayEnabled() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("inventory_gate_sheet_mgmt_test", ConnectionState.DISCONNECTED)
        setSessionFlow(host.session, "_gridCapabilityProfile", GridCapabilityProfile(platform = GridPlatform.OPENSIM))
        val suitcaseFolderId = UUID.fromString("00000000-0000-4000-8000-000000000099")
        val exportableItem = sampleItem.copy(
            ownerMask = InventoryPermissions.PERM_COPY or
                InventoryPermissions.PERM_MODIFY or
                InventoryPermissions.PERM_MOVE or
                InventoryPermissions.PERM_EXPORT,
        )
        val inv = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                objectsFolderId to objectsFolder,
                suitcaseFolderId to InventoryFolder(suitcaseFolderId, rootId, "My Suitcase", ViewerSession.FT_SUITCASE, 1),
            ),
            items = linkedMapOf(objectsFolderId to listOf(exportableItem)),
            loaded = setOf(rootId, objectsFolderId, suitcaseFolderId),
        )
        val offlineNotice = app.getString(R.string.inventory_mutation_offline_notice)
        val busyNotice = app.getString(R.string.inventory_mutation_busy_notice)
        val newFolderLabel = app.getString(FeatureInventoryR.string.social_info_new_folder)
        val moveLabel = app.getString(FeatureInventoryR.string.social_info_move_to_folder)
        var mutationBusy by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                InventoryActionBottomSheet(
                    target = InventoryTarget.Item(exportableItem),
                    inv = inv,
                    host = host,
                    mutationBusy = mutationBusy,
                    onDismiss = {},
                    onPrimaryLandmarkTeleport = {},
                    onPrimaryReadNotecard = {},
                    onPreviewTexture = {},
                    onEditNotecard = {},
                    onNewNotecard = {},
                    onWearFolderOutfit = { _, _ -> },
                    onOpenAttachmentPicker = {},
                    onOutfitNotice = {},
                    onOutfitError = {},
                    onUnpackBox = {},
                    onRezItem = {},
                    onAddAnimationToAo = {},
                    onCreateSubfolder = {},
                    onRename = {},
                    onMove = {},
                    onCopy = {},
                    onShare = {},
                    onProperties = {},
                    onCreateLink = {},
                    onRestoreFromTrash = {},
                    onMoveToTrash = {},
                    onDeletePermanentlyRequest = {},
                    onEmptyTrashRequest = {},
                )
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_sheet_accordion_organize").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("inventory_sheet_accordion_share_and_links").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("inventory_sheet_accordion_grid_and_dual_pane").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Disconnected -> notice visible, mutating rows disabled, Properties read-only row stays enabled.
        val _ = composeRule.onNodeWithTag("inventory_mutation_gate_notice")
            .assertIsDisplayed()
            .assertTextContains(offlineNotice, substring = true)
        val _ = composeRule.onNodeWithTag("inventory_sheet_properties").performScrollTo().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("inventory_sheet_copy_to_suitcase").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("inventory_sheet_move_to_suitcase").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("inventory_sheet_create_link").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithText(newFolderLabel).performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("inventory_sheet_rename").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithText(moveLabel).performScrollTo().assertIsNotEnabled()

        // Connected + busy -> busy notice visible, mutating rows disabled, Properties stays enabled.
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        mutationBusy = true
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_mutation_gate_notice")
            .assertIsDisplayed()
            .assertTextContains(busyNotice, substring = true)
        val _ = composeRule.onNodeWithTag("inventory_sheet_properties").performScrollTo().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("inventory_sheet_copy_to_suitcase").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("inventory_sheet_move_to_suitcase").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("inventory_sheet_create_link").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithText(newFolderLabel).performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("inventory_sheet_rename").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithText(moveLabel).performScrollTo().assertIsNotEnabled()

        // Connected + idle -> notice clears, all mutating rows re-enable.
        mutationBusy = false
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_mutation_gate_notice").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("inventory_sheet_copy_to_suitcase").performScrollTo().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("inventory_sheet_move_to_suitcase").performScrollTo().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("inventory_sheet_create_link").performScrollTo().assertIsEnabled()
        val _ = composeRule.onNodeWithText(newFolderLabel).performScrollTo().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("inventory_sheet_rename").performScrollTo().assertIsEnabled()
        val _ = composeRule.onNodeWithText(moveLabel).performScrollTo().assertIsEnabled()
    }

    @Test
    fun actionSheetRestoreFromTrashAndToggleProtectionDisableWhenOfflineOrBusy() {
        val host = createHost("inventory_gate_sheet_trash_protect_test", ConnectionState.DISCONNECTED)
        val trashedItem = sampleItem.copy(
            id = UUID.fromString("10000000-0000-4000-8000-000000000077"),
            parentId = trashFolderId,
        )
        val inv = sampleInventory().copy(
            items = linkedMapOf(
                objectsFolderId to listOf(sampleItem),
                trashFolderId to listOf(trashedItem),
            ),
        )
        var target by mutableStateOf<InventoryTarget>(InventoryTarget.Item(trashedItem))
        var mutationBusy by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                InventoryActionBottomSheet(
                    target = target,
                    inv = inv,
                    host = host,
                    mutationBusy = mutationBusy,
                    onDismiss = {},
                    onPrimaryLandmarkTeleport = {},
                    onPrimaryReadNotecard = {},
                    onPreviewTexture = {},
                    onEditNotecard = {},
                    onNewNotecard = {},
                    onWearFolderOutfit = { _, _ -> },
                    onOpenAttachmentPicker = {},
                    onOutfitNotice = {},
                    onOutfitError = {},
                    onUnpackBox = {},
                    onRezItem = {},
                    onAddAnimationToAo = {},
                    onCreateSubfolder = {},
                    onRename = {},
                    onMove = {},
                    onCopy = {},
                    onShare = {},
                    onProperties = {},
                    onCreateLink = {},
                    onRestoreFromTrash = {},
                    onMoveToTrash = {},
                    onDeletePermanentlyRequest = {},
                    onEmptyTrashRequest = {},
                )
            }
        }
        composeRule.waitForIdle()

        // Restore from Trash: offline -> busy -> connected & idle.
        val _ = composeRule.onNodeWithTag("inventory_sheet_restore_from_trash").performScrollTo().assertIsNotEnabled()
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        mutationBusy = true
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_sheet_restore_from_trash").performScrollTo().assertIsNotEnabled()
        mutationBusy = false
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_sheet_restore_from_trash").performScrollTo().assertIsEnabled()

        // Toggle Protection on user folder: offline -> busy -> connected & idle.
        target = InventoryTarget.Folder(subFolder)
        setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_sheet_accordion_organize").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_sheet_toggle_protection").performScrollTo().assertIsNotEnabled()
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        mutationBusy = true
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_sheet_toggle_protection").performScrollTo().assertIsNotEnabled()
        mutationBusy = false
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_sheet_toggle_protection").performScrollTo().assertIsEnabled()
    }

    @Test
    fun actionSheetFolderCreateRowsDisableWhenOfflineOrBusy() {
        val host = createHost("inventory_gate_folder_create_rows_test", ConnectionState.DISCONNECTED)
        setSessionFlow(
            host.session,
            "_capabilities",
            mapOf("UpdateMaterialAgentInventory" to "https://example.invalid/material"),
        )
        val inv = sampleInventory()
        var mutationBusy by mutableStateOf(false)
        val createRowTags = listOf(
            "inventory_sheet_new_notecard",
            "inventory_sheet_new_script",
            "inventory_sheet_new_gesture",
            "inventory_sheet_new_material",
            "inventory_sheet_new_clothes",
            "inventory_sheet_new_body_parts",
            "inventory_sheet_new_settings",
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                InventoryActionBottomSheet(
                    target = InventoryTarget.Folder(objectsFolder),
                    inv = inv,
                    host = host,
                    mutationBusy = mutationBusy,
                    onDismiss = {},
                    onPrimaryLandmarkTeleport = {},
                    onPrimaryReadNotecard = {},
                    onPreviewTexture = {},
                    onEditNotecard = {},
                    onNewNotecard = {},
                    onWearFolderOutfit = { _, _ -> },
                    onOpenAttachmentPicker = {},
                    onOutfitNotice = {},
                    onOutfitError = {},
                    onUnpackBox = {},
                    onRezItem = {},
                    onAddAnimationToAo = {},
                    onCreateSubfolder = {},
                    onRename = {},
                    onMove = {},
                    onCopy = {},
                    onShare = {},
                    onProperties = {},
                    onCreateLink = {},
                    onRestoreFromTrash = {},
                    onMoveToTrash = {},
                    onDeletePermanentlyRequest = {},
                    onEmptyTrashRequest = {},
                )
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_sheet_accordion_create").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Disconnected -> all 7 create rows disabled.
        for (tag in createRowTags) {
            val _ = composeRule.onNodeWithTag(tag).performScrollTo().assertIsNotEnabled()
        }

        // Connected + busy -> all 7 create rows disabled.
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        mutationBusy = true
        composeRule.waitForIdle()
        for (tag in createRowTags) {
            val _ = composeRule.onNodeWithTag(tag).performScrollTo().assertIsNotEnabled()
        }

        // Connected + idle -> all 7 create rows enabled.
        mutationBusy = false
        composeRule.waitForIdle()
        for (tag in createRowTags) {
            val _ = composeRule.onNodeWithTag(tag).performScrollTo().assertIsEnabled()
        }
    }

    @Test
    fun toolbarEmptyLostAndFoundAndNewFolderDisableWhenOfflineOrBusy() {
        val inv = sampleInventory()
        val uiState = createUiState()
        val tabContext = InventoryTabFolderContext(
            actionFolderId = lostAndFoundFolderId,
            actionFolder = lostAndFoundFolder,
            isTrashRoot = false,
            isLostAndFoundRoot = true,
            isInTrashSubtree = false,
            isInCurrentOutfitSubtree = false,
            canEmptyTrash = false,
            canEmptyLostAndFound = true,
            canCreateInFolder = true,
            canWearFolderOutfit = false,
            manualRefreshFolderId = lostAndFoundFolderId,
            unloadedRefreshFolderId = null,
        )
        var isConnected by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                InventoryHeaderAndBreadcrumbs(
                    uiState = uiState,
                    inv = inv,
                    crawlProgress = InventoryCrawlProgress(),
                    path = listOf(lostAndFoundFolderId),
                    libraryPath = emptyList(),
                    onPathChange = {},
                    onLibraryPathChange = {},
                    filterQuery = "",
                    isLibraryTab = false,
                    filterState = InventoryFilterState(),
                    hasActiveSearch = false,
                    clearActiveSelection = {},
                    clearSearchAndFilters = {},
                    activePath = listOf(lostAndFoundFolderId),
                    libraryMissing = false,
                    current = lostAndFoundFolderId,
                    currentFolder = lostAndFoundFolder,
                    visible = InventoryVisibleEntries(
                        isGlobalSearch = false,
                        folders = emptyList(),
                        items = emptyList(),
                    ),
                    tabContext = tabContext,
                    folders = emptyList(),
                    items = emptyList(),
                    totalCount = 0,
                    indexedCount = 0,
                    isLoaded = true,
                    isConnected = isConnected,
                    triggerManualRefresh = {},
                )
            }
        }
        composeRule.waitForIdle()

        // Offline -> both buttons disabled.
        val _ = composeRule.onNodeWithTag("inventory_empty_lost_and_found").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("inventory_toolbar_new_folder").assertIsNotEnabled()

        // Connected + busy -> both buttons disabled.
        isConnected = true
        uiState.mutationBusy = true
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_empty_lost_and_found").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("inventory_toolbar_new_folder").assertIsNotEnabled()

        // Connected + idle -> both buttons enabled.
        uiState.mutationBusy = false
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_empty_lost_and_found").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("inventory_toolbar_new_folder").assertIsEnabled()
    }

    @Test
    fun contextualActionSheetHostGuardsOnNewScriptAndOnRestoreFromTrashWhenOfflineOrBusy() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("inventory_gate_host_callbacks_test", ConnectionState.DISCONNECTED)
        val trashedItem = sampleItem.copy(
            id = UUID.fromString("10000000-0000-4000-8000-000000000088"),
            parentId = trashFolderId,
        )
        val inv = sampleInventory().copy(
            items = linkedMapOf(
                objectsFolderId to listOf(sampleItem),
                trashFolderId to listOf(trashedItem),
            ),
        )
        val uiState = createUiState().apply {
            activeSheetTarget = InventoryTarget.Folder(objectsFolder)
        }
        val mutationCalls = mutableListOf<String>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                InventoryContextualActionSheetHost(
                    host = host,
                    ctx = app,
                    uiState = uiState,
                    inv = inv,
                    isOutfitSwapBusy = false,
                    crawlProgress = InventoryCrawlProgress(),
                    uiScope = rememberCoroutineScope(),
                    filterState = InventoryFilterState(),
                    hasPersistedLastLogoff = false,
                    clearActiveSelection = {},
                    clearSearchAndFilters = {},
                    applyFindOriginalResolution = {},
                    runMutation = { label, _ -> mutationCalls += label },
                    onPasteClipboard = {},
                    onPasteClipboardAsLink = {},
                    folders = inv.folders.values.toList(),
                    items = listOf(sampleItem, trashedItem),
                )
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_sheet_accordion_create").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Offline: New Script is disabled, sheet remains open, runMutation not invoked.
        val _ = composeRule.onNodeWithTag("inventory_sheet_new_script").performScrollTo().assertIsNotEnabled()
        assertEquals(InventoryTarget.Folder(objectsFolder), uiState.activeSheetTarget)
        assertTrue(mutationCalls.isEmpty())

        // Connected + busy: New Script stays disabled, sheet remains open, runMutation not invoked.
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        uiState.mutationBusy = true
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_sheet_new_script").performScrollTo().assertIsNotEnabled()
        assertEquals(InventoryTarget.Folder(objectsFolder), uiState.activeSheetTarget)
        assertTrue(mutationCalls.isEmpty())

        // Connected + busy: Restore from Trash stays disabled, sheet remains open, runMutation not invoked.
        uiState.activeSheetTarget = InventoryTarget.Item(trashedItem)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_sheet_restore_from_trash").performScrollTo().assertIsNotEnabled()
        assertEquals(InventoryTarget.Item(trashedItem), uiState.activeSheetTarget)
        assertTrue(mutationCalls.isEmpty())

        // Offline: Restore from Trash stays disabled, sheet remains open, runMutation not invoked.
        uiState.mutationBusy = false
        setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_sheet_restore_from_trash").performScrollTo().assertIsNotEnabled()
        assertEquals(InventoryTarget.Item(trashedItem), uiState.activeSheetTarget)
        assertTrue(mutationCalls.isEmpty())

        // Connected + idle: Restore from Trash enables and invokes runMutation while dismissing sheet.
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_sheet_restore_from_trash")
            .performScrollTo()
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()
        assertNull(uiState.activeSheetTarget)
        assertEquals(listOf("restore from Trash"), mutationCalls)
    }

    @Test
    fun launchInventoryMutationReturnsCancellableJobAndNullWhenSkipped() = runTest {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val uiState = createUiState()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val gate = CompletableDeferred<Unit>()
        var blockStarted = false

        // Disconnected -> returns null synchronously.
        val offlineJob = launchInventoryMutation(
            ctx = app,
            uiScope = scope,
            uiState = uiState,
            actionLabel = "share item",
            isConnected = { false },
        ) {
            blockStarted = true
        }
        assertNull(offlineJob)
        assertFalse(uiState.mutationBusy)

        // Connected + idle -> returns active Job; cancelling before entry still resets mutationBusy.
        val cancelledBeforeStart = launchInventoryMutation(
            ctx = app,
            uiScope = scope,
            uiState = uiState,
            actionLabel = "share item",
            isConnected = { true },
        ) {
            blockStarted = true
        }
        assertNotNull(cancelledBeforeStart)
        assertTrue(uiState.mutationBusy)
        cancelledBeforeStart!!.cancel()
        scope.advanceUntilIdle()
        assertFalse(blockStarted)
        assertFalse(uiState.mutationBusy)

        // Connected + idle -> starts and suspends; concurrent call returns null; cancel releases mutationBusy.
        val activeJob = launchInventoryMutation(
            ctx = app,
            uiScope = scope,
            uiState = uiState,
            actionLabel = "share item",
            isConnected = { true },
        ) {
            blockStarted = true
            gate.await()
        }
        assertNotNull(activeJob)
        assertTrue(uiState.mutationBusy)

        val skippedWhileBusy = launchInventoryMutation(
            ctx = app,
            uiScope = scope,
            uiState = uiState,
            actionLabel = "share folder",
            isConnected = { true },
        ) {
            error("Should not run while busy")
        }
        assertNull(skippedWhileBusy)

        testScheduler.runCurrent()
        assertTrue(blockStarted)
        activeJob!!.cancel()
        scope.advanceUntilIdle()
        assertTrue(activeJob.isCancelled)
        assertFalse(uiState.mutationBusy)

        // Inactive scope -> returns null without flipping mutationBusy.
        val cancelledScope = CoroutineScope(Job())
        cancelledScope.cancel()
        val inactiveScopeJob = launchInventoryMutation(
            ctx = app,
            uiScope = cancelledScope,
            uiState = uiState,
            actionLabel = "share item",
            isConnected = { true },
        ) {
            error("Should not run on cancelled scope")
        }
        assertNull(inactiveScopeJob)
        assertFalse(uiState.mutationBusy)
    }

    @Test
    fun giftBundleComposerThroughModalsHostLocksSheetHidesBusyNoticeAndCancelsRunMutation() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("inventory_gate_gift_bundle_cancel_test", ConnectionState.CONNECTED)
        val inv = sampleInventory()
        val uiState = createUiState().apply {
            sharingTarget = InventoryTarget.Item(sampleItem)
        }
        setSessionFlow(
            host.session,
            "_friends",
            listOf(Friend(id = friendId, name = "Alex Resident", online = true, rightsGiven = 0, rightsHas = 0)),
        )
        val deliveryGate = CompletableDeferred<Unit>()
        var launchedJob: Job? = null

        composeRule.setContent {
            val uiScope = rememberCoroutineScope()
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                InventoryScreenModalsHost(
                    host = host,
                    ctx = app,
                    uiState = uiState,
                    inv = inv,
                    isOutfitSwapBusy = false,
                    crawlProgress = InventoryCrawlProgress(),
                    uiScope = uiScope,
                    snack = remember { SnackbarHostState() },
                    filterState = InventoryFilterState(),
                    hasPersistedLastLogoff = false,
                    trashId = trashFolderId,
                    lostAndFoundId = lostAndFoundFolderId,
                    selectedTargets = emptyList(),
                    bulkCaps = InventoryBulkCapabilities(),
                    clearActiveSelection = {},
                    clearSearchAndFilters = {},
                    applyFindOriginalResolution = {},
                    runMutation = { label, block ->
                        launchInventoryMutation(
                            ctx = app,
                            uiScope = uiScope,
                            uiState = uiState,
                            actionLabel = label,
                            isConnected = { host.session.state.value == ConnectionState.CONNECTED },
                        ) {
                            deliveryGate.await()
                            block()
                        }.also { launchedJob = it }
                    },
                    onPasteClipboard = {},
                    onPasteClipboardAsLink = {},
                    runBulkOperation = { _, _, _, _, _ -> },
                    folders = inv.folders.values.toList(),
                    items = listOf(sampleItem),
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("gift_bundle_recipient_row_$friendId").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("gift_bundle_send").assertIsEnabled().performClick()
        composeRule.waitForIdle()

        // Active runMutation-backed delivery sets mutationBusy, shows progress, hides busy notice, and disables inputs.
        assertNotNull(launchedJob)
        assertTrue(launchedJob!!.isActive)
        assertTrue(uiState.mutationBusy)
        val _ = composeRule.onNodeWithTag("gift_bundle_delivery_progress").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_mutation_gate_notice").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("gift_bundle_folder_name").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("gift_bundle_send").assertIsNotEnabled()

        // Tapping Cancel stops the active Job, releases mutationBusy, shows cancelled notice, and keeps sheet open.
        val _ = composeRule.onNodeWithTag("gift_bundle_cancel").performClick()
        composeRule.waitForIdle()
        assertTrue(launchedJob!!.isCancelled)
        assertFalse(uiState.mutationBusy)
        assertNotNull(uiState.sharingTarget)
        composeRule.onNodeWithTag("gift_bundle_delivery_progress").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("gift_bundle_delivery_cancelled").performScrollTo().assertIsDisplayed()

        // Second Cancel tap dismisses the sheet now that delivery is idle.
        val _ = composeRule.onNodeWithTag("gift_bundle_cancel").performClick()
        composeRule.waitForIdle()
        assertNull(uiState.sharingTarget)
    }

    @Test
    fun bulkShareGiftBundleComposerRoutesThroughRunMutationAndCancelsCleanly() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("inventory_gate_bulk_gift_bundle_cancel_test", ConnectionState.CONNECTED)
        val inv = sampleInventory()
        val uiState = createUiState().apply {
            showBulkSharePicker = true
        }
        setSessionFlow(
            host.session,
            "_friends",
            listOf(Friend(id = friendId, name = "Alex Resident", online = true, rightsGiven = 0, rightsHas = 0)),
        )
        val deliveryGate = CompletableDeferred<Unit>()
        var launchedJob: Job? = null
        val recordedLabels = mutableListOf<String>()

        composeRule.setContent {
            val uiScope = rememberCoroutineScope()
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                InventoryScreenModalsHost(
                    host = host,
                    ctx = app,
                    uiState = uiState,
                    inv = inv,
                    isOutfitSwapBusy = false,
                    crawlProgress = InventoryCrawlProgress(),
                    uiScope = uiScope,
                    snack = remember { SnackbarHostState() },
                    filterState = InventoryFilterState(),
                    hasPersistedLastLogoff = false,
                    trashId = trashFolderId,
                    lostAndFoundId = lostAndFoundFolderId,
                    selectedTargets = listOf(InventoryTarget.Item(sampleItem), InventoryTarget.Item(settingsItem)),
                    bulkCaps = InventoryBulkCapabilities(),
                    clearActiveSelection = {},
                    clearSearchAndFilters = {},
                    applyFindOriginalResolution = {},
                    runMutation = { label, block ->
                        recordedLabels += label
                        launchInventoryMutation(
                            ctx = app,
                            uiScope = uiScope,
                            uiState = uiState,
                            actionLabel = label,
                            isConnected = { host.session.state.value == ConnectionState.CONNECTED },
                        ) {
                            deliveryGate.await()
                            block()
                        }.also { launchedJob = it }
                    },
                    onPasteClipboard = {},
                    onPasteClipboardAsLink = {},
                    runBulkOperation = { _, _, _, _, _ -> },
                    folders = inv.folders.values.toList(),
                    items = listOf(sampleItem, settingsItem),
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("gift_bundle_recipient_row_$friendId").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("gift_bundle_send").assertIsEnabled().performClick()
        composeRule.waitForIdle()

        assertEquals(listOf("share gift bundle"), recordedLabels)
        assertNotNull(launchedJob)
        assertTrue(launchedJob!!.isActive)
        assertTrue(uiState.mutationBusy)
        val _ = composeRule.onNodeWithTag("gift_bundle_delivery_progress").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_mutation_gate_notice").assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("gift_bundle_cancel").performClick()
        composeRule.waitForIdle()
        assertTrue(launchedJob!!.isCancelled)
        assertFalse(uiState.mutationBusy)
        assertTrue(uiState.showBulkSharePicker)
        val _ = composeRule.onNodeWithTag("gift_bundle_delivery_cancelled").performScrollTo().assertIsDisplayed()
    }

    private fun createActionRunners(
        host: ViewerHost,
        uiState: InventoryUiState,
        uiScope: CoroutineScope,
        inv: InventoryState,
        undoExecutor: InventoryUndoExecutor,
        isConnected: Boolean = true,
        inventoryLocked: Boolean = false,
    ): InventoryScreenActionRunners = InventoryScreenActionRunners(
        host = host,
        ctx = ApplicationProvider.getApplicationContext<Application>(),
        uiState = uiState,
        uiScope = uiScope,
        snack = SnackbarHostState(),
        inv = inv,
        selectedTargets = emptyList(),
        isConnected = isConnected,
        inventoryLocked = inventoryLocked,
        undoExecutor = undoExecutor,
        undoActionLabel = "Undo",
        undoTargetMissingMsg = "Undo target missing",
        redoTargetMissingMsg = "Redo target missing",
        bulkVerbMoving = "Moving",
        bulkPastMoved = "Moved",
        bulkVerbCopying = "Copying",
        bulkPastCopied = "Copied",
        bulkVerbLinking = "Linking",
        bulkPastLinked = "Linked",
    )

    private class StubInventoryUndoExecutor(
        private val inv: InventoryState,
        private val fallbackRootId: UUID,
        private val onRenameItem: suspend (UUID, String) -> Unit = { _, _ -> },
        private val onRenameFolder: suspend (UUID, String) -> Unit = { _, _ -> },
    ) : InventoryUndoExecutor {
        override fun currentInventory(): InventoryState = inv
        override suspend fun renameFolder(folderId: UUID, newName: String) = onRenameFolder(folderId, newName)
        override suspend fun renameItem(itemId: UUID, newName: String) = onRenameItem(itemId, newName)
        override suspend fun moveFolder(folderId: UUID, destinationFolderId: UUID) = Unit
        override suspend fun moveItem(itemId: UUID, destinationFolderId: UUID) = Unit
        override suspend fun moveBulk(
            folderIds: List<UUID>,
            itemIds: List<UUID>,
            destinationFolderId: UUID,
        ): BulkInventoryResult = BulkInventoryResult(succeeded = 0, failed = 0)
        override suspend fun trashFolder(folderId: UUID) = Unit
        override suspend fun trashItem(itemId: UUID) = Unit
        override suspend fun trashBulk(
            folderIds: List<UUID>,
            itemIds: List<UUID>,
        ): BulkInventoryResult = BulkInventoryResult(succeeded = 0, failed = 0)
        override suspend fun restoreFolderFromTrash(folderId: UUID): UUID = fallbackRootId
        override suspend fun restoreFromTrash(itemId: UUID): UUID = fallbackRootId
        override suspend fun restoreBulkFromTrash(
            folderIds: List<UUID>,
            itemIds: List<UUID>,
        ): BulkInventoryResult = BulkInventoryResult(succeeded = 0, failed = 0)
    }

    @Test
    fun runUndoOrRedoAcquiresMutationBusySynchronouslyAndBlocksRapidDoubleTap() = runTest {
        val host = createHost("inventory_gate_undo_double_tap_test", ConnectionState.CONNECTED)
        val inv = sampleInventory()
        val uiState = createUiState()
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val undoGate = CompletableDeferred<Unit>()
        val redoGate = CompletableDeferred<Unit>()
        val renameCalls = mutableListOf<String>()
        val executor = StubInventoryUndoExecutor(
            inv = inv,
            fallbackRootId = rootId,
            onRenameItem = { itemId, newName ->
                renameCalls += "$itemId:$newName"
                if (newName == "Old Lamp") {
                    undoGate.await()
                } else if (newName == "Vintage Lamp") {
                    redoGate.await()
                }
            },
        )
        val command = InventoryUndoCommand.Rename(
            targetId = sampleItem.id,
            isFolder = false,
            previousName = "Old Lamp",
            newName = "Vintage Lamp",
        )
        host.inventoryUndoCoordinator.record(command)
        val runners = createActionRunners(
            host = host,
            uiState = uiState,
            uiScope = scope,
            inv = inv,
            undoExecutor = executor,
        )

        // First undo sets mutationBusy synchronously before coroutine dispatch.
        runners.performUndo()
        assertTrue(uiState.mutationBusy)

        // Rapid second undo and redo taps while queued/in-flight are rejected synchronously.
        runners.performUndo()
        runners.performRedo()
        assertTrue(uiState.mutationBusy)

        val _ = undoGate.complete(Unit)
        scope.advanceUntilIdle()
        assertFalse(uiState.mutationBusy)
        assertEquals(listOf("${sampleItem.id}:Old Lamp"), renameCalls)
        assertFalse(host.inventoryUndoCoordinator.state.value.canUndo)
        assertEquals(listOf(command), host.inventoryUndoCoordinator.state.value.redoStack)

        // First redo sets mutationBusy synchronously and blocks rapid double-tap.
        runners.performRedo()
        assertTrue(uiState.mutationBusy)
        runners.performRedo()
        runners.performUndo()
        assertTrue(uiState.mutationBusy)

        val _ = redoGate.complete(Unit)
        scope.advanceUntilIdle()
        assertFalse(uiState.mutationBusy)
        assertEquals(
            listOf("${sampleItem.id}:Old Lamp", "${sampleItem.id}:Vintage Lamp"),
            renameCalls,
        )
        assertEquals(listOf(command), host.inventoryUndoCoordinator.state.value.undoStack)
        assertFalse(host.inventoryUndoCoordinator.state.value.canRedo)
    }

    @Test
    fun runUndoOrRedoRejectsDisconnectedLockedAndCancelledScopesAndResetsBusyOnPreStartCancel() = runTest {
        val host = createHost("inventory_gate_undo_cancelled_scope_test", ConnectionState.DISCONNECTED)
        val inv = sampleInventory()
        val uiState = createUiState()
        val activeScope = TestScope(StandardTestDispatcher(testScheduler))
        var executorCalls = 0
        val executor = StubInventoryUndoExecutor(
            inv = inv,
            fallbackRootId = rootId,
            onRenameItem = { _, _ -> executorCalls++ },
            onRenameFolder = { _, _ -> executorCalls++ },
        )
        host.inventoryUndoCoordinator.record(
            InventoryUndoCommand.Rename(
                targetId = sampleItem.id,
                isFolder = false,
                previousName = "Old Lamp",
                newName = "Vintage Lamp",
            ),
        )

        // Live disconnected session rejects even if captured isConnected flag is stale true.
        val disconnectedRunners = createActionRunners(host, uiState, activeScope, inv, executor, isConnected = true)
        disconnectedRunners.performUndo()
        assertFalse(uiState.mutationBusy)
        activeScope.advanceUntilIdle()
        assertEquals(0, executorCalls)

        // Connected but inventoryLocked rejects synchronously.
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        val lockedRunners = createActionRunners(host, uiState, activeScope, inv, executor, inventoryLocked = true)
        lockedRunners.performUndo()
        assertFalse(uiState.mutationBusy)
        activeScope.advanceUntilIdle()
        assertEquals(0, executorCalls)

        // Cancelled uiScope rejects synchronously and never leaves mutationBusy stuck true.
        val cancelledScope = TestScope(StandardTestDispatcher(testScheduler))
        cancelledScope.cancel()
        val cancelledRunners = createActionRunners(host, uiState, cancelledScope, inv, executor)
        cancelledRunners.performUndo()
        assertFalse(uiState.mutationBusy)
        assertEquals(0, executorCalls)

        // Scope cancelled after launch but before coroutine body executes resets mutationBusy.
        val preStartCancelScope = TestScope(StandardTestDispatcher(testScheduler))
        val preStartCancelRunners = createActionRunners(host, uiState, preStartCancelScope, inv, executor)
        preStartCancelRunners.performUndo()
        assertTrue(uiState.mutationBusy)
        preStartCancelScope.cancel()
        preStartCancelScope.advanceUntilIdle()
        assertFalse(uiState.mutationBusy)
        assertEquals(0, executorCalls)
    }
}

package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryCrawlProgress
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

/**
 * Behavioral Robolectric Compose tests verifying RLVa `@setenv=n` enforcement across:
 * 1. [InventoryActionBottomSheet] Apply to Parcel row disabled/enabled state.
 * 2. [InventoryContextualActionSheetHost] `onApplySettingsToParcelRequest` restriction guard.
 * 3. [InventoryScreenModalsHost] parcel confirmation dialog lock transition and Phototools sky preservation.
 */
@RunWith(RobolectricTestRunner::class)
class RlvaEnvironmentParcelLockComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val createdHosts = mutableListOf<ViewerHost>()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val settingsFolderId = UUID.fromString("00000000-0000-4000-8000-000000000056")
    private val trashFolderId = UUID.fromString("00000000-0000-4000-8000-000000000014")
    private val lostAndFoundFolderId = UUID.fromString("00000000-0000-4000-8000-000000000016")

    private val settingsItem = InventoryItem(
        id = UUID.fromString("20000000-0000-4000-8000-000000000001"),
        parentId = settingsFolderId,
        name = "Golden Hour Sky",
        assetType = InventoryActionLogic.ASSET_SETTINGS,
        invType = 25,
        description = "Warm sunset sky",
        assetId = UUID.fromString("92000000-0000-4000-8000-000000000001"),
        baseMask = InventoryItem.PERM_ALL,
        ownerMask = InventoryItem.PERM_ALL,
    )

    private val testParcel = ParcelInfo(
        localId = 42,
        name = "Test Parcel",
        description = "",
        areaSqm = 512,
        ownerId = null,
        maxPrims = 100,
        totalPrims = 10,
        musicUrl = "",
        mediaUrl = "",
    )

    @After
    fun tearDownHosts() {
        for (host in createdHosts) {
            host.close()
        }
        createdHosts.clear()
    }

    private fun createHost(): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("rlva_env_parcel_lock_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app, Prefs(sp, DeviceTierDefaults.STANDARD)).also { createdHosts += it }
    }

    private fun sampleInventory(): InventoryState = InventoryState(
        rootId = rootId,
        folders = linkedMapOf(
            rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
            settingsFolderId to InventoryFolder(settingsFolderId, rootId, "Settings", 56, 1),
            trashFolderId to InventoryFolder(trashFolderId, rootId, "Trash", 14, 1),
            lostAndFoundFolderId to InventoryFolder(lostAndFoundFolderId, rootId, "Lost And Found", 16, 1),
        ),
        items = linkedMapOf(
            settingsFolderId to listOf(settingsItem),
        ),
        loaded = setOf(rootId, settingsFolderId, trashFolderId, lostAndFoundFolderId),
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

    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    private fun setRlvaEnvLocked(host: ViewerHost, sourceId: UUID, locked: Boolean) {
        host.setRlvaEnabled(true)
        val _ = host.session.rlva.processCommand(sourceId, "EnvLock", if (locked) "@setenv=n" else "@setenv=y")
        setSessionFlow(host.session, "_rlvaRestrictions", host.session.rlva.activeRestrictions())
    }

    @Test
    fun actionSheetDisablesApplyToParcelWhenRlvaLocksEnvironment() {
        val host = createHost()
        val inv = sampleInventory()
        val lockSource = UUID.randomUUID()
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(host.session, "_parcel", testParcel)
        setRlvaEnvLocked(host, lockSource, locked = true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                InventoryActionBottomSheet(
                    target = InventoryTarget.Item(settingsItem),
                    inv = inv,
                    host = host,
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
                    onApplySettingsLocally = {},
                    onApplySettingsToParcelRequest = {},
                    onOpenSettingsInEepEditor = {},
                    onUseSharedEnvironment = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("inventory_sheet_settings_apply_parcel")
            .performScrollTo()
            .assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("inventory_sheet_settings_apply_local")
            .performScrollTo()
            .assertIsNotEnabled()

        // Unlocking @setenv re-enables Apply to Parcel.
        composeRule.runOnIdle {
            setRlvaEnvLocked(host, lockSource, locked = false)
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("inventory_sheet_settings_apply_parcel")
            .performScrollTo()
            .assertIsEnabled()
    }

    @Test
    fun contextualActionSheetHostBlocksApplyToParcelRequestWhenLocked() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost()
        val inv = sampleInventory()
        val uiState = createUiState().apply {
            activeSheetTarget = InventoryTarget.Item(settingsItem)
        }
        val lockSource = UUID.randomUUID()
        host.setRlvaEnabled(true)
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(host.session, "_parcel", testParcel)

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
                    runMutation = { _, _ -> },
                    onPasteClipboard = {},
                    onPasteClipboardAsLink = {},
                    folders = inv.folders.values.toList(),
                    items = listOf(settingsItem),
                )
            }
        }
        composeRule.waitForIdle()

        // Activate RLVa @setenv=n after the sheet opened without triggering recomposition of the disabled state,
        // simulating a race between tapping the row and a script sending @setenv=n.
        val _ = host.session.rlva.processCommand(lockSource, "EnvLock", "@setenv=n")

        val _ = composeRule.onNodeWithTag("inventory_sheet_settings_apply_parcel")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        assertNull(uiState.confirmApplySettingsParcel)
        assertEquals(
            app.getString(FeatureInventoryR.string.social_info_notice_env_restricted_rlva),
            uiState.outfitNotice,
        )
    }

    @Test
    fun parcelConfirmDialogDisablesConfirmAndPreservesPhototoolsSkyWhenLocked() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost()
        val inv = sampleInventory()
        val lockSource = UUID.randomUUID()
        val initialSkyAssetId = UUID.randomUUID()
        host.auroraWeather.setPhototoolsSkyPreset(preset = "Custom Sunset", activeAssetId = initialSkyAssetId)

        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(host.session, "_parcel", testParcel)

        val uiState = createUiState().apply {
            confirmApplySettingsParcel = settingsItem
        }
        val recordedMutations = mutableListOf<String>()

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
                        recordedMutations += label
                        null
                    },
                    onPasteClipboard = {},
                    onPasteClipboardAsLink = {},
                    runBulkOperation = { _, _, _, _, _ -> },
                    folders = inv.folders.values.toList(),
                    items = listOf(settingsItem),
                )
            }
        }
        composeRule.waitForIdle()

        // Initially unlocked -> confirm button is enabled.
        val _ = composeRule.onNodeWithTag("inventory_settings_parcel_confirm").assertIsEnabled()

        // Activate @setenv=n while the dialog is open -> confirm button disables and RLVa notice appears.
        composeRule.runOnIdle {
            setRlvaEnvLocked(host, lockSource, locked = true)
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("inventory_settings_parcel_confirm").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("inventory_settings_parcel_rlva_notice").assertIsDisplayed()

        // Clear lock to verify the race guard inside onClick: lock again without pushing StateFlow update,
        // then tap confirm -> must dismiss, emit RLVa notice, skip runMutation, and preserve Phototools sky.
        composeRule.runOnIdle {
            setRlvaEnvLocked(host, lockSource, locked = false)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_settings_parcel_confirm").assertIsEnabled()

        val _ = host.session.rlva.processCommand(lockSource, "EnvLock", "@setenv=n")
        val _ = composeRule.onNodeWithTag("inventory_settings_parcel_confirm").performClick()
        composeRule.waitForIdle()

        assertTrue(recordedMutations.isEmpty())
        assertNull(uiState.confirmApplySettingsParcel)
        assertEquals(
            app.getString(FeatureInventoryR.string.social_info_notice_env_restricted_rlva),
            uiState.outfitNotice,
        )
        assertEquals("Custom Sunset", host.phototoolsSkyState.value.activePreset)
        assertEquals(initialSkyAssetId, host.phototoolsSkyState.value.activeAssetId)
    }

    private fun assertTrue(condition: Boolean) {
        org.junit.Assert.assertTrue(condition)
    }
}

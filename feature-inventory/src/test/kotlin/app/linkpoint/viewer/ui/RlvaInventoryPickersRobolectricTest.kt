package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.inventory.NotecardEmbeddedItem
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.tools.RlvaRestriction
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.rlvaEnabled
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID
import app.linkpoint.viewer.host.R as ViewerHostR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/**
 * Behavioral Robolectric Compose tests verifying that RLVa `@showinv=n` locks all five modal
 * inventory pickers (`InventorySharePickerSheet`, `GroupNoticeAttachmentPickerSheet`,
 * `NotecardAttachmentPickerSheet`, `InventoryAssetPickerSheet`, and `BuildStudioAddItemDialog`)
 * as well as `ViewerHost.openInventorySharePicker`, reacts immediately when `@showinv=n` activates
 * while open, suppresses folder fetches, and keeps emergency RLVa release controls reachable.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w480dp-h1400dp")
class RlvaInventoryPickersRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun createHost(prefsName: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app, Prefs(sp))
    }

    @Suppress("UNCHECKED_CAST")
    private fun setInventory(host: ViewerHost, state: InventoryState) {
        val field = ViewerSession::class.java.getDeclaredField("_inventory").apply {
            isAccessible = true
        }
        val flow = field.get(host.session) as MutableStateFlow<InventoryState>
        flow.value = state
    }

    @Suppress("UNCHECKED_CAST")
    private fun setConnectionState(host: ViewerHost, state: ConnectionState) {
        val field = ViewerSession::class.java.getDeclaredField("_state").apply {
            isAccessible = true
        }
        val flow = field.get(host.session) as MutableStateFlow<ConnectionState>
        flow.value = state
    }

    @Suppress("UNCHECKED_CAST")
    private fun applyRlvaCommand(host: ViewerHost, command: String) {
        val controllerId = UUID.fromString("cccc0000-0000-4000-8000-000000000001")
        val _ = host.session.rlva.processCommand(controllerId, "Collar", command)
        val field = ViewerSession::class.java.getDeclaredField("_rlvaRestrictions").apply {
            isAccessible = true
        }
        val flow = field.get(host.session) as MutableStateFlow<List<RlvaRestriction>>
        flow.value = host.session.rlva.activeRestrictions()
    }

    private fun awaitNodeWithTag(tag: String) {
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun awaitNodeWithText(text: String) {
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun sampleInventory(): Triple<InventoryState, InventoryFolder, InventoryItem> {
        val rootId = UUID.randomUUID()
        val libRootId = UUID.randomUUID()
        val texturesId = UUID.randomUUID()
        val root = InventoryFolder(rootId, null, "My Inventory", 8, 1)
        val libRoot = InventoryFolder(libRootId, null, "Library", 8, 1)
        val textures = InventoryFolder(texturesId, rootId, "Textures", 0, 1)
        val item = InventoryItem(
            id = UUID.randomUUID(),
            parentId = rootId,
            name = "Secret Texture",
            assetType = InventoryActionLogic.ASSET_TEXTURE,
            invType = 0,
            description = "Personal asset",
            assetId = UUID.randomUUID(),
            ownerMask = InventoryItem.PERM_COPY or InventoryItem.PERM_MODIFY or InventoryItem.PERM_TRANSFER,
        )
        val texItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = texturesId,
            name = "Marble Surface",
            assetType = InventoryActionLogic.ASSET_TEXTURE,
            invType = 0,
            description = "Stone",
            assetId = UUID.randomUUID(),
            ownerMask = InventoryItem.PERM_COPY or InventoryItem.PERM_MODIFY or InventoryItem.PERM_TRANSFER,
        )
        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libRootId,
            folders = mapOf(rootId to root, libRootId to libRoot, texturesId to textures),
            items = mapOf(rootId to listOf(item), texturesId to listOf(texItem)),
            loaded = setOf(rootId, libRootId, texturesId),
        )
        return Triple(state, textures, item)
    }

    @Test
    fun openInventorySharePickerBlocksShowInvEvenWithShareExceptionAndPreservesShareRestriction() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("rlva_open_share_picker_test")
        setConnectionState(host, ConnectionState.CONNECTED)
        host.setRlvaEnabled(true)

        val exemptRecipient = UUID.fromString("22222222-2222-4222-8222-222222222222")
        val blockedRecipient = UUID.fromString("33333333-3333-4333-8333-333333333333")
        val lockedMessage = app.getString(ViewerHostR.string.world_rlva_inventory_locked_message)
        val shareRestrictedMessage = app.getString(ViewerHostR.string.core_notice_rlva_share_restricted)

        // @showinv=n alone blocks direct share picker entry with locked message.
        applyRlvaCommand(host, "@showinv=n")
        host.openInventorySharePicker(exemptRecipient, "Exempt Friend")
        assertNull(host.inventoryShareTarget.value)
        assertEquals(lockedMessage, host.inventoryShareFeedback.value?.message)
        assertEquals(true, host.inventoryShareFeedback.value?.isError)

        // Even with @share:<uuid>=add exception, @showinv=n still blocks opening.
        applyRlvaCommand(host, "@share=n,share:$exemptRecipient=add")
        host.openInventorySharePicker(exemptRecipient, "Exempt Friend")
        assertNull(host.inventoryShareTarget.value)
        assertEquals(lockedMessage, host.inventoryShareFeedback.value?.message)

        // Clearing @showinv while keeping @share=n + @share:<uuid>=add preserves @share semantics.
        host.session.clearRlvaRestrictions()
        applyRlvaCommand(host, "@share=n,share:$exemptRecipient=add")

        host.openInventorySharePicker(blockedRecipient, "Blocked Friend")
        assertNull(host.inventoryShareTarget.value)
        assertEquals(shareRestrictedMessage, host.inventoryShareFeedback.value?.message)

        host.openInventorySharePicker(exemptRecipient, "Exempt Friend")
        assertNotNull(host.inventoryShareTarget.value)
        assertEquals(exemptRecipient, host.inventoryShareTarget.value?.recipientId)
    }

    @Test
    fun inventorySharePickerSheetLocksReactivelyAndUnlocksViaEmergencyClear() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("rlva_share_picker_sheet_test")
        val (inv, folder, item) = sampleInventory()
        setInventory(host, inv)
        setConnectionState(host, ConnectionState.CONNECTED)
        host.setRlvaEnabled(true)
        applyRlvaCommand(host, "@showinv=n")

        val recipientId = UUID.randomUUID()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                InventorySharePickerSheet(
                    host = host,
                    target = ViewerHost.InventoryShareTarget(recipientId, "Alex"),
                    onDismiss = {},
                )
            }
        }

        // Initially locked: locked placeholder visible, search/breadcrumbs/items hidden.
        val _ = composeRule.onNodeWithTag("inventory_share_picker_rlva_locked").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(app.getString(ViewerHostR.string.world_rlva_inventory_locked_message)).assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithTag("inventory_share_picker_search").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithTag("inventory_share_picker_breadcrumbs").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithTag("inventory_share_picker_item_${item.id}").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithTag("inventory_share_picker_folder_${folder.id}").fetchSemanticsNodes().isEmpty())

        // Emergency clear restores normal browsing reactively.
        val _ = composeRule.onNodeWithTag("rlva_locked_emergency_clear").assertIsDisplayed().performClick()
        awaitNodeWithTag("inventory_share_picker_item_${item.id}")
        val _ = composeRule.onNodeWithTag("inventory_share_picker_search").assertIsDisplayed()

        // Activating @showinv=n while open immediately switches back to locked state.
        applyRlvaCommand(host, "@showinv=n")
        awaitNodeWithTag("inventory_share_picker_rlva_locked")
        assertTrue(composeRule.onAllNodesWithTag("inventory_share_picker_item_${item.id}").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithTag("inventory_share_picker_search").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun groupNoticeAttachmentPickerEnforcesShowInvIndependentlyOfShareAndUnlocksOnDisableRlva() {
        val host = createHost("rlva_group_notice_picker_test")
        val (inv, _, item) = sampleInventory()
        setInventory(host, inv)
        setConnectionState(host, ConnectionState.CONNECTED)
        host.setRlvaEnabled(true)
        // Only @share=n active (not @showinv=n) must NOT lock group notice attachment picker.
        applyRlvaCommand(host, "@share=n")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                GroupNoticeAttachmentPickerSheet(
                    host = host,
                    onSelectItem = {},
                    onDismiss = {},
                )
            }
        }

        awaitNodeWithTag("group_notice_attachment_picker_item_${item.id}")
        assertTrue(composeRule.onAllNodesWithTag("group_notice_attachment_picker_rlva_locked").fetchSemanticsNodes().isEmpty())

        // Activating @showinv=n while open immediately locks and hides items/search.
        applyRlvaCommand(host, "@showinv=n")
        awaitNodeWithTag("group_notice_attachment_picker_rlva_locked")
        assertTrue(composeRule.onAllNodesWithTag("group_notice_attachment_picker_item_${item.id}").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithTag("group_notice_attachment_picker_search").fetchSemanticsNodes().isEmpty())

        // Disabling RLVa restores browsing reactively.
        val _ = composeRule.onNodeWithTag("rlva_locked_disable").assertIsDisplayed().performClick()
        assertFalse(host.rlvaEnabled.value)
        awaitNodeWithTag("group_notice_attachment_picker_item_${item.id}")
    }

    @Test
    fun notecardAttachmentPickerLocksOnShowInvAndRestoresOnEmergencyClear() {
        val host = createHost("rlva_notecard_picker_test")
        val (inv, _, item) = sampleInventory()
        setInventory(host, inv)
        setConnectionState(host, ConnectionState.CONNECTED)
        host.setRlvaEnabled(true)
        applyRlvaCommand(host, "@showinv=n")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                NotecardAttachmentPickerSheet(
                    host = host,
                    onSelectItem = {},
                    onDismiss = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("notecard_attach_picker_rlva_locked").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithTag("notecard_attach_picker_search").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithTag("notecard_attach_picker_item_${item.id}").fetchSemanticsNodes().isEmpty())

        val _ = composeRule.onNodeWithTag("rlva_locked_emergency_clear").performClick()
        awaitNodeWithTag("notecard_attach_picker_item_${item.id}")

        applyRlvaCommand(host, "@showinv=n")
        awaitNodeWithTag("notecard_attach_picker_rlva_locked")
        assertTrue(composeRule.onAllNodesWithTag("notecard_attach_picker_item_${item.id}").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun inventoryAssetPickerSheetLocksOnShowInvHidesLibrarySwitcherAndUnlocksReactively() {
        val host = createHost("rlva_asset_picker_test")
        val (inv, _, _) = sampleInventory()
        val texturesFolderId = inv.folders.values.first { it.name == "Textures" }.id
        val texItem = inv.items[texturesFolderId]!!.first()
        setInventory(host, inv)
        setConnectionState(host, ConnectionState.CONNECTED)
        host.setRlvaEnabled(true)
        applyRlvaCommand(host, "@showinv=n")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                InventoryAssetPickerSheet(
                    host = host,
                    assetType = InventoryActionLogic.ASSET_TEXTURE,
                    title = "Pick Texture",
                    onSelect = { _, _ -> },
                    onDismiss = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("inventory_picker_rlva_locked").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithTag("inventory_picker_search").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithTag("inventory_picker_root_switcher").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithTag("inventory_picker_item_${texItem.id}").fetchSemanticsNodes().isEmpty())

        val _ = composeRule.onNodeWithTag("rlva_locked_emergency_clear").performClick()
        awaitNodeWithTag("inventory_picker_item_${texItem.id}")
        val _ = composeRule.onNodeWithTag("inventory_picker_search").assertIsDisplayed()

        // Mid-session @showinv=n immediately locks the open picker.
        applyRlvaCommand(host, "@showinv=n")
        awaitNodeWithTag("inventory_picker_rlva_locked")
        assertTrue(composeRule.onAllNodesWithTag("inventory_picker_item_${texItem.id}").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithTag("inventory_picker_search").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun buildStudioAddItemDialogLocksOnShowInvAndUnlocksViaEmergencyControls() {
        val host = createHost("rlva_build_studio_add_item_test")
        val (inv, _, item) = sampleInventory()
        setInventory(host, inv)
        setConnectionState(host, ConnectionState.CONNECTED)
        host.setRlvaEnabled(true)
        applyRlvaCommand(host, "@showinv=n")

        val selected = SimObject(localId = 101L, fullId = UUID.randomUUID())

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                BuildStudioAddItemDialog(
                    host = host,
                    backend = LiveSessionBuildBackend(
                        session = host.session,
                        disconnectedMessage = "Disconnected",
                    ),
                    selectedObject = selected,
                    inventoryState = inv,
                    isCrawling = false,
                    canMutateContents = true,
                    canModifyObject = true,
                    readOnlyObjectMsg = "Read only",
                    onDismiss = {},
                    onRequestNoCopyMove = {},
                    onStatus = { _, _ -> },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("contents_add_item_rlva_locked").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithTag("contents_add_item_filter").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText(item.name).fetchSemanticsNodes().isEmpty())

        // Emergency clear restores filter and candidate items.
        val _ = composeRule.onNodeWithTag("rlva_locked_emergency_clear").performClick()
        awaitNodeWithTag("contents_add_item_filter")
        awaitNodeWithText(item.name)

        // Activating @showinv=n while open immediately hides candidates and filter.
        applyRlvaCommand(host, "@showinv=n")
        awaitNodeWithTag("contents_add_item_rlva_locked")
        assertTrue(composeRule.onAllNodesWithTag("contents_add_item_filter").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText(item.name).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun sharedPickerBrowserSuppressesFolderFetchesWhileRlvaLockedAndFetchesOnceUnlocked() {
        val rootId = UUID.randomUUID()
        val root = InventoryFolder(rootId, null, "My Inventory", 8, 1)
        val unloadedState = InventoryState(
            rootId = rootId,
            folders = mapOf(rootId to root),
            items = emptyMap(),
            loaded = emptySet(),
        )
        val fetchedFolders = mutableListOf<UUID>()
        var locked by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                GroupNoticeAttachmentPickerSheetContent(
                    inv = unloadedState,
                    isConnected = true,
                    onFetchFolder = { folderId -> fetchedFolders += folderId },
                    onSelectItem = {},
                    onDismiss = {},
                    rlvaInventoryLocked = locked,
                    onRlvaEmergencyClear = { locked = false },
                    onRlvaDisable = { locked = false },
                )
            }
        }

        composeRule.waitForIdle()
        assertTrue("Folder fetch must be suppressed while locked", fetchedFolders.isEmpty())
        val _ = composeRule.onNodeWithTag("group_notice_attachment_picker_rlva_locked").assertIsDisplayed()

        // Unlocking triggers the deferred folder fetch.
        val _ = composeRule.onNodeWithTag("rlva_locked_emergency_clear").performClick()
        composeRule.waitForIdle()
        assertFalse("Expected emergency clear to unlock picker", locked)
        composeRule.waitUntil(timeoutMillis = 5_000L) { fetchedFolders.contains(rootId) }
        assertEquals(listOf(rootId), fetchedFolders)
    }

    @Test
    fun pressPickerSheetsRenderEditorialHeaderAndCloseHandlerWithoutDuplicateChrome() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("press_picker_headers_test")
        val (inv, _, _) = sampleInventory()
        setInventory(host, inv)
        setConnectionState(host, ConnectionState.CONNECTED)

        val recipientId = UUID.randomUUID()
        var activeSheet by mutableIntStateOf(0)
        var dismissedCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink"), layout = LayoutPacks.PRESS) {
                when (activeSheet) {
                    0 -> NotecardAttachmentPickerSheet(
                        host = host,
                        onSelectItem = {},
                        onDismiss = { dismissedCount++ },
                    )

                    1 -> InventorySharePickerSheet(
                        host = host,
                        target = ViewerHost.InventoryShareTarget(recipientId, "Alex"),
                        onDismiss = { dismissedCount++ },
                    )

                    2 -> GroupNoticeAttachmentPickerSheet(
                        host = host,
                        onSelectItem = {},
                        onDismiss = { dismissedCount++ },
                    )
                }
            }
        }

        // 1. NotecardAttachmentPickerSheet renders a single editorial title and ThemedToolPanel close button.
        val notecardTitle = app.getString(UiComponentsR.string.notecard_attach_picker_title)
        assertEquals(1, composeRule.onAllNodesWithText(notecardTitle).fetchSemanticsNodes().size)
        val _ = composeRule.onNodeWithTag("notecard_attach_picker_close")
            .assertIsDisplayed()
            .assertContentDescriptionEquals(app.getString(UiComponentsR.string.notecard_close_cd))
            .performClick()
        assertEquals(1, dismissedCount)

        // 2. InventorySharePickerSheet renders a single editorial title and ThemedToolPanel close button.
        composeRule.runOnIdle { activeSheet = 1 }
        composeRule.waitForIdle()
        val shareTitle = app.getString(UiComponentsR.string.inventory_share_picker_title, "Alex")
        assertEquals(1, composeRule.onAllNodesWithText(shareTitle).fetchSemanticsNodes().size)
        val _ = composeRule.onNodeWithTag("inventory_share_picker_close")
            .assertIsDisplayed()
            .assertContentDescriptionEquals(app.getString(UiComponentsR.string.inventory_share_picker_close_cd))
            .performClick()
        assertEquals(2, dismissedCount)

        // 3. GroupNoticeAttachmentPickerSheet renders a single editorial title and ThemedToolPanel close button.
        composeRule.runOnIdle { activeSheet = 2 }
        composeRule.waitForIdle()
        val groupTitle = app.getString(UiComponentsR.string.group_notice_attachment_picker_title)
        assertEquals(1, composeRule.onAllNodesWithText(groupTitle).fetchSemanticsNodes().size)
        val _ = composeRule.onNodeWithTag("group_notice_attachment_picker_close")
            .assertIsDisplayed()
            .assertContentDescriptionEquals(app.getString(UiComponentsR.string.group_notice_attachment_picker_close_cd))
            .performClick()
        assertEquals(3, dismissedCount)
    }

    private fun sampleTextureData(): TextureData {
        val rgba = byteArrayOf(
            0, 255.toByte(), 0, 255.toByte(), 0, 0, 255.toByte(), 128.toByte(),
            255.toByte(), 0, 0, 255.toByte(), 255.toByte(), 255.toByte(), 255.toByte(), 64,
        )
        return TextureData(
            width = 2,
            height = 2,
            hasAlpha = true,
            levels = listOf(rgba),
            isTopDown = true,
        )
    }

    @Test
    fun inventoryTexturePickerDialogLocksUnderShowInvSkipsFolderFetchesAndUnlocksViaEmergencyClear() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("rlva_texture_picker_dialog_test")
        val (inv, texturesFolder, _) = sampleInventory()
        val unloadedInv = inv.copy(loaded = setOf(inv.rootId!!, inv.libraryRootId!!))
        setInventory(host, unloadedInv)
        setConnectionState(host, ConnectionState.CONNECTED)
        host.setRlvaEnabled(true)
        applyRlvaCommand(host, "@showinv=n")

        var fetchCount = 0
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                InventoryTexturePickerDialog(
                    host = host,
                    slot = ProfilePortraitSlot.SECOND_LIFE,
                    onSelectTexture = {},
                    onDismiss = {},
                    filterDispatcher = Dispatchers.Main.immediate,
                    onFetchFolders = {
                        fetchCount++
                        setInventory(host, inv)
                    },
                )
            }
        }

        // Initially locked: locked modal visible, folder fetch skipped, personal textures hidden.
        val _ = composeRule.onNodeWithTag("profile_texture_picker_rlva_locked").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(app.getString(ViewerHostR.string.world_rlva_inventory_locked_message)).assertIsDisplayed()
        assertEquals("Folder fetch must not run while @showinv=n is active", 0, fetchCount)
        assertTrue(composeRule.onAllNodesWithTag("profile_texture_picker_dialog").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("Marble Surface").fetchSemanticsNodes().isEmpty())

        // Emergency clear restores picker and allows folder fetch + texture listing.
        val _ = composeRule.onNodeWithTag("rlva_locked_emergency_clear").assertIsDisplayed().performClick()
        awaitNodeWithText("Marble Surface")
        assertTrue("Expected folder fetch to run after unlocking (folder=${texturesFolder.id})", fetchCount >= 1)

        // Activating @showinv=n while open immediately switches back to locked modal.
        applyRlvaCommand(host, "@showinv=n")
        awaitNodeWithTag("profile_texture_picker_rlva_locked")
        assertTrue(composeRule.onAllNodesWithText("Marble Surface").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun inventoryTexturePreviewDialogEnforcesViewTextureSkipsLoadsAndRecyclesActiveBitmap() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("rlva_texture_preview_dialog_test")
        val (inv, _, item) = sampleInventory()
        setInventory(host, inv)
        setConnectionState(host, ConnectionState.CONNECTED)
        host.setRlvaEnabled(true)
        applyRlvaCommand(host, "@viewtexture=n")

        var loadCalls = 0
        var allocatedBitmap: Bitmap? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                InventoryTexturePreviewDialog(
                    host = host,
                    item = item,
                    onDismiss = {},
                    loadTexture = {
                        loadCalls++
                        sampleTextureData()
                    },
                    decodeDispatcher = Dispatchers.Main.immediate,
                    onPreviewBitmapAllocated = { bmp -> allocatedBitmap = bmp },
                )
            }
        }

        // Initially locked under @viewtexture=n: locked modal shown and texture loader never invoked.
        val _ = composeRule.onNodeWithTag("inventory_texture_preview_rlva_locked").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(app.getString(UiComponentsR.string.world_rlva_texture_view_locked_message)).assertIsDisplayed()
        assertEquals("Texture loader must not run under @viewtexture=n", 0, loadCalls)
        assertNull("No preview bitmap should be allocated under @viewtexture=n", allocatedBitmap)

        // Emergency clear unlocks preview and loads the texture bitmap.
        val _ = composeRule.onNodeWithTag("rlva_locked_emergency_clear").assertIsDisplayed().performClick()
        awaitNodeWithTag("inventory_texture_preview_dialog")
        composeRule.waitUntil(timeoutMillis = 5_000L) { allocatedBitmap != null }
        val loadedBitmap = allocatedBitmap
        assertNotNull(loadedBitmap)
        assertFalse("Loaded bitmap should be active while unlocked", loadedBitmap!!.isRecycled)
        assertEquals(1, loadCalls)

        // Activating @viewtexture=n while open immediately switches to locked modal and recycles bitmap.
        applyRlvaCommand(host, "@viewtexture=n")
        awaitNodeWithTag("inventory_texture_preview_rlva_locked")
        assertTrue("Active preview bitmap must be recycled when @viewtexture=n activates", loadedBitmap.isRecycled)
        assertTrue(composeRule.onAllNodesWithTag("inventory_texture_preview_dialog").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun inventoryActionBottomSheetDisablesTexturePreviewRowUnderViewTexture() {
        val host = createHost("rlva_action_sheet_viewtexture_test")
        val (inv, _, item) = sampleInventory()
        setInventory(host, inv)
        setConnectionState(host, ConnectionState.CONNECTED)
        host.setRlvaEnabled(true)
        applyRlvaCommand(host, "@viewtexture=n")

        var previewCalls = 0
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                InventoryActionBottomSheet(
                    target = InventoryTarget.Item(item),
                    inv = inv,
                    host = host,
                    onDismiss = {},
                    onPrimaryLandmarkTeleport = {},
                    onPrimaryReadNotecard = {},
                    onPreviewTexture = { previewCalls++ },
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

        awaitNodeWithTag("inventory_sheet_preview_texture")
        val _ = composeRule.onNodeWithTag("inventory_sheet_preview_texture").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("inventory_sheet_preview_texture").performClick()
        assertEquals("Clicking disabled preview texture row must not open preview", 0, previewCalls)

        // Clearing @viewtexture=n re-enables the texture preview row.
        host.session.clearRlvaRestrictions()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_sheet_preview_texture").assertIsEnabled().performClick()
        assertEquals(1, previewCalls)
    }

    @Test
    fun notecardEmbeddedTexturePreviewActionHiddenUnderViewTextureLock() {
        val host = createHost("rlva_notecard_viewtexture_test")
        setConnectionState(host, ConnectionState.CONNECTED)
        host.setRlvaEnabled(true)
        applyRlvaCommand(host, "@viewtexture=n")

        val embeddedTexture = NotecardEmbeddedItem(
            extCharIndex = 0,
            itemId = UUID.randomUUID(),
            assetId = UUID.randomUUID(),
            assetType = InventoryActionLogic.ASSET_TEXTURE,
            invType = 0,
            name = "Embedded Poster",
            description = "Texture inside notecard",
        )
        var previewedName: String? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                val textureViewLocked = rememberRlvaTextureViewLocked(host)
                NotecardReaderBottomSheet(
                    notecardKey = "nc_viewtexture_test",
                    title = "Gallery Note",
                    loading = false,
                    error = null,
                    body = "See attached texture.",
                    embeddedItems = listOf(embeddedTexture),
                    canEdit = false,
                    onDismiss = {},
                    onRetryLoad = {},
                    onEdit = {},
                    onTeleportSlurl = {},
                    onCopyItem = {},
                    onPreviewTexture = if (textureViewLocked) {
                        null
                    } else {
                        { embedded -> previewedName = embedded.name }
                    },
                )
            }
        }

        awaitNodeWithTag("notecard_attachment_row_0")
        assertTrue(
            "Embedded texture preview button must be hidden under @viewtexture=n",
            composeRule.onAllNodesWithTag("notecard_attachment_direct_action_button_0").fetchSemanticsNodes().isEmpty(),
        )

        // Clearing @viewtexture=n restores the embedded texture preview button.
        host.session.clearRlvaRestrictions()
        awaitNodeWithTag("notecard_attachment_direct_action_button_0")
        val _ = composeRule.onNodeWithTag("notecard_attachment_direct_action_button_0").performClick()
        assertEquals("Embedded Poster", previewedName)
    }
}

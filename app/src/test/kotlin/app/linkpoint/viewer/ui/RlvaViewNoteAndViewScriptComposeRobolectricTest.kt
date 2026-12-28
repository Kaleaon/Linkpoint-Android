package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.TaskInventoryLoadState
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.tools.RlvaRestriction
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

/**
 * Behavioral Robolectric Compose tests verifying RLVa `@viewnote=n` and `@viewscript=n` UI gating
 * across [InventoryActionBottomSheet], [BuildStudioContentsTab], [LslScriptEditorDialog], and
 * [RlvaAuditSheet] (`SocialAndRlvaUi`).
 */
@RunWith(RobolectricTestRunner::class)
class RlvaViewNoteAndViewScriptComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val controllerId = UUID.fromString("44444444-4444-4444-8444-444444444444")
    private val selfId = UUID.fromString("11111111-1111-4111-8111-111111111119")
    private val rootId = UUID.fromString("22222222-2222-4222-8222-222222222229")
    private val objId = UUID.fromString("33333333-3333-4333-8333-333333333339")

    @After
    fun tearDown() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.session.rlva.clearAll()
        syncRlvaRestrictions(app.host.session)
        app.host.setRlvaEnabled(false)
    }

    @Suppress("UNCHECKED_CAST")
    private fun syncRlvaRestrictions(session: ViewerSession) {
        val inventoryStateField = ViewerSession::class.java.getDeclaredField("inventoryState")
        inventoryStateField.isAccessible = true
        val inventoryState = checkNotNull(inventoryStateField.get(session))
        val restrictionsField = inventoryState.javaClass.getDeclaredField("_rlvaRestrictions")
        restrictionsField.isAccessible = true
        val restrictionsFlow = restrictionsField.get(inventoryState) as MutableStateFlow<List<RlvaRestriction>>
        restrictionsFlow.value = session.rlva.activeRestrictions()
    }

    @Suppress("UNCHECKED_CAST")
    private fun setConnected(session: ViewerSession, connected: Boolean) {
        val worldStateField = ViewerSession::class.java.getDeclaredField("worldState")
        worldStateField.isAccessible = true
        val worldState = checkNotNull(worldStateField.get(session))
        val stateField = worldState.javaClass.getDeclaredField("_state")
        stateField.isAccessible = true
        (stateField.get(worldState) as MutableStateFlow<ConnectionState>).value =
            if (connected) ConnectionState.CONNECTED else ConnectionState.DISCONNECTED
    }

    @Test
    fun inventoryActionBottomSheetDisablesNotecardActionsUnderViewNoteRestriction() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val notecard = InventoryItem(
            id = UUID.fromString("55555555-5555-4555-8555-555555555551"),
            parentId = rootId,
            name = "Locked Note",
            assetType = InventoryActionLogic.ASSET_NOTECARD,
            invType = InventoryActionLogic.ASSET_NOTECARD,
            description = "",
            assetId = UUID.fromString("55555555-5555-4555-8555-555555555552"),
        )
        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(rootId to InventoryFolder(rootId, UUID(0L, 0L), "My Inventory", 8, 1)),
            items = mapOf(rootId to listOf(notecard)),
        )
        val expectedNotice = app.getString(R.string.core_notice_rlva_viewnote_restricted)

        app.host.setRlvaEnabled(true)
        val _ = app.host.session.rlva.processCommand(controllerId, "Collar", "@viewnote=n")
        syncRlvaRestrictions(app.host.session)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryActionBottomSheet(
                    target = InventoryTarget.Item(notecard),
                    inv = inv,
                    host = app.host,
                    onDismiss = {},
                    onPrimaryLandmarkTeleport = {},
                    onPrimaryReadNotecard = {},
                    onPreviewTexture = {},
                    onEditNotecard = {},
                    onOpenScript = {},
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

        val _ = composeRule.onNodeWithTag("inventory_sheet_read_notecard").assertIsDisplayed().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("inventory_sheet_edit_notecard").assertIsDisplayed().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("inventory_sheet_read_notecard").assertTextContains(expectedNotice, substring = true)
    }

    @Test
    fun inventoryActionBottomSheetDisablesScriptActionUnderViewScriptRestriction() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val script = InventoryItem(
            id = UUID.fromString("66666666-6666-4666-8666-666666666661"),
            parentId = rootId,
            name = "Locked Script",
            assetType = InventoryActionLogic.ASSET_SCRIPT,
            invType = InventoryActionLogic.ASSET_SCRIPT,
            description = "",
            assetId = UUID.fromString("66666666-6666-4666-8666-666666666662"),
        )
        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(rootId to InventoryFolder(rootId, UUID(0L, 0L), "My Inventory", 8, 1)),
            items = mapOf(rootId to listOf(script)),
        )
        val expectedNotice = app.getString(R.string.core_notice_rlva_viewscript_restricted)

        app.host.setRlvaEnabled(true)
        val _ = app.host.session.rlva.processCommand(controllerId, "Collar", "@viewscript=n")
        syncRlvaRestrictions(app.host.session)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryActionBottomSheet(
                    target = InventoryTarget.Item(script),
                    inv = inv,
                    host = app.host,
                    onDismiss = {},
                    onPrimaryLandmarkTeleport = {},
                    onPrimaryReadNotecard = {},
                    onPreviewTexture = {},
                    onEditNotecard = {},
                    onOpenScript = {},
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

        val _ = composeRule.onNodeWithTag("inventory_sheet_edit_script").assertIsDisplayed().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("inventory_sheet_edit_script").assertTextContains(expectedNotice, substring = true)
    }

    @Test
    fun buildStudioContentsTabDisablesNotecardAndScriptControlsUnderRlvaRestrictions() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setConnected(app.host.session, true)
        val agentField = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        agentField.isAccessible = true
        agentField.set(app.host.session, selfId)

        val selected = SimObject(localId = 404L, fullId = objId, ownerId = selfId)
        val inspectInfo = ObjectInspectInfo(
            objectId = objId,
            name = "Test Prim",
            ownerId = selfId,
            ownerMask = ObjectPermissionsLogic.PERM_ALL,
        )
        val scriptItem = TaskInventoryItem(
            itemId = UUID.fromString("77777777-7777-4777-8777-777777777771"),
            parentId = objId,
            assetId = UUID.fromString("77777777-7777-4777-8777-777777777772"),
            name = "PrimScript.lsl",
            description = "",
            assetType = 10,
            invType = 10,
            ownerMask = ObjectPermissionsLogic.PERM_ALL,
        )
        val notecardItem = TaskInventoryItem(
            itemId = UUID.fromString("77777777-7777-4777-8777-777777777773"),
            parentId = objId,
            assetId = UUID.fromString("77777777-7777-4777-8777-777777777774"),
            name = "PrimNote",
            description = "",
            assetType = 7,
            invType = 7,
            ownerMask = ObjectPermissionsLogic.PERM_ALL,
        )
        val items = listOf(scriptItem, notecardItem)
        val backend = LiveSessionBuildBackend(app.host.session, disconnectedMessage = "Disconnected")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioContentsTab(
                        backend = backend,
                        selectedObject = selected,
                        inspectInfo = inspectInfo,
                        items = items,
                        loadState = TaskInventoryLoadState.Loaded(items),
                        scriptStatusMap = emptyMap(),
                        isConnected = true,
                        rlvaAllowsEdit = true,
                        rlvaAllowsViewNote = false,
                        rlvaAllowsViewScript = false,
                        host = app.host,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("contents_rlva_viewnote_restricted_banner").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("contents_rlva_viewscript_restricted_banner").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("contents_scripts_recompile_all").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("contents_edit_script").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("contents_read_notecard").performScrollTo().assertIsNotEnabled()
    }

    @Test
    fun lslScriptEditorDialogBlocksFetchAndDisplaysLocalizedErrorUnderViewScriptRestriction() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setConnected(app.host.session, true)
        app.host.setRlvaEnabled(true)
        val _ = app.host.session.rlva.processCommand(controllerId, "Collar", "@viewscript=n")
        syncRlvaRestrictions(app.host.session)

        val scriptItem = InventoryItem(
            id = UUID.fromString("88888888-8888-4888-8888-888888888881"),
            parentId = rootId,
            name = "Blocked.lsl",
            assetType = InventoryActionLogic.ASSET_SCRIPT,
            invType = InventoryActionLogic.ASSET_SCRIPT,
            description = "",
            assetId = UUID.fromString("88888888-8888-4888-8888-888888888882"),
        )
        val expectedNotice = app.getString(R.string.core_notice_rlva_viewscript_restricted)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LslScriptEditorDialog(
                    host = app.host,
                    inventoryItem = scriptItem,
                    onDismiss = {},
                    readOnly = false,
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("lsl_status_banner").assertIsDisplayed()
        val _ = composeRule.onAllNodesWithText(expectedNotice, substring = true).onFirst().assertIsDisplayed()
    }

    @Test
    fun rlvaAuditSheetDisplaysViewNoteAndViewScriptGuardChips() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setRlvaEnabled(true)
        val _ = app.host.session.rlva.processCommand(controllerId, "Collar", "@viewnote=n,viewscript=n")
        syncRlvaRestrictions(app.host.session)

        val noteFlag = app.getString(R.string.social_rlva_flag_viewnote_locked)
        val scriptFlag = app.getString(R.string.social_rlva_flag_viewscript_locked)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RlvaAuditSheet(
                    host = app.host,
                    onClose = {},
                    embeddedInSheet = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        composeRule.waitForIdle()

        val summary = composeRule.onNodeWithTag("rlva_active_guards_summary").assertIsDisplayed()
        val _ = summary.assertTextContains(noteFlag, substring = true)
        val _ = summary.assertTextContains(scriptFlag, substring = true)
        val _ = composeRule.onNodeWithText("(@viewnote=n)", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("(@viewscript=n)", substring = true).assertIsDisplayed()
    }
}

package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.WireReader
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.inventoryLayoutMode
import app.linkpoint.viewer.data.rlvaEnabled
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetSocketAddress
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class RestoreToLastPositionComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val lostAndFoundId = UUID.fromString("00000000-0000-4000-8000-000000000016")
    private val trashId = UUID.fromString("00000000-0000-4000-8000-000000000014")

    private val gazeboItem = InventoryItem(
        id = UUID.fromString("50000000-0000-4000-8000-000000000001"),
        parentId = lostAndFoundId,
        name = "Skybridge Courtyard Gazebo",
        assetType = InventoryActionLogic.ASSET_OBJECT,
        invType = 6,
        description = "",
        assetId = UUID.fromString("60000000-0000-4000-8000-000000000001"),
        ownerMask = InventoryItem.PERM_COPY or InventoryItem.PERM_MODIFY or InventoryItem.PERM_TRANSFER,
    )
    private val patioItem = InventoryItem(
        id = UUID.fromString("50000000-0000-4000-8000-000000000002"),
        parentId = lostAndFoundId,
        name = "Coalesced Patio Set",
        assetType = InventoryActionLogic.ASSET_OBJECT,
        invType = 6,
        description = "",
        assetId = UUID.fromString("60000000-0000-4000-8000-000000000002"),
        ownerMask = InventoryItem.PERM_COPY or InventoryItem.PERM_MODIFY or InventoryItem.PERM_TRANSFER,
    )
    private val noCopyFountainItem = InventoryItem(
        id = UUID.fromString("50000000-0000-4000-8000-000000000003"),
        parentId = lostAndFoundId,
        name = "Artisan Sculpted Fountain",
        assetType = InventoryActionLogic.ASSET_OBJECT,
        invType = 6,
        description = "",
        assetId = UUID.fromString("60000000-0000-4000-8000-000000000003"),
        ownerMask = InventoryItem.PERM_MODIFY or InventoryItem.PERM_TRANSFER,
    )

    private fun lostAndFoundState(): InventoryState = InventoryState(
        rootId = rootId,
        folders = linkedMapOf(
            rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
            lostAndFoundId to InventoryFolder(lostAndFoundId, rootId, "Lost And Found", 16, 1),
            trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1),
        ),
        items = linkedMapOf(
            lostAndFoundId to listOf(gazeboItem, patioItem, noCopyFountainItem),
        ),
        loaded = setOf(rootId, lostAndFoundId, trashId),
    )

    @Suppress("UNCHECKED_CAST")
    private fun setSessionInventory(session: ViewerSession, state: InventoryState) {
        val field = ViewerSession::class.java.getDeclaredField("_inventory")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<InventoryState>).value = state
    }

    @Test
    @Suppress("UNCHECKED_CAST")
    fun actionBottomSheetShowsRestoreToLastPositionRowWith48dpTouchTarget() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val session = host.session
        val stateField = ViewerSession::class.java.getDeclaredField("_state").apply { isAccessible = true }
        val state = stateField.get(session) as MutableStateFlow<ConnectionState>
        val oldState = state.value
        val oldInventory = session.inventory.value
        try {
            state.value = ConnectionState.CONNECTED
            session.setActiveGrid(Grid.AGNI)
            val inv = lostAndFoundState()
            setSessionInventory(session, inv)

            var restoredItem: InventoryItem? = null
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    InventoryActionBottomSheet(
                        target = InventoryTarget.Item(gazeboItem),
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
                        onRestoreToLastPosition = { restoredItem = it },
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

            composeRule.onNodeWithTag("inventory_sheet_rez_item").assertIsDisplayed()
            composeRule.onNodeWithTag("inventory_sheet_restore_to_last_position")
                .assertIsDisplayed()
                .assertIsEnabled()
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            assertTrue("Expected onRestoreToLastPosition callback to fire", restoredItem == gazeboItem)
        } finally {
            state.value = oldState
            setSessionInventory(session, oldInventory)
        }
    }

    @Test
    @Suppress("UNCHECKED_CAST")
    fun inventoryScreenRezActionEnqueuesPacketForSelectedObject() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val session = host.session
        val oldInventory = session.inventory.value
        val stateField = ViewerSession::class.java.getDeclaredField("_state").apply { isAccessible = true }
        val state = stateField.get(session) as MutableStateFlow<ConnectionState>
        val oldState = state.value
        val circuitField = ViewerSession::class.java.getDeclaredField("circuit").apply { isAccessible = true }
        val oldCircuit = circuitField.get(session)
        val agentField = ViewerSession::class.java.getDeclaredField("agentIdBacking").apply { isAccessible = true }
        val sessionField = ViewerSession::class.java.getDeclaredField("sessionIdBacking").apply { isAccessible = true }
        val oldAgent = agentField.get(session)
        val oldSession = sessionField.get(session)
        val agentId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val circuit = Circuit(scope = scope, remote = InetSocketAddress("127.0.0.1", 9000), endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
        val queue = Circuit::class.java.getDeclaredField("sendQueue").apply { isAccessible = true }.get(circuit) as Channel<Any>
        val oldRlvaEnabled = host.rlvaEnabled.value

        fun drainRezBodies(): List<ByteArray> {
            val results = mutableListOf<ByteArray>()
            while (true) {
                val item = queue.tryReceive().getOrNull() ?: break
                when (item.javaClass.simpleName) {
                    "Packet" -> {
                        val bytes = item.javaClass.getDeclaredField("bytes").apply { isAccessible = true }.get(item) as ByteArray
                        val packet = PacketCodec.decode(bytes, bytes.size)
                        if (packet.messageId == Msg.RezObject) results += packet.body
                    }

                    "FlushBarrier" -> {
                        val ack = item.javaClass.getDeclaredField("ack").apply { isAccessible = true }.get(item) as CompletableDeferred<Unit>
                        val _ = ack.complete(Unit)
                    }
                }
            }
            return results
        }

        try {
            agentField.set(session, agentId)
            sessionField.set(session, sessionId)
            circuitField.set(session, circuit)
            state.value = ConnectionState.CONNECTED
            host.setRlvaEnabled(false)
            host.session.setActiveGrid(Grid.AGNI)
            host.prefs.inventoryLayoutMode = InventoryLayoutMode.LIST.prefValue
            setSessionInventory(session, lostAndFoundState())
            host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    InventoryScreen(host = host)
                }
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithText("Lost And Found").performClick()
            composeRule.waitForIdle()
            val actions = AccessibleControlsDefaults.formatEntityActionLabel("Item actions", gazeboItem.name)
            composeRule.onNodeWithContentDescription(actions).performClick()
            composeRule.waitForIdle()
            assertTrue(drainRezBodies().isEmpty())

            composeRule.onNodeWithTag("inventory_sheet_rez_item")
                .assertIsDisplayed()
                .assertIsEnabled()
                .performClick()
            composeRule.waitForIdle()

            val packet = drainRezBodies().single()
            val reader = WireReader(packet)
            assertEquals(agentId, reader.uuid())
            assertEquals(sessionId, reader.uuid())
            reader.uuid() // AgentData.GroupID
            reader.uuid() // FromTaskID
            reader.u8()
            reader.vec3()
            reader.vec3()
            reader.uuid() // RayTargetID
            repeat(3) { reader.u8() }
            repeat(4) { reader.u32() }
            assertEquals(gazeboItem.id, reader.uuid())
            assertEquals(lostAndFoundId, reader.uuid())
        } finally {
            state.value = oldState
            circuitField.set(session, oldCircuit)
            agentField.set(session, oldAgent)
            sessionField.set(session, oldSession)
            setSessionInventory(session, oldInventory)
            host.setRlvaEnabled(oldRlvaEnabled)
            circuit.close()
            scope.cancel()
        }
    }

    @Test
    fun bulkActionBarShowsRestoreToWorldAndSecondLifeNoCopyDialogOpensForMixedSelection() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.session.setActiveGrid(Grid.AGNI)
        host.prefs.inventoryLayoutMode = InventoryLayoutMode.LIST.prefValue
        setSessionInventory(host.session, lostAndFoundState())
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        // Navigate into Lost And Found
        composeRule.onNodeWithText("Lost And Found").performClick()
        composeRule.waitForIdle()

        // Enter multi-select via overflow menu and select all 3 objects (2 copyable + 1 no-copy)
        composeRule.onNodeWithTag("inventory_folder_actions_menu").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_multi_select_toggle").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Skybridge Courtyard Gazebo").performClick()
        composeRule.onNodeWithText("Coalesced Patio Set").performClick()
        composeRule.onNodeWithText("Artisan Sculpted Fountain").performClick()
        composeRule.waitForIdle()

        // Bulk bar shows Restore to World with >= 48dp height
        composeRule.onNodeWithTag("inventory_bulk_action_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_bulk_restore_to_world")
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        // Second Life no-copy safety guard dialog opens with affected item and both recovery actions
        composeRule.onNodeWithTag("inventory_no_copy_restore_dialog").assertIsDisplayed()
        composeRule.onNodeWithText("No-copy item protected on Second Life").assertIsDisplayed()
        composeRule.onAllNodesWithText("Artisan Sculpted Fountain", substring = true)
            .onFirst()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_no_copy_restore_rez_instead")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("inventory_no_copy_restore_copyable_only")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithText("Restore 2 Copyable Items").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_no_copy_restore_cancel")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_no_copy_restore_dialog").assertDoesNotExist()
    }
}

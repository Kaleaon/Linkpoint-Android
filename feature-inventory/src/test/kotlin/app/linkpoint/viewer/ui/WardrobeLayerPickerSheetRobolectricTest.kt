package app.linkpoint.viewer.ui

import app.linkpoint.viewer.uicomponents.R as UiComponentsR
import android.app.Application
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.AttachmentOccupancySnapshot
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.previewAttachConflict
import app.linkpoint.core.tools.RlvaRestriction
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException
import java.util.UUID

/**
 * Behavioral Robolectric Compose tests verifying that [WardrobeLayerPickerSheet] batches all
 * unloaded standard wardrobe folders into a single folder-fetch call and surfaces status/error
 * feedback cleanly.
 */
@RunWith(RobolectricTestRunner::class)
class WardrobeLayerPickerSheetRobolectricTest {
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
        val flow = runCatching {
            ViewerSession::class.java.getDeclaredField("_inventory").apply { isAccessible = true }.get(host.session)
        }.getOrElse {
            val invState = ViewerSession::class.java.getDeclaredField("inventoryState").apply { isAccessible = true }.get(host.session)
            invState.javaClass.getDeclaredField("_inventory").apply { isAccessible = true }.get(invState)
        } as MutableStateFlow<InventoryState>
        flow.value = state
    }

    private fun buildUnloadedWardrobeInventory(): Pair<InventoryState, List<UUID>> {
        val rootId = UUID.randomUUID()
        val clothingId = UUID.randomUUID()
        val bodyPartsId = UUID.randomUUID()
        val myOutfitsId = UUID.randomUUID()
        val objectsId = UUID.randomUUID()
        val currentOutfitId = UUID.randomUUID()
        val outfitsExtraId = UUID.randomUUID()
        val receivedItemsId = UUID.randomUUID()
        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                clothingId to InventoryFolder(clothingId, rootId, "Clothing", 5, 1),
                bodyPartsId to InventoryFolder(bodyPartsId, rootId, "Body Parts", 13, 1),
                myOutfitsId to InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
                objectsId to InventoryFolder(objectsId, rootId, "Objects", 6, 1),
                currentOutfitId to InventoryFolder(currentOutfitId, rootId, "Current Outfit", 46, 1),
                outfitsExtraId to InventoryFolder(outfitsExtraId, rootId, "Marketplace Listings", 50, 1),
                receivedItemsId to InventoryFolder(receivedItemsId, rootId, "Received Items", -1, 1),
            ),
            items = emptyMap(),
            loaded = setOf(rootId),
        )
        return inv to BomLayerManagerLogic.unloadedWardrobeFolderIds(inv)
    }

    @Test
    fun fetchButtonBatchesAllUnloadedWardrobeFoldersIntoSingleCall() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("wardrobe_batch_fetch_success_test")
        val (inv, expectedFolders) = buildUnloadedWardrobeInventory()
        assertEquals(7, expectedFolders.size)
        setInventory(host, inv)

        val fetchedBatches = mutableListOf<List<UUID>>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                WardrobeLayerPickerSheet(
                    host = host,
                    initialSlot = null,
                    initialCategory = LayerManagerCategory.ALL,
                    wornWearableIds = emptySet(),
                    attachedIds = emptySet(),
                    onWearItem = { _, _ -> },
                    onDismiss = {},
                    filterDispatcher = Dispatchers.Unconfined,
                    onFetchFolders = { folderIds ->
                        fetchedBatches += folderIds
                    },
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("bom_fetch_wardrobe_folders", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        val _ = composeRule.onNodeWithTag("bom_fetch_wardrobe_folders").performClick()

        val syncedLabel = app.getString(UiComponentsR.string.bom_wardrobe_status_synced_folders)
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            fetchedBatches.isNotEmpty() &&
                composeRule.onAllNodesWithText(syncedLabel).fetchSemanticsNodes().isNotEmpty()
        }

        assertEquals("Expected one batched call instead of 7 serial calls", 1, fetchedBatches.size)
        assertEquals(expectedFolders, fetchedBatches.single())
        val _ = composeRule.onNodeWithText(syncedLabel).assertIsDisplayed()
    }

    @Test
    fun fetchButtonSurfacesErrorMessageWhenBatchedFetchFails() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("wardrobe_batch_fetch_error_test")
        val (inv, expectedFolders) = buildUnloadedWardrobeInventory()
        setInventory(host, inv)

        val fetchedBatches = mutableListOf<List<UUID>>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                WardrobeLayerPickerSheet(
                    host = host,
                    initialSlot = null,
                    initialCategory = LayerManagerCategory.ALL,
                    wornWearableIds = emptySet(),
                    attachedIds = emptySet(),
                    onWearItem = { _, _ -> },
                    onDismiss = {},
                    filterDispatcher = Dispatchers.Unconfined,
                    onFetchFolders = { folderIds ->
                        fetchedBatches += folderIds
                        throw IOException("Simulated wardrobe batch failure")
                    },
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("bom_fetch_wardrobe_folders", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        val _ = composeRule.onNodeWithTag("bom_fetch_wardrobe_folders").performClick()

        val expectedError = app.getString(UiComponentsR.string.bom_wardrobe_error_load_folder)
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            fetchedBatches.isNotEmpty() &&
                composeRule.onAllNodesWithText(expectedError).fetchSemanticsNodes().isNotEmpty()
        }

        assertEquals(1, fetchedBatches.size)
        assertEquals(expectedFolders, fetchedBatches.single())
        val _ = composeRule.onNodeWithText(expectedError).assertIsDisplayed()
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
        val controllerId = UUID.fromString("dddd0000-0000-4000-8000-000000000002")
        val _ = host.session.rlva.processCommand(controllerId, "Collar", command)
        val field = ViewerSession::class.java.getDeclaredField("_rlvaRestrictions").apply {
            isAccessible = true
        }
        val flow = field.get(host.session) as MutableStateFlow<List<RlvaRestriction>>
        flow.value = host.session.rlva.activeRestrictions()
    }

    @Suppress("UNCHECKED_CAST")
    private fun setWornAttachmentIds(session: ViewerSession, ids: Set<UUID>) {
        val reconcilerField = ViewerSession::class.java.getDeclaredField("attachmentStateReconciler").apply {
            isAccessible = true
        }
        val reconciler = reconcilerField.get(session)
        val attachedField = reconciler.javaClass.getDeclaredField("attachedItemIds").apply { isAccessible = true }
        val attached = attachedField.get(reconciler) as MutableSet<UUID>
        attached.clear()
        val _ = attached.addAll(ids)
        val idsField = reconciler.javaClass.getDeclaredField("_wornAttachmentIds").apply { isAccessible = true }
        (idsField.get(reconciler) as MutableStateFlow<Set<UUID>>).value = ids
    }

    private fun meshItem(
        id: UUID,
        parentId: UUID,
        name: String,
    ): InventoryItem = InventoryItem(
        id = id,
        parentId = parentId,
        name = name,
        assetType = 6,
        invType = 6,
        description = "",
        assetId = UUID.randomUUID(),
    )

    @Test
    fun rlvaBlockedMeshRowsDisableAttachButtonWithInlineLockReasonAndKeepWornActive() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("wardrobe_rlva_mesh_lock_test")
        try {
            val rootId = UUID.randomUUID()
            val objectsId = UUID.randomUUID()
            val cofId = UUID.randomUUID()
            val blockedMesh = meshItem(
                id = UUID.fromString("11111111-1111-4111-8111-111111111101"),
                parentId = objectsId,
                name = "Locked Cyber Visor",
            )
            val wornMesh = meshItem(
                id = UUID.fromString("11111111-1111-4111-8111-111111111102"),
                parentId = objectsId,
                name = "Worn Mesh Jacket",
            )
            val inv = InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                    objectsId to InventoryFolder(objectsId, rootId, "Objects", 6, 1),
                    cofId to InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
                ),
                items = mapOf(
                    objectsId to listOf(blockedMesh, wornMesh),
                ),
                loaded = setOf(rootId, objectsId, cofId),
            )
            setInventory(host, inv)
            setWornAttachmentIds(host.session, setOf(wornMesh.id))
            host.setRlvaEnabled(true)
            applyRlvaCommand(host, "@addattach=n")

            val expectedBlockReason = host.session.queryRlvaAttachInventoryItemBlockReason(
                item = blockedMesh,
                attachmentPt = 0,
                add = true,
            )?.formatLocalized(app)
            assertNotNull("Expected @addattach=n to produce an RLVa block reason", expectedBlockReason)

            val wornClicks = mutableListOf<UUID>()
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.byKey("ink")) {
                    WardrobeLayerPickerSheet(
                        host = host,
                        initialSlot = null,
                        initialCategory = LayerManagerCategory.ATTACHMENTS,
                        wornWearableIds = emptySet(),
                        attachedIds = setOf(wornMesh.id),
                        onWearItem = { item, _ -> wornClicks += item.id },
                        onDismiss = {},
                        filterDispatcher = Dispatchers.Unconfined,
                    )
                }
            }

            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("bom_pick_wear_${blockedMesh.id}", useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty()
            }

            val _ = composeRule.onNodeWithTag("bom_pick_wear_${blockedMesh.id}")
                .assertIsDisplayed()
                .assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("bom_pick_lock_reason_${blockedMesh.id}")
                .assertIsDisplayed()
                .assertTextEquals(expectedBlockReason!!)

            val _ = composeRule.onNodeWithTag("bom_pick_wear_${wornMesh.id}")
                .assertIsDisplayed()
                .assertIsNotEnabled()
            assertTrue(
                "Already-worn mesh row must not show redundant RLVa lock reason",
                composeRule.onAllNodesWithTag("bom_pick_lock_reason_${wornMesh.id}", useUnmergedTree = true)
                    .fetchSemanticsNodes().isEmpty(),
            )
            assertTrue(wornClicks.isEmpty())
        } finally {
            host.close()
        }
    }

    @Test
    fun bomLayerManagerTabOverCapMeshAttachDismissesPickerAndOpensConflictResolver() {
        val host = createHost("bom_over_cap_mesh_conflict_test")
        try {
            val rootId = UUID.randomUUID()
            val objectsId = UUID.randomUUID()
            val cofId = UUID.randomUUID()
            val wornMeshes = List(AttachmentOccupancySnapshot.MAX_ATTACHMENTS) { index ->
                meshItem(
                    id = UUID(0x22222222_0000_4000L, index.toLong() + 1L),
                    parentId = objectsId,
                    name = "Worn Mesh %02d".format(index + 1),
                )
            }
            val candidateMesh = meshItem(
                id = UUID.fromString("33333333-3333-4333-8333-333333333339"),
                parentId = objectsId,
                name = "39th Mesh Crown",
            )
            val inv = InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                    objectsId to InventoryFolder(objectsId, rootId, "Objects", 6, 1),
                    cofId to InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
                ),
                items = mapOf(
                    objectsId to (wornMeshes + candidateMesh),
                ),
                loaded = setOf(rootId, objectsId, cofId),
            )
            setInventory(host, inv)
            setWornAttachmentIds(host.session, wornMeshes.map { it.id }.toSet())
            setConnectionState(host, ConnectionState.CONNECTED)

            val preview = host.session.previewAttachConflict(candidateMesh, attachmentPt = 0, add = true)
            assertTrue("Expected over-cap attach preview to require resolution", preview.requiresResolution)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.byKey("ink")) {
                    BomLayerManagerTab(host = host)
                }
            }

            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("bom_open_wardrobe_button", useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty()
            }
            val _ = composeRule.onNodeWithTag("bom_open_wardrobe_button").performClick()

            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("bom_wardrobe_search", useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("bom_wardrobe_search")
                .performTextInput("39th Mesh Crown")

            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("bom_pick_wear_${candidateMesh.id}", useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty()
            }
            val _ = composeRule.onNodeWithTag("bom_pick_wear_${candidateMesh.id}").performClick()

            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("bom_wardrobe_picker_sheet", useUnmergedTree = true)
                    .fetchSemanticsNodes().isEmpty() &&
                    composeRule.onAllNodesWithTag("attachment_conflict_resolver_sheet", useUnmergedTree = true)
                        .fetchSemanticsNodes().isNotEmpty()
            }

            val _ = composeRule.onNodeWithTag("attachment_conflict_resolver_sheet").assertIsDisplayed()
            assertTrue(
                "Wardrobe picker sheet must be dismissed when conflict resolver opens",
                composeRule.onAllNodesWithTag("bom_wardrobe_picker_sheet", useUnmergedTree = true)
                    .fetchSemanticsNodes().isEmpty(),
            )
        } finally {
            host.close()
        }
    }
}

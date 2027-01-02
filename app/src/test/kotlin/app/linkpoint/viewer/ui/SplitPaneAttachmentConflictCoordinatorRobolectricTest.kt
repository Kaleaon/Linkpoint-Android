package app.linkpoint.viewer.ui

import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.AttachmentOccupancySnapshot
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.tools.RlvaRestriction
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocaleFormatters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetSocketAddress
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1024dp-h768dp-land")
class SplitPaneAttachmentConflictCoordinatorRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000008001")
    private val cofId = UUID.fromString("00000000-0000-4000-8000-000000008002")
    private val objectsFolderId = UUID.fromString("00000000-0000-4000-8000-000000008003")
    private val clothingFolderId = UUID.fromString("00000000-0000-4000-8000-000000008004")
    private val firestormId = UUID.fromString("00000000-0000-4000-8000-000000008005")
    private val wearableFavsId = UUID.fromString("00000000-0000-4000-8000-000000008006")
    private val trashFolderId = UUID.fromString("00000000-0000-4000-8000-000000008007")

    private val candidateAttachmentId = UUID.fromString("00000000-0000-4000-8000-000000008101")
    private val candidateFavLinkId = UUID.fromString("00000000-0000-4000-8000-000000008102")
    private val wornShirtId = UUID.fromString("00000000-0000-4000-8000-000000008103")
    private val newShirtId = UUID.fromString("00000000-0000-4000-8000-000000008104")
    private val secondShirtId = UUID.fromString("00000000-0000-4000-8000-000000008105")
    private val wornShapeId = UUID.fromString("00000000-0000-4000-8000-000000008106")
    private val wornAttachmentId = UUID.fromString("00000000-0000-4000-8000-000000008107")
    private val trashedAttachmentId = UUID.fromString("00000000-0000-4000-8000-000000008108")

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    private fun setSessionField(session: ViewerSession, fieldName: String, value: Any?) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        field.set(session, value)
    }

    @Suppress("UNCHECKED_CAST")
    private fun setWornWearables(
        session: ViewerSession,
        wearables: Map<WearableType, List<WornWearable>>,
        synced: Boolean = true,
    ) {
        val storeField = ViewerSession::class.java.getDeclaredField("wornWearablesStore").apply {
            isAccessible = true
        }
        val store = storeField.get(session)
        val field = store.javaClass.getDeclaredField("_wornWearables").apply {
            isAccessible = true
        }
        (field.get(store) as MutableStateFlow<Map<WearableType, List<WornWearable>>>).value = wearables
        val syncedField = store.javaClass.getDeclaredField("wearablesSyncedFromServer").apply {
            isAccessible = true
        }
        syncedField.setBoolean(store, synced)
        val syncedFlowField = store.javaClass.getDeclaredField("_wearablesSynced").apply {
            isAccessible = true
        }
        (syncedFlowField.get(store) as MutableStateFlow<Boolean>).value = synced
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
        attached.addAll(ids)
        val idsField = reconciler.javaClass.getDeclaredField("_wornAttachmentIds").apply { isAccessible = true }
        (idsField.get(reconciler) as MutableStateFlow<Set<UUID>>).value = ids
    }

    @Suppress("UNCHECKED_CAST")
    private fun applyRlvaCommand(host: ViewerHost, command: String) {
        val controllerId = UUID.fromString("cccc0000-0000-4000-8000-000000000009")
        val _ = host.session.rlva.processCommand(controllerId, "Collar", command)
        val field = ViewerSession::class.java.getDeclaredField("_rlvaRestrictions").apply {
            isAccessible = true
        }
        val flow = field.get(host.session) as MutableStateFlow<List<RlvaRestriction>>
        flow.value = host.session.rlva.activeRestrictions()
    }

    private fun attachTestCircuit(session: ViewerSession): Pair<CoroutineScope, Circuit> {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val circuit = Circuit(
            scope = scope,
            remote = InetSocketAddress("127.0.0.1", 9000),
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        setSessionField(session, "agentIdBacking", UUID.randomUUID())
        setSessionField(session, "sessionIdBacking", UUID.randomUUID())
        setSessionField(session, "circuit", circuit)
        setSessionFlow(session, "_state", ConnectionState.CONNECTED)
        return scope to circuit
    }

    private fun detachTestCircuit(session: ViewerSession, scope: CoroutineScope, circuit: Circuit) {
        setSessionFlow(session, "_state", ConnectionState.DISCONNECTED)
        setSessionField(session, "circuit", null)
        circuit.close()
        scope.cancel()
    }

    private fun buildFixture(
        wornAttachmentCount: Int = 0,
    ): Pair<InventoryState, List<InventoryItem>> {
        val candidateAttachment = InventoryItem(
            id = candidateAttachmentId,
            parentId = objectsFolderId,
            name = "Plasma Visor",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
            description = "Attachable HUD",
            assetId = UUID.fromString("00000000-0000-4000-8000-000000008201"),
        )
        val candidateFavLink = InventoryItem(
            id = candidateFavLinkId,
            parentId = wearableFavsId,
            name = "Plasma Visor",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 6,
            description = "",
            assetId = candidateAttachmentId,
        )
        val wornShirt = InventoryItem(
            id = wornShirtId,
            parentId = clothingFolderId,
            name = "Base Tee",
            assetType = InventoryActionLogic.ASSET_CLOTHING,
            invType = 18,
            description = "",
            assetId = UUID.fromString("00000000-0000-4000-8000-000000008202"),
            flags = WearableType.SHIRT.code,
        )
        val newShirt = InventoryItem(
            id = newShirtId,
            parentId = clothingFolderId,
            name = "Field Shirt",
            assetType = InventoryActionLogic.ASSET_CLOTHING,
            invType = 18,
            description = "",
            assetId = UUID.fromString("00000000-0000-4000-8000-000000008203"),
            flags = WearableType.SHIRT.code,
        )
        val secondShirt = InventoryItem(
            id = secondShirtId,
            parentId = clothingFolderId,
            name = "Overshirt Layer",
            assetType = InventoryActionLogic.ASSET_CLOTHING,
            invType = 18,
            description = "",
            assetId = UUID.fromString("00000000-0000-4000-8000-000000008204"),
            flags = WearableType.SHIRT.code,
        )
        val wornShape = InventoryItem(
            id = wornShapeId,
            parentId = clothingFolderId,
            name = "Default Shape",
            assetType = InventoryActionLogic.ASSET_BODY_PART,
            invType = 18,
            description = "",
            assetId = UUID.fromString("00000000-0000-4000-8000-000000008205"),
            flags = WearableType.SHAPE.code,
        )
        val trashedAttachment = InventoryItem(
            id = trashedAttachmentId,
            parentId = trashFolderId,
            name = "Trashed Bracelet",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
            description = "",
            assetId = UUID.fromString("00000000-0000-4000-8000-000000008206"),
        )

        val wornAttachments = buildList {
            for (index in 0 until wornAttachmentCount) {
                val id = if (index == 0) {
                    wornAttachmentId
                } else {
                    UUID.fromString("00000000-0000-4000-8000-%012x".format(0x9000 + index))
                }
                add(
                    InventoryItem(
                        id = id,
                        parentId = objectsFolderId,
                        name = if (index == 0) "Wrist Communicator" else "Worn Attachment $index",
                        assetType = InventoryActionLogic.ASSET_OBJECT,
                        invType = 6,
                        description = "",
                        assetId = UUID.fromString("00000000-0000-4000-8000-%012x".format(0x9500 + index)),
                    ),
                )
            }
        }
        val cofLinks = wornAttachments.mapIndexed { index, worn ->
            InventoryItem(
                id = UUID.fromString("00000000-0000-4000-8000-%012x".format(0x9800 + index)),
                parentId = cofId,
                name = worn.name,
                assetType = InventoryActionLogic.ASSET_LINK,
                invType = 6,
                description = "",
                assetId = worn.id,
            )
        }

        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
                cofId to InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
                objectsFolderId to InventoryFolder(objectsFolderId, rootId, "Objects", 6, 1),
                clothingFolderId to InventoryFolder(clothingFolderId, rootId, "Clothing", 5, 1),
                firestormId to InventoryFolder(firestormId, rootId, "#Firestorm", -1, 1),
                wearableFavsId to InventoryFolder(wearableFavsId, firestormId, "#Wearable Favorites", -1, 1),
                trashFolderId to InventoryFolder(trashFolderId, rootId, "Trash", 14, 1),
            ),
            items = mapOf(
                objectsFolderId to (listOf(candidateAttachment) + wornAttachments),
                clothingFolderId to listOf(wornShirt, newShirt, secondShirt, wornShape),
                wearableFavsId to listOf(candidateFavLink),
                trashFolderId to listOf(trashedAttachment),
                cofId to cofLinks,
            ),
            loaded = setOf(rootId, cofId, objectsFolderId, clothingFolderId, firestormId, wearableFavsId, trashFolderId),
        )
        return inv to wornAttachments
    }

    @Test
    fun outfitsFavoritesDetailAttachOpensConflictResolverSheetAtAttachmentCap() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val (circuitScope, circuit) = attachTestCircuit(app.host.session)
        val (inv, wornAttachments) = buildFixture(wornAttachmentCount = AttachmentOccupancySnapshot.MAX_ATTACHMENTS)
        val selectionState = NonWorldSplitSelectionState()

        try {
            setSessionFlow(app.host.session, "_inventory", inv)
            setWornAttachmentIds(app.host.session, wornAttachments.map { it.id }.toSet())

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NonWorldSplitHost(
                        host = app.host,
                        destination = NavDestination.OUTFITS,
                        splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                        posture = WindowPostureState.FLAT,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 1024f,
                        containerHeightPx = 768f,
                        paneMode = PersistentSidePaneMode.BOTH,
                        onCyclePaneMode = {},
                        onSelectPaneMode = {},
                        sidePaneVisible = true,
                        selectionState = selectionState,
                    ) {
                        Text("Outfits Primary")
                    }
                }
            }

            composeRule.runOnUiThread {
                selectionState.selectFavoriteWearable(
                    linkItemId = candidateFavLinkId,
                    targetItemId = candidateAttachmentId,
                )
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("detail_favorite_action_attach").assertIsDisplayed().performClick()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("attachment_conflict_resolver_sheet").assertIsDisplayed()
        } finally {
            setWornAttachmentIds(app.host.session, emptySet())
            setSessionFlow(app.host.session, "_inventory", InventoryState())
            detachTestCircuit(app.host.session, circuitScope, circuit)
        }
    }

    @Test
    fun inventoryDetailWearReplacesAndAddStacksClothingWhileTakeOffProtectsMandatoryBodyParts() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val (circuitScope, circuit) = attachTestCircuit(app.host.session)
        val (inv, _) = buildFixture(wornAttachmentCount = 0)
        val selectionState = NonWorldSplitSelectionState()
        val wornShirt = inv.findItem(wornShirtId)!!
        val newShirt = inv.findItem(newShirtId)!!
        val secondShirt = inv.findItem(secondShirtId)!!
        val wornShape = inv.findItem(wornShapeId)!!

        try {
            setSessionFlow(app.host.session, "_inventory", inv)
            setWornAttachmentIds(app.host.session, emptySet())
            setWornWearables(
                app.host.session,
                mapOf(
                    WearableType.SHIRT to listOf(
                        WornWearable(
                            wearableType = WearableType.SHIRT,
                            itemId = wornShirt.id,
                            assetId = wornShirt.assetId!!,
                            name = wornShirt.name,
                        ),
                    ),
                    WearableType.SHAPE to listOf(
                        WornWearable(
                            wearableType = WearableType.SHAPE,
                            itemId = wornShape.id,
                            assetId = wornShape.assetId!!,
                            name = wornShape.name,
                        ),
                    ),
                ),
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NonWorldSplitHost(
                        host = app.host,
                        destination = NavDestination.INVENTORY,
                        splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                        posture = WindowPostureState.FLAT,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 1024f,
                        containerHeightPx = 768f,
                        paneMode = PersistentSidePaneMode.BOTH,
                        onCyclePaneMode = {},
                        onSelectPaneMode = {},
                        sidePaneVisible = true,
                        selectionState = selectionState,
                    ) {
                        Text("Inventory Primary")
                    }
                }
            }

            // Wear on stackable clothing replaces existing shirt layer (replace = true)
            composeRule.runOnUiThread { selectionState.selectInventoryItem(newShirt) }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_inventory_action_wear").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            val afterWear = app.host.session.wornWearables.value[WearableType.SHIRT].orEmpty()
            assertEquals(listOf(newShirt.id), afterWear.map { it.itemId })
            val _ = composeRule.onNodeWithTag("detail_inspector_status_banner").assertIsDisplayed()

            // Add on stackable clothing stacks on top of existing shirt layer (replace = false)
            composeRule.runOnUiThread { selectionState.selectInventoryItem(secondShirt) }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_inventory_action_add").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            val afterAdd = app.host.session.wornWearables.value[WearableType.SHIRT].orEmpty()
            assertEquals(listOf(newShirt.id, secondShirt.id), afterAdd.map { it.itemId })

            // Take Off on worn non-mandatory wearable is enabled and removes it
            val _ = composeRule.onNodeWithTag("detail_inventory_action_take_off")
                .assertIsDisplayed()
                .assertIsEnabled()
                .performClick()
            composeRule.waitForIdle()
            val afterTakeOff = app.host.session.wornWearables.value[WearableType.SHIRT].orEmpty()
            assertEquals(listOf(newShirt.id), afterTakeOff.map { it.itemId })
            val _ = composeRule.onNodeWithTag("detail_inspector_status_banner")
                .assertIsDisplayed()
                .assertTextContains(app.getString(R.string.outfits_item_took_off, secondShirt.name), substring = true)

            // Mandatory body part (Shape) omits Add and disables Take Off
            composeRule.runOnUiThread { selectionState.selectInventoryItem(wornShape) }
            composeRule.waitForIdle()
            assertEquals(0, composeRule.onAllNodesWithTag("detail_inventory_action_add").fetchSemanticsNodes().size)
            val _ = composeRule.onNodeWithTag("detail_inventory_action_take_off")
                .assertIsDisplayed()
                .assertIsNotEnabled()
        } finally {
            setWornWearables(app.host.session, emptyMap(), synced = false)
            setSessionFlow(app.host.session, "_inventory", InventoryState())
            detachTestCircuit(app.host.session, circuitScope, circuit)
        }
    }

    @Test
    fun inventoryDetailOpensConflictSheetAndPickerDismissesOnDestinationAndRlvaLockAndDetachesWornAttachment() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val (circuitScope, circuit) = attachTestCircuit(app.host.session)
        val (inv, wornAttachments) = buildFixture(wornAttachmentCount = AttachmentOccupancySnapshot.MAX_ATTACHMENTS)
        val selectionState = NonWorldSplitSelectionState()
        val candidateAttachment = inv.findItem(candidateAttachmentId)!!
        val wornAttachment = inv.findItem(wornAttachmentId)!!
        val trashedAttachment = inv.findItem(trashedAttachmentId)!!
        var activeDestination by mutableStateOf(NavDestination.INVENTORY)

        try {
            setSessionFlow(app.host.session, "_inventory", inv)
            setWornAttachmentIds(app.host.session, wornAttachments.map { it.id }.toSet())
            app.host.setRlvaEnabled(true)
            app.host.session.clearRlvaRestrictions()

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NonWorldSplitHost(
                        host = app.host,
                        destination = activeDestination,
                        splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                        posture = WindowPostureState.FLAT,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 1024f,
                        containerHeightPx = 768f,
                        paneMode = PersistentSidePaneMode.BOTH,
                        onCyclePaneMode = {},
                        onSelectPaneMode = {},
                        sidePaneVisible = true,
                        selectionState = selectionState,
                    ) {
                        Text("Primary")
                    }
                }
            }

            // At 38 attachments, Add on an unseen attachable item opens AttachmentConflictResolverSheet in cap mode
            composeRule.runOnUiThread { selectionState.selectInventoryItem(candidateAttachment) }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_inventory_action_add").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("attachment_conflict_resolver_sheet").assertIsDisplayed()

            // Switching split destination dismisses the pending conflict sheet
            composeRule.runOnUiThread { activeDestination = NavDestination.OUTFITS }
            composeRule.waitForIdle()
            assertEquals(0, composeRule.onAllNodesWithTag("attachment_conflict_resolver_sheet").fetchSemanticsNodes().size)

            // Returning to Inventory does not resurrect the dismissed conflict sheet; Attach To opens picker
            composeRule.runOnUiThread { activeDestination = NavDestination.INVENTORY }
            composeRule.waitForIdle()
            assertEquals(0, composeRule.onAllNodesWithTag("attachment_conflict_resolver_sheet").fetchSemanticsNodes().size)
            val _ = composeRule.onNodeWithTag("detail_inventory_action_attach_to").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("attach_picker_mode_add").assertIsDisplayed()

            // RLVa @showinv=n dismisses the open attachment-point picker
            applyRlvaCommand(app.host, "@showinv=n")
            composeRule.waitForIdle()
            assertEquals(0, composeRule.onAllNodesWithTag("attach_picker_mode_add").fetchSemanticsNodes().size)
            app.host.session.clearRlvaRestrictions()
            composeRule.waitForIdle()
            assertEquals(0, composeRule.onAllNodesWithTag("attach_picker_mode_add").fetchSemanticsNodes().size)

            // Trash guard disables Wear, Add, and Attach To
            composeRule.runOnUiThread { selectionState.selectInventoryItem(trashedAttachment) }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_inventory_action_wear").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("detail_inventory_action_add").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("detail_inventory_action_attach_to").assertIsNotEnabled()

            // Selecting a worn attachment shows Detach, detaches it, and displays the outcome banner
            composeRule.runOnUiThread { selectionState.selectInventoryItem(wornAttachment) }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_inventory_action_detach")
                .assertIsDisplayed()
                .assertIsEnabled()
                .performClick()
            composeRule.waitForIdle()
            assertFalse(wornAttachment.id in app.host.session.wornAttachmentIds.value)
            val _ = composeRule.onNodeWithTag("detail_inspector_status_banner")
                .assertIsDisplayed()
                .assertTextContains(app.getString(FeatureInventoryR.string.outfits_item_detached, wornAttachment.name), substring = true)
            assertTrue(app.host.session.wornAttachmentIds.value.size == AttachmentOccupancySnapshot.MAX_ATTACHMENTS - 1)
        } finally {
            app.host.session.clearRlvaRestrictions()
            app.host.setRlvaEnabled(false)
            setWornAttachmentIds(app.host.session, emptySet())
            setSessionFlow(app.host.session, "_inventory", InventoryState())
            detachTestCircuit(app.host.session, circuitScope, circuit)
        }
    }

    @Test
    fun inventoryDetailWearAtAttachmentCapDefersDefaultPointReplaceWithoutOpeningConflictSheet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val (circuitScope, circuit) = attachTestCircuit(app.host.session)
        val (inv, wornAttachments) = buildFixture(wornAttachmentCount = AttachmentOccupancySnapshot.MAX_ATTACHMENTS)
        val selectionState = NonWorldSplitSelectionState()
        val candidateAttachment = inv.findItem(candidateAttachmentId)!!

        try {
            setSessionFlow(app.host.session, "_inventory", inv)
            setWornAttachmentIds(app.host.session, wornAttachments.map { it.id }.toSet())

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NonWorldSplitHost(
                        host = app.host,
                        destination = NavDestination.INVENTORY,
                        splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                        posture = WindowPostureState.FLAT,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 1024f,
                        containerHeightPx = 768f,
                        paneMode = PersistentSidePaneMode.BOTH,
                        onCyclePaneMode = {},
                        onSelectPaneMode = {},
                        sidePaneVisible = true,
                        selectionState = selectionState,
                    ) {
                        Text("Primary")
                    }
                }
            }

            // At 38 attachments, Wear on an unseen attachable item defers default-point Replace to the simulator
            // instead of opening AttachmentConflictResolverSheet in cap mode.
            composeRule.runOnUiThread { selectionState.selectInventoryItem(candidateAttachment) }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_inventory_action_wear").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            assertEquals(0, composeRule.onAllNodesWithTag("attachment_conflict_resolver_sheet").fetchSemanticsNodes().size)
            assertTrue(candidateAttachment.id in app.host.session.wornAttachmentIds.value)
        } finally {
            setWornAttachmentIds(app.host.session, emptySet())
            setSessionFlow(app.host.session, "_inventory", InventoryState())
            detachTestCircuit(app.host.session, circuitScope, circuit)
        }
    }

    @Test
    fun inventoryDetailDropHandlesBodyHudTemporaryAndMissingSceneObjects() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val (circuitScope, circuit) = attachTestCircuit(session)
        val selfId = session.selfId!!
        val selfLocalId = 701L
        val bodyLocalId = 702L
        val hudLocalId = 703L
        val tempLocalId = 704L

        val bodyAttachment = InventoryItem(
            id = UUID.randomUUID(),
            parentId = objectsFolderId,
            name = "Field Lantern",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
            description = "Body attachment",
            assetId = UUID.randomUUID(),
        )
        val hudAttachment = InventoryItem(
            id = UUID.randomUUID(),
            parentId = objectsFolderId,
            name = "Radar HUD",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
            description = "HUD attachment",
            assetId = UUID.randomUUID(),
        )
        val tempAttachment = InventoryItem(
            id = UUID.randomUUID(),
            parentId = objectsFolderId,
            name = "Temp Demo Prop",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
            description = "Temporary attachment",
            assetId = UUID.randomUUID(),
        )
        val missingSceneAttachment = InventoryItem(
            id = UUID.randomUUID(),
            parentId = objectsFolderId,
            name = "Unloaded Sword",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
            description = "Not loaded in scene",
            assetId = UUID.randomUUID(),
        )

        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                objectsFolderId to InventoryFolder(objectsFolderId, rootId, "Objects", 6, 1),
            ),
            items = mapOf(
                objectsFolderId to listOf(bodyAttachment, hudAttachment, tempAttachment, missingSceneAttachment),
            ),
            loaded = setOf(rootId, objectsFolderId),
        )
        session.scene.putForTest(SimObject(localId = selfLocalId, fullId = selfId))
        session.scene.putForTest(
            SimObject(
                localId = bodyLocalId,
                fullId = UUID.randomUUID(),
                parentId = selfLocalId,
                attachmentPoint = 6,
                attachItemId = bodyAttachment.id,
            ),
        )
        session.scene.putForTest(
            SimObject(
                localId = hudLocalId,
                fullId = UUID.randomUUID(),
                parentId = selfLocalId,
                attachmentPoint = AttachmentPoint.HUD_TOP_RIGHT,
                attachItemId = hudAttachment.id,
            ),
        )
        session.scene.putForTest(
            SimObject(
                localId = tempLocalId,
                fullId = UUID.randomUUID(),
                parentId = selfLocalId,
                attachmentPoint = 2,
                attachItemId = tempAttachment.id,
                updateFlags = SimObject.FLAGS_TEMPORARY_ON_REZ,
            ),
        )

        val selectionState = NonWorldSplitSelectionState()
        try {
            setSessionFlow(session, "_inventory", inv)
            setWornAttachmentIds(
                session,
                setOf(bodyAttachment.id, hudAttachment.id, tempAttachment.id, missingSceneAttachment.id),
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NonWorldSplitHost(
                        host = app.host,
                        destination = NavDestination.INVENTORY,
                        splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                        posture = WindowPostureState.FLAT,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 1024f,
                        containerHeightPx = 768f,
                        paneMode = PersistentSidePaneMode.BOTH,
                        onCyclePaneMode = {},
                        onSelectPaneMode = {},
                        sidePaneVisible = true,
                        selectionState = selectionState,
                    ) {
                        Text("Primary")
                    }
                }
            }

            // Live body attachment: Drop is enabled and drops immediately with status banner.
            composeRule.runOnUiThread { selectionState.selectInventoryItem(bodyAttachment) }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_inventory_action_drop")
                .assertIsDisplayed()
                .assertIsEnabled()
                .performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_inspector_status_banner")
                .assertIsDisplayed()
                .assertTextContains(
                    app.getString(FeatureWorldToolsR.string.world_hud_status_drop_requested, LocaleFormatters.isolateBidi(bodyAttachment.name)),
                    substring = true,
                )

            // Live HUD attachment: Drop opens DropHudConfirmDialog and drops after confirmation.
            composeRule.runOnUiThread { selectionState.selectInventoryItem(hudAttachment) }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_inventory_action_drop")
                .assertIsDisplayed()
                .assertIsEnabled()
                .performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_inventory_drop_hud_confirm")
                .assertIsDisplayed()
                .assertIsEnabled()
                .performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_inspector_status_banner")
                .assertIsDisplayed()
                .assertTextContains(
                    app.getString(FeatureWorldToolsR.string.world_hud_status_drop_requested, LocaleFormatters.isolateBidi(hudAttachment.name)),
                    substring = true,
                )

            // Temporary attachment: Detach is shown, Drop is hidden.
            composeRule.runOnUiThread { selectionState.selectInventoryItem(tempAttachment) }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_inventory_action_detach").assertIsDisplayed().assertIsEnabled()
            composeRule.onNodeWithTag("detail_inventory_action_drop").assertDoesNotExist()

            // Missing live scene object: Detach is enabled, Drop is disabled with scene unavailable reason.
            composeRule.runOnUiThread { selectionState.selectInventoryItem(missingSceneAttachment) }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_inventory_action_detach").assertIsEnabled()
            val _ = composeRule.onNodeWithTag("detail_inventory_action_drop").assertIsDisplayed().assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("detail_inventory_drop_disabled_reason").assertIsDisplayed()
        } finally {
            session.scene.clear()
            setWornAttachmentIds(session, emptySet())
            setSessionFlow(session, "_inventory", InventoryState())
            detachTestCircuit(session, circuitScope, circuit)
        }
    }
}

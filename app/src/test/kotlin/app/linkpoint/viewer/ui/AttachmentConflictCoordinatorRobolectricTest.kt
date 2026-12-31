package app.linkpoint.viewer.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.AttachmentOccupancySnapshot
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import app.linkpoint.viewer.world.HudOption
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetSocketAddress
import java.util.UUID
import app.linkpoint.viewer.host.R as ViewerHostR

@RunWith(RobolectricTestRunner::class)
class AttachmentConflictCoordinatorRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000002001")
    private val myOutfitsId = UUID.fromString("00000000-0000-4000-8000-000000002002")
    private val cofId = UUID.fromString("00000000-0000-4000-8000-000000002003")
    private val savedOutfitId = UUID.fromString("00000000-0000-4000-8000-000000002004")
    private val firestormId = UUID.fromString("00000000-0000-4000-8000-000000002005")
    private val wearableFavsId = UUID.fromString("00000000-0000-4000-8000-000000002006")
    private val objectsFolderId = UUID.fromString("00000000-0000-4000-8000-000000002007")

    private val candidateAttachmentId = UUID.fromString("00000000-0000-4000-8000-000000002011")
    private val candidateFavLinkId = UUID.fromString("00000000-0000-4000-8000-000000002012")
    private val candidateOutfitLinkId = UUID.fromString("00000000-0000-4000-8000-000000002013")
    private val occupiedAttachmentId = UUID.fromString("00000000-0000-4000-8000-000000002014")
    private val clothingItemId = UUID.fromString("00000000-0000-4000-8000-000000002015")
    private val clothingOutfitLinkId = UUID.fromString("00000000-0000-4000-8000-000000002016")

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

    private fun setAttachmentFallbackPoint(session: ViewerSession, itemId: UUID, pointId: Int) {
        val reconcilerField = ViewerSession::class.java.getDeclaredField("attachmentStateReconciler").apply {
            isAccessible = true
        }
        val reconciler = reconcilerField.get(session)
        val trackerField = reconciler.javaClass.getDeclaredField("tracker").apply { isAccessible = true }
        val tracker = trackerField.get(reconciler)
        val record = tracker.javaClass.getMethod("recordFallback", UUID::class.java, Int::class.javaPrimitiveType)
        val _ = record.invoke(tracker, itemId, pointId)
    }

    private fun buildTestInventory(
        wornAttachmentCount: Int = 1,
    ): Pair<InventoryState, List<InventoryItem>> {
        val candidateAttachment = InventoryItem(
            id = candidateAttachmentId,
            parentId = objectsFolderId,
            name = "Laser Gauntlet",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
            description = "",
            assetId = UUID.fromString("00000000-0000-4000-8000-000000002101"),
            creationDate = 300,
        )
        val candidateFavLink = InventoryItem(
            id = candidateFavLinkId,
            parentId = wearableFavsId,
            name = "Laser Gauntlet",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 6,
            description = "",
            assetId = candidateAttachmentId,
            creationDate = 300,
        )
        val candidateOutfitLink = InventoryItem(
            id = candidateOutfitLinkId,
            parentId = savedOutfitId,
            name = "Laser Gauntlet",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 6,
            description = "",
            assetId = candidateAttachmentId,
            creationDate = 300,
        )
        val clothingItem = InventoryItem(
            id = clothingItemId,
            parentId = objectsFolderId,
            name = "Pilot Jacket",
            assetType = InventoryActionLogic.ASSET_CLOTHING,
            invType = 18,
            description = "",
            assetId = UUID.fromString("00000000-0000-4000-8000-000000002102"),
            flags = WearableType.JACKET.code,
            creationDate = 200,
        )
        val clothingOutfitLink = InventoryItem(
            id = clothingOutfitLinkId,
            parentId = savedOutfitId,
            name = "Pilot Jacket",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 18,
            description = "",
            assetId = clothingItemId,
            creationDate = 200,
        )

        val wornItems = buildList {
            for (index in 0 until wornAttachmentCount) {
                val id = if (index == 0) {
                    occupiedAttachmentId
                } else {
                    UUID.fromString("00000000-0000-4000-8000-%012x".format(0x3000 + index))
                }
                add(
                    InventoryItem(
                        id = id,
                        parentId = objectsFolderId,
                        name = if (index == 0) "Gold Watch" else "Worn Attachment $index",
                        assetType = InventoryActionLogic.ASSET_OBJECT,
                        invType = 6,
                        description = "",
                        assetId = UUID.fromString("00000000-0000-4000-8000-%012x".format(0x4000 + index)),
                    ),
                )
            }
        }
        val cofLinks = wornItems.mapIndexed { index, worn ->
            InventoryItem(
                id = UUID.fromString("00000000-0000-4000-8000-%012x".format(0x5000 + index)),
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
                myOutfitsId to InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
                cofId to InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
                savedOutfitId to InventoryFolder(savedOutfitId, myOutfitsId, "Tactical Look", 47, 1),
                firestormId to InventoryFolder(firestormId, rootId, "#Firestorm", -1, 1),
                wearableFavsId to InventoryFolder(wearableFavsId, firestormId, "#Wearable Favorites", -1, 1),
                objectsFolderId to InventoryFolder(objectsFolderId, rootId, "Objects", 6, 1),
            ),
            items = mapOf(
                objectsFolderId to (listOf(candidateAttachment, clothingItem) + wornItems),
                wearableFavsId to listOf(candidateFavLink),
                savedOutfitId to listOf(candidateOutfitLink, clothingOutfitLink),
                cofId to cofLinks,
            ),
            loaded = setOf(rootId, myOutfitsId, cofId, savedOutfitId, firestormId, wearableFavsId, objectsFolderId),
        )
        return inv to wornItems
    }

    @Test
    fun formatFavoriteWearableOutfitResultUsesTypedLocalizedMessages() {
        val ctx = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val genericFailed = ctx.getString(R.string.inventory_favorite_wearable_failed)

        val mandatory = formatFavoriteWearableOutfitResult(
            context = ctx,
            result = OutfitActionResult.MandatoryBodyPart(WearableType.SHAPE),
            successText = "Took off Shape",
        )
        assertTrue(mandatory.isError)
        assertEquals(ctx.getString(ViewerHostR.string.outfits_action_mandatory_body_part, WearableType.SHAPE.label), mandatory.text)
        assertNotEquals(genericFailed, mandatory.text)

        val notConnected = formatFavoriteWearableOutfitResult(
            context = ctx,
            result = OutfitActionResult.NotConnected,
            successText = "Wearing",
        )
        assertTrue(notConnected.isError)
        assertEquals(ctx.getString(ViewerHostR.string.outfits_action_not_connected), notConnected.text)
        assertNotEquals(genericFailed, notConnected.text)

        val notWorn = formatFavoriteWearableOutfitResult(
            context = ctx,
            result = OutfitActionResult.NotWorn(),
            successText = "Took off",
        )
        assertTrue(notWorn.isError)
        assertEquals(ctx.getString(ViewerHostR.string.outfits_action_not_worn), notWorn.text)
        assertNotEquals(genericFailed, notWorn.text)

        val unsupported = formatFavoriteWearableOutfitResult(
            context = ctx,
            result = OutfitActionResult.UnsupportedItem(),
            successText = "Wearing",
        )
        assertTrue(unsupported.isError)
        assertEquals(ctx.getString(ViewerHostR.string.outfits_action_unsupported_item), unsupported.text)
        assertNotEquals(genericFailed, unsupported.text)
    }

    @Test
    fun favoriteWearablesTabShowsAddedOnAddAndWearingOnReplaceWithoutConflict() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val (inv, _) = buildTestInventory(wornAttachmentCount = 0)
        val (circuitScope, circuit) = attachTestCircuit(app.host.session)
        try {
            setSessionFlow(app.host.session, "_inventory", inv)
            setWornAttachmentIds(app.host.session, emptySet())

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    FavoriteWearablesTab(host = app.host)
                }
            }

            // Primary Attach button (add = true) -> displays outfits_item_added ("Added Laser Gauntlet")
            val _ = composeRule.onNodeWithTag("outfits_favorites_attach_$candidateFavLinkId").performClick()
            val _ = composeRule.onNodeWithTag("outfits_favorites_status_banner")
                .assertIsDisplayed()
                .assertTextContains(app.getString(ViewerHostR.string.outfits_item_added, "Laser Gauntlet"), substring = true)

            // Reset worn state so the Wear (Replace) overflow action is visible again
            composeRule.runOnIdle {
                setWornAttachmentIds(app.host.session, emptySet())
            }

            // Overflow Wear (Replace) menu item (add = false) -> displays outfits_item_wearing ("Wearing Laser Gauntlet")
            val _ = composeRule.onNodeWithTag("outfits_favorites_more_$candidateFavLinkId").performClick()
            val _ = composeRule.onNodeWithTag("outfits_favorites_wear_replace_$candidateFavLinkId").performClick()
            val _ = composeRule.onNodeWithTag("outfits_favorites_status_banner")
                .assertIsDisplayed()
                .assertTextContains(app.getString(ViewerHostR.string.outfits_item_wearing, "Laser Gauntlet"), substring = true)
        } finally {
            detachTestCircuit(app.host.session, circuitScope, circuit)
        }
    }

    @Test
    fun favoriteWearablesTabDisplaysLocalizedNotConnectedErrorBannerWhenCircuitMissing() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val (inv, _) = buildTestInventory(wornAttachmentCount = 0)
        setSessionFlow(app.host.session, "_state", ConnectionState.CONNECTED)
        setSessionField(app.host.session, "circuit", null)
        setSessionFlow(app.host.session, "_inventory", inv)
        setWornAttachmentIds(app.host.session, emptySet())

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                FavoriteWearablesTab(host = app.host)
            }
        }

        val _ = composeRule.onNodeWithTag("outfits_favorites_attach_$candidateFavLinkId").performClick()
        val _ = composeRule.onNodeWithTag("outfits_favorites_status_banner")
            .assertIsDisplayed()
            .assertTextContains(app.getString(ViewerHostR.string.outfits_action_not_connected), substring = true)
    }

    @Test
    fun favoriteWearablesTabOpensConflictResolverSheetOnOccupiedSlotReplace() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val (inv, wornItems) = buildTestInventory(wornAttachmentCount = 1)
        setSessionFlow(app.host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(app.host.session, "_inventory", inv)
        setWornAttachmentIds(app.host.session, wornItems.map { it.id }.toSet())
        // Both occupied item and candidate target Right Hand (point 6)
        setAttachmentFallbackPoint(app.host.session, occupiedAttachmentId, 6)
        setAttachmentFallbackPoint(app.host.session, candidateAttachmentId, 6)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                FavoriteWearablesTab(host = app.host)
            }
        }

        val _ = composeRule.onNodeWithTag("outfits_favorites_more_$candidateFavLinkId").performClick()
        val _ = composeRule.onNodeWithTag("outfits_favorites_wear_replace_$candidateFavLinkId").performClick()

        val _ = composeRule.onNodeWithTag("attachment_conflict_resolver_sheet").assertIsDisplayed()
    }

    @Test
    fun favoriteWearablesTabOpensConflictResolverSheetAtAttachmentCap() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val (inv, wornItems) = buildTestInventory(wornAttachmentCount = AttachmentOccupancySnapshot.MAX_ATTACHMENTS)
        setSessionFlow(app.host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(app.host.session, "_inventory", inv)
        setWornAttachmentIds(app.host.session, wornItems.map { it.id }.toSet())

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                FavoriteWearablesTab(host = app.host)
            }
        }

        val _ = composeRule.onNodeWithTag("outfits_favorites_attach_$candidateFavLinkId").performClick()

        val _ = composeRule.onNodeWithTag("attachment_conflict_resolver_sheet").assertIsDisplayed()
    }

    @Test
    fun outfitsSavedSubViewOpensConflictResolverSheetForAttachableItemAtCapAndBypassesForClothing() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val (inv, wornItems) = buildTestInventory(wornAttachmentCount = AttachmentOccupancySnapshot.MAX_ATTACHMENTS)
        setSessionFlow(app.host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(app.host.session, "_inventory", inv)
        setWornAttachmentIds(app.host.session, wornItems.map { it.id }.toSet())

        val snapshot = app.host.session.outfitsInventorySnapshot.value
        val reportedStatuses = mutableListOf<OutfitStatusMessage>()

        composeRule.setContent {
            val scope = rememberCoroutineScope()
            var expanded by mutableStateOf(setOf(savedOutfitId))
            LinkpointTheme(palette = Palettes.ALL.first()) {
                OutfitsSavedSubView(
                    host = app.host,
                    outfitsSnapshot = snapshot,
                    isConnected = true,
                    isOutfitMutationBusy = false,
                    busyOutfitId = null,
                    searchQuery = "",
                    loading = false,
                    actionScope = scope,
                    expandedOutfitIds = expanded,
                    loadingOutfitIds = emptySet(),
                    failedOutfitIds = emptySet(),
                    onExpandedOutfitIdsChange = { update -> expanded = update(expanded) },
                    onLoadingOutfitIdsChange = {},
                    onFailedOutfitIdsChange = {},
                    onEditTags = {},
                    onRename = {},
                    onDelete = {},
                    currentCategoryId = null,
                    breadcrumbTrail = emptyList(),
                    onCurrentCategoryIdRawChange = {},
                    onStatus = reportedStatuses::add,
                    showStarterOnboardingBanner = false,
                    onOpenStartersSubView = {},
                    onDismissStarterBanner = {},
                    heroHeader = {},
                )
            }
        }

        // Non-attachable clothing item wears directly without opening the conflict resolver sheet
        val _ = composeRule.onNodeWithTag("outfit_item_primary_$clothingOutfitLinkId").performClick()
        assertEquals(0, composeRule.onAllNodesWithTag("attachment_conflict_resolver_sheet").fetchSemanticsNodes().size)
        assertTrue(reportedStatuses.isNotEmpty())

        // Attachable object at 38-item cap opens AttachmentConflictResolverSheet
        val _ = composeRule.onNodeWithTag("outfit_item_primary_$candidateOutfitLinkId").performClick()
        val _ = composeRule.onNodeWithTag("attachment_conflict_resolver_sheet").assertIsDisplayed()
    }

    @Test
    fun outfitLookbookSheetOpensConflictResolverSheetForAttachableItemAtCap() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val (inv, wornItems) = buildTestInventory(wornAttachmentCount = AttachmentOccupancySnapshot.MAX_ATTACHMENTS)
        setSessionFlow(app.host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(app.host.session, "_inventory", inv)
        setWornAttachmentIds(app.host.session, wornItems.map { it.id }.toSet())

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                OutfitLookbookSheet(
                    host = app.host,
                    onClose = {},
                    embeddedInSheet = true,
                )
            }
        }

        // Expand the saved outfit card and tap the attachable item's primary Add button
        val _ = composeRule.onNodeWithTag("lookbook_outfit_expand_$savedOutfitId").performClick()
        val _ = composeRule.onNodeWithTag("lookbook_outfit_item_primary_$candidateOutfitLinkId").performClick()

        val _ = composeRule.onNodeWithTag("attachment_conflict_resolver_sheet").assertIsDisplayed()
    }

    @Test
    fun outfitLookbookSheetOpensConflictResolverSheetOnOccupiedSlotReplace() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val (inv, wornItems) = buildTestInventory(wornAttachmentCount = 1)
        setSessionFlow(app.host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(app.host.session, "_inventory", inv)
        setWornAttachmentIds(app.host.session, wornItems.map { it.id }.toSet())
        setAttachmentFallbackPoint(app.host.session, occupiedAttachmentId, 6)
        setAttachmentFallbackPoint(app.host.session, candidateAttachmentId, 6)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                OutfitLookbookSheet(
                    host = app.host,
                    onClose = {},
                    embeddedInSheet = true,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("lookbook_outfit_expand_$savedOutfitId").performClick()
        val _ = composeRule.onNodeWithTag("lookbook_outfit_item_overflow_$candidateOutfitLinkId").performClick()
        val _ = composeRule.onNodeWithTag("lookbook_outfit_item_menu_wear_$candidateOutfitLinkId").performClick()

        val _ = composeRule.onNodeWithTag("attachment_conflict_resolver_sheet").assertIsDisplayed()
    }

    @Test
    fun worldWornHudSheetReattachBelowCapRemovesDetachedHudAndTriggersConfirmHaptic() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val (inv, _) = buildTestInventory(wornAttachmentCount = 0)
        val (circuitScope, circuit) = attachTestCircuit(app.host.session)
        try {
            setSessionFlow(app.host.session, "_inventory", inv)
            setWornAttachmentIds(app.host.session, emptySet())

            val hudLocalId = 4101L
            val detachedHud = HudOption(
                localId = hudLocalId,
                fullId = UUID.fromString("00000000-0000-4000-8000-000000009101"),
                pointId = 31,
                pointName = "HUD Center 2",
                label = "Laser Gauntlet",
                attachItemId = candidateAttachmentId,
            )
            val renderer = FakeWorldRenderEngine()
            val haptics = mutableListOf<HapticEffect>()
            var detachedSessionHuds by mutableStateOf(listOf(detachedHud))

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    WorldWornHudSheet(
                        host = app.host,
                        renderer = renderer,
                        ctx = app,
                        connectionState = ConnectionState.CONNECTED,
                        surfaceViewHeightPx = 1000,
                        wornHuds = emptyList(),
                        visibleHudIds = emptyList(),
                        detachedSessionHuds = detachedSessionHuds,
                        hudGlobalScale = 1f,
                        performHaptic = { haptics += it },
                        onDetachedSessionHudsChanged = { detachedSessionHuds = it },
                        onSyncHudState = {},
                        onHideAllHuds = {},
                        onOpenScaleAndPadding = {},
                        onOpenHudMediaTarget = {},
                        onStartEditingHud = {},
                        onDismiss = {},
                    )
                }
            }

            val _ = composeRule.onNodeWithTag("world_hud_reattach_$hudLocalId").performScrollTo().performClick()
            composeRule.waitForIdle()

            assertEquals(0, composeRule.onAllNodesWithTag("attachment_conflict_resolver_sheet").fetchSemanticsNodes().size)
            assertTrue(detachedSessionHuds.isEmpty())
            assertEquals(listOf(HapticEffect.CONFIRM), haptics)
        } finally {
            detachTestCircuit(app.host.session, circuitScope, circuit)
        }
    }

    @Test
    fun worldWornHudSheetReattachAtCapOpensConflictSheetDetachesAndRetriesInPlace() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val (inv, wornItems) = buildTestInventory(wornAttachmentCount = AttachmentOccupancySnapshot.MAX_ATTACHMENTS)
        val (circuitScope, circuit) = attachTestCircuit(app.host.session)
        try {
            setSessionFlow(app.host.session, "_inventory", inv)
            setWornAttachmentIds(app.host.session, wornItems.map { it.id }.toSet())

            val hudLocalId = 4102L
            val detachedHud = HudOption(
                localId = hudLocalId,
                fullId = UUID.fromString("00000000-0000-4000-8000-000000009102"),
                pointId = 31,
                pointName = "HUD Center 2",
                label = "Laser Gauntlet",
                attachItemId = candidateAttachmentId,
            )
            val renderer = FakeWorldRenderEngine()
            val haptics = mutableListOf<HapticEffect>()
            var detachedSessionHuds by mutableStateOf(listOf(detachedHud))

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    WorldWornHudSheet(
                        host = app.host,
                        renderer = renderer,
                        ctx = app,
                        connectionState = ConnectionState.CONNECTED,
                        surfaceViewHeightPx = 1000,
                        wornHuds = emptyList(),
                        visibleHudIds = emptyList(),
                        detachedSessionHuds = detachedSessionHuds,
                        hudGlobalScale = 1f,
                        performHaptic = { haptics += it },
                        onDetachedSessionHudsChanged = { detachedSessionHuds = it },
                        onSyncHudState = {},
                        onHideAllHuds = {},
                        onOpenScaleAndPadding = {},
                        onOpenHudMediaTarget = {},
                        onStartEditingHud = {},
                        onDismiss = {},
                    )
                }
            }

            // Preflight 38-item cap opens AttachmentConflictResolverSheet and keeps pending HUD in detachedSessionHuds
            val _ = composeRule.onNodeWithTag("world_hud_reattach_$hudLocalId").performScrollTo().performClick()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("attachment_conflict_resolver_sheet").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("conflict_action_retry_attach").assertIsNotEnabled()
            assertEquals(listOf(detachedHud), detachedSessionHuds)
            assertEquals(listOf(HapticEffect.REJECT), haptics)

            // Detaching another worn item inside the resolver frees a slot while keeping the pending HUD in detachedSessionHuds
            val _ = composeRule.onNodeWithTag("conflict_cap_detach_list")
                .performScrollToNode(hasTestTag("conflict_cap_detach_$occupiedAttachmentId"))
            val _ = composeRule.onNodeWithTag("conflict_cap_detach_$occupiedAttachmentId").performClick()
            composeRule.waitForIdle()

            assertEquals(listOf(detachedHud), detachedSessionHuds)
            val _ = composeRule.onNodeWithTag("conflict_action_retry_attach").assertIsEnabled().performClick()
            composeRule.waitForIdle()

            assertEquals(0, composeRule.onAllNodesWithTag("attachment_conflict_resolver_sheet").fetchSemanticsNodes().size)
            assertTrue(detachedSessionHuds.isEmpty())
            assertEquals(listOf(HapticEffect.REJECT, HapticEffect.CONFIRM), haptics)
        } finally {
            detachTestCircuit(app.host.session, circuitScope, circuit)
        }
    }

    @Test
    fun worldWornHudSheetDismissesConflictResolverSheetOnDisconnect() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val (inv, wornItems) = buildTestInventory(wornAttachmentCount = AttachmentOccupancySnapshot.MAX_ATTACHMENTS)
        setSessionFlow(app.host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(app.host.session, "_inventory", inv)
        setWornAttachmentIds(app.host.session, wornItems.map { it.id }.toSet())

        val hudLocalId = 4103L
        val detachedHud = HudOption(
            localId = hudLocalId,
            fullId = UUID.fromString("00000000-0000-4000-8000-000000009103"),
            pointId = 31,
            pointName = "HUD Center 2",
            label = "Laser Gauntlet",
            attachItemId = candidateAttachmentId,
        )
        val renderer = FakeWorldRenderEngine()
        var connectionState by mutableStateOf(ConnectionState.CONNECTED)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldWornHudSheet(
                    host = app.host,
                    renderer = renderer,
                    ctx = app,
                    connectionState = connectionState,
                    surfaceViewHeightPx = 1000,
                    wornHuds = emptyList(),
                    visibleHudIds = emptyList(),
                    detachedSessionHuds = listOf(detachedHud),
                    hudGlobalScale = 1f,
                    performHaptic = {},
                    onDetachedSessionHudsChanged = {},
                    onSyncHudState = {},
                    onHideAllHuds = {},
                    onOpenScaleAndPadding = {},
                    onOpenHudMediaTarget = {},
                    onStartEditingHud = {},
                    onDismiss = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("world_hud_reattach_$hudLocalId").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("attachment_conflict_resolver_sheet").assertIsDisplayed()

        composeRule.runOnIdle {
            connectionState = ConnectionState.DISCONNECTED
            setSessionFlow(app.host.session, "_state", ConnectionState.DISCONNECTED)
        }
        composeRule.waitForIdle()

        assertEquals(0, composeRule.onAllNodesWithTag("attachment_conflict_resolver_sheet").fetchSemanticsNodes().size)
    }
}

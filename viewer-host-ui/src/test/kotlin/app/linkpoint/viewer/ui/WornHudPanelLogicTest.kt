package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.world.HudOption
import app.linkpoint.viewer.world.MultiHudState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class WornHudPanelLogicTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val objectsId = UUID.fromString("00000000-0000-4000-8000-000000000002")
    private val outfitId = UUID.fromString("00000000-0000-4000-8000-000000000003")
    private val trashId = UUID.fromString("00000000-0000-4000-8000-000000000004")
    private val trashSubfolderId = UUID.fromString("00000000-0000-4000-8000-000000000005")

    private val liveHudItem = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000001"),
        parentId = objectsId,
        name = "Live HUD",
        assetType = 6,
        invType = 6,
        description = "",
        assetId = UUID.fromString("20000000-0000-4000-8000-000000000001"),
    )
    private val trashedHudItem = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000002"),
        parentId = trashId,
        name = "Trashed HUD",
        assetType = 6,
        invType = 6,
        description = "",
        assetId = UUID.fromString("20000000-0000-4000-8000-000000000002"),
    )
    private val nestedTrashedHudItem = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000003"),
        parentId = trashSubfolderId,
        name = "Nested Trashed HUD",
        assetType = 6,
        invType = 6,
        description = "",
        assetId = UUID.fromString("20000000-0000-4000-8000-000000000003"),
    )
    private val linkToLiveHud = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000004"),
        parentId = outfitId,
        name = "Link to Live HUD",
        assetType = 24,
        invType = 6,
        description = "",
        assetId = liveHudItem.id,
    )
    private val linkToTrashedHud = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000005"),
        parentId = outfitId,
        name = "Link to Trashed HUD",
        assetType = 24,
        invType = 6,
        description = "",
        assetId = trashedHudItem.id,
    )
    private val trashedLinkToLiveHud = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000006"),
        parentId = trashId,
        name = "Trashed Link to Live HUD",
        assetType = 24,
        invType = 6,
        description = "",
        assetId = liveHudItem.id,
    )

    private val inventoryState = InventoryState(
        rootId = rootId,
        folders = mapOf(
            rootId to InventoryFolder(rootId, null, "My Inventory", typeDefault = 8, version = 1),
            objectsId to InventoryFolder(objectsId, rootId, "Objects", typeDefault = 6, version = 1),
            outfitId to InventoryFolder(outfitId, rootId, "Current Outfit", typeDefault = 46, version = 1),
            trashId to InventoryFolder(trashId, rootId, "Trash", typeDefault = 14, version = 1),
            trashSubfolderId to InventoryFolder(trashSubfolderId, trashId, "Old HUDs", typeDefault = -1, version = 1),
        ),
        items = mapOf(
            objectsId to listOf(liveHudItem),
            outfitId to listOf(linkToLiveHud, linkToTrashedHud),
            trashId to listOf(trashedHudItem, trashedLinkToLiveHud),
            trashSubfolderId to listOf(nestedTrashedHudItem),
        ),
        loaded = setOf(rootId, objectsId, outfitId, trashId, trashSubfolderId),
    )

    private fun hudOption(attachItemId: UUID?): HudOption = HudOption(
        localId = 101L,
        pointId = 31,
        pointName = "HUD Center",
        label = "Test HUD",
        attachItemId = attachItemId,
    )

    @Test
    fun resolveHudReattachAvailabilityReturnsNotInInventoryWhenItemIdNullOrMissing() {
        assertEquals(
            HudReattachAvailability.NotInInventory,
            resolveHudReattachAvailability(hudOption(null), inventoryState),
        )
        assertEquals(
            HudReattachAvailability.NotInInventory,
            resolveHudReattachAvailability(
                hudOption(UUID.fromString("99999999-9999-4999-8999-999999999999")),
                inventoryState,
            ),
        )
    }

    @Test
    fun resolveHudReattachAvailabilityReturnsInTrashForDirectNestedAndLinkedTrashItems() {
        assertEquals(
            HudReattachAvailability.InTrash,
            resolveHudReattachAvailability(hudOption(trashedHudItem.id), inventoryState),
        )
        assertEquals(
            HudReattachAvailability.InTrash,
            resolveHudReattachAvailability(hudOption(nestedTrashedHudItem.id), inventoryState),
        )
        assertEquals(
            HudReattachAvailability.InTrash,
            resolveHudReattachAvailability(hudOption(linkToTrashedHud.id), inventoryState),
        )
        assertEquals(
            HudReattachAvailability.InTrash,
            resolveHudReattachAvailability(hudOption(trashedLinkToLiveHud.id), inventoryState),
        )
    }

    @Test
    fun resolveHudReattachAvailabilityReturnsAvailableForLiveItemAndLiveLink() {
        assertEquals(
            HudReattachAvailability.Available,
            resolveHudReattachAvailability(hudOption(liveHudItem.id), inventoryState),
        )
        assertEquals(
            HudReattachAvailability.Available,
            resolveHudReattachAvailability(hudOption(linkToLiveHud.id), inventoryState),
        )
    }

    private fun unloadedInventorySkeleton(): InventoryState = InventoryState(
        rootId = rootId,
        folders = inventoryState.folders,
        items = emptyMap(),
        loaded = emptySet(),
    )

    private fun mergeItemWithoutMarkingFolderLoaded(
        state: InventoryState,
        item: InventoryItem,
    ): InventoryState {
        val nextItems = LinkedHashMap<UUID, List<InventoryItem>>(state.items)
        val updatedList = (nextItems[item.parentId].orEmpty().filterNot { it.id == item.id } + item)
        nextItems[item.parentId] = updatedList
        return state.copy(items = nextItems)
    }

    @Test
    fun resolveHudReattachAvailabilityDistinguishesLoadingFromConfirmedMissingInUnloadedInventory() {
        val unloaded = unloadedInventorySkeleton()
        val detached = hudOption(liveHudItem.id)

        assertEquals(
            HudReattachAvailability.Loading,
            resolveHudReattachAvailability(
                option = detached,
                inventoryState = unloaded,
                canHydrateUnloaded = true,
            ),
        )
        assertEquals(
            HudReattachAvailability.Loading,
            resolveHudReattachAvailability(
                option = detached,
                inventoryState = unloaded,
                hydratingItemIds = setOf(liveHudItem.id),
                canHydrateUnloaded = false,
            ),
        )
        assertEquals(
            HudReattachAvailability.NotInInventory,
            resolveHudReattachAvailability(
                option = detached,
                inventoryState = unloaded,
                hydrationAttemptedItemIds = setOf(liveHudItem.id),
                canHydrateUnloaded = true,
            ),
        )
        assertEquals(
            HudReattachAvailability.NotInInventory,
            resolveHudReattachAvailability(
                option = hudOption(null),
                inventoryState = unloaded,
                canHydrateUnloaded = true,
            ),
        )
        assertEquals(
            HudReattachAvailability.NotInInventory,
            resolveHudReattachAvailability(
                option = hudOption(UUID(0L, 0L)),
                inventoryState = unloaded,
                canHydrateUnloaded = true,
            ),
        )
        assertEquals(
            HudReattachAvailability.NotInInventory,
            resolveHudReattachAvailability(
                option = detached,
                inventoryState = unloaded,
                canHydrateUnloaded = false,
            ),
        )
    }

    @Test
    fun hydratorTransitionsUnloadedHudFromLoadingToAvailableWithoutMarkingFolderLoaded() = runBlocking {
        var currentInventory = unloadedInventorySkeleton()
        val fetchGate = CompletableDeferred<Unit>()
        val fetchCalls = mutableListOf<List<UUID>>()

        val hydrator = DetachedHudInventoryHydrator(
            scope = this,
            isConnected = { true },
            inventoryProvider = { currentInventory },
            fetchInventoryItems = { ids ->
                fetchCalls += ids.toList()
                fetchGate.await()
                currentInventory = mergeItemWithoutMarkingFolderLoaded(currentInventory, liveHudItem)
                listOf(liveHudItem)
            },
        )

        val detached = hudOption(liveHudItem.id)
        hydrator.hydrateMissing(listOf(detached))
        // Repeated calls while in flight must deduplicate.
        hydrator.hydrateMissing(listOf(detached))

        assertTrue(liveHudItem.id in hydrator.state.value.hydratingItemIds)
        assertEquals(
            HudReattachAvailability.Loading,
            resolveHudReattachAvailability(
                option = detached,
                inventoryState = currentInventory,
                hydratingItemIds = hydrator.state.value.hydratingItemIds,
                hydrationAttemptedItemIds = hydrator.state.value.attemptedItemIds,
                canHydrateUnloaded = true,
            ),
        )

        val waitJob = async(Dispatchers.Unconfined) { hydrator.ensureHydrated(detached) }
        fetchGate.complete(Unit)
        val hydratedInventory = waitJob.await()

        assertEquals(listOf(listOf(liveHudItem.id)), fetchCalls)
        assertFalse(objectsId in hydratedInventory.loaded)
        assertEquals(
            HudReattachAvailability.Available,
            resolveHudReattachAvailability(
                option = detached,
                inventoryState = hydratedInventory,
                hydratingItemIds = hydrator.state.value.hydratingItemIds,
                hydrationAttemptedItemIds = hydrator.state.value.attemptedItemIds,
                canHydrateUnloaded = true,
            ),
        )
    }

    @Test
    fun hydratorTransitionsTrashedItemAndLinkToTrashedItemToInTrash() = runBlocking {
        var currentInventory = unloadedInventorySkeleton()
        val hydrator = DetachedHudInventoryHydrator(
            scope = this,
            isConnected = { true },
            inventoryProvider = { currentInventory },
            fetchInventoryItems = { ids ->
                val found = ids.mapNotNull { id ->
                    when (id) {
                        trashedHudItem.id -> trashedHudItem
                        linkToTrashedHud.id -> linkToTrashedHud
                        else -> null
                    }
                }
                for (item in found) {
                    currentInventory = mergeItemWithoutMarkingFolderLoaded(currentInventory, item)
                }
                found
            },
        )

        val directTrashed = hudOption(trashedHudItem.id)
        val linkedTrashed = hudOption(linkToTrashedHud.id)

        val afterDirect = hydrator.ensureHydrated(directTrashed)
        assertEquals(
            HudReattachAvailability.InTrash,
            resolveHudReattachAvailability(
                option = directTrashed,
                inventoryState = afterDirect,
                hydratingItemIds = hydrator.state.value.hydratingItemIds,
                hydrationAttemptedItemIds = hydrator.state.value.attemptedItemIds,
                canHydrateUnloaded = true,
            ),
        )

        val afterLinked = hydrator.ensureHydrated(linkedTrashed)
        assertEquals(
            HudReattachAvailability.InTrash,
            resolveHudReattachAvailability(
                option = linkedTrashed,
                inventoryState = afterLinked,
                hydratingItemIds = hydrator.state.value.hydratingItemIds,
                hydrationAttemptedItemIds = hydrator.state.value.attemptedItemIds,
                canHydrateUnloaded = true,
            ),
        )
    }

    @Test
    fun hydratorSkipsNullOrOfflineAndRetriesAfterDisconnectClear() = runBlocking {
        var connected = false
        var currentInventory = unloadedInventorySkeleton()
        var returnItemOnFetch = false
        val fetchCalls = mutableListOf<List<UUID>>()

        val hydrator = DetachedHudInventoryHydrator(
            scope = this,
            isConnected = { connected },
            inventoryProvider = { currentInventory },
            fetchInventoryItems = { ids ->
                fetchCalls += ids.toList()
                if (returnItemOnFetch) {
                    currentInventory = mergeItemWithoutMarkingFolderLoaded(currentInventory, liveHudItem)
                    listOf(liveHudItem)
                } else {
                    emptyList()
                }
            },
        )

        val detached = hudOption(liveHudItem.id)
        hydrator.hydrateMissing(listOf(hudOption(null), hudOption(UUID(0L, 0L)), detached))
        assertTrue(fetchCalls.isEmpty())

        // Connect: first attempt finds nothing -> confirmed NotInInventory, no duplicate retries.
        connected = true
        val afterMissing = hydrator.ensureHydrated(detached)
        assertEquals(1, fetchCalls.size)
        assertEquals(
            HudReattachAvailability.NotInInventory,
            resolveHudReattachAvailability(
                option = detached,
                inventoryState = afterMissing,
                hydratingItemIds = hydrator.state.value.hydratingItemIds,
                hydrationAttemptedItemIds = hydrator.state.value.attemptedItemIds,
                canHydrateUnloaded = true,
            ),
        )
        hydrator.hydrateMissing(listOf(detached))
        assertEquals(1, fetchCalls.size)

        // Disconnect clears tracking; reconnecting retries and resolves Available.
        connected = false
        hydrator.clear()
        assertTrue(hydrator.state.value.hydratingItemIds.isEmpty())
        assertTrue(hydrator.state.value.attemptedItemIds.isEmpty())

        connected = true
        returnItemOnFetch = true
        val afterReconnect = hydrator.ensureHydrated(detached)
        assertEquals(2, fetchCalls.size)
        assertEquals(
            HudReattachAvailability.Available,
            resolveHudReattachAvailability(
                option = detached,
                inventoryState = afterReconnect,
                hydratingItemIds = hydrator.state.value.hydratingItemIds,
                hydrationAttemptedItemIds = hydrator.state.value.attemptedItemIds,
                canHydrateUnloaded = true,
            ),
        )
    }

    @Test
    fun recordDetachedHudSkipsTemporaryHudsAndKeepsNormalHuds() {
        val normalHud = HudOption(
            localId = 1101L,
            pointId = 31,
            pointName = "HUD Center",
            label = "Normal HUD",
            attachItemId = liveHudItem.id,
        )
        val tempHud = HudOption(
            localId = 1102L,
            pointId = 32,
            pointName = "HUD Top",
            label = "Temp HUD",
            attachItemId = UUID.fromString("30000000-0000-4000-8000-000000000099"),
            isTemporaryOnRez = true,
        )

        val afterTempOnly = recordDetachedHud(emptyList(), tempHud)
        assertTrue(afterTempOnly.isEmpty())

        val afterNormal = recordDetachedHud(afterTempOnly, normalHud)
        assertEquals(listOf(normalHud), afterNormal)

        val afterTempWithExisting = recordDetachedHud(afterNormal, tempHud)
        assertEquals(listOf(normalHud), afterTempWithExisting)
    }

    @Test
    fun hydratorAndAvailabilitySkipTemporaryHuds() = runBlocking {
        var currentInventory = unloadedInventorySkeleton()
        val fetchCalls = mutableListOf<List<UUID>>()

        val hydrator = DetachedHudInventoryHydrator(
            scope = this,
            isConnected = { true },
            inventoryProvider = { currentInventory },
            fetchInventoryItems = { ids ->
                fetchCalls += ids.toList()
                val found = ids.mapNotNull { id -> if (id == liveHudItem.id) liveHudItem else null }
                for (item in found) {
                    currentInventory = mergeItemWithoutMarkingFolderLoaded(currentInventory, item)
                }
                found
            },
        )

        val tempItemId = UUID.fromString("30000000-0000-4000-8000-000000000098")
        val tempHud = HudOption(
            localId = 1201L,
            pointId = 32,
            pointName = "HUD Top",
            label = "Temp HUD",
            attachItemId = tempItemId,
            isTemporaryOnRez = true,
        )
        val normalHud = hudOption(liveHudItem.id)

        assertEquals(
            HudReattachAvailability.NotInInventory,
            resolveHudReattachAvailability(
                option = tempHud,
                inventoryState = currentInventory,
                canHydrateUnloaded = true,
            ),
        )

        hydrator.hydrateMissing(listOf(tempHud))
        assertTrue(fetchCalls.isEmpty())
        assertTrue(hydrator.state.value.hydratingItemIds.isEmpty())
        assertTrue(hydrator.state.value.attemptedItemIds.isEmpty())

        val afterTempEnsure = hydrator.ensureHydrated(tempHud)
        assertEquals(currentInventory, afterTempEnsure)
        assertTrue(fetchCalls.isEmpty())

        // Mixed batch hydrates only the normal HUD and skips the temporary HUD.
        hydrator.hydrateMissing(listOf(tempHud, normalHud))
        val hydratedInventory = hydrator.ensureHydrated(normalHud)
        assertEquals(listOf(listOf(liveHudItem.id)), fetchCalls)
        assertEquals(
            HudReattachAvailability.Available,
            resolveHudReattachAvailability(
                option = normalHud,
                inventoryState = hydratedInventory,
                hydratingItemIds = hydrator.state.value.hydratingItemIds,
                hydrationAttemptedItemIds = hydrator.state.value.attemptedItemIds,
                canHydrateUnloaded = true,
            ),
        )
    }

    @Test
    fun selectDetachedHudsFromBatchResultExcludesLockedNullAndTempHudsAndFallbackOnlyMatches() {
        val unlockedItemId = UUID.fromString("30000000-0000-4000-8000-000000000001")
        val unlockedTempItemId = UUID.fromString("30000000-0000-4000-8000-000000000002")
        val lockedTempItemId = UUID.fromString("30000000-0000-4000-8000-000000000003")
        val fallbackItemId = UUID.fromString("30000000-0000-4000-8000-000000000004")

        val unlockedSceneHud = HudOption(
            localId = 1001L,
            pointId = 31,
            pointName = "HUD Center",
            label = "Unlocked HUD",
            attachItemId = unlockedItemId,
            fullId = UUID.fromString("40000000-0000-4000-8000-000000000001"),
        )
        val unlockedTempHud = HudOption(
            localId = 1002L,
            pointId = 32,
            pointName = "HUD Top",
            label = "Unlocked Temp HUD",
            attachItemId = unlockedTempItemId,
            fullId = UUID.fromString("40000000-0000-4000-8000-000000000002"),
            isTemporaryOnRez = true,
        )
        val lockedNullItemHud = HudOption(
            localId = 1003L,
            pointId = 33,
            pointName = "HUD Bottom",
            label = "Locked Null HUD",
            attachItemId = null,
            fullId = UUID.fromString("40000000-0000-4000-8000-000000000003"),
        )
        val lockedTempHud = HudOption(
            localId = 1004L,
            pointId = 34,
            pointName = "HUD Top Left",
            label = "Locked Temp HUD",
            attachItemId = lockedTempItemId,
            fullId = UUID.fromString("40000000-0000-4000-8000-000000000004"),
            isTemporaryOnRez = true,
        )
        val zeroUuidHud = HudOption(
            localId = 1005L,
            pointId = 35,
            pointName = "HUD Top Right",
            label = "Zero UUID HUD",
            attachItemId = UUID(0L, 0L),
            fullId = UUID(0L, 0L),
        )

        val allWorn = listOf(unlockedSceneHud, unlockedTempHud, lockedNullItemHud, lockedTempHud, zeroUuidHud)

        // Partial scene detach: unlocked normal + unlocked temp HUDs detached, but temp HUD is excluded from tracking.
        val partialSceneResult = app.linkpoint.core.model.OutfitActionResult.Success(
            itemCount = 2,
            detail = "Detached 2 HUDs (2 locked by RLVa)",
            detachedLocalIds = setOf(1001L, 1002L),
            detachedItemIds = setOf(unlockedItemId, unlockedTempItemId),
        )
        assertEquals(
            listOf(unlockedSceneHud),
            selectDetachedHudsFromBatchResult(allWorn, partialSceneResult),
        )

        // Fallback-only detach: only an inventory/reconciler fallback HUD detached; no scene HUDs matched.
        val fallbackOnlyResult = app.linkpoint.core.model.OutfitActionResult.Success(
            itemCount = 1,
            detail = "Detached 1 HUD (2 locked by RLVa)",
            detachedLocalIds = emptySet(),
            detachedItemIds = setOf(fallbackItemId, UUID(0L, 0L)),
        )
        assertTrue(
            selectDetachedHudsFromBatchResult(listOf(lockedNullItemHud, lockedTempHud, zeroUuidHud), fallbackOnlyResult).isEmpty(),
        )
    }

    @Test
    fun formatHudSizeMetadataAppliesPerHudEffectiveScaleClampingAndFallback() {
        val primaryHud = HudOption(
            localId = 2001L,
            pointId = 31,
            pointName = "HUD Center",
            label = "Primary HUD",
            widthMeters = 0.2f,
            heightMeters = 0.1f,
        )
        val secondaryHud = HudOption(
            localId = 2002L,
            pointId = 32,
            pointName = "HUD Top",
            label = "Secondary HUD",
            widthMeters = 0.2f,
            heightMeters = 0.1f,
        )
        val defaultHud = HudOption(
            localId = 2003L,
            pointId = 33,
            pointName = "HUD Bottom",
            label = "Default HUD",
            widthMeters = 0.2f,
            heightMeters = 0.1f,
        )

        val multiHudState = MultiHudState()
        assertTrue(multiHudState.reconcileWornHuds(listOf(primaryHud.localId, secondaryHud.localId, defaultHud.localId)))
        multiHudState.focusForEdit(primaryHud.localId)
        assertEquals(0.5f to true, multiHudState.adjustScale(-0.5f))
        multiHudState.focusForEdit(secondaryHud.localId)
        assertEquals(2.0f to true, multiHudState.adjustScale(1.0f))
        assertTrue(
            multiHudState.setGlobalLayout(
                globalScale = 1.5f,
                paddingH = 0f,
                paddingTop = 0f,
                paddingBottom = 0f,
            ),
        )

        // primary: 0.5 * 1.5 = 0.75, secondary: (2.0 * 1.5).coerceIn(0.25, 2.5) = 2.5, default: 1.0 * 1.5 = 1.5
        val primaryScale = multiHudState.transformFor(primaryHud.localId).scaleFactor
        val secondaryScale = multiHudState.transformFor(secondaryHud.localId).scaleFactor
        val defaultScale = multiHudState.transformFor(defaultHud.localId).scaleFactor
        assertEquals(0.75f, primaryScale, 1e-4f)
        assertEquals(MultiHudState.DEFAULT_HUD_SCALE_MAX, secondaryScale, 1e-4f)
        assertEquals(1.5f, defaultScale, 1e-4f)

        // Pixel mode (viewportHeightPx > 0)
        assertEquals("150×75 px", formatHudSizeMetadata(primaryHud, viewportHeightPx = 1000, scaleFactor = primaryScale))
        assertEquals("500×250 px", formatHudSizeMetadata(secondaryHud, viewportHeightPx = 1000, scaleFactor = secondaryScale))
        assertEquals("300×150 px", formatHudSizeMetadata(defaultHud, viewportHeightPx = 1000, scaleFactor = defaultScale))

        // Viewport percentage mode (viewportHeightPx <= 0)
        assertEquals("15% × 8%", formatHudSizeMetadata(primaryHud, viewportHeightPx = 0, scaleFactor = primaryScale))
        assertEquals("50% × 25%", formatHudSizeMetadata(secondaryHud, viewportHeightPx = 0, scaleFactor = secondaryScale))
        assertEquals("30% × 15%", formatHudSizeMetadata(defaultHud, viewportHeightPx = 0, scaleFactor = defaultScale))

        // Non-positive and non-finite scale factors fall back safely to 1f
        assertEquals("200×100 px", formatHudSizeMetadata(primaryHud, viewportHeightPx = 1000, scaleFactor = 0f))
        assertEquals("200×100 px", formatHudSizeMetadata(primaryHud, viewportHeightPx = 1000, scaleFactor = -1.25f))
        assertEquals("200×100 px", formatHudSizeMetadata(primaryHud, viewportHeightPx = 1000, scaleFactor = Float.NaN))
        assertEquals("20% × 10%", formatHudSizeMetadata(primaryHud, viewportHeightPx = 0, scaleFactor = Float.POSITIVE_INFINITY))
    }
}

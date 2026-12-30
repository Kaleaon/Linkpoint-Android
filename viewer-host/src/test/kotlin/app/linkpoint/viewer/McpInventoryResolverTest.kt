package app.linkpoint.viewer

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.WireReader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.util.UUID

class McpInventoryResolverTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val rootId = UUID.fromString("00000000-0000-0000-0000-000000000001")
    private val myOutfitsId = UUID.fromString("00000000-0000-0000-0000-000000000002")
    private val trashId = UUID.fromString("00000000-0000-0000-0000-000000000003")
    private val cofId = UUID.fromString("00000000-0000-0000-0000-000000000004")
    private val clothingId = UUID.fromString("00000000-0000-0000-0000-000000000005")
    private val libraryRootId = UUID.fromString("00000000-0000-0000-0000-000000000006")
    private val libraryOwnerId = UUID.fromString("00000000-0000-0000-0000-000000000099")

    private fun folder(
        id: UUID,
        parentId: UUID?,
        name: String,
        typeDefault: Int = -1,
    ) = InventoryFolder(
        id = id,
        parentId = parentId,
        name = name,
        typeDefault = typeDefault,
        version = 1,
    )

    private fun item(
        id: UUID,
        parentId: UUID,
        name: String,
        assetType: Int = 6,
        assetId: UUID? = id,
        ownerId: UUID = UUID(0L, 0L),
        invType: Int = assetType,
    ) = InventoryItem(
        id = id,
        parentId = parentId,
        name = name,
        assetType = assetType,
        invType = invType,
        description = "",
        assetId = assetId,
        ownerId = ownerId,
    )

    private fun baseFolders(): Map<UUID, InventoryFolder> = linkedMapOf(
        rootId to folder(rootId, null, "My Inventory", typeDefault = 8),
        myOutfitsId to folder(myOutfitsId, rootId, "My Outfits", typeDefault = 48),
        trashId to folder(trashId, rootId, "Trash", typeDefault = 14),
        cofId to folder(cofId, rootId, "Current Outfit", typeDefault = 46),
        clothingId to folder(clothingId, rootId, "Clothing", typeDefault = 5),
        libraryRootId to folder(libraryRootId, null, "Library", typeDefault = 8),
    )

    @Test
    fun `resolveOutfitFolderByQuery scopes to My Outfits and excludes Trash, COF, Library, and non-outfit folders`() {
        val trashOutfitId = UUID.fromString("00000000-0000-0000-0000-000000000101")
        val cofSubfolderId = UUID.fromString("00000000-0000-0000-0000-000000000102")
        val libOutfitId = UUID.fromString("00000000-0000-0000-0000-000000000103")
        val clothingSubfolderId = UUID.fromString("00000000-0000-0000-0000-000000000104")
        val realOutfitId = UUID.fromString("00000000-0000-0000-0000-000000000105")

        val folders = baseFolders().toMutableMap().apply {
            put(trashOutfitId, folder(trashOutfitId, trashId, "Club", typeDefault = 47))
            put(cofSubfolderId, folder(cofSubfolderId, cofId, "Club", typeDefault = 47))
            put(libOutfitId, folder(libOutfitId, libraryRootId, "Club", typeDefault = 47))
            put(clothingSubfolderId, folder(clothingSubfolderId, clothingId, "Club", typeDefault = -1))
            put(realOutfitId, folder(realOutfitId, myOutfitsId, "Club Night", typeDefault = 47))
        }
        val inv = InventoryState(
            rootId = rootId,
            folders = folders,
            loaded = setOf(myOutfitsId),
            libraryRootId = libraryRootId,
            libraryOwnerId = libraryOwnerId,
        )

        val matched = McpSessionBridgeImpl.resolveOutfitFolderByQuery(inv, myOutfitsId, "Club")
        assertNotNull(matched)
        assertEquals(realOutfitId, matched?.id)

        // Never matches My Outfits container itself.
        assertNull(McpSessionBridgeImpl.resolveOutfitFolderByQuery(inv, myOutfitsId, "My Outfits"))
        // Never matches Trash, COF, Library, or Clothing folders when no My Outfits folder matches.
        assertNull(McpSessionBridgeImpl.resolveOutfitFolderByQuery(inv, myOutfitsId, "Trash"))
        assertNull(McpSessionBridgeImpl.resolveOutfitFolderByQuery(inv, myOutfitsId, "Current Outfit"))
        assertNull(McpSessionBridgeImpl.resolveOutfitFolderByQuery(inv, myOutfitsId, "Library"))
        assertNull(McpSessionBridgeImpl.resolveOutfitFolderByQuery(inv, myOutfitsId, "Clothing"))
    }

    @Test
    fun `resolveOutfitFolderByQuery prefers exact case-insensitive match over substring match`() {
        val partialId = UUID.fromString("00000000-0000-0000-0000-000000000201")
        val exactId = UUID.fromString("00000000-0000-0000-0000-000000000202")
        val folders = baseFolders().toMutableMap().apply {
            put(partialId, folder(partialId, myOutfitsId, "Casual Friday", typeDefault = 47))
            put(exactId, folder(exactId, myOutfitsId, "casual", typeDefault = 47))
        }
        val inv = InventoryState(
            rootId = rootId,
            folders = folders,
            loaded = setOf(myOutfitsId),
        )

        val matched = McpSessionBridgeImpl.resolveOutfitFolderByQuery(inv, myOutfitsId, "CASUAL")
        assertEquals(exactId, matched?.id)
    }

    @Test
    fun `resolvePersonalItemByQuery excludes Trash, Trash link targets, COF links, and Library items`() {
        val trashItemId = UUID.fromString("00000000-0000-0000-0000-000000000301")
        val linkToTrashId = UUID.fromString("00000000-0000-0000-0000-000000000302")
        val cofLinkId = UUID.fromString("00000000-0000-0000-0000-000000000303")
        val libraryItemId = UUID.fromString("00000000-0000-0000-0000-000000000304")
        val orphanLibraryItemId = UUID.fromString("00000000-0000-0000-0000-000000000305")
        val orphanFolderId = UUID.fromString("00000000-0000-0000-0000-000000000399")
        val validItemId = UUID.fromString("00000000-0000-0000-0000-000000000306")

        val inv = InventoryState(
            rootId = rootId,
            folders = baseFolders(),
            items = linkedMapOf(
                trashId to listOf(item(trashItemId, trashId, "Jacket")),
                cofId to listOf(item(cofLinkId, cofId, "Jacket", assetType = 24, assetId = validItemId)),
                libraryRootId to listOf(item(libraryItemId, libraryRootId, "Jacket", ownerId = libraryOwnerId)),
                orphanFolderId to listOf(item(orphanLibraryItemId, orphanFolderId, "Jacket", ownerId = libraryOwnerId)),
                clothingId to listOf(
                    item(linkToTrashId, clothingId, "Jacket", assetType = 24, assetId = trashItemId),
                    item(validItemId, clothingId, "Denim Jacket"),
                ),
            ),
            libraryRootId = libraryRootId,
            libraryOwnerId = libraryOwnerId,
        )

        val matched = McpSessionBridgeImpl.resolvePersonalItemByQuery(inv, "Jacket")
        assertNotNull(matched)
        assertEquals(validItemId, matched?.id)
    }

    @Test
    fun `resolvePersonalItemByQuery ranks exact match before substring and prefers worn items for detach`() {
        val substringItemId = UUID.fromString("00000000-0000-0000-0000-000000000401")
        val exactUnwornItemId = UUID.fromString("00000000-0000-0000-0000-000000000402")
        val wornSubstringItemId = UUID.fromString("00000000-0000-0000-0000-000000000403")
        val wornLinkId = UUID.fromString("00000000-0000-0000-0000-000000000404")
        val wornTargetId = UUID.fromString("00000000-0000-0000-0000-000000000405")

        val inv = InventoryState(
            rootId = rootId,
            folders = baseFolders(),
            items = linkedMapOf(
                clothingId to listOf(
                    item(substringItemId, clothingId, "Black Boots"),
                    item(exactUnwornItemId, clothingId, "Boots"),
                    item(wornSubstringItemId, clothingId, "Red Boots"),
                    item(wornLinkId, clothingId, "Boots", assetType = 24, assetId = wornTargetId),
                ),
            ),
        )

        // Without worn preference (wear_item), exact match wins over substring.
        val wearPick = McpSessionBridgeImpl.resolvePersonalItemByQuery(inv, "boots")
        assertEquals(exactUnwornItemId, wearPick?.id)

        // With worn preference (detach_item), worn item wins over unworn exact match.
        val detachWornSubstring = McpSessionBridgeImpl.resolvePersonalItemByQuery(
            inv = inv,
            query = "boots",
            preferredWornItemIds = setOf(wornSubstringItemId),
        )
        assertEquals(wornSubstringItemId, detachWornSubstring?.id)

        // When both an exact worn link and a substring worn item match, exact worn wins.
        val detachWornExact = McpSessionBridgeImpl.resolvePersonalItemByQuery(
            inv = inv,
            query = "boots",
            preferredWornItemIds = setOf(wornSubstringItemId, wornTargetId),
        )
        assertEquals(wornLinkId, detachWornExact?.id)
    }

    @Test
    fun `resolveDetachItemByQuery includes non-folder-link COF items, prefers worn COF over unworn personal, and prefers personal over COF when tied`() {
        val trashItemId = UUID.fromString("00000000-0000-0000-0000-000000000411")
        val cofTrashLinkId = UUID.fromString("00000000-0000-0000-0000-000000000412")
        val cofFolderLinkId = UUID.fromString("00000000-0000-0000-0000-000000000413")
        val cofItemLinkId = UUID.fromString("00000000-0000-0000-0000-000000000414")
        val wornTargetId = UUID.fromString("00000000-0000-0000-0000-000000000415")
        val unwornPersonalId = UUID.fromString("00000000-0000-0000-0000-000000000416")
        val libraryItemId = UUID.fromString("00000000-0000-0000-0000-000000000417")
        val outfitFolderId = UUID.fromString("00000000-0000-0000-0000-000000000418")

        val folders = baseFolders().toMutableMap().apply {
            put(outfitFolderId, folder(outfitFolderId, myOutfitsId, "Jacket", typeDefault = 47))
        }
        val inv = InventoryState(
            rootId = rootId,
            folders = folders,
            items = linkedMapOf(
                trashId to listOf(item(trashItemId, trashId, "Jacket")),
                libraryRootId to listOf(item(libraryItemId, libraryRootId, "Jacket", ownerId = libraryOwnerId)),
                cofId to listOf(
                    item(cofTrashLinkId, cofId, "Jacket", assetType = ViewerSession.AT_LINK, assetId = trashItemId),
                    item(cofFolderLinkId, cofId, "Jacket", assetType = ViewerSession.AT_LINK_FOLDER, assetId = outfitFolderId),
                    item(cofItemLinkId, cofId, "Jacket", assetType = ViewerSession.AT_LINK, assetId = wornTargetId),
                ),
                clothingId to listOf(
                    item(unwornPersonalId, clothingId, "Jacket"),
                ),
            ),
            loaded = setOf(cofId, clothingId),
            libraryRootId = libraryRootId,
            libraryOwnerId = libraryOwnerId,
        )

        // Worn COF link wins over unworn personal item with the same exact name.
        val wornCofPick = McpSessionBridgeImpl.resolveDetachItemByQuery(
            inv = inv,
            query = "Jacket",
            preferredWornItemIds = setOf(wornTargetId),
        )
        assertEquals(cofItemLinkId, wornCofPick?.id)

        // When both personal item and COF link are worn (or tied), personal item wins for stable selection.
        val personalPreferred = McpSessionBridgeImpl.resolveDetachItemByQuery(
            inv = inv,
            query = "Jacket",
            preferredWornItemIds = setOf(unwornPersonalId, wornTargetId),
        )
        assertEquals(unwornPersonalId, personalPreferred?.id)

        // AT_LINK_FOLDER entries inside COF never match detach item queries.
        val folderOnlyInv = InventoryState(
            rootId = rootId,
            folders = folders,
            items = linkedMapOf(
                cofId to listOf(
                    item(cofFolderLinkId, cofId, "Base Outfit", assetType = ViewerSession.AT_LINK_FOLDER, assetId = outfitFolderId),
                ),
            ),
            loaded = setOf(cofId),
        )
        assertNull(McpSessionBridgeImpl.resolveDetachItemByQuery(folderOnlyInv, "Base Outfit"))
    }

    @Test
    fun `detach_item resolves COF-only worn item on cold start while wear_item keeps excluding COF`() = runBlocking {
        val cofLinkId = UUID.fromString("00000000-0000-0000-0000-000000000421")
        val wornTargetId = UUID.fromString("00000000-0000-0000-0000-000000000422")
        val cofLink = item(cofLinkId, cofId, "Cyber Visor", assetType = ViewerSession.AT_LINK, assetId = wornTargetId)
        val inv = InventoryState(
            rootId = rootId,
            folders = baseFolders(),
            items = linkedMapOf(cofId to listOf(cofLink)),
            loaded = setOf(cofId),
        )
        val detachedItems = mutableListOf<InventoryItem>()
        val fetched = mutableListOf<UUID>()

        val detachRes = McpSessionBridgeImpl.executeWearOrDetachInventory(
            arguments = buildJsonObject {
                put("action", "detach_item")
                put("query", "Visor")
            },
            isConnected = { true },
            inventory = { inv },
            myOutfitsFolderId = { myOutfitsId },
            wornItemIds = { setOf(wornTargetId) },
            fetchFolder = { fetched += it },
            wearOutfitFolder = { _, _ -> OutfitActionResult.Success() },
            attachItem = { OutfitActionResult.Success() },
            takeOffOrDetachItem = {
                detachedItems += it
                OutfitActionResult.Success()
            },
            resolveAttachmentPointName = { null },
            detachItemById = { _, _ -> OutfitActionResult.Success() },
        )
        assertFalse(detachRes.isError)
        assertEquals(listOf(cofLink), detachedItems)
        assertTrue("Loaded COF should not be refetched", fetched.isEmpty())
        assertTrue(detachRes.text.contains("Cyber Visor"))

        val wearRes = McpSessionBridgeImpl.executeWearOrDetachInventory(
            arguments = buildJsonObject {
                put("action", "wear_item")
                put("query", "Visor")
            },
            isConnected = { true },
            inventory = { inv },
            myOutfitsFolderId = { myOutfitsId },
            wornItemIds = { setOf(wornTargetId) },
            fetchFolder = { fetched += it },
            wearOutfitFolder = { _, _ -> OutfitActionResult.Success() },
            attachItem = { OutfitActionResult.Success() },
            takeOffOrDetachItem = { OutfitActionResult.Success() },
            resolveAttachmentPointName = { null },
            detachItemById = { _, _ -> OutfitActionResult.Success() },
        )
        assertTrue("wear_item must remain scoped to non-COF personal inventory", wearRes.isError)
    }

    @Test
    fun `detach_item prefetches unloaded COF on demand when no worn item matches`() = runBlocking {
        val unwornPersonalId = UUID.fromString("00000000-0000-0000-0000-000000000431")
        val cofLinkId = UUID.fromString("00000000-0000-0000-0000-000000000432")
        val wornTargetId = UUID.fromString("00000000-0000-0000-0000-000000000433")
        val cofLink = item(cofLinkId, cofId, "Sneakers", assetType = ViewerSession.AT_LINK, assetId = wornTargetId)

        // Scenario 1: Personal folders are completely unloaded and COF is unloaded.
        var emptyInv = InventoryState(
            rootId = rootId,
            folders = baseFolders(),
            loaded = emptySet(),
        )
        val fetchedCold = mutableListOf<UUID>()
        val detachedCold = mutableListOf<InventoryItem>()
        val coldRes = McpSessionBridgeImpl.executeWearOrDetachInventory(
            arguments = buildJsonObject {
                put("action", "detach_item")
                put("query", "Sneakers")
            },
            isConnected = { true },
            inventory = { emptyInv },
            myOutfitsFolderId = { myOutfitsId },
            wornItemIds = { setOf(wornTargetId) },
            fetchFolder = { id ->
                fetchedCold += id
                emptyInv = emptyInv.copy(
                    items = emptyInv.items + (cofId to listOf(cofLink)),
                    loaded = emptyInv.loaded + id,
                )
            },
            wearOutfitFolder = { _, _ -> OutfitActionResult.Success() },
            attachItem = { OutfitActionResult.Success() },
            takeOffOrDetachItem = {
                detachedCold += it
                OutfitActionResult.Success()
            },
            resolveAttachmentPointName = { null },
            detachItemById = { _, _ -> OutfitActionResult.Success() },
        )
        assertFalse(coldRes.isError)
        assertEquals(listOf(cofId), fetchedCold)
        assertEquals(listOf(cofLink), detachedCold)

        // Scenario 2: An unworn personal item matches, but COF is unloaded and contains the worn item.
        var personalInv = InventoryState(
            rootId = rootId,
            folders = baseFolders(),
            items = linkedMapOf(clothingId to listOf(item(unwornPersonalId, clothingId, "Sneakers"))),
            loaded = setOf(clothingId),
        )
        val fetchedMixed = mutableListOf<UUID>()
        val detachedMixed = mutableListOf<InventoryItem>()
        val mixedRes = McpSessionBridgeImpl.executeWearOrDetachInventory(
            arguments = buildJsonObject {
                put("action", "detach_item")
                put("query", "Sneakers")
            },
            isConnected = { true },
            inventory = { personalInv },
            myOutfitsFolderId = { myOutfitsId },
            wornItemIds = { setOf(wornTargetId) },
            fetchFolder = { id ->
                fetchedMixed += id
                personalInv = personalInv.copy(
                    items = personalInv.items + (cofId to listOf(cofLink)),
                    loaded = personalInv.loaded + id,
                )
            },
            wearOutfitFolder = { _, _ -> OutfitActionResult.Success() },
            attachItem = { OutfitActionResult.Success() },
            takeOffOrDetachItem = {
                detachedMixed += it
                OutfitActionResult.Success()
            },
            resolveAttachmentPointName = { null },
            detachItemById = { _, _ -> OutfitActionResult.Success() },
        )
        assertFalse(mixedRes.isError)
        assertEquals(listOf(cofId), fetchedMixed)
        assertEquals(listOf(cofLink), detachedMixed)
    }

    @Test
    fun `detach_item propagates CancellationException during COF prefetch and falls back cleanly on fetch errors`() = runBlocking {
        val invUnloaded = InventoryState(
            rootId = rootId,
            folders = baseFolders(),
            loaded = emptySet(),
        )

        var fetchCancelled = false
        try {
            val _ = McpSessionBridgeImpl.executeWearOrDetachInventory(
                arguments = buildJsonObject {
                    put("action", "detach_item")
                    put("query", "Jacket")
                },
                isConnected = { true },
                inventory = { invUnloaded },
                myOutfitsFolderId = { myOutfitsId },
                wornItemIds = { emptySet() },
                fetchFolder = { throw CancellationException("cancelled cof fetch") },
                wearOutfitFolder = { _, _ -> OutfitActionResult.Success() },
                attachItem = { OutfitActionResult.Success() },
                takeOffOrDetachItem = { OutfitActionResult.Success() },
                resolveAttachmentPointName = { null },
                detachItemById = { _, _ -> OutfitActionResult.Success() },
            )
        } catch (_: CancellationException) {
            fetchCancelled = true
        }
        assertTrue("CancellationException during COF fetch must propagate", fetchCancelled)

        val errorRes = McpSessionBridgeImpl.executeWearOrDetachInventory(
            arguments = buildJsonObject {
                put("action", "detach_item")
                put("query", "Jacket")
            },
            isConnected = { true },
            inventory = { invUnloaded },
            myOutfitsFolderId = { myOutfitsId },
            wornItemIds = { emptySet() },
            fetchFolder = { throw IllegalStateException("COF timed out") },
            wearOutfitFolder = { _, _ -> OutfitActionResult.Success() },
            attachItem = { OutfitActionResult.Success() },
            takeOffOrDetachItem = { OutfitActionResult.Success() },
            resolveAttachmentPointName = { null },
            detachItemById = { _, _ -> OutfitActionResult.Success() },
        )
        assertTrue(errorRes.isError)
        assertEquals("COF timed out", errorRes.text)
    }

    @Test
    fun `wear_outfit cold-start with folderUuid fetches My Outfits on demand and delegates to wearOutfitFolderResult`() = runBlocking {
        val outfitId = UUID.fromString("00000000-0000-0000-0000-000000000501")
        var currentInv = InventoryState(
            rootId = rootId,
            folders = baseFolders(),
            loaded = emptySet(),
        )
        val fetchedFolders = mutableListOf<UUID>()
        val wornCalls = mutableListOf<Pair<UUID, Boolean>>()

        val result = McpSessionBridgeImpl.executeWearOrDetachInventory(
            arguments = buildJsonObject {
                put("action", "wear_outfit")
                put("folderUuid", outfitId.toString())
                put("query", "Evening")
                put("replaceOutfit", true)
            },
            isConnected = { true },
            inventory = { currentInv },
            myOutfitsFolderId = { myOutfitsId },
            wornItemIds = { emptySet() },
            fetchFolder = { id ->
                fetchedFolders += id
                // Even if outfitId is not yet in inv.folders after My Outfits fetch, fallback still works.
                currentInv = currentInv.copy(loaded = currentInv.loaded + id)
            },
            wearOutfitFolder = { id, replace ->
                wornCalls += id to replace
                OutfitActionResult.Success(itemCount = 4)
            },
            attachItem = { OutfitActionResult.Success() },
            takeOffOrDetachItem = { OutfitActionResult.Success() },
            resolveAttachmentPointName = { null },
            detachItemById = { _, _ -> OutfitActionResult.Success() },
        )

        assertFalse(result.isError)
        assertEquals(listOf(myOutfitsId), fetchedFolders)
        assertEquals(listOf(outfitId to true), wornCalls)
        assertTrue(result.text.contains("Evening"))
    }

    @Test
    fun `wear_outfit with folderUuid rejects Trash and Current Outfit immediately without fetching`() = runBlocking {
        val trashChildId = UUID.fromString("00000000-0000-0000-0000-000000000601")
        val folders = baseFolders().toMutableMap().apply {
            put(trashChildId, folder(trashChildId, trashId, "Old Outfit", typeDefault = 47))
        }
        val inv = InventoryState(rootId = rootId, folders = folders, loaded = emptySet())
        val fetched = mutableListOf<UUID>()
        val worn = mutableListOf<UUID>()

        for (blockedId in listOf(trashId, trashChildId, cofId)) {
            val res = McpSessionBridgeImpl.executeWearOrDetachInventory(
                arguments = buildJsonObject {
                    put("action", "wear_outfit")
                    put("folderUuid", blockedId.toString())
                },
                isConnected = { true },
                inventory = { inv },
                myOutfitsFolderId = { myOutfitsId },
                wornItemIds = { emptySet() },
                fetchFolder = { fetched += it },
                wearOutfitFolder = { id, _ ->
                    worn += id
                    OutfitActionResult.Success()
                },
                attachItem = { OutfitActionResult.Success() },
                takeOffOrDetachItem = { OutfitActionResult.Success() },
                resolveAttachmentPointName = { null },
                detachItemById = { _, _ -> OutfitActionResult.Success() },
            )
            assertTrue("Expected error for blocked folder $blockedId", res.isError)
        }
        assertTrue("Must not fetch My Outfits for rejected folderUuid", fetched.isEmpty())
        assertTrue("Must not call wearOutfitFolderResult for rejected folderUuid", worn.isEmpty())
    }

    @Test
    fun `wear_outfit with query fetches My Outfits on demand and surfaces OutfitActionResult errors`() = runBlocking {
        val outfitId = UUID.fromString("00000000-0000-0000-0000-000000000701")
        val trashOutfitId = UUID.fromString("00000000-0000-0000-0000-000000000702")
        var currentInv = InventoryState(
            rootId = rootId,
            folders = baseFolders().toMutableMap().apply {
                put(trashOutfitId, folder(trashOutfitId, trashId, "Formal", typeDefault = 47))
            },
            loaded = emptySet(),
        )
        val fetched = mutableListOf<UUID>()

        val result = McpSessionBridgeImpl.executeWearOrDetachInventory(
            arguments = buildJsonObject {
                put("action", "wear_outfit")
                put("query", "Formal")
                put("replaceOutfit", false)
            },
            isConnected = { true },
            inventory = { currentInv },
            myOutfitsFolderId = { myOutfitsId },
            wornItemIds = { emptySet() },
            fetchFolder = { id ->
                fetched += id
                val updatedFolders = currentInv.folders.toMutableMap().apply {
                    put(outfitId, folder(outfitId, myOutfitsId, "Formal", typeDefault = 47))
                }
                currentInv = currentInv.copy(folders = updatedFolders, loaded = currentInv.loaded + id)
            },
            wearOutfitFolder = { id, replace ->
                assertEquals(outfitId, id)
                assertFalse(replace)
                OutfitActionResult.BlockedByRlva("Outfit change blocked by RLVa @remoutfit lock.")
            },
            attachItem = { OutfitActionResult.Success() },
            takeOffOrDetachItem = { OutfitActionResult.Success() },
            resolveAttachmentPointName = { null },
            detachItemById = { _, _ -> OutfitActionResult.Success() },
        )

        assertEquals(listOf(myOutfitsId), fetched)
        assertTrue(result.isError)
        assertEquals("Outfit change blocked by RLVa @remoutfit lock.", result.text)
    }

    @Test
    fun `wear_item and detach_item surface exact OutfitActionResult user messages`() = runBlocking {
        val jacketId = UUID.fromString("00000000-0000-0000-0000-000000000801")
        val inv = InventoryState(
            rootId = rootId,
            folders = baseFolders(),
            items = linkedMapOf(
                clothingId to listOf(item(jacketId, clothingId, "Leather Jacket")),
            ),
        )

        val wearRes = McpSessionBridgeImpl.executeWearOrDetachInventory(
            arguments = buildJsonObject {
                put("action", "wear_item")
                put("query", "Leather Jacket")
            },
            isConnected = { true },
            inventory = { inv },
            myOutfitsFolderId = { myOutfitsId },
            wornItemIds = { emptySet() },
            fetchFolder = {},
            wearOutfitFolder = { _, _ -> OutfitActionResult.Success() },
            attachItem = { OutfitActionResult.BlockedByRlva("Attachment locked by RLVa @addattach.") },
            takeOffOrDetachItem = { OutfitActionResult.Success() },
            resolveAttachmentPointName = { null },
            detachItemById = { _, _ -> OutfitActionResult.Success() },
        )
        assertTrue(wearRes.isError)
        assertEquals("Attachment locked by RLVa @addattach.", wearRes.text)

        val detachRes = McpSessionBridgeImpl.executeWearOrDetachInventory(
            arguments = buildJsonObject {
                put("action", "detach_item")
                put("query", "Leather Jacket")
            },
            isConnected = { true },
            inventory = { inv },
            myOutfitsFolderId = { myOutfitsId },
            wornItemIds = { setOf(jacketId) },
            fetchFolder = {},
            wearOutfitFolder = { _, _ -> OutfitActionResult.Success() },
            attachItem = { OutfitActionResult.Success() },
            takeOffOrDetachItem = { OutfitActionResult.MandatoryBodyPart(WearableType.SHAPE) },
            resolveAttachmentPointName = { null },
            detachItemById = { _, _ -> OutfitActionResult.Success() },
        )
        assertTrue(detachRes.isError)
        assertEquals("Cannot remove required Shape without a replacement.", detachRes.text)
    }

    @Test
    fun `wear_outfit propagates CancellationException during on-demand fetch and outfit mutation`() = runBlocking {
        val outfitId = UUID.fromString("00000000-0000-0000-0000-000000000901")
        val invUnloaded = InventoryState(rootId = rootId, folders = baseFolders(), loaded = emptySet())

        var fetchCancelled = false
        try {
            val _ = McpSessionBridgeImpl.executeWearOrDetachInventory(
                arguments = buildJsonObject {
                    put("action", "wear_outfit")
                    put("query", "Evening")
                },
                isConnected = { true },
                inventory = { invUnloaded },
                myOutfitsFolderId = { myOutfitsId },
                wornItemIds = { emptySet() },
                fetchFolder = { throw CancellationException("cancelled fetch") },
                wearOutfitFolder = { _, _ -> OutfitActionResult.Success() },
                attachItem = { OutfitActionResult.Success() },
                takeOffOrDetachItem = { OutfitActionResult.Success() },
                resolveAttachmentPointName = { null },
                detachItemById = { _, _ -> OutfitActionResult.Success() },
            )
        } catch (_: CancellationException) {
            fetchCancelled = true
        }
        assertTrue("CancellationException during My Outfits fetch must propagate", fetchCancelled)

        val invLoaded = InventoryState(
            rootId = rootId,
            folders = baseFolders().toMutableMap().apply {
                put(outfitId, folder(outfitId, myOutfitsId, "Evening", typeDefault = 47))
            },
            loaded = setOf(myOutfitsId),
        )
        var wearCancelled = false
        try {
            val _ = McpSessionBridgeImpl.executeWearOrDetachInventory(
                arguments = buildJsonObject {
                    put("action", "wear_outfit")
                    put("folderUuid", outfitId.toString())
                },
                isConnected = { true },
                inventory = { invLoaded },
                myOutfitsFolderId = { myOutfitsId },
                wornItemIds = { emptySet() },
                fetchFolder = {},
                wearOutfitFolder = { _, _ -> throw CancellationException("cancelled wear") },
                attachItem = { OutfitActionResult.Success() },
                takeOffOrDetachItem = { OutfitActionResult.Success() },
                resolveAttachmentPointName = { null },
                detachItemById = { _, _ -> OutfitActionResult.Success() },
            )
        } catch (_: CancellationException) {
            wearCancelled = true
        }
        assertTrue("CancellationException during wearOutfitFolderResult must propagate", wearCancelled)
    }

    @Test
    @Suppress("UNCHECKED_CAST")
    fun `wear_item bridge helper attaches with add flag, preserves BoM layers, and bypasses RLVa removal locks`() = runBlocking {
        val noopHttp = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(500, ByteArray(0))
        }
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val receiver = DatagramSocket(0).apply { soTimeout = 2_000 }
        val session = ViewerSession(noopHttp, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
        val circuit = Circuit(
            scope = scope,
            remote = InetSocketAddress("127.0.0.1", receiver.localPort),
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        try {
            val stateField = ViewerSession::class.java.getDeclaredField("_state")
            stateField.isAccessible = true
            (stateField.get(session) as MutableStateFlow<ConnectionState>).value = ConnectionState.CONNECTED

            val agentField = ViewerSession::class.java.getDeclaredField("agentIdBacking")
            agentField.isAccessible = true
            agentField.set(session, UUID.randomUUID())

            val sessionField = ViewerSession::class.java.getDeclaredField("sessionIdBacking")
            sessionField.isAccessible = true
            sessionField.set(session, UUID.randomUUID())

            circuit.start()
            val circuitField = ViewerSession::class.java.getDeclaredField("circuit")
            circuitField.isAccessible = true
            circuitField.set(session, circuit)

            val existingTatId = UUID.fromString("00000000-0000-0000-0000-000000000950")
            val newTatId = UUID.fromString("00000000-0000-0000-0000-000000000951")
            val meshId = UUID.fromString("00000000-0000-0000-0000-000000000952")
            val existingTat = InventoryItem(
                id = existingTatId,
                parentId = clothingId,
                name = "BoM Base Tattoo",
                assetType = 5,
                invType = 18,
                description = "",
                assetId = UUID.randomUUID(),
                flags = WearableType.TATTOO.code,
            )
            val newTat = InventoryItem(
                id = newTatId,
                parentId = clothingId,
                name = "BoM Eyeliner",
                assetType = 5,
                invType = 18,
                description = "",
                assetId = UUID.randomUUID(),
                flags = WearableType.TATTOO.code,
            )
            val meshItem = InventoryItem(
                id = meshId,
                parentId = clothingId,
                name = "Mesh Earring",
                assetType = 49,
                invType = 22,
                description = "",
                assetId = UUID.randomUUID(),
            )
            val inv = InventoryState(
                rootId = rootId,
                folders = baseFolders(),
                items = linkedMapOf(clothingId to listOf(existingTat, newTat, meshItem)),
            )

            val invField = ViewerSession::class.java.getDeclaredField("_inventory")
            invField.isAccessible = true
            (invField.get(session) as MutableStateFlow<InventoryState>).value = inv

            val storeField = ViewerSession::class.java.getDeclaredField("wornWearablesStore")
            storeField.isAccessible = true
            val store = storeField.get(session)
            val syncedField = store.javaClass.getDeclaredField("wearablesSyncedFromServer")
            syncedField.isAccessible = true
            syncedField.setBoolean(store, true)

            assertTrue(session.wearItemResult(existingTat, replace = false) is OutfitActionResult.Success)
            assertEquals(
                listOf(existingTatId),
                session.wornWearables.value[WearableType.TATTOO]?.map { it.itemId },
            )

            session.rlva.enabled = true
            val relayId = UUID.randomUUID()
            val _ = session.rlva.processCommand(relayId, "RLV Relay", "@remattach=n")
            val _ = session.rlva.processCommand(relayId, "RLV Relay", "@remoutfit=n")

            val attachResult = McpSessionBridgeImpl.executeWearOrDetachInventory(
                arguments = buildJsonObject {
                    put("action", "wear_item")
                    put("itemUuid", meshId.toString())
                },
                isConnected = { session.state.value == ConnectionState.CONNECTED },
                inventory = { session.inventory.value },
                myOutfitsFolderId = { myOutfitsId },
                wornItemIds = { emptySet() },
                fetchFolder = {},
                wearOutfitFolder = { _, _ -> OutfitActionResult.Success() },
                attachItem = { item -> McpSessionBridgeImpl.attachInventoryItemForMcpWear(session, item) },
                takeOffOrDetachItem = { OutfitActionResult.Success() },
                resolveAttachmentPointName = { null },
                detachItemById = { _, _ -> OutfitActionResult.Success() },
            )
            assertFalse("Expected wear_item to succeed under @remattach=n: ${attachResult.text}", attachResult.isError)

            val buf = ByteArray(2048)
            var sentAttachPt: Int? = null
            var sentItemId: UUID? = null
            repeat(5) {
                if (sentAttachPt != null) return@repeat
                val pkt = DatagramPacket(buf, buf.size)
                receiver.receive(pkt)
                val decoded = PacketCodec.decode(pkt.data, pkt.length)
                if (decoded.messageId == Msg.RezSingleAttachmentFromInv) {
                    val reader = WireReader(decoded.body)
                    reader.uuid() // agentId
                    reader.uuid() // sessionId
                    sentItemId = reader.uuid()
                    reader.uuid() // ownerId
                    sentAttachPt = reader.u8()
                }
            }
            assertEquals(meshId, sentItemId)
            assertEquals(Messages.ATTACHMENT_ADD_FLAG, sentAttachPt)

            val bomResult = McpSessionBridgeImpl.executeWearOrDetachInventory(
                arguments = buildJsonObject {
                    put("action", "wear_item")
                    put("itemUuid", newTatId.toString())
                },
                isConnected = { session.state.value == ConnectionState.CONNECTED },
                inventory = { session.inventory.value },
                myOutfitsFolderId = { myOutfitsId },
                wornItemIds = { emptySet() },
                fetchFolder = {},
                wearOutfitFolder = { _, _ -> OutfitActionResult.Success() },
                attachItem = { item -> McpSessionBridgeImpl.attachInventoryItemForMcpWear(session, item) },
                takeOffOrDetachItem = { OutfitActionResult.Success() },
                resolveAttachmentPointName = { null },
                detachItemById = { _, _ -> OutfitActionResult.Success() },
            )
            assertFalse("Expected BoM wear_item to succeed under @remoutfit=n: ${bomResult.text}", bomResult.isError)
            assertEquals(
                listOf(existingTatId, newTatId),
                session.wornWearables.value[WearableType.TATTOO]?.map { it.itemId },
            )
        } finally {
            circuit.close()
            receiver.close()
            scope.cancel()
        }
    }

    @Test
    fun `resolvePersonalItemByQuery skips non-wearables, non-COF folder links, and links to non-wearables in mixed folders`() {
        val notecardId = UUID.fromString("00000000-0000-0000-0000-000000001001")
        val textureId = UUID.fromString("00000000-0000-0000-0000-000000001002")
        val landmarkId = UUID.fromString("00000000-0000-0000-0000-000000001003")
        val animationId = UUID.fromString("00000000-0000-0000-0000-000000001004")
        val folderLinkId = UUID.fromString("00000000-0000-0000-0000-000000001005")
        val linkToNotecardId = UUID.fromString("00000000-0000-0000-0000-000000001006")
        val unloadedNotecardLinkId = UUID.fromString("00000000-0000-0000-0000-000000001007")
        val wearableShirtId = UUID.fromString("00000000-0000-0000-0000-000000001008")
        val bodypartShapeId = UUID.fromString("00000000-0000-0000-0000-000000001009")
        val meshHatId = UUID.fromString("00000000-0000-0000-0000-000000001010")
        val missingTargetId = UUID.fromString("00000000-0000-0000-0000-000000001099")

        val inv = InventoryState(
            rootId = rootId,
            folders = baseFolders(),
            items = linkedMapOf(
                clothingId to listOf(
                    // Exact-name non-wearables that would previously outrank the substring wearable.
                    item(notecardId, clothingId, "Gala", assetType = 7),
                    item(textureId, clothingId, "Gala", assetType = 0),
                    item(landmarkId, clothingId, "Gala", assetType = 3),
                    item(animationId, clothingId, "Gala", assetType = 20),
                    item(folderLinkId, clothingId, "Gala", assetType = ViewerSession.AT_LINK_FOLDER, assetId = myOutfitsId),
                    item(linkToNotecardId, clothingId, "Gala", assetType = ViewerSession.AT_LINK, assetId = notecardId),
                    item(unloadedNotecardLinkId, clothingId, "Gala", assetType = ViewerSession.AT_LINK, assetId = missingTargetId, invType = 7),
                    // Confirmed wearable/attachable candidates across clothing (5), bodypart (13), and mesh (49).
                    item(wearableShirtId, clothingId, "Gala Shirt", assetType = 5, invType = 18),
                    item(bodypartShapeId, clothingId, "Classic Shape", assetType = 13, invType = 18),
                    item(meshHatId, clothingId, "Velvet Hat", assetType = 49, invType = 22),
                ),
            ),
        )

        assertEquals(wearableShirtId, McpSessionBridgeImpl.resolvePersonalItemByQuery(inv, "Gala")?.id)
        assertEquals(wearableShirtId, McpSessionBridgeImpl.resolveDetachItemByQuery(inv, "Gala")?.id)
        assertEquals(bodypartShapeId, McpSessionBridgeImpl.resolvePersonalItemByQuery(inv, "Classic Shape")?.id)
        assertEquals(meshHatId, McpSessionBridgeImpl.resolvePersonalItemByQuery(inv, "Velvet Hat")?.id)
    }

    @Test
    fun `resolvePersonalItemByQuery ranks confirmed wearables ahead of unresolved AT_LINK while keeping unloaded links eligible`() {
        val unresolvedLinkId = UUID.fromString("00000000-0000-0000-0000-000000001101")
        val confirmedClothingId = UUID.fromString("00000000-0000-0000-0000-000000001102")
        val unloadedWearableLinkId = UUID.fromString("00000000-0000-0000-0000-000000001103")
        val missingTargetA = UUID.fromString("00000000-0000-0000-0000-000000001191")
        val missingTargetB = UUID.fromString("00000000-0000-0000-0000-000000001192")

        // Unresolved AT_LINK has a smaller UUID and earlier lexicographical name, but confirmed wearable wins.
        val mixedInv = InventoryState(
            rootId = rootId,
            folders = baseFolders(),
            items = linkedMapOf(
                clothingId to listOf(
                    item(unresolvedLinkId, clothingId, "Alpha Scarf", assetType = ViewerSession.AT_LINK, assetId = missingTargetA, invType = ViewerSession.AT_LINK),
                    item(confirmedClothingId, clothingId, "Zeta Scarf", assetType = 5, invType = 18),
                ),
            ),
        )
        assertEquals(confirmedClothingId, McpSessionBridgeImpl.resolvePersonalItemByQuery(mixedInv, "Scarf")?.id)

        // When only an unloaded wearable link (invType = 18) or unresolved AT_LINK exists, it still matches.
        val unloadedOnlyInv = InventoryState(
            rootId = rootId,
            folders = baseFolders(),
            items = linkedMapOf(
                clothingId to listOf(
                    item(unloadedWearableLinkId, clothingId, "Silk Scarf", assetType = ViewerSession.AT_LINK, assetId = missingTargetB, invType = 18),
                ),
            ),
        )
        assertEquals(unloadedWearableLinkId, McpSessionBridgeImpl.resolvePersonalItemByQuery(unloadedOnlyInv, "Scarf")?.id)

        val unresolvedOnlyInv = InventoryState(
            rootId = rootId,
            folders = baseFolders(),
            items = linkedMapOf(
                clothingId to listOf(
                    item(unresolvedLinkId, clothingId, "Mystery Scarf", assetType = ViewerSession.AT_LINK, assetId = missingTargetA, invType = ViewerSession.AT_LINK),
                ),
            ),
        )
        assertEquals(unresolvedLinkId, McpSessionBridgeImpl.resolvePersonalItemByQuery(unresolvedOnlyInv, "Scarf")?.id)
    }

    @Test
    fun `non-wearable-only query returns not found while explicit itemUuid still delegates to attachItem`() = runBlocking {
        val notecardId = UUID.fromString("00000000-0000-0000-0000-000000001201")
        val textureId = UUID.fromString("00000000-0000-0000-0000-000000001202")
        val folderLinkId = UUID.fromString("00000000-0000-0000-0000-000000001203")
        val notecard = item(notecardId, clothingId, "Readme", assetType = 7)
        val inv = InventoryState(
            rootId = rootId,
            folders = baseFolders(),
            items = linkedMapOf(
                clothingId to listOf(
                    notecard,
                    item(textureId, clothingId, "Readme Texture", assetType = 0),
                    item(folderLinkId, clothingId, "Readme Folder", assetType = ViewerSession.AT_LINK_FOLDER, assetId = myOutfitsId),
                ),
            ),
        )

        assertNull(McpSessionBridgeImpl.resolvePersonalItemByQuery(inv, "Readme"))
        assertNull(McpSessionBridgeImpl.resolveDetachItemByQuery(inv, "Readme"))

        val attachedItems = mutableListOf<InventoryItem>()
        val queryWearRes = McpSessionBridgeImpl.executeWearOrDetachInventory(
            arguments = buildJsonObject {
                put("action", "wear_item")
                put("query", "Readme")
            },
            isConnected = { true },
            inventory = { inv },
            myOutfitsFolderId = { myOutfitsId },
            wornItemIds = { emptySet() },
            fetchFolder = {},
            wearOutfitFolder = { _, _ -> OutfitActionResult.Success() },
            attachItem = {
                attachedItems += it
                OutfitActionResult.UnsupportedItem(it.assetType, "\"${it.name}\" cannot be attached.")
            },
            takeOffOrDetachItem = { OutfitActionResult.Success() },
            resolveAttachmentPointName = { null },
            detachItemById = { _, _ -> OutfitActionResult.Success() },
        )
        assertTrue(queryWearRes.isError)
        assertEquals("Matching inventory item not found.", queryWearRes.text)
        assertTrue("Non-wearable query must not invoke attachItem", attachedItems.isEmpty())

        val explicitUuidRes = McpSessionBridgeImpl.executeWearOrDetachInventory(
            arguments = buildJsonObject {
                put("action", "wear_item")
                put("itemUuid", notecardId.toString())
            },
            isConnected = { true },
            inventory = { inv },
            myOutfitsFolderId = { myOutfitsId },
            wornItemIds = { emptySet() },
            fetchFolder = {},
            wearOutfitFolder = { _, _ -> OutfitActionResult.Success() },
            attachItem = {
                attachedItems += it
                OutfitActionResult.UnsupportedItem(it.assetType, "\"${it.name}\" cannot be attached.")
            },
            takeOffOrDetachItem = { OutfitActionResult.Success() },
            resolveAttachmentPointName = { null },
            detachItemById = { _, _ -> OutfitActionResult.Success() },
        )
        assertTrue(explicitUuidRes.isError)
        assertEquals("\"Readme\" cannot be attached.", explicitUuidRes.text)
        assertEquals(listOf(notecard), attachedItems)
    }

    @Test
    fun `executeWearOrDetachInventory blocks wear_item, detach_item, and wear_outfit when canOpenInventory is false`() = runBlocking {
        val sampleItemId = UUID.fromString("00000000-0000-0000-0000-000000001301")
        val sampleFolderId = UUID.fromString("00000000-0000-0000-0000-000000001302")
        val cases = listOf(
            buildJsonObject {
                put("action", "wear_item")
                put("query", "Jacket")
            },
            buildJsonObject {
                put("action", "wear_item")
                put("itemUuid", sampleItemId.toString())
            },
            buildJsonObject {
                put("action", "detach_item")
                put("query", "Jacket")
            },
            buildJsonObject {
                put("action", "detach_item")
                put("itemUuid", sampleItemId.toString())
            },
            buildJsonObject {
                put("action", "wear_outfit")
                put("folderUuid", sampleFolderId.toString())
            },
            buildJsonObject {
                put("action", "wear_outfit")
                put("query", "Casual")
            },
        )

        var inventoryCalls = 0
        var myOutfitsCalls = 0
        var wornIdsCalls = 0
        var fetchFolderCalls = 0
        var wearOutfitCalls = 0
        var attachCalls = 0
        var takeOffCalls = 0
        var resolvePointCalls = 0
        var detachByIdCalls = 0

        for (args in cases) {
            val res = McpSessionBridgeImpl.executeWearOrDetachInventory(
                arguments = args,
                isConnected = { true },
                canOpenInventory = { false },
                inventory = {
                    inventoryCalls++
                    InventoryState(rootId = rootId, folders = baseFolders(), items = emptyMap())
                },
                myOutfitsFolderId = {
                    myOutfitsCalls++
                    myOutfitsId
                },
                wornItemIds = {
                    wornIdsCalls++
                    emptySet()
                },
                fetchFolder = { fetchFolderCalls++ },
                wearOutfitFolder = { _, _ ->
                    wearOutfitCalls++
                    OutfitActionResult.Success()
                },
                attachItem = {
                    attachCalls++
                    OutfitActionResult.Success()
                },
                takeOffOrDetachItem = {
                    takeOffCalls++
                    OutfitActionResult.Success()
                },
                resolveAttachmentPointName = {
                    resolvePointCalls++
                    "Chest"
                },
                detachItemById = { _, _ ->
                    detachByIdCalls++
                    OutfitActionResult.Success()
                },
            )
            assertTrue("Expected error for args=$args", res.isError)
            assertEquals("Inventory access is blocked by active RLVa @showinv restriction.", res.text)
        }

        assertEquals(0, inventoryCalls)
        assertEquals(0, myOutfitsCalls)
        assertEquals(0, wornIdsCalls)
        assertEquals(0, fetchFolderCalls)
        assertEquals(0, wearOutfitCalls)
        assertEquals(0, attachCalls)
        assertEquals(0, takeOffCalls)
        assertEquals(0, resolvePointCalls)
        assertEquals(0, detachByIdCalls)
    }
}

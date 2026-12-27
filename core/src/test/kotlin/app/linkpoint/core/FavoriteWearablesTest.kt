package app.linkpoint.core

import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class FavoriteWearablesTest {

    private fun fakeHttp() = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }

    private fun makeLogin(
        sim: FakeSim,
        folders: List<InventoryFolder>,
        rootId: UUID,
    ): LoginResult = LoginResult(
        agentId = sim.agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = UUID.randomUUID().toString(),
        circuitCode = 142,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = "",
        firstName = "Fav",
        lastName = "Tester",
        regionX = 256_000,
        regionY = 256_256,
        message = "",
        buddies = emptyList(),
        inventoryRootId = rootId.toString(),
        mfaHash = null,
        raw = emptyMap(),
        inventorySkeleton = folders,
    )

    @Test
    fun extractFavoriteWearablesSnapshotResolvesSubfoldersTargetsAndBrokenLinks() {
        val rootId = UUID.randomUUID()
        val firestormId = UUID.randomUUID()
        val wearableFavsId = UUID.randomUUID()
        val hairFolderId = UUID.randomUUID()
        val clothingFolderId = UUID.randomUUID()
        val trashFolderId = UUID.randomUUID()

        val jacketId = UUID.randomUUID()
        val hairId = UUID.randomUUID()
        val trashedShoesId = UUID.randomUUID()
        val missingTargetId = UUID.randomUUID()

        val jacketItem = InventoryItem(
            id = jacketId,
            parentId = clothingFolderId,
            name = "Leather Jacket",
            assetType = 5,
            invType = 18,
            description = "",
            assetId = UUID.randomUUID(),
            creationDate = 100,
        )
        val hairItem = InventoryItem(
            id = hairId,
            parentId = clothingFolderId,
            name = "Midnight Wave Hair",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
            creationDate = 200,
        )
        val trashedShoes = InventoryItem(
            id = trashedShoesId,
            parentId = trashFolderId,
            name = "Old Boots",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
        )

        val jacketLink = InventoryItem(
            id = UUID.randomUUID(),
            parentId = wearableFavsId,
            name = "Leather Jacket",
            assetType = 24,
            invType = 18,
            description = "",
            assetId = jacketId,
            creationDate = 500,
        )
        val hairLink = InventoryItem(
            id = UUID.randomUUID(),
            parentId = hairFolderId,
            name = "Midnight Wave Hair",
            assetType = 24,
            invType = 6,
            description = "",
            assetId = hairId,
            creationDate = 600,
        )
        val brokenMissingLink = InventoryItem(
            id = UUID.randomUUID(),
            parentId = wearableFavsId,
            name = "Deleted Scarf",
            assetType = 24,
            invType = 18,
            description = "",
            assetId = missingTargetId,
            creationDate = 400,
        )
        val brokenTrashedLink = InventoryItem(
            id = UUID.randomUUID(),
            parentId = wearableFavsId,
            name = "Old Boots",
            assetType = 24,
            invType = 6,
            description = "",
            assetId = trashedShoesId,
            creationDate = 300,
        )

        val state = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, Messages.NULL_UUID, "My Inventory", 8, 1),
                firestormId to InventoryFolder(firestormId, rootId, "#Firestorm", -1, 1),
                wearableFavsId to InventoryFolder(wearableFavsId, firestormId, "#Wearable Favorites", -1, 1),
                hairFolderId to InventoryFolder(hairFolderId, wearableFavsId, "Hair", -1, 1),
                clothingFolderId to InventoryFolder(clothingFolderId, rootId, "Clothing", 5, 1),
                trashFolderId to InventoryFolder(trashFolderId, rootId, "Trash", 14, 1),
            ),
            items = mapOf(
                clothingFolderId to listOf(jacketItem, hairItem),
                trashFolderId to listOf(trashedShoes),
                wearableFavsId to listOf(jacketLink, brokenMissingLink, brokenTrashedLink),
                hairFolderId to listOf(hairLink),
            ),
            loaded = setOf(rootId, firestormId, wearableFavsId, hairFolderId, clothingFolderId, trashFolderId),
        )

        val snapshot = state.extractFavoriteWearablesSnapshot()
        assertEquals(firestormId, snapshot.firestormFolderId)
        assertEquals(wearableFavsId, snapshot.rootFolderId)
        assertEquals(listOf("Hair"), snapshot.subfolders.map { it.name })
        assertEquals(4, snapshot.entries.size)
        assertEquals(setOf(jacketId, hairId), snapshot.favoriteTargetIds)

        val byLinkId = snapshot.entries.associateBy { it.linkItem.id }
        assertFalse(byLinkId.getValue(jacketLink.id).isBroken)
        assertEquals(jacketItem, byLinkId.getValue(jacketLink.id).resolvedItem)
        assertEquals("", byLinkId.getValue(jacketLink.id).folderName)

        assertFalse(byLinkId.getValue(hairLink.id).isBroken)
        assertEquals("Hair", byLinkId.getValue(hairLink.id).folderName)

        assertTrue(byLinkId.getValue(brokenMissingLink.id).isBroken)
        assertNull(byLinkId.getValue(brokenMissingLink.id).resolvedItem)

        assertTrue(byLinkId.getValue(brokenTrashedLink.id).isBroken)
        assertNull(byLinkId.getValue(brokenTrashedLink.id).resolvedItem)
    }

    @Test
    fun lazyCreatesFirestormFoldersDeduplicatesLinksAndRemovesByTargetOrLinkId() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val rootId = UUID.randomUUID()
        val clothingId = UUID.randomUUID()
        val shirtId = UUID.randomUUID()
        val shirtItem = InventoryItem(
            id = shirtId,
            parentId = clothingId,
            name = "Cyber Jacket",
            assetType = 5,
            invType = 18,
            description = "",
            assetId = UUID.randomUUID(),
            creationDate = 777,
        )

        FakeSim().use { sim ->
            val session = ViewerSession(fakeHttp(), scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            session.connect(
                makeLogin(
                    sim = sim,
                    rootId = rootId,
                    folders = listOf(
                        InventoryFolder(rootId, Messages.NULL_UUID, "My Inventory", 8, 1),
                        InventoryFolder(clothingId, rootId, "Clothing", 5, 1),
                    ),
                ),
            )
            session.updateInventoryState { st, index ->
                index[shirtId] = clothingId
                st.copy(
                    items = st.items + (clothingId to listOf(shirtItem)),
                    loaded = st.loaded + setOf(rootId, clothingId),
                )
            }

            // Lazily creates #Firestorm/#Wearable Favorites via UDP fallback and adds link.
            val firstLinkId = session.addFavoriteWearableAsync(shirtId)
            assertNotNull(session.favoriteWearablesSnapshot.value.firestormFolderId)
            assertNotNull(session.favoriteWearablesSnapshot.value.rootFolderId)
            assertEquals(1, session.favoriteWearables.value.size)
            assertEquals(shirtId, session.favoriteWearables.value.single().targetItemId)

            // Deduplicates by target item UUID when adding the same item again.
            val secondLinkId = session.addFavoriteWearableAsync(shirtId)
            assertEquals(firstLinkId, secondLinkId)
            assertEquals(1, session.favoriteWearables.value.size)

            // Creates a subfolder under #Wearable Favorites and deduplicates by name.
            val hairSubId = session.createFavoriteWearablesSubfolderAsync("Hair")
            val hairSubIdDup = session.createFavoriteWearablesSubfolderAsync("hair")
            assertEquals(hairSubId, hairSubIdDup)
            assertEquals(listOf("Hair"), session.favoriteWearableSubfolders.value.map { it.name })

            // Removing by target item UUID removes the link and updates reactive flows.
            assertTrue(session.removeFavoriteWearableAsync(shirtId))
            assertTrue(session.favoriteWearables.value.isEmpty())
            assertFalse(session.removeFavoriteWearableAsync(shirtId))

            session.logout()
        }
        scope.cancel()
    }

    @Test
    fun rejectsIneligibleLinkTargetsLibraryTrashAndCurrentOutfit() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val rootId = UUID.randomUUID()
        val libraryRootId = UUID.randomUUID()
        val trashId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val clothingId = UUID.randomUUID()

        val libItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = libraryRootId,
            name = "Library Shirt",
            assetType = 5,
            invType = 18,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val trashItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = trashId,
            name = "Trashed Shirt",
            assetType = 5,
            invType = 18,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val cofItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = cofId,
            name = "COF Shirt",
            assetType = 5,
            invType = 18,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val notecardItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = clothingId,
            name = "Read Me",
            assetType = 7,
            invType = 7,
            description = "",
            assetId = UUID.randomUUID(),
        )

        FakeSim().use { sim ->
            val session = ViewerSession(fakeHttp(), scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            session.connect(
                makeLogin(
                    sim = sim,
                    rootId = rootId,
                    folders = listOf(
                        InventoryFolder(rootId, Messages.NULL_UUID, "My Inventory", 8, 1),
                        InventoryFolder(trashId, rootId, "Trash", 14, 1),
                        InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
                        InventoryFolder(clothingId, rootId, "Clothing", 5, 1),
                    ),
                ),
            )
            session.updateInventoryState { st, index ->
                index[libItem.id] = libraryRootId
                index[trashItem.id] = trashId
                index[cofItem.id] = cofId
                index[notecardItem.id] = clothingId
                st.copy(
                    libraryRootId = libraryRootId,
                    folders = st.folders + (libraryRootId to InventoryFolder(libraryRootId, Messages.NULL_UUID, "Library", 8, 1)),
                    items = st.items + mapOf(
                        libraryRootId to listOf(libItem),
                        trashId to listOf(trashItem),
                        cofId to listOf(cofItem),
                        clothingId to listOf(notecardItem),
                    ),
                    loaded = st.loaded + setOf(rootId, libraryRootId, trashId, cofId, clothingId),
                )
            }

            for (blockedId in listOf(libItem.id, trashItem.id, cofItem.id, notecardItem.id)) {
                val thrown = runCatching { session.addFavoriteWearableAsync(blockedId) }.exceptionOrNull()
                assertNotNull("Expected rejection for $blockedId", thrown)
            }
            assertTrue(session.favoriteWearables.value.isEmpty())

            session.logout()
        }
        scope.cancel()
    }
}

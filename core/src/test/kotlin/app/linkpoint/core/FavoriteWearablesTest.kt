package app.linkpoint.core

import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class FavoriteWearablesTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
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
            val session = createTestViewerSession(fakeHttp(), scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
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
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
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
            val session = createTestViewerSession(fakeHttp(), scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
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

    @Test
    fun unfavoritingNonLinkWearableInRootAndSubfolderMovesToDefaultFolderWithoutDeleting() = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val rootId = UUID.randomUUID()
            val firestormId = UUID.randomUUID()
            val wearableFavsId = UUID.randomUUID()
            val hairSubId = UUID.randomUUID()
            val clothingId = UUID.randomUUID()
            val objectsId = UUID.randomUUID()
            val cofId = UUID.randomUUID()

            val jacketId = UUID.randomUUID()
            val jacketAssetId = UUID.randomUUID()
            val jacketItem = InventoryItem(
                id = jacketId,
                parentId = wearableFavsId,
                name = "Favorite Leather Jacket",
                assetType = 5,
                invType = 18,
                description = "",
                assetId = jacketAssetId,
                creationDate = 500,
            )
            val cofJacketLink = InventoryItem(
                id = UUID.randomUUID(),
                parentId = cofId,
                name = "Favorite Leather Jacket",
                assetType = 24,
                invType = 18,
                description = "",
                assetId = jacketId,
            )
            val hairId = UUID.randomUUID()
            val hairAssetId = UUID.randomUUID()
            val hairAttachment = InventoryItem(
                id = hairId,
                parentId = hairSubId,
                name = "Favorite Hair Rig",
                assetType = 6,
                invType = 6,
                description = "",
                assetId = hairAssetId,
                creationDate = 600,
            )

            FakeSim().use { sim ->
                val session = createTestViewerSession(fakeHttp(), scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                session.connect(
                    makeLogin(
                        sim = sim,
                        rootId = rootId,
                        folders = listOf(
                            InventoryFolder(rootId, Messages.NULL_UUID, "My Inventory", 8, 1),
                            InventoryFolder(firestormId, rootId, "#Firestorm", -1, 1),
                            InventoryFolder(wearableFavsId, firestormId, "#Wearable Favorites", -1, 1),
                            InventoryFolder(hairSubId, wearableFavsId, "Hair", -1, 1),
                            InventoryFolder(clothingId, rootId, "Clothing", 5, 1),
                            InventoryFolder(objectsId, rootId, "Objects", 6, 1),
                            InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
                        ),
                    ),
                )
                session.updateInventoryState { st, index ->
                    index[jacketId] = wearableFavsId
                    index[cofJacketLink.id] = cofId
                    index[hairId] = hairSubId
                    st.copy(
                        items = st.items + mapOf(
                            wearableFavsId to listOf(jacketItem),
                            hairSubId to listOf(hairAttachment),
                            cofId to listOf(cofJacketLink),
                            clothingId to emptyList(),
                            objectsId to emptyList(),
                        ),
                        loaded = st.loaded + setOf(rootId, firestormId, wearableFavsId, hairSubId, clothingId, objectsId, cofId),
                    )
                }

                assertTrue(session.removeFavoriteWearableAsync(jacketId))
                assertTrue(session.removeFavoriteWearableAsync(hairId))

                val inv = session.inventory.value
                val movedJacket = inv.findItem(jacketId)
                assertNotNull("Non-link jacket must still exist after unfavoriting", movedJacket)
                assertEquals(clothingId, movedJacket?.parentId)
                assertEquals(jacketAssetId, movedJacket?.assetId)
                assertEquals(movedJacket, inv.resolveItem(cofJacketLink))

                val movedHair = inv.findItem(hairId)
                assertNotNull("Non-link hair attachment must still exist after unfavoriting", movedHair)
                assertEquals(objectsId, movedHair?.parentId)
                assertEquals(hairAssetId, movedHair?.assetId)

                assertTrue(session.favoriteWearables.value.isEmpty())
                val moveCount = sim.awaitState(what = "two MoveInventoryItem UDP packets") {
                    sim.received.count { it == Msg.MoveInventoryItem }.takeIf { it >= 2 }
                }
                assertTrue(
                    "Expected MoveInventoryItem UDP packets when moving non-link wearables",
                    moveCount >= 2,
                )
                assertFalse(
                    "RemoveInventoryItem must never be sent for non-link wearables",
                    sim.received.any { it == Msg.RemoveInventoryItem },
                )

                session.logout()
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun unfavoritingWhenBothRealItemAndLinkExistDeletesOnlyLinkAndMovesRealItem() = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val rootId = UUID.randomUUID()
            val firestormId = UUID.randomUUID()
            val wearableFavsId = UUID.randomUUID()
            val subId = UUID.randomUUID()
            val clothingId = UUID.randomUUID()

            val shirtId = UUID.randomUUID()
            val realShirt = InventoryItem(
                id = shirtId,
                parentId = wearableFavsId,
                name = "Everyday Shirt",
                assetType = 5,
                invType = 18,
                description = "",
                assetId = UUID.randomUUID(),
            )
            val linkToShirt = InventoryItem(
                id = UUID.randomUUID(),
                parentId = subId,
                name = "Everyday Shirt",
                assetType = 24,
                invType = 18,
                description = "",
                assetId = shirtId,
            )

            FakeSim().use { sim ->
                val session = createTestViewerSession(fakeHttp(), scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                session.connect(
                    makeLogin(
                        sim = sim,
                        rootId = rootId,
                        folders = listOf(
                            InventoryFolder(rootId, Messages.NULL_UUID, "My Inventory", 8, 1),
                            InventoryFolder(firestormId, rootId, "#Firestorm", -1, 1),
                            InventoryFolder(wearableFavsId, firestormId, "#Wearable Favorites", -1, 1),
                            InventoryFolder(subId, wearableFavsId, "Tops", -1, 1),
                            InventoryFolder(clothingId, rootId, "Clothing", 5, 1),
                        ),
                    ),
                )
                session.updateInventoryState { st, index ->
                    index[shirtId] = wearableFavsId
                    index[linkToShirt.id] = subId
                    st.copy(
                        items = st.items + mapOf(
                            wearableFavsId to listOf(realShirt),
                            subId to listOf(linkToShirt),
                            clothingId to emptyList(),
                        ),
                        loaded = st.loaded + setOf(rootId, firestormId, wearableFavsId, subId, clothingId),
                    )
                }

                assertTrue(session.removeFavoriteWearableAsync(shirtId))

                val inv = session.inventory.value
                assertNull("Link entry should be deleted", inv.findItem(linkToShirt.id))
                val movedShirt = inv.findItem(shirtId)
                assertNotNull("Real item must be preserved", movedShirt)
                assertEquals(clothingId, movedShirt?.parentId)
                assertTrue(session.favoriteWearables.value.isEmpty())
                val _ = sim.awaitPacket(Msg.RemoveInventoryItem)
                val _ = sim.awaitPacket(Msg.MoveInventoryItem)
                assertEquals(1, sim.received.count { it == Msg.RemoveInventoryItem })
                assertEquals(1, sim.received.count { it == Msg.MoveInventoryItem })

                session.logout()
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun unfavoritingNonLinkWearableFallsBackToRootWhenDefaultFolderIsInsideFavorites() = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val rootId = UUID.randomUUID()
            val firestormId = UUID.randomUUID()
            val wearableFavsId = UUID.randomUUID()
            val nestedClothingId = UUID.randomUUID()

            val shirtId = UUID.randomUUID()
            val realShirt = InventoryItem(
                id = shirtId,
                parentId = wearableFavsId,
                name = "Fallback Shirt",
                assetType = 5,
                invType = 18,
                description = "",
                assetId = UUID.randomUUID(),
            )

            FakeSim().use { sim ->
                val session = createTestViewerSession(fakeHttp(), scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                session.connect(
                    makeLogin(
                        sim = sim,
                        rootId = rootId,
                        folders = listOf(
                            InventoryFolder(rootId, Messages.NULL_UUID, "My Inventory", 8, 1),
                            InventoryFolder(firestormId, rootId, "#Firestorm", -1, 1),
                            InventoryFolder(wearableFavsId, firestormId, "#Wearable Favorites", -1, 1),
                            InventoryFolder(nestedClothingId, wearableFavsId, "Clothing", 5, 1),
                        ),
                    ),
                )
                session.updateInventoryState { st, index ->
                    index[shirtId] = wearableFavsId
                    st.copy(
                        items = st.items + mapOf(
                            wearableFavsId to listOf(realShirt),
                            rootId to emptyList(),
                        ),
                        loaded = st.loaded + setOf(rootId, firestormId, wearableFavsId, nestedClothingId),
                    )
                }

                assertTrue(session.removeFavoriteWearableAsync(shirtId))

                val movedShirt = session.inventory.value.findItem(shirtId)
                assertNotNull(movedShirt)
                assertEquals(rootId, movedShirt?.parentId)
                val _ = sim.awaitPacket(Msg.MoveInventoryItem)
                assertFalse(sim.received.any { it == Msg.RemoveInventoryItem })
                assertEquals(1, sim.received.count { it == Msg.MoveInventoryItem })

                session.logout()
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun unfavoritingNonLinkWearableThrowsInsteadOfDeletingWhenNoSafeDestinationExists() = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val rootId = UUID.randomUUID()
            val firestormId = UUID.randomUUID()
            val wearableFavsId = UUID.randomUUID()

            val shirtId = UUID.randomUUID()
            val realShirt = InventoryItem(
                id = shirtId,
                parentId = wearableFavsId,
                name = "Protected Shirt",
                assetType = 5,
                invType = 18,
                description = "",
                assetId = UUID.randomUUID(),
            )

            FakeSim().use { sim ->
                val session = createTestViewerSession(fakeHttp(), scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                session.connect(
                    makeLogin(
                        sim = sim,
                        rootId = rootId,
                        folders = listOf(
                            InventoryFolder(firestormId, rootId, "#Firestorm", -1, 1),
                            InventoryFolder(wearableFavsId, firestormId, "#Wearable Favorites", -1, 1),
                        ),
                    ),
                )
                session.updateInventoryState { st, index ->
                    index[shirtId] = wearableFavsId
                    st.copy(
                        folders = st.folders - rootId,
                        items = st.items + (wearableFavsId to listOf(realShirt)),
                        loaded = st.loaded + setOf(rootId, firestormId, wearableFavsId),
                    )
                }

                val thrown = runCatching { session.removeFavoriteWearableAsync(shirtId) }.exceptionOrNull()
                assertTrue(
                    "Expected IllegalStateException when no safe destination folder exists, got $thrown",
                    thrown is IllegalStateException,
                )
                val preserved = session.inventory.value.findItem(shirtId)
                assertNotNull("Item must remain intact when move destination is unavailable", preserved)
                assertEquals(wearableFavsId, preserved?.parentId)
                assertFalse(sim.received.any { it == Msg.RemoveInventoryItem })
                assertFalse(sim.received.any { it == Msg.MoveInventoryItem })

                session.logout()
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun inventoryStateFavoriteWearableContractAcceptsWearablesObjectsAndMesh() {
        val rootId = UUID.randomUUID()
        val folderId = UUID.randomUUID()
        val meshItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = folderId,
            name = "Mesh Hair",
            assetType = 49,
            invType = 22,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val meshLink = InventoryItem(
            id = UUID.randomUUID(),
            parentId = folderId,
            name = "Mesh Hair Link",
            assetType = 24,
            invType = 22,
            description = "",
            assetId = meshItem.id,
        )
        val unloadedMeshLink = InventoryItem(
            id = UUID.randomUUID(),
            parentId = folderId,
            name = "Unloaded Mesh Link",
            assetType = 24,
            invType = 22,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val notecardItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = folderId,
            name = "Notes",
            assetType = 7,
            invType = 7,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val state = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, Messages.NULL_UUID, "My Inventory", 8, 1),
                folderId to InventoryFolder(folderId, rootId, "Objects", 6, 1),
            ),
            items = mapOf(folderId to listOf(meshItem, meshLink, unloadedMeshLink, notecardItem)),
            loaded = setOf(rootId, folderId),
        )

        assertTrue(InventoryState.isFavoriteWearableAssetType(5))
        assertTrue(InventoryState.isFavoriteWearableAssetType(13))
        assertTrue(InventoryState.isFavoriteWearableAssetType(6))
        assertTrue(InventoryState.isFavoriteWearableAssetType(49))

        assertFalse(InventoryState.isFavoriteWearableAssetType(0))
        assertFalse(InventoryState.isFavoriteWearableAssetType(3))
        assertFalse(InventoryState.isFavoriteWearableAssetType(7))
        assertFalse(InventoryState.isFavoriteWearableAssetType(10))
        assertFalse(InventoryState.isFavoriteWearableAssetType(21))
        assertFalse(InventoryState.isFavoriteWearableAssetType(24))
        assertFalse(InventoryState.isFavoriteWearableAssetType(25))

        assertTrue(state.isFavoriteWearableItem(meshItem))
        assertTrue(state.isFavoriteWearableItem(meshLink))
        assertTrue(state.isFavoriteWearableItem(unloadedMeshLink))
        assertFalse(state.isFavoriteWearableItem(notecardItem))
    }

    @Test
    fun extractFavoriteWearablesSnapshotIncludesLinkedDirectAndBrokenMeshItems() {
        val rootId = UUID.randomUUID()
        val firestormId = UUID.randomUUID()
        val wearableFavsId = UUID.randomUUID()
        val hairFolderId = UUID.randomUUID()
        val objectsFolderId = UUID.randomUUID()

        val linkedMeshId = UUID.randomUUID()
        val directMeshId = UUID.randomUUID()
        val linkedMeshItem = InventoryItem(
            id = linkedMeshId,
            parentId = objectsFolderId,
            name = "Rigged Mesh Hair",
            assetType = 49,
            invType = 22,
            description = "",
            assetId = UUID.randomUUID(),
            creationDate = 300,
        )
        val linkedMeshFavLink = InventoryItem(
            id = UUID.randomUUID(),
            parentId = hairFolderId,
            name = "Rigged Mesh Hair",
            assetType = 24,
            invType = 22,
            description = "",
            assetId = linkedMeshId,
            creationDate = 310,
        )
        val directMeshItem = InventoryItem(
            id = directMeshId,
            parentId = wearableFavsId,
            name = "Direct Mesh Jacket",
            assetType = 49,
            invType = 22,
            description = "",
            assetId = UUID.randomUUID(),
            creationDate = 320,
        )
        val brokenMeshLink = InventoryItem(
            id = UUID.randomUUID(),
            parentId = wearableFavsId,
            name = "Deleted Mesh Wings",
            assetType = 24,
            invType = 22,
            description = "",
            assetId = UUID.randomUUID(),
            creationDate = 330,
        )

        val state = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, Messages.NULL_UUID, "My Inventory", 8, 1),
                firestormId to InventoryFolder(firestormId, rootId, "#Firestorm", -1, 1),
                wearableFavsId to InventoryFolder(wearableFavsId, firestormId, "#Wearable Favorites", -1, 1),
                hairFolderId to InventoryFolder(hairFolderId, wearableFavsId, "Hair", -1, 1),
                objectsFolderId to InventoryFolder(objectsFolderId, rootId, "Objects", 6, 1),
            ),
            items = mapOf(
                objectsFolderId to listOf(linkedMeshItem),
                wearableFavsId to listOf(directMeshItem, brokenMeshLink),
                hairFolderId to listOf(linkedMeshFavLink),
            ),
            loaded = setOf(rootId, firestormId, wearableFavsId, hairFolderId, objectsFolderId),
        )

        val snapshot = state.extractFavoriteWearablesSnapshot()
        assertEquals(3, snapshot.entries.size)
        assertEquals(setOf(linkedMeshId, directMeshId), snapshot.favoriteTargetIds)

        val byLinkId = snapshot.entries.associateBy { it.linkItem.id }
        val linkedEntry = byLinkId.getValue(linkedMeshFavLink.id)
        assertFalse(linkedEntry.isBroken)
        assertEquals(linkedMeshItem, linkedEntry.resolvedItem)
        assertEquals(49, linkedEntry.effectiveAssetType)
        assertTrue(linkedEntry.isAttachment)
        assertEquals("Hair", linkedEntry.folderName)

        val directEntry = byLinkId.getValue(directMeshItem.id)
        assertFalse(directEntry.isBroken)
        assertEquals(directMeshItem, directEntry.resolvedItem)
        assertEquals(49, directEntry.effectiveAssetType)
        assertTrue(directEntry.isAttachment)

        val brokenEntry = byLinkId.getValue(brokenMeshLink.id)
        assertTrue(brokenEntry.isBroken)
        assertNull(brokenEntry.resolvedItem)
        assertEquals(49, brokenEntry.effectiveAssetType)
        assertTrue(brokenEntry.isAttachment)
    }

    @Test
    fun addAndRemoveMeshFavoritesAndMoveDirectMeshToObjectsFolder() = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val rootId = UUID.randomUUID()
            val objectsId = UUID.randomUUID()
            val meshId = UUID.randomUUID()
            val meshItem = InventoryItem(
                id = meshId,
                parentId = objectsId,
                name = "Cyber Mesh Wings",
                assetType = 49,
                invType = 22,
                description = "",
                assetId = UUID.randomUUID(),
                creationDate = 888,
            )

            FakeSim().use { sim ->
                val session = createTestViewerSession(fakeHttp(), scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                session.connect(
                    makeLogin(
                        sim = sim,
                        rootId = rootId,
                        folders = listOf(
                            InventoryFolder(rootId, Messages.NULL_UUID, "My Inventory", 8, 1),
                            InventoryFolder(objectsId, rootId, "Objects", 6, 1),
                        ),
                    ),
                )
                session.updateInventoryState { st, index ->
                    index[meshId] = objectsId
                    st.copy(
                        items = st.items + (objectsId to listOf(meshItem)),
                        loaded = st.loaded + setOf(rootId, objectsId),
                    )
                }

                // Adding a mesh item creates a link and exposes it as an attachment entry.
                val firstLinkId = session.addFavoriteWearableAsync(meshId)
                assertEquals(1, session.favoriteWearables.value.size)
                val entry = session.favoriteWearables.value.single()
                assertEquals(meshId, entry.targetItemId)
                assertEquals(49, entry.effectiveAssetType)
                assertTrue(entry.isAttachment)

                // Deduplicates repeated additions of the same mesh item.
                val secondLinkId = session.addFavoriteWearableAsync(meshId)
                assertEquals(firstLinkId, secondLinkId)

                // Removing by target item UUID removes the mesh link.
                assertTrue(session.removeFavoriteWearableAsync(meshId))
                assertTrue(session.favoriteWearables.value.isEmpty())
                val _ = sim.awaitPacket(Msg.RemoveInventoryItem)

                // Place a direct (non-link) mesh item inside #Wearable Favorites and unfavorite it.
                val rootFavId = session.favoriteWearablesSnapshot.value.rootFolderId!!
                val directMeshId = UUID.randomUUID()
                val directMeshAssetId = UUID.randomUUID()
                val directMesh = InventoryItem(
                    id = directMeshId,
                    parentId = rootFavId,
                    name = "Direct Mesh Coat",
                    assetType = 49,
                    invType = 22,
                    description = "",
                    assetId = directMeshAssetId,
                    creationDate = 889,
                )
                session.updateInventoryState { st, index ->
                    index[directMeshId] = rootFavId
                    st.copy(
                        items = st.items + (rootFavId to (st.items[rootFavId].orEmpty() + directMesh)),
                    )
                }
                val removePacketCountBefore = sim.received.count { it == Msg.RemoveInventoryItem }

                assertTrue(session.removeFavoriteWearableAsync(directMeshId))

                val movedMesh = session.inventory.value.findItem(directMeshId)
                assertNotNull("Direct mesh item must be preserved when unfavorited", movedMesh)
                assertEquals(objectsId, movedMesh?.parentId)
                assertEquals(directMeshAssetId, movedMesh?.assetId)
                assertTrue(session.favoriteWearables.value.isEmpty())
                val _ = sim.awaitPacket(Msg.MoveInventoryItem)
                assertEquals(
                    "RemoveInventoryItem must not be sent for a direct mesh item",
                    removePacketCountBefore,
                    sim.received.count { it == Msg.RemoveInventoryItem },
                )

                session.logout()
            }
        } finally {
            scope.cancel()
        }
    }
}

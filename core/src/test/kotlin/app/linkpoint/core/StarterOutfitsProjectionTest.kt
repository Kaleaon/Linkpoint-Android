package app.linkpoint.core

import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.StarterAvatarCategory
import app.linkpoint.core.net.HttpResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class StarterOutfitsProjectionTest {

    @Test
    fun `OutfitsInventorySnapshot projects Library Clothing Initial Outfits with nested categories and ignores personal folders`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val noHttp = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }
            val session = createTestViewerSession(noHttp, scope = scope)

            val personalRootId = UUID.fromString("00000000-0000-4000-8000-000000001001")
            val personalClothingId = UUID.fromString("00000000-0000-4000-8000-000000001002")
            val personalFakeInitialId = UUID.fromString("00000000-0000-4000-8000-000000001003")
            val personalFakeStarterId = UUID.fromString("00000000-0000-4000-8000-000000001004")
            val myOutfitsId = UUID.fromString("00000000-0000-4000-8000-000000001005")
            val unrelatedTexturesId = UUID.fromString("00000000-0000-4000-8000-000000001006")

            val libRootId = UUID.fromString("00000000-0000-4000-8000-000000002001")
            val libClothingId = UUID.fromString("00000000-0000-4000-8000-000000002002")
            val initialOutfitsId = UUID.fromString("00000000-0000-4000-8000-000000002003")
            val meshCatId = UUID.fromString("00000000-0000-4000-8000-000000002004")
            val classicCatId = UUID.fromString("00000000-0000-4000-8000-000000002005")
            val fantasyCatId = UUID.fromString("00000000-0000-4000-8000-000000002006")
            val peopleCatId = UUID.fromString("00000000-0000-4000-8000-000000002007")

            val aidenId = UUID.fromString("00000000-0000-4000-8000-000000003001")
            val kiraId = UUID.fromString("00000000-0000-4000-8000-000000003002")
            val orionId = UUID.fromString("00000000-0000-4000-8000-000000003003")
            val samId = UUID.fromString("00000000-0000-4000-8000-000000003004")

            session.updateInventoryState { _, _ ->
                InventoryState(
                    rootId = personalRootId,
                    libraryRootId = libRootId,
                    folders = mapOf(
                        personalRootId to InventoryFolder(personalRootId, UUID(0, 0), "My Inventory", 8, 1),
                        personalClothingId to InventoryFolder(personalClothingId, personalRootId, "Clothing", 5, 1),
                        personalFakeInitialId to InventoryFolder(personalFakeInitialId, personalClothingId, "Initial Outfits", -1, 1),
                        personalFakeStarterId to InventoryFolder(personalFakeStarterId, personalFakeInitialId, "Fake Personal Starter", 47, 1),
                        myOutfitsId to InventoryFolder(myOutfitsId, personalRootId, "My Outfits", 48, 1),
                        unrelatedTexturesId to InventoryFolder(unrelatedTexturesId, personalRootId, "Textures", 0, 1),
                        libRootId to InventoryFolder(libRootId, UUID(0, 0), "Library", 8, 1),
                        libClothingId to InventoryFolder(libClothingId, libRootId, "Clothing", 5, 1),
                        initialOutfitsId to InventoryFolder(initialOutfitsId, libClothingId, "Initial Outfits", -1, 1),
                        meshCatId to InventoryFolder(meshCatId, initialOutfitsId, "Mesh Avatars", -1, 1),
                        classicCatId to InventoryFolder(classicCatId, initialOutfitsId, "Classic", -1, 1),
                        fantasyCatId to InventoryFolder(fantasyCatId, initialOutfitsId, "Fantasy & Sci-Fi", -1, 1),
                        peopleCatId to InventoryFolder(peopleCatId, initialOutfitsId, "People", -1, 1),
                        aidenId to InventoryFolder(aidenId, meshCatId, "Aiden", -1, 1),
                        kiraId to InventoryFolder(kiraId, classicCatId, "Kira", -1, 1),
                        orionId to InventoryFolder(orionId, fantasyCatId, "Orion", -1, 1),
                        samId to InventoryFolder(samId, peopleCatId, "Sam", -1, 1),
                    ),
                    loaded = setOf(myOutfitsId),
                )
            }

            val snapshot = session.outfitsInventorySnapshot.value
            assertEquals(initialOutfitsId, snapshot.starterOutfitsRootId)
            assertEquals(listOf("Aiden", "Kira", "Orion", "Sam"), snapshot.starterOutfitFolders.map { it.folder.name })
            assertEquals(
                mapOf(
                    aidenId to StarterAvatarCategory.MESH,
                    kiraId to StarterAvatarCategory.CLASSIC,
                    orionId to StarterAvatarCategory.FANTASY,
                    samId to StarterAvatarCategory.OTHER,
                ),
                snapshot.starterOutfitFolders.associate { it.folder.id to it.category },
            )
            assertEquals("People", snapshot.starterOutfitFolders.first { it.folder.id == samId }.categoryLabel)
            // Personal folder named Initial Outfits must NEVER be projected as a starter.
            assertFalse(snapshot.starterOutfitFolders.any { it.folder.id == personalFakeStarterId })
            // Every projected starter must reside strictly inside the Library subtree.
            assertTrue(snapshot.starterOutfitFolders.all { session.inventory.value.isLibraryFolder(it.folder.id) })

            // Unrelated folder update must keep snapshot reference-equal and not initialize itemIndex.
            val textureItem = InventoryItem(
                id = UUID.randomUUID(),
                parentId = unrelatedTexturesId,
                name = "Granite",
                description = "",
                assetType = 0,
                invType = 0,
                assetId = UUID.randomUUID(),
            )
            session.updateInventoryState { st, _ ->
                st.copyWithSingleFolderItems(
                    folderId = unrelatedTexturesId,
                    folderItems = listOf(textureItem),
                    loaded = st.loaded + unrelatedTexturesId,
                )
            }
            assertSame(snapshot, session.outfitsInventorySnapshot.value)
            assertFalse(session.inventory.value.isItemByIdInitialized())

            // Loading a starter folder's items MUST publish an updated snapshot.
            val starterJacket = InventoryItem(
                id = UUID.randomUUID(),
                parentId = aidenId,
                name = "Aiden Bomber Jacket",
                description = "",
                assetType = 6,
                invType = 6,
                assetId = UUID.randomUUID(),
            )
            session.updateInventoryState { st, _ ->
                st.copyWithSingleFolderItems(
                    folderId = aidenId,
                    folderItems = listOf(starterJacket),
                    loaded = st.loaded + aidenId,
                )
            }
            val afterStarterLoad = session.outfitsInventorySnapshot.value
            assertNotSame(snapshot, afterStarterLoad)
            assertEquals(setOf(aidenId), afterStarterLoad.loadedStarterFolderIds)
            assertEquals(listOf(starterJacket), afterStarterLoad.starterOutfitFolderItems[aidenId])
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `collectStarterOutfitEntries falls back to direct Library Initial Outfits and returns empty without libraryRootId`() {
        val libRootId = UUID.fromString("00000000-0000-4000-8000-000000004001")
        val initialOutfitsId = UUID.fromString("00000000-0000-4000-8000-000000004002")
        val ruthId = UUID.fromString("00000000-0000-4000-8000-000000004003")

        val stateWithDirectInitial = InventoryState(
            libraryRootId = libRootId,
            folders = mapOf(
                libRootId to InventoryFolder(libRootId, UUID(0, 0), "Library", 8, 1),
                initialOutfitsId to InventoryFolder(initialOutfitsId, libRootId, "Initial Outfits", -1, 1),
                ruthId to InventoryFolder(ruthId, initialOutfitsId, "Ruth Classic", -1, 1),
            ),
        )
        val (rootId, entries) = stateWithDirectInitial.collectStarterOutfitEntries()
        assertEquals(initialOutfitsId, rootId)
        assertEquals(1, entries.size)
        assertEquals(ruthId, entries.first().folder.id)
        assertEquals(StarterAvatarCategory.CLASSIC, entries.first().category)

        val stateWithoutLibrary = stateWithDirectInitial.copy(libraryRootId = null)
        val (missingRoot, emptyEntries) = stateWithoutLibrary.collectStarterOutfitEntries()
        assertNull(missingRoot)
        assertTrue(emptyEntries.isEmpty())
    }
}

package app.linkpoint.core

import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.net.HttpResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class PersonalOutfitsTreeTest {

    private fun testItem(parentId: UUID, name: String, index: Int): InventoryItem = InventoryItem(
        id = UUID.fromString("00000000-0000-4000-8000-%012d".format(java.util.Locale.US, 5000 + index)),
        parentId = parentId,
        name = name,
        description = "",
        assetType = 24,
        invType = 18,
        assetId = UUID.randomUUID(),
    )

    @Test
    fun `collectPersonalOutfitsTree traverses up to four subfolder levels and enforces depth cap`() {
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000001001")
        val myOutfitsId = UUID.fromString("00000000-0000-4000-8000-000000001002")
        val rootOutfitId = UUID.fromString("00000000-0000-4000-8000-000000001003")
        val level1CatId = UUID.fromString("00000000-0000-4000-8000-000000001004")
        val level2CatId = UUID.fromString("00000000-0000-4000-8000-000000001005")
        val level3CatId = UUID.fromString("00000000-0000-4000-8000-000000001006")
        val level4CatId = UUID.fromString("00000000-0000-4000-8000-000000001007")
        val level5CatId = UUID.fromString("00000000-0000-4000-8000-000000001008")
        val nestedOutfitAt4Id = UUID.fromString("00000000-0000-4000-8000-000000001009")
        val tooDeepOutfitId = UUID.fromString("00000000-0000-4000-8000-000000001010")

        val state = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
                myOutfitsId to InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
                rootOutfitId to InventoryFolder(rootOutfitId, myOutfitsId, "Everyday", 47, 1),
                level1CatId to InventoryFolder(level1CatId, myOutfitsId, "Formal", -1, 1),
                level2CatId to InventoryFolder(level2CatId, level1CatId, "Evening", -1, 1),
                level3CatId to InventoryFolder(level3CatId, level2CatId, "Gala", -1, 1),
                level4CatId to InventoryFolder(level4CatId, level3CatId, "Winter", -1, 1),
                nestedOutfitAt4Id to InventoryFolder(nestedOutfitAt4Id, level4CatId, "Midnight Velvet Gown", 47, 1),
                level5CatId to InventoryFolder(level5CatId, level4CatId, "Archive", -1, 1),
                tooDeepOutfitId to InventoryFolder(tooDeepOutfitId, level5CatId, "Too Deep Outfit", 47, 1),
            ),
        )

        val tree = state.collectPersonalOutfitsTree()
        assertEquals(myOutfitsId, tree.myOutfitsId)
        assertEquals(listOf(rootOutfitId, nestedOutfitAt4Id), tree.wearableOutfitFolders.map { it.id })
        assertNull(tree.relativePathsByFolderId[rootOutfitId])
        assertEquals("Formal / Evening / Gala / Winter", tree.relativePathsByFolderId[nestedOutfitAt4Id])
        assertFalse(tooDeepOutfitId in tree.allDescendantFolderIds)

        val formalNode = tree.categoryFolders.first { it.folder.id == level1CatId }
        assertEquals("Formal", formalNode.relativePath)
        assertEquals(1, formalNode.totalNestedOutfitCount)
        assertEquals(listOf(level2CatId), formalNode.directChildCategoryIds)

        val winterNode = tree.categoryFolders.first { it.folder.id == level4CatId }
        assertEquals(1, winterNode.totalNestedOutfitCount)
        assertEquals(listOf(nestedOutfitAt4Id), winterNode.directOutfitIds)
    }

    @Test
    fun `isWearableOutfitFolder matches Firestorm rules for FT_OUTFIT and legacy FT_NONE folders`() {
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000002001")
        val myOutfitsId = UUID.fromString("00000000-0000-4000-8000-000000002002")
        val ftOutfitId = UUID.fromString("00000000-0000-4000-8000-000000002003")
        val legacyFourItemsId = UUID.fromString("00000000-0000-4000-8000-000000002004")
        val legacyThreeItemsId = UUID.fromString("00000000-0000-4000-8000-000000002005")
        val legacyWithSubfolderId = UUID.fromString("00000000-0000-4000-8000-000000002006")
        val nestedOutfitId = UUID.fromString("00000000-0000-4000-8000-000000002007")

        val ftOutfit = InventoryFolder(ftOutfitId, myOutfitsId, "Modern Outfit", 47, 1)
        val legacyFourItems = InventoryFolder(legacyFourItemsId, myOutfitsId, "Legacy 4-Item Outfit", -1, 1)
        val legacyThreeItems = InventoryFolder(legacyThreeItemsId, myOutfitsId, "Organizing Folder 3 Items", -1, 1)
        val legacyWithSubfolder = InventoryFolder(legacyWithSubfolderId, myOutfitsId, "Category With Subfolder", -1, 1)
        val nestedOutfit = InventoryFolder(nestedOutfitId, legacyWithSubfolderId, "Nested Dress", 47, 1)

        val state = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
                myOutfitsId to InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
                ftOutfitId to ftOutfit,
                legacyFourItemsId to legacyFourItems,
                legacyThreeItemsId to legacyThreeItems,
                legacyWithSubfolderId to legacyWithSubfolder,
                nestedOutfitId to nestedOutfit,
            ),
            items = mapOf(
                legacyFourItemsId to (1..4).map { testItem(legacyFourItemsId, "Item $it", it) },
                legacyThreeItemsId to (1..3).map { testItem(legacyThreeItemsId, "Item $it", 10 + it) },
                legacyWithSubfolderId to (1..5).map { testItem(legacyWithSubfolderId, "Item $it", 20 + it) },
            ),
            loaded = setOf(myOutfitsId, legacyFourItemsId, legacyThreeItemsId, legacyWithSubfolderId),
        )

        assertTrue(state.isWearableOutfitFolder(ftOutfit))
        assertTrue(state.isWearableOutfitFolder(legacyFourItems))
        assertFalse(state.isWearableOutfitFolder(legacyThreeItems))
        assertFalse(state.isWearableOutfitFolder(legacyWithSubfolder))

        val tree = state.collectPersonalOutfitsTree()
        assertEquals(
            setOf(ftOutfitId, legacyFourItemsId, nestedOutfitId),
            tree.wearableOutfitFolders.map { it.id }.toSet(),
        )
        assertEquals(
            setOf(legacyThreeItemsId, legacyWithSubfolderId),
            tree.categoryFolders.map { it.folder.id }.toSet(),
        )
    }

    @Test
    fun `collectPersonalOutfitsTree guards against cyclic folder graphs`() {
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000003001")
        val myOutfitsId = UUID.fromString("00000000-0000-4000-8000-000000003002")
        val folderAId = UUID.fromString("00000000-0000-4000-8000-000000003003")
        val folderBId = UUID.fromString("00000000-0000-4000-8000-000000003004")
        val outfitId = UUID.fromString("00000000-0000-4000-8000-000000003005")

        val state = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
                myOutfitsId to InventoryFolder(myOutfitsId, folderBId, "My Outfits", 48, 1),
                folderAId to InventoryFolder(folderAId, myOutfitsId, "Loop A", -1, 1),
                folderBId to InventoryFolder(folderBId, folderAId, "Loop B", -1, 1),
                outfitId to InventoryFolder(outfitId, folderBId, "Safe Outfit", 47, 1),
            ),
        )

        val tree = state.collectPersonalOutfitsTree(myOutfitsId)
        assertEquals(listOf(outfitId), tree.wearableOutfitFolders.map { it.id })
        assertEquals(listOf(folderAId, folderBId), tree.categoryFolders.map { it.folder.id })
    }

    @Test
    fun `ViewerSession outfitsInventorySnapshot publishes recursive tree breadcrumbs and promotes legacy folders on load`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val noHttp = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }
            val session = createTestViewerSession(noHttp, scope = scope)
            val rootId = UUID.fromString("00000000-0000-4000-8000-000000004001")
            val myOutfitsId = UUID.fromString("00000000-0000-4000-8000-000000004002")
            val formalId = UUID.fromString("00000000-0000-4000-8000-000000004003")
            val eveningId = UUID.fromString("00000000-0000-4000-8000-000000004004")
            val gownId = UUID.fromString("00000000-0000-4000-8000-000000004005")
            val legacyId = UUID.fromString("00000000-0000-4000-8000-000000004006")
            val texturesId = UUID.fromString("00000000-0000-4000-8000-000000004007")

            session.updateInventoryState { _, _ ->
                InventoryState(
                    rootId = rootId,
                    folders = mapOf(
                        rootId to InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
                        myOutfitsId to InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
                        formalId to InventoryFolder(formalId, myOutfitsId, "Formal", -1, 1),
                        eveningId to InventoryFolder(eveningId, formalId, "Evening", -1, 1),
                        gownId to InventoryFolder(gownId, eveningId, "Midnight Gown", 47, 1),
                        legacyId to InventoryFolder(legacyId, myOutfitsId, "Legacy Look", -1, 1),
                        texturesId to InventoryFolder(texturesId, rootId, "Textures", 0, 1),
                    ),
                    loaded = setOf(myOutfitsId),
                )
            }

            val snap1 = session.outfitsInventorySnapshot.value
            assertEquals(listOf(gownId), snap1.savedOutfitFolders.map { it.id })
            assertEquals("Formal / Evening", snap1.outfitFolderRelativePaths[gownId])
            assertEquals(listOf("Formal", "Evening"), snap1.breadcrumbTrail(eveningId).map { it.folder.name })
            assertEquals(formalId, snap1.parentCategoryFolderId(eveningId))
            assertNull(snap1.parentCategoryFolderId(formalId))

            // Unrelated folder load keeps snapshot reference-equal.
            session.updateInventoryState { st, _ ->
                st.copyWithSingleFolderItems(
                    folderId = texturesId,
                    folderItems = listOf(testItem(texturesId, "Wood", 99)),
                    loaded = st.loaded + texturesId,
                )
            }
            assertSame(snap1, session.outfitsInventorySnapshot.value)

            // Loading >3 items into legacy FT_NONE folder promotes it to a wearable outfit.
            session.updateInventoryState { st, _ ->
                st.copyWithSingleFolderItems(
                    folderId = legacyId,
                    folderItems = (1..4).map { testItem(legacyId, "Piece $it", 50 + it) },
                    loaded = st.loaded + legacyId,
                )
            }
            val snap2 = session.outfitsInventorySnapshot.value
            assertEquals(setOf(gownId, legacyId), snap2.savedOutfitFolders.map { it.id }.toSet())
            assertTrue(legacyId in snap2.loadedOutfitFolderIds)
            assertNull(snap2.categoryFolderById(legacyId))
        } finally {
            scope.cancel()
        }
    }
}

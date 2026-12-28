package app.linkpoint.core

import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class PlacesInventorySnapshotTest {

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000901")
    private val landmarksId = UUID.fromString("00000000-0000-4000-8000-000000000902")
    private val subFolderId = UUID.fromString("00000000-0000-4000-8000-000000000903")
    private val favoritesId = UUID.fromString("00000000-0000-4000-8000-000000000904")
    private val trashId = UUID.fromString("00000000-0000-4000-8000-000000000905")
    private val texturesId = UUID.fromString("00000000-0000-4000-8000-000000000906")
    private val libraryRootId = UUID.fromString("00000000-0000-4000-8000-000000000907")
    private val libraryLandmarksId = UUID.fromString("00000000-0000-4000-8000-000000000908")
    private val libraryOwnerId = UUID.fromString("00000000-0000-4000-8000-000000000909")

    private fun withTestSession(block: (ViewerSession) -> Unit) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val noHttp = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }
            val session = createTestViewerSession(noHttp, scope = scope)
            block(session)
        } finally {
            scope.cancel()
        }
    }

    private fun setInventory(session: ViewerSession, state: InventoryState) {
        val field = ViewerSession::class.java.getDeclaredField("_inventory")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val flow = field.get(session) as MutableStateFlow<InventoryState>
        flow.value = state
    }

    private fun baseFolders(): Map<UUID, InventoryFolder> = mapOf(
        rootId to InventoryFolder(rootId, Messages.NULL_UUID, "My Inventory", 8, 1),
        landmarksId to InventoryFolder(landmarksId, rootId, "Landmarks", 3, 1),
        subFolderId to InventoryFolder(subFolderId, landmarksId, "Clubs", -1, 1),
        favoritesId to InventoryFolder(favoritesId, rootId, "Favorites", 23, 1),
        trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1),
        texturesId to InventoryFolder(texturesId, rootId, "Textures", 0, 1),
        libraryRootId to InventoryFolder(libraryRootId, Messages.NULL_UUID, "Library", 8, 1),
        libraryLandmarksId to InventoryFolder(libraryLandmarksId, libraryRootId, "Landmarks", 3, 1),
    )

    @Test
    fun `placesInventorySnapshot stays reference-equal on unrelated folder updates and updates on landmark changes`() = withTestSession { session ->
        val lmId = UUID.fromString("00000000-0000-4000-8000-000000000911")
        val lmAssetId = UUID.fromString("00000000-0000-4000-8000-000000000912")
        val favLinkId = UUID.fromString("00000000-0000-4000-8000-000000000913")
        val personalLm = InventoryItem(
            id = lmId,
            parentId = landmarksId,
            name = "Ahern Harbor",
            description = "Waterfront",
            assetType = 3,
            invType = 3,
            assetId = lmAssetId,
        )
        val favLink = InventoryItem(
            id = favLinkId,
            parentId = favoritesId,
            name = "Ahern Harbor",
            description = "Waterfront",
            assetType = 24,
            invType = 3,
            assetId = lmId,
        )

        val initialState = InventoryState(
            rootId = rootId,
            folders = baseFolders(),
            items = mapOf(
                landmarksId to listOf(personalLm),
                favoritesId to listOf(favLink),
            ),
            loaded = setOf(rootId, landmarksId, favoritesId),
            libraryRootId = libraryRootId,
            libraryOwnerId = libraryOwnerId,
        )
        setInventory(session, initialState)

        val snap1 = session.placesInventorySnapshot.value
        assertTrue(snap1.hasTrashFolder)
        assertEquals(setOf(favLinkId, lmId), snap1.favoriteTargetIds)
        assertEquals(personalLm, snap1.resolvedTarget(favLink))
        assertTrue(snap1.canMutate(personalLm))
        assertTrue(snap1.canMutate(favLink))
        assertTrue(snap1.canToggleFavorite(personalLm))
        assertFalse(snap1.landmarkTree.subfolders.single().isLoaded)

        // 1. Unrelated folder update via incremental copyWithSingleFolderItems -> reference-equal.
        val textureItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = texturesId,
            name = "Brick Albedo",
            description = "",
            assetType = 0,
            invType = 0,
            assetId = UUID.randomUUID(),
        )
        val afterUnrelatedDelta = session.inventory.value.copyWithSingleFolderItems(
            folderId = texturesId,
            folderItems = listOf(textureItem),
            loaded = session.inventory.value.loaded + texturesId,
        )
        setInventory(session, afterUnrelatedDelta)
        assertSame(
            "Unrelated folder delta must keep placesInventorySnapshot reference-equal",
            snap1,
            session.placesInventorySnapshot.value,
        )

        // 2. Unrelated folder update via reflection-style copy() -> still reference-equal.
        val afterUnrelatedCopy = session.inventory.value.copy(
            items = session.inventory.value.items + (
                texturesId to listOf(
                    textureItem,
                    textureItem.copy(id = UUID.randomUUID(), name = "Brick Normal"),
                )
                ),
        )
        setInventory(session, afterUnrelatedCopy)
        assertSame(
            "Unrelated folder copy() must keep placesInventorySnapshot reference-equal",
            snap1,
            session.placesInventorySnapshot.value,
        )

        // 3. Landmark subfolder loaded flag changes (even with zero new items) -> snapshot updates.
        val afterSubfolderLoaded = session.inventory.value.copyWithSingleFolderItems(
            folderId = subFolderId,
            folderItems = emptyList(),
            loaded = session.inventory.value.loaded + subFolderId,
        )
        setInventory(session, afterSubfolderLoaded)
        val snap2 = session.placesInventorySnapshot.value
        assertNotSame("Landmark subfolder loaded flag change must publish a new snapshot", snap1, snap2)
        assertTrue(snap2.landmarkTree.subfolders.single().isLoaded)

        // 4. Adding a landmark updates tree, lookup maps, and mutability immediately.
        val clubLmId = UUID.fromString("00000000-0000-4000-8000-000000000914")
        val clubLm = InventoryItem(
            id = clubLmId,
            parentId = subFolderId,
            name = "Neon Lounge",
            description = "",
            assetType = 3,
            invType = 3,
            assetId = UUID.randomUUID(),
        )
        setInventory(
            session,
            session.inventory.value.copyWithSingleFolderItems(
                folderId = subFolderId,
                folderItems = listOf(clubLm),
            ),
        )
        val snap3 = session.placesInventorySnapshot.value
        assertNotSame(snap2, snap3)
        assertEquals(listOf(clubLm), snap3.landmarkTree.subfolders.single().directLandmarks)
        assertTrue(snap3.canMutate(clubLm))
        assertTrue(snap3.canToggleFavorite(clubLm))

        // 5. Removing Trash folder updates hasTrashFolder immediately.
        setInventory(
            session,
            session.inventory.value.copy(
                folders = session.inventory.value.folders - trashId,
            ),
        )
        val snap4 = session.placesInventorySnapshot.value
        assertNotSame(snap3, snap4)
        assertFalse(snap4.hasTrashFolder)
    }

    @Test
    fun `placesInventorySnapshot marks library landmarks and embedded notecard landmarks appropriately`() = withTestSession { session ->
        val libLmId = UUID.fromString("00000000-0000-4000-8000-000000000921")
        val favLinkToLibId = UUID.fromString("00000000-0000-4000-8000-000000000922")
        val libLm = InventoryItem(
            id = libLmId,
            parentId = libraryLandmarksId,
            name = "Welcome Hub",
            description = "",
            assetType = 3,
            invType = 3,
            assetId = UUID.randomUUID(),
            ownerId = libraryOwnerId,
        )
        val favLinkToLib = InventoryItem(
            id = favLinkToLibId,
            parentId = favoritesId,
            name = "Welcome Hub",
            description = "",
            assetType = 24,
            invType = 3,
            assetId = libLmId,
        )
        setInventory(
            session,
            InventoryState(
                rootId = rootId,
                folders = baseFolders(),
                items = mapOf(
                    libraryLandmarksId to listOf(libLm),
                    favoritesId to listOf(favLinkToLib),
                ),
                loaded = setOf(rootId, favoritesId, libraryLandmarksId),
                libraryRootId = libraryRootId,
                libraryOwnerId = libraryOwnerId,
            ),
        )

        val snap = session.placesInventorySnapshot.value
        assertEquals(libLm, snap.resolvedTarget(favLinkToLib))
        assertFalse("Library-backed favorite link must be non-mutable", snap.canMutate(favLinkToLib))

        val embeddedNotecardLandmark = InventoryItem(
            id = UUID.randomUUID(),
            parentId = Messages.NULL_UUID,
            name = "Embedded",
            description = "",
            assetType = 3,
            invType = 3,
            assetId = UUID.randomUUID(),
        )
        assertFalse(snap.canToggleFavorite(embeddedNotecardLandmark))
    }
}

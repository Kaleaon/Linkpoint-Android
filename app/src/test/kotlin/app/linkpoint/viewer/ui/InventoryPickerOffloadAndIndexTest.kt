package app.linkpoint.viewer.ui

import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Test
import java.util.Random
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

/**
 * Behavioral tests for bounded top-80 task-inventory candidate selection and
 * `TeleportScreen` landmark projection via `InventoryState.extractAllLandmarks()`.
 */
class InventoryPickerOffloadAndIndexTest {

    @Test
    fun filterAddToTaskInventoryCandidatesBoundedHeapMatchesFullSortExcludesLinksTrashLibraryAndFiltersByNameOrType() = runBlocking {
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000601")
        val objectsId = UUID.fromString("00000000-0000-4000-8000-000000000602")
        val scriptsId = UUID.fromString("00000000-0000-4000-8000-000000000603")
        val trashId = UUID.fromString("00000000-0000-4000-8000-000000000604")
        val trashSubId = UUID.fromString("00000000-0000-4000-8000-000000000605")
        val libRootId = UUID.fromString("00000000-0000-4000-8000-000000000606")
        val libOwnerId = UUID.fromString("ba2a564a-f0f1-4b82-9c61-b7520bfcd09f")
        val detachedLibParentId = UUID.fromString("00000000-0000-4000-8000-000000000607")

        val rng = Random(1234L)
        val prefixes = arrayOf("Alpha", "beta", "Gamma", "delta", "Epsilon", "zeta", "Omega")
        val personalObjects = ArrayList<InventoryItem>(180)
        for (i in 0 until 180) {
            val prefix = prefixes[rng.nextInt(prefixes.size)]
            val code = rng.nextInt(100_000).toString().padStart(5, '0')
            val _ = personalObjects.add(
                InventoryItem(
                    id = UUID(600L, i.toLong()),
                    parentId = objectsId,
                    name = "$prefix-Widget-$code-$i",
                    assetType = InventoryActionLogic.ASSET_OBJECT,
                    invType = InventoryActionLogic.ASSET_OBJECT,
                    description = "",
                    assetId = UUID(60L, i.toLong()),
                ),
            )
        }
        val scriptItem = InventoryItem(
            id = UUID(600L, 500L),
            parentId = scriptsId,
            name = "ZzDoorController",
            assetType = InventoryActionLogic.ASSET_SCRIPT,
            invType = InventoryActionLogic.ASSET_SCRIPT,
            description = "",
            assetId = UUID(60L, 500L),
        )
        val linkItem = InventoryItem(
            id = UUID(600L, 501L),
            parentId = objectsId,
            name = "AAA Link Item",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = InventoryActionLogic.ASSET_OBJECT,
            description = "",
            assetId = personalObjects.first().id,
        )
        val trashItem = InventoryItem(
            id = UUID(600L, 502L),
            parentId = trashId,
            name = "AAA Trashed Item",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = InventoryActionLogic.ASSET_OBJECT,
            description = "",
            assetId = UUID(60L, 502L),
        )
        val nestedTrashItem = InventoryItem(
            id = UUID(600L, 503L),
            parentId = trashSubId,
            name = "AAA Nested Trash",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = InventoryActionLogic.ASSET_OBJECT,
            description = "",
            assetId = UUID(60L, 503L),
        )
        val libItem = InventoryItem(
            id = UUID(600L, 504L),
            parentId = libRootId,
            name = "AAA Library Item",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = InventoryActionLogic.ASSET_OBJECT,
            description = "",
            assetId = UUID(60L, 504L),
            ownerId = libOwnerId,
        )
        val detachedLibItem = InventoryItem(
            id = UUID(600L, 505L),
            parentId = detachedLibParentId,
            name = "AAA Detached Library Item",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = InventoryActionLogic.ASSET_OBJECT,
            description = "",
            assetId = UUID(60L, 505L),
            ownerId = libOwnerId,
        )

        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libRootId,
            libraryOwnerId = libOwnerId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                objectsId to InventoryFolder(objectsId, rootId, "Objects", 6, 1),
                scriptsId to InventoryFolder(scriptsId, rootId, "Scripts", 10, 1),
                trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1),
                trashSubId to InventoryFolder(trashSubId, trashId, "Old", -1, 1),
                libRootId to InventoryFolder(libRootId, null, "Library", 8, 1),
            ),
            items = mapOf(
                objectsId to (personalObjects + linkItem),
                scriptsId to listOf(scriptItem),
                trashId to listOf(trashItem),
                trashSubId to listOf(nestedTrashItem),
                libRootId to listOf(libItem),
                detachedLibParentId to listOf(detachedLibItem),
            ),
            loaded = setOf(rootId, objectsId, scriptsId, trashId, trashSubId, libRootId),
        )

        val expectedAllTop80 = (personalObjects + scriptItem)
            .sortedWith(Comparator { a, b -> String.CASE_INSENSITIVE_ORDER.compare(a.name, b.name) })
            .take(80)
        val actualAllTop80 = filterAddToTaskInventoryCandidates(state, "")
        assertEquals(80, actualAllTop80.size)
        assertEquals(expectedAllTop80, actualAllTop80)

        // Filter by item name
        val byName = filterAddToTaskInventoryCandidates(state, "doorcontroller")
        assertEquals(listOf(scriptItem), byName)

        // Filter by assetTypeLabel ("Script")
        val byTypeLabel = filterAddToTaskInventoryCandidates(state, "script")
        assertEquals(listOf(scriptItem), byTypeLabel)

        // Off-main-thread dispatch matches sync output and runs on worker thread
        val callerThread = Thread.currentThread().name
        val workerThread = AtomicReference<String?>(null)
        val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread {
                workerThread.set(Thread.currentThread().name)
                runnable.run()
            }.apply { name = "task-candidates-offload-worker" }
        }
        try {
            val asyncTop80 = filterAddToTaskInventoryCandidatesOffMainThread(
                inventoryState = state,
                query = "",
                dispatcher = executor.asCoroutineDispatcher(),
            )
            assertEquals(actualAllTop80, asyncTop80)
            assertNotEquals(callerThread, workerThread.get())
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun projectTeleportLandmarksUsesExtractAllLandmarksWithoutInitializingItemById() {
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000701")
        val landmarksId = UUID.fromString("00000000-0000-4000-8000-000000000702")
        val favoritesId = UUID.fromString("00000000-0000-4000-8000-000000000703")
        val trashId = UUID.fromString("00000000-0000-4000-8000-000000000704")
        val libRootId = UUID.fromString("00000000-0000-4000-8000-000000000705")

        val harborAssetId = UUID.fromString("20000000-0000-4000-8000-000000000701")
        val plazaAssetId = UUID.fromString("20000000-0000-4000-8000-000000000702")
        val favOnlyAssetId = UUID.fromString("20000000-0000-4000-8000-000000000703")

        val harborLm = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000701"),
            parentId = landmarksId,
            name = "Harbor View",
            assetType = InventoryActionLogic.ASSET_LANDMARK,
            invType = InventoryActionLogic.ASSET_LANDMARK,
            description = "Waterfront",
            assetId = harborAssetId,
        )
        val alphaLm = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000702"),
            parentId = landmarksId,
            name = "alpha Plaza",
            assetType = InventoryActionLogic.ASSET_LANDMARK,
            invType = InventoryActionLogic.ASSET_LANDMARK,
            description = "Center",
            assetId = plazaAssetId,
        )
        val nullAssetLm = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000703"),
            parentId = landmarksId,
            name = "Broken Landmark",
            assetType = InventoryActionLogic.ASSET_LANDMARK,
            invType = InventoryActionLogic.ASSET_LANDMARK,
            description = "",
            assetId = null,
        )
        val dupFavLm = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000704"),
            parentId = favoritesId,
            name = "Harbor View",
            assetType = InventoryActionLogic.ASSET_LANDMARK,
            invType = InventoryActionLogic.ASSET_LANDMARK,
            description = "Waterfront",
            assetId = harborAssetId,
        )
        val favOnlyLm = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000705"),
            parentId = favoritesId,
            name = "Cafe Spot",
            assetType = InventoryActionLogic.ASSET_LANDMARK,
            invType = InventoryActionLogic.ASSET_LANDMARK,
            description = "",
            assetId = favOnlyAssetId,
        )
        val trashLm = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000706"),
            parentId = trashId,
            name = "Deleted Landmark",
            assetType = InventoryActionLogic.ASSET_LANDMARK,
            invType = InventoryActionLogic.ASSET_LANDMARK,
            description = "",
            assetId = UUID.fromString("20000000-0000-4000-8000-000000000706"),
        )
        val libLm = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000707"),
            parentId = libRootId,
            name = "Library Landmark",
            assetType = InventoryActionLogic.ASSET_LANDMARK,
            invType = InventoryActionLogic.ASSET_LANDMARK,
            description = "",
            assetId = UUID.fromString("20000000-0000-4000-8000-000000000707"),
        )
        val nonLandmark = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000708"),
            parentId = landmarksId,
            name = "Not A Landmark",
            assetType = InventoryActionLogic.ASSET_TEXTURE,
            invType = 0,
            description = "",
            assetId = UUID.fromString("20000000-0000-4000-8000-000000000708"),
        )

        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libRootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                landmarksId to InventoryFolder(landmarksId, rootId, "Landmarks", 3, 1),
                favoritesId to InventoryFolder(favoritesId, rootId, "Favorites", 23, 1),
                trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1),
                libRootId to InventoryFolder(libRootId, null, "Library", 8, 1),
            ),
            items = mapOf(
                landmarksId to listOf(harborLm, alphaLm, nullAssetLm, nonLandmark),
                favoritesId to listOf(dupFavLm, favOnlyLm),
                trashId to listOf(trashLm),
                libRootId to listOf(libLm),
            ),
            loaded = setOf(rootId, landmarksId, favoritesId, trashId, libRootId),
        )

        val isItemByIdInitialized = InventoryState::class.java
            .declaredMethods
            .first { it.name.startsWith("isItemByIdInitialized") && it.parameterCount == 0 }
        assertFalse(isItemByIdInitialized.invoke(state) as Boolean)
        val projected = projectTeleportLandmarks(state)
        assertFalse(
            "projectTeleportLandmarks must use extractAllLandmarks() without initializing itemById",
            isItemByIdInitialized.invoke(state) as Boolean,
        )
        assertEquals(
            listOf(alphaLm.id, favOnlyLm.id, harborLm.id),
            projected.map { it.id },
        )
    }
}

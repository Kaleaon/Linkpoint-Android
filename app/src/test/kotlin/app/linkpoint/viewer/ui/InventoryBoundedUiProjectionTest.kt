package app.linkpoint.viewer.ui

import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors

class InventoryBoundedUiProjectionTest {

    @Test
    fun pruneSelectionChecksOnlySelectedIdsAndPrunesMissingEntries() {
        val rootId = UUID(0, 1)
        val folderId = UUID(0, 2)
        val itemId = UUID(1, 1)
        val missingId = UUID(1, 99)

        val state = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, UUID(0, 0), "Root", typeDefault = 8, version = 1),
                folderId to InventoryFolder(folderId, rootId, "Subfolder", typeDefault = -1, version = 1),
            ),
            items = mapOf(
                folderId to listOf(
                    InventoryItem(
                        id = itemId,
                        parentId = folderId,
                        name = "Shirt",
                        assetType = 5,
                        invType = 18,
                        description = "",
                        assetId = UUID(2, 1),
                    ),
                ),
            ),
            loaded = setOf(rootId, folderId),
        )

        val empty = InventorySelectionState()
        assertSame(empty, InventoryActionLogic.pruneSelection(empty, state))

        val allValid = InventorySelectionState(isMultiSelectMode = true, selectedIds = setOf(folderId, itemId))
        assertSame(allValid, InventoryActionLogic.pruneSelection(allValid, state))

        val mixed = InventorySelectionState(isMultiSelectMode = true, selectedIds = setOf(folderId, itemId, missingId))
        val pruned = InventoryActionLogic.pruneSelection(mixed, state)
        assertEquals(setOf(folderId, itemId), pruned.selectedIds)
        assertTrue(pruned.isMultiSelectMode)
    }

    @Test
    fun projectInventoryTexturesOffMainThreadFiltersDeduplicatesSortsAndRunsOffCallerThread() = runBlocking {
        val folderA = UUID(0, 10)
        val folderB = UUID(0, 11)
        val dupAssetId = UUID(10, 1)
        val alphaAssetId = UUID(10, 2)
        val zetaAssetId = UUID(10, 3)

        val items = mapOf(
            folderA to listOf(
                InventoryItem(UUID(1, 1), folderA, "zeta Texture", assetType = 0, invType = 0, description = "", assetId = zetaAssetId),
                InventoryItem(UUID(1, 2), folderA, "Dup Texture", assetType = 0, invType = 0, description = "", assetId = dupAssetId),
                InventoryItem(UUID(1, 3), folderA, "Not A Texture", assetType = 6, invType = 6, description = "", assetId = UUID(10, 4)),
                InventoryItem(UUID(1, 4), folderA, "Null Asset Texture", assetType = 0, invType = 0, description = "", assetId = null),
            ),
            folderB to listOf(
                InventoryItem(UUID(1, 5), folderB, "Alpha Texture", assetType = 0, invType = 0, description = "", assetId = alphaAssetId),
                InventoryItem(UUID(1, 6), folderB, "Dup Texture Copy", assetType = 0, invType = 0, description = "", assetId = dupAssetId),
            ),
        )

        val callerThread = Thread.currentThread().name
        var workerThread = ""
        val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "texture-projection-worker").apply { isDaemon = true }
        }
        val bgDispatcher = executor.asCoroutineDispatcher()
        try {
            val projection = kotlinx.coroutines.withContext(bgDispatcher) {
                workerThread = Thread.currentThread().name
                projectInventoryTexturesOffMainThread(items, bgDispatcher)
            }
            assertTrue(workerThread.startsWith("texture-projection-worker"))
            assertFalse(workerThread == callerThread)
            assertEquals(listOf("Alpha Texture", "Dup Texture", "zeta Texture"), projection.textures.map { it.name })
            assertEquals("Alpha Texture", projection.nameByAssetId[alphaAssetId])
            assertEquals("Dup Texture", projection.nameByAssetId[dupAssetId])
            assertEquals("zeta Texture", projection.nameByAssetId[zetaAssetId])
            assertEquals(3, projection.nameByAssetId.size)
        } finally {
            bgDispatcher.close()
            executor.shutdownNow()
        }
    }

    @Test
    fun uiScreensAvoidMainThreadFullInventoryScansAndPinActiveNavigationPath() {
        val infoSrc = listOf(
            File("src/main/kotlin/app/linkpoint/viewer/ui/InfoScreens.kt"),
            File("app/src/main/kotlin/app/linkpoint/viewer/ui/InfoScreens.kt"),
        ).firstOrNull { it.exists() }?.readText()
            ?: error("Could not locate InfoScreens.kt")

        assertTrue(
            "InfoScreens must prune selection via InventoryActionLogic.pruneSelection",
            infoSrc.contains("InventoryActionLogic.pruneSelection(selectionState, inv)"),
        )
        assertFalse(
            "InfoScreens must not allocate full-inventory validIds set in multi-select pruning",
            infoSrc.contains("val validIds = buildSet"),
        )
        assertTrue(
            "InfoScreens must pin active navigation path on ViewerSession",
            infoSrc.contains("host.session.setActiveInventoryPath("),
        )

        val appearanceSrc = listOf(
            File("src/main/kotlin/app/linkpoint/viewer/ui/OutfitsAppearanceScreen.kt"),
            File("app/src/main/kotlin/app/linkpoint/viewer/ui/OutfitsAppearanceScreen.kt"),
        ).firstOrNull { it.exists() }?.readText()
            ?: error("Could not locate OutfitsAppearanceScreen.kt")

        assertTrue(
            "OutfitsAppearanceScreen must project textures off the main thread on Dispatchers.Default",
            appearanceSrc.contains("projectInventoryTexturesOffMainThread(inv.items, Dispatchers.Default)"),
        )
    }
}

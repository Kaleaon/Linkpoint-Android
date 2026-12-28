package app.linkpoint.viewer.ui

import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.ScreenSubViewRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class InventoryNavigationHistoryTest {

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val folderA = UUID.fromString("00000000-0000-4000-8000-000000000010")
    private val folderB = UUID.fromString("00000000-0000-4000-8000-000000000020")
    private val folderC = UUID.fromString("00000000-0000-4000-8000-000000000030")
    private val folderChild = UUID.fromString("00000000-0000-4000-8000-000000000040")
    private val libRootId = UUID.fromString("00000000-0000-4000-8000-000000000100")
    private val libFolderId = UUID.fromString("00000000-0000-4000-8000-000000000110")

    private fun sampleInventory(includeFolderB: Boolean = true, childParent: UUID = folderA): InventoryState {
        val folders = linkedMapOf(
            rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
            folderA to InventoryFolder(folderA, rootId, "Folder A", -1, 1),
            folderC to InventoryFolder(folderC, rootId, "Folder C", -1, 1),
            folderChild to InventoryFolder(folderChild, childParent, "Child", -1, 1),
            libRootId to InventoryFolder(libRootId, null, "Library", -1, 1),
            libFolderId to InventoryFolder(libFolderId, libRootId, "Library Clothing", -1, 1),
        )
        if (includeFolderB) {
            folders[folderB] = InventoryFolder(folderB, rootId, "Folder B", -1, 1)
        }
        return InventoryState(
            rootId = rootId,
            libraryRootId = libRootId,
            folders = folders,
            loaded = folders.keys.toSet(),
        )
    }

    @Test
    fun backAndForwardRestorePreviousLocationsAndNewNavigationClearsForwardStack() {
        val inv = sampleInventory()
        val locA = InventoryNavigationLocation(InventoryTab.ALL, listOf(folderA))
        val locB = InventoryNavigationLocation(InventoryTab.ALL, listOf(folderB))
        val locC = InventoryNavigationLocation(InventoryTab.ALL, listOf(folderC))

        var history = InventoryNavigationHistoryState()
        assertFalse(history.canGoBack)
        assertFalse(history.canGoForward)

        // Jump from Folder A to Folder B
        history = history.recordTransition(from = locA, to = locB)
        assertTrue(history.canGoBack)
        assertFalse(history.canGoForward)

        // Step Back -> restores Folder A, pushes Folder B to forwardStack
        val backResult = history.stepBack(current = locB, inv = inv)
        assertEquals(locA, backResult.target)
        history = backResult.state
        assertFalse(history.canGoBack)
        assertTrue(history.canGoForward)

        // Step Forward -> returns to Folder B
        val fwdResult = history.stepForward(current = locA, inv = inv)
        assertEquals(locB, fwdResult.target)
        history = fwdResult.state
        assertTrue(history.canGoBack)
        assertFalse(history.canGoForward)

        // Step Back to A, then navigate to C -> clears forward stack
        val backAgain = history.stepBack(current = locB, inv = inv)
        history = backAgain.state
        assertTrue(history.canGoForward)

        history = history.recordTransition(from = locA, to = locC)
        assertTrue(history.canGoBack)
        assertFalse(history.canGoForward)
        assertEquals(listOf(locA), history.backStack)
    }

    @Test
    fun findOriginalCrossTabJumpRestoresPersonalFolderOnBack() {
        val inv = sampleInventory()
        val personalLoc = InventoryNavigationLocation(InventoryTab.ALL, listOf(folderA))
        val libraryLoc = InventoryNavigationLocation(InventoryTab.LIBRARY, listOf(libFolderId))

        var history = InventoryNavigationHistoryState()
            .recordTransition(from = personalLoc, to = libraryLoc)

        val back = history.stepBack(current = libraryLoc, inv = inv)
        assertEquals(personalLoc, back.target)
        history = back.state

        val forward = history.stepForward(current = personalLoc, inv = inv)
        assertEquals(libraryLoc, forward.target)
    }

    @Test
    fun boundedCapacityEvictsOldestEntries() {
        var history = InventoryNavigationHistoryState(maxCapacity = 3)
        val locations = (1..6).map { idx ->
            InventoryNavigationLocation(
                tab = InventoryTab.ALL,
                path = listOf(UUID.fromString("00000000-0000-4000-8000-00000000000$idx")),
            )
        }
        for (i in 0 until locations.lastIndex) {
            history = history.recordTransition(from = locations[i], to = locations[i + 1])
        }
        assertEquals(3, history.backStack.size)
        assertEquals(listOf(locations[2], locations[3], locations[4]), history.backStack)
    }

    @Test
    fun missingTargetIsSkippedAndReconciledWhenFolderMoved() {
        val locA = InventoryNavigationLocation(InventoryTab.ALL, listOf(folderA))
        val locB = InventoryNavigationLocation(InventoryTab.ALL, listOf(folderB))
        val locChild = InventoryNavigationLocation(InventoryTab.ALL, listOf(folderA, folderChild))

        var history = InventoryNavigationHistoryState()
            .recordTransition(from = locChild, to = locB)
            .recordTransition(from = locB, to = locA)

        // Folder B was deleted and folderChild was moved under folderC
        val updatedInv = sampleInventory(includeFolderB = false, childParent = folderC)
        val stepBack = history.stepBack(current = locA, inv = updatedInv)
        assertEquals(1, stepBack.skippedStaleCount)
        assertEquals(
            InventoryNavigationLocation(InventoryTab.ALL, listOf(folderC, folderChild)),
            stepBack.target,
        )
    }

    @Test
    fun pruneMissingRemovesDeletedFoldersAndClearResetsStacks() {
        val locA = InventoryNavigationLocation(InventoryTab.ALL, listOf(folderA))
        val locB = InventoryNavigationLocation(InventoryTab.ALL, listOf(folderB))
        val locC = InventoryNavigationLocation(InventoryTab.ALL, listOf(folderC))

        var history = InventoryNavigationHistoryState()
            .recordTransition(from = locA, to = locB)
            .recordTransition(from = locB, to = locC)

        val pruned = history.pruneMissing(sampleInventory(includeFolderB = false))
        assertEquals(listOf(locA), pruned.backStack)

        val onlyMissing = InventoryNavigationHistoryState(backStack = listOf(locB))
        val step = onlyMissing.stepBack(current = locC, inv = sampleInventory(includeFolderB = false))
        assertNull(step.target)
        assertEquals(1, step.skippedStaleCount)
        assertFalse(step.state.canGoBack)

        val cleared = pruned.clear()
        assertFalse(cleared.canGoBack)
        assertFalse(cleared.canGoForward)
    }

    @Test
    fun controllerRecordsTabSwitchesAndRestoresNestedPathOnBackAndForward() {
        val inv = sampleInventory()
        val subViews = ScreenSubViewRegistry()
        val controller = InventoryNavigationController(subViews = subViews)

        controller.navigateToAllPath(listOf(folderA, folderChild))
        assertEquals(listOf(folderA, folderChild), controller.allPath.value)
        assertEquals(InventoryTab.ALL, controller.activeTab())

        // Switch to Recent -> records prior nested All folder path in Back history.
        controller.selectTab("recent")
        assertEquals(InventoryTab.RECENT, controller.activeTab())
        assertEquals(listOf(folderA, folderChild), controller.allPath.value)
        assertTrue(controller.history.value.canGoBack)

        // Step Back -> restores All tab and exact nested folder path.
        val backFromRecent = controller.stepBack(inv)
        assertEquals(InventoryNavigationLocation(InventoryTab.ALL, listOf(folderA, folderChild)), backFromRecent.target)
        assertEquals(InventoryTab.ALL, controller.activeTab())
        assertEquals(listOf(folderA, folderChild), controller.allPath.value)
        assertTrue(controller.history.value.canGoForward)

        // Step Forward -> returns to Recent.
        val forwardToRecent = controller.stepForward(inv)
        assertEquals(InventoryNavigationLocation(InventoryTab.RECENT, emptyList()), forwardToRecent.target)
        assertEquals(InventoryTab.RECENT, controller.activeTab())

        // Switch to Library -> records Recent, Back twice restores nested All folder.
        controller.selectTab("library")
        assertEquals(InventoryTab.LIBRARY, controller.activeTab())
        val backToRecent = controller.stepBack(inv)
        assertEquals(InventoryTab.RECENT, backToRecent.target?.tab)
        val backToNestedAll = controller.stepBack(inv)
        assertEquals(InventoryNavigationLocation(InventoryTab.ALL, listOf(folderA, folderChild)), backToNestedAll.target)
        assertEquals(InventoryTab.ALL, controller.activeTab())
        assertEquals(listOf(folderA, folderChild), controller.allPath.value)
    }

    @Test
    fun controllerFolderOpenTabJumpRecordsSourceTabInHistory() {
        val inv = sampleInventory()
        val subViews = ScreenSubViewRegistry()
        val controller = InventoryNavigationController(subViews = subViews)

        controller.selectTab("inbox", recordHistory = false)
        assertEquals(InventoryTab.INBOX, controller.activeTab())
        assertFalse(controller.history.value.canGoBack)

        controller.navigateToLocation(InventoryNavigationLocation(InventoryTab.ALL, listOf(folderA)))
        assertEquals(InventoryTab.ALL, controller.activeTab())
        assertEquals(listOf(folderA), controller.allPath.value)

        val back = controller.stepBack(inv)
        assertEquals(InventoryNavigationLocation(InventoryTab.INBOX, emptyList()), back.target)
        assertEquals(InventoryTab.INBOX, controller.activeTab())

        val forward = controller.stepForward(inv)
        assertEquals(InventoryNavigationLocation(InventoryTab.ALL, listOf(folderA)), forward.target)
        assertEquals(InventoryTab.ALL, controller.activeTab())
        assertEquals(listOf(folderA), controller.allPath.value)
    }

    @Test
    fun controllerReconcileAndPruneUpdatesPathsAndHistoryAndResetClearsAllState() {
        val subViews = ScreenSubViewRegistry()
        val controller = InventoryNavigationController(subViews = subViews)

        controller.navigateToAllPath(listOf(folderA))
        controller.navigateToAllPath(listOf(folderB))
        controller.navigateToLibraryPath(listOf(libFolderId))
        controller.navigateToAllPath(listOf(folderB))

        // Delete folderB -> reconcileAndPrune drops folderB from both allPath and history.
        controller.reconcileAndPrune(sampleInventory(includeFolderB = false))
        assertTrue(controller.allPath.value.isEmpty())
        assertEquals(listOf(libFolderId), controller.libraryPath.value)
        assertFalse(controller.history.value.backStack.any { it.targetFolderId == folderB })

        // Reset clears allPath, libraryPath, and history stacks.
        controller.reset()
        assertTrue(controller.allPath.value.isEmpty())
        assertTrue(controller.libraryPath.value.isEmpty())
        assertFalse(controller.history.value.canGoBack)
        assertFalse(controller.history.value.canGoForward)
    }
}

package app.linkpoint.viewer.ui

import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class InventoryMultiPaneCoordinatorTest {

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val libraryRootId = UUID.fromString("00000000-0000-4000-8000-000000000002")
    private val folderAlpha = UUID.fromString("00000000-0000-4000-8000-000000000010")
    private val folderBeta = UUID.fromString("00000000-0000-4000-8000-000000000020")
    private val trashFolder = UUID.fromString("00000000-0000-4000-8000-000000000030")
    private val currentOutfitFolder = UUID.fromString("00000000-0000-4000-8000-000000000040")
    private val librarySubFolder = UUID.fromString("00000000-0000-4000-8000-000000000050")

    private fun sampleInventory(): InventoryState = InventoryState(
        rootId = rootId,
        libraryRootId = libraryRootId,
        folders = linkedMapOf(
            rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
            folderAlpha to InventoryFolder(folderAlpha, rootId, "Folder Alpha", -1, 1),
            folderBeta to InventoryFolder(folderBeta, rootId, "Folder Beta", -1, 1),
            trashFolder to InventoryFolder(trashFolder, rootId, "Trash", 14, 1),
            currentOutfitFolder to InventoryFolder(
                currentOutfitFolder,
                rootId,
                "Current Outfit",
                46,
                1,
            ),
            libraryRootId to InventoryFolder(libraryRootId, null, "Library", 8, 1),
            librarySubFolder to InventoryFolder(librarySubFolder, libraryRootId, "Library Clothing", -1, 1),
        ),
        loaded = setOf(rootId, folderAlpha, folderBeta, trashFolder, currentOutfitFolder, libraryRootId, librarySubFolder),
    )

    @Test
    fun perInstanceNavigationStateIsIsolatedAcrossPanes() {
        val coordinator = InventoryMultiPaneCoordinator()
        val _ = coordinator.updatePane(InventoryMultiPaneCoordinator.PRIMARY_INSTANCE_ID) {
            it.copy(path = listOf(folderAlpha), filterQuery = "jacket", activeSubView = "all")
        }
        val _ = coordinator.updatePane(InventoryMultiPaneCoordinator.DUAL_PANE_SECONDARY_ID) {
            it.copy(path = listOf(folderBeta), filterQuery = "boots", activeSubView = "recent")
        }
        val _ = coordinator.updatePane("inventory#2") {
            it.copy(path = listOf(rootId), filterQuery = "", activeSubView = "library", libraryPath = listOf(librarySubFolder))
        }

        assertEquals(listOf(folderAlpha), coordinator.paneState(InventoryMultiPaneCoordinator.PRIMARY_INSTANCE_ID).path)
        assertEquals("jacket", coordinator.paneState(InventoryMultiPaneCoordinator.PRIMARY_INSTANCE_ID).filterQuery)
        assertEquals(listOf(folderBeta), coordinator.paneState(InventoryMultiPaneCoordinator.DUAL_PANE_SECONDARY_ID).path)
        assertEquals("boots", coordinator.paneState(InventoryMultiPaneCoordinator.DUAL_PANE_SECONDARY_ID).filterQuery)
        assertEquals("recent", coordinator.paneState(InventoryMultiPaneCoordinator.DUAL_PANE_SECONDARY_ID).activeSubView)
        assertEquals("library", coordinator.paneState("inventory#2").activeSubView)
        assertEquals(listOf(librarySubFolder), coordinator.paneState("inventory#2").libraryPath)
    }

    @Test
    fun mountRefcountingStartsCrawlOnFirstMountAndStopsOnLastUnmount() {
        val coordinator = InventoryMultiPaneCoordinator()

        assertTrue(coordinator.onPaneMounted(InventoryMultiPaneCoordinator.PRIMARY_INSTANCE_ID, "Inventory"))
        assertFalse(coordinator.onPaneMounted(InventoryMultiPaneCoordinator.DUAL_PANE_SECONDARY_ID, "Other Pane"))
        assertFalse(coordinator.onPaneMounted("inventory#2", "Inventory #2"))
        assertEquals(3, coordinator.mountedInstances.value.size)

        assertFalse(coordinator.onPaneUnmounted("inventory#2"))
        assertFalse(coordinator.onPaneUnmounted(InventoryMultiPaneCoordinator.DUAL_PANE_SECONDARY_ID))
        assertTrue(coordinator.onPaneUnmounted(InventoryMultiPaneCoordinator.PRIMARY_INSTANCE_ID))
        assertTrue(coordinator.mountedInstances.value.isEmpty())
    }

    @Test
    fun resolveOtherPaneTargetReturnsWritableFolderAndRejectsReadOnlyDestinations() {
        val coordinator = InventoryMultiPaneCoordinator()
        val inv = sampleInventory()

        val _ = coordinator.onPaneMounted(InventoryMultiPaneCoordinator.PRIMARY_INSTANCE_ID, "Inventory")
        val _ = coordinator.updatePane(InventoryMultiPaneCoordinator.PRIMARY_INSTANCE_ID) {
            it.copy(path = listOf(folderAlpha), currentFolderId = folderAlpha)
        }

        // Only one pane mounted -> no other pane target.
        assertNull(coordinator.resolveOtherPaneTarget(InventoryMultiPaneCoordinator.PRIMARY_INSTANCE_ID, inv))

        // Mount secondary pane on writable Folder Beta -> valid target.
        val _ = coordinator.onPaneMounted(InventoryMultiPaneCoordinator.DUAL_PANE_SECONDARY_ID, "Other Pane")
        val _ = coordinator.updatePane(InventoryMultiPaneCoordinator.DUAL_PANE_SECONDARY_ID) {
            it.copy(path = listOf(folderBeta), activeSubView = "all", currentFolderId = folderBeta)
        }

        val targetFromPrimary = coordinator.resolveOtherPaneTarget(InventoryMultiPaneCoordinator.PRIMARY_INSTANCE_ID, inv)
        assertNotNull(targetFromPrimary)
        assertEquals(InventoryMultiPaneCoordinator.DUAL_PANE_SECONDARY_ID, targetFromPrimary?.instanceId)
        assertEquals(folderBeta, targetFromPrimary?.folder?.id)
        assertEquals("Folder Beta", targetFromPrimary?.folder?.name)
        assertTrue(coordinator.isTargetForAnotherPane(InventoryMultiPaneCoordinator.DUAL_PANE_SECONDARY_ID, inv))

        // Trash is rejected as a paste/transfer target.
        val _ = coordinator.updatePane(InventoryMultiPaneCoordinator.DUAL_PANE_SECONDARY_ID) {
            it.copy(path = listOf(trashFolder), currentFolderId = trashFolder)
        }
        assertNull(coordinator.resolveOtherPaneTarget(InventoryMultiPaneCoordinator.PRIMARY_INSTANCE_ID, inv))

        // Current Outfit is rejected.
        val _ = coordinator.updatePane(InventoryMultiPaneCoordinator.DUAL_PANE_SECONDARY_ID) {
            it.copy(path = listOf(currentOutfitFolder), currentFolderId = currentOutfitFolder)
        }
        assertNull(coordinator.resolveOtherPaneTarget(InventoryMultiPaneCoordinator.PRIMARY_INSTANCE_ID, inv))

        // Library folder is rejected.
        val _ = coordinator.updatePane(InventoryMultiPaneCoordinator.DUAL_PANE_SECONDARY_ID) {
            it.copy(path = listOf(librarySubFolder), activeSubView = "library", currentFolderId = librarySubFolder)
        }
        assertNull(coordinator.resolveOtherPaneTarget(InventoryMultiPaneCoordinator.PRIMARY_INSTANCE_ID, inv))

        // Non-folder views (e.g., Recent with null currentFolderId) are rejected.
        val _ = coordinator.updatePane(InventoryMultiPaneCoordinator.DUAL_PANE_SECONDARY_ID) {
            it.copy(activeSubView = "recent", currentFolderId = null)
        }
        assertNull(coordinator.resolveOtherPaneTarget(InventoryMultiPaneCoordinator.PRIMARY_INSTANCE_ID, inv))
    }

    @Test
    fun disposePaneRemovesSecondaryStateWithoutTouchingPrimary() {
        val coordinator = InventoryMultiPaneCoordinator()
        val _ = coordinator.updatePane(InventoryMultiPaneCoordinator.PRIMARY_INSTANCE_ID) {
            it.copy(path = listOf(folderAlpha), currentFolderId = folderAlpha)
        }
        val _ = coordinator.updatePane("inventory#2") {
            it.copy(path = listOf(folderBeta), currentFolderId = folderBeta)
        }
        val _ = coordinator.onPaneMounted(InventoryMultiPaneCoordinator.PRIMARY_INSTANCE_ID, "Inventory")
        val _ = coordinator.onPaneMounted("inventory#2", "Inventory #2")

        coordinator.disposePane("inventory#2")
        assertFalse(coordinator.mountedInstances.value.contains("inventory#2"))
        // Primary remains intact.
        assertEquals(listOf(folderAlpha), coordinator.paneState(InventoryMultiPaneCoordinator.PRIMARY_INSTANCE_ID).path)
        // Re-fetching inventory#2 yields fresh state.
        assertTrue(coordinator.paneState("inventory#2").path.isEmpty())

        // Disposing primary is a no-op for its stored state.
        coordinator.disposePane(InventoryMultiPaneCoordinator.PRIMARY_INSTANCE_ID)
        assertEquals(listOf(folderAlpha), coordinator.paneState(InventoryMultiPaneCoordinator.PRIMARY_INSTANCE_ID).path)
    }

    @Test
    fun dualPaneToggleAndClearResetCoordinatorState() {
        val coordinator = InventoryMultiPaneCoordinator()
        assertFalse(coordinator.dualPaneEnabled.value)

        coordinator.setDualPaneEnabled(true)
        assertTrue(coordinator.dualPaneEnabled.value)
        val _ = coordinator.updatePane(InventoryMultiPaneCoordinator.PRIMARY_INSTANCE_ID) {
            it.copy(path = listOf(folderAlpha))
        }
        val _ = coordinator.onPaneMounted(InventoryMultiPaneCoordinator.PRIMARY_INSTANCE_ID, "Inventory")

        coordinator.clear()
        assertFalse(coordinator.dualPaneEnabled.value)
        assertTrue(coordinator.mountedInstances.value.isEmpty())
        assertTrue(coordinator.paneState(InventoryMultiPaneCoordinator.PRIMARY_INSTANCE_ID).path.isEmpty())
    }
}

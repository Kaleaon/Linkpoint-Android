package app.linkpoint.viewer.ui

import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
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
        assertTrue(coordinator.paneTargets.value.isEmpty())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun paneTargetsEmitsZeroUpdatesForEphemeralPaneMutations() = runTest {
        val coordinator = InventoryMultiPaneCoordinator()
        val emissions = mutableListOf<Map<String, InventoryPaneTargetSnapshot>>()
        val job = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            coordinator.paneTargets.collect { emissions.add(it) }
        }
        assertEquals(1, emissions.size)
        emissions.clear()

        // Mutating ephemeral fields on an unmounted pane emits 0 paneTargets updates.
        val _ = coordinator.updatePane(InventoryMultiPaneCoordinator.PRIMARY_INSTANCE_ID) {
            it.copy(
                filterQuery = "jacket",
                selectedIds = setOf(folderAlpha),
                activeSubView = "recent",
                path = listOf(folderAlpha),
                libraryPath = listOf(librarySubFolder),
                navigationHistory = InventoryNavigationHistoryState(
                    backStack = listOf(InventoryNavigationLocation(InventoryTab.ALL, emptyList())),
                ),
            )
        }
        assertEquals(0, emissions.size)

        // Mount both panes and establish writable folders; clear recorded routing updates.
        val _ = coordinator.onPaneMounted(InventoryMultiPaneCoordinator.PRIMARY_INSTANCE_ID, "Inventory")
        val _ = coordinator.updatePane(InventoryMultiPaneCoordinator.PRIMARY_INSTANCE_ID) {
            it.copy(currentFolderId = folderAlpha)
        }
        val _ = coordinator.onPaneMounted(InventoryMultiPaneCoordinator.DUAL_PANE_SECONDARY_ID, "Other Pane")
        val _ = coordinator.updatePane(InventoryMultiPaneCoordinator.DUAL_PANE_SECONDARY_ID) {
            it.copy(currentFolderId = folderBeta)
        }
        assertTrue(emissions.isNotEmpty())
        emissions.clear()

        // Mutating only filterQuery, selectedIds, activeSubView, path, libraryPath, or
        // navigationHistory on mounted panes must emit 0 paneTargets updates while still updating panes.
        val _ = coordinator.updatePane(InventoryMultiPaneCoordinator.PRIMARY_INSTANCE_ID) {
            it.copy(filterQuery = "boots")
        }
        val _ = coordinator.updatePane(InventoryMultiPaneCoordinator.PRIMARY_INSTANCE_ID) {
            it.copy(selectedIds = setOf(folderAlpha, folderBeta))
        }
        val _ = coordinator.updatePane(InventoryMultiPaneCoordinator.PRIMARY_INSTANCE_ID) {
            it.copy(activeSubView = "worn")
        }
        val _ = coordinator.updatePane(InventoryMultiPaneCoordinator.PRIMARY_INSTANCE_ID) {
            it.copy(path = listOf(folderBeta))
        }
        val _ = coordinator.updatePane(InventoryMultiPaneCoordinator.PRIMARY_INSTANCE_ID) {
            it.copy(libraryPath = listOf(librarySubFolder))
        }
        val _ = coordinator.updatePane(InventoryMultiPaneCoordinator.PRIMARY_INSTANCE_ID) {
            it.copy(
                navigationHistory = InventoryNavigationHistoryState(
                    backStack = listOf(InventoryNavigationLocation(InventoryTab.ALL, listOf(folderAlpha))),
                ),
            )
        }

        assertEquals(0, emissions.size)
        val primaryState = coordinator.paneState(InventoryMultiPaneCoordinator.PRIMARY_INSTANCE_ID)
        assertEquals("boots", primaryState.filterQuery)
        assertEquals(setOf(folderAlpha, folderBeta), primaryState.selectedIds)
        assertEquals("worn", primaryState.activeSubView)
        assertEquals(listOf(folderBeta), primaryState.path)
        assertEquals(listOf(librarySubFolder), primaryState.libraryPath)
        assertTrue(primaryState.navigationHistory.canGoBack)

        job.cancel()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun paneTargetsUpdatesAndPreservesTargetResolutionAcrossRoutingAndLifecycleEvents() = runTest {
        val coordinator = InventoryMultiPaneCoordinator()
        val inv = sampleInventory()
        val emissions = mutableListOf<Map<String, InventoryPaneTargetSnapshot>>()
        val job = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            coordinator.paneTargets.collect { emissions.add(it) }
        }
        emissions.clear()

        // onPaneMounted + currentFolderId change emit and resolve target via targetsSnapshot.
        val _ = coordinator.onPaneMounted(InventoryMultiPaneCoordinator.PRIMARY_INSTANCE_ID, "Inventory")
        val _ = coordinator.updatePane(InventoryMultiPaneCoordinator.PRIMARY_INSTANCE_ID) {
            it.copy(currentFolderId = folderAlpha)
        }
        val _ = coordinator.onPaneMounted("inventory#2", "Inventory #2")
        val _ = coordinator.updatePane("inventory#2") {
            it.copy(currentFolderId = folderBeta)
        }
        val _ = coordinator.onPaneMounted("inventory#3", "Inventory #3")
        val _ = coordinator.updatePane("inventory#3") {
            it.copy(currentFolderId = rootId)
        }
        assertEquals(6, emissions.size)

        // Most recently mounted/focused other pane (inventory#3) wins tie-breaking.
        val initialTarget = coordinator.resolveOtherPaneTarget(
            sourceInstanceId = InventoryMultiPaneCoordinator.PRIMARY_INSTANCE_ID,
            inv = inv,
            targetsSnapshot = coordinator.paneTargets.value,
        )
        assertEquals("inventory#3", initialTarget?.instanceId)
        assertEquals(rootId, initialTarget?.folder?.id)
        assertTrue(
            coordinator.isTargetForAnotherPane(
                instanceId = "inventory#3",
                inv = inv,
                targetsSnapshot = coordinator.paneTargets.value,
            ),
        )

        // markFocused emits and switches preferred target to inventory#2.
        emissions.clear()
        coordinator.markFocused("inventory#2")
        assertEquals(1, emissions.size)
        val afterFocus = coordinator.resolveOtherPaneTarget(
            sourceInstanceId = InventoryMultiPaneCoordinator.PRIMARY_INSTANCE_ID,
            inv = inv,
            targetsSnapshot = coordinator.paneTargets.value,
        )
        assertEquals("inventory#2", afterFocus?.instanceId)
        assertEquals(folderBeta, afterFocus?.folder?.id)

        // displayLabel change emits and reflects in resolved target.
        emissions.clear()
        val _ = coordinator.updatePane("inventory#2") {
            it.copy(displayLabel = "Inventory Two")
        }
        assertEquals(1, emissions.size)
        assertEquals(
            "Inventory Two",
            coordinator.resolveOtherPaneTarget(
                sourceInstanceId = InventoryMultiPaneCoordinator.PRIMARY_INSTANCE_ID,
                inv = inv,
                targetsSnapshot = coordinator.paneTargets.value,
            )?.displayLabel,
        )

        // onPaneUnmounted emits isMounted=false and falls back to inventory#3.
        emissions.clear()
        val _ = coordinator.onPaneUnmounted("inventory#2")
        assertEquals(1, emissions.size)
        assertFalse(coordinator.paneTargets.value.getValue("inventory#2").isMounted)
        assertEquals(
            "inventory#3",
            coordinator.resolveOtherPaneTarget(
                sourceInstanceId = InventoryMultiPaneCoordinator.PRIMARY_INSTANCE_ID,
                inv = inv,
                targetsSnapshot = coordinator.paneTargets.value,
            )?.instanceId,
        )

        // disposePane removes inventory#2 from paneTargets.
        emissions.clear()
        coordinator.disposePane("inventory#2")
        assertEquals(1, emissions.size)
        assertFalse("inventory#2" in coordinator.paneTargets.value)

        // disposeAllSecondaryPanes removes inventory#3 while keeping primary intact.
        emissions.clear()
        coordinator.disposeAllSecondaryPanes()
        assertEquals(1, emissions.size)
        assertEquals(setOf(InventoryMultiPaneCoordinator.PRIMARY_INSTANCE_ID), coordinator.paneTargets.value.keys)

        // clear empties paneTargets.
        emissions.clear()
        coordinator.clear()
        assertEquals(1, emissions.size)
        assertTrue(coordinator.paneTargets.value.isEmpty())

        job.cancel()
    }
}

package app.linkpoint.viewer

import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.data.AddSmartCollectionResult
import app.linkpoint.viewer.data.InventoryColorLabel
import app.linkpoint.viewer.data.InventoryItemTagStore
import app.linkpoint.viewer.data.InventorySmartCollectionFilterSpec
import app.linkpoint.viewer.data.InventorySmartCollectionStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext

class InventoryOrganizationControllerTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val createdExecutors = ArrayList<ExecutorService>()
    private val createdScopes = ArrayList<CoroutineScope>()

    @After
    fun tearDown() {
        for (scope in createdScopes) {
            scope.cancel()
        }
        createdScopes.clear()
        for (executor in createdExecutors) {
            executor.shutdownNow()
        }
        createdExecutors.clear()
    }

    private fun newStores(): Pair<InventorySmartCollectionStore, InventoryItemTagStore> {
        val collections = InventorySmartCollectionStore(File(tempFolder.root, "inventory_smart_collections"))
        val tags = InventoryItemTagStore(File(tempFolder.root, "inventory_item_tags"))
        return collections to tags
    }

    private class GatedDispatcher(private val executor: ExecutorService) : CoroutineDispatcher() {
        private val lock = Any()
        private var gate: CountDownLatch? = null
        private var dispatched: CountDownLatch? = null

        fun pauseNext(): Pair<CountDownLatch, CountDownLatch> = synchronized(lock) {
            val d = CountDownLatch(1)
            val g = CountDownLatch(1)
            dispatched = d
            gate = g
            d to g
        }

        fun releaseGate() {
            synchronized(lock) {
                gate?.countDown()
                gate = null
                dispatched = null
            }
        }

        fun drain() {
            val done = CountDownLatch(1)
            executor.execute { done.countDown() }
            assertTrue("Timed out draining gated dispatcher", done.await(5, TimeUnit.SECONDS))
        }

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            executor.execute {
                val (d, g) = synchronized(lock) { dispatched to gate }
                d?.countDown()
                if (g != null) {
                    assertTrue("Timed out waiting for test gate", g.await(5, TimeUnit.SECONDS))
                }
                block.run()
            }
        }
    }

    @Test
    fun syncMode_mutationsPersistAndSwitchAcrossGridsWithoutBleedthrough() {
        val (collectionStore, tagStore) = newStores()
        val controller = InventoryOrganizationController(
            smartCollectionStore = collectionStore,
            itemTagStore = tagStore,
            clock = { 10_000L },
            scope = null,
        )
        val agniScope = InventorySmartCollectionStore.composeScope("alice.resident", "agni")
        val osScope = InventorySmartCollectionStore.composeScope("alice.resident", "osgrid_org")
        val itemId = UUID.randomUUID()

        controller.bindAccount(agniScope)
        val added = controller.addSmartCollection(
            name = "Agni Gala",
            filterSpec = InventorySmartCollectionFilterSpec(tagFilter = "gala"),
            id = "agni-gala",
        )
        assertTrue(added is AddSmartCollectionResult.Added)
        controller.setItemTags(itemId, listOf("gala", "formal"), InventoryColorLabel.BLUE)

        assertEquals(4, controller.smartCollections.value.size)
        assertEquals(listOf("gala", "formal"), controller.itemTags.value[itemId]?.tags)

        // Switching grids immediately clears Agni state and hydrates OSGrid state.
        controller.bindAccount(osScope)
        assertEquals(3, controller.smartCollections.value.size)
        assertTrue(controller.itemTags.value.isEmpty())

        val osAdded = controller.addSmartCollection(
            name = "OSGrid Builds",
            filterSpec = InventorySmartCollectionFilterSpec(assetFilter = "OBJECT"),
            id = "os-builds",
        )
        assertTrue(osAdded is AddSmartCollectionResult.Added)
        assertTrue(controller.renameSmartCollection("os-builds", "OSGrid Prefabs"))
        assertEquals("OSGrid Prefabs", controller.smartCollections.value.last().name)

        // Starter presets cannot be renamed or deleted.
        assertFalse(controller.renameSmartCollection(InventorySmartCollectionStore.STARTER_ID_DEMOS_TO_CLEAN, "Nope"))
        assertFalse(controller.deleteSmartCollection(InventorySmartCollectionStore.STARTER_ID_DEMOS_TO_CLEAN))

        // Switching back to Agni restores Agni presets and tags cleanly.
        controller.bindAccount(agniScope)
        assertEquals(listOf("agni-gala"), controller.smartCollections.value.filterNot { it.isStarter }.map { it.id })
        assertEquals(listOf("gala", "formal"), controller.itemTags.value[itemId]?.tags)

        // Pruning orphaned tags removes the entry from memory and disk.
        controller.pruneOrphanedTags(listOf(itemId))
        assertTrue(controller.itemTags.value.isEmpty())
        assertTrue(tagStore.load(agniScope).entries.isEmpty())
    }

    @Test
    fun asyncMode_hydratesMergesOptimisticMutationsAndFencesWritesAgainstPurge() {
        val (collectionStore, tagStore) = newStores()
        val executor = Executors.newSingleThreadExecutor { Thread(it, "inv-org-controller-test-io") }
        createdExecutors += executor
        val gated = GatedDispatcher(executor)
        val scope = CoroutineScope(SupervisorJob() + executor.asCoroutineDispatcher())
        createdScopes += scope

        val gridKey = "custom_grid"
        val accountScope = InventorySmartCollectionStore.composeScope("bob.resident", gridKey)
        val existingItemId = UUID.randomUUID()
        val optimisticItemId = UUID.randomUUID()

        // Seed persisted data on disk before controller binds.
        val _ = collectionStore.addPreset(
            accountScope = accountScope,
            name = "Disk Preset",
            filterSpec = InventorySmartCollectionFilterSpec(demosOnly = true),
            id = "disk-preset",
        )
        val _ = tagStore.setEntry(accountScope, existingItemId, listOf("from-disk"), InventoryColorLabel.GREEN)

        val controller = InventoryOrganizationController(
            smartCollectionStore = collectionStore,
            itemTagStore = tagStore,
            clock = { 20_000L },
            scope = scope,
            ioDispatcher = gated,
        )

        // Pause disk hydration while applying optimistic mutations.
        val (hydrationDispatched, releaseHydration) = gated.pauseNext()
        controller.bindAccount(accountScope)
        controller.ensureHydrated()
        assertTrue(hydrationDispatched.await(5, TimeUnit.SECONDS))

        val added = controller.addSmartCollection(
            name = "Optimistic Preset",
            filterSpec = InventorySmartCollectionFilterSpec(includeTrash = true),
            id = "opt-preset",
        )
        assertTrue(added is AddSmartCollectionResult.Added)
        controller.setItemTags(optimisticItemId, listOf("optimistic"), InventoryColorLabel.PURPLE)

        releaseHydration.countDown()
        gated.releaseGate()
        gated.drain()
        // Drain one extra pass for the post-hydration coalesced save.
        gated.drain()

        // Both disk and optimistic entries must be merged in memory and on disk.
        val userIds = controller.smartCollections.value.filterNot { it.isStarter }.map { it.id }.toSet()
        assertEquals(setOf("disk-preset", "opt-preset"), userIds)
        assertEquals(setOf(existingItemId, optimisticItemId), controller.itemTags.value.keys)
        assertEquals(setOf("disk-preset", "opt-preset"), collectionStore.load(accountScope).userPresets.map { it.id }.toSet())
        assertEquals(setOf(existingItemId, optimisticItemId), tagStore.load(accountScope).entries.keys)

        // Fence a queued mutation against clearGridAndAwait: deleted directories must not be resurrected.
        val (saveDispatched, releaseSave) = gated.pauseNext()
        val lateItemId = UUID.randomUUID()
        controller.setItemTags(lateItemId, listOf("late-write"), InventoryColorLabel.RED)
        assertTrue(saveDispatched.await(5, TimeUnit.SECONDS))

        // Release gate while clearing grid so clearGridAndAwait fences behind the active dispatch.
        releaseSave.countDown()
        gated.releaseGate()
        runBlocking {
            withTimeout(5_000L) {
                controller.clearGridAndAwait(gridKey)
            }
        }
        gated.drain()

        assertEquals(3, controller.smartCollections.value.size)
        assertTrue(controller.itemTags.value.isEmpty())
        assertTrue(collectionStore.perGridBytesOnDisk().isEmpty())
        assertTrue(tagStore.perGridBytesOnDisk().isEmpty())
    }

    @Test
    fun trimMemory_aggressiveDehydratesWithoutDeletingDiskData() {
        val (collectionStore, tagStore) = newStores()
        val controller = InventoryOrganizationController(
            smartCollectionStore = collectionStore,
            itemTagStore = tagStore,
            scope = null,
        )
        val accountScope = InventorySmartCollectionStore.composeScope("carol.resident", "agni")
        val itemId = UUID.randomUUID()

        controller.bindAccount(accountScope)
        val _ = controller.addSmartCollection(
            name = "Saved Preset",
            filterSpec = InventorySmartCollectionFilterSpec(demosOnly = true),
            id = "saved-preset",
        )
        controller.setItemTags(itemId, listOf("keep"), InventoryColorLabel.ORANGE)
        assertEquals(4, controller.smartCollections.value.size)
        assertEquals(1, controller.itemTags.value.size)

        controller.trimMemory(MemoryTrimTier.AGGRESSIVE)
        assertEquals(3, controller.smartCollections.value.size)
        assertTrue(controller.itemTags.value.isEmpty())

        // Disk data remains intact and rehydrates on demand.
        controller.ensureHydrated()
        assertEquals(4, controller.smartCollections.value.size)
        assertEquals(1, controller.itemTags.value.size)
    }
}

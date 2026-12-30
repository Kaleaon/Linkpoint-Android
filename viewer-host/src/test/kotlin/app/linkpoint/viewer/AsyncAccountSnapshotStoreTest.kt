package app.linkpoint.viewer

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class AsyncAccountSnapshotStoreTest {
    @Test
    fun fifoReplayCoalescesSingleSaveAndRunsPostHydrationCallbacks() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val disk = LinkedHashMap<String, List<String>>()
        disk["grid_a_user1"] = listOf("disk-1", "disk-2")
        val loadCount = AtomicInteger(0)
        val saveCount = AtomicInteger(0)
        var inMemory = emptyList<String>()
        val observedCallbacks = ArrayList<List<String>>()

        val store = AsyncAccountSnapshotStore<List<String>>(
            loadFromDisk = { scope ->
                val _ = loadCount.incrementAndGet()
                disk[scope].orEmpty()
            },
            saveToDisk = { scope, snapshot ->
                val _ = saveCount.incrementAndGet()
                disk[scope] = snapshot
            },
            clearAccountOnDisk = { scope -> val _ = disk.remove(scope) },
            clearGridOnDisk = { grid -> val _ = disk.keys.removeIf { it.startsWith("${grid}_") } },
            matchesGrid = { scope, safeGrid -> scope.startsWith("${safeGrid}_", ignoreCase = true) },
            currentSnapshot = { inMemory },
            publishSnapshot = { snapshot, _ -> inMemory = snapshot },
            onAccountCleared = { inMemory = emptyList() },
            onDehydrated = { inMemory = emptyList() },
            scope = this,
            ioDispatcher = dispatcher,
        )

        store.bindAccount("grid_a_user1")
        assertTrue(store.mutate { it + "edit-1" })
        assertTrue(store.mutate { it + "edit-2" })
        store.runAfterHydration { snap -> val _ = observedCallbacks.add(snap) }

        assertEquals(listOf("edit-1", "edit-2"), inMemory)
        assertEquals(0, loadCount.get())
        assertEquals(0, saveCount.get())
        assertTrue(observedCallbacks.isEmpty())

        advanceUntilIdle()
        assertEquals(1, loadCount.get())
        assertEquals(1, saveCount.get())
        assertEquals(listOf("disk-1", "disk-2", "edit-1", "edit-2"), inMemory)
        assertEquals(listOf("disk-1", "disk-2", "edit-1", "edit-2"), disk["grid_a_user1"])
        assertEquals(listOf(listOf("disk-1", "disk-2", "edit-1", "edit-2")), observedCallbacks)
    }

    @Test
    fun generationChangeDropsPendingTransformsAndPostHydrationCallbacks() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val disk = LinkedHashMap<String, List<String>>()
        disk["grid_a_user1"] = listOf("a-disk")
        disk["grid_a_user2"] = listOf("b-disk")
        val saveCount = AtomicInteger(0)
        var inMemory = emptyList<String>()
        val callbackFired = AtomicInteger(0)

        val store = AsyncAccountSnapshotStore<List<String>>(
            loadFromDisk = { scope -> disk[scope].orEmpty() },
            saveToDisk = { scope, snapshot ->
                val _ = saveCount.incrementAndGet()
                disk[scope] = snapshot
            },
            clearAccountOnDisk = { scope -> val _ = disk.remove(scope) },
            clearGridOnDisk = { grid -> val _ = disk.keys.removeIf { it.startsWith("${grid}_") } },
            matchesGrid = { scope, safeGrid -> scope.startsWith("${safeGrid}_", ignoreCase = true) },
            currentSnapshot = { inMemory },
            publishSnapshot = { snapshot, _ -> inMemory = snapshot },
            onAccountCleared = { inMemory = emptyList() },
            onDehydrated = { inMemory = emptyList() },
            scope = this,
            ioDispatcher = dispatcher,
        )

        store.bindAccount("grid_a_user1")
        assertTrue(store.mutate { it + "stale-edit" })
        store.runAfterHydration { val _ = callbackFired.incrementAndGet() }

        // Switch account before hydration runs: stale edit & callback must be dropped.
        store.bindAccount("grid_a_user2")
        store.ensureHydrated()
        advanceUntilIdle()

        assertEquals(0, callbackFired.get())
        assertEquals(0, saveCount.get())
        assertEquals(listOf("a-disk"), disk["grid_a_user1"])
        assertEquals(listOf("b-disk"), inMemory)
    }

    @Test
    fun syncModeExecutesImmediatelyWithoutScope() {
        val disk = LinkedHashMap<String, List<String>>()
        disk["grid_a_user1"] = listOf("disk-item")
        var inMemory = emptyList<String>()
        var callbackSnapshot: List<String>? = null

        val store = AsyncAccountSnapshotStore<List<String>>(
            loadFromDisk = { scope -> disk[scope].orEmpty() },
            saveToDisk = { scope, snapshot -> disk[scope] = snapshot },
            clearAccountOnDisk = { scope -> val _ = disk.remove(scope) },
            clearGridOnDisk = { grid -> val _ = disk.keys.removeIf { it.startsWith("${grid}_") } },
            matchesGrid = { scope, safeGrid -> scope.startsWith("${safeGrid}_", ignoreCase = true) },
            currentSnapshot = { inMemory },
            publishSnapshot = { snapshot, _ -> inMemory = snapshot },
            onAccountCleared = { inMemory = emptyList() },
            onDehydrated = { inMemory = emptyList() },
            scope = null,
        )

        assertFalse(store.isAsyncMode)
        store.bindAccount("grid_a_user1")
        assertEquals(listOf("disk-item"), inMemory)
        assertTrue(store.mutate { it + "sync-edit" })
        assertEquals(listOf("disk-item", "sync-edit"), inMemory)
        assertEquals(listOf("disk-item", "sync-edit"), disk["grid_a_user1"])
        store.runAfterHydration { callbackSnapshot = it }
        assertEquals(listOf("disk-item", "sync-edit"), callbackSnapshot)
    }

    @Test
    fun unconfinedIoDispatcherHydratesInlineInsteadOfThrowing() = runTest {
        val disk = LinkedHashMap<String, List<String>>()
        disk["grid_a_user1"] = listOf("disk-1")
        var inMemory = emptyList<String>()

        val store = AsyncAccountSnapshotStore<List<String>>(
            loadFromDisk = { scope -> disk[scope].orEmpty() },
            saveToDisk = { scope, snapshot -> disk[scope] = snapshot },
            clearAccountOnDisk = { scope -> val _ = disk.remove(scope) },
            clearGridOnDisk = { grid -> val _ = disk.keys.removeIf { it.startsWith("${grid}_") } },
            matchesGrid = { scope, safeGrid -> scope.startsWith("${safeGrid}_", ignoreCase = true) },
            currentSnapshot = { inMemory },
            publishSnapshot = { snapshot, _ -> inMemory = snapshot },
            onAccountCleared = { inMemory = emptyList() },
            onDehydrated = { inMemory = emptyList() },
            scope = this,
            ioDispatcher = Dispatchers.Unconfined,
        )

        store.bindAccount("grid_a_user1")
        store.ensureHydrated()
        assertTrue(store.isBoundAccountHydrated())
        assertEquals(listOf("disk-1"), inMemory)
        assertTrue(store.mutate { it + "edit-1" })
        assertEquals(listOf("disk-1", "edit-1"), disk["grid_a_user1"])
    }
}

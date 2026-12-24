package app.linkpoint.viewer.world

import app.linkpoint.viewer.world.gles.GlesGpuTimerBackend
import app.linkpoint.viewer.world.gles.GlesGpuTimerPolicy
import app.linkpoint.viewer.world.gles.GlesGpuTimerRing
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM behavioral unit tests for [GlesGpuTimerPolicy] extension probing and [GlesGpuTimerRing]
 * bounded 4-slot non-blocking `GL_EXT_disjoint_timer_query` handling.
 */
class GlesGpuTimerTest {
    private class FakeGlesGpuTimerBackend(
        var entryPointsAvailable: Boolean = true,
        var disjointFlag: Boolean = false,
    ) : GlesGpuTimerBackend {
        var nextId: Int = 1
        var activeQueryId: Int = 0
        var endCalls: Int = 0
        val completedResults = HashMap<Int, Long>()
        val deletedIds = ArrayList<Int>()

        override fun resolveEntryPoints(): Boolean = entryPointsAvailable

        override fun genQuery(): Int = nextId++

        override fun deleteQuery(queryId: Int) {
            deletedIds.add(queryId)
        }

        override fun beginTimeElapsedQuery(queryId: Int): Boolean {
            activeQueryId = queryId
            return true
        }

        override fun endTimeElapsedQuery() {
            endCalls++
            activeQueryId = 0
        }

        override fun pollQueryResultNanos(queryId: Int): Long = completedResults[queryId] ?: -1L

        override fun checkAndClearDisjoint(): Boolean {
            val wasDisjoint = disjointFlag
            disjointFlag = false
            return wasDisjoint
        }
    }

    @Test
    fun `GlesGpuTimerPolicy probes GL_EXT_disjoint_timer_query as an exact extension token`() {
        assertFalse(GlesGpuTimerPolicy.supportsDisjointTimerQuery(null))
        assertFalse(GlesGpuTimerPolicy.supportsDisjointTimerQuery(""))
        assertFalse(GlesGpuTimerPolicy.supportsDisjointTimerQuery("GL_EXT_disjoint_timer_query_extra"))
        assertFalse(GlesGpuTimerPolicy.supportsDisjointTimerQuery("GL_OES_EGL_image GL_EXT_sRGB"))
        assertTrue(GlesGpuTimerPolicy.supportsDisjointTimerQuery("GL_EXT_disjoint_timer_query"))
        assertTrue(
            GlesGpuTimerPolicy.supportsDisjointTimerQuery(
                "GL_OES_element_index_uint GL_EXT_disjoint_timer_query GL_EXT_texture_filter_anisotropic",
            ),
        )
    }

    @Test
    fun `GlesGpuTimerRing falls back to unmeasured duration when unsupported or entry points fail`() {
        val unavailableBackend = FakeGlesGpuTimerBackend(entryPointsAvailable = false)
        val ring = GlesGpuTimerRing(maxSlots = 4, backend = unavailableBackend)

        assertFalse(ring.configure(extensionSupported = false))
        assertFalse(ring.enabled)
        assertFalse(ring.beginFrameQuery())
        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            ring.pollCompleted(),
        )

        // Extension advertised by driver, but eglGetProcAddress failed to resolve entry points.
        assertFalse(ring.configure(extensionSupported = true))
        assertFalse(ring.enabled)
        assertFalse(ring.beginFrameQuery())
        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            ring.pollCompleted(),
        )
    }

    @Test
    fun `GlesGpuTimerRing polls non-blockingly bounds 4 slots and recycles completed query IDs`() {
        val backend = FakeGlesGpuTimerBackend()
        val ring = GlesGpuTimerRing(maxSlots = 4, backend = backend)
        assertTrue(ring.configure(extensionSupported = true))

        // Frame 1: begin/end query ID 1; not available yet -> returns UNMEASURED without blocking.
        assertTrue(ring.beginFrameQuery())
        assertTrue(ring.isQueryOpen)
        ring.endFrameQuery()
        assertFalse(ring.isQueryOpen)
        assertEquals(1, ring.activePendingCount)
        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            ring.pollCompleted(),
        )

        // Frame 1 completes with 6.2ms GPU execution time -> returns 6.2ms and recycles ID 1.
        backend.completedResults[1] = 6_200_000L
        assertEquals(6_200_000L, ring.pollCompleted())
        assertEquals(0, ring.activePendingCount)
        assertTrue("Completed query ID should be recycled, not deleted", backend.deletedIds.isEmpty())

        // Submit 5 uncompleted frames -> 5th frame evicts and deletes the oldest pending query (ID 1).
        backend.completedResults.clear()
        repeat(4) {
            assertTrue(ring.beginFrameQuery())
            ring.endFrameQuery()
        }
        assertEquals(4, ring.activePendingCount)
        assertTrue(ring.beginFrameQuery())
        ring.endFrameQuery()
        assertEquals(4, ring.activePendingCount)
        assertEquals(listOf(1), backend.deletedIds)
    }

    @Test
    fun `GlesGpuTimerRing discards pending samples on GL_GPU_DISJOINT_EXT and releases cleanly on lifecycle events`() {
        val backend = FakeGlesGpuTimerBackend()
        val ring = GlesGpuTimerRing(maxSlots = 4, backend = backend)
        assertTrue(ring.configure(extensionSupported = true))

        // Record a valid 5ms sample first.
        assertTrue(ring.beginFrameQuery())
        ring.endFrameQuery()
        backend.completedResults[1] = 5_000_000L
        assertEquals(5_000_000L, ring.pollCompleted())

        // Queue two new frames and raise GL_GPU_DISJOINT_EXT -> pending queries are discarded and deleted.
        backend.completedResults.clear()
        assertTrue(ring.beginFrameQuery()) // reuses ID 1
        ring.endFrameQuery()
        assertTrue(ring.beginFrameQuery()) // allocates ID 2
        ring.endFrameQuery()
        assertEquals(2, ring.activePendingCount)

        backend.disjointFlag = true
        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            ring.pollCompleted(),
        )
        assertEquals(0, ring.activePendingCount)
        assertEquals(listOf(1, 2), backend.deletedIds)

        // Lifecycle release with contextValid = false (EGL_CONTEXT_LOST) does NOT call glDeleteQueriesEXT.
        backend.deletedIds.clear()
        assertTrue(ring.beginFrameQuery()) // allocates ID 3
        ring.releaseQueries(contextValid = false)
        assertFalse(ring.isQueryOpen)
        assertEquals(0, ring.activePendingCount)
        assertTrue("Context-loss reset must not issue GL deletes", backend.deletedIds.isEmpty())

        // Lifecycle release with contextValid = true (pause/detach/destroy) ends active query and deletes all IDs.
        assertTrue(ring.beginFrameQuery()) // allocates ID 4
        ring.endFrameQuery()
        assertTrue(ring.beginFrameQuery()) // allocates ID 5 (still open)
        val endCallsBefore = backend.endCalls
        ring.releaseQueries(contextValid = true)
        assertFalse(ring.isQueryOpen)
        assertEquals(0, ring.activePendingCount)
        assertEquals(endCallsBefore + 1, backend.endCalls)
        assertEquals(setOf(4, 5), backend.deletedIds.toSet())
    }

    @Test
    fun `GlesGpuTimerRing pollCompleted consumes each completed sample at most once and eviction clears cached state`() {
        val backend = FakeGlesGpuTimerBackend()
        val ring = GlesGpuTimerRing(maxSlots = 2, backend = backend)
        assertTrue(ring.configure(extensionSupported = true))

        // Frame 1 completes with 7.5ms -> returned once, then UNMEASURED on second poll with empty ring.
        assertTrue(ring.beginFrameQuery())
        ring.endFrameQuery()
        backend.completedResults[1] = 7_500_000L
        assertEquals(7_500_000L, ring.pollCompleted())
        assertEquals(7_500_000L, ring.lastMeasuredGpuNanos)
        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            ring.pollCompleted(),
        )

        // Queue a new uncompleted query -> polling while still in flight returns UNMEASURED, not stale 7.5ms.
        backend.completedResults.clear()
        assertTrue(ring.beginFrameQuery())
        ring.endFrameQuery()
        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            ring.pollCompleted(),
        )

        // Fill remaining slot and trigger eviction in beginFrameQuery() -> cached lastMeasuredGpuNanos is cleared.
        assertTrue(ring.beginFrameQuery())
        ring.endFrameQuery()
        assertEquals(2, ring.activePendingCount)
        assertTrue(ring.beginFrameQuery())
        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            ring.lastMeasuredGpuNanos,
        )
        ring.endFrameQuery()
        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            ring.pollCompleted(),
        )
    }

    @Test
    fun `GlesGpuTimerRing drainCompleted preserves multi-frame bursts in FIFO order and handles disjoint`() {
        val backend = FakeGlesGpuTimerBackend()
        val ring = GlesGpuTimerRing(maxSlots = 4, backend = backend)
        assertTrue(ring.configure(extensionSupported = true))

        // Submit 3 frames before polling.
        repeat(3) {
            assertTrue(ring.beginFrameQuery())
            ring.endFrameQuery()
        }
        assertEquals(3, ring.activePendingCount)

        // All 3 complete before the next poll -> drainCompleted preserves every sample in FIFO order.
        backend.completedResults[1] = 4_000_000L
        backend.completedResults[2] = 7_000_000L
        backend.completedResults[3] = 11_000_000L
        val out = LongArray(4)
        val count = ring.drainCompleted(out)
        assertEquals(3, count)
        assertEquals(4_000_000L, out[0])
        assertEquals(7_000_000L, out[1])
        assertEquals(11_000_000L, out[2])
        assertEquals(11_000_000L, ring.lastMeasuredGpuNanos)
        assertEquals(0, ring.activePendingCount)
        assertTrue("Drained queries should be recycled, not deleted", backend.deletedIds.isEmpty())

        // Second drain with nothing pending returns 0.
        assertEquals(0, ring.drainCompleted(out))

        // Disjoint clears pending queries and returns 0.
        backend.completedResults.clear()
        assertTrue(ring.beginFrameQuery())
        ring.endFrameQuery()
        assertTrue(ring.beginFrameQuery())
        ring.endFrameQuery()
        backend.disjointFlag = true
        assertEquals(0, ring.drainCompleted(out))
        assertEquals(0, ring.activePendingCount)
        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            ring.lastMeasuredGpuNanos,
        )
    }
}

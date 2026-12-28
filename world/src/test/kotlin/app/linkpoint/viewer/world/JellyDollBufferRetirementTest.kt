package app.linkpoint.viewer.world

import app.linkpoint.viewer.world.gles.DeferredSharedBufferRetirement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.IdentityHashMap

class JellyDollBufferRetirementTest {
    private class FakeSilhouetteBuffer(
        val id: String,
        var hasWireframeIndices: Boolean,
    ) {
        var destroyCount: Int = 0
            private set
        var wireframeEvictCount: Int = 0
            private set

        fun destroy() {
            destroyCount++
        }

        fun destroyWireframeBuffers() {
            hasWireframeIndices = false
            wireframeEvictCount++
        }
    }

    private fun identitySetOf(vararg items: FakeSilhouetteBuffer): MutableSet<FakeSilhouetteBuffer> {
        val set: MutableSet<FakeSilhouetteBuffer> = Collections.newSetFromMap(IdentityHashMap())
        for (item in items) {
            val _ = set.add(item)
        }
        return set
    }

    @Test
    fun wireframeReplacementDefersDestructionWhileActiveAvatarsReferenceOldBuffers() {
        val oldBuf = FakeSilhouetteBuffer("old", hasWireframeIndices = false)
        var current: List<FakeSilhouetteBuffer>? = listOf(oldBuf)
        val pending = DeferredSharedBufferRetirement.newPendingSet<FakeSilhouetteBuffer>()
        val newBuf = FakeSilhouetteBuffer("wireframe", hasWireframeIndices = true)

        // Two avatars initially share oldBuf; wireframe rebuild runs for Avatar A while Avatar B
        // remains deferred/occluded and still references oldBuf.
        val resolved = DeferredSharedBufferRetirement.resolveOrUpload(
            current = current,
            pendingRetirement = pending,
            canReuse = { existing -> existing.all { it.hasWireframeIndices } },
            setCurrent = { current = it },
            upload = { listOf(newBuf) },
        )

        assertEquals(listOf(newBuf), resolved)
        assertSame(newBuf, current?.single())
        assertEquals("Old buffer must not be destroyed immediately during rebuild", 0, oldBuf.destroyCount)
        assertTrue("Old buffer must be queued for deferred retirement", oldBuf in pending)

        // Avatar A now uses newBuf while Avatar B still holds oldBuf.
        val sweepWhileActive = DeferredSharedBufferRetirement.sweepPending(
            current = current,
            pendingRetirement = pending,
            activeFaces = identitySetOf(newBuf, oldBuf),
        ) { it.destroy() }
        assertEquals(0, sweepWhileActive)
        assertEquals(0, oldBuf.destroyCount)
        assertEquals(1, pending.size)

        // Once Avatar B rebuilds onto newBuf (or is evicted), sweep destroys oldBuf exactly once.
        val sweepAfterRebuild = DeferredSharedBufferRetirement.sweepPending(
            current = current,
            pendingRetirement = pending,
            activeFaces = identitySetOf(newBuf),
        ) { it.destroy() }
        assertEquals(1, sweepAfterRebuild)
        assertEquals(1, oldBuf.destroyCount)
        assertEquals(0, newBuf.destroyCount)
        assertTrue(pending.isEmpty())
    }

    @Test
    fun emptyUploadClearsCurrentSlotWithoutDoubleDeletionAndAllowsCleanRetry() {
        val oldBuf = FakeSilhouetteBuffer("old", hasWireframeIndices = false)
        var current: List<FakeSilhouetteBuffer>? = listOf(oldBuf)
        val pending = DeferredSharedBufferRetirement.newPendingSet<FakeSilhouetteBuffer>()
        var uploadCalls = 0

        // Wireframe rebuild fails (uploadStaticFaces returns empty).
        val firstAttempt = DeferredSharedBufferRetirement.resolveOrUpload(
            current = current,
            pendingRetirement = pending,
            canReuse = { existing -> existing.all { it.hasWireframeIndices } },
            setCurrent = { current = it },
            upload = {
                uploadCalls++
                emptyList()
            },
        )

        assertTrue(firstAttempt.isEmpty())
        assertNull("Failed upload must clear current slot so stale buffers are not reused", current)
        assertEquals(0, oldBuf.destroyCount)
        assertEquals(1, pending.size)
        assertTrue(oldBuf in pending)

        // Next sync retries upload cleanly and succeeds without re-retiring or double-deleting oldBuf.
        val retryBuf = FakeSilhouetteBuffer("retry-wireframe", hasWireframeIndices = true)
        val secondAttempt = DeferredSharedBufferRetirement.resolveOrUpload(
            current = current,
            pendingRetirement = pending,
            canReuse = { existing -> existing.all { it.hasWireframeIndices } },
            setCurrent = { current = it },
            upload = {
                uploadCalls++
                listOf(retryBuf)
            },
        )

        assertEquals(2, uploadCalls)
        assertEquals(listOf(retryBuf), secondAttempt)
        assertSame(retryBuf, current?.single())
        assertEquals(0, oldBuf.destroyCount)

        // Sweeping twice after oldBuf becomes inactive destroys it exactly once.
        assertEquals(
            1,
            DeferredSharedBufferRetirement.sweepPending(
                current = current,
                pendingRetirement = pending,
                activeFaces = identitySetOf(retryBuf),
            ) { it.destroy() },
        )
        assertEquals(
            0,
            DeferredSharedBufferRetirement.sweepPending(
                current = current,
                pendingRetirement = pending,
                activeFaces = identitySetOf(retryBuf),
            ) { it.destroy() },
        )
        assertEquals(1, oldBuf.destroyCount)
        assertEquals(0, retryBuf.destroyCount)
    }

    @Test
    fun retireIfMatchingQueuesBuffersAndRespectsActiveSetDuringInvalidation() {
        val oldBuf = FakeSilhouetteBuffer("old", hasWireframeIndices = false)
        var current: List<FakeSilhouetteBuffer>? = listOf(oldBuf)
        val pending = DeferredSharedBufferRetirement.newPendingSet<FakeSilhouetteBuffer>()

        val retired = DeferredSharedBufferRetirement.retireIfMatching(
            current = current,
            pendingRetirement = pending,
            predicate = { bufs -> bufs.any { !it.hasWireframeIndices } },
            setCurrent = { current = it },
        )
        assertTrue(retired)
        assertNull(current)
        assertTrue(oldBuf in pending)

        // Active avatar protects oldBuf during immediate invalidation sweep.
        assertEquals(
            0,
            DeferredSharedBufferRetirement.sweepPending(
                current = current,
                pendingRetirement = pending,
                activeFaces = identitySetOf(oldBuf),
            ) { it.destroy() },
        )
        assertEquals(0, oldBuf.destroyCount)

        // Dropping the active avatar allows the next sweep to destroy oldBuf.
        assertEquals(
            1,
            DeferredSharedBufferRetirement.sweepPending(
                current = current,
                pendingRetirement = pending,
                activeFaces = emptySet(),
            ) { it.destroy() },
        )
        assertEquals(1, oldBuf.destroyCount)
        assertTrue(pending.isEmpty())
    }

    @Test
    fun collectAllIncludesCurrentAndPendingRetiredBuffersForWireframeEviction() {
        val oldBuf = FakeSilhouetteBuffer("old", hasWireframeIndices = true)
        val curBuf = FakeSilhouetteBuffer("cur", hasWireframeIndices = true)
        val current: List<FakeSilhouetteBuffer> = listOf(curBuf)
        val pending = DeferredSharedBufferRetirement.newPendingSet<FakeSilhouetteBuffer>()
        val _ = pending.add(oldBuf)

        val collected: MutableSet<FakeSilhouetteBuffer> = Collections.newSetFromMap(IdentityHashMap())
        DeferredSharedBufferRetirement.collectAll(
            current = current,
            pendingRetirement = pending,
            out = collected,
        )
        for (buf in collected) {
            buf.destroyWireframeBuffers()
        }

        assertEquals(2, collected.size)
        assertEquals(1, oldBuf.wireframeEvictCount)
        assertEquals(1, curBuf.wireframeEvictCount)
        assertFalse(oldBuf.hasWireframeIndices)
        assertFalse(curBuf.hasWireframeIndices)
    }

    @Test
    fun contextLossClearsCurrentAndPendingWithoutCallingDestroy() {
        val oldBuf = FakeSilhouetteBuffer("old", hasWireframeIndices = false)
        val curBuf = FakeSilhouetteBuffer("cur", hasWireframeIndices = true)
        var current: List<FakeSilhouetteBuffer>? = listOf(curBuf)
        val pending = DeferredSharedBufferRetirement.newPendingSet<FakeSilhouetteBuffer>()
        val _ = pending.add(oldBuf)

        DeferredSharedBufferRetirement.clearWithoutDestroy(
            pendingRetirement = pending,
            setCurrent = { current = it },
        )

        assertNull(current)
        assertTrue(pending.isEmpty())
        assertEquals(0, oldBuf.destroyCount)
        assertEquals(0, curBuf.destroyCount)
    }

    @Test
    fun teardownDestroyAllDestroysUniqueCurrentAndPendingBuffersExactlyOnce() {
        val oldBuf = FakeSilhouetteBuffer("old", hasWireframeIndices = false)
        val curBuf = FakeSilhouetteBuffer("cur", hasWireframeIndices = true)
        var current: List<FakeSilhouetteBuffer>? = listOf(curBuf)
        val pending = DeferredSharedBufferRetirement.newPendingSet<FakeSilhouetteBuffer>()
        val _ = pending.add(oldBuf)
        // Deliberately include curBuf in pending as well to verify identity deduplication.
        val _ = pending.add(curBuf)

        assertNotNull(current)
        DeferredSharedBufferRetirement.destroyAll(
            current = current,
            pendingRetirement = pending,
            setCurrent = { current = it },
        ) { it.destroy() }

        assertNull(current)
        assertTrue(pending.isEmpty())
        assertEquals(1, oldBuf.destroyCount)
        assertEquals(1, curBuf.destroyCount)
    }
}

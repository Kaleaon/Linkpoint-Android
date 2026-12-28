package app.linkpoint.viewer.world

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SecondaryFilamentViewPoolTest {
    private data class FakeView(val id: Int, val role: SecondaryViewRole)

    @Test
    fun poolAllocatesLazilyAndReusesPerRole() {
        var nextId = 1
        val created = mutableListOf<FakeView>()
        val configured = mutableListOf<Pair<SecondaryViewRole, FakeView>>()
        val destroyed = mutableListOf<FakeView>()

        val pool = SecondaryFilamentViewPool<FakeView>(
            createView = { role -> FakeView(nextId++, role).also { created += it } },
            configureView = { role, view -> configured += role to view },
            destroyView = { view -> destroyed += view },
        )

        // Mono single-display sessions allocate zero secondary views.
        assertEquals(0, pool.activeCount)
        assertNull(pool.getOrNull(SecondaryViewRole.STEREO_RIGHT_EYE))
        assertFalse(pool.isAllocated(SecondaryViewRole.STEREO_RIGHT_EYE))
        assertTrue(created.isEmpty())

        val stereoView = pool.acquire(SecondaryViewRole.STEREO_RIGHT_EYE)
        assertEquals(1, pool.activeCount)
        assertTrue(pool.isAllocated(SecondaryViewRole.STEREO_RIGHT_EYE))
        assertSame(stereoView, pool.getOrNull(SecondaryViewRole.STEREO_RIGHT_EYE))
        assertSame(stereoView, pool.acquire(SecondaryViewRole.STEREO_RIGHT_EYE))
        assertEquals(1, created.size)
        assertEquals(1, configured.size)
        assertEquals(SecondaryViewRole.STEREO_RIGHT_EYE to stereoView, configured.single())

        val splitView = pool.acquire(SecondaryViewRole.SPLIT_WIPE_LEFT)
        val mirrorView = pool.acquire(SecondaryViewRole.EXTERNAL_MIRROR)
        val videoView = pool.acquire(SecondaryViewRole.VIDEO_RECORDING)
        assertEquals(4, pool.activeCount)
        assertNotSame(stereoView, splitView)
        assertNotSame(splitView, mirrorView)
        assertNotSame(mirrorView, videoView)

        val visited = mutableSetOf<SecondaryViewRole>()
        pool.forEachActive { role, _ -> visited += role }
        assertEquals(SecondaryViewRole.entries.toSet(), visited)
        assertTrue(destroyed.isEmpty())
    }

    @Test
    fun releaseDestroysDeactivatedRoleAndAllowsCleanReallocation() {
        var nextId = 1
        val destroyed = mutableListOf<FakeView>()
        val pool = SecondaryFilamentViewPool<FakeView>(
            createView = { role -> FakeView(nextId++, role) },
            configureView = { _, _ -> },
            destroyView = { view -> destroyed += view },
        )

        // Releasing an unallocated role is a no-op.
        pool.release(SecondaryViewRole.VIDEO_RECORDING)
        assertTrue(destroyed.isEmpty())

        val firstVideo = pool.acquire(SecondaryViewRole.VIDEO_RECORDING)
        val mirror = pool.acquire(SecondaryViewRole.EXTERNAL_MIRROR)
        assertEquals(2, pool.activeCount)

        pool.release(SecondaryViewRole.VIDEO_RECORDING)
        assertEquals(1, pool.activeCount)
        assertFalse(pool.isAllocated(SecondaryViewRole.VIDEO_RECORDING))
        assertTrue(pool.isAllocated(SecondaryViewRole.EXTERNAL_MIRROR))
        assertEquals(listOf(firstVideo), destroyed)

        // Re-acquiring allocates a fresh view.
        val secondVideo = pool.acquire(SecondaryViewRole.VIDEO_RECORDING)
        assertNotSame(firstVideo, secondVideo)
        assertSame(mirror, pool.getOrNull(SecondaryViewRole.EXTERNAL_MIRROR))

        pool.releaseAll()
        assertEquals(0, pool.activeCount)
        assertEquals(listOf(firstVideo, mirror, secondVideo), destroyed)
    }

    @Test
    fun teardownAbandonedGuardSkipsNativeDestroyViewCalls() {
        var nextId = 1
        var abandoned = false
        val destroyed = mutableListOf<FakeView>()
        val pool = SecondaryFilamentViewPool<FakeView>(
            createView = { role -> FakeView(nextId++, role) },
            configureView = { _, _ -> },
            destroyView = { view -> destroyed += view },
            isTeardownAbandoned = { abandoned },
        )

        val _ = pool.acquire(SecondaryViewRole.STEREO_RIGHT_EYE)
        val _ = pool.acquire(SecondaryViewRole.SPLIT_WIPE_LEFT)
        val _ = pool.acquire(SecondaryViewRole.EXTERNAL_MIRROR)

        abandoned = true
        pool.release(SecondaryViewRole.STEREO_RIGHT_EYE)
        assertFalse(pool.isAllocated(SecondaryViewRole.STEREO_RIGHT_EYE))
        assertTrue("release must skip native destroyView when teardownAbandoned is true", destroyed.isEmpty())

        pool.releaseAll()
        assertEquals(0, pool.activeCount)
        assertTrue("releaseAll must skip native destroyView when teardownAbandoned is true", destroyed.isEmpty())
    }

    @Test
    fun abandonAllClearsReferencesWithoutCallingDestroyView() {
        var nextId = 1
        val destroyed = mutableListOf<FakeView>()
        val pool = SecondaryFilamentViewPool<FakeView>(
            createView = { role -> FakeView(nextId++, role) },
            configureView = { _, _ -> },
            destroyView = { view -> destroyed += view },
        )

        val _ = pool.acquire(SecondaryViewRole.VIDEO_RECORDING)
        val _ = pool.acquire(SecondaryViewRole.EXTERNAL_MIRROR)
        assertEquals(2, pool.activeCount)

        pool.abandonAll()
        assertEquals(0, pool.activeCount)
        assertTrue(destroyed.isEmpty())
    }

    @Test
    fun splitWipeDividerDragTrackerSuspendsTemporalEffectsDuringDragAndResumesAfterSettle() {
        val tracker = SplitWipeDividerDragTracker(settleFramesAfterMove = 2)

        // Stationary initial frames keep TAA/SSR active.
        assertFalse(tracker.onSplitFrame(540))
        assertFalse(tracker.temporalEffectsSuspended)
        assertFalse(tracker.onSplitFrame(540))
        assertFalse(tracker.temporalEffectsSuspended)

        // Divider moves -> immediately suspend TAA/SSR.
        assertTrue(tracker.onSplitFrame(560))
        assertTrue(tracker.temporalEffectsSuspended)

        // Continued drag stays suspended without redundant state transitions.
        assertFalse(tracker.onSplitFrame(580))
        assertTrue(tracker.temporalEffectsSuspended)

        // First stationary frame after drag: still settling.
        assertFalse(tracker.onSplitFrame(580))
        assertTrue(tracker.temporalEffectsSuspended)

        // Second stationary frame: settled -> resume TAA/SSR.
        assertTrue(tracker.onSplitFrame(580))
        assertFalse(tracker.temporalEffectsSuspended)

        // Subsequent stationary frames remain unsuspended.
        assertFalse(tracker.onSplitFrame(580))
        assertFalse(tracker.temporalEffectsSuspended)
    }

    @Test
    fun splitWipeDividerDragTrackerResetRestoresTemporalEffectsOnDeactivation() {
        val tracker = SplitWipeDividerDragTracker(settleFramesAfterMove = 2)
        assertFalse(tracker.onSplitFrame(500))
        assertTrue(tracker.onSplitFrame(520))
        assertTrue(tracker.temporalEffectsSuspended)

        assertTrue("reset while suspended must signal transition back to unsuspended", tracker.reset())
        assertFalse(tracker.temporalEffectsSuspended)
        assertFalse("second reset must be a no-op", tracker.reset())
    }
}

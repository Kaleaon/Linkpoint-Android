package app.linkpoint.core

import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureEviction
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

/** Pins the GPU texture eviction policy (design §6, session 231). */
class TextureEvictionTest {
    private fun id(n: Int) = UUID(0L, n.toLong())
    private fun entry(n: Int, bytes: Long, frame: Long) = TextureEviction.Entry(id(n), bytes, frame)

    @Test fun gpuBytesSumsMipLevels() {
        // 4x4 RGBA8 base (64) + 2x2 (16) + 1x1 (4) = 84 bytes.
        val data = TextureData(4, 4, false, listOf(ByteArray(64), ByteArray(16), ByteArray(4)))
        assertEquals(84L, TextureEviction.gpuBytes(data))
    }

    @Test fun underBudgetEvictsNothing() {
        val entries = listOf(entry(1, 100, 1), entry(2, 100, 2))
        assertTrue(TextureEviction.selectVictims(entries, 100, 1000, emptySet()).isEmpty())
    }

    @Test fun exactlyAtBudgetEvictsNothing() {
        val entries = listOf(entry(1, 400, 1), entry(2, 400, 2))
        assertTrue(TextureEviction.selectVictims(entries, 200, 1000, emptySet()).isEmpty())
    }

    @Test fun evictsOldestFirstUntilUnderBudget() {
        val entries = listOf(entry(1, 400, 1), entry(2, 400, 5), entry(3, 400, 3))
        // Total 1200 + incoming 200 = 1400 against a 1000 budget: 400 over, one victim.
        assertEquals(listOf(id(1)), TextureEviction.selectVictims(entries, 200, 1000, emptySet()))
    }

    @Test fun evictsSeveralOldestInOrder() {
        val entries = listOf(entry(1, 300, 1), entry(2, 300, 2), entry(3, 300, 3), entry(4, 300, 4))
        // Total 1200 + incoming 300 = 1500 against 1000: 500 over, two victims, oldest first.
        assertEquals(listOf(id(1), id(2)), TextureEviction.selectVictims(entries, 300, 1000, emptySet()))
    }

    @Test fun neverEvictsUsedThisFrame() {
        val entries = listOf(entry(1, 400, 1), entry(2, 400, 5), entry(3, 400, 3))
        // Oldest (1) is in use this frame, so the next-oldest (3) goes instead.
        assertEquals(listOf(id(3)), TextureEviction.selectVictims(entries, 200, 1000, setOf(id(1))))
    }

    @Test fun allUsedThisFrameMeansNothingCanBeEvicted() {
        val entries = listOf(entry(1, 400, 1), entry(2, 400, 2))
        assertTrue(TextureEviction.selectVictims(entries, 500, 1000, setOf(id(1), id(2))).isEmpty())
    }

    @Test fun oversizeIncomingStillAdmittedAfterEvictingAllEligible() {
        val entries = listOf(entry(1, 400, 1), entry(2, 400, 2))
        // Incoming 2000 alone exceeds the 1000 budget: both eligible textures are evicted,
        // and the caller still admits the incoming texture (viewer never refuses one either).
        assertEquals(listOf(id(1), id(2)), TextureEviction.selectVictims(entries, 2000, 1000, emptySet()))
    }

    @Test fun oversizeIncomingKeepsUsedThisFrame() {
        val entries = listOf(entry(1, 400, 1), entry(2, 400, 2))
        assertEquals(listOf(id(2)), TextureEviction.selectVictims(entries, 2000, 1000, setOf(id(1))))
    }

    @Test fun emptyEntriesEvictNothing() {
        assertTrue(TextureEviction.selectVictims(emptyList(), 100, 1000, emptySet()).isEmpty())
    }

    @Test fun equalLastUsedFrameKeepsInsertionOrder() {
        val entries = listOf(entry(1, 300, 7), entry(2, 300, 7), entry(3, 300, 7))
        // Total 900 + incoming 300 = 1200 against 600: 600 over, two victims, insertion order.
        assertEquals(listOf(id(1), id(2)), TextureEviction.selectVictims(entries, 300, 600, emptySet()))
    }

    @Test fun defaultBudgetIs256MiB() {
        assertEquals(256L * 1024 * 1024, TextureEviction.DEFAULT_BUDGET_BYTES)
    }
}

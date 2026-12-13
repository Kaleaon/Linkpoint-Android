package app.linkpoint.core

import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureEviction
import app.linkpoint.core.image.TexturePixelFormat
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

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

    @Test fun gpuBytesForAstc4x4AndEtc2Formats() {
        // 512x512 full mip pyramid (10 levels: 512..1):
        // RGBA8: 512*512*4 + 256*256*4 + ... + 1*1*4 = 1,398,100 bytes (~1.33 MiB).
        val rgba512 = TextureEviction.gpuBytes(512, 512, TexturePixelFormat.RGBA8)
        assertEquals(1_398_100L, rgba512)

        // ASTC 4x4 (1.0 B/px, 16 B per 4x4 block; 2x2 and 1x1 mips each round up to 1 block = 16 B):
        // 128^2*16 + 64^2*16 + 32^2*16 + 16^2*16 + 8^2*16 + 4^2*16 + 2^2*16 + 1*16 + 1*16 + 1*16 = 349,552 bytes.
        val astc512 = TextureEviction.gpuBytes(512, 512, TexturePixelFormat.ASTC_4X4)
        assertEquals(349_552L, astc512)
        assertEquals(astc512, TextureEviction.gpuBytes(512, 512, TexturePixelFormat.ETC2_EAC_RGBA8))

        // ETC2 RGB8 (0.5 B/px, 8 B per 4x4 block) = exactly half of ASTC 4x4 / ETC2 EAC RGBA8.
        val etc2Rgb512 = TextureEviction.gpuBytes(512, 512, TexturePixelFormat.ETC2_RGB8)
        assertEquals(174_776L, etc2Rgb512)
        assertEquals(astc512 / 2L, etc2Rgb512)

        // Verify ~4x reduction for ASTC 4x4 / ETC2 RGBA8 and ~8x for ETC2 RGB8.
        assertTrue(rgba512.toDouble() / astc512.toDouble() > 3.99)
        assertTrue(rgba512.toDouble() / etc2Rgb512.toDouble() > 7.99)
    }

    @Test fun gpuBytesSumsPreGeneratedCompressedMipChain() {
        // 8x8 ASTC 4x4 mip chain: 8x8 (4 blocks = 64 B), 4x4 (16 B), 2x2 (16 B), 1x1 (16 B) = 112 B.
        val astcLevels = listOf(ByteArray(64), ByteArray(16), ByteArray(16), ByteArray(16))
        val astcData = TextureData(8, 8, true, astcLevels, pixelFormat = TexturePixelFormat.ASTC_4X4)
        assertEquals(112L, TextureEviction.gpuBytes(astcData))
        assertEquals(112L, TextureEviction.gpuBytes(8, 8, TexturePixelFormat.ASTC_4X4))

        // Single-level compressed TextureData still computes full compressed pyramid.
        val singleAstc = TextureData(8, 8, true, listOf(ByteArray(64)), pixelFormat = TexturePixelFormat.ASTC_4X4)
        assertEquals(112L, TextureEviction.gpuBytes(singleAstc))

        // 8x8 ETC2 RGB8: 32 + 8 + 8 + 8 = 56 B.
        val etc2Levels = listOf(ByteArray(32), ByteArray(8), ByteArray(8), ByteArray(8))
        val etc2Data = TextureData(8, 8, false, etc2Levels, pixelFormat = TexturePixelFormat.ETC2_RGB8)
        assertEquals(56L, TextureEviction.gpuBytes(etc2Data))
        assertEquals(56L, TextureEviction.gpuBytes(8, 8, TexturePixelFormat.ETC2_RGB8))
    }

    @Test fun compressedTexturesAdmitFourTimesMoreResidentsInSameVramBudget() {
        val budget = 16L * 1024 * 1024 // 16 MiB
        val rgbaSize = TextureEviction.gpuBytes(512, 512, TexturePixelFormat.RGBA8)
        val astcSize = TextureEviction.gpuBytes(512, 512, TexturePixelFormat.ASTC_4X4)

        val rgbaCapacity = (budget / rgbaSize).toInt()
        val astcCapacity = (budget / astcSize).toInt()
        // 16 MiB holds 12 RGBA8 512x512 textures vs 47 ASTC 4x4 textures (~3.92x due to 16 B block rounding on 2x2/1x1 mips).
        assertEquals(12, rgbaCapacity)
        assertEquals(47, astcCapacity)

        // Simulate admitting 40 textures: RGBA8 evicts heavily, ASTC 4x4 evicts zero!
        val astcEntries = (1..39).map { entry(it, astcSize, it.toLong()) }
        assertTrue(TextureEviction.selectVictims(astcEntries, astcSize, budget, emptySet()).isEmpty())

        val rgbaEntries = (1..rgbaCapacity).map { entry(it, rgbaSize, it.toLong()) }
        assertFalse(TextureEviction.selectVictims(rgbaEntries, rgbaSize, budget, emptySet()).isEmpty())
    }

    @Test fun gpuBytesRgb565IsExactlyHalfOfRgba8Pyramid() {
        val rgba512 = TextureEviction.gpuBytes(512, 512, TexturePixelFormat.RGBA8)
        val rgb565_512 = TextureEviction.gpuBytesRgb565(512, 512)
        assertEquals(rgba512 / 2L, rgb565_512)
        assertEquals(699_050L, rgb565_512)

        val data4x4 = TextureData(4, 4, false, listOf(ByteArray(64)))
        // 4x4*2 (32) + 2x2*2 (8) + 1x1*2 (2) = 42 bytes
        assertEquals(42L, TextureEviction.gpuBytesRgb565(data4x4))
        assertEquals(TextureEviction.gpuBytes(data4x4) / 2L, TextureEviction.gpuBytesRgb565(data4x4))
    }

    @Test fun selectVictimsKeyedEvictsOldestKeyIndependently() {
        val keyA = id(1) to "SRGB"
        val keyB = id(1) to "LINEAR"
        val keyC = id(2) to "SRGB"
        val entries = listOf(
            TextureEviction.KeyedEntry(keyA, 400, 1),
            TextureEviction.KeyedEntry(keyB, 400, 3),
            TextureEviction.KeyedEntry(keyC, 400, 2),
        )
        // keyA is used this frame, so keyC (frame 2) is evicted while keyA and keyB stay resident.
        val victims = TextureEviction.selectVictimsKeyed(entries, 200, 1000, setOf(keyA))
        assertEquals(listOf(keyC), victims)
    }
}

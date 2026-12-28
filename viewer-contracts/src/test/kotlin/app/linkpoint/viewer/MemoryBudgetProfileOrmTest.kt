package app.linkpoint.viewer

import app.linkpoint.core.DeviceTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryBudgetProfileOrmTest {

    private companion object {
        const val MIB: Long = 1024L * 1024L
        const val GIB: Long = 1024L * 1024L * 1024L
    }

    @Test
    fun `constrained heapShare weights sum to exactly 100 percent`() {
        assertEquals(22, MemoryBudgetProfile.CONSTRAINED_HEAP_SHARE_WEIGHTS.size)
        assertEquals(100L, MemoryBudgetProfile.CONSTRAINED_HEAP_SHARE_WEIGHTS.values.sum())
    }

    @Test
    fun `totalJvmHeapCacheBytes includes ormRepackPackCacheBytes across all tiers and stays within 55 percent on constrained`() {
        for (tier in DeviceTier.entries) {
            val profile = MemoryBudgetProfile.forDevice(
                maxHeapBytes = 512L * MIB,
                totalDeviceRamBytes = if (tier == DeviceTier.CONSTRAINED) 2L * GIB else 8L * GIB,
                vramBudgetMb = 256,
                isLowRamDevice = tier == DeviceTier.CONSTRAINED,
                deviceTier = tier,
            )
            val expectedSum = profile.textureDecodedCacheBytes +
                profile.textureMipCacheBytes +
                profile.textureStagedRawBytes +
                profile.meshRawCacheBytes +
                profile.meshDecodedCacheBytes +
                profile.meshPhysicsCacheBytes +
                profile.materialCacheBytes +
                profile.sculptCacheBytes +
                profile.animCacheBytes +
                profile.legacyMaterialCacheBytes +
                profile.backgroundPendingWriteBytes +
                profile.soundRawCacheBytes +
                profile.soundPcmCacheBytes +
                profile.coilMemoryCacheBytes +
                profile.mapTileCacheBytes +
                profile.localTextureCacheBytes +
                profile.localMeshCacheBytes +
                profile.sharedTexturePoolBytes +
                profile.sharedGeometryPoolBytes +
                profile.splitSpecularPackCacheBytes +
                profile.splitTransmissionThicknessPackCacheBytes +
                profile.ormRepackPackCacheBytes

            assertEquals("totalJvmHeapCacheBytes must include ormRepackPackCacheBytes on $tier", expectedSum, profile.totalJvmHeapCacheBytes)
            assertTrue("ormRepackPackCacheBytes must be positive on $tier", profile.ormRepackPackCacheBytes > 0L)
            assertTrue("ormRepackPackCacheEntries must keep minimum capacity on $tier", profile.ormRepackPackCacheEntries >= 4)

            if (tier == DeviceTier.CONSTRAINED) {
                val effectiveHeap = MemoryBudgetProfile.physicalRamHeapCeilingBytes(2L * GIB, isLowRamDevice = true)
                assertTrue(
                    "Constrained totalJvmHeapCacheBytes (${profile.totalJvmHeapCacheBytes}) must stay <= 55% of effective heap",
                    profile.totalJvmHeapCacheBytes <= (effectiveHeap * 55L) / 100L,
                )
            }
        }
    }
}

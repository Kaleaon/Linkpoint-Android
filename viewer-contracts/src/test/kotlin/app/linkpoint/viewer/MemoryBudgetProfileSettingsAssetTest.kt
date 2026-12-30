package app.linkpoint.viewer

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.env.SettingsAssetFetcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryBudgetProfileSettingsAssetTest {

    private companion object {
        const val MIB = 1024L * 1024L
    }

    @Test
    fun highEndProfilePreservesDefaultSettingsAssetBudgetAndIncludesItInTotalJvmHeap() {
        val profile = MemoryBudgetProfile.forDevice(
            maxHeapBytes = 512L * MIB,
            totalDeviceRamBytes = 8192L * MIB,
            vramBudgetMb = 256,
            isLowRamDevice = false,
            deviceTier = DeviceTier.STANDARD,
        )

        assertEquals(SettingsAssetFetcher.DEFAULT_MAX_SETTINGS_CACHE_BYTES, profile.settingsAssetCacheBytes)
        val expectedSum =
            profile.textureDecodedCacheBytes +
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
                profile.settingsAssetCacheBytes +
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
        assertEquals(expectedSum, profile.totalJvmHeapCacheBytes)
    }

    @Test
    fun constrainedProfilesScaleSettingsAssetBudgetAndKeepTotalWithin55PercentOfEffectiveHeap() {
        val cases = listOf(
            Triple(128L * MIB, 2048L * MIB, true),
            Triple(192L * MIB, 3072L * MIB, false),
            Triple(256L * MIB, 4096L * MIB, false),
            Triple(384L * MIB, 6144L * MIB, false),
        )
        for ((heapBytes, ramBytes, lowRam) in cases) {
            val profile = MemoryBudgetProfile.forDevice(
                maxHeapBytes = heapBytes,
                totalDeviceRamBytes = ramBytes,
                vramBudgetMb = 256,
                isLowRamDevice = lowRam,
                deviceTier = DeviceTier.CONSTRAINED,
            )
            assertTrue(
                "settingsAssetCacheBytes must be positive on ${heapBytes / MIB}MB constrained heap",
                profile.settingsAssetCacheBytes > 0L,
            )
            assertTrue(
                "settingsAssetCacheBytes must not exceed default on ${heapBytes / MIB}MB constrained heap",
                profile.settingsAssetCacheBytes <= SettingsAssetFetcher.DEFAULT_MAX_SETTINGS_CACHE_BYTES,
            )
            val maxAllowed = (heapBytes * 55L) / 100L
            assertTrue(
                "totalJvmHeapCacheBytes (${profile.totalJvmHeapCacheBytes}) must stay <= 55% ($maxAllowed) of ${heapBytes / MIB}MB heap",
                profile.totalJvmHeapCacheBytes <= maxAllowed,
            )
        }
    }
}

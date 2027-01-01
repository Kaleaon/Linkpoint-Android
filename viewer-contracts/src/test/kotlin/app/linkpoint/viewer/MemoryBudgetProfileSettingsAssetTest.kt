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
        val breakdown = profile.jvmHeapCacheBreakdownBytes
        assertEquals(25, breakdown.size)
        assertEquals(profile.settingsAssetCacheBytes, breakdown["settingsAssetCacheBytes"])
        assertEquals(profile.ormRepackPackCacheBytes, breakdown["ormRepackPackCacheBytes"])
        assertEquals(profile.splitClearcoatPackCacheBytes, breakdown["splitClearcoatPackCacheBytes"])
        assertEquals(profile.splitSheenPackCacheBytes, breakdown["splitSheenPackCacheBytes"])
        assertEquals(breakdown.values.sum(), profile.totalJvmHeapCacheBytes)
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

    @Test
    fun effectiveAndMaxAllowedVramBudgetReflectConstrainedFourGbAndHighEndProfiles() {
        val constrainedProfile = MemoryBudgetProfile.forDevice(
            maxHeapBytes = 512L * MIB,
            totalDeviceRamBytes = 8192L * MIB,
            vramBudgetMb = 1024,
            isLowRamDevice = false,
            deviceTier = DeviceTier.CONSTRAINED,
        )
        assertEquals(1024, constrainedProfile.vramBudgetMb)
        assertEquals(256, constrainedProfile.effectiveVramBudgetMb)
        assertEquals(256, constrainedProfile.maxAllowedVramBudgetMb)

        val constrainedBelowCap = MemoryBudgetProfile.forDevice(
            maxHeapBytes = 512L * MIB,
            totalDeviceRamBytes = 8192L * MIB,
            vramBudgetMb = 192,
            isLowRamDevice = false,
            deviceTier = DeviceTier.CONSTRAINED,
        )
        assertEquals(192, constrainedBelowCap.effectiveVramBudgetMb)
        assertEquals(256, constrainedBelowCap.maxAllowedVramBudgetMb)

        val fourGbProfile = MemoryBudgetProfile.forDevice(
            maxHeapBytes = 512L * MIB,
            totalDeviceRamBytes = 4096L * MIB,
            vramBudgetMb = 1024,
            isLowRamDevice = false,
            deviceTier = DeviceTier.STANDARD,
        )
        assertEquals(1024, fourGbProfile.vramBudgetMb)
        assertEquals(256, fourGbProfile.effectiveVramBudgetMb)
        assertEquals(256, fourGbProfile.maxAllowedVramBudgetMb)

        val highEndProfile = MemoryBudgetProfile.forDevice(
            maxHeapBytes = 512L * MIB,
            totalDeviceRamBytes = 8192L * MIB,
            vramBudgetMb = 1024,
            isLowRamDevice = false,
            deviceTier = DeviceTier.HIGH_END,
        )
        assertEquals(1024, highEndProfile.vramBudgetMb)
        assertEquals(1024, highEndProfile.effectiveVramBudgetMb)
        assertEquals(1024, highEndProfile.maxAllowedVramBudgetMb)
    }
}

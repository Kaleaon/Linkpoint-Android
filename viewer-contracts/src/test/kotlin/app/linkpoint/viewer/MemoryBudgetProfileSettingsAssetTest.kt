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
        assertEquals(27, breakdown.size)
        assertEquals(profile.settingsAssetCacheBytes, breakdown["settingsAssetCacheBytes"])
        assertEquals(profile.ormRepackPackCacheBytes, breakdown["ormRepackPackCacheBytes"])
        assertEquals(profile.splitClearcoatPackCacheBytes, breakdown["splitClearcoatPackCacheBytes"])
        assertEquals(profile.splitSheenPackCacheBytes, breakdown["splitSheenPackCacheBytes"])
        assertEquals(
            profile.clearcoatIridescencePackCacheBytes,
            breakdown["clearcoatIridescencePackCacheBytes"],
        )
        assertEquals(
            profile.diffuseTransmissionPackCacheBytes,
            breakdown["diffuseTransmissionPackCacheBytes"],
        )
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
    fun effectiveAndMaxAllowedVramBudgetMbReflectConstrained4GbAndUnrestrictedDevices() {
        val constrained = MemoryBudgetProfile.forDevice(
            maxHeapBytes = 512L * MIB,
            totalDeviceRamBytes = 8192L * MIB,
            vramBudgetMb = 1024,
            isLowRamDevice = false,
            deviceTier = DeviceTier.CONSTRAINED,
        )
        assertEquals(1024, constrained.vramBudgetMb)
        assertEquals(256, constrained.maxAllowedVramBudgetMb)
        assertEquals(256, constrained.effectiveVramBudgetMb)

        val fourGbStandard = MemoryBudgetProfile.forDevice(
            maxHeapBytes = 512L * MIB,
            totalDeviceRamBytes = 4096L * MIB,
            vramBudgetMb = 1024,
            isLowRamDevice = false,
            deviceTier = DeviceTier.STANDARD,
        )
        assertEquals(1024, fourGbStandard.vramBudgetMb)
        assertEquals(256, fourGbStandard.maxAllowedVramBudgetMb)
        assertEquals(256, fourGbStandard.effectiveVramBudgetMb)

        val fourGbBelowCap = MemoryBudgetProfile.forDevice(
            maxHeapBytes = 512L * MIB,
            totalDeviceRamBytes = 4096L * MIB,
            vramBudgetMb = 128,
            isLowRamDevice = false,
            deviceTier = DeviceTier.STANDARD,
        )
        assertEquals(128, fourGbBelowCap.vramBudgetMb)
        assertEquals(256, fourGbBelowCap.maxAllowedVramBudgetMb)
        assertEquals(128, fourGbBelowCap.effectiveVramBudgetMb)

        val unrestrictedHighEnd = MemoryBudgetProfile.forDevice(
            maxHeapBytes = 512L * MIB,
            totalDeviceRamBytes = 8192L * MIB,
            vramBudgetMb = 1024,
            isLowRamDevice = false,
            deviceTier = DeviceTier.STANDARD,
        )
        assertEquals(1024, unrestrictedHighEnd.vramBudgetMb)
        assertEquals(1024, unrestrictedHighEnd.maxAllowedVramBudgetMb)
        assertEquals(1024, unrestrictedHighEnd.effectiveVramBudgetMb)
    }

    @Test
    fun gpuTextureBudgetBytesMatchesEffectiveVramBudgetMbAcrossAllProfiles() {
        val ramClassesMb = listOf(0L, 2048L, 3072L, 4096L, 6144L, 8192L)
        val heapSizesMb = listOf(128L, 192L, 256L, 512L, 1024L)
        val vramRequestsMb = listOf(64, 96, 128, 192, 256, 512, 768, 1024)

        for (tier in DeviceTier.entries) {
            for (ramMb in ramClassesMb) {
                for (lowRam in listOf(false, true)) {
                    for (heapMb in heapSizesMb) {
                        for (requestedMb in vramRequestsMb) {
                            val profile = MemoryBudgetProfile.forDevice(
                                maxHeapBytes = heapMb * MIB,
                                totalDeviceRamBytes = ramMb * MIB,
                                vramBudgetMb = requestedMb,
                                isLowRamDevice = lowRam,
                                deviceTier = tier,
                            )
                            assertEquals(
                                "gpuTextureBudgetBytes must equal effectiveVramBudgetMb * MIB for " +
                                    "tier=$tier ram=${ramMb}MiB lowRam=$lowRam heap=${heapMb}MiB req=${requestedMb}MiB",
                                profile.effectiveVramBudgetMb.toLong() * MIB,
                                profile.gpuTextureBudgetBytes,
                            )
                        }
                    }
                }
            }
        }
    }
}

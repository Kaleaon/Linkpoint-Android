package app.linkpoint.viewer.world.gles

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.world.shared.PackedClearcoatResult
import app.linkpoint.viewer.world.shared.PackedSheenResult
import app.linkpoint.viewer.world.shared.RenderMemoryBudget
import app.linkpoint.viewer.world.shared.SplitClearcoatKey
import app.linkpoint.viewer.world.shared.SplitSheenKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class GlesSplitMaterialCacheBudgetTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun packedClearcoat(bytes: Long): PackedClearcoatResult {
        val data = TextureData(
            width = 2,
            height = 2,
            hasAlpha = false,
            levels = listOf(ByteArray(2 * 2 * 2) { 0x40 }),
            isFullyTransparent = false,
            isPreviewMip = false,
            targetMaxDimension = 2,
            pixelFormat = TexturePixelFormat.RG8,
            usage = TextureUsage.LINEAR_DATA,
            isTopDown = false,
        )
        return PackedClearcoatResult(
            data = data,
            bakedTransforms = false,
            outputTransform = TextureTransform(),
            estimatedBytes = bytes,
        )
    }

    private fun packedSheen(bytes: Long): PackedSheenResult {
        val data = TextureData(
            width = 2,
            height = 2,
            hasAlpha = true,
            levels = listOf(ByteArray(2 * 2 * 4) { 0x40 }),
            isFullyTransparent = false,
            isPreviewMip = false,
            targetMaxDimension = 2,
            pixelFormat = TexturePixelFormat.RGBA8,
            usage = TextureUsage.SRGB_COLOR,
            isTopDown = false,
        )
        return PackedSheenResult(
            data = data,
            bakedTransforms = false,
            outputTransform = TextureTransform(),
            estimatedBytes = bytes,
        )
    }

    @Test
    fun `clearcoat and sheen cache companion defaults match RenderMemoryBudget limits`() {
        assertEquals(
            RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_CLEARCOAT_ENTRIES,
            GlesSplitClearcoatCache.DEFAULT_MAX_ENTRIES,
        )
        assertEquals(
            RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_CLEARCOAT_BYTES,
            GlesSplitClearcoatCache.DEFAULT_MAX_BYTES,
        )
        assertEquals(
            RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_SHEEN_ENTRIES,
            GlesSplitSheenCache.DEFAULT_MAX_ENTRIES,
        )
        assertEquals(
            RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_SHEEN_BYTES,
            GlesSplitSheenCache.DEFAULT_MAX_BYTES,
        )

        val clearcoat = GlesSplitClearcoatCache()
        assertEquals(RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_CLEARCOAT_ENTRIES, clearcoat.maxEntries)
        assertEquals(RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_CLEARCOAT_BYTES, clearcoat.maxBytes)

        val sheen = GlesSplitSheenCache()
        assertEquals(RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_SHEEN_ENTRIES, sheen.maxEntries)
        assertEquals(RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_SHEEN_BYTES, sheen.maxBytes)

        assertEquals(
            RenderMemoryBudget.DEFAULT_MAX_GPU_DIFFUSE_TRANSMISSION_ENTRIES,
            GlesDiffuseTransmissionCache.DEFAULT_MAX_ENTRIES,
        )
        assertEquals(
            RenderMemoryBudget.DEFAULT_MAX_GPU_DIFFUSE_TRANSMISSION_BYTES,
            GlesDiffuseTransmissionCache.DEFAULT_MAX_BYTES,
        )
        val diffuseTransmission = GlesDiffuseTransmissionCache()
        assertEquals(
            RenderMemoryBudget.DEFAULT_MAX_GPU_DIFFUSE_TRANSMISSION_ENTRIES,
            diffuseTransmission.maxEntries,
        )
        assertEquals(
            RenderMemoryBudget.DEFAULT_MAX_GPU_DIFFUSE_TRANSMISSION_BYTES,
            diffuseTransmission.maxBytes,
        )
    }

    @Test
    fun `fromBudget initializes clearcoat and sheen caches with dedicated MemoryBudgetProfile limits`() {
        val highEndBudget = MemoryBudgetProfile.forDevice(
            maxHeapBytes = 512L * 1024L * 1024L,
            totalDeviceRamBytes = 8L * 1024L * 1024L * 1024L,
            vramBudgetMb = 1024,
            isLowRamDevice = false,
            deviceTier = DeviceTier.HIGH_END,
        )
        val constrainedBudget = MemoryBudgetProfile.forDevice(
            maxHeapBytes = 192L * 1024L * 1024L,
            totalDeviceRamBytes = 2L * 1024L * 1024L * 1024L,
            vramBudgetMb = 128,
            isLowRamDevice = true,
            deviceTier = DeviceTier.CONSTRAINED,
        )

        val highEndClearcoat = GlesSplitClearcoatCache.fromBudget(highEndBudget)
        assertEquals(highEndBudget.gpuSplitClearcoatCacheEntries, highEndClearcoat.maxEntries)
        assertEquals(highEndBudget.gpuSplitClearcoatCacheBytes, highEndClearcoat.maxBytes)
        assertEquals(RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_CLEARCOAT_ENTRIES, highEndClearcoat.maxEntries)
        assertEquals(RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_CLEARCOAT_BYTES, highEndClearcoat.maxBytes)

        val highEndSheen = GlesSplitSheenCache.fromBudget(highEndBudget)
        assertEquals(highEndBudget.gpuSplitSheenCacheEntries, highEndSheen.maxEntries)
        assertEquals(highEndBudget.gpuSplitSheenCacheBytes, highEndSheen.maxBytes)
        assertEquals(RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_SHEEN_ENTRIES, highEndSheen.maxEntries)
        assertEquals(RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_SHEEN_BYTES, highEndSheen.maxBytes)

        val constrainedClearcoat = GlesSplitClearcoatCache.fromBudget(constrainedBudget)
        assertEquals(constrainedBudget.gpuSplitClearcoatCacheEntries, constrainedClearcoat.maxEntries)
        assertEquals(constrainedBudget.gpuSplitClearcoatCacheBytes, constrainedClearcoat.maxBytes)
        assertTrue(
            "Constrained clearcoat byte budget must remain strictly below specular",
            constrainedClearcoat.maxBytes < constrainedBudget.gpuSplitSpecularCacheBytes,
        )

        val constrainedSheen = GlesSplitSheenCache.fromBudget(constrainedBudget)
        assertEquals(constrainedBudget.gpuSplitSheenCacheEntries, constrainedSheen.maxEntries)
        assertEquals(constrainedBudget.gpuSplitSheenCacheBytes, constrainedSheen.maxBytes)
        assertTrue(
            "Constrained sheen byte budget must remain strictly below specular",
            constrainedSheen.maxBytes < constrainedBudget.gpuSplitSpecularCacheBytes,
        )
    }

    @Test
    fun `resizeGlesSplitMaterialGpuCaches applies dedicated clearcoat and sheen budgets and evicts excess on shrink`() {
        val highEndBudget = MemoryBudgetProfile.forDevice(
            maxHeapBytes = 512L * 1024L * 1024L,
            totalDeviceRamBytes = 8L * 1024L * 1024L * 1024L,
            vramBudgetMb = 1024,
            isLowRamDevice = false,
            deviceTier = DeviceTier.HIGH_END,
        )
        val constrainedBudget = MemoryBudgetProfile.forDevice(
            maxHeapBytes = 192L * 1024L * 1024L,
            totalDeviceRamBytes = 2L * 1024L * 1024L * 1024L,
            vramBudgetMb = 128,
            isLowRamDevice = true,
            deviceTier = DeviceTier.CONSTRAINED,
        )

        var nextClearcoatGlId = 100
        val deletedClearcoatIds = mutableListOf<Int>()
        val beforeDestroyClearcoatIds = mutableListOf<Int>()
        val splitClearcoatGpuCache = GlesSplitClearcoatCache(
            maxEntries = highEndBudget.gpuSplitClearcoatCacheEntries,
            maxBytes = highEndBudget.gpuSplitClearcoatCacheBytes,
            uploadTexture = { packed ->
                GlesSplitClearcoatCache.Entry(
                    glId = nextClearcoatGlId++,
                    isTopDown = packed.data.isTopDown,
                    outputTransform = packed.outputTransform,
                    gpuBytes = packed.estimatedBytes,
                )
            },
            deleteGlTexture = { val _ = deletedClearcoatIds.add(it) },
        ).apply {
            onBeforeDestroyTexture = { val _ = beforeDestroyClearcoatIds.add(it) }
        }

        var nextSheenGlId = 200
        val deletedSheenIds = mutableListOf<Int>()
        val beforeDestroySheenIds = mutableListOf<Int>()
        val splitSheenGpuCache = GlesSplitSheenCache(
            maxEntries = highEndBudget.gpuSplitSheenCacheEntries,
            maxBytes = highEndBudget.gpuSplitSheenCacheBytes,
            uploadTexture = { packed, isSrgb ->
                GlesSplitSheenCache.Entry(
                    glId = nextSheenGlId++,
                    isTopDown = packed.data.isTopDown,
                    isSrgb = isSrgb,
                    outputTransform = packed.outputTransform,
                    gpuBytes = packed.estimatedBytes,
                )
            },
            deleteGlTexture = { val _ = deletedSheenIds.add(it) },
        ).apply {
            onBeforeDestroyTexture = { val _ = beforeDestroySheenIds.add(it) }
        }

        val splitSpecularGpuCache = GlesSplitSpecularCache(
            maxEntries = highEndBudget.gpuSplitSpecularCacheEntries,
            maxBytes = highEndBudget.gpuSplitSpecularCacheBytes,
        )
        val splitTransmissionThicknessGpuCache = GlesSplitTransmissionThicknessCache(
            maxEntries = highEndBudget.gpuSplitTransmissionThicknessCacheEntries,
            maxBytes = highEndBudget.gpuSplitTransmissionThicknessCacheBytes,
        )
        val diffuseTransmissionGpuCache = GlesDiffuseTransmissionCache(
            maxEntries = highEndBudget.gpuDiffuseTransmissionCacheEntries,
            maxBytes = highEndBudget.gpuDiffuseTransmissionCacheBytes,
        )

        val t = TextureTransform()
        val entryBytes = 1024L * 1024L // 1 MiB each
        repeat(4) {
            val ccKey = SplitClearcoatKey(UUID.randomUUID(), t, UUID.randomUUID(), t, 4)
            assertNotNull(splitClearcoatGpuCache.getOrUpload(ccKey, packedClearcoat(entryBytes)))
            val sheenKey = SplitSheenKey(UUID.randomUUID(), t, UUID.randomUUID(), t, 4)
            assertNotNull(
                splitSheenGpuCache.getOrUpload(sheenKey, packedSheen(entryBytes), useSrgbInternalFormat = true),
            )
        }
        assertEquals(4, splitClearcoatGpuCache.size)
        assertEquals(4, splitSheenGpuCache.size)

        // Resize down to constrained budget (<= 2 MiB; clearcoat & sheen enforce dedicated 1 MiB floor).
        resizeGlesSplitMaterialGpuCaches(
            budget = constrainedBudget,
            splitSpecularGpuCache = splitSpecularGpuCache,
            splitTransmissionThicknessGpuCache = splitTransmissionThicknessGpuCache,
            splitClearcoatGpuCache = splitClearcoatGpuCache,
            splitSheenGpuCache = splitSheenGpuCache,
            diffuseTransmissionGpuCache = diffuseTransmissionGpuCache,
        )

        assertEquals(constrainedBudget.gpuSplitSpecularCacheEntries, splitSpecularGpuCache.maxEntries)
        assertEquals(constrainedBudget.gpuSplitSpecularCacheBytes, splitSpecularGpuCache.maxBytes)
        assertEquals(
            constrainedBudget.gpuSplitTransmissionThicknessCacheEntries,
            splitTransmissionThicknessGpuCache.maxEntries,
        )
        assertEquals(
            constrainedBudget.gpuSplitTransmissionThicknessCacheBytes,
            splitTransmissionThicknessGpuCache.maxBytes,
        )
        assertEquals(constrainedBudget.gpuSplitClearcoatCacheEntries, splitClearcoatGpuCache.maxEntries)
        assertEquals(constrainedBudget.gpuSplitClearcoatCacheBytes, splitClearcoatGpuCache.maxBytes)
        assertEquals(constrainedBudget.gpuSplitSheenCacheEntries, splitSheenGpuCache.maxEntries)
        assertEquals(constrainedBudget.gpuSplitSheenCacheBytes, splitSheenGpuCache.maxBytes)
        assertEquals(
            constrainedBudget.gpuDiffuseTransmissionCacheEntries,
            diffuseTransmissionGpuCache.maxEntries,
        )
        assertEquals(
            constrainedBudget.gpuDiffuseTransmissionCacheBytes,
            diffuseTransmissionGpuCache.maxBytes,
        )

        assertTrue(
            "Clearcoat cache residency must respect constrained byte budget",
            splitClearcoatGpuCache.estimatedGpuBytes <= constrainedBudget.gpuSplitClearcoatCacheBytes,
        )
        assertTrue(
            "Sheen cache residency must respect constrained byte budget",
            splitSheenGpuCache.estimatedGpuBytes <= constrainedBudget.gpuSplitSheenCacheBytes,
        )
        assertEquals(beforeDestroyClearcoatIds, deletedClearcoatIds)
        assertEquals(beforeDestroySheenIds, deletedSheenIds)
        assertTrue("Expected clearcoat LRU evictions on budget shrink", deletedClearcoatIds.isNotEmpty())
        assertTrue("Expected sheen LRU evictions on budget shrink", deletedSheenIds.isNotEmpty())

        // Resizing back to high-end restores dedicated 16-entry / 8 MiB caps (not specular's 32 / 16 MiB).
        resizeGlesSplitMaterialGpuCaches(
            budget = highEndBudget,
            splitSpecularGpuCache = splitSpecularGpuCache,
            splitTransmissionThicknessGpuCache = splitTransmissionThicknessGpuCache,
            splitClearcoatGpuCache = splitClearcoatGpuCache,
            splitSheenGpuCache = splitSheenGpuCache,
            diffuseTransmissionGpuCache = diffuseTransmissionGpuCache,
        )
        assertEquals(RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_CLEARCOAT_ENTRIES, splitClearcoatGpuCache.maxEntries)
        assertEquals(RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_CLEARCOAT_BYTES, splitClearcoatGpuCache.maxBytes)
        assertEquals(RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_SHEEN_ENTRIES, splitSheenGpuCache.maxEntries)
        assertEquals(RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_SHEEN_BYTES, splitSheenGpuCache.maxBytes)
        assertEquals(
            RenderMemoryBudget.DEFAULT_MAX_GPU_DIFFUSE_TRANSMISSION_ENTRIES,
            diffuseTransmissionGpuCache.maxEntries,
        )
        assertEquals(
            RenderMemoryBudget.DEFAULT_MAX_GPU_DIFFUSE_TRANSMISSION_BYTES,
            diffuseTransmissionGpuCache.maxBytes,
        )

        // Verify diffuseTransmissionGpuCache follows its own dedicated budget fields independently of splitSpecular.
        val distinctDiffuseTransmissionBudget = highEndBudget.copy(
            gpuSplitSpecularCacheEntries = 30,
            gpuSplitSpecularCacheBytes = 15L * 1024L * 1024L,
            gpuDiffuseTransmissionCacheEntries = 11,
            gpuDiffuseTransmissionCacheBytes = 5L * 1024L * 1024L,
        )
        resizeGlesSplitMaterialGpuCaches(
            budget = distinctDiffuseTransmissionBudget,
            splitSpecularGpuCache = splitSpecularGpuCache,
            splitTransmissionThicknessGpuCache = splitTransmissionThicknessGpuCache,
            splitClearcoatGpuCache = splitClearcoatGpuCache,
            splitSheenGpuCache = splitSheenGpuCache,
            diffuseTransmissionGpuCache = diffuseTransmissionGpuCache,
        )
        assertEquals(30, splitSpecularGpuCache.maxEntries)
        assertEquals(15L * 1024L * 1024L, splitSpecularGpuCache.maxBytes)
        assertEquals(11, diffuseTransmissionGpuCache.maxEntries)
        assertEquals(5L * 1024L * 1024L, diffuseTransmissionGpuCache.maxBytes)
    }

    @Test
    fun `lowering vramBudgetMb from 256 to 64 MiB shrinks all five GLES auxiliary PBR GPU caches while preserving minimum floor`() {
        val mib = 1024L * 1024L
        val gib = 1024L * mib
        val budget256 = MemoryBudgetProfile.forDevice(
            maxHeapBytes = 512L * mib,
            totalDeviceRamBytes = 4L * gib,
            vramBudgetMb = 256,
            isLowRamDevice = false,
            deviceTier = DeviceTier.CONSTRAINED,
        )
        val budget64 = MemoryBudgetProfile.forDevice(
            maxHeapBytes = 512L * mib,
            totalDeviceRamBytes = 4L * gib,
            vramBudgetMb = 64,
            isLowRamDevice = false,
            deviceTier = DeviceTier.CONSTRAINED,
        )

        val splitSpecularGpuCache = GlesSplitSpecularCache(
            maxEntries = budget256.gpuSplitSpecularCacheEntries,
            maxBytes = budget256.gpuSplitSpecularCacheBytes,
        )
        val splitTransmissionThicknessGpuCache = GlesSplitTransmissionThicknessCache(
            maxEntries = budget256.gpuSplitTransmissionThicknessCacheEntries,
            maxBytes = budget256.gpuSplitTransmissionThicknessCacheBytes,
        )
        val splitClearcoatGpuCache = GlesSplitClearcoatCache.fromBudget(budget256)
        val splitSheenGpuCache = GlesSplitSheenCache.fromBudget(budget256)
        val diffuseTransmissionGpuCache = GlesDiffuseTransmissionCache(
            maxEntries = budget256.gpuDiffuseTransmissionCacheEntries,
            maxBytes = budget256.gpuDiffuseTransmissionCacheBytes,
        )

        resizeGlesSplitMaterialGpuCaches(
            budget = budget64,
            splitSpecularGpuCache = splitSpecularGpuCache,
            splitTransmissionThicknessGpuCache = splitTransmissionThicknessGpuCache,
            splitClearcoatGpuCache = splitClearcoatGpuCache,
            splitSheenGpuCache = splitSheenGpuCache,
            diffuseTransmissionGpuCache = diffuseTransmissionGpuCache,
        )

        assertTrue(splitSpecularGpuCache.maxBytes < budget256.gpuSplitSpecularCacheBytes)
        assertTrue(splitTransmissionThicknessGpuCache.maxBytes < budget256.gpuSplitTransmissionThicknessCacheBytes)
        assertTrue(splitClearcoatGpuCache.maxBytes < budget256.gpuSplitClearcoatCacheBytes)
        assertTrue(splitSheenGpuCache.maxBytes < budget256.gpuSplitSheenCacheBytes)
        assertTrue(diffuseTransmissionGpuCache.maxBytes < budget256.gpuDiffuseTransmissionCacheBytes)

        val resizedBytes = listOf(
            splitSpecularGpuCache.maxBytes,
            splitTransmissionThicknessGpuCache.maxBytes,
            splitClearcoatGpuCache.maxBytes,
            splitSheenGpuCache.maxBytes,
            diffuseTransmissionGpuCache.maxBytes,
        )
        val resizedEntries = listOf(
            splitSpecularGpuCache.maxEntries,
            splitTransmissionThicknessGpuCache.maxEntries,
            splitClearcoatGpuCache.maxEntries,
            splitSheenGpuCache.maxEntries,
            diffuseTransmissionGpuCache.maxEntries,
        )
        assertTrue(resizedBytes.all { it >= MemoryBudgetProfile.MIN_GPU_AUXILIARY_PBR_CACHE_BYTES })
        assertTrue(resizedEntries.all { it >= MemoryBudgetProfile.MIN_GPU_AUXILIARY_PBR_CACHE_ENTRIES })
        assertTrue(budget64.totalGpuAuxiliaryPbrCacheBytes <= (budget64.gpuTextureBudgetBytes * 25L) / 100L)
    }
}

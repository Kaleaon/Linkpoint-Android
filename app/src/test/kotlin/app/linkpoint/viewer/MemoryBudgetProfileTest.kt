package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.audio.SoundFetcher
import app.linkpoint.core.cache.BackgroundAssetCacheEngine
import app.linkpoint.core.env.SettingsAssetFetcher
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.liveIoTestScope
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.AnimFetcher
import app.linkpoint.core.scene.LegacyMaterialFetcher
import app.linkpoint.core.scene.LocalMeshRegistry
import app.linkpoint.core.scene.MaterialFetcher
import app.linkpoint.core.scene.MeshFetcher
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaFrame
import app.linkpoint.core.scene.SculptFetcher
import app.linkpoint.viewer.audio.AndroidSoundBackend
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.StreamingCacheController
import app.linkpoint.viewer.world.BoundedGpuGeometryCache
import app.linkpoint.viewer.world.Materials
import app.linkpoint.viewer.world.NativeBufferPool
import app.linkpoint.viewer.world.shared.ClearcoatIridescencePackCache
import app.linkpoint.viewer.world.shared.DeviceMemoryProfile
import app.linkpoint.viewer.world.shared.DiffuseTransmissionPackCache
import app.linkpoint.viewer.world.shared.RenderMemoryBudget
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import app.linkpoint.viewer.world.shared.SharedTextureCacheCoordinator
import app.linkpoint.viewer.world.shared.SharedTextureEntry
import app.linkpoint.viewer.world.shared.SplitSpecularPackCache
import app.linkpoint.viewer.world.shared.SplitTransmissionThicknessPackCache
import app.linkpoint.viewer.world.shared.TextureCacheBackend
import app.linkpoint.viewer.world.shared.effectiveVramBudgetMb
import coil3.ColorImage
import coil3.SingletonImageLoader
import coil3.memory.MemoryCache
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.nio.file.Files
import java.util.UUID

class MemoryBudgetProfileTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private companion object {
        const val MIB: Long = 1024L * 1024L
        const val GIB: Long = 1024L * 1024L * 1024L
    }

    private data class ConstrainedDeviceCase(
        val ramBytes: Long,
        val isLowRam: Boolean,
        val label: String,
        val expectedEffectiveHeap: Long,
    )

    @Test
    fun `constrained 192 MiB and 256 MiB heaps keep cumulative JVM heap caches at or below 55 percent`() {
        for (heapMb in listOf(128L, 192L, 256L)) {
            val heapBytes = heapMb * MIB
            val maxAllowed = (heapBytes * 55L) / 100L
            for (ramGb in listOf(2L, 4L, 8L)) {
                for (vramMb in listOf(64, 128, 256, 512, 1024)) {
                    val profile = MemoryBudgetProfile.forDevice(
                        maxHeapBytes = heapBytes,
                        totalDeviceRamBytes = ramGb * GIB,
                        vramBudgetMb = vramMb,
                    )
                    assertTrue(
                        "Total JVM heap cache bytes (${profile.totalJvmHeapCacheBytes / MIB} MiB) must be <= 55% " +
                            "(${maxAllowed / MIB} MiB) on a $heapMb MiB heap / $ramGb GiB RAM / $vramMb MiB VRAM",
                        profile.totalJvmHeapCacheBytes <= maxAllowed,
                    )
                    assertTrue(
                        "AnimFetcher, LegacyMaterialFetcher, and BackgroundAssetCacheEngine must scale down on $heapMb MiB heap",
                        profile.animCacheBytes < AnimFetcher.DEFAULT_MAX_ANIM_CACHE_BYTES &&
                            profile.legacyMaterialCacheEntries < LegacyMaterialFetcher.DEFAULT_MAX_CACHE_ENTRIES &&
                            profile.backgroundPendingWriteBytes in 1L until BackgroundAssetCacheEngine.MAX_PENDING_WRITE_BYTES,
                    )
                    assertTrue(
                        "Mesh decoded entry cap must scale down on $heapMb MiB heap",
                        profile.meshDecodedCacheEntries < MeshFetcher.DEFAULT_MAX_DECODED_MESH_ENTRIES,
                    )
                    assertTrue(
                        "Filament material pools must scale down on $heapMb MiB heap",
                        profile.maxUnlitMaterials < Materials.DEFAULT_MAX_UNLIT_INSTANCES &&
                            profile.maxLitMaterials < Materials.DEFAULT_MAX_LIT_INSTANCES &&
                            profile.maxLitMaskedMaterials < Materials.DEFAULT_MAX_LIT_MASKED_INSTANCES &&
                            profile.maxLitBlendMaterials < Materials.DEFAULT_MAX_LIT_BLEND_INSTANCES,
                    )
                    assertTrue(
                        "Shared geometry pool must lower its 32 MiB floor on sub-256 MiB heaps",
                        if (heapMb < 256L) profile.sharedGeometryPoolBytes < 32L * MIB else true,
                    )
                    assertTrue(
                        "Shared rigged geometry pool must stay <= shared geometry pool",
                        profile.sharedRiggedGeometryPoolBytes <= profile.sharedGeometryPoolBytes,
                    )
                    assertTrue(
                        "Native staging pools and slabs must scale down on $heapMb MiB heap",
                        profile.textureStagingPoolBytes < SharedRenderResourcePool.DEFAULT_TEXTURE_STAGING_POOL_BYTES &&
                            profile.geometryScratchPoolBytes < SharedRenderResourcePool.DEFAULT_GEOMETRY_SCRATCH_POOL_BYTES &&
                            profile.textureStagingSlabBytes.toLong() <= profile.textureStagingPoolBytes &&
                            profile.geometryScratchSlabBytes.toLong() <= profile.geometryScratchPoolBytes,
                    )
                    assertTrue(
                        "GPU geometry caches must scale down on $heapMb MiB heap",
                        profile.gpuPrimCacheBytes < BoundedGpuGeometryCache.DEFAULT_MAX_PRIM_BYTES &&
                            profile.gpuFoliageCacheBytes < BoundedGpuGeometryCache.DEFAULT_MAX_FOLIAGE_BYTES &&
                            profile.gpuMeshCacheBytes < BoundedGpuGeometryCache.DEFAULT_MAX_MESH_BYTES &&
                            profile.gpuRiggedMeshCacheBytes < BoundedGpuGeometryCache.DEFAULT_MAX_RIGGED_MESH_BYTES &&
                            profile.gpuSculptCacheBytes < BoundedGpuGeometryCache.DEFAULT_MAX_SCULPT_BYTES,
                    )
                    assertTrue(
                        "Split specular CPU and GPU caches must scale down on $heapMb MiB heap",
                        profile.splitSpecularPackCacheBytes < SplitSpecularPackCache.DEFAULT_MAX_BYTES &&
                            profile.splitSpecularPackCacheEntries < SplitSpecularPackCache.DEFAULT_MAX_ENTRIES &&
                            profile.gpuSplitSpecularCacheBytes < RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_SPECULAR_BYTES &&
                            profile.gpuSplitSpecularCacheEntries < RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_SPECULAR_ENTRIES,
                    )
                    assertTrue(
                        "Split transmission/thickness CPU and GPU caches must scale down on $heapMb MiB heap",
                        profile.splitTransmissionThicknessPackCacheBytes < SplitTransmissionThicknessPackCache.DEFAULT_MAX_BYTES &&
                            profile.splitTransmissionThicknessPackCacheEntries < SplitTransmissionThicknessPackCache.DEFAULT_MAX_ENTRIES &&
                            profile.gpuSplitTransmissionThicknessCacheBytes <
                            RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_TRANSMISSION_THICKNESS_BYTES &&
                            profile.gpuSplitTransmissionThicknessCacheEntries <
                            RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_TRANSMISSION_THICKNESS_ENTRIES,
                    )
                }
            }
        }
    }

    @Test
    fun `high-end 512 MiB and 1024 MiB heaps preserve exact legacy default ceilings on non-constrained RAM`() {
        for (heapMb in listOf(512L, 1024L)) {
            val heapBytes = heapMb * MIB
            for (ramGb in listOf(0L, 8L)) {
                val ramBytes = ramGb * GIB
                val profile = MemoryBudgetProfile.forDevice(
                    maxHeapBytes = heapBytes,
                    totalDeviceRamBytes = ramBytes,
                    vramBudgetMb = 256,
                )
                assertEquals(TextureFetcher.DEFAULT_MAX_DECODED_CACHE_BYTES, profile.textureDecodedCacheBytes)
                assertEquals(TextureFetcher.DEFAULT_MAX_MIP_CACHE_BYTES, profile.textureMipCacheBytes)
                assertEquals(TextureFetcher.DEFAULT_MAX_STAGED_RAW_BYTES, profile.textureStagedRawBytes)
                assertEquals(MeshFetcher.DEFAULT_MAX_RAW_MESH_CACHE_BYTES, profile.meshRawCacheBytes)
                assertEquals(MeshFetcher.DEFAULT_MAX_DECODED_MESH_CACHE_BYTES, profile.meshDecodedCacheBytes)
                assertEquals(MeshFetcher.DEFAULT_MAX_DECODED_MESH_ENTRIES, profile.meshDecodedCacheEntries)
                assertEquals(MeshFetcher.DEFAULT_MAX_PHYSICS_MESH_CACHE_BYTES, profile.meshPhysicsCacheBytes)
                assertEquals(MeshFetcher.DEFAULT_MAX_PHYSICS_MESH_ENTRIES, profile.meshPhysicsCacheEntries)
                assertEquals(MaterialFetcher.DEFAULT_MAX_MATERIAL_CACHE_BYTES, profile.materialCacheBytes)
                assertEquals(SculptFetcher.DEFAULT_MAX_SCULPT_CACHE_BYTES, profile.sculptCacheBytes)
                assertEquals(AnimFetcher.DEFAULT_MAX_ANIM_CACHE_BYTES, profile.animCacheBytes)
                assertEquals(LegacyMaterialFetcher.DEFAULT_MAX_CACHE_ENTRIES, profile.legacyMaterialCacheEntries)
                assertEquals(BackgroundAssetCacheEngine.MAX_PENDING_WRITE_BYTES, profile.backgroundPendingWriteBytes)
                assertEquals(SoundFetcher.DEFAULT_MAX_CACHE_BYTES, profile.soundRawCacheBytes)
                assertEquals(SettingsAssetFetcher.DEFAULT_MAX_SETTINGS_CACHE_BYTES, profile.settingsAssetCacheBytes)
                assertEquals(AndroidSoundBackend.DEFAULT_MAX_PCM_CACHE_BYTES, profile.soundPcmCacheBytes)
                assertEquals(StreamingCacheController.DEFAULT_MEMORY_CACHE_BYTES, profile.coilMemoryCacheBytes)
                assertEquals(MemoryBudgetProfile.DEFAULT_MAP_TILE_CACHE_BYTES, profile.mapTileCacheBytes)
                assertEquals(LocalTextureRegistry.DEFAULT_MAX_TOTAL_BYTES, profile.localTextureCacheBytes)
                assertEquals(LocalMeshRegistry.DEFAULT_MAX_TOTAL_BYTES, profile.localMeshCacheBytes)
                assertEquals(SplitSpecularPackCache.DEFAULT_MAX_BYTES, profile.splitSpecularPackCacheBytes)
                assertEquals(SplitSpecularPackCache.DEFAULT_MAX_ENTRIES, profile.splitSpecularPackCacheEntries)
                assertEquals(
                    SplitTransmissionThicknessPackCache.DEFAULT_MAX_BYTES,
                    profile.splitTransmissionThicknessPackCacheBytes,
                )
                assertEquals(
                    SplitTransmissionThicknessPackCache.DEFAULT_MAX_ENTRIES,
                    profile.splitTransmissionThicknessPackCacheEntries,
                )
                val expectedEffVramMb = effectiveVramBudgetMb(256, heapBytes, totalMemBytes = ramBytes).toLong()
                if (expectedEffVramMb >= MemoryBudgetProfile.DEFAULT_VRAM_BUDGET_MB.toLong()) {
                    assertEquals(RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_SPECULAR_BYTES, profile.gpuSplitSpecularCacheBytes)
                    assertEquals(RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_SPECULAR_ENTRIES, profile.gpuSplitSpecularCacheEntries)
                    assertEquals(
                        RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_TRANSMISSION_THICKNESS_BYTES,
                        profile.gpuSplitTransmissionThicknessCacheBytes,
                    )
                    assertEquals(
                        RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_TRANSMISSION_THICKNESS_ENTRIES,
                        profile.gpuSplitTransmissionThicknessCacheEntries,
                    )
                    assertEquals(RenderMemoryBudget.DEFAULT_MAX_GPU_ORM_REPACK_BYTES, profile.gpuOrmRepackCacheBytes)
                    assertEquals(RenderMemoryBudget.DEFAULT_MAX_GPU_ORM_REPACK_ENTRIES, profile.gpuOrmRepackCacheEntries)
                    assertEquals(
                        RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_CLEARCOAT_BYTES,
                        profile.gpuSplitClearcoatCacheBytes,
                    )
                    assertEquals(
                        RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_CLEARCOAT_ENTRIES,
                        profile.gpuSplitClearcoatCacheEntries,
                    )
                    assertEquals(
                        RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_SHEEN_BYTES,
                        profile.gpuSplitSheenCacheBytes,
                    )
                    assertEquals(
                        RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_SHEEN_ENTRIES,
                        profile.gpuSplitSheenCacheEntries,
                    )
                    assertEquals(
                        RenderMemoryBudget.DEFAULT_MAX_GPU_CLEARCOAT_IRIDESCENCE_BYTES,
                        profile.gpuClearcoatIridescenceCacheBytes,
                    )
                    assertEquals(
                        RenderMemoryBudget.DEFAULT_MAX_GPU_CLEARCOAT_IRIDESCENCE_ENTRIES,
                        profile.gpuClearcoatIridescenceCacheEntries,
                    )
                    assertEquals(
                        RenderMemoryBudget.DEFAULT_MAX_GPU_DIFFUSE_TRANSMISSION_BYTES,
                        profile.gpuDiffuseTransmissionCacheBytes,
                    )
                    assertEquals(
                        RenderMemoryBudget.DEFAULT_MAX_GPU_DIFFUSE_TRANSMISSION_ENTRIES,
                        profile.gpuDiffuseTransmissionCacheEntries,
                    )
                    assertEquals(72L * MIB, profile.totalGpuAuxiliaryPbrCacheBytes)
                } else {
                    assertTrue(
                        "Low effective VRAM ($expectedEffVramMb MiB) must cap totalGpuAuxiliaryPbrCacheBytes at <= 25%",
                        profile.totalGpuAuxiliaryPbrCacheBytes <= (profile.gpuTextureBudgetBytes * 25L) / 100L,
                    )
                    assertTrue(profile.gpuSplitSpecularCacheBytes < RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_SPECULAR_BYTES)
                }
                assertEquals(
                    RenderMemoryBudget.DEFAULT_MAX_SPLIT_CLEARCOAT_PACK_BYTES,
                    profile.splitClearcoatPackCacheBytes,
                )
                assertEquals(
                    RenderMemoryBudget.DEFAULT_MAX_SPLIT_CLEARCOAT_PACK_ENTRIES,
                    profile.splitClearcoatPackCacheEntries,
                )
                assertEquals(
                    RenderMemoryBudget.DEFAULT_MAX_SPLIT_SHEEN_PACK_BYTES,
                    profile.splitSheenPackCacheBytes,
                )
                assertEquals(
                    RenderMemoryBudget.DEFAULT_MAX_SPLIT_SHEEN_PACK_ENTRIES,
                    profile.splitSheenPackCacheEntries,
                )
                assertEquals(
                    ClearcoatIridescencePackCache.DEFAULT_MAX_BYTES,
                    profile.clearcoatIridescencePackCacheBytes,
                )
                assertEquals(
                    ClearcoatIridescencePackCache.DEFAULT_MAX_ENTRIES,
                    profile.clearcoatIridescencePackCacheEntries,
                )
                assertEquals(
                    DiffuseTransmissionPackCache.DEFAULT_MAX_BYTES,
                    profile.diffuseTransmissionPackCacheBytes,
                )
                assertEquals(
                    DiffuseTransmissionPackCache.DEFAULT_MAX_ENTRIES,
                    profile.diffuseTransmissionPackCacheEntries,
                )
                assertEquals(SharedRenderResourcePool.DEFAULT_TEXTURE_STAGING_POOL_BYTES, profile.textureStagingPoolBytes)
                assertEquals(SharedRenderResourcePool.DEFAULT_TEXTURE_STAGING_SLAB_BYTES, profile.textureStagingSlabBytes)
                assertEquals(SharedRenderResourcePool.DEFAULT_GEOMETRY_SCRATCH_POOL_BYTES, profile.geometryScratchPoolBytes)
                assertEquals(SharedRenderResourcePool.DEFAULT_GEOMETRY_SCRATCH_SLAB_BYTES, profile.geometryScratchSlabBytes)
                assertEquals(BoundedGpuGeometryCache.DEFAULT_MAX_PRIM_BYTES, profile.gpuPrimCacheBytes)
                assertEquals(BoundedGpuGeometryCache.DEFAULT_MAX_PRIM_ENTRIES, profile.gpuPrimCacheEntries)
                assertEquals(BoundedGpuGeometryCache.DEFAULT_MAX_FOLIAGE_BYTES, profile.gpuFoliageCacheBytes)
                assertEquals(BoundedGpuGeometryCache.DEFAULT_MAX_FOLIAGE_ENTRIES, profile.gpuFoliageCacheEntries)
                assertEquals(BoundedGpuGeometryCache.DEFAULT_MAX_MESH_BYTES, profile.gpuMeshCacheBytes)
                assertEquals(BoundedGpuGeometryCache.DEFAULT_MAX_MESH_ENTRIES, profile.gpuMeshCacheEntries)
                assertEquals(BoundedGpuGeometryCache.DEFAULT_MAX_RIGGED_MESH_BYTES, profile.gpuRiggedMeshCacheBytes)
                assertEquals(BoundedGpuGeometryCache.DEFAULT_MAX_RIGGED_MESH_ENTRIES, profile.gpuRiggedMeshCacheEntries)
                assertEquals(BoundedGpuGeometryCache.DEFAULT_MAX_SCULPT_BYTES, profile.gpuSculptCacheBytes)
                assertEquals(BoundedGpuGeometryCache.DEFAULT_MAX_SCULPT_ENTRIES, profile.gpuSculptCacheEntries)
                assertEquals(Materials.DEFAULT_MAX_UNLIT_INSTANCES, profile.maxUnlitMaterials)
                assertEquals(Materials.DEFAULT_MAX_LIT_INSTANCES, profile.maxLitMaterials)
                assertEquals(Materials.DEFAULT_MAX_LIT_MASKED_INSTANCES, profile.maxLitMaskedMaterials)
                assertEquals(Materials.DEFAULT_MAX_LIT_BLEND_INSTANCES, profile.maxLitBlendMaterials)

                val expectedSharedGeom = (expectedEffVramMb / 3L).coerceIn(32L, 192L) * MIB
                val expectedSharedRigged = minOf(
                    expectedSharedGeom,
                    ((expectedEffVramMb * 24L) / 256L).coerceIn(6L, 48L) * MIB,
                )
                assertEquals(expectedEffVramMb * MIB, profile.gpuTextureBudgetBytes)
                assertEquals((expectedEffVramMb / 2L).coerceIn(32L, 256L) * MIB, profile.sharedTexturePoolBytes)
                assertEquals(expectedSharedGeom, profile.sharedGeometryPoolBytes)
                assertEquals(expectedSharedRigged, profile.sharedRiggedGeometryPoolBytes)
                if (expectedEffVramMb == 256L) {
                    assertEquals(SharedRenderResourcePool.DEFAULT_MAX_RIGGED_GEOMETRY_POOL_BYTES, profile.sharedRiggedGeometryPoolBytes)
                }
            }
        }
    }

    @Test
    fun `constrained 2-4 GiB and low-RAM devices with 512 MiB largeHeap scale below legacy defaults`() {
        val largeHeapBytes = 512L * MIB
        val deviceCases = listOf(
            ConstrainedDeviceCase(
                ramBytes = 2L * GIB,
                isLowRam = true,
                label = "2 GiB low-RAM",
                expectedEffectiveHeap = 128L * MIB,
            ),
            ConstrainedDeviceCase(
                ramBytes = 2L * GIB,
                isLowRam = false,
                label = "2 GiB",
                expectedEffectiveHeap = 192L * MIB,
            ),
            ConstrainedDeviceCase(
                ramBytes = 3L * GIB,
                isLowRam = false,
                label = "3 GiB",
                expectedEffectiveHeap = 256L * MIB,
            ),
            ConstrainedDeviceCase(
                ramBytes = 4L * GIB,
                isLowRam = false,
                label = "4 GiB",
                expectedEffectiveHeap = 384L * MIB,
            ),
            ConstrainedDeviceCase(
                ramBytes = 8L * GIB,
                isLowRam = true,
                label = "8 GiB low-RAM",
                expectedEffectiveHeap = 192L * MIB,
            ),
        )
        for ((ramBytes, isLowRam, label, expectedEffectiveHeap) in deviceCases) {
            assertEquals(
                "$label physicalRamHeapCeilingBytes",
                expectedEffectiveHeap,
                MemoryBudgetProfile.physicalRamHeapCeilingBytes(ramBytes, isLowRam),
            )
            val maxAllowedJvmBytes = (expectedEffectiveHeap * 55L) / 100L
            for (vramMb in listOf(64, 128, 256, 512, 1024)) {
                val profile = MemoryBudgetProfile.forDevice(
                    maxHeapBytes = largeHeapBytes,
                    totalDeviceRamBytes = ramBytes,
                    vramBudgetMb = vramMb,
                    isLowRamDevice = isLowRam,
                )
                val expectedEffVramMb = effectiveVramBudgetMb(
                    requestedMb = vramMb,
                    maxHeapBytes = largeHeapBytes,
                    totalMemBytes = ramBytes,
                    isLowRamDevice = isLowRam,
                ).toLong()
                val maxEffRiggedProportionBytes = ((expectedEffVramMb * 24L) / 256L).coerceIn(6L, 48L) * MIB

                assertTrue(
                    "$label ($vramMb MiB VRAM) total JVM cache (${profile.totalJvmHeapCacheBytes / MIB} MiB) " +
                        "must stay <= 55% of effective heap (${maxAllowedJvmBytes / MIB} MiB)",
                    profile.totalJvmHeapCacheBytes <= maxAllowedJvmBytes,
                )
                // All 15 JVM caches scale below legacy defaults.
                assertTrue("$label textureDecoded must scale down", profile.textureDecodedCacheBytes < TextureFetcher.DEFAULT_MAX_DECODED_CACHE_BYTES)
                assertTrue("$label textureMip must scale down", profile.textureMipCacheBytes < TextureFetcher.DEFAULT_MAX_MIP_CACHE_BYTES)
                assertTrue("$label textureStagedRaw must scale down", profile.textureStagedRawBytes < TextureFetcher.DEFAULT_MAX_STAGED_RAW_BYTES)
                assertTrue("$label meshRaw must scale down", profile.meshRawCacheBytes < MeshFetcher.DEFAULT_MAX_RAW_MESH_CACHE_BYTES)
                assertTrue("$label meshDecoded must scale down", profile.meshDecodedCacheBytes < MeshFetcher.DEFAULT_MAX_DECODED_MESH_CACHE_BYTES)
                assertTrue("$label meshDecodedEntries must scale down", profile.meshDecodedCacheEntries < MeshFetcher.DEFAULT_MAX_DECODED_MESH_ENTRIES)
                assertTrue("$label meshPhysics must scale down", profile.meshPhysicsCacheBytes < MeshFetcher.DEFAULT_MAX_PHYSICS_MESH_CACHE_BYTES)
                assertTrue("$label meshPhysicsEntries must scale down", profile.meshPhysicsCacheEntries < MeshFetcher.DEFAULT_MAX_PHYSICS_MESH_ENTRIES)
                assertTrue("$label material must scale down", profile.materialCacheBytes < MaterialFetcher.DEFAULT_MAX_MATERIAL_CACHE_BYTES)
                assertTrue("$label sculpt must scale down", profile.sculptCacheBytes < SculptFetcher.DEFAULT_MAX_SCULPT_CACHE_BYTES)
                assertTrue("$label anim must scale down", profile.animCacheBytes < AnimFetcher.DEFAULT_MAX_ANIM_CACHE_BYTES)
                assertTrue(
                    "$label legacyMaterialEntries must scale down",
                    profile.legacyMaterialCacheEntries < LegacyMaterialFetcher.DEFAULT_MAX_CACHE_ENTRIES,
                )
                assertTrue(
                    "$label backgroundPendingWrite must scale down",
                    profile.backgroundPendingWriteBytes < BackgroundAssetCacheEngine.MAX_PENDING_WRITE_BYTES,
                )
                assertTrue("$label soundRaw must scale down", profile.soundRawCacheBytes < SoundFetcher.DEFAULT_MAX_CACHE_BYTES)
                assertTrue(
                    "$label settingsAssetCacheBytes must scale down",
                    profile.settingsAssetCacheBytes < SettingsAssetFetcher.DEFAULT_MAX_SETTINGS_CACHE_BYTES,
                )
                assertTrue("$label soundPcm must scale down", profile.soundPcmCacheBytes < AndroidSoundBackend.DEFAULT_MAX_PCM_CACHE_BYTES)
                assertTrue("$label coilMemory must scale down", profile.coilMemoryCacheBytes < StreamingCacheController.DEFAULT_MEMORY_CACHE_BYTES)
                assertTrue("$label mapTileCache must scale down", profile.mapTileCacheBytes < MemoryBudgetProfile.DEFAULT_MAP_TILE_CACHE_BYTES)
                assertTrue(
                    "$label localTextureCacheBytes must stay <= constrained 4 MiB cap",
                    profile.localTextureCacheBytes <= LocalTextureRegistry.CONSTRAINED_MAX_TOTAL_BYTES,
                )
                assertTrue(
                    "$label localMeshCacheBytes must stay <= constrained 16 MiB cap",
                    profile.localMeshCacheBytes <= LocalMeshRegistry.CONSTRAINED_MAX_TOTAL_BYTES &&
                        profile.localMeshCacheBytes < LocalMeshRegistry.DEFAULT_MAX_TOTAL_BYTES,
                )
                assertTrue(
                    "$label sharedTexturePool must scale down",
                    profile.sharedTexturePoolBytes < SharedRenderResourcePool.DEFAULT_MAX_TEXTURE_POOL_BYTES,
                )
                assertTrue(
                    "$label sharedGeometryPool must scale down",
                    profile.sharedGeometryPoolBytes < SharedRenderResourcePool.DEFAULT_MAX_GEOMETRY_POOL_BYTES,
                )
                assertTrue(
                    "$label sharedRiggedGeometryPool must scale down",
                    profile.sharedRiggedGeometryPoolBytes < SharedRenderResourcePool.DEFAULT_MAX_RIGGED_GEOMETRY_POOL_BYTES,
                )
                assertTrue(
                    "$label sharedRiggedGeometryPool must stay <= sharedGeometryPool",
                    profile.sharedRiggedGeometryPoolBytes <= profile.sharedGeometryPoolBytes,
                )
                assertTrue(
                    "$label sharedRiggedGeometryPool (${profile.sharedRiggedGeometryPoolBytes / MIB} MiB) " +
                        "must not exceed effective VRAM proportion (${maxEffRiggedProportionBytes / MIB} MiB) at $vramMb MiB VRAM",
                    profile.sharedRiggedGeometryPoolBytes <= maxEffRiggedProportionBytes,
                )
                // Native staging pools scale down.
                assertTrue(
                    "$label textureStagingPool must scale down",
                    profile.textureStagingPoolBytes < SharedRenderResourcePool.DEFAULT_TEXTURE_STAGING_POOL_BYTES,
                )
                assertTrue(
                    "$label geometryScratchPool must scale down",
                    profile.geometryScratchPoolBytes < SharedRenderResourcePool.DEFAULT_GEOMETRY_SCRATCH_POOL_BYTES,
                )
                // GPU geometry caches and entry counts scale down.
                assertTrue("$label gpuPrimBytes must scale down", profile.gpuPrimCacheBytes < BoundedGpuGeometryCache.DEFAULT_MAX_PRIM_BYTES)
                assertTrue("$label gpuPrimEntries must scale down", profile.gpuPrimCacheEntries < BoundedGpuGeometryCache.DEFAULT_MAX_PRIM_ENTRIES)
                assertTrue(
                    "$label gpuFoliageBytes must scale down",
                    profile.gpuFoliageCacheBytes < BoundedGpuGeometryCache.DEFAULT_MAX_FOLIAGE_BYTES,
                )
                assertTrue(
                    "$label gpuFoliageEntries must scale down",
                    profile.gpuFoliageCacheEntries < BoundedGpuGeometryCache.DEFAULT_MAX_FOLIAGE_ENTRIES,
                )
                assertTrue("$label gpuMeshBytes must scale down", profile.gpuMeshCacheBytes < BoundedGpuGeometryCache.DEFAULT_MAX_MESH_BYTES)
                assertTrue("$label gpuMeshEntries must scale down", profile.gpuMeshCacheEntries < BoundedGpuGeometryCache.DEFAULT_MAX_MESH_ENTRIES)
                assertTrue(
                    "$label gpuRiggedMeshBytes must scale down",
                    profile.gpuRiggedMeshCacheBytes < BoundedGpuGeometryCache.DEFAULT_MAX_RIGGED_MESH_BYTES,
                )
                assertTrue(
                    "$label gpuRiggedMeshEntries must scale down",
                    profile.gpuRiggedMeshCacheEntries < BoundedGpuGeometryCache.DEFAULT_MAX_RIGGED_MESH_ENTRIES,
                )
                assertTrue("$label gpuSculptBytes must scale down", profile.gpuSculptCacheBytes < BoundedGpuGeometryCache.DEFAULT_MAX_SCULPT_BYTES)
                assertTrue(
                    "$label gpuSculptEntries must scale down",
                    profile.gpuSculptCacheEntries < BoundedGpuGeometryCache.DEFAULT_MAX_SCULPT_ENTRIES,
                )
                assertTrue(
                    "$label splitSpecularPackCacheBytes must scale down",
                    profile.splitSpecularPackCacheBytes < SplitSpecularPackCache.DEFAULT_MAX_BYTES,
                )
                assertTrue(
                    "$label splitSpecularPackCacheEntries must scale down",
                    profile.splitSpecularPackCacheEntries < SplitSpecularPackCache.DEFAULT_MAX_ENTRIES,
                )
                assertTrue(
                    "$label gpuSplitSpecularCacheBytes must scale down",
                    profile.gpuSplitSpecularCacheBytes < RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_SPECULAR_BYTES,
                )
                assertTrue(
                    "$label gpuSplitSpecularCacheEntries must scale down",
                    profile.gpuSplitSpecularCacheEntries < RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_SPECULAR_ENTRIES,
                )
                assertTrue(
                    "$label splitTransmissionThicknessPackCacheBytes must scale down",
                    profile.splitTransmissionThicknessPackCacheBytes < SplitTransmissionThicknessPackCache.DEFAULT_MAX_BYTES,
                )
                assertTrue(
                    "$label splitTransmissionThicknessPackCacheEntries must scale down",
                    profile.splitTransmissionThicknessPackCacheEntries < SplitTransmissionThicknessPackCache.DEFAULT_MAX_ENTRIES,
                )
                assertTrue(
                    "$label gpuSplitTransmissionThicknessCacheBytes must scale down",
                    profile.gpuSplitTransmissionThicknessCacheBytes <
                        RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_TRANSMISSION_THICKNESS_BYTES,
                )
                assertTrue(
                    "$label gpuSplitTransmissionThicknessCacheEntries must scale down",
                    profile.gpuSplitTransmissionThicknessCacheEntries <
                        RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_TRANSMISSION_THICKNESS_ENTRIES,
                )
                // Filament material pools scale down.
                assertTrue("$label maxUnlitMaterials must scale down", profile.maxUnlitMaterials < Materials.DEFAULT_MAX_UNLIT_INSTANCES)
                assertTrue("$label maxLitMaterials must scale down", profile.maxLitMaterials < Materials.DEFAULT_MAX_LIT_INSTANCES)
                assertTrue(
                    "$label maxLitMaskedMaterials must scale down",
                    profile.maxLitMaskedMaterials < Materials.DEFAULT_MAX_LIT_MASKED_INSTANCES,
                )
                assertTrue("$label maxLitBlendMaterials must scale down", profile.maxLitBlendMaterials < Materials.DEFAULT_MAX_LIT_BLEND_INSTANCES)
            }
        }
    }

    @Test
    fun `physicalRamHeapCeilingBytes enforces unknown-RAM and high-RAM boundary ceilings`() {
        assertEquals(
            "Unknown RAM with isLowRamDevice=true must cap at 192 MiB",
            192L * MIB,
            MemoryBudgetProfile.physicalRamHeapCeilingBytes(
                totalDeviceRamBytes = 0L,
                isLowRamDevice = true,
            ),
        )
        assertEquals(
            "Unknown RAM with isLowRamDevice=false must preserve HIGH_END_HEAP_THRESHOLD_BYTES",
            MemoryBudgetProfile.HIGH_END_HEAP_THRESHOLD_BYTES,
            MemoryBudgetProfile.physicalRamHeapCeilingBytes(
                totalDeviceRamBytes = 0L,
                isLowRamDevice = false,
            ),
        )
        assertEquals(
            "6 GiB physical RAM must use intermediate 448 MiB ceiling",
            MemoryBudgetProfile.MID_TIER_6GB_HEAP_CEILING_BYTES,
            MemoryBudgetProfile.physicalRamHeapCeilingBytes(
                totalDeviceRamBytes = 6L * GIB,
                isLowRamDevice = false,
            ),
        )
        assertEquals(
            "High-end RAM above 6 GiB must preserve 512 MiB ceiling",
            512L * MIB,
            MemoryBudgetProfile.physicalRamHeapCeilingBytes(
                totalDeviceRamBytes = 8L * GIB,
                isLowRamDevice = false,
            ),
        )
    }

    @Test
    fun `6 GiB physical RAM uses intermediate scaled JVM and GPU tier between 4 GiB and 8 GiB`() {
        val largeHeapBytes = 512L * MIB
        val profile4Gb = MemoryBudgetProfile.forDevice(
            maxHeapBytes = largeHeapBytes,
            totalDeviceRamBytes = 4L * GIB,
            vramBudgetMb = 512,
        )
        val profile6Gb = MemoryBudgetProfile.forDevice(
            maxHeapBytes = largeHeapBytes,
            totalDeviceRamBytes = 6L * GIB,
            vramBudgetMb = 512,
        )
        val profile8Gb = MemoryBudgetProfile.forDevice(
            maxHeapBytes = largeHeapBytes,
            totalDeviceRamBytes = 8L * GIB,
            vramBudgetMb = 512,
        )

        val maxAllowed6GbJvmBytes = (MemoryBudgetProfile.MID_TIER_6GB_HEAP_CEILING_BYTES * 55L) / 100L
        assertTrue(
            "6 GiB total JVM cache (${profile6Gb.totalJvmHeapCacheBytes / MIB} MiB) must stay <= 55% of 448 MiB (${maxAllowed6GbJvmBytes / MIB} MiB)",
            profile6Gb.totalJvmHeapCacheBytes <= maxAllowed6GbJvmBytes,
        )
        assertTrue(
            "6 GiB total JVM cache must sit strictly between 4 GiB and 8 GiB",
            profile4Gb.totalJvmHeapCacheBytes < profile6Gb.totalJvmHeapCacheBytes &&
                profile6Gb.totalJvmHeapCacheBytes < profile8Gb.totalJvmHeapCacheBytes,
        )
        assertTrue(
            "6 GiB GPU geometry cache must sit strictly between 4 GiB and 8 GiB",
            profile4Gb.totalGpuGeometryCacheBytes < profile6Gb.totalGpuGeometryCacheBytes &&
                profile6Gb.totalGpuGeometryCacheBytes < profile8Gb.totalGpuGeometryCacheBytes,
        )
        assertEquals(512L * MIB, profile6Gb.gpuTextureBudgetBytes)

        // Requesting 1024 MiB VRAM on 6 GiB must clamp to the 512 MiB intermediate cap.
        val profile6GbUltraReq = MemoryBudgetProfile.forDevice(
            maxHeapBytes = largeHeapBytes,
            totalDeviceRamBytes = 6L * GIB,
            vramBudgetMb = 1024,
        )
        assertEquals(512L * MIB, profile6GbUltraReq.gpuTextureBudgetBytes)
    }

    @Test
    fun `low-RAM flag scales down 512 MiB largeHeap even when totalDeviceRamBytes is unknown`() {
        val largeHeapBytes = 512L * MIB
        for (vramMb in listOf(64, 128, 256, 512, 1024)) {
            val profile = MemoryBudgetProfile.forDevice(
                maxHeapBytes = largeHeapBytes,
                totalDeviceRamBytes = 0L,
                vramBudgetMb = vramMb,
                isLowRamDevice = true,
            )
            val expectedEffVramMb = effectiveVramBudgetMb(
                requestedMb = vramMb,
                maxHeapBytes = largeHeapBytes,
                totalMemBytes = 0L,
                isLowRamDevice = true,
            ).toLong()
            assertTrue(
                "Unknown-RAM low-RAM device must scale textureDecoded below legacy default",
                profile.textureDecodedCacheBytes < TextureFetcher.DEFAULT_MAX_DECODED_CACHE_BYTES,
            )
            assertTrue(
                "Unknown-RAM low-RAM device must scale textureStagingPool below legacy default",
                profile.textureStagingPoolBytes < SharedRenderResourcePool.DEFAULT_TEXTURE_STAGING_POOL_BYTES,
            )
            assertTrue(
                "Unknown-RAM low-RAM device must scale gpuMeshCacheBytes below legacy default",
                profile.gpuMeshCacheBytes < BoundedGpuGeometryCache.DEFAULT_MAX_MESH_BYTES,
            )
            assertTrue(
                "Unknown-RAM low-RAM device must scale maxLitMaterials below legacy default",
                profile.maxLitMaterials < Materials.DEFAULT_MAX_LIT_INSTANCES,
            )
            assertEquals(
                "Unknown-RAM low-RAM device must align gpuTextureBudgetBytes with effectiveVramBudgetMb",
                expectedEffVramMb * MIB,
                profile.gpuTextureBudgetBytes,
            )
            assertTrue(
                "Unknown-RAM low-RAM device must cap gpuTextureBudgetBytes at 128 MiB via RenderMemoryBudget",
                profile.gpuTextureBudgetBytes <= 128L * MIB,
            )
        }
    }

    @Test
    fun `high-end sharedRiggedGeometryPoolBytes derives from effVramMb at 512 and 1024 MiB VRAM`() {
        val heapBytes = 512L * MIB
        for (vramMb in listOf(512, 1024)) {
            val profile = MemoryBudgetProfile.forDevice(
                maxHeapBytes = heapBytes,
                totalDeviceRamBytes = 0L,
                vramBudgetMb = vramMb,
                isLowRamDevice = false,
            )
            val expectedEffVramMb = effectiveVramBudgetMb(
                requestedMb = vramMb,
                maxHeapBytes = heapBytes,
                totalMemBytes = 0L,
                isLowRamDevice = false,
            ).toLong()
            val expectedRigged = minOf(
                profile.sharedGeometryPoolBytes,
                ((expectedEffVramMb * 24L) / 256L).coerceIn(6L, 48L) * MIB,
            )
            assertEquals(expectedRigged, profile.sharedRiggedGeometryPoolBytes)
            assertTrue(profile.sharedRiggedGeometryPoolBytes <= profile.sharedGeometryPoolBytes)
            assertTrue(
                "sharedRiggedGeometryPoolBytes must use effVramMb ($expectedEffVramMb) instead of unclamped $vramMb",
                profile.sharedRiggedGeometryPoolBytes < 48L * MIB,
            )
        }
    }

    @Test
    fun `SharedRenderResourcePool applyBudgetProfile resizes retained bytes and max slab bytes on constrained devices`() {
        val pool = SharedRenderResourcePool()
        try {
            val constrainedProfile = MemoryBudgetProfile.forDevice(
                maxHeapBytes = 192L * MIB,
                totalDeviceRamBytes = 2L * GIB,
                vramBudgetMb = 256,
            )
            pool.applyBudgetProfile(constrainedProfile)
            assertEquals(constrainedProfile.sharedTexturePoolBytes, pool.maxTexturePoolBytes)
            assertEquals(constrainedProfile.sharedGeometryPoolBytes, pool.maxGeometryPoolBytes)
            assertEquals(constrainedProfile.sharedRiggedGeometryPoolBytes, pool.maxRiggedGeometryPoolBytes)
            assertEquals(constrainedProfile.textureStagingPoolBytes, pool.textureStagingPool.maxTotalRetainedBytes)
            assertEquals(constrainedProfile.textureStagingSlabBytes, pool.textureStagingPool.maxRetainedSlabBytes)
            assertEquals(constrainedProfile.geometryScratchPoolBytes, pool.geometryScratchPool.maxTotalRetainedBytes)
            assertEquals(constrainedProfile.geometryScratchSlabBytes, pool.geometryScratchPool.maxRetainedSlabBytes)
            assertEquals(constrainedProfile.splitSpecularPackCacheBytes, pool.splitSpecularPackCache.maxBytes)
            assertEquals(constrainedProfile.splitSpecularPackCacheEntries, pool.splitSpecularPackCache.maxEntries)
            assertEquals(
                constrainedProfile.splitTransmissionThicknessPackCacheBytes,
                pool.splitTransmissionThicknessPackCache.maxBytes,
            )
            assertEquals(
                constrainedProfile.splitTransmissionThicknessPackCacheEntries,
                pool.splitTransmissionThicknessPackCache.maxEntries,
            )

            val constrainedTierProfile = MemoryBudgetProfile.forDevice(
                maxHeapBytes = 512L * MIB,
                totalDeviceRamBytes = 8L * GIB,
                vramBudgetMb = 256,
                deviceTier = DeviceTier.CONSTRAINED,
            )
            pool.applyBudgetProfile(constrainedTierProfile)
            assertEquals(1, pool.splitSpecularPackCache.maxConcurrentWorkers)
            assertEquals(1, pool.splitTransmissionThicknessPackCache.maxConcurrentWorkers)
            assertEquals(constrainedTierProfile.splitSpecularPackCacheBytes, pool.splitSpecularPackCache.maxBytes)
            assertEquals(constrainedTierProfile.splitSpecularPackCacheEntries, pool.splitSpecularPackCache.maxEntries)
            assertEquals(
                constrainedTierProfile.splitTransmissionThicknessPackCacheBytes,
                pool.splitTransmissionThicknessPackCache.maxBytes,
            )
            assertEquals(
                constrainedTierProfile.splitTransmissionThicknessPackCacheEntries,
                pool.splitTransmissionThicknessPackCache.maxEntries,
            )

            // Updating via DeviceMemoryProfile on a 4 GiB / 192 MiB heap device must never raise limits above MemoryBudgetProfile.
            val device4Gb192Heap = DeviceMemoryProfile(
                totalPhysicalRamBytes = 4L * GIB,
                isLowRamDevice = false,
                maxJavaHeapBytes = 192L * MIB,
            )
            for (vramMb in listOf(64, 128, 256, 512, 1024)) {
                val expected = MemoryBudgetProfile.forDevice(
                    maxHeapBytes = device4Gb192Heap.maxJavaHeapBytes,
                    totalDeviceRamBytes = device4Gb192Heap.totalPhysicalRamBytes,
                    vramBudgetMb = vramMb,
                    isLowRamDevice = device4Gb192Heap.isLowRamDevice,
                )
                pool.updateVramBudgetMb(vramMb, device4Gb192Heap)
                assertEquals(expected.sharedTexturePoolBytes, pool.maxTexturePoolBytes)
                assertEquals(expected.sharedGeometryPoolBytes, pool.maxGeometryPoolBytes)
                assertEquals(expected.sharedRiggedGeometryPoolBytes, pool.maxRiggedGeometryPoolBytes)
            }
        } finally {
            pool.shutdown()
        }
    }

    @Test
    fun `SharedRenderResourcePool updateVramBudgetMb scales texture, geometry, rigged, and staging pools together`() {
        val pool = SharedRenderResourcePool()
        try {
            // High-end 1024 MiB heap: changing VRAM budget scales all three heap pools together.
            pool.updateVramBudgetMb(vramBudgetMb = 128, maxHeapBytes = 1024L * MIB)
            val tex128 = pool.maxTexturePoolBytes
            val geom128 = pool.maxGeometryPoolBytes
            val rigged128 = pool.maxRiggedGeometryPoolBytes

            pool.updateVramBudgetMb(vramBudgetMb = 256, maxHeapBytes = 1024L * MIB)
            val tex256 = pool.maxTexturePoolBytes
            val geom256 = pool.maxGeometryPoolBytes
            val rigged256 = pool.maxRiggedGeometryPoolBytes

            pool.updateVramBudgetMb(vramBudgetMb = 512, maxHeapBytes = 1024L * MIB)
            val tex512 = pool.maxTexturePoolBytes
            val geom512 = pool.maxGeometryPoolBytes
            val rigged512 = pool.maxRiggedGeometryPoolBytes

            assertTrue("maxTexturePoolBytes must scale up with VRAM budget", tex128 < tex256 && tex256 < tex512)
            assertTrue("maxGeometryPoolBytes must scale up with VRAM budget", geom128 < geom256 && geom256 < geom512)
            assertTrue(
                "maxRiggedGeometryPoolBytes must scale up with VRAM budget",
                rigged128 < rigged256 && rigged256 < rigged512,
            )
            assertEquals(SharedRenderResourcePool.DEFAULT_MAX_RIGGED_GEOMETRY_POOL_BYTES, rigged256)

            // Constrained 192 MiB heap: lowers the 32 MiB geometry floor and scales staging pools.
            pool.updateVramBudgetMb(vramBudgetMb = 256, maxHeapBytes = 192L * MIB, totalDeviceRamBytes = 2L * GIB)
            assertTrue("Geometry pool floor must be below 32 MiB on 192 MiB heap", pool.maxGeometryPoolBytes < 32L * MIB)
            assertTrue("Rigged pool must scale down on 192 MiB heap", pool.maxRiggedGeometryPoolBytes < 12L * MIB)
            assertTrue(
                "textureStagingPool must scale below 12 MiB on 192 MiB heap",
                pool.textureStagingPool.maxTotalRetainedBytes < SharedRenderResourcePool.DEFAULT_TEXTURE_STAGING_POOL_BYTES,
            )
            assertTrue(
                "geometryScratchPool must scale below 8 MiB on 192 MiB heap",
                pool.geometryScratchPool.maxTotalRetainedBytes < SharedRenderResourcePool.DEFAULT_GEOMETRY_SCRATCH_POOL_BYTES,
            )
        } finally {
            pool.shutdown()
        }
    }

    @Test
    fun `StreamingCacheController configures Coil memoryCache maxSizeBytes from profile`() {
        val tempRoot = Files.createTempDirectory("linkpoint-coil-budget-test").toFile()
        val profile = MemoryBudgetProfile.forDevice(maxHeapBytes = 192L * MIB, vramBudgetMb = 256)
        val controller = StreamingCacheController(
            context = ContextWrapper(null),
            initialRootDir = tempRoot,
            initialStreamingLimitBytes = 16L * MIB,
            initialDownloadsLimitBytes = 12L * MIB,
            initialMemoryCacheBytes = profile.coilMemoryCacheBytes,
        )
        try {
            val loader = controller.buildImageLoaderForTesting(ContextWrapper(null))
            val memoryCache = loader.memoryCache
            assertNotNull("Coil ImageLoader must have an explicit MemoryCache configured", memoryCache)
            assertEquals(profile.coilMemoryCacheBytes, memoryCache!!.maxSize)
        } finally {
            controller.release()
            val _ = tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `192 MiB profile bounds BoundedGpuGeometryCache, GPU texture coordinator, and NativeBufferPool`() {
        val profile = MemoryBudgetProfile.forDevice(
            maxHeapBytes = 192L * MIB,
            totalDeviceRamBytes = 2L * GIB,
            vramBudgetMb = 256,
        )

        // 1. BoundedGpuGeometryCache enforces scaled byte & entry limits.
        val meshCache = BoundedGpuGeometryCache<Int, Long>(
            maxEntries = profile.gpuMeshCacheEntries,
            maxEstimatedBytes = profile.gpuMeshCacheBytes,
            estimateFaceBytes = { it },
        )
        val faceSize = 1L * MIB
        for (i in 0 until 20) {
            meshCache.put(i, listOf(faceSize))
        }
        assertTrue(
            "BoundedGpuGeometryCache bytes (${meshCache.totalEstimatedBytes}) must stay <= ${profile.gpuMeshCacheBytes}",
            meshCache.totalEstimatedBytes <= profile.gpuMeshCacheBytes,
        )
        assertTrue(
            "BoundedGpuGeometryCache entries (${meshCache.size}) must stay <= ${profile.gpuMeshCacheEntries}",
            meshCache.size <= profile.gpuMeshCacheEntries,
        )

        // 2. NativeBufferPool enforces scaled retained byte ceiling.
        val nativePool = NativeBufferPool(
            minSlabBytes = 4 * 1024,
            maxRetainedSlabBytes = 4 * 1024 * 1024,
            maxTotalRetainedBytes = profile.textureStagingPoolBytes,
        )
        val slabs = List(8) { nativePool.acquire(1024 * 1024) }
        for (slab in slabs) nativePool.release(slab)
        assertTrue(
            "NativeBufferPool retained bytes (${nativePool.pooledBytes}) must stay <= ${profile.textureStagingPoolBytes}",
            nativePool.pooledBytes <= profile.textureStagingPoolBytes,
        )

        // 3. SharedTextureCacheCoordinator (used by GpuTextures & GlesTextureCache) applies scaled initialBudgetBytes.
        val scope = liveIoTestScope()
        try {
            val dummyHttp = object : Http {
                override suspend fun get(
                    url: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = HttpResponse(404, ByteArray(0))

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = HttpResponse(404, ByteArray(0))
            }
            val fetcher = TextureFetcher(
                http = dummyHttp,
                scope = scope,
                capability = { null },
                maxDecodedCacheBytes = profile.textureDecodedCacheBytes,
                maxMipCacheBytes = profile.textureMipCacheBytes,
                maxStagedRawBytes = profile.textureStagedRawBytes,
            )
            val fakeBackend = object : TextureCacheBackend<String> {
                override fun isPreviewMip(texture: String): Boolean = false
                override fun targetMaxDimension(texture: String): Int = 512
                override fun supportsFormat(format: TexturePixelFormat): Boolean = true
                override fun estimateBytes(data: TextureData): Long = 1024L
                override fun upload(id: UUID, data: TextureData, entry: SharedTextureEntry?): String = id.toString()
                override fun createMediaTexture(width: Int, height: Int, backgroundColorArgb: Int): String = "media"
                override fun uploadMediaSubRect(texture: String, frame: MediaFrame) = Unit
                override fun destroyPromotedPreview(id: UUID, oldTexture: String, replacement: String) = Unit
                override fun destroyReplacedMedia(id: UUID, oldTexture: String, replacement: String) = Unit
                override fun destroyPrunedMedia(id: UUID, oldTexture: String) = Unit
                override fun destroyEvictedTexture(id: UUID, oldTexture: String) = Unit
                override fun destroyOnTeardown(texture: String) = Unit
            }
            val coordinator = SharedTextureCacheCoordinator(
                fetcher = fetcher,
                sharedPool = null,
                backend = fakeBackend,
                maxUploadsPerFrame = 4,
                initialBudgetBytes = profile.gpuTextureBudgetBytes,
            )
            assertEquals(profile.gpuTextureBudgetBytes, coordinator.budgetBytes)
            assertTrue(
                "192 MiB profile GPU texture budget must be well below 256 MiB",
                coordinator.budgetBytes <= 76L * MIB,
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `deviceTier CONSTRAINED scales down caches above 4 GiB RAM while STANDARD preserves legacy defaults`() {
        val constrained = MemoryBudgetProfile.forDevice(
            maxHeapBytes = 512L * MIB,
            totalDeviceRamBytes = 8L * GIB,
            vramBudgetMb = 256,
            deviceTier = DeviceTier.CONSTRAINED,
        )
        val standard6Gb = MemoryBudgetProfile.forDevice(
            maxHeapBytes = 512L * MIB,
            totalDeviceRamBytes = 6L * GIB,
            vramBudgetMb = 256,
            deviceTier = DeviceTier.STANDARD,
        )
        val constrained6Gb = MemoryBudgetProfile.forDevice(
            maxHeapBytes = 512L * MIB,
            totalDeviceRamBytes = 6L * GIB,
            vramBudgetMb = 256,
            deviceTier = DeviceTier.CONSTRAINED,
        )
        val standard = MemoryBudgetProfile.forDevice(
            maxHeapBytes = 512L * MIB,
            totalDeviceRamBytes = 8L * GIB,
            vramBudgetMb = 256,
            deviceTier = DeviceTier.STANDARD,
        )
        val highEnd = MemoryBudgetProfile.forDevice(
            maxHeapBytes = 512L * MIB,
            totalDeviceRamBytes = 8L * GIB,
            vramBudgetMb = 256,
            deviceTier = DeviceTier.HIGH_END,
        )

        assertEquals(DeviceTier.CONSTRAINED, constrained.deviceTier)
        assertEquals(DeviceTier.STANDARD, standard.deviceTier)
        assertEquals(DeviceTier.HIGH_END, highEnd.deviceTier)
        assertTrue(
            "CONSTRAINED 6 GiB must scale strictly below STANDARD 6 GiB",
            constrained6Gb.totalJvmHeapCacheBytes < standard6Gb.totalJvmHeapCacheBytes &&
                constrained6Gb.totalGpuGeometryCacheBytes < standard6Gb.totalGpuGeometryCacheBytes,
        )

        // STANDARD and HIGH_END preserve exact 76 MiB GPU geometry ceiling and legacy defaults.
        assertEquals(76L * MIB, standard.totalGpuGeometryCacheBytes)
        assertEquals(76L * MIB, highEnd.totalGpuGeometryCacheBytes)
        assertEquals(BoundedGpuGeometryCache.DEFAULT_MAX_PRIM_BYTES, standard.gpuPrimCacheBytes)
        assertEquals(BoundedGpuGeometryCache.DEFAULT_MAX_FOLIAGE_BYTES, standard.gpuFoliageCacheBytes)
        assertEquals(BoundedGpuGeometryCache.DEFAULT_MAX_MESH_BYTES, standard.gpuMeshCacheBytes)
        assertEquals(BoundedGpuGeometryCache.DEFAULT_MAX_RIGGED_MESH_BYTES, standard.gpuRiggedMeshCacheBytes)
        assertEquals(BoundedGpuGeometryCache.DEFAULT_MAX_SCULPT_BYTES, standard.gpuSculptCacheBytes)
        assertEquals(SharedRenderResourcePool.DEFAULT_TEXTURE_STAGING_POOL_BYTES, standard.textureStagingPoolBytes)
        assertEquals(SharedRenderResourcePool.DEFAULT_GEOMETRY_SCRATCH_POOL_BYTES, standard.geometryScratchPoolBytes)
        assertEquals(MeshFetcher.DEFAULT_MAX_DECODED_MESH_CACHE_BYTES, standard.meshDecodedCacheBytes)

        // CONSTRAINED on 6 GiB RAM scales down GPU geometry caches below 76 MiB, native staging pools, and JVM caches.
        assertTrue(
            "CONSTRAINED 6 GiB profile must reduce totalGpuGeometryCacheBytes below 76 MiB (was ${constrained.totalGpuGeometryCacheBytes / MIB} MiB)",
            constrained.totalGpuGeometryCacheBytes < 76L * MIB,
        )
        assertTrue(constrained.gpuPrimCacheBytes < BoundedGpuGeometryCache.DEFAULT_MAX_PRIM_BYTES)
        assertTrue(constrained.gpuFoliageCacheBytes < BoundedGpuGeometryCache.DEFAULT_MAX_FOLIAGE_BYTES)
        assertTrue(constrained.gpuMeshCacheBytes < BoundedGpuGeometryCache.DEFAULT_MAX_MESH_BYTES)
        assertTrue(constrained.gpuRiggedMeshCacheBytes < BoundedGpuGeometryCache.DEFAULT_MAX_RIGGED_MESH_BYTES)
        assertTrue(constrained.gpuSculptCacheBytes < BoundedGpuGeometryCache.DEFAULT_MAX_SCULPT_BYTES)
        assertTrue(constrained.gpuPrimCacheEntries < BoundedGpuGeometryCache.DEFAULT_MAX_PRIM_ENTRIES)
        assertTrue(constrained.gpuFoliageCacheEntries < BoundedGpuGeometryCache.DEFAULT_MAX_FOLIAGE_ENTRIES)
        assertTrue(constrained.gpuMeshCacheEntries < BoundedGpuGeometryCache.DEFAULT_MAX_MESH_ENTRIES)
        assertTrue(constrained.gpuRiggedMeshCacheEntries < BoundedGpuGeometryCache.DEFAULT_MAX_RIGGED_MESH_ENTRIES)
        assertTrue(constrained.gpuSculptCacheEntries < BoundedGpuGeometryCache.DEFAULT_MAX_SCULPT_ENTRIES)
        assertTrue(constrained.textureStagingPoolBytes < SharedRenderResourcePool.DEFAULT_TEXTURE_STAGING_POOL_BYTES)
        assertTrue(constrained.geometryScratchPoolBytes < SharedRenderResourcePool.DEFAULT_GEOMETRY_SCRATCH_POOL_BYTES)
        assertTrue(constrained.meshDecodedCacheBytes < MeshFetcher.DEFAULT_MAX_DECODED_MESH_CACHE_BYTES)
        assertTrue(constrained.meshDecodedCacheEntries < MeshFetcher.DEFAULT_MAX_DECODED_MESH_ENTRIES)
        assertTrue(constrained.animCacheBytes < AnimFetcher.DEFAULT_MAX_ANIM_CACHE_BYTES)
        assertTrue(constrained.legacyMaterialCacheEntries < LegacyMaterialFetcher.DEFAULT_MAX_CACHE_ENTRIES)
        assertTrue(constrained.soundRawCacheBytes < SoundFetcher.DEFAULT_MAX_CACHE_BYTES)
        assertTrue(constrained.localTextureCacheBytes <= LocalTextureRegistry.CONSTRAINED_MAX_TOTAL_BYTES)
        assertTrue(constrained.localMeshCacheBytes <= LocalMeshRegistry.CONSTRAINED_MAX_TOTAL_BYTES)
        assertTrue(constrained.splitSpecularPackCacheBytes < SplitSpecularPackCache.DEFAULT_MAX_BYTES)
        assertTrue(constrained.splitSpecularPackCacheEntries < SplitSpecularPackCache.DEFAULT_MAX_ENTRIES)
        assertTrue(constrained.gpuSplitSpecularCacheBytes < RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_SPECULAR_BYTES)
        assertTrue(constrained.gpuSplitSpecularCacheEntries < RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_SPECULAR_ENTRIES)
        assertTrue(
            constrained.splitTransmissionThicknessPackCacheBytes < SplitTransmissionThicknessPackCache.DEFAULT_MAX_BYTES,
        )
        assertTrue(
            constrained.splitTransmissionThicknessPackCacheEntries < SplitTransmissionThicknessPackCache.DEFAULT_MAX_ENTRIES,
        )
        assertTrue(
            constrained.gpuSplitTransmissionThicknessCacheBytes <
                RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_TRANSMISSION_THICKNESS_BYTES,
        )
        assertTrue(
            constrained.gpuSplitTransmissionThicknessCacheEntries <
                RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_TRANSMISSION_THICKNESS_ENTRIES,
        )
        assertEquals(SplitSpecularPackCache.DEFAULT_MAX_BYTES, standard.splitSpecularPackCacheBytes)
        assertEquals(SplitSpecularPackCache.DEFAULT_MAX_ENTRIES, standard.splitSpecularPackCacheEntries)
        assertEquals(RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_SPECULAR_BYTES, standard.gpuSplitSpecularCacheBytes)
        assertEquals(RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_SPECULAR_ENTRIES, standard.gpuSplitSpecularCacheEntries)
        assertEquals(
            SplitTransmissionThicknessPackCache.DEFAULT_MAX_BYTES,
            standard.splitTransmissionThicknessPackCacheBytes,
        )
        assertEquals(
            SplitTransmissionThicknessPackCache.DEFAULT_MAX_ENTRIES,
            standard.splitTransmissionThicknessPackCacheEntries,
        )
        assertEquals(
            RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_TRANSMISSION_THICKNESS_BYTES,
            standard.gpuSplitTransmissionThicknessCacheBytes,
        )
        assertEquals(
            RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_TRANSMISSION_THICKNESS_ENTRIES,
            standard.gpuSplitTransmissionThicknessCacheEntries,
        )
        assertTrue(constrained.mapTileCacheBytes < MemoryBudgetProfile.DEFAULT_MAP_TILE_CACHE_BYTES)
        assertEquals(MemoryBudgetProfile.DEFAULT_MAP_TILE_CACHE_BYTES, standard.mapTileCacheBytes)
        assertEquals(MemoryBudgetProfile.DEFAULT_MAP_TILE_CACHE_BYTES, highEnd.mapTileCacheBytes)
        assertEquals(LocalTextureRegistry.DEFAULT_MAX_TOTAL_BYTES, standard.localTextureCacheBytes)
        assertEquals(LocalTextureRegistry.DEFAULT_MAX_TOTAL_BYTES, highEnd.localTextureCacheBytes)
        assertEquals(LocalMeshRegistry.DEFAULT_MAX_TOTAL_BYTES, standard.localMeshCacheBytes)
        assertEquals(LocalMeshRegistry.DEFAULT_MAX_TOTAL_BYTES, highEnd.localMeshCacheBytes)
    }

    @Test
    fun `deviceTier CONSTRAINED caps high VRAM requests on 6 GiB and 8 GiB RAM while preserving STANDARD and HIGH_END`() {
        val largeHeapBytes = 512L * MIB
        val maxConstrainedGpuTextureBytes = RenderMemoryBudget.CONSTRAINED_TIER_VRAM_CEILING_MB.toLong() * MIB

        for (ramBytes in listOf(6L * GIB, 8L * GIB)) {
            for (requestedMb in listOf(512, 768, 1024)) {
                val constrained = MemoryBudgetProfile.forDevice(
                    maxHeapBytes = largeHeapBytes,
                    totalDeviceRamBytes = ramBytes,
                    vramBudgetMb = requestedMb,
                    deviceTier = DeviceTier.CONSTRAINED,
                )
                assertEquals(maxConstrainedGpuTextureBytes, constrained.gpuTextureBudgetBytes)
                assertEquals(constrained.effectiveVramBudgetMb.toLong() * MIB, constrained.gpuTextureBudgetBytes)
            }

            // Minimum 64 MiB request on CONSTRAINED must apply 1:1 with effectiveVramBudgetMb.
            val constrainedMin = MemoryBudgetProfile.forDevice(
                maxHeapBytes = largeHeapBytes,
                totalDeviceRamBytes = ramBytes,
                vramBudgetMb = 64,
                deviceTier = DeviceTier.CONSTRAINED,
            )
            assertEquals(64L * MIB, constrainedMin.gpuTextureBudgetBytes)
            assertEquals(constrainedMin.effectiveVramBudgetMb.toLong() * MIB, constrainedMin.gpuTextureBudgetBytes)
        }

        val standard6Gb = MemoryBudgetProfile.forDevice(
            maxHeapBytes = largeHeapBytes,
            totalDeviceRamBytes = 6L * GIB,
            vramBudgetMb = 1024,
            deviceTier = DeviceTier.STANDARD,
        )
        val standard8Gb = MemoryBudgetProfile.forDevice(
            maxHeapBytes = largeHeapBytes,
            totalDeviceRamBytes = 8L * GIB,
            vramBudgetMb = 1024,
            deviceTier = DeviceTier.STANDARD,
        )
        val highEnd8Gb = MemoryBudgetProfile.forDevice(
            maxHeapBytes = largeHeapBytes,
            totalDeviceRamBytes = 8L * GIB,
            vramBudgetMb = 1024,
            deviceTier = DeviceTier.HIGH_END,
        )
        assertEquals(512L * MIB, standard6Gb.gpuTextureBudgetBytes)
        assertEquals(1024L * MIB, standard8Gb.gpuTextureBudgetBytes)
        assertEquals(1024L * MIB, highEnd8Gb.gpuTextureBudgetBytes)
    }

    @Test
    fun `mapTileCacheBytes is included in totalJvmHeapCacheBytes and keeps constrained heaps at or below 55 percent`() {
        val constrainedLowRam = MemoryBudgetProfile.forDevice(
            maxHeapBytes = 512L * MIB,
            totalDeviceRamBytes = 2L * GIB,
            vramBudgetMb = 256,
            isLowRamDevice = true,
            deviceTier = DeviceTier.CONSTRAINED,
        )
        val expectedSum = constrainedLowRam.textureDecodedCacheBytes +
            constrainedLowRam.textureMipCacheBytes +
            constrainedLowRam.textureStagedRawBytes +
            constrainedLowRam.meshRawCacheBytes +
            constrainedLowRam.meshDecodedCacheBytes +
            constrainedLowRam.meshPhysicsCacheBytes +
            constrainedLowRam.materialCacheBytes +
            constrainedLowRam.sculptCacheBytes +
            constrainedLowRam.animCacheBytes +
            constrainedLowRam.legacyMaterialCacheBytes +
            constrainedLowRam.backgroundPendingWriteBytes +
            constrainedLowRam.soundRawCacheBytes +
            constrainedLowRam.settingsAssetCacheBytes +
            constrainedLowRam.soundPcmCacheBytes +
            constrainedLowRam.coilMemoryCacheBytes +
            constrainedLowRam.mapTileCacheBytes +
            constrainedLowRam.localTextureCacheBytes +
            constrainedLowRam.localMeshCacheBytes +
            constrainedLowRam.sharedTexturePoolBytes +
            constrainedLowRam.sharedGeometryPoolBytes +
            constrainedLowRam.splitSpecularPackCacheBytes +
            constrainedLowRam.splitTransmissionThicknessPackCacheBytes +
            constrainedLowRam.ormRepackPackCacheBytes +
            constrainedLowRam.splitClearcoatPackCacheBytes +
            constrainedLowRam.splitSheenPackCacheBytes +
            constrainedLowRam.clearcoatIridescencePackCacheBytes +
            constrainedLowRam.diffuseTransmissionPackCacheBytes
        assertEquals(expectedSum, constrainedLowRam.totalJvmHeapCacheBytes)
        assertTrue(
            "2 GiB low-RAM mapTileCacheBytes (${constrainedLowRam.mapTileCacheBytes / MIB} MiB) must scale below 16 MiB",
            constrainedLowRam.mapTileCacheBytes in (512L * 1024L) until MemoryBudgetProfile.DEFAULT_MAP_TILE_CACHE_BYTES,
        )
        assertTrue(
            "2 GiB low-RAM localMeshCacheBytes (${constrainedLowRam.localMeshCacheBytes / MIB} MiB) must stay <= constrained 16 MiB cap",
            constrainedLowRam.localMeshCacheBytes in (512L * 1024L)..LocalMeshRegistry.CONSTRAINED_MAX_TOTAL_BYTES,
        )
        val effectiveHeap = MemoryBudgetProfile.physicalRamHeapCeilingBytes(2L * GIB, isLowRamDevice = true)
        assertTrue(
            "Total JVM heap cache including mapTileCacheBytes and localMeshCacheBytes must remain <= 55% of effective heap",
            constrainedLowRam.totalJvmHeapCacheBytes <= (effectiveHeap * 55L) / 100L,
        )
    }

    @Test
    fun `localMeshCacheBytes scales across 128 to 448 MiB effective heaps and stays at or below 55 percent`() {
        val cases = listOf(
            Triple(128L * MIB, 2L * GIB, true),
            Triple(192L * MIB, 2L * GIB, false),
            Triple(256L * MIB, 3L * GIB, false),
            Triple(384L * MIB, 4L * GIB, false),
            Triple(448L * MIB, 6L * GIB, false),
        )
        var previousLocalMeshBytes = 0L
        for ((expectedEffectiveHeap, ramBytes, isLowRam) in cases) {
            val profile = MemoryBudgetProfile.forDevice(
                maxHeapBytes = 512L * MIB,
                totalDeviceRamBytes = ramBytes,
                vramBudgetMb = 256,
                isLowRamDevice = isLowRam,
            )
            val maxAllowed = (expectedEffectiveHeap * 55L) / 100L
            assertTrue(
                "Total JVM heap cache (${profile.totalJvmHeapCacheBytes}) must be <= 55% ($maxAllowed) for effective heap $expectedEffectiveHeap",
                profile.totalJvmHeapCacheBytes <= maxAllowed,
            )
            assertTrue(
                "localMeshCacheBytes (${profile.localMeshCacheBytes}) must stay <= 16 MiB on effective heap $expectedEffectiveHeap",
                profile.localMeshCacheBytes <= LocalMeshRegistry.CONSTRAINED_MAX_TOTAL_BYTES,
            )
            assertTrue(
                "localMeshCacheBytes must scale monotonically across effective heaps",
                profile.localMeshCacheBytes > previousLocalMeshBytes,
            )
            previousLocalMeshBytes = profile.localMeshCacheBytes
        }
    }

    @Test
    fun `settingsAssetCacheBytes scales across all four constrained device classes within 55 percent heap ceiling`() {
        val constrainedClasses = listOf(
            ConstrainedDeviceCase(2L * GIB, isLowRam = true, label = "2 GiB low-RAM", expectedEffectiveHeap = 128L * MIB),
            ConstrainedDeviceCase(2L * GIB, isLowRam = false, label = "2 GiB standard", expectedEffectiveHeap = 192L * MIB),
            ConstrainedDeviceCase(3L * GIB, isLowRam = false, label = "3 GiB", expectedEffectiveHeap = 256L * MIB),
            ConstrainedDeviceCase(4L * GIB, isLowRam = false, label = "4 GiB", expectedEffectiveHeap = 384L * MIB),
        )
        var previousSettingsBytes = 0L
        for ((ramBytes, isLowRam, label, expectedEffectiveHeap) in constrainedClasses) {
            val profile = MemoryBudgetProfile.forDevice(
                maxHeapBytes = 512L * MIB,
                totalDeviceRamBytes = ramBytes,
                vramBudgetMb = 256,
                isLowRamDevice = isLowRam,
                deviceTier = DeviceTier.CONSTRAINED,
            )
            val maxAllowed = (expectedEffectiveHeap * 55L) / 100L
            assertTrue(
                "$label settingsAssetCacheBytes (${profile.settingsAssetCacheBytes}) must be in [512 KiB, 2 MiB)",
                profile.settingsAssetCacheBytes in (512L * 1024L) until SettingsAssetFetcher.DEFAULT_MAX_SETTINGS_CACHE_BYTES,
            )
            assertTrue(
                "$label settingsAssetCacheBytes must scale monotonically across constrained device classes",
                profile.settingsAssetCacheBytes > previousSettingsBytes,
            )
            assertTrue(
                "$label totalJvmHeapCacheBytes (${profile.totalJvmHeapCacheBytes}) must stay <= 55% ($maxAllowed) of $expectedEffectiveHeap",
                profile.totalJvmHeapCacheBytes <= maxAllowed,
            )
            previousSettingsBytes = profile.settingsAssetCacheBytes
        }
    }

    @Test
    fun `totalJvmHeapCacheBytes includes ormRepackPackCacheBytes across all tiers and constrained heapShare weights total 100 percent`() {
        assertEquals(
            "Constrained heapShare weights across all JVM heap caches must total exactly 100%",
            100L,
            MemoryBudgetProfile.CONSTRAINED_HEAP_SHARE_WEIGHT_PERCENTS.values.sum(),
        )
        for (tier in DeviceTier.entries) {
            val profile = MemoryBudgetProfile.forDevice(
                maxHeapBytes = 512L * MIB,
                totalDeviceRamBytes = if (tier == DeviceTier.CONSTRAINED) 4L * GIB else 8L * GIB,
                vramBudgetMb = 256,
                deviceTier = tier,
            )
            assertEquals(
                "Constrained weight keys must match jvmHeapCacheBreakdownBytes keys for $tier",
                profile.jvmHeapCacheBreakdownBytes.keys,
                MemoryBudgetProfile.CONSTRAINED_HEAP_SHARE_WEIGHT_PERCENTS.keys,
            )
            assertTrue("ormRepackPackCacheBytes must be positive for $tier", profile.ormRepackPackCacheBytes > 0L)
            assertEquals(
                "jvmHeapCacheBreakdownBytes must include ormRepackPackCacheBytes for $tier",
                profile.ormRepackPackCacheBytes,
                profile.jvmHeapCacheBreakdownBytes["ormRepackPackCacheBytes"],
            )
            val withoutOrm = profile.totalJvmHeapCacheBytes - profile.ormRepackPackCacheBytes
            assertEquals(
                "totalJvmHeapCacheBytes must include ormRepackPackCacheBytes for $tier",
                withoutOrm + profile.ormRepackPackCacheBytes,
                profile.totalJvmHeapCacheBytes,
            )
            assertEquals(
                "totalJvmHeapCacheBytes must equal sum of breakdown values for $tier",
                profile.jvmHeapCacheBreakdownBytes.values.sum(),
                profile.totalJvmHeapCacheBytes,
            )
        }
    }

    @Test
    fun `clearcoatIridescence and diffuseTransmission caches are accounted in all 27 weights and scale monotonically within 55 percent`() {
        assertEquals(27, MemoryBudgetProfile.CONSTRAINED_HEAP_SHARE_WEIGHT_PERCENTS.size)
        assertEquals(100L, MemoryBudgetProfile.CONSTRAINED_HEAP_SHARE_WEIGHT_PERCENTS.values.sum())

        val tiers = listOf(
            Triple(128L * MIB, 2L * GIB, true),
            Triple(192L * MIB, 2L * GIB, false),
            Triple(256L * MIB, 3L * GIB, false),
            Triple(384L * MIB, 4L * GIB, false),
            Triple(448L * MIB, 6L * GIB, false),
        )
        var prevClearcoatIridBytes = 0L
        var prevDiffuseTransBytes = 0L
        for ((expectedEffectiveHeap, ramBytes, isLowRam) in tiers) {
            val profile = MemoryBudgetProfile.forDevice(
                maxHeapBytes = 512L * MIB,
                totalDeviceRamBytes = ramBytes,
                vramBudgetMb = 256,
                isLowRamDevice = isLowRam,
                deviceTier = if (ramBytes <= 4L * GIB) DeviceTier.CONSTRAINED else DeviceTier.STANDARD,
            )
            val breakdown = profile.jvmHeapCacheBreakdownBytes
            assertEquals(27, breakdown.size)
            assertEquals(MemoryBudgetProfile.CONSTRAINED_HEAP_SHARE_WEIGHT_PERCENTS.keys, breakdown.keys)

            assertTrue(profile.clearcoatIridescencePackCacheBytes >= 512L * 1024L)
            assertTrue(profile.diffuseTransmissionPackCacheBytes >= 512L * 1024L)
            assertTrue(profile.gpuClearcoatIridescenceCacheBytes >= MemoryBudgetProfile.MIN_GPU_AUXILIARY_PBR_CACHE_BYTES)
            assertTrue(profile.gpuDiffuseTransmissionCacheBytes >= MemoryBudgetProfile.MIN_GPU_AUXILIARY_PBR_CACHE_BYTES)
            assertEquals(
                profile.clearcoatIridescencePackCacheBytes,
                breakdown["clearcoatIridescencePackCacheBytes"],
            )
            assertEquals(
                profile.diffuseTransmissionPackCacheBytes,
                breakdown["diffuseTransmissionPackCacheBytes"],
            )
            assertEquals(breakdown.values.sum(), profile.totalJvmHeapCacheBytes)

            assertTrue(
                "clearcoatIridescencePackCacheBytes must scale monotonically across tiers",
                profile.clearcoatIridescencePackCacheBytes > prevClearcoatIridBytes,
            )
            assertTrue(
                "diffuseTransmissionPackCacheBytes must scale monotonically across tiers",
                profile.diffuseTransmissionPackCacheBytes > prevDiffuseTransBytes,
            )
            val maxAllowed = (expectedEffectiveHeap * 55L) / 100L
            assertTrue(
                "totalJvmHeapCacheBytes (${profile.totalJvmHeapCacheBytes}) must stay <= 55% ($maxAllowed) of $expectedEffectiveHeap",
                profile.totalJvmHeapCacheBytes <= maxAllowed,
            )
            prevClearcoatIridBytes = profile.clearcoatIridescencePackCacheBytes
            prevDiffuseTransBytes = profile.diffuseTransmissionPackCacheBytes
        }
    }

    @Test
    fun `auxiliary PBR GPU budgets scale with effective VRAM and enforce 25 percent aggregate ceiling with 512 KiB floor`() {
        data class DeviceSpec(
            val label: String,
            val ramBytes: Long,
            val isLowRam: Boolean,
            val tier: DeviceTier,
        )

        val devices = listOf(
            DeviceSpec("2 GiB low-RAM", 2L * GIB, true, DeviceTier.CONSTRAINED),
            DeviceSpec("2 GiB", 2L * GIB, false, DeviceTier.CONSTRAINED),
            DeviceSpec("3 GiB", 3L * GIB, false, DeviceTier.CONSTRAINED),
            DeviceSpec("4 GiB", 4L * GIB, false, DeviceTier.CONSTRAINED),
            DeviceSpec("6 GiB", 6L * GIB, false, DeviceTier.STANDARD),
            DeviceSpec("8 GiB", 8L * GIB, false, DeviceTier.HIGH_END),
        )

        for (device in devices) {
            val profile256 = MemoryBudgetProfile.forDevice(
                maxHeapBytes = 512L * MIB,
                totalDeviceRamBytes = device.ramBytes,
                vramBudgetMb = 256,
                isLowRamDevice = device.isLowRam,
                deviceTier = device.tier,
            )
            val profile64 = MemoryBudgetProfile.forDevice(
                maxHeapBytes = 512L * MIB,
                totalDeviceRamBytes = device.ramBytes,
                vramBudgetMb = 64,
                isLowRamDevice = device.isLowRam,
                deviceTier = device.tier,
            )

            for (profile in listOf(profile256, profile64)) {
                val expectedSum = profile.gpuSplitSpecularCacheBytes +
                    profile.gpuSplitTransmissionThicknessCacheBytes +
                    profile.gpuOrmRepackCacheBytes +
                    profile.gpuSplitClearcoatCacheBytes +
                    profile.gpuSplitSheenCacheBytes +
                    profile.gpuClearcoatIridescenceCacheBytes +
                    profile.gpuDiffuseTransmissionCacheBytes
                assertEquals(
                    "${device.label} totalGpuAuxiliaryPbrCacheBytes must equal sum of all 7 auxiliary PBR GPU caches",
                    expectedSum,
                    profile.totalGpuAuxiliaryPbrCacheBytes,
                )

                val allBytes = listOf(
                    profile.gpuSplitSpecularCacheBytes,
                    profile.gpuSplitTransmissionThicknessCacheBytes,
                    profile.gpuOrmRepackCacheBytes,
                    profile.gpuSplitClearcoatCacheBytes,
                    profile.gpuSplitSheenCacheBytes,
                    profile.gpuClearcoatIridescenceCacheBytes,
                    profile.gpuDiffuseTransmissionCacheBytes,
                )
                val allEntries = listOf(
                    profile.gpuSplitSpecularCacheEntries,
                    profile.gpuSplitTransmissionThicknessCacheEntries,
                    profile.gpuOrmRepackCacheEntries,
                    profile.gpuSplitClearcoatCacheEntries,
                    profile.gpuSplitSheenCacheEntries,
                    profile.gpuClearcoatIridescenceCacheEntries,
                    profile.gpuDiffuseTransmissionCacheEntries,
                )
                assertTrue(
                    "${device.label} every auxiliary PBR GPU cache must retain >= 512 KiB floor",
                    allBytes.all { it >= MemoryBudgetProfile.MIN_GPU_AUXILIARY_PBR_CACHE_BYTES },
                )
                assertTrue(
                    "${device.label} every auxiliary PBR GPU cache must retain >= 2 entries floor",
                    allEntries.all { it >= MemoryBudgetProfile.MIN_GPU_AUXILIARY_PBR_CACHE_ENTRIES },
                )
            }

            assertTrue(
                "${device.label} lowering vramBudgetMb from 256 to 64 MiB must reduce totalGpuAuxiliaryPbrCacheBytes " +
                    "(${profile64.totalGpuAuxiliaryPbrCacheBytes} vs ${profile256.totalGpuAuxiliaryPbrCacheBytes})",
                profile64.totalGpuAuxiliaryPbrCacheBytes < profile256.totalGpuAuxiliaryPbrCacheBytes,
            )

            // Low-VRAM (64 MiB) must always stay <= 25% of gpuTextureBudgetBytes across all device classes.
            assertTrue(
                "${device.label} at 64 MiB VRAM must keep totalGpuAuxiliaryPbrCacheBytes " +
                    "(${profile64.totalGpuAuxiliaryPbrCacheBytes}) <= 25% of gpuTextureBudgetBytes (${profile64.gpuTextureBudgetBytes / 4L})",
                profile64.totalGpuAuxiliaryPbrCacheBytes <= (profile64.gpuTextureBudgetBytes * 25L) / 100L,
            )

            // Constrained and mid-tier profiles must also stay <= 25% of gpuTextureBudgetBytes at 256 MiB VRAM.
            if (device.tier == DeviceTier.CONSTRAINED || device.ramBytes <= 6L * GIB) {
                assertTrue(
                    "${device.label} at 256 MiB VRAM must keep totalGpuAuxiliaryPbrCacheBytes " +
                        "(${profile256.totalGpuAuxiliaryPbrCacheBytes}) <= 25% of gpuTextureBudgetBytes (${profile256.gpuTextureBudgetBytes / 4L})",
                    profile256.totalGpuAuxiliaryPbrCacheBytes <= (profile256.gpuTextureBudgetBytes * 25L) / 100L,
                )
            } else {
                // High-end 8 GiB at >= 256 MiB VRAM preserves exact 72 MiB legacy default total.
                assertEquals(72L * MIB, profile256.totalGpuAuxiliaryPbrCacheBytes)
            }
        }
    }

    @Test
    fun `gpuTextureBudgetBytes equals effectiveVramBudgetMb in bytes across all device tiers RAM classes heaps and slider values`() {
        val ramClasses = listOf(0L, 2L * GIB, 3L * GIB, 4L * GIB, 6L * GIB, 8L * GIB)
        val heapSizes = listOf(128L * MIB, 192L * MIB, 256L * MIB, 512L * MIB, 1024L * MIB)
        val sliderValues = listOf(64, 96, 128, 192, 256, 384, 512, 768, 1024)

        for (tier in DeviceTier.entries) {
            for (ramBytes in ramClasses) {
                for (isLowRam in listOf(false, true)) {
                    for (heapBytes in heapSizes) {
                        for (requestedMb in sliderValues) {
                            val profile = MemoryBudgetProfile.forDevice(
                                maxHeapBytes = heapBytes,
                                totalDeviceRamBytes = ramBytes,
                                vramBudgetMb = requestedMb,
                                isLowRamDevice = isLowRam,
                                deviceTier = tier,
                            )
                            val expectedBytes = profile.effectiveVramBudgetMb.toLong() * MIB
                            assertEquals(
                                "gpuTextureBudgetBytes must equal effectiveVramBudgetMb * MIB for " +
                                    "tier=$tier ram=${ramBytes / GIB}GiB lowRam=$isLowRam " +
                                    "heap=${heapBytes / MIB}MiB req=${requestedMb}MiB",
                                expectedBytes,
                                profile.gpuTextureBudgetBytes,
                            )
                            assertTrue(
                                "effectiveVramBudgetMb (${profile.effectiveVramBudgetMb}) must stay within " +
                                    "[${RenderMemoryBudget.MIN_VRAM_BUDGET_MB}, ${profile.maxAllowedVramBudgetMb}]",
                                profile.effectiveVramBudgetMb in RenderMemoryBudget.MIN_VRAM_BUDGET_MB..profile.maxAllowedVramBudgetMb,
                            )
                        }
                    }
                }
            }
        }
    }
}

@RunWith(RobolectricTestRunner::class)
class MemoryBudgetViewerHostTrimWiringTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Suppress("UNCHECKED_CAST")
    private fun seedIdlePcmEntries(host: ViewerHost, count: Int, floatsPerEntry: Int = 1024): MutableMap<UUID, FloatArray> {
        val backendField = host.soundController.javaClass.getDeclaredField("backend").apply { isAccessible = true }
        val backend = checkNotNull(backendField.get(host.soundController))
        val lockField = backend.javaClass.getDeclaredField("lock").apply { isAccessible = true }
        val lock = checkNotNull(lockField.get(backend))
        val pcmCacheField = backend.javaClass.getDeclaredField("pcmCache").apply { isAccessible = true }
        val pcmCacheBytesField = backend.javaClass.getDeclaredField("pcmCacheBytes").apply { isAccessible = true }
        val pcmCache = checkNotNull(pcmCacheField.get(backend)) as MutableMap<UUID, FloatArray>
        synchronized(lock) {
            pcmCache.clear()
            var totalBytes = 0L
            repeat(count) {
                val buf = FloatArray(floatsPerEntry)
                pcmCache[UUID.randomUUID()] = buf
                totalBytes += buf.size * 4L
            }
            pcmCacheBytesField.setLong(backend, totalBytes)
        }
        return pcmCache
    }

    @Test
    fun `ViewerHost trimMemory wires StreamingCacheController clearMemoryCache and SoundController trimMemory`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("memory_budget_trim_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val host = ViewerHost(app, Prefs(sp, DeviceTierDefaults.STANDARD))
        try {
            val imageLoader = SingletonImageLoader.get(app)
            val memoryCache = checkNotNull(imageLoader.memoryCache) {
                "SingletonImageLoader must expose a Coil memory cache"
            }
            val keyNormal = MemoryCache.Key("trim_normal_${UUID.randomUUID()}")
            memoryCache[keyNormal] = MemoryCache.Value(ColorImage(color = 0xFF00AA00.toInt(), width = 4, height = 4))
            assertNotNull("Seeded Coil memory cache entry must be present before trim", memoryCache[keyNormal])

            val pcmCache = seedIdlePcmEntries(host, count = 4)
            assertEquals(4, pcmCache.size)

            // NORMAL trim clears Coil memory cache and evicts idle audio PCM entries down toward 50%.
            host.trimMemory(MemoryTrimTier.NORMAL)
            assertNull(
                "ViewerHost.trimMemory(NORMAL) must clear Coil memory cache via streamingCache.trimMemory -> clearMemoryCache",
                memoryCache[keyNormal],
            )
            assertTrue(
                "ViewerHost.trimMemory(NORMAL) must trim idle audio PCM cache entries (had 4, remaining=${pcmCache.size})",
                pcmCache.size in 1..2,
            )

            // AGGRESSIVE trim clears Coil memory cache again and evicts all idle audio PCM entries.
            val keyAggressive = MemoryCache.Key("trim_aggressive_${UUID.randomUUID()}")
            memoryCache[keyAggressive] = MemoryCache.Value(ColorImage(color = 0xFFAA0000.toInt(), width = 4, height = 4))
            assertNotNull(memoryCache[keyAggressive])

            host.trimMemory(MemoryTrimTier.AGGRESSIVE)
            assertNull(
                "ViewerHost.trimMemory(AGGRESSIVE) must clear Coil memory cache",
                memoryCache[keyAggressive],
            )
            assertEquals(
                "ViewerHost.trimMemory(AGGRESSIVE) must evict all idle audio PCM cache entries via soundController.trimMemory(true)",
                0,
                pcmCache.size,
            )
        } finally {
            host.close()
        }
    }
}

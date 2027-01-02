package app.linkpoint.viewer

import android.app.ActivityManager
import android.content.Context
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierThresholds
import app.linkpoint.core.audio.SoundFetcher
import app.linkpoint.core.cache.BackgroundAssetCacheEngine
import app.linkpoint.core.env.SettingsAssetFetcher
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.scene.AnimFetcher
import app.linkpoint.core.scene.LegacyMaterialFetcher
import app.linkpoint.core.scene.LocalMeshRegistry
import app.linkpoint.core.scene.MaterialFetcher
import app.linkpoint.core.scene.MeshFetcher
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.SculptFetcher
import app.linkpoint.viewer.world.shared.DeviceMemoryProfile
import app.linkpoint.viewer.world.shared.RenderMemoryBudget

/**
 * Centralized startup and live-VRAM memory budget profile derived once from JVM heap limit
 * (`Runtime.getRuntime().maxMemory()`), total device RAM, and `prefs.vramBudgetMb`.
 *
 * Design invariants:
 * - On high-end devices (`maxHeapBytes >= 512 MiB`, non-low-RAM, and `totalDeviceRamBytes == 0L`
 *   or `> 6 GiB`), all fetchers, audio caches, Coil UI image cache, native staging pools, Filament
 *   material pools, and GPU geometry caches preserve their exact legacy default ceilings.
 * - On 6 GiB physical RAM devices (`> 4 GiB` and `<= 6656 MiB`, non-low-RAM), caches scale to an
 *   intermediate 448 MiB effective-heap tier between 4 GiB constrained and 8 GiB+ high-end tiers.
 * - On constrained heaps (`< 512 MiB`) or constrained physical RAM (`isLowRamDevice == true` or
 *   `totalDeviceRamBytes <= 4 GiB`, even when `android:largeHeap="true"` grants a 512 MiB heap),
 *   cumulative byte-capped JVM heap caches (all 27 caches including `AnimFetcher`,
 *   `LegacyMaterialFetcher`, `BackgroundAssetCacheEngine`, `LocalTextureRegistry`, and
 *   `LocalMeshRegistry`) are bounded to `<= 55%` of the
 *   effective heap ceiling (targeting 52%) and off-heap native/GPU pools scale down proportionally
 *   to keep unified RAM within LMK headroom.
 */
data class MemoryBudgetProfile(
    val maxHeapBytes: Long,
    val totalDeviceRamBytes: Long,
    val vramBudgetMb: Int,
    val isLowRamDevice: Boolean = false,
    // JVM heap asset fetcher caches
    val textureDecodedCacheBytes: Long,
    val textureMipCacheBytes: Long,
    val textureStagedRawBytes: Long,
    val meshRawCacheBytes: Long,
    val meshDecodedCacheBytes: Long,
    val meshDecodedCacheEntries: Int,
    val meshPhysicsCacheBytes: Long = MeshFetcher.DEFAULT_MAX_PHYSICS_MESH_CACHE_BYTES,
    val meshPhysicsCacheEntries: Int = MeshFetcher.DEFAULT_MAX_PHYSICS_MESH_ENTRIES,
    val materialCacheBytes: Long,
    val sculptCacheBytes: Long,
    val animCacheBytes: Long,
    val legacyMaterialCacheEntries: Int,
    val backgroundPendingWriteBytes: Long,
    val soundRawCacheBytes: Long,
    val settingsAssetCacheBytes: Long = SettingsAssetFetcher.DEFAULT_MAX_SETTINGS_CACHE_BYTES,
    // JVM heap audio PCM & UI image caches
    val soundPcmCacheBytes: Long,
    val coilMemoryCacheBytes: Long,
    val mapTileCacheBytes: Long = DEFAULT_MAP_TILE_CACHE_BYTES,
    val localTextureCacheBytes: Long = LocalTextureRegistry.DEFAULT_MAX_TOTAL_BYTES,
    val localMeshCacheBytes: Long = LocalMeshRegistry.DEFAULT_MAX_TOTAL_BYTES,
    // JVM heap shared render resource pools
    val sharedTexturePoolBytes: Long,
    val sharedGeometryPoolBytes: Long,
    val sharedRiggedGeometryPoolBytes: Long,
    val splitSpecularPackCacheBytes: Long = RenderMemoryBudget.DEFAULT_MAX_SPLIT_SPECULAR_PACK_BYTES,
    val splitSpecularPackCacheEntries: Int = RenderMemoryBudget.DEFAULT_MAX_SPLIT_SPECULAR_PACK_ENTRIES,
    val splitTransmissionThicknessPackCacheBytes: Long =
        RenderMemoryBudget.DEFAULT_MAX_SPLIT_TRANSMISSION_THICKNESS_PACK_BYTES,
    val splitTransmissionThicknessPackCacheEntries: Int =
        RenderMemoryBudget.DEFAULT_MAX_SPLIT_TRANSMISSION_THICKNESS_PACK_ENTRIES,
    val ormRepackPackCacheBytes: Long = RenderMemoryBudget.DEFAULT_MAX_ORM_REPACK_PACK_BYTES,
    val ormRepackPackCacheEntries: Int = RenderMemoryBudget.DEFAULT_MAX_ORM_REPACK_PACK_ENTRIES,
    val splitClearcoatPackCacheBytes: Long = RenderMemoryBudget.DEFAULT_MAX_SPLIT_CLEARCOAT_PACK_BYTES,
    val splitClearcoatPackCacheEntries: Int = RenderMemoryBudget.DEFAULT_MAX_SPLIT_CLEARCOAT_PACK_ENTRIES,
    val splitSheenPackCacheBytes: Long = RenderMemoryBudget.DEFAULT_MAX_SPLIT_SHEEN_PACK_BYTES,
    val splitSheenPackCacheEntries: Int = RenderMemoryBudget.DEFAULT_MAX_SPLIT_SHEEN_PACK_ENTRIES,
    val clearcoatIridescencePackCacheBytes: Long =
        RenderMemoryBudget.DEFAULT_MAX_CLEARCOAT_IRIDESCENCE_PACK_BYTES,
    val clearcoatIridescencePackCacheEntries: Int =
        RenderMemoryBudget.DEFAULT_MAX_CLEARCOAT_IRIDESCENCE_PACK_ENTRIES,
    val diffuseTransmissionPackCacheBytes: Long =
        RenderMemoryBudget.DEFAULT_MAX_DIFFUSE_TRANSMISSION_PACK_BYTES,
    val diffuseTransmissionPackCacheEntries: Int =
        RenderMemoryBudget.DEFAULT_MAX_DIFFUSE_TRANSMISSION_PACK_ENTRIES,
    // Off-heap direct native staging/scratch pools
    val textureStagingPoolBytes: Long,
    val textureStagingSlabBytes: Int,
    val geometryScratchPoolBytes: Long,
    val geometryScratchSlabBytes: Int,
    // GPU / unified-RAM texture, material & geometry caches
    val gpuTextureBudgetBytes: Long,
    val gpuSplitSpecularCacheBytes: Long = RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_SPECULAR_BYTES,
    val gpuSplitSpecularCacheEntries: Int = RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_SPECULAR_ENTRIES,
    val gpuSplitTransmissionThicknessCacheBytes: Long =
        RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_TRANSMISSION_THICKNESS_BYTES,
    val gpuSplitTransmissionThicknessCacheEntries: Int =
        RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_TRANSMISSION_THICKNESS_ENTRIES,
    val gpuOrmRepackCacheBytes: Long = RenderMemoryBudget.DEFAULT_MAX_GPU_ORM_REPACK_BYTES,
    val gpuOrmRepackCacheEntries: Int = RenderMemoryBudget.DEFAULT_MAX_GPU_ORM_REPACK_ENTRIES,
    val gpuSplitClearcoatCacheBytes: Long = RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_CLEARCOAT_BYTES,
    val gpuSplitClearcoatCacheEntries: Int = RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_CLEARCOAT_ENTRIES,
    val gpuSplitSheenCacheBytes: Long = RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_SHEEN_BYTES,
    val gpuSplitSheenCacheEntries: Int = RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_SHEEN_ENTRIES,
    val gpuClearcoatIridescenceCacheBytes: Long =
        RenderMemoryBudget.DEFAULT_MAX_GPU_CLEARCOAT_IRIDESCENCE_BYTES,
    val gpuClearcoatIridescenceCacheEntries: Int =
        RenderMemoryBudget.DEFAULT_MAX_GPU_CLEARCOAT_IRIDESCENCE_ENTRIES,
    val gpuDiffuseTransmissionCacheBytes: Long =
        RenderMemoryBudget.DEFAULT_MAX_GPU_DIFFUSE_TRANSMISSION_BYTES,
    val gpuDiffuseTransmissionCacheEntries: Int =
        RenderMemoryBudget.DEFAULT_MAX_GPU_DIFFUSE_TRANSMISSION_ENTRIES,
    val gpuPrimCacheBytes: Long,
    val gpuPrimCacheEntries: Int,
    val gpuFoliageCacheBytes: Long,
    val gpuFoliageCacheEntries: Int,
    val gpuMeshCacheBytes: Long,
    val gpuMeshCacheEntries: Int,
    val gpuRiggedMeshCacheBytes: Long,
    val gpuRiggedMeshCacheEntries: Int,
    val gpuSculptCacheBytes: Long,
    val gpuSculptCacheEntries: Int,
    val maxUnlitMaterials: Int,
    val maxLitMaterials: Int,
    val maxLitMaskedMaterials: Int,
    val maxLitBlendMaterials: Int,
    val deviceTier: DeviceTier = DeviceTier.STANDARD,
) {
    /**
     * Effective GPU texture VRAM budget in MiB resolved through
     * [RenderMemoryBudget.effectiveVramBudgetMb] for this profile's requested [vramBudgetMb],
     * physical RAM/heap limits, and [deviceTier].
     */
    val effectiveVramBudgetMb: Int
        get() = RenderMemoryBudget.effectiveVramBudgetMb(
            requestedMb = vramBudgetMb,
            memoryProfile = DeviceMemoryProfile(
                totalPhysicalRamBytes = totalDeviceRamBytes,
                isLowRamDevice = isLowRamDevice,
                maxJavaHeapBytes = maxHeapBytes,
            ),
            deviceTier = deviceTier,
        )

    /**
     * Maximum allowed GPU texture VRAM budget in MiB permitted by this profile's physical RAM,
     * Java heap, and [deviceTier] ceiling, resolved through [RenderMemoryBudget.effectiveVramBudgetMb].
     */
    val maxAllowedVramBudgetMb: Int
        get() = RenderMemoryBudget.effectiveVramBudgetMb(
            requestedMb = RenderMemoryBudget.MAX_VRAM_BUDGET_MB,
            memoryProfile = DeviceMemoryProfile(
                totalPhysicalRamBytes = totalDeviceRamBytes,
                isLowRamDevice = isLowRamDevice,
                maxJavaHeapBytes = maxHeapBytes,
            ),
            deviceTier = deviceTier,
        )

    /** Estimated JVM heap bytes retained by [legacyMaterialCacheEntries] in `LegacyMaterialFetcher`. */
    val legacyMaterialCacheBytes: Long
        get() = legacyMaterialCacheEntries.toLong() * ESTIMATED_LEGACY_MATERIAL_ENTRY_BYTES

    /**
     * Structured breakdown of all 27 independent JVM-heap-resident cache byte budgets.
     *
     * Note: [sharedRiggedGeometryPoolBytes] is a sub-cap enforced within [sharedGeometryPoolBytes]
     * (`SharedRenderResourcePool.geometryLru`), so it is not double-counted.
     */
    val jvmHeapCacheBreakdownBytes: Map<String, Long>
        get() = linkedMapOf(
            "textureDecodedCacheBytes" to textureDecodedCacheBytes,
            "textureMipCacheBytes" to textureMipCacheBytes,
            "textureStagedRawBytes" to textureStagedRawBytes,
            "meshRawCacheBytes" to meshRawCacheBytes,
            "meshDecodedCacheBytes" to meshDecodedCacheBytes,
            "meshPhysicsCacheBytes" to meshPhysicsCacheBytes,
            "materialCacheBytes" to materialCacheBytes,
            "sculptCacheBytes" to sculptCacheBytes,
            "animCacheBytes" to animCacheBytes,
            "legacyMaterialCacheBytes" to legacyMaterialCacheBytes,
            "backgroundPendingWriteBytes" to backgroundPendingWriteBytes,
            "soundRawCacheBytes" to soundRawCacheBytes,
            "settingsAssetCacheBytes" to settingsAssetCacheBytes,
            "soundPcmCacheBytes" to soundPcmCacheBytes,
            "coilMemoryCacheBytes" to coilMemoryCacheBytes,
            "mapTileCacheBytes" to mapTileCacheBytes,
            "localTextureCacheBytes" to localTextureCacheBytes,
            "localMeshCacheBytes" to localMeshCacheBytes,
            "sharedTexturePoolBytes" to sharedTexturePoolBytes,
            "sharedGeometryPoolBytes" to sharedGeometryPoolBytes,
            "splitSpecularPackCacheBytes" to splitSpecularPackCacheBytes,
            "splitTransmissionThicknessPackCacheBytes" to splitTransmissionThicknessPackCacheBytes,
            "ormRepackPackCacheBytes" to ormRepackPackCacheBytes,
            "splitClearcoatPackCacheBytes" to splitClearcoatPackCacheBytes,
            "splitSheenPackCacheBytes" to splitSheenPackCacheBytes,
            "clearcoatIridescencePackCacheBytes" to clearcoatIridescencePackCacheBytes,
            "diffuseTransmissionPackCacheBytes" to diffuseTransmissionPackCacheBytes,
        )

    /**
     * Sum of all 27 independent JVM-heap-resident caches.
     *
     * Note: [sharedRiggedGeometryPoolBytes] is a sub-cap enforced within [sharedGeometryPoolBytes]
     * (`SharedRenderResourcePool.geometryLru`), so it is not double-counted.
     */
    val totalJvmHeapCacheBytes: Long
        get() = jvmHeapCacheBreakdownBytes.values.sum()

    /** Sum of off-heap native direct-buffer staging pools. */
    val totalNativeStagingPoolBytes: Long
        get() = textureStagingPoolBytes + geometryScratchPoolBytes

    /** Sum of GPU geometry caches (prim + foliage + mesh + rigged mesh + sculpt). */
    val totalGpuGeometryCacheBytes: Long
        get() = gpuPrimCacheBytes +
            gpuFoliageCacheBytes +
            gpuMeshCacheBytes +
            gpuRiggedMeshCacheBytes +
            gpuSculptCacheBytes

    /**
     * Sum of all seven auxiliary PBR GPU texture caches (split specular + split
     * transmission/thickness + ORM repack + split clearcoat + split sheen +
     * clearcoat/iridescence + diffuse transmission).
     */
    val totalGpuAuxiliaryPbrCacheBytes: Long
        get() = gpuSplitSpecularCacheBytes +
            gpuSplitTransmissionThicknessCacheBytes +
            gpuOrmRepackCacheBytes +
            gpuSplitClearcoatCacheBytes +
            gpuSplitSheenCacheBytes +
            gpuClearcoatIridescenceCacheBytes +
            gpuDiffuseTransmissionCacheBytes

    companion object {
        private const val MIB: Long = 1024L * 1024L
        private const val GIB: Long = 1024L * 1024L * 1024L

        const val HIGH_END_HEAP_THRESHOLD_BYTES: Long = 512L * MIB
        const val MID_TIER_6GB_HEAP_CEILING_BYTES: Long = 448L * MIB
        const val CONSTRAINED_TIER_HEAP_CEILING_BYTES: Long = 384L * MIB
        const val DEFAULT_VRAM_BUDGET_MB: Int = 256
        const val DEFAULT_SOUND_PCM_CACHE_BYTES: Long = 24L * MIB
        const val DEFAULT_COIL_MEMORY_CACHE_BYTES: Long = 32L * MIB
        const val DEFAULT_MAP_TILE_CACHE_BYTES: Long = 16L * MIB
        const val CONSTRAINED_HEAP_TARGET_PERCENT: Long = 52L
        const val ESTIMATED_LEGACY_MATERIAL_ENTRY_BYTES: Long = 512L
        const val MIN_GPU_AUXILIARY_PBR_CACHE_BYTES: Long = 512L * 1024L
        const val MIN_GPU_AUXILIARY_PBR_CACHE_ENTRIES: Int = 2
        const val MAX_GPU_AUXILIARY_PBR_PERCENT_OF_TEXTURE_BUDGET: Long = 25L
        private const val MIN_SUBSYSTEM_CACHE_BYTES: Long = 512L * 1024L
        private const val AUXILIARY_PBR_GPU_CACHE_COUNT: Long = 7L

        private data class AuxiliaryPbrGpuBudget(
            val splitSpecularBytes: Long,
            val splitSpecularEntries: Int,
            val splitTransmissionThicknessBytes: Long,
            val splitTransmissionThicknessEntries: Int,
            val ormRepackBytes: Long,
            val ormRepackEntries: Int,
            val splitClearcoatBytes: Long,
            val splitClearcoatEntries: Int,
            val splitSheenBytes: Long,
            val splitSheenEntries: Int,
            val clearcoatIridescenceBytes: Long,
            val clearcoatIridescenceEntries: Int,
            val diffuseTransmissionBytes: Long,
            val diffuseTransmissionEntries: Int,
        )

        private fun resolveAuxiliaryPbrGpuBudget(
            deviceScale: Double,
            effVramMb: Long,
            gpuTextureBudgetBytes: Long,
            enforceAggregateCeiling: Boolean,
        ): AuxiliaryPbrGpuBudget {
            val vramScale = (effVramMb.toDouble() / DEFAULT_VRAM_BUDGET_MB.toDouble()).coerceIn(0.25, 1.0)
            val combinedScale = deviceScale * vramScale

            fun scaledBytes(defaultBytes: Long): Long = (defaultBytes * combinedScale)
                .toLong()
                .coerceIn(MIN_GPU_AUXILIARY_PBR_CACHE_BYTES, defaultBytes)

            fun scaledEntries(defaultEntries: Int, scale: Double): Int = (defaultEntries * scale)
                .toInt()
                .coerceIn(MIN_GPU_AUXILIARY_PBR_CACHE_ENTRIES, defaultEntries)

            val rawSplitSpecular = scaledBytes(RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_SPECULAR_BYTES)
            val rawSplitTransmissionThickness =
                scaledBytes(RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_TRANSMISSION_THICKNESS_BYTES)
            val rawOrmRepack = scaledBytes(RenderMemoryBudget.DEFAULT_MAX_GPU_ORM_REPACK_BYTES)
            val rawSplitClearcoat = scaledBytes(RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_CLEARCOAT_BYTES)
            val rawSplitSheen = scaledBytes(RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_SHEEN_BYTES)
            val rawClearcoatIridescence =
                scaledBytes(RenderMemoryBudget.DEFAULT_MAX_GPU_CLEARCOAT_IRIDESCENCE_BYTES)
            val rawDiffuseTransmission =
                scaledBytes(RenderMemoryBudget.DEFAULT_MAX_GPU_DIFFUSE_TRANSMISSION_BYTES)

            val rawTotal = rawSplitSpecular +
                rawSplitTransmissionThickness +
                rawOrmRepack +
                rawSplitClearcoat +
                rawSplitSheen +
                rawClearcoatIridescence +
                rawDiffuseTransmission
            val aggregateCeilingBytes =
                (gpuTextureBudgetBytes * MAX_GPU_AUXILIARY_PBR_PERCENT_OF_TEXTURE_BUDGET) / 100L

            val needsAggregateClamp = enforceAggregateCeiling && rawTotal > aggregateCeilingBytes
            val entryScale = if (needsAggregateClamp && rawTotal > 0L) {
                combinedScale * (aggregateCeilingBytes.toDouble() / rawTotal.toDouble())
            } else {
                combinedScale
            }

            fun applyAggregateCap(rawBytes: Long): Long {
                if (!needsAggregateClamp) return rawBytes
                val totalFloor = AUXILIARY_PBR_GPU_CACHE_COUNT * MIN_GPU_AUXILIARY_PBR_CACHE_BYTES
                val availableExcess = (aggregateCeilingBytes - totalFloor).coerceAtLeast(0L)
                val rawExcess = (rawTotal - totalFloor).coerceAtLeast(1L)
                val excessScale = availableExcess.toDouble() / rawExcess.toDouble()
                val itemExcess = (rawBytes - MIN_GPU_AUXILIARY_PBR_CACHE_BYTES).coerceAtLeast(0L)
                return MIN_GPU_AUXILIARY_PBR_CACHE_BYTES + (itemExcess.toDouble() * excessScale).toLong()
            }

            return AuxiliaryPbrGpuBudget(
                splitSpecularBytes = applyAggregateCap(rawSplitSpecular),
                splitSpecularEntries = scaledEntries(
                    RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_SPECULAR_ENTRIES,
                    entryScale,
                ),
                splitTransmissionThicknessBytes = applyAggregateCap(rawSplitTransmissionThickness),
                splitTransmissionThicknessEntries = scaledEntries(
                    RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_TRANSMISSION_THICKNESS_ENTRIES,
                    entryScale,
                ),
                ormRepackBytes = applyAggregateCap(rawOrmRepack),
                ormRepackEntries = scaledEntries(
                    RenderMemoryBudget.DEFAULT_MAX_GPU_ORM_REPACK_ENTRIES,
                    entryScale,
                ),
                splitClearcoatBytes = applyAggregateCap(rawSplitClearcoat),
                splitClearcoatEntries = scaledEntries(
                    RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_CLEARCOAT_ENTRIES,
                    entryScale,
                ),
                splitSheenBytes = applyAggregateCap(rawSplitSheen),
                splitSheenEntries = scaledEntries(
                    RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_SHEEN_ENTRIES,
                    entryScale,
                ),
                clearcoatIridescenceBytes = applyAggregateCap(rawClearcoatIridescence),
                clearcoatIridescenceEntries = scaledEntries(
                    RenderMemoryBudget.DEFAULT_MAX_GPU_CLEARCOAT_IRIDESCENCE_ENTRIES,
                    entryScale,
                ),
                diffuseTransmissionBytes = applyAggregateCap(rawDiffuseTransmission),
                diffuseTransmissionEntries = scaledEntries(
                    RenderMemoryBudget.DEFAULT_MAX_GPU_DIFFUSE_TRANSMISSION_ENTRIES,
                    entryScale,
                ),
            )
        }

        /**
         * Constrained-tier JVM heap cache share weights across all 27 independent JVM-heap caches.
         * Sum must equal exactly 100% so constrained targets stay anchored to [CONSTRAINED_HEAP_TARGET_PERCENT].
         */
        val CONSTRAINED_HEAP_SHARE_WEIGHT_PERCENTS: Map<String, Long> = linkedMapOf(
            "textureDecodedCacheBytes" to 9L,
            "textureMipCacheBytes" to 3L,
            "textureStagedRawBytes" to 3L,
            "meshRawCacheBytes" to 5L,
            "meshDecodedCacheBytes" to 9L,
            "meshPhysicsCacheBytes" to 1L,
            "materialCacheBytes" to 2L,
            "sculptCacheBytes" to 2L,
            "animCacheBytes" to 4L,
            "legacyMaterialCacheBytes" to 1L,
            "backgroundPendingWriteBytes" to 5L,
            "soundRawCacheBytes" to 5L,
            "settingsAssetCacheBytes" to 1L,
            "soundPcmCacheBytes" to 5L,
            "coilMemoryCacheBytes" to 6L,
            "mapTileCacheBytes" to 3L,
            "localTextureCacheBytes" to 3L,
            "localMeshCacheBytes" to 4L,
            "sharedTexturePoolBytes" to 11L,
            "sharedGeometryPoolBytes" to 10L,
            "splitSpecularPackCacheBytes" to 2L,
            "splitTransmissionThicknessPackCacheBytes" to 1L,
            "ormRepackPackCacheBytes" to 1L,
            "splitClearcoatPackCacheBytes" to 1L,
            "splitSheenPackCacheBytes" to 1L,
            "clearcoatIridescencePackCacheBytes" to 1L,
            "diffuseTransmissionPackCacheBytes" to 1L,
        )

        /**
         * Physical-RAM-derived effective heap ceiling used in the constrained branch so
         * `android:largeHeap="true"` cannot inflate JVM caches, entry counts, native staging
         * pools, GPU geometry caches, or Filament material pools on 2-4 GiB and low-RAM devices.
         */
        fun physicalRamHeapCeilingBytes(
            totalDeviceRamBytes: Long,
            isLowRamDevice: Boolean = false,
        ): Long {
            val ramMb = (totalDeviceRamBytes / MIB).coerceAtLeast(0L)
            if (ramMb <= 0L) {
                return if (isLowRamDevice) 192L * MIB else HIGH_END_HEAP_THRESHOLD_BYTES
            }
            val tierCap = when {
                ramMb <= RenderMemoryBudget.RAM_CLASS_2GB_MAX_MB -> if (isLowRamDevice) 128L * MIB else 192L * MIB
                ramMb <= RenderMemoryBudget.RAM_CLASS_3GB_MAX_MB -> 256L * MIB
                ramMb <= RenderMemoryBudget.RAM_CLASS_4GB_MAX_MB -> 384L * MIB
                ramMb <= RenderMemoryBudget.RAM_CLASS_6GB_MAX_MB -> MID_TIER_6GB_HEAP_CEILING_BYTES
                else -> HIGH_END_HEAP_THRESHOLD_BYTES
            }
            return if (isLowRamDevice) minOf(tierCap, 192L * MIB) else tierCap
        }

        fun forAndroidContext(
            context: Context,
            vramBudgetMb: Int = DEFAULT_VRAM_BUDGET_MB,
            deviceTier: DeviceTier = DeviceTier.STANDARD,
        ): MemoryBudgetProfile {
            val maxHeap = Runtime.getRuntime().maxMemory()
            val (totalRam, isLowRam) = queryDeviceMemory(context)
            return forDevice(
                maxHeapBytes = maxHeap,
                totalDeviceRamBytes = totalRam,
                vramBudgetMb = vramBudgetMb,
                isLowRamDevice = isLowRam,
                deviceTier = deviceTier,
            )
        }

        fun forDevice(
            maxHeapBytes: Long,
            totalDeviceRamBytes: Long = 0L,
            vramBudgetMb: Int = DEFAULT_VRAM_BUDGET_MB,
            isLowRamDevice: Boolean = false,
            deviceTier: DeviceTier = DeviceTier.STANDARD,
        ): MemoryBudgetProfile {
            val safeHeapBytes = if (maxHeapBytes > 0L) maxHeapBytes else HIGH_END_HEAP_THRESHOLD_BYTES
            val safeTotalRamBytes = totalDeviceRamBytes.coerceAtLeast(0L)
            val clampedVramMb = vramBudgetMb.coerceIn(64, 1024)
            val effVramMb = RenderMemoryBudget.effectiveVramBudgetMb(
                requestedMb = clampedVramMb,
                memoryProfile = DeviceMemoryProfile(
                    totalPhysicalRamBytes = safeTotalRamBytes,
                    isLowRamDevice = isLowRamDevice,
                    maxJavaHeapBytes = safeHeapBytes,
                ),
                deviceTier = deviceTier,
            ).toLong()

            val isConstrainedTier = deviceTier == DeviceTier.CONSTRAINED
            val isConstrainedPhysicalRam =
                isLowRamDevice || (safeTotalRamBytes in 1L..DeviceTierThresholds.CONSTRAINED_MAX_RAM_BYTES)
            val totalRamMb = safeTotalRamBytes / MIB
            val isMidTier6GbPhysicalRam = !isConstrainedPhysicalRam &&
                totalRamMb in (RenderMemoryBudget.RAM_CLASS_4GB_MAX_MB + 1L)..RenderMemoryBudget.RAM_CLASS_6GB_MAX_MB

            if (safeHeapBytes >= HIGH_END_HEAP_THRESHOLD_BYTES &&
                !isConstrainedPhysicalRam &&
                !isMidTier6GbPhysicalRam &&
                !isConstrainedTier
            ) {
                val sharedTexBytes = (effVramMb / 2L).coerceIn(32L, 256L) * MIB
                val sharedGeomBytes = (effVramMb / 3L).coerceIn(32L, 192L) * MIB
                val sharedRiggedBytes = minOf(
                    sharedGeomBytes,
                    ((effVramMb * 24L) / 256L).coerceIn(6L, 48L) * MIB,
                )
                val gpuTextureBytes = effVramMb * MIB
                val auxPbrGpu = resolveAuxiliaryPbrGpuBudget(
                    deviceScale = 1.0,
                    effVramMb = effVramMb,
                    gpuTextureBudgetBytes = gpuTextureBytes,
                    enforceAggregateCeiling = effVramMb < DEFAULT_VRAM_BUDGET_MB.toLong(),
                )
                return MemoryBudgetProfile(
                    maxHeapBytes = safeHeapBytes,
                    totalDeviceRamBytes = safeTotalRamBytes,
                    vramBudgetMb = clampedVramMb,
                    isLowRamDevice = isLowRamDevice,
                    textureDecodedCacheBytes = TextureFetcher.DEFAULT_MAX_DECODED_CACHE_BYTES,
                    textureMipCacheBytes = TextureFetcher.DEFAULT_MAX_MIP_CACHE_BYTES,
                    textureStagedRawBytes = TextureFetcher.DEFAULT_MAX_STAGED_RAW_BYTES,
                    meshRawCacheBytes = MeshFetcher.DEFAULT_MAX_RAW_MESH_CACHE_BYTES,
                    meshDecodedCacheBytes = MeshFetcher.DEFAULT_MAX_DECODED_MESH_CACHE_BYTES,
                    meshDecodedCacheEntries = MeshFetcher.DEFAULT_MAX_DECODED_MESH_ENTRIES,
                    meshPhysicsCacheBytes = MeshFetcher.DEFAULT_MAX_PHYSICS_MESH_CACHE_BYTES,
                    meshPhysicsCacheEntries = MeshFetcher.DEFAULT_MAX_PHYSICS_MESH_ENTRIES,
                    materialCacheBytes = MaterialFetcher.DEFAULT_MAX_MATERIAL_CACHE_BYTES,
                    sculptCacheBytes = SculptFetcher.DEFAULT_MAX_SCULPT_CACHE_BYTES,
                    animCacheBytes = AnimFetcher.DEFAULT_MAX_ANIM_CACHE_BYTES,
                    legacyMaterialCacheEntries = LegacyMaterialFetcher.DEFAULT_MAX_CACHE_ENTRIES,
                    backgroundPendingWriteBytes = BackgroundAssetCacheEngine.MAX_PENDING_WRITE_BYTES,
                    soundRawCacheBytes = SoundFetcher.DEFAULT_MAX_CACHE_BYTES,
                    settingsAssetCacheBytes = SettingsAssetFetcher.DEFAULT_MAX_SETTINGS_CACHE_BYTES,
                    soundPcmCacheBytes = DEFAULT_SOUND_PCM_CACHE_BYTES,
                    coilMemoryCacheBytes = DEFAULT_COIL_MEMORY_CACHE_BYTES,
                    mapTileCacheBytes = DEFAULT_MAP_TILE_CACHE_BYTES,
                    localTextureCacheBytes = LocalTextureRegistry.DEFAULT_MAX_TOTAL_BYTES,
                    localMeshCacheBytes = LocalMeshRegistry.DEFAULT_MAX_TOTAL_BYTES,
                    sharedTexturePoolBytes = sharedTexBytes,
                    sharedGeometryPoolBytes = sharedGeomBytes,
                    sharedRiggedGeometryPoolBytes = sharedRiggedBytes,
                    splitSpecularPackCacheBytes = RenderMemoryBudget.DEFAULT_MAX_SPLIT_SPECULAR_PACK_BYTES,
                    splitSpecularPackCacheEntries = RenderMemoryBudget.DEFAULT_MAX_SPLIT_SPECULAR_PACK_ENTRIES,
                    splitTransmissionThicknessPackCacheBytes =
                    RenderMemoryBudget.DEFAULT_MAX_SPLIT_TRANSMISSION_THICKNESS_PACK_BYTES,
                    splitTransmissionThicknessPackCacheEntries =
                    RenderMemoryBudget.DEFAULT_MAX_SPLIT_TRANSMISSION_THICKNESS_PACK_ENTRIES,
                    ormRepackPackCacheBytes = RenderMemoryBudget.DEFAULT_MAX_ORM_REPACK_PACK_BYTES,
                    ormRepackPackCacheEntries = RenderMemoryBudget.DEFAULT_MAX_ORM_REPACK_PACK_ENTRIES,
                    splitClearcoatPackCacheBytes = RenderMemoryBudget.DEFAULT_MAX_SPLIT_CLEARCOAT_PACK_BYTES,
                    splitClearcoatPackCacheEntries = RenderMemoryBudget.DEFAULT_MAX_SPLIT_CLEARCOAT_PACK_ENTRIES,
                    splitSheenPackCacheBytes = RenderMemoryBudget.DEFAULT_MAX_SPLIT_SHEEN_PACK_BYTES,
                    splitSheenPackCacheEntries = RenderMemoryBudget.DEFAULT_MAX_SPLIT_SHEEN_PACK_ENTRIES,
                    clearcoatIridescencePackCacheBytes =
                    RenderMemoryBudget.DEFAULT_MAX_CLEARCOAT_IRIDESCENCE_PACK_BYTES,
                    clearcoatIridescencePackCacheEntries =
                    RenderMemoryBudget.DEFAULT_MAX_CLEARCOAT_IRIDESCENCE_PACK_ENTRIES,
                    diffuseTransmissionPackCacheBytes =
                    RenderMemoryBudget.DEFAULT_MAX_DIFFUSE_TRANSMISSION_PACK_BYTES,
                    diffuseTransmissionPackCacheEntries =
                    RenderMemoryBudget.DEFAULT_MAX_DIFFUSE_TRANSMISSION_PACK_ENTRIES,
                    textureStagingPoolBytes = RenderMemoryBudget.DEFAULT_TEXTURE_STAGING_POOL_BYTES,
                    textureStagingSlabBytes = RenderMemoryBudget.DEFAULT_TEXTURE_STAGING_SLAB_BYTES,
                    geometryScratchPoolBytes = RenderMemoryBudget.DEFAULT_GEOMETRY_SCRATCH_POOL_BYTES,
                    geometryScratchSlabBytes = RenderMemoryBudget.DEFAULT_GEOMETRY_SCRATCH_SLAB_BYTES,
                    gpuTextureBudgetBytes = gpuTextureBytes,
                    gpuSplitSpecularCacheBytes = auxPbrGpu.splitSpecularBytes,
                    gpuSplitSpecularCacheEntries = auxPbrGpu.splitSpecularEntries,
                    gpuSplitTransmissionThicknessCacheBytes = auxPbrGpu.splitTransmissionThicknessBytes,
                    gpuSplitTransmissionThicknessCacheEntries = auxPbrGpu.splitTransmissionThicknessEntries,
                    gpuOrmRepackCacheBytes = auxPbrGpu.ormRepackBytes,
                    gpuOrmRepackCacheEntries = auxPbrGpu.ormRepackEntries,
                    gpuSplitClearcoatCacheBytes = auxPbrGpu.splitClearcoatBytes,
                    gpuSplitClearcoatCacheEntries = auxPbrGpu.splitClearcoatEntries,
                    gpuSplitSheenCacheBytes = auxPbrGpu.splitSheenBytes,
                    gpuSplitSheenCacheEntries = auxPbrGpu.splitSheenEntries,
                    gpuClearcoatIridescenceCacheBytes = auxPbrGpu.clearcoatIridescenceBytes,
                    gpuClearcoatIridescenceCacheEntries = auxPbrGpu.clearcoatIridescenceEntries,
                    gpuDiffuseTransmissionCacheBytes = auxPbrGpu.diffuseTransmissionBytes,
                    gpuDiffuseTransmissionCacheEntries = auxPbrGpu.diffuseTransmissionEntries,
                    gpuPrimCacheBytes = RenderMemoryBudget.DEFAULT_MAX_PRIM_BYTES,
                    gpuPrimCacheEntries = RenderMemoryBudget.DEFAULT_MAX_PRIM_ENTRIES,
                    gpuFoliageCacheBytes = RenderMemoryBudget.DEFAULT_MAX_FOLIAGE_BYTES,
                    gpuFoliageCacheEntries = RenderMemoryBudget.DEFAULT_MAX_FOLIAGE_ENTRIES,
                    gpuMeshCacheBytes = RenderMemoryBudget.DEFAULT_MAX_MESH_BYTES,
                    gpuMeshCacheEntries = RenderMemoryBudget.DEFAULT_MAX_MESH_ENTRIES,
                    gpuRiggedMeshCacheBytes = RenderMemoryBudget.DEFAULT_MAX_RIGGED_MESH_BYTES,
                    gpuRiggedMeshCacheEntries = RenderMemoryBudget.DEFAULT_MAX_RIGGED_MESH_ENTRIES,
                    gpuSculptCacheBytes = RenderMemoryBudget.DEFAULT_MAX_SCULPT_BYTES,
                    gpuSculptCacheEntries = RenderMemoryBudget.DEFAULT_MAX_SCULPT_ENTRIES,
                    maxUnlitMaterials = RenderTierPolicy.STANDARD_MAX_UNLIT_INSTANCES,
                    maxLitMaterials = RenderTierPolicy.STANDARD_MAX_LIT_INSTANCES,
                    maxLitMaskedMaterials = RenderTierPolicy.STANDARD_MAX_LIT_MASKED_INSTANCES,
                    maxLitBlendMaterials = RenderTierPolicy.STANDARD_MAX_LIT_BLEND_INSTANCES,
                    deviceTier = deviceTier,
                )
            }

            // Constrained JVM heap (< 512 MiB), constrained physical RAM (<= 4 GiB / low-RAM),
            // or DeviceTier.CONSTRAINED (e.g. weak GPU on > 4 GiB RAM):
            // cap effective heap by physical RAM class and constrained-tier ceiling so largeHeap
            // and > 4 GiB RAM cannot inflate caches, and allocate 52% of effectiveHeapBytes
            // across all 27 JVM-heap caches so cumulative ceilings stay comfortably <= 55%.
            val physicalCeiling = physicalRamHeapCeilingBytes(
                totalDeviceRamBytes = safeTotalRamBytes,
                isLowRamDevice = isLowRamDevice,
            )
            val tierCeiling = if (isConstrainedTier) {
                CONSTRAINED_TIER_HEAP_CEILING_BYTES
            } else {
                HIGH_END_HEAP_THRESHOLD_BYTES
            }
            val effectiveHeapBytes = minOf(safeHeapBytes, physicalCeiling, tierCeiling)
            val targetHeapBytes = (effectiveHeapBytes * CONSTRAINED_HEAP_TARGET_PERCENT) / 100L
            fun heapShare(cacheKey: String, legacyDefault: Long): Long {
                val weightPercent = CONSTRAINED_HEAP_SHARE_WEIGHT_PERCENTS.getValue(cacheKey)
                return minOf((targetHeapBytes * weightPercent) / 100L, legacyDefault)
                    .coerceAtLeast(MIN_SUBSYSTEM_CACHE_BYTES)
            }

            val heapRatio = (effectiveHeapBytes.toDouble() / HIGH_END_HEAP_THRESHOLD_BYTES.toDouble()).coerceIn(0.25, 1.0)
            val baseDeviceRamRatio = if (safeTotalRamBytes > 0L) {
                (safeTotalRamBytes.toDouble() / (4.0 * GIB)).coerceIn(0.25, 1.0)
            } else {
                1.0
            }
            val deviceRamRatio = if (isLowRamDevice) {
                minOf(baseDeviceRamRatio, 0.5)
            } else {
                baseDeviceRamRatio
            }
            val unifiedScale = minOf(heapRatio, deviceRamRatio)

            val textureDecoded = heapShare("textureDecodedCacheBytes", TextureFetcher.DEFAULT_MAX_DECODED_CACHE_BYTES)
            val textureMip = heapShare("textureMipCacheBytes", TextureFetcher.DEFAULT_MAX_MIP_CACHE_BYTES)
            val textureStagedRaw = heapShare("textureStagedRawBytes", TextureFetcher.DEFAULT_MAX_STAGED_RAW_BYTES)
            val meshRaw = heapShare("meshRawCacheBytes", MeshFetcher.DEFAULT_MAX_RAW_MESH_CACHE_BYTES)
            val meshDecoded = heapShare("meshDecodedCacheBytes", MeshFetcher.DEFAULT_MAX_DECODED_MESH_CACHE_BYTES)
            val meshDecodedEntries = (MeshFetcher.DEFAULT_MAX_DECODED_MESH_ENTRIES * heapRatio)
                .toInt()
                .coerceIn(24, MeshFetcher.DEFAULT_MAX_DECODED_MESH_ENTRIES)
            val meshPhysics = heapShare("meshPhysicsCacheBytes", MeshFetcher.DEFAULT_MAX_PHYSICS_MESH_CACHE_BYTES)
            val meshPhysicsEntries = (MeshFetcher.DEFAULT_MAX_PHYSICS_MESH_ENTRIES * heapRatio)
                .toInt()
                .coerceIn(8, MeshFetcher.DEFAULT_MAX_PHYSICS_MESH_ENTRIES)
            val material = heapShare("materialCacheBytes", MaterialFetcher.DEFAULT_MAX_MATERIAL_CACHE_BYTES)
            val sculpt = heapShare("sculptCacheBytes", SculptFetcher.DEFAULT_MAX_SCULPT_CACHE_BYTES)
            val anim = heapShare("animCacheBytes", AnimFetcher.DEFAULT_MAX_ANIM_CACHE_BYTES)
            val legacyMaterialBudgetBytes = heapShare(
                "legacyMaterialCacheBytes",
                LegacyMaterialFetcher.DEFAULT_MAX_CACHE_ENTRIES.toLong() * ESTIMATED_LEGACY_MATERIAL_ENTRY_BYTES,
            )
            val legacyMaterialEntries = minOf(
                (LegacyMaterialFetcher.DEFAULT_MAX_CACHE_ENTRIES * heapRatio).toInt(),
                (legacyMaterialBudgetBytes / ESTIMATED_LEGACY_MATERIAL_ENTRY_BYTES).toInt(),
            ).coerceIn(64, LegacyMaterialFetcher.DEFAULT_MAX_CACHE_ENTRIES)
            val backgroundPendingWrite = heapShare("backgroundPendingWriteBytes", BackgroundAssetCacheEngine.MAX_PENDING_WRITE_BYTES)
            val soundRaw = heapShare("soundRawCacheBytes", SoundFetcher.DEFAULT_MAX_CACHE_BYTES)
            val settingsAssets = heapShare("settingsAssetCacheBytes", SettingsAssetFetcher.DEFAULT_MAX_SETTINGS_CACHE_BYTES)
            val soundPcm = heapShare("soundPcmCacheBytes", DEFAULT_SOUND_PCM_CACHE_BYTES)
            val coilMem = heapShare("coilMemoryCacheBytes", DEFAULT_COIL_MEMORY_CACHE_BYTES)
            val mapTiles = heapShare("mapTileCacheBytes", DEFAULT_MAP_TILE_CACHE_BYTES)
            val localTextureMaxCap = if (isConstrainedTier || isConstrainedPhysicalRam || safeHeapBytes < HIGH_END_HEAP_THRESHOLD_BYTES) {
                LocalTextureRegistry.CONSTRAINED_MAX_TOTAL_BYTES
            } else {
                LocalTextureRegistry.DEFAULT_MAX_TOTAL_BYTES
            }
            val localTextures = heapShare("localTextureCacheBytes", localTextureMaxCap)
            val localMeshMaxCap = if (isConstrainedTier || isConstrainedPhysicalRam || safeHeapBytes < HIGH_END_HEAP_THRESHOLD_BYTES) {
                LocalMeshRegistry.CONSTRAINED_MAX_TOTAL_BYTES
            } else {
                LocalMeshRegistry.DEFAULT_MAX_TOTAL_BYTES
            }
            val localMeshes = heapShare("localMeshCacheBytes", localMeshMaxCap)

            val vramScale = (effVramMb.toDouble() / DEFAULT_VRAM_BUDGET_MB.toDouble()).coerceIn(0.25, 1.0)
            val minSharedFloorBytes = if (effectiveHeapBytes < 256L * MIB) 8L * MIB else 16L * MIB
            val maxSharedTex = heapShare("sharedTexturePoolBytes", RenderMemoryBudget.DEFAULT_MAX_TEXTURE_POOL_BYTES)
            val maxSharedGeom = heapShare("sharedGeometryPoolBytes", RenderMemoryBudget.DEFAULT_MAX_GEOMETRY_POOL_BYTES)
            val splitSpecularPackBytes = heapShare("splitSpecularPackCacheBytes", RenderMemoryBudget.DEFAULT_MAX_SPLIT_SPECULAR_PACK_BYTES)
            val splitSpecularPackEntries = (RenderMemoryBudget.DEFAULT_MAX_SPLIT_SPECULAR_PACK_ENTRIES * heapRatio)
                .toInt()
                .coerceIn(4, RenderMemoryBudget.DEFAULT_MAX_SPLIT_SPECULAR_PACK_ENTRIES)
            val splitTransmissionThicknessPackBytes = heapShare(
                "splitTransmissionThicknessPackCacheBytes",
                RenderMemoryBudget.DEFAULT_MAX_SPLIT_TRANSMISSION_THICKNESS_PACK_BYTES,
            )
            val splitTransmissionThicknessPackEntries =
                (RenderMemoryBudget.DEFAULT_MAX_SPLIT_TRANSMISSION_THICKNESS_PACK_ENTRIES * heapRatio)
                    .toInt()
                    .coerceIn(4, RenderMemoryBudget.DEFAULT_MAX_SPLIT_TRANSMISSION_THICKNESS_PACK_ENTRIES)
            val ormRepackPackBytes = heapShare(
                "ormRepackPackCacheBytes",
                RenderMemoryBudget.DEFAULT_MAX_ORM_REPACK_PACK_BYTES,
            )
            val ormRepackPackEntries = (RenderMemoryBudget.DEFAULT_MAX_ORM_REPACK_PACK_ENTRIES * heapRatio)
                .toInt()
                .coerceIn(4, RenderMemoryBudget.DEFAULT_MAX_ORM_REPACK_PACK_ENTRIES)
            val splitClearcoatPackBytes = heapShare(
                "splitClearcoatPackCacheBytes",
                RenderMemoryBudget.DEFAULT_MAX_SPLIT_CLEARCOAT_PACK_BYTES,
            )
            val splitClearcoatPackEntries = (RenderMemoryBudget.DEFAULT_MAX_SPLIT_CLEARCOAT_PACK_ENTRIES * heapRatio)
                .toInt()
                .coerceIn(4, RenderMemoryBudget.DEFAULT_MAX_SPLIT_CLEARCOAT_PACK_ENTRIES)
            val splitSheenPackBytes = heapShare(
                "splitSheenPackCacheBytes",
                RenderMemoryBudget.DEFAULT_MAX_SPLIT_SHEEN_PACK_BYTES,
            )
            val splitSheenPackEntries = (RenderMemoryBudget.DEFAULT_MAX_SPLIT_SHEEN_PACK_ENTRIES * heapRatio)
                .toInt()
                .coerceIn(4, RenderMemoryBudget.DEFAULT_MAX_SPLIT_SHEEN_PACK_ENTRIES)
            val clearcoatIridescencePackBytes = heapShare(
                "clearcoatIridescencePackCacheBytes",
                RenderMemoryBudget.DEFAULT_MAX_CLEARCOAT_IRIDESCENCE_PACK_BYTES,
            )
            val clearcoatIridescencePackEntries =
                (RenderMemoryBudget.DEFAULT_MAX_CLEARCOAT_IRIDESCENCE_PACK_ENTRIES * heapRatio)
                    .toInt()
                    .coerceIn(4, RenderMemoryBudget.DEFAULT_MAX_CLEARCOAT_IRIDESCENCE_PACK_ENTRIES)
            val diffuseTransmissionPackBytes = heapShare(
                "diffuseTransmissionPackCacheBytes",
                RenderMemoryBudget.DEFAULT_MAX_DIFFUSE_TRANSMISSION_PACK_BYTES,
            )
            val diffuseTransmissionPackEntries =
                (RenderMemoryBudget.DEFAULT_MAX_DIFFUSE_TRANSMISSION_PACK_ENTRIES * heapRatio)
                    .toInt()
                    .coerceIn(4, RenderMemoryBudget.DEFAULT_MAX_DIFFUSE_TRANSMISSION_PACK_ENTRIES)
            val sharedTexBytes = minOf(
                maxSharedTex,
                maxOf(minOf(minSharedFloorBytes, maxSharedTex), (maxSharedTex.toDouble() * vramScale).toLong()),
            ).coerceAtLeast(MIN_SUBSYSTEM_CACHE_BYTES)
            val sharedGeomBytes = minOf(
                maxSharedGeom,
                maxOf(minOf(minSharedFloorBytes, maxSharedGeom), (maxSharedGeom.toDouble() * vramScale).toLong()),
            ).coerceAtLeast(MIN_SUBSYSTEM_CACHE_BYTES)
            val sharedRiggedBytes = ((sharedGeomBytes * 3L) / 8L).coerceIn(
                minOf(2L * MIB, sharedGeomBytes),
                sharedGeomBytes,
            )

            // Scale off-heap native staging pools, Filament material pools, and GPU unified-RAM
            // caches using both heap and physical RAM ratios so LMK stays away on 2-3 GiB devices.
            val textureStagingBytes = (RenderMemoryBudget.DEFAULT_TEXTURE_STAGING_POOL_BYTES * unifiedScale)
                .toLong()
                .coerceIn(2L * MIB, RenderMemoryBudget.DEFAULT_TEXTURE_STAGING_POOL_BYTES)
            val textureStagingSlabBytes = minOf(
                RenderMemoryBudget.DEFAULT_TEXTURE_STAGING_SLAB_BYTES.toLong(),
                textureStagingBytes,
            ).toInt()
            val geometryScratchBytes = (RenderMemoryBudget.DEFAULT_GEOMETRY_SCRATCH_POOL_BYTES * unifiedScale)
                .toLong()
                .coerceIn(1L * MIB, RenderMemoryBudget.DEFAULT_GEOMETRY_SCRATCH_POOL_BYTES)
            val geometryScratchSlabBytes = minOf(
                RenderMemoryBudget.DEFAULT_GEOMETRY_SCRATCH_SLAB_BYTES.toLong(),
                geometryScratchBytes,
            ).toInt()

            val gpuTextureBytes = effVramMb * MIB
            val auxPbrGpu = resolveAuxiliaryPbrGpuBudget(
                deviceScale = unifiedScale,
                effVramMb = effVramMb,
                gpuTextureBudgetBytes = gpuTextureBytes,
                enforceAggregateCeiling = true,
            )
            val gpuSplitSpecularBytes = auxPbrGpu.splitSpecularBytes
            val gpuSplitSpecularEntries = auxPbrGpu.splitSpecularEntries
            val gpuSplitTransmissionThicknessBytes = auxPbrGpu.splitTransmissionThicknessBytes
            val gpuSplitTransmissionThicknessEntries = auxPbrGpu.splitTransmissionThicknessEntries
            val gpuOrmRepackBytes = auxPbrGpu.ormRepackBytes
            val gpuOrmRepackEntries = auxPbrGpu.ormRepackEntries
            val gpuSplitClearcoatBytes = auxPbrGpu.splitClearcoatBytes
            val gpuSplitClearcoatEntries = auxPbrGpu.splitClearcoatEntries
            val gpuSplitSheenBytes = auxPbrGpu.splitSheenBytes
            val gpuSplitSheenEntries = auxPbrGpu.splitSheenEntries
            val gpuClearcoatIridescenceBytes = auxPbrGpu.clearcoatIridescenceBytes
            val gpuClearcoatIridescenceEntries = auxPbrGpu.clearcoatIridescenceEntries
            val gpuDiffuseTransmissionBytes = auxPbrGpu.diffuseTransmissionBytes
            val gpuDiffuseTransmissionEntries = auxPbrGpu.diffuseTransmissionEntries
            val gpuPrimBytes = (RenderMemoryBudget.DEFAULT_MAX_PRIM_BYTES * unifiedScale)
                .toLong()
                .coerceIn(2L * MIB, RenderMemoryBudget.DEFAULT_MAX_PRIM_BYTES)
            val gpuFoliageBytes = (RenderMemoryBudget.DEFAULT_MAX_FOLIAGE_BYTES * unifiedScale)
                .toLong()
                .coerceIn(1L * MIB, RenderMemoryBudget.DEFAULT_MAX_FOLIAGE_BYTES)
            val gpuMeshBytes = (RenderMemoryBudget.DEFAULT_MAX_MESH_BYTES * unifiedScale)
                .toLong()
                .coerceIn(8L * MIB, RenderMemoryBudget.DEFAULT_MAX_MESH_BYTES)
            val gpuRiggedMeshBytes = (RenderMemoryBudget.DEFAULT_MAX_RIGGED_MESH_BYTES * unifiedScale)
                .toLong()
                .coerceIn(4L * MIB, RenderMemoryBudget.DEFAULT_MAX_RIGGED_MESH_BYTES)
            val gpuSculptBytes = (RenderMemoryBudget.DEFAULT_MAX_SCULPT_BYTES * unifiedScale)
                .toLong()
                .coerceIn(2L * MIB, RenderMemoryBudget.DEFAULT_MAX_SCULPT_BYTES)

            val gpuPrimEntries = (RenderMemoryBudget.DEFAULT_MAX_PRIM_ENTRIES * unifiedScale)
                .toInt()
                .coerceIn(64, RenderMemoryBudget.DEFAULT_MAX_PRIM_ENTRIES)
            val gpuFoliageEntries = (RenderMemoryBudget.DEFAULT_MAX_FOLIAGE_ENTRIES * unifiedScale)
                .toInt()
                .coerceIn(48, RenderMemoryBudget.DEFAULT_MAX_FOLIAGE_ENTRIES)
            val gpuMeshEntries = (RenderMemoryBudget.DEFAULT_MAX_MESH_ENTRIES * unifiedScale)
                .toInt()
                .coerceIn(96, RenderMemoryBudget.DEFAULT_MAX_MESH_ENTRIES)
            val gpuRiggedMeshEntries = (RenderMemoryBudget.DEFAULT_MAX_RIGGED_MESH_ENTRIES * unifiedScale)
                .toInt()
                .coerceIn(48, RenderMemoryBudget.DEFAULT_MAX_RIGGED_MESH_ENTRIES)
            val gpuSculptEntries = (RenderMemoryBudget.DEFAULT_MAX_SCULPT_ENTRIES * unifiedScale)
                .toInt()
                .coerceIn(48, RenderMemoryBudget.DEFAULT_MAX_SCULPT_ENTRIES)

            val maxUnlitMaterials = (RenderTierPolicy.STANDARD_MAX_UNLIT_INSTANCES * unifiedScale)
                .toInt()
                .coerceIn(64, RenderTierPolicy.STANDARD_MAX_UNLIT_INSTANCES)
            val maxLitMaterials = (RenderTierPolicy.STANDARD_MAX_LIT_INSTANCES * unifiedScale)
                .toInt()
                .coerceIn(64, RenderTierPolicy.STANDARD_MAX_LIT_INSTANCES)
            val maxLitMaskedMaterials = (RenderTierPolicy.STANDARD_MAX_LIT_MASKED_INSTANCES * unifiedScale)
                .toInt()
                .coerceIn(32, RenderTierPolicy.STANDARD_MAX_LIT_MASKED_INSTANCES)
            val maxLitBlendMaterials = (RenderTierPolicy.STANDARD_MAX_LIT_BLEND_INSTANCES * unifiedScale)
                .toInt()
                .coerceIn(32, RenderTierPolicy.STANDARD_MAX_LIT_BLEND_INSTANCES)

            return MemoryBudgetProfile(
                maxHeapBytes = safeHeapBytes,
                totalDeviceRamBytes = safeTotalRamBytes,
                vramBudgetMb = clampedVramMb,
                isLowRamDevice = isLowRamDevice,
                textureDecodedCacheBytes = textureDecoded,
                textureMipCacheBytes = textureMip,
                textureStagedRawBytes = textureStagedRaw,
                meshRawCacheBytes = meshRaw,
                meshDecodedCacheBytes = meshDecoded,
                meshDecodedCacheEntries = meshDecodedEntries,
                meshPhysicsCacheBytes = meshPhysics,
                meshPhysicsCacheEntries = meshPhysicsEntries,
                materialCacheBytes = material,
                sculptCacheBytes = sculpt,
                animCacheBytes = anim,
                legacyMaterialCacheEntries = legacyMaterialEntries,
                backgroundPendingWriteBytes = backgroundPendingWrite,
                soundRawCacheBytes = soundRaw,
                settingsAssetCacheBytes = settingsAssets,
                soundPcmCacheBytes = soundPcm,
                coilMemoryCacheBytes = coilMem,
                mapTileCacheBytes = mapTiles,
                localTextureCacheBytes = localTextures,
                localMeshCacheBytes = localMeshes,
                sharedTexturePoolBytes = sharedTexBytes,
                sharedGeometryPoolBytes = sharedGeomBytes,
                sharedRiggedGeometryPoolBytes = sharedRiggedBytes,
                splitSpecularPackCacheBytes = splitSpecularPackBytes,
                splitSpecularPackCacheEntries = splitSpecularPackEntries,
                splitTransmissionThicknessPackCacheBytes = splitTransmissionThicknessPackBytes,
                splitTransmissionThicknessPackCacheEntries = splitTransmissionThicknessPackEntries,
                ormRepackPackCacheBytes = ormRepackPackBytes,
                ormRepackPackCacheEntries = ormRepackPackEntries,
                splitClearcoatPackCacheBytes = splitClearcoatPackBytes,
                splitClearcoatPackCacheEntries = splitClearcoatPackEntries,
                splitSheenPackCacheBytes = splitSheenPackBytes,
                splitSheenPackCacheEntries = splitSheenPackEntries,
                clearcoatIridescencePackCacheBytes = clearcoatIridescencePackBytes,
                clearcoatIridescencePackCacheEntries = clearcoatIridescencePackEntries,
                diffuseTransmissionPackCacheBytes = diffuseTransmissionPackBytes,
                diffuseTransmissionPackCacheEntries = diffuseTransmissionPackEntries,
                textureStagingPoolBytes = textureStagingBytes,
                textureStagingSlabBytes = textureStagingSlabBytes,
                geometryScratchPoolBytes = geometryScratchBytes,
                geometryScratchSlabBytes = geometryScratchSlabBytes,
                gpuTextureBudgetBytes = gpuTextureBytes,
                gpuSplitSpecularCacheBytes = gpuSplitSpecularBytes,
                gpuSplitSpecularCacheEntries = gpuSplitSpecularEntries,
                gpuSplitTransmissionThicknessCacheBytes = gpuSplitTransmissionThicknessBytes,
                gpuSplitTransmissionThicknessCacheEntries = gpuSplitTransmissionThicknessEntries,
                gpuOrmRepackCacheBytes = gpuOrmRepackBytes,
                gpuOrmRepackCacheEntries = gpuOrmRepackEntries,
                gpuSplitClearcoatCacheBytes = gpuSplitClearcoatBytes,
                gpuSplitClearcoatCacheEntries = gpuSplitClearcoatEntries,
                gpuSplitSheenCacheBytes = gpuSplitSheenBytes,
                gpuSplitSheenCacheEntries = gpuSplitSheenEntries,
                gpuClearcoatIridescenceCacheBytes = gpuClearcoatIridescenceBytes,
                gpuClearcoatIridescenceCacheEntries = gpuClearcoatIridescenceEntries,
                gpuDiffuseTransmissionCacheBytes = gpuDiffuseTransmissionBytes,
                gpuDiffuseTransmissionCacheEntries = gpuDiffuseTransmissionEntries,
                gpuPrimCacheBytes = gpuPrimBytes,
                gpuPrimCacheEntries = gpuPrimEntries,
                gpuFoliageCacheBytes = gpuFoliageBytes,
                gpuFoliageCacheEntries = gpuFoliageEntries,
                gpuMeshCacheBytes = gpuMeshBytes,
                gpuMeshCacheEntries = gpuMeshEntries,
                gpuRiggedMeshCacheBytes = gpuRiggedMeshBytes,
                gpuRiggedMeshCacheEntries = gpuRiggedMeshEntries,
                gpuSculptCacheBytes = gpuSculptBytes,
                gpuSculptCacheEntries = gpuSculptEntries,
                maxUnlitMaterials = maxUnlitMaterials,
                maxLitMaterials = maxLitMaterials,
                maxLitMaskedMaterials = maxLitMaskedMaterials,
                maxLitBlendMaterials = maxLitBlendMaterials,
                deviceTier = deviceTier,
            )
        }

        private fun queryDeviceMemory(context: Context): Pair<Long, Boolean> = runCatching {
            val am = context.getSystemService(ActivityManager::class.java) ?: return@runCatching (0L to false)
            val info = ActivityManager.MemoryInfo()
            am.getMemoryInfo(info)
            info.totalMem.coerceAtLeast(0L) to am.isLowRamDevice
        }.getOrDefault(0L to false)
    }
}

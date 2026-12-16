package app.linkpoint.viewer.world.shared

import app.linkpoint.core.scene.MaterialFetcher
import app.linkpoint.core.scene.MeshFetcher
import app.linkpoint.core.scene.SculptFetcher
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.world.BoundedGpuGeometryCache
import app.linkpoint.viewer.world.Materials
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Runtime physical memory capability snapshot probed via Android's `ActivityManager`
 * (`MemoryInfo.totalMem` and `isLowRamDevice`).
 *
 * When [totalPhysicalRamBytes] is `0L` (e.g., pure JVM tests without an Android `Context`),
 * [RenderMemoryBudget.effectiveVramBudgetMb] falls back to the Java heap-based cap.
 */
data class DeviceMemoryProfile(
    val totalPhysicalRamBytes: Long,
    val isLowRamDevice: Boolean = false,
    val maxJavaHeapBytes: Long = Runtime.getRuntime().maxMemory(),
) {
    val totalPhysicalRamMb: Int
        get() = (totalPhysicalRamBytes / RenderMemoryBudget.BYTES_PER_MIB).toInt().coerceAtLeast(0)
}

/**
 * Unified, physical-RAM-aware memory budget policy deriving proportional limits for every
 * GPU, material, shared CPU, native staging, and core asset fetcher cache from the user's
 * VRAM budget (`64..1024` MiB).
 *
 * Anchored at `512 MiB` (High preset) so High, High-Ultra, and Ultra tiers on 6+ GB devices
 * preserve or exceed all prior default capacities while constrained heaps (`< 512 MiB`) delegate
 * CPU pool, fetcher, native staging, and GPU geometry limits to [MemoryBudgetProfile.forDevice]
 * so cumulative JVM heap caches stay at or below 55% of `maxJavaHeapBytes`.
 */
data class RenderMemoryBudget(
    val requestedVramBudgetMb: Int,
    val effectiveVramBudgetMb: Int,
    val gpuTextureBudgetBytes: Long,
    val maxPrimEntries: Int,
    val maxPrimBytes: Long,
    val maxMeshEntries: Int,
    val maxMeshBytes: Long,
    val maxRiggedMeshEntries: Int,
    val maxRiggedMeshBytes: Long,
    val maxSculptEntries: Int,
    val maxSculptBytes: Long,
    val maxUnlitMaterials: Int,
    val maxLitMaterials: Int,
    val maxLitMaskedMaterials: Int,
    val maxLitBlendMaterials: Int,
    val maxCpuTexturePoolBytes: Long,
    val maxCpuGeometryPoolBytes: Long,
    val maxRiggedGeometryPoolBytes: Long,
    val maxTextureStagingPoolBytes: Long,
    val maxTextureStagingSlabBytes: Int,
    val maxGeometryScratchPoolBytes: Long,
    val maxGeometryScratchSlabBytes: Int,
    val maxRawMeshCacheBytes: Long,
    val maxDecodedMeshEntries: Int,
    val maxDecodedMeshCacheBytes: Long,
    val maxMaterialCacheBytes: Long,
    val maxSculptCacheBytes: Long,
) {
    companion object {
        const val MIN_VRAM_BUDGET_MB: Int = 64
        const val MAX_VRAM_BUDGET_MB: Int = 1024
        const val DEFAULT_VRAM_BUDGET_MB: Int = 256
        const val REFERENCE_HIGH_VRAM_BUDGET_MB: Int = 512

        const val BYTES_PER_KIB: Long = 1024L
        const val BYTES_PER_MIB: Long = 1024L * 1024L

        private const val DEFAULT_TEXTURE_STAGING_BYTES: Long = 12L * BYTES_PER_MIB
        private const val DEFAULT_TEXTURE_STAGING_SLAB_BYTES: Int = 4 * 1024 * 1024
        private const val DEFAULT_GEOMETRY_SCRATCH_BYTES: Long = 8L * BYTES_PER_MIB
        private const val DEFAULT_GEOMETRY_SCRATCH_SLAB_BYTES: Int = 2 * 1024 * 1024

        // Physical RAM class thresholds (accounting for ~5-10% kernel/modem carve-out on Android).
        private const val RAM_CLASS_2GB_MAX_MB: Long = 2304L
        private const val RAM_CLASS_3GB_MAX_MB: Long = 3328L
        private const val RAM_CLASS_4GB_MAX_MB: Long = 4608L
        private const val RAM_CLASS_6GB_MAX_MB: Long = 6656L

        /** Safe Java-heap-derived VRAM ceiling (40% of [maxJavaHeapBytes], floored at [MIN_VRAM_BUDGET_MB]). */
        internal fun heapVramCeilingMb(maxJavaHeapBytes: Long): Int = (maxJavaHeapBytes / BYTES_PER_MIB * 2L / 5L).toInt().coerceAtLeast(MIN_VRAM_BUDGET_MB)

        /**
         * Safe effective VRAM budget ceiling (in MiB) derived from physical device RAM and
         * Android's low-RAM flag, immune to `android:largeHeap="true"` heap inflation.
         */
        fun physicalRamCeilingMb(
            totalPhysicalRamBytes: Long,
            isLowRamDevice: Boolean = false,
        ): Int {
            val ramMb = (totalPhysicalRamBytes / BYTES_PER_MIB).coerceAtLeast(0L)
            if (ramMb <= 0L) return if (isLowRamDevice) 128 else MAX_VRAM_BUDGET_MB
            val tierCap = when {
                ramMb <= RAM_CLASS_2GB_MAX_MB -> if (isLowRamDevice) 96 else 128
                ramMb <= RAM_CLASS_3GB_MAX_MB -> 192
                ramMb <= RAM_CLASS_4GB_MAX_MB -> 256
                ramMb <= RAM_CLASS_6GB_MAX_MB -> 768
                else -> MAX_VRAM_BUDGET_MB
            }
            return if (isLowRamDevice) minOf(tierCap, 128) else tierCap
        }

        /**
         * Resolve the effective VRAM budget in MiB (`64..1024`), clamping constrained heaps
         * (`< 512 MiB`) to the lower of 40% of [DeviceMemoryProfile.maxJavaHeapBytes] and the
         * physical RAM ceiling, while preserving physical-RAM-governed High/Ultra tiers on
         * high-end heaps (`>= 512 MiB`) and falling back to 40% of Java heap when physical RAM
         * is unavailable.
         */
        fun effectiveVramBudgetMb(
            requestedMb: Int,
            memoryProfile: DeviceMemoryProfile? = null,
        ): Int {
            val clamped = requestedMb.coerceIn(MIN_VRAM_BUDGET_MB, MAX_VRAM_BUDGET_MB)
            val rawHeapBytes = memoryProfile?.maxJavaHeapBytes ?: Runtime.getRuntime().maxMemory()
            val safeHeapBytes = if (rawHeapBytes > 0L) rawHeapBytes else MemoryBudgetProfile.HIGH_END_HEAP_THRESHOLD_BYTES
            val heapCapMb = heapVramCeilingMb(safeHeapBytes)
            val ceilingMb = if (memoryProfile != null && memoryProfile.totalPhysicalRamBytes > 0L) {
                val ramCapMb = physicalRamCeilingMb(
                    totalPhysicalRamBytes = memoryProfile.totalPhysicalRamBytes,
                    isLowRamDevice = memoryProfile.isLowRamDevice,
                )
                if (safeHeapBytes < MemoryBudgetProfile.HIGH_END_HEAP_THRESHOLD_BYTES) {
                    minOf(heapCapMb, ramCapMb)
                } else {
                    ramCapMb
                }
            } else {
                if (memoryProfile?.isLowRamDevice == true) minOf(heapCapMb, 128) else heapCapMb
            }
            return clamped.coerceAtMost(ceilingMb.coerceAtLeast(MIN_VRAM_BUDGET_MB))
        }

        /**
         * Compute the complete unified [RenderMemoryBudget] for [requestedMb] and optional [memoryProfile].
         */
        fun forVramBudgetMb(
            requestedMb: Int,
            memoryProfile: DeviceMemoryProfile? = null,
        ): RenderMemoryBudget {
            val clampedRequestedMb = requestedMb.coerceIn(MIN_VRAM_BUDGET_MB, MAX_VRAM_BUDGET_MB)
            val rawHeapBytes = memoryProfile?.maxJavaHeapBytes ?: Runtime.getRuntime().maxMemory()
            val safeHeapBytes = if (rawHeapBytes > 0L) rawHeapBytes else MemoryBudgetProfile.HIGH_END_HEAP_THRESHOLD_BYTES
            val effectiveMb = effectiveVramBudgetMb(clampedRequestedMb, memoryProfile)
            val scale = effectiveMb.toDouble() / REFERENCE_HIGH_VRAM_BUDGET_MB.toDouble()

            if (safeHeapBytes < MemoryBudgetProfile.HIGH_END_HEAP_THRESHOLD_BYTES) {
                val budgetProfile = MemoryBudgetProfile.forDevice(
                    maxHeapBytes = safeHeapBytes,
                    totalDeviceRamBytes = memoryProfile?.totalPhysicalRamBytes ?: 0L,
                    vramBudgetMb = clampedRequestedMb,
                    isLowRamDevice = memoryProfile?.isLowRamDevice ?: false,
                )
                val maxTextureStagingSlabBytes = minOf(
                    DEFAULT_TEXTURE_STAGING_SLAB_BYTES.toLong(),
                    budgetProfile.textureStagingPoolBytes,
                ).toInt()
                val maxGeometryScratchSlabBytes = minOf(
                    DEFAULT_GEOMETRY_SCRATCH_SLAB_BYTES.toLong(),
                    budgetProfile.geometryScratchPoolBytes,
                ).toInt()
                return RenderMemoryBudget(
                    requestedVramBudgetMb = clampedRequestedMb,
                    effectiveVramBudgetMb = effectiveMb,
                    gpuTextureBudgetBytes = budgetProfile.gpuTextureBudgetBytes,
                    maxPrimEntries = budgetProfile.gpuPrimCacheEntries,
                    maxPrimBytes = budgetProfile.gpuPrimCacheBytes,
                    maxMeshEntries = budgetProfile.gpuMeshCacheEntries,
                    maxMeshBytes = budgetProfile.gpuMeshCacheBytes,
                    maxRiggedMeshEntries = budgetProfile.gpuRiggedMeshCacheEntries,
                    maxRiggedMeshBytes = budgetProfile.gpuRiggedMeshCacheBytes,
                    maxSculptEntries = budgetProfile.gpuSculptCacheEntries,
                    maxSculptBytes = budgetProfile.gpuSculptCacheBytes,
                    maxUnlitMaterials = scaleInt(
                        reference = Materials.DEFAULT_MAX_UNLIT_INSTANCES,
                        scale = scale,
                        minValue = 64,
                        maxValue = 1024,
                    ),
                    maxLitMaterials = scaleInt(
                        reference = Materials.DEFAULT_MAX_LIT_INSTANCES,
                        scale = scale,
                        minValue = 64,
                        maxValue = 1024,
                    ),
                    maxLitMaskedMaterials = scaleInt(
                        reference = Materials.DEFAULT_MAX_LIT_MASKED_INSTANCES,
                        scale = scale,
                        minValue = 32,
                        maxValue = 512,
                    ),
                    maxLitBlendMaterials = scaleInt(
                        reference = Materials.DEFAULT_MAX_LIT_BLEND_INSTANCES,
                        scale = scale,
                        minValue = 32,
                        maxValue = 512,
                    ),
                    maxCpuTexturePoolBytes = budgetProfile.sharedTexturePoolBytes,
                    maxCpuGeometryPoolBytes = budgetProfile.sharedGeometryPoolBytes,
                    maxRiggedGeometryPoolBytes = budgetProfile.sharedRiggedGeometryPoolBytes,
                    maxTextureStagingPoolBytes = budgetProfile.textureStagingPoolBytes,
                    maxTextureStagingSlabBytes = maxTextureStagingSlabBytes,
                    maxGeometryScratchPoolBytes = budgetProfile.geometryScratchPoolBytes,
                    maxGeometryScratchSlabBytes = maxGeometryScratchSlabBytes,
                    maxRawMeshCacheBytes = budgetProfile.meshRawCacheBytes,
                    maxDecodedMeshEntries = scaleInt(
                        reference = MeshFetcher.DEFAULT_MAX_DECODED_MESH_ENTRIES,
                        scale = scale,
                        minValue = 24,
                        maxValue = 384,
                    ),
                    maxDecodedMeshCacheBytes = budgetProfile.meshDecodedCacheBytes,
                    maxMaterialCacheBytes = budgetProfile.materialCacheBytes,
                    maxSculptCacheBytes = budgetProfile.sculptCacheBytes,
                )
            }

            val maxTextureStagingPoolBytes = scaleBytes(
                reference = DEFAULT_TEXTURE_STAGING_BYTES,
                scale = scale,
                minBytes = 2L * BYTES_PER_MIB,
                maxBytes = 24L * BYTES_PER_MIB,
            )
            val maxTextureStagingSlabBytes = minOf(
                DEFAULT_TEXTURE_STAGING_SLAB_BYTES.toLong(),
                maxTextureStagingPoolBytes,
            ).toInt()

            val maxGeometryScratchPoolBytes = scaleBytes(
                reference = DEFAULT_GEOMETRY_SCRATCH_BYTES,
                scale = scale,
                minBytes = 1L * BYTES_PER_MIB,
                maxBytes = 16L * BYTES_PER_MIB,
            )
            val maxGeometryScratchSlabBytes = minOf(
                DEFAULT_GEOMETRY_SCRATCH_SLAB_BYTES.toLong(),
                maxGeometryScratchPoolBytes,
            ).toInt()

            return RenderMemoryBudget(
                requestedVramBudgetMb = clampedRequestedMb,
                effectiveVramBudgetMb = effectiveMb,
                gpuTextureBudgetBytes = effectiveMb.toLong() * BYTES_PER_MIB,
                maxPrimEntries = scaleInt(
                    reference = BoundedGpuGeometryCache.DEFAULT_MAX_PRIM_ENTRIES,
                    scale = scale,
                    minValue = 64,
                    maxValue = 768,
                ),
                maxPrimBytes = scaleBytes(
                    reference = BoundedGpuGeometryCache.DEFAULT_MAX_PRIM_BYTES,
                    scale = scale,
                    minBytes = 1L * BYTES_PER_MIB,
                    maxBytes = 16L * BYTES_PER_MIB,
                ),
                maxMeshEntries = scaleInt(
                    reference = BoundedGpuGeometryCache.DEFAULT_MAX_MESH_ENTRIES,
                    scale = scale,
                    minValue = 64,
                    maxValue = 1024,
                ),
                maxMeshBytes = scaleBytes(
                    reference = BoundedGpuGeometryCache.DEFAULT_MAX_MESH_BYTES,
                    scale = scale,
                    minBytes = 4L * BYTES_PER_MIB,
                    maxBytes = 64L * BYTES_PER_MIB,
                ),
                maxRiggedMeshEntries = scaleInt(
                    reference = BoundedGpuGeometryCache.DEFAULT_MAX_RIGGED_MESH_ENTRIES,
                    scale = scale,
                    minValue = 32,
                    maxValue = 512,
                ),
                maxRiggedMeshBytes = scaleBytes(
                    reference = BoundedGpuGeometryCache.DEFAULT_MAX_RIGGED_MESH_BYTES,
                    scale = scale,
                    minBytes = 4L * BYTES_PER_MIB,
                    maxBytes = 48L * BYTES_PER_MIB,
                ),
                maxSculptEntries = scaleInt(
                    reference = BoundedGpuGeometryCache.DEFAULT_MAX_SCULPT_ENTRIES,
                    scale = scale,
                    minValue = 24,
                    maxValue = 384,
                ),
                maxSculptBytes = scaleBytes(
                    reference = BoundedGpuGeometryCache.DEFAULT_MAX_SCULPT_BYTES,
                    scale = scale,
                    minBytes = 1L * BYTES_PER_MIB,
                    maxBytes = 16L * BYTES_PER_MIB,
                ),
                maxUnlitMaterials = scaleInt(
                    reference = Materials.DEFAULT_MAX_UNLIT_INSTANCES,
                    scale = scale,
                    minValue = 64,
                    maxValue = 1024,
                ),
                maxLitMaterials = scaleInt(
                    reference = Materials.DEFAULT_MAX_LIT_INSTANCES,
                    scale = scale,
                    minValue = 64,
                    maxValue = 1024,
                ),
                maxLitMaskedMaterials = scaleInt(
                    reference = Materials.DEFAULT_MAX_LIT_MASKED_INSTANCES,
                    scale = scale,
                    minValue = 32,
                    maxValue = 512,
                ),
                maxLitBlendMaterials = scaleInt(
                    reference = Materials.DEFAULT_MAX_LIT_BLEND_INSTANCES,
                    scale = scale,
                    minValue = 32,
                    maxValue = 512,
                ),
                maxCpuTexturePoolBytes = scaleBytes(
                    reference = SharedRenderResourcePool.DEFAULT_MAX_TEXTURE_POOL_BYTES,
                    scale = scale,
                    minBytes = 16L * BYTES_PER_MIB,
                    maxBytes = 256L * BYTES_PER_MIB,
                ),
                maxCpuGeometryPoolBytes = scaleBytes(
                    reference = SharedRenderResourcePool.DEFAULT_MAX_GEOMETRY_POOL_BYTES,
                    scale = scale,
                    minBytes = 12L * BYTES_PER_MIB,
                    maxBytes = 192L * BYTES_PER_MIB,
                ),
                maxRiggedGeometryPoolBytes = scaleBytes(
                    reference = SharedRenderResourcePool.DEFAULT_MAX_RIGGED_GEOMETRY_POOL_BYTES,
                    scale = scale,
                    minBytes = 4L * BYTES_PER_MIB,
                    maxBytes = 48L * BYTES_PER_MIB,
                ),
                maxTextureStagingPoolBytes = maxTextureStagingPoolBytes,
                maxTextureStagingSlabBytes = maxTextureStagingSlabBytes,
                maxGeometryScratchPoolBytes = maxGeometryScratchPoolBytes,
                maxGeometryScratchSlabBytes = maxGeometryScratchSlabBytes,
                maxRawMeshCacheBytes = scaleBytes(
                    reference = MeshFetcher.DEFAULT_MAX_RAW_MESH_CACHE_BYTES,
                    scale = scale,
                    minBytes = 2L * BYTES_PER_MIB,
                    maxBytes = 24L * BYTES_PER_MIB,
                ),
                maxDecodedMeshEntries = scaleInt(
                    reference = MeshFetcher.DEFAULT_MAX_DECODED_MESH_ENTRIES,
                    scale = scale,
                    minValue = 24,
                    maxValue = 384,
                ),
                maxDecodedMeshCacheBytes = scaleBytes(
                    reference = MeshFetcher.DEFAULT_MAX_DECODED_MESH_CACHE_BYTES,
                    scale = scale,
                    minBytes = 4L * BYTES_PER_MIB,
                    maxBytes = 64L * BYTES_PER_MIB,
                ),
                maxMaterialCacheBytes = scaleBytes(
                    reference = MaterialFetcher.DEFAULT_MAX_MATERIAL_CACHE_BYTES,
                    scale = scale,
                    minBytes = 512L * BYTES_PER_KIB,
                    maxBytes = 8L * BYTES_PER_MIB,
                ),
                maxSculptCacheBytes = scaleBytes(
                    reference = SculptFetcher.DEFAULT_MAX_SCULPT_CACHE_BYTES,
                    scale = scale,
                    minBytes = 512L * BYTES_PER_KIB,
                    maxBytes = 8L * BYTES_PER_MIB,
                ),
            )
        }

        private fun scaleInt(
            reference: Int,
            scale: Double,
            minValue: Int,
            maxValue: Int,
        ): Int = (reference.toDouble() * scale).roundToInt().coerceIn(minValue, maxValue)

        private fun scaleBytes(
            reference: Long,
            scale: Double,
            minBytes: Long,
            maxBytes: Long,
        ): Long = (reference.toDouble() * scale).roundToLong().coerceIn(minBytes, maxBytes)
    }
}

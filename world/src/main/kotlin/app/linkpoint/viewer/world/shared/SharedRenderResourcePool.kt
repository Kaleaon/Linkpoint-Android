package app.linkpoint.viewer.world.shared

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.PlanarUvCacheKey
import app.linkpoint.core.scene.PredictiveTextureUsageHint
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.world.NativeBufferPool
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Effective VRAM budget delegated to [RenderMemoryBudget.effectiveVramBudgetMb] so all callers
 * resolve identical physical-RAM and heap-aware ceilings from a single canonical table.
 */
fun effectiveVramBudgetMb(
    requestedMb: Int,
    maxHeapBytes: Long,
    totalMemBytes: Long = 0L,
    isLowRamDevice: Boolean = false,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
): Int = RenderMemoryBudget.effectiveVramBudgetMb(
    requestedMb = requestedMb,
    memoryProfile = DeviceMemoryProfile(
        totalPhysicalRamBytes = totalMemBytes,
        isLowRamDevice = isLowRamDevice,
        maxJavaHeapBytes = maxHeapBytes,
    ),
    deviceTier = deviceTier,
)

/**
 * Physical-RAM-aware effective VRAM budget: uses [DeviceMemoryProfile.totalPhysicalRamBytes]
 * and [DeviceMemoryProfile.isLowRamDevice] when available so `android:largeHeap="true"` cannot
 * inflate low-RAM devices past safe LMK ceilings.
 */
fun effectiveVramBudgetMb(
    requestedMb: Int,
    memoryProfile: DeviceMemoryProfile?,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
): Int = RenderMemoryBudget.effectiveVramBudgetMb(
    requestedMb = requestedMb,
    memoryProfile = memoryProfile,
    deviceTier = deviceTier,
)

/**
 * Backend-agnostic lookup key for tessellated/decoded geometry shared across Filament and OpenGL ES.
 */
sealed interface SharedGeometryKey {
    data class Prim(
        val params: PrimParams,
        val mirrorMask: Int,
        val detail: Int = 24,
        val planarKey: PlanarUvCacheKey? = null,
    ) : SharedGeometryKey
    data class Foliage(
        val pcode: Int,
        val species: Int,
        val detailTier: Int,
        val mirrorMask: Int = 0,
        val terrainKey: Long = 0L,
    ) : SharedGeometryKey
    data class Mesh(
        val assetId: UUID,
        val lod: String,
        val mirrorMask: Int,
        val planarKey: PlanarUvCacheKey? = null,
    ) : SharedGeometryKey
    data class Sculpt(
        val assetId: UUID,
        val type: Int,
        val mirrorMask: Int,
        val gridSize: Int = 32,
        val planarKey: PlanarUvCacheKey? = null,
    ) : SharedGeometryKey
    data class RiggedMesh(
        val assetId: UUID,
        val lod: String,
        val maxBoneIndex: Int,
        val maxBonesLimit: Int = 255,
        val meshLevelCompacted: Boolean = false,
    ) : SharedGeometryKey {
        companion object {
            val AVATAR_BODY_MESH_ASSET_ID: UUID = UUID.fromString("00000000-0000-4000-8000-0000a0a7a700")
            const val AVATAR_BODY_LOD: String = "body"
        }
    }
    data object AvatarJellyDollSilhouette : SharedGeometryKey
}

/**
 * Pre-packed OpenGL ES vertex + index buffers stored in direct native-order [ByteBuffer]s so
 * swapping back to [app.linkpoint.viewer.world.gles.GlesWorldRenderer] uploads directly via
 * `glBufferData` without re-packing attributes or rebuilding bounds.
 *
 * Always call `.duplicate().order(ByteOrder.nativeOrder())` before uploading from [vertexBuffer]
 * or [indexBuffer] so concurrent/repeated reads never mutate shared buffer cursors.
 */
class PackedGlesMeshFace(
    val faceIndex: Int,
    val vertexCount: Int,
    val indexCount: Int,
    val isRigged: Boolean,
    val useUintIndices: Boolean,
    val vertexBuffer: ByteBuffer,
    val indexBuffer: ByteBuffer,
    val boundsCenter: Vec3,
    val boundsHalfExtents: Vec3,
) {
    val byteSize: Long =
        vertexBuffer.capacity().toLong() + indexBuffer.capacity().toLong() + PACKED_OBJECT_OVERHEAD_BYTES

    private companion object {
        const val PACKED_OBJECT_OVERHEAD_BYTES = 96L
    }
}

/**
 * Pre-packed Filament vertex (+ tangent quaternion), optional skinning stream, and index buffers
 * stored in direct native-order [ByteBuffer]s so swapping back to
 * [app.linkpoint.viewer.world.WorldRenderer] uploads directly without re-running `SurfaceOrientation`
 * or re-packing vertex attributes.
 *
 * Always call `.duplicate().order(ByteOrder.nativeOrder())` before passing buffers to Filament's
 * async `setBufferAt` / `setBuffer` APIs so shared cursors remain untouched while commands drain.
 */
class PackedFilamentMeshFace(
    val faceIndex: Int,
    val vertexCount: Int,
    val indexCount: Int,
    val isGpuSkinned: Boolean,
    val useUintIndices: Boolean,
    val vertexBuffer: ByteBuffer,
    val skinBuffer: ByteBuffer?,
    val indexBuffer: ByteBuffer,
    val boundsCenter: FloatArray,
    val boundsHalfExtents: FloatArray,
    val vertexLayout: FilamentVertexLayout = FilamentVertexLayout.FLOAT,
) {
    val byteSize: Long =
        vertexBuffer.capacity().toLong() +
            (skinBuffer?.capacity()?.toLong() ?: 0L) +
            indexBuffer.capacity().toLong() +
            PACKED_OBJECT_OVERHEAD_BYTES

    private companion object {
        const val PACKED_OBJECT_OVERHEAD_BYTES = 112L
    }
}

/** Pixel format of pre-packed top-down Filament upload buffers stored on [SharedTextureEntry]. */
enum class PreparedFilamentPixelFormat {
    RGBA8,
    RGB565,
}

/**
 * Off-thread prepared top-down Filament upload buffers (either a single level-0 slab or a full
 * sRGB-correct CPU mip chain down to 1x1) stored on [SharedTextureEntry] alongside the canonical
 * bottom-up [TextureData] used by OpenGL ES.
 */
class PreparedFilamentTexture(
    val format: PreparedFilamentPixelFormat,
    val levels: List<ByteArray>,
    val isCompactedRgb565: Boolean,
    val hasFullMipChain: Boolean,
    val isSrgbMipped: Boolean,
) {
    val byteSize: Long = levels.sumOf { it.size.toLong() } + PREPARED_OBJECT_OVERHEAD_BYTES

    private companion object {
        const val PREPARED_OBJECT_OVERHEAD_BYTES = 96L
    }
}

/** Composite lookup key for CPU-pooled and streaming textures isolated by semantic [TextureUsage]. */
data class SharedTextureKey(
    val id: UUID,
    val usage: TextureUsage,
)

/** Pooled decoded texture entry held transiently until GPU upload (or across an explicit backend swap pin). */
class SharedTextureEntry internal constructor(
    val id: UUID,
    val data: TextureData,
    val dataBytes: Long,
    internal var filamentPrepared: PreparedFilamentTexture? = null,
) {
    val key: SharedTextureKey
        get() = SharedTextureKey(id, data.usage)

    internal var filamentPreparedBytes: Long = filamentPrepared?.byteSize ?: 0L

    internal val totalBytes: Long
        get() = dataBytes + filamentPreparedBytes

    fun currentFilamentPrepared(): PreparedFilamentTexture? = filamentPrepared
}

/** Pooled geometry + optional backend-specific pre-packed direct buffer slabs. */
class SharedGeometryEntry internal constructor(
    val key: SharedGeometryKey,
    val faces: List<MeshFace>,
    val cpuBytes: Long,
    internal var glesPacked: List<PackedGlesMeshFace>? = null,
    internal var filamentPacked: List<PackedFilamentMeshFace>? = null,
) {
    internal var glesPackedBytes: Long = glesPacked?.sumOf { it.byteSize } ?: 0L
    internal var filamentPackedBytes: Long = filamentPacked?.sumOf { it.byteSize } ?: 0L

    internal val totalBytes: Long
        get() = cpuBytes + glesPackedBytes + filamentPackedBytes

    fun currentGlesPacked(): List<PackedGlesMeshFace>? = glesPacked

    fun currentFilamentPacked(): List<PackedFilamentMeshFace>? = filamentPacked
}

/** Snapshot of shared pool residency and hit/miss counters for diagnostics & tests. */
data class SharedRenderPoolStats(
    val textureEntries: Int,
    val texturePoolBytes: Long,
    val textureBudgetBytes: Long,
    val textureHits: Long,
    val textureMisses: Long,
    val geometryEntries: Int,
    val geometryPoolBytes: Long,
    val geometryBudgetBytes: Long,
    val geometryHits: Long,
    val geometryMisses: Long,
    val packedHits: Long,
    val streamingQueued: Int = 0,
    val streamingActive: Int = 0,
    val readyForGpuCount: Int = 0,
    val readyForGpuBytes: Long = 0L,
    val asyncStreamsCompleted: Long = 0L,
    val asyncPrefetchesCompleted: Long = 0L,
    val failedStreams: Long = 0L,
    val workerPoolCoreSize: Int = 0,
    val workerPoolMaxSize: Int = 0,
)

/**
 * Session-scoped, thread-safe, byte-bounded LRU pool of decoded textures, tessellated/mirrored
 * CPU geometry, pre-packed per-backend direct vertex/index buffer slabs, and reusable native
 * staging buffers.
 *
 * Persisted across `RenderEngineBackend.FILAMENT <-> RenderEngineBackend.OPENGL_ES` swaps so
 * toggling render engines (or triggering auto-fallback) rebuilds the active 3D scene straight
 * from RAM without hitting disk caches, re-decoding JPEG2000 codestreams, re-parsing `.llm`
 * meshes, re-tessellating prims/sculpts, or re-packing vertex attributes.
 */
class SharedRenderResourcePool(
    maxTexturePoolBytes: Long = DEFAULT_MAX_TEXTURE_POOL_BYTES,
    maxGeometryPoolBytes: Long = DEFAULT_MAX_GEOMETRY_POOL_BYTES,
    maxRiggedGeometryPoolBytes: Long = DEFAULT_MAX_RIGGED_GEOMETRY_POOL_BYTES,
    maxTextureStagingPoolBytes: Long = DEFAULT_TEXTURE_STAGING_POOL_BYTES,
    maxGeometryScratchPoolBytes: Long = DEFAULT_GEOMETRY_SCRATCH_POOL_BYTES,
    totalMemBytes: Long = 0L,
    isLowRamDevice: Boolean = false,
    streamerWorkerExecutor: ExecutorService? = null,
) {
    private val textureLock = Any()
    private val geometryLock = Any()
    private val backendSwapPinDepth = AtomicInteger(0)
    private val textureEpoch = AtomicLong(0L)

    // The null UUID is the "no texture / no asset" sentinel: it must never
    // become a pooled entry that later no-texture faces / no-asset meshes
    // would be served. Puts return an unstored candidate (non-null API);
    // gets/peeks/requests fail closed. Removal paths stay unguarded so a
    // legacy poisoned entry can still be cleaned up.
    private fun isNullUuid(id: UUID): Boolean = id.mostSignificantBits == 0L && id.leastSignificantBits == 0L

    // Bakes-on-Mesh sentinel ids name a baked avatar slot, never a fetchable
    // asset: texture paths fail closed for them exactly like the null UUID.
    // Blank/invisible stay fetchable.
    private fun isNonFetchableTextureId(id: UUID): Boolean = isNullUuid(id) || AvatarTextureSlots.isBomSentinel(id)

    // Geometry asset ids follow the same rule (mesh/sculpt fetchers already
    // refuse BoM ids): a sentinel-keyed Mesh/Sculpt/RiggedMesh entry must
    // never pool or be served. Prim/Foliage keys carry no asset id.
    private fun isNonFetchableGeometryKey(key: SharedGeometryKey): Boolean = when (key) {
        is SharedGeometryKey.Mesh -> isNonFetchableTextureId(key.assetId)
        is SharedGeometryKey.Sculpt -> isNonFetchableTextureId(key.assetId)
        is SharedGeometryKey.RiggedMesh -> isNonFetchableTextureId(key.assetId)
        is SharedGeometryKey.Prim -> false
        is SharedGeometryKey.Foliage -> false
        SharedGeometryKey.AvatarJellyDollSilhouette -> false
    }

    private val workerConcurrencyLock = Any()
    private var powerConstrainedWorkerCap: Int? = null

    /** Shared worker permit limiter bounding combined concurrent CPU split-pack jobs across caches. */
    internal val splitPackWorkerPermitLimiter: SplitPackWorkerPermitLimiter = SplitPackWorkerPermitLimiter(
        initialMaxConcurrentWorkers = SharedTextureStreamer.workerCountForDeviceTier(
            if (isLowRamDevice) DeviceTier.CONSTRAINED else DeviceTier.STANDARD,
        ),
    )

    /** Shared bounded LRU background cache for CPU-packed split `KHR_materials_specular` textures. */
    val splitSpecularPackCache: SplitSpecularPackCache = SplitSpecularPackCache(
        workerPermitLimiter = splitPackWorkerPermitLimiter,
    )

    /** Shared bounded LRU background cache for CPU-packed split `KHR_materials_clearcoat` RG8 textures. */
    val splitClearcoatPackCache: SplitClearcoatPackCache = SplitClearcoatPackCache(
        workerPermitLimiter = splitPackWorkerPermitLimiter,
    )

    /** Shared bounded LRU background cache for CPU-packed split `KHR_materials_sheen` RGBA8 textures. */
    val splitSheenPackCache: SplitSheenPackCache = SplitSheenPackCache(
        workerPermitLimiter = splitPackWorkerPermitLimiter,
    )

    /** Shared bounded LRU background cache for CPU-packed linear RG transmission/thickness textures. */
    val splitTransmissionThicknessPackCache: SplitTransmissionThicknessPackCache = SplitTransmissionThicknessPackCache(
        workerPermitLimiter = splitPackWorkerPermitLimiter,
    )

    /** Shared bounded LRU background cache for CPU-repacked linear RGBA8 ORM textures. */
    val ormRepackPackCache: OrmRepackCache = OrmRepackCache(
        workerPermitLimiter = splitPackWorkerPermitLimiter,
    )

    /** Shared bounded LRU background cache for CPU-packed linear RG8/RGBA8 clearcoat+iridescence textures. */
    val clearcoatIridescencePackCache: ClearcoatIridescencePackCache = ClearcoatIridescencePackCache(
        workerPermitLimiter = splitPackWorkerPermitLimiter,
    )

    /** Shared bounded LRU background cache for CPU-packed sRGB RGB + linear A diffuse transmission textures. */
    val diffuseTransmissionPackCache: DiffuseTransmissionPackCache = DiffuseTransmissionPackCache(
        workerPermitLimiter = splitPackWorkerPermitLimiter,
    )

    @Volatile
    private var _syntheticPbrCompressionConfig: SyntheticPbrPackCompressionConfig =
        SyntheticPbrPackCompressionConfig.UNCOMPRESSED

    /** Active compression target configuration for all seven shared synthetic PBR CPU repack caches. */
    val syntheticPbrCompressionConfig: SyntheticPbrPackCompressionConfig
        get() = _syntheticPbrCompressionConfig

    /**
     * Configures hardware block compression targets across all seven shared synthetic PBR CPU
     * repack caches. Any cache whose effective output pixel format changes immediately clears its
     * cached entries and cancels stale in-flight jobs so backend swaps between Filament and
     * OpenGL ES never cross-contaminate compressed and uncompressed entries.
     */
    fun configureSyntheticPbrCompression(config: SyntheticPbrPackCompressionConfig) {
        _syntheticPbrCompressionConfig = config
        splitSpecularPackCache.configureCompression(config.srgbFormat, config.blockCompressor)
        splitSheenPackCache.configureCompression(config.srgbFormat, config.blockCompressor)
        diffuseTransmissionPackCache.configureCompression(config.srgbFormat, config.blockCompressor)
        ormRepackPackCache.configureCompression(config.linearFormat, config.blockCompressor)
        splitClearcoatPackCache.configureCompression(config.linearRgFormat, config.blockCompressor)
        splitTransmissionThicknessPackCache.configureCompression(config.linearRgFormat, config.blockCompressor)
        clearcoatIridescencePackCache.configureCompression(config.linearFormat, config.blockCompressor)
    }

    internal fun currentTextureEpoch(): Long = textureEpoch.get()

    internal fun advanceTextureEpoch(): Long = synchronized(textureLock) {
        textureEpoch.incrementAndGet()
    }

    @Volatile private var deviceTotalMemBytes: Long = totalMemBytes.coerceAtLeast(0L)

    @Volatile private var deviceIsLowRam: Boolean = isLowRamDevice

    /** Record physical device RAM metadata so [updateVramBudgetMb] enforces physical RAM caps. */
    fun configureDeviceMemory(totalMemBytes: Long, isLowRamDevice: Boolean) {
        deviceTotalMemBytes = totalMemBytes.coerceAtLeast(0L)
        deviceIsLowRam = isLowRamDevice
    }

    @Volatile var maxTexturePoolBytes: Long = maxTexturePoolBytes.coerceAtLeast(MIN_POOL_BYTES)
        private set

    @Volatile var maxGeometryPoolBytes: Long = maxGeometryPoolBytes.coerceAtLeast(MIN_POOL_BYTES)
        private set

    @Volatile var maxRiggedGeometryPoolBytes: Long = maxRiggedGeometryPoolBytes.coerceAtLeast(MIN_POOL_BYTES)
        private set

    /** True while an explicit backend swap pin is active and uploaded CPU/packed entries must stay resident. */
    val isBackendSwapPinned: Boolean
        get() = backendSwapPinDepth.get() > 0

    /** Pin decoded textures and packed geometry in RAM across an explicit backend swap. */
    fun beginBackendSwapPin() {
        backendSwapPinDepth.incrementAndGet()
    }

    /** Release a backend swap pin previously acquired via [beginBackendSwapPin]. */
    fun endBackendSwapPin() {
        backendSwapPinDepth.updateAndGet { depth -> (depth - 1).coerceAtLeast(0) }
    }

    private val textureLru = LinkedHashMap<SharedTextureKey, SharedTextureEntry>(128, 0.75f, true)
    private var _texturePoolBytes: Long = 0L

    private val geometryLru = LinkedHashMap<SharedGeometryKey, SharedGeometryEntry>(128, 0.75f, true)
    private var _geometryPoolBytes: Long = 0L

    private var _textureHits = 0L
    private var _textureMisses = 0L
    private var _geometryHits = 0L
    private var _geometryMisses = 0L
    private var _packedHits = 0L

    /** Shared direct-buffer staging pool for texture uploads (OpenGL ES & Filament). */
    val textureStagingPool = NativeBufferPool(
        minSlabBytes = 4 * 1024,
        maxRetainedSlabBytes = DEFAULT_TEXTURE_STAGING_SLAB_BYTES,
        maxTotalRetainedBytes = maxTextureStagingPoolBytes,
    )

    /** Shared direct-buffer scratch pool for `SurfaceOrientation` tangent packing & vertex staging. */
    val geometryScratchPool = NativeBufferPool(
        minSlabBytes = 4 * 1024,
        maxRetainedSlabBytes = DEFAULT_GEOMETRY_SCRATCH_SLAB_BYTES,
        maxTotalRetainedBytes = maxGeometryScratchPoolBytes,
    )

    /** Asynchronous texture streaming & priority pre-fetching coordinator shared across backends. */
    val textureStreamer = if (streamerWorkerExecutor != null) {
        SharedTextureStreamer(this, workerExecutor = streamerWorkerExecutor, ownsExecutor = false)
    } else if (isLowRamDevice) {
        SharedTextureStreamer(
            this,
            workerExecutor = SharedTextureStreamer.createWorkerExecutor(
                SharedTextureStreamer.workerCountForDeviceTier(DeviceTier.CONSTRAINED),
            ),
            ownsExecutor = true,
        )
    } else {
        SharedTextureStreamer(this)
    }

    val textureCount: Int get() = synchronized(textureLock) { textureLru.size }
    val texturePoolBytes: Long get() = synchronized(textureLock) { _texturePoolBytes }
    val geometryCount: Int get() = synchronized(geometryLock) { geometryLru.size }
    val geometryPoolBytes: Long get() = synchronized(geometryLock) { _geometryPoolBytes }

    val textureHits: Long get() = synchronized(textureLock) { _textureHits }
    val textureMisses: Long get() = synchronized(textureLock) { _textureMisses }
    val geometryHits: Long get() = synchronized(geometryLock) { _geometryHits }
    val geometryMisses: Long get() = synchronized(geometryLock) { _geometryMisses }
    val packedHits: Long get() = synchronized(geometryLock) { _packedHits }

    /** Apply a precomputed [MemoryBudgetProfile] across texture, geometry, rigged, and native staging pools. */
    fun applyBudgetProfile(profile: MemoryBudgetProfile) {
        if (profile.totalDeviceRamBytes > 0L) {
            deviceTotalMemBytes = profile.totalDeviceRamBytes
        }
        if (profile.isLowRamDevice) {
            deviceIsLowRam = true
        }
        val nextTexCap = profile.sharedTexturePoolBytes.coerceAtLeast(MIN_POOL_BYTES)
        val nextGeomCap = profile.sharedGeometryPoolBytes.coerceAtLeast(MIN_POOL_BYTES)
        val nextRiggedCap = profile.sharedRiggedGeometryPoolBytes.coerceAtLeast(MIN_POOL_BYTES)
        maxTexturePoolBytes = nextTexCap
        maxGeometryPoolBytes = nextGeomCap
        maxRiggedGeometryPoolBytes = nextRiggedCap
        textureStagingPool.resize(
            newMaxTotalRetainedBytes = profile.textureStagingPoolBytes,
            newMaxRetainedSlabBytes = profile.textureStagingSlabBytes,
        )
        geometryScratchPool.resize(
            newMaxTotalRetainedBytes = profile.geometryScratchPoolBytes,
            newMaxRetainedSlabBytes = profile.geometryScratchSlabBytes,
        )
        val evictedTextures = synchronized(textureLock) { evictTexturesToBudgetLocked(nextTexCap) }
        notifyTexturesEvicted(evictedTextures)
        splitSpecularPackCache.resize(
            newMaxEntries = profile.splitSpecularPackCacheEntries,
            newMaxBytes = profile.splitSpecularPackCacheBytes,
        )
        splitTransmissionThicknessPackCache.resize(
            newMaxEntries = profile.splitTransmissionThicknessPackCacheEntries,
            newMaxBytes = profile.splitTransmissionThicknessPackCacheBytes,
        )
        ormRepackPackCache.resize(
            newMaxEntries = profile.ormRepackPackCacheEntries,
            newMaxBytes = profile.ormRepackPackCacheBytes,
        )
        splitClearcoatPackCache.resize(
            newMaxEntries = profile.splitClearcoatPackCacheEntries,
            newMaxBytes = profile.splitClearcoatPackCacheBytes,
        )
        splitSheenPackCache.resize(
            newMaxEntries = profile.splitSheenPackCacheEntries,
            newMaxBytes = profile.splitSheenPackCacheBytes,
        )
        clearcoatIridescencePackCache.resize(
            newMaxEntries = profile.clearcoatIridescencePackCacheEntries,
            newMaxBytes = profile.clearcoatIridescencePackCacheBytes,
        )
        diffuseTransmissionPackCache.resize(
            newMaxEntries = profile.diffuseTransmissionPackCacheEntries,
            newMaxBytes = profile.diffuseTransmissionPackCacheBytes,
        )
        synchronized(workerConcurrencyLock) {
            val tierWorkers = SharedFramePacingCoordinator.workerCountForDeviceTier(profile.deviceTier)
            val effectiveWorkers = powerConstrainedWorkerCap?.let { cap -> minOf(tierWorkers, cap) } ?: tierWorkers
            splitPackWorkerPermitLimiter.updateMaxConcurrentWorkers(effectiveWorkers)
            textureStreamer.updateWorkerCount(effectiveWorkers)
        }
        textureStreamer.updateMaxReadyForGpuBytes(SharedTextureStreamer.capForTexturePoolBytes(nextTexCap))
        synchronized(geometryLock) {
            evictGeometryToBudgetLocked(nextGeomCap)
            evictRiggedGeometryToBudgetLocked(minOf(nextGeomCap, nextRiggedCap))
        }
    }

    /**
     * Apply a resolved background worker concurrency limit from [SharedFramePacingCoordinator]
     * to both [splitPackWorkerPermitLimiter] and [textureStreamer].
     *
     * When [powerConstrained] is `true` (thermal pressure or Battery Saver), the active cap is
     * retained so subsequent [applyBudgetProfile] calls do not raise worker concurrency above the
     * thermal/battery limit until [powerConstrained] returns to `false`.
     */
    fun updateWorkerConcurrency(
        maxWorkers: Int,
        powerConstrained: Boolean = false,
    ) {
        val safeWorkers = maxWorkers.coerceIn(
            SharedFramePacingCoordinator.MIN_BACKGROUND_WORKERS,
            SharedFramePacingCoordinator.MAX_BACKGROUND_WORKERS,
        )
        synchronized(workerConcurrencyLock) {
            powerConstrainedWorkerCap = if (powerConstrained) safeWorkers else null
            splitPackWorkerPermitLimiter.updateMaxConcurrentWorkers(safeWorkers)
            textureStreamer.updateWorkerCount(safeWorkers)
        }
    }

    /** Update shared texture, geometry, rigged, and native staging budgets using [DeviceMemoryProfile]. */
    fun updateVramBudgetMb(
        vramBudgetMb: Int,
        memoryProfile: DeviceMemoryProfile,
    ) {
        applyBudgetProfile(
            MemoryBudgetProfile.forDevice(
                maxHeapBytes = memoryProfile.maxJavaHeapBytes,
                totalDeviceRamBytes = memoryProfile.totalPhysicalRamBytes,
                vramBudgetMb = vramBudgetMb,
                isLowRamDevice = memoryProfile.isLowRamDevice,
            ),
        )
    }

    /** Update shared texture, geometry, rigged geometry, and native staging budgets proportionally to Settings -> VRAM Budget. */
    fun updateVramBudgetMb(
        vramBudgetMb: Int,
        maxHeapBytes: Long = Runtime.getRuntime().maxMemory(),
        totalDeviceRamBytes: Long = deviceTotalMemBytes,
        isLowRamDevice: Boolean = deviceIsLowRam,
    ) {
        applyBudgetProfile(
            MemoryBudgetProfile.forDevice(
                maxHeapBytes = maxHeapBytes,
                totalDeviceRamBytes = totalDeviceRamBytes,
                vramBudgetMb = vramBudgetMb,
                isLowRamDevice = isLowRamDevice,
            ),
        )
    }

    /** Retrieve a pooled decoded texture for `(id, usage)` without re-decoding or hitting disk. */
    fun getTexture(id: UUID, usage: TextureUsage): SharedTextureEntry? {
        if (isNonFetchableTextureId(id)) return null
        return synchronized(textureLock) {
            val entry = textureLru[SharedTextureKey(id, usage)]
            if (entry != null) {
                _textureHits++
            } else {
                _textureMisses++
            }
            entry
        }
    }

    /** Retrieve any pooled decoded texture variant for [id] without re-decoding or hitting disk. */
    fun getTexture(id: UUID): SharedTextureEntry? {
        if (isNonFetchableTextureId(id)) return null
        return synchronized(textureLock) {
            var entry: SharedTextureEntry? = null
            for (usage in TextureUsage.entries) {
                val found = textureLru[SharedTextureKey(id, usage)]
                if (found != null) {
                    entry = found
                    break
                }
            }
            if (entry != null) {
                _textureHits++
            } else {
                _textureMisses++
            }
            entry
        }
    }

    /** Peek a pooled texture for `(id, usage)` without mutating hit/miss stats. */
    fun peekTexture(id: UUID, usage: TextureUsage): SharedTextureEntry? = if (isNonFetchableTextureId(id)) {
        null
    } else {
        synchronized(textureLock) { textureLru[SharedTextureKey(id, usage)] }
    }

    /** Peek any pooled texture variant for [id] without mutating hit/miss stats (useful for alpha/preload checks). */
    fun peekTexture(id: UUID): SharedTextureEntry? {
        if (isNonFetchableTextureId(id)) return null
        return synchronized(textureLock) {
            for (usage in TextureUsage.entries) {
                textureLru[SharedTextureKey(id, usage)]?.let { return@synchronized it }
            }
            null
        }
    }

    /**
     * Store decoded [TextureData] in the cross-backend LRU pool.
     *
     * Full-resolution entries are never downgraded back to preview mipmaps; conversely, uploading a
     * full-resolution texture replaces any prior preview-mip entry in place.
     */
    fun putTexture(
        id: UUID,
        data: TextureData,
        filamentPrepared: PreparedFilamentTexture? = null,
    ): SharedTextureEntry {
        val dataBytes = estimateTextureBytes(data)
        if (isNonFetchableTextureId(id)) {
            return SharedTextureEntry(
                id = id,
                data = data,
                dataBytes = dataBytes,
                filamentPrepared = filamentPrepared,
            )
        }
        var evictedTextures: List<SharedTextureKey> = emptyList()
        val stored = synchronized(textureLock) {
            putTextureLocked(id, data, dataBytes, filamentPrepared) { evictedTextures = it }
        }
        notifyTexturesEvicted(evictedTextures)
        return stored
    }

    /**
     * Store decoded [TextureData] in the cross-backend LRU pool only if [textureEpoch] still
     * matches [expectedEpoch] while holding [textureLock]. Returns `null` if the pool was cleared
     * or aggressively trimmed since the async decode was dispatched.
     */
    internal fun putTextureIfEpochMatches(
        id: UUID,
        data: TextureData,
        expectedEpoch: Long,
        filamentPrepared: PreparedFilamentTexture? = null,
    ): SharedTextureEntry? {
        if (isNonFetchableTextureId(id)) return null
        if (textureEpoch.get() != expectedEpoch) return null
        val dataBytes = estimateTextureBytes(data)
        var evictedTextures: List<SharedTextureKey> = emptyList()
        val stored = synchronized(textureLock) {
            if (textureEpoch.get() != expectedEpoch) return@synchronized null
            putTextureLocked(id, data, dataBytes, filamentPrepared) { evictedTextures = it }
        } ?: return null
        if (evictedTextures.isNotEmpty() && textureEpoch.get() == expectedEpoch) {
            notifyTexturesEvicted(evictedTextures)
        }
        return stored
    }

    private inline fun putTextureLocked(
        id: UUID,
        data: TextureData,
        dataBytes: Long,
        filamentPrepared: PreparedFilamentTexture?,
        onEvicted: (List<SharedTextureKey>) -> Unit,
    ): SharedTextureEntry {
        val key = SharedTextureKey(id, data.usage)
        val existing = textureLru[key]
        if (existing != null && existing.data.pixelFormat == data.pixelFormat) {
            if (!existing.data.isPreviewMip && data.isPreviewMip) {
                return existing
            }
            if (existing.data.isPreviewMip && data.isPreviewMip && existing.data.targetMaxDimension > data.targetMaxDimension) {
                return existing
            }
        }
        val candidate = SharedTextureEntry(
            id = id,
            data = data,
            dataBytes = dataBytes,
            filamentPrepared = filamentPrepared,
        )
        val entryBytes = candidate.totalBytes
        if (entryBytes > maxTexturePoolBytes) {
            // If prepared buffers alone pushed the entry over budget and raw levels are still
            // present, retain the raw bottom-up entry without prepared buffers so callers still
            // benefit from the decoded texture. Never drop prepared buffers when raw levels were
            // already stripped.
            val minimal = if (filamentPrepared != null && data.levels.isNotEmpty()) {
                SharedTextureEntry(id = id, data = data, dataBytes = dataBytes)
            } else {
                null
            }
            if (minimal != null && minimal.totalBytes <= maxTexturePoolBytes) {
                if (existing != null) {
                    _texturePoolBytes = (_texturePoolBytes - existing.totalBytes).coerceAtLeast(0L)
                }
                textureLru[key] = minimal
                _texturePoolBytes += minimal.totalBytes
                onEvicted(evictTexturesToBudgetLocked(maxTexturePoolBytes, protectKey = key))
                return minimal
            }
            // Too large for the configured pool budget; do not wipe the rest of the cache.
            return candidate
        }
        if (existing != null) {
            _texturePoolBytes = (_texturePoolBytes - existing.totalBytes).coerceAtLeast(0L)
        }
        textureLru[key] = candidate
        _texturePoolBytes += entryBytes
        onEvicted(evictTexturesToBudgetLocked(maxTexturePoolBytes, protectKey = key))
        return candidate
    }

    /**
     * Evict a decoded texture entry for `(id, usage)` from CPU RAM once uploaded to the active GPU
     * backend, unless [beginBackendSwapPin] is currently active.
     */
    fun consumeAfterGpuUpload(id: UUID, usage: TextureUsage): Boolean {
        if (isBackendSwapPinned) return false
        val key = SharedTextureKey(id, usage)
        val removed = synchronized(textureLock) {
            val entry = textureLru.remove(key)
            if (entry != null) {
                _texturePoolBytes = (_texturePoolBytes - entry.totalBytes).coerceAtLeast(0L)
            }
            entry != null
        }
        textureStreamer.onTextureConsumed(key)
        return removed
    }

    /**
     * Evict all decoded texture entries for [id] from CPU RAM once uploaded to the active GPU
     * backend, unless [beginBackendSwapPin] is currently active.
     */
    fun consumeAfterGpuUpload(id: UUID): Boolean {
        if (isBackendSwapPinned) return false
        val removed = synchronized(textureLock) {
            var anyRemoved = false
            for (usage in TextureUsage.entries) {
                val entry = textureLru.remove(SharedTextureKey(id, usage))
                if (entry != null) {
                    _texturePoolBytes = (_texturePoolBytes - entry.totalBytes).coerceAtLeast(0L)
                    anyRemoved = true
                }
            }
            anyRemoved
        }
        textureStreamer.onTextureConsumed(id)
        return removed
    }

    /** Evict an unread texture entry when [SharedTextureStreamer] trims its ready-for-GPU queue. */
    internal fun evictUnpinnedTexture(key: SharedTextureKey): Boolean {
        if (isBackendSwapPinned) return false
        return synchronized(textureLock) {
            val entry = textureLru.remove(key) ?: return@synchronized false
            _texturePoolBytes = (_texturePoolBytes - entry.totalBytes).coerceAtLeast(0L)
            true
        }
    }

    /**
     * Unconditionally remove `(id, usage)` from the shared texture pool and streamer queues (even
     * while [isBackendSwapPinned] is active), used when a pooled texture's pixel format is
     * incompatible with the active GPU backend.
     */
    fun removeTexture(id: UUID, usage: TextureUsage): Boolean {
        val key = SharedTextureKey(id, usage)
        val removed = synchronized(textureLock) {
            val entry = textureLru.remove(key)
            if (entry != null) {
                _texturePoolBytes = (_texturePoolBytes - entry.totalBytes).coerceAtLeast(0L)
            }
            entry != null
        }
        textureStreamer.onTexturePurged(key)
        return removed
    }

    /**
     * Unconditionally remove all usages of [id] from the shared texture pool and streamer queues
     * (even while [isBackendSwapPinned] is active).
     */
    fun removeTexture(id: UUID): Boolean {
        val removed = synchronized(textureLock) {
            var anyRemoved = false
            for (usage in TextureUsage.entries) {
                val entry = textureLru.remove(SharedTextureKey(id, usage))
                if (entry != null) {
                    _texturePoolBytes = (_texturePoolBytes - entry.totalBytes).coerceAtLeast(0L)
                    anyRemoved = true
                }
            }
            anyRemoved
        }
        textureStreamer.onTexturePurged(id)
        return removed
    }

    /**
     * Unconditionally purge all pooled textures matching [predicate] from both [textureLru] and
     * [textureStreamer] (even while [isBackendSwapPinned] is active).
     */
    fun purgeTexturesWhere(predicate: (TextureData) -> Boolean): Int {
        val removedKeys = ArrayList<SharedTextureKey>()
        synchronized(textureLock) {
            val it = textureLru.entries.iterator()
            while (it.hasNext()) {
                val entry = it.next()
                if (predicate(entry.value.data)) {
                    _texturePoolBytes = (_texturePoolBytes - entry.value.totalBytes).coerceAtLeast(0L)
                    removedKeys += entry.key
                    it.remove()
                }
            }
        }
        for (key in removedKeys) {
            textureStreamer.onTexturePurged(key)
        }
        return removedKeys.size
    }

    /**
     * Purge pooled decoded texture entries that no longer match the active resolution cap:
     * - When lowered (`newMaxDimension < previousMaxDimension`), evicts entries larger than [newMaxDimension].
     * - When raised (`newMaxDimension > previousMaxDimension`), evicts entries decoded below [newMaxDimension]
     *   so close surfaces can upgrade cleanly from cached J2K bytes.
     */
    fun onMaxTextureDimensionChanged(previousMaxDimension: Int, newMaxDimension: Int): Int {
        if (previousMaxDimension == newMaxDimension) return 0
        return if (newMaxDimension < previousMaxDimension) {
            purgeTexturesWhere { data ->
                maxOf(data.width, data.height) > newMaxDimension || data.targetMaxDimension > newMaxDimension
            }
        } else {
            purgeTexturesWhere { data ->
                data.targetMaxDimension < newMaxDimension
            }
        }
    }

    /** Request an asynchronous texture stream into the shared pool at [priorityTier]. */
    fun requestTextureAsync(
        fetcher: TextureFetcher,
        id: UUID,
        priorityTier: Int,
        distanceSq: Float,
        targetMaxDimension: Int = fetcher.maxDimension,
        highPriority: Boolean = priorityTier <= PriorityTextureLoadQueue.TIER_OTHER_AVATAR_OR_HUD,
        enqueueGpuUploadIfPooled: Boolean = false,
        usage: TextureUsage = TextureUsage.LINEAR_DATA,
        allowCompactRgb565: Boolean = true,
    ): SharedTextureEntry? = if (isNonFetchableTextureId(id)) {
        null
    } else {
        textureStreamer.requestStreamAsync(
            fetcher = fetcher,
            id = id,
            priorityTier = priorityTier,
            distanceSq = distanceSq,
            targetMaxDimension = targetMaxDimension,
            highPriority = highPriority,
            enqueueGpuUploadIfPooled = enqueueGpuUploadIfPooled,
            usage = usage,
            allowCompactRgb565 = allowCompactRgb565,
        )
    }

    /** Enqueue a lower-priority predictive mip pre-fetch into the shared pool. */
    fun prefetchTextureMipAsync(
        fetcher: TextureFetcher,
        id: UUID,
        targetMaxDimension: Int = TextureFetcher.DEFAULT_PRELOAD_MIP_DIM,
        priorityScore: Float = 0f,
        usageHint: PredictiveTextureUsageHint? = null,
    ): Boolean = !isNonFetchableTextureId(id) && textureStreamer.prefetchMipAsync(
        fetcher = fetcher,
        id = id,
        targetMaxDimension = targetMaxDimension,
        priorityScore = priorityScore,
        usageHint = usageHint,
    )

    /** Dispatch queued async decodes in priority order (visible objects strictly preempt pre-fetches). */
    fun pumpAsyncStreams(
        fetcher: TextureFetcher,
        maxDispatches: Int = SharedTextureStreamer.DEFAULT_MAX_DISPATCHES,
        maxConcurrentPrefetchActive: Int = SharedTextureStreamer.DEFAULT_MAX_CONCURRENT_PREFETCH_ACTIVE,
    ): Int = textureStreamer.pumpAsyncStreams(
        fetcher = fetcher,
        maxDispatches = maxDispatches,
        maxConcurrentPrefetchActive = maxConcurrentPrefetchActive,
    )

    fun enqueueReadyForGpuIfPooled(
        id: UUID,
        priorityTier: Int,
        distanceSq: Float,
        highPriority: Boolean = priorityTier <= PriorityTextureLoadQueue.TIER_OTHER_AVATAR_OR_HUD,
        usageHint: PredictiveTextureUsageHint? = null,
        usage: TextureUsage? = null,
    ): Boolean = !isNonFetchableTextureId(id) &&
        textureStreamer.enqueueReadyForGpuIfPooled(id, priorityTier, distanceSq, highPriority, usageHint, usage)

    fun streamState(id: UUID, usage: TextureUsage): TextureStreamState? = if (isNonFetchableTextureId(id)) {
        null
    } else {
        textureStreamer.streamState(id, usage)
    }

    fun streamState(id: UUID): TextureStreamState? = if (isNonFetchableTextureId(id)) null else textureStreamer.streamState(id)

    /** Look up a cached geometry entry and update LRU order. */
    fun getGeometry(key: SharedGeometryKey): SharedGeometryEntry? {
        if (isNonFetchableGeometryKey(key)) return null
        return synchronized(geometryLock) {
            val entry = geometryLru[key]
            if (entry != null) {
                _geometryHits++
            } else {
                _geometryMisses++
            }
            entry
        }
    }

    /** Fetch or build shared tessellated/mirrored CPU [MeshFace]s for [key]. */
    inline fun getOrPutFaces(key: SharedGeometryKey, builder: () -> List<MeshFace>?): List<MeshFace>? {
        getGeometry(key)?.let { return it.faces }
        val built = builder() ?: return null
        return putGeometry(key, built).faces
    }

    /** Store (or retrieve existing) geometry entry with optional pre-packed backend slabs. */
    fun putGeometry(
        key: SharedGeometryKey,
        faces: List<MeshFace>,
        glesPacked: List<PackedGlesMeshFace>? = null,
        filamentPacked: List<PackedFilamentMeshFace>? = null,
    ): SharedGeometryEntry {
        val cpuBytes = estimateGeometryBytes(faces)
        if (isNonFetchableGeometryKey(key)) {
            return SharedGeometryEntry(
                key = key,
                faces = faces,
                cpuBytes = cpuBytes,
                glesPacked = glesPacked,
                filamentPacked = filamentPacked,
            )
        }
        synchronized(geometryLock) {
            val existing = geometryLru[key]
            if (existing != null) {
                if (glesPacked != null && existing.glesPacked == null) {
                    val addBytes = glesPacked.sumOf { it.byteSize }
                    if (existing.totalBytes + addBytes <= maxGeometryPoolBytes) {
                        existing.glesPacked = glesPacked
                        existing.glesPackedBytes = addBytes
                        _geometryPoolBytes += addBytes
                    }
                }
                if (filamentPacked != null && existing.filamentPacked == null) {
                    val addBytes = filamentPacked.sumOf { it.byteSize }
                    if (existing.totalBytes + addBytes <= maxGeometryPoolBytes) {
                        existing.filamentPacked = filamentPacked
                        existing.filamentPackedBytes = addBytes
                        _geometryPoolBytes += addBytes
                    }
                }
                evictGeometryToBudgetLocked(maxGeometryPoolBytes, protectKey = key)
                return existing
            }
            val candidate = SharedGeometryEntry(
                key = key,
                faces = faces,
                cpuBytes = cpuBytes,
                glesPacked = glesPacked,
                filamentPacked = filamentPacked,
            )
            if (candidate.totalBytes > maxGeometryPoolBytes) {
                val minimal = SharedGeometryEntry(key = key, faces = faces, cpuBytes = cpuBytes)
                if (minimal.totalBytes > maxGeometryPoolBytes) return candidate
                geometryLru[key] = minimal
                _geometryPoolBytes += minimal.totalBytes
                evictGeometryToBudgetLocked(maxGeometryPoolBytes, protectKey = key)
                return minimal
            }
            geometryLru[key] = candidate
            _geometryPoolBytes += candidate.totalBytes
            evictGeometryToBudgetLocked(maxGeometryPoolBytes, protectKey = key)
            return candidate
        }
    }

    fun recordPackedHit() {
        synchronized(geometryLock) { _packedHits++ }
    }

    fun attachGlesPacked(key: SharedGeometryKey, faces: List<MeshFace>, packed: List<PackedGlesMeshFace>) {
        putGeometry(key, faces, glesPacked = packed)
    }

    fun attachFilamentPacked(key: SharedGeometryKey, faces: List<MeshFace>, packed: List<PackedFilamentMeshFace>) {
        putGeometry(key, faces, filamentPacked = packed)
    }

    /**
     * Evict duplicate packed GPU slabs (and static CPU [MeshFace] arrays) after GPU upload,
     * unless [beginBackendSwapPin] is active.
     *
     * When [keepCpuFacesForSkinning] is true (e.g., rigged meshes with `skin != null` requiring
     * CPU fallback skinning), packed direct slabs are still released while retained CPU [MeshFace]
     * entries stay strictly bounded to [maxRiggedGeometryPoolBytes] (`<= 24 MiB` by default).
     */
    fun consumeGeometryAfterGpuUpload(
        key: SharedGeometryKey,
        keepCpuFacesForSkinning: Boolean = false,
    ): Boolean {
        if (isBackendSwapPinned) return false
        synchronized(geometryLock) {
            val existing = geometryLru[key] ?: return false
            if (keepCpuFacesForSkinning) {
                val packedBytes = existing.glesPackedBytes + existing.filamentPackedBytes
                if (packedBytes > 0L) {
                    existing.glesPacked = null
                    existing.glesPackedBytes = 0L
                    existing.filamentPacked = null
                    existing.filamentPackedBytes = 0L
                    _geometryPoolBytes = (_geometryPoolBytes - packedBytes).coerceAtLeast(0L)
                }
                val riggedCap = minOf(maxGeometryPoolBytes, maxRiggedGeometryPoolBytes)
                if (existing.totalBytes > riggedCap) {
                    geometryLru.remove(key)
                    _geometryPoolBytes = (_geometryPoolBytes - existing.totalBytes).coerceAtLeast(0L)
                } else {
                    evictGeometryToBudgetLocked(riggedCap, protectKey = key)
                }
                return true
            }
            geometryLru.remove(key)
            _geometryPoolBytes = (_geometryPoolBytes - existing.totalBytes).coerceAtLeast(0L)
            return true
        }
    }

    /** Release staging/scratch native slabs and trim pooled entries under OS memory pressure. */
    fun trimMemory(aggressive: Boolean) {
        textureStagingPool.clear()
        geometryScratchPool.clear()
        splitSpecularPackCache.trimMemory(aggressive)
        splitClearcoatPackCache.trimMemory(aggressive)
        splitSheenPackCache.trimMemory(aggressive)
        splitTransmissionThicknessPackCache.trimMemory(aggressive)
        ormRepackPackCache.trimMemory(aggressive)
        clearcoatIridescencePackCache.trimMemory(aggressive)
        diffuseTransmissionPackCache.trimMemory(aggressive)
        if (aggressive) {
            synchronized(textureLock) {
                val _ = textureEpoch.incrementAndGet()
                textureLru.clear()
                _texturePoolBytes = 0L
            }
            textureStreamer.clear()
            synchronized(geometryLock) {
                geometryLru.clear()
                _geometryPoolBytes = 0L
            }
        } else {
            val evictedTextures = synchronized(textureLock) {
                evictTexturesToBudgetLocked(maxTexturePoolBytes / 2L)
            }
            notifyTexturesEvicted(evictedTextures)
            synchronized(geometryLock) {
                evictGeometryToBudgetLocked(maxGeometryPoolBytes / 2L)
            }
        }
    }

    /** Clear all CPU-packed PBR material texture caches and cancel any in-flight pack jobs. */
    fun clearPbrMaterialPackCaches() {
        splitSpecularPackCache.clear()
        splitClearcoatPackCache.clear()
        splitSheenPackCache.clear()
        splitTransmissionThicknessPackCache.clear()
        ormRepackPackCache.clear()
        clearcoatIridescencePackCache.clear()
        diffuseTransmissionPackCache.clear()
    }

    /** Clear all cached textures, geometry, packed buffers, streaming queues, and scratch pools (e.g., on disconnect). */
    fun clear() {
        synchronized(textureLock) {
            val _ = textureEpoch.incrementAndGet()
            textureLru.clear()
            _texturePoolBytes = 0L
        }
        clearPbrMaterialPackCaches()
        textureStreamer.clear()
        textureStagingPool.clear()
        geometryScratchPool.clear()
        synchronized(geometryLock) {
            geometryLru.clear()
            _geometryPoolBytes = 0L
        }
    }

    /** Shut down background streaming worker threads cleanly. */
    fun shutdown() {
        splitSpecularPackCache.close()
        splitClearcoatPackCache.close()
        splitSheenPackCache.close()
        splitTransmissionThicknessPackCache.close()
        ormRepackPackCache.close()
        clearcoatIridescencePackCache.close()
        diffuseTransmissionPackCache.close()
        textureStreamer.shutdown()
        clear()
    }

    fun stats(): SharedRenderPoolStats {
        val texEntries: Int
        val texBytes: Long
        val texHits: Long
        val texMisses: Long
        synchronized(textureLock) {
            texEntries = textureLru.size
            texBytes = _texturePoolBytes
            texHits = _textureHits
            texMisses = _textureMisses
        }
        val geomEntries: Int
        val geomBytes: Long
        val geomHits: Long
        val geomMisses: Long
        val pHits: Long
        synchronized(geometryLock) {
            geomEntries = geometryLru.size
            geomBytes = _geometryPoolBytes
            geomHits = _geometryHits
            geomMisses = _geometryMisses
            pHits = _packedHits
        }
        val streamStats = textureStreamer.stats()
        return SharedRenderPoolStats(
            textureEntries = texEntries,
            texturePoolBytes = texBytes,
            textureBudgetBytes = maxTexturePoolBytes,
            textureHits = texHits,
            textureMisses = texMisses,
            geometryEntries = geomEntries,
            geometryPoolBytes = geomBytes,
            geometryBudgetBytes = maxGeometryPoolBytes,
            geometryHits = geomHits,
            geometryMisses = geomMisses,
            packedHits = pHits,
            streamingQueued = streamStats.queuedCount,
            streamingActive = streamStats.activeCount,
            readyForGpuCount = streamStats.readyForGpuCount,
            readyForGpuBytes = streamStats.readyForGpuBytes,
            asyncStreamsCompleted = streamStats.asyncStreamsCompleted,
            asyncPrefetchesCompleted = streamStats.asyncPrefetchesCompleted,
            failedStreams = streamStats.failedStreams,
            workerPoolCoreSize = streamStats.workerPoolCoreSize,
            workerPoolMaxSize = streamStats.workerPoolMaxSize,
        )
    }

    private fun evictTexturesToBudgetLocked(
        targetBytes: Long,
        protectKey: SharedTextureKey? = null,
    ): List<SharedTextureKey> {
        if (_texturePoolBytes <= targetBytes) return emptyList()
        val evicted = ArrayList<SharedTextureKey>()
        val it = textureLru.entries.iterator()
        while (it.hasNext() && _texturePoolBytes > targetBytes) {
            val next = it.next()
            if (next.key == protectKey) continue
            _texturePoolBytes = (_texturePoolBytes - next.value.totalBytes).coerceAtLeast(0L)
            evicted += next.key
            it.remove()
        }
        return evicted
    }

    private fun notifyTexturesEvicted(evictedKeys: List<SharedTextureKey>) {
        for (key in evictedKeys) {
            textureStreamer.onTextureEvictedFromPool(key)
        }
    }

    private fun evictGeometryToBudgetLocked(targetBytes: Long, protectKey: SharedGeometryKey? = null) {
        if (_geometryPoolBytes <= targetBytes) return
        val it = geometryLru.entries.iterator()
        while (it.hasNext() && _geometryPoolBytes > targetBytes) {
            val next = it.next()
            if (next.key == protectKey) continue
            _geometryPoolBytes = (_geometryPoolBytes - next.value.totalBytes).coerceAtLeast(0L)
            it.remove()
        }
    }

    private fun evictRiggedGeometryToBudgetLocked(targetRiggedBytes: Long, protectKey: SharedGeometryKey? = null) {
        var riggedBytes = 0L
        for ((key, entry) in geometryLru) {
            if (key is SharedGeometryKey.RiggedMesh) {
                riggedBytes += entry.totalBytes
            }
        }
        if (riggedBytes <= targetRiggedBytes) return
        val it = geometryLru.entries.iterator()
        while (it.hasNext() && riggedBytes > targetRiggedBytes) {
            val next = it.next()
            if (next.key !is SharedGeometryKey.RiggedMesh || next.key == protectKey) continue
            riggedBytes = (riggedBytes - next.value.totalBytes).coerceAtLeast(0L)
            _geometryPoolBytes = (_geometryPoolBytes - next.value.totalBytes).coerceAtLeast(0L)
            it.remove()
        }
    }

    companion object {
        const val MIN_POOL_BYTES = 1024L
        const val DEFAULT_MAX_TEXTURE_POOL_BYTES = RenderMemoryBudget.DEFAULT_MAX_TEXTURE_POOL_BYTES
        const val DEFAULT_MAX_GEOMETRY_POOL_BYTES = RenderMemoryBudget.DEFAULT_MAX_GEOMETRY_POOL_BYTES
        const val DEFAULT_MAX_RIGGED_GEOMETRY_POOL_BYTES = RenderMemoryBudget.DEFAULT_MAX_RIGGED_GEOMETRY_POOL_BYTES
        const val DEFAULT_TEXTURE_STAGING_POOL_BYTES = RenderMemoryBudget.DEFAULT_TEXTURE_STAGING_POOL_BYTES
        const val DEFAULT_TEXTURE_STAGING_SLAB_BYTES = RenderMemoryBudget.DEFAULT_TEXTURE_STAGING_SLAB_BYTES
        const val DEFAULT_GEOMETRY_SCRATCH_POOL_BYTES = RenderMemoryBudget.DEFAULT_GEOMETRY_SCRATCH_POOL_BYTES
        const val DEFAULT_GEOMETRY_SCRATCH_SLAB_BYTES = RenderMemoryBudget.DEFAULT_GEOMETRY_SCRATCH_SLAB_BYTES
        internal const val TEXTURE_OBJECT_OVERHEAD_BYTES = 128L

        fun estimateTextureBytes(data: TextureData): Long {
            var sum = TEXTURE_OBJECT_OVERHEAD_BYTES
            for (level in data.levels) sum += level.size.toLong()
            return sum
        }

        fun estimateGeometryBytes(faces: List<MeshFace>): Long {
            var sum = 64L
            for (f in faces) {
                sum += 64L
                sum += f.positions.size.toLong() * 4L
                sum += f.normals.size.toLong() * 4L
                sum += f.uvs.size.toLong() * 4L
                sum += f.indices.size.toLong() * 4L
                sum += (f.skinJoints?.size?.toLong() ?: 0L) * 4L
                sum += (f.skinWeights?.size?.toLong() ?: 0L) * 4L
            }
            return sum
        }
    }
}

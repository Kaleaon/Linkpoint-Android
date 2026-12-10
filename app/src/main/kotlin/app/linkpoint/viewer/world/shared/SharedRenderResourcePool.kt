package app.linkpoint.viewer.world.shared

import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.NativeBufferPool
import java.nio.ByteBuffer
import java.util.UUID

/**
 * Backend-agnostic lookup key for tessellated/decoded geometry shared across Filament and OpenGL ES.
 */
sealed interface SharedGeometryKey {
    data class Prim(val params: PrimParams, val mirrorMask: Int) : SharedGeometryKey
    data class Mesh(val assetId: UUID, val lod: String, val mirrorMask: Int) : SharedGeometryKey
    data class Sculpt(val assetId: UUID, val type: Int, val mirrorMask: Int) : SharedGeometryKey
    data class RiggedMesh(
        val assetId: UUID,
        val lod: String,
        val maxBoneIndex: Int,
        val maxBonesLimit: Int = 255,
    ) : SharedGeometryKey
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

/** Pooled decoded texture entry shared between Filament and OpenGL ES across backend swaps. */
class SharedTextureEntry internal constructor(
    val id: UUID,
    val data: TextureData,
    val dataBytes: Long,
    internal var filamentTopDownLevel0: ByteBuffer? = null,
) {
    internal val totalBytes: Long
        get() = dataBytes + (filamentTopDownLevel0?.capacity()?.toLong() ?: 0L)

    /** Returns an independent duplicate cursor of the cached Filament top-down level-0 slab, if present. */
    fun duplicateFilamentTopDownLevel0(): ByteBuffer? = filamentTopDownLevel0?.duplicate()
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
    val asyncStreamsCompleted: Long = 0L,
    val asyncPrefetchesCompleted: Long = 0L,
    val failedStreams: Long = 0L,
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
) {
    private val textureLock = Any()
    private val geometryLock = Any()

    @Volatile var maxTexturePoolBytes: Long = maxTexturePoolBytes.coerceAtLeast(MIN_POOL_BYTES)
        private set
    @Volatile var maxGeometryPoolBytes: Long = maxGeometryPoolBytes.coerceAtLeast(MIN_POOL_BYTES)
        private set

    private val textureLru = LinkedHashMap<UUID, SharedTextureEntry>(128, 0.75f, true)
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
        maxRetainedSlabBytes = 4 * 1024 * 1024,
        maxTotalRetainedBytes = 12L * 1024L * 1024L,
    )

    /** Shared direct-buffer scratch pool for `SurfaceOrientation` tangent packing & vertex staging. */
    val geometryScratchPool = NativeBufferPool(
        minSlabBytes = 4 * 1024,
        maxRetainedSlabBytes = 2 * 1024 * 1024,
        maxTotalRetainedBytes = 8L * 1024L * 1024L,
    )

    /** Asynchronous texture streaming & priority pre-fetching coordinator shared across backends. */
    val textureStreamer = SharedTextureStreamer(this)

    val textureCount: Int get() = synchronized(textureLock) { textureLru.size }
    val texturePoolBytes: Long get() = synchronized(textureLock) { _texturePoolBytes }
    val geometryCount: Int get() = synchronized(geometryLock) { geometryLru.size }
    val geometryPoolBytes: Long get() = synchronized(geometryLock) { _geometryPoolBytes }

    val textureHits: Long get() = synchronized(textureLock) { _textureHits }
    val textureMisses: Long get() = synchronized(textureLock) { _textureMisses }
    val geometryHits: Long get() = synchronized(geometryLock) { _geometryHits }
    val geometryMisses: Long get() = synchronized(geometryLock) { _geometryMisses }
    val packedHits: Long get() = synchronized(geometryLock) { _packedHits }

    /** Update shared texture & geometry RAM budgets proportionally to Settings -> VRAM Budget. */
    fun updateVramBudgetMb(vramBudgetMb: Int) {
        val clampedMb = vramBudgetMb.coerceIn(64, 1024).toLong()
        val nextTexCap = (clampedMb / 2L).coerceIn(32L, 256L) * 1024L * 1024L
        val nextGeomCap = (clampedMb / 3L).coerceIn(32L, 192L) * 1024L * 1024L
        maxTexturePoolBytes = nextTexCap
        maxGeometryPoolBytes = nextGeomCap
        synchronized(textureLock) { evictTexturesToBudgetLocked(nextTexCap) }
        synchronized(geometryLock) { evictGeometryToBudgetLocked(nextGeomCap) }
    }

    /** Retrieve a pooled decoded texture without re-decoding or hitting disk. */
    fun getTexture(id: UUID): SharedTextureEntry? = synchronized(textureLock) {
        val entry = textureLru[id]
        if (entry != null) {
            _textureHits++
        } else {
            _textureMisses++
        }
        entry
    }

    /** Peek without mutating hit/miss stats (useful for preload checks). */
    fun peekTexture(id: UUID): SharedTextureEntry? = synchronized(textureLock) { textureLru[id] }

    /**
     * Store decoded [TextureData] in the cross-backend LRU pool.
     *
     * Full-resolution entries are never downgraded back to preview mipmaps; conversely, uploading a
     * full-resolution texture replaces any prior preview-mip entry in place.
     */
    fun putTexture(id: UUID, data: TextureData, filamentTopDownLevel0: ByteBuffer? = null): SharedTextureEntry {
        val dataBytes = estimateTextureBytes(data)
        synchronized(textureLock) {
            val existing = textureLru[id]
            if (existing != null && !existing.data.isPreviewMip && data.isPreviewMip) {
                if (filamentTopDownLevel0 != null && existing.filamentTopDownLevel0 == null) {
                    val addBytes = filamentTopDownLevel0.capacity().toLong()
                    if (existing.totalBytes + addBytes <= maxTexturePoolBytes) {
                        existing.filamentTopDownLevel0 = filamentTopDownLevel0
                        _texturePoolBytes += addBytes
                        evictTexturesToBudgetLocked(maxTexturePoolBytes, protectKey = id)
                    }
                }
                return existing
            }
            val topDownCap = filamentTopDownLevel0?.capacity()?.toLong() ?: 0L
            val candidate = SharedTextureEntry(
                id = id,
                data = data,
                dataBytes = dataBytes,
                filamentTopDownLevel0 = if (dataBytes + topDownCap <= maxTexturePoolBytes) filamentTopDownLevel0 else null,
            )
            val entryBytes = candidate.totalBytes
            if (entryBytes > maxTexturePoolBytes) {
                // Too large for the configured pool budget; do not wipe the rest of the cache.
                return candidate
            }
            if (existing != null) {
                _texturePoolBytes = (_texturePoolBytes - existing.totalBytes).coerceAtLeast(0L)
            }
            textureLru[id] = candidate
            _texturePoolBytes += entryBytes
            evictTexturesToBudgetLocked(maxTexturePoolBytes, protectKey = id)
            return candidate
        }
    }

    /**
     * Attach a top-down direct RGBA level-0 slab produced during a Filament upload so future
     * Filament swaps reuse it via `.duplicate()` without re-allocating or row-flipping.
     */
    fun attachFilamentTopDownLevel0(id: UUID, expectedData: TextureData, buffer: ByteBuffer) {
        if (!buffer.isDirect) return
        val bufBytes = buffer.capacity().toLong()
        synchronized(textureLock) {
            val existing = textureLru[id] ?: return
            if (existing.data !== expectedData) return
            if (existing.filamentTopDownLevel0 != null) return
            if (existing.totalBytes + bufBytes > maxTexturePoolBytes) return
            existing.filamentTopDownLevel0 = buffer
            _texturePoolBytes += bufBytes
            evictTexturesToBudgetLocked(maxTexturePoolBytes, protectKey = id)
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
        prepareTopDownSlab: Boolean = false,
        enqueueGpuUploadIfPooled: Boolean = false,
    ): SharedTextureEntry? = textureStreamer.requestStreamAsync(
        fetcher = fetcher,
        id = id,
        priorityTier = priorityTier,
        distanceSq = distanceSq,
        targetMaxDimension = targetMaxDimension,
        highPriority = highPriority,
        prepareTopDownSlab = prepareTopDownSlab,
        enqueueGpuUploadIfPooled = enqueueGpuUploadIfPooled,
    )

    /** Enqueue a lower-priority predictive mip pre-fetch into the shared pool. */
    fun prefetchTextureMipAsync(
        fetcher: TextureFetcher,
        id: UUID,
        targetMaxDimension: Int = TextureFetcher.DEFAULT_PRELOAD_MIP_DIM,
        priorityScore: Float = 0f,
        prepareTopDownSlab: Boolean = false,
    ): Boolean = textureStreamer.prefetchMipAsync(
        fetcher = fetcher,
        id = id,
        targetMaxDimension = targetMaxDimension,
        priorityScore = priorityScore,
        prepareTopDownSlab = prepareTopDownSlab,
    )

    /** Dispatch queued async decodes in priority order (visible objects strictly preempt pre-fetches). */
    fun pumpAsyncStreams(
        fetcher: TextureFetcher,
        maxDispatches: Int = SharedTextureStreamer.DEFAULT_MAX_DISPATCHES,
        maxConcurrentPrefetchActive: Int = SharedTextureStreamer.DEFAULT_MAX_CONCURRENT_PREFETCH_ACTIVE,
        prepareTopDownSlab: Boolean = false,
    ): Int = textureStreamer.pumpAsyncStreams(
        fetcher = fetcher,
        maxDispatches = maxDispatches,
        maxConcurrentPrefetchActive = maxConcurrentPrefetchActive,
        prepareTopDownSlab = prepareTopDownSlab,
    )

    fun enqueueReadyForGpuIfPooled(
        id: UUID,
        priorityTier: Int,
        distanceSq: Float,
        highPriority: Boolean = priorityTier <= PriorityTextureLoadQueue.TIER_OTHER_AVATAR_OR_HUD,
    ): Boolean = textureStreamer.enqueueReadyForGpuIfPooled(id, priorityTier, distanceSq, highPriority)

    fun streamState(id: UUID): TextureStreamState? = textureStreamer.streamState(id)

    /** Look up a cached geometry entry and update LRU order. */
    fun getGeometry(key: SharedGeometryKey): SharedGeometryEntry? = synchronized(geometryLock) {
        val entry = geometryLru[key]
        if (entry != null) {
            _geometryHits++
        } else {
            _geometryMisses++
        }
        entry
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

    /** Release staging/scratch native slabs and trim pooled entries under OS memory pressure. */
    fun trimMemory(aggressive: Boolean) {
        textureStagingPool.clear()
        geometryScratchPool.clear()
        if (aggressive) {
            textureStreamer.clear()
            synchronized(textureLock) {
                textureLru.clear()
                _texturePoolBytes = 0L
            }
            synchronized(geometryLock) {
                geometryLru.clear()
                _geometryPoolBytes = 0L
            }
        } else {
            synchronized(textureLock) {
                // Drop extra top-down duplicates first before evicting decoded RGBA pixels.
                for (entry in textureLru.values) {
                    val buf = entry.filamentTopDownLevel0
                    if (buf != null) {
                        _texturePoolBytes = (_texturePoolBytes - buf.capacity().toLong()).coerceAtLeast(0L)
                        entry.filamentTopDownLevel0 = null
                    }
                }
                evictTexturesToBudgetLocked(maxTexturePoolBytes / 2L)
            }
            synchronized(geometryLock) {
                evictGeometryToBudgetLocked(maxGeometryPoolBytes / 2L)
            }
        }
    }

    /** Clear all cached textures, geometry, packed buffers, streaming queues, and scratch pools (e.g., on disconnect). */
    fun clear() {
        textureStreamer.clear()
        textureStagingPool.clear()
        geometryScratchPool.clear()
        synchronized(textureLock) {
            textureLru.clear()
            _texturePoolBytes = 0L
        }
        synchronized(geometryLock) {
            geometryLru.clear()
            _geometryPoolBytes = 0L
        }
    }

    /** Shut down background streaming worker threads cleanly. */
    fun shutdown() {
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
            asyncStreamsCompleted = streamStats.asyncStreamsCompleted,
            asyncPrefetchesCompleted = streamStats.asyncPrefetchesCompleted,
            failedStreams = streamStats.failedStreams,
        )
    }

    private fun evictTexturesToBudgetLocked(targetBytes: Long, protectKey: UUID? = null) {
        if (_texturePoolBytes <= targetBytes) return
        val it = textureLru.entries.iterator()
        while (it.hasNext() && _texturePoolBytes > targetBytes) {
            val next = it.next()
            if (next.key == protectKey) continue
            _texturePoolBytes = (_texturePoolBytes - next.value.totalBytes).coerceAtLeast(0L)
            it.remove()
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

    companion object {
        const val MIN_POOL_BYTES = 1024L
        const val DEFAULT_MAX_TEXTURE_POOL_BYTES = 128L * 1024L * 1024L
        const val DEFAULT_MAX_GEOMETRY_POOL_BYTES = 96L * 1024L * 1024L
        private const val TEXTURE_OBJECT_OVERHEAD_BYTES = 128L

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

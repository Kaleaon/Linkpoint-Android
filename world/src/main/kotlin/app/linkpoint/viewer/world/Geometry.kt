package app.linkpoint.viewer.world

import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.MeshTangentFrames
import app.linkpoint.core.scene.composeTrsMatrix
import app.linkpoint.viewer.world.shared.FilamentVertexLayout
import app.linkpoint.viewer.world.shared.PackedFilamentMeshFace
import app.linkpoint.viewer.world.shared.VertexCacheOptimizer
import app.linkpoint.viewer.world.shared.WireframeEdgeIndexBuilder
import com.google.android.filament.Box
import com.google.android.filament.Engine
import com.google.android.filament.IndexBuffer
import com.google.android.filament.VertexBuffer
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

/**
 * Reference-counted ownership handle for a Filament [VertexBuffer]/[IndexBuffer] pair shared across
 * one or more [GpuFace] slices of a consolidated object.
 *
 * Each referencing [GpuFace] releases its claim at most once via [GpuFace.destroy]; the underlying
 * GPU buffers are destroyed exactly once when the last referencing face retires.
 */
class SharedGpuBufferHandle internal constructor(
    initialRefCount: Int,
    private val destroyBuffers: () -> Unit,
) {
    private val refCount = AtomicInteger(initialRefCount.coerceAtLeast(1))
    private val destroyed = AtomicBoolean(false)

    val activeReferences: Int
        get() = refCount.get().coerceAtLeast(0)

    val isDestroyed: Boolean
        get() = destroyed.get()

    /** Decrement the reference count and destroy the shared buffers when it reaches zero. */
    fun release(): Boolean {
        val remaining = refCount.decrementAndGet()
        if (remaining <= 0 && destroyed.compareAndSet(false, true)) {
            destroyBuffers()
            return true
        }
        return false
    }
}

/**
 * Lazily allocates and manages a [DirectVertexBufferRing] for dynamic [GpuFace] vertex uploads.
 *
 * Static faces allocate zero direct buffers until the first dynamic update. Once active, CPU
 * writes rotate across [slotCount] (default 3) persistent native-order direct [ByteBuffer] slots
 * to match Android's triple-buffered swapchain and Filament's asynchronous `setBufferAt` upload
 * lifetime with zero steady-state allocations.
 */
internal class LazyDirectVertexBufferRing(
    val slotCount: Int = DirectVertexBufferRing.DEFAULT_SLOT_COUNT,
) {
    private var ring: DirectVertexBufferRing? = null

    init {
        require(slotCount >= 2) { "slotCount must be at least 2 (was $slotCount)" }
    }

    val isAllocated: Boolean
        get() = ring != null

    val byteCapacity: Int
        get() = ring?.byteCapacity ?: 0

    fun acquire(byteCount: Int): ByteBuffer {
        require(byteCount > 0) { "byteCount must be positive (was $byteCount)" }
        var current = ring
        if (current == null || current.byteCapacity < byteCount) {
            // Allocate a fresh ring without mutating or reusing the previous ring's buffers so
            // duplicated slices already handed to Filament remain intact while in flight.
            current = DirectVertexBufferRing(byteCapacity = byteCount, slotCount = slotCount)
            ring = current
        }
        val buf = current.acquire()
        buf.limit(byteCount)
        return buf
    }

    fun release() {
        ring?.release()
        ring = null
    }
}

/** GPU buffers for one face. Positions are in unit space; the entity transform scales and places them. */
class GpuFace(
    val vb: VertexBuffer,
    val ib: IndexBuffer,
    val indexCount: Int,
    val bounds: Box,
    val faceIndex: Int,
    val vertexCount: Int = 0,
    val isGpuSkinned: Boolean = false,
    val indexOffset: Int = 0,
    val useUintIndices: Boolean = vertexCount > 65535,
    internal val sharedBufferHandle: SharedGpuBufferHandle? = null,
    internal var wireframeTriangleIndices: IntArray? = null,
    internal val wireframeBaseVertex: Int = 0,
    val vertexLayout: FilamentVertexLayout = FilamentVertexLayout.FLOAT,
) {
    private val released = AtomicBoolean(false)
    private var dynamicVertexBufferRing: LazyDirectVertexBufferRing? = null
    private var dynamicTangentScratch: FloatArray? = null
    private var dynamicBitangentScratch: FloatArray? = null
    private var wireframeIb: IndexBuffer? = null
    var wireframeIndexCount: Int = 0
        private set

    /**
     * Lazily builds and uploads a deduplicated `LINES` [IndexBuffer] from [wireframeTriangleIndices]
     * only when wireframe mode is active. Returns `null` if no triangle indices are available.
     */
    fun ensureWireframeIndexBuffer(engine: Engine): IndexBuffer? {
        if (released.get()) return null
        wireframeIb?.let { return it }
        val srcTris = wireframeTriangleIndices ?: return null
        val lineIndices = WireframeEdgeIndexBuilder.buildLineIndices(srcTris, vertexCount)
        if (lineIndices.isEmpty()) return null
        val base = wireframeBaseVertex
        val needsUint = useUintIndices || (base + vertexCount) > 65535
        val indexType = if (needsUint) IndexBuffer.Builder.IndexType.UINT else IndexBuffer.Builder.IndexType.USHORT
        val byteCount = lineIndices.size * if (needsUint) 4 else 2
        val buf = ByteBuffer.allocateDirect(byteCount).order(ByteOrder.nativeOrder())
        if (needsUint) {
            for (idx in lineIndices) buf.putInt(idx + base)
        } else {
            for (idx in lineIndices) buf.putShort((idx + base).toShort())
        }
        buf.flip()
        val ib = IndexBuffer.Builder()
            .indexCount(lineIndices.size)
            .bufferType(indexType)
            .build(engine)
        ib.setBuffer(engine, buf, 0, byteCount)
        wireframeIb = ib
        wireframeIndexCount = lineIndices.size
        return ib
    }

    /** Releases the lazily-allocated wireframe [IndexBuffer] and retained CPU triangle indices when wireframe mode turns off or memory is trimmed. */
    fun destroyWireframeIndexBuffer(engine: Engine) {
        wireframeTriangleIndices = null
        val wib = wireframeIb ?: return
        wireframeIb = null
        wireframeIndexCount = 0
        engine.destroyIndexBuffer(wib)
    }

    /**
     * Lazily allocates and rotates across three persistent native-order direct vertex buffers so
     * Filament's asynchronous `setBufferAt` uploads never race with subsequent frames on Android's
     * triple-buffered swapchain while steady-state updates perform zero `ByteBuffer.allocateDirect`
     * allocations.
     */
    internal fun nextDynamicVertexBuffer(byteCount: Int): ByteBuffer {
        val ring = dynamicVertexBufferRing ?: LazyDirectVertexBufferRing().also { dynamicVertexBufferRing = it }
        return ring.acquire(byteCount)
    }

    internal fun tangentScratch(floatCount: Int): FloatArray {
        val existing = dynamicTangentScratch
        if (existing != null && existing.size >= floatCount) return existing
        return FloatArray(floatCount).also { dynamicTangentScratch = it }
    }

    internal fun bitangentScratch(floatCount: Int): FloatArray {
        val existing = dynamicBitangentScratch
        if (existing != null && existing.size >= floatCount) return existing
        return FloatArray(floatCount).also { dynamicBitangentScratch = it }
    }

    fun estimatedGpuBytes(): Long = estimatedGpuBytes(
        vertexCount = vertexCount,
        indexCount = indexCount,
        isGpuSkinned = isGpuSkinned,
        useUintIndices = useUintIndices,
        vertexLayout = vertexLayout,
        wireframeIndexCount = wireframeIndexCount,
        wireframeUseUintIndices = useUintIndices || (wireframeBaseVertex + vertexCount) > 65535,
    )

    fun destroy(engine: Engine) {
        if (!released.compareAndSet(false, true)) return
        destroyWireframeIndexBuffer(engine)
        dynamicVertexBufferRing?.release()
        dynamicVertexBufferRing = null
        dynamicTangentScratch = null
        dynamicBitangentScratch = null
        val handle = sharedBufferHandle
        if (handle != null) {
            val _ = handle.release()
        } else {
            engine.destroyVertexBuffer(vb)
            engine.destroyIndexBuffer(ib)
        }
    }

    companion object {
        internal fun estimatedGpuBytes(
            vertexCount: Int,
            indexCount: Int,
            isGpuSkinned: Boolean,
            useUintIndices: Boolean = vertexCount > 65535,
            vertexLayout: FilamentVertexLayout = FilamentVertexLayout.FLOAT,
            wireframeIndexCount: Int = 0,
            wireframeUseUintIndices: Boolean = useUintIndices,
        ): Long {
            val baseStride = vertexLayout.strideBytes.toLong()
            val vertexStride = if (isGpuSkinned) baseStride + Geometry.SKIN_STRIDE.toLong() else baseStride
            val indexStride = if (useUintIndices) 4L else 2L
            val wireframeIndexStride = if (wireframeUseUintIndices) 4L else 2L
            return vertexCount.toLong().coerceAtLeast(1L) * vertexStride +
                indexCount.toLong().coerceAtLeast(0L) * indexStride +
                wireframeIndexCount.toLong().coerceAtLeast(0L) * wireframeIndexStride
        }
    }
}

object Geometry {
    internal const val STRIDE = 12 + 8 + 8 // position (FLOAT3), tangent frame quaternion (SHORT4), uv (FLOAT2)
    internal const val COMPACT_STRIDE = 8 + 8 + 4 // position (HALF4, w=1.0), tangent frame quaternion (SHORT4), uv (HALF2)
    internal const val SKIN_STRIDE = 4 + 4 // BONE_INDICES (4 x ubyte) + BONE_WEIGHTS (4 x normalized ubyte)

    /**
     * Maximum absolute position coordinate eligible for binary16 `HALF4` packing.
     * Covers unit-space Second Life prims/meshes (`[-0.5, 0.5]`) and rigged avatar bodies (`~[-1.5, 1.5]`)
     * with sub-millimeter precision while automatically falling back to `FLOAT3` on large world-space
     * meshes such as terrain chunks.
     */
    internal const val MAX_COMPACT_POSITION_ABS = 4.0f

    /**
     * Maximum absolute UV coordinate eligible for binary16 `HALF2` packing.
     * Covers standard `[0, 1]` and low-repeat UVs with sub-texel precision while automatically
     * falling back to `FLOAT2` on large planar-projected tiled walls to avoid UV swimming.
     */
    internal const val MAX_COMPACT_UV_ABS = 4.0f
    private val DIRECT_CALLBACK_EXECUTOR = Executor { runnable -> runnable.run() }

    /**
     * Sanitize a position coordinate so malformed meshes never emit `NaN` or `±Inf` into GPU
     * vertex attributes.
     */
    internal fun sanitizePosition(value: Float): Float = if (value.isFinite()) value else 0f

    /**
     * Sanitize a UV coordinate for vertex attributes. Non-finite values (`NaN`, `±Inf`)
     * are clamped to `0f` so malformed meshes never emit `NaN` or infinity into GPU vertex
     * attributes.
     */
    internal fun sanitizeUv(value: Float): Float = if (value.isFinite()) value else 0f

    /** Write a `HALF4` position (`x, y, z, 1.0`, 8 bytes) into [out] at its current position. */
    internal fun putPositionHalf4(out: ByteBuffer, x: Float, y: Float, z: Float) {
        out.putShort(floatToHalfBits(sanitizePosition(x)))
            .putShort(floatToHalfBits(sanitizePosition(y)))
            .putShort(floatToHalfBits(sanitizePosition(z)))
            .putShort(HALF_ONE_BITS)
    }

    /** Write a `FLOAT2` UV pair (8 bytes) into [out] at its current position. */
    internal fun putUvFloat2(out: ByteBuffer, u: Float, v: Float) {
        out.putFloat(sanitizeUv(u)).putFloat(sanitizeUv(v))
    }

    /** Write a `HALF2` UV pair (4 bytes) into [out] at its current position. */
    internal fun putUvHalf2(out: ByteBuffer, u: Float, v: Float) {
        out.putShort(floatToHalfBits(sanitizeUv(u))).putShort(floatToHalfBits(sanitizeUv(v)))
    }

    /**
     * Fast precision-eligibility scan selecting [FilamentVertexLayout.COMPACT_HALF] (20 bytes/vertex)
     * when all finite positions and UVs fall within safe binary16 bounds, or
     * [FilamentVertexLayout.FLOAT] (28 bytes/vertex) otherwise.
     */
    internal fun selectVertexLayout(
        vertexCount: Int,
        positions: FloatArray,
        uvs: FloatArray,
    ): FilamentVertexLayout {
        if (vertexCount <= 0) return FilamentVertexLayout.COMPACT_HALF
        val posLimit = minOf(vertexCount * 3, positions.size)
        for (i in 0 until posLimit) {
            val v = positions[i]
            if (v.isFinite() && abs(v) > MAX_COMPACT_POSITION_ABS) {
                return FilamentVertexLayout.FLOAT
            }
        }
        val uvLimit = minOf(vertexCount * 2, uvs.size)
        for (i in 0 until uvLimit) {
            val v = uvs[i]
            if (v.isFinite() && abs(v) > MAX_COMPACT_UV_ABS) {
                return FilamentVertexLayout.FLOAT
            }
        }
        return FilamentVertexLayout.COMPACT_HALF
    }

    internal fun selectVertexLayout(face: MeshFace): FilamentVertexLayout = selectVertexLayout(face.vertexCount, face.positions, face.uvs)

    /**
     * Select one uniform [FilamentVertexLayout] for a consolidated multi-face `VertexBuffer`,
     * falling back to [FilamentVertexLayout.FLOAT] if any face requires full 32-bit float precision.
     */
    internal fun selectConsolidatedVertexLayout(faces: List<MeshFace>): FilamentVertexLayout {
        for (i in faces.indices) {
            if (selectVertexLayout(faces[i]) == FilamentVertexLayout.FLOAT) {
                return FilamentVertexLayout.FLOAT
            }
        }
        return FilamentVertexLayout.COMPACT_HALF
    }

    private fun widenCompactVertexBufferIntoFloat(src: ByteBuffer, vertexCount: Int, dst: ByteBuffer) {
        val dup = src.duplicate().order(ByteOrder.nativeOrder())
        dup.position(0)
        val safeCount = minOf(vertexCount, dup.capacity() / COMPACT_STRIDE)
        for (i in 0 until safeCount) {
            val px = decodeHalfBitsToFloat(dup.getShort())
            val py = decodeHalfBitsToFloat(dup.getShort())
            val pz = decodeHalfBitsToFloat(dup.getShort())
            val _ = dup.getShort() // w = 1.0
            val qx = dup.getShort()
            val qy = dup.getShort()
            val qz = dup.getShort()
            val qw = dup.getShort()
            val u = decodeHalfBitsToFloat(dup.getShort())
            val v = decodeHalfBitsToFloat(dup.getShort())
            dst.putFloat(px).putFloat(py).putFloat(pz)
            dst.putShort(qx).putShort(qy).putShort(qz).putShort(qw)
            dst.putFloat(u).putFloat(v)
        }
    }

    /** Layout metadata for consolidating multiple faces into one shared VertexBuffer and IndexBuffer. */
    internal class ConsolidatedIndexPlan(
        val totalVertices: Int,
        val totalIndices: Int,
        val useUintIndices: Boolean,
        val faceBaseVertices: IntArray,
        val faceIndexOffsets: IntArray,
    )

    internal fun computeConsolidatedLayout(
        vertexCounts: IntArray,
        indexCounts: IntArray,
    ): ConsolidatedIndexPlan {
        require(vertexCounts.size == indexCounts.size) {
            "vertexCounts (${vertexCounts.size}) and indexCounts (${indexCounts.size}) must match"
        }
        val count = vertexCounts.size
        val baseVertices = IntArray(count)
        val indexOffsets = IntArray(count)
        var totalVerts = 0
        var totalIdx = 0
        for (i in 0 until count) {
            baseVertices[i] = totalVerts
            indexOffsets[i] = totalIdx
            totalVerts += vertexCounts[i].coerceAtLeast(0)
            totalIdx += indexCounts[i].coerceAtLeast(0)
        }
        return ConsolidatedIndexPlan(
            totalVertices = totalVerts,
            totalIndices = totalIdx,
            useUintIndices = totalVerts > 65535,
            faceBaseVertices = baseVertices,
            faceIndexOffsets = indexOffsets,
        )
    }

    /** Pack all face indices into [out], offsetting each face's vertex indices by its base vertex. */
    internal fun packConsolidatedIndicesInto(
        faces: List<MeshFace>,
        plan: ConsolidatedIndexPlan,
        out: ByteBuffer,
    ) {
        val useUint = plan.useUintIndices
        for (faceIdx in faces.indices) {
            val baseVertex = plan.faceBaseVertices[faceIdx]
            val indices = faces[faceIdx].indices
            if (useUint) {
                for (i in indices) {
                    out.putInt(i + baseVertex)
                }
            } else {
                for (i in indices) {
                    out.putShort((i + baseVertex).toShort())
                }
            }
        }
    }

    /**
     * Pack pre-packed face index buffers into consolidated [out], widening `USHORT` to `UINT`
     * when [plan.useUintIndices] is true and offsetting each face's indices by its base vertex.
     */
    internal fun packConsolidatedPackedIndicesInto(
        packedFaces: List<PackedFilamentMeshFace>,
        plan: ConsolidatedIndexPlan,
        out: ByteBuffer,
    ) {
        val dstUint = plan.useUintIndices
        for (faceIdx in packedFaces.indices) {
            val p = packedFaces[faceIdx]
            val baseVertex = plan.faceBaseVertices[faceIdx]
            val src = p.indexBuffer.duplicate().order(ByteOrder.nativeOrder())
            src.position(0)
            val srcStride = if (p.useUintIndices) 4 else 2
            src.limit(minOf(src.capacity(), p.indexCount * srcStride))
            if (p.useUintIndices) {
                for (k in 0 until p.indexCount) {
                    val idx = src.getInt() + baseVertex
                    if (dstUint) out.putInt(idx) else out.putShort(idx.toShort())
                }
            } else {
                for (k in 0 until p.indexCount) {
                    val idx = (src.getShort().toInt() and 0xFFFF) + baseVertex
                    if (dstUint) out.putInt(idx) else out.putShort(idx.toShort())
                }
            }
        }
    }

    /** Pack bone indices and normalized weights for all [faces] sequentially into [out]. */
    internal fun packConsolidatedSkinInto(
        faces: List<MeshFace>,
        maxBoneIndex: Int,
        out: ByteBuffer,
    ) {
        val clampMax = maxBoneIndex.coerceIn(0, 255)
        for (f in faces) {
            val n = f.vertexCount
            val joints = f.skinJoints
            val weights = f.skinWeights
            for (i in 0 until n) {
                val base = i * 4
                packSkinVertexInto(
                    j0 = joints?.getOrNull(base) ?: 0,
                    j1 = joints?.getOrNull(base + 1) ?: 0,
                    j2 = joints?.getOrNull(base + 2) ?: 0,
                    j3 = joints?.getOrNull(base + 3) ?: 0,
                    w0 = weights?.getOrNull(base) ?: 0f,
                    w1 = weights?.getOrNull(base + 1) ?: 0f,
                    w2 = weights?.getOrNull(base + 2) ?: 0f,
                    w3 = weights?.getOrNull(base + 3) ?: 0f,
                    maxBoneIndex = clampMax,
                    out = out,
                )
            }
        }
    }

    /** Bitmask of negative object scale axes: bit 0 = X, bit 1 = Y, bit 2 = Z. */
    fun mirrorMask(sx: Float, sy: Float, sz: Float): Int = (if (sx < 0f) 1 else 0) or (if (sy < 0f) 2 else 0) or (if (sz < 0f) 4 else 0)

    /**
     * Mirror geometry vertices and normals across negative-scaled axes in unit space and flip
     * triangle winding when an odd number of axes are mirrored, keeping positive scale determinants
     * so backface culling never turns meshes inside-out.
     */
    fun mirrorFace(f: MeshFace, mask: Int): MeshFace {
        if (mask == 0) return f
        val mx = (mask and 1) != 0
        val my = (mask and 2) != 0
        val mz = (mask and 4) != 0
        val p = f.positions.copyOf()
        val n = f.normals.copyOf()
        var i = 0
        while (i + 2 < p.size) {
            if (mx) {
                p[i] = -p[i]
                n[i] = -n[i]
            }
            if (my) {
                p[i + 1] = -p[i + 1]
                n[i + 1] = -n[i + 1]
            }
            if (mz) {
                p[i + 2] = -p[i + 2]
                n[i + 2] = -n[i + 2]
            }
            i += 3
        }
        val flipWinding = (mask.countOneBits() and 1) == 1
        val idx = if (flipWinding) {
            f.indices.copyOf().also { out ->
                var t = 0
                while (t + 2 < out.size) {
                    val tmp = out[t + 1]
                    out[t + 1] = out[t + 2]
                    out[t + 2] = tmp
                    t += 3
                }
            }
        } else {
            f.indices
        }
        return MeshFace(f.faceIndex, p, n, f.uvs, idx, f.skinJoints, f.skinWeights)
    }

    /** Fallback pooled direct scratch slabs when callers do not supply a shared pool. */
    private val defaultScratchPool = NativeBufferPool(
        minSlabBytes = 4 * 1024,
        maxRetainedSlabBytes = 2 * 1024 * 1024,
        maxTotalRetainedBytes = 8L * 1024L * 1024L,
    )

    internal val scratchPoolPooledBytes: Long
        get() = defaultScratchPool.pooledBytes

    /** Release retained fallback native scratch slabs when tearing down the renderer or trimming memory. */
    fun releaseScratchBuffers() {
        defaultScratchPool.clear()
    }

    private fun packFaceVerticesInto(
        f: MeshFace,
        out: ByteBuffer,
        vertexLayout: FilamentVertexLayout = FilamentVertexLayout.FLOAT,
        tangentScratch: FloatArray? = null,
        bitangentScratch: FloatArray? = null,
    ): Pair<FloatArray, FloatArray> {
        val n = f.vertexCount
        if (n <= 0) {
            return floatArrayOf(0f, 0f, 0f) to floatArrayOf(1e-4f, 1e-4f, 1e-4f)
        }
        val bounds = FloatArray(6)
        packVerticesAppendingInto(
            vertexCount = n,
            positions = f.positions,
            normals = f.normals,
            uvs = f.uvs,
            indices = f.indices,
            out = out,
            outBoundsMinMax = bounds,
            vertexLayout = vertexLayout,
            tangentScratch = tangentScratch,
            bitangentScratch = bitangentScratch,
        )
        val minX = bounds[0]
        val minY = bounds[1]
        val minZ = bounds[2]
        val maxX = bounds[3]
        val maxY = bounds[4]
        val maxZ = bounds[5]
        val c = floatArrayOf((minX + maxX) / 2f, (minY + maxY) / 2f, (minZ + maxZ) / 2f)
        val h = floatArrayOf(
            ((maxX - minX) / 2f).coerceAtLeast(1e-4f),
            ((maxY - minY) / 2f).coerceAtLeast(1e-4f),
            ((maxZ - minZ) / 2f).coerceAtLeast(1e-4f),
        )
        return c to h
    }

    private fun packVertices(
        f: MeshFace,
        vertexLayout: FilamentVertexLayout,
        tangentScratch: FloatArray? = null,
        bitangentScratch: FloatArray? = null,
    ): Triple<ByteBuffer, FloatArray, FloatArray> {
        val data = ByteBuffer.allocateDirect(f.vertexCount * vertexLayout.strideBytes).order(ByteOrder.nativeOrder())
        val (c, h) = packFaceVerticesInto(f, data, vertexLayout, tangentScratch, bitangentScratch)
        data.flip()
        return Triple(data, c, h)
    }

    private fun packIndexBuffer(f: MeshFace): Pair<ByteBuffer, Boolean> {
        val big = f.vertexCount > 65535
        val ibData = ByteBuffer.allocateDirect(f.indices.size * if (big) 4 else 2).order(ByteOrder.nativeOrder())
        if (big) for (i in f.indices) ibData.putInt(i) else for (i in f.indices) ibData.putShort(i.toShort())
        ibData.flip()
        return ibData to big
    }

    /** Pack a static [MeshFace] into reusable direct buffers for Filament (and shared pool retention) using pure-Kotlin tangent-frame quaternions. */
    fun packStaticFace(
        f: MeshFace,
        @Suppress("UNUSED_PARAMETER") scratchPool: NativeBufferPool = defaultScratchPool,
        tangentScratch: FloatArray? = null,
        bitangentScratch: FloatArray? = null,
        vertexLayout: FilamentVertexLayout? = null,
    ): PackedFilamentMeshFace {
        val resolvedLayout = vertexLayout ?: selectVertexLayout(f)
        val (data, c, h) = packVertices(f, resolvedLayout, tangentScratch, bitangentScratch)
        val (ibData, big) = packIndexBuffer(f)
        return PackedFilamentMeshFace(
            faceIndex = f.faceIndex,
            vertexCount = f.vertexCount,
            indexCount = f.indices.size,
            isGpuSkinned = false,
            useUintIndices = big,
            vertexBuffer = data,
            skinBuffer = null,
            indexBuffer = ibData,
            boundsCenter = c,
            boundsHalfExtents = h,
            vertexLayout = resolvedLayout,
        )
    }

    /**
     * Pack one rigged vertex's 4 bone indices (`UBYTE4`) and 4 normalized bone weights (`UBYTE4`)
     * into [out] as an 8-byte ([SKIN_STRIDE]) record.
     *
     * Positive finite weights are normalized to sum to 1, scaled by 255, and rounded using the
     * largest-remainder method (deterministic tie-break by lowest slot index) so the four unsigned
     * bytes always sum to exactly 255 without overflow. Non-finite, negative, or all-zero weights
     * fall back to `(255, 0, 0, 0)` on slot 0.
     */
    internal fun packSkinVertexInto(
        j0: Int,
        j1: Int,
        j2: Int,
        j3: Int,
        w0: Float,
        w1: Float,
        w2: Float,
        w3: Float,
        maxBoneIndex: Int,
        out: ByteBuffer,
    ) {
        val clampMax = maxBoneIndex.coerceIn(0, 255)
        val cj0 = j0.coerceIn(0, clampMax)
        val cj1 = j1.coerceIn(0, clampMax)
        val cj2 = j2.coerceIn(0, clampMax)
        val cj3 = j3.coerceIn(0, clampMax)

        val allFinite = w0.isFinite() && w1.isFinite() && w2.isFinite() && w3.isFinite()
        val sw0 = if (allFinite && w0 > 0f) w0 else 0f
        val sw1 = if (allFinite && w1 > 0f) w1 else 0f
        val sw2 = if (allFinite && w2 > 0f) w2 else 0f
        val sw3 = if (allFinite && w3 > 0f) w3 else 0f
        val sum = sw0.toDouble() + sw1.toDouble() + sw2.toDouble() + sw3.toDouble()

        var q0: Int
        var q1: Int
        var q2: Int
        var q3: Int
        if (sum > 1e-5 && sum.isFinite()) {
            val scale = 255.0 / sum
            val s0 = sw0 * scale
            val s1 = sw1 * scale
            val s2 = sw2 * scale
            val s3 = sw3 * scale
            q0 = s0.toInt().coerceIn(0, 255)
            q1 = s1.toInt().coerceIn(0, 255)
            q2 = s2.toInt().coerceIn(0, 255)
            q3 = s3.toInt().coerceIn(0, 255)
            var r0 = s0 - q0
            var r1 = s1 - q1
            var r2 = s2 - q2
            var r3 = s3 - q3
            var rem = 255 - (q0 + q1 + q2 + q3)
            while (rem > 0) {
                var bestIdx = 0
                var bestRem = r0
                if (r1 > bestRem) {
                    bestIdx = 1
                    bestRem = r1
                }
                if (r2 > bestRem) {
                    bestIdx = 2
                    bestRem = r2
                }
                if (r3 > bestRem) {
                    bestIdx = 3
                }
                when (bestIdx) {
                    0 -> {
                        q0++
                        r0 = -1.0
                    }

                    1 -> {
                        q1++
                        r1 = -1.0
                    }

                    2 -> {
                        q2++
                        r2 = -1.0
                    }

                    else -> {
                        q3++
                        r3 = -1.0
                    }
                }
                rem--
            }
        } else {
            q0 = 255
            q1 = 0
            q2 = 0
            q3 = 0
        }

        out.put(cj0.toByte()).put(cj1.toByte()).put(cj2.toByte()).put(cj3.toByte())
        out.put(q0.toByte()).put(q1.toByte()).put(q2.toByte()).put(q3.toByte())
    }

    /**
     * Pack per-vertex bone indices and normalized `UBYTE4` weights for [vertexCount] vertices into
     * a direct native-order [ByteBuffer] of `vertexCount * SKIN_STRIDE` bytes.
     */
    internal fun packSkinBuffer(
        vertexCount: Int,
        joints: IntArray?,
        weights: FloatArray?,
        maxBoneIndex: Int,
    ): ByteBuffer {
        val skinData = ByteBuffer.allocateDirect(vertexCount * SKIN_STRIDE).order(ByteOrder.nativeOrder())
        val clampMax = maxBoneIndex.coerceIn(0, 255)
        for (i in 0 until vertexCount) {
            val base = i * 4
            packSkinVertexInto(
                j0 = joints?.getOrNull(base) ?: 0,
                j1 = joints?.getOrNull(base + 1) ?: 0,
                j2 = joints?.getOrNull(base + 2) ?: 0,
                j3 = joints?.getOrNull(base + 3) ?: 0,
                w0 = weights?.getOrNull(base) ?: 0f,
                w1 = weights?.getOrNull(base + 1) ?: 0f,
                w2 = weights?.getOrNull(base + 2) ?: 0f,
                w3 = weights?.getOrNull(base + 3) ?: 0f,
                maxBoneIndex = clampMax,
                out = skinData,
            )
        }
        skinData.flip()
        return skinData
    }

    /** Pack a bind-pose rigged [MeshFace] into reusable direct buffers for Filament GPU skinning. */
    fun packRiggedFace(
        f: MeshFace,
        maxBoneIndex: Int,
        @Suppress("UNUSED_PARAMETER") scratchPool: NativeBufferPool = defaultScratchPool,
        tangentScratch: FloatArray? = null,
        bitangentScratch: FloatArray? = null,
        vertexLayout: FilamentVertexLayout? = null,
        optimizeCache: Boolean = true,
        remapVertexFetch: Boolean = true,
    ): PackedFilamentMeshFace {
        val effectiveFace = if (optimizeCache) VertexCacheOptimizer.optimizeFace(f, remapVertexFetch = remapVertexFetch) else f
        val n = effectiveFace.vertexCount
        val resolvedLayout = vertexLayout ?: selectVertexLayout(effectiveFace)
        val (data, c, h) = packVertices(effectiveFace, resolvedLayout, tangentScratch, bitangentScratch)
        val skinData = packSkinBuffer(n, effectiveFace.skinJoints, effectiveFace.skinWeights, maxBoneIndex)
        val (ibData, big) = packIndexBuffer(effectiveFace)
        val paddedHalf = floatArrayOf(
            (h[0] + 0.5f).coerceAtLeast(1.0f),
            (h[1] + 0.5f).coerceAtLeast(1.0f),
            (h[2] + 0.5f).coerceAtLeast(1.2f),
        )
        return PackedFilamentMeshFace(
            faceIndex = effectiveFace.faceIndex,
            vertexCount = n,
            indexCount = effectiveFace.indices.size,
            isGpuSkinned = true,
            useUintIndices = big,
            vertexBuffer = data,
            skinBuffer = skinData,
            indexBuffer = ibData,
            boundsCenter = c,
            boundsHalfExtents = paddedHalf,
            vertexLayout = resolvedLayout,
        )
    }

    private fun buildVertexBuffer(
        engine: Engine,
        vertexCount: Int,
        isGpuSkinned: Boolean,
        vertexLayout: FilamentVertexLayout = FilamentVertexLayout.FLOAT,
    ): VertexBuffer {
        val vbBuilder = VertexBuffer.Builder()
            .bufferCount(if (isGpuSkinned) 2 else 1)
            .vertexCount(vertexCount)
        when (vertexLayout) {
            FilamentVertexLayout.COMPACT_HALF -> {
                vbBuilder
                    .attribute(VertexBuffer.VertexAttribute.POSITION, 0, VertexBuffer.AttributeType.HALF4, 0, COMPACT_STRIDE)
                    .attribute(VertexBuffer.VertexAttribute.TANGENTS, 0, VertexBuffer.AttributeType.SHORT4, 8, COMPACT_STRIDE)
                    .normalized(VertexBuffer.VertexAttribute.TANGENTS)
                    .attribute(VertexBuffer.VertexAttribute.UV0, 0, VertexBuffer.AttributeType.HALF2, 16, COMPACT_STRIDE)
            }

            FilamentVertexLayout.FLOAT -> {
                vbBuilder
                    .attribute(VertexBuffer.VertexAttribute.POSITION, 0, VertexBuffer.AttributeType.FLOAT3, 0, STRIDE)
                    .attribute(VertexBuffer.VertexAttribute.TANGENTS, 0, VertexBuffer.AttributeType.SHORT4, 12, STRIDE)
                    .normalized(VertexBuffer.VertexAttribute.TANGENTS)
                    .attribute(VertexBuffer.VertexAttribute.UV0, 0, VertexBuffer.AttributeType.FLOAT2, 20, STRIDE)
            }
        }
        if (isGpuSkinned) {
            vbBuilder
                .attribute(VertexBuffer.VertexAttribute.BONE_INDICES, 1, VertexBuffer.AttributeType.UBYTE4, 0, SKIN_STRIDE)
                .attribute(VertexBuffer.VertexAttribute.BONE_WEIGHTS, 1, VertexBuffer.AttributeType.UBYTE4, 4, SKIN_STRIDE)
                .normalized(VertexBuffer.VertexAttribute.BONE_WEIGHTS)
        }
        return vbBuilder.build(engine)
    }

    private fun buildIndexBuffer(engine: Engine, indexCount: Int, useUintIndices: Boolean): IndexBuffer = IndexBuffer.Builder()
        .indexCount(indexCount)
        .bufferType(if (useUintIndices) IndexBuffer.Builder.IndexType.UINT else IndexBuffer.Builder.IndexType.USHORT)
        .build(engine)

    private fun releaseOnceCallback(pool: NativeBufferPool, buffer: ByteBuffer): Runnable {
        val released = AtomicBoolean(false)
        return Runnable {
            if (released.compareAndSet(false, true)) {
                pool.release(buffer)
            }
        }
    }

    private fun submitVertexBuffer(
        engine: Engine,
        vb: VertexBuffer,
        bufferIndex: Int,
        buffer: ByteBuffer,
        byteCount: Int,
        stagingPool: NativeBufferPool?,
    ) {
        if (stagingPool != null) {
            vb.setBufferAt(
                engine,
                bufferIndex,
                buffer,
                0,
                byteCount,
                DIRECT_CALLBACK_EXECUTOR,
                releaseOnceCallback(stagingPool, buffer),
            )
        } else {
            vb.setBufferAt(engine, bufferIndex, buffer, 0, byteCount)
        }
    }

    private fun submitIndexBuffer(
        engine: Engine,
        ib: IndexBuffer,
        buffer: ByteBuffer,
        byteCount: Int,
        stagingPool: NativeBufferPool?,
    ) {
        if (stagingPool != null) {
            ib.setBuffer(
                engine,
                buffer,
                0,
                byteCount,
                DIRECT_CALLBACK_EXECUTOR,
                releaseOnceCallback(stagingPool, buffer),
            )
        } else {
            ib.setBuffer(engine, buffer, 0, byteCount)
        }
    }

    /**
     * Scoped zero-allocation exception cleanup guard for a newly created vertex/index buffer pair.
     * Destroys any created [IB] and [VB] (attaching secondary cleanup failures via
     * [Throwable.addSuppressed]) whenever any step after creation throws.
     */
    internal inline fun <VB : Any, IB : Any, R> withMeshGpuBuffers(
        buildVertexBuffer: () -> VB,
        uploadVertexStreams: (VB) -> Unit,
        buildIndexBuffer: () -> IB,
        uploadIndexStream: (IB) -> Unit,
        destroyVertexBuffer: (VB) -> Unit,
        destroyIndexBuffer: (IB) -> Unit,
        buildResult: (VB, IB) -> R,
    ): R {
        var vb: VB? = null
        var ib: IB? = null
        try {
            val createdVb = buildVertexBuffer()
            vb = createdVb
            uploadVertexStreams(createdVb)
            val createdIb = buildIndexBuffer()
            ib = createdIb
            uploadIndexStream(createdIb)
            return buildResult(createdVb, createdIb)
        } catch (err: Throwable) {
            ib?.let { createdIb ->
                try {
                    destroyIndexBuffer(createdIb)
                } catch (cleanupErr: Throwable) {
                    err.addSuppressed(cleanupErr)
                }
            }
            vb?.let { createdVb ->
                try {
                    destroyVertexBuffer(createdVb)
                } catch (cleanupErr: Throwable) {
                    err.addSuppressed(cleanupErr)
                }
            }
            throw err
        }
    }

    /**
     * Scoped zero-allocation staging-pool and GPU-buffer guard shared by consolidated mesh uploads.
     * Destroys any created `ib` and `vb` on failure while releasing only un-handed-off
     * [NativeBufferPool] slabs in `finally`.
     */
    internal inline fun <VB : Any, IB : Any, R> uploadConsolidatedMeshBuffers(
        vertexBytes: Int,
        skinBytes: Int,
        indexBytes: Int,
        isGpuSkinned: Boolean,
        stagingPool: NativeBufferPool?,
        packBuffers: (vertexSlab: ByteBuffer, skinSlab: ByteBuffer?, indexSlab: ByteBuffer) -> Unit,
        buildVertexBuffer: () -> VB,
        submitVertexStream: (vb: VB, bufferIndex: Int, buffer: ByteBuffer, byteCount: Int) -> Unit,
        buildIndexBuffer: () -> IB,
        submitIndexStream: (ib: IB, buffer: ByteBuffer, byteCount: Int) -> Unit,
        destroyVertexBuffer: (VB) -> Unit,
        destroyIndexBuffer: (IB) -> Unit,
        buildResult: (VB, IB) -> R,
    ): R {
        val vertexSlab = stagingPool?.acquire(vertexBytes)
            ?: ByteBuffer.allocateDirect(vertexBytes).order(ByteOrder.nativeOrder())
        var skinSlab: ByteBuffer? = null
        var indexSlab: ByteBuffer? = null
        var vertexHandedOff = false
        var skinHandedOff = false
        var indexHandedOff = false
        try {
            if (isGpuSkinned) {
                skinSlab = stagingPool?.acquire(skinBytes)
                    ?: ByteBuffer.allocateDirect(skinBytes).order(ByteOrder.nativeOrder())
            }
            indexSlab = stagingPool?.acquire(indexBytes)
                ?: ByteBuffer.allocateDirect(indexBytes).order(ByteOrder.nativeOrder())

            packBuffers(vertexSlab, skinSlab, indexSlab)

            return withMeshGpuBuffers(
                buildVertexBuffer = buildVertexBuffer,
                uploadVertexStreams = { vb ->
                    submitVertexStream(vb, 0, vertexSlab, vertexBytes)
                    vertexHandedOff = true
                    val activeSkinSlab = skinSlab
                    if (isGpuSkinned && activeSkinSlab != null) {
                        submitVertexStream(vb, 1, activeSkinSlab, skinBytes)
                        skinHandedOff = true
                    }
                },
                buildIndexBuffer = buildIndexBuffer,
                uploadIndexStream = { ib ->
                    submitIndexStream(ib, indexSlab, indexBytes)
                    indexHandedOff = true
                },
                destroyVertexBuffer = destroyVertexBuffer,
                destroyIndexBuffer = destroyIndexBuffer,
                buildResult = buildResult,
            )
        } finally {
            if (stagingPool != null) {
                if (!indexHandedOff) stagingPool.release(indexSlab)
                if (!skinHandedOff) stagingPool.release(skinSlab)
                if (!vertexHandedOff) stagingPool.release(vertexSlab)
            }
        }
    }

    /** Upload a pre-packed [PackedFilamentMeshFace] directly into Filament GPU buffers. */
    fun uploadPacked(
        engine: Engine,
        packed: PackedFilamentMeshFace,
        retainWireframeIndices: Boolean = false,
    ): GpuFace = withMeshGpuBuffers(
        buildVertexBuffer = { buildVertexBuffer(engine, packed.vertexCount, packed.isGpuSkinned, packed.vertexLayout) },
        uploadVertexStreams = { vb ->
            val vertexBytes = packed.vertexCount * packed.vertexLayout.strideBytes
            val vView = packed.vertexBuffer.duplicate().order(ByteOrder.nativeOrder())
            vView.position(0)
            vView.limit(minOf(vView.capacity(), vertexBytes))
            vb.setBufferAt(engine, 0, vView, 0, vView.remaining())
            val skin = packed.skinBuffer
            if (packed.isGpuSkinned && skin != null) {
                val sView = skin.duplicate().order(ByteOrder.nativeOrder())
                sView.position(0)
                sView.limit(minOf(sView.capacity(), packed.vertexCount * SKIN_STRIDE))
                vb.setBufferAt(engine, 1, sView, 0, sView.remaining())
            }
        },
        buildIndexBuffer = { buildIndexBuffer(engine, packed.indexCount, packed.useUintIndices) },
        uploadIndexStream = { ib ->
            val indexBytes = packed.indexCount * if (packed.useUintIndices) 4 else 2
            val iView = packed.indexBuffer.duplicate().order(ByteOrder.nativeOrder())
            iView.position(0)
            iView.limit(minOf(iView.capacity(), indexBytes))
            ib.setBuffer(engine, iView, 0, iView.remaining())
        },
        destroyVertexBuffer = { vb -> engine.destroyVertexBuffer(vb) },
        destroyIndexBuffer = { ib -> engine.destroyIndexBuffer(ib) },
        buildResult = { vb, ib ->
            val c = packed.boundsCenter
            val h = packed.boundsHalfExtents
            GpuFace(
                vb = vb,
                ib = ib,
                indexCount = packed.indexCount,
                bounds = Box(c[0], c[1], c[2], h[0], h[1], h[2]),
                faceIndex = packed.faceIndex,
                vertexCount = packed.vertexCount,
                isGpuSkinned = packed.isGpuSkinned,
                indexOffset = 0,
                useUintIndices = packed.useUintIndices,
                wireframeTriangleIndices = resolveRetainedWireframeIndices(
                    retainWireframeIndices = retainWireframeIndices,
                    indexBuffer = packed.indexBuffer,
                    indexCount = packed.indexCount,
                    useUintIndices = packed.useUintIndices,
                ),
                wireframeBaseVertex = 0,
                vertexLayout = packed.vertexLayout,
            )
        },
    )

    /**
     * Upload a list of pre-packed [PackedFilamentMeshFace]s into one consolidated Filament
     * [VertexBuffer] (plus optional skin stream) and one consolidated [IndexBuffer] shared across
     * all faces via a reference-counted [SharedGpuBufferHandle].
     *
     * When [stagingPool] is non-null (backend swap pin inactive), temporary consolidated staging
     * slabs are borrowed from [stagingPool] and returned inside Filament upload completion
     * callbacks. Input [PackedFilamentMeshFace] slabs are never released to [stagingPool].
     */
    fun uploadPacked(
        engine: Engine,
        packedFaces: List<PackedFilamentMeshFace>,
        stagingPool: NativeBufferPool? = null,
        retainWireframeIndices: Boolean = false,
    ): List<GpuFace> {
        if (packedFaces.isEmpty()) return emptyList()
        if (packedFaces.size == 1) {
            return listOf(uploadPacked(engine, packedFaces[0], retainWireframeIndices = retainWireframeIndices))
        }

        val plan = computeConsolidatedLayout(
            vertexCounts = IntArray(packedFaces.size) { packedFaces[it].vertexCount },
            indexCounts = IntArray(packedFaces.size) { packedFaces[it].indexCount },
        )
        if (plan.totalVertices <= 0 || plan.totalIndices <= 0) return emptyList()
        val isGpuSkinned = packedFaces.all { it.isGpuSkinned && it.skinBuffer != null }
        val consolidatedLayout = if (packedFaces.all { it.vertexLayout == FilamentVertexLayout.COMPACT_HALF }) {
            FilamentVertexLayout.COMPACT_HALF
        } else {
            FilamentVertexLayout.FLOAT
        }
        val vertexBytes = plan.totalVertices * consolidatedLayout.strideBytes
        val skinBytes = if (isGpuSkinned) plan.totalVertices * SKIN_STRIDE else 0
        val indexBytes = plan.totalIndices * if (plan.useUintIndices) 4 else 2

        return uploadConsolidatedMeshBuffers(
            vertexBytes = vertexBytes,
            skinBytes = skinBytes,
            indexBytes = indexBytes,
            isGpuSkinned = isGpuSkinned,
            stagingPool = stagingPool,
            packBuffers = { vertexSlab, skinSlab, indexSlab ->
                for (p in packedFaces) {
                    if (p.vertexLayout == consolidatedLayout) {
                        val srcV = p.vertexBuffer.duplicate().order(ByteOrder.nativeOrder())
                        srcV.position(0)
                        srcV.limit(minOf(srcV.capacity(), p.vertexCount * consolidatedLayout.strideBytes))
                        vertexSlab.put(srcV)
                    } else {
                        widenCompactVertexBufferIntoFloat(p.vertexBuffer, p.vertexCount, vertexSlab)
                    }
                    if (isGpuSkinned) {
                        val srcS = p.skinBuffer!!.duplicate().order(ByteOrder.nativeOrder())
                        srcS.position(0)
                        srcS.limit(minOf(srcS.capacity(), p.vertexCount * SKIN_STRIDE))
                        skinSlab!!.put(srcS)
                    }
                }
                vertexSlab.flip()
                skinSlab?.flip()
                packConsolidatedPackedIndicesInto(packedFaces, plan, indexSlab)
                indexSlab.flip()
            },
            buildVertexBuffer = { buildVertexBuffer(engine, plan.totalVertices, isGpuSkinned, consolidatedLayout) },
            submitVertexStream = { vb, bufferIndex, buffer, byteCount ->
                submitVertexBuffer(engine, vb, bufferIndex, buffer, byteCount, stagingPool)
            },
            buildIndexBuffer = { buildIndexBuffer(engine, plan.totalIndices, plan.useUintIndices) },
            submitIndexStream = { ib, buffer, byteCount ->
                submitIndexBuffer(engine, ib, buffer, byteCount, stagingPool)
            },
            destroyVertexBuffer = { vb -> engine.destroyVertexBuffer(vb) },
            destroyIndexBuffer = { ib -> engine.destroyIndexBuffer(ib) },
            buildResult = { vb, ib ->
                val handle = SharedGpuBufferHandle(initialRefCount = packedFaces.size) {
                    engine.destroyVertexBuffer(vb)
                    engine.destroyIndexBuffer(ib)
                }
                List(packedFaces.size) { i ->
                    val p = packedFaces[i]
                    val c = p.boundsCenter
                    val h = p.boundsHalfExtents
                    GpuFace(
                        vb = vb,
                        ib = ib,
                        indexCount = p.indexCount,
                        bounds = Box(c[0], c[1], c[2], h[0], h[1], h[2]),
                        faceIndex = p.faceIndex,
                        vertexCount = p.vertexCount,
                        isGpuSkinned = isGpuSkinned,
                        indexOffset = plan.faceIndexOffsets[i],
                        useUintIndices = plan.useUintIndices,
                        sharedBufferHandle = handle,
                        wireframeTriangleIndices = resolveRetainedWireframeIndices(
                            retainWireframeIndices = retainWireframeIndices,
                            indexBuffer = p.indexBuffer,
                            indexCount = p.indexCount,
                            useUintIndices = p.useUintIndices,
                        ),
                        wireframeBaseVertex = plan.faceBaseVertices[i],
                        vertexLayout = consolidatedLayout,
                    )
                }
            },
        )
    }

    private fun uploadConsolidated(
        engine: Engine,
        faces: List<MeshFace>,
        isGpuSkinned: Boolean,
        maxBoneIndex: Int,
        stagingPool: NativeBufferPool,
        optimizeCache: Boolean = false,
        remapVertexFetch: Boolean = true,
        retainWireframeIndices: Boolean = false,
    ): List<GpuFace> {
        if (faces.isEmpty()) return emptyList()
        val effectiveFaces = if (optimizeCache) {
            faces.map { VertexCacheOptimizer.optimizeFace(it, remapVertexFetch = remapVertexFetch) }
        } else {
            faces
        }
        val plan = computeConsolidatedLayout(
            vertexCounts = IntArray(effectiveFaces.size) { effectiveFaces[it].vertexCount },
            indexCounts = IntArray(effectiveFaces.size) { effectiveFaces[it].indices.size },
        )
        if (plan.totalVertices <= 0 || plan.totalIndices <= 0) return emptyList()
        val consolidatedLayout = selectConsolidatedVertexLayout(effectiveFaces)
        val vertexBytes = plan.totalVertices * consolidatedLayout.strideBytes
        val skinBytes = if (isGpuSkinned) plan.totalVertices * SKIN_STRIDE else 0
        val indexBytes = plan.totalIndices * if (plan.useUintIndices) 4 else 2

        val centers = Array(effectiveFaces.size) { FloatArray(3) }
        val halfExtents = Array(effectiveFaces.size) { FloatArray(3) }

        return uploadConsolidatedMeshBuffers(
            vertexBytes = vertexBytes,
            skinBytes = skinBytes,
            indexBytes = indexBytes,
            isGpuSkinned = isGpuSkinned,
            stagingPool = stagingPool,
            packBuffers = { vertexSlab, skinSlab, indexSlab ->
                for (i in effectiveFaces.indices) {
                    val (c, h) = packFaceVerticesInto(effectiveFaces[i], vertexSlab, consolidatedLayout)
                    centers[i] = c
                    halfExtents[i] = if (isGpuSkinned) {
                        floatArrayOf(
                            (h[0] + 0.5f).coerceAtLeast(1.0f),
                            (h[1] + 0.5f).coerceAtLeast(1.0f),
                            (h[2] + 0.5f).coerceAtLeast(1.2f),
                        )
                    } else {
                        h
                    }
                }
                vertexSlab.flip()

                if (isGpuSkinned && skinSlab != null) {
                    packConsolidatedSkinInto(effectiveFaces, maxBoneIndex, skinSlab)
                    skinSlab.flip()
                }

                packConsolidatedIndicesInto(effectiveFaces, plan, indexSlab)
                indexSlab.flip()
            },
            buildVertexBuffer = { buildVertexBuffer(engine, plan.totalVertices, isGpuSkinned, consolidatedLayout) },
            submitVertexStream = { vb, bufferIndex, buffer, byteCount ->
                submitVertexBuffer(engine, vb, bufferIndex, buffer, byteCount, stagingPool)
            },
            buildIndexBuffer = { buildIndexBuffer(engine, plan.totalIndices, plan.useUintIndices) },
            submitIndexStream = { ib, buffer, byteCount ->
                submitIndexBuffer(engine, ib, buffer, byteCount, stagingPool)
            },
            destroyVertexBuffer = { vb -> engine.destroyVertexBuffer(vb) },
            destroyIndexBuffer = { ib -> engine.destroyIndexBuffer(ib) },
            buildResult = { vb, ib ->
                val handle = if (effectiveFaces.size > 1) {
                    SharedGpuBufferHandle(initialRefCount = effectiveFaces.size) {
                        engine.destroyVertexBuffer(vb)
                        engine.destroyIndexBuffer(ib)
                    }
                } else {
                    null
                }
                List(effectiveFaces.size) { i ->
                    val f = effectiveFaces[i]
                    val c = centers[i]
                    val h = halfExtents[i]
                    GpuFace(
                        vb = vb,
                        ib = ib,
                        indexCount = f.indices.size,
                        bounds = Box(c[0], c[1], c[2], h[0], h[1], h[2]),
                        faceIndex = f.faceIndex,
                        vertexCount = f.vertexCount,
                        isGpuSkinned = isGpuSkinned,
                        indexOffset = plan.faceIndexOffsets[i],
                        useUintIndices = plan.useUintIndices,
                        sharedBufferHandle = handle,
                        wireframeTriangleIndices = resolveRetainedWireframeIndices(retainWireframeIndices, f.indices),
                        wireframeBaseVertex = plan.faceBaseVertices[i],
                        vertexLayout = consolidatedLayout,
                    )
                }
            },
        )
    }

    internal fun resolveRetainedWireframeIndices(
        retainWireframeIndices: Boolean,
        indexBuffer: ByteBuffer,
        indexCount: Int,
        useUintIndices: Boolean,
    ): IntArray? = if (retainWireframeIndices) {
        extractIndicesFromPackedBuffer(indexBuffer, indexCount, useUintIndices)
    } else {
        null
    }

    internal fun resolveRetainedWireframeIndices(
        retainWireframeIndices: Boolean,
        indices: IntArray,
    ): IntArray? = if (retainWireframeIndices) indices else null

    private fun extractIndicesFromPackedBuffer(
        indexBuffer: ByteBuffer,
        indexCount: Int,
        useUintIndices: Boolean,
    ): IntArray {
        if (indexCount <= 0) return IntArray(0)
        val src = indexBuffer.duplicate().order(ByteOrder.nativeOrder())
        src.position(0)
        val stride = if (useUintIndices) 4 else 2
        val safeCount = minOf(indexCount, src.capacity() / stride)
        val out = IntArray(safeCount)
        if (useUintIndices) {
            for (k in 0 until safeCount) out[k] = src.int
        } else {
            for (k in 0 until safeCount) out[k] = src.short.toInt() and 0xFFFF
        }
        return out
    }

    /**
     * Pack and upload all static [faces] of one object into a single consolidated Filament
     * [VertexBuffer] and [IndexBuffer], recycling transient staging slabs through [stagingPool]
     * inside Filament upload completion callbacks.
     */
    fun uploadConsolidatedStatic(
        engine: Engine,
        faces: List<MeshFace>,
        stagingPool: NativeBufferPool = defaultScratchPool,
        retainWireframeIndices: Boolean = false,
    ): List<GpuFace> = uploadConsolidated(
        engine = engine,
        faces = faces,
        isGpuSkinned = false,
        maxBoneIndex = 0,
        stagingPool = stagingPool,
        retainWireframeIndices = retainWireframeIndices,
    )

    /**
     * Pack and upload all bind-pose GPU-skinned [faces] of one rigged mesh or avatar body into a
     * single consolidated Filament [VertexBuffer] (vertex + skin streams) and [IndexBuffer],
     * recycling transient staging slabs through [stagingPool] inside Filament completion callbacks.
     */
    fun uploadConsolidatedRigged(
        engine: Engine,
        faces: List<MeshFace>,
        maxBoneIndex: Int,
        stagingPool: NativeBufferPool = defaultScratchPool,
        optimizeCache: Boolean = true,
        remapVertexFetch: Boolean = true,
        retainWireframeIndices: Boolean = false,
    ): List<GpuFace> = uploadConsolidated(
        engine = engine,
        faces = faces,
        isGpuSkinned = true,
        maxBoneIndex = maxBoneIndex,
        stagingPool = stagingPool,
        optimizeCache = optimizeCache,
        remapVertexFetch = remapVertexFetch,
        retainWireframeIndices = retainWireframeIndices,
    )

    /** Upload a face with an interleaved vertex layout of position, tangent-frame quaternion and FLOAT2 UV. */
    fun upload(
        engine: Engine,
        f: MeshFace,
        scratchPool: NativeBufferPool = defaultScratchPool,
        retainWireframeIndices: Boolean = false,
    ): GpuFace = uploadConsolidatedStatic(
        engine = engine,
        faces = listOf(f),
        stagingPool = scratchPool,
        retainWireframeIndices = retainWireframeIndices,
    ).firstOrNull()
        ?: uploadPacked(engine, packStaticFace(f, scratchPool), retainWireframeIndices = retainWireframeIndices)

    /**
     * Upload a static bind-pose rigged face with GPU `BONE_INDICES` (`UBYTE4`) and normalized
     * `BONE_WEIGHTS` (`UBYTE4`) attributes so Filament skins vertices directly in the vertex shader
     * via `RenderableManager.setBonesAsMatrices(...)` with zero per-frame CPU vertex copies.
     */
    fun uploadRigged(
        engine: Engine,
        f: MeshFace,
        maxBoneIndex: Int,
        scratchPool: NativeBufferPool = defaultScratchPool,
        retainWireframeIndices: Boolean = false,
    ): GpuFace = uploadConsolidatedRigged(
        engine = engine,
        faces = listOf(f),
        maxBoneIndex = maxBoneIndex,
        stagingPool = scratchPool,
        retainWireframeIndices = retainWireframeIndices,
    ).firstOrNull()
        ?: uploadPacked(engine, packRiggedFace(f, maxBoneIndex, scratchPool), retainWireframeIndices = retainWireframeIndices)

    /**
     * Encode a unit surface normal `(nx, ny, nz)` into a Filament-compatible right-handed TBN
     * quaternion packed as 4 signed normalized 16-bit integers (`SHORT4`) in pure Kotlin,
     * eliminating JNI `SurfaceOrientation` allocations on dynamic CPU-skinned / flex updates.
     */
    internal fun packNormalToTangentQuatShort4(
        nxIn: Float,
        nyIn: Float,
        nzIn: Float,
        out: ByteBuffer,
    ) = MeshTangentFrames.packNormalToTangentQuatShort4(nxIn, nyIn, nzIn, out)

    /**
     * Allocation-free dynamic vertex packer that accumulates UV-aligned tangent frames from
     * triangle [indices], reads positions/normals/UVs from raw [FloatArray] scratch buffers, and
     * writes the packed AABB `[minX, minY, minZ, maxX, maxY, maxZ]` into [outBoundsMinMax]
     * (length >= 6) without allocating `FloatArray(3)`, `Pair`, or `Box` when caller supplies
     * reusable [tangentScratch] and [bitangentScratch] buffers (length >= `vertexCount * 3`).
     */
    internal fun packDynamicVerticesInto(
        vertexCount: Int,
        positions: FloatArray,
        normals: FloatArray,
        uvs: FloatArray,
        indices: IntArray,
        out: ByteBuffer,
        outBoundsMinMax: FloatArray,
        tangentScratch: FloatArray? = null,
        bitangentScratch: FloatArray? = null,
        vertexLayout: FilamentVertexLayout = FilamentVertexLayout.FLOAT,
    ) {
        out.clear()
        packVerticesAppendingInto(
            vertexCount = vertexCount,
            positions = positions,
            normals = normals,
            uvs = uvs,
            indices = indices,
            out = out,
            outBoundsMinMax = outBoundsMinMax,
            vertexLayout = vertexLayout,
            tangentScratch = tangentScratch,
            bitangentScratch = bitangentScratch,
        )
        out.flip()
    }

    private fun packVerticesAppendingInto(
        vertexCount: Int,
        positions: FloatArray,
        normals: FloatArray,
        uvs: FloatArray,
        indices: IntArray,
        out: ByteBuffer,
        outBoundsMinMax: FloatArray,
        vertexLayout: FilamentVertexLayout = FilamentVertexLayout.FLOAT,
        tangentScratch: FloatArray? = null,
        bitangentScratch: FloatArray? = null,
    ) {
        require(outBoundsMinMax.size >= 6) {
            "outBoundsMinMax too small: ${outBoundsMinMax.size} < 6"
        }
        val floatCount = vertexCount * 3
        val hasUvTriangles = indices.size >= 3 &&
            positions.size >= floatCount &&
            uvs.size >= vertexCount * 2
        var tangents: FloatArray? = null
        var bitangents: FloatArray? = null
        if (hasUvTriangles) {
            val tBuf = if (tangentScratch != null && tangentScratch.size >= floatCount) {
                tangentScratch
            } else {
                FloatArray(floatCount)
            }
            val bBuf = if (bitangentScratch != null && bitangentScratch.size >= floatCount) {
                bitangentScratch
            } else {
                FloatArray(floatCount)
            }
            MeshTangentFrames.accumulateUvTangentsInto(
                vertexCount = vertexCount,
                positions = positions,
                uvs = uvs,
                indices = indices,
                outTangents = tBuf,
                outBitangents = bBuf,
            )
            tangents = tBuf
            bitangents = bBuf
        }

        val compact = vertexLayout == FilamentVertexLayout.COMPACT_HALF
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var minZ = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        var maxZ = -Float.MAX_VALUE
        for (i in 0 until vertexCount) {
            val p3 = i * 3
            val x = sanitizePosition(positions[p3])
            val y = sanitizePosition(positions[p3 + 1])
            val z = sanitizePosition(positions[p3 + 2])
            if (compact) {
                putPositionHalf4(out, x, y, z)
            } else {
                out.putFloat(x).putFloat(y).putFloat(z)
            }
            val nxIn = if (p3 + 2 < normals.size) normals[p3] else 0f
            val nyIn = if (p3 + 2 < normals.size) normals[p3 + 1] else 0f
            val nzIn = if (p3 + 2 < normals.size) normals[p3 + 2] else 1f
            MeshTangentFrames.packVertexTangentShort4(nxIn, nyIn, nzIn, tangents, bitangents, p3, out)
            val u2 = i * 2
            val u = if (u2 + 1 < uvs.size) uvs[u2] else 0f
            val v = if (u2 + 1 < uvs.size) uvs[u2 + 1] else 0f
            if (compact) {
                putUvHalf2(out, u, v)
            } else {
                putUvFloat2(out, u, v)
            }
            if (x < minX) minX = x
            if (y < minY) minY = y
            if (z < minZ) minZ = z
            if (x > maxX) maxX = x
            if (y > maxY) maxY = y
            if (z > maxZ) maxZ = z
        }
        outBoundsMinMax[0] = minX
        outBoundsMinMax[1] = minY
        outBoundsMinMax[2] = minZ
        outBoundsMinMax[3] = maxX
        outBoundsMinMax[4] = maxY
        outBoundsMinMax[5] = maxZ
    }

    /**
     * Pack dynamic (CPU-skinned or flex) vertex positions, pure-Kotlin UV-aligned tangent-frame
     * quaternions, and UVs directly into [out] without JNI `SurfaceOrientation` or direct buffer
     * allocations.
     */
    internal fun packDynamicVerticesInto(
        f: MeshFace,
        out: ByteBuffer,
        tangentScratch: FloatArray? = null,
        bitangentScratch: FloatArray? = null,
        vertexLayout: FilamentVertexLayout = FilamentVertexLayout.FLOAT,
    ): Pair<FloatArray, FloatArray> {
        val bounds = FloatArray(6)
        packDynamicVerticesInto(
            f.vertexCount,
            f.positions,
            f.normals,
            f.uvs,
            f.indices,
            out,
            bounds,
            tangentScratch,
            bitangentScratch,
            vertexLayout,
        )
        val minX = bounds[0]
        val minY = bounds[1]
        val minZ = bounds[2]
        val maxX = bounds[3]
        val maxY = bounds[4]
        val maxZ = bounds[5]
        val c = floatArrayOf((minX + maxX) / 2f, (minY + maxY) / 2f, (minZ + maxZ) / 2f)
        val h = floatArrayOf(
            ((maxX - minX) / 2f).coerceAtLeast(1e-4f),
            ((maxY - minY) / 2f).coerceAtLeast(1e-4f),
            ((maxZ - minZ) / 2f).coerceAtLeast(1e-4f),
        )
        return c to h
    }

    /**
     * Re-upload skinned or flex vertex arrays directly into an existing [GpuFace] and write
     * `[minX, minY, minZ, maxX, maxY, maxZ]` into [outBoundsMinMax] without allocating `MeshFace`,
     * `FloatArray(3)`, `Pair`, or `Box`.
     */
    fun updateVertices(
        engine: Engine,
        gpuFace: GpuFace,
        vertexCount: Int,
        positions: FloatArray,
        normals: FloatArray,
        uvs: FloatArray,
        indices: IntArray,
        outBoundsMinMax: FloatArray,
    ): Boolean {
        if (vertexCount != gpuFace.vertexCount || vertexCount <= 0) return false
        val layout = gpuFace.vertexLayout
        val data = gpuFace.nextDynamicVertexBuffer(vertexCount * layout.strideBytes)
        val floatCount = vertexCount * 3
        packDynamicVerticesInto(
            vertexCount,
            positions,
            normals,
            uvs,
            indices,
            data,
            outBoundsMinMax,
            gpuFace.tangentScratch(floatCount),
            gpuFace.bitangentScratch(floatCount),
            layout,
        )
        gpuFace.vb.setBufferAt(engine, 0, data.duplicate().order(ByteOrder.nativeOrder()))
        return true
    }

    /**
     * Re-upload morphed bind-pose vertex positions and tangent frames into stream 0 of a
     * consolidated multi-face [VertexBuffer] (such as a dedicated GPU-skinned system avatar body)
     * without touching skin weights (stream 1) or the index buffer.
     *
     * When [ownedFaces] is provided, only indices where `ownedFaces[i]` is `true` are validated
     * against their shared dedicated [VertexBuffer] and packed into stream 0, leaving shared
     * unmorphed faces (`FACE_UPPER`, `FACE_LOWER`) untouched.
     */
    fun updateConsolidatedVertices(
        engine: Engine,
        gpuFaces: List<GpuFace>,
        faces: List<MeshFace>,
        stagingPool: NativeBufferPool? = null,
        ownedFaces: BooleanArray? = null,
    ): Boolean {
        if (gpuFaces.isEmpty() || gpuFaces.size != faces.size) return false
        var sharedVb: VertexBuffer? = null
        var sharedLayout: FilamentVertexLayout? = null
        var totalVertices = 0
        for (i in faces.indices) {
            if (ownedFaces != null && (i >= ownedFaces.size || !ownedFaces[i])) continue
            val gf = gpuFaces[i]
            val f = faces[i]
            if (sharedVb == null) {
                sharedVb = gf.vb
                sharedLayout = gf.vertexLayout
            } else if (gf.vb !== sharedVb || gf.vertexLayout != sharedLayout) {
                return false
            }
            if (f.vertexCount != gf.vertexCount || f.vertexCount <= 0) return false
            totalVertices += f.vertexCount
        }
        val targetVb = sharedVb ?: return false
        val targetLayout = sharedLayout ?: return false
        if (totalVertices <= 0) return false
        val pool = stagingPool ?: defaultScratchPool
        val vertexBytes = totalVertices * targetLayout.strideBytes
        val vertexSlab = pool.acquire(vertexBytes)
        return try {
            for (i in faces.indices) {
                if (ownedFaces != null && (i >= ownedFaces.size || !ownedFaces[i])) continue
                val _ = packFaceVerticesInto(faces[i], vertexSlab, targetLayout)
            }
            vertexSlab.flip()
            submitVertexBuffer(engine, targetVb, 0, vertexSlab, vertexBytes, pool)
            true
        } catch (t: Throwable) {
            pool.release(vertexSlab)
            throw t
        }
    }

    /** Re-upload skinned or flex vertex positions and normals into an existing [GpuFace] with zero steady-state allocations or JNI tangent builds. */
    fun updateVertices(
        engine: Engine,
        gpuFace: GpuFace,
        f: MeshFace,
        @Suppress("UNUSED_PARAMETER") scratchPool: NativeBufferPool = defaultScratchPool,
    ): Box? {
        if (f.vertexCount != gpuFace.vertexCount || f.vertexCount <= 0) return null
        val layout = gpuFace.vertexLayout
        val data = gpuFace.nextDynamicVertexBuffer(f.vertexCount * layout.strideBytes)
        val floatCount = f.vertexCount * 3
        val (c, h) = packDynamicVerticesInto(
            f,
            data,
            gpuFace.tangentScratch(floatCount),
            gpuFace.bitangentScratch(floatCount),
            layout,
        )
        gpuFace.vb.setBufferAt(engine, 0, data.duplicate().order(ByteOrder.nativeOrder()))
        return Box(c[0], c[1], c[2], h[0], h[1], h[2])
    }

    /** Column-major 4x4 for translate * rotate(quaternion) * scale. */
    fun transform(px: Float, py: Float, pz: Float, qx: Float, qy: Float, qz: Float, qw: Float, sx: Float, sy: Float, sz: Float, out: FloatArray = FloatArray(16)): FloatArray = composeTrsMatrix(px, py, pz, qx, qy, qz, qw, sx, sy, sz, out)
}

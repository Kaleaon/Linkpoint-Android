package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import android.opengl.GLES30
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Manages ES 3.0 std140 UBO ring buffers for per-frame camera/lighting/fog, bone palettes, and static instance palettes. */
class GlesUniformBuffers {
    internal class UboRingCursor(
        val blockSizeBytes: Int,
        val slotCount: Int,
    ) {
        var slotStrideBytes: Int = alignUp(blockSizeBytes, DEFAULT_UBO_OFFSET_ALIGNMENT)
            private set
        var capacityBytes: Int = slotStrideBytes * slotCount
            private set
        var nextOffsetBytes: Int = 0
            private set
        var lastOffsetBytes: Int = 0
            private set
        var writtenSinceOrphan: Boolean = false
            private set

        fun configure(alignmentBytes: Int) {
            slotStrideBytes = alignUp(blockSizeBytes, alignmentBytes)
            capacityBytes = slotStrideBytes * slotCount
            nextOffsetBytes = 0
            lastOffsetBytes = 0
            writtenSinceOrphan = false
        }

        fun beginFrame() {
            nextOffsetBytes = 0
        }

        fun reset() {
            configure(DEFAULT_UBO_OFFSET_ALIGNMENT)
        }

        /**
         * Advances the ring cursor to the next aligned slot, storing the chosen byte offset in
         * [lastOffsetBytes]. Returns `true` when the caller should orphan the backing UBO with
         * `glBufferData(..., capacityBytes, null, GL_STREAM_DRAW)` before uploading.
         */
        fun advance(): Boolean {
            if (nextOffsetBytes + slotStrideBytes > capacityBytes) {
                nextOffsetBytes = 0
            }
            val offset = nextOffsetBytes
            val shouldOrphan = offset == 0 && writtenSinceOrphan
            lastOffsetBytes = offset
            nextOffsetBytes = offset + slotStrideBytes
            writtenSinceOrphan = true
            return shouldOrphan
        }
    }

    private var frameUbo = 0
    private var boneUbo = 0
    private var instanceUbo = 0
    private val glIntScratch = IntArray(1)
    internal var uboOffsetAlignment: Int = DEFAULT_UBO_OFFSET_ALIGNMENT
        private set
    internal val frameRing = UboRingCursor(FRAME_UBO_BYTES, FRAME_RING_SLOTS)
    internal val boneRing = UboRingCursor(GlesShaderCatalog.BONE_UBO_BYTES, BONE_RING_SLOTS)
    internal val instanceRing = UboRingCursor(GlesShaderCatalog.INSTANCE_UBO_BYTES, INSTANCE_RING_SLOTS)

    private val frameArray = FloatArray(GlesShaderCatalog.FRAME_UBO_FLOATS)
    private val frameBuf =
        ByteBuffer
            .allocateDirect(FRAME_UBO_BYTES)
            .order(ByteOrder.nativeOrder())
    private val frameFloatBuf = frameBuf.asFloatBuffer()
    private val boneBuf =
        ByteBuffer
            .allocateDirect(GlesShaderCatalog.BONE_UBO_BYTES)
            .order(ByteOrder.nativeOrder())
    private val boneFloatBuf = boneBuf.asFloatBuffer()
    private val instanceArray = FloatArray(GlesShaderCatalog.INSTANCE_UBO_FLOATS)
    private val instanceBuf =
        ByteBuffer
            .allocateDirect(GlesShaderCatalog.INSTANCE_UBO_BYTES)
            .order(ByteOrder.nativeOrder())
    private val instanceFloatBuf = instanceBuf.asFloatBuffer()

    val isReady: Boolean get() = frameUbo != 0 && boneUbo != 0
    val isInstanceReady: Boolean get() = instanceUbo != 0
    internal val boneBufferCapacityBytes: Int get() = boneBuf.capacity()

    /**
     * Resident GPU byte estimate for allocated ES 3.0 UBO ring buffers (`frameRing`, `boneRing`,
     * and `instanceRing`). Zero-allocation and null-safe against `Unsafe.allocateInstance` fixtures.
     */
    val estimatedGpuBytes: Long
        get() {
            var total = 0L
            if (frameUbo != 0) {
                val ring: UboRingCursor? = frameRing
                total += (ring?.capacityBytes?.toLong() ?: 0L).coerceAtLeast(0L)
            }
            if (boneUbo != 0) {
                val ring: UboRingCursor? = boneRing
                total += (ring?.capacityBytes?.toLong() ?: 0L).coerceAtLeast(0L)
            }
            if (instanceUbo != 0) {
                val ring: UboRingCursor? = instanceRing
                total += (ring?.capacityBytes?.toLong() ?: 0L).coerceAtLeast(0L)
            }
            return total
        }

    internal fun configureRings(queriedAlignment: Int) {
        val alignment = sanitizeUboOffsetAlignment(queriedAlignment)
        uboOffsetAlignment = alignment
        frameRing.configure(alignment)
        boneRing.configure(alignment)
        instanceRing.configure(alignment)
    }

    fun init() {
        if (frameUbo != 0) return
        glIntScratch[0] = 0
        GLES20.glGetIntegerv(GLES30.GL_UNIFORM_BUFFER_OFFSET_ALIGNMENT, glIntScratch, 0)
        configureRings(glIntScratch[0])
        val ids = IntArray(3)
        GLES20.glGenBuffers(3, ids, 0)
        frameUbo = ids[0]
        boneUbo = ids[1]
        instanceUbo = ids[2]
        if (frameUbo != 0) {
            GLES20.glBindBuffer(GLES30.GL_UNIFORM_BUFFER, frameUbo)
            GLES20.glBufferData(
                GLES30.GL_UNIFORM_BUFFER,
                frameRing.capacityBytes,
                null,
                GLES30.GL_STREAM_DRAW,
            )
        }
        if (boneUbo != 0) {
            GLES20.glBindBuffer(GLES30.GL_UNIFORM_BUFFER, boneUbo)
            GLES20.glBufferData(
                GLES30.GL_UNIFORM_BUFFER,
                boneRing.capacityBytes,
                null,
                GLES30.GL_STREAM_DRAW,
            )
        }
        if (instanceUbo != 0) {
            GLES20.glBindBuffer(GLES30.GL_UNIFORM_BUFFER, instanceUbo)
            GLES20.glBufferData(
                GLES30.GL_UNIFORM_BUFFER,
                instanceRing.capacityBytes,
                null,
                GLES30.GL_STREAM_DRAW,
            )
        }
        GLES20.glBindBuffer(GLES30.GL_UNIFORM_BUFFER, 0)
    }

    /** Resets ring cursors to slot 0 at the start of a GLES frame. */
    fun beginFrame() {
        frameRing.beginFrame()
        boneRing.beginFrame()
        instanceRing.beginFrame()
    }

    fun uploadFrame(
        viewProj: FloatArray,
        fogColor: FloatArray,
        waterHeight: Float,
        fogDensity: Float,
        fogHeightFalloff: Float,
        bloomStrength: Float,
        toneMapEnabled: Float,
        fogInscatter: FloatArray,
        waterFogColor: FloatArray,
        waterFogDensity: Float,
        waterFogKS: Float,
        camPos: FloatArray,
        lightCount: Int,
        lightDir: FloatArray,
        lightColor: FloatArray,
        ambientColor: FloatArray,
        lightPosRange: FloatArray,
        lightColorInt: FloatArray,
        waterClipZ: Float = NO_WATER_CLIP_Z,
        suppressUnderwaterCamFog: Boolean = false,
    ) {
        if (frameUbo == 0) return
        packFrameArray(
            out = frameArray,
            viewProj = viewProj,
            fogColor = fogColor,
            waterHeight = waterHeight,
            fogDensity = fogDensity,
            fogHeightFalloff = fogHeightFalloff,
            bloomStrength = bloomStrength,
            toneMapEnabled = toneMapEnabled,
            fogInscatter = fogInscatter,
            waterFogColor = waterFogColor,
            waterFogDensity = waterFogDensity,
            waterFogKS = waterFogKS,
            camPos = camPos,
            lightCount = lightCount,
            lightDir = lightDir,
            lightColor = lightColor,
            ambientColor = ambientColor,
            lightPosRange = lightPosRange,
            lightColorInt = lightColorInt,
            waterClipZ = waterClipZ,
            suppressUnderwaterCamFog = suppressUnderwaterCamFog,
        )

        frameFloatBuf.clear()
        frameFloatBuf.put(frameArray)
        frameBuf.position(0)
        frameBuf.limit(FRAME_UBO_BYTES)
        uploadRingSlot(
            ubo = frameUbo,
            binding = GlesShaderCatalog.UBO_FRAME_BINDING,
            ring = frameRing,
            uploadBytes = FRAME_UBO_BYTES,
            data = frameBuf,
        )
    }

    private fun uploadRingSlot(
        ubo: Int,
        binding: Int,
        ring: UboRingCursor,
        uploadBytes: Int,
        data: ByteBuffer,
    ) {
        val shouldOrphan = ring.advance()
        val offset = ring.lastOffsetBytes
        GLES20.glBindBuffer(GLES30.GL_UNIFORM_BUFFER, ubo)
        if (shouldOrphan) {
            GLES20.glBufferData(
                GLES30.GL_UNIFORM_BUFFER,
                ring.capacityBytes,
                null,
                GLES30.GL_STREAM_DRAW,
            )
        }
        GLES20.glBufferSubData(GLES30.GL_UNIFORM_BUFFER, offset, uploadBytes, data)
        GLES30.glBindBufferRange(
            GLES30.GL_UNIFORM_BUFFER,
            binding,
            ubo,
            offset,
            ring.blockSizeBytes,
        )
        GLES20.glBindBuffer(GLES30.GL_UNIFORM_BUFFER, 0)
    }

    companion object {
        /** Sentinel `uWaterClipZ` value disabling horizontal water-plane fragment clipping. */
        const val NO_WATER_CLIP_Z: Float = -1_000_000f
        internal const val DEFAULT_UBO_OFFSET_ALIGNMENT: Int = 256
        internal const val MIN_UBO_OFFSET_ALIGNMENT: Int = 16
        internal const val FRAME_UBO_BYTES: Int = GlesShaderCatalog.FRAME_UBO_FLOATS * 4
        internal const val FRAME_RING_SLOTS: Int = 16
        internal const val BONE_RING_SLOTS: Int = 16
        internal const val INSTANCE_RING_SLOTS: Int = 32

        /**
         * Clamps a driver-reported `GL_UNIFORM_BUFFER_OFFSET_ALIGNMENT` to at least
         * [MIN_UBO_OFFSET_ALIGNMENT] bytes, falling back to [DEFAULT_UBO_OFFSET_ALIGNMENT]
         * when the query returns zero or a negative value.
         */
        internal fun sanitizeUboOffsetAlignment(queriedAlignment: Int): Int {
            if (queriedAlignment <= 0) return DEFAULT_UBO_OFFSET_ALIGNMENT
            return queriedAlignment.coerceAtLeast(MIN_UBO_OFFSET_ALIGNMENT)
        }

        /** Rounds [sizeBytes] up to the nearest multiple of [sanitizeUboOffsetAlignment]. */
        internal fun alignUp(
            sizeBytes: Int,
            alignmentBytes: Int,
        ): Int {
            val safeAlignment = sanitizeUboOffsetAlignment(alignmentBytes)
            if (sizeBytes <= 0) return safeAlignment
            val rem = sizeBytes % safeAlignment
            return if (rem == 0) sizeBytes else sizeBytes + (safeAlignment - rem)
        }

        /**
         * Returns true when a reflection or mirror pass places its mirrored camera at or below
         * [waterHeight] while the real viewer camera is strictly above [waterHeight], so world
         * shaders should suppress underwater camera fog even though `uCameraPos` stays mirrored.
         */
        fun shouldSuppressUnderwaterCameraFog(
            viewerCameraZ: Float,
            passCameraZ: Float,
            waterHeight: Float,
        ): Boolean = viewerCameraZ > waterHeight && passCameraZ <= waterHeight

        fun packFrameArray(
            out: FloatArray,
            viewProj: FloatArray,
            fogColor: FloatArray,
            waterHeight: Float,
            fogDensity: Float,
            fogHeightFalloff: Float,
            bloomStrength: Float,
            toneMapEnabled: Float,
            fogInscatter: FloatArray,
            waterFogColor: FloatArray,
            waterFogDensity: Float,
            waterFogKS: Float,
            camPos: FloatArray,
            lightCount: Int,
            lightDir: FloatArray,
            lightColor: FloatArray,
            ambientColor: FloatArray,
            lightPosRange: FloatArray,
            lightColorInt: FloatArray,
            waterClipZ: Float = NO_WATER_CLIP_Z,
            suppressUnderwaterCamFog: Boolean = false,
        ) {
            viewProj.copyInto(out, destinationOffset = 0, startIndex = 0, endIndex = 16)
            out[16] = fogColor[0]
            out[17] = fogColor[1]
            out[18] = fogColor[2]
            out[19] = waterHeight
            out[20] = fogDensity
            out[21] = fogHeightFalloff
            out[22] = bloomStrength
            out[23] = toneMapEnabled
            out[24] = fogInscatter[0]
            out[25] = fogInscatter[1]
            out[26] = fogInscatter[2]
            out[27] = waterFogKS
            out[28] = waterFogColor[0]
            out[29] = waterFogColor[1]
            out[30] = waterFogColor[2]
            out[31] = waterFogDensity
            out[32] = camPos[0]
            out[33] = camPos[1]
            out[34] = camPos[2]
            out[35] = lightCount.toFloat()
            out[36] = lightDir[0]
            out[37] = lightDir[1]
            out[38] = lightDir[2]
            out[39] = waterClipZ
            out[40] = lightColor[0]
            out[41] = lightColor[1]
            out[42] = lightColor[2]
            out[43] = if (suppressUnderwaterCamFog) 1f else 0f
            out[44] = ambientColor[0]
            out[45] = ambientColor[1]
            out[46] = ambientColor[2]
            out[47] = 0f
            val maxLightFloats = GlesShaderCatalog.MAX_POINT_LIGHTS_ES3 * 4
            val posCount = minOf(lightPosRange.size, maxLightFloats)
            lightPosRange.copyInto(out, destinationOffset = 48, startIndex = 0, endIndex = posCount)
            val colCount = minOf(lightColorInt.size, maxLightFloats)
            lightColorInt.copyInto(out, destinationOffset = 48 + maxLightFloats, startIndex = 0, endIndex = colCount)
        }

        /**
         * Packs up to [GlesShaderCatalog.MAX_INSTANCES_PER_BATCH] 4x4 column-major model matrices
         * and per-instance RGBA colors from [items] starting at [startIndex] into [out] (std140
         * `mat4[64]` followed by `vec4[64]` layout) without allocating. Returns the number of
         * packed instances.
         */
        internal fun packInstances(
            items: List<GlesDrawItem<*>>,
            startIndex: Int = 0,
            count: Int = items.size - startIndex,
            out: FloatArray,
        ): Int {
            if (startIndex < 0 || startIndex >= items.size || count <= 0) return 0
            val colorBase = GlesShaderCatalog.INSTANCE_MODEL_FLOATS
            if (out.size <= colorBase) return 0
            val maxByColors = (out.size - colorBase) / 4
            if (maxByColors <= 0) return 0
            val available = items.size - startIndex
            val packedCount = minOf(count, available, GlesShaderCatalog.MAX_INSTANCES_PER_BATCH, maxByColors)
            for (i in 0 until packedCount) {
                val item = items[startIndex + i]
                item.modelMatrix.copyInto(out, destinationOffset = i * 16, startIndex = 0, endIndex = 16)
                val colorOffset = colorBase + i * 4
                out[colorOffset] = item.colorR
                out[colorOffset + 1] = item.colorG
                out[colorOffset + 2] = item.colorB
                out[colorOffset + 3] = item.colorA
            }
            return packedCount
        }

        /**
         * Computes the std140 upload byte count for [packedCount] instances in `InstanceUniforms`,
         * covering both the model matrix array and the populated prefix of `uInstanceColors` at
         * byte offset `INSTANCE_MODEL_FLOATS * 4` (4,096 bytes) so partial batches never read stale
         * color slots.
         */
        internal fun computeInstanceUploadByteCount(packedCount: Int): Int {
            if (packedCount <= 0) return 0
            val clamped = packedCount.coerceAtMost(GlesShaderCatalog.MAX_INSTANCES_PER_BATCH)
            return (GlesShaderCatalog.INSTANCE_MODEL_FLOATS + clamped * 4) * 4
        }

        /**
         * Computes the exact byte count uploaded to `BoneUniforms` for [boneCount] 4x4 matrices
         * backed by a [boneMatricesSize]-float array, clamped to [GlesShaderCatalog.MAX_GPU_BONES_ES3].
         */
        internal fun computeBoneUploadByteCount(
            boneCount: Int,
            boneMatricesSize: Int,
        ): Int {
            if (boneCount <= 0 || boneMatricesSize <= 0) return 0
            val clampedBones = boneCount.coerceAtMost(GlesShaderCatalog.MAX_GPU_BONES_ES3)
            val floatCount = minOf(clampedBones * 16, boneMatricesSize)
            return floatCount * 4
        }
    }

    fun uploadInstances(
        items: List<GlesDrawItem<*>>,
        startIndex: Int = 0,
        count: Int = items.size - startIndex,
    ): Int {
        if (instanceUbo == 0) return 0
        val packedCount = packInstances(items, startIndex, count, instanceArray)
        if (packedCount <= 0) return 0
        val byteCount = computeInstanceUploadByteCount(packedCount)
        val floatCount = byteCount / 4
        instanceFloatBuf.clear()
        instanceFloatBuf.put(instanceArray, 0, floatCount)
        instanceBuf.position(0)
        instanceBuf.limit(byteCount)
        uploadRingSlot(
            ubo = instanceUbo,
            binding = GlesShaderCatalog.UBO_INSTANCE_BINDING,
            ring = instanceRing,
            uploadBytes = byteCount,
            data = instanceBuf,
        )
        return packedCount
    }

    fun uploadBones(
        boneMatrices: FloatArray,
        boneCount: Int,
    ) {
        if (boneUbo == 0 || boneCount <= 0) return
        val byteCount = computeBoneUploadByteCount(boneCount, boneMatrices.size)
        if (byteCount <= 0) return
        val floatCount = byteCount / 4
        boneFloatBuf.clear()
        boneFloatBuf.put(boneMatrices, 0, floatCount)
        boneBuf.position(0)
        boneBuf.limit(byteCount)
        uploadRingSlot(
            ubo = boneUbo,
            binding = GlesShaderCatalog.UBO_BONE_BINDING,
            ring = boneRing,
            uploadBytes = byteCount,
            data = boneBuf,
        )
    }

    fun resetAfterContextLoss() {
        frameUbo = 0
        boneUbo = 0
        instanceUbo = 0
        resetRingState()
    }

    fun destroy() {
        if (frameUbo != 0) GLES20.glDeleteBuffers(1, intArrayOf(frameUbo), 0)
        if (boneUbo != 0) GLES20.glDeleteBuffers(1, intArrayOf(boneUbo), 0)
        if (instanceUbo != 0) GLES20.glDeleteBuffers(1, intArrayOf(instanceUbo), 0)
        frameUbo = 0
        boneUbo = 0
        instanceUbo = 0
        resetRingState()
    }

    private fun resetRingState() {
        uboOffsetAlignment = DEFAULT_UBO_OFFSET_ALIGNMENT
        frameRing.reset()
        boneRing.reset()
        instanceRing.reset()
    }
}

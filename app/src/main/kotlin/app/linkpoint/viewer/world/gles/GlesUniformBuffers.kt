package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import android.opengl.GLES30
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** One linked GLES program with cached attribute, uniform, and ES 3.0 UBO binding metadata. */
internal class GlesProgram(
    val id: GlesShaderProgramId,
    val handle: Int,
    val glslVersionLabel: String,
    val maxBones: Int,
    val usesFrameUbo: Boolean = false,
    val usesBoneUbo: Boolean = false,
    val usesInstanceUbo: Boolean = false,
) {
    private val uniformCache = HashMap<String, Int>()
    private val attribCache = HashMap<String, Int>()

    // Cached per-draw uniform locations (populated once after linking via resolveDrawLocations()).
    var uBonesLoc: Int = -1
        private set
    var uPbrParamsLoc: Int = -1
        private set
    var uPbrMapFlagsLoc: Int = -1
        private set
    var uPbrMapFlipYLoc: Int = -1
        private set
    var uNormalScaleLoc: Int = -1
        private set
    var uOcclusionStrengthLoc: Int = -1
        private set
    var uKhrBaseXformLoc: Int = -1
        private set
    var uKhrBaseRotLoc: Int = -1
        private set
    var uKhrNormalXformLoc: Int = -1
        private set
    var uKhrNormalRotLoc: Int = -1
        private set
    var uKhrMrXformLoc: Int = -1
        private set
    var uKhrMrRotLoc: Int = -1
        private set
    var uKhrEmissiveXformLoc: Int = -1
        private set
    var uKhrEmissiveRotLoc: Int = -1
        private set
    var uKhrOcclusionXformLoc: Int = -1
        private set
    var uKhrOcclusionRotLoc: Int = -1
        private set
    var uEmissiveFactorLoc: Int = -1
        private set
    var uEmissiveMaskLoc: Int = -1
        private set
    var uLegacyNormalUvLoc: Int = -1
        private set
    var uLegacySpecularModeLoc: Int = -1
        private set
    var uSpecColorLoc: Int = -1
        private set
    var uSpecExpLoc: Int = -1
        private set
    var uEnvIntensityLoc: Int = -1
        private set
    var uModelLoc: Int = -1
        private set
    var uColorLoc: Int = -1
        private set
    var uUvTransformLoc: Int = -1
        private set
    var uUvRotLoc: Int = -1
        private set
    var uTexFlipYLoc: Int = -1
        private set
    var uColorTexLinearLoc: Int = -1
        private set
    var uAlphaCutoffLoc: Int = -1
        private set
    var uGlowLoc: Int = -1
        private set
    var uFullbrightLoc: Int = -1
        private set
    var uOrthoProjLoc: Int = -1
        private set
    var uTexLoc: Int = -1
        private set
    var uSilhouetteColorLoc: Int = -1
        private set
    var uFillColorLoc: Int = -1
        private set
    var uSilhouetteParamsLoc: Int = -1
        private set
    var uRevealParamsLoc: Int = -1
        private set

    // Cached vertex attribute locations for the ES 2.0 VBO fallback path.
    var aPositionLoc: Int = -1
        private set
    var aNormalLoc: Int = -1
        private set
    var aUvLoc: Int = -1
        private set
    var aJointsLoc: Int = -1
        private set
    var aWeightsLoc: Int = -1
        private set

    /**
     * Resolve and cache all per-draw uniform and vertex attribute locations once after linking.
     * Kept out of the constructor so JVM unit tests can construct [GlesProgram] without an EGL context.
     */
    fun resolveDrawLocations(
        uniformLookup: (String) -> Int = ::uniform,
        attribLookup: (String) -> Int = ::attrib,
    ) {
        uBonesLoc = uniformLookup("uBones")
        uPbrParamsLoc = uniformLookup("uPbrParams")
        uPbrMapFlagsLoc = uniformLookup("uPbrMapFlags")
        uPbrMapFlipYLoc = uniformLookup("uPbrMapFlipY")
        uNormalScaleLoc = uniformLookup("uNormalScale")
        uOcclusionStrengthLoc = uniformLookup("uOcclusionStrength")
        uKhrBaseXformLoc = uniformLookup("uKhrBaseXform")
        uKhrBaseRotLoc = uniformLookup("uKhrBaseRot")
        uKhrNormalXformLoc = uniformLookup("uKhrNormalXform")
        uKhrNormalRotLoc = uniformLookup("uKhrNormalRot")
        uKhrMrXformLoc = uniformLookup("uKhrMrXform")
        uKhrMrRotLoc = uniformLookup("uKhrMrRot")
        uKhrEmissiveXformLoc = uniformLookup("uKhrEmissiveXform")
        uKhrEmissiveRotLoc = uniformLookup("uKhrEmissiveRot")
        uKhrOcclusionXformLoc = uniformLookup("uKhrOcclusionXform")
        uKhrOcclusionRotLoc = uniformLookup("uKhrOcclusionRot")
        uEmissiveFactorLoc = uniformLookup("uEmissiveFactor")
        uEmissiveMaskLoc = uniformLookup("uEmissiveMask")
        uLegacyNormalUvLoc = uniformLookup("uLegacyNormalUv")
        uLegacySpecularModeLoc = uniformLookup("uLegacySpecularMode")
        uSpecColorLoc = uniformLookup("uSpecColor")
        uSpecExpLoc = uniformLookup("uSpecExp")
        uEnvIntensityLoc = uniformLookup("uEnvIntensity")
        uModelLoc = uniformLookup("uModel")
        uColorLoc = uniformLookup("uColor")
        uUvTransformLoc = uniformLookup("uUvTransform")
        uUvRotLoc = uniformLookup("uUvRot")
        uTexFlipYLoc = uniformLookup("uTexFlipY")
        uColorTexLinearLoc = uniformLookup("uColorTexLinear")
        uAlphaCutoffLoc = uniformLookup("uAlphaCutoff")
        uGlowLoc = uniformLookup("uGlow")
        uFullbrightLoc = uniformLookup("uFullbright")
        uOrthoProjLoc = uniformLookup("uOrthoProj")
        uTexLoc = uniformLookup("uTex")
        uSilhouetteColorLoc = uniformLookup("uSilhouetteColor")
        uFillColorLoc = uniformLookup("uFillColor")
        uSilhouetteParamsLoc = uniformLookup("uSilhouetteParams")
        uRevealParamsLoc = uniformLookup("uRevealParams")

        aPositionLoc = attribLookup("aPosition")
        aNormalLoc = attribLookup("aNormal")
        aUvLoc = attribLookup("aUv")
        aJointsLoc = attribLookup("aJoints")
        aWeightsLoc = attribLookup("aWeights")
    }

    fun use() {
        GLES20.glUseProgram(handle)
    }

    fun uniform(name: String): Int = uniformCache.getOrPut(name) {
        val direct = GLES20.glGetUniformLocation(handle, name)
        if (direct >= 0) direct else GLES20.glGetUniformLocation(handle, "$name[0]")
    }

    fun attrib(name: String): Int = attribCache.getOrPut(name) { GLES20.glGetAttribLocation(handle, name) }

    fun destroy() {
        if (handle != 0) GLES20.glDeleteProgram(handle)
        uniformCache.clear()
        attribCache.clear()
        uBonesLoc = -1
        uPbrParamsLoc = -1
        uPbrMapFlagsLoc = -1
        uPbrMapFlipYLoc = -1
        uNormalScaleLoc = -1
        uOcclusionStrengthLoc = -1
        uKhrBaseXformLoc = -1
        uKhrBaseRotLoc = -1
        uKhrNormalXformLoc = -1
        uKhrNormalRotLoc = -1
        uKhrMrXformLoc = -1
        uKhrMrRotLoc = -1
        uKhrEmissiveXformLoc = -1
        uKhrEmissiveRotLoc = -1
        uKhrOcclusionXformLoc = -1
        uKhrOcclusionRotLoc = -1
        uEmissiveFactorLoc = -1
        uEmissiveMaskLoc = -1
        uLegacyNormalUvLoc = -1
        uLegacySpecularModeLoc = -1
        uSpecColorLoc = -1
        uSpecExpLoc = -1
        uEnvIntensityLoc = -1
        uModelLoc = -1
        uColorLoc = -1
        uUvTransformLoc = -1
        uUvRotLoc = -1
        uTexFlipYLoc = -1
        uColorTexLinearLoc = -1
        uAlphaCutoffLoc = -1
        uGlowLoc = -1
        uFullbrightLoc = -1
        uOrthoProjLoc = -1
        uTexLoc = -1
        uSilhouetteColorLoc = -1
        uFillColorLoc = -1
        uSilhouetteParamsLoc = -1
        uRevealParamsLoc = -1
        aPositionLoc = -1
        aNormalLoc = -1
        aUvLoc = -1
        aJointsLoc = -1
        aWeightsLoc = -1
    }
}

/** Manages ES 3.0 std140 UBO buffers for per-frame camera/lighting/fog, bone palettes, and static instance palettes. */
internal class GlesUniformBuffers {
    private var frameUbo = 0
    private var boneUbo = 0
    private var instanceUbo = 0
    private val frameArray = FloatArray(GlesShaderCatalog.FRAME_UBO_FLOATS)
    private val frameBuf =
        ByteBuffer
            .allocateDirect(GlesShaderCatalog.FRAME_UBO_FLOATS * 4)
            .order(ByteOrder.nativeOrder())
    private val boneBuf =
        ByteBuffer
            .allocateDirect(GlesShaderCatalog.MAX_GPU_BONES_ES3 * 64)
            .order(ByteOrder.nativeOrder())
    private val instanceArray = FloatArray(GlesShaderCatalog.INSTANCE_UBO_FLOATS)
    private val instanceBuf =
        ByteBuffer
            .allocateDirect(GlesShaderCatalog.INSTANCE_UBO_BYTES)
            .order(ByteOrder.nativeOrder())
    private val instanceFloatBuf = instanceBuf.asFloatBuffer()

    val isReady: Boolean get() = frameUbo != 0 && boneUbo != 0
    val isInstanceReady: Boolean get() = instanceUbo != 0

    fun init() {
        if (frameUbo != 0) return
        val ids = IntArray(3)
        GLES20.glGenBuffers(3, ids, 0)
        frameUbo = ids[0]
        boneUbo = ids[1]
        instanceUbo = ids[2]
        if (frameUbo != 0) {
            GLES20.glBindBuffer(GLES30.GL_UNIFORM_BUFFER, frameUbo)
            GLES20.glBufferData(
                GLES30.GL_UNIFORM_BUFFER,
                GlesShaderCatalog.FRAME_UBO_FLOATS * 4,
                null,
                GLES30.GL_DYNAMIC_DRAW,
            )
        }
        if (boneUbo != 0) {
            GLES20.glBindBuffer(GLES30.GL_UNIFORM_BUFFER, boneUbo)
            GLES20.glBufferData(
                GLES30.GL_UNIFORM_BUFFER,
                GlesShaderCatalog.MAX_GPU_BONES_ES3 * 64,
                null,
                GLES30.GL_DYNAMIC_DRAW,
            )
        }
        if (instanceUbo != 0) {
            GLES20.glBindBuffer(GLES30.GL_UNIFORM_BUFFER, instanceUbo)
            GLES20.glBufferData(
                GLES30.GL_UNIFORM_BUFFER,
                GlesShaderCatalog.INSTANCE_UBO_BYTES,
                null,
                GLES30.GL_DYNAMIC_DRAW,
            )
        }
        GLES20.glBindBuffer(GLES30.GL_UNIFORM_BUFFER, 0)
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
        )

        frameBuf.clear()
        frameBuf.asFloatBuffer().put(frameArray)
        frameBuf.limit(GlesShaderCatalog.FRAME_UBO_FLOATS * 4)
        GLES20.glBindBuffer(GLES30.GL_UNIFORM_BUFFER, frameUbo)
        GLES20.glBufferSubData(GLES30.GL_UNIFORM_BUFFER, 0, GlesShaderCatalog.FRAME_UBO_FLOATS * 4, frameBuf)
        GLES30.glBindBufferBase(GLES30.GL_UNIFORM_BUFFER, GlesShaderCatalog.UBO_FRAME_BINDING, frameUbo)
        GLES20.glBindBuffer(GLES30.GL_UNIFORM_BUFFER, 0)
    }

    companion object {
        /** Sentinel `uWaterClipZ` value disabling horizontal water-plane fragment clipping. */
        const val NO_WATER_CLIP_Z: Float = -1_000_000f

        internal fun packFrameArray(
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
            out[43] = 0f
            out[44] = ambientColor[0]
            out[45] = ambientColor[1]
            out[46] = ambientColor[2]
            out[47] = 0f
            val posCount = minOf(lightPosRange.size, GlesShaderCatalog.MAX_POINT_LIGHTS * 4)
            lightPosRange.copyInto(out, destinationOffset = 48, startIndex = 0, endIndex = posCount)
            val colCount = minOf(lightColorInt.size, GlesShaderCatalog.MAX_POINT_LIGHTS * 4)
            lightColorInt.copyInto(out, destinationOffset = 80, startIndex = 0, endIndex = colCount)
        }

        /**
         * Packs up to [GlesShaderCatalog.MAX_INSTANCES_PER_BATCH] 4x4 column-major model matrices
         * from [items] starting at [startIndex] into [out] (std140 `mat4` array layout) without
         * allocating. Returns the number of packed instances.
         */
        internal fun packInstanceMatrices(
            items: List<GlesDrawItem<*>>,
            startIndex: Int = 0,
            count: Int = items.size - startIndex,
            out: FloatArray,
        ): Int {
            if (startIndex < 0 || startIndex >= items.size || count <= 0) return 0
            val maxByOut = out.size / 16
            val available = items.size - startIndex
            val packedCount = minOf(count, available, GlesShaderCatalog.MAX_INSTANCES_PER_BATCH, maxByOut)
            for (i in 0 until packedCount) {
                val model = items[startIndex + i].modelMatrix
                model.copyInto(out, destinationOffset = i * 16, startIndex = 0, endIndex = 16)
            }
            return packedCount
        }
    }

    fun uploadInstances(
        items: List<GlesDrawItem<*>>,
        startIndex: Int = 0,
        count: Int = items.size - startIndex,
    ): Int {
        if (instanceUbo == 0) return 0
        val packedCount = packInstanceMatrices(items, startIndex, count, instanceArray)
        if (packedCount <= 0) return 0
        val floatCount = packedCount * 16
        val byteCount = floatCount * 4
        instanceFloatBuf.clear()
        instanceFloatBuf.put(instanceArray, 0, floatCount)
        instanceBuf.position(0)
        instanceBuf.limit(byteCount)
        GLES20.glBindBuffer(GLES30.GL_UNIFORM_BUFFER, instanceUbo)
        GLES20.glBufferSubData(GLES30.GL_UNIFORM_BUFFER, 0, byteCount, instanceBuf)
        GLES30.glBindBufferBase(GLES30.GL_UNIFORM_BUFFER, GlesShaderCatalog.UBO_INSTANCE_BINDING, instanceUbo)
        GLES20.glBindBuffer(GLES30.GL_UNIFORM_BUFFER, 0)
        return packedCount
    }

    fun uploadBones(
        boneMatrices: FloatArray,
        boneCount: Int,
    ) {
        if (boneUbo == 0 || boneCount <= 0) return
        val clampedBones = boneCount.coerceAtMost(GlesShaderCatalog.MAX_GPU_BONES_ES3)
        val floatCount = minOf(clampedBones * 16, boneMatrices.size)
        val byteCount = floatCount * 4
        boneBuf.clear()
        boneBuf.asFloatBuffer().put(boneMatrices, 0, floatCount)
        boneBuf.limit(byteCount)
        GLES20.glBindBuffer(GLES30.GL_UNIFORM_BUFFER, boneUbo)
        GLES20.glBufferSubData(GLES30.GL_UNIFORM_BUFFER, 0, byteCount, boneBuf)
        GLES30.glBindBufferBase(GLES30.GL_UNIFORM_BUFFER, GlesShaderCatalog.UBO_BONE_BINDING, boneUbo)
        GLES20.glBindBuffer(GLES30.GL_UNIFORM_BUFFER, 0)
    }

    fun resetAfterContextLoss() {
        frameUbo = 0
        boneUbo = 0
        instanceUbo = 0
    }

    fun destroy() {
        if (frameUbo != 0) GLES20.glDeleteBuffers(1, intArrayOf(frameUbo), 0)
        if (boneUbo != 0) GLES20.glDeleteBuffers(1, intArrayOf(boneUbo), 0)
        if (instanceUbo != 0) GLES20.glDeleteBuffers(1, intArrayOf(instanceUbo), 0)
        frameUbo = 0
        boneUbo = 0
        instanceUbo = 0
    }
}

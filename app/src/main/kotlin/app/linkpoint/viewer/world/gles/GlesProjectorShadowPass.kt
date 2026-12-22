package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import android.opengl.GLES30
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.SpotProjector
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.ProjectorShadowPass
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.tan

/** Minimum scalar delta on projector pose/frustum parameters that forces an immediate shadow redraw. */
internal const val GLES_PROJECTOR_SHADOW_PARAM_EPSILON: Float = 1e-4f

/**
 * Owns the dedicated 512x512 OpenGL ES 3.0 depth-only shadow FBO/texture and dirty-cache state
 * for the primary active [SpotProjector] (index 0).
 */
internal class GlesProjectorShadowPass(
    private val isEs3: Boolean,
) {
    private var fbo = 0
    private var depthTex = 0
    private var depthBytesPerPixel = 0
    private val lightViewProj = FloatArray(16)
    private val lightViewProjScratch = FloatArray(16)
    private var cacheValid = false
    private var lastOriginX = Float.NaN
    private var lastOriginY = Float.NaN
    private var lastOriginZ = Float.NaN
    private var lastAxisX = Float.NaN
    private var lastAxisY = Float.NaN
    private var lastAxisZ = Float.NaN
    private var lastUpX = Float.NaN
    private var lastUpY = Float.NaN
    private var lastUpZ = Float.NaN
    private var lastTanHalfFov = Float.NaN
    private var lastAspect = Float.NaN
    private var lastNear = Float.NaN
    private var lastFar = Float.NaN
    private var lastStructuralVersion = Long.MIN_VALUE
    private var lastRenderTerrain = false
    private var framesSinceLastRedraw = 0

    var activeThisFrame: Boolean = false
        private set
    var redrawnThisFrame: Boolean = false
        private set
    val mapTexId: Int get() = depthTex
    val mapSize: Int
        get() = if (fbo != 0 && depthTex != 0) GLES_PROJECTOR_SHADOW_MAP_SIZE else 0
    val targetBytes: Long
        get() = computeGlesShadowTargetBytes(
            hasShadowDepthTexture = fbo != 0 && depthTex != 0,
            shadowSize = GLES_PROJECTOR_SHADOW_MAP_SIZE,
            depthBytesPerPixel = depthBytesPerPixel,
        )
    val viewProjMatrix: FloatArray get() = lightViewProj

    /**
     * Renders a dedicated 512x512 perspective depth shadow map for the primary active ES 3.0
     * [SpotProjector] (index 0) when ES 3.0 is active, `shadowDetail >= 2`, Battery Saver is off,
     * and the GPU is not overloaded. Releases the depth FBO and texture immediately when inactive.
     */
    fun render(
        depthProgram: GlesProgram?,
        riggedDepthProgram: GlesProgram?,
        maskedDepthProgram: GlesProgram?,
        maskedRiggedDepthProgram: GlesProgram?,
        whiteTextureId: Int,
        elapsedSeconds: Float,
        nowNanos: Long,
        uniformBuffers: GlesUniformBuffers,
        uboReady: Boolean,
        opaqueItems: List<GlesDrawItem<GlesMeshBuffer>>,
        primaryProjector: SpotProjector?,
        shadowDetail: Int,
        batterySaverEnabled: Boolean,
        renderTerrain: Boolean,
        isTerrainReady: Boolean,
        terrainIdentity: FloatArray,
        terrainChunkUpdater: GlesTerrainChunkUpdater<GlesMeshBuffer>,
        shadowDepthClear: FloatArray,
        sunShadowDrawState: GlesDrawShadowState,
        shadowUvScratch: FloatArray,
        shadowCastersScratch: ArrayList<GlesDrawItem<GlesMeshBuffer>>,
        sunCascadeReduction: Int,
        gpuOverloaded: Boolean,
        deviceTier: DeviceTier,
        structuralVersion: Long,
        hasDynamicSceneMotion: Boolean,
        counters: GlesFrameCounters? = null,
    ) {
        activeThisFrame = false
        redrawnThisFrame = false
        if (!shouldRenderGlesProjectorShadowMap(
                isEs3 = isEs3,
                hasActiveProjector = primaryProjector != null,
                shadowDetail = shadowDetail,
                batterySaverEnabled = batterySaverEnabled,
                gpuOverloaded = gpuOverloaded,
            ) || primaryProjector == null
        ) {
            destroyResources()
            return
        }
        if (depthProgram == null) {
            invalidateCache()
            return
        }

        val prevFbo = fbo
        val prevTex = depthTex
        if (!ensureTarget()) {
            invalidateCache()
            return
        }
        val targetReallocated = fbo != prevFbo || depthTex != prevTex

        val elapsedFrames = framesSinceLastRedraw + 1
        val poseOrFrustumChanged =
            !cacheValid ||
                hasGlesProjectorShadowParamsChanged(
                    prevOriginX = lastOriginX,
                    prevOriginY = lastOriginY,
                    prevOriginZ = lastOriginZ,
                    prevAxisX = lastAxisX,
                    prevAxisY = lastAxisY,
                    prevAxisZ = lastAxisZ,
                    prevUpX = lastUpX,
                    prevUpY = lastUpY,
                    prevUpZ = lastUpZ,
                    prevTanHalfFov = lastTanHalfFov,
                    prevAspect = lastAspect,
                    prevNear = lastNear,
                    prevFar = lastFar,
                    projector = primaryProjector,
                )
        val mustRedraw = shouldRedrawGlesProjectorShadowMap(
            hasValidCachedShadow = cacheValid && fbo != 0 && depthTex != 0,
            targetReallocated = targetReallocated,
            framesSinceLastRedraw = elapsedFrames,
            structuralVersionChanged = structuralVersion != lastStructuralVersion,
            terrainVisibilityChanged = renderTerrain != lastRenderTerrain,
            projectorPoseOrFrustumChanged = poseOrFrustumChanged,
            hasDynamicSceneMotion = hasDynamicSceneMotion,
            deviceTier = deviceTier,
            sunCascadeReduction = sunCascadeReduction,
        )
        if (!mustRedraw) {
            framesSinceLastRedraw = elapsedFrames
            activeThisFrame = true
            return
        }

        val _ = buildGlesProjectorShadowViewProj(primaryProjector, lightViewProjScratch)
        lightViewProjScratch.copyInto(
            lightViewProj,
            destinationOffset = 0,
            startIndex = 0,
            endIndex = 16,
        )
        val projFrustum = FrustumCuller.fromSpotProjector(primaryProjector)
        val safeFar = ProjectorShadowPass.safeFarFor(primaryProjector).toFloat()

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo)
        GLES20.glViewport(0, 0, GLES_PROJECTOR_SHADOW_MAP_SIZE, GLES_PROJECTOR_SHADOW_MAP_SIZE)
        GLES20.glColorMask(false, false, false, false)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthMask(true)
        GLES20.glDepthFunc(GLES20.GL_LESS)
        GLES30.glClearBufferfv(GLES30.GL_DEPTH, 0, shadowDepthClear, 0)
        GLES20.glEnable(GLES20.GL_POLYGON_OFFSET_FILL)
        GLES20.glPolygonOffset(2.0f, 4.0f)

        sunShadowDrawState.beginPass()
        var activeProg: GlesProgram? = null
        var cullEnabled = true
        GLES20.glEnable(GLES20.GL_CULL_FACE)
        GLES20.glCullFace(GLES20.GL_BACK)

        if (renderTerrain && isTerrainReady) {
            depthProgram.use()
            activeProg = depthProgram
            GLES20.glDisable(GLES20.GL_CULL_FACE)
            cullEnabled = false
            GLES20.glUniformMatrix4fv(depthProgram.uniform("uLightViewProj"), 1, false, lightViewProj, 0)
            val terrainModelLoc = if (depthProgram.uModelLoc >= 0) depthProgram.uModelLoc else depthProgram.uniform("uModel")
            if (terrainModelLoc >= 0) {
                GLES20.glUniformMatrix4fv(terrainModelLoc, 1, false, terrainIdentity, 0)
            }
            val ox = primaryProjector.origin.x
            val oy = primaryProjector.origin.y
            val oz = primaryProjector.origin.z
            terrainChunkUpdater.forEachChunk { chunk ->
                if (isGlesTerrainChunkVisible(
                        boundsCenter = chunk.boundsCenter,
                        boundsHalfExtents = chunk.boundsHalfExtents,
                        cameraX = ox,
                        cameraY = oy,
                        cameraZ = oz,
                        frustumCuller = projFrustum,
                        maxDrawDistance = safeFar,
                    )
                ) {
                    GlesGeometryBuilder.drawMesh(depthProgram, chunk)
                    counters?.recordIndexedTriangles(chunk.indexCount)
                }
            }
        }

        val _ = collectGlesProjectorShadowCasters(
            opaqueItems = opaqueItems,
            frustumCuller = projFrustum,
            outCasters = shadowCastersScratch,
        )
        renderGlesShadowDepthCasters(
            depthProgram = depthProgram,
            riggedDepthProgram = riggedDepthProgram,
            maskedDepthProgram = maskedDepthProgram,
            maskedRiggedDepthProgram = maskedRiggedDepthProgram,
            whiteTextureId = whiteTextureId,
            elapsedSeconds = elapsedSeconds,
            nowNanos = nowNanos,
            uniformBuffers = uniformBuffers,
            uboReady = uboReady,
            lightViewProj = lightViewProj,
            casters = shadowCastersScratch,
            drawState = sunShadowDrawState,
            uvScratch = shadowUvScratch,
            initialActiveProg = activeProg,
            initialCullEnabled = cullEnabled,
            counters = counters,
        )

        cacheValid = true
        lastOriginX = primaryProjector.origin.x
        lastOriginY = primaryProjector.origin.y
        lastOriginZ = primaryProjector.origin.z
        lastAxisX = primaryProjector.axis.x
        lastAxisY = primaryProjector.axis.y
        lastAxisZ = primaryProjector.axis.z
        lastUpX = primaryProjector.up.x
        lastUpY = primaryProjector.up.y
        lastUpZ = primaryProjector.up.z
        lastTanHalfFov = primaryProjector.tanHalfFov
        lastAspect = primaryProjector.aspect
        lastNear = primaryProjector.near
        lastFar = primaryProjector.far
        lastStructuralVersion = structuralVersion
        lastRenderTerrain = renderTerrain
        framesSinceLastRedraw = 0
        activeThisFrame = true
        redrawnThisFrame = true
    }

    private fun ensureTarget(): Boolean {
        if (!isEs3) return false
        if (fbo != 0 && depthTex != 0) return true
        destroyResources()

        val targetSize = GLES_PROJECTOR_SHADOW_MAP_SIZE
        val texIds = IntArray(1)
        GLES20.glGenTextures(1, texIds, 0)
        val texId = texIds[0]
        if (texId == 0) return false
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
        val depthPrecision = allocateShadowDepthTextureWithPrecision(
            glNoError = GLES20.GL_NO_ERROR,
            getError = GLES20::glGetError,
            allocate24Bit = {
                GLES20.glTexImage2D(
                    GLES20.GL_TEXTURE_2D,
                    0,
                    GLES30.GL_DEPTH_COMPONENT24,
                    targetSize,
                    targetSize,
                    0,
                    GLES20.GL_DEPTH_COMPONENT,
                    GLES20.GL_UNSIGNED_INT,
                    null,
                )
            },
            allocate16Bit = {
                GLES20.glTexImage2D(
                    GLES20.GL_TEXTURE_2D,
                    0,
                    GLES20.GL_DEPTH_COMPONENT16,
                    targetSize,
                    targetSize,
                    0,
                    GLES20.GL_DEPTH_COMPONENT,
                    GLES20.GL_UNSIGNED_SHORT,
                    null,
                )
            },
        )
        if (depthPrecision == 0) {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
            GLES20.glDeleteTextures(1, intArrayOf(texId), 0)
            return false
        }
        val allocatedDepthBytesPerPixel = if (depthPrecision == 24) 3 else 2
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_NEAREST)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES30.GL_TEXTURE_COMPARE_MODE, GLES20.GL_NONE)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)

        val fboIds = IntArray(1)
        GLES20.glGenFramebuffers(1, fboIds, 0)
        val fboId = fboIds[0]
        if (fboId == 0) {
            GLES20.glDeleteTextures(1, intArrayOf(texId), 0)
            return false
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboId)
        GLES20.glFramebufferTexture2D(
            GLES20.GL_FRAMEBUFFER,
            GLES20.GL_DEPTH_ATTACHMENT,
            GLES20.GL_TEXTURE_2D,
            texId,
            0,
        )
        GLES30.glDrawBuffers(1, intArrayOf(GLES20.GL_NONE), 0)
        GLES30.glReadBuffer(GLES20.GL_NONE)
        val status = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        if (status != GLES20.GL_FRAMEBUFFER_COMPLETE) {
            GLES20.glDeleteFramebuffers(1, intArrayOf(fboId), 0)
            GLES20.glDeleteTextures(1, intArrayOf(texId), 0)
            return false
        }
        fbo = fboId
        depthTex = texId
        depthBytesPerPixel = allocatedDepthBytesPerPixel
        return true
    }

    fun invalidateCache() {
        cacheValid = false
        lastOriginX = Float.NaN
        lastOriginY = Float.NaN
        lastOriginZ = Float.NaN
        lastAxisX = Float.NaN
        lastAxisY = Float.NaN
        lastAxisZ = Float.NaN
        lastUpX = Float.NaN
        lastUpY = Float.NaN
        lastUpZ = Float.NaN
        lastTanHalfFov = Float.NaN
        lastAspect = Float.NaN
        lastNear = Float.NaN
        lastFar = Float.NaN
        lastStructuralVersion = Long.MIN_VALUE
        lastRenderTerrain = false
        framesSinceLastRedraw = 0
        redrawnThisFrame = false
    }

    fun resetContextLost() {
        fbo = 0
        depthTex = 0
        depthBytesPerPixel = 0
        activeThisFrame = false
        invalidateCache()
    }

    fun destroyResources() {
        if (fbo != 0) {
            GLES20.glDeleteFramebuffers(1, intArrayOf(fbo), 0)
            fbo = 0
        }
        if (depthTex != 0) {
            GLES20.glDeleteTextures(1, intArrayOf(depthTex), 0)
            depthTex = 0
        }
        depthBytesPerPixel = 0
        activeThisFrame = false
        invalidateCache()
    }
}

/**
 * Shared depth-only caster draw loop for both the directional sun shadow pass and the primary
 * spotlight projector shadow pass. Restores `GL_TEXTURE0`, cull face, polygon offset, color mask,
 * and framebuffer `0` on exit.
 */
internal fun renderGlesShadowDepthCasters(
    depthProgram: GlesProgram,
    riggedDepthProgram: GlesProgram?,
    maskedDepthProgram: GlesProgram?,
    maskedRiggedDepthProgram: GlesProgram?,
    whiteTextureId: Int,
    elapsedSeconds: Float,
    nowNanos: Long,
    uniformBuffers: GlesUniformBuffers,
    uboReady: Boolean,
    lightViewProj: FloatArray,
    casters: ArrayList<GlesDrawItem<GlesMeshBuffer>>,
    drawState: GlesDrawShadowState,
    uvScratch: FloatArray,
    initialActiveProg: GlesProgram?,
    initialCullEnabled: Boolean,
    counters: GlesFrameCounters? = null,
) {
    val riggedAvailable = riggedDepthProgram != null
    val maskedStaticAvailable = maskedDepthProgram != null
    val maskedRiggedAvailable = maskedRiggedDepthProgram != null
    var activeProg = initialActiveProg
    var lastBoneMatrices: FloatArray? = null
    var lastBoneCount = -1
    var boundTex = -1
    var cullEnabled = initialCullEnabled

    try {
        for (i in casters.indices) {
            val item = casters[i]
            val selectedId =
                GlesDrawListPlanner.resolveShadowProgramId(
                    item = item,
                    riggedAvailable = riggedAvailable,
                    maskedStaticAvailable = maskedStaticAvailable,
                    maskedRiggedAvailable = maskedRiggedAvailable,
                )
            val prog =
                when (selectedId) {
                    GlesShaderProgramId.SHADOW_RIGGED_MASKED -> maskedRiggedDepthProgram ?: riggedDepthProgram ?: depthProgram
                    GlesShaderProgramId.SHADOW_RIGGED -> riggedDepthProgram ?: depthProgram
                    GlesShaderProgramId.SHADOW_DEPTH_MASKED -> maskedDepthProgram ?: depthProgram
                    else -> depthProgram
                }
            val isRigged =
                selectedId == GlesShaderProgramId.SHADOW_RIGGED ||
                    selectedId == GlesShaderProgramId.SHADOW_RIGGED_MASKED
            val isMasked =
                selectedId == GlesShaderProgramId.SHADOW_DEPTH_MASKED ||
                    selectedId == GlesShaderProgramId.SHADOW_RIGGED_MASKED
            if (prog !== activeProg) {
                prog.use()
                activeProg = prog
                lastBoneMatrices = null
                lastBoneCount = -1
                drawState.reset()
                GLES20.glUniformMatrix4fv(prog.uniform("uLightViewProj"), 1, false, lightViewProj, 0)
                if (isMasked) {
                    val texLoc = prog.uniform("uTex")
                    if (texLoc >= 0) {
                        GLES20.glUniform1i(texLoc, 0)
                    }
                }
            }
            val wantCull = !item.doubleSided
            if (wantCull != cullEnabled) {
                if (wantCull) GLES20.glEnable(GLES20.GL_CULL_FACE) else GLES20.glDisable(GLES20.GL_CULL_FACE)
                cullEnabled = wantCull
            }
            if (isRigged) {
                val bones = item.boneMatrices
                if (bones != null && item.boneCount > 0) {
                    val count = minOf(item.boneCount, prog.maxBones)
                    if (prog.usesBoneUbo && uboReady) {
                        if (bones !== lastBoneMatrices || count != lastBoneCount) {
                            uniformBuffers.uploadBones(bones, count)
                            lastBoneMatrices = bones
                            lastBoneCount = count
                        }
                    } else {
                        val bonesLoc = if (prog.uBonesLoc >= 0) prog.uBonesLoc else prog.uniform("uBones")
                        if (drawState.shouldUploadBones(bonesLoc, bones, count)) {
                            GLES20.glUniformMatrix4fv(bonesLoc, count, false, bones, 0)
                        }
                    }
                }
            }
            if (isMasked) {
                val texId = if (item.textureGlId != 0) item.textureGlId else whiteTextureId
                if (texId != boundTex) {
                    GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
                    boundTex = texId
                }
                val uvTransformLoc = prog.uUvTransformLoc
                val uvRotLoc = prog.uUvRotLoc
                if (item.textureAnim != null) {
                    evaluateDrawItemUv(item, elapsedSeconds, uvScratch, nowNanos = nowNanos)
                    val repU = uvScratch[DRAW_UV_REPEAT_U]
                    val repV = uvScratch[DRAW_UV_REPEAT_V]
                    val offU = uvScratch[DRAW_UV_OFFSET_U]
                    val offV = uvScratch[DRAW_UV_OFFSET_V]
                    if (drawState.shouldUploadUvTransform(uvTransformLoc, repU, repV, offU, offV)) {
                        GLES20.glUniform4f(uvTransformLoc, repU, repV, offU, offV)
                    }
                    val cosR = uvScratch[DRAW_UV_COS_ROT]
                    val sinR = uvScratch[DRAW_UV_SIN_ROT]
                    if (drawState.shouldUploadUvRot(uvRotLoc, cosR, sinR)) {
                        GLES20.glUniform2f(uvRotLoc, cosR, sinR)
                    }
                } else {
                    if (drawState.shouldUploadUvTransform(
                            uvTransformLoc,
                            item.repeatU,
                            item.repeatV,
                            item.offsetU,
                            item.offsetV,
                        )
                    ) {
                        GLES20.glUniform4f(uvTransformLoc, item.repeatU, item.repeatV, item.offsetU, item.offsetV)
                    }
                    if (drawState.shouldUploadUvRot(uvRotLoc, item.cosRot, item.sinRot)) {
                        GLES20.glUniform2f(uvRotLoc, item.cosRot, item.sinRot)
                    }
                }
                val khrXformLoc = prog.uKhrBaseXformLoc
                val khrRotLoc = prog.uKhrBaseRotLoc
                val baseKhr = item.baseKhr
                val khrOffsetU = baseKhr?.offsetU ?: 0f
                val khrOffsetV = baseKhr?.offsetV ?: 0f
                val khrScaleU = baseKhr?.scaleU ?: 1f
                val khrScaleV = baseKhr?.scaleV ?: 1f
                if (drawState.shouldUploadKhrXform(
                        GlesDrawShadowState.KHR_SLOT_BASE,
                        khrXformLoc,
                        khrOffsetU,
                        khrOffsetV,
                        khrScaleU,
                        khrScaleV,
                    )
                ) {
                    GLES20.glUniform4f(khrXformLoc, khrOffsetU, khrOffsetV, khrScaleU, khrScaleV)
                }
                val khrRot = baseKhr?.rotation ?: 0f
                if (drawState.shouldUploadKhrRot(GlesDrawShadowState.KHR_SLOT_BASE, khrRotLoc, khrRot)) {
                    if (khrRot != 0f) {
                        GLES20.glUniform2f(khrRotLoc, cos(khrRot), sin(khrRot))
                    } else {
                        GLES20.glUniform2f(khrRotLoc, 1f, 0f)
                    }
                }
                val texFlipLoc = prog.uTexFlipYLoc
                val texFlip = item.textureGlId != 0 && item.textureFlipY
                if (drawState.shouldUploadTexFlipY(texFlipLoc, texFlip)) {
                    GLES20.glUniform1f(texFlipLoc, if (texFlip) 1f else 0f)
                }
                val colorLoc = prog.uColorLoc
                if (drawState.shouldUploadColor(colorLoc, item.colorR, item.colorG, item.colorB, item.colorA)) {
                    GLES20.glUniform4f(colorLoc, item.colorR, item.colorG, item.colorB, item.colorA)
                }
                val alphaCutoffLoc = prog.uAlphaCutoffLoc
                if (drawState.shouldUploadAlphaCutoff(alphaCutoffLoc, item.alphaCutoff)) {
                    GLES20.glUniform1f(alphaCutoffLoc, item.alphaCutoff)
                }
            }
            val modelLoc = if (prog.uModelLoc >= 0) prog.uModelLoc else prog.uniform("uModel")
            if (modelLoc >= 0) {
                GLES20.glUniformMatrix4fv(modelLoc, 1, false, item.modelMatrix, 0)
            }
            GlesGeometryBuilder.drawMesh(prog, item.mesh)
            counters?.recordIndexedTriangles(item.mesh.indexCount)
        }
    } finally {
        casters.clear()
    }

    if (boundTex != -1) {
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
    }
    GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
    if (!cullEnabled) {
        GLES20.glEnable(GLES20.GL_CULL_FACE)
    }
    GLES20.glDisable(GLES20.GL_POLYGON_OFFSET_FILL)
    GLES20.glColorMask(true, true, true, true)
    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
}

/**
 * Pure-Kotlin helper deferring projector shadow shader lookups until
 * [shouldRenderGlesProjectorShadowMap] returns `true` so disabled projector shadow passes never
 * consume per-frame compile budget.
 */
internal fun resolveGlesProjectorShadowPrograms(
    lib: GlesShaderLibrary,
    isEs3: Boolean,
    hasActiveProjector: Boolean,
    shadowDetail: Int,
    batterySaverEnabled: Boolean,
    gpuOverloaded: Boolean = false,
): GlesSunShadowPrograms {
    if (!shouldRenderGlesProjectorShadowMap(
            isEs3 = isEs3,
            hasActiveProjector = hasActiveProjector,
            shadowDetail = shadowDetail,
            batterySaverEnabled = batterySaverEnabled,
            gpuOverloaded = gpuOverloaded,
        )
    ) {
        return GlesSunShadowPrograms()
    }
    return GlesSunShadowPrograms(
        depth = lib[GlesShaderProgramId.SHADOW_DEPTH],
        riggedDepth = lib[GlesShaderProgramId.SHADOW_RIGGED],
        maskedDepth = lib[GlesShaderProgramId.SHADOW_DEPTH_MASKED],
        maskedRiggedDepth = lib[GlesShaderProgramId.SHADOW_RIGGED_MASKED],
    )
}

/**
 * Pure-Kotlin gate deciding whether the ES 3.0 primary spotlight projector 512x512 depth shadow
 * pass should execute, mirroring [ProjectorShadowPass.shouldRenderShadowMap].
 */
internal fun shouldRenderGlesProjectorShadowMap(
    isEs3: Boolean,
    hasActiveProjector: Boolean,
    shadowDetail: Int,
    batterySaverEnabled: Boolean,
    gpuOverloaded: Boolean = false,
): Boolean = isEs3 &&
    ProjectorShadowPass.shouldRenderShadowMap(
        hasBoundProjector = hasActiveProjector,
        effectiveSpotShadowDetail = shadowDetail,
        batterySaverEnabled = batterySaverEnabled,
        gpuOverloaded = gpuOverloaded,
    )

/**
 * Pure-Kotlin column-major perspective light-space matrix (`P * V`) for [projector] with standard
 * OpenGL ES clip depth (`[-1, 1]` mapped to `[0, 1]` by the depth buffer), matching
 * [ProjectorShadowPass.fovYDegreesFor], [ProjectorShadowPass.safeAspectFor],
 * [ProjectorShadowPass.safeNearFor], and [ProjectorShadowPass.safeFarFor].
 */
internal fun buildGlesProjectorShadowViewProj(
    projector: SpotProjector,
    outViewProj: FloatArray = FloatArray(16),
): FloatArray {
    require(outViewProj.size >= 16) {
        "outViewProj must have length >= 16, got ${outViewProj.size}"
    }
    val fwd = projector.axis.normalized(1e-6f, Vec3(1f, 0f, 0f))
    val right = fwd.cross(projector.up).normalized(1e-6f, projector.right.normalized(1e-6f, Vec3(0f, 1f, 0f)))
    val up = right.cross(fwd).normalized(1e-6f, Vec3(0f, 0f, 1f))

    val fovYRad = Math.toRadians(ProjectorShadowPass.fovYDegreesFor(projector))
    val f = 1.0 / tan(fovYRad * 0.5)
    val aspect = ProjectorShadowPass.safeAspectFor(projector)
    val near = ProjectorShadowPass.safeNearFor(projector)
    val far = ProjectorShadowPass.safeFarFor(projector)

    val sx = f / aspect
    val sy = f
    val invNearMinusFar = 1.0 / (near - far)
    val zScale = -(far + near) * invNearMinusFar
    val zTrans = 2.0 * far * near * invNearMinusFar

    val ox = projector.origin.x.toDouble()
    val oy = projector.origin.y.toDouble()
    val oz = projector.origin.z.toDouble()
    val rx = right.x.toDouble()
    val ry = right.y.toDouble()
    val rz = right.z.toDouble()
    val ux = up.x.toDouble()
    val uy = up.y.toDouble()
    val uz = up.z.toDouble()
    val ax = fwd.x.toDouble()
    val ay = fwd.y.toDouble()
    val az = fwd.z.toDouble()

    val rDotO = rx * ox + ry * oy + rz * oz
    val uDotO = ux * ox + uy * oy + uz * oz
    val aDotO = ax * ox + ay * oy + az * oz

    outViewProj[0] = (sx * rx).toFloat()
    outViewProj[1] = (sy * ux).toFloat()
    outViewProj[2] = (zScale * ax).toFloat()
    outViewProj[3] = ax.toFloat()

    outViewProj[4] = (sx * ry).toFloat()
    outViewProj[5] = (sy * uy).toFloat()
    outViewProj[6] = (zScale * ay).toFloat()
    outViewProj[7] = ay.toFloat()

    outViewProj[8] = (sx * rz).toFloat()
    outViewProj[9] = (sy * uz).toFloat()
    outViewProj[10] = (zScale * az).toFloat()
    outViewProj[11] = az.toFloat()

    outViewProj[12] = (-sx * rDotO).toFloat()
    outViewProj[13] = (-sy * uDotO).toFloat()
    outViewProj[14] = (-zScale * aDotO + zTrans).toFloat()
    outViewProj[15] = (-aDotO).toFloat()
    return outViewProj
}

/**
 * Project [worldPos] by column-major standard-GLES [viewProj] into `(u, v, depth01, clipW)`.
 */
internal fun projectGlesProjectorShadowPoint(
    viewProj: FloatArray,
    worldPos: Vec3,
): FloatArray {
    val cx = viewProj[0] * worldPos.x + viewProj[4] * worldPos.y + viewProj[8] * worldPos.z + viewProj[12]
    val cy = viewProj[1] * worldPos.x + viewProj[5] * worldPos.y + viewProj[9] * worldPos.z + viewProj[13]
    val cz = viewProj[2] * worldPos.x + viewProj[6] * worldPos.y + viewProj[10] * worldPos.z + viewProj[14]
    val cw = viewProj[3] * worldPos.x + viewProj[7] * worldPos.y + viewProj[11] * worldPos.z + viewProj[15]
    if (cw <= 1e-5f) return floatArrayOf(-1f, -1f, -1f, cw)
    val invW = 1f / cw
    return floatArrayOf(
        cx * invW * 0.5f + 0.5f,
        cy * invW * 0.5f + 0.5f,
        cz * invW * 0.5f + 0.5f,
        cw,
    )
}

/**
 * Pure-Kotlin mirror of `sampleProjectorShadowPcf` (single tap) for verifying standard-GLES depth
 * occlusion (`0f` = occluded, `1f` = lit).
 */
internal fun evaluateGlesProjectorShadowVisibility(
    viewProj: FloatArray,
    worldPos: Vec3,
    surfaceNormal: Vec3,
    projectorOrigin: Vec3,
    sampledDepth: Float,
    baseBias: Float = GLES_PROJECTOR_SHADOW_BIAS,
    strength: Float = GLES_PROJECTOR_SHADOW_STRENGTH,
): Float {
    val proj = projectGlesProjectorShadowPoint(viewProj, worldPos)
    val u = proj[0]
    val v = proj[1]
    val depth = proj[2]
    val cw = proj[3]
    if (cw <= 1e-5f || u < 0f || u > 1f || v < 0f || v > 1f || depth < 0f || depth > 1f) {
        return 1f
    }
    val toLight = (projectorOrigin - worldPos).normalized()
    val projNl = max(surfaceNormal.dot(toLight), 0f)
    val bias = max(baseBias * (1f - projNl), baseBias * 0.35f)
    val lit = if (depth - bias <= sampledDepth) 1f else 0f
    return 1f + (lit - 1f) * strength
}

/**
 * Pure-Kotlin change detector for primary [SpotProjector] pose and frustum parameters.
 */
internal fun hasGlesProjectorShadowParamsChanged(
    prevOriginX: Float,
    prevOriginY: Float,
    prevOriginZ: Float,
    prevAxisX: Float,
    prevAxisY: Float,
    prevAxisZ: Float,
    prevUpX: Float,
    prevUpY: Float,
    prevUpZ: Float,
    prevTanHalfFov: Float,
    prevAspect: Float,
    prevNear: Float,
    prevFar: Float,
    projector: SpotProjector,
    epsilon: Float = GLES_PROJECTOR_SHADOW_PARAM_EPSILON,
): Boolean {
    if (!prevOriginX.isFinite() || !prevOriginY.isFinite() || !prevOriginZ.isFinite() ||
        !prevAxisX.isFinite() || !prevAxisY.isFinite() || !prevAxisZ.isFinite() ||
        !prevUpX.isFinite() || !prevUpY.isFinite() || !prevUpZ.isFinite() ||
        !prevTanHalfFov.isFinite() || !prevAspect.isFinite() || !prevNear.isFinite() || !prevFar.isFinite()
    ) {
        return true
    }
    return abs(projector.origin.x - prevOriginX) > epsilon ||
        abs(projector.origin.y - prevOriginY) > epsilon ||
        abs(projector.origin.z - prevOriginZ) > epsilon ||
        abs(projector.axis.x - prevAxisX) > epsilon ||
        abs(projector.axis.y - prevAxisY) > epsilon ||
        abs(projector.axis.z - prevAxisZ) > epsilon ||
        abs(projector.up.x - prevUpX) > epsilon ||
        abs(projector.up.y - prevUpY) > epsilon ||
        abs(projector.up.z - prevUpZ) > epsilon ||
        abs(projector.tanHalfFov - prevTanHalfFov) > epsilon ||
        abs(projector.aspect - prevAspect) > epsilon ||
        abs(projector.near - prevNear) > epsilon ||
        abs(projector.far - prevFar) > epsilon
}

/**
 * Pure-Kotlin dirty-cache policy deciding whether the ES 3.0 primary projector shadow map must be
 * redrawn on the current frame, mirroring [shouldRedrawGlesSunShadowMap].
 */
internal fun shouldRedrawGlesProjectorShadowMap(
    hasValidCachedShadow: Boolean,
    targetReallocated: Boolean,
    framesSinceLastRedraw: Int,
    structuralVersionChanged: Boolean,
    terrainVisibilityChanged: Boolean,
    projectorPoseOrFrustumChanged: Boolean,
    hasDynamicSceneMotion: Boolean,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    sunCascadeReduction: Int = 0,
    maxStaleFrames: Int = GLES_SUN_SHADOW_MAX_STALE_FRAMES,
): Boolean {
    if (!hasValidCachedShadow || targetReallocated) return true
    if (structuralVersionChanged || terrainVisibilityChanged || projectorPoseOrFrustumChanged) return true
    if (hasDynamicSceneMotion) {
        val cadence = resolveGlesSunShadowMotionCadence(
            deviceTier = deviceTier,
            sunCascadeReduction = sunCascadeReduction,
        )
        return framesSinceLastRedraw >= minOf(cadence, maxStaleFrames)
    }
    return framesSinceLastRedraw >= maxStaleFrames
}

/**
 * Pure-Kotlin frustum culler collecting opaque draw items whose world bounding spheres intersect
 * the primary projector's [frustumCuller]. Conservatively retains items with non-finite bounds or
 * short matrices and adds [GLES_RIGGED_SHADOW_RADIUS_PADDING_METERS] for rigged casters.
 */
internal fun <T> collectGlesProjectorShadowCasters(
    opaqueItems: List<GlesDrawItem<T>>,
    frustumCuller: FrustumCuller,
    outCasters: MutableList<GlesDrawItem<T>>,
): Int {
    outCasters.clear()
    for (i in opaqueItems.indices) {
        val item = opaqueItems[i]
        val modelMatrix = item.modelMatrix
        val inside =
            if (modelMatrix.size < 16) {
                true
            } else {
                val cx = modelMatrix[12]
                val cy = modelMatrix[13]
                val cz = modelMatrix[14]
                val radius = item.worldBoundingRadius
                if (!cx.isFinite() || !cy.isFinite() || !cz.isFinite() || !radius.isFinite() || radius < 0f) {
                    true
                } else {
                    val effectiveRadius = radius + if (item.isRigged) GLES_RIGGED_SHADOW_RADIUS_PADDING_METERS else 0f
                    frustumCuller.intersectsSphere(cx, cy, cz, effectiveRadius)
                }
            }
        if (inside) {
            val _ = outCasters.add(item)
        }
    }
    return outCasters.size
}

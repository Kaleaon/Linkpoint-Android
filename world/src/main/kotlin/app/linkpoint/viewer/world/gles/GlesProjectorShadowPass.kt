package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import android.opengl.GLES30
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.SpotProjector
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.resolveSpotShadowMapSize
import app.linkpoint.viewer.world.ProjectorShadowPass
import app.linkpoint.viewer.world.shared.SharedTextureAnimPolicy
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.tan

/** Minimum scalar delta on projector pose/frustum parameters that forces an immediate shadow redraw. */
internal const val GLES_PROJECTOR_SHADOW_PARAM_EPSILON: Float = 1e-4f

/**
 * Resolve the per-slot resolution (`256`, `512`, or `1024` px) of the ES 3.0 two-slot spotlight
 * projector shadow atlas from [deviceTier], [shadowDetail], [shadowResolutionScale],
 * [gpuOverloaded], and [batterySaverEnabled], aligned with [ProjectorShadowPass.MIN_SLOT_SIZE]
 * and [ProjectorShadowPass.MAX_SLOT_SIZE].
 */
internal fun resolveGlesProjectorShadowSlotSize(
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    shadowDetail: Int = 2,
    shadowResolutionScale: Float = 1f,
    gpuOverloaded: Boolean = false,
    batterySaverEnabled: Boolean = false,
): Int = ProjectorShadowPass.sanitizeSlotSize(
    resolveSpotShadowMapSize(
        deviceTier = deviceTier,
        shadowDetail = shadowDetail,
        shadowResolutionScale = shadowResolutionScale,
        gpuOverloaded = gpuOverloaded,
        batterySaverEnabled = batterySaverEnabled,
    ),
)

/**
 * Pure-Kotlin zero-allocation pose/frustum cache tracking up to
 * [GlesShaderCatalog.MAX_SPOT_PROJECTORS] active spotlight projector shadow slots.
 */
internal class GlesProjectorShadowSlotCache {
    private val maxSlots = GlesShaderCatalog.MAX_SPOT_PROJECTORS
    private var valid = false
    private var cachedSlotCount = 0
    private val lastOriginX = FloatArray(maxSlots) { Float.NaN }
    private val lastOriginY = FloatArray(maxSlots) { Float.NaN }
    private val lastOriginZ = FloatArray(maxSlots) { Float.NaN }
    private val lastAxisX = FloatArray(maxSlots) { Float.NaN }
    private val lastAxisY = FloatArray(maxSlots) { Float.NaN }
    private val lastAxisZ = FloatArray(maxSlots) { Float.NaN }
    private val lastUpX = FloatArray(maxSlots) { Float.NaN }
    private val lastUpY = FloatArray(maxSlots) { Float.NaN }
    private val lastUpZ = FloatArray(maxSlots) { Float.NaN }
    private val lastTanHalfFov = FloatArray(maxSlots) { Float.NaN }
    private val lastAspect = FloatArray(maxSlots) { Float.NaN }
    private val lastNear = FloatArray(maxSlots) { Float.NaN }
    private val lastFar = FloatArray(maxSlots) { Float.NaN }

    val isValid: Boolean get() = valid
    val slotCount: Int get() = cachedSlotCount

    fun hasChanged(
        slotCount: Int,
        primaryProjector: SpotProjector,
        secondaryProjector: SpotProjector?,
        epsilon: Float = GLES_PROJECTOR_SHADOW_PARAM_EPSILON,
    ): Boolean {
        val clampedCount = slotCount.coerceIn(0, maxSlots)
        if (!valid || clampedCount != cachedSlotCount || clampedCount <= 0) return true
        if (hasSlotChanged(0, primaryProjector, epsilon)) return true
        if (clampedCount >= 2) {
            val second = secondaryProjector ?: return true
            if (hasSlotChanged(1, second, epsilon)) return true
        }
        return false
    }

    private fun hasSlotChanged(
        slot: Int,
        projector: SpotProjector,
        epsilon: Float,
    ): Boolean = hasGlesProjectorShadowParamsChanged(
        prevOriginX = lastOriginX[slot],
        prevOriginY = lastOriginY[slot],
        prevOriginZ = lastOriginZ[slot],
        prevAxisX = lastAxisX[slot],
        prevAxisY = lastAxisY[slot],
        prevAxisZ = lastAxisZ[slot],
        prevUpX = lastUpX[slot],
        prevUpY = lastUpY[slot],
        prevUpZ = lastUpZ[slot],
        prevTanHalfFov = lastTanHalfFov[slot],
        prevAspect = lastAspect[slot],
        prevNear = lastNear[slot],
        prevFar = lastFar[slot],
        projector = projector,
        epsilon = epsilon,
    )

    fun record(
        slotCount: Int,
        primaryProjector: SpotProjector,
        secondaryProjector: SpotProjector?,
    ) {
        val clampedCount = slotCount.coerceIn(1, maxSlots)
        recordSlot(0, primaryProjector)
        if (clampedCount >= 2 && secondaryProjector != null) {
            recordSlot(1, secondaryProjector)
            cachedSlotCount = 2
        } else {
            clearSlot(1)
            cachedSlotCount = 1
        }
        valid = true
    }

    private fun recordSlot(slot: Int, projector: SpotProjector) {
        lastOriginX[slot] = projector.origin.x
        lastOriginY[slot] = projector.origin.y
        lastOriginZ[slot] = projector.origin.z
        lastAxisX[slot] = projector.axis.x
        lastAxisY[slot] = projector.axis.y
        lastAxisZ[slot] = projector.axis.z
        lastUpX[slot] = projector.up.x
        lastUpY[slot] = projector.up.y
        lastUpZ[slot] = projector.up.z
        lastTanHalfFov[slot] = projector.tanHalfFov
        lastAspect[slot] = projector.aspect
        lastNear[slot] = projector.near
        lastFar[slot] = projector.far
    }

    private fun clearSlot(slot: Int) {
        lastOriginX[slot] = Float.NaN
        lastOriginY[slot] = Float.NaN
        lastOriginZ[slot] = Float.NaN
        lastAxisX[slot] = Float.NaN
        lastAxisY[slot] = Float.NaN
        lastAxisZ[slot] = Float.NaN
        lastUpX[slot] = Float.NaN
        lastUpY[slot] = Float.NaN
        lastUpZ[slot] = Float.NaN
        lastTanHalfFov[slot] = Float.NaN
        lastAspect[slot] = Float.NaN
        lastNear[slot] = Float.NaN
        lastFar[slot] = Float.NaN
    }

    fun invalidate() {
        valid = false
        cachedSlotCount = 0
        for (slot in 0 until maxSlots) {
            clearSlot(slot)
        }
    }
}

/**
 * Lightweight GL state operations used by directional sun and spotlight projector shadow passes
 * so pure-JVM unit tests can verify pass-level framebuffer and depth-only state lifecycles.
 */
internal interface GlesShadowPassGlOps {
    fun glBindFramebuffer(target: Int, framebuffer: Int)

    fun glColorMask(red: Boolean, green: Boolean, blue: Boolean, alpha: Boolean)

    fun glEnable(cap: Int)

    fun glDisable(cap: Int)

    fun glDepthMask(flag: Boolean)

    fun glDepthFunc(func: Int)

    fun glPolygonOffset(factor: Float, units: Float)

    fun glCullFace(mode: Int)

    fun glViewport(x: Int, y: Int, width: Int, height: Int)

    fun glScissor(x: Int, y: Int, width: Int, height: Int)

    fun glClearBufferfv(buffer: Int, drawbuffer: Int, value: FloatArray, offset: Int)

    fun glActiveTexture(texture: Int)

    fun glBindTexture(target: Int, texture: Int)
}

internal object DefaultGlesShadowPassGlOps : GlesShadowPassGlOps {
    override fun glBindFramebuffer(target: Int, framebuffer: Int) = GLES20.glBindFramebuffer(target, framebuffer)

    override fun glColorMask(red: Boolean, green: Boolean, blue: Boolean, alpha: Boolean) = GLES20.glColorMask(red, green, blue, alpha)

    override fun glEnable(cap: Int) = GLES20.glEnable(cap)

    override fun glDisable(cap: Int) = GLES20.glDisable(cap)

    override fun glDepthMask(flag: Boolean) = GLES20.glDepthMask(flag)

    override fun glDepthFunc(func: Int) = GLES20.glDepthFunc(func)

    override fun glPolygonOffset(factor: Float, units: Float) = GLES20.glPolygonOffset(factor, units)

    override fun glCullFace(mode: Int) = GLES20.glCullFace(mode)

    override fun glViewport(x: Int, y: Int, width: Int, height: Int) = GLES20.glViewport(x, y, width, height)

    override fun glScissor(x: Int, y: Int, width: Int, height: Int) = GLES20.glScissor(x, y, width, height)

    override fun glClearBufferfv(buffer: Int, drawbuffer: Int, value: FloatArray, offset: Int) = GLES30.glClearBufferfv(buffer, drawbuffer, value, offset)

    override fun glActiveTexture(texture: Int) = GLES20.glActiveTexture(texture)

    override fun glBindTexture(target: Int, texture: Int) = GLES20.glBindTexture(target, texture)
}

/** Read-only redraw eligibility summary for GLES projector shadow arbitration. */
internal data class GlesProjectorShadowEligibility(
    val eligible: Boolean,
    val slotCount: Int = 1,
    val missingTarget: Boolean = false,
)

/**
 * Owns the dedicated tier-scaled (`2 * slotSize x slotSize`) OpenGL ES 3.0 depth-only shadow atlas
 * FBO/texture and dual-slot dirty-cache state for up to two active [SpotProjector]s.
 */
internal class GlesProjectorShadowPass(
    private val isEs3: Boolean,
    internal var glOps: GlesShadowPassGlOps = DefaultGlesShadowPassGlOps,
) {
    private var fbo = 0
    private var depthTex = 0
    private var depthBytesPerPixel = 0
    private var allocatedSlotSize = 0
    private val lightViewProj = FloatArray(GlesShaderCatalog.MAX_SPOT_PROJECTORS * 16)
    private val lightViewProjScratch = FloatArray(16)
    private val slotCache = GlesProjectorShadowSlotCache()
    private var lastStructuralVersion = Long.MIN_VALUE
    private var lastRenderTerrain = false
    private var framesSinceLastRedraw = 0

    var activeThisFrame: Boolean = false
        private set
    var redrawnThisFrame: Boolean = false
        private set
    var activeSlotCount: Int = 0
        private set
    val mapTexId: Int get() = depthTex
    val mapSize: Int
        get() = if (fbo != 0 && depthTex != 0) allocatedSlotSize else 0
    val atlasWidth: Int
        get() = if (fbo != 0 && depthTex != 0 && allocatedSlotSize > 0) {
            ProjectorShadowPass.atlasWidthForSlotSize(allocatedSlotSize)
        } else {
            0
        }
    val atlasHeight: Int
        get() = mapSize
    val targetBytes: Long
        get() = computeGlesShadowTargetBytes(
            hasShadowDepthTexture = fbo != 0 && depthTex != 0,
            width = atlasWidth,
            height = atlasHeight,
            depthBytesPerPixel = depthBytesPerPixel,
        )
    val viewProjMatrix: FloatArray get() = lightViewProj

    /** Number of consecutive reuse/deferred frames since the last projector shadow atlas redraw. */
    val framesSinceRedraw: Int get() = framesSinceLastRedraw

    /**
     * Read-only eligibility check for projector shadow atlas redraws without allocating targets,
     * binding FBOs, or mutating cache counters.
     */
    fun evaluateRedrawEligibility(
        depthProgram: GlesProgram?,
        primaryProjector: SpotProjector?,
        secondaryProjector: SpotProjector? = null,
        shadowDetail: Int,
        shadowResolutionScale: Float = 1f,
        batterySaverEnabled: Boolean,
        renderTerrain: Boolean,
        allowSpotShadows: Boolean = true,
        sunCascadeReduction: Int,
        gpuOverloaded: Boolean,
        deviceTier: DeviceTier,
        structuralVersion: Long,
        hasDynamicSceneMotion: Boolean,
    ): GlesProjectorShadowEligibility {
        if (!shouldRenderGlesProjectorShadowMap(
                isEs3 = isEs3,
                hasActiveProjector = primaryProjector != null,
                shadowDetail = shadowDetail,
                batterySaverEnabled = batterySaverEnabled,
                gpuOverloaded = gpuOverloaded,
                allowSpotShadows = allowSpotShadows,
                sunCascadeReduction = sunCascadeReduction,
                deviceTier = deviceTier,
            ) || primaryProjector == null || depthProgram == null
        ) {
            return GlesProjectorShadowEligibility(eligible = false)
        }
        val targetSlotSize = resolveGlesProjectorShadowSlotSize(
            deviceTier = deviceTier,
            shadowDetail = shadowDetail,
            shadowResolutionScale = shadowResolutionScale,
            gpuOverloaded = gpuOverloaded,
            batterySaverEnabled = batterySaverEnabled,
        )
        val slotCount = if (secondaryProjector != null) GlesShaderCatalog.MAX_SPOT_PROJECTORS else 1
        val hasValidTarget = fbo != 0 && depthTex != 0
        val targetNeedsRealloc = !hasValidTarget || allocatedSlotSize != targetSlotSize
        val missingTarget = !slotCache.isValid || targetNeedsRealloc
        val poseOrFrustumChanged = slotCache.hasChanged(
            slotCount = slotCount,
            primaryProjector = primaryProjector,
            secondaryProjector = secondaryProjector,
        )
        val mustRedraw = shouldRedrawGlesProjectorShadowMap(
            hasValidCachedShadow = slotCache.isValid && hasValidTarget,
            targetReallocated = targetNeedsRealloc,
            framesSinceLastRedraw = framesSinceLastRedraw + 1,
            structuralVersionChanged = structuralVersion != lastStructuralVersion,
            terrainVisibilityChanged = renderTerrain != lastRenderTerrain,
            projectorPoseOrFrustumChanged = poseOrFrustumChanged,
            hasDynamicSceneMotion = hasDynamicSceneMotion,
            deviceTier = deviceTier,
            sunCascadeReduction = sunCascadeReduction,
        )
        return GlesProjectorShadowEligibility(
            eligible = mustRedraw,
            slotCount = slotCount,
            missingTarget = missingTarget,
        )
    }

    /**
     * Renders a dedicated tier-scaled `2 * slotSize x slotSize` perspective depth shadow atlas for
     * up to two active ES 3.0 [SpotProjector]s (`primaryProjector` in slot 0 and
     * `secondaryProjector` in slot 1) when ES 3.0 is active, `shadowDetail >= 2`,
     * [allowSpotShadows] is `true`, [deviceTier] is not [DeviceTier.CONSTRAINED],
     * `sunCascadeReduction < 2`, Battery Saver is off, and the GPU is not overloaded. Releases the
     * depth FBO and texture immediately when inactive.
     */
    fun render(
        depthProgram: GlesProgram?,
        riggedDepthProgram: GlesProgram?,
        maskedDepthProgram: GlesProgram?,
        maskedRiggedDepthProgram: GlesProgram?,
        depthInstancedProgram: GlesProgram? = null,
        maskedDepthInstancedProgram: GlesProgram? = null,
        whiteTextureId: Int,
        elapsedSeconds: Float,
        nowNanos: Long,
        uniformBuffers: GlesUniformBuffers,
        uboReady: Boolean,
        opaqueItems: List<GlesDrawItem<GlesMeshBuffer>>,
        primaryProjector: SpotProjector?,
        secondaryProjector: SpotProjector? = null,
        shadowDetail: Int,
        shadowResolutionScale: Float = 1f,
        batterySaverEnabled: Boolean,
        renderTerrain: Boolean,
        isTerrainReady: Boolean,
        terrainIdentity: FloatArray,
        terrainChunkUpdater: GlesTerrainChunkUpdater<GlesMeshBuffer>,
        shadowDepthClear: FloatArray,
        sunShadowDrawState: GlesDrawShadowState,
        shadowUvScratch: FloatArray,
        shadowCastersScratch: ArrayList<GlesDrawItem<GlesMeshBuffer>>,
        shadowBatchScratch: GlesShadowBatchScratch<GlesMeshBuffer>? = null,
        allowSpotShadows: Boolean = true,
        sunCascadeReduction: Int,
        gpuOverloaded: Boolean,
        deviceTier: DeviceTier,
        structuralVersion: Long,
        hasDynamicSceneMotion: Boolean,
        counters: GlesFrameCounters? = null,
        cameraPosX: Float = Float.NaN,
        cameraPosY: Float = Float.NaN,
        cameraPosZ: Float = Float.NaN,
        textureAnimFrameIndex: Long = 0L,
        textureAnimStepDivisor: Int = SharedTextureAnimPolicy.FULL_STEP_DIVISOR,
        maxTextureAnimDistanceMeters: Float = Float.POSITIVE_INFINITY,
        allowRedraw: Boolean = true,
    ) {
        activeThisFrame = false
        redrawnThisFrame = false
        activeSlotCount = 0
        if (!shouldRenderGlesProjectorShadowMap(
                isEs3 = isEs3,
                hasActiveProjector = primaryProjector != null,
                shadowDetail = shadowDetail,
                batterySaverEnabled = batterySaverEnabled,
                gpuOverloaded = gpuOverloaded,
                allowSpotShadows = allowSpotShadows,
                sunCascadeReduction = sunCascadeReduction,
                deviceTier = deviceTier,
            ) || primaryProjector == null
        ) {
            destroyResources()
            return
        }
        if (depthProgram == null) {
            invalidateCache()
            return
        }

        val slotCount = if (secondaryProjector != null) GlesShaderCatalog.MAX_SPOT_PROJECTORS else 1
        if (!allowRedraw) {
            if (slotCache.isValid && fbo != 0 && depthTex != 0) {
                framesSinceLastRedraw++
                val reusableSlots = minOf(slotCount, slotCache.slotCount).coerceAtLeast(0)
                activeSlotCount = reusableSlots
                activeThisFrame = reusableSlots > 0
            }
            return
        }

        val targetSlotSize = resolveGlesProjectorShadowSlotSize(
            deviceTier = deviceTier,
            shadowDetail = shadowDetail,
            shadowResolutionScale = shadowResolutionScale,
            gpuOverloaded = gpuOverloaded,
            batterySaverEnabled = batterySaverEnabled,
        )
        val prevFbo = fbo
        val prevTex = depthTex
        val prevSlotSize = allocatedSlotSize
        if (!ensureTarget(targetSlotSize)) {
            invalidateCache()
            return
        }
        val targetReallocated = fbo != prevFbo || depthTex != prevTex || allocatedSlotSize != prevSlotSize

        val elapsedFrames = framesSinceLastRedraw + 1
        val poseOrFrustumChanged = slotCache.hasChanged(
            slotCount = slotCount,
            primaryProjector = primaryProjector,
            secondaryProjector = secondaryProjector,
        )
        val mustRedraw = shouldRedrawGlesProjectorShadowMap(
            hasValidCachedShadow = slotCache.isValid && fbo != 0 && depthTex != 0,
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
            activeSlotCount = slotCount
            activeThisFrame = true
            return
        }

        val slotSize = allocatedSlotSize
        try {
            glOps.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo)
            glOps.glColorMask(false, false, false, false)
            glOps.glEnable(GLES20.GL_DEPTH_TEST)
            glOps.glDepthMask(true)
            glOps.glDepthFunc(GLES20.GL_LESS)
            glOps.glEnable(GLES20.GL_POLYGON_OFFSET_FILL)
            glOps.glPolygonOffset(2.0f, 4.0f)
            glOps.glEnable(GLES20.GL_SCISSOR_TEST)

            for (slot in 0 until slotCount) {
                val projector = if (slot == 0) primaryProjector else secondaryProjector ?: break
                val _ = buildGlesProjectorShadowViewProj(projector, lightViewProjScratch)
                lightViewProjScratch.copyInto(
                    lightViewProj,
                    destinationOffset = slot * 16,
                    startIndex = 0,
                    endIndex = 16,
                )
                val projFrustum = FrustumCuller.fromSpotProjector(projector)
                val safeFar = ProjectorShadowPass.safeFarFor(projector).toFloat()
                val tileX = slot * slotSize

                glOps.glViewport(tileX, 0, slotSize, slotSize)
                glOps.glScissor(tileX, 0, slotSize, slotSize)
                glOps.glClearBufferfv(GLES30.GL_DEPTH, 0, shadowDepthClear, 0)

                sunShadowDrawState.beginPass()
                var activeProg: GlesProgram? = null
                var cullEnabled = true
                glOps.glEnable(GLES20.GL_CULL_FACE)
                glOps.glCullFace(GLES20.GL_BACK)

                if (renderTerrain && isTerrainReady) {
                    depthProgram.use()
                    activeProg = depthProgram
                    glOps.glDisable(GLES20.GL_CULL_FACE)
                    cullEnabled = false
                    GLES20.glUniformMatrix4fv(depthProgram.uniform("uLightViewProj"), 1, false, lightViewProjScratch, 0)
                    val terrainModelLoc = if (depthProgram.uModelLoc >= 0) depthProgram.uModelLoc else depthProgram.uniform("uModel")
                    if (terrainModelLoc >= 0) {
                        GLES20.glUniformMatrix4fv(terrainModelLoc, 1, false, terrainIdentity, 0)
                    }
                    val ox = projector.origin.x
                    val oy = projector.origin.y
                    val oz = projector.origin.z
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
                    depthInstancedProgram = depthInstancedProgram,
                    maskedDepthInstancedProgram = maskedDepthInstancedProgram,
                    isEs3 = isEs3,
                    shadowBatchScratch = shadowBatchScratch,
                    whiteTextureId = whiteTextureId,
                    elapsedSeconds = elapsedSeconds,
                    nowNanos = nowNanos,
                    uniformBuffers = uniformBuffers,
                    uboReady = uboReady,
                    lightViewProj = lightViewProjScratch,
                    casters = shadowCastersScratch,
                    drawState = sunShadowDrawState,
                    uvScratch = shadowUvScratch,
                    initialActiveProg = activeProg,
                    initialCullEnabled = cullEnabled,
                    counters = counters,
                    cameraPosX = cameraPosX,
                    cameraPosY = cameraPosY,
                    cameraPosZ = cameraPosZ,
                    textureAnimFrameIndex = textureAnimFrameIndex,
                    textureAnimStepDivisor = textureAnimStepDivisor,
                    maxTextureAnimDistanceMeters = maxTextureAnimDistanceMeters,
                    glOps = glOps,
                )
            }
        } finally {
            glOps.glDisable(GLES20.GL_SCISSOR_TEST)
            glOps.glDisable(GLES20.GL_POLYGON_OFFSET_FILL)
            glOps.glColorMask(true, true, true, true)
            glOps.glEnable(GLES20.GL_CULL_FACE)
            glOps.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        }
        if (slotCount < GlesShaderCatalog.MAX_SPOT_PROJECTORS) {
            lightViewProj.fill(0f, fromIndex = slotCount * 16, toIndex = lightViewProj.size)
        }

        slotCache.record(
            slotCount = slotCount,
            primaryProjector = primaryProjector,
            secondaryProjector = secondaryProjector,
        )
        lastStructuralVersion = structuralVersion
        lastRenderTerrain = renderTerrain
        framesSinceLastRedraw = 0
        activeSlotCount = slotCount
        activeThisFrame = true
        redrawnThisFrame = true
    }

    private fun ensureTarget(targetSlotSize: Int): Boolean {
        if (!isEs3) return false
        val safeSlotSize = ProjectorShadowPass.sanitizeSlotSize(targetSlotSize)
        if (fbo != 0 && depthTex != 0 && allocatedSlotSize == safeSlotSize) return true
        destroyResources()

        val targetWidth = ProjectorShadowPass.atlasWidthForSlotSize(safeSlotSize)
        val target = createGlesShadowDepthTarget(targetWidth = targetWidth, targetHeight = safeSlotSize) ?: return false
        fbo = target.fbo
        depthTex = target.depthTex
        depthBytesPerPixel = target.depthBytesPerPixel
        allocatedSlotSize = safeSlotSize
        return true
    }

    fun invalidateCache() {
        slotCache.invalidate()
        lastStructuralVersion = Long.MIN_VALUE
        lastRenderTerrain = false
        framesSinceLastRedraw = 0
        redrawnThisFrame = false
    }

    fun resetContextLost() {
        fbo = 0
        depthTex = 0
        depthBytesPerPixel = 0
        allocatedSlotSize = 0
        activeSlotCount = 0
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
        allocatedSlotSize = 0
        activeSlotCount = 0
        activeThisFrame = false
        invalidateCache()
    }
}

/**
 * Shared depth-only caster draw loop for both the directional sun shadow pass and the spotlight
 * projector shadow pass. Restores `GL_TEXTURE0` and `GL_CULL_FACE` on exit; callers own
 * framebuffer binding and depth-only pass state teardown (`GL_SCISSOR_TEST`,
 * `GL_POLYGON_OFFSET_FILL`, color mask, and framebuffer `0`).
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
    depthInstancedProgram: GlesProgram? = null,
    maskedDepthInstancedProgram: GlesProgram? = null,
    isEs3: Boolean = false,
    shadowBatchScratch: GlesShadowBatchScratch<GlesMeshBuffer>? = null,
    counters: GlesFrameCounters? = null,
    cameraPosX: Float = Float.NaN,
    cameraPosY: Float = Float.NaN,
    cameraPosZ: Float = Float.NaN,
    textureAnimFrameIndex: Long = 0L,
    textureAnimStepDivisor: Int = SharedTextureAnimPolicy.FULL_STEP_DIVISOR,
    maxTextureAnimDistanceMeters: Float = Float.POSITIVE_INFINITY,
    glOps: GlesShadowPassGlOps = DefaultGlesShadowPassGlOps,
) {
    val riggedAvailable = riggedDepthProgram != null
    val maskedStaticAvailable = maskedDepthProgram != null
    val maskedRiggedAvailable = maskedRiggedDepthProgram != null
    val instanceUboReady = isEs3 && uboReady && uniformBuffers.isInstanceReady
    var activeProg = initialActiveProg
    var lastBoneMatrices: FloatArray? = null
    var lastBoneCount = -1
    var boundTex = -1
    var cullEnabled = initialCullEnabled

    fun drawSingleShadowItem(
        item: GlesDrawItem<GlesMeshBuffer>,
        selectedId: GlesShaderProgramId,
    ) {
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
            if (wantCull) glOps.glEnable(GLES20.GL_CULL_FACE) else glOps.glDisable(GLES20.GL_CULL_FACE)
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
            boundTex =
                bindGlesShadowMaskedUniforms(
                    prog = prog,
                    item = item,
                    shadowState = drawState,
                    boundTex = boundTex,
                    whiteTextureId = whiteTextureId,
                    evaluateAnimatedUv = true,
                    elapsedSeconds = elapsedSeconds,
                    nowNanos = nowNanos,
                    uvScratch = uvScratch,
                    camX = cameraPosX,
                    camY = cameraPosY,
                    camZ = cameraPosZ,
                    frameIndex = textureAnimFrameIndex,
                    stepDivisor = textureAnimStepDivisor,
                    maxDistanceMeters = maxTextureAnimDistanceMeters,
                )
        }
        val modelLoc = if (prog.uModelLoc >= 0) prog.uModelLoc else prog.uniform("uModel")
        if (modelLoc >= 0) {
            GLES20.glUniformMatrix4fv(modelLoc, 1, false, item.modelMatrix, 0)
        }
        GlesGeometryBuilder.drawMesh(prog, item.mesh)
        counters?.recordIndexedTriangles(item.mesh.indexCount)
    }

    try {
        if (shadowBatchScratch != null) {
            GlesDrawListPlanner.planShadowInstanceBatchesInto(
                shadowCasters = casters,
                riggedAvailable = riggedAvailable,
                maskedStaticAvailable = maskedStaticAvailable,
                maskedRiggedAvailable = maskedRiggedAvailable,
                scratch = shadowBatchScratch,
            )
            val shadowBatches = shadowBatchScratch.batches
            for (b in shadowBatches.indices) {
                val batch = shadowBatches[b]
                val batchItems = batch.items
                val rep = batch.representative
                val instProg =
                    if (instanceUboReady && batch.isInstanced && rep.mesh.vao != 0) {
                        when (batch.programId) {
                            GlesShaderProgramId.SHADOW_DEPTH -> depthInstancedProgram
                            GlesShaderProgramId.SHADOW_DEPTH_MASKED -> maskedDepthInstancedProgram
                            else -> null
                        }
                    } else {
                        null
                    }
                if (instProg != null && instProg.usesInstanceUbo) {
                    val isMasked = batch.programId == GlesShaderProgramId.SHADOW_DEPTH_MASKED
                    if (instProg !== activeProg) {
                        instProg.use()
                        activeProg = instProg
                        lastBoneMatrices = null
                        lastBoneCount = -1
                        drawState.reset()
                        GLES20.glUniformMatrix4fv(instProg.uniform("uLightViewProj"), 1, false, lightViewProj, 0)
                        if (isMasked) {
                            val texLoc = instProg.uniform("uTex")
                            if (texLoc >= 0) {
                                GLES20.glUniform1i(texLoc, 0)
                            }
                        }
                    }
                    val wantCull = !rep.doubleSided
                    if (wantCull != cullEnabled) {
                        if (wantCull) glOps.glEnable(GLES20.GL_CULL_FACE) else glOps.glDisable(GLES20.GL_CULL_FACE)
                        cullEnabled = wantCull
                    }
                    if (isMasked) {
                        boundTex =
                            bindGlesShadowMaskedUniforms(
                                prog = instProg,
                                item = rep,
                                shadowState = drawState,
                                boundTex = boundTex,
                                whiteTextureId = whiteTextureId,
                                evaluateAnimatedUv = false,
                                elapsedSeconds = elapsedSeconds,
                                nowNanos = nowNanos,
                                uvScratch = uvScratch,
                            )
                    }
                    val uploaded = uniformBuffers.uploadInstances(batchItems)
                    if (uploaded == batch.instanceCount && GlesGeometryBuilder.drawMeshInstanced(rep.mesh, uploaded)) {
                        counters?.recordTriangles((rep.mesh.indexCount / 3) * uploaded)
                        continue
                    }
                }
                for (i in batchItems.indices) {
                    drawSingleShadowItem(batchItems[i], batch.programId)
                }
            }
        } else {
            for (i in casters.indices) {
                val item = casters[i]
                val selectedId =
                    GlesDrawListPlanner.resolveShadowProgramId(
                        item = item,
                        riggedAvailable = riggedAvailable,
                        maskedStaticAvailable = maskedStaticAvailable,
                        maskedRiggedAvailable = maskedRiggedAvailable,
                    )
                drawSingleShadowItem(item, selectedId)
            }
        }
    } finally {
        shadowBatchScratch?.reset()
        casters.clear()
    }

    if (boundTex != -1) {
        glOps.glActiveTexture(GLES20.GL_TEXTURE0)
        glOps.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
    }
    glOps.glActiveTexture(GLES20.GL_TEXTURE0)
    if (!cullEnabled) {
        glOps.glEnable(GLES20.GL_CULL_FACE)
    }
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
    allowSpotShadows: Boolean = true,
    sunCascadeReduction: Int = 0,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
): GlesSunShadowPrograms {
    if (!shouldRenderGlesProjectorShadowMap(
            isEs3 = isEs3,
            hasActiveProjector = hasActiveProjector,
            shadowDetail = shadowDetail,
            batterySaverEnabled = batterySaverEnabled,
            gpuOverloaded = gpuOverloaded,
            allowSpotShadows = allowSpotShadows,
            sunCascadeReduction = sunCascadeReduction,
            deviceTier = deviceTier,
        )
    ) {
        return GlesSunShadowPrograms()
    }
    return GlesSunShadowPrograms(
        depth = lib[GlesShaderProgramId.SHADOW_DEPTH],
        riggedDepth = lib[GlesShaderProgramId.SHADOW_RIGGED],
        maskedDepth = lib[GlesShaderProgramId.SHADOW_DEPTH_MASKED],
        maskedRiggedDepth = lib[GlesShaderProgramId.SHADOW_RIGGED_MASKED],
        depthInstanced = lib.getInstanced(GlesShaderProgramId.SHADOW_DEPTH),
        maskedDepthInstanced = lib.getInstanced(GlesShaderProgramId.SHADOW_DEPTH_MASKED),
    )
}

/**
 * Pure-Kotlin gate deciding whether the ES 3.0 spotlight projector depth shadow pass should
 * execute, mirroring [ProjectorShadowPass.shouldRenderShadowMap] and enforcing the adaptive
 * governor's [allowSpotShadows], [sunCascadeReduction], and [deviceTier] budgets.
 */
internal fun shouldRenderGlesProjectorShadowMap(
    isEs3: Boolean,
    hasActiveProjector: Boolean,
    shadowDetail: Int,
    batterySaverEnabled: Boolean,
    gpuOverloaded: Boolean = false,
    allowSpotShadows: Boolean = true,
    sunCascadeReduction: Int = 0,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
): Boolean = isEs3 &&
    allowSpotShadows &&
    deviceTier != DeviceTier.CONSTRAINED &&
    sunCascadeReduction < 2 &&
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
 * Pure-Kotlin mirror of the two-slot clamped 2x2 PCF `sampleProjectorShadowPcf` shader helper.
 * Maps local projector UV into tile `[0.0, 0.5]` (slot 0) or `[0.5, 1.0]` (slot 1) and clamps
 * every PCF tap strictly within half-texel-inset tile bounds so adjacent slots never bleed.
 */
internal fun evaluateGlesProjectorShadowAtlasPcf(
    viewProj: FloatArray,
    worldPos: Vec3,
    surfaceNormal: Vec3,
    projectorOrigin: Vec3,
    slotIndex: Int,
    slotSize: Int,
    sampleDepthAtUv: (u: Float, v: Float) -> Float,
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

    val safeSlot = ProjectorShadowPass.sanitizeSlotSize(slotSize)
    val texelV = 1f / safeSlot.toFloat()
    val texelU = 0.5f * texelV
    val halfTexelU = 0.5f * texelU
    val halfTexelV = 0.5f * texelV
    val tileOriginU = if (slotIndex == 0) 0f else 0.5f
    val minU = tileOriginU + halfTexelU
    val maxU = tileOriginU + 0.5f - halfTexelU
    val minV = halfTexelV
    val maxV = 1f - halfTexelV
    val atlasU = u * 0.5f + tileOriginU
    val atlasV = v

    var lit = 0f
    val ref = depth - bias
    if (ref <= sampleDepthAtUv((atlasU - halfTexelU).coerceIn(minU, maxU), (atlasV - halfTexelV).coerceIn(minV, maxV))) lit += 1f
    if (ref <= sampleDepthAtUv((atlasU + halfTexelU).coerceIn(minU, maxU), (atlasV - halfTexelV).coerceIn(minV, maxV))) lit += 1f
    if (ref <= sampleDepthAtUv((atlasU - halfTexelU).coerceIn(minU, maxU), (atlasV + halfTexelV).coerceIn(minV, maxV))) lit += 1f
    if (ref <= sampleDepthAtUv((atlasU + halfTexelU).coerceIn(minU, maxU), (atlasV + halfTexelV).coerceIn(minV, maxV))) lit += 1f
    return 1f + (lit * 0.25f - 1f) * strength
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

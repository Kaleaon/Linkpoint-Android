package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import android.opengl.GLES30
import android.opengl.Matrix
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.SpotProjector
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.blurHappySize
import app.linkpoint.core.scene.sunShadowsEnabled
import app.linkpoint.viewer.world.Lighting
import app.linkpoint.viewer.world.WorldRenderOptimization
import app.linkpoint.viewer.world.shared.SharedTextureAnimPolicy
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.sqrt

/** Read-only redraw eligibility summary for GLES directional sun shadow arbitration. */
internal data class GlesSunShadowEligibility(
    val eligible: Boolean,
    val cascadeCount: Int = 1,
    val missingTarget: Boolean = false,
)

/**
 * Read-only eligibility check for directional sun shadow map redraws without mutating GL state,
 * allocating FBOs, or advancing cache counters.
 */
internal fun GlesEnvironmentPasses.evaluateSunShadowRedrawEligibilityImpl(
    depthProgram: GlesProgram?,
    lighting: Lighting,
    focusPos: Vec3,
    viewportWidth: Int,
    viewportHeight: Int,
    shadowDetail: Int,
    shadowResolutionScale: Float,
    batterySaverEnabled: Boolean,
    renderTerrain: Boolean,
    sunCascadeReduction: Int = 0,
    gpuOverloaded: Boolean = false,
    thermalThrottling: Boolean = false,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    structuralVersion: Long = 0L,
    hasDynamicSceneMotion: Boolean = false,
): GlesSunShadowEligibility {
    if (!shouldRenderGlesSunShadowMap(
            isEs3 = isEs3,
            shadowDetail = shadowDetail,
            batterySaverEnabled = batterySaverEnabled,
            sunCascadeReduction = sunCascadeReduction,
            gpuOverloaded = gpuOverloaded,
            thermalThrottling = thermalThrottling,
            deviceTier = deviceTier,
        ) || depthProgram == null
    ) {
        return GlesSunShadowEligibility(eligible = false)
    }

    val lx = lighting.lightDir[0]
    val ly = lighting.lightDir[1]
    val lz = lighting.lightDir[2]
    val len = sqrt(lx * lx + ly * ly + lz * lz)
    if (len < 1e-4f || lz / len <= 0.03f) {
        return GlesSunShadowEligibility(eligible = false)
    }
    val dirX = lx / len
    val dirY = ly / len
    val dirZ = lz / len

    val layout = resolveGlesSunShadowAtlasLayout(
        viewportWidth = viewportWidth,
        viewportHeight = viewportHeight,
        shadowDetail = shadowDetail,
        shadowResolutionScale = shadowResolutionScale,
        maxTextureSize = textures.maxTextureSize,
        gpuOverloaded = gpuOverloaded,
        batterySaverEnabled = batterySaverEnabled,
        deviceTier = deviceTier,
        sunCascadeReduction = sunCascadeReduction,
        thermalThrottling = thermalThrottling,
    )
    val cascadeCount = layout.cascadeCount.coerceIn(1, GLES_SUN_SHADOW_MAX_CASCADES)
    val hasValidTarget = shadowFbo != 0 && shadowDepthTex != 0
    val targetNeedsRealloc =
        !hasValidTarget ||
            shadowSize != layout.tileSize ||
            shadowAtlasWidth != layout.atlasWidth ||
            shadowCascadeCount != layout.cascadeCount
    val missingTarget = !shadowCacheValid || targetNeedsRealloc

    val nearHalfExtent = layout.nearHalfExtent
    val nearLightDist = resolveGlesSunShadowLightDist(nearHalfExtent)
    buildGlesSunShadowLightView(
        focusX = focusPos.x,
        focusY = focusPos.y,
        focusZ = focusPos.z,
        dirX = dirX,
        dirY = dirY,
        dirZ = dirZ,
        shadowSize = layout.tileSize,
        outLightView = shadowLightViewScratch,
        halfExtent = nearHalfExtent,
        lightDist = nearLightDist,
    )
    val snapX = shadowLightViewScratch[12]
    val snapY = shadowLightViewScratch[13]
    val snapZ = shadowLightViewScratch[14]
    val nearTexelWorld = (nearHalfExtent * 2f) / layout.tileSize.coerceAtLeast(1)
    val elapsedNearFrames = shadowFramesSinceLastRedraw + 1
    val nearHalfExtentChanged =
        !shadowCacheValid ||
            !shadowLastHalfExtent.isFinite() ||
            nearHalfExtent != shadowLastHalfExtent
    val lightDirChanged =
        !shadowCacheValid ||
            hasGlesSunShadowLightDirChanged(
                prevDirX = shadowLastLightDirX,
                prevDirY = shadowLastLightDirY,
                prevDirZ = shadowLastLightDirZ,
                curDirX = dirX,
                curDirY = dirY,
                curDirZ = dirZ,
            )
    val nearOriginChanged =
        !shadowCacheValid ||
            hasGlesSunShadowSnappedOriginChanged(
                prevSnapX = shadowLastSnapX,
                prevSnapY = shadowLastSnapY,
                prevSnapZ = shadowLastSnapZ,
                curSnapX = snapX,
                curSnapY = snapY,
                curSnapZ = snapZ,
                zEpsilon = nearTexelWorld,
            )
    val structuralChanged = structuralVersion != shadowLastStructuralVersion
    val terrainVisChanged = renderTerrain != shadowLastRenderTerrain
    val sizeChanged = layout.tileSize != shadowLastSize
    val mustRedrawNear = shouldRedrawGlesSunShadowMap(
        hasValidCachedShadow = shadowCacheValid && hasValidTarget,
        targetReallocated = targetNeedsRealloc,
        framesSinceLastRedraw = elapsedNearFrames,
        structuralVersionChanged = structuralChanged,
        terrainVisibilityChanged = terrainVisChanged,
        shadowSizeChanged = sizeChanged,
        lightDirChanged = lightDirChanged,
        snappedOriginChanged = nearOriginChanged,
        hasDynamicSceneMotion = hasDynamicSceneMotion,
        deviceTier = deviceTier,
        sunCascadeReduction = sunCascadeReduction,
        halfExtentChanged = nearHalfExtentChanged,
    )

    val mustRedrawFar = if (cascadeCount >= 2) {
        val farHalfExtent = layout.farHalfExtent
        val farLightDist = resolveGlesSunShadowLightDist(farHalfExtent)
        buildGlesSunShadowLightView(
            focusX = focusPos.x,
            focusY = focusPos.y,
            focusZ = focusPos.z,
            dirX = dirX,
            dirY = dirY,
            dirZ = dirZ,
            shadowSize = layout.tileSize,
            outLightView = shadowLightViewScratchFar,
            halfExtent = farHalfExtent,
            lightDist = farLightDist,
        )
        val farSnapX = shadowLightViewScratchFar[12]
        val farSnapY = shadowLightViewScratchFar[13]
        val farSnapZ = shadowLightViewScratchFar[14]
        val farTexelWorld = (farHalfExtent * 2f) / layout.tileSize.coerceAtLeast(1)
        val elapsedFarFrames = shadowFarFramesSinceLastRedraw + 1
        val farHalfExtentChanged =
            !shadowFarCacheValid ||
                !shadowFarLastHalfExtent.isFinite() ||
                farHalfExtent != shadowFarLastHalfExtent
        val farOriginChanged =
            !shadowFarCacheValid ||
                hasGlesSunShadowSnappedOriginChanged(
                    prevSnapX = shadowFarLastSnapX,
                    prevSnapY = shadowFarLastSnapY,
                    prevSnapZ = shadowFarLastSnapZ,
                    curSnapX = farSnapX,
                    curSnapY = farSnapY,
                    curSnapZ = farSnapZ,
                    zEpsilon = farTexelWorld,
                )
        shouldRedrawGlesSunShadowMap(
            hasValidCachedShadow = shadowFarCacheValid && hasValidTarget,
            targetReallocated = targetNeedsRealloc,
            framesSinceLastRedraw = elapsedFarFrames,
            structuralVersionChanged = structuralChanged,
            terrainVisibilityChanged = terrainVisChanged,
            shadowSizeChanged = sizeChanged,
            lightDirChanged = lightDirChanged,
            snappedOriginChanged = farOriginChanged,
            hasDynamicSceneMotion = hasDynamicSceneMotion,
            deviceTier = deviceTier,
            sunCascadeReduction = sunCascadeReduction,
            halfExtentChanged = farHalfExtentChanged,
        )
    } else {
        false
    }

    return GlesSunShadowEligibility(
        eligible = mustRedrawNear || mustRedrawFar,
        cascadeCount = cascadeCount,
        missingTarget = missingTarget,
    )
}

/**
 * Renders a single-map directional Sun/Moon depth shadow map on OpenGL ES 3.0 when
 * [sunShadowsEnabled] is active, battery saver is off, and the adaptive governor / GPU load
 * state has not shed sun shadows.
 */
internal fun GlesEnvironmentPasses.renderSunShadowMapImpl(
    depthProgram: GlesProgram?,
    riggedDepthProgram: GlesProgram?,
    maskedDepthProgram: GlesProgram? = null,
    maskedRiggedDepthProgram: GlesProgram? = null,
    depthInstancedProgram: GlesProgram? = null,
    maskedDepthInstancedProgram: GlesProgram? = null,
    whiteTextureId: Int = 0,
    elapsedSeconds: Float = 0f,
    nowNanos: Long = 0L,
    uniformBuffers: GlesUniformBuffers,
    uboReady: Boolean,
    opaqueItems: List<GlesDrawItem<GlesMeshBuffer>>,
    lighting: Lighting,
    focusPos: Vec3,
    viewportWidth: Int,
    viewportHeight: Int,
    shadowDetail: Int,
    shadowResolutionScale: Float,
    batterySaverEnabled: Boolean,
    renderTerrain: Boolean,
    sunCascadeReduction: Int = 0,
    gpuOverloaded: Boolean = false,
    thermalThrottling: Boolean = false,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    structuralVersion: Long = 0L,
    hasDynamicSceneMotion: Boolean = false,
    counters: GlesFrameCounters? = null,
    cameraPosX: Float = Float.NaN,
    cameraPosY: Float = Float.NaN,
    cameraPosZ: Float = Float.NaN,
    textureAnimFrameIndex: Long = 0L,
    textureAnimStepDivisor: Int = SharedTextureAnimPolicy.FULL_STEP_DIVISOR,
    maxTextureAnimDistanceMeters: Float = Float.POSITIVE_INFINITY,
    allowRedraw: Boolean = true,
) {
    shadowActiveThisFrame = false
    shadowRedrawnThisFrame = false
    if (!shouldRenderGlesSunShadowMap(
            isEs3 = isEs3,
            shadowDetail = shadowDetail,
            batterySaverEnabled = batterySaverEnabled,
            sunCascadeReduction = sunCascadeReduction,
            gpuOverloaded = gpuOverloaded,
            thermalThrottling = thermalThrottling,
            deviceTier = deviceTier,
        )
    ) {
        destroyShadowResources()
        return
    }
    if (depthProgram == null) {
        invalidateShadowCache()
        return
    }

    val lx = lighting.lightDir[0]
    val ly = lighting.lightDir[1]
    val lz = lighting.lightDir[2]
    val len = sqrt(lx * lx + ly * ly + lz * lz)
    if (len < 1e-4f || lz / len <= 0.03f) {
        invalidateShadowCache()
        return
    }
    val dirX = lx / len
    val dirY = ly / len
    val dirZ = lz / len

    if (!allowRedraw) {
        if (shadowCacheValid && shadowFbo != 0 && shadowDepthTex != 0) {
            shadowFramesSinceLastRedraw++
            if (shadowCascadeCount >= 2) {
                shadowFarFramesSinceLastRedraw++
            }
            shadowActiveThisFrame = true
        }
        return
    }

    val prevFbo = shadowFbo
    val prevTex = shadowDepthTex
    val prevSize = shadowSize
    val prevAtlasWidth = shadowAtlasWidth
    val prevCascadeCount = shadowCascadeCount
    val layout = resolveGlesSunShadowAtlasLayout(
        viewportWidth = viewportWidth,
        viewportHeight = viewportHeight,
        shadowDetail = shadowDetail,
        shadowResolutionScale = shadowResolutionScale,
        maxTextureSize = textures.maxTextureSize,
        gpuOverloaded = gpuOverloaded,
        batterySaverEnabled = batterySaverEnabled,
        deviceTier = deviceTier,
        sunCascadeReduction = sunCascadeReduction,
        thermalThrottling = thermalThrottling,
    )
    if (!ensureShadowTarget(
            viewportWidth = viewportWidth,
            viewportHeight = viewportHeight,
            shadowDetail = shadowDetail,
            resolutionScale = shadowResolutionScale,
            gpuOverloaded = gpuOverloaded,
            batterySaverEnabled = batterySaverEnabled,
            deviceTier = deviceTier,
            sunCascadeReduction = sunCascadeReduction,
            thermalThrottling = thermalThrottling,
        )
    ) {
        invalidateShadowCache()
        return
    }
    val targetReallocated =
        shadowFbo != prevFbo ||
            shadowDepthTex != prevTex ||
            shadowSize != prevSize ||
            shadowAtlasWidth != prevAtlasWidth ||
            shadowCascadeCount != prevCascadeCount

    val baseShadowPolicy = resolveGlesSunShadowCasterPolicy(
        deviceTier = deviceTier,
        sunCascadeReduction = sunCascadeReduction,
    )
    val cascadeCount = shadowCascadeCount.coerceIn(1, GLES_SUN_SHADOW_MAX_CASCADES)
    val nearHalfExtent = layout.nearHalfExtent
    val nearLightDist = resolveGlesSunShadowLightDist(nearHalfExtent)
    val nearFarPlane = resolveGlesSunShadowFarPlane(nearLightDist)
    buildGlesSunShadowLightView(
        focusX = focusPos.x,
        focusY = focusPos.y,
        focusZ = focusPos.z,
        dirX = dirX,
        dirY = dirY,
        dirZ = dirZ,
        shadowSize = shadowSize,
        outLightView = shadowLightViewScratch,
        halfExtent = nearHalfExtent,
        lightDist = nearLightDist,
    )
    val snapX = shadowLightViewScratch[12]
    val snapY = shadowLightViewScratch[13]
    val snapZ = shadowLightViewScratch[14]
    val nearTexelWorld = (nearHalfExtent * 2f) / shadowSize.coerceAtLeast(1)
    val elapsedNearFrames = shadowFramesSinceLastRedraw + 1
    val nearHalfExtentChanged =
        !shadowCacheValid ||
            !shadowLastHalfExtent.isFinite() ||
            nearHalfExtent != shadowLastHalfExtent
    val lightDirChanged =
        !shadowCacheValid ||
            hasGlesSunShadowLightDirChanged(
                prevDirX = shadowLastLightDirX,
                prevDirY = shadowLastLightDirY,
                prevDirZ = shadowLastLightDirZ,
                curDirX = dirX,
                curDirY = dirY,
                curDirZ = dirZ,
            )
    val nearOriginChanged =
        !shadowCacheValid ||
            hasGlesSunShadowSnappedOriginChanged(
                prevSnapX = shadowLastSnapX,
                prevSnapY = shadowLastSnapY,
                prevSnapZ = shadowLastSnapZ,
                curSnapX = snapX,
                curSnapY = snapY,
                curSnapZ = snapZ,
                zEpsilon = nearTexelWorld,
            )
    val hasValidTarget = shadowFbo != 0 && shadowDepthTex != 0
    val structuralChanged = structuralVersion != shadowLastStructuralVersion
    val terrainVisChanged = renderTerrain != shadowLastRenderTerrain
    val sizeChanged = shadowSize != shadowLastSize
    val mustRedrawNear = shouldRedrawGlesSunShadowMap(
        hasValidCachedShadow = shadowCacheValid && hasValidTarget,
        targetReallocated = targetReallocated,
        framesSinceLastRedraw = elapsedNearFrames,
        structuralVersionChanged = structuralChanged,
        terrainVisibilityChanged = terrainVisChanged,
        shadowSizeChanged = sizeChanged,
        lightDirChanged = lightDirChanged,
        snappedOriginChanged = nearOriginChanged,
        hasDynamicSceneMotion = hasDynamicSceneMotion,
        deviceTier = deviceTier,
        sunCascadeReduction = sunCascadeReduction,
        halfExtentChanged = nearHalfExtentChanged,
    )

    val farHalfExtent = layout.farHalfExtent
    val farLightDist = if (cascadeCount >= 2) resolveGlesSunShadowLightDist(farHalfExtent) else 0f
    val farFarPlane = if (cascadeCount >= 2) resolveGlesSunShadowFarPlane(farLightDist) else 0f
    var farSnapX = Float.NaN
    var farSnapY = Float.NaN
    var farSnapZ = Float.NaN
    val elapsedFarFrames = shadowFarFramesSinceLastRedraw + 1
    val mustRedrawFar = if (cascadeCount >= 2) {
        buildGlesSunShadowLightView(
            focusX = focusPos.x,
            focusY = focusPos.y,
            focusZ = focusPos.z,
            dirX = dirX,
            dirY = dirY,
            dirZ = dirZ,
            shadowSize = shadowSize,
            outLightView = shadowLightViewScratchFar,
            halfExtent = farHalfExtent,
            lightDist = farLightDist,
        )
        farSnapX = shadowLightViewScratchFar[12]
        farSnapY = shadowLightViewScratchFar[13]
        farSnapZ = shadowLightViewScratchFar[14]
        val farTexelWorld = (farHalfExtent * 2f) / shadowSize.coerceAtLeast(1)
        val farHalfExtentChanged =
            !shadowFarCacheValid ||
                !shadowFarLastHalfExtent.isFinite() ||
                farHalfExtent != shadowFarLastHalfExtent
        val farOriginChanged =
            !shadowFarCacheValid ||
                hasGlesSunShadowSnappedOriginChanged(
                    prevSnapX = shadowFarLastSnapX,
                    prevSnapY = shadowFarLastSnapY,
                    prevSnapZ = shadowFarLastSnapZ,
                    curSnapX = farSnapX,
                    curSnapY = farSnapY,
                    curSnapZ = farSnapZ,
                    zEpsilon = farTexelWorld,
                )
        shouldRedrawGlesSunShadowMap(
            hasValidCachedShadow = shadowFarCacheValid && hasValidTarget,
            targetReallocated = targetReallocated,
            framesSinceLastRedraw = elapsedFarFrames,
            structuralVersionChanged = structuralChanged,
            terrainVisibilityChanged = terrainVisChanged,
            shadowSizeChanged = sizeChanged,
            lightDirChanged = lightDirChanged,
            snappedOriginChanged = farOriginChanged,
            hasDynamicSceneMotion = hasDynamicSceneMotion,
            deviceTier = deviceTier,
            sunCascadeReduction = sunCascadeReduction,
            halfExtentChanged = farHalfExtentChanged,
        )
    } else {
        false
    }

    if (!mustRedrawNear && !mustRedrawFar) {
        shadowFramesSinceLastRedraw = elapsedNearFrames
        if (cascadeCount >= 2) {
            shadowFarFramesSinceLastRedraw = elapsedFarFrames
        }
        shadowActiveThisFrame = true
        return
    }

    try {
        shadowPassGlOps.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, shadowFbo)
        shadowPassGlOps.glColorMask(false, false, false, false)
        shadowPassGlOps.glEnable(GLES20.GL_DEPTH_TEST)
        shadowPassGlOps.glDepthMask(true)
        shadowPassGlOps.glDepthFunc(GLES20.GL_LESS)
        shadowPassGlOps.glEnable(GLES20.GL_POLYGON_OFFSET_FILL)
        shadowPassGlOps.glPolygonOffset(2.0f, 4.0f)
        shadowPassGlOps.glEnable(GLES20.GL_SCISSOR_TEST)

        sunShadowDrawState.beginPass()
        var activeProg: GlesProgram? = null
        var cullEnabled = true
        shadowPassGlOps.glEnable(GLES20.GL_CULL_FACE)
        shadowPassGlOps.glCullFace(GLES20.GL_BACK)

        fun renderCascadeTile(
            cascadeIndex: Int,
            lightViewScratch: FloatArray,
            lightViewOut: FloatArray,
            lightProjOut: FloatArray,
            lightViewProjOut: FloatArray,
            halfExtent: Float,
            farPlane: Float,
        ) {
            lightViewScratch.copyInto(lightViewOut, destinationOffset = 0, startIndex = 0, endIndex = 16)
            Matrix.orthoM(
                lightProjOut,
                0,
                -halfExtent,
                halfExtent,
                -halfExtent,
                halfExtent,
                GLES_SUN_SHADOW_NEAR,
                farPlane,
            )
            Matrix.multiplyMM(lightViewProjOut, 0, lightProjOut, 0, lightViewOut, 0)

            val tile = resolveGlesSunShadowTileRect(layout, cascadeIndex)
            shadowPassGlOps.glViewport(tile.x, tile.y, tile.width, tile.height)
            shadowPassGlOps.glScissor(tile.x, tile.y, tile.width, tile.height)
            shadowPassGlOps.glClearBufferfv(GLES30.GL_DEPTH, 0, shadowDepthClear, 0)

            if (renderTerrain && isTerrainReady) {
                if (activeProg !== depthProgram) {
                    depthProgram.use()
                    activeProg = depthProgram
                }
                if (cullEnabled) {
                    shadowPassGlOps.glDisable(GLES20.GL_CULL_FACE)
                    cullEnabled = false
                }
                GLES20.glUniformMatrix4fv(depthProgram.uniform("uLightViewProj"), 1, false, lightViewProjOut, 0)
                val terrainModelLoc =
                    if (depthProgram.uModelLoc >= 0) depthProgram.uModelLoc else depthProgram.uniform("uModel")
                if (terrainModelLoc >= 0) {
                    GLES20.glUniformMatrix4fv(terrainModelLoc, 1, false, terrainIdentity, 0)
                }
                terrainChunkUpdater.forEachChunk { chunk ->
                    if (isTerrainChunkInGlesSunShadowVolume(
                            boundsCenter = chunk.boundsCenter,
                            boundsHalfExtents = chunk.boundsHalfExtents,
                            lightView = lightViewOut,
                            halfExtent = halfExtent,
                            near = GLES_SUN_SHADOW_NEAR,
                            far = farPlane,
                        )
                    ) {
                        GlesGeometryBuilder.drawMesh(depthProgram, chunk)
                        counters?.recordIndexedTriangles(chunk.indexCount)
                    }
                }
            }

            val cascadePolicy = baseShadowPolicy.copy(halfExtent = halfExtent)
            val _ = collectGlesSunShadowCasters(
                opaqueItems = opaqueItems,
                lightView = lightViewOut,
                policy = cascadePolicy,
                outCasters = shadowCastersScratch,
                near = GLES_SUN_SHADOW_NEAR,
                far = farPlane,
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
                lightViewProj = lightViewProjOut,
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
                glOps = shadowPassGlOps,
            )
            // renderGlesShadowDepthCasters may change active program and exits with cull face enabled.
            activeProg = null
            cullEnabled = true
        }

        if (mustRedrawNear) {
            renderCascadeTile(
                cascadeIndex = 0,
                lightViewScratch = shadowLightViewScratch,
                lightViewOut = shadowLightView,
                lightProjOut = shadowLightProj,
                lightViewProjOut = shadowLightViewProj,
                halfExtent = nearHalfExtent,
                farPlane = nearFarPlane,
            )
            shadowCacheValid = true
            shadowLastSnapX = snapX
            shadowLastSnapY = snapY
            shadowLastSnapZ = snapZ
            shadowLastHalfExtent = nearHalfExtent
            shadowNearHalfExtent = nearHalfExtent
            shadowFramesSinceLastRedraw = 0
        } else {
            shadowFramesSinceLastRedraw = elapsedNearFrames
        }

        if (cascadeCount >= 2 && mustRedrawFar) {
            renderCascadeTile(
                cascadeIndex = 1,
                lightViewScratch = shadowLightViewScratchFar,
                lightViewOut = shadowLightViewFar,
                lightProjOut = shadowLightProjFar,
                lightViewProjOut = shadowLightViewProjFar,
                halfExtent = farHalfExtent,
                farPlane = farFarPlane,
            )
            shadowFarCacheValid = true
            shadowFarLastSnapX = farSnapX
            shadowFarLastSnapY = farSnapY
            shadowFarLastSnapZ = farSnapZ
            shadowFarLastHalfExtent = farHalfExtent
            shadowFarHalfExtent = farHalfExtent
            shadowFarFramesSinceLastRedraw = 0
        } else if (cascadeCount >= 2) {
            shadowFarFramesSinceLastRedraw = elapsedFarFrames
        } else {
            shadowFarCacheValid = false
            shadowFarHalfExtent = 0f
            shadowFarFramesSinceLastRedraw = 0
        }
    } finally {
        shadowPassGlOps.glDisable(GLES20.GL_SCISSOR_TEST)
        shadowPassGlOps.glDisable(GLES20.GL_POLYGON_OFFSET_FILL)
        shadowPassGlOps.glColorMask(true, true, true, true)
        shadowPassGlOps.glEnable(GLES20.GL_CULL_FACE)
        shadowPassGlOps.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
    }

    shadowLastLightDirX = dirX
    shadowLastLightDirY = dirY
    shadowLastLightDirZ = dirZ
    shadowLastStructuralVersion = structuralVersion
    shadowLastSize = shadowSize
    shadowLastRenderTerrain = renderTerrain
    shadowActiveThisFrame = true
    shadowRedrawnThisFrame = true
}

internal fun GlesEnvironmentPasses.evaluateProjectorShadowRedrawEligibilityImpl(
    depthProgram: GlesProgram?,
    primaryProjector: SpotProjector?,
    secondaryProjector: SpotProjector? = null,
    shadowDetail: Int,
    shadowResolutionScale: Float = 1f,
    batterySaverEnabled: Boolean,
    renderTerrain: Boolean,
    allowSpotShadows: Boolean = true,
    sunCascadeReduction: Int = 0,
    gpuOverloaded: Boolean = false,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    structuralVersion: Long = 0L,
    hasDynamicSceneMotion: Boolean = false,
): GlesProjectorShadowEligibility = projectorShadowPass.evaluateRedrawEligibility(
    depthProgram = depthProgram,
    primaryProjector = primaryProjector,
    secondaryProjector = secondaryProjector,
    shadowDetail = shadowDetail,
    shadowResolutionScale = shadowResolutionScale,
    batterySaverEnabled = batterySaverEnabled,
    renderTerrain = renderTerrain,
    allowSpotShadows = allowSpotShadows,
    sunCascadeReduction = sunCascadeReduction,
    gpuOverloaded = gpuOverloaded,
    deviceTier = deviceTier,
    structuralVersion = structuralVersion,
    hasDynamicSceneMotion = hasDynamicSceneMotion,
)

internal fun GlesEnvironmentPasses.renderProjectorShadowMapImpl(
    depthProgram: GlesProgram?,
    riggedDepthProgram: GlesProgram?,
    maskedDepthProgram: GlesProgram? = null,
    maskedRiggedDepthProgram: GlesProgram? = null,
    depthInstancedProgram: GlesProgram? = null,
    maskedDepthInstancedProgram: GlesProgram? = null,
    whiteTextureId: Int = 0,
    elapsedSeconds: Float = 0f,
    nowNanos: Long = 0L,
    uniformBuffers: GlesUniformBuffers,
    uboReady: Boolean,
    opaqueItems: List<GlesDrawItem<GlesMeshBuffer>>,
    primaryProjector: SpotProjector?,
    secondaryProjector: SpotProjector? = null,
    shadowDetail: Int,
    shadowResolutionScale: Float = 1f,
    batterySaverEnabled: Boolean,
    renderTerrain: Boolean,
    allowSpotShadows: Boolean = true,
    sunCascadeReduction: Int = 0,
    gpuOverloaded: Boolean = false,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    structuralVersion: Long = 0L,
    hasDynamicSceneMotion: Boolean = false,
    counters: GlesFrameCounters? = null,
    cameraPosX: Float = Float.NaN,
    cameraPosY: Float = Float.NaN,
    cameraPosZ: Float = Float.NaN,
    textureAnimFrameIndex: Long = 0L,
    textureAnimStepDivisor: Int = SharedTextureAnimPolicy.FULL_STEP_DIVISOR,
    maxTextureAnimDistanceMeters: Float = Float.POSITIVE_INFINITY,
    allowRedraw: Boolean = true,
) {
    projectorShadowPass.render(
        depthProgram = depthProgram,
        riggedDepthProgram = riggedDepthProgram,
        maskedDepthProgram = maskedDepthProgram,
        maskedRiggedDepthProgram = maskedRiggedDepthProgram,
        depthInstancedProgram = depthInstancedProgram,
        maskedDepthInstancedProgram = maskedDepthInstancedProgram,
        whiteTextureId = whiteTextureId,
        elapsedSeconds = elapsedSeconds,
        nowNanos = nowNanos,
        uniformBuffers = uniformBuffers,
        uboReady = uboReady,
        opaqueItems = opaqueItems,
        primaryProjector = primaryProjector,
        secondaryProjector = secondaryProjector,
        shadowDetail = shadowDetail,
        shadowResolutionScale = shadowResolutionScale,
        batterySaverEnabled = batterySaverEnabled,
        renderTerrain = renderTerrain,
        isTerrainReady = isTerrainReady,
        terrainIdentity = terrainIdentity,
        terrainChunkUpdater = terrainChunkUpdater,
        shadowDepthClear = shadowDepthClear,
        sunShadowDrawState = sunShadowDrawState,
        shadowUvScratch = shadowUvScratch,
        shadowCastersScratch = shadowCastersScratch,
        shadowBatchScratch = shadowBatchScratch,
        allowSpotShadows = allowSpotShadows,
        sunCascadeReduction = sunCascadeReduction,
        gpuOverloaded = gpuOverloaded,
        deviceTier = deviceTier,
        structuralVersion = structuralVersion,
        hasDynamicSceneMotion = hasDynamicSceneMotion,
        counters = counters,
        cameraPosX = cameraPosX,
        cameraPosY = cameraPosY,
        cameraPosZ = cameraPosZ,
        textureAnimFrameIndex = textureAnimFrameIndex,
        textureAnimStepDivisor = textureAnimStepDivisor,
        maxTextureAnimDistanceMeters = maxTextureAnimDistanceMeters,
        allowRedraw = allowRedraw,
    )
}

internal fun GlesEnvironmentPasses.ensureShadowTarget(
    viewportWidth: Int,
    viewportHeight: Int,
    shadowDetail: Int,
    resolutionScale: Float,
    gpuOverloaded: Boolean,
    batterySaverEnabled: Boolean,
    deviceTier: DeviceTier,
    sunCascadeReduction: Int = 0,
    thermalThrottling: Boolean = false,
): Boolean {
    if (!isEs3) return false
    val layout = resolveGlesSunShadowAtlasLayout(
        viewportWidth = viewportWidth,
        viewportHeight = viewportHeight,
        shadowDetail = shadowDetail,
        shadowResolutionScale = resolutionScale,
        maxTextureSize = textures.maxTextureSize,
        gpuOverloaded = gpuOverloaded,
        batterySaverEnabled = batterySaverEnabled,
        deviceTier = deviceTier,
        sunCascadeReduction = sunCascadeReduction,
        thermalThrottling = thermalThrottling,
    )
    if (shadowFbo != 0 &&
        shadowDepthTex != 0 &&
        shadowSize == layout.tileSize &&
        shadowAtlasWidth == layout.atlasWidth &&
        shadowCascadeCount == layout.cascadeCount
    ) {
        return true
    }
    destroyShadowResources()

    val target = createGlesShadowDepthTarget(
        targetWidth = layout.atlasWidth,
        targetHeight = layout.atlasHeight,
        enableHardwarePcf = true,
    ) ?: return false
    shadowFbo = target.fbo
    shadowDepthTex = target.depthTex
    shadowSize = layout.tileSize
    shadowAtlasWidth = layout.atlasWidth
    shadowCascadeCount = layout.cascadeCount
    shadowNearHalfExtent = layout.nearHalfExtent
    shadowFarHalfExtent = layout.farHalfExtent
    shadowDepthBytesPerPixel = target.depthBytesPerPixel
    return true
}

internal fun GlesEnvironmentPasses.invalidateShadowCache() {
    shadowCacheValid = false
    shadowFarCacheValid = false
    shadowLastSnapX = Float.NaN
    shadowLastSnapY = Float.NaN
    shadowLastSnapZ = Float.NaN
    shadowFarLastSnapX = Float.NaN
    shadowFarLastSnapY = Float.NaN
    shadowFarLastSnapZ = Float.NaN
    shadowLastLightDirX = Float.NaN
    shadowLastLightDirY = Float.NaN
    shadowLastLightDirZ = Float.NaN
    shadowLastStructuralVersion = Long.MIN_VALUE
    shadowLastSize = 0
    shadowLastHalfExtent = Float.NaN
    shadowFarLastHalfExtent = Float.NaN
    shadowLastRenderTerrain = false
    shadowFramesSinceLastRedraw = 0
    shadowFarFramesSinceLastRedraw = 0
    shadowRedrawnThisFrame = false
}

internal fun GlesEnvironmentPasses.destroyShadowResources() {
    if (shadowFbo != 0) {
        GLES20.glDeleteFramebuffers(1, intArrayOf(shadowFbo), 0)
        shadowFbo = 0
    }
    if (shadowDepthTex != 0) {
        GLES20.glDeleteTextures(1, intArrayOf(shadowDepthTex), 0)
        shadowDepthTex = 0
    }
    shadowSize = 0
    shadowAtlasWidth = 0
    shadowCascadeCount = 0
    shadowDepthBytesPerPixel = 0
    shadowActiveThisFrame = false
    invalidateShadowCache()
}

/**
 * Uploads all OpenGL ES 3.0 cascaded sun shadow uniforms and binds [shadowMapTexId] (which must be
 * either the active depth-compare shadow atlas or the 1x1 depth-compare dummy texture) to
 * [textureUnit].
 */
internal fun uploadGlesSunShadowUniforms(
    program: GlesProgram,
    textureUnit: Int,
    shadowActive: Boolean,
    shadowMapTexId: Int,
    nearLightViewProj: FloatArray,
    farLightViewProj: FloatArray,
    atlasWidth: Int,
    tileSize: Int,
    cascadeCount: Int,
    nearTexelWorld: Float,
    farTexelWorld: Float,
    activateTextureUnit: (Int) -> Unit = { unit -> GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + unit) },
) {
    val shLoc = program.uniform("uShadowMap")
    if (shLoc >= 0) {
        activateTextureUnit(textureUnit)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, shadowMapTexId)
        GLES20.glUniform1i(shLoc, textureUnit)
    }
    val lvpLoc = program.uniform("uLightViewProj")
    if (lvpLoc >= 0) {
        GLES20.glUniformMatrix4fv(lvpLoc, 1, false, nearLightViewProj, 0)
    }
    val lvpFarLoc = program.uniform("uLightViewProjFar")
    if (lvpFarLoc >= 0) {
        GLES20.glUniformMatrix4fv(
            lvpFarLoc,
            1,
            false,
            if (cascadeCount >= 2) farLightViewProj else nearLightViewProj,
            0,
        )
    }
    val safeHeight = tileSize.coerceAtLeast(1)
    val safeWidth = atlasWidth.coerceAtLeast(safeHeight)
    val invW = if (tileSize > 0) 1f / safeWidth.toFloat() else 0.001f
    val invH = if (tileSize > 0) 1f / safeHeight.toFloat() else 0.001f
    val spLoc = program.uniform("uShadowParams")
    if (spLoc >= 0) {
        GLES20.glUniform4f(
            spLoc,
            if (shadowActive) 1f else 0f,
            invW,
            invH,
            GLES_SUN_SHADOW_STRENGTH,
        )
    }
    val boundsLoc = program.uniform("uShadowCascadeBounds")
    if (boundsLoc >= 0) {
        if (cascadeCount >= 2) {
            GLES20.glUniform4f(boundsLoc, 0f, 0.5f, 0.5f, 1f)
        } else {
            GLES20.glUniform4f(boundsLoc, 0f, 1f, 0f, 0f)
        }
    }
    val biasLoc = program.uniform("uShadowBiasParams")
    if (biasLoc >= 0) {
        GLES20.glUniform4f(
            biasLoc,
            nearTexelWorld.coerceAtLeast(0f),
            if (cascadeCount >= 2) farTexelWorld.coerceAtLeast(0f) else 0f,
            cascadeCount.coerceIn(1, GLES_SUN_SHADOW_MAX_CASCADES).toFloat(),
            GLES_SUN_SHADOW_DEPTH_BIAS,
        )
    }
}

internal const val GLES_SUN_SHADOW_MAX_CASCADES: Int = 2
internal const val GLES_SUN_SHADOW_NEAR_HALF_EXTENT: Float = 16f
internal const val GLES_SUN_SHADOW_FAR_HALF_EXTENT: Float = 96f
internal const val GLES_SUN_SHADOW_DEPTH_BIAS: Float = 0.0015f
internal const val GLES_SUN_SHADOW_STRENGTH: Float = 0.68f
internal const val GLES_SUN_SHADOW_PCF_CLAMP_TEXELS: Float = 1.5f
internal const val GLES_SUN_SHADOW_HALF_EXTENT: Float = 48f
internal const val GLES_SUN_SHADOW_BALANCED_HALF_EXTENT: Float = 36f
internal const val GLES_SUN_SHADOW_CONSTRAINED_HALF_EXTENT: Float = 32f
internal const val GLES_SUN_SHADOW_CONSTRAINED_BALANCED_HALF_EXTENT: Float = 24f
internal const val GLES_SUN_SHADOW_MAX_CASTERS_FULL: Int = 256
internal const val GLES_SUN_SHADOW_MAX_CASTERS_BALANCED: Int = 128
internal const val GLES_SUN_SHADOW_MAX_CASTERS_CONSTRAINED: Int = 96
internal const val GLES_SUN_SHADOW_MAX_CASTERS_CONSTRAINED_BALANCED: Int = 64
internal const val GLES_SUN_SHADOW_LIGHT_DIST: Float = 96f
internal const val GLES_SUN_SHADOW_NEAR: Float = 2f
internal const val GLES_SUN_SHADOW_FAR: Float = GLES_SUN_SHADOW_LIGHT_DIST * 2.5f

/**
 * Pure-Kotlin resolved 2D atlas dimensions and cascade half-extents for OpenGL ES 3.0 sun shadows.
 *
 * When [cascadeCount] is `2`, cascade 0 (near, [nearHalfExtent] = 16m) occupies the left half
 * `[0, 0, tileSize, tileSize]` and cascade 1 (far, [farHalfExtent] = 96m) occupies the right half
 * `[tileSize, 0, tileSize, tileSize]` of a `2 * tileSize` by `tileSize` depth texture.
 * When [cascadeCount] is `1` (`CONSTRAINED` tier), a single square `tileSize` by `tileSize` map is
 * allocated.
 */
internal data class GlesSunShadowAtlasLayout(
    val cascadeCount: Int,
    val tileSize: Int,
    val atlasWidth: Int,
    val atlasHeight: Int,
    val nearHalfExtent: Float,
    val farHalfExtent: Float,
) {
    val nearTexelWorld: Float
        get() = (nearHalfExtent * 2f) / tileSize.coerceAtLeast(1)

    val farTexelWorld: Float
        get() = if (cascadeCount >= 2) (farHalfExtent * 2f) / tileSize.coerceAtLeast(1) else 0f

    val invAtlasWidth: Float
        get() = if (atlasWidth > 0) 1f / atlasWidth.toFloat() else 0.001f

    val invAtlasHeight: Float
        get() = if (atlasHeight > 0) 1f / atlasHeight.toFloat() else 0.001f
}

/**
 * Pure-Kotlin pixel viewport/scissor rectangle and interior UV clamp bounds for one cascade tile
 * inside a [GlesSunShadowAtlasLayout].
 */
internal data class GlesSunShadowTileRect(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
    val minU: Float,
    val maxU: Float,
    val clampedMinU: Float,
    val clampedMaxU: Float,
    val clampedMinV: Float,
    val clampedMaxV: Float,
)

/**
 * Pure-Kotlin cascade count resolver for OpenGL ES 3.0 sun shadows, respecting
 * [RenderTierPolicy.maxSunShadowCascades] (`1` on `CONSTRAINED`, capped at `2` on `STANDARD` and
 * `HIGH_END`) and governor [sunCascadeReduction].
 */
internal fun resolveGlesSunShadowCascadeCount(
    deviceTier: DeviceTier,
    sunCascadeReduction: Int = 0,
): Int {
    val tierMax = RenderTierPolicy.forTier(deviceTier).maxSunShadowCascades
    if (tierMax <= 0 || sunCascadeReduction >= 2) return 0
    return tierMax.coerceIn(1, GLES_SUN_SHADOW_MAX_CASCADES)
}

/**
 * Pure-Kotlin light camera distance along the sun direction for a cascade with [halfExtent].
 */
internal fun resolveGlesSunShadowLightDist(halfExtent: Float): Float = maxOf(GLES_SUN_SHADOW_LIGHT_DIST, halfExtent * 1.5f)

/**
 * Pure-Kotlin orthographic far plane for a cascade with [lightDist].
 */
internal fun resolveGlesSunShadowFarPlane(lightDist: Float): Float = lightDist * 2.5f

/**
 * Pure-Kotlin 2D shadow atlas layout resolver. Clamps `cascadeCount * tileSize` against
 * [maxTextureSize] (`GL_MAX_TEXTURE_SIZE`) while respecting
 * [FilamentRenderPolicy.resolveShadowMapMaxSize] via [resolveGlesSunShadowMapSize].
 */
internal fun resolveGlesSunShadowAtlasLayout(
    viewportWidth: Int,
    viewportHeight: Int,
    shadowDetail: Int,
    shadowResolutionScale: Float,
    maxTextureSize: Int = GlesTextureCache.DEFAULT_MAX_TEXTURE_SIZE,
    gpuOverloaded: Boolean = false,
    batterySaverEnabled: Boolean = false,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    sunCascadeReduction: Int = 0,
    thermalThrottling: Boolean = false,
): GlesSunShadowAtlasLayout {
    val cascadeCount = resolveGlesSunShadowCascadeCount(
        deviceTier = deviceTier,
        sunCascadeReduction = sunCascadeReduction,
    ).coerceAtLeast(1)
    val requestedTileSize = resolveGlesSunShadowMapSize(
        viewportWidth = viewportWidth,
        viewportHeight = viewportHeight,
        shadowDetail = shadowDetail,
        shadowResolutionScale = shadowResolutionScale,
        gpuOverloaded = gpuOverloaded,
        batterySaverEnabled = batterySaverEnabled,
        deviceTier = deviceTier,
        sunCascadeReduction = sunCascadeReduction,
        thermalThrottling = thermalThrottling,
    )
    val safeMaxTextureSize = maxTextureSize.coerceAtLeast(256)
    val maxTileForAtlas = (safeMaxTextureSize / cascadeCount).coerceAtLeast(1)
    val tileSize = minOf(requestedTileSize, maxTileForAtlas)
    val atlasWidth = tileSize * cascadeCount
    val atlasHeight = tileSize
    val nearHalfExtent: Float
    val farHalfExtent: Float
    if (cascadeCount >= 2) {
        nearHalfExtent = GLES_SUN_SHADOW_NEAR_HALF_EXTENT
        farHalfExtent = GLES_SUN_SHADOW_FAR_HALF_EXTENT
    } else {
        nearHalfExtent = resolveGlesSunShadowCasterPolicy(
            deviceTier = deviceTier,
            sunCascadeReduction = sunCascadeReduction,
        ).halfExtent
        farHalfExtent = 0f
    }
    return GlesSunShadowAtlasLayout(
        cascadeCount = cascadeCount,
        tileSize = tileSize,
        atlasWidth = atlasWidth,
        atlasHeight = atlasHeight,
        nearHalfExtent = nearHalfExtent,
        farHalfExtent = farHalfExtent,
    )
}

/**
 * Pure-Kotlin viewport/scissor rectangle and interior PCF clamp bounds for [cascadeIndex] in
 * [layout]. Clamps UVs strictly inside `[minU + 1.5 * invWidth, maxU - 1.5 * invWidth]` so
 * hardware bilinear PCF taps never sample across the atlas seam.
 */
internal fun resolveGlesSunShadowTileRect(
    layout: GlesSunShadowAtlasLayout,
    cascadeIndex: Int,
): GlesSunShadowTileRect {
    val safeIndex = cascadeIndex.coerceIn(0, (layout.cascadeCount - 1).coerceAtLeast(0))
    val x = safeIndex * layout.tileSize
    val minU = if (layout.cascadeCount >= 2) safeIndex * 0.5f else 0f
    val maxU = if (layout.cascadeCount >= 2) minU + 0.5f else 1f
    val padU = GLES_SUN_SHADOW_PCF_CLAMP_TEXELS * layout.invAtlasWidth
    val padV = GLES_SUN_SHADOW_PCF_CLAMP_TEXELS * layout.invAtlasHeight
    return GlesSunShadowTileRect(
        x = x,
        y = 0,
        width = layout.tileSize,
        height = layout.tileSize,
        minU = minU,
        maxU = maxU,
        clampedMinU = minU + padU,
        clampedMaxU = maxU - padU,
        clampedMinV = padV,
        clampedMaxV = 1f - padV,
    )
}

/**
 * Resolved OpenGL ES 3.0 directional sun shadow-map bounds, tiny-prop rejection thresholds, and
 * nearest-first caster draw cap for a given [DeviceTier] and governor [sunCascadeReduction].
 */
internal data class GlesSunShadowCasterPolicy(
    val halfExtent: Float,
    val tinyObjectRadiusMeters: Float,
    val tinyObjectMaxDistanceMeters: Float,
    val maxCasters: Int,
)

/**
 * Pure-Kotlin helper resolving OpenGL ES 3.0 sun shadow half-extent, tiny-object cutoffs, and
 * maximum caster draw count from [deviceTier] and [sunCascadeReduction].
 */
internal fun resolveGlesSunShadowCasterPolicy(
    deviceTier: DeviceTier,
    sunCascadeReduction: Int = 0,
): GlesSunShadowCasterPolicy = when {
    deviceTier == DeviceTier.CONSTRAINED && sunCascadeReduction >= 1 -> GlesSunShadowCasterPolicy(
        halfExtent = GLES_SUN_SHADOW_CONSTRAINED_BALANCED_HALF_EXTENT,
        tinyObjectRadiusMeters = WorldRenderOptimization.SHADOW_CONSERVE_TINY_OBJECT_RADIUS,
        tinyObjectMaxDistanceMeters = WorldRenderOptimization.SHADOW_CONSERVE_TINY_OBJECT_MAX_DISTANCE,
        maxCasters = GLES_SUN_SHADOW_MAX_CASTERS_CONSTRAINED_BALANCED,
    )

    deviceTier == DeviceTier.CONSTRAINED -> GlesSunShadowCasterPolicy(
        halfExtent = GLES_SUN_SHADOW_CONSTRAINED_HALF_EXTENT,
        tinyObjectRadiusMeters = WorldRenderOptimization.SHADOW_CONSTRAINED_TINY_OBJECT_RADIUS,
        tinyObjectMaxDistanceMeters = WorldRenderOptimization.SHADOW_CONSTRAINED_TINY_OBJECT_MAX_DISTANCE,
        maxCasters = GLES_SUN_SHADOW_MAX_CASTERS_CONSTRAINED,
    )

    sunCascadeReduction >= 1 -> GlesSunShadowCasterPolicy(
        halfExtent = GLES_SUN_SHADOW_BALANCED_HALF_EXTENT,
        tinyObjectRadiusMeters = WorldRenderOptimization.SHADOW_BALANCED_TINY_OBJECT_RADIUS,
        tinyObjectMaxDistanceMeters = WorldRenderOptimization.SHADOW_BALANCED_TINY_OBJECT_MAX_DISTANCE,
        maxCasters = GLES_SUN_SHADOW_MAX_CASTERS_BALANCED,
    )

    else -> GlesSunShadowCasterPolicy(
        halfExtent = GLES_SUN_SHADOW_HALF_EXTENT,
        tinyObjectRadiusMeters = WorldRenderOptimization.SHADOW_TINY_OBJECT_RADIUS,
        tinyObjectMaxDistanceMeters = WorldRenderOptimization.SHADOW_TINY_OBJECT_MAX_DISTANCE,
        maxCasters = GLES_SUN_SHADOW_MAX_CASTERS_FULL,
    )
}

/**
 * Pure-Kotlin helper resolving the outer orthographic half-extent used to size the spherical
 * [app.linkpoint.viewer.world.shared.SunShadowCullingVolume] for [deviceTier] and governor
 * [sunCascadeReduction].
 *
 * When 2 cascades are active (`STANDARD` and `HIGH_END` tiers with `sunCascadeReduction < 2`),
 * the atlas renders the far cascade at [GLES_SUN_SHADOW_FAR_HALF_EXTENT] (`96m`), so the culling
 * volume must match the far cascade extent rather than the legacy single-cascade [policy] extent.
 * Single-cascade tiers (`CONSTRAINED`) continue using [policy.halfExtent].
 */
internal fun resolveGlesSunShadowCullingHalfExtent(
    deviceTier: DeviceTier,
    sunCascadeReduction: Int = 0,
    policy: GlesSunShadowCasterPolicy = resolveGlesSunShadowCasterPolicy(
        deviceTier = deviceTier,
        sunCascadeReduction = sunCascadeReduction,
    ),
): Float = if (resolveGlesSunShadowCascadeCount(
        deviceTier = deviceTier,
        sunCascadeReduction = sunCascadeReduction,
    ) >= 2
) {
    GLES_SUN_SHADOW_FAR_HALF_EXTENT
} else {
    policy.halfExtent
}

private val GLES_SHADOW_CASTER_DISTANCE_COMPARATOR = Comparator<GlesDrawItem<*>> { a, b ->
    val da = if (a.distSq.isFinite()) a.distSq else Float.POSITIVE_INFINITY
    val db = if (b.distSq.isFinite()) b.distSq else Float.POSITIVE_INFINITY
    da.compareTo(db)
}

/**
 * Pure-Kotlin eligibility test for a single opaque [GlesDrawItem] in the GLES 3.0 sun shadow pass.
 *
 * Rejects faces below [WorldRenderOptimization.SHADOW_MIN_OPAQUE_ALPHA], distant tiny static props
 * (preserving rigged casters and items with unknown/non-finite [GlesDrawItem.worldBoundingRadius]),
 * and items outside the tier-scaled shadow orthographic volume.
 */
internal fun <T> isDrawItemEligibleGlesSunShadowCaster(
    item: GlesDrawItem<T>,
    lightView: FloatArray,
    policy: GlesSunShadowCasterPolicy,
    near: Float = GLES_SUN_SHADOW_NEAR,
    far: Float = GLES_SUN_SHADOW_FAR,
): Boolean {
    if (item.colorA.isFinite() && item.colorA < WorldRenderOptimization.SHADOW_MIN_OPAQUE_ALPHA) {
        return false
    }
    val radius = item.worldBoundingRadius
    if (!item.isRigged && radius.isFinite() && radius >= 0f && radius < policy.tinyObjectRadiusMeters) {
        val maxTinyDistSq = policy.tinyObjectMaxDistanceMeters * policy.tinyObjectMaxDistanceMeters
        if (item.distSq.isFinite() && item.distSq > maxTinyDistSq) {
            return false
        }
    }
    return isDrawItemInGlesSunShadowVolume(
        item = item,
        lightView = lightView,
        halfExtent = policy.halfExtent,
        near = near,
        far = far,
    )
}

/**
 * Pure-Kotlin caster filter and nearest-first cap for the GLES 3.0 sun shadow pass.
 *
 * Populates [outCasters] with eligible items from [opaqueItems]. When eligible casters exceed
 * [GlesSunShadowCasterPolicy.maxCasters], sorts by [GlesDrawItem.distSq] ascending and retains
 * only the nearest items so shader-sorted opaque lists never drop nearby casters.
 */
internal fun <T> collectGlesSunShadowCasters(
    opaqueItems: List<GlesDrawItem<T>>,
    lightView: FloatArray,
    policy: GlesSunShadowCasterPolicy,
    outCasters: MutableList<GlesDrawItem<T>>,
    near: Float = GLES_SUN_SHADOW_NEAR,
    far: Float = GLES_SUN_SHADOW_FAR,
): Int {
    outCasters.clear()
    if (policy.maxCasters <= 0) return 0
    for (i in opaqueItems.indices) {
        val item = opaqueItems[i]
        if (!item.castShadows) continue
        if (isDrawItemEligibleGlesSunShadowCaster(item, lightView, policy, near = near, far = far)) {
            outCasters += item
        }
    }
    if (outCasters.size > policy.maxCasters) {
        outCasters.sortWith(GLES_SHADOW_CASTER_DISTANCE_COMPARATOR)
        while (outCasters.size > policy.maxCasters) {
            val _ = outCasters.removeAt(outCasters.lastIndex)
        }
    }
    return outCasters.size
}

/**
 * Conservative bounding-radius padding (meters) added to rigged avatars, rigged attachments,
 * and animesh so extended limbs or attachments near the shadow-box boundary are never clipped.
 */
internal const val GLES_RIGGED_SHADOW_RADIUS_PADDING_METERS: Float = 1.5f

/** Minimum normalized light-direction delta (`1 - dot`) that forces an immediate shadow redraw. */
internal const val GLES_SUN_SHADOW_LIGHT_DIR_EPSILON: Float = 0.0001f

/** Minimum snapped X/Y shadow origin delta (meters) that forces an immediate shadow redraw. */
internal const val GLES_SUN_SHADOW_ORIGIN_EPSILON_METERS: Float = 0.001f

/** Per-frame dynamic shadow redraw cadence on STANDARD / HIGH_END under FULL budget. */
internal const val GLES_SUN_SHADOW_FULL_CADENCE_FRAMES: Int = 1

/** Reduced dynamic shadow redraw cadence under BALANCED budget (`sunCascadeReduction == 1`). */
internal const val GLES_SUN_SHADOW_BALANCED_CADENCE_FRAMES: Int = 2

/** Reduced dynamic shadow redraw cadence on CONSTRAINED tier under FULL budget. */
internal const val GLES_SUN_SHADOW_CONSTRAINED_CADENCE_FRAMES: Int = 2

/** Reduced dynamic shadow redraw cadence on CONSTRAINED tier under BALANCED budget. */
internal const val GLES_SUN_SHADOW_CONSTRAINED_BALANCED_CADENCE_FRAMES: Int = 3

/** Maximum stationary frames before refreshing a cached GLES sun shadow map. */
internal const val GLES_SUN_SHADOW_MAX_STALE_FRAMES: Int = 30

/**
 * Pure-Kotlin column-major lookAt + texel-snapped light-view matrix builder for the directional
 * GLES sun shadow map. Writes directly into [outLightView] (length >= 16) with zero allocations
 * and no `android.opengl.Matrix` dependency so JVM unit tests run identically to device code.
 */
internal fun buildGlesSunShadowLightView(
    focusX: Float,
    focusY: Float,
    focusZ: Float,
    dirX: Float,
    dirY: Float,
    dirZ: Float,
    shadowSize: Int,
    outLightView: FloatArray,
    halfExtent: Float = GLES_SUN_SHADOW_HALF_EXTENT,
    lightDist: Float = GLES_SUN_SHADOW_LIGHT_DIST,
) {
    require(outLightView.size >= 16) {
        "outLightView must have length >= 16, got ${outLightView.size}"
    }
    val upX = 0f
    val upY = if (abs(dirZ) > 0.96f) 1f else 0f
    val upZ = if (abs(dirZ) > 0.96f) 0f else 1f

    // Forward axis f = normalize(center - eye) = (-dirX, -dirY, -dirZ)
    val fx = -dirX
    val fy = -dirY
    val fz = -dirZ

    // Right axis s = normalize(f x up)
    var sx = fy * upZ - fz * upY
    var sy = fz * upX - fx * upZ
    var sz = fx * upY - fy * upX
    val sLen = sqrt(sx * sx + sy * sy + sz * sz)
    if (sLen > 1e-6f) {
        sx /= sLen
        sy /= sLen
        sz /= sLen
    } else {
        sx = 1f
        sy = 0f
        sz = 0f
    }

    // True up axis u = s x f
    val ux = sy * fz - sz * fy
    val uy = sz * fx - sx * fz
    val uz = sx * fy - sy * fx

    val eyeX = focusX + dirX * lightDist
    val eyeY = focusY + dirY * lightDist
    val eyeZ = focusZ + dirZ * lightDist

    outLightView[0] = sx
    outLightView[1] = ux
    outLightView[2] = -fx
    outLightView[3] = 0f

    outLightView[4] = sy
    outLightView[5] = uy
    outLightView[6] = -fy
    outLightView[7] = 0f

    outLightView[8] = sz
    outLightView[9] = uz
    outLightView[10] = -fz
    outLightView[11] = 0f

    val rawTx = -(sx * eyeX + sy * eyeY + sz * eyeZ)
    val rawTy = -(ux * eyeX + uy * eyeY + uz * eyeZ)
    val rawTz = fx * eyeX + fy * eyeY + fz * eyeZ

    // Snap orthographic X/Y translation to shadow-map texel increments to suppress edge shimmering.
    val texelWorld = (halfExtent * 2f) / shadowSize.coerceAtLeast(1)
    outLightView[12] = floor((rawTx / texelWorld).toDouble()).toFloat() * texelWorld
    outLightView[13] = floor((rawTy / texelWorld).toDouble()).toFloat() * texelWorld
    outLightView[14] = rawTz
    outLightView[15] = 1f
}

/**
 * Pure-Kotlin bounding-sphere test against the snapped orthographic directional sun shadow volume
 * defined by [lightView], [halfExtent], [near], and [far].
 *
 * Returns `true` conservatively when bounds are non-finite or negative, and adds
 * [GLES_RIGGED_SHADOW_RADIUS_PADDING_METERS] for rigged casters so extended limbs/attachments
 * straddling the shadow boundary are never clipped.
 */
internal fun isSphereInGlesSunShadowVolume(
    lightView: FloatArray,
    centerX: Float,
    centerY: Float,
    centerZ: Float,
    radius: Float,
    isRigged: Boolean = false,
    halfExtent: Float = GLES_SUN_SHADOW_HALF_EXTENT,
    near: Float = GLES_SUN_SHADOW_NEAR,
    far: Float = GLES_SUN_SHADOW_FAR,
): Boolean {
    if (lightView.size < 16) return true
    if (!centerX.isFinite() || !centerY.isFinite() || !centerZ.isFinite() || !radius.isFinite() || radius < 0f) {
        return true
    }
    val effectiveRadius = radius + if (isRigged) GLES_RIGGED_SHADOW_RADIUS_PADDING_METERS else 0f
    val limitXY = halfExtent + effectiveRadius
    val vx = lightView[0] * centerX + lightView[4] * centerY + lightView[8] * centerZ + lightView[12]
    if (vx < -limitXY || vx > limitXY) return false
    val vy = lightView[1] * centerX + lightView[5] * centerY + lightView[9] * centerZ + lightView[13]
    if (vy < -limitXY || vy > limitXY) return false
    val vz = lightView[2] * centerX + lightView[6] * centerY + lightView[10] * centerZ + lightView[14]
    return vz >= -far - effectiveRadius && vz <= -near + effectiveRadius
}

/**
 * Pure-Kotlin wrapper testing a [GlesDrawItem]'s live world bounding sphere against [lightView].
 * Reads world translation directly from [GlesDrawItem.modelMatrix] (column-major indices 12..14)
 * so moving casters whose matrices are updated in place remain accurately culled without rebuilding
 * cached draw items, and returns `true` conservatively when `modelMatrix.size < 16`.
 */
internal fun <T> isDrawItemInGlesSunShadowVolume(
    item: GlesDrawItem<T>,
    lightView: FloatArray,
    halfExtent: Float = GLES_SUN_SHADOW_HALF_EXTENT,
    near: Float = GLES_SUN_SHADOW_NEAR,
    far: Float = GLES_SUN_SHADOW_FAR,
): Boolean {
    val modelMatrix = item.modelMatrix
    if (modelMatrix.size < 16) return true
    return isSphereInGlesSunShadowVolume(
        lightView = lightView,
        centerX = modelMatrix[12],
        centerY = modelMatrix[13],
        centerZ = modelMatrix[14],
        radius = item.worldBoundingRadius,
        isRigged = item.isRigged,
        halfExtent = halfExtent,
        near = near,
        far = far,
    )
}

/**
 * Vertical padding (meters) added to terrain chunk AABBs and bounding spheres so flat chunks at
 * grazing camera or sun angles never pop out prematurely.
 */
internal const val GLES_TERRAIN_CULL_VERTICAL_MARGIN_METERS = 0.5f

/**
 * Pure-Kotlin frustum and draw-distance visibility check for one world-space GLES terrain chunk.
 *
 * Returns `true` conservatively when bounds are non-finite. When [frustumCuller] is `null` (for
 * example during cubemap reflection captures), frustum culling is skipped.
 */
internal fun isGlesTerrainChunkVisible(
    boundsCenter: Vec3,
    boundsHalfExtents: Vec3,
    cameraX: Float,
    cameraY: Float,
    cameraZ: Float,
    frustumCuller: FrustumCuller?,
    maxDrawDistance: Float = Float.POSITIVE_INFINITY,
): Boolean {
    if (!boundsCenter.x.isFinite() ||
        !boundsCenter.y.isFinite() ||
        !boundsCenter.z.isFinite() ||
        !boundsHalfExtents.x.isFinite() ||
        !boundsHalfExtents.y.isFinite() ||
        !boundsHalfExtents.z.isFinite() ||
        boundsHalfExtents.x < 0f ||
        boundsHalfExtents.y < 0f ||
        boundsHalfExtents.z < 0f
    ) {
        return true
    }
    val halfX = boundsHalfExtents.x
    val halfY = boundsHalfExtents.y
    val halfZ = boundsHalfExtents.z + GLES_TERRAIN_CULL_VERTICAL_MARGIN_METERS
    val minX = boundsCenter.x - halfX
    val minY = boundsCenter.y - halfY
    val minZ = boundsCenter.z - halfZ
    val maxX = boundsCenter.x + halfX
    val maxY = boundsCenter.y + halfY
    val maxZ = boundsCenter.z + halfZ

    if (maxDrawDistance.isFinite() &&
        maxDrawDistance >= 0f &&
        cameraX.isFinite() &&
        cameraY.isFinite() &&
        cameraZ.isFinite()
    ) {
        val dx = when {
            cameraX < minX -> minX - cameraX
            cameraX > maxX -> cameraX - maxX
            else -> 0f
        }
        val dy = when {
            cameraY < minY -> minY - cameraY
            cameraY > maxY -> cameraY - maxY
            else -> 0f
        }
        val dz = when {
            cameraZ < minZ -> minZ - cameraZ
            cameraZ > maxZ -> cameraZ - maxZ
            else -> 0f
        }
        val maxDistSq = maxDrawDistance * maxDrawDistance
        if (maxDistSq.isFinite() && dx * dx + dy * dy + dz * dz > maxDistSq) {
            return false
        }
    }

    if (frustumCuller != null &&
        !frustumCuller.intersectsAabb(minX, minY, minZ, maxX, maxY, maxZ)
    ) {
        return false
    }
    return true
}

/**
 * Pure-Kotlin wrapper testing one world-space GLES terrain chunk's bounding sphere (with vertical
 * margin for flat chunks) against the directional sun shadow map [lightView].
 */
internal fun isTerrainChunkInGlesSunShadowVolume(
    boundsCenter: Vec3,
    boundsHalfExtents: Vec3,
    lightView: FloatArray,
    halfExtent: Float = GLES_SUN_SHADOW_HALF_EXTENT,
    near: Float = GLES_SUN_SHADOW_NEAR,
    far: Float = GLES_SUN_SHADOW_FAR,
): Boolean {
    if (!boundsHalfExtents.x.isFinite() ||
        !boundsHalfExtents.y.isFinite() ||
        !boundsHalfExtents.z.isFinite() ||
        boundsHalfExtents.x < 0f ||
        boundsHalfExtents.y < 0f ||
        boundsHalfExtents.z < 0f
    ) {
        return true
    }
    val hx = boundsHalfExtents.x
    val hy = boundsHalfExtents.y
    val hz = boundsHalfExtents.z + GLES_TERRAIN_CULL_VERTICAL_MARGIN_METERS
    val radius = sqrt(hx * hx + hy * hy + hz * hz)
    return isSphereInGlesSunShadowVolume(
        lightView = lightView,
        centerX = boundsCenter.x,
        centerY = boundsCenter.y,
        centerZ = boundsCenter.z,
        radius = radius,
        isRigged = false,
        halfExtent = halfExtent,
        near = near,
        far = far,
    )
}

/**
 * Pure-Kotlin dynamic shadow redraw cadence divisor for [deviceTier] and [sunCascadeReduction].
 * `STANDARD` and `HIGH_END` under `BudgetTier.FULL` (`sunCascadeReduction == 0`) redraw every
 * frame (`1`); `BudgetTier.BALANCED` (`sunCascadeReduction >= 1`) and `DeviceTier.CONSTRAINED`
 * throttle dynamic shadow redraws to a reduced frame cadence.
 */
internal fun resolveGlesSunShadowMotionCadence(
    deviceTier: DeviceTier,
    sunCascadeReduction: Int,
): Int = when {
    deviceTier == DeviceTier.CONSTRAINED && sunCascadeReduction >= 1 ->
        GLES_SUN_SHADOW_CONSTRAINED_BALANCED_CADENCE_FRAMES

    deviceTier == DeviceTier.CONSTRAINED ->
        GLES_SUN_SHADOW_CONSTRAINED_CADENCE_FRAMES

    sunCascadeReduction >= 1 ->
        GLES_SUN_SHADOW_BALANCED_CADENCE_FRAMES

    else ->
        GLES_SUN_SHADOW_FULL_CADENCE_FRAMES
}

/** Returns `true` when the normalized light direction shifted beyond [epsilon]. */
internal fun hasGlesSunShadowLightDirChanged(
    prevDirX: Float,
    prevDirY: Float,
    prevDirZ: Float,
    curDirX: Float,
    curDirY: Float,
    curDirZ: Float,
    epsilon: Float = GLES_SUN_SHADOW_LIGHT_DIR_EPSILON,
): Boolean {
    if (!prevDirX.isFinite() || !prevDirY.isFinite() || !prevDirZ.isFinite()) return true
    val dot = (prevDirX * curDirX + prevDirY * curDirY + prevDirZ * curDirZ).coerceIn(-1f, 1f)
    return (1f - dot) >= epsilon
}

/** Returns `true` when the texel-snapped light-view origin shifted beyond its thresholds. */
internal fun hasGlesSunShadowSnappedOriginChanged(
    prevSnapX: Float,
    prevSnapY: Float,
    prevSnapZ: Float,
    curSnapX: Float,
    curSnapY: Float,
    curSnapZ: Float,
    xyEpsilon: Float = GLES_SUN_SHADOW_ORIGIN_EPSILON_METERS,
    zEpsilon: Float = GLES_SUN_SHADOW_ORIGIN_EPSILON_METERS,
): Boolean {
    if (!prevSnapX.isFinite() || !prevSnapY.isFinite() || !prevSnapZ.isFinite()) return true
    return abs(curSnapX - prevSnapX) >= xyEpsilon ||
        abs(curSnapY - prevSnapY) >= xyEpsilon ||
        abs(curSnapZ - prevSnapZ) >= zEpsilon
}

/**
 * Pure-Kotlin redraw policy modeled on [FilamentRenderPolicy.shouldRedrawProjectorShadowPass].
 *
 * [framesSinceLastRedraw] is 1-based (`1` on the frame immediately following a completed redraw).
 * Forces an immediate redraw on first active frame, target reallocation/resize, structural or
 * terrain visibility changes, light-direction shifts, or snapped shadow-origin steps; throttles
 * dynamic scene motion by [resolveGlesSunShadowMotionCadence]; and skips stationary redraws until
 * [framesSinceLastRedraw] reaches [maxStaleFrames].
 */
internal fun shouldRedrawGlesSunShadowMap(
    hasValidCachedShadow: Boolean,
    targetReallocated: Boolean,
    framesSinceLastRedraw: Int,
    structuralVersionChanged: Boolean,
    terrainVisibilityChanged: Boolean,
    shadowSizeChanged: Boolean,
    lightDirChanged: Boolean,
    snappedOriginChanged: Boolean,
    hasDynamicSceneMotion: Boolean,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    sunCascadeReduction: Int = 0,
    maxStaleFrames: Int = GLES_SUN_SHADOW_MAX_STALE_FRAMES,
    halfExtentChanged: Boolean = false,
): Boolean {
    if (!hasValidCachedShadow || targetReallocated) return true
    if (structuralVersionChanged || terrainVisibilityChanged || shadowSizeChanged || halfExtentChanged) return true
    if (lightDirChanged || snappedOriginChanged) return true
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
 * Pure-Kotlin gate deciding whether OpenGL ES directional sun shadow depth rendering should
 * execute for the current ES version, shadow detail, power mode, governor budget, GPU load,
 * thermal throttling state, and [deviceTier].
 */
internal fun shouldRenderGlesSunShadowMap(
    isEs3: Boolean,
    shadowDetail: Int,
    batterySaverEnabled: Boolean,
    sunCascadeReduction: Int = 0,
    gpuOverloaded: Boolean = false,
    thermalThrottling: Boolean = false,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
): Boolean {
    if (!isEs3 || !sunShadowsEnabled(shadowDetail) || batterySaverEnabled || gpuOverloaded) {
        return false
    }
    if (RenderTierPolicy.forTier(deviceTier).maxSunShadowCascades <= 0) {
        return false
    }
    if (sunCascadeReduction >= 2) {
        return false
    }
    if (deviceTier == DeviceTier.CONSTRAINED && thermalThrottling) {
        return false
    }
    if (deviceTier == DeviceTier.CONSTRAINED && sunCascadeReduction >= 1 && shadowDetail <= 1) {
        return false
    }
    return true
}

/**
 * Pure-Kotlin sun shadow-map target resolution for OpenGL ES 3.0, aligned with
 * [FilamentRenderPolicy.resolveShadowMapMaxSize] so [DeviceTier.CONSTRAINED] devices never
 * allocate depth targets larger than their tier ceiling and thermal / cascade pressure caps
 * higher tiers to 1024px.
 */

fun resolveGlesSunShadowMapSize(
    viewportWidth: Int,
    viewportHeight: Int,
    shadowDetail: Int,
    shadowResolutionScale: Float,
    gpuOverloaded: Boolean = false,
    batterySaverEnabled: Boolean = false,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    sunCascadeReduction: Int = 0,
    thermalThrottling: Boolean = false,
): Int {
    val maxSize = FilamentRenderPolicy.resolveShadowMapMaxSize(
        shadowDetail = shadowDetail,
        gpuOverloaded = gpuOverloaded || thermalThrottling || sunCascadeReduction > 0,
        batterySaver = batterySaverEnabled,
        deviceTier = deviceTier,
    ).coerceAtLeast(256)
    val baseDim = maxOf(viewportWidth, viewportHeight).coerceIn(minOf(512, maxSize), maxSize)
    return blurHappySize(baseDim, shadowResolutionScale).coerceIn(256, maxSize)
}

internal const val MAX_GL_ERROR_DRAIN_ITERATIONS: Int = 8

internal fun computeGlesShadowTargetBytes(
    hasShadowDepthTexture: Boolean,
    width: Int,
    height: Int,
    depthBytesPerPixel: Int,
): Long {
    if (!hasShadowDepthTexture || width <= 0 || height <= 0 || depthBytesPerPixel <= 0) return 0L
    return width.toLong() * height.toLong() * depthBytesPerPixel.toLong()
}

internal fun computeGlesShadowTargetBytes(
    hasShadowDepthTexture: Boolean,
    shadowSize: Int,
    depthBytesPerPixel: Int,
): Long = computeGlesShadowTargetBytes(
    hasShadowDepthTexture = hasShadowDepthTexture,
    width = shadowSize,
    height = shadowSize,
    depthBytesPerPixel = depthBytesPerPixel,
)

internal fun computeGlesEnvironmentGeometryBytes(
    skyBytes: Long,
    waterPlaneBytes: Long,
    terrainChunkBytes: Long,
    particleBufferBytes: Long,
    weatherBufferBytes: Long,
): Long = skyBytes.coerceAtLeast(0L) +
    waterPlaneBytes.coerceAtLeast(0L) +
    terrainChunkBytes.coerceAtLeast(0L) +
    particleBufferBytes.coerceAtLeast(0L) +
    weatherBufferBytes.coerceAtLeast(0L)

/**
 * Pure-Kotlin probe helper for allocating an ES 3.0 shadow depth texture:
 * drains any pre-existing GL error state up to [maxDrainIterations] so a stale error cannot
 * trigger a false 16-bit fallback (and a stuck/lost context cannot spin forever), probes
 * 24-bit depth storage, and falls back to 16-bit only when the 24-bit probe reports a new error.
 * Returns `24` for 24-bit depth, `16` for 16-bit fallback, or `0` if both fail.
 */
internal fun allocateShadowDepthTextureWithPrecision(
    glNoError: Int = 0,
    maxDrainIterations: Int = MAX_GL_ERROR_DRAIN_ITERATIONS,
    getError: () -> Int,
    allocate24Bit: () -> Unit,
    allocate16Bit: () -> Unit,
): Int {
    var drained = 0
    while (drained < maxDrainIterations && getError() != glNoError) {
        drained++
    }
    allocate24Bit()
    if (getError() == glNoError) return 24
    allocate16Bit()
    return if (getError() == glNoError) 16 else 0
}

/**
 * Pure-Kotlin probe helper for allocating an ES 3.0 shadow depth texture:
 * drains any pre-existing GL error state up to [maxDrainIterations] so a stale error cannot
 * trigger a false 16-bit fallback (and a stuck/lost context cannot spin forever), probes
 * 24-bit depth storage, and falls back to 16-bit only when the 24-bit probe reports a new error.
 * Returns `true` if either 24-bit or 16-bit allocation succeeded without a GL error.
 */
internal fun allocateShadowDepthTextureWithFallback(
    glNoError: Int = 0,
    maxDrainIterations: Int = MAX_GL_ERROR_DRAIN_ITERATIONS,
    getError: () -> Int,
    allocate24Bit: () -> Unit,
    allocate16Bit: () -> Unit,
): Boolean = allocateShadowDepthTextureWithPrecision(
    glNoError = glNoError,
    maxDrainIterations = maxDrainIterations,
    getError = getError,
    allocate24Bit = allocate24Bit,
    allocate16Bit = allocate16Bit,
) > 0

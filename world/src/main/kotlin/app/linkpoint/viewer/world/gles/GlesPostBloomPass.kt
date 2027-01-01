package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import android.opengl.GLES30
import app.linkpoint.core.env.AuroraAtmosphereFrame
import app.linkpoint.core.scene.CinematicLook
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.ResolvedCinematicGrade
import app.linkpoint.core.scene.ToneMapperCurve
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.RlvaVisionSphereState
import app.linkpoint.viewer.world.SsaoQuality
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.tan

/**
 * Full-screen post-processing, scaled-scene FBO upscaling, cinematic color grading,
 * depth-of-field bokeh, and crepuscular god-rays pass for Linkpoint's OpenGL ES renderer.
 *
 * - On **GLES 3.0** (when post-processing or dynamic resolution scaling is active), renders the
 *   3D world into an offscreen color+depth `sceneFbo` at scaled or native scene dimensions.
 *   Allocates half-resolution `bloomFboA/B` and `dofFboA/B` only when bloom or DoF is active so
 *   Battery Saver and Picture-in-Picture allocate only `sceneFbo`.
 * - When post-processing is active, runs optional bloom/DoF and composites onto default
 *   framebuffer `0` at full native viewport dimensions. When post-processing is inactive and the
 *   scene is scaled, blits `sceneFbo` linearly to framebuffer `0` via `GLES30.glBlitFramebuffer`.
 * - On **GLES 2.0** or if any GPU rejects the FBO attachment, gracefully skips offscreen FBO
 *   allocation and lets the forward shaders render directly into framebuffer `0` with direct
 *   ACES tone mapping + analytic glow.
 * - If a mobile ES 3.0 GPU rejects sampleable depth-texture FBO attachment, falls back cleanly to a
 *   standard depth renderbuffer and disables DoF while keeping bloom, scaling, and grading active.
 * - Also drives the additive **Sun & Moon God Rays** screen-space scattering overlay on both ES 3.0 & ES 2.0.
 */
class GlesPostBloomPass(
    internal val isEs3: Boolean,
    internal val maxSamples: Int = 0,
    internal val msaaFormatCaps: GlesFormatMsaaCaps = GlesFormatMsaaCaps(
        maxRgba8Samples = maxSamples.coerceAtLeast(0),
        maxR11fG11fB10fSamples = maxSamples.coerceAtLeast(0),
        maxRgba16fSamples = maxSamples.coerceAtLeast(0),
    ),
    private val glBindFramebuffer: (target: Int, framebuffer: Int) -> Unit = GLES20::glBindFramebuffer,
    private val glViewport: (x: Int, y: Int, width: Int, height: Int) -> Unit = GLES20::glViewport,
    private val glActiveTexture: (texture: Int) -> Unit = GLES20::glActiveTexture,
    private val glBindTexture: (target: Int, texture: Int) -> Unit = GLES20::glBindTexture,
    private val glUniform1i: (location: Int, x: Int) -> Unit = GLES20::glUniform1i,
    private val glUniform1f: (location: Int, x: Float) -> Unit = GLES20::glUniform1f,
    private val glDrawArrays: (mode: Int, first: Int, count: Int) -> Unit = GLES20::glDrawArrays,
    private val glEnable: (cap: Int) -> Unit = GLES20::glEnable,
    private val glDisable: (cap: Int) -> Unit = GLES20::glDisable,
    private val glDepthMask: (flag: Boolean) -> Unit = GLES20::glDepthMask,
    private val glUniform2f: (location: Int, x: Float, y: Float) -> Unit = GLES20::glUniform2f,
    private val glUniform3f: (location: Int, x: Float, y: Float, z: Float) -> Unit = GLES20::glUniform3f,
    private val glUniform4f: (location: Int, x: Float, y: Float, z: Float, w: Float) -> Unit = GLES20::glUniform4f,
    private val glUniform4fv: (location: Int, count: Int, v: FloatArray, offset: Int) -> Unit = GLES20::glUniform4fv,
) {
    private var quadVbo = 0
    internal var sceneFbo = 0
    internal var sceneColorTex = 0
    internal var sceneMaterialTex = 0
    internal var sceneDepthRb = 0
    internal var sceneDepthTex = 0
    internal var sceneMsaaFbo = 0
    internal var sceneMsaaColorRb = 0
    internal var sceneMsaaDepthRb = 0
    internal var allocatedMsaaSamples = 0
    internal var msaaColorBytesPerPixel = 0
    internal var msaaDepthBytesPerPixel = 0
    internal var msaaUnsupported = false
    internal var hdrMsaaUnsupported = false
    internal var fxaaLdrFbo = 0
    internal var fxaaLdrTex = 0
    internal var fxaaLdrUnsupported = false
    private val drawBuffersColor0Only: IntArray = intArrayOf(GLES30.GL_COLOR_ATTACHMENT0)
    private val drawBuffersColor0And1: IntArray =
        intArrayOf(GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_COLOR_ATTACHMENT1)
    private val materialMaskClearValue: FloatArray = floatArrayOf(1f, 0f, 0f, 0f)
    internal var bloomFbos: IntArray = IntArray(0)
    internal var bloomTextures: IntArray = IntArray(0)
    internal var bloomWidths: IntArray = IntArray(0)
    internal var bloomHeights: IntArray = IntArray(0)
    internal var bloomLevelCount: Int = 0
    internal var dofFboA = 0
    internal var dofTexA = 0
    internal var dofFboB = 0
    internal var dofTexB = 0
    internal var dofFboUnsupported = false
    internal var ssaoFboA = 0
    internal var ssaoTexA = 0
    internal var ssaoFboB = 0
    internal var ssaoTexB = 0
    internal var ssaoFboUnsupported = false
    internal var ssrFbo = 0
    internal var ssrTex = 0
    internal var ssrBytesPerPixel = 0
    internal var ssrFboUnsupported = false
    internal var refractFbo = 0
    internal var refractColorTex = 0
    internal var refractDepthTex = 0
    internal var refractWidth = 0
    internal var refractHeight = 0
    internal var refractFboAllocated = false
    internal var refractFboUnsupported = false
    internal var refractDepthBytesPerPixel = 0
    internal var godRaysFbo = 0
    internal var godRaysTex = 0
    internal var godRaysWidth = 0
    internal var godRaysHeight = 0
    internal var godRaysFboAllocated = false
    internal var godRaysFboUnsupported = false
    internal var sceneDepthBytesPerPixel = 0
    internal var lastDepthTexBytesPerPixel = 0
    internal var fboWidth = 0
    internal var fboHeight = 0
    private var fboBroken = false
    internal var bloomFbosAllocated = false
    internal var depthTexAllocated = false
    internal var depthTexUnsupported = false
    internal var materialMaskAllocated = false
    private var activeOffscreen = false
    private var activeMsaa = false
    internal var allocatedHdrRequested = false
    internal var activeColorTarget: GlesColorTargetSpec =
        if (isEs3) GlesOffscreenFormatPolicy.SPEC_RGBA8 else GlesOffscreenFormatPolicy.SPEC_RGBA_ES2
    internal var activeMaterialMaskTarget: GlesColorTargetSpec = GlesOffscreenFormatPolicy.SPEC_RG8
    internal var activeSsrTarget: GlesColorTargetSpec = GlesOffscreenFormatPolicy.SPEC_RGBA8

    @Volatile
    var lastCompositeExecuted: Boolean = false
        private set

    @Volatile
    var lastBloomExecuted: Boolean = false
        private set

    @Volatile
    var lastAppliedBloomStrength: Float = 0f
        private set

    @Volatile
    var lastBloomLevels: Int = 0
        private set

    val isOffscreenActive: Boolean get() = activeOffscreen
    val isMsaaActive: Boolean get() = activeOffscreen && activeMsaa && sceneMsaaFbo != 0
    val isMsaaUnsupported: Boolean get() = msaaUnsupported
    val isHdrMsaaUnsupported: Boolean get() = hdrMsaaUnsupported
    val isFxaaLdrReady: Boolean get() = isEs3 && fxaaLdrFbo != 0 && fxaaLdrTex != 0
    val activeSceneFboId: Int
        get() = when {
            !activeOffscreen -> 0
            activeMsaa && sceneMsaaFbo != 0 -> sceneMsaaFbo
            else -> sceneFbo
        }
    val isFboBroken: Boolean get() = fboBroken
    val isDepthTexUnsupported: Boolean get() = depthTexUnsupported
    val isBloomFbosAllocated: Boolean get() = bloomFbosAllocated
    val bloomPyramidLevelCount: Int get() = bloomLevelCount
    val hasAllocatedTargets: Boolean
        get() = sceneFbo != 0 ||
            sceneMsaaFbo != 0 ||
            fxaaLdrFbo != 0 ||
            bloomFbosAllocated ||
            dofFboA != 0 ||
            dofFboB != 0 ||
            ssaoFboA != 0 ||
            ssaoFboB != 0 ||
            ssrFbo != 0 ||
            refractFboAllocated ||
            godRaysFboAllocated
    val isGodRaysFboUnsupported: Boolean get() = godRaysFboUnsupported
    val isGodRaysFboReady: Boolean get() = isEs3 && godRaysFboAllocated && godRaysFbo != 0 && godRaysTex != 0
    val isHdrColorTargetActive: Boolean get() = activeColorTarget.isHdrFloat
    val isHdrSsrTargetActive: Boolean get() = activeSsrTarget.isHdrFloat
    val isSceneDepthTexAllocated: Boolean get() = depthTexAllocated && sceneDepthTex != 0
    val isMaterialMaskReady: Boolean get() = isEs3 && materialMaskAllocated && sceneMaterialTex != 0
    val isMaterialMaskActive: Boolean get() = activeOffscreen && isMaterialMaskReady
    val isDepthTexReady: Boolean get() = isSceneDepthTexAllocated && dofFboA != 0 && dofFboB != 0
    val isSsaoReady: Boolean get() = isSceneDepthTexAllocated && ssaoFboA != 0 && ssaoFboB != 0 && ssaoTexA != 0 && ssaoTexB != 0
    val isSsrReady: Boolean get() = isSceneDepthTexAllocated && isMaterialMaskReady && ssrFbo != 0 && ssrTex != 0
    val isWaterRefractionReady: Boolean get() = activeOffscreen && refractFboAllocated && refractFbo != 0 && refractColorTex != 0
    val waterRefractionColorTexId: Int get() = if (isWaterRefractionReady) refractColorTex else 0
    val waterRefractionDepthTexId: Int
        get() = if (isWaterRefractionReady && sceneDepthTex != 0 && refractDepthTex != 0) refractDepthTex else 0

    /** Exact GPU bytes currently allocated for scene, depth, bloom pyramid, DoF, SSAO, SSR, and refraction targets. */
    val allocatedTargetBytes: Long
        get() {
            var bloomPixels = 0L
            val count = minOf(bloomLevelCount, bloomTextures.size, bloomWidths.size, bloomHeights.size)
            for (i in 0 until count) {
                if (bloomTextures[i] != 0 && bloomWidths[i] > 0 && bloomHeights[i] > 0) {
                    bloomPixels += bloomWidths[i].toLong() * bloomHeights[i].toLong()
                }
            }
            return computeAllocatedTargetBytes(
                fboWidth = fboWidth,
                fboHeight = fboHeight,
                hasSceneColor = sceneColorTex != 0,
                colorBytesPerPixel = activeColorTarget.bytesPerPixel,
                hasSceneDepth = sceneDepthTex != 0 || sceneDepthRb != 0,
                sceneDepthBytesPerPixel = sceneDepthBytesPerPixel,
                bloomPixels = bloomPixels,
                dofTargetCount = (if (dofTexA != 0) 1 else 0) + (if (dofTexB != 0) 1 else 0),
                refractWidth = refractWidth,
                refractHeight = refractHeight,
                hasRefractColor = refractColorTex != 0,
                hasRefractDepth = refractDepthTex != 0,
                refractDepthBytesPerPixel = refractDepthBytesPerPixel,
                ssaoTargetCount = (if (ssaoTexA != 0) 1 else 0) + (if (ssaoTexB != 0) 1 else 0),
                hasSsrTarget = ssrTex != 0,
                ssrBytesPerPixel = ssrBytesPerPixel,
                hasMaterialMask = sceneMaterialTex != 0,
                materialMaskBytesPerPixel = if (sceneMaterialTex != 0) activeMaterialMaskTarget.bytesPerPixel else 0,
                godRaysWidth = godRaysWidth,
                godRaysHeight = godRaysHeight,
                hasGodRaysColor = godRaysTex != 0,
                msaaSamples = allocatedMsaaSamples,
                hasMsaaColor = sceneMsaaColorRb != 0,
                msaaColorBytesPerPixel = msaaColorBytesPerPixel,
                hasMsaaDepth = sceneMsaaDepthRb != 0,
                msaaDepthBytesPerPixel = msaaDepthBytesPerPixel,
                hasFxaaLdrColor = fxaaLdrTex != 0,
            )
        }

    /** GPU VBO bytes currently resident for the fullscreen post-processing quad. */
    val estimatedGeometryBytes: Long
        get() = if (quadVbo != 0) QUAD_VBO_BYTES else 0L

    fun initGpuResources() {
        if (quadVbo != 0) return
        // Fullscreen quad: pos2f (clip -1..1) + uv2f (0..1)
        val verts =
            floatArrayOf(
                -1f,
                -1f,
                0f,
                0f,
                1f,
                -1f,
                1f,
                0f,
                -1f,
                1f,
                0f,
                1f,
                1f,
                1f,
                1f,
                1f,
            )
        val buf = ByteBuffer.allocateDirect(verts.size * 4).order(ByteOrder.nativeOrder())
        buf.asFloatBuffer().put(verts)
        buf.position(0)
        val ids = IntArray(1)
        GLES20.glGenBuffers(1, ids, 0)
        quadVbo = ids[0]
        if (quadVbo != 0) {
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, quadVbo)
            GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, verts.size * 4, buf, GLES20.GL_STATIC_DRAW)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        }
    }

    /**
     * Prepare the render target for the 3D world pass at [sceneWidth] x [sceneHeight] (which may
     * be scaled independently of the native display viewport).
     *
     * Returns `true` when rendering into the offscreen ES 3.0 `sceneFbo`, or `false` when
     * rendering directly into the default surface framebuffer (`0`).
     */
    fun beginScenePass(
        sceneWidth: Int,
        sceneHeight: Int,
        wantOffscreenScene: Boolean,
        wantBloom: Boolean = false,
        wantDofDepth: Boolean = false,
        wantHdrColorTarget: Boolean = true,
        wantWaterRefraction: Boolean = false,
        wantSsao: Boolean = false,
        wantSsr: Boolean = false,
        wantParticleDepthSnapshot: Boolean = false,
        wantVisionSphereDepth: Boolean = false,
        wantMsaaSamples: Int = 0,
        wantFxaaLdrTarget: Boolean = false,
        needSceneResolveTarget: Boolean = true,
    ): Boolean {
        activeOffscreen = false
        activeMsaa = false
        val effectivePreferHdr = wantHdrColorTarget ||
            wantBloom ||
            (wantDofDepth && !dofFboUnsupported && !depthTexUnsupported) ||
            (wantSsao && !ssaoFboUnsupported && !depthTexUnsupported) ||
            (wantSsr && !ssrFboUnsupported && !depthTexUnsupported)
        val formatMaxSamples = if (effectivePreferHdr) msaaFormatCaps.maxHdrSamples else msaaFormatCaps.maxRgba8Samples
        val clampedMsaaSamples = if (maxSamples > 0) {
            GlesAntiAliasingPolicy.clampMsaaSamples(wantMsaaSamples, formatMaxSamples)
        } else {
            wantMsaaSamples.coerceAtLeast(0)
        }
        val plan =
            resolveAllocationPlan(
                isEs3 = isEs3,
                fboBroken = fboBroken,
                sceneWidth = sceneWidth,
                sceneHeight = sceneHeight,
                wantOffscreenScene = wantOffscreenScene,
                wantBloom = wantBloom,
                wantDofDepth = wantDofDepth && !dofFboUnsupported,
                depthTexUnsupported = depthTexUnsupported,
                preferHdrColorTarget = wantHdrColorTarget,
                wantWaterRefraction = wantWaterRefraction && !refractFboUnsupported,
                wantSsao = wantSsao && !ssaoFboUnsupported,
                wantSsr = wantSsr && !ssrFboUnsupported,
                wantParticleDepthSnapshot = wantParticleDepthSnapshot && !refractFboUnsupported,
                wantVisionSphereDepth = wantVisionSphereDepth,
                wantMsaaSamples = clampedMsaaSamples,
                msaaUnsupported = msaaUnsupported,
                hdrMsaaUnsupported = hdrMsaaUnsupported,
                wantFxaaLdrTarget = wantFxaaLdrTarget,
                fxaaLdrUnsupported = fxaaLdrUnsupported,
                needSceneResolveTarget = needSceneResolveTarget,
            )
        if (!plan.allocateAnyTarget || quadVbo == 0) {
            destroyFbos()
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            return false
        }
        val needSceneRealloc =
            needsSceneFboReallocation(
                hasSceneFbo = sceneFbo != 0,
                allocatedWidth = fboWidth,
                allocatedHeight = fboHeight,
                allocatedHdrRequested = allocatedHdrRequested,
                depthTexAllocated = depthTexAllocated,
                plan = plan,
                isHdrColorTargetActive = isHdrColorTargetActive,
                materialMaskAllocated = materialMaskAllocated,
                hasMsaaFbo = sceneMsaaFbo != 0,
                allocatedMsaaSamples = allocatedMsaaSamples,
            )
        if (needSceneRealloc) {
            if (!allocateFbos(
                    width = plan.sceneWidth,
                    height = plan.sceneHeight,
                    wantBloom = plan.allocateBloomFbos,
                    wantDofFbos = plan.allocateDofFbos,
                    wantDepthTex = plan.allocateDepthTexture,
                    wantHdrColorTarget = plan.preferHdrColorTarget,
                    wantWaterRefraction = plan.allocateWaterRefractionFbo,
                    wantSsaoFbos = plan.allocateSsaoFbos,
                    wantSsrFbo = plan.allocateSsrFbo,
                    wantMaterialMask = plan.allocateMaterialMask,
                    wantSceneFbo = plan.allocateSceneFbo,
                    wantMsaaSamples = plan.msaaSamples,
                    wantFxaaLdrFbo = plan.allocateFxaaLdrFbo,
                )
            ) {
                destroyFbos()
                fboBroken = true
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                return false
            }
        } else {
            val halfW = (fboWidth / 2).coerceAtLeast(1)
            val halfH = (fboHeight / 2).coerceAtLeast(1)
            if (plan.allocateBloomFbos && !bloomFbosAllocated) {
                if (!allocateBloomFbos(fboWidth, fboHeight, activeColorTarget)) {
                    destroyFbos()
                    fboBroken = true
                    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                    return false
                }
            } else if (!plan.allocateBloomFbos && bloomFbosAllocated) {
                destroyBloomFbos()
            }
            if (plan.allocateDofFbos && depthTexAllocated && (dofFboA == 0 || dofFboB == 0)) {
                if (!allocateDofFbos(halfW, halfH)) {
                    destroyDofFbos()
                    dofFboUnsupported = true
                }
            } else if (!plan.allocateDofFbos && (dofFboA != 0 || dofFboB != 0)) {
                destroyDofFbos()
            }
            if (plan.allocateSsaoFbos && depthTexAllocated && (ssaoFboA == 0 || ssaoFboB == 0)) {
                if (!allocateSsaoFbos(halfW, halfH)) {
                    destroySsaoFbos()
                    ssaoFboUnsupported = true
                }
            } else if (!plan.allocateSsaoFbos && (ssaoFboA != 0 || ssaoFboB != 0)) {
                destroySsaoFbos()
            }
            if (plan.allocateSsrFbo && depthTexAllocated && materialMaskAllocated && ssrFbo == 0) {
                if (!allocateSsrFbo(halfW, halfH)) {
                    destroySsrFbo()
                    ssrFboUnsupported = true
                }
            } else if (!plan.allocateSsrFbo && ssrFbo != 0) {
                destroySsrFbo()
            }
            if (plan.allocateWaterRefractionFbo && !refractFboAllocated) {
                if (!allocateRefractionFbo(halfW, halfH, activeColorTarget, attachDepth = depthTexAllocated)) {
                    destroyRefractionFbo()
                    refractFboUnsupported = true
                }
            } else if (!plan.allocateWaterRefractionFbo && refractFboAllocated) {
                destroyRefractionFbo()
            }
            if (plan.allocateFxaaLdrFbo && !fxaaLdrUnsupported && (fxaaLdrFbo == 0 || fxaaLdrTex == 0)) {
                if (!allocateFxaaLdrFbo(fboWidth, fboHeight)) {
                    destroyFxaaLdrFbo()
                    fxaaLdrUnsupported = true
                }
            } else if (!plan.allocateFxaaLdrFbo && (fxaaLdrFbo != 0 || fxaaLdrTex != 0)) {
                destroyFxaaLdrFbo()
            }
        }
        val targetFbo = if (sceneMsaaFbo != 0) sceneMsaaFbo else sceneFbo
        if (targetFbo == 0) {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            return false
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, targetFbo)
        activeMsaa = sceneMsaaFbo != 0 && targetFbo == sceneMsaaFbo
        if (isEs3 && !activeMsaa && materialMaskAllocated) {
            GLES30.glDrawBuffers(1, drawBuffersColor0Only, 0)
        }
        activeOffscreen = true
        return true
    }

    /**
     * Enables MRT writes to both `GL_COLOR_ATTACHMENT0` (scene color) and `GL_COLOR_ATTACHMENT1`
     * (material mask `(roughness, metallic)`) and clears `GL_COLOR_ATTACHMENT1` to `(1, 0, 0, 0)`
     * before opaque scene passes when ES 3.0 SSR material mask is active.
     */
    fun beginOpaqueMaterialMaskPass() {
        if (!isEs3 || !activeOffscreen || !isMaterialMaskReady) return
        GLES30.glDrawBuffers(2, drawBuffersColor0And1, 0)
        GLES30.glClearBufferfv(GLES30.GL_COLOR, 1, materialMaskClearValue, 0)
    }

    /**
     * Switches `sceneFbo` draw buffers back to `GL_COLOR_ATTACHMENT0` before transparent, water,
     * particle, and overlay passes so blended geometry preserves the opaque material mask.
     */
    fun endOpaqueMaterialMaskPass() {
        if (!isEs3 || !activeOffscreen || !isMaterialMaskReady) return
        GLES30.glDrawBuffers(1, drawBuffersColor0Only, 0)
    }

    /**
     * Snapshot the opaque pre-water color (and depth when available) from `sceneFbo` into the
     * half-resolution `refractFbo` via `GLES30.glBlitFramebuffer`, then rebind `sceneFbo` and
     * restore the active scene viewport so water draws without a framebuffer feedback loop.
     */
    fun capturePreWaterSnapshot(
        restoreViewportX: Int,
        restoreViewportY: Int,
        restoreWidth: Int,
        restoreHeight: Int,
    ): Boolean {
        if (!isEs3 || !isWaterRefractionReady || sceneFbo == 0 || fboWidth <= 0 || fboHeight <= 0) {
            return false
        }
        if (activeMsaa && sceneMsaaFbo != 0) {
            GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, sceneMsaaFbo)
            GLES30.glBindFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER, sceneFbo)
            GLES30.glBlitFramebuffer(
                0,
                0,
                fboWidth,
                fboHeight,
                0,
                0,
                fboWidth,
                fboHeight,
                GLES20.GL_COLOR_BUFFER_BIT,
                GLES20.GL_NEAREST,
            )
        }
        GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, sceneFbo)
        GLES30.glBindFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER, refractFbo)
        GLES30.glBlitFramebuffer(
            0,
            0,
            fboWidth,
            fboHeight,
            0,
            0,
            refractWidth,
            refractHeight,
            GLES20.GL_COLOR_BUFFER_BIT,
            GLES20.GL_LINEAR,
        )
        if (!activeMsaa && sceneDepthTex != 0 && refractDepthTex != 0) {
            GLES30.glBlitFramebuffer(
                0,
                0,
                fboWidth,
                fboHeight,
                0,
                0,
                refractWidth,
                refractHeight,
                GLES20.GL_DEPTH_BUFFER_BIT,
                GLES20.GL_NEAREST,
            )
        }
        glBindFramebuffer(GLES20.GL_FRAMEBUFFER, activeSceneFboId)
        glViewport(
            restoreViewportX,
            restoreViewportY,
            restoreWidth.coerceAtLeast(1),
            restoreHeight.coerceAtLeast(1),
        )
        return true
    }

    /**
     * Snapshot only the opaque scene depth from `sceneFbo` into the half-resolution `refractFbo`
     * via `GLES30.glBlitFramebuffer`, then rebind `sceneFbo` and restore the active scene viewport.
     * Used by ES 3.0 soft particles when water did not already capture a depth snapshot on the frame.
     */
    fun captureSceneDepthSnapshot(
        restoreViewportX: Int,
        restoreViewportY: Int,
        restoreWidth: Int,
        restoreHeight: Int,
    ): Boolean {
        if (!isEs3 || !isWaterRefractionReady || sceneFbo == 0 || sceneDepthTex == 0 || refractDepthTex == 0 || fboWidth <= 0 || fboHeight <= 0) {
            return false
        }
        GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, sceneFbo)
        GLES30.glBindFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER, refractFbo)
        GLES30.glBlitFramebuffer(
            0,
            0,
            fboWidth,
            fboHeight,
            0,
            0,
            refractWidth,
            refractHeight,
            GLES20.GL_DEPTH_BUFFER_BIT,
            GLES20.GL_NEAREST,
        )
        glBindFramebuffer(GLES20.GL_FRAMEBUFFER, sceneFbo)
        glViewport(
            restoreViewportX,
            restoreViewportY,
            restoreWidth.coerceAtLeast(1),
            restoreHeight.coerceAtLeast(1),
        )
        return true
    }

    /**
     * Resolve `sceneMsaaFbo` into `sceneFbo` via `GLES30.glBlitFramebuffer` and immediately
     * invalidate the transient multisampled color and depth attachments on `GL_READ_FRAMEBUFFER`
     * so tile-based mobile GPUs avoid RAM writeback.
     */
    private fun resolveMsaaToSceneFbo() {
        if (!isEs3 || sceneMsaaFbo == 0 || sceneFbo == 0 || fboWidth <= 0 || fboHeight <= 0) return
        GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, sceneMsaaFbo)
        GLES30.glBindFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER, sceneFbo)
        GLES30.glBlitFramebuffer(
            0,
            0,
            fboWidth,
            fboHeight,
            0,
            0,
            fboWidth,
            fboHeight,
            GLES20.GL_COLOR_BUFFER_BIT,
            GLES20.GL_NEAREST,
        )
        invalidateFramebuffer(
            GLES30.GL_READ_FRAMEBUFFER,
            GlesFramebufferInvalidationPolicy.msaaPostResolveAttachments(isEs3),
        )
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, sceneFbo)
    }

    /**
     * Finish the offscreen ES 3.0 scaled-scene or MSAA pass when post-processing is inactive by
     * resolving `sceneMsaaFbo` (directly onto framebuffer `0` at 1:1 native resolution, or via
     * `sceneFbo` when dynamic resolution scaling is active) or linearly upscaling `sceneFbo` onto
     * default framebuffer `0` at full native [viewportWidth] x [viewportHeight], then restoring
     * the default framebuffer and native viewport for HUD drawing.
     */
    fun finishAndBlitToDefault(
        viewportWidth: Int,
        viewportHeight: Int,
    ) {
        if (!activeOffscreen) return
        val wasMsaa = activeMsaa
        activeOffscreen = false
        activeMsaa = false
        val dstW = viewportWidth.coerceAtLeast(1)
        val dstH = viewportHeight.coerceAtLeast(1)
        if (!isEs3 || fboWidth <= 0 || fboHeight <= 0 || (!wasMsaa && sceneFbo == 0)) {
            glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            glViewport(0, 0, dstW, dstH)
            return
        }
        if (wasMsaa && sceneMsaaFbo != 0) {
            if (fboWidth == dstW && fboHeight == dstH && sceneFbo == 0) {
                GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, sceneMsaaFbo)
                GLES30.glBindFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER, 0)
                GLES30.glBlitFramebuffer(
                    0,
                    0,
                    fboWidth,
                    fboHeight,
                    0,
                    0,
                    dstW,
                    dstH,
                    GLES20.GL_COLOR_BUFFER_BIT,
                    GLES20.GL_NEAREST,
                )
                invalidateFramebuffer(
                    GLES30.GL_READ_FRAMEBUFFER,
                    GlesFramebufferInvalidationPolicy.msaaPostResolveAttachments(isEs3),
                )
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                GLES20.glViewport(0, 0, dstW, dstH)
                clearLastCompositeTelemetry()
                return
            }
            if (sceneFbo != 0) {
                resolveMsaaToSceneFbo()
            } else {
                // Dimensions drifted without a single-sample resolve target; blit matching bounds safely.
                val safeW = minOf(fboWidth, dstW)
                val safeH = minOf(fboHeight, dstH)
                GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, sceneMsaaFbo)
                GLES30.glBindFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER, 0)
                GLES30.glBlitFramebuffer(
                    0,
                    0,
                    safeW,
                    safeH,
                    0,
                    0,
                    safeW,
                    safeH,
                    GLES20.GL_COLOR_BUFFER_BIT,
                    GLES20.GL_NEAREST,
                )
                invalidateFramebuffer(
                    GLES30.GL_READ_FRAMEBUFFER,
                    GlesFramebufferInvalidationPolicy.msaaPostResolveAttachments(isEs3),
                )
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                GLES20.glViewport(0, 0, dstW, dstH)
                clearLastCompositeTelemetry()
                return
            }
        }
        // Discard sceneFbo depth before switching away from sceneFbo so TBDR GPUs skip depth writeback.
        invalidateFramebuffer(
            GLES20.GL_FRAMEBUFFER,
            GlesFramebufferInvalidationPolicy.scenePreBlitAttachments(
                isEs3 = isEs3,
                materialMaskActive = isMaterialMaskReady,
            ),
        )
        GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, sceneFbo)
        GLES30.glBindFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER, 0)
        GLES30.glBlitFramebuffer(
            0,
            0,
            fboWidth,
            fboHeight,
            0,
            0,
            dstW,
            dstH,
            GLES20.GL_COLOR_BUFFER_BIT,
            GLES20.GL_LINEAR,
        )
        // Discard sceneFbo color on GL_READ_FRAMEBUFFER now that the blit has consumed it.
        invalidateFramebuffer(
            GLES30.GL_READ_FRAMEBUFFER,
            GlesFramebufferInvalidationPolicy.scenePostBlitAttachments(isEs3),
        )
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        GLES20.glViewport(0, 0, dstW, dstH)
        clearLastCompositeTelemetry()
    }

    /**
     * Finish the offscreen ES 3.0 scene pass when FXAA is active and bloom/grading/composite are
     * inactive by running `POST_BLOOM` Pass 9 (FXAA) directly from `sceneColorTex` (perceptual
     * sRGB output) onto default framebuffer `0`, then restoring native viewport and GL state for
     * crisp HUD drawing.
     */
    fun finishAndFxaaToDefault(
        program: GlesProgram?,
        viewportWidth: Int,
        viewportHeight: Int,
        counters: GlesFrameCounters? = null,
    ) {
        if (!activeOffscreen) return
        if (program == null || quadVbo == 0 || sceneColorTex == 0 || activeMsaa) {
            finishAndBlitToDefault(viewportWidth, viewportHeight)
            return
        }
        activeOffscreen = false
        activeMsaa = false
        val dstW = viewportWidth.coerceAtLeast(1)
        val dstH = viewportHeight.coerceAtLeast(1)

        invalidateFramebuffer(
            GLES20.GL_FRAMEBUFFER,
            GlesFramebufferInvalidationPolicy.scenePreBlitAttachments(
                isEs3 = isEs3,
                materialMaskActive = isMaterialMaskReady,
            ),
        )

        glDisable(GLES20.GL_DEPTH_TEST)
        glDepthMask(false)
        glDisable(GLES20.GL_BLEND)
        glDisable(GLES20.GL_CULL_FACE)
        program.use()

        glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        glViewport(0, 0, dstW, dstH)
        glActiveTexture(GLES20.GL_TEXTURE0)
        glBindTexture(GLES20.GL_TEXTURE_2D, sceneColorTex)
        glUniform1i(program.uniform("uSceneTex"), 0)
        glUniform2f(
            program.uniform("uTexelSize"),
            1f / fboWidth.coerceAtLeast(1),
            1f / fboHeight.coerceAtLeast(1),
        )
        glUniform1i(program.uniform("uPassMode"), PASS_MODE_FXAA)
        drawQuad(program, counters)

        if (isEs3 && sceneFbo != 0) {
            GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, sceneFbo)
            invalidateFramebuffer(
                GLES30.GL_READ_FRAMEBUFFER,
                GlesFramebufferInvalidationPolicy.scenePostBlitAttachments(isEs3),
            )
            GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, 0)
        }

        glActiveTexture(GLES20.GL_TEXTURE0)
        glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        glEnable(GLES20.GL_CULL_FACE)
        glDepthMask(true)
        glEnable(GLES20.GL_DEPTH_TEST)
        clearLastCompositeTelemetry()
    }

    /**
     * Release the lazy half-resolution god-rays FBO and color texture when god rays are inactive
     * or constrained so idle scenes hold zero god-rays VRAM.
     */
    fun releaseGodRaysTarget() {
        if (godRaysFbo != 0 || godRaysTex != 0 || godRaysFboAllocated) {
            destroyGodRaysFbo()
        }
    }

    /**
     * Render the crepuscular god-rays depth raymarch into the lazy half-resolution `godRaysFbo`,
     * then rebind `sceneFbo` and restore the active scene viewport. Returns `true` when
     * `godRaysTex` contains valid half-resolution shafts ready for additive upsampling.
     */
    private fun renderGodRaysHalfResTarget(
        program: GlesProgram,
        frame: AuroraAtmosphereFrame,
        timeSeconds: Float,
        aspect: Float,
        linearOutput: Boolean,
        sceneDepthTexId: Int,
        cameraNear: Float,
        cameraFar: Float,
        sampleCount: Int,
        restoreViewportX: Int,
        restoreViewportY: Int,
        restoreViewportW: Int,
        restoreViewportH: Int,
        counters: GlesFrameCounters? = null,
    ): Boolean {
        if (!isEs3 || !activeOffscreen || activeSceneFboId == 0 || fboWidth <= 0 || fboHeight <= 0 || godRaysFboUnsupported) {
            return false
        }
        val halfW = (fboWidth / 2).coerceAtLeast(1)
        val halfH = (fboHeight / 2).coerceAtLeast(1)
        if (!godRaysFboAllocated || godRaysFbo == 0 || godRaysTex == 0 || godRaysWidth != halfW || godRaysHeight != halfH) {
            if (!allocateGodRaysFbo(halfW, halfH, activeColorTarget)) {
                destroyGodRaysFbo()
                godRaysFboUnsupported = true
                glBindFramebuffer(GLES20.GL_FRAMEBUFFER, activeSceneFboId)
                glViewport(restoreViewportX, restoreViewportY, restoreViewportW, restoreViewportH)
                return false
            }
        }
        // Unbind any lingering texture on GL_TEXTURE0 before attaching godRaysFbo as draw target.
        unbindGlesGodRaysDepthTexture()
        glBindFramebuffer(GLES20.GL_FRAMEBUFFER, godRaysFbo)
        glViewport(0, 0, godRaysWidth, godRaysHeight)
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glClearColor(0f, 0f, 0f, 0f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

        val boundDepth =
            bindGlesGodRaysUniforms(
                program = program,
                frame = frame,
                timeSeconds = timeSeconds,
                aspect = aspect,
                linearOutput = linearOutput,
                isEs3 = isEs3,
                sceneDepthTexId = sceneDepthTexId,
                cameraNear = cameraNear,
                cameraFar = cameraFar,
                sampleCount = sampleCount,
            )
        drawQuad(program, counters)
        if (boundDepth) unbindGlesGodRaysDepthTexture()

        glBindFramebuffer(GLES20.GL_FRAMEBUFFER, activeSceneFboId)
        glViewport(restoreViewportX, restoreViewportY, restoreViewportW, restoreViewportH)
        return true
    }

    /**
     * Draw additive crepuscular sun & moon god rays over the rendered 3D world.
     *
     * On ES 3.0 with an active offscreen `sceneFbo` (when [allowHalfRes] is `true`), lazily
     * renders the adaptive-tap raymarch into a half-resolution FBO and composites it additively
     * (`GL_ONE, GL_ONE`) onto `sceneFbo`. On ES 2.0 or when [allowHalfRes] is `false`, runs the
     * lightweight single-pass fallback directly into the active framebuffer.
     *
     * Returns `true` when the god-rays quad was actually issued.
     */
    fun drawGodRays(
        program: GlesProgram?,
        frame: AuroraAtmosphereFrame,
        timeSeconds: Float,
        aspect: Float,
        linearOutput: Boolean = false,
        counters: GlesFrameCounters? = null,
        sceneDepthTexId: Int = 0,
        cameraNear: Float = 0.25f,
        cameraFar: Float = 512f,
        sampleCount: Int = FilamentRenderPolicy.GOD_RAYS_SAMPLES_HIGH,
        allowHalfRes: Boolean = isEs3,
        sceneViewportX: Int = 0,
        sceneViewportY: Int = 0,
        sceneViewportW: Int = fboWidth.coerceAtLeast(1),
        sceneViewportH: Int = fboHeight.coerceAtLeast(1),
    ): Boolean {
        if (program == null || quadVbo == 0 || frame.godRaysStrength <= 0.004f) {
            releaseGodRaysTarget()
            return false
        }
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthMask(false)
        GLES20.glDisable(GLES20.GL_CULL_FACE)

        program.use()
        val renderedHalfRes =
            if (allowHalfRes && isEs3 && activeOffscreen && activeSceneFboId != 0 && !fboBroken && !godRaysFboUnsupported) {
                renderGodRaysHalfResTarget(
                    program = program,
                    frame = frame,
                    timeSeconds = timeSeconds,
                    aspect = aspect,
                    linearOutput = linearOutput,
                    sceneDepthTexId = sceneDepthTexId,
                    cameraNear = cameraNear,
                    cameraFar = cameraFar,
                    sampleCount = sampleCount,
                    restoreViewportX = sceneViewportX,
                    restoreViewportY = sceneViewportY,
                    restoreViewportW = sceneViewportW.coerceAtLeast(1),
                    restoreViewportH = sceneViewportH.coerceAtLeast(1),
                    counters = counters,
                )
            } else {
                releaseGodRaysTarget()
                false
            }

        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE)

        val boundTexture =
            if (renderedHalfRes && godRaysTex != 0) {
                bindGlesGodRaysCompositeUniforms(program, godRaysTex)
                true
            } else {
                bindGlesGodRaysUniforms(
                    program = program,
                    frame = frame,
                    timeSeconds = timeSeconds,
                    aspect = aspect,
                    linearOutput = linearOutput,
                    isEs3 = isEs3,
                    sceneDepthTexId = sceneDepthTexId,
                    cameraNear = cameraNear,
                    cameraFar = cameraFar,
                    sampleCount = sampleCount,
                )
            }
        drawQuad(program, counters)
        if (boundTexture) unbindGlesGodRaysDepthTexture()

        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glEnable(GLES20.GL_CULL_FACE)
        GLES20.glDepthMask(true)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        return true
    }

    /**
     * Finish the offscreen ES 3.0 scene pass, run optional Dual-Kawase bloom pyramid and
     * depth-aware separable DoF bokeh blur, and composite the graded + vignetted result to the
     * default framebuffer (`0`) for both float HDR and `GL_RGBA8` SDR fallback targets.
     */
    fun finishAndComposite(
        program: GlesProgram?,
        viewportWidth: Int,
        viewportHeight: Int,
        frame: AuroraAtmosphereFrame,
        grade: ResolvedCinematicGrade = CinematicLook.resolve(CinematicLookSettings.DEFAULT),
        cameraNear: Float = 0.25f,
        cameraFar: Float = 512f,
        cameraTargetDistanceMeters: Float? = null,
        ssaoQuality: SsaoQuality = SsaoQuality.OFF,
        ssrEnabled: Boolean = false,
        adaptiveExposureEnabled: Boolean = false,
        adaptiveExposureEv: Float = 0f,
        fovDegrees: Float = 60f,
        aspect: Float = viewportWidth.coerceAtLeast(1).toFloat() / viewportHeight.coerceAtLeast(1).toFloat(),
        counters: GlesFrameCounters? = null,
        referenceGrade: ResolvedCinematicGrade? = null,
        splitWipeEnabled: Boolean = false,
        splitWipeRatio: Float = CinematicLook.DEFAULT_SPLIT_WIPE_RATIO,
        visionSphere: RlvaVisionSphereState = RlvaVisionSphereState.INACTIVE,
        visionSphereEnabled: Boolean = false,
        visionSphereOriginView: FloatArray = ZERO_VEC3,
        allowOptionalPost: Boolean = true,
        fxaaEnabled: Boolean = false,
    ) {
        clearLastCompositeTelemetry()
        if (!activeOffscreen) return
        val wasMsaa = activeMsaa
        activeOffscreen = false
        activeMsaa = false
        val dstW = viewportWidth.coerceAtLeast(1)
        val dstH = viewportHeight.coerceAtLeast(1)
        if (wasMsaa && sceneMsaaFbo != 0 && sceneFbo != 0) {
            resolveMsaaToSceneFbo()
        }
        if (program == null || quadVbo == 0 || sceneColorTex == 0) {
            glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            glViewport(0, 0, dstW, dstH)
            return
        }
        val uniforms =
            resolveUniforms(
                frame = frame,
                grade = grade,
                isEs3 = isEs3,
                fboBroken = fboBroken,
                depthTexAvailable = isDepthTexReady,
                batterySaverEnabled = false,
                cameraNear = cameraNear,
                cameraFar = cameraFar,
                cameraTargetDistanceMeters = cameraTargetDistanceMeters,
                isHdrColorTargetActive = isHdrColorTargetActive,
                ssaoQuality = ssaoQuality,
                ssaoTargetsAvailable = isSsaoReady,
                ssrEnabled = ssrEnabled,
                ssrTargetsAvailable = isSsrReady,
                adaptiveExposureEnabled = adaptiveExposureEnabled,
                adaptiveExposureEv = adaptiveExposureEv,
                referenceGrade = referenceGrade,
                splitWipeEnabled = splitWipeEnabled,
                splitWipeRatio = splitWipeRatio,
                visionSphereEnabled = visionSphereEnabled && visionSphere.active,
                visionSphereDepthAvailable = isSceneDepthTexAllocated,
                allowOptionalPost = allowOptionalPost,
            )
        val halfW = (fboWidth / 2).coerceAtLeast(1)
        val halfH = (fboHeight / 2).coerceAtLeast(1)

        glDisable(GLES20.GL_DEPTH_TEST)
        glDepthMask(false)
        glDisable(GLES20.GL_BLEND)
        glDisable(GLES20.GL_CULL_FACE)
        program.use()

        val uScene = program.uniform("uSceneTex")
        val uBloom = program.uniform("uBloomTex")
        val uDepth = program.uniform("uDepthTex")
        val uDof = program.uniform("uDofTex")
        val uFlare = program.uniform("uFlareTex")
        val uSsao = program.uniform("uSsaoTex")
        val uSsr = program.uniform("uSsrTex")
        val uMaterialMask = program.uniform("uMaterialMaskTex")
        val uTexel = program.uniform("uTexelSize")
        val uMode = program.uniform("uPassMode")
        val uThresh = program.uniform("uBloomThreshold")
        val uStrength = program.uniform("uBloomStrength")
        val uExp = program.uniform("uExposure")

        val bloomReady =
            bloomFbosAllocated &&
                bloomLevelCount > 0 &&
                bloomFbos.size >= bloomLevelCount &&
                bloomTextures.size >= bloomLevelCount &&
                bloomWidths.size >= bloomLevelCount &&
                bloomHeights.size >= bloomLevelCount &&
                bloomFbos[0] != 0 &&
                bloomTextures[0] != 0
        val runBloom = uniforms.bloomActive && bloomReady
        val appliedBloomStrength = if (runBloom) uniforms.bloomStrength else 0f
        val runLensFlare = runBloom && uniforms.bloomLensFlare
        val runRefLensFlare = runBloom && uniforms.refBloomLensFlare
        val runDof = uniforms.dofActive || uniforms.refDofActive
        val runSsao = uniforms.ssaoActive && isSsaoReady
        val runSsr = uniforms.ssrActive && isSsrReady
        val runVisionSphere = uniforms.visionSphereActive && isSceneDepthTexAllocated
        val depthSampled = runDof || runSsao || runSsr || runVisionSphere

        val clampedFov = fovDegrees.coerceIn(20f, 120f)
        val tanHalfFov = tan(Math.toRadians(clampedFov.toDouble() * 0.5)).toFloat()
        val safeAspect = aspect.coerceIn(0.25f, 4.0f)

        glUniform1f(uThresh, uniforms.bloomThreshold)
        glUniform1f(uStrength, appliedBloomStrength)
        glUniform1f(program.uniform("uBloomLensFlare"), if (runLensFlare) 1f else 0f)
        glUniform1f(program.uniform("uHdrInput"), if (uniforms.hdrInputActive) 1f else 0f)
        glUniform1f(uExp, uniforms.baseExposure)
        glUniform1i(program.uniform("uToneMapper"), uniforms.toneMapperId)
        glUniform1f(program.uniform("uGradeExposureEv"), uniforms.gradeExposureEv)
        glUniform1f(program.uniform("uAdaptiveExposureEv"), uniforms.adaptiveExposureEv)
        glUniform1f(program.uniform("uContrast"), uniforms.contrast)
        glUniform1f(program.uniform("uSaturation"), uniforms.saturation)
        glUniform2f(program.uniform("uWhiteBalance"), uniforms.temperature, uniforms.tint)
        glUniform4fv(program.uniform("uShadowsBalance"), 1, uniforms.shadowsBalance, 0)
        glUniform4fv(program.uniform("uMidtonesBalance"), 1, uniforms.midtonesBalance, 0)
        glUniform4fv(program.uniform("uHighlightsBalance"), 1, uniforms.highlightsBalance, 0)
        glUniform4fv(program.uniform("uThreeWayRanges"), 1, uniforms.threeWayRanges, 0)
        glUniform4f(
            program.uniform("uVignetteParams"),
            uniforms.vignetteMidPoint,
            uniforms.vignetteRoundness,
            uniforms.vignetteFeather,
            if (uniforms.vignetteEnabled) 1f else 0f,
        )
        glUniform1f(program.uniform("uDofEnabled"), if (uniforms.dofActive) 1f else 0f)
        glUniform1f(program.uniform("uDofFocusDistance"), uniforms.dofFocusDistanceMeters)
        glUniform1f(program.uniform("uDofCocScale"), uniforms.dofCocScale)
        glUniform2f(program.uniform("uCameraNearFar"), uniforms.cameraNear, uniforms.cameraFar)
        glUniform2f(program.uniform("uProjScale"), tanHalfFov * safeAspect, tanHalfFov)
        glUniform1f(program.uniform("uSsaoEnabled"), if (runSsao) 1f else 0f)
        glUniform4f(
            program.uniform("uSsaoParams"),
            uniforms.ssaoSampleCount.toFloat(),
            uniforms.ssaoRadius,
            uniforms.ssaoIntensity,
            uniforms.ssaoBias,
        )
        glUniform1f(program.uniform("uSsrEnabled"), if (runSsr) 1f else 0f)
        glUniform1f(program.uniform("uSsrStrength"), if (runSsr) uniforms.ssrStrength else 0f)
        glUniform1f(program.uniform("uSsrHdrTarget"), if (activeSsrTarget.isHdrFloat) 1f else 0f)
        glUniform4f(
            program.uniform("uSplitWipeParams"),
            if (uniforms.splitWipeEnabled) 1f else 0f,
            uniforms.splitWipeRatio,
            if (uniforms.refDofActive) 1f else 0f,
            if (runRefLensFlare) 1f else 0f,
        )
        glUniform1i(program.uniform("uRefToneMapper"), uniforms.refToneMapperId)
        glUniform1f(program.uniform("uRefGradeExposureEv"), uniforms.refGradeExposureEv)
        glUniform1f(program.uniform("uRefContrast"), uniforms.refContrast)
        glUniform1f(program.uniform("uRefSaturation"), uniforms.refSaturation)
        glUniform2f(program.uniform("uRefWhiteBalance"), uniforms.refTemperature, uniforms.refTint)
        glUniform4fv(program.uniform("uRefShadowsBalance"), 1, uniforms.refShadowsBalance, 0)
        glUniform4fv(program.uniform("uRefMidtonesBalance"), 1, uniforms.refMidtonesBalance, 0)
        glUniform4fv(program.uniform("uRefHighlightsBalance"), 1, uniforms.refHighlightsBalance, 0)
        glUniform4fv(program.uniform("uRefThreeWayRanges"), 1, uniforms.refThreeWayRanges, 0)
        glUniform4f(
            program.uniform("uRefVignetteParams"),
            uniforms.refVignetteMidPoint,
            uniforms.refVignetteRoundness,
            uniforms.refVignetteFeather,
            if (uniforms.refVignetteEnabled) 1f else 0f,
        )
        glUniform1f(program.uniform("uVisionSphereEnabled"), if (runVisionSphere) 1f else 0f)
        glUniform4f(
            program.uniform("uVisionSphereParams"),
            visionSphere.distMinMeters,
            visionSphere.distMaxMeters,
            visionSphere.valueMin,
            visionSphere.valueMax,
        )
        glUniform4f(
            program.uniform("uVisionSphereTintMode"),
            visionSphere.tintRed,
            visionSphere.tintGreen,
            visionSphere.tintBlue,
            visionSphere.mode.toFloat(),
        )
        glUniform3f(
            program.uniform("uVisionSphereOriginView"),
            visionSphereOriginView[0],
            visionSphereOriginView[1],
            visionSphereOriginView[2],
        )

        // Discard sceneFbo depth before switching framebuffers when no depth-driven pass will sample sceneDepthTex.
        invalidateFramebuffer(
            GLES20.GL_FRAMEBUFFER,
            GlesFramebufferInvalidationPolicy.scenePreCompositeAttachments(
                isEs3 = isEs3,
                dofActive = runDof,
                ssaoActive = runSsao,
                ssrActive = runSsr,
                visionSphereActive = runVisionSphere,
            ),
        )
        val transientColor = GlesFramebufferInvalidationPolicy.transientColorAttachments(isEs3)

        // Redirect secondary post samplers to GL_TEXTURE0 before intermediate passes so no pass
        // creates a framebuffer feedback loop with stale bindings from a previous frame.
        glUniform1i(uDof, 0)
        glUniform1i(uFlare, 0)
        glUniform1i(uSsao, 0)
        glUniform1i(uSsr, 0)
        glUniform1i(uMaterialMask, 0)

        if (runBloom) {
            val (anamorphicScaleX, anamorphicScaleY) =
                resolveBloomAnamorphicStepScale(uniforms.bloomAnamorphism)

            // Pass 0: Karis-weighted bright-pass extract + Dual-Kawase downsample (sceneColorTex -> bloomFbos[0])
            glBindFramebuffer(GLES20.GL_FRAMEBUFFER, bloomFbos[0])
            glViewport(0, 0, bloomWidths[0], bloomHeights[0])
            glActiveTexture(GLES20.GL_TEXTURE0)
            glBindTexture(GLES20.GL_TEXTURE_2D, sceneColorTex)
            glUniform1i(uScene, 0)
            glUniform1i(uBloom, 0)
            GLES20.glUniform2f(
                uTexel,
                anamorphicScaleX / fboWidth.coerceAtLeast(1),
                anamorphicScaleY / fboHeight.coerceAtLeast(1),
            )
            glUniform1i(uMode, 0)
            drawQuad(program, counters)

            // Pass 1: Dual-Kawase downsample chain (bloomTextures[i - 1] -> bloomFbos[i])
            for (i in 1 until bloomLevelCount) {
                glBindFramebuffer(GLES20.GL_FRAMEBUFFER, bloomFbos[i])
                glViewport(0, 0, bloomWidths[i], bloomHeights[i])
                glActiveTexture(GLES20.GL_TEXTURE0)
                glBindTexture(GLES20.GL_TEXTURE_2D, bloomTextures[i - 1])
                glUniform1i(uScene, 0)
                GLES20.glUniform2f(
                    uTexel,
                    anamorphicScaleX / bloomWidths[i - 1].coerceAtLeast(1),
                    anamorphicScaleY / bloomHeights[i - 1].coerceAtLeast(1),
                )
                glUniform1i(uMode, 1)
                drawQuad(program, counters)
            }

            // Pass 5: Dual-Kawase additive upsample chain (bloomTextures[i] -> bloomFbos[i - 1])
            if (bloomLevelCount > 1) {
                GLES20.glEnable(GLES20.GL_BLEND)
                GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE)
                for (i in bloomLevelCount - 1 downTo 1) {
                    val dstLevel = i - 1
                    glBindFramebuffer(GLES20.GL_FRAMEBUFFER, bloomFbos[dstLevel])
                    glViewport(0, 0, bloomWidths[dstLevel], bloomHeights[dstLevel])
                    glActiveTexture(GLES20.GL_TEXTURE0)
                    glBindTexture(GLES20.GL_TEXTURE_2D, bloomTextures[i])
                    glUniform1i(uScene, 0)
                    GLES20.glUniform2f(
                        uTexel,
                        anamorphicScaleX / bloomWidths[i].coerceAtLeast(1),
                        anamorphicScaleY / bloomHeights[i].coerceAtLeast(1),
                    )
                    glUniform1i(uMode, 5)
                    drawQuad(program, counters)

                    // Keep the lowest mip alive until Pass 2 finishes sampling it for lens flare.
                    val keepForFlare = (runLensFlare || runRefLensFlare) && i == bloomLevelCount - 1
                    if (isEs3 && !keepForFlare) {
                        GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, bloomFbos[i])
                        invalidateFramebuffer(GLES30.GL_READ_FRAMEBUFFER, transientColor)
                    }
                }
                GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
                GLES20.glDisable(GLES20.GL_BLEND)
            }
        }

        if (depthSampled) {
            glActiveTexture(GLES20.GL_TEXTURE2)
            glBindTexture(GLES20.GL_TEXTURE_2D, sceneDepthTex)
            glUniform1i(uDepth, 2)
        }

        if (runSsao) {
            // Pass 6: Half-resolution depth-only SSAO occlusion (sceneDepthTex -> ssaoFboA)
            glBindFramebuffer(GLES20.GL_FRAMEBUFFER, ssaoFboA)
            glViewport(0, 0, halfW, halfH)
            glActiveTexture(GLES20.GL_TEXTURE0)
            glBindTexture(GLES20.GL_TEXTURE_2D, sceneColorTex)
            glUniform1i(uScene, 0)
            GLES20.glUniform2f(uTexel, 1f / fboWidth.coerceAtLeast(1), 1f / fboHeight.coerceAtLeast(1))
            glUniform1i(uMode, 6)
            drawQuad(program, counters)

            // Pass 7a: Horizontal depth-aware separable bilateral blur (ssaoTexA -> ssaoFboB)
            glBindFramebuffer(GLES20.GL_FRAMEBUFFER, ssaoFboB)
            glViewport(0, 0, halfW, halfH)
            glActiveTexture(GLES20.GL_TEXTURE0)
            glBindTexture(GLES20.GL_TEXTURE_2D, ssaoTexA)
            glUniform1i(uScene, 0)
            GLES20.glUniform2f(uTexel, 1f / halfW, 0f)
            glUniform1i(uMode, 7)
            drawQuad(program, counters)

            // Pass 7b: Vertical depth-aware separable bilateral blur (ssaoTexB -> ssaoFboA)
            glBindFramebuffer(GLES20.GL_FRAMEBUFFER, ssaoFboA)
            invalidateFramebuffer(GLES20.GL_FRAMEBUFFER, transientColor)
            glViewport(0, 0, halfW, halfH)
            glActiveTexture(GLES20.GL_TEXTURE0)
            glBindTexture(GLES20.GL_TEXTURE_2D, ssaoTexB)
            glUniform1i(uScene, 0)
            GLES20.glUniform2f(uTexel, 0f, 1f / halfH)
            glUniform1i(uMode, 7)
            drawQuad(program, counters)

            if (isEs3) {
                GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, ssaoFboB)
                invalidateFramebuffer(GLES30.GL_READ_FRAMEBUFFER, transientColor)
            }
        }

        if (runSsr) {
            // Pass 8: Half-resolution ES 3.0 screen-space reflections (sceneColorTex + sceneMaterialTex + sceneDepthTex -> ssrFbo)
            glBindFramebuffer(GLES20.GL_FRAMEBUFFER, ssrFbo)
            glViewport(0, 0, halfW, halfH)
            glActiveTexture(GLES20.GL_TEXTURE0)
            glBindTexture(GLES20.GL_TEXTURE_2D, sceneColorTex)
            glUniform1i(uScene, 0)
            glActiveTexture(GLES20.GL_TEXTURE1)
            glBindTexture(GLES20.GL_TEXTURE_2D, sceneMaterialTex)
            glUniform1i(uMaterialMask, 1)
            GLES20.glUniform2f(uTexel, 1f / fboWidth.coerceAtLeast(1), 1f / fboHeight.coerceAtLeast(1))
            glUniform1i(uMode, 8)
            drawQuad(program, counters)

            if (isEs3 && sceneFbo != 0 && isMaterialMaskReady) {
                GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, sceneFbo)
                invalidateFramebuffer(
                    GLES30.GL_READ_FRAMEBUFFER,
                    GlesFramebufferInvalidationPolicy.scenePostSsrAttachments(
                        isEs3 = isEs3,
                        materialMaskActive = true,
                    ),
                )
            }
        }

        if (runDof) {
            // Pass 3: Horizontal depth-aware separable DoF bokeh blur (sceneColorTex + SSAO + SSR -> dofFboA)
            glBindFramebuffer(GLES20.GL_FRAMEBUFFER, dofFboA)
            glViewport(0, 0, halfW, halfH)
            glActiveTexture(GLES20.GL_TEXTURE0)
            glBindTexture(GLES20.GL_TEXTURE_2D, sceneColorTex)
            glUniform1i(uScene, 0)
            glActiveTexture(GLES20.GL_TEXTURE5)
            glBindTexture(GLES20.GL_TEXTURE_2D, if (runSsao) ssaoTexA else sceneColorTex)
            glUniform1i(uSsao, 5)
            glActiveTexture(GLES20.GL_TEXTURE6)
            glBindTexture(GLES20.GL_TEXTURE_2D, if (runSsr) ssrTex else sceneColorTex)
            glUniform1i(uSsr, 6)
            GLES20.glUniform2f(uTexel, 1.4f / halfW, 0f)
            glUniform1i(uMode, 3)
            drawQuad(program, counters)

            // Pass 4: Vertical depth-aware separable DoF bokeh blur (dofTexA -> dofFboB)
            glBindFramebuffer(GLES20.GL_FRAMEBUFFER, dofFboB)
            glViewport(0, 0, halfW, halfH)
            glActiveTexture(GLES20.GL_TEXTURE0)
            glBindTexture(GLES20.GL_TEXTURE_2D, dofTexA)
            glUniform1i(uScene, 0)
            GLES20.glUniform2f(uTexel, 0f, 1.4f / halfH)
            glUniform1i(uMode, 4)
            drawQuad(program, counters)

            if (isEs3) {
                GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, dofFboA)
                invalidateFramebuffer(GLES30.GL_READ_FRAMEBUFFER, transientColor)
            }
        }

        // Pass 2: Final composite + SSAO + SSR + DoF + bloom/flare + cinematic grading + vignette
        // Writes to full-resolution post-tonemap intermediate `fxaaLdrFbo` when FXAA is active,
        // otherwise writes directly onto default framebuffer (0).
        val runFxaa = fxaaEnabled && !wasMsaa && isFxaaLdrReady
        val compositeTargetFbo = if (runFxaa) fxaaLdrFbo else 0
        val compositeW = if (runFxaa) fboWidth.coerceAtLeast(1) else dstW
        val compositeH = if (runFxaa) fboHeight.coerceAtLeast(1) else dstH
        glBindFramebuffer(GLES20.GL_FRAMEBUFFER, compositeTargetFbo)
        glViewport(0, 0, compositeW, compositeH)
        glActiveTexture(GLES20.GL_TEXTURE0)
        glBindTexture(GLES20.GL_TEXTURE_2D, sceneColorTex)
        glUniform1i(uScene, 0)
        glActiveTexture(GLES20.GL_TEXTURE1)
        glBindTexture(GLES20.GL_TEXTURE_2D, if (runBloom) bloomTextures[0] else sceneColorTex)
        glUniform1i(uBloom, 1)
        glActiveTexture(GLES20.GL_TEXTURE2)
        glBindTexture(GLES20.GL_TEXTURE_2D, if (depthSampled) sceneDepthTex else sceneColorTex)
        glUniform1i(uDepth, 2)
        glActiveTexture(GLES20.GL_TEXTURE3)
        glBindTexture(GLES20.GL_TEXTURE_2D, if (runDof) dofTexB else sceneColorTex)
        glUniform1i(uDof, 3)
        glActiveTexture(GLES20.GL_TEXTURE4)
        glBindTexture(
            GLES20.GL_TEXTURE_2D,
            if (runLensFlare || runRefLensFlare) bloomTextures[bloomLevelCount - 1] else sceneColorTex,
        )
        glUniform1i(uFlare, 4)
        glActiveTexture(GLES20.GL_TEXTURE5)
        glBindTexture(GLES20.GL_TEXTURE_2D, if (runSsao) ssaoTexA else sceneColorTex)
        glUniform1i(uSsao, 5)
        glActiveTexture(GLES20.GL_TEXTURE6)
        glBindTexture(GLES20.GL_TEXTURE_2D, if (runSsr) ssrTex else sceneColorTex)
        glUniform1i(uSsr, 6)
        glUniform2f(uTexel, 1f / compositeW, 1f / compositeH)
        glUniform1i(uMode, 2)
        drawQuad(program, counters)

        if (runFxaa) {
            // Pass 9: FXAA luminance edge-smoothing on post-tonemap perceptual sRGB output -> framebuffer 0.
            glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            glViewport(0, 0, dstW, dstH)
            glActiveTexture(GLES20.GL_TEXTURE0)
            glBindTexture(GLES20.GL_TEXTURE_2D, fxaaLdrTex)
            glUniform1i(uScene, 0)
            glUniform2f(uTexel, 1f / compositeW, 1f / compositeH)
            glUniform1i(uMode, PASS_MODE_FXAA)
            drawQuad(program, counters)
        }

        lastCompositeExecuted = true
        lastBloomExecuted = runBloom
        lastAppliedBloomStrength = appliedBloomStrength
        lastBloomLevels = if (runBloom) bloomLevelCount else 0

        if (isEs3) {
            if (runFxaa && fxaaLdrFbo != 0) {
                GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, fxaaLdrFbo)
                invalidateFramebuffer(GLES30.GL_READ_FRAMEBUFFER, transientColor)
            }
            if (runBloom) {
                GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, bloomFbos[0])
                invalidateFramebuffer(GLES30.GL_READ_FRAMEBUFFER, transientColor)
                if ((runLensFlare || runRefLensFlare) && bloomLevelCount > 1) {
                    GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, bloomFbos[bloomLevelCount - 1])
                    invalidateFramebuffer(GLES30.GL_READ_FRAMEBUFFER, transientColor)
                }
            }
            if (runSsao) {
                GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, ssaoFboA)
                invalidateFramebuffer(GLES30.GL_READ_FRAMEBUFFER, transientColor)
            }
            if (runSsr) {
                GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, ssrFbo)
                invalidateFramebuffer(GLES30.GL_READ_FRAMEBUFFER, transientColor)
            }
            if (runDof) {
                GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, dofFboB)
                invalidateFramebuffer(GLES30.GL_READ_FRAMEBUFFER, transientColor)
            }
            if (sceneFbo != 0) {
                GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, sceneFbo)
                invalidateFramebuffer(
                    GLES30.GL_READ_FRAMEBUFFER,
                    GlesFramebufferInvalidationPolicy.scenePostCompositeAttachments(
                        isEs3 = isEs3,
                        dofActive = runDof,
                        ssaoActive = runSsao,
                        ssrActive = runSsr,
                        visionSphereActive = runVisionSphere,
                    ),
                )
            }
            GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, 0)
        }

        // Unbind post-process texture units before returning so FBO attachments do not leak across frames.
        glActiveTexture(GLES20.GL_TEXTURE6)
        glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        glActiveTexture(GLES20.GL_TEXTURE5)
        glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        glActiveTexture(GLES20.GL_TEXTURE4)
        glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        glActiveTexture(GLES20.GL_TEXTURE3)
        glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        glActiveTexture(GLES20.GL_TEXTURE2)
        glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        glActiveTexture(GLES20.GL_TEXTURE1)
        glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        glActiveTexture(GLES20.GL_TEXTURE0)
        glEnable(GLES20.GL_CULL_FACE)
        glDepthMask(true)
        glEnable(GLES20.GL_DEPTH_TEST)
    }

    private fun invalidateFramebuffer(
        target: Int,
        attachments: IntArray,
    ) {
        if (!isEs3 || attachments.isEmpty()) return
        GLES30.glInvalidateFramebuffer(target, attachments.size, attachments, 0)
    }

    private fun drawQuad(
        program: GlesProgram,
        counters: GlesFrameCounters? = null,
    ) {
        val locPos = program.attrib("aPosition")
        val locUv = program.attrib("aUv")
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, quadVbo)
        if (locPos >= 0) {
            GLES20.glEnableVertexAttribArray(locPos)
            GLES20.glVertexAttribPointer(locPos, 2, GLES20.GL_FLOAT, false, 16, 0)
        }
        if (locUv >= 0) {
            GLES20.glEnableVertexAttribArray(locUv)
            GLES20.glVertexAttribPointer(locUv, 2, GLES20.GL_FLOAT, false, 16, 8)
        }
        glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        counters?.recordQuad()
        if (locPos >= 0) GLES20.glDisableVertexAttribArray(locPos)
        if (locUv >= 0) GLES20.glDisableVertexAttribArray(locUv)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
    }

    /**
     * Release all offscreen scene, bloom, DoF, SSAO, SSR, and water refraction framebuffers and
     * textures to reclaim VRAM while keeping [quadVbo] alive for lazy reallocation on the next
     * offscreen [beginScenePass].
     * Must be called while the EGL context is current.
     */
    fun releaseTargets() {
        destroyFbos()
        dofFboUnsupported = false
        godRaysFboUnsupported = false
        msaaUnsupported = false
        hdrMsaaUnsupported = false
        fxaaLdrUnsupported = false
    }

    internal fun resetFbosForAllocator() {
        destroyFbos()
    }

    private fun destroyFbos() {
        destroyMsaaFbo()
        destroyFxaaLdrFbo()
        destroyBloomFbos()
        destroyDofFbos()
        destroySsaoFbos()
        destroySsrFbo()
        destroyRefractionFbo()
        destroyGodRaysFbo()
        if (sceneFbo != 0) GLES20.glDeleteFramebuffers(1, intArrayOf(sceneFbo), 0)
        val texs = intArrayOf(sceneColorTex, sceneMaterialTex, sceneDepthTex).filter { it != 0 }.toIntArray()
        if (texs.isNotEmpty()) GLES20.glDeleteTextures(texs.size, texs, 0)
        if (sceneDepthRb != 0) GLES20.glDeleteRenderbuffers(1, intArrayOf(sceneDepthRb), 0)
        sceneFbo = 0
        sceneColorTex = 0
        sceneMaterialTex = 0
        sceneDepthTex = 0
        sceneDepthRb = 0
        sceneDepthBytesPerPixel = 0
        lastDepthTexBytesPerPixel = 0
        depthTexAllocated = false
        materialMaskAllocated = false
        allocatedHdrRequested = false
        activeOffscreen = false
        activeMsaa = false
        clearLastCompositeTelemetry()
        activeColorTarget =
            if (isEs3) GlesOffscreenFormatPolicy.SPEC_RGBA8 else GlesOffscreenFormatPolicy.SPEC_RGBA_ES2
        activeMaterialMaskTarget = GlesOffscreenFormatPolicy.SPEC_RG8
        fboWidth = 0
        fboHeight = 0
    }

    private fun clearLastCompositeTelemetry() {
        lastCompositeExecuted = false
        lastBloomExecuted = false
        lastAppliedBloomStrength = 0f
        lastBloomLevels = 0
    }

    fun destroy() {
        destroyFbos()
        dofFboUnsupported = false
        godRaysFboUnsupported = false
        msaaUnsupported = false
        hdrMsaaUnsupported = false
        fxaaLdrUnsupported = false
        if (quadVbo != 0) {
            GLES20.glDeleteBuffers(1, intArrayOf(quadVbo), 0)
            quadVbo = 0
        }
    }

    companion object {
        const val GL_CONTEXT_LOST: Int = 0x0507
        const val MAX_BLOOM_MIP_LEVELS: Int = 4
        const val MIN_BLOOM_MIP_EXTENT: Int = 2
        const val PASS_MODE_FXAA: Int = 9
        private val ZERO_VEC3: FloatArray = floatArrayOf(0f, 0f, 0f)

        /** Transforms the active vision sphere origin into camera view space (`(0,0,0)` for camera-eye origin). */
        fun resolveVisionSphereOriginView(
            sphere: RlvaVisionSphereState,
            viewMatrix: FloatArray,
            avatarHeadWorld: Vec3,
            out: FloatArray = FloatArray(3),
        ): FloatArray {
            if (!sphere.active || sphere.origin == RlvaVisionSphereState.ORIGIN_CAMERA || viewMatrix.size < 16) {
                out[0] = 0f
                out[1] = 0f
                out[2] = 0f
                return out
            }
            val x = avatarHeadWorld.x
            val y = avatarHeadWorld.y
            val z = avatarHeadWorld.z
            out[0] = viewMatrix[0] * x + viewMatrix[4] * y + viewMatrix[8] * z + viewMatrix[12]
            out[1] = viewMatrix[1] * x + viewMatrix[5] * y + viewMatrix[9] * z + viewMatrix[13]
            out[2] = viewMatrix[2] * x + viewMatrix[6] * y + viewMatrix[10] * z + viewMatrix[14]
            return out
        }

        /** Fullscreen quad VBO size: 4 vertices * (pos2f + uv2f) * 4 bytes = 64 bytes. */
        const val QUAD_VBO_BYTES: Long = 16L * 4L

        /**
         * Pure-Kotlin byte calculation for all live offscreen attachments owned by [GlesPostBloomPass].
         */
        fun computeAllocatedTargetBytes(
            fboWidth: Int,
            fboHeight: Int,
            hasSceneColor: Boolean,
            colorBytesPerPixel: Int,
            hasSceneDepth: Boolean,
            sceneDepthBytesPerPixel: Int,
            bloomPixels: Long = 0L,
            bloomTargetCount: Int = 0,
            dofTargetCount: Int = 0,
            refractWidth: Int = 0,
            refractHeight: Int = 0,
            hasRefractColor: Boolean = false,
            hasRefractDepth: Boolean = false,
            refractDepthBytesPerPixel: Int = 0,
            ssaoTargetCount: Int = 0,
            hasSsrTarget: Boolean = false,
            ssrBytesPerPixel: Int = 0,
            hasMaterialMask: Boolean = false,
            materialMaskBytesPerPixel: Int = 0,
            godRaysWidth: Int = 0,
            godRaysHeight: Int = 0,
            hasGodRaysColor: Boolean = false,
            msaaSamples: Int = 0,
            hasMsaaColor: Boolean = false,
            msaaColorBytesPerPixel: Int = 0,
            hasMsaaDepth: Boolean = false,
            msaaDepthBytesPerPixel: Int = 0,
            hasFxaaLdrColor: Boolean = false,
        ): Long = GlesPostBloomPlanner.computeAllocatedTargetBytes(
            fboWidth = fboWidth,
            fboHeight = fboHeight,
            hasSceneColor = hasSceneColor,
            colorBytesPerPixel = colorBytesPerPixel,
            hasSceneDepth = hasSceneDepth,
            sceneDepthBytesPerPixel = sceneDepthBytesPerPixel,
            bloomPixels = bloomPixels,
            bloomTargetCount = bloomTargetCount,
            dofTargetCount = dofTargetCount,
            refractWidth = refractWidth,
            refractHeight = refractHeight,
            hasRefractColor = hasRefractColor,
            hasRefractDepth = hasRefractDepth,
            refractDepthBytesPerPixel = refractDepthBytesPerPixel,
            ssaoTargetCount = ssaoTargetCount,
            hasSsrTarget = hasSsrTarget,
            ssrBytesPerPixel = ssrBytesPerPixel,
            hasMaterialMask = hasMaterialMask,
            materialMaskBytesPerPixel = materialMaskBytesPerPixel,
            godRaysWidth = godRaysWidth,
            godRaysHeight = godRaysHeight,
            hasGodRaysColor = hasGodRaysColor,
            msaaSamples = msaaSamples,
            hasMsaaColor = hasMsaaColor,
            msaaColorBytesPerPixel = msaaColorBytesPerPixel,
            hasMsaaDepth = hasMsaaDepth,
            msaaDepthBytesPerPixel = msaaDepthBytesPerPixel,
            hasFxaaLdrColor = hasFxaaLdrColor,
        )

        const val TONE_MAPPER_NEUTRAL: Int = 0
        const val TONE_MAPPER_ACES: Int = 1
        const val TONE_MAPPER_FILMIC: Int = 2
        const val TONE_MAPPER_LINEAR: Int = 3
        const val TONE_MAPPER_AGX: Int = 4
        const val TONE_MAPPER_AGX_PUNCHY: Int = 5
        const val TONE_MAPPER_AGX_GOLDEN: Int = 6
        const val TONE_MAPPER_PBR_NEUTRAL: Int = 7

        /**
         * Plans the Dual-Kawase bloom mip pyramid (`1/2`, `1/4`, `1/8`, `1/16`) from [sceneWidth] x
         * [sceneHeight], capping depth dynamically so every mip target is at least `2x2` pixels.
         */
        fun resolveBloomPyramid(
            sceneWidth: Int,
            sceneHeight: Int,
            maxLevels: Int = MAX_BLOOM_MIP_LEVELS,
        ): List<GlesBloomMipLevel> = GlesPostBloomPlanner.resolveBloomPyramid(sceneWidth, sceneHeight, maxLevels)

        /**
         * Resolves area-preserving horizontal and vertical texel step multipliers from
         * [bloomAnamorphism] (`scaleX / scaleY == clampedAnamorphism`, `scaleX * scaleY == 1`).
         */
        fun resolveBloomAnamorphicStepScale(bloomAnamorphism: Float): Pair<Float, Float> = GlesPostBloomPlanner.resolveBloomAnamorphicStepScale(bloomAnamorphism)

        /**
         * Drains up to [maxIterations] pre-existing GL error flags before probing an offscreen FBO
         * attachment format so a lost or detached EGL context cannot spin forever.
         *
         * Returns `true` once [getError] reaches [glNoError], or `false` immediately on
         * [glContextLost] (`0x0507`) or if errors persist past [maxIterations].
         */
        fun drainGlErrors(
            glNoError: Int = GLES20.GL_NO_ERROR,
            glContextLost: Int = GL_CONTEXT_LOST,
            maxIterations: Int = MAX_GL_ERROR_DRAIN_ITERATIONS,
            getError: () -> Int = GLES20::glGetError,
        ): Boolean = GlesPostBloomPlanner.drainGlErrors(glNoError, glContextLost, maxIterations, getError)

        fun toneMapperId(curve: ToneMapperCurve): Int = GlesPostBloomPlanner.toneMapperId(curve)

        fun resolvePostCompositeActive(
            usingOffscreen: Boolean,
            wantOffscreenPost: Boolean,
            isHdrColorTargetActive: Boolean = true,
        ): Boolean = GlesPostBloomPlanner.resolvePostCompositeActive(
            usingOffscreen = usingOffscreen,
            wantOffscreenPost = wantOffscreenPost,
            isHdrColorTargetActive = isHdrColorTargetActive,
        )

        fun resolveSceneColorSpace(
            usePostComposite: Boolean,
            isHdrColorTargetActive: Boolean = true,
        ): GlesSceneColorSpaceMode = GlesPostBloomPlanner.resolveSceneColorSpace(
            usePostComposite = usePostComposite,
            isHdrColorTargetActive = isHdrColorTargetActive,
        )

        fun needsSceneFboReallocation(
            hasSceneFbo: Boolean,
            allocatedWidth: Int,
            allocatedHeight: Int,
            allocatedHdrRequested: Boolean,
            depthTexAllocated: Boolean,
            plan: GlesOffscreenAllocationPlan,
            isHdrColorTargetActive: Boolean = true,
            materialMaskAllocated: Boolean = false,
            hasMsaaFbo: Boolean = false,
            allocatedMsaaSamples: Int = 0,
        ): Boolean = GlesPostBloomPlanner.needsSceneFboReallocation(
            hasSceneFbo = hasSceneFbo,
            allocatedWidth = allocatedWidth,
            allocatedHeight = allocatedHeight,
            allocatedHdrRequested = allocatedHdrRequested,
            depthTexAllocated = depthTexAllocated,
            plan = plan,
            isHdrColorTargetActive = isHdrColorTargetActive,
            materialMaskAllocated = materialMaskAllocated,
            hasMsaaFbo = hasMsaaFbo,
            allocatedMsaaSamples = allocatedMsaaSamples,
        )

        const val DEFAULT_SSR_STRENGTH: Float = 0.36f

        fun resolveSsaoParams(quality: SsaoQuality): GlesSsaoParams = GlesPostBloomPlanner.resolveSsaoParams(quality)

        fun resolveAllocationPlan(
            isEs3: Boolean,
            fboBroken: Boolean,
            sceneWidth: Int,
            sceneHeight: Int,
            wantOffscreenScene: Boolean,
            wantBloom: Boolean,
            wantDofDepth: Boolean,
            depthTexUnsupported: Boolean = false,
            preferHdrColorTarget: Boolean = true,
            wantWaterRefraction: Boolean = false,
            wantSsao: Boolean = false,
            wantSsr: Boolean = false,
            wantParticleDepthSnapshot: Boolean = false,
            wantVisionSphereDepth: Boolean = false,
            wantMsaaSamples: Int = 0,
            msaaUnsupported: Boolean = false,
            hdrMsaaUnsupported: Boolean = false,
            wantFxaaLdrTarget: Boolean = false,
            fxaaLdrUnsupported: Boolean = false,
            needSceneResolveTarget: Boolean = true,
        ): GlesOffscreenAllocationPlan = GlesPostBloomPlanner.resolveAllocationPlan(
            isEs3 = isEs3,
            fboBroken = fboBroken,
            sceneWidth = sceneWidth,
            sceneHeight = sceneHeight,
            wantOffscreenScene = wantOffscreenScene,
            wantBloom = wantBloom,
            wantDofDepth = wantDofDepth,
            depthTexUnsupported = depthTexUnsupported,
            preferHdrColorTarget = preferHdrColorTarget,
            wantWaterRefraction = wantWaterRefraction,
            wantSsao = wantSsao,
            wantSsr = wantSsr,
            wantParticleDepthSnapshot = wantParticleDepthSnapshot,
            wantVisionSphereDepth = wantVisionSphereDepth,
            wantMsaaSamples = wantMsaaSamples,
            msaaUnsupported = msaaUnsupported,
            hdrMsaaUnsupported = hdrMsaaUnsupported,
            wantFxaaLdrTarget = wantFxaaLdrTarget,
            fxaaLdrUnsupported = fxaaLdrUnsupported,
            needSceneResolveTarget = needSceneResolveTarget,
        )

        fun resolveUniforms(
            frame: AuroraAtmosphereFrame,
            grade: ResolvedCinematicGrade,
            isEs3: Boolean,
            fboBroken: Boolean = false,
            depthTexAvailable: Boolean = isEs3 && !fboBroken,
            batterySaverEnabled: Boolean = false,
            cameraNear: Float = 0.25f,
            cameraFar: Float = 512f,
            cameraTargetDistanceMeters: Float? = null,
            isHdrColorTargetActive: Boolean = true,
            ssaoQuality: SsaoQuality = SsaoQuality.OFF,
            ssaoTargetsAvailable: Boolean = depthTexAvailable,
            ssrEnabled: Boolean = false,
            ssrTargetsAvailable: Boolean = depthTexAvailable,
            adaptiveExposureEnabled: Boolean = false,
            adaptiveExposureEv: Float = 0f,
            referenceGrade: ResolvedCinematicGrade? = null,
            splitWipeEnabled: Boolean = false,
            splitWipeRatio: Float = CinematicLook.DEFAULT_SPLIT_WIPE_RATIO,
            visionSphereEnabled: Boolean = false,
            visionSphereDepthAvailable: Boolean = depthTexAvailable,
            allowOptionalPost: Boolean = true,
        ): GlesPostProcessUniforms = GlesPostBloomPlanner.resolveUniforms(
            frame = frame,
            grade = grade,
            isEs3 = isEs3,
            fboBroken = fboBroken,
            depthTexAvailable = depthTexAvailable,
            batterySaverEnabled = batterySaverEnabled,
            cameraNear = cameraNear,
            cameraFar = cameraFar,
            cameraTargetDistanceMeters = cameraTargetDistanceMeters,
            isHdrColorTargetActive = isHdrColorTargetActive,
            ssaoQuality = ssaoQuality,
            ssaoTargetsAvailable = ssaoTargetsAvailable,
            ssrEnabled = ssrEnabled,
            ssrTargetsAvailable = ssrTargetsAvailable,
            adaptiveExposureEnabled = adaptiveExposureEnabled,
            adaptiveExposureEv = adaptiveExposureEv,
            referenceGrade = referenceGrade,
            splitWipeEnabled = splitWipeEnabled,
            splitWipeRatio = splitWipeRatio,
            visionSphereEnabled = visionSphereEnabled,
            visionSphereDepthAvailable = visionSphereDepthAvailable,
            allowOptionalPost = allowOptionalPost,
        )
    }
}

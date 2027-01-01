package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import app.linkpoint.core.env.AuroraAtmosphereFrame
import app.linkpoint.core.scene.AdaptiveExposure
import app.linkpoint.core.scene.CinematicLook
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.ResolvedCinematicGrade
import app.linkpoint.core.scene.ToneMapperCurve
import app.linkpoint.viewer.world.SsaoQuality
import kotlin.math.abs

/**
 * Pure-Kotlin planning helpers backing [GlesPostBloomPass.Companion] for target byte accounting,
 * Dual-Kawase bloom pyramid sizing, FBO allocation plans, and post-process uniform resolution.
 */
internal object GlesPostBloomPlanner {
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
    ): Long {
        var total = 0L
        if (fboWidth > 0 && fboHeight > 0) {
            val fullPixels = fboWidth.toLong() * fboHeight.toLong()
            if (hasSceneColor && colorBytesPerPixel > 0) {
                total += fullPixels * colorBytesPerPixel.toLong()
            }
            if (hasMaterialMask && materialMaskBytesPerPixel > 0) {
                total += fullPixels * materialMaskBytesPerPixel.toLong()
            }
            if (hasSceneDepth && sceneDepthBytesPerPixel > 0) {
                total += fullPixels * sceneDepthBytesPerPixel.toLong()
            }
            val safeMsaaSamples = msaaSamples.coerceAtLeast(0).toLong()
            if (safeMsaaSamples > 0L) {
                if (hasMsaaColor && msaaColorBytesPerPixel > 0) {
                    total += fullPixels * msaaColorBytesPerPixel.toLong() * safeMsaaSamples
                }
                if (hasMsaaDepth && msaaDepthBytesPerPixel > 0) {
                    total += fullPixels * msaaDepthBytesPerPixel.toLong() * safeMsaaSamples
                }
            }
            if (hasFxaaLdrColor) {
                total += fullPixels * GlesOffscreenFormatPolicy.SPEC_RGBA8.bytesPerPixel.toLong()
            }
            val halfPixels = (fboWidth / 2).coerceAtLeast(1).toLong() * (fboHeight / 2).coerceAtLeast(1).toLong()
            val halfColorTargets = bloomTargetCount.coerceAtLeast(0) + dofTargetCount.coerceAtLeast(0)
            if (halfColorTargets > 0 && colorBytesPerPixel > 0) {
                total += halfPixels * colorBytesPerPixel.toLong() * halfColorTargets.toLong()
            }
            val safeSsaoTargets = ssaoTargetCount.coerceAtLeast(0)
            if (safeSsaoTargets > 0) {
                total += halfPixels * GlesOffscreenFormatPolicy.SPEC_RGBA8.bytesPerPixel.toLong() * safeSsaoTargets.toLong()
            }
            if (hasSsrTarget && ssrBytesPerPixel > 0) {
                total += halfPixels * ssrBytesPerPixel.toLong()
            }
        }
        if (bloomPixels > 0L && colorBytesPerPixel > 0) {
            total += bloomPixels * colorBytesPerPixel.toLong()
        }
        if (refractWidth > 0 && refractHeight > 0) {
            val refractPixels = refractWidth.toLong() * refractHeight.toLong()
            if (hasRefractColor && colorBytesPerPixel > 0) {
                total += refractPixels * colorBytesPerPixel.toLong()
            }
            if (hasRefractDepth && refractDepthBytesPerPixel > 0) {
                total += refractPixels * refractDepthBytesPerPixel.toLong()
            }
        }
        if (hasGodRaysColor && godRaysWidth > 0 && godRaysHeight > 0 && colorBytesPerPixel > 0) {
            total += godRaysWidth.toLong() * godRaysHeight.toLong() * colorBytesPerPixel.toLong()
        }
        return total
    }

    fun resolveBloomPyramid(
        sceneWidth: Int,
        sceneHeight: Int,
        maxLevels: Int = GlesPostBloomPass.MAX_BLOOM_MIP_LEVELS,
    ): List<GlesBloomMipLevel> {
        val clampedMax = maxLevels.coerceIn(0, GlesPostBloomPass.MAX_BLOOM_MIP_LEVELS)
        if (clampedMax == 0 ||
            sceneWidth < GlesPostBloomPass.MIN_BLOOM_MIP_EXTENT * 2 ||
            sceneHeight < GlesPostBloomPass.MIN_BLOOM_MIP_EXTENT * 2
        ) {
            return emptyList()
        }
        val levels = ArrayList<GlesBloomMipLevel>(clampedMax)
        var w = sceneWidth
        var h = sceneHeight
        repeat(clampedMax) {
            w /= 2
            h /= 2
            if (w < GlesPostBloomPass.MIN_BLOOM_MIP_EXTENT || h < GlesPostBloomPass.MIN_BLOOM_MIP_EXTENT) {
                return levels
            }
            levels.add(GlesBloomMipLevel(width = w, height = h))
        }
        return levels
    }

    fun resolveBloomAnamorphicStepScale(bloomAnamorphism: Float): Pair<Float, Float> {
        val safe =
            if (bloomAnamorphism.isFinite()) {
                bloomAnamorphism.coerceIn(
                    CinematicLook.MIN_BLOOM_ANAMORPHISM,
                    CinematicLook.MAX_BLOOM_ANAMORPHISM,
                )
            } else {
                CinematicLook.DEFAULT_BLOOM_ANAMORPHISM
            }
        val scaleX = kotlin.math.sqrt(safe)
        val scaleY = 1f / scaleX
        return scaleX to scaleY
    }

    fun drainGlErrors(
        glNoError: Int = GLES20.GL_NO_ERROR,
        glContextLost: Int = GlesPostBloomPass.GL_CONTEXT_LOST,
        maxIterations: Int = MAX_GL_ERROR_DRAIN_ITERATIONS,
        getError: () -> Int = GLES20::glGetError,
    ): Boolean {
        val limit = maxIterations.coerceAtLeast(0)
        repeat(limit) {
            when (getError()) {
                glNoError -> return true
                glContextLost -> return false
            }
        }
        return false
    }

    fun toneMapperId(curve: ToneMapperCurve): Int = when (curve) {
        ToneMapperCurve.NEUTRAL -> GlesPostBloomPass.TONE_MAPPER_NEUTRAL
        ToneMapperCurve.ACES -> GlesPostBloomPass.TONE_MAPPER_ACES
        ToneMapperCurve.FILMIC -> GlesPostBloomPass.TONE_MAPPER_FILMIC
        ToneMapperCurve.LINEAR -> GlesPostBloomPass.TONE_MAPPER_LINEAR
        ToneMapperCurve.AGX -> GlesPostBloomPass.TONE_MAPPER_AGX
        ToneMapperCurve.AGX_PUNCHY -> GlesPostBloomPass.TONE_MAPPER_AGX_PUNCHY
        ToneMapperCurve.AGX_GOLDEN -> GlesPostBloomPass.TONE_MAPPER_AGX_GOLDEN
        ToneMapperCurve.PBR_NEUTRAL -> GlesPostBloomPass.TONE_MAPPER_PBR_NEUTRAL
    }

    fun resolvePostCompositeActive(
        usingOffscreen: Boolean,
        wantOffscreenPost: Boolean,
        @Suppress("UNUSED_PARAMETER") isHdrColorTargetActive: Boolean = true,
    ): Boolean = usingOffscreen && wantOffscreenPost

    fun resolveSceneColorSpace(
        usePostComposite: Boolean,
        isHdrColorTargetActive: Boolean = true,
    ): GlesSceneColorSpaceMode {
        val linearHdr = usePostComposite && isHdrColorTargetActive
        return GlesSceneColorSpaceMode(
            linearOutput = linearHdr,
            directToneMap = !linearHdr,
            linearOutputUniform = if (linearHdr) 1f else 0f,
            toneMapEnabledUniform = if (linearHdr) 0f else 1f,
        )
    }

    fun needsSceneFboReallocation(
        hasSceneFbo: Boolean,
        allocatedWidth: Int,
        allocatedHeight: Int,
        allocatedHdrRequested: Boolean,
        depthTexAllocated: Boolean,
        plan: GlesOffscreenAllocationPlan,
        @Suppress("UNUSED_PARAMETER") isHdrColorTargetActive: Boolean = true,
        materialMaskAllocated: Boolean = false,
        hasMsaaFbo: Boolean = false,
        allocatedMsaaSamples: Int = 0,
    ): Boolean = (plan.allocateSceneFbo != hasSceneFbo) ||
        (plan.allocateMsaaFbo != hasMsaaFbo) ||
        (plan.msaaSamples != allocatedMsaaSamples) ||
        plan.sceneWidth != allocatedWidth ||
        plan.sceneHeight != allocatedHeight ||
        plan.preferHdrColorTarget != allocatedHdrRequested ||
        (plan.allocateDepthTexture != depthTexAllocated) ||
        (plan.allocateMaterialMask != materialMaskAllocated)

    fun resolveSsaoParams(quality: SsaoQuality): GlesSsaoParams = when (quality) {
        SsaoQuality.OFF -> GlesSsaoParams(
            enabled = false,
            sampleCount = 0,
            radiusMeters = 0f,
            intensity = 0f,
            bias = 0.025f,
        )

        SsaoQuality.LOW -> GlesSsaoParams(
            enabled = true,
            sampleCount = 4,
            radiusMeters = 0.45f,
            intensity = 0.45f,
            bias = 0.030f,
        )

        SsaoQuality.MEDIUM -> GlesSsaoParams(
            enabled = true,
            sampleCount = 8,
            radiusMeters = 0.65f,
            intensity = 0.65f,
            bias = 0.025f,
        )

        SsaoQuality.HIGH -> GlesSsaoParams(
            enabled = true,
            sampleCount = 12,
            radiusMeters = 0.85f,
            intensity = 0.80f,
            bias = 0.020f,
        )
    }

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
    ): GlesOffscreenAllocationPlan {
        val canAllocate = isEs3 && !fboBroken && wantOffscreenScene && sceneWidth >= 16 && sceneHeight >= 16
        if (!canAllocate) {
            return GlesOffscreenAllocationPlan(
                allocateSceneFbo = false,
                allocateBloomFbos = false,
                allocateDofFbos = false,
                allocateDepthTexture = false,
                sceneWidth = sceneWidth.coerceAtLeast(0),
                sceneHeight = sceneHeight.coerceAtLeast(0),
                preferHdrColorTarget = false,
                allocateWaterRefractionFbo = false,
                allocateSsaoFbos = false,
                allocateSsrFbo = false,
                allocateMaterialMask = false,
                allocateMsaaFbo = false,
                msaaSamples = 0,
                allocateFxaaLdrFbo = false,
            )
        }
        val needDofDepth = wantDofDepth && !depthTexUnsupported
        val needSsaoDepth = wantSsao && !depthTexUnsupported
        val needSsrDepth = wantSsr && !depthTexUnsupported
        val needVisionSphereDepth = wantVisionSphereDepth && !depthTexUnsupported
        val postDepthRequired = needDofDepth || needSsaoDepth || needSsrDepth || needVisionSphereDepth
        val effectivePreferHdr = preferHdrColorTarget || wantBloom || needDofDepth || needSsaoDepth || needSsrDepth
        val effectiveMsaaUnsupported = msaaUnsupported || (effectivePreferHdr && hdrMsaaUnsupported)
        val effectiveMsaaSamples = if (!effectiveMsaaUnsupported && !postDepthRequired && wantMsaaSamples >= GlesAntiAliasingPolicy.MIN_MSAA_SAMPLES) {
            wantMsaaSamples
        } else {
            0
        }
        val allocateMsaa = effectiveMsaaSamples >= GlesAntiAliasingPolicy.MIN_MSAA_SAMPLES
        val needRefractTarget = wantWaterRefraction || (!allocateMsaa && wantParticleDepthSnapshot && !depthTexUnsupported)
        val needDepthTex = !allocateMsaa &&
            (wantDofDepth || wantSsao || wantSsr || needRefractTarget || needVisionSphereDepth) &&
            !depthTexUnsupported
        val allocateScene = !allocateMsaa || needSceneResolveTarget || wantBloom || needRefractTarget
        val allocateFxaaLdr = !allocateMsaa && wantFxaaLdrTarget && !fxaaLdrUnsupported
        return GlesOffscreenAllocationPlan(
            allocateSceneFbo = allocateScene,
            allocateBloomFbos = wantBloom,
            allocateDofFbos = needDofDepth,
            allocateDepthTexture = needDepthTex,
            sceneWidth = sceneWidth,
            sceneHeight = sceneHeight,
            preferHdrColorTarget = effectivePreferHdr,
            allocateWaterRefractionFbo = needRefractTarget,
            allocateSsaoFbos = needSsaoDepth,
            allocateSsrFbo = needSsrDepth,
            allocateMaterialMask = needSsrDepth,
            allocateMsaaFbo = allocateMsaa,
            msaaSamples = effectiveMsaaSamples,
            allocateFxaaLdrFbo = allocateFxaaLdr,
        )
    }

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
    ): GlesPostProcessUniforms {
        val optionalPostAllowed = allowOptionalPost && !batterySaverEnabled
        val defaultGrade = CinematicLook.resolve(CinematicLookSettings.DEFAULT)
        val effectiveGrade = if (optionalPostAllowed) grade else defaultGrade
        val effectiveRefGrade = if (optionalPostAllowed) (referenceGrade ?: defaultGrade) else defaultGrade
        val clampedSplitRatio = CinematicLook.clampSplitRatio(splitWipeRatio)
        val ssaoSpec = resolveSsaoParams(ssaoQuality)
        val clampedAdaptiveEv = if (adaptiveExposureEv.isFinite()) {
            adaptiveExposureEv.coerceIn(AdaptiveExposure.ABSOLUTE_MIN_EV, AdaptiveExposure.ABSOLUTE_MAX_EV)
        } else {
            0f
        }
        val adaptiveRequested = adaptiveExposureEnabled || abs(clampedAdaptiveEv) > 1e-4f
        val toneMapperRequested =
            effectiveGrade.toneMapper != ToneMapperCurve.NEUTRAL ||
                (splitWipeEnabled && effectiveRefGrade.toneMapper != ToneMapperCurve.NEUTRAL)
        val ssaoRequested = ssaoSpec.enabled && ssaoTargetsAvailable
        val ssrRequested = ssrEnabled && ssrTargetsAvailable
        val visionSphereRequested = visionSphereEnabled && visionSphereDepthAvailable
        val optionalOffscreen =
            optionalPostAllowed &&
                (
                    frame.bloomEnabled ||
                        effectiveGrade.active ||
                        (splitWipeEnabled && effectiveRefGrade.active) ||
                        toneMapperRequested ||
                        adaptiveRequested ||
                        ssaoRequested ||
                        ssrRequested
                    )
        val offscreen = isEs3 && !fboBroken && (optionalOffscreen || visionSphereRequested)
        val bloomActive = isEs3 && !fboBroken && optionalPostAllowed && frame.bloomEnabled
        val splitWipeActive = isEs3 && !fboBroken && optionalPostAllowed && optionalOffscreen && splitWipeEnabled
        val dofActive = isEs3 && !fboBroken && optionalPostAllowed && effectiveGrade.dofEnabled && depthTexAvailable
        val refDofActive = splitWipeActive && effectiveRefGrade.dofEnabled && depthTexAvailable
        val vignetteActive = isEs3 && !fboBroken && optionalPostAllowed && effectiveGrade.vignetteEnabled
        val refVignetteActive = splitWipeActive && effectiveRefGrade.vignetteEnabled
        val ssaoActive = isEs3 && !fboBroken && optionalPostAllowed && ssaoRequested
        val ssrActive = isEs3 && !fboBroken && optionalPostAllowed && ssrRequested
        val visionSphereActive = offscreen && visionSphereRequested
        val appliedAdaptiveEv = if (isEs3 && !fboBroken && optionalPostAllowed && adaptiveRequested) clampedAdaptiveEv else 0f
        val dofSourceGrade = if (dofActive || !refDofActive) effectiveGrade else effectiveRefGrade
        val resolvedFocusDistanceMeters = if (dofActive || refDofActive) {
            CinematicLook.resolveLiveDofFocusDistanceMeters(dofSourceGrade, cameraTargetDistanceMeters)
        } else {
            effectiveGrade.dofFocusDistanceMeters
        }
        val safeVignetteMidPoint =
            if (effectiveGrade.vignetteMidPoint.isFinite()) effectiveGrade.vignetteMidPoint.coerceIn(0f, 1f) else 0.5f
        val safeVignetteRoundness =
            if (effectiveGrade.vignetteRoundness.isFinite()) effectiveGrade.vignetteRoundness.coerceIn(0f, 1f) else 0.5f
        val safeVignetteFeather =
            if (effectiveGrade.vignetteFeather.isFinite()) effectiveGrade.vignetteFeather.coerceIn(0.05f, 1f) else 0.5f
        val safeRefVignetteMidPoint =
            if (effectiveRefGrade.vignetteMidPoint.isFinite()) effectiveRefGrade.vignetteMidPoint.coerceIn(0f, 1f) else 0.5f
        val safeRefVignetteRoundness =
            if (effectiveRefGrade.vignetteRoundness.isFinite()) effectiveRefGrade.vignetteRoundness.coerceIn(0f, 1f) else 0.5f
        val safeRefVignetteFeather =
            if (effectiveRefGrade.vignetteFeather.isFinite()) effectiveRefGrade.vignetteFeather.coerceIn(0.05f, 1f) else 0.5f
        val safeBloomAnamorphism =
            if (effectiveGrade.bloomAnamorphism.isFinite()) {
                effectiveGrade.bloomAnamorphism.coerceIn(
                    CinematicLook.MIN_BLOOM_ANAMORPHISM,
                    CinematicLook.MAX_BLOOM_ANAMORPHISM,
                )
            } else {
                CinematicLook.DEFAULT_BLOOM_ANAMORPHISM
            }
        val threeWay = CinematicLook.threeWayWeights(effectiveGrade)
        val refThreeWay = CinematicLook.threeWayWeights(effectiveRefGrade)
        return GlesPostProcessUniforms(
            offscreenEnabled = offscreen,
            bloomActive = bloomActive,
            bloomThreshold = frame.bloomThreshold,
            bloomStrength = if (bloomActive) frame.bloomStrength else 0f,
            bloomAnamorphism = safeBloomAnamorphism,
            bloomLensFlare = bloomActive && effectiveGrade.bloomLensFlare,
            baseExposure = frame.exposure,
            toneMapperId = toneMapperId(effectiveGrade.toneMapper),
            gradeExposureEv = effectiveGrade.exposureEv,
            contrast = effectiveGrade.contrast,
            saturation = effectiveGrade.saturation,
            temperature = effectiveGrade.temperature,
            tint = effectiveGrade.tint,
            shadowsBalance = threeWay.shadows,
            midtonesBalance = threeWay.midtones,
            highlightsBalance = threeWay.highlights,
            threeWayRanges = threeWay.ranges,
            vignetteEnabled = vignetteActive,
            vignetteMidPoint = safeVignetteMidPoint,
            vignetteRoundness = safeVignetteRoundness,
            vignetteFeather = safeVignetteFeather,
            dofActive = dofActive,
            dofFocusDistanceMeters = resolvedFocusDistanceMeters,
            dofCocScale = dofSourceGrade.dofCocScale,
            cameraNear = cameraNear.coerceAtLeast(0.05f),
            cameraFar = cameraFar.coerceAtLeast(cameraNear + 1f),
            adaptiveExposureEv = appliedAdaptiveEv,
            ssaoActive = ssaoActive,
            ssaoSampleCount = if (ssaoActive) ssaoSpec.sampleCount else 0,
            ssaoRadius = if (ssaoActive) ssaoSpec.radiusMeters else 0f,
            ssaoIntensity = if (ssaoActive) ssaoSpec.intensity else 0f,
            ssaoBias = ssaoSpec.bias,
            ssrActive = ssrActive,
            ssrStrength = if (ssrActive) GlesPostBloomPass.DEFAULT_SSR_STRENGTH else 0f,
            hdrInputActive = isHdrColorTargetActive,
            splitWipeEnabled = splitWipeActive,
            splitWipeRatio = clampedSplitRatio,
            refToneMapperId = toneMapperId(effectiveRefGrade.toneMapper),
            refGradeExposureEv = effectiveRefGrade.exposureEv,
            refContrast = effectiveRefGrade.contrast,
            refSaturation = effectiveRefGrade.saturation,
            refTemperature = effectiveRefGrade.temperature,
            refTint = effectiveRefGrade.tint,
            refShadowsBalance = refThreeWay.shadows,
            refMidtonesBalance = refThreeWay.midtones,
            refHighlightsBalance = refThreeWay.highlights,
            refThreeWayRanges = refThreeWay.ranges,
            refVignetteEnabled = refVignetteActive,
            refVignetteMidPoint = safeRefVignetteMidPoint,
            refVignetteRoundness = safeRefVignetteRoundness,
            refVignetteFeather = safeRefVignetteFeather,
            refDofActive = refDofActive,
            refBloomLensFlare = splitWipeActive && bloomActive && effectiveRefGrade.bloomLensFlare,
            visionSphereActive = visionSphereActive,
        )
    }
}

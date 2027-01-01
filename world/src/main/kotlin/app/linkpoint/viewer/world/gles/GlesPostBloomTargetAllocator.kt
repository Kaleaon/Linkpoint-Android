package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import android.opengl.GLES30

internal fun GlesPostBloomPass.allocateFbos(
    width: Int,
    height: Int,
    wantBloom: Boolean,
    wantDofFbos: Boolean,
    wantDepthTex: Boolean,
    wantHdrColorTarget: Boolean,
    wantWaterRefraction: Boolean,
    wantSsaoFbos: Boolean = false,
    wantSsrFbo: Boolean = false,
    wantMaterialMask: Boolean = false,
    wantSceneFbo: Boolean = true,
    wantMsaaSamples: Int = 0,
    wantFxaaLdrFbo: Boolean = false,
): Boolean {
    resetFbosForAllocator()
    val halfW = (width / 2).coerceAtLeast(1)
    val halfH = (height / 2).coerceAtLeast(1)

    var chosenColorSpec: GlesColorTargetSpec =
        if (isEs3) GlesOffscreenFormatPolicy.SPEC_RGBA8 else GlesOffscreenFormatPolicy.SPEC_RGBA_ES2

    if (wantSceneFbo) {
        val fbos = IntArray(1)
        GLES20.glGenFramebuffers(1, fbos, 0)
        sceneFbo = fbos[0]
        if (sceneFbo == 0) return false

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, sceneFbo)
        var resolvedColorSpec: GlesColorTargetSpec? = null
        val colorCandidates = GlesOffscreenFormatPolicy.colorTargetCandidates(
            isEs3 = isEs3,
            requireHdr = wantHdrColorTarget,
            wantMsaaSamples = wantMsaaSamples,
            msaaFormatCaps = if (maxSamples > 0) msaaFormatCaps else null,
        )
        for (spec in colorCandidates) {
            val candidateTex = createColorTexture(width, height, spec)
            if (candidateTex == 0) continue
            GLES20.glFramebufferTexture2D(
                GLES20.GL_FRAMEBUFFER,
                GLES20.GL_COLOR_ATTACHMENT0,
                GLES20.GL_TEXTURE_2D,
                candidateTex,
                0,
            )
            if (GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE) {
                sceneColorTex = candidateTex
                resolvedColorSpec = spec
                break
            }
            GLES20.glFramebufferTexture2D(
                GLES20.GL_FRAMEBUFFER,
                GLES20.GL_COLOR_ATTACHMENT0,
                GLES20.GL_TEXTURE_2D,
                0,
                0,
            )
            GLES20.glDeleteTextures(1, intArrayOf(candidateTex), 0)
        }
        if (sceneColorTex == 0 || resolvedColorSpec == null) {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            return false
        }
        chosenColorSpec = resolvedColorSpec
        activeColorTarget = chosenColorSpec

        var depthAttached = false
        if (wantDepthTex && isEs3 && !depthTexUnsupported) {
            val depthTex = createDepthTextureEs3(width, height)
            if (depthTex != 0) {
                GLES20.glFramebufferTexture2D(
                    GLES20.GL_FRAMEBUFFER,
                    GLES20.GL_DEPTH_ATTACHMENT,
                    GLES20.GL_TEXTURE_2D,
                    depthTex,
                    0,
                )
                if (GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE) {
                    sceneDepthTex = depthTex
                    sceneDepthBytesPerPixel = lastDepthTexBytesPerPixel
                    depthTexAllocated = true
                    depthAttached = true
                } else {
                    GLES20.glFramebufferTexture2D(
                        GLES20.GL_FRAMEBUFFER,
                        GLES20.GL_DEPTH_ATTACHMENT,
                        GLES20.GL_TEXTURE_2D,
                        0,
                        0,
                    )
                    GLES20.glDeleteTextures(1, intArrayOf(depthTex), 0)
                    depthTexUnsupported = true
                    depthTexAllocated = false
                }
            } else {
                depthTexUnsupported = true
                depthTexAllocated = false
            }
        }

        if (!depthAttached) {
            val rbs = IntArray(1)
            GLES20.glGenRenderbuffers(1, rbs, 0)
            sceneDepthRb = rbs[0]
            if (sceneDepthRb == 0) {
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                return false
            }
            val chosenDepthFormat =
                GlesOffscreenFormatPolicy.selectDepthRenderbufferFormat(isEs3) { depthFormat ->
                    if (!GlesPostBloomPass.drainGlErrors()) return@selectDepthRenderbufferFormat false
                    GLES20.glBindRenderbuffer(GLES20.GL_RENDERBUFFER, sceneDepthRb)
                    GLES20.glRenderbufferStorage(GLES20.GL_RENDERBUFFER, depthFormat, width, height)
                    GLES20.glBindRenderbuffer(GLES20.GL_RENDERBUFFER, 0)
                    if (GLES20.glGetError() != GLES20.GL_NO_ERROR) return@selectDepthRenderbufferFormat false
                    GLES20.glFramebufferRenderbuffer(
                        GLES20.GL_FRAMEBUFFER,
                        GLES20.GL_DEPTH_ATTACHMENT,
                        GLES20.GL_RENDERBUFFER,
                        sceneDepthRb,
                    )
                    GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE
                }
            if (chosenDepthFormat == null) {
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                return false
            }
            sceneDepthBytesPerPixel = GlesOffscreenFormatPolicy.depthBytesPerPixel(chosenDepthFormat)
        }

        if (wantMaterialMask && isEs3 && depthTexAllocated) {
            var chosenMaskSpec: GlesColorTargetSpec? = null
            for (spec in GlesOffscreenFormatPolicy.materialMaskTargetCandidates(isEs3)) {
                val candidateTex = createColorTexture(width, height, spec, filter = GLES20.GL_NEAREST)
                if (candidateTex == 0) continue
                GLES20.glFramebufferTexture2D(
                    GLES20.GL_FRAMEBUFFER,
                    GLES30.GL_COLOR_ATTACHMENT1,
                    GLES20.GL_TEXTURE_2D,
                    candidateTex,
                    0,
                )
                if (GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE) {
                    sceneMaterialTex = candidateTex
                    chosenMaskSpec = spec
                    materialMaskAllocated = true
                    break
                }
                GLES20.glFramebufferTexture2D(
                    GLES20.GL_FRAMEBUFFER,
                    GLES30.GL_COLOR_ATTACHMENT1,
                    GLES20.GL_TEXTURE_2D,
                    0,
                    0,
                )
                GLES20.glDeleteTextures(1, intArrayOf(candidateTex), 0)
            }
            if (chosenMaskSpec != null) {
                activeMaterialMaskTarget = chosenMaskSpec
            } else {
                materialMaskAllocated = false
                ssrFboUnsupported = true
            }
        }

        if (wantBloom) {
            if (!allocateBloomFbos(width, height, chosenColorSpec)) {
                return false
            }
        }

        if (wantDofFbos && depthTexAllocated) {
            if (!allocateDofFbos(halfW, halfH)) {
                destroyDofFbos()
                dofFboUnsupported = true
            }
        }

        if (wantSsaoFbos && depthTexAllocated) {
            if (!allocateSsaoFbos(halfW, halfH)) {
                destroySsaoFbos()
                ssaoFboUnsupported = true
            }
        }

        if (wantSsrFbo && depthTexAllocated && materialMaskAllocated) {
            if (!allocateSsrFbo(halfW, halfH)) {
                destroySsrFbo()
                ssrFboUnsupported = true
            }
        }

        if (wantWaterRefraction && isEs3 && !refractFboUnsupported) {
            if (!allocateRefractionFbo(halfW, halfH, chosenColorSpec, attachDepth = depthTexAllocated)) {
                destroyRefractionFbo()
                refractFboUnsupported = true
            }
        }

        if (wantFxaaLdrFbo && isEs3 && !fxaaLdrUnsupported) {
            if (!allocateFxaaLdrFbo(width, height)) {
                destroyFxaaLdrFbo()
                fxaaLdrUnsupported = true
            }
        }
    } else {
        activeColorTarget = chosenColorSpec
    }

    val msaaColorSpec = if (wantSceneFbo) chosenColorSpec else GlesOffscreenFormatPolicy.SPEC_RGBA8
    val msaaLatchActive = if (msaaColorSpec.isHdrFloat) hdrMsaaUnsupported else msaaUnsupported
    if (wantMsaaSamples >= GlesAntiAliasingPolicy.MIN_MSAA_SAMPLES && isEs3 && !msaaLatchActive) {
        val formatSampleCap = if (maxSamples > 0) {
            msaaFormatCaps.maxSamplesForFormat(msaaColorSpec.internalFormat)
        } else {
            wantMsaaSamples
        }
        val canAllocateForFormat = formatSampleCap >= wantMsaaSamples
        if (!canAllocateForFormat || !allocateMsaaFbo(width, height, wantMsaaSamples, msaaColorSpec)) {
            destroyMsaaFbo()
            if (msaaColorSpec.isHdrFloat) {
                hdrMsaaUnsupported = true
            } else {
                msaaUnsupported = true
            }
        }
    }

    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
    if (sceneFbo == 0 && sceneMsaaFbo == 0) {
        // MSAA-only probe failed without tripping fboBroken; caller will fall back to FXAA on the next frame.
        fboWidth = 0
        fboHeight = 0
        allocatedHdrRequested = false
        return true
    }
    fboWidth = width
    fboHeight = height
    allocatedHdrRequested = wantHdrColorTarget
    return true
}

internal fun GlesPostBloomPass.allocateBloomFbos(
    sceneW: Int,
    sceneH: Int,
    colorSpec: GlesColorTargetSpec,
): Boolean {
    destroyBloomFbos()
    val planned = GlesPostBloomPass.resolveBloomPyramid(sceneW, sceneH)
    if (planned.isEmpty()) return false

    val allocFbos = IntArray(planned.size)
    val allocTexs = IntArray(planned.size)
    val allocWidths = IntArray(planned.size)
    val allocHeights = IntArray(planned.size)
    var builtLevels = 0

    for (i in planned.indices) {
        val level = planned[i]
        val fboArr = IntArray(1)
        GLES20.glGenFramebuffers(1, fboArr, 0)
        val fbo = fboArr[0]
        if (fbo == 0) break
        val tex = createColorTexture(level.width, level.height, colorSpec)
        if (tex == 0) {
            GLES20.glDeleteFramebuffers(1, intArrayOf(fbo), 0)
            break
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo)
        GLES20.glFramebufferTexture2D(
            GLES20.GL_FRAMEBUFFER,
            GLES20.GL_COLOR_ATTACHMENT0,
            GLES20.GL_TEXTURE_2D,
            tex,
            0,
        )
        if (GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) != GLES20.GL_FRAMEBUFFER_COMPLETE) {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            GLES20.glDeleteFramebuffers(1, intArrayOf(fbo), 0)
            GLES20.glDeleteTextures(1, intArrayOf(tex), 0)
            break
        }
        allocFbos[builtLevels] = fbo
        allocTexs[builtLevels] = tex
        allocWidths[builtLevels] = level.width
        allocHeights[builtLevels] = level.height
        builtLevels++
    }

    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
    if (builtLevels == 0) {
        destroyBloomFbos()
        return false
    }
    bloomFbos = allocFbos.copyOf(builtLevels)
    bloomTextures = allocTexs.copyOf(builtLevels)
    bloomWidths = allocWidths.copyOf(builtLevels)
    bloomHeights = allocHeights.copyOf(builtLevels)
    bloomLevelCount = builtLevels
    bloomFbosAllocated = true
    return true
}

internal fun GlesPostBloomPass.allocateDofFbos(
    halfW: Int,
    halfH: Int,
): Boolean {
    val fbos = IntArray(2)
    GLES20.glGenFramebuffers(2, fbos, 0)
    dofFboA = fbos[0]
    dofFboB = fbos[1]
    dofTexA = createColorTexture(halfW, halfH, activeColorTarget)
    dofTexB = createColorTexture(halfW, halfH, activeColorTarget)
    if (dofFboA == 0 || dofFboB == 0 || dofTexA == 0 || dofTexB == 0) return false

    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, dofFboA)
    GLES20.glFramebufferTexture2D(
        GLES20.GL_FRAMEBUFFER,
        GLES20.GL_COLOR_ATTACHMENT0,
        GLES20.GL_TEXTURE_2D,
        dofTexA,
        0,
    )
    if (GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) != GLES20.GL_FRAMEBUFFER_COMPLETE) {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        return false
    }

    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, dofFboB)
    GLES20.glFramebufferTexture2D(
        GLES20.GL_FRAMEBUFFER,
        GLES20.GL_COLOR_ATTACHMENT0,
        GLES20.GL_TEXTURE_2D,
        dofTexB,
        0,
    )
    if (GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) != GLES20.GL_FRAMEBUFFER_COMPLETE) {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        return false
    }
    return true
}

internal fun GlesPostBloomPass.createDepthTextureEs3(
    width: Int,
    height: Int,
): Int {
    val ids = IntArray(1)
    GLES20.glGenTextures(1, ids, 0)
    val tex = ids[0]
    if (tex == 0) return 0
    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex)
    if (!GlesPostBloomPass.drainGlErrors()) {
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        GLES20.glDeleteTextures(1, intArrayOf(tex), 0)
        return 0
    }
    var allocatedDepthBpp = GlesOffscreenFormatPolicy.depthBytesPerPixel(GlesOffscreenFormatPolicy.GL_DEPTH_COMPONENT24)
    GLES30.glTexImage2D(
        GLES20.GL_TEXTURE_2D,
        0,
        GLES30.GL_DEPTH_COMPONENT24,
        width,
        height,
        0,
        GLES20.GL_DEPTH_COMPONENT,
        GLES20.GL_UNSIGNED_INT,
        null,
    )
    if (GLES20.glGetError() != GLES20.GL_NO_ERROR) {
        allocatedDepthBpp = GlesOffscreenFormatPolicy.depthBytesPerPixel(GlesOffscreenFormatPolicy.GL_DEPTH_COMPONENT16)
        GLES20.glTexImage2D(
            GLES20.GL_TEXTURE_2D,
            0,
            GLES20.GL_DEPTH_COMPONENT16,
            width,
            height,
            0,
            GLES20.GL_DEPTH_COMPONENT,
            GLES20.GL_UNSIGNED_SHORT,
            null,
        )
        if (GLES20.glGetError() != GLES20.GL_NO_ERROR) {
            lastDepthTexBytesPerPixel = 0
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
            GLES20.glDeleteTextures(1, intArrayOf(tex), 0)
            return 0
        }
    }
    lastDepthTexBytesPerPixel = allocatedDepthBpp
    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST)
    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_NEAREST)
    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
    GLES30.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES30.GL_TEXTURE_COMPARE_MODE, GLES20.GL_NONE)
    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
    return tex
}

internal fun GlesPostBloomPass.createColorTexture(
    width: Int,
    height: Int,
    spec: GlesColorTargetSpec = activeColorTarget,
    filter: Int = GLES20.GL_LINEAR,
): Int {
    val ids = IntArray(1)
    GLES20.glGenTextures(1, ids, 0)
    val tex = ids[0]
    if (tex == 0) return 0
    GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex)
    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, filter)
    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, filter)
    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
    if (!GlesPostBloomPass.drainGlErrors()) {
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        GLES20.glDeleteTextures(1, intArrayOf(tex), 0)
        return 0
    }
    GLES20.glTexImage2D(
        GLES20.GL_TEXTURE_2D,
        0,
        spec.internalFormat,
        width,
        height,
        0,
        spec.format,
        spec.type,
        null,
    )
    val failed = GLES20.glGetError() != GLES20.GL_NO_ERROR
    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
    if (failed) {
        GLES20.glDeleteTextures(1, intArrayOf(tex), 0)
        return 0
    }
    return tex
}

internal fun GlesPostBloomPass.destroyBloomFbos() {
    val fbos = bloomFbos.filter { it != 0 }.toIntArray()
    if (fbos.isNotEmpty()) GLES20.glDeleteFramebuffers(fbos.size, fbos, 0)
    val texs = bloomTextures.filter { it != 0 }.toIntArray()
    if (texs.isNotEmpty()) GLES20.glDeleteTextures(texs.size, texs, 0)
    bloomFbos = IntArray(0)
    bloomTextures = IntArray(0)
    bloomWidths = IntArray(0)
    bloomHeights = IntArray(0)
    bloomLevelCount = 0
    bloomFbosAllocated = false
}

internal fun GlesPostBloomPass.allocateRefractionFbo(
    halfW: Int,
    halfH: Int,
    colorSpec: GlesColorTargetSpec,
    attachDepth: Boolean,
): Boolean {
    destroyRefractionFbo()
    val fbos = IntArray(1)
    GLES20.glGenFramebuffers(1, fbos, 0)
    refractFbo = fbos[0]
    if (refractFbo == 0) return false

    refractColorTex = createColorTexture(halfW, halfH, colorSpec)
    if (refractColorTex == 0) {
        destroyRefractionFbo()
        return false
    }

    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, refractFbo)
    GLES20.glFramebufferTexture2D(
        GLES20.GL_FRAMEBUFFER,
        GLES20.GL_COLOR_ATTACHMENT0,
        GLES20.GL_TEXTURE_2D,
        refractColorTex,
        0,
    )
    if (attachDepth) {
        val depthTex = createDepthTextureEs3(halfW, halfH)
        if (depthTex != 0) {
            GLES20.glFramebufferTexture2D(
                GLES20.GL_FRAMEBUFFER,
                GLES20.GL_DEPTH_ATTACHMENT,
                GLES20.GL_TEXTURE_2D,
                depthTex,
                0,
            )
            if (GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE) {
                refractDepthTex = depthTex
                refractDepthBytesPerPixel = lastDepthTexBytesPerPixel
            } else {
                GLES20.glFramebufferTexture2D(
                    GLES20.GL_FRAMEBUFFER,
                    GLES20.GL_DEPTH_ATTACHMENT,
                    GLES20.GL_TEXTURE_2D,
                    0,
                    0,
                )
                GLES20.glDeleteTextures(1, intArrayOf(depthTex), 0)
            }
        }
    }
    if (GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) != GLES20.GL_FRAMEBUFFER_COMPLETE) {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        destroyRefractionFbo()
        return false
    }
    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
    refractWidth = halfW
    refractHeight = halfH
    refractFboAllocated = true
    return true
}

internal fun GlesPostBloomPass.destroyRefractionFbo() {
    if (refractFbo != 0) GLES20.glDeleteFramebuffers(1, intArrayOf(refractFbo), 0)
    val texs = intArrayOf(refractColorTex, refractDepthTex).filter { it != 0 }.toIntArray()
    if (texs.isNotEmpty()) GLES20.glDeleteTextures(texs.size, texs, 0)
    refractFbo = 0
    refractColorTex = 0
    refractDepthTex = 0
    refractDepthBytesPerPixel = 0
    refractWidth = 0
    refractHeight = 0
    refractFboAllocated = false
}

internal fun GlesPostBloomPass.allocateGodRaysFbo(
    halfW: Int,
    halfH: Int,
    colorSpec: GlesColorTargetSpec,
): Boolean {
    destroyGodRaysFbo()
    val fbos = IntArray(1)
    GLES20.glGenFramebuffers(1, fbos, 0)
    godRaysFbo = fbos[0]
    if (godRaysFbo == 0) return false

    godRaysTex = createColorTexture(halfW, halfH, colorSpec)
    if (godRaysTex == 0) {
        destroyGodRaysFbo()
        return false
    }

    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, godRaysFbo)
    GLES20.glFramebufferTexture2D(
        GLES20.GL_FRAMEBUFFER,
        GLES20.GL_COLOR_ATTACHMENT0,
        GLES20.GL_TEXTURE_2D,
        godRaysTex,
        0,
    )
    if (GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) != GLES20.GL_FRAMEBUFFER_COMPLETE) {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        destroyGodRaysFbo()
        return false
    }
    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
    godRaysWidth = halfW
    godRaysHeight = halfH
    godRaysFboAllocated = true
    return true
}

internal fun GlesPostBloomPass.destroyGodRaysFbo() {
    if (godRaysTex != 0) {
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        GLES20.glDeleteTextures(1, intArrayOf(godRaysTex), 0)
    }
    if (godRaysFbo != 0) GLES20.glDeleteFramebuffers(1, intArrayOf(godRaysFbo), 0)
    godRaysFbo = 0
    godRaysTex = 0
    godRaysWidth = 0
    godRaysHeight = 0
    godRaysFboAllocated = false
}

internal fun GlesPostBloomPass.allocateSsaoFbos(
    halfW: Int,
    halfH: Int,
): Boolean {
    destroySsaoFbos()
    val fbos = IntArray(2)
    GLES20.glGenFramebuffers(2, fbos, 0)
    ssaoFboA = fbos[0]
    ssaoFboB = fbos[1]
    val ssaoSpec = GlesOffscreenFormatPolicy.SPEC_RGBA8
    ssaoTexA = createColorTexture(halfW, halfH, ssaoSpec)
    ssaoTexB = createColorTexture(halfW, halfH, ssaoSpec)
    if (ssaoFboA == 0 || ssaoFboB == 0 || ssaoTexA == 0 || ssaoTexB == 0) {
        destroySsaoFbos()
        return false
    }

    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, ssaoFboA)
    GLES20.glFramebufferTexture2D(
        GLES20.GL_FRAMEBUFFER,
        GLES20.GL_COLOR_ATTACHMENT0,
        GLES20.GL_TEXTURE_2D,
        ssaoTexA,
        0,
    )
    if (GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) != GLES20.GL_FRAMEBUFFER_COMPLETE) {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        destroySsaoFbos()
        return false
    }

    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, ssaoFboB)
    GLES20.glFramebufferTexture2D(
        GLES20.GL_FRAMEBUFFER,
        GLES20.GL_COLOR_ATTACHMENT0,
        GLES20.GL_TEXTURE_2D,
        ssaoTexB,
        0,
    )
    if (GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) != GLES20.GL_FRAMEBUFFER_COMPLETE) {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        destroySsaoFbos()
        return false
    }
    return true
}

internal fun GlesPostBloomPass.destroySsaoFbos() {
    val fbos = intArrayOf(ssaoFboA, ssaoFboB).filter { it != 0 }.toIntArray()
    if (fbos.isNotEmpty()) GLES20.glDeleteFramebuffers(fbos.size, fbos, 0)
    val texs = intArrayOf(ssaoTexA, ssaoTexB).filter { it != 0 }.toIntArray()
    if (texs.isNotEmpty()) GLES20.glDeleteTextures(texs.size, texs, 0)
    ssaoFboA = 0
    ssaoFboB = 0
    ssaoTexA = 0
    ssaoTexB = 0
}

internal fun GlesPostBloomPass.allocateSsrFbo(
    halfW: Int,
    halfH: Int,
): Boolean {
    destroySsrFbo()
    val fbos = IntArray(1)
    GLES20.glGenFramebuffers(1, fbos, 0)
    ssrFbo = fbos[0]
    if (ssrFbo == 0) return false

    // SSR stores (reflectedRgb, confidenceAlpha), so always use an RGBA format
    // even when sceneFbo uses 3-channel R11F_G11F_B10F.
    val candidates = GlesOffscreenFormatPolicy.ssrTargetCandidates(isEs3, activeColorTarget)
    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, ssrFbo)
    for (spec in candidates) {
        val tex = createColorTexture(halfW, halfH, spec)
        if (tex == 0) continue
        GLES20.glFramebufferTexture2D(
            GLES20.GL_FRAMEBUFFER,
            GLES20.GL_COLOR_ATTACHMENT0,
            GLES20.GL_TEXTURE_2D,
            tex,
            0,
        )
        if (GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE) {
            ssrTex = tex
            ssrBytesPerPixel = spec.bytesPerPixel
            activeSsrTarget = spec
            return true
        }
        GLES20.glFramebufferTexture2D(
            GLES20.GL_FRAMEBUFFER,
            GLES20.GL_COLOR_ATTACHMENT0,
            GLES20.GL_TEXTURE_2D,
            0,
            0,
        )
        GLES20.glDeleteTextures(1, intArrayOf(tex), 0)
    }
    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
    destroySsrFbo()
    return false
}

internal fun GlesPostBloomPass.destroySsrFbo() {
    if (ssrFbo != 0) GLES20.glDeleteFramebuffers(1, intArrayOf(ssrFbo), 0)
    if (ssrTex != 0) GLES20.glDeleteTextures(1, intArrayOf(ssrTex), 0)
    ssrFbo = 0
    ssrTex = 0
    ssrBytesPerPixel = 0
    activeSsrTarget = GlesOffscreenFormatPolicy.SPEC_RGBA8
}

internal fun GlesPostBloomPass.destroyDofFbos() {
    val fbos = intArrayOf(dofFboA, dofFboB).filter { it != 0 }.toIntArray()
    if (fbos.isNotEmpty()) GLES20.glDeleteFramebuffers(fbos.size, fbos, 0)
    val texs = intArrayOf(dofTexA, dofTexB).filter { it != 0 }.toIntArray()
    if (texs.isNotEmpty()) GLES20.glDeleteTextures(texs.size, texs, 0)
    dofFboA = 0
    dofFboB = 0
    dofTexA = 0
    dofTexB = 0
}

internal fun GlesPostBloomPass.allocateMsaaFbo(
    width: Int,
    height: Int,
    samples: Int,
    colorSpec: GlesColorTargetSpec,
): Boolean {
    destroyMsaaFbo()
    if (!isEs3 || samples < GlesAntiAliasingPolicy.MIN_MSAA_SAMPLES) return false
    val fbos = IntArray(1)
    GLES20.glGenFramebuffers(1, fbos, 0)
    sceneMsaaFbo = fbos[0]
    if (sceneMsaaFbo == 0) return false

    val rbs = IntArray(2)
    GLES20.glGenRenderbuffers(2, rbs, 0)
    sceneMsaaColorRb = rbs[0]
    sceneMsaaDepthRb = rbs[1]
    if (sceneMsaaColorRb == 0 || sceneMsaaDepthRb == 0) {
        destroyMsaaFbo()
        return false
    }

    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, sceneMsaaFbo)

    if (!GlesPostBloomPass.drainGlErrors()) {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        destroyMsaaFbo()
        return false
    }
    GLES20.glBindRenderbuffer(GLES20.GL_RENDERBUFFER, sceneMsaaColorRb)
    GLES30.glRenderbufferStorageMultisample(
        GLES20.GL_RENDERBUFFER,
        samples,
        colorSpec.internalFormat,
        width,
        height,
    )
    GLES20.glBindRenderbuffer(GLES20.GL_RENDERBUFFER, 0)
    if (GLES20.glGetError() != GLES20.GL_NO_ERROR) {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        destroyMsaaFbo()
        return false
    }
    GLES20.glFramebufferRenderbuffer(
        GLES20.GL_FRAMEBUFFER,
        GLES20.GL_COLOR_ATTACHMENT0,
        GLES20.GL_RENDERBUFFER,
        sceneMsaaColorRb,
    )

    val chosenDepthFormat =
        GlesOffscreenFormatPolicy.selectDepthRenderbufferFormat(isEs3 = true) { depthFormat ->
            if (!GlesPostBloomPass.drainGlErrors()) return@selectDepthRenderbufferFormat false
            GLES20.glBindRenderbuffer(GLES20.GL_RENDERBUFFER, sceneMsaaDepthRb)
            GLES30.glRenderbufferStorageMultisample(
                GLES20.GL_RENDERBUFFER,
                samples,
                depthFormat,
                width,
                height,
            )
            GLES20.glBindRenderbuffer(GLES20.GL_RENDERBUFFER, 0)
            if (GLES20.glGetError() != GLES20.GL_NO_ERROR) return@selectDepthRenderbufferFormat false
            GLES20.glFramebufferRenderbuffer(
                GLES20.GL_FRAMEBUFFER,
                GLES20.GL_DEPTH_ATTACHMENT,
                GLES20.GL_RENDERBUFFER,
                sceneMsaaDepthRb,
            )
            GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE
        }
    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
    if (chosenDepthFormat == null) {
        destroyMsaaFbo()
        return false
    }
    allocatedMsaaSamples = samples
    msaaColorBytesPerPixel = colorSpec.bytesPerPixel
    msaaDepthBytesPerPixel = GlesOffscreenFormatPolicy.depthBytesPerPixel(chosenDepthFormat)
    return true
}

internal fun GlesPostBloomPass.destroyMsaaFbo() {
    if (sceneMsaaFbo != 0) GLES20.glDeleteFramebuffers(1, intArrayOf(sceneMsaaFbo), 0)
    val rbs = intArrayOf(sceneMsaaColorRb, sceneMsaaDepthRb).filter { it != 0 }.toIntArray()
    if (rbs.isNotEmpty()) GLES20.glDeleteRenderbuffers(rbs.size, rbs, 0)
    sceneMsaaFbo = 0
    sceneMsaaColorRb = 0
    sceneMsaaDepthRb = 0
    allocatedMsaaSamples = 0
    msaaColorBytesPerPixel = 0
    msaaDepthBytesPerPixel = 0
}

internal fun GlesPostBloomPass.allocateFxaaLdrFbo(
    width: Int,
    height: Int,
): Boolean {
    destroyFxaaLdrFbo()
    if (!isEs3) return false
    val fbos = IntArray(1)
    GLES20.glGenFramebuffers(1, fbos, 0)
    fxaaLdrFbo = fbos[0]
    if (fxaaLdrFbo == 0) return false

    fxaaLdrTex = createColorTexture(width, height, GlesOffscreenFormatPolicy.SPEC_RGBA8)
    if (fxaaLdrTex == 0) {
        destroyFxaaLdrFbo()
        return false
    }

    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fxaaLdrFbo)
    GLES20.glFramebufferTexture2D(
        GLES20.GL_FRAMEBUFFER,
        GLES20.GL_COLOR_ATTACHMENT0,
        GLES20.GL_TEXTURE_2D,
        fxaaLdrTex,
        0,
    )
    if (GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) != GLES20.GL_FRAMEBUFFER_COMPLETE) {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        destroyFxaaLdrFbo()
        return false
    }
    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
    return true
}

internal fun GlesPostBloomPass.destroyFxaaLdrFbo() {
    if (fxaaLdrFbo != 0) GLES20.glDeleteFramebuffers(1, intArrayOf(fxaaLdrFbo), 0)
    if (fxaaLdrTex != 0) GLES20.glDeleteTextures(1, intArrayOf(fxaaLdrTex), 0)
    fxaaLdrFbo = 0
    fxaaLdrTex = 0
}

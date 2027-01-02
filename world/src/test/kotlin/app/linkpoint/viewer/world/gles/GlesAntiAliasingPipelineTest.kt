package app.linkpoint.viewer.world.gles

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.diagnostics.MaterialCompileRecord
import app.linkpoint.viewer.world.AntiAliasingMode
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Pure-JVM unit tests for the hybrid OpenGL ES 3.0 MSAA resolve and FXAA post-process pipeline:
 * - [GlesAntiAliasingPolicy] mode resolution, sample clamping, and fallback gates
 * - [GlesOffscreenAllocationPlan] transitions and reallocation detection
 * - [GlesFramebufferInvalidationPolicy.msaaPostResolveAttachments] TBDR discard behavior
 * - [GlesEglConfigPolicy] ES 3.0 single-sample vs ES 2.0 MSAA-with-fallback attribute lists
 * - [resolveGlesOffscreenPostProgram] FXAA shader gating
 * - [GlesShaderCatalog] FXAA shader invariants across ES 3.0 and ES 2.0 dialects
 */
class GlesAntiAliasingPipelineTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun `policy disables AA when NONE is requested`() {
        val plan = GlesAntiAliasingPolicy.resolve(
            requestedMode = AntiAliasingMode.NONE,
            isEs3 = true,
            maxSamples = 4,
        )
        assertEquals(GlesEffectiveAntiAliasing.NONE, plan.effectiveMode)
        assertFalse(plan.useFxaa)
        assertFalse(plan.useMsaaFbo)
        assertEquals(0, plan.msaaSamples)
        assertFalse(plan.requiresOffscreenScene)
    }

    @Test
    fun `policy maps FXAA and TAA to FXAA on ES 3_0`() {
        for (mode in listOf(AntiAliasingMode.FXAA, AntiAliasingMode.TAA)) {
            val plan = GlesAntiAliasingPolicy.resolve(
                requestedMode = mode,
                isEs3 = true,
                maxSamples = 4,
            )
            assertEquals(mode, plan.requestedMode)
            assertEquals(GlesEffectiveAntiAliasing.FXAA, plan.effectiveMode)
            assertTrue(plan.useFxaa)
            assertFalse(plan.useMsaaFbo)
            assertEquals(0, plan.msaaSamples)
            assertTrue(plan.requiresOffscreenScene)
        }
    }

    @Test
    fun `policy resolves MSAA_4X clamped to driver GL_MAX_SAMPLES on ES 3_0`() {
        val clampedTo4 = GlesAntiAliasingPolicy.resolve(
            requestedMode = AntiAliasingMode.MSAA_4X,
            isEs3 = true,
            maxSamples = 8,
        )
        assertEquals(GlesEffectiveAntiAliasing.MSAA, clampedTo4.effectiveMode)
        assertFalse(clampedTo4.useFxaa)
        assertTrue(clampedTo4.useMsaaFbo)
        assertEquals(4, clampedTo4.msaaSamples)
        assertTrue(clampedTo4.requiresOffscreenScene)

        val clampedTo2 = GlesAntiAliasingPolicy.resolve(
            requestedMode = AntiAliasingMode.MSAA_4X,
            isEs3 = true,
            maxSamples = 2,
        )
        assertEquals(GlesEffectiveAntiAliasing.MSAA, clampedTo2.effectiveMode)
        assertTrue(clampedTo2.useMsaaFbo)
        assertEquals(2, clampedTo2.msaaSamples)
    }

    @Test
    fun `policy falls back from MSAA_4X to FXAA on low maxSamples, msaaUnsupported, DoF, or depth texture conflict`() {
        val lowSamples = GlesAntiAliasingPolicy.resolve(
            requestedMode = AntiAliasingMode.MSAA_4X,
            isEs3 = true,
            maxSamples = 1,
        )
        assertEquals(GlesEffectiveAntiAliasing.FXAA, lowSamples.effectiveMode)
        assertTrue(lowSamples.useFxaa)
        assertFalse(lowSamples.useMsaaFbo)
        assertEquals(0, lowSamples.msaaSamples)

        val unsupported = GlesAntiAliasingPolicy.resolve(
            requestedMode = AntiAliasingMode.MSAA_4X,
            isEs3 = true,
            maxSamples = 4,
            msaaUnsupported = true,
        )
        assertEquals(GlesEffectiveAntiAliasing.FXAA, unsupported.effectiveMode)
        assertTrue(unsupported.useFxaa)
        assertFalse(unsupported.useMsaaFbo)

        val dofConflict = GlesAntiAliasingPolicy.resolve(
            requestedMode = AntiAliasingMode.MSAA_4X,
            isEs3 = true,
            maxSamples = 4,
            dofActive = true,
        )
        assertEquals(GlesEffectiveAntiAliasing.FXAA, dofConflict.effectiveMode)
        assertTrue(dofConflict.useFxaa)
        assertFalse(dofConflict.useMsaaFbo)

        val depthConflict = GlesAntiAliasingPolicy.resolve(
            requestedMode = AntiAliasingMode.MSAA_4X,
            isEs3 = true,
            maxSamples = 4,
            dofActive = false,
            depthTextureRequired = true,
        )
        assertEquals(GlesEffectiveAntiAliasing.FXAA, depthConflict.effectiveMode)
        assertTrue(depthConflict.useFxaa)
        assertFalse(depthConflict.useMsaaFbo)
    }

    @Test
    fun `policy disables optional AA on software renderer, disallowed optional post, or broken FBO`() {
        for (mode in listOf(AntiAliasingMode.FXAA, AntiAliasingMode.TAA, AntiAliasingMode.MSAA_4X)) {
            val software = GlesAntiAliasingPolicy.resolve(
                requestedMode = mode,
                isEs3 = true,
                maxSamples = 4,
                isSoftwareRenderer = true,
            )
            assertEquals(GlesEffectiveAntiAliasing.NONE, software.effectiveMode)
            assertFalse(software.requiresOffscreenScene)

            val constrained = GlesAntiAliasingPolicy.resolve(
                requestedMode = mode,
                isEs3 = true,
                maxSamples = 4,
                allowOptionalPost = false,
            )
            assertEquals(GlesEffectiveAntiAliasing.NONE, constrained.effectiveMode)
            assertFalse(constrained.requiresOffscreenScene)

            val brokenFbo = GlesAntiAliasingPolicy.resolve(
                requestedMode = mode,
                isEs3 = true,
                maxSamples = 4,
                fboBroken = true,
            )
            assertEquals(GlesEffectiveAntiAliasing.NONE, brokenFbo.effectiveMode)
            assertFalse(brokenFbo.requiresOffscreenScene)
        }
    }

    @Test
    fun `policy keeps ES 2_0 offscreen disabled and reports EGL MSAA only when available`() {
        val es2Fxaa = GlesAntiAliasingPolicy.resolve(
            requestedMode = AntiAliasingMode.FXAA,
            isEs3 = false,
            maxSamples = 0,
            es2EglMsaaSamples = 4,
        )
        assertEquals(GlesEffectiveAntiAliasing.NONE, es2Fxaa.effectiveMode)
        assertFalse(es2Fxaa.requiresOffscreenScene)
        assertFalse(es2Fxaa.useFxaa)
        assertFalse(es2Fxaa.useMsaaFbo)

        val es2MsaaSupported = GlesAntiAliasingPolicy.resolve(
            requestedMode = AntiAliasingMode.MSAA_4X,
            isEs3 = false,
            maxSamples = 0,
            es2EglMsaaSamples = 4,
        )
        assertEquals(GlesEffectiveAntiAliasing.ES2_EGL_MSAA, es2MsaaSupported.effectiveMode)
        assertEquals(4, es2MsaaSupported.msaaSamples)
        assertFalse(es2MsaaSupported.useMsaaFbo)
        assertFalse(es2MsaaSupported.requiresOffscreenScene)

        val es2MsaaUnavailable = GlesAntiAliasingPolicy.resolve(
            requestedMode = AntiAliasingMode.MSAA_4X,
            isEs3 = false,
            maxSamples = 0,
            es2EglMsaaSamples = 0,
        )
        assertEquals(GlesEffectiveAntiAliasing.NONE, es2MsaaUnavailable.effectiveMode)
        assertEquals(0, es2MsaaUnavailable.msaaSamples)
        assertFalse(es2MsaaUnavailable.requiresOffscreenScene)
    }

    @Test
    fun `allocation plan handles NONE, FXAA-only, FXAA-with-post, direct MSAA, and MSAA-with-post transitions`() {
        val nonePlan = GlesPostBloomPass.resolveAllocationPlan(
            isEs3 = true,
            fboBroken = false,
            sceneWidth = 1080,
            sceneHeight = 1920,
            wantOffscreenScene = false,
            wantBloom = false,
            wantDofDepth = false,
        )
        assertFalse(nonePlan.allocateAnyTarget)
        assertFalse(nonePlan.allocateSceneFbo)
        assertFalse(nonePlan.allocateMsaaFbo)
        assertFalse(nonePlan.allocateFxaaLdrFbo)

        val fxaaOnlyPlan = GlesPostBloomPass.resolveAllocationPlan(
            isEs3 = true,
            fboBroken = false,
            sceneWidth = 1080,
            sceneHeight = 1920,
            wantOffscreenScene = true,
            wantBloom = false,
            wantDofDepth = false,
            preferHdrColorTarget = false,
            wantFxaaLdrTarget = false,
        )
        assertTrue(fxaaOnlyPlan.allocateSceneFbo)
        assertFalse(fxaaOnlyPlan.preferHdrColorTarget)
        assertFalse(fxaaOnlyPlan.allocateFxaaLdrFbo)
        assertFalse(fxaaOnlyPlan.allocateMsaaFbo)

        val fxaaPostPlan = GlesPostBloomPass.resolveAllocationPlan(
            isEs3 = true,
            fboBroken = false,
            sceneWidth = 1080,
            sceneHeight = 1920,
            wantOffscreenScene = true,
            wantBloom = true,
            wantDofDepth = false,
            preferHdrColorTarget = true,
            wantFxaaLdrTarget = true,
        )
        assertTrue(fxaaPostPlan.allocateSceneFbo)
        assertTrue(fxaaPostPlan.preferHdrColorTarget)
        assertTrue(fxaaPostPlan.allocateFxaaLdrFbo)
        assertFalse(fxaaPostPlan.allocateMsaaFbo)

        val msaaDirectPlan = GlesPostBloomPass.resolveAllocationPlan(
            isEs3 = true,
            fboBroken = false,
            sceneWidth = 1080,
            sceneHeight = 1920,
            wantOffscreenScene = true,
            wantBloom = false,
            wantDofDepth = false,
            preferHdrColorTarget = false,
            wantMsaaSamples = 4,
            needSceneResolveTarget = false,
        )
        assertTrue(msaaDirectPlan.allocateAnyTarget)
        assertTrue(msaaDirectPlan.allocateMsaaFbo)
        assertEquals(4, msaaDirectPlan.msaaSamples)
        assertFalse(msaaDirectPlan.allocateSceneFbo)
        assertFalse(msaaDirectPlan.allocateFxaaLdrFbo)

        val msaaPostPlan = GlesPostBloomPass.resolveAllocationPlan(
            isEs3 = true,
            fboBroken = false,
            sceneWidth = 1080,
            sceneHeight = 1920,
            wantOffscreenScene = true,
            wantBloom = true,
            wantDofDepth = false,
            preferHdrColorTarget = true,
            wantMsaaSamples = 4,
            needSceneResolveTarget = true,
        )
        assertTrue(msaaPostPlan.allocateMsaaFbo)
        assertEquals(4, msaaPostPlan.msaaSamples)
        assertTrue(msaaPostPlan.allocateSceneFbo)
        assertFalse(msaaPostPlan.allocateFxaaLdrFbo)

        // DoF depth requirement disables MSAA FBO cleanly in favor of single-sample depth texture.
        val msaaDofConflictPlan = GlesPostBloomPass.resolveAllocationPlan(
            isEs3 = true,
            fboBroken = false,
            sceneWidth = 1080,
            sceneHeight = 1920,
            wantOffscreenScene = true,
            wantBloom = false,
            wantDofDepth = true,
            wantMsaaSamples = 4,
            wantFxaaLdrTarget = true,
        )
        assertFalse(msaaDofConflictPlan.allocateMsaaFbo)
        assertEquals(0, msaaDofConflictPlan.msaaSamples)
        assertTrue(msaaDofConflictPlan.allocateSceneFbo)
        assertTrue(msaaDofConflictPlan.allocateDepthTexture)
        assertTrue(msaaDofConflictPlan.allocateFxaaLdrFbo)

        // Transitioning between FXAA and MSAA triggers reallocation without needing EGL teardown.
        assertTrue(
            GlesPostBloomPass.needsSceneFboReallocation(
                hasSceneFbo = true,
                allocatedWidth = 1080,
                allocatedHeight = 1920,
                allocatedHdrRequested = false,
                depthTexAllocated = false,
                plan = msaaDirectPlan,
                hasMsaaFbo = false,
                allocatedMsaaSamples = 0,
            ),
        )
        assertFalse(
            GlesPostBloomPass.needsSceneFboReallocation(
                hasSceneFbo = false,
                allocatedWidth = 1080,
                allocatedHeight = 1920,
                allocatedHdrRequested = false,
                depthTexAllocated = false,
                plan = msaaDirectPlan,
                hasMsaaFbo = true,
                allocatedMsaaSamples = 4,
            ),
        )
    }

    @Test
    fun `allocated target byte accounting includes MSAA renderbuffers and FXAA LDR target`() {
        val msaaBytes = GlesPostBloomPass.computeAllocatedTargetBytes(
            fboWidth = 100,
            fboHeight = 200,
            hasSceneColor = false,
            colorBytesPerPixel = 4,
            hasSceneDepth = false,
            sceneDepthBytesPerPixel = 0,
            msaaSamples = 4,
            hasMsaaColor = true,
            msaaColorBytesPerPixel = 4,
            hasMsaaDepth = true,
            msaaDepthBytesPerPixel = 3,
        )
        // 100 * 200 * (4 + 3) * 4 samples = 560_000 bytes
        assertEquals(560_000L, msaaBytes)

        val fxaaLdrBytes = GlesPostBloomPass.computeAllocatedTargetBytes(
            fboWidth = 100,
            fboHeight = 200,
            hasSceneColor = true,
            colorBytesPerPixel = 4,
            hasSceneDepth = true,
            sceneDepthBytesPerPixel = 3,
            hasFxaaLdrColor = true,
        )
        // 100 * 200 * (4 + 3 + 4) = 220_000 bytes
        assertEquals(220_000L, fxaaLdrBytes)
    }

    @Test
    fun `framebuffer invalidation policy discards MSAA color and depth on ES 3_0 only`() {
        val es3Attachments = GlesFramebufferInvalidationPolicy.msaaPostResolveAttachments(isEs3 = true)
        assertArrayEquals(
            intArrayOf(
                GlesFramebufferInvalidationPolicy.GL_COLOR_ATTACHMENT0,
                GlesFramebufferInvalidationPolicy.GL_DEPTH_ATTACHMENT,
            ),
            es3Attachments,
        )
        assertSame(
            es3Attachments,
            GlesFramebufferInvalidationPolicy.msaaPostResolveAttachments(isEs3 = true),
        )
        assertArrayEquals(
            intArrayOf(),
            GlesFramebufferInvalidationPolicy.msaaPostResolveAttachments(isEs3 = false),
        )
    }

    @Test
    fun `ES 2_0 window MSAA gate allows MSAA only for MSAA_4X on non-constrained devices without battery saver`() {
        for (tier in DeviceTier.entries) {
            for (mode in AntiAliasingMode.entries) {
                for (batterySaver in listOf(false, true)) {
                    val expected = mode == AntiAliasingMode.MSAA_4X &&
                        tier != DeviceTier.CONSTRAINED &&
                        !batterySaver
                    assertEquals(
                        "mode=$mode tier=$tier batterySaver=$batterySaver",
                        expected,
                        GlesAntiAliasingPolicy.shouldAllowEs2WindowMsaa(
                            requestedMode = mode,
                            deviceTier = tier,
                            batterySaverEnabled = batterySaver,
                        ),
                    )
                }
            }
        }
    }

    @Test
    fun `EGL config policy keeps ES 3_0 single-sample and gates ES 2_0 MSAA probing on allowEs2WindowMsaa`() {
        for (allowMsaa in listOf(false, true)) {
            val es3Candidates = GlesEglConfigPolicy.buildConfigCandidates(
                preferEs3 = true,
                allowEs2WindowMsaa = allowMsaa,
            )
            assertEquals(2, es3Candidates.size)
            assertEquals(listOf(0, 0), es3Candidates.map { it.msaaSamples })
            assertEquals(listOf(24, 16), es3Candidates.map { it.depthBits })
            assertTrue(
                es3Candidates.none { candidate ->
                    candidate.attribs.any {
                        it == GlesEglConfigPolicy.EGL_SAMPLE_BUFFERS || it == GlesEglConfigPolicy.EGL_SAMPLES
                    }
                },
            )
        }

        val es2DefaultCandidates = GlesEglConfigPolicy.buildConfigCandidates(preferEs3 = false)
        assertEquals(2, es2DefaultCandidates.size)
        assertEquals(listOf(0, 0), es2DefaultCandidates.map { it.msaaSamples })
        assertEquals(listOf(24, 16), es2DefaultCandidates.map { it.depthBits })
        assertTrue(
            es2DefaultCandidates.none { candidate ->
                candidate.attribs.any {
                    it == GlesEglConfigPolicy.EGL_SAMPLE_BUFFERS || it == GlesEglConfigPolicy.EGL_SAMPLES
                }
            },
        )

        val es2SingleSampleCandidates = GlesEglConfigPolicy.buildConfigCandidates(
            preferEs3 = false,
            allowEs2WindowMsaa = false,
        )
        assertEquals(es2DefaultCandidates, es2SingleSampleCandidates)

        val es2MsaaCandidates = GlesEglConfigPolicy.buildConfigCandidates(
            preferEs3 = false,
            allowEs2WindowMsaa = true,
        )
        assertEquals(6, es2MsaaCandidates.size)
        assertEquals(listOf(4, 4, 2, 2, 0, 0), es2MsaaCandidates.map { it.msaaSamples })
        assertEquals(listOf(24, 16, 24, 16, 24, 16), es2MsaaCandidates.map { it.depthBits })
        for (candidate in es2MsaaCandidates.take(4)) {
            assertTrue(candidate.attribs.contains(GlesEglConfigPolicy.EGL_SAMPLE_BUFFERS))
            assertTrue(candidate.attribs.contains(GlesEglConfigPolicy.EGL_SAMPLES))
        }
        for (candidate in es2MsaaCandidates.drop(4)) {
            assertFalse(candidate.attribs.contains(GlesEglConfigPolicy.EGL_SAMPLE_BUFFERS))
            assertFalse(candidate.attribs.contains(GlesEglConfigPolicy.EGL_SAMPLES))
        }
    }

    @Test
    fun `resolveGlesOffscreenPostProgram enables POST_BLOOM for FXAA-only on ES 3_0`() {
        val lib = GlesShaderLibrary(
            preferEs3 = true,
            compilerDelegate = { id ->
                GlesProgram(
                    id = id,
                    handle = 42,
                    glslVersionLabel = "gles30",
                    maxBones = 0,
                ) to MaterialCompileRecord(
                    name = id.programName,
                    source = "gles30",
                    sizeBytes = 128,
                    compileMs = 0L,
                    error = null,
                )
            },
        )

        assertNotNull(
            resolveGlesOffscreenPostProgram(
                lib = lib,
                isEs3 = true,
                bloomEnabled = false,
                gradeActive = false,
                allowOptionalPost = true,
                fxaaActive = true,
            ),
        )
        assertNull(
            resolveGlesOffscreenPostProgram(
                lib = lib,
                isEs3 = true,
                bloomEnabled = false,
                gradeActive = false,
                allowOptionalPost = false,
                fxaaActive = true,
            ),
        )
        assertNull(
            resolveGlesOffscreenPostProgram(
                lib = lib,
                isEs3 = false,
                bloomEnabled = false,
                gradeActive = false,
                allowOptionalPost = true,
                fxaaActive = true,
            ),
        )
    }

    @Test
    fun `POST_BLOOM shader contains portable FXAA luminance edge-smoothing stage for ES 3_0 and ES 2_0`() {
        for (useEs3 in listOf(true, false)) {
            val pair = GlesShaderCatalog.shaderPair(GlesShaderProgramId.POST_BLOOM, useEs3 = useEs3)
            val frag = pair.fragmentSource
            assertTrue("Expected uPassMode == 9 branch for useEs3=$useEs3", frag.contains("uPassMode == 9"))
            assertTrue("Expected fxaaLuma helper for useEs3=$useEs3", frag.contains("float fxaaLuma(vec3 rgb)"))
            assertTrue(
                "Expected perceptual sRGB luma weights for useEs3=$useEs3",
                frag.contains("vec3(0.299, 0.587, 0.114)"),
            )
            assertFalse("Must not use ES 3.1+ texelFetch in FXAA", frag.contains("texelFetch"))
            assertFalse("Must not use sampler2DMS", frag.contains("sampler2DMS"))
            if (useEs3) {
                assertTrue(frag.contains("#version 300 es"))
                assertTrue(frag.contains("texture(uSceneTex,"))
                assertFalse(frag.contains("texture2D("))
            } else {
                assertTrue(frag.contains("texture2D(uSceneTex,"))
                assertFalse(frag.contains("#version 300 es"))
            }
        }
    }

    @Test
    fun `ES 2_0 MSAA reconciliation detects mismatches on ES 2_0 only and stabilizes on hardware fallback`() {
        // ES 3.0 never recreates the EGL context for window MSAA policy changes.
        for (allowMsaa in listOf(false, true)) {
            for (samples in listOf(0, 2, 4)) {
                for (fallback in listOf(false, true)) {
                    assertFalse(
                        "ES 3.0 must never rebuild (allow=$allowMsaa samples=$samples fallback=$fallback)",
                        GlesAntiAliasingPolicy.shouldReinitializeEs2ContextForWindowMsaa(
                            isEs3 = true,
                            allowEs2WindowMsaa = allowMsaa,
                            eglConfigSamples = samples,
                            es2WindowMsaaHardwareFallback = fallback,
                        ),
                    )
                }
            }
        }

        // ES 2.0 mismatch detection when hardware fallback is not active.
        assertTrue(
            GlesAntiAliasingPolicy.shouldReinitializeEs2ContextForWindowMsaa(
                isEs3 = false,
                allowEs2WindowMsaa = true,
                eglConfigSamples = 0,
                es2WindowMsaaHardwareFallback = false,
            ),
        )
        assertFalse(
            GlesAntiAliasingPolicy.shouldReinitializeEs2ContextForWindowMsaa(
                isEs3 = false,
                allowEs2WindowMsaa = true,
                eglConfigSamples = 4,
                es2WindowMsaaHardwareFallback = false,
            ),
        )
        assertFalse(
            GlesAntiAliasingPolicy.shouldReinitializeEs2ContextForWindowMsaa(
                isEs3 = false,
                allowEs2WindowMsaa = true,
                eglConfigSamples = 2,
                es2WindowMsaaHardwareFallback = false,
            ),
        )
        assertTrue(
            GlesAntiAliasingPolicy.shouldReinitializeEs2ContextForWindowMsaa(
                isEs3 = false,
                allowEs2WindowMsaa = false,
                eglConfigSamples = 4,
                es2WindowMsaaHardwareFallback = false,
            ),
        )
        assertTrue(
            GlesAntiAliasingPolicy.shouldReinitializeEs2ContextForWindowMsaa(
                isEs3 = false,
                allowEs2WindowMsaa = false,
                eglConfigSamples = 2,
                es2WindowMsaaHardwareFallback = false,
            ),
        )
        assertFalse(
            GlesAntiAliasingPolicy.shouldReinitializeEs2ContextForWindowMsaa(
                isEs3 = false,
                allowEs2WindowMsaa = false,
                eglConfigSamples = 0,
                es2WindowMsaaHardwareFallback = false,
            ),
        )

        // ES 2.0 driver zero-sample fallback stability: do not loop while MSAA stays requested.
        assertFalse(
            GlesAntiAliasingPolicy.shouldReinitializeEs2ContextForWindowMsaa(
                isEs3 = false,
                allowEs2WindowMsaa = true,
                eglConfigSamples = 0,
                es2WindowMsaaHardwareFallback = true,
            ),
        )
        assertFalse(
            GlesAntiAliasingPolicy.shouldReinitializeEs2ContextForWindowMsaa(
                isEs3 = false,
                allowEs2WindowMsaa = false,
                eglConfigSamples = 0,
                es2WindowMsaaHardwareFallback = true,
            ),
        )
    }

    @Test
    fun `ES 2_0 hardware fallback flag is set only when ES 2_0 MSAA probe falls back below min samples`() {
        assertFalse(
            GlesAntiAliasingPolicy.isEs2WindowMsaaHardwareFallback(
                preferEs3 = true,
                allowEs2WindowMsaa = true,
                chosenSamples = 0,
            ),
        )
        assertFalse(
            GlesAntiAliasingPolicy.isEs2WindowMsaaHardwareFallback(
                preferEs3 = false,
                allowEs2WindowMsaa = false,
                chosenSamples = 0,
            ),
        )
        assertFalse(
            GlesAntiAliasingPolicy.isEs2WindowMsaaHardwareFallback(
                preferEs3 = false,
                allowEs2WindowMsaa = true,
                chosenSamples = 4,
            ),
        )
        assertFalse(
            GlesAntiAliasingPolicy.isEs2WindowMsaaHardwareFallback(
                preferEs3 = false,
                allowEs2WindowMsaa = true,
                chosenSamples = 2,
            ),
        )
        assertTrue(
            GlesAntiAliasingPolicy.isEs2WindowMsaaHardwareFallback(
                preferEs3 = false,
                allowEs2WindowMsaa = true,
                chosenSamples = 0,
            ),
        )
        assertTrue(
            GlesAntiAliasingPolicy.isEs2WindowMsaaHardwareFallback(
                preferEs3 = false,
                allowEs2WindowMsaa = true,
                chosenSamples = 1,
            ),
        )
    }

    @Test
    fun `ES 2_0 runtime mode, battery saver, and device tier transitions trigger single controlled rebuilds`() {
        var eglSamples = 4
        var hardwareFallback = false
        var rebuildCount = 0

        fun reconcile(
            mode: AntiAliasingMode,
            tier: DeviceTier = DeviceTier.STANDARD,
            batterySaver: Boolean = false,
            driverSupportsMsaa: Boolean = true,
        ): Boolean = GlesAntiAliasingPolicy.reconcileEs2WindowMsaa(
            isInitialized = true,
            isEs3 = false,
            requestedMode = mode,
            deviceTier = tier,
            batterySaverEnabled = batterySaver,
            eglConfigSamples = eglSamples,
            es2WindowMsaaHardwareFallback = hardwareFallback,
            onRebuild = { allowMsaa ->
                rebuildCount++
                eglSamples = if (allowMsaa && driverSupportsMsaa) 4 else 0
                hardwareFallback = GlesAntiAliasingPolicy.isEs2WindowMsaaHardwareFallback(
                    preferEs3 = false,
                    allowEs2WindowMsaa = allowMsaa,
                    chosenSamples = eglSamples,
                )
            },
        )

        // Persisted MSAA_4X seeded before initial attach matches 4x config with zero rebuilds.
        assertFalse(reconcile(mode = AntiAliasingMode.MSAA_4X))
        assertEquals(0, rebuildCount)
        assertEquals(
            GlesEffectiveAntiAliasing.ES2_EGL_MSAA,
            GlesAntiAliasingPolicy.resolve(
                requestedMode = AntiAliasingMode.MSAA_4X,
                isEs3 = false,
                maxSamples = 0,
                allowOptionalPost = true,
                es2EglMsaaSamples = eglSamples,
            ).effectiveMode,
        )

        // Toggle MSAA_4X -> NONE triggers exactly one rebuild to 0 samples.
        assertTrue(reconcile(mode = AntiAliasingMode.NONE))
        assertEquals(1, rebuildCount)
        assertEquals(0, eglSamples)
        assertFalse(reconcile(mode = AntiAliasingMode.NONE))
        assertEquals(1, rebuildCount)
        assertEquals(
            GlesEffectiveAntiAliasing.NONE,
            GlesAntiAliasingPolicy.resolve(
                requestedMode = AntiAliasingMode.NONE,
                isEs3 = false,
                maxSamples = 0,
                allowOptionalPost = true,
                es2EglMsaaSamples = eglSamples,
            ).effectiveMode,
        )

        // Toggle NONE -> MSAA_4X triggers exactly one rebuild back to 4x samples.
        assertTrue(reconcile(mode = AntiAliasingMode.MSAA_4X))
        assertEquals(2, rebuildCount)
        assertEquals(4, eglSamples)

        // Enabling Battery Saver tears down 4x MSAA to 0 samples in one rebuild.
        assertTrue(reconcile(mode = AntiAliasingMode.MSAA_4X, batterySaver = true))
        assertEquals(3, rebuildCount)
        assertEquals(0, eglSamples)
        assertFalse(reconcile(mode = AntiAliasingMode.MSAA_4X, batterySaver = true))
        assertEquals(3, rebuildCount)
        assertEquals(
            GlesEffectiveAntiAliasing.NONE,
            GlesAntiAliasingPolicy.resolve(
                requestedMode = AntiAliasingMode.MSAA_4X,
                isEs3 = false,
                maxSamples = 0,
                allowOptionalPost = false,
                es2EglMsaaSamples = eglSamples,
            ).effectiveMode,
        )

        // Disabling Battery Saver restores 4x MSAA in one rebuild.
        assertTrue(reconcile(mode = AntiAliasingMode.MSAA_4X, batterySaver = false))
        assertEquals(4, rebuildCount)
        assertEquals(4, eglSamples)

        // Entering DeviceTier.CONSTRAINED tears down 4x MSAA to 0 samples in one rebuild.
        assertTrue(reconcile(mode = AntiAliasingMode.MSAA_4X, tier = DeviceTier.CONSTRAINED))
        assertEquals(5, rebuildCount)
        assertEquals(0, eglSamples)
        assertFalse(reconcile(mode = AntiAliasingMode.MSAA_4X, tier = DeviceTier.CONSTRAINED))
        assertEquals(5, rebuildCount)
        assertEquals(
            GlesEffectiveAntiAliasing.NONE,
            GlesAntiAliasingPolicy.resolve(
                requestedMode = AntiAliasingMode.MSAA_4X,
                isEs3 = false,
                maxSamples = 0,
                allowOptionalPost = false,
                es2EglMsaaSamples = eglSamples,
            ).effectiveMode,
        )

        // Leaving CONSTRAINED on a driver without ES 2.0 MSAA configs probes once and stabilizes.
        assertTrue(
            reconcile(
                mode = AntiAliasingMode.MSAA_4X,
                tier = DeviceTier.STANDARD,
                driverSupportsMsaa = false,
            ),
        )
        assertEquals(6, rebuildCount)
        assertEquals(0, eglSamples)
        assertTrue(hardwareFallback)
        assertFalse(
            reconcile(
                mode = AntiAliasingMode.MSAA_4X,
                tier = DeviceTier.STANDARD,
                driverSupportsMsaa = false,
            ),
        )
        assertEquals(6, rebuildCount)
        assertEquals(
            GlesEffectiveAntiAliasing.NONE,
            GlesAntiAliasingPolicy.resolve(
                requestedMode = AntiAliasingMode.MSAA_4X,
                isEs3 = false,
                maxSamples = 0,
                allowOptionalPost = true,
                es2EglMsaaSamples = eglSamples,
            ).effectiveMode,
        )
    }

    @Test
    fun `ES 3_0 runtime transitions never trigger EGL context rebuilds`() {
        var rebuildCount = 0
        for (mode in AntiAliasingMode.entries) {
            for (tier in DeviceTier.entries) {
                for (batterySaver in listOf(false, true)) {
                    assertFalse(
                        GlesAntiAliasingPolicy.reconcileEs2WindowMsaa(
                            isInitialized = true,
                            isEs3 = true,
                            requestedMode = mode,
                            deviceTier = tier,
                            batterySaverEnabled = batterySaver,
                            eglConfigSamples = 0,
                            es2WindowMsaaHardwareFallback = false,
                            onRebuild = { rebuildCount++ },
                        ),
                    )
                }
            }
        }
        assertEquals(0, rebuildCount)
    }

    @Test
    fun `per-format MSAA probe resolves zero float samples on standard ES 3_0 and preserves RGBA8 MSAA`() {
        val probedFormats = mutableListOf<Int>()
        val caps = GlesMsaaCapsPolicy.resolveCaps(
            glMajorVersion = 3,
            globalMaxSamples = 4,
            queryFormatMaxSamples = { internalFormat ->
                probedFormats.add(internalFormat)
                GlesMsaaCapsPolicy.resolveFormatMaxSamples(
                    globalMaxSamples = 4,
                    drainErrors = { true },
                    queryNumSampleCounts = {
                        when (internalFormat) {
                            GlesOffscreenFormatPolicy.GL_RGBA8 -> 2
                            else -> 0
                        }
                    },
                    querySamples = { bufSize ->
                        assertEquals(2, bufSize)
                        intArrayOf(4, 2)
                    },
                    getError = { 0 },
                )
            },
        )
        assertEquals(
            listOf(
                GlesOffscreenFormatPolicy.GL_RGBA8,
                GlesOffscreenFormatPolicy.GL_R11F_G11F_B10F,
                GlesOffscreenFormatPolicy.GL_RGBA16F,
            ),
            probedFormats,
        )
        assertEquals(4, caps.maxRgba8Samples)
        assertEquals(0, caps.maxR11fG11fB10fSamples)
        assertEquals(0, caps.maxRgba16fSamples)
        assertEquals(0, caps.maxHdrSamples)
        assertEquals(4, caps.maxSamplesForFormat(GlesOffscreenFormatPolicy.GL_RGBA8))
        assertEquals(0, caps.maxSamplesForFormat(GlesOffscreenFormatPolicy.GL_R11F_G11F_B10F))
        assertEquals(0, caps.maxSamplesForFormat(GlesOffscreenFormatPolicy.GL_RGBA16F))
    }

    @Test
    fun `per-format MSAA probe supports HDR float MSAA and clamps to global maxSamples`() {
        val caps = GlesMsaaCapsPolicy.resolveCaps(
            glMajorVersion = 3,
            globalMaxSamples = 4,
            queryFormatMaxSamples = { internalFormat ->
                GlesMsaaCapsPolicy.resolveFormatMaxSamples(
                    globalMaxSamples = 4,
                    drainErrors = { true },
                    queryNumSampleCounts = {
                        when (internalFormat) {
                            GlesOffscreenFormatPolicy.GL_RGBA8 -> 3
                            GlesOffscreenFormatPolicy.GL_R11F_G11F_B10F -> 1
                            GlesOffscreenFormatPolicy.GL_RGBA16F -> 2
                            else -> 0
                        }
                    },
                    querySamples = {
                        when (internalFormat) {
                            GlesOffscreenFormatPolicy.GL_RGBA8 -> intArrayOf(8, 4, 2)
                            GlesOffscreenFormatPolicy.GL_R11F_G11F_B10F -> intArrayOf(2)
                            GlesOffscreenFormatPolicy.GL_RGBA16F -> intArrayOf(4, 2)
                            else -> IntArray(0)
                        }
                    },
                    getError = { 0 },
                )
            },
        )
        assertEquals(4, caps.maxRgba8Samples)
        assertEquals(2, caps.maxR11fG11fB10fSamples)
        assertEquals(4, caps.maxRgba16fSamples)
        assertEquals(4, caps.maxHdrSamples)

        // ES 2.0 skips glGetInternalformativ probing completely.
        var es2Queried = false
        val es2Caps = GlesMsaaCapsPolicy.resolveCaps(
            glMajorVersion = 2,
            globalMaxSamples = 4,
            queryFormatMaxSamples = {
                es2Queried = true
                4
            },
        )
        assertFalse(es2Queried)
        assertEquals(GlesFormatMsaaCaps(), es2Caps)
    }

    @Test
    fun `per-format MSAA probe drains GL errors and treats failing formats as zero samples`() {
        var drainCount = 0
        var errorOnNumCounts = 0x0500 // GL_INVALID_ENUM
        val numCountErrorSamples = GlesMsaaCapsPolicy.resolveFormatMaxSamples(
            globalMaxSamples = 4,
            drainErrors = {
                drainCount++
                true
            },
            queryNumSampleCounts = { 2 },
            querySamples = { intArrayOf(4, 2) },
            getError = {
                val err = errorOnNumCounts
                errorOnNumCounts = 0
                err
            },
        )
        assertEquals(0, numCountErrorSamples)
        assertEquals(2, drainCount)

        var samplesDrainCount = 0
        var callIndex = 0
        val samplesQueryError = GlesMsaaCapsPolicy.resolveFormatMaxSamples(
            globalMaxSamples = 4,
            drainErrors = {
                samplesDrainCount++
                true
            },
            queryNumSampleCounts = { 2 },
            querySamples = { intArrayOf(4, 2) },
            getError = {
                callIndex++
                if (callIndex == 2) 0x0502 else 0 // GL_INVALID_OPERATION on GL_SAMPLES
            },
        )
        assertEquals(0, samplesQueryError)
        assertEquals(2, samplesDrainCount)
    }

    @Test
    fun `policy selects FXAA on frame one for unsupported HDR MSAA and recovers RGBA8 MSAA when HDR disables`() {
        // Frame 1 with HDR active on standard ES 3.0 (RGBA8=4x, HDR float=0x): immediately selects FXAA.
        val hdrFrameOne = GlesAntiAliasingPolicy.resolve(
            requestedMode = AntiAliasingMode.MSAA_4X,
            isEs3 = true,
            maxSamples = 4,
            preferHdrColorTarget = true,
            maxHdrSamples = 0,
            hdrMsaaUnsupported = false,
            msaaUnsupported = false,
        )
        assertEquals(GlesEffectiveAntiAliasing.FXAA, hdrFrameOne.effectiveMode)
        assertTrue(hdrFrameOne.useFxaa)
        assertFalse(hdrFrameOne.useMsaaFbo)
        assertEquals(0, hdrFrameOne.msaaSamples)
        assertTrue(hdrFrameOne.requiresOffscreenScene)

        // When HDR is supported at 2x or 4x, HDR frame uses hardware MSAA clamped to maxHdrSamples.
        val hdrSupported2x = GlesAntiAliasingPolicy.resolve(
            requestedMode = AntiAliasingMode.MSAA_4X,
            isEs3 = true,
            maxSamples = 4,
            preferHdrColorTarget = true,
            maxHdrSamples = 2,
            hdrMsaaUnsupported = false,
            msaaUnsupported = false,
        )
        assertEquals(GlesEffectiveAntiAliasing.MSAA, hdrSupported2x.effectiveMode)
        assertTrue(hdrSupported2x.useMsaaFbo)
        assertEquals(2, hdrSupported2x.msaaSamples)

        // Runtime HDR MSAA failure latches hdrMsaaUnsupported: HDR frames fall back to FXAA.
        val hdrLatched = GlesAntiAliasingPolicy.resolve(
            requestedMode = AntiAliasingMode.MSAA_4X,
            isEs3 = true,
            maxSamples = 4,
            preferHdrColorTarget = true,
            maxHdrSamples = 4,
            hdrMsaaUnsupported = true,
            msaaUnsupported = false,
        )
        assertEquals(GlesEffectiveAntiAliasing.FXAA, hdrLatched.effectiveMode)
        assertTrue(hdrLatched.useFxaa)
        assertFalse(hdrLatched.useMsaaFbo)

        // Once HDR post-processing disables, GL_RGBA8 hardware 4x MSAA recovers despite hdrMsaaUnsupported.
        val sdrRecovered = GlesAntiAliasingPolicy.resolve(
            requestedMode = AntiAliasingMode.MSAA_4X,
            isEs3 = true,
            maxSamples = 4,
            preferHdrColorTarget = false,
            maxHdrSamples = 0,
            hdrMsaaUnsupported = true,
            msaaUnsupported = false,
        )
        assertEquals(GlesEffectiveAntiAliasing.MSAA, sdrRecovered.effectiveMode)
        assertFalse(sdrRecovered.useFxaa)
        assertTrue(sdrRecovered.useMsaaFbo)
        assertEquals(4, sdrRecovered.msaaSamples)

        // Global msaaUnsupported still forces FXAA even on non-HDR GL_RGBA8.
        val sdrLatched = GlesAntiAliasingPolicy.resolve(
            requestedMode = AntiAliasingMode.MSAA_4X,
            isEs3 = true,
            maxSamples = 4,
            preferHdrColorTarget = false,
            maxHdrSamples = 0,
            hdrMsaaUnsupported = false,
            msaaUnsupported = true,
        )
        assertEquals(GlesEffectiveAntiAliasing.FXAA, sdrLatched.effectiveMode)
        assertTrue(sdrLatched.useFxaa)
        assertFalse(sdrLatched.useMsaaFbo)
    }

    @Test
    fun `allocation plan scopes hdrMsaaUnsupported to HDR targets and preserves RGBA8 MSAA`() {
        val hdrPlan = GlesPostBloomPass.resolveAllocationPlan(
            isEs3 = true,
            fboBroken = false,
            sceneWidth = 1080,
            sceneHeight = 1920,
            wantOffscreenScene = true,
            wantBloom = true,
            wantDofDepth = false,
            preferHdrColorTarget = true,
            wantMsaaSamples = 4,
            msaaUnsupported = false,
            hdrMsaaUnsupported = true,
            wantFxaaLdrTarget = true,
        )
        assertFalse(hdrPlan.allocateMsaaFbo)
        assertEquals(0, hdrPlan.msaaSamples)
        assertTrue(hdrPlan.allocateSceneFbo)
        assertTrue(hdrPlan.allocateFxaaLdrFbo)

        val sdrPlan = GlesPostBloomPass.resolveAllocationPlan(
            isEs3 = true,
            fboBroken = false,
            sceneWidth = 1080,
            sceneHeight = 1920,
            wantOffscreenScene = true,
            wantBloom = false,
            wantDofDepth = false,
            preferHdrColorTarget = false,
            wantMsaaSamples = 4,
            msaaUnsupported = false,
            hdrMsaaUnsupported = true,
            needSceneResolveTarget = false,
        )
        assertTrue(sdrPlan.allocateMsaaFbo)
        assertEquals(4, sdrPlan.msaaSamples)
        assertFalse(sdrPlan.allocateSceneFbo)
    }

    @Test
    fun `HDR color target candidates prioritize MSAA-capable float format to match sceneMsaaFbo`() {
        val rgba16fOnlyMsaa = GlesFormatMsaaCaps(
            maxRgba8Samples = 4,
            maxR11fG11fB10fSamples = 0,
            maxRgba16fSamples = 4,
        )
        assertEquals(
            listOf(
                GlesOffscreenFormatPolicy.SPEC_RGBA16F,
                GlesOffscreenFormatPolicy.SPEC_R11F_G11F_B10F,
                GlesOffscreenFormatPolicy.SPEC_RGBA8,
            ),
            GlesOffscreenFormatPolicy.colorTargetCandidates(
                isEs3 = true,
                requireHdr = true,
                wantMsaaSamples = 4,
                msaaFormatCaps = rgba16fOnlyMsaa,
            ),
        )

        // When MSAA is not requested, standard bandwidth-saving R11F_G11F_B10F preference is preserved.
        assertEquals(
            listOf(
                GlesOffscreenFormatPolicy.SPEC_R11F_G11F_B10F,
                GlesOffscreenFormatPolicy.SPEC_RGBA16F,
                GlesOffscreenFormatPolicy.SPEC_RGBA8,
            ),
            GlesOffscreenFormatPolicy.colorTargetCandidates(
                isEs3 = true,
                requireHdr = true,
                wantMsaaSamples = 0,
                msaaFormatCaps = rgba16fOnlyMsaa,
            ),
        )

        // When both HDR formats support 4x MSAA, R11F_G11F_B10F stays first.
        val bothHdrMsaa = GlesFormatMsaaCaps(
            maxRgba8Samples = 4,
            maxR11fG11fB10fSamples = 4,
            maxRgba16fSamples = 4,
        )
        assertEquals(
            listOf(
                GlesOffscreenFormatPolicy.SPEC_R11F_G11F_B10F,
                GlesOffscreenFormatPolicy.SPEC_RGBA16F,
                GlesOffscreenFormatPolicy.SPEC_RGBA8,
            ),
            GlesOffscreenFormatPolicy.colorTargetCandidates(
                isEs3 = true,
                requireHdr = true,
                wantMsaaSamples = 4,
                msaaFormatCaps = bothHdrMsaa,
            ),
        )
    }

    @Test
    fun `ES 2_0 window MSAA gate blocks MSAA on thermal throttling and CONSERVE budget tier`() {
        for (tier in DeviceTier.entries) {
            for (mode in AntiAliasingMode.entries) {
                for (batterySaver in listOf(false, true)) {
                    for (thermalThrottling in listOf(false, true)) {
                        for (conserveBudget in listOf(false, true)) {
                            val expected = mode == AntiAliasingMode.MSAA_4X &&
                                tier != DeviceTier.CONSTRAINED &&
                                !batterySaver &&
                                !thermalThrottling &&
                                !conserveBudget
                            assertEquals(
                                "mode=$mode tier=$tier batterySaver=$batterySaver " +
                                    "thermal=$thermalThrottling conserve=$conserveBudget",
                                expected,
                                GlesAntiAliasingPolicy.shouldAllowEs2WindowMsaa(
                                    requestedMode = mode,
                                    deviceTier = tier,
                                    batterySaverEnabled = batterySaver,
                                    thermalThrottling = thermalThrottling,
                                    conserveBudget = conserveBudget,
                                ),
                            )
                        }
                    }
                }
            }
        }
    }

    @Test
    fun `ES 2_0 MSAA sheds immediately on thermal or CONSERVE and suppresses rapid oscillation with cooldown`() {
        val cooldownNanos = 10_000_000_000L
        val cooldown = Es2WindowMsaaRecoveryCooldown(cooldownNanos = cooldownNanos)
        var eglSamples = 4
        var hardwareFallback = false
        var rebuildCount = 0

        fun reconcile(
            nowNanos: Long,
            thermalThrottling: Boolean = false,
            conserveBudget: Boolean = false,
            driverSupportsMsaa: Boolean = true,
            bypassCooldown: Boolean = false,
        ): Boolean = GlesAntiAliasingPolicy.reconcileEs2WindowMsaa(
            isInitialized = true,
            isEs3 = false,
            requestedMode = AntiAliasingMode.MSAA_4X,
            deviceTier = DeviceTier.STANDARD,
            batterySaverEnabled = false,
            eglConfigSamples = eglSamples,
            es2WindowMsaaHardwareFallback = hardwareFallback,
            thermalThrottling = thermalThrottling,
            conserveBudget = conserveBudget,
            recoveryCooldown = cooldown,
            nowNanos = nowNanos,
            bypassRecoveryCooldown = bypassCooldown,
            onRebuild = { allowMsaa ->
                rebuildCount++
                eglSamples = if (allowMsaa && driverSupportsMsaa) 4 else 0
                hardwareFallback = GlesAntiAliasingPolicy.isEs2WindowMsaaHardwareFallback(
                    preferEs3 = false,
                    allowEs2WindowMsaa = allowMsaa,
                    chosenSamples = eglSamples,
                )
            },
        )

        // Entering BudgetTier.CONSERVE sheds 4x EGL MSAA immediately.
        assertTrue(reconcile(nowNanos = 1_000_000_000L, conserveBudget = true))
        assertEquals(1, rebuildCount)
        assertEquals(0, eglSamples)
        assertTrue(cooldown.isRecoveryPending)

        // Oscillating out of CONSERVE and back into CONSERVE within the cooldown window triggers no rebuilds.
        assertFalse(reconcile(nowNanos = 2_000_000_000L, conserveBudget = false))
        assertEquals(1, rebuildCount)
        assertEquals(0, eglSamples)
        assertTrue(cooldown.isRecoveryPending)

        assertFalse(reconcile(nowNanos = 5_000_000_000L, conserveBudget = true))
        assertEquals(1, rebuildCount)
        assertEquals(0, eglSamples)

        // Leaving CONSERVE again restarts the healthy recovery timer at t = 6s.
        assertFalse(reconcile(nowNanos = 6_000_000_000L, conserveBudget = false))
        assertEquals(1, rebuildCount)
        assertEquals(0, eglSamples)

        // Still inside the 10s cooldown window at t = 15.999s (elapsed = 9.999s).
        assertFalse(reconcile(nowNanos = 15_999_999_999L, conserveBudget = false))
        assertEquals(1, rebuildCount)
        assertEquals(0, eglSamples)
        assertTrue(cooldown.isRecoveryPending)

        // Once sustained healthy interval reaches 10s (t = 16s), 4x EGL MSAA restores in one rebuild.
        assertTrue(reconcile(nowNanos = 16_000_000_000L, conserveBudget = false))
        assertEquals(2, rebuildCount)
        assertEquals(4, eglSamples)
        assertFalse(cooldown.isRecoveryPending)

        // Thermal throttling sheds 4x EGL MSAA immediately as well.
        assertTrue(reconcile(nowNanos = 20_000_000_000L, thermalThrottling = true))
        assertEquals(3, rebuildCount)
        assertEquals(0, eglSamples)
        assertTrue(cooldown.isRecoveryPending)

        // Thermal recovery stays suppressed until the full cooldown elapses.
        assertFalse(reconcile(nowNanos = 21_000_000_000L, thermalThrottling = false))
        assertFalse(reconcile(nowNanos = 30_999_999_999L, thermalThrottling = false))
        assertEquals(3, rebuildCount)
        assertEquals(0, eglSamples)

        // After cooldown elapses on a driver without MSAA configs, probes once and stabilizes on fallback.
        assertTrue(
            reconcile(
                nowNanos = 31_000_000_000L,
                thermalThrottling = false,
                driverSupportsMsaa = false,
            ),
        )
        assertEquals(4, rebuildCount)
        assertEquals(0, eglSamples)
        assertTrue(hardwareFallback)
        assertFalse(cooldown.isRecoveryPending)
        assertFalse(
            reconcile(
                nowNanos = 45_000_000_000L,
                thermalThrottling = false,
                driverSupportsMsaa = false,
            ),
        )
        assertEquals(4, rebuildCount)
    }

    @Test
    fun `ES 2_0 MSAA recovery cooldown bypass restores immediately when pressure is inactive but stays blocked under active pressure`() {
        val cooldown = Es2WindowMsaaRecoveryCooldown(cooldownNanos = 10_000_000_000L)
        var eglSamples = 4
        var rebuildCount = 0

        // Tear down on CONSERVE entry.
        assertTrue(
            GlesAntiAliasingPolicy.reconcileEs2WindowMsaa(
                isInitialized = true,
                isEs3 = false,
                requestedMode = AntiAliasingMode.MSAA_4X,
                deviceTier = DeviceTier.STANDARD,
                batterySaverEnabled = false,
                eglConfigSamples = eglSamples,
                es2WindowMsaaHardwareFallback = false,
                conserveBudget = true,
                recoveryCooldown = cooldown,
                nowNanos = 1_000_000_000L,
                onRebuild = { allowMsaa ->
                    rebuildCount++
                    eglSamples = if (allowMsaa) 4 else 0
                },
            ),
        )
        assertEquals(1, rebuildCount)
        assertEquals(0, eglSamples)

        // Even with bypassRecoveryCooldown = true (explicit user toggle or surfaceCreated), active pressure still blocks MSAA.
        assertFalse(
            GlesAntiAliasingPolicy.reconcileEs2WindowMsaa(
                isInitialized = true,
                isEs3 = false,
                requestedMode = AntiAliasingMode.MSAA_4X,
                deviceTier = DeviceTier.STANDARD,
                batterySaverEnabled = false,
                eglConfigSamples = eglSamples,
                es2WindowMsaaHardwareFallback = false,
                conserveBudget = true,
                recoveryCooldown = cooldown,
                nowNanos = 2_000_000_000L,
                bypassRecoveryCooldown = true,
                onRebuild = { rebuildCount++ },
            ),
        )
        assertEquals(1, rebuildCount)
        assertEquals(0, eglSamples)

        // Once pressure clears, an explicit user toggle or fresh surfaceCreated (bypassRecoveryCooldown = true) restores immediately.
        assertTrue(
            GlesAntiAliasingPolicy.reconcileEs2WindowMsaa(
                isInitialized = true,
                isEs3 = false,
                requestedMode = AntiAliasingMode.MSAA_4X,
                deviceTier = DeviceTier.STANDARD,
                batterySaverEnabled = false,
                eglConfigSamples = eglSamples,
                es2WindowMsaaHardwareFallback = false,
                conserveBudget = false,
                recoveryCooldown = cooldown,
                nowNanos = 3_000_000_000L,
                bypassRecoveryCooldown = true,
                onRebuild = { allowMsaa ->
                    rebuildCount++
                    eglSamples = if (allowMsaa) 4 else 0
                },
            ),
        )
        assertEquals(2, rebuildCount)
        assertEquals(4, eglSamples)
        assertFalse(cooldown.isRecoveryPending)
    }

    @Test
    fun `policy reports live ES 2_0 EGL MSAA sample count when allowOptionalPost is false until rebuilt to zero samples`() {
        val throttledWith4xSurface = GlesAntiAliasingPolicy.resolve(
            requestedMode = AntiAliasingMode.MSAA_4X,
            isEs3 = false,
            maxSamples = 0,
            allowOptionalPost = false,
            es2EglMsaaSamples = 4,
        )
        assertEquals(GlesEffectiveAntiAliasing.ES2_EGL_MSAA, throttledWith4xSurface.effectiveMode)
        assertEquals(4, throttledWith4xSurface.msaaSamples)
        assertFalse(throttledWith4xSurface.useFxaa)
        assertFalse(throttledWith4xSurface.useMsaaFbo)
        assertFalse(throttledWith4xSurface.requiresOffscreenScene)

        val throttledWith2xSurface = GlesAntiAliasingPolicy.resolve(
            requestedMode = AntiAliasingMode.MSAA_4X,
            isEs3 = false,
            maxSamples = 0,
            allowOptionalPost = false,
            es2EglMsaaSamples = 2,
        )
        assertEquals(GlesEffectiveAntiAliasing.ES2_EGL_MSAA, throttledWith2xSurface.effectiveMode)
        assertEquals(2, throttledWith2xSurface.msaaSamples)

        val rebuiltToSingleSample = GlesAntiAliasingPolicy.resolve(
            requestedMode = AntiAliasingMode.MSAA_4X,
            isEs3 = false,
            maxSamples = 0,
            allowOptionalPost = false,
            es2EglMsaaSamples = 0,
        )
        assertEquals(GlesEffectiveAntiAliasing.NONE, rebuiltToSingleSample.effectiveMode)
        assertEquals(0, rebuiltToSingleSample.msaaSamples)
    }

    @Test
    fun `ES 3_0 contexts never trigger EGL rebuilds or arm ES 2_0 cooldown under thermal or CONSERVE transitions`() {
        val cooldown = Es2WindowMsaaRecoveryCooldown()
        var rebuildCount = 0
        for (thermal in listOf(false, true)) {
            for (conserve in listOf(false, true)) {
                assertFalse(
                    GlesAntiAliasingPolicy.reconcileEs2WindowMsaa(
                        isInitialized = true,
                        isEs3 = true,
                        requestedMode = AntiAliasingMode.MSAA_4X,
                        deviceTier = DeviceTier.STANDARD,
                        batterySaverEnabled = false,
                        eglConfigSamples = 0,
                        es2WindowMsaaHardwareFallback = false,
                        thermalThrottling = thermal,
                        conserveBudget = conserve,
                        recoveryCooldown = cooldown,
                        nowNanos = 1_000_000_000L,
                        onRebuild = { rebuildCount++ },
                    ),
                )
            }
        }
        assertEquals(0, rebuildCount)
        assertFalse(cooldown.isRecoveryPending)
    }
}

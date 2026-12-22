package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.env.Env
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.PrimVolume
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.RefractionMode
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WaterPrim
import app.linkpoint.core.scene.WaterPrimRefraction
import app.linkpoint.core.scene.WaterPrimRender
import app.linkpoint.viewer.world.gles.GlesFramebufferInvalidationPolicy
import app.linkpoint.viewer.world.gles.GlesMeshBuffer
import app.linkpoint.viewer.world.gles.GlesPostBloomPass
import app.linkpoint.viewer.world.gles.GlesShaderCatalog
import app.linkpoint.viewer.world.gles.GlesShaderProgramId
import app.linkpoint.viewer.world.gles.GlesUniformBuffers
import app.linkpoint.viewer.world.gles.GlesWaterPlanarReflectionPass
import app.linkpoint.viewer.world.gles.GlesWaterPrimRenderer
import app.linkpoint.viewer.world.gles.isGlesOptionalPostAllowed
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * Pure-Kotlin behavioral JVM unit tests covering:
 * - planar water reflection matrix math and half-res target sizing,
 * - tier, Battery Saver, GPU overload, underwater, stereo, cubemap, PiP, and ES 2.0 gating,
 * - `GlesPostBloomPass` pre-water refraction + depth allocation rules,
 * - `GlesWaterPrimRenderer` `WaterPrimRefraction` sync and eye-side resolution,
 * - ES 3.0 and ES 2.0 water and opaque clip shader contracts.
 */
class GlesWaterPlanarReflectionAndRefractionTest {
    private fun transformVec4(
        m: FloatArray,
        x: Float,
        y: Float,
        z: Float,
        w: Float = 1f,
    ): FloatArray = floatArrayOf(
        m[0] * x + m[4] * y + m[8] * z + m[12] * w,
        m[1] * x + m[5] * y + m[9] * z + m[13] * w,
        m[2] * x + m[6] * y + m[10] * z + m[14] * w,
        m[3] * x + m[7] * y + m[11] * z + m[15] * w,
    )

    private fun det3x3(m: FloatArray): Float = m[0] * (m[5] * m[10] - m[9] * m[6]) -
        m[4] * (m[1] * m[10] - m[9] * m[2]) +
        m[8] * (m[1] * m[6] - m[5] * m[2])

    @Test
    fun planarReflectionMatrixReflectsAcrossWaterPlaneWithNegativeDeterminant() {
        val waterHeight = 20f
        val refl = FloatArray(16)
        GlesWaterPlanarReflectionPass.buildReflectionMatrix(waterHeight, refl)

        // Reflection flips handedness (det = -1), requiring GL_CW front-face winding.
        assertEquals(-1f, det3x3(refl), 1e-6f)

        // Points on the water plane z = 20 are invariant.
        val onPlane = transformVec4(refl, 128f, 64f, 20f)
        assertArrayEquals(floatArrayOf(128f, 64f, 20f, 1f), onPlane, 1e-5f)

        // Point 12m above water reflects to 12m below water (z = 8).
        val above = transformVec4(refl, 100f, 150f, 32f)
        assertArrayEquals(floatArrayOf(100f, 150f, 8f, 1f), above, 1e-5f)

        // Reflection is an involution: M * M = I.
        val squared = FloatArray(16)
        GlesWaterPlanarReflectionPass.multiplyMat4(refl, refl, squared)
        val identity = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 0f, 0f, 1f,
        )
        assertArrayEquals(identity, squared, 1e-5f)
    }

    @Test
    fun mirroredViewProjMatchesMainViewProjOnWaterPlaneAndMirrorsSkyZ() {
        val waterHeight = 20f
        // Simple translated view matrix + simple perspective-like matrix (pure Kotlin, no Android SDK).
        val view = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 0f, -1f, 0f,
            0f, 1f, 0f, 0f,
            -128f, -30f, 100f, 1f,
        )
        val proj = floatArrayOf(
            1.2f, 0f, 0f, 0f,
            0f, 1.8f, 0f, 0f,
            0f, 0f, -1.001f, -1f,
            0f, 0f, -0.5f, 0f,
        )
        val mainVp = FloatArray(16)
        GlesWaterPlanarReflectionPass.multiplyMat4(proj, view, mainVp)

        val mirroredView = FloatArray(16)
        val mirroredVp = FloatArray(16)
        GlesWaterPlanarReflectionPass.buildMirroredViewProj(view, proj, waterHeight, mirroredView, mirroredVp)

        // Any point on the water plane projects identically in main and mirrored passes.
        val mainClip = transformVec4(mainVp, 134f, 140f, waterHeight)
        val reflClip = transformVec4(mirroredVp, 134f, 140f, waterHeight)
        assertArrayEquals(mainClip, reflClip, 1e-4f)

        // An object 5m above water projects to the same clip position as its mirror 5m below water in mainVp.
        val reflectedPointInMain = transformVec4(mainVp, 134f, 140f, waterHeight - 5f)
        val objectInMirrored = transformVec4(mirroredVp, 134f, 140f, waterHeight + 5f)
        assertArrayEquals(reflectedPointInMain, objectInMirrored, 1e-4f)

        // Sky dome reflection negates Z while preserving X and Y and zeroing translation.
        val skyView = view.copyOf().also {
            it[12] = 0f
            it[13] = 0f
            it[14] = 0f
        }
        val mirroredSkyView = FloatArray(16)
        val mirroredSkyVp = FloatArray(16)
        GlesWaterPlanarReflectionPass.buildMirroredSkyViewProj(skyView, proj, mirroredSkyView, mirroredSkyVp)
        val mainSkyClip = transformVec4(
            FloatArray(16).also { GlesWaterPlanarReflectionPass.multiplyMat4(proj, skyView, it) },
            0.3f,
            0.8f,
            -0.5f,
        )
        val reflSkyClip = transformVec4(mirroredSkyVp, 0.3f, 0.8f, 0.5f)
        assertArrayEquals(mainSkyClip, reflSkyClip, 1e-4f)
    }

    @Test
    fun planarReflectionTargetDimensionsScaleHalfResAndCapAtMaxDim() {
        assertEquals(0 to 0, GlesWaterPlanarReflectionPass.computeTargetDimensions(0, 1080))
        assertEquals(540 to 960, GlesWaterPlanarReflectionPass.computeTargetDimensions(1080, 1920))
        // 4K viewport (3840x2160) half-res would be 1920x1080 -> capped at 1024 on long side.
        val (w, h) = GlesWaterPlanarReflectionPass.computeTargetDimensions(3840, 2160)
        assertEquals(GlesWaterPlanarReflectionPass.MAX_TARGET_DIM, w)
        assertEquals(576, h)
    }

    @Test
    fun planarReflectionGatingRespectsAllTierPowerCameraAndModeGuardrails() {
        fun eligible(
            isEs3: Boolean = true,
            fboBroken: Boolean = false,
            batterySaver: Boolean = false,
            deviceTier: DeviceTier = DeviceTier.STANDARD,
            allowOptionalPostFx: Boolean = true,
            gpuOverloaded: Boolean = false,
            pip: Boolean = false,
            stereo: Boolean = false,
            cubemap: Boolean = false,
            showWater: Boolean = true,
            isolatedLocalId: Long? = null,
            cameraZ: Float = 24f,
            waterHeight: Float = 20f,
        ): Boolean = GlesWaterPlanarReflectionPass.shouldRenderPlanarReflection(
            isEs3 = isEs3,
            fboBroken = fboBroken,
            optionalPostAllowed = isGlesOptionalPostAllowed(
                batterySaverEnabled = batterySaver,
                deviceTier = deviceTier,
                allowOptionalPostFx = allowOptionalPostFx,
                gpuOverloaded = gpuOverloaded,
            ),
            pictureInPictureMode = pip,
            stereoPreviewEnabled = stereo,
            cubemapOverrideActive = cubemap,
            showWater = showWater,
            isolatedLocalId = isolatedLocalId,
            cameraZ = cameraZ,
            waterHeight = waterHeight,
        )

        assertTrue("Standard ES 3.0 above water must be eligible", eligible(deviceTier = DeviceTier.STANDARD))
        assertTrue("High-end ES 3.0 above water must be eligible", eligible(deviceTier = DeviceTier.HIGH_END))

        assertFalse("ES 2.0 must disable planar reflection", eligible(isEs3 = false))
        assertFalse("Broken FBO must disable planar reflection", eligible(fboBroken = true))
        assertFalse("Constrained tier must disable planar reflection", eligible(deviceTier = DeviceTier.CONSTRAINED))
        assertFalse("Battery Saver must disable planar reflection", eligible(batterySaver = true))
        assertFalse("GPU overload must disable planar reflection", eligible(gpuOverloaded = true))
        assertFalse("Governor optional post shedding must disable planar reflection", eligible(allowOptionalPostFx = false))
        assertFalse("PiP mode must disable planar reflection", eligible(pip = true))
        assertFalse("Stereo preview must disable planar reflection", eligible(stereo = true))
        assertFalse("Cubemap capture must disable planar reflection", eligible(cubemap = true))
        assertFalse("Hidden water must disable planar reflection", eligible(showWater = false))
        assertFalse("Isolated object view must disable planar reflection", eligible(isolatedLocalId = 42L))
        assertFalse("Underwater camera must disable planar reflection", eligible(cameraZ = 18f, waterHeight = 20f))
        assertFalse("Camera on water plane must disable planar reflection", eligible(cameraZ = 20.02f, waterHeight = 20f))
    }

    @Test
    fun planarReflectionPassNoOpsOnEs2AndRestoresBindingsOnEndPass() {
        val calls = mutableListOf<String>()
        val es2Pass = GlesWaterPlanarReflectionPass(
            isEs3 = false,
            glBindFramebuffer = { _, fbo -> calls += "bind:$fbo" },
            glViewport = { x, y, w, h -> calls += "vp:$x,$y,$w,$h" },
            glInvalidateFramebuffer = { _, att -> calls += "inv:${att.joinToString(",")}" },
        )
        assertFalse(es2Pass.beginPass(1080, 1920, wantHdrColorTarget = false))
        assertFalse(es2Pass.hasAllocatedTargets)
        assertFalse(es2Pass.isReadyThisFrame)
        assertEquals(0, es2Pass.reflectionTextureId)
        es2Pass.endPass(restoreFbo = 7, restoreViewportX = 0, restoreViewportY = 0, restoreWidth = 1080, restoreHeight = 1920)
        assertEquals(listOf("bind:7", "vp:0,0,1080,1920"), calls)

        // Verify TBDR depth invalidation attachment policy returns GL_DEPTH_ATTACHMENT on ES 3.0.
        assertArrayEquals(
            intArrayOf(GlesFramebufferInvalidationPolicy.GL_DEPTH_ATTACHMENT),
            GlesFramebufferInvalidationPolicy.scenePreBlitAttachments(isEs3 = true),
        )
    }

    @Test
    fun planarReflectionAllocationFailureRestoresCallerFboAndFreesPartialResources() {
        val sceneFbo = 42
        val glFramebufferComplete = 0x8CD5
        val glFramebufferIncompleteAttachment = 0x8CD6

        fun runFailureCase(
            genFboId: Int,
            genTexId: Int,
            colorFboComplete: Boolean,
            genRbId: Int,
            depthFboComplete: Boolean,
            restoreFbo: Int = sceneFbo,
        ): Triple<GlesWaterPlanarReflectionPass, List<Int>, List<String>> {
            val boundFbos = mutableListOf<Int>()
            val deleted = mutableListOf<String>()
            var nextTexId = genTexId
            var colorAttached = false
            var depthAttached = false

            val pass = GlesWaterPlanarReflectionPass(
                isEs3 = true,
                glBindFramebuffer = { _, fbo -> boundFbos += fbo },
                glViewport = { _, _, _, _ -> },
                glInvalidateFramebuffer = { _, _ -> },
                glGenFramebuffers = { _, out, off -> out[off] = genFboId },
                glDeleteFramebuffers = { _, ids, off -> deleted += "fbo:${ids[off]}" },
                glGenTextures = { _, out, off ->
                    out[off] = if (genTexId == 0) 0 else nextTexId++
                },
                glDeleteTextures = { _, ids, off -> deleted += "tex:${ids[off]}" },
                glGenRenderbuffers = { _, out, off -> out[off] = genRbId },
                glDeleteRenderbuffers = { _, ids, off -> deleted += "rb:${ids[off]}" },
                glFramebufferTexture2D = { _, _, _, texture, _ -> colorAttached = texture != 0 },
                glCheckFramebufferStatus = {
                    when {
                        depthAttached -> if (depthFboComplete) glFramebufferComplete else glFramebufferIncompleteAttachment
                        colorAttached -> if (colorFboComplete) glFramebufferComplete else glFramebufferIncompleteAttachment
                        else -> glFramebufferIncompleteAttachment
                    }
                },
                glGetError = { 0 },
                glBindRenderbuffer = { _, _ -> },
                glRenderbufferStorage = { _, _, _, _ -> },
                glFramebufferRenderbuffer = { _, _, _, rb -> depthAttached = rb != 0 },
                glActiveTexture = { },
                glBindTexture = { _, _ -> },
                glTexParameteri = { _, _, _ -> },
                glTexImage2D = { _, _, _, _, _, _, _, _, _ -> },
            )

            assertFalse(
                pass.beginPass(
                    viewportWidth = 1080,
                    viewportHeight = 1920,
                    wantHdrColorTarget = false,
                    restoreFbo = restoreFbo,
                ),
            )
            return Triple(pass, boundFbos, deleted)
        }

        // 1. glGenFramebuffers returns 0: marks broken, allocates nothing, restores sceneFbo (never 0).
        run {
            val (pass, boundFbos, deleted) = runFailureCase(
                genFboId = 0,
                genTexId = 10,
                colorFboComplete = true,
                genRbId = 20,
                depthFboComplete = true,
            )
            assertTrue(pass.isBroken)
            assertFalse(pass.hasAllocatedTargets)
            assertEquals(emptyList<String>(), deleted)
            assertEquals(sceneFbo, boundFbos.last())
            assertFalse("Must never bind framebuffer 0 when restoreFbo is non-zero", 0 in boundFbos)
        }

        // 2. Color texture allocation fails (glGenTextures returns 0): frees FBO and restores sceneFbo.
        run {
            val (pass, boundFbos, deleted) = runFailureCase(
                genFboId = 7,
                genTexId = 0,
                colorFboComplete = false,
                genRbId = 20,
                depthFboComplete = true,
            )
            assertTrue(pass.isBroken)
            assertFalse(pass.hasAllocatedTargets)
            assertTrue("Partial FBO must be deleted", "fbo:7" in deleted)
            assertEquals(sceneFbo, boundFbos.last())
            assertFalse("Must never bind framebuffer 0 when restoreFbo is non-zero", 0 in boundFbos)
        }

        // 3. Color attachment completeness fails: deletes candidate textures and FBO, restores sceneFbo.
        run {
            val (pass, boundFbos, deleted) = runFailureCase(
                genFboId = 8,
                genTexId = 10,
                colorFboComplete = false,
                genRbId = 20,
                depthFboComplete = true,
            )
            assertTrue(pass.isBroken)
            assertFalse(pass.hasAllocatedTargets)
            assertTrue("Partial FBO must be deleted", "fbo:8" in deleted)
            assertTrue("Candidate color texture must be deleted", "tex:10" in deleted)
            assertEquals(sceneFbo, boundFbos.last())
            assertFalse("Must never bind framebuffer 0 when restoreFbo is non-zero", 0 in boundFbos)
        }

        // 4. Depth renderbuffer generation returns 0: deletes FBO and color texture, restores sceneFbo.
        run {
            val (pass, boundFbos, deleted) = runFailureCase(
                genFboId = 9,
                genTexId = 11,
                colorFboComplete = true,
                genRbId = 0,
                depthFboComplete = true,
            )
            assertTrue(pass.isBroken)
            assertFalse(pass.hasAllocatedTargets)
            assertEquals(listOf("fbo:9", "tex:11"), deleted)
            assertEquals(sceneFbo, boundFbos.last())
            assertFalse("Must never bind framebuffer 0 when restoreFbo is non-zero", 0 in boundFbos)
        }

        // 5. Depth renderbuffer completeness fails: deletes FBO, color texture, and depth RB, restores sceneFbo.
        run {
            val (pass, boundFbos, deleted) = runFailureCase(
                genFboId = 12,
                genTexId = 13,
                colorFboComplete = true,
                genRbId = 14,
                depthFboComplete = false,
            )
            assertTrue(pass.isBroken)
            assertFalse(pass.hasAllocatedTargets)
            assertEquals(listOf("fbo:12", "tex:13", "rb:14"), deleted)
            assertEquals(sceneFbo, boundFbos.last())
            assertFalse("Must never bind framebuffer 0 when restoreFbo is non-zero", 0 in boundFbos)
        }

        // 6. When offscreen post-processing is inactive (restoreFbo = 0), failure restores framebuffer 0.
        run {
            val (pass, boundFbos, deleted) = runFailureCase(
                genFboId = 15,
                genTexId = 16,
                colorFboComplete = true,
                genRbId = 17,
                depthFboComplete = false,
                restoreFbo = 0,
            )
            assertTrue(pass.isBroken)
            assertFalse(pass.hasAllocatedTargets)
            assertEquals(listOf("fbo:15", "tex:16", "rb:17"), deleted)
            assertEquals(0, boundFbos.last())
        }
    }

    @Test
    fun postBloomAllocationPlanSupportsWaterRefractionDepthRulesWithoutEs2Allocation() {
        // ES 3.0 with water refraction only (no bloom, no DoF, SDR target):
        // allocates sceneFbo + sceneDepthTex + waterRefractionFbo, skips bloom & DoF FBOs.
        val refractOnly = GlesPostBloomPass.resolveAllocationPlan(
            isEs3 = true,
            fboBroken = false,
            sceneWidth = 1080,
            sceneHeight = 1920,
            wantOffscreenScene = true,
            wantBloom = false,
            wantDofDepth = false,
            depthTexUnsupported = false,
            preferHdrColorTarget = false,
            wantWaterRefraction = true,
        )
        assertTrue(refractOnly.allocateSceneFbo)
        assertTrue(refractOnly.allocateWaterRefractionFbo)
        assertTrue(refractOnly.allocateDepthTexture)
        assertFalse(refractOnly.allocateBloomFbos)
        assertFalse(refractOnly.allocateDofFbos)
        assertFalse(refractOnly.preferHdrColorTarget)

        // When sceneFbo was allocated without depth on SDR, enabling water refraction triggers reallocation once.
        assertTrue(
            GlesPostBloomPass.needsSceneFboReallocation(
                hasSceneFbo = true,
                allocatedWidth = 1080,
                allocatedHeight = 1920,
                allocatedHdrRequested = false,
                depthTexAllocated = false,
                plan = refractOnly,
                isHdrColorTargetActive = false,
            ),
        )
        // Once depthTexAllocated = true, steady-state does not reallocate.
        assertFalse(
            GlesPostBloomPass.needsSceneFboReallocation(
                hasSceneFbo = true,
                allocatedWidth = 1080,
                allocatedHeight = 1920,
                allocatedHdrRequested = false,
                depthTexAllocated = true,
                plan = refractOnly,
                isHdrColorTargetActive = false,
            ),
        )

        // If depth textures are unsupported on an ES 3.0 GPU, color-only refraction still allocates without depth.
        val colorOnlyRefract = GlesPostBloomPass.resolveAllocationPlan(
            isEs3 = true,
            fboBroken = false,
            sceneWidth = 1080,
            sceneHeight = 1920,
            wantOffscreenScene = true,
            wantBloom = false,
            wantDofDepth = false,
            depthTexUnsupported = true,
            preferHdrColorTarget = false,
            wantWaterRefraction = true,
        )
        assertTrue(colorOnlyRefract.allocateWaterRefractionFbo)
        assertFalse(colorOnlyRefract.allocateDepthTexture)

        // ES 2.0 allocates zero FBOs even when water refraction is requested.
        val es2Plan = GlesPostBloomPass.resolveAllocationPlan(
            isEs3 = false,
            fboBroken = false,
            sceneWidth = 1080,
            sceneHeight = 1920,
            wantOffscreenScene = true,
            wantBloom = true,
            wantDofDepth = true,
            wantWaterRefraction = true,
        )
        assertFalse(es2Plan.allocateSceneFbo)
        assertFalse(es2Plan.allocateWaterRefractionFbo)
        assertFalse(es2Plan.allocateDepthTexture)
        assertFalse(es2Plan.allocateBloomFbos)
        assertFalse(es2Plan.allocateDofFbos)
    }

    @Test
    fun waterPrimRendererSyncsWaterPrimRefractionParamsAndResolvesEyeSide() {
        val id = UUID.randomUUID()
        val settings = WaterPrim.parseDescription("Ri a0.08 b0.35 D4.5 P0.25 C3.0")
        val pos = Vec3(128f, 128f, 40f)
        val rot = Quat(0f, 0f, 0f, 1f)
        val scale = Vec3(12f, 10f, 2f)
        val obj = SimObject(
            localId = 101L,
            fullId = id,
            pcode = PCode.PRIM,
            position = pos,
            rotation = rot,
            scale = scale,
            params = PrimParams(),
            textures = TextureEntry(
                default = FaceAppearance(FaceAppearance.NULL_ID, floatArrayOf(0.1f, 0.4f, 0.6f, 0.7f), 1f, 1f, 0f),
                faces = emptyMap(),
            ),
        )
        val mesh = PrimVolume.build(obj.params)
        val plan = WaterPrimRender.planFor(obj, settings, mesh, Env.DEFAULT_WATER, pos, rot) as WaterPrimRender.Plan.Water
        val geom = WaterPrimRender.surfaceFootprint(plan, mesh, pos, rot, scale)
        val walls = WaterPrimRender.wallGeometry(plan, mesh, pos, rot, scale)

        var nextId = 1
        val renderer = GlesWaterPrimRenderer(
            uploadFace = { face: MeshFace, isEs3: Boolean, _ ->
                val handle = nextId++
                GlesMeshBuffer(
                    vbo = handle * 10 + 1,
                    ibo = handle * 10 + 2,
                    indexCount = face.indices.size,
                    indexType = 0x1403,
                    vertexCount = face.vertexCount,
                    faceIndex = 0,
                    isRigged = false,
                    boundsCenter = Vec3(128f, 128f, 40f),
                    boundsHalfExtents = Vec3(6f, 5f, 1f),
                    vao = if (isEs3) handle * 10 + 3 else 0,
                )
            },
            destroyBuffer = {},
        )
        renderer.sync(listOf(GlesWaterPrimRenderer.Entry(plan, geom, obj.rotation, walls)), isEs3 = true)

        val prim = renderer.activePrims.single()
        assertEquals(0.08f, prim.refractionAbove, 1e-5f)
        assertEquals(0.35f, prim.refractionBelow, 1e-5f)
        assertEquals(RefractionMode.IOR, prim.refractionMode)
        assertEquals(4.5f, prim.refractionDepth ?: 0f, 1e-5f)
        assertEquals(0.25f, prim.refractionDispersion ?: 0f, 1e-5f)
        assertEquals(3.0f, prim.caustics, 1e-5f)

        val abovePlan = GlesWaterPrimRenderer.resolveRefractionPlan(prim, cameraZ = prim.waterLevel + 3f)
        assertEquals(RefractionMode.IOR, abovePlan.mode)
        assertEquals(0.08f, abovePlan.offsetScale, 1e-5f)
        assertEquals(4.5f, abovePlan.depthMeters, 1e-5f)
        assertEquals(0.25f, abovePlan.dispersion, 1e-5f)
        assertNotNull(abovePlan.eta)
        assertEquals(1f / WaterPrimRefraction.IOR, abovePlan.eta!!, 1e-5f)
        assertArrayEquals(floatArrayOf(1.25f, 1f, 0.75f), abovePlan.channelScales, 1e-5f)

        val belowPlan = GlesWaterPrimRenderer.resolveRefractionPlan(prim, cameraZ = prim.waterLevel - 1f)
        assertEquals(0.35f, belowPlan.offsetScale, 1e-5f)
        assertEquals(WaterPrimRefraction.IOR, belowPlan.eta!!, 1e-5f)

        // Default SIMPLE mode leaves eta null.
        prim.refractionMode = null
        val simplePlan = GlesWaterPrimRenderer.resolveRefractionPlan(prim, cameraZ = prim.waterLevel + 3f)
        assertEquals(RefractionMode.SIMPLE, simplePlan.mode)
        assertNull(simplePlan.eta)
    }

    @Test
    fun waterAndOpaqueClipShadersMeetEs3AndEs2ContractsAndPackClipUniform() {
        val waterEs3 = GlesShaderCatalog.shaderPair(GlesShaderProgramId.WATER, useEs3 = true)
        val waterEs2 = GlesShaderCatalog.shaderPair(GlesShaderProgramId.WATER, useEs3 = false)

        // ES 3.0 water shader includes planar reflection, pre-water color/depth refraction, and foreground rejection.
        assertTrue(waterEs3.fragmentSource.startsWith("#version 300 es"))
        assertTrue(waterEs3.fragmentSource.contains("uPlanarReflectionMap"))
        assertTrue(waterEs3.fragmentSource.contains("uRefractionColorMap"))
        assertTrue(waterEs3.fragmentSource.contains("uRefractionDepthMap"))
        assertTrue(waterEs3.fragmentSource.contains("linearizeWaterDepth"))
        assertTrue(waterEs3.fragmentSource.contains("if (depthG < waterDepth)"))
        assertTrue(waterEs3.fragmentSource.contains("out vec4 fragColor"))

        // ES 2.0 water shader stays strictly #version 100 with analytic sky and terrain-height shore fade.
        assertTrue(waterEs2.fragmentSource.startsWith("#version 100"))
        assertTrue(waterEs2.fragmentSource.contains("uZenithColor"))
        assertTrue(waterEs2.fragmentSource.contains("uTerrainHeightMap"))
        assertTrue(waterEs2.fragmentSource.contains("texture2D(uTerrainHeightMap"))
        assertFalse(waterEs2.fragmentSource.contains("uPlanarReflectionMap"))
        assertFalse(waterEs2.fragmentSource.contains("uRefractionColorMap"))
        assertFalse(waterEs2.fragmentSource.contains("texture("))

        // Opaque ES 3.0 shaders discard below uWaterClipZ; ES 2.0 counterparts stay clean.
        for (id in listOf(
            GlesShaderProgramId.TERRAIN,
            GlesShaderProgramId.PRIM_LIT,
            GlesShaderProgramId.PRIM_UNLIT,
            GlesShaderProgramId.RIGGED_MESH,
        )) {
            val es3Fs = GlesShaderCatalog.shaderPair(id, useEs3 = true).fragmentSource
            val es2Fs = GlesShaderCatalog.shaderPair(id, useEs3 = false).fragmentSource
            assertTrue("${id.name} ES3 must discard below uWaterClipZ", es3Fs.contains("if (vWorldPos.z < uWaterClipZ) discard;"))
            assertFalse("${id.name} ES2 must not reference uWaterClipZ", es2Fs.contains("uWaterClipZ"))
        }

        // FrameUniforms UBO packs waterClipZ into slot 39 (uLightDirPad.w).
        val packedDefault = FloatArray(GlesShaderCatalog.FRAME_UBO_FLOATS)
        val packedClip = FloatArray(GlesShaderCatalog.FRAME_UBO_FLOATS)
        val ident = FloatArray(16)
        val v3 = floatArrayOf(0.5f, 0.5f, 0.5f)
        val lights = FloatArray(GlesShaderCatalog.MAX_POINT_LIGHTS * 4)
        GlesUniformBuffers.packFrameArray(
            out = packedDefault,
            viewProj = ident,
            fogColor = v3,
            waterHeight = 20f,
            fogDensity = 0.01f,
            fogHeightFalloff = 0.01f,
            bloomStrength = 0.2f,
            toneMapEnabled = 1f,
            fogInscatter = v3,
            waterFogColor = v3,
            waterFogDensity = 1f,
            waterFogKS = 1f,
            camPos = v3,
            lightCount = 0,
            lightDir = v3,
            lightColor = v3,
            ambientColor = v3,
            lightPosRange = lights,
            lightColorInt = lights,
        )
        assertEquals(GlesUniformBuffers.NO_WATER_CLIP_Z, packedDefault[39], 1e-3f)

        GlesUniformBuffers.packFrameArray(
            out = packedClip,
            viewProj = ident,
            fogColor = v3,
            waterHeight = 20f,
            fogDensity = 0.01f,
            fogHeightFalloff = 0.01f,
            bloomStrength = 0.2f,
            toneMapEnabled = 1f,
            fogInscatter = v3,
            waterFogColor = v3,
            waterFogDensity = 1f,
            waterFogKS = 1f,
            camPos = v3,
            lightCount = 0,
            lightDir = v3,
            lightColor = v3,
            ambientColor = v3,
            lightPosRange = lights,
            lightColorInt = lights,
            waterClipZ = 19.97f,
        )
        assertEquals(19.97f, packedClip[39], 1e-5f)
    }
}

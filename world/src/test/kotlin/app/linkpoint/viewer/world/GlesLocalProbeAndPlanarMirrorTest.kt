package app.linkpoint.viewer.world

import android.opengl.GLES20
import android.opengl.GLES30
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.LocalProbeCaptureScheduler
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PlanarMirrorMath
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.ReflectionProbeParams
import app.linkpoint.core.scene.ResolvedPlanarMirror
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.StudioBackdropMode
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.gles.GlesDrawItem
import app.linkpoint.viewer.world.gles.GlesDrawListPlanner
import app.linkpoint.viewer.world.gles.GlesEglStatus
import app.linkpoint.viewer.world.gles.GlesFramebufferInvalidationPolicy
import app.linkpoint.viewer.world.gles.GlesGpuMemoryBreakdown
import app.linkpoint.viewer.world.gles.GlesLocalProbeCapturePass
import app.linkpoint.viewer.world.gles.GlesLocalProbeCrossFade
import app.linkpoint.viewer.world.gles.GlesLocalProbeGgxPrefilterShaders
import app.linkpoint.viewer.world.gles.GlesMeshBuffer
import app.linkpoint.viewer.world.gles.GlesOffscreenGlHooks
import app.linkpoint.viewer.world.gles.GlesOpaqueBatchScratch
import app.linkpoint.viewer.world.gles.GlesPlanarMirrorPass
import app.linkpoint.viewer.world.gles.GlesPlanarReflectionCullingState
import app.linkpoint.viewer.world.gles.GlesProgram
import app.linkpoint.viewer.world.gles.GlesReflectionCaptureColorPolicy
import app.linkpoint.viewer.world.gles.GlesShaderCatalog
import app.linkpoint.viewer.world.gles.GlesShaderProgramId
import app.linkpoint.viewer.world.gles.GlesSkyIblManager
import app.linkpoint.viewer.world.gles.GlesSkyIblShaderSnippets
import app.linkpoint.viewer.world.gles.GlesUniformBuffers
import app.linkpoint.viewer.world.gles.GlesWaterUniformPolicy
import app.linkpoint.viewer.world.gles.buildGlesLocalProbeUniforms
import app.linkpoint.viewer.world.gles.filterDrawItemsForMainPass
import app.linkpoint.viewer.world.gles.handleGlesPlanarMirrorDisabled
import app.linkpoint.viewer.world.gles.isGlesLocalProbeReadyToBind
import app.linkpoint.viewer.world.gles.isGlesTerrainChunkVisible
import app.linkpoint.viewer.world.gles.resolveGlesClearColor
import app.linkpoint.viewer.world.gles.resolveGlesLocalProbeBinding
import app.linkpoint.viewer.world.gles.resolveGlesOffscreenReflectionCaptureColorSpace
import app.linkpoint.viewer.world.gles.runGlesConstrainedTierOffscreenRelease
import app.linkpoint.viewer.world.gles.runWithMirroredWindingGuard
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.BackgroundFramePrepWorker
import app.linkpoint.viewer.world.shared.LocalProbeCullingVolume
import app.linkpoint.viewer.world.shared.SceneDrawCandidate
import app.linkpoint.viewer.world.shared.SharedSceneCuller
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * Pure-JVM behavioral unit tests covering:
 * - [GlesLocalProbeCapturePass] 64x64 7-mip 1-face/frame capture, `GL_R11F_G11F_B10F` -> `GL_RGBA8`
 *   fallback, depth 24 -> 16 fallback, TBDR `glInvalidateFramebuffer`, 4-probe LRU caching & safe
 *   deferred retirement, optional amortized 1-mip/frame GGX prefilter + hardware-mipmap fallback,
 *   gating, context loss, target release, memory accounting, and [GlesLocalProbeCrossFade];
 * - [GlesPlanarMirrorPass] half-res 512 px target sizing, reflected pose + oblique projection +
 *   clip-X flip (`det < 0` for `GL_CW`), grazing fallback, mirror prim self-exclusion, static
 *   instancing exclusion, single-active-mirror scoping, gating, context loss, target release, and
 *   memory accounting;
 * - ES 3.0 vs ES 2.0 lit shader contracts, texture-unit allocation (units 12 & 13), GGX prefilter
 *   GLSL contracts, and [GlesProgram] uniform location caching.
 */
class GlesLocalProbeAndPlanarMirrorTest {
    private class FakeGlHarness(
        var failHdrFboCompleteness: Boolean = false,
        var failAllFboCompleteness: Boolean = false,
        var failDepth24Renderbuffer: Boolean = false,
        var failAllRenderbuffers: Boolean = false,
        var failTexImage2D: Boolean = false,
    ) {
        private var nextFbo = 100
        private var nextTex = 1000
        private var nextRb = 5000
        private var pendingGlError = GLES20.GL_NO_ERROR

        var boundFbo = 0
            private set
        var activeTextureUnit = GLES20.GL_TEXTURE0
            private set
        var lastViewport = intArrayOf(0, 0, 0, 0)
            private set

        val deletedFbos = mutableListOf<Int>()
        val deletedTextures = mutableListOf<Int>()
        val deletedRenderbuffers = mutableListOf<Int>()
        val invalidatedCalls = mutableListOf<IntArray>()
        val generatedMipmapTargets = mutableListOf<Int>()
        val texInternalFormats = mutableMapOf<Int, Int>()
        val fboAttachedTexture = mutableMapOf<Int, Int>()
        val renderbufferFormats = mutableListOf<Int>()

        fun glBindFramebuffer(target: Int, fb: Int) {
            if (target == GLES20.GL_FRAMEBUFFER) {
                boundFbo = fb
            }
        }

        fun glViewport(x: Int, y: Int, w: Int, h: Int) {
            lastViewport = intArrayOf(x, y, w, h)
        }

        fun glInvalidateFramebuffer(target: Int, attachments: IntArray) {
            if (target == GLES20.GL_FRAMEBUFFER) {
                invalidatedCalls += attachments.copyOf()
            }
        }

        fun glGenFramebuffers(n: Int, out: IntArray, offset: Int) {
            for (i in 0 until n) out[offset + i] = nextFbo++
        }

        fun glDeleteFramebuffers(n: Int, ids: IntArray, offset: Int) {
            for (i in 0 until n) deletedFbos += ids[offset + i]
        }

        fun glGenTextures(n: Int, out: IntArray, offset: Int) {
            for (i in 0 until n) out[offset + i] = nextTex++
        }

        fun glDeleteTextures(n: Int, ids: IntArray, offset: Int) {
            for (i in 0 until n) deletedTextures += ids[offset + i]
        }

        fun glGenRenderbuffers(n: Int, out: IntArray, offset: Int) {
            for (i in 0 until n) out[offset + i] = nextRb++
        }

        fun glDeleteRenderbuffers(n: Int, ids: IntArray, offset: Int) {
            for (i in 0 until n) deletedRenderbuffers += ids[offset + i]
        }

        fun glFramebufferTexture2D(
            target: Int,
            attachment: Int,
            @Suppress("UNUSED_PARAMETER") textarget: Int,
            texture: Int,
            @Suppress("UNUSED_PARAMETER") level: Int,
        ) {
            if (target == GLES20.GL_FRAMEBUFFER && attachment == GLES20.GL_COLOR_ATTACHMENT0) {
                fboAttachedTexture[boundFbo] = texture
            }
        }

        fun glCheckFramebufferStatus(target: Int): Int {
            if (target != GLES20.GL_FRAMEBUFFER) return GLES20.GL_FRAMEBUFFER_COMPLETE
            if (failAllFboCompleteness) return GLES20.GL_FRAMEBUFFER_UNSUPPORTED
            val tex = fboAttachedTexture[boundFbo] ?: 0
            val fmt = texInternalFormats[tex]
            if (failHdrFboCompleteness &&
                (fmt == GLES30.GL_R11F_G11F_B10F || fmt == GLES30.GL_RGBA16F)
            ) {
                return GLES20.GL_FRAMEBUFFER_UNSUPPORTED
            }
            return GLES20.GL_FRAMEBUFFER_COMPLETE
        }

        fun glGetError(): Int {
            val err = pendingGlError
            pendingGlError = GLES20.GL_NO_ERROR
            return err
        }

        fun glBindRenderbuffer(
            @Suppress("UNUSED_PARAMETER") target: Int,
            @Suppress("UNUSED_PARAMETER") rb: Int,
        ) = Unit

        fun glRenderbufferStorage(
            @Suppress("UNUSED_PARAMETER") target: Int,
            internalformat: Int,
            @Suppress("UNUSED_PARAMETER") width: Int,
            @Suppress("UNUSED_PARAMETER") height: Int,
        ) {
            renderbufferFormats += internalformat
            if (failAllRenderbuffers ||
                (failDepth24Renderbuffer && internalformat == GLES30.GL_DEPTH_COMPONENT24)
            ) {
                pendingGlError = GLES20.GL_INVALID_ENUM
            }
        }

        fun glFramebufferRenderbuffer(
            @Suppress("UNUSED_PARAMETER") target: Int,
            @Suppress("UNUSED_PARAMETER") attachment: Int,
            @Suppress("UNUSED_PARAMETER") renderbuffertarget: Int,
            @Suppress("UNUSED_PARAMETER") renderbuffer: Int,
        ) = Unit

        fun glActiveTexture(unit: Int) {
            activeTextureUnit = unit
        }

        private var boundTex2D = 0
        private var boundTexCube = 0

        fun glBindTexture(target: Int, tex: Int) {
            when (target) {
                GLES20.GL_TEXTURE_2D -> boundTex2D = tex
                GLES20.GL_TEXTURE_CUBE_MAP -> boundTexCube = tex
            }
        }

        fun glTexParameteri(
            @Suppress("UNUSED_PARAMETER") target: Int,
            @Suppress("UNUSED_PARAMETER") pname: Int,
            @Suppress("UNUSED_PARAMETER") param: Int,
        ) = Unit

        fun glTexImage2D(
            target: Int,
            @Suppress("UNUSED_PARAMETER") level: Int,
            internalformat: Int,
            @Suppress("UNUSED_PARAMETER") width: Int,
            @Suppress("UNUSED_PARAMETER") height: Int,
            @Suppress("UNUSED_PARAMETER") border: Int,
            @Suppress("UNUSED_PARAMETER") format: Int,
            @Suppress("UNUSED_PARAMETER") type: Int,
            @Suppress("UNUSED_PARAMETER") pixels: java.nio.Buffer?,
        ) {
            val tex = if (target == GLES20.GL_TEXTURE_2D) boundTex2D else boundTexCube
            if (tex != 0) {
                texInternalFormats[tex] = internalformat
            }
            if (failTexImage2D) {
                pendingGlError = GLES20.GL_OUT_OF_MEMORY
            }
        }

        fun glGenerateMipmap(target: Int) {
            generatedMipmapTargets += target
        }

        private fun createGlHooks(): GlesOffscreenGlHooks = GlesOffscreenGlHooks(
            glBindFramebuffer = ::glBindFramebuffer,
            glViewport = ::glViewport,
            glInvalidateFramebuffer = ::glInvalidateFramebuffer,
            glGenFramebuffers = ::glGenFramebuffers,
            glDeleteFramebuffers = ::glDeleteFramebuffers,
            glGenTextures = ::glGenTextures,
            glDeleteTextures = ::glDeleteTextures,
            glGenRenderbuffers = ::glGenRenderbuffers,
            glDeleteRenderbuffers = ::glDeleteRenderbuffers,
            glFramebufferTexture2D = ::glFramebufferTexture2D,
            glCheckFramebufferStatus = ::glCheckFramebufferStatus,
            glGetError = ::glGetError,
            glBindRenderbuffer = ::glBindRenderbuffer,
            glRenderbufferStorage = ::glRenderbufferStorage,
            glFramebufferRenderbuffer = ::glFramebufferRenderbuffer,
            glActiveTexture = ::glActiveTexture,
            glBindTexture = ::glBindTexture,
            glTexParameteri = ::glTexParameteri,
            glTexImage2D = ::glTexImage2D,
            glGenerateMipmap = ::glGenerateMipmap,
        )

        fun createProbePass(
            isEs3: Boolean = true,
            enableGgxPrefilter: Boolean = false,
            prefilterRenderer: GlesLocalProbeCapturePass.GlesCubemapGgxPrefilterRenderer? = null,
        ): GlesLocalProbeCapturePass = GlesLocalProbeCapturePass(
            isEs3 = isEs3,
            enableGgxPrefilter = enableGgxPrefilter,
            gl = createGlHooks(),
            prefilterRenderer = prefilterRenderer,
        )

        fun createMirrorPass(
            isEs3: Boolean = true,
            gpuMipmapsSupported: Boolean = true,
        ): GlesPlanarMirrorPass = GlesPlanarMirrorPass(
            isEs3 = isEs3,
            gpuMipmapsSupported = gpuMipmapsSupported,
            gl = createGlHooks(),
        )
    }

    private class FakePrefilterRenderer(
        var ready: Boolean = true,
        var failOnCallIndex: Int = -1,
    ) : GlesLocalProbeCapturePass.GlesCubemapGgxPrefilterRenderer {
        val drawCalls = mutableListOf<Triple<Int, Int, Float>>()
        var resetCount = 0
        var destroyCount = 0

        override fun ensureReady(): Boolean {
            if (!ready) return false
            if (failOnCallIndex >= 0 && drawCalls.size >= failOnCallIndex) return false
            return true
        }

        override fun drawFace(sourceCubemapTex: Int, faceIndex: Int, roughness: Float, sourceSize: Float) {
            drawCalls += Triple(sourceCubemapTex, faceIndex, roughness)
        }

        override fun resetAfterContextLoss() {
            resetCount++
        }

        override fun destroy() {
            destroyCount++
        }
    }

    private fun testProbe(isDynamic: Boolean = false, isMirror: Boolean = false): ReflectionProbeParams = ReflectionProbeParams(
        ambiance = 0.25f,
        clipDistance = 0.2f,
        isBox = !isMirror,
        isDynamic = isDynamic,
        isMirror = isMirror,
    )

    private fun testMirror(
        localId: Long = 42L,
        planePoint: Vec3 = Vec3(0f, 10f, 20f),
        planeNormal: Vec3 = Vec3(0f, -1f, 0f),
    ): ResolvedPlanarMirror = ResolvedPlanarMirror(
        localId = localId,
        planePoint = planePoint,
        planeNormal = planeNormal,
        scale = Vec3(3f, 0.1f, 3f),
        clipDistance = 0.1f,
        ambiance = 0f,
        isDynamic = true,
        distSq = 25f,
    )

    private fun det3x3(m: FloatArray): Float = m[0] * (m[5] * m[10] - m[9] * m[6]) -
        m[4] * (m[1] * m[10] - m[9] * m[2]) +
        m[8] * (m[1] * m[6] - m[5] * m[2])

    private fun transformVec4(m: FloatArray, x: Float, y: Float, z: Float, w: Float = 1f): FloatArray = floatArrayOf(
        m[0] * x + m[4] * y + m[8] * z + m[12] * w,
        m[1] * x + m[5] * y + m[9] * z + m[13] * w,
        m[2] * x + m[6] * y + m[10] * z + m[14] * w,
        m[3] * x + m[7] * y + m[11] * z + m[15] * w,
    )

    private fun dummyDrawItem(
        localId: Long,
        meshKey: String,
        isMirror: Boolean = false,
    ): GlesDrawItem<String> = GlesDrawItem(
        localId = localId,
        mesh = meshKey,
        modelMatrix = FloatArray(16).apply {
            this[0] = 1f
            this[5] = 1f
            this[10] = 1f
            this[15] = 1f
        },
        textureGlId = 7,
        colorR = 1f,
        colorG = 1f,
        colorB = 1f,
        colorA = 1f,
        isMirror = isMirror,
    )

    // -------------------------------------------------------------------------
    // Local Probe Capture Pass tests
    // -------------------------------------------------------------------------

    @Test
    fun localProbeCapturesOneFacePerFrameAndPromotesHardwareMippedCubemap() {
        val gl = FakeGlHarness()
        val pass = gl.createProbePass(isEs3 = true, enableGgxPrefilter = false)
        val probe = testProbe()
        val center = Vec3(128f, 128f, 25f)
        var renderedFaces = 0

        for (face in 0 until 5) {
            val ready = pass.stepAndRender(
                probeLocalId = 101L,
                probeCenter = center,
                probe = probe,
                structuralVersion = 1L,
                cameraNear = 0.1f,
                cameraFar = 256f,
                moderateLoad = false,
                allowCapture = true,
                allowDynamicRecapture = false,
                wantHdrColorTarget = true,
                restoreFbo = 7,
                restoreViewportX = 0,
                restoreViewportY = 0,
                restoreWidth = 1080,
                restoreHeight = 2400,
            ) { _, _, camPos ->
                renderedFaces++
                assertEquals(center.x, camPos[0], 1e-4f)
                assertEquals(center.y, camPos[1], 1e-4f)
                assertEquals(center.z, camPos[2], 1e-4f)
            }
            assertEquals("Probe should not be ready before face 5", 0, ready)
            assertEquals(face + 1, renderedFaces)
            assertEquals("Restore FBO after every face", 7, gl.boundFbo)
            assertEquals("Restore GL_TEXTURE0 after every face", GLES20.GL_TEXTURE0, gl.activeTextureUnit)
            assertEquals(1080, gl.lastViewport[2])
            assertEquals(2400, gl.lastViewport[3])
        }

        val promoted = pass.stepAndRender(
            probeLocalId = 101L,
            probeCenter = center,
            probe = probe,
            structuralVersion = 1L,
            cameraNear = 0.1f,
            cameraFar = 256f,
            moderateLoad = false,
            allowCapture = true,
            allowDynamicRecapture = false,
            wantHdrColorTarget = true,
            restoreFbo = 7,
            restoreViewportX = 0,
            restoreViewportY = 0,
            restoreWidth = 1080,
            restoreHeight = 2400,
        ) { _, _, _ -> renderedFaces++ }

        assertEquals(6, renderedFaces)
        assertTrue("Face 5 must promote ready cubemap", promoted > 0)
        assertEquals(promoted, pass.readyTextureFor(101L))
        assertEquals(1, pass.cachedProbeCount)
        assertTrue("HDR R11F_G11F_B10F should be active", pass.isHdrColorTargetActive)
        assertEquals(
            "glGenerateMipmap(GL_TEXTURE_CUBE_MAP) called once on face 5",
            listOf(GLES20.GL_TEXTURE_CUBE_MAP),
            gl.generatedMipmapTargets,
        )
        assertEquals(
            "glInvalidateFramebuffer must be called once per captured face",
            6,
            gl.invalidatedCalls.size,
        )
        assertTrue(
            gl.invalidatedCalls.all {
                it.contentEquals(GlesFramebufferInvalidationPolicy.scenePreBlitAttachments(isEs3 = true))
            },
        )
        assertTrue("Allocated bytes must be positive", pass.allocatedTargetBytes > 0L)
    }

    @Test
    fun localProbeFallsBackFromHdrToRgba8AndDepth24ToDepth16() {
        val gl = FakeGlHarness(
            failHdrFboCompleteness = true,
            failDepth24Renderbuffer = true,
        )
        val pass = gl.createProbePass(isEs3 = true, enableGgxPrefilter = false)
        val probe = testProbe()
        val center = Vec3(10f, 20f, 30f)

        var ready = 0
        for (i in 0 until 6) {
            ready = pass.stepAndRender(
                probeLocalId = 202L,
                probeCenter = center,
                probe = probe,
                structuralVersion = 1L,
                cameraNear = 0.1f,
                cameraFar = 128f,
                moderateLoad = false,
                allowCapture = true,
                allowDynamicRecapture = false,
                wantHdrColorTarget = true,
                restoreFbo = 0,
                restoreViewportX = 0,
                restoreViewportY = 0,
                restoreWidth = 800,
                restoreHeight = 600,
            ) { _, _, _ -> }
        }

        assertFalse("Should not be broken when RGBA8 fallback succeeds", pass.isBroken)
        assertFalse("Should fall back to LDR RGBA8", pass.isHdrColorTargetActive)
        assertTrue("Cubemap should be ready after 6 faces", ready > 0)
        assertTrue(
            "Depth24 should have been attempted before Depth16",
            gl.renderbufferFormats.contains(GLES30.GL_DEPTH_COMPONENT24) &&
                gl.renderbufferFormats.contains(GLES20.GL_DEPTH_COMPONENT16),
        )
    }

    @Test
    fun localProbeLruEvictsFifthProbeAndDefersGlDeletionUntilDestroyRetired() {
        val gl = FakeGlHarness()
        val pass = gl.createProbePass(isEs3 = true, enableGgxPrefilter = false)
        val probe = testProbe()
        val center = Vec3(0f, 0f, 10f)

        val promotedIds = mutableListOf<Int>()
        for (probeId in 1L..5L) {
            var tex = 0
            for (face in 0 until 6) {
                tex = pass.stepAndRender(
                    probeLocalId = probeId,
                    probeCenter = center,
                    probe = probe,
                    structuralVersion = 1L,
                    cameraNear = 0.1f,
                    cameraFar = 128f,
                    moderateLoad = false,
                    allowCapture = true,
                    allowDynamicRecapture = false,
                    wantHdrColorTarget = false,
                    restoreFbo = 0,
                    restoreViewportX = 0,
                    restoreViewportY = 0,
                    restoreWidth = 800,
                    restoreHeight = 600,
                ) { _, _, _ -> }
            }
            assertTrue("Probe $probeId should promote", tex > 0)
            promotedIds += tex
        }

        assertEquals(GlesLocalProbeCapturePass.MAX_CACHED_PROBES, pass.cachedProbeCount)
        assertEquals("Oldest probe 1 must be evicted", 0, pass.readyTextureFor(1L))
        assertTrue("Evicted probe texture must be queued for safe retirement", pass.hasPendingRetired)
        assertFalse(
            "Evicted texture must not be deleted before destroyRetired()",
            gl.deletedTextures.contains(promotedIds[0]),
        )

        pass.destroyRetired()
        assertFalse(pass.hasPendingRetired)
        assertTrue(
            "Evicted texture must be deleted by destroyRetired()",
            gl.deletedTextures.contains(promotedIds[0]),
        )
    }

    @Test
    fun localProbeGgxPrefilterAmortizesOneMipPerFrameAndPromotesPrefilteredCubemap() {
        val gl = FakeGlHarness()
        val prefilter = FakePrefilterRenderer(ready = true)
        val pass = gl.createProbePass(
            isEs3 = true,
            enableGgxPrefilter = true,
            prefilterRenderer = prefilter,
        )
        val probe = testProbe()
        val center = Vec3(5f, 5f, 5f)

        // 6 frames to capture faces 0..5.
        for (face in 0 until 6) {
            val ready = pass.stepAndRender(
                probeLocalId = 303L,
                probeCenter = center,
                probe = probe,
                structuralVersion = 1L,
                cameraNear = 0.1f,
                cameraFar = 128f,
                moderateLoad = false,
                allowCapture = true,
                allowDynamicRecapture = false,
                wantHdrColorTarget = true,
                restoreFbo = 3,
                restoreViewportX = 0,
                restoreViewportY = 0,
                restoreWidth = 1000,
                restoreHeight = 800,
            ) { _, _, _ -> }
            assertEquals("Should still be staging during face capture + prefilter handoff", 0, ready)
        }

        // 7 frames to prefilter mip levels 0..6 (6 faces drawn per mip frame).
        var ready = 0
        for (mip in 0 until GlesLocalProbeCapturePass.DEFAULT_CUBEMAP_LEVELS) {
            ready = pass.stepAndRender(
                probeLocalId = 303L,
                probeCenter = center,
                probe = probe,
                structuralVersion = 1L,
                cameraNear = 0.1f,
                cameraFar = 128f,
                moderateLoad = false,
                allowCapture = true,
                allowDynamicRecapture = false,
                wantHdrColorTarget = true,
                restoreFbo = 3,
                restoreViewportX = 0,
                restoreViewportY = 0,
                restoreWidth = 1000,
                restoreHeight = 800,
            ) { _, _, _ -> }
            assertEquals((mip + 1) * 6, prefilter.drawCalls.size)
            assertEquals("Restore FBO after prefilter mip", 3, gl.boundFbo)
            assertEquals(1000, gl.lastViewport[2])
            assertEquals(800, gl.lastViewport[3])
            if (mip < GlesLocalProbeCapturePass.DEFAULT_CUBEMAP_LEVELS - 1) {
                assertEquals(0, ready)
            }
        }

        assertTrue("Final prefilter mip must promote prefiltered cubemap", ready > 0)
        assertEquals(ready, pass.readyTextureFor(303L))
        // Mip 0 roughness = 0f, mip 6 roughness = 1f.
        assertEquals(0f, prefilter.drawCalls.first().third, 1e-5f)
        assertEquals(1f, prefilter.drawCalls.last().third, 1e-5f)
    }

    @Test
    fun localProbeGgxPrefilterMidPassFailureFallsBackToHardwareMippedCubemap() {
        val gl = FakeGlHarness()
        // Allow ensureReady() during beginPrefilterStaging() and mip 0 (6 draws), fail on mip 1.
        val prefilter = FakePrefilterRenderer(ready = true, failOnCallIndex = 6)
        val pass = gl.createProbePass(
            isEs3 = true,
            enableGgxPrefilter = true,
            prefilterRenderer = prefilter,
        )
        val probe = testProbe()
        val center = Vec3(1f, 2f, 3f)

        for (face in 0 until 6) {
            val _ = pass.stepAndRender(
                probeLocalId = 404L,
                probeCenter = center,
                probe = probe,
                structuralVersion = 1L,
                cameraNear = 0.1f,
                cameraFar = 128f,
                moderateLoad = false,
                allowCapture = true,
                allowDynamicRecapture = false,
                wantHdrColorTarget = false,
                restoreFbo = 0,
                restoreViewportX = 0,
                restoreViewportY = 0,
                restoreWidth = 640,
                restoreHeight = 480,
            ) { _, _, _ -> }
        }
        // Mip 0 succeeds.
        val afterMip0 = pass.stepAndRender(
            probeLocalId = 404L,
            probeCenter = center,
            probe = probe,
            structuralVersion = 1L,
            cameraNear = 0.1f,
            cameraFar = 128f,
            moderateLoad = false,
            allowCapture = true,
            allowDynamicRecapture = false,
            wantHdrColorTarget = false,
            restoreFbo = 0,
            restoreViewportX = 0,
            restoreViewportY = 0,
            restoreWidth = 640,
            restoreHeight = 480,
        ) { _, _, _ -> }
        assertEquals(0, afterMip0)

        // Mip 1 fails -> falls back immediately to hardware-mipped source cubemap.
        val fallbackTex = pass.stepAndRender(
            probeLocalId = 404L,
            probeCenter = center,
            probe = probe,
            structuralVersion = 1L,
            cameraNear = 0.1f,
            cameraFar = 128f,
            moderateLoad = false,
            allowCapture = true,
            allowDynamicRecapture = false,
            wantHdrColorTarget = false,
            restoreFbo = 0,
            restoreViewportX = 0,
            restoreViewportY = 0,
            restoreWidth = 640,
            restoreHeight = 480,
        ) { _, _, _ -> }

        assertTrue("Mid-prefilter failure must promote fallback hardware-mipped cubemap", fallbackTex > 0)
        assertEquals(fallbackTex, pass.readyTextureFor(404L))
        assertFalse("Prefilter fallback should not mark capture pass broken", pass.isBroken)
    }

    @Test
    fun localProbeFboFailureMarksBrokenAndContextLossResetsWithoutGlDeletes() {
        val gl = FakeGlHarness(failAllFboCompleteness = true)
        val prefilter = FakePrefilterRenderer()
        val pass = gl.createProbePass(isEs3 = true, enableGgxPrefilter = true, prefilterRenderer = prefilter)

        val tex = pass.stepAndRender(
            probeLocalId = 505L,
            probeCenter = Vec3(0f, 0f, 0f),
            probe = testProbe(),
            structuralVersion = 1L,
            cameraNear = 0.1f,
            cameraFar = 100f,
            moderateLoad = false,
            allowCapture = true,
            allowDynamicRecapture = false,
            wantHdrColorTarget = true,
            restoreFbo = 2,
            restoreViewportX = 0,
            restoreViewportY = 0,
            restoreWidth = 500,
            restoreHeight = 500,
        ) { _, _, _ -> }

        assertEquals(0, tex)
        assertTrue("FBO failure must latch isBroken", pass.isBroken)
        assertEquals(2, gl.boundFbo)

        // Context loss clears broken flag and state without calling glDelete*.
        val deletesBefore = gl.deletedTextures.size + gl.deletedFbos.size + gl.deletedRenderbuffers.size
        pass.resetAfterContextLoss()
        val deletesAfter = gl.deletedTextures.size + gl.deletedFbos.size + gl.deletedRenderbuffers.size
        assertFalse("resetAfterContextLoss must clear broken latch", pass.isBroken)
        assertEquals("resetAfterContextLoss must not call GL delete", deletesBefore, deletesAfter)
        assertEquals(1, prefilter.resetCount)
        assertFalse(pass.hasAllocatedTargets)
        assertEquals(0L, pass.allocatedTargetBytes)
    }

    @Test
    fun localProbeReleaseTargetsFreesAllGpuHandlesAndZeroesMemory() {
        val gl = FakeGlHarness()
        val pass = gl.createProbePass(isEs3 = true, enableGgxPrefilter = false)
        for (face in 0 until 6) {
            val _ = pass.stepAndRender(
                probeLocalId = 606L,
                probeCenter = Vec3(1f, 1f, 1f),
                probe = testProbe(),
                structuralVersion = 1L,
                cameraNear = 0.1f,
                cameraFar = 100f,
                moderateLoad = false,
                allowCapture = true,
                allowDynamicRecapture = false,
                wantHdrColorTarget = true,
                restoreFbo = 0,
                restoreViewportX = 0,
                restoreViewportY = 0,
                restoreWidth = 800,
                restoreHeight = 600,
            ) { _, _, _ -> }
        }
        assertTrue(pass.hasAllocatedTargets)
        assertTrue(pass.allocatedTargetBytes > 0L)

        pass.releaseTargets()
        assertFalse(pass.hasAllocatedTargets)
        assertEquals(0L, pass.allocatedTargetBytes)
        assertEquals(0, pass.cachedProbeCount)
        assertTrue(gl.deletedFbos.isNotEmpty())
        assertTrue(gl.deletedRenderbuffers.isNotEmpty())
        assertTrue(gl.deletedTextures.isNotEmpty())
    }

    @Test
    fun localProbeGatingBlocksEs2ConstrainedBatterySaverPipStereoCubemapAndIsolation() {
        assertTrue(
            GlesLocalProbeCapturePass.shouldRunLocalProbeCapture(
                isEs3 = true,
                fboBroken = false,
                optionalPostAllowed = true,
                dynamicSkyIbl = true,
                pictureInPictureMode = false,
                stereoPreviewEnabled = false,
                cubemapOverrideActive = false,
                isolatedLocalId = null,
                deviceTier = DeviceTier.STANDARD,
                allowLocalProbeCaptureBudget = true,
            ),
        )
        assertFalse(
            GlesLocalProbeCapturePass.shouldRunLocalProbeCapture(
                isEs3 = false,
                fboBroken = false,
                optionalPostAllowed = true,
                dynamicSkyIbl = true,
                pictureInPictureMode = false,
                stereoPreviewEnabled = false,
                cubemapOverrideActive = false,
                isolatedLocalId = null,
            ),
        )
        assertFalse(
            GlesLocalProbeCapturePass.shouldRunLocalProbeCapture(
                isEs3 = true,
                fboBroken = false,
                optionalPostAllowed = true,
                dynamicSkyIbl = true,
                pictureInPictureMode = false,
                stereoPreviewEnabled = false,
                cubemapOverrideActive = false,
                isolatedLocalId = null,
                deviceTier = DeviceTier.CONSTRAINED,
            ),
        )
        assertFalse(
            GlesLocalProbeCapturePass.shouldRunLocalProbeCapture(
                isEs3 = true,
                fboBroken = false,
                optionalPostAllowed = false,
                dynamicSkyIbl = true,
                pictureInPictureMode = false,
                stereoPreviewEnabled = false,
                cubemapOverrideActive = false,
                isolatedLocalId = null,
            ),
        )
        assertFalse(
            GlesLocalProbeCapturePass.shouldRunLocalProbeCapture(
                isEs3 = true,
                fboBroken = false,
                optionalPostAllowed = true,
                dynamicSkyIbl = true,
                pictureInPictureMode = true,
                stereoPreviewEnabled = false,
                cubemapOverrideActive = false,
                isolatedLocalId = null,
            ),
        )
        assertFalse(
            GlesLocalProbeCapturePass.shouldRunLocalProbeCapture(
                isEs3 = true,
                fboBroken = false,
                optionalPostAllowed = true,
                dynamicSkyIbl = true,
                pictureInPictureMode = false,
                stereoPreviewEnabled = true,
                cubemapOverrideActive = false,
                isolatedLocalId = null,
            ),
        )
        assertFalse(
            GlesLocalProbeCapturePass.shouldRunLocalProbeCapture(
                isEs3 = true,
                fboBroken = false,
                optionalPostAllowed = true,
                dynamicSkyIbl = true,
                pictureInPictureMode = false,
                stereoPreviewEnabled = false,
                cubemapOverrideActive = true,
                isolatedLocalId = null,
            ),
        )
        assertFalse(
            GlesLocalProbeCapturePass.shouldRunLocalProbeCapture(
                isEs3 = true,
                fboBroken = false,
                optionalPostAllowed = true,
                dynamicSkyIbl = true,
                pictureInPictureMode = false,
                stereoPreviewEnabled = false,
                cubemapOverrideActive = false,
                isolatedLocalId = 99L,
            ),
        )
    }

    @Test
    fun localProbeCrossFadeTransitionsSmoothlyAndResets() {
        val fade = GlesLocalProbeCrossFade(tauSeconds = 0.14f)
        assertEquals(0f, fade.currentWeight, 1e-6f)
        val w1 = fade.update(hasReadyProbe = true, dtSeconds = 0.05f)
        assertTrue("Cross-fade should rise smoothly: $w1", w1 in 0.2f..0.45f)
        val w2 = fade.update(hasReadyProbe = true, dtSeconds = 2.0f)
        assertEquals("Cross-fade should converge to 1.0", 1f, w2, 1e-3f)
        val w3 = fade.update(hasReadyProbe = false, dtSeconds = 0.05f)
        assertTrue("Cross-fade should decay smoothly: $w3", w3 in 0.55f..0.8f)
        fade.reset()
        assertEquals(0f, fade.currentWeight, 1e-6f)
    }

    private fun captureProbeToReady(
        pass: GlesLocalProbeCapturePass,
        probeLocalId: Long,
        center: Vec3 = Vec3(128f, 128f, 25f),
        probe: ReflectionProbeParams = testProbe(),
        structuralVersion: Long = 1L,
    ): Int {
        var ready = 0
        for (face in 0 until LocalProbeCaptureScheduler.FACE_COUNT) {
            ready = pass.stepAndRender(
                probeLocalId = probeLocalId,
                probeCenter = center,
                probe = probe,
                structuralVersion = structuralVersion,
                cameraNear = 0.1f,
                cameraFar = 256f,
                moderateLoad = false,
                allowCapture = true,
                allowDynamicRecapture = false,
                wantHdrColorTarget = true,
                restoreFbo = 7,
                restoreViewportX = 0,
                restoreViewportY = 0,
                restoreWidth = 1080,
                restoreHeight = 2400,
            ) { _, _, _ -> }
        }
        assertNotEquals("Probe $probeLocalId should become ready after 6 faces", 0, ready)
        return ready
    }

    private fun boxUniformsFor(
        center: Vec3,
        halfExtents: Vec3 = Vec3(5f, 5f, 4f),
        weight: Float,
    ): LocalBoxProbeBindingLogic.BoxProbeUniforms = LocalBoxProbeBindingLogic.BoxProbeUniforms.fromTransform(
        center = center,
        rotation = Quat(0f, 0f, 0f, 1f),
        halfExtents = halfExtents,
        maxMipLevel = 6f,
        iblIntensity = 1f,
        weight = weight,
    )

    @Test
    fun localProbeBindingPreservesLastValidProbeDuringFadeOutAndClearsAtZero() {
        val gl = FakeGlHarness()
        val pass = gl.createProbePass(isEs3 = true, enableGgxPrefilter = false)
        val probeTex = captureProbeToReady(pass, probeLocalId = 101L)
        assertTrue(pass.isCachedTexture(probeTex))
        assertFalse(pass.isCachedTexture(0))

        val fade = GlesLocalProbeCrossFade(tauSeconds = 0.14f)
        val probeCenter = Vec3(128f, 128f, 25f)

        // Ramp fully into the ready box probe.
        val active = resolveGlesLocalProbeBinding(
            crossFade = fade,
            dtSeconds = 2.0f,
            readyProbeTex = probeTex,
            hasReadyBoxProbe = true,
            previousTexId = 0,
            previousUniforms = null,
            isTextureCached = pass::isCachedTexture,
        ) { weight -> boxUniformsFor(probeCenter, weight = weight) }

        assertEquals(probeTex, active.texId)
        val activeUniforms = checkNotNull(active.uniforms)
        assertEquals(1f, activeUniforms.weight, 1e-4f)

        // Leave the probe volume: binding must retain probeTex and geometry while weight decays.
        var buildCallsOnFadeOut = 0
        val decay1 = resolveGlesLocalProbeBinding(
            crossFade = fade,
            dtSeconds = 0.05f,
            readyProbeTex = 0,
            hasReadyBoxProbe = false,
            previousTexId = active.texId,
            previousUniforms = activeUniforms,
            isTextureCached = pass::isCachedTexture,
        ) { weight ->
            buildCallsOnFadeOut++
            boxUniformsFor(probeCenter, weight = weight)
        }
        assertEquals(0, buildCallsOnFadeOut)
        assertEquals("Fading probe must retain previous texture handle", probeTex, decay1.texId)
        val decay1Uniforms = checkNotNull(decay1.uniforms)
        assertEquals(probeCenter, decay1Uniforms.center)
        assertEquals(activeUniforms.halfExtents, decay1Uniforms.halfExtents)
        assertTrue("First decay step must stay strictly between 0 and 1: ${decay1Uniforms.weight}", decay1Uniforms.weight in 0.55f..0.8f)

        val decay2 = resolveGlesLocalProbeBinding(
            crossFade = fade,
            dtSeconds = 0.05f,
            readyProbeTex = 0,
            hasReadyBoxProbe = false,
            previousTexId = decay1.texId,
            previousUniforms = decay1Uniforms,
            isTextureCached = pass::isCachedTexture,
        ) { weight -> boxUniformsFor(probeCenter, weight = weight) }
        assertEquals(probeTex, decay2.texId)
        val decay2Uniforms = checkNotNull(decay2.uniforms)
        assertTrue(
            "Subsequent decay step must decrease monotonically (${decay2Uniforms.weight} < ${decay1Uniforms.weight})",
            decay2Uniforms.weight < decay1Uniforms.weight && decay2Uniforms.weight > 1e-4f,
        )

        // Finish decaying to 0f: binding must clear cleanly.
        val cleared = resolveGlesLocalProbeBinding(
            crossFade = fade,
            dtSeconds = 2.0f,
            readyProbeTex = 0,
            hasReadyBoxProbe = false,
            previousTexId = decay2.texId,
            previousUniforms = decay2Uniforms,
            isTextureCached = pass::isCachedTexture,
        ) { weight -> boxUniformsFor(probeCenter, weight = weight) }
        assertEquals(0, cleared.texId)
        assertNull(cleared.uniforms)
        assertEquals(0f, fade.currentWeight, 1e-6f)
    }

    @Test
    fun localProbeBindingSwitchesCleanlyWhenNewProbeBecomesReady() {
        val gl = FakeGlHarness()
        val pass = gl.createProbePass(isEs3 = true, enableGgxPrefilter = false)
        val probeATex = captureProbeToReady(pass, probeLocalId = 201L, center = Vec3(10f, 10f, 20f))
        val probeBTex = captureProbeToReady(pass, probeLocalId = 202L, center = Vec3(40f, 40f, 20f))
        assertNotEquals(probeATex, probeBTex)

        val fade = GlesLocalProbeCrossFade(tauSeconds = 0.14f)
        val boundA = resolveGlesLocalProbeBinding(
            crossFade = fade,
            dtSeconds = 2.0f,
            readyProbeTex = probeATex,
            hasReadyBoxProbe = true,
            previousTexId = 0,
            previousUniforms = null,
            isTextureCached = pass::isCachedTexture,
        ) { weight -> boxUniformsFor(Vec3(10f, 10f, 20f), weight = weight) }

        // Partially fade out from probe A.
        val fadingA = resolveGlesLocalProbeBinding(
            crossFade = fade,
            dtSeconds = 0.08f,
            readyProbeTex = 0,
            hasReadyBoxProbe = false,
            previousTexId = boundA.texId,
            previousUniforms = boundA.uniforms,
            isTextureCached = pass::isCachedTexture,
        ) { weight -> boxUniformsFor(Vec3(10f, 10f, 20f), weight = weight) }
        assertEquals(probeATex, fadingA.texId)
        val fadingAUniforms = checkNotNull(fadingA.uniforms)

        // Enter ready probe B: must switch immediately to probe B with rising fade weight.
        val boundB = resolveGlesLocalProbeBinding(
            crossFade = fade,
            dtSeconds = 0.05f,
            readyProbeTex = probeBTex,
            hasReadyBoxProbe = true,
            previousTexId = fadingA.texId,
            previousUniforms = fadingAUniforms,
            isTextureCached = pass::isCachedTexture,
        ) { weight -> boxUniformsFor(Vec3(40f, 40f, 20f), halfExtents = Vec3(8f, 6f, 4f), weight = weight) }

        assertEquals(probeBTex, boundB.texId)
        val boundBUniforms = checkNotNull(boundB.uniforms)
        assertEquals(Vec3(40f, 40f, 20f), boundBUniforms.center)
        assertEquals(Vec3(8f, 6f, 4f), boundBUniforms.halfExtents)
        assertTrue(
            "Weight should rise again after entering probe B (${boundBUniforms.weight} > ${fadingAUniforms.weight})",
            boundBUniforms.weight > fadingAUniforms.weight,
        )
    }

    @Test
    fun localProbeBindingImmediatelyUnbindsAndResetsWhenFadingTextureIsEvictedOrReleased() {
        val gl = FakeGlHarness()
        val pass = gl.createProbePass(isEs3 = true, enableGgxPrefilter = false)
        val probe1Tex = captureProbeToReady(pass, probeLocalId = 301L)
        val fade = GlesLocalProbeCrossFade(tauSeconds = 0.14f)

        val active = resolveGlesLocalProbeBinding(
            crossFade = fade,
            dtSeconds = 2.0f,
            readyProbeTex = probe1Tex,
            hasReadyBoxProbe = true,
            previousTexId = 0,
            previousUniforms = null,
            isTextureCached = pass::isCachedTexture,
        ) { weight -> boxUniformsFor(Vec3(128f, 128f, 25f), weight = weight) }
        assertEquals(probe1Tex, active.texId)

        // Capture 4 additional probes to evict probe 1 into the retired queue (MAX_CACHED_PROBES = 4).
        val probe2Tex = captureProbeToReady(pass, probeLocalId = 302L)
        val _ = captureProbeToReady(pass, probeLocalId = 303L)
        val _ = captureProbeToReady(pass, probeLocalId = 304L)
        val _ = captureProbeToReady(pass, probeLocalId = 305L)

        assertTrue("Evicted probe 1 must be queued as retired", pass.hasPendingRetired)
        assertFalse("Evicted probe 1 must no longer report as cached", pass.isCachedTexture(probe1Tex))
        assertTrue("Remaining probe 2 must still be cached", pass.isCachedTexture(probe2Tex))

        // Before destroyRetired() runs, resolving binding must drop probe1Tex and reset cross-fade.
        val afterEviction = resolveGlesLocalProbeBinding(
            crossFade = fade,
            dtSeconds = 0.05f,
            readyProbeTex = 0,
            hasReadyBoxProbe = false,
            previousTexId = active.texId,
            previousUniforms = active.uniforms,
            isTextureCached = pass::isCachedTexture,
        ) { weight -> boxUniformsFor(Vec3(128f, 128f, 25f), weight = weight) }

        assertEquals(0, afterEviction.texId)
        assertNull(afterEviction.uniforms)
        assertEquals("Cross-fade must reset when fading texture was evicted", 0f, fade.currentWeight, 1e-6f)

        pass.destroyRetired()
        assertTrue("Retired probe 1 texture must be deleted after unbind", probe1Tex in gl.deletedTextures)

        // Now bind probe 2, then call releaseTargets() (e.g. FBO allocation failure) before fade-out finishes.
        val active2 = resolveGlesLocalProbeBinding(
            crossFade = fade,
            dtSeconds = 2.0f,
            readyProbeTex = probe2Tex,
            hasReadyBoxProbe = true,
            previousTexId = 0,
            previousUniforms = null,
            isTextureCached = pass::isCachedTexture,
        ) { weight -> boxUniformsFor(Vec3(128f, 128f, 25f), weight = weight) }
        assertEquals(probe2Tex, active2.texId)

        pass.releaseTargets()
        assertFalse(pass.isCachedTexture(probe2Tex))

        val afterRelease = resolveGlesLocalProbeBinding(
            crossFade = fade,
            dtSeconds = 0.05f,
            readyProbeTex = 0,
            hasReadyBoxProbe = false,
            previousTexId = active2.texId,
            previousUniforms = active2.uniforms,
            isTextureCached = pass::isCachedTexture,
        ) { weight -> boxUniformsFor(Vec3(128f, 128f, 25f), weight = weight) }

        assertEquals(0, afterRelease.texId)
        assertNull(afterRelease.uniforms)
        assertEquals("Cross-fade must reset when targets were released", 0f, fade.currentWeight, 1e-6f)
    }

    @Test
    fun localProbeBindingTinyDtRampUpDoesNotResetCrossFadeAndIsCachedTexturePreservesLruOrder() {
        val gl = FakeGlHarness()
        val pass = gl.createProbePass(isEs3 = true, enableGgxPrefilter = false)
        val probe1Tex = captureProbeToReady(pass, probeLocalId = 401L)
        val probe2Tex = captureProbeToReady(pass, probeLocalId = 402L)
        val probe3Tex = captureProbeToReady(pass, probeLocalId = 403L)
        val probe4Tex = captureProbeToReady(pass, probeLocalId = 404L)

        // Read-only liveness check on the oldest entry must NOT refresh its LRU recency.
        assertTrue(pass.isCachedTexture(probe1Tex))
        val probe5Tex = captureProbeToReady(pass, probeLocalId = 405L)
        assertFalse("Probe 1 should still be the LRU victim after isCachedTexture()", pass.isCachedTexture(probe1Tex))
        assertTrue(pass.isCachedTexture(probe2Tex))
        assertTrue(pass.isCachedTexture(probe3Tex))
        assertTrue(pass.isCachedTexture(probe4Tex))
        assertTrue(pass.isCachedTexture(probe5Tex))

        // Tiny dtSeconds when entering a ready probe leaves 0 < fadeWeight <= 1e-4f:
        // binding stays cleared, but crossFade must NOT be reset so next frame continues ramping up.
        val fade = GlesLocalProbeCrossFade(tauSeconds = 0.14f)
        val tinyStep = resolveGlesLocalProbeBinding(
            crossFade = fade,
            dtSeconds = 1e-6f,
            readyProbeTex = probe5Tex,
            hasReadyBoxProbe = true,
            previousTexId = 0,
            previousUniforms = null,
            isTextureCached = pass::isCachedTexture,
        ) { weight -> boxUniformsFor(Vec3(128f, 128f, 25f), weight = weight) }

        assertEquals(0, tinyStep.texId)
        assertNull(tinyStep.uniforms)
        assertTrue(
            "Tiny dt ramp-up must preserve positive crossFade weight without resetting: ${fade.currentWeight}",
            fade.currentWeight > 0f && fade.currentWeight <= 1e-4f,
        )

        val nextStep = resolveGlesLocalProbeBinding(
            crossFade = fade,
            dtSeconds = 0.05f,
            readyProbeTex = probe5Tex,
            hasReadyBoxProbe = true,
            previousTexId = tinyStep.texId,
            previousUniforms = tinyStep.uniforms,
            isTextureCached = pass::isCachedTexture,
        ) { weight -> boxUniformsFor(Vec3(128f, 128f, 25f), weight = weight) }
        assertEquals(probe5Tex, nextStep.texId)
        val nextStepUniforms = checkNotNull(nextStep.uniforms)
        assertTrue(nextStepUniforms.weight > 0.2f)
    }

    @Test
    fun localProbeFaceMatricesAreRightHandedAndFiniteForAllSixFaces() {
        val view = FloatArray(16)
        val proj = FloatArray(16)
        val viewProj = FloatArray(16)
        val skyViewProj = FloatArray(16)
        val center = Vec3(100f, 50f, 25f)

        for (face in 0 until LocalProbeCaptureScheduler.FACE_COUNT) {
            GlesLocalProbeCapturePass.buildFaceMatrices(
                center = center,
                faceIndex = face,
                near = 0.2f,
                far = 256f,
                outView = view,
                outProj = proj,
                outViewProj = viewProj,
                outSkyViewProj = skyViewProj,
            )
            assertEquals("Face $face view must be right-handed", 1f, det3x3(view), 1e-4f)
            assertTrue("Face $face viewProj must be finite", viewProj.all { it.isFinite() })
            assertTrue("Face $face skyViewProj must be finite", skyViewProj.all { it.isFinite() })
        }
    }

    // -------------------------------------------------------------------------
    // Planar Mirror Pass tests
    // -------------------------------------------------------------------------

    @Test
    fun planarMirrorPassAllocatesHalfResCappedAt512InvalidatesDepthAndUpdatesBindingState() {
        val gl = FakeGlHarness()
        val pass = gl.createMirrorPass(isEs3 = true, gpuMipmapsSupported = true)
        val mirror = testMirror(localId = 777L)
        val pose = CameraPose(
            eye = Vec3(0f, 5f, 20f),
            center = Vec3(0f, 10f, 20f),
            up = Vec3(0f, 0f, 1f),
        )

        assertTrue(
            pass.beginPass(
                viewportWidth = 2400,
                viewportHeight = 1080,
                wantHdrColorTarget = true,
                restoreFbo = 5,
            ),
        )
        assertTrue(
            "Target must be capped at 512 px",
            pass.allocatedWidth <= GlesPlanarMirrorPass.MAX_TARGET_DIM &&
                pass.allocatedHeight <= GlesPlanarMirrorPass.MAX_TARGET_DIM,
        )
        assertEquals(512, pass.allocatedWidth)
        assertEquals(230, pass.allocatedHeight)
        assertTrue("HDR R11F_G11F_B10F should be active", pass.isHdrColorTargetActive)

        val oblique = pass.prepareMatrices(
            mainCameraPose = pose,
            fovYDegrees = 60.0,
            aspect = 2400.0 / 1080.0,
            mirror = mirror,
            cameraNear = 0.1f,
            cameraFar = 256f,
        )
        assertTrue("Frontal mirror view should use oblique near-plane clipping", oblique)

        pass.endPass(
            activeMirror = mirror,
            restoreFbo = 5,
            restoreViewportX = 0,
            restoreViewportY = 0,
            restoreWidth = 2400,
            restoreHeight = 1080,
        )

        assertTrue(pass.isReadyThisFrame)
        assertTrue(pass.reflectionTextureId > 0)
        assertEquals(5, gl.boundFbo)
        assertEquals(GLES20.GL_TEXTURE0, gl.activeTextureUnit)
        assertEquals(2400, gl.lastViewport[2])
        assertEquals(1080, gl.lastViewport[3])
        assertEquals(1, gl.invalidatedCalls.size)
        assertEquals(listOf(GLES20.GL_TEXTURE_2D), gl.generatedMipmapTargets)
        assertTrue(pass.bindingState.isActiveFor(777L))
        assertFalse(pass.bindingState.isActiveFor(888L))
        assertTrue(pass.allocatedTargetBytes > 0L)
    }

    @Test
    fun planarMirrorMatricesFlipClipXForGlCwAndPreserveObliqueNearPlaneClipping() {
        val mirror = testMirror(
            planePoint = Vec3(0f, 10f, 20f),
            planeNormal = Vec3(0f, -1f, 0f),
        )
        val pose = CameraPose(
            eye = Vec3(1f, 4f, 20f),
            center = Vec3(0f, 10f, 20f),
            up = Vec3(0f, 0f, 1f),
        )
        val view = FloatArray(16)
        val proj = FloatArray(16)
        val viewProj = FloatArray(16)
        val skyViewProj = FloatArray(16)
        val camPos = FloatArray(3)

        val oblique = GlesPlanarMirrorPass.prepareMirrorPassMatrices(
            mainCameraPose = pose,
            fovYDegrees = 60.0,
            aspect = 16.0 / 9.0,
            mirror = mirror,
            cameraNear = 0.1f,
            cameraFar = 256f,
            outView = view,
            outProj = proj,
            outViewProj = viewProj,
            outSkyViewProj = skyViewProj,
            outCamPos = camPos,
        )
        assertTrue(oblique)
        // Reflected eye across y=10 from y=4 is y=16.
        assertEquals(1f, camPos[0], 1e-4f)
        assertEquals(16f, camPos[1], 1e-4f)
        assertEquals(20f, camPos[2], 1e-4f)

        // View is right-handed (+1), X-flipped projection has negative determinant -> GL_CW winding.
        assertEquals(1f, det3x3(view), 1e-4f)
        assertTrue("Clip-X flip must negate proj[0]", proj[0] < 0f)

        // Points lying on the mirror plane must project to the near clip plane (ndc.z == -1).
        val onPlane = transformVec4(viewProj, 0f, 10f, 20f, 1f)
        assertTrue("Mirror plane point must have positive clip W", onPlane[3] > 0f)
        val ndcZ = onPlane[2] / onPlane[3]
        assertEquals("Oblique near plane must coincide with mirror plane (ndc.z == -1)", -1f, ndcZ, 1e-3f)
    }

    @Test
    fun planarMirrorMatricesFallbackToStandardProjectionAtGrazingAngle() {
        val mirror = testMirror(
            planePoint = Vec3(0f, 10f, 20f),
            planeNormal = Vec3(0f, -1f, 0f),
        )
        // Eye lies directly on the mirror plane -> grazing/degenerate oblique clip.
        val pose = CameraPose(
            eye = Vec3(0f, 10f, 20f),
            center = Vec3(5f, 10f, 20f),
            up = Vec3(0f, 0f, 1f),
        )
        val view = FloatArray(16)
        val proj = FloatArray(16)
        val viewProj = FloatArray(16)
        val skyViewProj = FloatArray(16)
        val camPos = FloatArray(3)

        val oblique = GlesPlanarMirrorPass.prepareMirrorPassMatrices(
            mainCameraPose = pose,
            fovYDegrees = 60.0,
            aspect = 1.5,
            mirror = mirror,
            cameraNear = 0.1f,
            cameraFar = 256f,
            outView = view,
            outProj = proj,
            outViewProj = viewProj,
            outSkyViewProj = skyViewProj,
            outCamPos = camPos,
        )
        assertFalse("Grazing mirror view must fall back to standard projection", oblique)
        assertTrue(viewProj.all { it.isFinite() })
    }

    @Test
    fun planarMirrorFallsBackToRgba8AndMarksBrokenOnCompleteFailure() {
        val hdrFailGl = FakeGlHarness(failHdrFboCompleteness = true)
        val hdrFallbackPass = hdrFailGl.createMirrorPass(isEs3 = true)
        assertTrue(hdrFallbackPass.beginPass(1200, 800, wantHdrColorTarget = true))
        assertFalse(hdrFallbackPass.isBroken)
        assertFalse(hdrFallbackPass.isHdrColorTargetActive)

        val allFailGl = FakeGlHarness(failAllFboCompleteness = true)
        val brokenPass = allFailGl.createMirrorPass(isEs3 = true)
        assertFalse(brokenPass.beginPass(1200, 800, wantHdrColorTarget = true, restoreFbo = 4))
        assertTrue(brokenPass.isBroken)
        assertEquals(4, allFailGl.boundFbo)

        brokenPass.resetAfterContextLoss()
        assertFalse(brokenPass.isBroken)
    }

    @Test
    fun planarMirrorExcludesMirrorPrimsFromReflectedDrawListAndStaticInstancing() {
        val opaque = listOf(
            dummyDrawItem(1L, "wall", isMirror = false),
            dummyDrawItem(2L, "mirror_1", isMirror = true),
            dummyDrawItem(3L, "chair", isMirror = false),
            dummyDrawItem(4L, "mirror_2", isMirror = true),
        )
        val filtered = mutableListOf<GlesDrawItem<String>>()
        val _ = GlesPlanarMirrorPass.filterOpaqueDrawItemsForMirrorPass(opaque, filtered)
        assertEquals(listOf("wall", "chair"), filtered.map { it.mesh })

        assertTrue(GlesDrawListPlanner.isEligibleForStaticInstancing(opaque[0]))
        assertFalse(
            "Mirror prims must never be statically instanced so per-prim uMirrorParams stays accurate",
            GlesDrawListPlanner.isEligibleForStaticInstancing(opaque[1]),
        )
    }

    @Test
    fun planarMirrorGatingBlocksEs2ConstrainedBatterySaverPipStereoCubemapAndIsolation() {
        assertTrue(
            GlesPlanarMirrorPass.shouldRenderPlanarMirror(
                isEs3 = true,
                fboBroken = false,
                optionalPostAllowed = true,
                pictureInPictureMode = false,
                stereoPreviewEnabled = false,
                cubemapOverrideActive = false,
                isolatedLocalId = null,
                hasReflectionProbes = true,
                deviceTier = DeviceTier.STANDARD,
                allowPlanarMirrorsBudget = true,
                shadowDetail = 1,
            ),
        )
        assertTrue(
            GlesPlanarMirrorPass.shouldRenderPlanarMirror(
                isEs3 = true,
                fboBroken = false,
                optionalPostAllowed = true,
                pictureInPictureMode = false,
                stereoPreviewEnabled = false,
                cubemapOverrideActive = false,
                isolatedLocalId = null,
                hasReflectionProbes = true,
                deviceTier = DeviceTier.STANDARD,
                allowPlanarMirrorsBudget = true,
                shadowDetail = 2,
            ),
        )
        assertFalse(
            GlesPlanarMirrorPass.shouldRenderPlanarMirror(
                isEs3 = true,
                fboBroken = false,
                optionalPostAllowed = true,
                pictureInPictureMode = false,
                stereoPreviewEnabled = false,
                cubemapOverrideActive = false,
                isolatedLocalId = null,
                hasReflectionProbes = true,
                deviceTier = DeviceTier.STANDARD,
                allowPlanarMirrorsBudget = true,
                shadowDetail = 0,
            ),
        )
        assertFalse(
            GlesPlanarMirrorPass.shouldRenderPlanarMirror(
                isEs3 = true,
                fboBroken = false,
                optionalPostAllowed = true,
                pictureInPictureMode = false,
                stereoPreviewEnabled = false,
                cubemapOverrideActive = false,
                isolatedLocalId = null,
                hasReflectionProbes = true,
                deviceTier = DeviceTier.HIGH_END,
                allowPlanarMirrorsBudget = true,
                shadowDetail = -1,
            ),
        )
        assertFalse(
            GlesPlanarMirrorPass.shouldRenderPlanarMirror(
                isEs3 = true,
                fboBroken = false,
                optionalPostAllowed = true,
                pictureInPictureMode = false,
                stereoPreviewEnabled = false,
                cubemapOverrideActive = false,
                isolatedLocalId = null,
                hasReflectionProbes = true,
                deviceTier = DeviceTier.STANDARD,
                allowPlanarMirrorsBudget = true,
                shadowDetail = GraphicsPreset.LOW.shadowDetail,
            ),
        )
        assertFalse(
            GlesPlanarMirrorPass.shouldRenderPlanarMirror(
                isEs3 = true,
                fboBroken = false,
                optionalPostAllowed = true,
                pictureInPictureMode = false,
                stereoPreviewEnabled = false,
                cubemapOverrideActive = false,
                isolatedLocalId = null,
                hasReflectionProbes = true,
                deviceTier = DeviceTier.STANDARD,
                allowPlanarMirrorsBudget = true,
                shadowDetail = GraphicsPreset.LOW_MID.shadowDetail,
            ),
        )
        assertFalse(
            GlesPlanarMirrorPass.shouldRenderPlanarMirror(
                isEs3 = false,
                fboBroken = false,
                optionalPostAllowed = true,
                pictureInPictureMode = false,
                stereoPreviewEnabled = false,
                cubemapOverrideActive = false,
                isolatedLocalId = null,
                hasReflectionProbes = true,
            ),
        )
        assertFalse(
            GlesPlanarMirrorPass.shouldRenderPlanarMirror(
                isEs3 = true,
                fboBroken = false,
                optionalPostAllowed = true,
                pictureInPictureMode = false,
                stereoPreviewEnabled = false,
                cubemapOverrideActive = false,
                isolatedLocalId = null,
                hasReflectionProbes = true,
                deviceTier = DeviceTier.CONSTRAINED,
            ),
        )
        assertFalse(
            GlesPlanarMirrorPass.shouldRenderPlanarMirror(
                isEs3 = true,
                fboBroken = false,
                optionalPostAllowed = false,
                pictureInPictureMode = false,
                stereoPreviewEnabled = false,
                cubemapOverrideActive = false,
                isolatedLocalId = null,
                hasReflectionProbes = true,
            ),
        )
    }

    @Test
    fun gpuMemoryBreakdownAccountsForLocalProbeAndPlanarMirrorTargets() {
        val breakdown = GlesGpuMemoryBreakdown()
        val _ = GlesGpuMemoryBreakdown.populate(
            out = breakdown,
            cachedTextureBytes = 100L,
            mediaTextureBytes = 0L,
            legacyBumpTextureBytes = 0L,
            sharedGeometryCacheBytes = 200L,
            ownedDrawnGeometryBytes = 0L,
            environmentGeometryBytes = 0L,
            waterPrimGeometryBytes = 0L,
            parcelOverlayGeometryBytes = 0L,
            hudGeometryBytes = 0L,
            postPassGeometryBytes = 0L,
            shadowTargetBytes = 400L,
            postTargetBytes = 0L,
            waterReflectionTargetBytes = 0L,
            localProbeTargetBytes = 500_000L,
            planarMirrorTargetBytes = 750_000L,
        )
        assertEquals(400L + 500_000L + 750_000L, breakdown.passBufferBytes)
        assertEquals(
            100L + 200L + 400L + 500_000L + 750_000L,
            breakdown.totalBytes,
        )
    }

    // -------------------------------------------------------------------------
    // Shader, Texture-Unit & Uniform Location Contracts
    // -------------------------------------------------------------------------

    @Test
    fun localProbeAndPlanarMirrorTextureUnitsAreDistinctAndWithinEs3MinimumLimit() {
        val usedUnits = listOf(
            0, // albedo
            1, // normal
            2, // metallic-roughness
            3, // emissive
            4, // shadow map
            5, // spotlight projector 0
            6, // spotlight projector 1
            7, // spotlight projector shadow atlas
            8, // occlusion
            GlesSkyIblManager.LIT_IBL_ENV_TEXTURE_UNIT, // 10: sky IBL cubemap
            GlesSkyIblManager.LIT_BRDF_LUT_TEXTURE_UNIT, // 11: BRDF LUT
            12, // glTF specular map
            GlesSkyIblManager.LIT_LOCAL_PROBE_TEXTURE_UNIT, // 13: local box probe cubemap
            GlesSkyIblManager.LIT_PLANAR_MIRROR_TEXTURE_UNIT, // 14: planar mirror 2D reflection
        )
        assertEquals(13, GlesSkyIblManager.LIT_LOCAL_PROBE_TEXTURE_UNIT)
        assertEquals(14, GlesSkyIblManager.LIT_PLANAR_MIRROR_TEXTURE_UNIT)
        assertEquals("Texture units must be unique", usedUnits.size, usedUnits.toSet().size)
        assertTrue("All units must be < 16 (ES 3.0 minimum)", usedUnits.all { it in 0..15 })
    }

    @Test
    fun es3LitShadersDeclareLocalProbeAndPlanarMirrorUniformsAndEs2OmitsThem() {
        val requiredEs3Symbols = listOf(
            "uniform samplerCube uLocalProbeMap;",
            "uniform highp vec3 uLocalProbeCenter;",
            "uniform vec3 uLocalProbeAxisX;",
            "uniform vec3 uLocalProbeAxisY;",
            "uniform vec3 uLocalProbeAxisZ;",
            "uniform vec3 uLocalProbeHalfExtents;",
            "uniform vec4 uLocalProbeParams;",
            "uniform float uLocalProbeWeight;",
            "uniform sampler2D uMirrorMap;",
            "uniform highp mat4 uMirrorViewProj;",
            "uniform vec4 uMirrorParams;",
        )

        for (id in listOf(GlesShaderProgramId.PRIM_LIT, GlesShaderProgramId.RIGGED_MESH)) {
            val es3 = GlesShaderCatalog.shaderPair(id, useEs3 = true)
            for (symbol in requiredEs3Symbols) {
                assertTrue(
                    "ES 3.0 $id fragment shader missing '$symbol'",
                    es3.fragmentSource.contains(symbol),
                )
            }
            assertTrue(
                "ES 3.0 $id must invoke local probe box projection",
                es3.fragmentSource.contains("uLocalProbeWeight > 0.001"),
            )
            assertTrue(
                "ES 3.0 $id must composite planar mirror reflection",
                es3.fragmentSource.contains("uMirrorParams.x > 0.5"),
            )

            val es2 = GlesShaderCatalog.shaderPair(id, useEs3 = false)
            assertFalse("ES 2.0 $id must not declare uLocalProbeMap", es2.fragmentSource.contains("uLocalProbeMap"))
            assertFalse("ES 2.0 $id must not declare uMirrorMap", es2.fragmentSource.contains("uMirrorMap"))
        }

        // GGX prefilter shaders must target #version 300 es cleanly.
        assertTrue(GlesLocalProbeGgxPrefilterShaders.VERTEX_SHADER.startsWith("#version 300 es"))
        assertTrue(GlesLocalProbeGgxPrefilterShaders.FRAGMENT_SHADER.startsWith("#version 300 es"))
        assertTrue(GlesLocalProbeGgxPrefilterShaders.FRAGMENT_SHADER.contains("uniform samplerCube uSourceCubemap;"))
    }

    @Test
    fun glesProgramInitializesMirrorUniformLocationsToInvalid() {
        val program = GlesProgram(
            id = GlesShaderProgramId.PRIM_LIT,
            handle = 0,
            glslVersionLabel = "300 es",
            maxBones = 0,
        )
        assertEquals(-1, program.uMirrorParamsLoc)
        assertEquals(-1, program.uMirrorViewProjLoc)
    }

    @Test
    fun skyIblShaderSnippetsAreNonEmptyAndMatchUniformNames() {
        assertTrue(GlesSkyIblShaderSnippets.localProbeUniformsDeclsSnippet("").contains("uLocalProbeMap"))
        assertTrue(GlesSkyIblShaderSnippets.localProbeBoxProjectionSnippet("").contains("uLocalProbeHalfExtents"))
        assertTrue(GlesSkyIblShaderSnippets.planarMirrorUniformsDeclsSnippet("").contains("uMirrorMap"))
        assertTrue(GlesSkyIblShaderSnippets.planarMirrorCompositeSnippet("").contains("uMirrorViewProj"))
        assertTrue(GlesSkyIblShaderSnippets.legacyPlanarMirrorCompositeSnippet("").contains("uMirrorMap"))
        assertTrue(GlesSkyIblShaderSnippets.legacyPlanarMirrorCompositeSnippet("").contains("shaded = mix("))
        assertNotEquals(
            GlesSkyIblManager.LIT_LOCAL_PROBE_TEXTURE_UNIT,
            GlesSkyIblManager.LIT_PLANAR_MIRROR_TEXTURE_UNIT,
        )
    }

    // -------------------------------------------------------------------------
    // Offscreen Reflection Capture Color-Space Policy (HDR & SDR Fallback)
    // -------------------------------------------------------------------------

    @Test
    fun offscreenReflectionCapturePolicyUsesLinearSpaceInBothSdrFallbackAndHdrModes() {
        val sdrFallbackCapture = resolveGlesOffscreenReflectionCaptureColorSpace(sceneLinearOutput = false)
        assertTrue(sdrFallbackCapture.wantHdrColorTarget)
        assertFalse(sdrFallbackCapture.directToneMap)
        assertTrue(sdrFallbackCapture.linearOutput)
        assertEquals(0f, sdrFallbackCapture.toneMapEnabled, 0f)

        val hdrSceneCapture = resolveGlesOffscreenReflectionCaptureColorSpace(sceneLinearOutput = true)
        assertEquals(hdrSceneCapture, sdrFallbackCapture)
    }

    @Test
    fun offscreenReflectionCaptureClearColorDecodesSrgbSkyToLinearInSdrFallbackMode() {
        val capturePolicy = resolveGlesOffscreenReflectionCaptureColorSpace(sceneLinearOutput = false)
        val srgbSky = floatArrayOf(0.5f, 0.5f, 0.5f)

        val sdrSceneClear = resolveGlesClearColor(StudioBackdropMode.WORLD, srgbSky, linearOutput = false)
        val linearCaptureClear = resolveGlesClearColor(
            StudioBackdropMode.WORLD,
            srgbSky,
            linearOutput = capturePolicy.linearOutput,
        )

        assertEquals(0.5f, sdrSceneClear[0], 1e-5f)
        // sRGB 0.5 decodes to ~0.214041 in linear light, preventing double gamma encoding.
        assertTrue(
            "Linear capture clear color (${linearCaptureClear[0]}) must be darker than sRGB 0.5",
            linearCaptureClear[0] in 0.20f..0.23f,
        )
        assertEquals(linearCaptureClear[0], linearCaptureClear[1], 1e-5f)
        assertEquals(linearCaptureClear[0], linearCaptureClear[2], 1e-5f)
    }

    @Test
    fun probeAndMirrorPassesPreserveHdrTargetsAcrossMainSceneHdrToSdrToggles() {
        val gl = FakeGlHarness()
        val probePass = gl.createProbePass(isEs3 = true, enableGgxPrefilter = false)
        val mirrorPass = gl.createMirrorPass(isEs3 = true)
        val probe = testProbe(isDynamic = false)
        val mirror = testMirror(localId = 77L)
        val hdrPolicy = resolveGlesOffscreenReflectionCaptureColorSpace(sceneLinearOutput = true)
        val sdrPolicy = resolveGlesOffscreenReflectionCaptureColorSpace(sceneLinearOutput = false)

        var readyTex = 0
        repeat(6) {
            readyTex = probePass.stepAndRender(
                probeLocalId = 42L,
                probeCenter = Vec3(0f, 0f, 2f),
                probe = probe,
                structuralVersion = 1L,
                cameraNear = 0.25f,
                cameraFar = 256f,
                moderateLoad = false,
                allowCapture = true,
                allowDynamicRecapture = true,
                wantHdrColorTarget = hdrPolicy.wantHdrColorTarget,
                restoreFbo = 0,
                restoreViewportX = 0,
                restoreViewportY = 0,
                restoreWidth = 1080,
                restoreHeight = 1920,
            ) { _, _, _ -> }
        }
        assertTrue(readyTex != 0)
        assertTrue(probePass.isHdrColorTargetActive)

        val texturesDeletedBeforeToggle = gl.deletedTextures.size
        val cachedAfterSdrToggle = probePass.stepAndRender(
            probeLocalId = 42L,
            probeCenter = Vec3(0f, 0f, 2f),
            probe = probe,
            structuralVersion = 1L,
            cameraNear = 0.25f,
            cameraFar = 256f,
            moderateLoad = false,
            allowCapture = true,
            allowDynamicRecapture = false,
            wantHdrColorTarget = sdrPolicy.wantHdrColorTarget,
            restoreFbo = 0,
            restoreViewportX = 0,
            restoreViewportY = 0,
            restoreWidth = 1080,
            restoreHeight = 1920,
        ) { _, _, _ -> }
        assertEquals("Probe cubemap cache must not invalidate on HDR -> SDR toggle", readyTex, cachedAfterSdrToggle)
        assertTrue(probePass.isHdrColorTargetActive)
        assertEquals(texturesDeletedBeforeToggle, gl.deletedTextures.size)

        assertTrue(
            mirrorPass.beginPass(
                viewportWidth = 1080,
                viewportHeight = 1920,
                wantHdrColorTarget = hdrPolicy.wantHdrColorTarget,
                restoreFbo = 0,
            ),
        )
        mirrorPass.endPass(
            activeMirror = mirror,
            restoreFbo = 0,
            restoreViewportX = 0,
            restoreViewportY = 0,
            restoreWidth = 1080,
            restoreHeight = 1920,
        )
        assertTrue(mirrorPass.isHdrColorTargetActive)
        val mirrorTexBeforeToggle = mirrorPass.reflectionTextureId
        assertTrue(mirrorTexBeforeToggle != 0)
        val mirrorDeletesBeforeToggle = gl.deletedTextures.size
        assertTrue(
            mirrorPass.beginPass(
                viewportWidth = 1080,
                viewportHeight = 1920,
                wantHdrColorTarget = sdrPolicy.wantHdrColorTarget,
                restoreFbo = 0,
            ),
        )
        mirrorPass.endPass(
            activeMirror = mirror,
            restoreFbo = 0,
            restoreViewportX = 0,
            restoreViewportY = 0,
            restoreWidth = 1080,
            restoreHeight = 1920,
        )
        assertEquals(
            "Mirror target must not reallocate on HDR -> SDR toggle",
            mirrorTexBeforeToggle,
            mirrorPass.reflectionTextureId,
        )
        assertTrue(mirrorPass.isHdrColorTargetActive)
        assertEquals(mirrorDeletesBeforeToggle, gl.deletedTextures.size)
    }

    // -------------------------------------------------------------------------
    // Regression tests: Off-screen reflection culling, linear capture & legacy mirrors
    // -------------------------------------------------------------------------

    private fun testSimObject(
        localId: Long,
        pos: Vec3,
        scale: Vec3 = Vec3(2f, 2f, 2f),
        isAvatar: Boolean = false,
        reflectionProbe: ReflectionProbeParams? = null,
    ): SimObject = SimObject(
        localId = localId,
        fullId = UUID(0L, localId),
        pcode = if (isAvatar) PCode.AVATAR else PCode.PRIM,
        position = pos,
        rotation = Quat.IDENTITY,
        scale = scale,
        reflectionProbe = reflectionProbe,
    )

    private fun drawItemAt(
        localId: Long,
        meshKey: String,
        pos: Vec3,
        radius: Float = 2f,
        isMirror: Boolean = false,
    ): GlesDrawItem<String> = GlesDrawItem(
        localId = localId,
        mesh = meshKey,
        modelMatrix = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            pos.x, pos.y, pos.z, 1f,
        ),
        textureGlId = 7,
        colorR = 1f,
        colorG = 1f,
        colorB = 1f,
        colorA = 1f,
        worldBoundingRadius = radius,
        isMirror = isMirror,
    )

    @Test
    fun localProbeCullingRetainsBehindCameraObjectsAndExcludesThemFromMainPass() {
        // Main camera at (128, 128, 25) looking north (+Y).
        val camPose = CameraPose(
            eye = Vec3(128f, 128f, 25f),
            center = Vec3(128f, 138f, 25f),
            up = Vec3(0f, 0f, 1f),
            fovYDegrees = 60f,
        )
        val mainCuller = FrustumCuller.fromCamera(camPose, aspect = 16f / 9f, near = 0.1f, far = 128f)
        val scene = SceneStore()
        // Front wall (in main frustum), rear wall (18m behind camera, outside main frustum & 8m guard),
        // rear avatar (16m behind camera), and distant out-of-probe wall (80m behind camera).
        val frontWall = testSimObject(101L, Vec3(128f, 145f, 25f), Vec3(4f, 1f, 4f))
        val rearWall = testSimObject(102L, Vec3(128f, 110f, 25f), Vec3(4f, 1f, 4f))
        val rearAvatar = testSimObject(103L, Vec3(128f, 112f, 25f), Vec3(1f, 1f, 2f), isAvatar = true)
        val distantRearWall = testSimObject(104L, Vec3(128f, 48f, 25f), Vec3(4f, 1f, 4f))
        scene.putForTest(frontWall)
        scene.putForTest(rearWall)
        scene.putForTest(rearAvatar)
        scene.putForTest(distantRearWall)

        val probeVolume = LocalProbeCullingVolume.fromProbe(
            probeLocalId = 900L,
            center = Vec3(128f, 128f, 25f),
            scale = Vec3(20f, 20f, 10f),
            drawDistanceMeters = 128f,
        )

        val indexed = SharedSceneCuller.collectCandidates(
            scene = scene,
            camX = camPose.eye.x,
            camY = camPose.eye.y,
            camZ = camPose.eye.z,
            drawDistanceMeters = 128f,
            culler = mainCuller,
            filter = RenderDebugFilter(),
            selfLocalId = null,
            isMouselook = false,
            waterHiddenLocalIds = emptySet(),
            isJellyDolled = { false },
            localProbeVolume = probeVolume,
        )
        val scanned = SharedSceneCuller.collectCandidates(
            all = listOf(frontWall, rearWall, rearAvatar, distantRearWall),
            scene = scene,
            camX = camPose.eye.x,
            camY = camPose.eye.y,
            camZ = camPose.eye.z,
            drawDistanceMeters = 128f,
            culler = mainCuller,
            filter = RenderDebugFilter(),
            selfLocalId = null,
            isMouselook = false,
            waterHiddenLocalIds = emptySet(),
            isJellyDolled = { false },
            localProbeVolume = probeVolume,
        )

        for (result in listOf(indexed, scanned)) {
            val byId = result.candidates.associateBy { it.obj.localId }
            assertNotNull("Front wall must be retained", byId[101L])
            assertFalse("Front wall must be visible to main pass", byId.getValue(101L).reflectionOnly)
            assertNotNull("Behind-camera wall inside probe volume must be retained", byId[102L])
            assertTrue("Behind-camera wall must be marked reflectionOnly", byId.getValue(102L).reflectionOnly)
            assertNotNull("Behind-camera avatar inside probe volume must be retained", byId[103L])
            assertTrue("Behind-camera avatar must be marked reflectionOnly", byId.getValue(103L).reflectionOnly)
            assertNull("Distant object outside probe volume must stay culled", byId[104L])
        }

        // Verify main-pass filtering excludes reflectionOnly items while probe pass keeps them and skips mirrors.
        val reflOnlyIds = indexed.candidates.filter { it.reflectionOnly }.map { it.obj.localId }.toSet()
        val allOpaque = listOf(
            drawItemAt(101L, "front_wall", frontWall.position, radius = 3f),
            drawItemAt(102L, "rear_wall", rearWall.position, radius = 3f),
            drawItemAt(105L, "mirror_prim", Vec3(128f, 134f, 25f), radius = 2f, isMirror = true),
            drawItemAt(104L, "far_wall", distantRearWall.position, radius = 3f),
        )
        val mainOut = ArrayList<GlesDrawItem<String>>()
        val mainItems = filterDrawItemsForMainPass(allOpaque, reflOnlyIds, mainOut)
        assertFalse("Main pass must not draw behind-camera reflectionOnly wall", mainItems.any { it.localId == 102L })
        assertTrue("Main pass must draw front wall", mainItems.any { it.localId == 101L })

        val probeOut = ArrayList<GlesDrawItem<String>>()
        val probeItems = GlesPlanarMirrorPass.filterOpaqueDrawItemsForLocalProbePass(
            allOpaque,
            probeOut,
            probeVolume = probeVolume,
        )
        assertTrue("Probe pass must include behind-camera wall", probeItems.any { it.localId == 102L })
        assertTrue("Probe pass must include front wall", probeItems.any { it.localId == 101L })
        assertFalse("Probe pass must exclude mirror prims", probeItems.any { it.localId == 105L })
        assertFalse("Probe pass must exclude objects outside probe volume", probeItems.any { it.localId == 104L })
    }

    @Test
    fun planarMirrorCullingRetainsBehindCameraObjectsInReflectedFrustumAndExcludesThemFromMainPass() {
        // Camera at (128, 128, 25) facing a mirror at y = 136 with normal (0, -1, 0).
        val camPose = CameraPose(
            eye = Vec3(128f, 128f, 25f),
            center = Vec3(128f, 136f, 25f),
            up = Vec3(0f, 0f, 1f),
            fovYDegrees = 60f,
        )
        val mirror = testMirror(
            localId = 500L,
            planePoint = Vec3(128f, 136f, 25f),
            planeNormal = Vec3(0f, -1f, 0f),
        )
        val mainCuller = FrustumCuller.fromCamera(camPose, aspect = 16f / 9f, near = 0.1f, far = 128f)
        val reflectedPose = PlanarMirrorMath.reflectCameraPose(camPose, mirror.planePoint, mirror.planeNormal)
        val mirrorCuller = FrustumCuller.fromCamera(reflectedPose, aspect = 16f / 9f, near = 0.1f, far = 128f)

        val scene = SceneStore()
        // Mirror prim (in main frustum), rear wall 20m behind viewer (seen in mirror!), rear avatar 15m behind viewer,
        // and side object far to the east outside both frustums.
        val mirrorObj = testSimObject(500L, mirror.planePoint, Vec3(3f, 0.1f, 3f), reflectionProbe = testProbe(isMirror = true))
        val rearWall = testSimObject(501L, Vec3(128f, 108f, 25f), Vec3(4f, 1f, 4f))
        val rearAvatar = testSimObject(502L, Vec3(128f, 113f, 25f), Vec3(1f, 1f, 2f), isAvatar = true)
        val sideProp = testSimObject(503L, Vec3(190f, 128f, 25f), Vec3(2f, 2f, 2f))
        scene.putForTest(mirrorObj)
        scene.putForTest(rearWall)
        scene.putForTest(rearAvatar)
        scene.putForTest(sideProp)

        val indexed = SharedSceneCuller.collectCandidates(
            scene = scene,
            camX = camPose.eye.x,
            camY = camPose.eye.y,
            camZ = camPose.eye.z,
            drawDistanceMeters = 128f,
            culler = mainCuller,
            filter = RenderDebugFilter(),
            selfLocalId = null,
            isMouselook = false,
            waterHiddenLocalIds = emptySet(),
            isJellyDolled = { false },
            planarMirrorCuller = mirrorCuller,
        )
        val scanned = SharedSceneCuller.collectCandidates(
            all = listOf(mirrorObj, rearWall, rearAvatar, sideProp),
            scene = scene,
            camX = camPose.eye.x,
            camY = camPose.eye.y,
            camZ = camPose.eye.z,
            drawDistanceMeters = 128f,
            culler = mainCuller,
            filter = RenderDebugFilter(),
            selfLocalId = null,
            isMouselook = false,
            waterHiddenLocalIds = emptySet(),
            isJellyDolled = { false },
            planarMirrorCuller = mirrorCuller,
        )

        for (result in listOf(indexed, scanned)) {
            val byId = result.candidates.associateBy { it.obj.localId }
            assertNotNull("Behind-camera wall visible in mirror must be retained", byId[501L])
            assertTrue("Behind-camera wall must be marked reflectionOnly", byId.getValue(501L).reflectionOnly)
            assertNotNull("Behind-camera avatar visible in mirror must be retained", byId[502L])
            assertTrue("Behind-camera avatar must be marked reflectionOnly", byId.getValue(502L).reflectionOnly)
            assertNull("Side prop outside both main and mirror frustums must stay culled", byId[503L])
        }

        val reflOnlyIds = indexed.candidates.filter { it.reflectionOnly }.map { it.obj.localId }.toSet()
        val allOpaque = listOf(
            drawItemAt(500L, "mirror", mirrorObj.position, radius = 2f, isMirror = true),
            drawItemAt(501L, "rear_wall", rearWall.position, radius = 3f),
            drawItemAt(503L, "side_prop", sideProp.position, radius = 2f),
        )
        val mainOut = ArrayList<GlesDrawItem<String>>()
        val mainItems = filterDrawItemsForMainPass(allOpaque, reflOnlyIds, mainOut)
        assertTrue("Main pass must draw mirror prim", mainItems.any { it.localId == 500L })
        assertFalse("Main pass must not draw mirror-only behind-camera wall", mainItems.any { it.localId == 501L })

        val mirrorOut = ArrayList<GlesDrawItem<String>>()
        val mirrorItems = GlesPlanarMirrorPass.filterOpaqueDrawItemsForMirrorPass(
            allOpaque,
            mirrorOut,
            frustumCuller = mirrorCuller,
        )
        assertTrue("Mirror pass must include behind-camera wall", mirrorItems.any { it.localId == 501L })
        assertFalse("Mirror pass must exclude mirror prims to avoid feedback loops", mirrorItems.any { it.localId == 500L })
        assertFalse("Mirror pass must cull items outside reflected frustum", mirrorItems.any { it.localId == 503L })
    }

    @Test
    fun backgroundPrepWorkerInvalidatesCacheWhenLocalProbeOrPlanarMirrorChanges() {
        val worker = BackgroundFramePrepWorker(threadName = "test-refl-prep")
        try {
            val camPose = CameraPose(
                eye = Vec3(128f, 128f, 25f),
                center = Vec3(128f, 138f, 25f),
                up = Vec3(0f, 0f, 1f),
                fovYDegrees = 60f,
            )
            val mainCuller = FrustumCuller.fromCamera(camPose, aspect = 16f / 9f, near = 0.1f, far = 128f)
            val scene = SceneStore()
            scene.putForTest(testSimObject(701L, Vec3(128f, 110f, 25f), Vec3(4f, 1f, 4f)))
            val probeVol = LocalProbeCullingVolume.fromProbe(
                probeLocalId = 801L,
                center = Vec3(128f, 128f, 25f),
                scale = Vec3(20f, 20f, 10f),
                drawDistanceMeters = 128f,
            )

            worker.schedule(
                scene = scene,
                camPos = camPose.eye,
                drawDistanceMeters = 128f,
                culler = mainCuller,
                filter = RenderDebugFilter(),
                selfLocalId = null,
                isMouselook = false,
                waterHiddenLocalIds = emptySet(),
                isJellyDolledSnapshot = emptySet(),
                localProbeVolume = probeVol,
                planarMirrorLocalId = 802L,
            )
            assertTrue(worker.awaitIdleForTest(5_000L))

            // Different localProbeLocalId must miss the cache.
            assertNull(
                worker.consumeIfFresh(
                    sceneVersion = scene.structuralVersion,
                    camPos = camPose.eye,
                    drawDistanceMeters = 128f,
                    isMouselook = false,
                    filter = RenderDebugFilter(),
                    selfLocalId = null,
                    localProbeLocalId = 999L,
                    planarMirrorLocalId = 802L,
                ),
            )
            // Matching probe ID (and mirror null because planarMirrorCuller was null) must hit and return the behind-camera object.
            val fresh = worker.consumeIfFresh(
                sceneVersion = scene.structuralVersion,
                camPos = camPose.eye,
                drawDistanceMeters = 128f,
                isMouselook = false,
                filter = RenderDebugFilter(),
                selfLocalId = null,
                localProbeLocalId = 801L,
                planarMirrorLocalId = null,
            )
            assertNotNull("Expected fresh background culling snapshot for matching probe", fresh)
            assertTrue(
                "Background snapshot must retain behind-camera probe object",
                fresh!!.candidates.any { it.obj.localId == 701L && it.reflectionOnly },
            )
        } finally {
            worker.shutdown()
        }
    }

    @Test
    fun reflectionCaptureAlwaysUsesLinearOutputEvenUnderRgba8DirectToneMapFallback() {
        val rgba8FallbackMode = GlesReflectionCaptureColorPolicy.resolveCaptureOutputMode(mainSceneDirectToneMap = true)
        assertTrue(rgba8FallbackMode.wantHdrColorTarget)
        assertEquals(0f, rgba8FallbackMode.toneMapEnabled, 0f)
        assertFalse(rgba8FallbackMode.directToneMap)
        assertTrue(rgba8FallbackMode.linearOutput)

        val hdrMainMode = GlesReflectionCaptureColorPolicy.resolveCaptureOutputMode(mainSceneDirectToneMap = false)
        assertTrue(hdrMainMode.wantHdrColorTarget)
        assertEquals(0f, hdrMainMode.toneMapEnabled, 0f)
        assertFalse(hdrMainMode.directToneMap)
        assertTrue(hdrMainMode.linearOutput)
    }

    @Test
    fun hdrAndSdrMainPassToggleDoesNotForceLocalProbeOrPlanarMirrorTargetReallocation() {
        val gl = FakeGlHarness()
        val probePass = gl.createProbePass(isEs3 = true, enableGgxPrefilter = false)
        val mirrorPass = gl.createMirrorPass(isEs3 = true, gpuMipmapsSupported = true)
        val probe = testProbe()
        val center = Vec3(128f, 128f, 25f)
        val mirror = testMirror()

        // Frame 1: HDR main pass (directToneMap = false)
        val hdrPolicy = GlesReflectionCaptureColorPolicy.resolveCaptureOutputMode(mainSceneDirectToneMap = false)
        val _ = probePass.stepAndRender(
            probeLocalId = 901L,
            probeCenter = center,
            probe = probe,
            structuralVersion = 1L,
            cameraNear = 0.1f,
            cameraFar = 256f,
            moderateLoad = false,
            allowCapture = true,
            allowDynamicRecapture = false,
            wantHdrColorTarget = hdrPolicy.wantHdrColorTarget,
            restoreFbo = 7,
            restoreViewportX = 0,
            restoreViewportY = 0,
            restoreWidth = 1080,
            restoreHeight = 2400,
        ) { _, _, _ -> }
        assertTrue(
            mirrorPass.beginPass(
                viewportWidth = 1080,
                viewportHeight = 2400,
                wantHdrColorTarget = hdrPolicy.wantHdrColorTarget,
                restoreFbo = 7,
            ),
        )
        mirrorPass.endPass(
            activeMirror = mirror,
            restoreFbo = 7,
            restoreViewportX = 0,
            restoreViewportY = 0,
            restoreWidth = 1080,
            restoreHeight = 2400,
        )
        assertTrue("Local probe must use HDR target", probePass.isHdrColorTargetActive)
        assertTrue("Planar mirror must use HDR target", mirrorPass.isHdrColorTargetActive)
        assertTrue(
            "Both reflection targets must allocate GL_R11F_G11F_B10F",
            gl.texInternalFormats.isNotEmpty() &&
                gl.texInternalFormats.values.all { it == GLES30.GL_R11F_G11F_B10F },
        )
        val deletedFbosBeforeToggle = gl.deletedFbos.size
        val deletedTexturesBeforeToggle = gl.deletedTextures.size
        val deletedRenderbuffersBeforeToggle = gl.deletedRenderbuffers.size

        // Frame 2: Toggle to SDR main pass (directToneMap = true) -> policy keeps wantHdrColorTarget = true
        val sdrPolicy = GlesReflectionCaptureColorPolicy.resolveCaptureOutputMode(mainSceneDirectToneMap = true)
        val _ = probePass.stepAndRender(
            probeLocalId = 901L,
            probeCenter = center,
            probe = probe,
            structuralVersion = 1L,
            cameraNear = 0.1f,
            cameraFar = 256f,
            moderateLoad = false,
            allowCapture = true,
            allowDynamicRecapture = false,
            wantHdrColorTarget = sdrPolicy.wantHdrColorTarget,
            restoreFbo = 0,
            restoreViewportX = 0,
            restoreViewportY = 0,
            restoreWidth = 1080,
            restoreHeight = 2400,
        ) { _, _, _ -> }
        assertTrue(
            mirrorPass.beginPass(
                viewportWidth = 1080,
                viewportHeight = 2400,
                wantHdrColorTarget = sdrPolicy.wantHdrColorTarget,
                restoreFbo = 0,
            ),
        )
        mirrorPass.endPass(
            activeMirror = mirror,
            restoreFbo = 0,
            restoreViewportX = 0,
            restoreViewportY = 0,
            restoreWidth = 1080,
            restoreHeight = 2400,
        )

        assertEquals("HDR->SDR toggle must not reallocate FBOs", deletedFbosBeforeToggle, gl.deletedFbos.size)
        assertEquals("HDR->SDR toggle must not reallocate textures", deletedTexturesBeforeToggle, gl.deletedTextures.size)
        assertEquals(
            "HDR->SDR toggle must not reallocate renderbuffers",
            deletedRenderbuffersBeforeToggle,
            gl.deletedRenderbuffers.size,
        )
        assertTrue("Local probe must keep HDR target after SDR toggle", probePass.isHdrColorTargetActive)
        assertTrue("Planar mirror must keep HDR target after SDR toggle", mirrorPass.isHdrColorTargetActive)
    }

    @Test
    fun es3LitShadersCompositePlanarMirrorInLegacyNonPbrBranchBeforeFullbrightAndGlow() {
        for (id in listOf(GlesShaderProgramId.PRIM_LIT, GlesShaderProgramId.RIGGED_MESH)) {
            val frag = GlesShaderCatalog.shaderPair(id, useEs3 = true).fragmentSource
            val pbrBranchIdx = frag.indexOf("if (uPbrParams.z > 0.5)")
            assertTrue("ES 3.0 $id must contain PBR branch", pbrBranchIdx >= 0)
            val legacyBranchMarker = "vec3 shaded = base.rgb * accum + evalSpotProjectorsDiffuse(vWorldPos, n, base.rgb, viewDir);"
            val legacyShadedIdx = frag.indexOf(legacyBranchMarker, startIndex = pbrBranchIdx)
            assertTrue("ES 3.0 $id must contain legacy non-PBR shaded line", legacyShadedIdx > pbrBranchIdx)
            val legacyLitIdx = frag.indexOf("lit = mix(shaded, base.rgb, clamp(uFullbright, 0.0, 1.0))", startIndex = legacyShadedIdx)
            assertTrue("ES 3.0 $id must contain legacy lit line", legacyLitIdx > legacyShadedIdx)

            val legacySection = frag.substring(legacyShadedIdx, legacyLitIdx)
            assertTrue(
                "ES 3.0 $id legacy branch must gate planar mirror sampling on uMirrorParams.x > 0.5",
                legacySection.contains("if (uMirrorParams.x > 0.5)"),
            )
            assertTrue(
                "ES 3.0 $id legacy branch must sample uMirrorMap",
                legacySection.contains("textureLod(uMirrorMap, mirrorUv, 0.0).rgb"),
            )
            assertTrue(
                "ES 3.0 $id legacy branch must blend mirror radiance into shaded before fullbright/emissive/glow",
                legacySection.contains("shaded = mix(shaded, mirrorRefl * base.rgb * mirrorStrength, mirrorBlend);"),
            )
            assertTrue(
                "ES 3.0 $id must clamp linear output non-negatively before tone mapping",
                frag.contains("outCol = max(outCol, vec3(0.0));"),
            )
        }
    }

    private fun meshDrawItemAt(
        localId: Long,
        pos: Vec3,
        radius: Float = 2f,
        isMirror: Boolean = false,
        isRigged: Boolean = false,
        alpha: Float = 1f,
    ): GlesDrawItem<GlesMeshBuffer> = GlesDrawItem(
        localId = localId,
        mesh = GlesMeshBuffer(
            vbo = localId.toInt(),
            ibo = localId.toInt(),
            indexCount = 36,
            indexType = GLES20.GL_UNSIGNED_SHORT,
            vertexCount = 24,
            faceIndex = 0,
            isRigged = isRigged,
            boundsCenter = Vec3.ZERO,
            boundsHalfExtents = Vec3(radius, radius, radius),
        ),
        modelMatrix = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            pos.x, pos.y, pos.z, 1f,
        ),
        textureGlId = 7,
        colorR = 1f,
        colorG = 1f,
        colorB = 1f,
        colorA = alpha,
        worldBoundingRadius = radius,
        isRigged = isRigged,
        isMirror = isMirror,
    )

    @Test
    fun sharedSceneCullerTagsPerPassVisibilityFlagsAndMergesOverlappingSecondaryQueries() {
        // Camera at (128, 128, 25) looking north (+Y) toward a mirror at y = 136 (normal -Y).
        val camPose = CameraPose(
            eye = Vec3(128f, 128f, 25f),
            center = Vec3(128f, 138f, 25f),
            up = Vec3(0f, 0f, 1f),
            fovYDegrees = 60f,
        )
        val mainCuller = FrustumCuller.fromCamera(camPose, aspect = 16f / 9f, near = 0.1f, far = 128f)
        val reflectedPose = PlanarMirrorMath.reflectCameraPose(
            cameraPose = camPose,
            planePoint = Vec3(128f, 136f, 25f),
            planeNormal = Vec3(0f, -1f, 0f),
        )
        val mirrorCuller = FrustumCuller.fromCamera(reflectedPose, aspect = 16f / 9f, near = 0.1f, far = 128f)
        val probeVolume = LocalProbeCullingVolume.fromProbe(
            probeLocalId = 950L,
            center = Vec3(128f, 128f, 25f),
            scale = Vec3(20f, 20f, 10f),
            drawDistanceMeters = 128f,
        )

        val scene = SceneStore()
        // Main-camera object in front.
        val frontWall = testSimObject(1001L, Vec3(128f, 146f, 25f), Vec3(4f, 1f, 4f))
        // Behind camera beyond 8m guard AND inside both probe volume (32m radius) and mirror frustum.
        val sharedRearWall = testSimObject(1002L, Vec3(128f, 110f, 25f), Vec3(4f, 1f, 4f))
        // Behind camera beyond probe radius (45m behind), still inside reflected mirror frustum.
        val mirrorOnlyFarWall = testSimObject(1003L, Vec3(128f, 83f, 25f), Vec3(4f, 1f, 4f))
        // Off to the east (26m east, 6m north of camera): outside both main & wide 16:9 mirror frustums, inside 32m probe volume.
        val probeOnlySideWall = testSimObject(1004L, Vec3(154f, 134f, 25f), Vec3(4f, 4f, 4f))
        scene.putForTest(frontWall)
        scene.putForTest(sharedRearWall)
        scene.putForTest(mirrorOnlyFarWall)
        scene.putForTest(probeOnlySideWall)

        val indexed = SharedSceneCuller.collectCandidates(
            scene = scene,
            camX = camPose.eye.x,
            camY = camPose.eye.y,
            camZ = camPose.eye.z,
            drawDistanceMeters = 128f,
            culler = mainCuller,
            filter = RenderDebugFilter(),
            selfLocalId = null,
            isMouselook = false,
            waterHiddenLocalIds = emptySet(),
            isJellyDolled = { false },
            localProbeVolume = probeVolume,
            planarMirrorCuller = mirrorCuller,
        )
        val scanned = SharedSceneCuller.collectCandidates(
            all = listOf(frontWall, sharedRearWall, mirrorOnlyFarWall, probeOnlySideWall),
            scene = scene,
            camX = camPose.eye.x,
            camY = camPose.eye.y,
            camZ = camPose.eye.z,
            drawDistanceMeters = 128f,
            culler = mainCuller,
            filter = RenderDebugFilter(),
            selfLocalId = null,
            isMouselook = false,
            waterHiddenLocalIds = emptySet(),
            isJellyDolled = { false },
            localProbeVolume = probeVolume,
            planarMirrorCuller = mirrorCuller,
        )

        for (result in listOf(indexed, scanned)) {
            val byId = result.candidates.associateBy { it.obj.localId }
            val front = byId.getValue(1001L)
            assertFalse(front.reflectionOnly)
            assertEquals(SceneDrawCandidate.PASS_MAIN, front.visibilityMask)

            val sharedRear = byId.getValue(1002L)
            assertTrue(sharedRear.reflectionOnly)
            assertEquals(
                SceneDrawCandidate.PASS_LOCAL_PROBE or SceneDrawCandidate.PASS_PLANAR_MIRROR,
                sharedRear.visibilityMask,
            )

            val mirrorOnly = byId.getValue(1003L)
            assertTrue(mirrorOnly.reflectionOnly)
            assertEquals(SceneDrawCandidate.PASS_PLANAR_MIRROR, mirrorOnly.visibilityMask)

            val probeOnly = byId.getValue(1004L)
            assertTrue(probeOnly.reflectionOnly)
            assertEquals(SceneDrawCandidate.PASS_LOCAL_PROBE, probeOnly.visibilityMask)
        }
    }

    @Test
    fun planarReflectionCullingStateFiltersMainWaterMirrorAndProbeDrawListsIndependently() {
        val state = GlesPlanarReflectionCullingState()
        val camPose = CameraPose(
            eye = Vec3(128f, 128f, 25f),
            center = Vec3(128f, 138f, 25f),
            up = Vec3(0f, 0f, 1f),
            fovYDegrees = 60f,
        )
        val mirror = testMirror(
            localId = 2000L,
            planePoint = Vec3(128f, 136f, 25f),
            planeNormal = Vec3(0f, -1f, 0f),
        )
        state.updateFrustum(
            eligible = true,
            pose = camPose,
            fovDegrees = 60f,
            safeAspect = 16f / 9f,
            near = 0.1f,
            farDist = 128f,
            waterHeight = 20f,
        )
        state.updatePlanarMirrorFrustum(
            eligible = true,
            mirror = mirror,
            pose = camPose,
            fovDegrees = 60f,
            safeAspect = 16f / 9f,
            near = 0.1f,
            farDist = 128f,
        )
        state.updateLocalProbeVolume(
            eligible = true,
            probeLocalId = 2099L,
            probeCenter = Vec3(128f, 128f, 25f),
            probeScale = Vec3(20f, 20f, 10f),
            drawDistanceMeters = 128f,
        )

        val candidates = listOf(
            SceneDrawCandidate(
                obj = testSimObject(2000L, mirror.planePoint, reflectionProbe = testProbe(isMirror = true)),
                pos = mirror.planePoint,
                rot = Quat.IDENTITY,
                distSq = 64f,
                priorityTier = 2,
                reflectionOnly = false,
                visibilityMask = SceneDrawCandidate.PASS_MAIN,
            ),
            SceneDrawCandidate(
                obj = testSimObject(2001L, Vec3(128f, 145f, 25f)),
                pos = Vec3(128f, 145f, 25f),
                rot = Quat.IDENTITY,
                distSq = 289f,
                priorityTier = 2,
                reflectionOnly = false,
                visibilityMask = SceneDrawCandidate.PASS_MAIN,
            ),
            SceneDrawCandidate(
                obj = testSimObject(2002L, Vec3(128f, 110f, 25f)),
                pos = Vec3(128f, 110f, 25f),
                rot = Quat.IDENTITY,
                distSq = 324f,
                priorityTier = 2,
                reflectionOnly = true,
                visibilityMask = SceneDrawCandidate.PASS_PLANAR_MIRROR,
            ),
            SceneDrawCandidate(
                obj = testSimObject(2003L, Vec3(148f, 128f, 25f)),
                pos = Vec3(148f, 128f, 25f),
                rot = Quat.IDENTITY,
                distSq = 400f,
                priorityTier = 2,
                reflectionOnly = true,
                visibilityMask = SceneDrawCandidate.PASS_LOCAL_PROBE,
            ),
            SceneDrawCandidate(
                obj = testSimObject(2004L, Vec3(128f, 145f, 45f)),
                pos = Vec3(128f, 145f, 45f),
                rot = Quat.IDENTITY,
                distSq = 689f,
                priorityTier = 2,
                reflectionOnly = true,
                visibilityMask = SceneDrawCandidate.PASS_WATER_REFLECTION,
            ),
            SceneDrawCandidate(
                obj = testSimObject(2005L, Vec3(128f, 112f, 25f), isAvatar = true),
                pos = Vec3(128f, 112f, 25f),
                rot = Quat.IDENTITY,
                distSq = 256f,
                priorityTier = 1,
                reflectionOnly = true,
                visibilityMask = SceneDrawCandidate.PASS_PLANAR_MIRROR or SceneDrawCandidate.PASS_LOCAL_PROBE,
            ),
        )
        state.recordReflectionOnlyCandidates(candidates)

        val opaque = listOf(
            meshDrawItemAt(2000L, mirror.planePoint, isMirror = true),
            meshDrawItemAt(2001L, Vec3(128f, 145f, 25f)),
            meshDrawItemAt(2002L, Vec3(128f, 110f, 25f), isRigged = true),
            meshDrawItemAt(2003L, Vec3(148f, 128f, 25f), isRigged = true),
            meshDrawItemAt(2004L, Vec3(128f, 145f, 45f)),
            meshDrawItemAt(2005L, Vec3(128f, 112f, 25f), isRigged = true),
        )
        val transparent = listOf(
            meshDrawItemAt(2001L, Vec3(128f, 145f, 25f), alpha = 0.5f),
            meshDrawItemAt(2002L, Vec3(128f, 110f, 25f), alpha = 0.5f),
            meshDrawItemAt(2003L, Vec3(148f, 128f, 25f), alpha = 0.5f),
        )

        val mainOpaqueIds = state.filterMainOpaque(opaque).map { it.localId }.toSet()
        assertEquals(setOf(2000L, 2001L), mainOpaqueIds)

        val mainTransparentIds = state.filterMainTransparent(transparent).map { it.localId }.toSet()
        assertEquals(setOf(2001L), mainTransparentIds)

        // Water pass includes water-only (2004) and skips mirror-only (2002), probe-only (2003), and mirror+probe (2005) even though they are rigged.
        val waterOpaqueIds = state.filterReflectionOpaque(opaque).map { it.localId }.toSet()
        assertTrue("Water pass must include water-only candidate", 2004L in waterOpaqueIds)
        assertFalse("Water pass must exclude mirror-only candidate", 2002L in waterOpaqueIds)
        assertFalse("Water pass must exclude probe-only candidate", 2003L in waterOpaqueIds)
        assertFalse("Water pass must exclude mirror+probe-only candidate", 2005L in waterOpaqueIds)

        // Planar mirror pass excludes mirror prim (2000), probe-only (2003), and water-only (2004); includes mirror-only (2002) and mirror+probe (2005).
        val mirrorOpaqueIds = state.filterPlanarMirrorOpaque(opaque).map { it.localId }.toSet()
        assertFalse("Mirror pass must exclude mirror prim", 2000L in mirrorOpaqueIds)
        assertTrue("Mirror pass must include mirror-only candidate", 2002L in mirrorOpaqueIds)
        assertTrue("Mirror pass must include mirror+probe candidate", 2005L in mirrorOpaqueIds)
        assertFalse("Mirror pass must exclude probe-only candidate", 2003L in mirrorOpaqueIds)
        assertFalse("Mirror pass must exclude water-only candidate", 2004L in mirrorOpaqueIds)

        // Local probe pass excludes mirror prim (2000), mirror-only (2002), and water-only (2004); includes probe-only (2003), mirror+probe (2005), and front wall (2001).
        val probeOpaqueIds = state.filterLocalProbeOpaque(opaque).map { it.localId }.toSet()
        assertFalse("Probe pass must exclude mirror prim", 2000L in probeOpaqueIds)
        assertTrue("Probe pass must include main front wall inside probe volume", 2001L in probeOpaqueIds)
        assertTrue("Probe pass must include probe-only candidate", 2003L in probeOpaqueIds)
        assertTrue("Probe pass must include mirror+probe candidate", 2005L in probeOpaqueIds)
        assertFalse("Probe pass must exclude mirror-only candidate", 2002L in probeOpaqueIds)
        assertFalse("Probe pass must exclude water-only candidate", 2004L in probeOpaqueIds)
    }

    @Test
    fun selectDrawBudgetCandidatesUsesSeparateSecondaryCapWithoutDisplacingMainCandidates() {
        // 6 main-camera objects (farther away) + 5 very close behind-camera reflection-only objects.
        val mainCandidates = (1..6).map { i ->
            SceneDrawCandidate(
                obj = testSimObject(3000L + i, Vec3(128f, 138f + i * 5f, 25f)),
                pos = Vec3(128f, 138f + i * 5f, 25f),
                rot = Quat.IDENTITY,
                distSq = (10f + i * 5f) * (10f + i * 5f),
                priorityTier = 2,
                reflectionOnly = false,
                visibilityMask = SceneDrawCandidate.PASS_MAIN,
            )
        }
        val secondaryCandidates = (1..5).map { i ->
            SceneDrawCandidate(
                obj = testSimObject(4000L + i, Vec3(128f, 128f - i, 25f)),
                pos = Vec3(128f, 128f - i, 25f),
                rot = Quat.IDENTITY,
                distSq = (i * i).toFloat(),
                priorityTier = 1,
                reflectionOnly = true,
                visibilityMask = SceneDrawCandidate.PASS_PLANAR_MIRROR,
            )
        }
        val combinedSorted = (mainCandidates + secondaryCandidates)
            .sortedWith(compareBy<SceneDrawCandidate> { it.priorityTier }.thenBy { it.distSq })

        val selected = SharedSceneCuller.selectDrawBudgetCandidates(
            candidates = combinedSorted,
            maxDrawnObjects = 4,
            minWorldGeometryShare = 0.25f,
            maxSecondaryReflectionObjects = 2,
        )

        val selectedMain = selected.filter { !it.reflectionOnly }
        val selectedSecondary = selected.filter { it.reflectionOnly }
        assertEquals(
            "Main-camera budget must retain all 4 nearest main candidates without eviction",
            listOf(3001L, 3002L, 3003L, 3004L),
            selectedMain.map { it.obj.localId },
        )
        assertEquals(
            "Secondary budget must separately cap reflection-only candidates to 2 nearest",
            listOf(4001L, 4002L),
            selectedSecondary.map { it.obj.localId },
        )
    }

    @Test
    fun localProbeCapturePassWillCaptureFaceMatchesSchedulerWithoutMutatingState() {
        val es2Harness = FakeGlHarness()
        val es2Pass = es2Harness.createProbePass(isEs3 = false)
        val staticProbe = testProbe(isMirror = false, isDynamic = false)
        val mirrorProbe = testProbe(isMirror = true, isDynamic = false)

        assertFalse(
            "ES 2.0 pass must never report willCaptureFace = true",
            es2Pass.willCaptureFace(
                probeLocalId = 5001L,
                probe = staticProbe,
                structuralVersion = 1L,
                moderateLoad = false,
                allowCapture = true,
                allowDynamicRecapture = true,
            ),
        )

        val harness = FakeGlHarness()
        val prefilterCalls = mutableListOf<Int>()
        val fakePrefilter = object : GlesLocalProbeCapturePass.GlesCubemapGgxPrefilterRenderer {
            override fun ensureReady(): Boolean = true
            override fun drawFace(sourceCubemapTex: Int, faceIndex: Int, roughness: Float, sourceSize: Float) {
                prefilterCalls += faceIndex
            }
            override fun resetAfterContextLoss() = Unit
            override fun destroy() = Unit
        }
        val pass = harness.createProbePass(
            isEs3 = true,
            enableGgxPrefilter = true,
            prefilterRenderer = fakePrefilter,
        )

        assertFalse(
            "Mirror probe must never trigger local probe face capture",
            pass.willCaptureFace(
                probeLocalId = 5001L,
                probe = mirrorProbe,
                structuralVersion = 1L,
                moderateLoad = false,
                allowCapture = true,
                allowDynamicRecapture = true,
            ),
        )
        assertFalse(
            "Calling willCaptureFace must not allocate GPU targets",
            pass.hasAllocatedTargets,
        )

        // All 6 initial capture faces report willCaptureFace = true and actually invoke renderFaceScene.
        for (face in 0 until LocalProbeCaptureScheduler.FACE_COUNT) {
            assertTrue(
                "Capture face $face must report willCaptureFace = true",
                pass.willCaptureFace(
                    probeLocalId = 5001L,
                    probe = staticProbe,
                    structuralVersion = 1L,
                    moderateLoad = false,
                    allowCapture = true,
                    allowDynamicRecapture = true,
                ),
            )
            var rendered = false
            val _ = pass.stepAndRender(
                probeLocalId = 5001L,
                probeCenter = Vec3(128f, 128f, 25f),
                probe = staticProbe,
                structuralVersion = 1L,
                cameraNear = 0.1f,
                cameraFar = 128f,
                moderateLoad = false,
                allowCapture = true,
                allowDynamicRecapture = true,
                wantHdrColorTarget = true,
                restoreFbo = 0,
                restoreViewportX = 0,
                restoreViewportY = 0,
                restoreWidth = 1080,
                restoreHeight = 1920,
            ) { _, _, _ -> rendered = true }
            assertTrue("Face $face must render scene when willCaptureFace was true", rendered)
        }

        // Prefilter mips (7 mips) report willCaptureFace = false and do NOT invoke renderFaceScene.
        for (mip in 0 until pass.cubemapLevels) {
            assertFalse(
                "Prefilter mip $mip must report willCaptureFace = false",
                pass.willCaptureFace(
                    probeLocalId = 5001L,
                    probe = staticProbe,
                    structuralVersion = 1L,
                    moderateLoad = false,
                    allowCapture = true,
                    allowDynamicRecapture = true,
                ),
            )
            var rendered = false
            val _ = pass.stepAndRender(
                probeLocalId = 5001L,
                probeCenter = Vec3(128f, 128f, 25f),
                probe = staticProbe,
                structuralVersion = 1L,
                cameraNear = 0.1f,
                cameraFar = 128f,
                moderateLoad = false,
                allowCapture = true,
                allowDynamicRecapture = true,
                wantHdrColorTarget = true,
                restoreFbo = 0,
                restoreViewportX = 0,
                restoreViewportY = 0,
                restoreWidth = 1080,
                restoreHeight = 1920,
            ) { _, _, _ -> rendered = true }
            assertFalse("Prefilter mip $mip must not render 3D scene", rendered)
        }

        // Cached static probe is now idle -> willCaptureFace = false; structural version bump -> true.
        assertEquals(1, pass.cachedProbeCount)
        assertFalse(
            "Cached static probe with matching structuralVersion must report willCaptureFace = false",
            pass.willCaptureFace(
                probeLocalId = 5001L,
                probe = staticProbe,
                structuralVersion = 1L,
                moderateLoad = false,
                allowCapture = true,
                allowDynamicRecapture = true,
            ),
        )
        assertTrue(
            "Cached static probe with bumped structuralVersion must report willCaptureFace = true",
            pass.willCaptureFace(
                probeLocalId = 5001L,
                probe = staticProbe,
                structuralVersion = 2L,
                moderateLoad = false,
                allowCapture = true,
                allowDynamicRecapture = true,
            ),
        )
    }

    @Test
    fun planarMirrorReleasesAllocatedTargetsWhenBalancedBudgetDisablesMirrors() {
        val gl = FakeGlHarness()
        val mirrorPass = gl.createMirrorPass(isEs3 = true)
        assertTrue(
            "Expected planar mirror pass to allocate FBO targets",
            mirrorPass.beginPass(viewportWidth = 1080, viewportHeight = 1920, wantHdrColorTarget = true, restoreFbo = 0),
        )
        assertTrue(mirrorPass.hasAllocatedTargets)
        assertTrue("Expected non-zero mirror target bytes", mirrorPass.allocatedTargetBytes > 0L)

        val governor = AdaptiveFrameGovernor(deviceTier = DeviceTier.STANDARD)
        var budget = governor.currentSnapshot
        repeat(60) {
            if (budget.tier == AdaptiveFrameGovernor.BudgetTier.BALANCED) return@repeat
            budget = governor.recordFrameTimeNanos(
                frameDurationNanos = 30_000_000L,
                targetFps = 60f,
                batterySaverEnabled = false,
            )
        }
        assertEquals(AdaptiveFrameGovernor.BudgetTier.BALANCED, budget.tier)
        assertTrue("BALANCED tier keeps optional post FX enabled", budget.allowOptionalPostFx)
        assertFalse("BALANCED tier disables planar mirrors", budget.allowPlanarMirrors)

        val canRunMirror = GlesPlanarMirrorPass.shouldRenderPlanarMirror(
            isEs3 = true,
            fboBroken = false,
            optionalPostAllowed = budget.allowOptionalPostFx,
            pictureInPictureMode = false,
            stereoPreviewEnabled = false,
            cubemapOverrideActive = false,
            isolatedLocalId = null,
            hasReflectionProbes = true,
            deviceTier = DeviceTier.STANDARD,
            allowPlanarMirrorsBudget = budget.allowPlanarMirrors,
        )
        assertFalse(canRunMirror)

        val released = handleGlesPlanarMirrorDisabled(
            canRunMirror = canRunMirror,
            hasAllocatedTargets = mirrorPass.hasAllocatedTargets,
            releaseTargets = mirrorPass::releaseTargets,
            markSkippedThisFrame = mirrorPass::markSkippedThisFrame,
        )
        assertTrue("Expected allocated mirror targets to be released under BALANCED load", released)
        assertFalse(mirrorPass.hasAllocatedTargets)
        assertFalse(mirrorPass.isReadyThisFrame)
        assertEquals(0L, mirrorPass.allocatedTargetBytes)
        assertEquals(1, gl.deletedFbos.size)
        assertEquals(1, gl.deletedTextures.size)
        assertEquals(1, gl.deletedRenderbuffers.size)
    }

    @Test
    fun planarMirrorReleasesAllocatedTargetsWhenShadowDetailDropsToZero() {
        val gl = FakeGlHarness()
        val mirrorPass = gl.createMirrorPass(isEs3 = true)
        assertTrue(
            GlesPlanarMirrorPass.shouldRenderPlanarMirror(
                isEs3 = true,
                fboBroken = false,
                optionalPostAllowed = true,
                pictureInPictureMode = false,
                stereoPreviewEnabled = false,
                cubemapOverrideActive = false,
                isolatedLocalId = null,
                hasReflectionProbes = true,
                deviceTier = DeviceTier.STANDARD,
                allowPlanarMirrorsBudget = true,
                shadowDetail = 1,
            ),
        )
        assertTrue(
            mirrorPass.beginPass(viewportWidth = 1080, viewportHeight = 1920, wantHdrColorTarget = false, restoreFbo = 0),
        )
        assertTrue(mirrorPass.hasAllocatedTargets)
        assertTrue(mirrorPass.allocatedTargetBytes > 0L)

        val canRunMirror = GlesPlanarMirrorPass.shouldRenderPlanarMirror(
            isEs3 = true,
            fboBroken = false,
            optionalPostAllowed = true,
            pictureInPictureMode = false,
            stereoPreviewEnabled = false,
            cubemapOverrideActive = false,
            isolatedLocalId = null,
            hasReflectionProbes = true,
            deviceTier = DeviceTier.STANDARD,
            allowPlanarMirrorsBudget = true,
            shadowDetail = GraphicsPreset.LOW.shadowDetail,
        )
        assertFalse(canRunMirror)

        val released = handleGlesPlanarMirrorDisabled(
            canRunMirror = canRunMirror,
            hasAllocatedTargets = mirrorPass.hasAllocatedTargets,
            releaseTargets = mirrorPass::releaseTargets,
            markSkippedThisFrame = mirrorPass::markSkippedThisFrame,
        )
        assertTrue("Expected allocated mirror targets to be released when shadowDetail drops to 0", released)
        assertFalse(mirrorPass.hasAllocatedTargets)
        assertFalse(mirrorPass.isReadyThisFrame)
        assertEquals(0L, mirrorPass.allocatedTargetBytes)
        assertEquals(1, gl.deletedFbos.size)
        assertEquals(1, gl.deletedTextures.size)
        assertEquals(1, gl.deletedRenderbuffers.size)
    }

    @Test
    fun planarMirrorReleasesAllocatedTargetsOnProbeLessRegionTransitionAndSkipsWhenUnallocated() {
        val gl = FakeGlHarness()
        val mirrorPass = gl.createMirrorPass(isEs3 = true)
        assertTrue(
            mirrorPass.beginPass(viewportWidth = 1080, viewportHeight = 1920, wantHdrColorTarget = false, restoreFbo = 0),
        )
        assertTrue(mirrorPass.hasAllocatedTargets)

        val canRunMirror = GlesPlanarMirrorPass.shouldRenderPlanarMirror(
            isEs3 = true,
            fboBroken = false,
            optionalPostAllowed = true,
            pictureInPictureMode = false,
            stereoPreviewEnabled = false,
            cubemapOverrideActive = false,
            isolatedLocalId = null,
            hasReflectionProbes = false,
            deviceTier = DeviceTier.HIGH_END,
            allowPlanarMirrorsBudget = true,
        )
        assertFalse(canRunMirror)

        var skipCalls = 0
        val released = handleGlesPlanarMirrorDisabled(
            canRunMirror = canRunMirror,
            hasAllocatedTargets = mirrorPass.hasAllocatedTargets,
            releaseTargets = mirrorPass::releaseTargets,
            markSkippedThisFrame = {
                skipCalls++
                mirrorPass.markSkippedThisFrame()
            },
        )
        assertTrue(released)
        assertEquals(0, skipCalls)
        assertFalse(mirrorPass.hasAllocatedTargets)
        assertEquals(0L, mirrorPass.allocatedTargetBytes)

        // Calling again when already unallocated must mark skipped without issuing extra GL deletes.
        val releasedAgain = handleGlesPlanarMirrorDisabled(
            canRunMirror = false,
            hasAllocatedTargets = mirrorPass.hasAllocatedTargets,
            releaseTargets = mirrorPass::releaseTargets,
            markSkippedThisFrame = {
                skipCalls++
                mirrorPass.markSkippedThisFrame()
            },
        )
        assertFalse(releasedAgain)
        assertEquals(1, skipCalls)
        assertEquals(1, gl.deletedFbos.size)

        // When canRunMirror is true, the disabled helper must be a no-op.
        val noOpWhenEnabled = handleGlesPlanarMirrorDisabled(
            canRunMirror = true,
            hasAllocatedTargets = true,
            releaseTargets = { error("releaseTargets must not run when canRunMirror is true") },
            markSkippedThisFrame = { error("markSkippedThisFrame must not run when canRunMirror is true") },
        )
        assertFalse(noOpWhenEnabled)
    }

    @Test
    fun constrainedTierDowngradeReleasesAllOffscreenFboTargetsAndRefreshesStats() {
        val gl = FakeGlHarness()
        val mirrorPass = gl.createMirrorPass(isEs3 = true)
        val probePass = gl.createProbePass(isEs3 = true)
        assertTrue(
            mirrorPass.beginPass(viewportWidth = 1080, viewportHeight = 1920, wantHdrColorTarget = true, restoreFbo = 0),
        )
        val probeParams = testProbe()
        val _ = probePass.stepAndRender(
            probeLocalId = 42L,
            probeCenter = Vec3(128f, 128f, 25f),
            probe = probeParams,
            structuralVersion = 1L,
            cameraNear = 0.1f,
            cameraFar = 128f,
            moderateLoad = false,
            allowCapture = true,
            allowDynamicRecapture = true,
            wantHdrColorTarget = true,
            restoreFbo = 0,
            restoreViewportX = 0,
            restoreViewportY = 0,
            restoreWidth = 1080,
            restoreHeight = 1920,
        ) { _, _, _ -> }
        assertTrue(mirrorPass.hasAllocatedTargets)
        assertTrue(probePass.hasAllocatedTargets)

        val events = mutableListOf<String>()
        val released = runGlesConstrainedTierOffscreenRelease(
            nextTier = DeviceTier.CONSTRAINED,
            glInitialized = true,
            hasAllocatedTargets = mirrorPass.hasAllocatedTargets || probePass.hasAllocatedTargets,
            makeCurrentStatus = {
                events += "makeCurrent"
                GlesEglStatus.OK
            },
            releaseOffscreenTargets = {
                events += "releasePostBloom"
                events += "releaseWaterReflection"
                probePass.releaseTargets()
                events += "releaseLocalProbe"
                mirrorPass.releaseTargets()
                events += "releasePlanarMirror"
            },
            resetLocalProbeBinding = { events += "resetLocalProbeBinding" },
            refreshGpuMemoryStats = { events += "refreshGpuMemoryStats" },
            onContextLost = { events += "onContextLost" },
        )

        assertTrue(released)
        assertFalse(mirrorPass.hasAllocatedTargets)
        assertFalse(probePass.hasAllocatedTargets)
        assertEquals(0L, mirrorPass.allocatedTargetBytes)
        assertEquals(0L, probePass.allocatedTargetBytes)
        assertEquals(
            listOf(
                "resetLocalProbeBinding",
                "makeCurrent",
                "releasePostBloom",
                "releaseWaterReflection",
                "releaseLocalProbe",
                "releasePlanarMirror",
                "refreshGpuMemoryStats",
            ),
            events,
        )
    }

    @Test
    fun constrainedTierDowngradeIsSafeNoOpWhenUnallocatedNoContextOrNonConstrained() {
        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            val events = mutableListOf<String>()
            val released = runGlesConstrainedTierOffscreenRelease(
                nextTier = tier,
                glInitialized = true,
                hasAllocatedTargets = true,
                makeCurrentStatus = {
                    events += "makeCurrent"
                    GlesEglStatus.OK
                },
                releaseOffscreenTargets = { events += "release" },
                resetLocalProbeBinding = { events += "resetProbe" },
                refreshGpuMemoryStats = { events += "refreshStats" },
                onContextLost = { events += "contextLost" },
            )
            assertFalse("Non-CONSTRAINED tier $tier must not tear down offscreen FBOs", released)
            assertTrue("Non-CONSTRAINED tier $tier must emit no events", events.isEmpty())
        }

        val unallocatedEvents = mutableListOf<String>()
        assertFalse(
            runGlesConstrainedTierOffscreenRelease(
                nextTier = DeviceTier.CONSTRAINED,
                glInitialized = true,
                hasAllocatedTargets = false,
                makeCurrentStatus = {
                    unallocatedEvents += "makeCurrent"
                    GlesEglStatus.OK
                },
                releaseOffscreenTargets = { unallocatedEvents += "release" },
                resetLocalProbeBinding = { unallocatedEvents += "resetProbe" },
                refreshGpuMemoryStats = { unallocatedEvents += "refreshStats" },
                onContextLost = { unallocatedEvents += "contextLost" },
            ),
        )
        assertEquals(listOf("resetProbe"), unallocatedEvents)

        val uninitEvents = mutableListOf<String>()
        assertFalse(
            runGlesConstrainedTierOffscreenRelease(
                nextTier = DeviceTier.CONSTRAINED,
                glInitialized = false,
                hasAllocatedTargets = true,
                makeCurrentStatus = {
                    uninitEvents += "makeCurrent"
                    GlesEglStatus.OK
                },
                releaseOffscreenTargets = { uninitEvents += "release" },
                resetLocalProbeBinding = { uninitEvents += "resetProbe" },
                refreshGpuMemoryStats = { uninitEvents += "refreshStats" },
                onContextLost = { uninitEvents += "contextLost" },
            ),
        )
        assertEquals(listOf("resetProbe"), uninitEvents)

        for (status in listOf(GlesEglStatus.NOT_READY, GlesEglStatus.SURFACE_ERROR)) {
            val noCtxEvents = mutableListOf<String>()
            assertFalse(
                runGlesConstrainedTierOffscreenRelease(
                    nextTier = DeviceTier.CONSTRAINED,
                    glInitialized = true,
                    hasAllocatedTargets = true,
                    makeCurrentStatus = {
                        noCtxEvents += "makeCurrent:$status"
                        status
                    },
                    releaseOffscreenTargets = { noCtxEvents += "release" },
                    resetLocalProbeBinding = { noCtxEvents += "resetProbe" },
                    refreshGpuMemoryStats = { noCtxEvents += "refreshStats" },
                    onContextLost = { noCtxEvents += "contextLost" },
                ),
            )
            assertEquals(listOf("resetProbe", "makeCurrent:$status"), noCtxEvents)
        }

        val contextLostEvents = mutableListOf<String>()
        assertFalse(
            runGlesConstrainedTierOffscreenRelease(
                nextTier = DeviceTier.CONSTRAINED,
                glInitialized = true,
                hasAllocatedTargets = true,
                makeCurrentStatus = {
                    contextLostEvents += "makeCurrent"
                    GlesEglStatus.CONTEXT_LOST
                },
                releaseOffscreenTargets = { contextLostEvents += "release" },
                resetLocalProbeBinding = { contextLostEvents += "resetProbe" },
                refreshGpuMemoryStats = { contextLostEvents += "refreshStats" },
                onContextLost = { contextLostEvents += "contextLost" },
            ),
        )
        assertEquals(listOf("resetProbe", "makeCurrent", "contextLost"), contextLostEvents)
    }

    @Test
    fun constrainedTierDowngradeReleasesShadowTargetsEvenWhenOtherOffscreenTargetsAreUnallocated() {
        var shadowFboAllocated = true
        val events = mutableListOf<String>()

        val released = runGlesConstrainedTierOffscreenRelease(
            nextTier = DeviceTier.CONSTRAINED,
            glInitialized = true,
            hasAllocatedTargets = shadowFboAllocated,
            makeCurrentStatus = {
                events += "makeCurrent"
                GlesEglStatus.OK
            },
            releaseOffscreenTargets = {
                events += "releaseShadowTargets"
                shadowFboAllocated = false
            },
            resetLocalProbeBinding = { events += "resetLocalProbeBinding" },
            refreshGpuMemoryStats = { events += "refreshGpuMemoryStats" },
            onContextLost = { events += "onContextLost" },
        )

        assertTrue("CONSTRAINED downgrade must release allocated shadow targets", released)
        assertFalse(shadowFboAllocated)
        assertEquals(
            listOf(
                "resetLocalProbeBinding",
                "makeCurrent",
                "releaseShadowTargets",
                "refreshGpuMemoryStats",
            ),
            events,
        )
    }

    // -------------------------------------------------------------------------
    // Regression tests: Planar mirror temporal reuse, invalidation, culling, batching & scratch
    // -------------------------------------------------------------------------

    @Test
    fun planarMirrorStationaryCameraReusesCachedTargetFor14FramesAndRedrawsOnFrame15() {
        val gl = FakeGlHarness()
        val pass = gl.createMirrorPass(isEs3 = true, gpuMipmapsSupported = true)
        val mirror = testMirror(localId = 777L)
        val pose = CameraPose(
            eye = Vec3(0f, 5f, 20f),
            center = Vec3(0f, 10f, 20f),
            up = Vec3(0f, 0f, 1f),
        )
        val vw = 1920
        val vh = 1080
        val structuralVersion = 10L

        fun runRedrawFrame() {
            assertTrue(pass.beginPass(vw, vh, wantHdrColorTarget = true, restoreFbo = 5))
            val _ = pass.prepareMatrices(
                mainCameraPose = pose,
                fovYDegrees = 60.0,
                aspect = vw.toDouble() / vh.toDouble(),
                mirror = mirror,
                cameraNear = 0.1f,
                cameraFar = 256f,
            )
            pass.endPass(
                activeMirror = mirror,
                restoreFbo = 5,
                restoreViewportX = 0,
                restoreViewportY = 0,
                restoreWidth = vw,
                restoreHeight = vh,
                cameraPose = pose,
                structuralVersion = structuralVersion,
            )
        }

        // Frame 0: initial redraw.
        assertTrue(
            pass.shouldRedrawForFrame(
                viewportWidth = vw,
                viewportHeight = vh,
                wantHdrColorTarget = true,
                activeMirrorLocalId = mirror.localId,
                currentPose = pose,
                structuralVersion = structuralVersion,
                moderateLoad = false,
            ),
        )
        runRedrawFrame()
        val initialTex = pass.reflectionTextureId
        val initialMatrix = pass.bindingState.currentMatrix.copyOf()
        assertTrue(initialTex > 0)
        assertTrue(pass.wasRenderedThisFrame)
        assertFalse(pass.wasReusedThisFrame)
        assertTrue(pass.hasValidCachedTarget)
        assertEquals(0, pass.framesSinceRedraw)
        assertEquals(1, gl.invalidatedCalls.size)
        assertEquals(1, gl.generatedMipmapTargets.size)

        // Frames 1..14 (14 consecutive stationary frames): reuse cached target with zero GL redraws.
        val expectedReuseFrames = FilamentRenderPolicy.PLANAR_MIRROR_MAX_STALE_FRAMES - 1
        assertEquals(14, expectedReuseFrames)
        for (reuseIndex in 1..expectedReuseFrames) {
            assertFalse(
                "Stationary frame $reuseIndex must reuse cached mirror target",
                pass.shouldRedrawForFrame(
                    viewportWidth = vw,
                    viewportHeight = vh,
                    wantHdrColorTarget = true,
                    activeMirrorLocalId = mirror.localId,
                    currentPose = pose,
                    structuralVersion = structuralVersion,
                    moderateLoad = false,
                ),
            )
            assertTrue(pass.reuseCachedTarget(mirror))
            assertTrue(pass.isReadyThisFrame)
            assertFalse(pass.wasRenderedThisFrame)
            assertTrue(pass.wasReusedThisFrame)
            assertEquals(initialTex, pass.reflectionTextureId)
            assertEquals(reuseIndex, pass.framesSinceRedraw)
            assertTrue(pass.bindingState.isActiveFor(mirror.localId))
            assertArrayEquals(initialMatrix, pass.bindingState.currentMatrix, 0f)
        }
        assertEquals("Zero extra depth invalidations during 14 reuse frames", 1, gl.invalidatedCalls.size)
        assertEquals("Zero extra glGenerateMipmap calls during 14 reuse frames", 1, gl.generatedMipmapTargets.size)

        // Frame 15 (PLANAR_MIRROR_MAX_STALE_FRAMES): must redraw and reset staleness counter.
        assertTrue(
            "Frame 15 must trigger a fresh mirror redraw",
            pass.shouldRedrawForFrame(
                viewportWidth = vw,
                viewportHeight = vh,
                wantHdrColorTarget = true,
                activeMirrorLocalId = mirror.localId,
                currentPose = pose,
                structuralVersion = structuralVersion,
                moderateLoad = false,
            ),
        )
        runRedrawFrame()
        assertTrue(pass.wasRenderedThisFrame)
        assertFalse(pass.wasReusedThisFrame)
        assertEquals(0, pass.framesSinceRedraw)
        assertEquals(2, gl.invalidatedCalls.size)
        assertEquals(2, gl.generatedMipmapTargets.size)
    }

    @Test
    fun planarMirrorInvalidatesCachedTargetOnSwitchStructuralChangeSnapResizeHdrReleaseContextLossAndSkip() {
        val gl = FakeGlHarness()
        val pass = gl.createMirrorPass(isEs3 = true, gpuMipmapsSupported = true)
        val mirrorA = testMirror(localId = 101L)
        val mirrorB = testMirror(localId = 202L)
        val pose = CameraPose(
            eye = Vec3(0f, 5f, 20f),
            center = Vec3(0f, 10f, 20f),
            up = Vec3(0f, 0f, 1f),
        )

        fun renderOnce(
            mirror: ResolvedPlanarMirror = mirrorA,
            vw: Int = 1920,
            vh: Int = 1080,
            hdr: Boolean = true,
            structuralVersion: Long = 1L,
        ) {
            assertTrue(pass.beginPass(vw, vh, wantHdrColorTarget = hdr, restoreFbo = 0))
            val _ = pass.prepareMatrices(pose, 60.0, vw.toDouble() / vh.toDouble(), mirror, 0.1f, 256f)
            pass.endPass(
                activeMirror = mirror,
                restoreFbo = 0,
                restoreViewportX = 0,
                restoreViewportY = 0,
                restoreWidth = vw,
                restoreHeight = vh,
                cameraPose = pose,
                structuralVersion = structuralVersion,
            )
        }

        renderOnce()
        // Baseline stationary reuse works.
        assertFalse(pass.shouldRedrawForFrame(1920, 1080, true, mirrorA.localId, pose, 1L, moderateLoad = false))

        // 1. Mirror switch forces immediate redraw.
        assertTrue(pass.shouldRedrawForFrame(1920, 1080, true, mirrorB.localId, pose, 1L, moderateLoad = false))

        // 2. structuralVersion change forces immediate redraw.
        assertTrue(pass.shouldRedrawForFrame(1920, 1080, true, mirrorA.localId, pose, 2L, moderateLoad = false))

        // 3. Large camera snap forces immediate redraw even under moderate load.
        val snappedPose = pose.copy(eye = Vec3(3f, 5f, 20f))
        assertTrue(pass.shouldRedrawForFrame(1920, 1080, true, mirrorA.localId, snappedPose, 1L, moderateLoad = true))

        // 4. Viewport resize (including capped-at-512 resize) invalidates cached target.
        assertFalse(pass.hasValidTargetFor(1280, 720, wantHdrColorTarget = true))
        assertTrue(pass.shouldRedrawForFrame(1280, 720, true, mirrorA.localId, pose, 1L, moderateLoad = false))

        // 5. HDR format toggle invalidates cached target.
        assertFalse(pass.hasValidTargetFor(1920, 1080, wantHdrColorTarget = false))
        assertTrue(pass.shouldRedrawForFrame(1920, 1080, false, mirrorA.localId, pose, 1L, moderateLoad = false))

        // 6. No visible mirror (markSkippedThisFrame) invalidates cached readiness while preserving GPU handles.
        pass.markSkippedThisFrame()
        assertFalse(pass.hasValidCachedTarget)
        assertEquals(0, pass.reflectionTextureId)
        assertTrue(pass.hasAllocatedTargets)
        assertTrue(pass.shouldRedrawForFrame(1920, 1080, true, mirrorA.localId, pose, 1L, moderateLoad = false))

        // 7. releaseTargets frees GPU handles and invalidates cached readiness.
        renderOnce()
        assertFalse(pass.shouldRedrawForFrame(1920, 1080, true, mirrorA.localId, pose, 1L, moderateLoad = false))
        pass.releaseTargets()
        assertFalse(pass.hasValidCachedTarget)
        assertFalse(pass.hasAllocatedTargets)
        assertTrue(pass.shouldRedrawForFrame(1920, 1080, true, mirrorA.localId, pose, 1L, moderateLoad = false))

        // 8. resetAfterContextLoss invalidates cached readiness without issuing glDelete*.
        renderOnce()
        val deletesBefore = gl.deletedFbos.size + gl.deletedTextures.size + gl.deletedRenderbuffers.size
        pass.resetAfterContextLoss()
        val deletesAfter = gl.deletedFbos.size + gl.deletedTextures.size + gl.deletedRenderbuffers.size
        assertEquals(deletesBefore, deletesAfter)
        assertFalse(pass.hasValidCachedTarget)
        assertFalse(pass.hasAllocatedTargets)
        assertTrue(pass.shouldRedrawForFrame(1920, 1080, true, mirrorA.localId, pose, 1L, moderateLoad = false))
    }

    @Test
    fun planarMirrorMovingCameraRedrawsEveryFrameUnderFullBudgetAndEverySecondFrameUnderModerateLoad() {
        val mirror = testMirror(localId = 333L)
        val basePose = CameraPose(
            eye = Vec3(0f, 5f, 20f),
            center = Vec3(0f, 10f, 20f),
            up = Vec3(0f, 0f, 1f),
        )

        fun simulateMovingFrames(moderateLoad: Boolean, frameCount: Int): Int {
            val gl = FakeGlHarness()
            val pass = gl.createMirrorPass(isEs3 = true, gpuMipmapsSupported = true)
            var redraws = 0
            for (frame in 0 until frameCount) {
                // Move 0.2m per frame (> 0.04m epsilon, < 1.5m snap threshold).
                val pose = basePose.copy(eye = Vec3(frame * 0.2f, 5f, 20f))
                val shouldRedraw = pass.shouldRedrawForFrame(
                    viewportWidth = 1280,
                    viewportHeight = 720,
                    wantHdrColorTarget = true,
                    activeMirrorLocalId = mirror.localId,
                    currentPose = pose,
                    structuralVersion = 1L,
                    moderateLoad = moderateLoad,
                )
                if (shouldRedraw) {
                    assertTrue(pass.beginPass(1280, 720, wantHdrColorTarget = true, restoreFbo = 0))
                    val _ = pass.prepareMatrices(pose, 60.0, 1280.0 / 720.0, mirror, 0.1f, 256f)
                    pass.endPass(
                        activeMirror = mirror,
                        restoreFbo = 0,
                        restoreViewportX = 0,
                        restoreViewportY = 0,
                        restoreWidth = 1280,
                        restoreHeight = 720,
                        cameraPose = pose,
                        structuralVersion = 1L,
                    )
                    redraws++
                } else {
                    assertTrue(pass.reuseCachedTarget(mirror))
                }
            }
            return redraws
        }

        assertEquals("FULL budget moving camera redraws every frame", 6, simulateMovingFrames(moderateLoad = false, frameCount = 6))
        assertEquals("Moderate load moving camera redraws every 2nd frame", 3, simulateMovingFrames(moderateLoad = true, frameCount = 6))
    }

    @Test
    fun planarMirrorTerrainFrustumCullingReduces64ChunkGridDrawCount() {
        // Camera at (128, 128, 25) facing north (+Y) toward mirror at y=136; reflected camera looks south (-Y).
        val camPose = CameraPose(
            eye = Vec3(128f, 128f, 25f),
            center = Vec3(128f, 136f, 25f),
            up = Vec3(0f, 0f, 1f),
            fovYDegrees = 60f,
        )
        val mirror = testMirror(
            localId = 444L,
            planePoint = Vec3(128f, 136f, 25f),
            planeNormal = Vec3(0f, -1f, 0f),
        )
        val reflectedPose = PlanarMirrorMath.reflectCameraPose(camPose, mirror.planePoint, mirror.planeNormal)
        val mirrorCuller = FrustumCuller.fromCamera(reflectedPose, aspect = 16f / 9f, near = 0.1f, far = 256f)

        var visibleWithoutCuller = 0
        var visibleWithCuller = 0
        // 8x8 terrain grid covering 256m x 256m (32m x 32m chunks).
        val halfExtents = Vec3(16f, 16f, 4f)
        for (cy in 0 until 8) {
            for (cx in 0 until 8) {
                val center = Vec3(cx * 32f + 16f, cy * 32f + 16f, 20f)
                if (isGlesTerrainChunkVisible(
                        boundsCenter = center,
                        boundsHalfExtents = halfExtents,
                        cameraX = reflectedPose.eye.x,
                        cameraY = reflectedPose.eye.y,
                        cameraZ = reflectedPose.eye.z,
                        frustumCuller = null,
                        maxDrawDistance = 256f,
                    )
                ) {
                    visibleWithoutCuller++
                }
                if (isGlesTerrainChunkVisible(
                        boundsCenter = center,
                        boundsHalfExtents = halfExtents,
                        cameraX = reflectedPose.eye.x,
                        cameraY = reflectedPose.eye.y,
                        cameraZ = reflectedPose.eye.z,
                        frustumCuller = mirrorCuller,
                        maxDrawDistance = 256f,
                    )
                ) {
                    visibleWithCuller++
                }
            }
        }

        assertEquals("Baseline without frustum culler draws all 64 chunks within 256m", 64, visibleWithoutCuller)
        assertTrue(
            "Reflected mirror frustum culler must keep visible terrain chunks (>0) while culling off-frustum chunks (<40), got $visibleWithCuller",
            visibleWithCuller in 1..39,
        )
    }

    @Test
    fun planarMirrorOpaqueBatchingUsesScratchToBatchEligibleReflectedPrimsAndExcludesMirrors() {
        val opaque = listOf(
            drawItemAt(1L, "crate", Vec3(128f, 110f, 25f), radius = 2f, isMirror = false),
            drawItemAt(2L, "crate", Vec3(130f, 110f, 25f), radius = 2f, isMirror = false),
            drawItemAt(3L, "crate", Vec3(132f, 110f, 25f), radius = 2f, isMirror = false),
            drawItemAt(4L, "mirror_prim", Vec3(128f, 136f, 25f), radius = 2f, isMirror = true),
            drawItemAt(5L, "pillar", Vec3(126f, 112f, 25f), radius = 2f, isMirror = false),
            drawItemAt(6L, "pillar", Vec3(124f, 112f, 25f), radius = 2f, isMirror = false),
        )
        val filtered = ArrayList<GlesDrawItem<String>>()
        val mirrorOpaque = GlesPlanarMirrorPass.filterOpaqueDrawItemsForMirrorPass(opaque, filtered)
        assertEquals(5, mirrorOpaque.size)
        assertFalse(mirrorOpaque.any { it.isMirror })

        val scratch = GlesOpaqueBatchScratch<String>()
        val batches = GlesDrawListPlanner.planOpaqueInstanceBatchesInto(mirrorOpaque, scratch)
        val referenceBatches = GlesDrawListPlanner.planOpaqueInstanceBatches(mirrorOpaque)

        assertEquals("5 eligible prims across 2 meshes must collapse into 2 instanced batches", 2, batches.size)
        assertTrue(batches.all { it.isInstanced })
        assertEquals(referenceBatches.map { it.items.map { item -> item.localId } }, batches.map { it.items.map { item -> item.localId } })

        // Reusing scratch on a subsequent frame resets cleanly without retaining stale items.
        val secondPassBatches = GlesDrawListPlanner.planOpaqueInstanceBatchesInto(mirrorOpaque.take(2), scratch)
        assertEquals(1, secondPassBatches.size)
        assertEquals(listOf(1L, 2L), secondPassBatches[0].items.map { it.localId })
    }

    @Test
    fun resolveOpaqueInstanceBatchesForPassSharesScratchAcrossLocalProbePlanarMirrorAndMainPasses() {
        val probeVolume = LocalProbeCullingVolume(
            probeLocalId = 99L,
            center = Vec3(128f, 128f, 25f),
            radiusMeters = 20f,
        )
        val buckets = GlesDrawListPlanner.planDrawLists(
            listOf(
                drawItemAt(1L, "crate", Vec3(128f, 120f, 25f), radius = 2f, isMirror = false),
                drawItemAt(2L, "crate", Vec3(130f, 120f, 25f), radius = 2f, isMirror = false),
                drawItemAt(3L, "probe_wall", Vec3(124f, 128f, 25f), radius = 2f, isMirror = false),
                drawItemAt(4L, "probe_wall", Vec3(132f, 128f, 25f), radius = 2f, isMirror = false),
                drawItemAt(5L, "mirror_prim", Vec3(128f, 136f, 25f), radius = 2f, isMirror = true),
                drawItemAt(6L, "far_pillar", Vec3(220f, 220f, 25f), radius = 2f, isMirror = false),
                drawItemAt(7L, "far_pillar", Vec3(224f, 220f, 25f), radius = 2f, isMirror = false),
            ),
        )
        val probeOnlyIds = setOf(3L, 4L)
        val sharedBatchScratch = GlesOpaqueBatchScratch<String>()

        // 1. Local probe pass filters out far pillars (6, 7) and replans into sharedBatchScratch.
        val probeFilterOut = ArrayList<GlesDrawItem<String>>()
        val probeOpaque = GlesPlanarMirrorPass.filterOpaqueDrawItemsForLocalProbePass(
            opaqueItems = buckets.opaque,
            out = probeFilterOut,
            probeVolume = probeVolume,
            allReflectionOnlyLocalIds = probeOnlyIds,
            localProbeOnlyLocalIds = probeOnlyIds,
        )
        val probeBatches = GlesDrawListPlanner.resolveOpaqueInstanceBatchesForPass(
            sourceOpaque = buckets.opaque,
            sourceBatches = buckets.opaqueBatches,
            filteredOpaque = probeOpaque,
            scratch = sharedBatchScratch,
            instancingEnabled = true,
        )
        val probeInstancedIds = probeBatches.filter { it.isInstanced }.map { batch -> batch.items.map { it.localId } }.toSet()
        assertEquals(setOf(listOf(1L, 2L), listOf(3L, 4L)), probeInstancedIds)
        assertFalse(probeBatches.flatMap { it.items }.any { it.localId == 6L || it.localId == 7L })

        // 2. Planar mirror pass excludes mirror prims (5) and probe-only items (3, 4), reusing sharedBatchScratch.
        val mirrorFilterOut = ArrayList<GlesDrawItem<String>>()
        val mirrorOpaque = GlesPlanarMirrorPass.filterOpaqueDrawItemsForMirrorPass(
            opaqueItems = buckets.opaque,
            out = mirrorFilterOut,
            allReflectionOnlyLocalIds = probeOnlyIds,
            planarMirrorOnlyLocalIds = emptySet(),
        )
        val mirrorBatches = GlesDrawListPlanner.resolveOpaqueInstanceBatchesForPass(
            sourceOpaque = buckets.opaque,
            sourceBatches = buckets.opaqueBatches,
            filteredOpaque = mirrorOpaque,
            scratch = sharedBatchScratch,
            instancingEnabled = true,
        )
        assertEquals(2, mirrorBatches.size)
        assertTrue(mirrorBatches.all { it.isInstanced })
        assertEquals(
            setOf(listOf(1L, 2L), listOf(6L, 7L)),
            mirrorBatches.map { batch -> batch.items.map { it.localId } }.toSet(),
        )
        assertFalse(mirrorBatches.flatMap { it.items }.any { it.isMirror || it.localId in probeOnlyIds })

        // 3. Main opaque pass excludes probe-only items (3, 4), keeps mirror prim (5), and reuses sharedBatchScratch.
        val mainFilterOut = ArrayList<GlesDrawItem<String>>()
        val mainOpaque = filterDrawItemsForMainPass(
            items = buckets.opaque,
            reflectionOnlyLocalIds = probeOnlyIds,
            out = mainFilterOut,
        )
        val mainBatches = GlesDrawListPlanner.resolveOpaqueInstanceBatchesForPass(
            sourceOpaque = buckets.opaque,
            sourceBatches = buckets.opaqueBatches,
            filteredOpaque = mainOpaque,
            scratch = sharedBatchScratch,
            instancingEnabled = true,
        )
        assertEquals(
            setOf(listOf(1L, 2L), listOf(6L, 7L)),
            mainBatches.filter { it.isInstanced }.map { batch -> batch.items.map { it.localId } }.toSet(),
        )
        assertTrue(mainBatches.flatMap { it.items }.any { it.localId == 5L })
        assertFalse(mainBatches.flatMap { it.items }.any { it.localId in probeOnlyIds })

        // 4. Disabling instancing (ES 2.0 / unready instance UBO) skips batching for filtered offscreen passes.
        assertTrue(
            GlesDrawListPlanner.resolveOpaqueInstanceBatchesForPass(
                sourceOpaque = buckets.opaque,
                sourceBatches = buckets.opaqueBatches,
                filteredOpaque = probeOpaque,
                scratch = sharedBatchScratch,
                instancingEnabled = false,
            ).isEmpty(),
        )
    }

    @Test
    fun prepareMirrorPassMatricesReusesCallerScratchArraysAcrossCalls() {
        val mirror = testMirror(
            planePoint = Vec3(0f, 10f, 20f),
            planeNormal = Vec3(0f, -1f, 0f),
        )
        val pose = CameraPose(
            eye = Vec3(1f, 4f, 20f),
            center = Vec3(0f, 10f, 20f),
            up = Vec3(0f, 0f, 1f),
        )
        val standardScratch = DoubleArray(16)
        val obliqueScratch = DoubleArray(16)
        val skyProjScratch = FloatArray(16) { Float.NaN }
        val skyViewScratch = FloatArray(16) { Float.NaN }
        val view = FloatArray(16)
        val proj = FloatArray(16)
        val viewProj = FloatArray(16)
        val skyViewProj = FloatArray(16)
        val camPos = FloatArray(3)

        val refView = FloatArray(16)
        val refProj = FloatArray(16)
        val refViewProj = FloatArray(16)
        val refSkyViewProj = FloatArray(16)
        val refCamPos = FloatArray(3)

        val obliqueRef = GlesPlanarMirrorPass.prepareMirrorPassMatrices(
            mainCameraPose = pose,
            fovYDegrees = 60.0,
            aspect = 16.0 / 9.0,
            mirror = mirror,
            cameraNear = 0.1f,
            cameraFar = 256f,
            outView = refView,
            outProj = refProj,
            outViewProj = refViewProj,
            outSkyViewProj = refSkyViewProj,
            outCamPos = refCamPos,
        )
        repeat(3) {
            val oblique = GlesPlanarMirrorPass.prepareMirrorPassMatrices(
                mainCameraPose = pose,
                fovYDegrees = 60.0,
                aspect = 16.0 / 9.0,
                mirror = mirror,
                cameraNear = 0.1f,
                cameraFar = 256f,
                standardProjScratch = standardScratch,
                obliqueProjScratch = obliqueScratch,
                skyProjScratch = skyProjScratch,
                skyViewScratch = skyViewScratch,
                outView = view,
                outProj = proj,
                outViewProj = viewProj,
                outSkyViewProj = skyViewProj,
                outCamPos = camPos,
            )
            assertEquals(obliqueRef, oblique)
            assertTrue("skyProjScratch must be populated and clip-X flipped", skyProjScratch.all { it.isFinite() } && skyProjScratch[0] < 0f)
            assertEquals(0f, skyViewScratch[12], 0f)
            assertEquals(0f, skyViewScratch[13], 0f)
            assertEquals(0f, skyViewScratch[14], 0f)
            assertArrayEquals(refViewProj, viewProj, 0f)
            assertArrayEquals(refSkyViewProj, skyViewProj, 0f)
            assertArrayEquals(refCamPos, camPos, 0f)
        }
    }

    @Test
    fun localProbeProjectionSnippetIncludesSphereEllipsoidBranchAndDegeneracyGuards() {
        val snippet = GlesSkyIblShaderSnippets.localProbeBoxProjectionSnippet("")
        assertTrue("Snippet must branch on uLocalProbeParams.z > 0.5", snippet.contains("uLocalProbeParams.z > 0.5"))
        assertTrue("Snippet must compute ellipsoid falloff via length()", snippet.contains("length(probeSignedNormPos)"))
        assertTrue("Snippet must guard quadratic denominator and discriminant", snippet.contains("probeA > 1e-6 && probeDisc >= 0.0"))
        assertTrue("Snippet must guard hit offset normalization with reflDir fallback", snippet.contains("probeHitLenSq > 1e-8"))
        assertTrue("Snippet must fall back to reflDir on degenerate hit", snippet.contains(": reflDir;"))

        for (id in listOf(GlesShaderProgramId.PRIM_LIT, GlesShaderProgramId.RIGGED_MESH)) {
            val es3 = GlesShaderCatalog.shaderPair(id, useEs3 = true)
            assertTrue(
                "ES 3.0 $id fragment shader must include sphere/ellipsoid probe projection branch",
                es3.fragmentSource.contains("uLocalProbeParams.z > 0.5"),
            )
        }
    }

    @Test
    fun glesLocalProbeBindingAcceptsSphereAndBoxNonMirrorProbesAndRejectsMirrors() {
        val sphereProbe = ReflectionProbeParams(ambiance = 0.25f, clipDistance = 0.2f, isBox = false, isMirror = false)
        val boxProbe = ReflectionProbeParams(ambiance = 0.25f, clipDistance = 0.2f, isBox = true, isMirror = false)
        val mirrorProbe = ReflectionProbeParams(ambiance = 0f, clipDistance = 0.1f, isBox = true, isMirror = true)
        val sphereMirrorProbe = ReflectionProbeParams(ambiance = 0f, clipDistance = 0.1f, isBox = false, isMirror = true)

        assertTrue(isGlesLocalProbeReadyToBind(readyProbeTex = 42, probeParams = sphereProbe, hasProbeTransform = true))
        assertTrue(isGlesLocalProbeReadyToBind(readyProbeTex = 42, probeParams = boxProbe, hasProbeTransform = true))
        assertFalse(isGlesLocalProbeReadyToBind(readyProbeTex = 42, probeParams = mirrorProbe, hasProbeTransform = true))
        assertFalse(isGlesLocalProbeReadyToBind(readyProbeTex = 42, probeParams = sphereMirrorProbe, hasProbeTransform = true))
        assertFalse(isGlesLocalProbeReadyToBind(readyProbeTex = 0, probeParams = sphereProbe, hasProbeTransform = true))
        assertFalse(isGlesLocalProbeReadyToBind(readyProbeTex = 42, probeParams = null, hasProbeTransform = true))
        assertFalse(isGlesLocalProbeReadyToBind(readyProbeTex = 42, probeParams = sphereProbe, hasProbeTransform = false))

        val center = Vec3(128f, 128f, 25f)
        val scale = Vec3(12f, 8f, 6f)
        val sphereUniforms = buildGlesLocalProbeUniforms(
            probeParams = sphereProbe,
            center = center,
            rotation = Quat.IDENTITY,
            scale = scale,
            cubemapLevels = 7,
            reflectionProbeAmbiance = 1.0,
            weight = 0.8f,
        )
        assertTrue("Sphere probe must set isSphere = true", sphereUniforms.isSphere)
        assertEquals(Vec3(6f, 4f, 3f), sphereUniforms.halfExtents)
        assertEquals(6f, sphereUniforms.maxMipLevel, 1e-5f)
        assertEquals(0.8f, sphereUniforms.weight, 1e-5f)

        val boxUniforms = buildGlesLocalProbeUniforms(
            probeParams = boxProbe,
            center = center,
            rotation = Quat.IDENTITY,
            scale = scale,
            cubemapLevels = 7,
            reflectionProbeAmbiance = 1.0,
            weight = 0.8f,
        )
        assertFalse("Box probe must set isSphere = false", boxUniforms.isSphere)
        assertEquals(Vec3(6f, 4f, 3f), boxUniforms.halfExtents)
    }

    @Test
    fun planarMirrorCompositeSnippetAppliesSplitSumBrdfLutAndTangentNormalOffset() {
        val pbrSnippet = GlesSkyIblShaderSnippets.planarMirrorCompositeSnippet("")
        assertTrue(
            "PBR planar mirror composite must weight specular by split-sum BRDF LUT (F0 * brdf.x + brdf.y)",
            pbrSnippet.contains("mirrorRefl * (F0 * brdf.x + brdf.y) * mirrorStrength * ao"),
        )
        assertFalse(
            "PBR planar mirror composite must not bypass the BRDF LUT with Fenv",
            pbrSnippet.contains("* Fenv *"),
        )
        assertTrue(
            "PBR planar mirror composite must guard unclamped mirrorBaseUv within [0, 1]",
            pbrSnippet.contains("mirrorBaseUv.x >= 0.0 && mirrorBaseUv.x <= 1.0 && mirrorBaseUv.y >= 0.0 && mirrorBaseUv.y <= 1.0"),
        )
        assertTrue(
            "PBR planar mirror composite must project n - geomN onto epsilon-normalized uMirrorViewProj XY rows",
            pbrSnippet.contains("vec3 worldNormalDelta = n - geomN;") &&
                pbrSnippet.contains("mirrorRowX / max(length(mirrorRowX), 1e-4)") &&
                pbrSnippet.contains("mirrorRowY / max(length(mirrorRowY), 1e-4)") &&
                pbrSnippet.contains("clamp(vec2(dot(worldNormalDelta, mirrorAxisX), dot(worldNormalDelta, mirrorAxisY)) * 0.04, vec2(-0.04), vec2(0.04))"),
        )
        assertFalse(
            "PBR planar mirror composite must not use raw tangentNormal.xy perturbation",
            pbrSnippet.contains("tangentNormal.xy"),
        )
        assertTrue(
            "PBR planar mirror composite must clamp perturbed mirrorUv to [0.002, 0.998] and apply edge fade",
            pbrSnippet.contains("clamp(mirrorBaseUv + mirrorNormalOffset, vec2(0.002), vec2(0.998))") &&
                pbrSnippet.contains("float edgeFade = smoothstep(0.0, 0.06, edgeDist);") &&
                pbrSnippet.contains("float mirrorBlend = clamp(mirrorStrength, 0.0, 1.0) * edgeFade;"),
        )

        val legacySnippet = GlesSkyIblShaderSnippets.legacyPlanarMirrorCompositeSnippet("")
        assertTrue(
            "Legacy planar mirror composite must guard unclamped mirrorBaseUv within [0, 1]",
            legacySnippet.contains("mirrorBaseUv.x >= 0.0 && mirrorBaseUv.x <= 1.0 && mirrorBaseUv.y >= 0.0 && mirrorBaseUv.y <= 1.0"),
        )
        assertTrue(
            "Legacy planar mirror composite must project n - geomN onto epsilon-normalized uMirrorViewProj XY rows",
            legacySnippet.contains("vec3 worldNormalDelta = n - geomN;") &&
                legacySnippet.contains("mirrorRowX / max(length(mirrorRowX), 1e-4)") &&
                legacySnippet.contains("mirrorRowY / max(length(mirrorRowY), 1e-4)") &&
                legacySnippet.contains("clamp(vec2(dot(worldNormalDelta, mirrorAxisX), dot(worldNormalDelta, mirrorAxisY)) * 0.04, vec2(-0.04), vec2(0.04))"),
        )
        assertFalse(
            "Legacy planar mirror composite must not use raw tangentNormal.xy perturbation",
            legacySnippet.contains("tangentNormal.xy"),
        )
        assertTrue(
            "Legacy planar mirror composite must clamp perturbed mirrorUv to [0.002, 0.998] and apply edge fade",
            legacySnippet.contains("clamp(mirrorBaseUv + mirrorNormalOffset, vec2(0.002), vec2(0.998))") &&
                legacySnippet.contains("float edgeFade = smoothstep(0.0, 0.06, edgeDist);") &&
                legacySnippet.contains("float mirrorBlend = clamp(mirrorStrength, 0.0, 1.0) * edgeFade;"),
        )

        for (id in listOf(GlesShaderProgramId.PRIM_LIT, GlesShaderProgramId.RIGGED_MESH)) {
            val es3 = GlesShaderCatalog.shaderPair(id, useEs3 = true)
            assertTrue(
                "ES 3.0 $id fragment shader must initialize tangentNormal to vec3(0.0, 0.0, 1.0)",
                es3.fragmentSource.contains("vec3 tangentNormal = vec3(0.0, 0.0, 1.0);"),
            )
            assertTrue(
                "ES 3.0 $id fragment shader must update tangentNormal = normalize(mapN) when normal-mapped",
                es3.fragmentSource.contains("tangentNormal = normalize(mapN);"),
            )
            assertTrue(
                "ES 3.0 $id fragment shader must include BRDF-weighted mirrorSpec",
                es3.fragmentSource.contains("mirrorRefl * (F0 * brdf.x + brdf.y) * mirrorStrength * ao"),
            )
        }
    }

    @Test
    fun filterPlanarMirrorTransparentExcludesMirrorsRespectsVisibilityAndFrustumCullsWithoutAllocating() {
        val state = GlesPlanarReflectionCullingState()
        val pose = CameraPose(
            eye = Vec3(128f, 128f, 25f),
            center = Vec3(128f, 138f, 25f),
            up = Vec3(0f, 0f, 1f),
        )
        val mirror = testMirror(
            localId = 6000L,
            planePoint = Vec3(128f, 136f, 25f),
            planeNormal = Vec3(0f, -1f, 0f),
        )
        state.updatePlanarMirrorFrustum(
            eligible = true,
            mirror = mirror,
            pose = pose,
            fovDegrees = 60f,
            safeAspect = 16f / 9f,
            near = 0.25f,
            farDist = 128f,
        )
        val candidates = listOf(
            SceneDrawCandidate(
                obj = testSimObject(6002L, Vec3(128f, 110f, 25f)),
                pos = Vec3(128f, 110f, 25f),
                rot = Quat.IDENTITY,
                distSq = 324f,
                priorityTier = 2,
                reflectionOnly = true,
                visibilityMask = SceneDrawCandidate.PASS_PLANAR_MIRROR,
            ),
            SceneDrawCandidate(
                obj = testSimObject(6003L, Vec3(148f, 128f, 25f)),
                pos = Vec3(148f, 128f, 25f),
                rot = Quat.IDENTITY,
                distSq = 400f,
                priorityTier = 2,
                reflectionOnly = true,
                visibilityMask = SceneDrawCandidate.PASS_LOCAL_PROBE,
            ),
            SceneDrawCandidate(
                obj = testSimObject(6004L, Vec3(128f, 145f, 45f)),
                pos = Vec3(128f, 145f, 45f),
                rot = Quat.IDENTITY,
                distSq = 689f,
                priorityTier = 2,
                reflectionOnly = true,
                visibilityMask = SceneDrawCandidate.PASS_WATER_REFLECTION,
            ),
            SceneDrawCandidate(
                obj = testSimObject(6005L, Vec3(128f, 112f, 25f), isAvatar = true),
                pos = Vec3(128f, 112f, 25f),
                rot = Quat.IDENTITY,
                distSq = 256f,
                priorityTier = 1,
                reflectionOnly = true,
                visibilityMask = SceneDrawCandidate.PASS_PLANAR_MIRROR or SceneDrawCandidate.PASS_LOCAL_PROBE,
            ),
        )
        state.recordReflectionOnlyCandidates(candidates)

        // Back-to-front ordered transparent items:
        // 6000: translucent mirror prim (must be excluded to prevent feedback)
        // 6001: static translucent glass in front of mirror (inside reflected frustum -> kept)
        // 6002: mirror-only translucent item (in planarMirrorOnlyLocalIds -> kept)
        // 6003: local-probe-only translucent item (excluded)
        // 6004: water-only translucent item (excluded)
        // 6005: mirror+probe translucent rigged hair (kept)
        // 6006: static translucent prim far outside reflected frustum (culled)
        // 6007: rigged translucent avatar hair outside static frustum (kept conservatively)
        val transparent = listOf(
            meshDrawItemAt(6000L, mirror.planePoint, isMirror = true, alpha = 0.5f),
            meshDrawItemAt(6001L, Vec3(128f, 126f, 25f), alpha = 0.4f),
            meshDrawItemAt(6002L, Vec3(128f, 110f, 25f), alpha = 0.5f),
            meshDrawItemAt(6003L, Vec3(148f, 128f, 25f), isRigged = true, alpha = 0.5f),
            meshDrawItemAt(6004L, Vec3(128f, 145f, 45f), alpha = 0.5f),
            meshDrawItemAt(6005L, Vec3(128f, 112f, 25f), isRigged = true, alpha = 0.6f),
            meshDrawItemAt(6006L, Vec3(128f, 240f, 25f), alpha = 0.5f),
            meshDrawItemAt(6007L, Vec3(128f, 240f, 25f), isRigged = true, alpha = 0.5f),
        )

        val filtered = state.filterPlanarMirrorTransparent(transparent)
        assertSame(
            "filterPlanarMirrorTransparent must reuse planarMirrorTransparentScratch without allocating",
            state.planarMirrorTransparentScratch,
            filtered,
        )
        assertEquals(
            "Filtered transparent mirror items must preserve back-to-front order and apply all exclusion/culling rules",
            listOf(6001L, 6002L, 6005L, 6007L),
            filtered.map { it.localId },
        )
    }

    @Test
    fun mirroredWindingGuardRestoresCcwWindingAndStateOnNormalCompletionAndException() {
        val events = mutableListOf<String>()
        var activeFlag = false

        runWithMirroredWindingGuard(
            setFrontFace = { mode -> events += if (mode == GLES20.GL_CW) "frontFace:CW" else "frontFace:CCW" },
            setOffscreenReflectionPassActive = { active ->
                activeFlag = active
                events += "offscreen:$active"
            },
            onCompleted = { events += "completed" },
            onAborted = { events += "aborted" },
            onFinallyRestore = { events += "restoreClearColor" },
        ) {
            activeFlag = true
            events += "draw"
        }

        assertFalse("offscreenReflectionPassActive must be false after normal completion", activeFlag)
        assertEquals(
            listOf("frontFace:CW", "draw", "offscreen:false", "frontFace:CCW", "completed", "restoreClearColor"),
            events,
        )

        events.clear()
        var caught: IllegalStateException? = null
        try {
            runWithMirroredWindingGuard(
                setFrontFace = { mode -> events += if (mode == GLES20.GL_CW) "frontFace:CW" else "frontFace:CCW" },
                setOffscreenReflectionPassActive = { active ->
                    activeFlag = active
                    events += "offscreen:$active"
                },
                onCompleted = { events += "completed" },
                onAborted = { events += "aborted" },
                onFinallyRestore = { events += "restoreClearColor" },
            ) {
                activeFlag = true
                events += "draw:beforeThrow"
                throw IllegalStateException("simulated offscreen draw error")
            }
        } catch (e: IllegalStateException) {
            caught = e
        }

        assertNotNull("Exception thrown during offscreen draw must propagate", caught)
        assertFalse("offscreenReflectionPassActive must be restored to false on exception", activeFlag)
        assertEquals(
            listOf("frontFace:CW", "draw:beforeThrow", "offscreen:false", "frontFace:CCW", "aborted", "restoreClearColor"),
            events,
        )
    }

    @Test
    fun downwardPlanarMirrorDecouplesUnderwaterFogAndWaterOpticsFromMirroredEye() {
        val waterHeight = 20f
        val viewerCameraZ = 24f
        val downwardMirrorCamZ = 16f
        val verticalMirrorCamZ = 24f

        // Downward mirror from an above-water viewer puts mirrorCamPos below waterHeight:
        // suppress false underwater camera fog in world shaders.
        assertTrue(
            GlesUniformBuffers.shouldSuppressUnderwaterCameraFog(
                viewerCameraZ = viewerCameraZ,
                passCameraZ = downwardMirrorCamZ,
                waterHeight = waterHeight,
            ),
        )
        // Vertical mirror keeps mirrorCamPos above waterHeight: no suppression needed.
        assertFalse(
            GlesUniformBuffers.shouldSuppressUnderwaterCameraFog(
                viewerCameraZ = viewerCameraZ,
                passCameraZ = verticalMirrorCamZ,
                waterHeight = waterHeight,
            ),
        )
        // Truly submerged viewer keeps underwater fog enabled even when mirrorCamPos is below waterHeight.
        assertFalse(
            GlesUniformBuffers.shouldSuppressUnderwaterCameraFog(
                viewerCameraZ = 18f,
                passCameraZ = downwardMirrorCamZ,
                waterHeight = waterHeight,
            ),
        )

        // Passing the mirrored camera Z to resolveRegionUnderwater falsely triggers underwater optics,
        // whereas passing the real viewer camera Z keeps above-water optics.
        val mirroredState = GlesWaterUniformPolicy.resolveRegionUnderwater(
            cameraZ = downwardMirrorCamZ,
            waterHeight = waterHeight,
            rawFogDensity = 4f,
            fogModifier = 0.0,
            fogKS = 0.5f,
        )
        val viewerState = GlesWaterUniformPolicy.resolveRegionUnderwater(
            cameraZ = viewerCameraZ,
            waterHeight = waterHeight,
            rawFogDensity = 4f,
            fogModifier = 0.0,
            fogKS = 0.5f,
        )
        assertTrue("Mirrored below-water eye alone would enter underwater optics", mirroredState.isUnderwater)
        assertFalse("Above-water viewer camera Z must keep region water optics above water", viewerState.isUnderwater)
    }

    @Test
    fun reflectionOnlyDrawItemsAreSkippedInMainPassAndRetainedInMirrorAndLocalProbePasses() {
        val ident = FloatArray(16).apply {
            this[0] = 1f
            this[5] = 1f
            this[10] = 1f
            this[15] = 1f
            this[12] = 128f
            this[13] = 128f
            this[14] = 25f
        }
        val bodyFace = GlesDrawItem(
            localId = 1L,
            mesh = "body",
            modelMatrix = ident,
            textureGlId = 1,
            colorR = 1f,
            colorG = 1f,
            colorB = 1f,
            colorA = 1f,
            isRigged = true,
            worldBoundingRadius = 1f,
            reflectionOnly = false,
        )
        val headFace = bodyFace.copy(mesh = "head", reflectionOnly = true)

        val items = listOf(bodyFace, headFace)
        val mainOut = ArrayList<GlesDrawItem<String>>()
        val mainFiltered = filterDrawItemsForMainPass(
            items = items,
            reflectionOnlyLocalIds = emptySet(),
            out = mainOut,
        )
        assertEquals(listOf(bodyFace), mainFiltered)

        val mirrorOut = ArrayList<GlesDrawItem<String>>()
        val mirrorFiltered = GlesPlanarMirrorPass.filterOpaqueDrawItemsForMirrorPass(
            opaqueItems = items,
            out = mirrorOut,
            frustumCuller = null,
            allReflectionOnlyLocalIds = emptySet(),
            planarMirrorOnlyLocalIds = emptySet(),
        )
        assertEquals(listOf(bodyFace, headFace), mirrorFiltered)

        val probeOut = ArrayList<GlesDrawItem<String>>()
        val probeVolume = LocalProbeCullingVolume.fromProbe(
            probeLocalId = 500L,
            center = Vec3(128f, 128f, 25f),
            scale = Vec3(20f, 20f, 20f),
            drawDistanceMeters = 128f,
        )
        val probeFiltered = GlesPlanarMirrorPass.filterOpaqueDrawItemsForLocalProbePass(
            opaqueItems = items,
            out = probeOut,
            probeVolume = probeVolume,
            allReflectionOnlyLocalIds = emptySet(),
            localProbeOnlyLocalIds = emptySet(),
        )
        assertEquals(listOf(bodyFace, headFace), probeFiltered)
    }

    @Test
    fun filterPlanarMirrorTransparentSortsByMirrorCameraPosWithSortCentersStabilityAndScratchReuse() {
        val state = GlesPlanarReflectionCullingState()
        val pose = CameraPose(
            eye = Vec3(128f, 128f, 25f),
            center = Vec3(128f, 138f, 25f),
            up = Vec3(0f, 0f, 1f),
        )
        val mirror = testMirror(
            localId = 7000L,
            planePoint = Vec3(128f, 136f, 25f),
            planeNormal = Vec3(0f, -1f, 0f),
        )
        val reflectedPose = PlanarMirrorMath.reflectCameraPose(
            cameraPose = pose.copy(fovYDegrees = 60f),
            planePoint = mirror.planePoint,
            planeNormal = mirror.planeNormal,
        )
        // Main camera is at y=128 looking +Y toward mirror at y=136 -> mirrorCamPos is at (128, 144, 25).
        val mirrorCamPos = floatArrayOf(reflectedPose.eye.x, reflectedPose.eye.y, reflectedPose.eye.z)
        assertArrayEquals(floatArrayOf(128f, 144f, 25f), mirrorCamPos, 1e-4f)

        fun transparentMeshItem(
            localId: Long,
            pos: Vec3,
            mainDistSq: Float,
            isMirror: Boolean = false,
            localSortCenterY: Float = 0f,
            dynamicLocalSortCenter: FloatArray? = null,
        ): GlesDrawItem<GlesMeshBuffer> = GlesDrawItem(
            localId = localId,
            mesh = GlesMeshBuffer(
                vbo = 1,
                ibo = 2,
                indexCount = 6,
                indexType = GLES20.GL_UNSIGNED_SHORT,
                vertexCount = 4,
                faceIndex = 0,
                isRigged = false,
                boundsCenter = Vec3(0f, 0f, 0f),
                boundsHalfExtents = Vec3(0.5f, 0.5f, 0.5f),
            ),
            modelMatrix = floatArrayOf(
                1f, 0f, 0f, 0f,
                0f, 1f, 0f, 0f,
                0f, 0f, 1f, 0f,
                pos.x, pos.y, pos.z, 1f,
            ),
            textureGlId = 3,
            colorR = 1f,
            colorG = 1f,
            colorB = 1f,
            colorA = 0.5f,
            distSq = mainDistSq,
            worldBoundingRadius = 1f,
            isMirror = isMirror,
            localSortCenterY = localSortCenterY,
            dynamicLocalSortCenter = dynamicLocalSortCenter,
        )

        // Main-camera back-to-front order (camera at y=128):
        // - 7000: mirror prim itself (excluded)
        // - 7001: near mirror (y=135) -> main distSq=49 (farther), mirror distSq=81 (closest -> last)
        // - 7002: mid tie A (y=132) -> main distSq=16, mirror distSq=144
        // - 7003: mid tie B via localSortCenterY=+2 from y=130 (world y=132) -> main distSq=16, mirror distSq=144 (tie with 7002)
        // - 7004: near camera via dynamicLocalSortCenter=[0,-1,0] from y=130 (world y=129) -> main distSq=1 (closest), mirror distSq=225 (farthest -> first)
        val mirrorPrim = transparentMeshItem(7000L, mirror.planePoint, mainDistSq = 64f, isMirror = true)
        val nearMirror = transparentMeshItem(7001L, Vec3(128f, 135f, 25f), mainDistSq = 49f)
        val midTieA = transparentMeshItem(7002L, Vec3(128f, 132f, 25f), mainDistSq = 16f)
        val midTieB = transparentMeshItem(7003L, Vec3(128f, 130f, 25f), mainDistSq = 16f, localSortCenterY = 2f)
        val nearCamera = transparentMeshItem(
            7004L,
            Vec3(128f, 130f, 25f),
            mainDistSq = 1f,
            localSortCenterY = 4f,
            dynamicLocalSortCenter = floatArrayOf(0f, -1f, 0f),
        )
        val bucketsTransparent = mutableListOf(mirrorPrim, nearMirror, midTieA, midTieB, nearCamera)

        val initialDistBuf = state.transparentSortScratch.distSq
        val initialIdxBuf = state.transparentSortScratch.indices
        val initialAuxBuf = state.transparentSortScratch.auxIndices

        // With null frustum culler, filterPlanarMirrorTransparent still excludes isMirror and sorts by mirrorCamPos.
        val filtered = state.filterPlanarMirrorTransparent(bucketsTransparent, mirrorCamPos)
        assertSame(state.planarMirrorTransparentScratch, filtered)
        assertEquals(
            "Mirror camera at y=144 must reverse transparent order while preserving equidistant tie order (7002 before 7003)",
            listOf(7004L, 7002L, 7003L, 7001L),
            filtered.map { it.localId },
        )
        assertEquals(
            "Source buckets.transparent must remain untouched",
            listOf(7000L, 7001L, 7002L, 7003L, 7004L),
            bucketsTransparent.map { it.localId },
        )
        assertEquals(49f, nearMirror.distSq, 0f)
        assertEquals(16f, midTieA.distSq, 0f)
        assertEquals(16f, midTieB.distSq, 0f)
        assertEquals(1f, nearCamera.distSq, 0f)
        assertSame(initialDistBuf, state.transparentSortScratch.distSq)
        assertSame(initialIdxBuf, state.transparentSortScratch.indices)
        assertSame(initialAuxBuf, state.transparentSortScratch.auxIndices)

        // Omitting cameraPos preserves existing main-camera order behavior.
        val unsorted = state.filterPlanarMirrorTransparent(bucketsTransparent)
        assertEquals(listOf(7001L, 7002L, 7003L, 7004L), unsorted.map { it.localId })
    }

    @Test
    fun es3LayeredClearcoatAndSheenIblShareLocalProbeAndPlanarMirrorRadiance() {
        val probeHelper = GlesSkyIblShaderSnippets.localProbeBoxProjectionSnippet("")
        assertTrue(
            "Local probe snippet must expose reusable sampleLocalProbeRadiance helper",
            probeHelper.contains("vec3 sampleLocalProbeRadiance(vec3 reflDir, float sampleRoughness, out float outProbeBlend)"),
        )
        assertTrue(
            "Local probe helper must sample uLocalProbeMap using sampleRoughness",
            probeHelper.contains("float probeLod = sampleRoughness * max(uLocalProbeParams.x, 0.0);") &&
                probeHelper.contains("textureLod(uLocalProbeMap, probeSampleDir, probeLod).rgb"),
        )

        val mirrorHelper = GlesSkyIblShaderSnippets.planarMirrorRadianceHelperSnippet("")
        assertTrue(
            "Planar mirror helper must expose samplePlanarMirrorRadiance",
            mirrorHelper.contains("vec3 samplePlanarMirrorRadiance(highp vec2 mirrorUv, float sampleRoughness, float mirrorStrength)") &&
                mirrorHelper.contains("textureLod(uMirrorMap, mirrorUv, mirrorLod).rgb * mirrorStrength"),
        )

        val mirrorComposite = GlesSkyIblShaderSnippets.planarMirrorCompositeSnippet("")
        assertTrue(
            "Planar mirror composite must expose unperturbed envMirrorBaseUv, envMirrorStrength, and envMirrorBlend",
            mirrorComposite.contains("highp vec2 envMirrorBaseUv = vec2(0.0);") &&
                mirrorComposite.contains("envMirrorBaseUv = clamp(mirrorBaseUv, vec2(0.002), vec2(0.998));") &&
                mirrorComposite.contains("envMirrorStrength = mirrorStrength;") &&
                mirrorComposite.contains("envMirrorBlend = mirrorBlend;"),
        )

        val standardLitShaders = listOf(
            "PRIM_LIT" to GlesShaderCatalog.shaderPair(GlesShaderProgramId.PRIM_LIT, useEs3 = true),
            "PRIM_LIT_INSTANCED" to GlesShaderCatalog.instancedShaderPair(GlesShaderProgramId.PRIM_LIT)!!,
            "RIGGED_MESH" to GlesShaderCatalog.shaderPair(GlesShaderProgramId.RIGGED_MESH, useEs3 = true),
        )
        for ((label, pair) in standardLitShaders) {
            val fs = pair.fragmentSource
            assertTrue("$label must declare sampleLocalProbeRadiance", fs.contains("vec3 sampleLocalProbeRadiance("))
            assertTrue("$label must declare samplePlanarMirrorRadiance", fs.contains("vec3 samplePlanarMirrorRadiance("))

            val layeredEnvSection = fs.substringAfter("vec3 envCombined = envDiff + envSpec;")
            val sheenBlock = layeredEnvSection.substringAfter("if (sheenMax > 0.001) {").substringBefore("if (clearcoat > 0.001) {")
            assertTrue(
                "$label sheen IBL must sample shared sky and local probe radiance at mix(0.5, 1.0, sheenRoughness)",
                sheenBlock.contains("float sheenSampleRoughness = mix(0.5, 1.0, sheenRoughness);") &&
                    sheenBlock.contains("sampleLocalProbeRadiance(reflDir, sheenSampleRoughness, sheenProbeBlend)") &&
                    sheenBlock.contains("sheenIrr = mix(sheenIrr, sheenProbeRad * ao, sheenProbeBlend);"),
            )
            assertFalse("$label sheen IBL must not sample planar mirror", sheenBlock.contains("samplePlanarMirrorRadiance"))

            val clearcoatBlock = fs.substringAfter("vec3 ccReflDir = reflect(-viewDir, geomN);")
                .substringBefore("vec3 pbrLin = envCombined + direct;")
            assertTrue(
                "$label clearcoat IBL must sample local probe along ccReflDir at clearcoatRoughness",
                clearcoatBlock.contains("sampleLocalProbeRadiance(ccReflDir, clearcoatRoughness, ccProbeBlend)") &&
                    clearcoatBlock.contains("ccEnvRad = mix(ccEnvRad, ccProbeRad, ccProbeBlend);"),
            )
            assertTrue(
                "$label clearcoat IBL must sample planar mirror using unperturbed envMirrorBaseUv at clearcoatRoughness",
                clearcoatBlock.contains("if (envMirrorBlend > 0.001)") &&
                    clearcoatBlock.contains("samplePlanarMirrorRadiance(envMirrorBaseUv, clearcoatRoughness, envMirrorStrength)") &&
                    clearcoatBlock.contains("ccEnvRad = mix(ccEnvRad, ccMirrorRad, envMirrorBlend);"),
            )
            assertFalse(
                "$label clearcoat IBL must not use base-normal-perturbed mirrorUv",
                clearcoatBlock.contains("mirrorUv"),
            )
            assertTrue(
                "$label clearcoat IBL must composite ccEnvSpec with envCombined * (1.0 - ccFenv)",
                clearcoatBlock.contains("vec3 ccEnvSpec = ccEnvRad * (0.04 * ccBrdf.x + ccBrdf.y) * clearcoat * ao;") &&
                    clearcoatBlock.contains("envCombined = envCombined * (1.0 - ccFenv) + ccEnvSpec;"),
            )
        }

        val strippedLitShaders = listOf(
            "PRIM_LIT_CONSTRAINED" to GlesShaderCatalog.shaderPair(
                GlesShaderProgramId.PRIM_LIT,
                useEs3 = true,
                profile = app.linkpoint.viewer.world.gles.GlesShaderProfile.CONSTRAINED,
            ),
            "PRIM_LIT_ES2" to GlesShaderCatalog.shaderPair(GlesShaderProgramId.PRIM_LIT, useEs3 = false),
            "RIGGED_MESH_ES2" to GlesShaderCatalog.shaderPair(GlesShaderProgramId.RIGGED_MESH, useEs3 = false),
        )
        for ((label, pair) in strippedLitShaders) {
            assertFalse("$label must omit sampleLocalProbeRadiance", pair.fragmentSource.contains("sampleLocalProbeRadiance"))
            assertFalse("$label must omit samplePlanarMirrorRadiance", pair.fragmentSource.contains("samplePlanarMirrorRadiance"))
            assertFalse("$label must omit envMirrorBaseUv", pair.fragmentSource.contains("envMirrorBaseUv"))
        }
    }
}

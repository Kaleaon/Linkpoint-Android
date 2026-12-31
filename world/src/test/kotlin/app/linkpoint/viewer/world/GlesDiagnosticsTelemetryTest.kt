package app.linkpoint.viewer.world

import android.opengl.GLES20
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.diagnostics.FramePerformanceTelemetry
import app.linkpoint.core.env.AuroraAtmosphereFrame
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.MaterialFetcher
import app.linkpoint.core.scene.MeshFetcher
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.ReflectionProbeParams
import app.linkpoint.core.scene.SculptFetcher
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.ToneMapperCurve
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.gles.GlesDrawnObject
import app.linkpoint.viewer.world.gles.GlesFrameCounters
import app.linkpoint.viewer.world.gles.GlesGeometryBuilder
import app.linkpoint.viewer.world.gles.GlesGpuMemoryBreakdown
import app.linkpoint.viewer.world.gles.GlesHudDrawOps
import app.linkpoint.viewer.world.gles.GlesHudPass
import app.linkpoint.viewer.world.gles.GlesHudUniformUploader
import app.linkpoint.viewer.world.gles.GlesLegacyBumpCache
import app.linkpoint.viewer.world.gles.GlesLocalProbeCapturePass
import app.linkpoint.viewer.world.gles.GlesMeshBuffer
import app.linkpoint.viewer.world.gles.GlesOffscreenFormatPolicy
import app.linkpoint.viewer.world.gles.GlesOffscreenGlHooks
import app.linkpoint.viewer.world.gles.GlesOwnedGeometryTracker
import app.linkpoint.viewer.world.gles.GlesPostBloomPass
import app.linkpoint.viewer.world.gles.GlesPostPassTelemetrySnapshot
import app.linkpoint.viewer.world.gles.GlesProgram
import app.linkpoint.viewer.world.gles.GlesShaderProgramId
import app.linkpoint.viewer.world.gles.GlesSkipFrameStatsTracker
import app.linkpoint.viewer.world.gles.GlesTexture
import app.linkpoint.viewer.world.gles.GlesTextureCache
import app.linkpoint.viewer.world.gles.GlesWaterPlanarReflectionPass
import app.linkpoint.viewer.world.gles.GlesWaterPrimRenderer
import app.linkpoint.viewer.world.gles.allocateShadowDepthTextureWithPrecision
import app.linkpoint.viewer.world.gles.buildGles1HzWorldStats
import app.linkpoint.viewer.world.gles.computeGlesEnvironmentGeometryBytes
import app.linkpoint.viewer.world.gles.computeGlesShadowTargetBytes
import app.linkpoint.viewer.world.gles.reportGlesFramePacingAndAdpf
import app.linkpoint.viewer.world.shared.FramePacingTelemetry
import app.linkpoint.viewer.world.shared.GpuMemoryBreakdown
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

class GlesDiagnosticsTelemetryTest {
    private val stubHttp = object : Http {
        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(404, ByteArray(0))

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(404, ByteArray(0))
    }

    private fun fakeMeshBuffer(
        vertexCount: Int,
        indexCount: Int,
        isRigged: Boolean = false,
        indexType: Int = 0x1403, // GL_UNSIGNED_SHORT
        faceIndex: Int = 0,
    ): GlesMeshBuffer = GlesMeshBuffer(
        vbo = 1,
        ibo = 2,
        indexCount = indexCount,
        indexType = indexType,
        vertexCount = vertexCount,
        faceIndex = faceIndex,
        isRigged = isRigged,
        boundsCenter = Vec3.ZERO,
        boundsHalfExtents = Vec3(0.5f, 0.5f, 0.5f),
    )

    private fun fakeDrawnObject(
        localId: Long,
        ownsFaces: Boolean,
        faces: List<GlesMeshBuffer>,
    ): GlesDrawnObject = GlesDrawnObject(
        localId = localId,
        signature = localId.toInt(),
        faces = faces,
        apps = List(faces.size) { null },
        ownsFaces = ownsFaces,
    )

    private fun createResolvedHudProgram(): GlesProgram {
        val program = GlesProgram(
            id = GlesShaderProgramId.HUD,
            handle = 1,
            glslVersionLabel = "300 es",
            maxBones = 0,
        )
        val locations = mapOf(
            "uOrthoProj" to 1,
            "uTex" to 2,
            "uModel" to 3,
            "uTexFlipY" to 4,
            "uColor" to 5,
            "uUvTransform" to 6,
            "uUvRot" to 7,
            "uAlphaCutoff" to 8,
            "uKhrBaseXform" to 9,
            "uKhrBaseRot" to 10,
        )
        program.resolveDrawLocations(
            uniformLookup = { name -> locations[name] ?: -1 },
            attribLookup = { -1 },
        )
        return program
    }

    // -------------------------------------------------------------------------
    // 1. Live per-pass draw-call and triangle accounting (GlesFrameCounters)
    // -------------------------------------------------------------------------

    @Test
    fun frameCountersAccumulateAcrossAllActivePassesAndResetCleanly() {
        val counters = GlesFrameCounters()

        // Shadow redraw pass (e.g. 2 casters: 36 + 18 indices -> 18 tris)
        counters.recordIndexedTriangles(36)
        counters.recordIndexedTriangles(18)
        // Planar water reflection pass (sky + 1 terrain chunk + 1 reflected object)
        counters.recordIndexedTriangles(120)
        counters.recordIndexedTriangles(600)
        counters.recordIndexedTriangles(36)
        // Main world viewport: sky, terrain, opaque/transparent, water plane, water prim, parcel, particles, weather
        counters.recordIndexedTriangles(120)
        counters.recordIndexedTriangles(600)
        counters.recordIndexedTriangles(72)
        counters.recordIndexedTriangles(12)
        counters.recordIndexedTriangles(36)
        counters.recordTriangles(10)
        counters.recordTriangles(40)
        counters.recordTriangles(24)
        // God rays quad
        counters.recordQuad()
        // Bloom (3 quads) + DoF (2 quads) + Composite (1 quad) = 6 quads / 12 tris
        repeat(6) { counters.recordQuad() }

        val expectedDraws = 2 + 3 + 8 + 1 + 6
        val expectedTris = (12 + 6) + (40 + 200 + 12) + (40 + 200 + 24 + 4 + 12 + 10 + 40 + 24) + 2 + 12
        assertEquals(expectedDraws, counters.drawCalls)
        assertEquals(expectedTris, counters.triangleCount)

        // Reset at start of next frame: cached shadow map skips shadow draws, blit fallback adds 0 draws
        counters.reset()
        assertEquals(0, counters.drawCalls)
        assertEquals(0, counters.triangleCount)

        // Next frame without shadow redraw and with blit fallback (0 post draws)
        counters.recordIndexedTriangles(72)
        assertEquals(1, counters.drawCalls)
        assertEquals(24, counters.triangleCount)
    }

    @Test
    fun frameCountersReflectStereoTwoEyeDoublingAndIgnoreNonPositiveTriangles() {
        val counters = GlesFrameCounters()
        val singleEyeIndices = intArrayOf(120, 600, 36, 12)

        for (indices in singleEyeIndices) {
            counters.recordIndexedTriangles(indices)
        }
        val singleEyeDraws = counters.drawCalls
        val singleEyeTris = counters.triangleCount

        // Stereo renders both eyes into the same per-frame accumulator
        counters.reset()
        repeat(2) {
            for (indices in singleEyeIndices) {
                counters.recordIndexedTriangles(indices)
            }
        }
        assertEquals(singleEyeDraws * 2, counters.drawCalls)
        assertEquals(singleEyeTris * 2, counters.triangleCount)

        // Guard against negative or sub-triangle index counts
        counters.reset()
        counters.recordTriangles(0)
        counters.recordTriangles(-5)
        counters.recordIndexedTriangles(2)
        assertEquals(3, counters.drawCalls)
        assertEquals(0, counters.triangleCount)
    }

    @Test
    fun hudPassRecordsDrawnWornHudFacesIntoFrameCountersAndTracksGeometryBytes() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val pool = SharedRenderResourcePool()
        try {
            val session = ViewerSession(stubHttp, scope)
            val meshes = MeshFetcher(stubHttp, scope, { null })
            val sculpts = SculptFetcher(stubHttp, scope, { null })
            val materials = MaterialFetcher(stubHttp, scope, { null })
            val texFetcher = TextureFetcher(stubHttp, scope, { null })
            val nextGlId = AtomicInteger(100)
            val textures = GlesTextureCache(
                fetcher = texFetcher,
                isEs3 = true,
                sharedPool = pool,
                uploadOverride = { _, data ->
                    GlesTexture(
                        glId = nextGlId.getAndIncrement(),
                        hasAlpha = data.hasAlpha,
                        width = data.width,
                        height = data.height,
                        isFullyTransparent = data.isFullyTransparent,
                        isPreviewMip = data.isPreviewMip,
                        targetMaxDimension = data.targetMaxDimension,
                    )
                },
                deleteOverride = { _ -> },
                clockNs = { 1_000_000L },
            )
            val ops = object : GlesHudDrawOps {
                override fun clearDepthBuffer() = Unit
                override fun enableDepthTest() = Unit
                override fun disableCullFace() = Unit
                override fun depthMask(flag: Boolean) = Unit
                override fun enableBlend() = Unit
                override fun disableBlend() = Unit
                override fun blendFuncSrcAlphaOneMinusSrcAlpha() = Unit
                override fun bindTexture2d(glTextureId: Int) = Unit
            }
            val uploader = object : GlesHudUniformUploader {
                override fun bindTexture2d(glTextureId: Int) = Unit
                override fun bindEmissiveTexture2d(glTextureId: Int) = Unit
                override fun uniformModelMatrix(loc: Int, matrix: FloatArray) = Unit
                override fun uniformTexFlipY(loc: Int, value: Float) = Unit
                override fun uniformEmissiveFlipY(loc: Int, value: Float) = Unit
                override fun uniformColor(loc: Int, r: Float, g: Float, b: Float, a: Float) = Unit
                override fun uniformUvTransform(loc: Int, repeatU: Float, repeatV: Float, offsetU: Float, offsetV: Float) = Unit
                override fun uniformUvRot(loc: Int, cosVal: Float, sinVal: Float) = Unit
                override fun uniformAlphaCutoff(loc: Int, value: Float) = Unit
                override fun uniformBlendAlpha(loc: Int, value: Float) = Unit
                override fun uniformKhrBaseXform(loc: Int, offsetU: Float, offsetV: Float, scaleU: Float, scaleV: Float) = Unit
                override fun uniformKhrBaseRot(loc: Int, cosVal: Float, sinVal: Float) = Unit
                override fun uniformEmissiveFactor(loc: Int, r: Float, g: Float, b: Float) = Unit
                override fun uniformKhrEmissiveXform(loc: Int, offsetU: Float, offsetV: Float, scaleU: Float, scaleV: Float) = Unit
                override fun uniformKhrEmissiveRot(loc: Int, cosVal: Float, sinVal: Float) = Unit
                override fun uniformGlow(loc: Int, value: Float) = Unit
            }

            val uploadedMesh = GlesMeshBuffer(
                vbo = 0,
                ibo = 0,
                indexCount = 12,
                indexType = 0x1403, // GL_UNSIGNED_SHORT
                vertexCount = 8,
                faceIndex = 0,
                isRigged = false,
                boundsCenter = Vec3.ZERO,
                boundsHalfExtents = Vec3(0.5f, 0.5f, 0.5f),
            )
            val expectedBytesPerFace = uploadedMesh.estimatedGpuBytes()
            val hudPass = GlesHudPass(
                session = session,
                meshes = meshes,
                sculpts = sculpts,
                textures = textures,
                isEs3 = true,
                sharedPool = pool,
                uploadFacesOverride = { _, _ -> listOf(uploadedMesh, uploadedMesh) },
                materialFetcher = materials,
                drawOps = ops,
                uniformUploader = uploader,
                drawMeshOverride = { _, _ -> },
            )
            hudPass.setViewport(1080, 1920)
            val program = createResolvedHudProgram()

            val texId = UUID.randomUUID()
            pool.putTexture(
                texId,
                TextureData(
                    width = 16,
                    height = 16,
                    hasAlpha = false,
                    levels = listOf(ByteArray(16 * 16 * 4) { 0x7F }),
                    isFullyTransparent = false,
                    isPreviewMip = false,
                    targetMaxDimension = 16,
                    pixelFormat = TexturePixelFormat.RGBA8,
                ),
            )
            val _ = textures.get(texId, highPriority = true)

            val hudObj = SimObject(
                localId = 101L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                position = Vec3.ZERO,
                rotation = Quat.IDENTITY,
                scale = Vec3(0.2f, 0.2f, 0.2f),
                attachmentPoint = AttachmentPoint.HUD_TOP_LEFT,
                textures = TextureEntry(
                    default = FaceAppearance(
                        textureId = texId,
                        color = floatArrayOf(1f, 1f, 1f, 1f),
                        repeatU = 1f,
                        repeatV = 1f,
                        glow = 0f,
                    ),
                    faces = emptyMap(),
                ),
            )
            session.scene.putForTest(hudObj)

            val counters = GlesFrameCounters()
            val _ = hudPass.syncAndDraw(
                program = program,
                visibleHudIds = listOf(101L),
                transformFor = { HudLayoutTransform() },
                elapsedSeconds = 0f,
                structuralVersion = session.scene.structuralVersion,
                hudStateRevision = 1L,
                materialCompletionVersion = 0L,
                counters = counters,
            )

            assertEquals(2, counters.drawCalls)
            assertEquals(8, counters.triangleCount) // 2 faces * (12 / 3) triangles
            assertEquals(expectedBytesPerFace * 2L, hudPass.estimatedGeometryBytes)

            hudPass.destroy()
            assertEquals(0L, hudPass.estimatedGeometryBytes)
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    // -------------------------------------------------------------------------
    // 2. Live post-processing telemetry snapshot (GlesPostPassTelemetrySnapshot)
    // -------------------------------------------------------------------------

    @Test
    fun postPassTelemetryReportsDirectWhenCompositeDidNotExecute() {
        val snapshot = GlesPostPassTelemetrySnapshot()

        // Default initial state before any frame renders
        val initial = snapshot.toRenderPipelineTelemetry(
            isEs3 = false,
            dynamicResolutionEnabled = false,
            maxRenderScalePercent = 100,
            auroraSkyActive = false,
        )
        assertEquals("OpenGL ES 2.0", initial.backendLabel)
        assertEquals(false, initial.postProcessingEnabled)
        assertEquals("DIRECT", initial.toneMapping)
        assertEquals(false, initial.bloomEnabled)
        assertEquals(0f, initial.bloomStrength!!, 1e-6f)
        assertEquals(0, initial.bloomLevels)
        assertEquals(false, initial.godRaysActive)
        assertEquals(0f, initial.godRaysStrength!!, 1e-6f)
        assertEquals(false, initial.refractionPassActive)

        // Broken FBO / ES 2.0 / missing POST_BLOOM / RGBA8 fallback: usePostComposite = false
        snapshot.update(
            usePostComposite = false,
            toneMapper = ToneMapperCurve.ACES,
            runBloom = true,
            appliedBloomStrength = 0.6f,
            bloomLevels = 1,
            godRaysActive = false,
            godRaysStrength = 0.4f,
            refractionPassActive = false,
        )
        val fallback = snapshot.toRenderPipelineTelemetry(
            isEs3 = true,
            dynamicResolutionEnabled = true,
            maxRenderScalePercent = 85,
            auroraSkyActive = true,
        )
        assertEquals("OpenGL ES 3.0", fallback.backendLabel)
        assertEquals(false, fallback.postProcessingEnabled)
        assertEquals("DIRECT", fallback.toneMapping)
        assertEquals(false, fallback.bloomEnabled)
        assertEquals(0f, fallback.bloomStrength!!, 1e-6f)
        assertEquals(0, fallback.bloomLevels)
        assertEquals(false, fallback.godRaysActive)
        assertEquals(0f, fallback.godRaysStrength!!, 1e-6f)
        assertEquals(false, fallback.refractionPassActive)
    }

    @Test
    fun postPassTelemetryReportsActiveToneMapperWithoutBloomAndWithBloom() {
        val snapshot = GlesPostPassTelemetrySnapshot()

        // Cinematic grade active without bloom
        for (curve in ToneMapperCurve.entries) {
            snapshot.update(
                usePostComposite = true,
                toneMapper = curve,
                runBloom = false,
                appliedBloomStrength = 0f,
                bloomLevels = 0,
                godRaysActive = true,
                godRaysStrength = 0.35f,
                refractionPassActive = true,
            )
            val telemetry = snapshot.toRenderPipelineTelemetry(
                isEs3 = true,
                dynamicResolutionEnabled = false,
                maxRenderScalePercent = 100,
                auroraSkyActive = true,
            )
            assertEquals(true, telemetry.postProcessingEnabled)
            assertEquals(FilamentRenderPolicy.toneMappingLabel(curve), telemetry.toneMapping)
            assertEquals(false, telemetry.bloomEnabled)
            assertEquals(0f, telemetry.bloomStrength!!, 1e-6f)
            assertEquals(0, telemetry.bloomLevels)
            assertEquals(true, telemetry.godRaysActive)
            assertEquals(0.35f, telemetry.godRaysStrength!!, 1e-6f)
            assertEquals(true, telemetry.refractionPassActive)
        }

        // Bloom + composite actually executed: bloomLevels = 1, applied strength preserved
        snapshot.update(
            usePostComposite = true,
            toneMapper = ToneMapperCurve.AGX_PUNCHY,
            runBloom = true,
            appliedBloomStrength = 0.42f,
            bloomLevels = 1,
            godRaysActive = false,
            godRaysStrength = 0f,
            refractionPassActive = false,
        )
        val bloomTelemetry = snapshot.toRenderPipelineTelemetry(
            isEs3 = true,
            dynamicResolutionEnabled = false,
            maxRenderScalePercent = 100,
            auroraSkyActive = true,
        )
        assertEquals(true, bloomTelemetry.postProcessingEnabled)
        assertEquals("AGX_PUNCHY", bloomTelemetry.toneMapping)
        assertEquals(true, bloomTelemetry.bloomEnabled)
        assertEquals(0.42f, bloomTelemetry.bloomStrength!!, 1e-6f)
        assertEquals(1, bloomTelemetry.bloomLevels)
    }

    // -------------------------------------------------------------------------
    // 3. Exact GPU memory residency math
    // -------------------------------------------------------------------------

    @Test
    fun offscreenTargetByteCalculationsMatchFormatPrecisionAndZeroAfterRelease() {
        // Verify color & depth Bpp helpers
        assertEquals(8, GlesOffscreenFormatPolicy.colorBytesPerPixel(GlesOffscreenFormatPolicy.SPEC_RGBA16F))
        assertEquals(4, GlesOffscreenFormatPolicy.colorBytesPerPixel(GlesOffscreenFormatPolicy.SPEC_R11F_G11F_B10F))
        assertEquals(4, GlesOffscreenFormatPolicy.colorBytesPerPixel(GlesOffscreenFormatPolicy.SPEC_RGBA8))
        assertEquals(4, GlesOffscreenFormatPolicy.colorBytesPerPixel(GlesOffscreenFormatPolicy.SPEC_RGBA_ES2))
        assertEquals(3, GlesOffscreenFormatPolicy.depthBytesPerPixel(GlesOffscreenFormatPolicy.GL_DEPTH_COMPONENT24))
        assertEquals(2, GlesOffscreenFormatPolicy.depthBytesPerPixel(GlesOffscreenFormatPolicy.GL_DEPTH_COMPONENT16))

        // Post/Bloom pass: 1000x500 RGBA16F (8 Bpp) + 24-bit depth (3 Bpp) + Dual-Kawase bloom pyramid + 2 DoF (500x250) + refract (500x250 RGBA16F + 16-bit depth)
        val fullPixels = 1000L * 500L
        val halfPixels = 500L * 250L
        val bloomPyramidPixels =
            GlesPostBloomPass.resolveBloomPyramid(1000, 500).sumOf { it.width.toLong() * it.height.toLong() }
        val expectedPostBytes =
            fullPixels * (8L + 3L) +
                bloomPyramidPixels * 8L +
                halfPixels * 8L * 2L +
                halfPixels * (8L + 2L)
        assertEquals(
            expectedPostBytes,
            GlesPostBloomPass.computeAllocatedTargetBytes(
                fboWidth = 1000,
                fboHeight = 500,
                hasSceneColor = true,
                colorBytesPerPixel = 8,
                hasSceneDepth = true,
                sceneDepthBytesPerPixel = 3,
                bloomPixels = bloomPyramidPixels,
                dofTargetCount = 2,
                refractWidth = 500,
                refractHeight = 250,
                hasRefractColor = true,
                hasRefractDepth = true,
                refractDepthBytesPerPixel = 2,
            ),
        )

        // R11F_G11F_B10F / RGBA8 (4 Bpp) with 16-bit depth (2 Bpp), no bloom/DoF/refract
        assertEquals(
            fullPixels * (4L + 2L),
            GlesPostBloomPass.computeAllocatedTargetBytes(
                fboWidth = 1000,
                fboHeight = 500,
                hasSceneColor = true,
                colorBytesPerPixel = 4,
                hasSceneDepth = true,
                sceneDepthBytesPerPixel = 2,
                bloomTargetCount = 0,
                dofTargetCount = 0,
            ),
        )

        // Released targets -> 0 bytes
        assertEquals(
            0L,
            GlesPostBloomPass.computeAllocatedTargetBytes(
                fboWidth = 0,
                fboHeight = 0,
                hasSceneColor = false,
                colorBytesPerPixel = 8,
                hasSceneDepth = false,
                sceneDepthBytesPerPixel = 3,
                bloomTargetCount = 0,
                dofTargetCount = 0,
            ),
        )

        // Water planar reflection pass: 512x256 RGBA16F + 24-bit depth
        assertEquals(
            512L * 256L * (8L + 3L),
            GlesWaterPlanarReflectionPass.computeAllocatedTargetBytes(
                width = 512,
                height = 256,
                hasColorTexture = true,
                colorBytesPerPixel = 8,
                hasDepthRenderbuffer = true,
                depthBytesPerPixel = 3,
            ),
        )
        assertEquals(
            0L,
            GlesWaterPlanarReflectionPass.computeAllocatedTargetBytes(
                width = 0,
                height = 0,
                hasColorTexture = false,
                colorBytesPerPixel = 8,
                hasDepthRenderbuffer = false,
                depthBytesPerPixel = 3,
            ),
        )

        // Shadow depth texture allocation precision & byte accounting
        var alloc24Calls = 0
        var alloc16Calls = 0
        val precision24 = allocateShadowDepthTextureWithPrecision(
            glNoError = 0,
            getError = { 0 },
            allocate24Bit = { alloc24Calls++ },
            allocate16Bit = { alloc16Calls++ },
        )
        assertEquals(24, precision24)
        assertEquals(1, alloc24Calls)
        assertEquals(0, alloc16Calls)
        assertEquals(
            2048L * 2048L * 3L,
            computeGlesShadowTargetBytes(hasShadowDepthTexture = true, shadowSize = 2048, depthBytesPerPixel = 3),
        )

        // 24-bit fails with GL error -> falls back to 16-bit
        var errQueue = ArrayDeque(listOf(0, 0x0500, 0))
        val precision16 = allocateShadowDepthTextureWithPrecision(
            glNoError = 0,
            getError = { errQueue.removeFirstOrNull() ?: 0 },
            allocate24Bit = {},
            allocate16Bit = {},
        )
        assertEquals(16, precision16)
        assertEquals(
            1024L * 1024L * 2L,
            computeGlesShadowTargetBytes(hasShadowDepthTexture = true, shadowSize = 1024, depthBytesPerPixel = 2),
        )

        // Both fail -> 0 precision & 0 bytes
        errQueue = ArrayDeque(listOf(0, 0x0500, 0x0500))
        val precisionFailed = allocateShadowDepthTextureWithPrecision(
            glNoError = 0,
            getError = { errQueue.removeFirstOrNull() ?: 0x0500 },
            allocate24Bit = {},
            allocate16Bit = {},
        )
        assertEquals(0, precisionFailed)
        assertEquals(
            0L,
            computeGlesShadowTargetBytes(hasShadowDepthTexture = false, shadowSize = 2048, depthBytesPerPixel = 3),
        )
    }

    @Test
    fun ownedDrawnGeometryTrackerAccountsOnlyForOwnsFacesEntries() {
        val tracker = GlesOwnedGeometryTracker()
        val meshA = fakeMeshBuffer(vertexCount = 100, indexCount = 150, isRigged = true)
        val meshB = fakeMeshBuffer(vertexCount = 40, indexCount = 60, isRigged = false)

        val sharedObj = fakeDrawnObject(localId = 1L, ownsFaces = false, faces = listOf(meshA))
        assertEquals(0L, sharedObj.ownedGeometryBytes)
        tracker.onReplace(null, sharedObj)
        assertEquals(0L, tracker.totalBytes)

        val ownedObj1 = fakeDrawnObject(localId = 2L, ownsFaces = true, faces = listOf(meshA))
        assertEquals(meshA.estimatedGpuBytes(), ownedObj1.ownedGeometryBytes)
        tracker.onReplace(null, ownedObj1)
        assertEquals(meshA.estimatedGpuBytes(), tracker.totalBytes)

        val ownedObj2 = fakeDrawnObject(localId = 2L, ownsFaces = true, faces = listOf(meshB))
        tracker.onReplace(ownedObj1, ownedObj2)
        assertEquals(meshB.estimatedGpuBytes(), tracker.totalBytes)

        tracker.onRemove(ownedObj2)
        assertEquals(0L, tracker.totalBytes)

        tracker.onReplace(null, ownedObj1)
        tracker.clear()
        assertEquals(0L, tracker.totalBytes)
    }

    @Test
    fun gpuMemoryBreakdownAggregatesAllOwnersZerosAfterTrimAndExcludesCpuScratchPools() {
        val breakdown = GlesGpuMemoryBreakdown()
        val envGeomBytes = computeGlesEnvironmentGeometryBytes(
            skyBytes = 4_096L,
            waterPlaneBytes = 8_192L,
            terrainChunkBytes = 65_536L,
            particleBufferBytes = 12_288L,
            weatherBufferBytes = 6_144L,
        )
        assertEquals(96_256L, envGeomBytes)

        val skyIblLiveBytes = 65_536L + 32_760L + 131_064L
        val populated = GlesGpuMemoryBreakdown.populate(
            out = breakdown,
            cachedTextureBytes = 1_000_000L,
            mediaTextureBytes = 250_000L,
            legacyBumpTextureBytes = 65_536L,
            skyIblTextureBytes = skyIblLiveBytes,
            sharedGeometryCacheBytes = 400_000L,
            ownedDrawnGeometryBytes = 120_000L,
            environmentGeometryBytes = envGeomBytes,
            waterPrimGeometryBytes = 16_384L,
            parcelOverlayGeometryBytes = 8_192L,
            hudGeometryBytes = 4_096L,
            postPassGeometryBytes = GlesPostBloomPass.QUAD_VBO_BYTES,
            shadowTargetBytes = 2048L * 2048L * 3L,
            postTargetBytes = 1000L * 500L * 11L,
            waterReflectionTargetBytes = 512L * 256L * 11L,
        )

        assertEquals(1_315_536L + skyIblLiveBytes, populated.textureBytes)
        assertEquals(644_992L, populated.geometryBytes)
        assertEquals(
            2048L * 2048L * 3L + 1000L * 500L * 11L + 512L * 256L * 11L,
            populated.passBufferBytes,
        )
        assertEquals(
            populated.textureBytes + populated.geometryBytes + populated.passBufferBytes,
            populated.totalBytes,
        )

        // Aggressive trim releases shadow, post, water reflection targets, and dynamic sky IBL cubemap
        val skyIblAfterAggressiveTrim = 65_536L + 32_760L
        val afterTrim = GlesGpuMemoryBreakdown.populate(
            out = breakdown,
            cachedTextureBytes = 500_000L,
            mediaTextureBytes = 0L,
            legacyBumpTextureBytes = 0L,
            skyIblTextureBytes = skyIblAfterAggressiveTrim,
            sharedGeometryCacheBytes = 100_000L,
            ownedDrawnGeometryBytes = 0L,
            environmentGeometryBytes = envGeomBytes,
            waterPrimGeometryBytes = 0L,
            parcelOverlayGeometryBytes = 0L,
            hudGeometryBytes = 0L,
            postPassGeometryBytes = GlesPostBloomPass.QUAD_VBO_BYTES,
            shadowTargetBytes = 0L,
            postTargetBytes = 0L,
            waterReflectionTargetBytes = 0L,
        )
        assertEquals(0L, afterTrim.passBufferBytes)

        // Verify CPU scratch pool bytes are NOT added into GPU residency breakdown
        assertTrue(GlesGeometryBuilder.scratchPoolPooledBytes >= 0L)
        assertEquals(500_000L + skyIblAfterAggressiveTrim, afterTrim.textureBytes)
        assertEquals(100_000L + envGeomBytes + GlesPostBloomPass.QUAD_VBO_BYTES, afterTrim.geometryBytes)
        assertEquals(afterTrim.textureBytes + afterTrim.geometryBytes, afterTrim.totalBytes)

        // Full sky IBL teardown drops skyIblTextureBytes to 0
        val afterTeardown = GlesGpuMemoryBreakdown.populate(
            out = breakdown,
            cachedTextureBytes = 500_000L,
            mediaTextureBytes = 0L,
            legacyBumpTextureBytes = 0L,
            skyIblTextureBytes = 0L,
            sharedGeometryCacheBytes = 100_000L,
            ownedDrawnGeometryBytes = 0L,
            environmentGeometryBytes = envGeomBytes,
            waterPrimGeometryBytes = 0L,
            parcelOverlayGeometryBytes = 0L,
            hudGeometryBytes = 0L,
            postPassGeometryBytes = GlesPostBloomPass.QUAD_VBO_BYTES,
            shadowTargetBytes = 0L,
            postTargetBytes = 0L,
            waterReflectionTargetBytes = 0L,
        )
        assertEquals(500_000L, afterTeardown.textureBytes)

        // Fresh unallocated owners report 0 bytes
        val bumpCache = GlesLegacyBumpCache()
        assertEquals(0L, bumpCache.estimatedGpuBytes)
        bumpCache.resetAfterContextLoss()
        assertEquals(0L, bumpCache.estimatedGpuBytes)

        val waterPrims = GlesWaterPrimRenderer()
        assertEquals(0L, waterPrims.estimatedGeometryBytes)
        waterPrims.resetAfterContextLoss()
        assertEquals(0L, waterPrims.estimatedGeometryBytes)
    }

    @Test
    fun postBloomTargetBytesAccountsForSsaoAndSsrAcrossFormatsAndRelease() {
        val fullW = 1920
        val fullH = 1080
        val fullPixels = fullW.toLong() * fullH.toLong()
        val halfPixels = (fullW / 2).toLong() * (fullH / 2).toLong()
        val baseSceneBytes = fullPixels * (8L + 3L)

        // 2 half-res RGBA8 SSAO targets (4 Bpp each) + 1 half-res RGBA16F SSR target (8 Bpp)
        val expectedWithRgba16fSsr = baseSceneBytes + halfPixels * 4L * 2L + halfPixels * 8L
        assertEquals(
            expectedWithRgba16fSsr,
            GlesPostBloomPass.computeAllocatedTargetBytes(
                fboWidth = fullW,
                fboHeight = fullH,
                hasSceneColor = true,
                colorBytesPerPixel = 8,
                hasSceneDepth = true,
                sceneDepthBytesPerPixel = 3,
                ssaoTargetCount = 2,
                hasSsrTarget = true,
                ssrBytesPerPixel = GlesOffscreenFormatPolicy.SPEC_RGBA16F.bytesPerPixel,
            ),
        )

        // Fallback SSR target on RGBA8 (4 Bpp) instead of RGBA16F (8 Bpp)
        val expectedWithRgba8Ssr = baseSceneBytes + halfPixels * 4L * 2L + halfPixels * 4L
        assertEquals(
            expectedWithRgba8Ssr,
            GlesPostBloomPass.computeAllocatedTargetBytes(
                fboWidth = fullW,
                fboHeight = fullH,
                hasSceneColor = true,
                colorBytesPerPixel = 8,
                hasSceneDepth = true,
                sceneDepthBytesPerPixel = 3,
                ssaoTargetCount = 2,
                hasSsrTarget = true,
                ssrBytesPerPixel = GlesOffscreenFormatPolicy.SPEC_RGBA8.bytesPerPixel,
            ),
        )

        // Shedding SSAO & SSR drops their target bytes back to baseSceneBytes
        assertEquals(
            baseSceneBytes,
            GlesPostBloomPass.computeAllocatedTargetBytes(
                fboWidth = fullW,
                fboHeight = fullH,
                hasSceneColor = true,
                colorBytesPerPixel = 8,
                hasSceneDepth = true,
                sceneDepthBytesPerPixel = 3,
                ssaoTargetCount = 0,
                hasSsrTarget = false,
                ssrBytesPerPixel = 0,
            ),
        )

        // Verify live GlesPostBloomPass.allocatedTargetBytes tracks ssaoTexA/B, ssrTex, and ssrBytesPerPixel
        val pass = GlesPostBloomPass(isEs3 = true)
        fun setField(name: String, value: Any) {
            GlesPostBloomPass::class.java.getDeclaredField(name).apply {
                isAccessible = true
                set(pass, value)
            }
        }
        setField("fboWidth", fullW)
        setField("fboHeight", fullH)
        setField("sceneColorTex", 11)
        setField("sceneDepthTex", 12)
        setField("sceneDepthBytesPerPixel", 3)
        setField("activeColorTarget", GlesOffscreenFormatPolicy.SPEC_RGBA16F)
        setField("ssaoTexA", 21)
        setField("ssaoTexB", 22)
        setField("ssrTex", 31)
        setField("ssrBytesPerPixel", GlesOffscreenFormatPolicy.SPEC_RGBA16F.bytesPerPixel)
        assertEquals(expectedWithRgba16fSsr, pass.allocatedTargetBytes)

        setField("ssrBytesPerPixel", GlesOffscreenFormatPolicy.SPEC_RGBA8.bytesPerPixel)
        assertEquals(expectedWithRgba8Ssr, pass.allocatedTargetBytes)

        setField("ssaoTexA", 0)
        setField("ssaoTexB", 0)
        setField("ssrTex", 0)
        setField("ssrBytesPerPixel", 0)
        assertEquals(baseSceneBytes, pass.allocatedTargetBytes)
    }

    @Test
    fun worldFrameTraceEmitsUnifiedNestedSectionsWhenEnabledAndZeroCallsWhenDisabled() {
        val prevBridge = app.linkpoint.core.diagnostics.CoreTrace.bridge
        val events = mutableListOf<String>()
        var tracingEnabled = true
        try {
            app.linkpoint.core.diagnostics.CoreTrace.bridge = object : app.linkpoint.core.diagnostics.TraceBridge {
                override fun isEnabled(): Boolean = tracingEnabled
                override fun beginSection(label: String) {
                    events += "begin:$label"
                }

                override fun endSection() {
                    events += "end"
                }
            }

            val result = app.linkpoint.viewer.world.shared.WorldFrameTrace.frame {
                app.linkpoint.viewer.world.shared.WorldFrameTrace.render {
                    // render body
                }
                app.linkpoint.viewer.world.shared.WorldFrameTrace.swapAndSubmit {
                    "swapped"
                }
            }
            assertEquals("swapped", result)
            assertEquals(
                listOf(
                    "begin:Linkpoint.Frame",
                    "begin:Linkpoint.Render",
                    "end",
                    "begin:Linkpoint.Swap",
                    "begin:Linkpoint.GpuSubmitSwap",
                    "end",
                    "end",
                    "end",
                ),
                events,
            )

            events.clear()
            tracingEnabled = false
            val disabledResult = app.linkpoint.viewer.world.shared.WorldFrameTrace.frame {
                app.linkpoint.viewer.world.shared.WorldFrameTrace.render {}
                app.linkpoint.viewer.world.shared.WorldFrameTrace.swapAndSubmit { "ok" }
            }
            assertEquals("ok", disabledResult)
            assertTrue("Expected zero trace events when tracing is disabled, got $events", events.isEmpty())
        } finally {
            app.linkpoint.core.diagnostics.CoreTrace.bridge = prevBridge
        }
    }

    @Test
    fun glesTraceSectionDelegatesToCoreTraceBridgeForSceneSyncHudAndProjectedLabels() {
        val prevBridge = app.linkpoint.core.diagnostics.CoreTrace.bridge
        val events = mutableListOf<String>()
        var tracingEnabled = true
        try {
            app.linkpoint.core.diagnostics.CoreTrace.bridge = object : app.linkpoint.core.diagnostics.TraceBridge {
                override fun isEnabled(): Boolean = tracingEnabled
                override fun beginSection(label: String) {
                    events += "begin:$label"
                }

                override fun endSection() {
                    events += "end"
                }
            }

            val result = app.linkpoint.viewer.world.gles.glesTraceSection("Linkpoint.SceneSync") {
                app.linkpoint.viewer.world.gles.glesTraceSection("Linkpoint.HudSync") {}
                app.linkpoint.viewer.world.gles.glesTraceSection("Linkpoint.ProjectedLabels") {}
                app.linkpoint.viewer.world.gles.glesTraceSection("Linkpoint.HudRender") { "rendered" }
            }
            assertEquals("rendered", result)
            assertEquals(
                listOf(
                    "begin:Linkpoint.SceneSync",
                    "begin:Linkpoint.HudSync",
                    "end",
                    "begin:Linkpoint.ProjectedLabels",
                    "end",
                    "begin:Linkpoint.HudRender",
                    "end",
                    "end",
                ),
                events,
            )

            events.clear()
            var threw = false
            try {
                app.linkpoint.viewer.world.gles.glesTraceSection("Linkpoint.ProjectedLabels") {
                    throw IllegalStateException("boom")
                }
            } catch (_: IllegalStateException) {
                threw = true
            }
            assertTrue("Expected exception to propagate from glesTraceSection", threw)
            assertEquals(listOf("begin:Linkpoint.ProjectedLabels", "end"), events)

            events.clear()
            tracingEnabled = false
            val disabledResult = app.linkpoint.viewer.world.gles.glesTraceSection("Linkpoint.HudRender") {
                app.linkpoint.core.diagnostics.CoreTrace.section("Linkpoint.ProjectedLabels") { "skipped" }
            }
            assertEquals("skipped", disabledResult)
            assertTrue("Expected zero trace events when tracing is disabled, got $events", events.isEmpty())
        } finally {
            app.linkpoint.core.diagnostics.CoreTrace.bridge = prevBridge
        }
    }

    @Test
    fun glesPostPassTelemetryForwardsBloomClampFogFlagsAndSkipFrameCounters() {
        val postPass = GlesPostPassTelemetrySnapshot()
        postPass.update(
            usePostComposite = true,
            toneMapper = ToneMapperCurve.ACES,
            runBloom = true,
            appliedBloomStrength = 0.28f,
            bloomLevels = 4,
            godRaysActive = true,
            godRaysStrength = 0.35f,
            refractionPassActive = true,
            bloomHighlightClamp = 6.5f,
            viewFogEnabled = true,
            viewFogIblColor = true,
        )

        val skipStats = GlesSkipFrameStatsTracker()
        skipStats.recordIdle()
        skipStats.recordIdle()
        skipStats.recordSpurious()
        skipStats.recordDisplayStuffed()
        skipStats.recordReclaimMemory()
        skipStats.recordReclaimMemory()
        skipStats.recordReclaimMemory()

        val pipeline = postPass.toRenderPipelineTelemetry(
            isEs3 = true,
            dynamicResolutionEnabled = true,
            maxRenderScalePercent = 90,
            auroraSkyActive = true,
            shaderVariantsWarmed = 12,
            shaderVariantsScheduled = 16,
            skipFrameIdleCount = skipStats.idleCount,
            skipFrameSpuriousCount = skipStats.spuriousCount,
            skipFrameDisplayStuffedCount = skipStats.displayStuffedCount,
            skipFrameReclaimMemoryCount = skipStats.reclaimMemoryCount,
        )

        assertEquals(6.5f, pipeline.bloomHighlightClamp!!, 1e-4f)
        assertEquals(true, pipeline.viewFogEnabled)
        assertEquals(true, pipeline.viewFogIblColor)
        assertEquals(2L, pipeline.skipFrameIdleCount)
        assertEquals(1L, pipeline.skipFrameSpuriousCount)
        assertEquals(1L, pipeline.skipFrameDisplayStuffedCount)
        assertEquals(3L, pipeline.skipFrameReclaimMemoryCount)

        postPass.reset()
        assertEquals(0f, postPass.bloomHighlightClamp, 1e-4f)
        assertFalse(postPass.viewFogEnabled)
        assertFalse(postPass.viewFogIblColor)
    }

    @Test
    fun filamentDrawLoadAccumulatorSumsAllRenderPassesAndClampsNegatives() {
        val acc = FilamentDrawLoadAccumulator()
        val res = acc.populate(
            primAndAvatarDrawCalls = 40,
            primAndAvatarTriangles = 12_000,
            terrainDrawCalls = 8,
            terrainTriangles = 16_384,
            skyAndWaterDrawCalls = 4,
            skyAndWaterTriangles = 1_200,
            particleDrawCalls = 3,
            particleTriangles = 600,
            hudDrawCalls = 5,
            hudTriangles = 420,
        )
        assertEquals(acc, res)
        assertEquals(60, acc.drawCalls)
        assertEquals(30_604, acc.triangleCount)

        // Overlay slots accumulate into total drawCalls and triangleCount.
        val withOverlays = acc.populate(
            primAndAvatarDrawCalls = 40,
            primAndAvatarTriangles = 12_000,
            terrainDrawCalls = 8,
            terrainTriangles = 16_384,
            skyAndWaterDrawCalls = 4,
            skyAndWaterTriangles = 1_200,
            particleDrawCalls = 3,
            particleTriangles = 600,
            hudDrawCalls = 5,
            hudTriangles = 420,
            overlayDrawCalls = 9,
            overlayTriangles = 750,
        )
        assertEquals(acc, withOverlays)
        assertEquals(69, acc.drawCalls)
        assertEquals(31_354, acc.triangleCount)

        // Negative values must be clamped to 0 rather than reducing totals.
        val _ = acc.populate(
            primAndAvatarDrawCalls = 10,
            primAndAvatarTriangles = 500,
            terrainDrawCalls = -2,
            terrainTriangles = -100,
            overlayDrawCalls = -4,
            overlayTriangles = -250,
        )
        assertEquals(10, acc.drawCalls)
        assertEquals(500, acc.triangleCount)
    }

    @Test
    fun gpuMemoryBreakdownIncludesPboStagingBytesAndClampsNegatives() {
        val breakdown = GlesGpuMemoryBreakdown()
        val withPbo = GlesGpuMemoryBreakdown.populate(
            out = breakdown,
            cachedTextureBytes = 1_000_000L,
            mediaTextureBytes = 250_000L,
            sharedGeometryCacheBytes = 100_000L,
            ownedDrawnGeometryBytes = 0L,
            environmentGeometryBytes = 0L,
            waterPrimGeometryBytes = 0L,
            parcelOverlayGeometryBytes = 0L,
            hudGeometryBytes = 0L,
            shadowTargetBytes = 0L,
            postTargetBytes = 0L,
            waterReflectionTargetBytes = 0L,
            pboStagingBytes = 524_288L,
        )
        assertEquals(1_774_288L, withPbo.textureBytes)
        assertEquals(1_874_288L, withPbo.totalBytes)

        val withNegativePbo = GlesGpuMemoryBreakdown.populate(
            out = breakdown,
            cachedTextureBytes = 1_000_000L,
            mediaTextureBytes = 0L,
            sharedGeometryCacheBytes = 0L,
            ownedDrawnGeometryBytes = 0L,
            environmentGeometryBytes = 0L,
            waterPrimGeometryBytes = 0L,
            parcelOverlayGeometryBytes = 0L,
            hudGeometryBytes = 0L,
            shadowTargetBytes = 0L,
            postTargetBytes = 0L,
            waterReflectionTargetBytes = 0L,
            pboStagingBytes = -4096L,
        )
        assertEquals(1_000_000L, withNegativePbo.textureBytes)
        assertEquals(1_000_000L, withNegativePbo.totalBytes)
    }

    @Test
    fun buildGles1HzWorldStatsPublishesPboStagingBytesAndUploadFallbackCounters() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = ViewerSession(stubHttp, scope)
            val texFetcher = TextureFetcher(stubHttp, scope, { null })
            val frameTelemetry = FramePacingTelemetry()
            val framePacing = SharedFramePacingCoordinator()

            val stats = buildGles1HzWorldStats(
                currentStats = WorldStats(),
                frameCount = 60,
                avgFrameMs = 16.6f,
                nowNanos = 1_000_000_000L,
                engineLabel = "GLES 3.0",
                effectiveBatterySaver = false,
                maxRenderScalePercent = 100,
                vsyncStatus = "Adapt 60Hz",
                targetFps = 60,
                frameTelemetry = frameTelemetry,
                framePacing = framePacing,
                powerState = DevicePowerState(),
                session = session,
                textureFetcher = texFetcher,
                pboStagingBytes = 786_432L,
                pboUploadCount = 42L,
                pboCpuFallbackCount = 3L,
            )

            assertEquals(786_432L, stats.pboStagingBytes)
            assertEquals(42L, stats.pboUploadCount)
            assertEquals(3L, stats.pboCpuFallbackCount)

            // Negative inputs clamp to 0L and omitted args default to 0L.
            val defaultStats = buildGles1HzWorldStats(
                currentStats = stats,
                frameCount = 60,
                avgFrameMs = 16.6f,
                nowNanos = 2_000_000_000L,
                engineLabel = "GLES 2.0",
                effectiveBatterySaver = false,
                maxRenderScalePercent = 100,
                vsyncStatus = "Adapt 60Hz",
                targetFps = 60,
                frameTelemetry = frameTelemetry,
                framePacing = framePacing,
                powerState = DevicePowerState(),
                session = session,
                textureFetcher = texFetcher,
            )
            assertEquals(0L, defaultStats.pboStagingBytes)
            assertEquals(0L, defaultStats.pboUploadCount)
            assertEquals(0L, defaultStats.pboCpuFallbackCount)
        } finally {
            scope.cancel()
        }
    }

    @Test(timeout = 10_000L)
    fun toRenderPipelineTelemetryPropagatesPboCountersDefaultsAndClampsNegatives() {
        val snapshot = GlesPostPassTelemetrySnapshot()

        val active = snapshot.toRenderPipelineTelemetry(
            isEs3 = true,
            dynamicResolutionEnabled = false,
            maxRenderScalePercent = 100,
            auroraSkyActive = false,
            pboStagingBytes = 1_048_576L,
            pboUploadCount = 31L,
            pboCpuFallbackCount = 2L,
        )
        assertEquals("OpenGL ES 3.0", active.backendLabel)
        assertEquals(1_048_576L, active.pboStagingBytes)
        assertEquals(31L, active.pboUploadCount)
        assertEquals(2L, active.pboCpuFallbackCount)

        val defaulted = snapshot.toRenderPipelineTelemetry(
            isEs3 = false,
            dynamicResolutionEnabled = false,
            maxRenderScalePercent = 100,
            auroraSkyActive = false,
        )
        assertEquals("OpenGL ES 2.0", defaulted.backendLabel)
        assertEquals(0L, defaulted.pboStagingBytes)
        assertEquals(0L, defaulted.pboUploadCount)
        assertEquals(0L, defaulted.pboCpuFallbackCount)

        val clamped = snapshot.toRenderPipelineTelemetry(
            isEs3 = true,
            dynamicResolutionEnabled = false,
            maxRenderScalePercent = 100,
            auroraSkyActive = false,
            pboStagingBytes = -512L,
            pboUploadCount = -9L,
            pboCpuFallbackCount = -3L,
        )
        assertEquals(0L, clamped.pboStagingBytes)
        assertEquals(0L, clamped.pboUploadCount)
        assertEquals(0L, clamped.pboCpuFallbackCount)
    }

    @Test(timeout = 10_000L)
    fun buildGles1HzWorldStatsFallbackMatchesFilamentBytesToMbRoundingAcrossAllFourBuckets() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = ViewerSession(stubHttp, scope)
            val texFetcher = TextureFetcher(stubHttp, scope, { null })
            val frameTelemetry = FramePacingTelemetry()
            val framePacing = SharedFramePacingCoordinator()

            val breakdown = GpuMemoryBreakdown().update(
                textureBytes = 1_600_000L, // 1.526 MiB -> rounds to 2 MB
                geometryBytes = 1_500_000L, // 1.431 MiB -> rounds to 1 MB
                passBufferBytes = 600_000L, // 0.572 MiB -> rounds to 1 MB
            )
            // Total = 3_700_000L -> 3.529 MiB -> rounds to 4 MB.
            val fallbackStats = buildGles1HzWorldStats(
                currentStats = WorldStats(),
                frameCount = 60,
                avgFrameMs = 16.6f,
                nowNanos = 1_000_000_000L,
                engineLabel = "GLES 3.0",
                effectiveBatterySaver = false,
                maxRenderScalePercent = 100,
                vsyncStatus = "Adapt 60Hz",
                targetFps = 60,
                frameTelemetry = frameTelemetry,
                framePacing = framePacing,
                powerState = DevicePowerState(),
                session = session,
                textureFetcher = texFetcher,
                texBytesUsed = breakdown.textureBytes,
                gpuMemoryBreakdown = breakdown,
            )
            assertEquals(FramePacingTelemetry.bytesToMb(breakdown.totalBytes), fallbackStats.trackedGpuMemoryMb)
            assertEquals(4, fallbackStats.trackedGpuMemoryMb)
            assertEquals(4, fallbackStats.vramUsedMb)
            assertEquals(2, fallbackStats.textureMemoryMb)
            assertEquals(1, fallbackStats.geometryMemoryMb)
            assertEquals(1, fallbackStats.shadowBufferMemoryMb)

            // Legacy callers omitting gpuMemoryBreakdown still round texBytesUsed with bytesToMb (not truncate).
            val legacyStats = buildGles1HzWorldStats(
                currentStats = WorldStats(),
                frameCount = 60,
                avgFrameMs = 16.6f,
                nowNanos = 2_000_000_000L,
                engineLabel = "GLES 3.0",
                effectiveBatterySaver = false,
                maxRenderScalePercent = 100,
                vsyncStatus = "Adapt 60Hz",
                targetFps = 60,
                frameTelemetry = frameTelemetry,
                framePacing = framePacing,
                powerState = DevicePowerState(),
                session = session,
                textureFetcher = texFetcher,
                texBytesUsed = 1_600_000L,
            )
            assertEquals(2, legacyStats.trackedGpuMemoryMb)
            assertEquals(2, legacyStats.vramUsedMb)
            assertEquals(0, legacyStats.textureMemoryMb)
            assertEquals(0, legacyStats.geometryMemoryMb)
            assertEquals(0, legacyStats.shadowBufferMemoryMb)

            // When FramePacingTelemetry already has a sampled snapshot (> 0 MB), snapshot values take precedence.
            frameTelemetry.recordGpuMemory(
                textureBytes = 10L * 1024L * 1024L,
                geometryBytes = 5L * 1024L * 1024L,
                shadowBufferBytes = 3L * 1024L * 1024L,
            )
            val sampledStats = buildGles1HzWorldStats(
                currentStats = WorldStats(),
                frameCount = 60,
                avgFrameMs = 16.6f,
                nowNanos = 3_000_000_000L,
                engineLabel = "GLES 3.0",
                effectiveBatterySaver = false,
                maxRenderScalePercent = 100,
                vsyncStatus = "Adapt 60Hz",
                targetFps = 60,
                frameTelemetry = frameTelemetry,
                framePacing = framePacing,
                powerState = DevicePowerState(),
                session = session,
                textureFetcher = texFetcher,
                texBytesUsed = breakdown.textureBytes,
                gpuMemoryBreakdown = breakdown,
            )
            assertEquals(18, sampledStats.trackedGpuMemoryMb)
            assertEquals(18, sampledStats.vramUsedMb)
            assertEquals(10, sampledStats.textureMemoryMb)
            assertEquals(5, sampledStats.geometryMemoryMb)
            assertEquals(3, sampledStats.shadowBufferMemoryMb)
        } finally {
            scope.cancel()
        }
    }

    @Test(timeout = 10_000L)
    fun postBloomDrawGodRaysCountsHalfResAndCompositeQuadsWithoutDoubleCounting() {
        var drawArrayCalls = 0
        val pass = GlesPostBloomPass(
            isEs3 = true,
            glBindFramebuffer = { _, _ -> },
            glViewport = { _, _, _, _ -> },
            glActiveTexture = { _ -> },
            glBindTexture = { _, _ -> },
            glUniform1i = { _, _ -> },
            glUniform1f = { _, _ -> },
            glDrawArrays = { _, _, _ -> drawArrayCalls++ },
            glEnable = { _ -> },
            glDisable = { _ -> },
            glDepthMask = { _ -> },
        )
        fun setPassField(name: String, value: Any) {
            GlesPostBloomPass::class.java.getDeclaredField(name).apply {
                isAccessible = true
                set(pass, value)
            }
        }
        setPassField("quadVbo", 1)
        setPassField("sceneFbo", 2)
        setPassField("activeOffscreen", true)
        setPassField("fboWidth", 640)
        setPassField("fboHeight", 360)
        setPassField("godRaysFboAllocated", true)
        setPassField("godRaysFbo", 3)
        setPassField("godRaysTex", 4)
        setPassField("godRaysWidth", 320)
        setPassField("godRaysHeight", 180)

        val program = GlesProgram(
            id = GlesShaderProgramId.GOD_RAYS,
            handle = 17,
            glslVersionLabel = "300 es",
            maxBones = 0,
        )
        val frame = AuroraAtmosphereFrame(
            godRaysStrength = 0.75f,
            sunScreenU = 0.5f,
            sunScreenV = 0.5f,
            godRaysColor = floatArrayOf(1f, 0.95f, 0.85f),
            lightIsSun = true,
            sunAlignment = 0.9f,
            auroraStrength = 0f,
            auroraPhase = 0f,
            auroraPrimaryColor = floatArrayOf(0f, 1f, 0.5f),
            auroraSecondaryColor = floatArrayOf(0.5f, 0f, 1f),
            fogDensity = 0f,
            fogHeightFalloff = 0f,
            fogHorizonColor = floatArrayOf(0.5f, 0.6f, 0.7f),
            fogInscatterColor = floatArrayOf(1f, 0.9f, 0.8f),
            fogInscatterPower = 4f,
            underwater = false,
            bloomEnabled = false,
            bloomStrength = 0f,
            bloomThreshold = 1f,
            exposure = 1f,
        )
        val counters = GlesFrameCounters()

        // Half-res raymarch + additive composite = 2 quads (4 triangles).
        val drewHalfRes = pass.drawGodRays(
            program = program,
            frame = frame,
            timeSeconds = 1f,
            aspect = 16f / 9f,
            counters = counters,
            allowHalfRes = true,
        )
        assertTrue(drewHalfRes)
        assertEquals(2, drawArrayCalls)
        assertEquals(2, counters.drawCalls)
        assertEquals(4, counters.triangleCount)

        // Single-pass fallback = 1 quad (2 triangles).
        drawArrayCalls = 0
        counters.reset()
        val drewFullRes = pass.drawGodRays(
            program = program,
            frame = frame,
            timeSeconds = 1f,
            aspect = 16f / 9f,
            counters = counters,
            allowHalfRes = false,
        )
        assertTrue(drewFullRes)
        assertEquals(1, drawArrayCalls)
        assertEquals(1, counters.drawCalls)
        assertEquals(2, counters.triangleCount)
    }

    @Test(timeout = 10_000L)
    fun localProbeGgxPrefilterCountsOnlyExecutedFacesWithCompleteFramebuffers() {
        val nextId = AtomicInteger(100)
        var failCheckAtCall = Int.MAX_VALUE
        var checkCalls = 0
        val gl = GlesOffscreenGlHooks(
            glGenFramebuffers = { count, arr, offset ->
                for (i in 0 until count) arr[offset + i] = nextId.getAndIncrement()
            },
            glGenRenderbuffers = { count, arr, offset ->
                for (i in 0 until count) arr[offset + i] = nextId.getAndIncrement()
            },
            glGenTextures = { count, arr, offset ->
                for (i in 0 until count) arr[offset + i] = nextId.getAndIncrement()
            },
            glCheckFramebufferStatus = { _ ->
                checkCalls++
                if (checkCalls >= failCheckAtCall) {
                    GLES20.GL_FRAMEBUFFER_INCOMPLETE_ATTACHMENT
                } else {
                    GLES20.GL_FRAMEBUFFER_COMPLETE
                }
            },
            glBindFramebuffer = { _, _ -> },
            glBindRenderbuffer = { _, _ -> },
            glRenderbufferStorage = { _, _, _, _ -> },
            glFramebufferRenderbuffer = { _, _, _, _ -> },
            glFramebufferTexture2D = { _, _, _, _, _ -> },
            glViewport = { _, _, _, _ -> },
            glActiveTexture = { _ -> },
            glBindTexture = { _, _ -> },
            glTexParameteri = { _, _, _ -> },
            glTexImage2D = { _, _, _, _, _, _, _, _, _ -> },
            glGenerateMipmap = { _ -> },
            glDeleteFramebuffers = { _, _, _ -> },
            glDeleteRenderbuffers = { _, _, _ -> },
            glDeleteTextures = { _, _, _ -> },
            glInvalidateFramebuffer = { _, _ -> },
            glGetError = { GLES20.GL_NO_ERROR },
        )

        var ensureReadyResult = true
        val prefilter = object : GlesLocalProbeCapturePass.GlesCubemapGgxPrefilterRenderer {
            override fun ensureReady(): Boolean = ensureReadyResult
            override fun drawFace(sourceCubemapTex: Int, faceIndex: Int, roughness: Float, sourceSize: Float) = Unit
            override fun resetAfterContextLoss() = Unit
            override fun destroy() = Unit
        }
        val pass = GlesLocalProbeCapturePass(
            isEs3 = true,
            enableGgxPrefilter = true,
            gl = gl,
            prefilterRenderer = prefilter,
        )
        val probe = ReflectionProbeParams(
            ambiance = 1f,
            clipDistance = 0.5f,
        )
        val center = Vec3(10f, 20f, 25f)
        val mainCounters = GlesFrameCounters()
        val offscreenCounters = GlesFrameCounters()

        // Capture all 6 faces first (no prefilter draws yet).
        for (face in 0 until 6) {
            val _ = pass.stepAndRender(
                probeLocalId = 77L,
                probeCenter = center,
                probe = probe,
                structuralVersion = 1L,
                cameraNear = 0.25f,
                cameraFar = 256f,
                moderateLoad = false,
                allowCapture = true,
                allowDynamicRecapture = false,
                wantHdrColorTarget = true,
                restoreFbo = 0,
                restoreViewportX = 0,
                restoreViewportY = 0,
                restoreWidth = 640,
                restoreHeight = 360,
                counters = offscreenCounters,
            ) { _, _, _ -> }
        }
        assertEquals(0, mainCounters.drawCalls)
        assertEquals(0, offscreenCounters.drawCalls)

        // Mip 0: all 6 faces complete -> 6 draw calls, 6 triangles on offscreenCounters only.
        val _ = pass.stepAndRender(
            probeLocalId = 77L,
            probeCenter = center,
            probe = probe,
            structuralVersion = 1L,
            cameraNear = 0.25f,
            cameraFar = 256f,
            moderateLoad = false,
            allowCapture = true,
            allowDynamicRecapture = false,
            wantHdrColorTarget = true,
            restoreFbo = 0,
            restoreViewportX = 0,
            restoreViewportY = 0,
            restoreWidth = 640,
            restoreHeight = 360,
            counters = offscreenCounters,
        ) { _, _, _ -> }
        assertEquals(0, mainCounters.drawCalls)
        assertEquals(6, offscreenCounters.drawCalls)
        assertEquals(6, offscreenCounters.triangleCount)

        // Mip 1: framebuffer incomplete on the 3rd face -> only the 2 executed faces are counted.
        offscreenCounters.reset()
        checkCalls = 0
        failCheckAtCall = 3
        val _ = pass.stepAndRender(
            probeLocalId = 77L,
            probeCenter = center,
            probe = probe,
            structuralVersion = 1L,
            cameraNear = 0.25f,
            cameraFar = 256f,
            moderateLoad = false,
            allowCapture = true,
            allowDynamicRecapture = false,
            wantHdrColorTarget = true,
            restoreFbo = 0,
            restoreViewportX = 0,
            restoreViewportY = 0,
            restoreWidth = 640,
            restoreHeight = 360,
            counters = offscreenCounters,
        ) { _, _, _ -> }
        assertEquals(2, offscreenCounters.drawCalls)
        assertEquals(2, offscreenCounters.triangleCount)

        // Unready prefilter renderer records 0 draws.
        offscreenCounters.reset()
        ensureReadyResult = false
        failCheckAtCall = Int.MAX_VALUE
        val unreadyPass = GlesLocalProbeCapturePass(
            isEs3 = true,
            enableGgxPrefilter = true,
            gl = gl,
            prefilterRenderer = prefilter,
        )
        for (step in 0 until 7) {
            val _ = unreadyPass.stepAndRender(
                probeLocalId = 88L,
                probeCenter = center,
                probe = probe,
                structuralVersion = 1L,
                cameraNear = 0.25f,
                cameraFar = 256f,
                moderateLoad = false,
                allowCapture = true,
                allowDynamicRecapture = false,
                wantHdrColorTarget = true,
                restoreFbo = 0,
                restoreViewportX = 0,
                restoreViewportY = 0,
                restoreWidth = 640,
                restoreHeight = 360,
                counters = offscreenCounters,
            ) { _, _, _ -> }
        }
        assertEquals(0, offscreenCounters.drawCalls)
        assertEquals(0, offscreenCounters.triangleCount)
    }

    @Test
    fun reportGlesFramePacingAndBuild1HzStatsForwardOffscreenCountersAndCulledExactScope() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = ViewerSession(stubHttp, scope)
            val texFetcher = TextureFetcher(stubHttp, scope, { null })
            val framePacing = SharedFramePacingCoordinator()
            val frameTelemetry = FramePacingTelemetry(
                drawTelemetryScope = FramePerformanceTelemetry.DRAW_SCOPE_CULLED_EXACT,
            )
            val adpfController = RenderPerformanceHintController(
                sdkInt = 35,
                sessionFactory = { _, _ -> null },
                tidProvider = { 1234 },
            )
            val mainCounters = GlesFrameCounters()
            val offscreenCounters = GlesFrameCounters()

            // Main pass: 2 draws (24 + 12 = 36 tris)
            mainCounters.recordIndexedTriangles(72)
            mainCounters.recordIndexedTriangles(36)
            // Offscreen pass (shadows + mirror + water reflection): 3 draws (120 + 60 + 18 = 198 tris)
            offscreenCounters.recordIndexedTriangles(360)
            offscreenCounters.recordIndexedTriangles(180)
            offscreenCounters.recordIndexedTriangles(54)

            val _ = reportGlesFramePacingAndAdpf(
                framePacing = framePacing,
                frameTelemetry = frameTelemetry,
                performanceHintController = adpfController,
                frameTimeNanos = 1_000_000_000L,
                workStartNanos = 994_000_000L,
                workNanos = 6_000_000L,
                swapWaitNanos = 1_000_000L,
                measuredGpuExecutionNanos = 4_000_000L,
                batterySaverEnabled = false,
                telemetry = DisplayPowerTelemetry(),
                capturingCubemap = false,
                decision = framePacing.currentVSyncDecision,
                appliedSwapInterval = 1,
                syncNanos = 1_000_000L,
                avatarSkinNanos = 500_000L,
                uiNanos = 500_000L,
                drawCalls = mainCounters.drawCalls,
                triangleCount = mainCounters.triangleCount,
                textureBytes = 0L,
                geometryBytes = 0L,
                shadowBufferBytes = 0L,
                offscreenDrawCalls = offscreenCounters.drawCalls,
                offscreenTriangleCount = offscreenCounters.triangleCount,
            )

            val stats = buildGles1HzWorldStats(
                currentStats = WorldStats(),
                frameCount = 60,
                avgFrameMs = 16.6f,
                nowNanos = 1_000_000_000L,
                engineLabel = "GLES 3.0",
                effectiveBatterySaver = false,
                maxRenderScalePercent = 100,
                vsyncStatus = "Adapt 60Hz",
                targetFps = 60,
                frameTelemetry = frameTelemetry,
                framePacing = framePacing,
                powerState = DevicePowerState(),
                session = session,
                textureFetcher = texFetcher,
            )

            assertEquals(2, stats.mainPassDrawCalls)
            assertEquals(36, stats.mainPassTriangleCount)
            assertEquals(3, stats.offscreenDrawCalls)
            assertEquals(198, stats.offscreenTriangleCount)
            assertEquals(5, stats.drawCalls)
            assertEquals(234, stats.triangleCount)
            assertEquals(FramePerformanceTelemetry.DRAW_SCOPE_CULLED_EXACT, stats.drawTelemetryScope)
        } finally {
            scope.cancel()
        }
    }
}

package app.linkpoint.viewer.world

import android.opengl.GLES20
import app.linkpoint.core.scene.FilamentDepthOfFieldPlan
import app.linkpoint.core.scene.FilamentDofFilter
import app.linkpoint.core.scene.FilamentPostProcessPlan
import app.linkpoint.core.scene.FilamentQualityLevel
import app.linkpoint.core.scene.FilamentTaaQualityPlan
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.terrain.Heightmap
import app.linkpoint.viewer.world.gles.GlesArrayGhostOverlayRenderer
import app.linkpoint.viewer.world.gles.GlesMeshBuffer
import app.linkpoint.viewer.world.gles.GlesPhysicsOverlayPlanCache
import app.linkpoint.viewer.world.gles.GlesPhysicsOverlayRenderer
import app.linkpoint.viewer.world.gles.GlesUniformBuffers
import app.linkpoint.viewer.world.gles.GlesWorldRenderer
import app.linkpoint.viewer.world.gles.computeGpuMemoryBreakdown
import app.linkpoint.viewer.world.shared.FilamentVertexLayout
import app.linkpoint.viewer.world.shared.GpuMemoryBreakdown
import com.google.android.filament.Engine
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderTarget
import com.google.android.filament.Scene
import com.google.android.filament.Texture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import sun.misc.Unsafe
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

class FilamentGpuMemoryAccountingTest {

    private fun unsafeInstance(): Unsafe {
        val field = Unsafe::class.java.getDeclaredField("theUnsafe")
        field.isAccessible = true
        return field.get(null) as Unsafe
    }

    private fun setField(target: Any, fieldName: String, value: Any?) {
        var cls: Class<*>? = target.javaClass
        while (cls != null) {
            try {
                val field = cls.getDeclaredField(fieldName)
                field.isAccessible = true
                field.set(target, value)
                return
            } catch (_: NoSuchFieldException) {
                cls = cls.superclass
            }
        }
        error("Field '$fieldName' not found on ${target.javaClass.name}")
    }

    private fun sampleQualityPostProfile(
        hdrQuality: FilamentQualityLevel = FilamentQualityLevel.MEDIUM,
        taaEnabled: Boolean = false,
        taaMotionVectorsEnabled: Boolean = false,
        ssaoEnabled: Boolean = false,
        ssaoResolution: Float = 0.5f,
        ssrEnabled: Boolean = false,
    ): WorldRenderOptimization.QualityPostOptionsProfile = WorldRenderOptimization.QualityPostOptionsProfile(
        fxaaEnabled = false,
        taaEnabled = taaEnabled,
        msaaSampleCount = 1,
        ssaoQuality = SsaoQuality.LOW,
        ssaoEnabled = ssaoEnabled,
        ssaoResolution = ssaoResolution,
        ssaoRadius = 0.3f,
        ssaoIntensity = 1.0f,
        ssaoBilateralThreshold = 0.05f,
        ssrEnabled = ssrEnabled,
        ssrThickness = 0.1f,
        ssrBias = 0.01f,
        ssrMaxDistance = 3.0f,
        ssrStride = 2.0f,
        requiresPostProcessing = true,
        taaMotionVectorsEnabled = taaMotionVectorsEnabled,
        hdrColorBufferQuality = hdrQuality,
    )

    private fun samplePostPlan(
        postEnabled: Boolean = true,
        bloomEnabled: Boolean = true,
        bloomResolution: Int = 360,
        bloomLevels: Int = 4,
    ): FilamentPostProcessPlan = FilamentPostProcessPlan(
        postProcessingEnabled = postEnabled,
        bloomEnabled = bloomEnabled,
        bloomStrength = 0.1f,
        bloomResolution = bloomResolution,
        bloomLevels = bloomLevels,
        bloomThreshold = true,
        bloomHighlightClamp = 10f,
        bloomAnamorphism = 1f,
        bloomLensFlare = false,
        bloomAdditive = true,
        toneMappingLabel = "ACES",
    )

    private fun sampleDofPlan(
        enabled: Boolean = true,
        nativeResolution: Boolean = false,
    ): FilamentDepthOfFieldPlan = FilamentDepthOfFieldPlan(
        enabled = enabled,
        cocScale = 1.0f,
        filter = FilamentDofFilter.NONE,
        nativeResolution = nativeResolution,
        foregroundRingCount = 3,
        backgroundRingCount = 3,
        fastGatherRingCount = 3,
        maxForegroundCoc = 16,
        maxBackgroundCoc = 16,
    )

    private fun sampleSsaoOptions(
        enabled: Boolean = true,
        resolution: Float = 0.5f,
    ): ResolvedWorldViewSsaoOptions = ResolvedWorldViewSsaoOptions(
        enabled = enabled,
        resolution = resolution,
        radius = 0.3f,
        intensity = 1.0f,
        bilateralThreshold = 0.05f,
        quality = FilamentQualityLevel.MEDIUM,
        upsampling = FilamentQualityLevel.LOW,
        bentNormals = false,
        ssctEnabled = false,
    )

    @Test
    fun returnsZeroWhenPostProcessingDisabledOrViewportNonPositive() {
        // Zero and negative viewports always return 0 even when post-processing is enabled.
        assertEquals(
            0L,
            estimateFilamentPostTargetBytes(
                viewportWidth = 0,
                viewportHeight = 720,
                postProcessingEnabled = true,
            ),
        )
        assertEquals(
            0L,
            estimateFilamentPostTargetBytes(
                viewportWidth = 1280,
                viewportHeight = 0,
                postProcessingEnabled = true,
            ),
        )
        assertEquals(
            0L,
            estimateFilamentPostTargetBytes(
                viewportWidth = -1280,
                viewportHeight = 720,
                postProcessingEnabled = true,
            ),
        )

        // Disabled post-processing returns 0 even when individual effect flags are set.
        assertEquals(
            0L,
            estimateFilamentPostTargetBytes(
                viewportWidth = 1280,
                viewportHeight = 720,
                postProcessingEnabled = false,
                postProcessPlan = samplePostPlan(postEnabled = true, bloomEnabled = true),
                bloomEnabled = true,
                dofEnabled = true,
                dofPlan = sampleDofPlan(enabled = true),
                resolvedTaaOptions = FilamentTaaQualityPlan(enabled = true),
                resolvedSsaoOptions = sampleSsaoOptions(enabled = true),
                qualityPostOptions = sampleQualityPostProfile(ssrEnabled = true),
            ),
        )
    }

    @Test
    fun dynamicResolutionScalingAdjustsPostTargetBytes() {
        val fullBytes = estimateFilamentPostTargetBytes(
            viewportWidth = 1280,
            viewportHeight = 720,
            maxRenderScalePercent = 50,
            dynamicResolutionEnabled = false,
            postProcessingEnabled = true,
        )
        val scaledBytes = estimateFilamentPostTargetBytes(
            viewportWidth = 1280,
            viewportHeight = 720,
            maxRenderScalePercent = 50,
            dynamicResolutionEnabled = true,
            postProcessingEnabled = true,
        )

        // Full 1280x720: HDR color (4 Bpp) + scene depth (4 Bpp) = 8 Bpp.
        assertEquals(1280L * 720L * 8L, fullBytes)
        // 50% scale -> 640x360 = 25% of pixel area.
        assertEquals(640L * 360L * 8L, scaledBytes)
        assertEquals(fullBytes / 4L, scaledBytes)
    }

    @Test
    fun individualPostProcessTogglesAddExpectedTargetBytes() {
        val w = 1280
        val h = 720
        val fullPixels = w.toLong() * h.toLong()
        val halfPixels = (w / 2L) * (h / 2L)

        // Base: HDR color (4 Bpp) + scene depth (4 Bpp).
        val baseBytes = estimateFilamentPostTargetBytes(
            viewportWidth = w,
            viewportHeight = h,
            postProcessingEnabled = true,
        )
        assertEquals(fullPixels * 8L, baseBytes)

        // HIGH HDR precision switches HDR color buffer from 4 Bpp to 8 Bpp.
        val highHdrBytes = estimateFilamentPostTargetBytes(
            viewportWidth = w,
            viewportHeight = h,
            postProcessingEnabled = true,
            qualityPostOptions = sampleQualityPostProfile(hdrQuality = FilamentQualityLevel.HIGH),
        )
        assertEquals(fullPixels * 12L, highHdrBytes)

        // Bloom mip pyramid: short edge 360 -> 640x360, 320x180, 160x90, 80x45 at 4 Bpp.
        val expectedBloomPixels = 640L * 360L + 320L * 180L + 160L * 90L + 80L * 45L
        val bloomBytes = estimateFilamentPostTargetBytes(
            viewportWidth = w,
            viewportHeight = h,
            postProcessingEnabled = true,
            postProcessPlan = samplePostPlan(bloomEnabled = true, bloomResolution = 360, bloomLevels = 4),
            bloomEnabled = true,
        )
        assertEquals(baseBytes + expectedBloomPixels * 4L, bloomBytes)

        // DoF half-res (2 targets at 4 Bpp) vs native-res (2 full-res targets at 4 Bpp).
        val dofHalfBytes = estimateFilamentPostTargetBytes(
            viewportWidth = w,
            viewportHeight = h,
            postProcessingEnabled = true,
            dofEnabled = true,
            dofPlan = sampleDofPlan(enabled = true, nativeResolution = false),
        )
        assertEquals(baseBytes + halfPixels * 4L * 2L, dofHalfBytes)

        val dofNativeBytes = estimateFilamentPostTargetBytes(
            viewportWidth = w,
            viewportHeight = h,
            postProcessingEnabled = true,
            dofEnabled = true,
            dofPlan = sampleDofPlan(enabled = true, nativeResolution = true),
        )
        assertEquals(baseBytes + fullPixels * 4L * 2L, dofNativeBytes)

        // TAA: history color buffer (4 Bpp) + optional motion vectors (4 Bpp).
        val taaBytes = estimateFilamentPostTargetBytes(
            viewportWidth = w,
            viewportHeight = h,
            postProcessingEnabled = true,
            resolvedTaaOptions = FilamentTaaQualityPlan(enabled = true),
        )
        assertEquals(baseBytes + fullPixels * 4L, taaBytes)

        val taaWithMotionVectorsBytes = estimateFilamentPostTargetBytes(
            viewportWidth = w,
            viewportHeight = h,
            postProcessingEnabled = true,
            resolvedTaaOptions = FilamentTaaQualityPlan(enabled = true),
            qualityPostOptions = sampleQualityPostProfile(taaEnabled = true, taaMotionVectorsEnabled = true),
        )
        assertEquals(baseBytes + fullPixels * 8L, taaWithMotionVectorsBytes)

        // SSAO: 2 RGBA8 targets at half-res (0.5f) vs full-res (1.0f).
        val ssaoHalfBytes = estimateFilamentPostTargetBytes(
            viewportWidth = w,
            viewportHeight = h,
            postProcessingEnabled = true,
            resolvedSsaoOptions = sampleSsaoOptions(enabled = true, resolution = 0.5f),
        )
        assertEquals(baseBytes + halfPixels * 4L * 2L, ssaoHalfBytes)

        val ssaoFullBytes = estimateFilamentPostTargetBytes(
            viewportWidth = w,
            viewportHeight = h,
            postProcessingEnabled = true,
            resolvedSsaoOptions = sampleSsaoOptions(enabled = true, resolution = 1.0f),
        )
        assertEquals(baseBytes + fullPixels * 4L * 2L, ssaoFullBytes)

        // SSR: half-res reflection color target at HDR Bpp (4 Bpp).
        val ssrBytes = estimateFilamentPostTargetBytes(
            viewportWidth = w,
            viewportHeight = h,
            postProcessingEnabled = true,
            qualityPostOptions = sampleQualityPostProfile(ssrEnabled = true),
        )
        assertEquals(baseBytes + halfPixels * 4L, ssrBytes)
    }

    @Test
    fun unsafeAllocateInstanceFixtureIsNullSafeAndGatesPassBuffers() {
        val unsafe = unsafeInstance()
        val renderer = unsafe.allocateInstance(WorldRenderer::class.java) as WorldRenderer
        val breakdown = GpuMemoryBreakdown()

        // Completely uninitialized Unsafe fixture must not throw and must report 0 bytes.
        assertEquals(0L, renderer.estimateFilamentPostTargetBytes())
        assertEquals(0L, renderer.computeGpuMemoryBreakdown(breakdown).passBufferBytes)

        // Configure viewport and post-processing state on the Unsafe fixture.
        setField(renderer, "viewportWidth", 1280)
        setField(renderer, "viewportHeight", 720)
        setField(renderer, "appliedPostProcessingEnabled", true)
        setField(renderer, "appliedBloomEnabled", true)
        setField(renderer, "appliedPostProcessPlan", samplePostPlan(bloomResolution = 360, bloomLevels = 4))
        setField(renderer, "appliedDofEnabled", true)
        setField(renderer, "appliedDofPlan", sampleDofPlan(enabled = true, nativeResolution = false))
        setField(renderer, "appliedResolvedTaaOptions", FilamentTaaQualityPlan(enabled = true))
        setField(renderer, "appliedResolvedSsaoOptions", sampleSsaoOptions(enabled = true, resolution = 0.5f))
        setField(renderer, "appliedQualityPostOptions", sampleQualityPostProfile(ssrEnabled = true))

        val estimatedPostBytes = renderer.estimateFilamentPostTargetBytes()
        assertTrue("Expected non-zero Filament post-target bytes", estimatedPostBytes > 1280L * 720L * 8L)

        // computeGpuMemoryBreakdown includes postTargetBytes when includeShadowAndPassBuffers = true.
        val included = renderer.computeGpuMemoryBreakdown(breakdown, includeShadowAndPassBuffers = true)
        assertEquals(estimatedPostBytes, included.passBufferBytes)
        assertEquals(estimatedPostBytes, included.totalBytes)

        // computeGpuMemoryBreakdown excludes postTargetBytes when includeShadowAndPassBuffers = false.
        val excluded = renderer.computeGpuMemoryBreakdown(breakdown, includeShadowAndPassBuffers = false)
        assertEquals(0L, excluded.passBufferBytes)
        assertEquals(0L, excluded.totalBytes)
    }

    private fun createGpuFaceFixture(
        unsafe: Unsafe,
        vertexCount: Int,
        indexCount: Int,
        useUintIndices: Boolean = false,
        wireframeBaseVertex: Int = 0,
        wireframeIndexCount: Int = 0,
        vertexLayout: FilamentVertexLayout = FilamentVertexLayout.FLOAT,
    ): GpuFace {
        val face = unsafe.allocateInstance(GpuFace::class.java) as GpuFace
        setField(face, "vertexCount", vertexCount)
        setField(face, "indexCount", indexCount)
        setField(face, "isGpuSkinned", false)
        setField(face, "useUintIndices", useUintIndices)
        setField(face, "vertexLayout", vertexLayout)
        setField(face, "wireframeBaseVertex", wireframeBaseVertex)
        setField(face, "wireframeIndexCount", wireframeIndexCount)
        // Mark released so destroy(engine) is a safe no-op in pure-JVM tests without native Filament.
        setField(face, "released", AtomicBoolean(true))
        return face
    }

    @Test
    fun physicsOverlayRenderersReportCachedGeometryWireframeAndZeroOnTeardown() {
        val unsafe = unsafeInstance()

        // Uninitialized Unsafe physics overlay renderers must be null-safe and report 0 bytes.
        val filamentOverlay = unsafe.allocateInstance(FilamentPhysicsOverlayRenderer::class.java) as FilamentPhysicsOverlayRenderer
        assertEquals(0L, filamentOverlay.estimatedGeometryBytes)

        val unitBoxFace = createGpuFaceFixture(
            unsafe = unsafe,
            vertexCount = 24,
            indexCount = 36,
            wireframeIndexCount = 24,
        )
        val cachedMeshFace = createGpuFaceFixture(
            unsafe = unsafe,
            vertexCount = 120,
            indexCount = 180,
            useUintIndices = false,
            wireframeBaseVertex = 65_500,
            wireframeIndexCount = 240,
        )
        val filamentCache = LinkedHashMap<Pair<UUID, Boolean>, List<GpuFace>>(4, 0.75f, true)
        filamentCache[UUID(1L, 2L) to true] = listOf(cachedMeshFace)
        setField(filamentOverlay, "unitBoxFace", unitBoxFace)
        setField(filamentOverlay, "meshPhysicsGpuCache", filamentCache)
        setField(filamentOverlay, "activeEntities", ArrayList<Int>())
        setField(filamentOverlay, "activeMaterials", ArrayList<MaterialInstance>())

        val expectedFilamentBytes = unitBoxFace.estimatedGpuBytes() + cachedMeshFace.estimatedGpuBytes()
        assertEquals(expectedFilamentBytes, filamentOverlay.estimatedGeometryBytes)

        val renderer = unsafe.allocateInstance(WorldRenderer::class.java) as WorldRenderer
        val breakdown = GpuMemoryBreakdown()
        // Null physicsOverlayRenderer on Unsafe WorldRenderer returns 0 geometry bytes.
        assertEquals(0L, renderer.computeGpuMemoryBreakdown(breakdown, includeShadowAndPassBuffers = false).geometryBytes)

        setField(renderer, "physicsOverlayRenderer", filamentOverlay)
        val populated = renderer.computeGpuMemoryBreakdown(breakdown, includeShadowAndPassBuffers = false)
        assertEquals(expectedFilamentBytes, populated.geometryBytes)
        assertEquals(expectedFilamentBytes, populated.totalBytes)

        // Clearing GPU resources zeroes reported bytes on both the overlay renderer and WorldRenderer breakdown.
        val engine = unsafe.allocateInstance(Engine::class.java) as Engine
        val scene = unsafe.allocateInstance(Scene::class.java) as Scene
        filamentOverlay.clearGpuResources(engine, scene)
        assertEquals(0L, filamentOverlay.estimatedGeometryBytes)
        assertEquals(0L, renderer.computeGpuMemoryBreakdown(breakdown, includeShadowAndPassBuffers = false).geometryBytes)

        // GLES physics overlay renderer: Unsafe fixture is null-safe, sums unitBoxBuffer + cache, and zeroes on context loss.
        val glesOverlay = unsafe.allocateInstance(GlesPhysicsOverlayRenderer::class.java) as GlesPhysicsOverlayRenderer
        assertEquals(0L, glesOverlay.estimatedGeometryBytes)

        val unitBoxBuffer = GlesMeshBuffer(
            vbo = 1,
            ibo = 2,
            indexCount = 36,
            indexType = GLES20.GL_UNSIGNED_SHORT,
            vertexCount = 24,
            faceIndex = 0,
            isRigged = false,
            boundsCenter = Vec3(0f, 0f, 0f),
            boundsHalfExtents = Vec3(0.5f, 0.5f, 0.5f),
        )
        setField(unitBoxBuffer, "wireframeIndexCount", 24)
        val cachedGlesBuffer = GlesMeshBuffer(
            vbo = 3,
            ibo = 4,
            indexCount = 180,
            indexType = GLES20.GL_UNSIGNED_INT,
            vertexCount = 120,
            faceIndex = 0,
            isRigged = false,
            boundsCenter = Vec3(0f, 0f, 0f),
            boundsHalfExtents = Vec3(1f, 1f, 1f),
        )
        setField(cachedGlesBuffer, "wireframeIndexCount", 240)
        val glesCache = LinkedHashMap<Pair<UUID, Boolean>, List<GlesMeshBuffer>>(4, 0.75f, true)
        glesCache[UUID(3L, 4L) to false] = listOf(cachedGlesBuffer)
        setField(glesOverlay, "unitBoxBuffer", unitBoxBuffer)
        setField(glesOverlay, "meshPhysicsGpuCache", glesCache)
        setField(glesOverlay, "planCache", GlesPhysicsOverlayPlanCache())

        val expectedGlesBytes = unitBoxBuffer.estimatedGpuBytes() + cachedGlesBuffer.estimatedGpuBytes()
        assertEquals(expectedGlesBytes, glesOverlay.estimatedGeometryBytes)

        glesOverlay.resetAfterContextLoss()
        assertEquals(0L, glesOverlay.estimatedGeometryBytes)
    }

    @Test(timeout = 15_000L)
    fun filamentTracksNeighborTerrainsCompositionOverlayDebugMarkersAndZeroesOnTeardown() {
        val unsafe = unsafeInstance()

        // Uninitialized Unsafe fixtures must be null-safe and report 0 bytes.
        val uninitTerrain = unsafe.allocateInstance(TerrainRenderer::class.java) as TerrainRenderer
        assertEquals(0L, uninitTerrain.estimatedGpuTextureBytes)
        val uninitGhostOverlay =
            unsafe.allocateInstance(FilamentArrayGhostOverlayRenderer::class.java) as FilamentArrayGhostOverlayRenderer
        assertEquals(0L, uninitGhostOverlay.estimatedGeometryBytes)

        fun buildTerrainFixture(
            chunkVertexCount: Int,
            chunkIndexCount: Int,
            withComposition: Boolean,
            detailDim: Int = 256,
        ): Pair<TerrainRenderer, Long> {
            val terr = unsafe.allocateInstance(TerrainRenderer::class.java) as TerrainRenderer
            val uploader = TerrainPbrArrayUploader<Texture>(
                dim = detailDim,
                supportsRgba8Mipmaps = true,
                supportsSrgb8A8Mipmaps = true,
                createTexture = { _, _ -> unsafe.allocateInstance(Texture::class.java) as Texture },
                createSrgbTexture = { _, _ -> unsafe.allocateInstance(Texture::class.java) as Texture },
                bindTexture = { _, _ -> },
                uploadSlice = { _, _, _, _, _, _, _, cb -> cb.run() },
                generateMipmaps = {},
                destroyTexture = {},
            )
            uploader.uploadDetailSlice(0, ByteArray(detailDim * detailDim * 4))
            val face = createGpuFaceFixture(
                unsafe = unsafe,
                vertexCount = chunkVertexCount,
                indexCount = chunkIndexCount,
            )
            val faces = arrayOfNulls<GpuFace>(TerrainChunkGrid.CHUNK_COUNT)
            faces[0] = face
            setField(terr, "chunkFaces", faces)
            setField(terr, "pbrArrayUploader", uploader)
            if (withComposition) {
                setField(terr, "composition", unsafe.allocateInstance(Texture::class.java) as Texture)
            }
            return terr to face.estimatedGpuBytes()
        }

        val compTexBytes = Heightmap.SIZE.toLong() * Heightmap.SIZE.toLong()
        assertEquals(65_536L, compTexBytes)

        val (rootTerrain, rootGeomBytes) = buildTerrainFixture(
            chunkVertexCount = 1089,
            chunkIndexCount = 6144,
            withComposition = true,
        )
        val (neighbor1, neighbor1GeomBytes) = buildTerrainFixture(
            chunkVertexCount = 289,
            chunkIndexCount = 1536,
            withComposition = true,
        )
        val (neighbor2, neighbor2GeomBytes) = buildTerrainFixture(
            chunkVertexCount = 289,
            chunkIndexCount = 1536,
            withComposition = false,
        )

        // Single 256px mipmapped 4-layer detail array = 1,398,096 bytes.
        val singleDetailArrayBytes = 1_398_096L
        assertEquals(singleDetailArrayBytes + compTexBytes, rootTerrain.estimatedGpuTextureBytes)
        assertEquals(singleDetailArrayBytes + compTexBytes, neighbor1.estimatedGpuTextureBytes)
        assertEquals(singleDetailArrayBytes, neighbor2.estimatedGpuTextureBytes)

        val ghostFace = createGpuFaceFixture(
            unsafe = unsafe,
            vertexCount = 24,
            indexCount = 36,
            wireframeIndexCount = 24,
        )
        val ghostOverlay = FilamentArrayGhostOverlayRenderer()
        setField(ghostOverlay, "cachedFaces", listOf(ghostFace))
        assertEquals(ghostFace.estimatedGpuBytes(), ghostOverlay.estimatedGeometryBytes)

        val beaconFace = createGpuFaceFixture(unsafe = unsafe, vertexCount = 48, indexCount = 96)
        val blipFace = createGpuFaceFixture(unsafe = unsafe, vertexCount = 24, indexCount = 36)

        val renderer = unsafe.allocateInstance(WorldRenderer::class.java) as WorldRenderer
        val coordinator = MultiRegionTerrainCoordinator(root = rootTerrain)
        setField(coordinator, "neighborList", arrayListOf(neighbor1, neighbor2))
        setField(renderer, "terrain", rootTerrain)
        setField(renderer, "terrainCoordinator", coordinator)
        setField(renderer, "arrayGhostOverlayRenderer", ghostOverlay)
        setField(renderer, "beaconFace", beaconFace)
        setField(renderer, "objectUpdateBlipFace", blipFace)

        val breakdown = GpuMemoryBreakdown()
        val populated = renderer.computeGpuMemoryBreakdown(breakdown, includeShadowAndPassBuffers = false)
        val expectedTextureBytes = singleDetailArrayBytes * 3L + compTexBytes * 2L
        val expectedGeometryBytes =
            rootGeomBytes +
                neighbor1GeomBytes +
                neighbor2GeomBytes +
                ghostFace.estimatedGpuBytes() +
                beaconFace.estimatedGpuBytes() +
                blipFace.estimatedGpuBytes()
        assertEquals(expectedTextureBytes, populated.textureBytes)
        assertEquals(expectedGeometryBytes, populated.geometryBytes)
        assertEquals(0L, populated.passBufferBytes)
        assertEquals(expectedTextureBytes + expectedGeometryBytes, populated.totalBytes)

        // Teardown / clearing zeroes neighbor terrains, composition textures, ghost overlay, and debug markers.
        val engine = unsafe.allocateInstance(Engine::class.java) as Engine
        val scene = unsafe.allocateInstance(Scene::class.java) as Scene
        ghostOverlay.clearGpuResources(engine, scene)
        coordinator.clearNeighborsCpuOnly()
        setField(rootTerrain, "composition", null)
        setField(renderer, "beaconFace", null)
        setField(renderer, "objectUpdateBlipFace", null)

        val afterTeardown = renderer.computeGpuMemoryBreakdown(breakdown, includeShadowAndPassBuffers = false)
        assertEquals(singleDetailArrayBytes, afterTeardown.textureBytes)
        assertEquals(rootGeomBytes, afterTeardown.geometryBytes)
        assertEquals(0L, ghostOverlay.estimatedGeometryBytes)
    }

    @Test(timeout = 15_000L)
    fun glesArrayGhostOverlayAndUniformBuffersAccountedInBreakdownAndZeroOnTeardown() {
        val unsafe = unsafeInstance()

        // Uninitialized Unsafe fixtures must be null-safe and report 0 bytes.
        val uninitGhost = unsafe.allocateInstance(GlesArrayGhostOverlayRenderer::class.java) as GlesArrayGhostOverlayRenderer
        assertEquals(0L, uninitGhost.estimatedGeometryBytes)
        val uninitUbo = unsafe.allocateInstance(GlesUniformBuffers::class.java) as GlesUniformBuffers
        assertEquals(0L, uninitUbo.estimatedGpuBytes)
        // Even if a GL handle is non-zero on an Unsafe fixture with null ring cursors, it must not throw.
        setField(uninitUbo, "frameUbo", 1)
        assertEquals(0L, uninitUbo.estimatedGpuBytes)

        val uninitRenderer = unsafe.allocateInstance(GlesWorldRenderer::class.java) as GlesWorldRenderer
        val breakdown = GpuMemoryBreakdown()
        val uninitBreakdown = uninitRenderer.computeGpuMemoryBreakdown(breakdown)
        assertEquals(0L, uninitBreakdown.textureBytes)
        assertEquals(0L, uninitBreakdown.geometryBytes)
        assertEquals(0L, uninitBreakdown.passBufferBytes)
        assertEquals(0L, uninitBreakdown.totalBytes)

        // GlesUniformBuffers reports 0 when unallocated, exact capacity when handles are non-zero,
        // and tracks alignment changes + context loss.
        val ubo = GlesUniformBuffers()
        assertEquals(0L, ubo.estimatedGpuBytes)
        setField(ubo, "frameUbo", 11)
        assertEquals(ubo.frameRing.capacityBytes.toLong(), ubo.estimatedGpuBytes)
        setField(ubo, "boneUbo", 12)
        setField(ubo, "instanceUbo", 13)
        val defaultTotalUboBytes =
            ubo.frameRing.capacityBytes.toLong() +
                ubo.boneRing.capacityBytes.toLong() +
                ubo.instanceRing.capacityBytes.toLong()
        assertEquals(442_368L, defaultTotalUboBytes)
        assertEquals(defaultTotalUboBytes, ubo.estimatedGpuBytes)

        // Alignment change updates reported ring capacity.
        ubo.configureRings(512)
        val aligned512Bytes =
            ubo.frameRing.capacityBytes.toLong() +
                ubo.boneRing.capacityBytes.toLong() +
                ubo.instanceRing.capacityBytes.toLong()
        assertEquals(aligned512Bytes, ubo.estimatedGpuBytes)

        // GlesArrayGhostOverlayRenderer reports cached fill + wireframe geometry bytes.
        val ghostBuf = GlesMeshBuffer(
            vbo = 21,
            ibo = 22,
            indexCount = 36,
            indexType = GLES20.GL_UNSIGNED_SHORT,
            vertexCount = 24,
            faceIndex = 0,
            isRigged = false,
            boundsCenter = Vec3(0f, 0f, 0f),
            boundsHalfExtents = Vec3(0.5f, 0.5f, 0.5f),
        )
        setField(ghostBuf, "wireframeIndexCount", 24)
        val ghostOverlay = GlesArrayGhostOverlayRenderer()
        setField(ghostOverlay, "cachedBuffers", listOf(ghostBuf))
        assertEquals(ghostBuf.estimatedGpuBytes(), ghostOverlay.estimatedGeometryBytes)

        // Wire both into GlesWorldRenderer.computeGpuMemoryBreakdown.
        setField(uninitRenderer, "arrayGhostOverlayRenderer", ghostOverlay)
        setField(uninitRenderer, "uniformBuffers", ubo)
        val populated = uninitRenderer.computeGpuMemoryBreakdown(breakdown)
        assertEquals(ghostBuf.estimatedGpuBytes(), populated.geometryBytes)
        assertEquals(aligned512Bytes, populated.passBufferBytes)
        assertEquals(ghostBuf.estimatedGpuBytes() + aligned512Bytes, populated.totalBytes)

        // Context loss zeroes both overlay and UBO bytes.
        ghostOverlay.resetAfterContextLoss()
        ubo.resetAfterContextLoss()
        assertEquals(0L, ghostOverlay.estimatedGeometryBytes)
        assertEquals(0L, ubo.estimatedGpuBytes)
        val afterLoss = uninitRenderer.computeGpuMemoryBreakdown(breakdown)
        assertEquals(0L, afterLoss.geometryBytes)
        assertEquals(0L, afterLoss.passBufferBytes)
        assertEquals(0L, afterLoss.totalBytes)

        // Re-arm handles and verify destroy() zeroes UBO bytes.
        setField(ubo, "frameUbo", 31)
        setField(ubo, "boneUbo", 32)
        setField(ubo, "instanceUbo", 33)
        assertEquals(442_368L, ubo.estimatedGpuBytes)
        ubo.destroy()
        assertEquals(0L, ubo.estimatedGpuBytes)
    }

    @Test(timeout = 15_000L)
    fun gpuMemoryBreakdownPopulatesAndClampsOverlayDebugMarkerAndUniformBufferBytes() {
        val breakdown = GpuMemoryBreakdown()
        val positive = GpuMemoryBreakdown.populate(
            out = breakdown,
            cachedTextureBytes = 0L,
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
            arrayGhostOverlayGeometryBytes = 4_096L,
            debugMarkerGeometryBytes = 2_048L,
            uniformBufferBytes = 409_600L,
        )
        assertEquals(0L, positive.textureBytes)
        assertEquals(6_144L, positive.geometryBytes)
        assertEquals(409_600L, positive.passBufferBytes)
        assertEquals(415_744L, positive.totalBytes)

        val clamped = GpuMemoryBreakdown.populate(
            out = breakdown,
            cachedTextureBytes = 0L,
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
            arrayGhostOverlayGeometryBytes = -100L,
            debugMarkerGeometryBytes = -200L,
            uniformBufferBytes = -300L,
        )
        assertEquals(0L, clamped.geometryBytes)
        assertEquals(0L, clamped.passBufferBytes)
        assertEquals(0L, clamped.totalBytes)
    }

    @Test(timeout = 15_000L)
    fun godRaysTargetBytesIncludedInBreakdownClampedAndGatedByIncludePassBuffers() {
        val breakdown = GpuMemoryBreakdown()
        val expectedGodRaysBytes = 540L * 1200L * 8L
        val positive = GpuMemoryBreakdown.populate(
            out = breakdown,
            cachedTextureBytes = 0L,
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
            godRaysTargetBytes = expectedGodRaysBytes,
        )
        assertEquals(expectedGodRaysBytes, positive.passBufferBytes)
        assertEquals(expectedGodRaysBytes, positive.totalBytes)

        val clamped = GpuMemoryBreakdown.populate(
            out = breakdown,
            cachedTextureBytes = 0L,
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
            godRaysTargetBytes = -4_096L,
        )
        assertEquals(0L, clamped.passBufferBytes)

        val unsafe = unsafeInstance()
        val godRaysPass = unsafe.allocateInstance(GodRaysPass::class.java) as GodRaysPass
        // Uninitialized target on Unsafe fixture must report 0L safely.
        assertEquals(0L, godRaysPass.allocatedTargetBytes)

        val target = unsafe.allocateInstance(OffscreenRenderTarget2D::class.java) as OffscreenRenderTarget2D
        val fakeRt = unsafe.allocateInstance(RenderTarget::class.java) as RenderTarget
        setField(target, "renderTarget", fakeRt)
        setField(godRaysPass, "target", target)
        setField(godRaysPass, "halfWidth", 540)
        setField(godRaysPass, "halfHeight", 1200)
        assertEquals(expectedGodRaysBytes, godRaysPass.allocatedTargetBytes)

        val renderer = unsafe.allocateInstance(WorldRenderer::class.java) as WorldRenderer
        setField(renderer, "godRaysPass", godRaysPass)

        val withPassBuffers = renderer.computeGpuMemoryBreakdown(breakdown, includeShadowAndPassBuffers = true)
        assertEquals(expectedGodRaysBytes, withPassBuffers.passBufferBytes)
        assertEquals(expectedGodRaysBytes, withPassBuffers.totalBytes)

        val withoutPassBuffers = renderer.computeGpuMemoryBreakdown(breakdown, includeShadowAndPassBuffers = false)
        assertEquals(0L, withoutPassBuffers.passBufferBytes)

        // Simulating releaseTarget() zeroes renderTarget and allocatedTargetBytes.
        setField(target, "renderTarget", null)
        assertEquals(0L, godRaysPass.allocatedTargetBytes)
        val afterRelease = renderer.computeGpuMemoryBreakdown(breakdown, includeShadowAndPassBuffers = true)
        assertEquals(0L, afterRelease.passBufferBytes)
    }
}

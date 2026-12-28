package app.linkpoint.viewer.world

import android.opengl.GLES20
import app.linkpoint.core.scene.FilamentDepthOfFieldPlan
import app.linkpoint.core.scene.FilamentDofFilter
import app.linkpoint.core.scene.FilamentPostProcessPlan
import app.linkpoint.core.scene.FilamentQualityLevel
import app.linkpoint.core.scene.FilamentTaaQualityPlan
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.gles.GlesMeshBuffer
import app.linkpoint.viewer.world.gles.GlesPhysicsOverlayPlanCache
import app.linkpoint.viewer.world.gles.GlesPhysicsOverlayRenderer
import app.linkpoint.viewer.world.shared.FilamentVertexLayout
import app.linkpoint.viewer.world.shared.GpuMemoryBreakdown
import com.google.android.filament.Engine
import com.google.android.filament.MaterialInstance
import com.google.android.filament.Scene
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
}

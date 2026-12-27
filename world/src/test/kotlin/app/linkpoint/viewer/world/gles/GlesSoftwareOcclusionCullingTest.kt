package app.linkpoint.viewer.world.gles

import android.opengl.EGL14
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.MaterialFetcher
import app.linkpoint.core.scene.MaterialOverride
import app.linkpoint.core.scene.MeshFetcher
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SculptFetcher
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.world.WorldRenderer
import app.linkpoint.viewer.world.shared.CubemapCaptureCoordinator
import app.linkpoint.viewer.world.shared.KotlinSoftwareOcclusionRasterizer
import app.linkpoint.viewer.world.shared.OcclusionViewProj
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import app.linkpoint.viewer.world.shared.SharedSceneCuller
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class GlesSoftwareOcclusionCullingTest {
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

    private fun ensureEglNoSurface() {
        if (EGL14.EGL_NO_DISPLAY == null) {
            val ctor = EGLDisplay::class.java.getDeclaredConstructor(Long::class.javaPrimitiveType).apply {
                isAccessible = true
            }
            EGL14.EGL_NO_DISPLAY = ctor.newInstance(0L)
        }
        if (EGL14.EGL_NO_CONTEXT == null) {
            val ctor = EGLContext::class.java.getDeclaredConstructor(Long::class.javaPrimitiveType).apply {
                isAccessible = true
            }
            EGL14.EGL_NO_CONTEXT = ctor.newInstance(0L)
        }
        if (EGL14.EGL_NO_SURFACE == null) {
            val ctor = EGLSurface::class.java.getDeclaredConstructor(Long::class.javaPrimitiveType).apply {
                isAccessible = true
            }
            EGL14.EGL_NO_SURFACE = ctor.newInstance(0L)
        }
    }

    private fun solidBox(
        localId: Long,
        pos: Vec3,
        scale: Vec3,
        textures: TextureEntry? = null,
        materialIds: List<UUID> = emptyList(),
    ): SimObject = SimObject(
        localId = localId,
        fullId = UUID(0x6000L, localId),
        pcode = PCode.PRIM,
        position = pos,
        rotation = Quat.IDENTITY,
        scale = scale,
        params = PrimParams(),
        textures = textures,
        materialIds = materialIds,
    )

    private fun fakeDrawnObject(localId: Long, sig: Int): GlesDrawnObject = GlesDrawnObject(
        localId = localId,
        signature = sig,
        faces = listOf(
            GlesMeshBuffer(
                vbo = 1,
                ibo = 2,
                indexCount = 36,
                indexType = 0x1403,
                vertexCount = 24,
                faceIndex = 0,
                isRigged = false,
                boundsCenter = Vec3.ZERO,
                boundsHalfExtents = Vec3(0.5f, 0.5f, 0.5f),
            ),
        ),
        apps = listOf(
            FaceAppearance(
                textureId = FaceAppearance.BLANK_ID,
                color = floatArrayOf(1f, 1f, 1f, 1f),
                repeatU = 1f,
                repeatV = 1f,
                glow = 0f,
            ),
        ),
        ownsFaces = false,
    )

    private fun createRenderer(
        scope: CoroutineScope,
        sharedPool: SharedRenderResourcePool,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
    ): GlesWorldRenderer {
        ensureEglNoSurface()
        val session = ViewerSession(stubHttp, scope)
        val meshes = MeshFetcher(stubHttp, scope, { null })
        val textureFetcher = TextureFetcher(stubHttp, scope, { null })
        val sculpts = SculptFetcher(stubHttp, scope, { null })
        val materialFetcher = MaterialFetcher(stubHttp, scope, { null })
        val budgetProfile = MemoryBudgetProfile.forDevice(
            maxHeapBytes = 512L * 1024L * 1024L,
            totalDeviceRamBytes = 6L * 1024L * 1024L * 1024L,
            isLowRamDevice = false,
        )
        return GlesWorldRenderer(
            context = ApplicationProvider.getApplicationContext(),
            session = session,
            meshes = meshes,
            textureFetcher = textureFetcher,
            sculpts = sculpts,
            materialFetcher = materialFetcher,
            sharedPool = sharedPool,
            memoryBudgetProfile = budgetProfile,
            deviceTier = deviceTier,
        )
    }

    @Test
    fun buildOcclusionConfigGatesMonoStereoCubemapTierAndDebugFilter() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val sharedPool = SharedRenderResourcePool()
        val renderer = createRenderer(scope, sharedPool, deviceTier = DeviceTier.STANDARD)
        try {
            renderer.viewportWidth = 1280
            renderer.viewportHeight = 720
            renderer.aspect = 1280f / 720f

            // Mono update computes valid occlusionViewProj and returns non-null OcclusionCullingConfig.
            renderer.updateSceneAndCamera(dt = 0.016f, nowNanos = 1_000_000L)
            assertTrue("Mono frame should build a valid occlusionViewProj", renderer.occlusionViewProjValid)
            val monoConfig = renderer.buildOcclusionConfig(RenderDebugFilter())
            assertNotNull("Mono frame on STANDARD tier must build OcclusionCullingConfig", monoConfig)
            assertNotNull(monoConfig?.textureHasAlpha)

            // Disabling enableOcclusionCulling bypasses occlusion.
            assertNull(renderer.buildOcclusionConfig(RenderDebugFilter(enableOcclusionCulling = false)))

            // CONSTRAINED tier bypasses occlusion.
            renderer.deviceTier = DeviceTier.CONSTRAINED
            assertNull(renderer.buildOcclusionConfig(RenderDebugFilter(enableOcclusionCulling = true)))
            renderer.deviceTier = DeviceTier.HIGH_END
            assertNotNull(renderer.buildOcclusionConfig(RenderDebugFilter(enableOcclusionCulling = true)))

            // Stereo preview invalidates occlusionViewProj and returns null.
            renderer.stereoPreviewEnabled = true
            renderer.updateSceneAndCamera(dt = 0.016f, nowNanos = 2_000_000L)
            assertFalse("Stereo pass must disable occlusionViewProjValid", renderer.occlusionViewProjValid)
            assertNull(renderer.buildOcclusionConfig(RenderDebugFilter()))
            renderer.stereoPreviewEnabled = false

            // Cubemap capture invalidates occlusionViewProj and returns null.
            renderer.activeFrameCubemapToken = CubemapCaptureCoordinator.FrameToken(
                pose = CameraPose(Vec3(128f, 128f, 25f), Vec3(129f, 128f, 25f), Vec3(0f, 0f, 1f), 90f),
                generation = 1L,
                needsResetSync = false,
            )
            renderer.updateSceneAndCamera(dt = 0.016f, nowNanos = 3_000_000L)
            assertFalse("Cubemap pass must disable occlusionViewProjValid", renderer.occlusionViewProjValid)
            assertNull(renderer.buildOcclusionConfig(RenderDebugFilter()))
        } finally {
            renderer.destroy()
            sharedPool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun resolvePbrAlphaModeNoFetchAndTextureHasAlphaAreConservative() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val sharedPool = SharedRenderResourcePool()
        val renderer = createRenderer(scope, sharedPool)
        try {
            val texCache = GlesTextureCache(
                fetcher = renderer.textureFetcher,
                isEs3 = true,
                sharedPool = sharedPool,
                uploadOverride = { _, data ->
                    GlesTexture(
                        glId = 1,
                        hasAlpha = data.hasAlpha,
                        width = data.width,
                        height = data.height,
                        isPreviewMip = data.isPreviewMip,
                    )
                },
            )
            renderer.textures = texCache

            val opaqueTexId = UUID(0x7001L, 1L)
            val alphaTexId = UUID(0x7001L, 2L)
            val unloadedTexId = UUID(0x7001L, 3L)
            sharedPool.putTexture(
                opaqueTexId,
                TextureData(
                    width = 4,
                    height = 4,
                    hasAlpha = false,
                    levels = listOf(ByteArray(4 * 4 * 4) { 0xFF.toByte() }),
                    isPreviewMip = false,
                    targetMaxDimension = 512,
                ),
            )
            sharedPool.putTexture(
                alphaTexId,
                TextureData(
                    width = 4,
                    height = 4,
                    hasAlpha = true,
                    levels = listOf(ByteArray(4 * 4 * 4) { 0x80.toByte() }),
                    isPreviewMip = false,
                    targetMaxDimension = 512,
                ),
            )
            texCache.beginFrame()
            assertNotNull(texCache.get(opaqueTexId))
            texCache.beginFrame()
            assertNotNull(texCache.get(alphaTexId))

            assertEquals(false, renderer.occlusionTextureAlphaResolver(opaqueTexId))
            assertEquals(true, renderer.occlusionTextureAlphaResolver(alphaTexId))
            assertNull(renderer.occlusionTextureAlphaResolver(unloadedTexId))

            // Unresolved PBR material returns null so SoftwareOcclusionPolicy rejects conservatively.
            val unresolvedMatId = UUID(0x7002L, 1L)
            val objWithUnresolvedPbr = solidBox(
                localId = 10L,
                pos = Vec3(128f, 112f, 25f),
                scale = Vec3(8f, 0.5f, 5f),
                materialIds = listOf(unresolvedMatId),
            )
            assertNull(renderer.resolvePbrAlphaModeNoFetch(objWithUnresolvedPbr, 0))

            // Material override alphaMode is resolved without fetching.
            renderer.session.scene.putForTest(objWithUnresolvedPbr)
            renderer.session.scene.setLocalFaceOverride(
                10L,
                0,
                MaterialOverride(alphaMode = AlphaMode.MASK),
            )
            assertEquals(AlphaMode.MASK, renderer.resolvePbrAlphaModeNoFetch(objWithUnresolvedPbr, 0))

            // Resolved override with OPAQUE mode when PBR enabled, null when disabled.
            val objWithOverrideOnly = solidBox(localId = 11L, pos = Vec3(128f, 112f, 25f), scale = Vec3(8f, 0.5f, 5f))
            renderer.session.scene.putForTest(objWithOverrideOnly)
            renderer.session.scene.setLocalFaceOverride(
                11L,
                0,
                MaterialOverride(alphaMode = AlphaMode.OPAQUE),
            )
            assertEquals(AlphaMode.OPAQUE, renderer.resolvePbrAlphaModeNoFetch(objWithOverrideOnly, 0))
            renderer.pbrMaterialsEnabled = false
            assertNull(renderer.resolvePbrAlphaModeNoFetch(objWithOverrideOnly, 0))

            // Verify null when base material is absent and override has no alphaMode.
            renderer.pbrMaterialsEnabled = true
            renderer.session.scene.setLocalFaceOverride(
                10L,
                0,
                MaterialOverride(alphaMode = null),
            )
            assertNull(renderer.resolvePbrAlphaModeNoFetch(objWithUnresolvedPbr, 0))
            texCache.destroy()
        } finally {
            renderer.destroy()
            sharedPool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun syncSceneObjectsRetainsOccludedBuffersSkipsDrawItemsAndReportsWorldStatsOccluded() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val sharedPool = SharedRenderResourcePool()
        val renderer = createRenderer(scope, sharedPool, deviceTier = DeviceTier.STANDARD)
        try {
            val pose = CameraPose(
                eye = Vec3(128f, 100f, 25f),
                center = Vec3(128f, 120f, 25f),
                up = Vec3(0f, 0f, 1f),
                fovYDegrees = 60f,
            )
            renderer.viewportWidth = 1280
            renderer.viewportHeight = 720
            renderer.aspect = 16f / 9f
            renderer.fovDegrees = 60f
            renderer.lastCameraPose = pose
            renderer.camPos[0] = pose.eye.x
            renderer.camPos[1] = pose.eye.y
            renderer.camPos[2] = pose.eye.z
            renderer.frustumCuller = FrustumCuller.fromCamera(pose, aspect = 16f / 9f, near = CAMERA_NEAR, far = 256f)
            renderer.occlusionViewProjValid = OcclusionViewProj.buildFromCamera(
                pose = pose,
                aspect = 16f / 9f,
                near = CAMERA_NEAR,
                far = 256f,
                outMatrix = renderer.occlusionViewProj,
            )
            assertTrue(renderer.occlusionViewProjValid)

            val wall = solidBox(100L, Vec3(128f, 112f, 25f), Vec3(16f, 0.5f, 10f))
            val hiddenPrim = solidBox(101L, Vec3(128f, 125f, 25f), Vec3(1.5f, 1.5f, 1.5f))
            renderer.session.scene.putForTest(wall)
            renderer.session.scene.putForTest(hiddenPrim)

            // Pre-populate drawn with matching signatures so syncSceneObjects never invokes GL VBO creation.
            val maxBones = GlesShaderCatalog.MAX_GPU_BONES_ES2
            val wallSig = renderer.objectSignature(wall, null, 0L, maxBones, 0)
            val hiddenSig = renderer.objectSignature(hiddenPrim, null, 0L, maxBones, 0)
            val wallDrawn = fakeDrawnObject(100L, wallSig)
            val hiddenDrawn = fakeDrawnObject(101L, hiddenSig)
            renderer.drawn[100L] = wallDrawn
            renderer.drawn[101L] = hiddenDrawn

            // Verify Kotlin rasterizer agrees on occlusion for this scene before syncing.
            val probeCfg = renderer.buildOcclusionConfig(RenderDebugFilter())!!.copy(
                backend = KotlinSoftwareOcclusionRasterizer,
            )
            val probeScratch = SharedSceneCuller.Scratch()
            val _ = SharedSceneCuller.collectCandidates(
                scene = renderer.session.scene,
                camX = pose.eye.x,
                camY = pose.eye.y,
                camZ = pose.eye.z,
                drawDistanceMeters = 128f,
                culler = renderer.frustumCuller,
                filter = RenderDebugFilter(),
                selfLocalId = null,
                isMouselook = false,
                waterHiddenLocalIds = emptySet(),
                isJellyDolled = { false },
                scratch = probeScratch,
                occlusionConfig = probeCfg,
            )
            val probe2 = SharedSceneCuller.collectCandidates(
                scene = renderer.session.scene,
                camX = pose.eye.x,
                camY = pose.eye.y,
                camZ = pose.eye.z,
                drawDistanceMeters = 128f,
                culler = renderer.frustumCuller,
                filter = RenderDebugFilter(),
                selfLocalId = null,
                isMouselook = false,
                waterHiddenLocalIds = emptySet(),
                isJellyDolled = { false },
                scratch = probeScratch,
                occlusionConfig = probeCfg,
            )
            assertEquals(1, probe2.occludedCount)
            assertTrue(101L in probe2.occludedLocalIds)

            // Frame 1: hysteresis keeps hiddenPrim visible (occluded == 0).
            renderer.syncSceneObjects(selfLocalId = null, nowNanos = 1_000_000L)
            assertEquals(0, renderer.stats.occluded)
            assertFalse(hiddenDrawn.hiddenByOcclusion)
            assertEquals(0, hiddenDrawn.occludedFramesRetained)

            // Frame 2: hiddenPrim becomes occluded, retained in drawn with hiddenByOcclusion = true.
            renderer.syncSceneObjects(selfLocalId = null, nowNanos = 2_000_000L)
            assertEquals(1, renderer.stats.occluded)
            assertTrue("Occluded object should remain retained in drawn", renderer.drawn.containsKey(101L))
            assertTrue("Occluded object must be marked hiddenByOcclusion", hiddenDrawn.hiddenByOcclusion)
            assertEquals(1, hiddenDrawn.occludedFramesRetained)

            // buildDrawItems and rebuildAffectedObjects skip hiddenByOcclusion entries.
            val texCache = GlesTextureCache(
                fetcher = renderer.textureFetcher,
                isEs3 = true,
                sharedPool = sharedPool,
            )
            val _ = renderer.buildDrawItems(texCache)
            assertFalse(
                "buildDrawItems must skip hiddenByOcclusion objects",
                renderer.scratchDrawItems.any { it.localId == 101L },
            )
            val committed = mutableMapOf<Long, Int>()
            renderer.rebuildAffectedObjects(
                tex = texCache,
                affectedIds = setOf(101L),
                abortWhenCacheDirty = false,
            ) { id, items ->
                committed[id] = items.size
            }
            assertEquals(0, committed[101L])

            // Retaining past OCCLUSION_BUFFER_RETENTION_FRAMES evicts the entry.
            hiddenDrawn.occludedFramesRetained = WorldRenderer.OCCLUSION_BUFFER_RETENTION_FRAMES
            renderer.syncSceneObjects(selfLocalId = null, nowNanos = 3_000_000L)
            assertFalse(
                "Occluded object must be evicted after OCCLUSION_BUFFER_RETENTION_FRAMES",
                renderer.drawn.containsKey(101L),
            )
            texCache.destroy()
        } finally {
            renderer.destroy()
            sharedPool.shutdown()
            scope.cancel()
        }
    }
}

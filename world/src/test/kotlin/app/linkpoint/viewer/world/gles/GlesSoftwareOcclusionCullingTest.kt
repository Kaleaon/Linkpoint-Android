package app.linkpoint.viewer.world.gles

import android.opengl.EGL14
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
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
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.MaterialFetcher
import app.linkpoint.core.scene.MaterialOverride
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.MeshFetcher
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SculptFetcher
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.terrain.TerrainPatch
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.world.ThermalHeadroomTier
import app.linkpoint.viewer.world.WorldRenderer
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.CubemapCaptureCoordinator
import app.linkpoint.viewer.world.shared.KotlinSoftwareOcclusionRasterizer
import app.linkpoint.viewer.world.shared.OcclusionViewProj
import app.linkpoint.viewer.world.shared.RegionObjectKey
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import app.linkpoint.viewer.world.shared.SharedSceneCuller
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class GlesSoftwareOcclusionCullingTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
        params: PrimParams = PrimParams(),
        sculpt: SculptInfo? = null,
        textures: TextureEntry? = null,
        materialIds: List<UUID> = emptyList(),
    ): SimObject = SimObject(
        localId = localId,
        fullId = UUID(0x6000L, localId),
        pcode = PCode.PRIM,
        position = pos,
        rotation = Quat.IDENTITY,
        scale = scale,
        params = params,
        sculpt = sculpt,
        textures = textures,
        materialIds = materialIds,
    )

    private fun closedSolidMesh(): LlMesh.Decoded {
        val positions = floatArrayOf(
            -0.5f, -0.5f, -0.5f,
            0.5f, -0.5f, -0.5f,
            -0.5f, 0.5f, -0.5f,
            0.5f, 0.5f, -0.5f,
            -0.5f, -0.5f, 0.5f,
            0.5f, -0.5f, 0.5f,
            -0.5f, 0.5f, 0.5f,
            0.5f, 0.5f, 0.5f,
        )
        val indices = intArrayOf(
            0, 4, 6, 0, 6, 2,
            1, 3, 7, 1, 7, 5,
            0, 1, 5, 0, 5, 4,
            2, 6, 7, 2, 7, 3,
            0, 2, 3, 0, 3, 1,
            4, 5, 7, 4, 7, 6,
        )
        return LlMesh.Decoded(
            lod = "high_lod",
            faces = listOf(
                MeshFace(
                    faceIndex = 0,
                    positions = positions,
                    normals = FloatArray(positions.size),
                    uvs = FloatArray(16),
                    indices = indices,
                ),
            ),
            hasSkin = false,
        )
    }

    private fun flatTerrainPatch(px: Int, py: Int, height: Float): TerrainPatch = TerrainPatch(
        x = px,
        y = py,
        heights = FloatArray(256) { height },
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
            val occludedKey = RegionObjectKey(0L, 101L)
            var committedKeys: Set<RegionObjectKey> = emptySet()
            var committedItemCount = -1
            renderer.rebuildAffectedObjects(
                tex = texCache,
                affectedKeys = setOf(occludedKey),
                abortWhenCacheDirty = false,
            ) { keys, items ->
                committedKeys = keys.toSet()
                committedItemCount = items.size
            }
            assertEquals(setOf(occludedKey), committedKeys)
            assertEquals(0, committedItemCount)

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

    @Test
    fun buildOcclusionConfigWiresMeshProxyAndGatesOnShowMeshes() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val sharedPool = SharedRenderResourcePool()
        val renderer = createRenderer(scope, sharedPool, deviceTier = DeviceTier.STANDARD)
        try {
            renderer.viewportWidth = 1280
            renderer.viewportHeight = 720
            renderer.aspect = 1280f / 720f
            renderer.updateSceneAndCamera(dt = 0.016f, nowNanos = 1_000_000L)

            val meshAssetId = UUID(0x8100L, 1L)
            val missingMeshId = UUID(0x8100L, 2L)
            renderer.meshes.recordDecodedMeshForTest(meshAssetId, closedSolidMesh())

            val cfg = renderer.buildOcclusionConfig(RenderDebugFilter(showMeshes = true))
            assertNotNull(cfg)
            val proxyResolver = cfg!!.meshOccluderProxyBox
            assertNotNull("showMeshes=true must wire meshOccluderProxyBox", proxyResolver)
            val resolvedProxy = proxyResolver!!.invoke(meshAssetId)
            assertNotNull("Decoded solid mesh must resolve a MeshOccluderProxyBox", resolvedProxy)
            assertTrue(resolvedProxy!!.extentX > 0.9f)
            assertNull(proxyResolver.invoke(missingMeshId))

            val hiddenMeshesCfg = renderer.buildOcclusionConfig(RenderDebugFilter(showMeshes = false))
            assertNotNull(hiddenMeshesCfg)
            assertNull("showMeshes=false must omit meshOccluderProxyBox", hiddenMeshesCfg!!.meshOccluderProxyBox)
        } finally {
            renderer.destroy()
            sharedPool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun buildOcclusionConfigCachesHeightmapSnapshotAndRespectsFilterAndUndergroundClearance() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val sharedPool = SharedRenderResourcePool()
        val renderer = createRenderer(scope, sharedPool, deviceTier = DeviceTier.STANDARD)
        try {
            renderer.viewportWidth = 1280
            renderer.viewportHeight = 720
            renderer.aspect = 1280f / 720f
            renderer.updateSceneAndCamera(dt = 0.016f, nowNanos = 1_000_000L)

            // Unloaded heightmap yields null snapshot.
            val emptyCfg = renderer.buildOcclusionConfig(RenderDebugFilter())
            assertNotNull(emptyCfg)
            assertNull(emptyCfg!!.heightmapSnapshot)

            // Load a terrain patch under camera at (132, 132) with height 20m and place camera above it.
            renderer.session.heightmap.put(flatTerrainPatch(px = 8, py = 8, height = 20f))
            renderer.camPos[0] = 132f
            renderer.camPos[1] = 132f
            renderer.camPos[2] = 25f

            val snap1 = renderer.buildOcclusionConfig(RenderDebugFilter())?.heightmapSnapshot
            val snap2 = renderer.buildOcclusionConfig(RenderDebugFilter())?.heightmapSnapshot
            assertNotNull(snap1)
            assertSame("Unchanged heightmap version must reuse cached HeightmapSnapshot", snap1, snap2)

            // Updating heightmap bumps version and refreshes cached snapshot.
            renderer.session.heightmap.put(flatTerrainPatch(px = 8, py = 8, height = 22f))
            val snap3 = renderer.buildOcclusionConfig(RenderDebugFilter())?.heightmapSnapshot
            assertNotNull(snap3)
            assertNotSame("Heightmap version change must produce a fresh HeightmapSnapshot", snap1, snap3)
            assertEquals(renderer.session.heightmap.version, snap3!!.version)

            // Debug filter gating: showTerrain=false and isolatedLocalId!=null both omit heightmapSnapshot.
            assertNull(renderer.buildOcclusionConfig(RenderDebugFilter(showTerrain = false))?.heightmapSnapshot)
            assertNull(renderer.buildOcclusionConfig(RenderDebugFilter(isolatedLocalId = 99L))?.heightmapSnapshot)

            // Underground and grazing camera clearance omits heightmapSnapshot.
            renderer.camPos[2] = 21.5f
            assertNull("Underground camera must omit heightmapSnapshot", renderer.buildOcclusionConfig(RenderDebugFilter())?.heightmapSnapshot)
            renderer.camPos[2] = 22.1f
            assertNull("Terrain-grazing camera within clearance must omit heightmapSnapshot", renderer.buildOcclusionConfig(RenderDebugFilter())?.heightmapSnapshot)
            renderer.camPos[2] = 22.5f
            assertSame(snap3, renderer.buildOcclusionConfig(RenderDebugFilter())?.heightmapSnapshot)

            // Region change eviction clears cached heightmap snapshot.
            renderer.evictInactiveCachesOnRegionChange()
            assertNull(renderer.cachedHeightmapSnapshot)
            assertEquals(-1, renderer.cachedHeightmapSnapshotVersion)
            val snapAfterRegionChange = renderer.snapshotHeightmapForOcclusion()
            assertNotNull(snapAfterRegionChange)
            assertNotSame(snap3, snapAfterRegionChange)

            // Teardown clears cached heightmap snapshot.
            renderer.destroy()
            assertNull(renderer.cachedHeightmapSnapshot)
            assertEquals(-1, renderer.cachedHeightmapSnapshotVersion)
        } finally {
            renderer.destroy()
            sharedPool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun glesOcclusionConfigCullsBehindSolidMeshOccluderAndTerrainHill() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val sharedPool = SharedRenderResourcePool()
        val renderer = createRenderer(scope, sharedPool, deviceTier = DeviceTier.STANDARD)
        try {
            val pose = CameraPose(
                eye = Vec3(128f, 80f, 25f),
                center = Vec3(128f, 140f, 25f),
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

            // Part 1: Mesh-only region (no box prim occluders, no loaded terrain).
            val meshAssetId = UUID(0x8200L, 1L)
            renderer.meshes.recordDecodedMeshForTest(meshAssetId, closedSolidMesh())
            val meshWall = solidBox(
                localId = 200L,
                pos = Vec3(128f, 100f, 25f),
                scale = Vec3(16f, 1f, 12f),
                sculpt = SculptInfo(meshAssetId, type = 5),
            )
            val hiddenBehindMesh = solidBox(
                localId = 201L,
                pos = Vec3(128f, 120f, 25f),
                scale = Vec3(1.5f, 1.5f, 1.5f),
                params = PrimParams(profileHollow = 0.5f),
            )
            renderer.session.scene.putForTest(meshWall)
            renderer.session.scene.putForTest(hiddenBehindMesh)

            val meshCfg = renderer.buildOcclusionConfig(RenderDebugFilter())!!.copy(
                backend = KotlinSoftwareOcclusionRasterizer,
            )
            val meshScratch = SharedSceneCuller.Scratch()
            lateinit var meshRes: app.linkpoint.viewer.world.shared.SceneCullingResult
            repeat(2) {
                meshRes = SharedSceneCuller.collectCandidates(
                    scene = renderer.session.scene,
                    camX = pose.eye.x,
                    camY = pose.eye.y,
                    camZ = pose.eye.z,
                    drawDistanceMeters = 180f,
                    culler = renderer.frustumCuller,
                    filter = RenderDebugFilter(),
                    selfLocalId = null,
                    isMouselook = false,
                    waterHiddenLocalIds = emptySet(),
                    isJellyDolled = { false },
                    scratch = meshScratch,
                    occlusionConfig = meshCfg,
                )
            }
            assertEquals("Solid mesh occluder must cull hidden prim behind it", 1, meshRes.occludedCount)
            assertTrue(201L in meshRes.occludedLocalIds)

            // Part 2: Terrain hill occlusion with no object occluders (only hollow non-occluder candidates).
            renderer.session.scene.clear()
            for (py in 0 until 16) {
                for (px in 0 until 16) {
                    val isHill = px in 6..9 && py in 7..8
                    renderer.session.heightmap.put(flatTerrainPatch(px, py, if (isHill) 45f else 20f))
                }
            }
            val hiddenBehindHill = solidBox(
                localId = 301L,
                pos = Vec3(128f, 165f, 23f),
                scale = Vec3(2f, 2f, 2f),
                params = PrimParams(profileHollow = 0.5f),
            )
            val restingOnCrest = solidBox(
                localId = 302L,
                pos = Vec3(128f, 128f, 46.5f),
                scale = Vec3(2f, 2f, 2f),
                params = PrimParams(profileHollow = 0.5f),
            )
            renderer.session.scene.putForTest(hiddenBehindHill)
            renderer.session.scene.putForTest(restingOnCrest)

            val terrainCfg = renderer.buildOcclusionConfig(RenderDebugFilter())!!.copy(
                backend = KotlinSoftwareOcclusionRasterizer,
            )
            assertNotNull("Loaded terrain above camera clearance must populate heightmapSnapshot", terrainCfg.heightmapSnapshot)
            val terrainScratch = SharedSceneCuller.Scratch()
            lateinit var terrainRes: app.linkpoint.viewer.world.shared.SceneCullingResult
            repeat(2) {
                terrainRes = SharedSceneCuller.collectCandidates(
                    scene = renderer.session.scene,
                    camX = pose.eye.x,
                    camY = pose.eye.y,
                    camZ = pose.eye.z,
                    drawDistanceMeters = 180f,
                    culler = renderer.frustumCuller,
                    filter = RenderDebugFilter(),
                    selfLocalId = null,
                    isMouselook = false,
                    waterHiddenLocalIds = emptySet(),
                    isJellyDolled = { false },
                    scratch = terrainScratch,
                    occlusionConfig = terrainCfg,
                )
            }
            assertEquals("Terrain hill must cull hidden prim behind ridge", 1, terrainRes.occludedCount)
            assertTrue(301L in terrainRes.occludedLocalIds)
            assertTrue("Object resting on hill crest must remain visible", terrainRes.candidates.any { it.obj.localId == 302L })
        } finally {
            renderer.destroy()
            sharedPool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun buildOcclusionConfigReturnsNullUnderThermalBatterySaverAndConserveLimits() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val sharedPool = SharedRenderResourcePool()
        val renderer = createRenderer(scope, sharedPool, deviceTier = DeviceTier.HIGH_END)
        try {
            renderer.viewportWidth = 1280
            renderer.viewportHeight = 720
            renderer.aspect = 1280f / 720f
            renderer.updateSceneAndCamera(dt = 0.016f, nowNanos = 1_000_000L)
            assertTrue("Mono frame should build a valid occlusionViewProj", renderer.occlusionViewProjValid)

            val filter = RenderDebugFilter(enableOcclusionCulling = true)

            // Normal thermal, Battery Saver off, FULL or BALANCED budget keeps occlusion enabled.
            assertNotNull(
                renderer.buildOcclusionConfig(
                    filter = filter,
                    thermalTier = ThermalHeadroomTier.NORMAL,
                    batterySaverEnabled = false,
                    budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                ),
            )
            assertNotNull(
                renderer.buildOcclusionConfig(
                    filter = filter,
                    thermalTier = ThermalHeadroomTier.NORMAL,
                    batterySaverEnabled = false,
                    budgetTier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
                ),
            )

            // PRE_THROTTLE and THROTTLED disable occlusion.
            assertNull(
                renderer.buildOcclusionConfig(
                    filter = filter,
                    thermalTier = ThermalHeadroomTier.PRE_THROTTLE,
                    batterySaverEnabled = false,
                    budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                ),
            )
            assertNull(
                renderer.buildOcclusionConfig(
                    filter = filter,
                    thermalTier = ThermalHeadroomTier.THROTTLED,
                    batterySaverEnabled = false,
                    budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                ),
            )

            // Battery Saver disables occlusion.
            assertNull(
                renderer.buildOcclusionConfig(
                    filter = filter,
                    thermalTier = ThermalHeadroomTier.NORMAL,
                    batterySaverEnabled = true,
                    budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                ),
            )

            // CONSERVE budget disables occlusion.
            assertNull(
                renderer.buildOcclusionConfig(
                    filter = filter,
                    thermalTier = ThermalHeadroomTier.NORMAL,
                    batterySaverEnabled = false,
                    budgetTier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
                ),
            )
        } finally {
            renderer.destroy()
            sharedPool.shutdown()
            scope.cancel()
        }
    }
}

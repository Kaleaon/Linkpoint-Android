package app.linkpoint.viewer.world

import android.opengl.GLES20
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.scene.BeaconCategory
import app.linkpoint.core.scene.MeshFetcher
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptFetcher
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.gles.GlesDrawnObject
import app.linkpoint.viewer.world.gles.GlesDynamicDrawnIndex
import app.linkpoint.viewer.world.gles.GlesGeometryBuilder
import app.linkpoint.viewer.world.gles.GlesGeometryGlOps
import app.linkpoint.viewer.world.gles.GlesMeshBuffer
import app.linkpoint.viewer.world.gles.GlesOwnedGeometryTracker
import app.linkpoint.viewer.world.gles.GlesPendingTextureIndex
import app.linkpoint.viewer.world.gles.GlesWorldRenderer
import app.linkpoint.viewer.world.gles.RetainedGlesDrawCache
import app.linkpoint.viewer.world.gles.drainPendingGpuCacheFlush
import app.linkpoint.viewer.world.shared.BackgroundGeometryWorker
import app.linkpoint.viewer.world.shared.OwnedDrawnGeometryTracker
import app.linkpoint.viewer.world.shared.RegionObjectKey
import app.linkpoint.viewer.world.shared.SharedGeometryKey
import app.linkpoint.viewer.world.shared.SharedHudPassCoordinator
import app.linkpoint.viewer.world.shared.SharedMorphTargetBufferCache
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import app.linkpoint.viewer.world.shared.SharedTextureDependencyIndex
import app.linkpoint.viewer.world.shared.SharedWorldPickingSupport
import com.google.android.filament.Box
import com.google.android.filament.Engine
import com.google.android.filament.IndexBuffer
import com.google.android.filament.MaterialInstance
import com.google.android.filament.MorphTargetBuffer
import com.google.android.filament.RenderableManager
import com.google.android.filament.Scene
import com.google.android.filament.VertexBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import sun.misc.Unsafe
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import app.linkpoint.viewer.world.gles.MeshCacheKey as GlesMeshCacheKey

class NeighborDrawnGpuCacheFlushTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private companion object {
        const val NEIGHBOR_HANDLE = 0x0000_0100_0000_0100L
    }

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

    private fun syntheticLocalMeshId(seq: Long): UUID = UUID(
        0x4c504c4d_4c4d4000L or (seq and 0x0FFFL),
        0x8000000000000000UL.toLong() or seq,
    )

    private fun simObject(
        localId: Long,
        pcode: Int = PCode.PRIM,
        sculpt: SculptInfo? = null,
    ): SimObject = SimObject(
        localId = localId,
        fullId = UUID.randomUUID(),
        parentId = 0L,
        pcode = pcode,
        position = Vec3.ZERO,
        rotation = Quat.IDENTITY,
        scale = Vec3(1f, 1f, 1f),
        params = PrimParams(),
        sculpt = sculpt,
    )

    private fun createPickingSupport(unsafe: Unsafe): SharedWorldPickingSupport = SharedWorldPickingSupport(
        scene = unsafe.allocateInstance(SceneStore::class.java) as SceneStore,
        meshes = unsafe.allocateInstance(MeshFetcher::class.java) as MeshFetcher,
        sculpts = unsafe.allocateInstance(SculptFetcher::class.java) as SculptFetcher,
        sharedPool = unsafe.allocateInstance(SharedRenderResourcePool::class.java) as SharedRenderResourcePool,
        lodFactorProvider = { 1f },
    )

    private class RecordingGlesGeometryGlOps : GlesGeometryGlOps {
        val deletedBuffers = ArrayList<Int>()
        val deletedVertexArrays = ArrayList<Int>()

        override fun glGenBuffer(): Int = 0
        override fun glBindBuffer(target: Int, buffer: Int) = Unit
        override fun glBufferData(target: Int, size: Int, data: ByteBuffer?, usage: Int) = Unit
        override fun glBufferSubData(target: Int, offset: Int, size: Int, data: ByteBuffer) = Unit
        override fun glDeleteBuffer(bufferId: Int) {
            deletedBuffers += bufferId
        }
        override fun glGenVertexArray(): Int = 0
        override fun glBindVertexArray(vao: Int) = Unit
        override fun glDeleteVertexArray(vaoId: Int) {
            deletedVertexArrays += vaoId
        }
        override fun glEnableVertexAttribArray(index: Int) = Unit
        override fun glVertexAttribPointer(
            index: Int,
            size: Int,
            type: Int,
            normalized: Boolean,
            stride: Int,
            offset: Int,
        ) = Unit
        override fun glGetError(): Int = GLES20.GL_NO_ERROR
    }

    private fun makeGlesMeshBuffer(vbo: Int, ibo: Int, vao: Int = 0, isRigged: Boolean = false): GlesMeshBuffer = GlesMeshBuffer(
        vbo = vbo,
        ibo = ibo,
        indexCount = 36,
        indexType = GLES20.GL_UNSIGNED_SHORT,
        vertexCount = 24,
        faceIndex = 0,
        isRigged = isRigged,
        boundsCenter = Vec3.ZERO,
        boundsHalfExtents = Vec3(0.5f, 0.5f, 0.5f),
        vao = vao,
    )

    private data class FilamentHarness(
        val renderer: WorldRenderer,
        val diagnostics: WorldRendererDiagnosticsDelegate,
        val destroyedFaces: MutableList<String>,
        val scene: Scene,
        val dummyVb: VertexBuffer,
        val dummyIb: IndexBuffer,
    ) {
        fun face(label: String, vertexCount: Int = 24, indexCount: Int = 36): GpuFace = GpuFace(
            vb = dummyVb,
            ib = dummyIb,
            indexCount = indexCount,
            bounds = Box(0f, 0f, 0f, 0.5f, 0.5f, 0.5f),
            faceIndex = 0,
            vertexCount = vertexCount,
            sharedBufferHandle = SharedGpuBufferHandle(initialRefCount = 1) {
                destroyedFaces += label
            },
        )

        fun drawnObject(
            faces: List<GpuFace>,
            geometryKind: String,
            meshAssetId: String? = null,
            ownsFaces: Boolean = false,
        ): Drawn = Drawn(
            entity = 0,
            signature = 1,
            faces = faces,
            apps = List(faces.size) { null },
            owner = scene,
            ownsFaces = ownsFaces,
            meshAssetId = meshAssetId,
            geometryKind = geometryKind,
        )
    }

    private fun createFilamentHarness(): FilamentHarness {
        val unsafe = unsafeInstance()
        val renderer = unsafe.allocateInstance(WorldRenderer::class.java) as WorldRenderer
        val engine = unsafe.allocateInstance(Engine::class.java) as Engine
        setField(engine, "mNativeObject", 1L)
        setField(engine, "mRenderableManager", unsafe.allocateInstance(RenderableManager::class.java))
        val scene = unsafe.allocateInstance(Scene::class.java) as Scene
        val dummyVb = unsafe.allocateInstance(VertexBuffer::class.java) as VertexBuffer
        val dummyIb = unsafe.allocateInstance(IndexBuffer::class.java) as IndexBuffer
        val materials = unsafe.allocateInstance(Materials::class.java) as Materials
        val staticPool = StaticInstancePool(renderer)
        val hudRenderer = unsafe.allocateInstance(HudRenderer::class.java) as HudRenderer
        val rootTerrain = unsafe.allocateInstance(TerrainRenderer::class.java) as TerrainRenderer
        setField(rootTerrain, "chunkEntities", IntArray(TerrainChunkGrid.CHUNK_COUNT))
        val terrainCoordinator = MultiRegionTerrainCoordinator(rootTerrain)

        setField(materials, "retiredInstances", HashSet<Any>())
        setField(materials, "retiredMaterials", HashSet<Any>())
        setField(hudRenderer, "slots", LinkedHashMap<Long, Any>())
        setField(hudRenderer, "passCoordinator", unsafe.allocateInstance(SharedHudPassCoordinator::class.java))

        val diagnostics = WorldRendererDiagnosticsDelegate(renderer)
        val sceneSync = WorldRendererSceneSyncDelegate(renderer)
        val materialTexture = WorldRendererMaterialTextureDelegate(renderer)

        setField(renderer, "destroyed", false)
        setField(renderer, "engine", engine)
        setField(renderer, "scene", scene)
        setField(renderer, "materials", materials)
        setField(renderer, "staticInstancePool", staticPool)
        setField(renderer, "hudRenderer", hudRenderer)
        setField(renderer, "terrainCoordinator", terrainCoordinator)
        setField(renderer, "geometryWorker", BackgroundGeometryWorker())
        setField(renderer, "readyFlexGeometry", LinkedHashMap<SharedGeometryKey.Prim, Any>())
        setField(renderer, "readyFlexGeometryBytes", 0L)
        setField(renderer, "preparedStaticCandidateCache", PreparedStaticCandidateCache<Any>())
        setField(renderer, "sceneAddBatch", EntityBatchBuffer())
        setField(renderer, "sceneRemoveBatch", EntityBatchBuffer())
        setField(renderer, "drawn", HashMap<Long, Drawn>())
        setField(renderer, "neighborDrawn", HashMap<RegionObjectKey, Drawn>())
        setField(renderer, "textureDependencyIndex", SharedTextureDependencyIndex())
        setField(renderer, "scratchAffectedTextureKeys", HashSet<RegionObjectKey>())
        setField(renderer, "multiFaceBlendDrawn", ArrayList<Drawn>())
        setField(renderer, "parcelOverlayEntities", ArrayList<Int>())
        setField(renderer, "categoryBeaconEntities", ArrayList<Int>())
        setField(renderer, "categoryBeaconMaterials", java.util.EnumMap<BeaconCategory, MaterialInstance>(BeaconCategory::class.java))
        val session = unsafe.allocateInstance(ViewerSession::class.java) as ViewerSession
        setField(
            renderer,
            "physicsOverlayRenderer",
            FilamentPhysicsOverlayRenderer(
                session = session,
                meshes = unsafe.allocateInstance(MeshFetcher::class.java) as MeshFetcher,
            ),
        )
        setField(renderer, "arrayGhostOverlayRenderer", FilamentArrayGhostOverlayRenderer())
        setField(renderer, "sitTargetGhostOverlayRenderer", FilamentSitTargetGhostOverlayRenderer())
        setField(renderer, "parcelHighlightOverlayRenderer", FilamentParcelHighlightOverlayRenderer(session))
        setField(renderer, "cubemapGgxPrefilterPass", CubemapGgxPrefilterPass(engine = engine, materialProvider = { null }))
        setField(renderer, "avatarSilhouetteOverlays", HashMap<Long, Any>())
        setField(renderer, "ownedDrawnGeometryTracker", OwnedDrawnGeometryTracker())
        setField(renderer, "meshCache", BoundedGpuGeometryCache<MeshCacheKey, GpuFace>(32, 4L * 1024L * 1024L) { it.estimatedGpuBytes() })
        setField(renderer, "riggedMeshCache", BoundedGpuGeometryCache<RiggedMeshCacheKey, GpuFace>(32, 4L * 1024L * 1024L) { it.estimatedGpuBytes() })
        setField(renderer, "sculptCache", BoundedGpuGeometryCache<SharedGeometryKey.Sculpt, GpuFace>(32, 4L * 1024L * 1024L) { it.estimatedGpuBytes() })
        setField(
            renderer,
            "sharedAvatarMorphTargetBufferCache",
            SharedMorphTargetBufferCache<MorphTargetBuffer>(),
        )
        setField(renderer, "pickingSupport", createPickingSupport(unsafe))
        setField(renderer, "pendingGpuCacheFlush", PendingGpuCacheFlushSignal())
        setField(renderer, "_diagnosticsDelegate", diagnostics)
        setField(renderer, "_sceneSyncDelegate", sceneSync)
        setField(renderer, "_materialTextureDelegate", materialTexture)
        setField(renderer, "forceSync", false)

        return FilamentHarness(
            renderer = renderer,
            diagnostics = diagnostics,
            destroyedFaces = ArrayList(),
            scene = scene,
            dummyVb = dummyVb,
            dummyIb = dummyIb,
        )
    }

    private fun createGlesRenderer(): GlesWorldRenderer {
        val unsafe = unsafeInstance()
        val renderer = unsafe.allocateInstance(GlesWorldRenderer::class.java) as GlesWorldRenderer
        setField(renderer, "destroyed", false)
        setField(renderer, "pendingLocalTextureEviction", AtomicBoolean(false))
        setField(renderer, "pendingTextureEvictions", ConcurrentLinkedQueue<UUID>())
        setField(renderer, "pendingLocalMeshEviction", AtomicBoolean(false))
        setField(renderer, "pendingMeshEvictions", ConcurrentLinkedQueue<UUID>())
        setField(renderer, "pendingGpuCacheFlush", PendingGpuCacheFlushSignal())
        setField(renderer, "drawn", HashMap<Long, GlesDrawnObject>())
        setField(renderer, "neighborDrawn", HashMap<RegionObjectKey, GlesDrawnObject>())
        setField(renderer, "dynamicDrawnIndex", GlesDynamicDrawnIndex())
        setField(renderer, "pendingTextureIndex", GlesPendingTextureIndex())
        setField(renderer, "ownedDrawnGeometryTracker", GlesOwnedGeometryTracker())
        setField(renderer, "meshCache", BoundedGpuGeometryCache<GlesMeshCacheKey, GlesMeshBuffer>(32, 4L * 1024L * 1024L) { it.estimatedGpuBytes() })
        setField(renderer, "riggedMeshCache", BoundedGpuGeometryCache<RiggedMeshCacheKey, GlesMeshBuffer>(32, 4L * 1024L * 1024L) { it.estimatedGpuBytes() })
        setField(renderer, "sculptCache", BoundedGpuGeometryCache<SharedGeometryKey.Sculpt, GlesMeshBuffer>(32, 4L * 1024L * 1024L) { it.estimatedGpuBytes() })
        setField(renderer, "retainedDrawCache", RetainedGlesDrawCache<GlesMeshBuffer>())
        setField(renderer, "pickingSupport", createPickingSupport(unsafe))
        setField(renderer, "textures", null)
        setField(renderer, "hudPass", null)
        setField(renderer, "waterPrimRenderer", null)
        setField(renderer, "forceSync", false)
        return renderer
    }

    @Test
    fun resolveNeighborNonAvatarGeometryMetadataClassifiesMeshSculptFoliageAndPrim() {
        val meshAssetId = UUID.randomUUID()
        val sculptAssetId = UUID.randomUUID()

        val meshMeta = resolveNeighborNonAvatarGeometryMetadata(
            simObject(
                localId = 1L,
                pcode = PCode.PRIM,
                sculpt = SculptInfo(assetId = meshAssetId, type = 5),
            ),
        )
        assertEquals("LLMesh", meshMeta.geometryKind)
        assertEquals(meshAssetId.toString(), meshMeta.meshAssetId)

        val sculptMeta = resolveNeighborNonAvatarGeometryMetadata(
            simObject(
                localId = 2L,
                pcode = PCode.PRIM,
                sculpt = SculptInfo(assetId = sculptAssetId, type = 1),
            ),
        )
        assertEquals("Sculpt", sculptMeta.geometryKind)
        assertEquals(sculptAssetId.toString(), sculptMeta.meshAssetId)

        val treeMeta = resolveNeighborNonAvatarGeometryMetadata(
            simObject(localId = 3L, pcode = PCode.TREE),
        )
        assertEquals("Foliage", treeMeta.geometryKind)
        assertNull(treeMeta.meshAssetId)

        val grassMeta = resolveNeighborNonAvatarGeometryMetadata(
            simObject(localId = 4L, pcode = PCode.GRASS),
        )
        assertEquals("Foliage", grassMeta.geometryKind)
        assertNull(grassMeta.meshAssetId)

        val primMeta = resolveNeighborNonAvatarGeometryMetadata(
            simObject(localId = 5L, pcode = PCode.PRIM),
        )
        assertEquals("Prim", primMeta.geometryKind)
        assertNull(primMeta.meshAssetId)
    }

    @Test
    fun filamentFullGeometryFlushEvictsNeighborMeshAndSculptAndDestroysRetiredFaces() {
        val harness = createFilamentHarness()
        val r = harness.renderer

        val rootMeshId = UUID.randomUUID()
        val neighborMeshId = UUID.randomUUID()
        val neighborSculptId = UUID.randomUUID()

        val rootMeshFace = harness.face("root-mesh")
        val neighborMeshFace = harness.face("neighbor-mesh")
        val neighborSculptFace = harness.face("neighbor-sculpt")
        val neighborPrimFace = harness.face("neighbor-prim")
        val neighborFoliageFace = harness.face("neighbor-foliage")
        val neighborAvatarFace = harness.face("neighbor-avatar")
        val ownedNeighborMeshFace = harness.face("owned-neighbor-mesh", vertexCount = 40, indexCount = 60)

        r.meshCache.put(MeshCacheKey(rootMeshId, "high_lod", 0, null), listOf(rootMeshFace))
        r.meshCache.put(MeshCacheKey(neighborMeshId, "high_lod", 0, null), listOf(neighborMeshFace))
        r.sculptCache.put(SharedGeometryKey.Sculpt(neighborSculptId, 1, 0, 32, null), listOf(neighborSculptFace))

        val rootMeshDrawn = harness.drawnObject(listOf(rootMeshFace), geometryKind = "LLMesh", meshAssetId = rootMeshId.toString())
        val rootPrimDrawn = harness.drawnObject(listOf(harness.face("root-prim")), geometryKind = "Prim")
        r.drawn[10L] = rootMeshDrawn
        r.drawn[11L] = rootPrimDrawn

        val kMesh = RegionObjectKey(NEIGHBOR_HANDLE, 100L)
        val kSculpt = RegionObjectKey(NEIGHBOR_HANDLE, 101L)
        val kOwnedMesh = RegionObjectKey(NEIGHBOR_HANDLE, 102L)
        val kPrim = RegionObjectKey(NEIGHBOR_HANDLE, 103L)
        val kFoliage = RegionObjectKey(NEIGHBOR_HANDLE, 104L)
        val kAvatar = RegionObjectKey(NEIGHBOR_HANDLE, 105L)

        val neighborOwnedMeshDrawn = harness.drawnObject(
            faces = listOf(ownedNeighborMeshFace),
            geometryKind = "LLMesh",
            meshAssetId = UUID.randomUUID().toString(),
            ownsFaces = true,
        )
        val neighborOwnedPrimDrawn = harness.drawnObject(
            faces = listOf(neighborPrimFace),
            geometryKind = "Prim",
            ownsFaces = true,
        )
        r.neighborDrawn[kMesh] = harness.drawnObject(listOf(neighborMeshFace), geometryKind = "LLMesh", meshAssetId = neighborMeshId.toString())
        r.neighborDrawn[kSculpt] = harness.drawnObject(listOf(neighborSculptFace), geometryKind = "Sculpt", meshAssetId = neighborSculptId.toString())
        r.neighborDrawn[kOwnedMesh] = neighborOwnedMeshDrawn
        r.neighborDrawn[kPrim] = neighborOwnedPrimDrawn
        r.neighborDrawn[kFoliage] = harness.drawnObject(listOf(neighborFoliageFace), geometryKind = "Foliage")
        r.neighborDrawn[kAvatar] = harness.drawnObject(listOf(neighborAvatarFace), geometryKind = "NeighborAvatar")

        r.ownedDrawnGeometryTracker.onReplace(0L, neighborOwnedMeshDrawn.ownedGeometryBytes)
        r.ownedDrawnGeometryTracker.onReplace(0L, neighborOwnedPrimDrawn.ownedGeometryBytes)
        val expectedRemainingOwnedBytes = neighborOwnedPrimDrawn.ownedGeometryBytes
        assertTrue(neighborOwnedMeshDrawn.ownedGeometryBytes > 0L)

        r.invalidateGpuCaches(flushTextures = false, flushGeometry = true, flushMedia = false)
        harness.diagnostics.drainPendingGpuCacheFlush()

        // Root and neighbor LLMesh/Sculpt removed; Prim, Foliage, and NeighborAvatar preserved.
        assertFalse(10L in r.drawn)
        assertTrue(11L in r.drawn)
        assertFalse(kMesh in r.neighborDrawn)
        assertFalse(kSculpt in r.neighborDrawn)
        assertFalse(kOwnedMesh in r.neighborDrawn)
        assertTrue(kPrim in r.neighborDrawn)
        assertTrue(kFoliage in r.neighborDrawn)
        assertTrue(kAvatar in r.neighborDrawn)

        // All retired mesh and sculpt faces were destroyed, leaving zero pending retirements.
        assertEquals(0, r.meshCache.pendingRetirementCount)
        assertEquals(0, r.riggedMeshCache.pendingRetirementCount)
        assertEquals(0, r.sculptCache.pendingRetirementCount)
        assertEquals(
            setOf("root-mesh", "neighbor-mesh", "neighbor-sculpt", "owned-neighbor-mesh"),
            harness.destroyedFaces.toSet(),
        )
        assertEquals(expectedRemainingOwnedBytes, r.ownedDrawnGeometryTracker.totalBytes)
        assertTrue(r.forceSync)
    }

    @Test
    fun filamentLocalMeshEvictionRemovesMatchingNeighborEntriesAndDestroysRetiredFaces() {
        val harness = createFilamentHarness()
        val r = harness.renderer

        val targetLocalMeshId = syntheticLocalMeshId(10L)
        val otherLocalMeshId = syntheticLocalMeshId(11L)
        val remoteMeshId = UUID.randomUUID()

        val targetFace = harness.face("neighbor-local-target")
        val otherLocalFace = harness.face("neighbor-local-other")
        val remoteFace = harness.face("neighbor-remote")
        val ownedTargetFace = harness.face("neighbor-local-owned", vertexCount = 32, indexCount = 48)

        r.meshCache.put(MeshCacheKey(targetLocalMeshId, "high_lod", 0, null), listOf(targetFace))
        r.meshCache.put(MeshCacheKey(otherLocalMeshId, "high_lod", 0, null), listOf(otherLocalFace))
        r.meshCache.put(MeshCacheKey(remoteMeshId, "high_lod", 0, null), listOf(remoteFace))

        val kTarget = RegionObjectKey(NEIGHBOR_HANDLE, 200L)
        val kOwnedTarget = RegionObjectKey(NEIGHBOR_HANDLE, 201L)
        val kOtherLocal = RegionObjectKey(NEIGHBOR_HANDLE, 202L)
        val kRemote = RegionObjectKey(NEIGHBOR_HANDLE, 203L)
        val kAvatar = RegionObjectKey(NEIGHBOR_HANDLE, 204L)

        val ownedTargetDrawn = harness.drawnObject(
            faces = listOf(ownedTargetFace),
            geometryKind = "LLMesh",
            meshAssetId = targetLocalMeshId.toString(),
            ownsFaces = true,
        )
        r.neighborDrawn[kTarget] = harness.drawnObject(listOf(targetFace), geometryKind = "LLMesh", meshAssetId = targetLocalMeshId.toString())
        r.neighborDrawn[kOwnedTarget] = ownedTargetDrawn
        r.neighborDrawn[kOtherLocal] = harness.drawnObject(listOf(otherLocalFace), geometryKind = "LLMesh", meshAssetId = otherLocalMeshId.toString())
        r.neighborDrawn[kRemote] = harness.drawnObject(listOf(remoteFace), geometryKind = "LLMesh", meshAssetId = remoteMeshId.toString())
        r.neighborDrawn[kAvatar] = harness.drawnObject(listOf(harness.face("avatar")), geometryKind = "NeighborAvatar")
        r.ownedDrawnGeometryTracker.onReplace(0L, ownedTargetDrawn.ownedGeometryBytes)

        // 1. Targeted eviction of targetLocalMeshId removes only matching neighbor entries.
        harness.diagnostics.evictMeshes(listOf(targetLocalMeshId))
        harness.diagnostics.drainPendingGpuCacheFlush()

        assertFalse(kTarget in r.neighborDrawn)
        assertFalse(kOwnedTarget in r.neighborDrawn)
        assertTrue(kOtherLocal in r.neighborDrawn)
        assertTrue(kRemote in r.neighborDrawn)
        assertTrue(kAvatar in r.neighborDrawn)
        assertEquals(0, r.meshCache.pendingRetirementCount)
        assertEquals(setOf("neighbor-local-target", "neighbor-local-owned"), harness.destroyedFaces.toSet())
        assertEquals(0L, r.ownedDrawnGeometryTracker.totalBytes)
        assertTrue(r.forceSync)

        // 2. evictLocalMeshes removes remaining local neighbor mesh while preserving remote mesh & avatar.
        r.forceSync = false
        harness.diagnostics.evictLocalMeshes()
        harness.diagnostics.drainPendingGpuCacheFlush()

        assertFalse(kOtherLocal in r.neighborDrawn)
        assertTrue(kRemote in r.neighborDrawn)
        assertTrue(kAvatar in r.neighborDrawn)
        assertEquals(0, r.meshCache.pendingRetirementCount)
        assertTrue("neighbor-local-other" in harness.destroyedFaces)
        assertFalse("neighbor-remote" in harness.destroyedFaces)
        assertTrue(r.forceSync)
    }

    @Test
    fun glesFullGeometryFlushEvictsNeighborMeshAndSculptClearsIndexesAndDestroysBuffers() {
        val previousGlOps = GlesGeometryBuilder.glOps
        val recordingOps = RecordingGlesGeometryGlOps()
        GlesGeometryBuilder.glOps = recordingOps
        try {
            val r = createGlesRenderer()

            val rootMeshId = UUID.randomUUID()
            val neighborMeshId = UUID.randomUUID()
            val neighborSculptId = UUID.randomUUID()

            val rootMeshBuf = makeGlesMeshBuffer(vbo = 101, ibo = 102)
            val neighborMeshBuf = makeGlesMeshBuffer(vbo = 201, ibo = 202, vao = 203)
            val neighborSculptBuf = makeGlesMeshBuffer(vbo = 301, ibo = 302)
            val neighborOwnedMeshBuf = makeGlesMeshBuffer(vbo = 401, ibo = 402)
            val neighborPrimBuf = makeGlesMeshBuffer(vbo = 501, ibo = 502)
            val neighborAvatarBuf = makeGlesMeshBuffer(vbo = 601, ibo = 602)

            r.meshCache.put(GlesMeshCacheKey(rootMeshId, "high_lod", 0, null), listOf(rootMeshBuf))
            r.meshCache.put(GlesMeshCacheKey(neighborMeshId, "high_lod", 0, null), listOf(neighborMeshBuf))
            r.sculptCache.put(SharedGeometryKey.Sculpt(neighborSculptId, 1, 0, 32, null), listOf(neighborSculptBuf))

            val rootMeshDrawn = GlesDrawnObject(
                localId = 10L,
                signature = 1,
                faces = listOf(rootMeshBuf),
                apps = listOf(null),
                meshAssetId = rootMeshId.toString(),
                geometryKind = "LLMesh",
            )
            r.drawn[10L] = rootMeshDrawn

            val kMesh = RegionObjectKey(NEIGHBOR_HANDLE, 300L)
            val kSculpt = RegionObjectKey(NEIGHBOR_HANDLE, 301L)
            val kOwnedMesh = RegionObjectKey(NEIGHBOR_HANDLE, 302L)
            val kPrim = RegionObjectKey(NEIGHBOR_HANDLE, 303L)
            val kAvatar = RegionObjectKey(NEIGHBOR_HANDLE, 304L)

            val neighborMeshDrawn = GlesDrawnObject(
                localId = 300L,
                signature = 1,
                faces = listOf(neighborMeshBuf),
                apps = listOf(null),
                meshAssetId = neighborMeshId.toString(),
                geometryKind = "LLMesh",
            )
            val neighborSculptDrawn = GlesDrawnObject(
                localId = 301L,
                signature = 1,
                faces = listOf(neighborSculptBuf),
                apps = listOf(null),
                meshAssetId = neighborSculptId.toString(),
                geometryKind = "Sculpt",
            )
            val neighborOwnedMeshDrawn = GlesDrawnObject(
                localId = 302L,
                signature = 1,
                faces = listOf(neighborOwnedMeshBuf),
                apps = listOf(null),
                ownsFaces = true,
                meshAssetId = UUID.randomUUID().toString(),
                geometryKind = "LLMesh",
            )
            val neighborPrimDrawn = GlesDrawnObject(
                localId = 303L,
                signature = 1,
                faces = listOf(neighborPrimBuf),
                apps = listOf(null),
                ownsFaces = true,
                geometryKind = "Prim",
            )
            val neighborAvatarDrawn = GlesDrawnObject(
                localId = 304L,
                signature = 1,
                faces = listOf(neighborAvatarBuf),
                apps = listOf(null),
                geometryKind = "AvatarJellyDoll",
            )

            r.neighborDrawn[kMesh] = neighborMeshDrawn
            r.neighborDrawn[kSculpt] = neighborSculptDrawn
            r.neighborDrawn[kOwnedMesh] = neighborOwnedMeshDrawn
            r.neighborDrawn[kPrim] = neighborPrimDrawn
            r.neighborDrawn[kAvatar] = neighborAvatarDrawn

            val meshTex = UUID.randomUUID()
            val sculptTex = UUID.randomUUID()
            val primTex = UUID.randomUUID()
            r.pendingTextureIndex.record(meshTex, kMesh)
            r.pendingTextureIndex.record(sculptTex, kSculpt)
            r.pendingTextureIndex.record(primTex, kPrim)

            r.ownedDrawnGeometryTracker.onReplace(null, neighborOwnedMeshDrawn)
            r.ownedDrawnGeometryTracker.onReplace(null, neighborPrimDrawn)
            val expectedRemainingOwnedBytes = neighborPrimDrawn.ownedGeometryBytes

            r.invalidateGpuCaches(flushTextures = false, flushGeometry = true, flushMedia = false)
            r.drainPendingGpuCacheFlush()

            assertFalse(10L in r.drawn)
            assertFalse(kMesh in r.neighborDrawn)
            assertFalse(kSculpt in r.neighborDrawn)
            assertFalse(kOwnedMesh in r.neighborDrawn)
            assertTrue(kPrim in r.neighborDrawn)
            assertTrue(kAvatar in r.neighborDrawn)

            // Pending texture index cleared for removed neighbor entries, preserved for prim.
            val affected = HashSet<RegionObjectKey>()
            assertFalse(r.pendingTextureIndex.collectAffectedObjects(setOf(meshTex, sculptTex), affected))
            assertTrue(r.pendingTextureIndex.collectAffectedObjects(setOf(primTex), affected))
            assertEquals(setOf(kPrim), affected)

            // Retired buffers destroyed with zero pending retirements; unaffected buffers untouched.
            assertEquals(0, r.meshCache.pendingRetirementCount)
            assertEquals(0, r.riggedMeshCache.pendingRetirementCount)
            assertEquals(0, r.sculptCache.pendingRetirementCount)
            assertEquals(setOf(101, 102, 201, 202, 301, 302, 401, 402), recordingOps.deletedBuffers.toSet())
            assertEquals(listOf(203), recordingOps.deletedVertexArrays)
            assertEquals(expectedRemainingOwnedBytes, r.ownedDrawnGeometryTracker.totalBytes)
            assertTrue(r.forceSync)
        } finally {
            GlesGeometryBuilder.glOps = previousGlOps
        }
    }

    @Test
    fun glesLocalMeshEvictionRemovesMatchingNeighborEntriesClearsPendingTexturesAndDestroysBuffers() {
        val previousGlOps = GlesGeometryBuilder.glOps
        val recordingOps = RecordingGlesGeometryGlOps()
        GlesGeometryBuilder.glOps = recordingOps
        try {
            val r = createGlesRenderer()

            val targetLocalId = syntheticLocalMeshId(20L)
            val otherLocalId = syntheticLocalMeshId(21L)
            val remoteMeshId = UUID.randomUUID()

            val targetBuf = makeGlesMeshBuffer(vbo = 701, ibo = 702)
            val otherLocalBuf = makeGlesMeshBuffer(vbo = 711, ibo = 712)
            val remoteBuf = makeGlesMeshBuffer(vbo = 721, ibo = 722)
            val ownedTargetBuf = makeGlesMeshBuffer(vbo = 731, ibo = 732)

            r.meshCache.put(GlesMeshCacheKey(targetLocalId, "high_lod", 0, null), listOf(targetBuf))
            r.meshCache.put(GlesMeshCacheKey(otherLocalId, "high_lod", 0, null), listOf(otherLocalBuf))
            r.meshCache.put(GlesMeshCacheKey(remoteMeshId, "high_lod", 0, null), listOf(remoteBuf))

            val kTarget = RegionObjectKey(NEIGHBOR_HANDLE, 400L)
            val kOwnedTarget = RegionObjectKey(NEIGHBOR_HANDLE, 401L)
            val kOtherLocal = RegionObjectKey(NEIGHBOR_HANDLE, 402L)
            val kRemote = RegionObjectKey(NEIGHBOR_HANDLE, 403L)

            val ownedTargetDrawn = GlesDrawnObject(
                localId = 401L,
                signature = 1,
                faces = listOf(ownedTargetBuf),
                apps = listOf(null),
                ownsFaces = true,
                meshAssetId = targetLocalId.toString(),
                geometryKind = "LLMesh",
            )
            r.neighborDrawn[kTarget] = GlesDrawnObject(
                localId = 400L,
                signature = 1,
                faces = listOf(targetBuf),
                apps = listOf(null),
                meshAssetId = targetLocalId.toString(),
                geometryKind = "LLMesh",
            )
            r.neighborDrawn[kOwnedTarget] = ownedTargetDrawn
            r.neighborDrawn[kOtherLocal] = GlesDrawnObject(
                localId = 402L,
                signature = 1,
                faces = listOf(otherLocalBuf),
                apps = listOf(null),
                meshAssetId = otherLocalId.toString(),
                geometryKind = "LLMesh",
            )
            r.neighborDrawn[kRemote] = GlesDrawnObject(
                localId = 403L,
                signature = 1,
                faces = listOf(remoteBuf),
                apps = listOf(null),
                meshAssetId = remoteMeshId.toString(),
                geometryKind = "LLMesh",
            )

            val targetTex = UUID.randomUUID()
            val otherLocalTex = UUID.randomUUID()
            val remoteTex = UUID.randomUUID()
            r.pendingTextureIndex.record(targetTex, kTarget)
            r.pendingTextureIndex.record(otherLocalTex, kOtherLocal)
            r.pendingTextureIndex.record(remoteTex, kRemote)
            r.ownedDrawnGeometryTracker.onReplace(null, ownedTargetDrawn)

            // 1. Targeted eviction of targetLocalId.
            r.evictMeshes(listOf(targetLocalId))
            r.drainPendingGpuCacheFlush()

            assertFalse(kTarget in r.neighborDrawn)
            assertFalse(kOwnedTarget in r.neighborDrawn)
            assertTrue(kOtherLocal in r.neighborDrawn)
            assertTrue(kRemote in r.neighborDrawn)
            assertEquals(0, r.meshCache.pendingRetirementCount)
            assertEquals(setOf(701, 702, 731, 732), recordingOps.deletedBuffers.toSet())
            assertEquals(0L, r.ownedDrawnGeometryTracker.totalBytes)

            val affected = HashSet<RegionObjectKey>()
            assertFalse(r.pendingTextureIndex.collectAffectedObjects(setOf(targetTex), affected))
            assertTrue(r.pendingTextureIndex.collectAffectedObjects(setOf(otherLocalTex, remoteTex), affected))
            assertEquals(setOf(kOtherLocal, kRemote), affected)
            assertTrue(r.forceSync)

            // 2. evictLocalMeshes removes otherLocalId while preserving remoteMeshId.
            r.forceSync = false
            r.evictLocalMeshes()
            r.drainPendingGpuCacheFlush()

            assertFalse(kOtherLocal in r.neighborDrawn)
            assertTrue(kRemote in r.neighborDrawn)
            assertEquals(0, r.meshCache.pendingRetirementCount)
            assertTrue(711 in recordingOps.deletedBuffers)
            assertTrue(712 in recordingOps.deletedBuffers)
            assertFalse(721 in recordingOps.deletedBuffers)

            affected.clear()
            assertFalse(r.pendingTextureIndex.collectAffectedObjects(setOf(otherLocalTex), affected))
            assertTrue(r.pendingTextureIndex.collectAffectedObjects(setOf(remoteTex), affected))
            assertEquals(setOf(kRemote), affected)
            assertTrue(r.forceSync)
        } finally {
            GlesGeometryBuilder.glOps = previousGlOps
        }
    }
}

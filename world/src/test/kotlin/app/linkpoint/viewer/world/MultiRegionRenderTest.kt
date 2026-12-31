package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.RegionWorldStore
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.TerrainInfo
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.parseOverridePayload
import app.linkpoint.core.terrain.Heightmap
import app.linkpoint.core.terrain.TerrainComposition
import app.linkpoint.core.terrain.TerrainPatch
import app.linkpoint.core.terrain.TerrainRebuildThrottle
import app.linkpoint.viewer.world.gles.GlesTerrainChunkSink
import app.linkpoint.viewer.world.gles.GlesTerrainChunkUpdater
import app.linkpoint.viewer.world.gles.syncNeighborSceneStructuralVersions
import app.linkpoint.viewer.world.shared.MultiRegionRenderPolicy
import app.linkpoint.viewer.world.shared.RegionObjectKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class MultiRegionRenderTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun handleOf(gridX: Int, gridY: Int): Long = (gridX.toLong() * 256L shl 32) or (gridY.toLong() * 256L)

    private fun filledHeightmap(heightFn: (x: Int, y: Int) -> Float): Heightmap {
        val h = Heightmap()
        for (py in 0 until Heightmap.PATCHES_PER_EDGE) {
            for (px in 0 until Heightmap.PATCHES_PER_EDGE) {
                val arr = FloatArray(16 * 16)
                for (ly in 0 until 16) {
                    for (lx in 0 until 16) {
                        arr[ly * 16 + lx] = heightFn(px * 16 + lx, py * 16 + ly)
                    }
                }
                h.put(TerrainPatch(x = px, y = py, heights = arr))
            }
        }
        return h
    }

    @Test
    fun terrainEdgeStitcherBridgesEastNorthAndDiagonalBordersContinuously() {
        val rootHandle = handleOf(1000, 1000)
        val eastHandle = handleOf(1001, 1000)
        val northHandle = handleOf(1000, 1001)
        val neHandle = handleOf(1001, 1001)

        // Smooth planar ramp z = 10 + 0.1 * globalX + 0.2 * globalY across all 4 regions
        val rootH = filledHeightmap { x, y -> 10f + 0.1f * x + 0.2f * y }
        val eastH = filledHeightmap { x, y -> 10f + 0.1f * (256 + x) + 0.2f * y }
        val northH = filledHeightmap { x, y -> 10f + 0.1f * x + 0.2f * (256 + y) }
        val neH = filledHeightmap { x, y -> 10f + 0.1f * (256 + x) + 0.2f * (256 + y) }

        val store = RegionWorldStore()
        store.getOrCreate(eastHandle).getOrCreateHeightmap().copyFrom(eastH)
        store.getOrCreate(northHandle).getOrCreateHeightmap().copyFrom(northH)
        store.getOrCreate(neHandle).getOrCreateHeightmap().copyFrom(neH)

        val rootRegion = RegionInfo(name = "Root", access = 13, handle = rootHandle, waterHeight = 20f)
        val snapshots = TerrainEdgeStitcher.buildRegionSnapshots(
            rootHandle = rootHandle,
            rootRegion = rootRegion,
            rootHeightmap = rootH,
            neighbors = store.neighborEntries(excludeHandle = rootHandle),
        )
        val rootNeighbors = TerrainEdgeStitcher.resolveAdjacentHeights(
            targetHandle = rootHandle,
            targetSizeX = 256f,
            targetSizeY = 256f,
            candidates = snapshots,
        )!!
        assertTrue(rootNeighbors.hasEast)
        assertTrue(rootNeighbors.hasNorth)
        assertTrue(rootNeighbors.northEast != null)

        // Build NE-most chunk (cx=7, cy=7) of root with stitching, and SW-most chunk (cx=0, cy=0) of NE neighbor at offset (256, 256)
        val rootSnap = rootH.snapshotHeights()
        val neSnap = neH.snapshotHeights()
        val rootNeChunk = TerrainChunkGrid.buildChunkMesh(
            heights = rootSnap,
            cx = 7,
            cy = 7,
            step = TerrainLodPolicy.STEP_FULL,
            includeSkirts = false,
            offsetX = 0f,
            offsetY = 0f,
            neighbors = rootNeighbors,
        )
        val neSwChunk = TerrainChunkGrid.buildChunkMesh(
            heights = neSnap,
            cx = 0,
            cy = 0,
            step = TerrainLodPolicy.STEP_FULL,
            includeSkirts = false,
            offsetX = 256f,
            offsetY = 256f,
            neighbors = TerrainEdgeStitcher.resolveAdjacentHeights(
                targetHandle = neHandle,
                targetSizeX = 256f,
                targetSizeY = 256f,
                candidates = snapshots,
            ),
        )

        fun findVertex(face: MeshFace, tx: Float, ty: Float): Triple<Float, Float, Float> {
            for (i in 0 until face.vertexCount) {
                val vx = face.positions[i * 3]
                val vy = face.positions[i * 3 + 1]
                if (kotlin.math.abs(vx - tx) < 0.01f && kotlin.math.abs(vy - ty) < 0.01f) {
                    return Triple(face.positions[i * 3 + 2], face.normals[i * 3], face.normals[i * 3 + 2])
                }
            }
            error("Vertex ($tx, $ty) not found")
        }

        val (rootZ, rootNx, rootNz) = findVertex(rootNeChunk, 256f, 256f)
        val (neZ, neNx, neNz) = findVertex(neSwChunk, 256f, 256f)
        assertEquals("NE corner height must stitch seamlessly", neZ, rootZ, 0.001f)
        assertEquals("NE corner normal X must match seamlessly", neNx, rootNx, 0.01f)
        assertEquals("NE corner normal Z must match seamlessly", neNz, rootNz, 0.01f)
    }

    @Test
    fun filamentAndGlesControllersSupportNeighborOffsetZeroShadowsAndBorderRebuild() {
        val h = filledHeightmap { _, _ -> 25f }
        val uploadedCastShadows = mutableListOf<Boolean>()
        val updatedChunks = mutableListOf<Int>()
        val filamentSink = object : FilamentTerrainChunkSink<Int> {
            private var next = 1
            override fun chunkVertexCount(chunk: Int): Int = 1089
            override fun chunkIndexCount(chunk: Int): Int = 6144
            override fun updateChunkVertices(chunkIdx: Int, chunk: Int, face: MeshFace): Boolean {
                updatedChunks += chunkIdx
                return true
            }

            override fun uploadChunk(chunkIdx: Int, face: MeshFace, castShadows: Boolean): Int {
                uploadedCastShadows += castShadows
                return next++
            }

            override fun setChunkCastShadows(chunkIdx: Int, chunk: Int, castShadows: Boolean) {
                uploadedCastShadows += castShadows
            }

            override fun destroyChunk(chunkIdx: Int, chunk: Int) = Unit
            override fun uploadComposition(heights: FloatArray, info: TerrainInfo?, gridX: Int, gridY: Int) = Unit
        }
        val controller = FilamentTerrainChunkController(
            sink = filamentSink,
            throttle = TerrainRebuildThrottle(cooldownNanos = 0L),
            defaultMaxChunksPerFrame = 64,
            shadowRadiusMeters = 0f,
        )
        val res1 = controller.update(
            h = h,
            info = null,
            gridX = 1001,
            gridY = 1000,
            nowNanos = 1_000_000L,
            camX = 240f,
            camY = 128f,
            camZ = 30f,
            maxChunksPerFrame = 64,
            shadowRadiusMeters = 0f,
            offsetX = 256f,
            offsetY = 0f,
            neighbors = null,
        )
        assertEquals(64, res1.rebuiltChunks)
        assertTrue("Neighbor terrain with shadowRadiusMeters=0 must never cast shadows", uploadedCastShadows.all { !it })

        // Now supply a neighbor version change -> only the 28 border chunks should be dirtied and rebuilt
        updatedChunks.clear()
        val eastHeights = FloatArray(Heightmap.SIZE * Heightmap.SIZE) { 25f }
        val res2 = controller.update(
            h = h,
            info = null,
            gridX = 1001,
            gridY = 1000,
            nowNanos = 2_000_000_000L,
            camX = 240f,
            camY = 128f,
            camZ = 30f,
            maxChunksPerFrame = 64,
            shadowRadiusMeters = 0f,
            offsetX = 256f,
            offsetY = 0f,
            neighbors = AdjacentTerrainHeights(east = eastHeights, version = 42L),
        )
        assertEquals("Only 28 border chunks of 8x8 grid should rebuild on neighbor border change", 28, res2.rebuiltChunks)

        // Verify GLES updater also marks 28 border chunks on neighbor update
        val glesSink = object : GlesTerrainChunkSink<Int> {
            private var next = 1
            override fun chunkVertexCount(chunk: Int): Int = 0
            override fun chunkIndexCount(chunk: Int): Int = 0
            override fun updateChunkVertices(chunk: Int, face: MeshFace): Boolean = false
            override fun uploadChunk(face: MeshFace): Int = next++
            override fun destroyChunk(chunk: Int) = Unit
            override fun uploadComposition(
                size: Int,
                bytes: ByteArray,
                rect: TerrainComposition.DirtyRect,
                fullUpload: Boolean,
            ): Boolean = true
        }
        val glesUpdater = GlesTerrainChunkUpdater(
            sink = glesSink,
            throttle = TerrainRebuildThrottle(cooldownNanos = 0L),
            defaultMaxChunksPerFrame = 64,
        )
        val glesInitial = glesUpdater.update(
            h = h,
            info = null,
            gridX = 1001,
            gridY = 1000,
            nowNanos = 1_000_000L,
            maxChunksPerFrame = 64,
            offsetX = 256f,
            offsetY = 0f,
            neighbors = null,
        )
        assertEquals(64, glesInitial)
        val glesBorderRebuilt = glesUpdater.update(
            h = h,
            info = null,
            gridX = 1001,
            gridY = 1000,
            nowNanos = 2_000_000_000L,
            maxChunksPerFrame = 64,
            offsetX = 256f,
            offsetY = 0f,
            neighbors = AdjacentTerrainHeights(east = eastHeights, version = 99L),
        )
        assertEquals(28, glesBorderRebuilt)
    }

    @Test
    fun multiRegionRenderPolicyIsolatesKeysEnforcesTierCapsAndOffsetsWorldPositions() {
        val rootHandle = handleOf(1000, 1000)
        val eastHandle = handleOf(1001, 1000)
        val northHandle = handleOf(1000, 1001)

        // Same localId in two different regions must produce distinct RegionObjectKeys
        assertNotEquals(RegionObjectKey(eastHandle, 42L), RegionObjectKey(northHandle, 42L))

        val selfId = UUID.randomUUID()
        val store = RegionWorldStore()
        val east = store.getOrCreate(eastHandle)
        // Add self avatar (must be excluded) and 20 neighbor prims
        east.getOrCreateScene().putObject(
            SimObject(
                localId = 1L,
                fullId = selfId,
                pcode = PCode.AVATAR,
                position = Vec3(5f, 128f, 25f),
                rotation = Quat.IDENTITY,
                scale = Vec3(0.5f, 0.5f, 1.8f),
            ),
        )
        for (i in 1..20) {
            east.getOrCreateScene().putObject(
                SimObject(
                    localId = 100L + i,
                    fullId = UUID.randomUUID(),
                    pcode = PCode.PRIM,
                    position = Vec3(i.toFloat(), 128f, 25f),
                    rotation = Quat.IDENTITY,
                    scale = Vec3(1f, 1f, 1f),
                ),
            )
        }

        val constrainedCaps = MultiRegionRenderPolicy.resolveCaps(DeviceTier.CONSTRAINED)
        val highEndCaps = MultiRegionRenderPolicy.resolveCaps(DeviceTier.HIGH_END)
        assertTrue(constrainedCaps.maxNeighborObjects < highEndCaps.maxNeighborObjects)

        val candidates = MultiRegionRenderPolicy.collectVisibleNeighborCandidates(
            rootHandle = rootHandle,
            worldRegions = store,
            camX = 250f,
            camY = 128f,
            camZ = 25f,
            drawDistanceMeters = 128f,
            culler = null,
            selfAvatarId = selfId,
            derenderedIds = emptySet(),
            caps = constrainedCaps.copy(maxNeighborObjects = 5),
            nowNanos = 1_000_000L,
        )
        assertEquals("Must enforce maxNeighborObjects cap", 5, candidates.size)
        assertFalse("Self avatar must be excluded from neighbor candidates", candidates.any { it.obj.fullId == selfId })
        assertEquals("Nearest neighbor prim must be at offset 256 + 1 = 257", 257f, candidates[0].worldPos.x, 0.01f)
    }

    @Test
    fun renderPolicyAndTerrainStitcherHandleMutedNeighborEntriesWithoutAllocatingPayloads() {
        val rootHandle = handleOf(1000, 1000)
        val eastHandle = handleOf(1001, 1000)
        val westHandle = handleOf(999, 1000)
        val store = RegionWorldStore()
        val east = store.getOrCreate(eastHandle)
        val west = store.getOrCreate(westHandle)
        assertFalse(east.hasScene)
        assertFalse(east.hasHeightmap)
        assertFalse(west.hasScene)
        assertFalse(west.hasHeightmap)

        val rootRegion = RegionInfo(name = "Root", access = 13, handle = rootHandle, waterHeight = 20f)
        val rootHeightmap = filledHeightmap { _, _ -> 20f }
        val snapshots = TerrainEdgeStitcher.buildRegionSnapshots(
            rootHandle = rootHandle,
            rootRegion = rootRegion,
            rootHeightmap = rootHeightmap,
            neighbors = store.neighborEntries(excludeHandle = rootHandle),
        )
        assertEquals("Only root heightmap should be included when neighbors are muted", 1, snapshots.size)

        val candidates = MultiRegionRenderPolicy.collectVisibleNeighborCandidates(
            rootHandle = rootHandle,
            worldRegions = store,
            camX = 250f,
            camY = 128f,
            camZ = 25f,
            drawDistanceMeters = 128f,
            culler = null,
            selfAvatarId = null,
            derenderedIds = emptySet(),
            caps = MultiRegionRenderPolicy.resolveCaps(DeviceTier.CONSTRAINED),
            nowNanos = 1_000_000L,
        )
        assertTrue(candidates.isEmpty())
        assertFalse("Reading muted neighbor must not allocate SceneStore", east.hasScene)
        assertFalse("Reading muted neighbor must not allocate Heightmap", east.hasHeightmap)
        assertFalse("Reading muted neighbor must not allocate SceneStore", west.hasScene)
        assertFalse("Reading muted neighbor must not allocate Heightmap", west.hasHeightmap)
    }

    @Test
    fun collidingLocalIdOverridesStayIsolatedBetweenRootAndNeighborScenes() {
        val sharedLocalId = 42L
        val rootScene = SceneStore()
        val neighborScene = SceneStore()
        val prim = SimObject(
            localId = sharedLocalId,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            position = Vec3(10f, 10f, 25f),
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 1f),
        )
        rootScene.putObject(prim)
        neighborScene.putObject(prim.copy(fullId = UUID.randomUUID()))

        rootScene.applyOverride(
            parseOverridePayload("{'id':i42,'te':[i0],'od':[{'rf':r0.15}]}".toByteArray(Charsets.UTF_8)),
        )
        neighborScene.applyOverride(
            parseOverridePayload("{'id':i42,'te':[i0],'od':[{'rf':r0.9}]}".toByteArray(Charsets.UTF_8)),
        )

        val rootSig = computeWorldObjectSignature(
            o = prim,
            meshLod = null,
            ownerKey = 0L,
            attachmentPoint = 0,
            gpuSkinningEnabled = false,
            cpuSkinRequired = false,
            pbrOverridesHash = rootScene.overridesFor(sharedLocalId)?.hashCode() ?: 0,
            animeshRootLocalId = 0L,
            foliageTerrainKey = 0L,
            isJellyDolled = false,
        )
        val neighborSigBefore = computeWorldObjectSignature(
            o = prim,
            meshLod = null,
            ownerKey = 0L,
            attachmentPoint = 0,
            gpuSkinningEnabled = false,
            cpuSkinRequired = false,
            pbrOverridesHash = neighborScene.overridesFor(sharedLocalId)?.hashCode() ?: 0,
            animeshRootLocalId = 0L,
            foliageTerrainKey = 0L,
            isJellyDolled = false,
        )
        assertNotEquals("Root and neighbor signatures must reflect their own SceneStore overrides", rootSig, neighborSigBefore)

        val rootResolved = ResolvedPbr.resolve(null, rootScene.overridesFor(sharedLocalId)?.get(0))
        val neighborResolved = ResolvedPbr.resolve(null, neighborScene.overridesFor(sharedLocalId)?.get(0))
        assertEquals(0.15f, rootResolved.roughness, 0.001f)
        assertEquals(0.9f, neighborResolved.roughness, 0.001f)

        // Updating neighbor override changes neighbor signature without disturbing root signature.
        neighborScene.applyOverride(
            parseOverridePayload("{'id':i42,'te':[i0],'od':[{'rf':r0.5}]}".toByteArray(Charsets.UTF_8)),
        )
        val neighborSigAfter = computeWorldObjectSignature(
            o = prim,
            meshLod = null,
            ownerKey = 0L,
            attachmentPoint = 0,
            gpuSkinningEnabled = false,
            cpuSkinRequired = false,
            pbrOverridesHash = neighborScene.overridesFor(sharedLocalId)?.hashCode() ?: 0,
            animeshRootLocalId = 0L,
            foliageTerrainKey = 0L,
            isJellyDolled = false,
        )
        assertNotEquals("Neighbor override update must change neighbor object signature", neighborSigBefore, neighborSigAfter)
    }

    @Test
    fun glesNeighborStructuralVersionTrackerDetectsOverrideUpdatesAndEviction() {
        val eastHandle = handleOf(1001, 1000)
        val eastScene = SceneStore()
        val tracked = HashMap<Long, Long>()

        // Initial registration marks dirty so initial neighbor draw items are built.
        assertTrue(syncNeighborSceneStructuralVersions(tracked, mapOf(eastHandle to eastScene)))
        // Steady state with unchanged structuralVersion must not trigger redundant invalidations.
        assertFalse(syncNeighborSceneStructuralVersions(tracked, mapOf(eastHandle to eastScene)))

        // Applying a 0x4175 override bumps eastScene.structuralVersion and triggers invalidation.
        eastScene.applyOverride(
            parseOverridePayload("{'id':i42,'te':[i0],'od':[{'rf':r0.65}]}".toByteArray(Charsets.UTF_8)),
        )
        assertTrue(
            "Neighbor 0x4175 override must trigger GLES retainedDrawCache invalidation",
            syncNeighborSceneStructuralVersions(tracked, mapOf(eastHandle to eastScene)),
        )
        assertFalse(syncNeighborSceneStructuralVersions(tracked, mapOf(eastHandle to eastScene)))

        // Removing the neighbor region clears its tracked entry and reports change.
        assertTrue(syncNeighborSceneStructuralVersions(tracked, emptyMap()))
        assertTrue(tracked.isEmpty())
        assertFalse(syncNeighborSceneStructuralVersions(tracked, emptyMap()))
    }
}

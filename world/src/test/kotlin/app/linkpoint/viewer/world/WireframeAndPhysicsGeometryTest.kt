package app.linkpoint.viewer.world

import app.linkpoint.core.scene.ObjectPhysicsData
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.gles.GlesGeometryBuilder
import app.linkpoint.viewer.world.gles.GlesMeshBuffer
import app.linkpoint.viewer.world.shared.PhysicsOverlayCollector
import app.linkpoint.viewer.world.shared.PhysicsShapeOverlayPalette
import app.linkpoint.viewer.world.shared.WireframeEdgeIndexBuilder
import app.linkpoint.viewer.world.shared.trimPhysicsOverlayGpuCache
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Collections
import java.util.IdentityHashMap
import java.util.UUID

class WireframeAndPhysicsGeometryTest {

    @Test
    fun wireframeEdgeIndexBuilderDeduplicatesSharedEdgesAndSkipsDegenerateTriangles() {
        // Two triangles forming a quad (0,1,2) and (2,1,3): 5 unique edges (10 line indices), not 6.
        val quadTriangles = intArrayOf(
            0, 1, 2,
            2, 1, 3,
            // Degenerate triangle (4, 4, 5) should be skipped.
            4, 4, 5,
        )
        val lineIndices = WireframeEdgeIndexBuilder.buildLineIndices(quadTriangles)
        assertEquals(10, lineIndices.size)

        val edges = HashSet<Pair<Int, Int>>()
        var i = 0
        while (i < lineIndices.size) {
            val a = minOf(lineIndices[i], lineIndices[i + 1])
            val b = maxOf(lineIndices[i], lineIndices[i + 1])
            assertTrue("Duplicate edge ($a, $b)", edges.add(a to b))
            i += 2
        }
        assertEquals(
            setOf(0 to 1, 1 to 2, 0 to 2, 1 to 3, 2 to 3),
            edges,
        )
    }

    @Test
    fun unitBoxFaceHasValidTriangulatedGeometryAndWireframeEdges() {
        val box = WireframeEdgeIndexBuilder.buildUnitBoxFace()
        assertEquals(8, box.vertexCount)
        assertEquals(36, box.indices.size)
        val edges = WireframeEdgeIndexBuilder.buildLineIndices(box.indices)
        assertTrue("Expected positive edge indices", edges.isNotEmpty())
        assertEquals(0, edges.size % 2)
    }

    @Test
    fun physicsShapeOverlayPaletteColorsMatchPrimConvexHullAndNone() {
        val primFill = PhysicsShapeOverlayPalette.fillColor(ObjectPhysicsData.PHYSICS_SHAPE_PRIM, 0.35f)
        val convexFill = PhysicsShapeOverlayPalette.fillColor(ObjectPhysicsData.PHYSICS_SHAPE_CONVEX_HULL, 0.35f)
        val noneFill = PhysicsShapeOverlayPalette.fillColor(ObjectPhysicsData.PHYSICS_SHAPE_NONE, 0.35f)

        assertNotEquals(primFill, convexFill)
        assertNotEquals(convexFill, noneFill)
        assertEquals(0.35f, primFill.a, 0.001f)
        assertTrue(PhysicsShapeOverlayPalette.wireColor(ObjectPhysicsData.PHYSICS_SHAPE_PRIM, 0.35f).a > primFill.a)
    }

    @Test
    fun physicsOverlayCollectorFiltersRangeExcludesAvatarsAndCollectsMissingPhysicsIds() {
        val scene = SceneStore()
        val nearPrimId = UUID.fromString("00000000-0000-0000-0000-000000000001")
        val nearMeshId = UUID.fromString("00000000-0000-0000-0000-000000000002")
        val meshAssetId = UUID.fromString("00000000-0000-0000-0000-000000000099")
        val farPrimId = UUID.fromString("00000000-0000-0000-0000-000000000003")

        scene.putForTest(
            SimObject(
                localId = 1L,
                fullId = nearPrimId,
                position = Vec3(10f, 0f, 0f),
                physicsData = ObjectPhysicsData(
                    physicsShapeType = ObjectPhysicsData.PHYSICS_SHAPE_PRIM,
                ),
            ),
        )
        scene.putForTest(
            SimObject(
                localId = 2L,
                fullId = nearMeshId,
                position = Vec3(20f, 0f, 0f),
                sculpt = SculptInfo(assetId = meshAssetId, type = 5),
                physicsData = null,
            ),
        )
        scene.putForTest(
            SimObject(
                localId = 3L,
                fullId = farPrimId,
                position = Vec3(100f, 0f, 0f),
            ),
        )
        scene.putForTest(
            SimObject(
                localId = 4L,
                fullId = UUID.fromString("00000000-0000-0000-0000-000000000004"),
                pcode = PCode.AVATAR,
                position = Vec3(5f, 0f, 0f),
            ),
        )

        val plan = PhysicsOverlayCollector.collect(
            scene = scene,
            cameraPos = Vec3.ZERO,
            maxRangeMeters = 40f,
            maxObjects = 16,
        )

        assertEquals(listOf(1L, 2L), plan.targets.map { it.localId })
        assertEquals(ObjectPhysicsData.PHYSICS_SHAPE_PRIM, plan.targets[0].physicsShapeType)
        assertEquals(ObjectPhysicsData.PHYSICS_SHAPE_CONVEX_HULL, plan.targets[1].physicsShapeType)
        assertEquals(meshAssetId, plan.targets[1].meshAssetId)
        assertEquals(listOf(nearMeshId), plan.missingPhysicsDataIds)
    }

    @Test
    fun physicsOverlayCollectorOctreeQueryMatchesFullSceneScanAndEnforcesExactCenterRange() {
        val scene = SceneStore()
        val cameraPos = Vec3(128f, 128f, 24f)
        val maxRange = 32f
        val maxObjects = 40

        // 1. In-range objects (prims + meshes + temp-on-rez prim that should be excluded).
        val expectedInRangeIds = ArrayList<Long>()
        for (i in 1..25) {
            val localId = i.toLong()
            val distance = i.toFloat()
            val fullId = UUID(0L, localId)
            val isMesh = i % 3 == 0
            scene.putForTest(
                SimObject(
                    localId = localId,
                    fullId = fullId,
                    position = Vec3(cameraPos.x + distance, cameraPos.y, cameraPos.z),
                    scale = Vec3(1f, 1f, 1f),
                    sculpt = if (isMesh) SculptInfo(assetId = UUID(1L, localId), type = 5) else null,
                    physicsData = if (i % 2 == 0) {
                        ObjectPhysicsData(physicsShapeType = ObjectPhysicsData.PHYSICS_SHAPE_PRIM)
                    } else {
                        null
                    },
                ),
            )
            expectedInRangeIds.add(localId)
        }

        // Temporary-on-rez non-mesh prim inside range must still be excluded.
        scene.putForTest(
            SimObject(
                localId = 10_001L,
                fullId = UUID(0L, 10_001L),
                position = Vec3(cameraPos.x + 5f, cameraPos.y, cameraPos.z),
                updateFlags = SimObject.FLAGS_TEMPORARY_ON_REZ,
            ),
        )

        // Large object whose bounding sphere overlaps maxRange (radius ~17.3m, center at 36m > 32m):
        // octree returns it as a candidate, and exact center distSq > maxRangeSq must exclude it.
        scene.putForTest(
            SimObject(
                localId = 10_002L,
                fullId = UUID(0L, 10_002L),
                position = Vec3(cameraPos.x + 36f, cameraPos.y, cameraPos.z),
                scale = Vec3(20f, 20f, 20f),
            ),
        )

        // Dense out-of-range objects spread across the region.
        for (i in 0 until 500) {
            val localId = 20_000L + i
            val x = 10f + (i % 20) * 3f
            val y = 10f + (i / 20) * 3f
            scene.putForTest(
                SimObject(
                    localId = localId,
                    fullId = UUID(0L, localId),
                    position = Vec3(x, y, 24f),
                    scale = Vec3(1f, 1f, 1f),
                ),
            )
        }

        val plan = PhysicsOverlayCollector.collect(
            scene = scene,
            cameraPos = cameraPos,
            maxRangeMeters = maxRange,
            maxObjects = maxObjects,
        )

        assertEquals(expectedInRangeIds, plan.targets.map { it.localId })
        val expectedMissing = expectedInRangeIds.filter { it % 2L != 0L }.map { UUID(0L, it) }
        assertEquals(expectedMissing, plan.missingPhysicsDataIds)
    }

    @Test
    fun physicsOverlayCollectorOctreeQueryScalesWithDenseOutOfRangeScene() {
        val scene = SceneStore()
        val cameraPos = Vec3(200f, 200f, 25f)
        val maxRange = 24f

        // 5,000 out-of-range objects clustered far from the camera.
        for (i in 0 until 5_000) {
            val localId = 100_000L + i
            val x = 5f + (i % 100) * 1.2f
            val y = 5f + (i / 100) * 1.2f
            scene.putForTest(
                SimObject(
                    localId = localId,
                    fullId = UUID(0L, localId),
                    position = Vec3(x, y, 25f),
                    scale = Vec3(0.5f, 0.5f, 0.5f),
                ),
            )
        }

        // 50 in-range objects around the camera.
        for (i in 1..50) {
            val localId = i.toLong()
            scene.putForTest(
                SimObject(
                    localId = localId,
                    fullId = UUID(0L, localId),
                    position = Vec3(cameraPos.x + (i * 0.4f), cameraPos.y, cameraPos.z),
                    scale = Vec3(0.5f, 0.5f, 0.5f),
                    physicsData = ObjectPhysicsData(physicsShapeType = ObjectPhysicsData.PHYSICS_SHAPE_PRIM),
                ),
            )
        }

        // Warm up JIT for both baseline snapshot scan and octree-backed collector.
        fun baselineSnapshotScanCount(): Int {
            val maxRangeSq = maxRange * maxRange
            var count = 0
            for (obj in scene.snapshot()) {
                if (obj.pcode == PCode.AVATAR || obj.attachmentPoint != 0) continue
                val (pos, _) = scene.worldTransform(obj) ?: continue
                val dx = pos.x - cameraPos.x
                val dy = pos.y - cameraPos.y
                val dz = pos.z - cameraPos.z
                if (dx * dx + dy * dy + dz * dz <= maxRangeSq) count++
            }
            return count
        }

        repeat(5) {
            assertEquals(50, baselineSnapshotScanCount())
            assertEquals(50, PhysicsOverlayCollector.collect(scene, cameraPos, maxRange, maxObjects = 96).targets.size)
        }

        val iterations = 25
        val baselineStartNs = System.nanoTime()
        var baselineTotal = 0
        repeat(iterations) {
            baselineTotal += baselineSnapshotScanCount()
        }
        val baselineElapsedNs = System.nanoTime() - baselineStartNs

        val octreeStartNs = System.nanoTime()
        var octreeTotal = 0
        repeat(iterations) {
            val plan = PhysicsOverlayCollector.collect(scene, cameraPos, maxRange, maxObjects = 96)
            octreeTotal += plan.targets.size
        }
        val octreeElapsedNs = System.nanoTime() - octreeStartNs

        assertEquals(50 * iterations, baselineTotal)
        assertEquals(50 * iterations, octreeTotal)
        assertTrue(
            "Expected octree collection (${octreeElapsedNs / 1_000_000.0} ms) to be faster than " +
                "full-scene snapshot scan (${baselineElapsedNs / 1_000_000.0} ms) for 5,000 out-of-range objects",
            octreeElapsedNs < baselineElapsedNs,
        )
    }

    @Test
    fun filamentPhysicsCacheDoesNotEvictGeometryBoundDuringFullOverlayRebuild() {
        val limit = PhysicsOverlayCollector.DEFAULT_MAX_OBJECTS
        val cache = LinkedHashMap<Int, Int>(32, 0.75f, true)
        val active = HashSet<Int>()
        val destroyed = HashSet<Int>()

        // A previous frame has filled the cache; a new frame mixes hits and new meshes.
        for (key in 0 until limit) cache[key] = key
        for (key in (limit / 2) until (limit + limit / 2)) {
            if (cache[key] == null) {
                cache[key] = key
                cache.trimPhysicsOverlayGpuCache { evicted ->
                    assertTrue("Geometry still attached to a current renderable: $evicted", evicted !in active)
                    destroyed.add(evicted)
                }
            }
            active.add(key)
        }

        assertEquals(limit, active.size)
        assertEquals(limit, cache.size)
        assertEquals(active, cache.keys)
        assertEquals((0 until limit / 2).toSet(), destroyed)
    }

    @Test
    fun wireframeIndexRetentionSkipsExtractionByDefaultAndExtractsWhenOptedIn() {
        val box = WireframeEdgeIndexBuilder.buildUnitBoxFace()
        val ushortBuf = ByteBuffer.allocateDirect(box.indices.size * 2).order(ByteOrder.nativeOrder())
        for (idx in box.indices) {
            val _ = ushortBuf.putShort(idx.toShort())
        }
        val _ = ushortBuf.flip()

        val uintIndices = intArrayOf(0, 1, 70_000, 70_000, 1, 70_001)
        val uintBuf = ByteBuffer.allocateDirect(uintIndices.size * 4).order(ByteOrder.nativeOrder())
        for (idx in uintIndices) {
            val _ = uintBuf.putInt(idx)
        }
        val _ = uintBuf.flip()

        // Default (retainWireframeIndices = false) returns null without decoding packed buffers.
        assertNull(Geometry.resolveRetainedWireframeIndices(false, ushortBuf, box.indices.size, useUintIndices = false))
        assertNull(Geometry.resolveRetainedWireframeIndices(false, uintBuf, uintIndices.size, useUintIndices = true))
        assertNull(Geometry.resolveRetainedWireframeIndices(false, box.indices))
        assertNull(GlesGeometryBuilder.resolveRetainedWireframeIndices(false, ushortBuf, box.indices.size, useUintIndices = false))
        assertNull(GlesGeometryBuilder.resolveRetainedWireframeIndices(false, uintBuf, uintIndices.size, useUintIndices = true))
        assertNull(GlesGeometryBuilder.resolveRetainedWireframeIndices(false, box.indices))

        // Opt-in (retainWireframeIndices = true) decodes USHORT and UINT buffers accurately and builds valid LINES.
        val filamentUshort = Geometry.resolveRetainedWireframeIndices(true, ushortBuf, box.indices.size, useUintIndices = false)
        val glesUshort = GlesGeometryBuilder.resolveRetainedWireframeIndices(true, ushortBuf, box.indices.size, useUintIndices = false)
        assertArrayEquals(box.indices, filamentUshort)
        assertArrayEquals(box.indices, glesUshort)
        assertTrue(WireframeEdgeIndexBuilder.buildLineIndices(filamentUshort!!, box.vertexCount).isNotEmpty())

        val filamentUint = Geometry.resolveRetainedWireframeIndices(true, uintBuf, uintIndices.size, useUintIndices = true)
        val glesUint = GlesGeometryBuilder.resolveRetainedWireframeIndices(true, uintBuf, uintIndices.size, useUintIndices = true)
        assertArrayEquals(uintIndices, filamentUint)
        assertArrayEquals(uintIndices, glesUint)

        assertArrayEquals(box.indices, Geometry.resolveRetainedWireframeIndices(true, box.indices))
        assertArrayEquals(box.indices, GlesGeometryBuilder.resolveRetainedWireframeIndices(true, box.indices))
    }

    @Test
    fun glesMeshBufferDefaultsWireframeIndicesToNullAndClearsOnEvictOrDestroy() {
        val defaultBuf = GlesMeshBuffer(
            vbo = 0,
            ibo = 0,
            indexCount = 3,
            indexType = 0,
            vertexCount = 3,
            faceIndex = 0,
            isRigged = false,
            boundsCenter = Vec3.ZERO,
            boundsHalfExtents = Vec3(0.5f, 0.5f, 0.5f),
        )
        assertNull(defaultBuf.wireframeTriangleIndices)

        val optedInForEvict = GlesMeshBuffer(
            vbo = 0,
            ibo = 0,
            indexCount = 3,
            indexType = 0,
            vertexCount = 3,
            faceIndex = 0,
            isRigged = false,
            boundsCenter = Vec3.ZERO,
            boundsHalfExtents = Vec3(0.5f, 0.5f, 0.5f),
            wireframeTriangleIndices = intArrayOf(0, 1, 2),
        )
        assertNotNull(optedInForEvict.wireframeTriangleIndices)
        optedInForEvict.destroyWireframeBuffers()
        assertNull(optedInForEvict.wireframeTriangleIndices)

        val optedInForDestroy = GlesMeshBuffer(
            vbo = 0,
            ibo = 0,
            indexCount = 3,
            indexType = 0,
            vertexCount = 3,
            faceIndex = 0,
            isRigged = false,
            boundsCenter = Vec3.ZERO,
            boundsHalfExtents = Vec3(0.5f, 0.5f, 0.5f),
            wireframeTriangleIndices = intArrayOf(0, 1, 2),
        )
        assertNotNull(optedInForDestroy.wireframeTriangleIndices)
        optedInForDestroy.destroy()
        assertNull(optedInForDestroy.wireframeTriangleIndices)
    }

    @Test
    fun boundedGeometryCacheInvalidatesIndexlessEntriesOnWireframeEnableAndClearsAllOnDisableOrTrim() {
        val evictedKeys = ArrayList<String>()
        val cache = BoundedGpuGeometryCache<String, GlesMeshBuffer>(
            maxEntries = 16,
            maxEstimatedBytes = 1024L * 1024L,
            onEvictKey = { evictedKeys.add(it) },
            estimateFaceBytes = GlesMeshBuffer::estimatedGpuBytes,
        )

        fun makeBuffer(indices: IntArray?): GlesMeshBuffer = GlesMeshBuffer(
            vbo = 0,
            ibo = 0,
            indexCount = 3,
            indexType = 0,
            vertexCount = 3,
            faceIndex = 0,
            isRigged = false,
            boundsCenter = Vec3.ZERO,
            boundsHalfExtents = Vec3(0.5f, 0.5f, 0.5f),
            wireframeTriangleIndices = indices,
        )

        val normalBuf = makeBuffer(null)
        val wireframeBuf = makeBuffer(intArrayOf(0, 1, 2))
        val mixedWithNull = listOf(makeBuffer(intArrayOf(0, 1, 2)), makeBuffer(null))
        cache["normal"] = listOf(normalBuf)
        cache["wireframe"] = listOf(wireframeBuf)
        cache["mixed"] = mixedWithNull

        // Toggling showWireframe false -> true evicts only entries lacking wireframeTriangleIndices.
        val evictedCount = cache.evictMatchingFaces { faces -> faces.any { it.wireframeTriangleIndices == null } }
        assertEquals(2, evictedCount)
        assertEquals(setOf("normal", "mixed"), evictedKeys.toSet())
        assertNull(cache["normal"])
        assertNull(cache["mixed"])
        assertNotNull(cache["wireframe"])
        assertNotNull(wireframeBuf.wireframeTriangleIndices)

        // Toggling showWireframe true -> false or draining trim collects cached + pending faces and nulls indices.
        val allFaces: MutableSet<GlesMeshBuffer> = Collections.newSetFromMap(IdentityHashMap())
        cache.collectAllFaces(allFaces)
        assertTrue(wireframeBuf in allFaces)
        assertTrue(mixedWithNull[0] in allFaces)
        for (buf in allFaces) {
            buf.destroyWireframeBuffers()
        }
        assertNull(wireframeBuf.wireframeTriangleIndices)
        assertNull(mixedWithNull[0].wireframeTriangleIndices)

        val swept = cache.sweepPending(emptySet()) { it.destroy() }
        assertEquals(3, swept)
        assertEquals(0, cache.pendingRetirementCount)
    }
}

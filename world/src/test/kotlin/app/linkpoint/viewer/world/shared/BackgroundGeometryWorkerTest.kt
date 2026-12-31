package app.linkpoint.viewer.world.shared

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.image.J2kImage
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FoliageMeshGenerator
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PlanarUvProjector
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Sculpt
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.terrain.Heightmap
import app.linkpoint.core.terrain.TerrainPatch
import app.linkpoint.viewer.world.Geometry
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class BackgroundGeometryWorkerTest {

    private fun boxKey(detail: Int, mirrorMask: Int = 0): SharedGeometryKey.Prim = SharedGeometryKey.Prim(PrimParams(), mirrorMask = mirrorMask, detail = detail)

    private fun boxSpec(detail: Int, mirrorMask: Int = 0): GeometryBuildSpec.Prim = GeometryBuildSpec.Prim(
        params = PrimParams(),
        mirrorMask = mirrorMask,
        detail = detail,
        scale = Vec3(1f, 1f, 1f),
        textures = null,
    )

    @Test
    fun `deduplicates concurrent requests for same SharedGeometryKey and upgrades priority and cpuFaces`() {
        val startedLatch = CountDownLatch(1)
        val releaseLatch = CountDownLatch(1)
        val packCalls = AtomicInteger(0)
        val worker = BackgroundGeometryWorker(
            threadName = "test-geom-dedup",
            facePacker = { face, tScratch, bScratch ->
                packCalls.incrementAndGet()
                startedLatch.countDown()
                val _ = releaseLatch.await(5, TimeUnit.SECONDS)
                Geometry.packStaticFace(face, tangentScratch = tScratch, bitangentScratch = bScratch)
            },
        )
        try {
            val blockerKey = boxKey(detail = 8)
            val sharedKey = boxKey(detail = 12)

            assertTrue(worker.enqueue(blockerKey, boxSpec(detail = 8), distanceSq = 1f, localId = 1L))
            assertTrue("Worker should start blocker job", startedLatch.await(5, TimeUnit.SECONDS))

            // Duplicate request while blocker is in-flight is deduplicated.
            assertFalse(worker.enqueue(blockerKey, boxSpec(detail = 8), distanceSq = 0.5f, localId = 2L, includeCpuFaces = true))

            // Enqueue sharedKey twice while queued; second call upgrades distance and includeCpuFaces.
            assertTrue(worker.enqueue(sharedKey, boxSpec(detail = 12), distanceSq = 100f, localId = 10L, includeCpuFaces = false))
            assertFalse(worker.enqueue(sharedKey, boxSpec(detail = 12), distanceSq = 4f, localId = 11L, includeCpuFaces = true))

            assertEquals(1, worker.stats().queuedCount)
            releaseLatch.countDown()
            assertTrue("Worker should finish queued jobs", worker.awaitIdleForTest(5_000L))

            val first = worker.pollReady()
            val second = worker.pollReady()
            assertNotNull(first)
            assertNotNull(second)
            assertNull(worker.pollReady())

            // Both blockerKey (upgraded while in-flight) and sharedKey (upgraded while queued) retain cpuFaces.
            val byKey = listOf(first!!, second!!).associateBy { it.key }
            assertNotNull("In-flight upgrade must retain cpuFaces", byKey[blockerKey]?.cpuFaces)
            assertNotNull("Queued upgrade must retain cpuFaces", byKey[sharedKey]?.cpuFaces)
            assertEquals("Queued distance upgrade must apply", 4f, byKey[sharedKey]!!.distanceSq, 0f)

            // Re-enqueueing an already-ready key without needing new data is deduplicated.
            val worker2 = BackgroundGeometryWorker(threadName = "test-geom-ready-dedup")
            try {
                assertTrue(worker2.enqueue(sharedKey, boxSpec(detail = 12), distanceSq = 25f, localId = 20L))
                assertTrue(worker2.awaitIdleForTest(5_000L))
                assertFalse(worker2.enqueue(sharedKey, boxSpec(detail = 12), distanceSq = 9f, localId = 21L))
                assertEquals(1, worker2.stats().completedCount)
            } finally {
                worker2.shutdown()
            }
        } finally {
            releaseLatch.countDown()
            worker.shutdown()
        }
    }

    @Test
    fun `processes queued requests in ascending distance priority order`() {
        val startedBlocker = CountDownLatch(1)
        val releaseBlocker = CountDownLatch(1)
        val processedOrder = mutableListOf<Int>()
        val worker = BackgroundGeometryWorker(
            threadName = "test-geom-priority",
            facePacker = { face, tScratch, bScratch ->
                if (startedBlocker.count > 0) {
                    startedBlocker.countDown()
                    val _ = releaseBlocker.await(5, TimeUnit.SECONDS)
                }
                Geometry.packStaticFace(face, tangentScratch = tScratch, bitangentScratch = bScratch)
            },
        )
        try {
            // Blocker holds the worker thread while we enqueue out-of-order distances.
            assertTrue(worker.enqueue(boxKey(detail = 6), boxSpec(detail = 6), distanceSq = 0.1f))
            assertTrue(startedBlocker.await(5, TimeUnit.SECONDS))

            assertTrue(worker.enqueue(boxKey(detail = 10), boxSpec(detail = 10), distanceSq = 400f))
            assertTrue(worker.enqueue(boxKey(detail = 12), boxSpec(detail = 12), distanceSq = 9f))
            assertTrue(worker.enqueue(boxKey(detail = 14), boxSpec(detail = 14), distanceSq = 64f))
            assertTrue(worker.enqueue(boxKey(detail = 16), boxSpec(detail = 16), distanceSq = 1f))

            releaseBlocker.countDown()
            assertTrue(worker.awaitIdleForTest(5_000L))

            while (true) {
                val ready = worker.pollReady() ?: break
                processedOrder += (ready.key as SharedGeometryKey.Prim).detail
            }
            // pollReady drains closest first: 6 (0.1), 16 (1), 12 (9), 14 (64), 10 (400).
            assertEquals(listOf(6, 16, 12, 14, 10), processedOrder)
        } finally {
            releaseBlocker.countDown()
            worker.shutdown()
        }
    }

    @Test
    fun `evicts farthest queued request when queue capacity is exceeded`() {
        val startedBlocker = CountDownLatch(1)
        val releaseBlocker = CountDownLatch(1)
        val worker = BackgroundGeometryWorker(
            threadName = "test-geom-evict-queue",
            maxQueuedRequests = 2,
            facePacker = { face, tScratch, bScratch ->
                if (startedBlocker.count > 0) {
                    startedBlocker.countDown()
                    val _ = releaseBlocker.await(5, TimeUnit.SECONDS)
                }
                Geometry.packStaticFace(face, tangentScratch = tScratch, bitangentScratch = bScratch)
            },
        )
        try {
            assertTrue(worker.enqueue(boxKey(detail = 6), boxSpec(detail = 6), distanceSq = 0.1f))
            assertTrue(startedBlocker.await(5, TimeUnit.SECONDS))

            // Fill queue to capacity (2).
            assertTrue(worker.enqueue(boxKey(detail = 10), boxSpec(detail = 10), distanceSq = 100f))
            assertTrue(worker.enqueue(boxKey(detail = 12), boxSpec(detail = 12), distanceSq = 25f))

            // Even farther request is dropped immediately.
            assertFalse(worker.enqueue(boxKey(detail = 14), boxSpec(detail = 14), distanceSq = 225f))

            // Closer request evicts detail=10 (distanceSq=100f).
            assertTrue(worker.enqueue(boxKey(detail = 16), boxSpec(detail = 16), distanceSq = 4f))
            assertEquals(2, worker.stats().queuedCount)
            assertEquals(2L, worker.stats().evictedQueuedCount)

            releaseBlocker.countDown()
            assertTrue(worker.awaitIdleForTest(5_000L))

            val drainedDetails = mutableListOf<Int>()
            while (true) {
                val ready = worker.pollReady() ?: break
                drainedDetails += (ready.key as SharedGeometryKey.Prim).detail
            }
            assertEquals(listOf(6, 16, 12), drainedDetails)
        } finally {
            releaseBlocker.countDown()
            worker.shutdown()
        }
    }

    @Test
    fun `bounds ReadyPackedGeometry by entry count and total direct-buffer bytes`() {
        val worker = BackgroundGeometryWorker(
            threadName = "test-geom-ready-bounds",
            maxReadyEntries = 2,
            maxReadyBytes = BackgroundGeometryWorker.MIN_READY_BYTES,
        )
        try {
            assertTrue(worker.enqueue(boxKey(detail = 8), boxSpec(detail = 8), distanceSq = 100f))
            assertTrue(worker.awaitIdleForTest(5_000L))
            assertTrue(worker.enqueue(boxKey(detail = 10), boxSpec(detail = 10), distanceSq = 25f))
            assertTrue(worker.awaitIdleForTest(5_000L))
            assertTrue(worker.enqueue(boxKey(detail = 12), boxSpec(detail = 12), distanceSq = 4f))
            assertTrue(worker.awaitIdleForTest(5_000L))

            val stats = worker.stats()
            assertEquals("Ready queue must stay within maxReadyEntries", 2, stats.readyCount)
            assertTrue("Ready bytes must stay within maxReadyBytes", stats.readyBytes <= stats.maxReadyBytes)
            assertTrue("At least one farthest ready entry must have been evicted", stats.evictedReadyCount >= 1L)

            val first = worker.pollReady()!!
            val second = worker.pollReady()!!
            assertNull(worker.pollReady())
            assertEquals(12, (first.key as SharedGeometryKey.Prim).detail)
            assertEquals(10, (second.key as SharedGeometryKey.Prim).detail)
        } finally {
            worker.shutdown()
        }
    }

    @Test
    fun `drainReadyWithinBudget respects AdaptiveFrameGovernor uploadTimeBudgetNs across all tiers`() {
        val governor = AdaptiveFrameGovernor()
        val fullBudget = governor.currentSnapshot
        assertEquals(AdaptiveFrameGovernor.BudgetTier.FULL, fullBudget.tier)

        val balancedGovernor = AdaptiveFrameGovernor(stepDownThresholdFrames = 1)
        val balancedBudget = balancedGovernor.recordFrameTimeNanos(
            frameDurationNanos = 30_000_000L,
            targetFps = 60f,
            batterySaverEnabled = false,
            gpuOverloaded = true,
        )
        assertEquals(AdaptiveFrameGovernor.BudgetTier.BALANCED, balancedBudget.tier)

        val conserveBudget = balancedGovernor.recordFrameTimeNanos(
            frameDurationNanos = 30_000_000L,
            targetFps = 60f,
            batterySaverEnabled = true,
        )
        assertEquals(AdaptiveFrameGovernor.BudgetTier.CONSERVE, conserveBudget.tier)

        for (budget in listOf(fullBudget, balancedBudget, conserveBudget)) {
            val worker = BackgroundGeometryWorker(threadName = "test-geom-budget-${budget.tier.name}")
            try {
                for (i in 0 until 6) {
                    val _ = worker.enqueue(
                        key = boxKey(detail = 8 + i * 2),
                        spec = boxSpec(detail = 8 + i * 2),
                        distanceSq = (i + 1).toFloat(),
                    )
                }
                assertTrue(worker.awaitIdleForTest(5_000L))

                var fakeClockNs = 1_000_000_000L
                val perUploadCostNs = (budget.uploadTimeBudgetNs / 2L).coerceAtLeast(1L)
                val uploadedKeys = mutableListOf<SharedGeometryKey>()
                val result = worker.drainReadyWithinBudget(
                    uploadTimeBudgetNs = budget.uploadTimeBudgetNs,
                    maxEntries = budget.maxCreatePerSync,
                    nanoTimeProvider = { fakeClockNs },
                ) { ready ->
                    uploadedKeys += ready.key
                    fakeClockNs += perUploadCostNs
                }

                assertEquals("Should stop once budget is reached for ${budget.tier}", 2, result.uploadedCount)
                assertTrue("Elapsed upload time must stay within budget for ${budget.tier}", result.elapsedNanos <= budget.uploadTimeBudgetNs)
                assertTrue("Remaining items must report hasMoreReady=true", result.hasMoreReady)
                assertEquals(2, uploadedKeys.size)
            } finally {
                worker.shutdown()
            }
        }
    }

    @Test
    fun `cancels stale queued requests on invalidate object removal and shutdown`() {
        val startedBlocker = CountDownLatch(1)
        val releaseBlocker = CountDownLatch(1)
        val worker = BackgroundGeometryWorker(
            threadName = "test-geom-cancel",
            facePacker = { face, tScratch, bScratch ->
                if (startedBlocker.count > 0) {
                    startedBlocker.countDown()
                    val _ = releaseBlocker.await(5, TimeUnit.SECONDS)
                }
                Geometry.packStaticFace(face, tangentScratch = tScratch, bitangentScratch = bScratch)
            },
        )
        try {
            val blockerKey = boxKey(detail = 6)
            val deadOnlyKey = boxKey(detail = 10)
            val sharedAliveKey = boxKey(detail = 12)

            assertTrue(worker.enqueue(blockerKey, boxSpec(detail = 6), distanceSq = 1f, localId = 1L))
            assertTrue(startedBlocker.await(5, TimeUnit.SECONDS))

            assertTrue(worker.enqueue(deadOnlyKey, boxSpec(detail = 10), distanceSq = 4f, localId = 100L))
            assertTrue(worker.enqueue(sharedAliveKey, boxSpec(detail = 12), distanceSq = 9f, localId = 100L))
            assertFalse(worker.enqueue(sharedAliveKey, boxSpec(detail = 12), distanceSq = 9f, localId = 200L))

            // Remove object 100L: deadOnlyKey is cancelled, sharedAliveKey stays queued for 200L.
            val cancelled = worker.cancelStaleForRemovedObjects { localId -> localId != 100L }
            assertEquals(1, cancelled)
            assertEquals(1, worker.stats().queuedCount)

            // Invalidate bumps epoch: in-flight blocker result must be dropped and queue cleared.
            worker.invalidate()
            assertEquals(0, worker.stats().queuedCount)
            releaseBlocker.countDown()
            assertTrue(worker.awaitIdleForTest(5_000L))
            assertFalse("Stale in-flight result must not publish after invalidate", worker.hasReady())

            // Shutdown rejects new work and terminates cleanly.
            worker.shutdown()
            assertFalse(worker.enqueue(boxKey(detail = 14), boxSpec(detail = 14), distanceSq = 1f))
            assertTrue(worker.awaitTerminationForTest(5_000L))
        } finally {
            releaseBlocker.countDown()
            worker.shutdown()
        }
    }

    @Test
    fun `builds and packs prim sculpt foliage and mesh specs asynchronously from immutable snapshots`() {
        val executor = Executors.newSingleThreadExecutor()
        val worker = BackgroundGeometryWorker(
            threadName = "test-geom-all-specs",
            executorOverride = executor,
        )
        try {
            // 1. Planar-UV flexible prim
            val planarFace = FaceAppearance(
                textureId = FaceAppearance.NULL_ID,
                color = floatArrayOf(1f, 1f, 1f, 1f),
                repeatU = 1f,
                repeatV = 1f,
                glow = 0f,
                texGen = FaceAppearance.TEX_GEN_PLANAR,
            )
            val planarTe = TextureEntry(planarFace, emptyMap())
            val scale = Vec3(2f, 1f, 3f)
            val planarKey = PlanarUvProjector.cacheKey(planarTe, scale)
            val primKey = SharedGeometryKey.Prim(PrimParams(), mirrorMask = 1, detail = 12, planarKey = planarKey)
            assertTrue(
                worker.enqueue(
                    key = primKey,
                    spec = GeometryBuildSpec.Prim(PrimParams(), mirrorMask = 1, detail = 12, scale = scale, textures = planarTe),
                    distanceSq = 4f,
                    includeCpuFaces = true,
                ),
            )

            // 2. Sculpt
            val sculptPixels = ByteArray(16 * 16 * 3) { i -> ((i * 17) and 0xFF).toByte() }
            val sculptImg = J2kImage(width = 16, height = 16, components = 3, data = sculptPixels)
            val sculptId = UUID.randomUUID()
            val sculptKey = SharedGeometryKey.Sculpt(sculptId, type = 1, mirrorMask = 0, gridSize = 8)
            assertTrue(
                worker.enqueue(
                    key = sculptKey,
                    spec = GeometryBuildSpec.Sculpt(sculptImg, sculptType = 1, mirrorMask = 0, gridSize = 8),
                    distanceSq = 9f,
                ),
            )

            // 3. Foliage tree
            val treeKey = SharedGeometryKey.Foliage(PCode.TREE, species = 0, detailTier = 1, mirrorMask = 0, terrainKey = 0L)
            assertTrue(
                worker.enqueue(
                    key = treeKey,
                    spec = GeometryBuildSpec.FoliageTree(speciesId = 0, detailTier = 1, mirrorMask = 0),
                    distanceSq = 16f,
                ),
            )

            // 4. Terrain-conforming grass with immutable HeightmapSnapshot
            val heightmap = Heightmap()
            heightmap.put(TerrainPatch(x = 1, y = 1, heights = FloatArray(256) { 24.5f }))
            val snapshot = heightmap.snapshotImmutable()
            assertNotNull(snapshot)
            // Mutate live heightmap after snapshot to confirm worker uses immutable snapshot data.
            heightmap.clear()
            val grassKey = SharedGeometryKey.Foliage(PCode.GRASS, species = 0, detailTier = 1, mirrorMask = 0, terrainKey = 42L)
            assertTrue(
                worker.enqueue(
                    key = grassKey,
                    spec = GeometryBuildSpec.FoliageGrass(
                        speciesId = 0,
                        detailTier = 1,
                        mirrorMask = 0,
                        position = Vec3(20f, 20f, 22f),
                        rotation = Quat(0f, 0f, 0f, 1f),
                        scale = Vec3(2f, 2f, 2f),
                        heightmapSnapshot = snapshot,
                    ),
                    distanceSq = 25f,
                ),
            )

            // 5. Static mesh
            val rawFace = MeshFace(
                faceIndex = 0,
                positions = floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f),
                normals = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f),
                uvs = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f),
                indices = intArrayOf(0, 1, 2),
            )
            val meshKey = SharedGeometryKey.Mesh(UUID.randomUUID(), lod = "high", mirrorMask = 1)
            assertTrue(
                worker.enqueue(
                    key = meshKey,
                    spec = GeometryBuildSpec.Mesh(listOf(rawFace), mirrorMask = 1),
                    distanceSq = 36f,
                ),
            )

            assertTrue(worker.awaitIdleForTest(5_000L))

            val results = LinkedHashMap<SharedGeometryKey, ReadyPackedGeometry>()
            while (true) {
                val item = worker.pollReady() ?: break
                results[item.key] = item
            }

            assertEquals(5, results.size)
            assertNotNull("Flexible prim must retain CPU faces", results[primKey]?.cpuFaces)
            assertTrue(results[primKey]!!.packedFaces.isNotEmpty())
            assertNull("Static sculpt should not retain CPU faces", results[sculptKey]?.cpuFaces)
            assertEquals(1, results[sculptKey]!!.packedFaces.size)
            assertTrue(results[treeKey]!!.packedFaces.isNotEmpty())
            assertTrue(results[grassKey]!!.packedFaces.isNotEmpty())
            assertEquals(1, results[meshKey]!!.packedFaces.size)

            // Verify grass vertices conformed to snapshotted height (24.5f) instead of cleared heightmap.
            val expectedGrassFaces = FoliageMeshGenerator.buildGrassFromSnapshot(
                speciesId = 0,
                position = Vec3(20f, 20f, 22f),
                rotation = Quat(0f, 0f, 0f, 1f),
                scale = Vec3(2f, 2f, 2f),
                detailTier = 1,
                heightmapSnapshot = snapshot,
            )
            assertEquals(expectedGrassFaces.first().vertexCount, results[grassKey]!!.packedFaces.first().vertexCount)
        } finally {
            worker.shutdown()
            val _ = executor.shutdownNow()
        }
    }

    @Test
    fun `buildCpuFaces projects planar UVs for Mesh and Sculpt after mirroring and preserves non-planar faces`() {
        val rawFace = MeshFace(
            faceIndex = 0,
            positions = floatArrayOf(
                0.5f, -0.5f, -0.5f,
                0.5f, 0.5f, -0.5f,
                0.5f, 0.5f, 0.5f,
                0.5f, -0.5f, 0.5f,
            ),
            normals = floatArrayOf(
                1f, 0f, 0f,
                1f, 0f, 0f,
                1f, 0f, 0f,
                1f, 0f, 0f,
            ),
            uvs = floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f),
            indices = intArrayOf(0, 1, 2, 0, 2, 3),
        )
        val rawFaces = listOf(rawFace)
        val defaultTe = TextureEntry(
            FaceAppearance(
                textureId = FaceAppearance.NULL_ID,
                color = floatArrayOf(1f, 1f, 1f, 1f),
                repeatU = 1f,
                repeatV = 1f,
                glow = 0f,
                texGen = FaceAppearance.TEX_GEN_DEFAULT,
            ),
            emptyMap(),
        )
        val planarTe = TextureEntry(
            FaceAppearance(
                textureId = FaceAppearance.NULL_ID,
                color = floatArrayOf(1f, 1f, 1f, 1f),
                repeatU = 1f,
                repeatV = 1f,
                glow = 0f,
                texGen = FaceAppearance.TEX_GEN_PLANAR,
            ),
            emptyMap(),
        )

        // Non-planar mesh with no mirroring returns original list with zero extra allocations.
        val nonPlanarMesh = BackgroundGeometryWorker.buildCpuFaces(
            GeometryBuildSpec.Mesh(
                rawFaces = rawFaces,
                mirrorMask = 0,
                scale = Vec3(2f, 1.5f, 1f),
                textures = defaultTe,
            ),
        )
        assertSame(rawFaces, nonPlanarMesh)

        // Mirrored planar mesh applies mirroring before planar UV projection.
        val negScale = Vec3(-2f, 1.5f, 1f)
        val mask = Geometry.mirrorMask(negScale.x, negScale.y, negScale.z)
        assertNotEquals(0, mask)
        val mirroredPlanarMesh = BackgroundGeometryWorker.buildCpuFaces(
            GeometryBuildSpec.Mesh(
                rawFaces = rawFaces,
                mirrorMask = mask,
                scale = negScale,
                textures = planarTe,
            ),
        )!!
        val expectedMesh = PlanarUvProjector.applyIfNeeded(
            listOf(Geometry.mirrorFace(rawFace, mask)),
            negScale,
            planarTe,
        )
        val wrongOrderMesh = Geometry.mirrorFace(
            PlanarUvProjector.applyIfNeeded(rawFaces, negScale, planarTe).single(),
            mask,
        )
        assertEquals(expectedMesh.single().uvs.size, mirroredPlanarMesh.single().uvs.size)
        for (i in expectedMesh.single().uvs.indices) {
            assertEquals(expectedMesh.single().uvs[i], mirroredPlanarMesh.single().uvs[i], 1e-5f)
        }
        assertNotEquals(wrongOrderMesh.uvs[0], mirroredPlanarMesh.single().uvs[0], 1e-3f)

        // Sculpt: non-planar preserves default UVs, while mirrored planar mirrors before projecting.
        val sculptPixels = ByteArray(16 * 16 * 3) { i -> ((i * 29) and 0xFF).toByte() }
        val sculptImg = J2kImage(width = 16, height = 16, components = 3, data = sculptPixels)
        val nonPlanarSculpt = BackgroundGeometryWorker.buildCpuFaces(
            GeometryBuildSpec.Sculpt(
                image = sculptImg,
                sculptType = 1,
                mirrorMask = 0,
                gridSize = 8,
                scale = Vec3(2f, 1.5f, 1f),
                textures = defaultTe,
            ),
        )!!
        val rawSculpt = Sculpt.build(sculptImg, 1, maxGrid = 8)
        for (i in rawSculpt.uvs.indices) {
            assertEquals(rawSculpt.uvs[i], nonPlanarSculpt.single().uvs[i], 1e-5f)
        }

        val mirroredPlanarSculpt = BackgroundGeometryWorker.buildCpuFaces(
            GeometryBuildSpec.Sculpt(
                image = sculptImg,
                sculptType = 1,
                mirrorMask = mask,
                gridSize = 8,
                scale = negScale,
                textures = planarTe,
            ),
        )!!
        val expectedSculpt = PlanarUvProjector.applyIfNeeded(
            listOf(Geometry.mirrorFace(rawSculpt, mask)),
            negScale,
            planarTe,
        ).single()
        val wrongOrderSculpt = Geometry.mirrorFace(
            PlanarUvProjector.applyIfNeeded(listOf(rawSculpt), negScale, planarTe).single(),
            mask,
        )
        var anySculptDiffFromWrongOrder = false
        for (i in expectedSculpt.uvs.indices) {
            assertEquals(expectedSculpt.uvs[i], mirroredPlanarSculpt.single().uvs[i], 1e-5f)
            if (kotlin.math.abs(expectedSculpt.uvs[i] - wrongOrderSculpt.uvs[i]) > 1e-3f) {
                anySculptDiffFromWrongOrder = true
            }
        }
        assertTrue(
            "Mirrored planar sculpt UVs must differ from project-before-mirror order",
            anySculptDiffFromWrongOrder,
        )
    }

    @Test
    fun `workerCountForDeviceTier scales concurrency by tier and available processors`() {
        assertEquals(1, BackgroundGeometryWorker.workerCountForDeviceTier(DeviceTier.CONSTRAINED, availableProcessors = 1))
        assertEquals(1, BackgroundGeometryWorker.workerCountForDeviceTier(DeviceTier.CONSTRAINED, availableProcessors = 8))

        assertEquals(1, BackgroundGeometryWorker.workerCountForDeviceTier(DeviceTier.STANDARD, availableProcessors = 1))
        assertEquals(1, BackgroundGeometryWorker.workerCountForDeviceTier(DeviceTier.STANDARD, availableProcessors = 2))
        assertEquals(2, BackgroundGeometryWorker.workerCountForDeviceTier(DeviceTier.STANDARD, availableProcessors = 4))
        assertEquals(2, BackgroundGeometryWorker.workerCountForDeviceTier(DeviceTier.STANDARD, availableProcessors = 8))

        assertEquals(2, BackgroundGeometryWorker.workerCountForDeviceTier(DeviceTier.HIGH_END, availableProcessors = 2))
        assertEquals(2, BackgroundGeometryWorker.workerCountForDeviceTier(DeviceTier.HIGH_END, availableProcessors = 4))
        assertEquals(3, BackgroundGeometryWorker.workerCountForDeviceTier(DeviceTier.HIGH_END, availableProcessors = 6))
        assertEquals(4, BackgroundGeometryWorker.workerCountForDeviceTier(DeviceTier.HIGH_END, availableProcessors = 8))
        assertEquals(4, BackgroundGeometryWorker.workerCountForDeviceTier(DeviceTier.HIGH_END, availableProcessors = 16))
    }

    @Test
    fun `runs up to workerCount distinct jobs simultaneously and reports multi-flight stats`() {
        val workerCount = 3
        val allStartedLatch = CountDownLatch(workerCount)
        val releaseLatch = CountDownLatch(1)
        val enteredThreads = ConcurrentHashMap.newKeySet<String>()
        val registeredTids = ConcurrentHashMap.newKeySet<Int>()
        val nextTid = AtomicInteger(1000)

        val worker = BackgroundGeometryWorker(
            threadName = "test-geom-parallel-barrier",
            workerCount = workerCount,
            tidProvider = { nextTid.incrementAndGet() },
            onWorkerThreadStarted = { tid -> val _ = registeredTids.add(tid) },
            facePacker = { face, tScratch, bScratch ->
                val _ = enteredThreads.add(Thread.currentThread().name)
                allStartedLatch.countDown()
                val _ = releaseLatch.await(5, TimeUnit.SECONDS)
                Geometry.packStaticFace(face, tangentScratch = tScratch, bitangentScratch = bScratch)
            },
        )
        try {
            assertEquals(workerCount, worker.stats().workerCount)
            assertFalse(worker.hasPendingWork())

            assertTrue(worker.enqueue(boxKey(detail = 8), boxSpec(detail = 8), distanceSq = 1f, localId = 1L))
            assertTrue(worker.enqueue(boxKey(detail = 10), boxSpec(detail = 10), distanceSq = 4f, localId = 2L))
            assertTrue(worker.enqueue(boxKey(detail = 12), boxSpec(detail = 12), distanceSq = 9f, localId = 3L))

            assertTrue(
                "All $workerCount distinct jobs must execute concurrently on separate workers",
                allStartedLatch.await(5, TimeUnit.SECONDS),
            )
            assertEquals(workerCount, enteredThreads.size)
            assertEquals(workerCount, registeredTids.size)

            val activeStats = worker.stats()
            assertTrue(activeStats.inFlight)
            assertEquals(workerCount, activeStats.inFlightCount)
            assertEquals(workerCount, activeStats.workerCount)
            assertTrue(worker.hasPendingWork())

            releaseLatch.countDown()
            assertTrue(worker.awaitIdleForTest(5_000L))

            val doneStats = worker.stats()
            assertFalse(doneStats.inFlight)
            assertEquals(0, doneStats.inFlightCount)
            assertEquals(workerCount, doneStats.readyCount)
            assertEquals(workerCount.toLong(), doneStats.completedCount)
            assertTrue(worker.hasPendingWork())

            repeat(workerCount) {
                assertNotNull(worker.pollReady())
            }
            assertNull(worker.pollReady())
            assertFalse(worker.hasPendingWork())
        } finally {
            releaseLatch.countDown()
            worker.shutdown()
        }
    }

    @Test
    fun `deduplicates and upgrades specific in-flight key without affecting concurrent jobs`() {
        val bothStartedLatch = CountDownLatch(2)
        val releaseLatch = CountDownLatch(1)
        val worker = BackgroundGeometryWorker(
            threadName = "test-geom-parallel-upgrade",
            workerCount = 2,
            facePacker = { face, tScratch, bScratch ->
                bothStartedLatch.countDown()
                val _ = releaseLatch.await(5, TimeUnit.SECONDS)
                Geometry.packStaticFace(face, tangentScratch = tScratch, bitangentScratch = bScratch)
            },
        )
        try {
            val keyA = boxKey(detail = 8)
            val keyB = boxKey(detail = 12)

            assertTrue(worker.enqueue(keyA, boxSpec(detail = 8), distanceSq = 100f, localId = 1L, includeCpuFaces = false))
            assertTrue(worker.enqueue(keyB, boxSpec(detail = 12), distanceSq = 50f, localId = 2L, includeCpuFaces = false))
            assertTrue("Both jobs should be in flight concurrently", bothStartedLatch.await(5, TimeUnit.SECONDS))

            // Upgrade keyA while both keyA and keyB are in flight; keyB must remain unchanged.
            assertFalse(worker.enqueue(keyA, boxSpec(detail = 8), distanceSq = 2f, localId = 3L, includeCpuFaces = true))
            assertFalse(worker.enqueue(keyB, boxSpec(detail = 12), distanceSq = 80f, localId = 4L, includeCpuFaces = false))

            releaseLatch.countDown()
            assertTrue(worker.awaitIdleForTest(5_000L))

            val first = worker.pollReady()!!
            val second = worker.pollReady()!!
            assertNull(worker.pollReady())

            // keyA was upgraded to distanceSq=2f so it drains first and retains cpuFaces.
            assertEquals(keyA, first.key)
            assertEquals(2f, first.distanceSq, 0f)
            assertNotNull("Upgraded in-flight keyA must retain cpuFaces", first.cpuFaces)

            // keyB must remain unaffected (distanceSq=50f, no cpuFaces).
            assertEquals(keyB, second.key)
            assertEquals(50f, second.distanceSq, 0f)
            assertNull("Unmodified concurrent keyB must not retain cpuFaces", second.cpuFaces)
        } finally {
            releaseLatch.countDown()
            worker.shutdown()
        }
    }

    @Test
    fun `concurrent static and rigged packing produces identical buffers to single-threaded packing`() {
        val staticKeys = (0 until 12).map { i -> boxKey(detail = 8 + (i % 4) * 4, mirrorMask = i % 2) }
        val staticSpecs = (0 until 12).map { i -> boxSpec(detail = 8 + (i % 4) * 4, mirrorMask = i % 2) }

        val riggedKeys = (0 until 6).map { i ->
            SharedGeometryKey.RiggedMesh(
                assetId = UUID(0L, (100 + i).toLong()),
                lod = "high",
                maxBoneIndex = 7,
                maxBonesLimit = 64,
                meshLevelCompacted = true,
            )
        }
        val riggedSpecs = (0 until 6).map { i ->
            val offset = i * 0.25f
            val face = MeshFace(
                faceIndex = 0,
                positions = floatArrayOf(
                    0f + offset, 0f, 0f,
                    1f + offset, 0f, 0f,
                    1f + offset, 1f, 0f,
                    0f + offset, 1f, 0f,
                ),
                normals = floatArrayOf(
                    0f, 0f, 1f,
                    0f, 0f, 1f,
                    0f, 0f, 1f,
                    0f, 0f, 1f,
                ),
                uvs = floatArrayOf(
                    0f,
                    0f,
                    1f,
                    0f,
                    1f,
                    1f,
                    0f,
                    1f,
                ),
                indices = intArrayOf(0, 1, 2, 0, 2, 3),
                skinJoints = intArrayOf(
                    i % 4, (i + 1) % 4, 0, 0,
                    i % 4, (i + 1) % 4, 0, 0,
                    (i + 1) % 4, (i + 2) % 4, 0, 0,
                    (i + 1) % 4, (i + 2) % 4, 0, 0,
                ),
                skinWeights = floatArrayOf(
                    0.75f, 0.25f, 0f, 0f,
                    0.5f, 0.5f, 0f, 0f,
                    0.6f, 0.4f, 0f, 0f,
                    0.8f, 0.2f, 0f, 0f,
                ),
            )
            GeometryBuildSpec.RiggedMesh(
                rawFaces = listOf(face),
                skinJointCount = 8,
                maxBones = 64,
                compactJoints = true,
            )
        }

        val singleWorker = BackgroundGeometryWorker(threadName = "test-geom-ref-single", workerCount = 1)
        val parallelWorker = BackgroundGeometryWorker(threadName = "test-geom-ref-parallel", workerCount = 4)
        try {
            for (i in staticKeys.indices) {
                val _ = singleWorker.enqueue(staticKeys[i], staticSpecs[i], distanceSq = (i + 1).toFloat())
                val _ = parallelWorker.enqueue(staticKeys[i], staticSpecs[i], distanceSq = (i + 1).toFloat())
            }
            for (i in riggedKeys.indices) {
                val _ = singleWorker.enqueue(riggedKeys[i], riggedSpecs[i], distanceSq = (100 + i).toFloat())
                val _ = parallelWorker.enqueue(riggedKeys[i], riggedSpecs[i], distanceSq = (100 + i).toFloat())
            }

            assertTrue(singleWorker.awaitIdleForTest(5_000L))
            assertTrue(parallelWorker.awaitIdleForTest(5_000L))

            val singleResults = LinkedHashMap<SharedGeometryKey, ReadyPackedGeometry>()
            while (true) {
                val item = singleWorker.pollReady() ?: break
                singleResults[item.key] = item
            }
            val parallelResults = LinkedHashMap<SharedGeometryKey, ReadyPackedGeometry>()
            while (true) {
                val item = parallelWorker.pollReady() ?: break
                parallelResults[item.key] = item
            }

            assertEquals(singleResults.keys, parallelResults.keys)
            for ((key, expected) in singleResults) {
                val actual = parallelResults[key]!!
                assertEquals(expected.packedFaces.size, actual.packedFaces.size)
                assertEquals(expected.boneCount, actual.boneCount)
                assertEquals(expected.meshLevelCompacted, actual.meshLevelCompacted)
                assertArrayEquals(expected.activeJointIndices, actual.activeJointIndices)
                for (faceIdx in expected.packedFaces.indices) {
                    val expFace = expected.packedFaces[faceIdx]
                    val actFace = actual.packedFaces[faceIdx]
                    assertEquals(expFace.vertexCount, actFace.vertexCount)
                    assertEquals(expFace.indexCount, actFace.indexCount)
                    assertEquals(expFace.vertexLayout, actFace.vertexLayout)
                    assertArrayEquals(bufferBytes(expFace.vertexBuffer), bufferBytes(actFace.vertexBuffer))
                    assertArrayEquals(bufferBytes(expFace.indexBuffer), bufferBytes(actFace.indexBuffer))
                    assertEquals(expFace.skinBuffer == null, actFace.skinBuffer == null)
                    if (expFace.skinBuffer != null && actFace.skinBuffer != null) {
                        assertArrayEquals(bufferBytes(expFace.skinBuffer), bufferBytes(actFace.skinBuffer))
                    }
                    assertArrayEquals(expFace.boundsCenter, actFace.boundsCenter, 0f)
                    assertArrayEquals(expFace.boundsHalfExtents, actFace.boundsHalfExtents, 0f)
                }
            }
        } finally {
            singleWorker.shutdown()
            parallelWorker.shutdown()
        }
    }

    @Test
    fun `invalidate and trimMemory drop stale completions and release per-worker scratch buffers`() {
        val phase1Started = CountDownLatch(2)
        val phase1Release = CountDownLatch(1)
        val phase1Scratches = ConcurrentHashMap<String, Pair<FloatArray, FloatArray>>()
        val phase2Scratches = ConcurrentHashMap<String, Pair<FloatArray, FloatArray>>()
        val phase = AtomicInteger(1)

        val worker = BackgroundGeometryWorker(
            threadName = "test-geom-scratch-release",
            workerCount = 2,
            facePacker = { face, tScratch, bScratch ->
                val threadName = Thread.currentThread().name
                if (tScratch != null && bScratch != null) {
                    if (phase.get() == 1) {
                        phase1Scratches.putIfAbsent(threadName, tScratch to bScratch)
                    } else {
                        phase2Scratches.putIfAbsent(threadName, tScratch to bScratch)
                    }
                }
                if (phase.get() == 1) {
                    phase1Started.countDown()
                    val _ = phase1Release.await(5, TimeUnit.SECONDS)
                }
                Geometry.packStaticFace(face, tangentScratch = tScratch, bitangentScratch = bScratch)
            },
        )
        try {
            // Phase 1: 2 workers start packing concurrently, then invalidate() is called mid-flight.
            assertTrue(worker.enqueue(boxKey(detail = 8), boxSpec(detail = 8), distanceSq = 1f))
            assertTrue(worker.enqueue(boxKey(detail = 10), boxSpec(detail = 10), distanceSq = 2f))
            assertTrue(phase1Started.await(5, TimeUnit.SECONDS))

            worker.invalidate()
            phase1Release.countDown()
            assertTrue(worker.awaitIdleForTest(5_000L))
            assertFalse("Stale completions from all active workers must be dropped", worker.hasReady())
            assertEquals(2, phase1Scratches.size)

            // Phase 2: trimMemory + fresh jobs on the same pool threads must allocate new scratch arrays.
            phase.set(2)
            worker.trimMemory(aggressive = true)
            for (i in 0 until 6) {
                val _ = worker.enqueue(boxKey(detail = 8 + i * 2), boxSpec(detail = 8 + i * 2), distanceSq = (i + 1).toFloat())
            }
            assertTrue(worker.awaitIdleForTest(5_000L))
            assertTrue(worker.hasReady())

            var verifiedThreadCount = 0
            for ((tid, afterPair) in phase2Scratches) {
                val beforePair = phase1Scratches[tid] ?: continue
                assertNotSame("Tangent scratch must be released after invalidate/trimMemory", beforePair.first, afterPair.first)
                assertNotSame("Bitangent scratch must be released after invalidate/trimMemory", beforePair.second, afterPair.second)
                verifiedThreadCount++
            }
            assertTrue("At least one reused worker thread must have replaced its scratch buffers", verifiedThreadCount >= 1)
        } finally {
            phase1Release.countDown()
            worker.shutdown()
        }
    }

    @Test
    fun `records failed oversized uncompactable rigged mesh once stops re-enqueue and clears on invalidate`() {
        val worker = BackgroundGeometryWorker(threadName = "test-rigged-oversized-fail")
        try {
            val oversizedFace = riggedMultiJointFace(jointCount = 5)
            val key = SharedGeometryKey.RiggedMesh(
                assetId = UUID.randomUUID(),
                lod = "high_lod",
                maxBoneIndex = 4,
                maxBonesLimit = 4,
                meshLevelCompacted = true,
            )
            val spec = GeometryBuildSpec.RiggedMesh(
                rawFaces = listOf(oversizedFace),
                skinJointCount = 5,
                maxBones = 4,
                compactJoints = true,
            )

            assertFalse(worker.hasFailedRiggedMesh(key))
            assertFalse(worker.hasPendingRiggedMeshFailures())
            assertTrue(worker.enqueue(key, spec, distanceSq = 9f, localId = 42L))
            assertTrue(worker.awaitIdleForTest(5_000L))

            assertNull("Oversized uncompactable rigged mesh must not publish ready geometry", worker.pollReady())
            assertTrue("Worker must record failed rigged mesh key", worker.hasFailedRiggedMesh(key))
            assertTrue("Worker must report pending rigged mesh failure notification", worker.hasPendingRiggedMeshFailures())
            assertEquals(listOf(key), worker.drainFailedRiggedMeshes())
            assertFalse("Pending failure notification must clear after drain", worker.hasPendingRiggedMeshFailures())
            assertTrue("Second drain must be empty", worker.drainFailedRiggedMeshes().isEmpty())
            assertTrue("Failed key must remain recorded after drain", worker.hasFailedRiggedMesh(key))

            // Re-enqueueing a known failed key in the same epoch must be rejected immediately.
            assertFalse(worker.enqueue(key, spec, distanceSq = 4f, localId = 42L))
            assertFalse(worker.hasPendingWork())
            assertFalse(worker.hasPendingRiggedMeshFailures())

            // Invalidating clears failed keys so the new epoch can retry cleanly.
            worker.invalidate()
            assertFalse(worker.hasFailedRiggedMesh(key))
            assertTrue(worker.enqueue(key, spec, distanceSq = 4f, localId = 42L))
            assertTrue(worker.awaitIdleForTest(5_000L))
            assertTrue(worker.hasFailedRiggedMesh(key))
        } finally {
            worker.shutdown()
        }
    }

    @Test
    fun `records rigged mesh packing failure and never marks stale or cancelled jobs as failed`() {
        val failingPackerCalls = AtomicInteger(0)
        val failWorker = BackgroundGeometryWorker(
            threadName = "test-rigged-pack-fail",
            riggedFacePacker = { _, _, _, _, _ ->
                failingPackerCalls.incrementAndGet()
                throw IllegalStateException("simulated rigged pack failure")
            },
        )
        try {
            val key = SharedGeometryKey.RiggedMesh(UUID.randomUUID(), "high_lod", 3, 8, meshLevelCompacted = true)
            val spec = GeometryBuildSpec.RiggedMesh(
                rawFaces = listOf(riggedMultiJointFace(jointCount = 4)),
                skinJointCount = 4,
                maxBones = 8,
                compactJoints = true,
            )
            assertTrue(failWorker.enqueue(key, spec, distanceSq = 4f, localId = 1L))
            assertTrue(failWorker.awaitIdleForTest(5_000L))
            assertEquals(1, failingPackerCalls.get())
            assertNull(failWorker.pollReady())
            assertTrue(failWorker.hasFailedRiggedMesh(key))
            assertEquals(listOf(key), failWorker.drainFailedRiggedMeshes())
            assertFalse(failWorker.enqueue(key, spec, distanceSq = 1f, localId = 1L))
            assertEquals(1, failingPackerCalls.get())
        } finally {
            failWorker.shutdown()
        }

        // Stale job cancelled by invalidate() while in-flight must not be marked failed.
        val staleStarted = CountDownLatch(1)
        val staleRelease = CountDownLatch(1)
        val staleWorker = BackgroundGeometryWorker(
            threadName = "test-rigged-stale-not-failed",
            riggedFacePacker = { _, _, _, _, _ ->
                staleStarted.countDown()
                val _ = staleRelease.await(5, TimeUnit.SECONDS)
                throw IllegalStateException("stale failure should be ignored")
            },
        )
        try {
            val staleKey = SharedGeometryKey.RiggedMesh(UUID.randomUUID(), "high_lod", 3, 8, meshLevelCompacted = true)
            val spec = GeometryBuildSpec.RiggedMesh(
                rawFaces = listOf(riggedMultiJointFace(jointCount = 4)),
                skinJointCount = 4,
                maxBones = 8,
                compactJoints = true,
            )
            assertTrue(staleWorker.enqueue(staleKey, spec, distanceSq = 4f, localId = 2L))
            assertTrue(staleStarted.await(5, TimeUnit.SECONDS))
            staleWorker.invalidate()
            staleRelease.countDown()
            assertTrue(staleWorker.awaitIdleForTest(5_000L))
            assertFalse("Stale invalidated job must not be marked failed", staleWorker.hasFailedRiggedMesh(staleKey))
            assertTrue(staleWorker.drainFailedRiggedMeshes().isEmpty())
        } finally {
            staleRelease.countDown()
            staleWorker.shutdown()
        }

        // Job cancelled by shutdown() while in-flight must not be marked failed.
        val closedStarted = CountDownLatch(1)
        val closedRelease = CountDownLatch(1)
        val closedWorker = BackgroundGeometryWorker(
            threadName = "test-rigged-closed-not-failed",
            riggedFacePacker = { _, _, _, _, _ ->
                closedStarted.countDown()
                val _ = closedRelease.await(5, TimeUnit.SECONDS)
                throw IllegalStateException("closed failure should be ignored")
            },
        )
        try {
            val closedKey = SharedGeometryKey.RiggedMesh(UUID.randomUUID(), "high_lod", 3, 8, meshLevelCompacted = true)
            val spec = GeometryBuildSpec.RiggedMesh(
                rawFaces = listOf(riggedMultiJointFace(jointCount = 4)),
                skinJointCount = 4,
                maxBones = 8,
                compactJoints = true,
            )
            assertTrue(closedWorker.enqueue(closedKey, spec, distanceSq = 4f, localId = 3L))
            assertTrue(closedStarted.await(5, TimeUnit.SECONDS))
            closedWorker.shutdown()
            closedRelease.countDown()
            assertTrue(closedWorker.awaitTerminationForTest(5_000L))
            assertFalse("Closed worker job must not be marked failed", closedWorker.hasFailedRiggedMesh(closedKey))
            assertTrue(closedWorker.drainFailedRiggedMeshes().isEmpty())
        } finally {
            closedRelease.countDown()
            closedWorker.shutdown()
        }
    }

    @Test
    fun `bounds failed rigged mesh keys to maxFailedRiggedMeshKeys`() {
        val worker = BackgroundGeometryWorker(
            threadName = "test-rigged-failed-bound",
            maxFailedRiggedMeshKeys = 2,
        )
        try {
            val oversizedSpec = GeometryBuildSpec.RiggedMesh(
                rawFaces = listOf(riggedMultiJointFace(jointCount = 5)),
                skinJointCount = 5,
                maxBones = 4,
                compactJoints = true,
            )
            val k1 = SharedGeometryKey.RiggedMesh(UUID(0L, 1L), "high_lod", 4, 4, meshLevelCompacted = true)
            val k2 = SharedGeometryKey.RiggedMesh(UUID(0L, 2L), "high_lod", 4, 4, meshLevelCompacted = true)
            val k3 = SharedGeometryKey.RiggedMesh(UUID(0L, 3L), "high_lod", 4, 4, meshLevelCompacted = true)

            assertTrue(worker.enqueue(k1, oversizedSpec, distanceSq = 1f))
            assertTrue(worker.awaitIdleForTest(5_000L))
            assertTrue(worker.enqueue(k2, oversizedSpec, distanceSq = 1f))
            assertTrue(worker.awaitIdleForTest(5_000L))
            assertTrue(worker.enqueue(k3, oversizedSpec, distanceSq = 1f))
            assertTrue(worker.awaitIdleForTest(5_000L))

            assertFalse("Oldest failed key must be evicted when bound is exceeded", worker.hasFailedRiggedMesh(k1))
            assertTrue(worker.hasFailedRiggedMesh(k2))
            assertTrue(worker.hasFailedRiggedMesh(k3))
            assertEquals(listOf(k2, k3), worker.drainFailedRiggedMeshes())
        } finally {
            worker.shutdown()
        }
    }

    private fun riggedMultiJointFace(jointCount: Int): MeshFace {
        val vertexCount = jointCount.coerceAtLeast(3)
        val positions = FloatArray(vertexCount * 3) { i -> (i % 3).toFloat() * 0.25f }
        val normals = FloatArray(vertexCount * 3) { i -> if (i % 3 == 2) 1f else 0f }
        val uvs = FloatArray(vertexCount * 2) { 0f }
        val triCount = vertexCount - 2
        val indices = IntArray(triCount * 3)
        for (t in 0 until triCount) {
            indices[t * 3] = 0
            indices[t * 3 + 1] = t + 1
            indices[t * 3 + 2] = t + 2
        }
        val skinJoints = IntArray(vertexCount * 4)
        val skinWeights = FloatArray(vertexCount * 4)
        for (v in 0 until vertexCount) {
            skinJoints[v * 4] = v % jointCount
            skinWeights[v * 4] = 1f
        }
        return MeshFace(
            faceIndex = 0,
            positions = positions,
            normals = normals,
            uvs = uvs,
            indices = indices,
            skinJoints = skinJoints,
            skinWeights = skinWeights,
        )
    }

    private fun bufferBytes(buffer: ByteBuffer): ByteArray {
        val dup = buffer.duplicate()
        val out = ByteArray(dup.remaining())
        val _ = dup.get(out)
        return out
    }
}

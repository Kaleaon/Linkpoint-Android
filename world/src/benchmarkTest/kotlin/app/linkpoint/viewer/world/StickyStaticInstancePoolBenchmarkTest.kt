package app.linkpoint.viewer.world

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.SharedGeometryKey
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Deterministic pure-JVM microbenchmark for [StickyStaticInstancePool.syncBatches] and
 * [StickyStaticInstancePool.needsSpatialCellRelocation], measuring steady-state sticky slot
 * retention and 25% arrival/departure churn across 256 instanced static prims.
 */
class StickyStaticInstancePoolBenchmarkTest {

    private class FakeHandle(
        val entityId: Int,
        var uploads: Int = 0,
        var boundsUpdates: Int = 0,
    )

    private class FakeCandidate(
        val id: Long,
        val key: StaticInstanceBatchKey,
        val posX: Float,
        val posY: Float,
        val posZ: Float,
        val faces: List<String>,
        val materials: List<String>,
    )

    @Test
    fun benchmarkStickyStaticInstancePoolSyncAndChurn() {
        val sharedFaces = listOf("face0", "face1")
        val sharedMaterials = listOf("mat0", "mat1")
        val halfExtents = Vec3(0.5f, 0.5f, 0.5f)
        val keys = Array(4) { idx ->
            StaticInstanceBatchKey(
                geometryKey = SharedGeometryKey.Prim(PrimParams(pathCurve = idx), 0),
                materialSignature = 100 + idx,
                castShadows = idx % 2 == 0,
            )
        }

        val allItems = ArrayList<FakeCandidate>(320)
        for (i in 0 until 320) {
            val baseKey = keys[i % keys.size]
            val posX = 100f + (i % 16) * 2.5f
            val posY = 100f + ((i / 16) % 16) * 2.5f
            val posZ = 25f + (i % 4) * 1.25f
            val spatialKey = StaticInstancingPolicy.withSpatialCell(
                key = baseKey,
                posX = posX,
                posY = posY,
                posZ = posZ,
                boundRadius = 0.9f,
            )
            val _ = allItems.add(
                FakeCandidate(
                    id = 20_000L + i.toLong(),
                    key = spatialKey,
                    posX = posX,
                    posY = posY,
                    posZ = posZ,
                    faces = sharedFaces,
                    materials = sharedMaterials,
                ),
            )
        }

        val waveA = allItems.subList(0, 256)
        val waveB = ArrayList<FakeCandidate>(256).apply {
            // Keep 75% sticky members (indices 64..255) and swap in 64 new arrivals (256..319).
            val _ = addAll(allItems.subList(64, 320))
        }
        val (groupsA, _) = StaticInstancingPolicy.partitionBatches(
            candidates = waveA.map { it.key to it },
            localIdOf = { it.id },
        )
        val (groupsB, _) = StaticInstancingPolicy.partitionBatches(
            candidates = waveB.map { it.key to it },
            localIdOf = { it.id },
        )

        val pool = StickyStaticInstancePool<FakeCandidate, String, String, FakeHandle>()
        var nextEntityId = 1

        fun syncGroups(groups: List<Pair<StaticInstanceBatchKey, List<FakeCandidate>>>): Long {
            val result = pool.syncBatches(
                groups = groups,
                localIdOf = { it.id },
                batchKeyOf = { it.key },
                facesOf = { it.faces },
                materialsOf = { it.materials },
                meshLodOf = { "lod0" },
                referencedTexturesOf = { emptySet() },
                hasPreviewMipOf = { false },
                localHalfExtentsOf = { halfExtents },
                posXOf = { it.posX },
                posYOf = { it.posY },
                posZOf = { it.posZ },
                rotXOf = { 0f },
                rotYOf = { 0f },
                rotZOf = { 0f },
                rotWOf = { 1f },
                scaleXOf = { 1f },
                scaleYOf = { 1f },
                scaleZOf = { 1f },
                buildBatch = { batchKey, template, memberIds, transforms, inputs, radii, _, textures, hasPreview, activeCount ->
                    StickyStaticInstanceBatch(
                        key = batchKey,
                        handle = FakeHandle(nextEntityId++),
                        faces = template.faces,
                        materialInstances = template.materials,
                        memberIds = memberIds,
                        transforms = transforms,
                        memberTransformInputs = inputs,
                        memberBoundRadii = radii,
                        meshLod = "lod0",
                        referencedTextures = textures,
                        hasPreviewMip = hasPreview,
                        localHalfExtents = halfExtents,
                        activeCount = activeCount,
                    )
                },
                rebuildCompactedBatch = { oldBatch, memberIds, transforms, inputs, radii, _, activeCount ->
                    StickyStaticInstanceBatch(
                        key = oldBatch.key,
                        handle = FakeHandle(nextEntityId++),
                        faces = oldBatch.faces,
                        materialInstances = oldBatch.materialInstances,
                        memberIds = memberIds,
                        transforms = transforms,
                        memberTransformInputs = inputs,
                        memberBoundRadii = radii,
                        meshLod = oldBatch.meshLod,
                        referencedTextures = HashSet(oldBatch.referencedTextures),
                        hasPreviewMip = oldBatch.hasPreviewMip,
                        localHalfExtents = oldBatch.localHalfExtents,
                        activeCount = activeCount,
                    )
                },
                destroyBatch = { _ -> },
                onUploadTransforms = { batch -> batch.handle.uploads++ },
                onUpdateBounds = { batch, _ -> batch.handle.boundsUpdates++ },
                onFlushSceneMutations = {},
            )
            return pool.totalInstanceCount.toLong() +
                (pool.totalBatchCount.toLong() shl 10) +
                (result.createdOrRebuilt.toLong() shl 16) +
                (if (result.deferred) 1L else 0L)
        }

        // Seed pool once so steady-state and churn measure realistic incremental sync passes.
        val seedAcc = syncGroups(groupsA)
        assertTrue("Expected populated instance pool", pool.totalInstanceCount == 256)
        assertNotEquals("Expected non-zero seed checksum", 0L, seedAcc)

        fun runSteadyStatePass(iterations: Int): Long {
            var acc = 0L
            for (i in 0 until iterations) {
                acc += syncGroups(groupsA)
                val probe = waveA[i % waveA.size]
                if (pool.needsSpatialCellRelocation(probe.id, probe.posX + 80f, probe.posY, probe.posZ)) {
                    acc += 1L
                }
            }
            return acc
        }

        fun runChurnPass(cycles: Int): Long {
            var acc = 0L
            for (i in 0 until cycles) {
                acc += syncGroups(groupsB)
                acc += syncGroups(groupsA)
            }
            return acc
        }

        val blackhole = BenchmarkBlackhole()
        val initialState = blackhole.flush()

        repeat(30) {
            blackhole.consume(runSteadyStatePass(iterations = 4))
            blackhole.consume(runChurnPass(cycles = 2))
        }

        val samples = 45
        val steadyBatchesPerSample = 4
        val churnBatchesPerSample = 2
        val steadySamplesNs = LongArray(samples)
        val churnSamplesNs = LongArray(samples)
        for (s in 0 until samples) {
            val t0 = System.nanoTime()
            val acc0 = runSteadyStatePass(iterations = 4 * steadyBatchesPerSample)
            steadySamplesNs[s] = System.nanoTime() - t0
            blackhole.consume(acc0)

            val t1 = System.nanoTime()
            val acc1 = runChurnPass(cycles = 2 * churnBatchesPerSample)
            churnSamplesNs[s] = System.nanoTime() - t1
            blackhole.consume(acc1)
        }

        pool.clearAll { _ -> }
        val flushed = blackhole.flush()
        assertTrue("Expected blackhole consumption", blackhole.consumedCount >= (samples * 2).toLong())
        assertNotEquals("Blackhole accumulator should advance", initialState, flushed)

        BenchmarkReporter.recordNanos(
            suite = "StickyStaticInstancePoolBenchmarkTest",
            metric = "sync_256_instances_4_steady_passes",
            samplesNanos = steadySamplesNs,
            scaleDivisor = 1_000_000.0 * steadyBatchesPerSample,
        )
        BenchmarkReporter.recordNanos(
            suite = "StickyStaticInstancePoolBenchmarkTest",
            metric = "sync_256_instances_2_churn_cycles",
            samplesNanos = churnSamplesNs,
            scaleDivisor = 1_000_000.0 * churnBatchesPerSample,
        )
    }
}

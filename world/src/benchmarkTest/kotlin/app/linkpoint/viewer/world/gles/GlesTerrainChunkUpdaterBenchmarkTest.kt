package app.linkpoint.viewer.world.gles

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.model.TerrainInfo
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.terrain.Heightmap
import app.linkpoint.core.terrain.TerrainComposition
import app.linkpoint.core.terrain.TerrainPatch
import app.linkpoint.core.terrain.TerrainRebuildThrottle
import app.linkpoint.viewer.world.TerrainLodPolicy
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

/**
 * Deterministic pure-JVM microbenchmarks for [GlesTerrainChunkUpdater] using a no-op
 * [GlesTerrainChunkSink] to measure CPU dirty-chunk tessellation, composition sub-rect updates,
 * and distance-based terrain LOD step transitions without requiring an EGL context.
 */
class GlesTerrainChunkUpdaterBenchmarkTest {
    private class NoOpChunkHandle(
        val vertexCount: Int,
        val indexCount: Int,
    )

    private class NoOpTerrainChunkSink : GlesTerrainChunkSink<NoOpChunkHandle> {
        var vertexUpdates: Long = 0L
        var chunkUploads: Long = 0L
        var compUploads: Long = 0L

        override fun chunkVertexCount(chunk: NoOpChunkHandle): Int = chunk.vertexCount

        override fun chunkIndexCount(chunk: NoOpChunkHandle): Int = chunk.indexCount

        override fun updateChunkVertices(
            chunk: NoOpChunkHandle,
            face: MeshFace,
        ): Boolean {
            vertexUpdates += face.vertexCount.toLong()
            return true
        }

        override fun uploadChunk(face: MeshFace): NoOpChunkHandle {
            chunkUploads++
            return NoOpChunkHandle(
                vertexCount = face.vertexCount,
                indexCount = face.indices.size,
            )
        }

        override fun destroyChunk(chunk: NoOpChunkHandle) = Unit

        override fun uploadComposition(
            size: Int,
            bytes: ByteArray,
            rect: TerrainComposition.DirtyRect,
            fullUpload: Boolean,
        ): Boolean {
            compUploads += rect.sampleCount.toLong()
            return true
        }
    }

    @Test
    fun benchmarkDirtyTerrainChunkRebuildAndDistanceLod() {
        val heightmap = Heightmap()
        for (py in 0 until Heightmap.PATCHES_PER_EDGE) {
            for (px in 0 until Heightmap.PATCHES_PER_EDGE) {
                val patchHeights = FloatArray(256) { idx ->
                    val lx = idx % 16
                    val ly = idx / 16
                    val x = px * 16 + lx
                    val y = py * 16 + ly
                    22f + 4f * sin(x * 0.06f) + 3f * cos(y * 0.08f)
                }
                heightmap.put(TerrainPatch(px, py, patchHeights))
            }
        }
        val terrainInfo = TerrainInfo(
            detailTextureIds = List(4) { FaceAppearance.NULL_ID },
            startHeights = floatArrayOf(10f, 12f, 11f, 13f),
            heightRanges = floatArrayOf(36f, 40f, 38f, 42f),
        )
        val dirtyPatchBuffers = Array(8) { p ->
            FloatArray(256) { idx ->
                val lx = idx % 16
                val ly = idx / 16
                22.5f + 0.1f * p + 3.5f * sin((lx + p * 16) * 0.07f) + 2.5f * cos(ly * 0.09f)
            }
        }

        val sink = NoOpTerrainChunkSink()
        val updater = GlesTerrainChunkUpdater(
            sink = sink,
            throttle = TerrainRebuildThrottle(cooldownNanos = 0L),
            defaultStep = TerrainLodPolicy.STEP_FULL,
            defaultMaxChunksPerFrame = GlesTerrainChunkUpdater.DEFAULT_MAX_CHUNKS_PER_FRAME,
        )

        var nowNanos = 1_000_000_000L
        // Prime all 64 chunks before timing steady-state dirty updates and LOD shifts.
        repeat(8) {
            nowNanos += 100_000_000L
            val _ = updater.update(
                h = heightmap,
                info = terrainInfo,
                gridX = 1000,
                gridY = 1000,
                nowNanos = nowNanos,
                step = TerrainLodPolicy.STEP_FULL,
                maxChunksPerFrame = 8,
                camX = 128f,
                camY = 128f,
                camZ = 32f,
                effectiveLodFactor = 1.5f,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
            )
        }
        assertTrue("Expected all 64 terrain chunks primed", updater.activeChunkCount == 64)

        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()

        fun runDirtyChunkRebuildBatch(iterations: Int): Long {
            var acc = 0L
            for (i in 0 until iterations) {
                val basePatch = (i * 2) and 15
                heightmap.put(TerrainPatch(basePatch, (basePatch + 3) and 15, dirtyPatchBuffers[i and 7]))
                heightmap.put(TerrainPatch((basePatch + 4) and 15, (basePatch + 7) and 15, dirtyPatchBuffers[(i + 3) and 7]))
                nowNanos += 250_000_000L
                val rebuilt = updater.update(
                    h = heightmap,
                    info = terrainInfo,
                    gridX = 1000,
                    gridY = 1000,
                    nowNanos = nowNanos,
                    step = TerrainLodPolicy.STEP_FULL,
                    maxChunksPerFrame = 8,
                    camX = 128f,
                    camY = 128f,
                    camZ = 32f,
                    effectiveLodFactor = 1.5f,
                    budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                )
                acc += rebuilt.toLong() + sink.vertexUpdates + sink.compUploads
            }
            return acc
        }

        fun runDistanceLodShiftBatch(iterations: Int): Long {
            var acc = 0L
            for (i in 0 until iterations) {
                val camX = if ((i and 1) == 0) 32f else 224f
                val camY = if ((i and 2) == 0) 32f else 224f
                nowNanos += 1_000_000_000L
                val rebuilt = updater.update(
                    h = heightmap,
                    info = terrainInfo,
                    gridX = 1000,
                    gridY = 1000,
                    nowNanos = nowNanos,
                    step = TerrainLodPolicy.STEP_FULL,
                    maxChunksPerFrame = 8,
                    camX = camX,
                    camY = camY,
                    camZ = 30f,
                    effectiveLodFactor = 1.0f,
                    budgetTier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
                )
                acc += rebuilt.toLong() + updater.pendingChunkCount.toLong() + sink.chunkUploads
            }
            return acc
        }

        try {
            // Warmup JIT
            repeat(10) {
                blackhole.consume(runDirtyChunkRebuildBatch(iterations = 2))
                blackhole.consume(runDistanceLodShiftBatch(iterations = 2))
            }

            val samples = 30
            val dirtyRebuildSamplesNs = LongArray(samples)
            val lodShiftSamplesNs = LongArray(samples)

            for (s in 0 until samples) {
                val t0 = System.nanoTime()
                val dirtyAcc = runDirtyChunkRebuildBatch(iterations = 4)
                dirtyRebuildSamplesNs[s] = System.nanoTime() - t0
                blackhole.consume(dirtyAcc)

                val t1 = System.nanoTime()
                val lodAcc = runDistanceLodShiftBatch(iterations = 4)
                lodShiftSamplesNs[s] = System.nanoTime() - t1
                blackhole.consume(lodAcc)
            }

            val flushed = blackhole.flush()
            assertTrue("Expected blackhole consumption", blackhole.consumedCount >= samples * 2L)
            assertNotEquals("Blackhole accumulator should advance", initialBlackholeState, flushed)

            BenchmarkReporter.recordNanos(
                suite = "GlesTerrainChunkUpdaterBenchmarkTest",
                metric = "dirty_terrain_chunk_rebuild_4_updates",
                samplesNanos = dirtyRebuildSamplesNs,
            )
            BenchmarkReporter.recordNanos(
                suite = "GlesTerrainChunkUpdaterBenchmarkTest",
                metric = "distance_lod_chunk_step_4_camera_shifts",
                samplesNanos = lodShiftSamplesNs,
            )
        } finally {
            updater.destroy()
        }
    }
}

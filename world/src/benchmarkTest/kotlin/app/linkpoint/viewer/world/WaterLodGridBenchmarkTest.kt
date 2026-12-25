package app.linkpoint.viewer.world

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Deterministic pure-JVM microbenchmark for [WaterLodGrid.build] concentric ring vertex
 * deduplication and index buffer construction.
 */
class WaterLodGridBenchmarkTest {
    @Test
    fun benchmarkWaterLodGridBuild() {
        val reference = WaterLodGrid.build()
        assertTrue("Expected > 20,000 deduplicated vertices", reference.vertexCount > 20_000)
        assertTrue("Expected vertexCount within USHORT limit", reference.vertexCount <= WaterLodGrid.MAX_USHORT_VERTICES)
        assertTrue("Expected > 100,000 triangle indices", reference.indexCount > 100_000)
        assertEquals(0, reference.indexCount % 3)
        assertEquals(reference.vertexCount * 3, reference.positions.size)
        assertEquals(reference.indexCount, reference.indices.size)

        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()

        // Warmup JIT
        repeat(8) {
            val mesh = WaterLodGrid.build()
            blackhole.consume(
                mesh.vertexCount.toLong() + mesh.indexCount.toLong() +
                    mesh.positions[0].toBits().toLong() + mesh.indices[0].toLong(),
            )
        }

        val samples = 35
        val buildNs = LongArray(samples)

        for (s in 0 until samples) {
            val t0 = System.nanoTime()
            val mesh = WaterLodGrid.build()
            buildNs[s] = System.nanoTime() - t0
            blackhole.consume(
                mesh.vertexCount.toLong() + mesh.indexCount.toLong() +
                    mesh.positions[mesh.positions.size - 3].toBits().toLong() +
                    mesh.indices[mesh.indices.size - 1].toLong(),
            )
        }

        val flushed = blackhole.flush()
        assertTrue("Expected blackhole consumption", blackhole.consumedCount >= samples.toLong())
        assertNotEquals("Blackhole accumulator should advance", initialBlackholeState, flushed)

        BenchmarkReporter.recordNanos(
            suite = "WaterLodGridBenchmarkTest",
            metric = "build_concentric_water_lod_grid",
            samplesNanos = buildNs,
        )
    }
}

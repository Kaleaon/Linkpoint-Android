package app.linkpoint.viewer.world.gles

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.env.DynamicCubemap
import app.linkpoint.core.env.Env
import app.linkpoint.core.env.RegionEnvironment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.TimeUnit

/**
 * Deterministic pure-JVM microbenchmarks for GLES 3.0 sky IBL CPU helpers:
 * - [GlesCubemapPacker.packR11G11B10F]
 * - [GlesCubemapPacker.unpackR11G11B10FToRgba8]
 * - [shouldAllowGlesDynamicSkyIblRebuild]
 * - [GlesSkyIblWorker] deterministic generation & handoff (`request`, `takeReady`, `markInstalled`)
 */
class GlesSkyIblBenchmarkTest {
    private class DirectExecutorService : AbstractExecutorService() {
        @Volatile
        private var terminated = false

        override fun execute(command: Runnable) {
            if (!terminated) {
                command.run()
            }
        }

        override fun shutdown() {
            terminated = true
        }

        override fun shutdownNow(): MutableList<Runnable> {
            terminated = true
            return mutableListOf()
        }

        override fun isShutdown(): Boolean = terminated

        override fun isTerminated(): Boolean = terminated

        override fun awaitTermination(timeout: Long, unit: TimeUnit): Boolean = terminated
    }

    @Test
    fun benchmarkGlesSkyIblHelpers() {
        val cubemapSize = 32
        val envSample = RegionEnvironment(cycle = null, dayLength = 14400.0, dayOffset = 0.0).sample(0.25)
        val sky = envSample.sky
        val skyState = Env.skyState(sky)
        val scratch = DynamicCubemap.Scratch(size = cubemapSize, level0Only = false)
        val cubemap = DynamicCubemap.generate(sky, skyState, scratch)

        val refPacked = GlesCubemapPacker.packR11G11B10F(cubemap)
        assertEquals(cubemapSize, refPacked.size)
        assertEquals(cubemap.levels, refPacked.levels)
        assertEquals(DynamicCubemap.FACE_COUNT, refPacked.r11g11b10fFaces[0].size)

        val faceTexels = cubemapSize * cubemapSize
        val rgbaScratch = ByteBuffer.allocateDirect(faceTexels * 4).order(ByteOrder.nativeOrder())
        val refUnpacked = GlesCubemapPacker.unpackR11G11B10FToRgba8(
            src = refPacked.r11g11b10fFaces[0][0],
            texelCount = faceTexels,
            dst = rgbaScratch,
        )
        assertEquals(faceTexels * 4, refUnpacked.remaining())
        assertTrue(
            shouldAllowGlesDynamicSkyIblRebuild(
                dynamicSkyIbl = true,
                batterySaverEnabled = false,
                thermalThrottling = false,
                budgetAllowsDynamicIblRebuilds = true,
                isGpuOverloaded = false,
            ),
        )
        assertFalse(
            shouldAllowGlesDynamicSkyIblRebuild(
                dynamicSkyIbl = true,
                batterySaverEnabled = true,
                thermalThrottling = false,
                budgetAllowsDynamicIblRebuilds = true,
                isGpuOverloaded = false,
            ),
        )
        assertFalse(
            shouldAllowGlesDynamicSkyIblRebuild(
                dynamicSkyIbl = true,
                batterySaverEnabled = false,
                thermalThrottling = true,
                budgetAllowsDynamicIblRebuilds = true,
                isGpuOverloaded = false,
            ),
        )

        val directExecutor = DirectExecutorService()
        val worker = GlesSkyIblWorker(
            executor = directExecutor,
            ownsExecutor = false,
            cubemapSize = cubemapSize,
        )

        try {
            val blackhole = BenchmarkBlackhole()
            val initialBlackholeState = blackhole.flush()

            fun runPackBatch(iterations: Int): Long {
                var acc = 0L
                for (i in 0 until iterations) {
                    val packed = GlesCubemapPacker.packR11G11B10F(cubemap)
                    val faceIdx = i % DynamicCubemap.FACE_COUNT
                    acc += packed.size.toLong() + packed.levels.toLong() +
                        packed.r11g11b10fFaces[0][faceIdx].remaining().toLong()
                }
                return acc
            }

            fun runUnpackAllFaces(): Long {
                var acc = 0L
                val level0Faces = refPacked.r11g11b10fFaces[0]
                for (face in 0 until DynamicCubemap.FACE_COUNT) {
                    val out = GlesCubemapPacker.unpackR11G11B10FToRgba8(
                        src = level0Faces[face],
                        texelCount = faceTexels,
                        dst = rgbaScratch,
                    )
                    acc += out.remaining().toLong() + (out.get(0).toInt() and 0xFF).toLong()
                }
                return acc
            }

            fun runRebuildGateBatch(iterations: Int): Long {
                var allowedCount = 0L
                for (i in 0 until iterations) {
                    val allowed = shouldAllowGlesDynamicSkyIblRebuild(
                        dynamicSkyIbl = (i and 1) != 0,
                        batterySaverEnabled = (i and 2) != 0,
                        thermalThrottling = (i and 16) != 0,
                        budgetAllowsDynamicIblRebuilds = (i and 4) != 0,
                        isGpuOverloaded = (i and 8) != 0,
                    )
                    if (allowed) allowedCount++
                }
                return allowedCount
            }

            var nextFingerprint = 1L
            fun runWorkerGenerateAndHandoff(): Long {
                val fp = nextFingerprint++
                val submitted = worker.request(fingerprint = fp, sky = sky, state = skyState)
                val ready = requireNotNull(worker.takeReady())
                worker.markInstalled(ready.fingerprint)
                worker.clearInstalledFingerprint()
                return (if (submitted) 1L else 0L) + ready.generation + ready.fingerprint +
                    ready.packed.size.toLong() + ready.packed.levels.toLong()
            }

            // Warmup JIT with the same batch sizes used during measurement
            repeat(30) {
                blackhole.consume(runPackBatch(iterations = 50))
                blackhole.consume(runUnpackAllFaces())
                blackhole.consume(runRebuildGateBatch(iterations = 200_000))
                if (it < 10) {
                    blackhole.consume(runWorkerGenerateAndHandoff())
                }
            }

            val samples = 35
            val packNs = LongArray(samples)
            val unpackNs = LongArray(samples)
            val gateNs = LongArray(samples)
            val workerNs = LongArray(samples)

            for (s in 0 until samples) {
                val t0 = System.nanoTime()
                val packAcc = runPackBatch(iterations = 50)
                packNs[s] = System.nanoTime() - t0
                blackhole.consume(packAcc)

                val t1 = System.nanoTime()
                val unpackAcc = runUnpackAllFaces()
                unpackNs[s] = System.nanoTime() - t1
                blackhole.consume(unpackAcc)

                val t2 = System.nanoTime()
                val gateAcc = runRebuildGateBatch(iterations = 200_000)
                gateNs[s] = System.nanoTime() - t2
                blackhole.consume(gateAcc)

                val t3 = System.nanoTime()
                val workerAcc = runWorkerGenerateAndHandoff()
                workerNs[s] = System.nanoTime() - t3
                blackhole.consume(workerAcc)
            }

            val flushed = blackhole.flush()
            assertTrue("Expected blackhole consumption", blackhole.consumedCount >= samples * 4L)
            assertNotEquals("Blackhole accumulator should advance", initialBlackholeState, flushed)
            assertNotNull(cubemap.faceBuffer(0, 0))

            BenchmarkReporter.recordNanos(
                suite = "GlesSkyIblBenchmarkTest",
                metric = "cubemap_pack_r11g11b10f_50_calls",
                samplesNanos = packNs,
            )
            BenchmarkReporter.recordNanos(
                suite = "GlesSkyIblBenchmarkTest",
                metric = "cubemap_unpack_r11g11b10f_to_rgba8_6_faces_32",
                samplesNanos = unpackNs,
            )
            BenchmarkReporter.recordNanos(
                suite = "GlesSkyIblBenchmarkTest",
                metric = "dynamic_sky_ibl_rebuild_gate_200000_evals",
                samplesNanos = gateNs,
                unit = "us/pass",
                scaleDivisor = 1_000.0,
            )
            BenchmarkReporter.recordNanos(
                suite = "GlesSkyIblBenchmarkTest",
                metric = "sky_ibl_worker_generate_and_handoff_32",
                samplesNanos = workerNs,
            )
        } finally {
            worker.shutdown()
            directExecutor.shutdown()
        }
    }
}

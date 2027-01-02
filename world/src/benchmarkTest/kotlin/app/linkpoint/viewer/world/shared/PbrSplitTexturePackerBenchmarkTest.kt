package app.linkpoint.viewer.world.shared

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.TextureTransform
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * Deterministic pure-JVM microbenchmarks for CPU PBR split-texture packers and LRU caches:
 * - [packSplitTransmissionThicknessRg] (fast-path byte copy, KHR_texture_transform UV baking, mip-chain)
 * - [packSplitSpecularRgba] (fast-path byte copy, KHR_texture_transform UV baking, sRGB mip-chain)
 * - [SplitTransmissionThicknessPackCache] and [SplitSpecularPackCache] LRU put/get/evict/trim cycles
 */
class PbrSplitTexturePackerBenchmarkTest {
    @Test
    fun benchmarkPbrSplitTexturePackersAndCaches() {
        val size = 256
        val transSrc = buildDeterministicRgbaTexture(width = size, height = size, seed = 11)
        val thickSrc = buildDeterministicRgbaTexture(width = size, height = size, seed = 29)
        val specColorSrc = buildDeterministicRgbaTexture(width = size, height = size, seed = 43)
        val specAlphaSrc = buildDeterministicRgbaTexture(width = size, height = size, seed = 67)

        val sharedTransform = TextureTransform(
            offsetU = 0.125f,
            offsetV = -0.25f,
            scaleU = 2.0f,
            scaleV = 2.0f,
            rotation = 0f,
        )
        val bakedTransformA = TextureTransform(
            offsetU = 0.10f,
            offsetV = 0.20f,
            scaleU = 2.0f,
            scaleV = 1.0f,
            rotation = 0f,
        )
        val bakedTransformB = TextureTransform(
            offsetU = -0.15f,
            offsetV = 0.05f,
            scaleU = 1.0f,
            scaleV = 2.0f,
            rotation = 0f,
        )

        val refTransFast = requireNotNull(
            packSplitTransmissionThicknessRg(
                transmissionData = transSrc,
                thicknessData = thickSrc,
                transmissionTransform = sharedTransform,
                thicknessTransform = sharedTransform,
                maxDimension = size,
                generateMipChain = true,
            ),
        )
        assertFalse("Fast path should not bake identical transforms", refTransFast.bakedTransforms)
        assertEquals(TexturePixelFormat.RG8, refTransFast.data.pixelFormat)
        assertEquals(9, refTransFast.data.levels.size)

        val refTransBaked = requireNotNull(
            packSplitTransmissionThicknessRg(
                transmissionData = transSrc,
                thicknessData = thickSrc,
                transmissionTransform = bakedTransformA,
                thicknessTransform = bakedTransformB,
                maxDimension = size,
                generateMipChain = true,
            ),
        )
        assertTrue("Distinct transforms should bake into output pixels", refTransBaked.bakedTransforms)
        assertEquals(9, refTransBaked.data.levels.size)

        val refSpecFast = requireNotNull(
            packSplitSpecularRgba(
                colorData = specColorSrc,
                alphaData = specAlphaSrc,
                colorTransform = sharedTransform,
                alphaTransform = sharedTransform,
                maxDimension = size,
                generateMipChain = true,
            ),
        )
        assertFalse("Fast path should not bake identical specular transforms", refSpecFast.bakedTransforms)
        assertEquals(TexturePixelFormat.RGBA8, refSpecFast.data.pixelFormat)
        assertEquals(9, refSpecFast.data.levels.size)

        val refSpecBaked = requireNotNull(
            packSplitSpecularRgba(
                colorData = specColorSrc,
                alphaData = specAlphaSrc,
                colorTransform = bakedTransformA,
                alphaTransform = bakedTransformB,
                maxDimension = size,
                generateMipChain = true,
            ),
        )
        assertTrue("Distinct specular transforms should bake into output pixels", refSpecBaked.bakedTransforms)
        assertEquals(9, refSpecBaked.data.levels.size)

        val cacheEntryCount = 40
        val transKeys = List(cacheEntryCount) { idx ->
            SplitTransmissionThicknessKey(
                transmissionTextureId = UUID(0x1100L + idx.toLong(), 0x2200L + idx.toLong()),
                transmissionTransform = sharedTransform,
                thicknessTextureId = UUID(0x3300L + idx.toLong(), 0x4400L + idx.toLong()),
                thicknessTransform = sharedTransform,
                targetMaxDimension = 64,
            )
        }
        val specKeys = List(cacheEntryCount) { idx ->
            SplitSpecularKey(
                specularTextureId = UUID(0x5500L + idx.toLong(), 0x6600L + idx.toLong()),
                specularTextureTransform = sharedTransform,
                specularColorTextureId = UUID(0x7700L + idx.toLong(), 0x8800L + idx.toLong()),
                specularColorTextureTransform = sharedTransform,
                targetMaxDimension = 64,
            )
        }
        val smallTransPacked = requireNotNull(
            packSplitTransmissionThicknessRg(
                transmissionData = buildDeterministicRgbaTexture(width = 32, height = 32, seed = 3),
                thicknessData = buildDeterministicRgbaTexture(width = 32, height = 32, seed = 5),
                maxDimension = 32,
                generateMipChain = false,
            ),
        )
        val smallSpecPacked = requireNotNull(
            packSplitSpecularRgba(
                colorData = buildDeterministicRgbaTexture(width = 32, height = 32, seed = 7),
                alphaData = buildDeterministicRgbaTexture(width = 32, height = 32, seed = 9),
                maxDimension = 32,
                generateMipChain = false,
            ),
        )

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val transCache = SplitTransmissionThicknessPackCache(
            maxEntries = 24,
            maxBytes = 256L * 1024L,
            workerScope = scope,
            ownsScope = false,
            initialMaxConcurrentWorkers = 2,
        )
        val specCache = SplitSpecularPackCache(
            maxEntries = 24,
            maxBytes = 256L * 1024L,
            workerScope = scope,
            ownsScope = false,
            initialMaxConcurrentWorkers = 2,
        )

        try {
            fun runCacheBatch(): Long {
                var acc = 0L
                transCache.clear()
                specCache.clear()
                transCache.resize(newMaxEntries = 24, newMaxBytes = 256L * 1024L)
                specCache.resize(newMaxEntries = 24, newMaxBytes = 256L * 1024L)
                for (i in 0 until cacheEntryCount) {
                    val evictedTrans = transCache.put(transKeys[i], smallTransPacked)
                    val evictedSpec = specCache.put(specKeys[i], smallSpecPacked)
                    acc += evictedTrans.size.toLong() + evictedSpec.size.toLong()
                    if (i >= 8) {
                        val hitT = transCache.get(transKeys[i - 4])
                        val hitS = specCache.get(specKeys[i - 4])
                        if (hitT != null) acc += hitT.estimatedBytes
                        if (hitS != null) acc += hitS.estimatedBytes
                    }
                }
                transCache.trimMemory(aggressive = false)
                specCache.trimMemory(aggressive = false)
                transCache.updateWorkerConcurrency(DeviceTier.STANDARD, availableProcessors = 4)
                specCache.updateWorkerConcurrency(DeviceTier.STANDARD, availableProcessors = 4)
                acc += transCache.size.toLong() + specCache.size.toLong() +
                    transCache.totalBytes + specCache.totalBytes
                return acc
            }

            val blackhole = BenchmarkBlackhole()
            val initialBlackholeState = blackhole.flush()

            // Warmup JIT
            repeat(8) {
                val tf = requireNotNull(
                    packSplitTransmissionThicknessRg(
                        transmissionData = transSrc,
                        thicknessData = thickSrc,
                        transmissionTransform = sharedTransform,
                        thicknessTransform = sharedTransform,
                        maxDimension = size,
                        generateMipChain = true,
                    ),
                )
                val tb = requireNotNull(
                    packSplitTransmissionThicknessRg(
                        transmissionData = transSrc,
                        thicknessData = thickSrc,
                        transmissionTransform = bakedTransformA,
                        thicknessTransform = bakedTransformB,
                        maxDimension = size,
                        generateMipChain = true,
                    ),
                )
                val sf = requireNotNull(
                    packSplitSpecularRgba(
                        colorData = specColorSrc,
                        alphaData = specAlphaSrc,
                        colorTransform = sharedTransform,
                        alphaTransform = sharedTransform,
                        maxDimension = size,
                        generateMipChain = true,
                    ),
                )
                val sb = requireNotNull(
                    packSplitSpecularRgba(
                        colorData = specColorSrc,
                        alphaData = specAlphaSrc,
                        colorTransform = bakedTransformA,
                        alphaTransform = bakedTransformB,
                        maxDimension = size,
                        generateMipChain = true,
                    ),
                )
                blackhole.consume(
                    tf.estimatedBytes + tb.estimatedBytes + sf.estimatedBytes + sb.estimatedBytes +
                        runCacheBatch(),
                )
            }

            val samples = 35
            val transFastNs = LongArray(samples)
            val transBakedNs = LongArray(samples)
            val specFastNs = LongArray(samples)
            val specBakedNs = LongArray(samples)
            val cacheOpsNs = LongArray(samples)

            for (s in 0 until samples) {
                val t0 = System.nanoTime()
                var tfAcc = 0L
                repeat(8) {
                    val tf = requireNotNull(
                        packSplitTransmissionThicknessRg(
                            transmissionData = transSrc,
                            thicknessData = thickSrc,
                            transmissionTransform = sharedTransform,
                            thicknessTransform = sharedTransform,
                            maxDimension = size,
                            generateMipChain = true,
                        ),
                    )
                    tfAcc += tf.estimatedBytes + tf.data.levels[0][0].toLong()
                }
                transFastNs[s] = System.nanoTime() - t0
                blackhole.consume(tfAcc)

                val t1 = System.nanoTime()
                val tb = requireNotNull(
                    packSplitTransmissionThicknessRg(
                        transmissionData = transSrc,
                        thicknessData = thickSrc,
                        transmissionTransform = bakedTransformA,
                        thicknessTransform = bakedTransformB,
                        maxDimension = size,
                        generateMipChain = true,
                    ),
                )
                transBakedNs[s] = System.nanoTime() - t1
                blackhole.consume(tb.estimatedBytes + tb.data.levels[0][0].toLong())

                val t2 = System.nanoTime()
                var sfAcc = 0L
                repeat(8) {
                    val sf = requireNotNull(
                        packSplitSpecularRgba(
                            colorData = specColorSrc,
                            alphaData = specAlphaSrc,
                            colorTransform = sharedTransform,
                            alphaTransform = sharedTransform,
                            maxDimension = size,
                            generateMipChain = true,
                        ),
                    )
                    sfAcc += sf.estimatedBytes + sf.data.levels[0][0].toLong()
                }
                specFastNs[s] = System.nanoTime() - t2
                blackhole.consume(sfAcc)

                val t3 = System.nanoTime()
                val sb = requireNotNull(
                    packSplitSpecularRgba(
                        colorData = specColorSrc,
                        alphaData = specAlphaSrc,
                        colorTransform = bakedTransformA,
                        alphaTransform = bakedTransformB,
                        maxDimension = size,
                        generateMipChain = true,
                    ),
                )
                specBakedNs[s] = System.nanoTime() - t3
                blackhole.consume(sb.estimatedBytes + sb.data.levels[0][0].toLong())
            }

            // Isolate cache LRU timing from 256x256 texture packing allocations to avoid GC spikes.
            repeat(60) {
                blackhole.consume(runCacheBatch())
            }
            for (s in 0 until samples) {
                val t4 = System.nanoTime()
                var cacheAcc = 0L
                repeat(30) {
                    cacheAcc += runCacheBatch()
                }
                cacheOpsNs[s] = System.nanoTime() - t4
                blackhole.consume(cacheAcc)
            }

            val flushed = blackhole.flush()
            assertTrue("Expected blackhole consumption", blackhole.consumedCount >= samples * 5L)
            assertNotEquals("Blackhole accumulator should advance", initialBlackholeState, flushed)
            assertNotNull(transCache.get(transKeys.last()))

            BenchmarkReporter.recordNanos(
                suite = "PbrSplitTexturePackerBenchmarkTest",
                metric = "transmission_thickness_fast_path_256_8x",
                samplesNanos = transFastNs,
            )
            BenchmarkReporter.recordNanos(
                suite = "PbrSplitTexturePackerBenchmarkTest",
                metric = "transmission_thickness_uv_bake_256",
                samplesNanos = transBakedNs,
            )
            BenchmarkReporter.recordNanos(
                suite = "PbrSplitTexturePackerBenchmarkTest",
                metric = "specular_fast_path_256_8x",
                samplesNanos = specFastNs,
            )
            BenchmarkReporter.recordNanos(
                suite = "PbrSplitTexturePackerBenchmarkTest",
                metric = "specular_uv_bake_256",
                samplesNanos = specBakedNs,
            )
            BenchmarkReporter.recordNanos(
                suite = "PbrSplitTexturePackerBenchmarkTest",
                metric = "split_pack_caches_lru_1200_ops",
                samplesNanos = cacheOpsNs,
            )
        } finally {
            transCache.close()
            specCache.close()
            scope.cancel()
        }
    }

    private fun buildDeterministicRgbaTexture(width: Int, height: Int, seed: Int): TextureData {
        val pixels = ByteArray(width * height * 4)
        var off = 0
        for (y in 0 until height) {
            for (x in 0 until width) {
                pixels[off] = ((x * 5 + y * 3 + seed) and 0xFF).toByte()
                pixels[off + 1] = ((x * 7 + y * 11 + seed * 3) and 0xFF).toByte()
                pixels[off + 2] = ((x * 13 + y * 2 + seed * 5) and 0xFF).toByte()
                pixels[off + 3] = ((x * 3 + y * 17 + seed * 7) and 0xFF).toByte()
                off += 4
            }
        }
        return TextureData(
            width = width,
            height = height,
            hasAlpha = true,
            levels = listOf(pixels),
            pixelFormat = TexturePixelFormat.RGBA8,
            usage = TextureUsage.LINEAR_DATA,
            isTopDown = false,
        )
    }
}

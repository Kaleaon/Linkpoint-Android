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
 * Deterministic pure-JVM microbenchmarks for CPU ORM (Occlusion-Roughness-Metallic) texture
 * repacking and bounded LRU caching:
 * - [packOrmRgba] exact-size fast path with [buildLinearOrmRgba8MipChain]
 * - [packOrmRgba] bilinear-resample path (mismatched input dimensions) with mip-chain generation
 * - [OrmRepackCache] LRU put, get, eviction, resize, and trim cycles
 */
class OrmRepackerBenchmarkTest {

    @Test
    fun benchmarkOrmRepackerAndLruCache() {
        val size = 256
        val mrSrc = buildDeterministicRgbaTexture(width = size, height = size, seed = 17)
        val occExactSrc = buildDeterministicRgbaTexture(width = size, height = size, seed = 31)
        val occHalfSrc = buildDeterministicRgbaTexture(width = size / 2, height = size / 2, seed = 53, isTopDown = true)
        val sharedTransform = TextureTransform(
            offsetU = 0.125f,
            offsetV = -0.25f,
            scaleU = 2.0f,
            scaleV = 2.0f,
            rotation = 0f,
        )

        val refFast = requireNotNull(
            packOrmRgba(
                mrData = mrSrc,
                occlusionData = occExactSrc,
                mrTransform = sharedTransform,
                occlusionTransform = sharedTransform,
                maxDimension = size,
                generateMipChain = true,
            ),
        )
        assertEquals(size, refFast.data.width)
        assertEquals(size, refFast.data.height)
        assertEquals(TexturePixelFormat.RGBA8, refFast.data.pixelFormat)
        assertEquals(TextureUsage.LINEAR_DATA, refFast.data.usage)
        assertFalse(refFast.data.isTopDown)
        assertEquals(9, refFast.data.levels.size)
        assertEquals(sharedTransform, refFast.outputTransform)

        val refResample = requireNotNull(
            packOrmRgba(
                mrData = mrSrc,
                occlusionData = occHalfSrc,
                mrTransform = sharedTransform,
                occlusionTransform = sharedTransform,
                maxDimension = size,
                generateMipChain = true,
            ),
        )
        assertEquals(size, refResample.data.width)
        assertEquals(size, refResample.data.height)
        assertEquals(TexturePixelFormat.RGBA8, refResample.data.pixelFormat)
        assertEquals(9, refResample.data.levels.size)

        val cacheEntryCount = 40
        val keys = List(cacheEntryCount) { idx ->
            OrmRepackKey(
                mrTextureId = UUID(0x2100L + idx.toLong(), 0x3200L + idx.toLong()),
                occlusionTextureId = UUID(0x4300L + idx.toLong(), 0x5400L + idx.toLong()),
                targetMaxDimension = 64,
            )
        }
        val smallPacked = requireNotNull(
            packOrmRgba(
                mrData = buildDeterministicRgbaTexture(width = 32, height = 32, seed = 5),
                occlusionData = buildDeterministicRgbaTexture(width = 32, height = 32, seed = 11),
                maxDimension = 32,
                generateMipChain = false,
            ),
        )

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val cache = OrmRepackCache(
            maxEntries = 24,
            maxBytes = 256L * 1024L,
            workerScope = scope,
            ownsScope = false,
            initialMaxConcurrentWorkers = 2,
        )

        try {
            fun runCacheBatch(): Long {
                var acc = 0L
                cache.clear()
                cache.resize(newMaxEntries = 24, newMaxBytes = 256L * 1024L)
                for (i in 0 until cacheEntryCount) {
                    val evicted = cache.put(keys[i], smallPacked)
                    acc += evicted.size.toLong()
                    if (i >= 8) {
                        val hit = cache.get(keys[i - 4])
                        if (hit != null) acc += hit.estimatedBytes
                    }
                }
                acc += cache.evictBySourceTextureId(requireNotNull(keys[cacheEntryCount - 5].mrTextureId)).toLong()
                cache.trimMemory(aggressive = false)
                cache.updateWorkerConcurrency(DeviceTier.STANDARD, availableProcessors = 4)
                acc += cache.size.toLong() + cache.totalBytes
                return acc
            }

            val blackhole = BenchmarkBlackhole()
            val initialBlackholeState = blackhole.flush()

            // Warmup JIT (ensure C2 compiles cache LRU path before timed sampling)
            repeat(12) {
                val fast = requireNotNull(
                    packOrmRgba(
                        mrData = mrSrc,
                        occlusionData = occExactSrc,
                        mrTransform = sharedTransform,
                        occlusionTransform = sharedTransform,
                        maxDimension = size,
                        generateMipChain = true,
                    ),
                )
                val resampled = requireNotNull(
                    packOrmRgba(
                        mrData = mrSrc,
                        occlusionData = occHalfSrc,
                        mrTransform = sharedTransform,
                        occlusionTransform = sharedTransform,
                        maxDimension = size,
                        generateMipChain = true,
                    ),
                )
                var warmCacheAcc = 0L
                repeat(20) {
                    warmCacheAcc += runCacheBatch()
                }
                blackhole.consume(fast.estimatedBytes + resampled.estimatedBytes + warmCacheAcc)
            }

            val samples = 35
            val fastPathNs = LongArray(samples)
            val bilinearResampleNs = LongArray(samples)
            val cacheOpsNs = LongArray(samples)

            for (s in 0 until samples) {
                val t0 = System.nanoTime()
                var fastAcc = 0L
                repeat(8) {
                    val packed = requireNotNull(
                        packOrmRgba(
                            mrData = mrSrc,
                            occlusionData = occExactSrc,
                            mrTransform = sharedTransform,
                            occlusionTransform = sharedTransform,
                            maxDimension = size,
                            generateMipChain = true,
                        ),
                    )
                    fastAcc += packed.estimatedBytes + packed.data.levels[0][0].toLong()
                }
                fastPathNs[s] = System.nanoTime() - t0
                blackhole.consume(fastAcc)

                val t1 = System.nanoTime()
                var resampleAcc = 0L
                repeat(2) {
                    val packed = requireNotNull(
                        packOrmRgba(
                            mrData = mrSrc,
                            occlusionData = occHalfSrc,
                            mrTransform = sharedTransform,
                            occlusionTransform = sharedTransform,
                            maxDimension = size,
                            generateMipChain = true,
                        ),
                    )
                    resampleAcc += packed.estimatedBytes + packed.data.levels[0][0].toLong()
                }
                bilinearResampleNs[s] = System.nanoTime() - t1
                blackhole.consume(resampleAcc)

                val t2 = System.nanoTime()
                var cacheAcc = 0L
                repeat(30) {
                    cacheAcc += runCacheBatch()
                }
                cacheOpsNs[s] = System.nanoTime() - t2
                blackhole.consume(cacheAcc)
            }

            val flushed = blackhole.flush()
            assertTrue("Expected blackhole consumption", blackhole.consumedCount >= samples * 3L)
            assertNotEquals("Blackhole accumulator should advance", initialBlackholeState, flushed)
            assertNotNull(cache.get(keys.last()))

            BenchmarkReporter.recordNanos(
                suite = "OrmRepackerBenchmarkTest",
                metric = "orm_repack_fast_path_256_8x",
                samplesNanos = fastPathNs,
            )
            BenchmarkReporter.recordNanos(
                suite = "OrmRepackerBenchmarkTest",
                metric = "orm_repack_bilinear_resample_256_2x",
                samplesNanos = bilinearResampleNs,
            )
            BenchmarkReporter.recordNanos(
                suite = "OrmRepackerBenchmarkTest",
                metric = "orm_repack_cache_lru_1200_ops",
                samplesNanos = cacheOpsNs,
            )
        } finally {
            cache.close()
            scope.cancel()
        }
    }

    private fun buildDeterministicRgbaTexture(
        width: Int,
        height: Int,
        seed: Int,
        isTopDown: Boolean = false,
    ): TextureData {
        val pixels = ByteArray(width * height * 4)
        var off = 0
        for (y in 0 until height) {
            for (x in 0 until width) {
                pixels[off] = ((x * 5 + y * 3 + seed) and 0xFF).toByte()
                pixels[off + 1] = ((x * 7 + y * 11 + seed * 3) and 0xFF).toByte()
                pixels[off + 2] = ((x * 13 + y * 2 + seed * 5) and 0xFF).toByte()
                pixels[off + 3] = 0xFF.toByte()
                off += 4
            }
        }
        return TextureData(
            width = width,
            height = height,
            hasAlpha = false,
            levels = listOf(pixels),
            pixelFormat = TexturePixelFormat.RGBA8,
            usage = TextureUsage.LINEAR_DATA,
            isTopDown = isTopDown,
        )
    }
}

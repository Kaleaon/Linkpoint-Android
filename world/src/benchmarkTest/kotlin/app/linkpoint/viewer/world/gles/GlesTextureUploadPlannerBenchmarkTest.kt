package app.linkpoint.viewer.world.gles

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.viewer.world.shared.PreparedFilamentPixelFormat
import app.linkpoint.viewer.world.shared.PreparedFilamentTexture
import app.linkpoint.viewer.world.shared.TextureColorSpace
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Deterministic pure-JVM microbenchmarks for [GlesTextureUploadPlanner]:
 * - [GlesTextureUploadPlanner.planPreparedUncompressedUpload]
 * - [GlesTextureUploadPlanner.planNormalMipChainUpload]
 * - [GlesTextureUploadPlanner.planCompressedUpload]
 */
class GlesTextureUploadPlannerBenchmarkTest {

    private class PreparedFixture(
        val data: TextureData,
        val prepared: PreparedFilamentTexture,
        val useRgb565: Boolean,
        val maxTextureSize: Int,
        val isEs3: Boolean,
        val allowGpuMipmapGeneration: Boolean,
        val colorSpace: TextureColorSpace,
    )

    private class NormalFixture(
        val data: TextureData,
        val maxTextureSize: Int,
        val isEs3: Boolean,
    )

    private class CompressedFixture(
        val width: Int,
        val height: Int,
        val availableLevels: Int,
        val isEs3: Boolean,
        val maxTextureSize: Int,
    )

    private fun buildMipChainBytes(
        width: Int,
        height: Int,
        bytesPerPixel: Int,
        levelCount: Int,
    ): List<ByteArray> {
        val levels = ArrayList<ByteArray>(levelCount)
        var w = width
        var h = height
        for (i in 0 until levelCount) {
            val _ = levels.add(ByteArray(w * h * bytesPerPixel))
            w = (w / 2).coerceAtLeast(1)
            h = (h / 2).coerceAtLeast(1)
        }
        return levels
    }

    @Test
    fun benchmarkTextureUploadPlanners() {
        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()

        // Pre-allocate prepared uncompressed upload fixtures (POT, NPOT, oversized downscale, RGB565, ES2/ES3).
        val rgba256Levels = buildMipChainBytes(256, 256, bytesPerPixel = 4, levelCount = 9)
        val rgba128Levels = buildMipChainBytes(128, 128, bytesPerPixel = 4, levelCount = 8)
        val rgb565FullLevels = buildMipChainBytes(256, 256, bytesPerPixel = 2, levelCount = 9)
        val npot96x64Level0 = buildMipChainBytes(96, 64, bytesPerPixel = 4, levelCount = 1)
        val rgba64FullLevels = buildMipChainBytes(64, 64, bytesPerPixel = 4, levelCount = 7)

        val preparedFixtures = arrayOf(
            // ES3 sRGB RGBA8 with full CPU mip chain and maxTextureSize clamping (256 -> 128)
            PreparedFixture(
                data = TextureData(256, 256, hasAlpha = true, levels = rgba256Levels, pixelFormat = TexturePixelFormat.RGBA8),
                prepared = PreparedFilamentTexture(
                    format = PreparedFilamentPixelFormat.RGBA8,
                    levels = rgba256Levels,
                    isCompactedRgb565 = false,
                    hasFullMipChain = true,
                    isSrgbMipped = true,
                ),
                useRgb565 = false,
                maxTextureSize = 128,
                isEs3 = true,
                allowGpuMipmapGeneration = true,
                colorSpace = TextureColorSpace.SRGB,
            ),
            // ES3 sRGB compacted RGB565 with CPU sRGB mip chain
            PreparedFixture(
                data = TextureData(256, 256, hasAlpha = false, levels = rgba256Levels, pixelFormat = TexturePixelFormat.RGBA8),
                prepared = PreparedFilamentTexture(
                    format = PreparedFilamentPixelFormat.RGB565,
                    levels = rgb565FullLevels,
                    isCompactedRgb565 = true,
                    hasFullMipChain = true,
                    isSrgbMipped = true,
                ),
                useRgb565 = true,
                maxTextureSize = 256,
                isEs3 = true,
                allowGpuMipmapGeneration = true,
                colorSpace = TextureColorSpace.SRGB,
            ),
            // ES2 sRGB RGBA8 with CPU sRGB mip chain
            PreparedFixture(
                data = TextureData(128, 128, hasAlpha = true, levels = rgba128Levels, pixelFormat = TexturePixelFormat.RGBA8),
                prepared = PreparedFilamentTexture(
                    format = PreparedFilamentPixelFormat.RGBA8,
                    levels = rgba128Levels,
                    isCompactedRgb565 = false,
                    hasFullMipChain = true,
                    isSrgbMipped = true,
                ),
                useRgb565 = false,
                maxTextureSize = 256,
                isEs3 = false,
                allowGpuMipmapGeneration = true,
                colorSpace = TextureColorSpace.SRGB,
            ),
            // ES3 LINEAR RGBA8 single-level NPOT with GPU mipmap generation
            PreparedFixture(
                data = TextureData(96, 64, hasAlpha = false, levels = npot96x64Level0, pixelFormat = TexturePixelFormat.RGBA8),
                prepared = PreparedFilamentTexture(
                    format = PreparedFilamentPixelFormat.RGBA8,
                    levels = npot96x64Level0,
                    isCompactedRgb565 = false,
                    hasFullMipChain = false,
                    isSrgbMipped = false,
                ),
                useRgb565 = false,
                maxTextureSize = 256,
                isEs3 = true,
                allowGpuMipmapGeneration = true,
                colorSpace = TextureColorSpace.LINEAR,
            ),
            // ES3 LINEAR RGBA8 with linear prebuilt mip chain
            PreparedFixture(
                data = TextureData(64, 64, hasAlpha = false, levels = rgba64FullLevels, pixelFormat = TexturePixelFormat.RGBA8),
                prepared = PreparedFilamentTexture(
                    format = PreparedFilamentPixelFormat.RGBA8,
                    levels = rgba64FullLevels,
                    isCompactedRgb565 = false,
                    hasFullMipChain = true,
                    isSrgbMipped = false,
                ),
                useRgb565 = false,
                maxTextureSize = 256,
                isEs3 = true,
                allowGpuMipmapGeneration = false,
                colorSpace = TextureColorSpace.LINEAR,
            ),
        )

        // Pre-allocate normal mip-chain fixtures (RG8 ES3, RGBA8 ES2/ES3, partial mip chain, downscaled).
        val rg8Full256 = buildMipChainBytes(256, 256, bytesPerPixel = 2, levelCount = 9)
        val rg8Partial128 = buildMipChainBytes(128, 128, bytesPerPixel = 2, levelCount = 4)
        val normalFixtures = arrayOf(
            NormalFixture(
                data = TextureData(
                    width = 256,
                    height = 256,
                    hasAlpha = false,
                    levels = rg8Full256,
                    pixelFormat = TexturePixelFormat.RG8,
                    usage = TextureUsage.TANGENT_NORMAL,
                    isTopDown = true,
                ),
                maxTextureSize = 128,
                isEs3 = true,
            ),
            NormalFixture(
                data = TextureData(
                    width = 128,
                    height = 128,
                    hasAlpha = false,
                    levels = rg8Partial128,
                    pixelFormat = TexturePixelFormat.RG8,
                    usage = TextureUsage.TANGENT_NORMAL,
                    isTopDown = true,
                ),
                maxTextureSize = 256,
                isEs3 = true,
            ),
            NormalFixture(
                data = TextureData(
                    width = 128,
                    height = 128,
                    hasAlpha = false,
                    levels = rgba128Levels,
                    pixelFormat = TexturePixelFormat.RGBA8,
                    usage = TextureUsage.TANGENT_NORMAL,
                    isTopDown = true,
                ),
                maxTextureSize = 256,
                isEs3 = false,
            ),
            NormalFixture(
                data = TextureData(
                    width = 256,
                    height = 256,
                    hasAlpha = false,
                    levels = rgba256Levels,
                    pixelFormat = TexturePixelFormat.RGBA8,
                    usage = TextureUsage.TANGENT_NORMAL,
                    isTopDown = true,
                ),
                maxTextureSize = 128,
                isEs3 = true,
            ),
        )

        // Pre-allocate compressed upload fixtures (POT, NPOT, downscaled, partial mip chain, ES2/ES3).
        val compressedFixtures = arrayOf(
            CompressedFixture(width = 1024, height = 1024, availableLevels = 11, isEs3 = true, maxTextureSize = 512),
            CompressedFixture(width = 512, height = 512, availableLevels = 6, isEs3 = true, maxTextureSize = 1024),
            CompressedFixture(width = 512, height = 256, availableLevels = 10, isEs3 = false, maxTextureSize = 1024),
            CompressedFixture(width = 300, height = 200, availableLevels = 5, isEs3 = true, maxTextureSize = 1024),
            CompressedFixture(width = 256, height = 256, availableLevels = 9, isEs3 = false, maxTextureSize = 128),
        )

        // Verify all fixtures produce valid non-null plans before timing.
        for (f in preparedFixtures) {
            assertNotNull(
                GlesTextureUploadPlanner.planPreparedUncompressedUpload(
                    data = f.data,
                    prepared = f.prepared,
                    useRgb565 = f.useRgb565,
                    maxTextureSize = f.maxTextureSize,
                    isEs3 = f.isEs3,
                    allowGpuMipmapGeneration = f.allowGpuMipmapGeneration,
                    colorSpace = f.colorSpace,
                ),
            )
        }
        for (f in normalFixtures) {
            assertNotNull(
                GlesTextureUploadPlanner.planNormalMipChainUpload(
                    data = f.data,
                    maxTextureSize = f.maxTextureSize,
                    isEs3 = f.isEs3,
                ),
            )
        }
        for (f in compressedFixtures) {
            assertNotNull(
                GlesTextureUploadPlanner.planCompressedUpload(
                    width = f.width,
                    height = f.height,
                    availableLevels = f.availableLevels,
                    isEs3 = f.isEs3,
                    maxTextureSize = f.maxTextureSize,
                ),
            )
        }

        val evalsPerSample = 1_000
        val warmupIterations = 30
        val sampleCount = 40

        fun runPreparedBatch(): Long {
            var acc = 0L
            val count = preparedFixtures.size
            for (i in 0 until evalsPerSample) {
                val f = preparedFixtures[i % count]
                val plan = GlesTextureUploadPlanner.planPreparedUncompressedUpload(
                    data = f.data,
                    prepared = f.prepared,
                    useRgb565 = f.useRgb565,
                    maxTextureSize = f.maxTextureSize,
                    isEs3 = f.isEs3,
                    allowGpuMipmapGeneration = f.allowGpuMipmapGeneration,
                    colorSpace = f.colorSpace,
                )
                if (plan != null) {
                    acc += plan.levelsToUpload.toLong() + plan.uploadWidth.toLong() + plan.startLevel.toLong()
                }
            }
            return acc
        }

        fun runNormalBatch(): Long {
            var acc = 0L
            val count = normalFixtures.size
            for (i in 0 until evalsPerSample) {
                val f = normalFixtures[i % count]
                val plan = GlesTextureUploadPlanner.planNormalMipChainUpload(
                    data = f.data,
                    maxTextureSize = f.maxTextureSize,
                    isEs3 = f.isEs3,
                )
                if (plan != null) {
                    acc += plan.levelsToUpload.toLong() + plan.bytesPerPixel.toLong() + plan.uploadWidth.toLong()
                }
            }
            return acc
        }

        fun runCompressedBatch(): Long {
            var acc = 0L
            val count = compressedFixtures.size
            for (i in 0 until evalsPerSample) {
                val f = compressedFixtures[i % count]
                val plan = GlesTextureUploadPlanner.planCompressedUpload(
                    width = f.width,
                    height = f.height,
                    availableLevels = f.availableLevels,
                    isEs3 = f.isEs3,
                    maxTextureSize = f.maxTextureSize,
                )
                if (plan != null) {
                    acc += plan.levelsToUpload.toLong() + plan.uploadWidth.toLong() + (plan.maxLevelToSet ?: 0).toLong()
                }
            }
            return acc
        }

        repeat(warmupIterations) {
            blackhole.consume(runPreparedBatch())
            blackhole.consume(runNormalBatch())
            blackhole.consume(runCompressedBatch())
        }

        val preparedSamplesNs = LongArray(sampleCount)
        val normalSamplesNs = LongArray(sampleCount)
        val compressedSamplesNs = LongArray(sampleCount)

        for (s in 0 until sampleCount) {
            val t0 = System.nanoTime()
            val preparedAcc = runPreparedBatch()
            preparedSamplesNs[s] = System.nanoTime() - t0
            blackhole.consume(preparedAcc)

            val t1 = System.nanoTime()
            val normalAcc = runNormalBatch()
            normalSamplesNs[s] = System.nanoTime() - t1
            blackhole.consume(normalAcc)

            val t2 = System.nanoTime()
            val compressedAcc = runCompressedBatch()
            compressedSamplesNs[s] = System.nanoTime() - t2
            blackhole.consume(compressedAcc)
        }

        val flushed = blackhole.flush()
        assertTrue("Expected blackhole consumption", blackhole.consumedCount >= sampleCount * 3L)
        assertNotEquals("Blackhole state should advance", initialBlackholeState, flushed)

        BenchmarkReporter.recordNanos(
            suite = "GlesTextureUploadPlannerBenchmarkTest",
            metric = "plan_prepared_uncompressed_upload_1000_evals",
            samplesNanos = preparedSamplesNs,
            unit = "ms",
        )
        BenchmarkReporter.recordNanos(
            suite = "GlesTextureUploadPlannerBenchmarkTest",
            metric = "plan_normal_mip_chain_upload_1000_evals",
            samplesNanos = normalSamplesNs,
            unit = "ms",
        )
        BenchmarkReporter.recordNanos(
            suite = "GlesTextureUploadPlannerBenchmarkTest",
            metric = "plan_compressed_upload_1000_evals",
            samplesNanos = compressedSamplesNs,
            unit = "ms",
        )
    }
}

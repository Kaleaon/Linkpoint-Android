package app.linkpoint.viewer.world.gles

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.viewer.world.shared.PreparedFilamentPixelFormat
import app.linkpoint.viewer.world.shared.PreparedFilamentTexture
import app.linkpoint.viewer.world.shared.TextureColorSpace
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Deterministic pure-JVM microbenchmarks for [GlesTextureUploadPlanner]:
 * - [GlesTextureUploadPlanner.planPreparedUncompressedUpload] across RGBA8/RGB565, ES 2/ES 3,
 *   sRGB/linear, POT/NPOT, and oversized mip-clamping fixtures
 * - [GlesTextureUploadPlanner.planNormalMipChainUpload] across RG8 and RGBA8 normal mip chains
 * - [GlesTextureUploadPlanner.planCompressedUpload] across ASTC/ETC2 mip chains and max-size limits
 */
class GlesTextureUploadPlannerBenchmarkTest {

    private class PreparedUploadCase(
        val data: TextureData,
        val prepared: PreparedFilamentTexture,
        val useRgb565: Boolean,
        val maxTextureSize: Int,
        val isEs3: Boolean,
        val allowGpuMipmapGeneration: Boolean,
        val colorSpace: TextureColorSpace,
    )

    private class NormalMipCase(
        val data: TextureData,
        val maxTextureSize: Int,
        val isEs3: Boolean,
    )

    private class CompressedUploadCase(
        val width: Int,
        val height: Int,
        val availableLevels: Int,
        val isEs3: Boolean,
        val maxTextureSize: Int,
    )

    private fun buildMipLevels(width: Int, height: Int, bytesPerPixel: Int, maxLevels: Int = Int.MAX_VALUE): List<ByteArray> {
        val levels = ArrayList<ByteArray>()
        var w = width
        var h = height
        while (levels.size < maxLevels) {
            val _ = levels.add(ByteArray(w * h * bytesPerPixel))
            if (w <= 1 && h <= 1) break
            w = (w / 2).coerceAtLeast(1)
            h = (h / 2).coerceAtLeast(1)
        }
        return levels
    }

    @Test
    fun benchmarkTextureUploadPlanners() {
        // Pre-allocate prepared uncompressed upload fixtures (RGBA8/RGB565, POT/NPOT, ES2/ES3, sRGB/linear).
        val rgba512Full = buildMipLevels(512, 512, bytesPerPixel = 4)
        val rgba512Single = listOf(rgba512Full[0])
        val rgb565Full256 = buildMipLevels(256, 256, bytesPerPixel = 2)
        val rgbaNpotSingle = listOf(ByteArray(300 * 180 * 4))
        val rgba1024Full = buildMipLevels(1024, 512, bytesPerPixel = 4)

        val preparedCases = arrayOf(
            PreparedUploadCase(
                data = TextureData(512, 512, hasAlpha = true, levels = rgba512Single, pixelFormat = TexturePixelFormat.RGBA8),
                prepared = PreparedFilamentTexture(
                    format = PreparedFilamentPixelFormat.RGBA8,
                    levels = rgba512Full,
                    isCompactedRgb565 = false,
                    hasFullMipChain = true,
                    isSrgbMipped = true,
                ),
                useRgb565 = false,
                maxTextureSize = 2048,
                isEs3 = true,
                allowGpuMipmapGeneration = true,
                colorSpace = TextureColorSpace.SRGB,
            ),
            PreparedUploadCase(
                data = TextureData(256, 256, hasAlpha = false, levels = listOf(ByteArray(256 * 256 * 4)), pixelFormat = TexturePixelFormat.RGBA8),
                prepared = PreparedFilamentTexture(
                    format = PreparedFilamentPixelFormat.RGB565,
                    levels = rgb565Full256,
                    isCompactedRgb565 = true,
                    hasFullMipChain = true,
                    isSrgbMipped = true,
                ),
                useRgb565 = true,
                maxTextureSize = 2048,
                isEs3 = true,
                allowGpuMipmapGeneration = false,
                colorSpace = TextureColorSpace.SRGB,
            ),
            PreparedUploadCase(
                data = TextureData(512, 512, hasAlpha = false, levels = rgba512Single, pixelFormat = TexturePixelFormat.RGBA8),
                prepared = PreparedFilamentTexture(
                    format = PreparedFilamentPixelFormat.RGBA8,
                    levels = rgba512Full,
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
            PreparedUploadCase(
                data = TextureData(300, 180, hasAlpha = true, levels = rgbaNpotSingle, pixelFormat = TexturePixelFormat.RGBA8),
                prepared = PreparedFilamentTexture(
                    format = PreparedFilamentPixelFormat.RGBA8,
                    levels = rgbaNpotSingle,
                    isCompactedRgb565 = false,
                    hasFullMipChain = false,
                    isSrgbMipped = false,
                ),
                useRgb565 = false,
                maxTextureSize = 2048,
                isEs3 = true,
                allowGpuMipmapGeneration = true,
                colorSpace = TextureColorSpace.LINEAR,
            ),
            PreparedUploadCase(
                data = TextureData(1024, 512, hasAlpha = false, levels = listOf(rgba1024Full[0]), pixelFormat = TexturePixelFormat.RGBA8),
                prepared = PreparedFilamentTexture(
                    format = PreparedFilamentPixelFormat.RGBA8,
                    levels = rgba1024Full,
                    isCompactedRgb565 = false,
                    hasFullMipChain = true,
                    isSrgbMipped = false,
                ),
                useRgb565 = false,
                maxTextureSize = 512,
                isEs3 = true,
                allowGpuMipmapGeneration = true,
                colorSpace = TextureColorSpace.LINEAR,
            ),
            PreparedUploadCase(
                data = TextureData(512, 512, hasAlpha = true, levels = rgba512Single, pixelFormat = TexturePixelFormat.RGBA8),
                prepared = PreparedFilamentTexture(
                    format = PreparedFilamentPixelFormat.RGBA8,
                    levels = rgba512Single,
                    isCompactedRgb565 = false,
                    hasFullMipChain = false,
                    isSrgbMipped = false,
                ),
                useRgb565 = false,
                maxTextureSize = 2048,
                isEs3 = true,
                allowGpuMipmapGeneration = true,
                colorSpace = TextureColorSpace.SRGB,
            ),
        )

        // Pre-allocate normal mip-chain fixtures (RG8 and RGBA8, full and partial chains, ES2/ES3).
        val rg8Full512 = buildMipLevels(512, 512, bytesPerPixel = 2)
        val rg8Partial256 = buildMipLevels(256, 256, bytesPerPixel = 2, maxLevels = 4)
        val rgbaNormalFull256 = buildMipLevels(256, 256, bytesPerPixel = 4)
        val normalCases = arrayOf(
            NormalMipCase(
                data = TextureData(512, 512, hasAlpha = false, levels = rg8Full512, pixelFormat = TexturePixelFormat.RG8),
                maxTextureSize = 2048,
                isEs3 = true,
            ),
            NormalMipCase(
                data = TextureData(512, 512, hasAlpha = false, levels = rg8Full512, pixelFormat = TexturePixelFormat.RG8),
                maxTextureSize = 256,
                isEs3 = true,
            ),
            NormalMipCase(
                data = TextureData(256, 256, hasAlpha = false, levels = rg8Partial256, pixelFormat = TexturePixelFormat.RG8),
                maxTextureSize = 2048,
                isEs3 = true,
            ),
            NormalMipCase(
                data = TextureData(256, 256, hasAlpha = false, levels = rgbaNormalFull256, pixelFormat = TexturePixelFormat.RGBA8),
                maxTextureSize = 2048,
                isEs3 = false,
            ),
            NormalMipCase(
                data = TextureData(512, 512, hasAlpha = false, levels = rgba512Full, pixelFormat = TexturePixelFormat.RGBA8),
                maxTextureSize = 256,
                isEs3 = false,
            ),
            NormalMipCase(
                data = TextureData(1024, 512, hasAlpha = false, levels = rgba1024Full, pixelFormat = TexturePixelFormat.RGBA8),
                maxTextureSize = 512,
                isEs3 = true,
            ),
        )

        // Pre-allocate compressed upload parameter tuples.
        val compressedCases = arrayOf(
            CompressedUploadCase(width = 1024, height = 1024, availableLevels = 11, isEs3 = true, maxTextureSize = 2048),
            CompressedUploadCase(width = 2048, height = 1024, availableLevels = 12, isEs3 = true, maxTextureSize = 512),
            CompressedUploadCase(width = 512, height = 512, availableLevels = 6, isEs3 = true, maxTextureSize = 2048),
            CompressedUploadCase(width = 512, height = 512, availableLevels = 10, isEs3 = false, maxTextureSize = 2048),
            CompressedUploadCase(width = 300, height = 200, availableLevels = 1, isEs3 = false, maxTextureSize = 2048),
            CompressedUploadCase(width = 256, height = 256, availableLevels = 9, isEs3 = true, maxTextureSize = 128),
        )

        // Behavioral sanity checks before timing.
        for (c in preparedCases) {
            val plan = GlesTextureUploadPlanner.planPreparedUncompressedUpload(
                data = c.data,
                prepared = c.prepared,
                useRgb565 = c.useRgb565,
                maxTextureSize = c.maxTextureSize,
                isEs3 = c.isEs3,
                allowGpuMipmapGeneration = c.allowGpuMipmapGeneration,
                colorSpace = c.colorSpace,
            )
            assertNotNull("Expected valid prepared upload plan", plan)
        }
        for (c in normalCases) {
            val plan = GlesTextureUploadPlanner.planNormalMipChainUpload(
                data = c.data,
                maxTextureSize = c.maxTextureSize,
                isEs3 = c.isEs3,
            )
            assertNotNull("Expected valid normal mip-chain upload plan", plan)
        }
        for (c in compressedCases) {
            val plan = GlesTextureUploadPlanner.planCompressedUpload(
                width = c.width,
                height = c.height,
                availableLevels = c.availableLevels,
                isEs3 = c.isEs3,
                maxTextureSize = c.maxTextureSize,
            )
            assertNotNull("Expected valid compressed upload plan", plan)
        }

        fun runPreparedBatch(iterations: Int): Long {
            var acc = 0L
            for (i in 0 until iterations) {
                val c = preparedCases[i % preparedCases.size]
                val plan = GlesTextureUploadPlanner.planPreparedUncompressedUpload(
                    data = c.data,
                    prepared = c.prepared,
                    useRgb565 = c.useRgb565,
                    maxTextureSize = c.maxTextureSize,
                    isEs3 = c.isEs3,
                    allowGpuMipmapGeneration = c.allowGpuMipmapGeneration,
                    colorSpace = c.colorSpace,
                )
                if (plan != null) {
                    acc += plan.startLevel.toLong() +
                        plan.levelsToUpload.toLong() +
                        plan.uploadWidth.toLong() +
                        plan.wrapMode.toLong()
                }
            }
            return acc
        }

        fun runNormalMipBatch(iterations: Int): Long {
            var acc = 0L
            for (i in 0 until iterations) {
                val c = normalCases[i % normalCases.size]
                val plan = GlesTextureUploadPlanner.planNormalMipChainUpload(
                    data = c.data,
                    maxTextureSize = c.maxTextureSize,
                    isEs3 = c.isEs3,
                )
                if (plan != null) {
                    acc += plan.startLevel.toLong() +
                        plan.levelsToUpload.toLong() +
                        plan.bytesPerPixel.toLong() +
                        plan.uploadWidth.toLong()
                }
            }
            return acc
        }

        fun runCompressedBatch(iterations: Int): Long {
            var acc = 0L
            for (i in 0 until iterations) {
                val c = compressedCases[i % compressedCases.size]
                val plan = GlesTextureUploadPlanner.planCompressedUpload(
                    width = c.width,
                    height = c.height,
                    availableLevels = c.availableLevels,
                    isEs3 = c.isEs3,
                    maxTextureSize = c.maxTextureSize,
                )
                if (plan != null) {
                    acc += plan.startLevel.toLong() +
                        plan.levelsToUpload.toLong() +
                        plan.uploadWidth.toLong() +
                        (plan.maxLevelToSet ?: -1).toLong()
                }
            }
            return acc
        }

        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()

        val sampleCount = 40
        val warmupIterations = 60
        val preparedIterations = 4_000
        val normalIterations = 4_000
        val compressedIterations = 8_000
        val preparedSamplesNs = LongArray(sampleCount)
        val normalSamplesNs = LongArray(sampleCount)
        val compressedSamplesNs = LongArray(sampleCount)

        // Phase 1: Prepared uncompressed upload planner
        repeat(warmupIterations) {
            blackhole.consume(runPreparedBatch(iterations = preparedIterations))
        }
        for (s in 0 until sampleCount) {
            val t0 = System.nanoTime()
            val preparedAcc = runPreparedBatch(iterations = preparedIterations)
            preparedSamplesNs[s] = System.nanoTime() - t0
            blackhole.consume(preparedAcc)
        }

        // Phase 2: Normal mip-chain upload planner
        repeat(warmupIterations) {
            blackhole.consume(runNormalMipBatch(iterations = normalIterations))
        }
        for (s in 0 until sampleCount) {
            val t1 = System.nanoTime()
            val normalAcc = runNormalMipBatch(iterations = normalIterations)
            normalSamplesNs[s] = System.nanoTime() - t1
            blackhole.consume(normalAcc)
        }

        // Phase 3: Compressed upload planner
        repeat(warmupIterations) {
            blackhole.consume(runCompressedBatch(iterations = compressedIterations))
        }
        for (s in 0 until sampleCount) {
            val t2 = System.nanoTime()
            val compressedAcc = runCompressedBatch(iterations = compressedIterations)
            compressedSamplesNs[s] = System.nanoTime() - t2
            blackhole.consume(compressedAcc)
        }

        val flushed = blackhole.flush()
        assertTrue("Expected blackhole consumption", blackhole.consumedCount >= sampleCount * 3L)
        assertNotEquals("Blackhole accumulator should advance", initialBlackholeState, flushed)

        BenchmarkReporter.recordNanos(
            suite = "GlesTextureUploadPlannerBenchmarkTest",
            metric = "plan_prepared_uncompressed_upload_4000_calls",
            samplesNanos = preparedSamplesNs,
            unit = "us/pass",
            scaleDivisor = 1_000.0,
        )
        BenchmarkReporter.recordNanos(
            suite = "GlesTextureUploadPlannerBenchmarkTest",
            metric = "plan_normal_mip_chain_upload_4000_calls",
            samplesNanos = normalSamplesNs,
            unit = "us/pass",
            scaleDivisor = 1_000.0,
        )
        BenchmarkReporter.recordNanos(
            suite = "GlesTextureUploadPlannerBenchmarkTest",
            metric = "plan_compressed_upload_8000_calls",
            samplesNanos = compressedSamplesNs,
            unit = "us/pass",
            scaleDivisor = 1_000.0,
        )
    }
}

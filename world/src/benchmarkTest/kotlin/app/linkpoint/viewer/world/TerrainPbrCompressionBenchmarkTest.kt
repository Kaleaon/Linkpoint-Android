package app.linkpoint.viewer.world

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.image.TextureUsage
import com.google.android.filament.Texture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Deterministic pure-JVM microbenchmark for [TerrainPbrCompression] and
 * [TerrainPbrArrayPipeline], covering RGBA8 slice downscale/vertical-flip resampling,
 * metallic-roughness + occlusion channel compositing, hardware format profile selection,
 * mip byte estimation, and pooled compressed/uncompressed 2D-array slice uploads.
 */
class TerrainPbrCompressionBenchmarkTest {

    private class FakeArrayTex(
        val id: Int,
        var uploads: Int = 0,
        var mipGenCount: Int = 0,
    )

    private fun makeDeterministicRgba(width: Int, height: Int, seed: Int): ByteArray {
        val out = ByteArray(width * height * 4)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val base = (y * width + x) * 4
                out[base] = ((x * 5 + y * 3 + seed) and 0xFF).toByte()
                out[base + 1] = ((x * 7 + y * 11 + seed * 3) and 0xFF).toByte()
                out[base + 2] = ((x * 13 + y * 17 + seed * 7) and 0xFF).toByte()
                out[base + 3] = 0xFF.toByte()
            }
        }
        return out
    }

    @Test
    fun benchmarkTerrainPbrResampleCompositeAndArrayUpload() {
        val srcDim = 512
        val dstDim = 256
        val detailSrc = makeDeterministicRgba(srcDim, srcDim, seed = 11)
        val mrSlice = makeDeterministicRgba(dstDim, dstDim, seed = 29)
        val occSlice = makeDeterministicRgba(dstDim, dstDim, seed = 47)

        val blackhole = BenchmarkBlackhole()
        val initialState = blackhole.flush()

        fun runResampleAndComposite(): Long {
            val resampled = resampleRgba8Slice(
                srcRgba = detailSrc,
                srcWidth = srcDim,
                srcHeight = srcDim,
                dstDim = dstDim,
                flipVertical = true,
            )
            val composited = compositeMrOcclusionRgba(
                mrRgba = mrSlice,
                occRgba = occSlice,
                dim = dstDim,
            )
            return resampled.size.toLong() +
                composited.size.toLong() +
                (resampled[0].toLong() and 0xFFL) +
                (composited[composited.size - 1].toLong() and 0xFFL)
        }

        fun runResampleSrgbColor(): Long {
            val resampled = resampleRgba8Slice(
                srcRgba = detailSrc,
                srcWidth = srcDim,
                srcHeight = srcDim,
                dstDim = dstDim,
                flipVertical = true,
                usage = TextureUsage.SRGB_COLOR,
            )
            return resampled.size.toLong() +
                (resampled[0].toLong() and 0xFFL) +
                (resampled[resampled.size - 4].toLong() and 0xFFL)
        }

        fun runResampleTangentNormal(): Long {
            val resampled = resampleRgba8Slice(
                srcRgba = detailSrc,
                srcWidth = srcDim,
                srcHeight = srcDim,
                dstDim = dstDim,
                flipVertical = true,
                usage = TextureUsage.TANGENT_NORMAL,
            )
            return resampled.size.toLong() +
                (resampled[0].toLong() and 0xFFL) +
                (resampled[resampled.size - 2].toLong() and 0xFFL)
        }

        val astcProfile = selectTerrainPbrArrayFormatProfile(
            compressorAvailable = true,
            isSupported = { format ->
                format == Texture.InternalFormat.SRGB8_ALPHA8_ASTC_4x4 ||
                    format == Texture.InternalFormat.RGBA_ASTC_4x4 ||
                    format == Texture.InternalFormat.SRGB8_A8
            },
        )
        assertEquals(TexturePixelFormat.ASTC_4X4, astcProfile.srgbFormat)

        val stagingPool = NativeBufferPool(
            maxRetainedSlabBytes = 256 * 1024,
            maxTotalRetainedBytes = 2 * 1024 * 1024L,
        )
        val mipLevels = resolveTerrainPbrArrayMipLevels(dstDim)

        fun buildCompressedSlice(format: TexturePixelFormat): CompressedTerrainSlice {
            val buffers = ArrayList<PooledMipBuffer>(mipLevels)
            var size = dstDim
            for (level in 0 until mipLevels) {
                val byteSize = format.mipLevelBytes(size, size).toInt()
                val buf = stagingPool.acquire(byteSize)
                val _ = buf.position(0)
                val _ = buf.limit(byteSize)
                buf.put(0, (level and 0xFF).toByte())
                val _ = buffers.add(
                    PooledMipBuffer(
                        level = level,
                        width = size,
                        height = size,
                        sizeInBytes = byteSize,
                        buffer = buf,
                        pool = stagingPool,
                    ),
                )
                size = (size shr 1).coerceAtLeast(1)
            }
            return CompressedTerrainSlice(dim = dstDim, format = format, mipLevels = buffers)
        }

        var nextTexId = 1
        fun runProfileAndPooledUpload(): Long {
            var acc = 0L
            val profileAstc = selectTerrainPbrArrayFormatProfile(
                compressorAvailable = true,
                isSupported = { fmt ->
                    fmt == Texture.InternalFormat.SRGB8_ALPHA8_ASTC_4x4 ||
                        fmt == Texture.InternalFormat.RGBA_ASTC_4x4 ||
                        fmt == Texture.InternalFormat.SRGB8_A8
                },
            )
            val profileEtc2 = selectTerrainPbrArrayFormatProfile(
                compressorAvailable = true,
                isSupported = { fmt ->
                    fmt == Texture.InternalFormat.ETC2_EAC_SRGBA8 ||
                        fmt == Texture.InternalFormat.ETC2_EAC_RGBA8 ||
                        fmt == Texture.InternalFormat.SRGB8_A8
                },
            )
            acc += computeTerrainPbrArrayTextureBytes(dstDim, mipLevels, profileAstc.srgbFormat)
            acc += computeTerrainPbrArrayTextureBytes(dstDim, mipLevels, profileEtc2.mrFormat)

            val uploader = TerrainPbrArrayUploader(
                dim = dstDim,
                supportsRgba8Mipmaps = true,
                supportsSrgb8A8Mipmaps = true,
                stagingPool = stagingPool,
                formatProfile = profileAstc,
                createTexture = { _, _ -> FakeArrayTex(nextTexId++) },
                createCompressedTexture = { _, _, _, _, _ -> FakeArrayTex(nextTexId++) },
                bindTexture = { _, tex -> acc += tex.id.toLong() },
                uploadSlice = { tex, _, _, _, _, buf, executor, callback ->
                    tex.uploads++
                    acc += buf.remaining().toLong()
                    executor.execute(callback)
                },
                uploadCompressedSlice = { tex, _, _, _, _, buf, _, _, _, sizeInBytes, executor, callback ->
                    tex.uploads++
                    acc += sizeInBytes.toLong() + (buf.get(0).toLong() and 0xFFL)
                    executor.execute(callback)
                },
                generateMipmaps = { tex -> tex.mipGenCount++ },
                destroyTexture = { tex -> acc += tex.uploads.toLong() },
            )
            for (slot in 0 until 4) {
                val compressed = buildCompressedSlice(profileAstc.srgbFormat)
                uploader.uploadDetailPreparedSlice(slot, TerrainPreparedSlice.Compressed(compressed))
                compressed.releaseAll()
            }
            uploader.flushDirtyMipmaps()
            uploader.destroy()
            return acc
        }

        val sanityResample = runResampleAndComposite()
        val sanitySrgb = runResampleSrgbColor()
        val sanityNormal = runResampleTangentNormal()
        val sanityUpload = runProfileAndPooledUpload()
        assertNotEquals("Expected non-zero resample/composite checksum", 0L, sanityResample)
        assertNotEquals("Expected non-zero sRGB resample checksum", 0L, sanitySrgb)
        assertNotEquals("Expected non-zero tangent-normal resample checksum", 0L, sanityNormal)
        assertNotEquals("Expected non-zero terrain upload checksum", 0L, sanityUpload)

        repeat(20) {
            blackhole.consume(runResampleAndComposite())
            blackhole.consume(runResampleSrgbColor())
            blackhole.consume(runResampleTangentNormal())
            blackhole.consume(runProfileAndPooledUpload())
        }

        val samples = 40
        val resampleSamplesNs = LongArray(samples)
        val srgbResampleSamplesNs = LongArray(samples)
        val tangentNormalResampleSamplesNs = LongArray(samples)
        val uploadSamplesNs = LongArray(samples)
        val uploadBatchesPerSample = 4
        for (s in 0 until samples) {
            val t0 = System.nanoTime()
            val acc0 = runResampleAndComposite()
            resampleSamplesNs[s] = System.nanoTime() - t0
            blackhole.consume(acc0)

            val tSrgb = System.nanoTime()
            val accSrgb = runResampleSrgbColor()
            srgbResampleSamplesNs[s] = System.nanoTime() - tSrgb
            blackhole.consume(accSrgb)

            val tNormal = System.nanoTime()
            val accNormal = runResampleTangentNormal()
            tangentNormalResampleSamplesNs[s] = System.nanoTime() - tNormal
            blackhole.consume(accNormal)

            val t1 = System.nanoTime()
            var acc1 = 0L
            repeat(uploadBatchesPerSample) {
                acc1 = acc1 xor runProfileAndPooledUpload()
            }
            uploadSamplesNs[s] = System.nanoTime() - t1
            blackhole.consume(acc1)
        }

        val flushed = blackhole.flush()
        assertTrue("Expected blackhole consumption", blackhole.consumedCount >= (samples * 4).toLong())
        assertNotEquals("Blackhole accumulator should advance", initialState, flushed)

        BenchmarkReporter.recordNanos(
            suite = "TerrainPbrCompressionBenchmarkTest",
            metric = "resample_512_to_256_and_composite_mr_occ",
            samplesNanos = resampleSamplesNs,
            scaleDivisor = 1_000_000.0,
        )
        BenchmarkReporter.recordNanos(
            suite = "TerrainPbrCompressionBenchmarkTest",
            metric = "resample_512_to_256_srgb_color",
            samplesNanos = srgbResampleSamplesNs,
            scaleDivisor = 1_000_000.0,
        )
        BenchmarkReporter.recordNanos(
            suite = "TerrainPbrCompressionBenchmarkTest",
            metric = "resample_512_to_256_tangent_normal",
            samplesNanos = tangentNormalResampleSamplesNs,
            scaleDivisor = 1_000_000.0,
        )
        BenchmarkReporter.recordNanos(
            suite = "TerrainPbrCompressionBenchmarkTest",
            metric = "select_profile_and_upload_4_compressed_layers",
            samplesNanos = uploadSamplesNs,
            scaleDivisor = 1_000_000.0 * uploadBatchesPerSample,
        )
    }
}

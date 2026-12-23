package app.linkpoint.core

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.image.CompressedTextureCacheCodec
import app.linkpoint.core.image.PbrMaterialSynthesizer
import app.linkpoint.core.image.PbrSynthesisParams
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.inventory.AisClient
import app.linkpoint.core.inventory.AisHttpResponse
import app.linkpoint.core.inventory.AisTransport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * Pure-JVM benchmark for AISv3 embedded payload parsing ([AisClient.parseEmbeddedPayload]),
 * compressed mip-chain disk cache serialization ([CompressedTextureCacheCodec.encode] /
 * [CompressedTextureCacheCodec.decode]), and procedural PBR map synthesis
 * ([PbrMaterialSynthesizer.synthesize]).
 */
class InventoryAndTexturePipelineBenchmarkTest {

    private class OfflineStubAisTransport : AisTransport {
        override suspend fun execute(
            method: String,
            url: String,
            body: String?,
            headers: Map<String, String>,
        ): AisHttpResponse = error("Offline benchmark must not perform network I/O ($method $url)")
    }

    private fun buildDeterministicAisPayload(
        itemCount: Int,
        categoryCount: Int,
        linkCount: Int,
    ): String = buildString(32_768) {
        append("{\"category_id\":\"")
        append(UUID(0x1000L, 0x0001L))
        append("\",\"version\":42,\"_updated_category_versions\":{")
        for (i in 0 until categoryCount) {
            if (i > 0) append(',')
            append('"').append(UUID(0x2000L + i, 0x0002L)).append("\":").append(10 + i)
        }
        append("},\"_embedded\":{\"categories\":[")
        for (i in 0 until categoryCount) {
            if (i > 0) append(',')
            append("{\"category_id\":\"").append(UUID(0x2000L + i, 0x0002L))
                .append("\",\"name\":\"Folder ").append(i)
                .append("\",\"version\":").append(10 + i).append('}')
        }
        append("],\"items\":[")
        for (i in 0 until itemCount) {
            if (i > 0) append(',')
            append("{\"item_id\":\"").append(UUID(0x3000L + i, 0x0003L))
                .append("\",\"asset_id\":\"").append(UUID(0x4000L + i, 0x0004L))
                .append("\",\"name\":\"Mesh Asset Item ").append(i)
                .append("\",\"version\":").append(1 + (i % 7)).append('}')
        }
        append("],\"links\":[")
        for (i in 0 until linkCount) {
            if (i > 0) append(',')
            append("{\"item_id\":\"").append(UUID(0x5000L + i, 0x0005L))
                .append("\",\"target_id\":\"").append(UUID(0x3000L + (i % itemCount), 0x0003L))
                .append("\",\"linked_id\":\"").append(UUID(0x3000L + (i % itemCount), 0x0003L))
                .append("\"}")
        }
        append("]}}")
    }

    private fun buildMipChainTexture(
        width: Int,
        height: Int,
        format: TexturePixelFormat,
        usage: TextureUsage,
        hasAlpha: Boolean,
    ): TextureData {
        val levels = ArrayList<ByteArray>()
        var lw = width
        var lh = height
        var levelIdx = 0
        while (true) {
            val byteLen = format.mipLevelBytes(lw, lh).toInt()
            val bytes = ByteArray(byteLen) { idx ->
                ((idx * 31 + levelIdx * 17 + lw) and 0xFF).toByte()
            }
            levels += bytes
            if (lw == 1 && lh == 1) break
            lw = (lw / 2).coerceAtLeast(1)
            lh = (lh / 2).coerceAtLeast(1)
            levelIdx++
        }
        return TextureData(
            width = width,
            height = height,
            hasAlpha = hasAlpha,
            levels = levels,
            pixelFormat = format,
            usage = usage,
            isTopDown = true,
        )
    }

    private fun buildDeterministicDiffuseRgba(size: Int): ByteArray {
        val bytes = ByteArray(size * size * 4)
        var offset = 0
        for (y in 0 until size) {
            for (x in 0 until size) {
                val tile = if (((x shr 4) xor (y shr 4)) and 1 == 0) 200 else 64
                val wave = ((x * 5 + y * 3) and 0x3F)
                bytes[offset++] = ((tile + wave) and 0xFF).toByte()
                bytes[offset++] = (((tile ushr 1) + (x and 0x7F)) and 0xFF).toByte()
                bytes[offset++] = (((y * 2) xor wave) and 0xFF).toByte()
                bytes[offset++] = 0xFF.toByte()
            }
        }
        return bytes
    }

    @Test
    fun benchmarkAisEmbeddedPayloadParsing() {
        val client = AisClient(OfflineStubAisTransport(), "https://offline.local/ais")
        val payload = buildDeterministicAisPayload(itemCount = 120, categoryCount = 50, linkCount = 30)
        val parsesPerSample = 10

        val sanity = client.parseEmbeddedPayload(payload)
        assertEquals(120, sanity._embedded?.items?.size)
        assertEquals(50, sanity._embedded?.categories?.size)
        assertEquals(30, sanity._embedded?.links?.size)

        // Warmup JIT
        repeat(15) {
            repeat(parsesPerSample) {
                val parsed = client.parseEmbeddedPayload(payload)
                assertEquals(120, parsed._embedded?.items?.size)
            }
        }

        val sampleCount = 40
        val parseSamplesNs = LongArray(sampleCount)
        var checksum = 0L
        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()

        for (s in 0 until sampleCount) {
            val t0 = System.nanoTime()
            repeat(parsesPerSample) {
                val parsed = client.parseEmbeddedPayload(payload)
                val embedded = parsed._embedded
                val sampleSum = (embedded?.items?.size ?: 0) +
                    (embedded?.categories?.size ?: 0) +
                    (embedded?.links?.size ?: 0) +
                    (parsed.version ?: 0)
                checksum += sampleSum
                blackhole.consume(sampleSum)
            }
            parseSamplesNs[s] = System.nanoTime() - t0
        }

        val flushedBlackhole = blackhole.flush()
        assertTrue("Expected positive AIS parse checksum", checksum > 0L)
        assertTrue("Expected blackhole to consume AIS parse results", blackhole.consumedCount > 0L)
        assertTrue("Expected blackhole accumulator to diverge from initial seed", flushedBlackhole != initialBlackholeState)

        BenchmarkReporter.recordNanos(
            suite = SUITE,
            metric = "ais_parse_embedded_payload_200_entries",
            samplesNanos = parseSamplesNs,
            unit = "ms",
        )
    }

    @Test
    fun benchmarkCompressedTextureCacheCodecAndPbrSynthesis() {
        val astcTexture = buildMipChainTexture(
            width = 512,
            height = 512,
            format = TexturePixelFormat.ASTC_4X4,
            usage = TextureUsage.SRGB_COLOR,
            hasAlpha = true,
        )
        val normalTexture = buildMipChainTexture(
            width = 256,
            height = 256,
            format = TexturePixelFormat.RG8,
            usage = TextureUsage.TANGENT_NORMAL,
            hasAlpha = false,
        )
        val pbrSize = 256
        val diffuseRgba = buildDeterministicDiffuseRgba(pbrSize)
        val pbrParams = PbrSynthesisParams(
            seamBlendWidth = 0.25f,
            normalStrength = 2.5f,
            invertNormalY = false,
            roughnessBias = 0.55f,
            metallicFactor = 0.15f,
        )

        // Verify roundtrip and PBR synthesis sanity before timing.
        val encodedAstc = CompressedTextureCacheCodec.encode(astcTexture)
        assertNotNull(encodedAstc)
        val decodedAstc = CompressedTextureCacheCodec.decode(encodedAstc!!, targetMaxDimension = 512)
        assertNotNull(decodedAstc)
        assertEquals(astcTexture.levels.size, decodedAstc!!.levels.size)

        val sanityPbr = PbrMaterialSynthesizer.synthesize(pbrSize, diffuseRgba, pbrParams)
        assertEquals(pbrSize, sanityPbr.size)
        assertEquals(pbrSize.toLong() * pbrSize.toLong() * 4L * 3L, sanityPbr.totalPixelBytes)

        val codecRoundtripsPerSample = 4

        // Warmup JIT across both codec and PBR synthesis paths.
        repeat(24) {
            repeat(codecRoundtripsPerSample) {
                val e1 = CompressedTextureCacheCodec.encode(astcTexture)!!
                val d1 = CompressedTextureCacheCodec.decode(e1, targetMaxDimension = 512)!!
                val e2 = CompressedTextureCacheCodec.encode(normalTexture)!!
                val d2 = CompressedTextureCacheCodec.decode(e2, targetMaxDimension = 256)!!
                assertEquals(10, d1.levels.size)
                assertEquals(9, d2.levels.size)
            }
            val maps = PbrMaterialSynthesizer.synthesize(pbrSize, diffuseRgba, pbrParams)
            assertEquals(pbrSize, maps.size)
        }

        // Dedicated codec stabilization pass right before timing to settle allocation/GC behavior.
        repeat(16) {
            repeat(codecRoundtripsPerSample) {
                val e1 = CompressedTextureCacheCodec.encode(astcTexture)!!
                val d1 = CompressedTextureCacheCodec.decode(e1, targetMaxDimension = 512)!!
                val e2 = CompressedTextureCacheCodec.encode(normalTexture)!!
                val d2 = CompressedTextureCacheCodec.decode(e2, targetMaxDimension = 256)!!
                assertEquals(10, d1.levels.size)
                assertEquals(9, d2.levels.size)
            }
        }

        val sampleCount = 40
        val codecSamplesNs = LongArray(sampleCount)
        val pbrSamplesNs = LongArray(sampleCount)
        var codecChecksum = 0L
        var pbrChecksum = 0L
        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()

        for (s in 0 until sampleCount) {
            val t0 = System.nanoTime()
            repeat(codecRoundtripsPerSample) {
                val e1 = CompressedTextureCacheCodec.encode(astcTexture)!!
                val d1 = CompressedTextureCacheCodec.decode(e1, targetMaxDimension = 512)!!
                val e2 = CompressedTextureCacheCodec.encode(normalTexture)!!
                val d2 = CompressedTextureCacheCodec.decode(e2, targetMaxDimension = 256)!!
                val sum = e1.size + e2.size + d1.levels.size + d2.levels.size
                codecChecksum += sum
                blackhole.consume(sum)
            }
            codecSamplesNs[s] = System.nanoTime() - t0
        }

        for (s in 0 until sampleCount) {
            val t1 = System.nanoTime()
            val maps = PbrMaterialSynthesizer.synthesize(pbrSize, diffuseRgba, pbrParams)
            val sum = (maps.baseColorRgbaBottomUp[0].toInt() and 0xFF) +
                (maps.normalRgbaBottomUp[0].toInt() and 0xFF) +
                (maps.ormRgbaBottomUp[0].toInt() and 0xFF)
            pbrChecksum += sum
            blackhole.consume(sum)
            pbrSamplesNs[s] = System.nanoTime() - t1
        }

        val flushedBlackhole = blackhole.flush()
        assertTrue("Expected positive texture codec checksum", codecChecksum > 0L)
        assertTrue("Expected positive PBR synthesis checksum", pbrChecksum > 0L)
        assertTrue("Expected blackhole to consume texture pipeline results", blackhole.consumedCount > 0L)
        assertTrue("Expected blackhole accumulator to diverge from initial seed", flushedBlackhole != initialBlackholeState)

        BenchmarkReporter.recordNanos(
            suite = SUITE,
            metric = "compressed_texture_cache_codec_roundtrip_512px",
            samplesNanos = codecSamplesNs,
            unit = "ms",
        )
        BenchmarkReporter.recordNanos(
            suite = SUITE,
            metric = "pbr_material_synthesizer_256px",
            samplesNanos = pbrSamplesNs,
            unit = "ms",
        )
    }

    private companion object {
        const val SUITE = "InventoryAndTexturePipelineBenchmarkTest"
    }
}

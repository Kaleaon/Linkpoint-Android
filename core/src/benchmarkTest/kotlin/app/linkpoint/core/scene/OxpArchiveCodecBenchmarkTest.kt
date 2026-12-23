package app.linkpoint.core.scene

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.util.UUID

/**
 * Deterministic JVM microbenchmark for [OxpArchiveCodec] `.oxp` v2 ZIP/LLSD serialization and parsing.
 */
class OxpArchiveCodecBenchmarkTest {
    @Test
    fun benchmarkOxpArchiveWriteAndRead() {
        val archive = buildDeterministicArchive(primCount = 64, assetCount = 12)
        val encodedReference = OxpArchiveCodec.writeToBytes(archive)
        assertTrue("Encoded OXP archive should have ZIP header", OxpArchiveCodec.looksLikeZipArchive(encodedReference))
        val decodedReference = OxpArchiveCodec.read(ByteArrayInputStream(encodedReference))
        assertEquals(archive.linkset.size, decodedReference.linkset.size)
        assertEquals(archive.assets.size, decodedReference.assets.size)

        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()

        // Warmup JIT
        repeat(8) {
            val bytes = OxpArchiveCodec.writeToBytes(archive)
            blackhole.consume(bytes.size.toLong())
            val parsed = OxpArchiveCodec.read(ByteArrayInputStream(encodedReference))
            blackhole.consume(parsed.linkset.size.toLong() + parsed.assets.size.toLong())
        }

        val samples = 30
        val writeSamplesNs = LongArray(samples)
        val readSamplesNs = LongArray(samples)

        for (s in 0 until samples) {
            val t0 = System.nanoTime()
            val bytes = OxpArchiveCodec.writeToBytes(archive)
            writeSamplesNs[s] = System.nanoTime() - t0
            blackhole.consume(bytes.size.toLong() + bytes[0].toLong())

            val t1 = System.nanoTime()
            val parsed = OxpArchiveCodec.read(ByteArrayInputStream(encodedReference))
            readSamplesNs[s] = System.nanoTime() - t1
            blackhole.consume(parsed.linkset.size.toLong() + parsed.assets.size.toLong())
        }

        val flushed = blackhole.flush()
        assertTrue("Expected blackhole consumption", blackhole.consumedCount >= samples * 2L)
        assertNotEquals("Blackhole accumulator should advance", initialBlackholeState, flushed)

        BenchmarkReporter.recordNanos(
            suite = "OxpArchiveCodecBenchmarkTest",
            metric = "write_64_prims_12_assets_oxp",
            samplesNanos = writeSamplesNs,
        )
        BenchmarkReporter.recordNanos(
            suite = "OxpArchiveCodecBenchmarkTest",
            metric = "read_64_prims_12_assets_oxp",
            samplesNanos = readSamplesNs,
        )
    }

    private fun buildDeterministicArchive(primCount: Int, assetCount: Int): OxpArchive {
        val assetIds = List(assetCount) { idx ->
            UUID(0x1000_0000_0000_0000L + idx.toLong(), 0x2000_0000_0000_0000L + idx.toLong())
        }
        val assets = LinkedHashMap<UUID, OxpBundledAsset>(assetCount)
        for ((idx, id) in assetIds.withIndex()) {
            val assetType = when (idx % 3) {
                0 -> OxpArchiveCodec.ASSET_TYPE_TEXTURE
                1 -> OxpArchiveCodec.ASSET_TYPE_LSL_TEXT
                else -> OxpArchiveCodec.ASSET_TYPE_NOTECARD
            }
            val payload = ByteArray(1024 + (idx * 137)) { b -> ((b * 31 + idx * 17) and 0xFF).toByte() }
            assets[id] = OxpBundledAsset(
                assetId = id,
                assetType = assetType,
                name = "Asset_$idx",
                bytes = payload,
            )
        }
        val prims = List(primCount) { idx ->
            val assetId = assetIds[idx % assetIds.size]
            val itemId = UUID(0x3000_0000_0000_0000L + idx.toLong(), 0x4000_0000_0000_0000L + idx.toLong())
            OxpPrim(
                linkNumber = idx + 1,
                isRoot = idx == 0,
                name = "BenchPrim_$idx",
                description = "Deterministic prim $idx",
                position = Vec3(idx * 0.25f, (idx % 8) * 0.5f, (idx / 8) * 0.5f),
                scale = Vec3(0.5f + (idx % 4) * 0.25f, 0.5f, 1.0f),
                contents = if (idx % 4 == 0) {
                    listOf(
                        OxpInventoryItem(
                            itemId = itemId,
                            assetId = assetId,
                            name = "Script_$idx",
                            assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
                            invType = 10,
                        ),
                    )
                } else {
                    emptyList()
                },
            )
        }
        return OxpArchive(
            name = "BenchmarkLinkset",
            description = "Deterministic OXP benchmark archive",
            author = "Benchmark",
            gridName = "BenchmarkGrid",
            creationDateIso = "2026-01-01T00:00:00Z",
            linkset = prims,
            assets = assets,
        )
    }
}

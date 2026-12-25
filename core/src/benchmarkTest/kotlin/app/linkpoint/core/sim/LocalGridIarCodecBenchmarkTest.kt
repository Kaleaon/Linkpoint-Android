package app.linkpoint.core.sim

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.UUID

/**
 * Deterministic JVM microbenchmark for [LocalGridIarCodec] `.iar` gzip-tar serialization and
 * bounded inspection (`writeIar` and `inspectIar`), mirroring `OxpArchiveCodecBenchmarkTest`.
 */
class LocalGridIarCodecBenchmarkTest {
    @Test
    fun benchmarkLocalGridIarWriteAndInspect() {
        val fixture = buildDeterministicIarFixture(folderCount = 8, itemCount = 64, assetCount = 12)
        val refOut = ByteArrayOutputStream(32 * 1024)
        val refSize = LocalGridIarCodec.writeIar(
            folders = fixture.folders,
            items = fixture.items,
            assets = fixture.assets,
            creatorName = "Benchmark Resident",
            output = refOut,
        )
        val encodedReference = refOut.toByteArray()
        assertEquals(encodedReference.size.toLong(), refSize)
        assertTrue("Encoded IAR archive should be non-empty", encodedReference.size > 128)

        val inspectedReference = LocalGridIarCodec.inspectIar(ByteArrayInputStream(encodedReference))
        assertEquals(fixture.folders.size, inspectedReference.folders.size)
        assertEquals(fixture.items.size, inspectedReference.items.size)
        assertEquals(fixture.assets.size, inspectedReference.assets.size)

        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()

        // Warmup JIT
        repeat(8) {
            val out = ByteArrayOutputStream(encodedReference.size + 1024)
            val written = LocalGridIarCodec.writeIar(
                folders = fixture.folders,
                items = fixture.items,
                assets = fixture.assets,
                creatorName = "Benchmark Resident",
                output = out,
            )
            blackhole.consume(written)
            val parsed = LocalGridIarCodec.inspectIar(ByteArrayInputStream(encodedReference))
            blackhole.consume(
                parsed.folders.size.toLong() + parsed.items.size.toLong() + parsed.assets.size.toLong(),
            )
        }

        val samples = 35
        val writeSamplesNs = LongArray(samples)
        val inspectSamplesNs = LongArray(samples)

        for (s in 0 until samples) {
            val out = ByteArrayOutputStream(encodedReference.size + 1024)
            val t0 = System.nanoTime()
            val written = LocalGridIarCodec.writeIar(
                folders = fixture.folders,
                items = fixture.items,
                assets = fixture.assets,
                creatorName = "Benchmark Resident",
                output = out,
            )
            writeSamplesNs[s] = System.nanoTime() - t0
            blackhole.consume(written + out.size().toLong())

            val t1 = System.nanoTime()
            val parsed = LocalGridIarCodec.inspectIar(ByteArrayInputStream(encodedReference))
            inspectSamplesNs[s] = System.nanoTime() - t1
            blackhole.consume(
                parsed.folders.size.toLong() + parsed.items.size.toLong() + parsed.assets.size.toLong(),
            )
        }

        val flushed = blackhole.flush()
        assertTrue("Expected blackhole consumption", blackhole.consumedCount >= samples * 2L)
        assertNotEquals("Blackhole accumulator should advance", initialBlackholeState, flushed)

        BenchmarkReporter.recordNanos(
            suite = "LocalGridIarCodecBenchmarkTest",
            metric = "write_64_items_12_assets_iar",
            samplesNanos = writeSamplesNs,
        )
        BenchmarkReporter.recordNanos(
            suite = "LocalGridIarCodecBenchmarkTest",
            metric = "inspect_64_items_12_assets_iar",
            samplesNanos = inspectSamplesNs,
        )
    }

    private data class IarFixture(
        val folders: List<IarArchiveFolder>,
        val items: List<IarArchiveItem>,
        val assets: List<IarArchiveAsset>,
    )

    private fun buildDeterministicIarFixture(
        folderCount: Int,
        itemCount: Int,
        assetCount: Int,
    ): IarFixture {
        val folders = ArrayList<IarArchiveFolder>(folderCount)
        for (idx in 0 until folderCount) {
            val id = UUID(0x1000_0000_0000_0000L + idx.toLong(), 0x5000_0000_0000_0000L + idx.toLong())
            val parentId = if (idx < 2) null else folders[idx % 2].id
            folders += IarArchiveFolder(
                id = id,
                parentId = parentId,
                name = "Folder_$idx",
                path = "inventory/Folder_$idx",
                typeDefault = -1,
            )
        }

        val assets = ArrayList<IarArchiveAsset>(assetCount)
        for (idx in 0 until assetCount) {
            val assetId = UUID(0x2000_0000_0000_0000L + idx.toLong(), 0x6000_0000_0000_0000L + idx.toLong())
            val assetType = when (idx % 3) {
                0 -> 0
                1 -> 10
                else -> 7
            }
            val payload = ByteArray(1024 + (idx * 137)) { b -> ((b * 31 + idx * 17) and 0xFF).toByte() }
            assets += IarArchiveAsset(
                assetId = assetId,
                assetType = assetType,
                path = "assets/${assetId}_asset",
                data = payload,
            )
        }

        val creatorId = UUID(0x3000_0000_0000_0000L, 0x7000_0000_0000_0000L)
        val ownerId = UUID(0x3000_0000_0000_0001L, 0x7000_0000_0000_0001L)
        val items = ArrayList<IarArchiveItem>(itemCount)
        for (idx in 0 until itemCount) {
            val folder = folders[idx % folders.size]
            val asset = assets[idx % assets.size]
            items += IarArchiveItem(
                id = UUID(0x4000_0000_0000_0000L + idx.toLong(), 0x4800_0000_0000_0000L + idx.toLong()),
                parentFolderId = folder.id,
                name = "InventoryItem_$idx",
                description = "Deterministic IAR benchmark item $idx",
                assetType = asset.assetType,
                invType = asset.assetType,
                assetId = asset.assetId,
                creatorId = creatorId,
                ownerId = ownerId,
            )
        }

        return IarFixture(
            folders = folders,
            items = items,
            assets = assets,
        )
    }
}

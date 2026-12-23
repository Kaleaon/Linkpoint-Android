package app.linkpoint.core.sim

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

class LocalGridOarCodecTest {

    @Test
    fun exportAndImportOarUseAsciiOctalTarHeadersUnderNonEnglishLocales() {
        val prims = listOf(
            LocalScenePrim(1L, "Plaza Arch", 128.25f, 130.5f, 25.75f, 4.5f, 1.25f, 3.5f),
            LocalScenePrim(2L, "Beacon", 132.5f, 128.0f, 26.5f, 1.5f, 1.5f, 5.25f),
        )
        val locales = listOf(
            Locale.GERMANY,
            Locale.forLanguageTag("ar"),
            Locale.forLanguageTag("ar-EG"),
        )
        val previous = Locale.getDefault()
        try {
            for (locale in locales) {
                Locale.setDefault(locale)
                val out = ByteArrayOutputStream()
                val exported = LocalGridOarCodec.exportOar("Locale Sandbox", prims, out)
                assertEquals(prims.size, exported.primCount)
                assertTrue(exported.bytesWritten > 0L)

                val oarBytes = out.toByteArray()
                assertAsciiOctalTarHeaders(oarBytes, locale)

                val imported = LocalGridOarCodec.importOar(ByteArrayInputStream(oarBytes))
                assertEquals("Locale Sandbox", imported.regionName)
                assertEquals(prims.size, imported.prims.size)
                assertEquals("Plaza Arch", imported.prims[0].name)
                assertEquals(128.25f, imported.prims[0].x, 0.001f)
                assertEquals(130.5f, imported.prims[0].y, 0.001f)
                assertEquals(25.75f, imported.prims[0].z, 0.001f)
                assertEquals(4.5f, imported.prims[0].sx, 0.001f)
                assertEquals(1.25f, imported.prims[0].sy, 0.001f)
                assertEquals(3.5f, imported.prims[0].sz, 0.001f)
                assertEquals("Beacon", imported.prims[1].name)
                assertEquals(5.25f, imported.prims[1].sz, 0.001f)
            }
        } finally {
            Locale.setDefault(previous)
        }
    }

    private fun assertAsciiOctalTarHeaders(oarBytes: ByteArray, locale: Locale) {
        val tarBytes = GZIPInputStream(ByteArrayInputStream(oarBytes)).use { it.readBytes() }
        var offset = 0
        var headerCount = 0
        while (offset + 512 <= tarBytes.size) {
            val header = tarBytes.copyOfRange(offset, offset + 512)
            offset += 512
            if (header.all { it.toInt() == 0 }) break
            headerCount++

            val sizeField = header.copyOfRange(124, 136)
            assertEquals("size field must be NUL-terminated for ${locale.toLanguageTag()}", 0, sizeField[11].toInt())
            val sizeOctal = String(sizeField, 0, 11, Charsets.US_ASCII)
            assertTrue(
                "size field must be 11 ASCII octal digits for ${locale.toLanguageTag()}, got '$sizeOctal'",
                sizeOctal.all { it in '0'..'7' },
            )

            val mtimeField = header.copyOfRange(136, 148)
            assertEquals("mtime field must be NUL-terminated for ${locale.toLanguageTag()}", 0, mtimeField[11].toInt())
            val mtimeOctal = String(mtimeField, 0, 11, Charsets.US_ASCII)
            assertTrue(
                "mtime field must be 11 ASCII octal digits for ${locale.toLanguageTag()}, got '$mtimeOctal'",
                mtimeOctal.all { it in '0'..'7' },
            )

            val checksumField = header.copyOfRange(148, 156)
            assertEquals("checksum field byte 6 must be NUL for ${locale.toLanguageTag()}", 0, checksumField[6].toInt())
            assertEquals("checksum field byte 7 must be space for ${locale.toLanguageTag()}", ' '.code, checksumField[7].toInt())
            val checksumOctal = String(checksumField, 0, 6, Charsets.US_ASCII)
            assertTrue(
                "checksum field must be 6 ASCII octal digits for ${locale.toLanguageTag()}, got '$checksumOctal'",
                checksumOctal.all { it in '0'..'7' },
            )

            val headerForSum = header.copyOf()
            for (i in 148 until 156) headerForSum[i] = ' '.code.toByte()
            val expectedChecksum = headerForSum.sumOf { it.toInt() and 0xFF }
            assertEquals(
                "TAR header checksum mismatch for ${locale.toLanguageTag()}",
                expectedChecksum,
                checksumOctal.toInt(8),
            )

            val dataSize = sizeOctal.toInt(8)
            val paddedSize = ((dataSize + 511) / 512) * 512
            offset += paddedSize
        }
        assertTrue("Expected at least 4 TAR entries (archive, settings, 2 prims)", headerCount >= 4)
    }

    @Test
    fun importOarSkipsAssetsAndUnrecognizedEntriesDirectlyOnStreamWithoutEntryByteLimitFailure() {
        val settingsXml = "<RegionSettings><RegionName>Trimmed Region</RegionName></RegionSettings>"
            .toByteArray(Charsets.UTF_8)
        val primXml = """
            <SceneObjectGroup><RootPart><SceneObjectPart>
                <Name>Bench</Name>
                <GroupPosition><X>128</X><Y>128</Y><Z>25</Z></GroupPosition>
                <Scale><X>2</X><Y>1</Y><Z>1</Z></Scale>
            </SceneObjectPart></RootPart></SceneObjectGroup>
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val oarBytes = buildGzipTar { tar ->
            // Both entries are far larger than the 4 KiB maxEntryBytes limit; they must be skipped
            // directly on the stream without allocating entry byte arrays or failing maxEntryBytes.
            writeTarEntry(tar, "assets/huge_texture.jp2", ByteArray(256 * 1024))
            writeTarEntry(tar, "terrains/heightmap.r32", ByteArray(128 * 1024))
            writeTarEntry(tar, "settings/region.xml", settingsXml)
            writeTarEntry(tar, "objects/bench.xml", primXml)
        }

        val strictLimits = OarReadLimits(
            maxEntries = 10,
            maxEntryBytes = 4L * 1024L,
            maxTotalDecompressedBytes = 1024L * 1024L,
            maxPrims = 10,
        )
        val imported = LocalGridOarCodec.importOar(ByteArrayInputStream(oarBytes), strictLimits)

        assertEquals("Trimmed Region", imported.regionName)
        assertEquals(1, imported.assetEntryCount)
        assertEquals(1, imported.prims.size)
        assertEquals("Bench", imported.prims.single().name)
    }

    @Test
    fun importOarEnforcesCustomOarReadLimitsForEntriesEntryBytesTotalBytesAndPrims() {
        val primXml = "<SceneObjectGroup><RootPart><SceneObjectPart><Name>Box</Name></SceneObjectPart></RootPart></SceneObjectGroup>"
            .toByteArray(Charsets.UTF_8)

        // 1. maxEntries
        val tooManyEntriesOar = buildGzipTar { tar ->
            writeTarEntry(tar, "assets/a.bin", ByteArray(0))
            writeTarEntry(tar, "assets/b.bin", ByteArray(0))
            writeTarEntry(tar, "assets/c.bin", ByteArray(0))
        }
        val entriesEx = assertThrows(OarLimitExceededException::class.java) {
            val _ = LocalGridOarCodec.importOar(
                ByteArrayInputStream(tooManyEntriesOar),
                OarReadLimits(maxEntries = 2, maxEntryBytes = 4096L, maxTotalDecompressedBytes = 64 * 1024L, maxPrims = 10),
            )
        }
        assertEquals(OarLimitType.MAX_ENTRIES, entriesEx.limitType)
        assertEquals(2L, entriesEx.limitValue)

        // 2. maxEntryBytes (on a parsed XML entry)
        val largeXml = ("<SceneObjectGroup><RootPart><SceneObjectPart><Name>Big</Name>" + "x".repeat(4096) + "</SceneObjectPart></RootPart></SceneObjectGroup>")
            .toByteArray(Charsets.UTF_8)
        val largeEntryOar = buildGzipTar { tar ->
            writeTarEntry(tar, "objects/big.xml", largeXml)
        }
        val entryBytesEx = assertThrows(OarLimitExceededException::class.java) {
            val _ = LocalGridOarCodec.importOar(
                ByteArrayInputStream(largeEntryOar),
                OarReadLimits(maxEntries = 10, maxEntryBytes = 1024L, maxTotalDecompressedBytes = 64 * 1024L, maxPrims = 10),
            )
        }
        assertEquals(OarLimitType.MAX_ENTRY_BYTES, entryBytesEx.limitType)
        assertEquals(1024L, entryBytesEx.limitValue)

        // 3. maxTotalDecompressedBytes
        val largeTotalOar = buildGzipTar { tar ->
            writeTarEntry(tar, "assets/payload.bin", ByteArray(16 * 1024))
        }
        val totalBytesEx = assertThrows(OarLimitExceededException::class.java) {
            val _ = LocalGridOarCodec.importOar(
                ByteArrayInputStream(largeTotalOar),
                OarReadLimits(maxEntries = 10, maxEntryBytes = 32 * 1024L, maxTotalDecompressedBytes = 8 * 1024L, maxPrims = 10),
            )
        }
        assertEquals(OarLimitType.MAX_TOTAL_DECOMPRESSED_BYTES, totalBytesEx.limitType)
        assertEquals(8 * 1024L, totalBytesEx.limitValue)

        // 4. maxPrims
        val tooManyPrimsOar = buildGzipTar { tar ->
            repeat(3) { idx ->
                writeTarEntry(tar, "objects/prim_$idx.xml", primXml)
            }
        }
        val primsEx = assertThrows(OarLimitExceededException::class.java) {
            val _ = LocalGridOarCodec.importOar(
                ByteArrayInputStream(tooManyPrimsOar),
                OarReadLimits(maxEntries = 10, maxEntryBytes = 4096L, maxTotalDecompressedBytes = 64 * 1024L, maxPrims = 2),
            )
        }
        assertEquals(OarLimitType.MAX_PRIMS, primsEx.limitType)
        assertEquals(2L, primsEx.limitValue)
    }

    private fun buildGzipTar(writer: (ByteArrayOutputStream) -> Unit): ByteArray {
        val tar = ByteArrayOutputStream()
        writer(tar)
        tar.write(ByteArray(1024))
        val gzipped = ByteArrayOutputStream()
        GZIPOutputStream(gzipped).use { it.write(tar.toByteArray()) }
        return gzipped.toByteArray()
    }

    private fun writeTarEntry(tar: ByteArrayOutputStream, name: String, data: ByteArray) {
        val header = ByteArray(512)
        fun put(off: Int, s: String) = s.toByteArray(Charsets.UTF_8).copyInto(header, off)
        put(0, name.take(99))
        put(100, "0000644\u0000")
        put(108, "0000000\u0000")
        put(116, "0000000\u0000")
        put(124, String.format(Locale.ROOT, "%011o\u0000", data.size))
        put(136, String.format(Locale.ROOT, "%011o\u0000", 0L))
        put(156, "0")
        put(257, "ustar\u000000")
        for (i in 148 until 156) header[i] = ' '.code.toByte()
        put(148, String.format(Locale.ROOT, "%06o\u0000 ", header.sumOf { it.toInt() and 0xFF }))
        tar.write(header)
        tar.write(data)
        val pad = (512 - (data.size % 512)) % 512
        if (pad > 0) tar.write(ByteArray(pad))
    }
}

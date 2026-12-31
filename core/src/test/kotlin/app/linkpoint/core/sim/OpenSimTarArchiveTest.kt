package app.linkpoint.core.sim

import app.linkpoint.core.util.XmlSupport
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.util.UUID
import java.util.zip.GZIPOutputStream

class OpenSimTarArchiveTest {

    private class TestLimitException(val kind: String, val limit: Long, message: String) : IllegalArgumentException(message)

    private class TestPathException(val path: String, message: String) : IllegalArgumentException(message)

    @Test
    fun `TarWriter writes regular files directories padding and ustar long path prefixes`() {
        val longPrefix = "inventory/" + "folder_".repeat(12) + "leaf"
        val longName = "$longPrefix/item_payload.xml"
        val payload = "hello tar".toByteArray(Charsets.UTF_8)

        val buffer = ByteArrayOutputStream()
        val writer = OpenSimTarArchive.TarWriter(buffer)
        writer.addDirectory("inventory/Wardrobe/")
        writer.add("empty.txt", ByteArray(0))
        writer.add("archive.xml", payload)
        writer.add(longName, payload)
        writer.finish()
        val tarBytes = buffer.toByteArray()

        // Verify raw header modes and typeFlags directly
        // Entry 0: directory header at offset 0 (no payload blocks)
        assertEquals("0000755", OpenSimTarArchive.extractString(tarBytes, 100, 8))
        assertEquals('5', tarBytes[156].toInt().toChar())
        // Entry 1: empty file header at offset 512 (no payload blocks)
        assertEquals("0000644", OpenSimTarArchive.extractString(tarBytes, 512 + 100, 8))
        assertEquals('0', tarBytes[512 + 156].toInt().toChar())
        // Entry 2: non-empty file header at offset 1024 (followed by 512-byte padded payload block)
        assertEquals("0000644", OpenSimTarArchive.extractString(tarBytes, 1024 + 100, 8))
        assertEquals('0', tarBytes[1024 + 156].toInt().toChar())
        // Entry 3: long-path file header at offset 2048
        assertEquals("item_payload.xml", OpenSimTarArchive.extractString(tarBytes, 2048, 100))
        assertEquals(longPrefix, OpenSimTarArchive.extractString(tarBytes, 2048 + 345, 155))

        val seen = ArrayList<Triple<String, Boolean, ByteArray>>()
        readEntries(gzip(tarBytes), strictEof = true) { entry ->
            val bytes = if (entry.isDirectory) {
                entry.skip()
                ByteArray(0)
            } else {
                entry.readBytes()
            }
            seen += Triple(entry.name, entry.isDirectory, bytes)
        }

        assertEquals(4, seen.size)
        assertEquals("inventory/Wardrobe/", seen[0].first)
        assertTrue(seen[0].second)
        assertEquals("empty.txt", seen[1].first)
        assertFalse(seen[1].second)
        assertEquals(0, seen[1].third.size)
        assertEquals("archive.xml", seen[2].first)
        assertArrayEquals(payload, seen[2].third)
        assertEquals(longName, seen[3].first)
        assertArrayEquals(payload, seen[3].third)
    }

    @Test
    fun `forEachGzipEntry strictEof true throws EOFException on truncated header payload and skip`() {
        val payload = "0123456789abcdef".toByteArray(Charsets.UTF_8)
        val buffer = ByteArrayOutputStream()
        val writer = OpenSimTarArchive.TarWriter(buffer)
        writer.add("dir/file.txt", payload)
        writer.finish()
        val fullTar = buffer.toByteArray()

        // Truncated header (17 bytes)
        assertThrows(EOFException::class.java) {
            readEntries(gzip(fullTar.copyOf(17)), strictEof = true) { it.skip() }
        }

        // Truncated payload (header + partial payload)
        assertThrows(EOFException::class.java) {
            readEntries(gzip(fullTar.copyOf(512 + payload.size - 1)), strictEof = true) { entry ->
                val _ = entry.readBytes()
            }
        }

        // Truncated padding after reading payload
        assertThrows(EOFException::class.java) {
            readEntries(gzip(fullTar.copyOf(512 + payload.size)), strictEof = true) { entry ->
                val _ = entry.readBytes()
            }
        }

        // Truncated skip
        assertThrows(EOFException::class.java) {
            readEntries(gzip(fullTar.copyOf(512 + payload.size - 1)), strictEof = true) { entry ->
                entry.skip()
            }
        }
    }

    @Test
    fun `strict reader requires complete end marker validates gzip footer and bounds record padding`() {
        val buffer = ByteArrayOutputStream()
        val writer = OpenSimTarArchive.TarWriter(buffer)
        writer.add("file.txt", "payload".toByteArray())
        writer.finish()
        val complete = buffer.toByteArray()
        val entries = complete.copyOf(complete.size - 1024)
        for (padding in listOf(512, 1024, 4096)) {
            val names = ArrayList<String>()
            readEntries(gzip(entries + ByteArray(padding)), maxTotalDecompressedBytes = Long.MAX_VALUE, strictEof = true) { entry ->
                names += entry.name
                entry.skip()
            }
            assertEquals(listOf("file.txt"), names)
        }
        for (padding in listOf(0, 511)) {
            assertThrows(EOFException::class.java) {
                readEntries(gzip(entries + ByteArray(padding)), strictEof = true) { it.skip() }
            }
        }
        val gz = gzip(complete)
        val badCrc = gz.copyOf().apply { this[size - 8] = (this[size - 8].toInt() xor 1).toByte() }
        for (malformed in listOf(badCrc, gz.copyOf(gz.size - 4), gzip(complete + byteArrayOf(1)))) {
            assertThrows(IOException::class.java) {
                readEntries(malformed, strictEof = true) { it.skip() }
            }
        }
        val limit = assertThrows(TestLimitException::class.java) {
            readEntries(gz, maxTotalDecompressedBytes = (entries.size + 512).toLong(), strictEof = true) { it.skip() }
        }
        assertEquals("MAX_BYTES", limit.kind)
    }

    @Test
    fun `forEachGzipEntry strictEof false silently breaks on truncated header and truncated skip`() {
        val payload = "0123456789abcdef".toByteArray(Charsets.UTF_8)
        val buffer = ByteArrayOutputStream()
        val writer = OpenSimTarArchive.TarWriter(buffer)
        writer.add("first.txt", payload)
        writer.add("second.txt", payload)
        writer.finish()
        val fullTar = buffer.toByteArray()

        // Truncated second header (after first entry header + 512 payload block + 17 bytes of second header)
        val seenHeaderTrunc = ArrayList<String>()
        readEntries(gzip(fullTar.copyOf(1024 + 17)), strictEof = false) { entry ->
            seenHeaderTrunc += entry.name
            entry.skip()
        }
        assertEquals(listOf("first.txt"), seenHeaderTrunc)

        // Truncated skip on first entry (header + partial payload)
        val seenSkipTrunc = ArrayList<String>()
        readEntries(gzip(fullTar.copyOf(512 + 4)), strictEof = false) { entry ->
            seenSkipTrunc += entry.name
            entry.skip()
        }
        assertEquals(listOf("first.txt"), seenSkipTrunc)
    }

    @Test
    fun `forEachGzipEntry invokes custom limit and malformed path factories`() {
        val buffer = ByteArrayOutputStream()
        val writer = OpenSimTarArchive.TarWriter(buffer)
        writer.add("a.txt", ByteArray(64))
        writer.add("b.txt", ByteArray(64))
        writer.add("c.txt", ByteArray(64))
        writer.finish()
        val archive = gzip(buffer.toByteArray())

        val entriesEx = assertThrows(TestLimitException::class.java) {
            readEntries(archive, maxEntries = 2, strictEof = true) { it.skip() }
        }
        assertEquals("MAX_ENTRIES", entriesEx.kind)
        assertEquals(2L, entriesEx.limit)

        val bytesEx = assertThrows(TestLimitException::class.java) {
            readEntries(archive, maxTotalDecompressedBytes = 1024L, strictEof = true) { it.skip() }
        }
        assertEquals("MAX_BYTES", bytesEx.kind)
        assertEquals(1024L, bytesEx.limit)

        for (badPath in listOf("../escape", "/abs/path", "a\\b", "C:/win", "bad\u0000name", "   ")) {
            val ex = assertThrows(TestPathException::class.java) {
                val _ = OpenSimTarArchive.validateAndNormalizeEntryPath(
                    rawPath = badPath,
                    archiveLabel = "TEST",
                    onMalformedPath = ::TestPathException,
                )
            }
            assertEquals(badPath, ex.path)
        }
        assertEquals(
            "folder/file.xml",
            OpenSimTarArchive.validateAndNormalizeEntryPath("./folder/file.xml", "TEST", ::TestPathException),
        )
    }

    @Test
    fun `XmlSupport decodeXmlBytes handles UTF-8 UTF-8 BOM UTF-16LE BOM and UTF-16BE BOM`() {
        val sample = "<RegionName>Café</RegionName>"
        assertEquals(sample, XmlSupport.decodeXmlBytes(sample.toByteArray(Charsets.UTF_8)))
        assertEquals(
            sample,
            XmlSupport.decodeXmlBytes(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + sample.toByteArray(Charsets.UTF_8)),
        )
        assertEquals(
            sample,
            XmlSupport.decodeXmlBytes(byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + sample.toByteArray(Charsets.UTF_16LE)),
        )
        assertEquals(
            sample,
            XmlSupport.decodeXmlBytes(byteArrayOf(0xFE.toByte(), 0xFF.toByte()) + sample.toByteArray(Charsets.UTF_16BE)),
        )
    }

    @Test
    fun `parseUuidOrNull and parseTarSize handle valid and invalid inputs`() {
        val id = UUID.fromString("11111111-2222-4333-8444-555555555555")
        assertEquals(id, OpenSimTarArchive.parseUuidOrNull("  $id  "))
        assertNull(OpenSimTarArchive.parseUuidOrNull("not-a-uuid"))

        assertEquals(0L, OpenSimTarArchive.parseTarSize("", "empty"))
        assertEquals(512L, OpenSimTarArchive.parseTarSize("00000001000", "block"))
        assertThrows(IllegalArgumentException::class.java) {
            val _ = OpenSimTarArchive.parseTarSize("-1", "neg")
        }
        assertThrows(IllegalArgumentException::class.java) {
            val _ = OpenSimTarArchive.parseTarSize("89", "non-octal")
        }
    }

    @Test
    fun `LocalGridIarCodec preserves apostrophes on writeIar and inspectIar round-trip`() {
        val folderId = UUID.randomUUID()
        val itemId = UUID.randomUUID()
        val out = ByteArrayOutputStream()
        val _ = LocalGridIarCodec.writeIar(
            folders = listOf(IarArchiveFolder(id = folderId, parentId = null, name = "Ada's Gear", path = "inventory/Ada's Gear")),
            items = listOf(
                IarArchiveItem(
                    id = itemId,
                    parentFolderId = folderId,
                    name = "Captain's Coat",
                    description = "Ada's \"best\" & <finest> coat",
                    assetType = 5,
                ),
            ),
            creatorName = "Ada O'Connor",
            output = out,
        )

        val parsed = LocalGridIarCodec.inspectIar(ByteArrayInputStream(out.toByteArray()))
        assertEquals("Ada O'Connor", parsed.creatorName)
        assertEquals("Captain's Coat", parsed.items.single().name)
        assertEquals("Ada's \"best\" & <finest> coat", parsed.items.single().description)
    }

    @Test
    fun `TarWriter measures UTF-8 bytes excludes trailing slashes from splits and emits GNU LongLink when needed`() {
        // Directory path of 108 ASCII bytes with trailing slash must split before leaf dir, never leaving ustar name empty.
        val dirPrefix = "inventory/" + "segment_".repeat(11)
        val dirPath = "$dirPrefix/leaf_dir/"
        assertTrue(dirPath.toByteArray(Charsets.UTF_8).size in 100..155)
        // Multi-byte UTF-8 file path whose char count is <= 99 but UTF-8 byte length is > 99
        val utf8Path = "inventory/" + "é".repeat(50) + "/item.xml"
        assertTrue(utf8Path.length <= 99)
        assertTrue(utf8Path.toByteArray(Charsets.UTF_8).size > 99)
        // Over-260-byte path with multi-byte UTF-8 characters requiring GNU LongLink
        val veryLongPath = "inventory/" + "café_".repeat(45) + "deep_item.xml"
        assertTrue(veryLongPath.toByteArray(Charsets.UTF_8).size > 260)

        val buffer = ByteArrayOutputStream()
        val writer = OpenSimTarArchive.TarWriter(buffer)
        writer.addDirectory(dirPath)
        writer.add(utf8Path, "utf8".toByteArray(Charsets.UTF_8))
        writer.add(veryLongPath, "deep".toByteArray(Charsets.UTF_8))
        writer.finish()
        val tarBytes = buffer.toByteArray()

        // Entry 0: split directory must have non-empty ustar name ending in '/'
        assertEquals("leaf_dir/", OpenSimTarArchive.extractString(tarBytes, 0, 100))
        assertEquals(dirPrefix, OpenSimTarArchive.extractString(tarBytes, 345, 155))

        val seen = ArrayList<Pair<String, String>>()
        readEntries(gzip(tarBytes), strictEof = true) { entry ->
            val text = if (entry.isDirectory) {
                entry.skip()
                ""
            } else {
                String(entry.readBytes(), Charsets.UTF_8)
            }
            seen += entry.name to text
        }
        assertEquals(
            listOf(
                dirPath to "",
                utf8Path to "utf8",
                veryLongPath to "deep",
            ),
            seen,
        )
    }

    private fun gzip(tarBytes: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(tarBytes) }
        return out.toByteArray()
    }

    private fun readEntries(
        gzipBytes: ByteArray,
        maxEntries: Int = 100,
        maxTotalDecompressedBytes: Long = 1024L * 1024L,
        strictEof: Boolean,
        onEntry: (OpenSimTarArchive.TarEntry) -> Unit,
    ) {
        OpenSimTarArchive.forEachGzipEntry(
            input = ByteArrayInputStream(gzipBytes),
            maxEntries = maxEntries,
            maxTotalDecompressedBytes = maxTotalDecompressedBytes,
            strictEof = strictEof,
            archiveLabel = "TEST",
            onMaxEntriesExceeded = { limit -> TestLimitException("MAX_ENTRIES", limit.toLong(), "too many entries") },
            onMaxDecompressedBytesExceeded = { limit -> TestLimitException("MAX_BYTES", limit, "too many bytes") },
            onMalformedPath = ::TestPathException,
            onEntry = onEntry,
        )
    }
}

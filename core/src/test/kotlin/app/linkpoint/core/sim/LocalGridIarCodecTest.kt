package app.linkpoint.core.sim

import app.linkpoint.core.model.InventoryPermissions
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.OutputStream
import java.util.Locale
import java.util.Random
import java.util.UUID
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

class LocalGridIarCodecTest {
    @Test
    fun `writeIar streams regular assets with exact byte count and leaves caller open`() {
        val folderId = UUID.randomUUID()
        val assetId = UUID.randomUUID()
        val data = ByteArray(1024 * 1024).also { Random(401L).nextBytes(it) }
        val output = object : OutputStream() {
            val payload = ByteArrayOutputStream()
            var maxWrite = 0
            var flushCount = 0
            var closed = false
            override fun write(value: Int) {
                maxWrite = maxOf(maxWrite, 1)
                payload.write(value)
            }
            override fun write(bytes: ByteArray, offset: Int, length: Int) {
                maxWrite = maxOf(maxWrite, length)
                payload.write(bytes, offset, length)
            }
            override fun flush() {
                flushCount++
            }
            override fun close() {
                closed = true
            }
        }
        val written = LocalGridIarCodec.writeIar(
            folders = listOf(IarArchiveFolder(id = folderId, parentId = null, name = "Streaming", path = "inventory/Streaming")),
            items = listOf(IarArchiveItem(id = UUID.randomUUID(), parentFolderId = folderId, name = "Asset", assetType = 0, assetId = assetId)),
            assets = listOf(IarArchiveAsset(assetId = assetId, assetType = 0, path = "assets/${assetId}_texture.jp2", data = data)),
            output = output,
        )
        val bytes = output.payload.toByteArray()
        assertTrue("IAR must not write the full archive in one call: ${output.maxWrite}", output.maxWrite <= 8192)
        assertEquals(bytes.size.toLong(), written)
        assertEquals(1, output.flushCount)
        assertFalse(output.closed)
        val parsed = LocalGridIarCodec.inspectIar(ByteArrayInputStream(bytes))
        assertEquals(folderId, parsed.folders.single().id)
        assertEquals(assetId, parsed.items.single().assetId)
        assertArrayEquals(data, parsed.assets[assetId]?.data)
        val tar = GZIPInputStream(ByteArrayInputStream(bytes)).use { it.readBytes() }
        assertTrue(tar.takeLast(1024).all { it.toInt() == 0 })
    }

    @Test
    fun `writeIar propagates caller flush failure after completing archive without closing caller`() {
        val failure = IOException("synthetic IAR flush failure")
        val output = object : ByteArrayOutputStream() {
            var flushCount = 0
            var closed = false
            override fun flush() {
                flushCount++
                throw failure
            }
            override fun close() {
                closed = true
            }
        }
        val thrown = assertThrows(IOException::class.java) {
            val _ = LocalGridIarCodec.writeIar(folders = emptyList(), items = emptyList(), creatorName = "Caller", output = output)
        }
        assertSame(failure, thrown)
        assertEquals(1, output.flushCount)
        assertFalse(output.closed)
        assertEquals("Caller", LocalGridIarCodec.inspectIar(ByteArrayInputStream(output.toByteArray())).creatorName)
    }

    @Test
    fun `writeIar and inspectIar round-trip folders items permissions and assets`() {
        val rootFolderId = UUID.randomUUID()
        val outfitFolderId = UUID.randomUUID()
        val textureAssetId = UUID.randomUUID()
        val notecardAssetId = UUID.randomUUID()

        val folders = listOf(
            IarArchiveFolder(id = rootFolderId, parentId = null, name = "Creator Kit", path = "inventory/Creator Kit"),
            IarArchiveFolder(id = outfitFolderId, parentId = rootFolderId, name = "Outfits", path = "inventory/Creator Kit/Outfits"),
        )
        val items = listOf(
            IarArchiveItem(
                id = UUID.randomUUID(),
                parentFolderId = outfitFolderId,
                name = "Cyber Jacket",
                description = "Full perm jacket",
                assetType = 5,
                invType = 18,
                assetId = textureAssetId,
                ownerMask = InventoryPermissions.PERM_CMT or InventoryPermissions.PERM_EXPORT,
                baseMask = InventoryPermissions.PERM_CMT or InventoryPermissions.PERM_EXPORT,
            ),
            IarArchiveItem(
                id = UUID.randomUUID(),
                parentFolderId = rootFolderId,
                name = "README",
                description = "Kit instructions",
                assetType = 7,
                invType = 7,
                assetId = notecardAssetId,
            ),
        )
        val assets = listOf(
            IarArchiveAsset(
                assetId = textureAssetId,
                assetType = 0,
                path = "assets/${textureAssetId}_texture.jp2",
                data = byteArrayOf(0x00, 0x00, 0x00, 0x0C, 0x6A, 0x50),
            ),
            IarArchiveAsset(
                assetId = notecardAssetId,
                assetType = 7,
                path = "assets/${notecardAssetId}_notecard.txt",
                data = "Hello from IAR".toByteArray(Charsets.UTF_8),
            ),
        )

        val out = ByteArrayOutputStream()
        val written = LocalGridIarCodec.writeIar(
            folders = folders,
            items = items,
            assets = assets,
            creatorName = "Ada Creator",
            output = out,
        )
        assertTrue(written > 0L)

        val parsed = LocalGridIarCodec.inspectIar(ByteArrayInputStream(out.toByteArray()))
        assertEquals(0, parsed.majorVersion)
        assertEquals(3, parsed.minorVersion)
        assertEquals("Ada Creator", parsed.creatorName)
        assertEquals(2, parsed.folders.size)
        assertEquals(2, parsed.items.size)
        assertEquals(2, parsed.assetEntryCount)
        assertArrayEquals(
            "Hello from IAR".toByteArray(Charsets.UTF_8),
            parsed.assets[notecardAssetId]?.data,
        )

        val jacket = parsed.items.first { it.name == "Cyber Jacket" }
        assertEquals(outfitFolderId, jacket.parentFolderId)
        assertEquals(textureAssetId, jacket.assetId)
        assertTrue((jacket.ownerMask and InventoryPermissions.PERM_EXPORT) != 0L)
    }

    @Test
    fun `inspectIar enforces maxEntries maxEntryBytes maxTotalDecompressedBytes maxFolders and maxItems`() {
        val folderA = UUID.randomUUID()
        val folderB = UUID.randomUUID()
        val assetId = UUID.randomUUID()
        val out = ByteArrayOutputStream()
        val _ = LocalGridIarCodec.writeIar(
            folders = listOf(
                IarArchiveFolder(id = folderA, parentId = null, name = "Alpha", path = "inventory/Alpha"),
                IarArchiveFolder(id = folderB, parentId = null, name = "Beta", path = "inventory/Beta"),
            ),
            items = listOf(
                IarArchiveItem(id = UUID.randomUUID(), parentFolderId = folderA, name = "Item 1", assetType = 7, assetId = assetId),
                IarArchiveItem(id = UUID.randomUUID(), parentFolderId = folderB, name = "Item 2", assetType = 7, assetId = assetId),
            ),
            assets = listOf(
                IarArchiveAsset(assetId = assetId, assetType = 7, path = "assets/${assetId}_notecard.txt", data = ByteArray(2048) { 0x41 }),
            ),
            output = out,
        )
        val iarBytes = out.toByteArray()

        val entryEx = assertThrows(IarLimitExceededException::class.java) {
            val _ = LocalGridIarCodec.inspectIar(
                ByteArrayInputStream(iarBytes),
                limits = IarReadLimits(maxEntries = 2),
            )
        }
        assertEquals(IarLimitType.MAX_ENTRIES, entryEx.limitType)

        val entryBytesEx = assertThrows(IarLimitExceededException::class.java) {
            val _ = LocalGridIarCodec.inspectIar(
                ByteArrayInputStream(iarBytes),
                limits = IarReadLimits(maxEntryBytes = 1024L),
            )
        }
        assertEquals(IarLimitType.MAX_ENTRY_BYTES, entryBytesEx.limitType)

        val totalBytesEx = assertThrows(IarLimitExceededException::class.java) {
            val _ = LocalGridIarCodec.inspectIar(
                ByteArrayInputStream(iarBytes),
                limits = IarReadLimits(maxTotalDecompressedBytes = 1024L),
            )
        }
        assertEquals(IarLimitType.MAX_TOTAL_DECOMPRESSED_BYTES, totalBytesEx.limitType)

        val foldersEx = assertThrows(IarLimitExceededException::class.java) {
            val _ = LocalGridIarCodec.inspectIar(
                ByteArrayInputStream(iarBytes),
                limits = IarReadLimits(maxFolders = 1),
            )
        }
        assertEquals(IarLimitType.MAX_FOLDERS, foldersEx.limitType)

        val itemsEx = assertThrows(IarLimitExceededException::class.java) {
            val _ = LocalGridIarCodec.inspectIar(
                ByteArrayInputStream(iarBytes),
                limits = IarReadLimits(maxItems = 1),
            )
        }
        assertEquals(IarLimitType.MAX_ITEMS, itemsEx.limitType)
    }

    @Test
    fun `inspectIar rejects path traversal absolute paths backslashes and negative tar sizes`() {
        val traversalPaths = listOf(
            "../escape.xml",
            "inventory/../../etc/passwd",
            "/etc/passwd",
            "inventory\\evil.xml",
            "C:/windows/system32/evil.xml",
        )
        for (badPath in traversalPaths) {
            val crafted = gzipSingleTarEntry(badPath, "<InventoryItem/>".toByteArray(Charsets.UTF_8))
            assertThrows("Expected IarMalformedPathException for $badPath", IarMalformedPathException::class.java) {
                val _ = LocalGridIarCodec.inspectIar(ByteArrayInputStream(crafted))
            }
        }

        val negativeSizeTar = gzipRawHeaderTarEntry("inventory/item.xml", "-0000000001")
        assertThrows(IllegalArgumentException::class.java) {
            val _ = LocalGridIarCodec.inspectIar(ByteArrayInputStream(negativeSizeTar))
        }
    }

    @Test
    fun `inspectIar rejects tar symlinks and hardlinks even outside recognized paths`() {
        for ((path, typeFlag) in listOf("inventory/item.xml" to '1', "assets/link" to '2', "other/link" to '2')) {
            val crafted = gzipSingleTarEntry(path, ByteArray(0), typeFlag = typeFlag)
            assertThrows(IarMalformedPathException::class.java) {
                val _ = LocalGridIarCodec.inspectIar(ByteArrayInputStream(crafted))
            }
        }
    }

    @Test
    fun `inspectIar rejects truncated tar headers payloads and padding`() {
        val data = "<InventoryItem/>".toByteArray(Charsets.UTF_8)
        for (path in listOf("inventory/item.xml", "other/item.xml")) {
            val complete = gzipSingleTarEntry(path, data)
            val tar = GZIPInputStream(ByteArrayInputStream(complete)).use { it.readBytes() }
            for (length in listOf(17, 512 + data.size - 1, 512 + data.size, 1023)) {
                val gz = ByteArrayOutputStream()
                GZIPOutputStream(gz).use { it.write(tar, 0, length) }
                assertThrows(EOFException::class.java) {
                    val _ = LocalGridIarCodec.inspectIar(ByteArrayInputStream(gz.toByteArray()))
                }
            }
        }
    }

    @Test
    fun `inspectIar enforces entry size limits even for ignored paths`() {
        val crafted = gzipSingleTarEntry("other/ignored.txt", ByteArray(1025))
        val ex = assertThrows(IarLimitExceededException::class.java) {
            val _ = LocalGridIarCodec.inspectIar(ByteArrayInputStream(crafted), limits = IarReadLimits(maxEntryBytes = 1024L))
        }
        assertEquals(IarLimitType.MAX_ENTRY_BYTES, ex.limitType)
    }

    @Test
    fun `inspectIar treats inventory directory itself as root without creating a phantom folder`() {
        for (root in listOf("inventory", "inventory/", "INVENTORY", "INVENTORY/")) {
            val crafted = gzipSingleTarEntry(root, ByteArray(0), typeFlag = '5')
            val parsed = LocalGridIarCodec.inspectIar(ByteArrayInputStream(crafted))
            assertTrue(parsed.folders.isEmpty())
        }
        val crafted = gzipSingleTarEntry("INVENTORY/Shirts/item.xml", "<InventoryItem/>".toByteArray(Charsets.UTF_8))
        val parsed = LocalGridIarCodec.inspectIar(ByteArrayInputStream(crafted))
        assertEquals(listOf("Shirts"), parsed.folders.map { it.name })
        assertEquals(parsed.folders.single().id, parsed.items.single().parentFolderId)
    }

    @Test
    fun `LocalGridServer importParsedIar imports selected folders and stores referenced assets`() {
        val keepFolderId = UUID.randomUUID()
        val skipFolderId = UUID.randomUUID()
        val keepAssetId = UUID.randomUUID()
        val skipAssetId = UUID.randomUUID()

        val out = ByteArrayOutputStream()
        val _ = LocalGridIarCodec.writeIar(
            folders = listOf(
                IarArchiveFolder(id = keepFolderId, parentId = null, name = "Keep Wardrobe", path = "inventory/Keep Wardrobe"),
                IarArchiveFolder(id = skipFolderId, parentId = null, name = "Skip Extras", path = "inventory/Skip Extras"),
            ),
            items = listOf(
                IarArchiveItem(id = UUID.randomUUID(), parentFolderId = keepFolderId, name = "Kept Shirt", assetType = 5, assetId = keepAssetId),
                IarArchiveItem(id = UUID.randomUUID(), parentFolderId = skipFolderId, name = "Skipped Hat", assetType = 6, assetId = skipAssetId),
            ),
            assets = listOf(
                IarArchiveAsset(assetId = keepAssetId, assetType = 5, path = "assets/${keepAssetId}_clothing.txt", data = "shirt-bytes".toByteArray()),
                IarArchiveAsset(assetId = skipAssetId, assetType = 6, path = "assets/${skipAssetId}_object.xml", data = "hat-bytes".toByteArray()),
            ),
            output = out,
        )

        val parsed = LocalGridIarCodec.inspectIar(ByteArrayInputStream(out.toByteArray()))
        val tempFile = java.io.File.createTempFile("local-grid-iar-test", ".json")
        val server = LocalGridServer(storageFile = tempFile, advertisedHost = "127.0.0.1")
        try {
            val summary = server.importParsedIar(parsed, selectedFolderIds = setOf(keepFolderId))
            assertEquals(1, summary.importedFolderCount)
            assertEquals(1, summary.importedItemCount)
            assertEquals(1, summary.importedAssetCount)

            val libFolders = server.libraryFoldersSnapshot()
            val libItems = server.libraryItemsSnapshot()
            assertTrue(libFolders.any { it.id == keepFolderId })
            assertTrue(libFolders.none { it.id == skipFolderId })
            assertTrue(libItems.any { it.name == "Kept Shirt" })
            assertTrue(libItems.none { it.name == "Skipped Hat" })
            assertNotNull(server.importedAssetBytes(keepAssetId))
            assertNull(server.importedAssetBytes(skipAssetId))
        } finally {
            server.close()
            val _ = tempFile.delete()
        }
    }

    @Test
    fun `corrupt IAR footer cannot import candidate inventory or assets`() {
        val originalFolderId = UUID.randomUUID()
        val originalAssetId = UUID.randomUUID()
        val candidateFolderId = UUID.randomUUID()
        val candidateAssetId = UUID.randomUUID()
        fun archive(name: String, folderId: UUID, assetId: UUID): ByteArray {
            val out = ByteArrayOutputStream()
            val _ = LocalGridIarCodec.writeIar(
                folders = listOf(IarArchiveFolder(id = folderId, parentId = null, name = name, path = "inventory/$name")),
                items = listOf(IarArchiveItem(id = UUID.randomUUID(), parentFolderId = folderId, name = "$name item", assetType = 7, assetId = assetId)),
                assets = listOf(IarArchiveAsset(assetId = assetId, assetType = 7, path = "assets/${assetId}_notecard.txt", data = name.toByteArray())),
                output = out,
            )
            return out.toByteArray()
        }
        val original = archive("Original", originalFolderId, originalAssetId)
        val candidate = archive("Candidate", candidateFolderId, candidateAssetId)
        val malformed = candidate.copyOf().apply { this[size - 8] = (this[size - 8].toInt() xor 1).toByte() }
        val tempFile = java.io.File.createTempFile("local-grid-iar-footer", ".json")
        LocalGridServer(storageFile = tempFile, advertisedHost = "127.0.0.1").use { server ->
            val _ = server.importIar(ByteArrayInputStream(original))
            val beforeFolders = server.libraryFoldersSnapshot().map { it.id }.toSet()
            val beforeItems = server.libraryItemsSnapshot().map { it.id }.toSet()
            val failure = runCatching { server.importIar(ByteArrayInputStream(malformed)) }.exceptionOrNull()
            assertEquals("Malformed IAR must not add inventory folders", beforeFolders, server.libraryFoldersSnapshot().map { it.id }.toSet())
            assertEquals(beforeItems, server.libraryItemsSnapshot().map { it.id }.toSet())
            assertArrayEquals("Original".toByteArray(), server.importedAssetBytes(originalAssetId))
            assertNull(server.importedAssetBytes(candidateAssetId))
            assertTrue("Expected gzip footer failure, got $failure", failure is IOException)
        }
        val _ = tempFile.delete()
    }

    private fun gzipSingleTarEntry(name: String, data: ByteArray, typeFlag: Char = '0'): ByteArray {
        val tar = ByteArrayOutputStream()
        val h = ByteArray(512)
        fun put(off: Int, s: String) = s.toByteArray(Charsets.UTF_8).copyInto(h, off)
        put(0, name.take(99))
        put(100, "0000644\u0000")
        put(108, "0000000\u0000")
        put(116, "0000000\u0000")
        put(124, String.format(Locale.ROOT, "%011o\u0000", data.size))
        put(136, String.format(Locale.ROOT, "%011o\u0000", 1_700_000_000L))
        put(156, typeFlag.toString())
        put(257, "ustar\u000000")
        for (i in 148 until 156) h[i] = ' '.code.toByte()
        put(148, String.format(Locale.ROOT, "%06o\u0000 ", h.sumOf { it.toInt() and 0xFF }))
        tar.write(h)
        tar.write(data)
        val rem = (512 - data.size % 512) % 512
        if (rem > 0) tar.write(ByteArray(rem))
        tar.write(ByteArray(1024))
        val gz = ByteArrayOutputStream()
        GZIPOutputStream(gz).use { it.write(tar.toByteArray()) }
        return gz.toByteArray()
    }

    private fun gzipRawHeaderTarEntry(name: String, rawSizeField: String): ByteArray {
        val tar = ByteArrayOutputStream()
        val h = ByteArray(512)
        fun put(off: Int, s: String) = s.toByteArray(Charsets.UTF_8).copyInto(h, off)
        put(0, name.take(99))
        put(100, "0000644\u0000")
        put(124, rawSizeField)
        put(156, "0")
        put(257, "ustar\u000000")
        tar.write(h)
        tar.write(ByteArray(1024))
        val gz = ByteArrayOutputStream()
        GZIPOutputStream(gz).use { it.write(tar.toByteArray()) }
        return gz.toByteArray()
    }
}

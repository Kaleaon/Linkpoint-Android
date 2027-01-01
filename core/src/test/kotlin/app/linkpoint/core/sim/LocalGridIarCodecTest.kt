package app.linkpoint.core.sim

import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.WearableType
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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
    fun `subtreeItemCounts counts direct and nested descendant items including empty folders`() {
        val rootId = UUID.randomUUID()
        val outfitsId = UUID.randomUUID()
        val winterId = UUID.randomUUID()
        val coatsId = UUID.randomUUID()
        val objectsId = UUID.randomUUID()
        val propsId = UUID.randomUUID()
        val emptyId = UUID.randomUUID()

        val parsed = IarInspectResult(
            majorVersion = 0,
            minorVersion = 3,
            creatorName = "Ada Creator",
            createdAtEpochSec = 1_700_000_000L,
            rootFolderId = rootId,
            folders = listOf(
                IarArchiveFolder(id = outfitsId, parentId = rootId, name = "Outfits", path = "inventory/Outfits"),
                IarArchiveFolder(id = winterId, parentId = outfitsId, name = "Winter", path = "inventory/Outfits/Winter"),
                IarArchiveFolder(id = coatsId, parentId = winterId, name = "Coats", path = "inventory/Outfits/Winter/Coats"),
                IarArchiveFolder(id = objectsId, parentId = rootId, name = "Objects", path = "inventory/Objects"),
                IarArchiveFolder(id = propsId, parentId = objectsId, name = "Props", path = "inventory/Objects/Props"),
                IarArchiveFolder(id = emptyId, parentId = rootId, name = "Empty", path = "inventory/Empty"),
            ),
            items = listOf(
                IarArchiveItem(id = UUID.randomUUID(), parentFolderId = rootId, name = "Root Note", assetType = 7),
                IarArchiveItem(id = UUID.randomUUID(), parentFolderId = winterId, name = "Scarf", assetType = 5),
                IarArchiveItem(id = UUID.randomUUID(), parentFolderId = coatsId, name = "Parka", assetType = 5),
                IarArchiveItem(id = UUID.randomUUID(), parentFolderId = coatsId, name = "Trench", assetType = 5),
                IarArchiveItem(id = UUID.randomUUID(), parentFolderId = objectsId, name = "Lamp", assetType = 6),
                IarArchiveItem(id = UUID.randomUUID(), parentFolderId = propsId, name = "Lantern", assetType = 6),
            ),
            assets = emptyMap(),
            assetEntryCount = 0,
        )

        val counts = parsed.subtreeItemCounts()
        assertEquals(3, counts[outfitsId])
        assertEquals(3, counts[winterId])
        assertEquals(2, counts[coatsId])
        assertEquals(2, counts[objectsId])
        assertEquals(1, counts[propsId])
        assertEquals(0, counts[emptyId])
        assertNull(counts[rootId])
    }

    @Test
    fun `subtreeItemCounts terminates and avoids double counting on cyclic folder references`() {
        val rootId = UUID.randomUUID()
        val selfCycleId = UUID.randomUUID()
        val parentOfCycleId = UUID.randomUUID()
        val cycleAId = UUID.randomUUID()
        val cycleBId = UUID.randomUUID()

        val cyclic = IarInspectResult(
            majorVersion = 0,
            minorVersion = 3,
            creatorName = null,
            createdAtEpochSec = null,
            rootFolderId = rootId,
            folders = listOf(
                IarArchiveFolder(id = selfCycleId, parentId = selfCycleId, name = "SelfLoop", path = "inventory/SelfLoop"),
                IarArchiveFolder(id = parentOfCycleId, parentId = rootId, name = "Parent", path = "inventory/Parent"),
                IarArchiveFolder(id = cycleAId, parentId = parentOfCycleId, name = "CycleA", path = "inventory/Parent/CycleA"),
                IarArchiveFolder(id = cycleBId, parentId = cycleAId, name = "CycleB", path = "inventory/Parent/CycleA/CycleB"),
                IarArchiveFolder(id = cycleAId, parentId = cycleBId, name = "CycleA-BackEdge", path = "inventory/Parent/CycleA/CycleB/CycleA"),
            ),
            items = listOf(
                IarArchiveItem(id = UUID.randomUUID(), parentFolderId = selfCycleId, name = "Self Item", assetType = 7),
                IarArchiveItem(id = UUID.randomUUID(), parentFolderId = parentOfCycleId, name = "Parent Item", assetType = 7),
                IarArchiveItem(id = UUID.randomUUID(), parentFolderId = cycleAId, name = "A1", assetType = 7),
                IarArchiveItem(id = UUID.randomUUID(), parentFolderId = cycleAId, name = "A2", assetType = 7),
                IarArchiveItem(id = UUID.randomUUID(), parentFolderId = cycleBId, name = "B1", assetType = 7),
                IarArchiveItem(id = UUID.randomUUID(), parentFolderId = cycleBId, name = "B2", assetType = 7),
                IarArchiveItem(id = UUID.randomUUID(), parentFolderId = cycleBId, name = "B3", assetType = 7),
            ),
            assets = emptyMap(),
            assetEntryCount = 0,
        )

        val counts = cyclic.subtreeItemCounts()
        assertEquals(1, counts[selfCycleId])
        assertEquals(6, counts[parentOfCycleId])
        assertEquals(5, counts[cycleAId])
        assertEquals(5, counts[cycleBId])

        val empty = cyclic.copy(folders = emptyList(), items = emptyList())
        assertTrue(empty.subtreeItemCounts().isEmpty())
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

    @Test
    fun `inspectIar imports folders and items encoded with GNU LongLink PAX per-entry and PAX global headers`() {
        val outerFolderId = UUID.randomUUID()
        val innerFolderId = UUID.randomUUID()
        val gnuItemId = UUID.randomUUID()
        val paxItemId = UUID.randomUUID()
        val globalItemId = UUID.randomUUID()
        val assetId = UUID.randomUUID()

        val outerSegment = "Wardrobe_Collection_Alpha__$outerFolderId"
        val innerSegment = "Summer_Formal_Outfits_Deep_Nested_Directory__$innerFolderId"
        val gnuDirPath = "inventory/$outerSegment/$innerSegment/"
        val gnuItemPath = "inventory/$outerSegment/$innerSegment/Evening_Gown_LongLink__$gnuItemId.xml"
        val paxItemPath = "inventory/$outerSegment/$innerSegment/Tailored_Suit_PaxPerEntry__$paxItemId.xml"
        val globalItemPath = "inventory/$outerSegment/$innerSegment/Global_Pax_Cloak__$globalItemId.xml"
        assertTrue(gnuDirPath.toByteArray(Charsets.UTF_8).size > 100)
        assertTrue(gnuItemPath.toByteArray(Charsets.UTF_8).size > 155)

        val itemXml = { id: UUID, name: String ->
            """
            <?xml version="1.0" encoding="utf-8"?>
            <InventoryItem>
              <ID><UUID>$id</UUID></ID>
              <Name>$name</Name>
              <AssetID><UUID>$assetId</UUID></AssetID>
              <AssetType>5</AssetType>
              <InvType>18</InvType>
            </InventoryItem>
            """.trimIndent().toByteArray(Charsets.UTF_8)
        }

        val tar = ByteArrayOutputStream()
        // 1. GNU LongLink ('L') directory entry
        writeRawTarEntry(tar, "././@LongLink", (gnuDirPath + "\u0000").toByteArray(Charsets.UTF_8), typeFlag = 'L')
        writeRawTarEntry(tar, gnuDirPath.take(99), ByteArray(0), typeFlag = '5')
        // 2. GNU LongLink ('L') item entry whose ustar name is truncated without .xml
        writeRawTarEntry(tar, "././@LongLink", (gnuItemPath + "\u0000").toByteArray(Charsets.UTF_8), typeFlag = 'L')
        writeRawTarEntry(tar, gnuItemPath.take(99), itemXml(gnuItemId, "Evening Gown"), typeFlag = '0')
        // 3. PAX per-entry ('x') with mtime + path records
        val paxPayload = paxRecord("mtime", "1700000000.123") + paxRecord("path", paxItemPath)
        writeRawTarEntry(tar, "PaxHeaders.0/item", paxPayload, typeFlag = 'x')
        writeRawTarEntry(tar, paxItemPath.take(99), itemXml(paxItemId, "Tailored Suit"), typeFlag = '0')
        // 4. PAX per-entry ('x') with mtime ONLY (must NOT clear/break normal ustar path)
        val mtimeOnlyAssetPath = "assets/${assetId}_clothing.txt"
        writeRawTarEntry(tar, "PaxHeaders.0/asset", paxRecord("mtime", "1700000001"), typeFlag = 'x')
        writeRawTarEntry(tar, mtimeOnlyAssetPath, "fabric-bytes".toByteArray(Charsets.UTF_8), typeFlag = '0')
        // 5. PAX global ('g') header setting path, then cleared with empty path
        writeRawTarEntry(tar, "GlobalHead.0", paxRecord("path", globalItemPath), typeFlag = 'g')
        writeRawTarEntry(tar, "truncated_placeholder", itemXml(globalItemId, "Global Cloak"), typeFlag = '0')
        writeRawTarEntry(tar, "GlobalHead.1", paxRecord("path", ""), typeFlag = 'g')
        tar.write(ByteArray(1024))

        val parsed = LocalGridIarCodec.inspectIar(ByteArrayInputStream(gzipBytes(tar.toByteArray())))
        assertEquals(2, parsed.folders.size)
        assertEquals(outerFolderId, parsed.folders[0].id)
        assertEquals(innerFolderId, parsed.folders[1].id)
        assertEquals(outerFolderId, parsed.folders[1].parentId)
        assertEquals(3, parsed.items.size)
        assertEquals(setOf("Evening Gown", "Tailored Suit", "Global Cloak"), parsed.items.map { it.name }.toSet())
        assertTrue(parsed.items.all { it.parentFolderId == innerFolderId })
        assertTrue(parsed.items.all { it.assetId == assetId })
        assertEquals(1, parsed.assetEntryCount)
        assertArrayEquals("fabric-bytes".toByteArray(Charsets.UTF_8), parsed.assets[assetId]?.data)
    }

    @Test
    fun `inspectIar rejects traversal absolute paths and NUL bytes inside GNU LongLink and PAX headers`() {
        val malformedPaths = listOf(
            "../escape.xml",
            "inventory/../../etc/passwd",
            "/etc/passwd",
            "inventory/good\u0000evil.xml",
            "inventory\\evil.xml",
            "C:/windows/evil.xml",
        )
        val xmlBytes = "<InventoryItem/>".toByteArray(Charsets.UTF_8)

        for (badPath in malformedPaths) {
            // GNU LongLink ('L')
            val gnuTar = ByteArrayOutputStream()
            writeRawTarEntry(gnuTar, "././@LongLink", (badPath + "\u0000").toByteArray(Charsets.UTF_8), typeFlag = 'L')
            writeRawTarEntry(gnuTar, "inventory/safe_placeholder.xml", xmlBytes, typeFlag = '0')
            gnuTar.write(ByteArray(1024))
            assertThrows("Expected IarMalformedPathException for GNU LongLink '$badPath'", IarMalformedPathException::class.java) {
                val _ = LocalGridIarCodec.inspectIar(ByteArrayInputStream(gzipBytes(gnuTar.toByteArray())))
            }

            // PAX per-entry ('x')
            val paxTar = ByteArrayOutputStream()
            writeRawTarEntry(paxTar, "PaxHeaders.0/bad", paxRecord("path", badPath), typeFlag = 'x')
            writeRawTarEntry(paxTar, "inventory/safe_placeholder.xml", xmlBytes, typeFlag = '0')
            paxTar.write(ByteArray(1024))
            assertThrows("Expected IarMalformedPathException for PAX 'x' '$badPath'", IarMalformedPathException::class.java) {
                val _ = LocalGridIarCodec.inspectIar(ByteArrayInputStream(gzipBytes(paxTar.toByteArray())))
            }

            // PAX global ('g')
            val globalPaxTar = ByteArrayOutputStream()
            writeRawTarEntry(globalPaxTar, "GlobalHead.0", paxRecord("path", badPath), typeFlag = 'g')
            writeRawTarEntry(globalPaxTar, "inventory/safe_placeholder.xml", xmlBytes, typeFlag = '0')
            globalPaxTar.write(ByteArray(1024))
            assertThrows("Expected IarMalformedPathException for PAX 'g' '$badPath'", IarMalformedPathException::class.java) {
                val _ = LocalGridIarCodec.inspectIar(ByteArrayInputStream(gzipBytes(globalPaxTar.toByteArray())))
            }
        }
    }

    @Test
    fun `inspectIar enforces IarReadLimits on extended header entry count payload cap and decompressed bytes`() {
        val xmlBytes = "<InventoryItem/>".toByteArray(Charsets.UTF_8)

        // Entry count includes extended header entries
        val twoEntryTar = ByteArrayOutputStream()
        writeRawTarEntry(twoEntryTar, "././@LongLink", "inventory/item.xml\u0000".toByteArray(Charsets.UTF_8), typeFlag = 'L')
        writeRawTarEntry(twoEntryTar, "inventory/item.xml", xmlBytes, typeFlag = '0')
        twoEntryTar.write(ByteArray(1024))
        val entryEx = assertThrows(IarLimitExceededException::class.java) {
            val _ = LocalGridIarCodec.inspectIar(
                ByteArrayInputStream(gzipBytes(twoEntryTar.toByteArray())),
                limits = IarReadLimits(maxEntries = 1),
            )
        }
        assertEquals(IarLimitType.MAX_ENTRIES, entryEx.limitType)

        // Extended header payload capped at min(64 KiB, limits.maxEntryBytes)
        val oversizeHeaderBytes = ByteArray(LocalGridIarCodec.MAX_EXTENDED_HEADER_BYTES.toInt() + 1) { 'a'.code.toByte() }
        val oversizeTar = ByteArrayOutputStream()
        writeRawTarEntry(oversizeTar, "././@LongLink", oversizeHeaderBytes, typeFlag = 'L')
        writeRawTarEntry(oversizeTar, "inventory/item.xml", xmlBytes, typeFlag = '0')
        oversizeTar.write(ByteArray(1024))
        val capEx = assertThrows(IarLimitExceededException::class.java) {
            val _ = LocalGridIarCodec.inspectIar(ByteArrayInputStream(gzipBytes(oversizeTar.toByteArray())))
        }
        assertEquals(IarLimitType.MAX_ENTRY_BYTES, capEx.limitType)
        assertEquals(LocalGridIarCodec.MAX_EXTENDED_HEADER_BYTES, capEx.limitValue)

        // Smaller limits.maxEntryBytes also caps extended headers
        val smallCapTar = ByteArrayOutputStream()
        writeRawTarEntry(smallCapTar, "PaxHeaders.0/p", paxRecord("path", "inventory/" + "x".repeat(300) + ".xml"), typeFlag = 'x')
        writeRawTarEntry(smallCapTar, "inventory/placeholder.xml", xmlBytes, typeFlag = '0')
        smallCapTar.write(ByteArray(1024))
        val smallCapEx = assertThrows(IarLimitExceededException::class.java) {
            val _ = LocalGridIarCodec.inspectIar(
                ByteArrayInputStream(gzipBytes(smallCapTar.toByteArray())),
                limits = IarReadLimits(maxEntryBytes = 128L),
            )
        }
        assertEquals(IarLimitType.MAX_ENTRY_BYTES, smallCapEx.limitType)
        assertEquals(128L, smallCapEx.limitValue)

        // Total decompressed bytes includes extended headers
        val totalEx = assertThrows(IarLimitExceededException::class.java) {
            val _ = LocalGridIarCodec.inspectIar(
                ByteArrayInputStream(gzipBytes(twoEntryTar.toByteArray())),
                limits = IarReadLimits(maxTotalDecompressedBytes = 1024L),
            )
        }
        assertEquals(IarLimitType.MAX_TOTAL_DECOMPRESSED_BYTES, totalEx.limitType)
    }

    @Test
    fun `writeIar and inspectIar round-trip 100 to 155 byte directory paths and over-260 byte item paths without empty ustar names`() {
        val level1Id = UUID.randomUUID()
        val level2Id = UUID.randomUUID()
        val level3Id = UUID.randomUUID()
        val level4Id = UUID.randomUUID()
        val deepItemId = UUID.randomUUID()
        val deepAssetId = UUID.randomUUID()

        val folders = listOf(
            IarArchiveFolder(id = level1Id, parentId = null, name = "Wardrobe_Root_Catalog", path = "inventory/Wardrobe_Root_Catalog"),
            // Level 2 directory path with UUID suffixes lands in the 100..155 byte ustar split range
            IarArchiveFolder(id = level2Id, parentId = level1Id, name = "Seasonal_Outfits_Spring", path = "inventory/Wardrobe_Root_Catalog/Seasonal_Outfits_Spring"),
            IarArchiveFolder(id = level3Id, parentId = level2Id, name = "Formal_Evening_Wear_Collection", path = "inventory/Wardrobe_Root_Catalog/Seasonal_Outfits_Spring/Formal_Evening_Wear_Collection"),
            IarArchiveFolder(id = level4Id, parentId = level3Id, name = "Accessories_And_Jewelry_Boutique", path = "inventory/Wardrobe_Root_Catalog/Seasonal_Outfits_Spring/Formal_Evening_Wear_Collection/Accessories_And_Jewelry_Boutique"),
        )
        val item = IarArchiveItem(
            id = deepItemId,
            parentFolderId = level4Id,
            name = "Diamond_Tiara_With_Sapphire_Inlay",
            description = "Deeply nested item",
            assetType = 6,
            invType = 6,
            assetId = deepAssetId,
        )
        val asset = IarArchiveAsset(
            assetId = deepAssetId,
            assetType = 6,
            path = "assets/${deepAssetId}_object.xml",
            data = "<SceneObjectGroup/>".toByteArray(Charsets.UTF_8),
        )

        val out = ByteArrayOutputStream()
        val _ = LocalGridIarCodec.writeIar(
            folders = folders,
            items = listOf(item),
            assets = listOf(asset),
            output = out,
        )
        val iarBytes = out.toByteArray()

        // Inspect raw tar headers to confirm no entry has an empty ustar name field and LongLink is emitted for >260 byte paths.
        val rawTar = GZIPInputStream(ByteArrayInputStream(iarBytes)).use { it.readBytes() }
        var offset = 0
        var sawLongLink = false
        var sawUstarSplitDir = false
        while (offset + 512 <= rawTar.size) {
            val header = rawTar.copyOfRange(offset, offset + 512)
            if (header.all { it.toInt() == 0 }) break
            val ustarName = OpenSimTarArchive.extractString(header, 0, 100)
            val ustarPrefix = OpenSimTarArchive.extractString(header, 345, 155)
            val typeFlag = header[156].toInt().toChar()
            val size = OpenSimTarArchive.parseTarSize(OpenSimTarArchive.extractString(header, 124, 12).trim(), ustarName)
            assertTrue("ustar name field must never be empty (prefix='$ustarPrefix', type='$typeFlag')", ustarName.isNotEmpty())
            if (typeFlag == '5' && ustarPrefix.isNotEmpty()) {
                sawUstarSplitDir = true
                val combinedBytes = "$ustarPrefix/$ustarName".toByteArray(Charsets.UTF_8).size
                assertTrue("Expected split directory path in 100..254 byte range, got $combinedBytes", combinedBytes in 100..254)
            }
            if (typeFlag == 'L') {
                sawLongLink = true
            }
            val paddedSize = size + ((512L - (size % 512L)) % 512L)
            offset += 512 + paddedSize.toInt()
        }
        assertTrue("Expected a ustar-split directory header for 100..155 byte directory path", sawUstarSplitDir)
        assertTrue("Expected GNU LongLink ('L') header for >260 byte file path", sawLongLink)

        // Round-trip through inspectIar
        val parsed = LocalGridIarCodec.inspectIar(ByteArrayInputStream(iarBytes))
        assertEquals(4, parsed.folders.size)
        assertEquals(1, parsed.items.size)
        val parsedItem = parsed.items.single()
        assertEquals(deepItemId, parsedItem.id)
        assertEquals(level4Id, parsedItem.parentFolderId)
        assertEquals("Diamond_Tiara_With_Sapphire_Inlay", parsedItem.name)
        assertEquals(deepAssetId, parsedItem.assetId)
        assertTrue("Expected exported item path > 260 UTF-8 bytes, got ${parsedItem.path.toByteArray(Charsets.UTF_8).size}", parsedItem.path.toByteArray(Charsets.UTF_8).size > 260)
        assertTrue("Exported item path must retain .xml suffix", parsedItem.path.endsWith(".xml"))
        assertArrayEquals(asset.data, parsed.assets[deepAssetId]?.data)
    }

    @Test
    fun `inspectIar parses OpenSim UUID wrappers CreatorUUID CreatorId and LocalGridServer imports referenced assets`() {
        val outfitFolderId = UUID.randomUUID()
        val otherFolderId = UUID.randomUUID()
        val item1Id = UUID.randomUUID()
        val item2Id = UUID.randomUUID()
        val asset1Id = UUID.randomUUID()
        val asset2Id = UUID.randomUUID()
        val creator1Id = UUID.randomUUID()
        val creator2Id = UUID.randomUUID()
        val ownerId = UUID.randomUUID()

        val archiveXml = """
            <?xml version="1.0" encoding="utf-8"?>
            <archive minor_version="4" major_version="1">
              <creation_info>
                <datetime>1712345678</datetime>
                <creator>OpenSim &amp; Friends</creator>
              </creation_info>
            </archive>
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val openSimItem1Xml = """
            <?xml version="1.0" encoding="utf-8"?>
            <InventoryItem>
              <ID><UUID>$item1Id</UUID></ID>
              <Name>OpenSim Jacket</Name>
              <Description>Uses &lt;UUID&gt; and &lt;CreatorUUID&gt;</Description>
              <AssetID><UUID>$asset1Id</UUID></AssetID>
              <AssetType>5</AssetType>
              <InvType>18</InvType>
              <CreatorUUID><UUID>$creator1Id</UUID></CreatorUUID>
              <Owner><UUID>$ownerId</UUID></Owner>
            </InventoryItem>
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val openSimItem2Xml = """
            <?xml version="1.0" encoding="utf-8"?>
            <InventoryItem>
              <ItemID><UUID>$item2Id</UUID></ItemID>
              <Name>OpenSim Boots</Name>
              <Description>Uses &lt;CreatorId&gt;</Description>
              <AssetID><UUID>$asset2Id</UUID></AssetID>
              <AssetType>5</AssetType>
              <InvType>18</InvType>
              <CreatorId>$creator2Id</CreatorId>
              <Owner><UUID>$ownerId</UUID></Owner>
            </InventoryItem>
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val tar = ByteArrayOutputStream()
        writeRawTarEntry(tar, "archive.xml", archiveXml, typeFlag = '0')
        writeRawTarEntry(tar, "inventory/Outfits__$outfitFolderId/", ByteArray(0), typeFlag = '5')
        writeRawTarEntry(tar, "inventory/Other__$otherFolderId/", ByteArray(0), typeFlag = '5')
        writeRawTarEntry(tar, "inventory/Outfits__$outfitFolderId/jacket.xml", openSimItem1Xml, typeFlag = '0')
        writeRawTarEntry(tar, "inventory/Outfits__$outfitFolderId/boots.xml", openSimItem2Xml, typeFlag = '0')
        writeRawTarEntry(tar, "assets/${asset1Id}_clothing.txt", "jacket-asset".toByteArray(Charsets.UTF_8), typeFlag = '0')
        writeRawTarEntry(tar, "assets/${asset2Id}_clothing.txt", "boots-asset".toByteArray(Charsets.UTF_8), typeFlag = '0')
        tar.write(ByteArray(1024))

        val parsed = LocalGridIarCodec.inspectIar(ByteArrayInputStream(gzipBytes(tar.toByteArray())))
        assertEquals(1, parsed.majorVersion)
        assertEquals(4, parsed.minorVersion)
        assertEquals(1712345678L, parsed.createdAtEpochSec)
        assertEquals("OpenSim & Friends", parsed.creatorName)
        assertEquals(2, parsed.items.size)

        val jacket = parsed.items.first { it.id == item1Id }
        assertEquals(asset1Id, jacket.assetId)
        assertEquals(creator1Id, jacket.creatorId)
        assertEquals(ownerId, jacket.ownerId)
        assertEquals("Uses <UUID> and <CreatorUUID>", jacket.description)

        val boots = parsed.items.first { it.id == item2Id }
        assertEquals(asset2Id, boots.assetId)
        assertEquals(creator2Id, boots.creatorId)
        assertEquals(ownerId, boots.ownerId)

        val tempFile = java.io.File.createTempFile("local-grid-iar-opensim-xml", ".json")
        LocalGridServer(storageFile = tempFile, advertisedHost = "127.0.0.1").use { server ->
            val summary = server.importParsedIar(parsed, selectedFolderIds = setOf(outfitFolderId))
            assertEquals(1, summary.importedFolderCount)
            assertEquals(2, summary.importedItemCount)
            assertEquals(2, summary.importedAssetCount)
            assertArrayEquals("jacket-asset".toByteArray(Charsets.UTF_8), server.importedAssetBytes(asset1Id))
            assertArrayEquals("boots-asset".toByteArray(Charsets.UTF_8), server.importedAssetBytes(asset2Id))
            val importedJacket = server.libraryItemsSnapshot().first { it.id == item1Id }
            val importedBoots = server.libraryItemsSnapshot().first { it.id == item2Id }
            assertEquals(creator1Id, importedJacket.creatorId)
            assertEquals(creator2Id, importedBoots.creatorId)
        }
        val _ = tempFile.delete()
    }

    @Test
    fun `inspectIar rejects XXE DOCTYPE declarations in archive xml and item xml`() {
        val xxeArchiveXml = """
            <?xml version="1.0" encoding="utf-8"?>
            <!DOCTYPE archive [ <!ENTITY xxe SYSTEM "file:///etc/passwd"> ]>
            <archive major_version="0" minor_version="3"><creation_info><creator>&xxe;</creator></creation_info></archive>
        """.trimIndent().toByteArray(Charsets.UTF_8)
        assertThrows(IllegalArgumentException::class.java) {
            val _ = LocalGridIarCodec.inspectIar(ByteArrayInputStream(gzipSingleTarEntry("archive.xml", xxeArchiveXml)))
        }

        val xxeItemXml = """
            <?xml version="1.0" encoding="utf-8"?>
            <!DOCTYPE InventoryItem [ <!ENTITY xxe SYSTEM "file:///etc/passwd"> ]>
            <InventoryItem><Name>&xxe;</Name></InventoryItem>
        """.trimIndent().toByteArray(Charsets.UTF_8)
        assertThrows(IllegalArgumentException::class.java) {
            val _ = LocalGridIarCodec.inspectIar(ByteArrayInputStream(gzipSingleTarEntry("inventory/item.xml", xxeItemXml)))
        }
    }

    @Test
    fun `writeIar inspectIar toInventoryItem and importParsedIar preserve wearable flags metadata and crc32`() {
        val wardrobeFolderId = UUID.randomUUID()
        val jacketId = UUID.randomUUID()
        val hairId = UUID.randomUUID()
        val highBitJacketId = UUID.randomUUID()
        val jacketAssetId = UUID.randomUUID()
        val hairAssetId = UUID.randomUUID()
        val highBitFlags = 0x80000008L.toInt()

        val folders = listOf(
            IarArchiveFolder(id = wardrobeFolderId, parentId = null, name = "Wardrobe", path = "inventory/Wardrobe"),
        )
        val items = listOf(
            IarArchiveItem(
                id = jacketId,
                parentFolderId = wardrobeFolderId,
                name = "Bomber Jacket",
                description = "Clothing wearable",
                assetType = 5,
                invType = 18,
                assetId = jacketAssetId,
                flags = WearableType.JACKET.code,
                creationDate = 1_710_000_123,
                saleType = 2,
                salePrice = 150,
            ),
            IarArchiveItem(
                id = hairId,
                parentFolderId = wardrobeFolderId,
                name = "Curly Hair",
                description = "Body part wearable",
                assetType = 13,
                invType = 18,
                assetId = hairAssetId,
                flags = WearableType.HAIR.code,
                creationDate = 1_710_000_456,
                saleType = 3,
                salePrice = 250,
            ),
            IarArchiveItem(
                id = highBitJacketId,
                parentFolderId = wardrobeFolderId,
                name = "Unsigned Flags Jacket",
                description = "High-bit OpenSim flags",
                assetType = 5,
                invType = 18,
                assetId = jacketAssetId,
                flags = highBitFlags,
                creationDate = 1_710_000_789,
                saleType = 1,
                salePrice = 99,
            ),
        )

        val out = ByteArrayOutputStream()
        val _ = LocalGridIarCodec.writeIar(
            folders = folders,
            items = items,
            assets = listOf(
                IarArchiveAsset(assetId = jacketAssetId, assetType = 5, path = "assets/${jacketAssetId}_clothing.txt", data = "jacket".toByteArray()),
                IarArchiveAsset(assetId = hairAssetId, assetType = 13, path = "assets/${hairAssetId}_bodypart.txt", data = "hair".toByteArray()),
            ),
            output = out,
        )

        val parsed = LocalGridIarCodec.inspectIar(ByteArrayInputStream(out.toByteArray()))
        val parsedJacket = parsed.items.first { it.id == jacketId }
        assertEquals(WearableType.JACKET.code, parsedJacket.flags)
        assertEquals(1_710_000_123, parsedJacket.creationDate)
        assertEquals(2, parsedJacket.saleType)
        assertEquals(150, parsedJacket.salePrice)

        val parsedHair = parsed.items.first { it.id == hairId }
        assertEquals(WearableType.HAIR.code, parsedHair.flags)
        assertEquals(1_710_000_456, parsedHair.creationDate)
        assertEquals(3, parsedHair.saleType)
        assertEquals(250, parsedHair.salePrice)

        val parsedHighBit = parsed.items.first { it.id == highBitJacketId }
        assertEquals(highBitFlags, parsedHighBit.flags)
        assertEquals(1_710_000_789, parsedHighBit.creationDate)
        assertEquals(1, parsedHighBit.saleType)
        assertEquals(99, parsedHighBit.salePrice)

        val ownerId = UUID.randomUUID()
        val convertedJacket = LocalGridIarCodec.toInventoryItem(parsedJacket, ownerId)
        assertEquals(WearableType.JACKET, convertedJacket.wearableType)
        assertEquals(1_710_000_123, convertedJacket.creationDate)
        assertEquals(2, convertedJacket.saleType)
        assertEquals(150, convertedJacket.salePrice)

        val convertedHair = LocalGridIarCodec.toInventoryItem(parsedHair, ownerId)
        assertEquals(WearableType.HAIR, convertedHair.wearableType)
        assertEquals(1_710_000_456, convertedHair.creationDate)
        assertEquals(3, convertedHair.saleType)
        assertEquals(250, convertedHair.salePrice)

        val convertedHighBit = LocalGridIarCodec.toInventoryItem(parsedHighBit, ownerId)
        assertEquals(highBitFlags, convertedHighBit.flags)
        assertEquals(WearableType.JACKET, convertedHighBit.wearableType)

        val tempFile = java.io.File.createTempFile("local-grid-iar-wearable-meta", ".json")
        LocalGridServer(storageFile = tempFile, advertisedHost = "127.0.0.1").use { server ->
            val _ = server.importParsedIar(parsed, selectedFolderIds = setOf(wardrobeFolderId))
            val importedJacket = server.libraryItemsSnapshot().first { it.id == jacketId }
            val importedHair = server.libraryItemsSnapshot().first { it.id == hairId }
            val importedHighBit = server.libraryItemsSnapshot().first { it.id == highBitJacketId }

            assertEquals(WearableType.JACKET, importedJacket.wearableType)
            assertEquals(1_710_000_123, importedJacket.creationDate)
            assertEquals(2, importedJacket.saleType)
            assertEquals(150, importedJacket.salePrice)
            assertNotEquals(0L, importedJacket.crc32)
            assertEquals(importedJacket.computeCrc32(), importedJacket.crc32)

            assertEquals(WearableType.HAIR, importedHair.wearableType)
            assertEquals(1_710_000_456, importedHair.creationDate)
            assertEquals(3, importedHair.saleType)
            assertEquals(250, importedHair.salePrice)
            assertNotEquals(0L, importedHair.crc32)
            assertEquals(importedHair.computeCrc32(), importedHair.crc32)

            assertEquals(highBitFlags, importedHighBit.flags)
            assertEquals(WearableType.JACKET, importedHighBit.wearableType)
            assertNotEquals(0L, importedHighBit.crc32)
            assertEquals(importedHighBit.computeCrc32(), importedHighBit.crc32)
        }
        val _ = tempFile.delete()
    }

    @Test
    fun `inspectIar parses unsigned 32-bit Flags and defaults missing or malformed metadata tags to zero`() {
        val validItemId = UUID.randomUUID()
        val malformedItemId = UUID.randomUUID()
        val assetId = UUID.randomUUID()

        val unsignedFlagsXml = """
            <?xml version="1.0" encoding="utf-8"?>
            <InventoryItem>
              <ID><UUID>$validItemId</UUID></ID>
              <Name>Unsigned Jacket</Name>
              <AssetID><UUID>$assetId</UUID></AssetID>
              <AssetType>5</AssetType>
              <InvType>18</InvType>
              <Flags>2147483656</Flags>
              <CreationDate>1712345678</CreationDate>
              <SaleType>2</SaleType>
              <SalePrice>45</SalePrice>
            </InventoryItem>
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val malformedMetaXml = """
            <?xml version="1.0" encoding="utf-8"?>
            <InventoryItem>
              <ID><UUID>$malformedItemId</UUID></ID>
              <Name>Malformed Meta</Name>
              <AssetID><UUID>$assetId</UUID></AssetID>
              <AssetType>13</AssetType>
              <InvType>18</InvType>
              <Flags>not-a-number</Flags>
              <CreationDate>bad-date</CreationDate>
              <SaleType>bad-type</SaleType>
              <SalePrice>bad-price</SalePrice>
            </InventoryItem>
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val tar = ByteArrayOutputStream()
        writeRawTarEntry(tar, "inventory/unsigned.xml", unsignedFlagsXml, typeFlag = '0')
        writeRawTarEntry(tar, "inventory/malformed.xml", malformedMetaXml, typeFlag = '0')
        tar.write(ByteArray(1024))

        val parsed = LocalGridIarCodec.inspectIar(ByteArrayInputStream(gzipBytes(tar.toByteArray())))
        val validItem = parsed.items.first { it.id == validItemId }
        assertEquals(0x80000008L.toInt(), validItem.flags)
        assertEquals(1_712_345_678, validItem.creationDate)
        assertEquals(2, validItem.saleType)
        assertEquals(45, validItem.salePrice)
        assertEquals(WearableType.JACKET, LocalGridIarCodec.toInventoryItem(validItem, UUID.randomUUID()).wearableType)

        val malformedItem = parsed.items.first { it.id == malformedItemId }
        assertEquals(0, malformedItem.flags)
        assertEquals(0, malformedItem.creationDate)
        assertEquals(0, malformedItem.saleType)
        assertEquals(0, malformedItem.salePrice)
    }

    @Test
    fun `inspectIar assigns distinct deterministic IDs to duplicate nested and sibling folder UUID suffixes`() {
        val sharedUuid = UUID.randomUUID()
        val nestedItemId = UUID.randomUUID()
        val siblingItemId = UUID.randomUUID()
        val itemXml = { id: UUID, name: String ->
            """
            <?xml version="1.0" encoding="utf-8"?>
            <InventoryItem>
              <ID><UUID>$id</UUID></ID>
              <Name>$name</Name>
              <AssetType>7</AssetType>
              <InvType>7</InvType>
            </InventoryItem>
            """.trimIndent().toByteArray(Charsets.UTF_8)
        }

        val tar = ByteArrayOutputStream()
        writeRawTarEntry(tar, "inventory/A__$sharedUuid/", ByteArray(0), typeFlag = '5')
        writeRawTarEntry(tar, "inventory/A__$sharedUuid/B__$sharedUuid/", ByteArray(0), typeFlag = '5')
        writeRawTarEntry(tar, "inventory/A__$sharedUuid/B__$sharedUuid/n.xml", itemXml(nestedItemId, "Nested Note"), typeFlag = '0')
        writeRawTarEntry(tar, "inventory/C__$sharedUuid/", ByteArray(0), typeFlag = '5')
        writeRawTarEntry(tar, "inventory/C__$sharedUuid/s.xml", itemXml(siblingItemId, "Sibling Note"), typeFlag = '0')
        tar.write(ByteArray(1024))
        val archiveBytes = gzipBytes(tar.toByteArray())

        val first = LocalGridIarCodec.inspectIar(ByteArrayInputStream(archiveBytes))
        val second = LocalGridIarCodec.inspectIar(ByteArrayInputStream(archiveBytes))

        assertEquals(3, first.folders.size)
        assertEquals(3, first.folders.map { it.id }.toSet().size)
        assertEquals(first.folders.map { it.id }, second.folders.map { it.id })

        val outer = first.folders.first { it.name == "A" }
        val inner = first.folders.first { it.name == "B" }
        val sibling = first.folders.first { it.name == "C" }

        assertEquals(sharedUuid, outer.id)
        assertEquals(first.rootFolderId, outer.parentId)
        assertNotEquals(sharedUuid, inner.id)
        assertEquals(outer.id, inner.parentId)
        assertNotEquals(inner.id, inner.parentId)
        assertNotEquals(sharedUuid, sibling.id)
        assertNotEquals(inner.id, sibling.id)
        assertEquals(first.rootFolderId, sibling.parentId)

        assertEquals(inner.id, first.items.first { it.id == nestedItemId }.parentFolderId)
        assertEquals(sibling.id, first.items.first { it.id == siblingItemId }.parentFolderId)
    }

    @Test
    fun `inspectIar remaps folder UUIDs colliding with archive root or zero UUID while keeping valid UUIDs`() {
        val archiveRootId = UUID.nameUUIDFromBytes("linkpoint-iar-root".toByteArray(Charsets.UTF_8))
        val zeroUuid = UUID(0L, 0L)
        val validUuid = UUID.randomUUID()
        val itemXml = "<InventoryItem><Name>Note</Name><AssetType>7</AssetType></InventoryItem>".toByteArray(Charsets.UTF_8)

        val tar = ByteArrayOutputStream()
        writeRawTarEntry(tar, "inventory/RootCollision__$archiveRootId/a.xml", itemXml, typeFlag = '0')
        writeRawTarEntry(tar, "inventory/ZeroCollision__$zeroUuid/b.xml", itemXml, typeFlag = '0')
        writeRawTarEntry(tar, "inventory/ValidFolder__$validUuid/c.xml", itemXml, typeFlag = '0')
        tar.write(ByteArray(1024))

        val parsed = LocalGridIarCodec.inspectIar(ByteArrayInputStream(gzipBytes(tar.toByteArray())))
        val rootCollision = parsed.folders.first { it.name == "RootCollision" }
        val zeroCollision = parsed.folders.first { it.name == "ZeroCollision" }
        val validFolder = parsed.folders.first { it.name == "ValidFolder" }

        assertNotEquals(archiveRootId, rootCollision.id)
        assertEquals(archiveRootId, rootCollision.parentId)
        assertNotEquals(zeroUuid, zeroCollision.id)
        assertEquals(archiveRootId, zeroCollision.parentId)
        assertEquals(validUuid, validFolder.id)
        assertEquals(archiveRootId, validFolder.parentId)
    }

    private fun paxRecord(key: String, value: String): ByteArray {
        val body = " $key=$value\n".toByteArray(Charsets.UTF_8)
        var totalLen = body.size + 1
        while (totalLen.toString().length + body.size != totalLen) {
            totalLen = totalLen.toString().length + body.size
        }
        return totalLen.toString().toByteArray(Charsets.US_ASCII) + body
    }

    private fun writeRawTarEntry(tar: ByteArrayOutputStream, name: String, data: ByteArray, typeFlag: Char) {
        val h = ByteArray(512)
        fun put(off: Int, s: String) {
            val _ = s.toByteArray(Charsets.UTF_8).copyInto(h, off)
        }
        put(0, name.take(99))
        put(100, if (typeFlag == '5') "0000755\u0000" else "0000644\u0000")
        put(108, "0000000\u0000")
        put(116, "0000000\u0000")
        put(124, String.format(Locale.ROOT, "%011o\u0000", data.size))
        put(136, String.format(Locale.ROOT, "%011o\u0000", 1_700_000_000L))
        put(156, typeFlag.toString())
        put(257, "ustar\u000000")
        for (i in 148 until 156) h[i] = ' '.code.toByte()
        put(148, String.format(Locale.ROOT, "%06o\u0000 ", h.sumOf { it.toInt() and 0xFF }))
        tar.write(h)
        if (data.isNotEmpty()) {
            tar.write(data)
            val rem = (512 - data.size % 512) % 512
            if (rem > 0) tar.write(ByteArray(rem))
        }
    }

    private fun gzipBytes(tarBytes: ByteArray): ByteArray {
        val gz = ByteArrayOutputStream()
        GZIPOutputStream(gz).use { it.write(tarBytes) }
        return gz.toByteArray()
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
